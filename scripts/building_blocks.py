"""Every registered building block and the resource files behind it: blockstates, models, names, tags, drops and recipes.

`BLOCKS` is the only list to edit. `just assets-gen` writes the files, and `BuildingBlocks.java` registers the same ids;
the GameTests fail when the two disagree. `assets-src/building_blocks.json` records what the generator owns, so that it can
remove its own leftovers and nothing else. Standard library only.
"""
from __future__ import annotations

from typing import Any, NamedTuple

import block_meshes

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
    recipe: Recipe = Recipe((), {}, 0)   # of the full block
    cube: str = "all"          # all, column, foot, heat, lit, tone, lamps, vein, framed, seam, rune, inlay, lights, line, half_line, trim, half_trim, stream, crust or fitting: how the full block picks its textures
    end: str = ""              # texture of a column's ends, or of the top and bottom of shapes with a `base`
    pane_edge: str = ""
    clear: bool = False        # see-through
    light: int = 0             # light level, where it does not hang on a state (see `STATES`)
    stone_tool: bool = False   # needs at least a stone pickaxe
    cut_from: str = ""         # material a stonecutter also makes the full block from
    tool: str = "pickaxe"      # what mines it fastest
    base: str = ""             # full block of the game or Create that these shapes belong to; its own texture is only pointed at, never copied
    cut_skin: str = ""         # texture of stairs and slabs, where that of the full block would be cut apart


# Look of a block that the server sets: the property, its light level by value, and the value of a new block.
STATES: dict[str, tuple[str, dict[str, int], str]] = {
    "heat": ("heat", {"0": 0, "1": 4, "2": 8, "3": 12}, "0"), "lit": ("lit", {"false": 0, "true": 10}, "true"), "tone": ("tone", {"calm": 6, "amber": 9, "gold": 12}, "calm"),
}
STATES["vein"] = STATES["tone"]
STATES |= {"rune": ("lit", {"false": 0, "true": 7}, "false"), "inlay": ("glow", {"dark": 0, "dull": 2, "lit": 7}, "dull"), "line": ("glow", {"0": 0, "1": 3, "2": 6, "3": 10}, "2"), "crust": ("crust", {"lake": 15, "rim": 10, "set": 3, "furnace": 15, "blaze": 15}, "lake"), "lights": ("lights", {"white": 6, "blue": 6, "amber": 6}, "white")}
STATES["half_line"] = STATES["line"]


def _r(count: int, *pattern: str, **key: str) -> Recipe:
    return Recipe(pattern, {k: v if ":" in v else f"minecraft:{v}" for k, v in key.items()}, count)


CRYSTAL = f"{NS}:resonant_crystal"
FAMILY = ("block", "stairs", "slab")
BLOCKS: tuple[Material, ...] = (
    Material("riveted_iron", "Riveted Iron", (*FAMILY, "upright_slab", "wall", "trapdoor"), _r(16, "DID", "IDI", "DID", D="polished_deepslate", I="iron_ingot"), stone_tool=True),
    Material("riveted_bronze", "Riveted Bronze", (*FAMILY, "upright_slab", "wall"), _r(16, "CNC", "NCN", "CNC", C="copper_ingot", N="iron_nugget"), stone_tool=True),
    Material("bronze_trim", "Bronze Trim", (*FAMILY, "upright_slab"), _r(4, "BB", "BB", B=f"{NS}:riveted_bronze"), stone_tool=True),
    Material("blackened_iron", "Blackened Iron", ("block", "slab"), _r(8, "III", "ICI", "III", I=f"{NS}:riveted_iron", C="coal"), stone_tool=True),
    Material("aged_bronze", "Aged Bronze", ("block", "slab"), _r(8, "BBB", "BHB", "BBB", B=f"{NS}:riveted_bronze", H="honeycomb"), stone_tool=True),
    Material("holdstone", "Holdstone", ("block",), _r(4, "TD", "DT", T="tuff", D="dripstone_block")),
    Material("holdstone_bricks", "Holdstone Bricks", (*FAMILY, "wall"), _r(4, "HH", "HH", H=f"{NS}:holdstone"), cut_from="holdstone"),
    Material("holdstone_pillar", "Holdstone Pillar", ("block",), _r(2, "H", "H", H=f"{NS}:holdstone"), "column", "holdstone_pillar_end", cut_from="holdstone"),
    Material("honeyglass", "Honeyglass", ("block", "pane"), _r(8, "GCG", "GHG", "GCG", G="glass", C="copper_ingot", H="honey_block"), "column", "honeyglass_end", "bronze_trim", True, light=8),
    Material("quenchglass", "Quenchglass", ("block", "pane"), _r(8, "GCG", "GWG", "GCG", G="glass", C="copper_ingot", W="water_bucket"), "column", "quenchglass_end", "bronze_trim", True, light=5),
    Material("ember_plate", "Ember Plate", ("block",), _r(8, "PMP", "MPM", "PMP", P="polished_blackstone", M="magma_block"), "heat", stone_tool=True),
    Material("forge_lava", "Forge Lava", ("block",), _r(8, "MMM", "MLM", "MMM", M="magma_block", L="lava_bucket"), "crust"),
    Material("forge_lava_stream", "Forge Lava Stream", ("block",), _r(4, "LL", "LL", L=f"{NS}:forge_lava"), "stream", light=15),
    Material("ember_seam", "Ember Seam", ("block",), _r(8, "PPP", "PPP", "MMM", P="polished_blackstone", M="magma_block"), "foot", "ember_seam_end", stone_tool=True, light=3),
    Material("rune_plate", "Rune Plate", ("block",), _r(4, "BDB", "DMD", "BDB", B=f"{NS}:riveted_bronze", D="polished_blackstone", M="magma_block"), "rune", stone_tool=True),
    Material("rune_inlay", "Rune Inlay", ("block",), _r(8, "BBB", "BMB", "BBB", B="blackstone", M="magma_block"), "inlay", stone_tool=True),
    Material("ember_line", "Ember Line", ("block",), _r(8, "BBB", "MMM", "BBB", B="blackstone", M="magma_block"), "inlay", stone_tool=True),
    Material("hearth_window", "Hearth Window", ("block", "pane"), _r(8, "NGN", "GSG", "NGN", N="iron_nugget", G="glass", S="shroomlight"), pane_edge="riveted_iron", light=13),
    Material("white_ceramic", "White Ceramic", (*FAMILY, "upright_slab", "wall", "steep_slope", "shallow_slope"), _r(16, "TQT", "QTQ", "TQT", T="white_terracotta", Q="quartz")),
    Material("gilded_ceramic", "Gilded Ceramic", ("block",), _r(8, "CCC", "CGC", "CCC", C=f"{NS}:white_ceramic", G="gold_ingot"), "column", "white_ceramic"),
    Material("gold_trim", "Gold Trim", (*FAMILY, "upright_slab"), _r(16, "CGC", "CGC", "CGC", C="copper_ingot", G="gold_ingot"), "column", "gold_trim_end", stone_tool=True, cut_skin="gold_trim_cut"),
    Material("vermilion_inlay", "Vermilion Inlay", ("block", "slab"), _r(6, "NNN", "RRR", "NNN", N="gold_nugget", R="red_terracotta")),
    Material("dusk_rib", "Dusk Rib", (*FAMILY, "upright_slab", "steep_slope"), _r(8, "DDD", "DLD", "DDD", D="polished_deepslate", L="lapis_lazuli")),
    Material("dusk_plate", "Dusk Plate", (*FAMILY, "upright_slab", "steep_slope"), _r(8, "DDD", "DID", "DDD", D="polished_deepslate", I="iron_ingot"), stone_tool=True),
    Material("dusk_window", "Dusk Window", ("block",), _r(4, "PGP", "GLG", "PGP", P=f"{NS}:dusk_plate", G="glass", L="glowstone_dust"), "lamps", stone_tool=True, light=6),
    Material("gallery_window", "Gallery Window", ("block", "steep_slope"), _r(6, "PPP", "GLG", "PPP", P=f"{NS}:dusk_plate", G="glass", L="glowstone_dust"), "lights", "dusk_plate", stone_tool=True),
    Material("crystal_panel", "Crystal Panel", ("block", "slab", "upright_slab"), _r(8, "GGG", "GRG", "GGG", G="glass", R=CRYSTAL), "lit"),
    Material("petal_glass", "Petal Glass", ("block", "panel"), _r(8, "RGR", "GGG", "RGR", R=CRYSTAL, G="glass"), "tone", clear=True),
    Material("petal_glass_vein", "Petal Glass Vein", ("block",), _r(8, "PPP", "PLP", "PPP", P=f"{NS}:petal_glass", L="lapis_lazuli"), "vein", clear=True),
    Material("crystal_window", "Crystal Window", ("block",), _r(8, "CCC", "CGC", "CCC", C=f"{NS}:crystal_panel", G="gold_ingot"), "framed", "white_ceramic", light=7),
    Material("crystal_conduit", "Crystal Conduit", ("block",), _r(16, "PPP", "RRR", "PPP", P=f"{NS}:dusk_plate", R=CRYSTAL), "line", "conduit_bed"),
    Material("crystal_conduit_half", "Crystal Conduit Half", ("block",), Recipe(("C",), {"C": f"{NS}:crystal_conduit"}, 2), "half_line", "conduit_bed"),
    *(Material(f"{metal}_{kind}", f"{metal.title()} {kind.title()}", ("block",), Recipe(("T",) if kind == "line" else ("T", "T"), {"T": f"{NS}:{block}"}, 16), "trim" if kind == "line" else "half_trim") for metal, block in (("vermilion", "vermilion_inlay_slab"), ("gold", "gold_trim_slab")) for kind in ("line", "border")),
    Material("crystal_spire", "Crystal Spire", ("block",), _r(6, "R", "C", "G", R=CRYSTAL, C=f"{NS}:white_ceramic", G="gold_nugget"), "fitting"),
    Material("cut_crystal", "Cut Crystal", ("block",), _r(2, "R", "N", R=CRYSTAL, N="gold_nugget"), "fitting"),
    Material("ceramic_barrel", "Ceramic Barrel", ("block",), _r(6, "CC", "CC", "CC", C=f"{NS}:white_ceramic_slab"), "fitting"),
    Material("petal_hinge", "Petal Hinge", ("block",), _r(4, "NNN", "NIN", "NNN", N="gold_nugget", I="iron_ingot"), "fitting"),
    Material("blossom_lamp", "Blossom Lamp", ("block",), _r(4, "NRN", "RGR", "NRN", N="gold_nugget", R=CRYSTAL, G="glowstone"), light=15),
    Material("brass_plate", "Brass Plate", (*FAMILY, "upright_slab", "wall"), _r(8, "CCC", "CNC", "CCC", C="copper_ingot", N="gold_nugget"), stone_tool=True),
    Material("brass_window", "Brass Window", ("block", "pane"), _r(4, "PGP", "GLG", "PGP", P=f"{NS}:brass_plate", G="glass", L="glowstone_dust"), pane_edge="brass_plate", light=13),
    Material("red_canvas", "Red Canvas", ("block", "slab", "upright_slab"), _r(8, "WWW", "WSW", "WWW", W="red_wool", S="string"), tool="axe"),
    Material("crimson_canvas", "Crimson Canvas", ("block",), _r(8, "CCC", "CDC", "CCC", C=f"{NS}:red_canvas", D="black_dye"), tool="axe"),
    Material("red_canvas_seam", "Red Canvas Seam", ("block", "slab", "upright_slab"), _r(8, "CCC", "CSC", "CCC", C=f"{NS}:red_canvas", S="string"), "seam", tool="axe"),
    Material("cream_plaster", "Cream Plaster", ("block", "upright_slab"), _r(8, "CSC", "SCS", "CSC", C="calcite", S="smooth_sandstone")),
    Material("oxblood_panel", "Oxblood Panel", ("block",), _r(8, "PPP", "PDP", "PPP", P="dark_oak_planks", D="red_dye"), tool="axe"),
    Material("deepslate_tile", "Deepslate Tile", ("upright_slab",), base="minecraft:deepslate_tiles", cut_skin="minecraft:block/deepslate_tiles"),
    Material("copper_shingle", "Copper Shingle", ("upright_slab",), end="create:block/copper/copper_roof_top", stone_tool=True, base="create:waxed_copper_shingles", cut_skin="create:block/copper/copper_shingles"),
)
SHAPE_RECIPES = {"steep_slope": (("X ", "X ", "XX"), 8), "shallow_slope": (("X  ", "XXX"), 8), "stairs": (("X  ", "XX ", "XXX"), 4), "slab": (("XXX",), 6), "upright_slab": (("X", "X", "X"), 6), "wall": (("XXX", "XXX"), 6), "trapdoor": (("XX", "XX"), 4), "pane": (("XXX", "XXX"), 16), "panel": (("XXX", "XXX"), 16)}
CUT = {"stairs": 1, "slab": 2, "upright_slab": 2, "wall": 1, "trapdoor": 1, "steep_slope": 2, "shallow_slope": 2}   # shapes a stonecutter also makes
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
    return {"": m.light}


_SIDES = ("north", "east", "south", "west")
# Turns of a model whose front is north and whose head is up, by the front and the head they give, as in vanilla's jigsaw block.
ORIENTATIONS = {f"{side}_up": (0, 90 * i) for i, side in enumerate(_SIDES)} | {f"down_{side}": (90, 90 * i) for i, side in enumerate(_SIDES)} | {f"up_{side}": (270, 90 * i + 180) for i, side in enumerate(_SIDES)}
FROM_UP = {"up": (0, 0), "down": (180, 0), "north": (90, 0), "east": (90, 90), "south": (90, 180), "west": (90, 270)}   # turns of a model that points up
SHAPE_DEFAULTS: dict[str, dict[str, str]] = {
    "block": {}, "stairs": {"facing": "north", "half": "bottom", "shape": "straight"}, "slab": {"type": "bottom"}, "upright_slab": {"side": "north"}, "wall": dict.fromkeys(_SIDES, "none") | {"up": "true"},
    "pane": dict.fromkeys(_SIDES, "false"), "trapdoor": {"facing": "north", "half": "bottom", "open": "false", "powered": "false"}, "panel": {"facing": "north"},
    "steep_slope": {"facing": "north", "half": "lower"}, "shallow_slope": {"facing": "north", "half": "lower"},
}


def default_state(m: Material, shape: str) -> dict[str, str]:
    """All properties of a newly placed block, water aside. A GameTest holds this against the registry."""
    look = {STATES[m.cube][0]: STATES[m.cube][2]} if m.cube in STATES else {"column": {"axis": "y"}, "foot": {"facing": "down"}, "framed": {"facing": "north"}}.get(m.cube, {}) if shape == "block" else {}
    if m.cube == "vein":
        look |= {"axis": "z", "vein": "point_down"}
    if m.cube in ("line", "trim"):
        look |= dict.fromkeys(("up", *_SIDES), "false") | {"down": "true"}
    if m.cube in ("half_line", "half_trim"):
        look |= {"face": "down", "side": "north"}
    if m.cube == "stream":
        look |= {"facing": "north"}
    if m.cube == "fitting":
        look |= {"crystal_spire": {"facing": "up", "part": "shaft"}, "cut_crystal": {"facing": "up"}, "ceramic_barrel": {"facing": "north", "part": "tube"}, "petal_hinge": {"axis": "y", "part": "axle"}}[m.id]
    if m.cube == "rune":
        look |= {"orientation": "north_up", "sign": "flame"}
    if m.cube == "lit" and shape == "block":
        look |= {"tone": "calm"}
    if m.cube == "lights":   # by hand, a lower half starts blue and all else white
        look = {"lights": "blue" if shape == "steep_slope" else "white"}
    if m.cube == "seam":
        look |= {"block": {"axis": "y"}, "slab": {"axis": "x"}, "upright_slab": {"seam": "level"}}[shape]
    return SHAPE_DEFAULTS[shape] | look


def find(name: str) -> tuple[Material, str] | None:
    """Material and shape of one of these ids, given without its namespace; nothing for our machines."""
    return next(((m, s) for m in BLOCKS for s in m.shapes if block_id(m, s) == name), None)


def _tex(name: str) -> str:
    return name if ":" in name else f"{NS}:block/{name}"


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


# --- Blockstates and models by shape ----------------------------------------------------------------


def _cube(m: Material) -> tuple[Json, dict[str, Json]]:
    if m.cube == "column":
        skin = {"end": m.end, "side": m.id}
        models = {m.id: _model("cube_column", skin, m.clear), f"{m.id}_horizontal": _model("cube_column_horizontal", skin, m.clear)}
        return {"variants": {"axis=x": _use(f"{m.id}_horizontal", 90, 90), "axis=y": _use(m.id), "axis=z": _use(f"{m.id}_horizontal", 90)}}, models
    if m.cube == "foot":   # drawn standing on its foot, then turned towards `facing`
        turns = {"down": (0, 0), "up": (180, 0), "north": (270, 0), "east": (270, 90), "south": (270, 180), "west": (270, 270)}
        return {"variants": {f"facing={f}": _use(m.id, x, y) for f, (x, y) in turns.items()}}, {m.id: _seam_model(m)}
    if m.cube == "heat":
        return {"variants": {f"heat={h}": _use(f"{m.id}_{h}") for h in range(4)}}, {f"{m.id}_{h}": _model("cube_all", {"all": f"{m.id}_{h}"}) for h in range(4)}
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
        return {"variants": {"": _use(m.id)}}, {m.id: {"parent": "minecraft:block/block", "loader": f"{NS}:stream", "length": 8, "light": 15, "textures": pictures | {"particle": pictures["thread"]}}}
    if m.cube == "crust":   # a picture 16 blocks wide, of which the model shows the part that belongs to its place
        shine = {"lake": {"light": 15}, "rim": {"light": 9}, "set": {}, "furnace": {"blocks": 4, "light": 15}, "blaze": {"blocks": 4, "light": 15}}
        return {"variants": {f"crust={c}": _use(f"{m.id}_{c}") for c in shine}}, {f"{m.id}_{c}": {"parent": "minecraft:block/block", "loader": f"{NS}:picture", "blocks": 16} | light | {"textures": {"all": _tex(f"{m.id}_{c}"), "particle": _tex(f"{m.id}_{c}")}} for c, light in shine.items()}
    if m.cube in ("trim", "half_trim"):
        color = _tex("gold_plain" if m.id.startswith("gold") else "vermilion_plain")
        return {"variants": {"": _use(m.id)}}, {m.id: {"parent": "minecraft:block/block", "loader": f"{NS}:line", "layers": [{"width": 6 if m.cube == "trim" else 12, "height": 1, "texture": "paint"}], "textures": {"paint": color, "particle": color}}}
    if m.cube == "fitting":
        turns: dict[str, dict[str, tuple[int, int]]] = {"crystal_spire": {f"facing={f}": t for f, t in FROM_UP.items()}, "cut_crystal": {f"facing={f}": t for f, t in FROM_UP.items()}, "ceramic_barrel": {f"facing={f}": t for f, t in FROM_UP.items()}, "petal_hinge": {"axis=x": (90, 90), "axis=y": (0, 0), "axis=z": (90, 0)}}.get(m.id, {"": (0, 0)})
        name = lambda part: f"{m.id}_{part}" if part else m.id
        skin = {"white": "ceramic_plain", "gold": "gold_plain", "dark": "conduit_bed", "bore": "bore", "crystal": "crystal_facet", "heart": "conduit_heart_2", "particle": "gold_plain" if m.id == "petal_hinge" else "ceramic_plain"}
        used = lambda part: {f.material for solid in block_meshes.FITTINGS[m.id][part].solids for f in solid} | {"particle"}
        models = {name(part): {"parent": "minecraft:block/block", "loader": "neoforge:obj", "model": f"{NS}:models/block/{name(part)}.obj", "textures": {k: _tex(v) for k, v in skin.items() if k in used(part)}} for part in block_meshes.FITTINGS[m.id]}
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
    return {"variants": {"": _use(m.id)}}, {m.id: _model("cube_all", {"all": m.id}, m.clear)}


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
        side = f"{name}{end}" if m.id in ("vermilion_inlay", "crystal_panel", "blackened_iron", "aged_bronze") else whole  # patterns drawn anew for the low sides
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
    if m.base and m.end:
        model = _upright_model({"all": skin, "end": m.end}, faces | {f: faces[f] | {"texture": "#end"} for f in ("up", "down")})
    variants = {f"side={side}": _use(name, 0, 90 * i, lock=True) for i, side in enumerate(_SIDES)} | {"side=double": _use(f"{name}_double" if m.base else skin)}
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
    parts: list[Json] = [{"apply": _use(f"{name}_post")}]
    for side, model, y in (("north", "side", 0), ("east", "side", 90), ("south", "side_alt", 0), ("west", "side_alt", 90)):
        parts.append({"apply": _use(f"{name}_{model}", 0, y), "when": {side: "true"}})
    for side, model, y in (("north", "noside", 0), ("east", "noside_alt", 0), ("south", "noside_alt", 90), ("west", "noside", 270)):
        parts.append({"apply": _use(f"{name}_{model}", 0, y), "when": {side: "false"}})
    skin = {"edge": m.pane_edge, "pane": m.id}
    return {"multipart": parts}, {f"{name}_{k}": _model(f"template_glass_pane_{k}", {"pane": m.id} if k.startswith("noside") else skin, m.clear) for k in ("post", "side", "side_alt", "noside", "noside_alt")}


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
}
SLOPE_MATERIALS = "".join(f"newmtl {name}\nKa {glow} {glow} {glow}\nKd {shade} {shade} {shade}\nmap_Kd #{'slant' if name == 'steep' else name}\n" for name, glow, shade in (("side", 0, 1), ("slant", 0, 1), ("steep", 0, 0.9), ("lights", 1, 1)))


def slope_mesh(shape: str, half: str, lights: bool) -> str:
    """Solid in the OBJ format, which the game needs for a face at this angle; its back is north, and the lights are drawn a second time over the slanted face."""
    outline = SLOPES[shape][half]
    slant = "steep" if shape == "steep_slope" else "slant"
    faces: list[tuple[str, list[tuple[float, float, float]], list[tuple[float, float]]]] = [
        ("side", [(0, y, z) for z, y in outline], [(z, 1 - y) for z, y in outline]),
        ("side", [(1, y, z) for z, y in reversed(outline)], [(1 - z, 1 - y) for z, y in reversed(outline)])]
    for (z0, y0), (z1, y1) in zip(outline, (*outline[1:], outline[0])):
        corners = [(1, y1, z1), (0, y1, z1), (0, y0, z0), (1, y0, z0)]
        flat = z0 == z1 or y0 == y1
        if z0 == z1 == 0:   # back
            uv = [(1 - x, 1 - y) for x, y, _ in corners]
        elif y0 == y1 == 0:   # underside
            uv = [(x, 1 - z) for x, _, z in corners]
        elif shape == "steep_slope" and not flat or z0 == z1:
            uv = [(x, 1 - y) for x, y, _ in corners]
        else:
            uv = [(x, z) for x, _, z in corners]
        faces += [(name, corners, uv) for name in (("side",) if flat else (slant, "lights") if lights else (slant,))]
    out, count = ["# Generated by scripts/building_blocks.py", "mtllib slope.mtl"], 0
    for material, corners, uv in faces:
        out += [f"usemtl {material}", *(f"v {x:g} {y:g} {z:g}" for x, y, z in corners), *(f"vt {u:g} {v:g}" for u, v in uv)]
        lit = material in ("steep", "slant", "lights")   # the game shades by the side a face looks at: this one counts as a floor, dimmed by its material
        out += ["vn 0 0.8 0.6"] if lit else []
        out.append("f " + " ".join(f"{count + i}/{count + i}" + "/-1" * lit for i in range(1, len(corners) + 1)))
        count += len(corners)
    return "\n".join(out) + "\n"


def _slope(m: Material, shape: str) -> tuple[Json, dict[str, Json]]:
    """Two halves of a slanted wall or roof; `facing` is the side of the high back, as with stairs."""
    name, variants, models = block_id(m, shape), {}, {}
    for look in STATES["lights"][1] if m.cube == "lights" else ("",):
        for half in SLOPES[shape]:
            kinds = []
            for kind in dict.fromkeys(GALLERY) if look else ("",):
                model = f"{name}_{half}" + (f"_{look}{kind}" if look else "")
                skin = {"side": m.end or m.id, "slant": m.id} | ({"slant": f"{m.id}_{look}{kind}", "lights": f"{m.id}_{look}{kind}_lights"} if look else {})
                models[model] = {"parent": "minecraft:block/block"} | ({"render_type": "minecraft:cutout"} if look else {}) | {
                    "loader": "neoforge:obj", "model": f"{NS}:models/block/{shape}_{half}{'_lights' if look else ''}.obj", "textures": {k: _tex(v) for k, v in (skin | {"particle": skin["side"]}).items()}}
                kinds += [model] * GALLERY.count(kind)
            variants |= {f"facing={side},half={half}" + (f",lights={look}" if look else ""): [_use(k, 0, 90 * i) for k in kinds] if look else _use(kinds[0], 0, 90 * i) for i, side in enumerate(_SIDES)}
    return {"variants": variants}, models


def meshes() -> dict[str, str]:
    """Text files the slopes' models share, by path under src/main/resources."""
    at = f"assets/{NS}/models/block"
    used = {(s, m.cube == "lights") for m in BLOCKS for s in m.shapes if s in SLOPES}
    fittings = {f"{at}/{m.id}{part and '_'}{part}.obj": mesh.obj("fittings.mtl") for m in BLOCKS if m.cube == "fitting" for part, mesh in block_meshes.FITTINGS[m.id].items()} | {f"{at}/fittings.mtl": block_meshes.library()}
    return fittings | {f"{at}/slope.mtl": SLOPE_MATERIALS} | {f"{at}/{shape}_{half}{'_lights' if lit else ''}.obj": slope_mesh(shape, half, lit) for shape, lit in sorted(used) for half in SLOPES[shape]}


SHAPES = {"block": _cube, "stairs": _stairs, "slab": _slab, "upright_slab": _upright_slab, "wall": _wall, "pane": _pane, "trapdoor": _trapdoor, "panel": _panel, "steep_slope": lambda m: _slope(m, "steep_slope"), "shallow_slope": lambda m: _slope(m, "shallow_slope")}


def _item(m: Material, shape: str) -> Json:
    if shape == "pane":
        return {"parent": "minecraft:item/generated", "textures": {"layer0": _tex(m.id)}} | ({"render_type": "minecraft:translucent"} if m.clear else {})
    look = {"heat": "_2", "tone": "_calm", "lamps": "_0", "vein": "_point_down_calm", "rune": "_flame", "inlay": "_dull", "crust": "_lake", "fitting": {"crystal_spire": "_tip", "ceramic_barrel": "_muzzle", "petal_hinge": "_drum"}.get(m.id, ""), "line": "_2", "half_line": "_2", "lights": "_white"}.get(m.cube, "")
    out: Json = {"parent": _tex((m.id if m.cube != "half_line" else "crystal_conduit") + look)} if m.cube in ("line", "half_line") else {"parent": _tex(block_id(m, shape) + {"wall": "_inventory", "trapdoor": "_bottom", "steep_slope": "_lower", "shallow_slope": "_lower"}.get(shape, "") + (look if shape in ("block", "panel") else ""))}
    if m.cube in ("line", "half_line", "trim", "half_trim"):   # seen from above, as large as a block's icon
        size = 0.6 if m.cube.startswith("half") else 1.0
        out["display"] = {"gui": {"rotation": [45, 45, 0], "translation": [0, 4, 0], "scale": [size, size, size]}}
    if m.cube == "lights" and shape in SLOPES:
        out["parent"] += "_blue"
    if m.cube == "framed" or shape in SLOPES:   # an icon shows the north and east sides, and the picture is on the south
        out["display"] = {"gui": {"rotation": [30, 45, 0], "scale": [0.625, 0.625, 0.625]}}
    return out


# --- Drops, recipes, tags and names -------------------------------------------------------------------


def _drops(name: str, shape: str) -> Json:
    entry: Json = {"type": "minecraft:item", "name": f"{NS}:{name}"}
    if shape in ("slab", "upright_slab"):  # a double slab gives both halves back
        entry["functions"] = [{"function": "minecraft:set_count", "count": 2.0, "add": False, "conditions": [
            {"condition": "minecraft:block_state_property", "block": f"{NS}:{name}", "properties": {"type" if shape == "slab" else "side": "double"}}]}, {"function": "minecraft:explosion_decay"}]
        return {"type": "minecraft:block", "pools": [{"rolls": 1.0, "bonus_rolls": 0.0, "entries": [entry]}], "random_sequence": f"{NS}:blocks/{name}"}
    if find(name)[0].cube in ("line", "trim"):   # one for each face it lies on
        sides = [{"function": "minecraft:set_count", "count": 1.0, "add": True, "conditions": [{"condition": "minecraft:block_state_property", "block": f"{NS}:{name}", "properties": {f: "true"}}]} for f in ("down", "up", *_SIDES)]
        entry["functions"] = [{"function": "minecraft:set_count", "count": 0.0, "add": False}, *sides, {"function": "minecraft:explosion_decay"}]
        return {"type": "minecraft:block", "pools": [{"rolls": 1.0, "bonus_rolls": 0.0, "entries": [entry]}], "random_sequence": f"{NS}:blocks/{name}"}
    pool = {"rolls": 1.0, "bonus_rolls": 0.0, "entries": [entry], "conditions": [{"condition": "minecraft:survives_explosion"}]}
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
            out[f"{assets}/blockstates/{name}.json"] = state
            out |= {f"{assets}/models/block/{k}.json": v for k, v in models.items()}
            out[f"{assets}/models/item/{name}.json"] = _item(m, shape)
            out[f"{data}/loot_table/blocks/{name}.json"] = _drops(name, shape)
            if shape == "block":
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
    return {f"data/minecraft/tags/{k}.json": v for k, v in out.items()}


CONDUIT_ENDS = ("crystal_panel", "petal_glass", "cut_crystal", "crystal_spire")   # crystals that a conduit in front of them runs up to
CATALOGUE = f"data/{NS}/building_blocks.json"


def files() -> dict[str, Json]:
    """Everything written whole; tags and names are shared with other content and merged instead."""
    return resources() | {CATALOGUE: catalogue(), f"data/{NS}/tags/block/crystal_conduit_ends.json": {"values": [f"{NS}:{name}" for name in CONDUIT_ENDS]}}


def names() -> dict[str, str]:
    words = {"block": "", "stairs": " Stairs", "slab": " Slab", "upright_slab": " Upright Slab", "wall": " Wall", "pane": " Pane", "trapdoor": " Trapdoor", "panel": " Panel", "steep_slope": " Steep Slope", "shallow_slope": " Shallow Slope"}
    return {f"block.{NS}.{block_id(m, s)}": (_one(m.title) + words[s] if words[s] else m.title) for m in BLOCKS for s in m.shapes} | {f"itemGroup.{NS}.building": "Stormkeel Building Blocks"}
