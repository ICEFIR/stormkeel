"""Forged plates by place and the rim where their metal ends: the stamps, and the rule for pictures outside the game, which is that of `client/Rims`."""
from __future__ import annotations

from collections.abc import Callable
from functools import cache
import json
from pathlib import Path
import re
import sys
from typing import NamedTuple
import unittest

import numpy as np

SCRIPTS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(SCRIPTS))

import building_blocks  # noqa: E402
import plate_metals  # noqa: E402
import plate_rims as sheets  # noqa: E402
from ship_parts import plated  # noqa: E402
from ship_parts.game_textures import SIDES  # noqa: E402

OURS = SCRIPTS.parent / "common/src/main"
DEEP, GRID, SIZE = sheets.DEEP, sheets.GRID, sheets.SIZE
INK = sheets.sheet(lambda edge, depth: (255, 255, 255, 255))[..., 3] > 0
Fills = Callable[[np.ndarray, float], np.ndarray]     # which points of its space a shape fills; the number is how far outside they may lie, or have to lie inside


class Shape(NamedTuple):
    sides: tuple[plated.Side, ...]
    fills: Fills


def box(low: tuple, high: tuple, without: str = "") -> list[np.ndarray]:
    out = []
    for face, (o, r, d) in SIDES.items():
        o, r, d = (np.array(v, float) for v in (o, r, d))
        out += [np.array([np.where(a < 0, low, high) for a in (o - r - d, o - r + d, o + r + d, o + r - d)])] if face not in without.split() else []
    return out


def shape(sides: list[np.ndarray], fills: Fills, turns: int = 0, over: bool = False) -> Shape:
    """Turned about the upright axis, and before that laid on its head."""
    def there(p: np.ndarray) -> np.ndarray:
        p = np.stack((p[..., 0], 1 - p[..., 1], 1 - p[..., 2]), -1) if over else p
        for _ in range(turns):
            p = np.stack((1 - p[..., 2], p[..., 1], p[..., 0]), -1)
        return p

    def back(p: np.ndarray) -> np.ndarray:
        for _ in range(turns):
            p = np.stack((p[..., 2], p[..., 1], 1 - p[..., 0]), -1)
        return np.stack((p[..., 0], 1 - p[..., 1], 1 - p[..., 2]), -1) if over else p
    return Shape(tuple(plated.side(there(s)) for s in sides), lambda p, more: fills(back(p), more) & (p > -more).all(-1) & (p < 1 + more).all(-1))


def wedge(low: float, high: float) -> list[np.ndarray]:
    """Its walls are north and east."""
    a, b, c = (0, 0), (1, 0), (1, 1)
    return [np.array(k, float) for k in ([(x, high, z) for x, z in (c, b, a)], [(x, low, z) for x, z in (a, b, c)], *([(x, low, z), (x, high, z), (u, high, w), (u, low, w)] for (x, z), (u, w) in ((a, b), (b, c), (c, a))))]


LOW = box((0, 0, 0), (1, 0.5, 1))
low, east, south = (lambda p, more: p[..., 1] < 0.5 + more), (lambda p, more: p[..., 0] > 0.5 - more), (lambda p, more: p[..., 2] > 0.5 - more)
KINDS = {   # as the game's models have them: a side that lies buried is left out
    "stairs": (LOW + box((0.5, 0.5, 0), (1, 1, 1), "down"), lambda p, m: low(p, m) | east(p, m)),
    "outer stairs": (LOW + box((0.5, 0.5, 0.5), (1, 1, 1), "down"), lambda p, m: low(p, m) | east(p, m) & south(p, m)),
    "inner stairs": (LOW + box((0.5, 0.5, 0), (1, 1, 1), "down") + box((0, 0.5, 0.5), (0.5, 1, 1), "down east"), lambda p, m: low(p, m) | east(p, m) | south(p, m)),
    "slope": ([np.array(c, float) for c in ([(1, 1, 0), (0, 1, 0), (0, 0, 1), (1, 0, 1)], [(0, 1, 0), (1, 1, 0), (1, 0, 0), (0, 0, 0)], [(1, 0, 1), (0, 0, 1), (0, 0, 0), (1, 0, 0)],
                                              [(0, 0, 0), (0, 0, 1), (0, 1, 0)], [(1, 1, 0), (1, 0, 1), (1, 0, 0)])], lambda p, m: p[..., 1] + p[..., 2] < 1 + m),   # rises to the north
}
SHAPES = {
    "block": shape(box((0, 0, 0), (1, 1, 1)), lambda p, m: np.ones(p.shape[:-1], bool)),
    "slab": shape(LOW, low), "upper slab": shape(LOW, low, over=True),
    **{f"upright slab {n}": shape(box((0, 0, 0), (1, 1, 0.5)), lambda p, m: p[..., 2] < 0.5 + m, n) for n in range(4)},
    **{f"{name} {n}{' over' * over}": shape(*kind, n, over) for name, kind in KINDS.items() for n in range(4) for over in (False, True)},
    **{f"{part} wedge {n}": shape(wedge(low, high), lambda p, m, low=low, high=high: (p[..., 0] - p[..., 2] > -m) & (p[..., 1] > low - m) & (p[..., 1] < high + m), n) for part, (low, high) in building_blocks.WEDGES.items() for n in range(4)},
}


@cache
def looked(mine: str, s: int, other: str, step: tuple[int, int, int]) -> tuple[np.ndarray, np.ndarray]:
    """On which pixels of the plane of a side, and round it, there is metal of another shape below, and above. On the very edge there still is some."""
    side = SHAPES[mine].sides[s]
    out, right, down = (np.array(v, float) for v in SIDES[side.face])
    at = (np.arange(GRID) - DEEP + 0.5) / SIZE - 0.5
    p = 0.5 + at[None, :, None] * right + at[:, None, None] * down
    n = np.array(side.normal)
    p = p + ((np.array(side.corners[0]) - p) @ n / (out @ n))[..., None] * out - step
    return SHAPES[other].fills(p - 0.004 * n, 1e-3), SHAPES[other].fills(p + 0.004 * n, -1e-3)


def wrong(mine: str, around: dict[tuple[int, int, int], str], lay: Callable = plated.rims) -> str:
    """What is wrong with the rims of a shape among others, by the plain rule: a pixel has one if from there it is less than two pixels to one
    where the surface does not go on, because there is no metal below it or some above it."""
    all_ = {**around, (0, 0, 0): mine}
    laid = lay(SHAPES[mine].sides, lambda step: SHAPES[around[step]].sides if step in around else None)
    for s, stamps in enumerate(laid):
        below, above = (np.any(k, axis=0) for k in zip(*(looked(mine, s, other, step) for step, other in all_.items())))
        goes = below & ~above
        wide = np.pad(~goes, DEEP)
        ends = np.any([wide[DEEP + y:DEEP + y + GRID, DEEP + x:DEEP + x + GRID] for x in range(-2, 3) for y in range(-2, 3) if x * x + y * y <= 5], axis=0)
        corners = [plated.flat(SHAPES[mine].sides[s].face, np.array(c)) for c in SHAPES[mine].sides[s].corners]
        y, x = np.indices((SIZE, SIZE)) / SIZE + 0.5 / SIZE
        own = np.all([(b[0] - a[0]) * (y - a[1]) - (b[1] - a[1]) * (x - a[0]) < 1e-4 for a, b in zip(corners, corners[1:] + corners[:1])], axis=0) & goes[DEEP:-DEEP, DEEP:-DEEP]
        drawn = np.any([INK[t // 16 * SIZE:t // 16 * SIZE + SIZE, t % 16 * SIZE:t % 16 * SIZE + SIZE] for t in stamps] or [np.zeros((SIZE, SIZE), bool)], axis=0)
        if len(bad := np.argwhere((drawn != ends[DEEP:-DEEP, DEEP:-DEEP]) & own)):
            return f"{mine}, side {s} {SHAPES[mine].sides[s].face}, {len(bad)} pixels, first {bad[0][::-1].tolist()} {'has' if drawn[tuple(bad[0])] else 'lacks'} a rim among {around}"
    return ""


class Rule(unittest.TestCase):
    """`RimsTest.java` looks at every pair; here it is a part of them, thrown together anew only when the numbers change."""

    def test_every_shape_alone_and_in_rows(self) -> None:
        self.assertEqual(1 + 2 + 4 + 32 + 12, len(SHAPES))
        for name in SHAPES:
            for step in (None, (1, 0, 0), (0, 1, 0), (0, 0, 1)):
                self.assertEqual("", wrong(name, {} if step is None else {step: name, tuple(-v for v in step): name}))

    def test_pairs_and_heaps(self) -> None:
        rng, names = np.random.default_rng(1), list(SHAPES)
        some = lambda: names[rng.integers(len(names))]
        steps = [s for s in plated.AROUND if s != (0, 0, 0)]
        for _ in range(500):
            self.assertEqual("", wrong(some(), {steps[rng.integers(26)]: some()}))
        for _ in range(120):
            self.assertEqual("", wrong(some(), {step: "block" if rng.integers(3) == 0 else some() for step in steps if rng.integers(3)}))

    def test_the_faults_that_once_were_are_found(self) -> None:
        """A rule that asks only for sides against the pixels does not see the high half of stairs, whose buried side the model leaves out."""
        for mine, around in (("slab", {(1, 0, 0): "stairs 2"}), ("stairs 0", {(0, 0, -1): "stairs 0", (0, 0, 1): "stairs 0"}), ("block", {(1, 0, 0): "slope 0"})):
            self.assertEqual("", wrong(mine, around))
            self.assertIn("lacks", wrong(mine, around, lambda sides, near: [[] for _ in sides]))
            self.assertIn("has", wrong(mine, around, lambda sides, near: [list(range(len(sheets.STAMPS))) for _ in sides]))

    def test_a_picture_lies_on_six_slopes_of_eight_blocks(self) -> None:
        self.assertEqual((8, 6, 11), (plated.steps(8, 0), plated.steps(8, 0.5**0.5), plated.steps(16, 0.5**0.5)))


    def test_a_smooth_diagonal_is_one_wall(self) -> None:
        """Steps of full blocks with a wedge in each notch: along the diagonal the picture runs on, a rim lies only where it ends, and nobody sees the steps."""
        cells = {(n + back, 0, n): "block" for n in range(5) for back in range(3)} | {(n - 1, 0, n): "full wedge 0" for n in range(1, 5)}
        for n in range(1, 5):
            at = (n - 1, 0, n)
            near = {step: cells[c] for step in plated.AROUND if step != (0, 0, 0) and (c := tuple(map(sum, zip(at, step)))) in cells}
            self.assertEqual("", wrong(cells[at], near))
            sides = SHAPES[cells[at]].sides
            long = next(i for i, s in enumerate(sides) if abs(s.normal[0] * s.normal[2]) > 0.1)
            self.assertEqual("south", sides[long].face)
            drawn = np.any([INK[t // 16 * SIZE:t // 16 * SIZE + SIZE, t % 16 * SIZE:t % 16 * SIZE + SIZE] for t in plated.rims(sides, lambda step: SHAPES[near[step]].sides if step in near else None)[long]], axis=0)
            self.assertEqual((n == 1, n == 4), (bool(drawn[8:24, 0].all()), bool(drawn[8:24, -1].all())), n)     # its ends
            self.assertFalse(drawn[8:24, 4:-4].any())
            left, right = (plated.by_place(sides[long], np.array([(x, 0.5, x)], float), at, 8)[0, 0] for x in (0, 1))
            self.assertAlmostEqual(1 / 8, right - left)
            self.assertAlmostEqual((n - 1) / 8, left)

    def test_no_shape_is_forgotten(self) -> None:
        """A new shape with a rim belongs into `SHAPES` here and into `RimsTest.shapes`."""
        self.assertEqual({"block", "stairs", "slab", "upright_slab", "slope", "wedge"}, {shape for m in building_blocks.BLOCKS if m.rim for shape in m.shapes})


class Stamps(unittest.TestCase):
    def test_the_game_has_the_same_list_and_measures(self) -> None:
        self.assertEqual([list(s) for s in sheets.STAMPS], json.loads((OURS / "resources/assets/neutron/rim_stamps.json").read_text())["stamps"])
        said = re.search(r"SIZE = (\d+), DEEP = (\d+)", (OURS / "java/dev/projectneutron/neutron/client/Rims.java").read_text())
        self.assertEqual((SIZE, DEEP), tuple(map(int, said.groups())))
        self.assertLessEqual(len(sheets.STAMPS), 256)

    def test_ink_lies_at_the_edge_that_ends(self) -> None:
        """The first stamps are full sides, by the edges that end: 1 up, 2 right, 4 down and 8 left."""
        for mask in range(1, 16):
            tones = sheets.tones(sheets.STAMPS[mask - 1])
            for (x, y), (edge, depth) in tones.items():
                away = {"up": y, "right": 31 - x, "down": 31 - y, "left": x}
                if depth:
                    self.assertEqual(1, away[edge])
                self.assertTrue(any(mask >> e & 1 and away[name] < 2 for e, name in enumerate(sheets.EDGES)), (mask, x, y))
            self.assertEqual({1, 0}, {depth for _, depth in tones.values()})

    def test_the_rims_of_the_metals_are_clear_or_opaque(self) -> None:
        for metal in plate_metals.METALS:
            self.assertEqual({0, 255}, set(np.unique(sheets.sheet(plate_metals.ink(metal))[..., 3])), metal)


if __name__ == "__main__":
    unittest.main()
