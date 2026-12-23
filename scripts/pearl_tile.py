"""The fae pearl: one picture of 16 by 16 blocks that repeats without a seam. A block shows the part that belongs to its place, so white,
rose and blue drift slowly over a wall. Its shades are those of the Fae Queen's gun barrels."""
from __future__ import annotations

from typing import Any

BLOCKS = 16
WHITE, ROSE, BLUE = (0.88, 0.87, 0.885), (0.92, 0.80, 0.845), (0.76, 0.85, 0.95)
JOINT = 0.95   # the line at the end of each block


def picture() -> Any:
    """Rows of red, green and blue from 0 to 255, first row on top."""
    import numpy as np
    white, rose, blue = (np.array(c) for c in (WHITE, ROSE, BLUE))
    shades = np.array([white, white * 0.955, *(white + (tint - white) * u for tint in (rose, blue) for u in (0.28, 0.5))])
    dice, wide = np.random.default_rng(21), 16 * BLOCKS
    ink = -np.ones((wide, wide), int)
    for y in range(wide):
        x = 0
        while x < wide:   # short dashes, one or two pixels high
            long = int(dice.integers(2, 6))
            u, v = (x + long / 2) / wide * 2 * np.pi, y / wide * 2 * np.pi
            tide = 0.40 * np.sin(2 * u + v) + 0.35 * np.sin(u - 3 * v + 1.3) + 0.35 * np.sin(3 * u + 2 * v + 4.0)   # above 0 rose, below blue
            pick, high, tint = dice.random(), dice.random() < 0.45, 2 if tide > 0 else 4
            if abs(tide) > 0.34:
                k = tint + 1 if pick < 0.12 * min(1, abs(tide) * 1.6) else tint if pick < 0.52 else 1 if pick < 0.64 else 0
            else:
                k = 1 if pick < 0.15 else tint if pick < 0.15 + 0.45 * abs(tide) else 0
            for a in range(x, min(wide, x + long)):
                if ink[y, a] < 0:
                    ink[y, a] = k
                    if high and y + 1 < wide:
                        ink[y + 1, a] = k
            x += long
    out = shades[ink]
    out[15::16] *= JOINT
    out[:, 15::16] *= JOINT
    return (np.clip(out, 0, 1) * 255).round().astype(np.uint8)
