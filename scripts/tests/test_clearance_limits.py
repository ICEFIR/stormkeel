"""Contacts at the edge of what the motion check can prove: found, or refused in words, never called clear."""
from math import inf, nextafter
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import time
import unittest

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from ship_parts import ship_check
from ship_parts.block_grid import Blocks
from ship_parts.block_mesh import BlockMesh
from ship_parts.clearance import Matter, Sweep, check_held, check_motion, meets, meets_each
from ship_parts.motion import Node, world_matrices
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
        still = box((0.5, 1.5), UNIT, UNIT)
        for what, seen in (("gone at once", [(0, 1e-10)]), ("gone after the first instant", [(-inf, nextafter(0, 1))]), ("here for the last instant", [(1, inf)]), ("here just before the end", [(1 - 1e-10, 2)]),
                           ("here between two frames", [(0.2, 0.8)]), ("here twice between two frames", [(-1, -0.5), (0.2, 0.3), (0.31, 0.32)]), ("here for an instant between two frames", [(0.5, nextafter(0.5, 1))])):
            with self.subTest(what):
                found = moved(cube, still, SLIDE, there, [(0, 1)], {"a": seen})
                self.assertEqual(found, [f"a cuts into b at frame {max(0, next(f for f, t in seen if t > 0)):.4g}"])
        self.assertEqual(moved(cube, cube, SLIDE, there, [(0, 1)], {"a": []}), [])
        self.assertEqual(moved(cube, box((1.6, 2.6), UNIT, UNIT), SLIDE, there, [(0, 1)], {"a": [(0, 0.6), (0.99, 0.995)]}), ["a cuts into b at frame 0.99"])
        self.assertEqual(moved(cube, box((1.6, 2.6), UNIT, UNIT), SLIDE, there, [(0, 1)], {"a": [(0, 0.6)], "b": [(0.4, 0.5), (0.55, 9)]}), [])

    def test_visibility_must_make_sense(self) -> None:
        cube = box(UNIT, UNIT, UNIT)
        for seen in ({"ghost": [(0, 1)]}, {"a": [(1, 0)]}, {"a": [(0, 0)]}, {"a": [(0, 2), (1, 3)]}, {"a": [(2, 3), (0, 1)]}, {"a": [(np.nan, 1)]}):
            with self.subTest(seen), self.assertRaises(ValueError):
                moved(cube, cube, SLIDE, {"a": [(0, 0), (1, 1)]}, None, seen)

    def test_parts_at_rest_are_looked_at_too(self) -> None:
        cube, far = box(UNIT, UNIT, UNIT), box((5, 6), UNIT, UNIT)
        for tracks, stretches in (({"a": [(0, 0)]}, None), ({"a": [(3, 0)]}, None), ({}, None), ({"a": [(0, 0), (1, 1)]}, [(0, 0)]), ({}, [(0, 1)]), ({"a": [(0, 0), (1, 0)]}, None)):
            with self.subTest(tracks=tracks, stretches=stretches):
                self.assertEqual(len(moved(cube, cube, SLIDE, tracks, stretches)), 1)
                self.assertEqual(moved(cube, far, SLIDE, tracks, stretches), [])
        self.assertTrue(moved(cube, far, SLIDE, {"a": [(3, 5)]}))
        both = [*SLIDE, Node("c", mesh="a", travel="x", slide=(1.0, 0.0, 0.0))]  # one joint moves, two others rest in each other
        self.assertIn("c cuts into b at frame 0", moved(cube, cube, both, {"a": [(0, 5), (1, 9)]}))

    def test_a_check_that_would_look_at_nothing_is_refused(self) -> None:
        cube, bare = box(UNIT, UNIT, UNIT), BlockMesh()
        bare.quads["iron"] = cube.quads["iron"]
        there = {"a": [(0, 0), (1, 1)]}
        for ask in (lambda: meets_each([], Matter.of(cube)), lambda: meets(Matter.nothing(), Matter.of(cube)), lambda: Matter({}), lambda: Matter.join([]), lambda: Matter.of(BlockMesh()), lambda: Matter.of(bare), lambda: meets(Matter.of(cube), Matter.of(bare)), lambda: Sweep({"a": bare}, SLIDE).matter(["a"], {}), lambda: moved(cube, cube, SLIDE, there, []), lambda: check_motion(Sweep({}, []), {}), lambda: check_motion(Sweep({"a": cube}, SLIDE), there), lambda: moved(bare, cube, SLIDE, there),
                    lambda: moved(BlockMesh(), cube, SLIDE, there), lambda: certify(SLIDE, {}, {"a": (0, 1)}, Fixed([(0, 0, 0)])), lambda: certify(SLIDE, {"a": np.empty((0, 3))}, {"a": (0, 1)}, Fixed([(0, 0, 0)])),
                    lambda: certify(SLIDE, {"a": np.array([[0.5, 0.5, 0.5]])}, {"a": (0, 1)}, Fixed([]))):
            with self.assertRaises(ValueError):
                ask()

    def test_a_part_that_appears_inside_another_counts_even_at_rest(self) -> None:
        cube = box(UNIT, UNIT, UNIT)
        self.assertTrue(moved(cube, box((5, 6), UNIT, UNIT), SLIDE, {"a": [(0, 0), (1, 5), (2, 5), (3, 9)]}, [(1, 2)]))

    def test_a_part_that_takes_the_place_of_another_does_not_touch_it(self) -> None:
        cube = box(UNIT, UNIT, UNIT)
        for swap in (0.0, 0.3, 1.0):
            with self.subTest(swap=swap):
                self.assertEqual(moved(cube, cube, SLIDE, {"a": [(0, 0), (1, 0.2)]}, None, {"a": [(swap, inf)], "b": [(-inf, swap)]}), [])

    def test_every_block_of_a_grid_is_there_also_the_one_nobody_sees(self) -> None:
        grid = Blocks()
        grid.fill((0, 3), (0, 3), (0, 3), "iron")
        grid.put(5, 0, 0, "iron", "slab")
        hull, probe = grid.mesh(), box((0.2, 0.4), (0.2, 0.4), (0.2, 0.4))
        cells = [(x, y, z) for x in range(-1, 7) for y in range(-1, 4) for z in range(-1, 4)]
        self.assertEqual({c for c, hit in zip(cells, meets_each([Matter.of(probe.moved(c)) for c in cells], Matter.of(hull))) if hit}, grid.cells.keys())
        self.assertEqual(moved(box((-3, -2), UNIT, UNIT), hull, SLIDE, {"a": [(0, 0), (4, 4)]}), ["a cuts into b at frame 2"])

    def test_a_drawn_face_without_matter_right_behind_it_is_refused(self) -> None:
        cube, far = box(UNIT, UNIT, UNIT), box((10, 11), UNIT, UNIT)
        faces = cube.quads["iron"]
        swapped, cleared, other, mixed, mirrored, enclosed = (BlockMesh() for _ in range(6))
        for m in (swapped, cleared, mixed):
            m.add(far)
        swapped.quads["iron"] = list(faces)  # drawn here, made of matter over there
        cleared.quads["iron"].clear()
        cleared.quads["stone"] = list(faces)
        other.blocks(np.array([[(10, 0, 0), (11, 1, 1)]]), faces[0], "iron")
        mixed.quads["stone"] = list(faces)
        mirrored.add(mixed, "y")
        for step in np.concatenate([np.eye(3), -np.eye(3)]):
            enclosed.add(cube.moved(step))
        self.assertTrue(len(Matter.of(enclosed)))
        enclosed.quads["stone"] = list(faces)  # each of its faces lies on a neighbour, but on the wrong side of it
        for what, bare in {"swapped": swapped, "cleared": cleared, "other": other, "mixed": mixed, "moved": mixed.moved((1, 0, 0)), "turned": mixed.turned("z", 90), "mirrored": mirrored, "enclosed": enclosed}.items():
            for ask in (lambda: Matter.of(bare, "a"), lambda: moved(bare, cube, SLIDE, {"a": [(0, 0), (1, 1)]}), lambda: moved(cube, bare, SLIDE, {"a": [(0, 0), (1, 1)]}), lambda: Sweep({"a": bare}, SLIDE).matter(["a"], {}),
                        lambda: check_held(Sweep({"a": cube, "b": bare}, [*SLIDE, Node("b", mesh="b")]), {"a": [(0, 0), (1, 0)]}, {"a": {"b": 0.02}}, {"a": "b"})):
                with self.subTest(what), self.assertRaisesRegex(ValueError, "^(a|b): 12 of .* no solid behind"):
                    ask()
        ways = [getattr(Matter, name) for name, way in vars(Matter).items() if isinstance(way, classmethod) and not name.startswith("_")]
        for bare in (mixed, other):  # no public way leads from such a mesh to matter that could be the fixed side of a check
            for way in ways:
                with self.subTest(way.__name__), self.assertRaises((ValueError, TypeError)):
                    meets(Matter.of(cube), way(bare).near(np.zeros(3), 2.0))
        wide = box(UNIT, UNIT, UNIT)
        wide.tris["stone"] = [np.array([[(-1, -1, 1), (3, 0, 1), (0, 3, 1)]], float)]  # its middle lies on the cube, its corners reach far beyond
        with self.assertRaisesRegex(ValueError, "1 of 13 "):
            Matter.of(wide)

    def test_a_sweep_keeps_the_parts_as_they_were_when_it_was_made(self) -> None:
        cube, a = box(UNIT, UNIT, UNIT), box((10, 11), UNIT, UNIT)
        s = Sweep({"a": a, "b": cube}, [*SLIDE, Node("b", mesh="b")])
        for change in (lambda: None, lambda: a.add(cube), lambda: a.solids[0].fill(0)):
            change()
            self.assertFalse(meets(s.matter(["a"], {}), Matter.of(cube)))
            self.assertEqual((check_motion(s, {}), len(s.posed(["a"], {}))), ([], 12))

    def test_what_holds_a_load_needs_volume(self) -> None:
        load, nodes = box(UNIT, UNIT, UNIT), [*SLIDE, Node("b", mesh="b")]
        for thick, words in ((0, "thin"), (0.0009, "thin"), (0.0011, "")):
            plate = BlockMesh()
            plate.prism([(-1, -1), (2, -1), (2, 2), (-1, 2)], (-thick, 0), "iron")
            for meshes in ({"a": load, "b": plate}, {"a": plate, "b": load.moved((0, 0, -1 - thick))}):
                held = lambda: check_held(Sweep(meshes, nodes), {"a": [(0, 0), (1, 0)]}, {"a": {"b": 0.02}}, {"a": "b"})
                with self.subTest(thick):
                    if words:
                        with self.assertRaisesRegex(ship_check.ShipCheckError, f"^(a|b): .*{words}"):
                            held()
                    else:
                        self.assertEqual(held(), [])

    def test_nothing_must_be_meant(self) -> None:
        cube, nothing = Matter.of(box(UNIT, UNIT, UNIT)), Matter.nothing()
        self.assertFalse(meets(cube, nothing))
        self.assertFalse(meets(cube, cube.near(np.array((90.0, 0, 0)), 5.0)))  # looked, and nothing is there
        self.assertEqual((len(nothing + nothing), len(nothing + cube), len(nothing.moved(np.eye(4)))), (0, 1, 0))
        wells = box((0, 9), (0, 9), (0, 9))
        wells.carve([((3, 5), (1, 3), (2, 10)), ((0, 9), (0, 9), (8, 9))])  # cut, and cut exactly along a face
        self.assertTrue(len(Matter.of(wells)))

    def test_an_aimed_link_that_whips_round_is_followed_or_refused(self) -> None:
        link = lambda z, end=1.0: [Node("a", mesh="a", aim="t", aim_axis=end), Node("t", at=(0, 0, z), travel="y", slide=(0.0, 1.0, 0.0))]
        self.assertTrue(moved(box(SLIM, (-7, -6), (6, 7)), box(SLIM, SLIM, (9, 10)), link(0.0101), {"t": [(0, 0), (1, 1)]}))
        self.assertTrue(moved(box(SLIM, SLIM, (9, 10)), box(SLIM, SLIM, (9, 10)), link(0.0101), {"t": [(0, -1), (1, 1)]}))
        for z in (0.0, 0.0099, -0.005):
            with self.refused("nearer than 0.01 blocks"):
                moved(box(SLIM, SLIM, (9, 10)), box((40, 41), UNIT, UNIT), link(z), {"t": [(0, -1), (1, 1)]})
        for end in (1000.0, 0.5, 0.0, -2.0):
            with self.refused("aim_axis"):
                moved(box(SLIM, (-7, -6), (6, 7)), box(SLIM, SLIM, (9, 10)), link(1.0, end), {"t": [(0, 0), (1, 1)]})

    def test_a_long_link_is_never_clear_by_a_rounding_error(self) -> None:
        # The offset of the pivot is lost against the far carrier of the target, and 4,000 blocks out it is what matters.
        thin, tip = (-0.002, 0.002), (3999, 4000)
        for away in (0.0, 1e-13, 1e-12, 1e-11):
            nodes = [Node("a", mesh="a", at=(0, away, 0), aim="t"), Node("p", at=(0, 4000, 0)), Node("t", "p", at=(0, -4000, 0.0101), travel="y", slide=(0.0, 1e-13, 0.0))]
            at = -away * 4000 / 0.0101
            self.assertTrue(moved(box(thin, thin, tip), box(thin, (at + 0.0039, at + 0.0079), tip), nodes, {"t": [(0, 0), (1, 1)]}), away)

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
        for nodes in (SLIDE, [Node("p", at=(4000, 0, 0)), Node("a", "p", "a", travel="x", slide=(1.0, 0.0, 0.0))]):
            with self.refused("blocks"):  # the pivot is near enough, the part is not
                moved(box((0, 4000), UNIT, UNIT), box((-9, -8), UNIT, UNIT), nodes, {"a": [(0, 0), (1, 97)]})
        with self.refused("degrees"):
            moved(box(UNIT, UNIT, UNIT), box((9, 10), UNIT, UNIT), [Node("a", mesh="a", axis="z", travel="t")], {"a": [(0, 0), (1, 10_001)]})

    def test_thin_plates_cut_each_other_in_one_pose_however_they_stand(self) -> None:
        for degrees in (0, 45, 30, 90):
            turn = world_matrices([Node("t", axis="z", travel="t")], {"t": degrees})["t"]
            for a, b, deep in (((0.001775, 0.003675), ((0, 0.0019), (0.5, 1.5), (0.2, 1.2)), True), ((-0.000125, 0.001775), ((0, 0.02), (-0.2, 1.2), (-0.2, 1.2)), True), ((0.0003, 0.0018), ((0, 0.0015), UNIT, UNIT), True),
                               ((0.005, 0.007), ((0, 0.02), (-0.2, 1.2), (-0.2, 1.2)), True), ((0.0019, 0.0038), ((0, 0.0019), UNIT, UNIT), False), ((-1, 0), ((0, 0.0019), UNIT, UNIT), False)):
                one, other = Matter.of(box(a, UNIT, UNIT)).moved(turn), Matter.of(box(*b)).moved(turn)
                with self.subTest(degrees=degrees, a=a, b=b):
                    self.assertEqual((meets(one, other), meets(other, one)), (deep, deep))

    def test_arrays_of_another_shape_are_refused_before_they_are_sent(self) -> None:
        cube = Matter.of(box(UNIT, UNIT, UNIT))
        for wrong in (np.zeros((1, 6, 4)), np.zeros((1, 6, 4, 2))):
            with self.assertRaises(ValueError):
                meets(Matter({(6, 4): wrong}), cube)
        for flat in ((0, 0, 0), (1, 0, 0), (1, 1, 0)):  # shrunk to a point, a line or a face
            with self.refused("thin"):
                meets(Matter({k: v * flat for k, v in cube.groups.items()}), cube)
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
        ship_check._start = lambda watch: subprocess.Popen([sys.executable, "-c", f"import sys, time\nsys.stdin.buffer.readline()\n{code}"], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE)

    def test_wrong_answers_fail(self) -> None:
        cube = box(UNIT, UNIT, UNIT)
        for answer in ("{}", "[]", "null", "nonsense", '{"found": null}', '{"found": [{}]}', '{"found": [1, 2]}', '{"found": [1]}', '{"found": [false, false]}', '{"found": [], "more": 1}',
                       '{"found": [{"stretch": 7, "part": "a", "into": "b", "at": 0}]}', '{"found": [{"stretch": 0, "part": "a", "into": "ghost", "at": 0}]}',
                       '{"found": [{"part": "a", "into": "b", "stretch": 0, "at": 0}], "found": []}', '{"found": [1], "found": [0]}', '{"found": [{"part": "a", "part": "a", "into": "b", "stretch": 0, "at": 0}]}',
                       '{"found": [], "closest": null}', '{"found": [], "closest": null, "proven": "far"}', '{"found": [], "closest": {}, "proven": 1}'):
            for ask in (lambda: meets(Matter.of(cube), Matter.of(cube)), lambda: moved(cube, cube, SLIDE, {"a": [(0, 0), (1, 1)]}), lambda: certify(SLIDE, {"a": np.array([[0.5, 0.5, 0.5]])}, {"a": (0, 1)}, Fixed([(9, 0, 0)]))):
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
                meets(*[Matter({(6, 4): np.zeros((50_000, 6, 4, 3))})] * 2)
            self.assertIsNone(ship_check._helper)

    def test_a_start_or_build_that_hangs_ends_at_the_time_limit(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            slow = Path(folder) / "slow"
            cargo = Path(folder) / "cargo"
            slow.write_text("#!/bin/sh\nexec sleep 30\n")
            cargo.write_text("#!/bin/sh\nsleep 30 & sleep 30\n")  # its children outlive it
            for f in (slow, cargo):
                f.chmod(0o755)
            program, path = ship_check.PROGRAM, os.environ["PATH"]
            try:
                ship_check.SECONDS = 0.3
                for what, now in (("a program that never says it is ready", slow), ("a build that never ends", Path(folder) / "missing")):
                    ship_check.PROGRAM, os.environ["PATH"] = now, f"{folder}:{path}"
                    begun = time.monotonic()
                    with self.subTest(what), self.assertRaisesRegex(ship_check.ShipCheckError, "0.3 seconds"):
                        meets(*[Matter.of(box(UNIT, UNIT, UNIT))] * 2)
                    self.assertLess(time.monotonic() - begun, 20)
            finally:
                ship_check.PROGRAM, os.environ["PATH"] = program, path


if __name__ == "__main__":
    unittest.main()
