"""The forged plates of the dwarves: dark, warm iron and bronze at 32 pixels a block.

One picture runs over 8 x 8 blocks and closes on both sides. Its plates are 4 blocks wide and 2 high and lie like bricks: thin
joints, small rivets along the long ones, an upper edge rubbed bright, a little soot low down, and a tone of its own for every
plate. Where the metal ends it has a narrow rim. Parts that turn wear a single small plate instead.
"""
from __future__ import annotations

from collections.abc import Callable
import functools

import numpy as np

BLOCK, WIDE = 32, 8                 # pixels of a block, and blocks after which the picture repeats
PLATE = (4, 2)                      # blocks of a plate, along and up
METALS = {"dark_iron": (0.242, 0.215, 0.194), "dark_bronze": (0.348, 0.228, 0.123), "worn_iron": (0.291, 0.262, 0.238), "old_bronze": (0.288, 0.193, 0.114)}
JOINT, SEAM = 0.55, 0.52            # darkness of a joint between two plates, and of the outermost line of the rim
BRONZE = ("dark_bronze", "old_bronze")   # smoother than iron, with a brighter upper edge: long dark strokes would read as the grain of wood
LIT = {"up": 1.55, "left": 1.30, "right": 0.84, "down": 0.72}   # second line of the rim: light falls from above and from the left
RIVET = ((0, 0, 1.34), (1, 0, 1.18), (0, 1, 1.12), (1, 1, 0.66), (2, 1, 0.80), (1, 2, 0.74))   # its pixels and their shares of the plate's tone

Ink = Callable[[str, int, int], "tuple[int, int, int, int] | None"]


def _color(metal: str, share: np.ndarray | float) -> np.ndarray:
    return np.clip(np.asarray(share)[..., None] * METALS[metal] * 255 + 0.5, 0, 255).astype(np.uint8)


def _dents(shares: np.ndarray, count: int, rng: np.random.Generator) -> None:
    """Marks of the hammer on bronze: small round dents, each a touch lighter above and darker below."""
    size = len(shares)
    for _ in range(count):
        x, y, k = rng.integers(size), rng.integers(size), rng.choice((0.02, 0.03))
        for row, half, share in ((0, 1, 1 + k), (1, 2, 1 + k / 2), (2, 1, 1 - k)):
            shares[(y + row) % size, (x + np.arange(-half, half + 1)) % size] = share


def _strokes(shares: np.ndarray, count: int, rng: np.random.Generator) -> None:
    """Marks of the hammer: short level strokes, some with their counterpart below. They run on over the edges of the picture."""
    size = len(shares)
    for _ in range(count):
        x, y, long, k = rng.integers(size), rng.integers(size), rng.integers(5, 14), rng.choice((0.935, 0.95, 1.05, 1.07))
        shares[y, (x + np.arange(long)) % size] = k
        if rng.random() < 0.5:
            shares[(y + 1) % size, (x + np.arange(1, long - 1)) % size] = 1 + (1 - k) * 0.6


@functools.cache
def _shares(bronze: bool) -> np.ndarray:
    """The picture as shares of the metal's own color."""
    size, (w, h), rng = BLOCK * WIDE, (PLATE[0] * BLOCK, PLATE[1] * BLOCK), np.random.default_rng(7)
    rows, along = size // h, size // w
    tones = rng.permutation(np.linspace(0.94, 1.05, rows * along))
    out = np.ones((size, size))
    (_dents if bronze else _strokes)(out, 620, rng)
    for n, tone in enumerate(tones):
        row, place = divmod(n, along)
        ys, xs = (row * h + np.arange(h)) % size, (place * w + row % 2 * w // 2 + np.arange(w)) % size
        plate = out[np.ix_(ys, xs)]
        y, x = np.mgrid[:h, :w]
        plate *= tone * (1 - 0.11 * np.clip((y - h + 18) / 18, 0, None) * (1 + 0.5 * ((x * 7 + y * 3) % 5 == 0)))
        plate[:, -1] *= 0.88
        plate[-1] *= 0.80
        plate[:, 1] *= 1.20
        plate[1] *= np.where((np.arange(w) * 5 + row * 11) % 23 < 15, *((1.60, 1.40) if bronze else (1.42, 1.22)))
        if bronze:
            plate[2] *= 1.15
        plate[0] = plate[:, 0] = JOINT
        for left in range(8, w, 16):
            for top in (5, h - 7):
                for i, j, k in RIVET:
                    plate[top + j, left + i - 1] = tone * k
        out[np.ix_(ys, xs)] = plate
    return out


def picture(metal: str) -> np.ndarray:
    """Rows from the top, 256 x 256 x 3, from 0 to 255."""
    return _color(metal, _shares(metal in BRONZE))


def ink(metal: str) -> Ink:
    """Color of a pixel of the rim by its side, its depth from the edge and its place along it; None where the picture shows."""
    def at(side: str, depth: int, along: int) -> tuple[int, int, int, int] | None:
        if depth > 1:
            return None
        return (*_color(metal, SEAM if not depth else 1.75 if side == "up" and metal in BRONZE else LIT[side]).tolist(), 255)
    return at


def tile(metal: str) -> np.ndarray:
    """One small plate of 32 x 32 with its own edge and four rivets, for teeth and other parts that turn."""
    out, last = np.ones((BLOCK, BLOCK)), BLOCK - 1
    (_dents if metal in BRONZE else _strokes)(out, 9, np.random.default_rng(3))
    for depth, share in ((2, {"up": 1.16, "left": 1.08, "right": 0.94, "down": 0.88}), (1, LIT), (0, dict.fromkeys(LIT, SEAM))):
        inner = slice(depth, last - depth + 1)
        out[inner, depth], out[inner, last - depth] = share["left"], share["right"]
        out[last - depth, inner], out[depth, inner] = share["down"], share["up"]
    for left in (6, BLOCK - 8):
        for top in (6, BLOCK - 8):
            for i, j, k in RIVET:
                out[top + j, left + i - 1] = k
    return _color(metal, out)
