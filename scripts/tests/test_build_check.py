"""The block check: a sound ship passes, and each planted fault is found under its own heading."""
from __future__ import annotations

from collections import Counter
import gzip
import importlib.util
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import numpy as np

from ship_parts import block_grid
from ship_parts.block_grid import KINDS, Blocks, _outline
from ship_parts.block_mesh import BlockMesh
from ship_parts.build_check import PARTIAL, SOLID, Machine, Moving, Placed, boxes, check, family, read, role, structure
from ship_parts.koldrun_escort import escort

IRON, LAVA = "neutron:riveted_iron", "minecraft:lava"
KNOWN, TWICE, WHOLE = "Every block is known, in a known state, on the grid", "No block in two places", "The hull and each assembly are one piece"
HELD, FLUID, JOINT, DRAWN = "Doors, lanterns and chains are held", "Fluids are enclosed", "Every assembly hangs on a joint", "Everything drawn is a placed block"


def ship(*more: tuple, **changes: object) -> Placed:
    """A raft six long and four wide with a gun on a bearing, and whatever else is put on it."""
    raft = [((x, y, 0), IRON, "raft") for x in range(6) for y in range(-2, 2)]
    gun = Moving("gun", "hull", "bearing", {(x, y, 1): IRON for x in range(1, 4) for y in (-1, 0)})
    p = Placed("raft", raft + [(cell, state, "more") for cell, state in more], [gun])
    for key, value in changes.items():
        setattr(p, key, value)
    return p


class BuildCheck(unittest.TestCase):
    def one(self, p: Placed, title: str, word: str = "") -> None:
        found = {k: v for k, v in check(p).faults.items() if v}
        self.assertEqual([title], list(found), found)
        self.assertIn(word, found[title][0])

    def test_a_sound_ship_passes_with_its_shopping_list(self) -> None:
        r = check(ship(((0, 0, 1), "minecraft:spruce_slab[type=double]")))
        self.assertTrue(r.ok, r.text())
        self.assertEqual(Counter({IRON: 30, "minecraft:spruce_slab": 2}), r.shopping)

    def test_only_known_blocks_in_known_states_on_the_grid(self) -> None:
        slab, wall = "minecraft:spruce_slab", "minecraft:cobbled_deepslate_wall"
        self.assertEqual({"type": "bottom", "waterlogged": "false"}, read(f"{slab}[type=bottom]")[2])
        self.assertEqual("none", read(f"{wall}[east=none]")[2]["east"])
        self.assertEqual(read(slab), read(f"{slab}[waterlogged=false,type=bottom]"))
        for state in ("minecraft:air", "minecraft:sand", "minecraft:ladder", "minecraft:redstone_wire", "riveted_iron", f"{slab}[type=sideways]", f"{slab}[type=bad,type=top]",
                      f"{slab}[type=top", f"{slab}[]", f"{slab}[waterlogged=true]", f"{LAVA}[level=3]", f"{IRON}[facing=up]", ""):
            self.one(ship(((0, 0, 1), state)), KNOWN)
        for cell in ((0.75, 0, 1), (0.0, 0, 1), (True, 0, 1)):
            self.one(ship((cell, IRON)), KNOWN, "off the grid")

    def test_two_blocks_in_one_place(self) -> None:
        self.one(ship(((2, 0, 1), IRON)), TWICE, "more and gun")

    def test_only_faces_that_touch_connect(self) -> None:
        self.one(ship(((0, 0, 2), IRON)), WHOLE, "1 blocks of more")
        self.one(ship(((0, 0, 1), "minecraft:spruce_slab[type=top]")), WHOLE)
        gap = [((0, 0, 1), IRON), ((0, 0, 3), IRON)]
        self.assertTrue(check(ship(*gap, ((0, 0, 2), IRON))).ok)
        self.one(ship(*gap, ((0, 0, 2), "minecraft:chain")), WHOLE)  # a chain hangs, it does not carry
        crane = [((0, 0, z), IRON) for z in range(1, 6)] + [((-1, 0, 5), IRON), ((-1, 0, 4), "minecraft:chain"), ((-1, 0, 3), "minecraft:chain"), ((-1, 0, 2), IRON)]
        self.assertTrue(check(ship(*[c if c[0][0] == 0 else ((c[0][0] - 1, *c[0][1:]), c[1]) for c in crane], ((-1, 0, 5), IRON))).ok)  # but its hook belongs to the crane
        self.one(ship(*[c for c in crane if c[0] != (-1, 0, 3)][:-1], ((-3, 0, 2), IRON)), WHOLE)
        self.assertIn("1 blocks", check(ship(*gap, ((0, 0, 2), LAVA))).faults[WHOLE][0])
        self.assertTrue(check(Placed("nothing")).faults[WHOLE])

    def test_a_moving_part_does_not_hold_the_hull_together(self) -> None:
        p = ship()
        p.blocks = [b for b in p.blocks if b[0][0] != 2]
        self.one(p, WHOLE, "of hull")

    def test_every_assembly_is_whole_and_leads_back_to_the_hull(self) -> None:
        for change in ({"joint": "anything"}, {"joint": ""}, {"parent": "nobody"}, {"parent": "gun"}, {"blocks": {(2, 0, 2): IRON}}):
            p = ship()
            for key, value in change.items():
                setattr(p.moving[0], key, value)
            self.one(p, JOINT, "gun")
        p = ship()
        p.moving[0].blocks = {(0, 0, 1): IRON, (4, 0, 1): IRON}
        self.one(p, WHOLE, "of gun")
        self.one(ship(machines=[Machine("wheel", "", (2.0, 0.0, 1.0))]), JOINT, "no reason")
        self.one(ship(machines=[Machine("wheel", "It turns.", (2.0, 0.0, 9.0))]), JOINT, "no mount")
        self.assertTrue(check(ship(machines=[Machine("wheel", "It turns.", (2.0, 0.0, 2.0))])).ok)
        for side in (-3.0, 3.0):  # on the line between two blocks, one beyond the raft's edge
            self.assertTrue(check(ship(machines=[Machine("wheel", "It turns.", (0.5, side, 0.5))])).ok, side)

    def test_what_hangs_is_held(self) -> None:
        up, door = "minecraft:lantern[hanging=true]", "minecraft:spruce_door"
        for good in ([((0, 0, 1), "minecraft:lantern")], [((0, 0, -1), "minecraft:chain"), ((0, 0, -2), "minecraft:chain"), ((0, 0, -3), up)], [((0, 0, 1), door), ((0, 0, 2), f"{door}[half=upper]")]):
            self.assertTrue(check(ship(*good)).ok, good)
        for bad in ([((0, 0, 1), up)], [((0, 0, -1), "minecraft:lantern")], [((0, 0, -2), "minecraft:chain"), ((0, 0, -3), up)], [((0, 0, -1), "minecraft:chain[axis=x]")],
                    [((0, 0, 1), door)], [((0, 0, 1), door), ((0, 0, 2), f"{door}[half=upper,facing=east]")]):
            self.one(ship(*bad), HELD)

    def test_fluids_need_whole_walls_and_a_floor(self) -> None:
        ring = [(0, -1), (0, 1), (-1, 0), (1, 0)]
        tub = lambda state: [((x - 1, y, 1), state) for x, y in ring] + [((-1, 0, 0), IRON), ((-2, 0, 0), IRON), ((-1, -1, 0), IRON), ((-1, 1, 0), IRON), ((-2, 1, 0), IRON), ((-1, 0, 1), LAVA)]
        still = ship(*tub(IRON), moving=[])
        self.assertTrue(check(still).ok, check(still).text())
        for state in ("minecraft:spruce_slab", "minecraft:spruce_slab[type=top]", "neutron:riveted_iron_wall[up=true]"):
            self.assertTrue(check(ship(*tub(state), moving=[])).faults[FLUID], state)
        self.one(ship(*[b for b in tub(IRON) if b[0] != (-1, 0, 0)], moving=[]), FLUID)
        self.one(ship(*[b for b in tub(IRON) if b[0] != (-1, 1, 1)], moving=[]), FLUID)

    def test_what_no_block_accounts_for_and_the_limit(self) -> None:
        m = BlockMesh()
        m.box((3, 4), (0, 1), (1, 2), "x")
        self.one(ship(loose=[("crate", m)]), DRAWN, "crate")
        self.one(ship(wrong=["fin: askew"]), DRAWN, "askew")
        self.one(ship(planned=10, cap=39), "Within the block limit", "40 of 39")

    def test_every_block_of_the_table_has_a_kind_and_fills_what_is_drawn(self) -> None:
        """A block carries only where the drawing shows it: its boxes and the drawn ones reach the same sides."""
        spec = importlib.util.spec_from_file_location("ship_kinds", block_grid.__file__)  # as it is before the houses add theirs
        spec.loader.exec_module(ships := importlib.util.module_from_spec(spec))
        table = {name: k for name, k in KINDS.items() if name in ships.KINDS}
        for name in {n.partition("[")[0] for k in table.values() for n in k[1:] if n}:
            family(name)
        g = Blocks()
        for i, (kind, k) in enumerate(table.items()):
            for j, shape in enumerate([s for s, name in (("cube", k.cube), ("slab", k.slab), ("half", k.half), ("stairs", k.stairs), ("wall", k.wall), ("own", k.other)) if name]):
                for facing in range(4):
                    g.put(4 * i, 4 * j, 4 * facing, kind, shape, facing, facing % 2 == 1)
                    if shape == "stairs":  # a neighbour that bends it
                        g.put(4 * i + (1, 0, -1, 0)[facing], 4 * j + (0, 1, 0, -1)[facing], 4 * facing, kind, shape, (facing + 1) % 4, facing % 2 == 1)
                    elif shape == "wall" or kind in ("bars", "fence"):
                        g.put(4 * i + 1, 4 * j, 4 * facing, "iron")
        seen = Counter()
        for cell, state in g.states().items():
            b = g.cells[cell]
            seen[role(state)] += 1
            if b.shape == "cube" or role(state) not in (SOLID, PARTIAL):
                continue
            drawn = np.array([box for box, _ in _outline(b, g.links(cell))]) * 16
            filled = np.array(boxes(state))
            for axis in range(3):
                for side in (0, 1):
                    end = lambda a: bool((np.abs(a[:, axis, side] - 16 * side) < 1e-6).any())
                    self.assertEqual(end(drawn), end(filled), (state, axis, side))
        self.assertEqual({"solid", "partial", "needs support", "fluid"}, set(seen))

    def test_the_structure_file_holds_every_block_with_its_full_state(self) -> None:
        raw = gzip.decompress(structure(ship(((0, 0, 1), "minecraft:spruce_slab"))))
        self.assertEqual(31, raw.count(b"\x03\x00\x05state"))
        self.assertEqual((1, 1, 1), (raw.count(IRON.encode()), raw.count(b"waterlogged"), raw.count(b"bottom")))

    def test_the_gunboat_passes(self) -> None:
        r = check(Placed("gunboat", [(tuple(map(int, c)), s, "gunboat") for c, s in escort().states().items()]))
        self.assertTrue(r.ok, r.text())


if __name__ == "__main__":
    unittest.main()
