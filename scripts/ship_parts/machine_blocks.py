"""Moving machinery from real blocks: full blocks and half blocks on a part's own grid, turned or slid as one piece.

A `Part` refuses blocks the game does not have and blocks that share a place. Gears are the one special case: a disc
of blocks with one-block teeth, each set square to the rim. Teeth are 1 wide with gaps of 1.5, so a pair rolls through
with visible play.
"""
from __future__ import annotations

from collections import Counter
from collections.abc import Iterator
import math

import numpy as np

import chains
from ship_parts.block_grid import EAST, KINDS, NORTH, SOUTH, WEST, Blocks, Overlap
from ship_parts.block_mesh import BlockMesh
from ship_parts.motion import Node

Range = tuple[int, int]
HALVES = {"-x": (0, 0), "+x": (0, 1), "-y": (1, 0), "+y": (1, 1), "-z": (2, 0), "+z": (2, 1)}  # axis, and which end of the cell is filled
COIL = {"": ("coil_down", "own", SOUTH), "+z": ("coil_up", "own", SOUTH), "-y": ("coil", "own", SOUTH), "+y": ("coil", "own", NORTH)}   # a winding by the half that it fills: it looks out to that side, and down when its plate fills the cell
OPEN = {"-x": EAST, "+x": WEST, "-y": NORTH, "+y": SOUTH}  # the side on which an upright half leaves its cell open
STAIRS = {"stair -x": False, "stair -x hung": True}  # lower towards -x, standing or hung upside down: the rounded nose of a shell
SLOPES = {f"slope {way}{hung}": (facing, bool(hung)) for way, facing in (("+y", NORTH), ("-y", SOUTH), ("+x", EAST), ("-x", WEST)) for hung in ("", " hung")}  # the side on which it is low, standing or hung: slanting edges and braces
CHAIN, HEAVY, LANTERN = "chain", "heavy chain", "lantern"  # the blocks here that are slimmer than their cell: a thin chain hanging straight down, the dwarves' heavy one, and what hangs on the thin one
SLIM = {CHAIN: (0.40625, 0.59375), HEAVY: (0.5 - chains.WIDTH["dark_iron_chain"] / 32, 0.5 + chains.WIDTH["dark_iron_chain"] / 32), LANTERN: (0.3125, 0.6875)}  # their width, across x and y
PITCH = 2.5   # one tooth and one gap, along the pitch circle
SLACK = 1e-6  # blocks nearer than this touch
BITE = 0.7    # how deep the teeth of two gears reach into each other


class Part:
    """Blocks by cell on one grid. The origin is a corner between blocks, where the part turns."""

    def __init__(self) -> None:
        self.cells: dict[tuple[int, int, int], tuple[str, str]] = {}
        self.teeth: list[tuple[np.ndarray, str]] = []  # corners of blocks that stand square to a rim
        self.axle = "y"                                # about which that rim turns, y or x

    def fill(self, x: Range, y: Range, z: Range, kind: str, half: str = "") -> None:
        for i in range(*x):
            for j in range(*y):
                for k in range(*z):
                    if kind:
                        self.cells[i, j, k] = (kind, half)
                    else:
                        self.cells.pop((i, j, k), None)

    def tube(self, x: Range, size: int, bore: int, kind: str, cut: bool = False) -> None:
        """Square tube along x, `size` and `bore` wide; `cut` leaves out the four corners."""
        a, b = size // 2, bore // 2
        for y in range(-a, a):
            for z in range(-a, a):
                inside = -b <= y < b and -b <= z < b
                corner = cut and y in (-a, a - 1) and z in (-a, a - 1)
                if not inside and not corner:
                    self.fill(x, (y, y + 1), (z, z + 1), kind)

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

    def place(self, other: "Part", at: tuple[int, int, int] = (0, 0, 0), mirror: bool = False, over: bool = False) -> None:
        """Join another part, moved by whole blocks and, when asked, mirrored to the other side of y = 0 first.

        It is refused where it would take a filled cell, unless it is laid `over` what is there."""
        for (x, y, z), (kind, half) in other.cells.items():
            if mirror:
                y, half = -y - 1, half.translate(str.maketrans("+-", "-+")) if "y" in half else half
            cell = x + at[0], y + at[1], z + at[2]
            if cell in self.cells and not over:
                raise Overlap(f"a {kind} block would take the cell {cell} of a {self.cells[cell][0]} block")
            self.cells[cell] = (kind, half)
        for corners, kind in other.teeth:
            self.teeth.append((corners * (1, -1 if mirror else 1, 1) + at, kind))

    def turned(self) -> "Part":
        """The part a quarter to the left, seen from above: a gear about y becomes one about x."""
        g, halves = Part(), {"-x": "-y", "+x": "+y", "-y": "+x", "+y": "-x"}
        for (x, y, z), (kind, half) in self.cells.items():
            if half in STAIRS or half in SLOPES:
                raise ValueError(f"a {half} is not turned here")
            g.cells[-y - 1, x, z] = (kind, halves.get(half, half))
        g.teeth = [(np.stack([-c[..., 1], c[..., 0], c[..., 2]], -1), kind) for c, kind in self.teeth]
        g.axle = "x" if self.axle == "y" else "y"
        return g

    def recolour(self, kinds: dict[str, str]) -> None:
        """Every block of one kind in another, by a table of kinds."""
        self.cells = {c: (kinds.get(kind, kind), half) for c, (kind, half) in self.cells.items()}
        self.teeth = [(corners, kinds.get(kind, kind)) for corners, kind in self.teeth]

    def boxes(self) -> list[tuple[np.ndarray, str]]:
        """Every block as (low, high), with its kind. A slope counts with its whole cell, so nothing passes through its open corner."""
        out = []
        for cell, (kind, half) in self.cells.items():
            if half in STAIRS:
                out += [(box, kind) for box in _stair(cell, STAIRS[half])]
                continue
            box = np.array([cell, cell], float) + ((0,), (1,))
            if half in SLIM:
                box[:, :2] = np.array(cell[:2]) + np.reshape(SLIM[half], (2, 1))
            elif half in HALVES:
                axis, end = HALVES[half]
                box[1 - end, axis] = cell[axis] + 0.5
            out.append((box, kind))
        return out

    def states(self) -> list[str]:
        """Every block as written in a command, on the part's own grid. Refused when the game has no such block or state."""
        return list(_placed({(n, 0, 0): what for n, what in enumerate([*self.cells.values(), *((kind, "") for _, kind in self.teeth)])}).states().values())

    def blocks(self) -> Blocks:
        """The part as blocks that a ship can place. Refused for one with teeth, which stand in no grid."""
        if self.teeth:
            raise ValueError("teeth cannot be placed as blocks")
        return _placed(self.cells)

    def prisms(self) -> tuple[np.ndarray, np.ndarray]:
        """Every block as seen along the axle, its four corners there and its two ends along it: the cells first, then the teeth."""
        a, u = (1, 0) if self.axle == "y" else (0, 1)
        boxes = [box for box, _ in self.boxes()]
        rings = [box[[0, 1, 1, 0], u:u + 1] * (1, 0) + box[[0, 0, 1, 1], 2:3] * (0, 1) for box in boxes] + [c[0][:, [u, 2]] for c, _ in self.teeth]
        return np.array(rings).reshape(-1, 4, 2), np.sort(np.array([box[:, a] for box in boxes] + [c[:, 0, a] for c, _ in self.teeth]).reshape(-1, 2), axis=1)

    def mesh(self) -> BlockMesh:
        """Rows of like blocks become one solid; textures repeat by the block, so the rows still read as blocks.

        Refused when the game lacks one of the blocks, or when a tooth shares its place with another block."""
        made = self.states()
        blocks = _Prisms(*self.prisms())
        if shared := sum(len(blocks.near(n)[0]) for n in range(len(self.boxes()), len(self.boxes()) + len(self.teeth))):
            raise Overlap(f"teeth share their place with other blocks of the part, {shared} times")
        m, left = BlockMesh(), dict(self.cells)
        for cell in sorted(self.cells):
            if cell not in left:
                continue
            what, (x, y, z), n = left.pop(cell), cell, 1
            if what[1] in STAIRS:
                for box in _stair(cell, STAIRS[what[1]]):
                    m.box(*zip(*box.tolist()), KINDS[what[0]].tile)
                continue
            if what[1] in SLIM:
                low, high = SLIM[what[1]]
                m.box((x + low, x + high), (y + low, y + high), (z, z + 1), KINDS[what[0]].tile)
                continue
            while what[1] not in ("-x", "+x") and not (what[1] in SLOPES and "x" in what[1]) and left.get((x + n, y, z)) == what:
                left.pop((x + n, y, z))
                n += 1
            if what[1] in SLOPES:
                facing, hung = SLOPES[what[1]]
                foot, tip = (z + 1, z) if hung else (z, z + 1)
                if facing in (NORTH, SOUTH):
                    back = y if facing == NORTH else y + 1
                    m.loft(np.array([[(end, back, foot), (end, 2 * y + 1 - back, foot), (end, back, tip)] for end in (x, x + n)], float), (1, 2), KINDS[what[0]].tile)
                else:
                    back = x + 1 if facing == WEST else x
                    m.loft(np.array([[(back, end, foot), (2 * x + 1 - back, end, foot), (back, end, tip)] for end in (y, y + 1)], float), (0, 2), KINDS[what[0]].tile)
                continue
            box = np.array([(x, y, z), (x + n, y + 1, z + 1)], float)
            if what[1]:
                axis, end = HALVES[what[1]]
                box[1 - end, axis] = cell[axis] + 0.5
            m.box(*zip(*box), KINDS[what[0]].tile)
        for corners, kind in self.teeth:
            m.loft(list(corners), (0, 2) if self.axle == "y" else (1, 2), KINDS[kind].tile)
        m.made = made
        return m


def _stair(cell: tuple[int, int, int], hung: bool) -> list[np.ndarray]:
    """The two boxes of a stair that is low towards -x: its flat half, and the block's rear over or under it."""
    x, y, z = cell
    flat, rear = (z + 0.5, z) if hung else (z, z + 0.5)
    return [np.array([(x, y, flat), (x + 1, y + 1, flat + 0.5)]), np.array([(x + 0.5, y, rear), (x + 1, y + 1, rear + 0.5)])]


def _placed(cells: dict[tuple[int, int, int], tuple[str, str]]) -> Blocks:
    g = Blocks()
    for cell, (kind, half) in cells.items():
        if kind == "coil":
            g.put(*cell, *COIL[half])
            continue
        if half in STAIRS:
            g.put(*cell, kind, "stairs", WEST, STAIRS[half])
            continue
        if half in SLOPES:
            g.put(*cell, kind, "slope", *SLOPES[half])
            continue
        shape = "own" if half in SLIM else "slab" if half in ("-z", "+z") else "half" if half else "cube"
        g.put(*cell, kind, shape, OPEN.get(half, EAST), half in ("+z", LANTERN))  # glass lies along x, as every part does
    return g


class _Prisms:
    """Blocks in any place, for finding those that share matter or a face with one of them."""

    def __init__(self, rings: np.ndarray, ends: np.ndarray):
        self.rings, self.ends = rings, ends
        self.low, self.high = (np.column_stack([f(rings[..., 0], axis=1), f(ends, axis=1), f(rings[..., 1], axis=1)]) for f in (np.min, np.max))
        if not len(ends):
            return
        self.axis = int(np.argmax(self.high.max(0) - self.low.min(0)))  # along the longest way only a few blocks lie beside each other
        self.order = np.argsort(self.low[:, self.axis])
        self.sorted, self.widest = self.low[self.order, self.axis], (self.high - self.low)[:, self.axis].max()

    def near(self, n: int) -> tuple[np.ndarray, np.ndarray]:
        """The blocks that share matter with block `n`, and those that touch one of its faces. An edge alone does not count."""
        first = np.searchsorted(self.sorted, self.low[n, self.axis] - self.widest - 1)
        some = np.sort(self.order[first:np.searchsorted(self.sorted, self.high[n, self.axis] + 1)])  # all others lie too far along that way
        others = some[self._close(n, some) & (some != n)]
        shares, faces = self._meet(np.full(len(others), n), others)
        return others[shares], others[faces]

    def pairs(self) -> Iterator[tuple[np.ndarray, np.ndarray]]:
        """All blocks that share matter or a face, as many pairs at a time as are asked in one go."""
        if not len(self.ends):
            return
        ends = np.searchsorted(self.sorted, self.high[self.order, self.axis] + 1)
        ways = ends - np.arange(len(ends)) - 1  # how many of those that begin later may reach each of them
        for i in np.split(np.arange(len(ends)), np.flatnonzero(np.diff(np.cumsum(ways) // 1_000_000)) + 1):
            a = np.repeat(i, ways[i])
            b = a + 1 + np.arange(len(a)) - np.repeat(np.cumsum(ways[i]) - ways[i], ways[i])
            a, b = self.order[a], self.order[b]
            close = self._close(a, b)
            a, b = a[close], b[close]
            for k in range(0, len(a), 100_000):
                shares, faces = self._meet(a[k:k + 100_000], b[k:k + 100_000])
                yield a[k:k + 100_000][shares | faces], b[k:k + 100_000][shares | faces]

    def _close(self, a: np.ndarray | int, b: np.ndarray) -> np.ndarray:
        return ((self.low[b] < self.high[a] + SLACK) & (self.high[b] > self.low[a] - SLACK)).all(1)

    def _meet(self, one: np.ndarray, other: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
        """Whether two blocks share matter, and whether they touch with a face, for each pair."""
        a, b = self.rings[one], self.rings[other]
        edges = np.concatenate([r[:, 1:3] - r[:, 0:2] for r in (a, b)], 1)
        edges = edges / np.linalg.norm(edges, axis=-1, keepdims=True)
        ways, sides = np.concatenate([edges, -edges], 1), np.concatenate([edges[..., ::-1] * (1, -1)] * 2, 1)
        pa, pb, sa, sb = (np.einsum("mkd,med->mek", r, e) for e in (ways, sides) for r in (a, b))
        gaps = pb.min(-1) - pa.max(-1)
        across = gaps.max(-1)
        rows = [(np.where(on, s, np.inf).min(-1), np.where(on, s, -np.inf).max(-1)) for on, s in ((pa > pa.max(-1, keepdims=True) - SLACK, sa), (pb < pb.min(-1, keepdims=True) + SLACK, sb))]
        shared = np.minimum(rows[0][1], rows[1][1]) - np.maximum(rows[0][0], rows[1][0])  # length of side that lies on side, in each direction
        side = ((abs(gaps) <= SLACK) & (shared > SLACK)).any(-1)
        along = np.maximum(self.ends[other, 0] - self.ends[one, 1], self.ends[one, 0] - self.ends[other, 1])
        faces = (across < -SLACK) & (abs(along) <= SLACK) | (abs(across) <= SLACK) & side & (along < -SLACK)
        return np.maximum(across, along) < -SLACK, faces


def loose(parts: dict[str, Part], nodes: list[Node]) -> list[str]:
    """Blocks without a chain of touching faces to the rest of what they move with. All that stands still is one piece."""
    tree, bodies = {n.name: n for n in nodes}, {}
    for n in nodes:
        if n.mesh:
            at, top = np.zeros(3), n
            while not (top.travel or top.aim) and top.parent:
                if top.mirror:
                    raise ValueError(f"{top.name}: a mirrored piece without a joint")
                at, top = at + top.at, tree[top.parent]
            moves = bool(top.travel or top.aim)
            rings, ends = parts[n.mesh].prisms()
            if parts[n.mesh].axle != "y" and (not moves or len([k for k in nodes if k.mesh and k.parent == n.name])):
                raise ValueError(f"{n.name}: a wheel about x is looked at alone, so it needs a joint of its own and carries nothing")
            at = at if moves else at + top.at
            bodies.setdefault(top.name if moves else "what stands still", []).append((rings + at[[0, 2]], ends + at[1]))
    out = []
    for name, pieces in bodies.items():
        blocks = _Prisms(*(np.concatenate(p) for p in zip(*pieces)))
        piece = list(range(len(blocks.ends)))  # each block points on to another of its piece, the last one to itself

        def last(n: int) -> int:
            while piece[n] != n:
                piece[n] = n = piece[piece[n]]
            return n

        for one, other in blocks.pairs():
            for a, b in zip(one.tolist(), other.tolist()):
                piece[last(a)] = last(b)
        sizes = Counter(map(last, range(len(piece)))).values()
        if len(sizes) > 1:
            out.append(f"{name}: {sum(sizes) - max(sizes)} blocks hang on nothing")
    return out


def pitch_radius(teeth: int) -> float:
    return PITCH * teeth / (2 * math.pi)


def gear(teeth: int, phase: float = 0.0, rim: int = 2, spokes: bool = True, width: int = 2, arms: str = "gilt", hub: str = "casing") -> Part:
    """Gear about the y axis: tyre, cross of spokes and hub, all in whole blocks, `width` blocks thick.

    `phase` is the angle of the first tooth in degrees, from +x towards +z. The disc ends where the teeth begin. Each
    tooth stands on a foot of whole blocks, clamped between two cheeks half a block thick that are the edge of the disc.
    """
    if width < 2:
        raise ValueError("a gear needs two layers of blocks, to hold the feet of its teeth between them")
    g = Part()
    tip = pitch_radius(teeth) + BITE / 2
    root, n = tip - 1, math.ceil(tip)
    for x in range(-n, n):
        for z in range(-n, n):
            far = math.hypot(max(abs(x), abs(x + 1)), max(abs(z), abs(z + 1)))
            near = math.hypot(x + 0.5, z + 0.5)
            if far > root:
                continue
            tyre, middle, arm = near > root - rim - 0.6, near < 2.3, spokes and (x in (-1, 0) or z in (-1, 0))
            if far > tip - 2:  # the feet need this place
                g.fill((x, x + 1), (0, 1), (z, z + 1), "gilt", "-y")
                g.fill((x, x + 1), (width - 1, width), (z, z + 1), "gilt", "+y")
            elif tyre or middle or arm or not spokes:
                g.fill((x, x + 1), (0, width), (z, z + 1), hub if middle else "gilt" if tyre else arms)
    for k in range(teeth):
        a = math.radians(phase + 360 * k / teeth)
        c, s = math.cos(a), math.sin(a)
        feet = [(tip - 2, y + 0.5, "casing") for y in range(width - 1)]
        for out, y, kind in [(tip - 1, y, "gilt") for y in range(width)] + feet:
            ring = np.array([[r * c - w * s, y, r * s + w * c] for r, w in ((out, -0.5), (out + 1, -0.5), (out + 1, 0.5), (out, 0.5))])
            g.teeth.append((np.stack([ring, ring + (0, 1, 0)]), kind))
    return g


def mesh_phase(teeth: int, mate: int, line: float) -> float:
    """Phase of the partner lying in direction `line` (degrees) from a gear whose first tooth is at 0, both at rest."""
    past = (line / (360 / teeth)) % 1  # how far the line is past a tooth, in teeth
    return line + 180 + (past + 0.5) * 360 / mate
