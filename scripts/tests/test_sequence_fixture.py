"""The invented sequences that the mod's tests read are what the Python reader says today."""
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from sequence_fixture import FOLDER, files


class SequenceFixtureTest(unittest.TestCase):
    def test_the_mod_tests_what_python_reads(self) -> None:
        for name, text in files().items():
            with self.subTest(name):
                self.assertEqual((FOLDER / name).read_text(encoding="utf-8"), text, "run scripts/sequence_fixture.py --write")


if __name__ == "__main__":
    unittest.main()
