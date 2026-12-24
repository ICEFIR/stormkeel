"""The pond: how much light lies on its water, and that the drawings, the game and the ship scripts know the same looks."""
from __future__ import annotations

from itertools import product
from pathlib import Path
import re
import sys
import unittest

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import still_water as water  # noqa: E402
from ship_parts.block_grid import STEP, Blocks  # noqa: E402
from ship_parts.block_models import Models  # noqa: E402
from ship_parts.build_check import FAMILIES, FLUID, misjoined, role  # noqa: E402
from ship_parts.game_textures import GameFiles, game_is_here  # noqa: E402

BLOCK = Path(__file__).resolve().parents[2] / "common/src/main/java/dev/projectneutron/neutron/block/StillWaterBlock.java"


class StillWater(unittest.TestCase):
    def test_the_same_share_shines_at_every_moment(self) -> None:
        for moment in np.arange(8) / 8:
            plain = water.frame("plain", moment)
            for look, steps in water.LOOKS.items():
                for share, shade in steps:
                    lit = water.frame(look, moment) >= shade
                    self.assertAlmostEqual(share, lit.mean(), delta=0.002, msg=(look, moment))
                self.assertLessEqual(plain.max(), 4)

    def test_a_stroke_goes_on_into_a_fainter_block(self) -> None:
        for moment in (0, 0.3, 0.7):
            faint, glimmer, bright = (water.frame(look, moment) >= 5 for look in ("faint", "glimmer", "bright"))
            self.assertTrue((glimmer | ~faint).all() and (bright | ~glimmer).all(), moment)

    def test_strokes_are_longer_across_than_along(self) -> None:
        for look in ("glimmer", "bright", "gold"):
            lit = water.frame(look, 0) >= 5
            along, down = (np.count_nonzero(lit != np.roll(lit, 1, axis)) for axis in (1, 0))
            self.assertGreater(down, 2.5 * along, look)

    def test_game_and_scripts_know_the_same_looks(self) -> None:
        names = re.search(r"enum Look .*?\{\s*([A-Z, ]+);", BLOCK.read_text(encoding="utf-8"), re.S)[1].lower().split(", ")
        self.assertEqual(names, list(water.LOOKS))
        self.assertEqual(names, list(FAMILIES["still_water"][1]["look"]))

    @unittest.skipUnless(game_is_here(), "needs the game files of one `just mod-build`")
    def test_a_ship_can_have_a_pond(self) -> None:
        b, models = Blocks(), Models(GameFiles())
        for x, look in enumerate(water.LOOKS):
            b.put(x, 0, 0, f"pond_{look}")
        self.assertEqual({f"neutron:still_water[axis=z,look={look}]" for look in water.LOOKS}, set(b.states().values()))
        for look, state in zip(water.LOOKS, b.states().values()):
            self.assertEqual(FLUID, role(state))
            self.assertEqual({(f"neutron:block/still_water_{look}", "", "neutron:still_water"): 1}, {k: len(v[0]) for k, v in models.draw({(0, 0, 0): state}).items()})
        self.assertEqual(5, sum(len(q) for q in b.mesh(True).quads.values()))

    def test_nothing_holds_to_a_pond(self) -> None:
        """Bars, fences, panes and walls beside it stay without an arm, as the game says, and it bears nothing."""
        for look, facing, (x, y) in product(water.LOOKS, (0, 1), STEP):
            for kind, shape in (("bars", "own"), ("fence", "own"), ("faeglass", "own"), ("brick", "wall")):
                b = Blocks()
                b.put(0, 0, 0, f"pond_{look}", facing=facing)
                b.put(x, y, 0, kind, shape)
                b.put(x, y, 1, f"pond_{look}", facing=facing)   # above a wall it does not make its arms tall
                self.assertEqual([], misjoined(b.states()), (look, facing, x, y, kind))
        for look in water.LOOKS:   # a pond on a wall makes neither its arms tall nor its post stand
            b = Blocks()
            for x in range(3):
                b.put(x, 0, 0, "brick", "wall")
                b.put(x, 0, 1, f"pond_{look}")
            self.assertEqual([], misjoined(b.states()), look)
            self.assertEqual({"east": "low", "west": "low", "up": "false"}, b.links((1, 0, 0)))
        b = Blocks()
        b.put(0, 0, 0, "pond_plain")
        self.assertFalse(b.solid((0, 0, 0)) or b.bears((0, 0, 0)) or any(b.firm((0, 0, 0), f) for f in range(4)))

    def test_a_pond_has_no_faces_between_its_blocks(self) -> None:
        b = Blocks()
        b.put(0, 0, 0, "pond_plain")
        b.put(1, 0, 0, "pond_bright")
        self.assertEqual(10, sum(len(q) for quads in b.mesh(True).quads.values() for q in quads))


if __name__ == "__main__":
    unittest.main()
