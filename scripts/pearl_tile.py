"""The fae pearl: one picture of 16 by 16 blocks that repeats without a seam. A block shows the part that belongs to its place, so white,
rose and blue drift slowly over a wall, wide and pale and without any edge.

Lamps in the game take about a tenth of the green and a quarter of the blue. The white is a little cool to make up for part of that: a hair
bluish by day, as mother-of-pearl is, and pale cream under lamps instead of beige.
"""
from __future__ import annotations

from typing import Any

BLOCKS = 16
WHITE = (0.90, 0.923, 0.970)
ROSE, BLUE = (1.03, 0.93, 0.965), (0.89, 0.975, 1.02)   # what a full cloud makes of the white
JOINT = 0.95   # the line at the end of each block


def picture(white: tuple[float, float, float] = WHITE) -> Any:
    """Rows of red, green and blue from 0 to 255, first row on top."""
    import numpy as np
    base = np.array(white)
    shades = np.array([base, base * 0.968, *(base * (1 + (np.array(tint) - 1) * u) for tint in (ROSE, BLUE) for u in (0.4, 0.65))])
    dice, wide = np.random.default_rng(21), 16 * BLOCKS
    ink = -np.ones((wide, wide), int)
    for y in range(wide):
        x = 0
        while x < wide:   # short dashes, one or two pixels high
            long = int(dice.integers(2, 6))
            u, v = (x + long / 2) / wide * 2 * np.pi, y / wide * 2 * np.pi
            tide = 0.75 * np.sin(u + v + 0.4) + 0.35 * np.sin(2 * u - v + 2.1)   # above 0 rose, below blue
            pick, high, tint = dice.random(), dice.random() < 0.45, 2 if tide > 0 else 4
            drift = abs(tide) / 1.1   # none where rose turns to blue, and slowly more on either side
            k = tint + 1 if pick < 0.30 * drift * drift else tint if pick < 0.85 * drift else 1 if pick > 0.92 else 0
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


GREY = (0.62, 0.65, 0.725)   # the tiles of a floor: about two thirds of the white, as cool as it


def tiles(size: int = 32) -> Any:
    """Grey pearl for floors, `size` pixels a block: tiles of 2 by 2 blocks with a thin joint on every even line, and the clouds of the pearl far paler."""
    import numpy as np
    wide = size * BLOCKS
    v, u = (np.mgrid[0:wide, 0:wide] + 0.5) / wide * 2 * np.pi
    flow = 0.10 * np.sin(5 * u + 3 * v + 0.3) + 0.08 * np.sin(3 * u - 7 * v + 1.9) + 0.05 * np.sin(11 * u + 4 * v + 4.2)
    tide = 0.75 * np.sin(u + v + 0.4 + flow) + 0.35 * np.sin(2 * u - v + 2.1 + 1.3 * flow)   # above 0 rose, below blue
    drift = np.round(np.clip(abs(tide) / 1.1, 0, 1) * 5) / 5 * 0.45
    tint = np.where(tide[..., None] > 0, np.array((1.02, 0.965, 0.985)), np.array((0.95, 0.985, 1.01)))
    out = np.array(GREY) * (1 + (tint - 1) * drift[..., None])
    left = 2 - (np.arange(wide) + 0.5) / size % 2   # blocks to the end of the tile
    line = np.where(left < 1 / 32, 0.915, np.where((left < 1 / 16) & (size > 16), 0.975, 1))
    out *= np.minimum(line[None, :], line[:, None])[..., None]
    return (np.clip(out, 0, 1) * 255).round().astype(np.uint8)
