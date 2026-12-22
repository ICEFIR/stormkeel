"""Clearance of moving parts: posed triangles that pass through each other.

Surfaces are tested as crossing triangles, so designed running gaps must stay open; parts that only
touch are not reported.
"""
from __future__ import annotations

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
