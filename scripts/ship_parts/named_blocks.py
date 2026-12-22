"""Blocks drawn feature by feature, so that nothing a ship should have goes missing unnoticed.

Sizes are rounded, and a loop over a rounded size may run zero times without a word. So every feature is drawn with a pen
of its own, and `check` demands that each pen left at least one block that nothing drawn later has covered.
"""
from __future__ import annotations

from dataclasses import dataclass

from ship_parts.block_grid import AIR, SOUTH, Blocks, Cell


@dataclass(frozen=True)
class Pen:
    """Draws one named feature."""

    on: "Named"
    name: str

    def at(self, x: int, d: int, z: int, kind: str, shape: str = "cube", facing: int = SOUTH, top: bool = False) -> None:
        cell = self.on.cell(x, d, z)
        if self.on.exclusive and cell in self.on.cells:
            raise ValueError(f"the {self.name} would replace the {self.on.owner[cell]} at {cell}")
        self.on.put(*cell, kind, shape, facing, top)
        self.on.owner[cell] = self.name

    def column(self, x: int, d: int, low: int, high: int, kind: str) -> None:
        """Blocks from `low`, in blocks, up to `high`, in half blocks."""
        for z in range(low, high // 2):
            self.at(x, d, z, kind)
        if high % 2:
            self.at(x, d, high // 2, kind, "slab")


class Named(Blocks):
    """Blocks that remember which feature each belongs to. When `exclusive`, no feature may draw over another."""

    def __init__(self, exclusive: bool = False) -> None:
        super().__init__()
        self.exclusive = exclusive
        self.owner: dict[Cell, str] = {}
        self.needed: set[str] = set()

    def cell(self, x: int, d: int, z: int) -> Cell:
        return x, d, z

    def pen(self, name: str, needed: bool = True) -> Pen:
        """The pen for a feature. Only filling that a snug fit can do without is not `needed`."""
        if needed:
            self.needed.add(name)
        return Pen(self, name)

    def pens(self, *names: str) -> tuple[Pen, ...]:
        return tuple(self.pen(name) for name in names)

    def check(self, within: Blocks | None = None) -> None:
        """Refuse a size at which a needed feature has no block left, here or `within` the ship this was placed into."""
        whole = within or self
        left = {self.owner[c] for c, b in self.cells.items() if c in self.owner and b is not AIR and whole.cells.get(c, AIR) == b}
        if gone := sorted(self.needed - left):
            raise ValueError(f"no blocks in the {', '.join(gone)}")


class Side(Named):
    """The port side, counted outboard from the centreline."""

    def cell(self, x: int, d: int, z: int) -> Cell:
        return x, -d - 1, z

    def both(self) -> Blocks:
        """This side and its mirror image."""
        g = Blocks()
        g.place(self)
        g.place(self.mirrored())
        return g
