"""The rim that a block's material gets where it ends: one sheet of 16 by 16 tiles, clear but for the rim, for `client/RimModel`.

The place of each tile in the sheet follows `client/Rims`. Points lie on a grid of half blocks, three by three on a side: number across
plus three times number down. Edges are up, right, down and left of the metal, seen from outside.

      0 to  35  half an edge: 9 for each edge, by the end of it that lies further up or left
     36 to  71  a dot in an inner corner: 9 for each quarter of the point that the metal fills, by the point; from lower right round by the lower left
     72 to  86  a full side, by the edges that have a rim: 1, 2, 4 and 8 in turn, less one
     87 to 167  a slanted edge: 9 times its first point plus its last, against the clock
    168 to 227  the upper, right, lower and left half of a side: 15 for each, by its edges as above, less one
"""
from __future__ import annotations

from collections.abc import Callable
from typing import Any

import numpy as np

Ink = Callable[[str, int, int], "tuple[int, int, int, int] | None"]   # by edge, pixels from it, and place along it in the block
EDGES = ("up", "right", "down", "left")
CORNERS, WHOLE, SLANTS, HALVES = 36, 72, 87, 168


def _edge(edge: str, u: int, v: int, long: int, size: int) -> dict[tuple[int, int], tuple[int, int]]:
    """Depth and place along the edge for each pixel under a stretch of `long` halves that begins at the point `u`, `v`."""
    half, out = size // 2, {}
    for k in range(half * long):
        for depth in range(half):
            x, y = (u * half + k, v * half + depth if edge == "up" else v * half - 1 - depth) if edge in ("up", "down") else (u * half + depth if edge == "left" else u * half - 1 - depth, v * half + k)
            if 0 <= x < size and 0 <= y < size:
                out[x, y] = depth, x if edge in ("up", "down") else y
    return out


def sheet(ink: Ink, size: int = 32) -> Any:
    """Rows of red, green, blue and alpha, first row on top."""
    out = np.zeros((16 * size, 16 * size, 4), np.uint8)
    half = size // 2

    def put(tile: int, x: int, y: int, edge: str, depth: int, along: int) -> None:
        if (color := ink(edge, depth, along)) is not None:
            out[tile // 16 * size + y, tile % 16 * size + x] = color

    def board(tile: int, mask: int, u0: int, v0: int, u1: int, v1: int) -> None:
        """A side between two points with a rim on the edges of the mask; where two of them meet, the nearer one counts."""
        near: dict[tuple[int, int], tuple[int, int, str, int]] = {}
        for n, (edge, u, v, long) in enumerate((("up", u0, v0, u1 - u0), ("right", u1, v0, v1 - v0), ("down", u0, v1, u1 - u0), ("left", u0, v0, v1 - v0))):
            if mask >> n & 1:
                for at, (depth, along) in _edge(edge, u, v, long, size).items():
                    near[at] = min(near.get(at, (size, 0, "", 0)), (depth, (0, 3, 1, 2)[n], edge, along))
        for (x, y), (depth, _, edge, along) in near.items():
            put(tile, x, y, edge, depth, along)

    for n, edge in enumerate(EDGES):
        for u in range(3):
            for v in range(3):
                for (x, y), (depth, along) in _edge(edge, u, v, 1, size).items():
                    put(9 * n + u + 3 * v, x, y, edge, depth, along)
    for quarter, (dx, dy) in enumerate(((1, 1), (-1, 1), (-1, -1), (1, -1))):
        for u in range(3):
            for v in range(3):
                for i in range(half):
                    for j in range(half):
                        x, y = u * half + (i if dx > 0 else -1 - i), v * half + (j if dy > 0 else -1 - j)
                        if 0 <= x < size and 0 <= y < size:   # the rims of both neighbours meet here: the further edge counts
                            across = i > j
                            put(CORNERS + 9 * quarter + u + 3 * v, x, y, ("left" if dx > 0 else "right") if across else "up" if dy > 0 else "down", max(i, j), y if across else x)
    for mask in range(1, 16):
        board(WHOLE + mask - 1, mask, 0, 0, 2, 2)
        for n, corners in enumerate(((0, 0, 2, 1), (1, 0, 2, 2), (0, 1, 2, 2), (0, 0, 1, 2))):
            board(HALVES + 15 * n + mask - 1, mask, *corners)
    for a in range(9):
        for b in range(9):
            (u0, v0), (u1, v1) = (a % 3, a // 3), (b % 3, b // 3)
            if u0 == u1 or v0 == v1:
                continue
            long = np.hypot(u1 - u0, v1 - v0)
            du, dv = (u1 - u0) / long, (v1 - v0) / long
            for x in range(min(u0, u1) * half, max(u0, u1) * half):
                for y in range(size):
                    depth = du * (v0 * half - y - 0.5) + dv * (x + 0.5 - u0 * half)   # against the clock, the metal lies on the left
                    if depth >= 0:
                        put(SLANTS + 9 * a + b, x, y, "up" if du < 0 else "down", int(depth), x)
    return out
