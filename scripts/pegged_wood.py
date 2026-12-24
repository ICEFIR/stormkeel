"""Ship's planking of the humans in three woods, at 32 pixels a block: a broad and a narrow board in turn, with wooden pegs where a board ends.

One picture runs over 8 x 8 blocks and closes on both sides. Every board has a tone and a grain of its own. From afar the woods
are as light and as warm as the planks of the game, so that they stand beside its doors and fences.
"""
from __future__ import annotations

from typing import Any

BLOCK, WIDE = 32, 8          # pixels of a block, and blocks after which the picture repeats
BOARDS = (20, 12)            # pixels of the broad and the narrow board; together one block
WOODS = {"pegged_spruce": (115, 85, 49), "pegged_dark_oak": (67, 43, 20), "pegged_oak": (162, 131, 79)}   # the mean of each
SEAM, LIT, SHADE = 0.66, 1.17, 0.90
WARMTH = 0.35                # how much more red than blue stays in a dark line


def _board(high: int, long: int, tone: float, rng: Any) -> Any:
    """One board as shares of its wood's color: grain along it, now and then a knot, pegs at both ends."""
    import numpy as np
    b = np.full((high, long), tone)
    for _ in range(high * long // 90):                       # short streaks, some fading below
        y, wide = rng.integers(2, high - 2), rng.integers(8, 30)
        x, k = rng.integers(3, max(4, long - wide - 3)), rng.choice((-0.09, -0.06, -0.05, 0.05, 0.07))
        b[y, x:x + wide] += k
        if rng.random() < 0.5:
            b[y + 1, x + 3:x + wide - 2] += k / 2
    for x in range(int(rng.integers(20, 60)), long - 16, 70):   # knots, with the grain bent round them
        if high > 12 and rng.random() < 0.6:
            y = rng.integers(6, high - 6)
            b[y, x - 1:x + 2] -= 0.22
            b[y - 1, x - 3:x + 4] -= 0.08
            b[y + 1, x - 3:x + 4] -= 0.08
    b[1] *= LIT
    b[-1] *= SHADE
    for x in (5, long - 6):
        for y in (4, high - 5):
            b[y:y + 2, x:x + 2] = 0.72 * tone
            b[y, x] = 1.22 * tone
    b[:, 1] *= 1.08
    b[0] = b[:, 0] = SEAM * tone
    return b


def _shares() -> Any:
    import numpy as np
    size, rng = BLOCK * WIDE, np.random.default_rng(11)
    out, top, last = np.empty((size, size)), 0, 0
    tones = iter(rng.permutation(np.linspace(0.93, 1.07, 2 * WIDE * len(BOARDS))))
    for row in range(WIDE * len(BOARDS)):
        high = BOARDS[row % len(BOARDS)]
        start = (last + int(rng.integers(60, 100))) % size   # no end stands near the one above
        last, first = start, int(rng.integers(100, 157))     # two boards a row, each three to five blocks long
        line = np.concatenate([_board(high, long, next(tones), rng) for long in (first, size - first)], axis=1)
        out[top:top + high] = np.roll(line, start, axis=1)
        top += high
    return out / out.mean()


def picture(wood: str) -> Any:
    """Rows from the top, 256 x 256 x 3, from 0 to 255."""
    import numpy as np
    s = _shares()[..., None]
    warm = s ** (1 + WARMTH * np.array((-0.5, 0.0, 0.5)))    # dark lines turn to red, never to grey
    warm /= warm.mean((0, 1))
    return np.clip(warm * np.array(WOODS[wood]) + 0.5, 0, 255).astype(np.uint8)
