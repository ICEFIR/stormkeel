"""The puffs that fire and smoke are made of."""
from __future__ import annotations

import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))

import puffs


class PuffsTest(unittest.TestCase):
    def test_the_files_are_as_drawn(self) -> None:
        for path, data in puffs.pictures().items():
            self.assertEqual((ROOT / path).read_bytes(), data, f"{path}: run scripts/puffs.py")

    def test_a_puff_stays_inside_its_picture(self) -> None:
        last = puffs.SIZE - 1
        for shape in range(puffs.SHAPES):
            cells = puffs.puff(shape)
            self.assertFalse(any(cells[y][x][0] for y in range(last + 1) for x in range(last + 1) if x in (0, last) or y in (0, last)))


if __name__ == "__main__":
    unittest.main()
