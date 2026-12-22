"""Moving parts taken apart into pieces on their own block grid, so that a block's picture turns with the piece it is on.

A block texture runs along the axes of its object. A part drawn at an angle, or half a block aside, would show cut
blocks. Here every box of it gets a frame that starts at its own corner; boxes that agree on the frame share a piece.
"""
from __future__ import annotations

import numpy as np

from ship_parts.block_mesh import BlockMesh


def _frame(box: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    """(turn, size) of a right box: columns of `turn` are its edges, sorted along x, y and z as well as they can be."""
    p = box[0][0]
    edges = [box[0][1] - p, box[0][3] - p, min(box[1] - p, key=np.linalg.norm)]
    size = np.array([np.linalg.norm(e) for e in edges])
    axes = [e / n for e, n in zip(edges, size)]
    def turned(order: tuple[int, int, int]) -> np.ndarray:
        return np.column_stack([axes[k] * (1 if axes[k][i] > 0 else -1) for i, k in enumerate(order)])
    # Two orders are equally good at 45 degrees; then height leans toward +y, so all boxes of a part agree.
    order = max(((0, 1, 2), (0, 2, 1), (1, 0, 2), (1, 2, 0), (2, 0, 1), (2, 1, 0)), key=lambda o: (round(float(np.trace(turned(o))), 6), round(float(turned(o)[1, 2]), 6)))
    turn = turned(order)
    return turn.round(9), size[list(order)]


def pieces(mesh: BlockMesh) -> list[tuple[np.ndarray, BlockMesh]]:
    """(4x4 matrix, mesh in that frame) of every piece of a mesh made of boxes only."""
    out: dict[bytes, tuple[np.ndarray, BlockMesh]] = {}
    for mat, groups in mesh.quads.items():
        for box in groups:
            turn, size = _frame(box)
            local = box.reshape(-1, 3) @ turn
            low = local.min(0)
            start = (low - np.floor(low + 1e-6)).round(6)  # where whole blocks of this box begin
            at = turn @ start
            key = np.concatenate([turn.ravel(), start]).round(5).tobytes()
            if key not in out:
                m = np.eye(4)
                m[:3, :3], m[:3, 3] = turn, at
                out[key] = m, BlockMesh()
            lo = (low - start).round(6)
            out[key][1].box(*((a, a + b) for a, b in zip(lo, size)), mat)
    return list(out.values())
