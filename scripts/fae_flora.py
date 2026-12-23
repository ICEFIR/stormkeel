"""The eight fae plants: their names, pictures and models, all drawn from code.

`PLANTS` is the one place for names. Models are boxes on the grid of sixteenths. A petal or a leaf knows where its tip is, and its
picture is laid from there: the first row of a picture is the tip, the middle column the vein. So one picture serves every size, and a
petal in steps still reads as one petal. Plants two blocks high are drawn whole and cut at the edge of the block.

Only what shines is drawn at full strength in the dark: hearts, lanterns and the two riper crystals.
Standard library only.
"""
from __future__ import annotations

from collections.abc import Callable
import math
from typing import Any, NamedTuple

Json = dict[str, Any]
RGBA = tuple[int, int, int, int]
Point = tuple[float, float, float]
NS = "neutron"


class Plant(NamedTuple):
    """One block. A new plant or colouring is one more line in `PLANTS`; a colouring takes the shape of another plant."""

    id: str
    title: str
    shape: str          # one of `SHAPES`: its boxes, and which states it has
    colour: str = ""    # one of `COLOURS`, for the petals; nothing else changes
    grows: str = "soil" # soil, water, wall, ceiling, or anywhere for the wood
    light: int = 0      # what the open or lit state gives the world; hearts shine for the eye alone


PLANTS: tuple[Plant, ...] = (
    Plant("lirabel", "Lirabel", "low", "pearl"),
    Plant("rosalor", "Rosalor", "tall", "rose"),
    Plant("nirelot", "Nirelot", "lily", "blush", "water"),
    Plant("alorvine", "Alorvine", "climber", "sky", "wall"),
    Plant("sorelume", "Sorelume", "lantern", "", "ceiling", 11),
    Plant("alenbark", "Alenbark", "bark", "", "anywhere"),
    Plant("alenbark_bough", "Alenbark Bough", "bough", "", "anywhere"),
    Plant("alenbark_leaves", "Alenbark Leaves", "tier", "rose", "anywhere"),
    Plant("fiorlume", "Fiorlume", "crystal", "", "soil", 9),
    Plant("alorrose", "Alorrose", "queen", "crimson"),
)

# Petals: the ramp they are drawn with, and whether their tips have a rim of gold. Crimson is the Queen's alone.
COLOURS: dict[str, tuple[str, bool]] = {
    "pearl": ("pearl", False), "rose": ("rose", False), "blush": ("blush", False), "sky": ("sky", False),
    "lilac": ("lilac", False), "pale_gold": ("pale_gold", False), "crimson": ("crimson", True),
}

# --- Pictures ------------------------------------------------------------------------------------------

# Five steps from shadow to light.
RAMPS: dict[str, tuple[str, ...]] = {
    "leaf": ("355A58", "456F6A", "56877D", "669A8E", "7FB0A3"),
    "pearl": ("CDC2CB", "DDD5D9", "E9E3E1", "F4F1EA", "FCFAF5"),
    "rose": ("C06C87", "D98CA2", "E7A4B6", "F0B9C8", "FAD9E1"),
    "blush": ("DB90A7", "EBAEBF", "F3C9D3", "F8E4E6", "FDF6F3"),
    "lilac": ("9A86BE", "B09DD0", "C6B6DF", "D9CDEB", "EEE7F7"),
    "pale_gold": ("CDAE76", "DEC48E", "EAD6A8", "F3E5C3", "FBF4E0"),
    "crimson": ("6A1423", "851B2B", "9E2232", "B22F3E", "C9474F"),
    "gold": ("9C7634", "BF9647", "D9B25F", "E8C97E", "F6E2A8"),
    "sky": ("86ABDD", "9FC2EA", "B8D7F4", "D0E6FA", "EAF5FD"),
    "crystal": ("4FAED0", "6FCBE6", "8EE3F5", "B4F0FB", "E4FCFF"),
    "dull": ("7C9AB8", "90AFCB", "A6C3DB", "BDD5E6", "D6E6F0"),
    "heart": ("EFA94A", "F8C262", "FFD67C", "FFE49C", "FFF0C2"),
    "bark": ("B3A9AE", "C9C0C2", "DAD3D1", "E8E3DD", "F3F0EA"),
}


def _ink(ramp: str, step: int) -> RGBA:
    h = RAMPS[ramp][max(0, min(4, step))]
    return int(h[:2], 16), int(h[2:4], 16), int(h[4:], 16), 255


def _picture(ink: Callable[[int, int, int], tuple[str, int]]) -> list[list[RGBA]]:
    """`ink` gets the distance from the tip, the distance from the middle, and the plain column."""
    return [[_ink(*ink(y, 7 - x if x < 8 else x - 8, x)) for x in range(16)] for y in range(16)]


def _petal(ramp: str, rim: bool) -> Callable[[int, int, int], tuple[str, int]]:
    """Light at the tip, deeper towards the heart, with a vein in the middle. A rim is one pixel of gold along the tip."""
    def ink(d: int, c: int, x: int) -> tuple[str, int]:
        if rim:
            return ("gold", 3) if d < 1 else (ramp, (3 if d < 4 else 2 if d < 8 else 1) - (c == 0))
        step = 4 if d < 2 else 3 if d < 6 else 2 if d < 9 else 1
        return ramp, step - (c == 0 and 2 <= d) + (c == 2 and d in (5, 8))
    return ink


def _leaf(d: int, c: int, x: int) -> tuple[str, int]:
    return "leaf", 3 if c == 0 or d < 1 else 1 if (d + c) % 5 == 4 and c % 3 else 2


def _stem(d: int, c: int, x: int) -> tuple[str, int]:
    return "leaf", (2 if x % 2 else 1) - (d % 8 == 6)


def _calyx(d: int, c: int, x: int) -> tuple[str, int]:
    return ("gold", 3 if d < 1 else 2) if d < 2 else _leaf(d, c, x)


def _gem(ramp: str) -> Callable[[int, int, int], tuple[str, int]]:
    """Upright facets with one bright edge, as the ship's crystals have them."""
    def ink(d: int, c: int, x: int) -> tuple[str, int]:
        facet = {5: 4, 6: 3, 7: 3, 8: 2, 9: 2, 10: 1}.get(x, 2)
        return ramp, facet + (d < 3) - (d > 11) - ((d + x) % 9 == 0)
    return ink


def _lamp(d: int, c: int, x: int) -> tuple[str, int]:
    """Pale bars and a bright drop of light between them."""
    if c == 2 or c > 3:
        return "crystal", 2
    return "crystal", 4 if d in (2, 3, 4) and c < 2 or d == 5 and c == 0 else 3


def _heart(d: int, c: int, x: int) -> tuple[str, int]:
    return "heart", 4 if c == 0 and d % 4 < 2 else 3 if c < 2 else 2


def _bark(d: int, c: int, x: int) -> tuple[str, int]:
    """Pearl bark: pale, with short grey dashes across, like birch but cool."""
    dash = {(2, 1), (2, 2), (2, 3), (5, 9), (5, 10), (5, 11), (5, 12), (8, 5), (8, 6), (11, 13), (11, 14), (13, 2), (13, 3), (13, 4), (14, 8), (14, 9)}
    return "bark", 0 if (d, x) in dash else 2 if (d + 1, x) in dash or x in (0, 7) else 4 if x in (4, 11) and d % 5 else 3


def _bark_end(d: int, c: int, x: int) -> tuple[str, int]:
    ring = max(c, abs(d - 8) if d >= 8 else 7 - d)
    return "bark", 1 if ring == 7 else 3 if ring % 3 else 2


def _bush(d: int, c: int, x: int) -> tuple[str, int]:
    """Short dashes of leaf that tile, flat steps and no noise."""
    k = (x + (d // 2 % 2) * 2 + d // 4 * 3) % 5
    return "leaf", (1 if d % 2 else 2) if k < 2 else 3 if k == 2 and d % 2 == 0 else 2 if k < 4 else 1


PICTURES: dict[str, Callable[[int, int, int], tuple[str, int]]] = {
    "leaf": _leaf, "stem": _stem, **{f"petal_{name}": _petal(*look) for name, look in COLOURS.items()},
    "calyx": _calyx, "gold": lambda d, c, x: ("gold", 3 if d % 4 == 0 else 2), "gem": _gem("crystal"), "gem_dull": _gem("dull"),
    "lamp": _lamp, "heart": _heart, "bark": _bark, "bark_end": _bark_end, "bush": _bush,
}


def pictures() -> dict[str, list[list[RGBA]]]:
    return {f"fae_flora_{name}": _picture(ink) for name, ink in PICTURES.items()}


# --- Boxes ---------------------------------------------------------------------------------------------

TURN = {"north": "east", "east": "south", "south": "west", "west": "north", "up": "up", "down": "down"}
SHINES = {"heart", "lamp", "gem"}
SIDES = ("down", "up", "north", "south", "west", "east")


class Box(NamedTuple):
    lo: Point
    hi: Point
    skin: str
    tip: float               # where the petal ends, along `way`
    way: str = "up"          # which way it grows; "all" lays the picture by place, as on a full block


def up(x: tuple[float, float], y: tuple[float, float], z: tuple[float, float], skin: str, tip: float | None = None) -> Box:
    return Box((x[0], y[0], z[0]), (x[1], y[1], z[1]), skin, y[1] if tip is None else tip)


def flat(x: tuple[float, float], y: tuple[float, float], z: tuple[float, float], way: str, tip: float, skin: str = "leaf") -> Box:
    return Box((x[0], y[0], z[0]), (x[1], y[1], z[1]), skin, tip, way)


def turned(b: Box, times: int = 1) -> Box:
    """A quarter turn to the right about the middle of the block, seen from above."""
    for _ in range(times % 4):
        (x0, y0, z0), (x1, y1, z1) = b.lo, b.hi
        tip = 16 - b.tip if b.way in ("south", "north") else b.tip
        b = Box((16 - z1, y0, x0), (16 - z0, y1, x1), b.skin, tip, TURN.get(b.way, b.way))
    return b


def moved(boxes: list[Box], x: float = 0, y: float = 0, z: float = 0) -> list[Box]:
    shift = {"up": y, "east": x, "west": x, "north": z, "south": z, "all": 0}
    return [Box((b.lo[0] + x, b.lo[1] + y, b.lo[2] + z), (b.hi[0] + x, b.hi[1] + y, b.hi[2] + z), b.skin, b.tip + shift[b.way], b.way) for b in boxes]


def ring(*boxes: Box, turns: tuple[int, ...] = (0, 1, 2, 3)) -> list[Box]:
    return [turned(b, k) for k in turns for b in boxes]


def _uv(b: Box, side: str) -> tuple[list[float], int]:
    """The part of the picture on one side, and its turn."""
    size = [h - l for l, h in zip(b.lo, b.hi)]
    start = lambda width: 8 - math.ceil(width / 2)
    if b.way == "all":
        (x0, y0, z0), (x1, y1, z1) = b.lo, b.hi
        return {"up": [x0, z0, x1, z1], "down": [x0, 16 - z1, x1, 16 - z0], "north": [16 - x1, 16 - y1, 16 - x0, 16 - y0], "south": [x0, 16 - y1, x1, 16 - y0],
                "west": [z0, 16 - y1, z1, 16 - y0], "east": [16 - z1, 16 - y1, 16 - z0, 16 - y0]}[side], 0
    if b.way == "up":
        first, last = b.tip - b.hi[1], b.tip - b.lo[1]
        if last > 16:   # a long stem starts over
            first, last = first - (last - 16), 16
        if side in ("up", "down"):
            row = max(0, min(15, first if side == "up" else last - 1))
            if size[0] == size[2] and size[0] > 2 and row + size[2] <= 16:
                return [start(size[0]), row, start(size[0]) + size[0], row + size[2]], 0
            return [start(size[0]), row, start(size[0]) + size[0], row + 1], 0
        wide, broad = (size[0] if side in ("north", "south") else size[2]), max(size[0], size[2])
        left = start(broad) + (broad - wide)   # the thin edge shows the rim of the petal
        return [left, first, left + wide, last], 0
    along, across = (0, 2) if b.way in ("east", "west") else (2, 0)
    near = abs(b.tip - (b.hi if b.way in ("east", "south") else b.lo)[along])
    left = start(size[across])
    if side in ("up", "down"):
        turn = {"north": 0, "east": 90, "south": 180, "west": 270}[b.way] if side == "up" else {"south": 0, "east": 90, "north": 180, "west": 270}[b.way]
        return [left, near, left + size[across], near + size[along]], turn
    return [left, near, left + 1, near + 1], 0


def _hidden(b: Box, side: str, others: list[Box]) -> bool:
    """Whether another box lies against the whole side."""
    axis = {"down": 1, "up": 1, "north": 2, "south": 2, "west": 0, "east": 0}[side]
    out = side in ("up", "south", "east")
    at = (b.hi if out else b.lo)[axis]
    rest = [a for a in range(3) if a != axis]
    return any((o.lo[axis] <= at < o.hi[axis] if out else o.lo[axis] < at <= o.hi[axis]) and all(o.lo[a] <= b.lo[a] and b.hi[a] <= o.hi[a] for a in rest) for o in others if o is not b)


def _cut(b: Box, low: float) -> Box | None:
    """What of a box lies in the block that starts at height `low`, seen from there."""
    y0, y1 = max(b.lo[1], low) - low, min(b.hi[1], low + 16) - low
    return None if y0 >= y1 else Box((b.lo[0], y0, b.lo[2]), (b.hi[0], y1, b.hi[2]), b.skin, b.tip - low * (b.way == "up"), b.way)


def model(boxes: list[Box], low: float = 0, colour: str = "pearl") -> Json:
    """The game's model of the boxes with petals of a colour, or of the block of them that starts at height `low`."""
    elements, skins = [], {}
    for b in boxes:
        part = _cut(b, low)
        if part is None:
            continue
        faces = {}
        for side in SIDES:
            if _hidden(b, side, boxes) or side == "up" and b.hi[1] > low + 16 or side == "down" and b.lo[1] < low:
                continue
            uv, turn = _uv(part, side)
            faces[side] = {"uv": uv, "texture": f"#{b.skin}"} | ({"rotation": turn} if turn else {})
            axis, edge = {"down": (1, 0), "up": (1, 16), "north": (2, 0), "south": (2, 16), "west": (0, 0), "east": (0, 16)}[side]
            if (part.hi if edge else part.lo)[axis] == edge:
                faces[side]["cullface"] = side
        if not faces:
            continue
        skins[b.skin] = f"{NS}:block/fae_flora_{b.skin}" + (f"_{colour}" if b.skin == "petal" else "")
        light = {"shade": False, "neoforge_data": {"block_light": 15, "sky_light": 15, "ambient_occlusion": False}} if b.skin in SHINES else {}
        elements.append({"from": list(part.lo), "to": list(part.hi), "faces": faces} | light)
    particle = next((v for k, v in skins.items() if k not in ("leaf", "stem", "heart")), next(iter(skins.values())))
    return {"parent": "minecraft:block/block", "ambientocclusion": False, "textures": skins | {"particle": particle}, "elements": elements}


# --- The plants ----------------------------------------------------------------------------------------


def _small_bloom(x: float, z: float, y: float) -> list[Box]:
    """A pearl cup six wide: four petals apart from each other, so the heart shows between them."""
    petals = [((x - 1, x + 1), (z - 3, z - 2)), ((x - 1, x + 1), (z + 2, z + 3)), ((x - 3, x - 2), (z - 1, z + 1)), ((x + 2, x + 3), (z - 1, z + 1))]
    return [up((x - 2, x + 2), (y, y + 2), (z - 2, z + 2), "petal", y + 7), up((x - 1, x + 1), (y + 2, y + 3), (z - 1, z + 1), "heart"), *(up(a, (y + 1, y + 4), b, "petal", y + 4) for a, b in petals)]


def low() -> list[Box]:
    leaves = ring(flat((6, 10), (0, 1), (2, 6), "north", 0), flat((7, 9), (1, 2), (0, 3), "north", 0))
    corner = ring(flat((2, 6), (0, 1), (2, 6), "west", 0))
    return [up((6, 10), (0, 1), (6, 10), "leaf", 4), *leaves, *corner, *_small_bloom(4, 11, 2), *_small_bloom(12, 11, 2), *_small_bloom(8, 4, 3), *ring(flat((0, 2), (1, 2), (1, 3), "west", 0)), up((3, 5), (1, 2), (10, 12), "stem"), up((11, 13), (1, 2), (10, 12), "stem"), up((7, 9), (2, 3), (3, 5), "stem")]


def _stalk(top: float, leaf_at: float) -> list[Box]:
    """A straight stem with two upright leaves in steps, one on each side."""
    blade = [up((9, 11), (leaf_at, leaf_at + 3), (7, 9), "leaf", leaf_at + 8), up((10, 13), (leaf_at + 3, leaf_at + 5), (7, 9), "leaf", leaf_at + 8), up((12, 15), (leaf_at + 5, leaf_at + 7), (7, 9), "leaf", leaf_at + 8), up((14, 15), (leaf_at + 7, leaf_at + 8), (7, 9), "leaf")]
    return [up((7, 9), (0, top), (7, 9), "stem"), *blade, *(turned(b, 2) for b in moved(blade, y=2))]


def tall() -> list[Box]:
    bloom = [*ring(up((6, 10), (0, 2), (3, 5), "leaf")), up((5, 11), (1, 2), (5, 11), "leaf", 6), up((4, 12), (2, 4), (4, 12), "petal", 12),
             *ring(up((6, 10), (3, 7), (3, 4), "petal", 11), up((6, 10), (6, 9), (2, 3), "petal", 11), up((7, 9), (8, 11), (1, 2), "petal", 11)),
             *ring(up((3, 5), (3, 9), (3, 5), "petal", 13), up((2, 4), (8, 12), (2, 4), "petal", 13), up((1, 3), (11, 13), (1, 3), "petal", 13)),
             up((7, 9), (4, 10), (7, 9), "heart")]
    return [*_stalk(14, 2), *moved(bloom, y=13)]


def queen() -> list[Box]:
    bloom = [*ring(up((6, 10), (0, 2), (3, 5), "leaf")), up((6, 10), (0, 1), (6, 10), "gold"), up((5, 11), (1, 2), (5, 11), "leaf", 6), up((4, 12), (2, 4), (4, 12), "petal", 11),
             *ring(up((5, 11), (3, 7), (3, 4), "petal", 10), up((6, 10), (6, 9), (2, 3), "petal", 10), up((7, 9), (8, 10), (1, 2), "petal", 10)),
             *ring(up((3, 5), (3, 9), (3, 5), "petal", 12), up((2, 4), (7, 11), (2, 4), "petal", 11), up((1, 3), (10, 12), (1, 3), "petal", 12)),
             up((7, 9), (4, 10), (7, 9), "heart")]
    return [*_stalk(10, 0), *moved(bloom, y=9)]


def _pad() -> list[Box]:
    return [flat((2, 14), (0, 1), (0, 16), "north", 0), flat((0, 2), (0, 1), (2, 14), "north", 2), flat((14, 16), (0, 1), (2, 14), "north", 2)]


def lily(form: str) -> list[Box]:
    if form == "pad":
        return _pad()
    if form == "bud":
        pad = [flat((4, 12), (0, 1), (3, 13), "north", 1), flat((3, 4), (0, 1), (5, 11), "north", 4), flat((12, 13), (0, 1), (5, 11), "north", 4)]
        return [*pad, up((7, 9), (1, 7), (7, 9), "stem"), up((5, 11), (6, 9), (5, 11), "leaf"), *ring(up((7, 9), (8, 11), (4, 5), "leaf")),
                up((6, 10), (9, 13), (6, 10), "petal", 21), up((7, 9), (13, 15), (7, 9), "petal", 21)]
    return [*_pad(), up((4, 12), (1, 2), (4, 12), "petal", 9),
            *ring(flat((5, 11), (1, 2), (2, 4), "north", -4, "petal"), up((6, 10), (2, 4), (1, 2), "petal", 5), up((7, 9), (3, 5), (0, 1), "petal", 5)),
            *ring(up((3, 5), (2, 5), (3, 5), "petal", 8), up((2, 4), (4, 7), (2, 4), "petal", 7)),
            *ring(up((6, 10), (2, 5), (4, 5), "petal", 7), up((7, 9), (5, 7), (4, 5), "petal", 7)), up((7, 9), (2, 7), (7, 9), "heart")]


def _star(x: float, y: float) -> list[Box]:
    """An open flower six wide on the wall behind it (the south side)."""
    return [up((x - 3, x - 1), (y - 1, y + 1), (14, 15), "petal", y + 2), up((x + 1, x + 3), (y - 1, y + 1), (14, 15), "petal", y + 2), up((x - 1, x + 1), (y - 3, y + 3), (14, 15), "petal", y + 3),
            up((x - 1, x + 1), (y - 1, y + 1), (13, 14), "heart")]


def climber(top: bool) -> list[Box]:
    """Grows on the south side of its space, on the wall behind."""
    leaf = lambda y: [up((9, 12), (y, y + 2), (15, 16), "leaf", y + 4), up((10, 14), (y + 2, y + 3), (15, 16), "leaf", y + 4), up((12, 15), (y + 3, y + 4), (15, 16), "leaf")]
    mirror = lambda boxes: [b._replace(lo=(16 - b.hi[0], *b.lo[1:]), hi=(16 - b.lo[0], *b.hi[1:])) for b in boxes]
    if top:
        return [up((7, 9), (0, 11), (15, 16), "stem"), *leaf(2), *mirror(leaf(2)), *_star(8, 11)]
    return [up((7, 9), (0, 16), (15, 16), "stem"), *leaf(1), *mirror(leaf(9)), *_star(4, 4), *_star(12, 12)]


def _twigs(y: float) -> list[Box]:
    return [flat((9, 12), (y, y + 1), (7, 9), "east", 12), up((11, 13), (y + 1, y + 2), (7, 9), "leaf"), flat((4, 7), (y + 3, y + 4), (7, 9), "west", 4), up((3, 5), (y + 4, y + 5), (7, 9), "leaf")]


def lantern(tip: bool) -> list[Box]:
    if not tip:
        return [up((7, 9), (0, 16), (7, 9), "stem"), *_twigs(2), *(turned(b) for b in _twigs(9))]
    return [up((7, 9), (12, 16), (7, 9), "stem"), up((6, 10), (11, 12), (6, 10), "gold"), up((5, 11), (10, 11), (5, 11), "gold"),
            up((4, 12), (4, 10), (4, 12), "lamp"), up((5, 11), (2, 4), (5, 11), "lamp", 10), up((7, 9), (0, 2), (7, 9), "lamp", 10)]


def bough(part: str) -> list[Box]:
    """Pieces of a thin trunk: the middle, an arm to the north or up, and the foot on the ground."""
    bark = lambda x, y, z: Box((x[0], y[0], z[0]), (x[1], y[1], z[1]), "bark", 0, "all")
    return {"core": [bark((5, 11), (5, 11), (5, 11))], "north": [bark((6, 10), (2, 6), (3, 5)), bark((6, 10), (4, 7), (0, 3))], "up": [bark((5, 11), (11, 16), (5, 11))], "down": [bark((5, 11), (0, 5), (5, 11))],
            "foot": [bark((5, 11), (0, 5), (5, 11)), *(b for b in ring(bark((5, 11), (0, 3), (3, 5)), bark((6, 10), (0, 1), (1, 3))))]}[part]


def _blossom(x: float, y: float, z: float) -> list[Box]:
    """Four petals lying open round a heart, four wide."""
    return [up((x - 2, x + 2), (y, y + 1), (z - 1, z + 1), "petal", y + 2), up((x - 1, x + 1), (y, y + 1), (z - 2, z - 1), "petal", y + 2), up((x - 1, x + 1), (y, y + 1), (z + 1, z + 2), "petal", y + 2), up((x - 0.5, x + 0.5), (y + 1, y + 2), (z - 0.5, z + 0.5), "heart")]


def leaves() -> list[Box]:
    """A flat tier of leaves with open blossoms on it and on its rims."""
    bush = lambda x, y, z: Box((x[0], y[0], z[0]), (x[1], y[1], z[1]), "bush", 0, "all")
    rim = [up((3, 7), (4, 6), (-1, 0), "petal", 7), up((4, 6), (3, 4), (-1, 0), "petal", 7), up((4, 6), (6, 7), (-1, 0), "petal", 7), up((4.5, 5.5), (4.5, 5.5), (-1.5, -1), "heart")]
    return [bush((4, 12), (0, 3), (4, 12)), bush((0, 16), (3, 7), (0, 16)), bush((2, 14), (7, 9), (2, 14)), *_blossom(5, 9, 11), *_blossom(11, 9, 5), *ring(*rim)]


def crystal(age: int) -> list[Box]:
    if age == 0:
        blades = ring(up((6, 10), (0, 3), (3, 5), "leaf", 5), up((7, 9), (2, 5), (1, 3), "leaf", 5)) + ring(up((3, 5), (0, 4), (3, 5), "leaf", 5))
        return [*blades, up((5, 11), (0, 4), (5, 11), "leaf", 6), up((5, 11), (4, 6), (5, 11), "gem_dull", 10), up((6, 10), (6, 8), (6, 10), "gem_dull", 10), up((7, 9), (8, 10), (7, 9), "gem_dull", 10)]
    if age == 1:
        blades = ring(up((5, 11), (1, 6), (3, 4), "leaf", 11), up((6, 10), (5, 9), (2, 3), "leaf", 11)) + ring(up((3, 5), (1, 8), (3, 5), "leaf", 11), up((2, 4), (7, 11), (2, 4), "leaf", 11))
        return [*blades, up((4, 12), (0, 2), (4, 12), "leaf", 11), up((5, 11), (2, 12), (5, 11), "gem", 16), up((6, 10), (12, 14), (6, 10), "gem", 16), up((7, 9), (14, 16), (7, 9), "gem", 16)]
    blades = ring(up((5, 11), (6, 11), (3, 4), "calyx", 14), up((6, 10), (10, 14), (2, 3), "calyx", 14)) + ring(up((3, 5), (6, 13), (3, 5), "calyx", 17), up((2, 4), (12, 17), (2, 4), "calyx", 17))
    return [up((4, 12), (0, 1), (4, 12), "leaf", 5), up((6, 10), (1, 4), (6, 10), "leaf", 5), up((5, 11), (3, 4), (5, 11), "gold"), *blades, up((4, 12), (4, 7), (4, 12), "leaf", 11),
            up((5, 11), (7, 24), (5, 11), "gem", 30), up((6, 10), (24, 27), (6, 10), "gem", 30), up((7, 9), (27, 30), (7, 9), "gem", 30)]


# --- Shapes: every model of a plant, by the end of its name -------------------------------------------

SHAPES: dict[str, Callable[[], dict[str, tuple[list[Box], float]]]] = {
    "low": lambda: {"": (low(), 0)},
    "tall": lambda: {"_lower": (tall(), 0), "_upper": (tall(), 16)},
    "queen": lambda: {"_lower": (queen(), 0), "_upper": (queen(), 16)},
    "lily": lambda: {f"_{form}": (lily(form), 0) for form in ("bloom", "bud", "pad")},
    "climber": lambda: {"": (climber(False), 0), "_top": (climber(True), 0)},
    "lantern": lambda: {"": (lantern(True), 0), "_strand": (lantern(False), 0)},
    "bark": lambda: {"": ([Box((0, 0, 0), (16, 16, 16), "bark", 0, "all")], 0)},
    "bough": lambda: {f"_{part}": (bough(part), 0) for part in ("core", "north", "up", "down", "foot")},
    "tier": lambda: {"": (leaves(), 0)},
    "crystal": lambda: {"_bud": (crystal(0), 0), "_growing": (crystal(1), 0), "_ripe_lower": (crystal(2), 0), "_ripe_upper": (crystal(2), 16)},
}


def models(plant: Plant) -> dict[str, Json]:
    return {plant.id + end: model(boxes, start, plant.colour or "pearl") for end, (boxes, start) in SHAPES[plant.shape]().items()}
