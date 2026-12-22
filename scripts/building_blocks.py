"""Every registered building block and the resource files behind it: blockstates, models, names, tags, drops and recipes.

`BLOCKS` is the only list to edit. `just assets-gen` writes the files, and `BuildingBlocks.java` registers the same ids;
the GameTests fail when the two disagree. `assets-src/building_blocks.json` records what the generator owns, so that it can
remove its own leftovers and nothing else. Standard library only.
"""
from __future__ import annotations

from typing import Any, NamedTuple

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
    recipe: Recipe
    cube: str = "all"          # all, column, foot, heat, lit or tone: how the full block picks its textures
    end: str = ""              # texture of a column's ends
    pane_edge: str = ""
    clear: bool = False        # see-through
    light: int = 0             # light level, where it does not hang on a state (see `STATES`)
    stone_tool: bool = False   # needs at least a stone pickaxe
    cut_from: str = ""         # material a stonecutter also makes the full block from


# Look of a block that the server sets: the property, its light level by value, and the value of a new block.
STATES: dict[str, tuple[str, dict[str, int], str]] = {
    "heat": ("heat", {"0": 0, "1": 4, "2": 8, "3": 12}, "0"), "lit": ("lit", {"false": 0, "true": 10}, "true"), "tone": ("tone", {"calm": 6, "amber": 9, "gold": 12}, "calm"),
}


def _r(count: int, *pattern: str, **key: str) -> Recipe:
    return Recipe(pattern, {k: v if ":" in v else f"minecraft:{v}" for k, v in key.items()}, count)


CRYSTAL = f"{NS}:resonant_crystal"
FAMILY = ("block", "stairs", "slab")
BLOCKS: tuple[Material, ...] = (
    Material("riveted_iron", "Riveted Iron", (*FAMILY, "wall", "trapdoor"), _r(16, "DID", "IDI", "DID", D="polished_deepslate", I="iron_ingot"), stone_tool=True),
    Material("riveted_bronze", "Riveted Bronze", (*FAMILY, "wall"), _r(16, "CNC", "NCN", "CNC", C="copper_ingot", N="iron_nugget"), stone_tool=True),
    Material("bronze_trim", "Bronze Trim", FAMILY, _r(4, "BB", "BB", B=f"{NS}:riveted_bronze"), stone_tool=True),
    Material("holdstone", "Holdstone", ("block",), _r(4, "TD", "DT", T="tuff", D="dripstone_block")),
    Material("holdstone_bricks", "Holdstone Bricks", (*FAMILY, "wall"), _r(4, "HH", "HH", H=f"{NS}:holdstone"), cut_from="holdstone"),
    Material("holdstone_pillar", "Holdstone Pillar", ("block",), _r(2, "H", "H", H=f"{NS}:holdstone"), "column", "holdstone_pillar_end", cut_from="holdstone"),
    Material("honeyglass", "Honeyglass", ("block", "pane"), _r(8, "GCG", "GHG", "GCG", G="glass", C="copper_ingot", H="honey_block"), "column", "honeyglass_end", "bronze_trim", True, light=8),
    Material("ember_plate", "Ember Plate", ("block",), _r(8, "PMP", "MPM", "PMP", P="polished_blackstone", M="magma_block"), "heat", stone_tool=True),
    Material("ember_seam", "Ember Seam", ("block",), _r(8, "PPP", "PPP", "MMM", P="polished_blackstone", M="magma_block"), "foot", "ember_seam_end", stone_tool=True, light=3),
    Material("hearth_window", "Hearth Window", ("block", "pane"), _r(8, "NGN", "GSG", "NGN", N="iron_nugget", G="glass", S="shroomlight"), pane_edge="riveted_iron", light=13),
    Material("white_ceramic", "White Ceramic", (*FAMILY, "wall"), _r(16, "TQT", "QTQ", "TQT", T="white_terracotta", Q="quartz")),
    Material("gilded_ceramic", "Gilded Ceramic", ("block",), _r(8, "CCC", "CGC", "CCC", C=f"{NS}:white_ceramic", G="gold_ingot"), "column", "white_ceramic"),
    Material("gold_trim", "Gold Trim", ("block",), _r(16, "CGC", "CGC", "CGC", C="copper_ingot", G="gold_ingot"), "column", "gold_trim_end", stone_tool=True),
    Material("vermilion_inlay", "Vermilion Inlay", ("block", "slab"), _r(6, "NNN", "RRR", "NNN", N="gold_nugget", R="red_terracotta")),
    Material("dusk_rib", "Dusk Rib", FAMILY, _r(8, "DDD", "DLD", "DDD", D="polished_deepslate", L="lapis_lazuli")),
    Material("crystal_panel", "Crystal Panel", ("block", "slab"), _r(8, "GGG", "GRG", "GGG", G="glass", R=CRYSTAL), "lit"),
    Material("petal_glass", "Petal Glass", ("block", "panel"), _r(8, "RGR", "GGG", "RGR", R=CRYSTAL, G="glass"), "tone", clear=True),
    Material("blossom_lamp", "Blossom Lamp", ("block",), _r(4, "NRN", "RGR", "NRN", N="gold_nugget", R=CRYSTAL, G="glowstone"), light=15),
)
SHAPE_RECIPES = {"stairs": (("X  ", "XX ", "XXX"), 4), "slab": (("XXX",), 6), "wall": (("XXX", "XXX"), 6), "trapdoor": (("XX", "XX"), 4), "pane": (("XXX", "XXX"), 16), "panel": (("XXX", "XXX"), 16)}
CUT = {"stairs": 1, "slab": 2, "wall": 1, "trapdoor": 1}   # shapes a stonecutter also makes
TONES = ("calm", "amber", "gold")


def block_id(m: Material, shape: str) -> str:
    return m.id if shape == "block" else f"{_one(m.id)}_{shape}"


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
    return {"": m.light}


_SIDES = ("north", "east", "south", "west")
SHAPE_DEFAULTS: dict[str, dict[str, str]] = {
    "block": {}, "stairs": {"facing": "north", "half": "bottom", "shape": "straight"}, "slab": {"type": "bottom"}, "wall": dict.fromkeys(_SIDES, "none") | {"up": "true"},
    "pane": dict.fromkeys(_SIDES, "false"), "trapdoor": {"facing": "north", "half": "bottom", "open": "false", "powered": "false"}, "panel": {"facing": "north"},
}


def default_state(m: Material, shape: str) -> dict[str, str]:
    """All properties of a newly placed block, water aside. A GameTest holds this against the registry."""
    look = {STATES[m.cube][0]: STATES[m.cube][2]} if m.cube in STATES else {"column": {"axis": "y"}, "foot": {"facing": "down"}}.get(m.cube, {}) if shape == "block" else {}
    return SHAPE_DEFAULTS[shape] | look


def find(name: str) -> tuple[Material, str] | None:
    """Material and shape of one of these ids, given without its namespace; nothing for our machines."""
    return next(((m, s) for m in BLOCKS for s in m.shapes if block_id(m, s) == name), None)


def _tex(name: str) -> str:
    return f"{NS}:block/{name}"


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
        return {"variants": {"lit=false": _use(f"{m.id}_off"), "lit=true": _use(m.id)}}, {n: _model("cube_all", {"all": n}) for n in (m.id, f"{m.id}_off")}
    if m.cube == "tone":
        names = [f"{m.id}_{t}{g}" for t in TONES for g in ("", "_glint")]
        return {"variants": {f"tone={t}": _glints(f"{m.id}_{t}") for t in TONES}}, {n: _model("cube_all", {"all": n}, m.clear) for n in names}
    return {"variants": {"": _use(m.id)}}, {m.id: _model("cube_all", {"all": m.id}, m.clear)}


def _seam_model(m: Material) -> Json:
    """Full block in three layers; the one with the line of heat (pixel rows 13 and 14) shines at full strength in the dark."""
    def layer(low: int, high: int, **extra: Any) -> Json:
        faces = {f: {"texture": "#side", "cullface": f} for f in ("north", "east", "south", "west")}
        faces |= {f: {"texture": "#end", "cullface": f} for f, at in (("down", low == 0), ("up", high == 16)) if at}
        return {"from": [0, low, 0], "to": [16, high, 16], "faces": faces} | extra
    bright = {"shade": False, "neoforge_data": {"block_light": 15, "sky_light": 15, "ambient_occlusion": False}}
    return {"parent": "minecraft:block/block", "textures": {"side": _tex(m.id), "end": _tex(m.end), "particle": _tex(m.end)}, "elements": [layer(0, 1), layer(1, 3, **bright), layer(3, 16)]}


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
    skin = {"bottom": m.id, "side": m.id, "top": m.id}
    return {"variants": variants}, {name: _model("stairs", skin), f"{name}_inner": _model("inner_stairs", skin), f"{name}_outer": _model("outer_stairs", skin)}


def _slab(m: Material) -> tuple[Json, dict[str, Json]]:
    name, variants, models = block_id(m, "slab"), {}, {}
    for state, end in ((("lit=false,", "_off"), ("lit=true,", "")) if m.cube == "lit" else (("", ""),)):
        side = f"{name}{end}" if m.id in ("vermilion_inlay", "crystal_panel") else m.id  # patterns drawn anew for the low sides
        skin = {"bottom": m.id + end, "side": side, "top": m.id + end}
        models |= {name + end: _model("slab", skin), f"{name}_top{end}": _model("slab_top", skin)}
        variants |= {f"{state}type=bottom": _use(name + end), f"{state}type=double": _use(m.id + end), f"{state}type=top": _use(f"{name}_top{end}")}
    return {"variants": variants}, models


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


SHAPES = {"block": _cube, "stairs": _stairs, "slab": _slab, "wall": _wall, "pane": _pane, "trapdoor": _trapdoor, "panel": _panel}


def _item(m: Material, shape: str) -> Json:
    if shape == "pane":
        return {"parent": "minecraft:item/generated", "textures": {"layer0": _tex(m.id)}} | ({"render_type": "minecraft:translucent"} if m.clear else {})
    look = {"heat": "_2", "tone": "_calm"}.get(m.cube, "")
    return {"parent": _tex(block_id(m, shape) + {"wall": "_inventory", "trapdoor": "_bottom"}.get(shape, "") + (look if shape in ("block", "panel") else ""))}


# --- Drops, recipes, tags and names -------------------------------------------------------------------


def _drops(name: str, shape: str) -> Json:
    entry: Json = {"type": "minecraft:item", "name": f"{NS}:{name}"}
    if shape == "slab":  # a double slab gives both halves back
        entry["functions"] = [{"function": "minecraft:set_count", "count": 2.0, "add": False, "conditions": [
            {"condition": "minecraft:block_state_property", "block": f"{NS}:{name}", "properties": {"type": "double"}}]}, {"function": "minecraft:explosion_decay"}]
        return {"type": "minecraft:block", "pools": [{"rolls": 1.0, "bonus_rolls": 0.0, "entries": [entry]}], "random_sequence": f"{NS}:blocks/{name}"}
    pool = {"rolls": 1.0, "bonus_rolls": 0.0, "entries": [entry], "conditions": [{"condition": "minecraft:survives_explosion"}]}
    return {"type": "minecraft:block", "pools": [pool], "random_sequence": f"{NS}:blocks/{name}"}


def _shaped(r: Recipe, name: str) -> Json:
    return {"type": "minecraft:crafting_shaped", "category": "building", "pattern": list(r.pattern), "key": {k: {"item": v} for k, v in r.key.items()}, "result": {"id": f"{NS}:{name}", "count": r.count}}


def _cut(source: str, name: str, count: int) -> Json:
    return {"type": "minecraft:stonecutting", "ingredient": {"item": f"{NS}:{source}"}, "result": {"id": f"{NS}:{name}", "count": count}}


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
                    out[f"{data}/recipe/{name}_from_stonecutting.json"] = _cut(m.cut_from, name, 1)
                continue
            pattern, count = SHAPE_RECIPES[shape]
            out[f"{data}/recipe/{name}.json"] = _shaped(Recipe(pattern, {"X": f"{NS}:{m.id}"}, count), name)
            if shape in CUT:
                out[f"{data}/recipe/{name}_from_stonecutting.json"] = _cut(m.id, name, CUT[shape])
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
    blocks = {f"{NS}:{block_id(m, s)}": {"default": default_state(m, s), "light": lights(m)} for m in BLOCKS for s in m.shapes}
    return {"blocks": blocks, "recipes": recipes()}


def tags() -> dict[str, list[str]]:
    """Members to add to vanilla tags, by path under src/main/resources; other members in those files stay."""
    out = {"block/mineable/pickaxe": [f"{NS}:{i}" for i in ids()], "block/needs_stone_tool": [f"{NS}:{block_id(m, s)}" for m in BLOCKS if m.stone_tool for s in m.shapes]}
    for shape, tag in (("stairs", "stairs"), ("slab", "slabs"), ("wall", "walls"), ("trapdoor", "trapdoors")):
        members = [f"{NS}:{block_id(m, shape)}" for m in BLOCKS if shape in m.shapes]
        out |= {f"block/{tag}": members, f"item/{tag}": members}
    return {f"data/minecraft/tags/{k}.json": v for k, v in out.items()}


CATALOGUE = f"data/{NS}/building_blocks.json"


def files() -> dict[str, Json]:
    """Everything written whole; tags and names are shared with other content and merged instead."""
    return resources() | {CATALOGUE: catalogue()}


def names() -> dict[str, str]:
    words = {"block": "", "stairs": " Stairs", "slab": " Slab", "wall": " Wall", "pane": " Pane", "trapdoor": " Trapdoor", "panel": " Panel"}
    return {f"block.{NS}.{block_id(m, s)}": (_one(m.title) + words[s] if words[s] else m.title) for m in BLOCKS for s in m.shapes} | {f"itemGroup.{NS}.building": "Stormkeel Building Blocks"}
