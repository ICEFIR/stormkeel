"""Node tree: what rides on a link that aims."""
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import numpy as np

from ship_parts.motion import Node, world_matrices


class AimTest(unittest.TestCase):
    def test_what_rides_on_an_aimed_link_turns_with_it(self) -> None:
        for mirror in ("", "y"):
            nodes = [Node("base", mirror=mirror), Node("target", "base", at=(3.0, 0.0, 4.0)), Node("link", "base", axis="y", aim="target"),
                     Node("rider", "link", at=(0.0, 0.0, 5.0)), Node("its own", "rider", at=(1.0, 0.0, 0.0)), Node("beside", "base", at=(1.0, 0.0, 0.0))]
            w = world_matrices(nodes, {})
            np.testing.assert_allclose(w["rider"][:3, 3], w["target"][:3, 3], atol=1e-12)
            np.testing.assert_allclose(w["its own"][:3, 3], w["link"][:3, :3] @ (1.0, 0.0, 5.0), atol=1e-12)
            np.testing.assert_allclose(w["beside"][:3, 3], (1.0, 0.0, 0.0), atol=1e-12)


if __name__ == "__main__":
    unittest.main()
