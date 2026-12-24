"""The stone picture of the older dwarven ships closes on itself, and its joints lie on the edges of blocks."""
import sys
import unittest
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import hewn_stone  # noqa: E402


class HewnStoneTest(unittest.TestCase):
    def test_no_upright_joint_stands_over_another(self) -> None:
        tops = [sum(hewn_stone.HEIGHTS[:n]) for n in range(len(hewn_stone.HEIGHTS))]
        for seed in (*hewn_stone.SEEDS.values(), *range(20)):
            stones = hewn_stone.courses(hewn_stone.HEIGHTS, hewn_stone.LONGS, np.random.default_rng(seed))
            covered = np.zeros((16, 16), int)
            for left, top, long, high in stones:
                covered[np.ix_((top + np.arange(high)) % 16, (left + np.arange(long)) % 16)] += 1
            self.assertTrue((covered == 1).all(), "every block lies in one stone")
            joints = [{s[0] for s in stones if s[1] == top} for top in tops]
            for row in range(len(tops)):   # the last course also lies on the first one of the picture below
                self.assertFalse(joints[row] & joints[(row + 1) % len(tops)], f"seed {seed}, course {row}")

    def test_joints_are_straight_and_lie_on_the_edges_of_blocks(self) -> None:
        for name, seed in hewn_stone.SEEDS.items():
            light = hewn_stone.picture(name).mean(2) / (255 * np.mean(hewn_stone.TONES[name]))
            self.assertEqual(light.shape, (1024, 1024))
            for left, top, long, high in hewn_stone.courses(hewn_stone.HEIGHTS, hewn_stone.LONGS, np.random.default_rng(seed)):
                self.assertLess(light[top * 64, left * 64:(left + long) * 64].max(), 0.66, f"{name}: the joint over a stone is unbroken")
                self.assertLess(light[top * 64:(top + high) * 64, left * 64].max(), 0.66, f"{name}: the joint beside a stone is unbroken")
            clear = light.reshape(16, 64, 16, 64)[:, 20:44, :, 20:44]
            self.assertLess((clear < 0.55).mean(), 0.002, f"{name}: no joint inside a block")

    def test_its_finer_rims_lie_where_all_rims_do(self) -> None:
        import plate_rims
        ink = lambda edge, depth: (*[10 * depth + 10] * 3, 255)
        for fine in (1, 2):   # drawn finer by the same rule: at one pixel for one, the very same sheet
            finer = plate_rims._finer(ink, fine)
            self.assertEqual(finer.shape, (512 * fine, 512 * fine, 4))
            share = finer[..., 3].reshape(512, fine, 512, fine).mean((1, 3)) / 255
            plain = plate_rims.sheet(ink)
            if fine == 1:
                np.testing.assert_array_equal(finer, plain)
            self.assertLess(np.abs(share - (plain[..., 3] > 0)).mean(), 0.006)

    def test_the_worn_edge_is_alike_on_all_sides(self) -> None:
        for name in hewn_stone.TONES:
            ink = hewn_stone.ink(name)
            self.assertEqual(len({(ink(side, 0), ink(side, 1)) for side in ("up", "down", "left", "right")}), 1)
            self.assertIsNone(ink("up", 2))


if __name__ == "__main__":
    unittest.main()
