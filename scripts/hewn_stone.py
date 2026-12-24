"""The hewn stone of the older dwarven ships at 32 pixels a block, as calm as their forged roofs.

Slabs two blocks high and two to four long, joints one pixel wide, each face of one soft warm tone; the dark one is for the heavy
courses low on a hull. One picture runs over 16 x 16 blocks and closes on both sides. Its joints lie on the edges of blocks, so where
a wall ends no sliver of a stone is left.
"""
from __future__ import annotations

from collections.abc import Callable
import functools

import numpy as np

BLOCK, WIDE = 32, 16                # pixels of a block, and blocks after which the picture repeats
SIZE = BLOCK * WIDE
TONES = {"hewn_stone": (0.462, 0.416, 0.368), "dark_hewn_stone": (0.325, 0.291, 0.258)}
SEED = {"hewn_stone": 52, "dark_hewn_stone": 53}
LONGS = {"hewn_stone": (2, 3, 4, 4), "dark_hewn_stone": (3, 4, 5)}
LEAN = {"hewn_stone": 1.0, "dark_hewn_stone": 0.5}   # how far the color of one stone may lean to the warm or the cool side
JOINT, CHIPS = 0.60, 3              # darkness of a joint, and stones with a corner broken off
WORN = (1.10, 1.03)                 # the edge where a wall ends is worn round, so a little lighter, and alike on all sides
Stone = tuple[int, int, int, int]   # left, top, long and high in blocks
Ink = Callable[[str, int], "tuple[int, int, int, int] | None"]


def courses(heights: tuple[int, ...], longs: tuple[int, ...], rng: np.random.Generator) -> list[Stone]:
    """Rows of stones round the picture; no upright joint stands over one of the row below."""
    assert sum(heights) == WIDE
    for _ in range(500):
        out: list[Stone] = []
        rows: list[set[int]] = []
        for n, high in enumerate(heights):
            banned = (rows[-1] if rows else set()) | (rows[0] if n == len(heights) - 1 else set())
            for _ in range(200):
                row, left = [], int(rng.integers(WIDE))
                x = left
                while x < left + WIDE:
                    long = int(rng.choice(longs))
                    row.append((x % WIDE, sum(heights[:n]), long, high))
                    x += long
                joints = {s[0] for s in row}
                if x == left + WIDE and not joints & banned:
                    break
            else:
                break
            out += row
            rows.append(joints)
        else:
            return out
    raise ValueError("no such wall")


def _cut(s: Stone) -> tuple[np.ndarray, np.ndarray]:
    left, top, long, high = (v * BLOCK for v in s)
    return np.ix_((top + np.arange(high)) % SIZE, (left + np.arange(long)) % SIZE)   # type: ignore[return-value]


def _clouds(high: int, long: int, rng: np.random.Generator, deep: float = 0.007) -> np.ndarray:
    """Broad, quiet clouds in few tones: no grain, or it would be wood."""
    def cloud(cell: int) -> np.ndarray:
        grid = rng.random((high // cell + 2, long // cell + 2))
        y, x = (np.arange(n)[::2] / cell for n in (high, long))
        a, b = np.floor(y).astype(int), np.floor(x).astype(int)
        v, u = (y - a)[:, None], (x - b)[None]
        v, u = v * v * (3 - 2 * v), u * u * (3 - 2 * u)
        g = lambda i, j: grid[np.ix_(a + i, b + j)]
        return (1 - v) * ((1 - u) * g(0, 0) + u * g(0, 1)) + v * ((1 - u) * g(1, 0) + u * g(1, 1))
    soft = 0.65 * cloud(20) + 0.35 * cloud(8)
    return np.kron(1 + deep * np.digitize(soft, (0.34, 0.45, 0.55, 0.66)) - 2 * deep, np.ones((2, 2)))[:high, :long]


def _chip(piece: np.ndarray, corner: int, size: int, rng: np.random.Generator) -> np.ndarray:
    """A corner that broke off: a shallow hollow with a ragged, lit edge."""
    h, w = piece.shape
    reach = size
    for i in range(size):
        if i % 2 == 0:
            reach = max(2, size - i + int(rng.integers(-2, 2)))
        y = 1 + i if corner < 2 else h - 2 - i
        for j in range(reach):
            piece[y, 1 + j if corner % 2 == 0 else w - 2 - j] = 0.80 if j < reach - 1 else 1.12
    return piece


@functools.cache
def picture(name: str) -> np.ndarray:
    rng = np.random.default_rng(SEED[name])
    stones = courses((2,) * 8, LONGS[name], rng)
    share, color = np.ones((SIZE, SIZE)), np.ones((SIZE, SIZE, 3)) * np.array(TONES[name])
    for s in stones:
        share[_cut(s)] = _clouds(s[3] * BLOCK, s[2] * BLOCK, rng)
    tones = rng.permutation(np.linspace(0.955, 1.045, len(stones)))
    for n, s in enumerate(stones):
        color[_cut(s)] *= 1 + np.array((0.010, 0.0, -0.012)) * rng.uniform(-1, 1) * LEAN[name]
        piece = share[_cut(s)] * tones[n]
        piece *= np.linspace(1.015, 0.975, len(piece))[:, None]     # a breath of shade towards the foot
        piece[1] *= 1.13
        piece[:, 1] *= 1.06
        piece[-1] *= 0.90
        piece[:, -1] *= 0.94
        piece[0] = piece[:, 0] = JOINT
        share[_cut(s)] = piece
    for n in rng.choice(len(stones), CHIPS, replace=False):
        share[_cut(stones[n])] = _chip(share[_cut(stones[n])], int(rng.integers(4)), 6, rng)
    return np.clip(share[..., None] * color * 255 + 0.5, 0, 255).astype(np.uint8)


def ink(name: str) -> Ink:
    def at(side: str, depth: int) -> tuple[int, int, int, int] | None:
        return (*np.clip(np.array(TONES[name]) * WORN[depth] * 255 + 0.5, 0, 255).astype(int).tolist(), 255) if depth < len(WORN) else None
    return at
