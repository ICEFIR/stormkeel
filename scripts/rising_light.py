"""The light rising in a band of fae glass, as a moving picture: a deep blue band, brighter at its foot, in which a soft glow climbs
slowly from the foot to the head and is gone before the next one begins. It never blinks.

One picture covers the whole band. The game mixes between two of them, so that the climb has no steps.
"""
from __future__ import annotations

import functools

import numpy as np

WIDE, HIGH = 16, 416         # pixels of the band: 32 to a block along it, all alike across it
FRAMES, TICKS = 36, 4        # of one climb, and how many twentieths of a second each lasts: 7.2 seconds
DEEP, FOOT, GLOW = (18, 74, 100), (52, 146, 176), (178, 240, 248)   # at its head, at its foot, and where the glow is
SOFT = 0.13                  # half length of the glow, of the whole band
STRONG = 0.85
AWAY = 2.8 * SOFT            # so far beyond both ends the glow begins and ends


def frame(moment: float) -> np.ndarray:
    """Colors (HIGH, WIDE, 3), the head of the band first; `moment` runs from 0 to 1 through the climb."""
    up = 1 - (np.arange(HIGH) + 0.5) / HIGH
    at = -AWAY + (1 + 2 * AWAY) * moment
    rest = np.array(DEEP) + (np.array(FOOT, float) - DEEP) * ((1 - up) ** 1.8)[:, None]
    lit = rest + (np.array(GLOW) - rest) * (STRONG * np.exp(-(((up - at) / SOFT) ** 2)))[:, None]
    return np.repeat(np.rint(lit).astype(np.uint8)[:, None], WIDE, axis=1)


@functools.cache
def strip() -> np.ndarray:
    """All pictures of the climb, one below the other, the first on top."""
    return np.concatenate([frame(i / FRAMES) for i in range(FRAMES)])


def mcmeta() -> dict:
    return {"animation": {"frametime": TICKS, "interpolate": True, "width": WIDE, "height": HIGH}}
