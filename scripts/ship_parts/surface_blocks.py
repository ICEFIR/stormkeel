"""Which placed block stands behind each surface of a ship or town.

Keys are the material keys of the ship and town palettes. A script that places blocks takes the id for the shape
it needs, and a report can name what a player has to build. Moving machinery has no entry of its own.
"""
from __future__ import annotations

from typing import NamedTuple


class Surface(NamedTuple):
    """Block ids by shape; empty when the material does not come in that shape."""

    cube: str = ""
    stairs: str = ""
    slab: str = ""
    wall: str = ""
    other: str = ""   # pane, panel, chain or trapdoor


def _family(cube: str, stem: str = "", wall: bool = True, other: str = "") -> Surface:
    stem = stem or cube
    return Surface(cube, f"{stem}_stairs", f"{stem}_slab", f"{stem}_wall" if wall else "", other)


_IRON = _family("neutron:riveted_iron", other="neutron:riveted_iron_trapdoor")
_BRONZE = _family("neutron:riveted_bronze", wall=False)
_BRONZE_DARK = _family("neutron:bronze_trim", wall=False)
_GOLD = Surface("neutron:gold_trim")
_RED_BRICK = _family("minecraft:red_nether_bricks", "minecraft:red_nether_brick")
_HEARTH = Surface("neutron:hearth_window", other="neutron:hearth_window_pane")
_CRYSTAL = Surface("neutron:crystal_panel", slab="neutron:crystal_panel_slab")

KOLDRUN: dict[str, Surface] = {
    "iron": _IRON, "iron_lt": _IRON, "iron_dk": _family("minecraft:polished_blackstone"), "chain": Surface(other="minecraft:chain"), "bore": Surface("minecraft:black_concrete"),
    "bronze": _BRONZE, "bronze_lt": _BRONZE, "gold": _BRONZE, "rivet": _BRONZE, "bronze_dk": _BRONZE_DARK, "gold_dk": _BRONZE_DARK,
    "copper": _family("minecraft:waxed_cut_copper", wall=False), "copper_dk": _family("minecraft:waxed_exposed_cut_copper", wall=False),
    "red": _family("minecraft:mangrove_planks", "minecraft:mangrove", wall=False), "red_dk": _RED_BRICK, "timber": _family("minecraft:spruce_planks", "minecraft:spruce", wall=False),
    "stone": _family("minecraft:deepslate_bricks", "minecraft:deepslate_brick"), "stone_lt": _family("minecraft:polished_deepslate"),
    "stone_dk": _family("minecraft:deepslate_tiles", "minecraft:deepslate_tile"), "basalt": _family("minecraft:polished_blackstone_bricks", "minecraft:polished_blackstone_brick"),
    "rock": _family("minecraft:tuff"), "rock_lt": _family("minecraft:andesite"), "rock_dk": _family("minecraft:cobbled_deepslate"),
    "slate": _family("neutron:roof_slate", wall=False), "red_roof": _RED_BRICK,
    "honey": Surface("neutron:honeyglass", other="neutron:honeyglass_pane"), "lava": Surface("neutron:ember_plate"), "lamp": _HEARTH, "window": _HEARTH,
}
ILORA: dict[str, Surface] = {
    "ivory": _family("neutron:white_ceramic"), "ivory_hi": _family("minecraft:smooth_quartz", wall=False), "ivory_warm": _family("create:cut_limestone"),
    "steel_lt": _family("create:cut_andesite"), "slate_rib": _family("neutron:dusk_rib", wall=False), "gunmetal": Surface("minecraft:smooth_basalt"),
    "obsidian": _family("minecraft:polished_blackstone_bricks", "minecraft:polished_blackstone_brick"),
    "crimson": Surface("neutron:vermilion_inlay", slab="neutron:vermilion_inlay_slab"), "gold": _GOLD, "gold_dk": _GOLD, "gold_line": Surface("neutron:gilded_ceramic"),
    "sapphire": _CRYSTAL, "sapphire_hot": _CRYSTAL, "sapphire_dk": _CRYSTAL, "crystal_off": _CRYSTAL,   # the last one with lit=false
    "petal": Surface("neutron:petal_glass", other="neutron:petal_glass_panel"), "lamp": Surface("neutron:blossom_lamp"),
}
SURFACES: dict[str, Surface] = {f"{empire}/{key}": s for empire, table in (("koldrun", KOLDRUN), ("ilora", ILORA)) for key, s in table.items()}
