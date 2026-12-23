"""Plates that run over many blocks, with a rim where their metal ends, for pictures outside the game.

The same rule as `client/Rims`, `client/PictureModel` and `client/RimModel`: the picture lies by the block's place, and an edge stays open if a
side of a neighbour with the same rim goes on in the same plane and nothing of that kind stands before it. Everything here is in the game's axes.
"""
from __future__ import annotations

from collections.abc import Callable
from functools import cache
from itertools import product
from typing import NamedTuple

import numpy as np

from plate_rims import CORNERS, HALVES, SLANTS, WHOLE
from ship_parts.game_textures import SIDES

UP, RIGHT, DOWN, LEFT = range(4)
NEAR, FLAT = 0.02, 1e-3
AROUND = tuple(product((-1, 0, 1), repeat=3))


class Side(NamedTuple):
    face: str
    corners: tuple[tuple[float, float, float], ...]   # against the clock from outside, each once
    normal: tuple[float, float, float]


def side(corners: np.ndarray) -> Side:
    kept: list[np.ndarray] = []
    for c in np.asarray(corners, float):
        if all(np.linalg.norm(c - k) > FLAT for k in kept):
            kept.append(c)
    n = sum(np.cross(a, b) for a, b in zip(kept, kept[1:] + kept[:1]))
    n = n / np.linalg.norm(n)
    face = max(("up", "north", "south", "west", "east", "down"), key=lambda f: round(float(np.dot(n, SIDES[f][0])), 3))   # a slant that rises counts as a floor
    return Side(face, tuple(tuple(map(float, c)) for c in kept), tuple(map(float, n)))


def flat(face: str, point: np.ndarray) -> tuple[float, float]:
    """Across and down a side, from 0 to 1."""
    p = np.asarray(point) - 0.5
    return tuple(0.5 + float(np.dot(p, way)) for way in SIDES[face][1:])


def steps(blocks: int, lean: float) -> int:
    """On how many blocks in a row the whole picture lies; a slant takes fewer."""
    return max(1, int(blocks * np.sqrt(1 - lean * lean) + 0.5))


def by_place(s: Side, corners: np.ndarray, at: tuple[int, int, int], blocks: int) -> np.ndarray:
    """Where the corners lie in the picture, to the right and down, from 0 to 1."""
    out = []
    for way in SIDES[s.face][1:]:
        row = steps(blocks, float(np.dot(s.normal, way)))
        out.append((int(np.dot(way, at)) % row + 0.5 + (np.asarray(corners) - 0.5) @ np.array(way, float)) / row)
    return np.stack(out, 1)


def _half(v: float) -> int:
    n = round(2 * v)
    return n if 0 <= n <= 2 and abs(2 * v - n) < 2 * FLAT else -1


class _Line(NamedTuple):
    """A line of the rim along half an edge: `edge` is -1 if it lies within the side or slants, `middle` the middle of its quarter, or -1."""
    side: int
    tile: int
    edge: int
    beyond: int
    middle: int


class _Dot(NamedTuple):
    """A dot in an inner corner, which counts only between two open ends."""
    side: int
    tile: int
    beyond: int
    before: int
    after: int
    middle: int


@cache
def _outline(sides: tuple[Side, ...]) -> tuple[list[tuple[int, np.ndarray]], list[_Line], list[_Dot]]:
    """The points that metal may go on under or stand before, each with its side, and all lines and dots that a rim may have."""
    points: list[tuple[int, np.ndarray]] = []
    lines: list[_Line] = []
    dots: list[_Dot] = []

    def put(s: int, at: np.ndarray) -> int:
        points.append((s, at))
        return len(points) - 1

    for s, one in enumerate(sides):
        at = [tuple(map(_half, flat(one.face, np.array(c)))) for c in one.corners]
        (u0, v0), (u1, v1) = map(min, zip(*at)), map(max, zip(*at))
        if min(u0, v0) >= 0 and len(at) == 4 and all(u in (u0, u1) and v in (v0, v1) for u, v in at):   # quarter by quarter
            first, right, down = (np.array(one.corners[at.index(c)]) for c in ((u0, v0), (u1, v0), (u0, v1)))
            across, along, near = (right - first) / (u1 - u0), (down - first) / (v1 - v0), 2 * NEAR
            for x, y in product(range(u0, u1), range(v0, v1)):
                spot = lambda a, b: put(s, first + (x - u0 + a) * across + (y - v0 + b) * along)
                middle, up, east, low, west = spot(0.5, 0.5), spot(0.5, -near), spot(1 + near, 0.5), spot(0.5, 1 + near), spot(-near, 0.5)
                lines += [_Line(s, 9 * UP + x + 3 * y, UP if y == v0 else -1, up, middle), _Line(s, 9 * RIGHT + x + 1 + 3 * y, RIGHT if x + 1 == u1 else -1, east, middle),
                          _Line(s, 9 * DOWN + x + 3 * (y + 1), DOWN if y + 1 == v1 else -1, low, middle), _Line(s, 9 * LEFT + x + 3 * y, LEFT if x == u0 else -1, west, middle)]
                dots += [_Dot(s, CORNERS + x + 3 * y, spot(-near, -near), up, west, middle), _Dot(s, CORNERS + 9 + x + 1 + 3 * y, spot(1 + near, -near), up, east, middle),
                         _Dot(s, CORNERS + 18 + x + 1 + 3 * (y + 1), spot(1 + near, 1 + near), low, east, middle), _Dot(s, CORNERS + 27 + x + 3 * (y + 1), spot(-near, 1 + near), low, west, middle)]
            continue
        n, corners, normal = len(one.corners), [np.array(c) for c in one.corners], np.array(one.normal)   # along the corners
        ends, out = [(-1, -1)] * n, []
        for i in range(n):
            a, b = corners[i], corners[(i + 1) % n]
            away = np.cross(b - a, normal)
            out.append(away / np.linalg.norm(away) * NEAR)
            (u0, v0), (u1, v1) = at[i], at[(i + 1) % n]
            if min(u0, v0, u1, v1) < 0:
                continue
            if u0 != u1 and v0 != v1:
                lines.append(_Line(s, SLANTS + 9 * (u0 + 3 * v0) + u1 + 3 * v1, -1, put(s, (a + b) / 2 + out[i]), -1))
                continue
            du, dv = int(np.sign(u1 - u0)), int(np.sign(v1 - v0))
            long, edge = abs(u1 - u0) + abs(v1 - v0), UP if du < 0 else DOWN if du > 0 else RIGHT if dv < 0 else LEFT
            begun = len(lines)
            for k in range(long):
                u, v = min(u0 + k * du, u0 + (k + 1) * du), min(v0 + k * dv, v0 + (k + 1) * dv)
                lines.append(_Line(s, 9 * edge + u + 3 * v, edge, put(s, a + (b - a) * (k + 0.5) / long + out[i]), -1))
            ends[i] = begun, len(lines) - 1
        for i in range(n):
            if ends[i - 1][1] < 0 or ends[i][0] < 0:
                continue
            before, after = lines[ends[i - 1][1]], lines[ends[i][0]]
            edges = {before.edge, after.edge}
            quarter = (0 if LEFT in edges else 1) if UP in edges else 3 if LEFT in edges else 2
            dots.append(_Dot(s, CORNERS + 9 * quarter + at[i][0] + 3 * at[i][1], put(s, corners[i] + out[i - 1] + out[i]), before.beyond, after.beyond, -1))
    return points, lines, dots


def _on(s: Side, point: np.ndarray, facing: np.ndarray) -> int:
    """1 if the side goes on under the point in the same plane, -1 if it lies against it from the front, else 0."""
    n = np.array(s.normal)
    turn = float(n @ facing)
    if abs(turn) < 1 - FLAT or abs(float((point - s.corners[0]) @ n)) > FLAT:
        return 0
    return 0 if not _around(s, point) else 1 if turn > 0 else -1


def _around(s: Side, point: np.ndarray) -> bool:
    """Whether a point of its plane lies within its corners."""
    return all(float(np.cross(np.subtract(b, a), point - a) @ s.normal) >= 0 for a, b in zip(s.corners, s.corners[1:] + s.corners[:1]))


def _fills(sides: tuple[Side, ...], point: np.ndarray, way: np.ndarray) -> bool:
    """Whether the metal of a shape fills a point: then the first side that a line from there meets is seen from behind. Models leave out sides
    that lie buried in them, as stairs do under their high half, so a side against the point is not enough to look for."""
    nearest, leaves = np.inf, False
    for s in sides:
        if abs(turn := float(way @ s.normal)) > FLAT and 0 <= (far := float((np.array(s.corners[0]) - point) @ s.normal) / turn) < nearest and _around(s, point + far * way):
            nearest, leaves = far, turn > 0
    return leaves


@cache
def _beside(mine: tuple[Side, ...], other: tuple[Side, ...], step: tuple[int, int, int]) -> tuple[frozenset[int], frozenset[int]]:
    found: tuple[set[int], set[int]] = (set(), set())
    for m, (s, at) in enumerate(_outline(mine)[0]):
        point, facing = at - step, np.array(mine[s].normal)
        if point.min() < -FLAT or point.max() > 1 + FLAT:
            continue   # no metal of that block reaches there
        for o in other:
            if lies := _on(o, point, facing):
                found[lies < 0].add(m)
        if _fills(other, point + NEAR * facing, facing):
            found[1].add(m)
    return frozenset(found[0]), frozenset(found[1])


def _board(s: Side) -> int:
    """The first of the 15 tiles for a full side or one of its halves, -1 for any other."""
    at = [tuple(map(_half, flat(s.face, np.array(c)))) for c in s.corners]
    us, vs = zip(*at)
    u0, v0, u1, v1 = min(us), min(vs), max(us), max(vs)
    if min(u0, v0) < 0 or len(at) != 4 or (area := (u1 - u0) * (v1 - v0)) < 2:
        return -1
    return WHOLE if area == 4 else HALVES + 15 * (0 if v1 == 1 else 1 if u0 == 1 else 2 if v0 == 1 else 3)


def rims(mine: tuple[Side, ...], near: Callable[[tuple[int, int, int]], "tuple[Side, ...] | None"]) -> list[list[int]]:
    """The tiles to lay on each side; `near` gives the sides of a neighbour with the same rim, by its place."""
    on: set[int] = set()
    before: set[int] = set()
    for step in AROUND:
        if (other := mine if step == (0, 0, 0) else near(step)) is not None:
            goes, stands = _beside(mine, other, step)
            on |= goes
            before |= stands
    on -= before
    _, lines, dots = _outline(mine)
    out: list[list[int]] = [[] for _ in mine]
    for s, one in enumerate(mine):
        own = [line for line in lines if line.side == s and line.middle not in before]
        out[s] = [line.tile for line in own if line.beyond not in on]
        whole = len(own) == sum(line.side == s for line in lines) and all(line.beyond in on for line in own if line.edge < 0)
        edges = [[line.beyond in on for line in own if line.edge == e] for e in range(4)]
        if whole and out[s] and (first := _board(one)) >= 0 and all(len(set(e)) == 1 for e in edges):
            out[s] = [first - 1 + sum(1 << e for e in range(4) if not edges[e][0])]
    for dot in dots:
        if dot.before in on and dot.after in on and dot.beyond not in on and dot.middle not in before:
            out[dot.side].append(dot.tile)
    return out
