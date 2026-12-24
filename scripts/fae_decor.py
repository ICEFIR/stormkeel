"""Fae decor for players' own ships: empty holders for small flowers, a wreath and a railing, in pearl and gold.

A holder is drawn empty. In the game it shows the model of whatever flower stands in it, moved and made smaller by its `slots`, so no pair of
holder and flower is ever drawn here. `data/neutron/fae_decor.json` carries the slots to the mod. Pictures, boxes and writing come from
`fae_flora`. `assets-src/fae_decor.json` records what this script owns. Standard library only.
"""
from __future__ import annotations

from collections.abc import Callable
from pathlib import Path
from typing import NamedTuple

import fae_cherry
import fae_flora
from fae_flora import NORTH, NS, Box, Canvas, Json, Part, Pixel, Sheet, _ink, _picture, model, turned, up

RECORD = Path("assets-src/fae_decor.json")


class Slot(NamedTuple):
    """Where the foot of a flower stands, in sixteenths, and how large it is drawn."""

    x: float
    y: float
    z: float
    size: float


class Holder(NamedTuple):
    id: str
    title: str
    parts: Callable[[], list[Part]]
    slots: tuple[Slot, ...]
    hangs: str              # floor, wall or ceiling
    takes: str              # tag of the blocks that fit in
    made_of: tuple[str, ...]


# --- Pictures ------------------------------------------------------------------------------------------


def _china(d: int, c: int, x: int) -> tuple[str, int]:
    """Smooth pearl with one soft step, plain enough for small boxes."""
    return "pearl", 4 if d == 0 or x == 0 else 2 if d == 15 or x == 15 else 3


def _soil(d: int, c: int, x: int) -> tuple[str, int]:
    return "moss", (1, 2, 1, 3, 0, 2, 1)[(x * 5 + d * 3) % 7]


def wreath_ring() -> list[list[Pixel]]:
    """A round of leaves, wound with a gold thread, open in the middle."""
    g: list[list[Pixel]] = [[None] * 16 for _ in range(16)]
    for y in range(16):
        for x in range(16):
            a, b = x - 7.5, y - 7.5
            far = (a * a + b * b) ** 0.5
            ragged = (x * 7 + y * 5) % 4 == 0
            if 4.3 - 0.6 * ragged < far < 7.3 + 0.8 * ragged:
                g[y][x] = _ink("leaf", (4, 2, 1, 3)[(x + 2 * y) % 4])
                if 5.3 < far < 6.4 and (x - y) % 5 == 0:
                    g[y][x] = _ink("gold", 3)
    return g


PICTURES = {"china": lambda: _picture(_china), "soil": lambda: _picture(_soil), "wreath": wreath_ring}


def pictures() -> dict[str, list[list[Pixel]]]:
    return {f"fae_flora_{name}": draw() for name, draw in PICTURES.items()}


# --- Holders -------------------------------------------------------------------------------------------


def china(x: tuple[float, float], y: tuple[float, float], z: tuple[float, float], skin: str = "china") -> Box:
    return Box((x[0], y[0], z[0]), (x[1], y[1], z[1]), skin, 0, "all")


def square(half: float, y: tuple[float, float], skin: str = "china") -> Box:
    return china((8 - half, 8 + half), y, (8 - half, 8 + half), skin)


def rim(half: float, y: tuple[float, float], thick: float, skin: str = "china") -> list[Box]:
    """Four sides around an opening."""
    a, b = 8 - half, 8 + half
    return [china((a, b), y, (a, a + thick), skin), china((a, b), y, (b - thick, b), skin), china((a, a + thick), y, (a + thick, b - thick), skin), china((b - thick, b), y, (a + thick, b - thick), skin)]


def pot() -> list[Part]:
    return [square(4, (0, 1), "gold"), square(5, (1, 7)), square(5.2, (7, 7.6), "gold"), *rim(6, (7.6, 10), 1.5), square(4.5, (7.6, 9), "soil")]


def urn() -> list[Part]:
    """The tall one, on a foot."""
    return [square(4.5, (0, 1), "gold"), square(3.5, (1, 3)), square(2.5, (3, 4.5)), square(3.2, (4.5, 5.5), "gold"), square(4, (5.5, 7)), square(5, (7, 12)), square(5.2, (12, 12.6), "gold"), *rim(6, (12.6, 15), 1.5), square(4.5, (12.6, 14), "soil")]


def planter() -> list[Part]:
    return [square(7, (0, 1.5)), square(6.5, (1.5, 6)), square(6.7, (6, 6.6), "gold"), *rim(8, (6.6, 9), 1.5), square(6.5, (6.6, 8), "soil")]


def basket() -> list[Part]:
    """Hangs on a gold chain; three flowers stand round it."""
    chain = [china((7.5, 8.5), (y, y + 1.6), (7.9, 8.1) if k % 2 else (7.5, 8.5), "gold") for k, y in enumerate((8, 9.6, 11.2, 12.8, 14.4))]
    return [square(1.5, (0, 1), "gold"), square(3, (1, 2.5)), square(4.5, (2.5, 4)), square(4.7, (4, 4.6), "gold"), *rim(5.5, (4.6, 7), 1.4), square(4.1, (4.6, 6), "soil"), china((7.6, 8.4), (6, 8), (7.6, 8.4), "gold"), *chain]


def vase() -> list[Part]:
    return [square(2.2, (0, 1), "gold"), square(2.8, (1, 5)), square(2, (5, 6), "gold"), square(1.7, (6, 8)), *rim(2.4, (8, 9.2), 0.9), square(1.5, (8, 8.6), "soil")]


def window_box() -> list[Part]:
    """On the wall to the south; one beside the other they make a long one."""
    return [china((0, 16), (3, 8), (8.5, 16)), china((0, 16), (8, 8.6), (8.3, 16), "gold"), china((0, 16), (8.6, 10.5), (7.5, 9)), china((0, 16), (8.6, 10.5), (15, 16)), china((0, 16), (8.6, 9.6), (9, 15), "soil"),
            china((1.5, 14.5), (1.5, 3), (10.5, 16)), china((3, 13), (0.5, 1.5), (13, 16), "gold")]


def spill(holder: str) -> list[Part]:
    """Leaves over the edge in two or three places, shown as soon as a flower stands in the holder, whichever it is; the rim and the line of gold stay in sight."""
    look = ("spray", 0, 0)
    strand = lambda x, half, top, long, first, k=0: turned(Sheet((x, top - long, 8), half, 5, long, ("drape", first, 0), ("drape", first, 0)), k)   # one strand of the picture, where it is wanted
    if holder == "window_box":   # at both ends and once between, so that the rim and the line of gold stay in sight
        tufts = [Sheet((x, 9.6, 8), 0.4, wide, 4, ("spray", first, 0), ("spray", first, 0), lean=45) for x, wide, first in ((2.6, 5, 0), (13, 6, 9))]
        return [strand(2.5, 0.9, 10.9, 9, 4), strand(13.4, 0.9, 10.9, 11, 11), strand(8.2, 0.9, 10.9, 5, 8), *tufts, Sheet((8, 9.4, 8), -5, 16, 4, look, look)]
    half, top, long = {"pearl_pot": (6.3, 10.3, 7), "pearl_urn": (6.3, 15.3, 9), "pearl_planter": (8.3, 9.3, 7), "hanging_basket": (5.8, 7.3, 10), "pearl_vase": (2.7, 9.4, 5)}[holder]
    side = max(0.0, half - 3)
    tufts = [turned(Sheet((8 + at, top - 1.2, 8), half - 2.4 if half > 3 else 0.6, 5, 4.6, ("spray", first, 0), ("spray", first, 0), lean=45), k) for at, first, k in ((-side, 0, 0), (side, 9, 1), (0, 5, 2))]
    return [strand(8 - side, half, top, long, 4, 0), strand(8 + side, half, top, long * 1.3, 11, 1), strand(8, half, top, long * 0.8, 8, 2), *tufts]


SMALL, LARGE = "fits_small_holders", "fits_large_holders"
HOLDERS: tuple[Holder, ...] = (
    Holder("pearl_pot", "Pearl Pot", pot, (Slot(8, 9, 8, 0.75),), "floor", SMALL, (f"{NS}:pearl", "flower_pot", "gold_nugget")),
    Holder("pearl_urn", "Pearl Urn", urn, (Slot(8, 14, 8, 0.85),), "floor", LARGE, (f"{NS}:pearl", f"{NS}:pearl", "flower_pot", "gold_nugget")),
    Holder("pearl_planter", "Pearl Planter", planter, (Slot(8, 8, 8, 0.9),), "floor", LARGE, (f"{NS}:pearl", f"{NS}:pearl", f"{NS}:pearl", "gold_nugget")),
    Holder("hanging_basket", "Hanging Basket", basket, (Slot(8, 6, 4.9, 0.55), Slot(11, 6, 9.6, 0.55), Slot(5, 6, 9.6, 0.55)), "ceiling", SMALL, (f"{NS}:pearl", "chain", "gold_nugget")),
    Holder("pearl_vase", "Pearl Vase", vase, (Slot(8.5, 8, 8, 0.62), Slot(7, 8, 8.4, 0.5)), "floor", SMALL, (f"{NS}:pearl_slab", "gold_nugget")),
    Holder("window_box", "Window Box", window_box, (Slot(3, 9.4, 12, 0.5), Slot(8, 9.4, 12, 0.56), Slot(13, 9.4, 12, 0.5)), "wall", SMALL, (f"{NS}:pearl_slab", f"{NS}:pearl_slab", "gold_nugget")),
)


# --- Wreath and railing --------------------------------------------------------------------------------


def wreath() -> list[Part]:
    """On the wall or door to the south."""
    look, out = ("wreath", 0, 0), []
    for x, y, skin in ((8, 14, "small_pearl"), (13, 11.2, "small_rose"), (13, 5, "small_pearl"), (8, 2.2, "small_rose"), (3, 5, "small_pearl"), (3, 11.2, "small_rose")):
        out += [Sheet((x, y - 2.5, 14.5), 0, 5, 5, (skin, 9, 9), (skin, 9, 9)), up((x - 0.5, x + 0.5), (y - 0.5, y + 0.5), (13.9, 14.7), "heart")]
    return [Sheet((8, 0, 15.3), 0, 16, 16, look, look), Sheet((8, 0.4, 14.9), 0, 16, 16, look, look), *out]


def rail(part: str) -> list[Part]:
    """Pieces of a railing like those of a wall of the game: posts where it ends, turns or meets, balusters between. A side reaches north."""
    if part == "post":
        return [square(3.4, (0, 1.6)), square(2.6, (1.6, 12.4)), square(2.8, (12.4, 13), "gold"), square(3.4, (13, 16))]
    baluster = [china((7, 9), (2, 4), (2.6, 4.6)), china((6.6, 9.4), (4, 7), (2.2, 5)), china((7.3, 8.7), (7, 12), (2.9, 4.3))]
    return [china((6, 10), (0, 2), (0, 8)), *baluster, china((6.2, 9.8), (12, 12.6), (0, 8), "gold"), china((5.6, 10.4), (12.6, 15), (0, 8))]


# --- Files ---------------------------------------------------------------------------------------------

GARLANDS = {"fae_wreath": "Fae Wreath"}      # hang like the garland of `fae_flora`
RAILINGS = {"pearl_railing": "Pearl Railing"}   # join like a wall of the game
SPIRES = ("spire", "orb")                    # shapes that need a large holder
DATA = f"data/{NS}/fae_decor.json"


def close(parts: list[Part]) -> list[Part]:
    """The same, reaching back to a thin railing in the middle of the next space, as far as the garland does."""
    by = fae_flora.CLOSER
    return [p._replace(at=(p.at[0], p.at[1], p.at[2] + by)) if isinstance(p, Sheet) else p._replace(lo=(*p.lo[:2], p.lo[2] + by), hi=(*p.hi[:2], p.hi[2] + by)) for p in parts]


def models() -> dict[str, Json]:
    out = {h.id: model(h.parts()) for h in HOLDERS} | {f"{h.id}_leaves": model(spill(h.id)) for h in HOLDERS}
    out |= {"fae_wreath": model(wreath()), "fae_wreath_close": model(close(wreath()))}
    return out | {f"pearl_railing_{part}": model(rail(part)) for part in ("post", "side")}


def _icon(parts: list[Part], size: float, flat: bool = False) -> Json:
    out = model(parts)
    heights = [e[end][1] for e in out["elements"] for end in ("from", "to")]
    sink = round((8 - (min(heights) + max(heights)) / 2) * size, 2)
    return out | {"display": {"gui": {"rotation": [0, 180, 0] if flat else [25, 45, 0], "translation": [0, sink, 0], "scale": [size] * 3}, "fixed": {"translation": [0, sink, 0], "scale": [size] * 3},
                              "ground": {"translation": [0, 2, 0], "scale": [0.3] * 3}, "thirdperson_righthand": {"rotation": [75, 45, 0], "translation": [0, 2.5, 0], "scale": [0.375] * 3},
                              "firstperson_righthand": {"rotation": [0, 45, 0], "scale": [0.4] * 3}, "firstperson_lefthand": {"rotation": [0, 225, 0], "scale": [0.4] * 3}}}


def _state(h: Holder) -> Json:
    if h.hangs != "wall":
        return {"variants": {"": fae_flora._use(h.id)}}
    return {"variants": {f"facing={way}": fae_flora._use(h.id, y) for way, y in NORTH.items()}}


def _railing_state(name: str) -> Json:
    sides = [{"when": {way: "low|tall"}, "apply": fae_flora._use(f"{name}_side", y)} for way, y in NORTH.items()]
    # The game leaves the post out where four sides meet; here it covers the joint.
    post = {"OR": [{"up": "true"}, {way: "low|tall" for way in NORTH}]}
    return {"multipart": [{"when": post, "apply": fae_flora._use(f"{name}_post")}, *sides]}


def files() -> dict[str, Json]:
    """Every file written whole, by its path under src/main/resources."""
    assets, data, out = f"assets/{NS}", f"data/{NS}", {}
    out |= {f"{assets}/models/block/{name}.json": m for name, m in models().items()}
    for h in HOLDERS:
        out[f"{assets}/blockstates/{h.id}.json"] = _state(h)
        out[f"{assets}/models/item/{h.id}.json"] = _icon(h.parts(), 0.72)
        out[f"{data}/recipe/{h.id}.json"] = fae_flora._shapeless(h.made_of, f"{NS}:{h.id}", 1, "building")
    out[f"{assets}/blockstates/fae_wreath.json"] = {"variants": {f"close={str(c).lower()},facing={way}": fae_flora._use("fae_wreath" + "_close" * c, y) for way, y in NORTH.items() for c in (False, True)}}
    out[f"{assets}/models/item/fae_wreath.json"] = _icon(wreath(), 0.95, True)
    out[f"{data}/recipe/fae_wreath.json"] = fae_flora._shapeless((f"{NS}:elorgarland", f"{NS}:elorgarland", "gold_nugget"), f"{NS}:fae_wreath", 1, "building")
    out[f"{assets}/blockstates/pearl_railing.json"] = _railing_state("pearl_railing")
    out[f"{assets}/models/item/pearl_railing.json"] = _icon([*rail("post"), *rail("side"), *(turned(b, 2) for b in rail("side"))], 0.62)
    out[f"{data}/recipe/pearl_railing.json"] = {"type": "minecraft:crafting_shaped", "category": "building", "pattern": ["PPP", "SNS", "PPP"], "key": {"P": {"item": f"{NS}:pearl_slab"}, "S": {"item": f"{NS}:pearl_upright_slab"}, "N": {"item": "minecraft:gold_nugget"}}, "result": {"id": f"{NS}:pearl_railing", "count": 8}}
    for name in names_by_id():
        out[f"{data}/loot_table/blocks/{name}.json"] = {"type": "minecraft:block", "pools": [{"rolls": 1.0, "bonus_rolls": 0.0, "entries": [{"type": "minecraft:item", "name": f"{NS}:{name}"}], "conditions": [{"condition": "minecraft:survives_explosion"}]}], "random_sequence": f"{NS}:blocks/{name}"}
    of = lambda *shapes: [f"{NS}:{p.id}" for p in fae_flora.PLANTS if p.shape in shapes]
    out[f"{data}/tags/block/{SMALL}.json"] = {"values": ["#minecraft:small_flowers", *of("fan"), *(f"{NS}:{k.id}_sapling" for k in fae_cherry.KINDS)]}
    out[f"{data}/tags/block/{LARGE}.json"] = {"values": [f"#{NS}:{SMALL}", *of(*SPIRES)]}
    out[DATA] = {"holders": [{"id": h.id, "hangs": h.hangs, "takes": h.takes, "outline": _outline(h.parts()), "slots": [list(s) for s in h.slots]} for h in HOLDERS], "garlands": list(GARLANDS), "railings": list(RAILINGS)}
    return out


def _outline(parts: list[Part]) -> list[float]:
    """The box around it, for the mouse and the feet."""
    boxes = [p for p in parts if isinstance(p, Box)]
    return [min(b.lo[i] for b in boxes) for i in range(3)] + [max(b.hi[i] for b in boxes) for i in range(3)]


def names_by_id() -> dict[str, str]:
    return {h.id: h.title for h in HOLDERS} | GARLANDS | RAILINGS


def tags() -> dict[str, list[str]]:
    stone = [f"{NS}:{n}" for n in (*(h.id for h in HOLDERS), *RAILINGS)]
    walls = [f"{NS}:{n}" for n in RAILINGS]
    return {"data/minecraft/tags/block/mineable/pickaxe.json": stone, "data/minecraft/tags/block/walls.json": walls, "data/minecraft/tags/item/walls.json": walls}


def owned() -> fae_flora.Owned:
    return fae_flora.Owned(RECORD, "scripts/fae_decor.py", fae_flora.whole(files(), pictures()), tags(), {f"block.{NS}.{k}": v for k, v in names_by_id().items()})


def write(root: Path) -> None:
    fae_flora.write(root, owned())


def check(root: Path) -> list[str]:
    return fae_flora.check(root, owned())
