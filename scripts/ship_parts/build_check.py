"""Do the blocks of this ship exist, hold together and stay where they are? Closed by default: what is not known is a NO.

A ship is a hull of placed blocks plus assemblies that move. Her blocks come from the material table (`KINDS`) and two
fluids, each in a family that fixes its states, its shape and its role. Connection counts only where two shapes share
part of a face. The game itself has the last word, by `just prove-build`.
Axes: x from bow to stern (east), y to starboard (north in the game), z up, one unit a block.
"""
from __future__ import annotations

from collections import Counter
from collections.abc import Collection
from dataclasses import dataclass, field
from functools import lru_cache
import gzip
from itertools import product
from math import ceil, floor
import re
import struct
from typing import NamedTuple

import numpy as np

from block_meshes import PIECES, round_body
import chains
from ship_parts.block_grid import KINDS, LINES, SLOPES
from ship_parts.block_mesh import BlockMesh
from ship_parts.clearance import Matter, meets
from ship_parts.contact import CLEARANCE, Lumps, lumps, places, through, touch as meet
from ship_parts.furniture import FURNITURE, SHUNNED, SIDES as FROM_SOUTH, fills, holder, top, whole as fills_its_cell
from ship_parts.game_blocks import listed
from ship_parts.lines import strands as line_strands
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
    **dict.fromkeys(("steep", "shallow"), (PARTIAL, _FLAT | {"half": ("lower", "upper")} | _DRY)),
    "diagonal": (PARTIAL, _FLAT | _DRY),
    "upright_diagonal": (PARTIAL, _FLAT | _DRY),
    "wedge": (PARTIAL, _FLAT | {"half": ("full", "lower", "upper")} | _DRY),
    "slope": (PARTIAL, _FLAT | {"half": ("bottom", "top")} | _DRY),
    "sail": (PARTIAL, {"facing": (*SIDES, "up", "down")}),
    "door": (HELD, _FLAT | {"half": ("lower", "upper"), "hinge": ("left", "right"), "open": _OFF, "powered": ("false",)}),
    "lantern": (HELD, {"hanging": _OFF} | _DRY),
    "chain": (HELD, {"axis": ("y", "x", "z")} | _DRY),
    "ladder": (HELD, _FLAT | _DRY),
    "machine_foot": (PARTIAL, _FLAT),
    "fluid": (FLUID, {"level": ("0",)}),
    "lid": (PARTIAL, {"axis": ("z", "x"), "riser": ("none", *SIDES)} | _ARMS),
    "riser": (PARTIAL, {"facing": ("north", "east", "south", "west")}),
    "pipe": (PARTIAL, {"up": _OFF, "down": _OFF, "ring": _OFF, "filled": _OFF}),
    "deep_lava": (FLUID, {"level": ("0", "1", "6", "8"), "run": tuple(map(str, range(33)))}),   # a source, a gutter, its last block, a fall; the game counts `run` anew
    "still_water": (FLUID, {"axis": ("z", "x"), "look": ("plain", "faint", "glimmer", "bright", "gold")}),   # it would not run out, but a pond without a wall looks like jelly
    # Thin lines on a surface fall off it when it goes; small models stand by themselves and carry what stands on them.
    "line": (HELD, {"down": ("true", "false")} | dict.fromkeys(("up", *SIDES), _OFF) | _DRY),
    "half_line": (HELD, {"face": ("down", "up", *SIDES), "side": (*SIDES, "up", "down"), "corner": _OFF} | _DRY),
    "cut_crystal": (PARTIAL, {"facing": ("up", "down", *SIDES)} | _DRY),
    **dict.fromkeys(("gun_coil", "gun_coil_half"), (PARTIAL, {"facing": ("up", "down", *SIDES), "along": ("z", "x", "y"), "glow": tuple("01234")})),   # its winding ends half a pixel before the edge
    "crystal_spire": (PARTIAL, {"facing": ("up", "down", *SIDES), "part": ("shaft", "base", "tip")} | _DRY),
    "crystal_blade": (PARTIAL, {"facing": SIDES, "turned": _OFF, "part": ("bud", "foot", "shaft", "shoulder", "tip")} | _DRY),
    **{name: (PARTIAL, {"facing": SIDES, "mirrored": _OFF, "piece": tuple(map(str, range(len(pieces))))} | _DRY) for name, pieces in PIECES.items()},
    "petal_hinge": (PARTIAL, {"axis": ("y", "x", "z"), "part": ("axle", "drum")} | _DRY),
}
CUBES = {   # one a line and sorted, so that two patches with new blocks do not clash
    "create:sticker": {"facing": ("north", "south", "west", "east", "up", "down"), "extended": _OFF, "powered": _OFF},
    "minecraft:barrel": {"facing": (*SIDES, "up", "down"), "open": _OFF},
    "minecraft:hay_block": {"axis": ("x", "y", "z")},
    "minecraft:stripped_dark_oak_log": {"axis": ("y", "x", "z")},
    "neutron:brass_hoop": {"axis": ("y", "x", "z")},
    "neutron:brass_strake": {"plank": ("run", "butt", "up_run", "up_butt")},
    "neutron:cog_crest": {"facing": (*SIDES, "up", "down"), "part": tuple(map(str, range(16)))},
    "neutron:crystal_panel": {"lit": ("true", "false"), "tone": ("calm", "amber", "gold")},
    "neutron:dark_brass_strake": {"plank": ("run", "butt", "up_run", "up_butt")},
    "neutron:ember_line": {"glow": ("dull", "dark", "lit")},
    "neutron:ember_plate": {"heat": ("0", "1", "2", "3")},
    "neutron:ember_seam": {"facing": ("down", "up", *SIDES)},
    "neutron:forge_lava": {"crust": ("lake", "rim", "set", "furnace", "blaze")},
    "neutron:forge_lava_stream": {"facing": SIDES},
    "neutron:forged_steel": {"temper": ("plain", "black", "soot", "smoke", "warm", "straw", "violet", "dusk", "blue")},
    "neutron:gallery_window": {"lights": ("white", "blue", "amber")},
    "neutron:gold_trim": {"axis": ("y", "x", "z")},
    "neutron:forge_frame": {"axis": ("z", "x"), "opening": ("up", "down", "left", "right", "up_left", "up_right", "down_left", "down_right"), "plate": ("first", "second")},
    "neutron:heat_glass": {"axis": ("z", "x"), "gleam": ("0", "1", "2", "3")} | dict.fromkeys(("left", "right", "up", "down", "turned"), _OFF),
    "neutron:heat_glass_floor": {"axis": ("z", "x")} | _ARMS,
    "neutron:holdstone_pillar": {"axis": ("y", "x", "z")},
    "neutron:honeyglass": {"axis": ("y", "x", "z")},
    "neutron:kindled_heat_glass": {"axis": ("z", "x"), "gleam": ("0", "1", "2", "3")} | dict.fromkeys(("left", "right", "up", "down", "turned"), _OFF),
    "neutron:lantern_glass": {"facing": SIDES},
    "neutron:quenchglass": {"axis": ("y", "x", "z"), "boiling": ("false", "true")},
    "neutron:red_canvas_seam": {"axis": ("y", "x", "z")},
    "neutron:steel_hoop": {"axis": ("y", "x", "z")},
    "neutron:steel_strake": {"plank": ("run", "butt", "up_run", "up_butt")},
    "neutron:veilglass": dict.fromkeys(SIDES, _OFF),
}
LIT = {f"neutron:crystal_panel{shape}": {"lit": ("true", "false")} for shape in ("_slab", "_upright_slab")} | {"neutron:gallery_window_steep_slope": {"lights": ("blue", "white", "amber")}} | dict.fromkeys(("neutron:crystal_conduit", "neutron:crystal_conduit_half"), {"glow": ("2", "0", "1", "3")}) | dict.fromkeys(("neutron:blue_light_band", "neutron:blue_light_band_half", "neutron:bare_blue_light_band", "neutron:wide_blue_light_band"), {"color": ("blue", "gold"), "glow": tuple("501234")})  # these shine as well
# Posts of a small model along the way it points, or along its axis: width, and from where to where. Half pixels are left out.
POSTS = {"cut_crystal": ((12, 0, 5), (10, 5, 9), (7, 9, 15)), "base": ((10, 0, 2), (8, 2, 16)), "shaft": ((6, 0, 16),), "tip": ((6, 0, 8), (4, 8, 16)), "axle": ((6, 0, 16),), "drum": ((14, 0, 16),),
         **{f"blade {part}": ((wide, 0, 16),) for part, wide in (("bud", 10), ("foot", 12), ("shaft", 12), ("shoulder", 10), ("tip", 6))}}
WAYS = {"up": (2, 1), "down": (2, -1), "east": (0, 1), "west": (0, -1), "north": (1, 1), "south": (1, -1)}  # axis, and which way along it
JOINED = ("wall", "fence", "bars", "pane", "stairs", "crystal_blade")  # families whose neighbours decide part of their state
FLUIDS = ("minecraft:lava", "minecraft:water")
_FULL = {n.partition("[")[0] for k in TABLE.values() for n in (k.cube,) if n}
_WRITTEN = re.compile(r"([a-z0-9_]+:[a-z0-9_]+)(?:\[([a-z0-9_]+=[a-z0-9_]+(?:,[a-z0-9_]+=[a-z0-9_]+)*)\])?")


ASK = "then `just joins-table` asks the game how its walls and fences treat it"


def family(plain: str) -> str:
    """Family of a block id; refused when the material table does not have it, or nobody has said what it is."""
    if plain in FLUIDS:
        return "fluid"
    if plain not in listed():
        raise KeyError(f"{plain} is not in the material table: enter it in KINDS or LINES of block_grid.py and run `python3 scripts/ship_parts/game_blocks.py`; {ASK}")
    if plain.startswith(("neutron:heat_glass_lid", "neutron:heat_glass_riser", "neutron:heat_glass_pipe")):
        return plain.rpartition("_")[2]
    if plain in ("neutron:deep_lava", "neutron:still_water"):
        return plain.removeprefix("neutron:")
    if plain in FURNITURE:
        return "cube" if fills_its_cell(plain) else "thing"
    if plain in _FULL:
        if listed()[plain] and plain not in CUBES:
            raise KeyError(f"nobody has listed the states of {plain}: enter them in CUBES of build_check.py; {ASK}")
        return "cube"
    if plain in LINES:
        return "half_line" if plain.endswith("_half") else "line"
    if plain.partition(":")[2] in FAMILIES and plain.startswith("neutron:"):
        return plain.partition(":")[2]
    end = "upright" if plain.endswith("_upright_slab") else plain.rpartition("_")[2].rpartition(":")[2]
    end = next((k for k in ("steep", "shallow") if plain.endswith(f"_{k}_slope")), "upright_diagonal" if plain.endswith("_upright_diagonal") else end)
    end = "wall" if end == "railing" else end   # to the game a railing of ours is a wall
    if end not in FAMILIES:
        raise KeyError(f"nobody has said what kind of block {plain} is: enter its family in FAMILIES of build_check.py, with its states, its shape in `boxes` and what holds it; {ASK}")
    return end


def states_of(plain: str) -> dict[str, tuple[str, ...]]:
    if plain in FURNITURE:
        return FURNITURE[plain].states
    kin = family(plain)
    return CUBES.get(plain, {}) if kin == "cube" else FAMILIES[kin][1] | LIT.get(plain, {})


@lru_cache(maxsize=None)
def read(state: str) -> tuple[str, str, dict[str, str]]:
    """Id, family and complete state of a block written as in a command."""
    found = _WRITTEN.fullmatch(state)
    if not found:
        raise KeyError("not written as a block")
    plain, rest = found.groups()
    kin = family(plain)
    allowed = states_of(plain)
    pairs = [p.split("=") for p in rest.split(",")] if rest else []
    if len({k for k, _ in pairs}) < len(pairs):
        raise KeyError("one property given twice")
    for k, v in pairs:
        if v not in allowed.get(k, ()):
            raise KeyError(f"no state {k}={v} is allowed for it")
    if plain == "neutron:forge_lava_stream" and "facing" not in dict(pairs):
        raise KeyError("it does not say which way it flows")  # any default would be a guess that nobody notices
    return plain, kin, dict(sorted(({k: v[0] for k, v in allowed.items()} | dict(pairs)).items()))


MELT = {"neutron:forge_lava", "neutron:forge_lava_stream"}   # stays where it is put, but a lake is drained and filled again


def melt(state: str) -> bool:
    """Whether a block is lava that holds nothing: neither ties blocks together nor carries any."""
    return read(state)[0] in MELT


def role(state: str) -> str:
    plain, kin, _ = read(state)
    if kin == "thing":
        return HELD if FURNITURE[plain].held else PARTIAL
    return SOLID if kin == "cube" else FAMILIES[kin][0]


@lru_cache(maxsize=None)
def boxes(state: str) -> list[np.ndarray]:
    """What a solid or partial block or a chain fills, as spans of x, y and z in sixteenths of its cell; a winding ends on half a one."""
    plain, kin, s = read(state)
    flat, up = (0, 16), s.get("half") == "top" or s.get("type") == "top"
    near, far = ((8, 16), (0, 8)) if up else ((0, 8), (8, 16))
    way = s.get("facing", s.get("side"))
    turns, arms = SIDES.index(way) if way in SIDES else 0, [(n, s[k]) for n, k in enumerate(SIDES) if s.get(k, "false") not in ("false", "none")]
    if kin == "cube" or "double" in (s.get("type"), s.get("side")):
        out = [(0, flat, flat, flat)]
    elif kin == "lid":
        out = [(0, flat, flat, (0, 2))] + ([(SIDES.index(s["riser"]), flat, (14, 16), flat)] if s["riser"] != "none" else [])
    elif kin == "riser":
        out = [(turns, flat, (14, 16), flat)]
    elif kin == "pipe":
        out = [(n, flat, (15, 16), flat) for n in range(4)]
    elif kin == "machine_foot":
        out = [(0, flat, flat, (0, 4))]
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
    elif kin == "slope":  # as `EvenSlopeBlock` has them
        out = [(turns, flat, (2 + 4 * n, 16), (12 - 4 * n, 16 - 4 * n) if up else (4 * n, 4 * n + 4)) for n in range(4)]
    elif kin == "wedge":   # the four steps that a body feels, as `WedgeBlock` has them: how far from the wall it faces, and how far they reach from the other one
        z, steps = {"full": (0, 16), "lower": (0, 8), "upper": (8, 16)}[s["half"]], [((n, n + 4), 14 - n) for n in range(0, 16, 4)]
        out = [(0, *{"south": ((0, r), (a, b)), "east": ((16 - b, 16 - a), (0, r)), "north": ((16 - r, 16), (16 - b, 16 - a)), "west": ((a, b), (16 - r, 16))}[way], z) for (a, b), r in steps]
    elif kin == "upright_diagonal":   # as `UprightPaneBlock` has them
        out = [(0, (n, n + 4), (12 - n, 16 - n) if way in ("north", "south") else (n, n + 4), flat) for n in range(0, 16, 4)]
    elif kin == "diagonal":
        out = [(turns, flat, (n, n + 4), (n, n + 4)) for n in range(0, 16, 4)]
    elif kin in SLOPES:  # the four steps that a body feels, as `SlopeBlock` has them: how far each reaches from the back, or up
        steep = kin == "steep"
        reach = [(16 if steep == (s["half"] == "lower") else 8) - (4 * n + 2) // 2 for n in range(4)]
        out = [(turns, flat, (16 - r, 16), (4 * n, 4 * n + 4)) if steep else (turns, flat, (12 - 4 * n, 16 - 4 * n), (0, r)) for n, r in enumerate(reach)]
    elif kin == "sail":
        out = [(turns, flat, (6, 10), flat)] if s["facing"] in SIDES else [(0, flat, flat, (6, 10))]
    elif kin in ("gun_coil", "gun_coil_half"):
        (axis, to), back = WAYS[s["facing"]], 8 if kin == "gun_coil_half" else 0
        out = [(0, *(((back, 15.5) if to > 0 else (0.5, 16 - back)) if n == axis else flat for n in range(3)))]
    elif kin in ("cut_crystal", "crystal_spire", "petal_hinge"):
        axis, to = WAYS[s["facing"]] if "facing" in s else ("xzy".index(s["axis"]), 1)
        out = []
        for wide, a, b in POSTS[s.get("part", kin)]:
            along, across = (a, b) if to > 0 else (16 - b, 16 - a), (8 - wide // 2, 8 + wide // 2)
            out.append((0, *(along if n == axis else across for n in range(3))))
    elif kin == "crystal_blade":   # square whichever way it leans
        (wide, a, b), = POSTS[f"blade {s['part']}"]
        out = [(0, *[(8 - wide // 2, 8 + wide // 2)] * 2, (a, b))]
    elif kin in PIECES:
        out = [(turns, x, (16 - z[1], 16 - z[0]), (0, high)) for x, z, high in round_body(kin, int(s["piece"]), s["mirrored"] == "true")]
    elif kin == "thing":
        out = [(FROM_SOUTH.index(way) if way in FROM_SOUTH else 0, *box) for box in fills(plain, s)]
    elif kin == "ladder":   # thin, against the block behind it; seen from there it is a full face, to which a fence reaches out
        out = [((turns + 2) % 4, flat, (13, 16), flat)]
    elif kin == "chain":
        wide = chains.WIDTH.get(plain.removeprefix("neutron:"), 3)   # as wide as it is, to the half pixel
        thin = (8 - wide / 2, 8 + wide / 2)
        out = [(0, *((flat if a == s["axis"] else thin) for a in "xzy"))]
    else:
        out = []
    for n, (turn, x, y, z) in enumerate(out):
        for _ in range(turn):
            x, y = (16 - y[1], 16 - y[0]), x
        out[n] = np.array((x, y, z))
    return out


@lru_cache(maxsize=None)
def patch(state: str, axis: int, side: int, carrying: bool = False) -> np.ndarray:
    """Which of the 16 x 16 pixels on one side of its cell a block fills, or only those that the game lets hold something; nothing for what cannot carry. A chain holds on with its half pixels too, but half a pixel shuts no gap."""
    out, (less, more) = np.zeros((16, 16), bool), (floor, ceil) if read(state)[1] == "chain" else (ceil, floor)
    for box in carriers(state) if carrying else boxes(state):
        if box[axis][side] == 16 * side:
            (a, b), (c, d) = np.delete(box, axis, 0)
            out[less(a):more(b), less(c):more(d)] = True
    return out


@lru_cache(maxsize=None)
def carriers(state: str) -> list[np.ndarray]:
    """What of a block can hold a line, a ladder or a lamp. A thing without a body holds nothing, and the legs of a table are only drawn."""
    plain, kin, s = read(state)
    if kin != "thing":
        return boxes(state)
    if not FURNITURE[plain].body:
        return []
    return boxes(state)[:len(FURNITURE[plain].boxes)] if plain == "neutron:fae_table" else boxes(state)


@lru_cache(maxsize=None)
def touch(a: str, b: str, axis: int) -> bool:
    """Whether two blocks share part of a face when b comes next to a along an axis."""
    return bool((patch(a, axis, 1) & patch(b, axis, 0)).any())


@dataclass
class Moving:
    """An assembly that moves as a whole, at rest in the ship's cells."""

    name: str
    parent: str              # what carries it: "hull", an assembly, or a joint, which stands for all that it moves
    joint: str               # "bearing", "piston", or "link" for a rod between two assemblies
    blocks: dict[Cell, str]
    far: str = ""            # what a link holds with its other end
    by: str = ""             # the joint that moves it, if that has a name of its own


@dataclass
class Machine:
    """Exception to the rule of blocks: a part of an animated machine, like Create's, with the reason it is one."""

    name: str
    reason: str
    matter: Matter                                  # its solids at rest, in the ship
    on: str = "hull"                                # the assembly it is fixed to, or "hull"
    states: list[str] = field(default_factory=list) # the whole blocks it is made of, if any: they stand turned, but count


@dataclass
class Pin:
    """A pin with play: a machine part that goes through an eye in another one, or in the blocks of an assembly."""

    pin: str
    eye: str
    at: tuple[float, float, float]     # a point of the line it turns about, and the way that line runs
    axis: tuple[float, float, float]
    turns: bool = False                # whether its joint turns it about that line, in this eye


def carry(carried: dict[str, Cell], foot: Cell, parts: Collection[str]) -> None:
    """Enters the drawn parts that the machine on a foot shows. No part hangs on two feet: the game would show it twice."""
    if twice := [p for p in parts if p in carried]:
        raise ValueError(f"{twice[0]} is carried by the foot at {carried[twice[0]]} already and cannot be by that at {foot} too")
    carried |= dict.fromkeys(parts, foot)


class Still(NamedTuple):
    """A shape of a mesh file in its place, in the game's axes: from the corner of the block that names it, and turned by a quaternion."""

    file: str
    shape: str
    at: tuple[float, float, float]
    turn: tuple[float, float, float, float]


@dataclass
class Placed:
    name: str
    blocks: list[tuple[Cell, str, str]] = field(default_factory=list)  # cell, id with state, part
    moving: list[Moving] = field(default_factory=list)
    machines: list[Machine] = field(default_factory=list)
    pins: list[Pin] = field(default_factory=list)
    drawn: list[str] = field(default_factory=list)                     # every piece the ship draws; each has to turn up below
    judged: list[str] = field(default_factory=list)                    # the pieces that became blocks of an assembly
    loose: list[tuple[str, BlockMesh]] = field(default_factory=list)   # drawn, but placed by nobody
    wrong: list[str] = field(default_factory=list)                     # where the drawing and the blocks part ways
    effects: dict[str, BlockMesh] = field(default_factory=dict)        # fire, smoke and light, by the node that draws it
    glow: dict[Cell, int] = field(default_factory=dict)                # light without a lamp, in cells that are free
    planned: int = 0                                                   # floors and walls inside that nobody has placed yet
    cap: int = CAP
    feet: dict[Cell, tuple[str, tuple[float, float, float]]] = field(default_factory=dict)   # which machine a foot carries, and how far it stands off
    stills: dict[Cell, list[Still]] = field(default_factory=dict)      # still models by the unseen block that names them, as `still_models.place` gives them
    still: set[str] = field(default_factory=set)                       # the drawn parts that they are
    carried: dict[str, Cell] = field(default_factory=dict)             # the drawn parts that those machines show, each with its foot; see `carry`


@dataclass
class Report:
    name: str
    faults: dict[str, list[str]]
    notes: list[str]
    shopping: Counter
    total: int
    standing: int  # with those planned inside
    moving: int    # in assemblies and machines
    parts: int     # machine parts, each held or named under a fault
    planned: int   # of the standing ones, floors and walls inside that nobody has placed yet

    @property
    def ok(self) -> bool:
        return not any(self.faults.values())

    def text(self, rows: int = 12) -> str:
        out = [f"{self.name}: block check {'passed' if self.ok else 'FAILED'}, {self.total:,} blocks", f"  {self.standing:>8,}  standing blocks, {self.planned:,} of them only planned inside", f"  {self.moving:>8,}  blocks in moving parts"]
        for title, found in self.faults.items():
            out += ["", f"{title}: {len(found):,} against" if found else f"{title}: ok"] + [f"  - {f}" for f in found[:rows]]
            out += [f"  - and {len(found) - rows:,} more"] if len(found) > rows else []
        return "\n".join(out + ["", "Not blocks, by her own word:"] + [f"  - {n}" for n in self.notes] + ["", "Shopping list:"] + [f"  {n:>8,}  {b}" for b, n in self.shopping.most_common()])


def beside(cell: Cell, axis: int, way: int) -> Cell:
    return tuple(c + way * (a == axis) for a, c in enumerate(cell))


def joined(a: dict[Cell, str], b: dict[Cell, str], cell: Cell, axis: int, way: int) -> bool:
    """Whether the block of `a` in a cell shares a face with the block of `b` on that side."""
    other = b.get(beside(cell, axis, way))
    return other is not None and not melt(a[cell]) and not melt(other) and (touch(a[cell], other, axis) if way > 0 else touch(other, a[cell], axis))


def pieces(cells: dict[Cell, str]) -> list[set[Cell]]:
    """What holds together by itself, the largest first. A chain ties what is at its two ends, whichever is the heavier; lava ties nothing."""
    left, out = {c for c, s in cells.items() if role(s) in (SOLID, PARTIAL) and not melt(s) or read(s)[1] == "chain"}, []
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


def carries_lava(under: str, lava: str) -> bool:
    """Whether a block has a top on which lava can lie. The upper half of a steep slope and one of 45 degrees end in an edge; only the steps that a
    body feels there give it a top."""
    _, kin, s = read(under)
    return role(under) in (SOLID, PARTIAL) and (kin, s.get("half")) not in (("steep", "upper"), ("slope", "bottom")) and touch(under, lava, 2)


def hovering(cells: dict[Cell, str]) -> list[Cell]:
    """Lava with neither the top of a block nor more lava right under it. A wall beside it or a roof over it does not keep it up."""
    return sorted(c for c, s in cells.items() if melt(s) and not ((under := cells.get(beside(c, 2, -1))) and (melt(under) or carries_lava(under, s))))


def stops(state: str) -> bool:
    """Whether a body cannot walk through a block, so that walls and fences take notice of it."""
    plain = read(state)[0]
    return plain not in FURNITURE or FURNITURE[plain].body


@lru_cache(maxsize=None)
def let_down(by: int, under: str) -> bool:
    """Whether a thing that is let down by so many quarters stands on half a block, or on furniture that reaches just so high. What needs a hold itself carries nothing."""
    plain, kin, s = read(under)
    return by > 0 and (kin == "slab" or kin == "thing" and not FURNITURE[plain].held and top(plain, s) == 16 - 4 * by)


@lru_cache(maxsize=None)
def sturdy(state: str, side: str) -> bool:
    """Whether one side of a block is a full face, to which a wall, fence, bar or pane reaches out."""
    _, kin, s = read(state)
    if kin == "door":  # its leaf stands at the side behind it, and opens about its hinge
        turn = 2 if s["open"] == "false" else 1 if s["hinge"] == "left" else 3
        return side == SIDES[(SIDES.index(s["facing"]) + turn) % 4]
    axis, end = {"north": (1, 1), "south": (1, 0), "east": (0, 1), "west": (0, 0)}[side]
    if kin == "wedge":   # both of its walls hold, though the steps that a body feels fill only one
        return s["half"] == "full" and side in (s["facing"], SIDES[SIDES.index(s["facing"]) - 1])
    return stops(state) and bool(patch(state, axis, end).all())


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
    return stops(state) and bool({"post": foot[7:9, 7:9], "north": foot[7:9, 7:], "south": foot[7:9, :9], "east": foot[7:, 7:9], "west": foot[:9, 7:9]}[side].all())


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
    if kin == "crystal_blade":
        def goes_on(up: int) -> bool:
            """Whether the piece so far above or below belongs to the same blade."""
            other = cells.get((cell[0], cell[1], cell[2] + up))
            return other is not None and read(other)[1] == kin and all(read(other)[2][k] == s[k] for k in ("facing", "turned"))
        if not goes_on(1):
            return {"part": "tip" if goes_on(-1) else "bud"}
        return {"part": "foot" if not goes_on(-1) else "shaft" if goes_on(2) else "shoulder"}
    friends = {"fence": ("fence",), "wall": ("wall", "bars", "pane")}.get(kin, ("bars", "pane", "wall"))
    arms = {side: at[side] is not None and (read(at[side])[1] in friends or read(at[side])[0] not in SHUNNED and sturdy(at[side], back[side])) for side in SIDES}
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
    if kin == "slope":   # on its two full sides
        return face == SIDES[SIDES.index(s["facing"]) - 2] or face == ("up" if s["half"] == "bottom" else "down")
    if kin in ("fence", "wall") and face == "down":  # to a body they stand half a block higher than they look, so the space above has no floor
        return False
    across = [a for a in range(3) if a != WAYS[face][0]]
    return any(all(box[a][0] < 8 <= box[a][1] if a == 1 else box[a][0] <= 8 < box[a][1] for a in across) for box in carriers(state))


ROUND = ("north", "east", "south", "west")   # with the clock
_side = lambda way, by: ROUND[(ROUND.index(way) + by) % 4]


@lru_cache(maxsize=None)
def _rest(state: str) -> tuple[tuple[str, tuple[tuple[str, str], ...]], ...]:
    """What a part of one thing needs beside it: which way, and the state that differs or has to be said there. Beds, charts, and what is three blocks wide."""
    plain, kin, s = read(state)
    if plain.endswith("_bed"):
        foot = s["part"] == "foot"
        return ((_side(s["facing"], 0 if foot else 2), (("part", "head" if foot else "foot"),)),)
    if plain == "neutron:sea_chart":   # its left is to the clock's side of its front
        return tuple((_side(s["facing"], by), ((other, "false"),)) for end, other, by in (("left", "right", 1), ("right", "left", -1)) if s[end] == "false")
    if kin == "thing" and "across" in s:
        ways = ("east", "south") if plain == "neutron:wheel_lamp" else (_side(s["facing"], -1), "down")
        back = {"down": "up"}
        out = []
        for key, way in zip(("across", "along"), ways):
            at = int(s[key])
            out += [(way, ((key, str(at + 1)),))] * (at < 2) + [(back.get(way) or _side(way, 2), ((key, str(at - 1)),))] * (at > 0)
        return tuple(out)
    return ()


def torn(cells: dict[Cell, str]) -> list[Cell]:
    """Parts of a bed, a chart, a wheel lamp or a banner that lack another one: the game would take away what is left."""
    out = []
    for cell, state in cells.items():
        plain, _, s = read(state)
        for way, told in _rest(state):
            other = cells.get(beside(cell, *WAYS[way]))
            name, _, there = read(other) if other else ("", "", {})
            same = {k: v for k, v in s.items() if k not in ("across", "along", "left", "right", "part", "occupied", "waterlogged")} | {k: s[k] for k in ("across", "along") if k in s} | dict(told)
            if name != plain or any(there[k] != v for k, v in same.items()):
                out.append(cell)
                break
        else:
            if plain == "neutron:sea_chart" and s["left"] == s["right"] == "false":
                out.append(cell)   # a chart has two halves, no middle
    return sorted(out)


TALL = {"neutron:shell_trophy": (((3, 13), (3, 13), (0, 4)), ((5, 11), (5, 11), (4, 13)))}   # what of a thing stands in the block above it


def pierced(cells: dict[Cell, str]) -> list[tuple[Cell, Cell]]:
    """Things that reach into a block above them, and that block."""
    out = []
    for cell, state in cells.items():
        above = beside(cell, 2, 1)
        if (heads := TALL.get(read(state)[0])) and above in cells and any(all(max(a[0], b[0]) < min(a[1], b[1]) for a, b in zip(head, box)) for head in heads for box in boxes(cells[above])):
            out.append((cell, above))
    return sorted(out)


def unheld(cells: dict[Cell, str]) -> list[Cell]:
    """Doors, lanterns, chains, ladders and lines with nothing of their own assembly to hold them."""
    waiting, held = {c for c, s in cells.items() if role(s) == HELD}, set()

    def carries(cell: Cell, axis: int, way: int, whole: bool = False) -> bool:
        n = beside(cell, axis, way)
        if n in held:  # only a chain carries another thing, along itself
            s = read(cells[n])
            return not whole and s[1] == "chain" and "xzy"[axis] == s[2]["axis"]
        face = patch(cells[n], axis, int(way < 0), True) if n in cells and role(cells[n]) != HELD and not melt(cells[n]) else np.zeros((16, 16), bool)
        return bool(face.all() if whole else face[7:9, 7:9].all())

    def holds(cell: Cell) -> bool:
        plain, kin, s = read(cells[cell])
        if kin == "thing":
            axis, way = WAYS[holder(plain, s)]
            if s.get("aside", "middle") != "middle":   # on the pillar of a shelf, which stands back
                back, _, at = read(cells[n]) if (n := beside(cell, axis, way)) in cells else ("", "", {})
                return back == "neutron:fae_bookshelf" and at["facing"] == s["facing"] and at[s["aside"]] == "true"
            under = cells.get(beside(cell, 2, -1), "")
            return carries(cell, axis, way) or bool(under) and let_down(int(s.get("sunk", "0")), under)
        if kin in ("line", "half_line"):  # each of its strands for itself: one that falls off leaves another block behind
            faces = [strand.face for strand in line_strands({cell: cells[cell]}, cell)] if kin == "half_line" else [way for way in WAYS if s[way] == "true"]
            return bool(faces) and all((n := beside(cell, *WAYS[face])) in cells and surface(cells[n], face) for face in faces)
        if kin == "chain":
            return any(carries(cell, "xzy".index(s["axis"]), way) for way in (-1, 1))
        if kin == "ladder":   # on the whole face of the block behind it
            axis, way = WAYS[s["facing"]]
            return carries(cell, axis, -way, whole=True)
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


EFFECTS = {"flame", "smoke", "glow", "light"}   # materials of what is no matter; a ship cannot add to them
CORNERS = np.array([(0, 0, 0), (1, 0, 0), (0, 1, 0), (1, 1, 0), (0, 0, 1), (1, 0, 1), (0, 1, 1), (1, 1, 1)])
FACES = np.array([(0, 2, 3, 1), (4, 5, 7, 6), (0, 1, 5, 4), (2, 6, 7, 3), (0, 4, 6, 2), (1, 3, 7, 5)])  # each seen from outside


class Body:
    """The hull or one assembly: its blocks, and the pieces that its machine parts fall into, each with the name of its part."""

    def __init__(self, cells: dict[Cell, str], parts: list[Machine]) -> None:
        self.cells = cells
        self.units = [(m.name, matter, Lumps(matter)) for m in parts for matter in lumps(m.matter)]

    def blocks(self, low: np.ndarray, high: np.ndarray, with_melt: bool = False) -> Matter:
        """The blocks near a box, as solids: those that can hold something, or all."""
        lo, hi = np.floor(low - 1).astype(int).tolist(), np.ceil(high + 1).astype(int).tolist()
        if np.prod(np.subtract(hi, lo), dtype=float) < len(self.cells):
            cells = [c for c in product(*map(range, lo, hi)) if c in self.cells]
        else:
            cells = [c for c in self.cells if all(a <= v < b for a, v, b in zip(lo, c, hi))]
        solids = [np.array(c) + (b[:, 0] + CORNERS * (b[:, 1] - b[:, 0])) / 16 for c in cells if with_melt or not melt(self.cells[c]) for b in boxes(self.cells[c])]
        return Matter({(6, 4): np.array(solids)[:, FACES]}) if solids else Matter.nothing()

    def loose(self) -> list[tuple[str, tuple[float, float, float]]]:
        """Pieces of machine parts that nothing ties to the blocks of the body or, where it has none, to its first piece."""
        left = list(self.units)
        front = [left.pop(0)] if left and not self.cells else [u for u in left if meet(u[2], Lumps(self.blocks(*u[2].box())))]
        left = [u for u in left if not any(u is t for t in front)]
        while front and left:
            front = [u for u in left if any(meet(u[2], t[2]) for t in front)]
            left = [u for u in left if not any(u is t for t in front)]
        return [(name, tuple(np.round(np.mean(shape.box(), 0), 1).tolist())) for name, _, shape in left]

    def meets(self, other: Body) -> list[np.ndarray]:
        """Where its machine parts, or those of the other one, touch it: corners of each such place."""
        out = []
        for one, two in ((self, other), (other, self)):
            for _, _, shape in one.units:
                near = [Lumps(two.blocks(*shape.box()))] + ([t for _, _, t in two.units] if one is self else [])
                out += [places(shape, n) for n in near if meet(shape, n)]
        return out


def whole(m: Matter) -> int:
    """How many of its solids are cubes with sides of one block, however they stand: six faces with sides of 1 and a diagonal of the root of 2."""
    faces = m.groups.get((6, 4), np.zeros((0, 6, 4, 3)))
    sides, across = np.linalg.norm(np.roll(faces, -1, 2) - faces, axis=-1), np.linalg.norm(faces[:, :, 0] - faces[:, :, 2], axis=-1)
    return int(((abs(sides - 1) < 1e-6).all(2) & (abs(across - 2 ** 0.5) < 1e-6)).all(1).sum())


def count(ship: Placed) -> tuple[int, int]:
    """How many blocks of a ship stand, unseen ones, lights and planned ones too, and how many move. Whoever asks for her limit asks here."""
    return len(ship.blocks) + len(ship.stills) + len(ship.glow) + ship.planned, sum(len(m.blocks) for m in ship.moving) + sum(len(m.states) for m in ship.machines)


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
    turned: Counter = Counter()
    for m in ship.machines:
        for state, n in Counter(m.states).items():
            try:
                read(state)
                turned[state] += n
            except KeyError as e:
                unknown.append(f"{m.name}: {state}: {e.args[0]}")
    unknown += [f"{fault}, {len(at)} times, first {spot(at[0])}" for fault, at in sorted(bad.items())]
    everything = {c: s for cells in bodies.values() for c, s in cells.items()}
    names = [m.name for m in ship.moving]
    fixed: dict[str, list[Machine]] = {name: [] for name in ("hull", *names)}
    for m in ship.machines:
        if m.on in fixed:
            fixed[m.on].append(m)
        else:
            joints.append(f"{m.name}, a machine, is fixed to {m.on}, which does not exist")
    joints += [f"{m.name}, a machine, has no reason" for m in ship.machines if not m.reason]
    for name in ("hull", *names):
        cells = bodies.setdefault(name, {})
        if not cells and fixed[name] and name != "hull":
            continue  # a wheel or rod, all machine
        groups = pieces(cells)
        apart += [f"{len(g):,} blocks of {owner[min(g)]} touch nothing else of {name}, {spot(min(g))}" for g in groups[1:]] + ([] if groups else [f"{name} has no block that holds"])
        hang += [f"{everything[c]} of {owner[c]} has nothing to hold it, {spot(c)}" for c in unheld(cells)]
        apart += [f"{everything[c]} of {owner[c]} lacks another part of it, {spot(c)}" for c in torn(cells)]
    twice += [f"{everything[c]} of {owner[c]} reaches into {everything[a]} of {owner[a]}, {spot(a)}" for c, a in pierced(everything)]
    air: dict[str, list[Cell]] = {}
    for c in hovering(everything):
        air.setdefault(owner[c], []).append(c)
    apart += [f"{len(cs):,} blocks of lava of {part} have air under them, {spot(cs[0])}" for part, cs in air.items()]
    for cell, state in everything.items():
        if role(state) == FLUID:
            for axis, way in ((0, -1), (0, 1), (1, -1), (1, 1), (2, -1)):
                n = everything.get(beside(cell, axis, way))
                if axis == 2 and n and state.startswith("neutron:deep_lava") and n.startswith("neutron:heat_glass_pipe"):
                    continue   # a pipe takes the lava that stands on it
                if n is None or read(n)[0] != read(state)[0] and not patch(n, axis, int(way < 0)).all():
                    spill.append(f"{state} of {owner[cell]} runs out, {spot(cell)}")
                    break
    held = {name: Body(bodies[name], parts) for name, parts in fixed.items()}
    joints += [f"{part}, a machine, does not touch {name if body.cells else 'the rest of ' + name}, {spot(at)}" for name, body in held.items() for part, at in body.loose()]
    if len(set(names)) < len(names) or "hull" in names:
        joints.append("two assemblies have one name")
    by_name = {m.name: m for m in ship.moving}

    def carriers(name: str) -> list[str]:
        """The assemblies that a parent stands for."""
        return [name] if name in held else [m.name for m in ship.moving if m.by == name]

    def leads(name: str, without: str = "") -> bool:
        """Whether an assembly is carried by the hull, however far down, and not by way of another one."""
        seen, todo = {without}, [name]
        while todo:
            if (n := todo.pop()) == "hull":
                return True
            if n not in seen:
                seen.add(n)
                todo += carriers(by_name[n].parent) if n in by_name else []
        return False

    where = {m.name: m for m in ship.machines}
    pinned: dict[frozenset[str], list[np.ndarray]] = {}   # where each pin fits in its eye, as drawn
    for p in ship.pins:
        eye = where[p.eye].on if p.eye in where else p.eye
        if p.pin not in where or eye not in held or where[p.pin].on == eye:
            joints.append(f"{p.pin} is no machine part with an eye in {p.eye}, another assembly")
        else:
            box = Lumps(where[p.pin].matter).box()
            fits = through(where[p.pin].matter, where[p.eye].matter if p.eye in where else held[eye].blocks(*box), np.array(p.at), np.array(p.axis), p.turns)
            if len(fits):
                pinned.setdefault(frozenset((where[p.pin].on, eye)), []).append(fits.reshape(-1, 3))
            else:
                joints.append(f"{p.pin} is not caught in {p.eye}: it goes through no eye that closes round it with at most {CLEARANCE:g} blocks of play{', and that is clear of the circle it sweeps' if p.turns else ''}")

    def hung(name: str, to: str) -> list[np.ndarray]:
        """The places at which an assembly is held by another: block on block, by a machine part on either side, or by a pin."""
        mine, theirs = held[name], held[to]
        out = [np.array([c], float) for c in mine.cells if any(joined(mine.cells, theirs.cells, c, axis, way) for axis, way in product(range(3), (-1, 1)))]
        return out + mine.meets(theirs) + pinned.get(frozenset((name, to)), [])

    for m in ship.moving:
        link = m.joint == "link"
        if m.joint not in ("bearing", "piston", "link", "load"):
            joints.append(f"{m.name} has no bearing or piston")
        elif not leads(m.name):
            joints.append(f"{m.name} does not lead back to the hull")
        elif link != bool(m.far) or link and (m.far not in held or m.far in (m.name, *carriers(m.parent))):
            joints.append(f"{m.name} {'is a link, but its far end holds ' + (m.far or 'nothing') if link else 'has a far end, but is no link'}")
        elif link and not leads(m.far, m.name):
            joints.append(f"{m.far}, at the far end of {m.name}, is carried by nothing else")
        else:
            near, far = ([at for name in names for at in hung(m.name, name)] for names in (carriers(m.parent), [m.far] if link else []))
            if m.joint == "load":  # nothing holds it but its weight
                near = [np.array([c], float) for name in carriers(m.parent) for c in held[m.name].cells if joined(held[m.name].cells, held[name].cells, c, 2, -1)]
            joints += [f"{m.name} does not {'lie on' if m.joint == 'load' else 'touch'} {to}, which carries it" for to, at in ((m.parent, near), (m.far, far)) if to and not at]
            if near and far:   # with two holds at one end the other end hangs free
                shape = [u[2].box() for u in held[m.name].units] + [(np.array(c, float), np.array(c, float) + 1) for c in bodies[m.name]]
                long = np.linalg.norm(np.max([b for _, b in shape], 0) - np.min([a for a, _ in shape], 0))
                a, b = np.concatenate(near), np.concatenate(far)
                if max(np.linalg.norm(b - p, axis=1).max() for p in a) < long / 2:
                    joints.append(f"{m.name} is held at one end only, by {m.parent} and {m.far}")
    shopping: Counter = Counter()
    for state, n in (Counter(everything.values()) + turned).items():
        plain, kin, s = read(state)
        shopping[plain] += 0 if kin == "door" and s["half"] == "upper" else 2 * n if "double" in (s.get("type"), s.get("side")) else n
    standing, moving = count(ship)
    total = standing + moving
    space = Body(everything, [])
    for m in ship.machines:   # what is made of blocks may stand turned, but not in a place that is taken
        cubes = whole(m.matter)
        if cubes > len(m.states):
            unknown.append(f"{m.name}: {cubes} of its solids are whole blocks, and it names {len(m.states)}")
        if m.states and meets(m.matter, space.blocks(*Lumps(m.matter).box(), True)):
            twice.append(f"{m.name}, made of blocks, and what is placed there")
    drawn = [f"{part}: drawn as an effect, but it is {', '.join(sorted(set(mesh.materials()) - EFFECTS)) or 'made of blocks'}" for part, mesh in ship.effects.items() if mesh.made or set(mesh.materials()) - EFFECTS]
    drawn += [f"{part}: drawn as free geometry" for part, mesh in ship.loose] + ship.wrong
    known = Counter([*ship.judged, *(m.name for m in ship.machines), *(part for part, _ in ship.loose), *ship.effects])
    drawn += [f"{part}: drawn, but judged {known[part]} times" for part in ship.drawn if known[part] != 1] + [f"{part}: judged, but not drawn" for part in known if ship.drawn and part not in ship.drawn]
    faults = {"Everything drawn is a placed block": drawn, "Every block is known, in a known state, on the grid": unknown, "No block in two places": twice, "Neighbours are joined as the game joins them": [f"{everything[c]} of {owner[c]} would become {game}, {spot(c)}" for c, game in misjoined(everything)],
              "The hull and each assembly are one piece": apart, "Doors, lanterns, chains and lines are held": hang, "Fluids are enclosed": spill,
              "Every assembly hangs on a joint": joints, "Within the block limit": [f"{total:,} of {ship.cap:,}"] if total > ship.cap else []}
    alike: dict[str, list[str]] = {}   # one line for each reason; what turns with a wheel is one with it
    for m in ship.machines:
        alike.setdefault(m.reason, []).append(m.name if m.on == "hull" or bodies.get(m.on) else m.on)
    notes = [f"{who[0]}{f' and {len(who) - 1} more' if len(who) > 1 else ''}: {reason}" for reason, who in ((r, list(dict.fromkeys(n))) for r, n in alike.items())]
    notes += [f"{len(ship.effects)} pieces of fire, smoke and light"] if ship.effects else []
    return Report(ship.name, faults, notes, +shopping, total, standing, moving, len(ship.machines), ship.planned)


FOOT = "neutron:machine_foot"
STILL = "neutron:still_model"


def adrift(ship: Placed) -> list[str]:
    """What would stay behind when the ship of a structure file flies off. The file has no joints and no free geometry, so all that
    moves later has to touch the hull at rest with blocks of its own. What carries nothing, like a lantern, a fluid or the block of a
    still model, has to touch her too, or others of its kind that do."""
    owner = {c: part for c, _, part in ship.blocks} | {c: m.name for m in ship.moving for c in m.blocks} | dict.fromkeys(ship.stills, "the still models")
    cells = {c: s for c, s, _ in ship.blocks} | {c: s for m in ship.moving for c, s in m.blocks.items()}
    groups = pieces(cells)
    hull, light = groups[0] if groups else set(), set(owner).difference(*groups)

    def spread(todo: list[Cell]) -> set[Cell]:
        found = set()
        while todo:
            cell = todo.pop()
            for n in (beside(cell, axis, way) for axis, way in product(range(3), (-1, 1))):
                if n in light:
                    light.remove(n)
                    found.add(n)
                    todo.append(n)
        return found

    spread(list(hull))
    left = groups[1:]
    while light:
        first = min(light)
        light.remove(first)
        left.append({first} | spread([first]))
    return [f"{len(g):,} blocks of {owner[min(g)]} touch nothing else of {ship.name}, {spot(min(g))}" for g in left]


def structure(ship: Placed) -> bytes:
    """The ship at rest as a Minecraft structure file, every state written in full. The game's south is -y here. What stands turned is
    not in it: the game has no place for that but a contraption. Refused if a part of her would stay behind."""
    if not ship.blocks:
        raise ValueError(f"{ship.name} has no block to stand on")
    if left := adrift(ship):
        raise ValueError(f"{len(left)} parts would stay behind when she flies: {'; '.join(left[:4])}")
    at = {(x, z, -y - 1): read(s) for (x, y, z), s in [(c, s) for c, s, _ in ship.blocks] + [b for m in ship.moving for b in m.blocks.items()]}
    stills = {(x, z, -y - 1): models for (x, y, z), models in ship.stills.items()}
    if taken := [c for c in stills if c in at]:
        raise ValueError(f"the block for the still models at {taken[0]} has no room there: {at[taken[0]][0]}")
    at |= dict.fromkeys(stills, (STILL, STILL, {"facing": "north"}))
    glow = {(x, z, -y - 1): ("minecraft:light", "", {"level": str(level), "waterlogged": "false"}) for (x, y, z), level in ship.glow.items()}
    if taken := [c for c in glow if c in at]:
        raise ValueError(f"a light has no room at {taken[0]}: {at[taken[0]][0]}")
    at |= glow
    low = [min(c[a] for c in at) for a in range(3)]
    text = lambda s: struct.pack(">H", len(s.encode())) + s.encode()
    named = lambda kind, name, body: bytes([kind]) + text(name) + body
    many = lambda kind, items: bytes([kind]) + struct.pack(">i", len(items)) + b"".join(items)
    ints = lambda v: many(3, [struct.pack(">i", i) for i in v])
    entry = lambda plain, state: named(8, "Name", text(plain)) + named(10, "Properties", b"".join(named(8, k, text(v)) for k, v in state) + b"\0") + b"\0"
    key = lambda s: (s[0], tuple(s[2].items()))
    feet = {(x, z, -y - 1): foot for (x, y, z), foot in ship.feet.items()}
    if lost := [c for c in feet if c not in at or at[c][0] != FOOT]:
        raise ValueError(f"no foot stands at {lost[0]} to carry {feet[lost[0]][0]}")
    held = lambda machine, shift: named(10, "nbt", named(8, "id", text(FOOT)) + named(8, "machine", text(machine)) + b"".join(named(5, f"shift_{a}", struct.pack(">f", v)) for a, v in zip("xyz", shift)) + b"\0")
    floats = lambda v: many(5, [struct.pack(">f", i) for i in v])
    named_still = lambda m: named(8, "file", text(m.file)) + named(8, "shape", text(m.shape)) + named(9, "at", floats(m.at)) + named(9, "turn", floats(m.turn)) + b"\0"
    body = lambda c: held(*feet[c]) if c in feet else named(10, "nbt", named(8, "id", text(STILL)) + named(9, "models", many(10, [named_still(m) for m in stills[c]])) + b"\0") if c in stills else b""
    palette = {k: i for i, k in enumerate(sorted({key(s) for s in at.values()}))}
    blocks = [named(9, "pos", ints([c[a] - low[a] for a in range(3)])) + named(3, "state", struct.pack(">i", palette[key(s)])) + body(c) + b"\0" for c, s in sorted(at.items(), key=lambda b: b[0])]
    root = named(3, "DataVersion", struct.pack(">i", 3955)) + named(9, "size", ints([max(c[a] for c in at) - low[a] + 1 for a in range(3)]))
    root += named(9, "palette", many(10, [entry(*k) for k in palette])) + named(9, "blocks", many(10, blocks)) + named(9, "entities", many(10, []))
    return gzip.compress(named(10, "", root + b"\0"), mtime=0)
