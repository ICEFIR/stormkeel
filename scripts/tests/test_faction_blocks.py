"""Building-block tiles: they keep the ships' colors, stay as calm as vanilla and join without a seam."""
from __future__ import annotations

import ast
import json
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest import mock

SCRIPTS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(SCRIPTS))

import building_blocks as bb  # noqa: E402
import faction_blocks as fb  # noqa: E402
import generate_assets as gen  # noqa: E402
from ship_parts import fae_queen_bow_line, fae_queen_tiles, fae_queen_wing_skin, fae_queen_quad_guns as quad_guns  # noqa: E402
from ship_parts.game_textures import GameFiles  # noqa: E402
from ship_parts.block_grid import written  # noqa: E402
from ship_parts.surface_blocks import HOLD, ILORA, KOLDRUN, NOT_BLOCKS, SCENERY, SURFACES  # noqa: E402

TEXTURES = SCRIPTS.parent / "mod/src/main/resources/assets/neutron/textures/block"
# Tiles made of one material, and the ship color each must average.
PLAIN = {"umber_bronze": "umber_bronze", "riveted_umber_bronze": "umber_bronze", "blackened_iron": "black_iron", "blackened_iron_slab": "black_iron", "aged_bronze": "bronze_aged", "aged_bronze_slab": "bronze_aged", "riveted_bronze": "bronze", "bronze_trim": "bronze_dark", "riveted_iron": "warm_iron", "holdstone": "holdstone", "holdstone_bricks": "holdstone", "holdstone_pillar": "holdstone", "white_ceramic": "ceramic", "gold_trim": "court_gold",
         "dusk_rib": "dusk", "dusk_plate": "dusk_dark", "vermilion_lacquer": "vermilion", "crystal_panel": "sapphire", "crystal_panel_off": "sapphire_off", "crystal_panel_amber": "crystal_amber", "crystal_panel_gold": "crystal_gold", "brass_plate": "brass", "red_canvas": "canvas", "crimson_canvas": "crimson", "teal_canvas": "teal", "ochre_canvas": "ochre", "cream_plaster": "cream", "oxblood_panel": "oxblood"}


def light(p: tuple[int, ...]) -> float:
    """CIE lightness, 0 to 100."""
    y = sum(w * (c / 255) ** 2.2 for w, c in zip((0.2126, 0.7152, 0.0722), p))
    return 116 * y ** (1 / 3) - 16 if y > 0.0089 else 903.3 * y


def palette_keys(path: Path) -> set[str]:
    """Material keys a palette file defines, read from its source because the file itself needs Blender."""
    named = {"TILES", "LIGHTS", "SHIP_TILES", "SHIP_LIGHTS", "SKYBATTLE_TEXTURE_MAP"}
    dicts: list[ast.AST] = []
    for node in ast.walk(ast.parse(path.read_text(encoding="utf-8"))):
        if isinstance(node, (ast.Assign, ast.AnnAssign)):
            target = node.targets[0] if isinstance(node, ast.Assign) else node.target
            if isinstance(target, ast.Name) and target.id in named and node.value:
                dicts.append(node.value)
        elif isinstance(node, ast.FunctionDef) and node.name.startswith("make_") and node.name.endswith("_palette"):
            dicts += [n.value for n in ast.walk(node) if isinstance(n, ast.Return) and n.value]
            dicts += [n.value for n in node.body if isinstance(n, ast.Assign) and getattr(n.targets[0], "id", "") == "spec"]
    return {k.value for d in dicts for n in ast.walk(d) if isinstance(n, ast.Dict) for k in n.keys if isinstance(k, ast.Constant) and isinstance(k.value, str)}


class FactionBlockTiles(unittest.TestCase):
    def setUp(self) -> None:
        self.tiles = fb.shipped_tiles()

    def test_every_tile_is_a_square_of_an_allowed_size_and_uses_only_its_own_inks(self) -> None:
        for name, t in self.tiles.items():
            with self.subTest(name):
                self.assertIn(t.size, fb.SIZES)
                self.assertEqual([t.size] * t.size, [len(r) for r in t.rows])
                self.assertLessEqual(set("".join(t.rows)), set(t.inks))

    def test_material_tiles_average_the_ship_color(self) -> None:
        for name, base in PLAIN.items():
            px = [p for row in self.tiles[name].pixels() for p in row]
            for c in range(3):
                self.assertAlmostEqual(sum(p[c] for p in px) / len(px) / 255, fb.BASE[base][c], delta=0.01, msg=name)

    def test_contrast_and_color_count_stay_within_vanilla_range(self) -> None:
        for name, base in PLAIN.items():
            px = [p for row in self.tiles[name].pixels() for p in row]
            values = [light(p) for p in px]
            mean = sum(values) / len(px)
            spread = (sum((v - mean) ** 2 for v in values) / len(px)) ** 0.5
            with self.subTest(name):  # quartz spreads 2, deepslate bricks 10
                self.assertTrue(1.5 <= spread <= 11, spread)
                self.assertLessEqual(len(set(px)), 9 * self.tiles[name].size // 16)   # a bevel in twice the pixels has twice the steps

    def test_cracks_join_on_every_side(self) -> None:
        rows = fb.ember_plate(2).rows
        hot = lambda line: {i for i, k in enumerate(line) if k in "st"}
        touching = lambda a, b: all(any(abs(i - j) <= 1 for j in b) for i in a)
        for one, other in ((rows[0], rows[-1]), ([r[0] for r in rows], [r[-1] for r in rows])):
            self.assertTrue(hot(one) and touching(hot(one), hot(other)) and touching(hot(other), hot(one)))

    def test_the_seam_runs_on_from_block_to_block(self) -> None:
        self.assertEqual(["t" * 16, "s" * 16], fb.ember_seam().rows[13:15])

    def test_the_three_golden_metals_stay_apart(self) -> None:
        """Bronze, brass and gold are told apart by lightness, each step wider than the contrast within a tile."""
        bronze, brass, gold = (light(tuple(255 * c for c in fb.BASE[k])) for k in ("bronze", "brass", "court_gold"))
        self.assertTrue(brass - bronze > 15 and gold - brass > 12, (bronze, brass, gold))

    def test_dark_bronze_is_redder_than_polished_and_lighter_than_iron(self) -> None:
        polished, dark, iron = (fb.BASE[k] for k in ("bronze", "bronze_dark", "warm_iron"))
        self.assertGreater(dark[0] / dark[1], 1.15 * polished[0] / polished[1])
        self.assertLess(light(tuple(255 * c for c in iron)) + 5, light(tuple(255 * c for c in dark)))

    def test_a_vein_runs_on_from_block_to_block(self) -> None:
        """Pieces of a V, foot first: each stroke leaves its block where the next one takes it up."""
        ink = lambda vein, row, shift=0: {16 * shift + x for x, k in enumerate(fb.petal_glass_vein(vein, "calm").rows[row]) if k == "z"}
        for one, other, shift in (("point_down", "arms_down", 0), *((f"{s}_{k}", f"{s}_{k + 1}", 0) for s in ("left", "right") for k in (1, 2, 3)), ("left_4", "left_1", -1), ("right_4", "right_1", 1), ("arms_up", "point_up", 0)):
            head, foot = ink(one, 0), ink(other, 15, shift)
            self.assertLessEqual(min(abs(a - b) for a in head for b in foot), 1, (one, other))
        self.assertEqual(set(fb.VEINS), set(bb.VEINS))

    def test_a_canvas_seam_looks_the_same_from_either_side(self) -> None:
        band = fb.red_canvas(True).rows[6:10]
        self.assertEqual(band, band[::-1])
        self.assertEqual(band, [row[::-1] for row in band])

    def test_two_crystal_halves_across_a_border_show_one_whole_stone(self) -> None:
        for lit, whole in ((True, fb.crystal_panel()), (False, fb.crystal_panel_off())):
            half = fb.crystal_panel_half(lit)
            self.assertEqual(whole.rows, [row[8:] + row[:8] for row in half.rows])

    def test_signs_keep_clear_of_the_edge_and_inlays_have_a_seam(self) -> None:
        self.assertEqual(tuple(fb.RUNES), bb.RUNES)
        for sign, drawn in fb.RUNES.items():
            rows = fb.rune_plate(sign).rows
            self.assertEqual({(x // 2 - 1, y // 2 - 1) for y in range(16) for x in range(16) if rows[y][x] == "z"}, {(x, y) for y in range(6) for x in range(6) if drawn[y][x] == "#"}, sign)
        for glow in ("dark", "dull", "lit"):
            px = fb.rune_inlay(glow).pixels()
            seam = [light(px[y][x]) for y in range(16) for x in range(16) if 0 in (x, y) or 15 in (x, y)]
            self.assertLess(max(seam), min(light(px[y][x]) for y in range(1, 15) for x in range(1, 15)), glow)

    def test_an_ember_line_shows_no_block_edge(self) -> None:
        """Across the edge the grain changes no more than it does inside a block."""
        dark = [light(p) for row in fb.ember_line("dark").pixels() for p in row]
        self.assertLess(sum(dark) / 256, 0.6 * light(tuple(255 * c for c in fb.BASE["warm_iron"])))
        self.assertGreater(min(dark), 5)   # cold slag, not a hole in the wall
        px = fb.ember_line("lit").pixels()
        steps = lambda pairs: sum(p != q for p, q in pairs)
        across = [steps((px[y][x], px[y][(x + 1) % 16]) for y in range(16)) for x in range(16)]
        down = [steps((px[y][x], px[(y + 1) % 16][x]) for x in range(16)) for y in range(16)]
        self.assertTrue(across[15] <= max(across[:15]) and down[15] <= max(down[:15]), (across, down))
        self.assertLess(max(light(p) for r in px for p in r) - min(light(p) for r in px for p in r), 5)

    def test_a_plate_turns_its_front_and_head_as_its_state_says(self) -> None:
        from ship_parts.game_textures import SIDES, _turned
        for name, (x, y) in bb.ORIENTATIONS.items():
            front, head = name.split("_")
            self.assertEqual((SIDES[front][0], SIDES[head][0]), (_turned((0, 0, -1), x % 360, y % 360), _turned((0, 1, 0), x % 360, y % 360)), name)

    def test_a_blade_is_white_at_its_root_and_grows_deeper_and_clearer_without_a_joint(self) -> None:
        rows = [row for part in ("foot", "shaft", "shaft", "shoulder", "tip") for row in reversed(fb.crystal_blade(part).pixels())]   # from the lowest up
        self.assertGreater(min(rows[3][8][:3]), 200)
        for low, high in zip(rows, rows[1:]):
            for a, b in zip(low, high):
                self.assertTrue(all(q <= p for p, q in zip(a, b)), "never brighter or thicker further up")
                self.assertLess(max(p - q for p, q in zip(a[:3], b[:3])), 90, "no hard edge")
        self.assertEqual(rows[16:32], rows[32:48])
        self.assertLess(sum(rows[-1][8][:3]), sum(rows[24][8][:3]) * 0.75)

    def test_window_rings_run_on_and_the_middle_is_clear(self) -> None:
        both = fb.crystal_window(0b1010).rows
        self.assertTrue(all(len(set(row)) == 1 for row in both))
        self.assertEqual({"n"}, set("".join(fb.crystal_window(255).rows)))

    def test_joined_tiles_draw_one_plate_of_any_outline(self) -> None:
        """An L of blocks: one alone looks as before, the edge around all of them has no gap, and far inside every block shows the same middle."""
        shape = {(x, y) for x in range(4) for y in range(5)} - {(x, y) for x in (2, 3) for y in (0, 1)}
        near = [(0, -1), (1, 0), (0, 1), (-1, 0), (1, -1), (1, 1), (-1, 1), (-1, -1)]
        mask = {(x, y): sum(1 << i for i, (dx, dy) in enumerate(near) if (x + dx, y + dy) in shape) for x, y in shape}
        mask = {p: k & 15 | sum(corner for corner, sides in ((16, 3), (32, 6), (64, 12), (128, 9)) if k & corner and k & sides == sides) for p, k in mask.items()}   # as the client counts: a corner only between two joined sides
        larger = lambda draw: lambda k: (tile := draw(k)).enlarged(2 * tile.size)
        drawn = [(n, d, self.tiles.get(n)) for n, d in fb.JOINED.items() if n != "lantern_side"]   # that one has a test of its own
        drawn += [(n, larger(fb.JOINED[n]), larger(lambda k, n=n: self.tiles[n])(0)) for n in ("faeglass", "bronze_trim")]   # and in twice as many pixels
        for name, draw, alone in drawn:
            if name.endswith("_hoop"):
                continue    # a ring has no corners: round the barrel it never ends, so only its two rims are drawn
            with self.subTest(name, size=draw(0).size):
                if alone and not name.endswith("_window") and not name.startswith("petal"):   # these are framed when alone too
                    self.assertEqual(draw(0).pixels(), alone.pixels())
                middle = draw(255).pixels()
                n = len(middle)
                wall = {(n * x + i, n * y + j): ink for (x, y), k in mask.items() for j, row in enumerate(draw(k).pixels()) for i, ink in enumerate(row)}
                rim = {p for p in wall if any((p[0] + dx, p[1] + dy) not in wall for dx, dy in near)}
                same = [p for p in rim if wall[p] == middle[p[1] % n][p[0] % n]]
                if name == "amberglass_pane":   # the one without a frame: only its streak in the corner differs from the middle
                    self.assertGreater(len(same), 0.8 * len(rim))
                else:
                    self.assertTrue(not same or name.endswith("_glow") or name in ("hearth_window", "brass_window") and len(same) < len(rim) / 2, f"the edge has a gap at {same[:3]}")
                self.assertEqual([], [p for p in wall if self._depth(p, wall, near) > 13 * n // 16 and wall[p] != middle[p[1] % n][p[0] % n]][:3], "a mark lies far inside")

    @staticmethod
    def _depth(p: tuple[int, int], wall: dict[tuple[int, int], object], near: list[tuple[int, int]]) -> int:
        return next(d for d in range(1, 99) if any((p[0] + d * dx, p[1] + d * dy) not in wall for dx, dy in near)) - 1

    def test_committed_textures_match_the_drawings(self) -> None:
        try:
            from PIL import Image
        except ImportError:
            self.skipTest("Pillow is not installed")
        for name, t in fb.shipped_tiles().items():
            with Image.open(TEXTURES / f"{name}.png") as im:
                rgba = im.convert("RGBA")
                got = [[rgba.getpixel((x, y)) for x in range(im.width)] for y in range(im.height)]
            self.assertEqual(t.pixels(), got, f"{name}: run `just assets-gen`")
        for name, sheet in fb.joined_sheets().items():
            with Image.open(TEXTURES / f"{name}.png") as im:
                self.assertEqual(gen.sheet_image(sheet).tobytes(), im.convert("RGBA").tobytes(), f"{name}: run `just assets-gen`")


    def test_wide_pictures_match_their_drawing_and_repeat_without_a_seam(self) -> None:
        import numpy as np
        from PIL import Image
        self.assertEqual(set(gen.WIDE), set(gen.wide_pictures()))
        for name, want in gen.wide_pictures().items():
            with Image.open(TEXTURES / f"{name}.png") as im:
                self.assertTrue(np.array_equal(want, np.array(im.convert("RGB"))), f"{name}: run `just assets-gen`")
            p = want.astype(float)
            step = lambda a, b: abs(a - b).mean()
            for q in (p, p.swapaxes(0, 1)):   # over the end of the picture it changes no more than between two blocks inside
                inside = [step(q[k], q[k - 1]) for k in range(len(q) // gen.WIDE[name], len(q), len(q) // gen.WIDE[name])]
                self.assertLess(step(q[0], q[-1]), 1.2 * max(inside), name)

    def test_committed_lava_matches_the_drawing(self) -> None:
        """Three moments of each loop; the lake and its rim run in step, so that they line up."""
        from PIL import Image
        from ship_parts import forge_lava
        for name, (sheet, frames) in gen.LAVA.items():
            with Image.open(TEXTURES / f"{name}.png") as im:
                self.assertEqual(gen.lava_size(name), im.size)
                picture = im.convert("RGB")
            for i in sorted({0, frames // 3, frames - 1}):
                want = forge_lava.SHADES[gen.lava_frame(sheet, i / frames, gen.HOTTER.get(name, 0))]
                high = len(want)
                self.assertEqual(want.tobytes(), picture.crop((0, high * i, picture.width, high * (i + 1))).tobytes(), f"{name}, frame {i}: run `just assets-gen`")
        loops = {json.loads((TEXTURES / f"forge_lava_{k}.png.mcmeta").read_text(encoding="utf-8"))["animation"]["frametime"] * gen.LAVA[f"forge_lava_{k}"][1] for k in ("lake", "rim")}
        self.assertEqual({160}, loops)

    def test_committed_water_matches_the_drawing_and_runs_on_without_a_jump(self) -> None:
        import importlib
        import numpy as np
        from PIL import Image
        for name, (module, kind) in gen.WATER.items():
            water = importlib.import_module(module)
            strip = water.strip(kind)
            with Image.open(TEXTURES / f"{name}.png") as im:
                self.assertEqual(gen.water_size(name), im.size)
                self.assertTrue(np.array_equal(water.SHADES[strip], np.array(im.convert("RGB"))), f"{name}: run `just assets-gen`")
            frames = water.SHADES[strip].astype(float).reshape(water.FRAMES, water.SIZE, water.SIZE, 3)
            steps = [abs(frames[i] - frames[i - 1]).mean() for i in range(water.FRAMES)]
            self.assertLess(steps[0], 1.2 * max(steps[1:]), name)   # from the last picture to the first


class CommittedScenes(unittest.TestCase):
    def test_no_scene_holds_images_of_other_games(self) -> None:
        """Goes by image names that start with `minecraft:` or `create:`; a file Git LFS has not fetched is passed over."""
        for name in subprocess.run(["git", "ls-files", "*.blend"], cwd=SCRIPTS.parent, capture_output=True, text=True, check=True).stdout.splitlines():
            raw = (SCRIPTS.parent / name).read_bytes()
            if raw.startswith(b"\x28\xb5\x2f\xfd") and shutil.which("zstd"):
                raw = subprocess.run(["zstd", "-dc"], input=raw, capture_output=True, check=True).stdout
            self.assertFalse(b"IMminecraft:" in raw or b"IMcreate:" in raw, name)


class BuildingBlocks(unittest.TestCase):
    RESOURCES = SCRIPTS.parent / "mod/src/main/resources"

    def test_ladders_are_closed_towards_the_wall(self) -> None:
        """They may hang on glass, through which one sees their ends."""
        for name, ends in (("dark_iron_ladder", 4), ("pearl_ladder", 8)):
            model = bb.SHAPES["block"](next(m for m in bb.BLOCKS if m.id == name))[1][name]
            feet = [part for part in model["elements"] if part["to"][2] == 16]
            self.assertEqual(ends, len(feet))
            for foot in feet:
                self.assertEqual("south", foot["faces"]["south"]["cullface"])

    def test_committed_files_match_the_catalogue(self) -> None:
        self.assertEqual([], gen.check_building_blocks(SCRIPTS.parent))

    def test_shapes_cost_and_give_what_vanilla_players_expect(self) -> None:
        made = bb.recipes()
        for shape, cells, count, cut in (("stairs", 6, 4, 1), ("slab", 3, 6, 2), ("upright_slab", 3, 6, 2), ("steep_slope", 4, 8, 2), ("shallow_slope", 4, 8, 2), ("slope", 3, 6, 2), ("wedge", 3, 6, 2), ("wall", 6, 6, 1), ("pane", 6, 16, 0), ("panel", 6, 16, 0), ("trapdoor", 4, 4, 1)):
            for m in (m for m in bb.BLOCKS if shape in m.shapes):
                r = made[f"neutron:{bb.block_id(m, shape)}"]
                self.assertEqual((cells, count), (r["grid"].count(bb.full_block(m)), r["count"]), r)
                self.assertEqual(cut, made.get(f"neutron:{bb.block_id(m, shape)}_from_stonecutting", {"count": 0})["count"])

    def test_slopes_are_closed_solids_of_the_right_size(self) -> None:
        """Every edge is walked once each way, so no face is missing or inside out, and the volume is that of the outline."""
        for (shape, half), volume in {("steep_slope", "lower"): 0.75, ("steep_slope", "upper"): 0.25, ("shallow_slope", "lower"): 0.25, ("shallow_slope", "upper"): 0.75, ("slope", "bottom"): 0.5, ("slope", "top"): 0.5, ("wedge", "full"): 0.5, ("wedge", "lower"): 0.25, ("wedge", "upper"): 0.25}.items():
            with self.subTest(shape=shape, half=half):
                points: list[tuple[float, ...]] = []
                edges: dict[tuple[tuple[float, ...], tuple[float, ...]], int] = {}
                size = 0.0
                for line in (bb.wedge_mesh(half) if shape == "wedge" else bb.slope_mesh(shape, half, False)).splitlines():
                    kind, _, rest = line.partition(" ")
                    if kind == "v":
                        points.append(tuple(map(float, rest.split())))
                    elif kind == "f":
                        face = [points[int(c.split("/")[0]) - 1] for c in rest.split()]
                        for a, b in zip(face, face[1:] + face[:1]):
                            edges[a, b] = edges.get((a, b), 0) + 1
                        for b, c in zip(face[1:], face[2:]):
                            a = face[0]
                            size += (a[0] * (b[1] * c[2] - b[2] * c[1]) - a[1] * (b[0] * c[2] - b[2] * c[0]) + a[2] * (b[0] * c[1] - b[1] * c[0])) / 6
                self.assertAlmostEqual(volume, size)
                self.assertTrue(all(n == 1 and edges.get((b, a)) == 1 for (a, b), n in edges.items()))

    def test_clock_faces_have_four_corners_each_and_stay_in_their_space(self) -> None:
        """The game draws only four corners of a face, and a hand must point where its state says."""
        for size, (wide, _) in bb.CLOCKS.items():
            for hour, quarter in ((None, None), (0, None), (3, None), (None, 1), (10, 3)):
                points = []
                for line in bb.clock_mesh(size, hour, quarter, face=hour is None and quarter is None).splitlines():
                    kind, _, rest = line.partition(" ")
                    if kind == "v":
                        points.append(tuple(map(float, rest.split())))
                    elif kind == "f":
                        self.assertEqual(4, len(rest.split()))
                self.assertTrue(all(abs(x - 0.5) <= wide + 1e-4 and abs(y - 0.5) <= wide + 1e-4 and 0.5 < z <= 1 for x, y, z in points))
                if (hour, quarter) == (0, None):
                    self.assertGreater(max(y for _, y, _ in points) - 0.5, 0.4 * wide)
                if (hour, quarter) in ((3, None), (None, 1)):   # three o'clock is on the right of a viewer, who looks south: the west
                    self.assertGreater(0.5 - min(x for x, _, _ in points), 0.4 * wide)
                    self.assertLess(max(x for x, _, _ in points) - 0.5, 0.2 * wide)

    def test_the_nine_parts_of_the_great_clock_make_the_whole(self) -> None:
        def flat(text: str) -> dict[str, float]:
            """Area of the faces that look at the viewer, by material; every corner must lie in its space."""
            points: list[tuple[float, ...]] = []
            out: dict[str, float] = {}
            name = ""
            for line in text.splitlines():
                kind, _, rest = line.partition(" ")
                if kind == "v":
                    points.append(tuple(map(float, rest.split())))
                elif kind == "usemtl":
                    name = rest
                elif kind == "f":
                    p = [points[int(c.split("/")[0]) - 1] for c in rest.split()]
                    self.assertEqual(4, len(p))
                    area = sum(a[0] * b[1] - b[0] * a[1] for a, b in zip(p, p[1:] + p[:1])) / 2
                    if area < 0:
                        out[name] = out.get(name, 0) - area
            self.assertTrue(all(-1e-4 <= c <= 1 + 1e-4 for p in points for c in p) or not split)
            return out

        for given in ({}, *({"hour": k, "face": False} for k in range(12)), *({"quarter": k, "face": False} for k in range(4))):
            with self.subTest(**given):
                split = False
                whole = flat(bb.clock_mesh("great_clock", **given))
                split = True
                parts = [flat(bb.clock_mesh("great_clock", **given, part=p)) for p in range(9)]
                for name, area in whole.items():
                    self.assertAlmostEqual(area, sum(p.get(name, 0) for p in parts), 3)
                    self.assertGreater(area, 0)

    def test_fittings_are_closed_solids_within_their_block(self) -> None:
        """Every edge of every solid is walked once each way, so no face is missing or inside out."""
        for name, parts in bb.block_meshes.FITTINGS.items():
            low = bb.block_meshes.DIP if name in bb.block_meshes.ROUND else 0   # they go down into the water
            for part, mesh in parts.items():
                for i, solid in enumerate(mesh.solids):
                    with self.subTest(name, part=part, solid=i):
                        edges: dict[tuple, int] = {}
                        size = 0.0
                        for face in solid:
                            for a, b in zip(face.corners, face.corners[1:] + face.corners[:1]):
                                edges[a, b] = edges.get((a, b), 0) + 1
                            a = face.corners[0]
                            for b, c in zip(face.corners[1:], face.corners[2:]):
                                size += a[0] * (b[1] * c[2] - b[2] * c[1]) - a[1] * (b[0] * c[2] - b[2] * c[0]) + a[2] * (b[0] * c[1] - b[1] * c[0])
                        self.assertTrue(all(n == 1 and edges.get((b, a)) == 1 for (a, b), n in edges.items()))
                        self.assertGreater(size, 0)
                        self.assertTrue(all(-8 <= x <= 8 and low <= y <= 16 and -8 <= z <= 8 for face in solid for x, y, z in face.corners))

    def test_the_gun_shell_is_light_along_every_outer_edge(self) -> None:
        """The last column of its textures is the light one, so on each side face it must lie where the face ends away from the axis; and four quarters are one round body."""
        import gun_shell
        axis = {"east": 2, "west": 2, "north": 0, "south": 0}   # along which coordinate the columns run, and from where
        for part in gun_shell.LAYERS:
            for corner, signs in enumerate(gun_shell.CORNERS):
                sign = {0: signs[0], 2: signs[1]}
                for e in gun_shell.quarter(part, corner)["elements"]:
                    for side, face in e["faces"].items():
                        self.assertTrue(all(0 <= c <= 16 for c in face["uv"]), (part, corner, side, face))
                        if side in axis and "cullface" not in face:
                            k = axis[side]
                            start = "to" if side in ("east", "north") else "from"   # the first column lies at the high end on these two sides
                            outer = "to" if sign[k] > 0 else "from"
                            self.assertEqual(16, face["uv"][0 if start == outer else 2], (part, corner, side))
        full = sum((a[1] - a[0]) * (b[1] - b[0]) for a, b in gun_shell.steps(16))
        self.assertEqual(16 * 16 - 8 * 8 + 4 * 4, full)
        self.assertGreater(light(fb.shell_iron().pixels()[8][15]), light(fb.shell_iron().pixels()[8][12]) + 5)

    def test_no_two_blocks_have_the_same_recipe(self) -> None:
        seen: dict[object, str] = {}
        for path in sorted((SCRIPTS.parent / "mod/src/main/resources/data/neutron/recipe").rglob("*.json")):
            r = json.loads(path.read_text(encoding="utf-8"))
            if r.get("type") == "minecraft:crafting_shaped":
                rows = tuple(tuple(json.dumps(r["key"].get(c), sort_keys=True) for c in row) for row in r["pattern"])
                key: object = min(rows, tuple(row[::-1] for row in rows))   # the game takes a recipe mirrored too
            elif r.get("type") == "minecraft:crafting_shapeless":
                key = ("shapeless", *sorted(json.dumps(i, sort_keys=True) for i in r["ingredients"]))
            else:
                continue
            self.assertNotIn(key, seen, f"{path.stem} is made as {seen.get(key)} is")
            seen[key] = path.stem
        self.assertGreater(len(seen), 100)

    def test_fae_glass_is_one_window(self) -> None:
        """Every set of neighbours has its place four times; the edge is only where the window ends, and a glint runs on from block to block and up to the edge."""
        self.assertEqual(256, len(fb.joined_sheets()["faeglass_joined"]))
        self.assertEqual({(k, piece) for k in fb.JOINS for piece in range(4)}, set(fb.GLASS_TILES.values()))
        at = {want: tile for tile, want in fb.GLASS_TILES.items()}
        edge = {fb.rgba(*ink) for ink in fb.FAE_EDGE}
        inside = [fb.faeglass(at[255, piece]).pixels() for piece in range(4)]
        self.assertFalse(edge & {p for tile in inside for row in tile for p in row})
        for k in (15 - 1, 0):   # open above; alone
            rim = fb.faeglass(at[k, 0]).pixels()
            self.assertEqual([fb.rgba(*ink) for ink in fb.FAE_EDGE], [rim[y][8] for y in range(3)])
        wide = [[inside[{0: 1, 6: 2, 1: 3}.get((x // 16 - (3 - y // 16)) % 7, 0)][y % 16][x % 16] for x in range(7 * 16)] for y in range(4 * 16)]
        for y in range(1, 4 * 16):
            self.assertEqual(wide[y][:-1], wide[y - 1][1:], f"row {y}: the glints break")
        self.assertGreater(len(set(wide[0])), 4)

    def test_clear_glass_is_empty_but_for_its_rim_and_one_stroke(self) -> None:
        """Blocks inside a window, which show tile 255 or, here and there, 16, have nothing on them; the stroke lies in the upper left corner only."""
        shown = lambda k: {(x, y): tile.inks[ink] for tile in (fb.clearglass(k),) for y, row in enumerate(tile.rows) for x, ink in enumerate(row) if tile.inks[ink][3]}
        for inner in (16, 255):
            self.assertEqual({}, shown(inner), inner)
        for k in range(256):
            faint = [at for at, ink in shown(k).items() if ink[3] < 255]
            self.assertEqual(k & 0b1001 == 0 and k != 16, bool(faint), k)

    def test_a_narrow_side_of_lantern_glass_is_one_thing_only(self) -> None:
        """It is drawn from two sheets with one number: whatever the number, one of them shows nothing. And all fire of the hearth window is there."""
        empty = lambda tile: {ink[3] for row in tile.pixels() for ink in row} == {0}
        spare = [k for k in range(256) if k not in fb.JOINS]
        used = spare[:len(fb.JOINS) + 1]
        for k in range(256):
            self.assertEqual((k in fb.JOINS, k in spare), (not empty(fb.lantern_glass(k)), not empty(fb.lantern_side(k))), k)
        for n, k in enumerate(fb.JOINS):
            self.assertEqual(fb.hearth_window_joined(k).pixels(), fb.lantern_side(used[n]).pixels())
        self.assertEqual(fb.shipped_tiles()["riveted_iron"].pixels(), fb.lantern_side(used[-1]).pixels())

    def test_the_tank_in_hand_is_full(self) -> None:
        """The game draws an item without the water that the tank's loader adds, so its model must be a plain one with still water on every side."""
        item = next(r for path, r in bb.resources().items() if path.endswith("models/item/quenchglass.json"))
        self.assertEqual("minecraft:block/cube_column", item["parent"])
        for texture in ("side", "end"):
            tile = fb.shipped_tiles()[item["textures"][texture].removeprefix("neutron:block/")].pixels()
            self.assertTrue(all(ink[3] == 255 for row in tile for ink in row), f"one sees through the {texture}")

    def test_every_tile_is_used_and_every_used_tile_is_drawn(self) -> None:
        used = {v.removeprefix("neutron:block/") for r in bb.resources().values() for m in (r, r.get("shape", {}), *r.get("children", {}).values()) for v in m.get("textures", {}).values() if v.startswith("neutron:")}
        for renderer in (p for folder in ("mod", "common") for p in (SCRIPTS.parent / folder / "src/main/java").rglob("*Renderer.java")):  # what is drawn by code names its tiles there
            used |= set(re.findall(r'\btexture\("(\w+)"\)', renderer.read_text(encoding="utf-8")))
        for part in (quad_guns, fae_queen_tiles, fae_queen_bow_line):   # and the own models of a ship name their tiles in their looks
            used |= {look.tile.removeprefix("neutron:block/") for look in part.LOOKS.values()}
        pond = {name for name, (module, _) in gen.WATER.items() if module == "still_water"}   # a liquid, not a building block: see test_still_water
        pool = {name for name, (sheet, _) in gen.LAVA.items() if sheet.startswith("liquid/")}   # another: see test_deep_lava
        self.assertEqual(set(fb.shipped_tiles()) | set(gen.LAVA) - pool | set(gen.WATER) - pond | set(gen.WIDE) | set(gen.RIMS) | set(gen.FORGE_WINDOWS), used - set(fae_queen_wing_skin.pictures()))   # the wings draw their own, see test_fae_queen_wing_skin

    def test_a_block_goes_without_smooth_light_only_for_a_reason(self) -> None:
        """Without it the light jumps from block to block. A part may do so if it shines, and a whole model if it is named here."""
        alone = {"clock_face": "thin layers, whose shadows on each other would look like dirt", "great_clock_face": "the same", "fishing_net": "loose cords with nothing solid behind", **dict.fromkeys(("kettle", "mugs", "tool_board"), "small faces deep in their space, which would take the dark of the table or wall")}
        for path, r in bb.resources().items():
            if "/models/block/" not in path:
                continue
            name = path.rsplit("/", 1)[1].removesuffix(".json")
            if r.get("ambientocclusion") is False:
                self.assertTrue(any(name.startswith(k) for k in alone), f"{name}: say here why its light is not smooth")
            for e in r.get("elements", []):
                extra = e.get("neoforge_data", {})
                self.assertTrue(extra.get("ambient_occlusion", True) or extra.get("block_light", 0) > 0, f"{name}: a part without smooth light that does not shine")

    def test_every_model_of_ours_begins_its_faces_in_one_place(self) -> None:
        """`Faces.begin` asks for smooth light; a model that makes a face by itself can forget it."""
        made = [p.name for folder in ("mod", "common") for p in (SCRIPTS.parent / folder / "src/main/java").rglob("*.java") if "new QuadBakingVertexConsumer(" in p.read_text(encoding="utf-8")]
        self.assertEqual(["Faces.java"], made)

    def test_copper_slabs_have_the_roof_top_of_their_full_block(self) -> None:
        models = {p.rsplit("/", 1)[1].removesuffix(".json"): r for p, r in bb.resources().items() if "/models/block/copper_shingle" in p}
        faces = models["copper_shingle_upright_slab"]["elements"][0]["faces"]
        self.assertEqual({"up", "down"}, {f for f, v in faces.items() if v["texture"] == "#end"})
        for model in models.values():
            self.assertEqual("create:block/copper/copper_roof_top", model["textures"]["end"])
        self.assertIn("create:block/copper/copper_roof_top", bb.catalogue()["borrowed_textures"])

    def test_every_palette_key_has_a_block(self) -> None:
        parts = SCRIPTS / "ship_parts"
        self.assertIn("deck", palette_keys(parts / "common.py"))
        for path in (parts / "common.py", parts / "skybattle_palette.py", *sorted(parts.glob("*_materials.py"))):
            table = ILORA if path.name.startswith("fae_") else HOLD if path.name == "koldrun_materials.py" else KOLDRUN
            missing = {k for k in palette_keys(path) if not k.startswith(SCENERY)} - set(table) - set(NOT_BLOCKS)
            self.assertEqual(set(), missing, f"{path.name}: add these to surface_blocks.py")

    def test_every_surface_names_a_block_that_exists(self) -> None:
        ours = set(bb.ids())
        for key, s in SURFACES.items():
            self.assertTrue(s.cube or s.other, key)
            for name in filter(None, s):
                space, _, path = name.partition("[")[0].partition(":")
                self.assertIn(space, ("minecraft", "create", "neutron"), key)
                self.assertTrue(space != "neutron" or path in ours, f"{key}: {name} is not registered")

    def test_every_surface_is_a_real_block_state(self) -> None:
        """Ids and states of the game and of Create too, read from the files one `just mod-build` has fetched."""
        try:
            files = GameFiles()
        except FileNotFoundError as e:
            self.skipTest(str(e))
        for key, s in SURFACES.items():
            for name in filter(None, s):
                for state in written(name):   # in every direction it may be placed
                    with self.subTest(key, block=state):
                        files.resolve(state)


class AssetGenerator(unittest.TestCase):
    def test_generating_keeps_names_it_does_not_own(self) -> None:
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

    def test_shared_files_keep_everything_that_is_not_ours(self) -> None:
        try:
            import PIL  # noqa: F401
        except ImportError:
            self.skipTest("Pillow is not installed")
        optional = {"id": "other:optional", "required": False}
        ours_as_object = {"id": "neutron:riveted_iron", "required": False}
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            base = root / gen.RESOURCES
            pickaxe, slabs = (base / f"data/minecraft/tags/block/{n}.json" for n in ("mineable/pickaxe", "slabs"))
            pickaxe.parent.mkdir(parents=True)
            pickaxe.write_text(json.dumps({"replace": True, "remove": ["other:gone"], "values": [optional, "#other:tag", "other:block", "other:block", ours_as_object]}), encoding="utf-8")
            slabs.write_text('{"values": ["other:slab"], "note": "Mühle"}', encoding="utf-8")
            lang = base / gen.LANG
            lang.parent.mkdir(parents=True)
            lang.write_text('{"block.other.mill": "Mühle"}', encoding="utf-8")
            gen.write_building_blocks(root)
            self.assertEqual([], gen.check_building_blocks(root))
            tag = json.loads(pickaxe.read_text(encoding="utf-8"))
            self.assertEqual((True, ["other:gone"]), (tag["replace"], tag["remove"]))
            self.assertEqual([optional, "#other:tag", "other:block", "other:block", ours_as_object], tag["values"][:5])
            self.assertNotIn("neutron:riveted_iron", tag["values"])   # already there, as an object
            self.assertNotIn("replace", json.loads(slabs.read_text(encoding="utf-8")))
            self.assertIn("Mühle", slabs.read_text(encoding="utf-8"))
            self.assertIn("Mühle", lang.read_text(encoding="utf-8"))
            text = pickaxe.read_text(encoding="utf-8").replace("\n", "\n ")   # someone's own layout
            pickaxe.write_text(text, encoding="utf-8")
            gen.write_building_blocks(root)
            self.assertEqual(text, pickaxe.read_text(encoding="utf-8"))
            with mock.patch.object(bb, "BLOCKS", bb.BLOCKS[1:]):
                gen.write_building_blocks(root)
            tag = json.loads(pickaxe.read_text(encoding="utf-8"))
            self.assertEqual([optional, "#other:tag", "other:block", "other:block", ours_as_object], tag["values"][:5])
            self.assertFalse([v for v in tag["values"] if isinstance(v, str) and "riveted_iron" in v])

    def test_a_model_that_git_lfs_has_not_fetched_is_named_as_such(self) -> None:
        try:
            import PIL  # noqa: F401
        except ImportError:
            self.skipTest("Pillow is not installed")
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            gen.write_building_blocks(root)
            self.assertEqual([], gen.check_building_blocks(root))
            pointer, wrong = (root / gen.RESOURCES / f"assets/neutron/models/block/{n}.obj" for n in ("clock_face", "cut_crystal"))
            pointer.write_text("version https://git-lfs.github.com/spec/v1\noid sha256:0\nsize 1\n", encoding="utf-8")
            wrong.write_text("v 0 0 0\n", encoding="utf-8")
            errors = sorted(gen.check_building_blocks(root))
        self.assertEqual(2, len(errors), errors)
        self.assertRegex(errors[0], "clock_face.obj is not fetched.*git lfs pull")
        self.assertRegex(errors[1], "cut_crystal.obj differs from the list.*assets-gen")

    def test_generating_removes_its_own_leftovers_only(self) -> None:
        try:
            import PIL  # noqa: F401
        except ImportError:
            self.skipTest("Pillow is not installed")
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            base = root / gen.RESOURCES
            pickaxe, trapdoors, theirs = (base / f"data/minecraft/tags/{n}.json" for n in ("block/mineable/pickaxe", "block/trapdoors", "item/slabs"))
            for path in (pickaxe, theirs):
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(json.dumps({"replace": False, "values": ["neutron:shield_projector"]}), encoding="utf-8")
            other = base / "assets/neutron/models/block/someone_elses_trapdoor.json"
            other.parent.mkdir(parents=True)
            other.write_text("{}", encoding="utf-8")
            gen.write_building_blocks(root)
            self.assertEqual([], gen.check_building_blocks(root))
            iron = bb.BLOCKS[0]
            with mock.patch.object(bb, "BLOCKS", (iron._replace(shapes=tuple(s for s in iron.shapes if s != "trapdoor")), *bb.BLOCKS[1:])):
                self.assertNotEqual([], gen.check_building_blocks(root))
                gen.write_building_blocks(root)
                self.assertEqual([], gen.check_building_blocks(root))
            left = [str(p) for p in base.rglob("*") if p.is_file() and "riveted_iron_trapdoor" in p.name + p.read_bytes().decode("latin-1")]
            self.assertEqual([], left)
            self.assertEqual({"replace": False, "values": []}, json.loads(trapdoors.read_text(encoding="utf-8")))   # git shows it, nobody loses a file
            self.assertTrue(other.exists())
            for path in (pickaxe, theirs):
                self.assertIn("neutron:shield_projector", json.loads(path.read_text(encoding="utf-8"))["values"])


if __name__ == "__main__":
    unittest.main()
