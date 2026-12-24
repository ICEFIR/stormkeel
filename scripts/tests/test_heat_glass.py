"""The sheet of the heat glass closes on itself, and the ship tools lay windows as the game does."""
import sys
import unittest
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import heat_glass as hg  # noqa: E402
from ship_parts.block_grid import EAST, Blocks  # noqa: E402
from ship_parts.game_blocks import parse  # noqa: E402

B, HALF = hg.BLOCK, hg.BLOCK // 2


class HeatGlass(unittest.TestCase):
    def test_quarters_of_all_kinds_fit_together(self) -> None:
        """In the middle of a block a quarter with an end beside it meets one without: there both kinds show the same pixels."""
        sheet = hg.glass().astype(int)
        size = B * hg.TILE
        kind = lambda k, g: sheet[k * size:(k + 1) * size, g * size:(g + 1) * size]
        for g in range(hg.GLEAMS):
            for a, b, axis in ((0, 1, 1), (2, 3, 1), (0, 2, 0), (1, 3, 0)):
                for at in (HALF - 1, HALF):
                    one, two = (np.take(kind(k, g), at, axis) for k in (a, b))
                    self.assertLessEqual(np.abs(one - two).max(), 2, (a, b, g, at))

    def test_the_waves_have_no_seam(self) -> None:
        calm = hg.glass().astype(int)[:B * hg.TILE, :B * hg.TILE]
        for axis in (0, 1):
            step = np.abs(np.diff(np.concatenate([calm, calm], axis), axis=axis)).max(axis=(1 - axis, 2))
            self.assertLessEqual(step[B * hg.TILE - 1], step[:B * hg.TILE - 1].max())

    def window(self, wide: int, high: int, facing: int = 0) -> dict[tuple[int, int, int], dict[str, str]]:
        g = Blocks()
        across = lambda a, b: ((0, 1), (a, b)) if facing == EAST else ((a, b), (0, 1))
        g.fill(*across(0, wide + 2), (0, high + 2), "forge_frame", facing=facing)
        g.fill(*across(1, wide + 1), (1, high + 1), "heat_glass", facing=facing)
        return {c: parse(s)[1] for c, s in g.states().items()}

    def test_a_great_window_has_panes_of_four(self) -> None:
        cells = self.window(28, 24)
        for (x, _, z), s in cells.items():
            if "gleam" in s:
                i, j = (x - 1) % 4, (24 - z) % 4
                self.assertEqual({"left": i == 0, "right": i == 3, "up": j == 0, "down": j == 3}, {k: s[k] == "false" for k in ("left", "right", "up", "down")})
                self.assertIn(int(s["gleam"]), (0, i + j) if i + j < 4 else (0,))
        self.assertEqual("up_right", cells[0, 0, 0]["opening"])
        self.assertEqual("down_left", cells[29, 0, 25]["opening"])
        self.assertEqual([("up", "first"), ("up", "second")] * 14, [(cells[x, 0, 0]["opening"], cells[x, 0, 0]["plate"]) for x in range(1, 29)])
        self.assertEqual([("right", "first"), ("right", "second")] * 12, [(cells[0, 0, z]["opening"], cells[0, 0, z]["plate"]) for z in range(24, 0, -1)])

    def test_a_window_seen_from_the_side_runs_from_north_to_south(self) -> None:
        """Left is where the game's z grows smaller, which is the larger y of a build."""
        cells = self.window(7, 1, EAST)
        self.assertEqual({"x"}, {s["axis"] for s in cells.values()})
        self.assertEqual([4, 3], [int(k) for k in np.diff([*(7 - y for y in range(7, 0, -1) if cells[0, y, 1]["left"] == "false"), 7])])
        self.assertEqual("up_right", cells[0, 8, 0]["opening"])


if __name__ == "__main__":
    unittest.main()
