"""Real-texture materials in Blender: the right state, light and glass, and no foreign pixel in a saved scene.

Needs Blender but no game: run `just test-texture-checks`.
"""
from __future__ import annotations

from collections.abc import Iterator
from contextlib import contextmanager
import json
import os
from pathlib import Path
import struct
import sys
import tempfile
from typing import NamedTuple
import unittest
import zipfile
import zlib

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import bpy
import numpy as np

import building_blocks as bb
from ship_parts import game_textures as gt


class Kind(NamedTuple):
    tile: str
    cube: str = ""
    other: str = ""


def png(pixels: np.ndarray) -> bytes:
    h, w, _ = pixels.shape
    part = lambda tag, data: struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data))
    raw = b"".join(b"\0" + row.tobytes() for row in pixels)
    return b"\x89PNG\r\n\x1a\n" + part(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0)) + part(b"IDAT", zlib.compress(raw)) + part(b"IEND", b"")


def emission(m: bpy.types.Material) -> float:
    bsdf = m.node_tree.nodes["Principled BSDF"]
    return bsdf.inputs["Emission Strength"].default_value if bsdf.inputs["Emission Color"].is_linked else 0.0


def clear(m: bpy.types.Material) -> bool:
    return m.node_tree.nodes["Principled BSDF"].inputs["Alpha"].is_linked


def images(m: bpy.types.Material) -> set[str]:
    return {n.image.name.split(".")[0] for n in m.node_tree.nodes if n.type == "TEX_IMAGE"}


class RealTextures(unittest.TestCase):
    def setUp(self) -> None:
        bpy.ops.wm.read_factory_settings(use_empty=True)
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = Path(self.tmp.name)
        rng = np.random.default_rng(7)
        self.stone = rng.integers(1, 255, (16, 16, 4), dtype=np.uint8)
        self.stone[..., 3] = 255
        self.bars = self.stone.copy()
        self.bars[:, ::3, 3] = 0
        self.jar = self.dir / "someones_game_folder" / "game.jar"
        self.jar.parent.mkdir()
        with zipfile.ZipFile(self.jar, "w") as z:
            for name, px in (("stone", self.stone), ("andesite_bars", self.bars), ("window", self.bars)):
                z.writestr(f"assets/create/textures/block/{name}.png", png(px))
                z.writestr(f"assets/create/models/block/{name}.json", json.dumps({"textures": {"all": f"create:block/{name}"}}))
                z.writestr(f"assets/create/blockstates/{name}.json", json.dumps({"variants": {"": {"model": f"create:block/{name}"}}}))
            for parent in {r["parent"].removeprefix("minecraft:") for r in bb.resources().values() if str(r.get("parent", "")).startswith("minecraft:block/")}:
                z.writestr(f"assets/minecraft/models/{parent}.json", "{}")   # only their names matter here
        self.files = gt.GameFiles([self.jar])

    def tearDown(self) -> None:
        for jar in self.files.jars:
            jar.close()
        self.tmp.cleanup()

    def test_every_block_of_ours_shows_the_light_and_glass_of_its_state(self) -> None:
        for m in bb.BLOCKS:
            for shape in m.shapes:
                name = f"neutron:{bb.block_id(m, shape)}"
                for state, light in bb.lights(m).items():
                    with self.subTest(block=name, state=state):
                        mat = gt.real_material(self.files, f"{name}[{state}]" if state else name)
                        self.assertEqual(light > 0, emission(mat) > 0)
                        self.assertEqual(m.clear, clear(mat))

    def test_no_state_means_the_default_state(self) -> None:
        self.assertGreater(emission(gt.real_material(self.files, "neutron:crystal_panel")), 0)
        self.assertEqual(0, emission(gt.real_material(self.files, "neutron:ember_plate")))

    def test_lit_and_unlit_blocks_share_a_scene(self) -> None:
        kinds = {"on": Kind("a", "neutron:crystal_panel"), "also_on": Kind("b", "neutron:crystal_panel[lit=true]"), "off": Kind("c", "neutron:crystal_panel[lit=false]"),
                 "hot": Kind("d", "neutron:ember_plate[heat=3]"), "cold": Kind("e", "neutron:ember_plate"), "thin": Kind("f", other="neutron:petal_glass_panel[tone=gold]")}
        mats: dict[str, bpy.types.Material] = {}
        with gt.real_textures(kinds, mats, [self.jar]):
            self._check_states({k: mats[v.tile] for k, v in kinds.items()}, mats)

    def _check_states(self, look: dict[str, bpy.types.Material], mats: dict[str, bpy.types.Material]) -> None:
        self.assertIs(look["on"], look["also_on"])
        self.assertEqual(5, len(mats))
        self.assertEqual({"on": True, "off": False, "hot": True, "cold": False, "thin": True}, {k: emission(look[k]) > 0 for k in ("on", "off", "hot", "cold", "thin")})
        self.assertIn("neutron:block/crystal_panel_off", images(look["off"]))
        self.assertIn("neutron:block/petal_glass_gold", images(look["thin"]))

    def test_holes_are_glass_except_where_the_outline_is_modeled(self) -> None:
        self.assertTrue(clear(gt.real_material(self.files, "create:window")))
        self.assertFalse(clear(gt.real_material(self.files, "create:andesite_bars")))

    @contextmanager
    def _scene(self) -> Iterator[bpy.types.Mesh]:
        """A mesh in foreign stone; the painted palette holds one plain material."""
        self.kinds, self.mats = {"a": Kind("painted", "create:stone"), "b": Kind("painted", other="create:andesite_bars")}, {"painted": bpy.data.materials.new("painted")}
        with gt.real_textures(self.kinds, self.mats, [self.jar]):
            me = bpy.data.meshes.new("wall")
            me.materials.append(self.mats[self.kinds["a"].tile])
            bpy.context.scene.collection.objects.link(bpy.data.objects.new("wall", me))
            yield me

    def _assert_no_foreign_pixels(self, blend: Path) -> None:
        raw = blend.read_bytes()
        self.assertNotIn(str(self.jar.parent).encode(), raw)
        for px in (self.stone, self.bars):
            self.assertNotIn(png(px)[33:], raw)
        bpy.ops.wm.open_mainfile(filepath=str(blend))
        wanted = {tuple(c) for c in self.stone[..., :3].reshape(-1, 3).tolist()}
        for im in bpy.data.images:
            self.assertIsNone(im.packed_file, im.name)
            got = {tuple(c) for c in (np.array(im.pixels[:]).reshape(-1, 4)[:, :3] * 255).round().astype(int).tolist()}
            self.assertFalse(got & wanted, im.name)

    def test_textures_are_right_inside_and_gone_afterwards_even_after_an_error(self) -> None:
        with self.assertRaises(ZeroDivisionError), self._scene() as me:
            got = np.array(bpy.data.images["create:block/stone"].pixels[:]).reshape(16, 16, 4)[::-1]
            np.testing.assert_array_equal(self.stone, (got * 255).round().astype(np.uint8))
            1 / 0
        self.assertEqual(["painted"], [m.name for m in bpy.data.objects["wall"].data.materials])
        self.assertEqual((["painted"], ["painted"] * 2, []), (list(self.mats), [k.tile for k in self.kinds.values()], [im.name for im in bpy.data.images if im.name.startswith("create:")]))

    def test_a_saved_scene_holds_no_foreign_pixel(self) -> None:
        inside, after = self.dir / "inside.blend", self.dir / "after.blend"
        with self._scene():
            bpy.ops.file.pack_all()
            bpy.ops.wm.save_as_mainfile(filepath=str(inside), copy=True, compress=False)
        bpy.ops.wm.save_as_mainfile(filepath=str(after), compress=False)
        for blend in (inside, after):
            self._assert_no_foreign_pixels(blend)

    def test_nothing_global_stays_behind(self) -> None:
        hooks = lambda: {n: list(getattr(bpy.app.handlers, n)) for n in dir(bpy.app.handlers) if isinstance(getattr(bpy.app.handlers, n), list)}
        before = hooks()
        bpy.context.scene.render.filepath = "//renders/take/frame_"
        with self._scene():
            pass
        blend = self.dir / "other.blend"
        bpy.ops.wm.save_as_mainfile(filepath=str(blend))
        bpy.ops.wm.open_mainfile(filepath=str(blend))
        self.assertEqual("//renders/take/frame_", bpy.context.scene.render.filepath)
        self.assertEqual(before, hooks())


if __name__ == "__main__":
    result = unittest.main(argv=[__file__], exit=False).result
    sys.stdout.flush()
    os._exit(0 if result.wasSuccessful() else 1)
