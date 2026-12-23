"""Game tests hold land through `Awake` only, which waits until it runs. A bare `setChunkForced` has made tests fail now and then."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
HELPER = "Awake.java"


def bare(root: Path) -> list[str]:
    files = [f for part in ("mod", "ships", "common") for f in (root / part / "src").rglob("*.java") if f.name != HELPER]
    return sorted(f"{f.relative_to(root).as_posix()}:{n}" for f in files for n, line in enumerate(f.read_text(encoding="utf-8").splitlines(), 1) if "setChunkForced(" in line)


class GameTestsAwake(unittest.TestCase):
    def test_no_game_test_holds_land_without_the_helper(self) -> None:
        self.assertEqual(bare(ROOT), [], "use Awake.land, or Awake.hold where a test lets chunks go on purpose")
        self.assertTrue(any("setChunkForced(" in f.read_text(encoding="utf-8") for part in ("mod", "common") for f in (ROOT / part / "src").rglob(HELPER)), "the helper has moved")


if __name__ == "__main__":
    unittest.main()
