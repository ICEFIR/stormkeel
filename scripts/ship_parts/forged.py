"""The forged look of a great gun: long plates, hoops and brass rings that run on over many blocks, and a cog set into the steel.

A tile hangs on what lies around its face, as Create's connected textures draw it. `Kind` says how far a face runs on:
`plate` like every joined block of ours; `hoop` only across its axis, since a ring on a stepped barrel turns a corner at
every block and would show a frame round each of them.
"""
from __future__ import annotations

import math
from typing import NamedTuple

import numpy as np

from faction_blocks import BASE, METAL, N, Grid, Tile, _drawn, _edge, _mix, rgba
from ship_parts.game_textures import SIDES

STEEL = (0.285, 0.294, 0.318)
# What heat does to bright steel: soot at the muzzle, straw and blue where the charge burns.
TEMPER = {"plain": STEEL, "smoke": (0.232, 0.238, 0.258), "soot": (0.200, 0.203, 0.216), "black": (0.165, 0.165, 0.172), "straw": (0.318, 0.284, 0.244), "blue": (0.200, 0.232, 0.322)}
CREST = 4          # blocks across the cog


class Joined(NamedTuple):
    group: str          # blocks of one group run on into each other
    hoop: bool = False


JOINED = {"forged_steel": Joined("steel"), "steel_hoop": Joined("steel hoop", True), "brass_hoop": Joined("brass hoop", True), "cog_crest": Joined("steel"),
          "forged_brass": Joined("brass"), "forged_bronze": Joined("bronze"), "brass_strake": Joined("strake"), "steel_strake": Joined("steel strake")}


def _inks(base, steps=METAL) -> dict:
    lean = (-0.03, -0.015, 0.0, 0.01, 0.02)
    return {k: rgba((base[0] * s * (1 + w), base[1] * s, base[2] * s * (1 - w))) for k, s, w in zip("abcde", steps, lean)}


FORGED = (0.60, 0.80, 1.0, 1.10, 1.42)


def _field() -> list[str]:
    """Forged steel without a frame: a few long, faint hammer strokes that lead over the edge of the tile."""
    g = Grid("c")
    for x, y, long, ink in ((1, 3, 5, "d"), (9, 5, 4, "b"), (13, 11, 5, "d"), (4, 9, 4, "b"), (7, 13, 3, "d")):
        g.box((x, x + long), (y, y + 1), ink)
    return g.rows()


def plate(joined: int, base) -> Tile:
    """A plate of any size with one lit and one dark edge, and nothing between its blocks."""
    faint = _inks(base, (0.60, 0.955, 1.0, 1.045, 1.42))
    edge = _inks(base, FORGED)
    rows = _field()
    out = [[faint[k] for k in row] for row in rows]
    for y in range(N):
        for x in range(N):
            depth, side = _edge(joined, x, y)
            if depth == 0:
                out[y][x] = edge[{"up": "e", "left": "d", "right": "b", "down": "a"}[side]]
            elif depth == 1:
                out[y][x] = edge[{"up": "d", "left": "c", "right": "c", "down": "b"}[side]]
    return _drawn(out)


def steel(joined: int, temper: str = "plain") -> Tile:
    return plate(joined, TEMPER[temper])


def riveted(joined: int, base) -> Tile:
    """The same with a rivet every half block along each of its edges."""
    px, inks = plate(joined, base).pixels(), _inks(base, (0.62, 0.82, 1.0, 1.2, 1.5))
    for i, side in enumerate(("up", "right", "down", "left")):
        if joined >> i & 1:
            continue
        for along in (3, 11):
            x, y = {"up": (along, 4), "down": (along, 10), "left": (4, along), "right": (10, along)}[side]
            for a, b, ink in ((0, 0, "e"), (1, 0, "d"), (0, 1, "d"), (1, 1, "b"), (2, 1, "a"), (1, 2, "a"), (2, 2, "a")):
                px[y + b][x + a] = inks[ink]
    return _drawn(px)


def strake(butt: bool, base) -> Tile:
    """One block of a long plank on a hull or a wall. Nothing is joined: its ends are open, and where a plank ends stands a `butt`."""
    inks = _inks(base, (0.58, 0.86, 1.0, 1.08, 1.34))
    g = Grid("c").box((0, 16), (0, 1), "d").box((0, 16), (15, 16), "a").box((0, 16), (14, 15), "b")
    for x, y, long in ((2, 5, 6), (10, 9, 5), (15, 5, 3), (4, 11, 4)):
        g.box((x, x + long), (y, y + 1), "d" if y < 10 else "b")
    if butt:
        g.box((0, 1), (1, 15), "a").box((1, 2), (1, 14), "e")
        for y in (4, 10):
            g.box((3, 5), (y, y + 2), "e").dots("a", (5, y + 2), (4, y + 2), (5, y + 1)).dots("d", (4, y + 1))
    return Tile(g.rows(), inks)


def _hoop(joined: int, base, rivets: bool) -> Tile:
    """A band about a barrel, bordered only where it ends along the barrel; `joined` says so for each side."""
    inks = _inks(base, (0.52, 0.80, 1.0, 1.16, 1.50)) | {"r": rgba(tuple(1.75 * c for c in base)), "s": rgba(tuple(2.4 * c for c in base))}
    g = Grid("c")
    ends = [s for i, s in enumerate(("up", "right", "down", "left")) if not joined >> i & 1]
    for side in ends:
        lit = side in ("up", "left")
        for depth, ink in enumerate("ed" if lit else "ab"):
            at = {"up": ((0, N), (depth, depth + 1)), "down": ((0, N), (N - 1 - depth, N - depth)), "left": ((depth, depth + 1), (0, N)), "right": ((N - 1 - depth, N - depth), (0, N))}[side]
            g.box(*at, ink)
        if rivets:
            for along in (3, 11):
                k = 4 if lit else N - 6
                x, y = (along, k) if side in ("up", "down") else (k, along)
                g.box((x, x + 3), (y, y + 3), "a").box((x, x + 2), (y, y + 2), "r").dots("s", (x, y))
        else:   # a turned groove beside the border
            k = 4 if lit else N - 5
            g.box(*(((0, N), (k, k + 1)) if side in ("up", "down") else ((k, k + 1), (0, N))), "b")
    return Tile(g.rows(), inks)


def _in_crest(dx: float, dy: float) -> bool:
    """The ship's cog, eight broad teeth, a round hole and a boss in it, in pixels from its middle."""
    r, turn = math.hypot(dx, dy), math.degrees(math.atan2(dy, dx)) % 45
    return 14 <= r <= 23.5 or r < 7 or 23.5 < r <= 30 and abs(turn - 22.5) > 12


def crest(row: int, column: int, temper: str = "blue") -> Tile:
    """One block of the ship's cog, brass let into the steel: a dark joint runs round it."""
    size, field = CREST * N, steel(255, temper).pixels()
    brass, dark = _inks(BASE["brass"], (0.55, 0.80, 1.0, 1.14, 1.34)), _inks(TEMPER[temper], FORGED)["a"]
    mid = (size - 1) / 2
    inside = lambda x, y: _in_crest(x - mid, y - mid)
    out = []
    for j in range(N):
        line = []
        for i in range(N):
            x, y = column * N + i, row * N + j
            if inside(x, y):
                line.append(brass["a"] if not inside(x + 1, y) or not inside(x, y + 1) else brass["e"] if not inside(x - 1, y) or not inside(x, y - 1) else brass["c"])
            else:
                line.append(dark if any(inside(x + a, y + b) for a in (-1, 0, 1) for b in (-1, 0, 1)) else field[j][i])
        out.append(line)
    return _drawn(out)


STRAKES = {"brass_strake": BASE["brass"], "steel_strake": tuple(1.06 * c for c in STEEL)}


def tile(kind: str, look: str, joined: int) -> Tile:
    if kind == "forged_steel":
        return steel(joined, look or "plain")
    if kind == "forged_brass":
        return riveted(joined, BASE["brass"])
    if kind == "forged_bronze":
        return riveted(joined, BASE["bronze"])
    if kind in STRAKES:
        return strake(look == "butt", STRAKES[kind])
    if kind == "cog_crest":
        return crest(*divmod(int(look), CREST))
    return _hoop(joined, BASE["brass"] if kind == "brass_hoop" else tuple(0.82 * c for c in STEEL), kind == "steel_hoop")


# --- What lies around a face --------------------------------------------------------------------------------------------

TO_GAME, TO_SHIP = (lambda v: (v[0], v[2], -v[1])), (lambda v: (v[0], -v[2], v[1]))


def _add(a, b, k: int = 1):
    return tuple(x + k * y for x, y in zip(a, b))


def around(cells: dict, at, out, right, down, axis: int = 0) -> int:
    """The eight neighbours a face runs on into, as bits in the order of `faction_blocks`; places and ways in the ship's axes."""
    kind = cells[at].kind.partition(" ")[0]
    mine = JOINED[kind]
    same = lambda c: (b := cells.get(c)) is not None and (k := JOINED.get(b.kind.partition(" ")[0])) is not None and k.group == mine.group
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
        if name not in JOINED:
            continue
        for face, (o, r, d) in SIDES.items():
            out, right, down = map(TO_SHIP, (o, r, d))
            front = cells.get(_add(at, out))
            if front is not None and solid(front):
                continue
            joined = around(cells, at, out, right, down)
            if name == "cog_crest" and look.endswith(face):
                spec = (name, look.split()[0], 0)
            else:
                spec = ("forged_steel", "blue", joined) if name == "cog_crest" else (name, look, joined)
            if spec not in tiles:
                tiles[spec] = tile(*spec)
            corner = np.array(at) + 0.5 + 0.5 * np.array(out)
            r_, d_ = 0.5 * np.array(right), 0.5 * np.array(down)
            yield np.array([corner - r_ + d_, corner + r_ + d_, corner + r_ - d_, corner - r_ - d_]), tiles[spec], face


def crest_cells(x: int, r: int):
    """The cog on both sides and on the back of a barrel of this radius, drawn about its axis: each place with its kind."""
    half = CREST // 2
    for n in range(CREST * CREST):
        row, column = divmod(n, CREST)
        yield (x + column, -r, half - 1 - row), f"cog_crest {n} south"
        yield (x + CREST - 1 - column, r - 1, half - 1 - row), f"cog_crest {n} north"
        yield (x + column, half - 1 - row, r - 1), f"cog_crest {n} up"


FORGE = {"steel": "forged_steel plain", "plate": "forged_brass", "bright": "forged_brass", "aged": "forged_bronze"}


def forge(blocks) -> None:
    """Gives the whole blocks of a machine the joined look, in place."""
    for at, b in list(blocks.cells.items()):
        if b.shape == "cube" and b.kind in FORGE:
            blocks.cells[at] = b._replace(kind=FORGE[b.kind])


def planks(blocks, long: int = 9, least: int = 3) -> None:
    """Turns the brass and the steel of a hull into planks that lie level; their ends are staggered from row to row. Brass frames and bosses, which
    are shorter than `least`, stay as they are."""
    for old, new in (("plate", "brass_strake"), ("steel", "steel_strake")):
        whole = {c for c, b in blocks.cells.items() if b.shape == "cube" and b.kind == old}
        run = dict.fromkeys(whole, 0)
        for step in ((1, 0, 0), (0, 1, 0)):
            for start in whole:
                if _add(start, step, -1) in whole:
                    continue
                row = [start]
                while (after := _add(row[-1], step)) in whole:
                    row.append(after)
                for c in row:
                    run[c] = max(run[c], len(row))
        for x, y, z in whole:
            if old == "plate" and run[x, y, z] < least:
                continue
            blocks.cells[x, y, z] = blocks.cells[x, y, z]._replace(kind=f"{new} {'butt' if (x + y + 4 * (z % 5) + 2 * (z // 5)) % long == 0 else 'run'}")
