"""Moving water behind the glass of `quenchglass`: at rest, and boiling after a shot. Our own drawing.

It is made of waves with whole numbers of turns in both ways and in time, so it has no seam from picture to picture and none
where the loop begins again. The water runs down the picture; bubbles rise against it. Film and game read the same strip.
"""
from __future__ import annotations

import functools

import numpy as np

SIZE, FRAMES, TICKS = 128, 32, 2     # pixels each way (8 blocks), pictures in a loop, and game ticks for each
DRIFT = 0.2                          # of the picture's height that the water runs on in one loop: half a block a second
SHADES = np.array([(13, 33, 50), (18, 45, 66), (23, 59, 84), (31, 76, 102), (43, 95, 121), (61, 118, 141), (90, 148, 164), (128, 178, 189), (178, 208, 214), (226, 238, 240)], np.uint8)   # steel blue, greener in the light; the last three are foam
KINDS = ("rest", "boiling")


def _waves(seed: int, count: int, across: tuple[int, int], along: tuple[int, int], moment: float, x: np.ndarray, y: np.ndarray, fall: float = 1.0, drift: float = DRIFT) -> np.ndarray:
    rng, out = np.random.default_rng(seed), np.zeros_like(x)
    for _ in range(count):
        a, b = int(rng.integers(across[0], across[1] + 1)) * (1 if rng.random() < 0.5 else -1), int(rng.integers(along[0], along[1] + 1))
        turns = round(b * drift + rng.normal() * 0.4)
        out += np.cos(2 * np.pi * (a * x / SIZE + b * y / SIZE - turns * moment + rng.random())) / (1 + 0.25 * abs(a) + 0.35 * b) ** fall
    return out / np.sqrt(count)


@functools.cache
def _bubbles() -> tuple[tuple[float, ...], ...]:
    """A few short strings, each from one place, one bubble after the other: where and when it begins, how long it lives, how far it rises and sways, and its size."""
    rng, out = np.random.default_rng(21), []
    for _ in range(9):
        x, y, begins, sway = rng.uniform(0, SIZE), rng.uniform(0, SIZE), rng.random(), rng.uniform(0.6, 1.6)
        for k in range(int(rng.integers(3, 7))):
            out.append((x + rng.normal() * 0.7, y, (begins + 0.075 * k) % 1, 0.55, rng.uniform(30, 38), sway, int(rng.choice(3, p=(0.45, 0.35, 0.2)))))
    return tuple(out)


DOTS = (((0, 0, 7),), ((0, 0, 8), (0, 1, 6)), ((0, 0, 8), (1, 0, 7), (0, 1, 7), (1, 1, 5)))   # right, down, shade


def _even(v: np.ndarray) -> np.ndarray:
    return (v - v.mean()) / v.std()


def frame(kind: str, moment: float) -> np.ndarray:
    """Numbers of the shades of one picture, first row on top; `moment` runs from 0 to 1 through the loop."""
    y, x = np.mgrid[0:SIZE, 0:SIZE].astype(float)
    X, Y = (at + 7 * _waves(seed, 14, (1, 3), (1, 3), moment, x, y) for seed, at in ((1, x), (2, y)))

    def net(seed: int, wide: float) -> np.ndarray:
        return np.exp(-(_waves(seed, 22, (2, 6), (1, 5), moment, X, Y, 0.7) / wide) ** 2)

    light = (0.75 * net(6, 0.17) + 0.75 * net(8, 0.17) + 0.7 * net(6, 0.3) * net(8, 0.3)) * np.clip(0.55 + 0.9 * _waves(7, 12, (1, 3), (1, 2), moment, x, y), 0.12, 1)   # broad soft bands, as on the bottom of a pool
    out = 1.75 + 0.8 * _even(_waves(3, 40, (1, 5), (0, 3), moment, X, Y)) + 0.2 * _even(_waves(4, 40, (5, 15), (1, 5), moment, X, Y, 0.6)) + 2.7 * light
    if kind == "boiling":
        up = lambda seed, across, along, rise, fall: _even(_waves(seed, 44, across, along, moment, X, y, fall, -rise))
        plume = up(12, (2, 5), (0, 1), 0.3, 1) + 0.35 * up(13, (1, 3), (1, 2), 0.5, 1)              # columns that stand for a while and lean
        cloud = 0.75 * up(14, (4, 10), (3, 8), 0.75, 0.6) + 0.55 * up(15, (12, 28), (9, 24), 0.75, 0.3)   # what rises in them: clouds, and the bubbles they are made of
        white = plume + 0.75 * cloud
        out = np.where(white > -0.05, np.maximum(out, 4.8 + 2.7 * np.clip(white + 0.05, 0, 1.6)), out - 0.3 * (white < -0.6))
        out = np.where((white > 0.55) & (up(16, (18, 34), (14, 30), 0.75, 0.2) < -1.1), 4, out)     # dark gaps between the bubbles
        return np.clip(np.rint(out), 0, 9).astype(np.uint8)
    out = np.clip(np.rint(out), 0, 6).astype(np.uint8)
    for bx, by, begins, life, rise, sway, big in _bubbles():
        age = ((moment - begins) % 1) / life
        if age < 1:
            px, py = int(round(bx + sway * np.sin(5 * np.pi * age))) % SIZE, int(round(by - rise * age)) % SIZE
            for right, down, shade in DOTS[0 if age > 0.92 else big]:
                out[(py + down) % SIZE, (px + right) % SIZE] = shade
    return out


@functools.cache
def strip(kind: str) -> np.ndarray:
    """All pictures of the loop, one below the other, the first on top."""
    return np.concatenate([frame(kind, i / FRAMES) for i in range(FRAMES)])


def mcmeta() -> dict:
    return {"animation": {"frametime": TICKS, "width": SIZE, "height": SIZE}}
