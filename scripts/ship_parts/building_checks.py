"""What can be said about a building without looking at it: where one can walk, what hangs in the air, what is lit."""
from __future__ import annotations

from collections import deque
from math import floor

from ship_parts.block_grid import AIR, STEP, Block, Blocks, Cell

SOFT = ("carpet", "_door", "_sign", "potted_", "pressure_plate", "lantern", "chain", "_rod", "torch", "candle", "flower_pot", "sail", "rail", "button", "ladder", "vine", "short_grass", "water")
Spot = tuple[int, int, float]    # column and height of the feet


def _name(b: Block) -> str:
    return b.id.partition("[")[0].partition(":")[2]


def open_to_walk(b: Block | None) -> bool:
    if b is None or b is AIR:
        return True
    name = _name(b)
    return name.endswith(SOFT) or name.startswith(SOFT) or name.endswith("_trapdoor") and ("half=top" in b.id or "open=true" in b.id)


def tops(b: Block | None) -> tuple[float, ...]:
    """Heights in a cell on which one can stand."""
    if open_to_walk(b):
        return ()
    if b.shape == "slab":
        return (1.0,) if b.top else (0.5,)
    if b.shape in ("stairs", "corner") and not b.top:
        return 0.5, 1.0
    if b.shape == "wall" or _name(b).endswith(("_fence", "_pane")):
        return ()
    return (1.0,)


def _ladder(g: Blocks, x: int, y: int, z: int) -> bool:
    b = g.cells.get((x, y, z))
    return bool(b) and b is not AIR and _name(b) == "ladder"


def walk(g: Blocks, start: Cell, jump: bool = False) -> set[Spot]:
    """Every spot a player reaches on foot from `start`, doors opened, without jumping unless told so."""
    def spots(x: int, y: int, z: int) -> list[Spot]:
        """Places to stand whose feet are in this cell or on its floor."""
        out = []
        here = g.cells.get((x, y, z))
        if _ladder(g, x, y, z):
            return [(x, y, float(z))]
        for h in ([0.0] if 1.0 in tops(g.cells.get((x, y, z - 1))) and open_to_walk(here) else []) + [t for t in tops(here) if t < 1]:
            room = [g.cells.get((x, y, z + k)) for k in (1, 2)[:1 if h == 0 else 2]]
            if all(open_to_walk(b) or k == 1 and b.shape == "slab" and b.top for k, b in enumerate(room)):
                out.append((x, y, z + h))
        return out

    lift = 1.25 if jump else 0.6
    first = spots(*start)
    seen, queue = set(first), deque(first)
    while queue:
        x, y, h = queue.popleft()
        for dx, dy in (*STEP, (0, 0)):
            for z in range(floor(h) - 1, floor(h) + 3):
                for s in spots(x + dx, y + dy, z):
                    climb = _ladder(g, x, y, floor(h))
                    if s not in seen and -1.0 <= s[2] - h <= (1.0 if climb else lift):
                        seen.add(s)
                        queue.append(s)
    return seen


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


LAMPS = ("lantern", "campfire", "candle", "torch", "shroomlight", "redstone_lamp")


def lamps(g: Blocks) -> list[Cell]:
    return [c for c, b in g.cells.items() if b is not AIR and _name(b).endswith(LAMPS)]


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
