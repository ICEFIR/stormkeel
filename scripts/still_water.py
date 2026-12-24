"""The surface of a pond that never flows: dark water with slow patches and, block by block, more or less light lying on it. Our own drawing.

Like `cooling_water` it is made of waves with whole numbers of turns, so it has no seam from picture to picture and none where the
loop begins again. All looks share their waves: a stroke of light goes on from a bright block into a fainter one. Each stroke is long
and broken along the picture's right. At every moment of the loop the same share of a look shines, so a pond does not flicker.
"""
from __future__ import annotations

import functools

import numpy as np

BLOCKS, SIZE, FRAMES, TICKS = 8, 128, 32, 4     # blocks and pixels each way, pictures in a loop, and game ticks for each
SHADES = np.array([(9, 22, 31), (12, 29, 39), (15, 36, 47), (19, 46, 58), (27, 62, 74), (24, 92, 104), (42, 146, 156), (112, 214, 214), (78, 66, 38), (146, 112, 50)], np.uint8)   # water, a glint on it, turquoise light, gold light
LOOKS: dict[str, tuple[tuple[float, int], ...]] = {   # the share of the water that shines at least so much, and in which shade
    "plain": (),
    "faint": ((0.07, 5), (0.02, 6)),
    "glimmer": ((0.20, 5), (0.10, 6), (0.02, 7)),
    "bright": ((0.42, 5), (0.26, 6), (0.10, 7)),
    "gold": ((0.30, 8), (0.12, 9)),
}


def _waves(seed: int, count: int, across: tuple[int, int], along: tuple[int, int], moment: float) -> np.ndarray:
    rng, out = np.random.default_rng(seed), np.zeros((SIZE, SIZE))
    y, x = np.mgrid[0:SIZE, 0:SIZE] / SIZE
    for _ in range(count):
        a, b = rng.integers(*across) * rng.choice((-1, 1)), rng.integers(*along)
        out += np.sin(2 * np.pi * (a * x + b * y + rng.random() + moment * rng.choice((-1, 1))))
    return out / np.sqrt(count)


@functools.lru_cache(maxsize=4)
def _parts(moment: float) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """The dark water, and how strongly turquoise and gold strokes lie on each spot."""
    water = np.digitize(_waves(1, 7, (1, 4), (2, 7), moment), (-0.7, 0.5, 1.3)).astype(np.uint8)
    water[_waves(2, 9, (1, 5), (9, 19), moment) > 2.1] = 4
    return water, *(_waves(seed, 7, (1, 3), (9, 15), moment) + 0.55 * _waves(seed + 1, 6, (3, 7), (1, 4), moment) for seed in (11, 21))


def frame(look: str, moment: float) -> np.ndarray:
    """Numbers of the shades of one picture, first row on top; `moment` runs from 0 to 1 through the loop."""
    water, turquoise, gold = _parts(moment)
    out, light = water.copy(), gold if look == "gold" else turquoise
    for share, shade in LOOKS[look]:
        out[light > np.quantile(light, 1 - share)] = shade
    return out


@functools.cache
def strip(look: str) -> np.ndarray:
    """All pictures of the loop, one below the other, the first on top."""
    return np.concatenate([frame(look, i / FRAMES) for i in range(FRAMES)])


def mcmeta() -> dict:
    return {"animation": {"frametime": TICKS, "width": SIZE, "height": SIZE}}
