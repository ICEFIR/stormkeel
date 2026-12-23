"""Meshes are read as NeoForge reads them: one test for each rule of its reader."""
from __future__ import annotations

import json
from pathlib import Path
import sys
import tempfile
import unittest
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from ship_parts.game_mesh import CORNERS, faces, lines, materials  # noqa: E402
from ship_parts.game_textures import GameFiles, _texture  # noqa: E402, _texture

SQUARE = "v 0 0 0\nv 1 0 0\nv 1 1 0\nv 0 1 0\nvt 0 0\nvt 1 0\nvt 1 1\nvt 0 1\n"
SKINS = "newmtl a\nmap_Kd #a\nnewmtl b\nmap_Kd #b\n"
FACE = "f 1/1 2/2 3/3 4/4\n"


class GameMesh(unittest.TestCase):
    def read(self, mesh: str, library: str = SKINS, override: str | None = None, **more: str) -> list:
        files = {"mod/models/sub/m.obj": mesh, "mod/models/sub/a.mtl": library} | {k.replace("__", "/") + ".mtl": v for k, v in more.items()}
        return faces(lambda path: files[path].encode(), "mod/models/sub/m.obj", override)

    def shown(self, mesh: str, library: str = SKINS, **more) -> list[str]:
        return [f.texture for f in self.read(mesh, library, **more)]

    def refuses(self, words: str, mesh: str, library: str = SKINS, **more) -> None:
        with self.assertRaisesRegex((ValueError, KeyError), words):
            self.read(mesh, library, **more)

    # Lines

    def test_blank_lines_tabs_and_unknown_words_are_passed_over(self) -> None:
        self.assertEqual([["v", "1", "2"], ["#", "x"]], list(lines("\n  \n\tv\t1   2 \r\n #  x\n")))
        self.assertEqual(["#a"], self.shown(f"mtllib a.mtl\n\n \t\nl 1 2\nusemtl\ta\n{SQUARE}{FACE}"))

    def test_a_number_sign_begins_a_comment_only_at_the_start(self) -> None:
        self.assertEqual([["a", "#b"]], list(lines("#c d\na #b\n")))

    def test_a_backslash_goes_on_in_the_next_line(self) -> None:
        self.assertEqual([["f", "1", "2", "3"]], list(lines("f 1 \\\n2\\\n3\n")))
        self.assertEqual([["f", "1"], ["g", "2"]], list(lines("f 1\\\n# note\ng 2\n")))
        self.assertEqual([["f", "1"], ["g", "2"]], list(lines("f 1\\\n\ng 2\\")))

    # Materials

    def test_a_material_name_may_have_spaces(self) -> None:
        library = "newmtl Metal Iron\nmap_Kd #iron\nnewmtl Metal  Gold\nmap_Kd #gold\n"
        self.assertEqual(["#iron", "#gold"], self.shown(f"mtllib a.mtl\n{SQUARE}usemtl Metal Iron\n{FACE}usemtl Metal\tGold\n{FACE}", library))
        self.refuses("no material Metal among", f"mtllib a.mtl\n{SQUARE}usemtl Metal\n{FACE}", library)

    def test_a_texture_stands_behind_its_options(self) -> None:
        self.assertEqual({"a": "mod:block/x"}, materials(lambda _: b"newmtl a\nmap_Kd -s 1 1 1 -o 0 0 mod:block/x\n", "a"))

    def test_a_second_material_of_a_name_takes_the_place_of_the_first(self) -> None:
        self.assertEqual({"a": "#z"}, materials(lambda _: b"newmtl a\nmap_Kd #y\nnewmtl a\nmap_Kd #z\n", "a"))
        self.assertEqual({"a": ""}, materials(lambda _: b"newmtl a\nmap_Kd #y\nnewmtl a\n", "a"))

    def test_a_material_without_a_texture_is_refused_where_it_is_used(self) -> None:
        self.assertEqual(["#b"], self.shown(f"mtllib a.mtl\n{SQUARE}usemtl a\nusemtl b\n{FACE}", "newmtl a\nnewmtl b\nmap_Kd #b\n"))
        self.refuses("material a names no texture", f"mtllib a.mtl\n{SQUARE}usemtl a\n{FACE}", "newmtl a\n")
        self.refuses("map_Kd of a names no texture", "mtllib a.mtl\n", "newmtl a\nmap_Kd\n")

    def test_colours_and_values_need_a_material(self) -> None:
        for kind in ("Ka 0 0 0", "Kd 1 1 1", "map_Kd #a", "Ns 3", "d 1"):
            self.refuses(f"{kind.split()[0]} stands before any newmtl", "mtllib a.mtl\n", f"{kind}\n")

    def test_light_and_grey_shade_are_left_out_and_dyes_refused(self) -> None:
        self.assertEqual({"a": "#a"}, materials(lambda _: b"newmtl a\nKa 1 1 1\nKd 0.9 0.9 0.9\nKs 1 0 0\nmap_Ks x\nmap_Ka x\nNs 2\nd 0.5\nTr 0.5\nillum 2\nneoforge_TintIndex -1\nmap_Kd #a\n", "a"))
        for dye in ("Kd 1 0.5 1", "Kd 1 1 1 0.5", "neoforge_TintIndex 0", "forge_TintIndex 1"):
            self.refuses("is dyed by", "mtllib a.mtl\n", f"newmtl a\n{dye}\n")

    def test_a_material_file_lies_beside_the_mesh_or_is_a_full_id(self) -> None:
        use = f"{SQUARE}usemtl a\n{FACE}"
        self.assertEqual(["#deep"], self.shown(f"mtllib in/b.mtl\n{use}", mod__models__sub__in__b="newmtl a\nmap_Kd #deep\n"))
        self.assertEqual(["#far"], self.shown(f"mtllib other:models/b.mtl\n{use}", other__models__b="newmtl a\nmap_Kd #far\n"))
        for name in ("./a.mtl", "../b.mtl", "A.mtl", "in//b.mtl"):   # Minecraft's packs know no such paths
            self.refuses("the game cannot open", f"mtllib {name}\n{use}")

    def test_only_the_last_material_file_counts(self) -> None:
        self.refuses("no material a", f"mtllib a.mtl\nmtllib b.mtl\n{SQUARE}usemtl a\n{FACE}", mod__models__sub__b="newmtl c\nmap_Kd #c\n")
        self.refuses("no material a", f"usemtl a\nmtllib a.mtl\n{SQUARE}{FACE}")

    def test_the_model_may_set_another_material_file(self) -> None:
        self.assertEqual(["#set"], self.shown(f"mtllib missing.mtl\n{SQUARE}usemtl a\n{FACE}", override="b.mtl", mod__models__sub__b="newmtl a\nmap_Kd #set\n"))

    # Corners

    def test_a_corner_is_divided_by_its_fourth_number(self) -> None:
        mesh = "mtllib a.mtl\nusemtl a\nv 2 4 6 2\nv 1 0 0\nv 1 1 0 1 9 9\nf 1 2 3\n"
        self.assertEqual(((1, 2, 3), (1, 0, 0), (1, 1, 0), (1, 1, 0)), self.read(mesh)[0].corners)
        self.refuses("lies nowhere", "v 1 1 1 0\n")
        self.refuses("v needs 3 numbers", "v 1 1\n")

    def test_texture_corners_may_have_one_number_or_three(self) -> None:
        mesh = f"mtllib a.mtl\nusemtl a\n{SQUARE.split('vt')[0]}vt 0.5\nvt 0.25 0.75 9\nf 1/1 2/2 3/1\n"
        self.assertEqual(((0.5, 0), (0.25, 0.75), (0.5, 0), (0.5, 0)), self.read(mesh)[0].uv)

    def test_numbers_below_zero_count_from_the_end_so_far(self) -> None:
        self.assertEqual(self.read(f"mtllib a.mtl\nusemtl a\n{SQUARE}{FACE}"), self.read(f"mtllib a.mtl\nusemtl a\n{SQUARE}f -4/-4 -3/-3 -2/-2 -1/-1\nv 9 9 9\nvt 9 9\n"))

    def test_a_face_may_leave_out_texture_corners_and_normals(self) -> None:
        bare = f"mtllib a.mtl\nusemtl a\n{SQUARE.split('vt')[0]}"
        for face in ("f 1 2 3 4", "f 1/ 2/ 3/ 4/", "f 1//1 2//1 3//1 4//1"):
            self.assertEqual(CORNERS, self.read(f"{bare}{face}\n")[0].uv, face)
        self.assertEqual(((0, 0), (1, 0), (1, 1), (0, 1)), self.read(f"mtllib a.mtl\nusemtl a\n{SQUARE}vn 0 0 1\nf 1/1/1 2/2/1 3/3/1 4/4/1\n")[0].uv)
        self.assertEqual(CORNERS, self.read(f"mtllib a.mtl\nusemtl a\n{SQUARE}f 1 2 3 4\n")[0].uv)
        self.refuses("texture corner nothing", f"mtllib a.mtl\nusemtl a\n{SQUARE}f 1//1 2//1 3//1\n")   # the game fails on it

    def test_a_corner_that_is_not_there(self) -> None:
        for face, what in (("0 2 3", "corner 0 of 4"), ("5 2 3", "corner 5 of 4"), ("-5 2 3", "corner -5 of 4"), ("1/9 2/2 3/3", "texture corner 9 of 4")):
            self.refuses(what, f"mtllib a.mtl\nusemtl a\n{SQUARE}f {face}\n")

    def test_every_face_has_four_corners(self) -> None:
        head = f"mtllib a.mtl\nusemtl a\n{SQUARE}v 0 0.5 0\n"
        self.assertEqual(((0, 0, 0), (1, 0, 0), (1, 1, 0), (1, 1, 0)), self.read(f"{head}f 1/1 2/2 3/3\n")[0].corners)
        five = self.read(f"{head}f 1/1 2/2 3/3 4/4 5/1\n")
        self.assertEqual([((0, 0, 0), (1, 0, 0), (1, 1, 0), (0, 1, 0))], [f.corners for f in five])   # the game drops the fifth
        self.refuses("a face of 2 corners", f"{head}f 1/1 2/2\n")

    def test_dyed_corners_are_refused(self) -> None:
        self.refuses("vc dyes its corners", "vc 1 0 0 1\n")

    # Parts

    def test_faces_before_any_material_are_left_out(self) -> None:
        self.assertEqual(["#a"], self.shown(f"mtllib a.mtl\n{SQUARE}{FACE}usemtl a\n{FACE}"))

    def test_groups_objects_and_smoothing_keep_the_material(self) -> None:
        self.assertEqual(["#a"] * 3, self.shown(f"mtllib a.mtl\n{SQUARE}usemtl a\ng one\n{FACE}o two\n{FACE}s 1\n{FACE}"))
        for kind in ("g", "o", "s", "mtllib"):
            self.refuses(f"{kind} without a name", f"{kind}\n")


class Models(unittest.TestCase):
    def test_a_model_takes_its_parents_mesh_and_unknown_kinds_are_refused(self) -> None:
        obj = {"loader": "neoforge:obj", "model": "minecraft:models/block/m.obj"}
        models = {"own": obj, "child": {"parent": "block/own"}, "boxes": {"elements": []}, "box": {"parent": "block/boxes"}, "bare": {"parent": "builtin/generated"}, "line": {"loader": "neutron:line"},
                  "pieces": {"loader": "neoforge:composite"}, "moved": obj | {"transform": {}}, "hidden": obj | {"visibility": {"o": False}}}
        with tempfile.TemporaryDirectory() as tmp:
            jar = Path(tmp) / "game.jar"
            with zipfile.ZipFile(jar, "w") as z:
                for name, data in models.items():
                    z.writestr(f"assets/minecraft/models/block/{name}.json", json.dumps(data))
                z.writestr("assets/minecraft/models/block/m.obj", f"mtllib m.mtl\n{SQUARE}usemtl a\n{FACE}")
                z.writestr("assets/minecraft/models/block/m.mtl", SKINS)
                z.writestr("assets/minecraft/models/block/up.json", json.dumps(obj | {"flip_v": True}))
            files = GameFiles([jar])
            self.assertEqual([((0, 0), (1, 0), (1, 1), (0, 1)), ((0, 1), (1, 1), (1, 0), (0, 0))], [files.mesh(f"block/{n}")[0].uv for n in ("own", "up")])   # `flip_v` counts them upwards
            self.assertEqual({"own": 1, "child": 1, "boxes": 0, "box": 0, "bare": 0, "line": 0}, {n: len(files.mesh(f"block/{n}")) for n in ("own", "child", "boxes", "box", "bare", "line")})
            both = {"loader": "neoforge:composite", "textures": {"particle": "block/p"}, "children": {
                "a": {"textures": {"s": "block/a"}, "elements": [{"from": [0, 0, 0], "to": [16, 16, 16], "faces": {"south": {"texture": "#s"}, "east": {"texture": "#s"}}}]},
                "b": {"textures": {"s": "#t", "t": "block/b"}, "elements": [{"from": [0, 0, 0], "to": [16, 16, 16], "faces": {"north": {"texture": "#s"}, "east": {"texture": "#s"}}}]}}}
            files._json = lambda *_: both   # type: ignore[method-assign]
            skin, boxes = files._model("block/both")
            self.assertEqual([{"south": "minecraft:block/a", "east": "minecraft:block/a"}, {"north": "minecraft:block/b"}], [{side: _texture(skin, f["texture"]) for side, f in b["faces"].items()} for b in boxes])
            self.assertEqual([], files.mesh("block/both"))
            del files._json
            for name, what in (("pieces", "neoforge:composite"), ("moved", "transform"), ("hidden", "visibility")):
                with self.assertRaisesRegex(ValueError, f"block/{name}: {what} is not drawn here"):
                    files.mesh(f"block/{name}")
            files.jars[0].close()


if __name__ == "__main__":
    unittest.main()
