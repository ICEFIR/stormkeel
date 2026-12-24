"""An invented gun goes through the exporter and is read back as the game reads it: every face where it was, whole tiles, right way round."""
from collections import Counter
import json
from pathlib import Path
import sys
import unittest

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from ship_parts.block_grid import Blocks
from ship_parts.block_mesh import BlockMesh, disc_ring
from ship_parts.game_mesh import faces as read_faces
from ship_parts.game_textures import SIDES, GameFiles, Side
from ship_parts.motion import Node, world_matrices
from ship_parts.part_model import GAME, Look, part_model
from ship_parts.sequence import followers_of_part, joints_of_part, read

WAYS = {"yaw": (-90.0, 90.0), "lift": (0.0, 30.0), "kick": (0.0, 1.5)}


class Plain:
    """Every side of a block shows the texture of its name; the top has one of its own. Honey is clear."""

    def sides(self, block: str) -> dict[str, Side]:
        return {s: Side(f"made:block/{block.partition(':')[2]}{'_top' if s == 'up' else ''}", right, down) for s, (_, right, down) in SIDES.items()}

    def clear(self, block: str) -> bool:
        return "honey" in block


def box(x, y, z, look="made:white") -> BlockMesh:
    m = BlockMesh()
    m.box(x, y, z, look)
    return m


def gun(mirror: str = "") -> tuple[list[Node], dict[str, BlockMesh]]:
    house = box((-2, 2), (-3, 3), (0, 2))
    return [Node("gun", None, "ring", at=(40.5, -7.5, 9.0), mirror=mirror), Node("gun yaw", "gun", "house", axis="z", travel="yaw"),
            Node("gun lamp", "gun yaw", "lamp", at=(0, 2.0, 2.0)), Node("gun guns", "gun yaw", "cradle", at=(-1.5, 0, 1.25), axis="y", travel="lift"),
            *(Node(f"gun barrel {k}", "gun guns", "barrel", at=(0, y, 0), slide=(1.0, 0, 0), travel="kick") for k, y in ((1, -1.5), (2, 1.5)))
            ], {"ring": box((-3, 3), (-3, 3), (-1, 0), "made:dusk"), "house": house, "lamp": box((0, 0.5), (0, 0.5), (0, 0.25), "glow"),
                "cradle": box((-1, 0), (-2, 2), (-0.5, 0.5)), "barrel": box((-9.5, -1), (-0.4, 0.4), (-0.4, 0.4))}


def made(mirror: str = "", **more):
    nodes, meshes = gun(mirror)
    return part_model("gun", nodes, "gun", meshes, {"glow": Look("made:lamp", 15)}, Plain(), WAYS, **more)


def area(corners) -> np.ndarray:
    c = np.array(corners)
    return np.cross(c[1:-1] - c[0], c[2:] - c[0]).sum(0) / 2


class PartModelTest(unittest.TestCase):
    def read(self, model) -> list:
        files = {f"made/models/{k}": v.encode() for k, v in model.files().items()}
        return read_faces(files.__getitem__, f"made/models/{model.name}.obj")

    def skin(self, mesh: BlockMesh | Blocks) -> list:
        """What one mesh alone shows."""
        return part_model("thing", [Node("thing", None, "thing")], "thing", {"thing": mesh}, {}, Plain(), {}).meshes["thing"]

    def test_the_list_says_where_everything_turns(self) -> None:
        said = json.loads(made(points={"muzzle_1": ("gun barrel 1", (-9.5, 0, 0))}).files()["gun.json"])
        parts = {p["name"]: p for p in said["parts"]}
        self.assertEqual(said["foot"], [0, -1, 0])
        self.assertEqual(list(parts), ["base", "yaw", "guns", "barrel_1", "barrel_2"])   # the lamp does not move: it is part of the house
        self.assertEqual(parts["base"], {"name": "base", "parent": None, "mesh": "ring", "faces": 96, "hinge": [0, 0, 0]})
        self.assertEqual(parts["yaw"], {"name": "yaw", "parent": "base", "mesh": "house", "faces": len(made().meshes["house"]), "hinge": [0, 0, 0], "axis": [0, 1, 0], "turn": [-90, 90]})
        self.assertEqual(parts["guns"], {"name": "guns", "parent": "yaw", "mesh": "cradle", "faces": len(made().meshes["cradle"]), "hinge": [0, 1.25, -1.5], "axis": [1, 0, 0], "turn": [0, 30]})
        self.assertEqual(parts["barrel_2"], {"name": "barrel_2", "parent": "guns", "mesh": "barrel", "faces": len(made().meshes["barrel"]), "hinge": [1.5, 1.25, -1.5], "axis": [0, 0, 1], "slide": [0, 1.5]})
        self.assertEqual(said["points"], [{"name": "muzzle_1", "part": "barrel_1", "at": [-1.5, 1.25, -11]}])
        self.assertIn({"part": "guns", "from": [-2, 0.75, -2.5], "to": [2, 1.75, -1.5]}, said["boxes"])

    def test_the_game_reads_back_the_same_skin(self) -> None:
        model = made()
        found = self.read(model)
        self.assertEqual(len(found), sum(map(len, model.meshes.values())))   # a barrel used twice is written once
        self.assertEqual(model.drawn(), len(found) + len(model.meshes["barrel"]))
        for f in found:
            uv = np.array(f.uv)
            self.assertTrue((uv >= 0).all() and (uv <= 1).all())
            self.assertAlmostEqual(np.linalg.norm(area(f.corners)), np.linalg.norm(area([(*p, 0) for p in f.uv])), 4)   # a tile is a block: never stretched
        self.assertAlmostEqual(sum(np.linalg.norm(area(f.corners)) for f in found if "white" in f.texture),
                               (24 * 2 + 8 * 2 + 12 * 2) + (4 * 2 + 1 * 2 + 4 * 2) + (8.5 * 0.8 * 4 + 0.64 * 2), 3)
        self.assertAlmostEqual(sum(np.linalg.norm(area(f.corners)) for f in found if "lamp" in f.texture), 0.25 + 4 * 0.125, 3)   # it hides its own foot on the house, but no whole tile there

    def test_faces_look_outward_mirrored_or_not(self) -> None:
        for mirror in ("", "y", "z", "yz"):
            for keep in (False, True):
                model = made(mirror, mirrored=keep)
                for name in ("ring", "cradle", "barrel"):
                    mid = np.concatenate([f.corners for f in model.meshes[name]])
                    mid = (mid.min(0) + mid.max(0)) / 2
                    for f in model.meshes[name]:
                        self.assertGreater(area(f.corners) @ (f.corners.mean(0) - mid), 0, f"{name} {mirror} {keep}")

    def test_a_pose_in_the_game_is_the_pose_of_the_ship(self) -> None:
        """Turned by the file's own words, every barrel stands where the ship's nodes put it, on every side of her."""
        pose = {"gun yaw": 40.0, "gun guns": 25.0, "gun barrel 1": 1.2}
        for mirror in ("", "y", "z", "yz"):
            nodes, meshes = gun(mirror)
            model = made(mirror, mirrored=True)
            values = {"yaw": 40.0, "guns": 25.0, "barrel_1": 1.2}
            placed: dict[str, np.ndarray] = {None: np.eye(4)}
            hinges = {None: np.zeros(3)}
            for p in model.parts:
                hinge, m = np.array(p["hinge"]), np.eye(4)
                m[:3, 3] = hinge - hinges[p["parent"]]
                k = np.array(p.get("axis", (0, 0, 0)), float)
                if "turn" in p:
                    a, x = np.radians(values.get(p["name"], 0)), np.array([[0, -k[2], k[1]], [k[2], 0, -k[0]], [-k[1], k[0], 0]])
                    m[:3, :3] = np.eye(3) + np.sin(a) * x + (1 - np.cos(a)) * x @ x
                elif "slide" in p:
                    m[:3, 3] += k * values.get(p["name"], 0)
                placed[p["name"]], hinges[p["name"]] = placed[p["parent"]] @ m, hinge
            world = world_matrices(nodes, pose)["gun barrel 1"]
            want = np.array([[-9.5, 0.4, 0.4], [-1, -0.4, 0.4]]) @ world[:3, :3].T + world[:3, 3] - nodes[0].at
            mesh = np.concatenate([f.corners for f in model.meshes["barrel"]])
            got = mesh @ placed["barrel_1"][:3, :3].T + placed["barrel_1"][:3, 3]
            for p in want[:, GAME]:
                self.assertLess(np.linalg.norm(got - p, axis=1).min(), 1e-4, mirror)

    def test_what_nobody_sees_is_left_out(self) -> None:
        m = box((0, 2), (0, 1), (0, 1))
        m.box((2, 3), (0, 1), (0, 1), "made:dusk")
        m.box((0.2, 0.8), (0.2, 0.8), (0.2, 0.8), "made:dusk")
        count = Counter(f.texture.removesuffix("_top") for f in self.skin(m))
        self.assertEqual(count, {"made:block/white": 9, "made:block/dusk": 5})
        for gap, seen in ((0.0, 0), (0.02, 2)):   # two halves hide the ends of the tile between them together, unless they leave a slit
            m = box((0, 1), (0, 1), (0, 1))
            for x in ((1, 2), (-1, 0)):
                m.box(x, (0, 0.5 - gap), (0, 1), "made:dusk")
                m.box(x, (0.5, 1), (0, 1), "made:dusk")
            self.assertEqual(sum(f.texture == "made:block/white" and abs(area(f.corners)[2]) > 0.1 for f in self.skin(m)), seen)

    def test_a_round_end_is_not_drawn_in_splinters(self) -> None:
        m = BlockMesh()
        m.prism(disc_ring(4.0, 24), (0, 1), "made:white")
        out = self.skin(m)
        up = [f for f in out if area(f.corners)[1] > 1e-6]
        self.assertLessEqual(max(len(f.corners) for f in out), 4)
        self.assertAlmostEqual(sum(area(f.corners)[1] for f in up), 0.5 * 24 * 16 * np.sin(2 * np.pi / 24), 4)
        self.assertLess(len(up), 32 + 2 * 28)   # 32 whole tiles, and no more than two pieces for one on the rim

    def test_a_grid_of_blocks_looks_like_its_blocks(self) -> None:
        g = Blocks()
        for x in range(3):
            for y in range(3):
                for z in range(3):
                    g.put(x, y, z, "white")
        g.put(3, 0, 0, "dusk")
        g.put(0, 0, 3, "white", "slab")
        model = part_model("thing", [Node("thing", None, "grid")], "thing", {"grid": g}, {}, Plain(), {})
        area_of = Counter()
        for f in model.meshes["grid"]:
            area_of[f.texture.removesuffix("_top")] += np.linalg.norm(area(f.corners))
        self.assertAlmostEqual(area_of["made:block/dusk_rib"], 5)
        self.assertAlmostEqual(area_of["made:block/white_ceramic"], 6 * 9 - 2)   # less what the dark block and the slab hide
        self.assertAlmostEqual(area_of["made:block/white_ceramic_slab[type=bottom]"], 1 + 4 * 0.5)   # its own foot is hidden
        self.assertEqual(model.parts[0]["faces"], 5 + 6 * 9 - 2 + 5)

    def test_one_sees_through_glass(self) -> None:
        for deep in (1, 2):   # also through glass that has no face of its own
            g = Blocks()
            g.put(0, 0, 0, "white")
            for k in range(deep):
                g.put(1 + k, 0, 0, "honey")
            count = Counter(f.texture.removesuffix("_top") for f in self.skin(g))
            self.assertEqual(count["made:block/white_ceramic"], 6)
            self.assertEqual(count["made:block/honeyglass"], 4 * deep + 1)   # none between two of a kind, none against the wall
        m = box((0, 1), (0, 1), (0, 1))
        m.box((1, 2), (0, 1), (0, 1), "made:honey")
        self.assertEqual(Counter(f.texture.removesuffix("_top") for f in self.skin(m)), {"made:block/white": 6, "made:block/honey": 5})
        model = part_model("thing", [Node("thing", None, "grid")], "thing", {"grid": g}, {}, Plain(), {})
        self.assertEqual(json.loads(model.files()["thing.json"])["clear"], ["honeyglass", "honeyglass_top"])
        with self.assertRaisesRegex(ValueError, "hand over the grid"):
            self.skin(g.mesh(exact=True))

    def test_the_real_pictures_say_what_is_clear(self) -> None:
        try:
            files = GameFiles()
            files.sides("neutron:honeyglass")
        except FileNotFoundError:
            self.skipTest("the game is not installed here")
        self.assertTrue(files.clear("neutron:honeyglass"))
        self.assertFalse(files.clear("neutron:white_ceramic"))

    def test_joints_that_cannot_be_are_refused_by_name(self) -> None:
        def with_(*more, way=(0.0, 1.0)):
            part_model("gun", [Node("gun", None, "box"), *more], "gun", {"box": box((0, 1), (0, 1), (0, 1))}, {}, Plain(), {"go": way})

        with self.assertRaisesRegex(ValueError, "a hangs on itself, by way of b"):
            with_(Node("a", "b"), Node("b", "a"))
        with self.assertRaisesRegex(KeyError, "a hangs on 'nobody'"):
            with_(Node("a", "nobody"))
        for bad in ((0, 0, 0), (float("nan"), 0, 1)):
            with self.assertRaisesRegex(ValueError, "tray slides nowhere"):
                with_(Node("tray", "gun", "box", slide=bad, travel="go"))
        with self.assertRaisesRegex(ValueError, "tray moves, but says neither"):
            with_(Node("tray", "gun", "box", travel="go"))
        for way in ((1.0, 0.0), (0.0, float("inf"))):
            with self.assertRaisesRegex(ValueError, "tray cannot go"):
                with_(Node("tray", "gun", "box", axis="z", travel="go"), way=way)

    def test_nobody_walks_through_a_part_at_an_angle(self) -> None:
        nodes = [Node("ship", None, "base"), Node("boom", "ship", "base", at=(9.0, 0, 0), axis="x", travel="go"), Node("mark", "boom", at=(-9.0, 1.0, 1.0)), Node("rod", "ship", "rod", axis="x", aim="mark")]
        meshes = {"base": box((-1, 1), (-1, 1), (-1, 0)), "rod": box((-1, 1), (-1, 1), (0, 1))}
        for spans in (None, {"rod": [((-1, -1, 0), (1, 1, 1))]}):
            model = part_model("ship", nodes, "ship", meshes, {}, Plain(), {"go": (0, 90)}, boxes=spans)
            rod = next(p for p in model.parts if p["name"] == "rod")
            self.assertEqual(rod["aim"], {"part": "boom", "at": [1, 1, 0], "axis": [0, 0, 1]})   # the place it points at, not the hinge of what carries it
            for p in model.parts:
                boxes = [(np.array(b["from"]), np.array(b["to"])) for b in model.boxes if b["part"] == p["name"]]
                for f in model.meshes[p["mesh"]]:
                    for at in f.corners + p["hinge"]:
                        self.assertTrue(any((at >= low - 1e-4).all() and (at <= high + 1e-4).all() for low, high in boxes), f"{p['name']} {at}")
        with self.assertRaisesRegex(ValueError, "people would (walk|fall) through rod"):
            part_model("ship", nodes, "ship", meshes, {}, Plain(), {"go": (0, 90)}, boxes={"rod": [((-1, -1, 0), (0, 0, 1))]})

    def test_nobody_falls_through_a_deck(self) -> None:
        def deck(*spans, mesh=box((0, 3), (0, 2), (0, 1)), **more):
            return part_model("deck", [Node("deck", None, "deck")], "deck", {"deck": mesh}, {}, Plain(), {}, boxes={"deck": spans} if spans else None, **more)

        with self.assertRaisesRegex(ValueError, "people would fall through deck"):   # every corner of a tile is near a box, the middle is not
            deck(((0, 0, 0), (0.5, 2, 1)), ((2.5, 0, 0), (3, 2, 1)))
        for gap in np.arange(0.6, 1.5, 0.1):   # as wide as a player, wherever it lies
            for at in np.arange(0.2, 1.4, 0.07):
                with self.assertRaisesRegex(ValueError, "fall through"):
                    deck(((0, 0, 0), (at, 2, 1)), ((at + gap, 0, 0), (3, 2, 1)))
        deck(((0, 0, 0), (1.4, 2, 1)), ((1.6, 0, 0), (3, 2, 1)))
        with self.assertRaisesRegex(ValueError, "fall through"):   # the floor lies a quarter under what one sees
            deck(((0, 0, 0), (3, 2, 0.75)))
        with self.assertRaisesRegex(ValueError, "walk through"):   # a wall may stand out by half a block, but not in its middle by more
            deck(((0, 0, 0), (3, 2, 0.4)), ((0, 0, 3.6), (3, 2, 4)), mesh=box((0, 3), (0, 2), (0, 4)))
        for steep, floor in ((59.0, True), (60.0, True), (60.005, True), (61.0, False)):   # 60 degrees is still a floor, however it is rounded
            slope = BlockMesh()
            slope.solid([(x, y, z) for z in (0, 1) for x, y in ((0, 0), (1, 0), (1, 2), (0, 2))], "made:white")
            rise = np.tan(np.radians(steep))
            slope = slope.mapped(lambda g: g + g[..., :1] * np.array([0.0, 0.0, rise]))
            low = [((k / 40, 0, k / 40 * rise - 0.5), ((k + 1) / 40, 2, k / 40 * rise + 0.75)) for k in range(40)]   # the skin stands out by a quarter and a little
            if floor:
                with self.assertRaisesRegex(ValueError, "would fall through"):
                    deck(*low, mesh=slope)
            else:
                deck(*low, mesh=slope)
        self.assertEqual(deck().boxes, [{"part": "base", "from": [0, 0, 0], "to": [2, 1, 3]}])

    def test_a_part_may_be_out_of_reach_on_purpose(self) -> None:
        said = json.loads(made(untouched=["gun barrel 1"]).files()["gun.json"])
        self.assertEqual([p["name"] for p in said["parts"] if p.get("touch") == "none"], ["barrel_1"])
        self.assertEqual({b["part"] for b in said["boxes"]}, {"base", "yaw", "guns", "barrel_2"})
        for wrong in ({"untouched": ["gun lamp"]}, {"untouched": ["gun yaw"], "boxes": {"gun yaw": [((-2, -3, 0), (2, 3, 2))]}}):
            with self.assertRaisesRegex(ValueError, "cannot be left untouched"):
                made(**wrong)

    def test_a_part_of_glass_alone_is_drawn(self) -> None:
        g = Blocks()
        g.put(0, 0, 0, "honey")
        self.assertEqual(len(self.skin(g)), 6)
        nodes = [Node("ship", None, "base"), Node("pane", "ship", "glass", at=(0, 0, 1.0), axis="x", travel="go")]
        model = part_model("ship", nodes, "ship", {"base": box((0, 1), (0, 1), (0, 1)), "glass": g}, {}, Plain(), {"go": (0, 90)})
        self.assertEqual([p["faces"] for p in model.parts], [6, 6])

    def test_a_link_on_its_own_part_is_part_of_it(self) -> None:
        """A wheel whose rim is drawn as links that point at the wheel itself, one of them standing on another."""
        nodes = [Node("bed", None, "bed"), Node("wheel", "bed", "hub", at=(0, 0, 3.0), axis="y", travel="spin"), Node("wheel mark", "wheel", at=(0, 0, 2.0)),
                 Node("spoke", "wheel", "spoke", axis="y", aim="wheel mark"), Node("tooth", "spoke", "tooth", at=(0, 0, 1.0), axis="y", aim="wheel mark"),
                 Node("rod", "bed", "spoke", at=(5.0, 0, 3.0), axis="y", aim="wheel mark")]
        meshes = {"bed": box((-1, 6), (-1, 1), (0, 1)), "hub": box((-0.5, 0.5), (-0.5, 0.5), (-0.5, 0.5)), "spoke": box((-0.1, 0.1), (-0.1, 0.1), (0, 1)), "tooth": box((-0.2, 0.2), (-0.2, 0.2), (0, 0.5))}
        make = lambda **more: part_model("works", nodes, "bed", meshes, {}, Plain(), {"spin": (-180, 180)}, **more)
        model = make()
        self.assertEqual([p["name"] for p in model.parts], ["base", "wheel", "rod"])   # the rod stands on the bed and points at the wheel: it moves
        reach = np.concatenate([f.corners for f in model.meshes["hub"]])
        self.assertAlmostEqual(reach[:, 1].max(), 1.5)
        self.assertEqual(make(untouched=["wheel", "spoke", "tooth"]).parts[1]["touch"], "none")
        with self.assertRaisesRegex(ValueError, "'spoke' cannot be left untouched"):
            make(untouched=["spoke"])

    def test_what_is_shown_only_at_times_is_a_part_of_its_own(self) -> None:
        nodes = [Node("bed", None, "box"), Node("heat", "bed", None, slide=(0, 0, 2.0), travel="slip"), Node("raw", "bed", "box", at=(0, 0, 3.0)), Node("rib", "raw", "box", at=(0, 0, 1.0)),
                 Node("gun", "bed", "box", at=(0, 0, 3.0)), Node("still", "bed", "box", at=(5.0, 0, 0))]
        make = lambda shown: part_model("works", nodes, "bed", {"box": box((0, 1), (0, 1), (0, 1))}, {}, Plain(), {"slip": (0, 2)}, shown=shown)
        model = make({"raw": ("heat", 0.5, 1), "gun": ("heat", 1)})
        said = json.loads(model.files()["works.json"])
        self.assertEqual(said["shown"], {"raw": ["heat", 1, 2], "gun": ["heat", 2]})   # slides in blocks
        self.assertEqual([p["name"] for p in said["parts"]], ["base", "heat", "raw", "gun"])   # the rib goes with the raw one
        self.assertEqual({b["part"] for b in said["boxes"]}, {"base", "raw", "gun"})
        self.assertNotIn("shown", json.loads(make(None).files()["works.json"]))
        for wrong, word in (({"nobody": ("heat", 0, 1)}, "'nobody' is not on bed"), ({"raw": ("still", 0, 1)}, "'still' is no joint"), ({"raw": ("heat", 1, 1)}, "a value to a higher one"), ({"raw": ("heat", 1, 3)}, "goes from 0 to 2"),
                            ({"raw": ("heat", 3)}, "goes from 0 to 2"), ({"raw": ("heat", float("nan"))}, "a value to a higher one"), ({"bed": ("heat", 1)}, "carries all")):
            with self.subTest(wrong=wrong), self.assertRaisesRegex((ValueError, KeyError), word):
                make(wrong)

    def test_glass_of_placed_blocks_is_one_pane(self) -> None:
        """Against a plain look at each face: which of the eight beside it are the same glass, with none of it before them."""
        glass = Blocks()
        for x, y, z in [(0, 0, 0), (1, 0, 0), (2, 0, 0), (0, 0, 1), (1, 0, 1), (2, 0, 1), (0, 1, 0), (0, 1, 1), (0, 0, 2), (2, 1, 1), (4, 0, 0), (5, 0, 1)]:
            glass.put(x, y, z, "clearglass")
        glass.put(8, 0, 0, "faeglass")
        model = part_model("cabin", [Node("cabin", None, "glass")], "cabin", {"glass": glass}, {}, Plain(), {}, untouched=[])
        there = {c for c, b in glass.cells.items() if b.kind == "clearglass"}
        seen = Counter()
        for f in (f for faces in model.meshes.values() for f in faces if "clearglass" in f.texture):
            corners = f.corners[:, np.argsort(GAME)]
            n = np.cross(corners[1] - corners[0], corners[2] - corners[1])
            n = (n / np.linalg.norm(n)).round().astype(int)
            side = next(s for s, (out, _, _) in SIDES.items() if tuple(np.array(out)[np.argsort(GAME)]) == tuple(n))
            right, down = (np.array(v)[np.argsort(GAME)] for v in SIDES[side][1:])
            cell = np.floor(corners.mean(0) - n * 0.5).astype(int)
            runs = lambda step: tuple(cell + step) in there and tuple(cell + step + n) not in there
            ways = dict(up=runs(-down), right=runs(right), down=runs(down), left=runs(-right))
            bits = [*ways.values(), *(ways[a] and ways[b] and runs(p + q) for a, b, p, q in (("up", "right", -down, right), ("down", "right", down, right), ("down", "left", down, -right), ("up", "left", -down, -right)))]
            tile = sum(yes << k for k, yes in enumerate(bits))
            self.assertEqual(f.texture, f"made:block/clearglass{'_top' if side == 'up' else ''}_joined")
            np.testing.assert_allclose(f.uv.min(0), [tile % 16 / 16, tile // 16 / 16], atol=1e-6, err_msg=f"{side} of {cell}")
            np.testing.assert_allclose(f.uv.max(0), [(tile % 16 + 1) / 16, (tile // 16 + 1) / 16], atol=1e-6)
            seen[tuple(cell), side] += 1
        self.assertEqual(set(seen.values()), {1})
        self.assertEqual(len(seen), sum(tuple(np.array(c) + np.array(out)[np.argsort(GAME)]) not in there for c in there for out, _, _ in SIDES.values()))
        self.assertTrue(any(f.texture.startswith("made:block/faeglass") and not f.texture.endswith("_joined") for faces in model.meshes.values() for f in faces), "other glass keeps its frame")

    def test_what_follows_what_stands_in_the_file(self) -> None:
        nodes = [Node("bed", None, "box"), Node("wheel", "bed", "box", at=(0, 0, 3.0), axis="y", travel="spin"), Node("pinion", "bed", "box", at=(3.0, 0, 3.0), axis="y", travel="spin"),
                 Node("rack", "bed", "box", at=(6.0, 0, 3.0), slide=(2.0, 0, 0), travel="slip"), Node("head", "bed", "box", at=(9.0, 0, 3.0), slide=(0, 0, 0.5), travel="slip")]
        make = lambda geared: part_model("works", nodes, "bed", {"box": box((0, 1), (0, 1), (0, 1))}, {}, Plain(), {"spin": (-180, 180), "slip": (-1, 1)}, geared=geared)
        crank = [(-180, 1.0), (0, 0.0), (90, -0.5), (180, 1.0)]
        said = json.loads(make({"pinion": ("wheel", -1.75), "rack": ("pinion", 0.01), "head": ("wheel", crank)}).files()["works.json"])["geared"]
        self.assertEqual(said, {"pinion": ["wheel", -1.75], "rack": ["pinion", 0.02], "head": ["wheel", [[-180, 0.5], [0, 0], [90, -0.25], [180, 0.5]]]})   # slides in blocks
        self.assertEqual(json.loads(make({"head": ("rack", 1.0)}).files()["works.json"])["geared"], {"head": ["rack", 0.25]})
        self.assertEqual(json.loads(make(None).files()["works.json"])["geared"], {})
        for wrong, word in (({"pinion": ("wheel", 1.0), "wheel": ("pinion", 1.0)}, "follows itself"), ({"pinion": ("pinion", 1.0)}, "follows itself"), ({"pinion": ("nobody", 1.0)}, "'nobody' is no joint"),
                            ({"bed": ("wheel", 1.0)}, "'bed' is no joint"), ({"head": ("wheel", [(0, 0), (0, 1)])}, "rising"), ({"head": ("wheel", [(0, 0)])}, "two corners"),
                            ({"head": ("wheel", [(-90, 0), (90, 1)])}, "not at rest"), ({"head": ("wheel", [(10, 0), (90, 1)])}, "not at rest"), ({"pinion": ("wheel", float("nan"))}, "no number")):
            with self.subTest(word=word, wrong=wrong), self.assertRaisesRegex((KeyError, ValueError), word):
                make(wrong)

    def test_a_slope_keeps_whole_tiles(self) -> None:
        m = BlockMesh()
        m.prism([(0, 0), (3, 0), (0, 3)], (0, 1), "made:white")
        out = self.skin(m)
        slope = [f for f in out if abs(area(f.corners)[0]) > 1e-6 and abs(area(f.corners)[2]) > 1e-6]
        self.assertAlmostEqual(sum(np.linalg.norm(area(f.corners)) for f in slope), 3 * 2**0.5, 5)
        for f in out:
            self.assertLessEqual(np.linalg.norm(f.corners[:, None] - f.corners[None], axis=2).max(), 2**0.5 + 1e-6)
            self.assertAlmostEqual(np.linalg.norm(area(f.corners)), np.linalg.norm(area(np.column_stack([f.uv, np.zeros(len(f.uv))]))), 5)

    def test_a_spot_shows_one_drawing_whole_and_upright_on_every_face(self) -> None:
        """Also where the model keeps the mirror image of its root, and on a part that is mirrored on another."""
        spot = (0.25, 0.5, 0.75, 1.0)
        looks, stone = {"stone": Look("made:white", 3, "made:block/stone", spot)}, box((0, 1.3), (0, 0.7), (0, 2.6), "stone")
        for mirror in ("", "y", "z", "yz"):
            root = [Node("thing", None, "stone", mirror=mirror)]
            for nodes, mirrored in ((root, False), (root, True), ([Node("thing", None), Node("child", "thing", "stone", mirror=mirror)], False)):
                with self.subTest(mirror=mirror, mirrored=mirrored, parts=len(nodes)):
                    (faces,) = filter(None, part_model("thing", nodes, "thing", {"stone": stone}, looks, Plain(), {}, mirrored=mirrored).meshes.values())
                    self.assertEqual((len(faces), {(f.texture, f.light) for f in faces}), (6, {("made:block/stone", 3)}))
                    for f in faces:
                        self.assertEqual((*f.uv.min(0), *f.uv.max(0)), spot)
                        out = area(f.corners) / np.linalg.norm(area(f.corners))
                        across, down = (f.corners[f.uv[:, k] == spot[k + 2]].mean(0) - f.corners[f.uv[:, k] == spot[k]].mean(0) for k in (0, 1))
                        np.testing.assert_allclose(np.cross(down, across) / np.linalg.norm(np.cross(down, across)), out, atol=1e-9)   # seen from outside it is not mirrored
                        if abs(out[1]) < 0.5:
                            self.assertLess(down[1], -2.5)   # and it stands

    def test_a_joined_picture_goes_on_over_several_blocks(self) -> None:
        faces = part_model("thing", [Node("thing", None, "thing")], "thing", {"thing": box((0, 6), (0, 1), (0, 1), "plate")}, {"plate": Look("made:white", span=4)}, Plain(), {}).meshes["thing"]
        top = [f for f in faces if area(f.corners)[1] > 1e-6]
        self.assertEqual(len(top), 2)   # six blocks long: one picture and a half
        for f in top:
            self.assertAlmostEqual(np.linalg.norm(area(f.corners)), 16 * np.linalg.norm(area([(*p, 0) for p in f.uv])), 6)

    def test_a_picture_over_a_place_refuses_a_face_beside_it(self) -> None:
        look = Look("made:white", over=((0, 0, 1), (2, 0, 0), (0, 0, -1)))
        faces = lambda wide: part_model("thing", [Node("thing", None, "thing")], "thing", {"thing": box((0, wide), (0, 1), (0, 1), "sheet")}, {"sheet": look}, Plain(), {}).meshes["thing"]
        self.assertEqual({(round(float(u), 3), round(float(v), 3)) for f in faces(1) for u, v in f.uv}, {(0, 0), (0.5, 0), (0, 1), (0.5, 1)})
        with self.assertRaisesRegex(ValueError, "lies beside the picture"):
            faces(3)

    def test_what_cannot_be_is_refused(self) -> None:
        nodes, meshes = gun()
        with self.assertRaisesRegex(ValueError, "gun needs 96 faces, and a part may have 20"):
            made(most=20)
        with self.assertRaisesRegex(KeyError, "'glow'"):
            part_model("gun", nodes, "gun", meshes, {}, Plain(), WAYS)
        with self.assertRaisesRegex(KeyError, "'kick'"):
            part_model("gun", nodes, "gun", meshes, {"glow": Look("made:lamp")}, Plain(), {k: v for k, v in WAYS.items() if k != "kick"})
        with self.assertRaisesRegex(ValueError, "Big Gun"):
            part_model("Big Gun", nodes, "gun", meshes, {}, Plain(), WAYS)
        with self.assertRaisesRegex(KeyError, "not on gun"):
            made(points={"muzzle": ("cannon", (0, 0, 0))})

    def test_a_loop_of_two_cogs_closes_with_the_ratio_in_the_file(self) -> None:
        """14 teeth and 9: nine turns of the large one, fourteen of the small one."""
        nodes = [Node("cogs", None, "bed"), Node("cogs large", "cogs", "wheel", at=(0, 0, 3), axis="x", travel="large"), Node("cogs small", "cogs", "wheel", at=(0, 6, 3), axis="x", travel="small")]
        ways = {"large": (-180.0, 180.0), "small": (-180.0, 180.0)}
        model = part_model("cogs", nodes, "cogs", {"bed": box((-1, 1), (-1, 7), (0, 1)), "wheel": box((-1, 1), (-1, 1), (-1, 1))}, {}, Plain(), ways, geared={"cogs small": ("cogs large", -14 / 9)})
        part = json.loads(model.files()["cogs.json"])
        turn = {"name": "turn", "start": 0, "length": 1350, "moves": [{"joint": "large", "from": 0, "to": 3240, "start": 0, "length": 1350, "curve": "even"}]}
        data = {"format": 1, "machine": "cogs", "rest": {"large": 0}, "sequences": {"turn": {"length": 1350, "loop": True, "steps": [turn]}}}
        self.assertAlmostEqual(read(data, joints_of_part(part), followers=followers_of_part(part)).sequences["turn"].end()["small"], -5040, 6)

    def test_a_thing_that_is_carried_counts_from_its_middle(self) -> None:
        shell = lambda y: box((38, 39), (y, y + 0.5), (12, 12.5), "made:brass")
        model = made(things={"shell 1": shell(-9), "shell 2": shell(-6)})
        one, two = json.loads(model.files()["gun.json"])["things"]
        self.assertEqual((one["name"], one["mesh"], two["mesh"]), ("shell 1", "shell_1", "shell_1"), "two that look the same are one mesh")
        self.assertEqual((one["at"], two["at"]), ([-1.25, 3.25, -2.0], [1.75, 3.25, -2.0]))
        corners = np.concatenate([f.corners for f in model.meshes["shell_1"]])
        np.testing.assert_allclose((corners.min(0), corners.max(0)), ((-0.25, -0.25, -0.5), (0.25, 0.25, 0.5)))
        for mirror in ("", "y"):     # the skin looks outward on either side of the ship
            faces = made(mirror, things={"shell": shell(-9)}).meshes["shell"]
            self.assertAlmostEqual(sum(float(area(f.corners) @ f.corners[0]) for f in faces) / 3, 0.25, places=5)
        for wrong in ({" ": shell(-9)}, {"x" * 65: shell(-9)}, {f"shell {k}": shell(-9) for k in range(65)}):
            with self.assertRaisesRegex(ValueError, "may carry 64 things"):
                made(things=wrong)
        self.assertNotIn('"things"', made().files()["gun.json"])

    def test_light_stands_in_the_materials(self) -> None:
        library = made().files()["gun.mtl"]
        self.assertIn("newmtl lamp_light_15\nKa 1 1 1\nKd 1 1 1\nmap_Kd made:block/lamp\n", library)
        self.assertIn("newmtl white\nKa 0 0 0\n", library)


if __name__ == "__main__":
    unittest.main()
