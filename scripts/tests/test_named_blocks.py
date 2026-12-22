"""Named pens: no way of drawing gets round the rule that a feature may not draw over another."""
from __future__ import annotations

from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from ship_parts.named_blocks import Named, Side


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


if __name__ == "__main__":
    unittest.main()
