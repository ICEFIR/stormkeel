"""Moving water behind the glass of `quenchglass`: at rest, and boiling after a shot. Our own drawing.

It is made of waves with whole numbers of turns in both ways and in time, so it has no seam from picture to picture and none
where the loop begins again. The water runs down the picture; bubbles rise against it. Film and game read the same strip.
"""
from __future__ import annotations

import functools

import numpy as np

BLOCKS, SIZE, FRAMES, TICKS = 8, 128, 32, 2     # blocks and pixels each way, pictures in a loop, and game ticks for each
DRIFT = 0.2                          # of the picture's height that the water runs on in one loop: half a block a second
SHADES = np.array([(7, 12, 18), (10, 17, 25), (14, 23, 33), (18, 31, 43), (24, 41, 54), (34, 57, 70), (54, 84, 97), (100, 134, 146), (164, 188, 196), (218, 230, 233)], np.uint8)   # steel, with a hint of green in the light; the last three are foam
KINDS = ("rest", "boiling")


def _waves(seed: int, count: int, across: tuple[int, int], along: tuple[int, int], moment: float, x: np.ndarray, y: np.ndarray, fall: float = 1.0) -> np.ndarray:
    rng, out = np.random.default_rng(seed), np.zeros_like(x)
    for _ in range(count):
        a, b = int(rng.integers(across[0], across[1] + 1)) * (1 if rng.random() < 0.5 else -1), int(rng.integers(along[0], along[1] + 1))
        turns = round(b * DRIFT + rng.normal() * 0.4)
        out += np.cos(2 * np.pi * (a * x / SIZE + b * y / SIZE - turns * moment + rng.random())) / (1 + 0.25 * abs(a) + 0.35 * b) ** fall
    return out / np.sqrt(count)


@functools.cache
def _bubbles(kind: str) -> tuple[tuple[float, ...], ...]:
    """Where and when each begins, how long it lives, how far it rises and sways, and its size."""
    rng, boils = np.random.default_rng(5 if kind == "rest" else 9), kind == "boiling"
    out = []
    for _ in range(2600 if boils else 22):
        big = int(rng.choice(4, p=(0.34, 0.33, 0.23, 0.1))) if boils else int(rng.integers(0, 3))
        out.append((rng.uniform(0, SIZE), rng.uniform(0, SIZE), rng.random(), rng.uniform(0.18, 0.42) if boils else rng.uniform(0.35, 0.6), rng.uniform(16, 52) if boils else rng.uniform(12, 26), rng.uniform(0.6, 2.6), big))
    return tuple(out)


DOTS = (((0, 0, 7),), ((0, 0, 8), (1, 0, 6), (0, 1, 6)), ((0, 0, 8), (1, 0, 7), (0, 1, 7), (1, 1, 5)),
        ((1, 0, 8), (2, 0, 7), (0, 1, 8), (3, 1, 6), (0, 2, 7), (3, 2, 5), (1, 3, 6), (2, 3, 5), (1, 1, 9), (2, 1, 4), (1, 2, 4), (2, 2, 4)))   # right, down, shade


def frame(kind: str, moment: float) -> np.ndarray:
    """Numbers of the shades of one picture, first row on top; `moment` runs from 0 to 1 through the loop."""
    boils = kind == "boiling"
    y, x = np.mgrid[0:SIZE, 0:SIZE].astype(float)
    bent = [_waves(seed, 14, (1, 3), (1, 3), moment, x, y) * (10 if boils else 7) for seed in (1, 2)]
    X, Y = x + bent[0], y + bent[1]

    def net(seed: int, wide: float) -> np.ndarray:
        return np.exp(-(_waves(seed, 26, (3, 9), (2, 7), moment, X, Y, 0.5) / wide) ** 2)

    even = lambda v: (v - v.mean()) / v.std()
    light = (0.6 * net(6, 0.09) + 0.6 * net(8, 0.09) + 0.8 * net(6, 0.2) * net(8, 0.2)) * np.clip(0.26 + 1.15 * _waves(7, 12, (1, 3), (1, 2), moment, x, y), 0.03, 1)
    depth = 1.5 + 0.8 * even(_waves(3, 40, (1, 6), (0, 3), moment, X, Y)) + 0.3 * even(_waves(4, 40, (5, 15), (1, 5), moment, X, Y, 0.6)) + (1.4 if boils else 2.7) * light
    out = np.clip(np.rint(depth), 0, 6).astype(np.uint8)
    foam = even(_waves(12, 18, (2, 5), (0, 2), moment, X, Y)) if boils else None   # plumes of bubbles, with still dark water between them
    if foam is not None:
        out = np.clip(out + np.rint(np.clip(foam - 0.5, 0, 1.4) * 1.6), 0, 5).astype(np.uint8)   # milky where they are dense
    for bx, by, begins, life, rise, sway, big in _bubbles(kind):
        age = ((moment - begins) % 1) / life
        if age >= 1:
            continue
        px, py = int(round(bx + sway * np.sin(6 * np.pi * age + bx))) % SIZE, int(round(by - rise * age)) % SIZE
        if foam is not None and foam[py, px] < 0.9 - 2.2 * (0.5 + 0.5 * np.cos(97 * bx)) ** 2:   # most keep to the plumes, a few go astray
            continue
        for right, down, shade in DOTS[max(0, big - 1) if age < 0.2 or age > 0.9 else big]:
            at = (py + down) % SIZE, (px + right) % SIZE
            out[at] = max(out[at], shade) if shade > 4 else shade
    return out


@functools.cache
def strip(kind: str) -> np.ndarray:
    """All pictures of the loop, one below the other, the first on top."""
    return np.concatenate([frame(kind, i / FRAMES) for i in range(FRAMES)])


def mcmeta() -> dict:
    return {"animation": {"frametime": TICKS, "width": SIZE, "height": SIZE}}
