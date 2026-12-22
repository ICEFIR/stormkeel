"""Numpy mesh builder for block-detailed ship parts.

Holds convex solids per material without importing Blender, so the same geometry can be unit-tested,
measured against a painting and turned into Blender objects. Axes follow `concept_solver.ship_model`.
"""
from __future__ import annotations

from typing import Callable, Sequence

import numpy as np

from concept_solver.ship_model import _ear_clip

# Corner order of a solid: bottom ring 0-3, top ring 4-7, both counter-clockwise from above.
_SOLID_QUADS = np.array([(3, 2, 1, 0), (4, 5, 6, 7), (0, 1, 5, 4), (1, 2, 6, 5), (2, 3, 7, 6), (3, 0, 4, 7)])
_BOX = np.array([(0, 0, 0), (1, 0, 0), (1, 1, 0), (0, 1, 0), (0, 0, 1), (1, 0, 1), (1, 1, 1), (0, 1, 1)], float)


Box = tuple[Sequence[float], Sequence[float], Sequence[float]]


def _clip(faces: list[np.ndarray], axis: int, limit: float, below: bool) -> list[np.ndarray]:
    """Part of a convex solid on one side of an axis plane, closed again with a cap."""
    sign = 1.0 if below else -1.0
    out, rim, lost = [], [], False
    for f in faces:
        s = sign * (f[:, axis] - limit)
        rim += list(f[np.abs(s) <= 1e-9])
        if (s <= 1e-9).all():
            out.append(f)
            continue
        lost = True
        kept = []
        for p, q, a, b in zip(f, np.roll(f, -1, 0), s, np.roll(s, -1)):
            if a <= 1e-9:
                kept.append(p)
            if (a < -1e-9 and b > 1e-9) or (a > 1e-9 and b < -1e-9):
                kept.append(p + (q - p) * a / (a - b))
                rim.append(kept[-1])
        if len(kept) > 2 and (s < -1e-9).any():
            out.append(np.array(kept))
    if lost and out and len(rim) > 2:
        pts = np.unique(np.round(rim, 9), axis=0)
        u, v = [k for k in range(3) if k != axis]
        d = pts - pts.mean(0)
        turn = np.argsort(np.arctan2(d[:, v], d[:, u]) * sign * (1 if axis != 1 else -1))
        if len(pts) > 2:
            out.append(pts[turn])
    return out


def _faces(polygons: Sequence[np.ndarray]) -> np.ndarray:
    """Polygons of one solid as a single array, short ones filled up with their last corner."""
    most = max(map(len, polygons))
    return np.array([np.concatenate([p, np.repeat(p[-1:], most - len(p), 0)]) for p in polygons], float)


class BlockMesh:
    """Solids grouped by material key. Quads and triangles are stored as point arrays.

    `solids` keeps the same matter as convex pieces, each an array (faces, corners, 3), for tests of shared volume.
    Faces put into `quads` or `tris` by hand have no matter; `bare` counts them, and the clearance checks refuse such a
    mesh. Use `blocks` to draw only the visible faces of blocks and still say what they are made of.
    """

    def __init__(self) -> None:
        self.solids: list[np.ndarray] = []
        self._backed = 0  # drawn faces that came with their solids
        self.quads: dict[str, list[np.ndarray]] = {}
        self.tris: dict[str, list[np.ndarray]] = {}

    def solid(self, corners: Sequence[Sequence[float]], mat: str) -> None:
        """Hexahedron from 8 corners in `_SOLID_QUADS` order; either handedness is accepted."""
        c = np.asarray(corners, float)
        q = c[_SOLID_QUADS]
        if np.dot(np.cross(c[1] - c[0], c[3] - c[0]), c[4] - c[0]) < 0:
            q = q[:, ::-1]
        self.quads.setdefault(mat, []).append(q)
        self.solids.append(q)
        self._backed += len(q)

    def blocks(self, boxes: np.ndarray, visible: np.ndarray, mat: str) -> None:
        """Boxes (N, 2, 3), low and high corner, of which only the `visible` quads (M, 4, 3) are drawn."""
        lo, hi = np.asarray(boxes, float).transpose(1, 0, 2)
        if not len(lo) or not (lo < hi).all():
            raise ValueError("blocks need at least one box, each with a low and a high corner")
        self.solids += list((lo[:, None] + _BOX * (hi - lo)[:, None])[:, _SOLID_QUADS])
        self.quads.setdefault(mat, []).append(np.asarray(visible, float).reshape(-1, 4, 3))
        self._backed += len(self.quads[mat][-1])

    @property
    def bare(self) -> int:
        """Drawn faces without matter behind them; anything but 0 means that a check would miss something."""
        return sum(len(g) for groups in (self.quads, self.tris) for v in groups.values() for g in v) - self._backed

    def box(self, x: Sequence[float], y: Sequence[float], z: Sequence[float], mat: str) -> None:
        lo = np.array([min(x), min(y), min(z)], float)
        size = np.array([max(x), max(y), max(z)], float) - lo
        if size.min() > 1e-6:
            self.solid(lo + _BOX * size, mat)

    def prism(self, poly: Sequence[Sequence[float]], z: Sequence[float], mat: str, top: Sequence[Sequence[float]] | None = None) -> None:
        """XY polygon between z[0] and z[1]; `top` may give a different polygon of equal length."""
        self.loft([np.column_stack([p, np.full(len(p), h)]) for p, h in ((np.asarray(poly, float), z[0]), (np.asarray(poly if top is None else top, float), z[1]))], (0, 1), mat)

    def loft(self, rings: Sequence[np.ndarray], cap_axes: tuple[int, int], mat: str) -> None:
        """Join equal-length planar rings and cap both ends, facing outward."""
        rings = [np.asarray(r, float) for r in rings]
        quads = np.concatenate([np.stack([a, np.roll(a, -1, 0), np.roll(b, -1, 0), b], 1) for a, b in zip(rings[:-1], rings[1:])])
        for low, high in zip(rings[:-1], rings[1:]):
            for t in _ear_clip(low[:, cap_axes]):  # a wedge under every cap triangle keeps the pieces convex
                p, q = low[list(t)], high[list(t)]
                self.solids.append(_faces([p, q, *(np.array([p[k], p[k - 1], q[k - 1], q[k]]) for k in range(3))]))
        caps = np.concatenate([
            np.array([rings[0][list(t)[::-1]] for t in _ear_clip(rings[0][:, cap_axes])]),
            np.array([rings[-1][list(t)] for t in _ear_clip(rings[-1][:, cap_axes])]),
        ])
        # Signed cap area against the loft direction tells whether the ring runs the right way round.
        a, b = cap_axes
        p = rings[0]
        q = np.roll(p, -1, 0)
        area = (p[:, a] * q[:, b] - q[:, a] * p[:, b]).sum()
        axis = 3 - a - b
        along = (rings[-1][:, axis] - rings[0][:, axis]).sum() * (1 if (a, b) != (0, 2) else -1)
        if area * along < 0:
            quads = quads[:, ::-1]
        if along < 0:
            caps = caps[:, ::-1]
        self.quads.setdefault(mat, []).append(quads)
        self.tris.setdefault(mat, []).append(caps)
        self._backed += len(quads) + len(caps)

    def disc_x(self, x: Sequence[float], center_yz: Sequence[float], r: float, mat: str, sides: int = 16) -> None:
        ang = (np.arange(sides) + 0.5) * 2 * np.pi / sides
        ring = np.column_stack([np.zeros(sides), center_yz[0] + r * np.cos(ang), center_yz[1] + r * np.sin(ang)])
        self.loft([ring + np.array([v, 0, 0]) for v in x], (1, 2), mat)

    def stave_x(self, x: Sequence[float], center_yz: Sequence[float], angle: float, half_angle: float, r: Sequence[float], mat: str) -> None:
        """One segment of a hollow cylinder along x, between radii r[0] and r[1]."""
        ring = [(radius * np.cos(a) + center_yz[0], radius * np.sin(a) + center_yz[1]) for radius, a in ((r[0], angle - half_angle), (r[1], angle - half_angle), (r[1], angle + half_angle), (r[0], angle + half_angle))]
        self.solid([(v, *p) for v in x for p in ring], mat)

    def carve(self, wells: Sequence[Box]) -> None:
        """Cut axis-aligned wells out of every hexahedron, leaving capped faces.

        Lofts and prisms are not cut; build whatever a well crosses from `solid`, `box` or strips.
        """
        boxes = [(np.array([min(r) for r in w], float), np.array([max(r) for r in w], float)) for w in wells]
        gone: set[bytes] = set()
        for mat, groups in self.quads.items():
            keep = []
            for g in groups:
                p = g.reshape(-1, 3)
                hit = [(lo, hi) for lo, hi in boxes if (p.max(0) > lo + 1e-6).all() and (p.min(0) < hi - 1e-6).all()]
                if len(g) != 6 or not hit or len(np.unique(np.round(p, 7), axis=0)) > 8:
                    keep.append(g)
                    continue
                pieces = [list(g)]
                for lo, hi in hit:
                    left = []
                    for rest in pieces:
                        for axis in range(3):
                            for limit, below in ((lo[axis], True), (hi[axis], False)):
                                left.append(_clip(rest, axis, limit, below))
                                rest = _clip(rest, axis, limit, not below)
                    pieces = [x for x in left if x]
                gone.add(g.tobytes())
                self.solids += [_faces(x) for x in pieces if len(x) > 3]  # a cut along a face leaves flat remains without matter
                fans = [np.array([(f[0], f[i], f[i + 1]) for i in range(1, len(f) - 1)]) for x in pieces for f in x]
                self.tris.setdefault(mat, []).extend(fans)
                self._backed += sum(map(len, fans)) - len(g)
            self.quads[mat] = keep
        self.solids = [x for x in self.solids if x.tobytes() not in gone]

    def mapped(self, change: Callable[[np.ndarray], np.ndarray]) -> "BlockMesh":
        """Copy with every face and solid, (..., corners, 3), put through `change`; it must turn, move or mirror them alike."""
        out = BlockMesh()
        out.quads, out.tris = ({k: [change(g) for g in v] for k, v in groups.items()} for groups in (self.quads, self.tris))
        out.solids, out._backed = [change(g) for g in self.solids], self._backed
        return out

    def moved(self, offset: Sequence[float]) -> "BlockMesh":
        return self.mapped(lambda g: g + np.asarray(offset))

    def turned(self, axis: str, degrees: float) -> "BlockMesh":
        """Copy turned right-handed about a main axis through the origin."""
        i, j = {"x": (1, 2), "y": (2, 0), "z": (0, 1)}[axis]
        m = np.eye(3)
        c, s = np.cos(np.radians(degrees)), np.sin(np.radians(degrees))
        m[i, i], m[i, j], m[j, i], m[j, j] = c, -s, s, c
        return self.mapped(lambda g: g @ m.T)

    def add(self, other: "BlockMesh", mirror: str = "") -> None:
        """Append another mesh, optionally reflected across y and/or z (for example `"yz"`)."""
        flip = np.array([1.0, -1.0 if "y" in mirror else 1.0, -1.0 if "z" in mirror else 1.0])
        step = -1 if flip.prod() < 0 else 1
        for mine, theirs in ((self.quads, other.quads), (self.tris, other.tris)):
            for mat, groups in theirs.items():
                mine.setdefault(mat, []).extend((g * flip)[:, ::step] for g in groups)
        self.solids += [(g * flip)[:, ::step] for g in other.solids]
        self._backed += other._backed

    def materials(self) -> list[str]:
        return sorted(set(self.quads) | set(self.tris))

    def faces(self, mat: str) -> tuple[np.ndarray, np.ndarray]:
        """(quads (N,4,3), triangles (M,3,3)) for one material."""
        q, t = self.quads.get(mat), self.tris.get(mat)
        return (np.concatenate(q) if q else np.empty((0, 4, 3)), np.concatenate(t) if t else np.empty((0, 3, 3)))

    def triangles(self) -> np.ndarray:
        out = []
        for mat in self.materials():
            q, t = self.faces(mat)
            out += [q[:, (0, 1, 2)], q[:, (0, 2, 3)], t]
        return np.concatenate(out) if out else np.empty((0, 3, 3))


def disc_ring(r: float, sides: int) -> np.ndarray:
    ang = (np.arange(sides) + 0.5) * 2 * np.pi / sides
    return np.column_stack([r * np.cos(ang), r * np.sin(ang)])


def edge_frames(poly: Sequence[Sequence[float]]) -> list[tuple[np.ndarray, np.ndarray, np.ndarray, float]]:
    """(start, unit direction, unit outward normal, length) of every polygon edge."""
    p = np.asarray(poly, float)
    q = np.roll(p, -1, 0)
    sign = 1.0 if (p[:, 0] * q[:, 1] - q[:, 0] * p[:, 1]).sum() > 0 else -1.0
    out = []
    for a, b in zip(p, q):
        n = np.linalg.norm(b - a)
        if n > 1e-6:
            d = (b - a) / n
            out.append((a, d, sign * np.array([d[1], -d[0]]), float(n)))
    return out


def inset(poly: Sequence[Sequence[float]], dist: float) -> np.ndarray:
    """Move every edge of a simple polygon inward by `dist` (outward when negative)."""
    frames = edge_frames(poly)
    out = []
    for (a, d, n, _), (b, e, m, _) in zip([frames[-1]] + frames[:-1], frames):
        a, b = a - n * dist, b - m * dist
        det = d[0] * e[1] - d[1] * e[0]
        if abs(det) < 1e-6:
            out.append(b)
        else:
            w = b - a
            out.append(a + d * (w[0] * e[1] - w[1] * e[0]) / det)
    return np.array(out)


def cut_corners(poly: Sequence[Sequence[float]], cut: float) -> np.ndarray:
    """Replace each corner with a flat of up to `cut` along both edges."""
    p = np.asarray(poly, float)
    out = []
    for prev, cur, nxt in zip(np.roll(p, 1, 0), p, np.roll(p, -1, 0)):
        for other in (prev, nxt):
            d = other - cur
            n = np.linalg.norm(d)
            out.append(cur + d / n * min(cut, n * 0.3))
    return np.array(out)
