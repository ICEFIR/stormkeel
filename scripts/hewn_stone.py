"""The hewn stone of the older dwarven ships at 32 pixels a block: large rough blocks with a smooth margin, laid as masonry.

One picture runs over 16 x 16 blocks and closes on both sides. It is drawn from a relief, lit from above and from the left, at twice its
size. All joints are cut
straight and lie on the edges of blocks, so where a wall ends no sliver of a stone is left. The dark one is for the foot of walls and low on a hull.
"""
from __future__ import annotations

from collections.abc import Callable
import functools

import numpy as np

BLOCK, WIDE = 32, 16                # pixels of a block, and blocks after which the picture repeats
FINE = 2 * BLOCK                    # those it is drawn with; all lengths below are counted in these
SIZE = FINE * WIDE
TONES = {"hewn_stone": (0.285, 0.286, 0.293), "dark_hewn_stone": (0.206, 0.207, 0.213)}
SEEDS = {"hewn_stone": 65, "dark_hewn_stone": 66}
HEIGHTS, LONGS = (2, 1, 2, 2, 1, 2, 1, 2, 1, 2), (2, 3, 3, 4)   # of the courses, and of the stones in them
MARGIN = 8                          # pixels of the smooth margin round a stone
CLOUDS, SPREAD = 0.03, 0.042        # how much the tone wanders within a stone, and from stone to stone
WORN = (1.14, 1.04)                 # the edge where a wall ends is worn round, so a little lighter, and alike on all sides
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


def _noise(cells: int, rng: np.random.Generator, across: int = 1) -> np.ndarray:
    """Smooth random hills round the picture, so many cells along it; `across` stretches them sideways."""
    grid = rng.random((cells, max(1, cells // across)))
    def axis(n: int) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
        at = np.arange(SIZE) * n / SIZE
        low = at.astype(int)
        part = at - low
        return low % n, (low + 1) % n, part * part * (3 - 2 * part)
    a, b, v = axis(grid.shape[0])
    c, d, u = axis(grid.shape[1])
    v, u = v[:, None], u[None]
    return (1 - v) * ((1 - u) * grid[np.ix_(a, c)] + u * grid[np.ix_(a, d)]) + v * ((1 - u) * grid[np.ix_(b, c)] + u * grid[np.ix_(b, d)]) - 0.5


class _Face:
    """One stone: its height in pixels, its tone, and the marks on it."""

    def __init__(self, long: int, high: int, hills: np.ndarray, rng: np.random.Generator) -> None:
        self.h, self.w, self.hills, self.rng = high * FINE, long * FINE, hills, rng
        self.y, self.x = np.mgrid[:self.h, :self.w]
        self.edge = np.minimum(np.minimum(self.y, self.h - 1 - self.y), np.minimum(self.x, self.w - 1 - self.x)).astype(float)
        self.inner = np.clip((self.edge - MARGIN) / 4, 0, 1)
        self.marks = np.ones((self.h, self.w))
        self.facets(high * long * 7)
        self.margin()
        self.pores(int(rng.integers(3, 7) * high * long / 4))
        if rng.random() < 0.25:
            self.crack()
        for _ in range(int(rng.integers(0, 3))):
            self.nick()
        if rng.random() < 0.22:
            self.corner()

    def facets(self, count: int) -> None:
        """What the hammer left: broad planes that lean this way and that, standing out over the margin."""
        y, x, rng = self.y, self.x, self.rng
        py, px = rng.uniform(0, self.h, count), rng.uniform(0, self.w, count)
        nearest, facet = np.full((self.h, self.w), np.inf), np.zeros((self.h, self.w), int)
        for k in range(count):
            far = (y - py[k] + 7 * self.hills) ** 2 * 1.8 + (x - px[k] + 7 * self.hills) ** 2
            facet, nearest = np.where(far < nearest, k, facet), np.minimum(far, nearest)
        lean = rng.uniform(-1, 1, (2, count))
        face = 1.5 * self.hills * (0.25 + 0.75 * self.inner) + self.inner * (3.0 + 0.20 * lean[0][facet] * (y - py[facet]) + 0.16 * lean[1][facet] * (x - px[facet])) + self.inner * self.hills
        self.height = np.where((y < 2) | (x < 2), -3.0, np.where(self.edge < 2, -0.9, np.maximum(face, -0.6)))   # cut straight, with the joint above and to the left
        self.tone = 1 + self.inner * (0.085 * lean[0][facet] + 0.03 * lean[1][facet])

    def margin(self) -> None:
        """Short strokes of the chisel."""
        self.marks[(self.edge >= 2) & (self.edge < MARGIN) & ((self.x + self.y // 2 + int(self.rng.integers(7))) % 7 < 2) & (self.hills > -0.25)] = 0.93

    def pores(self, count: int) -> None:
        for _ in range(count):
            y, x = int(self.rng.integers(MARGIN + 2, self.h - MARGIN - 3)), int(self.rng.integers(MARGIN + 2, self.w - MARGIN - 4))
            wide = int(self.rng.integers(1, 4))
            self.marks[y, x:x + wide] = 0.62
            self.marks[y + 1, x:x + wide] = 1.14

    def crack(self) -> None:
        """A fine one that starts at the upper edge."""
        x, step = int(self.rng.integers(self.w // 5, 4 * self.w // 5)), int(self.rng.choice((-1, 1)))
        for y in range(2, 2 + int(self.h * self.rng.uniform(0.35, 0.8))):
            self.marks[y, x] = 0.60
            self.marks[y, x + 1] = min(self.marks[y, x + 1], 1.10)
            if self.rng.random() < 0.45:
                x = int(np.clip(x + (step if self.rng.random() < 0.75 else -step), 4, self.w - 5))

    def nick(self) -> None:
        """A small piece out of an edge."""
        flat, size, first = bool(self.rng.random() < 0.6), int(self.rng.integers(3, 7)), bool(self.rng.integers(2))
        along = int(self.rng.integers(FINE // 4, (self.w if flat else self.h) - FINE // 4))
        way, across, end = (self.x, self.y, self.h) if flat else (self.y, self.x, self.w)
        far = (across if first else end - 1 - across) * 1.7 + abs(way - along)
        self.height = np.where((far < size + 1.5 * self.hills) & (self.edge >= 1), np.minimum(self.height, -2.0), self.height)

    def corner(self) -> None:
        """A corner knocked off."""
        size, low, last = int(self.rng.integers(7, 14)), bool(self.rng.integers(2)), bool(self.rng.integers(2))
        far = (self.h - 1 - self.y if low else self.y) * 1.2 + (self.w - 1 - self.x if last else self.x) + 4 * self.hills
        self.height = np.where(far < size, np.minimum(self.height, -2.2 + 0.10 * far), self.height)


@functools.cache
def picture(name: str) -> np.ndarray:
    rng = np.random.default_rng(SEEDS[name])
    stones = courses(HEIGHTS, LONGS, rng)
    clouds = 0.55 * _noise(20, rng) + 0.3 * _noise(52, rng) + 0.15 * _noise(120, rng)
    hills = 1.6 * _noise(40, rng, 2) + 0.9 * _noise(96, rng) + 0.55 * _noise(200, rng) + 0.40 * _noise(400, rng) + 0.25 * (rng.random((SIZE, SIZE)) - 0.5)
    height, share, lean = np.zeros((SIZE, SIZE)), np.ones((SIZE, SIZE)), np.zeros((SIZE, SIZE))
    levels = rng.permutation(np.linspace(-1, 1, len(stones)))
    for n, (left, top, long, high) in enumerate(stones):
        at = np.ix_((top * FINE + np.arange(high * FINE)) % SIZE, (left * FINE + np.arange(long * FINE)) % SIZE)
        dy, dx = (int(v) for v in rng.integers(SIZE, size=2))      # each stone is cut out of another place of the rock
        own = np.ix_((dy + np.arange(high * FINE)) % SIZE, (dx + np.arange(long * FINE)) % SIZE)
        face = _Face(long, high, hills[own], rng)
        height[at] = face.height
        share[at] = face.tone * face.marks * (1 + SPREAD * levels[n] + CLOUDS * np.digitize(clouds[own], (-0.10, 0.0, 0.10)) - 1.5 * CLOUDS)
        lean[at] = rng.uniform(-1, 1)
    slope = 0.62 * (height - np.roll(height, 1, 0)) + 0.38 * (height - np.roll(height, 1, 1))   # a step up, seen from above and from the left, is lit
    share *= 1 + np.clip(slope * 0.125, -0.34, 0.26)
    share *= np.where(height <= -2.6, 0.50, np.where(height < -1.5, 0.70, np.where(height < -0.8, 0.80, 1)))
    share, lean = (v.reshape(WIDE * BLOCK, 2, WIDE * BLOCK, 2).mean((1, 3)) for v in (share, lean))
    soft = sum(np.roll(share, way, axis) for axis in (0, 1) for way in (1, -1)) / 4
    share = np.where(share < 0.6, share, np.clip(share + 0.35 * (share - soft), 0.55, 1.4))   # as crisp as if drawn at this size
    color = np.array(TONES[name]) * (1 + lean[..., None] * np.array((0.004, 0.0, -0.004)))
    return np.clip(share[..., None] * color * 255 + 0.5, 0, 255).astype(np.uint8)


def ink(name: str) -> Ink:
    def at(side: str, depth: int) -> tuple[int, int, int, int] | None:
        return (*np.clip(np.array(TONES[name]) * WORN[depth] * 255 + 0.5, 0, 255).astype(int).tolist(), 255) if depth < len(WORN) else None
    return at
