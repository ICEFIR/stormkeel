"""Reading furniture: every state has a model, books stay inside their shelf, and the halves of the ring meet."""
from __future__ import annotations

import itertools
import json
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import fae_flora
import fae_reading as reading
from ship_parts.furniture import FURNITURE

ASSETS = "assets/neutron"


class FaeReadingTest(unittest.TestCase):
    def test_it_writes_what_it_checks_and_nothing_of_others(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "assets-src").mkdir()
            for _ in range(2):
                fae_flora.write(root)
                reading.write(root)
            self.assertEqual(fae_flora.check(root) + reading.check(root), [])

    def test_models_fit_the_game(self) -> None:
        for name, model in reading.models().items():
            self.assertLessEqual(len(model["elements"]), 80, name)
            for e in model["elements"]:
                self.assertTrue(all(-16 <= a < b <= 32 for a, b in zip(e["from"], e["to"])), f"{name}: {e}")
                self.assertTrue(all(0 <= u <= 16 for face in e["faces"].values() for u in face["uv"]), f"{name}: {e}")
            for skin in model["textures"].values():
                self.assertIn(skin.removeprefix("neutron:block/fae_reading_"), reading.PICTURES)

    def test_every_picture_has_32_pixels(self) -> None:
        for name, rows in reading.pictures().items():
            self.assertEqual({len(rows), *map(len, rows)}, {32}, name)

    def test_every_place_shows_a_book_inside_its_shelf(self) -> None:
        for (left, right), row, column, look in itertools.product(reading.OPEN, reading.ROWS, range(3), range(reading.LOOKS)):
            some = reading.books(left, right, row, column, look)
            self.assertTrue(some, f"{left} {right} {row} {column}: a taken place must show it")
            low, high = reading.spans(left, right)[column]
            board = 2 if row == "lower" else 18
            for b in some:
                self.assertTrue(low <= b.x[0] < b.x[1] <= high and b.y[0] == board, f"{row} {column}: {b}")
                if row == "arch":
                    self.assertLess(b.y[1], max(reading.opening(x, left, right) for x in b.x), f"{column}: {b} goes through the arch")
                else:
                    self.assertLess(b.y[1], board + 14, f"{b} reaches the next board")

    def test_every_state_of_the_shelf_is_drawn_once(self) -> None:
        parts = reading.files()[f"{ASSETS}/blockstates/fae_bookshelf.json"]["multipart"]
        ends = [p["when"] for p in parts if not any(k.startswith("slot") for k in p["when"])]
        self.assertEqual(len({json.dumps(w, sort_keys=True) for w in ends}), 4 * 4 * 2)
        for slot in range(6):
            mine = [p["when"] for p in parts if f"slot_{slot}_occupied" in p["when"]]
            self.assertEqual(len(mine), 4 * 4 * (2 if slot < 3 else 1))

    def test_the_ring_is_whole_and_open_at_the_floor(self) -> None:
        left, right = (reading.ring(side) for side in (False, True))
        across = lambda boxes, skin, low: sorted(b.x for b in boxes if b.skin == skin and b.y[0] == low)
        self.assertEqual(across(left, "light", -32)[-1][1], 32)
        self.assertEqual(across(right, "light", -32)[0][0], 0)
        width = sum(b - a for some in (left, right) for a, b in across(some, "light", -32))
        self.assertGreaterEqual(width, 32, "a person of 0.6 blocks must fit through where it meets the floor")
        self.assertEqual({b.y[1] for b in left + right if b.skin == "gold" and b.x[0] in (0, 28)} & {64}, {64})

    def test_the_ship_checker_knows_every_state(self) -> None:
        for name in reading.NAMES:
            self.assertIn(f"neutron:{name}", FURNITURE)


if __name__ == "__main__":
    unittest.main()
