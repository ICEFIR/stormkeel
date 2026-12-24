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
            self.assertLessEqual(len(model["elements"]), 96, name)
            for e in model["elements"]:
                self.assertTrue(all(-16 <= a < b <= 32 for a, b in zip(e["from"], e["to"])), f"{name}: {e}")
                self.assertTrue(all(0 <= u <= 16 for face in e["faces"].values() for u in face["uv"]), f"{name}: {e}")
            for skin in model["textures"].values():
                self.assertIn(skin.removeprefix("neutron:block/fae_reading_"), reading.PICTURES)

    def test_the_steps_of_a_flight_go_on_in_the_next_block(self) -> None:
        steps = [b for b in reading.stair(False, False) if b.skin == "ivory"]
        self.assertEqual([(b.y[1], b.z[0]) for b in steps], [(8, 0), (16, 8), (24, 16), (32, 24)])
        rail = [b for b in reading.stair(True, False) if b.skin == "ivory" and b.x == (0, 3)]
        self.assertEqual([b.y[0] - 8 * k for k, b in enumerate(rail)], [rail[0].y[0]] * 4)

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

    def test_no_two_colours_share_a_plane(self) -> None:
        """Else the two flicker through each other."""
        shapes = {f"shelf {left} {right} {top}": reading.shell(left, right, top) for left, right in reading.OPEN for top in (False, True)}
        shapes |= {f"{draw.__name__} {ends}": draw(*ends) for draw in (reading.bench, reading.table, reading.stair) for ends in reading.OPEN} | {f"lamp {wall}": reading.lamp(wall) for wall in (False, True)} | {f"casket {ends}": reading.casket(*ends, 0) for ends in reading.OPEN} | {"ring": reading.ring(True)}
        sides = {"left": (0, 0), "right": (0, 1), "down": (1, 0), "up": (1, 1), "front": (2, 0), "back": (2, 1)}
        for name, boxes in shapes.items():
            for a, b in itertools.combinations(boxes, 2):
                spans = [((p.x, p.y, p.z), (q.x, q.y, q.z)) for p, q in ((a, b),)][0]
                for side, (axis, end) in sides.items():
                    if a.skin == b.skin or side in a.bare.split() or side in b.bare.split() or spans[0][axis][end] != spans[1][axis][end]:
                        continue
                    others = [i for i in range(3) if i != axis]
                    self.assertFalse(all(min(spans[0][i][1], spans[1][i][1]) > max(spans[0][i][0], spans[1][i][0]) for i in others), f"{name}, {side}: {a} and {b}")

    def test_every_state_of_the_shelf_is_drawn_once(self) -> None:
        parts = reading.files()[f"{ASSETS}/blockstates/fae_bookshelf.json"]["multipart"]
        fits = lambda when, state: all(state[k] in v.split("|") for k, v in when.items())
        names = lambda part: [use["model"] for use in (part["apply"] if isinstance(part["apply"], list) else [part["apply"]])]
        sides = ("false", "true")
        for left, right, top, closed, first, second in itertools.product(sides, sides, sides, sides, *[("empty", "book", "crystal", "kept_book", "kept_crystal", "kept_other")] * 2):
            state = dict(facing="north", left=left, right=right, top=top, closed=closed, first=first, second=second)
            drawn = [names(p)[0].rpartition("/")[2] for p in parts if fits(p["when"], state)]
            self.assertEqual(sum(n.startswith("fae_books_") for n in drawn), 4 + first.endswith("book") + second.endswith("book"), state)
            self.assertEqual((sum(n.startswith("fae_slate") for n in drawn), sum(n.startswith("fae_casket") for n in drawn)), tuple(first.endswith(kind) + second.endswith(kind) for kind in ("crystal", "other")), state)
            self.assertEqual(sum(n.startswith("fae_bookshelf") for n in drawn), 1 + (top == closed == "true" and "true" in (left, right)), state)
            self.assertEqual(len(drawn), len(set(drawn)), state)

    def test_what_lies_in_an_open_place_stays_inside_it(self) -> None:
        for (left, right), slot, draw in itertools.product(reading.OPEN, reading.PLACES, (reading.slate, reading.casket)):
            low, high = reading.spans(left, right)[slot % 3]
            for b in draw(left, right, slot % 3):
                self.assertTrue(low <= b.x[0] < b.x[1] <= high and 2 <= b.y[0] < b.y[1] < 16 and b.z[1] <= 29, f"{draw.__name__} {slot}: {b}")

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
