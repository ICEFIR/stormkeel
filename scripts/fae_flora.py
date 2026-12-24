"""The fae plants: their names, pictures and models, all drawn from code.

`PLANTS` is the one place for names, colours and light. Petals and leaves are thin sheets, slightly tilted, whose pointed outline is
drawn in the picture with clear pixels: one sheet shows a whole fan of slender petals. Two rings of them stand round a small heart. The
inner side of a petal is painted warm near the heart, because the game does not light it from there. Stems, crystals, lanterns and wood
are boxes on the grid of sixteenths. A tall plant is drawn whole; each half takes the parts that start in it.

Only hearts, lanterns and the two riper crystals are drawn at full strength in the dark.

`files` turns the table into blockstates, models, drops, recipes and `data/neutron/fae_flora.json`, from which the mod registers the blocks;
so a new kind or colouring of a known shape needs one row here and nothing in Java. `just assets-gen` writes everything.
`assets-src/fae_flora.json` records what this script owns, so that it removes its own leftovers and nothing else. Standard library only.
"""
from __future__ import annotations

from collections.abc import Callable
import json
import math
from pathlib import Path
import struct
from typing import Any, NamedTuple
import zlib

from even_numbers import rounded

Json = dict[str, Any]
RGBA = tuple[int, int, int, int]
Point = tuple[float, float, float]
NS = "neutron"


class Plant(NamedTuple):
    """One block. A new colouring takes the shape of another plant and another colour."""

    id: str
    title: str
    shape: str                       # one of `SHAPES`: its boxes, and what the block does
    colour: str = ""                 # one of `COLOURS`, for the petals; nothing else changes
    light: int = 0                   # light of the open or lit state
    stands: str = "fae_soil"         # what bears it: a tag of `GROUNDS`, "wall", "ceiling", or "" for the wood, which needs nothing
    grows: int = 0                   # a crop takes its next step in one of so many random ticks under the open sky by day
    made_of: tuple[str, ...] = ()    # crafted from these, in any order
    makes: int = 1


# Petals: the ramp they are drawn with, whether their tips have a rim of gold, and the dye they give. Crimson is the Queen's alone.
COLOURS: dict[str, tuple[str, bool, str]] = {
    "pearl": ("pearl", False, "white"), "rose": ("rose", False, "pink"), "blush": ("blush", False, "pink"), "sky": ("sky", False, "light_blue"),
    "blue": ("blue", False, "light_blue"), "lilac": ("lilac", False, "purple"), "gold": ("pale_gold", False, "yellow"), "dusk": ("dusk", False, "purple"), "crimson": ("crimson", True, "red"),
}


def in_colours(plant: Plant, *colours: str) -> tuple[Plant, ...]:
    """The plant itself and one row for each further colouring, which is dyed from it."""
    word = {"gold": "Golden"}
    return plant, *(plant._replace(id=f"{plant.id}_{c}", title=f"{word.get(c, c.title())} {plant.title}", colour=c, made_of=(f"{NS}:{plant.id}", f"{COLOURS[c][2]}_dye"), makes=1) for c in colours)


PLANTS: tuple[Plant, ...] = (
    *in_colours(Plant("lirabel", "Lirabel", "low", "pearl", 3, made_of=("lily_of_the_valley", "amethyst_shard"), makes=2), "rose", "blue", "gold"),
    *in_colours(Plant("rosalor", "Rosalor", "tall", "rose", 5, made_of=("peony", "amethyst_shard"), makes=2), "pearl", "blue", "lilac"),
    *in_colours(Plant("nirelot", "Nirelot", "lily", "blush", 4, "fae_lily_waters", made_of=("lily_pad", "pink_tulip", "amethyst_shard"), makes=2), "pearl", "blue", "gold"),
    *in_colours(Plant("alorvine", "Alorvine", "climber", "sky", 3, "wall", made_of=("vine", "blue_orchid", "amethyst_shard"), makes=4), "pearl", "rose", "lilac"),
    *in_colours(Plant("sorelume", "Sorelume", "lantern", "blue", 11, "ceiling", made_of=("vine", "glow_berries", "amethyst_shard"), makes=3), "pearl", "lilac", "gold"),
    *in_colours(Plant("veralis", "Veralis", "bell", "blue", 3, made_of=("blue_orchid", "lily_of_the_valley", "amethyst_shard"), makes=2), "pearl", "rose", "lilac"),
    *in_colours(Plant("liraspire", "Liraspire", "spire", "rose", 4, made_of=("lilac", "amethyst_shard"), makes=2), "pearl", "blue", "lilac"),
    *in_colours(Plant("alenorb", "Alenorb", "orb", "pearl", 5, "", made_of=("flowering_azalea", "amethyst_shard"), makes=2), "rose", "blue", "gold"),
    Plant("sorefan", "Sorefan", "fan", made_of=("fern", "amethyst_shard"), makes=2),
    Plant("miremoss", "Miremoss", "mat", "pearl", 1, "", made_of=("moss_carpet", "moss_carpet", "white_dye"), makes=2),
    Plant("calireed", "Calireed", "reed", "gold", 4, "fae_shore", made_of=("sugar_cane", "sugar_cane", "glowstone_dust"), makes=2),
    Plant("nireve", "Nireve", "night", "dusk", 6, made_of=("purple_dye", "blue_orchid", "amethyst_shard")),
    Plant("elorgarland", "Elorgarland", "garland", "rose", 2, "", made_of=("vine", "gold_nugget", "pink_tulip"), makes=4),
    Plant("talenhedge", "Talenhedge", "hedge", "pearl", 0, "", made_of=("azalea_leaves", "azalea_leaves", "amethyst_shard"), makes=2),
    Plant("alorcrown", "Alorcrown", "showpiece", "pearl", 7, made_of=(f"{NS}:rosalor", f"{NS}:nirelot", "gold_ingot", "amethyst_shard")),
    Plant("alenbark", "Alenbark", "bark", stands="", made_of=("birch_log", "birch_log", "calcite"), makes=2),
    Plant("alenbark_bough", "Alenbark Bough", "bough", stands="", made_of=(f"{NS}:alenbark",), makes=3),
    Plant("alenbark_leaves", "Alenbark Leaves", "tier", "rose", 3, "", made_of=("cherry_leaves", "cherry_leaves", "amethyst_shard"), makes=2),
    Plant("fiorlume", "Fiorlume", "crystal", light=9, grows=4, made_of=("amethyst_shard", "glowstone_dust", "moss_block")),
    Plant("alorrose", "Alorrose", "queen", "crimson", 5, made_of=(f"{NS}:rosalor", "red_dye", "gold_nugget")),
)

# What plants stand on besides what the tags say in the game: plants of the soil take all earth and moss, lilies all still water of the game.
GROUNDS: dict[str, tuple[str, ...]] = {"fae_soil": ("pearl", "white_ceramic", "gilded_ceramic"), "fae_lily_waters": ("still_water",), "fae_shore": ("#minecraft:sand", "pearl", "white_ceramic", "gilded_ceramic")}

# --- Pictures ------------------------------------------------------------------------------------------

# Five steps from shadow to light. Greens run from a cool shade to a sunlit yellow green; each kind of plant has its own.
GREENS = ("leaf", "fern", "moss", "deep")   # flowers, hedges and trees; ferns; moss and what fills pots; vines and leaves on water
RAMPS: dict[str, tuple[str, ...]] = {
    "leaf": ("15452E", "216937", "328F35", "5FB244", "A5D65A"),
    "fern": ("1E5934", "2D8035", "4AA63C", "7BC74C", "C0E66A"),
    "moss": ("1A4524", "2A6325", "4C8530", "79A63D", "B0C754"),
    "deep": ("0F382A", "185433", "247336", "389636", "73BD4B"),
    "frost": ("235C3F", "358545", "52B247", "88D15E", "C9ED80"),
    "pearl": ("CBC8D6", "E6E4EA", "F4F3F3", "FCFBF7", "FFFFFC"),
    "rose": ("D13A78", "E85A93", "F583B0", "FCB0CD", "FFE0EB"),
    "blush": ("E878A2", "F5A5C2", "FCCBDB", "FEE6EE", "FFF9FA"),
    "blue": ("229AD4", "43B9EB", "74D5F9", "ACEBFF", "E2FAFF"),
    "dusk": ("43369A", "5F48B6", "8560CB", "B280D8", "E0B4EA"),
    "lilac": ("7549C8", "9769E1", "B690F2", "D3BBFA", "F1E8FF"),
    "pale_gold": ("E0941A", "F3B731", "FBD259", "FFE58C", "FFF6CE"),
    "crimson": ("6E0A20", "980F2C", "BE1A3A", "D8324C", "EE6272"),
    "gold": ("9C7634", "BF9647", "D9B25F", "E8C97E", "F6E2A8"),
    "sky": ("477FDF", "6AA1F1", "97C3FC", "C4E0FF", "ECF6FF"),
    "crystal": ("30A6D6", "50C9EE", "7CE3FA", "ACF2FF", "E4FCFF"),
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
                if ramp in GREENS:   # sunlit at the tip, full in the middle, cool in the shade
                    step = 4 - (t > 0.2) - (t > 0.45) - (t > 0.75) + min(0, shade) * (t > 0.2) - (x == row[-1] and len(row) > 2)
                else:   # as light falls through a petal: strong at its rim, bright towards the heart
                    step = 1 + (t > 0.18) + (t > 0.45) + (t > 0.7) - (edge and len(row) > 2) + max(0, shade)
                color = _ink(ramp, max(0, step))
                if rim and y == max(0, round(tip[1])):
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
    if rim:   # the Queen's: three broad petals standing straight beside each other, the middle one a little lower
        for tip, foot, wide, shade in (((3.6, 1), (5, 13), 4.6, 0), ((12.4, 1), (11, 13), 4.6, 0), ((8, 3), (8, 13), 4.6, 1)):
            c.blade(ramp, tip, foot, wide, shade, rim, warm)
        return c.g
    for tip, foot, wide, shade in (((1.6, 3.4), (6, 13), 3.2, -1), ((14.4, 3.4), (10, 13), 3.2, -1), ((4.9, 0), (6.8, 13), 3.8, 0), ((11.1, 0), (9.2, 13), 3.8, 0), ((8, 5.6), (8, 13), 3.4, 1)):
        c.blade(ramp, tip, foot, wide, shade, rim, warm)
    return c.g


def small(ramp: str, rim: bool = False) -> list[list[Pixel]]:
    """Four small pictures of 8 by 8: a cup of three petals from outside and inside, an open star, and a blossom five wide."""
    out = Canvas()
    for left, warm in ((0, 0.0), (8, 2.4)):   # so small a cup glows at its foot only, or pearl turns to cream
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
            g[y][x] = _ink("deep", (4 if far > size - 1.1 else 3) if far > size - 1.1 or vein else 1 if far < 2.5 else 2)
    return g


def climb() -> list[list[Pixel]]:
    """Leaves on both sides of the climber's stem; it repeats upwards."""
    c = Canvas()
    for tip, foot in (((14.6, 0.5), (8.5, 6)), ((1.4, 8.5), (7.5, 14))):
        c.blade("deep", tip, foot, 4, -1)
        way = 1 if tip[0] > 8 else -1
        c.dots("deep", 3, *((round(foot[0] - 0.5 + way * i), round(foot[1]) - 1 - i) for i in range(1, 5)))
    return c.g


def foliage(ramp: str = "") -> list[list[Pixel]]:
    """Small pointed leaves over dark ones, with clear gaps between them; it tiles. With a colour, blossoms are painted among them."""
    g: list[list[Pixel]] = [[None] * 16 for _ in range(16)]
    leaf = ((0, 0, 4), (1, 0, 3), (2, 0, 2), (1, 1, 2), (2, 1, 1), (3, 1, 1), (2, 2, 0))   # one leaf: where, and its step
    for k, (x, y) in enumerate((4 * i + 2 * (j % 2) + (j * 3 + i) % 2, 2 * j + (i * 5 + j) % 2) for j in range(8) for i in range(4)):
        if k in (5, 18, 27):
            continue   # a gap
        for a, b, step in leaf:
            g[(y + b) % 16][(x + (a if k % 3 else 3 - a)) % 16] = _ink("leaf", step - (k % 4 == 1))
    for x, y in ((3, 4), (11, 10), (12, 2), (5, 13), (8, 7)) if ramp else ():
        for a, b, name, step in ((0, -1, ramp, 4), (-1, 0, ramp, 3), (1, 0, ramp, 3), (0, 1, ramp, 2), (0, 0, "heart", 2)):
            g[(y + b) % 16][(x + a) % 16] = _ink(name, step)
    return g


def spray() -> list[list[Pixel]]:
    """A ragged edge of leaves, 16 wide and 7 high, dense at its foot."""
    c = Canvas()
    for k, x in enumerate((1.5, 4, 6.4, 8.8, 11.6, 14.4)):
        c.blade("leaf", (x + (1.2 if k % 2 else -1), (2, 0, 1.4, 0.4, 2.4, 1)[k]), (x, 7), 3.4, (0, -1)[k % 2])
    return c.g


def drape() -> list[list[Pixel]]:
    """What trails over an edge: four winding strands of small leaves, 16 wide and up to 15 long, with air between them and bright tips."""
    c = Canvas()
    for k, (x, long) in enumerate(((2, 9), (6, 14), (10, 6), (13, 12))):
        for y in range(long):
            at = x + (0, 0, 1, 1, 0, -1, -1, 0)[(y + 3 * k) % 8] * (y > 1)
            light = (y > long * 0.45) + (y > long - 3)
            c.g[y][at] = _ink("leaf", 1 + light)
            if y % 2 == k % 2 and y < long - 1:
                way = 1 if (y // 2 + k) % 2 else -1
                for a, b, step in ((way, 0, 2), (2 * way, 0, 3), (way, 1, 1), (-way, 1, 2)):
                    if 0 <= at + a < 16 and c.g[y + b][at + a] is None:
                        c.g[y + b][at + a] = _ink("leaf", min(4, step + (light > 0)))
        c.g[long][at] = _ink("leaf", 4)
    return c.g


def fronds() -> list[list[Pixel]]:
    """Five slim blades with frosted tips, 16 wide and 15 high."""
    c = Canvas()
    for tip, wide, shade in (((1, 6), 2.4, -1), ((15, 6), 2.4, -1), ((4.2, 2), 2.6, 0), ((11.8, 2), 2.6, 0), ((8, 0), 3, 0)):
        c.blade("fern", tip, (8 + (tip[0] - 8) * 0.12, 15), wide, shade)
        for y in range(int(tip[1]), int(tip[1]) + 4):   # only the tips are frosted
            for x in range(16):
                if c.g[y][x] and abs(x + 0.5 - tip[0]) < 2:
                    c.g[y][x] = _ink("frost", 4 - (y - int(tip[1])) // 2)
    return c.g


def swag() -> list[list[Pixel]]:
    """A garland that hangs from both upper corners: a gold thread with pairs of leaves."""
    c = Canvas()
    low = lambda x: 1.5 + 7 * (1 - ((x + 0.5 - 8) / 8) ** 2)
    for k, x in enumerate((1.5, 4.5, 6.5, 9.5, 11.5, 14.5)):
        way = -1 if x < 8 else 1
        for up in (-1, 1):
            for i in range(4):
                a, b = round(x - 0.5 + way * i * 0.8), round(low(x) + up * (1 + i * 0.9))
                for wide in (0, 1) if i in (1, 2) else (0,):
                    if 0 <= a + wide < 16 and 0 <= b < 16:
                        c.g[b][a + wide] = _ink("leaf", 3 if up < 0 else 2 - wide)
    for x in range(16):
        c.g[int(low(x))][x] = _ink("gold", 3 if x % 3 else 1)
    return c.g


def twigs() -> list[list[Pixel]]:
    """Small leaves along a hanging strand."""
    c = Canvas()
    for y, way in ((1, 1), (5, -1), (9, 1), (12, -1)):
        c.blade("deep", (8 + 4.5 * way, y), (8 + 0.5 * way, y + 4), 2.6, 0)
    return c.g


def _stem(d: int, c: int, x: int) -> tuple[str, int]:
    return "leaf", (2 if x % 2 else 1) - (d % 8 == 6)


def _gem(ramp: str) -> Callable[[int, int, int], tuple[str, int]]:
    """Upright facets with one bright edge, as the ship's crystals have them."""
    def ink(d: int, c: int, x: int) -> tuple[str, int]:
        facet = {5: 4, 6: 3, 7: 3, 8: 2, 9: 2, 10: 1}.get(x, 2)
        return ramp, facet + (d < 3) - (d > 11) - ((d + x) % 9 == 0)
    return ink


def _lamp(ramp: str) -> Callable[[int, int, int], tuple[str, int]]:
    """Pale bars and a bright drop of light between them."""
    return lambda d, c, x: (ramp, 2 if c == 2 or c > 3 else 4 if d in (2, 3, 4) and c < 2 or d == 5 and c == 0 else 3)


def _cup_skin(ramp: str) -> Callable[[int, int, int], tuple[str, int]]:
    """A closed small bell or bud: pale at its lip, which is the first row, with soft folds."""
    return lambda d, c, x: (ramp, (4 if d < 1 else 3 if d < 3 else 2) - (x % 3 == 0))


def _mat(d: int, c: int, x: int) -> tuple[str, int]:
    """Moss in small flat tufts, with a few white stars."""
    for y0, x0 in ((3, 4), (6, 12), (11, 7), (13, 14), (14, 2)):
        if abs(d - y0) + abs(x - x0) == 1:
            return "pearl", 3
        if (d, x) == (y0, x0):
            return "heart", 2
    return "moss", (1, 2, 3, 4, 2, 3, 1, 2)[(x * 3 + d * 5 + x * d // 4) % 8]


def _hedge(d: int, c: int, x: int) -> tuple[str, int]:
    """Clipped leaves with a few pearl buds; it tiles."""
    for y0, x0 in ((2, 5), (6, 13), (10, 3), (13, 10)):
        if (d - y0) % 16 < 2 and (x - x0) % 16 < 2:
            return "pearl", 4 if (d, x) == (y0, x0) else 2
    return _bush(d, c, x)


def _hedge_foot(d: int, c: int, x: int) -> tuple[str, int]:
    return ("gold", 3 if d == 14 else 1) if d > 13 else _hedge(d, c, x)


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
    return "leaf", (0 if d % 2 else 2) if k < 2 else 4 if k == 2 and d % 4 == 0 else 3 if k == 2 and d % 2 == 0 else 2 if k < 4 else 1


PICTURES: dict[str, Callable[[int, int, int], tuple[str, int]]] = {
    "stem": _stem, "gold": lambda d, c, x: ("gold", 3 if d % 4 == 0 else 2), "gem": _gem("crystal"), "gem_dull": _gem("dull"),
    "mat": _mat, "hedge": _hedge, "hedge_foot": _hedge_foot, "heart": _heart, "bark": _bark, "bark_end": _bark_end, "bush": _bush,
}


def in_green(picture: list[list[Pixel]], ramp: str) -> list[list[Pixel]]:
    """The same leaves in another green."""
    other = {_ink("leaf", k): _ink(ramp, k) for k in range(5)}
    return [[other.get(c, c) if c else None for c in row] for row in picture]


def pictures() -> dict[str, list[list[Pixel]]]:
    out = {name: _picture(ink) for name, ink in PICTURES.items()}
    out |= {"leaves": leaf_fan(), "calyx": leaf_fan(True), "blades": leaf_blades(), "cross": leaf_cross(), "pad": pad(7.9), "pad_small": pad(5.6), "climb": climb(), "twigs": twigs(), "vines": in_green(foliage(), "deep"), "strands": in_green(drape(), "deep"), "foliage": foliage(), "spray": spray(), "fronds": fronds(), "drape": drape(), "tuft": in_green(spray(), "moss"), "swag": swag()}
    for name, (ramp, rim, _) in COLOURS.items():
        out |= {f"petals_{name}": fan(ramp, rim), f"petals_in_{name}": fan(ramp, rim, 7), f"small_{name}": small(ramp, rim), f"blossoms_{name}": foliage(ramp), f"cup_{name}": _picture(_cup_skin(ramp)),
                f"lamp_{name}": _picture(_lamp("crystal" if name == "blue" else ramp))}
    shown = {picture for p in PLANTS for m in models(p).values() for picture in m["textures"].values()}
    out = {name: rows for name, rows in out.items() if f"{NS}:block/fae_flora_{name}" in shown}
    return {f"fae_flora_{name}": rows for name, rows in out.items()}


# --- Boxes ---------------------------------------------------------------------------------------------

TURN = {"north": "east", "east": "south", "south": "west", "west": "north", "up": "up", "down": "down"}
SHINES = {"heart", "lamp", "gem", "seed"}
COLOURED = {"petals", "petals_in", "small", "blossoms", "cup", "lamp"}   # pictures that every colour has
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


def _sheet(b: Sheet) -> tuple[Json, set[str]]:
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
    element: Json = {"from": lo, "to": hi, "faces": out, "shade": False}   # as with the flowers of the game, which would otherwise darken leaning petals
    if turn["angle"]:
        element["rotation"] = turn | {"origin": pivot}
    for end in ("from", "to"):
        element[end] = [rounded(c, 4) for c in element[end]]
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
        (x0, x1), (y0, y1), (z0, z1) = inside(x0, x1), inside(y0, y1), inside(z0, z1)
        return {"up": [x0, z0, x1, z1], "down": [x0, 16 - z1, x1, 16 - z0], "north": [16 - x1, 16 - y1, 16 - x0, 16 - y0], "south": [x0, 16 - y1, x1, 16 - y0],
                "west": [z0, 16 - y1, z1, 16 - y0], "east": [16 - z1, 16 - y1, 16 - z0, 16 - y0]}[side], 0
    if b.way == "up":
        first, last = b.tip - b.hi[1], b.tip - b.lo[1]
        if last > 16:   # a long stem starts over
            first, last = max(0, first - (last - 16)), 16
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
    """What of a box lies in the block that starts at height `low`, seen from there; the upper block of two also draws what stands out above it."""
    y0, y1 = max(b.lo[1], low) - low, min(b.hi[1], low + (32 if low else 16)) - low
    return None if y0 >= y1 else Box((b.lo[0], y0, b.lo[2]), (b.hi[0], y1, b.hi[2]), b.skin, b.tip - low * (b.way == "up"), b.way)


def model(parts: list[Part], low: float | None = None, colour: str = "pearl") -> Json:
    """The game's model of the parts with petals of a colour, or of the one block of them that starts at height `low`; without it nothing is cut."""
    elements, skins, boxes = [], {}, [b for b in parts if isinstance(b, Box)]
    picture = lambda skin: f"{NS}:block/fae_flora_{skin}" + (f"_{colour}" if skin in COLOURED else "")
    for b in parts:
        if isinstance(b, Sheet):
            if low is None or low <= b.at[1] < low + 16:
                element, used = _sheet(b._replace(at=(b.at[0], b.at[1] - (low or 0), b.at[2])))
                elements.append(element)
                skins |= {skin: picture(skin) for skin in sorted(used)}
            continue
        part = b if low is None else _cut(b, low)
        if part is None:
            continue
        faces = {}
        for side in SIDES:
            if _hidden(b, side, boxes) or low is not None and (side == "up" and b.hi[1] > low + 16 or side == "down" and b.lo[1] < low):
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


def _skirt(out: float = 1.5, long: float = 9) -> list[Part]:
    """Leaves at the foot that reach the edge of the block, so that rows close."""
    return sheets((8, 0, 8), out, 14, long, ("leaves", 1, 0), lies=True, lean=22.5)


def _hung(half: float, top: float, long: float, wide: float = 16, turns: tuple[int, ...] = (0, 1, 2, 3), skin: str = "drape") -> list[Part]:
    """Strands that trail straight down from an edge; every side shows another part of the picture."""
    return [Sheet((8, top - long, 8), half, wide, long, (skin, (16 - wide) * (k % 2), 0), (skin, (16 - wide) * (k % 2), 0), quarter=k) for k in turns]


def _cup(x: float, z: float, y: float) -> list[Part]:
    return [*sheets((x, y, z), 1.2, 8, 8, ("small", 0, 0), ("small", 8, 0), lean=22.5), up((x - 0.8, x + 0.8), (y + 1, y + 4.6), (z - 0.8, z + 0.8), "heart")]


def low() -> list[Part]:
    """Three cups over a rosette: four leaves rise to the sides, four lie to the corners."""
    lying = Sheet((8, 0.6, 8), -8, 16, 16, ("cross", 0, 0), ("cross", 0, 0), lies=True)
    return [lying, *sheets((8, 0.4, 8), 0, 14, 11, ("leaves", 1, 0), lies=True, lean=22.5), *_cup(4.5, 10.5, 1), *_cup(11.8, 10.8, 2), *_cup(8, 4.4, 4), *sheets((8, 0.2, 8), 3.4, 12, 7, ("leaves", 2, 0), diagonal=True)]


def _stalk(top: float) -> list[Part]:
    """A straight stem in two crossed sheets of long leaves."""
    blades = ("blades", 0, 0)
    return [up((7, 9), (0, top), (7, 9), "stem"), *(Sheet((8, 0, 8), 0, 16, 16, blades, blades, quarter=k) for k in (0, 1))]


def tall() -> list[Part]:
    return [*_skirt(), *_stalk(18), *sheets((8, 17, 8), 1.5, 6, 6, ("leaves", 5, 0), lean=45), up((5, 11), (18, 19), (5, 11), "gold"),
            *_petals((8, 18, 8), 2.6, 13, lean=22.5), *_petals((8, 18, 8), 3.4, 9, 6, diagonal=True), up((7, 9), (19, 27), (7, 9), "heart")]


def queen() -> list[Part]:
    """Calmer than the others: broad petals in two even rings, the inner one closer and more upright, and a collar of gold."""
    return [*_skirt(), *_stalk(17), up((6, 10), (15, 16), (6, 10), "gold"), *sheets((8, 16, 8), 1.5, 6, 6, ("leaves", 5, 0), lean=45), up((5, 11), (18, 19), (5, 11), "gold"),
            *_petals((8, 18, 8), 3, 13, 12, lean=22.5), *_petals((8, 18, 8), 3.6, 11, 6, diagonal=True), up((7, 9), (19, 27), (7, 9), "heart")]


def lily(form: str) -> list[Part]:
    leaf = lambda skin: Sheet((8, 0.4, 8), -8, 16, 16, (skin, 0, 0), (skin, 0, 0), lies=True)
    young = Sheet((13.4, 0.2, 12.8), -5.6, 11.2, 11.2, ("pad_small", 2.4, 2.4), ("pad_small", 2.4, 2.4), lies=True)   # a second leaf beside the old one
    if form == "pad":
        return [leaf("pad"), young]
    if form == "bud":
        return [leaf("pad_small"), young, up((7, 9), (0, 7), (7, 9), "stem"), *sheets((8, 6, 8), 3.1, 6, 6, ("leaves", 5, 0)), up((5.5, 10.5), (5, 6), (5.5, 10.5), "stem"),
                *sheets((8, 6, 8), 3, 4, 9, ("petals", 3, 0), lean=-22.5), *sheets((8, 6, 8), 2.4, 4, 7, ("petals", 3, 0), diagonal=True)]
    return [leaf("pad"), young, *_petals((8, 0.8, 8), 1, 9, lies=True, lean=22.5), *_petals((8, 0.8, 8), 2.4, 9, 12, lean=45), *_petals((8, 0.8, 8), 2.8, 6, 6, diagonal=True), up((7, 9), (0.5, 7), (7, 9), "heart")]


def _star(x: float, y: float) -> list[Part]:
    """An open flower on the wall behind it, to the south."""
    return [Sheet((x, y - 4, 13.8), 0, 8, 8, ("small", 0, 8), ("small", 0, 8)), up((x - 1, x + 1), (y - 1, y + 1), (13, 14.4), "heart")]


def turned_out(b: Part) -> Part:
    """Nearer to who looks at the wall."""
    return b._replace(at=(*b.at[:2], b.at[2] - 0.8)) if isinstance(b, Sheet) else b._replace(lo=(*b.lo[:2], b.lo[2] - 0.8), hi=(*b.hi[:2], b.hi[2] - 0.8))


def climber(top: bool) -> list[Part]:
    """Grows on the south side of its space, on the wall behind: a full coat of leaves, strands before it, and the flowers before both."""
    high = 12 if top else 16
    coat = [Sheet((8, 0, 15.8), 0, 16, high, ("vines", 0, 0), ("vines", 0, 0)), Sheet((8, 0, 14.9), 0, 16, high, ("strands", 0, 16 - high), ("strands", 0, 16 - high))]
    flowers = _star(8, 11) if top else [*_star(4, 4), *_star(12, 12)]
    return [up((7, 9), (0, high), (15, 16), "stem"), *coat, Sheet((8, 0, 15.2), 0, 16, 16, ("climb", 0, 0), ("climb", 0, 0)), *(turned_out(b) for b in flowers)]


def lantern(tip: bool) -> list[Part]:
    if not tip:
        return [up((7, 9), (0, 16), (7, 9), "stem"), *(Sheet((8, 0, 8), 0, 16, 16, ("twigs", 0, 0), ("twigs", 0, 0), quarter=k) for k in (0, 1))]
    return [up((7, 9), (12, 16), (7, 9), "stem"), up((6, 10), (11, 12), (6, 10), "gold"), up((5, 11), (10, 11), (5, 11), "gold"),
            up((4, 12), (4, 10), (4, 12), "lamp"), up((5, 11), (2, 4), (5, 11), "lamp", 10), up((7, 9), (0, 2), (7, 9), "lamp", 10)]


def _wood(x: tuple[float, float], y: tuple[float, float], z: tuple[float, float], skin: str = "bark") -> Box:
    return Box((x[0], y[0], z[0]), (x[1], y[1], z[1]), skin, 0, "all")


def bough(part: str) -> list[Part]:
    """Pieces of a trunk that grows thinner upwards. It bends once, to the east: the middle piece leads from the foot over to the thin one.

    `arm` reaches north and rises, `arm_high` half a block further up; the crown beside it carries it on. `roots` spread on the ground.
    """
    arm = [_wood((6.1, 9.9), (0, 4), (2.9, 9)), _wood((6.5, 9.5), (2, 6), (0, 3))]
    return {"thick": [_wood((4, 12), (0, 7), (4, 12)), _wood((4.5, 12), (7, 16), (4.5, 11.5))],
            "middle": [_wood((5, 12), (0, 5), (4.5, 11)), _wood((6, 12.5), (5, 11), (5, 11)), _wood((7.5, 13), (11, 16), (5.5, 10.5))], "thin": [_wood((8.5, 12.5), (0, 16), (6, 10))],
            "arm": arm, "arm_high": raised(arm, 8), "roots": ring(_wood((5, 11), (0, 3), (2, 4)), _wood((6, 10), (0, 1.5), (-1, 2)))}[part]


def raised(parts: list[Part], by: float) -> list[Part]:
    lift = lambda p: (p[0], p[1] + by, p[2])
    return [b._replace(at=lift(b.at)) if isinstance(b, Sheet) else b._replace(lo=lift(b.lo), hi=lift(b.hi), tip=b.tip + by * (b.way == "up")) for b in parts]


def _blossom(x: float, y: float, z: float) -> list[Part]:
    """An open blossom lying on the leaves, with its heart."""
    look = ("small", 9, 9)
    return [Sheet((x, y + 0.5, z), -2.5, 5, 5, look, look, lies=True), up((x - 0.5, x + 0.5), (y, y + 1.5), (z - 0.5, z + 0.5), "heart")]


def _rim_blossom(out: float, y: float, along: float, quarter: int) -> list[Part]:
    """A blossom on the edge of a crown, looking outwards; `along` moves it sideways."""
    look = ("small", 9, 9)
    heart = up((7.5 + along, 8.5 + along), (y + 2, y + 3), (8 - out - 1.5, 8 - out), "heart")
    return [Sheet((8 + along, y, 8), out + 0.5, 5, 5, look, look), heart] if quarter == 0 else [turned(b, quarter) for b in _rim_blossom(out, y, along, 0)]


def _heap(x: tuple[float, float], h: tuple[float, float], z: tuple[float, float], skin: str = "foliage", by: float = 1.5) -> list[Part]:
    """A heap of leaves without sharp corners: a broad low box with a narrower, higher one through it."""
    return [_wood(x, (h[0] + by, h[1] - by), z, skin), _wood((x[0] + by, x[1] - by), h, (z[0] + by, z[1] - by), skin)]


SHIFT, SHIFTS_ASIDE, SHIFTS_UP = 0.0625, (0, 1, 2, 3, 4, 5, 6, 7), (0, 4, 7, 5, 2, 6, 1, 3)   # pixels, and steps for each class of places; the same in `CrownModel.java`
SHIFT_ALL = 0.2   # of a step more for all, because the wood in a crown stays on the grid; it keeps boxes and sheets of leaves equally far from it


def crown(size: str, place: str = "") -> list[Part]:
    """A cloud of leaves: uneven heaps that lie into each other and reach far over the block, so that neighbouring crowns close into one.

    All upright and level parts lie on a grid of half pixels: the mod draws the leaves of each crown up to eight steps of `SHIFT` off their place, so that those of neighbours never share a plane.

    It hangs in the middle of its block, `raised` half a block higher, or sits on the trunk below it. The game turns each one by its place, so no two neighbours look alike.
    """
    lie = lambda x, y, z: _blossom(x, y, z)
    edge = lambda out, y, along, k: turned(Sheet((8 + along, y, 8), out, 16, 7, ("spray", 0, 0), ("spray", 0, 0), lean=45), k)
    if size == "large":
        parts = [_wood((-0.5, 15.5), (4, 12), (0, 15.5), "bush"),   # dark and dense inside, so that nobody looks through the gaps
                 *_heap((-2.5, 13), (1.5, 10.5), (-1, 14.5), "blossoms"), *_heap((4, 20), (4.5, 13), (3.5, 18)), *_heap((-1.5, 12), (5, 15), (4.5, 20.5), "blossoms"), *_heap((3, 17.5), (2, 12.5), (-4, 9), "blossoms"),
                 *_heap((3.5, 15), (10, 17.5), (1.5, 13), "blossoms"), *_heap((6.5, 12), (15, 19.5), (5, 10.5), by=1),
                 edge(11, 4, 1, 0), edge(12, 6, -2, 1), edge(12, 5, 2, 2), edge(11, 3, -1, 3),
                 *lie(4.5, 17.5, 9.5), *lie(12.5, 13.5, 15), *lie(1, 15, 16.5), *_rim_blossom(12.5, 6, 3, 0), *_rim_blossom(12, 8, -3, 1), *_rim_blossom(12.5, 9, -4, 2), *_rim_blossom(11, 5, 2, 3)]
    else:
        parts = [_wood((2.5, 14.5), (3.5, 13), (2.5, 14), "bush"), *_heap((-0.5, 11), (3, 11), (0.5, 13), "blossoms"), *_heap((5.5, 16.5), (5, 11.5), (3.5, 15), "blossoms"), *_heap((2, 13.5), (4, 13.5), (-1.5, 9)), *_heap((4.5, 12.5), (10, 16), (4, 11.5), "blossoms"),
                 edge(9, 4, 1, 0), edge(8, 5, 0, 1), edge(8, 4, -1, 2), edge(9, 5, 1, 3), *lie(9, 16, 7.5), *lie(13.5, 12.5, 13), *_rim_blossom(9.5, 6, 2, 0), *_rim_blossom(9, 6, -1, 3)]
    half = 11 if size == "large" else 8   # tips hang from the lower edge
    parts += [b for k in range(4) for b in _hung(half - k % 2, 5 + k % 3, (11, 9, 13, 10)[k], turns=(k,))]
    return raised(parts, {"": 0, "raised": 8, "seated": -4}[place])


def carried(high: bool = False) -> list[Part]:
    """The end of an arm that comes from the trunk to the north, rises and forks inside the leaves."""
    return raised([_wood((6.5, 9.5), (3, 6), (0, 5)), _wood((5.5, 7.5), (4, 9), (4, 6.5)), _wood((8.5, 10.5), (5, 11), (3.5, 6))], 8 * high)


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


def bell() -> list[Part]:
    """A slim stem that steps over at the top and carries four hanging bells, each with a rim of light under its lip that shows from above too."""
    def hung(x: float, y: float, z: float, wide: float) -> list[Part]:
        cap, body, lip = wide * 0.55, wide * 0.8, wide
        square = lambda r: ((x - r, x + r), (z - r, z + r))
        (cx, cz), (bx, bz), (lx, lz) = square(cap), square(body), square(lip)
        return [*([up(cx, (y - 1, y), cz, "cup", y + 2)] if wide > 2.5 else []), up(bx, (y - 4, y - 1), bz, "cup", y), up(lx, (y - 5, y - 4), lz, "cup"), up((x - lip - 0.4, x + lip + 0.4), (y - 5.5, y - 5), (z - lip - 0.4, z + lip + 0.4), "heart")]
    blades, thin, drop = ("blades", 2, 6), (7.4, 8.6), (7.5, 8.5)   # what hangs is a hair thinner than what it hangs from
    return [up((5, 7), (0, 20), (7, 9), "stem"), up((6, 9), (20, 21.5), (7.2, 8.8), "stem"), up((8, 13), (21, 22.4), (7.3, 8.7), "stem"), up((12.5, 13.5), (17, 21.5), drop, "stem"),
            up((2, 5), (16.5, 17.7), thin, "stem"), up((1.5, 2.5), (13.4, 17), drop, "stem"), up((7, 9.4), (15.5, 16.7), thin, "stem"), up((8.7, 9.7), (11.4, 16), drop, "stem"),
            *(Sheet((6, 0, 8), 0, 12, 10, blades, blades, quarter=k) for k in (0, 1)), *hung(13, 17, 8, 2.8), *hung(2, 14.5, 8, 2.1), *hung(9.2, 12.5, 8, 2.1), *_skirt(1, 8)]


def spire() -> list[Part]:
    """A straight stalk two blocks high, set with open stars that turn from side to side and end in a bud."""
    star, stars = ("small", 0, 8), []
    for k, (y, long) in enumerate(((6, 0), (9.5, 2), (13, 1), (16.5, 3), (20, 0), (23, 2))):
        stars += [Sheet((8, y - 3, 8), 1.6, 8, 8, star, star, lean=22.5, quarter=long), turned(Box((7.3, y + 0.4, 3.9), (8.7, y + 1.8, 5.2), "heart", y + 2), long)]
    blades = ("blades", 0, 0)
    return [up((7, 9), (0, 26), (7, 9), "stem"), *(Sheet((8, 0, 8), 0, 16, 16, blades, blades, quarter=k) for k in (0, 1)), *stars, *_skirt(1, 9),
            up((6.4, 9.6), (25, 27), (6.4, 9.6), "stem"), up((6.7, 9.3), (27, 29), (6.7, 9.3), "cup", 31), up((7.4, 8.6), (29, 31), (7.4, 8.6), "cup")]


def fern() -> list[Part]:
    """Fans of slim frosted blades, no flower."""
    blade = ("fronds", 0, 0)
    return [*(Sheet((8, 0, 8), 0, 16, 15, blade, blade, quarter=k) for k in (0, 1)), *sheets((8, 0, 8), 0.8, 16, 14, blade, lean=45), *sheets((8, 0, 8), 1.2, 6, 13, ("fronds", 5, 0), diagonal=True), *sheets((8, 0, 8), 0.4, 16, 13, blade, lies=True, lean=22.5)]


def mat() -> list[Part]:
    """Moss in cushions, with small white stars."""
    hearts = [up((x + 0.1, x + 0.9), (y, y + 0.3), (z + 0.1, z + 0.9), "heart") for z, x, y in ((3, 4, 1), (5.4, 12, 2.5), (11, 6, 2.1), (13, 14, 1), (14, 2, 1))]
    heap = lambda x, h, z: Box((x[0], 0.5, z[0]), (x[1], h, z[1]), "mat", 0, "all")
    tufts = [Sheet((4.5, 0.9, 3.6), 0, 5, 3, ("tuft", 3, 0), ("tuft", 3, 0), quarter=k) for k in (0, 1)]
    return [Box((0, 0, 0), (16, 1, 16), "mat", 0, "all"), heap((1.2, 7.4), 2.1, (6.4, 13)), heap((8.6, 14.8), 2.5, (1, 6.6)), heap((9.4, 14), 1.8, (8.4, 14.6)), *hearts, *tufts]


def reed(more: float = 0) -> list[Part]:
    """A bundle of straight stalks two blocks high; five of them carry a seed of light. With its foot in water it grows `more`."""
    stalks = ((7.2, 7.4, 30, True), (4.6, 6, 25, True), (10.6, 5.4, 26, True), (9.4, 10.6, 23, True), (5.6, 10.2, 21, True), (3, 9, 16, False), (12.6, 8.8, 17, False), (8.2, 3.6, 18, False), (7.6, 12.8, 14, False))
    out: list[Part] = []
    for x, z, high, seed in stalks:
        high += more
        out.append(up((x, x + 1.4), (0, high), (z, z + 1.4), "stem"))
        if seed:
            out += [up((x - 0.1, x + 1.5), (high, high + 1), (z - 0.1, z + 1.5), "cup"), up((x + 0.2, x + 1.2), (high + 1, high + 2), (z + 0.2, z + 1.2), "heart")]
    return out


def orb() -> list[Part]:
    """A bush clipped to a ball: heaps of leaves over a dark middle, tufts that round its corners off, and a blossom on every side."""
    leaf = lambda x, y, z: _wood(x, y, z, "bush")
    heap = lambda x, y, z: _wood(x, y, z, "foliage")
    body = [leaf((2.4, 13.6), (2.4, 13.6), (2.4, 13.6)), heap((4, 12), (0, 16), (4, 12)), heap((0, 16), (4.1, 11.9), (4.1, 11.9)), heap((4.1, 11.9), (4, 12), (0, 16)), heap((1, 15), (3, 13), (3.1, 12.9)), heap((3.1, 12.9), (3.1, 12.9), (1, 15)), heap((3, 13), (1, 15), (3, 13))]
    body += sheets((8, 4, 8), 6.6, 9, 7, ("spray", 3, 0), diagonal=True) + sheets((8, 9.6, 8), 5.2, 9, 7, ("spray", 6, 0), diagonal=True) + sheets((8, 0, 8), 4.6, 12, 6, ("spray", 1, 0), lean=45)
    return [*body, *(b for k in range(4) for b in _rim_blossom(8, (5.5, 4.4, 6.4, 5)[k], (1, -1, 1.4, -0.6)[k], k)), *_blossom(8.4, 16, 7.6),
            *(b for k in range(4) for b in _rim_blossom(6, (10, 0.6, 9.8, 1.3)[k], (-3.4, 3.4, 3.2, -3.2)[k], k))]


def night(step: int) -> list[Part]:
    """Closed by day, open by night, in four steps: the dark outer sides fold away from the pale blue inner ones."""
    leaves = [*sheets((8, 0, 8), 1.5, 6, 9, ("leaves", 5, 0), lean=45), *(sheets((8, 0, 8), 2.6, 4, 8, ("leaves", 6, 0), diagonal=True) if step < 3 else []), up((7, 9), (0, 5), (7, 9), "stem")]   # the wide open petals hide the inner leaves
    ring_of = lambda out, wide, long, outer="dusk", **more: sheets((8, 4.5, 8), out, wide, long, (f"petals_{outer}", 8 - wide / 2, 0), ("petals_in_blue", 8 - wide / 2, 0), **more)
    if step == 0:
        return [*leaves, *sheets((8, 3, 8), 4.6, 6, 12, ("petals_dusk", 2, 0), ("petals_in_blue", 2, 0), lean=-22.5), *sheets((8, 3, 8), 3.2, 4, 12, ("petals_dusk", 3, 0), diagonal=True)]
    if step == 1:
        return [*leaves, *ring_of(3, 10, 12), *ring_of(3.6, 6, 11, diagonal=True)]
    heart = up((7, 9), (5, 8.5 + step / 2), (7, 9), "heart")
    if step == 2:
        return [*leaves, *ring_of(2.6, 14, 12, lean=22.5), *ring_of(3.4, 8, 11, "blue", diagonal=True), heart]
    return [*leaves, *ring_of(2, 14, 12, "lilac", lean=45), *ring_of(2.4, 14, 11, "blue", lean=22.5), *ring_of(4, 10, 9, "blue", diagonal=True), heart]


CLOSER = 5.6   # how far what hangs moves in to a railing; with it, it ends just short of the sides of a wall, five pixels in


def garland(close: bool) -> list[Part]:
    """Hangs on the south side of its space; `close` reaches back to a thin railing in the middle of the next one."""
    z = 15.2 + CLOSER * close
    look, stars = ("swag", 0, 0), []
    for x, y, skin in ((3, 10.4, "small_rose"), (8, 7.4, "small_pearl"), (13, 10.4, "small_rose")):
        stars += [Sheet((x, y - 2.5, z - 0.7), 0, 5, 5, (skin, 9, 9), (skin, 9, 9)), up((x - 0.5, x + 0.5), (y - 0.5, y + 0.5), (z - 1.3, z - 0.5), "heart")]
    return [Sheet((8, 0, z), 0, 16, 16, look, look), *stars]


def showpiece() -> list[Part]:
    """The largest flower: sword leaves and three wide rings of petals in pearl, rose and blue."""
    leaf, blades = ("leaves", 5, 0), ("blades", 0, 0)
    ring_of = lambda y, out, wide, long, c, **more: sheets((8, y, 8), out, wide, long, (f"petals_{c}", 8 - wide / 2, 0), (f"petals_in_{c}", 8 - wide / 2, 0), **more)
    return [up((6.5, 9.5), (0, 18.5), (6.5, 9.5), "stem"), *(Sheet((8, 0, 8), 0, 16, 16, blades, blades, quarter=k) for k in (0, 1)), *sheets((8, 0, 8), 2, 6, 14, leaf, lean=22.5), up((5, 11), (18, 19), (5, 11), "gold"),
            *ring_of(18, 3, 14, 13, "blue", lean=45), *ring_of(18.5, 4, 14, 13, "rose", diagonal=True), *ring_of(18.6, 2.8, 14, 12, "pearl", lean=22.5), up((7, 9), (19, 27), (7, 9), "heart")]


# --- Shapes: every model of a plant, by the end of its name -------------------------------------------

SHAPES: dict[str, Callable[[], dict[str, tuple[list[Part], float | None]]]] = {
    "low": lambda: {"": (low(), None)},
    "tall": lambda: {"_lower": (tall(), 0), "_upper": (tall(), 16)},
    "queen": lambda: {"_lower": (queen(), 0), "_upper": (queen(), 16)},
    "lily": lambda: {f"_{form}": (lily(form), None) for form in ("bloom", "bud", "pad")},
    "climber": lambda: {"": (climber(False), None), "_top": (climber(True), None)},
    "lantern": lambda: {"": (lantern(True), None), "_strand": (lantern(False), None)},
    "bark": lambda: {"": ([Box((0, 0, 0), (16, 16, 16), "bark", 0, "all")], None)},
    "bough": lambda: {f"_{part}": (bough(part), None) for part in ("thick", "middle", "thin", "arm", "arm_high", "roots")},
    "tier": lambda: {f"_{size}{place and '_' + place}": (crown(size, place), None) for size in ("large", "small") for place in ("", "raised", "seated")} | {"_arm": (carried(), None), "_arm_high": (carried(True), None)},
    "bell": lambda: {"": (bell(), None)},
    "spire": lambda: {"_lower": (spire(), 0), "_upper": (spire(), 16)},
    "fan": lambda: {"": (fern(), None)},
    "mat": lambda: {"": (mat(), None)},
    "reed": lambda: {"_lower": (reed(), 0), "_upper": (reed(), 16), "_lower_wet": (reed(6), 0), "_upper_wet": (reed(6), 16)},
    "orb": lambda: {"": (orb(), None)},
    "night": lambda: {f"_{step}": (night(step), None) for step in range(4)},
    "garland": lambda: {"": (garland(False), None), "_close": (garland(True), None)},
    "hedge": lambda: {"": ([Box((0, 0, 0), (16, 16, 16), "hedge", 0, "all")], None), "_foot": ([Box((0, 0, 0), (16, 2, 16), "hedge_foot", 0, "all"), Box((0, 2, 0), (16, 16, 16), "hedge", 0, "all")], None)},
    "showpiece": lambda: {"_lower": (showpiece(), 0), "_upper": (showpiece(), 16)},
    "crystal": lambda: {"_bud": (crystal(0), None), "_growing": (crystal(1), None), "_ripe_lower": (crystal(2), 0), "_ripe_upper": (crystal(2), 16)},
}


def models(plant: Plant) -> dict[str, Json]:
    return {plant.id + end: model(parts, start, plant.colour or "pearl") for end, (parts, start) in SHAPES[plant.shape]().items()}


# --- States, drops, recipes and names ------------------------------------------------------------------

EAST = {"east": 0, "south": 90, "west": 180, "north": 270}    # quarter turns of a model that looks east
NORTH = {"north": 0, "east": 90, "south": 180, "west": 270}   # and of one that looks north


def _block(name: str) -> str:
    return f"{NS}:block/{name}"


def _use(name: str, y: int = 0) -> Json:
    return {"model": _block(name)} | ({"y": y} if y else {})


def _halves(p: Plant) -> Json:
    return {"variants": {f"half={half}": _use(f"{p.id}_{half}") for half in ("lower", "upper")}}


def _reed_state(p: Plant) -> Json:
    """The foot knows of the water itself, the head is told."""
    return {"variants": {f"half={half},{knows}={wet}": _use(f"{p.id}_{half}" + "_wet" * (wet == "true")) for half, knows in (("lower", "waterlogged"), ("upper", "wet")) for wet in ("false", "true")}}


def _bough_state(p: Plant) -> Json:
    parts = [{"when": {"girth": "thick"}, "apply": _use(f"{p.id}_thick")}]
    parts += [{"when": {"girth": girth, "facing": way}, "apply": _use(f"{p.id}_{girth}", y)} for girth in ("middle", "thin") for way, y in EAST.items()]
    parts += [{"when": {way: arm}, "apply": _use(f"{p.id}_arm" + "_high" * (arm == "high"), y)} for way, y in NORTH.items() for arm in ("low", "high")]
    return {"multipart": [*parts, {"when": {"roots": "true"}, "apply": _use(f"{p.id}_roots")}]}


def _tier_state(p: Plant) -> Json:
    turned_by_place = lambda name: [_use(name, y) for y in (0, 90, 180, 270)]   # the game picks one
    parts = [{"when": {"size": size, "place": place}, "apply": turned_by_place(f"{p.id}_{size}" + ("" if place == "hanging" else f"_{place}"))} for size in ("large", "small") for place in ("hanging", "raised", "seated")]
    return {"multipart": parts + [{"when": {"place": place, way: "true"}, "apply": _use(f"{p.id}_arm" + "_high" * (place == "raised"), y)} for place in ("hanging", "raised") for way, y in NORTH.items()]}


def _any_way(p: Plant) -> Json:
    """One of four turns, picked by the game for each place."""
    return {"variants": {"": [_use(p.id, y) for y in (0, 90, 180, 270)]}}


BLOCKSTATES: dict[str, Callable[[Plant], Json]] = {
    "bell": _any_way,
    "fan": _any_way,
    "mat": _any_way,
    "orb": _any_way,
    "spire": _halves,
    "showpiece": _halves,
    "reed": _reed_state,
    "night": lambda p: {"variants": {f"open={step}": _use(f"{p.id}_{step}") for step in range(4)}},
    "garland": lambda p: {"variants": {f"close={str(close).lower()},facing={way}": _use(p.id + "_close" * close, y) for way, y in NORTH.items() for close in (False, True)}},
    "hedge": lambda p: {"variants": {"foot=false": _use(p.id), "foot=true": _use(f"{p.id}_foot")}},
    "low": lambda p: {"variants": {"": _use(p.id)}},
    "tall": _halves,
    "queen": _halves,
    "lily": lambda p: {"variants": {f"form={form}": _use(f"{p.id}_{form}") for form in ("bloom", "bud", "pad")}},
    "climber": lambda p: {"variants": {f"facing={way},top={str(top).lower()}": _use(p.id + "_top" * top, y) for way, y in NORTH.items() for top in (False, True)}},
    "lantern": lambda p: {"variants": {"tip=true": _use(p.id), "tip=false": _use(f"{p.id}_strand")}},
    "bark": lambda p: {"variants": {"axis=y": _use(p.id), "axis=x": {"model": _block(p.id), "x": 90, "y": 90}, "axis=z": {"model": _block(p.id), "x": 90}}},
    "bough": _bough_state,
    "tier": _tier_state,
    "crystal": lambda p: {"variants": {f"age={age},half={half}": _use(p.id + (("_bud", "_growing")[age] if age < 2 else f"_ripe_{half}")) for age in range(3) for half in ("lower", "upper")}},
}
# What the item shows: the parts of a plant, and how large, so that all of it is in the picture.
ICONS: dict[str, tuple[Callable[[], list[Part]], float]] = {
    "low": (low, 0.8), "tall": (tall, 0.52), "queen": (queen, 0.52), "lily": (lambda: lily("bloom"), 0.7), "climber": (lambda: climber(False), 0.75), "lantern": (lambda: lantern(True), 0.8),
    "bough": (lambda: [*bough("thick"), *bough("roots")], 0.62), "tier": (lambda: crown("large"), 0.5), "crystal": (lambda: crystal(2), 0.52),
    "bell": (bell, 0.65), "spire": (spire, 0.52), "fan": (fern, 0.75), "mat": (mat, 0.7), "reed": (reed, 0.55), "orb": (orb, 0.68), "night": (lambda: night(2), 0.75), "garland": (lambda: garland(False), 0.95), "showpiece": (showpiece, 0.5),
}


def _icon(p: Plant) -> Json:
    if p.shape not in ICONS:
        return {"parent": _block(p.id)}
    parts, size = ICONS[p.shape]
    out = model(parts(), None, p.colour or "pearl")
    heights = [e[end][1] for e in out["elements"] for end in ("from", "to")]
    sink = round((8 - (min(heights) + max(heights)) / 2) * size, 2)
    wall = p.shape in ("climber", "garland")
    return out | {"display": {"gui": {"rotation": [0, 180, 0] if wall else [25, 45, 0], "translation": [0, sink, 0], "scale": [size] * 3}, "ground": {"translation": [0, 2, 0], "scale": [0.3] * 3},
                              "fixed": {"translation": [0, sink, 0], "scale": [size] * 3}, "thirdperson_righthand": {"rotation": [75, 45, 0], "translation": [0, 2.5, 0], "scale": [0.375] * 3},
                              "firstperson_righthand": {"rotation": [0, 45, 0], "translation": [0, 1, 0], "scale": [0.35] * 3}, "firstperson_lefthand": {"rotation": [0, 225, 0], "translation": [0, 1, 0], "scale": [0.35] * 3}}}


TWO_HIGH = ("tall", "queen", "spire", "showpiece", "reed")


def _drops(p: Plant) -> Json:
    """Each gives itself back; of two halves the lower one does. A ripe crystal is the upper half of its plant and gives a bud of its own."""
    pool: Json = {"rolls": 1.0, "bonus_rolls": 0.0, "entries": [{"type": "minecraft:item", "name": f"{NS}:{p.id}"}], "conditions": [{"condition": "minecraft:survives_explosion"}]}
    if p.shape in TWO_HIGH:
        pool["conditions"].append({"condition": "minecraft:block_state_property", "block": f"{NS}:{p.id}", "properties": {"half": "lower"}})
    return {"type": "minecraft:block", "pools": [pool], "random_sequence": f"{NS}:blocks/{p.id}"}


def _shapeless(made_of: tuple[str, ...], result: str, count: int, category: str) -> Json:
    full = lambda i: i if ":" in i else f"minecraft:{i}"
    return {"type": "minecraft:crafting_shapeless", "category": category, "ingredients": [{"item": full(i)} for i in made_of], "result": {"id": full(result), "count": count}}


FLOWERS = {"low": 1, "tall": 2, "queen": 2, "lily": 1, "climber": 1, "bell": 1, "spire": 2, "night": 1}   # shapes whose petals give dye, and how much
DATA = f"data/{NS}/fae_flora.json"


def files() -> dict[str, Json]:
    """Every file written whole, by its path under src/main/resources."""
    out: dict[str, Json] = {}
    for p in PLANTS:
        out[f"assets/{NS}/blockstates/{p.id}.json"] = BLOCKSTATES[p.shape](p)
        out |= {f"assets/{NS}/models/block/{name}.json": m for name, m in models(p).items()}
        out[f"assets/{NS}/models/item/{p.id}.json"] = _icon(p)
        out[f"data/{NS}/loot_table/blocks/{p.id}.json"] = _drops(p)
        if p.made_of:
            out[f"data/{NS}/recipe/{p.id}.json"] = _shapeless(p.made_of, f"{NS}:{p.id}", p.makes, "building")
        if p.shape in FLOWERS:
            dye = COLOURS[p.colour][2]   # what was dyed gives no more than the one dye it took
            out[f"data/{NS}/recipe/{dye}_dye_from_{p.id}.json"] = _shapeless((f"{NS}:{p.id}",), f"{dye}_dye", 1 if any(i.endswith("_dye") for i in p.made_of) else FLOWERS[p.shape], "misc") | {"group": f"{dye}_dye"}
    out |= {f"data/{NS}/tags/block/{tag}.json": {"values": [{"id": b if ":" in b else f"{NS}:{b}", "required": False} for b in blocks]} for tag, blocks in GROUNDS.items()}
    out[DATA] = {"plants": [{"id": p.id, "shape": p.shape, "light": p.light, "stands": p.stands, "grows": p.grows} for p in PLANTS]}
    return out


def tags() -> dict[str, list[str]]:
    """Members to add to tags of the game; whatever else is in those files stays."""
    of = lambda *shapes: [f"{NS}:{p.id}" for p in PLANTS if p.shape in shapes]
    out = {f"{kind}/{tag}": of(*shapes) for kind in ("block", "item") for tag, shapes in (("small_flowers", ("low", "bell", "night")), ("tall_flowers", ("tall", "queen", "spire", "showpiece")))}
    out |= {"block/mineable/axe": of("bark", "bough"), "block/mineable/hoe": of("tier", "orb", "hedge")}
    return {f"data/minecraft/tags/{k}.json": v for k, v in out.items()}


def names() -> dict[str, str]:
    return {f"block.{NS}.{p.id}": p.title for p in PLANTS}


# --- Writing -------------------------------------------------------------------------------------------

RESOURCES, RECORD, LANG = Path("mod/src/main/resources"), Path("assets-src/fae_flora.json"), f"assets/{NS}/lang/en_us.json"


def _png(rows: list[list[Pixel]]) -> bytes:
    """A small PNG file, the same bytes on every machine."""
    raw = b"".join(b"\0" + b"".join(bytes(c or (0, 0, 0, 0)) for c in row) for row in rows)
    chunk = lambda kind, data: struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))
    stored = b"\x78\x01\x01" + struct.pack("<HH", len(raw), len(raw) ^ 0xFFFF) + raw + struct.pack(">I", zlib.adler32(raw))   # not packed: packers differ from one library to the next
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", len(rows[0]), len(rows), 8, 6, 0, 0, 0)) + chunk(b"IDAT", stored) + chunk(b"IEND", b"")


def _text(data: Json) -> bytes:
    """Indented as other data here, but each box of a model on a line of its own: they are many, and nobody edits them."""
    if "elements" not in data:
        return (json.dumps(data, indent=2, ensure_ascii=False) + "\n").encode()
    head = json.dumps({k: v for k, v in data.items() if k != "elements"}, indent=2, ensure_ascii=False)
    boxes = ",\n".join("    " + json.dumps(e, ensure_ascii=False) for e in data["elements"])
    return f'{head[:-2]},\n  "elements": [\n{boxes}\n  ]\n}}\n'.encode()


class Owned(NamedTuple):
    """All that one table puts into the mod: whole files, and entries in files shared with others. `record` lists it, so that its own leftovers can be removed."""

    record: Path
    source: str
    files: dict[str, bytes]
    tags: dict[str, list[str]]
    names: dict[str, str]

    def listed(self) -> Json:
        return {"files": sorted(self.files), "tags": self.tags, "names": sorted(self.names)}


def whole(data: dict[str, Json], drawn: dict[str, list[list[Pixel]]]) -> dict[str, bytes]:
    return {rel: _text(d) for rel, d in data.items()} | {f"assets/{NS}/textures/block/{name}.png": _png(rows) for name, rows in drawn.items()}


def owned() -> Owned:
    return Owned(RECORD, "scripts/fae_flora.py", whole(files(), pictures()), tags(), names())


def _read(path: Path) -> Json:
    return json.loads(path.read_text(encoding="utf-8")) if path.is_file() else {}


def _member(value: Any) -> str:
    """Id of a member of a tag, which stands alone or in an object such as `{"id": ..., "required": false}`."""
    return value["id"] if isinstance(value, dict) else value


def write(root: Path, ours: Owned | None = None) -> None:
    """Write the current files and entries, and remove those that an earlier run made and the table no longer has."""
    ours = ours or owned()
    base, before = root / RESOURCES, {"files": [], "tags": {}, "names": []} | _read(root / ours.record)
    new = dict(ours.files)
    for rel in set(before["files"]) - set(new):
        path = (base / rel).resolve()
        if not path.is_relative_to(base.resolve()):
            raise ValueError(f"{ours.record} names a file outside the resources: {rel}")
        path.unlink(missing_ok=True)
    for rel, members in {**{rel: [] for rel in before["tags"]}, **ours.tags}.items():
        found = _read(base / rel) or {"replace": False, "values": []}
        dropped = set(before["tags"].get(rel, [])) - set(members)
        kept = [v for v in found["values"] if not (isinstance(v, str) and v in dropped)]   # an entry that somebody wrote as an object is theirs
        there = {_member(v) for v in kept}
        new[rel] = _text(found | {"values": kept + [m for m in members if m not in there]})
    lang = {k: v for k, v in _read(base / LANG).items() if k not in before["names"] or k in ours.names}
    new[LANG] = _text(lang | ours.names)
    for rel, data in new.items():
        path = base / rel
        if not path.is_file() or path.read_bytes() != data:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(data)
    (root / ours.record).write_bytes(_text(ours.listed()))


def check(root: Path, ours: Owned | None = None) -> list[str]:
    """Differences between the table and the files on disk."""
    ours = ours or owned()
    base, fix = root / RESOURCES, "run `just assets-gen`"
    if _read(root / ours.record) != ours.listed():
        return [f"{ours.record} does not match {ours.source}; {fix}"]
    errors = [f"{rel} differs from the table; {fix}" for rel, data in ours.files.items() if not (base / rel).is_file() or (base / rel).read_bytes() != data]
    errors += [f"{rel} lacks {m}; {fix}" for rel, members in ours.tags.items() for m in members if m not in {_member(v) for v in _read(base / rel).get("values", [])}]
    lang = _read(base / LANG)
    return errors + [f"{LANG} lacks {k}; {fix}" for k, v in ours.names.items() if lang.get(k) != v]
