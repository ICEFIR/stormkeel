"""Real-texture previews in Blender: the right state, light and glass, and only a picture comes out.

Needs Blender but no game: run `just test-texture-checks`.
"""
from __future__ import annotations

import json
import os
from pathlib import Path
import struct
import subprocess
import sys
import tempfile
import unittest
import zipfile
import zlib

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import bpy
import numpy as np

import building_blocks as bb
import faction_blocks as fb
from ship_parts import game_textures as gt

PREVIEW = Path(__file__).resolve().parents[1] / "preview_real_textures.py"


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
            for texture in {m.cut_skin for m in bb.BLOCKS if m.base}:   # shapes of ours in another game's texture
                space, path = texture.split(":")
                z.writestr(f"assets/{space}/textures/{path}.png", png(self.stone))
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

    def test_holes_are_glass_except_where_the_outline_is_modeled(self) -> None:
        self.assertTrue(clear(gt.real_material(self.files, "create:window")))
        self.assertFalse(clear(gt.real_material(self.files, "create:andesite_bars")))

    def _scene(self, second_block: str) -> Path:
        """Two walls side by side in different paints, seen by the camera `front`."""
        stereo = bpy.context.scene.render.use_multiview
        bpy.ops.wm.read_factory_settings(use_empty=True)
        scene, blend = bpy.context.scene, self.dir / "ship.blend"
        scene.render.use_multiview = stereo
        for i, (paint, block) in enumerate((("DW_rock", "create:stone"), ("KD_rib", second_block))):
            m = bpy.data.materials.new(paint)
            m["block"] = block
            me = bpy.data.meshes.new(paint)
            me.from_pydata([(i, 0, 0), (i + 1, 0, 0), (i + 1, 0, 1), (i, 0, 1)], [], [(0, 1, 2, 3)])
            me.materials.append(m)
            scene.collection.objects.link(bpy.data.objects.new(paint, me))
        cam = bpy.data.objects.new("front", bpy.data.cameras.new("front"))
        cam.data.type, cam.data.ortho_scale = "ORTHO", 2
        cam.location, cam.rotation_euler = (1, -3, 0.5), (np.pi / 2, 0, 0)
        scene.collection.objects.link(cam)
        scene.world = bpy.data.worlds.new("white")
        scene.world.use_nodes = True
        scene.world.node_tree.nodes["Background"].inputs["Color"].default_value = (1, 1, 1, 1)
        scene.view_settings.view_transform, scene.render.engine = "Standard", "CYCLES"
        scene.render.filepath = "//renders/take/frame_"
        bpy.ops.wm.save_as_mainfile(filepath=str(blend))
        return blend

    def _preview(self, blend: Path, size: str = "64x32") -> tuple[subprocess.CompletedProcess, set[str]]:
        """Run the tool on a scene; returns its result and the files it left, the picture apart. The scene must not change."""
        before, bytes_before = set(self.dir.rglob("*")), blend.read_bytes()
        done = subprocess.run([bpy.app.binary_path, "--background", "--factory-startup", "--python-exit-code", "1", "--python", str(PREVIEW), "--", str(blend), "--camera", "front",
                               "--out", str(self.dir / "still.png"), "--size", size, "--samples", "4", "--jars", str(self.jar)], capture_output=True, text=True, env=os.environ | {"TMPDIR": str(self.dir)})
        self.assertEqual(bytes_before, blend.read_bytes())
        return done, {p.name for p in set(self.dir.rglob("*")) - before} - {"still.png"}

    def test_the_picture_shows_each_paint_as_its_block_and_nothing_else_is_written(self) -> None:
        done, left = self._preview(self._scene("create:stone"))
        self.assertEqual(0, done.returncode, done.stdout + done.stderr)
        self.assertEqual(set(), left)
        im = bpy.data.images.load(str(self.dir / "still.png"))
        got = np.array(im.pixels[:]).reshape(32, 64, 4)[::-1, :, :3]
        texture = np.repeat(np.repeat(self.stone[..., :3] / 255.0, 2, 0), 2, 1)
        for wall in (got[:, :32], got[:, 32:]):   # two paints of one block both show it
            self.assertGreater(np.corrcoef(wall.ravel(), texture.ravel())[0, 1], 0.9)
        self.assertNotIn(str(self.dir).encode(), (self.dir / "still.png").read_bytes())

    def test_a_picture_linked_to_the_scene_does_not_overwrite_it(self) -> None:
        for link in ("hardlink_to", "symlink_to"):
            with self.subTest(link):
                blend = self._scene("create:stone")
                (self.dir / "still.png").unlink(missing_ok=True)
                getattr(self.dir / "still.png", link)(blend)
                done, left = self._preview(blend)
                self.assertEqual((0, set()), (done.returncode, left), done.stderr)
                self.assertTrue((self.dir / "still.png").read_bytes().startswith(b"\x89PNG"))

    def test_a_stereo_scene_still_gives_one_picture(self) -> None:
        bpy.context.scene.render.use_multiview = True
        done, left = self._preview(self._scene("create:stone"))
        self.assertEqual((0, set()), (done.returncode, left), done.stderr)
        self.assertTrue((self.dir / "still.png").exists())

    def test_a_seam_shines_along_the_edge_its_foot_points_at(self) -> None:
        """Seen from the south: east is on the right, up is up."""
        edges = {"east": np.s_[:, 26:30], "west": np.s_[:, 2:6], "up": np.s_[2:6, :], "down": np.s_[26:30, :]}
        for facing, edge in edges.items():
            with self.subTest(facing):
                done, _ = self._preview(self._scene(f"neutron:ember_seam[facing={facing}]"))
                self.assertEqual(0, done.returncode, done.stderr)
                im = bpy.data.images.load(str(self.dir / "still.png"))
                red = np.array(im.pixels[:]).reshape(32, 64, 4)[::-1, 32:, 0]
                bpy.data.images.remove(im)
                for other, there in edges.items():
                    self.assertEqual(other == facing, red[there].mean() > 0.6, f"{other}: {red[there].mean():.2f}")

    def test_a_long_wall_shows_every_pattern_of_a_block(self) -> None:
        """Each block shows one whole pattern, and neighbors differ."""
        strength, inks = gt.GLOW["dusk_window"]
        tiles = []
        for tile in (fb.dusk_window(k) for k in range(bb.WINDOW_PATTERNS)):   # as drawn, the lights brighter by their own glow
            lit = np.array([[ink in inks for ink in row] for row in tile.rows], dtype=float)[..., None]
            linear = (np.array(tile.pixels(), dtype=float)[..., :3] / 255) ** 2.2 * (1 + strength * lit)
            tiles.append((linear.clip(0, 1) ** (1 / 2.2)).repeat(2, 0).repeat(2, 1))
        blend = self._scene("neutron:dusk_window")
        me = bpy.data.objects["KD_rib"].data
        me.vertices[1].co.x = me.vertices[2].co.x = 33
        cam = bpy.data.objects["front"]
        cam.location.x, cam.data.ortho_scale = 17, 32
        bpy.ops.wm.save_as_mainfile(filepath=str(blend))
        done, _ = self._preview(blend, "1024x32")
        self.assertEqual(0, done.returncode, done.stderr)
        im = bpy.data.images.load(str(self.dir / "still.png"))
        got = np.array(im.pixels[:]).reshape(32, 1024, 4)[::-1, :, :3]
        seen = []
        for x in range(0, 1024, 32):
            plate = lambda px: px - np.median(px, (0, 1))   # against the plain plate, whatever the light of the scene
            off = [np.abs(plate(got[:, x:x + 32]) - plate(t)).mean() for t in tiles]
            self.assertLess(min(off), 0.04)
            self.assertLess(1.4 * min(off), sorted(off)[1])
            seen.append(int(np.argmin(off)))
        self.assertEqual(set(range(bb.WINDOW_PATTERNS)), set(seen))

    def test_an_error_leaves_nothing_behind(self) -> None:
        done, left = self._preview(self._scene("create:no_such_block"))
        self.assertNotEqual(0, done.returncode)
        self.assertEqual(set(), left)
        self.assertFalse((self.dir / "still.png").exists())


if __name__ == "__main__":
    result = unittest.main(argv=[__file__], exit=False).result
    sys.stdout.flush()
    os._exit(0 if result.wasSuccessful() else 1)
