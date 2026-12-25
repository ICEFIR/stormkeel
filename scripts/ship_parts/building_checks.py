"""What can be said about a building without looking at it: where one can walk, what would drop, what is lit.

Rooms are walked in quarters of a block, because half steps, stairs and thin walls fill only a part of theirs.
"""
from __future__ import annotations

from collections import deque
from collections.abc import Iterable, Iterator
from math import floor

from ship_parts.block_grid import AIR, COMPASS, DOORS, LANTERNS, STEP, Block, Blocks, Cell, reaches

SOFT = ("carpet", "_door", "_sign", "potted_", "pressure_plate", "chain", "_rod", "torch", "candle", "flower_pot", "sail", "rail", "button", "ladder", "vine", "short_grass", "poppy", "daisy", "wheat", "carrots", "water")
Spot = tuple[int, int, float]    # column and height of the feet
Quarter = tuple[int, int]        # counted in half blocks
Span = tuple[float, float]
TALL, STRIDE, DROP = 1.8, 0.6, 1.0   # a player's height, the step taken without a jump, and the deepest step down


def _name(b: Block) -> str:
    return b.id.partition("[")[0].partition(":")[2]


def open_to_walk(b: Block | None) -> bool:
    if b is None or b is AIR:
        return True
    name = _name(b)
    return name.endswith(SOFT) or name.startswith(SOFT) or name.endswith("_trapdoor") and ("half=top" in b.id or "open=true" in b.id)


# --- Walking -----------------------------------------------------------------------------------------------


_QUARTERS = {(0, 0), (1, 0), (0, 1), (1, 1)}   # x to the east, y to the north


def _side(f: int) -> set[Quarter]:
    """The two quarters of a cell on side f."""
    dx, dy = STEP[f % 4]
    return {q for q in _QUARTERS if q[0] == (dx + 1) // 2 and dx or q[1] == (dy + 1) // 2 and dy}


def _spans(g: Blocks, cell: Cell, q: Quarter) -> Span | None:
    """Height a block fills in one quarter of its cell, from 0 to 1; fences and walls stop a player higher than they look."""
    b = g.cells.get(cell)
    if open_to_walk(b):
        return None
    if b.shape == "wall" or reaches(b) == "fence":
        return 0.0, 1.5
    if b.shape == "slab":
        return (0.5, 1.0) if b.top else (0.0, 0.5)
    if b.shape == "half":
        return (0.0, 1.0) if q in _side(b.facing + 2) else None
    if b.shape in ("stairs", "corner"):
        bend, back = g.links(cell)["shape"], _side(b.facing + 2)
        half = _side(b.facing - 1 if bend.endswith("left") else b.facing + 1)
        high = back & half if bend.startswith("outer") else back | half if bend.startswith("inner") else back
        return (0.0, 1.0) if q in high else (0.5, 1.0) if b.top else (0.0, 0.5)
    return 0.0, 1.0


def walk(g: Blocks, start: Cell) -> set[Spot]:
    """Every spot a player reaches on foot from `start`: doors open by hand, ladders are climbed, nobody jumps."""
    columns: dict[Quarter, list[Span]] = {}
    heights: dict[tuple[int, int], list[int]] = {}
    for x, y, z in g.cells:
        heights.setdefault((x, y), []).append(z)

    def column(q: Quarter) -> list[Span]:
        if q not in columns:
            x, y = q[0] // 2, q[1] // 2
            found = ((z, _spans(g, (x, y, z), (q[0] % 2, q[1] % 2))) for z in sorted(heights.get((x, y), ())))
            columns[q] = [(z + s[0], z + s[1]) for z, s in found if s]
        return columns[q]

    def clear(q: Quarter, low: float, high: float) -> bool:
        return not any(a < high - 1e-6 and b > low + 1e-6 for a, b in column(q))

    def stands(q: Quarter, h: float) -> bool:
        """Whether a player, wider than a quarter, fits with a foot on this one."""
        squares = [[(q[0] + i + a, q[1] + j + b) for a in (0, 1) for b in (0, 1)] for i in (-1, 0) for j in (-1, 0)]
        return any(all(clear(s, h, h + TALL) for s in square) for square in squares)

    def ladder_top(q: Quarter, h: float) -> float:
        x, y, z = q[0] // 2, q[1] // 2, floor(h + 1e-6)
        while (b := g.cells.get((x, y, z))) and b is not AIR and _name(b).endswith("ladder"):
            z += 1
        return z if z > h else h

    first = [((2 * start[0] + i, 2 * start[1] + j), float(start[2])) for i in (0, 1) for j in (0, 1)]
    seen = {s for s in first if any(b == s[1] for _, b in column(s[0])) and stands(*s)}
    queue = deque(seen)
    while queue:
        q, h = queue.popleft()
        climbed = ladder_top(q, h)
        for dx, dy in STEP:
            n = (q[0] + dx, q[1] + dy)
            for _, top in column(n):
                rise = top - h
                if not -DROP - 1e-6 <= rise <= max(STRIDE, climbed - h) or (n, top) in seen:
                    continue
                high = max(top, h) + TALL   # the head has to pass on both sides of the step
                if stands(n, top) and clear(n, top, high) and clear(q, h, high):
                    seen.add((n, top))
                    queue.append((n, top))
    return {(q[0] // 2, q[1] // 2, h) for q, h in seen}


# --- Support, as the game asks for it ---------------------------------------------------------------------


_EARTH = ("grass_block", "dirt", "moss_block", "farmland")
_BEHIND = ("wall_torch", "ladder", "button")


def _firm(g: Blocks, cell: Cell, down: bool, whole: bool) -> bool:
    """Whether the underside (`down`) or the top of a block holds something: `whole` asks for the full face, else its middle is enough."""
    b = g.cells.get(cell)
    if b is None or b is AIR:
        return False
    if b.shape == "cube":
        return True
    if b.shape in ("slab", "stairs", "corner"):
        return b.top != down   # the flat side; a stair's other side is open in the middle
    if b.shape == "wall":
        return not whole and g.links(cell)["up"] == "true"
    name = _name(b)
    return not whole and (reaches(b) != "" or name == "chain" and "axis=y" in b.id or name == "lightning_rod")


def falling(g: Blocks) -> Iterator[tuple[Cell, str]]:
    """Blocks that the game would drop at their first update, each with what it lacks."""
    for c, b in g.cells.items():
        if b is AIR:
            continue
        name, (x, y, z) = _name(b), c
        below, above = (x, y, z - 1), (x, y, z + 1)
        under = g.cells.get(below, AIR)
        state = b.id
        back = ((b.facing + 2) % 4) if b.shape == "own" else 0
        behind = (x + STEP[back][0], y + STEP[back][1], z)
        if name in LANTERNS:
            hangs = "hanging=true" in state or b.kind in LANTERNS and b.top
            if not _firm(g, above if hangs else below, hangs, False):
                yield c, "a lantern without a firm middle to hang from or stand on"
        elif name.endswith(_BEHIND) and not g._sturdy(behind, back + 2):
            yield c, f"a {name} without a full face behind it"
        elif name == "vine":
            over = g.cells.get(above, AIR)
            if not g._sturdy(behind, back + 2) and not (over is not AIR and _name(over) == "vine" and over.facing == b.facing):
                yield c, "ivy without a full face behind it or ivy above"
        elif name.endswith("carpet") and under is AIR:
            yield c, "a carpet on air"
        elif name.endswith("pressure_plate") and not _firm(g, below, False, False):
            yield c, "a plate without a firm middle under it"
        elif name.endswith("_door"):
            upper = "half=upper" in state or b.kind in DOORS and b.top
            mate = g.cells.get(below if upper else above, AIR)
            swap = (lambda i: i.replace("half=upper", "half=lower")) if upper else (lambda i: i.replace("half=lower", "half=upper"))
            if mate is AIR or mate.id != swap(state) or mate.facing != b.facing:
                yield c, "half a door"
            elif not upper and not _firm(g, below, False, True):
                yield c, "a door without a full block under it"
        elif name.endswith("_bed"):
            head = "part=head" in state
            way = next(i for i, side in enumerate(COMPASS) if f"facing={side}" in state) if "facing=?" not in state else b.facing
            dx, dy = STEP[way]
            mate = g.cells.get((x - dx, y - dy, z) if head else (x + dx, y + dy, z), AIR)
            if mate is AIR or mate.id != state.replace("part=head", "part=foot") and mate.id != state.replace("part=foot", "part=head") or mate.id == state or mate.facing != b.facing:
                yield c, "half a bed"
        elif name in ("poppy", "oxeye_daisy", "short_grass") and (under is AIR or _name(under) not in _EARTH):
            yield c, "a plant without earth"
        elif name in ("wheat", "carrots") and (under is AIR or _name(under) != "farmland"):
            yield c, "a crop without a tilled field"
        elif name in ("sand", "gravel") and under is AIR:
            yield c, f"{name} on air"
        elif name == "cake" and (under is AIR or open_to_walk(under)):
            yield c, "a cake on nothing"


def loose(g: Blocks, ground: int = 0) -> list[Cell]:
    """Blocks that no chain of neighbours joins to the ground (cells at `ground` stand on it)."""
    solid = {c for c, b in g.cells.items() if b is not AIR}
    seen = {c for c in solid if c[2] <= ground}
    queue = deque(seen)
    while queue:
        x, y, z = queue.popleft()
        for d in ((1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0), (0, 0, 1), (0, 0, -1)):
            n = (x + d[0], y + d[1], z + d[2])
            if n in solid and n not in seen:
                seen.add(n)
                queue.append(n)
    return sorted(solid - seen)


# --- Light and pattern --------------------------------------------------------------------------------------


LAMPS = ("lantern", "campfire", "candle", "torch", "shroomlight", "redstone_lamp", "dark_iron_lamp", "wheel_lamp")


def gaps(g: Blocks, far: int = 3) -> list[Cell]:
    """Where a wall is open beside a door, up to `far` blocks to either side. The wall is followed: at each block it may step one further out
    or in, and at a corner it ends. A rail, a lamp or whatever else is no full block closes nothing.
    Only the first open place on each side is named."""
    full = lambda c: (b := g.cells.get(c, AIR)) is not AIR and b.shape == "cube"
    doors = {c for c, b in g.cells.items() if b is not AIR and _name(b).endswith("_door")}
    out = set()
    for x, y, z in doors:
        dx, dy = STEP[g.cells[x, y, z].facing % 4]
        for way in (-1, 1):
            at = lambda n, k: (x + way * n * dy + k * dx, y + way * n * dx + k * dy, z)   # n along the wall, k before or behind it
            stands = 0
            for n in range(1, far + 1):
                if at(n, 0) in doors:
                    continue
                found = [k for k in (stands, stands - 1, stands + 1) if full(at(n, k))]
                if not found:
                    if not any(full(at(n - 1, stands)) and full(at(n - 1, stands + k)) for k in (-1, 1)):   # else it was a corner
                        out.add(at(n, stands))
                    break
                stands = found[0]
    return sorted(out)


def lamps(g: Blocks) -> list[Cell]:
    return [c for c, b in g.cells.items() if b is not AIR and _name(b).endswith(LAMPS)]


WALL, ROOF, GLASS, HOLD = "a closed wall", "a closed ceiling", "glass", "something to hang from"
Wants = tuple[str, Iterable[tuple[Cell, Block | str]]]     # who asks, and what has to be at each place
LIGHTS = ("neutron:dark_iron_lantern", "dark_iron_lamp", "dark_iron_lamp_chain", "dark_iron_chain", "neutron:wheel_lamp")


class Lit(Blocks):
    """Blocks that remember every light and chain at the moment it is set, so that whatever takes its place later is noticed."""

    def __init__(self) -> None:
        super().__init__()
        self.lights: list[tuple[Cell, Block]] = []

    def put(self, x: int, y: int, z: int, kind: str, shape: str = "cube", facing: int | None = None, top: bool = False) -> None:
        super().put(x, y, z, kind, shape, facing, top)
        if kind.partition("[")[0] in LIGHTS:
            self.lights.append(((x, y, z), self.cells[x, y, z]))


def hung(who: str, g: Blocks) -> Wants:
    """The lanterns, great lamps, lamps let into stone and chains in one piece of a ship, and what those that hang are fixed to."""
    lights = g.lights if isinstance(g, Lit) else [(c, b) for c, b in g.cells.items() if b.kind.partition("[")[0] in LIGHTS]
    here = {c for c, _ in lights}
    up = {(x, y, z + 1) for (x, y, z), b in lights if b.kind.endswith("_chain") or "face=ceiling" in b.kind or "across=1,along=1" in b.kind}
    return who, [*lights, *((c, HOLD) for c in up - here)]


def _is_what(want: Block, found: Block) -> bool:
    """The same block in the same position. What a block takes over from its neighbours may be added to it, as the ends of a table are."""
    if want is AIR or found is AIR:
        return want is found
    (plain, _, state), (name, _, now) = (b.kind.rstrip("]").partition("[") for b in (want, found))
    return plain == name and set(filter(None, state.split(","))) <= set(now.split(",")) and found._replace(kind="") == want._replace(kind="")


def as_asked(asked: list[Wants], whole: Blocks) -> None:
    """The one look at a finished ship: every place that somebody asked for has to be what they asked for, or the ship is refused with their name. It does not matter who took it."""
    def fits(want: Block | str, c: Cell, found: Block) -> bool:
        if isinstance(want, Block):
            return _is_what(want, found)
        if want == HOLD:
            return _firm(whole, c, True, False)
        full = found.shape == "cube" and (want != GLASS or found.kind in ("clearglass", "amberglass", "pane"))
        return full or want == ROOF and found.shape == "slab" and found.top

    named = lambda b: b if isinstance(b, str) else "nothing" if b is AIR else b.kind
    for who, wants in asked:
        for c, want in sorted(wants, key=lambda w: w[0]):
            if not fits(want, c, found := whole.cells.get(c, AIR)):
                raise ValueError(f"{who} needs {named(want)} at {tuple(map(int, c))}, but the finished ship has {named(found)} there")


def near(cells: list[Cell], at: Cell, reach: int) -> bool:
    return any(sum(abs(a - b) for a, b in zip(c, at)) <= reach for c in cells)


def lit_windows(g: Blocks) -> list[Cell]:
    return [c for c, b in g.cells.items() if b is not AIR and b.kind == "lit"]


def plain_run(g: Blocks, kind: str, y: int) -> int:
    """Longest unbroken row of one material in the wall that faces the street at `y`, above its footing."""
    best = 0
    row = {(c[0], c[2]) for c, b in g.cells.items() if b is not AIR and c[1] == y and c[2] and b.kind == kind}
    for x, z in row:
        n = 0
        while (x + n, z) in row:
            n += 1
        best = max(best, n)
    return best
