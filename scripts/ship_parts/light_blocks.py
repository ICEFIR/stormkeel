"""Blocks of light: colored faces gathered without Blender, for effects around the ships."""
from __future__ import annotations

from dataclasses import dataclass, field

import numpy as np

from ship_parts.voxel_skin import BOX_FACES, FACE_AXES, voxel_skin

WHITE, CYAN, BLUE = np.array([0.80, 0.96, 1.0]), np.array([0.05, 0.52, 1.0]), np.array([0.015, 0.12, 0.95])


@dataclass
class Faces:
    """Colored quads: corners, block coordinates on the face, and linear RGB with opacity."""

    quads: list[np.ndarray] = field(default_factory=list)
    uv: list[np.ndarray] = field(default_factory=list)
    color: list[np.ndarray] = field(default_factory=list)

    def add(self, quads: np.ndarray, uv: np.ndarray, rgb: np.ndarray, alpha: float = 1.0) -> None:
        if len(quads):
            rgba = np.ones((len(quads), 4)) * alpha
            rgba[:, :3] = rgb
            self.quads.append(quads)
            self.uv.append(uv)
            self.color.append(rgba)

    def arrays(self) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
        if not self.quads:
            return np.empty((0, 4, 3)), np.empty((0, 4, 2)), np.empty((0, 4))
        return np.concatenate(self.quads), np.concatenate(self.uv), np.concatenate(self.color)


def ease(p: float) -> float:
    p = float(np.clip(p, 0, 1))
    return p * p * (3 - 2 * p)


def box_quads(center: np.ndarray, size: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    """Faces of N boxes, box by box, with grid coordinates in blocks."""
    center, size = np.broadcast_arrays(np.atleast_2d(center).astype(float), np.atleast_2d(size).astype(float))
    local = BOX_FACES[None] * size[:, None, None]
    uv = np.stack([local[:, k][..., FACE_AXES[k]] for k in range(6)], 1)
    return (local + (center - size / 2)[:, None, None]).reshape(-1, 4, 3), uv.reshape(-1, 4, 2)


def add_boxes(out: Faces, center: np.ndarray, size: np.ndarray, rgb: np.ndarray, alpha: float = 1.0) -> None:
    quads, uv = box_quads(center, size)
    n = len(quads) // 6
    out.add(quads, uv, np.repeat(np.broadcast_to(np.atleast_2d(rgb), (n, 3)), 6, 0), alpha)


def grid_edges(radius: float, cell: float = 1.0) -> np.ndarray:
    n = int(np.ceil(radius / cell)) + 1
    return (np.arange(2 * n + 1) - n) * cell


def middle(edges: np.ndarray) -> np.ndarray:
    return (edges[1:] + edges[:-1]) / 2


@dataclass(frozen=True)
class Skins:
    """Nested surfaces around an axis, inside out, on one grid: radii in cells for every step, colors, opacities.

    Every step of a skin must be at least one cell wider than the skin inside it, or absent where that one is.
    Each skin also reaches `lap` further toward the source than the one inside, and `scale` shrinks the whole
    cross-section together, so no two faces ever coincide.
    """

    radii: np.ndarray                       # (skins, steps)
    looks: tuple[tuple[np.ndarray, float], ...]
    cell: float
    lap: float = 0.4

    def add(self, solid: Faces, veil: Faces, origin: np.ndarray, dist: np.ndarray, tone: np.ndarray, way: int, scale: float = 1.0) -> None:
        """Skins along `way` * X from `origin`; `dist` are the edges of the steps."""
        for k, (r, (rgb, alpha)) in enumerate(zip(self.radii, self.looks)):
            g = grid_edges(float(r.max()))
            c = middle(g)
            y, z = np.meshgrid(c, c, indexing="ij")
            x = way * dist - way * self.lap * k
            order = slice(None, None, way)  # cells must grow along +X
            quads, uv, cells = voxel_skin(np.hypot(y, z)[None] <= r[order, None, None], [x[order], g, g])
            uv[np.ptp(quads[:, :, 0], axis=1) > 0, :, 0] /= self.cell  # the grid counts cells; only distance is in blocks
            side = self.cell * scale
            (veil if alpha < 1 else solid).add(quads * (1.0, side, side) + origin, uv, rgb * tone[order][cells[:, 0]][:, None], alpha)


def travelling_steps(seconds: float, length: float, speed: float, count: int) -> tuple[np.ndarray, np.ndarray]:
    """(edges, label) of steps running away from a source; a step keeps its label as it travels."""
    first, slide = divmod(seconds * speed / length, 1.0)
    near = (np.arange(-1, count) + slide) * length
    dist = np.concatenate([[0.0], near[near > 0.5]])
    return dist, int(first) - np.floor(middle(dist) / length - slide).astype(int)
