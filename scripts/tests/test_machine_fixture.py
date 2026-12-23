"""The invented engine that the mod's tests read is the one the exporter writes today."""
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from machine_fixture import FOLDER, files


class MachineFixtureTest(unittest.TestCase):
    def test_the_mod_tests_what_the_exporter_writes(self) -> None:
        for name, text in files().items():
            with self.subTest(name):
                self.assertEqual((FOLDER / name).read_text(encoding="utf-8"), text, "run scripts/machine_fixture.py --write")


if __name__ == "__main__":
    unittest.main()
