"""Node tree: links that aim, what rides on them, and what they aim at."""
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import numpy as np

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


if __name__ == "__main__":
    unittest.main()
