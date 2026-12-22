"""16x16 tiles of the three empires' building blocks, drawn from code.

Every tile is a grid of ink letters. Inks "a" (joint) to "e" (catch edge) are five flat steps of one base
color, and `settle` moves them until the material averages exactly the color the ships are painted in. Other
letters are accents such as rivet lights, gold lines or glow. No noise, no gradients, no baked shadow: a
block shows its joint, one lit edge and a few deliberate marks, as vanilla blocks do.

Pure standard library, so both the asset generator and Blender can read it.
"""
from __future__ import annotations

from collections.abc import Callable
from typing import NamedTuple

RGB = tuple[float, float, float]
RGBA = tuple[int, int, int, int]
N = 16
STEPS = "abcde"

# Base colors in sRGB. All but the brick, glass and deck colors are the ones the ship models use.
BASE: dict[str, RGB] = {
    "bronze": (0.50, 0.385, 0.245), "bronze_dark": (0.335, 0.25, 0.165), "iron": (0.285, 0.275, 0.29), "iron_dark": (0.17, 0.165, 0.18),
    "hull_stone": (0.265, 0.27, 0.30), "slate": (0.15, 0.255, 0.265), "copper": (0.53, 0.325, 0.245),
    "ceramic": (0.85, 0.835, 0.815), "pale_gold": (0.72, 0.62, 0.38), "vermilion": (0.47, 0.09, 0.11), "dusk": (0.38, 0.40, 0.46),
    "sapphire": (0.17, 0.56, 0.74), "sapphire_off": (0.10, 0.15, 0.25),
    "soot": (0.215, 0.185, 0.18), "deck": (0.335, 0.335, 0.35),
}


class Tile(NamedTuple):
    rows: list[str]
    inks: dict[str, RGBA]
    glow: str = ""   # inks that give light

    def pixels(self) -> list[list[RGBA]]:
        return [[self.inks[k] for k in row] for row in self.rows]


class Grid:
    """Drawing surface in ink letters; x runs right, y runs down, ranges exclude their end."""

    def __init__(self, ink: str = "c") -> None:
        self.g = [[ink] * N for _ in range(N)]

    def box(self, x: tuple[int, int], y: tuple[int, int], ink: str) -> "Grid":
        for j in range(*y):
            for i in range(*x):
                self.g[j % N][i % N] = ink
        return self

    def dots(self, ink: str, *at: tuple[int, int]) -> "Grid":
        for x, y in at:
            self.g[y % N][x % N] = ink
        return self

    def plate(self, x: tuple[int, int], y: tuple[int, int]) -> "Grid":
        """Flat plate: lit along its top and left, joint along its bottom and right."""
        self.box((x[0], x[1] - 1), (y[0], y[0] + 1), "e").box((x[0], x[0] + 1), (y[0], y[1] - 1), "d")
        return self.box((x[1] - 1, x[1]), y, "a").box(x, (y[1] - 1, y[1]), "a")

    def rivets(self, *at: tuple[int, int]) -> "Grid":
        """Lit head with a dark pixel under its right foot."""
        for x, y in at:
            self.dots("e", (x, y)).dots("a", (x + 1, y + 1)).dots("b", (x + 1, y), (x, y + 1))
        return self

    def rows(self) -> list[str]:
        return ["".join(r) for r in self.g]

    def turned(self) -> "Grid":
        self.g = [list(r) for r in zip(*self.g)]
        return self


def rgba(rgb: RGB, alpha: float = 1.0) -> RGBA:
    r, g, b = (round(255 * min(1.0, max(0.0, c))) for c in rgb)
    return r, g, b, round(255 * alpha)


def settle(rows: list[str], base: RGB, steps: tuple[float, ...]) -> dict[str, RGBA]:
    """Five inks around `base`, shadows a little cooler and lights a little warmer, averaging `base` over the tile."""
    lean = (-0.03, -0.015, 0.0, 0.01, 0.02)
    ramp = {k: (base[0] * s * (1 + w), base[1] * s, base[2] * s * (1 - w)) for k, s, w in zip(STEPS, steps, lean)}
    used = [k for row in rows for k in row if k in ramp]
    fix = [base[c] * len(used) / sum(ramp[k][c] for k in used) for c in range(3)]
    return {k: rgba((v[0] * fix[0], v[1] * fix[1], v[2] * fix[2])) for k, v in ramp.items()}


METAL = (0.62, 0.86, 1.0, 1.15, 1.38)
STONE = (0.60, 0.84, 1.0, 1.14, 1.32)
CERAMIC = (0.83, 0.95, 1.0, 1.025, 1.06)
GEM = (0.68, 0.84, 1.0, 1.16, 1.40)


def solid(grid: Grid, base: str, steps: tuple[float, ...] = METAL, extra: dict[str, RGBA] | None = None, glow: str = "") -> Tile:
    rows = grid.rows()
    return Tile(rows, settle(rows, BASE[base], steps) | (extra or {}), glow)


# --- Koldrun ---------------------------------------------------------------------------------------


def riveted_bronze() -> Tile:
    g = Grid().plate((0, 16), (0, 16)).rivets((2, 2), (12, 2), (2, 12), (12, 12))
    g.box((5, 11), (3, 4), "d").box((3, 8), (7, 8), "b").box((8, 13), (8, 9), "d").box((6, 11), (12, 13), "b")
    return solid(g, "bronze")


def bronze_trim() -> Tile:
    """Beam running up the tile: two raised lips around a sunk web, studded once per half block."""
    g = Grid("c")
    for x in (0, 11):
        g.box((x, x + 5), (0, 16), "d").box((x, x + 1), (0, 16), "e").box((x + 4, x + 5), (0, 16), "a")
    g.box((5, 11), (0, 16), "b").box((5, 6), (0, 16), "a")
    for y in (3, 11):
        g.dots("e", (2, y), (13, y)).dots("a", (2, y + 1), (13, y + 1))
        g.box((7, 10), (y, y + 1), "d")
    return solid(g, "bronze_dark")


def bronze_trim_end() -> Tile:
    g = Grid("d").plate((0, 16), (0, 16)).box((3, 13), (3, 13), "a").box((4, 13), (4, 13), "b").box((5, 11), (5, 11), "c")
    return solid(g.dots("e", (5, 5), (6, 5), (5, 6)), "bronze_dark")


def riveted_iron() -> Tile:
    """Hull plate with a close row of rivets along its top and bottom edge."""
    g = Grid().plate((0, 16), (0, 16))
    for x in (2, 6, 10, 13):
        g.dots("e", (x, 2), (x, 12)).dots("a", (x, 3), (x, 13))
    return solid(g.box((3, 8), (6, 7), "d").box((8, 13), (9, 10), "b"), "iron")


def _hull_stone_grid(half: int) -> Grid:
    """Half of a stone two blocks long and one block high; `half` 0 carries the joint at its left end."""
    g = Grid().box((0, 16), (0, 1), "e").box((0, 16), (1, 2), "d").box((0, 16), (14, 15), "b").box((0, 16), (15, 16), "a")
    if half == 0:
        g.box((0, 1), (0, 16), "a").box((1, 2), (1, 14), "d")
        return g.box((4, 9), (4, 5), "d").box((5, 8), (5, 6), "d").box((9, 14), (8, 9), "b").box((11, 16), (9, 10), "b").box((3, 6), (11, 12), "b").box((12, 16), (5, 6), "d")
    g.box((15, 16), (1, 15), "b").box((0, 2), (5, 6), "d").box((0, 3), (9, 10), "b")
    return g.box((5, 10), (6, 7), "b").box((6, 9), (7, 8), "b").box((8, 13), (3, 4), "d").box((4, 9), (11, 12), "d").box((11, 14), (10, 11), "b")


def hull_stone(part: str) -> Tile:
    """The two halves and the top share one set of inks, so no seam shows inside a stone."""
    top = Grid().plate((0, 16), (0, 16)).box((3, 9), (4, 5), "d").box((9, 14), (6, 7), "b").box((2, 6), (10, 11), "b").box((8, 13), (11, 12), "d")
    parts = {"left": _hull_stone_grid(0).rows(), "right": _hull_stone_grid(1).rows(), "top": top.rows()}
    return Tile(parts[part], settle(parts["left"] + parts["right"], BASE["hull_stone"], STONE))


def roof_slate() -> Tile:
    """Four rows of slates, half lapped, with a few turned lighter or darker."""
    g = Grid()
    tone = {(0, 1): "d", (1, 0): "b", (2, 0): "d", (3, 1): "b"}
    for r in range(4):
        for k in range(2):
            x, y = 8 * k + 4 * (r % 2), 4 * r
            g.box((x, x + 7), (y, y + 3), tone.get((r, k), "c")).box((x, x + 7), (y + 2, y + 3), "e" if (r, k) in ((0, 1), (2, 0)) else "d")
            g.box((x + 7, x + 8), (y, y + 3), "a").box((x, x + 8), (y + 3, y + 4), "a")
    return solid(g, "slate", (0.66, 0.86, 1.0, 1.16, 1.34))


HONEY = {"h": (0.98, 0.74, 0.24), "i": (0.94, 0.56, 0.08), "j": (0.84, 0.42, 0.03), "k": (0.66, 0.29, 0.01)}


def _comb(g: Grid, top: int) -> None:
    """Two bands of pointed cells, seven pixels high and half lapped."""
    for band in range(2):
        for k in range(2):
            x, y = 8 * k + 4 * band, top + 7 * band
            g.box((x, x + 8), (y, y + 7), "j").box((x + 3, x + 7), (y + 3, y + 6), "k")
            g.dots("h", (x + 4, y), (x + 3, y + 1), (x + 5, y + 1), (x + 2, y + 1), (x + 6, y + 1), (x + 1, y + 2), (x + 7, y + 2), *((x, y + j) for j in range(2, 7)))
            g.dots("i", (x + 2, y + 2), (x + 3, y + 2), (x + 1, y + 3), (x + 2, y + 3), (x + 1, y + 4))


def honeyglass() -> Tile:
    """Tube wall with one bronze hoop per block across its length."""
    g = Grid("j")
    _comb(g, 2)
    g.box((0, 16), (0, 1), "d").box((0, 16), (1, 2), "b").dots("e", (3, 0), (11, 0))
    return solid(g, "bronze_dark", METAL, {k: rgba(v, 0.86) for k, v in HONEY.items()}, "hijk")


def honeyglass_end() -> Tile:
    g = Grid("j")
    _comb(g, 1)
    g.box((0, 16), (0, 2), "d").box((0, 16), (14, 16), "b").box((0, 2), (0, 16), "d").box((14, 16), (1, 16), "b").dots("e", (1, 1), (14, 1), (1, 14), (14, 14))
    return solid(g, "bronze_dark", METAL, {k: rgba(v, 0.86) for k, v in HONEY.items()}, "hijk")


def ember_plate(heat: int) -> Tile:
    """Cast iron split by lava seams. Heat 0 is cold, 1 dull red, 2 orange, 3 white hot.

    Each crack leaves the tile where it enters on the other side, so plates join in any direction.
    """
    g = Grid()
    paths = [(0, 5), (1, 5), (2, 5), (3, 5), (3, 6), (4, 6), (5, 6), (5, 7), (6, 7), (6, 8), (7, 8), (8, 8), (8, 7), (9, 7), (10, 7), (10, 6), (11, 6), (12, 6), (12, 5), (13, 5), (14, 5), (15, 5),
             (11, 0), (11, 1), (11, 2), (10, 2), (10, 3), (10, 4), (10, 5),
             (6, 9), (6, 10), (5, 10), (5, 11), (5, 12), (6, 12), (7, 12), (8, 12), (8, 13), (9, 13), (10, 13), (11, 13), (11, 14), (11, 15),
             (4, 11), (3, 11), (2, 11), (2, 10), (1, 10), (0, 10), (15, 10), (14, 10), (14, 11), (13, 11), (13, 12), (12, 12), (12, 13)]
    seam = set(paths)
    for x, y in paths:  # the lip above and left of a crack catches light, the one below stays dark
        for dx, dy, ink in ((0, 1, "d"), (0, -1, "b")):
            if (x + dx, (y + dy) % N) not in seam:
                g.dots(ink, (x + dx, y + dy))
    g.dots("s", *paths)
    cores = [(3, 5), (3, 6), (5, 6), (6, 7), (6, 8), (7, 8), (8, 8), (10, 7), (10, 6), (10, 5), (10, 4), (6, 9), (5, 11), (5, 12), (8, 12), (11, 13), (12, 13), (13, 12), (12, 6), (2, 11), (11, 1)]
    g.dots("t", *cores).box((1, 5), (1, 2), "d").box((13, 16), (8, 9), "b").box((1, 4), (14, 15), "b").box((8, 12), (9, 10), "d")
    s, t = (((0.075, 0.07, 0.08), (0.10, 0.09, 0.10)), ((0.42, 0.10, 0.05), (0.62, 0.17, 0.05)), ((0.86, 0.30, 0.04), (1.0, 0.55, 0.10)), ((1.0, 0.62, 0.14), (1.0, 0.90, 0.52)))[heat]
    return solid(g, "iron_dark", METAL, {"s": rgba(s), "t": rgba(t)}, "st" if heat else "")


def hearth_window() -> Tile:
    """Warm panes behind a diagonal iron lattice that runs on from block to block."""
    g = Grid("p")
    for y in range(N):
        for x in range(N):
            u, v = (x + y) % 8, (x - y) % 8
            if u == 0 or v == 0:
                g.dots("c", (x, y))
            elif u in (3, 4, 5) and v in (3, 4, 5):
                g.dots("q", (x, y))
            elif u == 1 or v == 7:
                g.dots("o", (x, y))
    g.dots("e", (0, 0), (8, 0), (4, 4), (12, 4), (0, 8), (8, 8), (4, 12), (12, 12))
    return solid(g, "iron_dark", METAL, {"o": rgba((0.86, 0.36, 0.04)), "p": rgba((0.98, 0.55, 0.10)), "q": rgba((1.0, 0.76, 0.30))}, "opq")


# --- Ilora -----------------------------------------------------------------------------------------


def white_ceramic() -> Tile:
    """Large glazed plate with clipped corners; four of them leave a small diamond."""
    g = Grid().plate((0, 16), (0, 16)).dots("b", (0, 0), (14, 0), (0, 14), (14, 14)).dots("e", (1, 1))
    return solid(g.box((3, 7), (3, 4), "d").box((3, 4), (4, 6), "d").box((10, 13), (12, 13), "b"), "ceramic", CERAMIC)


GOLD_LINE = {"g": rgba((0.80, 0.69, 0.42)), "f": rgba((0.62, 0.51, 0.29))}


def gilded_ceramic() -> Tile:
    """The white plate with a gold line threaded through one small diamond."""
    g = Grid().plate((0, 16), (0, 16)).box((0, 16), (7, 8), "g").box((0, 16), (8, 9), "f")
    for j, half in enumerate((1, 2, 3, 3, 2, 1)):
        g.box((8 - half, 8 + half), (5 + j, 6 + j), "g").dots("f", (7 + half, 5 + j))
    return solid(g.box((7, 9), (7, 9), "c"), "ceramic", CERAMIC, GOLD_LINE)


def pale_gold_trim() -> Tile:
    """Polished beam running up the tile: a lip along each side and one glint per block on the flat between."""
    g = Grid("c")
    for x in (0, 12):
        g.box((x, x + 1), (0, 16), "e").box((x + 1, x + 3), (0, 16), "d").box((x + 3, x + 4), (0, 16), "a")
    g.box((11, 12), (0, 16), "b")
    g.dots("e", *((5 + i, 10 - i) for i in range(6))).dots("d", *((5 + i, 11 - i) for i in range(6)), *((5 + i, 14 - i) for i in range(6)))
    return solid(g, "pale_gold", (0.66, 0.88, 1.0, 1.10, 1.28))


def pale_gold_trim_end() -> Tile:
    g = Grid("d").plate((0, 16), (0, 16)).box((4, 12), (4, 12), "a").box((5, 12), (5, 12), "e").box((6, 11), (6, 11), "c")
    return solid(g, "pale_gold", (0.72, 0.90, 1.0, 1.08, 1.22))


def vermilion_inlay() -> Tile:
    """Red lacquer between two gold lines, with plain lozenges in the lacquer's own color."""
    g = Grid("c").box((0, 16), (0, 1), "g").box((0, 16), (1, 2), "b").box((0, 16), (14, 15), "b").box((0, 16), (15, 16), "f")
    for x in (4, 12):
        for j, half in enumerate((1, 2, 3, 3, 2, 1)):
            g.box((x - half, x + half), (5 + j, 6 + j), "d")
    return solid(g, "vermilion", (0.66, 0.84, 1.0, 1.24, 1.34), GOLD_LINE)


def dusk_rib() -> Tile:
    """Blue-grey stone in two long ribs per block, for joints, undersides and frames."""
    g = Grid()
    for y in (0, 8):
        g.box((0, 16), (y, y + 1), "e").box((0, 16), (y + 1, y + 2), "d").box((0, 16), (y + 6, y + 7), "b").box((0, 16), (y + 7, y + 8), "a")
    g.box((3, 4), (1, 7), "b").box((11, 12), (9, 15), "b")
    return solid(g, "dusk", (0.70, 0.88, 1.0, 1.08, 1.20))


def _cut_gem() -> Grid:
    """Step-cut crystal: four flat bevels around a table with one glint."""
    g = Grid("c")
    for y in range(N):
        for x in range(N):
            d = min(x, y, 15 - x, 15 - y)
            if d < 4:
                side = "d" if y == d else "b" if 15 - y == d else "c" if x == d else "b"
                g.dots("a" if d == 0 else side, (x, y))
    g.box((4, 12), (4, 5), "e").box((4, 5), (4, 12), "d")
    return g.dots("e", (6, 9), (7, 8), (8, 7), (9, 6)).dots("d", (7, 10), (8, 9), (9, 8), (10, 7))


def crystal_panel() -> Tile:
    return solid(_cut_gem(), "sapphire", GEM, glow=STEPS)


def crystal_panel_off() -> Tile:
    return solid(_cut_gem(), "sapphire_off", GEM)


PETAL = {"calm": ((0.10, 0.45, 0.66), (0.22, 0.70, 0.88), (0.52, 0.90, 0.98), (0.86, 1.0, 1.0)),
         "amber": ((0.62, 0.22, 0.01), (0.92, 0.42, 0.02), (1.0, 0.62, 0.14), (1.0, 0.90, 0.60)),
         "gold": ((0.84, 0.52, 0.04), (0.99, 0.76, 0.12), (1.0, 0.90, 0.40), (1.0, 1.0, 0.86))}


def petal_glass(tone: str) -> Tile:
    """Clear crystal in three tall blades; the same drawing in cyan, amber or gold."""
    g = Grid("v")
    for x0, x1, tip in ((0, 5, 3), (5, 11, 11), (11, 16, 6)):
        g.box((x0, x0 + 1), (0, 16), "w").box((x1 - 1, x1), (0, 16), "u")
        for i in range(x0 + 1, x1 - 1):  # one slanted facet break per blade
            g.dots("w", (i, tip - (i - x0))).dots("x", (i, tip + 1 - (i - x0)))
    deep, body, light, white = PETAL[tone]
    return Tile(g.rows(), {"u": rgba(deep, 0.90), "v": rgba(body, 0.78), "w": rgba(light, 0.90), "x": rgba(white, 0.92)}, "uvwx")


def blossom_lamp() -> Tile:
    """Crystal flower of four split petals in a gold ring."""
    art = ["gggggggggggggggf", "gddddddccddddddf", "gdddlldccdlldddf", "gddlmmlcclmmlddf", "gdlmmmmllmmmmldf", "gdlmmmnllnmmmldf", "gddlmnnllnnmlddf", "gccclllsslllcccf",
           "gccclllsslllcccf", "gddlmnnllnnmlddf", "gdlmmmnllnmmmldf", "gdlmmmmllmmmmldf", "gddlmmlcclmmlddf", "gdddlldccdlldddf", "gddddddccddddddf", "ffffffffffffffff"]
    back, vein = rgba((0.10, 0.27, 0.42)), rgba((0.20, 0.45, 0.62))
    inks = {"d": back, "c": vein, "l": rgba((0.46, 0.82, 0.94)), "m": rgba((0.76, 0.95, 1.0)), "n": rgba((0.95, 1.0, 1.0)), "s": rgba((1.0, 0.86, 0.48))}
    return Tile(art, inks | GOLD_LINE, "lmns")


# --- Solaric ---------------------------------------------------------------------------------------


def _bricks(stained: Callable[[int, int], str]) -> Grid:
    """Vanilla's brick size and lap, so a chimney can darken from one block to the next."""
    g = Grid("a")
    for r in range(4):
        for k in range(2):
            x, y, ink = 8 * k + 4 * (r % 2), 4 * r, stained(r, k)
            light = {"b": "c", "c": "d", "d": "e", "r": "o", "q": "r"}[ink]
            g.box((x, x + 7), (y, y + 3), ink).box((x, x + 7), (y, y + 1), light)
    return g


def soot_brick() -> Tile:
    return solid(_bricks(lambda r, k: ("c", "b", "d", "c", "b", "c", "c", "d")[2 * r + k]), "soot", (0.62, 0.86, 1.0, 1.18, 1.40))


def smoked_brick() -> Tile:
    warm = {"q": rgba((0.44, 0.27, 0.225)), "r": rgba((0.56, 0.345, 0.285)), "o": rgba((0.65, 0.42, 0.35))}
    return solid(_bricks(lambda r, k: ("r", "c", "q", "r", "c", "q", "r", "d")[2 * r + k]), "soot", (0.95, 1.05, 1.2, 1.45, 1.7), warm)


def factory_window(lit: bool) -> Tile:
    """Four lights per block. Thin bars here, heavy bars only where a window ends (`factory_window_frame`)."""
    g = Grid("v")
    for y in (0, 8):
        for x in (0, 8):
            g.box((x, x + 8), (y + 7, y + 8), "b").box((x + 7, x + 8), (y, y + 8), "b").dots("x", (x + 1, y + 2), (x + 2, y + 1))
    g.box((8, 15), (0, 7), "w").dots("x", (9, 2), (10, 1))
    glass = ((1.0, 0.70, 0.30), (1.0, 0.80, 0.44), (1.0, 0.93, 0.70)) if lit else ((0.46, 0.56, 0.58), (0.55, 0.65, 0.66), (0.84, 0.92, 0.92))
    alpha = (0.95, 0.95, 1.0) if lit else (0.50, 0.58, 0.85)
    return solid(g, "iron_dark", METAL, {k: rgba(c, a) for k, c, a in zip("vwx", glass, alpha)}, "vwx" if lit else "")


def factory_window_frame() -> Tile:
    """Heavy bar for the rim of a window; the model shows the two pixels at each open edge."""
    g = Grid("c").box((0, 16), (0, 1), "e").box((0, 1), (0, 16), "e").box((15, 16), (0, 16), "a").box((0, 16), (15, 16), "a")
    return solid(g.dots("e", (1, 5), (1, 11), (14, 5), (14, 11), (5, 1), (11, 1), (5, 14), (11, 14)), "iron")


def saw_glass() -> Tile:
    """Roof glazing: long panes between iron bars, lapped once per block like shingles."""
    g = Grid("v")
    for x in (0, 8):
        g.box((x, x + 1), (0, 16), "c").box((x + 1, x + 2), (0, 16), "w")
    g.box((0, 16), (15, 16), "a").dots("c", (0, 15), (8, 15))
    g.dots("x", (4, 5), (5, 4), (6, 3), (12, 11), (13, 10), (14, 9))
    return solid(g, "iron_dark", METAL, {"v": rgba((0.48, 0.60, 0.61), 0.55), "w": rgba((0.66, 0.78, 0.77), 0.72), "x": rgba((0.86, 0.94, 0.93), 0.9)})


def _tread(g: Grid) -> Grid:
    """Raised dashes leaning left and right by turns."""
    for y in range(0, N, 4):
        for x in range(0, N, 8):
            a, b = x + 1 + (y // 4 % 2) * 4, y + 1
            lean = 1 if y // 4 % 2 else -1
            g.dots("e", (a, b + (lean < 0)), (a + 1, b + (lean > 0))).dots("b", (a, b + 1 + (lean < 0)), (a + 1, b + 1 + (lean > 0)))
    return g


def deck_plate() -> Tile:
    return solid(_tread(Grid()).box((0, 16), (15, 16), "a").box((15, 16), (0, 16), "a"), "deck")


def rail_deck() -> Tile:
    """Deck plate with a worn rail let into it, running up the tile."""
    g = _tread(Grid()).box((0, 16), (15, 16), "a").box((15, 16), (0, 16), "a").box((4, 12), (0, 16), "a").box((6, 10), (0, 16), "e").box((9, 10), (0, 16), "d")
    return solid(g.box((5, 6), (0, 16), "b"), "deck")


def pipe_trim() -> Tile:
    """Two copper pipes over dark iron, clamped once per block."""
    g = Grid("s")
    for x in (1, 9):
        g.box((x, x + 6), (0, 16), "c").box((x + 1, x + 2), (0, 16), "e").box((x + 2, x + 3), (0, 16), "d").box((x + 4, x + 5), (0, 16), "b").box((x + 5, x + 6), (0, 16), "a")
    g.box((0, 16), (6, 7), "t").box((0, 16), (7, 9), "r").box((0, 16), (9, 10), "s")
    g.dots("t", (0, 7), (8, 7), (15, 7))
    iron = {"s": rgba((0.12, 0.115, 0.13)), "r": rgba(BASE["iron"]), "t": rgba((0.42, 0.41, 0.42))}
    return solid(g, "copper", (0.62, 0.82, 1.0, 1.15, 1.36), iron)


TILES: dict[str, dict[str, Callable[[], Tile]]] = {
    "koldrun": {
        "riveted_bronze": riveted_bronze, "bronze_trim": bronze_trim, "bronze_trim_end": bronze_trim_end, "riveted_iron": riveted_iron,
        **{f"hull_stone_{p}": (lambda p=p: hull_stone(p)) for p in ("left", "right", "top")}, "roof_slate": roof_slate,
        "honeyglass": honeyglass, "honeyglass_end": honeyglass_end, "hearth_window": hearth_window,
        **{f"ember_plate_{h}": (lambda h=h: ember_plate(h)) for h in range(4)},
    },
    "ilora": {
        "white_ceramic": white_ceramic, "gilded_ceramic": gilded_ceramic, "pale_gold_trim": pale_gold_trim, "pale_gold_trim_end": pale_gold_trim_end,
        "vermilion_inlay": vermilion_inlay, "dusk_rib": dusk_rib, "crystal_panel": crystal_panel, "crystal_panel_off": crystal_panel_off,
        **{f"petal_glass_{t}": (lambda t=t: petal_glass(t)) for t in PETAL}, "blossom_lamp": blossom_lamp,
    },
    "solaric": {
        "soot_brick": soot_brick, "smoked_brick": smoked_brick, "factory_window": lambda: factory_window(False), "factory_window_lit": lambda: factory_window(True),
        "factory_window_frame": factory_window_frame, "saw_glass": saw_glass, "deck_plate": deck_plate, "rail_deck": rail_deck, "pipe_trim": pipe_trim,
    },
}


def all_tiles() -> dict[str, Tile]:
    return {name: draw() for group in TILES.values() for name, draw in group.items()}
