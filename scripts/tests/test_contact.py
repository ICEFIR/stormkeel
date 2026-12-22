"""Distances between solids against a slow second opinion, and a pin in its eye in shapes that are and are not one."""
from __future__ import annotations

from pathlib import Path
import sys
import unittest

import numpy as np
from scipy.optimize import nnls

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from ship_parts.block_mesh import BlockMesh
from ship_parts.clearance import Matter
from ship_parts.contact import CLEARANCE, NEAR, Lumps, distances, lumps, places, through, touch


def boxes(*spans: tuple) -> Matter:
    m = BlockMesh()
    for low, high in spans:
        m.box(*zip(low, high), "iron")
    return Matter.of(m)


def turned(m: Matter, rng: np.random.Generator, shift: np.ndarray) -> Matter:
    q, _ = np.linalg.qr(rng.normal(size=(3, 3)))
    q *= np.sign(np.linalg.det(q))
    out = np.eye(4)
    out[:3, :3], out[:3, 3] = q, shift
    return m.moved(out)


def second_opinion(p: np.ndarray, q: np.ndarray) -> float:
    """Least distance between two hulls of points, as a sum of weighted corners."""
    k, c = 1e4, p.mean(0)
    m = np.vstack([np.hstack([(p - c).T, -(q - c).T]), k * np.r_[np.ones(len(p)), np.zeros(len(q))], k * np.r_[np.zeros(len(p)), np.ones(len(q))]])
    w, _ = nnls(m, np.r_[0, 0, 0, k, k])
    a, b = w[:len(p)], w[len(p):]
    return float(np.linalg.norm((p - c).T @ a / a.sum() - (q - c).T @ b / b.sum()))


class Distances(unittest.TestCase):
    def test_slanted_solids_against_a_second_opinion(self) -> None:
        rng, prism = np.random.default_rng(3), BlockMesh()
        prism.prism([(0, 0), (1, 0), (1.4, 0.7), (0.5, 1.5)], (0, 0.8), "iron")
        kinds, seen = [boxes(((0, 0, 0), (1, 0.4, 2))), Matter.of(prism)], []
        for n in range(200):
            a, b = turned(kinds[n % 2], rng, np.zeros(3)), turned(kinds[n // 2 % 2], rng, rng.normal(size=3) * 0.9)
            got = distances(Lumps(a), Lumps(b), np.array([[0, 0]]), reach=99.0)[0]
            corners = [np.unique(next(iter(m.groups.values()))[0].reshape(-1, 3).round(9), axis=0) for m in (a, b)]
            self.assertAlmostEqual(second_opinion(*corners), got, delta=2e-3, msg=str(n))
            seen.append(got)
        self.assertTrue(20 < sum(d == 0 for d in seen) < 180)

    def test_boxes_along_the_axes_are_measured_by_their_sides(self) -> None:
        cube = Lumps(boxes(((0, 0, 0), (1, 1, 1))))
        for low, ok in (((0, 0, 1 + NEAR), True), ((0, 0, 1 + NEAR + 1e-6), False), ((1.01, 0.2, 1.01), True), ((1.03, 0.2, 1.03), False), ((1, 1, 1), True), ((0.2, 0.2, 0.2), True)):
            self.assertEqual(ok, touch(cube, Lumps(boxes((low, tuple(v + 0.5 for v in low))))), low)

    def test_a_shape_falls_into_its_pieces(self) -> None:
        self.assertEqual([1, 2], sorted(len(m) for m in lumps(boxes(((0, 0, 0), (1, 1, 1)), ((5, 0, 0), (6, 1, 1)), ((1, 0, 0), (2, 1, 1))))))
        rng = np.random.default_rng(5)
        q, shift = turned(boxes(((0, 0, 0), (1, 1, 1)), ((1.02, 0, 0), (2, 1, 1)), ((2.1, 0, 0), (3, 1, 1))), rng, np.zeros(3)), None
        self.assertEqual([1, 2], sorted(len(m) for m in lumps(q)), shift)

    def test_the_place_where_two_solids_meet(self) -> None:
        at = places(Lumps(boxes(((0, 0, 1), (10, 1, 2)))), Lumps(boxes(((8, -1, 0), (9, 3, 1)))))
        np.testing.assert_allclose(at.min(0), (8, 0, 1), atol=2 * NEAR)
        np.testing.assert_allclose(at.max(0), (9, 1, 1), atol=2 * NEAR)


class Eyes(unittest.TestCase):
    """A pin along y, one block thick about (0, y, 0), and what stands round it."""

    PIN = boxes(((-0.5, -2, -0.5), (0.5, 2, 0.5)))

    def eye(self, hole: float, thick: float = 1.0, leave: tuple[int, ...] = ()) -> Matter:
        """Plate of four bars round a square hole."""
        a, b = hole, hole + 1
        bars = [((-b, 0, a), (b, thick, b)), ((-b, 0, -b), (b, thick, -a)), ((a, 0, -a), (b, thick, a)), ((-b, 0, -a), (-a, thick, a))]
        return boxes(*(bar for n, bar in enumerate(bars) if n not in leave))

    def ok(self, eye: Matter, pin: Matter | None = None, axis: tuple = (0, 1, 0), at: tuple = (0, 0, 0)) -> bool:
        return len(through(pin or self.PIN, eye, np.array(at, float), np.array(axis, float))) > 0

    def test_a_pin_that_turns_is_as_thick_as_the_circle_it_sweeps(self) -> None:
        """The corners of the pin run on a circle of 0.707."""
        def turning(eye: Matter, pin: Matter = self.PIN, at: tuple = (0, 0, 0)) -> bool:
            return len(through(pin, eye, np.array(at, float), np.array((0.0, 1, 0)), turns=True)) > 0
        self.assertTrue(turning(self.eye(0.95)))       # its sides are 0.45 away, but it can shift by 0.24 to the sides and 0.34 across
        self.assertFalse(self.ok(self.eye(0.95)))
        self.assertFalse(turning(self.eye(1.0)))       # 0.41 across
        self.assertFalse(turning(self.eye(0.6)))       # it lies there well, but could not turn
        self.assertTrue(self.ok(self.eye(0.6)))
        for n in range(4):
            self.assertFalse(turning(self.eye(0.95, leave=(n,))), n)
        off = boxes(((-0.3, -2, -0.5), (0.7, 2, 0.5)))   # it turns about a line beside its middle: 0.86
        self.assertTrue(turning(self.eye(0.95), off))
        self.assertFalse(turning(self.eye(0.8), off))
        self.assertTrue(turning(self.eye(0.8)))
        stepped = boxes(((-0.5, -1, -0.5), (0.5, 0.5, 0.5)), ((-0.7, 0.5, -0.7), (0.7, 2, 0.7)))
        self.assertFalse(turning(self.eye(0.95), stepped))   # its thin half fits, its thick half sweeps 0.99
        self.assertTrue(turning(self.eye(0.95), boxes(((-0.5, -1, -0.5), (0.5, 1, 0.5)), ((-0.7, 1, -0.7), (0.7, 2, 0.7)))))   # a head beside the eye may be wider than the hole
        for wide in (0.95, 2.2, 9.0):   # a second eye, low enough to be hit, however wide it is
            low = boxes(((-wide - 1, 1, 0.65), (wide + 1, 2, 1.65)), ((-wide - 1, 1, -1.65), (wide + 1, 2, -0.65)), ((wide, 1, -0.65), (wide + 1, 2, 0.65)), ((-wide - 1, 1, -0.65), (-wide, 2, 0.65)))
            both = Matter({k: np.concatenate([self.eye(0.95).groups[k], low.groups[k]]) for k in low.groups})
            self.assertFalse(turning(both), wide)
        for degrees in (0.25, 7.3, 45):   # no corner hides between two directions
            c, s, m = np.cos(np.radians(degrees)), np.sin(np.radians(degrees)), np.eye(4)
            m[0, 0], m[0, 2], m[2, 0], m[2, 2] = c, s, -s, c
            self.assertFalse(turning(self.eye(0.706), self.PIN.moved(m)), degrees)
            self.assertTrue(turning(self.eye(0.95), self.PIN.moved(m)), degrees)
            self.assertFalse(turning(self.eye(0.974), self.PIN.moved(m)), degrees)
        self.assertTrue(turning(self.eye(0.7072)))
        self.assertTrue(turning(self.eye(0.97)))       # 0.3718 across
        self.assertFalse(turning(self.eye(0.974)))     # 0.3774 across

    def test_a_closed_eye_holds_up_to_its_clearance(self) -> None:
        self.assertTrue(self.ok(self.eye(0.5)))
        self.assertTrue(self.ok(self.eye(0.75)))       # a quarter on the sides, 0.35 across the corners
        self.assertFalse(self.ok(self.eye(0.8)))       # 0.42 across the corners
        self.assertEqual(3 / 8, CLEARANCE)

    def test_an_open_eye_is_none(self) -> None:
        for n in range(4):
            self.assertFalse(self.ok(self.eye(0.7, leave=(n,))), n)
        posts = boxes(*(((x - 0.05, 0, z - 0.05), (x + 0.05, 1, z + 0.05)) for x, z in ((-0.7, 0), (0.7, 0), (0, -0.7), (0, 0.7))))
        self.assertFalse(self.ok(posts))               # the four posts of the review: it slips out between them
        slot = boxes(((-1.8, 0, 0.8), (-0.02, 1, 1.8)), ((0.02, 0, 0.8), (1.8, 1, 1.8)), ((-1.8, 0, -1.8), (1.8, 1, -0.8)), ((0.8, 0, -0.8), (1.8, 1, 0.8)), ((-1.8, 0, -0.8), (-0.8, 1, 0.8)))
        self.assertFalse(self.ok(slot))                # a slit of 1/25 block in the upper bar

    def test_the_pin_has_to_reach_through_and_lie_on_its_line(self) -> None:
        eye = self.eye(0.7)
        self.assertFalse(self.ok(self.eye(0.7, thick=0.05)))                                     # a sheet, not an eye
        self.assertFalse(self.ok(eye, axis=(1, 0, 0)))
        self.assertFalse(self.ok(eye, at=(3, 0, 0)))
        short = lambda y0, y1: boxes(((-0.5, y0, -0.5), (0.5, y1, 0.5)))
        self.assertFalse(self.ok(eye, short(0.3, 0.7)))                                          # it lies in the eye and could go either way
        self.assertFalse(self.ok(eye, short(-2, 0.5)))                                           # it ends inside, not in by its own width
        long = self.eye(0.7, thick=4)
        self.assertTrue(self.ok(long, short(-2, 1.2)))                                           # as a barrel does in its sleeve
        self.assertFalse(self.ok(long, short(-2, 0.8)))
        self.assertFalse(self.ok(long, short(1, 3)))

    def test_the_ends_are_exact(self) -> None:
        """From the review: a pin wholly in its eye by a hair on both sides, one at exactly the least depth, and one in by exactly its width."""
        eye, short = self.eye(0.7), lambda y0, y1: boxes(((-0.5, y0, -0.5), (0.5, y1, 0.5)))
        for ends in ((0.04, 0.98), (0.001, 0.999), (0.04, 0.96), (0, 0.98)):
            self.assertFalse(self.ok(eye, short(*ends)), ends)
        self.assertTrue(self.ok(eye, short(0, 1)))                        # flush on both faces
        self.assertTrue(self.ok(self.eye(0.7, thick=0.125)))
        self.assertFalse(self.ok(self.eye(0.7, thick=0.1249)))
        deep = self.eye(0.7, thick=4)
        self.assertTrue(self.ok(deep, short(-2, 1)))
        self.assertFalse(self.ok(deep, short(-2, 0.9999)))
        for a in (0.01, 0.37, 2.0):                                       # wherever along the line it is
            at = np.eye(4)
            at[1, 3] = a
            np.testing.assert_allclose(through(self.PIN.moved(at), eye.moved(at), np.zeros(3), np.array((0.0, 1, 0)))[0][:, 1], (a, a + 1), atol=1e-5)

    def test_a_cone_fits_only_where_it_is_thick_enough(self) -> None:
        cone, size = BlockMesh(), lambda r: [(-r, -r), (r, -r), (r, r), (-r, r)]
        cone.prism(size(0.6), (-3, 3), "iron", top=size(0.0001))
        eye = BlockMesh()
        for x, y in (((0.65, 2), (-2, 2)), ((-2, -0.65), (-2, 2)), ((-0.65, 0.65), (0.65, 2)), ((-0.65, 0.65), (-2, -0.65))):
            eye.box(x, y, (-3, 3), "iron")
        found = through(Matter.of(cone), Matter.of(eye), np.zeros(3), np.array((0.0, 0, 1)))
        self.assertEqual(1, len(found))
        # Across the corners it may stand CLEARANCE off: 0.65 - r <= CLEARANCE / sqrt(2), and r falls by 0.1 a block.
        np.testing.assert_allclose(found[0][:, 2], (-3, -3 + (0.6 - (0.65 - CLEARANCE / 2 ** 0.5)) * 10), atol=2e-3)

    def test_the_place_is_where_the_pin_fits_not_where_the_line_is_said_to_begin(self) -> None:
        for at in ((0, 0, 0), (0, 50, 0), (0, -50, 0)):
            found = through(self.PIN, self.eye(0.7), np.array(at, float), np.array((0.0, 1, 0)))
            self.assertEqual(1, len(found))
            np.testing.assert_allclose(found[0], ((0, 0, 0), (0, 1, 0)), atol=1e-5)

    def test_a_round_pin_and_a_slanted_eye(self) -> None:
        def ring(r: float, n: int = 16) -> list[tuple[float, float]]:
            return [(r * np.cos(2 * np.pi * k / n), r * np.sin(2 * np.pi * k / n)) for k in range(n)]
        pin, eye = BlockMesh(), BlockMesh()
        pin.prism(ring(0.4), (0, 2), "iron")
        for (a, b), (c, d) in zip(zip(ring(0.46), ring(0.46)[1:] + ring(0.46)[:1]), zip(ring(0.8), ring(0.8)[1:] + ring(0.8)[:1])):
            eye.prism([a, c, d, b], (0.5, 1), "iron")
        rng = np.random.default_rng(9)
        for _ in range(3):
            state = rng.bit_generator.state
            p = turned(Matter.of(pin), rng, np.array([1.0, 2, 3]))
            rng.bit_generator.state = state
            e = turned(Matter.of(eye), rng, np.array([1.0, 2, 3]))
            far = next(iter(p.groups.values())).reshape(-1, 3)
            q = np.linalg.svd(far - far.mean(0))[2][0]     # the pin is longest along its axis
            self.assertEqual(1, len(through(p, e, np.array([1.0, 2, 3]), q)))


if __name__ == "__main__":
    unittest.main()
