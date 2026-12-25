"""The checks themselves, on builds so small that one sees the answer."""
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from ship_parts.block_grid import EAST, NORTH, SOUTH, WEST, Blocks
from ship_parts.building_checks import falling, gaps, walk
from ship_parts.solaric_kit import lay


def lane(length: int = 6) -> Blocks:
    """A strip one block wide between walls, floor at z = 0."""
    g = Blocks()
    for x in range(length):
        g.put(x, 0, -1, "stone")
        for y in (-1, 1):
            for z in range(5):
                g.put(x, y, z, "stone")
    return g


class Walking(unittest.TestCase):
    def ends(self, g: Blocks, height: float = 1.0) -> bool:
        return (5, 0, height) in walk(g, (0, 0, 0))

    def rise(self, facing: int) -> Blocks:
        g = lane()
        g.put(2, 0, 0, "stone", "stairs", facing)
        for x in range(3, 6):
            g.put(x, 0, 0, "stone")
        return g

    def test_a_stair_is_climbed_from_its_low_side_only(self):
        self.assertTrue(self.ends(self.rise(WEST)))
        self.assertFalse(self.ends(self.rise(EAST)), "its back is a wall one block high")

    def test_a_stair_across_a_narrow_way_is_no_step(self):
        for facing in (NORTH, SOUTH):
            self.assertFalse(self.ends(self.rise(facing)), "its low half is narrower than a player")

    def test_a_full_block_needs_a_jump_and_a_slab_does_not(self):
        g = lane()
        g.put(2, 0, 0, "stone")
        self.assertNotIn((2, 0, 1.0), walk(g, (0, 0, 0)))
        g.put(1, 0, 0, "stone", "slab")
        self.assertIn((2, 0, 1.0), walk(g, (0, 0, 0)))

    def test_a_lantern_at_head_height_blocks_the_way(self):
        g = lane()
        g.put(2, 0, 2, "stone")
        self.assertTrue(self.ends(g, 0.0))
        lay(g, (2, 0, 1), "lantern[hanging=true]")
        self.assertFalse(self.ends(g, 0.0))

    def test_a_low_ceiling_over_the_second_step_stops_a_flight(self):
        g = lane(8)
        for k in range(4):
            g.put(2 + k, 0, k, "stone", "stairs", WEST)
        for y in (-1, 1):
            for z in range(5, 8):
                for x in range(8):
                    g.put(x, y, z, "stone")
        g.put(6, 0, 3, "stone")
        self.assertIn((6, 0, 4.0), walk(g, (0, 0, 0)))
        g.put(2, 0, 3, "stone")
        self.assertNotIn((6, 0, 4.0), walk(g, (0, 0, 0)))

    def test_each_kind_of_ladder_leads_up(self):
        for rungs in ("ladder", "iron_ladder", "pearl_ladder"):
            g = lane()
            for z in range(3):
                g.put(4, 0, z, "stone")
            self.assertNotIn((4, 0, 3.0), walk(g, (0, 0, 0)))
            for z in range(3):
                g.put(3, 0, z, rungs, "own", WEST)
            self.assertIn((4, 0, 3.0), walk(g, (0, 0, 0)), rungs)
            del g.cells[3, 0, 2], g.cells[3, 0, 1]
            self.assertNotIn((4, 0, 3.0), walk(g, (0, 0, 0)), rungs)

    def test_nobody_squeezes_past_half_a_block(self):
        g = lane()
        g.put(2, 0, 0, "cream", "half", SOUTH)
        g.put(2, 0, 1, "cream", "half", SOUTH)
        self.assertFalse(self.ends(g, 0.0))


class Falling(unittest.TestCase):
    def lacks(self, *blocks) -> list[str]:
        g = Blocks()
        for cell, *b in blocks:
            g.put(*cell, *b) if len(b) > 2 or b[0] in ("stone", "beam", "oak") else lay(g, cell, *b)
        return [why for _, why in falling(g)]

    def test_a_lamp_needs_a_firm_middle_above(self):
        lamp = ((0, 0, 0), "lantern[hanging=true]")
        self.assertTrue(self.lacks(lamp))
        self.assertTrue(self.lacks(lamp, ((0, 0, 1), "oak", "slab", SOUTH, True)))
        self.assertTrue(self.lacks(lamp, ((0, 0, 1), "oak", "stairs", SOUTH, True)))
        for good in (("stone",), ("oak", "slab", SOUTH, False), ("oak", "stairs", SOUTH, False), ("dark_oak_fence",), ("chain[axis=y]",), ("barrel[facing=up]",)):
            self.assertEqual(self.lacks(lamp, ((0, 0, 1), *good)), [], good)


class BesideDoors(unittest.TestCase):
    def wall(self, *, turned: bool = False) -> Blocks:
        """A wall ten long and three high with a pair of doors in its middle."""
        g = Blocks()
        at = (lambda i, k: (k, i)) if turned else (lambda i, k: (i, k))
        for i in range(10):
            for z in range(3):
                g.put(*at(i, 0), z, *(("door", "own", EAST if turned else SOUTH, z == 1) if i in (4, 5) and z < 2 else ("stone",)))
        return g

    def test_a_whole_wall_is_closed_whichever_way_it_runs(self) -> None:
        for turned in (False, True):
            self.assertEqual([], gaps(self.wall(turned=turned)))

    def test_a_missing_block_is_found_on_either_side_and_a_rail_does_not_close_it(self) -> None:
        for turned in (False, True):
            for i in (3, 2, 7):
                g = self.wall(turned=turned)
                cell = (0, i, 0) if turned else (i, 0, 0)
                g.cells.pop(cell)
                self.assertEqual([cell], gaps(g))
                g.put(*((-1, i, 0) if turned else (i, -1, 0)), "fence", "own")
                self.assertEqual([cell], gaps(g))

    def stepped(self, turned: bool) -> Blocks:
        """The same wall, that goes on a step further out to the right of the doors."""
        g = self.wall(turned=turned)
        for i in range(6, 10):
            for z in range(3):
                g.cells.pop((0, i, z) if turned else (i, 0, z))
                g.put(*((1, i, z) if turned else (i, -1, z)), "stone")
        return g

    def test_a_wall_that_steps_out_is_followed(self) -> None:
        for turned in (False, True):
            self.assertEqual([], gaps(self.stepped(turned)))
            for i in (7, 8):
                g, cell = self.stepped(turned), (1, i, 0) if turned else (i, -1, 0)
                g.cells.pop(cell)
                self.assertEqual([cell], gaps(g))

    def test_a_wall_ends_at_its_corner(self) -> None:
        g = Blocks()
        for i in range(6):
            g.put(i, 0, 0, *(("door", "own", SOUTH) if i in (3, 4) else ("stone",)))
            g.put(5, i, 0, "stone")
        self.assertEqual([], gaps(g))

    def test_a_trapdoor_is_no_door(self) -> None:
        g = Blocks()
        lay(g, (0, 0, 0), "dark_oak_trapdoor[facing=?,half=top,open=false]", SOUTH)
        self.assertEqual([], gaps(g))


if __name__ == "__main__":
    unittest.main()
