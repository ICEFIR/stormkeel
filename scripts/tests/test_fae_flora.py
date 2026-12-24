"""The table of fae plants: one row makes a whole block, pictures and models fit the game, and nothing flickers."""
from __future__ import annotations

import colorsys
import itertools
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import fae_flora
from fae_flora import Box, Plant

AXIS = {"down": 1, "up": 1, "north": 2, "south": 2, "west": 0, "east": 0}
JAVA = Path(__file__).resolve().parents[2] / "common" / "src" / "main" / "java" / "dev" / "projectneutron" / "neutron" / "flora" / "FaeFlora.java"


def written_models() -> dict[str, dict]:
    return {rel: data for rel, data in fae_flora.files().items() if "/models/" in rel}


class FaeFloraTest(unittest.TestCase):
    def test_a_new_colouring_is_one_row(self) -> None:
        row = Plant("rosalor_amber", "Amber Rosalor", "tall", "amber", 5, made_of=("neutron:rosalor", "orange_dye"))
        with tempfile.TemporaryDirectory() as folder, mock.patch.object(fae_flora, "PLANTS", (*fae_flora.PLANTS, row)), mock.patch.dict(fae_flora.COLOURS, amber=("pale_gold", False, "orange")):
            root = Path(folder)
            (root / "assets-src").mkdir()
            fae_flora.write(root)
            self.assertEqual(fae_flora.check(root), [])
            base = root / fae_flora.RESOURCES
            upper = json.loads((base / "assets/neutron/models/block/rosalor_amber_upper.json").read_text())
            self.assertEqual(upper["textures"]["petals"], "neutron:block/fae_flora_petals_amber")
            self.assertTrue((base / "assets/neutron/textures/block/fae_flora_petals_amber.png").is_file())
            self.assertTrue((base / "data/neutron/recipe/orange_dye_from_rosalor_amber.json").is_file())
            self.assertIn("rosalor_amber", [p["id"] for p in json.loads((base / fae_flora.DATA).read_text())["plants"]])
            self.assertIn("neutron:rosalor_amber", json.loads((base / "data/minecraft/tags/block/tall_flowers.json").read_text())["values"])
            with mock.patch.object(fae_flora, "PLANTS", fae_flora.PLANTS[:-1]):   # and gone again without a trace
                fae_flora.write(root)
                self.assertEqual(fae_flora.check(root), [])
            self.assertEqual([str(f) for f in root.rglob("*amber*")], [])
            self.assertNotIn("amber", "".join(f.read_text() for f in root.rglob("*.json")))

    def test_entries_of_others_stay(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            axe, lang = (root / fae_flora.RESOURCES / rel for rel in ("data/minecraft/tags/block/mineable/axe.json", fae_flora.LANG))
            for path, data in ((axe, {"replace": False, "values": ["neutron:tool_board"]}), (lang, {"block.neutron.pearl": "Pearl"})):
                path.parent.mkdir(parents=True)
                path.write_text(json.dumps(data))
            (root / "assets-src").mkdir()
            fae_flora.write(root)
            self.assertEqual(json.loads(axe.read_text())["values"][0], "neutron:tool_board")
            self.assertEqual(json.loads(lang.read_text())["block.neutron.pearl"], "Pearl")

    def test_a_member_stands_in_a_tag_once(self) -> None:
        """Also when somebody wrote it as an optional object; theirs stays, whether the plant is in the table or not."""
        optional = {"id": "neutron:lirabel", "required": False}
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            tag = root / fae_flora.RESOURCES / "data/minecraft/tags/block/small_flowers.json"
            tag.parent.mkdir(parents=True)
            tag.write_text(json.dumps({"replace": False, "values": [optional]}))
            (root / "assets-src").mkdir()
            lirabel = lambda: [v for v in json.loads(tag.read_text())["values"] if v in (optional, optional["id"])]
            fae_flora.write(root)
            self.assertEqual(lirabel(), [optional])
            self.assertEqual(fae_flora.check(root), [])
            with mock.patch.object(fae_flora, "PLANTS", fae_flora.PLANTS[1:]):
                fae_flora.write(root)
                self.assertEqual(lirabel(), [optional])

    def test_every_arm_holds_on_to_its_trunk(self) -> None:
        """All ways a trunk can bend and reach out: the arm runs into it, and no two faces lie in one plane."""
        turned = lambda name, k: [fae_flora.turned(b, k) for b in fae_flora.bough(name)]
        for girth, bend, side, arm in itertools.product(("thick", "middle", "thin"), range(4), range(4), ("arm", "arm_high")):
            trunk, reach = turned(girth, bend), turned(arm, side)
            overlap = [(a, b) for a in trunk for b in reach if all(min(a.hi[i], b.hi[i]) > max(a.lo[i], b.lo[i]) for i in range(3))]
            self.assertTrue(overlap, f"{arm} to side {side} does not touch a {girth} trunk bent to {bend}")
            for a, b in overlap:
                for axis in (0, 2):
                    self.assertFalse({a.lo[axis], a.hi[axis]} & {b.lo[axis], b.hi[axis]}, f"{arm} {side} and {girth} {bend} share a plane")

    def test_every_shape_is_complete(self) -> None:
        java = JAVA.read_text(encoding="utf-8")
        for shape in fae_flora.SHAPES:
            self.assertIn(shape, fae_flora.BLOCKSTATES)
            self.assertIn(f'"{shape}"', java)
        for plant in fae_flora.PLANTS:
            self.assertIn(plant.stands, (*fae_flora.GROUNDS, "wall", "ceiling", ""))
            self.assertEqual(plant.grows > 0, plant.shape == "crystal", f"{plant.id}: a crop, and only a crop, says how fast it grows")
            shown = {ref for ref in json.dumps(fae_flora.BLOCKSTATES[plant.shape](plant)).split('"') if ref.startswith("neutron:block/")}
            self.assertEqual(shown, {f"neutron:block/{name}" for name in fae_flora.models(plant)}, plant.id)
        self.assertEqual([p.id for p in fae_flora.PLANTS if p.colour == "crimson"], ["alorrose"], "only one flower is crimson")

    def test_dyeing_gains_nothing(self) -> None:
        """No flower gives more of a dye than went into it."""
        recipes = {rel: r for rel, r in fae_flora.files().items() if "/recipe/" in rel}
        made = {r["result"]["id"]: r for r in recipes.values()}
        back = [r for r in recipes.values() if r["result"]["id"].endswith("_dye")]
        self.assertGreater(len(back), 20)
        for r in back:
            flower, dye = r["ingredients"][0]["item"], r["result"]["id"]
            cost = sum(i["item"] == dye for i in made[flower]["ingredients"])
            if cost:
                self.assertLessEqual(r["result"]["count"] * made[flower]["result"]["count"], cost, flower)
        for plant in fae_flora.PLANTS:
            if any(i.endswith("_dye") for i in plant.made_of) and plant.shape in fae_flora.FLOWERS:
                self.assertEqual([r["result"]["count"] for r in back if r["ingredients"][0]["item"] == f"neutron:{plant.id}"], [1], plant.id)

    def test_a_close_garland_reaches_as_far_as_the_mod_thinks(self) -> None:
        java = (JAVA.parent / "GarlandBlock.java").read_text(encoding="utf-8")
        reach = max(c for e in fae_flora.model(fae_flora.garland(True))["elements"] for c in (e["from"][2], e["to"][2])) - 16
        self.assertIn(f"REACH = {round(reach, 4)} / 16;", java)

    def test_models_fit_the_game(self) -> None:
        pictures = fae_flora.pictures()
        for rel, data in written_models().items():
            for skin in data.get("textures", {}).values():
                self.assertIn(skin.removeprefix("neutron:block/"), pictures, rel)
            for element in data.get("elements", []):
                reach = element["from"] + element["to"]
                self.assertTrue(-16 <= min(reach) and max(reach) <= 32, f"{rel} reaches too far: {element}")
                self.assertIn(abs(element.get("rotation", {}).get("angle", 0)), (0, 22.5, 45), rel)
                for face in element["faces"].values():
                    self.assertTrue(all(0 <= u <= 16 for u in face["uv"]), f"{rel} leaves its picture: {face}")

    def test_flowers_stay_cheap(self) -> None:
        for plant in fae_flora.PLANTS:
            if plant.shape in fae_flora.FLOWERS:
                for name, data in fae_flora.models(plant).items():
                    self.assertLessEqual(len(data["elements"]), 24, name)

    def test_greens_are_lush_and_white_is_white(self) -> None:
        hsv = lambda ramp: [colorsys.rgb_to_hsv(*(int(h[i:i + 2], 16) / 255 for i in (0, 2, 4))) for h in fae_flora.RAMPS[ramp]]
        for ramp in fae_flora.GREENS:
            hues, strong, bright = zip(*hsv(ramp))
            self.assertTrue(95 <= hues[2] * 360 <= 140 and all(0.5 <= s <= 0.75 for s in strong), f"{ramp}: {hues} {strong}")
            self.assertEqual(sorted(bright), list(bright), ramp)
            self.assertEqual(sorted(hues, reverse=True), list(hues), f"{ramp} must turn from cool to sunlit")
        for hue, strong, bright in hsv("pearl")[1:]:
            self.assertTrue(strong < 0.04 and bright > 0.9)

    def test_leaves_of_neighbours_never_share_a_plane(self) -> None:
        """Sheets square to the grid, in every turn that the game may give a plant and the one beside it. Tree crowns have a test of their own."""
        def upright(data: dict, turns: int) -> list[tuple]:
            out = []
            for e in data["elements"]:
                thin = [i for i in (0, 2) if abs(e["to"][i] - e["from"][i] - 2 * fae_flora.THIN) < 1e-3]
                if "rotation" in e or not thin:
                    continue
                (x0, y0, z0), (x1, y1, z1), axis = e["from"], e["to"], thin[0]
                for _ in range(turns):
                    x0, x1, z0, z1, axis = 16 - z1, 16 - z0, x0, x1, 2 - axis
                out.append((axis, (x0, y0, z0), (x1, y1, z1)))
            return out

        for plant in fae_flora.PLANTS:
            if plant.shape == "tier":
                continue
            turns = range(4) if fae_flora.BLOCKSTATES[plant.shape] is fae_flora._any_way else (0,)
            sheets = {(n, k): upright(m, k) for n, m in fae_flora.models(plant).items() for k in turns}
            for (one, a), (two, b) in itertools.product(sheets.items(), repeat=2):
                for off in ((16, 0, 0), (0, 0, 16)):
                    for (axis, lo, hi), (axis2, lo2, hi2) in itertools.product(a, b):
                        if axis == axis2 and abs(lo[axis] - lo2[axis] - off[axis]) < 0.04:
                            shared = all(min(hi[i], hi2[i] + off[i]) - max(lo[i], lo2[i] + off[i]) > 0.05 for i in range(3) if i != axis)
                            self.assertFalse(shared, f"{one} and {two} beside it at {off}: {lo} {lo2}")

    def test_no_face_of_neighbouring_crowns_shares_a_plane(self) -> None:
        """The mod shifts each crown by the class of its place. Every face of any two crowns that touch must then lie apart, however the game turns them: above, beside and across."""
        level: dict[str, set[float]] = {}   # where between two lines of the half-pixel grid the faces of a side lie
        slanted: set[float] = set()
        for name, data in fae_flora.models(next(p for p in fae_flora.PLANTS if p.shape == "tier")).items():
            if name.endswith(("_arm", "_arm_high")):
                continue   # wood inside the leaves, on the side of its own trunk
            for e in data["elements"]:
                if "rotation" in e:
                    turn = e["rotation"]
                    self.assertEqual(abs(turn["angle"]), 45, name)
                    out = turn["origin"][2 if turn["axis"] == "x" else 0]
                    slanted |= {round((turn["origin"][1] + way * out) % 1, 4) for way in (1, -1)}
                    continue
                for side in e["faces"]:
                    axis = {"up": 1, "down": 1, "north": 2, "south": 2, "east": 0, "west": 0}[side]
                    at = e["to" if side in ("up", "south", "east") else "from"][axis]
                    if side in ("up", "down"):
                        level.setdefault(side, set()).add(round(at % 0.5, 4))
                    else:   # turned, it may be any side: outwards in the direction of an axis, or against it
                        out = side in ("south", "east")
                        level.setdefault("along", set()).add(round((at if out else 16 - at) % 0.5, 4))
                        level.setdefault("against", set()).add(round((16 - at if out else at) % 0.5, 4))
        self.assertEqual(slanted, {0}, "leaning leaves need whole pixels, for their shifts add up to more than half a one")
        aside, up, step = fae_flora.SHIFTS_ASIDE, fae_flora.SHIFTS_UP, fae_flora.SHIFT
        for a, b in itertools.permutations(range(8), 2):   # all classes that touch differ, and any two may touch
            for side, places in level.items():
                moved = step * (up[a] - up[b] if side in ("up", "down") else aside[a] - aside[b])
                for p, q in itertools.product(places, repeat=2):
                    apart = (p - q + moved) % 0.5
                    self.assertGreater(min(apart, 0.5 - apart), 0.02, f"{side}: {p} and {q} in classes {a} and {b}")
            for way in (1, -1):
                apart = step * (up[a] + way * aside[a] - up[b] - way * aside[b]) % 1
                self.assertGreater(min(apart, 1 - apart), 0.02, f"leaning leaves in classes {a} and {b}")

    def test_the_mod_shifts_leaves_as_the_script_expects_and_never_wood(self) -> None:
        java = (Path(__file__).resolve().parents[2] / "common/src/main/java/dev/projectneutron/neutron/client/CrownModel.java").read_text()
        self.assertIn("UP = {" + ", ".join(map(str, fae_flora.SHIFTS_UP)) + "}", java)
        self.assertIn(f"STEP = {fae_flora.SHIFT}f / 16", java)
        self.assertIn(f"ALL = {fae_flora.SHIFT_ALL}f", java)
        models = {n: m for n, m in fae_flora.models(next(p for p in fae_flora.PLANTS if p.shape == "tier")).items()}
        for name, data in models.items():
            skins = {skin for key, skin in data["textures"].items() if key != "particle"}
            arm = name.endswith(("_arm", "_arm_high"))
            self.assertEqual("neutron:block/fae_flora_bark" in skins, arm, name)
            self.assertTrue(not arm or len(skins) == 1, f"{name} is all wood")
        self.assertIn('"block/fae_flora_bark"', java)

    def test_leaves_never_share_a_plane_with_the_wood_of_a_crown(self) -> None:
        """The arm stays on the grid, the leaves of its own crown and of all around it do not."""
        def placed(data: dict, turns: int, off: tuple, place: int | None) -> list[tuple]:
            aside, up = (0, 0) if place is None else ((fae_flora.SHIFTS_ASIDE[place] + fae_flora.SHIFT_ALL) * fae_flora.SHIFT, (fae_flora.SHIFTS_UP[place] + fae_flora.SHIFT_ALL) * fae_flora.SHIFT)
            out = []
            for e in data["elements"]:
                for side in e["faces"] if "rotation" not in e else ():
                    (x0, y0, z0), (x1, y1, z1) = e["from"], e["to"]
                    for _ in range(turns):
                        x0, x1, z0, z1, side = 16 - z1, 16 - z0, x0, x1, fae_flora.TURN[side]
                    axis = {"up": 1, "down": 1, "north": 2, "south": 2, "east": 0, "west": 0}[side]
                    lo, hi = (x0 + off[0] + aside, y0 + off[1] + up, z0 + off[2] + aside), (x1 + off[0] + aside, y1 + off[1] + up, z1 + off[2] + aside)
                    out.append((side, (hi if side in ("up", "south", "east") else lo)[axis], lo, hi, axis))
            return out

        models = fae_flora.models(next(p for p in fae_flora.PLANTS if p.shape == "tier"))
        for arm in ("alenbark_leaves_arm", "alenbark_leaves_arm_high"):
            wood = placed(models[arm], 0, (0, 0, 0), None)
            for (name, data), off, turns, place in itertools.product(models.items(), itertools.product((-16, 0, 16), repeat=3), range(4), range(8)):
                if "_arm" in name:
                    continue
                for side, plane, lo, hi, axis in placed(data, turns, off, place):
                    for other, plane2, lo2, hi2, _ in wood:
                        if side == other and abs(plane - plane2) < 0.012:
                            self.assertFalse(all(min(hi[i], hi2[i]) - max(lo[i], lo2[i]) > 0.05 for i in range(3) if i != axis), f"{arm}, {name} at {off}, turn {turns}, class {place}: {side} {plane}")

    def test_a_wet_reed_keeps_its_lights(self) -> None:
        reeds = fae_flora.models(next(p for p in fae_flora.PLANTS if p.shape == "reed"))
        lights = {end: [e["to"][1] for e in reeds[f"calireed_{end}"]["elements"] if any(f["texture"] == "#heart" for f in e["faces"].values())] for end in ("upper", "upper_wet")}
        self.assertEqual(len(lights["upper"]), 5)
        self.assertEqual([y + 6 for y in lights["upper"]], lights["upper_wet"])

    def test_no_two_boxes_share_a_plane(self) -> None:
        """Two faces in one plane flicker in the game."""
        for shape, make in fae_flora.SHAPES.items():
            for name, (parts, _) in make().items():
                boxes = [b for b in parts if isinstance(b, Box)]
                for a, b in itertools.combinations(boxes, 2):
                    for side, axis in AXIS.items():
                        ends = [(x.hi if side in ("up", "south", "east") else x.lo)[axis] for x in (a, b)]
                        rest = [i for i in range(3) if i != axis]
                        overlap = all(min(a.hi[i], b.hi[i]) > max(a.lo[i], b.lo[i]) for i in rest)
                        if ends[0] == ends[1] and overlap and not fae_flora._hidden(a, side, boxes) and not fae_flora._hidden(b, side, boxes):
                            self.fail(f"{shape}{name}: {a} and {b} both end at {side} {ends[0]}")


if __name__ == "__main__":
    unittest.main()
