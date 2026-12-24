"""The fae cherry: trees that can be built piece by piece, shelves that join, and nothing that flickers."""
from __future__ import annotations

import functools
import itertools
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import fae_cherry
import fae_decor
import fae_flora

MODELS = functools.cache(fae_cherry.models)
SIDE = {"up": (1, 1), "down": (1, 0), "south": (2, 1), "north": (2, 0), "east": (0, 1), "west": (0, 0)}


def picked(choice: dict | list[dict], n: int) -> dict:
    return choice[n % len(choice)] if isinstance(choice, list) else choice


def placed(kind: fae_cherry.Kind, tree: dict, at: tuple[int, int, int], roll: int = 0) -> list[tuple[dict, int]]:
    """The models of one block of a tree with their quarter turns, as the blockstate picks them; every `roll` picks others."""
    models = MODELS()
    what, way = tree[at]
    if what != "shelf":
        return [(models[f"{kind.id}_trunk_{what}"], fae_flora.EAST[way] // 90)]
    joins = {side: str(tuple(a + b for a, b in zip(at, step)) in tree).lower() for side, step in fae_cherry.STEPS.items()}
    return [(models[use["model"].split("/")[1]], use.get("y", 0) // 90) for n, row in enumerate(fae_cherry.shelf_state(kind)["multipart"]) if all(joins[k] == v for k, v in row.get("when", {}).items()) for use in [picked(row["apply"], roll and roll + n + at[0] * 7 + at[1] * 3 + at[2] * 5)]]


def drawn(kind: fae_cherry.Kind, tree: dict, at: tuple[int, int, int]) -> float:
    """How many faces the models of a block have, on average over the pictures from which the game picks."""
    models, (what, _) = MODELS(), tree[at]
    size = lambda name: sum(len(e["faces"]) for e in models[name]["elements"])
    if what != "shelf":
        return size(f"{kind.id}_trunk_{what}")
    joins = {side: str(tuple(a + b for a, b in zip(at, step)) in tree).lower() for side, step in fae_cherry.STEPS.items()}
    rows = [row["apply"] if isinstance(row["apply"], list) else [row["apply"]] for row in fae_cherry.shelf_state(kind)["multipart"] if all(joins[k] == v for k, v in row.get("when", {}).items())]
    return sum(sum(size(use["model"].split("/")[1]) * use.get("weight", 1) for use in row) / sum(use.get("weight", 1) for use in row) for row in rows)


def faces(tree: dict, at: tuple[int, int, int], parts: list[tuple[dict, int]]) -> list[tuple]:
    """Every drawn face square to the grid: its side, where its plane lies, its rectangle and its part of the picture."""
    out = []
    for model, turns in parts:
        for e in model["elements"]:
            if "rotation" in e:
                continue
            for side, face in e["faces"].items():
                (x0, y0, z0), (x1, y1, z1), now = e["from"], e["to"], side
                for _ in range(turns):
                    x0, x1, z0, z1, now = 16 - z1, 16 - z0, x0, x1, fae_flora.TURN[now]
                step = fae_cherry.STEPS[now]
                if "cullface" in face and tree.get(tuple(a + b for a, b in zip(at, step)), ("",))[0] == "shelf":
                    continue
                axis, far = SIDE[now]
                lo, hi = [c + 16 * a for c, a in zip((x0, y0, z0), at)], [c + 16 * a for c, a in zip((x1, y1, z1), at)]
                out.append((now, (hi if far else lo)[axis], lo, hi, axis))
    return out


class FaeCherryTest(unittest.TestCase):
    def test_written_and_read_beside_the_other_tables(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "assets-src").mkdir()
            tables = (fae_flora, fae_decor, fae_cherry)
            for table in tables:
                table.write(root)
            self.assertEqual([e for table in tables for e in table.check(root)], [])
            owned = [set(table.owned().files) for table in tables]
            self.assertFalse(owned[0] & owned[2] or owned[1] & owned[2])

    def test_trees_hold_together_and_fit_their_order(self) -> None:
        self.assertGreaterEqual(len(fae_cherry.TREES), 4)
        for name in fae_cherry.TREES:
            tree = fae_cherry.grown(name)
            self.assertEqual(tree[0, 0, 0], ("foot", "east"), name)
            self.assertEqual([at for at, piece in tree.items() if piece[0] == "foot"], [(0, 0, 0)], name)
            height = 1 + max(y for _, y, _ in tree)
            self.assertTrue(8 <= height <= 10 if name == "tall" else 4 <= height <= 7, f"{name}: {height}")
            for (x, y, z), (what, way) in tree.items():
                if what == "lean":
                    a, _, c = fae_cherry.STEPS[way]
                    self.assertEqual(tree.get((x + a, y + 1, z + c)), ("land", way), f"{name}: what leans at {x, y, z} must land")
            reached, todo = {(0, 0, 0)}, [(0, 0, 0)]
            while todo:   # a leaning piece and the limbs of a fork touch the next one across an edge
                x, y, z = todo.pop()
                near = [(x + a, y + b, z + c) for a, b, c in itertools.product((-1, 0, 1), repeat=3) if abs(a) + abs(b) + abs(c) == 1 or tree[x, y, z] == ("lean", next((w for w, s in fae_cherry.STEPS.items() if s == (a, 0, c)), "")) and b == 1
                        or tree[x, y, z][0] == "fork" and b == 1 and abs(a) + abs(c) == 1 and (a != 0) == (tree[x, y, z][1] in ("east", "west"))]
                new = {n for n in near if n in tree} - reached
                reached |= new
                todo += new
            self.assertEqual(set(tree) - reached, set(), f"{name}: loose pieces")

    def test_layers_leave_half_a_block_of_air_and_shrink_upwards(self) -> None:
        self.assertGreaterEqual(16 - fae_cherry.TOP + fae_cherry.BOTTOM, 7)
        tree = fae_cherry.grown("bent")
        sizes = [sum(at[1] == y and piece[0] == "shelf" for at, piece in tree.items()) for y in range(1 + max(y for _, y, _ in tree))]
        dome = sizes[sizes.index(max(sizes)):]
        self.assertTrue(len(dome) >= 3 and all(a > 1.4 * b for a, b in zip(dome, dome[1:])), f"a dome: {sizes}")

    def test_blossoms_go_on_across_the_edges(self) -> None:
        """Whichever two sides lie beside each other, what is cut at the edge of one goes on in the other."""
        for kind in fae_cherry.KINDS:
            edges = [[(row[0], row[-1]) for row in fae_cherry.cluster(kind, 3 + n, True)] for n in range(fae_cherry.VARIANTS)]
            self.assertEqual(edges, [edges[0]] * fae_cherry.VARIANTS)
            self.assertGreater(sum(a is not None and b is not None for a, b in edges[0]), 8, "blossoms must cross")

    def test_no_two_faces_of_a_tree_share_a_plane(self) -> None:
        for name, kind, roll in itertools.product(fae_cherry.TREES, fae_cherry.KINDS, range(5)):
            tree = fae_cherry.grown(name)
            drawn = {at: faces(tree, at, placed(kind, tree, at, roll)) for at in tree if tree[at][0] == "shelf"}
            for at, own in drawn.items():
                near = [b for step in itertools.product((-1, 0, 1), repeat=3) if step >= (0, 0, 0) for b in drawn.get(tuple(a + s for a, s in zip(at, step)), [])]
                for i, (side, plane, lo, hi, axis) in enumerate(own):
                    for other in near if at not in drawn else own[i + 1:] + [b for b in near if b not in own]:
                        if side == other[0] and abs(plane - other[1]) < 0.02:
                            self.assertFalse(all(min(hi[k], other[3][k]) - max(lo[k], other[2][k]) > 0.05 for k in range(3) if k != axis), f"{kind.id} {name} at {at}: {side} at {plane}")

    def test_models_fit_the_game_and_leaves_stay_dark(self) -> None:
        pictures = fae_cherry.pictures().keys() | fae_flora.pictures().keys()
        for name, model in fae_cherry.models().items():
            for skin in model["textures"].values():
                self.assertIn(skin.removeprefix("neutron:block/"), pictures, name)
            for e in model["elements"]:
                glows = {model["textures"][f["texture"][1:]].split("fae_flora_")[1] for f in e["faces"].values()} if "neoforge_data" in e else set()
                self.assertTrue(-16 <= min(e["from"] + e["to"]) and max(e["from"] + e["to"]) <= 32, name)
                self.assertIn(abs(e.get("rotation", {}).get("angle", 0)), (0, 22.5, 45), name)
                self.assertTrue(all(0 <= u <= 16 for f in e["faces"].values() for u in f["uv"]), f"{name}: {e}")
                soft = e.get("neoforge_data", {}).get("block_light", 0) <= 8 and all(skin.startswith(("loose", "strands", "petal", "spray")) and skin.endswith("lunarel") for skin in glows)
                self.assertTrue(soft or name in ("lunarel_crown_buds", "lunarel_branch_tip"), f"{name}: only buds shine, and white blossoms softly")

    def test_a_whole_tree_stays_cheap(self) -> None:
        for name, kind in itertools.product(fae_cherry.TREES, fae_cherry.KINDS):
            tree = fae_cherry.grown(name)
            count = sum(drawn(kind, tree, at) for at in tree)
            self.assertLess(count / len(tree), 28, f"{kind.id} {name}: {count:.0f} faces")


if __name__ == "__main__":
    unittest.main()
