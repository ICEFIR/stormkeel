"""Lines that join by themselves: the shared cases, and that the solids of a joint touch without a gap."""
from __future__ import annotations

import itertools
from pathlib import Path
import sys
import unittest

SCRIPTS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(SCRIPTS))

import building_blocks  # noqa: E402
from ship_parts import lines  # noqa: E402


def scene(case: dict) -> dict[lines.Cell, str]:
    return {tuple(map(int, at.split(","))): block for at, block in case["blocks"].items()}


class Lines(unittest.TestCase):
    def test_lines_join_as_the_shared_cases_say(self) -> None:
        for case in lines.shared_cases():
            blocks = scene(case)
            for at, wanted in case["expect"].items():
                with self.subTest(case["name"], at=at):
                    got = {s.face: {way: [v for v in arm if v is not None] for way, arm in arms.items()} for s, arms in lines.joints(blocks, tuple(map(int, at.split(","))))}
                    self.assertEqual(wanted, got)

    def test_every_joint_is_seen_from_both_ends_and_closed(self) -> None:
        """Whoever joins is joined back, and the uppermost layers of both come as close as touching."""
        for case in lines.shared_cases():
            blocks = scene(case)
            for at in [c for c, b in blocks.items() if lines.strands(blocks, c)]:
                for other in lines.neighbours(blocks, at):
                    with self.subTest(case["name"], at=at, other=other):
                        self.assertIn(at, lines.neighbours(blocks, other))
                        top = lines.LAYERS[lines.FAMILIES[lines.parse(blocks[at])[0]]][-1][2]
                        boxes = [[(min(p[i] for p in s.corners), max(p[i] for p in s.corners)) for i in range(3)] for c in (at, other) for s in lines.solids(blocks, c) if s.part == top]
                        half = len([s for s in lines.solids(blocks, at) if s.part == top])
                        gap = min(max(max(a[i][0] - b[i][1], b[i][0] - a[i][1]) for i in range(3)) for a in boxes[:half] for b in boxes[half:])
                        self.assertLessEqual(gap, 1e-6)

    def test_halves_back_to_back_join_only_at_one_height(self) -> None:
        pair = {(0, 1, 0): "neutron:crystal_conduit_half[face=down,side=east]", (1, 1, 0): "neutron:crystal_conduit_half[face=down,side=west]", (1, 0, 0): "minecraft:stone"}
        slope = "neutron:white_ceramic_shallow_slope[half=lower,facing=%s]"
        for support, joined in (("minecraft:stone", True), ("neutron:white_ceramic_slab[type=bottom]", False), ("neutron:white_ceramic_slab[type=top]", True), (slope % "north", False), (slope % "east", False)):
            with self.subTest(support):
                blocks = pair | {(0, 0, 0): support}
                self.assertEqual(({(1, 1, 0)}, {(0, 1, 0)}) if joined else (set(), set()), (lines.neighbours(blocks, (0, 1, 0)), lines.neighbours(blocks, (1, 1, 0))))
        blocks = pair | {(0, 0, 0): slope % "north", (1, 0, 0): slope % "north"}
        self.assertEqual({(1, 1, 0)}, lines.neighbours(blocks, (0, 1, 0)))

    def test_a_half_lies_on_faces_square_to_its_side_in_every_state(self) -> None:
        """Also where a command set its side against its own face, or left something out."""
        for name, face, side, corner in itertools.product(("crystal_conduit_half", "light_band_half", "gold_border", "vermilion_border"), (None, *lines.WAYS), (None, *lines.WAYS), (None, "false", "true")):
            state = ",".join(f"{k}={v}" for k, v in (("face", face), ("side", side), ("corner", corner)) if v)
            with self.subTest(name, state=state):
                found = lines.strands({(0, 0, 0): f"neutron:{name}[{state}]" if state else f"neutron:{name}"}, (0, 0, 0))
                self.assertEqual(2 if corner == "true" else 1, len(found))
                self.assertEqual(face or "down", found[0].face)
                self.assertEqual(1, len({s.side for s in found}))
                axes = [lines.AXIS[s.face] for s in found] + [lines.AXIS[found[0].side]]
                self.assertEqual(len(axes), len(set(axes)))
                if side and face and lines.AXIS[side] != lines.AXIS[face]:
                    self.assertEqual(side, found[0].side)

    def test_halves_back_to_back_join_only_within_their_family(self) -> None:
        kinds = ("gold_border", "vermilion_border", "crystal_conduit_half")
        ground = {(0, 0, 0): "minecraft:stone", (1, 0, 0): "minecraft:stone"}
        for west in kinds:
            for east in kinds:
                with self.subTest(west=west, east=east):
                    blocks = ground | {(0, 1, 0): f"neutron:{west}[face=down,side=east]", (1, 1, 0): f"neutron:{east}[face=down,side=west]"}
                    self.assertEqual(({(1, 1, 0)}, {(0, 1, 0)}) if west == east else (set(), set()), (lines.neighbours(blocks, (0, 1, 0)), lines.neighbours(blocks, (1, 1, 0))))

    def test_a_line_runs_up_to_the_crystal_it_ends_at(self) -> None:
        self.assertEqual([f"neutron:{name}" for name in building_blocks.CONDUIT_ENDS], list(lines.ENDS["crystal_conduit"]))
        ground = {(x, 0, 0): "minecraft:stone" for x in range(3)}
        feet = (("neutron:crystal_panel", 0), ("neutron:cut_crystal[facing=up]", 2), ("neutron:crystal_spire[facing=up,part=base]", 3))
        for (crystal, foot), below in itertools.product(feet, ("minecraft:stone", "neutron:white_ceramic_shallow_slope[facing=east,half=upper]")):
            with self.subTest(crystal, below=below):
                blocks = ground | {(0, 0, 0): below.replace("upper", "lower"), (1, 0, 0): below, (0, 1, 0): "neutron:crystal_conduit", (1, 1, 0): "neutron:crystal_conduit", (2, 1, 0): crystal}
                self.assertEqual(({(2, 1, 0)}, set()), (lines.ends(blocks, (1, 1, 0)), lines.ends(blocks, (0, 1, 0))))
                reach = {part: max(c for s in lines.solids(blocks, (1, 1, 0)) if s.part == part for c in s.corners) for part in ("bed", "crystal", "heart")}
                self.assertAlmostEqual(2 + foot / 16, reach["bed"][0])
                self.assertTrue(reach["bed"][0] > reach["crystal"][0] > reach["heart"][0] > reach["bed"][0] - 0.2 / 16)   # no two ends in one plane
                tip = [y for s in lines.solids(blocks, (1, 1, 0)) if s.part == "bed" for x, y, _ in s.corners if abs(x - reach["bed"][0]) < 1e-9]
                self.assertEqual([1, 1 + 1 / 16], sorted(set(tip)))   # on the ground the crystal stands on
        painted = ground | {(1, 1, 0): "neutron:gold_line", (2, 1, 0): "neutron:crystal_panel"}
        self.assertEqual((set(), {}), (lines.ends(painted, (1, 1, 0)), lines.joints(painted, (1, 1, 0))[0][1]))

    def test_a_line_on_a_slope_lies_on_it(self) -> None:
        blocks = {(0, 0, 0): "neutron:white_ceramic_shallow_slope[facing=east,half=lower]", (0, 1, 0): "neutron:crystal_conduit", (-1, 0, 0): "neutron:crystal_conduit", (1, 1, 0): "neutron:crystal_conduit",
                  (1, 0, 0): "neutron:white_ceramic_shallow_slope[facing=east,half=upper]", (-1, -1, 0): "minecraft:stone"}
        bed = next(s for s in lines.solids(blocks, (0, 1, 0)) if s.part == "bed")
        for x, y, _ in bed.corners[:4]:
            self.assertAlmostEqual(x / 2, y)


if __name__ == "__main__":
    unittest.main()
