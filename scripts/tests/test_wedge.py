"""An upright wedge as the ship builder, its check and the light know it, against the shape that `WedgeBlock` gives it in the game."""
from __future__ import annotations

from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import numpy as np

from ship_parts import build_check, room_light
from ship_parts.block_grid import COMPASS, EAST, NORTH, SOUTH, WEST, Blocks

WALLS = {"north": {"north", "east"}, "east": {"east", "south"}, "south": {"south", "west"}, "west": {"west", "north"}}
SIDE = {"south": (1, 0), "north": (1, 1), "west": (0, 0), "east": (0, 1)}      # axis and end in the ship's directions
PARTS = {"full": (0, 16), "lower": (0, 8), "upper": (8, 16)}


def body(facing: str, half: str) -> np.ndarray:
    """Pixels that a body meets, by x, y and z of the ship; the boxes as the game writes them, x east, z south."""
    out, (low, high) = np.zeros((16, 16, 16), bool), PARTS[half]
    for i in range(4):
        a, b, start = 4 * i, 4 * i + 4, 4 * i + 2
        (x0, x1), (z0, z1) = {"east": ((16 - b, 16 - a), (start, 16)), "south": ((0, 16 - start), (16 - b, 16 - a)), "west": ((a, b), (0, 16 - start)), "north": ((start, 16), (a, b))}[facing]
        out[x0:x1, 16 - z1:16 - z0, low:high] = True
    return out


class WedgeTest(unittest.TestCase):
    def one(self, facing: int, half: str = "full") -> Blocks:
        g = Blocks()
        g.put(0, 0, 0, "hewn_stone", "wedge" if half == "full" else "half_wedge", facing, half == "upper")
        return g

    def state(self, g: Blocks) -> str:
        (state,), = [list(g.states().values())]
        return state

    def test_it_is_written_as_the_game_names_it_turned_and_mirrored(self):
        for f in (SOUTH, EAST, NORTH, WEST):
            for half in PARTS:
                self.assertEqual(self.state(self.one(f, half)), f"neutron:hewn_stone_wedge[facing={COMPASS[f]},half={half}]")
            walls = lambda g: WALLS[self.state(g).split("facing=")[1].split(",")[0]]
            other = {"north": "south", "south": "north"}
            self.assertEqual(walls(self.one(f).mirrored()), {other.get(w, w) for w in WALLS[COMPASS[f]]})
            turned = Blocks()
            turned.place(self.one(f), turns=1)
            self.assertEqual(walls(turned), {COMPASS[(COMPASS.index(w) + 1) % 4] for w in WALLS[COMPASS[f]]})
        self.assertEqual([self.state(self.one(EAST, h).upended()).split("half=")[1] for h in PARTS], ["full]", "upper]", "lower]"])

    def test_it_fills_the_notch_between_its_two_walls(self):
        for f in (SOUTH, EAST, NORTH, WEST):
            for half, (low, high) in PARTS.items():
                (solid,) = self.one(f, half).mesh().solids
                points = solid.reshape(-1, 3)
                self.assertEqual((points[:, 2].min(), points[:, 2].max()), (low / 16, high / 16))
                corners = set(map(tuple, points[:, :2].tolist()))
                self.assertEqual(len(corners), 3)
                for side, (axis, end) in SIDE.items():
                    self.assertEqual(sum(c[axis] == end for c in corners), 2 if side in WALLS[COMPASS[f]] else 1, (f, side))

    def test_the_check_feels_the_four_steps_of_the_game(self):
        for facing in COMPASS:
            for half in PARTS:
                felt = np.zeros((16, 16, 16), bool)
                for box in build_check.boxes(f"neutron:hewn_stone_wedge[facing={facing},half={half}]"):
                    felt[tuple(slice(int(a), int(b)) for a, b in box)] = True
                np.testing.assert_array_equal(felt, body(facing, half), f"{facing} {half}")

    def test_a_fence_holds_on_to_both_walls_of_a_whole_wedge(self):
        for f in (SOUTH, EAST, NORTH, WEST):
            for n, side in enumerate(COMPASS):
                self.assertEqual(self.one(f)._sturdy((0, 0, 0), n), side in WALLS[COMPASS[f]], (f, side))
                self.assertFalse(self.one(f, "lower")._sturdy((0, 0, 0), n))
                for half in PARTS:
                    self.assertEqual(build_check.sturdy(self.state(self.one(f, half)), side), self.one(f, half)._sturdy((0, 0, 0), n), (f, side, half))
                self.assertEqual(self.one(f).firm((0, 0, 0), n), side in WALLS[COMPASS[f]])

    def test_light_stops_at_its_walls_and_passes_its_long_side(self):
        for facing in COMPASS:
            for half, (low, high) in PARTS.items():
                state = f"neutron:hewn_stone_wedge[facing={facing},half={half}]"
                for side, (axis, end) in SIDE.items():
                    shut = np.zeros((16, 16), bool)
                    if side in WALLS[facing]:
                        shut[:, low:high] = True
                    np.testing.assert_array_equal(room_light._filled(state, axis, end), shut, f"{state} {side}")
                for end in (0, 1):
                    seen = room_light._filled(state, 2, end)
                    if (low, high)[end] != 16 * end:
                        self.assertFalse(seen.any())
                        continue
                    self.assertEqual(seen.sum(), sum(2 * (14 - 2 * n) for n in range(7)))
                    x, y = np.nonzero(seen)
                    corner = [(0 if "west" in WALLS[facing] else 15), (0 if "south" in WALLS[facing] else 15)]
                    self.assertLess((abs(x - corner[0]) + abs(y - corner[1])).max(), 15)    # behind the long side

    def test_an_upright_pane_stands_on_the_long_side_of_the_wedge_that_faces_the_same_way(self):
        for f in (SOUTH, EAST, NORTH, WEST):
            g = Blocks()
            g.put(0, 0, 0, "clearglass", "upright", f)
            self.assertEqual(self.state(g), f"neutron:clearglass_upright_diagonal[facing={COMPASS[f]}]")
            for turned in (g.mirrored(), g):
                facing = self.state(turned).split("facing=")[1].rstrip("]")
                felt = np.zeros((16, 16), bool)
                for (x0, x1), (y0, y1), _ in build_check.boxes(self.state(turned)):
                    felt[int(x0):int(x1), int(y0):int(y1)] = True
                corners = {(x, y) for x in (0, 15) for y in (0, 15) if felt[x, y]}
                self.assertEqual(corners, {(x, y) for x in (0, 15) for y in (0, 15)} - {(0 if "west" in WALLS[facing] else 15, 0 if "south" in WALLS[facing] else 15), (15 if "west" in WALLS[facing] else 0, 15 if "south" in WALLS[facing] else 0)})
                drawn = {tuple(np.round(p[:2] * 15).astype(int).tolist()) for solid in turned.mesh().solids for p in solid.reshape(-1, 3) - next(iter(turned.cells)) if set(p[:2]) <= {0.0, 1.0}}
                self.assertEqual(drawn, corners)
            self.assertFalse(any(g.firm((0, 0, 0), n) or g._sturdy((0, 0, 0), n) for n in range(4)))


if __name__ == "__main__":
    unittest.main()
