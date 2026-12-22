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


NEAREST = 0.01   # blocks: a target this close to the axis its link turns about gives it no direction; as in limits.rs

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
    """Node name to 4x4 matrix. A link is aimed once its own parents and those of its target stand where the pose puts
    them, and whatever rides on it turns along. Two links may aim at each other: aiming never moves a pivot. An aim
    without an answer is refused, in the words of the Rust checks."""
    unknown = set(pose) - {n.name for n in nodes if n.travel}
    if unknown:
        raise KeyError(f"pose names that are not joints: {sorted(unknown)}")
    by = {n.name: n for n in nodes}
    for n in nodes:
        if n.aim and (wrong := f"aim_axis must be 1 or -1, not {n.aim_axis:g}" if abs(n.aim_axis) != 1.0 else "aims at a node that does not exist" if n.aim not in by
                      else "a link aims about x or y" if n.axis not in ("", "x", "y") else ""):
            raise ValueError(f'node "{n.name}": {wrong}')
    placed: dict[str, np.ndarray] = {}   # each pivot in the ship, before a link is aimed
    out: dict[str, np.ndarray] = {}
    aiming: list[str] = []

    def place(n: Node) -> np.ndarray:
        if n.name not in placed:
            m = np.diag([*n.scale, 1.0])
            m[:3, 3] = n.at
            m = finish(by[n.parent]) @ m if n.parent else m
            placed[n.name] = m @ _drive(n, pose.get(n.name, 0.0)) if n.travel else m
        return placed[n.name]

    def finish(n: Node) -> np.ndarray:
        if n.name not in out:
            if n.name in aiming:
                raise ValueError(f"links cannot aim at what rides on them: {' -> '.join([*aiming[aiming.index(n.name):], n.name])}")
            m = place(n)
            if n.aim:
                aiming.append(n.name)
                axis, d = n.axis or "x", np.linalg.solve(m, place(by[n.aim])[:, 3]) * n.aim_axis
                aiming.pop()
                across = -d[1] if axis == "x" else d[0]
                if np.hypot(across, d[2]) < NEAREST:
                    raise ValueError(f'the target of link "{n.name}" comes nearer than {NEAREST} blocks to the axis the link turns about')
                m = m @ _turn(axis, float(np.degrees(np.arctan2(across, d[2]))))
            out[n.name] = m
        return out[n.name]

    for n in nodes:
        finish(n)
    return out


def moved(tris: np.ndarray, matrix: np.ndarray) -> np.ndarray:
    return tris @ matrix[:3, :3].T + matrix[:3, 3]
