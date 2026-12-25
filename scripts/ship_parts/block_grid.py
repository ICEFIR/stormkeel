"""Buildings as real block placements: one block per cell, each with its Minecraft or Create id.

Axes follow the ships: x to the right, y away from the viewer, z up. In game x is east, y is north.
Facing 0 looks along -y (south), 1 along +x (east), 2 along +y (north), 3 along -x (west). A stair
faces its low side.
"""
from __future__ import annotations

from collections import Counter
from collections.abc import Callable, Container
from functools import lru_cache
import re
from typing import NamedTuple

import numpy as np

from block_meshes import BLADE, FITTINGS, PIECES
import chains
from ship_parts.furniture import FURNITURE, SHUNNED, fills
from ship_parts import forge_windows
from ship_parts.block_mesh import BlockMesh
from ship_parts.dwarven_kit import Range, noise
from ship_parts.forge_lava import LOOKS, Look
from ship_parts.game_blocks import parse, real
from ship_parts.panes import pane_faces, pieces

SOUTH, EAST, NORTH, WEST = range(4)
STEP = ((0, -1), (1, 0), (0, 1), (-1, 0))
Cell = tuple[int, int, int]


class Kind(NamedTuple):
    """One building material: its tile in the palette and the block that stands for each shape."""

    tile: str
    cube: str = ""
    slab: str = ""
    stairs: str = ""
    wall: str = ""
    other: str = ""
    half: str = ""   # upright slab
    steep: str = ""    # slope two blocks high for one deep, in two pieces
    shallow: str = ""  # slope two blocks long for one high, in two pieces
    slope: str = ""    # slope of 45 degrees, whole in one block
    diagonal: str = ""  # thin sheet at 45 degrees from edge to edge
    wedge: str = ""    # upright, half a block seen from above: it smooths a wall that runs in steps
    upright: str = ""  # thin sheet, upright from corner to corner, where a wedge has its long side


def _family(tile: str, stem: str, cube: str = "") -> Kind:
    return Kind(tile, cube or f"{stem}s", f"{stem}_slab", f"{stem}_stairs", f"{stem}_wall")


def _forge_lava(look: Look) -> str:
    """Our own forge lava for each picture of it: a lake with its crust, the fire of a furnace, or a stream, which finds its lanes by itself."""
    crust = "blaze" if (look.sheet, look.hotter) == ("furnace", 2) else look.sheet
    return "neutron:forge_lava_stream[facing=?]" if look.axis else f"neutron:forge_lava[crust={crust}]"


KINDS: dict[str, Kind] = {
    "brick": _family("wall", "neutron:holdstone_brick"),  # our own taupe stone
    "worn": Kind("wall", "neutron:holdstone_bricks"),
    **{f"{look} {kind}": Kind(tile, f"neutron:{look}_{stone}") for look in ("firelit", "emberlit") for kind, tile, stone in (("ashlar", "rib", "holdstone"), ("brick", "wall", "holdstone_bricks"))},   # the same stone near a great fire
    "ashlar": _family("rib", "neutron:holdstone_brick", "neutron:holdstone"),
    "carved": Kind("rib", "neutron:holdstone_pillar"),
    "tile": _family("base", "create:cut_scoria", "create:cut_scoria"),
    "rock": _family("rock", "minecraft:cobbled_deepslate", "minecraft:cobbled_deepslate"),
    **{name: Kind(tile, f"neutron:{name}", f"neutron:{name}_slab", f"neutron:{name}_stairs", half=f"neutron:{name}_upright_slab", slope=f"neutron:{name}_slope", wedge=f"neutron:{name}_wedge")   # rough stone whose picture runs on over a whole wall
       for name, tile in (("hewn_stone", "rock"), ("dark_hewn_stone", "hull_lt"))},
    "rock_lt": _family("rock_lt", "minecraft:tuff", "minecraft:tuff"),
    "rock_dk": _family("rock_dk", "minecraft:blackstone", "minecraft:blackstone"),
    "slate": Kind("slate", "minecraft:dark_prismarine", "minecraft:dark_prismarine_slab", "minecraft:dark_prismarine_stairs"),
    "red": _family("red_roof", "minecraft:red_nether_brick"),
    "wall": _family("wall", "neutron:holdstone_brick"),
    "rib": _family("rib", "neutron:holdstone_brick", "neutron:holdstone"),
    "roof": _family("roof", "neutron:holdstone_brick"),
    "paving": Kind("wall", "neutron:holdstone"),
    "base": _family("base", "create:cut_scoria", "create:cut_scoria"),
    "gilt": Kind("gilt", "neutron:riveted_bronze", "neutron:riveted_bronze_slab", "neutron:riveted_bronze_stairs", "neutron:riveted_bronze_wall", half="neutron:riveted_bronze_upright_slab"),
    "shell": Kind("gilt", "neutron:riveted_bronze", "neutron:riveted_bronze_slab", "neutron:riveted_bronze_stairs", "neutron:riveted_bronze_wall", half="neutron:riveted_bronze_upright_slab"),  # the bright brass of a shell: no ship turns it dark, so that one can follow it from the store to the breech
    "gilt_dk": Kind("gilt_dk", "neutron:riveted_bronze"),
    "umber_riv": Kind("umber_riv", "neutron:riveted_umber_bronze", "neutron:riveted_umber_bronze_slab", "neutron:riveted_umber_bronze_stairs", half="neutron:riveted_umber_bronze_upright_slab"),
    "rust": Kind("rust", "create:weathered_iron_block"),
    "hull_lt": _family("hull_lt", "minecraft:deepslate_tile")._replace(half="neutron:deepslate_tile_upright_slab"),
    "shade": Kind("bore", "minecraft:blackstone"),
    "pane": Kind("window", "neutron:hearth_window"),
    "hearth": Kind("window", "neutron:hearth_window"),   # the same as a wall that shines: no room behind it turns it into glass
    "lantern_glass": Kind("window", "neutron:lantern_glass[facing=?]"),   # burns towards its facing, clear from the other side; a picture shows the back of its fire there
    "basalt": _family("basalt", "minecraft:polished_blackstone_brick"),
    "sea": Kind("basalt_dk", "minecraft:polished_deepslate", "minecraft:polished_deepslate_slab"),   # on maps
    "basalt_worn": Kind("basalt_lt", "minecraft:cracked_polished_blackstone_bricks"),
    "dark ceiling": Kind("basalt_dk", "minecraft:polished_deepslate"),   # calm from far away, where blackstone looks like a net
    "basalt_dk": _family("basalt_dk", "minecraft:blackstone", "minecraft:blackstone"),
    "banner": Kind("banner", "neutron:crimson_canvas", "neutron:crimson_canvas_slab", half="neutron:crimson_canvas_upright_slab"),
    "teal": Kind("teal", "neutron:teal_canvas", "neutron:teal_canvas_slab", half="neutron:teal_canvas_upright_slab"),
    "ochre": Kind("ochre", "neutron:ochre_canvas", "neutron:ochre_canvas_slab", half="neutron:ochre_canvas_upright_slab"),
    "brass": Kind("trim", "neutron:riveted_bronze", "neutron:riveted_bronze_slab", "neutron:riveted_bronze_stairs", "neutron:riveted_bronze_wall", half="neutron:riveted_bronze_upright_slab"),
    "casing": Kind("trim_dk", "neutron:bronze_trim", "neutron:bronze_trim_slab", "neutron:bronze_trim_stairs", half="neutron:bronze_trim_upright_slab"),
    "hoop": Kind("hoop", "neutron:riveted_bronze", "neutron:riveted_bronze_slab"),
    "hoop_dk": Kind("hoop_dk", "neutron:bronze_trim", "neutron:bronze_trim_slab"),
    "barrel": Kind("crate", "minecraft:barrel"),
    "iron": Kind("iron_plate", "neutron:riveted_iron", "neutron:riveted_iron_slab", "neutron:riveted_iron_stairs", "neutron:riveted_iron_wall", half="neutron:riveted_iron_upright_slab"),
    "black": Kind("iron_black", "neutron:blackened_iron", "neutron:blackened_iron_slab", half="neutron:blackened_iron_upright_slab"),   # the skin of old guns
    "iron_worn": Kind("iron_worn", "neutron:riveted_iron", "neutron:riveted_iron_slab", "neutron:riveted_iron_stairs", half="neutron:riveted_iron_upright_slab"),
    # Forged plates of the dwarves, four blocks long and two high, that run on through all their shapes.
    **{name: Kind(tile, f"neutron:{name}", f"neutron:{name}_slab", f"neutron:{name}_stairs", half=f"neutron:{name}_upright_slab", slope=f"neutron:{name}_slope", wedge=f"neutron:{name}_wedge") for name, tile in (("dark_iron", "iron_worn"), ("dark_bronze", "umber"))},
    "worn_iron": Kind("iron_plate", "neutron:worn_iron", "neutron:worn_iron_slab", slope="neutron:worn_iron_slope"),
    "old_bronze": Kind("umber_riv", "neutron:old_bronze", slope="neutron:old_bronze_slope"),
    "umber": Kind("umber", "neutron:umber_bronze", "neutron:umber_bronze_slab", "neutron:umber_bronze_stairs", half="neutron:umber_bronze_upright_slab"),   # dark bronze, so that window and fire are brighter than any metal
    "copper": Kind("trim_dk", "neutron:bronze_trim", "neutron:bronze_trim_slab", "neutron:bronze_trim_stairs"),  # pipes: the game's copper turns pink in evening light
    "plank": Kind("plank", "minecraft:spruce_planks", "minecraft:spruce_slab", "minecraft:spruce_stairs"),
    "timber": Kind("timber", "minecraft:spruce_planks", "minecraft:spruce_slab", "minecraft:spruce_stairs"),
    "window_back": Kind("ivory_hi", "minecraft:smooth_quartz"),   # the pale wall behind the amber glass of a window; a kind of its own, so that a room knows it from other quartz
    "glow": Kind("window", "minecraft:shroomlight"),
    "core": Kind("core", "minecraft:shroomlight"),
    "lava": Kind("lava", "minecraft:magma_block"),
    "deep_lava": Kind("lava", "neutron:deep_lava[level=0]"),   # the liquid: a source, a covered gutter, and a fall; in the game it runs by itself
    "deep_lava_gutter": Kind("lava", "neutron:deep_lava[level=1,run=1]"),
    "deep_lava_fall": Kind("lava", "neutron:deep_lava[level=8]"),
    **{name: Kind(name, _forge_lava(look)) for name, look in LOOKS.items()},
    "crack": Kind("crack", "neutron:ember_seam[facing=down]"),      # a dark plate with one glowing line along its foot
    "crack_up": Kind("crack", "neutron:ember_seam[facing=up]"),  # and along its head
    "crack_x": Kind("crack_x", "neutron:ember_seam[facing=?]"),  # the same block with its glowing foot towards its facing: the stern, for rings round an engine
    "ember": Kind("ember", "neutron:ember_line[glow=dull]"),
    "honey": Kind("honey", "neutron:honeyglass"),
    # Windings of an electric gun at rest. The barrel lies across their facing, so along x until they are turned. They look out to one side, up or, on a plate that fills the rest of the block, down.
    "coil": Kind("coil", other="neutron:gun_coil_half[facing=?,along=?,glow=0]"), "coil_up": Kind("coil", other="neutron:gun_coil_half[facing=up,along=?,glow=0]"),
    "coil_down": Kind("coil", other="neutron:gun_coil[facing=down,along=?,glow=0]"),
    "clearglass": Kind("clearglass", "neutron:clearglass", upright="neutron:clearglass_upright_diagonal"),   # where one has to see what happens outside
    "amberglass": Kind("amberglass", "neutron:amberglass", other="neutron:amberglass_pane"),   # window glass; one frame runs round a whole window
    "cyan": Kind("cyan", "neutron:quenchglass[axis=?]"),
    "heat_glass": Kind("amberglass", "neutron:heat_glass[axis=?]"),   # before a forge; one looks through it along its facing, and its panes and bars follow from the blocks beside it
    "kindled_glass": Kind("window", "neutron:kindled_heat_glass[axis=?]"),   # the same with an amber sheet in it, for windows with nothing behind
    "heat_glass_floor": Kind("amberglass", "neutron:heat_glass_floor[axis=?]"),   # lies in a floor; its strips run along its facing
    "heat_glass_lid": Kind("amberglass", "neutron:heat_glass_lid[axis=?,riser=none]"),   # on a gutter of deep lava, in the cell above it, cut like the floor
    "heat_glass_lid_riser": Kind("amberglass", "neutron:heat_glass_lid[axis=?,riser=?]"),   # on a stair: it faces down the stair, and the pane stands at its back, before the lava that falls there
    "heat_glass_riser": Kind("amberglass", "neutron:heat_glass_riser[facing=?]"),   # that pane alone, in the cell before the lava; it faces away from it
    "heat_glass_pipe": Kind("amberglass", "neutron:heat_glass_pipe[filled=true,ring=false]"),   # upright, with deep lava in it
    "heat_glass_pipe_ring": Kind("amberglass", "neutron:heat_glass_pipe[filled=true,ring=true]"),   # with a ring at its foot
    "forge_frame": Kind("iron_dk", "neutron:forge_frame[axis=?]"),   # round both; it turns to the glass by itself
    "seam": Kind("seam", "neutron:ember_line[glow=lit]"),
    "flame rune": Kind("iron_dk", "neutron:rune_plate[orientation=?,sign=flame,lit=true]"),   # a framed lamp for a wall or a post; only its facing side glows
    "sign": Kind("sign", "neutron:ember_line[glow=dark]"),   # a great rune at rest, and in use
    "sign_lit": Kind("sign_lit", "neutron:ember_line[glow=lit]"),
    "bars": Kind("iron_dk", other="create:andesite_bars"),
    "joist": Kind("oak_dk", "minecraft:dark_oak_planks", "minecraft:dark_oak_slab", "minecraft:dark_oak_stairs"),
    "fence": Kind("oak_dk", other="minecraft:dark_oak_fence"),
    "grate": Kind("iron_dk", other="neutron:riveted_iron_trapdoor"), "iron_board": Kind("iron_dk", other="neutron:riveted_iron_trapdoor"),
    "door": Kind("timber", other="minecraft:spruce_door"),
    "door_dk": Kind("oak_dk", other="minecraft:dark_oak_door"),
    "shutter": Kind("timber", other="minecraft:spruce_trapdoor"),
    "lantern": Kind("lamp", other="minecraft:lantern"),
    "chain": Kind("chain", other="minecraft:chain"),
    "dark_iron_chain": Kind("iron_dk", other="neutron:dark_iron_chain"),
    "dark_iron_lamp": Kind("window", "neutron:dark_iron_lamp"),   # flush in piers and floors
    "dark_iron_lamp_chain": Kind("iron_dk", other="neutron:dark_iron_lamp_chain"),
    "studded_steel_chain": Kind("iron_dk", other="neutron:studded_steel_chain"),
    "ladder": Kind("timber", other="minecraft:ladder[facing=?]"),   # it looks away from the wall it hangs on, and so do ours
    "iron_ladder": Kind("iron_dk", other="neutron:dark_iron_ladder[facing=?]"),
    "pearl_ladder": Kind("ivory_hi", other="neutron:pearl_ladder[facing=?]"),
}


_WHITE, _DUSK, _GOLD, _CRYSTAL = (f"neutron:{name}" for name in ("white_ceramic", "dusk_plate", "gold_trim", "crystal_panel"))
_PEARL = "neutron:pearl"
_CLEAR = "neutron:faeglass"
_PANE, _LAMP = Kind("sapphire", _CRYSTAL, f"{_CRYSTAL}_slab", half=f"{_CRYSTAL}_upright_slab"), Kind("lamp", "neutron:blossom_lamp")
PONDS = {f"pond_{look}": look for look in ("plain", "faint", "glimmer", "bright", "gold")}   # still water, and how much light lies on it: drawn as cubes, but nothing stands on it or holds to it
ILORA_KINDS: dict[str, Kind] = {  # the fae fleet
    "white": Kind("ivory", _WHITE, f"{_WHITE}_slab", f"{_WHITE}_stairs", f"{_WHITE}_wall", half=f"{_WHITE}_upright_slab", steep=f"{_WHITE}_steep_slope", shallow=f"{_WHITE}_shallow_slope"),
    "water": Kind("cyan", other="minecraft:water"),
    "pearl": Kind("ivory_hi", _PEARL, f"{_PEARL}_slab", f"{_PEARL}_stairs", half=f"{_PEARL}_upright_slab"),
    "court ivory": Kind("ivory", "neutron:court_ivory", "neutron:court_ivory_slab", "neutron:court_ivory_stairs", half="neutron:court_ivory_upright_slab"),   # veined, for the libraries
    "pale ivory": Kind("ivory", "neutron:pale_ivory"),   # for ceilings
    "fae door": Kind("ivory", other="neutron:fae_door"),
    "railing": Kind("ivory_hi", wall="neutron:pearl_railing"),
    "pearl tiles": Kind("ivory_hi", "neutron:pearl_tiles", "neutron:pearl_tiles_slab", "neutron:pearl_tiles_stairs"),   # grey, for floors
    "quartz": Kind("ivory_hi", "minecraft:smooth_quartz", "minecraft:smooth_quartz_slab", "minecraft:smooth_quartz_stairs"),
    "dusk": Kind("slate_rib", "neutron:dusk_rib", "neutron:dusk_rib_slab", "neutron:dusk_rib_stairs", half="neutron:dusk_rib_upright_slab", steep="neutron:dusk_rib_steep_slope"),
    "night": Kind("gunmetal", _DUSK, f"{_DUSK}_slab", f"{_DUSK}_stairs", half=f"{_DUSK}_upright_slab", steep=f"{_DUSK}_steep_slope"),
    "midnight": Kind("gunmetal", "neutron:midnight_plate"),
    "gold": Kind("gold", _GOLD, f"{_GOLD}_slab", f"{_GOLD}_stairs", half=f"{_GOLD}_upright_slab"),
    "inlay": Kind("crimson", "neutron:vermilion_inlay", "neutron:vermilion_inlay_slab"),
    # Everything that shines is named by its job, so that each job can get a block of its own.
    "window": _PANE, "window_lamp": _LAMP,
    **{f"pane_{c}": Kind(tile, f"neutron:gallery_window[lights={c}]", steep=f"neutron:gallery_window_steep_slope[lights={c}]")  # dark, with two small lights
       for c, tile in (("white", "lamp"), ("blue", "sapphire"), ("amber", "gilt"))},
    "veil": Kind("window", "neutron:veilglass[east=?,north=?,south=?,west=?]"),   # its outer side is its facing, and with `top` also the next one round: blue from there, and nothing at all from within
    "faeglass": Kind("lamp", _CLEAR, other=f"{_CLEAR}_pane", steep=f"{_CLEAR}_steep_slope", shallow=f"{_CLEAR}_shallow_slope", diagonal=f"{_CLEAR}_diagonal"),   # clear; one edge runs round a whole window
    "channel": _PANE,  # carries energy; never a window
    "focus": _PANE,  # glows softly at rest, dimmer than the conduit that leads to it
    "pearl_chain": Kind("ivory_hi", other="neutron:pearl_chain"),       # for work and loads
    "crystal_chain": Kind("sapphire_hot", other="neutron:crystal_chain"),   # for halls, lamps and gardens
    "cut_crystal": Kind("sapphire_hot", other="neutron:cut_crystal"),
    **{f"blade_{part}{end}": Kind("sapphire_hot", other=f"neutron:crystal_blade[facing=?,part={part},turned={str(bool(end)).lower()}]") for part in BLADE for end in ("", "_turned")},   # leans to its facing, or to an eighth of a turn right of it
    **{f"{name[6:]}_{piece}{end}": Kind("ivory_hi", other=f"neutron:{name}[facing=?,mirrored={str(bool(end)).lower()},piece={piece}]") for name in PIECES for piece in range(len(PIECES[name])) for end in ("", "_mirrored")},   # rim, steps and foot, by `block_meshes.round_states`
    **{f"spire_{part}": Kind("ivory", other=f"neutron:crystal_spire[part={part}]") for part in ("base", "shaft", "tip")},
    **{f"hinge_{part}": Kind("gold", other=f"neutron:petal_hinge[axis=?,part={part}]") for part in ("axle", "drum")},
    **{name: Kind("sapphire", f"neutron:still_water[axis=?,look={look}]") for name, look in PONDS.items()},
    "collector": _PANE, "collector_lamp": _LAMP,
    "drive": _PANE, "drive_lamp": _LAMP,
}


LANTERNS = ("lantern", "brass_lantern")   # stand on a block or hang from one
LINES = ("neutron:crystal_conduit", "neutron:crystal_conduit_half", "neutron:vermilion_line", "neutron:gold_line", "neutron:gold_hairline", "neutron:light_band", "neutron:light_band_half", "neutron:blue_light_band", "neutron:blue_light_band_half", "neutron:bare_blue_light_band", "neutron:wide_blue_light_band")  # thin lines on a surface, see `lines`
# Small models with a form of their own, by the block and the part `block_meshes` draws. They stand, or hang when `top`; a hinge lies along its facing.
FITTED = {"cut_crystal": ("cut_crystal", ""), **{f"spire_{part}": ("crystal_spire", part) for part in ("base", "shaft", "tip")}, **{f"hinge_{part}": ("petal_hinge", part) for part in ("axle", "drum")}}
BLADES = {f"blade_{key}": key for key in FITTINGS["crystal_blade"]}   # by the piece that is drawn
ROUNDS = {f"{name[6:]}_{key}": (name, key) for name in PIECES for key in FITTINGS[name]}
PAINT = {"clear": "sapphire_hot", "white": "ivory", "pearl": "ivory_hi", "floor": "ivory_hi", "gold": "gold", "crystal": "sapphire_hot", "heart": "lamp"}   # what the palette calls their materials


def used_ids() -> set[str]:
    """Every block our builds may place, whichever parts of them are loaded."""
    from ship_parts.solaric_kit import THINGS   # adds the kinds of the harbour
    return {*LINES, *FURNITURE} | {f"minecraft:{name}" if ":" not in name else name for name in THINGS} | {name.partition("[")[0] for k in KINDS.values() for name in k[1:] if name}


class Block(NamedTuple):
    kind: str
    shape: str = "cube"   # cube, slab, half (upright slab, open towards its facing), stairs, corner, steep, shallow, slope, diagonal, wedge (full height, with walls on its facing and on the next side clockwise), half_wedge, wall, or the kind's own form ("own")
    facing: int = SOUTH
    top: bool = False     # upper half: raised slab, upside-down stair, hanging lantern, upper door, upper piece of a slope
    flipped: bool = False  # mirrored: what its state calls left is right, and the other way round. Only on blocks that know the difference

    @property
    def id(self) -> str:
        k = KINDS[self.kind]
        name = {"cube": k.cube, "slab": k.slab, "half": k.half, "stairs": k.stairs, "corner": k.stairs, "steep": k.steep, "shallow": k.shallow, "slope": k.slope, "diagonal": k.diagonal, "wedge": k.wedge, "half_wedge": k.wedge, "upright": k.upright, "wall": k.wall, "own": k.other}[self.shape]
        if not name:
            raise KeyError(f"no {self.shape} of {self.kind}")
        return name


def has(kind: str, shape: str) -> bool:
    """Whether a material has a block of that shape."""
    try:
        return bool(Block(kind, shape).id)
    except KeyError:
        return False


def reaches(b: Block) -> str:
    """How a thin block joins its neighbours: `fence`, `pane` for panes and bars, or nothing."""
    if b.shape != "own":
        return ""
    name = b.id.partition("[")[0]
    return "fence" if name.endswith("_fence") else "pane" if name.endswith(("_pane", "_bars")) else ""


def _thin(b: Block) -> bool:
    """Whether a block is a thin pane of glass."""
    return b.shape == "own" and b.id.partition("[")[0].endswith("_pane")


def _whole(b: Block) -> bool:
    return b.shape == "cube" and b.kind not in PONDS and b.kind not in HOLLOW and not b.kind.startswith("deep_lava")


HOLLOW = {k for k in KINDS if k.startswith(("heat_glass_lid", "heat_glass_riser", "heat_glass_pipe"))}   # thin glass on running lava: drawn as cubes, but they fill no cell and nothing holds to them
CLEAR = HOLLOW | {"amberglass", "clearglass", "faeglass", "veil", "heat_glass", "heat_glass_floor"}   # whole blocks one sees through: what stands behind them is drawn
AIR = Block("air", "none")   # a cell that was emptied on purpose: no cube, so nothing takes it for a block to stand on


class Overlap(ValueError):
    """Two parts claim the same cell or the same name and nobody said that one may."""


def once(table: dict, name: str, value: object) -> None:
    """Enter something under a name that must not be taken yet."""
    if name in table:
        raise Overlap(f"{name} is already there")
    table[name] = value


for _name, _kind in ILORA_KINDS.items():
    once(KINDS, _name, _kind)


def join(parts: dict[str, "Blocks"], over: dict[str, set[str]] | None = None) -> "Blocks":
    """Put parts together in order. A part takes or cuts a filled cell only from parts named for it in `over`."""
    g, owner = Blocks(), {}
    for name, part in parts.items():
        allowed = (over or {}).get(name, set())
        if any(owner[cell] not in allowed for cell in owner.keys() & part.cells.keys()):
            first = next(cell for cell in part.cells if cell in owner and owner[cell] not in allowed)
            raise Overlap(f"{name} would take the cell {tuple(map(int, first))} of {owner[first]}")
        g.place(part, over=True)
        owner.update(dict.fromkeys(part.cells, name))
        for cell in [cell for cell, b in part.cells.items() if b is AIR]:
            del owner[cell]
    return g


def floating(g: "Blocks") -> set[Cell]:
    """Cells with no chain of neighbours to the largest connected piece."""
    left = {c for c, b in g.cells.items() if b is not AIR}
    groups = []
    while left:
        stack = [left.pop()]
        group = set(stack)
        while stack:
            x, y, z = stack.pop()
            for c in ((x + 1, y, z), (x - 1, y, z), (x, y + 1, z), (x, y - 1, z), (x, y, z + 1), (x, y, z - 1)):
                if c in left:
                    left.remove(c)
                    group.add(c)
                    stack.append(c)
        groups.append(group)
    return set().union(*sorted(groups, key=len)[:-1])


class Blocks:
    """Placements by cell. Air is kept, so a module can open a wall it is placed into.

    `put` and `fill` draw within one module, stroke over stroke. Modules come together only through `place`."""

    def __init__(self) -> None:
        self.cells: dict[Cell, Block] = {}

    def put(self, x: int, y: int, z: int, kind: str, shape: str = "cube", facing: int | None = None, top: bool = False) -> None:
        """One block, facing south unless told otherwise. A stream has to be told: nobody sees a forgotten direction in the numbers."""
        if facing is None and kind in LOOKS and LOOKS[kind].axis:
            raise ValueError(f"the {kind} at {(x, y, z)} does not say which way it flows")
        self.cells[x, y, z] = AIR if kind == "air" else Block(kind, shape, SOUTH if facing is None else facing, top)

    def fill(self, x: Range, y: Range, z: Range, kind: str, shape: str = "cube", facing: int | None = None, top: bool = False) -> None:
        for i in range(*x):
            for j in range(*y):
                for k in range(*z):
                    self.put(i, j, k, kind, shape, facing, top)

    def masonry(self, x: Range, y: Range, z: Range, seed: int = 0) -> None:
        """Holdstone brickwork with a few worn, dressed and dark stones."""
        for i in range(*x):
            for j in range(*y):
                for k in range(*z):
                    n = noise(i, j, k, seed)
                    self.put(i, j, k, "brick" if n < 0.80 else "worn" if n < 0.90 else "ashlar" if n < 0.96 else "tile")

    def place(self, other: "Blocks", at: Cell = (0, 0, 0), turns: int = 0, over: bool = False) -> None:
        """Add a module, turned `turns` quarters to the left about its own origin.

        It is refused where it would take or cut a filled cell, unless it is laid `over` what is there."""
        (ax, ay, az), cells, turned = at, self.cells, {}
        turns %= 4
        if over and not (turns or ax or ay or az) and {b.facing for b in other.cells.values()} <= {0, 1, 2, 3}:
            cells.update(other.cells)
            return
        for (x, y, z), b in other.cells.items():
            if turns:
                x, y = (-y - 1, x) if turns == 1 else (-x - 1, -y - 1) if turns == 2 else (y, -x - 1)
            cell = x + ax, y + ay, z + az
            if not over and cells.get(cell, AIR) is not AIR:
                raise Overlap(f"a {b.kind} block would take the cell {tuple(map(int, cell))} of a {cells[cell].kind} block")
            if b is not AIR and (turns or not 0 <= b.facing < 4):
                if (new := turned.get(id(b))) is None:  # `other` keeps the block, so its id stays its own
                    new = turned[id(b)] = b._replace(facing=(b.facing + turns) % 4)
                b = new
            cells[cell] = b

    def mirrored(self) -> "Blocks":
        """The same build on the other side of the plane y = 0."""
        g, flip, corner, seen = Blocks(), (NORTH, EAST, SOUTH, WEST), (EAST, SOUTH, WEST, NORTH), {}  # a corner is low on two sides
        other = {"corner": corner, "wedge": (WEST, NORTH, EAST, SOUTH), "half_wedge": (WEST, NORTH, EAST, SOUTH), "upright": (WEST, NORTH, EAST, SOUTH)}   # a wedge has two walls, and is named by one
        for (x, y, z), b in self.cells.items():
            if b is not AIR:
                if (new := seen.get(b)) is None:
                    new = seen[b] = b._replace(facing=(corner if b.kind == "veil" and b.top else other.get(b.shape, flip))[b.facing], flipped=b.flipped != _handed(b.id))
                b = new
            g.cells[x, -y - 1, z] = b
        return g

    def upended(self) -> "Blocks":
        """The same build on the other side of the plane z = 0, for shapes that have an upper and a lower form or need none."""
        g = Blocks()
        for (x, y, z), b in self.cells.items():
            if b is AIR:
                g.cells[x, y, -z - 1] = b
                continue
            if "facing=down" in b.id or "facing=up" in b.id:
                raise ValueError(f"{b.id} has no form upside down")
            fitted = b.shape == "own" and b.kind in FITTED
            if not fitted and b.shape not in ("cube", "half", "slab", "stairs", "corner", "slope", "wedge", "half_wedge", "upright"):
                raise ValueError(f"a {b.shape} of {b.kind} has no form upside down")
            g.cells[x, y, -z - 1] = b._replace(top=not b.top) if fitted or b.shape in ("slab", "stairs", "corner", "slope", "half_wedge") else b
        return g

    def states(self) -> dict[Cell, str]:
        """Every placed block as written in a command, with the state that looks the way it is drawn.

        Refused when the game has no such block or state."""
        windows = self._windows()   # each once, not anew for every block of it
        return {c: real(_state(b, windows.get(c, {}) if b.kind in PANES or b.kind in ("forge_frame", *LYING) else self.links(c))) for c, b in self.cells.items() if b is not AIR}

    def solid(self, cell: Cell) -> bool:
        """Whether a whole block stands there; a pond is none."""
        return _whole(self.cells.get(cell, AIR))

    def bears(self, cell: Cell, below: bool = False) -> bool:
        """Whether a block has a whole face on top, or `below`, on which something can stand or from which it can hang."""
        b = self.cells.get(cell, AIR)
        return self.solid(cell) or b.shape in ("slab", "stairs", "corner") and b.top != below

    def ids(self) -> Counter:
        """Weight of the build: how many of each block it takes. A door fills two cells and counts as two."""
        return Counter(real(b.id.partition("[")[0] if "?" in b.id else b.id) for b in self.cells.values() if b is not AIR)

    def weight(self) -> int:
        return sum(self.ids().values())

    # --- Drawing ----------------------------------------------------------------------------------

    def mesh(self, exact: bool = False, clear: Container[str] = ()) -> BlockMesh:
        """Visible faces of the cubes, and the vanilla outline of every other shape. Only what the game has is drawn.

        Faces are grouped by the tile of their kind or, when `exact`, by the block and state that stands there. Behind the states in
        `clear` one sees what is there: only a neighbor of the same state goes without its face."""
        states = self.states()
        m = BlockMesh()
        m.made = list(states.values())
        faces: dict[str, list[np.ndarray]] = {}
        cubes: dict[str, list[Cell]] = {}
        for cell, b in self.cells.items():
            if b is AIR:
                continue
            if b.shape == "cube":
                key = states[cell] if exact else KINDS[b.kind].tile
                cubes.setdefault(key, []).append(cell)
                for step, corners in _FACES:
                    beside = (cell[0] + step[0], cell[1] + step[1], cell[2] + step[2])
                    if (self._at(beside).shape != "cube" or states[beside] in clear and states[beside] != states[cell]
                            or self.cells[beside].kind in CLEAR and b.kind not in CLEAR):
                        faces.setdefault(key, []).append(corners + cell)
            elif b.kind in FITTED:
                _fitting(m, b, cell, states[cell] if exact else "")
            elif b.kind in BLADES:
                _blade(m, b, cell, states[cell] if exact else "")
            elif b.kind in ROUNDS:
                _round(m, b, cell, states[cell] if exact else "")
            elif b.shape in ("wedge", "half_wedge"):
                low, high = (0, 1) if b.shape == "wedge" else (0.5, 1) if b.top else (0, 0.5)
                m.prism([(x + cell[0], y + cell[1]) for x, y in _wedge(b.facing)], (cell[2] + low, cell[2] + high), states[cell] if exact else KINDS[b.kind].tile)
            elif b.shape == "upright":
                m.prism([(x + cell[0], y + cell[1]) for x, y in _sheet(b.facing)], (cell[2], cell[2] + 1), states[cell] if exact else KINDS[b.kind].tile)
            elif b.shape in SLOPES:
                m.loft(_slope(b) + cell, (1, 2) if b.facing % 2 == 0 else (0, 2), states[cell] if exact else KINDS[b.kind].tile)
            elif _thin(b):
                seen = pane_faces(self.links(cell), *(self.links(c) if self._at(c)[:2] == b[:2] else None for c in ((*cell[:2], cell[2] + 1), (*cell[:2], cell[2] - 1))))
                m.blocks(np.stack(list(pieces(self.links(cell)).values())) + cell, np.array([f.corners for f in seen]) + cell, states[cell] if exact else KINDS[b.kind].tile)
            else:
                for (x, y, z), tile in _outline(b, self.links(cell)):
                    m.box(*((lo + c, hi + c) for (lo, hi), c in zip((x, y, z), cell)), states[cell] if exact else tile)
        for tile, cells in cubes.items():  # every cube has its matter, also where no face of it is seen
            low = np.array(cells, float)
            m.blocks(np.stack([low, low + 1], 1), np.array(faces.get(tile, [])), tile)
        return m

    # --- How the game joins neighbours -------------------------------------------------------------

    def links(self, cell: Cell) -> dict[str, str]:
        """What the game itself decides for a block from its neighbours: arms of walls, fences and bars, corners of stairs."""
        b = self._at(cell)
        if b.kind in PANES or b.kind in ("forge_frame", *LYING):
            return self._windows().get(cell, {})
        if b.kind in PIPES:
            return {way: str(self._at((cell[0], cell[1], cell[2] + up)).kind in PIPES).lower() for way, up in (("up", 1), ("down", -1))}
        if b.shape == "stairs":
            return {"shape": self._bend(cell, b)}
        if b.shape == "corner":   # a corner that was asked for
            return {"shape": "outer_left"}
        if b.shape != "wall" and not reaches(b):
            return {}
        arms = [f for f in range(4) if self._holds(cell, b, f)]
        if b.shape != "wall":
            return {COMPASS[f]: "true" for f in arms}
        above = (cell[0], cell[1], cell[2] + 1)
        over = self._at(above)
        joins = self.links(above) if over.shape == "wall" or reaches(over) else {}   # asked once: twice for each block of a high wall would double with every course
        out = {COMPASS[f]: "tall" if self._covers(over, f, joins) else "low" for f in arms}
        n, e, w, so = ((NORTH in arms), (EAST in arms), (WEST in arms), (SOUTH in arms))
        if over.shape == "wall" and joins["up"] == "true" or not arms or n != so or e != w:
            up = True
        elif any(all(out.get(COMPASS[f]) == "tall" for f in pair) for pair in ((NORTH, SOUTH), (EAST, WEST))):
            up = False
        else:
            up = self._covers(over, None, joins)
        return out | {"up": "true" if up else "false"}

    def _windows(self) -> dict[Cell, dict[str, str]]:
        """What the state of heat glass and of the frames round it says, by the rule in `forge_windows`, as when a player lays the window."""
        walls: dict[tuple[bool, int], dict[forge_windows.At, Cell]] = {}
        for (x, y, z), b in self.cells.items():
            if b.kind in PANES or b.kind == "forge_frame":   # as seen from the front of its wall: to the right is east, or south where one looks from west to east
                side = b.facing in (EAST, WEST)
                walls.setdefault((side, x if side else y), {})[-y if side else x, -z] = (x, y, z)
        out: dict[Cell, dict[str, str]] = {}
        floors: dict[tuple[bool, bool, int], dict[forge_windows.At, Cell]] = {}
        for (x, y, z), b in self.cells.items():
            if b.kind in LYING:   # along its strips, and to the other side: east and south in the game
                east = b.facing in (EAST, WEST)
                floors.setdefault((east, b.kind != "heat_glass_floor", z), {})[(x, -y) if east else (-y, x)] = (x, y, z)
        for (east, *_), glass in floors.items():
            names = ("west", "east", "north", "south") if east else ("north", "south", "west", "east")
            while (left := glass.keys() - {at for at, cell in glass.items() if cell in out}):
                for at, sides in forge_windows.floor(forge_windows.opening(min(left), glass.__contains__)).items():
                    out[glass[at]] = {k: str(v).lower() for k, v in zip(names, sides)}
        for wall in walls.values():
            kind = {at: self.cells[cell].kind for at, cell in wall.items()}
            panes, beams = forge_windows.lay({at: k for at, k in kind.items() if k in PANES}, {at for at, k in kind.items() if k not in PANES})
            out |= {wall[at]: {k: str(v).lower() for k, v in pane._asdict().items()} for at, pane in panes.items()}
            out |= {wall[at]: {"opening": side, "plate": plate} for at, (side, plate) in beams.items()}
        return out

    def _at(self, cell: Cell) -> Block:
        return self.cells.get(cell, AIR)

    def _beside(self, cell: Cell, f: int) -> Cell:
        return cell[0] + STEP[f % 4][0], cell[1] + STEP[f % 4][1], cell[2]

    def _bend(self, cell: Cell, b: Block) -> str:
        """Shape of a stair, by the same rule as the game. Its high side is opposite to `facing`."""
        def steps(c: Cell) -> Block | None:
            n = self._at(c)
            return n if n.shape in ("stairs", "corner") and n.top == b.top else None

        def free(f: int) -> bool:
            n = steps(self._beside(cell, f))
            return n is None or n.facing != b.facing

        for side, bend in ((b.facing + 2, "outer"), (b.facing, "inner")):
            n = steps(self._beside(cell, side))
            if n and (n.facing - b.facing) % 2 and free(n.facing if bend == "outer" else n.facing + 2):
                return f"{bend}_{'left' if (n.facing - b.facing) % 4 == 1 else 'right'}"
        return "straight"

    def _holds(self, cell: Cell, b: Block, f: int) -> bool:
        """Whether a wall, fence or bar reaches out to its neighbour on side f."""
        at = self._beside(cell, f)
        n = self._at(at)
        if reaches(b) == "fence":
            return reaches(n) == "fence" or self._sturdy(at, f + 2)
        return n.shape == "wall" or reaches(n) == "pane" or self._sturdy(at, f + 2)

    def _sturdy(self, cell: Cell, f: int) -> bool:
        """Whether side f of a block is a full face."""
        b = self._at(cell)
        if b is AIR or b.shape in ("slab", "wall") or b.id in SHUNNED:
            return False
        back = (b.facing + 2 - f) % 4
        if b.shape in ("stairs", "corner"):
            bend = self.links(cell)["shape"]
            return not bend.startswith("outer") and back == 0 or bend == "inner_left" and back == 3 or bend == "inner_right" and back == 1
        if b.shape in ("half", "slope"):
            return back == 0
        if b.shape in ("wedge", "half_wedge"):   # both of its walls, if they have their full height
            return b.shape == "wedge" and f % 4 in (b.facing, (b.facing - 1) % 4)
        return _whole(b) or b.kind in PIPES or b.kind in (*DOORS, "shutter") and back == 0

    def firm(self, cell: Cell, f: int) -> bool:
        """Whether something can be fixed to side f of a block: it fills part of that side, joined to its neighbours as it is. Lava holds nothing."""
        b = self._at(cell)
        if b is AIR or b.kind in LOOKS or b.kind in PONDS or b.kind in HOLLOW or b.kind.startswith("deep_lava") or b.shape in ("diagonal", "upright"):
            return False
        if b.shape == "cube":
            return True
        if b.shape in ("wedge", "half_wedge"):
            return f % 4 in (b.facing, (b.facing - 1) % 4)
        dx, dy = STEP[f % 4]
        axis, edge = (0, dx) if dx else (1, dy)
        if b.shape in SLOPES:
            on = _slope(b).reshape(-1, 3)
            on = on[np.abs(on[:, axis] - max(edge, 0)) < 1e-6]
            return len(on) > 2 and bool(np.ptp(on[:, 2]) > 0)
        return any(abs(box[axis][edge > 0] - max(edge, 0)) < 1e-6 for box, _ in _outline(b, self.links(cell)))

    @staticmethod
    def _covers(b: Block, f: int | None, joins: dict[str, str]) -> bool:
        """Whether the block above a wall, with its own `joins`, rests on the wall's arm on side f, or on its post."""
        if b is AIR:
            return False
        if b.shape in ("cube", "slab", "stairs", "corner"):
            return _whole(b) or b.kind in LYING or b.shape != "cube" and not b.top
        if b.shape == "slope":   # the lowest of its four steps ends short of its open side
            return not b.top and f != b.facing
        if b.shape == "wall" or reaches(b):
            return f is None or COMPASS[f] in joins
        return f is None and ((b.kind == "chain" or b.kind in chains.WIDTH) or b.kind in LANTERNS and not b.top)


DOORS = tuple(k for k, v in KINDS.items() if v.other.endswith("_door"))   # two halves of one leaf
PANES = ("heat_glass", "kindled_glass")
LYING = tuple(k for k in KINDS if k.startswith(("heat_glass_floor", "heat_glass_lid")))
PIPES = ("heat_glass_pipe", "heat_glass_pipe_ring")


COMPASS = ("south", "east", "north", "west")  # game names of SOUTH, EAST, NORTH and WEST


# A block id may leave a property open, as in `minecraft:barrel[facing=?]`; these fill it from how the block is placed.
_OPEN = {"facing": lambda b: COMPASS[b.facing], "axis": lambda b: "x" if b.facing in (EAST, WEST) else "z", "half": lambda b: "top" if b.top else "bottom",
         "orientation": lambda b: COMPASS[b.facing] + "_up", "riser": lambda b: COMPASS[(b.facing + 2) % 4], "hanging": lambda b: str(b.top).lower(), "rotation": lambda b: str((0, 12, 8, 4)[b.facing]),
         "along": lambda b: "z" if b.facing in (EAST, WEST) else "x"}
_OPEN |= {side: lambda b, n=n: str(n == b.facing or b.top and n == (b.facing + 1) % 4).lower() for n, side in enumerate(COMPASS)}   # the outer sides of a pane


_HANDED = re.compile(r"=((?:inner_|outer_)?)(left|right)\b")   # a hinge, a half of a double chest, a corner of stairs
CREST = 4   # blocks along each side of the cog of a gun
_PIECE = re.compile(r"\bpart=(\d+)\b")   # a piece of something square, counted row by row from the upper left one
_OTHER = {"left": "right", "right": "left"}


def _is_door(name: str) -> bool:
    """A trapdoor is none: it has no hinge to choose."""
    return name.partition("[")[0].endswith("_door")


@lru_cache(maxsize=None)
def _handed(name: str) -> bool:
    """Whether a block looks different in a mirror in a way its direction does not tell."""
    return _is_door(name) or bool(_HANDED.search(name) or _PIECE.search(name)) or "turned=true" in name or "mirrored=" in name


def written(name: str) -> list[str]:
    """A block id with its open places filled in every way a placement can fill them."""
    plain, state = parse(name)
    ways = {tuple(f"{k}={_OPEN[k](Block('', facing=f, top=top)) if v == '?' else v}" for k, v in state.items()) for f in range(4) for top in (False, True)}
    return sorted(f"{plain}[{','.join(way)}]" if way else plain for way in ways)


def _state(b: Block, links: dict[str, str]) -> str:
    """Id and state of a block. The game has x east, z up as its y, and -y as its south."""
    plain, s = parse(b.id)
    s |= links
    if b.shape == "slab":
        s["type"] = "top" if b.top else "bottom"
    elif b.shape == "half":
        s["side"] = COMPASS[(b.facing + 2) % 4]
    elif b.shape in ("stairs", "corner"):  # the game names the high side
        s |= {"facing": COMPASS[(b.facing + 2) % 4], "half": "top" if b.top else "bottom"}
    elif b.shape == "slope":
        s |= {"facing": COMPASS[(b.facing + 2) % 4], "half": "top" if b.top else "bottom"}
    elif b.shape in ("wedge", "half_wedge"):
        s |= {"facing": COMPASS[b.facing], "half": "full" if b.shape == "wedge" else "upper" if b.top else "lower"}
    elif b.shape == "upright":
        s["facing"] = COMPASS[b.facing]
    elif b.shape in SLOPES:  # named by its high side too
        s |= {"facing": COMPASS[(b.facing + 2) % 4]} | ({"half": "upper" if b.top else "lower"} if b.shape != "diagonal" else {})
    elif b.kind in FITTED and "axis" not in s:
        s["facing"] = "down" if b.top else "up"
    elif b.kind in DOORS:
        s |= {"facing": COMPASS[b.facing], "half": "upper" if b.top else "lower"}
    elif b.kind == "shutter":
        s |= {"facing": COMPASS[b.facing], "open": "true"}
    elif b.kind in ("grate", "iron_board"):
        s |= {"facing": COMPASS[b.facing], "half": "top" if b.kind == "grate" else "bottom"}
    elif b.kind in LANTERNS:
        s["hanging"] = "true" if b.top else "false"
    elif (b.kind == "chain" or b.kind in chains.WIDTH):
        s["axis"] = "y"
    elif b.kind == "heat_glass_riser":   # the game names the side it stands on
        s["facing"] = COMPASS[(b.facing + 2) % 4]
    if s.pop("back", ""):   # a creeper: it holds on to the block behind it
        s[COMPASS[(b.facing + 2) % 4]] = "true"
    s |= {k: _OPEN[k](b) for k, v in s.items() if v == "?"}
    if b.flipped:
        if _is_door(plain):
            s.setdefault("hinge", "left")   # as the game hangs it when nothing is said
        if s.get("turned") == "true":   # an eighth right of its facing, seen in a mirror, is an eighth left of it
            s["facing"] = COMPASS[(b.facing + 1) % 4]
        if "mirrored" in s:
            s["mirrored"] = "false" if s["mirrored"] == "true" else "true"
        s = {k: _HANDED.sub(lambda m: f"={m[1]}{_OTHER[m[2]]}", f"={v}")[1:] for k, v in s.items()}
        if _PIECE.search(b.id):
            wide = CREST if plain == "neutron:cog_crest" else 3
            s["part"] = str(int(s["part"]) + wide - 1 - 2 * (int(s["part"]) % wide))   # the same row, the column across from it
    if plain == "neutron:cog_crest" and s["facing"] == "up":   # its model keeps its head to the north, so with a turn the parts change places
        row, column = divmod(int(s["part"]), CREST)
        for _ in range(b.facing):
            row, column = CREST - 1 - column, row
        s["part"] = str(row * CREST + column)
    return f"{plain}[{','.join(f'{k}={v}' for k, v in sorted(s.items()))}]" if s else plain


def shown(b: Block) -> dict[str, str]:
    """What the game's state of a block says that stands alone."""
    return parse(_state(b, {}))[1]


def _face(axis: int, side: int) -> tuple[Cell, np.ndarray]:
    u, v = (axis + 1) % 3, (axis + 2) % 3
    c = np.zeros((4, 3))
    c[:, axis] = side
    c[:, u], c[:, v] = (0, 1, 1, 0), (0, 0, 1, 1)
    step = [0, 0, 0]
    step[axis] = 1 if side else -1
    return tuple(step), c if side else c[::-1]


_FACES = [_face(a, s) for a in range(3) for s in (0, 1)]
Box = tuple[Range, Range, Range]


def _turned(box: Box, facing: int) -> Box:
    (x0, x1), (y0, y1), z = box
    for _ in range(facing):
        x0, x1, y0, y1 = 1 - y1, 1 - y0, x0, x1
    return (x0, x1), (y0, y1), z


# Profile of the lower and the upper piece of each slope, or of one that stands and one that hangs: how far it reaches from its back, and how high.
SLOPES = {
    "steep": (((0, 0), (1, 0), (0.5, 1), (0, 1)), ((0, 0), (0.5, 0), (0, 1))),
    "shallow": (((0, 0), (1, 0), (0, 0.5)), ((0, 0), (1, 0), (1, 0.5), (0, 1))),
    "slope": (((0, 0), (1, 0), (0, 1)), ((0, 0), (1, 1), (0, 1))),
    "diagonal": (((0.95, 0), (1, 0), (0, 1), (0, 0.95)),),   # a single piece
}


def _spun(ring: list[tuple[float, float]], facing: int) -> list[tuple[float, float]]:
    for _ in range(facing):
        ring = [(1 - y, x) for x, y in ring]
    return ring


def _wedge(facing: int) -> list[tuple[float, float]]:
    """A wedge seen from above inside its unit cell: the corner between its two walls first, then on round to the left."""
    return _spun([(0.0, 0.0), (1.0, 0.0), (0.0, 1.0)], facing)


def _sheet(facing: int) -> list[tuple[float, float]]:
    """An upright pane seen from above: a thin strip behind the long side of the wedge that would face the same way."""
    return _spun([(1.0, 0.0), (0.0, 1.0), (0.0, 0.95), (0.95, 0.0)], facing)


def _slope(b: Block) -> np.ndarray:
    """Both ends of a slope inside its unit cell, low towards its facing."""
    ends = np.array([[(x, 1 - out, up) for out, up in SLOPES[b.shape][b.top]] for x in (0, 1)], float)
    for _ in range(b.facing):
        ends = np.stack([1 - ends[..., 1], ends[..., 0], ends[..., 2]], -1)
    return ends


def _fitting(m: BlockMesh, b: Block, cell: Cell, state: str) -> None:
    """The game's own model of a fitting. Its ceramic carries the block's `state`, if one is given; crystal and gold keep their paint."""
    name, part = FITTED[b.kind]
    for solid in FITTINGS[name][part].solids:
        x, up, z = np.array([f.corners for f in solid]).transpose(2, 0, 1) / 16
        faces = np.stack(([up, -z + 0.5, -x + 0.5] if b.facing in (EAST, WEST) else [z + 0.5, up, -x + 0.5]) if name == "petal_hinge" else [x + 0.5, -z + 0.5, 1 - up if b.top else up], -1) + cell
        faces = faces[:, ::-1] if b.top and name != "petal_hinge" else faces   # turned over, a face runs the other way round
        m.solids.append(faces)
        material = solid[0].material
        m.quads.setdefault(state if state and material == ("gold" if name == "petal_hinge" else "white") else PAINT[material], []).append(faces)


def _blade(m: BlockMesh, b: Block, cell: Cell, state: str) -> None:
    """The game's own model of a piece of a crystal blade. Its stone and gold carry the block's `state`, if one is given."""
    _upright(m, FITTINGS["crystal_blade"][BLADES[b.kind]].solids, b.facing + (b.flipped and b.kind.endswith("_turned")), cell, state, ("white", "gold"))


def _round(m: BlockMesh, b: Block, cell: Cell, state: str) -> None:
    """The game's own model of a piece of something round. Its stone carries the block's `state`, if one is given."""
    name, key = ROUNDS[b.kind]
    piece, _, mirrored = key.partition("_")
    _upright(m, FITTINGS[name][piece + "_mirrored" * (bool(mirrored) != b.flipped)].solids, b.facing, cell, state, ("pearl", "floor"))


def _upright(m: BlockMesh, solids: list, facing: int, cell: Cell, state: str, bears: tuple[str, ...]) -> None:
    """A model that is drawn facing north and stands turned about its middle. What it has of the materials in `bears` carries the state."""
    for solid in solids:
        x, up, z = np.array([f.corners for f in solid]).transpose(2, 0, 1) / 16
        y = -z
        for _ in range((facing - NORTH) % 4):
            x, y = -y, x
        faces = np.stack([x + 0.5, y + 0.5, up], -1) + cell
        m.solids.append(faces)
        m.quads.setdefault(state if state and solid[0].material in bears else PAINT[solid[0].material], []).append(faces)


def _outline(b: Block, links: dict[str, str]) -> list[tuple[Box, str]]:
    """Boxes of one block inside its unit cell, drawn facing south and then turned; `links` as `Blocks.links` gives them."""
    tile, full, p = KINDS[b.kind].tile, (0, 1), 1 / 16
    near, far = ((0.5, 1), (0, 0.5)) if b.top else ((0, 0.5), (0.5, 1))
    if b.shape == "slab":
        parts = [((full, full, near), tile)]
    elif b.shape == "half":
        parts = [((full, (0.5, 1), full), tile)]
    elif b.shape in ("stairs", "corner"):
        bend = links.get("shape", "straight" if b.shape == "stairs" else "outer_left")
        half = (0, 0.5) if bend.endswith("left") else (0.5, 1)
        parts = [((full, full, near), tile), ((half if bend.startswith("outer") else full, (0.5, 1), far), tile)]
        if bend.startswith("inner"):
            parts.append(((half, (0, 0.5), far), tile))
    elif b.shape == "wall":
        arms = [(_turned(((5 * p, 11 * p), (0, 0.25 if links["up"] == "true" else 0.5), (0, 1 if links[k] == "tall" else 14 * p)), f), tile) for f, k in enumerate(COMPASS) if k in links]
        return arms + [(((0.25, 0.75), (0.25, 0.75), full), tile)] * (links["up"] == "true")
    elif _thin(b):
        return [(tuple(map(tuple, box.T)), tile) for box in pieces(links).values()]
    elif b.kind in ("bars", "brass_bars"):
        arms = [f for f, k in enumerate(COMPASS) if k in links]
        parts = [(((7 * p, 9 * p), (7 * p, 9 * p), full), tile)] if len(arms) != 2 or arms[1] - arms[0] != 2 else []
        for f in arms:
            parts += [(_turned(box, f), tile) for box in (((7 * p, 9 * p), (1.5 * p, 3 * p), full), ((7 * p, 9 * p), (5.5 * p, 7 * p), full), *(((7.2 * p, 8.8 * p), (0, 0.5), (z * p, (z + 1.5) * p)) for z in (3, 11)))]
        return parts
    elif b.kind == "fence":
        rails = [_turned(((7 * p, 9 * p), (0, 6 * p), z), f) for f, k in enumerate(COMPASS) if k in links for z in ((6 * p, 9 * p), (12 * p, 15 * p))]
        return [(((6 * p, 10 * p), (6 * p, 10 * p), full), tile)] + [(r, tile) for r in rails]
    elif b.kind == "iron_board":  # the same, lying low in its cell
        parts = [((full, full, (0, 3 * p)), tile)]
    elif b.kind == "grate":  # closed iron trapdoor, level with the deck
        z = (13 * p, 1)
        parts = [((full, (y * p, (y + 3) * p), z), tile) for y in (0, 13)] + [((((x * p), (x + 2) * p), full, z), tile) for x in (0, 4, 7, 10, 14)]
    elif b.kind in DOORS:
        parts = [((full, (13 * p, 1), full), tile)] + [(((p, 1 - p), (12.4 * p, 13 * p), (z * p, (z + 1.5) * p)), "iron_dk") for z in (3, 11)]
    elif b.kind == "shutter":  # an open trapdoor folded flat against the wall behind it
        parts = [((full, (13 * p, 1), full), tile), (((3 * p, 13 * p), (12.4 * p, 13 * p), (7 * p, 9 * p)), "iron_dk")]
    elif b.kind in LANTERNS:
        z = p if b.top else 0
        parts = [(((5 * p, 11 * p), (5 * p, 11 * p), (z + p, z + 6 * p)), tile), (((4.7 * p, 11.3 * p), (4.7 * p, 11.3 * p), (z, z + p)), "iron_dk"),
                 (((4.7 * p, 11.3 * p), (4.7 * p, 11.3 * p), (z + 6 * p, z + 7 * p)), "iron_dk"), (((6 * p, 10 * p), (6 * p, 10 * p), (z + 7 * p, z + 9 * p)), "iron_dk")]
        parts += [(((7 * p, 9 * p), (7 * p, 9 * p), (z + 9 * p, 1)), "chain")] if b.top else []
    elif b.kind == "water":   # still, and open above
        parts = [((full, full, (0, 14 * p)), tile)]
    elif b.kind == "chain":
        parts = [(((6.5 * p, 9.5 * p), (7.5 * p, 8.5 * p), full), tile), (((7.5 * p, 8.5 * p), (6.5 * p, 9.5 * p), full), tile)]
    elif b.kind in chains.CHAINS:
        parts = [((tuple(p * v for v in (c.low[0], c.high[0])), tuple(p * v for v in (c.low[2], c.high[2])), tuple(p * v for v in (c.low[1], c.high[1]))), tile) for c in chains.boxes(b.kind)]
    elif b.kind == "dark_iron_chain":   # two links, crossed, as `chains.dark_iron` has them
        side, mid = ((3.5 * p, 6.5 * p), (9.5 * p, 12.5 * p)), (6.5 * p, 9.5 * p)
        parts = [((x, mid, (0, 10 * p)), tile) for x in side] + [((mid, y, z), tile) for y in side for z in ((8 * p, 1), (0, 2 * p))] + [((mid, mid, z), tile) for z in ((0, 3 * p), (7 * p, 11 * p), (15 * p, 1))]
    elif (plain := b.kind.partition("[")[0]) in FURNITURE:
        parts = [(tuple((lo * p, hi * p) for lo, hi in box), FURNITURE[plain].tile) for box in fills(plain, parse(b.kind)[1])]
    elif b.kind == "coil":
        parts = [((full, (4 * p, 8 * p), full), "iron_black"), (((3 * p, 13 * p), (p / 2, 4 * p), full), tile)]
    elif b.kind == "coil_up":
        parts = [((full, full, (8 * p, 12 * p)), "iron_black"), (((3 * p, 13 * p), full, (12 * p, 15.5 * p)), tile)]
    elif b.kind == "coil_down":
        parts = [((full, full, (4 * p, 1)), "iron_black"), (((3 * p, 13 * p), full, (p / 2, 4 * p)), tile)]
    elif b.kind == "machine_foot":
        parts = [((full, full, (0, 4 * p)), tile)]
    elif b.kind == "pearl_ladder":   # rungs alone, each let into the wall at both ends
        parts = [(box, tile) for z in (0, 4, 8, 12) for box in (((3 * p, 13 * p), (14 * p, 15 * p), (z * p, (z + 1) * p)), ((3 * p, 4 * p), (15 * p, 1), (z * p, (z + 1) * p)), ((12 * p, 13 * p), (15 * p, 1), (z * p, (z + 1) * p)))]
    elif b.kind in ("ladder", "iron_ladder"):
        parts = [((x, (14 * p, 15 * p), full), tile) for x in ((2 * p, 4 * p), (12 * p, 14 * p))] + [(((p, 15 * p), (15 * p, 1), (z * p, (z + 2) * p)), tile) for z in (1, 5, 9, 13)]
    else:
        raise KeyError(f"no outline for {b}")
    return [(_turned(box, b.facing), t) for box, t in parts]
