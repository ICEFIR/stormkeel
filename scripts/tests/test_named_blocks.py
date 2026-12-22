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

    def test_what_must_be_seen_is_refused_when_all_of_it_is_covered(self):
        sign = Named()
        sign.pen("sign", shown=(0, -1, 0)).fill((0, 2), (0, 1), (0, 1), "iron")
        for turns, mirror, way in ((0, False, (0, -1)), (1, False, (1, 0)), (0, True, (0, 1))):
            whole = Named()
            whole.place((sign.mirrored() if mirror else sign).said("here"), (0, 0, 0), turns)
            cells = list(whole.cells)
            for covered, kind, seen in ((1, "tile", True), (2, "tile", False), (2, "melt", True)):  # lava comes and goes
                ship = Named()
                ship.cells.update(whole.cells)
                for x, y, z in cells[:covered]:
                    ship.put(x + 5 * way[0], y + 5 * way[1], z, kind)
                with self.subTest(turns=turns, mirror=mirror, covered=covered, kind=kind):
                    if seen:
                        whole.check(within=ship)
                    else:
                        self.assertRaisesRegex(ValueError, "nobody can see the sign here", whole.check, within=ship)


if __name__ == "__main__":
    unittest.main()
