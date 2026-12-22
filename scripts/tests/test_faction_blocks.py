"""Building-block tiles: they keep the ships' colors, stay as calm as vanilla and join without a seam."""
from __future__ import annotations

from pathlib import Path
import subprocess
import sys
import unittest

SCRIPTS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(SCRIPTS))

import faction_blocks as fb  # noqa: E402

TEXTURES = SCRIPTS.parent / "mod/src/main/resources/assets/neutron/textures/block"
# Tiles made of one material, and the ship color each must average.
PLAIN = {"riveted_bronze": "bronze", "bronze_trim": "bronze_dark", "riveted_iron": "iron", "roof_slate": "slate", "white_ceramic": "ceramic", "pale_gold_trim": "pale_gold",
         "dusk_rib": "dusk", "crystal_panel": "sapphire", "crystal_panel_off": "sapphire_off", "soot_brick": "soot", "deck_plate": "deck", "rail_deck": "deck"}


def light(p: tuple[int, ...]) -> float:
    """CIE lightness, 0 to 100."""
    y = sum(w * (c / 255) ** 2.2 for w, c in zip((0.2126, 0.7152, 0.0722), p))
    return 116 * y ** (1 / 3) - 16 if y > 0.0089 else 903.3 * y


class FactionBlockTiles(unittest.TestCase):
    def setUp(self) -> None:
        self.tiles = fb.all_tiles()

    def test_every_tile_is_16_by_16_and_uses_only_its_own_inks(self) -> None:
        for name, t in self.tiles.items():
            with self.subTest(name):
                self.assertEqual([16] * 16, [len(r) for r in t.rows])
                self.assertLessEqual(set("".join(t.rows)), set(t.inks))
                self.assertLessEqual(set(t.glow), set(t.inks))

    def test_material_tiles_average_the_ship_color(self) -> None:
        for name, base in PLAIN.items():
            px = [p for row in self.tiles[name].pixels() for p in row]
            for c in range(3):
                self.assertAlmostEqual(sum(p[c] for p in px) / 256 / 255, fb.BASE[base][c], delta=0.01, msg=name)

    def test_contrast_and_color_count_stay_within_vanilla_range(self) -> None:
        for name, base in PLAIN.items():
            px = [p for row in self.tiles[name].pixels() for p in row]
            values = [light(p) for p in px]
            mean = sum(values) / 256
            spread = (sum((v - mean) ** 2 for v in values) / 256) ** 0.5
            with self.subTest(name):  # quartz spreads 2, deepslate bricks 10
                self.assertTrue(1.5 <= spread <= 11, spread)
                self.assertLessEqual(len(set(px)), 9)

    def test_cracks_join_on_every_side(self) -> None:
        rows = fb.ember_plate(2).rows
        hot = lambda line: {i for i, k in enumerate(line) if k in "st"}
        touching = lambda a, b: all(any(abs(i - j) <= 1 for j in b) for i in a)
        for one, other in ((rows[0], rows[-1]), ([r[0] for r in rows], [r[-1] for r in rows])):
            self.assertTrue(hot(one) and touching(hot(one), hot(other)) and touching(hot(other), hot(one)))

    def test_committed_textures_match_the_drawings(self) -> None:
        try:
            from PIL import Image
        except ImportError:
            self.skipTest("Pillow is not installed")
        for name, t in self.tiles.items():
            with Image.open(TEXTURES / f"{name}.png") as im:
                rgba = im.convert("RGBA")
                got = [[rgba.getpixel((x, y)) for x in range(16)] for y in range(16)]
            self.assertEqual(t.pixels(), got, f"{name}: run `just assets-gen`")


class AssetGenerator(unittest.TestCase):
    def test_generating_keeps_names_it_does_not_own(self) -> None:
        import json
        import tempfile
        try:
            import PIL  # noqa: F401
        except ImportError:
            self.skipTest("Pillow is not installed")
        with tempfile.TemporaryDirectory() as td:
            lang = Path(td) / "mod/src/main/resources/assets/neutron/lang/en_us.json"
            lang.parent.mkdir(parents=True)
            lang.write_text(json.dumps({"subtitles.neutron.test": "A sound"}), encoding="utf-8")
            subprocess.run([sys.executable, str(SCRIPTS / "generate_assets.py"), "--write", "--root", td], check=True, capture_output=True)
            names = json.loads(lang.read_text(encoding="utf-8"))
            self.assertEqual("A sound", names["subtitles.neutron.test"])
            self.assertIn("itemGroup.neutron", names)


if __name__ == "__main__":
    unittest.main()
