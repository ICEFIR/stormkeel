"""A block picture that is needed and missing stops the script, one that is not needed does not. No Blender here."""
from __future__ import annotations

import json
from pathlib import Path
import sys
import tempfile
from types import SimpleNamespace
import unittest
import zipfile

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from ship_parts import skybattle_palette as sky  # noqa: E402
from ship_parts.block_models import Models  # noqa: E402
from ship_parts.crag import Crag, demo_plan  # noqa: E402
from ship_parts.game_textures import GameFiles, main_face  # noqa: E402
from ship_parts.pictures import BLOCKS, KOLDRUN, Palette, block_picture, koldrun_pictures  # noqa: E402

POINTER = "version https://git-lfs.github.com/spec/v1\noid sha256:0\n"


def opened(path: Path, size: tuple[int, int] = (16, 16)) -> SimpleNamespace:
    """Stands in for the image that Blender makes of a file."""
    return SimpleNamespace(name=path.stem, size=size)


class Refusals(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dir = Path(tmp.name)

    def refuses(self, error: type[Exception], call, *said: object) -> None:
        with self.assertRaises(error) as caught:
            call()
        for text in said:
            self.assertIn(str(text), str(caught.exception))


class OwnBlocks(Refusals):
    def test_a_file_that_is_missing_a_pointer_or_unreadable(self) -> None:
        file = self.dir / "holdstone.png"
        call = lambda load=opened: block_picture("neutron:holdstone", file, load)
        self.refuses(FileNotFoundError, call, "neutron:holdstone", file)
        file.write_text(POINTER)
        self.refuses(ValueError, call, "neutron:holdstone", file, "git lfs pull")
        file.write_bytes(b"\x89PNG and no more")
        self.refuses(ValueError, lambda: call(lambda p: opened(p, (0, 0))), "neutron:holdstone", file)
        self.assertEqual("holdstone", call().name)

    def test_every_tile_with_a_block_has_its_picture(self) -> None:
        self.assertEqual({}, {tile: name for tile, name in KOLDRUN.items() if not (BLOCKS / f"{name}.png").is_file()})

    def test_only_the_tiles_a_scene_shows_need_theirs(self) -> None:
        shown = set(Crag(demo_plan(7)).blocks.mesh().materials())
        self.assertTrue(shown & KOLDRUN.keys())
        self.assertFalse(shown & {"iron_plate", "iron_worn"})
        for name in set(KOLDRUN.values()) - {"riveted_iron"}:
            (self.dir / f"{name}.png").touch()
        mats = Palette(dict.fromkeys(shown - KOLDRUN.keys(), "painted"), koldrun_pictures(self.dir, opened))
        self.assertEqual({t: KOLDRUN[t] for t in shown & KOLDRUN.keys()}, {t: mats[t].name for t in shown if mats[t] != "painted"})
        for _ in range(2):  # and asking again does not get past it
            self.refuses(FileNotFoundError, lambda: mats["iron_plate"], "neutron:riveted_iron", self.dir / "riveted_iron.png")


class Palettes(unittest.TestCase):
    def test_a_copy_gets_the_same_material_and_forgets_none(self) -> None:
        made = []
        mats = Palette({"rock": 0}, {"iron": lambda: made.append(1) or object()})
        other = mats.copy()
        self.assertIn("iron", other)
        self.assertFalse(mats.made("iron"))
        self.assertIs(mats["iron"], other["iron"])
        self.assertEqual([1], made)
        self.assertTrue(mats.made("iron"))
        self.assertNotIn("gold", mats)
        with self.assertRaises(KeyError):
            mats["gold"]


class Blend(Refusals):
    """`read` stands in for Blender opening the file."""

    def test_the_file_or_a_picture_in_it_is_missing(self) -> None:
        file = self.dir / "sky.blend"
        call = lambda read=None: sky.get_skybattle_image("alpine_stream", file) if read is None else sky.load_skybattle_images(["alpine_stream"], file, read)
        self.refuses(FileNotFoundError, call, "alpine_stream", file)
        file.write_text(POINTER)
        self.refuses(ValueError, call, "alpine_stream", file, "git lfs pull")
        file.write_bytes(b"\x28\xb5\x2f\xfd")

        def broken(path: Path, names: list[str]) -> dict:
            raise OSError("not a library file")

        self.refuses(OSError, lambda: call(broken), "alpine_stream", file, "not a library file")
        turf = {"alpine_turf": (1, 1, "sRGB", np.ones(4, np.float32))}
        self.refuses(KeyError, lambda: call(lambda path, names: turf), "alpine_stream", file)
        self.refuses(ValueError, lambda: call(lambda path, names: turf | {"alpine_stream": None}), "alpine_stream", file)


class GameModels(Refusals):
    def files(self, **textures: bytes) -> GameFiles:
        jar = self.dir / "game.jar"
        with zipfile.ZipFile(jar, "w") as z:
            z.writestr("assets/minecraft/blockstates/crate.json", json.dumps({"variants": {"": {"model": "block/crate"}}}))
            box = {"from": [0, 0, 0], "to": [16, 16, 16], "faces": {"south": {"texture": "#iron"}, "up": {"texture": "#all"}}}
            z.writestr("assets/minecraft/models/block/crate.json", json.dumps({"textures": {"all": "block/crate"}, "elements": [box]}))
            for name, data in textures.items():
                z.writestr(f"assets/minecraft/textures/block/{name}.png", data)
        files = GameFiles([jar])
        self.addCleanup(files.jars[0].close)
        return files

    def test_a_face_whose_texture_leads_nowhere(self) -> None:
        files = self.files()
        for call in (lambda: files.sides("crate"), lambda: Models(files).faces("crate")):
            self.refuses(KeyError, call, "block/crate", "south", "#iron")

    def test_one_face_stands_for_a_box_but_must_have_its_own_texture(self) -> None:
        skin, face = {"all": "neutron:block/crate", "iron": "#all"}, lambda ref: {"texture": ref}
        self.assertEqual("neutron:block/crate", main_face({"faces": {"up": face("#iron")}}, skin, "crate.json"))
        self.assertEqual("neutron:block/crate", main_face({"faces": {"west": face("#all")}}, skin, "crate.json"))
        self.refuses(KeyError, lambda: main_face({"faces": {"south": face("#gold"), "up": face("#all")}}, skin, "crate.json"), "crate.json", "south", "#gold")
        self.refuses(KeyError, lambda: main_face({}, skin, "crate.json"), "crate.json")

    def test_names_that_point_at_each_other_in_a_circle(self) -> None:
        box = {"faces": {"south": {"texture": "#a"}}}
        self.assertEqual("minecraft:block/end", main_face(box, {"a": "#b", "b": "#c", "c": "block/end"}, "crate.json"))
        self.refuses(KeyError, lambda: main_face(box, {"a": "#b", "b": "#c", "c": "#b"}, "crate.json"), "crate.json", "south", "#b -> #c -> #b")
        jar = self.dir / "circle.jar"
        with zipfile.ZipFile(jar, "w") as z:
            for one, other in ("ab", "ba"):
                z.writestr(f"assets/minecraft/models/block/{one}.json", json.dumps({"parent": f"block/{other}"}))
        files = GameFiles([jar])
        self.addCleanup(files.jars[0].close)
        self.refuses(KeyError, lambda: files._model("block/a"), "block/a -> block/b -> block/a")

    def test_a_mesh_finds_the_material_file_beside_it(self) -> None:
        jar = self.dir / "mesh.jar"
        with zipfile.ZipFile(jar, "w") as z:
            for n, library in enumerate(("a.mtl", "./a.mtl", "../b.mtl", "../../models/b.mtl")):
                z.writestr(f"assets/minecraft/models/block/m{n}.json", json.dumps({"loader": "neoforge:obj", "model": f"minecraft:models/sub/m{n}.obj"}))
                z.writestr(f"assets/minecraft/models/sub/m{n}.obj", f"mtllib {library}\n\n  \nv 0 0 0\nv 1 0 0\nv 1 1 0\nvt 0 0\nf 3/1 2/1 1/1\nusemtl\tskin\nf 1/1 2/1 3/1\n")
            z.writestr("assets/minecraft/models/sub/a.mtl", "\nnewmtl\tskin\n\tKd 1 1 1\n  map_Kd\t#a\n")
            z.writestr("assets/minecraft/models/b.mtl", "newmtl skin\nmap_Kd #b\n")
        files = GameFiles([jar])
        self.addCleanup(files.jars[0].close)
        self.assertEqual(["#a", "#a", "#b", "#b"], [ref for n in range(4) for ref, _, _ in files.mesh(f"block/m{n}")])

    def test_a_texture_file_that_is_missing_or_a_pointer(self) -> None:
        files = self.files(crate=POINTER.encode(), oven=b"nothing")
        for name, error in (("crate", ValueError), ("oven", ValueError), ("lamp", FileNotFoundError)):
            self.refuses(error, lambda: files.picture(f"minecraft:block/{name}"), f"minecraft:block/{name}", f"assets/minecraft/textures/block/{name}.png")


if __name__ == "__main__":
    unittest.main()
