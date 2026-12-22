"""Blocks drawn feature by feature, so that nothing a ship should have goes missing unnoticed.

Sizes are rounded, and a loop over a rounded size may run zero times without a word. So every feature is drawn with a pen
of its own, and `check` demands that each pen left at least one block that nothing drawn later has covered.
"""
from __future__ import annotations

from dataclasses import dataclass

import numpy as np

from ship_parts.block_grid import AIR, SOUTH, Blocks, Cell
from ship_parts.dwarven_kit import Range
from ship_parts.forge_lava import LOOKS

FAR = 200  # blocks from a feature within which a ship could hide it


def _outside(free: np.ndarray) -> np.ndarray:
    """The part of the `free` cells that is reached from the edges of the grid, face to face."""
    out, before = np.zeros_like(free), -1
    for axis in range(3):
        for end in (0, -1):
            np.moveaxis(out, axis, 0)[end] = True
    out &= free
    while before != (before := int(out.sum())):
        for axis in range(3):
            reached, open_ = np.moveaxis(out, axis, 0), np.moveaxis(free, axis, 0)
            for order in (range(1, len(reached)), range(len(reached) - 2, -1, -1)):
                for i in order:
                    reached[i] |= reached[i - (1 if order.step == 1 else -1)] & open_[i]
    return out


def breaches(before: Blocks, after: Blocks) -> list[Cell]:
    """Spaces that lay closed in by blocks and stand open to the outside once the blocks are changed. A block of any shape closes its space."""
    filled = [np.array([c for c, b in g.cells.items() if b is not AIR]).reshape(-1, 3) for g in (before, after)]
    low = np.concatenate(filled).min(0) - 1
    free = np.ones((2, *(np.concatenate(filled).max(0) - low + 2)), bool)
    for grid, cells in zip(free, filled):
        grid[tuple((cells - low).T)] = False
    return [tuple(c) for c in (np.argwhere(free[0] & ~_outside(free[0]) & _outside(free[1])) + low).tolist()]


@dataclass(frozen=True)
class Pen:
    """Draws one named feature."""

    on: "Named"
    name: str

    def at(self, x: int, d: int, z: int, kind: str, shape: str = "cube", facing: int = SOUTH, top: bool = False) -> None:
        self.put(*self.on.cell(x, d, z), kind, shape, facing, top)

    def put(self, x: int, y: int, z: int, kind: str, shape: str = "cube", facing: int = SOUTH, top: bool = False) -> None:
        """As `Blocks.put`, in the grid's own coordinates."""
        cell = x, y, z
        if self.on.exclusive and cell in self.on.cells:
            raise ValueError(f"the {self.name} would replace the {self.on.owner.get(cell, 'block without a name')} at {cell}")
        self.on.put(*cell, kind, shape, facing, top)
        self.on.owner[cell] = self.name

    def fill(self, x: Range, y: Range, z: Range, kind: str, shape: str = "cube", facing: int = SOUTH, top: bool = False) -> None:
        for i in range(*x):
            for j in range(*y):
                for k in range(*z):
                    self.put(i, j, k, kind, shape, facing, top)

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
        self.shown: dict[str, tuple[Cell, int, bool]] = {}  # features that must be seen: from which side, how far off nothing may stand, and whether lava may

    def cell(self, x: int, d: int, z: int) -> Cell:
        return x, d, z

    def pen(self, name: str, needed: bool = True, shown: Cell | None = None, clear: int = FAR, under_lava: bool = False) -> Pen:
        """The pen for a feature. Only filling that a snug fit can do without is not `needed`.

        What is there to be looked at, such as a sign, is `shown` towards a side: the finished ship must leave some of it in
        sight from `clear` blocks away. Lava hides it like anything else, unless it is meant to lie `under_lava` for now."""
        if shown:
            self.shown[name] = shown, clear, under_lava
        if needed:
            self.needed.add(name)
        return Pen(self, name)

    def pens(self, *names: str) -> tuple[Pen, ...]:
        return tuple(self.pen(name) for name in names)

    def place(self, other: Blocks, at: Cell = (0, 0, 0), turns: int = 0, over: bool = False) -> None:
        """What comes from another named grid keeps its features, and they are needed here as well."""
        super().place(other, at, turns, over)
        for (x, y, z) in other.cells:
            i, j = x, y
            for _ in range(turns % 4):
                i, j = -j - 1, i
            self.owner.pop(cell := (i + at[0], j + at[1], z + at[2]), None)
            if isinstance(other, Named) and (x, y, z) in other.owner:
                self.owner[cell] = other.owner[x, y, z]
        if isinstance(other, Named):
            self.needed |= other.needed
            for name, ((i, j, k), *how) in other.shown.items():
                for _ in range(turns % 4):
                    i, j = -j, i
                self.shown[name] = (i, j, k), *how

    def mirrored(self) -> "Named":
        g = Named(self.exclusive)
        g.cells = super().mirrored().cells
        g.owner = {(x, -y - 1, z): name for (x, y, z), name in self.owner.items()}
        g.needed = set(self.needed)
        g.shown = {name: ((i, -j, k), *how) for name, ((i, j, k), *how) in self.shown.items()}
        return g

    def said(self, where: str) -> "Named":
        """The same blocks with `where` behind the name of every feature, for one of several alike."""
        g = Named(self.exclusive)
        g.cells, g.owner, g.needed = dict(self.cells), {c: f"{n} {where}" for c, n in self.owner.items()}, {f"{n} {where}" for n in self.needed}
        g.shown = {f"{n} {where}": how for n, how in self.shown.items()}
        return g

    def check(self, within: Blocks | None = None) -> None:
        """Refuse a size at which a needed feature has no block left, here or `within` the ship this was placed into."""
        whole = within or self
        left = {self.owner[c] for c, b in self.cells.items() if c in self.owner and b is not AIR and whole.cells.get(c, AIR) == b}
        if gone := sorted(self.needed - left):
            raise ValueError(f"no blocks in the {', '.join(gone)}")
        hides = lambda b, under_lava: b is not AIR and not (under_lava and b.kind in LOOKS)
        free = lambda c, way, clear, under_lava: not any(hides(whole.cells.get((c[0] + n * way[0], c[1] + n * way[1], c[2] + n * way[2]), AIR), under_lava) for n in range(1, clear + 1))
        if within and (hidden := sorted(name for name, how in self.shown.items() if not any(free(c, *how) for c, of in self.owner.items() if of == name))):
            raise ValueError(f"nobody can see the {', '.join(hidden)}")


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
