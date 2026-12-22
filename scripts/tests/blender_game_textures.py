"""Real-texture materials in Blender: the right state, light and glass, and no foreign pixel in a saved scene.

Needs Blender but no game: run `just test-texture-checks`.
"""
from __future__ import annotations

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
        gt.use_real_textures(kinds, mats, [self.jar])
        look = {k: mats[v.tile] for k, v in kinds.items()}
        self.assertIs(look["on"], look["also_on"])
        self.assertEqual(5, len(mats))
        self.assertEqual({"on": True, "off": False, "hot": True, "cold": False, "thin": True}, {k: emission(look[k]) > 0 for k in ("on", "off", "hot", "cold", "thin")})
        self.assertIn("neutron:block/crystal_panel_off", images(look["off"]))
        self.assertIn("neutron:block/petal_glass_gold", images(look["thin"]))

    def test_holes_are_glass_except_where_the_outline_is_modeled(self) -> None:
        self.assertTrue(clear(gt.real_material(self.files, "create:window")))
        self.assertFalse(clear(gt.real_material(self.files, "create:andesite_bars")))

    def _scene(self) -> None:
        mats: dict[str, bpy.types.Material] = {}
        gt.use_real_textures({"a": Kind("", "create:stone"), "b": Kind("", other="create:andesite_bars"), "c": Kind("", "neutron:riveted_iron")}, mats, [self.jar])
        for name, m in mats.items():
            me = bpy.data.meshes.new(name)
            me.materials.append(m)
            bpy.context.scene.collection.objects.link(bpy.data.objects.new(name, me))
        bpy.context.scene.render.filepath = str(self.dir / "still.png")

    def _assert_clean(self, blend: Path) -> None:
        raw = blend.read_bytes()
        for path in (self.jar.parent, self.dir, Path.home(), gt.RESOURCES.parents[3]):
            self.assertNotIn(str(path).encode(), raw)
        for px in (self.stone, self.bars):
            self.assertNotIn(png(px)[33:], raw)
            self.assertNotIn((px[::-1].astype(np.float32) / 255).tobytes()[:256], raw)
        bpy.ops.wm.open_mainfile(filepath=str(blend))
        wanted = {tuple(c) for c in self.stone[..., :3].reshape(-1, 3).tolist()}
        kept_ours = False
        for im in bpy.data.images:
            if im.name.startswith("neutron:"):
                kept_ours |= im.packed_file is not None
                continue
            self.assertIsNone(im.packed_file, im.name)
            self.assertEqual("", im.filepath)
            if im.size[0]:
                got = {tuple(c) for c in (np.array(im.pixels[:]).reshape(-1, 4)[:, :3] * 255).round().astype(int).tolist()}
                self.assertLessEqual(len(got & wanted), 1, im.name)
        self.assertTrue(kept_ours, "our own tiles are ours to save")

    def test_a_saved_scene_holds_no_foreign_pixel_and_no_path(self) -> None:
        def pack_each() -> None:
            for im in bpy.data.images:
                im.pack()

        def copy_and_pack() -> None:
            for im in list(bpy.data.images):
                im.copy().pack()

        tries = {"plain": lambda: None, "pack_all": lambda: bpy.ops.file.pack_all(), "each": pack_each, "copies": copy_and_pack, "autopack": lambda: bpy.ops.file.autopack_toggle()}
        for how, spoil in tries.items():
            with self.subTest(how):
                bpy.ops.wm.read_factory_settings(use_empty=True)
                self._scene()
                spoil()
                blend = self.dir / f"{how}.blend"
                bpy.ops.wm.save_as_mainfile(filepath=str(blend), compress=False)
                self.assertEqual(str(self.dir / "still.png"), bpy.context.scene.render.filepath)   # the open scene keeps its settings
                self._assert_clean(blend)

    def test_data_written_as_a_library_is_clean_too(self) -> None:
        self._scene()
        bpy.context.scene.render.filepath = ""   # the caller's own setting; no hook runs for a library
        blend = self.dir / "library.blend"
        bpy.data.libraries.write(str(blend), {bpy.context.scene}, compress=False)
        self._assert_clean(blend)

    def test_a_render_still_sees_the_texture(self) -> None:
        self._scene()
        im = next(i for i in bpy.data.images if i.name == "create:block/stone")
        got = (np.array(im.pixels[:]).reshape(16, 16, 4)[::-1] * 255).round().astype(np.uint8)
        np.testing.assert_array_equal(self.stone, got)


if __name__ == "__main__":
    result = unittest.main(argv=[__file__], exit=False).result
    sys.stdout.flush()
    os._exit(0 if result.wasSuccessful() else 1)
