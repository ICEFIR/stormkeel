"""The chains of the peoples, from one program: the dark iron chains of the dwarves, for loads and for lamps, the studded anchor chain of the humans, and of the fae the
long pearl links and the crystals on gold rings. Each repeats after one block and runs on without a seam, along any axis.

A chain is a list of links. A link is a flat outline of boxes, and each is turned by a quarter against the one before. What reaches into the
block above lies at the foot of this one instead, so nothing stands out at the upper end. Where two links hook into each other, only one of
them fills the space, so no two faces lie in one plane. Sizes are in sixteenths of a block and whole pixels at 32 a block.
"""
from __future__ import annotations

import functools
from typing import Any, NamedTuple

Json = dict[str, Any]
Corner = tuple[float, float, float]
SIDES = ("north", "east", "south", "west")
# How a side's picture lies on it: the axis and way of its right, and those of its down, as one sees it from outside.
LIE = {"north": ((0, -1), (1, -1)), "south": ((0, 1), (1, -1)), "east": ((2, -1), (1, -1)), "west": ((2, 1), (1, -1)), "up": ((0, 1), (2, 1)), "down": ((0, 1), (2, -1))}
FACE = {"west": (0, 0), "east": (0, 1), "down": (1, 0), "up": (1, 1), "north": (2, 0), "south": (2, 1)}   # axis, and whether at its larger end


class Part(NamedTuple):
    """A bar of a link before it is turned: across, along the chain, and its material."""

    x0: float
    x1: float
    y0: float
    y1: float
    ink: str


class Link(NamedTuple):
    start: float     # along the block
    turned: bool
    half: float      # half its depth
    parts: tuple[Part, ...]


def ring(wide: float, long: float, bar: float, ink: str, cut: float = 0) -> tuple[Part, ...]:
    """A closed link of two sides and two ends. With `cut`, its corners step in, so that it reads as an oval."""
    h = wide / 2
    inner = h - max(bar, cut)
    out = [Part(-h, -h + bar, cut, long - cut, ink), Part(h - bar, h, cut, long - cut, ink), Part(-inner, inner, 0, bar, ink), Part(-inner, inner, long - bar, long, ink)]
    for y0, y1 in ((cut / 2, cut), (long - cut, long - cut / 2)) if cut else ():
        out += [Part(0.5 - h, -inner, y0, y1, ink), Part(inner, h - 0.5, y0, y1, ink)]
    return tuple(out)


CHAINS: dict[str, tuple[Link, ...]] = {
    "dark_iron_lamp_chain": tuple(Link(8 * k, bool(k), 0.5, ring(4, 10, 1, "steel")) for k in (0, 1)),   # each end lies in the opening of the next link
    "studded_steel_chain": tuple(Link(8 * k, bool(k), 1.25, (*ring(9, 10.5, 2.5, "steel", 2), Part(-2, 2, 4.25, 6.25, "stud"))) for k in (0, 1)),
    "pearl_chain": (Link(0, False, 0.75, ring(5, 14, 1.5, "pearl", 1)), Link(12, True, 0.75, ring(4, 6, 1, "ring"))),
    "crystal_chain": (Link(2.5, False, 1.5, (Part(-1, 1, 0, 1.5, "ring"), Part(-1.25, 1.25, 1.5, 3, "crystal"), Part(-2, 2, 3, 7.5, "crystal"), Part(-1.25, 1.25, 7.5, 9, "crystal"), Part(-1, 1, 9, 10.5, "ring"))),
                      Link(12, True, 0.5, ring(4, 7.5, 1, "ring"))),
}
WIDTH = {"dark_iron_chain": 9, "dark_iron_lamp_chain": 4, "studded_steel_chain": 9, "pearl_chain": 5, "crystal_chain": 4}   # of the outline one aims at
# Texture of each material: the chain's own, or its own with an ending. The crystals alone fill `crystal_chain`, for a shader that lets them shine.
TEXTURE = {"steel": "", "pearl": "", "crystal": "", "stud": "_stud", "ring": "_ring"}


class Box(NamedTuple):
    low: Corner
    high: Corner
    whole: tuple[Corner, Corner]   # the bar it was cut from, whose picture it shows a part of
    ink: str


def _without(box: Box, other: Box) -> list[Box]:
    """What is left of a box outside another one."""
    if any(box.high[i] <= other.low[i] or other.high[i] <= box.low[i] for i in range(3)):
        return [box]
    out, low, high = [], list(box.low), list(box.high)
    for i in range(3):
        if low[i] < other.low[i]:
            out.append(box._replace(low=tuple(low), high=tuple(other.low[i] if k == i else high[k] for k in range(3))))
            low[i] = other.low[i]
        if high[i] > other.high[i]:
            out.append(box._replace(low=tuple(other.high[i] if k == i else low[k] for k in range(3)), high=tuple(high)))
            high[i] = other.high[i]
    return out


@functools.cache
def boxes(name: str) -> tuple[Box, ...]:
    """A chain within one block, standing upright; no two of them share any space."""
    out: list[Box] = []
    for link in CHAINS[name]:
        for p in link.parts:
            low, high = (p.x0, link.start + p.y0, -link.half), (p.x1, link.start + p.y1, link.half)
            if link.turned:
                low, high = (low[2], low[1], low[0]), (high[2], high[1], high[0])
            for down in (0, 16):
                lo, hi = ((c[0] + 8, c[1] - down, c[2] + 8) for c in (low, high))
                left = [Box((lo[0], max(lo[1], 0), lo[2]), (hi[0], min(hi[1], 16), hi[2]), (lo, hi), p.ink)] if min(hi[1], 16) > max(lo[1], 0) else []
                for there in out:
                    left = [piece for box in left for piece in _without(box, there)]
                out += left
    return tuple(out)


def _size(box: tuple[Corner, Corner], side: str) -> tuple[int, int]:
    """Pixels of a side, across and down."""
    return tuple(round(2 * (box[1][axis] - box[0][axis])) for axis, _ in LIE[side])


@functools.cache
def patches(name: str, ink: str) -> dict[tuple[int, int], tuple[int, int]]:
    """Where the picture of each size of side lies in the texture of a material; laid out in rows, the highest first."""
    sizes = sorted({_size(b.whole, side) for b in boxes(name) if b.ink == ink for side in FACE}, key=lambda s: (-s[1], -s[0]))
    out, x, y, high = {}, 0, 0, 0
    for w, h in sizes:
        if x + w > 32:
            x, y, high = 0, y + high, 0
        out[w, h] = x, y
        x, high = x + w, max(high, h)
    if y + high > 32:
        raise ValueError(f"the sides of {name} do not fit into one texture")
    return out


def rows(name: str, ink: str) -> list[str]:
    """The texture in ink letters: every side with a light edge above and at the left, and a dark one below and at the right. A crystal has a bright middle."""
    g = [["c"] * 32 for _ in range(32)]
    for (w, h), (x, y) in patches(name, ink).items():
        for j in range(h):
            for i in range(w):
                edge = "e" if i == 0 or j == 0 else "a" if i == w - 1 or j == h - 1 else "c"
                g[y + j][x + i] = "d" if edge == "c" and ink == "crystal" and abs(i + 0.5 - w / 2) <= w / 6 else edge
    return ["".join(row) for row in g]


def _covered(box: Box, side: str, all_boxes: tuple[Box, ...]) -> bool:
    """Whether another piece lies on the whole side."""
    axis, far = FACE[side]
    at = (box.high if far else box.low)[axis]
    return any(at == (o.low if far else o.high)[axis] and all(o.low[i] <= box.low[i] and box.high[i] <= o.high[i] for i in range(3) if i != axis) for o in all_boxes if o is not box)


def elements(name: str) -> list[Json]:
    """The boxes of a block model; the texture of a face is named after its material."""
    if name == "dark_iron_chain":
        return dark_iron()
    out = []
    for box in boxes(name):
        faces = {}
        for side in FACE:
            if _covered(box, side, boxes(name)):
                continue
            x, y = patches(name, box.ink)[_size(box.whole, side)]
            uv = []
            for at, (axis, way) in zip((x, y), LIE[side]):   # its part of the picture of the whole bar
                near, far = (box.low[axis] - box.whole[0][axis], box.high[axis] - box.whole[0][axis]) if way > 0 else (box.whole[1][axis] - box.high[axis], box.whole[1][axis] - box.low[axis])
                uv.append((at / 2 + near, at / 2 + far))
            faces[side] = {"texture": f"#{box.ink}", "uv": [uv[0][0], uv[1][0], uv[0][1], uv[1][1]]}
        out.append({"from": list(box.low), "to": list(box.high), "faces": faces})
    return out


def dark_iron() -> list[Json]:
    """Two links to a block, crossed and hooked into each other, each 9 wide and 10 high of bars 3 thick. The end of the second one that would reach
    into the block above lies at the foot of this one instead: so a run of chain has no seam, and nothing stands out at its upper end."""
    near, bar, mid, far = (3.5, 6.5), 3, (6.5, 9.5), (9.5, 12.5)
    light, dark = [8, 0, 11, 3], [12, 0, 15, 3]
    def box(x: tuple[float, float], y: tuple[float, float], z: tuple[float, float], hidden: str = "") -> Json:
        upright = {f: [0, 16 - y[1], bar, 16 - y[0]] for f in SIDES}
        return {"from": [x[0], y[0], z[0]], "to": [x[1], y[1], z[1]], "faces": {f: {"texture": "#side", "uv": uv} for f, uv in (upright | {"up": light, "down": dark}).items() if f not in hidden.split()}}
    def end(low: float, high: float, hidden: str, first: float) -> Json:
        """The middle piece of a link's end, from the row `first` of the picture of a bar that lies level."""
        piece = box(mid, (low, high), mid, hidden)
        for f in SIDES:
            if f in piece["faces"]:
                piece["faces"][f]["uv"] = [4, first, 7, first + high - low]
        return piece
    parts = [box(x, (0, 10), mid) for x in (near, far)] + [box(mid, (8, 16), z) for z in (near, far)]       # the sides of both links
    parts += [box(mid, (0, 2), near, "south"), box(mid, (0, 2), far, "north")]                               # the head of the second link of the block below
    parts += [end(0, 3, "east west", 0), end(7, 8, "east west up", 2), end(10, 11, "north south down", 0), end(15, 16, "north south", 2)]   # between 8 and 10 both links fill it, and nobody sees it
    return parts
