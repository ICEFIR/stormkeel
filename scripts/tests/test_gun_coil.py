"""The winding of an electric gun lies where its state says, in every direction, and never in the way of the shell."""
from __future__ import annotations

from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import numpy as np

import building_blocks as bb
import faction_blocks as fb
from ship_parts.build_check import WAYS, boxes, patch

OUT = {"up": (1, 1), "down": (1, -1), "north": (2, -1), "south": (2, 1), "west": (0, -1), "east": (0, 1)}   # axis in the game's order, and which way


def turned(low: list[float], high: list[float], x: int, y: int) -> tuple[np.ndarray, np.ndarray]:
    """A box as the game turns it: first over the x axis, then round the y axis, clockwise as seen from above."""
    ends = np.array((low, high), float) - 8
    for _ in range(x // 90):
        ends = np.stack((ends[:, 0], ends[:, 2], -ends[:, 1]), 1)
    for _ in range(y // 90):
        ends = np.stack((-ends[:, 2], ends[:, 1], ends[:, 0]), 1)
    return ends.min(0) + 8, ends.max(0) + 8


class GunCoilTest(unittest.TestCase):
    def test_every_state_has_its_plate_behind_and_its_winding_across(self) -> None:
        for name, back in (("gun_coil", 0), ("gun_coil_half", 8)):
            states, models = bb.SHAPES["block"](bb.find(name)[0])
            self.assertEqual(90, len(states["variants"]))
            for state, use in states["variants"].items():
                s = dict(p.split("=") for p in state.split(","))
                axis, way = OUT[s["facing"]]
                along = "xyz".index(s["along"])
                if along == axis:
                    continue
                plate, winding = (turned(e["from"], e["to"], use.get("x", 0), use.get("y", 0)) for e in models[use["model"].removeprefix("neutron:block/")]["elements"])
                deep = lambda box: sorted((v if way > 0 else 16 - v) for v in (box[0][axis], box[1][axis]))
                self.assertEqual(([back, 12], [12, 15.5]), (deep(plate), deep(winding)), state)
                self.assertEqual((3, 13), (winding[0][along], winding[1][along]), state)
                self.assertEqual((0, 16), (winding[0][3 - axis - along], winding[1][3 - axis - along]), state)

    def test_the_block_check_knows_how_far_a_winding_reaches(self) -> None:
        """To half a pixel before the edge: what stands there would be in its way, but nothing can lean on it."""
        for name, back in (("gun_coil", 0), ("gun_coil_half", 8)):
            for state in bb.SHAPES["block"](bb.find(name)[0])[0]["variants"]:
                full = f"neutron:{name}[{state}]"
                (axis, way), (box,) = WAYS[state.partition("facing=")[2].partition(",")[0]], boxes(full)
                self.assertEqual(sorted((v if way > 0 else 16 - v) for v in box[axis]), [back, 15.5], state)
                self.assertEqual(np.delete(box, axis, 0).tolist(), [[0, 16], [0, 16]], state)
                self.assertFalse(patch(full, axis, int(way > 0)).any(), state)
                self.assertEqual(patch(full, axis, int(way < 0)).all(), not back, state)
                for across in {0, 1, 2} - {axis}:
                    for side in (0, 1):
                        self.assertEqual(patch(full, across, side).sum(), 16 * (15 - back), (state, "the row at its open side is not filled"))

    def test_the_windings_are_wound_wire_blue_at_the_edges_and_grow_brighter(self) -> None:
        light = []
        for glow in range(5):
            tile = fb.gun_coil_winding(glow)
            ink = np.array([[tile.inks[k] for k in row] for row in tile.rows])
            self.assertTrue((ink[..., 3] == 255).all() and ink.shape == (32, 32, 4))
            np.testing.assert_array_equal(ink, ink[:, ::-1])
            self.assertTrue((ink[..., 2].astype(int) > ink[..., 0]).mean() > 0.5, glow)
            edge, middle = ink[0, 6].astype(int), ink[0, 15].astype(int)   # where the bar begins, and its middle
            self.assertTrue(edge[2] * middle[0] > 1.05 * middle[2] * edge[0] and middle[:3].sum() > 1.3 * edge[:3].sum(), glow)
            self.assertTrue(all(ink[y, 15, :3].sum() > 1.1 * ink[y + 3, 15, :3].sum() for y in range(0, 32, fb.WIRE)), "one must see the wires")
            light.append((ink[..., :3] @ (0.299, 0.587, 0.114)).mean())
        self.assertTrue(all(b > 1.25 * a for a, b in zip(light, light[1:])), light)


if __name__ == "__main__":
    unittest.main()
