"""Moving machinery from real blocks: full blocks and half blocks on a part's own grid, turned or slid as one piece.

A `Part` refuses anything else. Gears are the one special case: a disc of blocks with one-block teeth, each set
square to the rim. Teeth are 1 wide with gaps of 1.5, so a pair rolls through with visible play.
"""
from __future__ import annotations

import math

import numpy as np

from ship_parts.block_grid import KINDS
from ship_parts.block_mesh import BlockMesh

Range = tuple[int, int]
HALVES = {"-x": (0, 0), "+x": (0, 1), "-y": (1, 0), "+y": (1, 1), "-z": (2, 0), "+z": (2, 1)}  # axis, and which end of the cell is filled
CHAIN = "chain"  # the one block here that is slimmer than its cell: a chain hanging straight down
PITCH = 2.5   # one tooth and one gap, along the pitch circle
BITE = 0.7    # how deep the teeth of two gears reach into each other


class Part:
    """Blocks by cell on one grid. The origin is a corner between blocks, where the part turns."""

    def __init__(self) -> None:
        self.cells: dict[tuple[int, int, int], tuple[str, str]] = {}
        self.teeth: list[tuple[np.ndarray, str]] = []  # corners of blocks that stand square to a rim

    def fill(self, x: Range, y: Range, z: Range, kind: str, half: str = "") -> None:
        for i in range(*x):
            for j in range(*y):
                for k in range(*z):
                    if kind:
                        self.cells[i, j, k] = (kind, half)
                    else:
                        self.cells.pop((i, j, k), None)

    def tube(self, x: Range, size: int, bore: int, kind: str, cut: bool = False, low: str = "") -> None:
        """Square tube along x, `size` and `bore` wide; `cut` leaves out the four corners, `low` is the stone of its lower half."""
        a, b = size // 2, bore // 2
        for y in range(-a, a):
            for z in range(-a, a):
                inside = -b <= y < b and -b <= z < b
                corner = cut and y in (-a, a - 1) and z in (-a, a - 1)
                if not inside and not corner:
                    self.fill(x, (y, y + 1), (z, z + 1), low if low and z < -a + 2 else kind)

    def band(self, x: Range, size: int, kind: str) -> None:
        """Half blocks laid flat round a square tube, half a block proud."""
        a = size // 2
        self.fill(x, (-a, a), (a, a + 1), kind, "-z")
        self.fill(x, (-a, a), (-a - 1, -a), kind, "+z")
        self.fill(x, (a, a + 1), (-a, a), kind, "-y")
        self.fill(x, (-a - 1, -a), (-a, a), kind, "+y")

    def eye(self, x: Range, y: Range, z: Range, at: tuple[float, float], kind: str) -> None:
        """Bearing plate across y with a hole 3 wide about `at` (x, z), in which a square pin 2 wide can turn."""
        def side(cell: int, centre: float) -> tuple[bool, str]:
            """Whether the hole touches this cell along one axis, and which half of it stays filled when it is cut."""
            lo, hi = cell - centre, cell + 1 - centre
            return hi > -1.5 and lo < 1.5, "-" if lo < -1.5 < hi else "+" if lo < 1.5 < hi else ""

        for i in range(*x):
            for k in range(*z):
                (inx, cutx), (inz, cutz) = side(i, at[0]), side(k, at[1])
                if not (inx and inz) or cutx and cutz:  # a corner of the hole: the pin's own corner just clears a full block
                    self.fill((i, i + 1), y, (k, k + 1), kind)
                elif cutx or cutz:
                    self.fill((i, i + 1), y, (k, k + 1), kind, cutx + "x" if cutx else cutz + "z")

    def place(self, other: "Part", at: tuple[int, int, int] = (0, 0, 0), mirror: bool = False) -> None:
        """Join another part, moved by whole blocks and, when asked, mirrored to the other side of y = 0 first."""
        for (x, y, z), (kind, half) in other.cells.items():
            if mirror:
                y, half = -y - 1, {"-y": "+y", "+y": "-y"}.get(half, half)
            self.cells[x + at[0], y + at[1], z + at[2]] = (kind, half)
        for corners, kind in other.teeth:
            self.teeth.append((corners * (1, -1 if mirror else 1, 1) + at, kind))

    def boxes(self) -> list[tuple[np.ndarray, str]]:
        """Every block as (low, high), with its kind."""
        out = []
        for cell, (kind, half) in self.cells.items():
            box = np.array([cell, cell], float) + ((0,), (1,))
            if half == CHAIN:
                box[:, :2] = np.array(cell[:2]) + ((0.40625,), (0.59375,))
            elif half:
                axis, end = HALVES[half]
                box[1 - end, axis] = cell[axis] + 0.5
            out.append((box, kind))
        return out

    def mesh(self) -> BlockMesh:
        """Rows of like blocks become one solid; textures repeat by the block, so the rows still read as blocks."""
        m, left = BlockMesh(), dict(self.cells)
        for cell in sorted(self.cells):
            if cell not in left:
                continue
            what, (x, y, z), n = left.pop(cell), cell, 1
            if what[1] == CHAIN:
                m.box((x + 0.40625, x + 0.59375), (y + 0.40625, y + 0.59375), (z, z + 1), KINDS[what[0]].tile)
                continue
            while what[1] not in ("-x", "+x") and left.get((x + n, y, z)) == what:
                left.pop((x + n, y, z))
                n += 1
            box = np.array([(x, y, z), (x + n, y + 1, z + 1)], float)
            if what[1]:
                axis, end = HALVES[what[1]]
                box[1 - end, axis] = cell[axis] + 0.5
            m.box(*zip(*box), KINDS[what[0]].tile)
        for corners, kind in self.teeth:
            m.loft(list(corners), (0, 2), KINDS[kind].tile)
        return m


def pitch_radius(teeth: int) -> float:
    return PITCH * teeth / (2 * math.pi)


def gear(teeth: int, phase: float = 0.0, rim: int = 2, spokes: bool = True, width: int = 2) -> Part:
    """Gear about the y axis: tyre, cross of spokes and hub, all in whole blocks, `width` blocks thick.

    `phase` is the angle of the first tooth in degrees, from +x towards +z. The disc ends where the teeth begin; each
    tooth stands on a narrower foot sunk into the middle of the disc, so no two faces lie in one plane.
    """
    g = Part()
    tip = pitch_radius(teeth) + BITE / 2
    root, n = tip - 1, math.ceil(tip)
    for x in range(-n, n):
        for z in range(-n, n):
            far = math.hypot(max(abs(x), abs(x + 1)), max(abs(z), abs(z + 1)))
            near = math.hypot(x + 0.5, z + 0.5)
            if far > root:
                continue
            tyre, hub, arm = near > root - rim - 0.6, near < 2.3, spokes and (x in (-1, 0) or z in (-1, 0))
            if tyre or hub or arm or not spokes:
                g.fill((x, x + 1), (0, width), (z, z + 1), "casing" if hub else "gilt")
    for k in range(teeth):
        a = math.radians(phase + 360 * k / teeth)
        c, s = math.cos(a), math.sin(a)
        feet = [(tip - 2, y + 0.5, "casing") for y in range(width - 1)] or [(tip - 2, 0, "casing")]
        for out, y, kind in [(tip - 1, y, "gilt") for y in range(width)] + feet:
            ring = np.array([[r * c - w * s, y, r * s + w * c] for r, w in ((out, -0.5), (out + 1, -0.5), (out + 1, 0.5), (out, 0.5))])
            g.teeth.append((np.stack([ring, ring + (0, 1, 0)]), kind))
    return g


def mesh_phase(teeth: int, mate: int, line: float) -> float:
    """Phase of the partner lying in direction `line` (degrees) from a gear whose first tooth is at 0, both at rest."""
    past = (line / (360 / teeth)) % 1  # how far the line is past a tooth, in teeth
    return line + 180 + (past + 0.5) * 360 / mate
