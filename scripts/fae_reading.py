"""Fae reading furniture in ivory, gold and dark blue: bookshelf, bench, table, lectern and crystal lamp, drawn with 32 pixels a block.

The shelf makes its own frame: an open side gets a pillar, an open top its part of a round arch. Its books are Minecraft's own six places, each drawn
as one thick and perhaps one slim book that come and go together. Boxes are given in pixels, as seen by who stands before the piece: x to the right,
y up, z away from them. Writing and checking come from `fae_flora`. `assets-src/fae_reading.json` records what this script owns. Standard library only.
"""
from __future__ import annotations

from collections.abc import Callable, Iterable
import math
from pathlib import Path
from typing import NamedTuple

import fae_flora
from fae_flora import NORTH, NS, Json, Pixel

RECORD = Path("assets-src/fae_reading.json")
WIDE = 32                # pixels a block
FRONT, PILLAR = 9, 6     # of a shelf: where its frame begins, and how wide a pillar is
SPRING, RISE = 10, 18    # of the arch in the uppermost shelf: where it leaves the pillar, and how much it rises
TILT = {"origin": [8, 8, 8], "axis": "x", "angle": -22.5}   # of the lectern's top; the game lays its open book on just this slope
BOOKS = 6
NAMES = {"fae_bookshelf": "Fae Bookshelf", "fae_bench": "Fae Bench", "fae_table": "Fae Table", "fae_lectern": "Fae Lectern", "crystal_reading_lamp": "Crystal Reading Lamp", "fae_ring_door": "Fae Ring Door"}
OPEN = tuple((left, right) for left in (False, True) for right in (False, True))


class Box(NamedTuple):
    skin: str
    x: tuple[float, float]
    y: tuple[float, float]
    z: tuple[float, float]
    bare: str = ""          # sides that nobody sees
    book: int = -1          # which spine of the picture of books
    tilt: bool = False
    laid: tuple[float, ...] = ()   # where in its picture its front lies, if not by its place


# --- Pictures ------------------------------------------------------------------------------------------


def _shade(ink: str, by: float) -> Pixel:
    return *(max(0, min(255, round(int(ink[k:k + 2], 16) * by))) for k in (0, 2, 4)), 255


def _grain(x: int, y: int, seed: int) -> float:
    """Even noise between -1 and 1, the same on every machine."""
    n = (x * 374761393 + y * 668265263 + seed * 2147483647) & 0xFFFFFFFF
    n = ((n ^ (n >> 13)) * 1274126177) & 0xFFFFFFFF
    return ((n ^ (n >> 16)) & 0xFFFF) / 32767.5 - 1


def _soft(x: int, y: int, seed: int, size: int) -> float:
    """Slow noise that joins itself at the edges of the picture."""
    at = lambda i, k: _grain(i % (WIDE // size), k % (WIDE // size), seed)
    i, k, u, v = x // size, y // size, x % size / size, y % size / size
    return (at(i, k) * (1 - u) + at(i + 1, k) * u) * (1 - v) + (at(i, k + 1) * (1 - u) + at(i + 1, k + 1) * u) * v


def _plain(ink: str, slow: float, fine: float, seed: int) -> list[list[Pixel]]:
    """One quiet colour in few steps."""
    return [[_shade(ink, 1 + round((slow * _soft(x, y, seed, 8) + fine * _grain(x, y, seed + 1)) * 50) / 50) for x in range(WIDE)] for y in range(WIDE)]


SPINES = ("8F3530", "8A5A32", "355C93", "41764A", "694068", "3B7F89")
CELL = 10, 16   # pixels of one spine in the picture of books, three beside each other and two rows


def _books() -> list[list[Pixel]]:
    rows: list[list[Pixel]] = [[_shade("2A2430", 1)] * WIDE for _ in range(WIDE)]
    for n, ink in enumerate(SPINES):
        for y in range(CELL[1]):
            for x in range(CELL[0]):
                rows[n // 3 * CELL[1] + y][n % 3 * CELL[0] + x] = _shade("D9B25F", 1.0 - 0.1 * (y == 3)) if y in (2, 3) else _shade(ink, 1 + 0.05 * _grain(x, y, n) - 0.1 * (y > 13))
    return rows


def _crystal() -> list[list[Pixel]]:
    return [[_shade("B4F0F6", 1 + 0.05 * _soft(x, y, 5, 4) + 0.06 * ((x + y) % 11 == 0)) for x in range(WIDE)] for y in range(WIDE)]


def _still_light() -> list[list[Pixel]]:
    """The whole disc of the ring door: warm and bright at the rim, cooler and quieter towards its middle, in a few rounds."""
    far = lambda x, y: min(1.0, math.hypot(x - 15.5, y - 15.5) / 16)
    mix = lambda part: tuple(round(a + (b - a) * part) for a, b in zip((226, 234, 236), (255, 247, 224)))
    return [[(*mix(round(far(x, y) ** 1.5 * 8) / 8), 255) for x in range(WIDE)] for y in range(WIDE)]


PICTURES: dict[str, Callable[[], list[list[Pixel]]]] = {
    "ivory": lambda: _plain("F0E8DA", 0.03, 0.012, 1), "gold": lambda: _plain("DDB45C", 0.06, 0.03, 2), "night": lambda: _plain("24305A", 0.08, 0.04, 3), "velvet": lambda: _plain("2A4288", 0.05, 0.05, 4),
    "page": lambda: _plain("F1E6CB", 0.03, 0.02, 6), "books": _books, "crystal": _crystal, "light": _still_light}


def pictures() -> dict[str, list[list[Pixel]]]:
    return {f"fae_reading_{name}": draw() for name, draw in PICTURES.items()}


# --- Shelf ---------------------------------------------------------------------------------------------


def _bow(x: float, wide: float, high: float) -> float:
    """Height of a quarter of a round over a place at `x` from its foot."""
    return high * math.sqrt(max(0.0, 1 - ((wide - min(x, wide)) / wide) ** 2))


def opening(x: float, left: bool, right: bool) -> int:
    """How high the uppermost shelf is open over a place."""
    inner = WIDE - PILLAR
    ends = [28.0] + [SPRING + _bow(from_end - PILLAR, inner, RISE) for on, from_end in ((left, x), (right, WIDE - x)) if on]
    return round(min(ends))


def shell(left: bool, right: bool, top: bool) -> list[Box]:
    """A shelf without its books."""
    a, b, sides = PILLAR if left else 0, WIDE - PILLAR if right else WIDE, "" if left else "left"
    sides += "" if right else "right"
    out = [Box("gold", (a, b), (y, y + 2), (FRONT + 2, 29), "left right back") for y in (0, 16)]
    out.append(Box("night", (0, WIDE), (0, SPRING if top else WIDE), (29, WIDE), sides + " up down"))
    for on, x, inward in ((left, 0, "right"), (right, WIDE - PILLAR, "left")):
        if on:
            out += [Box("ivory", (x, x + PILLAR), (2, SPRING if top else WIDE), (FRONT, WIDE), "up down back"), Box("gold", (x, x + PILLAR), (0, 2), (FRONT - 0.5, WIDE), "back")]
    if not top:
        return out
    for x in range(0, WIDE, 2):
        ends = [WIDE] + [12 + round(_bow(from_end, WIDE, 20)) for on, from_end in ((left, x + 1), (right, WIDE - x - 1)) if on]
        high, low = min(ends), opening(x + 1, left, right)
        pillar = left and x < PILLAR or right and x >= WIDE - PILLAR
        low = SPRING if pillar else low
        out += [Box("ivory", (x, x + 2), (low, high - 1), (FRONT, WIDE), "up back"), Box("gold", (x, x + 2), (high - 1, high), (FRONT - 0.5, WIDE), "back")]
        if not pillar:
            out += [Box("gold", (x, x + 2), (low - 1, low), (FRONT - 0.5, FRONT + 1), ""), Box("night", (x, x + 2), (SPRING, low), (29, WIDE), "left right up down")]
    return out


ROWS = ("lower", "upper", "arch")   # a row of books under a board, over one, and over one under the arch


def spans(left: bool, right: bool) -> list[tuple[float, float]]:
    """The three places of a row."""
    a, b = PILLAR if left else 0, WIDE - PILLAR if right else WIDE
    return [(a + (b - a) * n / 3, a + (b - a) * (n + 1) / 3) for n in range(3)]


def books(left: bool, right: bool, row: str, column: int, look: int) -> list[Box]:
    """What one place holds: a thick book and, where there is room, a slim one; under the foot of the arch one that lies."""
    (a, b), foot = spans(left, right)[column], 2 if row == "lower" else 18
    dice = lambda n: (_grain(column * 7 + n, ROWS.index(row) * 5 + look * 11, 9 + 2 * left + right) + 1) / 2
    thick = min(b - a - 0.4, 4.5 + 2 * dice(0))
    slim = b - a - 0.6 - thick
    out, x = [], a + 0.3
    for n, wide in enumerate((thick, slim) if slim >= 2 else (b - a - 0.6,)):
        high = 9 + round(4 * dice(1 + n))
        if row == "arch":
            high = min(high, opening(x, left, right) - foot - 1, opening(x + wide, left, right) - foot - 1)
        elif row == "lower" and (left and column == 0 or right and column == 2):
            high = min(high, 11)   # the arch springs here
        if high >= 5:
            out.append(Box("books", (x, x + wide - 0.3), (foot, foot + high), (FRONT + 5 + round(2 * dice(3 + n)), 29), "back down", int(dice(5 + n) * 5.99)))
        x += wide
    if not out:
        far = 1.5 if left and column == 0 else 0, 1.5 if right and column == 2 else 0
        middle = min(opening(a + 3 * far[0], left, right), opening(b - 3 * far[1], left, right)) - foot - 0.5
        out.append(Box("books", (a + 0.8 + 2 * far[0], b - 0.8 - 2 * far[1]), (foot, foot + max(1.5, min(3.0, middle))), (FRONT + 4, 28), "back down", int(dice(5) * 5.99)))
    return out


# --- Bench, table, lectern, lamp -----------------------------------------------------------------------


def bench(left: bool, right: bool) -> list[Box]:
    joined = ("" if left else "left ") + ("" if right else "right")
    out = [Box("ivory", (0, WIDE), (7, 12), (6, 30), joined), Box("gold", (0, WIDE), (8.5, 9.5), (5.6, 6), "back left right"), Box("velvet", (4 if left else 0, 28 if right else WIDE), (12, 16), (5, 30), "down left right")]
    for on, x in ((left, 0), (right, 28)):
        if on:
            out += [Box("ivory", (x + 0.2, x + 3.8), (3, 23), z) for z in ((4, 8), (27, 31))] + [Box("gold", (x, x + 4), (0, 3), z) for z in ((3.6, 8.4), (26.6, 31.4))]
            out += [Box("ivory", (x + 0.6, x + 3.4), (12, 22), (8, 27), "front back"), Box("ivory", (x, x + 4), (22, 25), (3, 32))]
    return out


def table(left: bool, right: bool) -> list[Box]:
    joined = ("" if left else "left ") + ("" if right else "right")
    out = [Box("ivory", (0, WIDE), (25, 29), (2, 30), joined), *(Box("gold", (0, WIDE), (26, 27.5), z, f"left right {hid}") for z, hid in (((1.6, 2), "back"), ((30, 30.4), "front")))]
    for on, x in ((left, 3), (right, 24)):
        if on:
            out += [Box("ivory", (x, x + 5), (5, 25), (12, 20), "up down"), Box("ivory", (x - 0.5, x + 5.5), (2, 5), (6, 26), "down"), Box("gold", (x - 1, x + 6), (0, 2), (5, 27))]
    return out


def tome(y: float) -> list[Box]:
    """An open book, for show."""
    leaves = (((8, 11), 2), ((11, 15), 3), ((15, 17), 2), ((17, 21), 3), ((21, 24), 2))
    return [Box("books", (7, 25), (y, y + 1), (9, 22), "down", 1), *(Box("page", x, (y + 1, y + h), (10, 21), "down") for x, h in leaves)]


def lectern() -> list[Box]:
    return [Box("gold", (6, 26), (0, 2), (6, 26)), Box("ivory", (8, 24), (2, 5), (8, 24), "down"), Box("ivory", (12, 20), (5, 26), (12, 20), "up down"), Box("gold", (11, 21), (13, 15), (11, 21)), Box("gold", (10, 22), (23, 25), (10, 22)),
            Box("ivory", (2, 30), (27, 31), (6, 32), "", -1, True), Box("gold", (1, 31), (27, 33), (4, 6), "", -1, True)]


def _gem(x: float, y: float, z: float, by: float) -> list[Box]:
    return [Box("crystal", (x - r * by, x + r * by), (y + a * by, y + b * by), (z - r * by, z + r * by), "down") for r, a, b in ((3, 0, 9), (2, 9, 12), (1, 12, 14))]


def lamp(wall: bool) -> list[Box]:
    if wall:
        return [Box("gold", (12, 20), (14, 16), (22, 32)), Box("gold", (13, 19), (11, 14), (25, 32), "up"), Box("gold", (14, 18), (8, 11), (28, 32), "up"), *_gem(16, 16, 26, 0.9)]
    square = lambda half, low, high: Box("gold", (16 - half, 16 + half), (low, high), (16 - half, 16 + half))
    return [square(8, 0, 2), square(5, 2, 4), square(2, 4, 22), square(9, 22, 24), square(4, 24, 26), square(2, 26, 31), square(4.5, 31, 33), *_gem(16, 33, 16, 1)]


RING, HOLE, MIDDLE, STEP = 60, 48, 36, 4   # of the ring door: outer and inner reach, height of its middle over the floor, and the size of its steps


def ring(right: bool) -> list[Box]:
    """One half of the ring, from its middle outwards. It is open down to the floor, one block below the block itself, so that nobody has to step over it."""
    out = []
    for k in range(math.ceil(RING / STEP)):
        x, across = k * STEP, (k + 0.5) * STEP
        rise = lambda reach: round(math.sqrt(max(0.0, reach * reach - across * across)) / STEP) * STEP
        outer, inner = rise(RING), rise(HOLE)
        span = (x, x + STEP) if right else (WIDE - x - STEP, WIDE - x)
        floor = lambda y: max(0, MIDDLE + y) - WIDE   # counted in the block above the floor
        for low, high in ((inner, outer), (-outer, -inner)) if inner else ((-outer, outer),):
            if floor(high) > floor(low):
                out.append(Box("gold", span, (floor(low), floor(high)), (9, 23)))
        if inner:
            inner_top, inner_low = inner, min(inner, MIDDLE)
            out.append(Box("light", span, (floor(-inner), floor(inner)), (15.5, 16.5), "left right up down", laid=tuple(16 + 16 * p / HOLE for p in ((x, -inner_top, x + STEP, inner_low) if right else (-x - STEP, -inner_top, -x, inner_low)))))
    return out


# --- Files ---------------------------------------------------------------------------------------------


def _face(b: Box, side: str) -> Json:
    """One side of a box with its picture. `side` is as the viewer sees it; the model faces north, so their right is west."""
    (x0, x1), (y0, y1), (z0, z1) = b.x, b.y, b.z
    across = {"left": (z1, z0), "right": (z0, z1), "front": (x0, x1), "back": (x1, x0), "up": (x0, x1), "down": (x0, x1)}[side]
    wide, high = abs(across[1] - across[0]), z1 - z0 if side in ("up", "down") else y1 - y0
    if b.laid:
        uv = list(b.laid) if side == "front" else [b.laid[2], b.laid[1], b.laid[0], b.laid[3]]
    elif b.book >= 0:
        u, v = b.book % 3 * CELL[0], b.book // 3 * CELL[1]
        plain = side in ("up", "down")   # covers show no band of gold
        uv = [u, v + 5, u + min(wide, CELL[0]), v + 5 + min(high, 8)] if plain or wide > CELL[0] else [u, v, u + wide, v + min(high, CELL[1])]
    else:
        u, v = min(across) % WIDE, (z0 if side in ("up", "down") else -y1) % WIDE
        uv = [min(u, WIDE - min(wide, WIDE)), min(v, WIDE - min(high, WIDE))]
        uv += [uv[0] + min(wide, WIDE), uv[1] + min(high, WIDE)]
    name = {"front": "north", "back": "south", "left": "east", "right": "west"}.get(side, side)
    at = {"front": z0 == 0, "back": z1 == WIDE, "left": x0 == 0, "right": x1 == WIDE, "up": y1 == WIDE, "down": y0 == 0}[side]
    if name == "up":   # its picture is laid from the far side
        uv = [uv[2], uv[3], uv[0], uv[1]]
    return name, {"uv": [round(p / 2, 3) for p in uv], "texture": f"#{b.skin}"} | ({"cullface": name} if at and not b.tilt else {})


def model(boxes: Iterable[Box]) -> Json:
    boxes, elements = list(boxes), []
    for b in boxes:
        half = lambda *p: [round(q / 2, 3) for q in p]
        glow = {"shade": False, "neoforge_data": {"block_light": 15, "sky_light": 15, "ambient_occlusion": False}} if b.skin in ("crystal", "light") else {}
        faces = dict(_face(b, side) for side in ("front", "back", "left", "right", "up", "down") if side not in b.bare.split())
        elements.append({"from": half(WIDE - b.x[1], b.y[0], b.z[0]), "to": half(WIDE - b.x[0], b.y[1], b.z[1]), **({"rotation": TILT} if b.tilt else {}), **glow, "faces": faces})
    skins = sorted({b.skin for b in boxes})
    return {"parent": "minecraft:block/block", "textures": {"particle": f"{NS}:block/fae_reading_{'gold' if 'ivory' not in skins else 'ivory'}"} | {s: f"{NS}:block/fae_reading_{s}" for s in skins}, "elements": elements}


def _ends(left: bool, right: bool) -> str:
    return {(False, False): "middle", (True, False): "left", (False, True): "right", (True, True): "alone"}[left, right]


LOOKS = 2   # of the books in one place, taken in turn over the ship


def models() -> dict[str, Json]:
    out = {f"fae_bookshelf_{_ends(*e)}{'_top' * top}": model(shell(*e, top)) for e in OPEN for top in (False, True)}
    out |= {f"fae_books_{_ends(*e)}_{row}_{n}_{look}": model(books(*e, row, n, look)) for e in OPEN for row in ROWS for n in range(3) for look in range(LOOKS)}
    out |= {f"{name}_{_ends(*e)}": model(draw(*e)) for name, draw in (("fae_bench", bench), ("fae_table", table)) for e in OPEN}
    out |= {f"fae_ring_door_{side}": model(ring(side == "right")) for side in ("left", "right")}
    return out | {"fae_bench_book": model(tome(16)), "fae_table_book": model(tome(29)), "fae_lectern": model(lectern()), "crystal_reading_lamp": model(lamp(False)), "crystal_reading_lamp_wall": model(lamp(True))}


def _use(name: str, y: int) -> Json:
    return {"model": f"{NS}:block/fae_reading/{name}"} | ({"y": y} if y else {})


def _yes(on: bool) -> str:
    return str(on).lower()


def _shelf_state() -> Json:
    parts = []
    for way, y in NORTH.items():
        for left, right in OPEN:
            ends = {"facing": way, "left": _yes(left), "right": _yes(right)}
            parts += [{"when": ends | {"top": _yes(top)}, "apply": _use(f"fae_bookshelf_{_ends(left, right)}{'_top' * top}", y)} for top in (False, True)]
            for slot in range(BOOKS):
                for row, top in ((("upper", False), ("arch", True)) if slot < 3 else (("lower", None),)):
                    when = ends | {f"slot_{slot}_occupied": "true"} | ({} if top is None else {"top": _yes(top)})
                    parts.append({"when": when, "apply": [_use(f"fae_books_{_ends(left, right)}_{row}_{slot % 3}_{look}", y) for look in range(LOOKS)]})
    return {"multipart": parts}


def _row_state(name: str) -> Json:
    return {"multipart": [part for way, y in NORTH.items() for part in (
        *({"when": {"facing": way, "left": _yes(left), "right": _yes(right)}, "apply": _use(f"{name}_{_ends(left, right)}", y)} for left, right in OPEN), {"when": {"facing": way, "book": "true"}, "apply": _use(f"{name}_book", y)})]}


def _ring_state() -> Json:
    """A half by itself shows the left one."""
    return {"variants": {f"facing={way},left={_yes(left)},right={_yes(right)}": _use(f"fae_ring_door_{'right' if right and not left else 'left'}", y) for way, y in NORTH.items() for left, right in OPEN}}


def _icon(boxes: list[Box], size: float) -> Json:
    middle = round((16 - (min(b.y[0] for b in boxes) + max(b.y[1] for b in boxes)) / 2) / 2 * size, 2)
    return model(boxes) | {"display": {"gui": {"rotation": [25, 200, 0], "translation": [0, middle, 0], "scale": [size] * 3}, "fixed": {"rotation": [0, 180, 0], "translation": [0, middle, 0], "scale": [size] * 3}, "ground": {"translation": [0, 2, 0], "scale": [0.3] * 3},
                                       "thirdperson_righthand": {"rotation": [75, 45, 0], "translation": [0, 2.5, 0], "scale": [0.375] * 3}, "firstperson_righthand": {"rotation": [0, 135, 0], "scale": [0.4] * 3}, "firstperson_lefthand": {"rotation": [0, 135, 0], "scale": [0.4] * 3}}}


def _shaped(pattern: tuple[str, ...], result: str, count: int, **key: str) -> Json:
    return {"type": "minecraft:crafting_shaped", "category": "building", "pattern": list(pattern), "key": {k: {"item": v} for k, v in key.items()}, "result": {"id": f"{NS}:{result}", "count": count}}


def files() -> dict[str, Json]:
    """Every file written whole, by its path under src/main/resources."""
    assets, data = f"assets/{NS}", f"data/{NS}"
    out: dict[str, Json] = {f"{assets}/models/block/fae_reading/{name}.json": m for name, m in models().items()}
    states = {"fae_bookshelf": _shelf_state(), "fae_bench": _row_state("fae_bench"), "fae_table": _row_state("fae_table"), "fae_lectern": {"variants": {f"facing={way}": _use("fae_lectern", y) for way, y in NORTH.items()}},
              "fae_ring_door": _ring_state(), "crystal_reading_lamp": {"variants": {f"facing={way},wall={_yes(wall)}": _use("crystal_reading_lamp" + "_wall" * wall, y) for way, y in NORTH.items() for wall in (False, True)}}}
    icons = {"fae_bookshelf": ([*shell(True, True, True), *(b for row in ("lower", "arch") for n in range(3) for b in books(True, True, row, n, 0))], 0.62), "fae_bench": (bench(True, True), 0.62), "fae_table": (table(True, True), 0.62), "fae_lectern": (lectern(), 0.62), "crystal_reading_lamp": (lamp(False), 0.6), "fae_ring_door": (ring(False), 0.3)}
    pearl, slab, nugget = f"{NS}:pearl", f"{NS}:pearl_slab", "minecraft:gold_nugget"
    recipes = {"fae_bookshelf": _shaped(("PPP", "NBN", "PPP"), "fae_bookshelf", 2, P=slab, N=nugget, B="minecraft:chiseled_bookshelf"), "fae_bench": _shaped(("NWN", "PPP"), "fae_bench", 2, P=slab, N=nugget, W="minecraft:blue_wool"),
               "fae_table": _shaped(("PPP", "N N"), "fae_table", 2, P=slab, N=nugget), "fae_lectern": _shaped(("NLN", " P "), "fae_lectern", 1, P=pearl, N=nugget, L="minecraft:lectern"),
               "crystal_reading_lamp": _shaped(("C", "N", "S"), "crystal_reading_lamp", 2, C=f"{NS}:crystal_panel", N="minecraft:gold_ingot", S=slab),
               "fae_ring_door": _shaped(("GGG", "GCG", "G G"), "fae_ring_door", 2, G="minecraft:gold_block", C=f"{NS}:crystal_panel")}
    for name in NAMES:
        out |= {f"{assets}/blockstates/{name}.json": states[name], f"{assets}/models/item/{name}.json": _icon(*icons[name]), f"{data}/recipe/{name}.json": recipes[name]}
        out[f"{data}/loot_table/blocks/{name}.json"] = {"type": "minecraft:block", "pools": [{"rolls": 1.0, "bonus_rolls": 0.0, "entries": [{"type": "minecraft:item", "name": f"{NS}:{name}"}], "conditions": [{"condition": "minecraft:survives_explosion"}]}], "random_sequence": f"{NS}:blocks/{name}"}
    return out


def owned() -> fae_flora.Owned:
    return fae_flora.Owned(RECORD, "scripts/fae_reading.py", fae_flora.whole(files(), pictures()), {"data/minecraft/tags/block/mineable/pickaxe.json": [f"{NS}:{name}" for name in NAMES]}, {f"block.{NS}.{k}": v for k, v in NAMES.items()})


def write(root: Path) -> None:
    fae_flora.write(root, owned())


def check(root: Path) -> list[str]:
    return fae_flora.check(root, owned())
