"""Weight of a ship made of blocks: what is placed, and what the closed inside will still need.

Floors, walls and the second armour layer are planned by rule, so the sum stays honest before the
rooms are designed. A floor is left out where a deck or keel already lies within three blocks of it.
"""
from __future__ import annotations

from dataclasses import dataclass

import numpy as np
from scipy import ndimage

from ship_parts.block_grid import AIR, Blocks

FACES = ndimage.generate_binary_structure(3, 1)


@dataclass(frozen=True)
class RoomRule:
    floor: int = 8
    wall: int = 18
    level: int = 3                       # floors lie at z = level, level + floor, ...
    armour: tuple[dict, ...] = ()        # zones with a second layer behind the skin: x, d (from the centreline), z
    voids: tuple[dict, ...] = ()         # large open rooms that get no floors: x, d, z
    sparse_above: int = 10_000           # above this height (inside a crag) only every second floor and wall


def _zone(shape: tuple[int, ...], low: np.ndarray, zones: tuple[dict, ...]) -> np.ndarray:
    x, y, z = np.ogrid[tuple(slice(l, l + n) for l, n in zip(low, shape))]
    d = np.where(y < 0, -y - 1, y)
    out = np.zeros(shape, bool)
    for a in zones:
        out |= (x >= a["x"][0]) & (x < a["x"][1]) & (d >= a["d"][0]) & (d < a["d"][1]) & (z >= a["z"][0]) & (z < a["z"][1])
    return out


def weigh(parts: dict[str, Blocks], rule: RoomRule) -> dict[str, dict[str, int]]:
    """Blocks per part: placed ones, then planned ones credited to the nearest part's skin."""
    names = list(parts)
    cells: dict[tuple[int, int, int], int] = {}
    for i, part in enumerate(parts.values()):
        for c, b in part.cells.items():
            if b is AIR:
                cells.pop(c, None)
            else:
                cells[c] = i
    at = np.array(list(cells))
    low = at.min(0) - 1
    owner = np.full(at.max(0) - low + 2, -1)
    owner[tuple((at - low).T)] = list(cells.values())
    skin = owner >= 0
    inside = ndimage.binary_fill_holes(skin) & ~skin
    second = inside & ndimage.binary_dilation(skin, FACES) & _zone(skin.shape, low, rule.armour)
    inside &= ~second & ~_zone(skin.shape, low, rule.voids)
    x, y, z = np.ogrid[tuple(slice(l, l + n) for l, n in zip(low, skin.shape))]
    d = np.where(y < 0, -y - 1, y)
    high = z >= rule.sparse_above
    near = ndimage.binary_dilation(skin, np.ones((1, 1, 7)))
    floors = inside & ~near & ((z - rule.level) % np.where(high, 2 * rule.floor, rule.floor) == 0)
    wall = np.where(high, 2 * rule.wall, rule.wall)
    walls = inside & ~floors & ((x % wall == 0) | (d % wall == wall // 2))
    nearest = ndimage.distance_transform_edt(~skin, return_distances=False, return_indices=True)
    credit = owner[tuple(nearest)]
    row = lambda m, i: int((m & (credit == i)).sum())
    out = {n: {"placed": row(skin, i), "armour": row(second, i), "floors and walls": row(floors | walls, i)} for i, n in enumerate(names)}
    for r in out.values():
        r["total"] = sum(r.values())
    return out
