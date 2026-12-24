"""The sheet of the heat glass closes on itself, and the ship tools lay windows as the game does."""
import json
import sys
import unittest
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import heat_glass as hg  # noqa: E402
from ship_parts import forge_windows  # noqa: E402
from ship_parts.block_grid import EAST, Blocks  # noqa: E402
from ship_parts.game_blocks import parse  # noqa: E402
from ship_parts.build_check import misjoined, patch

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

    def test_the_game_is_asked_the_same(self) -> None:
        """`ForgeWindowTest` holds the Java rule against this file."""
        self.assertEqual(json.loads(forge_windows.EXAMPLES.read_text()), forge_windows.examples(), "run `python3 scripts/ship_parts/forge_windows.py`")

    def test_the_game_draws_the_same_faces(self) -> None:
        """`HeatGlassModelTest` holds the client's model against this file."""
        self.assertEqual(json.loads(hg.FACES.read_text()), hg.face_examples(), "run `python3 scripts/heat_glass.py`")
        alone = {"gleam": "0", "turned": "false"} | dict.fromkeys(("left", "right", "up", "down"), "false")
        self.assertEqual([48, 50], [len(hg.elements(alone, kindled)) for kindled in (False, True)])

    def test_a_larger_opening_is_refused(self) -> None:
        for wide, high in ((65, 1), (1, 65)):
            with self.assertRaisesRegex(ValueError, "64 blocks"):
                self.window(wide, high)
        self.assertEqual(66 * 3, len(self.window(64, 1)))

    def test_the_tools_draw_it(self) -> None:
        """Whatever its state, the front and the back of a block are covered once by glass, and no face leaves the block."""
        for ends in range(16):
            for turned in ("false", "true"):
                state = {k: str(bool(ends >> i & 1)).lower() for i, k in enumerate(("left", "right", "up", "down"))} | {"gleam": "2", "turned": turned}
                faces = hg.elements(state, True)
                for side in ("south", "north"):
                    glass = [e for e in faces if side in e["faces"] and e["faces"][side]["texture"] == "#glass"]
                    self.assertEqual(256, sum((e["to"][0] - e["from"][0]) * (e["to"][1] - e["from"][1]) for e in glass))
                self.assertTrue(all(0 <= v <= 16 for e in faces for f in e["faces"].values() for v in (*e["from"], *e["to"], *f["uv"])))

    def test_a_strip_in_a_floor_has_bars_every_four_blocks(self) -> None:
        for facing, names in ((0, ("north", "south", "west", "east")), (EAST, ("west", "east", "north", "south"))):
            g = Blocks()
            for i in range(14):   # from north to south, and from west to east
                g.put(*((i, 0) if facing == EAST else (0, -i)), 0, "heat_glass_floor", facing=facing)
            strip = [parse(s)[1] for s in g.states().values()]
            back = [s[names[0]] == "false" for s in strip]
            self.assertEqual([4, 3, 4, 3], [int(k) for k in np.diff([*np.flatnonzero(back), 14])])
            self.assertEqual({"false"}, {s[n] for s in strip for n in names[2:]})

    def test_glass_in_a_floor_has_a_pane_on_every_free_side(self) -> None:
        """And a block that stands alone, as on a stair, has no bar across it: its iron is one sixteenth wide."""
        for bits in range(16):
            on = {side: bool(bits >> i & 1) for i, side in enumerate(("north", "east", "south", "west"))}
            parts = hg.floor_elements(on)
            self.assertEqual({"up"} | {s for s in on if not on[s]}, {f for e in parts["glass"] for f in e["faces"]})
            self.assertTrue(all(0 <= a <= b <= 16 for e in parts["glass"] + parts["iron"] for a, b in zip(e["from"], e["to"])))
            wide = {e["to"][2] - e["from"][2] for e in parts["iron"] if e["from"][0] == 0 and e["to"][0] == 16 and e["to"][1] == 16}
            self.assertEqual(set() if on["north"] and on["south"] else {1} if not on["north"] and not on["south"] else {4}, wide)


    def test_a_lid_is_thin_and_its_glass_and_iron_cover_it_once(self) -> None:
        for bits in range(16):
            on = {side: bool(bits >> i & 1) for i, side in enumerate(("north", "east", "south", "west"))}
            parts = hg.lid_elements(on)
            self.assertEqual({hg.THICK}, {e["to"][1] for e in parts["iron"]} | ({hg.THICK} if bits == 15 else set()))
            self.assertAlmostEqual(256, sum((e["to"][0] - e["from"][0]) * (e["to"][2] - e["from"][2]) for e in parts["iron"] + parts["glass"]))

    def test_a_pipe_stays_within_what_a_hall_leaves_it(self) -> None:
        """At most 0.18 of a block outside its own, rings and glass alike, and nothing across the way of the lava."""
        for up, down, ring in ((u, d, r) for u in (False, True) for d in (False, True) for r in (False, True)):
            parts = hg.pipe_elements(up, down, ring)
            for e in parts["glass"] + parts["iron"]:
                for axis in (0, 2):
                    self.assertTrue(-0.18 * 16 <= e["from"][axis] and e["to"][axis] <= 16 * 1.18)
                for face in e["faces"].values():   # a face without width in its picture shows its neighbours in the atlas
                    a, b, c, d = face["uv"]
                    self.assertTrue(all(0 <= v <= 16 for v in face["uv"]) and abs(c - a) >= 0.5 and abs(d - b) >= 0.5, e)
                self.assertTrue(any(e["to"][axis] <= 0.5 or e["from"][axis] >= 15.5 for axis in (0, 2)), e)
            self.assertEqual((not up) + (not down or ring), sum(e["to"][1] - e["from"][1] == hg.RING for e in parts["iron"]) / 4)

    def test_a_ship_closes_its_lava_with_them(self) -> None:
        g = Blocks()
        for y in range(3):
            g.put(0, -y, 1, "heat_glass_lid_riser" if y == 2 else "heat_glass_lid")
        for z in range(4):
            g.put(3, 0, z, "heat_glass_pipe")
        states = g.states()
        self.assertTrue(patch(states[0, 0, 1], 2, 0).all() and patch(states[0, -2, 1], 1, 1).all())
        self.assertTrue(all(patch(states[3, 0, 1], axis, side).all() for axis in (0, 1) for side in (0, 1)) and not patch(states[3, 0, 1], 2, 0).all())
        self.assertEqual([("false", "true"), ("true", "true"), ("true", "true"), ("true", "false")], [(s["down"], s["up"]) for s in (parse(states[3, 0, z])[1] for z in range(4))])


    def test_lids_pipes_and_lava_are_no_whole_blocks(self) -> None:
        """Nothing stands on them or is fixed to them, what lies behind them is drawn, and a fence beside a pipe is as the game has it."""
        for kind in ("heat_glass_lid", "heat_glass_lid_riser", "heat_glass_riser", "heat_glass_pipe", "deep_lava", "deep_lava_gutter"):
            g = Blocks()
            g.put(0, 0, 0, kind)
            self.assertFalse(g.solid((0, 0, 0)) or g.bears((0, 0, 0)) or any(g.firm((0, 0, 0), f) for f in range(4)), kind)
        for kind in ("heat_glass_lid", "heat_glass_pipe"):
            faces = {}
            for beside in (kind, "iron"):
                g = Blocks()
                g.put(0, 0, 0, "umber_riv")
                g.put(0, 0, 1, beside)
                faces[beside] = sum(len(q) for q in g.mesh(True).quads["neutron:riveted_umber_bronze"])
            self.assertEqual((6, 5), (faces[kind], faces["iron"]), kind)
        g = Blocks()
        g.put(0, 0, 0, "heat_glass_pipe")
        g.put(1, 0, 0, "fence", "own")
        self.assertEqual([], misjoined(g.states()))
        g = Blocks()
        for x in range(3):
            g.put(x, 0, 0, "brick", "wall")
            g.put(x, 0, 1, "heat_glass_lid", facing=EAST)
        self.assertEqual([], misjoined(g.states()))


    def test_a_riser_stands_behind_and_turns_with_its_hall(self) -> None:
        for kind, says in (("heat_glass_lid_riser", "riser"), ("heat_glass_riser", "facing")):
            own = Blocks()
            own.put(0, 0, 0, kind, facing=EAST)
            for turns, back in enumerate(("west", "south", "east", "north")):
                g = Blocks()
                g.place(own, turns=turns)
                state, = g.states().values()
                self.assertEqual(back, parse(state)[1][says], (kind, turns))


if __name__ == "__main__":
    unittest.main()
