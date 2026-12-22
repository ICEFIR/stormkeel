"""Parts that change their shape, may or must touch, must take part, or move past a liquid."""
from pathlib import Path
import sys
import unittest

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from ship_parts import ship_check
from ship_parts.block_mesh import BlockMesh
from ship_parts.clearance import Sweep, away, check_motion
from ship_parts.motion import Node

UNIT = (0, 1)
FAR = ((90, 91), UNIT, UNIT)


def box(*sides) -> BlockMesh:
    m = BlockMesh()
    m.box(*sides, "iron")
    return m


def tent(height: float) -> BlockMesh:
    """A corner cut off a block: its big face is square to none of the axes."""
    o, x, y, z = np.array([(0, 0, 0), (4, 0, 0), (0, 4, 0), (0, 0, height)], float)
    m = BlockMesh()
    m.tris["iron"] = [np.array([(o, y, x), (o, x, z), (o, z, y), (x, y, z)])]
    m.solids = [m.tris["iron"][0]]
    return m


def check(a: BlockMesh, b: BlockMesh, way=(1.0, 0.0, 0.0), track=((0, 0), (1, 0)), stretches=None, there={}, joint=True, **more) -> list[str]:
    nodes = [Node("a", mesh="a", travel="x" if joint else "", slide=way), Node("b", mesh="b")]
    return check_motion(Sweep({"a": a, "b": b}, nodes), {"a": list(track)} if joint else {}, stretches, there, **more)


class ShapeTests(unittest.TestCase):
    def test_a_part_that_grows_is_found_when_it_arrives(self) -> None:
        low, high, lid = box(UNIT, UNIT, UNIT), box(UNIT, UNIT, (0, 3)), box(UNIT, UNIT, (2, 3))
        for joint in (True, False):  # it moves against the lid although nothing carries it
            grown = lambda keys, stretches: check(low, lid, stretches=stretches, joint=joint, shapes={"a": keys})
            self.assertEqual(grown([(0, low), (10, high)], [(0, 10)]), ["a cuts into b at frame 5"])
            self.assertEqual(grown([(0, low), (10, high)], [(0, 4.99)]), [])
            self.assertEqual(grown([(0, low), (10, high)], [(20, 30)]), ["a cuts into b at frame 20"])  # it stays as it was last
            self.assertEqual(grown([(5, high), (10, low)], [(0, 1), (8, 12)]), ["a cuts into b at frame 0"])
            self.assertEqual(grown([(5, high), (10, low)], [(8, 12)]), [])
            self.assertEqual(grown([(0, low), (1, high), (2, low)], [(1.6, 2), (0, 0.4)]), [])
        self.assertEqual(check(high, lid, shapes={"a": [(0, low)]}), [])  # its own mesh does not count then

    def test_two_parts_may_change_at_once(self) -> None:
        up = lambda top: box(UNIT, UNIT, (0, top))
        down = lambda low: box(UNIT, UNIT, (low, 9))
        shapes = lambda meet: {"a": [(0, up(1)), (1, up(4))], "b": [(0, down(5)), (1, down(meet))]}
        self.assertEqual(check(up(1), down(5), stretches=[(0, 1)], shapes=shapes(4)), [])
        self.assertEqual(check(up(1), down(5), stretches=[(0, 1)], shapes=shapes(3)), ["a cuts into b at frame 0.8"])
        away_together = {"a": [(0, up(1)), (1, up(4))], "b": [(0, down(1.5)), (1, down(4.5))]}
        self.assertEqual(check(up(1), down(5), stretches=[(0, 1)], shapes=away_together), [])

    def test_a_slanted_face_turns_as_its_part_grows(self) -> None:
        for gap, found in ((0.05, 0), (-0.05, 1)):
            at = (1 + gap) * 4 / 3
            self.assertEqual(len(check(tent(1), box((at, at + 1), (at, at + 1), (at, at + 1)), stretches=[(0, 1)], shapes={"a": [(0, tent(1)), (1, tent(4))]})), found, gap)

    def test_a_shape_that_does_more_than_stretch_is_refused(self) -> None:
        cube, two = box(UNIT, UNIT, UNIT), box(UNIT, UNIT, UNIT)
        two.add(box((3, 4), UNIT, UNIT))
        for words, keys in (("solids", [(0, cube), (1, two)]), ("more than stretch", [(0, tent(1)), (1, tent(1).turned("z", 30))]), ("more than stretch", [(0, tent(1)), (1, cube)]), ("must rise", [(1, cube), (0, cube)]),
                            ("must rise", [(0, cube), (0, cube)]), ("no shapes", []), ("thin", [(0, cube), (1, box(UNIT, UNIT, (0, 0.0005)))]), ("thin", [(0, tent(1)), (1, tent(0.00102))])):
            with self.subTest(words), self.assertRaisesRegex(ship_check.ShipCheckError, words):
                check(cube, box(*FAR), shapes={"a": keys})
        bare = BlockMesh()
        bare.quads = cube.quads
        for wrong in ({"ghost": [(0, cube)]}, {"a": [(0, bare)]}, {"a": [(0, cube), (1, BlockMesh())]}):
            with self.assertRaises(ValueError):
                check(cube, box(*FAR), shapes=wrong)


class AllowedTests(unittest.TestCase):
    def push(self, allowed, track=((0, 0), (10, 1)), stretches=None, gap=0.5, **more):
        return check(box(UNIT, UNIT, UNIT), box((1 + gap, 2 + gap), UNIT, UNIT), track=track, stretches=stretches, allowed=allowed, **more)

    def test_contact_counts_only_as_deep_and_as_long_as_it_is_allowed(self) -> None:
        self.assertEqual(self.push([]), ["a cuts into b at frame 5.001"])
        self.assertEqual(self.push([("a", "b", 4, 10, 0.5)]), [])
        self.assertEqual(self.push([("b", "a", 4, 10, 0.2)]), ["a goes more than 0.2 into b at frame 7.001"])
        self.assertEqual(self.push([("a", "b", 4, 8, 0.5)]), ["a cuts into b at frame 8"])
        self.assertEqual(self.push([("a", "b", 6, 10, 0.5)]), ["a cuts into b at frame 5.001"])
        self.assertEqual(self.push([("a", "b", 0, 5, 0)]), ["a cuts into b at frame 5.001"])

    def test_the_greater_depth_counts_where_times_overlap(self) -> None:
        for wide, deep in ((0.1, 0.4), (0.4, 0.1)):
            both = [("a", "b", 0, 10, wide), ("b", "a", 6, 10, deep)]
            for allowed in (both, both[::-1]):
                self.assertEqual(self.push(allowed), ["a goes more than 0.4 into b at frame 9.001"])

    def test_a_pair_that_never_touches_is_told(self) -> None:
        flush = ((0, 0), (10, 0.5))
        for gap, told in ((0.5, False), (0.509, False), (0.511, True), (5, True)):
            with self.subTest(gap):
                self.assertEqual(self.push([("a", "b", 2, 10, 0.1)], flush, gap=gap), ["a never touches b"] if told else [])
        self.assertEqual(self.push([("a", "b", 2, 9, 0.1)], flush), ["a never touches b"])  # it does so too late
        self.assertEqual(self.push([("a", "b", 2, 9, 0.1), ("a", "b", 9, 10, 0.1)], flush), [])  # once is enough
        hidden = {"there": {"a": [(0, 9.5)]}}
        self.assertEqual(self.push([("a", "b", 2, 10, 0.1)], flush, **hidden), ["a never touches b"])

    def test_only_times_that_were_looked_at_in_full_can_miss_a_touch(self) -> None:
        early = [("a", "b", 2, 4, 0.1)]
        for stretches, told in (([(0, 10)], True), ([(0, 3), (3, 10)], True), ([(3, 5), (0, 3)], True), ([(0, 3)], False), ([(0, 2.5), (3, 4)], False), ([(6, 9)], False)):
            with self.subTest(stretches):
                self.assertEqual(self.push(early, ((0, 0), (10, 0)), stretches), ["a never touches b"] if told else [])
        self.assertEqual(self.push([*early, ("a", "b", 20, 30, 0.1)], ((0, 0), (10, 0)), [(0, 10)]), ["a never touches b"])
        self.assertEqual(self.push([*early, ("a", "b", 9, 30, 0.1)], ((0, 0), (10, 0)), [(0, 10)]), [])

    def test_a_gap_is_measured_from_corner_to_corner(self) -> None:
        cube = box(UNIT, UNIT, UNIT)
        for side, told in ((0.005, False), (0.008, True)):  # 0.0087 and 0.0139 blocks apart
            corner = box(*[(1 + side, 2)] * 3)
            self.assertEqual(check(cube, corner, allowed=[("a", "b", 0, 1, 0)]), ["a never touches b"] if told else [], side)
            self.assertEqual(check(cube, tent(1).moved([1 + side] * 3), allowed=[("a", "b", 0, 1, 0)]), ["a never touches b"] if told else [], side)
        for apart, told in ((0.009, False), (0.012, True)):  # edges that pass, nearest at no round moment
            post = box((1 + apart / 2 ** 0.5, 2), (1 + apart / 2 ** 0.5, 2), UNIT)
            self.assertEqual(check(cube, post, (1.0, -1.0, 0.0), ((0, -0.7), (1, 0.4)), allowed=[("a", "b", 0, 1, 0)]), ["a never touches b"] if told else [], apart)

    def test_what_makes_no_sense_is_refused(self) -> None:
        for wrong in (("a", "ghost", 0, 1, 0.1), ("a", "a", 0, 1, 0.1), ("a", "b", 1, 0, 0.1), ("a", "b", 0, 1, -0.1), ("a", "b", 0, float("nan"), 0.1), ("a", "b", 0, float("inf"), 0.1)):
            with self.subTest(wrong), self.assertRaises((ValueError, ship_check.ShipCheckError)):
                self.push([wrong])
        with self.assertRaisesRegex(ship_check.ShipCheckError, "joint between"):
            check(box(UNIT, UNIT, UNIT), box(*FAR), joint=False, allowed=[("a", "b", 0, 1, 0.1)])


class ExpectedTests(unittest.TestCase):
    def test_a_part_that_is_not_looked_at_is_an_error(self) -> None:
        cube, far = box(UNIT, UNIT, UNIT), box(*FAR)
        self.assertEqual(check(cube, far, expected=["a", "b"]), [])
        self.assertEqual(check(cube, far, there={"a": [(0.5, 0.6)]}, expected=(n for n in "ab")), [])
        for more in ({"expected": ["ghost"]}, {"expected": ["a"], "there": {"a": []}}, {"expected": ["a"], "there": {"a": [(5, 6)]}}, {"expected": ["a"], "there": {"a": [(0.4, 0.6)]}, "stretches": [(0, 0.3), (0.7, 1)]}):
            with self.subTest(more), self.assertRaises(ValueError):
                check(cube, far, **more)
        for node in (Node("c"), Node("c", mesh="a", effect=True)):
            with self.assertRaises(ValueError):
                check_motion(Sweep({"a": cube, "b": far}, [Node("a", mesh="a"), Node("b", mesh="b"), node]), {}, expected=["c"])

    def test_times_away_are_listed(self) -> None:
        there = {"a": [(-9, 2), (3, 4), (4, 99)], "b": [], "c": [(-1, 11)], "d": [(20, 30)]}
        self.assertEqual(away(there, 0, 10), {"a": [(2, 3)], "b": [(0, 10)], "d": [(0, 10)]})


class SurfaceTests(unittest.TestCase):
    def dip(self, z: float, level, dips=frozenset(), pools=(((-5, 5), (-5, 5), 0.0),), track=((0, 0), (1, 0)), **more) -> list[str]:
        """A cube above a pool, and a wall that stands in it."""
        return check(box(UNIT, UNIT, (z, z + 1)), box((3, 4), UNIT, (-1, 9)), track=track, surfaces=[("lava", list(pools), list(level), set(dips))], **more)

    def test_a_moving_part_must_stay_above(self) -> None:
        self.assertEqual(self.dip(2, [(0, 1.9)]), [])
        self.assertEqual(self.dip(2, [(0, 2.1)]), ["a dips into lava at frame 0"])
        self.assertEqual(self.dip(2, [(0, 1), (1, 3)]), ["a dips into lava at frame 0.5"])
        self.assertEqual(self.dip(2, [(0, 1), (1, 3)], {"a"}), [])
        self.assertEqual(self.dip(2, [(0, 1), (1, 3)], there={"a": [(0, 0.4)]}), [])
        self.assertEqual(self.dip(2, [(0, 1), (1, 3)], joint=False), [])  # it stands still

    def test_only_the_space_between_bottom_and_level_counts(self) -> None:
        self.assertEqual(self.dip(-2, [(0, 5)]), [])
        self.assertEqual(self.dip(-0.5, [(0, 5)]), ["a dips into lava at frame 0"])
        self.assertEqual(self.dip(2, [(0, 5)], pools=[((2, 5), (-5, 5), 0.0)]), [])
        two = [((2, 5), (-5, 5), 0.0), ((-5, 1.5), (-5, 5), 2.5)]  # one height, two bottoms
        self.assertEqual(self.dip(2, [(0, 2)], pools=two), [])
        self.assertEqual(self.dip(2, [(0, 2.6)], pools=two), ["a dips into lava at frame 0"])

    def test_a_pool_runs_dry_at_the_right_time(self) -> None:
        falls = [(0, 10), (1, -10)]  # empty at 0.5
        for start, found in ((0.24, True), (0.26, False)):  # the cube is 5 above the bottom, and the level passes that at 0.25
            self.assertEqual(bool(self.dip(5, falls, there={"a": [(start, 1)]})), found, start)
        self.assertEqual(self.dip(0.01, falls, there={"a": [(0.51, 1)]}), [])
        rises = [(0, -10), (1, 10)]
        self.assertEqual(self.dip(5, rises), ["a dips into lava at frame 0.75"])

    def test_nonsense_is_refused(self) -> None:
        for pools, level in (([], [(0, 1)]), ([((0, 0), (0, 1), 0.0)], [(0, 1)]), ([((0, 1), (0, 1), 0.0)], []), ([((0, 1), (0, 1), 0.0)], [(1, 1), (0, 1)])):
            with self.assertRaises(ValueError):
                self.dip(2, level, pools=pools)
        with self.assertRaises(ValueError):
            self.dip(2, [(0, 1)], {"ghost"})
        with self.assertRaises(ValueError):
            check(box(UNIT, UNIT, UNIT), box(*FAR), surfaces=[("a", [(UNIT, UNIT, 0.0)], [(0, 1)], set())])


if __name__ == "__main__":
    unittest.main()
