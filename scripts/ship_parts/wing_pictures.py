"""The pictures of a fae wing that has smooth surfaces of its own: pearl, brushed gold, crystal, a vine, and one picture of plain light.

The glass is one crystal, deep at its foot and pale at its tip, with two cut lines. White is pearl with a fine joint at each block, gold is
brushed along the blade. All light comes from one picture of plain colours.
"""
from __future__ import annotations

from collections.abc import Sequence

import numpy as np

PICTURE = "neutron:block/wing_"
FINE, SPOT, ROW = 32, 16, 8                  # pixels along a block, along one colour of the light (one pixel at the game's last mip level), and how many colours lie beside each other
# Plain surfaces, as sRGB: the tile, its joint, and the edge beside the joint that catches the light.
TILES = {
    "white": ((246, 243, 238), (232, 228, 222), (250, 248, 244)),
    "gold": ((207, 177, 110), (192, 165, 102), (219, 188, 116)),   # the gold of `gold_trim`
    "deep_gold": ((190, 162, 99), (176, 150, 92), (202, 173, 107)),
    "dusk": ((92, 98, 115), (80, 85, 101), (100, 106, 123)),
    "groove": ((6, 18, 32), (5, 16, 29), (7, 20, 35)),
    "night": ((34, 40, 58), (28, 33, 49), (39, 46, 65)),
}
# The light, as sRGB, and how bright each is by itself: at rest, then by heat.
REST = {"pane": ((142, 208, 230), 15), "field": ((226, 241, 247), 15), "vein": ((33, 99, 128), 15), "border": ((84, 164, 206), 15), "line": ((176, 243, 236), 15)}
HEAT = {"pale": ((216, 212, 176), 14), "soft gold": ((244, 194, 104), 14), "gold": ((251, 208, 116), 15), "hot gold": ((255, 224, 150), 15), "white gold": ((255, 240, 204), 15), "white": ((255, 251, 238), 15)}
# The crystal itself under the light of the heat: it falls dark as the wing gets hot, so its strokes and rims stand out.
DARK = {"pane": (64, 138, 160), "field": (139, 163, 170), "vein": (42, 66, 79), "border": (146, 164, 147), "rim": (185, 204, 182)}


def _between(cold: tuple[int, int, int], dark: tuple[int, int, int], share: float) -> tuple[int, int, int]:
    """A colour on the way from one to the other, mixed as light."""
    a, b = ((np.array(c) / 255) ** 2.2 for c in (cold, dark))
    return tuple(int(v) for v in np.rint(255 * (a + (b - a) * share) ** (1 / 2.2)))


PLAIN = [k for k in DARK if k in REST and k != "pane"]   # the crystal itself has pictures of its own
LIGHT = [*((f"light {k}", v) for k, v in (*REST.items(), *HEAT.items()) if k != "pane"), *((f"light dark {k}", (DARK[k], 15)) for k in PLAIN), *((f"light dim {k}", (_between(REST[k][0], DARK[k], 0.65), 15)) for k in PLAIN),
         ("light bevel", ((232, 206, 142), 0)), ("light edge", ((240, 252, 253), 15))]
DIM, DROWNED = 0.2, 0.7                      # heat from which the crystal's own light is dim, and from which it is dark
JOINED = {"white": 4, "gold": 4, "deep_gold": 4}   # blocks one picture of a joined surface covers
GLASS, WINDOW, VINE = (8, 16), (8, 8), (16, 1)   # about how many blocks these pictures lie over
CUTS = ((1.3, -0.20), (-0.9, 0.33))          # of the glass: how far each line goes to the side from the foot to the tip, and where it crosses the middle


def across() -> dict[str, tuple[int, int]]:
    """Blocks that a picture covers side by side and one below the other, where it is more than one."""
    glass = {f"wing_{name}{end}": size for name, size in (("glass", GLASS), ("window", WINDOW)) for end in ("", "_dim", "_dark")}
    return {f"wing_{k}": (n, n) for k, n in JOINED.items()} | glass | {"wing_vine": VINE}


def _unrest(n: int, seed: int) -> np.ndarray:
    """A soft change from -1 to 1 over n by n pixels that joins itself on all sides."""
    rng, (y, x) = np.random.default_rng(seed), np.mgrid[:n, :n] * 2 * np.pi / n
    out = sum(np.sin(a * x + b * y + f) / (abs(a) + abs(b)) for a, b, f in zip(rng.integers(-2, 3, 14), rng.integers(1, 3, 14), rng.uniform(0, 7, 14)))
    return out / np.abs(out).max()


def _brushed(plain: tuple[int, int, int], n: int, seed: int) -> np.ndarray:
    """Gold with long faint strokes along the bar that begin and end softly."""
    rng = np.random.default_rng(seed)
    long = lambda: np.convolve(np.tile(rng.normal(size=n), 3), np.ones(25) / 25, "same")[n:2 * n] * 3 + rng.normal() * 0.35
    streak = np.array([long() for _ in range(n)])
    return np.array(plain) + (streak * 3.6 + _unrest(n, seed) * 6)[..., None] * (1, 0.95, 0.7)


def _pearl(n: int) -> np.ndarray:
    """White that leans to rose here and to green and blue there, with the joints of the blocks."""
    out = np.ones((n, n, 3)) * TILES["white"][0] + 4 * (_unrest(n, 3)[..., None] * (1.0, -0.6, 0.5) + _unrest(n, 8)[..., None] * (-0.8, 0.5, 0.9))
    out[::FINE] -= 6
    out[:, ::FINE] -= 6
    return out


def _tones(at: np.ndarray, stops: Sequence[tuple[float, tuple[int, int, int]]]) -> np.ndarray:
    return np.stack([np.interp(at, [s for s, _ in stops], [c[k] for _, c in stops]) for k in range(3)], -1)


def _squares(size: tuple[int, int]) -> tuple[np.ndarray, np.ndarray]:
    """Across from 0 to 1 and up from 0 to 1, for each pixel."""
    y, x = np.mgrid[:size[1] * FINE, :size[0] * FINE]
    return (x + 0.5) / (size[0] * FINE), 1 - (y + 0.5) / (size[1] * FINE)


def _glass() -> np.ndarray:
    """The crystal of a petal, deep at the foot and pale at the tip, a little lighter beyond each cut."""
    x, up = _squares(GLASS)
    out = _tones(up, ((0, (62, 146, 194)), (0.3, (112, 190, 222)), (0.65, (164, 219, 237)), (0.8, (216, 239, 246)), (1, (238, 249, 252))))
    for lean, off in CUTS:
        side = x - 0.5 - off - lean * (up - 0.5)
        out += (np.where(side > 0, 8, 0) + np.where(np.abs(side) < 0.008, 9, 0))[..., None]
    return out


def _window() -> np.ndarray:
    """The same crystal in a drum, palest in the middle, with one cut and a bright edge that goes in steps at its corners."""
    x, up = _squares(WINDOW)
    x, z = 2 * x - 1, 2 * up - 1
    out = _tones(np.maximum(np.abs(x), np.abs(z)) ** 1.5, ((0, (198, 234, 244)), (0.5, (142, 209, 232)), (1, (84, 166, 206))))
    out += np.where(x - 0.33 + 0.35 * z > 0, 9, 0)[..., None]
    deep = np.max([np.minimum((a - np.abs(x)) / 0.026, (b - np.abs(z)) / 0.034) for a, b in ((1.0, 0.62), (0.94, 0.82), (0.86, 1.0))], 0)
    return out + (np.array((240, 252, 253)) - out) * (np.clip(1 - deep, 0, 1) * 0.9)[..., None]


def _vine() -> np.ndarray:
    """One slender leaf vine engraved along the middle of the gold bar, the same to both sides."""
    x, up = _squares(VINE)
    X, Y = np.abs(x - 0.5) * VINE[0], (0.5 - up) * 0.64
    end, bend = 0.42 * VINE[0], 0.08
    stem = lambda at: bend * np.cos(at / end * 3 * np.pi)   # level in the middle, so that both halves are one line
    shape = np.where(X < end, np.abs(Y - stem(X)) - (0.028 - 0.018 * X / end), 9.0)
    for k in range(9):   # a leaf at each turn of the stem, growing outward, to one side and the other
        at, lean = end * (k + 0.55) / 9, 0.62 if k % 2 else -0.62
        dx, dy = X - at - 0.19 * np.cos(lean), Y - stem(at) - 0.19 * np.sin(lean)
        u, v = dx * np.cos(lean) + dy * np.sin(lean), dy * np.cos(lean) - dx * np.sin(lean)
        shape = np.minimum(shape, np.where(np.abs(u) < 0.19, np.abs(v) - 0.057 * (1 - (u / 0.19) ** 2), 9.0))
    out = np.ones((*x.shape, 3)) * TILES["gold"][0]
    for tone, part, share in (((234, 210, 150), np.roll(shape, -1, 0), 0.55), ((146, 118, 62), shape, 0.75)):   # the light on its lower edge, then the cut itself
        out += (np.array(tone) - out) * (np.clip(-part / 0.02 + 0.5, 0, 1) * share)[..., None]
    return out


def pictures() -> dict[str, np.ndarray]:
    """Every picture by its name, as (rows, columns, 3) of 0 to 255."""
    out = {}
    for name, (plain, joint, edge) in TILES.items():
        p = np.tile(np.uint8(plain), (FINE, FINE, 1))
        p[1], p[:, 1] = edge, edge
        p[0], p[:, 0] = joint, joint
        out[f"wing_{name}"] = p
    wide = {k: n * FINE for k, n in JOINED.items()}
    out |= {"wing_white": _pearl(wide["white"]), "wing_vine": _vine()} | {f"wing_{k}": _brushed(TILES[k][0], wide[k], seed) for seed, k in enumerate(("gold", "deep_gold"))}
    light = np.zeros((ROW * SPOT, ROW * SPOT, 3))
    for i, (_, (rgb, _)) in enumerate(LIGHT):
        light[i // ROW * SPOT:][:SPOT, i % ROW * SPOT:][:, :SPOT] = rgb
    out["wing_light"] = light
    for name, rest, dark in (("glass", _glass(), DARK["pane"]), ("window", _window(), DARK["rim"])):   # under the heat, as `DARK` says for its plain tone
        share = (np.array(dark) / REST["pane"][0]) ** 2.2
        for end, k in (("", 0), ("_dim", 0.65), ("_dark", 1)):
            out[f"wing_{name}{end}"] = 255 * ((rest.clip(0, 255) / 255) ** 2.2 * (1 + (share - 1) * k)).clip(0, 1) ** (1 / 2.2)
    return {k: np.uint8(np.rint(np.clip(v, 0, 255))) for k, v in out.items()}
