"""Node tree shared by every articulated ship part: joints that turn or push, and links that aim.

Angles are degrees, right-handed about the node's own axis in port coordinates; mirrored mounts turn
them the matching way. Sliding joints are blocks along the node's `slide` direction.
"""
from __future__ import annotations

from dataclasses import dataclass

import numpy as np


@dataclass(frozen=True)
class Node:
    """One pivot: placed in its parent, optionally mirrored, then turned about `axis` or moved along `slide`."""

    name: str
    parent: str | None = None
    mesh: str | None = None
    at: tuple[float, float, float] = (0.0, 0.0, 0.0)
    mirror: str = ""
    axis: str = ""
    travel: str = ""         # key of the ship's travel table for a driven joint
    slide: tuple[float, float, float] | None = None
    effect: bool = False     # exhaust and light: drawn only when a pose asks, never part of the ship
    aim: str = ""            # node a telescoping link points at instead of being driven
    aim_axis: float = 1.0    # +1 when the link is built along +z, -1 along -z

    @property
    def scale(self) -> tuple[float, float, float]:
        return (1.0, -1.0 if "y" in self.mirror else 1.0, -1.0 if "z" in self.mirror else 1.0)


Pose = dict[str, float]
Travel = dict[str, tuple[float, float]]


def _turn(axis: str, degrees: float) -> np.ndarray:
    m = np.eye(4)
    c, s = np.cos(np.radians(degrees)), np.sin(np.radians(degrees))
    i, j = {"x": (1, 2), "y": (2, 0), "z": (0, 1)}[axis]
    m[i, i], m[i, j], m[j, i], m[j, j] = c, -s, s, c
    return m


def _drive(n: Node, value: float) -> np.ndarray:
    if n.slide is None:
        return _turn(n.axis, value)
    m = np.eye(4)
    m[:3, 3] = np.array(n.slide) * value
    return m


def world_matrices(nodes: list[Node], pose: Pose) -> dict[str, np.ndarray]:
    """Node name to 4x4 matrix. Parents must precede children; links are aimed once all pivots are known."""
    unknown = set(pose) - {n.name for n in nodes if n.travel}
    if unknown:
        raise KeyError(f"pose names that are not joints: {sorted(unknown)}")
    out: dict[str, np.ndarray] = {}
    for n in nodes:
        m = np.diag([*n.scale, 1.0])
        m[:3, 3] = n.at
        m = out[n.parent] @ m if n.parent else m
        out[n.name] = m @ _drive(n, pose.get(n.name, 0.0)) if n.travel else m
    aimed = {n.name: (n.axis or "x", np.linalg.solve(out[n.name], out[n.aim][:, 3]) * n.aim_axis) for n in nodes if n.aim}
    turned: dict[str, np.ndarray] = {}   # what aiming did to a link, in the ship: whatever rides on it follows
    for n in nodes:
        if n.name in aimed:
            axis, d = aimed[n.name]
            new = out[n.name] @ _turn(axis, float(np.degrees(np.arctan2(-d[1] if axis == "x" else d[0], d[2]))))
            turned[n.name], out[n.name] = new @ np.linalg.inv(out[n.name]), new
        elif n.parent in turned:
            turned[n.name] = turned[n.parent]
            out[n.name] = turned[n.name] @ out[n.name]
    return out


def moved(tris: np.ndarray, matrix: np.ndarray) -> np.ndarray:
    return tris @ matrix[:3, :3].T + matrix[:3, 3]
