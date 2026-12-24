"""Textures of 16 to 512 pixels a block (D-084): the tools take each of them, and the check refuses any other and a mix within a family."""
from __future__ import annotations

import json
import re
from pathlib import Path
import sys
import tempfile
import unittest
from unittest import mock
import zipfile

import numpy as np
from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import building_blocks as bb  # noqa: E402
import faction_blocks as fb  # noqa: E402
import generate_assets as gen  # noqa: E402
from ship_parts.block_models import Models  # noqa: E402
from ship_parts.game_textures import GameFiles  # noqa: E402

JAVA = [Path(__file__).resolve().parents[2] / folder / "src/main/java" for folder in ("mod", "common")]
TEXTURES = Path(__file__).resolve().parents[2] / "common/src/main/resources/assets/neutron/textures"


class TextureSizes(unittest.TestCase):
    def setUp(self) -> None:
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.textures = Path(folder.name) / "textures"
        (self.textures / "block").mkdir(parents=True)
        (self.textures / "item").mkdir()

    def errors(self, *pictures: tuple[str, int, int]) -> list[str]:
        for old in self.textures.rglob("*.png"):
            old.unlink()
        for name, wide, high in pictures:
            Image.new("RGBA", (wide, high)).save(self.textures / f"{name}.png")
        return gen.check_texture_sizes(self.textures)

    def test_our_own_textures_pass(self) -> None:
        self.assertEqual([], gen.check_texture_sizes(TEXTURES))

    def test_every_kind_of_texture_may_have_each_size(self) -> None:
        kinds = {"block/riveted_iron": (1, 1), "item/still_water_bucket": (1, 1), "block/faeglass_joined": (16, 16), "block/pearl": (16, 16), "block/still_water_plain": (8, 8 * 32), "block/quench_water": (8, 8 * 32), "block/forge_lava_lake": (16, 16 * 40)}
        for name, (across, down) in kinds.items():
            for size in fb.SIZES if across == 1 else fb.SIZES[:3]:
                with mock.patch.dict(fb.LARGE, {name: "a trial"}):
                    self.assertEqual([], [e for e in self.errors((name, size * across, size * down)) if "not for blocks and items" not in e], (name, size))

    def test_large_ones_need_a_reason_and_the_largest_is_not_for_blocks(self) -> None:
        for name in ("block/riveted_iron", "item/crown", "block/faeglass_joined"):
            across = 16 if name.endswith("_joined") else 1
            (found,) = self.errors((name, 128 * across, 128 * across))
            self.assertIn("need a reason", found)
            self.assertEqual([], self.errors((name, 64 * across, 64 * across)))
        (self.textures / "entity").mkdir()
        with mock.patch.dict(fb.LARGE, {"block/riveted_iron": "a trial", "block/test_repeat": "a trial", "item/crown": "a trial", "entity/gown": "one picture on a model"}):
            self.assertEqual([], self.errors(("block/riveted_iron", 256, 256), ("entity/gown", 512, 512)))
            for name in ("block/riveted_iron", "block/test_repeat", "item/crown"):   # whether a generator knows it or not
                (found,) = self.errors((name, 512, 512))
                self.assertIn("not for blocks and items", found)
        with mock.patch.dict(fb.LARGE, {"entity/gown": " "}):
            self.assertEqual(1, len(self.errors(("entity/gown", 512, 512))))

    def test_any_other_size_is_refused(self) -> None:
        for name, wide, high in (("block/riveted_iron", 8, 8), ("block/riveted_iron", 24, 24), ("block/riveted_iron", 48, 48), ("block/riveted_iron", 1024, 1024), ("block/riveted_iron", 32, 16), ("item/still_water_bucket", 20, 20),
                                 ("block/faeglass_joined", 128, 128), ("block/faeglass_joined", 384, 384), ("block/pearl", 256, 512), ("block/still_water_plain", 128, 128)):
            (found,) = self.errors((name, wide, high))
            self.assertIn(f"{name.partition('/')[2]}.png: {wide}x{high} pixels; it may have", found)

    def test_a_family_has_pixels_of_one_size(self) -> None:
        self.assertEqual([], self.errors(("block/red_canvas", 32, 32), ("block/red_canvas_seam", 32, 32), ("block/riveted_iron", 16, 16)))
        for one, other in (("block/red_canvas", ("block/red_canvas_seam", 32, 32)), ("block/faeglass", ("block/faeglass_joined", 512, 512)), ("block/crystal_blade_bud", ("block/crystal_blade_tip", 64, 64)),
                           ("block/hearth_window", ("block/lantern_side", 32, 32)), ("block/petal_glass_calm", ("block/petal_glass_vein_left_1_calm", 32, 32))):
            (found,) = self.errors((one, 16, 16), other)
            self.assertIn("one family have pixels of different size", found, one)

    def test_a_model_has_pixels_of_one_size(self) -> None:
        models = self.textures.parent / "models" / "block"
        models.mkdir(parents=True)
        pictures = [("block/bark", 64, 64), ("block/blossom", 32, 32)]
        plain = {"textures": {"wood": "neutron:block/bark", "petals": "neutron:block/blossom"}}
        parts = {"loader": "neoforge:composite", "children": {"trunk": {"textures": {"wood": "neutron:block/bark"}}, "crown": {"textures": {"petals": "neutron:block/blossom"}}}}
        for model in (plain, parts):
            (models / "tree.json").write_text(json.dumps(model))
            (found,) = self.errors(*pictures)
            self.assertIn("models/block/tree.json: one model has pixels of different size: bark 64, blossom 32", found)
            self.assertEqual([], self.errors(pictures[0], ("block/blossom", 64, 64)))
        # A plain color shows no pixels.
        (models / "tree.json").write_text(json.dumps({"textures": {"rim": "neutron:block/gold_plain", "wood": "neutron:block/bark"}}))
        self.assertEqual([], self.errors(pictures[0], ("block/gold_plain", 16, 16)))
        # Neither the particles nor a texture of the game itself count.
        (models / "tree.json").write_text(json.dumps({"textures": {"particle": "neutron:block/blossom", "wood": "neutron:block/bark", "soil": "minecraft:block/dirt"}}))
        self.assertEqual([], self.errors(*pictures))

    def test_a_mix_is_found_wherever_the_model_takes_its_textures_from(self) -> None:
        def write(**models: dict) -> None:
            for name, model in models.items():
                path = self.textures.parent / "models" / f"{name.replace('__', '/')}.json"
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(json.dumps(model))
        (self.textures / "block" / "detail").mkdir()
        pictures = [("block/detail/bark", 64, 64), ("block/leaf", 32, 32), ("item/hilt", 64, 64), ("item/blade", 32, 32)]
        bark, leaf = "neutron:block/detail/bark", "neutron:block/leaf"
        plain = {"block__stem": {"textures": {"wood": bark}}}
        cases = {
            "a folder below": {"block__tree": {"textures": {"wood": bark, "leaf": leaf}}},
            "two layers of an item": {"item__sword": {"parent": "minecraft:item/generated", "textures": {"layer0": "neutron:item/hilt", "layer1": "neutron:item/blade"}}},
            "a slot of its own beside one taken over": plain | {"block__tree": {"parent": "neutron:block/stem", "textures": {"leaf": leaf}}},
            "a slot that names another": {"block__tree": {"textures": {"wood": "#other", "other": bark, "leaf": leaf}}},
            "a part that stands on a model": plain | {"block__tree": {"loader": "neutron:picture", "textures": {"all": leaf}, "shape": {"parent": "neutron:block/stem"}}},
            "a slot that the parts fill": {"block__tree": {"textures": {"wood": bark, "leaf": leaf}, "children": {"a": {"textures": {"side": "#wood"}}}}},
        }
        for title, models in cases.items():
            with self.subTest(title):
                write(**models)
                self.assertEqual(1, len(found := self.errors(*pictures)), found)
                self.assertIn("one model has pixels of different size", found[0])
                for path in (self.textures.parent / "models").rglob("*.json"):
                    path.unlink()
        # A child that fills the slot anew shows nothing of the old one.
        write(**plain, block__tree={"parent": "neutron:block/stem", "textures": {"wood": leaf}})
        self.assertEqual([], self.errors(*pictures))
        # Two models that make up one block.
        write(block__tree={"textures": {"leaf": leaf}})
        states = self.textures.parent / "blockstates"
        states.mkdir()
        (states / "tree.json").write_text(json.dumps({"multipart": [{"apply": {"model": "neutron:block/stem"}}, {"apply": {"model": "neutron:block/tree"}}]}))
        (found,) = self.errors(*pictures)
        self.assertIn("blockstates/tree.json: one block has pixels of different size", found)

    def test_what_the_games_code_draws_together_has_pixels_of_one_size(self) -> None:
        wing = next(group for group in bb.DRAWN_TOGETHER if "dusk_rib" in group)
        for changed in ("gold_trim", "dusk_rib"):
            found = self.errors(*((f"block/{name}", *(2 * [32 if name == changed else 16])) for name in wing))
            self.assertTrue(any("puts on one thing" in e for e in found), (changed, found))
        self.assertEqual([], self.errors(*((f"block/{name}", 32, 32) for name in wing)))

    def test_the_list_of_things_drawn_together_is_that_of_the_java_files(self) -> None:
        groups = [set(group) for group in bb.DRAWN_TOGETHER]
        seen = 0
        for java in sorted(path for folder in JAVA for path in folder.rglob("*.java")):
            text = java.read_text(encoding="utf-8")
            used = set(re.findall(r'\btexture\("(\w+)"\)', text)) | {name.lower() for name in re.findall(r"\bsprite\([^;]*?BuildingBlocks\.(\w+)\.get\(\)", text)}
            if used:
                seen += 1
                self.assertTrue(any(used <= group for group in groups), f"{java.name} draws {sorted(used)}: enter them in DRAWN_TOGETHER of building_blocks.py")
        self.assertEqual(2, seen, "the wing and the armour plates")

    def test_an_enlarged_tile_looks_the_same(self) -> None:
        tile = fb.riveted_iron()
        for size in fb.SIZES:
            large = tile.enlarged(size)
            self.assertEqual(size, large.size)
            want = np.asarray(gen.tile_image(tile)).repeat(size // 16, 0).repeat(size // 16, 1)
            self.assertTrue(np.array_equal(want, np.asarray(gen.tile_image(large))))
        for bad in (8, 24, 1024):
            with self.assertRaises(ValueError):
                tile.enlarged(bad)

    def test_sheets_of_joined_tiles_take_each_size_but_no_mix(self) -> None:
        tiles = [fb.faeglass(k) for k in range(256)]
        for size in fb.SIZES[:3]:
            sheet = gen.sheet_image([t.enlarged(size) for t in tiles])
            self.assertEqual((16 * size, 16 * size), sheet.size)
            for k in (0, 17, 255):
                left, top = k % 16 * size, k // 16 * size
                self.assertEqual(gen.tile_image(tiles[k].enlarged(size)).tobytes(), sheet.crop((left, top, left + size, top + size)).tobytes())
        with self.assertRaisesRegex(ValueError, "cannot share a sheet"):
            gen.sheet_image([tiles[0], *(t.enlarged(32) for t in tiles[1:])])

    def test_an_edge_runs_round_a_tile_of_any_size(self) -> None:
        for size in fb.SIZES:
            last = size - 1
            self.assertEqual([(0, "left"), (0, "right"), (0, "down"), (size, "")], [fb._edge(0, 0, size // 2, size), fb._edge(0, last, size // 2, size), fb._edge(0, size // 2, last, size), fb._edge(255, 0, 0, size)])

    def test_the_tile_sheet_is_the_same_for_a_larger_picture(self) -> None:
        def drawn(size: int) -> bytes:
            out = self.textures / "tiles.png"
            with mock.patch.object(fb, "TILES", {"one": {"riveted_iron": lambda: fb.riveted_iron().enlarged(size)}}):
                gen.write_tiling_sheet(out)
            return Image.open(out).tobytes()
        self.assertEqual(1, len({drawn(size) for size in (16, 32, 64)}))

    def test_a_placed_block_is_drawn_with_its_own_pixels(self) -> None:
        for size in fb.SIZES:
            jar = self.textures / f"{size}.jar"
            picture = self.textures / "crate.png"
            Image.new("RGBA", (size, 3 * size), (90, 60, 30, 255)).save(picture)   # three pictures of a loop, of which the first counts
            with zipfile.ZipFile(jar, "w") as z:
                z.writestr("assets/minecraft/blockstates/crate.json", json.dumps({"variants": {"": {"model": "block/crate"}}}))
                z.writestr("assets/minecraft/models/block/crate.json", json.dumps({"textures": {"all": "block/crate"}, "elements": [{"from": [0, 0, 0], "to": [16, 16, 16], "faces": {"up": {"texture": "#all"}}}]}))
                z.write(picture, "assets/minecraft/textures/block/crate.png")
            models = Models(GameFiles([jar]))
            self.assertEqual((size, size, 4), models.pixels("minecraft:block/crate").shape)
            ((_, uv),) = models.draw({(0, 0, 0): "minecraft:crate"}).values()
            self.assertEqual((0.0, 1.0), (uv.min(), uv.max()))


if __name__ == "__main__":
    unittest.main()
