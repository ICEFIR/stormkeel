"""How bright the floors of a room are, counted as the game counts light, without the game.

A lamp shines with its level into its own cell, and every step to a neighbour costs one. Full blocks stop light. Slabs, stairs,
slopes and upright slabs stop it only through a side they fill, alone or together with their neighbour. All else, such as fences,
doors, glass and canvas, lets it pass. Daylight is left out: these are the levels at night, and in a room without windows by day too.
"""
from __future__ import annotations

from collections.abc import Iterable
from dataclasses import dataclass
from functools import lru_cache
import json
from pathlib import Path
import re

import numpy as np

from building_blocks import DEEP_LAVA_LIGHT
from ship_parts.block_grid import SLOPES
from ship_parts.build_check import WAYS, patch, read

Cell = tuple[int, int, int]
Span = tuple[int, int]
Room = tuple[Span, Span, Span]   # first and last cell along x, y and z
STEPS = tuple((axis, way, tuple(way if n == axis else 0 for n in range(3))) for axis in range(3) for way in (1, -1))
OURS = json.loads((Path(__file__).resolve().parents[2] / "common/src/main/resources/data/neutron/building_blocks.json").read_text(encoding="utf-8"))["blocks"]
Shine = tuple[str, tuple[tuple[str, int], ...]]   # state where none is written, and the level for the first condition that holds; an empty one always does
_always = lambda level: ("", (("", level),))
_lit = lambda level, by_default="false": (f"lit={by_default}", (("lit=true", level),))
# What shines in the game itself, for all of its states; the level of our own blocks stands in their catalogue.
LAMPS: dict[str, Shine] = {f"minecraft:{name}": shine for name, shine in {
    **{n: _always(level) for level, names in {
        15: "lantern glowstone shroomlight sea_lantern jack_o_lantern pearlescent_froglight ochre_froglight verdant_froglight lava lava_cauldron beacon conduit fire end_portal end_gateway",
        14: "torch wall_torch end_rod", 11: "nether_portal", 10: "soul_lantern soul_torch soul_wall_torch soul_fire crying_obsidian", 7: "ender_chest enchanting_table glow_lichen", 6: "sculk_catalyst",
        5: "amethyst_cluster", 4: "large_amethyst_bud", 3: "magma_block", 2: "medium_amethyst_bud", 1: "small_amethyst_bud brown_mushroom brewing_stand dragon_egg sculk_sensor calibrated_sculk_sensor end_portal_frame"}.items() for n in names.split()},
    **dict.fromkeys(("furnace", "smoker", "blast_furnace"), _lit(13)), "redstone_lamp": _lit(15), "redstone_ore": _lit(9), "deepslate_redstone_ore": _lit(9),
    "campfire": _lit(15, "true"), "soul_campfire": _lit(10, "true"), "redstone_torch": _lit(7, "true"), "redstone_wall_torch": _lit(7, "true"),
    **{f"{wax}{age}copper_bulb": _lit(level) for wax in ("", "waxed_") for age, level in (("", 15), ("exposed_", 12), ("weathered_", 8), ("oxidized_", 4))},
    **dict.fromkeys(("cave_vines", "cave_vines_plant"), ("berries=false", (("berries=true", 14),))),
    "respawn_anchor": ("charges=0", (("charges=1", 3), ("charges=2", 7), ("charges=3", 11), ("charges=4", 15))),
    "sea_pickle": ("pickles=1,waterlogged=true", (("waterlogged=false", 0), ("pickles=1", 6), ("pickles=2", 9), ("pickles=3", 12), ("pickles=4", 15)))}.items()}
LAMPS |= {"neutron:dark_iron_lantern": _always(15), "neutron:wheel_lamp": _always(15), "neutron:iron_stove": _lit(13, "true"), "neutron:keepsake": ("thing=toy_ship", (("thing=candle", 5), ("thing=cap", 3)))}
LAMPS["neutron:deep_lava"] = _always(DEEP_LAVA_LIGHT)
LAMPS |= {"neutron:fae_chandelier": _always(15), "neutron:crystal_reading_lamp": _always(14), "neutron:fae_ring_door": _always(10), "neutron:fae_wall_case": ("top=true", (("top=true", 7),))}
UNSURE = {"minecraft:trial_spawner", "minecraft:vault"}   # shine by what they are doing
CLEAR = {"minecraft:glass", "neutron:honeyglass", "neutron:quenchglass", "neutron:amberglass", "neutron:clearglass", "neutron:veilglass", "neutron:heat_glass", "neutron:heat_glass_floor", "neutron:kindled_heat_glass", "neutron:lantern_glass", "neutron:faeglass", "neutron:petal_glass", "neutron:petal_glass_vein",
         *(f"minecraft:{dye}_stained_glass" for dye in "white orange magenta light_blue yellow lime pink gray light_gray cyan purple blue brown green red black".split()),
         *(f"create:{frame}_window" for frame in "oak spruce birch jungle acacia dark_oak mangrove cherry bamboo crimson warped ornate_iron industrial_iron weathered_iron".split()),
         *(f"minecraft:{wax}{age}copper_grate" for wax in ("", "waxed_") for age in ("", "exposed_", "weathered_", "oxidized_"))}   # full blocks that light passes
CANVAS = re.compile(r"neutron:\w+_canvas(_seam)?(_upright_slab|_slab|_stairs)?")   # whole to stand on, and no side of it stops light
SHAPED = {"slab", "stairs", "upright", "steep", "shallow", "slope", "wedge"}   # families whose filled sides stop light
# What the material table does not have is told by its name, if it stands here; all else is named in the report.
OUR_FULL = {f"neutron:{name}" for name in ("aged_bronze", "riveted_umber_bronze", "umber_bronze", "ember_plate", "rune_plate", "rune_inlay", "ember_line", "pearl", "court_ivory", "pale_ivory", "pearl_tiles", "gilded_ceramic", "vermilion_lacquer",
                                           "night_blue", "firelit_holdstone", "firelit_holdstone_bricks", "emberlit_holdstone", "emberlit_holdstone_bricks", "midnight_plate", "dusk_window", "crystal_window", "teal_canvas", "ochre_canvas", "hewn_stone", "dark_hewn_stone")}
SHAPE = re.compile(r"(?<=_)(stairs|upright_slab|slab|steep_slope|shallow_slope)$")
FULL = re.compile(r"""minecraft:(
    .*_(planks|log|wood|hyphae|wool|concrete|concrete_powder|terracotta|ore|bricks|tiles|nylium|froglight|sandstone|copper|copper_bulb|(?<!enchanting_)table|pillar|deepslate|(?<!honey_)(?<!slime_)block)
    | (crimson|warped|stripped_crimson|stripped_warped)_stem | (polished_|smooth_)?(stone|granite|diorite|andesite|tuff|basalt|blackstone|quartz)
    | terracotta | bricks | cobblestone | mossy_cobblestone | deepslate | calcite | prismarine | dark_prismarine | sandstone | end_stone | obsidian | crying_obsidian | bedrock | netherrack
    | dirt | coarse_dirt | rooted_dirt | podzol | mycelium | mud | packed_mud | clay | gravel | sand | red_sand | soul_soil | packed_ice | blue_ice
    | bookshelf | chiseled_bookshelf | copper_bulb | jukebox | dispenser | dropper | observer | crafter | target | lodestone | tnt | beehive | bee_nest | soul_sand | sculk | infested_stone | infested_cobblestone | ancient_debris | gilded_blackstone | chiseled_polished_blackstone | chiseled_tuff | barrel | blast_furnace | furnace | smoker | loom | bamboo_mosaic | melon | pumpkin | carved_pumpkin | jack_o_lantern | glowstone | shroomlight | sea_lantern | redstone_lamp | sponge | wet_sponge | tinted_glass
)""", re.VERBOSE)
PASSES = re.compile(r"""minecraft:(
    .*_(leaves|stained_glass_pane|carpet|bed|banner|sign|button|pressure_plate|torch|door|candle|sapling|tulip|skull|(?<!piston_)head)
    | glass_pane | (soul_)?torch | soul_lantern | (trapped_|ender_)?chest | ladder | lever | (chipped_|damaged_)?anvil | grindstone | bell | cauldron | flower_pot | potted_.* | decorated_pot | brewing_stand | hopper | iron_bars | rail | tripwire_hook
)|neutron:(dark_iron_ladder|pearl_ladder|sash_window|brass_sash_window|clock_face|great_clock_face|ceramic_barrel|fishing_net|dark_iron_chain|dark_iron_lamp_chain|studded_steel_chain|pearl_chain|crystal_chain|vermilion_border|gold_border|petal_glass_panel|\w+_pane)""", re.VERBOSE)   # no floor to stand on, and light passes
HIDDEN = "minecraft:light"   # shines without a lamp that one could see
REACH = 15   # no lamp shines farther
LOW, GOOD, HIGH = 5, 7, 10   # no floor below the first; most of it between the other two


def _parts(state: str) -> tuple[str, dict[str, str]]:
    plain, _, rest = state.partition("[")
    return plain, dict(p.split("=", 1) for p in rest.rstrip("]").split(",")) if rest else {}


@lru_cache(maxsize=None)
def shines(state: str) -> int:
    """Light level a block gives."""
    plain, given = _parts(state)
    if plain == "minecraft:light":
        return int(given.get("level", 15))
    if plain.endswith(("candle", "candle_cake")):
        return 3 * int(given.get("candles", 1)) if given.get("lit") == "true" else 0
    if plain in OURS:
        full = {k: str(v) for k, v in OURS[plain]["default"].items()} | given
        return next((level for key, level in OURS[plain]["light"].items() if not key or full.get(key.partition("=")[0]) == key.partition("=")[2]), 0)
    unwritten, levels = LAMPS.get(plain, ("", ()))
    full = _parts(f"[{unwritten}]")[1] | given if unwritten else given
    return next((level for key, level in levels if not key or full.get(key.partition("=")[0]) == key.partition("=")[2]), 0)


@lru_cache(maxsize=None)
def _alike(state: str) -> str:
    """The block itself if the material table has it, else one from the table with the same shape; nothing if its name does not tell."""
    plain, bracket, rest = state.partition("[")
    shape = SHAPE.search(plain)
    if shape and CANVAS.fullmatch(plain):   # a slab lies the same way wherever its seam runs
        kept = ",".join(p for p in rest.rstrip("]").split(",") if not p.startswith(("axis=", "seam=")))
        bracket, rest = ("[", kept + "]") if kept else ("", "")
    stand_in = f"neutron:white_ceramic_{shape[0]}{bracket}{rest}" if shape else "neutron:white_ceramic" if plain in OUR_FULL or FULL.fullmatch(plain) else ""
    for s in (state, stand_in):
        try:
            read(s)
            return s
        except KeyError:
            pass
    return ""


@lru_cache(maxsize=None)
def _family(state: str) -> str:
    """`cube` for what stops all light, one of `SHAPED`, or nothing."""
    plain = _parts(state)[0]
    if plain in CLEAR or plain.startswith("neutron:faeglass_") or CANVAS.fullmatch(plain):
        return ""
    try:
        _, kin, s = read(_alike(state))
    except KeyError:
        return ""   # furniture and the like; `Light.unknown` names it if it could matter
    if kin == "cube" or "double" in (s.get("type"), s.get("side")):
        return "cube"
    return kin if kin in SHAPED else ""


def _layers(kin: str, upper: bool) -> list[tuple[Span, Span]]:
    """What a slope hides, seen from its end: spans from its back and in height. Eight layers that stay behind the slant, as `SlopeBlock` and `EvenSlopeBlock` have them."""
    layers = [(2 * n, 2 * n + 2) for n in range(8)]
    if kin == "slope":
        return [((0, 14 - a), (16 - b, 16 - a) if upper else (a, b)) for a, b in layers]
    reach = [(16 if (kin == "steep") != upper else 8) - b // 2 for _, b in layers]
    return [((0, r), layer) if kin == "steep" else (layer, (0, r)) for r, layer in zip(reach, layers)]


def _wedge(facing: str, half: str, axis: int, side: int) -> np.ndarray:
    """What a wedge hides: its two walls to their edges, and above and below seven strips that stay behind its long side, as `WedgeBlock` has them."""
    out, (low, high) = np.zeros((16, 16), bool), {"full": (0, 16), "lower": (0, 8), "upper": (8, 16)}[half]
    walls = {"south": ((1, 0), (0, 0)), "east": ((0, 1), (1, 0)), "north": ((1, 1), (0, 1)), "west": ((0, 0), (1, 1))}[facing]     # axis and side
    if axis < 2:
        if (axis, side) in walls:
            out[:, low:high] = True
    elif (low, high)[side] == 16 * side:
        near = np.zeros((16, 16), bool)     # by the way from the second wall, and from the one it faces
        for n in range(7):
            near[:14 - 2 * n, 2 * n:2 * n + 2] = True
        out = {"south": near, "east": near.T[::-1], "north": near[::-1, ::-1], "west": near.T[:, ::-1]}[facing]
    return out


def _filled(state: str, axis: int, side: int) -> np.ndarray:
    """What light finds shut on one side of a block. For a slope that is not what a body feels: its whole sides reach to the edge, and its ends stay behind the slant."""
    _, kin, s = read(state)
    if kin == "wedge":
        return _wedge(s["facing"], s["half"], axis, side)
    if kin not in SLOPES or kin == "diagonal":
        return patch(state, axis, side)
    out, upper, (along, to) = np.zeros((16, 16), bool), s["half"] in ("upper", "top"), WAYS[s["facing"]]   # `along`: towards the back
    outline = [(int(16 * depth), int(16 * high)) for depth, high in SLOPES[kin][upper]]
    if axis == 2:
        spans = [((0, max((depth for depth, high in outline if high == 16 * side), default=0)), (0, 16))]
    elif axis == along:
        heights = [high for depth, high in outline if depth == (0 if (to > 0) == bool(side) else 16)] or [0]
        spans = [((0, 16), (min(heights), max(heights)))]
    else:
        spans = _layers(kin, upper)
    for (a, b), (low, high) in spans:
        out[a:b, low:high] = True
    if axis == along:
        return out
    from_back = out if to < 0 else out[::-1]   # counted from the back so far
    return from_back.T if axis == 2 and along == 1 else from_back


@lru_cache(maxsize=None)
def _shut(a: str, b: str, axis: int, way: int) -> bool:
    """Whether the sides of two neighbours, from `a` to `b`, together leave no gap."""
    sides = [_filled(_alike(s), axis, side) for s, side in ((a, int(way > 0)), (b, int(way < 0))) if s and _family(s) in SHAPED]
    return bool(sides) and bool((sides[0] | sides[-1]).all())


def _near(cell: Cell, room: Room, far: int) -> bool:
    return all(a - far <= v <= b + far for v, (a, b) in zip(cell, room))


def spread(cells: dict[Cell, str], room: Room) -> dict[Cell, int]:
    """Light level of every cell that light reaches in a room, with all lamps near enough to matter."""
    inside = lambda c: _near(c, room, REACH)
    level: dict[Cell, int] = {}
    waiting: list[list[Cell]] = [[] for _ in range(16)]
    for c, state in cells.items():
        if inside(c) and (shine := shines(state)):
            level[c] = shine
            waiting[shine].append(c)
    for now in range(15, 1, -1):
        for c in waiting[now]:
            if level[c] != now:
                continue
            here = cells.get(c, "")
            for axis, way, (dx, dy, dz) in STEPS:
                n = (c[0] + dx, c[1] + dy, c[2] + dz)
                there = cells.get(n, "")
                if level.get(n, 0) >= now - 1 or not inside(n) or there and _family(there) == "cube" or (here or there) and _shut(here, there, axis, way):
                    continue
                level[n] = now - 1
                waiting[now - 1].append(n)
    return level


@lru_cache(maxsize=None)
def _in_the_way(state: str) -> bool:
    """Whether a block fills enough of its cell that nobody stands in it."""
    if _parts(state)[0] == HIDDEN:
        return False
    try:
        kin = read(_alike(state))[1]
    except KeyError:
        plain = _parts(state)[0]
        return plain.startswith("minecraft:potted_") or not plain.endswith(("carpet", "torch", "_door", "_sign", "_button", "pressure_plate", "_banner", "_sapling", "_tulip", "rail", "lever", "tripwire_hook"))
    return kin not in ("door", "line", "half_line")


def floors(cells: dict[Cell, str], room: Room) -> list[Cell]:
    """Free cells two high over a full, flat top. Stairs and low slabs are not counted."""
    flat = lambda s: _parts(s)[0] in CLEAR or bool(_alike(s)) and bool(patch(_alike(s), 2, 1).all())   # a closed trapdoor in the upper half too
    (x0, x1), (y0, y1), (z0, z1) = room
    return [(x, y, z) for x in range(x0, x1 + 1) for y in range(y0, y1 + 1) for z in range(z0, z1 + 1)
            if (under := cells.get((x, y, z - 1))) and flat(under) and not any((s := cells.get((x, y, z + k))) and _in_the_way(s) for k in (0, 1))]


@dataclass
class Light:
    """What was found on the floors of one room."""

    room: Room
    level: dict[Cell, int]   # by floor cell
    lamps: dict[str, int]    # how many of each kind stand in the room
    unknown: list[str]       # blocks in the room or near enough to matter, of which light and shape are only assumed

    def share(self, low: int, high: int = 15) -> float:
        return sum(low <= v <= high for v in self.level.values()) / max(len(self.level), 1)

    @property
    def ok(self) -> bool:
        """No floor too dark, and there is a floor."""
        return bool(self.level) and min(self.level.values()) >= LOW

    def darkest(self, count: int = 8, apart: int = 6) -> list[Cell]:
        """The worst places that are too dark, not several from the same corner."""
        out: list[Cell] = []
        for c in sorted((c for c, v in self.level.items() if v < LOW), key=lambda c: (self.level[c], c)):
            if len(out) < count and all(sum(abs(a - b) for a, b in zip(c, o)) >= apart for o in out):
                out.append(c)
        return out

    def map(self) -> str:
        """One drawing for each floor height: x runs to the right, y upwards, levels 0 to 9 and a to f, a dot where nobody stands."""
        (x0, x1), (y0, y1), _ = self.room
        out = []
        for z in sorted({c[2] for c in self.level}):
            out.append(f"floor at z {z}, x {x0} to {x1}")
            out += [f"{y:>5} " + "".join(f"{self.level[x, y, z]:x}" if (x, y, z) in self.level else "." for x in range(x0, x1 + 1)) for y in range(y1, y0 - 1, -1) if any((x, y, z) in self.level for x in range(x0, x1 + 1))]
        return "\n".join(out)

    def text(self) -> str:
        warning = ["  their light or shape is not known, taken as dark and letting light pass: " + ", ".join(self.unknown)] if self.unknown else []
        if not self.level:
            return "\n".join(["no floor in this room", *warning])
        v = sorted(self.level.values())
        out = [f"{len(v)} floor cells: darkest {v[0]}, middle {v[len(v) // 2]}, brightest {v[-1]}",
               f"  below {LOW}: {self.share(0, LOW - 1):.0%}   {LOW} to {GOOD - 1}: {self.share(LOW, GOOD - 1):.0%}   {GOOD} to {HIGH}: {self.share(GOOD, HIGH):.0%}   above {HIGH}: {self.share(HIGH + 1):.0%}",
               "  lamps: " + (", ".join(f"{n} {k}" for k, n in sorted(self.lamps.items(), key=lambda p: -p[1])) or "none")]
        out += ["  too dark at " + ", ".join(f"{c} ({self.level[c]})" for c in self.darkest())] if not self.ok else []
        return "\n".join(out + warning)


def measure(blocks: Iterable[tuple[Cell, str]], room: Room, hidden: bool = True) -> Light:
    """Light on the floors of a room, given all blocks around it as cell and state; without `hidden`, only from lamps one can see."""
    cells = {c: s for c, s in blocks if hidden or _parts(s)[0] != HIDDEN}
    level = spread(cells, room)
    lamps: dict[str, int] = {}
    unknown = set()
    for c, s in cells.items():
        if not _near(c, room, REACH):
            continue
        plain = _parts(s)[0]
        if shines(s) and _near(c, room, 0):
            lamps[plain] = lamps.get(plain, 0) + 1
        if plain in UNSURE or plain not in CLEAR and plain not in (HIDDEN, "minecraft:air") and not PASSES.fullmatch(plain) and not _alike(s):
            unknown.add(plain)
    return Light(room, {c: level.get(c, 0) for c in floors(cells, room)}, lamps, sorted(unknown))
