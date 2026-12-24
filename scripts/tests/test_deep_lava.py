"""The pictures of the liquid go on from block to block, and game and scripts agree on them."""
from __future__ import annotations

from pathlib import Path
import re
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import numpy as np

from ship_parts.block_grid import Blocks
from ship_parts.build_check import FAMILIES, FLUID, role
from ship_parts.forge_lava import LIQUID, PLACES, POOL, PX, SHADES, picture
from ship_parts.room_light import shines

JAVA = Path(__file__).resolve().parents[2] / "common/src/main/java/dev/projectneutron/neutron"


def top_first(name: str, t: float = 0.0) -> np.ndarray:
    return picture(f"liquid/{name}", t)[::-1]


class DeepLavaTest(unittest.TestCase):
    def test_a_stream_goes_on_from_place_to_place(self) -> None:
        for way in ("run", "fall"):
            for k in range(PLACES):
                np.testing.assert_array_equal(top_first(f"{way}_{k}")[PX:], top_first(f"{way}_{(k + 1) % PLACES}")[:PX])

    def test_it_runs_down_by_one_pixel_a_frame(self) -> None:
        for way in ("run", "fall"):
            a, b = top_first(f"{way}_3"), top_first(f"{way}_3", 1 / (PLACES * PX))
            np.testing.assert_array_equal(a[:-1], b[1:])
            np.testing.assert_array_equal(a, top_first(f"{way}_3", 1.0))

    def test_on_a_stair_the_stream_runs_through(self) -> None:
        """As the game cuts them: a top out of the middle, mirrored against the front; a front from an eighth of a block down. With each step two places on."""
        low, half = PX // 8, PX // 2
        whole = np.concatenate([top_first(f"fall_{k}")[:PX, :PX] for k in range(PLACES)] * 2)
        for t in (0, 5 / (PLACES * PX)):
            for k in range(PLACES):
                top = top_first(f"brink_{k}", t)[half:half + PX, half:half + PX][:, ::-1]
                front = top_first(f"fall_{k}", t)[low:PX, :PX]
                start = (PX * k - PX + low - round(PLACES * PX * t)) % (PLACES * PX)
                np.testing.assert_array_equal(whole[start:start + 2 * PX - low], np.concatenate([top, front]))

    def test_streams_side_by_side_and_pools_show_no_seam(self) -> None:
        stream = np.concatenate([top_first(f"run_{k}")[:PX] for k in range(0, PLACES)])
        pool = np.concatenate([np.concatenate([top_first(f"pool_{x}_{z}") for x in range(POOL)], 1) for z in range(POOL)])
        for name, sheet, period in (("stream", stream, PX), ("pool", pool, POOL * PX)):
            for axis in (0, 1):
                lines = np.abs(np.diff(sheet, axis=axis)).mean(1 - axis)[: (period if axis else len(sheet)) - 1]
                seam = np.abs(np.take(sheet, 0, axis) - np.take(sheet, period - 1 if axis else -1, axis)).mean()
                self.assertLess(seam, 1.5 * lines.max(), (name, axis))

    def test_it_has_crust_and_veins_where_it_lies_and_streaks_where_it_falls(self) -> None:
        light = {}
        for way in ("run", "fall", "pool"):
            sheet = np.concatenate([top_first(name)[:PX, :PX] for name in (f"{way}_{k}" for k in range(PLACES))]) if way != "pool" else np.concatenate([top_first(n) for n in LIQUID if n.startswith("pool")])
            crust = (sheet <= 2).mean()
            self.assertTrue(crust == 0 and 0.01 < (sheet == 3).mean() < 0.05 if way == "fall" else 0.08 < crust < 0.35, (way, crust, (sheet == 3).mean()))   # falling lava has a few dark red flakes only
            self.assertGreater((sheet >= 8).mean(), 0.01, way)
            light[way] = (SHADES[sheet] @ (0.299, 0.587, 0.114)).mean()
            if way == "fall":
                self.assertGreater(np.abs(np.diff(sheet, axis=1)).mean(), 3 * np.abs(np.diff(sheet, axis=0)).mean())   # it is drawn out downwards
        self.assertLess(abs(light["run"] - light["pool"]), 12, light)
        self.assertTrue(light["run"] < light["fall"] < 1.35 * light["run"], light)

    def test_game_and_scripts_agree(self) -> None:
        look, block = ((JAVA / name).read_text(encoding="utf-8") for name in ("client/DeepLavaLook.java", "block/DeepLava.java"))
        self.assertEqual((POOL, PLACES), tuple(map(int, re.search(r"POOL = (\d+), PLACES = (\d+)", look).groups())))
        self.assertEqual(int(re.search(r"REACH = (\d+)", block)[1]) + 1, len(FAMILIES["deep_lava"][1]["run"]))

    def test_it_shines_alike_everywhere(self) -> None:
        light = int(re.search(r"int LIGHT = (\d+)", (JAVA / "block/DeepLava.java").read_text(encoding="utf-8"))[1])
        for state in ("deep_lava", "deep_lava[level=8]", "heat_glass_pipe[filled=true]"):
            self.assertEqual(light, shines(f"neutron:{state}"), state)
        self.assertEqual(0, shines("neutron:heat_glass_pipe"))

    def test_a_ship_can_have_it(self) -> None:
        b = Blocks()
        for x, kind in enumerate(("deep_lava", "deep_lava_gutter", "deep_lava_fall")):
            b.put(x, 0, 0, kind)
        self.assertEqual({FLUID}, {role(state) for state in b.states().values()})


if __name__ == "__main__":
    unittest.main()
