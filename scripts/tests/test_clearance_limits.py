"""Contacts at the edge of what the motion check can prove: found, or refused in words, never called clear."""
from pathlib import Path
import subprocess
import sys
import unittest

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from ship_parts import ship_check
from ship_parts.block_mesh import BlockMesh
from ship_parts.clearance import Sweep, check_motion, crossings
from ship_parts.motion import Node
from ship_parts.swing_check import Fixed, certify

UNIT, SLIM = (0, 1), (-0.25, 0.25)
SLIDE = [Node("a", mesh="a", travel="x", slide=(1.0, 0.0, 0.0))]


def box(*sides: tuple[float, float]) -> BlockMesh:
    m = BlockMesh()
    m.box(*sides, "iron")
    return m


def moved(a: BlockMesh, b: BlockMesh, nodes: list[Node], tracks, *more) -> list[str]:
    return check_motion(Sweep({"a": a, "b": b}, [*nodes, Node("b", mesh="b")]), tracks, *more)


class LimitTests(unittest.TestCase):
    def refused(self, words: str):
        return self.assertRaisesRegex(ship_check.ShipCheckError, words)

    def test_a_part_seen_for_a_moment_still_counts(self) -> None:
        cube, there = box(UNIT, UNIT, UNIT), {"a": [(0, 0), (1, 1)]}
        for what, gone in (("gone at once", lambda t: {"a"} if t > 1e-10 else set()), ("gone after the first instant", lambda t: {"a"} if t > 0 else set()),
                           ("here for the last instant", lambda t: {"a"} if t < 1 else set()), ("here just before the end", lambda t: {"a"} if t < 1 - 1e-10 else set())):
            still = box((0.5, 1.5), UNIT, UNIT)
            with self.subTest(what):
                self.assertTrue(moved(cube, still, SLIDE, there, None, gone))
        self.assertEqual(moved(cube, cube, SLIDE, there, None, lambda t: {"a"}), [])

    def test_a_part_that_appears_inside_another_counts_even_at_rest(self) -> None:
        cube = box(UNIT, UNIT, UNIT)
        self.assertTrue(moved(cube, box((5, 6), UNIT, UNIT), SLIDE, {"a": [(0, 0), (1, 5), (2, 5), (3, 9)]}, [(1, 2)]))

    def test_a_part_that_takes_the_place_of_another_does_not_touch_it(self) -> None:
        cube = box(UNIT, UNIT, UNIT)
        for swap in (0.0, 0.3, 1.0):
            with self.subTest(swap=swap):
                self.assertEqual(moved(cube, cube, SLIDE, {"a": [(0, 0), (1, 0.2)]}, None, lambda t: {"a"} if t < swap else {"b"}), [])

    def test_an_aimed_link_that_whips_round_is_followed_or_refused(self) -> None:
        link = lambda z: [Node("a", mesh="a", aim="t"), Node("t", at=(0, 0, z), travel="y", slide=(0.0, 1.0, 0.0))]
        self.assertTrue(moved(box(SLIM, (-7, -6), (6, 7)), box(SLIM, SLIM, (9, 10)), link(0.01), {"t": [(0, 0), (1, 1)]}))
        self.assertTrue(moved(box(SLIM, SLIM, (9, 10)), box(SLIM, SLIM, (9, 10)), link(0.01), {"t": [(0, -1), (1, 1)]}))
        with self.refused("comes too near"):
            moved(box(SLIM, SLIM, (9, 10)), box((40, 41), UNIT, UNIT), link(0.0), {"t": [(0, -1), (1, 1)]})

    def test_keys_inside_a_stretch_are_followed_and_jumps_refused(self) -> None:
        cube, far = box(UNIT, UNIT, UNIT), box((5, 6), UNIT, UNIT)
        self.assertTrue(moved(cube, far, SLIDE, {"a": [(0, 0), (0.25, 10), (0.5, 0), (1, 0)]}, [(0, 1)]))
        for keys in ([(0, 0), (1, 10), (1, 0), (2, 0)], [(0, 0), (2, 1), (1, 0)]):
            with self.refused("frames must rise"):
                moved(cube, far, SLIDE, {"a": keys})

    def test_thin_plates_do_not_slip_through(self) -> None:
        spin = [Node("a", mesh="a", axis="z", travel="turn")]
        for thick in (0.002, 0.004, 0.006):
            plate = box((9, 10), SLIM, (0, thick))
            with self.subTest(thick=thick):
                self.assertTrue(moved(plate, plate, spin, {"a": [(0, -5), (1, 5)]}))
        with self.refused("thin"):
            moved(box((9, 10), SLIM, (0, 0.0005)), box(UNIT, UNIT, UNIT), spin, {"a": [(0, -5), (1, 5)]})

    def test_places_too_far_out_to_reckon_with_are_refused(self) -> None:
        nodes = [Node("outer", travel="x", slide=(1e7, 0.0, 0.0)), Node("inner", "outer", at=(0.9995, 0, 0), travel="x", slide=(-1e7, 0.0, 0.0))]
        for far in (1e6, 1.0):
            with self.refused("blocks"):
                certify(nodes, {"inner": np.array([[0.5, 0.5, 0.5]])}, {n.name: (far, far) for n in nodes}, Fixed([(0, 0, 0)]))
        with self.refused("blocks"):
            moved(box(UNIT, UNIT, UNIT), box(UNIT, UNIT, UNIT), SLIDE, {"a": [(0, 0), (1, 1e6)]})

    def test_arrays_of_another_shape_are_refused_before_they_are_sent(self) -> None:
        good = np.zeros((1, 3, 3))
        for a, b in ((np.zeros((1, 2, 3)), good), (good, np.zeros((2, 9))), (np.zeros((1, 3, 2)), good)):
            with self.assertRaises(ValueError):
                crossings(a, b)
        odd = BlockMesh()
        odd.solids.append(np.zeros((6, 4, 2)))
        with self.assertRaises(ValueError):
            moved(odd, box(UNIT, UNIT, UNIT), SLIDE, {"a": [(0, 0), (1, 1)]})


class AnswerTests(unittest.TestCase):
    """A helper that answers nonsense, or not at all, never passes for a clear ship."""

    def setUp(self) -> None:
        ship_check.close()
        self.start, self.seconds = ship_check._start, ship_check.SECONDS
        self.addCleanup(self.restore)

    def restore(self) -> None:
        ship_check.close()
        ship_check._start, ship_check.SECONDS = self.start, self.seconds

    def helper(self, code: str) -> None:
        ship_check._start = lambda: subprocess.Popen([sys.executable, "-c", f"import sys, time\nsys.stdin.buffer.readline()\n{code}"], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE)

    def test_wrong_answers_fail(self) -> None:
        cube, tri = box(UNIT, UNIT, UNIT), np.zeros((1, 3, 3))
        for answer in ("{}", "[]", "null", "nonsense", '{"found": null}', '{"found": [{}]}', '{"found": [1, 2]}', '{"found": [-1]}', '{"found": [true]}', '{"found": [], "more": 1}',
                       '{"found": [{"stretch": 7, "part": "a", "into": "b", "at": 0}]}', '{"found": [{"stretch": 0, "part": "a", "into": "ghost", "at": 0}]}',
                       '{"found": [], "closest": null}', '{"found": [], "closest": null, "proven": "far"}', '{"found": [], "closest": {}, "proven": 1}'):
            for ask in (lambda: crossings(tri, tri), lambda: moved(cube, cube, SLIDE, {"a": [(0, 0), (1, 1)]}), lambda: certify(SLIDE, {"a": np.array([[0.5, 0.5, 0.5]])}, {"a": (0, 1)}, Fixed([(9, 0, 0)]))):
                if answer == '{"found": []}':
                    continue
                self.helper(f"print({answer!r}, flush=True)\ntime.sleep(9)")
                with self.subTest(answer), self.assertRaises(ship_check.ShipCheckError):
                    ask()

    def test_silence_ends_at_the_time_limit(self) -> None:
        ship_check.SECONDS = 0.3
        for code in ("time.sleep(60)", "import signal; signal.signal(signal.SIGTERM, signal.SIG_IGN); time.sleep(60)", "print(end='{', flush=True); time.sleep(60)"):
            self.helper(code)
            with self.subTest(code), self.assertRaisesRegex(ship_check.ShipCheckError, "0.3 seconds"):
                crossings(np.zeros((400_000, 3, 3)), np.zeros((400_000, 3, 3)))
            self.assertIsNone(ship_check._helper)


if __name__ == "__main__":
    unittest.main()
