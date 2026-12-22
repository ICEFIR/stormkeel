"""Clearance of moving parts: posed triangles that pass through each other.

Surfaces are tested as crossing triangles, so designed running gaps must stay open; parts that only
touch are not reported. `check_motion` follows whole tables of moves, between the frames as well as on them.
"""
from __future__ import annotations

from collections.abc import Callable
from math import ceil

import numpy as np

from ship_parts.block_mesh import BlockMesh
from ship_parts.motion import Node, Pose, moved, world_matrices

NUDGE = np.array([0.0021, 0.0017, 0.0013])  # breaks exact alignment, where a crossing would look like contact
EPS = 1e-6


def _pierce(p: np.ndarray, q: np.ndarray, t: np.ndarray, inset: float = EPS, ends: bool = False) -> np.ndarray:
    """Whether segments p-q pass through triangles t, pairwise; with `ends`, also when they start or stop on one."""
    a, u, v = t[:, 0], t[:, 1] - t[:, 0], t[:, 2] - t[:, 0]
    n = np.cross(u, v)
    dp, dq = ((p - a) * n).sum(1), ((q - a) * n).sum(1)
    cross = (dp * dq <= 0) & (dp != dq) if ends else dp * dq < 0
    s = dp / np.where(cross, dp - dq, 1.0)
    w = p + (q - p) * s[:, None] - a
    nn = np.maximum((n * n).sum(1), 1e-18)
    b = (np.cross(u, w) * n).sum(1) / nn
    c = (np.cross(w, v) * n).sum(1) / nn
    return cross & (b > inset) & (c > inset) & (b + c < 1 - inset)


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
SLOP = 0.005     # blocks a turning part may leave the straight path it is tested along; straight moves leave it by none
TURN = 10.0      # degrees a pair may turn before its boxes are renewed
TOUCH = 1e-4     # boxes must overlap by more than this; flush faces do not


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


def _sweeps_through(a0: np.ndarray, a1: np.ndarray, b0: np.ndarray, b1: np.ndarray, a: np.ndarray, b: np.ndarray) -> bool:
    """Whether triangles moving straight from a0 to a1 meet still triangles b, pairwise and at any moment.

    b0 to b1 is the same move seen from triangles `a`. First contact is always a corner reaching a face
    or an edge reaching an edge, so no thickness is needed to see it.
    """
    for k in range(3):
        n = (k + 1) % 3
        if _pierce(a0[:, k], a1[:, k], b, -EPS, True).any() or _pierce(b0[:, k], b1[:, k], a, -EPS, True).any():
            return True
        for half in ((a0[:, k], a0[:, n], a1[:, n]), (a0[:, k], a1[:, n], a1[:, k])):  # the strip an edge sweeps
            strip = np.stack(half, 1)
            if any(_pierce(b[:, m], b[:, (m + 1) % 3], strip, -EPS, True).any() for m in range(3)):
                return True
    return False


class _Moves:
    """One stretch of a table in which every joint moves at a constant rate."""

    def __init__(self, s: Sweep, tracks: Tracks, gone: Callable[[float], set[str]]):
        self.s, self.tracks, self.gone = s, tracks, gone
        self.boxes = {k: np.stack([t.min(1), t.max(1)], 1) for k, t in s.tris.items()}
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
        ta, tb = self.s.tris[self.s.by_name[a].mesh], self.s.tris[self.s.by_name[b].mesh]
        p0, p, p1 = (moved(ta[ka], x) for x in (m0, m, m1))
        bend = np.abs(p - (p0 + p1) / 2).max(1)
        swept = np.stack([np.minimum(p0, p1).min(1) - 1.5 * bend, np.maximum(p0, p1).max(1) + 1.5 * bend], 1)
        i, j = _meet(swept, self.boxes[self.s.by_name[b].mesh][kb])
        if not len(i):
            return None
        u, v = np.unique(i), np.unique(j)
        step = p1[u] - p0[u]
        twist = np.abs(step - np.roll(step, 1, 1)).max() / 4  # how far a swept edge strip is from flat
        if bend[u].max() + twist <= SLOP:
            still = tb[kb[j]]
            back = [moved(still - NUDGE, np.linalg.inv(x)) for x in (m0, m1)]
            if not (crossings(p0[u], tb[kb[v]]) or _sweeps_through(p0[i] + NUDGE, p1[i] + NUDGE, *back, ta[ka[i]], still)):
                return None
            if np.linalg.norm(step, axis=-1).max() <= FINE:
                return next((t for t in (t0, t1) if self.shown(a, t) and self.shown(b, t)), None)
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
        names = [n.name for n in self.s.nodes if n.mesh and not n.effect and len(self.s.tris[n.mesh]) and (self.shown(n.name, t0) or self.shown(n.name, t1))]
        turn = {}
        bounds = []
        for n in names:
            box = self.boxes[self.s.by_name[n].mesh]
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
            a, b = sorted((names[i], names[j]), key=lambda n: len(self.s.tris[self.s.by_name[n].mesh]))
            times = np.linspace(t0, t1, max(1, ceil((turn[a] + turn[b]) / TURN)) + 1)
            ka, kb = (np.arange(len(self.s.tris[self.s.by_name[n].mesh])) for n in (a, b))
            hit = next((h for u, v in zip(times, times[1:]) if (h := self.first_hit(a, b, u, v, ka, kb)) is not None), None)
            if hit is not None:
                hits.append((a, b, float(hit)))
        return hits


def check_motion(s: Sweep, tracks: Tracks, stretches: list[tuple[float, float]] | None = None, gone: Callable[[float], set[str]] = lambda t: set()) -> list[str]:
    """Every part of the tree against every part that moves relative to it, both sides of the ship on their own.

    Straight moves are tested exactly along their whole path, however thin the parts. A turn is cut into chords
    that leave its arc by at most SLOP, so a graze shallower than about twice that can pass. Not compared: parts
    fixed to each other, a part wholly inside another from the start, and what `gone` hides, which must not come
    and go again within one stretch.
    """
    ends = corners(tracks)
    found: dict[tuple[str, str], list[float]] = {}
    for t0, t1 in stretches if stretches is not None else list(zip(ends, ends[1:])):
        for a, b, t in _Moves(s, tracks, gone).run(t0, t1):
            found.setdefault((a, b), []).append(t)
    return [f"{a} cuts into {b} at frame {', '.join(f'{t:.4g}' for t in at[:4])}" for (a, b), at in found.items()]
