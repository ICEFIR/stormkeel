"""The block check: a sound ship passes, and each planted fault is found under its own heading."""
from __future__ import annotations

from collections import Counter
import gzip
import json
from pathlib import Path
import sys
import unittest
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import numpy as np

import joins_table
from ship_parts.block_grid import FITTED, LINES, Blocks, Kind, _outline
from ship_parts.block_mesh import BlockMesh
from ship_parts.build_check import PARTIAL, SIDES, SOLID, TABLE, WAYS, Machine, Moving, Placed, boxes, check, family, links, read, role, structure, surface
from ship_parts.koldrun_escort import escort
from ship_parts.koldrun_parts import Ship
from ship_parts.koldrun_ship import placed
from ship_parts.motion import Node

IRON, LAVA = "neutron:riveted_iron", "minecraft:lava"
KNOWN, TWICE, WHOLE = "Every block is known, in a known state, on the grid", "No block in two places", "The hull and each assembly are one piece"
JOINED = "Neighbours are joined as the game joins them"
HELD, FLUID, JOINT, DRAWN = "Doors, lanterns, chains and lines are held", "Fluids are enclosed", "Every assembly hangs on a joint", "Everything drawn is a placed block"
AROUND = {"up": (0, 0, 1), "east": (1, 0, 0), "west": (-1, 0, 0), "north": (0, 1, 0), "south": (0, -1, 0)}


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
        self.assertIn("1 blocks", check(ship(*gap, ((0, 0, 2), "minecraft:chain[axis=x]"))).faults[WHOLE][0])
        self.assertIn("1 blocks", check(ship(*gap, ((0, 0, 2), LAVA))).faults[WHOLE][0])
        self.assertTrue(check(Placed("nothing")).faults[WHOLE])

    def test_a_chain_ties_its_two_ends_whatever_their_size_and_order(self) -> None:
        for x in range(6):
            for load in (1, 2, 40):
                hung = [((x, 0, 9), IRON), ((x, 0, 8), "minecraft:chain"), ((x, 0, 7), "minecraft:chain")] + [((x, 0, 6 - n), IRON) for n in range(load)]
                for order in (hung, hung[::-1]):
                    self.assertEqual(check(Placed("load", [(c, s, "load") for c, s in order])).faults[WHOLE], [], (x, load))
        self.one(Placed("load", [((0, 0, 3), IRON, "a"), ((0, 0, 2), "minecraft:chain", "a"), ((1, 0, 1), IRON, "a")]), WHOLE)  # past the end of the chain

    def test_neighbours_are_joined_as_in_the_game(self) -> None:
        for bad, game in (("minecraft:dark_oak_fence[east=true]", "east=false"), ("minecraft:spruce_stairs[shape=outer_left]", "shape=straight"), ("minecraft:cobbled_deepslate_wall[up=false,east=low]", "east=none"),
                          ("minecraft:cobbled_deepslate_wall[up=false]", "up=true"), ("create:andesite_bars[north=true]", "north=false")):
            self.assertIn(game, "".join(check(Placed("post", [((0, 0, 0), IRON, "post"), ((0, 0, 1), bad, "post")])).faults[JOINED]), bad)
        row = [((x, 0, 0), IRON, "row") for x in range(3)]
        fence = lambda *sides: f"minecraft:dark_oak_fence[{','.join(f'{s}=true' for s in sides)}]"
        self.assertTrue(check(Placed("row", [*row, ((0, 0, 1), fence("east"), "row"), ((1, 0, 1), fence("east", "west"), "row"), ((2, 0, 1), fence("west"), "row")])).ok)
        self.one(Placed("row", [*row, ((0, 0, 1), "minecraft:dark_oak_fence", "row"), ((1, 0, 1), fence("west"), "row")]), JOINED, "at x 0")  # one that should reach out and does not

    def test_every_state_joins_as_the_game_says(self) -> None:
        """`joins_by_the_game.json` holds the game's own answers for a block beside and above; `just joins-table` asks again."""
        kept = json.loads(joins_table.KEPT.read_text())
        self.assertEqual(self.unasked(kept["asked"]), [], "run `just joins-table`")
        fence, bars, wall = "minecraft:dark_oak_fence", "create:andesite_bars", "minecraft:cobbled_deepslate_wall"
        bit = lambda yes: "1" if yes else "0"
        for plain in joins_table.ids():
            for state in joins_table.states(plain):
                said = kept["answers"].get(joins_table.key(state, by_family=False), kept["answers"].get(joins_table.key(state)))
                joined = lambda what, **around: links({(0, 0, 0): what} | {AROUND[side]: s for side, s in around.items()}, (0, 0, 0))
                beside = "".join(bit(joined(what, east=state)["east"] not in ("none", "false")) for what in (fence, bars, wall))
                line, cross = joined(wall, up=state, east=IRON, west=IRON), joined(wall, up=state, east=IRON, west=IRON, north=IRON, south=IRON)
                above = bit(line["up"] == "true") + "".join(bit(cross[side] == "tall") for side in ("north", "west", "south", "east")) + bit(cross["up"] == "true")
                self.assertEqual(f"{beside} {above}", said, state)

    @staticmethod
    def unasked(asked: dict[str, int]) -> list[str]:
        """Blocks of which the game answered for other states than the table has today."""
        today = {plain: len(joins_table.states(plain)) for plain in joins_table.ids()}
        return sorted(plain for plain in asked.keys() | today.keys() if asked.get(plain) != today.get(plain))

    def test_the_kept_answers_show_which_blocks_were_asked(self) -> None:
        """Packed answers of one block cover its whole family, so only the list tells that the others were asked too."""
        asked = json.loads(joins_table.KEPT.read_text())["asked"]
        wall = "neutron:brass_plate_wall"
        self.assertEqual(self.unasked({k: v for k, v in asked.items() if k != wall}), [wall])
        self.assertEqual(self.unasked(asked | {wall: asked[wall] - 1}), [wall])
        self.assertEqual(self.unasked(asked | {"neutron:invented_wall": 162}), ["neutron:invented_wall"])
        with mock.patch.dict(TABLE, {"invented": Kind("wall", "neutron:invented")}), mock.patch.object(joins_table, "states", lambda plain: [plain] * asked.get(plain, 1)):
            self.assertEqual(self.unasked(asked), ["neutron:invented"])

    def test_joins_are_judged_from_the_whole_state_of_a_neighbour(self) -> None:
        base, fence = [((0, 0, 0), IRON, "row"), ((1, 0, 0), IRON, "row")], "minecraft:dark_oak_fence"
        for full in ("minecraft:spruce_slab[type=double]", "neutron:riveted_iron_upright_slab[side=double]"):
            self.assertTrue(check(Placed("row", [*base, ((0, 0, 1), f"{fence}[east=true]", "row"), ((1, 0, 1), full, "row")])).ok, full)
            self.one(Placed("row", [*base, ((0, 0, 1), fence, "row"), ((1, 0, 1), full, "row")]), JOINED, "east=true")
        for height, ok in (("tall", True), ("low", False)):
            row = [((0, 0, 0), f"minecraft:cobbled_deepslate_wall[east={height}]", "row"), ((1, 0, 0), IRON, "row"), ((0, 0, 1), "minecraft:spruce_trapdoor[half=bottom,open=false]", "row")]
            self.assertEqual(check(Placed("row", row)).faults[JOINED] == [], ok, height)

    def test_a_ship_is_compared_as_each_of_its_parts_is_drawn(self) -> None:
        """Two posts of two meshes: side by side the game joins them, but nobody draws the rails."""
        s, post, base = Ship(), Blocks(), Blocks()
        post.put(0, 0, 0, "fence", "own")
        base.put(0, 0, 0, "iron")
        rest = Blocks()
        rest.fill((0, 2), (0, 1), (1, 2), "fence", "own")
        s.add("base", base)
        s.add("posts", rest, moving=True)
        s.carry([Node("turn", None, "post", (0, 0, 1), axis="z", travel="turn"), Node("second", "turn", "post", (1, 0, 0))], {"post": post})
        what = placed(s, {}, "posts")
        self.assertEqual(2, len(what.wrong), what.wrong)
        self.assertIn("east=true", what.wrong[0])
        self.assertFalse(check(what).ok)

    def test_the_materials_of_all_peoples_are_known(self) -> None:
        for state in ("neutron:cream_plaster", "neutron:brass_plate", "neutron:red_canvas", "neutron:brass_window", "neutron:brass_window_pane", "neutron:oxblood_panel"):
            self.assertIn(role(state), (SOLID, PARTIAL))
        fault = check(ship(((0, 0, 1), "minecraft:red_bed"), ((1, 0, 1), "minecraft:red_bed"))).faults[KNOWN]
        self.assertEqual(1, len(fault))
        self.assertIn("2 times, first at x 0, y 0, z 1", fault[0])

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
        for bad in ([((0, 0, 1), up)], [((0, 0, -1), "minecraft:lantern")], [((0, 0, -2), "minecraft:chain"), ((0, 0, -3), up)], [((0, 0, -1), "minecraft:chain[axis=x]")], [((0, 0, -1), "minecraft:chain"), ((0, 0, -3), door), ((0, 0, -2), f"{door}[half=upper]")], [((0, 0, 1), IRON), ((0, 0, 2), "minecraft:chain"), ((0, 0, 3), door), ((0, 0, 4), f"{door}[half=upper]")],
                    [((0, 0, 1), door)], [((0, 0, 1), door), ((0, 0, 2), f"{door}[half=upper,facing=east]")]):
            self.one(ship(*bad), HELD)

    def test_a_line_falls_where_it_lies_on_nothing(self) -> None:
        way, half = lambda *on, of="gold_line": f"neutron:{of}[{','.join(f'{w}={str(w in on).lower()}' for w in ('down', 'up', 'north', 'south', 'east', 'west'))}]", "neutron:crystal_conduit_half"
        slope = "neutron:white_ceramic_shallow_slope[facing=north,half={}]"
        post = ((0, 0, 1), IRON)
        for good in ([((0, 0, 1), way("down"))], [((0, 0, 1), "neutron:crystal_conduit")], [((0, 0, -1), way("up", of="vermilion_line"))], [post, ((0, 1, 1), way("down", "south", of="crystal_conduit"))],
                     [post, ((0, 0, 2), f"{half}[face=down,side=south]")], [post, ((-1, 0, 1), f"{half}[face=east,side=up]")],
                     [((0, 0, 1), "minecraft:spruce_slab"), ((0, 0, 2), way("down"))], [((0, 0, 1), slope.format("lower")), ((0, 0, 2), way("down"))]):   # on a slab and on a slope it lies deeper
            r = check(ship(*good))
            self.assertTrue(r.ok, r.text())
        for bad in ([((0, 0, 1), way("up"))], [((0, 0, 1), way("down", "north"))], [((0, 0, 1), way())], [((0, 0, 1), f"{half}[face=north,side=down]")], [((0, 0, 1), way("down")), ((0, 0, 2), way("down"))],   # nor on another line
                    [((0, 0, 1), "minecraft:lantern"), ((0, 0, 2), way("down"))], [((0, 0, -1), way("up")), ((0, 0, -2), way("up"))]):
            self.one(ship(*bad), HELD)
        self.one(ship(((2, 0, 2), way("down"))), HELD)   # what turns with the gun is no part of the hull's lines
        self.one(ship(((0, 0, 1), way("down")), ((0, 0, 2), IRON)), WHOLE)   # and no line carries a block

    def test_a_line_over_half_a_block_holds_where_the_game_counts_the_middle(self) -> None:
        """The middle belongs to the half above, east or south of it, so of four uprights turned round only two hold a line across them."""
        for half, holds in (("south", True), ("east", True), ("north", False), ("west", False)):
            for line in ("neutron:gold_line", "neutron:crystal_conduit_half[face=down]"):
                p = ship(((0, 0, 1), f"neutron:weathered_copper_shingle_upright_slab[side={half}]"), ((0, 0, 2), line))
                with self.subTest(half, line=line):
                    self.assertEqual(check(p).ok, True) if holds else self.one(p, HELD)
        for half, holds in (("top", True), ("bottom", False)):
            for side in SIDES:   # from any side the upper half has it
                self.assertEqual(surface(f"minecraft:spruce_slab[type={half}]", side), holds, (half, side))

    def test_no_line_lies_on_top_of_a_fence_or_a_wall(self) -> None:
        for post in ("minecraft:dark_oak_fence", "minecraft:cobbled_deepslate_wall"):
            self.one(ship(((5, 1, 1), post), ((5, 1, 2), "neutron:gold_line")), HELD)
            self.assertEqual([face for face in WAYS if surface(post, face)], [face for face in WAYS if face != "down"], post)   # beside and under it one holds

    def test_what_a_line_lies_on_is_the_same_after_a_quarter_turn(self) -> None:
        """Every support but those whose edge runs exactly through the middle, seen from every side."""
        turn = dict(zip(SIDES, SIDES[1:] + SIDES[:1])) | {"up": "up", "down": "down"}
        middle, seen = lambda state, face: any(8 in box[a] for box in boxes(state) for a in (0, 1) if a != WAYS[face][0]), 0
        for plain in ("minecraft:spruce_slab", "minecraft:spruce_stairs", "minecraft:spruce_trapdoor", "neutron:white_ceramic_steep_slope", "neutron:white_ceramic_shallow_slope",
                      "neutron:white_ceramic_upright_slab", "neutron:crystal_spire", "neutron:cut_crystal", "neutron:petal_hinge"):
            for state in joins_table.states(plain):
                s = read(state)[2]
                other = f"{plain}[{','.join(f'{k}={turn.get(v, v) if k in ('facing', 'side') else {'x': 'z', 'z': 'x'}.get(v, v) if k == 'axis' else v}' for k, v in s.items())}]"
                for face in WAYS:
                    if not middle(state, face):
                        seen += 1
                        self.assertEqual(surface(state, face), surface(other, turn[face]), (state, face))
        self.assertGreater(seen, 300)

    def test_small_models_stand_on_each_other_and_carry(self) -> None:
        spire = lambda part, facing="up": f"neutron:crystal_spire[part={part},facing={facing}]"
        mast = [((0, 0, 1), spire("base")), ((0, 0, 2), spire("shaft")), ((0, 0, 3), spire("tip"))]
        for good in (mast, [((0, 0, 1), "neutron:cut_crystal")], [((0, 0, -1), "neutron:cut_crystal[facing=down]")], [((-1, 0, 0), spire("base", "west")), ((-2, 0, 0), spire("tip", "west"))],
                     [((-1, 0, 0), "neutron:petal_hinge[axis=x,part=drum]"), ((-2, 0, 0), "neutron:petal_hinge[axis=x,part=axle]"), ((-3, 0, 0), IRON)]):
            r = check(ship(*good))
            self.assertTrue(r.ok, r.text())
        for bad in (mast[1:], [((0, 0, 2), "neutron:cut_crystal")], [((0, 0, 1), "neutron:cut_crystal"), ((0, 0, 2), IRON)],   # it ends one pixel below the next space
                    [((0, 0, 1), "neutron:cut_crystal[facing=down]")], [((-1, 0, 0), "neutron:petal_hinge[axis=z]")]):
            self.one(ship(*bad), WHOLE)

    def test_an_unknown_block_is_refused_with_the_way_to_enter_it(self) -> None:
        with mock.patch.dict(TABLE, {"invented": Kind("wall", "neutron:invented")}), mock.patch("ship_parts.build_check.listed", lambda: {"neutron:invented": {}}):
            for state, where in (("neutron:invented", "FAMILIES of build_check.py"), ("neutron:unheard_of", "KINDS or LINES of block_grid.py")):
                with self.assertRaisesRegex(KeyError, f"{where}.*just joins-table"):
                    family(state)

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
        for name in {n.partition("[")[0] for k in TABLE.values() for n in k[1:] if n} | {*LINES}:
            family(name)
        self.assertLessEqual({"plate", "steel", "canvas_seam", "cream", "iron"}, TABLE.keys())   # of all peoples, whatever was loaded before
        g = Blocks()
        for i, (kind, k) in enumerate(TABLE.items()):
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
            if b.shape == "cube" or role(state) not in (SOLID, PARTIAL) or read(state)[1] == "pane":  # panes are drawn by the game's own model
                continue
            if b.kind in FITTED:
                own = Blocks()
                own.cells[0, 0, 0] = b
                drawn = np.array([np.stack([f.min((0, 1)), f.max((0, 1))], 1) for f in own.mesh().solids]) * 16
            else:
                drawn = np.array([box for box, _ in _outline(b, g.links(cell))]) * 16
            filled = np.array(boxes(state))
            for axis in range(3):
                for side in (0, 1):
                    end = lambda a: bool((np.abs(a[:, axis, side] - 16 * side) < 1e-6).any())
                    self.assertEqual(end(drawn), end(filled), (state, axis, side))
        self.assertEqual({"solid", "partial", "needs support"}, set(seen))   # no fluid: our forge lava is a block

    def test_the_structure_file_holds_every_block_with_its_full_state(self) -> None:
        raw = gzip.decompress(structure(ship(((0, 0, 1), "minecraft:spruce_slab"))))
        self.assertEqual(31, raw.count(b"\x03\x00\x05state"))
        self.assertEqual((1, 1, 1), (raw.count(IRON.encode()), raw.count(b"waterlogged"), raw.count(b"bottom")))

    def test_the_gunboat_passes(self) -> None:
        r = check(Placed("gunboat", [(tuple(map(int, c)), s, "gunboat") for c, s in escort().states().items()]))
        self.assertTrue(r.ok, r.text())


if __name__ == "__main__":
    unittest.main()
