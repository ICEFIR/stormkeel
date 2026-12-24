"""Which placed block stands behind each surface of a ship or town.

Keys are the material keys of the ship and town palettes. A script that places blocks takes the id for the shape
it needs, and a report can name what a player has to build. A test reads the palettes and fails for a key that is
neither here nor in `NOT_BLOCKS`.
"""
from __future__ import annotations

from typing import NamedTuple

from ship_parts.block_grid import KINDS


class Surface(NamedTuple):
    """Block ids by shape, written as in a command; empty when the material does not come in that shape."""

    cube: str = ""
    stairs: str = ""
    slab: str = ""
    wall: str = ""
    other: str = ""   # pane, panel, chain or trapdoor
    upright: str = ""  # upright slab


def _family(cube: str, stem: str = "", wall: bool = True, other: str = "", upright: str = "") -> Surface:
    stem = stem or cube
    return Surface(cube, f"{stem}_stairs", f"{stem}_slab", f"{stem}_wall" if wall else "", other, upright)


_IRON = _family("neutron:riveted_iron", other="neutron:riveted_iron_trapdoor", upright="neutron:riveted_iron_upright_slab")
_BRONZE = _family("neutron:riveted_bronze", upright="neutron:riveted_bronze_upright_slab")
_BRONZE_DARK = _family("neutron:bronze_trim", wall=False, upright="neutron:bronze_trim_upright_slab")
_GOLD = _family("neutron:gold_trim", wall=False, upright="neutron:gold_trim_upright_slab")
_DUSK = _family("neutron:dusk_plate", wall=False, upright="neutron:dusk_plate_upright_slab")
_RED_BRICK = _family("minecraft:red_nether_bricks", "minecraft:red_nether_brick")
_HEARTH = Surface("neutron:hearth_window", other="neutron:hearth_window_pane")
_CRYSTAL = Surface("neutron:crystal_panel", slab="neutron:crystal_panel_slab")

_DARK_IRON = _family("minecraft:polished_blackstone")
_SPRUCE = _family("minecraft:spruce_planks", "minecraft:spruce", wall=False)
_RED = _family("minecraft:mangrove_planks", "minecraft:mangrove", wall=False)
_HONEY = Surface("neutron:honeyglass", other="neutron:honeyglass_pane")
_EMBER = Surface("neutron:ember_plate[heat=3]")
_BORE = Surface("minecraft:black_concrete")

KOLDRUN: dict[str, Surface] = {
    "iron": _IRON, "iron_lt": _IRON, "iron_dk": _DARK_IRON, "chain": Surface(other="minecraft:chain"), "bore": _BORE,
    "bronze": _BRONZE, "bronze_lt": _BRONZE, "gold": _BRONZE, "rivet": _BRONZE, "bronze_dk": _BRONZE_DARK, "gold_dk": _BRONZE_DARK,
    "copper": _family("minecraft:waxed_cut_copper", wall=False), "copper_dk": _family("minecraft:waxed_exposed_cut_copper", wall=False),
    "red": _RED, "red_dk": _RED_BRICK, "timber": _SPRUCE,
    "stone": _family("minecraft:deepslate_bricks", "minecraft:deepslate_brick"), "stone_lt": _family("minecraft:polished_deepslate"),
    "stone_dk": _family("minecraft:deepslate_tiles", "minecraft:deepslate_tile", upright="neutron:deepslate_tile_upright_slab"), "basalt": _family("minecraft:polished_blackstone_bricks", "minecraft:polished_blackstone_brick"),
    "rock": _family("minecraft:tuff"), "rock_lt": _family("minecraft:andesite"), "rock_dk": _family("minecraft:cobbled_deepslate"),
    "red_roof": _RED_BRICK,
    "holdstone": Surface("neutron:holdstone"), "holdstone_bricks": _family("neutron:holdstone_bricks", "neutron:holdstone_brick"), "holdstone_pillar": Surface("neutron:holdstone_pillar"),
    "honey": _HONEY, "lava": _EMBER, "rune": _EMBER, "ember_line": Surface("neutron:ember_line[glow=lit]"), "seam": Surface("neutron:ember_seam"), "lamp": _HEARTH, "window": _HEARTH, "cyan": _CRYSTAL,
    # Keys of an older palette.
    **dict.fromkeys(("hull", "wall", "wall_hi", "bilge", "steel", "iron_rib", "turret", "bridge", "stern", "wing"), _IRON),
    **dict.fromkeys(("hull_dk", "belly", "keel", "steel_dk"), _DARK_IRON), "belt": _BRONZE, "deck": _SPRUCE, "deck_ref": _family("minecraft:dark_oak_planks", "minecraft:dark_oak", wall=False),
    "terracotta": _RED, "red_trim": _RED, "honey_glass": _HONEY, "slit": _HEARTH, "vent_glow": _EMBER, "bore_dark": _BORE,
}
ILORA: dict[str, Surface] = {
    "ivory": _family("neutron:white_ceramic", upright="neutron:white_ceramic_upright_slab"), "ivory_hi": _family("minecraft:smooth_quartz", wall=False), "ivory_warm": _family("create:cut_limestone"),
    "steel_lt": _family("create:cut_andesite"), "slate_rib": _family("neutron:dusk_rib", wall=False), "gunmetal": _DUSK, "obsidian": _DUSK,
    "crimson": Surface("neutron:vermilion_inlay", slab="neutron:vermilion_inlay_slab"), "gold": _GOLD, "gold_dk": _GOLD, "gold_line": Surface("neutron:gilded_ceramic"),
    "sapphire": _CRYSTAL, "sapphire_hot": _CRYSTAL, "sapphire_dk": _CRYSTAL,
    "crystal_off": Surface("neutron:crystal_panel[lit=false]", slab="neutron:crystal_panel_slab[lit=false]"),
    "petal": Surface("neutron:petal_glass", other="neutron:petal_glass_panel"), "lamp": Surface("neutron:blossom_lamp"),
}
# Ships and towns of placed blocks name their blocks in `KINDS`. Where kinds share a tile, the first one speaks for it; one that is only a slab, for none.
HOLD: dict[str, Surface] = {k.tile: Surface(k.cube, k.stairs, k.slab, k.wall, k.other, k.half) for k in reversed(KINDS.values()) if k.cube or k.other}
# Palette keys that no placed block stands for, and why.
NOT_BLOCKS: dict[str, str] = {"gear_web": "moving machinery", "shell": "ammunition", "shell_tip": "ammunition", "worn_steel": "claws of a forge ring, a model of our own", "claw_edge": "claws of a forge ring, a model of our own"}
SCENERY = "env_"   # keys with this start dress the landscape of a still
SURFACES: dict[str, Surface] = {f"{empire}/{key}": s for empire, table in (("koldrun", KOLDRUN), ("hold", HOLD), ("ilora", ILORA)) for key, s in table.items()}
