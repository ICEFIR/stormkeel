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


class _Mark(NamedTuple):
    side: int
    tile: int
    edge: int
    beyond: np.ndarray


@cache
def _outline(sides: tuple[Side, ...]) -> tuple[list[_Mark], list[tuple[_Mark, int, int]]]:
    """All lines a rim may have, with the point that has to be covered for each to go, and the dots of inner corners between two of them."""
    marks: list[_Mark] = []
    dots: list[tuple[_Mark, int, int]] = []
    for s, one in enumerate(sides):
        n, corners, normal = len(one.corners), [np.array(c) for c in one.corners], np.array(one.normal)
        ends, out = [(-1, -1)] * n, []
        for i in range(n):
            a, b = corners[i], corners[(i + 1) % n]
            away = np.cross(b - a, normal)
            out.append(away / np.linalg.norm(away) * NEAR)
            (u0, v0), (u1, v1) = (tuple(map(_half, flat(one.face, p))) for p in (a, b))
            if min(u0, v0, u1, v1) < 0:
                continue
            if u0 != u1 and v0 != v1:
                marks.append(_Mark(s, SLANTS + 9 * (u0 + 3 * v0) + u1 + 3 * v1, -1, (a + b) / 2 + out[i]))
                continue
            du, dv = int(np.sign(u1 - u0)), int(np.sign(v1 - v0))
            long, edge = abs(u1 - u0) + abs(v1 - v0), UP if du < 0 else DOWN if du > 0 else RIGHT if dv < 0 else LEFT
            first = len(marks)
            for k in range(long):
                u, v = min(u0 + k * du, u0 + (k + 1) * du), min(v0 + k * dv, v0 + (k + 1) * dv)
                marks.append(_Mark(s, 9 * edge + u + 3 * v, edge, a + (b - a) * (k + 0.5) / long + out[i]))
            ends[i] = first, len(marks) - 1
        for i in range(n):
            before, after = ends[i - 1][1], ends[i][0]
            if before < 0 or after < 0:
                continue
            u, v = flat(one.face, corners[i])
            edges = {marks[before].edge, marks[after].edge}
            quarter = (0 if LEFT in edges else 1) if UP in edges else 3 if LEFT in edges else 2
            dots.append((_Mark(s, CORNERS + 9 * quarter + _half(u) + 3 * _half(v), -1, corners[i] + out[i - 1] + out[i]), before, after))
    return marks, dots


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
    marks, dots = _outline(mine)
    found: tuple[set[int], set[int]] = (set(), set())
    for m, mark in enumerate([*marks, *(d[0] for d in dots)]):
        point, facing = mark.beyond - step, np.array(mine[mark.side].normal)
        for s in other:
            if at := _on(s, point, facing):
                found[at < 0].add(m)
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
    marks, dots = _outline(mine)
    out: list[list[int]] = [[] for _ in mine]
    for s, one in enumerate(mine):
        own = [(m, mark) for m, mark in enumerate(marks) if mark.side == s]
        out[s] = [mark.tile for m, mark in own if m not in on]
        edges = [[m in on for m, mark in own if mark.edge == e] for e in range(4)]
        if (first := _board(one)) >= 0 and out[s] and all(len(set(e)) == 1 for e in edges):
            out[s] = [first - 1 + sum(1 << e for e in range(4) if not edges[e][0])]
    for d, (mark, a, b) in enumerate(dots):
        if a in on and b in on and len(marks) + d not in on:
            out[mark.side].append(mark.tile)
    return out
