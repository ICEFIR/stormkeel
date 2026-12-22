"""The dwarven building set: buildable blocks, and a crag that grows the same way every time."""
from __future__ import annotations

from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import numpy as np

from ship_parts.block_grid import AIR, EAST, KINDS, SOUTH, STEP, WEST, Blocks, Overlap, join, used_ids
from ship_parts.block_mesh import BlockMesh
from ship_parts.clearance import Matter, meets_each
from ship_parts.crag import Crag, demo_plan
from ship_parts.dwarven_buildings import SAMPLES
from ship_parts.game_blocks import installed, listed
from ship_parts.game_textures import GameFiles, find_jars


REFRESH = "run python3 scripts/ship_parts/game_blocks.py"


def game_is_here() -> bool:
    try:
        return bool(find_jars())
    except FileNotFoundError:
        return False


def floating(g: Blocks) -> set:
    """Cells with no chain of neighbours to the largest connected piece."""
    left = {c for c, b in g.cells.items() if b is not AIR}
    groups = []
    while left:
        stack = [left.pop()]
        group = set(stack)
        while stack:
            x, y, z = stack.pop()
            for c in ((x + 1, y, z), (x - 1, y, z), (x, y + 1, z), (x, y - 1, z), (x, y, z + 1), (x, y, z - 1)):
                if c in left:
                    left.remove(c)
                    group.add(c)
                    stack.append(c)
        groups.append(group)
    return set().union(*sorted(groups, key=len)[:-1])


class DwarvenBuildingsTest(unittest.TestCase):
    def test_the_block_list_matches_our_mod(self):
        """Needs no game files: our own ids and states are read from the mod's resources."""
        ours = {name for name in used_ids() if name.startswith("neutron:")}
        self.assertTrue(ours)
        self.assertEqual({k: v for k, v in listed().items() if k in ours}, installed(ours, GameFiles([])), REFRESH)

    @unittest.skipUnless(game_is_here(), "needs the game files of one `just mod-build`")
    def test_the_block_list_matches_the_installed_game(self):
        self.assertEqual(listed(), installed(used_ids(), GameFiles()), REFRESH)

    def test_every_kind_in_every_shape_is_a_real_state(self):
        g = Blocks()
        for i, (kind, k) in enumerate(KINDS.items()):
            for j, (shape, name) in enumerate((("cube", k.cube), ("slab", k.slab), ("stairs", k.stairs), ("corner", k.stairs), ("wall", k.wall), ("own", k.other))):
                for facing in range(4 if name else 0):
                    g.put(3 * i, 3 * j, 4 * facing, kind, shape, facing, facing % 2 == 1)
                    g.put(3 * i + 1, 3 * j, 4 * facing, "iron")  # something to join to
        self.assertEqual(len(g.states()), len(g.cells))  # refuses what the list lacks

    def test_a_module_takes_a_filled_cell_only_when_laid_over_it(self):
        wall, window, hole = Blocks(), Blocks(), Blocks()
        wall.fill((0, 3), (0, 1), (0, 3), "brick")
        window.put(0, 0, 0, "pane")
        hole.put(0, 0, 0, "air")
        for module in (window, hole):
            with self.assertRaisesRegex(Overlap, r"take the cell \(1, 0, 1\)"):
                wall.place(module, (1, 0, 1))
        wall.place(hole, (1, 0, 1), over=True)
        wall.place(window, (1, 0, 1))  # the opening is free
        self.assertEqual(wall.cells[1, 0, 1].kind, "pane")

    def test_mirrored_shapes_fill_the_mirrored_boxes(self):
        for shape in ("stairs", "corner", "slab", "wall", "sail"):
            for facing in range(4):
                for top in (False, True):
                    g = Blocks()
                    if shape == "sail":
                        g.put(3, -5, 2, "sail", "own", facing, top)
                        g.put(3, -8, 2, "bars", "own", facing)
                        g.put(4, -8, 2, "iron")
                        self.assert_mirrored(g, (shape, facing, top))
                        continue
                    if shape == "corner":  # corners form where a neighbour stands across
                        for f in (facing, (facing + 1) % 4):
                            g.put(3 + STEP[f][0], -5 + STEP[f][1], 2, "red", "stairs", (facing + 1) % 4 if f == facing else facing, top)
                    g.put(3, -5, 2, "red" if shape in ("stairs", "corner") else "brick", shape, facing, top)
                    self.assert_mirrored(g, (shape, facing, top))

    def assert_mirrored(self, g: Blocks, case: tuple) -> None:
        one, two = (m.mesh() for m in (g, g.mirrored()))
        corners = lambda m, sign: {tuple(np.round(p * (1, sign, 1), 4).tolist()) for k in m.materials() for f in m.faces(k) for p in f.reshape(-1, 3)}
        self.assertEqual(corners(one, -1), corners(two, 1), case)

    def test_blocks_join_their_neighbours_as_the_game_does(self):
        g = Blocks()
        g.fill((0, 3), (0, 1), (0, 1), "brick", "wall")
        g.fill((0, 3), (0, 1), (1, 2), "iron")
        g.put(6, 0, 0, "bars", "own", EAST)
        g.put(7, 0, 0, "iron")
        g.put(6, 1, 0, "brick", "stairs", SOUTH)  # its low side faces the bars
        g.put(6, -1, 0, "brick", "stairs", SOUTH)  # its high side does
        self.assertEqual(g.links((1, 0, 0)), {"east": "tall", "west": "tall", "up": "false"})
        self.assertEqual(g.links((0, 0, 0)), {"east": "tall", "up": "true"})
        self.assertEqual(g.links((6, 0, 0)), {"east": "true", "south": "true"})
        for a, b, shape in ((SOUTH, WEST, "outer_right"), (SOUTH, EAST, "outer_left")):
            bent = Blocks()
            bent.put(0, 0, 0, "brick", "stairs", a)
            bent.put(0, 1, 0, "brick", "stairs", b)
            self.assertEqual(bent.links((0, 0, 0)), {"shape": shape})
            bent.cells[0, -1, 0] = bent.cells.pop((0, 1, 0))
            self.assertEqual(bent.links((0, 0, 0)), {"shape": shape.replace("outer", "inner")})

    def test_a_part_takes_a_filled_cell_only_when_told_to(self):
        a, b = Blocks(), Blocks()
        a.fill((0, 3), (0, 1), (0, 1), "brick")
        b.put(2, 0, 0, "iron")
        with self.assertRaisesRegex(Overlap, r"hatch would take the cell \(2, 0, 0\) of deck"):
            join({"deck": a, "hatch": b})
        with self.assertRaises(Overlap):
            join({"": a, "hatch": b})  # a part without a name owns its cells too
        self.assertEqual(join({"deck": a, "hatch": b}, {"hatch": {"deck"}}).cells[2, 0, 0].kind, "iron")
        cut = Blocks()
        cut.put(2, 0, 0, "air")
        with self.assertRaises(Overlap):
            join({"deck": a, "well": cut})
        self.assertEqual(join({"deck": a, "well": cut, "lid": b}, {"well": {"deck"}}).weight(), 3)

    def test_a_mesh_holds_all_the_matter_it_shows(self):
        """Contact tests ask the solids. Every filled place must be found, whether it holds a cube, a stair or a wall."""
        g, probe = SAMPLES["small house"](), BlockMesh()
        probe.box((0.4, 0.6), (0.4, 0.6), (0.05, 0.2), "iron")  # low in the cell, where every shape but a raised one is solid
        whole = [c for c, b in g.cells.items() if b is not AIR and (b.shape == "cube" or b.shape in ("slab", "stairs", "wall") and not b.top)]
        free = [c for c, b in g.cells.items() if b is AIR][:20] + [(-9, 0, 0)]
        self.assertGreater(len({g.cells[c].shape for c in whole}), 2)
        house = Matter.of(g.mesh())
        self.assertEqual(meets_each([Matter.of(probe.moved(c)) for c in whole[::3]], house), [True] * len(whole[::3]))
        self.assertEqual(meets_each([Matter.of(probe.moved(c)) for c in free], house), [False] * len(free))
        self.assertEqual(sum(np.ptp(s, axis=(0, 1)).prod() for s in g.solids()), sum(b.shape == "cube" and b is not AIR for b in g.cells.values()))

    def test_every_placement_has_a_block_and_turning_keeps_them_all(self):
        for name, make in SAMPLES.items():
            with self.subTest(name):
                part, turned = make(), Blocks()
                for _ in range(4):
                    step, turned = turned if turned.cells else part, Blocks()
                    turned.place(step, turns=1)
                self.assertEqual(part.ids(), turned.ids())  # raises when a kind lacks the shape it is used in
                self.assertEqual(part.cells, turned.cells)

    def test_crag_repeats_from_its_seed_and_holds_together(self):
        a, b, other = Crag(demo_plan(7)), Crag(demo_plan(7)), Crag(demo_plan(8))
        self.assertEqual(a.blocks.cells, b.blocks.cells)
        self.assertNotEqual(a.blocks.cells, other.blocks.cells)
        for crag in (a, other):
            self.assertGreaterEqual(crag.counts["house"], 5)
            self.assertEqual(floating(crag.blocks), set())


if __name__ == "__main__":
    unittest.main()
