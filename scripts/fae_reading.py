"""Fae reading furniture in ivory, gold and dark blue: bookshelf, bench, table, lectern and crystal lamp, drawn with 32 pixels a block.

Two shelves beside each other share one frame: a pillar at each end and, in the uppermost row, a round arch. Its books are Minecraft's own six places, each drawn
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
SLIM, STILE = 16, 2      # of the wall case: the same two, for a plain white frame half a block deep
SPRING, RISE = 10, 18    # of the arch in the uppermost shelf: where it leaves the pillar, and how much it rises
TILT = {"origin": [8, 8, 8], "axis": "x", "angle": -22.5}   # of the lectern's top; the game lays its open book on just this slope
BOOKS = 6
NAMES = {"fae_bookshelf": "Fae Bookshelf", "fae_wall_case": "Fae Wall Case", "fae_bench": "Fae Bench", "fae_table": "Fae Table", "fae_lectern": "Fae Lectern", "crystal_reading_lamp": "Crystal Reading Lamp", "fae_ring_door": "Fae Ring Door", "fae_door": "Fae Door", "fae_stair": "Fae Stair", "fae_chandelier": "Fae Chandelier", "court_ivory_layer": "Court Ivory Layer", "pale_ivory_layer": "Pale Ivory Layer"}
SHELF_TAGS = {"shelf_books": ["#minecraft:bookshelf_books"], "shelf_crystals": [f"{NS}:resonant_crystal"], "shelf_things": [f"#{NS}:shelf_books", f"#{NS}:shelf_crystals", "minecraft:clock", "minecraft:compass", "minecraft:spyglass"]}   # what one can put on a shelf; other mods add to the last, and to the first two for the look
LAYERS = {"court_ivory": 16, "pale_ivory": 16}   # of which materials, and how many blocks their picture covers; pale ivory is for ceilings and is not shaded
OPEN = tuple((left, right) for left in (False, True) for right in (False, True))


class Box(NamedTuple):
    skin: str
    x: tuple[float, float]
    y: tuple[float, float]
    z: tuple[float, float]
    bare: str = ""          # sides that nobody sees
    book: int = -1          # which spine of the picture of books
    tilt: bool = False
    leans: bool = False     # a slate that leans against its neighbour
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


SPINES = ("9A3B30", "8F5C31", "7D2F38", "4E7A48", "A9743C", "3E7C84")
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
    "ivory": lambda: _plain("F1EDE6", 0.03, 0.012, 1), "pale": lambda: _plain("FFFDF8", 0.015, 0.008, 1), "gold": lambda: _plain("DDB45C", 0.06, 0.03, 2), "night": lambda: _plain("24305A", 0.08, 0.04, 3), "velvet": lambda: _plain("2A4288", 0.05, 0.05, 4),
    "page": lambda: _plain("F1E6CB", 0.03, 0.02, 6), "books": _books, "crystal": _crystal, "light": _still_light, "glass": lambda: [[(214, 236, 246, 30)] * WIDE for _ in range(WIDE)]}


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
    a, b = PILLAR if left else 0, WIDE - PILLAR if right else WIDE   # the pillars reach through to the back, so an end is closed and of one colour
    out = [Box("gold", (a, b), (y, y + 2), (FRONT + 2, 29), "left right back") for y in (0, 16)]
    out.append(Box("night", (a, b), (0, SPRING if top else WIDE), (29, WIDE), "left right up down"))
    for on, x, inward in ((left, 0, "right"), (right, WIDE - PILLAR, "left")):
        if on:
            out += [Box("ivory", (x, x + PILLAR), (2, SPRING if top else WIDE), (FRONT, WIDE), "up down"), Box("gold", (x, x + PILLAR), (0, 2), (FRONT - 0.5, WIDE))]
    if not top:
        return out
    for x in range(0, WIDE, 2):
        ends = [WIDE] + [12 + round(_bow(from_end, WIDE, 20)) for on, from_end in ((left, x + 1), (right, WIDE - x - 1)) if on]
        high, low = min(ends), opening(x + 1, left, right)
        pillar = left and x < PILLAR or right and x >= WIDE - PILLAR
        low = SPRING if pillar else low
        out += [Box("ivory", (x, x + 2), (low, high - 1), (FRONT, WIDE), "up"), Box("gold", (x, x + 2), (high - 1, high), (FRONT - 0.5, WIDE))]
        if not pillar:
            out += [Box("gold", (x, x + 2), (low - 1, low), (FRONT - 0.5, FRONT + 1), ""), Box("night", (x, x + 2), (SPRING, low), (29, WIDE), "left right up down")]
    return out


def closed(left: bool, right: bool) -> list[Box]:
    """What fills the wall from the arch up to a ceiling right above, a little behind the arch. A thin lip in front covers what the ceiling is made of there, as a layer does beside it."""
    out = [Box("ivory", (0, WIDE), (WIDE - 0.8, WIDE), (0, FRONT + 1), "up back" + " left" * (not left) + " right" * (not right))]
    for x in range(0, WIDE, 2):
        high = min([WIDE] + [12 + round(_bow(from_end, WIDE, 20)) for on, from_end in ((left, x + 1), (right, WIDE - x - 1)) if on])
        if high < WIDE:
            out.append(Box("ivory", (x, x + 2), (high, WIDE), (FRONT + 1, WIDE), "down"))
    return out


ROWS = ("lower", "upper", "arch")   # a row of books under a board, over one, and over one under the arch
CASE_ROWS = ("lower", "upper", "rail")   # the same in a wall case, whose uppermost row stands under a straight rail


def spans(left: bool, right: bool, end: int = PILLAR) -> list[tuple[float, float]]:
    """The three places of a row between ends of this width."""
    a, b = end if left else 0, WIDE - end if right else WIDE
    return [(a + (b - a) * n / 3, a + (b - a) * (n + 1) / 3) for n in range(3)]


def books(left: bool, right: bool, row: str, column: int, look: int, end: int = PILLAR) -> list[Box]:
    """What one place holds: a thick book and, where there is room, a slim one; under the foot of the arch one that lies."""
    (a, b), foot = spans(left, right, end)[column], 2 if row == "lower" else 18
    dice = lambda n: (_grain(column * 7 + n, ("lower", "upper", "arch", "rail").index(row) * 5 + look * 11, 9 + 2 * left + right) + 1) / 2
    thick = min(b - a - 0.4, 4.5 + 2 * dice(0))
    slim = b - a - 0.6 - thick
    out, x = [], a + 0.3
    for n, wide in enumerate((thick, slim) if slim >= 2 else (b - a - 0.6,)):
        high = 9 + round(4 * dice(1 + n))
        if row == "arch":
            high = min(high, opening(x, left, right) - foot - 1, opening(x + wide, left, right) - foot - 1)
        elif row == "lower" and (left and column == 0 or right and column == 2):
            high = min(high, 11)   # the arch springs here
        elif row == "rail":
            high = min(high, 10)
        if high >= 5:
            out.append(Box("books", (x, x + wide - 0.3), (foot, foot + high), (FRONT + 5 + round(2 * dice(3 + n)), 29), "back down", int(dice(5 + n) * 5.99)))
        x += wide
    if not out:
        far = 1.5 if left and column == 0 else 0, 1.5 if right and column == 2 else 0
        middle = min(opening(a + 3 * far[0], left, right), opening(b - 3 * far[1], left, right)) - foot - 0.5
        out.append(Box("books", (a + 0.8 + 2 * far[0], b - 0.8 - 2 * far[1]), (foot, foot + max(1.5, min(3.0, middle))), (FRONT + 4, 28), "back down", int(dice(5) * 5.99)))
    return out


# --- Wall case: the same shelf, but slim, white and behind glass ------------------------


def case(left: bool, right: bool, top: bool) -> list[Box]:
    """A flush white frame round a dark recess, with one line of light under its upper rail."""
    a, b = STILE if left else 0, WIDE - STILE if right else WIDE
    out = [Box("ivory", (a, b), (y, y + 2), (SLIM + 2, 30), "left right back") for y in (0, 16)]
    out.append(Box("night", (a, b), (0, 30 if top else WIDE), (30, WIDE), "left right up"))
    out += [Box("ivory", (x, x + STILE), (0, 30 if top else WIDE), (SLIM, WIDE), "up") for on, x in ((left, 0), (right, WIDE - STILE)) if on]
    if top:
        out += [Box("ivory", (0, WIDE), (30, WIDE), (SLIM, WIDE), ("" if left else "left ") + ("" if right else "right")), Box("crystal", (a, b), (29, 30), (SLIM + 1, SLIM + 2), "up left right")]
    return out


def pane(left: bool, right: bool, top: bool) -> list[Box]:
    return [Box("glass", (STILE if left else 0, WIDE - STILE if right else WIDE), (0, 29 if top else WIDE), (SLIM + 1, SLIM + 1.2), "back left right up down")]


def slim(boxes: list[Box]) -> list[Box]:
    """What stands in a shelf, pressed into the depth of a wall case."""
    to = lambda z: SLIM + 2 + (z - FRONT) * (30 - SLIM - 2) / (29 - FRONT)
    return [b._replace(z=(to(b.z[0]), to(b.z[1]))) for b in boxes]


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


def stair(left: bool, right: bool) -> list[Box]:
    """Four steps that rise away from who stands before them, open below, with gold at their fronts. An outer side has gold balusters under an ivory rail."""
    joined, out = ("" if left else "left ") + ("" if right else "right"), []
    for k in range(4):
        y, z = 8 * k, 8 * k
        out += [Box("ivory", (0, WIDE), (max(0, y - 4), y + 8), (z, z + 10 if k < 3 else WIDE), joined), Box("gold", (0, WIDE), (y + 5, y + 6.5), (z - 0.5, z), f"back {joined}")]
        for on, x in ((left, 0), (right, WIDE - 3)):
            if on:
                out += [Box("gold", (x + 0.8, x + 2.2), (y + 8, y + 27), (z + 3.2, z + 4.8), "up down"), Box("gold", (x + 0.3, x + 2.7), (y + 26, y + 27.5), (z, z + 8)), Box("ivory", (x, x + 3), (y + 27.5, y + 32), (z, z + 8))]
    return out


def _round(middle: float, reach: float, y: float, high: float, clip: tuple[float, float]) -> list[Box]:
    """A thin level hoop of gold in steps of two pixels round (`middle`, 16), as far as it lies in `clip`."""
    out, step = [], 2
    for k in range(-math.ceil(reach / step), math.ceil(reach / step)):
        far = abs((k + 0.5) * step)
        if far >= reach:
            continue
        wide = round(math.sqrt(reach ** 2 - far ** 2) / step) * step
        inner = round(math.sqrt(max(0.0, (reach - 2.6) ** 2 - far ** 2)) / step) * step
        for a, b in ((-wide, -min(inner, wide - step)), (min(inner, wide - step), wide)) if inner else ((-wide, wide),):
            a, b = max(clip[0], middle + a), min(clip[1], middle + b)
            if b > a:
                out.append(Box("gold", (a, b), (y, y + high), (16 + k * step, 16 + (k + 1) * step)))
    return out


def _drops(middle: float, reach: float, y: float, count: int, clip: tuple[float, float]) -> list[Box]:
    """Crystals that hang from a hoop, each a slim body with a tip."""
    out = []
    for n in range(count):
        turn = 2 * math.pi * (n + 0.5) / count
        x, z = round(middle + (reach - 1.3) * math.cos(turn)), round(16 + (reach - 1.3) * math.sin(turn))
        if clip[0] <= x < clip[1]:
            out += [Box("gold", (x - 0.4, x + 0.4), (y - 1.5, y), (z - 0.4, z + 0.4), "up"), Box("crystal", (x - 1.3, x + 1.3), (y - 7, y - 1.5), (z - 1.3, z + 1.3)), Box("crystal", (x - 0.6, x + 0.6), (y - 9, y - 7), (z - 0.6, z + 0.6), "up")]
    return out


def chandelier(left: bool, right: bool) -> list[Box]:
    """Alone one small ring; as one of two its half of a large one with a second ring above. A plate on the ceiling fills the block, so that it also hides what it is fixed to."""
    plate = [Box("pale", (0, WIDE), (31, WIDE), (0, WIDE)), Box("gold", (0, WIDE), (30.4, 31), (0, 1.5), "up"), Box("gold", (0, WIDE), (30.4, 31), (30.5, WIDE), "up")]
    plate += [Box("gold", (x, x + 1.5), (30.4, 31), (1.5, 30.5), "up") for on, x in ((left, 0), (right, 30.5)) if on]
    if left == right:
        rods = [Box("gold", (15.4, 16.6), (4, 30.4), (15.4, 16.6)), Box("gold", (4, 28), (6.4, 7.6), (15.5, 16.5)), Box("gold", (15.5, 16.5), (6.5, 7.5), (4, 28))]
        return [*plate, *rods, *_round(16, 13, 6, 2, (-WIDE, 2 * WIDE)), *_drops(16, 13, 6, 8, (-WIDE, 2 * WIDE)), *(b._replace(y=(b.y[0] + 4.5, b.y[1] + 4.5)) for b in _drops(16, 1.3, 0, 1, (-WIDE, 2 * WIDE)))]
    middle, clip = (WIDE, (-WIDE, WIDE)) if left else (0, (0, 2 * WIDE))   # its middle lies on the side of the other half
    near = (30.6, WIDE) if left else (0, 1.4)
    rods = [Box("gold", near, (-12, 30.4), (15.3, 16.7)), *(Box("gold", (middle - r, middle) if left else (0, r), (y + 0.4, y + 1.6), (15.5, 16.5)) for r, y in ((30, -10), (14, 6)))]
    rods += [Box("gold", (near[0] + 0.2, near[1]) if left else (0, near[1] - 0.2), (y + 0.5, y + 1.5), (16 - r, 16 + r)) for r, y in ((30, -10), (14, 6))]
    return [*plate, *rods, *_round(middle, 31, -10, 2.5, clip), *_round(middle, 16, 6, 2, clip), *_drops(middle, 31, -10, 16, clip), *_drops(middle, 16, 6, 8, clip)]


def tome(y: float) -> list[Box]:
    """An open book, for show."""
    leaves = (((8, 11), 2), ((11, 15), 3), ((15, 17), 2), ((17, 21), 3), ((21, 24), 2))
    return [Box("books", (7, 25), (y, y + 1), (9, 22), "down", 1), *(Box("page", x, (y + 1, y + h), (10, 21), "down") for x, h in leaves)]


def lectern() -> list[Box]:
    return [Box("gold", (6, 26), (0, 2), (6, 26)), Box("ivory", (8, 24), (2, 5), (8, 24), "down"), Box("ivory", (12, 20), (5, 26), (12, 20), "up down"), Box("gold", (11, 21), (13, 15), (11, 21)), Box("gold", (10, 22), (23, 25), (10, 22)),
            Box("ivory", (2, 30), (27, 31), (6, 32), "", -1, True), Box("gold", (1, 31), (27, 33), (4, 6), "", -1, True)]


def _gem(x: float, y: float, z: float, by: float) -> list[Box]:
    return [Box("crystal", (x - r * by, x + r * by), (y + a * by, y + b * by), (z - r * by, z + r * by), "down") for r, a, b in ((3, 0, 9), (2, 9, 12), (1, 12, 14))]


def slate(left: bool, right: bool, column: int, end: int = PILLAR) -> list[Box]:
    """An open place of the lower row with a crystal: a slate of light that leans in it."""
    middle = sum(spans(left, right, end)[column]) / 2
    return [Box("crystal", (middle - 2.3, middle + 2.3), (2, 10), (FRONT + 8, FRONT + 9.5), leans=True)]


def casket(left: bool, right: bool, column: int, end: int = PILLAR) -> list[Box]:
    """An open place with anything else: a small ivory box with a gold lid."""
    middle = sum(spans(left, right, end)[column]) / 2
    across = lambda half: (middle - half, middle + half)
    return [Box("ivory", across(2.8), (2, 7), (FRONT + 7, FRONT + 14), "up down"), Box("gold", across(3.2), (7, 8.5), (FRONT + 6.6, FRONT + 14.4)), Box("gold", across(0.8), (5, 7), (FRONT + 6.4, FRONT + 7), "up back")]


ASIDE = {"middle": (0, 0), "left": (-16, FRONT), "right": (16, FRONT)}   # where a wall lamp hangs: in the middle of its block, or on the pillar at an end of the shelf behind it, which stands back


def lamp(wall: bool, aside: str = "middle") -> list[Box]:
    if wall:
        across, back = ASIDE[aside]
        return [b._replace(x=(b.x[0] + across, b.x[1] + across), z=(b.z[0] + back, b.z[1] + back)) for b in (Box("gold", (12, 20), (14, 16), (22, 32)), Box("gold", (13, 19), (11, 14), (25, 32), "up"), Box("gold", (14, 18), (8, 11), (28, 32), "up"), *_gem(16, 16, 26, 0.9))]
    square = lambda half, low, high: Box("gold", (16 - half, 16 + half), (low, high), (16 - half, 16 + half))
    return [square(8, 0, 2), square(5, 2, 4), square(2, 4, 22), square(9, 22, 24), square(4, 24, 26), square(2, 26, 31), square(4.5, 31, 33), *_gem(16, 33, 16, 1)]


RING, HOLE, MIDDLE, STEP = 60, 48, 36, 4   # of the ring door: outer and inner reach, height of its middle over the floor, and the size of its steps


def ring(right: bool) -> list[Box]:
    """One half of the ring, from its middle outwards, against the wall behind it. It is open down to the floor, one block below the block itself, so that nobody has to step over it."""
    out = []
    for k in range(math.ceil(RING / STEP)):
        x, across = k * STEP, (k + 0.5) * STEP
        rise = lambda reach: round(math.sqrt(max(0.0, reach * reach - across * across)) / STEP) * STEP
        outer, inner = rise(RING), rise(HOLE)
        span = (x, x + STEP) if right else (WIDE - x - STEP, WIDE - x)
        floor = lambda y: max(0, MIDDLE + y) - WIDE   # counted in the block above the floor
        for low, high in ((inner, outer), (-outer, -inner)) if inner else ((-outer, outer),):
            if floor(high) > floor(low):
                out.append(Box("gold", span, (floor(low), floor(high)), (18, WIDE)))
        if inner:
            inner_top, inner_low = inner, min(inner, MIDDLE)
            out.append(Box("light", span, (floor(-inner), floor(inner)), (24.5, 25.5), "left right up down", laid=tuple(16 + 16 * p / HOLE for p in ((x, -inner_top, x + STEP, inner_low) if right else (-x - STEP, -inner_top, -x, inner_low)))))
    return out


def door(upper: bool, handle: str) -> list[Box]:
    """Half of a slim leaf that looks the same from both sides: ivory in a gold frame, with a round arch drawn on it and a small handle at the side away from the hinge."""
    out = [Box("ivory", (2, 30), (0 if upper else 2, 30 if upper else WIDE), (1, 5), "left right" + ("" if upper else " down") + (" up" if upper else ""))]
    out += [Box("gold", x, (0, WIDE), (0, 6)) for x in ((0, 2), (30, 32))] + [Box("gold", (2, 30), (30, WIDE) if upper else (0, 2), (0, 6), "left right")]
    low, high = (0, 12) if upper else (7, WIDE)
    out += [Box("gold", x, (low, high), (0.5, 5.5), "up" if not upper else "up down") for x in ((7, 8.5), (23.5, 25))]
    if not upper:
        out.append(Box("gold", (8.5, 23.5), (7, 8.5), (0.5, 5.5), "left right"))
        x = (25.8, 28.2) if handle == "right" else (3.8, 6.2)
        out += [Box("gold", x, (27, 29), (-1.5, 7.5)), Box("gold", (x[0] + 0.4, x[1] - 0.4), (22, 27), (-1.2, -0.4)), Box("gold", (x[0] + 0.4, x[1] - 0.4), (22, 27), (6.4, 7.2))]
        return out
    for k in range(9):   # the arch in steps, from its foot at both sides
        a, b = 7 + k, 8 + k
        y = 12 + _bow(k, 9, 10)
        top = 12 + _bow(k + 1, 9, 10)
        out += [Box("gold", x, (round(y * 2) / 2, round(top * 2) / 2 + 1.5), (0.5, 5.5)) for x in ((a, b), (WIDE - b, WIDE - a))]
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


def _lean(b: Box) -> Json:
    """Tipped a little to one side about its own foot."""
    return {"rotation": {"origin": [round((WIDE - (b.x[0] + b.x[1]) / 2) / 2, 3), round(b.y[0] / 2 + 1, 3), 8], "axis": "z", "angle": 22.5}}


def model(boxes: Iterable[Box]) -> Json:
    boxes, elements = list(boxes), []
    for b in boxes:
        half = lambda *p: [round(q / 2, 3) for q in p]
        glow = {"shade": False, "neoforge_data": {"block_light": 15, "sky_light": 15, "ambient_occlusion": False}} if b.skin in ("crystal", "light") else {"shade": False} if b.skin == "pale" else {}
        faces = dict(_face(b, side) for side in ("front", "back", "left", "right", "up", "down") if side not in b.bare.split())
        elements.append({"from": half(WIDE - b.x[1], b.y[0], b.z[0]), "to": half(WIDE - b.x[0], b.y[1], b.z[1]), **({"rotation": TILT} if b.tilt else _lean(b) if b.leans else {}), **glow, "faces": faces})
    skins = sorted({b.skin for b in boxes})
    clear = {"render_type": "minecraft:translucent"} if skins == ["glass"] else {}
    return {"parent": "minecraft:block/block"} | clear | {"textures": {"particle": f"{NS}:block/fae_reading_{'gold' if 'ivory' not in skins else 'ivory'}"} | {s: f"{NS}:block/fae_reading_{s}" for s in skins}, "elements": elements}


def _ends(left: bool, right: bool) -> str:
    return {(False, False): "middle", (True, False): "left", (False, True): "right", (True, True): "alone"}[left, right]


LOOKS = 4    # of the books in one place
PLACES = {3: "first", 5: "second"}   # the two open ones, both in the lower row, where the arch leaves them their full height; the state says what they show
TURNS = 16   # ways the six places of a shelf go together; the game rolls once for the whole block, so each place lists its looks in another order


def models() -> dict[str, Json]:
    out = {f"fae_bookshelf_{_ends(*e)}{'_top' * top}": model(shell(*e, top)) for e in OPEN for top in (False, True)}
    out |= {f"fae_bookshelf_{_ends(*e)}_closed": model(closed(*e)) for e in OPEN}
    out |= {f"fae_books_{_ends(*e)}_{row}_{n}_{look}": model(books(*e, row, n, look)) for e in OPEN for row in ROWS for n in range(3) for look in range(LOOKS)}
    out |= {f"fae_{draw.__name__}_{_ends(*e)}_{slot % 3}": model(draw(*e, slot % 3)) for draw in (slate, casket) for e in OPEN for slot in PLACES}
    out |= {f"fae_wall_case_{_ends(*e)}{'_top' * top}{name}": model(draw(*e, top)) for name, draw in (("", case), ("_pane", pane)) for e in OPEN for top in (False, True)}
    out |= {f"fae_case_books_{_ends(*e)}_{row}_{n}_{look}": model(slim(books(*e, row, n, look, STILE))) for e in OPEN for row in CASE_ROWS for n in range(3) for look in range(LOOKS)}
    out |= {f"fae_case_{draw.__name__}_{_ends(*e)}_{slot % 3}": model(slim(draw(*e, slot % 3, STILE))) for draw in (slate, casket) for e in OPEN for slot in PLACES}
    out |= {f"{name}_{_ends(*e)}": model(draw(*e)) for name, draw in (("fae_bench", bench), ("fae_table", table), ("fae_stair", stair), ("fae_chandelier", chandelier)) for e in OPEN}
    out |= {f"fae_ring_door_{side}": model(ring(side == "right")) for side in ("left", "right")}
    out |= {f"fae_door_{half}_{handle}": model(door(half == "upper", handle)) for half in ("lower", "upper") for handle in ("left", "right")}
    return out | {"fae_bench_book": model(tome(16)), "fae_table_book": model(tome(29)), "fae_lectern": model(lectern()), "crystal_reading_lamp": model(lamp(False)), **{f"crystal_reading_lamp_wall_{aside}": model(lamp(True, aside)) for aside in ASIDE}}


def _use(name: str, y: int) -> Json:
    return {"model": f"{NS}:block/fae_reading/{name}"} | ({"y": y} if y else {})


def _yes(on: bool) -> str:
    return str(on).lower()


def _shelf_state(case: bool = False) -> Json:
    """Of the bookshelf, or of the wall case: they differ in their frame, in the row under it, and in the pane before all."""
    parts, frame, small, last = [], "fae_wall_case" if case else "fae_bookshelf", "fae_case" if case else "fae", "rail" if case else "arch"
    for way, y in NORTH.items():
        for left, right in OPEN:
            ends, here = {"facing": way, "left": _yes(left), "right": _yes(right)}, _ends(left, right)
            for top in (False, True):
                parts += [{"when": ends | {"top": _yes(top)}, "apply": _use(f"{frame}_{here}{'_top' * top}{piece}", y)} for piece in ("", "_pane")[:1 + case]]
            parts += [] if case else [{"when": ends | {"top": "true", "closed": "true"}, "apply": _use(f"{frame}_{here}_closed", y)}]
            for slot in range(BOOKS):
                looks = lambda row: [_use(f"{small}_books_{here}_{row}_{slot % 3}_{(turn + slot * (1 + turn // LOOKS)) % LOOKS}", y) for turn in range(TURNS)]
                if slot < 3:
                    parts += [{"when": ends | {"top": _yes(top)}, "apply": looks(row)} for row, top in (("upper", False), (last, True))]
                elif slot not in PLACES:
                    parts.append({"when": ends, "apply": looks("lower")})
                else:
                    parts.append({"when": ends | {PLACES[slot]: "book|kept_book"}, "apply": looks("lower")})
                    parts += [{"when": ends | {PLACES[slot]: shown}, "apply": _use(f"{small}_{name}_{here}_{slot % 3}", y)} for shown, name in (("crystal|kept_crystal", "slate"), ("kept_other", "casket"))]
    return {"multipart": parts}


def _row_state(name: str) -> Json:
    return {"multipart": [part for way, y in NORTH.items() for part in (
        *({"when": {"facing": way, "left": _yes(left), "right": _yes(right)}, "apply": _use(f"{name}_{_ends(left, right)}", y)} for left, right in OPEN), {"when": {"facing": way, "book": "true"}, "apply": _use(f"{name}_book", y)})]}


def _by_ends(name: str) -> Json:
    return {"variants": {f"facing={way},left={_yes(left)},right={_yes(right)}": _use(f"{name}_{_ends(left, right)}", y) for way, y in NORTH.items() for left, right in OPEN}}


def _ring_state() -> Json:
    """A half by itself shows the left one."""
    return {"variants": {f"facing={way},left={_yes(left)},right={_yes(right)}": _use(f"fae_ring_door_{'right' if right and not left else 'left'}", y) for way, y in NORTH.items() for left, right in OPEN}}


def _door_state() -> Json:
    """An open leaf lies along the wall at its hinge, so its handle is then at the other side of the drawing."""
    behind = {"south": 0, "west": 90, "north": 180, "east": 270}   # where a shut one stands, by the way it faces
    return {"variants": {f"facing={way},half={half},hinge={hinge},open={_yes(on)}": _use(f"fae_door_{half}_{'right' if (hinge == 'left') != on else 'left'}", (y + (0 if not on else 90 if hinge == "left" else 270)) % 360)
                         for way, y in behind.items() for half in ("lower", "upper") for hinge in ("left", "right") for on in (False, True)}}


def _layer(of: str, wide: int, top: bool) -> Json:
    """As thin as a carpet, with the part of the wide picture that belongs to its place."""
    low, high = (15, 16) if top else (0, 1)
    whole = {"uv": [0, 0, 16, 16], "texture": "#all"}
    faces = {side: {"uv": [0, 15, 16, 16], "texture": "#all", "cullface": side} for side in ("north", "east", "south", "west")} | {"up": whole | ({"cullface": "up"} if top else {}), "down": whole | ({} if top else {"cullface": "down"})}
    picture = f"{NS}:block/{of}"
    return {"parent": "minecraft:block/block", "loader": f"{NS}:picture", "blocks": wide, "textures": {"all": picture, "particle": picture}, "shape": {"parent": "minecraft:block/block", "textures": {"all": picture, "particle": picture}, "elements": [{"from": [0, low, 0], "to": [16, high, 16], **({"shade": False} if of == "pale_ivory" else {}), "faces": faces}]}}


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
    states = {"fae_bookshelf": _shelf_state(), "fae_wall_case": _shelf_state(True), "fae_bench": _row_state("fae_bench"), "fae_table": _row_state("fae_table"), "fae_lectern": {"variants": {f"facing={way}": _use("fae_lectern", y) for way, y in NORTH.items()}},
              "fae_ring_door": _ring_state(), "fae_door": _door_state(), "fae_stair": _by_ends("fae_stair"), "fae_chandelier": _by_ends("fae_chandelier"), "crystal_reading_lamp": {"variants": {f"facing={way},{key}": _use("crystal_reading_lamp" + end, y) for way, y in NORTH.items() for key, end in (("wall=false", ""), *((f"aside={aside},wall=true", f"_wall_{aside}") for aside in ASIDE))}}}
    icons = {"fae_bookshelf": ([*shell(True, True, True), *(b for row in ("lower", "arch") for n in range(3) for b in books(True, True, row, n, 0))], 0.62), "fae_wall_case": ([*case(True, True, True), *slim([b for row in ("lower", "rail") for n in range(3) for b in books(True, True, row, n, 0, STILE)])], 0.62), "fae_bench": (bench(True, True), 0.62), "fae_table": (table(True, True), 0.62), "fae_lectern": (lectern(), 0.62), "crystal_reading_lamp": (lamp(False), 0.6), "fae_ring_door": (ring(False), 0.3), "fae_door": ([*door(False, "right"), *(b._replace(y=(b.y[0] + WIDE, b.y[1] + WIDE)) for b in door(True, "right"))], 0.45), "fae_stair": (stair(True, True), 0.45), "fae_chandelier": (chandelier(True, True), 0.7)}
    pearl, slab, nugget = f"{NS}:pearl", f"{NS}:pearl_slab", "minecraft:gold_nugget"
    recipes = {"fae_bookshelf": _shaped(("PPP", "NBN", "PPP"), "fae_bookshelf", 2, P=slab, N=nugget, B="minecraft:chiseled_bookshelf"), "fae_wall_case": _shaped(("PCP", "GBG", "PPP"), "fae_wall_case", 2, P=slab, C=f"{NS}:crystal_panel", G="minecraft:glass_pane", B="minecraft:chiseled_bookshelf"), "fae_bench": _shaped(("NWN", "PPP"), "fae_bench", 2, P=slab, N=nugget, W="minecraft:blue_wool"),
               "fae_table": _shaped(("PPP", "N N"), "fae_table", 2, P=slab, N=nugget), "fae_lectern": _shaped(("NLN", " P "), "fae_lectern", 1, P=pearl, N=nugget, L="minecraft:lectern"),
               "crystal_reading_lamp": _shaped(("C", "N", "S"), "crystal_reading_lamp", 2, C=f"{NS}:crystal_panel", N="minecraft:gold_ingot", S=slab),
               "fae_ring_door": _shaped(("GGG", "GCG", "G G"), "fae_ring_door", 2, G="minecraft:gold_block", C=f"{NS}:crystal_panel"),
               "fae_door": _shaped(("IN", "II", "IN"), "fae_door", 3, I=f"{NS}:court_ivory_slab", N="minecraft:gold_ingot"),
               "fae_chandelier": _shaped((" G ", "GCG", "CNC"), "fae_chandelier", 1, G="minecraft:gold_ingot", N=nugget, C=f"{NS}:crystal_panel"),
               "fae_stair": _shaped(("N I", "NII", "III"), "fae_stair", 4, N=nugget, I=f"{NS}:court_ivory")}
    out |= {f"{data}/tags/item/{name}.json": {"values": values} for name, values in SHELF_TAGS.items()}
    for of, wide in LAYERS.items():
        name = f"{of}_layer"
        out |= {f"{assets}/models/block/fae_reading/{name}{'_top' * top}.json": _layer(of, wide, top) for top in (False, True)}
        states[name] = {"variants": {f"half={half}": _use(name + "_top" * (half == "top"), 0) for half in ("bottom", "top")}}
        icons[name], recipes[name] = None, _shaped(("XX",), name, 8, X=f"{NS}:{of}")
    for name in NAMES:
        icon = _icon(*icons[name]) if icons[name] else {"parent": f"{NS}:block/fae_reading/{name}"}
        out |= {f"{assets}/blockstates/{name}.json": states[name], f"{assets}/models/item/{name}.json": icon, f"{data}/recipe/{name}.json": recipes[name]}
        out[f"{data}/loot_table/blocks/{name}.json"] = {"type": "minecraft:block", "pools": [{"rolls": 1.0, "bonus_rolls": 0.0, "entries": [{"type": "minecraft:item", "name": f"{NS}:{name}"}], "conditions": [{"condition": "minecraft:survives_explosion"}, *([{"condition": "minecraft:block_state_property", "block": f"{NS}:{name}", "properties": {"half": "lower"}}] if name == "fae_door" else [])]}], "random_sequence": f"{NS}:blocks/{name}"}
    return out


def owned() -> fae_flora.Owned:
    return fae_flora.Owned(RECORD, "scripts/fae_reading.py", fae_flora.whole(files(), pictures()), {"data/minecraft/tags/block/mineable/pickaxe.json": [f"{NS}:{name}" for name in NAMES]}, {f"block.{NS}.{k}": v for k, v in NAMES.items()})


def write(root: Path) -> None:
    fae_flora.write(root, owned())


def check(root: Path) -> list[str]:
    return fae_flora.check(root, owned())
