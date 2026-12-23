"""The fae plants: their names, pictures and models, all drawn from code.

`PLANTS` is the one place for names, colours and light. Petals and leaves are thin sheets, slightly tilted, whose pointed outline is
drawn in the picture with clear pixels: one sheet shows a whole fan of slender petals. Two rings of them stand round a small heart. The
inner side of a petal is painted warm near the heart, because the game does not light it from there. Stems, crystals, lanterns and wood
are boxes on the grid of sixteenths. A tall plant is drawn whole; each half takes the parts that start in it.

Only hearts, lanterns and the two riper crystals are drawn at full strength in the dark. Standard library only.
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
    light: int = 0      # what the open or lit state gives the world


PLANTS: tuple[Plant, ...] = (
    Plant("lirabel", "Lirabel", "low", "pearl", light=3),
    Plant("rosalor", "Rosalor", "tall", "rose", light=5),
    Plant("nirelot", "Nirelot", "lily", "blush", "water", 4),
    Plant("alorvine", "Alorvine", "climber", "sky", "wall", 3),
    Plant("sorelume", "Sorelume", "lantern", "", "ceiling", 11),
    Plant("alenbark", "Alenbark", "bark", "", "anywhere"),
    Plant("alenbark_bough", "Alenbark Bough", "bough", "", "anywhere"),
    Plant("alenbark_leaves", "Alenbark Leaves", "tier", "rose", "anywhere", 3),
    Plant("fiorlume", "Fiorlume", "crystal", "", "soil", 9),
    Plant("alorrose", "Alorrose", "queen", "crimson", light=5),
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
    "rose": ("BE6C88", "D88BA2", "E8A5B7", "F1BCCA", "FADCE4"),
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


Pixel = RGBA | None


def _mix(a: RGBA, b: RGBA, part: float) -> RGBA:
    return tuple(round(x + (y - x) * part) for x, y in zip(a, b))


def _picture(ink: Callable[[int, int, int], tuple[str, int]]) -> list[list[Pixel]]:
    """A full picture. `ink` gets the row, the distance from the middle, and the column."""
    return [[_ink(*ink(y, 7 - x if x < 8 else x - 8, x)) for x in range(16)] for y in range(16)]


class Canvas:
    """A clear picture that pointed blades are drawn on, the later ones in front."""

    def __init__(self) -> None:
        self.g: list[list[Pixel]] = [[None] * 16 for _ in range(16)]

    def blade(self, ramp: str, tip: tuple[float, float], foot: tuple[float, float], wide: float, shade: int = 0, rim: bool = False, warm: float = 0) -> "Canvas":
        """From the foot up to the tip, widest a little above the middle; `warm` is how far up the glow of the heart reaches, in pixels."""
        long = foot[1] - tip[1]
        for y in range(max(0, round(tip[1])), min(16, round(foot[1]))):
            t = (y + 0.5 - tip[1]) / long
            middle = tip[0] + (foot[0] - tip[0]) * t ** 1.4
            half = max(0.55, wide / 2 * min(1, (t + 0.05) / 0.42) * (1 - 0.45 * max(0, (t - 0.6) / 0.4)))
            row = [x for x in range(16) if abs(x + 0.5 - middle) <= half]
            for x in row:
                edge = x in (row[0], row[-1])
                step = 3 - (t > 0.45) - (t > 0.8) + (t < 0.2) + shade - (x == row[-1] and len(row) > 2) + (x == row[0] and len(row) > 2)
                color = _ink(ramp, max(0, step))
                if rim and (y == max(0, round(tip[1])) or t < 0.3 and x == (row[0] if tip[0] <= 8 else row[-1])):
                    color = _ink("gold", 3 if x == row[0] else 2)
                up = foot[1] - y - 0.5
                if up < warm:
                    color = _mix(color, _ink("heart", 2), 0.8 * (1 - up / warm))
                self.g[y][x] = color
        return self

    def dots(self, ramp: str, step: int, *at: tuple[int, int]) -> "Canvas":
        for x, y in at:
            self.g[y][x] = _ink(ramp, step)
        return self


def fan(ramp: str, rim: bool = False, warm: float = 0) -> list[list[Pixel]]:
    """Five slender petals, 14 wide and 13 high. The middle one is low, so that a small heart shows between the two tall ones."""
    c = Canvas()
    for tip, foot, wide, shade in (((1.6, 3.4), (6, 13), 3.2, -1), ((14.4, 3.4), (10, 13), 3.2, -1), ((4.9, 0), (6.8, 13), 3.8, 0), ((11.1, 0), (9.2, 13), 3.8, 0), ((8, 5.6), (8, 13), 3.4, 1)):
        c.blade(ramp, tip, foot, wide, shade, rim, warm)
    return c.g


def small(ramp: str, rim: bool = False) -> list[list[Pixel]]:
    """Four small pictures of 8 by 8: a cup of three petals from outside and inside, an open star, and a blossom five wide."""
    out = Canvas()
    for left, warm in ((0, 0.0), (8, 5.0)):
        for tip, foot, wide, shade in (((1.6, 0), (3, 7), 2.8, 0), ((6.4, 0), (5, 7), 2.8, 0), ((4, 2.6), (4, 7), 2.4, 1)):
            out.blade(ramp, (left + tip[0], tip[1]), (left + foot[0], foot[1]), wide, shade, rim, warm)
        out.dots("leaf", 2, *((left + x, 7) for x in (2, 3, 4, 5)))
    for k, (x, y) in enumerate(((3, 8), (4, 8), (3, 9), (4, 9), (3, 10), (4, 10), (3, 13), (4, 13), (3, 14), (4, 14), (3, 15), (4, 15))):
        out.dots(ramp, 4 if y in (8, 15) else 3, (x, y)).dots(ramp, 4 if y in (8, 15) else 3, (y - 8, x + 8))
    out.dots(ramp, 2, (2, 10), (5, 10), (2, 13), (5, 13)).dots("heart", 2, (3, 11), (4, 11), (3, 12), (4, 12))
    return out.dots(ramp, 4, (11, 9), (9, 11), (13, 11), (11, 13)).dots(ramp, 3, (10, 10), (12, 10), (10, 12), (12, 12), (11, 10), (10, 11), (12, 11), (11, 12)).dots("heart", 2, (11, 11)).g


def leaf_fan(rim: bool = False) -> list[list[Pixel]]:
    """Three broad pointed leaves, 14 wide."""
    c = Canvas()
    for tip, foot, wide in (((2, 3.4), (6, 14), 4), ((14, 3.4), (10, 14), 4), ((8, 0), (8, 14), 4.6)):
        c.blade("leaf", tip, foot, wide, -1 + (tip[0] == 8), rim)
    return c.dots("leaf", 3, *((8, y) for y in range(3, 13))).g


def leaf_blades() -> list[list[Pixel]]:
    """Four long leaves along a stem in the middle, two on each side."""
    c = Canvas()
    for tip, foot, wide in (((14.5, 3), (8, 13), 4), ((1.5, 5), (8, 15), 4), ((12.5, 9), (8, 16), 3), ((3.5, 0), (8, 8), 3)):
        c.blade("leaf", tip, foot, wide, -1)
    return c.g


def leaf_cross() -> list[list[Pixel]]:
    """Four pointed leaves lying to the corners, seen from above."""
    g: list[list[Pixel]] = [[None] * 16 for _ in range(16)]
    for y in range(16):
        for x in range(16):
            a, b = abs(x - 7.5), abs(y - 7.5)
            along, off = (a + b) / 2, abs(a - b)
            if off <= max(0.6, 2.8 * min(1, (8 - along) / 4)) and along < 7.6 or along < 2:
                g[y][x] = _ink("leaf", 3 if off < 0.5 else 2 if a > b else 1)
    return g


def pad(size: float) -> list[list[Pixel]]:
    """A round leaf on the water with a notch to its middle, veins and a light rim."""
    g: list[list[Pixel]] = [[None] * 16 for _ in range(16)]
    for y in range(16):
        for x in range(16):
            a, b = x - 7.5, y - 7.5
            far = math.hypot(a, b)
            if far > size or b > 0.6 and abs(a - 1) <= b * 0.42:
                continue
            vein = abs(math.sin(4 * math.atan2(b, a))) < 0.16 and far > 1.5
            g[y][x] = _ink("leaf", 3 if far > size - 1.1 or vein else 1 if far < 2.5 else 2)
    return g


def climb() -> list[list[Pixel]]:
    """Leaves on both sides of the climber's stem; it repeats upwards."""
    c = Canvas()
    for tip, foot in (((14.6, 0.5), (8.5, 6)), ((1.4, 8.5), (7.5, 14))):
        c.blade("leaf", tip, foot, 4, -1)
        way = 1 if tip[0] > 8 else -1
        c.dots("leaf", 3, *((round(foot[0] - 0.5 + way * i), round(foot[1]) - 1 - i) for i in range(1, 5)))
    return c.g


def twigs() -> list[list[Pixel]]:
    """Small leaves along a hanging strand."""
    c = Canvas()
    for y, way in ((1, 1), (5, -1), (9, 1), (12, -1)):
        c.blade("leaf", (8 + 4.5 * way, y), (8 + 0.5 * way, y + 4), 2.6, 0)
    return c.g


def _stem(d: int, c: int, x: int) -> tuple[str, int]:
    return "leaf", (2 if x % 2 else 1) - (d % 8 == 6)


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
    "stem": _stem, "gold": lambda d, c, x: ("gold", 3 if d % 4 == 0 else 2), "gem": _gem("crystal"), "gem_dull": _gem("dull"),
    "lamp": _lamp, "heart": _heart, "bark": _bark, "bark_end": _bark_end, "bush": _bush,
}


def pictures() -> dict[str, list[list[Pixel]]]:
    out = {name: _picture(ink) for name, ink in PICTURES.items()}
    out |= {"leaves": leaf_fan(), "calyx": leaf_fan(True), "blades": leaf_blades(), "cross": leaf_cross(), "pad": pad(7.9), "pad_small": pad(5.6), "climb": climb(), "twigs": twigs()}
    for name, (ramp, rim) in COLOURS.items():
        out |= {f"petals_{name}": fan(ramp, rim), f"petals_in_{name}": fan(ramp, rim, 7), f"small_{name}": small(ramp, rim)}
    return {f"fae_flora_{name}": rows for name, rows in out.items()}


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


class Sheet(NamedTuple):
    """A thin leaf that shows a part of a picture on each side. It is told as if it stood on the north side of the plant; `quarter` turns bring it round."""

    at: Point                # foot: middle of the plant or bloom, and height
    out: float               # distance of the foot from that middle
    wide: float
    long: float
    front: tuple[str, float, float]   # picture on the outer or upper side, and where in it the part begins
    back: tuple[str, float, float]
    lean: float = 0          # degrees its tip leans outwards, or rises if it lies: 0, 22.5 or 45; less than 0 leans inwards
    lies: bool = False       # starts out flat on the ground instead of upright
    diagonal: bool = False   # stands on the corner instead of the side; such a sheet cannot lean
    quarter: int = 0


def sheets(at: Point, out: float, wide: float, long: float, front: tuple[str, float, float], back: tuple[str, float, float] | None = None, **more: Any) -> list[Sheet]:
    """The same sheet on all four sides."""
    return [Sheet(at, out, wide, long, front, back or front, quarter=k, **more) for k in range(4)]


THIN = 0.1


def _sheet(b: Sheet, colour: str) -> tuple[Json, set[str]]:
    x, y, z = b.at
    if b.lies:
        lo, hi, pivot = [x - b.wide / 2, y - THIN, z - b.out - b.long], [x + b.wide / 2, y + THIN, z - b.out], [x, y, z - b.out]
        faces, turn = {"up": b.front, "down": b.back}, {"axis": "x", "angle": b.lean}
    else:
        lo, hi, pivot = [x - b.wide / 2, y, z - b.out - THIN], [x + b.wide / 2, y + b.long, z - b.out + THIN], [x, y, z - b.out]
        faces, turn = {"north": b.front, "south": b.back}, {"axis": "x", "angle": -b.lean}
    if b.diagonal:
        turn, pivot = {"axis": "y", "angle": 45.0}, [x, y, z]
    out: Json = {}
    for side, (skin, u, v) in faces.items():
        uv, spin = [u, v, u + b.wide, v + b.long], 0
        if side in ("south", "down"):   # mirrored, so that both sides have one outline
            uv[0], uv[2] = uv[2], uv[0]
        if side == "up":
            spin = 90 * b.quarter
        elif side == "down":
            spin = (180 - 90 * b.quarter) % 360
        way = side
        for _ in range(b.quarter):
            way = TURN[way]
        out[way] = {"uv": uv, "texture": f"#{skin}"} | ({"rotation": spin} if spin else {})
    for _ in range(b.quarter):   # about the middle of the bloom
        (x0, y0, z0), (x1, y1, z1), (px, py, pz) = lo, hi, pivot
        lo, hi, pivot = [x + z - z1, y0, z - x + x0], [x + z - z0, y1, z - x + x1], [x + z - pz, py, z - x + px]
        turn = {"axis": "z", "angle": turn["angle"]} if turn["axis"] == "x" else {"axis": "x", "angle": -turn["angle"]} if turn["axis"] == "z" else turn
    element: Json = {"from": lo, "to": hi, "faces": out}
    if turn["angle"]:
        element["rotation"] = turn | {"origin": pivot}
    return element, {skin for skin, _, _ in (b.front, b.back)}


Part = Box | Sheet


def turned(b: Part, times: int = 1) -> Part:
    """A quarter turn to the right about the middle of the block, seen from above."""
    if isinstance(b, Sheet):
        x, y, z = b.at
        for _ in range(times % 4):
            x, z = 16 - z, x
        return b._replace(at=(x, y, z), quarter=(b.quarter + times) % 4)
    for _ in range(times % 4):
        (x0, y0, z0), (x1, y1, z1) = b.lo, b.hi
        tip = 16 - b.tip if b.way in ("south", "north") else b.tip
        b = Box((16 - z1, y0, x0), (16 - z0, y1, x1), b.skin, tip, TURN.get(b.way, b.way))
    return b


def ring(*boxes: Box, turns: tuple[int, ...] = (0, 1, 2, 3)) -> list[Box]:
    return [turned(b, k) for k in turns for b in boxes]


def _uv(b: Box, side: str) -> tuple[list[float], int]:
    """The part of the picture on one side, and its turn."""
    size = [h - l for l, h in zip(b.lo, b.hi)]
    start = lambda width: 8 - math.ceil(width / 2)
    if b.way == "all":
        (x0, y0, z0), (x1, y1, z1) = b.lo, b.hi
        inside = lambda a, b: (a, b) if 0 <= a and b <= 16 else (a % 16, a % 16 + b - a) if a % 16 + b - a <= 16 else (16 - (b - a), 16)   # parts that reach out of their block
        (x0, x1), (z0, z1) = inside(x0, x1), inside(z0, z1)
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


def model(parts: list[Part], low: float = 0, colour: str = "pearl") -> Json:
    """The game's model of the parts with petals of a colour, or of the block of them that starts at height `low`."""
    elements, skins, boxes = [], {}, [b for b in parts if isinstance(b, Box)]
    picture = lambda skin: f"{NS}:block/fae_flora_{skin}" + (f"_{colour}" if skin in ("petals", "petals_in", "small") else "")
    for b in parts:
        if isinstance(b, Sheet):
            if low <= b.at[1] < low + 16:
                element, used = _sheet(b._replace(at=(b.at[0], b.at[1] - low, b.at[2])), colour)
                elements.append(element)
                skins |= {skin: picture(skin) for skin in sorted(used)}
            continue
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
        skins[b.skin] = picture(b.skin)
        light = {"shade": False, "neoforge_data": {"block_light": 15, "sky_light": 15, "ambient_occlusion": False}} if b.skin in SHINES else {}
        elements.append({"from": list(part.lo), "to": list(part.hi), "faces": faces} | light)
    particle = next((v for k, v in skins.items() if k not in ("stem", "heart", "blades")), next(iter(skins.values())))
    return {"parent": "minecraft:block/block", "render_type": "minecraft:cutout", "ambientocclusion": False, "textures": skins | {"particle": particle}, "elements": elements}


# --- The plants ----------------------------------------------------------------------------------------

def _petals(at: Point, out: float, long: float, wide: float = 14, **more: Any) -> list[Sheet]:
    """A ring of petal fans; shorter ones lose their foot, narrower ones their outer petals."""
    left = 8 - wide / 2
    return sheets(at, out, wide, long, ("petals", left, 0), ("petals_in", left, 0), **more)


def _cup(x: float, z: float, y: float) -> list[Part]:
    return [*sheets((x, y, z), 1.2, 8, 8, ("small", 0, 0), ("small", 8, 0), lean=22.5), up((x - 1, x + 1), (y + 1, y + 6), (z - 1, z + 1), "heart")]


def low() -> list[Part]:
    """Three cups over a rosette: four leaves rise to the sides, four lie to the corners."""
    lying = Sheet((8, 0.6, 8), -8, 16, 16, ("cross", 0, 0), ("cross", 0, 0), lies=True)
    return [lying, *sheets((8, 0.4, 8), 0, 14, 11, ("leaves", 1, 0), lies=True, lean=22.5), *_cup(4.5, 10.5, 1), *_cup(11.8, 10.8, 2), *_cup(8, 4.4, 4)]


def _stalk(top: float) -> list[Part]:
    """A straight stem in two crossed sheets of long leaves."""
    blades = ("blades", 0, 0)
    return [up((7, 9), (0, top), (7, 9), "stem"), *(Sheet((8, 0, 8), 0, 16, 16, blades, blades, quarter=k) for k in (0, 1))]


def tall() -> list[Part]:
    return [*_stalk(18), *sheets((8, 17, 8), 1.5, 6, 6, ("leaves", 5, 0), lean=45), up((5, 11), (18, 19), (5, 11), "gold"),
            *_petals((8, 18, 8), 2.6, 13, lean=22.5), *_petals((8, 18, 8), 3.4, 9, 6, diagonal=True), up((7, 9), (19, 27), (7, 9), "heart")]


def queen() -> list[Part]:
    """Broader and more open than the others: two leaning rings one in the other, and a collar of gold."""
    return [*_stalk(17), up((6, 10), (15, 16), (6, 10), "gold"), *sheets((8, 16.5, 8), 1.5, 6, 6, ("leaves", 5, 0), lean=45), up((5, 11), (18, 19), (5, 11), "gold"),
            *_petals((8, 18, 8), 3.2, 13, lean=22.5), *_petals((8, 18, 8), 4, 9, 6, diagonal=True), up((7, 9), (19, 27), (7, 9), "heart")]


def lily(form: str) -> list[Part]:
    leaf = lambda skin: Sheet((8, 0.4, 8), -8, 16, 16, (skin, 0, 0), (skin, 0, 0), lies=True)
    if form == "pad":
        return [leaf("pad")]
    if form == "bud":
        return [leaf("pad_small"), up((7, 9), (0, 7), (7, 9), "stem"), *sheets((8, 6, 8), 3.1, 6, 6, ("leaves", 5, 0)), up((5.5, 10.5), (5, 6), (5.5, 10.5), "stem"),
                *sheets((8, 6, 8), 3, 4, 9, ("petals", 3, 0), lean=-22.5), *sheets((8, 6, 8), 2.4, 4, 7, ("petals", 3, 0), diagonal=True)]
    return [leaf("pad"), *_petals((8, 0.8, 8), 1, 9, lies=True, lean=22.5), *_petals((8, 0.8, 8), 2.4, 9, 12, lean=45), *_petals((8, 0.8, 8), 2.8, 6, 6, diagonal=True), up((7, 9), (0.5, 7), (7, 9), "heart")]


def _star(x: float, y: float) -> list[Part]:
    """An open flower on the wall behind it, to the south."""
    return [Sheet((x, y - 4, 13.8), 0, 8, 8, ("small", 0, 8), ("small", 0, 8)), up((x - 1, x + 1), (y - 1, y + 1), (13, 14.4), "heart")]


def climber(top: bool) -> list[Part]:
    """Grows on the south side of its space, on the wall behind."""
    leaves = Sheet((8, 0, 15.2), 0, 16, 16, ("climb", 0, 0), ("climb", 0, 0))
    if top:
        return [up((7, 9), (0, 11), (15, 16), "stem"), leaves, *_star(8, 11)]
    return [up((7, 9), (0, 16), (15, 16), "stem"), leaves, *_star(4, 4), *_star(12, 12)]


def lantern(tip: bool) -> list[Part]:
    if not tip:
        return [up((7, 9), (0, 16), (7, 9), "stem"), *(Sheet((8, 0, 8), 0, 16, 16, ("twigs", 0, 0), ("twigs", 0, 0), quarter=k) for k in (0, 1))]
    return [up((7, 9), (12, 16), (7, 9), "stem"), up((6, 10), (11, 12), (6, 10), "gold"), up((5, 11), (10, 11), (5, 11), "gold"),
            up((4, 12), (4, 10), (4, 12), "lamp"), up((5, 11), (2, 4), (5, 11), "lamp", 10), up((7, 9), (0, 2), (7, 9), "lamp", 10)]


def _wood(x: tuple[float, float], y: tuple[float, float], z: tuple[float, float], skin: str = "bark") -> Box:
    return Box((x[0], y[0], z[0]), (x[1], y[1], z[1]), skin, 0, "all")


def bough(part: str) -> list[Part]:
    """Pieces of a trunk that grows thinner upwards. The middle one stands one pixel aside, so the trunk bends a little.

    `arm` reaches north and rises; the crown beside it carries it on. `roots` spread on the ground.
    """
    return {"thick": [_wood((4, 12), (0, 7), (4, 12)), _wood((5, 12), (7, 16), (5, 12))], "middle": [_wood((6, 12), (0, 9), (5, 11)), _wood((6, 11), (9, 16), (6, 11))], "thin": [_wood((6, 10), (0, 16), (6, 10))],
            "arm": [_wood((6, 10), (0, 4), (3, 6)), _wood((6.5, 9.5), (2, 6), (0, 3))],
            "roots": ring(_wood((5, 11), (0, 3), (2, 4)), _wood((6, 10), (0, 1.5), (-1, 2)))}[part]


def _blossom(x: float, y: float, z: float) -> list[Part]:
    """An open blossom lying on the leaves, with its heart."""
    look = ("small", 9, 9)
    return [Sheet((x, y + 0.3, z), -2.5, 5, 5, look, look, lies=True), up((x - 0.5, x + 0.5), (y, y + 1.2), (z - 0.5, z + 0.5), "heart")]


def _rim_blossom(out: float, y: float, along: float, quarter: int) -> list[Part]:
    """A blossom on the edge of a crown, looking outwards; `along` moves it sideways."""
    look = ("small", 9, 9)
    heart = up((7.5 + along, 8.5 + along), (y + 2, y + 3), (8 - out - 1.2, 8 - out), "heart")
    return [Sheet((8 + along, y, 8), out + 0.3, 5, 5, look, look), heart] if quarter == 0 else [turned(b, quarter) for b in _rim_blossom(out, y, along, 0)]


def crown(size: str) -> list[Part]:
    """A flat crown with cut corners, eight high at its foot; blossoms on it and on its rims."""
    y = 8
    rim = [b for k in range(4) for b in _rim_blossom(10 if size == "large" else 7, y - 1, (3, -3, 2, -2)[k], k) if size == "large" or k < 3]
    if size == "large":
        return [_wood((4, 12), (y - 2, y), (4, 12), "bush"), _wood((-2, 8), (y, y + 3), (2, 14), "bush"), _wood((8, 18), (y, y + 3), (2, 14), "bush"), _wood((2, 14), (y, y + 3), (-2, 2), "bush"), _wood((2, 14), (y, y + 3), (14, 18), "bush"),
                _wood((1, 15), (y + 3, y + 5), (2, 14), "bush"), *_blossom(4, y + 5, 11), *_blossom(11.5, y + 5, 5.5), *rim]
    return [_wood((5, 11), (y - 2, y), (5, 11), "bush"), _wood((1, 15), (y, y + 3), (3, 13), "bush"), _wood((3, 13), (y, y + 3), (1, 3), "bush"), _wood((3, 13), (y, y + 3), (13, 15), "bush"),
            _wood((4, 12), (y + 3, y + 4), (4, 12), "bush"), *_blossom(8, y + 4, 8), *rim]


def carried(side: str) -> list[Part]:
    """What holds a crown: a stub from the trunk below it, or the end of an arm that comes from the north."""
    if side == "below":
        return [_wood((6, 10), (0, 7), (6, 10))]
    return [_wood((6.5, 9.5), (3, 6), (-0.0, 4)), _wood((6.5, 9.5), (4, 7), (4, 8))]


def crystal(age: int) -> list[Part]:
    if age == 0:
        return [*sheets((8, 0, 8), 2, 14, 9, ("leaves", 1, 0), lean=45), *sheets((8, 0, 8), 3.5, 10, 6, ("leaves", 3, 0), diagonal=True),
                up((5, 11), (0, 6), (5, 11), "gem_dull", 10), up((6, 10), (6, 8), (6, 10), "gem_dull", 10), up((7, 9), (8, 10), (7, 9), "gem_dull", 10)]
    if age == 1:
        return [*sheets((8, 0, 8), 3.5, 14, 11, ("leaves", 1, 0), lean=22.5), *sheets((8, 0, 8), 4.4, 10, 9, ("leaves", 3, 0), diagonal=True),
                up((5, 11), (0, 12), (5, 11), "gem", 16), up((6, 10), (12, 14), (6, 10), "gem", 16), up((7, 9), (14, 16), (7, 9), "gem", 16)]
    return [up((4, 12), (0, 1), (4, 12), "stem"), up((6, 10), (1, 4), (6, 10), "stem"), up((5, 11), (4, 5), (5, 11), "gold"),
            *sheets((8, 4, 8), 3.5, 14, 13, ("calyx", 1, 0), lean=22.5), *sheets((8, 4.5, 8), 4.4, 12, 11, ("calyx", 2, 0), diagonal=True),
            up((5, 11), (5, 24), (5, 11), "gem", 30), up((6, 10), (24, 27), (6, 10), "gem", 30), up((7, 9), (27, 30), (7, 9), "gem", 30)]


# --- Shapes: every model of a plant, by the end of its name -------------------------------------------

SHAPES: dict[str, Callable[[], dict[str, tuple[list[Part], float]]]] = {
    "low": lambda: {"": (low(), 0)},
    "tall": lambda: {"_lower": (tall(), 0), "_upper": (tall(), 16)},
    "queen": lambda: {"_lower": (queen(), 0), "_upper": (queen(), 16)},
    "lily": lambda: {f"_{form}": (lily(form), 0) for form in ("bloom", "bud", "pad")},
    "climber": lambda: {"": (climber(False), 0), "_top": (climber(True), 0)},
    "lantern": lambda: {"": (lantern(True), 0), "_strand": (lantern(False), 0)},
    "bark": lambda: {"": ([Box((0, 0, 0), (16, 16, 16), "bark", 0, "all")], 0)},
    "bough": lambda: {f"_{part}": (bough(part), 0) for part in ("thick", "middle", "thin", "arm", "roots")},
    "tier": lambda: {f"_{size}": (crown(size), 0) for size in ("large", "small")} | {f"_{side}": (carried(side), 0) for side in ("below", "beside")},
    "crystal": lambda: {"_bud": (crystal(0), 0), "_growing": (crystal(1), 0), "_ripe_lower": (crystal(2), 0), "_ripe_upper": (crystal(2), 16)},
}


def models(plant: Plant) -> dict[str, Json]:
    return {plant.id + end: model(parts, start, plant.colour or "pearl") for end, (parts, start) in SHAPES[plant.shape]().items()}
