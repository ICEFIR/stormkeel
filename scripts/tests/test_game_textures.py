"""Following a block id to its textures, on a small made-up game file."""
from __future__ import annotations

import json
from pathlib import Path
import sys
import tempfile
import unittest
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from ship_parts.game_textures import GameFiles  # noqa: E402

FILES = {
    "blockstates/post": {"variants": {"axis=y": {"model": "minecraft:block/post"}, "axis=x": {"model": "minecraft:block/post", "x": 90}}},
    "blockstates/fence": {"multipart": [{"apply": [{"model": "block/fence_post"}, {"model": "block/other"}]}]},
    "blockstates/oven": {"variants": {"heat=0,lit=false": {"model": "block/cold"}, "heat=1,lit=true": {"model": "block/hot"}}},
    "models/block/post": {"parent": "minecraft:block/column", "textures": {"end": "minecraft:block/post_top", "side": "minecraft:block/post_side"}},
    "models/block/column": {"parent": "block/cube", "textures": {"particle": "#side", "up": "#end", "north": "#side"}},
    "models/block/cube": {}, "models/block/cube_column": {}, "models/block/cube_column_horizontal": {},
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
        self.files = GameFiles([jar])

    def tearDown(self) -> None:
        for jar in self.files.jars:
            jar.close()
        self.dir.cleanup()

    def test_sides_and_tops_come_from_the_model_chain(self) -> None:
        self.assertEqual(("minecraft:block/post_side", "minecraft:block/post_top"), self.files.faces("minecraft:post"))
        self.assertEqual(("minecraft:block/planks", "minecraft:block/planks"), self.files.faces("fence"))

    def test_a_state_picks_its_variant(self) -> None:
        self.assertEqual("minecraft:block/hot", self.files.faces("oven", heat="1")[0])
        with self.assertRaises(KeyError):
            self.files.faces("oven", heat="7")

    def test_our_own_blocks_come_from_this_repository(self) -> None:
        self.assertEqual(("neutron:block/honeyglass", "neutron:block/honeyglass_end"), self.files.faces("neutron:honeyglass"))
        self.assertTrue(self.files.read("assets/neutron/textures/block/honeyglass.png").startswith(b"\x89PNG"))

    def test_unknown_blocks_are_an_error(self) -> None:
        with self.assertRaises(FileNotFoundError):
            self.files.faces("create:no_such_block")
