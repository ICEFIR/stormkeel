"""Every registered building block and the resource files behind it: blockstates, models, names, tags, drops and recipes.

`BLOCKS` is the only list to edit. `just assets-gen` writes the files, and `BuildingBlocks.java` registers the same ids;
the GameTests fail when the two disagree. `assets-src/building_blocks.json` records what the generator owns, so that it can
remove its own leftovers and nothing else. Standard library only.
"""
from __future__ import annotations

import math
from typing import Any, NamedTuple

import block_meshes
import chains
from even_numbers import digits, rounded
import gun_shell
import heat_glass
import store_signs

Json = dict[str, Any]
NS = "neutron"
FACINGS = {"east": 0, "south": 90, "west": 180, "north": 270}   # stairs, as turned from the model's own east


class Recipe(NamedTuple):
    pattern: tuple[str, ...]
    key: dict[str, str]
    count: int


class Material(NamedTuple):
    """One look and the shapes it comes in; ids are the name, plus `_stairs`, `_slab` and so on."""

    id: str
    title: str
    shapes: tuple[str, ...]
    recipe: Recipe = Recipe((), {}, 0)   # of the full block; as it stands here, none: a block that players cannot make yet
    cube: str = "all"          # all, column, foot, heat, lit, tone, lamps, vein, framed, lantern, hung_lantern, set_lamp, seam, rune, inlay, lights, line, half_line, band, half_band, trim, half_trim, stream, crust, tank, fitting, clock, great_clock, shell, sign, net, sash, heat_glass, veil, glass_floor, forge_frame or rungs: how the full block picks its textures
    end: str = ""              # texture of a column's ends, or of the top and bottom of shapes with a `base`
    pane_edge: str = ""
    clear: bool = False        # see-through
    light: int = 0             # light level, where it does not hang on a state (see `STATES`)
    stone_tool: bool = False   # needs at least a stone pickaxe
    cut_from: str = ""         # material a stonecutter also makes the full block from
    tool: str = "pickaxe"      # what mines it fastest
    base: str = ""             # full block of the game or Create that these shapes belong to; its own texture is only pointed at, never copied
    cut_skin: str = ""         # texture of stairs and slabs, where that of the full block would be cut apart
    edge: str = ""             # texture of the thin sides of slabs, whose large sides show the whole picture
    pane_face: str = ""        # texture of the pane, where that of the full block has a frame
    wide: int = 0              # its picture covers so many blocks each way, and every block shows the part that belongs to its place
    even: bool = False         # no side is darker than another, not even a ceiling; for a `wide` full block
    rim: bool = False          # over it lies a rim where the material ends, from the sheet named after it; see `plate_rims`
    shine: int = 0             # light level at which see-through sides are drawn at least, so that a window glows evenly at night; the world gets only `light`


SOUND_LIKE_LAVA = ("deep_lava", "heat_glass_pipe", "forge_lava", "forge_lava_stream")   # as one field if they touch; `LavaFields` in the game says which of their states
DEEP_LAVA_LIGHT = 12   # `DeepLava.LIGHT` in the game

# Look of a block that the server sets: the property, its light level by value, and the value of a new block.
STATES: dict[str, tuple[str, dict[str, int], str]] = {
    "heat": ("heat", {"0": 0, "1": 4, "2": 8, "3": 12}, "0"), "lit": ("lit", {"false": 0, "true": 10}, "true"), "tone": ("tone", {"calm": 6, "amber": 9, "gold": 12}, "calm"),
}
STATES["vein"] = STATES["tone"]
STATES |= {"rune": ("lit", {"false": 0, "true": 7}, "false"), "inlay": ("glow", {"dark": 0, "dull": 2, "lit": 7}, "dull"), "line": ("glow", {"0": 0, "1": 3, "2": 6, "3": 10}, "2"), "crust": ("crust", {"lake": 15, "rim": 10, "set": 3, "furnace": 15, "blaze": 15}, "lake"), "lights": ("lights", {"white": 6, "blue": 6, "amber": 6}, "white")}
STATES["half_line"] = STATES["line"]
STATES["glass_pipe"] = ("filled", {"false": 0, "true": DEEP_LAVA_LIGHT}, "false")   # with lava in it
TEMPERS = ("black", "soot", "smoke", "plain", "warm", "straw", "violet", "dusk", "blue")   # what heat did to steel; the tiles are drawn for just these
PLANKS = ("run", "butt", "up_run", "up_butt")   # a block of a level or an upright plank, and one where such a plank ends
STATES |= {"temper": ("temper", dict.fromkeys(TEMPERS, 0), "plain"), "strake": ("plank", dict.fromkeys(PLANKS, 0), "run")}
STATES |= dict.fromkeys(("coil", "half_coil"), ("glow", {"0": 0, "1": 3, "2": 6, "3": 10, "4": 13}, "0"))   # a winding of an electric gun, up to its shot
CREST = 16   # blocks of the cog that is set into a breech, four by four
BANDS = ("blue", "gold")   # colors of a band of light
STATES["band"] = STATES["half_band"] = ("glow", {str(n): 2 * n for n in range(6)}, "5")


def _r(count: int, *pattern: str, **key: str) -> Recipe:
    return Recipe(pattern, {k: v if ":" in v else f"minecraft:{v}" for k, v in key.items()}, count)


CRYSTAL = f"{NS}:resonant_crystal"
FAMILY = ("block", "stairs", "slab")
BLOCKS: tuple[Material, ...] = (
    Material("riveted_iron", "Riveted Iron", (*FAMILY, "upright_slab", "wall", "trapdoor"), _r(16, "DID", "IDI", "DID", D="polished_deepslate", I="iron_ingot"), stone_tool=True),
    Material("riveted_bronze", "Riveted Bronze", (*FAMILY, "upright_slab", "wall"), _r(16, "CNC", "NCN", "CNC", C="copper_ingot", N="iron_nugget"), stone_tool=True),
    Material("bronze_trim", "Bronze Trim", (*FAMILY, "upright_slab"), _r(4, "BB", "BB", B=f"{NS}:riveted_bronze"), stone_tool=True),
    Material("blackened_iron", "Blackened Iron", ("block", "slab", "upright_slab"), _r(8, "III", "ICI", "III", I=f"{NS}:riveted_iron", C="coal"), stone_tool=True, edge="blackened_iron_slab"),
    Material("aged_bronze", "Aged Bronze", ("block", "slab"), _r(8, "BBB", "BHB", "BBB", B=f"{NS}:riveted_bronze", H="honeycomb"), stone_tool=True),
    Material("riveted_umber_bronze", "Riveted Umber Bronze", (*FAMILY, "upright_slab"), _r(8, "BBB", "BDB", "BBB", B=f"{NS}:riveted_bronze", D="brown_dye"), stone_tool=True),
    Material("dark_iron_chain", "Dark Iron Chain", ("block",), _r(4, "N", "I", "N", N="iron_nugget", I=f"{NS}:blackened_iron"), "chain", stone_tool=True),
    Material("umber_bronze", "Umber Bronze", (*FAMILY, "upright_slab"), _r(4, "BB", "BB", B=f"{NS}:riveted_umber_bronze"), stone_tool=True, cut_from="riveted_umber_bronze"),
    Material("holdstone", "Holdstone", ("block",), _r(4, "TD", "DT", T="tuff", D="dripstone_block")),
    Material("holdstone_bricks", "Holdstone Bricks", (*FAMILY, "wall"), _r(4, "HH", "HH", H=f"{NS}:holdstone"), cut_from="holdstone"),
    *(Material(f"{look}_{stone}", f"{look.title()} {title}", ("block",), _r(8, "HHH", "HMH", "HHH", H=f"{NS}:{below}{stone}", M="magma_block"), "glimmer", shine=shine)   # stone near a great fire, in two steps
      for look, shine, below in (("firelit", 3, ""), ("emberlit", 6, "firelit_")) for stone, title in (("holdstone", "Holdstone"), ("holdstone_bricks", "Holdstone Bricks"))),
    Material("holdstone_pillar", "Holdstone Pillar", ("block",), _r(2, "H", "H", H=f"{NS}:holdstone"), "column", "holdstone_pillar_end", cut_from="holdstone"),
    Material("honeyglass", "Honeyglass", ("block", "pane"), _r(8, "GCG", "GHG", "GCG", G="glass", C="copper_ingot", H="honey_block"), "column", "honeyglass_end", "bronze_trim", True, light=8),
    Material("quenchglass", "Quenchglass", ("block", "pane"), _r(8, "GCG", "GWG", "GCG", G="glass", C="copper_ingot", W="water_bucket"), "tank", "quenchglass_end", "bronze_trim", True, pane_face="quenchglass_glass"),
    Material("amberglass", "Amberglass", ("block", "pane"), _r(8, "GGG", "GHG", "GGG", G="glass", H="honeycomb"), pane_edge="amberglass_edge", pane_face="amberglass_pane", clear=True, light=6, shine=15),
    Material("clearglass", "Clearglass", ("block", "upright_diagonal"), _r(8, "GGG", "GBG", "GGG", G="glass", B=f"{NS}:riveted_bronze"), clear=True),
    Material("dark_iron_lamp_chain", "Dark Iron Lamp Chain", ("block",), _r(4, "C", C=f"{NS}:dark_iron_chain"), "chain", stone_tool=True),
    Material("dark_iron_lamp", "Dark Iron Lamp", ("block",), _r(4, "IAI", "ATA", "IAI", I=f"{NS}:blackened_iron", A=f"{NS}:amberglass", T="torch"), "set_lamp", stone_tool=True, light=15),
    Material("dark_iron_ladder", "Dark Iron Ladder", ("block",), _r(6, "N N", "NIN", "N N", N="iron_nugget", I=f"{NS}:blackened_iron"), "rungs"),
    Material("gun_shell", "Gun Shell", ("block",), _r(8, "III", "III", "BBB", I=f"{NS}:blackened_iron", B=f"{NS}:riveted_bronze"), "shell", stone_tool=True),
    Material("heat_glass", "Heat Glass", ("block",), _r(8, "GBG", "GMG", "GBG", G=f"{NS}:amberglass", B=f"{NS}:riveted_bronze", M="magma_block"), "heat_glass", clear=True),
    Material("kindled_heat_glass", "Kindled Heat Glass", ("block",), _r(8, "GGG", "GLG", "GGG", G=f"{NS}:heat_glass", L="glowstone_dust"), "heat_glass", clear=True, light=10),
    Material("heat_glass_floor", "Heat Glass Floor", ("block",), _r(4, "BBB", "GGG", "GGG", G=f"{NS}:heat_glass", B=f"{NS}:blackened_iron"), "glass_floor", clear=True),
    Material("heat_glass_lid", "Heat Glass Lid", ("block",), _r(8, "BBB", "GGG", G=f"{NS}:heat_glass", B=f"{NS}:blackened_iron"), "glass_lid", clear=True),
    Material("heat_glass_riser", "Heat Glass Riser", ("block",), _r(4, "BGB", G=f"{NS}:heat_glass", B=f"{NS}:blackened_iron"), "glass_riser", clear=True),
    Material("heat_glass_pipe", "Heat Glass Pipe", ("block",), _r(4, "BGB", "G G", "BGB", G=f"{NS}:heat_glass", B=f"{NS}:riveted_bronze"), "glass_pipe", clear=True),
    Material("forge_frame", "Forge Frame", ("block",), _r(8, "III", "IBI", "III", I=f"{NS}:blackened_iron", B=f"{NS}:riveted_bronze"), "forge_frame", stone_tool=True),
    Material("chalk_marks", "Chalk Marks", ("block",), _r(8, "C", C="calcite"), "sign", clear=True),
    Material("kettle", "Kettle", ("block",), _r(1, " N ", "I I", " I ", N="iron_nugget", I="iron_ingot"), "sign"),
    Material("tool_board", "Tool Board", ("block",), _r(1, "PIP", "PLP", "PLP", P="dark_oak_planks", I="iron_ingot", L="leather"), "sign", tool="axe"),
    Material("mugs", "Mugs", ("block",), _r(2, "N N", "NNN", N="iron_nugget"), "sign"),
    Material("wood_carving", "Wood Carving", ("block",), _r(4, "F", "P", F="flint", P="oak_planks"), "sign", tool="axe", clear=True),
    Material("crew_cloth", "Crew Cloth", ("block",), _r(2, "SSS", " C ", " W ", S="stick", C=f"{NS}:crimson_canvas", W="white_wool"), "sign", tool="axe", clear=True),
    Material("ember_plate", "Ember Plate", ("block",), _r(8, "PMP", "MPM", "PMP", P="polished_blackstone", M="magma_block"), "heat", stone_tool=True),
    Material("forge_lava", "Forge Lava", ("block",), _r(8, "MMM", "MLM", "MMM", M="magma_block", L="lava_bucket"), "crust"),
    Material("forge_lava_stream", "Forge Lava Stream", ("block",), _r(4, "LL", "LL", L=f"{NS}:forge_lava"), "stream", light=15),
    Material("ember_seam", "Ember Seam", ("block",), _r(8, "PPP", "PPP", "MMM", P="polished_blackstone", M="magma_block"), "foot", "ember_seam_end", stone_tool=True, light=3),
    Material("rune_plate", "Rune Plate", ("block",), _r(4, "BDB", "DMD", "BDB", B=f"{NS}:riveted_bronze", D="polished_blackstone", M="magma_block"), "rune", stone_tool=True),
    Material("rune_inlay", "Rune Inlay", ("block",), _r(8, "BBB", "BMB", "BBB", B="blackstone", M="magma_block"), "inlay", stone_tool=True),
    Material("ember_line", "Ember Line", ("block",), _r(8, "BBB", "MMM", "BBB", B="blackstone", M="magma_block"), "inlay", stone_tool=True),
    Material("hearth_window", "Hearth Window", ("block", "pane"), _r(8, "NGN", "GSG", "NGN", N="iron_nugget", G="glass", S="shroomlight"), pane_edge="riveted_iron", light=13),
    Material("white_ceramic", "White Ceramic", (*FAMILY, "upright_slab", "wall", "steep_slope", "shallow_slope"), _r(16, "TQT", "QTQ", "TQT", T="white_terracotta", Q="quartz")),
    Material("pearl_ladder", "Pearl Ladder", ("block",), _r(6, "P P", "PPP", "P P", P=f"{NS}:pearl_slab"), "rungs", stone_tool=False),
    Material("pearl", "Pearl", (*FAMILY, "upright_slab"), _r(8, "CCC", "CAC", "CCC", C=f"{NS}:white_ceramic", A="amethyst_shard"), wide=16),
    Material("pearl_tiles", "Pearl Tiles", FAMILY, _r(4, "PP", "PP", P=f"{NS}:pearl"), wide=16),
    Material("court_ivory", "Court Ivory", (*FAMILY, "upright_slab"), _r(8, "PPP", "PBP", "PPP", P=f"{NS}:pearl", B="bone_block"), wide=16),
    Material("pale_ivory", "Pale Ivory", ("block",), _r(8, "III", "IDI", "III", I=f"{NS}:court_ivory", D="white_dye"), wide=16, even=True),   # for ceilings
    Material("gilded_ceramic", "Gilded Ceramic", ("block",), _r(8, "CCC", "CGC", "CCC", C=f"{NS}:white_ceramic", G="gold_ingot"), "column", "white_ceramic"),
    Material("gold_trim", "Gold Trim", (*FAMILY, "upright_slab"), _r(16, "CGC", "CGC", "CGC", C="copper_ingot", G="gold_ingot"), "column", "gold_trim", stone_tool=True),
    Material("vermilion_inlay", "Vermilion Inlay", ("block", "slab"), _r(6, "NNN", "RRR", "NNN", N="gold_nugget", R="red_terracotta")),
    Material("vermilion_lacquer", "Vermilion Lacquer", ("block", "slab"), _r(8, "TTT", "TRT", "TTT", T="red_terracotta", R="red_dye")),
    Material("dusk_rib", "Dusk Rib", (*FAMILY, "upright_slab", "steep_slope"), _r(8, "DDD", "DLD", "DDD", D="polished_deepslate", L="lapis_lazuli")),
    Material("dusk_plate", "Dusk Plate", (*FAMILY, "upright_slab", "steep_slope"), _r(8, "DDD", "DID", "DDD", D="polished_deepslate", I="iron_ingot"), stone_tool=True),
    Material("night_blue", "Night Blue", ("block", "upright_slab"), _r(8, "DDD", "DLD", "DDD", D=f"{NS}:dusk_plate", L="blue_dye"), stone_tool=True),
    Material("midnight_plate", "Midnight Plate", ("block",), _r(8, "DDD", "DLD", "DDD", D=f"{NS}:dusk_plate", L="lapis_lazuli"), stone_tool=True),
    Material("dusk_window", "Dusk Window", ("block",), _r(4, "PGP", "GLG", "PGP", P=f"{NS}:dusk_plate", G="glass", L="glowstone_dust"), "lamps", stone_tool=True, light=6),
    Material("gallery_window", "Gallery Window", ("block", "steep_slope"), _r(6, "PPP", "GLG", "PPP", P=f"{NS}:dusk_plate", G="glass", L="glowstone_dust"), "lights", "dusk_plate", stone_tool=True),
    Material("crystal_panel", "Crystal Panel", ("block", "slab", "upright_slab"), _r(8, "GGG", "GRG", "GGG", G="glass", R=CRYSTAL), "lit"),
    Material("petal_glass", "Petal Glass", ("block", "panel"), _r(8, "RGR", "GGG", "RGR", R=CRYSTAL, G="glass"), "tone", clear=True),
    Material("pearl_chain", "Pearl Chain", ("block",), _r(4, "N", "P", "N", N="gold_nugget", P=f"{NS}:pearl"), "chain", stone_tool=True),
    Material("crystal_chain", "Crystal Chain", ("block",), _r(4, "N", "C", "N", N="gold_nugget", C=CRYSTAL), "chain", stone_tool=True),
    Material("faeglass", "Fae Glass", ("block", "pane", "steep_slope", "shallow_slope", "diagonal"), _r(8, "QGQ", "GRG", "QGQ", G="glass", Q="quartz", R=CRYSTAL), pane_edge="faeglass_edge", clear=True),
    Material("veilglass", "Veilglass", ("block",), cube="veil", clear=True),   # no recipe yet: it is to be the dearest of all glass
    Material("petal_glass_vein", "Petal Glass Vein", ("block",), _r(8, "PPP", "PLP", "PPP", P=f"{NS}:petal_glass", L="lapis_lazuli"), "vein", clear=True),
    Material("crystal_window", "Crystal Window", ("block",), _r(8, "CCC", "CGC", "CCC", C=f"{NS}:crystal_panel", G="gold_ingot"), "framed", "coarse_ceramic", light=7),
    Material("crystal_conduit", "Crystal Conduit", ("block",), _r(16, "PPP", "RRR", "PPP", P=f"{NS}:dusk_plate", R=CRYSTAL), "line", "conduit_bed"),
    Material("crystal_conduit_half", "Crystal Conduit Half", ("block",), Recipe(("C",), {"C": f"{NS}:crystal_conduit"}, 2), "half_line", "conduit_bed"),
    *(Material(f"{metal}_{kind}", f"{metal.title()} {kind.title()}", ("block",), Recipe(("T",) if kind == "line" else ("T", "T"), {"T": f"{NS}:{block}"}, 16), "trim" if kind == "line" else "half_trim") for metal, block in (("vermilion", "vermilion_inlay_slab"), ("gold", "gold_trim_slab")) for kind in ("line", "border")),
    Material("gold_hairline", "Gold Hairline", ("block",), Recipe(("T",), {"T": f"{NS}:gold_line"}, 3), "trim"),   # for the calm rooms of the fae, where the line would look like a beam
    Material("light_band", "Light Band", ("block",), _r(8, "CCC", "GGG", "CCC", C=f"{NS}:white_ceramic_slab", G="glowstone_dust"), "trim", light=14),
    Material("light_band_half", "Light Band Half", ("block",), Recipe(("B",), {"B": f"{NS}:light_band"}, 2), "half_trim", light=14),
    Material("blue_light_band", "Blue Light Band", ("block",), _r(8, "CCC", "RGR", "CCC", C=f"{NS}:white_ceramic_slab", G="glowstone_dust", R=CRYSTAL), "band"),
    Material("blue_light_band_half", "Blue Light Band Half", ("block",), Recipe(("B",), {"B": f"{NS}:blue_light_band"}, 2), "half_band"),
    Material("bare_blue_light_band", "Bare Blue Light Band", ("block",), Recipe(("BB",), {"B": f"{NS}:blue_light_band"}, 2), "band"),
    Material("wide_blue_light_band", "Wide Blue Light Band", ("block",), Recipe(("B", "B"), {"B": f"{NS}:blue_light_band"}, 1), "band"),
    Material("crystal_spire", "Crystal Spire", ("block",), _r(6, "R", "C", "G", R=CRYSTAL, C=f"{NS}:white_ceramic", G="gold_nugget"), "fitting"),
    Material("cut_crystal", "Cut Crystal", ("block",), _r(2, "R", "N", R=CRYSTAL, N="gold_nugget"), "fitting"),
    Material("crystal_blade", "Crystal Blade", ("block",), _r(4, "R", "R", "N", R=CRYSTAL, N="gold_nugget"), "fitting"),
    Material("round_rim", "Round Rim", ("block",), _r(6, "NNN", "PPP", N="gold_nugget", P=f"{NS}:pearl_tiles"), "fitting"),
    Material("round_steps", "Round Steps", ("block",), _r(10, "N  ", "PP ", "PPP", N="gold_nugget", P=f"{NS}:pearl"), "fitting"),
    Material("round_foot", "Round Foot", ("block",), _r(4, "N", "P", N="gold_nugget", P=f"{NS}:pearl"), "fitting"),
    Material("ceramic_barrel", "Ceramic Barrel", ("block",), _r(6, "CC", "CC", "CC", C=f"{NS}:white_ceramic_slab"), "fitting"),
    Material("petal_hinge", "Petal Hinge", ("block",), _r(4, "NNN", "NIN", "NNN", N="gold_nugget", I="iron_ingot"), "fitting"),
    Material("blossom_lamp", "Blossom Lamp", ("block",), _r(4, "NRN", "RGR", "NRN", N="gold_nugget", R=CRYSTAL, G="glowstone"), light=15),
    Material("brass_plate", "Brass Plate", (*FAMILY, "upright_slab", "wall"), _r(8, "CCC", "CNC", "CCC", C="copper_ingot", N="gold_nugget"), stone_tool=True),
    Material("forged_steel", "Forged Steel", ("block",), _r(8, "III", "ICI", "III", I="iron_ingot", C="coal"), "temper", stone_tool=True),
    Material("forged_brass", "Forged Brass", ("block",), _r(8, "BBB", "BNB", "BBB", B=f"{NS}:brass_plate", N="iron_nugget"), stone_tool=True),
    Material("forged_bronze", "Forged Bronze", ("block",), _r(8, "BBB", "BNB", "BBB", B=f"{NS}:riveted_bronze", N="iron_nugget"), stone_tool=True),
    Material("forged_dark_brass", "Forged Dark Brass", ("block",), _r(8, "BBB", "BCB", "BBB", B=f"{NS}:forged_brass", C="coal"), stone_tool=True),
    Material("bolted_steel", "Bolted Steel", ("block",), _r(4, "SNS", "N N", "SNS", S=f"{NS}:forged_steel", N="iron_nugget"), stone_tool=True),
    Material("steel_hoop", "Steel Hoop", ("block",), _r(8, "SSS", "SNS", "SSS", S=f"{NS}:forged_steel", N="iron_nugget"), "hoop", stone_tool=True),
    Material("brass_hoop", "Brass Hoop", ("block",), _r(8, "BBB", "BNB", "BBB", B=f"{NS}:forged_brass", N="iron_nugget"), "hoop", stone_tool=True),
    Material("brass_strake", "Brass Strake", ("block",), _r(6, "BB", "BB", "BB", B=f"{NS}:brass_plate"), "strake", stone_tool=True),
    Material("steel_strake", "Steel Strake", ("block",), _r(6, "SS", "SS", "SS", S=f"{NS}:forged_steel"), "strake", stone_tool=True),
    Material("dark_brass_strake", "Dark Brass Strake", ("block",), _r(6, "BB", "BB", "BB", B=f"{NS}:forged_dark_brass"), "strake", stone_tool=True),
    Material("cog_crest", "Cog Crest", ("block",), _r(8, "SBS", "B B", "SBS", S=f"{NS}:forged_steel", B=f"{NS}:forged_brass"), "crest", stone_tool=True),
    *(Material(name, title, shapes, _r(8, "MMM", "MNM", "MMM", M=f"{NS}:{of}", N="iron_nugget"), stone_tool=True, wide=8, rim=True) for name, title, of, shapes in (
        ("dark_iron", "Dark Iron", "blackened_iron", (*FAMILY, "upright_slab", "slope", "wedge")), ("dark_bronze", "Dark Bronze", "riveted_umber_bronze", (*FAMILY, "upright_slab", "slope", "wedge")),
        ("worn_iron", "Worn Iron", "riveted_iron", ("block", "slab", "slope")), ("old_bronze", "Old Bronze", "aged_bronze", ("block", "slope")))),
    *(Material(name, title, (*FAMILY, "upright_slab", "slope", "wedge"), _r(8, "SSS", "SNS", "SSS", S=of, N="iron_nugget"), stone_tool=True, wide=16, rim=True) for name, title, of in (
        ("hewn_stone", "Hewn Stone", "smooth_stone"), ("dark_hewn_stone", "Dark Hewn Stone", "polished_deepslate"))),
    Material("brass_window", "Brass Window", ("block", "pane"), _r(4, "PGP", "GLG", "PGP", P=f"{NS}:brass_plate", G="glass", L="glowstone_dust"), pane_edge="brass_plate", light=13),
    Material("sash_window", "Sash Window", ("block",), _r(6, "PGP", "GGG", "PGP", P="birch_planks", G="glass"), "sash", tool="axe", clear=True),
    Material("brass_sash_window", "Brass Sash Window", ("block",), _r(6, "PGP", "GGG", "PGP", P=f"{NS}:brass_plate", G="glass"), "sash", clear=True),
    Material("red_canvas", "Red Canvas", ("block", "stairs", "slab", "upright_slab"), _r(8, "WWW", "WSW", "WWW", W="red_wool", S="string"), tool="axe"),
    Material("lantern_glass", "Lantern Glass", ("block",), _r(4, "HG", "GH", H=f"{NS}:hearth_window", G=f"{NS}:clearglass"), "lantern", "lantern_side", clear=True, light=13),
    Material("crimson_canvas", "Crimson Canvas", ("block", "slab", "upright_slab"), _r(8, "CCC", "CDC", "CCC", C=f"{NS}:red_canvas", D="black_dye"), tool="axe"),
    Material("teal_canvas", "Teal Canvas", ("block", "slab", "upright_slab"), _r(8, "WWW", "WDW", "WWW", W="cyan_wool", D="black_dye"), tool="axe"),
    Material("ochre_canvas", "Ochre Canvas", ("block", "slab", "upright_slab"), _r(8, "WWW", "WDW", "WWW", W="yellow_wool", D="brown_dye"), tool="axe"),
    Material("red_canvas_seam", "Red Canvas Seam", ("block", "slab", "upright_slab"), _r(8, "CCC", "CSC", "CCC", C=f"{NS}:red_canvas", S="string"), "seam", tool="axe"),
    Material("studded_steel_chain", "Studded Steel Chain", ("block",), _r(4, "N", "I", "N", N="iron_nugget", I=f"{NS}:bolted_steel"), "chain", stone_tool=True),
    Material("brass_lantern", "Brass Lantern", ("block",), _r(1, "NNN", "NTN", "NNN", N="gold_nugget", T="torch"), "hung_lantern", light=15),
    Material("cream_plaster", "Cream Plaster", ("block", "upright_slab"), _r(8, "CSC", "SCS", "CSC", C="calcite", S="smooth_sandstone")),
    *(Material(f"pegged_{wood}", f"Pegged {title}", FAMILY, _r(8, "PPP", "PSP", "PPP", P=f"{wood}_planks", S="stick"), tool="axe", wide=8) for wood, title in (("spruce", "Spruce"), ("dark_oak", "Dark Oak"), ("oak", "Oak"))),
    Material("oxblood_panel", "Oxblood Panel", ("block",), _r(8, "PPP", "PDP", "PPP", P="dark_oak_planks", D="red_dye"), tool="axe"),
    Material("deepslate_tile", "Deepslate Tile", ("upright_slab",), base="minecraft:deepslate_tiles", cut_skin="minecraft:block/deepslate_tiles"),
    Material("copper_shingle", "Copper Shingle", ("upright_slab",), end="create:block/copper/copper_roof_top", stone_tool=True, base="create:waxed_copper_shingles", cut_skin="create:block/copper/copper_shingles"),
    Material("weathered_copper_shingle", "Weathered Copper Shingle", ("upright_slab",), end="create:block/copper/weathered_copper_roof_top", stone_tool=True, base="create:waxed_weathered_copper_shingles", cut_skin="create:block/copper/weathered_copper_shingles"),
    Material("gun_coil", "Gun Coil", ("block",), _r(4, "CRC", "III", C="copper_ingot", R="redstone", I=f"{NS}:blackened_iron"), "coil", stone_tool=True),
    Material("gun_coil_half", "Gun Coil Half", ("block",), Recipe(("B",), {"B": f"{NS}:gun_coil"}, 2), "half_coil", stone_tool=True),
    Material("clock_face", "Clock Face", ("block",), _r(1, " B ", "BCB", " B ", B=f"{NS}:riveted_bronze", C="clock"), "clock"),
    Material("great_clock_face", "Great Clock Face", ("block",), _r(1, "CCC", "CGC", "CCC", C=f"{NS}:clock_face", G="glowstone"), "great_clock", light=9),
    Material("fishing_net", "Fishing Net", ("block",), _r(4, "SRS", "SSS", "SSS", S="string", R="red_dye"), "net", tool="axe", clear=True),
)
TOUCHING = (   # materials whose blocks go on in each other's picture, so their textures have pixels of one size (D-084)
    ("forge_lava", "forge_lava_stream"),
    ("forged_steel", "cog_crest"),
    ("hearth_window", "lantern_glass"),
    ("petal_glass", "petal_glass_vein"),
    ("red_canvas", "red_canvas_seam"),
)
DRAWN_TOGETHER = (   # textures that code of the game, not a model, puts on one thing; `test_texture_sizes` holds them against the Java files
    ("dusk_plate", "dusk_rib", "fiorwing_pale", "fiorwing_pane", "gold_trim", "white_ceramic"),   # the wing and its drum
    ("gold_trim", "white_ceramic"),   # an armour plate of gilded ceramic
)
SHAPE_RECIPES = {"slope": (("X ", "XX"), 6), "wedge": (("XX", "X "), 6), "diagonal": (("  X", " X ", "X  "), 6), "upright_diagonal": (("X  ", " X ", "  X"), 6), "steep_slope": (("X ", "X ", "XX"), 8), "shallow_slope": (("X  ", "XXX"), 8), "stairs": (("X  ", "XX ", "XXX"), 4), "slab": (("XXX",), 6), "upright_slab": (("X", "X", "X"), 6), "wall": (("XXX", "XXX"), 6), "trapdoor": (("XX", "XX"), 4), "pane": (("XXX", "XXX"), 16), "panel": (("XXX", "XXX"), 16)}
CUT = {"slope": 2, "wedge": 2, "diagonal": 2, "upright_diagonal": 2, "stairs": 1, "slab": 2, "upright_slab": 2, "wall": 1, "trapdoor": 1, "steep_slope": 2, "shallow_slope": 2}   # shapes a stonecutter also makes
TONES = ("calm", "amber", "gold")
# Pieces of a vein, and each as seen from behind.
VEINS = {f"{a}_{k}": f"{b}_{k}" for a, b in (("left", "right"), ("right", "left")) for k in range(1, 5)} | {k: k for k in ("point_down", "arms_down", "point_up", "arms_up")}
WINDOW_PATTERNS = 6
GALLERY = ("",) * 7 + ("_left", "_right", "_bright")   # gallery windows as likely as each other: the usual one, one light out, one brighter
RUNES = ("flame", "helm", "shield", "keep", "gear", "mountain", "pickaxe", "bell")


def block_id(m: Material, shape: str) -> str:
    return m.id if shape == "block" else f"{_one(m.id)}_{shape}"


def full_block(m: Material) -> str:
    return m.base or f"{NS}:{m.id}"


def _one(name: str) -> str:
    """Bricks lose their plural before a shape, as in vanilla: brick stairs, brick wall."""
    return name.removesuffix("s") if name.lower().endswith("bricks") else name


def ids() -> list[str]:
    return [block_id(m, s) for m in BLOCKS for s in m.shapes]


def lights(m: Material) -> dict[str, int]:
    """Light level by state, such as `heat=2`; one entry without a name if it never changes."""
    if m.cube in STATES:
        name, levels, _ = STATES[m.cube]
        return {f"{name}={value}": level for value, level in levels.items()}
    if m.cube == "fitting":
        return block_meshes.lights(m.id)
    if m.cube == "great_clock":   # the middle one of its nine parts lights the others
        return {f"part={p}": m.light * (p == 4) for p in range(9)}
    return {"": m.light}


_SIDES = ("north", "east", "south", "west")
# Turns of a model whose front is north and whose head is up, by the front and the head they give, as in vanilla's jigsaw block.
ORIENTATIONS = {f"{side}_up": (0, 90 * i) for i, side in enumerate(_SIDES)} | {f"down_{side}": (90, 90 * i) for i, side in enumerate(_SIDES)} | {f"up_{side}": (270, 90 * i + 180) for i, side in enumerate(_SIDES)}
FROM_UP = {"up": (0, 0), "down": (180, 0), "north": (90, 0), "east": (90, 90), "south": (90, 180), "west": (90, 270)}   # turns of a model that points up
SHAPE_DEFAULTS: dict[str, dict[str, str]] = {
    "block": {}, "stairs": {"facing": "north", "half": "bottom", "shape": "straight"}, "slab": {"type": "bottom"}, "upright_slab": {"side": "north"}, "wall": dict.fromkeys(_SIDES, "none") | {"up": "true"},
    "pane": dict.fromkeys(_SIDES, "false"), "trapdoor": {"facing": "north", "half": "bottom", "open": "false", "powered": "false"}, "panel": {"facing": "north"},
    "diagonal": {"facing": "north"}, "upright_diagonal": {"facing": "north"}, "slope": {"facing": "north", "half": "bottom"}, "wedge": {"facing": "north", "half": "full"}, "steep_slope": {"facing": "north", "half": "lower"}, "shallow_slope": {"facing": "north", "half": "lower"},
}


def default_state(m: Material, shape: str) -> dict[str, str]:
    """All properties of a newly placed block, water aside. A GameTest holds this against the registry."""
    look = {STATES[m.cube][0]: STATES[m.cube][2]} if m.cube in STATES else {"column": {"axis": "y"}, "tank": {"axis": "y", "boiling": "false"}, "hoop": {"axis": "y"}, "crest": {"facing": "north", "part": "0"}, "foot": {"facing": "down"}, "framed": {"facing": "north"}, "lantern": {"facing": "north"}}.get(m.cube, {}) if shape == "block" else {}
    if m.cube == "vein":
        look |= {"axis": "z", "vein": "point_down"}
    if m.cube in ("band", "half_band"):
        look |= {"color": "blue"}
    if m.cube in ("line", "band", "trim"):
        look |= dict.fromkeys(("up", *_SIDES), "false") | {"down": "true"}
    if m.cube in ("half_line", "half_band", "half_trim"):
        look |= {"face": "down", "side": "north", "corner": "false"}
    if m.cube in ("coil", "half_coil"):
        look |= {"facing": "up", "along": "z"}
    if m.cube == "stream":
        look |= {"facing": "north"}
    if m.cube == "fitting":
        look |= {"crystal_spire": {"facing": "up", "part": "shaft"}, "cut_crystal": {"facing": "up"}, "crystal_blade": {"facing": "north", "turned": "false", "part": "bud"}, **{name: {"facing": "north", "mirrored": "false", "piece": "0"} for name in block_meshes.ROUND}, "ceramic_barrel": {"facing": "north", "part": "tube"}, "petal_hinge": {"axis": "y", "part": "axle"}}[m.id]
    if m.cube == "rune":
        look |= {"orientation": "north_up", "sign": "flame"}
    if m.cube == "lit" and shape == "block":
        look |= {"tone": "calm"}
    if m.cube == "lights":   # by hand, a lower half starts blue and all else white
        look = {"lights": "blue" if shape == "steep_slope" else "white"}
    if m.cube == "seam":
        look |= {"block": {"axis": "y"}, "slab": {"axis": "x"}, "upright_slab": {"seam": "level"}}[shape]
    if m.cube in CLOCKS:
        look = {"facing": "north", "hour": "0", "quarter": "0"} | ({"part": "4"} if m.cube == "great_clock" else {})
    if m.cube == "rungs":
        look |= {"facing": "north"}
    if m.cube == "chain":
        look = {"axis": "y"}
    if m.cube == "hung_lantern":
        look = {"hanging": "false"}
    if m.cube == "sign":
        look = {"facing": "north"} | {"kettle": {"sunk": "0"}, "mugs": {"mugs": "1", "sunk": "0"}, "wood_carving": {"carving": "ship"}}.get(m.id, {})
    if m.cube == "shell":
        look = {"facing": "up", "corner": "0", "part": "base"}
    if m.cube == "net":
        look = {"facing": "north", "form": "heap", "loose": "false"}
    if m.cube == "heat_glass":
        look = {"axis": "z", "gleam": "0"} | dict.fromkeys(("left", "right", "up", "down", "turned"), "false")
    if m.cube == "veil":
        look = dict.fromkeys(_SIDES, "false") | {"north": "true"}
    if m.cube == "glass_floor":
        look = {"axis": "z"} | dict.fromkeys(_SIDES, "false")
    if m.cube == "glass_lid":
        look = {"axis": "z", "riser": "none"} | dict.fromkeys(_SIDES, "false")
    if m.cube == "glass_riser":
        look = {"facing": "north"}
    if m.cube == "glass_pipe":
        look = dict.fromkeys(("up", "down", "ring", "filled"), "false")
    if m.cube == "forge_frame":
        look = {"axis": "z", "opening": "up", "plate": "first"}
    if m.cube == "sash":
        look = {"facing": "north", "curtain": "none"}
    return SHAPE_DEFAULTS[shape] | look


def find(name: str) -> tuple[Material, str] | None:
    """Material and shape of one of these ids, given without its namespace; nothing for our machines."""
    return next(((m, s) for m in BLOCKS for s in m.shapes if block_id(m, s) == name), None)


def _tex(name: str) -> str:
    return name if ":" in name else f"{NS}:block/{name}"


def _by_place(m: Material, model: Json) -> Json:
    """The same shape, with the part of a wide picture that belongs to its place; `client/PictureModel` lays it on."""
    picture = {"all": _tex(m.id), "particle": _tex(m.id)}
    return {"parent": "minecraft:block/block", "loader": f"{NS}:picture", "blocks": m.wide, "textures": picture} | ({"shape": _even(picture)} if m.even else {} if model["parent"] == "minecraft:block/cube_all" else {"shape": model})


def _even(picture: Json) -> Json:
    faces = {side: {"texture": "#all", "cullface": side} for side in ("down", "up", "north", "south", "west", "east")}
    return {"parent": "minecraft:block/block", "textures": picture, "elements": [{"from": [0, 0, 0], "to": [16, 16, 16], "shade": False, "faces": faces}]}


def _rimmed(m: Material, model: Json) -> Json:
    """The same model with a rim where the material ends; `client/RimModel` lays it on."""
    return {"parent": "minecraft:block/block", "loader": f"{NS}:rimmed", "textures": {"rim": _tex(f"{m.id}_rim"), "particle": _tex(m.id)}, "base": model}


def _use(model: str, x: int = 0, y: int = 0, lock: bool = False, weight: int = 0) -> Json:
    out: Json = {"model": _tex(model)}
    for key, turn in (("x", x % 360), ("y", y % 360)):
        if turn:
            out[key] = turn
    if lock and len(out) > 1:
        out["uvlock"] = True
    return out | ({"weight": weight} if weight else {})


def _model(parent: str, textures: dict[str, str], clear: bool = False) -> Json:
    out: Json = {"parent": f"minecraft:block/{parent}"}
    if clear:
        out["render_type"] = "minecraft:translucent"
    return out | {"textures": {k: _tex(v) for k, v in textures.items()}}


WATER, WATER_WIDE = "quench_water", 8   # the moving picture behind the glass, and how many blocks it covers each way


# --- Blockstates and models by shape ----------------------------------------------------------------


def _cube(m: Material) -> tuple[Json, dict[str, Json]]:
    if m.cube == "column":
        skin = {"end": m.end, "side": m.id}
        models = {m.id: _model("cube_column", skin, m.clear), f"{m.id}_horizontal": _model("cube_column_horizontal", skin, m.clear)}
        return {"variants": {"axis=x": _use(f"{m.id}_horizontal", 90, 90), "axis=y": _use(m.id), "axis=z": _use(f"{m.id}_horizontal", 90)}}, models
    if m.cube == "tank":   # moving water behind the glass, which is a column as above; see `client/TankModel`
        glass = {"end": m.end, "side": f"{m.id}_glass"}
        def tank(form: str, water: str) -> Json:
            return {"parent": "minecraft:block/block", "loader": f"{NS}:tank", "blocks": WATER_WIDE, "textures": {"water": _tex(water), "side": _tex(m.id), "particle": _tex(m.id)}, "shape": _model(form, glass, True)}
        turns = {"x": ("_horizontal", 90, 90), "y": ("", 0, 0), "z": ("_horizontal", 90, 0)}
        variants = {f"axis={a},boiling={b}": _use(m.id + end + ("_boiling" if b == "true" else ""), x, y) for a, (end, x, y) in turns.items() for b in ("false", "true")}
        return {"variants": variants}, {m.id + end + state: tank(f"cube_column{end}", WATER + state) for end in ("", "_horizontal") for state in ("", "_boiling")}
    if m.cube == "foot":   # drawn standing on its foot, then turned towards `facing`
        turns = {"down": (0, 0), "up": (180, 0), "north": (270, 0), "east": (270, 90), "south": (270, 180), "west": (270, 270)}
        return {"variants": {f"facing={f}": _use(m.id, x, y) for f, (x, y) in turns.items()}}, {m.id: _seam_model(m)}
    if m.cube == "heat":
        return {"variants": {f"heat={h}": _use(f"{m.id}_{h}") for h in range(4)}}, {f"{m.id}_{h}": _model("cube_all", {"all": f"{m.id}_{h}"}) for h in range(4)}
    if m.cube == "glimmer":   # never quite dark, though it lights nothing
        faces = {f: {"texture": "#all", "cullface": f} for f in ("down", "up", *_SIDES)}
        glow = {"neoforge_data": {"block_light": m.shine, "sky_light": 0, "ambient_occlusion": True}}
        return {"variants": {"": _use(m.id)}}, {m.id: {"parent": "minecraft:block/block", "textures": {"all": _tex(m.id), "particle": _tex(m.id)}, "elements": [{"from": [0, 0, 0], "to": [16, 16, 16], "faces": faces} | glow]}}
    if m.cube == "temper":
        return {"variants": {f"temper={t}": _use(f"{m.id}_{t}") for t in TEMPERS}}, {f"{m.id}_{t}": _model("cube_all", {"all": f"{m.id}_{t}"}) for t in TEMPERS}
    if m.cube == "strake":   # a plank's ends are open; where one ends stands a block with a joint
        return {"variants": {f"plank={k}": _use(f"{m.id}_{k}") for k in PLANKS}}, {f"{m.id}_{k}": _model("cube_all", {"all": f"{m.id}_{k}"}) for k in PLANKS}
    if m.cube == "hoop":   # never turned: the client joins its sides by the axis it reads from the state
        return {"variants": {f"axis={a}": _use(m.id) for a in "xyz"}}, {m.id: _model("cube_all", {"all": m.id})}
    if m.cube == "crest":   # never turned either, so that its other sides join the steel beside them
        ways = ("down", "up", *_SIDES)
        steel = _tex("forged_steel_blue")
        models: dict[str, Json] = {f"{m.id}_{way}_{n}": {"parent": "minecraft:block/cube", "textures": dict.fromkeys((*ways, "particle"), steel) | {way: _tex(f"{m.id}_{n}")}} for way in ways for n in range(CREST)}
        return {"variants": {f"facing={way},part={n}": _use(f"{m.id}_{way}_{n}") for way in ways for n in range(CREST)}}, models
    if m.cube == "lit":
        look = {"lit=false": f"{m.id}_off"} | {f"lit=true,tone={t}": m.id if t == "calm" else f"{m.id}_{t}" for t in TONES}
        return {"variants": {state: _use(n) for state, n in look.items()}}, {n: _model("cube_all", {"all": n}) for n in look.values()}
    if m.cube == "tone":
        names = [f"{m.id}_{t}{g}" for t in TONES for g in ("", "_glint")]
        return {"variants": {f"tone={t}": _glints(f"{m.id}_{t}") for t in TONES}}, {n: _model("cube_all", {"all": n}, m.clear) for n in names}
    if m.cube == "seam":   # a stripe along the middle of the four sides, as grain runs along a log
        plain = m.id.removesuffix("_seam")
        def striped(sides: tuple[str, ...], **turn: int) -> Json:
            faces = {f: {"texture": "#seam", "cullface": f} | turn if f in sides else {"texture": "#all", "cullface": f} for f in ("down", "up", *_SIDES)}
            return {"parent": "minecraft:block/block", "textures": {"all": _tex(plain), "seam": _tex(m.id), "particle": _tex(plain)}, "elements": [{"from": [0, 0, 0], "to": [16, 16, 16], "faces": faces}]}
        return {"variants": {"axis=x": _use(m.id), "axis=y": _use(f"{m.id}_upright"), "axis=z": _use(m.id, 0, 90)}}, {m.id: striped(("down", "up", "north", "south")), f"{m.id}_upright": striped(_SIDES, rotation=90)}
    if m.cube == "lamps":   # the game picks a pattern by position, so a long wall shows no repeats
        names = [f"{m.id}_{k}" for k in range(WINDOW_PATTERNS)]
        return {"variants": {"": [_use(n) for n in names]}}, {n: _lamp_model(n) for n in names}
    if m.cube in ("line", "half_line"):   # the model itself looks at the state and the neighbours; see `client/line`
        levels = STATES[m.cube][1]
        return {"variants": {f"glow={g}": _use(f"crystal_conduit_{g}") for g in levels}}, {f"crystal_conduit_{g}": _line_model(g) for g in levels} if m.cube == "line" else {}
    if m.cube == "stream":   # the model turns with `facing` and counts its neighbours; see `client/StreamModel.java`
        pictures = {k: _tex(f"{m.id}_{k}") for k in ("run", "fall", "thread", "flakes")}
        return {"variants": {f"facing={f}": _use(m.id) for f in _SIDES}}, {m.id: {"parent": "minecraft:block/block", "loader": f"{NS}:stream", "length": 8, "light": 15, "textures": pictures | {"particle": pictures["thread"]}}}
    if m.cube == "crust":   # a picture 16 blocks wide, of which the model shows the part that belongs to its place
        shine = {"lake": {"light": 15}, "rim": {"light": 9}, "set": {}, "furnace": {"blocks": 4, "light": 15}, "blaze": {"blocks": 4, "light": 15}}
        return {"variants": {f"crust={c}": _use(f"{m.id}_{c}") for c in shine}}, {f"{m.id}_{c}": {"parent": "minecraft:block/block", "loader": f"{NS}:picture", "blocks": 16} | light | {"textures": {"all": _tex(f"{m.id}_{c}"), "particle": _tex(f"{m.id}_{c}")}} for c, light in shine.items()}
    if m.cube in ("band", "half_band"):   # the same rail, and on it a light whose brightness hangs on its level; unlit it takes the light around it
        levels = STATES[m.cube][1]
        def band(color: str, g: str) -> Json:
            alone = {"wide": 8, "bare": 6}.get(m.id.partition("_")[0], 0)   # no rail under it
            glow = {"width": alone, "height": 1, "texture": "glow"} if alone else {"width": 4, "height": 2, "texture": "glow"}
            layers = ([] if alone else [{"width": 6, "height": 1, "texture": "rail"}]) + [glow | ({"light": 14} if int(g) else {})]
            textures = {"glow": _tex(f"{color}_light_band_{g}"), "particle": _tex(f"{color}_light_band_5")} | ({} if alone else {"rail": _tex("ceramic_plain")})
            return {"parent": "minecraft:block/block", "loader": f"{NS}:line", "layers": layers, "textures": textures}
        name = {color: m.id.removesuffix("_half").replace("blue", color) for color in BANDS}
        return {"variants": {f"color={c},glow={g}": _use(f"{name[c]}_{g}") for c in BANDS for g in levels}}, {f"{name[c]}_{g}": band(c, g) for c in BANDS for g in levels} if m.cube == "band" else {}
    if m.id.startswith("light_band"):   # a pale rail, and on it the light, always equally bright
        rail, glow = _tex("ceramic_plain"), _tex("light_band")
        return {"variants": {"": _use("light_band")}}, {} if m.cube == "half_trim" else {"light_band": {"parent": "minecraft:block/block", "loader": f"{NS}:line", "layers": [{"width": 6, "height": 1, "texture": "rail"}, {"width": 4, "height": 2, "texture": "glow", "light": 15}], "textures": {"rail": rail, "glow": glow, "particle": glow}}}
    if m.cube in ("trim", "half_trim"):
        color = _tex("gold_plain" if m.id.startswith("gold") else "vermilion_plain")
        return {"variants": {"": _use(m.id)}}, {m.id: {"parent": "minecraft:block/block", "loader": f"{NS}:line", "layers": [{"width": 2 if m.id == "gold_hairline" else 6 if m.cube == "trim" else 12, "height": 1, "texture": "paint"}], "textures": {"paint": color, "particle": color}}}
    if m.cube == "fitting":
        turns: dict[str, dict[str, tuple[int, int]]] = {"crystal_spire": {f"facing={f}": t for f, t in FROM_UP.items()}, "cut_crystal": {f"facing={f}": t for f, t in FROM_UP.items()}, "ceramic_barrel": {f"facing={f}": t for f, t in FROM_UP.items()}, "petal_hinge": {"axis=x": (90, 90), "axis=y": (0, 0), "axis=z": (90, 0)}}.get(m.id, {"": (0, 0)})
        name = lambda part: f"{m.id}_{part}" if part else m.id
        skin = {"white": "ceramic_plain", "pearl": "pearl_plain", "floor": "pearl_tiles_plain", "gold": "gold_plain", "dark": "conduit_bed", "bore": "bore", "crystal": "crystal_facet", "heart": "conduit_heart_2", "particle": {"petal_hinge": "gold_plain", "round_rim": "pearl_tiles_plain", "round_steps": "pearl_plain", "round_foot": "pearl_plain"}.get(m.id, "ceramic_plain")}
        used = lambda part: {f.material for solid in block_meshes.FITTINGS[m.id][part].solids for f in solid} | {"particle"}
        models = {name(part): {"parent": "minecraft:block/block", "loader": "neoforge:obj", "model": f"{NS}:models/block/{name(part)}.obj", "textures": {k: _tex(v) for k, v in skin.items() if k in used(part)}} for part in block_meshes.FITTINGS[m.id]}
        if m.id == "crystal_blade":   # clear, and it stands in eight ways: four turns of each of two models
            own = lambda part: {"clear": _tex(name(part)), "heart": _tex("conduit_heart_2" if part in ("bud", "foot") else name(part))}   # only the root has a white core
            models = {name(part + end): (v := models[name(part + end)]) | {"render_type": "minecraft:translucent", "textures": v["textures"] | {k: t for k, t in own(part).items() if k in used(part + end)}} for part in block_meshes.BLADE for end in ("", "_turned")}
            return {"variants": {f"facing={side},part={part},turned={str(bool(end)).lower()}": _use(name(part + end), 0, 90 * i) for i, side in enumerate(_SIDES) for part in block_meshes.BLADE for end in ("", "_turned")}}, models
        if m.id in block_meshes.ROUND:
            return {"variants": {f"facing={side},mirrored={str(bool(end)).lower()},piece={piece}": _use(name(f"{piece}{end}"), 0, 90 * i) for i, side in enumerate(_SIDES) for piece in range(len(block_meshes.PIECES[m.id])) for end in ("", "_mirrored")}}, models
        return {"variants": {",".join(k for k in (turn, f"part={part}" if part else "") if k): _use(name(part), x, y) for turn, (x, y) in turns.items() for part in block_meshes.FITTINGS[m.id]}}, models
    if m.cube == "lights":   # by position, some blocks have a light out or one that is brighter
        return {"variants": {f"lights={c}": [_use(f"{m.id}_{c}{v}") for v in GALLERY] for c in STATES["lights"][1]}}, {f"{m.id}_{c}{v}": _lamp_model(f"{m.id}_{c}{v}") for c in STATES["lights"][1] for v in GALLERY}
    if m.cube == "vein":
        models = {f"{m.id}_{v}_{t}": _box_model({"front": f"{m.id}_{v}_{t}", "back": f"{m.id}_{VEINS[v]}_{t}", "side": f"petal_glass_{t}"}, True) for v in VEINS for t in TONES}
        return {"variants": {f"axis={a},tone={t},vein={v}": _use(f"{m.id}_{v}_{t}", 0, y) for a, y in (("z", 0), ("x", 90)) for v in VEINS for t in TONES}}, models
    if m.cube == "inlay":   # lit, it shines at full strength in just the colors of its texture; at rest it only glimmers
        shine = {"dark": {}, "dull": _shining(6), "lit": _shining(15)}
        faces = {f: {"texture": "#all", "cullface": f} for f in ("down", "up", *_SIDES)}
        models = {f"{m.id}_{glow}": {"parent": "minecraft:block/block", "textures": {"all": _tex(f"{m.id}_{glow}"), "particle": _tex(f"{m.id}_{glow}")}, "elements": [{"from": [0, 0, 0], "to": [16, 16, 16], "faces": faces} | extra]} for glow, extra in shine.items()}
        return {"variants": {f"glow={glow}": _use(f"{m.id}_{glow}") for glow in shine}}, models
    if m.cube in ("coil", "half_coil"):
        return _coil(m)
    if m.cube in CLOCKS:
        return _clock(m)
    if m.cube == "rungs":
        return _ladder(m)
    if m.cube == "chain":
        return {"variants": {"axis=x": _use(m.id, 90, 90), "axis=y": _use(m.id), "axis=z": _use(m.id, 90)}}, {m.id: _chain(m)}
    if m.cube == "set_lamp":
        return {"variants": {"": _use(m.id)}}, {m.id: _set_lamp(m)}
    if m.cube == "hung_lantern":   # the shape of the game's own lantern
        models = {name: {"parent": f"minecraft:block/template_{of}", "render_type": "minecraft:cutout", "textures": {"lantern": _tex(m.id)}} for name, of in ((m.id, "lantern"), (f"{m.id}_hanging", "hanging_lantern"))}
        return {"variants": {"hanging=false": _use(m.id), "hanging=true": _use(f"{m.id}_hanging")}}, models
    if m.cube == "sign":
        variants, models = store_signs.models(m.id)
        return {"variants": {state: _use(*uses[0]) if len(uses) == 1 else [_use(*u) for u in uses] for state, uses in variants.items()}}, models
    if m.cube == "shell":
        models = {f"{m.id}_{part}_{c}": gun_shell.quarter(part, c) for part in gun_shell.LAYERS for c in range(4)}
        return {"variants": {f"corner={c},facing={f},part={part}": _use(f"{m.id}_{part}_{c}", x, y) for f, (x, y) in FROM_UP.items() for part in gun_shell.LAYERS for c in range(4)}}, models
    if m.cube == "net":
        return {"variants": {f"facing={side},form={form}": _use(f"{m.id}_{form}", 0, 90 * i) for i, side in enumerate(_SIDES) for form in NET_FORMS}}, {f"{m.id}_{form}": _net_model(form) for form in NET_FORMS}
    if m.cube == "heat_glass":   # drawn by its state and its place, see `client/HeatGlassModel`; the tools read here which states there are
        return {"variants": {f"axis={axis},gleam={gleam}": _use(m.id) for axis in "xz" for gleam in range(4)}}, {m.id: {"parent": "minecraft:block/block", "loader": f"{NS}:heat_glass", "kindled": m.id.startswith("kindled"), "textures": {"glass": _tex("heat_glass"), "frame": _tex("heat_glass_frame"), "particle": _tex("forge_frame_side")} | ({"amber": _tex(m.id)} if m.light else {})}}
    if m.cube == "glass_floor":
        return _glass_floor(m)
    if m.cube == "glass_lid":
        return _glass_lid(m)
    if m.cube == "glass_riser":
        return {"variants": {f"facing={side}": _use(m.id, 0, 90 * i) for i, side in enumerate(_SIDES)}}, {m.id: _glazed(heat_glass.riser_elements(0), "heat_glass_lid", "forge_frame_side")}
    if m.cube == "glass_pipe":
        return _glass_pipe(m)
    if m.cube == "forge_frame":
        return _forge_frame(m)
    if m.cube == "sash":   # the model turns with `facing` and joins its neighbours; see `client/SashModel.java`
        frame = _tex("sash_paint" if m.id == "sash_window" else "sash_brass")
        skin = lambda c: {"frame": frame, "glass": _tex("sash_glass"), "glint": _tex("sash_glint"), "particle": frame} | ({} if c == "none" else {"curtain": _tex(f"curtain_{c}")})
        return {"variants": {f"curtain={c}": _use(f"{m.id}_{c}") for c in CURTAINS}}, {f"{m.id}_{c}": {"parent": "minecraft:block/block", "loader": f"{NS}:sash", "textures": skin(c)} for c in CURTAINS}
    if m.cube == "rune":
        models = {}
        for sign in RUNES:
            for end in ("", "_lit"):
                plate = _box_model({"front": f"{m.id}_{sign}{end}", "back": m.id, "side": m.id}, False, "north")
                if end:
                    plate["render_type"], plate["textures"]["glow"] = "minecraft:cutout", _tex(f"{m.id}_{sign}_glow")
                    plate["elements"].append({"from": [0, 0, 0], "to": [16, 16, 16], "faces": {"north": {"texture": "#glow", "cullface": "north"}}} | _shining(15))
                models[f"{m.id}_{sign}{end}"] = plate
        return {"variants": {f"lit={str(bool(end)).lower()},orientation={o},sign={sign}": _use(f"{m.id}_{sign}{end}", x, y) for o, (x, y) in ORIENTATIONS.items() for sign in RUNES for end in ("", "_lit")}}, models
    if m.cube == "framed":   # the client joins the picture on its front to that of its neighbours
        model = _box_model({"front": m.id, "back": m.end, "side": m.end}, False)
        model["render_type"], model["textures"]["glow"] = "minecraft:cutout", _tex(f"{m.id}_glow")
        model["elements"].append({"from": [0, 0, 0], "to": [16, 16, 16], "faces": {"south": {"texture": "#glow", "cullface": "south"}}} | _shining(12))   # the pane is softer than a lamp
        return {"variants": {f"facing={f}": _use(m.id, 0, y) for f, y in (("south", 0), ("west", 90), ("north", 180), ("east", 270))}}, {m.id: model}
    if m.cube == "veil":   # the client puts it together from its neighbours; see `client/VeilModel.java`
        return {"variants": {"": _use(m.id)}}, {m.id: {"parent": "minecraft:block/block", "loader": f"{NS}:veil", "textures": {"veil": _tex(m.id), "particle": _tex(m.id)}}}
    if m.cube == "lantern":   # burns to the outside; every side is drawn from its own side only, so from within one sees out through the fire
        return {"variants": {f"facing={f}": _use(m.id, 0, y) for f, y in (("south", 0), ("west", 90), ("north", 180), ("east", 270))}}, {m.id: _lantern(m, ("north", *_ENDS))}
    if m.shine:
        return {"variants": {"": _use(m.id)}}, {m.id: _lit(m, {"glass": m.id}, (0, 0, 0), (16, 16, 16), {f: ("glass", 0, 16) for f in ("down", "up", *_SIDES)})}
    return {"variants": {"": _use(m.id)}}, {m.id: _model("cube_all", {"all": m.id}, m.clear)}


def _coil(m: Material) -> tuple[Json, dict[str, Json]]:
    """The winding on its plate as it looks up, for a barrel that runs north and one that runs east; the other states are these turned. Its two ends lie at
    the edge of the block, where the next winding goes on. A barrel that would run the way the block looks does not exist, and is drawn like another."""
    back, models, variants = 8 if m.cube == "half_coil" else 0, {}, {}
    turns = {"up": (0, 0, "x"), "down": (180, 0, "x"), "north": (90, 0, "x"), "south": (90, 180, "x"), "east": (90, 90, "z"), "west": (90, 270, "z")}   # and what becomes of the barrel that runs east
    for glow in STATES[m.cube][1]:
        for way in ("north", "east"):
            low, high = ([0, 12, 3], [16, 15.5, 13]) if way == "north" else ([3, 12, 0], [13, 15.5, 16])
            ends = ("west", "east") if way == "north" else ("north", "south")
            hidden = lambda f: {"cullface": f} if f not in ("up", "down") or f == "down" and not back else {}
            plate = {f: {"texture": "#plate", "uv": [0, 0, 16, 16] if f in ("up", "down") else [0, 4, 16, 16 - back]} | hidden(f) for f in ("down", "up", *_SIDES)}
            winding = {f: {"texture": "#winding", "uv": [3, 0, 13, 3.5], "cullface": f} if f in ends else {"texture": "#winding", "uv": [0, 0, 3.5, 16], "rotation": 90} for f in _SIDES}   # its long sides show the blue edge
            winding["up"] = {"texture": "#winding", "uv": [3, 0, 13, 16]} | ({"rotation": 90} if way == "north" else {})
            shine = _shining({"1": 7, "2": 10, "3": 13, "4": 15}[glow]) if glow != "0" else {}
            models[f"{m.id}_{glow}_{way}"] = {"parent": "minecraft:block/block", "textures": {"plate": _tex("gun_coil_plate"), "winding": _tex(f"gun_coil_winding_{glow}"), "particle": _tex("gun_coil_plate")},
                                              "elements": [{"from": [0, back, 0], "to": [16, 12, 16], "faces": plate}, {"from": low, "to": high, "faces": winding} | shine]}
        for facing, (x, y, east) in turns.items():
            for along in "xyz":
                variants[f"along={along},facing={facing},glow={glow}"] = _use(f"{m.id}_{glow}_{'east' if along == east else 'north'}", x, y)
    return {"variants": dict(sorted(variants.items()))}, models


_ENDS = ("west", "east")   # the narrow sides of a burning window that looks south


def _glass_floor(m: Material) -> tuple[Json, dict[str, Json]]:
    """Sixteen models of a strip from north to south, by the sides to which it goes on, and the same turned for one from west to east."""
    variants, models = {}, {}
    for bits in range(16):
        on = {side: bool(bits >> i & 1) for i, side in enumerate(_SIDES)}
        name = f"{m.id}_{''.join(s[0] for s in _SIDES if on[s]) or 'alone'}"
        skin = {"glass": _tex(m.id), "iron": _tex("forge_frame_side"), "frame": _tex("heat_glass_frame"), "particle": _tex("forge_frame_side")}
        parts = heat_glass.floor_elements(on)
        layer = lambda look, part: {"parent": "minecraft:block/block", "render_type": f"minecraft:{look}", "textures": skin, "elements": parts[part]}
        models[name] = {"parent": "minecraft:block/block", "loader": "neoforge:composite", "textures": {"particle": skin["particle"]}, "children": {"iron": layer("solid", "iron"), "glass": layer("translucent", "glass")}}
        for axis, turn in (("z", 0), ("x", 1)):
            state = ",".join(sorted([f"axis={axis}", *(f"{_SIDES[(i + turn) % 4]}={str(on[side]).lower()}" for i, side in enumerate(_SIDES))]))
            variants[state] = _use(name, 0, 90 * turn)
    return {"variants": dict(sorted(variants.items()))}, models


def _glazed(parts: dict[str, list[Json]], glass: str, metal: str) -> Json:
    """Metal, and see-through glass in it."""
    skin = {"glass": _tex(glass), "iron": _tex(metal), "bronze": _tex(metal), "particle": _tex(metal)}
    layer = lambda look, part: {"parent": "minecraft:block/block", "render_type": f"minecraft:{look}", "textures": skin, "elements": parts[part]}
    return {"parent": "minecraft:block/block", "loader": "neoforge:composite", "textures": {"particle": skin["particle"]}, "children": {"iron": layer("solid", "iron"), "glass": layer("translucent", "glass")}}


def _glass_lid(m: Material) -> tuple[Json, dict[str, Json]]:
    """The lid by the sides to which it goes on, and the riser that may stand on it."""
    parts, models = [], {f"{m.id}_riser": _glazed(heat_glass.riser_elements(heat_glass.THICK), m.id, "forge_frame_side")}
    for bits in range(16):
        on = {side: bool(bits >> i & 1) for i, side in enumerate(_SIDES)}
        name = f"{m.id}_{''.join(s[0] for s in _SIDES if on[s]) or 'alone'}"
        models[name] = _glazed(heat_glass.lid_elements(on), m.id, "forge_frame_side")
        for axis, turn in (("z", 0), ("x", 1)):
            parts.append({"when": {"axis": axis, "riser": "|".join(("none", *_SIDES))} | {_SIDES[(i + turn) % 4]: str(on[side]).lower() for i, side in enumerate(_SIDES)}, "apply": _use(name, 0, 90 * turn)})
    parts += [{"when": {"riser": side}, "apply": _use(f"{m.id}_riser", 0, 90 * i)} for i, side in enumerate(_SIDES)]
    return {"multipart": parts}, models


def _glass_pipe(m: Material) -> tuple[Json, dict[str, Json]]:
    """A pipe by whether it goes on above and below and has a ring; the stroke of light lies on its upper end only."""
    variants, models = {}, {}
    for up, down, ring in ((u, d, r) for u in (False, True) for d in (False, True) for r in (False, True)):
        name = m.id + "".join(word for word, there in (("_up", up), ("_down", down), ("_ring", ring and down)) if there)
        models[name] = _glazed(heat_glass.pipe_elements(up, down, ring), "heat_glass_lid" if up else m.id, "heat_glass_ring")
        for filled in ("false", "true"):
            variants[f"down={str(down).lower()},filled={filled},ring={str(ring).lower()},up={str(up).lower()}"] = _use(name)
    return {"variants": variants}, models


def _forge_frame(m: Material) -> tuple[Json, dict[str, Json]]:
    """Iron round a forge window, the same from both sides. The picture on the back is that of the other hand, so the bronze lies along the opening there too."""
    hands, plates = {"left": "right", "right": "left"}, {"first": "second", "second": "first"}
    models = {f"{m.id}_corner": _box_model({"front": "forge_frame_corner", "back": "forge_frame_corner", "side": "forge_frame_side"}, False)}
    for way in ("up", "down", "left", "right"):
        for plate in plates:
            back = f"{hands.get(way, way)}_{plate if way in hands else plates[plate]}"
            models[f"{m.id}_{way}_{plate}"] = _box_model({"front": f"forge_frame_{way}_{plate}", "back": f"forge_frame_{back}", "side": "forge_frame_side"}, False)
    openings = {way: way for way in ("up", "down", "left", "right")} | dict.fromkeys(("up_left", "up_right", "down_left", "down_right"), "corner")
    use = lambda part, plate, y: _use(f"{m.id}_{part}" + ("" if part == "corner" else f"_{plate}"), 0, y)
    return {"variants": {f"axis={axis},opening={opening},plate={plate}": use(part, plate, y) for axis, y in (("z", 0), ("x", 90)) for opening, part in openings.items() for plate in plates}}, models


def _lantern(m: Material, clear: tuple[str, ...]) -> Json:
    """Fire and iron, and the clear pane on the sides `clear`. On a narrow side the client shows only one of the two; see `JoinedBlocks.Burning`."""
    full, skin = {"from": [0, 0, 0], "to": [16, 16, 16]}, {"front": _tex("hearth_window"), "side": _tex(m.end), "pane": _tex(m.id), "particle": _tex("hearth_window")}
    part = lambda layer, sides: {"parent": "minecraft:block/block", "render_type": f"minecraft:{layer}", "textures": skin, "elements": [full | {"faces": {f: {"texture": f"#{t}", "cullface": f} for f, t in sides.items()}}]}
    return {"parent": "minecraft:block/block", "loader": "neoforge:composite", "textures": {"particle": skin["particle"]},
            "children": {"fire": part("cutout_mipped", {"south": "front"} | dict.fromkeys(("down", "up", *_ENDS), "side")), "pane": part("translucent", dict.fromkeys(clear, "pane"))}}


def _lit(m: Material, textures: dict[str, str], low: tuple[int, int, int], high: tuple[int, int, int], faces: dict[str, tuple[str, int, int]]) -> Json:
    """A see-through box that never looks darker than its own glow. `faces`: texture, and the columns of it, on each side; the ends show a strip as deep as the box."""
    at = {"north": (2, 0), "south": (2, 16), "west": (0, 0), "east": (0, 16), "down": (1, 0), "up": (1, 16)}
    out: Json = {}
    for side, (skin, first, last) in faces.items():
        axis, edge = at[side]
        out[side] = {"uv": [first, 0, last, 16] if side in _SIDES else [low[0], low[2], high[0], high[2]], "texture": f"#{skin}"}
        if (low if side in ("north", "west", "down") else high)[axis] == edge:
            out[side]["cullface"] = side
    return {"parent": "minecraft:block/block", "render_type": "minecraft:translucent", "textures": {k: _tex(v) for k, v in textures.items()} | {"particle": _tex(next(iter(textures.values())))},
            "elements": [{"from": list(low), "to": list(high), "faces": out} | _shining(m.shine)]}


def _lit_pane(m: Material, name: str) -> dict[str, Json]:
    """The five pieces of a pane two pixels thick; both of its sides carry the picture the right way round, as joined panes need it."""
    skin, ends = {"pane": m.pane_face or m.id, "edge": m.pane_edge}, {"up": ("edge", 0, 0), "down": ("edge", 0, 0)}
    boxes = {"post": ((7, 0, 7), (9, 16, 9), ends),
             "side": ((7, 0, 0), (9, 16, 7), ends | {"north": ("edge", 7, 9), "west": ("pane", 0, 7), "east": ("pane", 9, 16)}),
             "side_alt": ((7, 0, 9), (9, 16, 16), ends | {"south": ("edge", 7, 9), "west": ("pane", 9, 16), "east": ("pane", 0, 7)}),
             "noside": ((7, 0, 7), (9, 16, 9), {"north": ("pane", 7, 9)}), "noside_alt": ((7, 0, 7), (9, 16, 9), {"east": ("pane", 7, 9)})}
    return {f"{name}_{k}": _lit(m, skin, *box) for k, box in boxes.items()}


def _shining(level: int) -> Json:
    """Extra for a part of a model that is never darker than this light level."""
    return {"shade": False, "neoforge_data": {"block_light": level, "sky_light": level, "ambient_occlusion": False}}


def _box_model(skin: dict[str, str], clear: bool, front: str = "south") -> Json:
    """Full block with a picture on one face, and another one or the same material on the rest."""
    faces = {f: {"texture": ({"south": "#front", "north": "#back"} if front == "south" else {"north": "#front", "south": "#back"}).get(f, "#side"), "cullface": f} for f in ("down", "up", "north", "south", "west", "east")}
    look = {"render_type": "minecraft:translucent"} if clear else {}
    return {"parent": "minecraft:block/block"} | look | {"textures": {k: _tex(v) for k, v in (skin | {"particle": skin["side"]}).items()}, "elements": [{"from": [0, 0, 0], "to": [16, 16, 16], "faces": faces}]}


def _lamp_model(name: str) -> Json:
    """Full block whose small lights are drawn a second time at full strength, so they shine in the dark while the wall does not."""
    def cube(skin: str, **extra: Any) -> Json:
        return {"from": [0, 0, 0], "to": [16, 16, 16], "faces": {f: {"texture": skin, "cullface": f} for f in ("down", "up", "north", "south", "west", "east") if skin == "#side" or f not in ("down", "up")}} | extra
    base = cube("#side")
    for f in ("down", "up"):
        base["faces"][f]["texture"] = "#end"
    return {"parent": "minecraft:block/block", "render_type": "minecraft:cutout", "textures": {"side": _tex(name), "lights": _tex(f"{name}_lights"), "end": _tex("dusk_plate"), "particle": _tex("dusk_plate")},
            "elements": [base, cube("#lights", **_shining(15))]}


def _line_model(glow: str) -> Json:
    """Cross-section of a conduit: a dark bed, a crystal on it and a bright heart along its back."""
    shine = {"light": 5 * int(glow)} if int(glow) else {}
    layers = [{"width": 12, "height": 1, "texture": "bed"}, {"width": 8, "height": 2, "texture": "crystal"} | shine, {"width": 4, "height": 3, "texture": "heart"} | shine]
    return {"parent": "minecraft:block/block", "loader": f"{NS}:line", "layers": layers, "textures": {"bed": _tex("conduit_bed"), "crystal": _tex(f"conduit_crystal_{glow}"), "heart": _tex(f"conduit_heart_{glow}"), "particle": _tex("conduit_bed")}}


def _seam_model(m: Material) -> Json:
    """Full block in three layers; the one with the line of heat (pixel rows 13 and 14) shines at full strength in the dark."""
    def layer(low: int, high: int, **extra: Any) -> Json:
        faces = {f: {"texture": "#side", "cullface": f} for f in ("north", "east", "south", "west")}
        faces |= {f: {"texture": "#end", "cullface": f} for f, at in (("down", low == 0), ("up", high == 16)) if at}
        return {"from": [0, low, 0], "to": [16, high, 16], "faces": faces} | extra
    return {"parent": "minecraft:block/block", "textures": {"side": _tex(m.id), "end": _tex(m.end), "particle": _tex(m.end)}, "elements": [layer(0, 1), layer(1, 3, **_shining(15)), layer(3, 16)]}


def _glints(name: str, x: int = 0, y: int = 0) -> list[Json]:
    """The game picks one by position: about one block in eleven carries the glint."""
    return [_use(name, x, y, weight=10), _use(f"{name}_glint", x, y, weight=1)]


def _stairs(m: Material) -> tuple[Json, dict[str, Json]]:
    name, variants = block_id(m, "stairs"), {}
    for facing, turn in FACINGS.items():
        for half in ("bottom", "top"):
            for shape in ("straight", "inner_left", "inner_right", "outer_left", "outer_right"):
                kind, _, side = shape.partition("_")
                y = turn if not side else turn - 90 * (side == "left") if half == "bottom" else turn + 90 * (side == "right")
                variants[f"facing={facing},half={half},shape={shape}"] = _use(name if not side else f"{name}_{kind}", 180 * (half == "top"), y, lock=True)
    skin = dict.fromkeys(("bottom", "side", "top"), m.cut_skin or m.id)
    return {"variants": variants}, {name: _model("stairs", skin), f"{name}_inner": _model("inner_stairs", skin), f"{name}_outer": _model("outer_stairs", skin)}


def _slab(m: Material) -> tuple[Json, dict[str, Json]]:
    name, variants, models = block_id(m, "slab"), {}, {}
    if m.cube == "seam":
        plain = m.id.removesuffix("_seam")
        models = {name + end: _model(parent, {"bottom": m.id, "side": plain, "top": m.id}) for end, parent in (("", "slab"), ("_top", "slab_top"), ("_double", "cube_bottom_top"))}
        return {"variants": {f"axis={axis},type={kind}": _use(name + end, 0, y) for axis, y in (("x", 0), ("z", 90)) for kind, end in (("bottom", ""), ("top", "_top"), ("double", "_double"))}}, models
    for state, end in ((("lit=false,", "_off"), ("lit=true,", "")) if m.cube == "lit" else (("", ""),)):
        whole = m.cut_skin or m.id
        side = m.edge or f"{name}{end}" if m.edge or m.id in ("vermilion_inlay", "crystal_panel", "aged_bronze") else whole  # patterns drawn anew for the low sides
        skin = {"bottom": whole + end, "side": side, "top": whole + end}
        models |= {name + end: _model("slab", skin), f"{name}_top{end}": _model("slab_top", skin)}
        variants |= {f"{state}type=bottom": _use(name + end), f"{state}type=double": _use(whole + end), f"{state}type=top": _use(f"{name}_top{end}")}
    return {"variants": variants}, models | _whole(m)


def _whole(m: Material) -> dict[str, Json]:
    """Two halves of a material with its own cut texture make a block in that texture."""
    if m.base:
        return {block_id(m, "upright_slab") + "_double": _model("cube_column", {"end": m.end or m.cut_skin, "side": m.cut_skin})}
    return {m.cut_skin: _model("cube_all", {"all": m.cut_skin})} if m.cut_skin else {}


def _upright_model(skin: dict[str, str], faces: Json) -> Json:
    return {"parent": "minecraft:block/block", "textures": {k: _tex(v) for k, v in (skin | {"particle": skin["all"]}).items()}, "elements": [{"from": [0, 0, 0], "to": [16, 16, 8], "faces": faces}]}


def _upright_slab(m: Material) -> tuple[Json, dict[str, Json]]:
    """Slab on its edge, standing against `side` of its space; the model stands against the north side."""
    name, skin = block_id(m, "upright_slab"), m.cut_skin or m.id
    faces = {f: {"texture": "#all"} | ({} if f == "south" else {"cullface": f}) for f in ("down", "up", "north", "south", "west", "east")}
    if m.cube == "lit":   # its narrow sides show half a stone, so two halves back to back show a whole one across the border of their blocks
        faces |= {f: faces[f] | {"texture": "#half"} for f in ("east", "west")}
        faces |= {"up": faces["up"] | {"texture": "#half", "uv": [0, 0, 8, 16], "rotation": 90}, "down": faces["down"] | {"texture": "#half", "uv": [8, 0, 16, 16], "rotation": 90}}
        variants, models = {}, {}
        for state, end in (("false", "_off"), ("true", "")):
            models[name + end] = {"parent": "minecraft:block/block", "textures": {"all": _tex(m.id + end), "half": _tex(f"{m.id}_half{end}"), "particle": _tex(m.id + end)}, "elements": [{"from": [0, 0, 0], "to": [16, 16, 8], "faces": faces}]}
            variants |= {f"lit={state},side={side}": _use(name + end, 0, 90 * i) for i, side in enumerate(_SIDES)} | {f"lit={state},side=double": _use(m.id + end)}
        return {"variants": variants}, models
    if m.cube == "seam":
        plain = m.id.removesuffix("_seam")
        striped = lambda turn: _upright_model({"all": plain, "seam": m.id}, faces | {f: faces[f] | {"texture": "#seam"} | turn for f in ("north", "south")})
        variants = {f"seam={seam},side={side}": _use(name + end, 0, 90 * i) for seam, end in (("level", ""), ("upright", "_upright")) for i, side in enumerate(_SIDES)}
        variants |= {"seam=level,side=double": _use(f"{name}_double"), "seam=upright,side=double": _use(f"{m.id}_upright")}
        return {"variants": variants}, {name: striped({}), f"{name}_upright": striped({"rotation": 90}), f"{name}_double": _model("cube_bottom_top", {"side": m.id, "top": plain, "bottom": plain})}
    model = _upright_model({"all": skin}, faces)
    if m.edge:   # one strip of the picture lies along each thin side, with its upper edge at the back of the slab
        strips = {"up": {"uv": [0, 0, 16, 8]}, "down": {"uv": [16, 8, 0, 0]}, "east": {"uv": [0, 0, 16, 8], "rotation": 90}, "west": {"uv": [0, 0, 16, 8], "rotation": 270}}
        model = _upright_model({"all": skin, "edge": m.edge}, faces | {f: faces[f] | {"texture": "#edge"} | strip for f, strip in strips.items()})
    if m.base and m.end:
        model = _upright_model({"all": skin, "end": m.end}, faces | {f: faces[f] | {"texture": "#end"} for f in ("up", "down")})
    variants = {f"side={side}": _use(name, 0, 90 * i, lock=not m.edge) for i, side in enumerate(_SIDES)} | {"side=double": _use(f"{name}_double" if m.base else skin)}
    return {"variants": variants}, {name: model} | _whole(m)


def _wall(m: Material) -> tuple[Json, dict[str, Json]]:
    name = block_id(m, "wall")
    parts: list[Json] = [{"apply": _use(f"{name}_post"), "when": {"up": "true"}}]
    for height, model in (("low", f"{name}_side"), ("tall", f"{name}_side_tall")):
        parts += [{"apply": _use(model, 0, y) | {"uvlock": True}, "when": {side: height}} for side, y in (("north", 0), ("east", 90), ("south", 180), ("west", 270))]
    skin = {"wall": m.id}
    return {"multipart": parts}, {f"{name}_post": _model("template_wall_post", skin), f"{name}_side": _model("template_wall_side", skin), f"{name}_side_tall": _model("template_wall_side_tall", skin), f"{name}_inventory": _model("wall_inventory", skin)}


def _pane(m: Material) -> tuple[Json, dict[str, Json]]:
    name = block_id(m, "pane")
    if m.id == "faeglass":   # the client puts it together from its neighbours; see `client/PaneModel`
        return {"variants": {"": _use(name)}}, {name: {"parent": "minecraft:block/block", "loader": f"{NS}:thin_window", "textures": {"pane": _tex(m.id), "edge": _tex(m.pane_edge), "particle": _tex(m.pane_edge)}}}
    parts: list[Json] = [{"apply": _use(f"{name}_post")}]
    for side, model, y in (("north", "side", 0), ("east", "side", 90), ("south", "side_alt", 0), ("west", "side_alt", 90)):
        parts.append({"apply": _use(f"{name}_{model}", 0, y), "when": {side: "true"}})
    for side, model, y in (("north", "noside", 0), ("east", "noside_alt", 0), ("south", "noside_alt", 90), ("west", "noside", 270)):
        parts.append({"apply": _use(f"{name}_{model}", 0, y), "when": {side: "false"}})
    if m.shine:
        return {"multipart": parts}, _lit_pane(m, name)
    face = m.pane_face or m.id
    skin = {"edge": m.pane_edge, "pane": face}
    models = {f"{name}_{k}": _model(f"template_glass_pane_{k}", {"pane": face} if k.startswith("noside") else skin, m.clear) for k in ("post", "side", "side_alt", "noside", "noside_alt")}
    if m.cube == "tank":   # half a pixel behind the glass on both sides, a sheet of the moving water
        for k, box in (("post", ([7.5, 0, 7.5], [8.5, 16, 8.5])), ("side", ([7.5, 0, 0], [8.5, 16, 7.5]))):
            shape = {"parent": "minecraft:block/block", "textures": {"all": _tex(WATER)}, "elements": [{"from": box[0], "to": box[1], "faces": {f: {"texture": "#all"} for f in _SIDES}}]}
            models[f"{name}_water_{k}"] = {"parent": "minecraft:block/block", "loader": f"{NS}:picture", "blocks": WATER_WIDE, "textures": {"all": _tex(WATER), "particle": _tex(m.id)}, "shape": shape}
        parts += [{"apply": _use(f"{name}_water_post")}] + [{"apply": _use(f"{name}_water_side", 0, 90 * i), "when": {side: "true"}} for i, side in enumerate(_SIDES)]
    return {"multipart": parts}, models


def _trapdoor(m: Material) -> tuple[Json, dict[str, Json]]:
    name, variants = block_id(m, "trapdoor"), {}
    for facing, y in (("north", 0), ("east", 90), ("south", 180), ("west", 270)):
        for half in ("bottom", "top"):
            variants[f"facing={facing},half={half},open=false"] = _use(f"{name}_{half}")
            variants[f"facing={facing},half={half},open=true"] = _use(f"{name}_open", 0, y)
    return {"variants": variants}, {f"{name}_{k}": _model(f"template_trapdoor_{k}", {"texture": m.id}) for k in ("bottom", "top", "open")}


def _panel(m: Material) -> tuple[Json, dict[str, Json]]:
    """Plate three pixels thick against the block behind it; the model looks north."""
    name, variants, models = block_id(m, "panel"), {}, {}
    turns = {"down": (90, 0), "up": (270, 0), "north": (0, 0), "south": (0, 180), "west": (0, 270), "east": (0, 90)}
    faces = {"north": {"uv": [0, 0, 16, 16]}, "south": {"uv": [0, 0, 16, 16], "cullface": "south"}}
    faces |= {f: {"uv": uv, "cullface": f} for f, uv in (("east", [0, 0, 3, 16]), ("west", [13, 0, 16, 16]), ("up", [0, 0, 16, 3]), ("down", [0, 13, 16, 16]))}
    for tone in TONES:
        for facing, (x, y) in turns.items():
            variants[f"facing={facing},tone={tone}"] = _glints(f"{name}_{tone}", x, y)
        for glint in ("", "_glint"):
            skin = _tex(f"{m.id}_{tone}{glint}")
            models[f"{name}_{tone}{glint}"] = {"parent": "minecraft:block/block", "render_type": "minecraft:translucent", "textures": {"glass": skin, "particle": skin},
                                               "elements": [{"from": [0, 0, 13], "to": [16, 16, 16], "faces": {f: v | {"texture": "#glass"} for f, v in faces.items()}}]}
    return {"variants": variants}, models


# Outline of a slope seen from the west, back on the left: depth from the back and height, in blocks.
SLOPES: dict[str, dict[str, tuple[tuple[float, float], ...]]] = {
    "steep_slope": {"lower": ((0, 0), (1, 0), (0.5, 1), (0, 1)), "upper": ((0, 0), (0.5, 0), (0, 1))},
    "shallow_slope": {"lower": ((0, 0), (1, 0), (0, 0.5)), "upper": ((0, 0), (1, 0), (1, 0.5), (0, 1))},
    "slope": {"bottom": ((0, 0), (1, 0), (0, 1)), "top": ((0, 0), (1, 1), (0, 1))},
}
SLOPE_MATERIALS = "".join(f"newmtl {name}\nKa {glow} {glow} {glow}\nKd {shade} {shade} {shade}\nmap_Kd #{'slant' if name in ('steep', 'even', 'under') else name}\n" for name, glow, shade in (("side", 0, 1), ("slant", 0, 1), ("steep", 0, 0.9), ("even", 0, 0.82), ("under", 0, 0.92), ("end", 0, 1), ("lights", 1, 1)))


SLANTS = {"steep_slope": {"lower": ((1, 0), (0.5, 1)), "upper": ((0.5, 0), (0, 1))}, "shallow_slope": {"lower": ((1, 0), (0, 0.5)), "upper": ((1, 0.5), (0, 1))}, "diagonal": {"": ((1, 0), (0, 1))}}   # the slanted face alone, from its foot to its head: how far south, how high


def slope_mesh(shape: str, half: str, lights: bool) -> str:
    """Solid in the OBJ format, which the game needs for a face at this angle; its back is north, and the lights are drawn a second time over the slanted face."""
    outline = SLOPES[shape][half]
    even = shape == "slope"   # 45 degrees: both ends are framed as triangles, by one picture
    slant = "steep" if shape == "steep_slope" else "under" if half == "top" else "even" if even else "slant"
    faces: list[tuple[str, list[tuple[float, float, float]], list[tuple[float, float]]]] = [
        ("side", [(0, y, z) for z, y in outline], [(z, 1 - y) for z, y in outline]),
        ("side", [(1, y, z) for z, y in reversed(outline)], [(1 - z, 1 - y) for z, y in reversed(outline)])]
    if even:
        faces = [("end", corners, [(z, y if half == "top" else 1 - y) for _, y, z in corners]) for _, corners, _ in faces]
    for (z0, y0), (z1, y1) in zip(outline, (*outline[1:], outline[0])):
        corners = [(1, y1, z1), (0, y1, z1), (0, y0, z0), (1, y0, z0)]
        flat = z0 == z1 or y0 == y1
        if z0 == z1 == 0:   # back
            uv = [(1 - x, 1 - y) for x, y, _ in corners]
        elif y0 == y1 == 0:   # underside
            uv = [(x, 1 - z) for x, _, z in corners]
        elif shape != "shallow_slope" and not flat or z0 == z1:
            uv = [(x, 1 - y) for x, y, _ in corners]
        else:
            uv = [(x, z) for x, _, z in corners]
        faces += [(name, corners, uv) for name in (("side",) if flat else (slant, "lights") if lights else (slant,))]
    out, count = ["# Generated by scripts/building_blocks.py", "mtllib slope.mtl"], 0
    for material, corners, uv in faces:
        out += [f"usemtl {material}", *(f"v {digits(x)} {digits(y)} {digits(z)}" for x, y, z in corners), *(f"vt {digits(u)} {digits(v)}" for u, v in uv)]
        lit = material in ("steep", "slant", "even", "under", "lights")   # the game shades by the side a face looks at: this one counts as a floor, dimmed by its material
        out += ["vn 0 -0.6 0.8" if material == "under" else "vn 0 0.8 0.6"] if lit else []   # and one that hangs over, as a wall
        out.append("f " + " ".join(f"{count + i}/{count + i}" + "/-1" * lit for i in range(1, len(corners) + 1)))
        count += len(corners)
    return "\n".join(out) + "\n"


WEDGES = {"full": (0.0, 1.0), "lower": (0.0, 0.5), "upper": (0.5, 1.0)}   # from what height to what height


def wedge_mesh(half: str) -> str:
    """Half a block, cut upright from corner to corner: its walls are north and east, and its long side looks between south and west."""
    low, high = WEDGES[half]
    corners = ((0, 0), (1, 0), (1, 1))   # seen from above, along x and z
    faces = [([(x, high, z) for x, z in corners[::-1]], (0, 1, 0)), ([(x, low, z) for x, z in corners], (0, -1, 0))]
    for (a, b), way in zip(((0, 1), (1, 2), (2, 0)), ((0, 0, -1), (1, 0, 0), (-0.6, 0, 0.8))):   # the game takes the long side for one that looks south
        (x0, z0), (x1, z1) = corners[a], corners[b]
        faces.append(([(x0, low, z0), (x0, high, z0), (x1, high, z1), (x1, low, z1)], way))
    out, count = ["# Generated by scripts/building_blocks.py", "mtllib slope.mtl", "usemtl side"], 0
    for n, (points, way) in enumerate(faces):
        out += [f"v {x:g} {y:g} {z:g}" for x, y, z in points] + [f"vt {1 - z if way == (1, 0, 0) else 1 - x if way == (0, 0, -1) else x:g} {z if way[1] else 1 - y:g}" for x, y, z in points]
        out += ["vn " + " ".join(f"{v:g}" for v in way), "f " + " ".join(f"{count + i}/{count + i}/{n + 1}" for i in range(1, len(points) + 1))]
        count += len(points)
    return "\n".join(out) + "\n"


def _wedge(m: Material) -> tuple[Json, dict[str, Json]]:
    """An upright wedge; `facing` is the wall on the left as one looks at its long side, the other wall is the next one clockwise."""
    name = block_id(m, "wedge")
    models = {f"{name}_{half}": {"parent": "minecraft:block/block", "loader": "neoforge:obj", "model": f"{NS}:models/block/wedge_{half}.obj", "textures": {"side": _tex(m.id), "slant": _tex(m.id), "particle": _tex(m.id)}} for half in WEDGES}
    return {"variants": {f"facing={side},half={half}": _use(f"{name}_{half}", 0, 90 * i) for half in WEDGES for i, side in enumerate(_SIDES)}}, models


def slant_mesh(shape: str, half: str) -> str:
    """Only the slanted face, once from outside and once from inside: for clear glass, behind which no steps may show."""
    (z0, y0), (z1, y1) = SLANTS[shape][half]
    out = ["# Generated by scripts/building_blocks.py", "mtllib slope.mtl", "usemtl slant"]
    corners = [(1, y1, z1), (0, y1, z1), (0, y0, z0), (1, y0, z0)]
    steep = shape == "steep_slope"
    for n, (at, turn) in enumerate(((corners, 1), (corners[::-1], -1))):
        out += [f"v {digits(x)} {digits(y)} {digits(z)}" for x, y, z in at] + [f"vt {digits(x if turn > 0 else 1 - x)} {digits(1 - y if steep else z)}" for x, y, z in at]
        out += [f"vn 0 {(0.447 if steep else 0.894) * turn:g} {(0.894 if steep else 0.447) * turn:g}", "f " + " ".join(f"{4 * n + i}/{4 * n + i}/{n + 1}" for i in range(1, 5))]
    return "\n".join(out) + "\n"


def upright_mesh() -> str:
    """A pane in the plane of the long side of `wedge_mesh`, once from outside and once from inside."""
    out = ["# Generated by scripts/building_blocks.py", "mtllib slope.mtl", "usemtl slant"]
    corners = [(0, 0), (0, 1), (1, 1), (1, 0)]   # along the line and up
    for n, turn in enumerate((1, -1)):
        at = corners[::-turn]
        out += [f"v {a:g} {y:g} {a:g}" for a, y in at] + [f"vt {a if turn > 0 else 1 - a:g} {1 - y:g}" for a, y in at]
        out += [f"vn {-0.6 * turn:g} 0 {0.8 * turn:g}", "f " + " ".join(f"{4 * n + i}/{4 * n + i}/{n + 1}" for i in range(1, 5))]   # the game takes the outer side for one that looks south
    return "\n".join(out) + "\n"


def _glass(m: Material, model: str) -> Json:
    return {"parent": "minecraft:block/block", "render_type": "minecraft:translucent", "loader": "neoforge:obj", "shade_quads": False, "model": f"{NS}:models/block/{model}_glass.obj", "textures": {k: _tex(m.id) for k in ("slant", "particle")}}


def _diagonal(m: Material) -> tuple[Json, dict[str, Json]]:
    name = block_id(m, "diagonal")
    return {"variants": {f"facing={side}": _use(name, 0, 90 * i) for i, side in enumerate(_SIDES)}}, {name: _glass(m, "diagonal")}


def _upright_diagonal(m: Material) -> tuple[Json, dict[str, Json]]:
    name = block_id(m, "upright_diagonal")
    return {"variants": {f"facing={side}": _use(name, 0, 90 * i) for i, side in enumerate(_SIDES)}}, {name: _glass(m, "upright_diagonal")}


def _slope(m: Material, shape: str) -> tuple[Json, dict[str, Json]]:
    """Two halves of a slanted wall or roof; `facing` is the side of the high back, as with stairs."""
    name, variants, models = block_id(m, shape), {}, {}
    for look in STATES["lights"][1] if m.cube == "lights" else ("",):
        for half in SLOPES[shape]:
            kinds = []
            for kind in dict.fromkeys(GALLERY) if look else ("",):
                model = f"{name}_{half}" + (f"_{look}{kind}" if look else "")
                skin = {"side": m.end or m.id, "slant": m.id} | ({"end": m.id} if shape == "slope" else {}) | ({"slant": f"{m.id}_{look}{kind}", "lights": f"{m.id}_{look}{kind}_lights"} if look else {})
                models[model] = _glass(m, f"{shape}_{half}") if m.clear else {"parent": "minecraft:block/block"} | ({"render_type": "minecraft:cutout"} if look else {}) | {
                    "loader": "neoforge:obj", "model": f"{NS}:models/block/{shape}_{half}{'_lights' if look else ''}.obj", "textures": {k: _tex(v) for k, v in (skin | {"particle": skin["side"]}).items()}}
                kinds += [model] * GALLERY.count(kind)
            variants |= {f"facing={side},half={half}" + (f",lights={look}" if look else ""): [_use(k, 0, 90 * i) for k in kinds] if look else _use(kinds[0], 0, 90 * i) for i, side in enumerate(_SIDES)}
    return {"variants": variants}, models


# --- Clocks: eight-sided faces as wide as one block or three, with two hands each ---------------------------


CLOCKS = {"clock": (7 / 16, 1 / 16), "great_clock": (23.5 / 16, 2 / 16)}   # middle to flat side, and the thickness of one layer, in blocks
CLOCK_PARTS = ("rim", "dial", "hand")
CLOCK_MATERIALS = {glow: "".join(f"newmtl {part}\nKa {k} {k} {k}\nKd 1 1 1\nmap_Kd #{part}\n" for part in CLOCK_PARTS for k in (int(glow and part == "dial"),)) for glow in (False, True)}
Point = tuple[float, float, float]


def _facet(points: list[Point], away: Point) -> list[Point]:
    """Corners in the order that makes the face look `away`."""
    (ax, ay, az), (bx, by, bz), (cx, cy, cz) = points[:3]
    u, v = (bx - ax, by - ay, bz - az), (cx - bx, cy - by, cz - bz)
    normal = (u[1] * v[2] - u[2] * v[1], u[2] * v[0] - u[0] * v[2], u[0] * v[1] - u[1] * v[0])
    return points if sum(a * b for a, b in zip(normal, away)) > 0 else points[::-1]


def _within(corners: list[tuple[float, ...]], axis: int, limit: float, side: int) -> list[tuple[float, ...]]:
    """The part of a face on one side of a plane; whatever else a corner carries is shared out along the cut."""
    out = []
    for a, b in zip(corners, corners[1:] + corners[:1]):
        da, db = side * (a[axis] - limit), side * (b[axis] - limit)
        if da >= -1e-9:
            out.append(a)
        if da * db < -1e-15:
            t = da / (da - db)
            out.append(tuple(p + t * (q - p) for p, q in zip(a, b)))
    return out


def clock_mesh(size: str, hour: int | None = None, quarter: int | None = None, face: bool = True, part: int | None = None) -> str:
    """A clock that looks north from the south side of its space: the face with its rim and marks, or a hand at one place, or all of it.

    With `part`, only what lies in one of nine spaces, moved into the unit cube; 0 is the upper left one for a viewer. Empty if nothing does."""
    wide, layer = CLOCKS[size]
    faces: list[tuple[str, list[Point]]] = []
    at = lambda right, up, z: (0.5 - right, 0.5 + up, z)   # as seen from the front, where the east is on the left

    def slab(part: str, outline: list[tuple[float, float]], near: float, far: float) -> None:
        """A flat piece with this outline, from `near` the viewer to `far`; nobody sees its back."""
        faces.append((part, _facet([at(r, u, near) for r, u in outline], (0, 0, -1))))
        middle = [sum(p[k] for p in outline) / len(outline) for k in (0, 1)]
        for (a, b), (c, d) in zip(outline, (*outline[1:], outline[0])):
            away = (-((a + c) / 2 - middle[0]), (b + d) / 2 - middle[1], 0)
            faces.append((part, _facet([at(a, b, near), at(c, d, near), at(c, d, far), at(a, b, far)], away)))

    def turned(points: list[tuple[float, float]], degrees: float) -> list[tuple[float, float]]:
        s, c = math.sin(math.radians(degrees)), math.cos(math.radians(degrees))
        return [(r * c + u * s, u * c - r * s) for r, u in points]

    def ring(radius: float) -> list[tuple[float, float]]:
        k = radius * math.tan(math.pi / 8)
        return [p for turn in range(4) for p in turned([(-k, radius), (k, radius)], 90 * turn)]

    dial = 1 - 1.5 * layer
    if face:
        outer, inner = ring(wide), ring(0.8 * wide)
        faces.append(("dial", _facet([at(r, u, dial) for r, u in inner], (0, 0, -1))))
        faces.append(("rim", _facet([at(r, u, 0.999) for r, u in outer], (0, 0, 1))))   # the back, for a clock that hangs before glass
        for i in range(8):
            (a, b), (p, q) = (outer[i], outer[(i + 1) % 8]), (inner[i], inner[(i + 1) % 8])
            front, middle = 1 - 3 * layer, ((a[0] + b[0]) / 2, (a[1] + b[1]) / 2)
            faces.append(("rim", _facet([at(*a, front), at(*b, front), at(*q, front), at(*p, front)], (0, 0, -1))))
            faces.append(("rim", _facet([at(*a, front), at(*b, front), at(*b, 1), at(*a, 1)], (-middle[0], middle[1], 0))))
            faces.append(("rim", _facet([at(*p, front), at(*q, front), at(*q, dial), at(*p, dial)], (middle[0], -middle[1], 0))))
        for h in range(12):   # a long mark at each quarter, small squares between
            half, tall = (0.045, 0.085) if h % 3 == 0 else (0.03, 0.03)
            slab("hand", turned([(x * wide, (0.68 + y) * wide) for x, y in ((-half, -tall), (half, -tall), (half, tall), (-half, tall))], 30 * h), dial - 0.3 * layer, dial)
    for degrees, half, long, depth in ((None if hour is None else 30 * hour, 0.065, 0.42, 0.4), (None if quarter is None else 90 * quarter, 0.042, 0.64, 0.8)):
        if degrees is not None:
            slab("hand", turned([(x * wide, y * wide) for x, y in ((-half, -0.14), (half, -0.14), (half, long), (-half, long))], degrees), dial - (depth + 0.3) * layer, dial - depth * layer)
    out, count = ["# Generated by scripts/building_blocks.py", f"mtllib {size}.mtl"], 0
    for name, corners in faces:
        spread = [max(p[k] for p in corners) - min(p[k] for p in corners) for k in range(3)]
        across, along = sorted(range(3), key=lambda k: -rounded(spread[k], 6))[:2]   # two that are alike keep their order
        low = [min(p[k] for p in corners) for k in range(3)]
        cut = [(*p, (p[across] - low[across]) / spread[across], (p[along] - low[along]) / max(spread[across], spread[along])) for p in corners]
        if part is not None:
            x, y = 1 - part % 3, 1 - part // 3   # the viewer's right is the west
            for axis, start in ((0, x), (1, y)):
                cut = _within(_within(cut, axis, start, 1), axis, start + 1, -1)
            cut = [(px - x, py - y, *rest) for px, py, *rest in cut]
            if len(cut) < 3 or sum(max(p[k] for p in cut) - min(p[k] for p in cut) > 1e-6 for k in range(3)) < 2:
                continue   # outside, or only an edge of it touches this space
        out += [f"usemtl {name}", *(f"v {digits(p[0], 5)} {digits(p[1], 5)} {digits(p[2], 5)}" for p in cut), *(f"vt {digits(p[3], 4)} {digits(p[4], 4)}" for p in cut)]
        for i in range(1, len(cut) - 1, 2):   # the game draws four corners of a face and leaves out the rest
            out.append("f " + " ".join(f"{count + k}/{count + k}" for k in (1, i + 1, i + 2, min(i + 3, len(cut)))))
        count += len(cut)
    if not count:
        return ""
    return "\n".join(out) + "\n"


CLOCK_TURNS = {side: ORIENTATIONS[f"{side}_up"] for side in _SIDES} | {side: ORIENTATIONS[f"{side}_north"] for side in ("up", "down")}


def _clock_pieces(m: Material) -> dict[str, tuple[dict[str, str], str]]:
    """Meshes a clock is put together from, by the end of their names, with the state that shows each. Face and hands are apart, so any hour goes with any quarter."""
    hands = [{"hour": k} for k in range(12)] + [{"quarter": k} for k in range(4)]
    out = {}
    for part in range(9) if m.cube == "great_clock" else (None,):
        end, when = ("", {}) if part is None else (f"_{part}", {"part": str(part)})
        out[end] = (when, clock_mesh(m.cube, part=part))
        for hand in hands:
            (name, k), = hand.items()
            out[f"_{name}_{k}{end}"] = (when | {name: str(k)}, clock_mesh(m.cube, **hand, face=False, part=part))
    return {end: piece for end, piece in out.items() if piece[1]}


def _clock(m: Material) -> tuple[Json, dict[str, Json]]:
    skin = {"rim": _tex("clock_rim"), "dial": _tex("clock_dial"), "hand": _tex("clock_hand"), "particle": _tex("riveted_bronze")}
    model = lambda end: {"parent": "minecraft:block/block", "ambientocclusion": False, "loader": "neoforge:obj", "model": f"{NS}:models/block/{m.id}{end}.obj", "textures": skin}
    pieces = _clock_pieces(m)
    parts = [{"apply": _use(f"{m.id}{end}", *turn), "when": {"facing": side} | when} for end, (when, _) in pieces.items() for side, turn in CLOCK_TURNS.items()]
    return {"multipart": parts}, {f"{m.id}{end}": model(end) for end in (*pieces, "_whole")}


def _clock_meshes() -> dict[str, str]:
    out = {}
    for m in BLOCKS:
        if m.cube in CLOCKS:
            out |= {f"{m.cube}.mtl": CLOCK_MATERIALS[m.light > 0], f"{m.id}_whole.obj": clock_mesh(m.cube, 10, 1)} | {f"{m.id}{end}.obj": text for end, (_, text) in _clock_pieces(m).items()}
    return out


# --- Fishing net -------------------------------------------------------------------------------------------


CURTAINS = ("none", "white", "red", "blue")
NET_FORMS = ("wall", "hanging", "draped", "heap")


def _ladder(m: Material) -> tuple[Json, dict[str, Json]]:
    """Bars and rungs a pixel before the wall, on four short feet. It looks away from the wall behind it, as the game's own ladder does."""
    def box(x: tuple[int, int], y: tuple[int, int], z: tuple[int, int], **uv: list[int]) -> Json:
        return {"from": [x[0], y[0], z[0]], "to": [x[1], y[1], z[1]], "faces": {f: {"texture": "#side", "uv": at} for f, at in uv.items()}}
    if m.id == "pearl_ladder":   # no bars: each rung is a thin bow of its own, let into the wall at both ends
        parts = [box((3, 13), (15 - y, 16 - y), (14, 15), **dict.fromkeys(("north", "south", "up", "down"), [3, y, 13, y + 1]), east=[3, y, 4, y + 1], west=[3, y, 4, y + 1]) for y in range(1, 16, 4)]
        parts += [box((x, x + 1), (15 - y, 16 - y), (15, 16), **dict.fromkeys(("east", "west", "up", "down", "south"), [x, y, x + 1, y + 1])) for x in (3, 12) for y in range(1, 16, 4)]
        return _hung(m, parts, "pearl")
    parts = [box((x, x + 2), (0, 16), (13, 15), **dict.fromkeys(_SIDES, [x, 0, x + 2, 16]), up=[x, 0, x + 2, 2], down=[x, 14, x + 2, 16]) for x in (1, 13)]
    parts += [box((3, 13), (15 - y - 1, 15 - y + 1), (14, 15), north=[3, y, 13, y + 2], south=[3, y, 13, y + 2], up=[3, y, 13, y + 1], down=[3, y + 1, 13, y + 2]) for y in range(1, 16, 4)]
    parts += [box((x, x + 2), (y, y + 2), (15, 16), east=[x, 4, x + 1, 6], west=[x, 4, x + 1, 6], up=[x, 4, x + 2, 5], down=[x, 5, x + 2, 6], south=[x, 4, x + 2, 6]) for x in (1, 13) for y in (3, 11)]
    return _hung(m, parts, "blackened_iron")


def _set_lamp(m: Material) -> Json:
    """A lamp as large as its block: twelve bars of iron, flush with its sides, and between them on each side a burning pane that lies a little deeper."""
    bar, deep = 3, 1
    low, mid, high = (0, bar), (bar, 16 - bar), (16 - bar, 16)
    uprights = [(x, (0, 16), z) for x in (low, high) for z in (low, high)]
    level = [span for y in (low, high) for end in (low, high) for span in ((mid, y, end), (end, y, mid))]
    parts = []
    for spans in uprights + level:
        faces = {}
        for side, (axis, far) in chains.FACE.items():
            if spans[axis] != mid:   # the ends of a level bar lie against the uprights
                outside = spans[axis][far] == 16 * far
                faces[side] = {"texture": "#all"} | ({"cullface": side} if outside else {})
        parts.append({"from": [s[0] for s in spans], "to": [s[1] for s in spans], "faces": faces})
    pane = {"from": [deep] * 3, "to": [16 - deep] * 3, "faces": {side: {"texture": "#all"} for side in chains.FACE}} | _shining(15)
    return {"parent": "minecraft:block/block", "textures": {"all": _tex(m.id), "particle": _tex(m.id)}, "elements": [*parts, pane]}


def _chain(m: Material) -> Json:
    """Its shape is in `chains`."""
    inks = {"side": m.id} if m.id == "dark_iron_chain" else {ink: m.id + chains.TEXTURE[ink] for ink in dict.fromkeys(b.ink for b in chains.boxes(m.id))}
    return {"parent": "minecraft:block/block", "textures": {k: _tex(v) for k, v in (inks | {"particle": m.id}).items()}, "elements": chains.elements(m.id)}


def _hung(m: Material, parts: list[Json], dust: str) -> tuple[Json, dict[str, Json]]:
    """A model on the wall behind it, turned to each of the four sides. Its ends at the wall show through glass only."""
    for part in parts:
        if part["to"][2] == 16:
            part["faces"]["south"]["cullface"] = "south"
    model = {"parent": "minecraft:block/block", "textures": {"side": _tex(m.id), "particle": _tex(dust)}, "elements": parts}
    return {"variants": {f"facing={side}": _use(m.id, 0, 90 * i) for i, side in enumerate(_SIDES)}}, {m.id: model}


def _net_model(form: str) -> Json:
    """Rope mesh with cork floats: a sheet on the wall behind it or in the middle of its space, one thrown over the block below that falls down its front, or a heap."""
    def box(low: tuple[float, float, float], high: tuple[float, float, float], skin: str = "#net", sides: tuple[str, ...] = ("down", "up", *_SIDES)) -> Json:
        faces = {}
        for f in sides:
            across, along = {"down": (0, 2), "up": (0, 2), "north": (0, 1), "south": (0, 1), "west": (2, 1), "east": (2, 1)}[f]
            faces[f] = {"texture": skin, "uv": [0, 0, min(16, high[across] - low[across]), min(16, high[along] - low[along])]}
        return {"from": list(low), "to": list(high), "faces": faces}
    cork = lambda x, y, z: box((x, y, z), (x + 3, y + 3, z + 3), "#float")
    if form in ("wall", "hanging"):
        z = 14.5 if form == "wall" else 8
        parts = [box((0, 0, z), (16, 15, z), sides=("north", "south")), box((0, 14.5, z - 0.5), (16, 15.5, z + 0.5), "#rope"), cork(2, 13.5, z - 1.5), cork(11, 13.5, z - 1.5)]
    elif form == "draped":
        parts = [box((-0.5, 0.4, -0.5), (16.5, 0.4, 16.5), sides=("up", "down")), box((-0.5, -12, -0.5), (16.5, 0.4, -0.5), sides=("north", "south")),
                 box((-0.5, -5, -0.5), (-0.5, 0.4, 16.5), sides=("west", "east")), box((16.5, -7, -0.5), (16.5, 0.4, 16.5), sides=("west", "east")), cork(1, -13, -2), cork(7, -12, -2), cork(12, -13.5, -2), cork(10, 0.4, 9)]
    else:
        parts = [box((1, 0, 2), (15, 3, 14), "#heap"), box((3, 3, 4), (13, 5, 12), "#heap"), box((0, 0.2, 0), (16, 0.2, 16), sides=("up",)), cork(2, 3, 3), cork(9, 5, 7), cork(12, 0, 0), cork(0, 0, 11)]
    return {"parent": "minecraft:block/block", "render_type": "minecraft:cutout", "ambientocclusion": False,
            "textures": {"net": _tex("fishing_net"), "rope": _tex("fishing_net_heap"), "heap": _tex("fishing_net_heap"), "float": _tex("fishing_net_float"), "particle": _tex("fishing_net_heap")}, "elements": parts}


def meshes() -> dict[str, str]:
    """Text files the models with slanted faces share, by path under src/main/resources."""
    at = f"assets/{NS}/models/block"
    used = {(s, m.cube == "lights") for m in BLOCKS for s in m.shapes if s in SLOPES}
    fittings = {f"{at}/{m.id}{part and '_'}{part}.obj": mesh.obj("fittings.mtl") for m in BLOCKS if m.cube == "fitting" for part, mesh in block_meshes.FITTINGS[m.id].items()} | {f"{at}/fittings.mtl": block_meshes.library()}
    clocks = {f"{at}/{name}": text for name, text in _clock_meshes().items()}
    glass = {f"{at}/{shape}_{half}_glass.obj": slant_mesh(shape, half) for shape in sorted({s for m in BLOCKS if m.clear for s in m.shapes if s in SLOPES}) for half in SLOPES[shape]} | {f"{at}/diagonal_glass.obj": slant_mesh("diagonal", "") for m in BLOCKS if "diagonal" in m.shapes} | {f"{at}/upright_diagonal_glass.obj": upright_mesh() for m in BLOCKS if "upright_diagonal" in m.shapes}
    wedges = {f"{at}/wedge_{half}.obj": wedge_mesh(half) for half in WEDGES if any("wedge" in m.shapes for m in BLOCKS)}
    return fittings | clocks | glass | wedges | {f"{at}/slope.mtl": SLOPE_MATERIALS} | {f"{at}/{shape}_{half}{'_lights' if lit else ''}.obj": slope_mesh(shape, half, lit) for shape, lit in sorted(used) for half in SLOPES[shape]}


SHAPES = {"diagonal": _diagonal, "upright_diagonal": _upright_diagonal, "block": _cube, "stairs": _stairs, "slab": _slab, "upright_slab": _upright_slab, "wall": _wall, "pane": _pane, "trapdoor": _trapdoor, "panel": _panel, "steep_slope": lambda m: _slope(m, "steep_slope"), "shallow_slope": lambda m: _slope(m, "shallow_slope"), "slope": lambda m: _slope(m, "slope"), "wedge": _wedge}


def _item(m: Material, shape: str) -> Json:
    if shape == "pane":
        return {"parent": "minecraft:item/generated", "textures": {"layer0": _tex(m.id)}} | ({"render_type": "minecraft:translucent"} if m.clear else {})
    if m.cube == "rungs":
        return {"parent": "minecraft:item/generated", "textures": {"layer0": _tex(m.id)}}
    if m.id in ("chalk_marks", "wood_carving"):
        return {"parent": "minecraft:item/generated", "textures": {"layer0": _tex(m.id + {"chalk_marks": "_0", "wood_carving": "_ship"}[m.id])}, "render_type": "minecraft:translucent"}
    if m.cube == "lantern":   # nobody joins the sides of an item, so they are iron alone
        return _lantern(m, ("north",)) | {"display": {"gui": {"rotation": [30, 45, 0], "scale": [0.625, 0.625, 0.625]}}}
    if m.cube == "veil":
        return _model("cube_all", {"all": m.id})
    if m.cube == "tank":   # an item is drawn without the loader's water, so it is a still picture of the filled tank
        return _model("cube_column", {"end": f"{m.end}_still", "side": m.id})
    if m.cube == "sign":
        return {"parent": _tex(m.id + {"kettle": "_0", "mugs": "_3_0"}.get(m.id, ""))}
    if m.cube == "shell":
        return gun_shell.icon()
    look = {"heat": "_2", "coil": "_2_north", "half_coil": "_2_north", "tone": "_calm", "lamps": "_0", "vein": "_point_down_calm", "rune": "_flame", "inlay": "_dull", "crust": "_lake", "fitting": {"crystal_spire": "_tip", "crystal_blade": "_bud", **{name: "_0" for name in block_meshes.ROUND}, "ceramic_barrel": "_muzzle", "petal_hinge": "_drum"}.get(m.id, ""), "line": "_2", "half_line": "_2", "lights": "_white", "temper": "_plain", "strake": "_butt", "crest": "_east_5", "clock": "_whole", "great_clock": "_whole", "net": "_heap", "sash": "_none", "forge_frame": "_up_first", "glass_floor": "_alone", "glass_lid": "_alone"}.get(m.cube, "")
    out: Json = {"parent": _tex((m.id if m.cube != "half_line" else "crystal_conduit") + look)} if m.cube in ("line", "half_line") else {"parent": _tex(block_id(m, shape) + {"wall": "_inventory", "trapdoor": "_bottom", "steep_slope": "_lower", "shallow_slope": "_lower", "slope": "_bottom", "wedge": "_full"}.get(shape, "") + (look if shape in ("block", "panel") else ""))}
    if m.id == "light_band_half":
        out["parent"] = _tex("light_band")
    if m.cube in ("band", "half_band"):
        out["parent"] = _tex(m.id.removesuffix("_half") + "_5")
    if m.cube in ("line", "half_line", "band", "half_band", "trim", "half_trim"):   # seen from above, as large as a block's icon
        size = 0.6 if m.cube.startswith("half") else 1.0
        out["display"] = {"gui": {"rotation": [45, 45, 0], "translation": [0, 4, 0], "scale": [size, size, size]}}
    if m.cube == "lights" and shape in SLOPES:
        out["parent"] += "_blue"
    if m.cube in CLOCKS:
        wide = 0.9 if m.cube == "clock" else 0.33
        out["display"] = {"gui": {"rotation": [0, 180, 0], "scale": [wide] * 3}, "fixed": {"rotation": [0, 180, 0], "scale": [wide] * 3}}
    if m.cube == "framed" or shape in (*SLOPES, "diagonal", "upright_diagonal", "wedge"):   # an icon shows the north and east sides, and the picture is on the south
        out["display"] = {"gui": {"rotation": [30, 45, 0], "scale": [0.625, 0.625, 0.625]}}
    return out


# --- Drops, recipes, tags and names -------------------------------------------------------------------


def _drops(name: str, shape: str) -> Json:
    entry: Json = {"type": "minecraft:item", "name": f"{NS}:{name}"}
    if shape in ("slab", "upright_slab"):  # a double slab gives both halves back
        entry["functions"] = [{"function": "minecraft:set_count", "count": 2.0, "add": False, "conditions": [
            {"condition": "minecraft:block_state_property", "block": f"{NS}:{name}", "properties": {"type" if shape == "slab" else "side": "double"}}]}, {"function": "minecraft:explosion_decay"}]
        return {"type": "minecraft:block", "pools": [{"rolls": 1.0, "bonus_rolls": 0.0, "entries": [entry]}], "random_sequence": f"{NS}:blocks/{name}"}
    if name == "mugs":
        entry["functions"] = [{"function": "minecraft:set_count", "count": float(n), "add": False, "conditions": [{"condition": "minecraft:block_state_property", "block": f"{NS}:{name}", "properties": {"mugs": str(n)}}]} for n in (2, 3)] + [{"function": "minecraft:explosion_decay"}]
        return {"type": "minecraft:block", "pools": [{"rolls": 1.0, "bonus_rolls": 0.0, "entries": [entry]}], "random_sequence": f"{NS}:blocks/{name}"}
    if find(name)[0].cube in ("half_line", "half_band", "half_trim"):   # two in an inner corner
        entry["functions"] = [{"function": "minecraft:set_count", "count": 2.0, "add": False, "conditions": [{"condition": "minecraft:block_state_property", "block": f"{NS}:{name}", "properties": {"corner": "true"}}]}, {"function": "minecraft:explosion_decay"}]
        return {"type": "minecraft:block", "pools": [{"rolls": 1.0, "bonus_rolls": 0.0, "entries": [entry]}], "random_sequence": f"{NS}:blocks/{name}"}
    if find(name)[0].cube in ("line", "band", "trim"):   # one for each face it lies on
        sides = [{"function": "minecraft:set_count", "count": 1.0, "add": True, "conditions": [{"condition": "minecraft:block_state_property", "block": f"{NS}:{name}", "properties": {f: "true"}}]} for f in ("down", "up", *_SIDES)]
        entry["functions"] = [{"function": "minecraft:set_count", "count": 0.0, "add": False}, *sides, {"function": "minecraft:explosion_decay"}]
        return {"type": "minecraft:block", "pools": [{"rolls": 1.0, "bonus_rolls": 0.0, "entries": [entry]}], "random_sequence": f"{NS}:blocks/{name}"}
    pool = {"rolls": 1.0, "bonus_rolls": 0.0, "entries": [entry], "conditions": [{"condition": "minecraft:survives_explosion"}]}
    if find(name)[0].cube == "glass_lid":   # and the riser on it
        riser = {"rolls": 1.0, "bonus_rolls": 0.0, "entries": [entry | {"name": f"{NS}:heat_glass_riser"}],
                 "conditions": [{"condition": "minecraft:inverted", "term": {"condition": "minecraft:block_state_property", "block": f"{NS}:{name}", "properties": {"riser": "none"}}}, {"condition": "minecraft:survives_explosion"}]}
        return {"type": "minecraft:block", "pools": [pool, riser], "random_sequence": f"{NS}:blocks/{name}"}
    if find(name)[0].cube == "great_clock":   # nine blocks, one item
        pool["conditions"].append({"condition": "minecraft:block_state_property", "block": f"{NS}:{name}", "properties": {"part": "4"}})
    return {"type": "minecraft:block", "pools": [pool], "random_sequence": f"{NS}:blocks/{name}"}


def _shaped(r: Recipe, name: str) -> Json:
    return {"type": "minecraft:crafting_shaped", "category": "building", "pattern": list(r.pattern), "key": {k: {"item": v} for k, v in r.key.items()}, "result": {"id": f"{NS}:{name}", "count": r.count}}


def _cut(source: str, name: str, count: int) -> Json:
    return {"type": "minecraft:stonecutting", "ingredient": {"item": source}, "result": {"id": f"{NS}:{name}", "count": count}}


def resources() -> dict[str, Json]:
    """Every generated file, by its path under src/main/resources."""
    out: dict[str, Json] = {}
    assets, data = f"assets/{NS}", f"data/{NS}"
    for m in BLOCKS:
        for shape in m.shapes:
            name = block_id(m, shape)
            state, models = SHAPES[shape](m)
            if m.wide:
                models = {k: _by_place(m, v) for k, v in models.items()}
            if m.rim:
                models = {k: _rimmed(m, v) for k, v in models.items()}
            out[f"{assets}/blockstates/{name}.json"] = state
            out |= {f"{assets}/models/block/{k}.json": v for k, v in models.items()}
            out[f"{assets}/models/item/{name}.json"] = _item(m, shape)
            out[f"{data}/loot_table/blocks/{name}.json"] = _drops(name, shape)
            if shape == "block":
                if m.recipe.count:
                    out[f"{data}/recipe/{name}.json"] = _shaped(m.recipe, name)
                if m.cut_from:
                    out[f"{data}/recipe/{name}_from_stonecutting.json"] = _cut(f"{NS}:{m.cut_from}", name, 1)
                continue
            pattern, count = SHAPE_RECIPES[shape]
            out[f"{data}/recipe/{name}.json"] = _shaped(Recipe(pattern, {"X": full_block(m)}, count), name)
            if shape in CUT:
                out[f"{data}/recipe/{name}_from_stonecutting.json"] = _cut(full_block(m), name, CUT[shape])
    return out


def recipes() -> dict[str, Json]:
    """What each recipe takes and gives, in the order of the crafting grid, for the GameTest that crafts them all."""
    out: dict[str, Json] = {}
    for path, r in resources().items():
        if f"data/{NS}/recipe/" not in path:
            continue
        if r["type"] == "minecraft:stonecutting":
            grid, width = [r["ingredient"]["item"]], 0
        else:
            grid, width = [r["key"][c]["item"] if c != " " else "minecraft:air" for row in r["pattern"] for c in row], len(r["pattern"][0])
        out[f"{NS}:{path.rsplit('/', 1)[1].removesuffix('.json')}"] = {"width": width, "grid": grid, "result": r["result"]["id"], "count": r["result"]["count"]}
    return out


def catalogue() -> Json:
    """The list the mod carries, so a GameTest can hold the registry and this file against each other."""
    blocks = {f"{NS}:{block_id(m, s)}": {"default": default_state(m, s), "light": lights(m), "tool": m.tool, "stone_tool": m.stone_tool} for m in BLOCKS for s in m.shapes}
    borrowed = {t for r in resources().values() for t in r.get("textures", {}).values() if not t.startswith(f"{NS}:")}
    return {"blocks": blocks, "recipes": recipes(), "borrowed_textures": sorted(borrowed)}


def tags() -> dict[str, list[str]]:
    """Members to add to vanilla tags, by path under src/main/resources; other members in those files stay."""
    out = {f"block/mineable/{tool}": [f"{NS}:{block_id(m, s)}" for m in BLOCKS if m.tool == tool for s in m.shapes] for tool in ("pickaxe", "axe")} | {"block/needs_stone_tool": [f"{NS}:{block_id(m, s)}" for m in BLOCKS if m.stone_tool for s in m.shapes]}
    for shape, tag in (("stairs", "stairs"), ("slab", "slabs"), ("wall", "walls"), ("trapdoor", "trapdoors")):
        members = [f"{NS}:{block_id(m, shape)}" for m in BLOCKS if shape in m.shapes]
        out |= {f"block/{tag}": members, f"item/{tag}": members}
    out["block/climbable"] = [f"{NS}:{m.id}" for m in BLOCKS if m.cube == "rungs"]
    return {f"data/minecraft/tags/{k}.json": v for k, v in out.items()}


CONDUIT_ENDS = ("crystal_panel", "petal_glass", "cut_crystal", "crystal_spire")   # crystals that a conduit in front of them runs up to
CATALOGUE = f"data/{NS}/building_blocks.json"


def files() -> dict[str, Json]:
    """Everything written whole; tags and names are shared with other content and merged instead."""
    return resources() | {CATALOGUE: catalogue(), f"data/{NS}/tags/block/crystal_conduit_ends.json": {"values": [f"{NS}:{name}" for name in CONDUIT_ENDS]},
        f"data/{NS}/tags/block/sounds_like_lava.json": {"values": [f"{NS}:{name}" for name in SOUND_LIKE_LAVA]}}


def names() -> dict[str, str]:
    words = {"block": "", "diagonal": " Diagonal", "upright_diagonal": " Upright Diagonal", "stairs": " Stairs", "slab": " Slab", "upright_slab": " Upright Slab", "wall": " Wall", "pane": " Pane", "trapdoor": " Trapdoor", "panel": " Panel", "steep_slope": " Steep Slope", "shallow_slope": " Shallow Slope", "slope": " Slope", "wedge": " Wedge"}
    return {f"block.{NS}.{block_id(m, s)}": (_one(m.title) + words[s] if words[s] else m.title) for m in BLOCKS for s in m.shapes} | {f"itemGroup.{NS}.building": "Stormkeel Building Blocks"}
