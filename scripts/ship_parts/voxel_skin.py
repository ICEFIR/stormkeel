"""Outer faces of blocks in a grid, with grid coordinates in blocks. No Blender here."""
from __future__ import annotations

import numpy as np

# Corner signs of the six faces of a box, counter-clockwise from outside, and the axes their grid runs along.
BOX_FACES = np.array([
    [(0, 0, 0), (0, 0, 1), (0, 1, 1), (0, 1, 0)], [(1, 0, 0), (1, 1, 0), (1, 1, 1), (1, 0, 1)],
    [(0, 0, 0), (1, 0, 0), (1, 0, 1), (0, 0, 1)], [(0, 1, 0), (0, 1, 1), (1, 1, 1), (1, 1, 0)],
    [(0, 0, 0), (0, 1, 0), (1, 1, 0), (1, 0, 0)], [(0, 0, 1), (1, 0, 1), (1, 1, 1), (0, 1, 1)]], float)
FACE_AXES = np.array([(1, 2), (1, 2), (0, 2), (0, 2), (0, 1), (0, 1)])


def voxel_skin(filled: np.ndarray, edges: list[np.ndarray]) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Outer faces of a voxel mask whose cells lie between `edges`: (quads, uv, cell index of each face)."""
    pad = np.pad(filled, 1)
    quads, uvs, cells = [], [], []
    for k in range(6):
        shift = 1 if k % 2 == 0 else -1  # compare with the neighbour on that side
        idx = np.argwhere(filled & ~np.roll(pad, shift, k // 2)[1:-1, 1:-1, 1:-1])
        lo = np.stack([edges[a][idx[:, a]] for a in range(3)], 1)
        size = np.stack([edges[a][idx[:, a] + 1] for a in range(3)], 1) - lo
        local = BOX_FACES[k][None] * size[:, None]
        quads.append(lo[:, None] + local)
        uvs.append(local[..., FACE_AXES[k]])
        cells.append(idx)
    return np.concatenate(quads), np.concatenate(uvs), np.concatenate(cells)
