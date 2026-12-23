"""Textures of 16 to 512 pixels a block (D-084): the tools take each of them, and the check refuses any other and a mix within a family."""
from __future__ import annotations

import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest import mock
import zipfile

import numpy as np
from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import faction_blocks as fb  # noqa: E402
import generate_assets as gen  # noqa: E402
from ship_parts.block_models import Models  # noqa: E402
from ship_parts.game_textures import GameFiles  # noqa: E402

TEXTURES = Path(__file__).resolve().parents[2] / "mod/src/main/resources/assets/neutron/textures"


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
                with mock.patch.dict(fb.LARGE, {name.partition("/")[2]: "a trial"}):
                    self.assertEqual([], [e for e in self.errors((name, size * across, size * down)) if "not for blocks that repeat" not in e], (name, size))

    def test_large_ones_need_a_reason_and_the_largest_is_not_for_blocks(self) -> None:
        for name in ("block/riveted_iron", "item/crown", "block/faeglass_joined"):
            across = 16 if name.endswith("_joined") else 1
            (found,) = self.errors((name, 128 * across, 128 * across))
            self.assertIn("need a reason", found)
            self.assertEqual([], self.errors((name, 64 * across, 64 * across)))
        reasons = {"riveted_iron": "a trial", "queens_gown": "one picture on her model"}
        with mock.patch.dict(fb.LARGE, reasons):
            self.assertEqual([], self.errors(("block/riveted_iron", 256, 256), ("block/queens_gown", 512, 512)))
            (found,) = self.errors(("block/riveted_iron", 512, 512))
            self.assertIn("not for blocks that repeat", found)
        with mock.patch.dict(fb.LARGE, {"queens_gown": " "}):
            self.assertEqual(1, len(self.errors(("block/queens_gown", 512, 512))))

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
