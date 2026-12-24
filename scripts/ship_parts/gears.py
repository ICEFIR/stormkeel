"""Where wheels stand that mesh with each other."""
from __future__ import annotations

import math


def gear_train(first: tuple[float, float], teeth: list[int], angles: list[float], pitch: float = 0.9) -> list[dict]:
    """Wheels that mesh: each is placed from the one before at an angle in degrees, in the x-z plane.

    `pitch` is the pitch radius per tooth halved into every wheel, so all share one tooth size."""
    x, z = first
    out = [{"at": (x, z), "r": pitch * teeth[0] / 2, "teeth": teeth[0], "phase": 0.0, "ratio": 1.0}]
    for n, a in zip(teeth[1:], angles, strict=True):
        last = out[-1]
        r = pitch * n / 2
        x, z = last["at"][0] + (last["r"] + r) * math.cos(math.radians(a)), last["at"][1] + (last["r"] + r) * math.sin(math.radians(a))
        step, mine = 360 / last["teeth"], 360 / n
        off = ((a - last["phase"]) / step) % 1  # how far the contact line is past a tooth of the last wheel
        out.append({"at": (x, z), "r": r, "teeth": n, "phase": a + 180 + mine / 2 + off * mine, "ratio": -last["ratio"] * last["teeth"] / n})
    return out
