"""Node tree: links that aim, what rides on them, and what they aim at; the Rust checks place it all the same way."""
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import numpy as np

from ship_parts import ship_check, swing_check
from ship_parts.block_mesh import BlockMesh
from ship_parts.clearance import Sweep, check_motion
from ship_parts.motion import Node, world_matrices


class AimTest(unittest.TestCase):
    def assert_points(self, w: dict, link: str, target: str, sign: float = 1.0) -> None:
        to = w[target][:3, 3] - w[link][:3, 3]
        np.testing.assert_allclose(w[link][:3, 2] * sign, to / np.linalg.norm(to), atol=1e-12)

    def test_what_rides_on_an_aimed_link_turns_with_it(self) -> None:
        for mirror in ("", "y"):
            w = world_matrices([Node("base", mirror=mirror), Node("target", "base", at=(3.0, 0.0, 4.0)), Node("link", "base", axis="y", aim="target"),
                                Node("rider", "link", at=(0.0, 0.0, 5.0)), Node("its own", "rider", at=(1.0, 0.0, 0.0)), Node("beside", "base", at=(1.0, 0.0, 0.0))], {})
            np.testing.assert_allclose(w["rider"][:3, 3], w["target"][:3, 3], atol=1e-12)
            np.testing.assert_allclose(w["its own"][:3, 3], w["link"][:3, :3] @ (1.0, 0.0, 5.0), atol=1e-12)
            np.testing.assert_allclose(w["beside"][:3, 3], (1.0, 0.0, 0.0), atol=1e-12)

    def test_a_link_that_rides_on_an_aimed_link_aims_from_where_that_put_it(self) -> None:
        w = world_matrices([Node("first target", at=(3.0, 0.0, 4.0)), Node("second target", at=(-2.0, 0.0, 9.0)), Node("first", axis="y", aim="first target"),
                            Node("second", "first", at=(1.0, 0.0, 2.0), axis="y", aim="second target")], {})
        np.testing.assert_allclose(w["second"][:3, 3], (2.0, 0.0, 1.0), atol=1e-12)
        self.assert_points(w, "second", "second target")

    def test_a_target_that_rides_on_an_aimed_link_is_met_where_that_put_it(self) -> None:
        for order in (1, -1):   # whichever of the two comes first
            links = [[Node("carrier", axis="y", aim="far"), Node("target", "carrier", at=(0.0, 0.0, 5.0))], [Node("link", at=(-1.0, 0.0, 0.0), axis="y", aim="target")]]
            w = world_matrices([Node("far", at=(6.0, 0.0, 8.0)), *(n for part in links[::order] for n in part)], {})
            np.testing.assert_allclose(w["target"][:3, 3], (3.0, 0.0, 4.0), atol=1e-12)
            self.assert_points(w, "link", "target")

    def test_rods_that_aim_at_each_other_stay_in_line_on_driven_joints(self) -> None:
        nodes = [Node("arm", axis="x", travel="arm"), Node("tube", at=(0.0, 3.0, 0.0), aim="rod"), Node("rod", "arm", at=(0.0, 1.0, 6.0), aim="tube", aim_axis=-1.0)]
        for turn in (0.0, 25.0, -40.0):
            w = world_matrices(nodes, {"arm": turn})
            self.assert_points(w, "tube", "rod")
            self.assert_points(w, "rod", "tube", -1.0)

    def test_an_aim_that_goes_round_in_a_circle_is_refused(self) -> None:
        with self.assertRaisesRegex(ValueError, "link -> link"):
            world_matrices([Node("link", aim="tip"), Node("tip", "link", at=(0.0, 0.0, 2.0))], {})
        with self.assertRaisesRegex(ValueError, "one -> other -> one"):
            world_matrices([Node("one", aim="on other"), Node("on one", "one"), Node("other", aim="on one"), Node("on other", "other")], {})

    def test_the_rust_checks_put_every_part_of_a_connecting_rod_where_this_puts_it(self) -> None:
        """A rod on a crank that aims, a bolt on it, a nut that turns on the bolt, and a stay that aims at the nut.

        Specks stand just inside and just outside the six sides of each part, where `world_matrices` puts it."""
        half, meshes, where = np.array((0.5, 0.4, 0.3)), {}, np.array((0.3, -0.2, 0.7))
        for name, sides in (("part", list(zip(where - half, where + half))), ("speck", [(-0.01, 0.01)] * 3)):
            meshes[name] = BlockMesh()
            meshes[name].box(*sides, "iron")
        for mirror in ("", "y"):
            machine = [Node("frame", mirror=mirror), Node("crank", "frame", axis="x", travel="crank"), Node("slider", "frame", at=(1.0, 12.0, 1.0)),
                       Node("rod", "crank", "part", (0.0, 2.0, 1.0), axis="x", aim="slider"), Node("bolt", "rod", "part", (0.0, 1.0, 4.0)),
                       Node("nut", "bolt", "part", (2.0, 0.0, 1.0), axis="z", travel="nut"), Node("stay", "frame", "part", (-6.0, 0.0, 5.0), axis="y", aim="nut", aim_axis=-1.0),
                       Node("pin", "stay", "part", (0.0, 0.0, -3.0))]
            for pose in ({}, {"crank": 35.0, "nut": 20.0}, {"crank": -130.0, "nut": 75.0}, {"crank": 200.0, "nut": -60.0}):
                world, table = world_matrices(machine, pose), {name: [(0.0, value), (1.0, value)] for name, value in pose.items()}
                for part in ("rod", "bolt", "nut", "stay", "pin"):
                    at = {f"{place} {axis} {side}": tuple((world[part] @ (*(where + np.eye(3)[axis] * side * (half + off)), 1.0))[:3])
                          for place, off in (("inside", -0.03), ("outside", 0.03)) for axis in range(3) for side in (-1, 1)}
                    alone = [n if n.name == part else Node(**{**n.__dict__, "mesh": None}) for n in machine]
                    found = check_motion(Sweep(meshes, [*alone, *(Node(name, mesh="speck", at=p) for name, p in at.items())]), table, [(0.0, 1.0)])
                    with self.subTest(part, mirror=mirror, pose=pose):
                        self.assertEqual({name for name in at if any(name in line for line in found)}, {name for name in at if name.startswith("inside")}, found)

    def test_the_rust_checks_refuse_an_aim_that_goes_round_and_ranges_for_what_rides_on_a_link(self) -> None:
        cube = BlockMesh()
        cube.box((0, 1), (0, 1), (0, 1), "iron")
        with self.assertRaisesRegex(ship_check.ShipCheckError, "link -> link"):
            check_motion(Sweep({"cube": cube}, [Node("link", mesh="cube", aim="tip"), Node("tip", "link", at=(0.0, 0.0, 2.0)), Node("other", mesh="cube", at=(9.0, 0.0, 0.0), axis="x", travel="x")]), {"other": [(0, 0), (1, 1)]})
        rider = [Node("arm", axis="x", travel="arm"), Node("target", "arm", at=(0.0, 3.0, 9.0)), Node("link", aim="target"), Node("bolt", "link", at=(0.0, 0.0, 3.0))]
        boxes = swing_check.boxes_of(cube)
        with self.assertRaisesRegex(ship_check.ShipCheckError, "bolt.*no range of its own"):
            swing_check.certify(rider, {"bolt": boxes}, {"arm": (0.0, 5.0)}, swing_check.Fixed(boxes + 30.0))


if __name__ == "__main__":
    unittest.main()
