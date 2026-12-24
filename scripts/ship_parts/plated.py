"""Plates that run over many blocks, with a rim where their metal ends, for pictures outside the game.

The same rule as `client/Rims`, `client/PictureModel` and `client/RimModel`: the picture lies by the block's place, and a rim lies on every pixel
from which it is less than two pixels to a place where the surface does not go on, or is covered by the same metal. It asks nothing but the
outlines of the shapes, those of the neighbours with the same rim included. Everything here is in the game's axes.
"""
from __future__ import annotations

from collections.abc import Callable
from functools import cache
from itertools import product
from typing import NamedTuple

import numpy as np

from plate_rims import DEEP, GRID, SIZE, STAMPS, ends, inked, near
from ship_parts.game_textures import SIDES

NEAR, FLAT = 0.01, 1e-3
ROUND = ("north", "east", "south", "west")
AROUND = tuple(product((-1, 0, 1), repeat=3))
Near = Callable[[tuple[int, int, int]], "tuple[Side, ...] | None"]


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
    if abs(n[1]) < FLAT and abs(abs(n[0]) - abs(n[2])) < FLAT:   # the long side of a wedge counts as the first of the two it looks between, clockwise
        face = next(f for f, after in zip(ROUND, ROUND[1:] + ROUND[:1]) if min(np.dot(n, SIDES[f][0]), np.dot(n, SIDES[after][0])) > 0)
        return Side(face, tuple(tuple(map(float, c)) for c in kept), tuple(map(float, n)))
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
        row = blocks if abs(s.normal[1]) < FLAT else steps(blocks, float(np.dot(s.normal, way)))   # on a wedge one block of the picture lies stretched
        out.append((int(np.dot(way, at)) % row + 0.5 + (np.asarray(corners) - 0.5) @ np.array(way, float)) / row)
    return np.stack(out, 1)


TINY = 1e-4


@cache
def _pixels(s: Side) -> np.ndarray:
    """Where the pixels of a side and those round it lie in its plane, rows first."""
    out, right, down = (np.array(v, float) for v in SIDES[s.face])
    at = (np.arange(GRID) - DEEP + 0.5) / SIZE - 0.5
    flat_ = 0.5 + at[None, :, None] * right + at[:, None, None] * down
    normal = np.array(s.normal)
    return flat_ + (((np.array(s.corners[0]) - flat_) @ normal) / float(out @ normal))[..., None] * out


@cache
def _inward(s: Side) -> list[tuple[np.ndarray, np.ndarray]]:
    """For each edge of a side one end, and the way into the side."""
    ways = [np.cross(s.normal, np.subtract(b, a)) for a, b in zip(s.corners, s.corners[1:] + s.corners[:1])]
    return [(np.array(a), way / np.linalg.norm(way)) for a, way in zip(s.corners, ways)]


def _within(s: Side, points: np.ndarray, line: bool) -> np.ndarray:
    """Which points of its plane lie in a side; those on its outline count if `line` says so."""
    out = np.ones(points.shape[:-1], bool)
    for at, way in _inward(s):
        out &= points @ way > at @ way + (-TINY if line else TINY)
    return out


@cache
def _met(mine: Side, other: tuple[Side, ...], step: tuple[int, int, int]) -> tuple[np.ndarray, np.ndarray]:
    """The pixels of a side's plane on which a shape goes on with the surface, and those it covers."""
    points, normal = _pixels(mine) - step, np.array(mine.normal)
    on, over = np.zeros((GRID, GRID), bool), np.zeros((GRID, GRID), bool)
    if (points.max((0, 1)) < -TINY).any() or (points.min((0, 1)) > 1 + TINY).any():
        return on, over     # nothing of that block reaches here
    start, nearest = points + NEAR * normal, np.full((GRID, GRID), np.inf)
    inside = np.zeros((GRID, GRID), bool)     # the first side that a line from there meets is seen from behind: models leave out sides that lie buried
    for s in other:
        turn, off = float(np.dot(s.normal, normal)), (np.array(s.corners[0]) - start) @ np.array(s.normal)
        if abs(turn) > 1 - TINY and abs(float((points[0, 0] - s.corners[0]) @ np.array(s.normal))) < TINY:
            (on if turn > 0 else over)[_within(s, points, turn > 0)] = True
        if abs(turn) > TINY:
            far = off / turn
            hit = (far >= 0) & (far < nearest) & _within(s, start + far[..., None] * normal, False)
            nearest[hit], inside[hit] = far[hit], turn > 0
    return on, over | inside


@cache
def _stamps() -> tuple[np.ndarray, np.ndarray]:
    """For each stamp in a row of its own the pixels without surface that it stands for, and those of the side that it fills."""
    return tuple(np.array([of(stamp).ravel() for stamp in STAMPS], np.float32) for of in (ends, inked))


def rim(mine: tuple[Side, ...], near_: Near) -> list[tuple[np.ndarray, np.ndarray, np.ndarray]]:
    """For each side the pixels where its surface goes on, round it too, those of it that are seen, and those of them that have a rim: from which
    it is less than two pixels to a place where the surface does not go on."""
    out = []
    for s in mine:
        on, over = np.zeros((GRID, GRID), bool), np.zeros((GRID, GRID), bool)
        for step in AROUND:
            if (other := mine if step == (0, 0, 0) else near_(step)) is not None:
                more, hidden = _met(s, other, step)
                on |= more
                over |= hidden
        goes = on & ~over
        seen = goes & _within(s, _pixels(s), True)
        out.append((goes, seen[DEEP:-DEEP, DEEP:-DEEP], (seen & near(~goes))[DEEP:-DEEP, DEEP:-DEEP]))
    return out


_KNOWN: dict[tuple[int, ...], tuple[tuple, list[list[int]]]] = {}     # by the shapes round a block, which stay the same objects; they are kept with it


def rims(mine: tuple[Side, ...], near_: Near) -> list[list[int]]:
    """The stamps to lay on each side; `near_` gives the sides of a neighbour with the same rim, by its place. One may be laid where the surface
    does not go on in any of its places, and the one that fills most comes first."""
    around = tuple(mine if step == (0, 0, 0) else near_(step) for step in AROUND)
    key = tuple(map(id, around))
    if key not in _KNOWN:
        _KNOWN[key] = around, [_lay(goes, want) for goes, _, want in rim(mine, dict(zip(AROUND, around)).get)]
    return _KNOWN[key][1]


def _lay(goes: np.ndarray, want: np.ndarray) -> list[int]:
    laid: list[int] = []
    if not want.any():
        return laid
    gone, ink = _stamps()
    fits, left = gone @ goes.ravel().astype(np.float32) == 0, want.ravel().astype(np.float32)
    while left.any():
        fills = np.where(fits, ink @ left, 0)
        n = int(fills.argmax())
        if not fills[n]:
            raise ValueError(f"no stamp of plate_rims.py fills {np.argwhere(want)[:5].tolist()} of a side")
        laid.append(n)
        left = left * (1 - ink[n])
    return laid
