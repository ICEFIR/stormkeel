"""The block check: a sound ship passes, and each planted fault is found under its own heading."""
from __future__ import annotations

from collections import Counter
from dataclasses import replace
import gzip
import json
from pathlib import Path
import sys
import unittest
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import numpy as np

import joins_table
from block_meshes import blade_parts
import chains
from ship_parts.block_grid import BLADES, DOORS, FITTED, LINES, ROUNDS, STEP, Blocks, Kind, _outline, reaches
from ship_parts.block_mesh import BlockMesh
from ship_parts.build_check import CORNERS, FACES, EFFECTS, Body, PARTIAL, SIDES, SOLID, TABLE, WAYS, Machine, Moving, Pin, Placed, Still, adrift, boxes, check, hovering, family, links, read, role, structure, surface, unheld
from ship_parts.clearance import Matter, meets
from ship_parts.koldrun_parts import Ship
from ship_parts.motion import Node
from ship_parts.ship_loader import placed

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


def part(name: str, low: tuple, high: tuple, on: str = "hull") -> Machine:
    """A machine part that is one box."""
    m = BlockMesh()
    m.box(*zip(low, high), "iron")
    return Machine(name, "It turns.", Matter.of(m), on)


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
        for state in ("minecraft:air", "minecraft:sand", "minecraft:scaffolding", "minecraft:redstone_wire", "riveted_iron", f"{slab}[type=sideways]", f"{slab}[type=bad,type=top]",
                      f"{slab}[type=top", f"{slab}[]", f"{slab}[waterlogged=true]", f"{LAVA}[level=3]", f"{IRON}[facing=up]", ""):
            self.one(ship(((0, 0, 1), state)), KNOWN)
        for cell in ((0.75, 0, 1), (0.0, 0, 1), (True, 0, 1)):
            self.one(ship((cell, IRON)), KNOWN, "off the grid")

    def test_a_table_stands_on_its_legs_and_carries_what_is_let_down_on_it(self) -> None:
        one = "neutron:dwarven_table[axis=x,east=false,north=false,south=false,west=false]"
        mug = lambda sunk: f"neutron:mugs[facing=north,mugs=1,sunk={sunk}]"
        r = check(ship(((0, 0, 1), one), ((0, 0, 2), mug(1))))
        self.assertTrue(r.ok, r.text())
        for sunk in (0, 2):
            self.one(ship(((0, 0, 1), one), ((0, 0, 2), mug(sunk))), HELD, "mugs")
        kettle = "neutron:kettle[facing=north,sunk=1]"        # it stands on the table, but nothing stands on its lid
        self.one(ship(((0, 0, 1), one), ((0, 0, 2), kettle), ((0, 0, 3), mug(1))), HELD, "mugs")
        adrift = "neutron:dwarven_table[axis=x,east=true,north=true,south=true,west=true]"      # the middle of a wide one has no leg of its own
        self.assertFalse(check(ship(((0, 0, 1), adrift))).ok)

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

    def test_a_part_may_not_even_graze_a_chain(self) -> None:
        """Half a pixel of a chain with an odd width lies in the outermost strip, on each side and whichever way it runs; a part beside it is free."""
        for name, wide in chains.WIDTH.items():
            edge = wide / 2
            for along, axis in enumerate("xzy"):   # the game's names of a ship's axes
                body = Body({(0, 0, 0): f"neutron:{name}[axis={axis}]"}, [])
                for across in {0, 1, 2} - {along}:
                    for side in (-1, 1):
                        for over, hits in ((-0.25, True), (0.25, False)):
                            low, high = np.full(3, 7.5), np.full(3, 8.5)
                            low[along], high[along] = 4, 5
                            low[across], high[across] = sorted((8 + side * (edge + over), 8 + side * (edge + 1)))
                            probe = Matter({(6, 4): (low + CORNERS * (high - low))[None, FACES] / 16})
                            self.assertEqual(hits, meets(probe, body.blocks(low / 16, high / 16)), (name, axis, across, side, over))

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

    def test_the_pieces_of_a_blade_are_those_the_game_makes_of_the_stack(self) -> None:
        def faults(*pieces: tuple[int, str, str, bool]) -> str:
            cells = [((0, 0, z), f"neutron:crystal_blade[facing={facing},part={part},turned={str(turned).lower()},waterlogged=false]", "blade") for z, part, facing, turned in pieces]
            return "".join(check(Placed("blade", cells)).faults[JOINED])
        stack = lambda parts, facing="north", turned=False, low=0: [(low + z, part, facing, turned) for z, part in enumerate(parts)]
        for high in range(1, 9):
            self.assertEqual(faults(*stack(blade_parts(high))), "", high)
        self.assertIn("part=foot", faults(*stack(["bud", "bud"])))
        self.assertIn("part=tip", faults(*stack(["bud", "bud"])))
        self.assertIn("part=shaft", faults(*stack(["foot", "shoulder", "shoulder", "tip"])))
        self.assertIn("part=shoulder", faults(*stack(["foot", "shaft", "tip"])))
        whole = blade_parts(5)                                    # a gap in the middle leaves two blades, and so does one that leans elsewhere
        self.assertIn("part=tip", faults(*(p for p in stack(whole) if p[0] != 2)))
        for other in (("south", False), ("north", True)):
            self.assertEqual(faults(*stack(blade_parts(2)), *stack(blade_parts(3), *other, low=2)), "")
            self.assertIn("part=tip", faults(*stack(["foot", "shaft"]), *stack(["shaft", "shoulder", "tip"], *other, low=2)))

    def test_a_property_left_out_of_the_answers_may_not_matter(self) -> None:
        band = "neutron:blue_light_band_half[color=%s,corner=false,face=down,glow=0,side=north,waterlogged=false]"
        self.assertEqual({"half_line[corner=false,face=down,glow=0,side=north]": "1"}, joins_table.packed({band % "blue": "1", band % "gold": "1"}))
        with self.assertRaisesRegex(ValueError, "two answers"):
            joins_table.packed({band % "blue": "1", band % "gold": "0"})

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

    def test_a_build_joins_a_slope_as_the_game_says(self) -> None:
        """What a build writes out by itself, held against the same answers: for the slope beside a fence, bars and a wall, and over a wall."""
        said = json.loads(joins_table.KEPT.read_text())["answers"]
        for facing, (dx, dy) in enumerate(STEP):
            for top in (False, True):
                def built(what: str, shape: str, at: tuple, others: list[tuple]) -> dict[str, str]:
                    g = Blocks()
                    g.put(0, 0, 0, what, shape)
                    g.put(*at, "dark_iron", "slope", facing, top)
                    for x, y in others:
                        g.put(x, y, 0, "iron")
                    return read(g.states()[0, 0, 0])[2]

                beside = "".join("01"[built(what, shape, (1, 0, 0), [])["east"] not in ("none", "false")] for what, shape in (("fence", "own"), ("bars", "own"), ("iron", "wall")))
                line, cross = built("iron", "wall", (0, 0, 1), [(1, 0), (-1, 0)]), built("iron", "wall", (0, 0, 1), STEP)
                above = "01"[line["up"] == "true"] + "".join("01"[cross[side] == "tall"] for side in ("north", "west", "south", "east")) + "01"[cross["up"] == "true"]
                state = f"slope[facing={('north', 'west', 'south', 'east')[facing]},half={'top' if top else 'bottom'}]"
                self.assertEqual(said[state], f"{beside} {above}", state)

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
        fault = check(ship(((0, 0, 1), "minecraft:loom"), ((1, 0, 1), "minecraft:loom"))).faults[KNOWN]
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

    def test_forge_lava_holds_nothing(self) -> None:
        """A lake is drained and filled again, so what only lava joins, carries or holds does not count as held."""
        for lava in ("neutron:forge_lava", "neutron:forge_lava_stream[facing=west]", "neutron:forge_lava[crust=set]"):
            self.assertTrue(check(ship(((0, 0, 1), lava))).ok)
            self.one(ship(((0, 0, 1), lava), ((0, 0, 2), IRON)), WHOLE, "1 blocks of more touch nothing else of hull")
            self.one(ship(((0, 0, 1), lava), ((0, 0, 2), "minecraft:lantern")), HELD, "lantern")
            p = ship(((5, 1, 1), lava))
            p.moving.append(Moving("wheel", "hull", "bearing", {}))
            p.machines = [part("wheel", (5, 1, 2), (6, 2, 2.9), "wheel")]
            self.one(p, JOINT, "wheel does not touch hull")
            p.moving[-1] = Moving("block", "hull", "bearing", {(5, 1, 2): IRON})
            p.machines = []
            self.one(p, JOINT, "block does not touch hull")
            self.one(ship(((0, 0, 5), lava), ((0, 0, 6), lava)), WHOLE, "1 blocks of lava of more have air under them")

    def test_forge_lava_lies_on_something(self) -> None:
        lava, slab = "neutron:forge_lava", "minecraft:spruce_slab"
        low = lambda kind: ((0, 0, 1), f"{slab}[type={kind}]")
        self.one(ship(((0, 0, -1), lava)), WHOLE, "1 blocks of lava of more have air under them")  # it hangs under the deck
        self.one(ship(low("bottom"), ((0, 0, 2), lava)), WHOLE, "have air under them")  # half a block of air under it
        self.assertTrue(check(ship(low("top"), ((0, 1, 1), IRON), ((0, 0, 2), lava))).ok)
        for half, held in (("lower", True), ("upper", False)):  # the upper half of a steep slope ends in an edge
            slope = f"neutron:white_ceramic_steep_slope[facing=north,half={half}]"
            self.assertEqual(held, not hovering({(0, 0, 0): slope, (0, 0, 1): lava}), half)
        post = [((0, 0, z), IRON) for z in (1, 2, 3)]
        self.one(ship(*post, ((0, 1, 3), lava)), WHOLE, "have air under them")  # a wall beside it does not keep it up
        fall = [((0, 1, z), "neutron:forge_lava_stream[facing=north]") for z in (1, 2, 3)]
        self.assertTrue(check(ship(*post, *fall)).ok)  # down the wall and onto the deck
        self.one(ship(*post, *fall[1:]), WHOLE, "1 blocks of lava of more have air under them")
        brim = [((0, 0, 4), lava), ((0, 1, 4), lava)]
        self.one(ship(*post, *brim), WHOLE, "1 blocks of lava of more have air under them")  # lava beside it does not keep it up either
        self.assertTrue(check(ship(*post, *brim, *fall)).ok)

    def test_a_stream_without_a_direction_is_no_block(self) -> None:
        self.one(ship(((0, 0, 1), "neutron:forge_lava_stream")), KNOWN, "does not say which way it flows")
        self.assertTrue(check(ship(((0, 0, 1), "neutron:forge_lava_stream[facing=south]"))).ok)

    def test_a_part_of_a_machine_touches_what_it_is_fixed_to(self) -> None:
        """The raft's deck lies at z = 1, its gun from x = 1 to 4 on top of it."""
        for low, high, on, ok in (((4, 1, 1), (5, 2, 1.9), "hull", True), ((4, 1, 1.02), (5, 2, 1.9), "hull", True), ((4, 1, 1.05), (5, 2, 1.9), "hull", False), ((1, 0, 1.5), (2, 0.5, 9), "gun", True), ((4.1, 1, 1), (5, 2, 1.9), "gun", False)):
            p = ship(machines=[part("stand", low, high, on)])
            self.assertTrue(check(p).ok) if ok else self.one(p, JOINT, f"stand, a machine, does not touch {on}")
        self.one(ship(machines=[part("stand", (4, 1, 1), (5, 2, 1.9), "mast")]), JOINT, "fixed to mast, which does not exist")
        self.one(ship(machines=[replace(part("stand", (4, 1, 1), (5, 2, 1.9)), reason="")]), JOINT, "no reason")
        dial, needle = part("dial", (4, 1, 1), (5, 1.1, 2)), part("needle", (4, 1.1, 1.4), (5, 1.2, 1.5))
        self.assertTrue(check(ship(machines=[needle, dial])).ok)   # by way of another part, in any order
        self.one(ship(machines=[needle]), JOINT, "needle, a machine, does not touch hull")

    def test_a_slanted_part_is_measured_as_it_stands(self) -> None:
        """A rod at 45 degrees whose box reaches the deck though the rod does not."""
        c = np.sqrt(0.5)
        turn = np.array([(c, 0, -c, 4.0), (0, 1, 0, 1.0), (c, 0, c, 0.9), (0, 0, 0, 1)])
        rod = lambda up: replace(part("rod", (0, 0, 0), (3, 0.2, 0.2)), matter=part("rod", (0, 0, 0), (3, 0.2, 0.2)).matter.moved(turn + np.outer((0, 0, up, 0), (0, 0, 0, 1))))
        self.assertTrue(check(ship(machines=[rod(0.1)])).ok)
        self.one(ship(machines=[rod(0.2)]), JOINT, "rod")

    def test_a_wheel_is_one_piece_and_hangs_on_its_axle(self) -> None:
        """Disc, axle and tooth turn as one. The axle lies on a block of the hull, whose top is z = 2."""
        def wheel(up: float = 0.0, tooth: float = 0.0) -> Placed:
            p = ship(((5, 1, 1), IRON))
            p.moving.append(Moving("wheel", "hull", "bearing", {}))
            p.machines = [part("axle", (5, 1.5, 2 + up), (6, 3.5, 3 + up), "wheel"), part("disc", (4, 3.5, 1 + up), (7, 4, 4 + up), "wheel"), part("tooth", (5, 3.5, 4 + up + tooth), (6, 4, 5 + up + tooth), "wheel")]
            return p
        self.assertTrue(check(wheel()).ok, check(wheel()).text())
        self.one(wheel(up=0.1), JOINT, "wheel does not touch hull, which carries it")
        self.one(wheel(tooth=0.1), JOINT, "tooth, a machine, does not touch the rest of wheel")
        self.assertEqual(["wheel: It turns."], check(wheel()).notes)

    def eye(self, cells: set, half: float = 0.25, pin: str = "pin", eye: str = "hull", long: float = 1.0) -> Placed:
        """A pin along x, through the cell (5, 0, 2)."""
        p = ship(*((c, IRON) for c in sorted(cells)))
        p.moving.append(Moving("pin", "hull", "bearing", {}))
        p.machines = [part("pin", (5.5 - long, 0.5 - half, 2.5 - half), (5.5 + long, 0.5 + half, 2.5 + half), "pin")]
        p.pins = [Pin(pin, eye, (5.5, 0.5, 2.5), (1.0, 0.0, 0.0))]
        return p

    EYE = {(5, y, z) for y in (-1, 0, 1) for z in (1, 2, 3)} - {(5, 0, 2)}

    def test_a_pin_goes_through_an_eye_that_is_named(self) -> None:
        self.assertTrue(check(self.eye(self.EYE)).ok, check(self.eye(self.EYE)).text())
        for less in ({(5, 1, 2)}, {(5, 0, 1), (5, 0, 3)}):   # open on one side, and between two walls
            r = check(self.eye(self.EYE - less))
            self.assertEqual(["pin is not caught in hull: it goes through no eye that closes round it with at most 0.375 blocks of play", "pin does not touch hull, which carries it"], r.faults[JOINT])
        unnamed = self.eye(self.EYE)
        unnamed.pins = []
        self.one(unnamed, JOINT, "pin does not touch hull")
        for wrong in ({"pin": "bolt"}, {"eye": "mast"}, {"eye": "pin"}):
            self.assertIn("is no machine part with an eye in", check(self.eye(self.EYE, **wrong)).faults[JOINT][0])

    def test_four_posts_are_no_eye(self) -> None:
        """From the review: a cube between four thin posts, which it can leave between any two of them."""
        bed = [((x, y, 0), IRON, "bed") for x in (-1, 0, 1) for y in (-1, 0, 1)]
        posts = [part(f"post {n}", (x - 0.05, y - 0.05, 1), (x + 0.05, y + 0.05, 2)) for n, (x, y) in enumerate(((-0.2, 0.5), (1.2, 0.5), (0.5, -0.2), (0.5, 1.2)))]
        p = Placed("bed", bed, [Moving("cube", "hull", "bearing", {})], [*posts, part("cube", (0.4, 0.4, 1.4), (0.6, 0.6, 1.6), "cube")])
        self.one(p, JOINT, "cube does not touch hull")
        p.pins = [Pin("cube", "post 0", (0.5, 0.5, 1.5), (0.0, 0.0, 1.0))]
        self.assertEqual(2, len(check(p).faults[JOINT]))

    def test_near_is_measured_as_it_is(self) -> None:
        cube = [((0, 0, 0), IRON, "cube")]
        for low, ok in (((0.2, 0.2, 1 + 1 / 32), True), ((0.2, 0.2, 1.04), False), ((1.01, 0.2, 1.01), True), ((1.03, 0.2, 1.03), False)):
            self.assertEqual(ok, check(Placed("cube", cube, machines=[part("box", low, tuple(v + 0.5 for v in low))])).ok, low)

    def test_a_rod_holds_at_both_ends(self) -> None:
        def rod(far: str, high: float = 2.0) -> Placed:
            p = ship(((5, 0, 1), IRON), ((5, 0, 2), IRON))
            p.moving.append(Moving("rod", "hull", "link", {}, far))
            p.machines = [part("rod", (3.5, 0.2, high), (5.0, 0.6, high + 0.3), "rod"), part("nose", (3.9, 0, 1), (4, 0.6, 2), "gun")]
            return p
        self.assertTrue(check(rod("gun")).ok, check(rod("gun")).text())
        self.one(rod("gun", 2.4), JOINT, "rod does not touch gun, which carries it")
        for far in ("", "hull", "rod", "mast"):
            self.one(rod(far), JOINT, "is a link")

    def test_a_pin_cannot_be_said_to_hold_where_it_does_not(self) -> None:
        """From the review: a rod held by an eye and a gun at its foot, whatever point of its line is named."""
        ring = [((x, y, 1), IRON, "hull") for x in (-1, 0, 1) for y in (-1, 0, 1) if (x, y) != (0, 0)] + [((1, 0, 0), IRON, "hull")]
        p = Placed("rod", ring, [Moving("gun", "hull", "bearing", {(0, 0, 0): IRON}), Moving("rod", "hull", "link", {}, "gun")], [part("rod", (0.25, 0.25, 1), (0.75, 0.75, 20), "rod")])
        for z in (1.5, 19.0, -80.0):
            p.pins = [Pin("rod", "hull", (0.5, 0.5, z), (0.0, 0.0, 1.0))]
            self.one(p, JOINT, "rod is held at one end only, by hull and gun")

    def test_a_block_is_a_block_whatever_it_is_called(self) -> None:
        cube = part("cube", (4, 1, 1), (5, 2, 2))
        self.one(ship(machines=[cube]), KNOWN, "cube: 1 of its solids are whole blocks, and it names 0")
        self.assertTrue(check(ship(machines=[replace(cube, states=[IRON])])).ok)
        self.one(ship(machines=[replace(part("cube", (4, 1, 0), (5, 2, 1)), states=[IRON])]), TWICE, "cube, made of blocks, and what is placed there")

    def test_a_cube_is_counted_whatever_hangs_on_it(self) -> None:
        """From the review: a brace two blocks long in the same mesh."""
        m = BlockMesh()
        m.box((0, 1), (0, 1), (1, 2), "iron")
        m.box((0, 2), (0, 0.2), (2, 2.2), "iron")
        self.one(Placed("cube", [((0, 0, 0), IRON, "hull")], machines=[Machine("arm", "It turns.", Matter.of(m))]), KNOWN, "arm: 1 of its solids are whole blocks, and it names 0")

    def test_effects_are_fire_smoke_and_light(self) -> None:
        def effect(kind: str, made: tuple = ()) -> Placed:
            m = BlockMesh()
            m.box((0, 1), (0, 1), (5, 6), kind)
            m.made = list(made)
            return ship(effects={"plume": m})
        for kind in EFFECTS:
            self.assertTrue(check(effect(kind)).ok)
        self.assertIn("1 pieces of fire, smoke and light", check(effect("smoke")).notes)
        self.one(effect("iron"), DRAWN, "plume: drawn as an effect, but it is iron")
        self.one(effect("smoke", (IRON,)), DRAWN, "plume: drawn as an effect, but it is made of blocks")

    def test_two_holds_at_one_end_leave_the_other_end_free(self) -> None:
        """From the review: 19 blocks of rod, held by the hull and the gun at its first block."""
        p = Placed("rod", [((0, 0, 0), IRON, "hull")], [Moving("gun", "hull", "bearing", {(1, 0, 0): IRON}), Moving("rod", "hull", "link", {}, "gun")], [part("rod", (0.9, 0.2, 1), (20, 0.8, 1.2), "rod")])
        self.one(p, JOINT, "rod is held at one end only, by hull and gun")

    def test_two_supports_do_not_hold_each_other(self) -> None:
        """From the review: the gun hangs on nothing but the rod that it is said to hold."""
        p = Placed("rod", [((0, 0, 0), IRON, "hull")], [Moving("gun", "rod", "bearing", {(5, 0, 1): IRON}), Moving("rod", "hull", "link", {}, "gun")], [part("rod", (0.2, 0.2, 1), (5, 0.8, 1.2), "rod")])
        self.one(p, JOINT, "gun, at the far end of rod, is carried by nothing else")
        for m, up in zip(p.moving, ("rod", "gun")):
            m.parent = up
        self.assertIn("gun does not lead back to the hull", check(p).faults[JOINT])

    def test_every_loose_piece_of_a_part_is_found(self) -> None:
        """From the review: one mesh with a cube on the hull and another one a hundred blocks away."""
        m = BlockMesh()
        m.box((0, 1), (0, 1), (1, 1.9), "iron")
        m.box((100, 101), (0, 1), (1, 1.9), "iron")
        two = Machine("cubes", "They turn.", Matter.of(m))
        self.one(Placed("cube", [((0, 0, 0), IRON, "hull")], machines=[two]), JOINT, "cubes, a machine, does not touch hull, at x 100.5")

    def test_a_ship_has_a_hull_of_blocks(self) -> None:
        for moving in ([], [Moving("gun", "hull", "bearing", {(0, 0, 0): IRON})]):
            p = Placed("none", [], moving, [part("box", (0, 0, 1), (1, 1, 1.9))])
            self.assertIn("hull has no block that holds", check(p).faults[WHOLE])
            with self.assertRaisesRegex(ValueError, "no block to stand on"):
                structure(p)

    def test_a_joint_stands_for_all_that_it_moves(self) -> None:
        p = ship(((5, 1, 1), IRON))
        p.moving += [Moving("left", "hull", "bearing", {(5, 1, 2): IRON}, by="lift"), Moving("bolt", "lift", "piston", {(5, 1, 3): IRON})]
        self.assertTrue(check(p).ok, check(p).text())
        p.moving[-1].parent = "swing"
        self.one(p, JOINT, "bolt does not lead back to the hull")

    def test_what_is_drawn_is_judged_once(self) -> None:
        p = ship(machines=[part("dial", (4, 1, 1), (5, 1.1, 2))])
        p.drawn, p.judged = ["dial", "gun"], ["gun"]
        self.assertTrue(check(p).ok)
        self.assertEqual(1, check(p).parts)
        for drawn, judged, word in ((["dial", "gun", "ghost"], ["gun"], "ghost: drawn, but judged 0 times"), (["dial", "gun"], ["gun", "dial"], "dial: drawn, but judged 2 times"), (["dial"], ["gun"], "gun: judged, but not drawn")):
            p.drawn, p.judged = drawn, judged
            self.one(p, DRAWN, word)

    def test_blocks_in_turned_parts_count(self) -> None:
        r = check(ship(machines=[replace(part("disc", (4, 1, 1), (5, 2, 1.9)), states=[IRON] * 7)]))
        self.assertEqual((24, 6 + 7, 37), (r.standing, r.moving, r.total))
        self.assertEqual(37, r.shopping[IRON])
        self.assertIn("37 blocks", r.text())
        self.one(ship(machines=[replace(part("disc", (4, 1, 1), (5, 2, 1.9)), states=[IRON] * 7)], cap=36), "Within the block limit")
        self.one(ship(machines=[replace(part("disc", (4, 1, 1), (5, 2, 1.9)), states=["minecraft:sand"])]), KNOWN, "disc")

    def test_a_ladder_hangs_on_the_whole_face_behind_it(self) -> None:
        for name in ("minecraft:ladder", "neutron:dark_iron_ladder", "neutron:pearl_ladder"):
            wall, ladder = ((4, 1, 1), IRON), ((5, 1, 1), f"{name}[facing=east]")
            self.assertTrue(check(ship(wall, ladder)).ok, name)
            for bad in ((ladder,), (wall, ((5, 1, 1), f"{name}[facing=north]")), (((4, 1, 1), "minecraft:spruce_slab[type=bottom]"), ladder)):
                self.one(ship(*bad), HELD, "ladder")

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

    def test_a_high_wall_is_joined_without_asking_twice(self) -> None:
        g = Blocks()
        g.fill((0, 3), (0, 1), (0, 60), "iron", "wall")
        with mock.patch.object(Blocks, "links", autospec=True, side_effect=Blocks.links) as asked:
            said = g.links((1, 0, 0))
        self.assertEqual((said["east"], said["west"], asked.call_count), ("tall", "tall", 60))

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

    def test_what_lies_on_a_wall_lies_on_a_floor_as_well(self) -> None:
        board = "neutron:tool_board[facing={}]".format
        for way, axis, side in (("south", 1, 1), ("north", 1, 0), ("up", 2, 0), ("down", 2, 1)):
            with self.subTest(way):
                box, = boxes(board(way))
                self.assertEqual((box[axis][side], box[axis][1 - side]), (16 * side, 15 if side else 1))
                behind = [0, 0, 0]
                behind[axis] = 1 if side else -1
                self.assertEqual(unheld({(0, 0, 0): board(way), tuple(behind): "minecraft:stone_bricks"}), [])
                self.assertEqual(unheld({(0, 0, 0): board(way)}), [(0, 0, 0)])

    def test_what_only_looks_solid_holds_nothing(self) -> None:
        """A ring door has no body, and the legs of a table are only drawn: the game lets fall what is fixed to them, though both count as touching the ship."""
        ring, table = "neutron:fae_ring_door[facing=west]", "neutron:fae_table[facing=south]"
        line = "neutron:gold_hairline[down=false,up=false,north=false,south=false,east=false,west=true]"
        for thing in ("minecraft:ladder[facing=east]", line):
            self.assertEqual(unheld({(0, 0, 0): ring, (1, 0, 0): thing}), [(1, 0, 0)], thing)
            self.assertEqual(unheld({(0, 0, 0): "minecraft:stone_bricks", (1, 0, 0): thing}), [], thing)
        self.assertEqual(unheld({(0, 0, 0): table, (1, 0, 0): line}), [(1, 0, 0)])
        self.assertEqual(adrift(Placed("table", [((0, 0, 0), "minecraft:stone_bricks", "floor"), ((0, 0, 1), table, "table")], [])), [])
        self.assertEqual(adrift(Placed("ring", [((1, 0, 0), "minecraft:stone_bricks", "wall"), ((0, 0, 0), ring, "ring")], [])), [])

    def test_every_kind_of_door_is_written_whole(self) -> None:
        for kind in DOORS:
            for facing, way in enumerate(("south", "east", "north", "west")):
                g = Blocks()
                g.put(0, 0, 0, "pearl")
                for top in (False, True):
                    g.put(0, 0, 1 + top, kind, "own", facing, top)
                states = [read(g.states()[0, 0, z])[2] for z in (1, 2)]
                self.assertEqual([(s["half"], s["facing"]) for s in states], [("lower", way), ("upper", way)], kind)
                self.assertEqual(unheld(g.states()), [], kind)
                self.assertTrue(g.mesh(), kind)

    def test_what_hangs_falls_without_its_own_holder(self) -> None:
        stone, layer, lamp = "minecraft:stone_bricks", "neutron:pale_ivory_layer[half={}]", "neutron:crystal_reading_lamp[facing=south,wall=true,aside={}]"
        shelf = "neutron:fae_bookshelf[facing=south,left=true,right=false]"
        chandelier = "neutron:fae_chandelier[facing=south,left=true,right=true]"
        self.assertEqual(unheld({(0, 0, 0): chandelier}), [(0, 0, 0)])
        for thing, at, block, stays in ((chandelier, (0, 0, 1), stone, True), (chandelier, (0, 0, -1), stone, False), (layer.format("top"), (0, 0, 1), stone, True), (layer.format("top"), (0, 0, -1), stone, False), (layer.format("bottom"), (0, 0, -1), stone, True),
                                        (lamp.format("middle"), (0, 1, 0), stone, True), (lamp.format("middle"), (0, 0, -1), stone, False), (lamp.format("left"), (0, 1, 0), shelf, True), (lamp.format("right"), (0, 1, 0), shelf, False)):
            with self.subTest(thing=thing, at=at, block=block):
                self.assertEqual(unheld({(0, 0, 0): thing, at: block}), [] if stays else [(0, 0, 0)])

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
        pond = [((-1, 0, 1), "neutron:still_water[axis=z,look=bright]"), ((-2, 0, 1), "neutron:still_water[axis=x,look=faint]"), ((-3, 0, 1), IRON), ((-2, -1, 1), IRON), ((-2, 1, 1), IRON), ((-2, -1, 0), IRON), ((-3, 0, 0), IRON)]
        pool = [b for b in tub(IRON) if b[1] != LAVA and b[0] != (-2, 0, 1)] + pond   # a pond of two looks
        self.assertTrue(check(ship(*pool, moving=[])).ok, check(ship(*pool, moving=[])).text())
        self.one(ship(*[b for b in pool if b[0] != (-2, 1, 1)], moving=[]), FLUID)

    def test_only_deep_lava_may_stand_on_a_pipe(self) -> None:
        ring, pipe = [(0, -1), (0, 1), (-1, 0), (1, 0)], "neutron:heat_glass_pipe[down=false,filled=true,ring=false,up=false]"
        well = lambda lava: [((x + 1, y, z), IRON) for x, y in ring for z in (1, 2)] + [((1, 0, 1), pipe), ((1, 0, 2), lava)]
        good = ship(*well("neutron:deep_lava[level=0]"), moving=[])
        self.assertTrue(check(good).ok, check(good).text())
        self.one(ship(*well(LAVA), moving=[]), FLUID)
        self.one(ship(*[b for b in well("neutron:deep_lava[level=0]") if b[0] != (0, 0, 2)], moving=[]), FLUID)

    def test_what_no_block_accounts_for_and_the_limit(self) -> None:
        m = BlockMesh()
        m.box((3, 4), (0, 1), (1, 2), "x")
        self.one(ship(loose=[("crate", m)]), DRAWN, "crate")
        self.one(ship(wrong=["fin: askew"]), DRAWN, "askew")
        self.one(ship(planned=10, cap=39), "Within the block limit", "40 of 39")
        self.one(ship(glow={(0, 0, 40 + i): 12 for i in range(10)}, cap=39), "Within the block limit", "40 of 39")   # a light is a block in the game too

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
                    elif shape == "wall" or shape == "own" and reaches(g.cells[4 * i, 4 * j, 4 * facing]):
                        g.put(4 * i + 1, 4 * j, 4 * facing, "iron")
        seen = Counter()
        for cell, state in g.states().items():
            b = g.cells[cell]
            seen[role(state)] += 1
            if b.shape == "cube" or role(state) not in (SOLID, PARTIAL):
                continue
            if b.kind in FITTED or b.kind in BLADES or b.kind in ROUNDS:
                own = Blocks()
                own.cells[0, 0, 0] = b
                drawn = np.array([np.stack([f.min((0, 1)), f.max((0, 1))], 1) for f in own.mesh().solids]).clip(0, 1) * 16      # what dips into the water below carries nothing there
            else:
                drawn = np.array([box for box, _ in _outline(b, g.links(cell))]) * 16
            filled = np.array(boxes(state))
            for axis in range(3):
                for side in (0, 1):
                    end = lambda a: bool((np.abs(a[:, axis, side] - 16 * side) < 1e-6).any())
                    self.assertEqual(end(drawn), end(filled), (state, axis, side))
        self.assertEqual({"solid", "partial", "needs support", "fluid"}, set(seen))   # the fluid is the pond: our forge lava is a block

    def test_the_structure_file_holds_every_block_with_its_full_state(self) -> None:
        raw = gzip.decompress(structure(ship(((0, 0, 1), "minecraft:spruce_slab"))))
        self.assertEqual(31, raw.count(b"\x03\x00\x05state"))
        self.assertEqual((1, 1, 1), (raw.count(IRON.encode()), raw.count(b"waterlogged"), raw.count(b"bottom")))

    def test_no_part_stays_behind_when_the_ship_of_a_file_flies(self) -> None:
        self.assertEqual(adrift(ship()), [])
        for z in (2, 3):   # a joint of free geometry holds it in the plan, but no joint is in the file
            p = ship()
            p.moving[0].blocks = {(x, y, z): s for (x, y, _), s in p.moving[0].blocks.items()}
            p.machines = [part("ring", (1, -1, 1), (4, 1, z))]
            self.assertTrue(check(p).ok, check(p).text())
            with self.assertRaisesRegex(ValueError, "1 parts would stay behind when she flies: 6 blocks of gun"):
                structure(p)

    def test_what_carries_nothing_stays_behind_as_well(self) -> None:
        """The block of a still model, alone or in a row that ends in the air, and a lantern."""
        model = [Still("neutron:made", "bell", (0.0, 0.0, 0.0), (0.0, 0.0, 0.0, 1.0))]
        for cells in ([(99, 0, 0)], [(8, 0, 0), (9, 0, 0)], [(6, 2, 0)]):   # the last touches the raft at an edge only
            p = ship(stills=dict.fromkeys(cells, model))
            self.assertEqual(1, len(adrift(p)), cells)
            with self.assertRaisesRegex(ValueError, f"{len(cells)} blocks of the still models"):
                structure(p)
        self.assertEqual([], adrift(ship(stills=dict.fromkeys([(6, 0, 0), (7, 0, 0)], model))))
        with self.assertRaisesRegex(ValueError, "1 blocks of more"):
            structure(ship(((20, 0, 0), "minecraft:lantern")))

if __name__ == "__main__":
    unittest.main()
