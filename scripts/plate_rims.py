"""The rim that a block's material gets where it ends: a sheet of 16 by 16 stamps, clear but for the rim, for `client/RimModel`.

Where a rim lies is told by `client/Rims` and `ship_parts/plated` alone: on every pixel of a side from which it is less than two pixels to a
place where its surface does not go on. This file only keeps the stamps they lay down to fill just those pixels. A stamp stands for places
where the surface ends, and has ink all round them. Such places are put together from `PARTS`: the plane of a side is divided into quarters,
those next to the side included, and each quarter into four triangles, one at each of its edges. `rim_stamps.json` hands the list to the game.
"""
from __future__ import annotations

from collections.abc import Callable
from functools import cache
from itertools import product
from typing import Any

import numpy as np

Ink = Callable[[str, int], "tuple[int, int, int, int] | None"]   # by the edge it lies at, and pixels from it
EDGES = ("up", "right", "down", "left")
SIZE, DEEP = 32, 2          # pixels of a side, and pixels of a rim
GRID = SIZE + 2 * DEEP      # those of a side with as many round it as count for its rim
AROUND = tuple((x, y) for y, x in product(range(-DEEP, DEEP + 1), repeat=2) if 0 < x * x + y * y <= DEEP * DEEP + 1)   # what is that near
UP, RIGHT, DOWN, LEFT = range(4)


def part(u: int, v: int, edge: int) -> int:
    """The triangle at an edge of a quarter; the side has the quarters 0 and 1 across and down, and those round it have -1 and 2."""
    return 4 * (4 * (v + 1) + u + 1) + edge


@cache
def _touching() -> np.ndarray:
    """For each pixel of the grid the triangles it lies in, as bits: on the line between two of them it lies in both."""
    out = np.zeros((GRID, GRID), object)
    half = SIZE // 2
    for y, x in np.ndindex(GRID, GRID):
        (u, a), (v, b) = divmod(x - DEEP, half), divmod(y - DEEP, half)
        a, b = 2 * a + 1 - half, 2 * b + 1 - half      # from the middle of the quarter
        out[y, x] = sum(1 << part(u, v, e) for e, in_it in enumerate((-b >= abs(a), a >= abs(b), b >= abs(a), -a >= abs(b))) if in_it)
    return out


def ends(stamp: tuple[int, ...]) -> np.ndarray:
    """The pixels of the grid where the surface ends for a stamp."""
    parts = sum(1 << p for p in stamp)
    return np.array([[t & ~parts == 0 for t in row] for row in _touching()])


def near(at: np.ndarray) -> np.ndarray:
    """All pixels of the grid from which it is not far to one of these."""
    wide, out = np.pad(at, DEEP), np.zeros((GRID, GRID), bool)
    for x, y in AROUND:
        out |= wide[DEEP + y:DEEP + y + GRID, DEEP + x:DEEP + x + GRID]
    return out


def inked(stamp: tuple[int, ...]) -> np.ndarray:
    """The pixels of a side that a stamp fills."""
    gone = ends(stamp)
    return (near(gone) & ~gone)[DEEP:-DEEP, DEEP:-DEEP]


def _corner(u: int, v: int, c: int) -> tuple[int, int]:
    """The triangles of a quarter that meet in a corner, from the upper left round by the right."""
    return part(u, v, (LEFT, UP, RIGHT, DOWN)[c]), part(u, v, c)


def _stamps() -> tuple[tuple[int, ...], ...]:
    """Whole sides and halves by the edges that end, sides cut along a diagonal, and then all the small places one by one."""
    found: list[tuple[int, ...]] = []
    for u0, v0, u1, v1 in ((0, 0, 2, 2), (0, 0, 2, 1), (1, 0, 2, 2), (0, 1, 2, 2), (0, 0, 1, 2)):
        past = ([part(u, v0 - 1, DOWN) for u in range(u0, u1)], [part(u1, v, LEFT) for v in range(v0, v1)], [part(u, v1, UP) for u in range(u0, u1)], [part(u0 - 1, v, RIGHT) for v in range(v0, v1)])
        found += [tuple(p for e in range(4) if mask >> e & 1 for p in past[e]) for mask in range(1, 16)]
    quarters = ((0, 0), (1, 0), (1, 1), (0, 1))
    for c in range(4):     # the metal lies in this corner, and may end along the two edges that meet there
        far, beside = quarters[(c + 2) % 4], (quarters[(c + 1) % 4], quarters[(c + 3) % 4])
        cut = tuple(part(*far, e) for e in range(4)) + tuple(p for q in beside for p in _corner(*q, (c + 2) % 4))
        legs = [found[(1 << e) - 1] for e in ((c + 3) % 4, c)]
        found += [cut, cut + legs[0], cut + legs[1], cut + legs[0] + legs[1]]
    places = [(u, v) for v in range(-1, 3) for u in range(-1, 3)]
    found += [tuple(part(*q, e) for e in range(4)) for q in places] + [_corner(*q, c) for q in places for c in range(4)] + [(part(*q, e),) for q in places for e in range(4)]
    kept, seen = [], set()
    for stamp in found:
        if (ink := inked(stamp)).any() and (key := (ink.tobytes(), ends(stamp).tobytes())) not in seen:
            seen.add(key)
            kept.append(tuple(sorted(stamp)))
    return tuple(kept)


STAMPS = _stamps()


def tones(stamp: tuple[int, ...]) -> dict[tuple[int, int], tuple[str, int]]:
    """For each pixel of a stamp, across and down, the edge it lies at and how far from it: the nearest place where the surface ends counts."""
    gone, out = np.pad(ends(stamp), DEEP), {}
    for y, x in np.argwhere(inked(stamp)):
        _, _, a, b = min((a * a + b * b, abs(a) >= abs(b), a, b) for a, b in AROUND if gone[y + 2 * DEEP + b, x + 2 * DEEP + a])
        out[int(x), int(y)] = (("up" if b < 0 else "down") if abs(b) >= abs(a) else "left" if a < 0 else "right"), max(abs(a), abs(b)) - 1
    return out


@cache
def _touching_finer(fine: int) -> np.ndarray:
    """As `_touching`, with so many pixels for one and one bit after the other: grid, grid, triangle."""
    half = SIZE * fine // 2
    at = np.arange(GRID * fine) - DEEP * fine
    place, off = at // half, 2 * (at % half) + 1 - half
    out = np.zeros((len(at), len(at), 64), bool)
    a, b = np.meshgrid(off, off)
    for e, in_it in enumerate((-b >= abs(a), a >= abs(b), b >= abs(a), -a >= abs(b))):
        y, x = np.nonzero(in_it)
        out[y, x, part(place[x], place[y], e)] = True
    return out


def _finer(ink: Ink, fine: int) -> np.ndarray:
    """The same sheet for a material with `fine` times as many pixels: rims as wide as before, and smoother where they end on a slant."""
    far, wide = DEEP * fine, SIZE * fine
    reach = range(-far - fine, far + fine + 1)
    around = sorted((a * a + b * b, abs(a) >= abs(b), a, b) for b in reach for a in reach if 0 < a * a + b * b <= (DEEP * DEEP + 1) * fine * fine)
    out = np.zeros((16 * wide, 16 * wide, 4), np.uint8)
    for n, stamp in enumerate(STAMPS):
        missing = np.ones(64, bool)
        missing[list(stamp)] = False
        gone = ~(_touching_finer(fine) & missing).any(2)
        room = np.pad(gone, far + fine)
        tile, left = np.zeros((wide, wide, 4), np.uint8), ~gone[far:-far, far:-far]
        for _, _, a, b in around:                                 # the nearest place where the surface ends counts
            y, x = 2 * far + fine + b, 2 * far + fine + a
            here = left & room[y:y + wide, x:x + wide]
            left &= ~here
            color = ink(("up" if b < 0 else "down") if abs(b) >= abs(a) else "left" if a < 0 else "right", (max(abs(a), abs(b)) - 1) // fine)
            if color is not None:
                tile[here] = color
        out[n // 16 * wide:(n // 16 + 1) * wide, n % 16 * wide:(n % 16 + 1) * wide] = tile
    return out


def sheet(ink: Ink, fine: int = 1) -> Any:
    """Rows of red, green, blue and alpha, first row on top; `fine` times as many pixels for a material drawn finer."""
    if fine > 1:
        return _finer(ink, fine)
    out = np.zeros((16 * SIZE, 16 * SIZE, 4), np.uint8)
    for n, stamp in enumerate(STAMPS):
        for (x, y), (edge, depth) in tones(stamp).items():
            if (color := ink(edge, depth)) is not None:
                out[n // 16 * SIZE + y, n % 16 * SIZE + x] = color
    return out
