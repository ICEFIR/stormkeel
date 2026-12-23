"""Plates stretched between two ends."""
from __future__ import annotations

import json
import sys
import unittest
from pathlib import Path

import numpy as np

sys.path[:0] = [str(Path(__file__).resolve().parents[1])]

from ship_parts.plates import THICK, Plate, faults, loose, meet, stand_ins


def cube(*at: int) -> dict:
    return {at: [(np.array(at, float), np.array(at, float) + 1)]}


RULES = json.loads((Path(__file__).with_name("plate_rules.json")).read_text(encoding="utf-8"))   # the game's own test answers the same cases


def placed(corners: list, thick: float) -> Plate:
    """From the game's axes, where height comes second and south is up the page."""
    p = Plate([(x, -z, y) for x, y, z in corners], "w", thick=thick)
    meet([p])
    return p


class RuleTests(unittest.TestCase):
    def test_every_shape_is_refused_or_not_as_in_the_game(self) -> None:
        for case in RULES["shapes"]:
            with self.subTest(case["name"]):
                self.assertEqual(placed(case["corners"], case.get("thick", THICK)).wrong(), case["refused"])
        self.assertEqual(Plate([(0, 0, 0), (4, 0, 0), (4, float("nan"), 0), (0, 4, 0)], "w").wrong(), "too_large")

    def test_two_plates_are_in_one_place_or_not_as_in_the_game(self) -> None:
        for case in RULES["pairs"]:
            for thick in case["thick"]:
                with self.subTest(case["name"], thick=thick):
                    one, two = placed(case.get("first", RULES["first"]), thick), placed(case["second"], thick)
                    self.assertEqual((one.cuts(two), two.cuts(one)), (case["same_place"],) * 2)

    def test_a_shared_corner_hides_no_overlap(self) -> None:
        plates = [placed(RULES["first"], THICK), placed(next(c["second"] for c in RULES["pairs"] if "across" in c["name"]), THICK)]
        meet(plates)
        self.assertTrue(any("cuts into" in f for f in faults(plates, {})))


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

    def test_a_plate_that_touches_the_others_only_in_a_point_closes_there_too(self) -> None:
        deck = Plate([(0, 4, 2), (4, 4, 2), (4, 8, 2), (0, 8, 2)], "w")
        flank = [Plate([(0, 0, 0), (2, 0, 0), (4, 4, 2), (0, 4, 2)], "w"), Plate([(2, 0, 0), (6, 0, 0), (4, 4, 2)], "w")]   # the triangle has only its tip at the deck
        meet([deck, *flank])
        np.testing.assert_allclose(flank[1].outer[2], deck.outer[1], atol=1e-5)
        np.testing.assert_allclose(flank[1].outer[2], flank[0].outer[2], atol=1e-5)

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
        self.assertEqual(sum("hangs" in f for f in faults(roof, {})), 2 * len(roof))
        self.assertTrue(faults(roof, {}))

    def test_a_plate_must_lie_face_to_face_with_the_hull(self) -> None:
        """The ship engine keeps only what hangs together by faces: here one plate lies on a block, one meets another only along its edge."""
        flat = Plate([(0, 0, 1), (4, 0, 1), (4, 1, 1), (0, 1, 1)], "w")
        edge = Plate([(1, 1, 1), (1, 2, 2), (0, 2, 2), (0, 1, 1)], "w")
        meet([flat])
        meet([edge])
        self.assertEqual(stand_ins(flat), {(x, 0, 1) for x in range(5)} | {(x, 1, 1) for x in range(5)})
        self.assertEqual(loose([flat], {(0, 0, 0)}), [])
        self.assertEqual(loose([flat], {(6, 0, 1)}), [0])
        self.assertEqual(loose([flat, edge], {(0, 0, 0)}), [])      # the second hangs on the first by a face
        self.assertEqual(loose([edge], {(1, -1, 0)}), [0])
        self.assertTrue(any("only along an edge" in f for f in faults([edge], {(1, -1, 0): [(np.array((1, -1, 0)), np.array((2, 0, 1)))]})))


if __name__ == "__main__":
    unittest.main()
