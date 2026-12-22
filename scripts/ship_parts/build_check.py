"""Do the blocks of this ship exist, hold together and stay where they are? Closed by default: what is not known is a NO.

A ship is a hull of placed blocks plus assemblies that move. Her blocks come from the material table (`KINDS`) and two
fluids, each in a family that fixes its states, its shape and its role. Connection counts only where two shapes share
part of a face. The game itself has the last word, by `just prove-build`.
Axes: x from bow to stern (east), y to starboard (north in the game), z up, one unit a block.
"""
from __future__ import annotations

from collections import Counter
from dataclasses import dataclass, field
from functools import lru_cache
import gzip
from itertools import product
import re
import struct

import numpy as np

from ship_parts.block_grid import KINDS, LINES, SLOPES
from ship_parts.block_mesh import BlockMesh
from ship_parts.game_blocks import listed
from ship_parts.solaric_blocks import SOLARIC
from ship_parts.solaric_kit import HUMAN

Cell = tuple[int, int, int]
TABLE = {name: k for name, k in KINDS.items() if name in HUMAN | SOLARIC or not k.cube or k.cube != k.other}  # the building materials, without the furniture of the houses
CAP = 500_000
SOLID, PARTIAL, HELD, FLUID = "solid", "partial", "needs support", "fluid"
SIDES = ("north", "west", "south", "east")  # each a quarter turn to the left of the one before
_OFF, _DRY = ("false", "true"), {"waterlogged": ("false",)}
_FLAT, _ARMS = {"facing": SIDES}, dict.fromkeys(SIDES, ("false", "true"))
# Family: role, and every property with its values, the game's default first.
FAMILIES: dict[str, tuple[str, dict[str, tuple[str, ...]]]] = {
    "slab": (PARTIAL, {"type": ("bottom", "top", "double")} | _DRY),
    "upright": (PARTIAL, {"side": (*SIDES, "double")} | _DRY),
    "stairs": (PARTIAL, _FLAT | {"half": ("bottom", "top"), "shape": ("straight", "inner_left", "inner_right", "outer_left", "outer_right")} | _DRY),
    "wall": (PARTIAL, dict.fromkeys(SIDES, ("none", "low", "tall")) | {"up": ("true", "false")} | _DRY),
    "fence": (PARTIAL, _ARMS | _DRY),
    "bars": (PARTIAL, _ARMS | _DRY),
    "pane": (PARTIAL, _ARMS | _DRY),
    "trapdoor": (PARTIAL, _FLAT | {"half": ("bottom", "top"), "open": _OFF, "powered": ("false",)} | _DRY),
    **dict.fromkeys(SLOPES, (PARTIAL, _FLAT | {"half": ("lower", "upper")} | _DRY)),
    "sail": (PARTIAL, {"facing": (*SIDES, "up", "down")}),
    "door": (HELD, _FLAT | {"half": ("lower", "upper"), "hinge": ("left", "right"), "open": _OFF, "powered": ("false",)}),
    "lantern": (HELD, {"hanging": _OFF} | _DRY),
    "chain": (HELD, {"axis": ("y", "x", "z")} | _DRY),
    "fluid": (FLUID, {"level": ("0",)}),
    # Thin lines on a surface fall off it when it goes; small models stand by themselves and carry what stands on them.
    "line": (HELD, {"down": ("true", "false")} | dict.fromkeys(("up", *SIDES), _OFF) | _DRY),
    "half_line": (HELD, {"face": ("down", "up", *SIDES), "side": (*SIDES, "up", "down")} | _DRY),
    "cut_crystal": (PARTIAL, {"facing": ("up", "down", *SIDES)} | _DRY),
    "crystal_spire": (PARTIAL, {"facing": ("up", "down", *SIDES), "part": ("shaft", "base", "tip")} | _DRY),
    "petal_hinge": (PARTIAL, {"axis": ("y", "x", "z"), "part": ("axle", "drum")} | _DRY),
}
CUBES = {"neutron:honeyglass": {"axis": ("y", "x", "z")}, "neutron:holdstone_pillar": {"axis": ("y", "x", "z")}, "neutron:ember_plate": {"heat": ("0", "1", "2", "3")},
         "neutron:ember_seam": {"facing": ("down", "up", *SIDES)}, "neutron:gold_trim": {"axis": ("y", "x", "z")}, "neutron:crystal_panel": {"lit": ("true", "false"), "tone": ("calm", "amber", "gold")}, "neutron:ember_line": {"glow": ("dull", "dark", "lit")}, "neutron:quenchglass": {"axis": ("y", "x", "z")},
         "neutron:forge_lava": {"crust": ("lake", "rim", "set", "furnace", "blaze")}, "neutron:forge_lava_stream": {"facing": SIDES},
         "neutron:gallery_window": {"lights": ("white", "blue", "amber")}, "neutron:red_canvas_seam": {"axis": ("y", "x", "z")}, "minecraft:stripped_dark_oak_log": {"axis": ("y", "x", "z")}, "minecraft:barrel": {"facing": (*SIDES, "up", "down"), "open": _OFF}}
LIT = {f"neutron:crystal_panel{shape}": {"lit": ("true", "false")} for shape in ("_slab", "_upright_slab")} | {"neutron:gallery_window_steep_slope": {"lights": ("blue", "white", "amber")}} | dict.fromkeys(("neutron:crystal_conduit", "neutron:crystal_conduit_half"), {"glow": ("2", "0", "1", "3")})  # these shine as well
# Posts of a small model along the way it points, or along its axis: width, and from where to where. Half pixels are left out.
POSTS = {"cut_crystal": ((12, 0, 5), (10, 5, 9), (7, 9, 15)), "base": ((10, 0, 2), (8, 2, 16)), "shaft": ((6, 0, 16),), "tip": ((6, 0, 8), (4, 8, 16)), "axle": ((6, 0, 16),), "drum": ((14, 0, 16),)}
WAYS = {"up": (2, 1), "down": (2, -1), "east": (0, 1), "west": (0, -1), "north": (1, 1), "south": (1, -1)}  # axis, and which way along it
JOINED = ("wall", "fence", "bars", "pane", "stairs")  # families whose neighbours decide part of their state
FLUIDS = ("minecraft:lava", "minecraft:water")
_FULL = {n.partition("[")[0] for k in TABLE.values() for n in (k.cube,) if n}
_WRITTEN = re.compile(r"([a-z0-9_]+:[a-z0-9_]+)(?:\[([a-z_]+=[a-z0-9_]+(?:,[a-z_]+=[a-z0-9_]+)*)\])?")


ASK = "then `just joins-table` asks the game how its walls and fences treat it"


def family(plain: str) -> str:
    """Family of a block id; refused when the material table does not have it, or nobody has said what it is."""
    if plain in FLUIDS:
        return "fluid"
    if plain not in listed():
        raise KeyError(f"{plain} is not in the material table: enter it in KINDS or LINES of block_grid.py and run `python3 scripts/ship_parts/game_blocks.py`; {ASK}")
    if plain in _FULL:
        if listed()[plain] and plain not in CUBES:
            raise KeyError(f"nobody has listed the states of {plain}: enter them in CUBES of build_check.py; {ASK}")
        return "cube"
    if plain in LINES:
        return "half_line" if plain.endswith("_half") else "line"
    if plain.partition(":")[2] in FAMILIES and plain.startswith("neutron:"):
        return plain.partition(":")[2]
    end = "upright" if plain.endswith("_upright_slab") else plain.rpartition("_")[2].rpartition(":")[2]
    end = plain.split("_")[-2] if end == "slope" else end
    if end not in FAMILIES:
        raise KeyError(f"nobody has said what kind of block {plain} is: enter its family in FAMILIES of build_check.py, with its states, its shape in `boxes` and what holds it; {ASK}")
    return end


@lru_cache(maxsize=None)
def read(state: str) -> tuple[str, str, dict[str, str]]:
    """Id, family and complete state of a block written as in a command."""
    found = _WRITTEN.fullmatch(state)
    if not found:
        raise KeyError("not written as a block")
    plain, rest = found.groups()
    kin = family(plain)
    allowed = CUBES.get(plain, {}) if kin == "cube" else FAMILIES[kin][1] | LIT.get(plain, {})
    pairs = [p.split("=") for p in rest.split(",")] if rest else []
    if len({k for k, _ in pairs}) < len(pairs):
        raise KeyError("one property given twice")
    for k, v in pairs:
        if v not in allowed.get(k, ()):
            raise KeyError(f"no state {k}={v} is allowed for it")
    return plain, kin, dict(sorted(({k: v[0] for k, v in allowed.items()} | dict(pairs)).items()))


def role(state: str) -> str:
    kin = read(state)[1]
    return SOLID if kin == "cube" else FAMILIES[kin][0]


@lru_cache(maxsize=None)
def boxes(state: str) -> list[np.ndarray]:
    """What a solid or partial block or a chain fills, as spans of x, y and z in sixteenths of its cell."""
    _, kin, s = read(state)
    flat, up = (0, 16), s.get("half") == "top" or s.get("type") == "top"
    near, far = ((8, 16), (0, 8)) if up else ((0, 8), (8, 16))
    way = s.get("facing", s.get("side"))
    turns, arms = SIDES.index(way) if way in SIDES else 0, [(n, s[k]) for n, k in enumerate(SIDES) if s.get(k, "false") not in ("false", "none")]
    if kin == "cube" or "double" in (s.get("type"), s.get("side")):
        out = [(0, flat, flat, flat)]
    elif kin == "slab":
        out = [(0, flat, flat, near)]
    elif kin == "upright":
        out = [(turns, flat, (8, 16), flat)]
    elif kin == "stairs":
        half = (0, 8) if s["shape"].endswith("left") else (8, 16)
        out = [(0, flat, flat, near), (turns, half if s["shape"].startswith("outer") else flat, (8, 16), far)]
        out += [(turns, half, (0, 8), far)] if s["shape"].startswith("inner") else []
    elif kin == "wall":
        out = [(n, (5, 11), (8, 16), (0, 16 if v == "tall" else 14)) for n, v in arms] + [(0, (4, 12), (4, 12), flat)] * (s["up"] == "true")
    elif kin == "fence":
        out = [(0, (6, 10), (6, 10), flat)] + [(n, (7, 9), (8, 16), z) for n, _ in arms for z in ((6, 9), (12, 15))]
    elif kin in ("bars", "pane"):
        out = [(0, (7, 9), (7, 9), flat)] + [(n, (7, 9), (8, 16), flat) for n, _ in arms]
    elif kin == "trapdoor":
        out = [(turns, flat, (0, 3), flat)] if s["open"] == "true" else [(0, flat, flat, (13, 16) if up else (0, 3))]
    elif kin in SLOPES:  # the four steps that a body feels, as `SlopeBlock` has them: how far each reaches from the back, or up
        steep = kin == "steep"
        reach = [(16 if steep == (s["half"] == "lower") else 8) - (4 * n + 2) // 2 for n in range(4)]
        out = [(turns, flat, (16 - r, 16), (4 * n, 4 * n + 4)) if steep else (turns, flat, (12 - 4 * n, 16 - 4 * n), (0, r)) for n, r in enumerate(reach)]
    elif kin == "sail":
        out = [(turns, flat, (6, 10), flat)] if s["facing"] in SIDES else [(0, flat, flat, (6, 10))]
    elif kin in ("cut_crystal", "crystal_spire", "petal_hinge"):
        axis, to = WAYS[s["facing"]] if "facing" in s else ("xzy".index(s["axis"]), 1)
        out = []
        for wide, a, b in POSTS[s.get("part", kin)]:
            along, across = (a, b) if to > 0 else (16 - b, 16 - a), (8 - wide // 2, 8 + wide // 2)
            out.append((0, *(along if n == axis else across for n in range(3))))
    elif kin == "chain":
        out = [(0, *((flat if a == s["axis"] else (7, 9)) for a in "xzy"))]
    else:
        out = []
    for n, (turn, x, y, z) in enumerate(out):
        for _ in range(turn):
            x, y = (16 - y[1], 16 - y[0]), x
        out[n] = np.array((x, y, z))
    return out


@lru_cache(maxsize=None)
def patch(state: str, axis: int, side: int) -> np.ndarray:
    """Which of the 16 x 16 pixels on one side of its cell a block fills; nothing for what cannot carry."""
    out = np.zeros((16, 16), bool)
    for box in boxes(state):
        if box[axis][side] == 16 * side:
            (a, b), (c, d) = np.delete(box, axis, 0)
            out[a:b, c:d] = True
    return out


@lru_cache(maxsize=None)
def touch(a: str, b: str, axis: int) -> bool:
    """Whether two blocks share part of a face when b comes next to a along an axis."""
    return bool((patch(a, axis, 1) & patch(b, axis, 0)).any())


@dataclass
class Moving:
    """An assembly that moves as a whole, at rest in the ship's cells."""

    name: str
    parent: str              # the assembly that carries it, or "hull"
    joint: str               # "bearing" or "piston"
    blocks: dict[Cell, str]


@dataclass
class Machine:
    """Exception to the rule of blocks: one animated machine like a Create part, with the reason it is one."""

    name: str
    reason: str
    at: tuple[float, float, float]


@dataclass
class Placed:
    name: str
    blocks: list[tuple[Cell, str, str]] = field(default_factory=list)  # cell, id with state, part
    moving: list[Moving] = field(default_factory=list)
    machines: list[Machine] = field(default_factory=list)
    loose: list[tuple[str, BlockMesh]] = field(default_factory=list)   # drawn, but placed by nobody
    wrong: list[str] = field(default_factory=list)                     # where the drawing and the blocks part ways
    effects: dict[str, str] = field(default_factory=dict)              # weather and fire drawn round her, and why they are no part of her
    planned: int = 0                                                   # floors and walls inside that nobody has placed yet
    cap: int = CAP


@dataclass
class Report:
    name: str
    faults: dict[str, list[str]]
    notes: list[str]
    shopping: Counter
    total: int

    @property
    def ok(self) -> bool:
        return not any(self.faults.values())

    def text(self, rows: int = 12) -> str:
        out = [f"{self.name}: block check {'passed' if self.ok else 'FAILED'}, {self.total:,} blocks with those planned inside"]
        for title, found in self.faults.items():
            out += ["", f"{title}: {len(found):,} against" if found else f"{title}: ok"] + [f"  - {f}" for f in found[:rows]]
            out += [f"  - and {len(found) - rows:,} more"] if len(found) > rows else []
        return "\n".join(out + ["", "Not blocks, by her own word:"] + [f"  - {n}" for n in self.notes] + ["", "Shopping list:"] + [f"  {n:>8,}  {b}" for b, n in self.shopping.most_common()])


def beside(cell: Cell, axis: int, way: int) -> Cell:
    return tuple(c + way * (a == axis) for a, c in enumerate(cell))


def joined(a: dict[Cell, str], b: dict[Cell, str], cell: Cell, axis: int, way: int) -> bool:
    """Whether the block of `a` in a cell shares a face with the block of `b` on that side."""
    other = b.get(beside(cell, axis, way))
    return other is not None and (touch(a[cell], other, axis) if way > 0 else touch(other, a[cell], axis))


def pieces(cells: dict[Cell, str]) -> list[set[Cell]]:
    """What holds together by itself, the largest first. A chain ties what is at its two ends, whichever is the heavier."""
    left, out = {c for c, s in cells.items() if role(s) in (SOLID, PARTIAL) or read(s)[1] == "chain"}, []
    while left:
        group, todo = set(), [left.pop()]
        while todo:
            group.add(cell := todo.pop())
            for axis, way in product(range(3), (-1, 1)):
                if (n := beside(cell, axis, way)) in left and joined(cells, cells, cell, axis, way):
                    left.remove(n)
                    todo.append(n)
        if group := {c for c in group if role(cells[c]) != HELD}:  # a chain alone is a matter for `unheld`
            out.append(group)
    return sorted(out, key=lambda g: (-len(g), min(g)))


@lru_cache(maxsize=None)
def sturdy(state: str, side: str) -> bool:
    """Whether one side of a block is a full face, to which a wall, fence, bar or pane reaches out."""
    _, kin, s = read(state)
    if kin == "door":  # its leaf stands at the side behind it, and opens about its hinge
        turn = 2 if s["open"] == "false" else 1 if s["hinge"] == "left" else 3
        return side == SIDES[(SIDES.index(s["facing"]) + turn) % 4]
    axis, end = {"north": (1, 1), "south": (1, 0), "east": (0, 1), "west": (0, 0)}[side]
    return bool(patch(state, axis, end).all())


@lru_cache(maxsize=None)
def rests(state: str, side: str) -> bool:
    """Whether a block lies on the arm that a wall below it stretches to one side, or on its `post`: where bodies stop, not where it is drawn."""
    _, kin, s = read(state)
    if kin in ("fence", "bars", "pane"):
        return side == "post" or s[side] == "true"
    if kin == "wall":  # an arm reaches past the middle, so it lies on a post as well
        return s["up"] == "true" or any(s[k] != "none" for k in SIDES) if side == "post" else s[side] != "none"
    if kin == "lantern":
        return side == "post" and s["hanging"] == "false"
    foot = patch(state, 2, 0)  # x east, y north
    return bool({"post": foot[7:9, 7:9], "north": foot[7:9, 7:], "south": foot[7:9, :9], "east": foot[7:, 7:9], "west": foot[:9, 7:9]}[side].all())


def links(cells: dict[Cell, str], cell: Cell) -> dict[str, str]:
    """What the game makes of a block between its neighbours, from their full states. `Blocks.links` does the same for what is being drawn."""
    _, kin, s = read(cells[cell])
    step = lambda side: (cell[0] + (side == "east") - (side == "west"), cell[1] + (side == "north") - (side == "south"), cell[2])
    at, left, back = {side: cells.get(step(side)) for side in SIDES}, dict(zip(SIDES, SIDES[1:] + SIDES[:1])), dict(zip(SIDES, SIDES[2:] + SIDES[:2]))
    if kin == "stairs":
        def flight(side: str) -> str | None:
            """Which way the stairs on that side rise, if they lie the same way up."""
            other = read(at[side]) if at[side] else None
            return other[2]["facing"] if other and other[1] == "stairs" and other[2]["half"] == s["half"] else None
        up = s["facing"]
        for side, bend in ((up, "outer"), (back[up], "inner")):
            f = flight(side)
            if f and f not in (up, back[up]) and flight(back[f] if bend == "outer" else f) != up:
                return {"shape": f"{bend}_{'left' if f == left[up] else 'right'}"}
        return {"shape": "straight"}
    friends = {"fence": ("fence",), "wall": ("wall", "bars", "pane")}.get(kin, ("bars", "pane", "wall"))
    arms = {side: at[side] is not None and (read(at[side])[1] in friends or sturdy(at[side], back[side])) for side in SIDES}
    if kin != "wall":
        return {side: str(arm).lower() for side, arm in arms.items()}
    above = cells.get(beside(cell, 2, 1))
    out = {side: "none" if not arm else "tall" if above and rests(above, side) else "low" for side, arm in arms.items()}
    n, w, so, e = (out[side] for side in SIDES)
    if above and read(above)[1] == "wall" and read(above)[2]["up"] == "true" or not any(arms.values()) or arms["north"] != arms["south"] or arms["east"] != arms["west"]:
        post = True
    else:
        post = not (n == so == "tall" or e == w == "tall") and above is not None and rests(above, "post")
    return out | {"up": str(post).lower()}


def misjoined(cells: dict[Cell, str]) -> list[tuple[Cell, str]]:
    """Walls, fences, bars, panes and stairs that do not join their neighbours as the game would, with what it would make of them."""
    out = []
    for cell, state in cells.items():
        _, kin, s = read(state)
        if kin in JOINED and (game := {k: v for k, v in links(cells, cell).items() if s[k] != v}):
            out.append((cell, ", ".join(f"{k}={v}" for k, v in game.items())))
    return out


@lru_cache(maxsize=None)
def surface(state: str, face: str) -> bool:
    """Whether a line on `face` of the space beside a block has something to lie on: matter in the middle of that side, however deep.

    The game counts the exact middle to the half above, east or south of it. South is towards the low end of y here."""
    _, kin, s = read(state)
    if role(state) in (HELD, FLUID):
        return False
    if kin == "steep" and face == s["facing"] or kin == "shallow" and face == "down":
        return True
    if kin in ("fence", "wall") and face == "down":  # to a body they stand half a block higher than they look, so the space above has no floor
        return False
    across = [a for a in range(3) if a != WAYS[face][0]]
    return any(all(box[a][0] < 8 <= box[a][1] if a == 1 else box[a][0] <= 8 < box[a][1] for a in across) for box in boxes(state))


def unheld(cells: dict[Cell, str]) -> list[Cell]:
    """Doors, lanterns, chains and lines with nothing of their own assembly to hold them."""
    waiting, held = {c for c, s in cells.items() if role(s) == HELD}, set()

    def carries(cell: Cell, axis: int, way: int, whole: bool = False) -> bool:
        n = beside(cell, axis, way)
        if n in held:  # only a chain carries another thing, along itself
            s = read(cells[n])
            return not whole and s[1] == "chain" and "xzy"[axis] == s[2]["axis"]
        face = patch(cells[n], axis, int(way < 0)) if n in cells and role(cells[n]) != HELD else np.zeros((16, 16), bool)
        return bool(face.all() if whole else face[7:9, 7:9].all())

    def holds(cell: Cell) -> bool:
        _, kin, s = read(cells[cell])
        if kin in ("line", "half_line"):  # each of its strands for itself: one that falls off leaves another block behind
            faces = [s["face"]] if kin == "half_line" else [way for way in WAYS if s[way] == "true"]
            return bool(faces) and all((n := beside(cell, *WAYS[face])) in cells and surface(cells[n], face) for face in faces)
        if kin == "chain":
            return any(carries(cell, "xzy".index(s["axis"]), way) for way in (-1, 1))
        if kin == "lantern":
            return carries(cell, 2, 1) if s["hanging"] == "true" else carries(cell, 2, -1) and beside(cell, 2, -1) not in held
        lower = s["half"] == "lower"
        other = cells.get(beside(cell, 2, 1 if lower else -1), "")
        pair = other and read(other)[0] == read(cells[cell])[0] and read(other)[2] == s | {"half": "upper" if lower else "lower"}
        return bool(pair) and (carries(cell, 2, -1, whole=True) if lower else beside(cell, 2, -1) in held)

    while found := {c for c in waiting if holds(c)}:
        held |= found
        waiting -= found
    return sorted(waiting)


def spot(p: tuple) -> str:
    x, y, z = p
    return f"at x {x:g}, y {y:g}, z {z:g}"


def check(ship: Placed) -> Report:
    unknown, twice, apart, hang, spill, joints = [], [], [], [], [], []
    owner: dict[Cell, str] = {}
    bodies: dict[str, dict[Cell, str]] = {"hull": {}}
    placed = [("hull", part, c, s) for c, s, part in ship.blocks] + [(m.name, m.name, c, s) for m in ship.moving for c, s in m.blocks.items()]
    bad: dict[str, list[Cell]] = {}
    for body, part, cell, state in placed:
        try:
            read(state)
        except KeyError as e:
            bad.setdefault(f"{state}: {e.args[0]}", []).append(cell)
            continue
        if len(cell) != 3 or any(type(c) is not int for c in cell):
            unknown.append(f"{part}: {state} lies off the grid, {spot(cell)}")
        elif cell in owner:
            twice.append(f"{owner[cell]} and {part}, {spot(cell)}")
        else:
            owner[cell] = part
            bodies.setdefault(body, {})[cell] = state
    unknown += [f"{fault}, {len(at)} times, first {spot(at[0])}" for fault, at in sorted(bad.items())]
    everything = {c: s for cells in bodies.values() for c, s in cells.items()}
    for name, cells in bodies.items():
        groups = pieces(cells)
        apart += [f"{len(g):,} blocks of {owner[min(g)]} touch nothing else of {name}, {spot(min(g))}" for g in groups[1:]] + ([] if groups else [f"{name} has no block that holds"])
        hang += [f"{everything[c]} of {owner[c]} has nothing to hold it, {spot(c)}" for c in unheld(cells)]
    for cell, state in everything.items():
        if role(state) == FLUID:
            for axis, way in ((0, -1), (0, 1), (1, -1), (1, 1), (2, -1)):
                n = everything.get(beside(cell, axis, way))
                if n is None or n != state and read(n) != read(state) and not patch(n, axis, int(way < 0)).all():
                    spill.append(f"{state} of {owner[cell]} runs out, {spot(cell)}")
                    break
    parents = {m.name: m.parent for m in ship.moving}
    if len(parents) < len(ship.moving) or "hull" in parents:
        joints.append("two assemblies have one name")
    for m in ship.moving:
        up, seen = m.parent, {m.name}
        while up in parents and up not in seen:
            seen.add(up)
            up = parents[up]
        mine, theirs = bodies.get(m.name, {}), bodies.get(m.parent, {})
        if m.joint not in ("bearing", "piston"):
            joints.append(f"{m.name} has no bearing or piston")
        elif up != "hull":
            joints.append(f"{m.name} does not lead back to the hull")
        elif not any(joined(mine, theirs, c, axis, way) for c in mine for axis, way in product(range(3), (-1, 1))):
            joints.append(f"{m.name} does not touch {m.parent}, which carries it")
    for m in ship.machines:
        near = product(*(range(int(np.ceil(v)) - 2, int(np.floor(v)) + 2) for v in m.at))  # alike on both sides when it lies between two blocks
        if not m.reason or not any(c in everything and role(everything[c]) in (SOLID, PARTIAL) for c in near):
            joints.append(f"{m.name}, a machine, has no {'mount within a block of its axle' if m.reason else 'reason'}, {spot(m.at)}")
    shopping: Counter = Counter()
    for state, n in Counter(everything.values()).items():
        plain, kin, s = read(state)
        shopping[plain] += 0 if kin == "door" and s["half"] == "upper" else 2 * n if "double" in (s.get("type"), s.get("side")) else n
    total = len(placed) + ship.planned
    drawn = [f"{part}: drawn as free geometry" for part, mesh in ship.loose if mesh.materials()] + ship.wrong
    faults = {"Everything drawn is a placed block": drawn, "Every block is known, in a known state, on the grid": unknown, "No block in two places": twice, "Neighbours are joined as the game joins them": [f"{everything[c]} of {owner[c]} would become {game}, {spot(c)}" for c, game in misjoined(everything)],
              "The hull and each assembly are one piece": apart, "Doors, lanterns, chains and lines are held": hang, "Fluids are enclosed": spill,
              "Every assembly hangs on a joint": joints, "Within the block limit": [f"{total:,} of {ship.cap:,}"] if total > ship.cap else []}
    return Report(ship.name, faults, [f"{m.name}: {m.reason}" for m in ship.machines] + [f"{k}: {v}" for k, v in ship.effects.items()], +shopping, total)


def structure(ship: Placed) -> bytes:
    """The ship at rest as a Minecraft structure file, every state written in full. The game's south is -y here."""
    at = {(x, z, -y - 1): read(s) for (x, y, z), s in [(c, s) for c, s, _ in ship.blocks] + [b for m in ship.moving for b in m.blocks.items()]}
    low = [min(c[a] for c in at) for a in range(3)]
    text = lambda s: struct.pack(">H", len(s.encode())) + s.encode()
    named = lambda kind, name, body: bytes([kind]) + text(name) + body
    many = lambda kind, items: bytes([kind]) + struct.pack(">i", len(items)) + b"".join(items)
    ints = lambda v: many(3, [struct.pack(">i", i) for i in v])
    entry = lambda plain, state: named(8, "Name", text(plain)) + named(10, "Properties", b"".join(named(8, k, text(v)) for k, v in state) + b"\0") + b"\0"
    key = lambda s: (s[0], tuple(s[2].items()))
    palette = {k: i for i, k in enumerate(sorted({key(s) for s in at.values()}))}
    blocks = [named(9, "pos", ints([c[a] - low[a] for a in range(3)])) + named(3, "state", struct.pack(">i", palette[key(s)])) + b"\0" for c, s in sorted(at.items(), key=lambda b: b[0])]
    root = named(3, "DataVersion", struct.pack(">i", 3955)) + named(9, "size", ints([max(c[a] for c in at) - low[a] + 1 for a in range(3)]))
    root += named(9, "palette", many(10, [entry(*k) for k in palette])) + named(9, "blocks", many(10, blocks)) + named(9, "entities", many(10, []))
    return gzip.compress(named(10, "", root + b"\0"), mtime=0)
