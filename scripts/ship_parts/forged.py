"""The forged look of a great gun: long plates, hoops and brass rings that run on over many blocks, and a cog set into the steel.

A tile hangs on what lies around its face, as Create's connected textures draw it. `Kind` says how far a face runs on:
`plate` like every joined block of ours; `hoop` only across its axis, since a ring on a stepped barrel turns a corner at
every block and would show a frame round each of them.
"""
from __future__ import annotations

from typing import NamedTuple

import numpy as np

import faction_blocks as fb
from faction_blocks import CREST, TEMPER, Tile  # noqa: F401  (the ships ask here for them)
from ship_parts.block_grid import EAST, NORTH, SOUTH, STEP, WEST, shown
from ship_parts.game_textures import SIDES


class Joined(NamedTuple):
    group: str          # blocks of one group run on into each other
    hoop: bool = False


JOINED = {"forged_steel": Joined("steel"), "steel_hoop": Joined("steel hoop", True), "brass_hoop": Joined("brass hoop", True), "cog_crest": Joined("steel"),
          **{name: Joined(name) for name in fb.GUN_METALS},
          "forged_brass": Joined("brass"), "forged_bronze": Joined("bronze"), "forged_dark_brass": Joined("dark brass"), "brass_strake": Joined("strake"), "steel_strake": Joined("steel strake"), "dark_brass_strake": Joined("dark strake"), "bolted_steel": Joined("steel")}


def tile(kind: str, look: str, joined: int) -> Tile:
    """The tile the game shows, by the names of its textures."""
    if kind == "cog_crest":
        return fb.shipped_tile(f"cog_crest_{look}")
    if kind in fb.STRAKES:
        return fb.shipped_tile(f"{kind}_{look}")
    return fb.JOINED[f"{kind}_{look or 'plain'}" if kind == "forged_steel" else kind](joined)


# --- What lies around a face --------------------------------------------------------------------------------------------

TO_GAME, TO_SHIP = (lambda v: (v[0], v[2], -v[1])), (lambda v: (v[0], -v[2], v[1]))


def _add(a, b, k: int = 1):
    return tuple(x + k * y for x, y in zip(a, b))


def around(cells: dict, at, out, right, down) -> int:
    """The eight neighbours a face runs on into, as bits in the order of `faction_blocks`; places and ways in the ship's axes."""
    kind = cells[at].kind.partition(" ")[0]
    along = lambda b: 0 if b.facing in (EAST, WEST) else 1
    axis = along(cells[at])
    mine = JOINED[kind]
    same = lambda c: (b := cells.get(c)) is not None and (k := JOINED.get(b.kind.partition(" ")[0])) is not None and b.shape == "cube" and k.group == mine.group and (not mine.hoop or along(b) == axis)
    up, left = tuple(-v for v in down), tuple(-v for v in right)

    def on(step) -> bool:
        if mine.hoop and not step[axis]:
            return True     # round the barrel a ring never ends
        beside = _add(at, step)
        return same(beside) and (mine.hoop or not same(_add(beside, out)))

    bits = [on(s) for s in (up, right, down, left)]
    bits += [bits[a] and bits[b] and (mine.hoop or on(_add(p, q))) for a, b, p, q in ((0, 1, up, right), (2, 1, down, right), (2, 3, down, left), (0, 3, up, left))]
    return sum(1 << i for i, b in enumerate(bits) if b)


def skin(cells: dict, solid=lambda b: b.shape == "cube"):
    """Every open face of the joined blocks: its four corners against the clock from outside, and its tile. In the ship's axes."""
    tiles: dict[tuple, Tile] = {}
    for at, b in cells.items():
        name, _, look = b.kind.partition(" ")
        if name not in JOINED or b.shape != "cube":
            continue
        for face, (o, r, d) in SIDES.items():
            out, right, down = map(TO_SHIP, (o, r, d))
            front = cells.get(_add(at, out))
            if front is not None and solid(front):
                continue
            joined = around(cells, at, out, right, down)
            if name == "cog_crest" and face == (state := shown(b))["facing"]:
                spec = (name, state["part"], 0)
            else:
                spec = ("forged_steel", "blue", joined) if name == "cog_crest" else (name, look, joined)
            if spec not in tiles:
                tiles[spec] = tile(*spec)
            corner = np.array(at) + 0.5 + 0.5 * np.array(out)
            r_, d_ = 0.5 * np.array(right), 0.5 * np.array(down)
            yield np.array([corner - r_ + d_, corner + r_ + d_, corner + r_ - d_, corner - r_ - d_]), tiles[spec], face


def slopes(cells: dict, solid=lambda b: b.shape == "cube"):
    """Every open side of the slopes of 45 degrees, in the ship's axes: its corners against the clock from outside, where each lies on its tile
    (to the right and down, from 0 to 1), and the tile. A slope runs on into others of its kind and turn at its ends, as `JoinedBlocks` has it."""
    for at, b in cells.items():
        if b.shape != "slope":
            continue
        out, right = (*STEP[b.facing], 0), (*STEP[(b.facing + 1) % 4], 0)   # from the back to the open side, and to the right of one who looks at it
        same = lambda c: (o := cells.get(c)) is not None and (o.kind, o.shape, o.facing, o.top) == (b.kind, b.shape, b.facing, b.top)
        joined = 2 * same(_add(at, right)) + 8 * same(_add(at, right, -1))
        place = lambda across, depth, high: np.array(at) + 0.5 + (across - 0.5) * np.array(right) + (depth - 0.5) * np.array(out) + (0, 0, high - 0.5)
        foot, head = ((0, 0), (1, 1)) if b.top else ((1, 0), (0, 1))     # of the slant: depth and height
        yield np.array([place(0, *foot), place(1, *foot), place(1, *head), place(0, *head)]), ((0, 1), (1, 1), (1, 0), (0, 0)), tile(b.kind, "", joined)
        for way, across in ((1, 1), (-1, 0)):
            beside = cells.get(n := _add(at, right, way))
            if beside is None or not (solid(beside) or same(n)):
                corners = [(0, 0), foot, head] if not b.top else [(0, 0), (1, 1), (0, 1)]
                corners = corners if way < 0 else corners[::-1]
                yield np.array([place(across, *c) for c in corners]), tuple((d, h if b.top else 1 - h) for d, h in corners), fb.shipped_tile(f"{b.kind}_slope_end")
        level = 1 if b.top else 0
        for step, ring in ((tuple(-v for v in out), [(1, 0, 0), (0, 0, 0), (0, 0, 1), (1, 0, 1)]),
                           ((0, 0, 2 * level - 1), [(0, 0, 0), (1, 0, 0), (1, 1, 0), (0, 1, 0)] if not level else [(0, 1, 1), (1, 1, 1), (1, 0, 1), (0, 0, 1)])):
            if (beside := cells.get(_add(at, step))) is None or not solid(beside):
                yield np.array([place(*c) for c in ring]), ((0, 1), (1, 1), (1, 0), (0, 0)), tile(b.kind, "", 0)


def halves(cells: dict, solid=lambda b: b.shape == "cube"):
    """Every open side of the half plates of the gun metals, in the ship's axes, as `slopes` gives them. A half runs on into its like alone,
    the same way up and round; its thin sides carry a strip that is lit along one edge, as the game's models of them have it."""
    for at, b in cells.items():
        if b.shape not in ("slab", "half") or b.kind not in fb.HALVED:
            continue
        full = (0, 0, 1 if b.top else -1) if b.shape == "slab" else (*STEP[(b.facing + 2) % 4], 0)     # towards the side it fills
        like = lambda c: (o := cells.get(c)) is not None and (o.kind, o.shape, o.top) == (b.kind, b.shape, b.top) and (b.shape == "slab" or o.facing == b.facing)
        middle = np.array(at) + 0.5
        for face, (o, r, d) in SIDES.items():
            out, right, down = map(TO_SHIP, (o, r, d))
            large, inner = abs(np.dot(out, full)) == 1, np.dot(out, full) == -1
            beside = cells.get(n := _add(at, out))
            if not inner and beside is not None and (solid(beside) or not large and like(n)):
                continue
            r_, d_ = 0.5 * np.array(right), 0.5 * np.array(down)
            if large:
                up, left = tuple(-v for v in down), tuple(-v for v in right)
                bits = [like(_add(at, s)) for s in (up, right, down, left)]
                bits += [bits[p] and bits[q] and like(_add(_add(at, s), t)) for p, q, s, t in ((0, 1, up, right), (2, 1, down, right), (2, 3, down, left), (0, 3, up, left))]
                c = middle + (0 if inner else 0.5) * np.array(out)
                yield np.array([c - r_ + d_, c + r_ + d_, c + r_ - d_, c - r_ - d_]), ((0, 1), (1, 1), (1, 0), (0, 0)), tile(b.kind, "", sum(1 << i for i, v in enumerate(bits) if v))
                continue
            across = np.array(full)     # the strip is half a block wide, and its lit edge lies up, or at the back of an upright one
            head = across if b.shape == "half" or b.top else -across
            along = np.cross(-head, -np.array(out))
            c = middle + 0.5 * np.array(out) + 0.25 * across
            u, v = 0.5 * along, 0.25 * head
            low = 0.5 if b.shape == "slab" and not b.top else 0     # a lying half shows the part of the picture that lies at its height
            yield np.array([c - u - v, c + u - v, c + u + v, c - u + v]), ((0, low + 0.5), (1, low + 0.5), (1, low), (0, low)), fb.shipped_tile(f"{b.kind}_edge")


def crest_cells(x: int, r: int):
    """The cog on both sides and on the back of a barrel of this radius, drawn about its axis: each place with its kind and the way it looks."""
    half = CREST // 2
    for n in range(CREST * CREST):
        row, column = divmod(n, CREST)
        yield (x + column, -r, half - 1 - row), f"cog_crest {n}", SOUTH
        yield (x + CREST - 1 - column, r - 1, half - 1 - row), f"cog_crest {n}", NORTH
        yield (x + column, half - 1 - row, r - 1), f"cog_crest {n} up", None


FORGE = {"steel": "forged_steel plain", "plate": "forged_brass", "bright": "forged_brass", "aged": "forged_dark_brass", "old_copper": "forged_dark_brass"}


def forge(blocks) -> None:
    """Gives the whole blocks of a machine the joined look, in place."""
    for at, b in list(blocks.cells.items()):
        if b.shape == "cube" and b.kind in FORGE:
            blocks.cells[at] = b._replace(kind=FORGE[b.kind])


def uneven(barrel, sections: list) -> None:
    """Lets the colours of heat and soot along a barrel begin a block or two sooner on one of its long plates than on the next, so that no
    straight line runs round it. `sections`: spans of the barrel with their kinds, on its own grid."""
    colour, reach = {}, {}
    for (a, b), kind in sections:
        if kind.startswith("forged_steel"):
            low = reach[a - 1][0] if a - 1 in reach else a      # one piece of steel, up to the next hoop
            colour |= dict.fromkeys(range(a, b), kind)
            reach |= dict.fromkeys(range(low, b), (low, b - 1))
    thick: dict = {}
    for x, y, z in barrel.cells:
        thick[x] = max(thick.get(x, 0), abs(y + 0.5), abs(z + 0.5))
    for (x, y, z), b in list(barrel.cells.items()):
        if x in reach and b.kind.startswith("forged_steel"):
            across, high = abs(y + 0.5), abs(z + 0.5)
            step = 0 if max(across, high) == thick[x] else int(min(across, high))      # 0: one of the four flat plates
            plate = 2 * step + (across > high) + ((y if across > high else z) < 0) + (step and (z if across > high else y) < 0)
            barrel.cells[x, y, z] = b._replace(kind=colour[min(max(x + (0, 1, -1, 2, -2)[3 * plate % 5], reach[x][0]), reach[x][1])])


def bolt(blocks, places) -> None:
    """A bolt head on each of these blocks of steel."""
    for c in places:
        if c in blocks.cells and blocks.cells[c].kind.startswith("forged_steel"):
            blocks.cells[c] = blocks.cells[c]._replace(kind="bolted_steel")


def _runs(look: dict) -> dict:
    """How far one look goes on through each cell, along x, y and z."""
    run = {c: [0, 0, 0] for c in look}
    for axis, step in enumerate(((1, 0, 0), (0, 1, 0), (0, 0, 1))):
        for start, kind in look.items():
            if look.get(_add(start, step, -1)) == kind:
                continue
            row = [start]
            while look.get(after := _add(row[-1], step)) == kind:
                row.append(after)
            for c in row:
                run[c][axis] = len(row)
    return run


def planks(blocks, long: int = 9, least: int = 3, level_only: tuple = ()) -> None:
    """Turns the metal of what stands into planks that join nothing. They lie level, and stand upright only where the metal is more than twice as
    high as it is long; their ends are staggered from row to row. `level_only`: planks that never stand upright. Brass frames and bosses that are
    shorter than `least` every way stay as they are. Pipes are dark steel with brass collars across them."""
    new = {"plate": "brass_strake", "bright": "brass_strake", "steel": "steel_strake", "aged": "dark_brass_strake"}
    look = {c: new[b.kind] for c, b in blocks.cells.items() if b.shape == "cube" and b.kind in new}
    run = _runs(look)
    small = {c for c, kind in look.items() if kind == "brass_strake" and max(run[c]) < least}
    for c, (x, y, z) in _runs({c: "pipe" for c, b in blocks.cells.items() if b.shape == "cube" and b.kind == "old_copper"}).items():
        ways = sorted(((x, c[0] % 8 == 0), (y, max(c[1], -c[1] - 1) % 8 == 0), (z, c[2] % 8 == 7)))   # alike on both sides of the ship
        look[c] = "brass_strake" if ways[2][0] > 2 * ways[1][0] and ways[2][1] else "steel_strake"
    run = _runs(look)
    for (x, y, z), kind in look.items():
        if (x, y, z) in small:
            continue
        a, b, up = run[x, y, z]
        level = max(a, b)
        if up > 2 * level and kind not in level_only:
            turn = "up_butt" if up > long and (z + 4 * ((x + y) % 5)) % long == 0 else "up_run"
        else:
            turn = "butt" if level >= 6 and (x + y + 4 * (z % 5) + 2 * (z // 5)) % long == 0 else "run"
        blocks.cells[x, y, z] = blocks.cells[x, y, z]._replace(kind=f"{kind} {turn}")
