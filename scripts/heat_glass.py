"""Heat glass of the dwarven forges and the iron that holds it, at 32 pixels a block.

The glass is one sheet of 8 x 8 blocks, of which `client/HeatGlassModel` takes a quarter of a block at a time. Down the sheet go the kinds of
quarter: open glass, one with the end of a pane beside it, one with an end above or below, and both. Across go the calm glass and the three
parts of its gleam. Each kind is a picture of 2 x 2 blocks that closes on all sides, so the slow waves in the glass have no seam.

Nothing here is light: no glow and no shine of a fire is painted in, only what the glass and the metal are by day.
"""
from __future__ import annotations

import numpy as np

BLOCK, TILE = 32, 2                  # pixels of a block, and blocks after which the waves in the glass repeat
BAR, PLATE = 8, 16                   # pixels that a bar and the plate on a crossing cover of a pane, from its edge
IRON, BRONZE = np.array((62, 55, 50.0)), np.array((150, 98, 48.0))
AMBER = np.array((214, 128, 50.0))   # the sheet inside a kindled pane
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
    """Four pictures of one block: half a bar along its left and right side, the plates in the corners, half a bar above and below, and the amber sheet."""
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
    sheet = np.concatenate([np.concatenate([upright, plate], 1), np.concatenate([across, np.broadcast_to(AMBER, across.shape)], 1)])
    return sheet.clip(0, 255).astype(np.uint8)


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
    return {"heat_glass": glass(), "heat_glass_frame": bars(), "forge_frame_corner": corner(), "forge_frame_side": _iron(BLOCK, 23).clip(0, 255).astype(np.uint8)} | {f"forge_frame_{way}_{plate}": frame(way, plate) for way in WAYS for plate in ("first", "second")}
