"""Blocks and their models look at their neighbours only through `Surroundings` or the sub-level adapter (D-019): next to a ship's edge may lie another ship."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]
CODE = [ROOT / folder / "src/main/java/dev/projectneutron/neutron" for folder in ("mod", "common")]
READ = re.compile(r"::\s*(?:getBlockState|getBlockEntity|getFluidState|isEmptyBlock)\b|(?<!SubLevelAdapter)\s*\.\s*(?:getBlockState|getBlockEntity|getFluidState|isEmptyBlock)\s*\(\s*(?!\)|(?:pos|state|context\.getClickedPos\(\))\s*[,)])")


def raw_reads(java: str) -> list[int]:
    """Lines that read any position but the block's own, which is always called `pos`."""
    return [java.count("\n", 0, found.end()) + 1 for found in READ.finditer(java)]


class BlockReads(unittest.TestCase):
    def test_neighbours_are_read_through_the_adapter(self) -> None:
        files = sorted(file for code in CODE for part, name in (("block", "*.java"), ("client", "*Model.java")) for file in (code / part).rglob(name))
        self.assertTrue({"mod/block", "common/client", "common/block"} <= {f"{file.relative_to(ROOT).parts[0]}/{file.relative_to(ROOT).parts[7]}" for file in files})
        self.assertEqual([], [f"{file.relative_to(ROOT)}:{line}: use Surroundings.state" for file in files for line in raw_reads(file.read_text())])

    def test_the_check_finds_a_raw_read(self) -> None:
        for raw in ("level.getBlockState(pos.relative(face))", "context.getLevel().getBlockState(context.getClickedPos().relative(face))", "level\n    .getBlockState(space)", "level.getBlockEntity(other)", "spaces.map(level::getBlockState)"):
            self.assertEqual(1, len(raw_reads(raw)), raw)
        for own in ("level.getBlockState(pos)", "context.getLevel().getFluidState(context.getClickedPos())", "there.getFluidState()", "SubLevelAdapter.getBlockState(level, id, space)"):
            self.assertEqual([], raw_reads(own), own)


if __name__ == "__main__":
    unittest.main()
