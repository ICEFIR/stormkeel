"""Forged plates by place and the rim where their metal ends: the sheet, and the rule for pictures outside the game, which is that of `client/Rims`."""
from __future__ import annotations

from pathlib import Path
import re
import sys
import unittest

import numpy as np

SCRIPTS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(SCRIPTS))

import plate_metals  # noqa: E402
import plate_rims as sheets  # noqa: E402
from ship_parts import plated  # noqa: E402
from ship_parts.game_textures import SIDES  # noqa: E402

JAVA = SCRIPTS.parent / "mod/src/main/java/dev/projectneutron/neutron/client/Rims.java"
UP, RIGHT, DOWN, LEFT = range(4)


def box(low: tuple, high: tuple) -> tuple[plated.Side, ...]:
    out = []
    for o, r, d in SIDES.values():
        o, r, d = (np.array(v, float) for v in (o, r, d))
        at = [o - r - d, o - r + d, o + r + d, o + r - d]
        out.append(plated.side(np.array([np.where(a < 0, low, high) for a in at])))
    return tuple(out)


CUBE, LOWER = box((0, 0, 0), (1, 1, 1)), box((0, 0, 0), (1, 0.5, 1))
SLOPE = tuple(plated.side(np.array(c, float)) for c in (   # rises to the north
    [(1, 1, 0), (0, 1, 0), (0, 0, 1), (1, 0, 1)], [(0, 1, 0), (1, 1, 0), (1, 0, 0), (0, 0, 0)], [(1, 0, 1), (0, 0, 1), (0, 0, 0), (1, 0, 0)],
    [(0, 0, 0), (0, 0, 1), (0, 1, 0)], [(1, 1, 0), (1, 0, 1), (1, 0, 0)]))


def tiles(of: tuple, face: str, near: dict | None = None) -> list[int]:
    return plated.rims(of, (near or {}).get)[[s.face for s in of].index(face)]


def whole(*edges: int) -> list[int]:
    return [sheets.WHOLE - 1 + sum(1 << e for e in edges)]


class Rule(unittest.TestCase):
    """Case for case those of `RimsTest.java`."""

    def test_the_sheet_is_laid_out_as_the_game_reads_it(self) -> None:
        said = dict(re.findall(r"(CORNERS|WHOLE|SLANTS|HALVES) = (\d+)", JAVA.read_text()))
        self.assertEqual({"CORNERS": sheets.CORNERS, "WHOLE": sheets.WHOLE, "SLANTS": sheets.SLANTS, "HALVES": sheets.HALVES}, {k: int(v) for k, v in said.items()})

    def test_full_blocks(self) -> None:
        for face in SIDES:
            self.assertEqual(whole(UP, RIGHT, DOWN, LEFT), tiles(CUBE, face), face)
        self.assertEqual(whole(UP, DOWN, LEFT), tiles(CUBE, "south", {(1, 0, 0): CUBE}))
        self.assertEqual(whole(UP, DOWN, RIGHT), tiles(CUBE, "north", {(1, 0, 0): CUBE}))
        self.assertEqual(whole(RIGHT, DOWN, LEFT), tiles(CUBE, "south", {(0, 1, 0): CUBE}))
        self.assertEqual(whole(UP, RIGHT, DOWN, LEFT), tiles(CUBE, "south", {(1, 0, 0): CUBE, (1, 0, 1): CUBE}), "what stands before it closes the edge")

    def test_a_wall_has_no_rim_and_an_inner_corner_a_dot(self) -> None:
        wall = {(x, y, 0): CUBE for x in (-1, 0, 1) for y in (-1, 0, 1) if x or y}
        self.assertEqual([], tiles(CUBE, "south", wall))
        self.assertEqual([sheets.CORNERS + 9 * 3 + 6], tiles(CUBE, "south", {k: v for k, v in wall.items() if k != (-1, -1, 0)}))

    def test_half_plates(self) -> None:
        self.assertEqual([sheets.HALVES + 30 + 14], tiles(LOWER, "south"))
        self.assertEqual([sheets.HALVES + 30 + (1 | 4 | 8) - 1], tiles(LOWER, "south", {(1, 0, 0): LOWER}))
        self.assertEqual([9 * RIGHT + 2], [t for t in tiles(CUBE, "south", {(1, 0, 0): LOWER}) if 9 * RIGHT <= t < 9 * DOWN])

    def test_stairs_leave_out_the_side_under_their_high_half(self) -> None:
        """A half plate goes on over the low half of stairs, and ends where the high half stands beside it."""
        low, high = box((0, 0, 0), (1, 0.5, 1)), tuple(s for s in box((0, 0.5, 0), (0.5, 1, 1)) if s.face != "down")   # as the game's model has them, high in the west
        turned = tuple(plated.side(np.array([(1 - x, y, 1 - z) for x, y, z in s.corners])) for s in low + high)
        self.assertEqual(whole(UP, RIGHT, DOWN, LEFT), tiles(LOWER, "up", {(1, 0, 0): low + high}))
        self.assertEqual(whole(UP, DOWN, LEFT), tiles(LOWER, "up", {(1, 0, 0): turned}))
        upside = lambda sides: tuple(plated.side(np.array([(x, 1 - y, 1 - z) for x, y, z in s.corners])) for s in sides)
        self.assertEqual(whole(UP, RIGHT, DOWN, LEFT), tiles(upside(LOWER), "down", {(1, 0, 0): upside(low + high)}))
        self.assertEqual(whole(UP, DOWN, LEFT), tiles(upside(LOWER), "down", {(1, 0, 0): upside(turned)}))

    def test_slopes(self) -> None:
        self.assertEqual(whole(UP, DOWN, LEFT), tiles(SLOPE, "up", {(1, 0, 0): SLOPE}))
        self.assertEqual(whole(RIGHT, DOWN, LEFT), tiles(SLOPE, "up", {(0, 1, -1): SLOPE}))
        self.assertEqual(whole(UP, RIGHT, DOWN, LEFT), tiles(SLOPE, "up", {(0, 0, -1): CUBE, (0, 0, 1): CUBE}))
        end = tiles(SLOPE, "east", {(0, 0, -1): CUBE})
        self.assertEqual((1, 0, 2), (sum(sheets.SLANTS <= t < sheets.HALVES for t in end), sum(t // 9 == RIGHT for t in end), sum(t // 9 == DOWN for t in end)))
        self.assertEqual((8, 6, 11), (plated.steps(8, 0), plated.steps(8, 0.5**0.5), plated.steps(16, 0.5**0.5)))


class Sheet(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.sheet = sheets.sheet(lambda side, depth, along: (*{"up": (255, 0, 0), "right": (0, 255, 0), "down": (0, 0, 255), "left": (255, 255, 0)}[side], 255) if depth < 2 else None)

    def tile(self, n: int) -> np.ndarray:
        return self.sheet[n // 16 * 32:n // 16 * 32 + 32, n % 16 * 32:n % 16 * 32 + 32]

    def test_whole_rims_are_the_sum_of_their_edges(self) -> None:
        for mask in range(1, 16):
            shown = self.tile(sheets.WHOLE + mask - 1)[..., 3] > 0
            want = np.zeros((32, 32), bool)
            for e, part in enumerate((np.s_[:2], np.s_[:, 30:], np.s_[30:], np.s_[:, :2])):
                if mask >> e & 1:
                    want[part] = True
            self.assertTrue(np.array_equal(want, shown), mask)

    def test_two_halves_of_an_edge_make_the_whole(self) -> None:
        for e, (first, second) in enumerate(((0, 1), (2, 5), (6, 7), (0, 3))):
            both = np.maximum(self.tile(9 * e + first), self.tile(9 * e + second))
            self.assertTrue(np.array_equal(both, self.tile(sheets.WHOLE - 1 + (1 << e))), e)

    def test_a_slanted_edge_lies_on_the_metal(self) -> None:
        end = self.tile(sheets.SLANTS + 9 * 8 + 0)[..., 3] > 0   # from the lower right to the upper left: the metal lies below
        ys, xs = np.nonzero(end)
        self.assertTrue(len(ys) > 32 and (ys >= xs - 1).all() and (ys - xs < 5).all())

    def test_the_metals_close_and_their_rims_are_clear_or_opaque(self) -> None:
        for metal in plate_metals.METALS:
            self.assertEqual({0, 255}, set(np.unique(sheets.sheet(plate_metals.ink(metal))[..., 3])), metal)


if __name__ == "__main__":
    unittest.main()
