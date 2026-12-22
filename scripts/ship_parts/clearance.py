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
FINE = 0.05      # blocks a part may travel between two exact tests once anything is close
TURN = 10.0      # degrees a pair may turn before its boxes are renewed
TOUCH = 1e-4     # boxes must overlap by more than this; flush faces do not


def pose_from(tracks: Tracks, frame: float) -> Pose:
    return {name: float(np.interp(frame, *zip(*track))) for name, track in tracks.items()}


def corners(tracks: Tracks) -> list[float]:
    return sorted({float(f) for track in tracks.values() for f, _ in track})


def _meet(a: np.ndarray, b: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    """Which boxes (low, high) of `a` overlap any of `b`, and the reverse."""
    ka, kb = np.arange(len(a)), np.arange(len(b))
    for _ in range(2):
        if not len(ka) or not len(kb):
            return ka[:0], kb[:0]
        ka = ka[((a[ka, 1] > b[kb, 0].min(0) + TOUCH) & (a[ka, 0] < b[kb, 1].max(0) - TOUCH)).all(1)]
        if len(ka):
            kb = kb[((b[kb, 1] > a[ka, 0].min(0) + TOUCH) & (b[kb, 0] < a[ka, 1].max(0) - TOUCH)).all(1)]
    keep_a, keep_b = np.zeros(len(ka), bool), np.zeros(len(kb), bool)
    for i in range(0, len(ka), 512):
        part = a[ka[i:i + 512]]
        hit = np.ones((len(part), len(kb)), bool)
        for k in range(3):
            hit &= (part[:, None, 1, k] > b[None, kb, 0, k] + TOUCH) & (part[:, None, 0, k] < b[None, kb, 1, k] - TOUCH)
        keep_a[i:i + 512] = hit.any(1)
        keep_b |= hit.any(0)
    return ka[keep_a], kb[keep_b]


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
        """Frame at which `a` cuts into `b`. Stretches whose swept boxes stay apart need no finer look."""
        tm = (t0 + t1) / 2
        m0, m, m1 = (self.between(t, a, b) for t in (t0, tm, t1))
        if max(np.abs(m0 - m1).max(), np.abs(m0 - m).max()) < 1e-9:
            return None  # they travel together; their contact was seen when they last moved
        ta, tb = self.s.tris[self.s.by_name[a].mesh], self.s.tris[self.s.by_name[b].mesh]
        p0, p, p1 = (moved(ta[ka], x) for x in (m0, m, m1))
        bend = 1.5 * np.abs(p - (p0 + p1) / 2).max(1)
        swept = np.stack([np.minimum(p0, p1).min(1) - bend, np.maximum(p0, p1).max(1) + bend], 1)
        i, j = _meet(swept, self.boxes[self.s.by_name[b].mesh][kb])
        if not len(i):
            return None
        if np.linalg.norm(p1[i] - p0[i], axis=-1).max() <= FINE:
            for t, q in ((t0, p0), (t1, p1)):
                if self.shown(a, t) and self.shown(b, t) and crossings(q[i], tb[kb[j]]):
                    return t
            return None
        first = self.first_hit(a, b, t0, tm, ka[i], kb[j])
        return first if first is not None else self.first_hit(a, b, tm, t1, ka[i], kb[j])

    def turned(self, name: str, t0: float, t1: float) -> float:
        """Degrees `name` turns through, its carriers included."""
        total, n = 0.0, self.s.by_name[name]
        while n:
            if n.travel and n.slide is None and n.name in self.tracks:
                total += abs(np.interp(t1, *zip(*self.tracks[n.name])) - np.interp(t0, *zip(*self.tracks[n.name])))
            elif n.aim:
                total += TURN
            n = self.s.by_name.get(n.parent)
        return float(total)

    def run(self, t0: float, t1: float, allowed: Callable[[str, str], bool]) -> list[tuple[str, str, float]]:
        names = [n.name for n in self.s.nodes if n.mesh and not n.effect and len(self.s.tris[n.mesh]) and (self.shown(n.name, t0) or self.shown(n.name, t1))]
        turn = {n: self.turned(n, t0, t1) for n in names}
        bounds = []
        for n in names:
            box = self.boxes[self.s.by_name[n].mesh]
            lo, hi = box[:, 0].min(0), box[:, 1].max(0)
            ends = np.array([[(lo, hi)[i][0], (lo, hi)[j][1], (lo, hi)[k][2]] for i in (0, 1) for j in (0, 1) for k in (0, 1)])
            times = np.linspace(t0, t1, ceil(turn[n] / TURN) + 1 + (turn[n] == 0))
            at = np.concatenate([moved(ends, self.world(t)[n]) for t in times])
            slack = 0.01 * np.linalg.norm(hi - lo) if turn[n] else 0.0
            bounds.append((at.min(0) - slack, at.max(0) + slack))
        bounds = np.array(bounds)
        close = ((bounds[:, None, 1] > bounds[None, :, 0] + TOUCH) & (bounds[:, None, 0] < bounds[None, :, 1] - TOUCH)).all(2)
        hits = []
        for i, j in np.argwhere(np.triu(close, 1)):
            a, b = sorted((names[i], names[j]), key=lambda n: len(self.s.tris[self.s.by_name[n].mesh]))
            if not allowed(a, b):
                continue
            times = np.linspace(t0, t1, max(1, ceil((turn[a] + turn[b]) / TURN)) + 1)
            ka, kb = (np.arange(len(self.s.tris[self.s.by_name[n].mesh])) for n in (a, b))
            hit = next((h for u, v in zip(times, times[1:]) if (h := self.first_hit(a, b, u, v, ka, kb)) is not None), None)
            if hit is not None:
                hits.append((a, b, float(hit)))
        return hits


def check_motion(s: Sweep, tracks: Tracks, stretches: list[tuple[float, float]] | None = None, gone: Callable[[float], set[str]] = lambda t: set(), allowed: Callable[[str, str], bool] = lambda a, b: True) -> list[str]:
    """Every part of the tree against every part that moves relative to it, both sides of the ship on their own.

    Between two corners of the table each pair is halved in time until its swept boxes part or it moves less
    than FINE, so nothing deeper than that slips between two tests. Parts fixed to each other are not compared.
    """
    ends = corners(tracks)
    found: dict[tuple[str, str], list[float]] = {}
    for t0, t1 in stretches if stretches is not None else list(zip(ends, ends[1:])):
        for a, b, t in _Moves(s, tracks, gone).run(t0, t1, allowed):
            found.setdefault((a, b), []).append(t)
    return [f"{a} cuts into {b} at frame {', '.join(f'{t:.4g}' for t in at[:4])}" for (a, b), at in found.items()]
