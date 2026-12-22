"""Following a block id to its textures, on a small made-up game file."""
from __future__ import annotations

import json
from pathlib import Path
import sys
import tempfile
import unittest
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import building_blocks as bb  # noqa: E402
from ship_parts.game_textures import GameFiles, glow_of  # noqa: E402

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
    "models/block/post": {"parent": "minecraft:block/column", "textures": {"end": "minecraft:block/post_top", "side": "minecraft:block/post_side"}},
    "models/block/column": {"parent": "block/cube", "textures": {"particle": "#side", "up": "#end", "north": "#side"}},
    "models/block/cube": {},
    "models/block/fence_post": {"textures": {"texture": "block/planks"}},
    "models/block/cold": {"parent": "block/cube", "textures": {"all": "block/cold"}},
    "models/block/hot": {"parent": "block/cube", "textures": {"all": "block/hot"}},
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
