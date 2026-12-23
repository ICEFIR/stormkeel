"""Fae decor: holders are drawn empty and tell the mod where flowers stand, and what one table writes the other leaves alone."""
from __future__ import annotations

import itertools
import json
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import fae_decor
import fae_flora
from fae_flora import Box

AXIS = {"down": 1, "up": 1, "north": 2, "south": 2, "west": 0, "east": 0}


class FaeDecorTest(unittest.TestCase):
    def test_both_tables_live_in_one_mod(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "assets-src").mkdir()
            for _ in range(2):
                fae_flora.write(root)
                fae_decor.write(root)
            self.assertEqual(fae_flora.check(root) + fae_decor.check(root), [])
            self.assertEqual(set(fae_flora.owned().files) & set(fae_decor.owned().files), set())

    def test_flowers_stand_inside_their_holder(self) -> None:
        for h in fae_decor.HOLDERS:
            low, high = (fae_decor._outline(h.parts())[k:k + 3] for k in (0, 3))
            self.assertTrue(h.slots)
            for slot in h.slots:
                for axis in (0, 2):
                    self.assertTrue(low[axis] < slot[axis] < high[axis], f"{h.id}: {slot}")
                soil = [b for b in h.parts() if isinstance(b, Box) and b.skin == "soil" and b.lo[0] <= slot.x <= b.hi[0] and b.lo[2] <= slot.z <= b.hi[2]]
                self.assertTrue(soil and 0 <= soil[0].hi[1] - slot.y < 1, f"{h.id}: {slot} does not stand on its soil")
                self.assertTrue(0 < slot.size <= 1)

    def test_leaves_spill_in_few_places(self) -> None:
        models = fae_decor.models()
        for h in fae_decor.HOLDERS:
            leaves = models[f"{h.id}_leaves"]["elements"]
            rim = fae_decor._outline(h.parts())[4] if h.hangs != "ceiling" else 7
            hanging = [e for e in leaves if "rotation" not in e and e["from"][1] < rim - 2]
            self.assertTrue(2 <= len(hanging) <= 3 and len(leaves) <= 6, f"{h.id}: {len(hanging)} of {len(leaves)}")

    def test_what_fits(self) -> None:
        files = fae_decor.files()
        small, large = (files[f"data/neutron/tags/block/{tag}.json"]["values"] for tag in (fae_decor.SMALL, fae_decor.LARGE))
        self.assertIn("#minecraft:small_flowers", small)
        self.assertIn("#neutron:fits_small_holders", large)
        self.assertIn("neutron:liraspire", large)
        self.assertIn("neutron:alenorb_gold", large)
        self.assertNotIn("neutron:liraspire", small)

    def test_models_fit_the_game(self) -> None:
        drawn = fae_flora.pictures().keys() | fae_decor.pictures().keys()
        for rel, data in fae_decor.files().items():
            if "/models/" not in rel:
                continue
            for skin in data["textures"].values():
                self.assertIn(skin.removeprefix("neutron:block/"), drawn, rel)
            for element in data["elements"]:
                reach = element["from"] + element["to"]
                self.assertTrue(-16 <= min(reach) and max(reach) <= 32, rel)
                self.assertTrue(all(0 <= u <= 16 for face in element["faces"].values() for u in face["uv"]), f"{rel}: {element}")

    def test_no_two_boxes_share_a_plane(self) -> None:
        shapes = {h.id: h.parts() for h in fae_decor.HOLDERS} | {"railing": [*fae_decor.rail("post"), *(fae_flora.turned(b, k) for k in (0, 1, 2, 3) for b in fae_decor.rail("side"))]}
        for name, parts in shapes.items():
            boxes = [b for b in parts if isinstance(b, Box)]
            for a, b in itertools.combinations(boxes, 2):
                if a.skin == b.skin == "china":
                    continue   # plain pearl over plain pearl shows no seam
                for side, axis in AXIS.items():
                    ends = [(x.hi if side in ("up", "south", "east") else x.lo)[axis] for x in (a, b)]
                    overlap = all(min(a.hi[i], b.hi[i]) > max(a.lo[i], b.lo[i]) for i in range(3) if i != axis)
                    both = Box(tuple(map(max, a.lo, b.lo)), tuple(map(min, a.hi, b.hi)), a.skin, 0, "all")
                    if ends[0] == ends[1] and overlap and not fae_flora._hidden(both, side, [x for x in boxes if x is not a and x is not b]):
                        self.fail(f"{name}: {a} and {b} both end at {side} {ends[0]}")

    def test_a_post_covers_every_joint_of_the_railing(self) -> None:
        post = fae_decor.files()["assets/neutron/blockstates/pearl_railing.json"]["multipart"][0]["when"]["OR"]
        self.assertEqual(post, [{"up": "true"}, dict.fromkeys(("north", "east", "south", "west"), "low|tall")])

    def test_the_mod_gets_every_slot(self) -> None:
        table = json.loads(json.dumps(fae_decor.files()[fae_decor.DATA]))
        self.assertEqual([(h["id"], len(h["slots"])) for h in table["holders"]], [(h.id, len(h.slots)) for h in fae_decor.HOLDERS])


if __name__ == "__main__":
    unittest.main()
