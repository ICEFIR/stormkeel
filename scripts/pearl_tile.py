"""The fae pearl: one picture of 16 by 16 blocks that repeats without a seam. A block shows the part that belongs to its place, so white,
rose and blue drift slowly over a wall, wide and pale and without any edge.

Lamps in the game take about a tenth of the green and a quarter of the blue. The white is cool to make up for part of that: a little
bluish by day, as mother-of-pearl is, and a clean white under lamps instead of beige or pink.
"""
from __future__ import annotations

from typing import Any

BLOCKS = 16
WHITE = (0.90, 0.935, 0.98)
ROSE, BLUE = (1.0, 0.968, 0.985), (0.955, 0.99, 1.005)   # what a full cloud makes of the white
FULL = 0.62      # how much of a full cloud its middle shows
JOINT = 0.95     # the line at the end of each block, half a sixteenth wide


def picture(size: int = 32) -> Any:
    """Rows of red, green and blue from 0 to 255, first row on top, `size` pixels a block."""
    import numpy as np
    wide = size * BLOCKS
    v, u = (np.mgrid[0:wide, 0:wide] + 0.5) / wide * 2 * np.pi
    flow = sum(a * np.sin(b * u + c * v + d) for a, b, c, d in ((0.10, 5, 3, 0.3), (0.08, 3, -7, 1.9), (0.05, 11, 4, 4.2), (0.04, 6, -13, 0.8)))   # so the banks of the clouds are not straight
    tide = 0.75 * np.sin(u + v + 0.4 + flow) + 0.35 * np.sin(2 * u - v + 2.1 + 1.3 * flow)   # above 0 rose, below blue
    drift = np.clip(abs(tide) / 1.1, 0, 1)   # none where rose turns to blue, and slowly more on either side
    drift = np.round(drift * drift * (3 - 2 * drift) * 6) / 6 * FULL
    out = np.array(WHITE) * (1 + (np.where(tide[..., None] > 0, np.array(ROSE), np.array(BLUE)) - 1) * drift[..., None])
    end = (np.arange(wide) + 0.5) / size % 1 > 31 / 32
    out *= np.where(end[None, :] | end[:, None], JOINT, 1)[..., None]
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


IVORY, VEIN = (0.955, 0.948, 0.938), (0.80, 0.70, 0.56)   # a warm stone, kept a little cool for the same lamps
PALE, FAINT = (1.0, 0.992, 0.972), (0.93, 0.88, 0.80)      # the same stone for ceilings, as light as it can be


def ivory(size: int = 32, stone: tuple[float, ...] = IVORY, veins: tuple[float, ...] = VEIN) -> Any:
    """Veined ivory for floors and walls, `size` pixels a block: slabs of 2 by 2 blocks with a soft joint, each cut from another place of the stone, so that its fine veins end at its edge."""
    import numpy as np
    wide = size * BLOCKS
    v, u = (np.mgrid[0:wide, 0:wide] + 0.5) / size
    a, b = u // 2, v // 2
    own = lambda k: np.mod(np.sin(a * 12.9898 + b * 78.233 + k * 37.719) * 43758.5453, 1)   # one number for each slab
    turn = own(1) * 2 * np.pi
    x, y = (u % 2 - 1) * np.cos(turn) - (v % 2 - 1) * np.sin(turn), (u % 2 - 1) * np.sin(turn) + (v % 2 - 1) * np.cos(turn)
    bent = 0.16 * np.sin(3.1 * y + 9 * own(2)) + 0.07 * np.sin(7.7 * y + 6 * own(3)) + 0.03 * np.sin(17 * y + 5 * own(4))
    vein = np.exp(-(((x - 0.9 * own(5) + 0.45 + bent) / 0.030) ** 2)) * (own(6) > 0.25) + 0.6 * np.exp(-(((x + 0.7 * y + own(7) - 0.5 + 1.4 * bent) / 0.022) ** 2)) * (own(8) > 0.55)
    vein *= 0.45 + 0.35 * np.sin(2.3 * y + 6 * own(9))
    cloud = 0.012 * np.sin(2.1 * x + 3 * y + 6 * own(10)) + 0.022 * (own(11) - 0.5)
    vein = np.round(np.clip(vein, 0, 1) * 8) / 8 * 0.55
    out = (np.array(stone) + (np.array(veins) - np.array(stone)) * vein[..., None]) * (1 + np.round(cloud * 100) / 100)[..., None]
    left = 2 - u % 2, 2 - v % 2
    out *= np.minimum(*(np.where(e < 1 / 32, 0.86, np.where(e < 1 / 16, 0.95, 1)) for e in left))[..., None]
    return (np.clip(out, 0, 1) * 255).round().astype(np.uint8)
