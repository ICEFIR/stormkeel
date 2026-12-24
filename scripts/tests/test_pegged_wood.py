"""The ship's planking of the humans: its picture, and how it gets onto a ship."""
from pathlib import Path
import sys
import unittest

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import pegged_wood  # noqa: E402
from ship_parts import forged  # noqa: E402
from ship_parts.solaric_blocks import Drawn  # noqa: E402


class PeggedWoodTest(unittest.TestCase):
    def test_a_wood_is_as_light_as_it_says(self) -> None:
        for wood, mean in pegged_wood.WOODS.items():
            picture = pegged_wood.picture(wood)
            self.assertEqual((256, 256, 3), picture.shape)
            self.assertLess(np.abs(picture.mean((0, 1)) - mean).max(), 1, wood)

    def test_every_block_has_the_same_seams_so_that_boards_run_on(self) -> None:
        light = pegged_wood.picture("pegged_oak").mean(2)
        for block in range(pegged_wood.WIDE):
            top = block * pegged_wood.BLOCK
            for seam in (top, top + pegged_wood.BOARDS[0]):
                self.assertLess(light[seam].mean(), 0.8 * light[seam + 2:seam + 10].mean())

    def test_the_picture_closes_on_both_sides(self) -> None:
        light = pegged_wood.picture("pegged_spruce").mean(2)
        steps = lambda a, b: np.abs(a - b).mean()
        inside = max(steps(light[:, x], light[:, x + 1]) for x in range(255))
        self.assertLessEqual(steps(light[:, -1], light[:, 0]), inside)

    def test_a_ship_wears_it_and_keeps_her_shapes(self) -> None:
        g = Drawn()
        g.feature("step", whole=True)
        for x, (kind, shape) in enumerate((("plank", "cube"), ("board", "stairs"), ("joist", "slab"), ("storey", "cube"), ("fence", "own"), ("steel", "cube"))):
            g.put(x, 0, 0, kind, shape)
        forged.pegged(g)
        names = [state.split("[")[0] for _, state in sorted(g.states().items())]
        self.assertEqual(["neutron:pegged_spruce", "neutron:pegged_spruce_stairs", "neutron:pegged_dark_oak_slab", "neutron:pegged_oak", "minecraft:dark_oak_fence", "create:industrial_iron_block"], names)
        g.check(g)   # a feature that is drawn whole still is


if __name__ == "__main__":
    unittest.main()
