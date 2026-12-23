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
