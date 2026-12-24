"""Files of the game are the same to the byte on every computer, whatever the last bits of a sum are there."""
from __future__ import annotations

import contextlib
import math
from pathlib import Path
from random import Random
import sys
import unittest
from unittest import mock

import numpy as np

SCRIPTS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(SCRIPTS))

import block_meshes  # noqa: E402
import building_blocks  # noqa: E402
import even_numbers  # noqa: E402
from even_numbers import digits, rounded  # noqa: E402
from ship_parts import part_model, solaric_cogs  # noqa: E402

STIR = 1e-12   # hundreds of times what processors differ by


class EvenNumbers(unittest.TestCase):
    def test_a_half_goes_one_way_from_both_sides(self) -> None:
        halves = [(2 * k + 1) / 64 for k in range(-40, 40)] + [k + 0.5 for k in range(-9999, 9999, 7)]
        for places, scale in ((4, 100), (5, 1000), (3, 10)):
            for h in (v / scale for v in halves):
                for near in (h - STIR, np.nextafter(h, -9), np.nextafter(h, 9), h + STIR):
                    self.assertEqual(rounded(float(h), places), rounded(float(near), places))
                    self.assertEqual(digits(h, places), digits(near, places))
                    self.assertEqual(rounded(np.array([h]), places).tolist(), rounded(np.array([near]), places).tolist())

    def test_nothing_is_minus_nought(self) -> None:
        self.assertEqual([str(rounded(-1e-13, 4)), str(rounded(np.array([-1e-7]), 4)[0]), digits(-1e-13)], ["0.0", "0.0", "0"])

    def test_every_written_file_is_the_same_when_the_sums_are_stirred(self) -> None:
        """Three times: every sine and the like, from which all shapes come; the corners that go into the large machine; the numbers as they
        are written. The machines are made anew each time."""
        rng, one, calls = np.random.default_rng(2412), Random(2412), dict.fromkeys(("waves", "corners", "numbers"), 0)
        whole, plain = solaric_cogs.part_model, even_numbers.rounded
        stir = lambda x: x + (rng.uniform(-STIR, STIR, np.shape(x)) if np.ndim(x) else one.uniform(-STIR, STIR))

        def wave(real):
            def stirred(*x, **more):
                calls["waves"] += 1
                return stir(real(*x, **more))
            return stirred

        def corners(name, nodes, root, meshes, *rest, **more):
            calls["corners"] += 1
            return whole(name, nodes, root, {k: m.mapped(stir) for k, m in meshes.items()}, *rest, **more)

        def numbers(x, places):
            calls["numbers"] += 1
            return plain(x if isinstance(x, int) else stir(x), places)

        def made() -> dict[str, str]:
            solaric_cogs.files.cache_clear()
            return building_blocks.meshes() | solaric_cogs.files()

        still = made()
        self.addCleanup(solaric_cogs.files.cache_clear)
        places = {
            "waves": [(m, f, wave(getattr(m, f))) for m, fs in ((math, ("sin", "cos", "tan", "atan2", "hypot")), (np, ("sin", "cos")), (block_meshes, ("tan",))) for f in fs],
            "corners": [(solaric_cogs, "part_model", corners)],
            "numbers": [(m, "rounded", numbers) for m in (even_numbers, building_blocks, part_model)]}
        for what, changes in places.items():
            with self.subTest(what), contextlib.ExitStack() as stack:
                for where, name, other in changes:
                    stack.enter_context(mock.patch.object(where, name, other))
                now = made()
                self.assertEqual([k for k in still if still[k] != now.get(k)], [])
                self.assertEqual(still.keys(), now.keys())
        self.assertEqual(calls["corners"], 2)
        self.assertGreater(min(calls["waves"], calls["numbers"]), 1000)


if __name__ == "__main__":
    unittest.main()
