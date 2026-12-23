"""How bright the floors of a room are, counted as the game counts light, without the game.

A lamp shines with its level into its own cell, and every step to a neighbour costs one. Full blocks stop light. Slabs, stairs,
slopes and upright slabs stop it only through a side they fill, alone or together with their neighbour. All else, such as fences,
doors and glass, lets it pass. Daylight is left out: these are the levels at night, and in a room without windows by day too.
"""
from __future__ import annotations

from collections.abc import Iterable
from dataclasses import dataclass
from functools import lru_cache
import json
from pathlib import Path
import re

from ship_parts.build_check import patch, read

Cell = tuple[int, int, int]
Span = tuple[int, int]
Room = tuple[Span, Span, Span]   # first and last cell along x, y and z
STEPS = tuple((axis, way, tuple(way if n == axis else 0 for n in range(3))) for axis in range(3) for way in (1, -1))
OURS = json.loads((Path(__file__).resolve().parents[2] / "mod/src/main/resources/data/neutron/building_blocks.json").read_text(encoding="utf-8"))["blocks"]
# Lamps of the game itself; the level of our own blocks stands in their catalogue.
LAMPS = {f"minecraft:{name}": level for name, level in {
    "lantern": 15, "soul_lantern": 10, "torch": 14, "wall_torch": 14, "soul_torch": 10, "soul_wall_torch": 10, "glowstone": 15, "shroomlight": 15, "sea_lantern": 15, "jack_o_lantern": 15,
    "pearlescent_froglight": 15, "ochre_froglight": 15, "verdant_froglight": 15, "end_rod": 14, "lava": 15, "beacon": 15, "crying_obsidian": 10, "magma_block": 3}.items()}
ONLY_LIT = {"minecraft:campfire": 15, "minecraft:soul_campfire": 10, "minecraft:redstone_lamp": 15}   # with `lit=true`
CLEAR = {"minecraft:glass", "neutron:honeyglass", "neutron:quenchglass", "neutron:amberglass", "neutron:petal_glass", "neutron:petal_glass_vein"}   # full blocks that light passes
SHAPED = {"slab", "stairs", "upright", "steep", "shallow"}   # families whose filled sides stop light
# What the material table does not have is told by its name: our blocks from the catalogue but for the thin ones, and the game's full blocks.
THIN = {f"neutron:{name}" for name in ("forge_lava_stream", "vermilion_border", "gold_border", "ceramic_barrel", "clock_face", "great_clock_face", "fishing_net")}
SHAPE = re.compile(r"(?<=_)(stairs|upright_slab|slab|steep_slope|shallow_slope)$")
FULL = re.compile(r"""minecraft:(
    .*_(planks|log|wood|hyphae|wool|concrete|concrete_powder|terracotta|ore|bricks|tiles|nylium|froglight|sandstone|copper|copper_bulb|(?<!enchanting_)table|pillar|deepslate|(?<!honey_)(?<!slime_)block)
    | (crimson|warped|stripped_crimson|stripped_warped)_stem | (polished_|smooth_)?(stone|granite|diorite|andesite|tuff|basalt|blackstone|quartz)
    | terracotta | bricks | cobblestone | mossy_cobblestone | deepslate | calcite | prismarine | dark_prismarine | sandstone | end_stone | obsidian | crying_obsidian | bedrock | netherrack
    | dirt | coarse_dirt | rooted_dirt | podzol | mycelium | mud | packed_mud | clay | gravel | sand | red_sand | soul_soil | packed_ice | blue_ice
    | bookshelf | chiseled_bookshelf | copper_bulb | jukebox | dispenser | dropper | observer | crafter | target | lodestone | tnt | beehive | bee_nest | soul_sand | sculk | infested_stone | infested_cobblestone | ancient_debris | gilded_blackstone | chiseled_polished_blackstone | chiseled_tuff | barrel | blast_furnace | furnace | smoker | loom | bamboo_mosaic | melon | pumpkin | carved_pumpkin | jack_o_lantern | glowstone | shroomlight | sea_lantern | redstone_lamp | sponge | wet_sponge | tinted_glass
)""", re.VERBOSE)
HIDDEN = "minecraft:light"   # shines without a lamp that one could see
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
    if plain.endswith("candle"):
        return 3 * int(given.get("candles", 1)) if given.get("lit") == "true" else 0
    if plain in ONLY_LIT:
        return ONLY_LIT[plain] if given.get("lit", "true" if plain.endswith("campfire") else "false") == "true" else 0
    if plain in OURS:
        full = {k: str(v) for k, v in OURS[plain]["default"].items()} | given
        return next((level for key, level in OURS[plain]["light"].items() if not key or full.get(key.partition("=")[0]) == key.partition("=")[2]), 0)
    return LAMPS.get(plain, 0)


@lru_cache(maxsize=None)
def _alike(state: str) -> str:
    """The block itself if the material table has it, else one from the table with the same shape; nothing if its name does not tell."""
    plain, bracket, rest = state.partition("[")
    shape = SHAPE.search(plain)
    stand_in = f"neutron:white_ceramic_{shape[0]}{bracket}{rest}" if shape else "neutron:white_ceramic" if plain in OURS.keys() - THIN - CLEAR and not plain.endswith(("_pane", "_panel")) or FULL.fullmatch(plain) else ""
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
    if _parts(state)[0] in CLEAR:
        return ""
    try:
        _, kin, s = read(_alike(state))
    except KeyError:
        return ""   # furniture and the like; `Light.unknown` names it
    if kin == "cube" or "double" in (s.get("type"), s.get("side")):
        return "cube"
    return kin if kin in SHAPED else ""


@lru_cache(maxsize=None)
def _shut(a: str, b: str, axis: int, way: int) -> bool:
    """Whether the sides of two neighbours, from `a` to `b`, together leave no gap."""
    sides = [patch(_alike(s), axis, side) for s, side in ((a, int(way > 0)), (b, int(way < 0))) if s and _family(s) in SHAPED]
    return bool(sides) and bool((sides[0] | sides[-1]).all())


def spread(cells: dict[Cell, str], room: Room) -> dict[Cell, int]:
    """Light level of every cell that light reaches in a room, with all lamps near enough to matter."""
    inside = lambda c: all(a - 15 <= v <= b + 15 for v, (a, b) in zip(c, room))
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
        return not state.partition("[")[0].endswith(("carpet", "_torch", "_door", "_sign", "_button", "pressure_plate"))
    return kin not in ("door", "line", "half_line", "chain")


def floors(cells: dict[Cell, str], room: Room) -> list[Cell]:
    """Free cells two high over a full, flat top. Stairs and low slabs are not counted."""
    flat = lambda s: _family(s) == "cube" or _parts(s)[0] in CLEAR or _family(s) in SHAPED and bool(patch(_alike(s), 2, 1).all())
    (x0, x1), (y0, y1), (z0, z1) = room
    return [(x, y, z) for x in range(x0, x1 + 1) for y in range(y0, y1 + 1) for z in range(z0, z1 + 1)
            if (under := cells.get((x, y, z - 1))) and flat(under) and not any((s := cells.get((x, y, z + k))) and _in_the_way(s) for k in (0, 1))]


@dataclass
class Light:
    """What was found on the floors of one room."""

    room: Room
    level: dict[Cell, int]   # by floor cell
    lamps: dict[str, int]    # how many of each kind stand in the room
    unknown: list[str]       # blocks of whom only is assumed that light passes them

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
        if not self.level:
            return "no floor in this room"
        v = sorted(self.level.values())
        out = [f"{len(v)} floor cells: darkest {v[0]}, middle {v[len(v) // 2]}, brightest {v[-1]}",
               f"  below {LOW}: {self.share(0, LOW - 1):.0%}   {LOW} to {GOOD - 1}: {self.share(LOW, GOOD - 1):.0%}   {GOOD} to {HIGH}: {self.share(GOOD, HIGH):.0%}   above {HIGH}: {self.share(HIGH + 1):.0%}",
               "  lamps: " + (", ".join(f"{n} {k}" for k, n in sorted(self.lamps.items(), key=lambda p: -p[1])) or "none")]
        out += ["  too dark at " + ", ".join(f"{c} ({self.level[c]})" for c in self.darkest())] if not self.ok else []
        out += ["  shape not known, taken as letting light pass: " + ", ".join(self.unknown)] if self.unknown else []
        return "\n".join(out)


def measure(blocks: Iterable[tuple[Cell, str]], room: Room, hidden: bool = True) -> Light:
    """Light on the floors of a room, given all blocks around it as cell and state; without `hidden`, only from lamps one can see."""
    cells = {c: s for c, s in blocks if hidden or _parts(s)[0] != HIDDEN}
    level = spread(cells, room)
    within = [s for c, s in cells.items() if all(a <= v <= b for v, (a, b) in zip(c, room))]
    lamps: dict[str, int] = {}
    unknown = set()
    for s in within:
        plain = _parts(s)[0]
        if shines(s):
            lamps[plain] = lamps.get(plain, 0) + 1
        if plain not in CLEAR and plain != HIDDEN and not _alike(s):
            unknown.add(plain)
    return Light(room, {c: level.get(c, 0) for c in floors(cells, room)}, lamps, sorted(unknown))
