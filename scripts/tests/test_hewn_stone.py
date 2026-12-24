"""The stone picture of the older dwarven ships closes on itself, and its joints lie on the edges of blocks."""
import sys
import unittest
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import hewn_stone  # noqa: E402


class HewnStoneTest(unittest.TestCase):
    def test_no_upright_joint_stands_over_another(self) -> None:
        for name, longs in hewn_stone.LONGS.items():
            for seed in range(20):
                stones = hewn_stone.courses((2,) * 8, longs, np.random.default_rng(seed))
                covered = np.zeros((16, 16), int)
                for left, top, long, high in stones:
                    covered[np.ix_((top + np.arange(high)) % 16, (left + np.arange(long)) % 16)] += 1
                self.assertTrue((covered == 1).all(), f"{name}: every block lies in one stone")
                joints = [{s[0] for s in stones if s[1] == 2 * row} for row in range(8)]
                for row in range(8):   # the last course also lies on the first one of the picture below
                    self.assertFalse(joints[row] & joints[(row + 1) % 8], f"{name}, seed {seed}, course {row}")

    def test_dark_lines_lie_only_on_the_edges_of_blocks(self) -> None:
        for name, tone in hewn_stone.TONES.items():
            light = hewn_stone.picture(name).mean(2) / (255 * np.mean(tone))
            self.assertEqual(light.shape, (512, 512))
            self.assertTrue((light[::64] < 0.75).all(), f"{name}: a joint runs along every second block")
            rows, columns = np.nonzero(light < 0.68)
            self.assertTrue(((rows % 32 == 0) | (columns % 32 == 0)).all(), f"{name}: no joint inside a block")

    def test_the_worn_edge_is_alike_on_all_sides(self) -> None:
        for name in hewn_stone.TONES:
            ink = hewn_stone.ink(name)
            self.assertEqual(len({(ink(side, 0), ink(side, 1)) for side in ("up", "down", "left", "right")}), 1)
            self.assertIsNone(ink("up", 2))


if __name__ == "__main__":
    unittest.main()
