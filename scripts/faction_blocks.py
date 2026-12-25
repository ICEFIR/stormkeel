"""Tiles of the three empires' building blocks, drawn from code. The standard is 32 pixels a side, and more where a thing needs it (D-084).
The older tiles still have 16, until their family is drawn anew.

Every tile is a grid of ink letters. Inks "a" (joint) to "e" (catch edge) are five flat steps of one base
color, and `settle` moves them until the material averages exactly the color the ships are painted in. Other
letters are accents such as rivet lights, gold lines or glow. No noise, no gradients, no baked shadow: a
block shows its joint, one lit edge and a few deliberate marks, as vanilla blocks do.

Pure standard library, so both the asset generator and Blender can read it.
"""
from __future__ import annotations

from collections import Counter
from collections.abc import Callable
import functools
import math
from typing import NamedTuple

import chains
import pearl_tile

RGB = tuple[float, float, float]
RGBA = tuple[int, int, int, int]
N = 16   # pixels along a side, where a tile does not say otherwise
SIZES = (16, 32, 64, 128, 256, 512)   # pixels a block that a texture may have
LARGE: dict[str, str] = {   # a texture of 128 or more by folder and name, such as "block/throne", and in one line why it needs them
    "block/wing_light": "plain colours beside each other, each wide enough to stay itself at the last mip level",
}
STEPS = "abcde"

# Base colors in sRGB, those of the ship models. Bronze, gold and red are stronger than theirs, which pale at ship
# scale; warm iron, holdstone, glass, brass and canvas colors are new.
BASE: dict[str, RGB] = {
    "bronze": (0.485, 0.315, 0.145), "bronze_dark": (0.39, 0.212, 0.12), "warm_iron": (0.235, 0.21, 0.19), "black_iron": (0.161, 0.136, 0.119), "ladder_iron": (0.225, 0.225, 0.235), "chain_iron": (0.242, 0.215, 0.194), "chain_steel": (0.29, 0.314, 0.353), "chain_crystal": (0.44, 0.77, 0.91), "bronze_aged": (0.418, 0.26, 0.094), "umber_bronze": (0.262, 0.189, 0.122), "iron_dark": (0.17, 0.165, 0.18), "basalt": (0.125, 0.125, 0.15),
    "holdstone": (0.43, 0.408, 0.385),
    "ceramic": (0.85, 0.835, 0.815), "pearl": (0.83, 0.87, 0.91), "court_gold": (0.81, 0.695, 0.43), "vermilion": (0.465, 0.085, 0.15), "dusk": (0.38, 0.40, 0.46), "dusk_dark": (0.19, 0.215, 0.275), "midnight": (0.26, 0.253, 0.397),
    "clear_blue": (0.33, 0.64, 0.81), "sapphire": (0.17, 0.56, 0.74), "sapphire_off": (0.10, 0.15, 0.25), "crystal_amber": (0.82, 0.38, 0.05), "crystal_gold": (0.84, 0.70, 0.26),
    "dark_brass": (0.56, 0.375, 0.14), "brass": (0.73, 0.535, 0.255), "canvas": (0.47, 0.085, 0.08), "crimson": (0.302, 0.027, 0.020), "teal": (0.047, 0.294, 0.306), "ochre": (0.345, 0.222, 0.066), "rope": (0.67, 0.56, 0.39), "enamel": (0.93, 0.89, 0.79), "cream": (0.86, 0.785, 0.65), "oxblood": (0.40, 0.08, 0.065),
}


class Tile(NamedTuple):
    rows: list[str]
    inks: dict[str, RGBA]

    @property
    def size(self) -> int:
        return len(self.rows)

    def pixels(self) -> list[list[RGBA]]:
        return [[self.inks[k] for k in row] for row in self.rows]

    def enlarged(self, size: int) -> "Tile":
        """The same picture with more pixels. So a tile can keep the size of its family before it is drawn anew."""
        times, rest = divmod(size, self.size)
        if rest or size not in SIZES:
            raise ValueError(f"a tile of {self.size} pixels cannot grow to {size}")
        return Tile(["".join(k * times for k in row) for row in self.rows for _ in range(times)], self.inks)


class Grid:
    """Drawing surface in ink letters; x runs right, y runs down, ranges exclude their end."""

    def __init__(self, ink: str = "c", size: int = N) -> None:
        self.size, self.g = size, [[ink] * size for _ in range(size)]

    def box(self, x: tuple[int, int], y: tuple[int, int], ink: str) -> "Grid":
        for j in range(*y):
            for i in range(*x):
                self.g[j % self.size][i % self.size] = ink
        return self

    def dots(self, ink: str, *at: tuple[int, int]) -> "Grid":
        for x, y in at:
            self.g[y % self.size][x % self.size] = ink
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
CERAMIC = (0.83, 0.95, 1.0, 1.025, 1.06)
GEM = (0.68, 0.84, 1.0, 1.16, 1.40)


def solid(grid: Grid, base: str, steps: tuple[float, ...] = METAL, extra: dict[str, RGBA] | None = None) -> Tile:
    rows = grid.rows()
    return Tile(rows, settle(rows, BASE[base], steps) | (extra or {}))


# --- Joined blocks ---------------------------------------------------------------------------------

SIDES = ("up", "right", "down", "left")
CORNERS = (("up", "right"), ("down", "right"), ("down", "left"), ("up", "left"))


@functools.cache
def _edge(joined: int, x: int, y: int, size: int = N) -> tuple[int, str]:
    """Distance to the nearest edge of a band or pane made of several blocks, and the side that edge is on.

    `joined` has a bit for each neighbour it runs on into: the four `SIDES`, then the four `CORNERS`.
    A missing corner block between two joined sides turns the edge inwards. Without any edge the distance is the tile's `size`.
    """
    far = {"up": y, "right": size - 1 - x, "down": size - 1 - y, "left": x}
    on = {side: bool(joined >> i & 1) for i, side in enumerate(SIDES)}
    near = [(far[s], s) for s in ("up", "down", "left", "right") if not on[s]]
    near += [max((far[a], a), (far[b], b), key=lambda e: e[0]) for i, (a, b) in enumerate(CORNERS) if on[a] and on[b] and not joined >> 4 + i & 1]
    return min(near, default=(size, ""), key=lambda e: e[0])


def _drawn(pixels: list[list[RGBA]]) -> Tile:
    """A tile from its colors, each with a letter of its own."""
    inks = {color: chr(ord("A") + i) for i, color in enumerate(dict.fromkeys(c for row in pixels for c in row))}
    return Tile(["".join(inks[c] for c in row) for row in pixels], {k: c for c, k in inks.items()})


def _mix(a: RGBA, b: RGBA, part: float) -> RGBA:
    return tuple(round(x + (y - x) * part) for x, y in zip(a, b))


def _inner_corners(g: Grid, joined: int, gold: str, shade: str) -> None:
    """Closes a line around a band where the band turns: a pixel of it, and its shade beside, in each corner without a block between two joined sides."""
    for bit, sides, x, y in ((16, 3, 15, 0), (32, 6, 15, 15), (64, 12, 0, 15), (128, 9, 0, 0)):
        if joined & sides == sides and not joined & bit:
            inwards_x, inwards_y = (1 if x == 0 else -1), (1 if y == 0 else -1)
            g.dots(shade, (x + inwards_x, y), (x, y + inwards_y), (x + inwards_x, y + inwards_y)).dots(gold, (x, y))


def bronze_trim_joined(joined: int) -> Tile:
    """A band of any width: the cast frame runs around all of it, and in the long sunk channel each block keeps its raised boss."""
    channel = Grid("b").box((6, 10), (6, 10), "c").box((6, 9), (6, 7), "d").box((6, 7), (6, 9), "d").box((6, 10), (9, 10), "a").box((9, 10), (6, 10), "a")
    alone = bronze_trim()
    if not joined & 15:
        return alone
    old, out = alone.pixels(), Tile(channel.rows(), alone.inks).pixels()
    for y in range(N):
        for x in range(N):
            depth, side = _edge(joined, x, y)
            if depth < 4:   # the frame's profile, taken where no corner is near
                out[y][x] = {"up": old[depth][8], "down": old[N - 1 - depth][8], "left": old[8][depth], "right": old[8][N - 1 - depth]}[side]
    return _drawn(out)


def vermilion_inlay_joined(joined: int) -> Tile:
    """A lacquered band of any height between two gold lines, closed by gold at its ends; the lozenges run on inside."""
    if not joined & 15:
        return vermilion_inlay()
    g = _lozenges()
    for y in range(32):
        for x in range(32):
            far, side = _edge(joined, x, y, 32)
            if side and far < 3:
                g.dots("b" if far == 2 else "f" if side in ("right", "down") else "g", (x, y))
    return Tile(g.rows(), vermilion_inlay().inks)


def riveted_bronze(metal: str = "bronze") -> Tile:
    """Cast plate, a rivet in each corner and one broad glint, so a long run reads as metal and not as planks."""
    g = Grid().plate((0, 16), (0, 16)).rivets((2, 2), (12, 2), (2, 12), (12, 12))
    for i in range(7):
        g.dots("d", (5 + i, 10 - i), (4 + i, 10 - i))
    return solid(g.dots("e", (7, 8), (8, 7), (9, 6)).dots("b", (10, 10), (11, 9), (9, 11)), metal)


def dark_bronze(rows: list[str], steps: tuple[float, ...]) -> Tile:
    """Dark brown with gold only on edges and rivets: a redder brown looks like rust on a whole ship."""
    inks = settle(rows, BASE["umber_bronze"], steps)
    gold = lambda ink: rgba(tuple(c / 255 * k for c, k in zip(ink, (1.05, 1.0, 0.86))))
    return Tile(rows, inks | {k: gold(inks[k]) for k in "de"})


def bronze_trim() -> Tile:
    """Darker cast frame around a sunk panel; the same on every face, so bands turn corners and rings close."""
    g = Grid().plate((0, 16), (0, 16)).box((3, 13), (3, 13), "a").box((4, 13), (4, 13), "d").box((4, 12), (4, 12), "b")
    return solid(g.dots("e", (1, 1), (2, 1), (1, 2)).box((6, 10), (6, 10), "c").box((6, 9), (6, 7), "d").box((6, 7), (6, 9), "d"), "bronze_dark")


def riveted_iron(metal: str = "warm_iron") -> Tile:
    """Hull plate with a close row of rivets along its top and bottom edge."""
    g = Grid().plate((0, 16), (0, 16))
    for x in (2, 6, 10, 13):
        g.dots("e", (x, 2), (x, 12)).dots("a", (x, 3), (x, 13))
    return solid(g.box((3, 8), (6, 7), "d").box((8, 13), (9, 10), "b"), metal)


def dark_iron_ladder() -> Tile:
    """Two flat bars and four rungs, clear between them. A run of ladders has no seam: the rungs lie a quarter of a block apart. They are a step lighter than the bars, for one looks for them in the dark."""
    g = Grid("-", 32)
    for y in range(2, 32, 8):
        for k, ink in enumerate("eddb"):   # lit above, in shadow below, as a round rung is
            g.box((6, 26), (y + k, y + k + 1), ink)
    for x in (2, 26):
        for k, ink in enumerate("dcca"):
            g.box((x + k, x + k + 1), (0, 32), ink)
    return solid(g, "ladder_iron", (0.62, 0.80, 1.0, 1.45, 1.75), extra={"-": (0, 0, 0, 0)})


def linked(name: str, ink: str, base: str, steps: tuple[float, ...]) -> Tile:
    """The sides of the bars of a chain, see `chains`."""
    rows = chains.rows(name, ink)
    return Tile(rows, settle(rows, BASE[base], steps))


def dark_iron_chain() -> Tile:
    """Bars of forged iron for the links of a chain, no picture of one: an upright bar on the left, level ones beside it, and what looks up and down."""
    g = Grid("c", 32)
    for k, ink in enumerate("edccba"):   # a light edge, so that each link reads from afar
        g.box((k, k + 1), (0, 32), ink)
        for y in range(0, 30, 6):
            g.box((8, 14), (y + k, y + k + 1), ink)
    return solid(g.box((16, 22), (0, 6), "d").box((24, 30), (0, 6), "a"), "chain_iron", (0.50, 0.78, 1.0, 1.22, 2.0))


def dark_iron_lamp() -> Tile:
    """An iron frame six pixels wide with a rivet in each corner, and in it dark amber glass with a fire behind, brightest in the middle."""
    g = Grid("c", 32)
    g.box((0, 32), (0, 1), "e").box((0, 1), (0, 32), "d").box((0, 32), (31, 32), "a").box((31, 32), (0, 32), "a")      # outer edge of the plate
    g.box((5, 27), (5, 27), "a").box((5, 27), (26, 27), "d").box((26, 27), (5, 27), "d")                               # the lip round the glass
    for x in (2, 28):
        for y in (2, 28):
            g.box((x, x + 2), (y, y + 2), "d").dots("e", (x, y)).dots("a", (x + 1, y + 1))
    for y in range(6, 26):
        for x in range(6, 26):
            out = max(abs(x - 15.5), abs(y - 15.5), 0.6 * (abs(x - 15.5) + abs(y - 15.5)))   # square, with its corners taken off
            g.dots("q" if out < 4 else "p" if out < 7 else "o" if out < 9 else "n", (x, y))
    return solid(g, "chain_iron", extra={"n": (150, 62, 14, 255), "o": (214, 104, 22, 255), "p": (250, 158, 46, 255), "q": (255, 206, 112, 255)})


def pearl_ladder() -> Tile:
    """Four thin rungs and nothing between: lit above and in soft shadow below, so they show on a pearl wall close by and vanish from afar."""
    g = Grid("-", 32)
    for y in range(2, 32, 8):
        g.box((6, 26), (y, y + 1), "d").box((6, 26), (y + 1, y + 2), "a")
    return solid(g, "pearl", CERAMIC, extra={"-": (0, 0, 0, 0)})


def blackened_iron_slab() -> Tile:
    """Two low plates, one for each half of a slab, each with a whole row of rivets."""
    g = Grid()
    for y in (0, 8):
        g.plate((0, 16), (y, y + 8))
        for x in (2, 6, 10, 13):
            g.dots("e", (x, y + 2)).dots("a", (x, y + 3))
        g.box((4, 9), (y + 5, y + 6), "d")
    return solid(g, "black_iron")


def aged_bronze_slab() -> Tile:
    g = Grid()
    for y in (0, 8):
        g.plate((0, 16), (y, y + 8)).rivets((2, y + 3), (12, y + 3)).dots("d", (6, y + 4), (7, y + 4), (7, y + 3), (8, y + 3), (8, y + 2), (9, y + 2)).dots("e", (8, y + 3))
    return solid(g, "bronze_aged")


STONE = (0.70, 0.88, 1.0, 1.08, 1.20)


def holdstone() -> Tile:
    """Dressed block with a few broad chisel marks, plain enough for a tall wall."""
    g = Grid().plate((0, 16), (0, 16)).box((3, 8), (4, 5), "d").box((9, 13), (6, 7), "b").box((2, 6), (10, 11), "b").box((8, 14), (11, 12), "d")
    return solid(g, "holdstone", STONE)


def holdstone_bricks() -> Tile:
    """Long stones half a block high, half lapped."""
    g = Grid().plate((0, 16), (0, 8)).plate((-8, 8), (8, 16)).plate((8, 24), (8, 16))
    for x, y, w, ink in ((3, 3, 5, "d"), (9, 5, 4, "b"), (1, 11, 4, "b"), (11, 10, 4, "d"), (10, 13, 3, "b")):
        g.box((x, x + w), (y, y + 1), ink)
    return solid(g, "holdstone", STONE)


FIRE = {"firelit": (1.22, 0.98, 0.74), "emberlit": (1.40, 0.99, 0.62)}   # what the light of a great fire does to a stone beside it


def by_fire(stone: Tile, look: str) -> Tile:
    """The same stone near a great fire."""
    return Tile(stone.rows, {k: (*(min(255, round(v * f)) for v, f in zip(ink, FIRE[look])), *ink[3:]) for k, ink in stone.inks.items()})


def holdstone_pillar() -> Tile:
    """Two ribs running up the tile, with a deep groove beside each."""
    g = Grid("c")
    for x in (0, 8):
        g.box((x, x + 1), (0, 16), "e").box((x + 1, x + 2), (0, 16), "d").box((x + 5, x + 6), (0, 16), "b").box((x + 6, x + 8), (0, 16), "a")
    return solid(g.box((2, 5), (15, 16), "b").box((10, 13), (7, 8), "b"), "holdstone", STONE)


def holdstone_pillar_end() -> Tile:
    g = Grid("d").plate((0, 16), (0, 16)).box((3, 13), (3, 13), "b").box((4, 13), (4, 13), "d").box((4, 12), (4, 12), "c")
    return solid(g, "holdstone", STONE)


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
    return solid(g, "bronze_dark", METAL, {k: rgba(v, 0.72) for k, v in HONEY.items()})


def honeyglass_end() -> Tile:
    g = Grid("j")
    _comb(g, 1)
    g.box((0, 16), (0, 2), "d").box((0, 16), (14, 16), "b").box((0, 2), (0, 16), "d").box((14, 16), (1, 16), "b").dots("e", (1, 1), (14, 1), (1, 14), (14, 14))
    return solid(g, "bronze_dark", METAL, {k: rgba(v, 0.72) for k, v in HONEY.items()})


QUENCH = {"h": (0.031, 0.051, 0.075), "j": (0.063, 0.094, 0.125), "i": (0.122, 0.173, 0.224), "k": (0.298, 0.420, 0.522)}   # cold and nearly black, as `cooling_water`


AMBER_PANE = {"p": ((1.0, 0.65, 0.10), 0.40), "r": ((1.0, 0.76, 0.28), 0.43), "q": ((1.0, 0.86, 0.48), 0.48), "o": ((0.70, 0.34, 0.03), 0.62)}


def _streak(x: int, y: int, first: int, wide: int, start: int, end: int) -> str:
    """Light on glass, up to the right: a broad band with faint sides and ends, and a thin faint line along its upper left side."""
    along, across = x - y, x + y - first
    if not start <= along <= end or not (0 <= across < wide or across == -3):
        return "p"
    return "q" if 0 < across < wide - 1 and start + 2 < along < end - 2 else "r"


def amberglass(joined: int, framed: bool = True, inks: dict[str, tuple[RGB, float]] = AMBER_PANE) -> Tile:
    """Clear amber glass, plain in most blocks. A window has a streak in its upper left corner, and inside a large one some blocks carry another, a little
    broader and whole in itself; it lies in the sheet where a glint of the crystal begins. Only the rim of the whole window has a frame."""
    lone = joined == 16
    g = Grid()
    for y in range(N):
        for x in range(N):
            depth = _edge(255 if lone else joined, x, y)[0] if framed else N
            ink = _streak(x, y, 12, 6, -9, 9) if lone else "p" if joined & 0b1001 else _streak(x, y, 13, 5, -8, 8)
            g.dots("c" if depth == 0 else "o" if depth == 1 else ink, (x, y))
    return Tile(g.rows(), {"c": rgba(BASE["umber_bronze"])} | {k: rgba(color, alpha) for k, (color, alpha) in inks.items()})


def clearglass(joined: int) -> Tile:
    """Glass one looks through as through nothing: no colour, only the thin rim of the whole window in two tones of bronze, and in its upper left corner a faint stroke of light."""
    g = Grid("-", 32)
    for y in range(32):
        for x in range(32):
            depth = _edge(255 if joined == 16 else joined, x, y, 32)[0]   # tile 16 lies here and there inside a large window, see `JoinedBlocks.Glass`
            stroke = joined != 16 and not joined & 0b1001 and abs(x - y) <= 13 and x + y in (30, 31, 32, 36)
            g.dots("c" if depth == 0 else "b" if depth == 1 else "r" if stroke else "-", (x, y))
    return Tile(g.rows(), {"b": rgba(BASE["bronze"]), "c": rgba(BASE["bronze_dark"]), "r": rgba((1.0, 0.97, 0.92), 0.12), "-": (255, 255, 255, 0)})


# A winding by its five steps, off, rising and at the shot: the blue at both edges, and the middle.
WINDING = (((0.082, 0.188, 0.29), (0.184, 0.345, 0.486)), ((0.071, 0.255, 0.447), (0.184, 0.498, 0.741)), ((0.059, 0.345, 0.667), (0.243, 0.69, 0.949)),
           ((0.059, 0.439, 0.91), (0.541, 0.886, 0.988)), ((0.173, 0.62, 1.0), (0.965, 0.992, 1.0)))
WIRE = 4   # pixels from one wire to the next


def gun_coil_winding(glow: int) -> Tile:
    """One step of an electric winding: wires side by side, hottest in the middle of the bar and blue at both its edges, which lie at 3 and 13 sixteenths of the
    block. The width of the bar runs from left to right."""
    edge, middle = WINDING[glow]
    g, inks = Grid("a", 32), {}
    for x in range(16):
        heat = min(1.0, max(0.0, (x - 5.5) / 6.5))
        heat = heat * heat * (3 - 2 * heat)
        for row, (cooler, shade) in enumerate(((0.0, 1.0), (0.0, 1.0), (0.12, 0.94), (0.45, 0.70 + 0.04 * glow))):   # a round wire, and the gap to the next, which light fills
            ink = chr(0x100 + 4 * x + row)
            h = heat * (1 - cooler)
            inks[ink] = rgba(tuple(shade * (a + (b - a) * h) for a, b in zip(edge, middle)))
            for y in range(row, 32, WIRE):
                g.dots(ink, (x, y), (31 - x, y))
    return Tile(g.rows(), inks)


def gun_coil_plate() -> Tile:
    """The iron behind it, nearly black and without a rivet."""
    return Tile(Grid("a", 32).box((0, 32), (0, 1), "b").box((0, 1), (0, 32), "b").rows(), {"a": rgba(tuple(0.72 * v for v in BASE["black_iron"])), "b": rgba(tuple(0.92 * v for v in BASE["black_iron"]))})


LANTERN_PANE = {"p": ((1.0, 0.72, 0.36), 0.09), "r": ((1.0, 0.82, 0.52), 0.15), "q": ((1.0, 0.90, 0.68), 0.22), "o": ((1.0, 0.66, 0.28), 0.38)}


# Sheet of the fae glass. A set of neighbours in which a corner joins without its two sides never shows; these places hold the other sets
# once more with a glint in them, three pieces for each. `client/JoinedBlocks.java` counts them in the same order.
JOINS = [k for k in range(256) if all(not k & corner or k & a and k & b for corner, a, b in ((16, 1, 2), (32, 4, 2), (64, 4, 8), (128, 1, 8)))]
_SPARE = [k for k in range(256) if k not in JOINS]
GLASS_TILES = {k: (k, 0) for k in JOINS} | {_SPARE[len(JOINS) * piece + n]: (k, piece + 1) for piece in range(3) for n, k in enumerate(JOINS)}
FAE_EDGE = (((0.34, 0.40, 0.52), 0.55), ((0.95, 0.93, 0.92), 0.95), ((0.50, 0.80, 1.0), 0.60))   # from outside: a slight shadow, so that the line stands out on a white wall, the pearl, a hair of blue light
FAE_TINT, FAE_GLINT = (0.70, 0.86, 1.0), (0.95, 0.99, 1.0)


LANTERN_NOTHING = Tile(Grid("n").rows(), {"n": (0, 0, 0, 0)})


def lantern_glass(tile: int) -> Tile:
    """The inner side of a burning window: clear, faintly warm, in an iron frame. In all other places nothing, for narrow sides that are not clear."""
    if tile not in JOINS:
        return LANTERN_NOTHING
    pane = amberglass(tile, inks=LANTERN_PANE)
    return Tile(pane.rows, pane.inks | {"c": rgba(BASE["iron_dark"])})


def lantern_side(tile: int) -> Tile:
    """The narrow side of a burning window: nothing where it is clear, after that the fire for the end of a wall at an outer corner, and last plain iron. `JoinedBlocks.Burning` counts in the same way."""
    place = _SPARE.index(tile) if tile in _SPARE else -1
    return LANTERN_NOTHING if place < 0 else hearth_window_joined(JOINS[place]) if place < len(JOINS) else shipped_tile("riveted_iron")


def _glint(across: int) -> float:
    """Strength of the long glint, by the pixels from its middle line: a broad soft one and a thin one beside it."""
    return {-8: 0.04, -7: 0.07, -6: 0.10, -5: 0.12, -4: 0.12, -3: 0.12, -2: 0.12, -1: 0.10, 0: 0.07, 1: 0.04, 6: 0.09, 7: 0.14, 8: 0.09}.get(across, 0.0)


def faeglass_edge() -> Tile:
    """The narrow sides of a pane, where the window ends."""
    return Tile(Grid("a").rows(), {"a": rgba(*FAE_EDGE[1])})


def faeglass(tile: int) -> Tile:
    """Clear glass that still says that it is there: an edge of three hairs where the window ends, a cool tint that grows towards it, and long glints that run on through all blocks of a window."""
    joined, piece = GLASS_TILES.get(tile, (255, 0))
    middle = {0: None, 1: 0, 2: 16, 3: -16}[piece]   # how far the glint's middle line lies from the diagonal of this block
    inks: dict[RGBA, str] = {}
    rows = []
    for y in range(N):
        row = ""
        for x in range(N):
            depth = _edge(joined, x, y)[0]
            if depth < len(FAE_EDGE):
                color = rgba(*FAE_EDGE[depth])
            else:
                near = max(0.0, 1 - (depth - len(FAE_EDGE)) / 11)
                tint = 0.04 + 0.15 * round(near * near * 6) / 6
                shine = _glint(x - (N - 1 - y) - middle) if middle is not None else 0.0
                alpha = shine + tint * (1 - shine)
                color = rgba(tuple((g * shine + t * tint * (1 - shine)) / alpha for g, t in zip(FAE_GLINT, FAE_TINT)), alpha)
            row += inks.setdefault(color, "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"[len(inks)])
        rows.append(row)
    return Tile(rows, {k: v for v, k in inks.items()})


def veilglass() -> Tile:
    """The outside of glass that is clear from within: one deep night blue without any line, so that a whole band of it shows no block."""
    return Tile(Grid("a", 32).rows(), {"a": (24, 48, 81, 255)})


def amberglass_edge() -> Tile:
    """The narrow sides of a pane: so faint that panes on top of each other show no line."""
    return Tile(Grid("p").rows(), {"p": rgba(AMBER_PANE["p"][0], 0.13)})


def _still_water(g: Grid) -> Grid:
    """Slow swells that run on across the tile's sides, each with a short glint on its back."""
    for x in range(N):
        for y, start in ((4, 0), (11, 8)):
            rise = y - (0, 1, 1, 1, 0, 0, -1, -1)[(x - start) % N // 2]
            g.dots("i", (x, rise)).dots("h", (x, rise + 2))
    return g.box((3, 6), (3, 4), "k").box((11, 14), (10, 11), "k").dots("i", (8, 8), (9, 8), (0, 14), (1, 14))


def quenchglass() -> Tile:
    """One still picture of the cooling water and its hoop, for chips and small pictures. In the game the water moves; see `cooling_water`."""
    return _hooped(_still_water(Grid("j")), {k: rgba(v) for k, v in QUENCH.items()})


CLEAR_TANK = {"p": (200, 222, 236, 6), "r": (200, 222, 236, 15), "s": (150, 196, 204, 100), "t": (150, 196, 204, 60), "v": (150, 196, 204, 27)}


def _hooped(g: Grid, inks: dict[str, RGBA]) -> Tile:
    return solid(g.box((0, 16), (0, 1), "d").box((0, 16), (1, 2), "b").dots("e", (3, 0), (11, 0)), "bronze_dark", METAL, inks)


def _tank_glass() -> Grid:
    """Clear glass with a faint still reflection across it."""
    return Grid("p").dots("r", *((x, y) for y in range(N) for x in range(N) if 13 <= x + y <= 16 and -7 <= x - y <= 9))


def quenchglass_glass() -> Tile:
    """What stands before the water: honeyglass's hoop, a thin light line below it, and clear glass."""
    return _hooped(_tank_glass().box((0, 16), (2, 3), "s").dots("t", *((x, 2) for x in range(0, N, 5))).box((0, 16), (3, 4), "v"), CLEAR_TANK)


def quenchglass_end(still: bool = False) -> Tile:
    """The end of a tube, which is clear glass before the water; or with still water in it, for the item, where nothing moves."""
    g = (_still_water(Grid("j")) if still else _tank_glass()).box((0, 16), (0, 2), "d").box((0, 16), (14, 16), "b").box((0, 2), (0, 16), "d").box((14, 16), (1, 16), "b").dots("e", (1, 1), (14, 1), (1, 14), (14, 14))
    return solid(g, "bronze_dark", METAL, {k: rgba(v) for k, v in QUENCH.items()} if still else CLEAR_TANK)


def shell_iron() -> Tile:
    """Forged iron with its grain along the shell. The last column is much lighter, so that the outline stays in a dim store: the model lays it along the outer edge of every step."""
    g = Grid()
    for x, y, long, ink in ((0, 2, 5, "b"), (2, 9, 4, "d"), (3, 0, 4, "b"), (4, 12, 4, "b"), (5, 5, 5, "d"), (7, 10, 6, "b"), (8, 1, 5, "d"), (9, 7, 3, "b"), (10, 11, 4, "d"), (11, 3, 5, "b"), (13, 8, 6, "b"), (13, 0, 3, "d")):
        g.box((x, x + 1), (y, y + long), ink)
    return solid(g.box((15, 16), (0, 16), "e"), "black_iron", (0.7, 0.86, 1.0, 1.16, 2.5))


def shell_bronze() -> Tile:
    """Worn bronze, lighter along its outer edge like the iron."""
    g = Grid().box((2, 5), (3, 4), "d").box((8, 12), (6, 7), "b").box((4, 7), (10, 11), "b").box((10, 13), (12, 13), "d").box((6, 9), (1, 2), "b").box((0, 2), (14, 15), "d")
    return solid(g.box((15, 16), (0, 16), "e"), "bronze_aged", (0.7, 0.88, 1.0, 1.1, 1.3))


def shell_groove() -> Tile:
    return solid(Grid("b").box((4, 9), (5, 6), "a").box((10, 14), (11, 12), "c"), "black_iron", (0.5, 0.62, 0.8, 1.0, 1.0))


def shell_foot() -> Tile:
    """A quarter of the foot plate, its axis in the upper left corner: a dark ring round a bronze cap."""
    g = Grid()
    for x in range(N):
        for y in range(N):
            away = max(x, y, 0.75 * (x + y))
            g.dots("k" if 5 <= away < 8 else "b" if away < 1 or away in (12, 13) else "c", (x, y))
    return solid(g, "bronze_aged", (0.7, 0.88, 1.0, 1.1, 1.3), {"k": rgba(tuple(0.6 * c for c in BASE["black_iron"]))})


def _toned(g: Grid, base: RGB, steps: tuple[float, ...]) -> Tile:
    return Tile(g.rows(), {k: rgba(tuple(c * s for c in base)) for k, s in zip("abcde", steps)})


def forged_iron(bright: bool) -> Tile:
    """Iron of small things: dark on a kettle, worn bright on tools by many hands."""
    g = Grid()
    for x, y, long, ink in ((1, 3, 5, "d"), (6, 1, 4, "b"), (10, 6, 5, "d"), (3, 10, 4, "b"), (8, 13, 6, "d"), (12, 2, 3, "b"), (0, 14, 4, "b")):
        g.box((x, x + long), (y, y + 1), ink)
    return _toned(g, (0.41, 0.385, 0.36) if bright else (0.25, 0.225, 0.205), (0.8, 0.9, 1.0, 1.1, 1.2))


def leather(shade: float) -> Tile:
    """Thick hide, a little blotched; darker in folds, lighter at the cuff."""
    g = Grid()
    for x, y, ink in ((2, 2, "b"), (3, 2, "b"), (7, 4, "d"), (8, 4, "d"), (12, 7, "b"), (4, 9, "d"), (10, 11, "b"), (11, 11, "b"), (6, 14, "b"), (14, 13, "d"), (1, 12, "d")):
        g.dots(ink, (x, y))
    return _toned(g, (0.50 * shade, 0.32 * shade, 0.175 * shade), (0.8, 0.9, 1.0, 1.08, 1.15))


def tool_board() -> Tile:
    """Three dark boards, plain enough for tools to stand out."""
    g = Grid()
    for x, y, long, ink in ((2, 2, 6, "b"), (9, 4, 5, "d"), (1, 8, 5, "d"), (8, 9, 6, "b"), (3, 13, 7, "b"), (11, 14, 4, "d")):
        g.box((x, x + long), (y, y + 1), ink)
    return _toned(g.box((0, 16), (6, 7), "a").box((0, 16), (11, 12), "a"), (0.265, 0.175, 0.10), (0.62, 0.9, 1.0, 1.1, 1.2))


def pewter() -> Tile:
    """Soft grey metal, a little warm, with a pale edge on top where it was turned."""
    g = Grid().box((0, 16), (0, 1), "e")
    for x, y, long, ink in ((2, 3, 4, "b"), (9, 5, 5, "d"), (0, 8, 5, "d"), (7, 10, 4, "b"), (12, 12, 3, "b"), (3, 14, 5, "d")):
        g.box((x, x + long), (y, y + 1), ink)
    return _toned(g, (0.47, 0.455, 0.43), (0.8, 0.88, 1.0, 1.12, 1.38))


def mug_top(ale: bool) -> Tile:
    """The mouth of a mug, four pixels wide and repeated: a pale rim round dark ale, or round the bottom of an empty one."""
    g = Grid("r")
    for x in range(0, N, 4):
        for y in range(0, N, 4):
            g.box((x + 1, x + 3), (y + 1, y + 3), "i").dots("l", (x + 1, y + 1))
    inks = {"r": (0.62, 0.60, 0.56), "i": (0.30, 0.155, 0.05), "l": (0.47, 0.26, 0.09)} if ale else {"r": (0.62, 0.60, 0.56), "i": (0.15, 0.145, 0.14), "l": (0.11, 0.105, 0.10)}
    return Tile(g.rows(), {k: rgba(v) for k, v in inks.items()})


def ale_foam() -> Tile:
    return _toned(Grid().dots("b", (1, 2), (6, 1), (9, 5), (13, 3), (3, 7), (11, 10), (5, 12), (14, 14)).dots("d", (3, 1), (8, 3), (1, 5), (12, 7), (6, 9), (2, 14), (10, 13)), (0.86, 0.79, 0.64), (0.8, 0.9, 1.0, 1.08, 1.1))


CARVED_SHIP = ("................", "................", ".......#........", ".......#.##.....", ".......####.....", ".......#........", "....#..#........", "....#.###.......",
               "..#########.....", "..#.......###...", ".#...........##.", ".#.#.#.#.#.#..#.", "..#..........#..", "...#.......##...", "....#######.....", "................")


def wood_carving(what: str) -> Tile:
    """Lines cut into wood by a bored crew. Each cut is dark, and the wood catches light along its lower edge, so it looks sunk on any plank."""
    cut: set[tuple[int, int]] = set()
    slash: set[tuple[int, int]] = set()   # a scratch, too shallow to catch light
    if what == "ship":
        cut = {(x, y) for y, row in enumerate(CARVED_SHIP) for x, c in enumerate(row) if c == "#"}
    elif what == "tally":   # no two strokes are the same length
        for x, y0, y1 in ((3, 1, 8), (6, 1, 7), (9, 0, 7), (12, 1, 7), (3, 10, 15), (6, 9, 14), (9, 10, 14)):
            cut |= {(x, y) for y in range(y0, y1)}
        slash = {(2 + i, 6 - i // 3) for i in range(12)}
    else:   # two names, each of two of our own signs
        for sign, x0, y0 in (("mountain", 1, 1), ("helm", 9, 1), ("gear", 1, 9), ("flame", 9, 9)):
            cut |= {(x0 + x, y0 + y) for y, row in enumerate(RUNES[sign]) for x, c in enumerate(row) if c == "#"}
    rows = ["".join("k" if (x, y) in cut else "s" if (x, y) in slash else "h" if (x, y - 1) in cut else "." for x in range(N)) for y in range(N)]
    return Tile(rows, {".": rgba((0.1, 0.06, 0.03), 0), "k": rgba((0.085, 0.045, 0.022), 0.80), "s": rgba((0.085, 0.045, 0.022), 0.62), "h": rgba((0.95, 0.76, 0.50), 0.36)})


CARVINGS = ("ship", "tally", "names")
# An upright hammer over a bucket, the sign of a crew and of no empire. It hangs from a pole in the top row.
CREW_SIGN = ("................", "....########....", "....########....", "....########....", ".......##.......", ".......##.......", ".......##.......", "................",
             "......####......", ".....#....#.....", "....########....", ".....######.....", ".....######.....", "......####......", "................", "................")


def crew_cloth() -> Tile:
    """Crimson weave with a pale sign, plain as that of a tavern; darker down both hems, and cut into three tongues below."""
    weave = red_canvas(False, "crimson")
    rows = [list(row) for row in weave.rows]
    for y in range(N):
        for x in range(N):
            if CREW_SIGN[y][x] == "#":
                rows[y][x] = "s" if (x + y) % 5 else "t"
            elif x in (1, 14):
                rows[y][x] = "a"
        rows[y][0] = rows[y][15] = "."
    for x in (5, 10):
        rows[15][x] = "."
    return Tile(["".join(r) for r in rows], weave.inks | {".": (0, 0, 0, 0), "s": rgba((0.87, 0.80, 0.66)), "t": rgba((0.80, 0.73, 0.59))})


def chalk_marks(k: int) -> Tile:
    """Strokes in fives, two pixels clear of the edge; a sleeve has gone over some of them."""
    rows = [["." for _ in range(N)] for _ in range(N)]
    noise = lambda x, y: (x * 73 + y * 151 + x * y * 37 + k * 59) % 97 / 97
    if k != 1:   # a smear that thins out to its edge
        for y in range(8, 14):
            for x in range(6, 14):
                near = 1 - ((x - 10) / 4.5) ** 2 - ((y - 11) / 3.2) ** 2
                if near > 0 and noise(x, y) < 0.35 + 0.6 * near:
                    rows[y][x] = "2" if near > 0.55 else "1"
    for x0, y0, count, high, crossed in ([(3, 4, 4, 8, True)], [(3, 2, 4, 5, True), (3, 9, 2, 5, False)], [(3, 3, 4, 9, False)])[k]:
        for i in range(count):
            for y in range(y0, y0 + high):
                worn = noise(3 * i, y) + (0.22 * i if k == 2 else 0)
                rows[y][x0 + 3 * i] = "s" if worn < 0.7 else "m" if worn < 1.05 else "w"
        if crossed:
            for i in range(12):
                rows[y0 + high - 2 - i * (high - 3) // 11][x0 - 1 + i] = "t"
    chalk = (0.84, 0.81, 0.75)
    return Tile(["".join(r) for r in rows], {".": rgba(chalk, 0), "1": rgba(chalk, 0.07), "2": rgba(chalk, 0.13), "w": rgba(chalk, 0.32), "m": rgba(chalk, 0.52), "s": rgba(chalk, 0.74), "t": rgba((0.89, 0.87, 0.80), 0.92)})


def ember_plate(heat: int) -> Tile:
    """Dark plate split by lava seams. Heat 0 is cold, 1 dull red, 2 orange, 3 white hot.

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
    return solid(g, "basalt", METAL, {"s": rgba(s), "t": rgba(t)})


def ember_seam() -> Tile:
    """Dark plate over one unbroken line of heat near its foot."""
    g = Grid().box((0, 16), (0, 1), "e").box((0, 1), (0, 12), "d").box((15, 16), (0, 12), "a").rivets((2, 2), (12, 2))
    g.box((4, 11), (6, 7), "d").box((7, 13), (8, 9), "b")
    g.box((0, 16), (12, 13), "a").box((0, 16), (13, 14), "t").box((0, 16), (14, 15), "s").box((0, 16), (15, 16), "a")
    return solid(g, "basalt", METAL, {"s": rgba((0.86, 0.30, 0.04)), "t": rgba((1.0, 0.60, 0.14))})


def ember_seam_end() -> Tile:
    return solid(Grid().plate((0, 16), (0, 16)).rivets((2, 2), (12, 2), (2, 12), (12, 12)).box((5, 11), (6, 7), "d").box((6, 12), (9, 10), "b"), "basalt")


# The eight signs of the dwarves, six squares wide and high; a square is two pixels.
RUNES: dict[str, tuple[str, ...]] = {
    "flame": ("..#...", "..##..", ".####.", ".#####", "######", ".####."),
    "helm": ("#....#", "##..##", "######", "######", ".####.", "..##.."),
    "shield": ("######", "######", "######", "######", ".####.", "..##.."),
    "keep": ("#.##.#", "######", "######", ".####.", ".####.", "######"),
    "gear": ("..##..", ".####.", "##..##", "##..##", ".####.", "..##.."),
    "mountain": ("..##..", "..##..", ".####.", ".####.", "######", "######"),
    "pickaxe": (".####.", "######", "#.##.#", "..##..", "..##..", "..##.."),
    "bell": ("..##..", ".####.", ".####.", ".####.", "######", "..##.."),
}
RUNE_DARK, RUNE_LIT = (14 / 255, 12 / 255, 12 / 255), (1.0, 0.55, 0.12)


def rune_plate(sign: str = "", lit: bool = False, glow_only: bool = False) -> Tile:
    """Dark iron plate with a thin bronze edge and a sign cut into it; without a sign for the other sides, or the lit sign alone for the layer that shines."""
    g = Grid("-") if glow_only else Grid().plate((1, 15), (1, 15)).box((0, 16), (0, 1), "t").box((0, 1), (0, 16), "t").box((15, 16), (0, 16), "u").box((1, 16), (15, 16), "u")
    for y, row in enumerate(RUNES.get(sign, ())):
        for x, square in enumerate(row):
            if square == "#":
                g.box((2 + 2 * x, 4 + 2 * x), (2 + 2 * y, 4 + 2 * y), "z")
    r, green, b = BASE["bronze"]
    inks = {"-": (0, 0, 0, 0), "t": rgba((1.15 * r, 1.15 * green, 1.15 * b)), "u": rgba((0.75 * r, 0.75 * green, 0.75 * b)), "z": rgba(RUNE_LIT if lit else RUNE_DARK)}
    return Tile(g.rows(), inks) if glow_only else solid(g, "warm_iron", METAL, inks)


SLAG = {"a": (31, 27, 25, 255), "b": (28, 24, 23, 255), "c": (37, 32, 29, 255), "e": (22, 19, 18, 255), "d": (20, 17, 16, 255), "i": (18, 15, 15, 255)}   # half as light as the hull's iron


def _slag() -> Grid:
    """Slow grain in broad patches that run on across the edge."""
    g = Grid("a")
    for x, y, w, h, ink in ((2, 1, 6, 2, "b"), (12, 3, 7, 3, "c"), (5, 7, 5, 2, "c"), (13, 9, 6, 2, "b"), (3, 12, 6, 3, "b"), (9, 14, 5, 3, "c")):
        g.box((x, x + w), (y, y + h), ink)
    return g


def rune_inlay(glow: str) -> Tile:
    """Hot from the heart outwards in hard steps, inside a dark seam that keeps the blocks of a large sign apart. At rest only the seam shows, faintly; dark, it is cold slag."""
    g = (_slag() if glow == "dark" else Grid("a")).box((0, 16), (0, 1), "e").box((0, 1), (0, 16), "e").box((15, 16), (0, 16), "d").box((0, 16), (15, 16), "d").dots("i", (15, 15))
    if glow == "dark":
        return Tile(g.rows(), SLAG)
    if glow == "dull":
        return Tile(g.rows(), {k: tuple(v) + (255,) for k, v in {"a": (102, 19, 11), "e": (88, 16, 10), "d": (80, 15, 9), "i": (76, 14, 9)}.items()})
    g.box((3, 13), (3, 13), "b").box((5, 11), (5, 11), "c")
    g.dots("f", (11, 2), (13, 6), (2, 9), (5, 13)).dots("g", (4, 3), (8, 4), (12, 11), (9, 12)).dots("h", (6, 6), (9, 7), (10, 8), (7, 9))
    colors = {"e": (150, 48, 8), "d": (120, 38, 6), "i": (96, 30, 5), "a": (214, 88, 14), "b": (244, 120, 24), "c": (255, 152, 44), "f": (184, 75, 12), "g": (209, 103, 20), "h": (255, 186, 84)}
    return Tile(g.rows(), {k: v + (255,) for k, v in colors.items()})


def ember_line(glow: str) -> Tile:
    """The inlay without its seam: lit, only a slow grain that runs on across the edge, so blocks in a row are one unbroken line."""
    if glow == "dull":
        return Tile(Grid("a").rows(), {"a": (102, 19, 11, 255)})
    return Tile(_slag().rows(), SLAG if glow == "dark" else {"a": (255, 140, 30, 255), "b": (250, 132, 27, 255), "c": (255, 148, 38, 255)})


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
    return solid(g, "iron_dark", METAL, {"o": rgba((0.86, 0.36, 0.04)), "p": rgba((0.98, 0.55, 0.10)), "q": rgba((1.0, 0.76, 0.30))})


def hearth_window_joined(joined: int) -> Tile:
    """The lattice runs on; an iron frame holds it all around."""
    alone = hearth_window()
    g = Grid()
    g.g = [list(row) for row in alone.rows]
    for y in range(N):
        for x in range(N):
            depth, side = _edge(joined, x, y)
            if depth < 2:
                g.dots(("d" if side in ("up", "left") else "b") if depth == 0 else "a", (x, y))
    return Tile(g.rows(), alone.inks)


# --- Ilora -----------------------------------------------------------------------------------------


def white_ceramic() -> Tile:
    """Large glazed plate with clipped corners; four of them leave a small diamond. A thin joint, one soft step beside it, and nothing on the plate itself."""
    g = _calm_plate()
    for x, y in ((0, 0), (1, 0), (0, 1), (30, 0), (29, 0), (30, 1), (0, 30), (0, 29), (1, 30), (30, 30), (29, 30), (30, 29)):
        g.dots("b", (x, y))
    return solid(g, "ceramic", CERAMIC)


GOLD_LINE = {"g": rgba((0.89, 0.77, 0.47)), "f": rgba((0.64, 0.56, 0.35))}


def soft_ceramic() -> Tile:
    """The same plate a little greyer, for a few quiet fields on a wide white deck."""
    rows, inks = white_ceramic()
    return Tile(rows, {k: (*(round(v * 0.92) for v in ink[:3]), ink[3]) for k, ink in inks.items()})


def coarse_ceramic() -> Tile:
    """The white plate in the 16 pixels of the glass that it frames, until that glass is drawn anew. Large and glazed, with clipped corners; four of them leave a small diamond."""
    g = Grid().plate((0, 16), (0, 16)).dots("b", (0, 0), (14, 0), (0, 14), (14, 14)).dots("e", (1, 1))
    return solid(g.box((3, 7), (3, 4), "d").box((3, 4), (4, 6), "d").box((10, 13), (12, 13), "b"), "ceramic", CERAMIC)


def gilded_ceramic() -> Tile:
    """The white plate with a gold line threaded through one small diamond."""
    g = _calm_plate()
    g.box((0, 32), (14, 16), "g").box((0, 32), (16, 17), "f")
    for y in range(32):
        reach = 6.5 - abs(y - 15.5)   # a clean slanted edge, its lower side in shadow
        for x in range(32):
            if (d := reach - abs(x - 15.5)) >= 0:
                g.dots("c" if d >= 3 else "f" if y > 15 and d < 1 else "g", (x, y))
    return solid(g, "ceramic", CERAMIC, GOLD_LINE)


def smooth(base: str, steps: tuple[float, ...] = (0.7, 0.8, 1.0, 1.05, 1.1)) -> Tile:
    """Smooth metal or lacquer with one fine line around each block: a hair lighter above and left, a little darker below and right."""
    g = Grid().box((0, 16), (0, 1), "d").box((0, 1), (0, 16), "d").box((15, 16), (0, 16), "b").box((0, 16), (15, 16), "b")
    return solid(g, base, steps)


def polished(base: str) -> Tile:
    """The same in 32 pixels: the line is half as wide, with a soft step inside it."""
    g = Grid(size=32).box((30, 31), (0, 31), "b").box((0, 31), (30, 31), "b").box((0, 32), (0, 1), "e").box((0, 1), (0, 32), "e").box((31, 32), (0, 32), "a").box((0, 32), (31, 32), "a")
    return solid(g, base, (0.76, 0.93, 1.0, 1.0, 1.06))


def light_band() -> Tile:
    """Pale blue-white light, nearly even: no crystal and no arrow, for it leads nowhere."""
    g = Grid("d")
    for x, y, long in ((1, 5, 5), (9, 7, 4), (4, 10, 6), (12, 4, 3), (0, 12, 3)):
        g.box((x, x + long), (y, y + 1), "c")
    return Tile(g.rows(), {"c": rgba((0.80, 0.92, 1.0)), "d": rgba((0.90, 0.97, 1.0))})


# The blue band from unlit to full. By night the unlit one is as dark as what surrounds it, so the first steps are close to it; full is the blue of a lit crystal panel.
BLUE_BAND = ((0.21, 0.28, 0.39), (0.20, 0.33, 0.47), (0.19, 0.39, 0.55), (0.18, 0.45, 0.62), (0.18, 0.51, 0.69), (0.19, 0.58, 0.76))


# The gold one: the lamps behind windows of a feast, a little darker than white light, so that it stays gold beside the blue.
GOLD_BAND = ((0.34, 0.29, 0.22), (0.45, 0.36, 0.22), (0.57, 0.44, 0.23), (0.69, 0.52, 0.24), (0.81, 0.60, 0.26), (0.92, 0.69, 0.30))


def colored_light_band(color: tuple[float, float, float]) -> Tile:
    """Even light: no dashes, which would read as the marking of a road."""
    return Tile(Grid("d").rows(), {"d": rgba(color)})


def night_blue() -> Tile:
    """Deep blue lacquer for walls beside the pearl: short dashes in three close shades, a light line above and a dark one below and right.
    Lighter than it needs to be by day, for under lamps a darker blue is black."""
    shades = {"a": (53, 85, 172), "b": (57, 91, 185), "c": (45, 70, 143), "d": (51, 82, 165), "e": (57, 90, 178), "f": (46, 75, 154), "g": (40, 64, 133), "h": (37, 61, 123), "i": (42, 66, 133), "j": (46, 72, 143), "k": (36, 56, 113)}
    return Tile(["aabbbbbbbbbbbbbc", "ddddddddeedddddc", "ddddeeeeffdddddc", "fffddddddddddddc", "ffddddddeeeedddc", "ffffdddddddddddc", "ffddddddfffdfffc", "ddddffdddddddddc", "ddddddddfffdeeec", "ddddddddddddfffg", "fffdddddfffdffdc", "fffffffdddddfffc", "ddddffffeeeefffg", "ffddffddffffdddc", "dddddddddddddddc", "hhhijjjjiiiiiiik"], {k: (*c, 255) for k, c in shades.items()})


def _lozenges() -> Grid:
    """The red band's ground: two plain lozenges in the lacquer's own color."""
    g = Grid("c", 32)
    for x in range(32):
        for y in range(32):
            if abs(x % 16 - 7.5) + abs(y - 15.5) <= 6:
                g.dots("d", (x, y))
    return g


def vermilion_inlay() -> Tile:
    """Red lacquer between two gold lines, with plain lozenges in the lacquer's own color."""
    g = _lozenges().box((0, 32), (0, 2), "g").box((0, 32), (2, 3), "b").box((0, 32), (29, 30), "b").box((0, 32), (30, 32), "f")
    return solid(g, "vermilion", (0.66, 0.84, 1.0, 1.18, 1.34), GOLD_LINE)


def vermilion_inlay_slab() -> Tile:
    """Two complete half-height bands, so either half of a slab shows both gold lines."""
    g = Grid("c", 32)
    for y in (0, 16):
        g.box((0, 32), (y, y + 2), "g").box((0, 32), (y + 2, y + 3), "b").box((0, 32), (y + 13, y + 14), "b").box((0, 32), (y + 14, y + 16), "f")
        for x in range(32):
            for j in range(16):
                if abs(x % 16 - 7.5) + abs(j - 7.5) <= 3:
                    g.dots("d", (x, y + j))
    return solid(g, "vermilion", (0.66, 0.84, 1.0, 1.18, 1.34), GOLD_LINE)


def _calm_plate() -> Grid:
    """A plate in 32 pixels with nothing on it: a thin light line above and left, a thin joint below and right with one soft step before it."""
    g = Grid(size=32).box((0, 32), (0, 1), "d").box((0, 1), (0, 32), "d").box((30, 31), (0, 32), "b").box((0, 32), (30, 31), "b")
    return g.box((31, 32), (0, 32), "a").box((0, 32), (31, 32), "a")


DUSK = (0.74, 0.92, 1.0, 1.08, 1.20)   # the steps of the dark hull, its windows included


def dusk_rib() -> Tile:
    """Blue-grey stone in two long ribs per block, for joints, undersides and frames."""
    g = Grid(size=32)
    for y in (0, 16):
        for row, ink in ((0, "e"), (1, "d"), (14, "b"), (15, "a")):
            g.box((0, 32), (y + row, y + row + 1), ink)
    g.box((7, 8), (2, 14), "b").box((23, 24), (18, 30), "b")
    return solid(g, "dusk", (0.70, 0.88, 1.0, 1.08, 1.20))


def dusk_plate() -> Tile:
    """Dark hull plate, quieter than the rib: one thin joint per block and nothing else."""
    return solid(_calm_plate(), "dusk_dark", DUSK)


def midnight_plate() -> Tile:
    """A quiet dark wall with a breath of violet: nothing but a thin joint, half a pixel of the older tiles, and one soft step before it. Lit it is nearly black; under weak lamps the hull's own plate is all black."""
    return solid(Grid(size=32).box((30, 31), (0, 31), "b").box((0, 31), (30, 31), "b").box((31, 32), (0, 32), "a").box((0, 32), (31, 32), "a"), "midnight", (0.90, 0.965, 1.0, 1.0, 1.0))


# Lights of a dark window by pattern: deck, slot and color (w white, l blue, g warm gold, o unlit). Decks and slots line up from block to block.
_LAMPS = ("ll/..", "../wl", "gg/..", "oo/ll", "../oo", "lw/..")
_LAMP_INKS = {"w": (0.90, 0.98, 1.0), "l": (0.36, 0.76, 0.94), "g": (1.0, 0.80, 0.42), "o": (0.09, 0.16, 0.24)}


def dusk_window(pattern: int, lights_only: bool = False) -> Tile:
    """Dark plate with lights side by side on two decks; or those lights alone, for the layer that shines in the dark."""
    g = Grid("-" if lights_only else "c", 32)
    if not lights_only:
        for y, ink in ((0, "d"), (15, "b"), (16, "d"), (30, "b"), (31, "a")):
            g.box((0, 32), (y, y + 1), ink)
    for row, deck in enumerate(_LAMPS[pattern].split("/")):
        for slot, ink in enumerate(deck):
            if ink != "." and not (lights_only and ink == "o"):
                x, y = 2 + 16 * slot, 4 + 16 * row
                g.box((x, x + 12), (y, y + 8), ink)
    inks = {k: rgba(v) for k, v in _LAMP_INKS.items()} | {"-": (0, 0, 0, 0)}
    return Tile(g.rows(), inks) if lights_only else solid(g, "dusk_dark", DUSK, inks)


def gallery_window(lights: str, kind: str = "", lights_only: bool = False) -> Tile:
    """Calm dark plate with two small lights in a row; the row runs on evenly from block to block. In some the `left` or `right` one is out, or one is `bright`."""
    g = Grid("-", 32) if lights_only else _calm_plate()
    ink = {"white": "w", "blue": "l", "amber": "g"}[lights]
    out = "-" if lights_only else "o"
    g.box((4, 14), (12, 20), out if kind == "left" else ink).box((18, 28), (12, 20), out if kind == "right" else "h" if kind == "bright" else ink)
    warm = tuple(1 - 0.45 * (1 - c) for c in _LAMP_INKS[ink])
    inks = {ink: rgba(_LAMP_INKS[ink]), "o": rgba(_LAMP_INKS["o"]), "h": rgba(warm), "-": (0, 0, 0, 0)}
    return Tile(g.rows(), inks) if lights_only else solid(g, "dusk_dark", DUSK, inks)


# From dark to full: the crystal of a conduit, and the bright heart along its back.
CONDUIT = (((0.07, 0.13, 0.22), (0.10, 0.18, 0.29)), ((0.10, 0.32, 0.48), (0.17, 0.47, 0.64)), ((0.15, 0.55, 0.76), (0.42, 0.82, 0.95)), ((0.30, 0.76, 0.94), (0.84, 0.98, 1.0)))


def crystal_facet() -> Tile:
    """Cut crystal seen close: clear bands from edge to edge."""
    g = Grid("c")
    for y in range(N):
        g.dots("d", ((y + 2) % N, y), ((y + 3) % N, y), ((y + 10) % N, y)).dots("e", ((y + 4) % N, y)).dots("b", ((y + 12) % N, y), ((y + 13) % N, y))
    return solid(g, "sapphire", GEM)


# How a crystal blade looks from its glowing root to its clear end: how far up, colour, and how much of what is behind it hides.
BLADE_LOOK = ((0.0, (0.94, 1.0, 1.0), 0.97), (0.25, (0.82, 0.98, 1.0), 0.93), (0.42, (0.50, 0.89, 0.95), 0.82), (0.55, (0.24, 0.71, 0.83), 0.70), (1.0, (0.05, 0.36, 0.54), 0.56))
BLADE_SPAN = {"bud": (0.0, 1.0), "foot": (0.0, 0.55), "shaft": (0.55, 0.55), "shoulder": (0.55, 0.8), "tip": (0.8, 1.0)}   # what of it each piece shows
FACETS = ((0, 5, 0.94, 1), (5, 6, 1.32, 1), (6, 11, 1.10, 0), (11, 12, 0.72, 2), (12, 16, 0.80, 2))   # from, to, how bright, and by how much its steps are set off


def crystal_blade(part: str) -> Tile:
    """Clear crystal of a blade in three broad facets. Its light climbs from a white root to a deep, clear end in steps, which every facet takes elsewhere;
    the middle piece is the same from end to end, so that a tall blade shows no joint."""
    low, high = BLADE_SPAN[part]
    stone = 2 if low == 0 else 0          # so much of the root stands in its foot
    inks: dict[tuple[float, float], str] = {}
    g = Grid()
    for y in range(N):
        for a, b, bright, off in FACETS:
            up = 0.0 if low == high else min(max((N - 1 - y - off - stone) // 2 * 2 / (N - 2 - stone), 0.0), 1.0)
            g.box((a, b), (y, y + 1), inks.setdefault((round(low + (high - low) * up, 4), bright), chr(ord("A") + len(inks))))
    look = {}
    for (at, bright), ink in inks.items():
        (h0, c0, a0), (h1, c1, a1) = next((p, q) for p, q in zip(BLADE_LOOK, BLADE_LOOK[1:]) if at <= q[0])
        k = (at - h0) / (h1 - h0)
        glow = 1 - min(at / BLADE_LOOK[-2][0], 1.0)           # the white root shows its facets hardly at all
        shade = bright + (1 - bright) * 0.8 * glow
        look[ink] = rgba(tuple((u + (v - u) * k) * shade for u, v in zip(c0, c1)), a0 + (a1 - a0) * k)
    return Tile(g.rows(), look)


def conduit_bed() -> Tile:
    return solid(Grid(), "dusk_dark")


def conduit(glow: int, heart: bool) -> Tile:
    """Plain, so that the pieces of a line meet without a mark; its form comes from the model."""
    return Tile(Grid("u").rows(), {"u": rgba(CONDUIT[glow][heart])})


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


# The faces of one large cut crystal in one picture, 32 pixels to a block: from and to, across and down.
GUN_CRYSTAL = {"back": ((0, 42), (0, 42)), "side": ((42, 64), (0, 42)), "top": ((0, 42), (42, 64))}


def gun_crystal() -> Tile:
    """The crystal on a small gun, cut like `crystal_panel` but each face as one stone: a light edge, wide bevels, and a table in two facets
    with a glint."""
    g = Grid("c", 64)
    for (x0, x1), (y0, y1) in GUN_CRYSTAL.values():
        w, h = x1 - x0, y1 - y0
        rim = min(w, h) // 6
        for y in range(h):
            for x in range(w):
                left, right, up, down = x, w - 1 - x, y, h - 1 - y
                d = min(left, right, up, down)
                if d == 0:
                    ink = "e"
                elif d < rim:
                    ink = "d" if up == d else "a" if down == d else "c" if left == d else "b"
                elif d == rim:
                    ink = "e" if up == d or left == d else "b"
                else:
                    lean = (x - w // 2) + (y - h // 2) // 2   # the table breaks along one steep line
                    ink = "d" if lean < 0 else "c"
                g.dots(ink, (x0 + x, y0 + y))
        mid, high = x0 + w // 2, y0 + h // 2 + 1
        for k in range(-(min(w, h) // 10), min(w, h) // 10 + 1):
            g.dots("e", (mid + k, high - k), (mid + k + 1, high - k)).dots("d", (mid + k + 3, high - k), (mid + k + 4, high - k))
    return solid(g, "clear_blue", GEM)


def crystal_panel_slab(lit: bool) -> Tile:
    """Two low step-cut stones, one for each half of a slab."""
    g = Grid("c")
    for y in (0, 8):
        g.box((0, 16), (y, y + 1), "a").box((0, 16), (y + 7, y + 8), "a").box((1, 15), (y + 1, y + 2), "d").box((1, 15), (y + 6, y + 7), "b")
        g.box((0, 1), (y, y + 8), "a").box((15, 16), (y, y + 8), "a").box((14, 15), (y + 2, y + 7), "b").box((3, 13), (y + 2, y + 3), "e")
        g.dots("e", (7, y + 5), (8, y + 4)).dots("d", (8, y + 5), (9, y + 4))
    return solid(g, "sapphire" if lit else "sapphire_off", GEM)


def crystal_panel() -> Tile:
    return solid(_cut_gem(), "sapphire", GEM)


def crystal_panel_off() -> Tile:
    return solid(_cut_gem(), "sapphire_off", GEM)


def crystal_panel_hot(tone: str) -> Tile:
    return solid(_cut_gem(), f"crystal_{tone}", (0.70, 0.86, 1.0, 1.08, 1.15))


# A thin glint runs up to the right through three blocks of a large pane, past their corner. A piece of it is drawn where the sheet has
# a set of neighbours that never shows: one corner without a side. `client/JoinedBlocks.java` picks the block and the piece.
GLINTS = {16: ((8, 16), (20, 21, 26)), 32: ((0, 11), (4, 5, 10)), 64: ((5, 13), (20, 21, 26))}   # columns it covers, and its diagonals x + y


def crystal_panel_joined(alone: Tile, joined: int) -> Tile:
    """One piece of a single large stone: bevels along its outer edges, a glint where its light corner is, and very faint long glints inside."""
    (first, last), diagonals = GLINTS.get(joined, ((0, 0), ()))
    if diagonals:
        joined = 255
    elif not joined & 15:
        return alone
    g = Grid("c")
    for y in range(N):
        for x in range(N):
            depth, side = _edge(joined, x, y)
            if depth == 0:
                g.dots("a", (x, y))
            elif depth < 4:
                g.dots({"up": "d", "left": "c"}.get(side, "b"), (x, y))
            elif depth == 4 and side in ("up", "left"):
                g.dots("e" if side == "up" else "d", (x, y))
            elif first <= x < last and x + y in diagonals:
                g.dots("f", (x, y))
    if not joined & 0b1001:
        g.dots("e", (6, 9), (7, 8), (8, 7), (9, 6)).dots("d", (7, 10), (8, 9), (9, 8), (10, 7))
    return Tile(g.rows(), alone.inks | {"f": _mix(alone.inks["c"], alone.inks["d"], 0.45)})


def crystal_panel_half(lit: bool) -> Tile:
    """The same stone moved half a block aside, for the narrow sides of upright slabs."""
    whole = crystal_panel() if lit else crystal_panel_off()
    return Tile([row[8:] + row[:8] for row in whole.rows], whole.inks)


PETAL = {"calm": ((0.10, 0.45, 0.66), (0.22, 0.70, 0.88), (0.52, 0.90, 0.98), (0.86, 1.0, 1.0)),
         "amber": ((0.62, 0.22, 0.01), (0.92, 0.42, 0.02), (1.0, 0.62, 0.14), (1.0, 0.90, 0.60)),
         "gold": ((0.84, 0.50, 0.03), (0.99, 0.72, 0.07), (1.0, 0.90, 0.40), (1.0, 1.0, 0.86))}


def petal_glass(tone: str, glint: bool = False) -> Tile:
    """Clear crystal in three tall blades that run on from block to block; the same drawing in cyan, amber or gold.

    The blockstate gives a few blocks, picked by position, the one with a glint, so tall wings show no stripes.
    """
    g = Grid("v")
    for x0, x1 in ((0, 5), (5, 11), (11, 16)):
        g.box((x0, x0 + 1), (0, 16), "w").box((x1 - 1, x1), (0, 16), "u")
    if glint:
        for i in range(4):
            g.dots("x", (6 + i, 9 - i)).dots("w", (6 + i, 10 - i))
    deep, body, light, white = PETAL[tone]
    return Tile(g.rows(), {"u": rgba(deep, 0.90), "v": rgba(body, 0.78), "w": rgba(light, 0.90), "x": rgba(white, 0.92)})


def petal_glass_joined(tone: str, glint: bool, joined: int) -> Tile:
    """The blades run on; a cut edge catches the light around the whole crystal."""
    alone = petal_glass(tone, glint)
    out = alone.pixels()
    white = rgba(PETAL[tone][3], 0.92)
    for y in range(N):
        for x in range(N):
            depth, _ = _edge(joined, x, y)
            if depth < 2:
                out[y][x] = _mix(out[y][x], white, 0.75 if depth == 0 else 0.25)
    return _drawn(out)


VEIN = {"calm": (0.02, 0.21, 0.36), "amber": (0.40, 0.09, 0.0), "gold": (0.62, 0.27, 0.0)}
# Strokes of each piece of a vein: where one starts at the foot of the block, in quarters of its width, and which way it leans.
VEINS: dict[str, tuple[tuple[int, int], ...]] = {
    **{f"left_{k}": ((5 - k, -1),) for k in range(1, 5)}, **{f"right_{k}": ((k - 1, 1),) for k in range(1, 5)},
    "point_down": ((2, -1), (2, 1)), "arms_down": ((1, -1), (3, 1)), "point_up": ((1, 1), (3, -1)), "arms_up": ((0, 1), (4, -1)),
}


def petal_glass_vein(vein: str, tone: str) -> Tile:
    """Petal glass with a dark stroke that climbs four blocks for each one it goes across, so stacked blocks draw one line."""
    base = petal_glass(tone)
    g = Grid()
    g.g = [list(row) for row in base.rows]
    for start, lean in VEINS[vein]:
        for y in range(N):   # y up from the foot; at the edge of its block the stroke thins to half, and the next block takes it up
            left = round(4 * (start + lean * (y + 0.5) / N) - 2)
            g.box((max(0, left), min(N, left + 4)), (15 - y, 16 - y), "z")
    return Tile(g.rows(), base.inks | {"z": rgba(VEIN[tone], 0.95)})


def crystal_window(joined: int, glow_only: bool = False) -> Tile:
    """One piece of a framed crystal of any size; `joined` says where it runs on, as in `_edge`.

    Rings follow the closed sides at a fixed distance, and a corner of the frame comes in by two steps.
    `glow_only` leaves the inner pane alone, for the layer that shines in the dark.
    """
    g = Grid("n")
    up, right, down, left = (bool(joined >> i & 1) for i in range(4))
    for y in range(N):
        for x in range(N):
            across = min(99 if left else x, 99 if right else 15 - x)
            along = min(99 if up else y, 99 if down else 15 - y)
            depth = min(_edge(joined, x, y)[0], (across // 2 + along // 2) * 2 - 6)
            g.dots("w" if depth < 0 else "f" if depth < 1 else "u" if depth < 3 else "v" if depth < 4 else "m" if depth < 9 else "v" if depth < 10 else "n", (x, y))
    rows = ["".join(k if k in "vmn" else "-" for k in row) for row in g.rows()] if glow_only else g.rows()
    return Tile(rows, {"-": (0, 0, 0, 0), "w": rgba(BASE["ceramic"]), "f": GOLD_LINE["f"], "u": rgba((0.10, 0.40, 0.60)), "v": rgba((0.22, 0.62, 0.82)), "m": rgba((0.40, 0.76, 0.90)), "n": rgba((0.50, 0.83, 0.94))})


def blossom_lamp() -> Tile:
    """Crystal flower of four split petals in a gold ring."""
    art = ["gggggggggggggggf", "gddddddccddddddf", "gdddlldccdlldddf", "gddlmmlcclmmlddf", "gdlmmmmllmmmmldf", "gdlmmmnllnmmmldf", "gddlmnnllnnmlddf", "gccclllsslllcccf",
           "gccclllsslllcccf", "gddlmnnllnnmlddf", "gdlmmmnllnmmmldf", "gdlmmmmllmmmmldf", "gddlmmlcclmmlddf", "gdddlldccdlldddf", "gddddddccddddddf", "ffffffffffffffff"]
    back, vein = rgba((0.10, 0.27, 0.42)), rgba((0.20, 0.45, 0.62))
    inks = {"d": back, "c": vein, "l": rgba((0.46, 0.82, 0.94)), "m": rgba((0.76, 0.95, 1.0)), "n": rgba((0.95, 1.0, 1.0)), "s": rgba((1.0, 0.86, 0.48))}
    return Tile(art, inks | GOLD_LINE)


# --- Solaric ---------------------------------------------------------------------------------------


def brass_plate() -> Tile:
    """Broad polished plate: a thin bright bevel, a faint band of light across it, and a rivet at the middle of its head and foot."""
    out = [[1.0] * FINE for _ in range(FINE)]
    for y in range(FINE):
        for x in range(FINE):
            depth, side = _edge(0, x, y, FINE)
            across = abs(x + y - 30) / 2
            if depth < 4:
                out[y][x] = {"up": (1.30, 1.16, 1.09, 1.04), "left": (1.16, 1.10, 1.05, 1.02), "right": (0.68, 0.84, 0.92, 0.97), "down": (0.60, 0.80, 0.90, 0.96)}[side][depth]
            elif across < 5:
                out[y][x] = 1.05 if across < 3 else 1.025
    for y in (5, 27):
        _knob(out, 16, y, 2.2, 0.30)
    return _tones(BASE["brass"], [[round(k / 0.05) * 0.05 for k in row] for row in out])   # few shades, as the game's own tiles have


def brass_window() -> Tile:
    """Four small lights in a brass frame, each brightest in its middle and deeper towards the bars."""
    frame, bar = {"up": (1.34, 1.14, 1.0), "left": (1.34, 1.14, 1.0), "right": (0.70, 0.86, 0.86), "down": (0.70, 0.86, 0.86)}, 0.74
    rim, warm, heart = (0.88, 0.46, 0.10), (0.98, 0.64, 0.20), (1.0, 0.82, 0.46)
    tones, light = [[bar] * FINE for _ in range(FINE)], {}
    for y in range(FINE):
        for x in range(FINE):
            depth, side = _edge(0, x, y, FINE)
            if depth < 3:
                tones[y][x] = frame[side][depth]
            elif all(3 <= v < 15 or 17 <= v < FINE - 3 for v in (x, y)):
                far = []
                for v in (x, y):
                    a, b = (3, 15) if v < 15 else (17, FINE - 3)
                    far.append(abs(v + 0.5 - (a + b) / 2) / ((b - a) / 2))
                t = max(far)
                top = y in (3, 17)
                a, b, k = (warm, rim, 1.0 if top else 0.45) if top or t > 0.88 else (heart, warm, 0.0 if t < 0.45 else 0.5 if t < 0.66 else 1.0)
                light[x, y] = rgba(tuple(p + (q - p) * k for p, q in zip(a, b)))
    out = [list(row) for row in _tones(BASE["brass"], tones).pixels()]
    for (x, y), color in light.items():
        out[y][x] = color
    return _drawn(out)


def brass_lantern() -> Tile:
    """Amber glass in a brass frame, for the shape of the game's own lantern: a side with its cap, the top below it, the chain on the right."""
    g = Grid("-", 32)
    g.box((2, 10), (0, 1), "h").box((2, 10), (1, 4), "b")                                                          # cap
    g.box((0, 12), (4, 18), "b").box((0, 11), (4, 5), "h").box((0, 1), (4, 18), "h").box((11, 12), (4, 18), "s").box((1, 12), (17, 18), "s")   # side
    g.box((2, 10), (6, 16), "o").box((3, 9), (7, 15), "p").box((4, 8), (9, 14), "q")
    g.box((0, 12), (18, 30), "b").box((1, 11), (19, 29), "s").box((2, 10), (20, 28), "b").box((2, 10), (20, 21), "h")   # top and bottom
    for y, end in ((4, 8), (12, 16), (20, 24)):   # links seen from the side, and between them links seen from the front
        g.box((23, 25), (y, y + 1), "h").box((23, 25), (y + 1, end), "b")
    for y, end in ((2, 4), (8, 12), (16, 20)):
        for x in (22, 25):
            g.box((x, x + 1), (y, end), "b")
            if y > 2:   # the first one goes on in the block above
                g.box((x, x + 1), (y, y + 1), "h")
    return Tile(g.rows(), {"-": (0, 0, 0, 0), "h": (214, 170, 88, 255), "b": (166, 122, 52, 255), "s": (104, 72, 30, 255), "o": (214, 104, 22, 255), "p": (250, 158, 46, 255), "q": (255, 206, 112, 255)})


def sash_glass(glint: bool) -> Tile:
    """Clear glass, hardly a tint. A window shows one short glint in its upper left corner, however large it is."""
    g = Grid("v", FINE)
    for k in range(8 if glint else 0):   # a broad soft line, and a thin one beside it
        g.dots("w", (8 + k, 15 - k), (9 + k, 15 - k))
        if 1 < k < 7:
            g.dots("x", (12 + k, 16 - k))
    return Tile(g.rows(), {"v": (205, 228, 238, 26), "w": (240, 250, 255, 90), "x": (240, 250, 255, 60)})


CURTAINS = {"white": (0.93, 0.90, 0.84), "red": (0.66, 0.15, 0.13), "blue": (0.27, 0.42, 0.62)}


def curtain(color: str) -> Tile:
    """Cloth in soft upright folds, wide and narrow in turn, light on their backs and shaded between."""
    folds = (0.80, 0.86, 0.94, 1.0, 1.02, 1.0, 0.94, 0.84, 0.88, 0.96, 1.01)   # one wide and one narrow, eleven pixels
    row = [folds[x * 33 // 32 % 11] for x in range(FINE)]
    return _tones(CURTAINS[color], [row] * FINE)


def red_canvas(seam: bool, base: str = "canvas") -> Tile:
    """Plain weave of threads two pixels wide; a seam is a stitched band along the middle, alike from either side."""
    g = Grid()
    for y in range(N):
        for x in range(N):
            over = (x // 2 + y // 2) % 2
            g.dots("d" if over and y % 2 == 0 else "b" if not over and x % 2 else "c", (x, y))
    if seam:
        g.box((0, 16), (6, 7), "a").box((0, 16), (7, 9), "e").box((0, 16), (9, 10), "a")
        for x in (1, 5, 10, 14):
            g.dots("b", (x, 7), (x, 8))
    return solid(g, base, (0.62, 0.90, 1.0, 1.10, 1.34))


def cream_plaster() -> Tile:
    """Lime plaster, almost flat: a few long trowel marks and no joint, so a wall stays calm."""
    g = Grid()
    for x, y, w, ink in ((1, 2, 6, "d"), (9, 4, 5, "b"), (12, 7, 6, "d"), (3, 8, 5, "b"), (6, 11, 7, "d"), (13, 13, 5, "b"), (2, 14, 4, "d")):
        g.box((x, x + w), (y, y + 1), ink)
    return solid(g, "cream", (0.88, 0.925, 1.0, 1.045, 1.07))


def oxblood_panel() -> Tile:
    """Painted timber: a frame around one sunk panel, dark under its upper edge and light along its lower one."""
    g = Grid("d").box((0, 16), (0, 1), "e").box((15, 16), (0, 16), "a").box((0, 16), (15, 16), "a")
    g.box((3, 13), (3, 13), "c").box((3, 13), (3, 4), "a").box((3, 4), (3, 13), "b").box((12, 13), (4, 13), "e").box((4, 13), (12, 13), "e")
    return solid(g, "oxblood", (0.60, 0.84, 1.0, 1.12, 1.38))


def clock_dial() -> Tile:
    """Warm white enamel with a faint sheen, calm behind the hands."""
    return _tones(BASE["enamel"], [[1.02 if abs(x + y - 22) < 4 else 0.985 if abs(x + y - 46) < 3 else 1.0 for x in range(FINE)] for y in range(FINE)])


def clock_hand() -> Tile:
    """Blued iron, lighter along one edge."""
    return _tones(BASE["iron_dark"], [[1.30 if min(x, y) == 0 else 1.12 if min(x, y) < 3 else 1.0 for x in range(FINE)] for y in range(FINE)])


def clock_rim() -> Tile:
    """The cast bronze round a clock, plain: its mesh gives it its shape."""
    return _tones(BASE["bronze"], _brushed())


CLEAR = {".": (0, 0, 0, 0)}


def fishing_net() -> Tile:
    """Thin rope in diamonds, a light knot where two cross."""
    g = Grid(".")
    for y in range(N):
        for x in range(N):
            if (x + y) % 8 == 0 or (x - y) % 8 == 0:
                g.dots("d" if (x + y) % 8 == (x - y) % 8 else "c" if (x + y) % 8 == 0 else "b", (x, y))
    return solid(g, "rope", extra=CLEAR)


def fishing_net_heap() -> Tile:
    """Many layers of the same net: strands over strands, dark between them."""
    g = Grid("a")
    for y in range(N):
        for x in range(N):
            if (x + y) % 4 == 0:
                g.dots("c", (x, y))
            if (x - 2 * y) % 8 == 1 or (x - y) % 8 == 3:
                g.dots("d" if (x + y) % 4 else "e", (x, y))
    return solid(g, "rope")


def fishing_net_float() -> Tile:
    """Cork, painted red above and left pale below; the net's floats show its first pixels."""
    g = Grid("c").box((0, 16), (0, 2), "r").box((0, 1), (0, 2), "R")
    return solid(g, "enamel", (0.6, 0.86, 1.0, 1.05, 1.1), {"r": rgba((0.70, 0.13, 0.10)), "R": rgba((0.82, 0.22, 0.16))})


# --- Forged metal of guns and hulls ---------------------------------------------------------------------

STEEL = (0.318, 0.325, 0.345)
# What heat does to bright steel, in steps small enough to run into each other: soot at the muzzle, straw, violet and blue where the charge burns.
TEMPER = {"black": (0.170, 0.170, 0.178), "soot": (0.215, 0.217, 0.227), "smoke": (0.265, 0.270, 0.285), "plain": STEEL,
          "warm": (0.332, 0.320, 0.315), "straw": (0.342, 0.308, 0.270), "violet": (0.292, 0.268, 0.300), "dusk": (0.250, 0.262, 0.330), "blue": (0.212, 0.245, 0.340)}
CREST = 4   # blocks across the cog set into a breech


def _metal_inks(base, steps=METAL) -> dict:
    lean = (-0.03, -0.015, 0.0, 0.01, 0.02)
    return {k: rgba((base[0] * s * (1 + w), base[1] * s, base[2] * s * (1 - w))) for k, s, w in zip("abcde", steps, lean)}


FORGED_STEPS = (0.60, 0.80, 1.0, 1.10, 1.42)


def _forged_field() -> list[str]:
    """Forged steel without a frame: a few long, faint hammer strokes that lead over the edge of the tile."""
    g = Grid("c")
    for x, y, long, ink in ((1, 3, 5, "d"), (9, 5, 4, "b"), (13, 11, 5, "d"), (4, 9, 4, "b"), (7, 13, 3, "d"), (3, 6, 2, "b"), (11, 8, 3, "d"), (0, 12, 3, "b"), (12, 2, 2, "b"), (6, 4, 2, "d")):
        g.box((x, x + long), (y, y + 1), ink)
    return g.rows()


FINE = 32   # pixels a side of the forged metals and planks, the standard (D-084)


def _tones(base, rows: list[list[float]]) -> Tile:
    """A tile from how bright each pixel is against `base`; shadows lean a little to blue, lights to red."""
    def ink(k: float) -> RGBA:
        lean = max(-0.03, min(0.02, 0.07 * (k - 1)))
        rgb = base[0] * k * (1 + lean), base[1] * k, base[2] * k * (1 - lean)
        if (over := max(rgb)) > 1:   # brighter than the screen can be: towards white, for a light cut off at its red turns olive
            rgb = tuple(c / over + (1 - c / over) * min(0.5, 0.8 * (over - 1)) for c in rgb)
        return rgba(rgb)
    known: dict[float, RGBA] = {}
    return _drawn([[known.setdefault(k, known.get(k) or ink(k)) for k in row] for row in rows])


# Faint long strokes of hammer and brush: x, y, length and tone. They lead over the edge of the tile and stay clear of each other.
STROKES = ((2, 6, 13, 1.03), (19, 3, 9, 0.97), (24, 11, 14, 1.025), (7, 13, 9, 0.97), (13, 19, 11, 1.03), (28, 22, 11, 0.975), (4, 26, 12, 1.025), (20, 28, 8, 0.97), (11, 9, 5, 0.98), (17, 24, 5, 1.02))


def _brushed(strokes=STROKES) -> list[list[float]]:
    out = [[1.0] * FINE for _ in range(FINE)]
    for x, y, long, tone in strokes:
        for i in range(long):
            out[y][(x + i) % FINE] = round(1 + (tone - 1) * (0.5 if i in (0, long - 1) else 1), 4)
    return out


# From the edge inwards: one bright or dark line, and two soft steps into the plate.
EDGES = {"up": (1.36, 1.12, 1.04), "left": (1.14, 1.05, 1.02), "right": (0.80, 0.93, 0.975), "down": (0.58, 0.82, 0.93)}
WORN = 1.56   # where hands and ropes have rubbed the edge bright


def _forged(joined: int) -> list[list[float]]:
    out = _brushed()
    up, right, _, left = (not joined >> i & 1 for i in range(4))
    for y in range(FINE):
        for x in range(FINE):
            depth, side = _edge(joined, x, y, FINE)
            if depth < 3:
                out[y][x] = EDGES[side][depth]
                along = x if side in ("up", "down") else y
                if depth == 0 and up and (side in ("up", "left") and left and 0 < along < 20 or side == "up" and right and 20 < along < 30):
                    out[y][x] = WORN
    return out


def _knob(out: list[list[float]], cx: float, cy: float, r: float, high: float) -> None:
    """A round head, lit from the upper left, in a soft shadow to the lower right."""
    for y in range(FINE):
        for x in range(FINE):
            dx, dy = x + 0.5 - cx, y + 0.5 - cy
            d, slant = math.hypot(dx, dy), (dx + dy) / (1.414 * r)
            if d <= r:
                out[y][x] = round(max(0.7, 1 + high * (0.55 - 1.1 * slant)), 3)
            elif math.hypot(dx - 1, dy - 1) <= r:
                out[y][x] = round(out[y][x] * 0.74, 3)


def forged_plate(joined: int, base) -> Tile:
    """A plate of any size with one thin lit and one thin dark edge, and nothing between its blocks. Hands and ropes have worn it brighter at
    its corners only: a mark inside every block would run along a rod like stitches."""
    return _tones(base, _forged(joined))


def forged_steel(joined: int, temper: str = "plain") -> Tile:
    return forged_plate(joined, TEMPER[temper])


def forged_riveted(joined: int, base) -> Tile:
    """The same with a rivet on each block along its edges; a strip one block wide has a single row, and a block alone, such as a tooth, none."""
    out = _forged(joined)
    up, right, down, left = (not joined >> i & 1 for i in range(4))
    if (up or right or down or left) and not (up and right and down and left):
        _knob(out, 16 if left == right else 8 if left else 24, 16 if up == down else 8 if up else 24, 3.0, 0.55)
    return _tones(base, out)


def bolted(joined: int, base) -> Tile:
    """A plate with one broad bolt head on each block, for the rings where a door or a flange is held."""
    out = _forged(joined)
    _knob(out, 16, 16, 6.2, 0.34)
    return _tones(base, out)


GRAIN = ((3, 7, 15, 1.03), (21, 12, 13, 1.025), (29, 5, 8, 0.98), (8, 17, 10, 0.97), (24, 21, 12, 0.965), (5, 25, 9, 0.975))


def strake(butt: bool, base, upright: bool = False) -> Tile:
    """One block of a long plank on a hull or a wall. Nothing is joined: its ends are open, and where a plank ends stands a `butt`."""
    out = _brushed(GRAIN)
    for y, tone in ((0, 1.12), (1, 1.05), (2, 1.02), (29, 0.95), (30, 0.84), (31, 0.58)):
        out[y] = [tone] * FINE
    if butt:
        for y in range(1, 31):
            out[y][0], out[y][1], out[y][2] = 0.60, 1.24, 1.06
        for y in (9, 22):
            _knob(out, 8, y, 2.6, 0.5)
    return _tones(base, [list(c) for c in zip(*out)] if upright else out)


def forged_hoop(joined: int, base, rivets: bool) -> Tile:
    """A band about a barrel, bordered only where it ends along the barrel; `joined` says so for each side."""
    out = _brushed()
    for i, side in enumerate(("up", "right", "down", "left")):
        if joined >> i & 1:
            continue
        lit = side in ("up", "left")
        lines = dict(enumerate((1.46, 1.20, 1.07) if lit else (0.52, 0.78, 0.92)))
        if not rivets:   # a fine turned groove beside the border
            lines |= {8: 0.78, 9: 1.10} if lit else {9: 0.78, 8: 1.10}
        for depth, tone in lines.items():
            for k in range(FINE):
                x, y = {"up": (k, depth), "down": (k, 31 - depth), "left": (depth, k), "right": (31 - depth, k)}[side]
                out[y][x] = tone
        for along in (8, 24) if rivets else ():
            at = 10 if lit else 22
            _knob(out, *((along, at) if side in ("up", "down") else (at, along)), 3.0, 0.85)
    return _tones(base, out)


def _in_crest(dx: float, dy: float) -> bool:
    """The ship's cog, eight broad teeth, a round hole and a boss in it, in pixels from its middle."""
    r, turn = math.hypot(dx, dy), math.degrees(math.atan2(dy, dx)) % 45
    return 14 <= r <= 23.5 or r < 7 or 23.5 < r <= 30 and abs(turn - 22.5) > 12


def cog_crest(row: int, column: int, temper: str = "blue") -> Tile:
    """One block of the ship's cog, brass let into the steel: a dark joint runs round it."""
    metal = lambda base, k: _tones(base, [[k]]).pixels()[0][0]
    steel, brass, dark = _brushed(), BASE["brass"], metal(TEMPER[temper], FORGED_STEPS[0])
    mid = CREST * FINE / 2 - 0.5
    inside = lambda x, y: _in_crest((x - mid) * 16 / FINE, (y - mid) * 16 / FINE)
    out = []
    for j in range(FINE):
        line = []
        for i in range(FINE):
            x, y = column * FINE + i, row * FINE + j
            if inside(x, y):
                near = lambda k: (not inside(x + k, y) or not inside(x, y + k))
                line.append(metal(brass, 0.60 if near(1) else 1.30 if near(-1) else 0.86 if near(2) else 1.10 if near(-2) else steel[j][i]))
            else:
                line.append(dark if any(inside(x + a, y + b) for a in (-1, 0, 1) for b in (-1, 0, 1)) else metal(TEMPER[temper], steel[j][i]))
        out.append(line)
    return _drawn(out)


HOOP_STEEL = tuple(0.82 * c for c in STEEL)
STRAKES = {"brass_strake": BASE["brass"], "dark_brass_strake": BASE["dark_brass"], "steel_strake": tuple(1.06 * c for c in STEEL)}


# One tile a line and sorted, so that two patches with new blocks do not clash.
TILES: dict[str, dict[str, Callable[[], Tile]]] = {
    "koldrun": {
        "aged_bronze": lambda: riveted_bronze("bronze_aged"),
        "aged_bronze_slab": aged_bronze_slab,
        "ale_foam": ale_foam,
        "amberglass": lambda: amberglass(0),
        "amberglass_edge": amberglass_edge,
        "amberglass_pane": lambda: amberglass(0, False),
        "blackened_iron": lambda: riveted_iron("black_iron"),
        "blackened_iron_slab": blackened_iron_slab,
        "gun_coil_plate": gun_coil_plate,
        **{f"gun_coil_winding_{glow}": (lambda glow=glow: gun_coil_winding(glow)) for glow in range(5)},
        "bronze_trim": bronze_trim,
        "clearglass": lambda: clearglass(0),
        "crew_cloth": crew_cloth,
        "ember_seam": ember_seam,
        "ember_seam_end": ember_seam_end,
        "faeglass": lambda: faeglass(0),
        "faeglass_edge": faeglass_edge,
        "veilglass": veilglass,
        "forged_iron": lambda: forged_iron(True),
        "hearth_window": hearth_window,
        "holdstone": holdstone,
        "holdstone_bricks": holdstone_bricks,
        **{f"{look}_{name}": (lambda draw=draw, look=look: by_fire(draw(), look)) for look in FIRE for name, draw in (("holdstone", holdstone), ("holdstone_bricks", holdstone_bricks))},
        "holdstone_pillar": holdstone_pillar,
        "holdstone_pillar_end": holdstone_pillar_end,
        "honeyglass": honeyglass,
        "honeyglass_end": honeyglass_end,
        "kettle_iron": lambda: forged_iron(False),
        "lantern_glass": lambda: lantern_glass(0),
        "lantern_side": lambda: shipped_tile("riveted_iron"),
        "leather": lambda: leather(1),
        "leather_cuff": lambda: leather(1.25),
        "leather_shade": lambda: leather(0.62),
        "mug_ale": lambda: mug_top(True),
        "mug_empty": lambda: mug_top(False),
        "pewter": pewter,
        "quenchglass": quenchglass,
        "quenchglass_end": quenchglass_end,
        "quenchglass_end_still": lambda: quenchglass_end(True),
        "quenchglass_glass": quenchglass_glass,
        "riveted_bronze": riveted_bronze,
        "riveted_iron": riveted_iron,
        "riveted_umber_bronze": lambda: dark_bronze(riveted_bronze().rows, (0.6, 0.86, 1.0, 1.16, 1.6)),
        "rune_plate": rune_plate,
        "shell_bronze": shell_bronze,
        "shell_foot": shell_foot,
        "shell_groove": shell_groove,
        "shell_iron": shell_iron,
        "dark_iron_ladder": dark_iron_ladder,
        "dark_iron_chain": dark_iron_chain,
        "dark_iron_lamp_chain": lambda: linked("dark_iron_lamp_chain", "steel", "chain_iron", (0.50, 0.78, 1.0, 1.22, 2.0)),
        "dark_iron_lamp": dark_iron_lamp,
        "tool_board": tool_board,
        "umber_bronze": lambda: dark_bronze(smooth("umber_bronze").rows, (0.6, 0.74, 1.0, 1.14, 1.3)),
        **{f"ember_plate_{h}": (lambda h=h: ember_plate(h)) for h in range(4)},
        **{f"chalk_marks_{k}": (lambda k=k: chalk_marks(k)) for k in range(3)},
        **{f"wood_carving_{what}": (lambda what=what: wood_carving(what)) for what in CARVINGS},
        **{f"rune_plate_{sign}{end}": (lambda sign=sign, end=end: rune_plate(sign, bool(end), end == "_glow")) for sign in RUNES for end in ("", "_lit", "_glow")},
        **{f"{name}_{glow}": (lambda draw=draw, glow=glow: draw(glow)) for name, draw in (("rune_inlay", rune_inlay), ("ember_line", ember_line)) for glow in ("dark", "dull", "lit")},
    },
    "ilora": {
        "blossom_lamp": blossom_lamp,
        "bore": lambda: Tile(Grid("u").rows(), {"u": rgba((0.05, 0.06, 0.08))}),
        "ceramic_plain": lambda: solid(Grid(), "ceramic", CERAMIC),
        "conduit_bed": conduit_bed,
        "coarse_ceramic": coarse_ceramic,
        "soft_ceramic": soft_ceramic,
        "seam_ceramic": lambda: Tile(Grid("u").rows(), {"u": rgba((0.467, 0.459, 0.448))}),   # the dark ground of the joints between large white plates
        "crystal_blade_bud": lambda: crystal_blade("bud"),
        "crystal_blade_foot": lambda: crystal_blade("foot"),
        "crystal_blade_shaft": lambda: crystal_blade("shaft"),
        "crystal_blade_shoulder": lambda: crystal_blade("shoulder"),
        "crystal_blade_tip": lambda: crystal_blade("tip"),
        "crystal_facet": crystal_facet,
        "crystal_panel": crystal_panel,
        "crystal_panel_half": lambda: crystal_panel_half(True),
        "crystal_panel_half_off": lambda: crystal_panel_half(False),
        "crystal_panel_off": crystal_panel_off,
        "crystal_panel_slab": lambda: crystal_panel_slab(True),
        "crystal_panel_slab_off": lambda: crystal_panel_slab(False),
        "crystal_window": lambda: crystal_window(0),
        "crystal_window_glow": lambda: crystal_window(0, True),
        "dusk_plate": dusk_plate,
        "dusk_rib": dusk_rib,
        "fiorwing_pale": lambda: Tile(Grid("p").rows(), {"p": rgba((0.84, 0.94, 0.98))}),   # one calm sheet, so no lines
        "fiorwing_pane": lambda: Tile(Grid("p").rows(), {"p": rgba((0.38, 0.68, 1.0))}),
        "gilded_ceramic": gilded_ceramic,
        "crystal_chain": lambda: linked("crystal_chain", "crystal", "chain_crystal", (0.80, 0.9, 1.0, 1.14, 1.24)),
        "crystal_chain_ring": lambda: linked("crystal_chain", "ring", "court_gold", (0.70, 0.86, 1.0, 1.08, 1.18)),
        "pearl_chain": lambda: linked("pearl_chain", "pearl", "pearl", (0.78, 0.9, 1.0, 1.04, 1.08)),
        "pearl_chain_ring": lambda: linked("pearl_chain", "ring", "court_gold", (0.70, 0.86, 1.0, 1.08, 1.18)),
        "gold_plain": lambda: solid(Grid(), "court_gold"),
        "gold_trim": lambda: polished("court_gold"),
        "gun_crystal": gun_crystal,
        "light_band": light_band,
        "midnight_plate": midnight_plate,
        "night_blue": night_blue,
        "vermilion_inlay": vermilion_inlay,
        "vermilion_inlay_slab": vermilion_inlay_slab,
        "vermilion_lacquer": lambda: polished("vermilion"),
        "vermilion_plain": lambda: solid(Grid(), "vermilion"),
        "pearl_ladder": pearl_ladder,
        "white_ceramic": white_ceramic,
        **{f"crystal_panel_{t}": (lambda t=t: crystal_panel_hot(t)) for t in ("amber", "gold")},
        "pearl_plain": lambda: Tile(Grid("p").rows(), {"p": rgba((0.886, 0.906, 0.961))}),   # as the pearl looks from afar
        "pearl_tiles_plain": lambda: Tile(Grid("p").rows(), {"p": rgba(pearl_tile.GREY)}),   # and the grey pearl of a floor, without its joints
        **{f"petal_glass_{t}{end}": (lambda t=t, end=end: petal_glass(t, bool(end))) for t in PETAL for end in ("", "_glint")},
        **{f"conduit_{part}_{k}": (lambda k=k, part=part: conduit(k, part == "heart")) for part in ("crystal", "heart") for k in range(4)},
        **{f"{name}_light_band_{k}": (lambda color=color: colored_light_band(color)) for name, band in (("blue", BLUE_BAND), ("gold", GOLD_BAND)) for k, color in enumerate(band)},
        **{f"dusk_window_{k}{end}": (lambda k=k, end=end: dusk_window(k, bool(end))) for k in range(len(_LAMPS)) for end in ("", "_lights")},
        **{f"gallery_window_{k}{v and '_'}{v}{end}": (lambda k=k, v=v, end=end: gallery_window(k, v, bool(end))) for k in ("white", "blue", "amber") for v in ("", "left", "right", "bright") for end in ("", "_lights")},
        **{f"petal_glass_vein_{v}_{t}": (lambda v=v, t=t: petal_glass_vein(v, t)) for v in VEINS for t in PETAL},
    },
    "solaric": {
        "bolted_steel": lambda: bolted(0, STEEL),
        "studded_steel_chain": lambda: linked("studded_steel_chain", "steel", "chain_steel", (0.66, 0.86, 1.0, 1.15, 1.4)),
        "studded_steel_chain_stud": lambda: linked("studded_steel_chain", "stud", "brass", (0.66, 0.86, 1.0, 1.10, 1.3)),
        "brass_hoop": lambda: forged_hoop(10, BASE["brass"], False),
        "brass_lantern": brass_lantern,
        "brass_plate": brass_plate,
        "brass_window": brass_window,
        "clock_dial": clock_dial,
        "clock_hand": clock_hand,
        "clock_rim": clock_rim,
        "cream_plaster": cream_plaster,
        "fishing_net": fishing_net,
        "fishing_net_float": fishing_net_float,
        "fishing_net_heap": fishing_net_heap,
        "forged_brass": lambda: forged_riveted(0, BASE["brass"]),
        "forged_bronze": lambda: forged_riveted(0, BASE["bronze"]),
        "forged_dark_brass": lambda: forged_plate(0, BASE["dark_brass"]),
        "oxblood_panel": oxblood_panel,
        "red_canvas": lambda: red_canvas(False),
        "red_canvas_seam": lambda: red_canvas(True),
        "sash_brass": lambda: solid(Grid(), "brass"),
        "sash_glass": lambda: sash_glass(False),
        "sash_glint": lambda: sash_glass(True),
        "sash_paint": lambda: solid(Grid(), "cream"),
        "steel_hoop": lambda: forged_hoop(10, HOOP_STEEL, True),
        **{f"{dye}_canvas": (lambda dye=dye: red_canvas(False, dye)) for dye in ("crimson", "teal", "ochre")},
        **{f"curtain_{c}": (lambda c=c: curtain(c)) for c in CURTAINS},
        **{f"forged_steel_{t}": (lambda t=t: forged_steel(0, t)) for t in TEMPER},
        **{f"{name}_{'up_' if up else ''}{'butt' if butt else 'run'}": (lambda base=base, butt=butt, up=up: strake(butt, base, up)) for name, base in STRAKES.items() for butt in (False, True) for up in (False, True)},
        **{f"cog_crest_{n}": (lambda n=n: cog_crest(*divmod(n, CREST))) for n in range(CREST * CREST)},
    },
}


def shipped_tiles() -> dict[str, Tile]:
    """Every tile, by its texture's name."""
    return {name: draw() for group in TILES.values() for name, draw in group.items()}


# Blocks that join into one large plate: a tile for every set of neighbours, by the texture it stands in for.
JOINED: dict[str, Callable[[int], Tile]] = {
    "amberglass": amberglass,
    "amberglass_pane": lambda k: amberglass(k, False),
    "bolted_steel": lambda k: bolted(k, STEEL),
    "brass_hoop": lambda k: forged_hoop(k, BASE["brass"], False),
    "bronze_trim": bronze_trim_joined,
    "clearglass": clearglass,
    "crystal_window": crystal_window,
    "crystal_window_glow": lambda k: crystal_window(k, True),
    "faeglass": faeglass,
    "forged_brass": lambda k: forged_riveted(k, BASE["brass"]),
    "forged_bronze": lambda k: forged_riveted(k, BASE["bronze"]),
    "forged_dark_brass": lambda k: forged_plate(k, BASE["dark_brass"]),
    "hearth_window": hearth_window_joined,
    "lantern_glass": lantern_glass,
    "lantern_side": lantern_side,
    "steel_hoop": lambda k: forged_hoop(k, HOOP_STEEL, True),
    "vermilion_inlay": vermilion_inlay_joined,
    **{f"petal_glass_{t}{end}": (lambda k, t=t, end=end: petal_glass_joined(t, bool(end), k)) for t in PETAL for end in ("", "_glint")},
    **{f"crystal_panel{end}": (lambda k, end=end: crystal_panel_joined(shipped_tile(f"crystal_panel{end}"), k)) for end in ("", "_off", "_amber", "_gold")},
    **{f"forged_steel_{t}": (lambda k, t=t: forged_steel(k, t)) for t in TEMPER},
}


def shipped_tile(name: str) -> Tile:
    return next(group[name] for group in TILES.values() if name in group)()


def joined_names() -> list[str]:
    return [f"{name}_joined" for name in JOINED]


def joined_sheets() -> dict[str, list[Tile]]:
    """By texture name, 256 tiles in the order of the neighbours' bits; laid out in rows of 16."""
    return {f"{name}_joined": [draw(k) for k in range(256)] for name, draw in JOINED.items()}
