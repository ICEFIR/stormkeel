"""Dwarven furniture in dark oak, dark iron and bronze: bunk bed, table, bench, keepsakes, sea chest, stove, coat hooks, wall shelf, bookshelf, lantern, and for the hall chart, shell, stool, wheel lamp, banner and carpet, drawn with 32 pixels a block.

Boxes are given in pixels, as seen by who stands before the piece: x to the right, y up, z away from them. Boxes, noise and the sides of a box
come from `fae_reading`. Dwarves are a block and a half tall: a bench is 14 pixels high, a table 24 so that mugs stand on it, and two beds fit over each other
in four blocks. Standard library only.
"""
from __future__ import annotations

from collections.abc import Callable, Iterable
from itertools import product
from math import sin, sqrt
from pathlib import Path

import chains
import faction_blocks
import fae_flora
from fae_flora import NS, Json, Pixel
from fae_reading import NORTH, Box, _ends, _face, _grain, _shade, _shaped, _soft, _yes

RECORD = Path("assets-src/dwarven_furniture.json")
WIDE = 32
WOOL = {"red": "8E332B", "ochre": "A8752F", "green": "5B6A45", "violet": "5E5570"}
GLOWING = ("ember",)
LAMP_CHAIN = "dark_iron_lamp_chain"
OPEN = tuple((left, right) for left in (False, True) for right in (False, True))
KEEPSAKES = ("toy_ship", "cap", "pipe", "book", "candle", "boots", "mug", "gear", "bear", "horn", "stone", "comb")


# --- Pictures ------------------------------------------------------------------------------------------


def _step(value: float, by: float = 0.045) -> float:
    """Flat tones instead of a gradient."""
    return round(value / by) * by


def _boards(ink: str, seed: int, wide: int = 8) -> list[list[Pixel]]:
    """Boards that lie from left to right: a dark joint, a rubbed upper edge, long quiet strokes of grain and a few knots."""
    rows = []
    for y in range(WIDE):
        board, at = divmod(y, wide)
        tone = 1 + 0.05 * _grain(board, 3, seed)
        row = []
        for x in range(WIDE):
            streak = _grain((x + 5 * board) % WIDE // 11, y, seed + 1)
            by = tone + 0.05 * _soft(x, y, seed + 2, 16) + (0.07 if streak > 0.62 else -0.09 if streak < -0.6 else 0)
            by = 0.60 if at == wide - 1 else by * 1.13 if at == 0 else by
            row.append(_shade(ink, _step(by)))
        rows.append(row)
    for n in range(2):   # knots
        x, y = round(15 + 13 * _grain(n, 1, seed + 3)), (wide * (1 + 2 * n) + wide // 2 - 1) % WIDE
        rows[y][x % WIDE] = rows[y][(x + 1) % WIDE] = _shade(ink, 0.62)
        rows[y - 1][x % WIDE] = rows[y + 1][(x + 1) % WIDE] = _shade(ink, 0.80)
    return rows


def _turned(rows: list[list[Pixel]]) -> list[list[Pixel]]:
    return [list(column) for column in zip(*rows)]


def _metal(ink: str, seed: int, worn: float) -> list[list[Pixel]]:
    """Hammered: soft broad dents, here and there a bright worn spot."""
    out = []
    for y in range(WIDE):
        out.append([_shade(ink, _step(1 + 0.11 * _soft(x, y, seed, 4) + 0.05 * _soft(x, y, seed + 1, 16) + (worn if _grain(x, y, seed + 2) > 0.94 else 0))) for x in range(WIDE)])
    return out


def _weave(ink: str, seed: int, stripes: bool) -> list[list[Pixel]]:
    """Thick wool in ribs; a blanket has two pale stripes near each end of a block."""
    pale = {5, 6, 25, 26} if stripes else set()
    rows = []
    for y in range(WIDE):
        rows.append([])
        for x in range(WIDE):
            by = 1 + (0.07 if (x + y) % 4 < 2 else -0.07) + 0.06 * _soft(x, y, seed, 8)
            rows[-1].append(_shade("C8B48C" if y in pale else ink, _step(by, 0.035)))
    return rows


def _embers() -> list[list[Pixel]]:
    """Coals behind the bars of the stove, brightest low down."""
    inks = ("5A1E10", "A33A14", "E0701E", "FFB04A", "FFE09A")
    return [[_shade(inks[max(0, min(4, round(2.1 + 1.6 * _soft(x, y, 4, 4) + 0.5 * _grain(x, y, 6) + (y - 16) / 14)))], 1) for x in range(WIDE)] for y in range(WIDE)]


def _plain(ink: str, seed: int, much: float = 0.05) -> list[list[Pixel]]:
    return [[_shade(ink, _step(1 + much * _soft(x, y, seed, 8) + much * 0.6 * _grain(x, y, seed + 1), 0.03)) for x in range(WIDE)] for y in range(WIDE)]


def _lantern() -> list[list[Pixel]]:
    """The brass lantern in dark iron, one shape for both peoples."""
    brass = faction_blocks.brass_lantern()
    return faction_blocks.Tile(brass.rows, brass.inks | {"h": (104, 90, 78, 255), "b": (58, 50, 44, 255), "s": (34, 29, 25, 255)}).pixels()


def _chart() -> list[list[Pixel]]:
    """A chart over two blocks: a coast, two islands, a red course from one end to the cross at the other, and a compass."""
    wide, sea, land_ink, shore, course = 2 * WIDE, "B9A472", "94793F", "4E3A20", "A8281E"
    land = lambda x, y: y < 9 + 3 * sin(x / 6) + 2 * sin(x / 2.7 + 1) - (x - 20) * 0.05 or (x - 49) ** 2 / 30 + (y - 23) ** 2 / 12 < 1 + 0.25 * sin(x + y) or (x - 10) ** 2 / 9 + (y - 26) ** 2 / 5 < 1
    rows = []
    for y in range(WIDE):
        rows.append([])
        for x in range(wide):
            edge = min(x, y, wide - 1 - x, WIDE - 1 - y)
            if edge >= 3 and land(x, y):
                rows[y].append(_shade(land_ink if all(land(x + a, y + b) for a, b in ((1, 0), (-1, 0), (0, 1), (0, -1))) else shore, 1))
            elif edge >= 3 and y % 6 == 2 and (x + 3 * y) % 11 < 3:
                rows[y].append(_shade("A39163", 1))   # waves
            else:
                rows[y].append(_shade(sea, _step(1 + 0.06 * _soft(x, y, 81, 8) + 0.03 * _grain(x, y, 82) - (0.16 if edge < 1 else 0.07 if edge < 2 else 0), 0.03)))
    stops = ((6, 20), (16, 17), (27, 21), (38, 16), (44, 13), (55, 12))
    for (a, b), (c, d) in zip(stops, stops[1:]):
        for k in range(c - a):
            if k % 4 != 3:
                x, y = a + k, round(b + (d - b) * k / (c - a))
                rows[y][x], rows[y + 1][x] = _shade(course, 1), _shade(course, 0.85)
    for d in range(-2, 3):
        rows[12 + d][56 + d] = rows[12 + d][56 - d] = _shade(course, 1)
    for d in range(-3, 4):
        rows[24][30 + d] = rows[24 + d][30] = _shade("5A4630", 1)
    return rows


SIGN = 3 * WIDE   # pixels of a banner, drawn as one and cut into a picture for each block


def _sign_mountain(x: int, y: int) -> str:
    """A shell before a mountain with one summit: the ink of each pixel, or nothing where the cloth shows."""
    middle, top, foot, wide, band = 56, 10, 71, 11, 59
    tip = (2, 3, 3, 4)
    half = lambda h: tip[h] if h < 4 else wide if h >= 30 else round(wide * (1 - (1 - h / 30) ** 2) ** 0.62)
    shell = lambda px, py: top <= py < foot and -half(py - top) <= px - middle < half(py - top)
    if band <= y < band + 4 and -wide - 1 <= x - middle <= wide:
        return "E0B04E"
    if shell(x, y):
        return "" if y in (band - 1, band + 4) else "E0B04E"
    if any(shell(x + a, y + b) for a in range(-2, 3) for b in range(-2, 3)):
        return ""   # the cloth parts the two
    left, right = (31, 29, 28, 25, 24, 22, 19, 18, 16, 14, 13, 11, 10, 9, 9, 9), (37, 40, 44, 47, 50, 53, 57, 61, 64, 68, 72, 75, 78, 81, 84, 86)
    step = (y - 30) // 3
    return "A06B2A" if 0 <= step < len(left) and left[step] <= x <= right[step] else ""


SIGNS: dict[str, Callable[[int, int], str]] = {"mountain": _sign_mountain}   # each is one drawing and one block: `<name>_banner`


def _banner(sign: Callable[[int, int], str]) -> list[list[Pixel]]:
    rows = []
    for y in range(SIGN):
        rows.append([])
        for x in range(SIGN):
            line = y <= 90 and x in (5, 6, 90, 89) or 5 <= x <= 90 and y in (89, 90)
            ink = "C8963C" if line else sign(x, y)
            rows[y].append(_shade(ink, 1) if ink else _shade("7E1A18", _step(1 + (0.06 if (x + y) % 4 < 2 else -0.05) + 0.05 * _soft(x, y, 91, 16) + 0.05 * sin(x / 7.5), 0.035)))
    return rows


PICTURES: dict[str, Callable[[], list[list[Pixel]]]] = {
    "oak": lambda: _boards("523622", 21), "post": lambda: _turned(_boards("4A301E", 22, 16)), "worn": lambda: _boards("6B4A2E", 23),
    "iron": lambda: _metal("403A36", 31, 0.35), "bronze": lambda: _metal("96652F", 32, 0.40), "linen": lambda: _weave("C9BEA2", 41, False),
    **{f"wool_{name}": (lambda ink=ink, n=n: _weave(ink, 42 + n, True)) for n, (name, ink) in enumerate(WOOL.items())},
    **{f"coat_{name}": (lambda ink=ink, n=n: _weave(ink, 52 + n, False)) for n, (name, ink) in enumerate(WOOL.items())},
    "pale": lambda: _boards("94704A", 24), "pale_post": lambda: _turned(_boards("7C5836", 25, 16)),   # small carved things in lighter wood, to show on dark oak and in shadow
    "lantern": _lantern, "steel": lambda: _metal("6B655E", 71, 0.22), "copper": lambda: _metal("B5673B", 72, 0.55), "border": lambda: _weave("94692F", 73, False), "rug": lambda: _weave("7A1E1C", 74, False),
    "chart_left": lambda: [row[:WIDE] for row in _chart()], "chart_right": lambda: [row[WIDE:] for row in _chart()], **{f"sign_{name}_{a}_{b}": (lambda sign=sign, a=a, b=b: [row[WIDE * a:WIDE * (a + 1)] for row in _banner(sign)[WIDE * b:WIDE * (b + 1)]]) for name, sign in SIGNS.items() for a, b in product(range(3), repeat=2)},
    "ember": _embers, "leather": lambda: _plain("6A4128", 61, 0.09), "paper": lambda: _plain("DCCDA6", 62, 0.03), "bone": lambda: _plain("D6C8A8", 63), "wax": lambda: _plain("E6D9B4", 64, 0.03),
    "stone": lambda: _plain("6E6F74", 65, 0.10), "jar": lambda: _plain("8C5A3C", 66, 0.06), "glaze": lambda: _plain("4F6B66", 67, 0.06), "ale": lambda: _plain("D9C79A", 68, 0.05)}


def pictures() -> dict[str, list[list[Pixel]]]:
    return {f"dwarven_furniture_{name}": draw() for name, draw in PICTURES.items()}


# --- Bed, table, bench -----------------------------------------------------------------------------------


def bed(head: bool, wool: str) -> list[Box]:
    """One half, seen from the foot: who stands there looks along it to the pillow. Both long sides have a board, so it stands at either wall."""
    a, b = (0, 29) if head else (3, 32)
    out = [Box("oak", (3, 29), (1, 4), (a, b), "left right" + (" front" if head else " back")), Box("linen", (3, 29), (4, 10), (a, b), "left right down" + (" front" if head else " back"))]
    out += [Box("worn", x, (3, 12), (a, b), "back" if not head else "front") for x in ((0, 3), (29, 32))]
    out += [Box("bronze", x, (12, 13), (a, b), "down front back") for x in ((0.4, 2.6), (29.4, 31.6))]
    end, high = ((29, 32), 19) if head else ((0, 3), 15)
    out += [Box("oak", (4, 28), (2, high - 2), end, "left right"), Box("worn", (4, 28), (high - 2, high), (end[0] - 0.4, end[1]), "left right")]
    for x in ((0, 4), (28, 32)):
        out += [Box("post", x, (0, high), end), Box("iron", (x[0] - 0.01, x[1] + 0.01), (high, high + 1), end, "down"), Box("iron", (x[0] - 0.02, x[1] + 0.02), (5, 7), (end[0] - 0.3 * (not head), end[1]), "back" * head)]
    if head:
        return out + [Box("linen", (5, 27), (10, 14), (18, 28), "down"), Box("linen", (6.5, 25.5), (14, 15), (19, 27), "down"), Box(f"wool_{wool}", (2.6, 29.4), (10, 12.6), (0, 11), "down front"), Box("linen", (2.7, 29.3), (10.2, 13.2), (11, 14.5), "down")]
    return out + [Box(f"wool_{wool}", (2.6, 29.4), (10, 12.6), (3, 32), "down back")]


SIDES = ("front", "right", "back", "left")


def table(open_: frozenset[str]) -> list[Box]:
    """Thick boards on trestles; `open_` are the sides where it ends. A leg stands at each corner that lies free."""
    joined = " ".join(s for s in SIDES if s not in open_)
    out = [Box("oak", (0, 32), (20, 24), (0, 32), joined)]
    x = (3.5 if "left" in open_ else 0, 28.5 if "right" in open_ else 32)   # the rails lie a little behind the legs
    z = (3.5 if "front" in open_ else 0, 28.5 if "back" in open_ else 32)
    for side, box in (("front", Box("worn", x, (16, 20), (z[0], z[0] + 2), "up")), ("back", Box("worn", x, (16, 20), (z[1] - 2, z[1]), "up")), ("left", Box("worn", (x[0], x[0] + 2), (16, 20), z, "up")), ("right", Box("worn", (x[1] - 2, x[1]), (16, 20), z, "up"))):
        if side in open_:
            out.append(box)
    for a, b in (("front", "left"), ("front", "right"), ("back", "left"), ("back", "right")):
        if a in open_ and b in open_:
            px, pz = (3, 9) if b == "left" else (23, 29), (3, 9) if a == "front" else (23, 29)
            out += [Box("post", px, (2, 20), pz, "up"), Box("iron", (px[0] - 0.5, px[1] + 0.5), (0, 3), (pz[0] - 0.5, pz[1] + 0.5))]
            corner = (0, 5) if b == "left" else (27, 32), (0, 5) if a == "front" else (27, 32)
            out.append(Box("bronze", (corner[0][0] - 0.3 * (b == "left"), corner[0][1] + 0.3 * (b == "right")), (20.4, 23.6), (corner[1][0] - 0.3 * (a == "front"), corner[1][1] + 0.3 * (a == "back")), "up down"))
    return out


def bench(left: bool, right: bool) -> list[Box]:
    joined = ("" if left else "left ") + ("" if right else "right")
    out = [Box("worn", (0, 32), (11, 14), (6, 26), joined), Box("post", (2 if left else 0, 30 if right else 32), (6, 9), (14.5, 17.5), "left right")]
    for on, x in ((left, 3), (right, 25)):
        if on:
            out += [Box("post", (x, x + 4), (1, 11), (7, 25), "up"), Box("iron", (x - 0.4, x + 4.4), (0, 2), (6.6, 25.4)), Box("iron", (x + 1, x + 3), (14, 14.4), (9, 11), "down"), Box("iron", (x + 1, x + 3), (14, 14.4), (21, 23), "down")]
    return out


# --- Keepsakes -------------------------------------------------------------------------------------------


def _square(skin: str, half: float, y: tuple[float, float], bare: str = "", at: tuple[float, float] = (16, 16), deep: float | None = None) -> Box:
    deep = half if deep is None else deep
    return Box(skin, (at[0] - half, at[0] + half), y, (at[1] - deep, at[1] + deep), bare)


def toy_ship() -> list[Box]:
    """A toy ship, whittled: hull, stepped bridge, three guns and a red pennant."""
    return [Box("pale", (6, 26), (1, 5), (12, 20)), Box("pale", (3, 6), (2, 5), (13.5, 18.5), "right"), Box("post", (8, 24), (0, 1), (14, 18)), Box("worn", (15, 24), (5, 8), (13, 19), "down"), Box("worn", (17, 23), (8, 11), (14, 18), "down"),
            *(Box("iron", (4, 14), (5.5, 6.7), (z, z + 1.2)) for z in (13, 15.4, 17.8)), Box("pale_post", (20, 21), (11, 17), (15.5, 16.5)), Box("coat_red", (21, 25), (13.5, 16.5), (15.8, 16.2))]


def cap() -> list[Box]:
    """A round iron cap for work below deck, with a leather band and a small lamp in front."""
    return [_square("iron", 8, (0, 5)), _square("iron", 7.4, (5, 8), "down"), _square("iron", 5.4, (8, 10), "down"), _square("iron", 2.5, (10, 11), "down"), _square("leather", 8.3, (1.2, 3), "up down"), Box("iron", (9, 23), (0, 1.2), (5, 8)), Box("bronze", (15.2, 16.8), (3, 8.4), (8.3, 23.7), "down"), Box("bronze", (15.2, 16.8), (8.4, 10.4), (10.3, 21.7), "down"), Box("bronze", (15.2, 16.8), (10.4, 11.4), (13.1, 18.9), "down"),
            Box("bronze", (13, 19), (3.5, 9.5), (5, 8)), Box("ember", (14, 18), (4.5, 8.5), (4.8, 5), "back"), Box("bronze", (14.5, 17.5), (9.5, 10.6), (5.6, 7.6), "down")]


def pipe() -> list[Box]:
    return [Box("oak", (8, 24), (0, 2), (11, 21)), Box("pale_post", (9, 13), (3, 9), (14, 18)), Box("leather", (9.7, 12.3), (8.5, 9.2), (14.7, 17.3)), Box("pale_post", (11, 23), (3, 4.6), (15.2, 16.8)), Box("bone", (23, 27), (3.6, 4.8), (15.3, 16.7)), Box("bronze", (20, 22), (2, 4.9), (15, 17)),
            Box("bronze", (8.7, 13.3), (7.5, 8.3), (13.7, 18.3))]


def book() -> list[Box]:
    return [Box("coat_red", (9, 23), (0, 1.2), (9, 25)), Box("paper", (10, 22.4), (1.2, 5), (9.8, 24.2)), Box("coat_red", (9, 23), (5, 6.2), (9, 25)), Box("coat_red", (9, 10), (1.2, 5), (9, 25)), Box("bronze", (15, 17), (6.2, 6.7), (13, 21), "down"), Box("bronze", (12, 20), (6.2, 6.7), (16, 18), "down"),
            Box("paper", (11, 21), (7, 9), (11, 23)), Box("coat_green", (10.6, 21.4), (6.7, 7.1), (10.6, 23.4)), Box("coat_green", (10.6, 21.4), (9, 9.6), (10.6, 23.4))]


def candle() -> list[Box]:
    return [_square("bronze", 6, (0, 1.5)), _square("bronze", 2.6, (1.5, 3.5), "down"), _square("wax", 1.8, (3.5, 12), "down"), _square("ember", 0.7, (12.6, 15.4)), _square("iron", 0.25, (12, 12.8), "down"), Box("bronze", (22, 25), (1, 2), (15, 17)), Box("bronze", (24, 25), (2, 4), (15, 17)), Box("wax", (17, 18.4), (3.5, 8), (13.6, 14.6))]


def boots() -> list[Box]:
    out = []
    for x, z in ((8, 13), (17, 11)):
        out += [Box("leather", (x, x + 7), (1, 6), (z - 4, z + 8)), Box("leather", (x + 0.5, x + 6.5), (6, 13), (z + 1.5, z + 8), "down"), Box("post", (x - 0.3, x + 7.3), (0, 1), (z - 4.3, z + 8.3)), Box("bronze", (x + 0.2, x + 6.8), (7.5, 9), (z + 1.2, z + 8.3)), Box("linen", (x + 1, x + 6), (13, 13.8), (z + 2, z + 7.5), "down")]
    return out


def mug() -> list[Box]:
    return [_square("post", 5, (0, 10)), _square("bronze", 5.4, (1.5, 3)), _square("bronze", 5.4, (7.5, 9)), _square("ale", 4, (10, 10.6), "down"), Box("iron", (21, 25), (7, 8.5), (15, 17)), Box("iron", (21, 25), (2, 3.5), (15, 17)), Box("iron", (23.5, 25), (3.5, 7), (15, 17))]


def gear() -> list[Box]:
    """Stands on its teeth on a little foot."""
    return [Box("oak", (8, 24), (0, 2), (12, 20)), Box("bronze", (10, 22), (5, 15), (14.5, 17.5)), Box("bronze", (11, 21), (3.5, 16.5), (14.6, 17.4)), *(Box("bronze", x, y, (14.4, 17.6)) for x, y in (((14.5, 17.5), (2, 4)), ((14.5, 17.5), (16, 18)), ((8, 10.5), (8.5, 11.5)), ((21.5, 24), (8.5, 11.5)))),
            Box("iron", (14, 18), (8, 12), (13.9, 18.1))]


def bear() -> list[Box]:
    return [Box("worn", (9, 23), (4, 11), (11, 21)), Box("worn", (4, 10), (7, 14), (12, 20)), Box("oak", (2.5, 4), (7.5, 10), (14, 18)), *(Box("worn", (5.5, 7.5), (14, 15.5), z) for z in ((12, 14), (18, 20))), *(Box("post", x, (0, 4), z) for x in ((9, 12), (20, 23)) for z in ((11, 14), (18, 21))), Box("iron", (3.8, 4.2), (11, 12), (13, 14)), Box("iron", (3.8, 4.2), (11, 12), (18, 19))]


def horn() -> list[Box]:
    return [Box("bone", (20, 26), (2, 9), (12.5, 19.5)), Box("bone", (14, 20), (2, 7), (13.5, 18.5)), Box("bone", (9, 14), (3, 6.6), (14.2, 17.8)), Box("bone", (6, 9), (5, 8), (14.8, 17.2)), Box("bronze", (25, 27), (1.5, 9.5), (12, 20)), Box("bronze", (13.4, 15), (1.6, 7.4), (13.1, 18.9)), Box("bronze", (4.5, 6), (5.6, 8.4), (14.5, 17.5)), Box("oak", (9, 24), (0, 2), (13, 19))]


def stone() -> list[Box]:
    return [Box("coat_green", (6, 26), (0, 1), (8, 24)), Box("stone", (9, 23), (1, 7), (11, 21), "down"), Box("stone", (11, 21), (7, 10), (12, 20), "down"), Box("stone", (7.5, 12), (1, 4), (13, 18), "down"), Box("bronze", (14, 18), (3, 6.5), (10.7, 11))]


def comb() -> list[Box]:
    return [Box("leather", (6, 26), (0, 1), (9, 23)), Box("bone", (8, 24), (1, 2.6), (17, 21)), *(Box("bone", (x, x + 1.2), (1.1, 2.4), (11, 17)) for x in (8, 10.2, 12.4, 14.6, 16.8, 19, 21.2, 22.8)), Box("bronze", (13, 19), (2.6, 3), (18, 20), "down")]


THINGS: dict[str, Callable[[], list[Box]]] = {"toy_ship": toy_ship, "cap": cap, "pipe": pipe, "book": book, "candle": candle, "boots": boots, "mug": mug, "gear": gear, "bear": bear, "horn": horn, "stone": stone, "comb": comb}


# --- Chest, stove, hooks, shelf ----------------------------------------------------------------------------


def chest(open_: bool) -> list[Box]:
    """Low and broad, bound in bronze, with an iron grip at each end. Open, its lid stands behind it."""
    out = [Box("oak", (3, 29), (1, 13), (4, 28)), Box("post", (2.6, 29.4), (0, 2), (3.6, 28.4))]
    out += [Box("bronze", (x, x + 3), (0.5, 13), (3.5, 28.5), "up") for x in (6, 23)]
    out += [Box("iron", x, (7, 9), (12, 20)) for x in ((1.6, 3), (29, 30.4))]
    if open_:
        out += [Box("leather", (4.5, 27.5), (12, 13.2), (5.5, 26.5), "down"), Box("oak", (3, 29), (13, 32), (27, 30)), Box("worn", (4, 28), (14, 31), (25.6, 27), "back"), *(Box("bronze", (x, x + 3), (12.9, 32.4), (25.3, 30.4)) for x in (6, 23))]
        return [*out, Box("coat_ochre", (6, 15), (13.2, 15.5), (8, 22), "down"), Box("linen", (16, 26), (13.2, 14.8), (9, 24), "down"), Box("bronze", (18, 22), (14.8, 16.5), (12, 16), "down")]
    out += [Box("worn", (2.5, 29.5), (13, 17), (3.5, 28.5), "down"), Box("worn", (4, 28), (17, 19), (6, 26), "down")]
    out += [Box("bronze", (x, x + 3), (13, 17.5), (3, 29), "down") for x in (6, 23)] + [Box("bronze", (x, x + 3), (17.5, 19.5), (5.5, 26.5), "down") for x in (6, 23)]
    return [*out, Box("bronze", (13, 19), (9, 15), (2.8, 4)), Box("iron", (15, 17), (10, 13), (2.4, 3))]


def stove(lit: bool) -> list[Box]:
    """A small iron stove on four feet, its door open enough to show the coals; its pipe goes on in the block above."""
    fire = "ember" if lit else "stone"
    out = [Box("iron", (4, 28), (4, 25), (5, 28), "front"), Box("iron", (2, 30), (25, 28), (3, 30)), Box("bronze", (1.7, 30.3), (26, 27), (2.7, 30.3), "up down"), Box("iron", (3, 29), (3, 6), (3.6, 29))]
    out += [Box("iron", x, (0, 3), z, "up") for x in ((4, 8), (24, 28)) for z in ((5, 9), (24, 28))]
    out += [Box(fire, (8, 24), (9, 20), (5, 5.2), "left right up down back"), Box("iron", (4, 8), (6, 25), (4, 6)), Box("iron", (24, 28), (6, 25), (4, 6)), Box("iron", (8, 24), (20, 25), (4, 6)), Box("iron", (8, 24), (6, 9), (4, 6))]
    out += [Box("iron", (x, x + 1.6), (9, 20), (4.2, 5)) for x in (10.6, 15.2, 19.8)] + [Box("bronze", (7.4, 24.6), (8.4, 9.2), (3.6, 4.2)), Box("bronze", (7.4, 24.6), (19.8, 20.6), (3.6, 4.2)), Box("bronze", (25, 27), (13, 16), (3, 4)), Box("bronze", (12, 20), (21.5, 23.5), (3.7, 4))]
    out += [Box(fire, side, (9, 13), (12, 21), "up down front back" + bare) for side, bare in (((3.9, 4), " right"), ((28, 28.1), " left"))]
    return [*out, Box("iron", (11, 21), (28, 32), (11, 21), "down up"), Box("bronze", (10.4, 21.6), (28, 29.5), (10.4, 21.6), "down")]


def stove_pipe(top: bool) -> list[Box]:
    """`top`: it goes through a roof there and has a collar."""
    out = [Box("iron", (11, 21), (0, 32), (11, 21), "up down"), Box("iron", (10.5, 21.5), (14, 17), (10.5, 21.5))]
    return out + ([Box("bronze", (8, 24), (29.5, 32), (8, 24))] if top else [])


HUNG = ("bare", "coats", "coat", "towel")   # what hangs on the two hooks


def hooks(hung: str, left: bool = False, right: bool = False, colors: tuple[str, str] = ("red", "green")) -> list[Box]:
    """A board on the wall with two bent hooks; what the crew takes off hangs there."""
    out = [Box("worn", (1 if left else 0, 31 if right else 32), (23, 28), (30, 32), ("" if left else "left ") + ("" if right else "right"))]
    for n, x in enumerate((8, 24)):
        out += [Box("iron", (x - 1.5, x + 1.5), (22, 29), (29.4, 30), "back"), Box("bronze", (x - 0.6, x + 0.6), (27, 28), (29, 29.4)), Box("iron", (x - 0.8, x + 0.8), (23, 24.6), (25.5, 29.4)), Box("iron", (x - 0.8, x + 0.8), (24.6, 27), (25.5, 27)), Box("bronze", (x - 1.1, x + 1.1), (27, 28.2), (25.1, 27.3))]
        what = {"coats": "coat", "coat": ("coat", "")[n], "towel": ("coat", "towel")[n]}.get(hung, "")
        wool = f"coat_{colors[n]}"
        if what == "coat":
            out += [Box(wool, (x - 5.5, x + 5.5), (3, 21), (26, 30)), Box(wool, (x - 3.5, x + 3.5), (21, 24), (26.4, 30), "down"), Box(wool, (x - 7.3, x - 5.5), (8, 20.5), (26.6, 29.6)), Box(wool, (x + 5.5, x + 7.3), (8, 20.5), (26.6, 29.6)), Box("leather", (x - 5.7, x + 5.7), (10, 12), (25.7, 30), "back"), Box("bronze", (x - 1.2, x + 1.2), (9.7, 12.3), (25.4, 25.8)),
                    Box("linen", (x - 2, x + 2), (22.5, 25), (26, 29), "down")]
        elif what == "towel":
            out += [Box("linen", (x - 4, x + 4), (8, 25), (27.4, 29.2)), Box(wool, (x - 4.1, x + 4.1), (10, 12), (27.2, 29.4), "up down")]
    return out


def shelf(left: bool, right: bool, look: int) -> list[Box]:
    """A board on iron brackets with what a crew keeps at hand. `look`: jars, books, tools, or nothing."""
    joined = ("" if left else "left ") + ("" if right else "right")
    out = [Box("oak", (0, 32), (10, 13), (14, 32), joined), Box("worn", (0, 32), (13, 15), (30, 32), joined), Box("bronze", (0, 32), (10.8, 12), (13.6, 14), f"back {joined}")]
    for on, x in ((left, 3), (right, 26)):
        if on:
            out += [Box("iron", (x, x + 3), (2, 10), (29.5, 32), "up"), Box("iron", (x, x + 3), (8, 10), (17, 29.5), "up back"), Box("iron", (x + 0.3, x + 2.7), (5, 8), (25, 29.5), "up back")]
    jar = lambda skin, x, high, half: [Box(skin, (x - half, x + half), (13, 13 + high), (22 - half, 22 + half), "down"), Box("linen", (x - half - 0.4, x + half + 0.4), (13 + high, 14.6 + high), (21.6 - half, 22.4 + half), "down"), Box("leather", (x - half - 0.2, x + half + 0.2), (12.2 + high, 13 + high), (21.8 - half, 22.2 + half), "up down")]
    if look == 0:
        out += [*jar("jar", 6.5, 9, 4), *jar("glaze", 16, 7, 3.4), *jar("jar", 25.5, 11, 3.6)]
    elif look == 1:
        x = 3.0
        for wide, high, skin in ((4, 13, "coat_red"), (3, 11, "coat_green"), (4.5, 14, "leather"), (3, 12, "coat_violet")):
            out += [Box(skin, (x, x + wide), (13, 13 + high), (18, 28), "down back"), Box("bronze", (x - 0.05, x + wide + 0.05), (15, 16), (17.8, 28), "down up back")]
            x += wide + 0.2
        out += [Box("leather", (20, 29), (13, 15.5), (17, 28), "down"), Box("coat_ochre", (20.6, 28), (15.5, 18), (18, 27.4), "down"), Box("bronze", (23, 26), (18, 21), (21, 24), "down")]
    elif look == 2:
        out += [Box("post", (3, 15), (13, 15), (20, 22)), Box("iron", (2.4, 6), (12.9, 17), (17.5, 24.5)), Box("bronze", (18, 24), (13, 14), (17, 23)), Box("bronze", (19, 23), (14, 15.4), (18, 22), "down"), Box("iron", (20.2, 21.8), (15.4, 18), (19.2, 20.8), "down"), *jar("jar", 28, 6, 2.6)]
    return out


SPINES = ("coat_red", "leather", "coat_green", "coat_ochre", "leather", "coat_violet")


def bookcase(left: bool, right: bool, look: int) -> list[Box]:
    """Half a block deep, with two rows of log books; more of them make a wall of books of any width and height."""
    joined = ("" if left else "left ") + ("" if right else "right")
    low, high = 3 if left else 0, 29 if right else 32
    out = [Box("oak", (low, high), y, (16, 32), joined) for y in ((0, 2), (15, 17), (30, 32))] + [Box("post", (low, high), (0, 32), (30.5, 31.9), "back up down left right")]
    out += [Box("post", x, (0, 32), (15.5, 32)) for on, x in ((left, (0, 3)), (right, (29, 32))) if on]
    for row, floor in enumerate((2, 17)):
        x, n = float(low), 5 * look + 3 * row
        while x < high - 1:
            wide = min((3, 4, 3.5, 2.5, 4.5)[n % 5], high - x)
            tall = (11, 9.5, 12, 10.5, 11.5, 9, 10)[(n * 3 + look) % 7]
            out.append(Box(SPINES[(n * 5 + n // 6) % 6], (x + 0.1, x + wide - 0.1), (floor, floor + tall), (18 + n % 3 * 0.7, 30.5), "down back"))
            if n % 3 != 1:
                out.append(Box("bronze", (x + 0.1, x + wide - 0.1), (floor + 2, floor + 2.8), (17.8 + n % 3 * 0.7, 18.4 + n % 3 * 0.7), "back left right up down"))
            x, n = x + wide, n + 1
    return out


# --- For the captain and the hall ---------------------------------------------------------------------------


def stool() -> list[Box]:
    legs = ((7, 11.5), (20.5, 25))
    return [Box("worn", (6, 26), (11, 14), (6, 26)), *(Box("post", x, (0, 11), z, "up") for x in legs for z in legs), *(Box("iron", (11.5, 20.5), (4, 5.6), z, "left right") for z in ((8.4, 10), (22, 23.6))),
            *(Box("iron", (x, x + 2), (14, 14.4), (z, z + 2), "down") for x in (8, 22) for z in (8, 22))]


def _round_bar(skin: str, reach: float, y: tuple[float, float], bare: str = "", at: tuple[float, float] = (16, 16)) -> list[Box]:
    """An upright round thing in three boxes that do not overlap."""
    x, z = at
    flat, step = round(reach * 0.5, 1), round(reach * 0.8, 1)
    sides = " ".join(filter(None, (bare,)))
    return [Box(skin, (x - reach, x + reach), y, (z - flat, z + flat), sides), *(Box(skin, (x - step, x + step), y, tuple(sorted((z + s * flat, z + s * step))), f"{sides} {'back' if s < 0 else 'front'}".strip()) for s in (-1, 1)),
            *(Box(skin, (x - flat, x + flat), y, tuple(sorted((z + s * step, z + s * reach))), f"{sides} {'back' if s < 0 else 'front'}".strip()) for s in (-1, 1))]


def shell_trophy() -> list[Box]:
    """Steel with a copper driving band and a bronze fuze, held by two irons on a stand with a plate."""
    out = [Box("oak", (3, 29), (0, 3), (3, 29)), Box("worn", (5, 27), (3, 6), (5, 27), "down"), Box("bronze", (11, 21), (1, 5), (2.4, 5), "back")]
    layers = (("copper", 9, 6, 8), ("steel", 10, 8, 14), ("copper", 10.8, 14, 18), ("steel", 10, 18, 35), ("steel", 9.2, 35, 40), ("steel", 8, 40, 45), ("steel", 6.4, 45, 49), ("steel", 4.6, 49, 53), ("steel", 3, 53, 55), ("bronze", 2, 55, 58))
    for n, (skin, reach, low, high) in enumerate(layers):
        out += _round_bar(skin, reach, (low, high), "down" if not n or layers[n - 1][1] >= reach else "")
    return [*out, *(Box("iron", x, (6, 16), (14.2, 17.8), "down") for x in ((4.2, 6.4), (25.6, 27.8)))]


def sea_chart(left: bool, right: bool) -> list[Box]:
    """`left` and `right`: it ends there in a rod. The left half has a weight, the right one a pair of dividers; one alone is a small chart with the weight."""
    x = 2 if left else 0, 30 if right else 32
    out = [Box("chart_right" if right and not left else "chart_left", x, (0, 0.7), (2, 30), ("" if left else "left ") + ("" if right else "right"))]
    out += [Box("worn", rod, (0, 2.4), (1.4, 30.6)) for on, rod in ((left, (1, 3)), (right, (29, 31))) if on]
    if right and not left:
        return [*out, Box("bronze", (12, 13.4), (0.7, 1.7), (10.6, 21), "down"), Box("bronze", (14.4, 19), (0.7, 1.7), (9, 10.4), "down"), Box("bronze", (17.6, 19), (0.7, 1.7), (10.4, 20), "down front"), Box("iron", (11.6, 14.4), (0.7, 2.3), (7.6, 10.6), "down")]
    return [*out, *_round_bar("bronze", 2.6, (0.7, 3.2), "down", (9, 7)), Box("iron", (7.8, 10.2), (3.2, 4.6), (5.8, 8.2), "down")]


def carpet(open_: frozenset[str]) -> list[Box]:
    """`open_` are the sides where it ends; the border runs along those."""
    out = [Box("rug", (0, 32), (0, 1.4), (0, 32), " ".join(side for side in SIDES if side not in open_))]
    low, high = (1.5, 5), (27, 30.5)
    x = low[0] if "left" in open_ else 0, high[1] if "right" in open_ else 32
    z = low[0] if "front" in open_ else 0, high[1] if "back" in open_ else 32
    inner = low[1] if "front" in open_ else 0, high[0] if "back" in open_ else 32   # those at the sides end where the others run
    for side, box in (("front", (x, low)), ("back", (x, high)), ("left", (low, inner)), ("right", (high, inner))):
        if side in open_:
            out.append(Box("border", box[0], (1.4, 1.7), box[1], "down"))
    return out


PARTS = tuple(product(range(3), repeat=2))   # of what is three blocks wide: across, and along


def wheel() -> list[Box]:
    """The whole lamp, its middle block at 0 to 32: an iron ring on two oak spokes, and four lanterns under it, which nothing shades from below."""
    c, y, out = 16, (20, 25), []
    pair = lambda a, b, sign: tuple(sorted((c + sign * a, c + sign * b)))
    for s in (-1, 1):
        out += [Box("iron", (c - 18, c + 18), y, pair(38, 43, s)), Box("iron", pair(38, 43, s), y, (c - 18, c + 18))]
        for t in (-1, 1):
            out += [Box("iron", pair(a, b, s), y, pair(d, e, t)) for a, b, d, e in ((18, 27, 33, 39), (33, 39, 18, 27))] + [Box("bronze", pair(26, 34, s), (19.5, 25.5), pair(26, 34, t))]
        out += [Box("post", pair(7, 38, s), (20.5, 24.5), (14, 18)), Box("post", (14, 18), (20.5, 24.5), pair(7, 38, s))]
        for k in range(3):   # stays from the spokes up to the chain
            a, high = 20 - 6 * k, (24.2 + 2.4 * k, 27 + 2.4 * k)
            out += [Box("iron", pair(a - 6.4, a, s), high, (15.2, 16.8)), Box("iron", (15.2, 16.8), high, pair(a - 6.4, a, s))]
    out += [*_round_bar("iron", 7, (19, 26)), *_round_bar("bronze", 4, (16, 19), "up"), Box("iron", (14.6, 17.4), (26, 32), (14.6, 17.4), "down")]
    for x, z in ((c - 40.5, c), (c + 40.5, c), (c, c - 40.5), (c, c + 40.5)):
        for skin, reach, high in (("iron", 1, (17, 20)), ("iron", 4, (15, 17)), ("iron", 6.6, (13.6, 15)), ("lantern", 6, (1.4, 13.6)), ("iron", 6.6, (0, 1.4))):
            out.append(Box(skin, (x - reach, x + reach), high, (z - reach, z + reach), "up down" if skin == "lantern" else ""))
    return out


def wheel_part(across: int, along: int) -> list[Box]:
    """What of the lamp lies in one of its nine blocks. The drawing looks from the north, where east is on the left."""
    left, near = WIDE * (1 - across), WIDE * (along - 1)
    out = []
    for b in wheel():
        x, z = (max(b.x[0], left), min(b.x[1], left + WIDE)), (max(b.z[0], near), min(b.z[1], near + WIDE))
        if x[0] < x[1] and z[0] < z[1]:
            cut = [side for side, is_cut in (("left", x[0] > b.x[0]), ("right", x[1] < b.x[1]), ("front", z[0] > b.z[0]), ("back", z[1] < b.z[1])) if is_cut]
            out.append(b._replace(x=(x[0] - left, x[1] - left), z=(z[0] - near, z[1] - near), bare=" ".join([*b.bare.split(), *cut])))
    return out


def banner(sign: str, across: int, along: int) -> list[Box]:
    """One of nine blocks of a cloth on a pole."""
    out = [Box(f"sign_{sign}_{across}_{along}", (0, 32), (0, 30 if along == 0 else 32), (28, 30), " ".join(side for side, on in (("left", across > 0), ("right", across < 2), ("up", along > 0), ("down", along < 2)) if on))]
    if along == 0:
        out.append(Box("post", (3 if across == 0 else 0, 29 if across == 2 else 32), (27, 31), (26, 31), "left right"))
        out += [Box("bronze", x, (26, 32), (25, 32)) for n, x in ((0, (-0.4, 3)), (2, (29, 32.4))) if across == n]
    if along == 2:
        out += [Box("border", (x, x + 5), (-3 if x // 8 % 2 else -2, 0), (28.4, 29.6), "up") for x in range(1, 32, 8)]
    return out


# --- Model ---------------------------------------------------------------------------------------------


def model(boxes: Iterable[Box]) -> Json:
    boxes, elements = list(boxes), []
    for b in boxes:
        half = lambda *p: [round(q / 2, 3) for q in p]
        glow = {"shade": False, "neoforge_data": {"block_light": 15, "sky_light": 15, "ambient_occlusion": False}} if b.skin in GLOWING else {}
        faces = dict(_face(b, side) for side in ("front", "back", "left", "right", "up", "down") if side not in b.bare.split())
        if b.skin == "lantern":   # its picture is laid out as the game's
            faces = {name: face | {"uv": [0, 2, 6, 9]} for name, face in faces.items()}
        elif b.skin.startswith("sign_"):   # seen from behind it is the same cloth
            u, v, w, h = faces["south"]["uv"]
            faces["south"] |= {"uv": [w, v, u, h]}
        elements.append({"from": half(WIDE - b.x[1], b.y[0], b.z[0]), "to": half(WIDE - b.x[0], b.y[1], b.z[1]), **glow, "faces": faces})
    skins = sorted({b.skin for b in boxes})
    first = next((s for s in ("oak", "worn", "iron", "post") if s in skins), skins[0])
    return {"parent": "minecraft:block/block", "textures": {"particle": f"{NS}:block/dwarven_furniture_{first}"} | {s: f"{NS}:block/dwarven_furniture_{s}" for s in skins}, "elements": elements}


# --- Files -----------------------------------------------------------------------------------------------


BACK = {"north": "south", "south": "north", "east": "west", "west": "east"}
DYED = {"red": "red", "ochre": "yellow", "green": "green", "violet": "purple"}   # the wool of the game that a bed is made with
NAMES = {f"{wool}_bunk_bed": f"{wool.title()} Bunk Bed" for wool in WOOL} | {"dwarven_table": "Dwarven Table", "dwarven_bench": "Dwarven Bench", "keepsake": "Keepsake", "sea_chest": "Sea Chest",
                                                                             "iron_stove": "Iron Stove", "stove_pipe": "Stove Pipe", "coat_hooks": "Coat Hooks", "wall_shelf": "Wall Shelf", "dark_oak_bookshelf": "Dark Oak Bookshelf", "dark_iron_lantern": "Dark Iron Lantern", "sea_chart": "Sea Chart", "shell_trophy": "Shell Trophy",
                                                                             "dwarven_stool": "Dwarven Stool", "wheel_lamp": "Wheel Lamp", "dwarven_carpet": "Dwarven Carpet"} | {f"{sign}_banner": f"{sign.title()} Banner" for sign in SIGNS}
COATS = {"red_green": ("coats", ("red", "green")), "ochre_violet": ("coats", ("ochre", "violet")), "green": ("coat", ("green", "red")), "towel": ("towel", ("green", "red")), "bare": ("bare", ("red", "green"))}
KEPT = ("jars", "books", "tools", "bare")   # what stands on a shelf, in the order of its looks
TABLES = tuple(frozenset(side for side, on in zip(SIDES, some) if on) for some in product((True, False), repeat=4))
SUNK = (0, 1, 2)   # quarters of a block a keepsake stands lower, on a table or a slab


def _spread_name(name: str, open_: frozenset[str]) -> str:
    return f"{name}_" + ("_".join(side for side in SIDES if side in open_) or "middle")


def _moved(boxes: list[Box], y: float = 0, z: float = 0) -> list[Box]:
    return [b._replace(y=(b.y[0] + y, b.y[1] + y), z=(b.z[0] + z, b.z[1] + z)) for b in boxes]


def _lantern_body(up: int) -> list[Json]:
    """Glass and cap, so high above the floor of the block, with the faces where the game's own lantern has them."""
    def part(low: tuple[int, int, int], high: tuple[int, int, int], side: list[int], end: list[int]) -> Json:
        return {"from": list(low), "to": list(high), "faces": {way: {"uv": side if way in ("north", "south", "east", "west") else end, "texture": "#lantern"} for way in ("north", "east", "south", "west", "up", "down")}}

    return [part((5, up, 5), (11, up + 7, 11), [0, 2, 6, 9], [0, 9, 6, 15]), part((6, up + 7, 6), (10, up + 9, 10), [1, 0, 5, 2], [1, 10, 5, 14])]


def _wall_lantern() -> Json:
    """The lantern under an iron arm that reaches out from the wall behind it."""
    held = model([Box("iron", (13, 19), (20, 31), (30, 32)), Box("iron", (14.6, 17.4), (27, 29.6), (13, 30), "back"), Box("iron", (14.8, 17.2), (24, 27), (14.8, 17.2), "up"), Box("bronze", (14, 18), (26.4, 30.2), (11.4, 13.4)), Box("iron", (15, 17), (22.4, 24.4), (28, 30), "back"), Box("iron", (15, 17), (24.4, 27), (26, 28), "up")])
    return held | {"render_type": "minecraft:cutout", "textures": held["textures"] | {"lantern": f"{NS}:block/dwarven_furniture_lantern"}, "elements": [*_lantern_body(3), *held["elements"]]}


def _hanging_lantern() -> Json:
    """The lantern under a ceiling or a chain. Its loop is the upper end of a block of lamp chain, so the two run into each other."""
    cap, loop = 10, []
    for bar in chains.elements(LAMP_CHAIN):
        if bar["to"][1] == 16:
            cut = max(cap - bar["from"][1], 0)
            faces = {way: face | ({"uv": [*face["uv"][:3], face["uv"][3] - cut]} if way in chains.SIDES else {}) for way, face in bar["faces"].items() if way != "down"}
            loop.append({"from": [bar["from"][0], bar["from"][1] + cut, bar["from"][2]], "to": bar["to"], "faces": faces})
    lantern = f"{NS}:block/dwarven_furniture_lantern"
    return {"parent": "minecraft:block/block", "render_type": "minecraft:cutout", "textures": {"lantern": lantern, "steel": f"{NS}:block/{LAMP_CHAIN}", "particle": lantern}, "elements": [*_lantern_body(cap - 9), *loop]}


def models() -> dict[str, Json]:
    out = {f"bunk_bed_{wool}_{part}": model(bed(part == "head", wool)) for wool in WOOL for part in ("foot", "head")}
    out |= {_spread_name("dwarven_table", open_): model(table(open_)) for open_ in TABLES} | {f"dwarven_bench_{_ends(*e)}": model(bench(*e)) for e in OPEN}
    out |= {f"keepsake_{name}_{sunk}": model(_moved(draw(), y=-8 * sunk)) for name, draw in THINGS.items() for sunk in SUNK}
    out |= {"sea_chest": model(chest(False)), "sea_chest_open": model(chest(True)), "iron_stove": model(stove(False)), "iron_stove_lit": model(stove(True)), "stove_pipe": model(stove_pipe(False)), "stove_pipe_top": model(stove_pipe(True))}
    out |= {f"coat_hooks_{name}_{_ends(*e)}": model(hooks(hung, *e, colors)) for name, (hung, colors) in COATS.items() for e in OPEN}
    out |= {f"dark_oak_bookshelf_{_ends(*e)}_{look}": model(bookcase(*e, look)) for look in range(3) for e in OPEN}
    out["dark_iron_lantern_floor"] = {"parent": "minecraft:block/template_lantern", "render_type": "minecraft:cutout", "textures": {"lantern": f"{NS}:block/dwarven_furniture_lantern"}}
    out |= {"dark_iron_lantern_ceiling": _hanging_lantern(), "dark_iron_lantern_wall": _wall_lantern()}
    out |= {f"sea_chart_{_ends(*e)}_{sunk}": model(_moved(sea_chart(*e), y=-8 * sunk)) for e in OPEN if any(e) for sunk in SUNK} | {"shell_trophy": model(shell_trophy()), "dwarven_stool": model(stool())}
    out |= {_spread_name("dwarven_carpet", open_): model(carpet(open_)) for open_ in TABLES} | {f"wheel_lamp_{a}_{b}": model(wheel_part(a, b)) for a, b in PARTS}
    out |= {f"{sign}_banner_{a}_{b}": model(banner(sign, a, b)) for sign in SIGNS for a, b in PARTS}
    return out | {f"wall_shelf_{name}_{_ends(*e)}": model(shelf(*e, look)) for look, name in enumerate(KEPT) for e in OPEN}


def _table_state() -> Json:
    """Boards along x are drawn from the north, those along z from the east."""
    seen = {"x": (0, dict(front="north", right="west", back="south", left="east")), "z": (90, dict(front="east", right="north", back="west", left="south"))}
    return {"variants": {",".join([f"axis={axis}", *sorted(f"{way}={_yes(side not in open_)}" for side, way in ways.items())]): _use(_spread_name("dwarven_table", open_), y) for axis, (y, ways) in seen.items() for open_ in TABLES}}


def _hall_states() -> dict[str, Json]:
    """A chart whose neighbours both go on in it cannot be; it is drawn as the left half."""
    ways = dict(front="north", right="west", back="south", left="east")
    charts = {f"facing={way},left={_yes(left)},right={_yes(right)},sunk={sunk}": _use(f"sea_chart_{_ends(left or not right, right)}_{sunk}", y) for way, y in NORTH.items() for left, right in OPEN for sunk in SUNK}
    out = {"sea_chart": {"variants": charts}, "shell_trophy": {"variants": {f"facing={way}": _use("shell_trophy", y) for way, y in NORTH.items()}}, "dwarven_stool": {"variants": {"": _use("dwarven_stool", 0)}},
           "dwarven_carpet": {"variants": {",".join(sorted(f"{way}={_yes(side not in open_)}" for side, way in ways.items())): _use(_spread_name("dwarven_carpet", open_), 0) for open_ in TABLES}},
           "wheel_lamp": {"variants": {f"across={a},along={b}": _use(f"wheel_lamp_{a}_{b}", 0) for a, b in PARTS}}}
    return out | {f"{sign}_banner": {"variants": {f"across={a},along={b},facing={way}": _use(f"{sign}_banner_{a}_{b}", y) for way, y in NORTH.items() for a, b in PARTS}} for sign in SIGNS}


def _states() -> dict[str, Json]:
    rows = lambda key, looks: {"variants": {f"facing={way},{key}left={_yes(left)},right={_yes(right)}": _use(f"{looks}_{_ends(left, right)}", y) for way, y in NORTH.items() for left, right in OPEN}}
    looks = lambda name, key, values: {"variants": {k: v for value in values for k, v in rows(f"{key}={value},", f"{name}_{value}")["variants"].items()}}
    turned = lambda key, on, plain, other: {"variants": {f"facing={way},{key}={_yes(yes)}": _use(other if yes == on else plain, y) for way, y in NORTH.items() for yes in (False, True)}}
    chests = turned("open", True, "sea_chest", "sea_chest_open")
    chests["variants"] |= {f"facing={way},open={_yes(yes)}": chests["variants"][f"facing=north,open={_yes(yes)}"] for way in ("up", "down") for yes in (False, True)}   # a barrel has these two, the chest never uses them
    # a bed's facing leads from foot to head, and its foot is what one sees in front
    beds = {f"{wool}_bunk_bed": {"variants": {f"facing={BACK[way]},part={part}": _use(f"bunk_bed_{wool}_{part}", y) for way, y in NORTH.items() for part in ("foot", "head")}} for wool in WOOL}
    books = {"variants": {f"facing={way},left={_yes(left)},right={_yes(right)}": [_use(f"dark_oak_bookshelf_{_ends(left, right)}_{look}", y) for look in range(3)] for way, y in NORTH.items() for left, right in OPEN}}   # the game picks one by its place
    lanterns = {"variants": {f"face={face},facing={way}": _use(f"dark_iron_lantern_{face}", 0 if face == "ceiling" else y) for face in ("floor", "ceiling", "wall") for way, y in NORTH.items()}}   # under a ceiling never turned: neither is the chain it hangs on
    return beds | _hall_states() | {"dark_oak_bookshelf": books, "dark_iron_lantern": lanterns, "dwarven_table": _table_state(), "dwarven_bench": rows("", "dwarven_bench"), "sea_chest": chests, "iron_stove": turned("lit", True, "iron_stove", "iron_stove_lit"),
                   "keepsake": {"variants": {f"facing={way},sunk={sunk},thing={name}": _use(f"keepsake_{name}_{sunk}", y) for way, y in NORTH.items() for sunk in SUNK for name in THINGS}},
                   "stove_pipe": {"variants": {f"top={_yes(top)}": _use("stove_pipe" + "_top" * top, 0) for top in (False, True)}}, "coat_hooks": looks("coat_hooks", "hung", COATS), "wall_shelf": looks("wall_shelf", "kept", KEPT)}


def _use(name: str, y: int) -> Json:
    return {"model": f"{NS}:block/dwarven_furniture/{name}"} | ({"y": y} if y else {})


def _icon(boxes: list[Box], size: float) -> Json:
    middle = round((16 - (min(b.y[0] for b in boxes) + max(b.y[1] for b in boxes)) / 2) / 2 * size, 2)
    return model(boxes) | {"display": {"gui": {"rotation": [25, 200, 0], "translation": [0, middle, 0], "scale": [size] * 3}, "fixed": {"rotation": [0, 180, 0], "translation": [0, middle, 0], "scale": [size] * 3}, "ground": {"translation": [0, 2, 0], "scale": [0.3] * 3},
                                       "thirdperson_righthand": {"rotation": [75, 45, 0], "translation": [0, 2.5, 0], "scale": [0.375] * 3}, "firstperson_righthand": {"rotation": [0, 135, 0], "scale": [0.4] * 3}, "firstperson_lefthand": {"rotation": [0, 135, 0], "scale": [0.4] * 3}}}


def _small(b: Box) -> Box:
    """A thing three blocks wide, for the hand: a third of its size about the middle of the block."""
    return b._replace(**{axis: tuple(round(16 + (v - 16) / 3, 2) for v in getattr(b, axis)) for axis in "xyz"})


def _whole_bed(wool: str) -> list[Box]:
    """Both halves, with the middle of the bed in the middle of the block."""
    return [b._replace(z=(b.z[0] + by, b.z[1] + by)) for head, by in ((False, -16), (True, 16)) for b in bed(head, wool)]


def _loot(name: str, *when: Json) -> Json:
    return {"type": "minecraft:block", "pools": [{"rolls": 1.0, "bonus_rolls": 0.0, "entries": [{"type": "minecraft:item", "name": f"{NS}:{name}", **({"conditions": list(when)} if when else {})}], "conditions": [{"condition": "minecraft:survives_explosion"}]}], "random_sequence": f"{NS}:blocks/{name}"}


def files() -> dict[str, Json]:
    """Every file written whole, by its path under src/main/resources."""
    assets, data = f"assets/{NS}", f"data/{NS}"
    out: dict[str, Json] = {f"{assets}/models/block/dwarven_furniture/{name}.json": m for name, m in models().items()}
    states = _states()
    everywhere = frozenset(SIDES)
    icons = {f"{wool}_bunk_bed": _icon(_whole_bed(wool), 0.5) for wool in WOOL} | {name: _icon(boxes, size) for name, boxes, size in (("dwarven_table", table(everywhere), 0.6), ("dwarven_bench", bench(True, True), 0.62), ("keepsake", toy_ship(), 0.8), ("sea_chest", chest(False), 0.65),
        ("iron_stove", stove(True), 0.6), ("stove_pipe", stove_pipe(True), 0.65), ("coat_hooks", _moved(hooks("bare", True, True), z=-14), 0.8), ("wall_shelf", _moved(shelf(True, True, 0), z=-7), 0.65), ("dark_oak_bookshelf", _moved(bookcase(True, True, 0), z=-8), 0.6))}
    icons |= {name: _icon(boxes, size) for name, boxes, size in (("sea_chart", sea_chart(True, True), 0.7), ("shell_trophy", shell_trophy(), 0.45), ("dwarven_stool", stool(), 0.7), ("dwarven_carpet", carpet(everywhere), 0.62),
        ("wheel_lamp", [_small(b) for b in wheel()], 0.9))} | {f"{sign}_banner": _icon([_small(b._replace(x=(b.x[0] + 32 * (a - 1), b.x[1] + 32 * (a - 1)), y=(b.y[0] + 32 * (1 - k), b.y[1] + 32 * (1 - k)))) for a, k in PARTS for b in banner(sign, a, k)], 0.95) for sign in SIGNS}
    icons["dark_iron_lantern"] = {"parent": f"{NS}:block/dwarven_furniture/dark_iron_lantern_floor"}
    plank, slab, nugget, iron, copper = "minecraft:dark_oak_planks", "minecraft:dark_oak_slab", "minecraft:iron_nugget", "minecraft:iron_ingot", "minecraft:copper_ingot"
    recipes = {f"{wool}_bunk_bed": _shaped(("WWW", "PPP", "N N"), f"{wool}_bunk_bed", 1, W=f"minecraft:{DYED[wool]}_wool", P=plank, N=nugget) for wool in WOOL}
    recipes |= {"dwarven_table": _shaped(("PPP", "F F"), "dwarven_table", 3, P=plank, F="minecraft:dark_oak_fence"), "dwarven_bench": _shaped(("SSS", "N N"), "dwarven_bench", 3, S=slab, N=nugget),
                "keepsake": _shaped(("L", "P", "N"), "keepsake", 1, L="minecraft:leather", P=plank, N=nugget), "sea_chest": _shaped(("CPC", "P P", "CPC"), "sea_chest", 1, C=copper, P=plank),
                "iron_stove": _shaped(("III", "IFI", "N N"), "iron_stove", 1, I=iron, F="minecraft:furnace", N=nugget), "stove_pipe": _shaped(("N N", "I I", "N N"), "stove_pipe", 4, I=iron, N=nugget),
                "coat_hooks": _shaped(("SS", "NN"), "coat_hooks", 2, S=slab, N=nugget), "wall_shelf": _shaped(("SSS", "B B"), "wall_shelf", 3, S=slab, B="minecraft:iron_bars"),
                "dark_oak_bookshelf": _shaped(("SSS", "BBB", "SSS"), "dark_oak_bookshelf", 2, S=slab, B="minecraft:book"),
                "dark_iron_lantern": _shaped(("NIN", "NTN", "NNN"), "dark_iron_lantern", 1, N=nugget, I=f"{NS}:blackened_iron", T="minecraft:torch"),
                "sea_chart": _shaped(("PPP", " R "), "sea_chart", 2, P="minecraft:paper", R="minecraft:red_dye"), "shell_trophy": _shaped(("C", "I", "S"), "shell_trophy", 1, C=copper, I="minecraft:iron_block", S=slab),
                "dwarven_stool": _shaped(("S", "N"), "dwarven_stool", 1, S=slab, N=nugget), "dwarven_carpet": _shaped(("RYR",), "dwarven_carpet", 6, R="minecraft:red_wool", Y="minecraft:yellow_wool"),
                "wheel_lamp": _shaped(("LIL", "ICI", "LIL"), "wheel_lamp", 1, L=f"{NS}:dark_iron_lantern", I=iron, C="minecraft:chain"), "mountain_banner": _shaped(("SSS", "WGW", "WWW"), "mountain_banner", 1, S="minecraft:stick", W="minecraft:red_wool", G=copper)}
    drops = {f"{wool}_bunk_bed": ({"condition": "minecraft:block_state_property", "block": f"{NS}:{wool}_bunk_bed", "properties": {"part": "head"}},) for wool in WOOL}
    drops |= {name: ({"condition": "minecraft:block_state_property", "block": f"{NS}:{name}", "properties": {"across": "1", "along": "1"}},) for name in ("wheel_lamp", *(f"{sign}_banner" for sign in SIGNS))}
    for name in NAMES:
        out |= {f"{assets}/blockstates/{name}.json": states[name], f"{assets}/models/item/{name}.json": icons[name], f"{data}/recipe/{name}.json": recipes[name], f"{data}/loot_table/blocks/{name}.json": _loot(name, *drops.get(name, ()))}
    return out


def _shown() -> dict[str, list[list[Pixel]]]:
    """The pictures that some model uses."""
    used = {skin.rpartition("/")[2] for data in files().values() for skin in data.get("textures", {}).values()}
    return {name: rows for name, rows in pictures().items() if name in used}


def owned() -> fae_flora.Owned:
    tag = lambda *names: [f"{NS}:{name}" for name in names]
    beds, tags = tag(*(f"{wool}_bunk_bed" for wool in WOOL)), "data/minecraft/tags/block"
    return fae_flora.Owned(RECORD, "scripts/dwarven_furniture.py", fae_flora.whole(files(), _shown()), {f"{tags}/beds.json": beds, "data/minecraft/tags/item/beds.json": beds, f"{tags}/mineable/pickaxe.json": tag("iron_stove", "stove_pipe", "dark_iron_lantern", "shell_trophy", "wheel_lamp"),
        f"{tags}/mineable/axe.json": tag("dwarven_table", "dwarven_bench", "keepsake", "sea_chest", "coat_hooks", "wall_shelf", "dark_oak_bookshelf", "dwarven_stool", "sea_chart")}, {f"block.{NS}.{k}": v for k, v in NAMES.items()})


def write(root: Path) -> None:
    fae_flora.write(root, owned())


def check(root: Path) -> list[str]:
    return fae_flora.check(root, owned())
