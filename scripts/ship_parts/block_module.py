"""Blocks that turn as one piece on a bearing, and whether they strike what stands around them."""
from __future__ import annotations

from dataclasses import dataclass, field, replace

import numpy as np

from ship_parts.block_grid import Blocks, Cell
from ship_parts.motion import Node
from ship_parts.swing_check import Contacts, Fixed, certify, samples


def check_travel(what: str, travel: tuple[float, float]) -> None:
    """Refuse limits that run backwards, leave out the pose at rest or are no numbers."""
    low, high = travel
    if not (np.isfinite([low, high]).all() and low <= 0 <= high):
        raise ValueError(f"{what} travels from {low:g} to {high:g} degrees: the lower limit comes first, and rest, 0, lies between them")


@dataclass(frozen=True)
class Module:
    """Blocks that keep to one grid of their own. `at` is where the point `about` of that grid lies in the ship, and where a
    module on a bearing is turned. About the x axis positive leans the upper half to starboard, about z the bow to port."""

    blocks: Blocks
    at: tuple[float, float, float] = (0.0, 0.0, 0.0)
    about: tuple[float, float, float] = (0.0, 0.0, 0.0)
    turn: float = 0.0                         # degrees at rest
    travel: tuple[float, float] = (0.0, 0.0)  # degrees it may turn from there, counted by `sense`
    axis: str = "x"
    sense: int = 1
    lines: dict[Cell, str] = field(default_factory=dict)  # thin lines on its surface, each as written in a command

    def __post_init__(self) -> None:
        check_travel("a module", self.travel)

    def matrix(self, moved: float = 0.0) -> np.ndarray:
        """4x4 from its own grid to the ship, turned `moved` degrees from rest."""
        if not self.travel[0] - 1e-9 <= moved <= self.travel[1] + 1e-9:
            raise ValueError(f"a turn of {moved:g} degrees leaves {self.travel}")
        a = np.radians(self.turn + self.sense * moved)
        m = np.eye(4)
        plane = slice(1, 3) if self.axis == "x" else slice(0, 2)
        m[plane, plane] = [[np.cos(a), np.sin(a)], [-np.sin(a), np.cos(a)]] if self.axis == "x" else [[np.cos(a), -np.sin(a)], [np.sin(a), np.cos(a)]]
        m[:3, 3] = np.array(self.at) - m[:3, :3] @ self.about
        return m

    def mirrored(self) -> "Module":
        if self.lines:
            raise ValueError("a module with lines on it has no mirror image here")
        (x, y, z), (i, j, k) = self.at, self.about
        return replace(self, blocks=self.blocks.mirrored(), at=(x, -y, z), about=(i, -j, k), turn=-self.turn, sense=-self.sense)


def struck(still: Blocks, module: Module, beside: np.ndarray = np.empty((0, 2, 3))) -> Contacts:
    """Where a module on a bearing comes into `still`, or a box (low, high) of what lies `beside` its blocks, anywhere in its
    travel, all in the same grid. Touching is allowed."""
    way = -1 if module.axis == "x" else 1  # about x a joint counts the other way
    turns = sorted(way * (module.turn + module.sense * moved) for moved in module.travel)
    middles = samples(module.blocks) - module.about
    near, reach = np.concatenate([np.stack([samples(still) - 0.5, samples(still) + 0.5], 1), beside]), np.linalg.norm(middles, axis=1).max() + 2
    near = near[((near[:, 0] < np.array(module.at) + reach) & (near[:, 1] > np.array(module.at) - reach)).all(1)]
    return certify([Node("module", at=module.at, axis=module.axis, travel="bearing")], {"module": np.stack([middles - 0.5, middles + 0.5], 1)}, {"module": tuple(turns)}, Fixed(near))
