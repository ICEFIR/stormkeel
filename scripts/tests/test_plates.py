"""Plates stretched between two ends."""
from __future__ import annotations

import sys
import unittest
from pathlib import Path

import numpy as np

sys.path[:0] = [str(Path(__file__).resolve().parents[1])]

from ship_parts.plates import THICK, Plate, faults, meet


def cube(*at: int) -> dict:
    return {at: [(np.array(at, float), np.array(at, float) + 1)]}


class PlateTests(unittest.TestCase):
    def test_a_plate_lies_outside_its_corners(self) -> None:
        p = Plate([(0, 0, 1), (4, 0, 1), (4, 3, 1), (0, 3, 1)], "w")
        meet([p])
        np.testing.assert_allclose(p.outer - p.inner, [(0, 0, THICK)] * 4, atol=1e-5)
        self.assertEqual((p.area(), p.fold(), len(p.faces())), (12, 0, 1))

    def test_two_plates_close_along_a_shared_edge(self) -> None:
        roof = [Plate([(0, 0, 0), (4, 0, 0), (4, 2, 2), (0, 2, 2)], "w"), Plate([(0, 2, 2), (4, 2, 2), (4, 4, 0), (0, 4, 0)], "w")]
        meet(roof)
        np.testing.assert_allclose(roof[0].outer[[2, 3]], roof[1].outer[[1, 0]], atol=1e-5)
        self.assertAlmostEqual(roof[0].outer[2][2], 2 + THICK * 2 ** 0.5, places=4)

    def test_the_game_refuses_what_is_too_large_free_cut_or_twisted(self) -> None:
        flat = lambda x, y: [(0, 0, 1), (x, 0, 1), (x, y, 1), (0, y, 1)]
        ends = lambda x, y: cube(0, 0, 0) | cube(x - 1, y - 1, 0)
        for corners, boxes, why in ((flat(12, 6), ends(12, 6), None), (flat(17, 6), ends(17, 6), "too large"), (flat(12, 9), ends(12, 9), "too large"), (flat(12, 6), cube(0, 0, 0), "hangs free"),
                                    (flat(12, 6), ends(12, 6) | cube(5, 3, 1), "cuts into the block"), ([(0, 0, 0), (3, 0, 0), (3, 3, 14), (0, 3, 0)], cube(0, 0, -1) | cube(2, 2, 13), "twisted")):
            p = [Plate(corners, "w")]
            meet(p)
            found = faults(p, boxes)
            self.assertTrue(any(why in f for f in found) if why else not found, (why, found))

    def test_plates_that_only_hold_each_other_fall(self) -> None:
        roof = [Plate([(0, 0, 0), (4, 0, 0), (4, 2, 2), (0, 2, 2)], "w"), Plate([(0, 2, 2), (4, 2, 2), (4, 4, 0), (0, 4, 0)], "w")]
        meet(roof)
        self.assertTrue(all("hangs" in f for f in faults(roof, {})))
        self.assertTrue(faults(roof, {}))


if __name__ == "__main__":
    unittest.main()
