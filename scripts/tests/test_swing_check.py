"""The swing proof on a made-up gun: it passes with room, says how much, and finds a post that no end pose touches."""
import math
from pathlib import Path
import sys
import unittest

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from ship_parts.block_grid import Blocks
from ship_parts.motion import Node, world_matrices
from ship_parts.swing_check import Fixed, boxes_of, certify, mount_contacts, swept, turned

BAR = np.array([(x + 0.5, 0.5, 0.5) for x in range(-20, 0)])
NODES = [Node("train", None, None, axis="z", travel="train"), Node("lift", "train", None, axis="y", travel="lift"),
         Node("slide", "lift", "bar", slide=(1.0, 0.0, 0.0), travel="slide")]
RANGES = {"train": (-20.0, 20.0), "lift": (0.0, 20.0), "slide": (0.0, 5.0)}


class SwingTest(unittest.TestCase):
    def test_open_space_is_clear_and_the_room_is_told(self) -> None:
        found = certify(NODES, {"slide": BAR}, RANGES, Fixed([(0, 0, -6), (12, 0, 0)]))
        self.assertEqual(found, [])
        self.assertLessEqual(found.proven, found.closest.gap)
        self.assertGreater(found.proven, 3.0)
        self.assertEqual(found.closest.part, "slide")
        self.assertIsNone(certify(NODES, {"slide": BAR}, RANGES, Fixed([(90, 0, 0)])).closest)

    def test_a_post_between_the_end_poses_is_found(self) -> None:
        post = Fixed([(-15, 2, 5)])  # hit only when half raised and turned a little: every corner of the range passes it
        corners = [{k: (v, v) for k, v in (("train", a), ("lift", b), ("slide", c))} for a in (-20.0, 20.0) for b in (0.0, 20.0) for c in (0.0, 5.0)]
        self.assertTrue(all(not certify(NODES, {"slide": BAR}, c, post) for c in corners))
        name, at, pose = certify(NODES, {"slide": BAR}, RANGES, post)[0]
        self.assertEqual(name, "slide")
        self.assertLess(np.abs(at - (-14.5, 2.5, 5.5)).max(), 1.5)
        self.assertTrue(all(a <= pose[k] <= b for k, (a, b) in RANGES.items()))

    def test_recoil_is_part_of_the_swing(self) -> None:
        wall = Fixed([(3, 0, 0)])
        self.assertEqual(certify(NODES, {"slide": BAR}, RANGES | {"slide": (0.0, 1.0)}, wall), [])
        self.assertTrue(certify(NODES, {"slide": BAR}, RANGES, wall))

    def test_flush_faces_are_clear_unless_a_gap_is_asked_for(self) -> None:
        deck = Fixed([(x, y, -1) for x in range(-30, 10) for y in range(-20, 20)])
        turning = {"train": (-90.0, 90.0), "slide": (0.0, 5.0)}
        self.assertEqual(certify(NODES, {"slide": BAR}, turning, deck), [])
        self.assertTrue(certify(NODES, {"slide": BAR}, turning, deck, gap=0.5))

    def test_blocks_that_ride_on_a_joint(self) -> None:
        cheeks = Fixed([(-6, y, 0) for y in (-1, 1)])  # the bar slides between them, flush, wherever they are turned
        self.assertEqual(certify(NODES, {"slide": BAR}, {"train": (-20.0, 20.0), "slide": (0.0, 5.0)}, cheeks, "train"), [])
        self.assertTrue(certify(NODES, {"slide": BAR}, {"train": (-20.0, 20.0)}, cheeks))

    def test_a_mount_finds_a_block_between_its_end_poses_and_leaves_far_ones_alone(self) -> None:
        nodes = [Node("base", at=(100, 0, 10)), Node("yaw", "base", axis="z", travel="yaw"), Node("guns", "yaw", at=(-2, 0, 1), axis="y", travel="elevation")]
        barrel = {"guns": np.array([[(-20, -0.5, -0.5), (0, 0.5, 0.5)]], float)}  # muzzle towards the bow, 22 from the base
        ranges = {"yaw": (-90.0, 90.0), "guns": (0.0, 25.0)}

        def ship(*cells: tuple[int, int, int]) -> np.ndarray:
            g = Blocks()
            for c in cells:
                g.put(*c, "white")
            return boxes_of(g.mesh())

        self.assertEqual(mount_contacts(nodes, barrel, ranges, ship((100, 0, 5), (70, 0, 11), (300, 0, 11))), [])
        self.assertEqual(mount_contacts(nodes, barrel, ranges, ship()), [])
        (_, _, pose), *_ = mount_contacts(nodes, barrel, ranges, ship((100, 18, 14)))  # abeam, over the level guns and under the raised ones
        self.assertTrue(5 < pose["guns"] < 20 and 70 < abs(pose["yaw"]) <= 90, pose)
        for shape, hit in (("slab", False), ("cube", True)):  # the barrel passes flush over a slab, and only the slab's own half counts
            under = Blocks()
            under.put(88, 0, 10, "iron", shape)
            self.assertEqual(bool(mount_contacts(nodes, barrel, {"yaw": (0.0, 0.0), "guns": (0.0, 0.0)}, boxes_of(under.mesh()))), hit)
        long = [*nodes, Node("barrel", "guns", slide=(-1, 0, 0), travel="run out")]
        for out, hit in ((3.0, False), (5.0, True)):
            self.assertEqual(bool(mount_contacts(long, {"barrel": barrel["guns"]}, {"barrel": (0.0, out)}, ship((73, 0, 11), (74, 0, 11)))), hit)
        with self.assertRaisesRegex(ValueError, "guns slides"):
            mount_contacts([*nodes[:2], Node("guns", "yaw", slide=(1, 0, 0), travel="recoil")], barrel, {"yaw": (-90.0, 90.0)}, ship((90, 0, 11)))

    def test_a_wall_keeps_the_post_that_a_block_out_of_reach_gives_it(self) -> None:
        walls = Blocks()
        for x, z in ((x, z) for z in (1, 2) for x in (-1, 0, 1)):
            walls.put(x, 0, z, "iron", "wall")
        door, turn = {"train": np.array([[(0, -0.7, 1), (1, 0.3, 2)]])}, {"train": (-30.0, 0.0)}
        found = {}
        for crowned in (False, True):  # the wall on top gives a post to all below it, however far down
            if crowned:
                walls.put(0, 0, 3, "iron", "wall")
            still = boxes_of(walls.mesh())
            found[crowned] = bool(mount_contacts([Node("train", axis="z", travel="train")], door, turn, still))
            self.assertEqual(found[crowned], bool(certify([Node("train", axis="z", travel="train")], door, turn, Fixed(still))))
        self.assertEqual(found, {False: False, True: True})

    def test_a_mount_on_rails_is_followed_all_along_them(self) -> None:
        nodes, post = [Node("carriage", axis="", slide=(1, 0, 0), travel="rail"), Node("turret", "carriage", axis="z", travel="train")], Blocks()
        post.put(8, 0, 0, "iron")
        box, still = {"turret": np.array([[(0, 0, 0), (1, 1, 1)]], float)}, boxes_of(post.mesh())
        for far, hit in ((5.0, False), (8.0, True)):
            self.assertEqual(bool(mount_contacts(nodes, box, {"carriage": (0.0, far), "turret": (0.0, 30.0)}, still)), hit)
        with self.assertRaisesRegex(ValueError, "carriage slides"):
            mount_contacts(nodes, box, {"turret": (0.0, 30.0)}, still)

    def test_what_is_not_made_of_boxes_is_refused(self) -> None:
        for what in (BAR + 0.1, np.zeros((4, 8, 3)), np.zeros((4, 2, 3)), np.zeros(3)):
            with self.assertRaises(ValueError):
                certify(NODES, {"slide": what}, RANGES, Fixed([(0, 0, 9)]))
        thin = np.array([[(-20.0, 0.0, 0.0), (0.0, 0.2, 0.2)]])  # any box will do, whole blocks or not
        self.assertEqual(certify(NODES, {"slide": thin}, RANGES, Fixed([(9, 0, 0)])), [])


class SweptTest(unittest.TestCase):
    """The room of a moving part, tried against the part itself in places between those that were given."""

    BODY = np.array([[[0.0, -0.5, -0.5], [6.0, 0.5, 0.5]], [[5.0, -0.5, 0.5], [6.0, 0.5, 2.0]]])

    @staticmethod
    def turn(axis: str, degrees: float) -> np.ndarray:
        return world_matrices([Node("it", axis=axis, travel="it")], {"it": degrees})["it"]

    def holds(self, room: np.ndarray, places: list[np.ndarray]) -> None:
        rng = np.random.default_rng(3)
        for m in places:
            for low, high in self.BODY:
                p = rng.uniform(low, high, (60, 3)) @ m[:3, :3].T + m[:3, 3]
                inside = ((p[:, None] >= room[None, :, 0]) & (p[:, None] <= room[None, :, 1])).all(2).any(1)
                self.assertTrue(inside.all())

    def test_a_swept_part_is_held_everywhere_and_the_room_is_tight(self) -> None:
        lifts, turns = np.linspace(0, 40, 12), np.linspace(-50, 50, 26)
        room = swept(self.BODY, np.array([self.turn("y", a) for a in lifts]), np.array([self.turn("z", a) for a in turns]))
        self.holds(room, [self.turn("z", b) @ self.turn("y", a) for a in (0, 1.9, 21.3, 40) for b in (-50, -13.7, 3.1, 50)])
        self.assertLess(np.linalg.norm(room, axis=-1).max(), 6.4 + 2)
        self.assertLess(room[..., 0].max(), 6.4 + 1)

    def test_a_whole_turn_is_exact_at_its_foot(self) -> None:
        room = turned([np.stack(np.meshgrid(*b.T, indexing="ij"), -1).reshape(-1, 3) for b in self.BODY], "y")
        self.holds(room, [self.turn("y", a) for a in range(0, 360, 17)])
        self.assertAlmostEqual(room[..., 2].min(), -math.hypot(6, 2), 6)

    def test_a_thin_long_axle_does_not_make_the_whole_wheel_long(self) -> None:
        box = lambda x, y, z: np.stack(np.meshgrid(x, y, z, indexing="ij"), -1).reshape(-1, 3).astype(float)
        room = turned([box((-5, 5), (0, 1), (-1, 1)), box((-1, 1), (-4, 4), (-1, 1))], "y")
        beyond = room[(room[:, 0, 1] < -0.5)]
        self.assertAlmostEqual(beyond[..., 0].max(), math.sqrt(2), 6)

    def test_places_too_far_apart_and_far_away_are_refused(self) -> None:
        with self.assertRaisesRegex(ValueError, "between two places"):
            swept(self.BODY, np.array([self.turn("y", a) for a in (0, 30)]))
        far = np.eye(4)
        far[0, 3] = 5000
        with self.assertRaisesRegex(ValueError, "4,096 blocks around the origin"):
            swept(self.BODY, far[None])


if __name__ == "__main__":
    unittest.main()
