"""Clearance of moving parts: posed triangles that pass through each other.

`crossings` tests single poses for surfaces that cut each other. `check_motion` follows whole tables of moves,
between the frames as well as on them, and looks for volume that two solids share. Parts that only touch are
not reported by either.
"""
from __future__ import annotations

from collections.abc import Callable
from math import ceil

import numpy as np

from ship_parts.block_mesh import BlockMesh
from ship_parts.motion import Node, Pose, moved, world_matrices

NUDGE = np.array([0.0021, 0.0017, 0.0013])  # breaks exact alignment, where a crossing would look like contact
EPS = 1e-6


def _pierce(p: np.ndarray, q: np.ndarray, t: np.ndarray) -> np.ndarray:
    """Whether segments p-q pass through triangles t, pairwise."""
    a, u, v = t[:, 0], t[:, 1] - t[:, 0], t[:, 2] - t[:, 0]
    n = np.cross(u, v)
    dp, dq = ((p - a) * n).sum(1), ((q - a) * n).sum(1)
    cross = dp * dq < 0
    s = dp / np.where(cross, dp - dq, 1.0)
    w = p + (q - p) * s[:, None] - a
    nn = np.maximum((n * n).sum(1), 1e-18)
    b = (np.cross(u, w) * n).sum(1) / nn
    c = (np.cross(w, v) * n).sum(1) / nn
    return cross & (b > EPS) & (c > EPS) & (b + c < 1 - EPS)


def crossings(moving: np.ndarray, fixed: np.ndarray) -> int:
    """Number of triangle pairs that pass through each other."""
    if not len(moving) or not len(fixed):
        return 0
    moving = moving + NUDGE
    m0, m1, f0, f1 = moving.min(1), moving.max(1), fixed.min(1), fixed.max(1)
    near = ((f1 > m0.min(0)) & (f0 < m1.max(0))).all(1)
    fixed, f0, f1 = fixed[near], f0[near], f1[near]
    if not len(fixed):
        return 0
    near = ((m1 > f0.min(0)) & (m0 < f1.max(0))).all(1)
    moving, m0, m1 = moving[near], m0[near], m1[near]
    hit = np.ones((len(moving), len(fixed)), bool)
    for k in range(3):
        hit &= (m0[:, None, k] < f1[None, :, k]) & (m1[:, None, k] > f0[None, :, k])
    i, j = np.nonzero(hit)
    a, b = moving[i], fixed[j]
    bad = np.zeros(len(i), bool)
    for k in range(3):
        bad |= _pierce(a[:, k], a[:, (k + 1) % 3], b) | _pierce(b[:, k], b[:, (k + 1) % 3], a)
    return int(bad.sum())


def near(fixed: np.ndarray, centre: np.ndarray, reach: float) -> np.ndarray:
    """Static triangles that a part sweeping `reach` around `centre` could touch."""
    return fixed[((fixed.max(1) > centre - reach) & (fixed.min(1) < centre + reach)).all(1)]


def steps(limits: tuple[float, float], step: float) -> np.ndarray:
    lo, hi = limits
    return np.unique(np.append(np.linspace(lo, hi, int(np.ceil((hi - lo) / step)) + 1), 0.0))


class Sweep:
    """Posed triangles of a node tree, with one line per colliding pose range."""

    def __init__(self, meshes: dict[str, BlockMesh], nodes: list[Node]):
        self.nodes = nodes
        self.tris = {k: m.triangles() for k, m in meshes.items()}
        self.by_name = {n.name: n for n in nodes}
        self.found: list[str] = []
        self.meshes = meshes

    def posed(self, names: list[str], pose: Pose) -> np.ndarray:
        world = world_matrices(self.nodes, pose)
        return np.concatenate([moved(self.tris[self.by_name[n].mesh], world[n]) for n in names])

    def under(self, name: str) -> list[str]:
        """`name` and every real piece carried by it."""
        carried = [name]
        for n in self.nodes:
            if n.parent in carried and not n.effect:
                carried.append(n.name)
        return [n for n in carried if self.by_name[n].mesh]

    def immobile(self) -> list[str]:
        moving: set[str] = set()
        for n in self.nodes:
            if n.travel or n.aim or n.effect or n.parent in moving:
                moving.add(n.name)
        return [n.name for n in self.nodes if n.mesh and n.name not in moving]

    def report(self, what: str, angles: list[str]) -> None:
        if angles:
            self.found.append(f"{what}: {len(angles)} poses collide, {angles[0]} to {angles[-1]}")


# --- Whole tables of moves -----------------------------------------------------------------------------

Track = list[tuple[float, float]]  # (frame, value) corners with a constant push between them
Tracks = dict[str, Track]
FINE = 0.05      # blocks to which the moment of a hit is narrowed down
SLOP = 0.005     # blocks a turning solid may leave the straight path it is tested along; straight moves leave it by none
TURN = 10.0      # degrees a pair may turn before its boxes are renewed
TOUCH = 1e-4     # solids must share more depth than this; flush faces do not


def pose_from(tracks: Tracks, frame: float) -> Pose:
    return {name: float(np.interp(frame, *zip(*track))) for name, track in tracks.items()}


def corners(tracks: Tracks) -> list[float]:
    return sorted({float(f) for track in tracks.values() for f, _ in track})


def _meet(a: np.ndarray, b: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    """Every pair (i, j) of boxes (low, high) of `a` and `b` that overlap."""
    ka, kb = np.arange(len(a)), np.arange(len(b))
    for _ in range(2):
        if not len(ka) or not len(kb):
            return ka[:0], kb[:0]
        ka = ka[((a[ka, 1] > b[kb, 0].min(0) + TOUCH) & (a[ka, 0] < b[kb, 1].max(0) - TOUCH)).all(1)]
        if len(ka):
            kb = kb[((b[kb, 1] > a[ka, 0].min(0) + TOUCH) & (b[kb, 0] < a[ka, 1].max(0) - TOUCH)).all(1)]
    pairs = [np.empty((0, 2), int)]
    for i in range(0, len(ka), 512):
        part = a[ka[i:i + 512]]
        hit = np.ones((len(part), len(kb)), bool)
        for k in range(3):
            hit &= (part[:, None, 1, k] > b[None, kb, 0, k] + TOUCH) & (part[:, None, 0, k] < b[None, kb, 1, k] - TOUCH)
        pairs.append(np.argwhere(hit) + (i, 0))
    i, j = np.concatenate(pairs).T
    return ka[i], kb[j]


def _apart(directions: np.ndarray) -> list[np.ndarray]:
    """Unit directions that differ by more than their sign."""
    out: list[np.ndarray] = []
    for d in directions:
        size = np.linalg.norm(d)
        if size > 1e-9 and all(abs(d @ e) < (1 - 1e-12) * size for e in out):
            out.append(d / size)
    return out


class _Solids:
    """Convex pieces of one mesh: corners, face normals and edge directions, padded to equal length."""

    def __init__(self, pieces: list[np.ndarray]):
        corners, normals, edges = [], [], []
        for f in pieces:
            along = np.roll(f, -1, 1) - f
            normals.append(_apart(np.cross(f, np.roll(f, -1, 1)).sum(1)))
            edges.append(_apart(along.reshape(-1, 3)))
            corners.append(np.unique(f.reshape(-1, 3), axis=0))
        pad = lambda rows, last: np.array([[*r, *([r[-1] if last else np.zeros(3)] * (max(map(len, rows)) - len(r)))] for r in rows]).reshape(len(rows), -1, 3)
        self.corners, self.normals, self.edges = pad(corners, True), pad(normals, False), pad(edges, False)
        self.boxes = np.stack([self.corners.min(1), self.corners.max(1)], 1)


def _shared(a: np.ndarray, step: np.ndarray, b: np.ndarray, axes: np.ndarray, span: np.ndarray, depth: float) -> np.ndarray:
    """Part (from, to) of `span` in which solids `a`, moving by `step`, overlap still solids `b` along every axis, pairwise."""
    here = np.linalg.norm(axes, axis=-1) > 0.5
    pa, pb, v = np.einsum("nvk,nak->nav", a, axes), np.einsum("nvk,nak->nav", b, axes), np.einsum("nk,nak->na", step, axes)
    lo, hi = span[:, 0].copy(), span[:, 1].copy()
    for gap, rate in ((pa.max(2) - pb.min(2) - depth, v), (pb.max(2) - pa.min(2) - depth, -v)):  # overlap while gap + s rate > 0
        still = np.abs(rate) < 1e-12
        at = -gap / np.where(still, 1.0, rate)
        lo = np.maximum(lo, np.where(here & (rate > 0) & ~still, at, -np.inf).max(1))
        hi = np.minimum(hi, np.where(here & (rate < 0) & ~still, at, np.inf).min(1))
        hi = np.where((here & still & (gap <= 0)).any(1), -np.inf, hi)
    return np.stack([lo, hi], 1)


def _first_shared(a: _Solids, i: np.ndarray, start: np.ndarray, step: np.ndarray, turn: np.ndarray, b: _Solids, j: np.ndarray, depth: float) -> float | None:
    """Moment 0 to 1 at which any pair of convex solids first shares volume while `a` moves straight.

    Convex solids are apart exactly when some face normal, or some product of two edges, separates them; for
    a straight move each of these axes leaves one stretch of overlap, and they meet where all stretches do.
    """
    first = None
    for k in range(0, len(i), 4096):
        ii, jj, from_, by = (x[k:k + 4096] for x in (i, j, start, step))
        span = np.tile((0.0, 1.0), (len(ii), 1))
        for axes in (lambda: b.normals[jj], lambda: a.normals[ii] @ turn.T, lambda: _products(a.edges[ii] @ turn.T, b.edges[jj])):
            span = _shared(from_, by, b.corners[jj], axes(), span, depth)
            live = span[:, 0] < span[:, 1]
            ii, jj, from_, by, span = ii[live], jj[live], from_[live], by[live], span[live]
            if not len(ii):
                break
        else:
            first = min(span[:, 0].min(), 1.0 if first is None else first)
    return first


def _products(a: np.ndarray, b: np.ndarray) -> np.ndarray:
    c = np.cross(a[:, :, None], b[:, None]).reshape(len(a), -1, 3)
    size = np.linalg.norm(c, axis=-1, keepdims=True)
    return np.where(size > 1e-6, c / np.maximum(size, 1e-6), 0.0)


class _Moves:
    """One stretch of a table in which every joint moves at a constant rate."""

    def __init__(self, s: Sweep, tracks: Tracks, gone: Callable[[float], set[str]]):
        self.s, self.tracks, self.gone = s, tracks, gone
        self.solids = {k: _Solids(m.solids) for k, m in s.meshes.items() if m.solids}
        self.worlds: dict[float, dict[str, np.ndarray]] = {}
        self.hidden: dict[float, set[str]] = {}

    def world(self, t: float) -> dict[str, np.ndarray]:
        if t not in self.worlds:
            self.worlds[t], self.hidden[t] = world_matrices(self.s.nodes, pose_from(self.tracks, t)), self.gone(t)
        return self.worlds[t]

    def shown(self, name: str, t: float) -> bool:
        self.world(t)
        return name not in self.hidden[t]

    def between(self, t: float, a: str, b: str) -> np.ndarray:
        """`a` in the frame of `b`, where the parts of `b` stand still and square."""
        w = self.world(t)
        return np.linalg.solve(w[b], w[a])

    def first_hit(self, a: str, b: str, t0: float, t1: float, ka: np.ndarray, kb: np.ndarray) -> float | None:
        """Frame at which `a` cuts into `b`, or None when nothing of `a` meets `b` on the way."""
        tm = (t0 + t1) / 2
        m0, m, m1 = (self.between(t, a, b) for t in (t0, tm, t1))
        if max(np.abs(m0 - m1).max(), np.abs(m0 - m).max()) < 1e-9:
            return None  # they travel together; their contact was seen when they last moved
        sa, sb = (self.solids[self.s.by_name[n].mesh] for n in (a, b))
        p0, p, p1 = (moved(sa.corners[ka], x) for x in (m0, m, m1))
        step = p1.mean(1) - p0.mean(1)
        start = p - step[:, None] / 2  # as it stands halfway, slid back to the beginning
        stray = np.maximum(np.abs(p0 - start), np.abs(p1 - start - step[:, None])).max((1, 2))
        swept = np.stack([np.minimum(start, start + step[:, None]).min(1), np.maximum(start, start + step[:, None]).max(1)], 1)
        i, j = _meet(swept + 1.5 * stray[:, None, None] * ((-1,), (1,)), sb.boxes[kb])
        if not len(i):
            return None
        u, v = np.unique(i), np.unique(j)
        if stray[u].max() <= SLOP:
            depth = TOUCH if stray[u].max() < 1e-9 else SLOP
            at = _first_shared(sa, ka[i], start[i], step[i], m[:3, :3], sb, kb[j], depth)
            if at is None:
                return None
            t = t0 + (t1 - t0) * float(at)
            if self.shown(a, t) and self.shown(b, t):
                return t
            if np.linalg.norm(step[u], axis=-1).max() <= FINE:
                return None
        first = self.first_hit(a, b, t0, tm, ka[u], kb[v])
        return first if first is not None else self.first_hit(a, b, tm, t1, ka[u], kb[v])

    def drivers(self, name: str, t0: float, t1: float) -> tuple[list[str], float, float]:
        """Nodes that turn `name`, itself and its carriers included, with the degrees turned and blocks slid between them."""
        pivots, degrees, blocks, n = [], 0.0, 0.0, self.s.by_name[name]
        while n:
            push = abs(np.subtract(*(np.interp(t, *zip(*self.tracks[n.name])) for t in (t0, t1)))) if n.travel and n.name in self.tracks else 0.0
            if n.travel and n.slide is not None:
                blocks += push * float(np.linalg.norm(n.slide))
            elif push or n.aim:
                pivots.append(n.name)
                degrees += push if n.travel else 90.0  # an aimed link follows its target, never through a right angle
            n = self.s.by_name.get(n.parent)
        return pivots, float(degrees), float(blocks)

    def run(self, t0: float, t1: float) -> list[tuple[str, str, float]]:
        names = [n.name for n in self.s.nodes if n.mesh and not n.effect and n.mesh in self.solids and (self.shown(n.name, t0) or self.shown(n.name, t1))]
        turn = {}
        bounds = []
        for n in names:
            box = self.solids[self.s.by_name[n].mesh].boxes
            lo, hi = box[:, 0].min(0), box[:, 1].max(0)
            ends = np.array([[(lo, hi)[i][0], (lo, hi)[j][1], (lo, hi)[k][2]] for i in (0, 1) for j in (0, 1) for k in (0, 1)])
            pivots, turn[n], blocks = self.drivers(n, t0, t1)
            parts = max(1, ceil(turn[n] / TURN))
            times = np.linspace(t0, t1, parts + 1)
            at = np.stack([moved(ends, self.world(t)[n]) for t in times])
            arm = max((np.linalg.norm(at[k] - self.world(t)[p][:3, 3], axis=-1).max() for k, t in enumerate(times) for p in pivots), default=0.0)
            w = np.radians(turn[n] / parts)
            slack = (arm * w * w + 2 * w * blocks / parts) / 8  # an arc leaves its chord by no more
            bounds.append((at.min((0, 1)) - slack, at.max((0, 1)) + slack))
        bounds = np.array(bounds)
        close = ((bounds[:, None, 1] > bounds[None, :, 0] + TOUCH) & (bounds[:, None, 0] < bounds[None, :, 1] - TOUCH)).all(2)
        hits = []
        for i, j in np.argwhere(np.triu(close, 1)):
            a, b = sorted((names[i], names[j]), key=lambda n: len(self.solids[self.s.by_name[n].mesh].boxes))
            times = np.linspace(t0, t1, max(1, ceil((turn[a] + turn[b]) / TURN)) + 1)
            ka, kb = (np.arange(len(self.solids[self.s.by_name[n].mesh].boxes)) for n in (a, b))
            hit = next((h for u, v in zip(times, times[1:]) if (h := self.first_hit(a, b, u, v, ka, kb)) is not None), None)
            if hit is not None:
                hits.append((a, b, float(hit)))
        return hits


def check_motion(s: Sweep, tracks: Tracks, stretches: list[tuple[float, float]] | None = None, gone: Callable[[float], set[str]] = lambda t: set()) -> list[str]:
    """Every part of the tree against every part that moves relative to it, both sides of the ship on their own.

    Every pair of convex solids is tested for shared volume, so faces on the same grid lines and solids inside
    one another count, and faces that only touch do not. Straight moves are exact along their whole path. A turn
    is cut into chords that leave its arc by at most SLOP, so contact shallower than twice that, or between solids
    thinner than that, can pass. Not compared: parts fixed to each other, and what `gone` hides, which must not
    come and go again within one stretch.
    """
    ends = corners(tracks)
    found: dict[tuple[str, str], list[float]] = {}
    for t0, t1 in stretches if stretches is not None else list(zip(ends, ends[1:])):
        for a, b, t in _Moves(s, tracks, gone).run(t0, t1):
            found.setdefault((a, b), []).append(t)
    return [f"{a} cuts into {b} at frame {', '.join(f'{t:.4g}' for t in at[:4])}" for (a, b), at in found.items()]


# --- Loads -------------------------------------------------------------------------------------------------

CONTACT = 0.02   # blocks between a load and what bears, carries or pushes it that still count as touching
STRIDE = 0.1     # blocks anything may travel between two looks at a load


def _boxes(boxes: np.ndarray, matrix: np.ndarray) -> np.ndarray:
    """Boxes (low, high) of a part where it stands; it must stand square to the ship, or its boxes would grow."""
    if ((np.abs(matrix[:3, :3]) > 1e-9).sum(1) > 1).any():
        raise ValueError("a part that may hold or push a load is not square to the ship")
    p = moved(boxes, matrix)
    return np.stack([p.min(1), p.max(1)], 1)


def _bearing(load: np.ndarray, under: np.ndarray, play: float) -> np.ndarray:
    """Plan rectangles (low, high) in which boxes `under` touch the load from below."""
    lo, hi = load[:, 0].min(0), load[:, 1].max(0)
    under = under[((under[:, 1] >= lo - play - TOUCH) & (under[:, 0] <= hi + TOUCH)).all(1)]
    lo, hi = np.maximum(load[:, None, 0, :2], under[None, :, 0, :2]), np.minimum(load[:, None, 1, :2], under[None, :, 1, :2])
    gap = load[:, None, 0, 2] - under[None, :, 1, 2]
    hit = (hi - lo > TOUCH).all(2) & (gap <= play + 1e-9) & (gap >= -TOUCH)
    return np.stack([lo[hit], hi[hit]], 1)


def check_held(s: Sweep, tracks: Tracks, loads: dict[str, dict[str, float]], pushers: dict[str, str], gone: Callable[[float], set[str]] = lambda t: set()) -> list[str]:
    """Every load carried through a whole table of moves, one line per load and kind of failure.

    `loads` names what may hold each load and the play it is allowed, usually CONTACT. At every look the holders
    must bear the load on both sides of its middle, along and across. From one look to the next one holder must
    stay, so hand-overs overlap, and a load that moves at all, up and down included, must move exactly as a holder
    does, or straight along x with its pusher touching it from behind. The play is for touching, not for drifting.
    Loads, holders and pushers must stand square to the ship.
    """
    needed = {*loads, *pushers.values(), *(n for holders in loads.values() for n in holders)}
    for n in reversed(s.nodes):  # parents come first in the tree, so this gathers every carrier of a carrier
        if n.name in needed and n.parent:
            needed.add(n.parent)
    nodes, tracks = [n for n in s.nodes if n.name in needed], {k: v for k, v in tracks.items() if k in needed}
    part = {n: s.by_name[n].mesh for n in {*loads, *pushers.values(), *(h for holders in loads.values() for h in holders)}}
    solids = {k: np.array([[f.min((0, 1)), f.max((0, 1))] for f in s.meshes[k].solids]) for k in {*part.values()}}
    ends, found = corners(tracks), {}
    looks: list[float] = []
    for a, b in zip(ends, ends[1:]):
        far = max(abs(np.interp(b, *zip(*t)) - np.interp(a, *zip(*t))) for n, t in tracks.items() if s.by_name[n].slide)
        looks += np.linspace(a, b, max(2, ceil(far / STRIDE)) + 1)[:-1].tolist()
    looks.append(ends[-1])
    before: dict[str, tuple[set[str], dict[str, np.ndarray]]] = {}
    for t in looks:
        world, hidden = world_matrices(nodes, pose_from(tracks, t)), gone(t)
        for load, holders in loads.items():
            if load in hidden:
                before.pop(load, None)
                continue
            body = _boxes(solids[part[load]], world[load])
            size = (body[:, 1] - body[:, 0]).prod(1)
            middle = (body.mean(1) * size[:, None]).sum(0) / size.sum()
            touch = {n: r for n, play in holders.items() if len(r := _bearing(body, _boxes(solids[part[n]], world[n]), play))}
            rests = np.concatenate(list(touch.values())) if touch else np.empty((0, 2, 2))
            if not len(rests) or (rests[:, 0].min(0) > middle[:2]).any() or (rests[:, 1].max(0) < middle[:2]).any():
                found.setdefault(f"{load} is not held", []).append(t)
            at = {n: world[n][:3, 3] for n in (load, *holders, pushers[load])}
            if load in before:
                held, was = before[load]
                step = at[load] - was[load]
                if held and touch and not held & set(touch):
                    found.setdefault(f"{load} changes hands without an overlap", []).append(t)
                if np.linalg.norm(step) > 1e-9 and not any(np.abs(at[n] - was[n] - step).max() < 1e-9 for n in held & set(touch)):
                    push, way = _boxes(solids[part[pushers[load]]], world[pushers[load]]), np.sign(step[0])
                    face, back = (push[:, 1, 0], body[:, 0, 0]) if way > 0 else (-push[:, 0, 0], -body[:, 1, 0])
                    level = ((push[:, None, 1, 1:] > body[None, :, 0, 1:]) & (push[:, None, 0, 1:] < body[None, :, 1, 1:])).all(2)
                    near = (np.abs(face[:, None] - back[None]) <= CONTACT + 1e-9) & level
                    if np.abs(step[1:]).max() > 1e-9 or not near.any() or np.abs(at[pushers[load]] - was[pushers[load]] - step).max() > 1e-9:
                        found.setdefault(f"{load} moves with nothing behind it", []).append(t)
            before[load] = (set(touch), at)
    return [f"{what} at frame {times[0]:.4g} to {times[-1]:.4g}, {len(times)} looks" for what, times in found.items()]
