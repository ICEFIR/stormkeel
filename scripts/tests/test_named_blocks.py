"""Named pens: no way of drawing gets round the rule that a feature may not draw over another."""
from __future__ import annotations

from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from ship_parts.block_grid import SOUTH, Blocks
from ship_parts.named_blocks import Named, Side
from ship_parts.solaric_blocks import Drawn


class NamedBlocksTest(unittest.TestCase):
    def test_an_exclusive_grid_refuses_every_way_of_drawing_over_a_feature(self):
        for draw in (lambda pen: pen.at(0, 0, 0, "tile"), lambda pen: pen.put(0, -1, 0, "tile"), lambda pen: pen.fill((-1, 2), (-1, 0), (0, 1), "tile"), lambda pen: pen.column(0, 0, 0, 2, "tile")):
            for exclusive in (True, False):
                g = Side(exclusive)
                first, second = g.pens("first", "second")
                first.at(0, 0, 0, "iron")  # port, one block out: y = -1
                first.at(5, 0, 0, "iron")
                with self.subTest(exclusive=exclusive):
                    if exclusive:
                        self.assertRaisesRegex(ValueError, r"the second would replace the first at \(0, -1, 0\)", draw, second)
                    else:
                        draw(second)
                        self.assertEqual(g.owner[0, -1, 0], "second")

    def test_a_block_that_no_pen_drew_is_not_replaced_either(self):
        g = Named(exclusive=True)
        g.put(0, 0, 0, "iron")
        with self.assertRaisesRegex(ValueError, "would replace the block without a name"):
            g.pen("late").put(0, 0, 0, "tile")

    def test_what_must_be_seen_is_refused_when_all_of_it_is_covered(self):
        sign = Named()
        sign.pen("sign", shown=(0, -1, 0)).fill((0, 2), (0, 1), (0, 1), "iron")
        flooded = Named()
        flooded.pen("sign", shown=(0, -1, 0), under_lava=True).fill((0, 2), (0, 1), (0, 1), "iron")
        for turns, mirror, way in ((0, False, (0, -1)), (1, False, (1, 0)), (0, True, (0, 1))):
            for g, covered, kind, seen in ((sign, 1, "tile", True), (sign, 2, "tile", False), (sign, 1, "melt", True), (sign, 2, "melt", False), (flooded, 2, "melt", True), (flooded, 2, "tile", False)):
                whole = Named()
                whole.place((g.mirrored() if mirror else g).said("here"), (0, 0, 0), turns)
                cells = list(whole.cells)
                ship = Named()
                ship.cells.update(whole.cells)
                for x, y, z in cells[:covered]:
                    ship.put(x + 5 * way[0], y + 5 * way[1], z, kind)
                with self.subTest(turns=turns, mirror=mirror, covered=covered, kind=kind):
                    if seen:
                        whole.check(within=ship)
                    else:
                        self.assertRaisesRegex(ValueError, "nobody can see the sign here", whole.check, within=ship)

    def test_a_stream_says_which_way_it_flows(self):
        for kind in ("melt_run_0", "melt_fall_0", "melt_thread"):
            for grid in (Blocks(), Named().pen("stream"), Drawn().feature("stream")):
                with self.subTest(kind=kind, grid=type(grid).__name__):
                    with self.assertRaisesRegex(ValueError, rf"the {kind} at \(1, 2, 3\) does not say which way it flows"):
                        grid.put(1, 2, 3, kind)
                    self.assertRaisesRegex(ValueError, "does not say which way it flows", grid.fill, (0, 2), (0, 1), (0, 1), kind)
                    grid.put(1, 2, 3, kind, facing=SOUTH)  # south counts when somebody says it
                    self.assertIn("facing=south", (grid.on if hasattr(grid, "on") else grid).states()[1, 2, 3])
        lake = Blocks()
        lake.put(0, 0, 0, "melt")
        lake.put(1, 0, 0, "tile", "stairs")
        self.assertEqual(lake.cells[1, 0, 0].facing, SOUTH)


if __name__ == "__main__":
    unittest.main()
