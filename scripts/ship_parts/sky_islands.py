"""Floating islands and cloud banks as voxels (numpy only), for scenes around the ships.

A `Voxels` grid holds one material index per cell and gives back only its outer faces. Axes follow the ships:
Z up, one unit is one Minecraft block; a grid's `pitch` says how many units its cells measure.
"""
from __future__ import annotations

from dataclasses import dataclass
import random

import numpy as np

from ship_parts.voxel_skin import voxel_skin

MATERIALS = ("", "ice", "slate", "bank", "turf", "sod", "moss", "scree", "bark", "needles", "fir", "oak", "cut", "bore")
INDEX = {k: i for i, k in enumerate(MATERIALS)}
SIDES = {"turf": "sod", "moss": "sod"}  # grass shows its fringe on upright faces


def noise(x: np.ndarray, y: np.ndarray, seed: int, octaves: int = 4) -> np.ndarray:
    """Smooth value noise from 0 to 1 with features one unit wide, halving with each octave."""
    total, weight = np.zeros(np.broadcast(x, y).shape), 0.0
    table = np.random.default_rng(seed).random((256, 256))
    for k in range(octaves):
        u, v = x * 2 ** k + 17.3 * k, y * 2 ** k + 9.1 * k
        i, j = np.floor(u).astype(int), np.floor(v).astype(int)
        s, t = u - i, v - j
        s, t = s * s * (3 - 2 * s), t * t * (3 - 2 * t)
        a = table[i % 256, j % 256] * (1 - s) + table[(i + 1) % 256, j % 256] * s
        b = table[i % 256, (j + 1) % 256] * (1 - s) + table[(i + 1) % 256, (j + 1) % 256] * s
        total += (a * (1 - t) + b * t) * 0.5 ** k
        weight += 0.5 ** k
    return total / weight


@dataclass
class Voxels:
    cells: np.ndarray   # material index per cell, 0 is empty
    origin: np.ndarray  # corner of cell 0, 0, 0
    pitch: float
    around: np.ndarray | None = None  # the rock this was cut from, one cell wider on every side: 1 rock, 2 bored out

    def faces(self) -> dict[str, tuple[np.ndarray, np.ndarray]]:
        """Outer faces as (quads, uv) per material; uv counts cells."""
        edges = [np.arange(n + 1, dtype=float) for n in self.cells.shape]
        quads, uv, cell = voxel_skin(self.cells > 0, edges)
        mat = self.cells[tuple(cell.T)]
        upright = np.ptp(quads[:, :, 2], axis=1) > 0
        for top, side in SIDES.items():
            mat = np.where(upright & (mat == INDEX[top]), INDEX[side], mat)
        if self.around is not None:  # a face that used to touch rock is a fresh cut
            beside = np.round((quads.mean(1) - cell - 0.5) * 2).astype(int) + cell + 1
            mat = np.select([self.around[tuple(beside.T)] == 1, self.around[tuple(beside.T)] == 2], [INDEX["cut"], INDEX["bore"]], mat)
        return {MATERIALS[k]: (quads[mat == k] * self.pitch + self.origin, uv[mat == k]) for k in np.unique(mat)}


class _Crowns:
    """The little of a voxel grid that `cinematic_ships.tree_crown` needs."""

    def __init__(self) -> None:
        self.cells: dict[tuple[int, int, int], str] = {}

    def fill(self, x0: int, x1: int, y0: int, y1: int, z0: int, z1: int, mat: str) -> None:
        self.cells.update({(x, y, z): mat for x in range(x0, x1 + 1) for y in range(y0, y1 + 1) for z in range(z0, z1 + 1)})


def island(radius: float, peak: float, seed: int, snowy: float, trees: int, crown=None, pitch: float = 1.25, depth: float = 0.52) -> Voxels:
    """A floating island centred on the middle of its shore.

    `peak` is the height of the summit, `depth` how far it hangs down as a share of the radius, `snowy` the share of ground under snow, and `crown` draws a tree the way
    `cinematic_ships.tree_crown` does.
    """
    rng = random.Random(seed)
    n, up = int(radius / pitch * 1.25) + 2, int(peak / pitch) + 14
    down = int(radius / pitch * 1.45 * depth) + 4
    c = np.arange(-n, n + 1)
    x, y = np.meshgrid(c, c, indexing="ij")
    scale = pitch / radius
    shore = np.hypot(x, y) * scale + 0.55 * (noise(x * scale * 1.7 + 40, y * scale * 1.7 + 40, seed) - 0.5)
    land = shore < 0.92
    inward = np.clip(1 - shore / 0.92, 0, 1)
    # The summit stands off centre; terraces step down from it.
    off = np.hypot(x * scale - 0.22 * np.cos(seed), y * scale - 0.22 * np.sin(seed))
    rough = noise(x * scale * 3.5 + 7, y * scale * 3.5 + 7, seed + 1)
    # Crags: folded noise cuts ridges and gullies into the flanks, and ledges step round them.
    fold = 1 - np.abs(2 * noise(x * scale * 5 + 21, y * scale * 5 + 21, seed + 5, 3) - 1) * 1.6
    hill = np.maximum(1 - off / 0.46, 0) ** 1.1 * peak * (0.45 + 0.75 * fold)
    hill = np.maximum(hill, np.maximum(1 - np.hypot(x * scale + 0.34, y * scale - 0.1 * np.cos(seed * 2)) / 0.26, 0) * 0.45 * peak * (0.5 + 0.7 * fold))
    slope = np.hypot(*np.gradient(hill / pitch))
    slope = sum(np.roll(slope, (a, b), (0, 1)) for a in (-1, 0, 1) for b in (-1, 0, 1)) / 9
    ledge = 3 * pitch
    hill = ledge * (np.floor(hill / ledge) + np.clip((hill / ledge % 1) * 2.2 - 0.6, 0, 1))
    low = np.minimum(inward * 2.4, 1) * radius * 0.13 * (0.4 + 1.2 * rough)
    top = np.round((hill + low) / pitch).astype(int)
    base = -np.round((inward ** 0.6 * radius * depth * (0.55 + 0.9 * noise(x * scale * 6, y * scale * 6, seed + 2))) / pitch).astype(int) - 1
    z = np.arange(-down, up)
    zz = z[None, None]
    filled = land[..., None] & (zz <= top[..., None]) & (zz >= np.maximum(base, -down + 1)[..., None])
    strata = (zz * 1.0 + 3 * noise(x * scale * 4, y * scale * 4, seed + 3)[..., None]) % 9
    cells = np.where(filled, np.where(strata < 1.9, INDEX["bank"], np.where(strata < 3.2, INDEX["scree"], INDEX["slate"])), 0)
    steep = np.zeros(land.shape, int)
    for axis in (0, 1):
        for step in (-1, 1):
            steep = np.maximum(steep, top - np.where(land, np.roll(top, step, axis), top))
    cover = noise(x * scale * 2.2 + 3, y * scale * 2.2 + 3, seed + 4) + 0.35 * top * pitch / max(peak, 1)
    snow = cover > np.quantile(cover[land], 1 - snowy) if snowy > 0 else np.zeros(land.shape, bool)
    i, j = np.nonzero(land)
    surface = np.where(snow, INDEX["ice"], np.where(rough < 0.45, INDEX["moss"], INDEX["turf"]))
    bare = slope > np.where(hill > 0.45 * peak, 1.15, 1.9)  # whole crags stay rock, whole shoulders keep their snow
    ok = ~bare[i, j]
    cells[i[ok], j[ok], (top + down)[i[ok], j[ok]]] = surface[i[ok], j[ok]]
    ok &= ~snow[i, j]
    under = np.maximum(top - 1, -down + 1) + down
    cells[i[ok], j[ok], under[i[ok], j[ok]]] = np.where(cells[i[ok], j[ok], under[i[ok], j[ok]]] > 0, INDEX["bank"], 0)
    if crown and trees:
        grid, taken = _Crowns(), []
        spots = [(int(a), int(b)) for a, b in zip(i, j) if inward[a, b] > 0.10 and steep[a, b] <= 1 and hill[a, b] < 0.12 * peak]
        rng.shuffle(spots)
        for a, b in spots:
            if len(taken) == trees:
                break
            if all(max(abs(a - p), abs(b - q)) > 4 for p, q in taken):
                taken.append((a, b))
                crown(grid, rng, a, b, int(top[a, b]), conifer=bool(snow[a, b]) or rng.random() < 0.25, tiered=True)
        for (a, b, h), mat in grid.cells.items():
            if 0 <= a < cells.shape[0] and 0 <= b < cells.shape[1] and h + down < cells.shape[2] and not cells[a, b, h + down]:
                cells[a, b, h + down] = INDEX[mat]
        for a, b in taken:  # snow lies on the crowns that stand in it
            for p in range(a - 2, a + 3):
                for q in range(b - 2, b + 3):
                    column = np.flatnonzero(cells[p, q])
                    if snow[a, b] and len(column) and MATERIALS[cells[p, q, column[-1]]] in ("needles", "fir") and rng.random() < 0.35:
                        cells[p, q, column[-1]] = INDEX["ice"]
    return Voxels(cells, np.array([-n - 0.5, -n - 0.5, -down], float) * pitch, pitch)


def cloud_bank(x: tuple[float, float], y: tuple[float, float], cover, seed: int, pitch: float = 9.0, spacing: float = 260.0) -> Voxels:
    """Separate banks of cumulus over a rectangle: round heaps in rows on one flat base, in a few large steps.

    `cover(x, y)` gives the share of places, from 0 to 1, where a bank lies.
    """
    rng = np.random.default_rng(seed)
    gx, gy = (np.arange(*r, pitch) + pitch / 2 for r in (x, y))
    top = np.zeros((len(gx), len(gy)))
    spots = np.stack(np.meshgrid(np.arange(*x, spacing), np.arange(*y, spacing), indexing="ij"), -1).reshape(-1, 2)
    spots = spots + rng.uniform(-0.35, 0.35, spots.shape) * spacing
    for cx, cy in spots[rng.random(len(spots)) < cover(spots[:, 0], spots[:, 1])]:
        long, wide, turn = spacing * rng.uniform(0.38, 0.70), spacing * rng.uniform(0.16, 0.30), rng.uniform(-0.5, 0.5) - 0.8
        for _ in range(int(rng.integers(10, 18))):
            a, b = rng.normal(0, 0.5, 2).clip(-1, 1)
            px, py = cx + a * long * np.cos(turn) - b * wide * np.sin(turn), cy + a * long * np.sin(turn) + b * wide * np.cos(turn)
            r = spacing * rng.uniform(0.09, 0.21) * (1.15 - 0.6 * max(abs(a), abs(b)))
            i0, i1 = np.searchsorted(gx, (px - r, px + r))
            j0, j1 = np.searchsorted(gy, (py - r, py + r))
            if i0 < i1 and j0 < j1:
                dome = np.sqrt(np.maximum(1 - ((gx[i0:i1, None] - px) ** 2 + (gy[None, j0:j1] - py) ** 2) / r ** 2, 0))
                top[i0:i1, j0:j1] = np.maximum(top[i0:i1, j0:j1], r * dome)
    up = np.round(top / pitch).astype(int)
    cells = (np.arange(int(up.max()))[None, None] < up[..., None]).astype(np.int8)
    return Voxels(cells, np.array([x[0], y[0], 0.0]), pitch)
