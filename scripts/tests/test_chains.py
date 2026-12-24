"""The chains of the peoples: whole pixels, no seam, and no two faces in one plane."""
import itertools
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import chains  # noqa: E402


class Chains(unittest.TestCase):
    def test_no_two_pieces_share_space_or_leave_the_block(self) -> None:
        for name in chains.CHAINS:
            boxes = chains.boxes(name)
            self.assertTrue(all(0 <= c <= 16 for b in boxes for c in (*b.low, *b.high)), name)
            for a, b in itertools.combinations(boxes, 2):
                self.assertTrue(any(a.high[i] <= b.low[i] or b.high[i] <= a.low[i] for i in range(3)), f"{name}: {a} and {b}")

    def test_a_run_has_no_seam(self) -> None:
        """What stands at the top of a block goes on at the foot of the next, where another link may begin beside it."""
        for name in chains.CHAINS:
            def cells(at: int, end: int, name: str = name) -> set[tuple[int, int]]:
                quarter = lambda b, i: range(round(4 * b.low[i]), round(4 * b.high[i]))
                return {(x, z) for b in chains.boxes(name) if (b.low, b.high)[end][1] == at for x in quarter(b, 0) for z in quarter(b, 2)}
            self.assertTrue(cells(16, 1), name)
            self.assertLessEqual(cells(16, 1), cells(0, 0), name)

    def test_every_side_has_its_whole_pixels(self) -> None:
        """The picture of a side is as large as the side, at 32 pixels a block, and lies within the texture."""
        for name in chains.CHAINS:
            for bar in {b.whole for b in chains.boxes(name)}:
                self.assertTrue(all((2 * (hi - lo)).is_integer() for lo, hi in zip(*bar)), f"{name}: {bar}")
            for e in chains.elements(name):
                for side, face in e["faces"].items():
                    u0, v0, u1, v1 = face["uv"]
                    self.assertTrue(0 <= u0 < u1 <= 16 and 0 <= v0 < v1 <= 16)
                    self.assertAlmostEqual(u1 - u0, e["to"][chains.LIE[side][0][0]] - e["from"][chains.LIE[side][0][0]])
                    self.assertAlmostEqual(v1 - v0, e["to"][chains.LIE[side][1][0]] - e["from"][chains.LIE[side][1][0]])

    def test_each_is_as_wide_as_it_says(self) -> None:
        for name in chains.WIDTH:
            wide = max(e["to"][0] for e in chains.elements(name)) - min(e["from"][0] for e in chains.elements(name))
            self.assertEqual(chains.WIDTH[name], wide, name)


if __name__ == "__main__":
    unittest.main()
