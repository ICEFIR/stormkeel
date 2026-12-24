"""Following a block id to its textures, on a small made-up game file."""
from __future__ import annotations

from collections import Counter
from itertools import product
import json
from pathlib import Path
import sys
import tempfile
import unittest
import zipfile

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import building_blocks as bb  # noqa: E402
import faction_blocks as fb  # noqa: E402
from ship_parts import forged  # noqa: E402
from ship_parts.block_grid import KINDS, Blocks, _outline  # noqa: E402
from ship_parts.block_models import AWAY, Models  # noqa: E402
from ship_parts.game_textures import SIDES, GameFiles, any_way, glow_of  # noqa: E402

FILES = {
    "blockstates/post": {"variants": {"axis=y": {"model": "minecraft:block/post"}, "axis=x": {"model": "minecraft:block/post", "x": 90}}},
    "blockstates/fence": {"multipart": [{"apply": [{"model": "block/fence_post"}, {"model": "block/other"}]}]},
    "blockstates/oven": {"variants": {"heat=0,lit=false": {"model": "block/cold"}, "heat=1,lit=true": {"model": "block/hot"}}},
    "blockstates/oak_log": {"variants": {"axis=x": {"model": "block/hot"}, "axis=y": {"model": "block/cold"}}},
    "blockstates/lamp": {"variants": {"lit=true": {"model": "block/hot"}, "lit=false": {"model": "block/cold"}}},
    "blockstates/campfire": {"variants": {"facing=east,lit=false": {"model": "block/cold"}, "facing=east,lit=true": {"model": "block/hot"}, "facing=north,lit=true": {"model": "block/hot"}}},
    "blockstates/copper_bulb": {"variants": {"lit=false,powered=false": {"model": "block/cold"}, "lit=true,powered=true": {"model": "block/hot"}}},
    "blockstates/riddle": {"variants": {"mood=glad": {"model": "block/hot"}, "mood=sad": {"model": "block/cold"}}},
    "blockstates/gate": {"multipart": [{"when": {"up": "false"}, "apply": {"model": "block/hot"}}, {"when": {"up": "true"}, "apply": {"model": "block/cold"}}]},
    "blockstates/dial": {"variants": {f"pose={n}": {"model": f"block/dial_{n}"} for n in ("plain", "turned", "shifted")}},
    **{f"models/block/dial_{n}": {"textures": {"all": "block/dial"}, "elements": [{"from": [0, 0, 0], "to": [16, 16, 16], "faces": {"south": {"texture": "#all"} | extra}}]}
       for n, extra in (("plain", {}), ("turned", {"rotation": 90}), ("shifted", {"uv": [8, 0, 24, 16]}))},
    "models/block/post": {"parent": "minecraft:block/column", "textures": {"end": "minecraft:block/post_top", "side": "minecraft:block/post_side"}},
    "models/block/column": {"parent": "block/cube", "textures": {"particle": "#side", "up": "#end", "north": "#side"}},
    "models/block/cube": {},
    "models/block/fence_post": {"textures": {"texture": "block/planks"}},
    "models/block/cold": {"parent": "block/cube", "textures": {"all": "block/cold"}},
    "models/block/hot": {"parent": "block/cube", "textures": {"all": "block/hot"}},
    **{f"models/block/{name}": {"elements": [{"from": [0, low, 0], "to": [16, low + 8, 16], "faces": {"up": {"texture": "#top"}, "down": {"texture": "#bottom"}} | {   # the sides show the part of the picture at their height
        side: {"texture": "#side", "uv": [0, 8 - low, 16, 16 - low]} for side in ("north", "south", "west", "east")}}]} for name, low in (("slab", 0), ("slab_top", 8))},
}


class GameTextures(unittest.TestCase):
    def setUp(self) -> None:
        self.dir = tempfile.TemporaryDirectory()
        jar = Path(self.dir.name) / "game.jar"
        with zipfile.ZipFile(jar, "w") as z:
            for name, data in FILES.items():
                z.writestr(f"assets/minecraft/{name}.json", json.dumps(data))
            for parent in {r["parent"].removeprefix("minecraft:") for r in bb.resources().values() if str(r.get("parent", "")).startswith("minecraft:block/")}:
                if f"models/{parent}" not in FILES:
                    z.writestr(f"assets/minecraft/models/{parent}.json", "{}")
        self.files = GameFiles([jar])

    def tearDown(self) -> None:
        for jar in self.files.jars:
            jar.close()
        self.dir.cleanup()

    def test_sides_and_tops_come_from_the_model_chain(self) -> None:
        self.assertEqual(("minecraft:block/post_side", "minecraft:block/post_top"), self.files.faces("minecraft:post"))
        self.assertEqual(("minecraft:block/planks", "minecraft:block/planks"), self.files.faces("fence"))

    def test_a_state_picks_its_variant(self) -> None:
        self.assertEqual("minecraft:block/hot", self.files.faces("oven[heat=1,lit=true]")[0])
        with self.assertRaises(KeyError):
            self.files.faces("oven[heat=7]")

    def test_without_a_state_the_game_default_counts(self) -> None:
        for block, wanted in (("oak_log", "cold"), ("lamp", "cold"), ("campfire", "hot"), ("gate", "cold"), ("neutron:crystal_panel", "neutron:block/crystal_panel"),
                              ("neutron:crystal_panel_slab", "neutron:block/crystal_panel_slab"), ("neutron:ember_plate", "neutron:block/ember_plate_0")):
            with self.subTest(block):
                self.assertEqual(wanted if ":" in wanted else f"minecraft:block/{wanted}", self.files.faces(block)[0])

    def test_a_state_can_stand_in_the_block_name(self) -> None:
        self.assertEqual("minecraft:block/hot", self.files.faces("lamp[lit=true]")[0])
        self.assertEqual("neutron:block/crystal_panel_off", self.files.faces("neutron:crystal_panel[lit=false]")[0])

    def test_an_unknown_default_or_property_is_an_error(self) -> None:
        for block in ("riddle", "oven[heat=1]", "lamp[lit=maybe]", "lamp[heat=1]", "neutron:riveted_iron[lit=true]"):
            with self.subTest(block), self.assertRaises(KeyError):
                self.files.faces(block)

    def test_a_kind_that_leaves_its_direction_open_has_a_material(self) -> None:
        open_ = [k.cube for k in KINDS.values() if k.cube and k.cube.startswith("neutron:") and "=?" in k.cube]
        self.assertTrue(open_)
        for block in open_:
            with self.subTest(block):
                self.assertRaises(KeyError, self.files.key, block)
                self.assertTrue(self.files.faces(self.files.key(any_way(block)))[0].startswith("neutron:block/"))
        self.assertEqual("lamp[lit=true]", any_way("lamp[facing=?,lit=true]"))
        self.assertEqual("lamp", any_way("lamp"))

    def _row(self, block: str, side: str, point: tuple[float, float, float]) -> float:
        """Pixel row of the texture shown at a point of the unit block, 0 at the top."""
        s = self.files.sides(block)[side]
        return 16 * ((sum(a * b for a, b in zip(s.down, point)) + s.offset[1]) % 1)

    def test_a_turned_block_turns_its_texture(self) -> None:
        for foot, (toward, _, _) in SIDES.items():
            block = f"neutron:ember_seam[facing={foot}]"
            near = tuple(0.5 + t * (0.5 - 2.5 / 16) for t in toward)   # in the bright line, 2.5 pixels from the foot
            for side, (outward, _, _) in SIDES.items():
                with self.subTest(foot=foot, side=side):
                    level = abs(sum(a * b for a, b in zip(toward, outward)))
                    self.assertEqual("neutron:block/ember_seam" + "_end" * level, self.files.sides(block)[side].texture)
                    if not level:
                        self.assertAlmostEqual(13.5, self._row(block, side, near))

    def test_a_slope_shows_its_picture_on_the_slanted_face(self) -> None:
        opposite = {"north": "south", "south": "north", "east": "west", "west": "east"}
        for facing, front in opposite.items():
            shown = {side: s.texture for side, s in self.files.sides(f"neutron:gallery_window_steep_slope[facing={facing},half=upper,lights=amber]").items()}
            self.assertEqual({side: "neutron:block/" + ("gallery_window_amber" if side == front else "dusk_plate") for side in SIDES}, shown)
        self.assertEqual("neutron:block/gallery_window_blue", self.files.sides("neutron:gallery_window_steep_slope")["south"].texture)
        faces = Models(self.files).faces("neutron:gallery_window_steep_slope[facing=north,half=lower,lights=amber]")   # as the mesh's own materials say
        self.assertEqual({"neutron:block/dusk_plate", "neutron:block/gallery_window_amber", "neutron:block/gallery_window_amber_lights"}, {f.texture for f in faces})

    def test_gun_plates_are_drawn_as_their_models_have_them(self) -> None:
        """Every corner of a lone half plate or slope, with its place on the texture, against the model that the game turns."""
        shapes = [("dark_iron", "slab", 0, top) for top in (False, True)] + [("dark_iron", "half", f, False) for f in range(4)] + [("dark_iron", "slope", f, top) for f in range(4) for top in (False, True)]
        for kind, shape, facing, top in shapes:
            g = Blocks()
            g.put(0, 0, 0, kind, shape, facing, top)
            with self.subTest(shape=shape, facing=facing, top=top):
                state = g.states()[0, 0, 0]
                rounded = lambda corners, uv: frozenset(tuple(np.round([*c, *t], 3) + 0.0) for c, t in zip(corners, uv))
                game = Counter((f.texture.partition("/")[2], rounded(f.corners, np.array(f.uv) * (1, -1) + (0, 1))) for f in Models(self.files).faces(state))
                names = {tuple(map(tuple, fb.shipped_tile(n).pixels())): n for n in ("dark_iron", "dark_iron_edge", "dark_iron_slope_end")}
                ours = Counter((names[tuple(map(tuple, t.pixels()))], rounded(c, uv)) for c, uv, t in (forged.slopes if shape == "slope" else forged.halves)(g.cells))
                self.assertEqual(game, ours, state)

    def test_a_mesh_turns_with_its_block(self) -> None:
        """A clock lies against the wall behind it, with its dial on the side it faces, and every hour has a hand of its own."""
        for facing, away in {"north": (0, 1), "south": (0, -1), "west": (-1, 0), "east": (1, 0)}.items():   # x east, y north
            faces = Models(self.files).faces(f"neutron:clock_face[facing={facing},hour=3,quarter=0]")
            self.assertEqual({"neutron:block/clock_dial", "neutron:block/clock_hand", "neutron:block/riveted_bronze"}, {f.texture for f in faces})
            points = np.concatenate([f.corners for f in faces])[:, :2] - 0.5
            self.assertTrue((points @ np.array(away) < 0).all(), facing)
            dial = next(f.corners for f in faces if f.texture.endswith("dial"))
            looks = np.cross(dial[1] - dial[0], dial[2] - dial[1])
            self.assertGreater(looks[:2] @ np.array(away), 0, facing)
        hands = {tuple(np.concatenate([f.corners for f in Models(self.files).faces(f"neutron:great_clock_face[hour={h}]")]).round(4).ravel()) for h in range(12)}
        self.assertEqual(12, len(hands))

    def test_lantern_glass_burns_on_one_side_and_is_clear_on_the_other(self) -> None:
        """Its model has several pieces. A picture shows each side once: fire, clear pane, and iron for the narrow ones."""
        for facing, back in (("south", "north"), ("east", "west"), ("north", "south"), ("west", "east")):
            block = f"neutron:lantern_glass[facing={facing}]"
            wanted = dict.fromkeys(("north", "south", "west", "east", "up", "down"), "neutron:block/lantern_side") | {facing: "neutron:block/hearth_window", back: "neutron:block/lantern_glass"}
            self.assertEqual(wanted, {side: shown.texture for side, shown in self.files.sides(block).items()})
            self.assertTrue(self.files.clear(block))
            drawn = Models(self.files).draw({(0, 0, 0): block})
            self.assertEqual({"neutron:block/hearth_window": 1, "neutron:block/lantern_glass": 1, "neutron:block/lantern_side": 4}, {texture: len(at) for (texture, _, _), (at, _) in drawn.items()})

    def test_thin_panes_are_drawn_whole_and_show_no_face_inside(self) -> None:
        """By both ways of drawing a build. Pictures of one pane, a wall of two by two, a crossing under a pane that goes on one way only, a corner and a T."""
        cross = [(1, 1, 0), (0, 1, 0), (2, 1, 0), (1, 0, 0), (1, 2, 0)]
        builds = {"one": [(0, 0, 0)], "wall": [(x, 0, z) for x in (0, 1) for z in (0, 1)], "crossing": [*cross, (1, 0, 1), (1, 1, 1), (1, 2, 1)], "corner": [(0, 0, 0), (1, 0, 0), (0, 1, 0)], "T": cross[:4], "step": [(0, 0, 0), (1, 0, 0), (2, 0, 0), (1, 0, 1), (2, 0, 1)]}
        models = Models(self.files)
        for name, cells in builds.items():
            for block, kind in (("neutron:faeglass_pane", "faeglass"), ("neutron:amberglass_pane", "amberglass")):
                with self.subTest(build=name, block=block):
                    b = Blocks()
                    for cell in cells:
                        b.put(*cell, kind, "own")
                    filled = {tuple(p) for box in (np.array(box) * 16 + 16 * np.array(cell)[:, None] for cell, c in b.cells.items() for box, _ in _outline(c, b.links(cell)))
                              for p in product(*(range(round(lo), round(hi)) for lo, hi in box))}
                    skin = Counter({side: sum(tuple(np.add(p, step)) not in filled for p in filled) for side, step in AWAY.items()})   # pixels of glass with air beside them, side by side
                    skin["up"] += 4 * (name == "crossing")   # where the pane above runs across, the edge below runs through
                    drawn = {"grid": np.concatenate([q for qs in b.mesh(True).quads.values() for q in qs])}
                    if kind == "faeglass":
                        drawn["models"] = np.concatenate([at for at, _ in models.draw(b.states()).values()])
                    for way, quads in drawn.items():
                        areas, area = np.cross(quads[:, 1] - quads[:, 0], quads[:, 2] - quads[:, 1]) * 256, Counter()
                        for side, step in AWAY.items():
                            area[side] = round(float(np.maximum(areas @ np.array(step, float), 0).sum()))
                        self.assertEqual(skin, area, way)

    def test_a_thin_pane_shows_glass_on_its_wide_sides_and_an_edge_on_the_narrow_ones(self) -> None:
        for facing, wide in (("east", 1), ("north", 0)):   # the axis the wide sides look along
            for corners, _, texture, *_ in Models(self.files).faces(f"neutron:faeglass_pane[{facing}=true]"):
                flat = next(k for k in range(3) if np.ptp(corners[:, k]) == 0)
                self.assertEqual("neutron:block/faeglass" + "_edge" * (flat != wide), texture)

    def test_a_pillar_runs_along_its_axis(self) -> None:
        for axis, ends, along in (("x", ("east", "west"), 0), ("y", ("up", "down"), 1), ("z", ("north", "south"), 2)):
            for side, shown in self.files.sides(f"neutron:holdstone_pillar[axis={axis}]").items():
                self.assertEqual(side in ends, shown.texture.endswith("_end"), (axis, side))
                if side not in ends:
                    self.assertEqual(1, abs(shown.down[along]), (axis, side))

    def test_a_face_can_turn_and_shift_its_texture(self) -> None:
        plain, turned, shifted = (self.files.sides(f"dial[pose={n}]")["south"] for n in ("plain", "turned", "shifted"))
        self.assertEqual(((1, 0, 0), (0, -1, 0)), (plain.right, plain.down))
        self.assertEqual(((0, -1, 0), (-1, 0, 0)), (turned.right, turned.down))   # a quarter clockwise: its top is on the right
        self.assertEqual((0.5, 0.0), shifted.offset)

    def test_only_the_lit_state_of_a_light_counts(self) -> None:
        for block, glows in (("campfire", True), ("campfire[facing=east,lit=true]", True), ("campfire[lit=false]", False), ("copper_bulb", False), ("copper_bulb[lit=true,powered=true]", True)):
            self.assertEqual(glows, glow_of(self.files, block)[0] > 0, block)

    def test_the_preview_cannot_save(self) -> None:
        for name in ("preview_real_textures.py", "ship_parts/game_textures.py"):
            self.assertNotRegex((Path(__file__).resolve().parents[1] / name).read_text(encoding="utf-8"), r"save_\w*mainfile|libraries\.write|\.pack\(|pack_all")

    def test_our_own_blocks_come_from_this_repository(self) -> None:
        self.assertEqual(("neutron:block/honeyglass", "neutron:block/honeyglass_end"), self.files.faces("neutron:honeyglass"))
        self.assertEqual("neutron:block/neutron_crystal", self.files.faces("neutron:neutron_crystal_block")[0])   # a machine-side block, not in the list
        self.assertTrue(self.files.read("assets/neutron/textures/block/honeyglass.png").startswith(b"\x89PNG"))

    def test_unknown_blocks_are_an_error(self) -> None:
        with self.assertRaises(FileNotFoundError):
            self.files.faces("create:no_such_block")
        with self.assertRaisesRegex(KeyError, "gives a property twice"):
            self.files.resolve("neutron:quenchglass[axis=bad,axis=x]")
