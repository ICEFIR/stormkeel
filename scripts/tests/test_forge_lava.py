"""Forge lava joins itself in space and time, and its looks keep their order of heat."""
from __future__ import annotations

from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import numpy as np

from ship_parts.forge_lava import EMIT, FALL, FLAKES, LOOKS, PX, RUN, SHADES, SHEETS, fall_lane, flaked, flakes, lane, picture, pour, _waves


class ForgeLavaTest(unittest.TestCase):
    def test_a_picture_joins_itself_and_its_loop_closes(self):
        streams = {look.sheet for look in LOOKS.values() if look.axis} | {"flakes"}  # these have two sides, only their way repeats
        for name, (draw, _) in SHEETS.items():
            heat = draw()
            for axis in (0,) if name in streams else (0, 1):
                lines = np.abs(np.diff(heat, axis=axis)).mean(1 - axis)
                seam = np.abs(np.take(heat, 0, axis) - np.take(heat, -1, axis)).mean()
                self.assertLess(seam, 1.5 * lines.max(), name)  # a vein may run along it, as along any other line
            np.testing.assert_allclose(heat, draw(1.0), atol=1e-6)
            self.assertGreater(np.abs(heat - draw(0.5)).mean(), 0.01, name)

    def test_the_waves_repeat_exactly(self):
        y, x = np.mgrid[0:48, 0:32].astype(float)
        x, y = x + 3 * np.sin(y), y + 2 * np.cos(x)  # wherever they are read
        for stretch in (1, 5):
            here = _waves(x, y, 0.3, 7, (2, 9), stretch)
            np.testing.assert_allclose(here, _waves(x + 32, y - 48, 0.3, 7, (2, 9), stretch), atol=1e-9)
            np.testing.assert_allclose(here, _waves(x, y, 1.3, 7, (2, 9), stretch), atol=1e-9)

    def test_every_look_names_a_lane_of_a_picture(self):
        self.assertEqual(len(EMIT), len(SHADES))
        for name, look in LOOKS.items():
            self.assertLess(look.lane, picture(look.sheet).shape[1] // PX, name)
        mean = {sheet: picture(sheet).mean() for sheet in SHEETS}
        self.assertEqual(sorted(mean, key=mean.get)[:3], ["set", "rim", "lake"])
        self.assertGreater(mean["run"], mean["lake"])

    def test_a_stream_is_white_only_in_its_middle_and_cool_at_its_sides(self):
        heat = np.mean([pour(t) for t in (0, 0.3, 0.6)], 0).mean(0).reshape(RUN, PX).mean(1)
        self.assertIn(int(heat.argmax()), (RUN // 2 - 1, RUN // 2))
        self.assertLess(max(heat[0], heat[-1]), heat.max() - 0.35)
        white = (picture("run") == len(SHADES) - 1).any(0).reshape(RUN, PX).any(1).nonzero()[0]
        self.assertTrue(len(white) and white.min() >= RUN // 2 - 3 and white.max() < RUN // 2 + 3, white)

    def test_a_narrow_fall_keeps_its_core_and_both_sides(self):
        for half in range(2, FALL // 2 + 1):
            kinds = [fall_lane(y, half) for y in range(-half, half)]
            self.assertEqual((kinds[0], kinds[half - 1], kinds[half], kinds[-1]), ("melt_fall_0", f"melt_fall_{FALL // 2 - 1}", f"melt_fall_{FALL // 2}", f"melt_fall_{FALL - 1}"))
            self.assertTrue(set(kinds) <= set(LOOKS) and len(set(kinds)) == 2 * half)
        for y, half, word in ((0, 1, "1 blocks wide"), (0, FALL // 2 + 1, "blocks wide"), (3, 3, "place 3")):
            with self.subTest(y=y, half=half), self.assertRaisesRegex(ValueError, word):
                fall_lane(y, half)

    def test_flakes_melt_before_their_repeat_ends_and_come_in_no_row(self):
        for t in np.linspace(0, 1, 9):
            stream, crust = pour(t), flakes(t)
            for k, (at, *_) in enumerate(FLAKES):
                plain, own = stream[:, at * PX:(at + 1) * PX], crust[:, k * PX:(k + 1) * PX]
                np.testing.assert_allclose(own[[0, -1]], plain[[0, -1]], atol=0.03)     # beside a repeat that has none
                np.testing.assert_allclose(own[:, [0, -1]], plain[:, [0, -1]], atol=0.03)
        self.assertTrue((flakes(0.0) < 0.2).any())
        for at, *_ in FLAKES:
            row = [flaked(at, k) for k in range(-16, 16)]
            self.assertFalse(any(a and b for a, b in zip(row, row[1:])), row)
        self.assertFalse(any(all(flaked(at, k) for at, *_ in FLAKES) for k in range(16)))

    def test_a_narrow_stream_keeps_its_core_and_both_sides(self):
        for half in range(3, RUN // 2 + 1):
            kinds = [lane(y, half) for y in range(-half, half)]
            self.assertEqual((kinds[0], kinds[half], kinds[-1]), ("melt_run_0", f"melt_run_{RUN // 2}", f"melt_run_{RUN - 1}"))
            self.assertIn(f"melt_run_{RUN // 2 - 1}", kinds)
            self.assertTrue(set(kinds) <= set(LOOKS) and len(set(kinds)) == 2 * half)
        for y, half, word in ((0, 2, "2 blocks wide"), (0, RUN // 2 + 1, "blocks wide"), (4, 4, "place 4"), (-5, 4, "place -5")):
            with self.subTest(y=y, half=half), self.assertRaisesRegex(ValueError, word):
                lane(y, half)


if __name__ == "__main__":
    unittest.main()
