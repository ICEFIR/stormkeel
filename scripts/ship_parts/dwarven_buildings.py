"""Koldrun building modules for cities and ships, made of block placements.

Every module stands in its own frame: the wall face it belongs to is the row y = 0, its front looks
along -y, and z = 0 is the floor. `seed` varies stones, shutters, lamps and roofs, never the size.
Sizes are whole blocks. Place a module with `Blocks.place(module, at, turns)`.
"""
from __future__ import annotations

from ship_parts.block_grid import EAST, NORTH, SOUTH, WEST, Blocks
from ship_parts.dwarven_kit import noise


def pick(seed: int, salt: int) -> float:
    return noise(seed, salt, 77)


# --- Openings and lights ---------------------------------------------------------------------------

def window(seed: int = 0, w: int = 1, h: int = 2, shutters: bool | None = None) -> Blocks:
    """Barred lit window with a sill and a stone hood; some have shutters."""
    g = Blocks()
    g.fill((0, w), (0, 1), (0, h), "bars", "own")
    g.fill((0, w), (1, 2), (0, h), "glow")
    g.fill((0, w), (-1, 0), (-1, 0), "tile", "slab", top=True)
    g.fill((0, w), (-1, 0), (h, h + 1), "tile", "stairs", SOUTH, top=True)
    if pick(seed, 1) < 0.45 if shutters is None else shutters:
        for x in (-1, w):
            g.fill((x, x + 1), (-1, 0), (0, h), "shutter", "own")
    return g


def tall_window(seed: int = 0, h: int = 6) -> Blocks:
    """Three-light pointed window between slim piers, for halls, chapels and keeps."""
    g = Blocks()
    g.fill((0, 3), (0, 1), (0, h), "bars", "own")
    g.fill((0, 3), (1, 2), (0, h + 1), "glow")
    g.put(1, 0, h, "bars", "own")
    g.put(0, 0, h, "ashlar", "stairs", EAST, top=True)
    g.put(2, 0, h, "ashlar", "stairs", WEST, top=True)
    for x in (-1, 3):
        g.fill((x, x + 1), (-1, 0), (0, h), "ashlar", "wall")
        g.put(x, -1, -1, "tile")
        g.put(x, -1, h, "tile", "slab")
    g.fill((0, 3), (-1, 0), (-1, 0), "tile", "slab", top=True)
    g.put(0, -1, h + 1, "tile", "stairs", WEST)
    g.put(1, -1, h + 1, "carved" if pick(seed, 1) < 0.6 else "brass")
    g.put(2, -1, h + 1, "tile", "stairs", EAST)
    g.put(1, -1, h + 2, "tile", "slab")
    return g


def cliff_window(seed: int = 0, roof: str = "") -> Blocks:
    """Dormer let into bare rock: a stone box with its own little roof."""
    g = Blocks()
    roof = roof or ("slate" if pick(seed, 1) < 0.7 else "tile")
    g.masonry((-1, 2), (-1, 1), (-1, 3), seed)
    g.fill((-1, 2), (-1, 0), (-1, 0), "tile")
    g.fill((0, 1), (-1, 0), (0, 2), "bars", "own")
    g.fill((0, 1), (0, 1), (0, 2), "glow")
    g.fill((-1, 2), (-2, -1), (2, 3), roof, "stairs", SOUTH)
    g.fill((-1, 2), (-1, 0), (3, 4), roof, "stairs", SOUTH)
    g.fill((-1, 2), (0, 1), (3, 4), roof)
    if pick(seed, 2) < 0.4:
        g.put(0, -2, -1, "tile", "slab", top=True)
        g.put(0, -2, 0, "lantern", "own")
    return g


def door(seed: int = 0) -> Blocks:
    """Timber door under a stone hood with a step and hanging lanterns."""
    g = Blocks()
    g.put(0, 0, 0, "door", "own")
    g.put(0, 0, 1, "door", "own", top=True)
    g.put(0, 1, 0, "air")
    g.put(0, 1, 1, "air")
    g.fill((-1, 2), (-1, 0), (2, 3), "tile", "stairs", SOUTH, top=True)
    g.put(0, -1, -1, "tile")
    for x in (-1, 1) if pick(seed, 1) < 0.5 else (1,):
        g.put(x, -1, 2, "tile", "slab")  # a lantern needs a full underside to hang from; the step of a stair has none
        g.put(x, -1, 1, "lantern", "own", top=True)
    return g


def lamp_post(seed: int = 0) -> Blocks:
    g = Blocks()
    g.put(0, 0, 0, "tile", "wall")
    g.put(0, 0, 1, "ashlar", "wall")
    g.put(0, 0, 2, "lantern", "own")
    return g


def wall_lamp(seed: int = 0) -> Blocks:
    """Lantern on a chain from a stone bracket."""
    g = Blocks()
    g.put(0, -1, 3, "tile", "stairs", SOUTH, top=True)
    if pick(seed, 1) < 0.5:
        g.put(0, -1, 2, "chain", "own")
        g.put(0, -1, 1, "lantern", "own", top=True)
    else:
        g.put(0, -1, 2, "lantern", "own", top=True)
    return g


# --- Runs, repeated by bay ---------------------------------------------------------------------------

def arcade(seed: int = 0, bays: int = 4, h: int = 6, open_lights: bool = False) -> Blocks:
    """Pillared gallery: three blocks to a bay, two of them open under a stepped arch.

    `open_lights` leaves out the lattice, whose bars hide the light when seen from far along the wall."""
    g = Blocks()
    n = 3 * bays + 1
    g.masonry((0, n), (0, 1), (0, h), seed)
    g.fill((0, n), (-1, 0), (0, 1), "tile")
    g.fill((0, n), (-1, 0), (h - 1, h), "brick")
    g.fill((0, n), (-2, -1), (h - 1, h), "tile", "stairs", SOUTH, top=True)
    g.fill((0, n), (-2, 0), (h, h + 1), "tile", "slab")
    for b in range(bays + 1):
        g.fill((3 * b, 3 * b + 1), (-1, 0), (1, h - 1), "ashlar")
    for b in range(bays):
        lit = pick(seed, b) < 0.7
        x = 3 * b + 1
        g.fill((x, x + 2), (0, 1), (1, h - 2), *(("glow",) if open_lights and lit else ("bars", "own")))
        g.fill((x, x + 2), (1, 2), (1, h - 2), "glow" if lit and not open_lights else "tile")
        g.put(x, -1, h - 2, "ashlar", "stairs", EAST, top=True)
        g.put(x + 1, -1, h - 2, "ashlar", "stairs", WEST, top=True)
    return g


def battlement(seed: int = 0, length: int = 9) -> Blocks:
    """Corbelled parapet standing one block out from the wall; odd lengths end on a merlon."""
    g = Blocks()
    g.fill((0, length), (-1, 0), (-1, 0), "tile", "stairs", SOUTH, top=True)
    for x in range(length):
        if x % 2 == 0:
            g.masonry((x, x + 1), (-1, 0), (0, 1), seed)
            g.put(x, -1, 1, "tile", "slab")
        else:
            g.put(x, -1, 0, "tile", "slab")
    return g


def stairs(seed: int = 0, rise: int = 6, w: int = 2) -> Blocks:
    """Straight flight climbing along +x against a wall, with a stepped outer balustrade."""
    g = Blocks()
    for i in range(rise):
        g.fill((i, i + 1), (-w, 0), (i, i + 1), "ashlar", "stairs", WEST)
        g.masonry((i, i + 1), (-w, 0), (max(0, i - 2), i), seed)
        g.masonry((i, i + 1), (-w - 1, -w), (max(0, i - 2), i + 1), seed)
        g.put(i, -w - 1, i + 1, "tile", "wall")
    return g


def terrace(seed: int = 0, length: int = 13, h: int = 5, depth: int = 4) -> Blocks:
    """Retaining wall with piers, a paved top, a parapet and lamps; z = 0 is the foot, h the paving."""
    g = Blocks()
    g.masonry((0, length), (0, 1), (0, h), seed)
    g.fill((0, length), (0, depth), (h - 1, h), "ashlar")
    g.fill((0, length), (-1, 0), (h - 1, h), "tile", "stairs", SOUTH, top=True)
    for x in range(0, length, 4):
        g.place(buttress(seed + x, h - 1, 2), (x, 0, 0))
    g.fill((0, length), (0, 1), (h, h + 1), "tile", "wall")
    for x in range(0, length, 4):
        g.put(x, 0, h, "ashlar")
        g.put(x, 0, h + 1, "lantern" if pick(seed, x) < 0.6 else "tile", "own" if pick(seed, x) < 0.6 else "slab")
    return g


def buttress(seed: int = 0, h: int = 9, depth: int = 4) -> Blocks:
    """Raking pier one block wide, stepped back to the wall as it climbs."""
    g = Blocks()
    out = lambda z: max(1, round(depth * (1 - z / h)))
    for z in range(h):
        g.masonry((0, 1), (-out(z), 0), (z, z + 1), seed)
        if out(z + 1) < out(z) or z == h - 1:
            g.put(0, -out(z), z, "tile", "stairs", SOUTH)
    return g


# --- Roofs and whole buildings -------------------------------------------------------------------------

def gable_roof(w: int, d: int, kind: str = "slate", seed: int = 0) -> Blocks:
    """Pitched roof over w x d with a one-block eave; the ridge runs along x."""
    g = Blocks()
    rows = (d + 2) // 2
    for k in range(rows):
        lo, hi = -1 + k, d - k
        if hi > lo:
            g.fill((-1, w + 1), (lo, lo + 1), (k, k + 1), kind, "stairs", SOUTH)
            g.fill((-1, w + 1), (hi, hi + 1), (k, k + 1), kind, "stairs", NORTH)
            for x in (0, w - 1):
                g.masonry((x, x + 1), (lo + 1, hi), (k, k + 1), seed)
    if d % 2:
        g.fill((-1, w + 1), (d // 2, d // 2 + 1), (rows, rows + 1), kind, "slab")
    return g


def hip_roof(w: int, d: int, kind: str = "slate", seed: int = 0) -> Blocks:
    """Stepped pyramid roof with a one-block eave and a stone finial."""
    g = Blocks()
    k = 0
    while w + 2 - 2 * k > 0 and d + 2 - 2 * k > 0:
        x0, x1, y0, y1 = k - 1, w - k, k - 1, d - k
        if x1 - x0 < 1 or y1 - y0 < 1:
            g.fill((x0, x1 + 1), (y0, y1 + 1), (k, k + 1), kind)
            break
        for f, xs, ys in ((SOUTH, (x0 + 1, x1), (y0, y0 + 1)), (NORTH, (x0 + 1, x1), (y1, y1 + 1)), (WEST, (x0, x0 + 1), (y0 + 1, y1)), (EAST, (x1, x1 + 1), (y0 + 1, y1))):
            g.fill(xs, ys, (k, k + 1), kind, "stairs", f)
        for f, x, y in ((SOUTH, x1, y0), (EAST, x1, y1), (NORTH, x0, y1), (WEST, x0, y0)):
            g.put(x, y, k, kind, "corner", f)
        g.put((x0 + x1) // 2, y0 + 1, k, "timber")  # rafter: joins each ring to the next, face to face
        k += 1
    g.put(w // 2, d // 2, k + (w % 2 and d % 2), "tile", "wall")
    return g


def _shell(g: Blocks, w: int, d: int, z: tuple[int, int], seed: int) -> None:
    """Four walls with dressed corners around an open inside."""
    g.fill((1, w - 1), (1, d - 1), z, "air")
    for ys in ((0, 1), (d - 1, d)):
        g.masonry((0, w), ys, z, seed)
    for xs in ((0, 1), (w - 1, w)):
        g.masonry(xs, (0, d), z, seed)
    for x in (0, w - 1):
        for y in (0, d - 1):
            g.fill((x, x + 1), (y, y + 1), z, "ashlar")


def _wall_windows(g: Blocks, seed: int, w: int, d: int, z: int, door_at: int = -1) -> None:
    """Front windows in a mirrored rhythm, leaving the door free, and one every three blocks down the sides."""
    if w >= 9:
        for x in (1, w - 3):
            g.place(window(seed + x, w=2), (x, 0, z), over=True)
    for x in range(1, w - 1, 2) if w < 9 else (w // 2,):
        if abs(x - door_at) > 1 or door_at < 0:
            g.place(window(seed + x), (x, 0, z), over=True)
    for y in range(2, d - 2, 3) if d > 4 else (d // 2,):
        g.place(window(seed + 31 + y, shutters=False), (0, y + 1, z), turns=3, over=True)
        g.place(window(seed + 57 + y, shutters=False), (w, y, z), turns=1, over=True)


def house(seed: int = 0, w: int = 7, d: int = 6, floors: int = 1, roof: str = "") -> Blocks:
    """Small stone house: dark plinth, door, lit windows, gabled or hipped roof, and sometimes a flue."""
    g = Blocks()
    top, entry = 4 * floors, w // 2 if w > 5 else 1
    _shell(g, w, d, (0, top), seed)
    g.fill((0, w), (0, d), (-1, 0), "tile")
    for f in range(floors):
        if f:
            g.fill((1, w - 1), (1, d - 1), (4 * f - 1, 4 * f), "timber")
            g.fill((0, w), (-1, 0), (4 * f - 1, 4 * f), "tile", "slab", top=True)
        _wall_windows(g, seed + 11 * f, w, d, 4 * f + 1, -1 if f else entry)
    g.place(door(seed), (entry, 0, 0), over=True)
    kind = roof or ("slate" if pick(seed, 5) < 0.8 else "red")
    if pick(seed, 6) < 0.6 or w > d + 2:
        g.place(gable_roof(w, d, kind, seed), (0, 0, top))
    else:
        g.place(hip_roof(w, d, kind, seed), (0, 0, top))
    if pick(seed, 7) < 0.6:
        g.masonry((1, 2), (d - 2, d - 1), (top, top + 5), seed)
        g.put(1, d - 2, top + 5, "tile", "wall")
    return g


def watchtower(seed: int = 0, w: int = 7, h: int = 14, roof: str = "red") -> Blocks:
    """Square tower: battered foot, slit windows, corbelled fighting deck and an open lantern roof."""
    g = Blocks()
    _shell(g, w, w, (0, h), seed)
    for turns, at in enumerate(((0, 0, 0), (w, 0, 0), (w, w, 0), (0, w, 0))):
        side = Blocks()
        side.fill((-1, w), (-1, 0), (0, 2), "tile")
        side.fill((-1, w + 1), (-1, 0), (2, 3), "tile", "stairs", SOUTH)
        for z in range(4, h - 3, 5):
            side.place(window(seed + z + turns, h=2, shutters=False), (w // 2, 0, z))
        side.place(battlement(seed + turns, w), (0, 0, h))
        side.put(-1, -1, h - 1, "tile")
        side.masonry((-1, 0), (-1, 0), (h, h + 1), seed)
        side.put(-1, -1, h + 1, "tile", "slab")
        g.place(side, at, turns, over=True)
    g.fill((0, w), (0, w), (h - 1, h), "ashlar")
    c = w // 2
    for x in (c - 2, c + 2):
        for y in (c - 2, c + 2):
            g.fill((x, x + 1), (y, y + 1), (h, h + 3), "ashlar", "wall")
    g.place(hip_roof(5, 5, roof, seed), (c - 2, c - 2, h + 3))
    g.fill((c - 2, c + 3), (c, c + 1), (h + 3, h + 4), "timber")  # tie beam for the lantern
    for x in (c - 2, c + 2):
        for y in (c - 2, c + 2):
            g.put(x, y, h + 3, "timber")
    g.put(c, c, h + 2, "lantern", "own", top=True)
    return g


# One sample of every module, in the order of the review sheet.
SAMPLES = {
    "window": lambda: window(1, w=2), "tall window": lambda: tall_window(1), "cliff window": lambda: cliff_window(4), "door": lambda: door(2),
    "lamps": lambda: _lamps(), "arcade": lambda: arcade(3), "battlement": lambda: battlement(1, 11), "stairs": lambda: stairs(1, 7),
    "terrace": lambda: terrace(2, 13), "buttress": lambda: buttress(1), "gable roof": lambda: gable_roof(7, 7), "hip roof": lambda: hip_roof(7, 7, "red"),
    "small house": lambda: house(3), "tall house": lambda: house(12, 7, 7, 2), "watchtower": lambda: watchtower(1),
}


def _lamps() -> Blocks:
    g = Blocks()
    g.place(lamp_post(), (0, -3, 0))
    g.place(wall_lamp(2), (3, 0, 0))
    return g
