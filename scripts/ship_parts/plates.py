"""Plates stretched between two ends, by the same rules as in the game (`Plate`, `Plates` and `PlateSolid` of the mod).
`tests/plate_rules.json` holds cases that both have to answer alike.

A plate has three or four corners. The first two are one end and the last two, or the last one, the other; each end must rest on
a block or on a plate. The corners are its inner side, and its outer side lies `thick` above it. Corners run against the clock
seen from outside. A face shared along an edge closes at any angle.
"""
from __future__ import annotations

from collections import defaultdict
from dataclasses import dataclass, field
from itertools import product

import numpy as np

LONGEST, WIDEST, SHARPEST = 16.0, 8.0, 75.0   # blocks, blocks and degrees along a fold
DIAGONAL = float(np.hypot(LONGEST, WIDEST))
THICK = 0.5            # of a plate that names no other; the game has quarters of a block
SHARP = -0.75          # two plates that turn further from each other than this do not close
FLAT, PLAY, TOUCH = 1 / 32, 0.03, 0.07        # off a plane, into a block, from what holds it
JOIN = 2               # so many thicknesses from a common corner two plates may still cut each other
FINE = 65536           # parts of a block in which the game keeps a corner


def _key(p: np.ndarray) -> tuple[int, ...]:
    return tuple(np.rint(np.asarray(p) * 1000).astype(int).tolist())


def _normal(c: np.ndarray) -> np.ndarray:
    n = np.cross(c[1] - c[0], c[-1] - c[0])
    return n / np.linalg.norm(n)


@dataclass
class Plate:
    inner: np.ndarray
    look: str
    part: str = ""
    thick: float = THICK
    outer: np.ndarray = field(init=False)

    def __post_init__(self) -> None:
        self.inner = np.rint(np.asarray(self.inner, float) * FINE) / FINE
        self.outer = self.inner

    def faces(self) -> list[tuple[int, ...]]:
        """One flat face, or two along the shorter diagonal of a twisted plate."""
        c = self.inner
        if len(c) == 3:
            return [(0, 1, 2)]
        n = np.cross(c[1] - c[0], c[2] - c[0])
        if abs(n @ (c[3] - c[0])) <= FLAT * np.linalg.norm(n):
            return [(0, 1, 2, 3)]
        return [(0, 1, 2), (0, 2, 3)] if np.linalg.norm(c[0] - c[2]) <= np.linalg.norm(c[1] - c[3]) else [(0, 1, 3), (1, 2, 3)]

    def normals(self) -> list[np.ndarray]:
        return [_normal(self.inner[list(f)]) for f in self.faces()]

    def fold(self) -> float:
        n = self.normals()
        return 0.0 if len(n) < 2 else float(np.degrees(np.arccos(np.clip(n[0] @ n[1], -1, 1))))

    def wrong(self) -> str:
        """Which rule its shape breaks, by the name the game has for it, or nothing. What passes is a convex piece of bounded size that
        fills at least one cell."""
        c, n = self.inner, len(self.inner)
        if not np.isfinite(c).all():
            return "too_large"
        way = np.roll(c, -1, 0) - c
        side = np.linalg.norm(way, axis=1)
        between = np.linalg.norm(c[:, None] - c[None], axis=2).max() * LONGEST / DIAGONAL
        far = np.linalg.norm(np.cross(c[None] - c[:, None], way[:, None]), axis=2).max(1)   # of the corners from each side, times its length
        across = np.divide(far, side, out=np.full(n, np.inf), where=side > 0).min()
        if max(side.max(), between) > LONGEST + 1e-6 or across > WIDEST + 1e-6:
            return "too_large"
        if self.area() < 0.1:
            return "too_small"
        up = np.cross(c[2] - c[0], c[-1] - c[1])
        up = up / max(np.linalg.norm(up), 1e-300)
        if (np.cross(way, np.roll(way, -1, 0)) @ up <= 1e-3).any():
            return "crossed"
        if self.fold() > SHARPEST:
            return "too_twisted"
        return "" if self._fills() else "too_small"

    def _fills(self) -> bool:
        """Whether it holds the middle of any of the cells, four to a block each way, by which the game knows where it is."""
        alone = Plate(self.inner, self.look, thick=self.thick)
        meet([alone])
        for solid in alone.solids():
            every, (sides, at, _) = np.concatenate(solid), _planes(*solid)
            grid = np.meshgrid(*(np.arange(np.floor(4 * a), np.floor(4 * b) + 1) / 4 + 0.125 for a, b in zip(every.min(0), every.max(0))), indexing="ij")
            if (np.stack([g.ravel() for g in grid], 1) @ sides.T <= at + 0.02).all(1).any():
                return True
        return False

    def cuts(self, other: "Plate", play: float = 2 * PLAY) -> bool:
        """Whether both would be in the same place. Along a common stretch of edge two flat pieces are a seam, however they lean, unless
        both go the same way from it. With only a corner in common they may cut a little close to it, for the plates between them may still
        be to come; nowhere else."""
        a, b = self, other
        common = {_key(c) for c in a.inner} & {_key(c) for c in b.inner}
        if common:
            a, b = (Plate(p.inner, p.look, thick=p.thick) for p in (a, b))
            meet([a, b])
        near, wide = JOIN * max(a.thick, b.thick), max(play, 0.6 * min(a.thick, b.thick)) if common else play
        for p in a.solids():
            for q in b.solids():
                seam = _seam(p[0], q[0])
                if seam is not None:
                    if not seam:
                        return True
                    continue
                if _cut(p, *_planes(*q)[::2], np.concatenate(q)[None], wide).any():
                    return True
                shared = common & {_key(c) for c in p[0]} & {_key(c) for c in q[0]}
                if shared:
                    x, y = _beyond(p, shared, near), _beyond(q, shared, near)
                    if x and y and _cut(x, *_planes(*y)[::2], np.concatenate(y)[None], play).any():
                        return True
        return False

    def area(self) -> float:
        return sum(float(np.linalg.norm(np.cross(self.inner[f[i - 1]] - self.inner[f[0]], self.inner[f[i]] - self.inner[f[0]]))) / 2 for f in self.faces() for i in range(2, len(f)))

    def ends(self) -> tuple[np.ndarray, np.ndarray]:
        """Points along both ends, as many as the game asks for."""
        c, t = self.inner, np.linspace(0, 1, 33)[:, None]
        return c[0] + (c[1] - c[0]) * t, c[2:3] if len(c) == 3 else c[2] + (c[3] - c[2]) * t

    def solids(self) -> list[tuple[np.ndarray, np.ndarray]]:
        return [(self.inner[list(f)], self.outer[list(f)]) for f in self.faces()]


def meet(plates: list[Plate]) -> None:
    """Sets the outer corners: each lies `thick` above every face around it, its own and those that hang on them from one shared edge to
    the next. So all plates that meet in a corner find the same place for it, also one that has no edge with the third."""
    at: dict[tuple, list[tuple[int, np.ndarray, frozenset]]] = defaultdict(list)   # the faces in a corner, with the corners beside it
    for i, p in enumerate(plates):
        for f, n in zip(p.faces(), p.normals()):
            for k, c in enumerate(f):
                at[_key(p.inner[c])].append((i, n, frozenset((_key(p.inner[f[k - 1]]), _key(p.inner[f[(k + 1) % len(f)]])))))
    for i, p in enumerate(plates):
        outer = []
        for c in p.inner:
            here = at[_key(c)]
            known, left = [f for f in here if f[0] == i], [f for f in here if f[0] != i]
            own = known[0][1]
            for _, up, beside in known:   # grows while it is read
                near = [f for f in left if f[2] & beside and f[1] @ up > SHARP and f[1] @ own > SHARP]
                known += near
                left = [f for f in left if not any(f is g for g in near)]
            m = np.array([n for _, n, _ in known])
            rise = np.linalg.solve(m.T @ m + 1e-7 * np.eye(3), m.sum(0)) * p.thick
            far = np.linalg.norm(rise)
            outer.append(c + (rise * 3 * p.thick / far if far > 3 * p.thick else rise))
        p.outer = np.array(outer)


def _beyond(solid: tuple[np.ndarray, np.ndarray], corners: set[tuple[int, ...]], near: float) -> tuple[np.ndarray, np.ndarray] | None:
    """What is left of a flat piece when its tips at these corners are cut off, `near` from each, but never more than half of the way through."""
    inner, outer = solid
    for tip in [c for c in inner if _key(c) in corners]:
        at = [_key(c) for c in inner].index(_key(tip))
        ways = [inner[at - 1] - tip, inner[(at + 1) % len(inner)] - tip]
        into = sum(w / np.linalg.norm(w) for w in ways)
        far = (inner - tip) @ (into / np.linalg.norm(into))
        far = far - min(near, far.max() / 2)
        rest = []
        for i in range(len(inner)):
            j = (i + 1) % len(inner)
            if far[i] > 0:
                rest.append((inner[i], outer[i]))
            if (far[i] > 0) != (far[j] > 0):
                t = far[i] / (far[i] - far[j])
                rest.append((inner[i] + (inner[j] - inner[i]) * t, outer[i] + (outer[j] - outer[i]) * t))
        if len(rest) < 3:
            return None
        inner, outer = (np.array(side) for side in zip(*rest))
    return inner, outer


def _seam(p: np.ndarray, q: np.ndarray) -> bool | None:
    """Nothing if two flat pieces have no stretch of edge in common; else whether they go different ways from it."""
    def inward(c: np.ndarray, k: int) -> np.ndarray:
        way = np.cross(_normal(c), c[(k + 1) % len(c)] - c[k])
        return way / np.linalg.norm(way)

    seam = None
    for i in range(len(p)):
        way = p[(i + 1) % len(p)] - p[i]
        long = np.linalg.norm(way)
        way = way / long
        for k in range(len(q)):
            ends = q[[k, (k + 1) % len(q)]] - p[i]
            along = ends @ way
            if (np.linalg.norm(np.cross(ends, way), axis=1) < FLAT).all() and min(along.max(), long) - max(along.min(), 0) > 0.1:
                if inward(p, i) @ inward(q, k) > -SHARP:
                    return False
                seam = True
    return seam


def _planes(inner: np.ndarray, outer: np.ndarray) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Outward sides of a solid, how far each lies out, and the directions of its edges."""
    n, middle = _normal(inner), (inner.mean(0) + outer.mean(0)) / 2
    out, at, edges = [-n, n], [-n @ inner[0], n @ outer[0]], []
    for i in range(len(inner)):
        j = (i + 1) % len(inner)
        edge, rise = inner[j] - inner[i], outer[i] - inner[i] + outer[j] - inner[j]
        side = np.cross(edge, rise)
        side /= np.linalg.norm(side)
        side = -side if side @ (middle - inner[i]) > 0 else side
        out.append(side)
        at.append(side @ inner[i])
        edges += [edge, outer[i] - inner[i]]
    return np.array(out), np.array(at), np.array(edges)


def _cut(a: tuple[np.ndarray, np.ndarray], sides: np.ndarray, edges: np.ndarray, theirs: np.ndarray, play: float) -> np.ndarray:
    """Which of the solids with corners `theirs` (n, 8 or more, 3) and shared directions a solid shares more than `play` with."""
    out, _, own = _planes(*a)
    axes = np.concatenate([sides, out, np.cross(own[:, None], edges[None]).reshape(-1, 3)])
    long = np.linalg.norm(axes, axis=1)
    axes = axes[long > 1e-3] / long[long > 1e-3, None]
    mine, other = np.concatenate(a) @ axes.T, theirs @ axes.T
    return (np.minimum(mine.max(0), other.max(1)) - np.maximum(mine.min(0), other.min(1)) > play).all(1)


def _cells(low: np.ndarray, high: np.ndarray) -> list[tuple[int, int, int]]:
    return list(product(*(range(int(np.floor(a)), int(np.floor(b)) + 1) for a, b in zip(low, high))))


def faults(plates: list[Plate], boxes: dict[tuple[int, int, int], list[np.ndarray]]) -> list[str]:
    """Why the game would refuse a plate, for plates that all stand; `boxes` are what the blocks of every cell fill, as (low, high)."""
    out, box_axes = [], np.eye(3)
    around = [(np.minimum(p.inner, p.outer).min(0), np.maximum(p.inner, p.outer).max(0)) for p in plates]
    lows, highs = np.array([a for a, _ in around]), np.array([b for _, b in around])
    corners = [{_key(c) for c in p.inner} for p in plates]
    held, links = set(), defaultdict(set)

    def firm(points: np.ndarray) -> bool:
        return any(((b[0] < q + TOUCH) & (b[1] > q - TOUCH)).all() for q in points for c in _cells(q - TOUCH, q + TOUCH) for b in boxes.get(c, ()))

    def on_plate(i: int, points: np.ndarray) -> bool:
        for j in np.flatnonzero(((lows <= points.max(0) + TOUCH) & (highs >= points.min(0) - TOUCH)).all(1)):
            if j != i and any((points @ s.T <= at + TOUCH).all(1).any() for s, at, _ in (_planes(*x) for x in plates[j].solids())):
                return True
        return False

    for i, p in enumerate(plates):
        name, c = f"{p.part} at {', '.join(f'{v:g}' for v in p.inner.mean(0).round(1))}", p.inner
        if wrong := p.wrong():
            out.append(f"{name} is {wrong.replace('_', ' ')}")
            continue
        ends = p.ends()
        if not all(firm(e) or on_plate(i, e) for e in ends):
            out.append(f"{name} hangs free at one end")
        if any(firm(c[k] + (c[(k + 1) % len(c)] - c[k]) * np.linspace(0, 1, 17)[:, None]) for k in range(len(c))):
            held.add(i)
        near = [j for j in np.flatnonzero(((lows <= highs[i]) & (highs >= lows[i])).all(1)) if j != i]
        links[i] |= {j for j in near if corners[i] & corners[j]}
        for solid in p.solids():
            every = np.concatenate(solid)
            for cell in _cells(every.min(0), every.max(0)):
                if cell not in boxes or any(((q > np.array(cell) - TOUCH) & (q < np.array(cell) + 1 + TOUCH)).all(1).any() for q in ends):
                    continue
                eight = np.array([[b[k][a] for a, k in enumerate(way)] for b in boxes[cell] for way in product((0, 1), repeat=3)]).reshape(-1, 8, 3)
                if _cut(solid, box_axes, box_axes, eight, PLAY).any():
                    out.append(f"{name} cuts into the block at {cell}")
        out += [f"{name} cuts into {plates[j].part}" for j in near if j > i and p.cuts(plates[j])]
    todo = list(held)
    while todo:
        for j in links[todo.pop()] - held:
            held.add(j)
            todo.append(j)
    name = lambda i: f"{plates[i].part} at {plates[i].inner.mean(0).round(1).tolist()}"
    return out + [f"{name(i)} hangs on no block" for i in range(len(plates)) if i not in held] + [f"{name(i)} touches only along an edge" for i in loose(plates, set(boxes))]


def stand_ins(p: Plate) -> set[tuple[int, int, int]]:
    """The whole cubes that stand for a plate in the ship engine: those its middle passes through, all touching by their faces."""
    out: set[tuple[int, int, int]] = set()

    def walk(a: tuple[int, int, int] | None, b: tuple[int, int, int]) -> None:
        """The spaces between two that touch only by an edge or a corner."""
        while a is not None and sum(abs(v - w) for v, w in zip(a, b)) > 1:
            k = next(k for k in (2, 1, 0) if a[k] != b[k])   # height first, as in the game
            a = (*a[:k], a[k] + (1 if b[k] > a[k] else -1), *a[k + 1:])
            out.add(a)

    for inner, outer in p.solids():
        m = (inner + outer) / 2
        long = lambda a, b: float(np.linalg.norm(a - b))
        four = len(m) == 4
        u = int(np.ceil(max(long(m[0], m[1]), long(m[2], m[3]) if four else 0) * 8))
        v = int(np.ceil(max(long(m[0], m[-1]), long(m[1], m[2])) * 8))
        s, t = np.linspace(0, 1, u + 1)[None, :, None], np.linspace(0, 1, v + 1)[:, None, None]
        grid = (m[0] + (m[1] - m[0]) * s) * (1 - t) + ((m[3] + (m[2] - m[3]) * s) if four else m[2]) * t
        cells = np.floor(grid).astype(int)
        out |= set(map(tuple, np.unique(cells.reshape(-1, 3), axis=0).tolist()))
        for way in (0, 1):   # neighbours in the grid that lie more than a face apart
            a, b = (cells[:-1], cells[1:]) if way == 0 else (cells[:, :-1], cells[:, 1:])
            far = np.abs(a - b).sum(2) > 1
            for c, d in {(tuple(c), tuple(d)) for c, d in zip(a[far].tolist(), b[far].tolist())}:
                walk(c, d)
    return out


def loose(plates: list[Plate], blocks: set[tuple[int, int, int]]) -> list[int]:
    """Plates that the ship engine would take off: none of their cubes lies face to face with a block, or with a plate that does."""
    beside = lambda c: {(c[0] + i, c[1] + j, c[2] + k) for i, j, k in ((1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0), (0, 0, 1), (0, 0, -1))}
    cubes = [stand_ins(p) - blocks for p in plates]
    of: dict[tuple[int, int, int], set[int]] = defaultdict(set)
    for i, own in enumerate(cubes):
        for c in own:
            of[c].add(i)
    held = {i for i, own in enumerate(cubes) if any(beside(c) & blocks for c in own)}
    todo = list(held)
    while todo:
        for c in cubes[todo.pop()]:
            for d in {c} | beside(c):
                fresh = of.get(d, set()) - held
                held |= fresh
                todo += fresh
    return [i for i in range(len(plates)) if i not in held]


def mirrored(plates: list[Plate], axis: int) -> list[Plate]:
    """The same plates on the other side of y = 0 (axis 1) or z = 0 (axis 2)."""
    flip = np.ones(3)
    flip[axis] = -1
    return [Plate((p.inner * flip)[[1, 0, *range(len(p.inner) - 1, 1, -1)]], p.look, p.part, p.thick) for p in plates]
