"""The puffs that fire and smoke are made of: four shapes in one picture, two by two.

Red is the light of a pixel, light on top and dark below, and 0 outside the puff. Green says when it goes as the puff falls apart, 0 first. The colour
comes from `shaders/effect/pieces.vsh`. Every pixel is there or not, none is half clear. Run without anything to draw them, with `--check` to see whether they are as drawn.
"""
from __future__ import annotations

import math
import random
import sys
from pathlib import Path

import fae_flora

SHAPES, SIZE = 4, 32
PICTURE = Path("common/src/main/resources/assets/neutron/textures/effect/puffs.png")   # both mods fire guns
TONES = (0.50, 0.62, 0.74, 0.87, 1.0)


def puff(shape: int) -> list[list[tuple[float, float]]]:
    """For each pixel its light, 0 outside the puff, and when it goes, from 0 for the first to 1 for the last."""
    dice = random.Random(40 + shape)
    lobes = [(0.0, 0.0, 9.0)] + [(8.2 * math.cos(a), 7.4 * math.sin(a), dice.uniform(4.4, 6.8)) for a in (2 * math.pi * (i + dice.uniform(-0.25, 0.25)) / 7 for i in range(7))]
    coarse = [[dice.random() for _ in range(SIZE // 4)] for _ in range(SIZE // 4)]
    out = []
    for y in range(SIZE):
        row = []
        for x in range(SIZE):
            u, v = x + 0.5 - SIZE / 2, y + 0.5 - SIZE / 2
            # the lobe that is nearest to the eye here gives the light
            high, light = max((math.sqrt(max(0.0, r * r - (u - a) ** 2 - (v - b) ** 2)), -(v - b) / r - 0.35 * (u - a) / r) for a, b, r in lobes)
            tone = 0.62 + 0.3 * light - 0.1 * v / (SIZE / 2) + 0.05 * (coarse[y // 4][x // 4] - 0.5)
            goes = 0.5 * coarse[y // 4][x // 4] + 0.25 * dice.random() + 0.25 * (1 - math.hypot(u, v) / (SIZE / 2))
            row.append((min(TONES, key=lambda t: abs(t - tone)) if high > 0 else 0.0, goes))
        out.append(row)
    return out


def pictures() -> dict[Path, bytes]:
    shapes = [puff(shape) for shape in range(SHAPES)]
    orders = [{goes: n for n, goes in enumerate(sorted(goes for row in cells for light, goes in row if light))} for cells in shapes]
    drawn = list(zip(shapes, orders))
    rows = [[(round(255 * light), round(254 * order[goes] / len(order)), 0, 255) if light else (0, 0, 0, 255)
             for cells, order in pair for light, goes in cells[y]] for pair in (drawn[:2], drawn[2:]) for y in range(SIZE)]
    return {PICTURE: fae_flora._png(rows)}


def main() -> int:
    root = Path(__file__).resolve().parents[1]
    if "--check" in sys.argv:
        wrong = [str(p) for p, data in pictures().items() if not (root / p).is_file() or (root / p).read_bytes() != data]
        print("\n".join(["not as drawn, run scripts/puffs.py:"] + wrong) if wrong else "puffs: as drawn")
        return int(bool(wrong))
    for path, data in pictures().items():
        (root / path).write_bytes(data)
    return 0


if __name__ == "__main__":
    sys.exit(main())
