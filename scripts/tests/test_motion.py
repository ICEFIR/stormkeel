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


def _cube() -> BlockMesh:
    cube = BlockMesh()
    cube.box((0, 1), (0, 1), (0, 1), "iron")
    return cube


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

    def test_an_aim_without_an_answer_is_refused_in_the_same_words_by_the_rust_checks(self) -> None:
        cube, tip = _cube(), Node("tip", "link", at=(0.0, 0.0, 2.0))
        link, rider = lambda **how: Node("link", axis=how.pop("axis", "x"), aim=how.pop("aim", "target"), **how), Node("rider", "link", "cube", (0.0, 0.0, 3.0))
        target = lambda *at: Node("target", at=at)
        for nodes, words in (([target(5.0, 0.0, 0.0), link()], 'the target of link "link" comes nearer than 0.01 blocks to the axis'), ([target(0.0, 0.0, 0.0), link()], "nearer than 0.01"),
                             ([target(0.0, 7.0, 0.009), link(axis="y")], "nearer than 0.01"), ([link(aim="bad")], 'node "link": aims at a node that does not exist'),
                             ([target(0.0, 0.0, 9.0), link(axis="z")], "about x or y"), ([target(0.0, 0.0, 9.0), link(aim_axis=0.5)], "aim_axis must be 1 or -1, not 0.5"),
                             ([link(aim="tip"), tip], ": link -> link"), ([link(aim="tip"), Node("mid", "link"), Node("tip", "mid", at=(0.0, 0.0, 2.0))], ": link -> link"),
                             ([Node("one", aim="on other"), Node("on one", "one"), Node("other", aim="on one"), Node("on other", "other"), target(0.0, 0.0, 9.0), link()], ": one -> other -> one")):
            tree = [*nodes, rider, Node("post", mesh="cube", at=(30.0, 0.0, 0.0), axis="x", travel="post")]
            with self.subTest(words, nodes=nodes):
                with self.assertRaises(ValueError) as here:
                    world_matrices(tree, {})
                self.assertIn(words, str(here.exception))
                with self.assertRaises(ship_check.ShipCheckError) as there:
                    check_motion(Sweep({"cube": cube}, tree), {}, [(1.0, 1.0)])
                self.assertEqual(str(there.exception), f"ship-check: {here.exception}")
        near = [target(0.0, 0.0, 0.011), link(), rider]   # and just far enough
        np.testing.assert_allclose(world_matrices(near, {})["rider"][:3, 3], (0.0, 0.0, 3.0), atol=1e-12)

    def test_too_many_links_in_a_row_are_refused_before_they_fill_the_memory(self) -> None:
        row = lambda count: [Node("goal", at=(0.0, 0.0, 100.0)), *(Node(f"link {k}", f"link {k - 1}" if k else None, "cube" if k == count - 1 else None, (0.0, 0.0, 1.0), aim="goal") for k in range(count)),
                             Node("post", mesh="cube", at=(100.0, 0.0, 0.0), axis="x", travel="post")]
        self.assertEqual(check_motion(Sweep({"cube": _cube()}, row(4)), {}, [(1.0, 1.0)]), [])
        for count in (5, 40):
            with self.assertRaisesRegex(ship_check.ShipCheckError, 'link "link 4": more than 4 links in a row'):
                check_motion(Sweep({"cube": _cube()}, row(count)), {}, [(1.0, 1.0)])

    def test_ranges_are_refused_for_what_rides_on_a_link_whatever_it_is_seen_from(self) -> None:
        boxes = swing_check.boxes_of(_cube())
        for at in ((0.0, 0.0, 0.0), (0.0, 3.0, 9.0)):
            nodes = [Node("target", at=at), Node("link", aim="target"), Node("bolt", "link", at=(0.0, 0.0, 3.0)), Node("nut", "bolt", axis="x", travel="nut"), Node("beside", axis="x", travel="beside")]
            for part, joint, frames in (("nut", "nut", (None, "link", "bolt", "beside")), ("beside", "beside", ("link", "bolt"))):
                for frame in frames:
                    with self.subTest(part, frame=frame, at=at), self.assertRaisesRegex(ship_check.ShipCheckError, f"{part}.*no range of its own"):
                        swing_check.certify(nodes, {part: boxes}, {joint: (0.0, 5.0)}, swing_check.Fixed(boxes + 30.0), frame)


if __name__ == "__main__":
    unittest.main()
