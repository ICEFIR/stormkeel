"""Light in rooms so small that one can count the steps."""
from pathlib import Path
import re
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from building_blocks import BLOCKS
from ship_parts.build_check import WAYS
from ship_parts.room_light import CANVAS, CLEAR, _family, floors, measure, shines, spread

STONE, LAMP = "minecraft:stone_bricks", "minecraft:lantern[hanging=false]"


def corridor(length: int = 20, high: int = 3) -> dict:
    """One block wide, closed all round, floor at z = 0 and lamp on it at x = 0."""
    out = {(x, y, z): STONE for x in range(-1, length + 1) for y in (-1, 0, 1) for z in range(-1, high + 1) if y or z in (-1, high) or x in (-1, length)}
    return out | {(0, 0, 0): LAMP}


class RoomLight(unittest.TestCase):
    ROOM = ((0, 19), (0, 0), (0, 2))

    def test_each_step_costs_one_and_full_blocks_stop_it(self) -> None:
        light = spread(corridor(), self.ROOM)
        self.assertEqual([15 - x for x in range(15)], [light[x, 0, 0] for x in range(15)])
        self.assertNotIn((15, 0, 0), light)
        self.assertNotIn((3, 1, 0), light)

    def test_light_goes_round_a_corner_not_through_it(self) -> None:
        cells = corridor() | {(3, 0, 0): STONE, (3, 0, 1): STONE}
        self.assertEqual(15 - 8, spread(cells, self.ROOM)[4, 0, 0])   # up two, along four, down two
        self.assertNotIn((4, 0, 0), spread(cells | {(3, 0, 2): STONE}, self.ROOM))

    def test_slabs_and_stairs_stop_light_only_through_a_side_they_fill(self) -> None:
        over = lambda s: spread({(0, 0, 0): LAMP, (0, 0, -1): STONE} | {(x, y, 1): s if (x, y) == (0, 0) else STONE for x in (-1, 0, 1) for y in (-1, 0, 1)}
                                | {(x, y, 0): STONE for x in (-1, 0, 1) for y in (-1, 0, 1) if (x, y) != (0, 0)}, ((0, 0), (0, 0), (0, 2))).get((0, 0, 2), 0)
        self.assertEqual(13, over("minecraft:dark_oak_fence"))
        for state in ("minecraft:stone_brick_slab[type=bottom]", "minecraft:stone_brick_slab[type=top]", "minecraft:stone_brick_stairs[half=bottom]", STONE):
            self.assertEqual(0, over(state), state)
        beside = lambda s: spread(corridor(high=1) | {(3, 0, 0): s}, self.ROOM).get((4, 0, 0), 0)
        self.assertEqual(11, beside("minecraft:stone_brick_slab[type=bottom]"))
        self.assertEqual(0, beside("minecraft:stone_brick_stairs[facing=east]"))
        self.assertEqual(11, beside("minecraft:stone_brick_stairs[facing=north]"))

    def test_a_slope_stops_light_through_its_whole_sides_and_no_other(self) -> None:
        """The lamp lies in the middle; the slope stands beside, over or under it, and light may come out only behind the slope."""
        for name, half, whole in (("dark_iron_slope", "bottom", ("back", "down")), ("dark_iron_slope", "top", ("back", "up")), ("white_ceramic_steep_slope", "lower", ("back", "down")),
                                  ("white_ceramic_steep_slope", "upper", ("back",)), ("white_ceramic_shallow_slope", "lower", ("down",)), ("white_ceramic_shallow_slope", "upper", ("back", "down"))):
            for facing in ("north", "west", "south", "east"):
                shut = {facing if side == "back" else side for side in whole}
                for side, (axis, way) in WAYS.items():   # the side of the slope that looks at the lamp
                    lamp, behind = (tuple(k * way * (n == axis) for n in range(3)) for k in (1, -1))
                    cells = {(x, y, z): STONE for x in range(-2, 3) for y in range(-2, 3) for z in range(-2, 3)}
                    del cells[behind]
                    cells |= {lamp: LAMP, (0, 0, 0): f"neutron:{name}[facing={facing},half={half}]"}
                    opposite = next(n for n, w in WAYS.items() if w == (axis, -way))
                    with self.subTest(name, half=half, facing=facing, side=side):
                        self.assertEqual(not shut & {side, opposite}, behind in spread(cells, ((-1, 1),) * 3))

    def test_the_ends_of_slopes_shut_a_way_only_where_the_game_hides_all_of_it(self) -> None:
        """Eight layers stay a little behind each slant, so two slopes that fill a block between them still leave a slit."""
        even, steep, shallow = (f"neutron:{name}[facing={{}},half={{}}]" for name in ("dark_iron_slope", "white_ceramic_steep_slope", "white_ceramic_shallow_slope"))
        low, high = "minecraft:stone_brick_slab[type=bottom]", "minecraft:stone_brick_slab[type=top]"
        for one, other, shut in ((even.format("north", "bottom"), even.format("south", "top"), False), (even.format("north", "bottom"), even.format("south", "bottom"), False),
                                 (steep.format("north", "lower"), steep.format("south", "lower"), True), (steep.format("north", "lower"), steep.format("south", "upper"), False),
                                 (steep.format("north", "lower"), steep.format("north", "upper"), False), (shallow.format("north", "upper"), high, True), (shallow.format("north", "upper"), low, False),
                                 (shallow.format("north", "lower"), high, False), (even.format("north", "bottom"), high, False)):
            for pair in ((one, other), (other, one)):
                with self.subTest(pair):
                    self.assertEqual(shut, (4, 0, 0) not in spread(corridor(high=1) | {(3, 0, 0): pair[0], (4, 0, 0): pair[1]}, self.ROOM))

    def test_two_half_sides_shut_a_way_together(self) -> None:
        cells = corridor(high=1) | {(3, 0, 0): "minecraft:stone_brick_slab[type=bottom]", (4, 0, 0): "minecraft:stone_brick_slab[type=top]"}
        light = spread(cells, self.ROOM)
        self.assertIn((3, 0, 0), light)
        self.assertNotIn((4, 0, 0), light)

    def test_our_lamps_have_the_level_of_their_state(self) -> None:
        self.assertEqual(13, shines("neutron:brass_window"))
        self.assertEqual((10, 0), (shines("neutron:crystal_panel"), shines("neutron:crystal_panel[lit=false]")))
        self.assertEqual((0, 9), (shines("minecraft:candle"), shines("minecraft:candle[candles=3,lit=true]")))
        self.assertEqual((0, 15), (shines("minecraft:redstone_lamp"), shines("minecraft:campfire")))
        self.assertEqual((14, 14), (shines("neutron:light_band[down=true]"), shines("neutron:light_band_half")))

    def test_the_furniture_of_the_reading_places_shines_as_its_blocks_say(self) -> None:
        java = Path(__file__).resolve().parents[2] / "common/src/main/java/dev/projectneutron/neutron/reading"
        level = lambda name: int(re.search(r"int LIGHT = (\d+);", (java / f"{name}.java").read_text(encoding="utf-8"))[1])
        self.assertEqual((level("ReadingLampBlock"), level("FaeRingDoorBlock")), (shines("neutron:crystal_reading_lamp"), shines("neutron:fae_ring_door[facing=east]")))
        self.assertIn('add("fae_chandelier", FaeChandelierBlock::new, SoundType.AMETHYST, 0.5f, %d)' % shines("neutron:fae_chandelier"), (java / "FaeReading.java").read_text(encoding="utf-8"))
        case = level("FaeWallCaseBlock")
        self.assertEqual((case, case, 0), tuple(shines("neutron:fae_wall_case" + state) for state in ("", "[top=true]", "[top=false]")))
        lit = measure({(0, 0, 0): "minecraft:stone", (1, 0, 0): "minecraft:stone", (0, 0, 1): "neutron:fae_wall_case[top=true]"}.items(), ((0, 1), (0, 0), (1, 2)))
        self.assertEqual((case - 1, {"neutron:fae_wall_case": 1}, []), (lit.level[1, 0, 1], lit.lamps, lit.unknown))

    def test_the_games_own_lamps_shine_as_in_the_game(self) -> None:
        """Levels as the game itself gives them for each state."""
        for state, level in {"furnace[facing=north,lit=true]": 13, "smoker[facing=north,lit=true]": 13, "blast_furnace[facing=north,lit=true]": 13, "furnace": 0, "smoker[facing=north]": 0, "blast_furnace[lit=false]": 0,
                             "copper_bulb": 0, "copper_bulb[lit=true]": 15, "waxed_exposed_copper_bulb[lit=true,powered=false]": 12, "weathered_copper_bulb[lit=true]": 8, "oxidized_copper_bulb[lit=true]": 4,
                             "redstone_torch": 7, "redstone_torch[lit=false]": 0, "ender_chest": 7, "respawn_anchor[charges=3]": 11, "sea_pickle[pickles=2,waterlogged=true]": 9, "sea_pickle[pickles=2,waterlogged=false]": 0,
                             "red_candle_cake[lit=true]": 3, "cave_vines[berries=true]": 14, "stone": 0, "chest": 0}.items():
            self.assertEqual(level, shines(f"minecraft:{state}"), state)

    def test_blocks_outside_the_material_table_stop_light_by_their_shape(self) -> None:
        beside = lambda s: spread(corridor(high=1) | {(3, 0, 0): s}, self.ROOM).get((4, 0, 0), 0)
        for full in ("neutron:pearl", "neutron:night_blue", "neutron:vermilion_lacquer", "minecraft:moss_block", "minecraft:pearlescent_froglight", "minecraft:cherry_planks", "neutron:pearl_stairs[facing=east]"):
            self.assertEqual(14 if "froglight" in full else 0, beside(full), full)
        for passing in ("minecraft:cherry_leaves", "minecraft:honey_block", "minecraft:melon_stem", "minecraft:copper_grate", "neutron:petal_glass", "neutron:clock_face", "neutron:pearl_slab"):
            self.assertGreaterEqual(beside(passing), 11, passing)
        light = measure({c: "neutron:pearl" if s == STONE else s for c, s in corridor().items()}.items(), self.ROOM)
        self.assertEqual((19, []), (len(light.level), light.unknown))

    def test_light_passes_canvas_and_one_can_stand_on_it(self) -> None:
        beside = lambda s: spread(corridor(high=1) | {(3, 0, 0): s}, self.ROOM).get((4, 0, 0), 0)
        for name in ("red_canvas", "red_canvas_seam", "crimson_canvas", "teal_canvas", "ochre_canvas"):
            for state in (name, *(["red_canvas_stairs[facing=east]"] if name == "red_canvas" else []), f"{name}_slab[type=double]", f"{name}_slab[type=top]", f"{name}_upright_slab[side=east]"):
                self.assertEqual(11, beside(f"neutron:{state}"), state)
            over = corridor() | {(5, 0, -1): f"neutron:{name}"}
            self.assertIn((5, 0, 0), floors(over, self.ROOM))
            self.assertEqual([], measure(over.items(), self.ROOM).unknown)
        self.assertEqual(0, beside("minecraft:red_wool"))
        for state, floor in (("red_canvas_seam_slab[axis=x,type=top,waterlogged=false]", True), ("red_canvas_seam_slab[axis=z,type=double]", True), ("red_canvas_seam_slab[axis=x,type=bottom]", False),
                             ("red_canvas_seam_slab[axis=x]", False), ("red_canvas_seam_upright_slab[seam=upright,side=double]", True), ("red_canvas_seam_upright_slab[seam=level,side=east]", False)):
            with self.subTest(state):   # as the game writes them, with the way their seam runs
                self.assertEqual(11, beside(f"neutron:{state}"))
                over = corridor() | {(5, 0, -1): f"neutron:{state}"}
                self.assertEqual(floor, (5, 0, 0) in floors(over, self.ROOM))
                self.assertEqual([], measure(over.items(), self.ROOM).unknown)

    def test_every_full_block_of_ours_is_known(self) -> None:
        """A new full block must stand in the table or among the names. A new kind of block counts as full only if it is entered here."""
        full = {
            "all",
            "column",
            "crest",
            "crust",
            "foot",
            "forge_frame",
            "framed",
            "glass_floor",
            "glimmer",
            "heat",
            "heat_glass",
            "hoop",
            "inlay",
            "lamps",
            "lantern",
            "lights",
            "lit",
            "rune",
            "seam",
            "set_lamp",
            "strake",
            "tank",
            "temper",
            "tone",
            "veil",
            "vein",
        }
        for m in BLOCKS:
            if "block" in m.shapes:
                self.assertEqual("cube" if m.cube in full and not m.clear and not CANVAS.fullmatch(f"neutron:{m.id}") else "", _family(f"neutron:{m.id}").replace("line", ""), m.id)
                self.assertEqual(m.cube in full and m.clear, f"neutron:{m.id}" in CLEAR, m.id)

    def test_light_passes_a_window_of_create(self) -> None:
        wall = {(3, 0, z): "create:dark_oak_window" for z in range(3)}
        light = spread(corridor() | wall, self.ROOM)
        self.assertEqual([15 - x for x in range(15)], [light[x, 0, 0] for x in range(15)])

    def test_what_is_not_known_is_named_wherever_it_matters(self) -> None:
        far = lambda x: corridor() | {(x, 0, 1): "create:mystery", (x, 0, 0): "neutron:sky_ribbon"}
        self.assertEqual(["create:mystery", "neutron:sky_ribbon"], measure(far(19 + 15).items(), self.ROOM).unknown)   # its light could just reach the room
        self.assertEqual([], measure(far(19 + 16).items(), self.ROOM).unknown)
        wall = {c: "create:mystery" if c[1] == 1 else s for c, s in corridor().items()}
        self.assertIn("create:mystery", measure(wall.items(), self.ROOM).text())
        nowhere = measure(wall.items(), ((0, 19), (0, 0), (1, 1)))
        self.assertEqual({}, nowhere.level)
        self.assertIn("no floor", nowhere.text())
        self.assertIn("create:mystery", nowhere.text())
        beside = measure((corridor() | {(3, 1, 0): "minecraft:lantern", (4, 1, 0): "minecraft:vault"}).items(), self.ROOM)
        self.assertEqual(({"minecraft:lantern": 1}, ["minecraft:vault"]), (beside.lamps, beside.unknown))   # lamps are counted in the room only

    def test_one_stands_on_deck_grates_but_not_in_chains(self) -> None:
        grate = lambda state: {(x, 0, -1): f"minecraft:spruce_trapdoor[{state}]" for x in range(5)}
        room = ((0, 4), (0, 0), (0, 0))
        self.assertEqual(5, len(floors(grate("half=top,open=false"), room)))
        self.assertEqual(0, len(floors(grate("half=bottom,open=false"), room)) + len(floors(grate("half=top,open=true"), room)))
        closed = grate("half=top,open=false")
        self.assertEqual(11, spread(closed | {(0, 0, -4): LAMP}, room)[0, 0, 0])   # and light comes up through them
        for z in (0, 1):
            self.assertEqual(4, len(floors(closed | {(2, 0, z): "minecraft:chain[axis=y]"}, room)))
        self.assertEqual(5, len(floors(closed | {(2, 0, 2): "minecraft:chain[axis=y]", (1, 0, 0): "minecraft:torch", (3, 0, 0): "minecraft:red_carpet"}, room)))

    def test_hidden_light_can_be_left_out_and_nobody_bumps_into_it(self) -> None:
        cells = corridor() | {(10, 0, 0): "minecraft:light[level=12]"}
        with_it, seen = (measure(cells.items(), self.ROOM, hidden=h) for h in (True, False))
        self.assertEqual((12, 5), (with_it.level[10, 0, 0], seen.level[10, 0, 0]))
        self.assertEqual(({"minecraft:lantern": 1, "minecraft:light": 1}, {"minecraft:lantern": 1}), (with_it.lamps, seen.lamps))
        self.assertEqual([], with_it.unknown)

    def test_the_report_counts_only_floor_and_finds_the_dark_end(self) -> None:
        cells = corridor() | {(5, 0, 1): STONE, (8, 0, 0): "minecraft:stone_brick_slab[type=bottom]", (9, 0, 0): "create:mystery"}
        light = measure(cells.items(), self.ROOM)
        self.assertNotIn((0, 0, 0), light.level)   # the lamp stands there
        self.assertNotIn((5, 0, 0), light.level)   # one block high
        self.assertNotIn((8, 0, 0), light.level)
        self.assertEqual((19, 0, 0), max(light.level))
        self.assertFalse(light.ok)
        self.assertEqual(0, light.level[light.darkest()[0]])
        self.assertEqual(({"minecraft:lantern": 1}, ["create:mystery"]), (light.lamps, light.unknown))
        self.assertIn(f"{light.level[4, 0, 0]:x}.", light.map())
        self.assertTrue(measure(corridor(9).items(), ((0, 8), (0, 0), (0, 2))).ok)


if __name__ == "__main__":
    unittest.main()
