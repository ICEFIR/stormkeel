"""What every module of a Koldrun ship builds with: the ship as named parts, and pieces placed in pairs."""
from __future__ import annotations

from collections.abc import Iterable
from dataclasses import dataclass, field

import numpy as np

from ship_parts.block_grid import Blocks, Cell, join, once
from ship_parts.building_checks import Wants, as_asked
from ship_parts.block_mesh import BlockMesh
from ship_parts.motion import Node, Pose, Travel, world_matrices
from ship_parts.named_blocks import Named


@dataclass
class Ship:
    """`parts` holds every block at rest, by assembly. Assemblies named in `moving` are drawn from `nodes` instead.

    Everything enters through `add` and `drive`, which refuse a name that is taken."""

    parts: dict[str, Blocks] = field(default_factory=dict)
    moving: set[str] = field(default_factory=set)
    nodes: list[Node] = field(default_factory=list)
    meshes: dict[str, BlockMesh] = field(default_factory=dict)
    built: dict[str, tuple[Blocks, Cell]] = field(default_factory=dict)  # the blocks behind a mesh, and how far they were moved to its pivot
    machines: dict[str, str] = field(default_factory=dict)     # meshes that are parts of a machine, and why
    hung: dict[str, tuple[str, str]] = field(default_factory=dict)  # nodes held by two others where `aim` does not say so, as a chain is
    loads: dict[str, str] = field(default_factory=dict)        # nodes that nothing holds, and the node each lies on: a shell on its lift
    pins: list[tuple[str, str, str]] = field(default_factory=list)  # a pin or slider with play: its node, the node whose eye it goes through, and which of its own axes it runs along
    lines: dict[Cell, str] = field(default_factory=dict)       # thin lines on her surface, each as written in a command
    fitted: dict[Cell, tuple[str, str]] = field(default_factory=dict)   # blocks of a room laid out one by one: each as written in a command, and the name of the room
    glow: dict[Cell, int] = field(default_factory=dict)        # light without a lamp, by level: what a fire throws into a room. Nobody sees or touches it
    travel: Travel = field(default_factory=dict)  # least and most of a joint, by its `travel`
    apart: list[tuple[str, str]] = field(default_factory=list)  # two joints of which one has to be at rest while the other is not
    over: dict[str, set[str]] = field(default_factory=dict)  # part: the parts it is let into
    asked: list[Wants] = field(default_factory=list)  # what somebody needs to find in the finished ship, moving parts aside

    def add(self, name: str, blocks: Blocks, moving: bool = False) -> None:
        once(self.parts, name, blocks)
        if moving:
            self.moving.add(name)

    def carry(self, nodes: Iterable[Node], grids: dict[str, Blocks], about: tuple[float, float, float] = (0.0, 0.0, 0.0)) -> None:
        """`drive` for what is made of blocks, each grid turning or sliding about the same point of its own."""
        by = tuple(-v for v in about)
        self.built |= {name: (g, by) for name, g in grids.items()}
        self.drive(nodes, {name: g.mesh().moved(by) for name, g in grids.items()})

    def drive(self, nodes: Iterable[Node], meshes: dict[str, BlockMesh]) -> None:
        for name, mesh in meshes.items():
            once(self.meshes, name, mesh)
        taken = {n.name: n for n in self.nodes}
        for n in nodes:
            once(taken, n.name, n)
            self.nodes.append(n)

    def world(self, pose: Pose) -> dict[str, np.ndarray]:
        """Where every node stands in a pose; refused when a joint leaves its travel, or moves while another has to be at rest."""
        key = {n.name: n.travel for n in self.nodes}
        for name, value in pose.items():
            low, high = self.travel.get(key.get(name, ""), (-np.inf, np.inf))
            if not low <= value <= high:
                raise ValueError(f"{name} = {value:g} leaves its travel, {low:g} to {high:g}")
        if both := [p for p in self.apart if all(abs(pose.get(k, 0.0)) > 1e-4 for k in p)]:
            raise ValueError(f"{both[0][0]} has to wait until {both[0][1]} is back at rest")
        return world_matrices(self.nodes, pose)

    def merged(self, moving: bool = True) -> Blocks:
        """All parts in one grid; refused when a part takes a cell it was not let into."""
        return join({name: part for name, part in self.parts.items() if moving or name not in self.moving}, self.over)

    def check(self) -> None:
        """Refuse a ship in which parts share a cell, a named feature of a part cannot be seen any more, or something asked for is not there."""
        whole = self.merged()
        as_asked(self.asked, self.merged(moving=False))
        for name, part in self.parts.items():
            if isinstance(part, Named):
                try:
                    part.check(within=whole)
                except ValueError as lost:
                    raise ValueError(f"{name}: {lost}") from None


DARK = {"gilt": "umber_riv", "brass": "umber_riv", "hoop": "umber_riv", "gilt_dk": "umber_riv", "casing": "umber", "copper": "umber", "hoop_dk": "umber"}


def dark_bronze(g: Blocks) -> Blocks:
    """Turns every bronze of a finished piece into the dwarves' own dark one, in place: next to it glass and fire are what shines."""
    for c, b in g.cells.items():
        if b.kind in DARK:
            dark = b._replace(kind=DARK[b.kind])
            try:
                dark.id                                                  # the block it would be
            except KeyError:
                raise ValueError(f"the {b.kind} at {tuple(map(int, c))} cannot become dark bronze, which has no {b.shape}: give that part another stone") from None
            g.cells[c] = dark
    return g


FORGED = {"iron": "dark_iron", "iron_worn": "dark_iron", "umber": "dark_bronze", "umber_riv": "dark_bronze"}   # single riveted blocks, and the great plates that run on over them


def forged(g: Blocks) -> Blocks:
    """Lays the forged plates over all iron and dark bronze of a finished piece, in place. A shape that has no plates, a low wall, stays as it is."""
    for c, b in g.cells.items():
        if b.kind in FORGED:
            plate = b._replace(kind=FORGED[b.kind])
            try:
                plate.id
            except KeyError:
                continue
            g.cells[c] = plate
    return g


def pair(g: Blocks, module: Blocks, x: int, d: int, z: int, turns: int = 0, both: bool = True, over: bool = False) -> None:
    """Place a wall piece with its wall face d blocks to port, and its mirror image to starboard. Named features keep their side."""
    one = Named()
    one.place(module, (x, -d, z), turns)
    g.place(one.said("to port"), over=over)
    if both:
        g.place(one.mirrored().said("to starboard"), over=over)
