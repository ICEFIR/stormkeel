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
        shapes |= {f"{draw.__name__} {ends}": draw(*ends) for draw in (reading.bench, reading.table, reading.stair) for ends in reading.OPEN} | {f"lamp {wall}": reading.lamp(wall) for wall in (False, True)} | {f"casket {ends}": reading.casket(*ends, 0) for ends in reading.OPEN} | {f"door {upper} {handle}": reading.door(upper, handle) for upper in (False, True) for handle in ("left", "right")} | {f"closed {ends}": [*reading.shell(*ends, True), *reading.closed(*ends)] for ends in reading.OPEN} | {f"case {left} {right} {top}": [*reading.case(left, right, top), *reading.pane(left, right, top)] for left, right in reading.OPEN for top in (False, True)} | {"ring": reading.ring(True)}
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
        fits = lambda when, state: all(state[k] in v.split("|") for k, v in when.items())
        names = lambda part: [use["model"] for use in (part["apply"] if isinstance(part["apply"], list) else [part["apply"]])]
        sides, kinds = ("false", "true"), ("empty", "book", "crystal", "kept_book", "kept_crystal", "kept_other")
        for block, small in (("fae_bookshelf", "fae"), ("fae_wall_case", "fae_case")):
            parts = reading.files()[f"{ASSETS}/blockstates/{block}.json"]["multipart"]
            for left, right, top, closed, first, second in itertools.product(sides, sides, sides, sides, kinds, kinds):
                state = dict(facing="north", left=left, right=right, top=top, closed=closed, first=first, second=second)
                drawn = [names(p)[0].rpartition("/")[2] for p in parts if fits(p["when"], state)]
                count = lambda piece: sum(n.startswith(piece) for n in drawn)
                self.assertEqual(count(f"{small}_books_"), 4 + first.endswith("book") + second.endswith("book"), state)
                self.assertEqual((count(f"{small}_slate"), count(f"{small}_casket")), tuple(first.endswith(kind) + second.endswith(kind) for kind in ("crystal", "other")), state)
                self.assertEqual(count(block), 2 if block == "fae_wall_case" else 1 + (top == closed == "true"), state)
                self.assertEqual(len(drawn), len(set(drawn)), state)

    def test_a_wall_case_is_closed_from_below(self) -> None:
        """Nothing tells it what stands under it, so each one has its whole underside."""
        for (left, right), top in itertools.product(reading.OPEN, (False, True)):
            under = [b for b in reading.case(left, right, top) if b.y[0] == 0 and "down" not in b.bare.split()]
            for x, z in itertools.product(range(reading.WIDE), range(reading.SLIM + 2, reading.WIDE)):
                self.assertTrue(any(b.x[0] <= x < b.x[1] and b.z[0] <= z < b.z[1] for b in under), f"{left} {right} {top}: open at {x}, {z}")

    def test_all_in_a_wall_case_stands_between_its_glass_and_its_back(self) -> None:
        for (left, right), column, look in itertools.product(reading.OPEN, range(3), range(reading.LOOKS)):
            low, high = reading.spans(left, right, reading.STILE)[column]
            rows = {row: reading.books(left, right, row, column, look, reading.STILE) for row in reading.CASE_ROWS} | {draw.__name__: draw(left, right, column, reading.STILE) for draw in (reading.slate, reading.casket)}
            for row, boxes in rows.items():
                self.assertTrue(boxes, row)
                for b in reading.slim(boxes):
                    self.assertTrue(low <= b.x[0] < b.x[1] <= high and reading.SLIM + 1.2 < b.z[0] < b.z[1] <= 30.01, f"{row}: {b}")
                    self.assertLess(b.y[1], 29 if row == "rail" else 32 if row == "upper" else 16, f"{row}: {b}")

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

    def test_the_lip_is_closed_at_a_free_end(self) -> None:
        for left, right in reading.OPEN:
            lip = next(b for b in reading.closed(left, right) if b.z[0] == 0)
            self.assertEqual(("left" not in lip.bare, "right" not in lip.bare), (left, right))

    def test_a_door_opens_about_its_hinge(self) -> None:
        """The place of the hinge, worked out from the turned drawing, is the same shut and open, and is where Minecraft has it."""
        states = reading.files()[f"{ASSETS}/blockstates/fae_door.json"]["variants"]
        corners = [(1, 0), (1, 1), (0, 1), (0, 0)]   # east and south of the block, clockwise from the north east
        ways = ["north", "east", "south", "west"]
        for way, hinge in itertools.product(ways, ("left", "right")):
            at = set()
            for on in ("false", "true"):
                use = states[f"facing={way},half=lower,hinge={hinge},open={on}"]
                turns = use.get("y", 0) // 90
                at.add(corners[(turns + (0 if use["model"].endswith("right") else 3)) % 4])   # a handle on the right leaves the hinge at the drawing's left, which is east
            behind = ways[(ways.index(way) + 2) % 4]
            beside = ways[(ways.index(way) + (3 if hinge == "left" else 1)) % 4]
            edge = {"north": (1, 0), "south": (1, 1), "east": (0, 1), "west": (0, 0)}
            wanted = [0, 0]
            for side in (behind, beside):
                wanted[edge[side][0]] = edge[side][1]
            self.assertEqual(at, {tuple(wanted)}, f"{way} {hinge}")

    def test_the_ship_checker_knows_every_state(self) -> None:
        for name in {*reading.NAMES} - {"fae_door"}:   # a door is a family of its own
            self.assertIn(f"neutron:{name}", FURNITURE)


if __name__ == "__main__":
    unittest.main()
