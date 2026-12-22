"""Proof that a moving assembly of blocks stays clear over the whole range of its joints, not only at single poses.

`certify` answers for every pose in between and for all joints at once, and says how close the parts come. The work
is done by the Rust program behind `ship_check`; `sim/ship-check/src/certify.rs` explains the proof.

It takes nothing but boxes: whole blocks on the grid, or boxes of any size that stand square in their own part. A
slab or stair given as a block counts as the whole block. Links that aim have no range; `ship_check` lists the
other limits. Gears with teeth, round steps turned off the grid and
other slanted solids are not boxes. They are refused, never replaced by a box around them; follow them with
`clearance.check_motion`, or give smaller boxes that together cover them.
"""
from __future__ import annotations

from collections.abc import Iterable, Mapping
from typing import Any, NamedTuple

import numpy as np

from ship_parts import ship_check
from ship_parts.block_grid import Blocks
from ship_parts.block_mesh import BlockMesh
from ship_parts.motion import Node

Range = dict[str, tuple[float, float]]
Contact = tuple[str, np.ndarray, dict[str, float]]  # part, middle of its box where the fixed blocks stand, pose


def _boxes(what: str, given: np.ndarray) -> np.ndarray:
    """Boxes (low, high) from the middles of whole blocks (N, 3) or from boxes (N, 2, 3)."""
    a = np.asarray(given, float)
    if not a.size:
        return np.empty((0, 2, 3))
    if a.ndim == 2 and a.shape[1] == 3:
        if np.abs(a - np.floor(a) - 0.5).max() > 1e-6:
            raise ValueError(f"{what}: these points are not the middles of blocks on the grid; give boxes (N, 2, 3) that cover the part instead")
        return np.stack([a - 0.5, a + 0.5], 1)
    if a.ndim == 3 and a.shape[1:] == (2, 3):
        if not (a[:, 0] < a[:, 1]).all():
            raise ValueError(f"{what}: a box needs its low corner first, and a size along every axis")
        return a
    raise ValueError(f"{what}: only whole blocks (N, 3) or boxes (N, 2, 3) can be certified, not an array of shape {a.shape}")


class Fixed:
    """What stands still: grid cells by their low corner, or boxes (N, 2, 3)."""

    def __init__(self, cells: Iterable[tuple[int, int, int]] | np.ndarray) -> None:
        a = np.asarray(cells if isinstance(cells, np.ndarray) else sorted(cells))
        self.boxes = _boxes("fixed", a + 0.5 if a.ndim == 2 else a)


def samples(g: Any) -> np.ndarray:
    """The middle of every block in an assembly (`block_grid.Blocks`), one point a block."""
    return np.array(sorted(c for c, b in g.cells.items() if b.kind != "air"), float).reshape(-1, 3) + 0.5


class Closest(NamedTuple):
    part: str
    at: np.ndarray
    pose: dict[str, float]
    gap: float


class Contacts(list[Contact]):
    """Where parts touch or come nearer than asked. Empty when they are clear in every pose.

    `closest` is the nearest meeting that was found, None when nothing comes within 8 blocks. `proven` is the gap
    that no pose falls below; it lies at most 0.05 blocks or a tenth below the closest one."""

    closest: Closest | None = None
    proven: float = 0.0


def certify(nodes: list[Node], points: Mapping[str, np.ndarray], ranges: Range, fixed: Fixed, frame: str | None = None, gap: float = 0.0) -> Contacts:
    """Places where the assemblies in `points`, by the node that carries them, touch `fixed` or come nearer than `gap`.

    Faces that only touch are clear when `gap` is 0. A pair that gets within a hundredth of a block without lying
    flush may count as contact. `fixed` stands in the ship, or in `frame` when it rides on that joint."""
    parts = {name: _boxes(name, p) for name, p in points.items()}
    if not parts or not all(map(len, [*parts.values(), fixed.boxes])):
        raise ValueError("nothing to certify: both sides need boxes")
    number = ship_check.is_number
    place = lambda p: (type(p) is dict and p.keys() == {"part", "at", "pose", "gap"} and p["part"] in parts and type(p["at"]) is list and len(p["at"]) == 3 and all(map(number, p["at"]))
                       and type(p["pose"]) is dict and p["pose"].keys() == ranges.keys() and all(map(number, p["pose"].values())) and number(p["gap"]))
    answer = ship_check.ask({"check": "certify", "nodes": ship_check.nodes_sent(nodes), "ranges": {k: (float(a), float(b)) for k, (a, b) in ranges.items()},
                             "parts": [(k, len(b)) for k, b in parts.items()], "fixed": len(fixed.boxes), "frame": frame, "gap": float(gap)},
                            [ship_check.points("boxes", b, None, 2, 3) for b in (*parts.values(), fixed.boxes)], found=lambda v: type(v) is list and all(map(place, v)), closest=lambda v: v is None or place(v), proven=ship_check.is_number)
    out = Contacts((p["part"], np.array(p["at"]), p["pose"]) for p in answer["found"])
    if near := answer["closest"]:
        out.closest = Closest(near["part"], np.array(near["at"]), near["pose"], near["gap"])
    out.proven = answer["proven"]
    return out


def boxes_of(mesh: BlockMesh) -> np.ndarray:
    """The box (low, high) around every solid of a mesh: exact for all that is built of boxes."""
    return np.array([(f.min((0, 1)), f.max((0, 1))) for f in mesh.solids])


def mount_contacts(nodes: list[Node], pieces: Mapping[str, np.ndarray], ranges: Range, still: Blocks) -> Contacts:
    """Where a mount, such as a gun turret, meets the still blocks around it, for every turn and elevation at once.

    `nodes` are the mount's own, its base first, and `pieces` the boxes (N, 2, 3) each of them carries; let the box of a
    barrel reach over its recoil too, or give the recoil its own range. Only what stands within reach of the base in `still` (`block_grid.Blocks`) is looked
    at: slabs, stairs and rails with their own boxes, slanted blocks as the box around them. A mount inside its own house is a matter for `clearance.check_motion`."""
    tree = {n.name: n for n in nodes}

    def span(name: str) -> float:
        """How far the boxes on a joint can get from the base, whatever the joints do."""
        n, out = tree[name], float(np.linalg.norm(np.abs(pieces[name]).max((0, 1))))
        while n is not nodes[0]:
            if n.slide is not None:
                if n.name not in ranges:
                    raise ValueError(f"{n.name} slides; give its range, or let the boxes it carries cover its way instead")
                out += float(np.linalg.norm(n.slide)) * max(map(abs, ranges[n.name]))
            out, n = out + float(np.linalg.norm(n.at)), tree[n.parent]
        return out

    reach = max(map(span, pieces)) + 1
    filled = [c for c, b in still.cells.items() if b.kind != "air"]
    middles = np.array(filled, float).reshape(-1, 3) + 0.5
    near = Blocks()
    near.cells = {filled[k]: still.cells[filled[k]] for k in np.flatnonzero((np.abs(middles - nodes[0].at) < reach).all(1))}
    return certify(nodes, pieces, ranges, Fixed(boxes_of(near.mesh()))) if near.cells else Contacts()
