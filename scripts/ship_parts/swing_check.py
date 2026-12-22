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
    return np.array([(f.min((0, 1)), f.max((0, 1))) for f in mesh.solids]).reshape(-1, 2, 3)


def mount_contacts(nodes: list[Node], pieces: Mapping[str, np.ndarray], ranges: Range, still: np.ndarray) -> Contacts:
    """Where a mount, such as a gun turret, meets the still blocks around it, for every turn and elevation at once.

    `nodes` are the mount's own, its base first, and `pieces` the boxes (N, 2, 3) each of them carries; let the box of a
    barrel reach over its recoil too, or give the recoil its own range. `still` is `boxes_of` the mesh of the whole ship:
    a wall or stair takes its shape from its neighbours, so never cut the blocks down first. Only boxes within reach of
    the base are looked at. A mount inside its own house is a matter for `clearance.check_motion`."""
    tree = {n.name: n for n in nodes}

    def span(name: str) -> float:
        """How far the boxes on a joint can get from where the base is built, whatever the joints do."""
        n, out = tree[name], float(np.linalg.norm(np.abs(pieces[name]).max((0, 1))))
        while True:
            if n.slide is not None:
                if n.name not in ranges:
                    raise ValueError(f"{n.name} slides; give its range, or let the boxes it carries cover its way instead")
                out += float(np.linalg.norm(n.slide)) * max(map(abs, ranges[n.name]))
            if n is nodes[0]:
                return out
            out, n = out + float(np.linalg.norm(n.at)), tree[n.parent]

    reach, at = max(map(span, pieces)) + 1, np.array(nodes[0].at)
    near = still[((still[:, 0] < at + reach) & (still[:, 1] > at - reach)).all(1)] if len(still) else still
    return certify(nodes, pieces, ranges, Fixed(near)) if len(near) else Contacts()


FAR = 4096.0   # blocks from the origin, as everywhere in `ship_check`


def turned(solids: Iterable[np.ndarray], axis: str, slabs: int = 24) -> np.ndarray:
    """Boxes that hold a part in every position of a whole turn about its own axis, exact at the top, the bottom and the faces
    of each solid. `solids` are the corners (N, 3) of each; those as long as one another along the axis share one drum."""
    along = "xyz".index(axis)
    u, v = (k for k in range(3) if k != along)
    drums: dict[tuple[float, float], float] = {}
    for p in solids:
        ends = round(float(p[:, along].min()), 9), round(float(p[:, along].max()), 9)
        drums[ends] = max(drums.get(ends, 0.0), float(np.hypot(p[:, u], p[:, v]).max()))
    out = np.zeros((len(drums), slabs, 2, 3))
    for box, ((low, high), radius) in zip(out, drums.items()):
        cuts = np.linspace(-radius, radius, slabs + 1)
        nearest = np.where(cuts[:-1] * cuts[1:] < 0, 0.0, np.minimum(np.abs(cuts[:-1]), np.abs(cuts[1:])))
        wide = np.sqrt(np.maximum(radius ** 2 - nearest ** 2, 0.0)) + 1e-9
        box[:, 0, along], box[:, 1, along] = low, high
        box[:, 0, u], box[:, 1, u], box[:, 0, v], box[:, 1, v] = -wide, wide, cuts[:-1], cuts[1:]
    return out.reshape(-1, 2, 3)


def swept(corners: np.ndarray, *moves: np.ndarray, cell: float = 0.25) -> np.ndarray:
    """Boxes that hold a part in every place it passes through. `corners` are its boxes (N, 2, 3). Each move is a smooth row
    of matrices (M, 4, 4), close enough together that no point goes more than half a block from one to the next. With
    several moves the part goes through the first in the frame of the second and so on, in every combination.

    Each box is looked at in points at most `cell` apart. The result is padded by what lies between points and places."""
    b = np.asarray(corners, float).reshape(-1, 2, 3)
    if not np.isfinite(b).all() or not all(np.isfinite(m).all() for m in moves):
        raise ValueError("a swept part needs finite boxes and places")
    points, pick = [], np.array([[(i >> k) & 1 for k in range(3)] for i in range(8)])
    for low, high in b:
        n = np.maximum(1, np.ceil((high - low) / cell - 1e-9)).astype(int)
        axes = [low[k] + (np.arange(n[k]) + 0.5) * (high[k] - low[k]) / n[k] for k in range(3)]
        points.append(np.stack(np.meshgrid(*axes, indexing="ij"), -1).reshape(-1, 3))
    p, off = np.unique(np.concatenate(points).round(6), axis=0), cell * np.sqrt(3) / 2   # how far the part may be from the nearest point
    for m in (np.asarray(m, float).reshape(-1, 4, 4) for m in moves):
        low, high = p.min(0) - off, p.max(0) + off   # no point of the part goes farther than a corner of this box
        at = np.einsum("mij,cj->mci", m[:, :3, :3], np.where(pick, high, low)) + m[:, None, :3, 3]
        if np.abs(at).max() > FAR:
            raise ValueError(f"a swept part leaves the {FAR:,.0f} blocks around the origin that can be checked")
        step = float(np.linalg.norm(np.diff(at, axis=0), axis=-1).max()) if len(m) > 1 else 0.0
        if step > 0.5:
            raise ValueError(f"a swept part moves {step:.2f} blocks between two places; give more of them")
        cells = _unique(np.concatenate([_unique(np.floor((p @ q[:3, :3].T + q[:3, 3]) / cell).astype(np.int64)) for q in m]))
        p, off = (cells + 0.5) * cell, off + cell * np.sqrt(3) / 2 + 0.51 * step   # a move that bends a little stays within half a step of its nearer end
    first = np.ones(len(cells), bool) if moves else np.ones(len(p), bool)   # cells on top of each other become one box
    if moves:
        first[1:] = (np.diff(cells, axis=0) != (0, 0, 1)).any(1)
    last = np.append(first[1:], True)
    return np.stack([p[first] - off, p[last] + off], 1)


def _unique(cells: np.ndarray) -> np.ndarray:
    """Each row once; every number lies far within 21 bits."""
    keys = np.unique((cells + (1 << 20)) @ np.array([1 << 42, 1 << 21, 1]))
    return np.stack([keys >> 42, keys >> 21 & 0x1FFFFF, keys & 0x1FFFFF], 1) - (1 << 20)
