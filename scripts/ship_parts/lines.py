"""Thin lines that join by themselves, such as the crystal conduit, for ship previews and connection tests.

Follows `block/line/Joints.java` and `client/line/LineBoxes.java`: every line has ends on the edges of its face, and two of
one family join where their ends are at the same point. `data/neutron/line_joints.json` holds both versions to one list of
cases. Axes as in the game, x east, y up, z south; blocks are written as in a command. Standard library only.
"""
from __future__ import annotations

from collections.abc import Mapping
from functools import lru_cache
import json
from pathlib import Path
from types import MappingProxyType
from typing import NamedTuple

Cell = tuple[int, int, int]
CASES = Path(__file__).resolve().parents[2] / "common/src/main/resources/data/neutron/line_joints.json"
WAYS: dict[str, Cell] = {"down": (0, -1, 0), "up": (0, 1, 0), "north": (0, 0, -1), "south": (0, 0, 1), "west": (-1, 0, 0), "east": (1, 0, 0)}   # in the game's order
BACK = {"down": "up", "up": "down", "north": "south", "south": "north", "west": "east", "east": "west"}
AXIS = {"down": 1, "up": 1, "north": 2, "south": 2, "west": 0, "east": 0}
POSITIVE = ("east", "up", "south")   # by axis
FAMILIES = {"neutron:crystal_conduit": "crystal_conduit", "neutron:crystal_conduit_half": "crystal_conduit"} | {f"neutron:{metal}_{kind}": f"{metal}_{kind}" for metal in ("vermilion", "gold") for kind in ("line", "border")} | {"neutron:light_band": "light_band", "neutron:light_band_half": "light_band", "neutron:blue_light_band": "blue_light_band", "neutron:blue_light_band_half": "blue_light_band", "neutron:bare_blue_light_band": "bare_blue_light_band", "neutron:wide_blue_light_band": "wide_blue_light_band"}
# Cross-sections: width and height of each layer in sixteenths, and what it is made of.
LAYERS = {"crystal_conduit": ((12, 1, "bed"), (8, 2, "crystal"), (4, 3, "heart"))} | {f"{metal}_{kind}": ((width, 1, "paint"),) for metal in ("vermilion", "gold") for kind, width in (("line", 6), ("border", 12))} | dict.fromkeys(("light_band", "blue_light_band"), ((6, 1, "rail"), (4, 2, "glow"))) | {"bare_blue_light_band": ((6, 1, "glow"),), "wide_blue_light_band": ((8, 1, "glow"),)}
# Crystals a line may end at, the tag `crystal_conduit_ends` in the game, by the state that shapes them: square posts by width, foot and head
# along the way they point, the same as in `block/Fitting.java`.
FULL = {"": ((16, 0, 16),)}
ENDS = {"crystal_conduit": {"neutron:crystal_panel": FULL, "neutron:petal_glass": FULL, "neutron:cut_crystal": {"": ((12, 0, 5), (10, 5, 9), (7, 9, 15))},
                            "neutron:crystal_spire": {"base": ((10, 0, 2), (8, 2, 16)), "": ((6, 0, 16),), "tip": ((6, 0, 8), (4, 8, 16))}}}
WIDEST_GAP = 3
STAGGER = 0.05   # at a crystal each layer ends so far behind the one below it
OPEN = ("air", "_pane", "_diagonal", "_wall", "_fence", "torch", "water", "lava")


class Arm(NamedTuple):
    climb: int = 0       # sixteenths it climbs from this edge
    wrap: bool = False   # fills the notch of an outer corner
    gap: int | None = None   # ends at a crystal, which stands so far behind the edge


class Surface(NamedTuple):
    """How far below a face its support lies, in sixteenths, and what is added towards `deeper`."""

    depth: int = 0
    deeper: str = ""
    tilt: int = 0

    def at(self, side: str) -> int:
        return self.depth + (0 if not self.deeper else self.tilt if side == self.deeper else -self.tilt if side == BACK[self.deeper] else 0)


class Strand(NamedTuple):
    face: str
    side: str
    surface: Surface


class Port(NamedTuple):
    strand: Strand
    toward: str
    end: str   # whole, half or flank
    at: Cell
    space: Cell


def _step(at: Cell, way: str, n: int = 1) -> Cell:
    (x, y, z), (a, b, c) = at, WAYS[way]
    return x + n * a, y + n * b, z + n * c


def parse(block: str) -> tuple[str, dict[str, str]]:
    name, state = _parse(block)
    return name, dict(state)


@lru_cache(maxsize=1 << 14)
def _parse(block: str) -> tuple[str, Mapping[str, str]]:
    name, _, rest = block.partition("[")
    return name, MappingProxyType(dict(p.split("=") for p in rest.removesuffix("]").split(",")) if rest else {})


@lru_cache(maxsize=1 << 14)
def _family(block: str) -> str | None:
    return FAMILIES.get(_parse(block)[0])


@lru_cache(maxsize=1 << 14)
def surface(block: str | None, face: str) -> Surface | None:
    """The support that a block gives to a line on `face` of the space beside it, or nothing. Blocks of unknown shape count as full."""
    if not block:
        return None
    name, state = parse(block)
    if name.endswith("_steep_slope"):
        if face == state.get("facing", "north"):
            return Surface(12 if state.get("half") == "upper" else 4, "up", 4)
        return Surface() if face == BACK[state.get("facing", "north")] else None
    if name.endswith("_shallow_slope"):
        if face == "down":
            return Surface(4 if state.get("half") == "upper" else 12, BACK[state.get("facing", "north")], 4)
        return Surface() if face == "up" else None
    if name.endswith("_slope"):   # of 45 degrees: only its two full sides
        return Surface() if face in (BACK[state.get("facing", "north")], "down" if state.get("half") == "top" else "up") else None
    if name.endswith("_upright_slab"):
        side = state.get("side", "north")
        return Surface() if side in ("double", BACK[face]) else Surface(8) if side == face else None
    if name.endswith("_slab"):
        kind = state.get("type", "bottom")
        return Surface() if kind == "double" or (kind, face) in (("top", "down"), ("bottom", "up")) else Surface(8) if face in ("up", "down") else None
    return None if any(name.endswith(k) for k in OPEN) or name in FAMILIES else Surface()


def _clockwise(face: str, axis: int) -> str:
    """The next direction round an axis, in the game's order."""
    ring = {AXIS["east"]: ("up", "north", "down", "south"), AXIS["up"]: ("north", "east", "south", "west"), AXIS["south"]: ("up", "east", "down", "west")}[axis]
    return ring[(ring.index(face) + 1) % 4]


def strands(blocks: Mapping[Cell, str], at: Cell) -> list[Strand]:
    if _family(blocks.get(at, "")) is None:
        return []
    name, state = _parse(blocks[at])
    if "face" in state or name.endswith(("_half", "_border")):
        faces, side = [state.get("face", "down")], state.get("side", "north")
        if AXIS[side] == AXIS[faces[0]]:   # no player can build that; the game takes it for this one too
            side = "north" if AXIS[faces[0]] == AXIS["up"] else "down"
        if state.get("corner") == "true":   # an inner corner: also the next wall about the axis of its side
            faces.append(_clockwise(faces[0], AXIS[side]))
    else:
        faces, side = [f for f in WAYS if state.get(f, "true" if f == "down" else "false") == "true"], ""
    return [Strand(f, side, surface(blocks.get(_step(at, f)), f) or Surface()) for f in faces]


@lru_cache(maxsize=1 << 16)
def _ports(space: Cell, strand: Strand) -> tuple[Port, ...]:
    out = []
    for toward in WAYS:
        if AXIS[toward] == AXIS[strand.face] or toward == strand.side:
            continue
        at = _step(_step(tuple(16 * c + 8 for c in space), strand.face, 8 + strand.surface.at(toward)), toward, 8)
        end = "whole" if not strand.side else "flank" if toward == BACK[strand.side] else "half"
        out.append(Port(strand, toward, end, _step(at, strand.side, 6) if end == "half" else at, space))
    return tuple(out)


def _near(blocks: Mapping[Cell, str], port: Port) -> list[Port]:
    face, pos, ahead = port.strand.face, port.space, _step(port.space, port.toward)
    spaces = [pos, ahead, _step(ahead, face), _step(ahead, BACK[face]), _step(pos, face), _step(pos, BACK[face]), _step(_step(ahead, port.toward), face)]
    if port.strand.surface.at(port.toward) == 16:   # over the top edge of a steep slope
        spaces.append(_step(ahead, face, 2))
    family = _family(blocks[pos])
    return [p for s in spaces if _family(blocks.get(s, "")) == family for strand in strands(blocks, s) for p in _ports(s, strand)]


def _meeting(port: Port, near: list[Port], climb: int) -> Port | None:
    at = _step(port.at, BACK[port.strand.face], climb)
    for other in near:
        if other.at != at:
            continue
        facing = climb == 0 or (other.strand.face, other.toward) in ((port.strand.face, BACK[port.toward]), (port.toward, port.strand.face))
        fits = {port.end, other.end} == {"flank", "whole"} or port.end == other.end != "flank"
        if facing and fits and (other.space, other.strand) != (port.space, port.strand):
            return other
    return None


def _arm(blocks: Mapping[Cell, str], port: Port) -> Arm | None:
    near = _near(blocks, port)
    if same := _meeting(port, near, 0):
        outer = same.strand.face == BACK[port.toward] and same.space != port.space
        return Arm(0, outer and list(WAYS).index(port.strand.face) < list(WAYS).index(same.strand.face))
    free = lambda p: not _meeting(p, _near(blocks, p), 0)
    ends = {p.at for p in near}
    for climb in range(1, 17):
        if _step(port.at, BACK[port.strand.face], climb) in ends and (above := _meeting(port, near, climb)) and free(above):
            return Arm(climb)
    for below in near:
        axis = AXIS[below.strand.face]
        drop = abs(port.at[axis] - below.at[axis])  # the only one that can bring them together
        if 1 <= drop <= 16 and _meeting(below, [port], drop) and free(below):
            return Arm()
    return None


def joints(blocks: Mapping[Cell, str], at: Cell) -> list[tuple[Strand, dict[str, Arm]]]:
    """The lines in one space, each with the edges where it goes on."""
    return [(s, {p.toward: arm for p in _ports(at, s) if (arm := _arm(blocks, p))} | {p.toward: Arm(gap=gap) for p, _, gap in _crystals(blocks, at, s)}) for s in strands(blocks, at)]


def _crystals(blocks: Mapping[Cell, str], at: Cell, strand: Strand) -> list[tuple[Port, Cell, int]]:
    """The crystals straight ahead of a line that ends here, and how far each stands behind the edge. Passing one by changes nothing."""
    ports = list(_ports(at, strand))
    joined = {p.toward for p in ports if _arm(blocks, p)}
    out = []
    for port in ports:
        if port.end == "flank" or len(joined) > 1 or joined - {BACK[port.toward]}:
            continue
        ahead = _step(at, port.toward)
        space = _step(ahead, strand.face) if strand.surface.at(port.toward) >= 2 else ahead
        gap = _gap(FAMILIES[parse(blocks[at])[0]], blocks.get(space, ""), strand, port.toward)
        if gap is not None:
            out.append((port, space, gap))
    return out


def _gap(family: str, block: str, strand: Strand, toward: str) -> int | None:
    """How far behind the edge a crystal stands, looked for just above the surface where the line is."""
    name, state = parse(block)
    shapes = ENDS.get(family, {}).get(name)
    if not shapes:
        return None
    place = lambda way, n: n if way in POSITIVE else 16 - n   # `n` along `way`, as a coordinate
    points = shapes.get(state.get("part", ""), shapes[""])
    at = [8.0, 8.0, 8.0]
    at[AXIS[strand.face]] = place(BACK[strand.face], (1.5 - strand.surface.at(toward)) % 16)
    if strand.side:
        at[AXIS[strand.side]] = place(strand.side, 12.5)
    found = []
    for width, foot, head in points:
        box = [(8 - width / 2, 8 + width / 2)] * 3
        way = state.get("facing", "up")
        box[AXIS[way]] = tuple(sorted((place(way, foot), place(way, head))))
        if all(box[i][0] <= at[i] < box[i][1] for i in range(3) if i != AXIS[toward]):
            found.append(min(place(toward, side) for side in box[AXIS[toward]]))
    return round(min(found)) if found and min(found) <= WIDEST_GAP else None


def ends(blocks: Mapping[Cell, str], at: Cell) -> set[Cell]:
    """The crystals at which the lines in one space end."""
    return {space for strand in strands(blocks, at) for _, space, _ in _crystals(blocks, at, strand)}


def neighbours(blocks: Mapping[Cell, str], at: Cell) -> set[Cell]:
    """The spaces whose lines join the one at `at`: walk along them to test whether a line is unbroken."""
    out = set()
    for strand in strands(blocks, at):
        for port in _ports(at, strand):
            near = _near(blocks, port)
            if same := _meeting(port, near, 0):
                out.add(same.space)
                continue
            out |= {p.space for climb in range(1, 17) for p in [_meeting(port, near, climb)] if p}
            out |= {p.space for drop in range(1, 17) for p in near if _meeting(p, [port], drop)}
    for mine in (s for s in strands(blocks, at) if s.side):   # the other half of the same line, back to back and equally high all along their common edge
        beside = _step(at, mine.side)
        runs = [w for w in WAYS if AXIS[w] not in (AXIS[mine.face], AXIS[mine.side])]
        edge = lambda s: [s.surface.at(s.side) + s.surface.at(w) - s.surface.depth for w in runs]
        kind = lambda cell: FAMILIES.get(parse(blocks.get(cell, ""))[0])
        if kind(beside) == kind(at) and any(s.face == mine.face and s.side == BACK[mine.side] and edge(s) == edge(mine) for s in strands(blocks, beside)):
            out.add(beside)
    return out - {at}


# --- Form --------------------------------------------------------------------------------------------


class Solid(NamedTuple):
    """A box of a line, perhaps sheared by the slope below it: its eight corners in blocks, bottom four first, each four going around."""

    part: str
    corners: tuple[tuple[float, float, float], ...]


def solids(blocks: Mapping[Cell, str], at: Cell) -> list[Solid]:
    """What the lines in one space look like, in the coordinates of the scene. Bottoms lie on the surface."""
    out = []
    for strand, arms in joints(blocks, at):
        across = lambda axis: next(POSITIVE[i] for i in range(3) if i not in (axis, AXIS[strand.face]))
        for width, height, part in LAYERS[FAMILIES[parse(blocks[at])[0]]]:
            half = width / 2
            flank = 8 + 0.05 * (3 - height)   # the layers of a half line end in one plane; the lower one has to win there

            def add(u: str, v: str, a: tuple[float, float], b: tuple[float, float], h: tuple[float, float], level: float | None = None) -> None:
                def corner(x: float, y: float, z: float) -> tuple[float, float, float]:
                    s = strand.surface
                    deep = level if level is not None else s.depth + (s.at(u) - s.depth) * x / 8 + (s.at(v) - s.depth) * y / 8
                    p = _step(_step(_step(tuple(16 * c + 8 for c in at), u, x), v, y), strand.face, 8 + deep - z)
                    return tuple(c / 16 for c in p)
                out.append(Solid(part, tuple(corner(x, y, z) for z in h for x, y in ((a[0], b[0]), (a[1], b[0]), (a[1], b[1]), (a[0], b[1])))))

            end = lambda way: half if way not in arms else 8 + height * arms[way].wrap - (STAGGER * (height - 1) if arms[way].gap == 0 else 0)
            lanes = [i for i in range(3) if i != AXIS[strand.face]]
            if strand.side:
                run = next(i for i in lanes if i != AXIS[strand.side])
                add(POSITIVE[run], strand.side, (-end(BACK[POSITIVE[run]]), end(POSITIVE[run])), (8 - half, flank), (0, height))
                if BACK[strand.side] in arms:
                    add(BACK[strand.side], POSITIVE[run], (half - 8, end(BACK[strand.side])), (-half, half), (0, height))
            else:
                counts = [sum(w in arms for w in (POSITIVE[i], BACK[POSITIVE[i]])) for i in lanes]
                main = lanes[counts.index(max(counts))]
                add(POSITIVE[main], across(main), (-end(BACK[POSITIVE[main]]), end(POSITIVE[main])), (-half, half), (0, height))
                for way in arms:
                    if AXIS[way] != main:
                        add(way, across(AXIS[way]), (half, end(way)), (-half, half), (0, height))
            for way, arm in arms.items():
                beside = strand.side if strand.side and AXIS[way] != AXIS[strand.side] else across(AXIS[way])
                if arm.gap:   # over the ground beside a slope as well, so level from the edge on
                    runs = strand.surface.deeper and AXIS[strand.surface.deeper] == AXIS[way]
                    add(way, beside, (8, 8 + arm.gap - STAGGER * (height - 1)), (8 - half, flank) if beside == strand.side else (-half, half), (0, height), strand.surface.at(way) if runs else None)
                if arm.climb:
                    add(way, beside, (8 - height, 8), (8 - half, flank) if beside == strand.side else (-half, half), (0, arm.climb + height), strand.surface.at(way))
    return out


def shared_cases() -> list[dict]:
    """Scenes with the joints both versions have to find; the GameTests read the same file."""
    return json.loads(CASES.read_text(encoding="utf-8"))["cases"]
