"""What one sees of a thin pane: a post in the middle of its space and an arm to every side it joins.

`Blocks.mesh` draws every thin pane with this, and `block_models` the ones the client puts together in code. Like
`client/ThinWindow` it leaves out every face on which the glass goes on, for one would see it through the glass. Each block
keeps the frame of its own tile, as whole blocks of joined glass do in these pictures.
"""
from __future__ import annotations

from collections.abc import Collection
from typing import NamedTuple

import numpy as np

from ship_parts.block_mesh import _BOX, _SOLID_QUADS

STEP = {"south": (0, -1), "east": (1, 0), "north": (0, 1), "west": (-1, 0)}   # x east, y north, z up, as in `block_grid`
_SIDES = ("down", "up", "south", "east", "north", "west")   # what `_SOLID_QUADS` lists for a box
LOW, HIGH = 7 / 16, 9 / 16


class PaneFace(NamedTuple):
    corners: np.ndarray   # 4 x 3 in the cell, counter-clockwise from outside
    side: str
    narrow: bool          # shows the edge of the glass, not the pane


def pieces(arms: Collection[str]) -> dict[str, np.ndarray]:
    """Low and high corner of the post, under the name "", and of every arm."""
    out = {"": np.array([(LOW, LOW, 0), (HIGH, HIGH, 1)])}
    for arm in STEP:
        if arm in arms:
            span = [(0, LOW) if s < 0 else (HIGH, 1) if s > 0 else (LOW, HIGH) for s in STEP[arm]] + [(0, 1)]
            out[arm] = np.array(span, float).T
    return out


def pane_faces(arms: Collection[str], above: Collection[str] | None = None, below: Collection[str] | None = None) -> list[PaneFace]:
    """Visible faces of a pane; `above` and `below` are the arms of a pane of the same kind there, None without one."""
    out = []
    for name, (lo, hi) in pieces(arms).items():
        for side, corners in zip(_SIDES, (lo + _BOX * (hi - lo))[_SOLID_QUADS]):
            if side in ("up", "down"):
                next_to = above if side == "up" else below
                if name:
                    shown = next_to is None or name not in next_to
                else:   # the edge runs through where a pane in the other direction goes on
                    shown = next_to is None or any(a in arms and b in arms and a not in next_to and b not in next_to for a, b in (("north", "south"), ("east", "west")))
                narrow = True
            elif name:   # its ends lie at the post and at what it joins
                shown, narrow = STEP[side][0] * STEP[name][0] + STEP[side][1] * STEP[name][1] == 0, False
            else:
                shown, narrow = side not in arms, not any(arm in arms for arm in STEP if STEP[arm][0] * STEP[side][0] + STEP[arm][1] * STEP[side][1] == 0)
            if shown:
                out.append(PaneFace(corners, side, narrow))
    return out
