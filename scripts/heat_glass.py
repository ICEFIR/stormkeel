"""Heat glass of the dwarven forges and the iron that holds it, at 32 pixels a block.

The glass is one sheet of 8 x 8 blocks, of which `client/HeatGlassModel` takes a quarter of a block at a time. Down the sheet go the kinds of
quarter: open glass, one with the end of a pane beside it, one with an end above or below, and both. Across go the calm glass and the three
parts of its gleam. Each kind is a picture of 2 x 2 blocks that closes on all sides, so the slow waves in the glass have no seam.

Nothing here is light: no glow and no shine of a fire is painted in, only what the glass and the metal are by day.
"""
from __future__ import annotations

import json
from pathlib import Path

import numpy as np

BLOCK, TILE = 32, 2                  # pixels of a block, and blocks after which the waves in the glass repeat
BAR, PLATE = 8, 16                   # pixels that a bar and the plate on a crossing cover of a pane, from its edge
IRON, BRONZE = np.array((62, 55, 50.0)), np.array((150, 98, 48.0))
AMBER = np.array((214, 128, 50.0))   # the sheet inside a kindled pane, which has a texture of its own so that a shader can let it shine
GLEAMS = 4
SHEET = 2 * GLEAMS                   # blocks of the whole sheet, each way
FRAME = 2                            # blocks of the sheet of the bars, each way
WAYS = ("up", "down", "left", "right")


def _noise(size: int, waves: int, seed: int) -> np.ndarray:
    """Soft patches about 0, spread 1, that join themselves on all sides; at most so many waves across."""
    rng, out = np.random.default_rng(seed), np.zeros((size, size))
    y, x = 2 * np.pi * (np.mgrid[0:size, 0:size] + 0.5) / size
    for _ in range(16):
        a, b = rng.integers(-waves, waves + 1, 2)
        if a or b:
            out += np.cos(a * x + b * y + rng.uniform(0, 2 * np.pi))
    return out / out.std()


def _soft(v: np.ndarray, a: float, b: float) -> np.ndarray:
    s = np.clip((v - a) / (b - a), 0, 1)
    return s * s * (3 - 2 * s)


def _lay(picture: np.ndarray, colour: tuple[int, int, int], alpha: np.ndarray) -> None:
    """Put a colour of its own strength over a see-through picture."""
    a, old = alpha[..., None], picture[..., 3:]
    new = a + old * (1 - a)
    picture[..., :3] = (np.array(colour, float) * a + picture[..., :3] * old * (1 - a)) / np.maximum(new, 1e-6)
    picture[..., 3:] = new


def glass() -> np.ndarray:
    """The sheet of the glass; see above for what lies where."""
    size = BLOCK * TILE
    wave, soot = _noise(size, 3, 5), _noise(size, 5, 3)
    row, column = np.mgrid[0:size, 0:size] % BLOCK + 0.5
    beside, level = np.minimum(column, BLOCK - column), np.minimum(row, BLOCK - row)
    rows = []
    for kind in range(4):
        edge = np.minimum(beside if kind & 1 else np.full_like(row, BLOCK), level if kind & 2 else np.full_like(row, BLOCK)) - BAR
        parts = []
        for gleam in range(GLEAMS):
            p = np.zeros((size, size, 4))
            _lay(p, (214, 112, 34), np.full(row.shape, 0.27))
            _lay(p, (255, 206, 120), 0.12 * _soft(np.round(wave * 4) / 4, 0, 1.6))
            _lay(p, (30, 14, 8), 0.42 * np.clip(1 - np.maximum(edge, 0) / 7, 0, 1) ** 1.5 * _soft(soot, -1.6, 1.0))   # soot by the frame, gone in the middle of a block
            if gleam:                # two streaks down across the pane
                along = (column + row + gleam * BLOCK) / (4 * BLOCK)
                for at, thick in ((0.62, 0.075), (0.80, 0.025)):
                    _lay(p, (255, 236, 196), 0.11 * (1 - _soft(np.abs(along - at), 0.7 * thick, 1.3 * thick)))
            lit = np.where((column < BLOCK / 2) & (beside <= level) | (row < BLOCK / 2) & (level <= beside), 1, 0.55) if kind == 3 else np.where((column if kind == 1 else row) < BLOCK / 2, 1, 0.55)
            _lay(p, (255, 214, 138), 0.62 * lit * ((edge >= 3) & (edge < 6)))                                         # the ground edge of a thick pane
            _lay(p, (120, 52, 16), 0.45 * ((edge >= 6) & (edge < 7)))
            parts.append(p)
        rows.append(np.concatenate(parts, 1))
    sheet = np.concatenate(rows)
    return np.round(sheet * (1, 1, 1, 255)).clip(0, 255).astype(np.uint8)


def _iron(size: int, seed: int, base: np.ndarray = IRON) -> np.ndarray:
    tone = _noise(size, 2 * size // BLOCK, seed) * 3.0 + _noise(size, 6 * size // BLOCK, seed + 1) * 1.6
    return base * (1 + np.round(tone / 2)[..., None] * 2 / 62)


def _rivet(c: np.ndarray, x: float, y: float, base: np.ndarray = IRON, r: float = 3) -> None:
    yy, xx = np.mgrid[0:len(c), 0:len(c)] + 0.5
    d, lean = np.hypot(xx - x, yy - y), xx + yy - x - y
    c[np.hypot(xx - x - 1, yy - y - 1) < r + 0.6] = base * 0.45
    for at, share in ((d < r, 1.45), ((d < r) & (lean > 1), 1.12), ((d < r) & (lean < -0.8 * r), 2.0)):
        c[at] = base * share


def bars() -> np.ndarray:
    """Four pictures of one block: half a bar along its left and right side, the plates in the corners, half a bar above and below, and plain iron."""
    y, x = np.mgrid[0:BLOCK, 0:BLOCK] + 0.5
    beside, level = np.minimum(x, BLOCK - x), np.minimum(y, BLOCK - y)
    def bar(edge: np.ndarray, *rivets: tuple[int, int]) -> np.ndarray:
        c = _iron(BLOCK, 11)
        c[(edge >= BAR - 1) & (edge < BAR)] = IRON * 0.55
        c[(edge >= BAR - 2) & (edge < BAR - 1)] = IRON * 1.4
        for at in rivets:
            _rivet(c, *at, r=2.4)
        return c
    plate = _iron(BLOCK, 17, BRONZE)
    rim = np.maximum(beside, level)
    plate[(rim >= PLATE - 1)] = BRONZE * 0.5
    plate[(rim >= PLATE - 2) & (rim < PLATE - 1)] = BRONZE * 1.35
    for at in ((6, 6), (26, 6), (6, 26), (26, 26)):
        _rivet(plate, *at, base=BRONZE)
    upright, across = (bar(edge, *(at[::way] for at in ((4, 8), (4, 24), (28, 8), (28, 24)))) for edge, way in ((beside, 1), (level, -1)))   # none lies half under a plate
    sheet = np.concatenate([np.concatenate([upright, plate], 1), np.concatenate([across, _iron(BLOCK, 13)], 1)])
    return sheet.clip(0, 255).astype(np.uint8)


def floor() -> np.ndarray:
    """The pane of glass that lies in a floor: thicker and browner, so that a fire below shows as an ember."""
    p = np.zeros((BLOCK, BLOCK, 4))
    wave = _noise(BLOCK, 2, 7)
    _lay(p, (92, 40, 14), np.full(wave.shape, 0.56))
    _lay(p, (196, 112, 46), 0.10 * _soft(np.round(wave * 4) / 4, 0, 1.6))
    return np.round(p * (1, 1, 1, 255)).clip(0, 255).astype(np.uint8)


def clear(gleam: bool = False) -> np.ndarray:
    """The thin glass right on running lava, which has to be seen: a breath of amber, and on one block of a pipe a stroke of light."""
    p = np.zeros((BLOCK, BLOCK, 4))
    _lay(p, (214, 132, 60), np.full((BLOCK, BLOCK), 0.13))
    if gleam:
        row, column = np.mgrid[0:BLOCK, 0:BLOCK] + 0.5
        for at, thick in ((0.42, 0.055), (0.55, 0.02)):
            _lay(p, (255, 236, 196), 0.26 * (1 - _soft(np.abs((column + row) / (2 * BLOCK) - at), 0.7 * thick, 1.3 * thick)))
    return np.round(p * (1, 1, 1, 255)).clip(0, 255).astype(np.uint8)


RING = 7   # sixteenths of a block that a ring is high


def ring() -> np.ndarray:
    """Bronze of a pipe: in its upper part one ring with a bright upper edge and rivets, plain below."""
    c = _iron(BLOCK, 37, BRONZE)
    high = 2 * RING
    for row, share in ((0, 1.55), (1, 1.3), (3, 0.6), (high - 4, 1.3), (high - 1, 0.45)):
        c[row] = c[row] * share
    for x in (4, 12, 20, 28):
        _rivet(c, x, high / 2, base=BRONZE, r=2)
    return c.clip(0, 255).astype(np.uint8)


def frame(opening: str, plate: str) -> np.ndarray:
    """A block of the outer frame as seen from the front: iron plates two blocks long with a bronze band along the opening."""
    y, x = np.mgrid[0:BLOCK, 0:BLOCK] + 0.5
    out, along = {"up": (BLOCK - y, x), "down": (y, x), "left": (BLOCK - x, y), "right": (x, y)}[opening]   # from the outer edge to the opening
    c = _iron(BLOCK, 23 if plate == "first" else 24)
    c[out < 2], c[(out >= 2) & (out < 3)] = IRON * 1.5, IRON * 0.55
    if plate == "first":
        c[along < 1], c[(along >= 1) & (along < 2)] = IRON * 0.4, IRON * 1.35
    else:
        c[along > BLOCK - 1] = IRON * 0.4
    band = (out >= 21) & (out < 27)
    c[band] = _iron(BLOCK, 29, BRONZE)[band]
    c[(out >= 21) & (out < 22)], c[(out >= 26) & (out < 27)] = BRONZE * 1.35, BRONZE * 0.55
    c[(out >= 28) & (out < 29)], c[out >= 29] = IRON * 1.4, IRON * 0.55
    at = {"up": (16, BLOCK - 11), "down": (16, 11), "left": (BLOCK - 11, 16), "right": (11, 16)}[opening]
    _rivet(c, *at)
    return c.clip(0, 255).astype(np.uint8)


def corner() -> np.ndarray:
    y, x = np.mgrid[0:BLOCK, 0:BLOCK] + 0.5
    edge = np.minimum(np.minimum(x, BLOCK - x), np.minimum(y, BLOCK - y))
    c = _iron(BLOCK, 31, BRONZE)
    c[edge < 2], c[(edge >= 2) & (edge < 3)] = BRONZE * 1.4, BRONZE * 0.5
    for at in ((9, 9), (23, 9), (9, 23), (23, 23)):
        _rivet(c, *at, base=BRONZE)
    return c.clip(0, 255).astype(np.uint8)


def pictures() -> dict[str, np.ndarray]:
    """Every texture of the glass and its frame, by name."""
    return {"heat_glass": glass(), "heat_glass_frame": bars(), "heat_glass_floor": floor(), "heat_glass_lid": clear(), "heat_glass_pipe": clear(True), "heat_glass_ring": ring(), "kindled_heat_glass": np.broadcast_to(AMBER.astype(np.uint8), (BLOCK, BLOCK, 3)).copy(), "forge_frame_corner": corner(), "forge_frame_side": _iron(BLOCK, 23).clip(0, 255).astype(np.uint8)} | {f"forge_frame_{way}_{plate}": frame(way, plate) for way in WAYS for plate in ("first", "second")}


def elements(state: dict[str, str], kindled: bool) -> list[dict[str, object]]:
    """The faces of a block of glass as boxes without thickness, for pictures made by the tools. `HeatGlassModel.faces` has the same for the game, and
    a test holds both against `mod/src/test/resources/heat_glass_faces.json`. The front is south."""
    ends = [state[k] != "true" for k in ("left", "right", "up", "down")]
    gleam, turned, out = int(state["gleam"]), state["turned"] == "true", []

    def face(side: str, low: tuple[float, ...], high: tuple[float, ...], texture: str, uv: tuple[float, ...], hidden: str = "", **more: object) -> None:
        """`hidden` is the side on which something solid hides it."""
        out.append({"from": list(low), "to": list(high), "faces": {side: {"texture": f"#{texture}", "uv": list(uv)} | ({"cullface": hidden} if hidden else {})}} | more)

    def flat(low: tuple[float, float], high: tuple[float, float], z: float, texture: str, uv: tuple[float, float, float, float], outside: bool = True, **more: object) -> None:
        """The same on the front and the back; on the back it runs from right to left."""
        u0, v0, u1, v1 = uv
        face("south", (*low, 16 - z), (*high, 16 - z), texture, uv, "south" if outside else "", **more)
        face("north", (*low, z), (*high, z), texture, (u1, v0, u0, v1), "north" if outside else "", **more)

    def depth(axis: int, at: float, far: bool, span: tuple[float, float], z: tuple[float, float], hidden: str = "") -> None:
        """The depth of the metal: a face that looks along `axis`, to the larger numbers if `far`."""
        side = (("west", "east"), ("down", "up"))[axis][far]
        low, high = ((at, span[0], z[0]), (at, span[1], z[1])) if axis == 0 else ((span[0], at, z[0]), (span[1], at, z[1]))
        face(side, low, high, "particle", (z[0], 16 - span[1], z[1], 16 - span[0]) if axis == 0 else (span[0], z[0], span[1], z[1]), hidden)

    def part(low: tuple[float, float], high: tuple[float, float], column: int, row: int) -> tuple[float, float, float, float]:
        """Its piece of one of the four pictures on the sheet of the bars."""
        return 8 * column + low[0] / 2, 8 * row + (16 - high[1]) / 2, 8 * column + high[0] / 2, 8 * row + (16 - low[1]) / 2

    for h in (0, 1):
        for v in (0, 1):
            kind = ends[h] + 2 * ends[2 + v]
            u, row = 4 * gleam + (3 - h if turned else h), 4 * kind + v
            flat((8 * h, 8 - 8 * v), (8 + 8 * h, 16 - 8 * v), 2.5, "glass", (u + turned, row, u + 1 - turned, row + 1))
    if kindled:
        flat((0, 0), (16, 16), 8, "amber", (0, 0, 16, 16), False, shade=False)
    for side, end in enumerate(ends):
        if end:
            low, high = [((0, 0), (4, 16)), ((12, 0), (16, 16)), ((0, 12), (16, 16)), ((0, 0), (16, 4))][side]
            flat(low, high, 0.5, "frame", part(low, high, 0, side // 2))
            axis, larger = side // 2, side in (1, 2)
            depth(axis, 12 if larger else 4, not larger, (0, 16), (0.5, 15.5))                                    # the side that looks into the pane
            depth(axis, 16 if larger else 0, larger, (0, 16), (0, 16), ("west", "east", "up", "down")[side])      # and the one at the edge of the block
    wide, high = (5 if ends[i] and ends[i + 1] else 8 for i in (0, 2))
    for h in (0, 1):
        for v in (0, 1):
            if ends[h] and ends[2 + v]:
                low = (0 if h == 0 else 16 - wide, 16 - high if v == 0 else 0)
                top = (low[0] + wide, low[1] + high)
                flat(low, top, 0, "frame", part(low, top, 1, 0))
                for z, hidden in (((0, 2.5), "north"), ((13.5, 16), "south")):   # its thin edges, in front of the glass on both sides
                    depth(0, top[0] if h == 0 else low[0], h == 0, (low[1], top[1]), z, hidden)
                    depth(1, top[1] if v == 1 else low[1], v == 1, (low[0], top[0]), z, hidden)
    return out


def floor_elements(on: dict[str, bool]) -> dict[str, list[dict[str, object]]]:
    """A block of glass that lies in a floor, for a strip that runs from north to south: its panes and its iron. `on` says to which sides the glass goes
    on. Iron bars cross the strip where a pane ends; along it, and round a block that stands alone, is only a thin edge. A side that stands free has
    a pane too."""
    alone = not on["north"] and not on["south"]
    deep = {side: 0 if on[side] else 4 if side in ("north", "south") and not alone else 1 for side in ("north", "east", "south", "west")}
    iron, x0, x1, z0, z1 = [], deep["west"], 16 - deep["east"], deep["north"], 16 - deep["south"]

    def box(low: tuple[float, ...], high: tuple[float, ...], hidden: dict[str, str], skin: dict[str, tuple[str, list[float]]] | None = None, sides: str = "north east south west up down") -> None:
        spans = {"north": (0, 1), "south": (0, 1), "west": (2, 1), "east": (2, 1), "up": (0, 2), "down": (0, 2)}
        faces = {}
        for side in sides.split():
            a, b = spans[side]
            plain = [low[a], 16 - high[1], high[a], 16 - low[1]] if b == 1 else [low[a], low[b], high[a], high[b]]
            texture, uv = (skin or {}).get(side, ("iron", plain))
            faces[side] = {"texture": f"#{texture}", "uv": uv} | ({"cullface": hidden[side]} if side in hidden else {})
        iron.append({"from": list(low), "to": list(high), "faces": faces})

    for side, low, high, rows in (("north", (0, 0), (16, deep["north"]), [0, 8, 8, 10]), ("south", (0, 16 - deep["south"]), (16, 16), [0, 14, 8, 16])):
        if deep[side]:
            bar = deep[side] == 4
            box((low[0], 13 if bar else 15, low[1]), (high[0], 16, high[1]), {s: s for s in (side, "east", "west", "up")}, {"up": ("frame", rows)} if bar else None)
    for side, a, b in (("west", 0, x0), ("east", x1, 16)):
        if deep[side]:
            box((a, 15, z0), (b, 16, z1), {side: side, "up": "up"}, sides=f"{'east' if side == 'west' else 'west'} {side} up down")
    glass = [{"from": [x0, 15.5, z0], "to": [x1, 15.5, z1], "faces": {"up": {"texture": "#glass", "uv": [x0, z0, x1, z1], "cullface": "up"}}}]
    for side in ("north", "east", "south", "west"):
        if on[side]:
            continue
        top, level = 16 - (3 if deep[side] == 4 else 1), side in ("north", "south")
        at, near = (15.5, (15, 16)) if side in ("south", "east") else (0.5, (0, 1))
        put = lambda a, b, z: (a, z) if level else (z, a)   # along the side, and how deep it lies
        low, high = put(0, 16, at), put(16, 16, at)
        glass.append({"from": [low[0], 1, low[1]], "to": [high[0], top, high[1]], "faces": {side: {"texture": "#glass", "uv": [0, 16 - top, 16, 15], "cullface": side}}})
        for a, b, y0, y1 in ((0, 1, 1, top), (15, 16, 1, top), (0, 16, 0, 1)):   # a thin edge round it, hidden together with it
            lo, hi = put(a, b, near[0]), put(b, b, near[1])
            box((lo[0], y0, lo[1]), (hi[0], y1, hi[1]), dict.fromkeys(("north", "east", "south", "west", "up", "down"), side))
    return {"glass": glass, "iron": iron}


def _box(low: tuple[float, ...], high: tuple[float, ...], texture: str = "iron", sides: str = "north east south west up down", skin: dict[str, list[float]] | None = None) -> dict[str, object]:
    """A box with the part of its texture that lies there; its sides are left out by the game where the edge of the block touches something solid."""
    edge = {"north": (2, 0, 0), "south": (2, 1, 16), "west": (0, 0, 0), "east": (0, 1, 16), "down": (1, 0, 0), "up": (1, 1, 16)}
    faces = {}
    for side in sides.split():
        axis, far, at = edge[side]
        a, b = ((0, 1), (2, 1), (0, 2))[(side in ("west", "east")) + 2 * (axis == 1)]
        uv = [low[a], 16 - high[1], high[a], 16 - low[1]] if b == 1 else [low[a], low[b], high[a], high[b]]
        faces[side] = {"texture": f"#{texture}", "uv": (skin or {}).get(side, [min(16, max(0, v)) for v in uv])} | ({"cullface": side} if (low, high)[far][axis] == at else {})
    return {"from": list(low), "to": list(high), "faces": faces}


THICK = 2   # sixteenths of a lid and of a riser


def lid_elements(on: dict[str, bool]) -> dict[str, list[dict[str, object]]]:
    """A block of the lid on a gutter, for a strip that runs from north to south: a thin bar across where a pane ends, and a thinner edge along its sides."""
    deep = {side: 0 if on[side] else 1.5 if side in ("north", "south") else 1 for side in ("north", "east", "south", "west")}
    z0, z1, x0, x1 = deep["north"], 16 - deep["south"], deep["west"], 16 - deep["east"]
    boxes = {"north": ((0, 0, 0), (16, THICK, z0)), "south": ((0, 0, z1), (16, THICK, 16)), "west": ((0, 0, z0), (x0, THICK, z1)), "east": ((x1, 0, z0), (16, THICK, z1))}
    return {"iron": [_box(*boxes[side]) for side in boxes if deep[side]], "glass": [_box((x0, THICK - 0.5, z0), (x1, THICK - 0.5, z1), "glass", "up")]}


def riser_elements(foot: float) -> dict[str, list[dict[str, object]]]:
    """The upright pane before a fall of one block: it stands at the north side of its block, from the height `foot` up."""
    iron = [_box((0, foot, 0), (1, 16, THICK)), _box((15, foot, 0), (16, 16, THICK)), _box((1, 15, 0), (15, 16, THICK), sides="north south up down"), _box((1, foot, 0), (15, foot + 1, THICK), sides="north south up down")]
    return {"iron": iron, "glass": [_box((1, foot + 1, THICK - 0.5), (15, 15, THICK - 0.5), "glass", "south")]}


OUT, GLASS_OUT = 2.5, 1   # how far a ring and the glass of a pipe stand out of their block


def pipe_elements(up: bool, down: bool, ring: bool) -> dict[str, list[dict[str, object]]]:
    """A block of a pipe: glass on four sides, thin bronze strips at the corners, and a ring at each free end, or in the middle at its foot."""
    far = 16 + GLASS_OUT
    bronze = [_box((x, 0, z), (x + 1.5, 16, z + 1.5), "bronze", "north east south west", dict.fromkeys(("north", "east", "south", "west"), [0, 8, 1.5, 16]))
              for x in (-GLASS_OUT, far - 1.5) for z in (-GLASS_OUT, far - 1.5)]
    for there, y in ((not up, 16 - RING), (not down or ring, 0)):
        if there:   # four beams round the glass, so that the lava stays open above and below
            uv = [0, 0, 16, RING]
            for low, high in (((-OUT, y, -OUT), (16 + OUT, y + RING, 0)), ((-OUT, y, 16), (16 + OUT, y + RING, 16 + OUT)), ((-OUT, y, 0), (0, y + RING, 16)), ((16, y, 0), (16 + OUT, y + RING, 16))):
                top = [0, 9, 16, 9 + OUT] if high[0] > 16 and low[0] < 0 else [9, 0, 9 + OUT, 16]   # plain bronze; the beam itself lies outside the picture
                part = _box(low, high, "bronze", skin=dict.fromkeys(("north", "east", "south", "west"), uv) | dict.fromkeys(("up", "down"), top))
                for face in part["faces"].values():
                    face.pop("cullface", None)   # it stands out of its block and is seen beside whatever touches it
                bronze.append(part)
    side = lambda way, low, high: {"from": low, "to": high, "faces": {way: {"texture": "#glass", "uv": [0, 0, 16, 16]}}}
    glass = [side("north", [0, 0, -GLASS_OUT], [16, 16, -GLASS_OUT]), side("south", [0, 0, far], [16, 16, far]), side("west", [-GLASS_OUT, 0, 0], [-GLASS_OUT, 16, 16]), side("east", [far, 0, 0], [far, 16, 16])]
    return {"iron": bronze, "glass": glass}


FACES = Path(__file__).resolve().parents[1] / "mod/src/test/resources/heat_glass_faces.json"


def face_examples() -> dict[str, list[str]]:
    """The faces of a turned, kindled block with the second part of a gleam, for every set of sides on which its pane goes on. Each is written as
    texture, the way it looks, its box and the side that hides it; glass with its quarter of the sheet."""
    ways = {"west": "-x", "east": "+x", "down": "-y", "up": "+y", "north": "-z", "south": "+z"}
    out = {}
    for bits in range(16):
        on = {k: str(bool(bits >> i & 1)).lower() for i, k in enumerate(("left", "right", "up", "down"))}
        out[str(bits)] = sorted(f"{f['texture'][1:]} {ways[side]} {' '.join(f'{c:g}' for c in (*e['from'], *e['to']))} {ways.get(f.get('cullface'), '-')}" + (f" {min(f['uv'][::2]):g} {f['uv'][1]:g}" if f["texture"] == "#glass" else "")
                                for e in elements(on | {"gleam": "2", "turned": "true"}, True) for side, f in e["faces"].items())
    return out


if __name__ == "__main__":
    FACES.write_text("{\n" + ",\n".join(f'"{k}": {json.dumps(v)}' for k, v in face_examples().items()) + "\n}\n")
