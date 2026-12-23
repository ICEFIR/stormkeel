"""Forge lava: one drawing for the game and for films, 16 pixels a block.

Everything is a sum of plane waves with whole numbers of turns across the picture and over the loop, so a picture joins
itself on every side and the last frame runs into the first. Rows count upwards; `t` runs from 0 to 1 over one loop.
"""
from __future__ import annotations

from functools import lru_cache
from typing import NamedTuple

import numpy as np

PX = 16
LAKE, TALL, FIRE = 16 * PX, 8 * PX, 4 * PX  # pixels until the lake, a stream along its way, and the furnace repeat; every frame costs memory
RUN, FALL = 20, 8             # lanes, each a block wide, across a broad stream and a fall
# From cold crust to the hottest vein, as seen on the screen.
SHADES = np.array([(24, 14, 13), (42, 19, 14), (72, 25, 13), (114, 36, 11), (160, 52, 10), (200, 74, 10), (228, 102, 13), (244, 136, 24), (250, 170, 48), (252, 202, 88), (255, 234, 160)], np.uint8)

# The same shades as light in a scene, solved so that the films' view (AgX, medium high contrast, exposure 0.35) shows them.
EMIT = np.array([(0.0171, 0.0099, 0.0094), (0.0342, 0.0131, 0.0105), (0.0731, 0.018, 0.0117), (0.1621, 0.0215, 0.0005), (0.2931, 0.0339, 0.0005), (0.4963, 0.0571, 0.0005),
                 (0.7209, 0.0997, 0.0), (0.80, 0.2392, 0.0), (1.0428, 0.4149, 0.0), (1.3019, 0.6869, 0.0), (2.804, 1.9397, 0.0)])


def _waves(x: np.ndarray, y: np.ndarray, t: float, seed: int, turns: tuple[float, float], stretch: float = 1.0, count: int = 26) -> np.ndarray:
    """Smooth noise about 0 with a spread of 1; `turns` bounds the waves across the picture, `stretch` draws it out upwards.

    Most waves stand still, so the picture changes slowly, as something heavy does."""
    rng = np.random.default_rng(seed)
    rows, columns = whole = np.broadcast(x, y).shape
    if (x == x[:, :1]).all() and (y == y[:, :1]).all():  # the same all across: one column says it all
        x, y = x[:, :1], y[:, :1]
    out = np.zeros(np.broadcast(x, y).shape)
    for _ in range(count):
        a, k = rng.uniform(0, 2 * np.pi), rng.uniform(*turns)
        u, v = round(k * np.cos(a)), round(k * np.sin(a) / stretch)
        if u == v == 0:
            v = 1
        out += np.cos(2 * np.pi * (u * x / columns + v * y / rows + rng.choice((-1, 0, 1), p=(0.15, 0.70, 0.15)) * t + rng.random()))
    return np.broadcast_to(out / np.sqrt(count / 2), whole)


def _soft(v: np.ndarray, low: float, high: float) -> np.ndarray:
    s = np.clip((v - low) / (high - low), 0, 1)
    return s * s * (3 - 2 * s)


def _grain(rows: int, columns: int, seed: int) -> np.ndarray:
    """A little roughness that stays in place, so that no edge runs smooth across the pixels."""
    return np.random.default_rng(seed).uniform(-1, 1, (rows, columns))


_COARSE = lambda v: np.repeat(np.repeat(v[::2, ::2], 2, 0), 2, 1)  # broad tones in steps of two pixels, only veins are finer


@lru_cache(maxsize=48)
def _lake(t: float) -> tuple[np.ndarray, ...]:
    """What the lake has at one moment however cold it is: heat of the bed, raft of crust, its splits and its plates."""
    y, x = np.mgrid[0:LAKE, 0:LAKE].astype(float)
    grain = _grain(LAKE, LAKE, 70)
    x, y = x + 2.5 * np.cos(2 * np.pi * t), y + 2.5 * np.sin(2 * np.pi * t)  # the whole surface sways
    x, y = x + 4 * _waves(x, y, t, 1, (1, 4)), y + 4 * _waves(x, y, t, 2, (1, 4))
    coarse = _COARSE
    deep = coarse(0.49 + 0.07 * _waves(x, y, t, 3, (1, 5)) + 0.012 * _waves(x, y, t, 4, (12, 20)) + 0.022 * grain)
    broad = np.abs(_waves(x, y, t, 5, (2, 5)))
    alive = _soft(_waves(x, y, t, 6, (1, 4)), -0.5, 1.1)
    vein = (0.40 * np.exp(-(broad / 0.09) ** 1.4) + 0.16 * np.exp(-(broad / 0.30) ** 2)) * alive  # a white-hot thread in a warm bed
    heat = deep + vein * (1 + 0.12 * grain)
    raft = coarse(_waves(x, y, 0, 9, (2, 5)) + 0.13 * _waves(x, y, 0, 10, (14, 24)) + 0.10 * grain)  # crust keeps its shape while it sways
    out = heat, raft, np.exp(-(np.abs(_waves(x, y, 0, 11, (6, 12))) / 0.08) ** 2), coarse(_soft(_waves(x, y, 0, 12, (10, 22)), -0.3, 1.2))
    for a in out:
        a.setflags(write=False)
    return out


def lake(t: float = 0.0, cold: float = 0.0) -> np.ndarray:
    """Heat from 0 to 1 over the lake. `cold` closes the crust, 0 being the working lake and 1 nearly set."""
    heat, raft, splits, plates = _lake(t)
    edge = 1.45 - 2.1 * cold
    crust = raft > edge
    split = splits * (0.34 - 0.12 * cold)
    plate = 0.04 + 0.09 * plates + split
    rim = _COARSE(np.exp(-((raft - edge + 0.07) / 0.10) ** 2)) * 0.14 * (1 - cold)
    return np.clip(np.where(crust, plate, heat * (1 - 0.42 * cold) + rim), 0, 1)


def pour(t: float = 0.0, lanes: int = RUN) -> np.ndarray:
    """Heat of a fall or stream over its whole width, running down the picture: one white-hot core in the middle, ribbons that
    join it and part again, and sides that are half cooled where they lie against the stone."""
    wide = lanes * PX
    y, x = np.mgrid[0:TALL, 0:wide].astype(float)
    down, still, grain = y + TALL * t, np.zeros((TALL, wide)), _grain(TALL, wide, 71)
    grain = np.roll(grain, -round(TALL * t), 0)  # it goes with the flow
    s = (x + 0.5 - wide / 2) / (wide / 2)        # -1 and 1 at the sides
    s = s + 0.012 * _waves(still, down, 0, 20, (1, 2))
    streak = _waves(x, down, 0, 22, (1.2 * lanes ** 0.5, 3.0 * lanes ** 0.5), 7)
    glow = lambda at, half, hot: hot * np.exp(-(np.abs(s - at) / half) ** 2.2)
    core = glow(0, 0.17 * (1 + 0.05 * _waves(still, down, 0, 31, (1, 3))), 0.27 * (1 + 0.06 * _waves(still, down, 0, 32, (1, 3))))
    left = glow(-0.33 + 0.055 * _waves(still, down, 0, 33, (1, 1)), 0.085, 0.17 + 0.004 * _waves(still, down, 0, 35, (1, 3)))
    right = glow(0.40 + 0.060 * _waves(still, down, 0, 34, (1, 1)), 0.060, 0.12 + 0.004 * _waves(still, down, 0, 36, (1, 3)))
    ribbon = np.maximum(core, np.maximum(left, right))  # where ribbons meet they are one, not twice as hot
    heat = 0.66 - 0.17 * np.abs(s) ** 1.6 + ribbon + 0.034 * streak * (1 - 0.8 * np.minimum(1, ribbon / 0.12)) + 0.012 * grain  # they run even
    side = np.minimum(x + 0.5, wide - x - 0.5) + 2.0 * _waves(still + (x > wide / 2) * 40, down, 0, 26, (1, 4)) + 0.8 * grain
    return np.clip(heat - 0.42 * np.exp(-(np.maximum(side, 0) / (0.55 * PX if lanes > 10 else 0.3 * PX)) ** 1.5), 0, 1)


FLAKES = ((7, 30, 2.6, 17), (12, 88, 3.0, 22))  # lane of a broad stream, where in the loop, half width, half height
SHOWN = {7: (0, 3, 10), 12: (5, 9, 15)}           # repeats that show it, of every sixteen


def flakes(t: float = 0.0) -> np.ndarray:
    """The lanes of a broad stream that can carry a long flake of crust, side by side, each with its flake. It forms, slides
    down and melts again within one repeat, so any repeat may show it or not; `flaked` picks them."""
    y, x = np.mgrid[0:TALL, 0:PX].astype(float)
    stream, out = pour(t, RUN), []
    for lane_, high, half, tall in FLAKES:
        at = (high - TALL * t) % TALL
        size = np.clip(min(at, TALL - at) / (2.0 * tall), 0, 1)
        a, b = x + 0.5 - PX / 2 + 0.7 * _waves(np.zeros_like(x), y + TALL * t, 0, 60, (3, 7)), y - at
        far = (a / half) ** 2 + (b / tall) ** 2 + 1.15 * (1 - size)  # gone before its tip reaches the end
        heat = stream[:, lane_ * PX:(lane_ + 1) * PX]
        out.append(np.where(far < 1, 0.10, heat - 0.10 * size * np.exp(-np.maximum(far - 1, 0) / 0.8)))
    return np.concatenate(out, 1)


def flaked(lane_: int, repeat: int) -> bool:
    """Whether a lane shows its flake in one repeat along the stream: a few of every sixteen, with uneven gaps."""
    return repeat % 16 in SHOWN[lane_]


def thread(t: float = 0.0) -> np.ndarray:
    """Heat of a stream one block wide: a hot core in a dark skin."""
    y, x = np.mgrid[0:TALL, 0:PX].astype(float)
    down, still = y + TALL * t, np.zeros((TALL, PX))
    heat = 0.65 + 0.26 * np.exp(-(np.abs(x + 0.5 - PX / 2) / 3.6) ** 2.6) * (1 + 0.15 * _waves(still, down, 0, 28, (1, 3)))
    side = np.minimum(x + 0.5, PX - x - 0.5) + 0.8 * _waves(still + (x > PX / 2) * 5, down, 0, 26, (1, 4))
    return np.clip(heat - 0.50 * np.exp(-np.maximum(side, 0) / 2.0), 0, 1)


def furnace(t: float = 0.0) -> np.ndarray:
    """Heat of the lava behind the furnace windows, a small picture of its own: an even glow with soft
    swells. Veins or crust would show how small it is. It is drawn hotter than the lake, see `LOOKS`."""
    y, x = np.mgrid[0:FIRE, 0:FIRE].astype(float)
    grain = _grain(FIRE, FIRE, 72)
    x, y = x + 1.5 * np.cos(2 * np.pi * t) + 2 * _waves(x, y, t, 80, (1, 2)), y + 1.5 * np.sin(2 * np.pi * t) + 2 * _waves(x, y, t, 81, (1, 2))
    coarse = lambda v: np.repeat(np.repeat(v[::2, ::2], 2, 0), 2, 1)
    return np.clip(coarse(0.58 + 0.034 * _waves(x, y, t, 82, (1, 2)) + 0.012 * _waves(x, y, t, 83, (3, 6)) + 0.035 * grain), 0, 1)


def shades(heat: np.ndarray) -> np.ndarray:
    """The picture in its few colours, as numbers of `SHADES`."""
    return np.clip(np.round(heat * (len(SHADES) - 1)), 0, len(SHADES) - 1).astype(int)


class Look(NamedTuple):
    """How a block of forge lava looks: its picture, and which part of it."""

    sheet: str
    axis: str = ""      # a stream's width runs along x or y
    lane: int = 0       # which block across that width
    hotter: int = 0     # shades above the picture, for places hotter than the lake; more light alone would turn it pale


# Every picture, with the seconds of its loop: the lake is slow, a pour quick.
SHEETS = {"lake": (lake, 8.0), "rim": (lambda t=0.0: lake(t, 0.45), 8.0), "set": (lambda t=0.0: lake(t, 0.9), 8.0),
          "run": (lambda t=0.0: pour(t, RUN), 2.0), "flakes": (flakes, 2.0), "fall": (lambda t=0.0: pour(t, FALL), 2.0), "thread": (thread, 2.0), "furnace": (furnace, 8.0)}
LOOKS = {"melt": Look("lake"), "melt_hot": Look("lake", hotter=1), "melt_fire": Look("furnace", hotter=1), "melt_blaze": Look("furnace", hotter=2),
         "melt_cool": Look("rim"), "melt_cold": Look("set"), "melt_thread": Look("thread", "x")}
LOOKS |= {f"melt_fall_{k}": Look("fall", "x", k) for k in range(FALL)} | {f"melt_run_{k}": Look("run", "y", k) for k in range(RUN)}


def picture(sheet: str, t: float = 0.0, hotter: int = 0) -> np.ndarray:
    """Numbers of `SHADES` for a whole picture at a moment of its loop."""
    return np.minimum(shades(SHEETS[sheet][0](t)) + hotter, len(SHADES) - 1)


def lane(y: int, half: int) -> str:
    """Kind of block for one place across a stream that is `half` blocks wide on each side: the core stays in the middle, and
    a narrow stream has cooled sides as well."""
    if not 3 <= half <= RUN // 2:
        raise ValueError(f"a stream {half} blocks wide on each side must have 3 to {RUN // 2}, for two cooled lanes and its core")
    if not -half <= y < half:
        raise ValueError(f"place {y} lies outside a stream from {-half} to {half - 1}")
    return f"melt_run_{y + half if y < 2 - half else RUN - half + y if y >= half - 2 else y + RUN // 2}"


def fall_lane(y: int, half: int) -> str:
    """The same for a fall of up to `FALL` blocks: one cooled lane on each side, and its core."""
    if not 2 <= half <= FALL // 2:
        raise ValueError(f"a fall {half} blocks wide on each side must have 2 to {FALL // 2}, for its sides and its core")
    if not -half <= y < half:
        raise ValueError(f"place {y} lies outside a fall from {-half} to {half - 1}")
    return f"melt_fall_{0 if y == -half else FALL - 1 if y == half - 1 else y + FALL // 2}"
