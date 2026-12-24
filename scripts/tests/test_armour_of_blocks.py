"""Whoever builds a ship of a new block has to say what it is to a shell."""
from __future__ import annotations

import json
from pathlib import Path
import sys
import tomllib
import unittest

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))

from ship_parts import build_check
from ship_parts.furniture import FURNITURE
from ship_parts.game_blocks import listed

LIST = "mod/src/main/resources/data/neutron/data_maps/block/armour.json"
LIGHT = 1


def of_a_ship() -> list[str]:
    """Every block that `just verify-build` lets into a hull, so every one that a ship file can hold; furniture and fluids are no hull."""
    found = []
    for name in listed():
        try:
            if name not in FURNITURE and build_check.family(name) not in ("fluid", "deep_lava", "still_water"):
                found.append(name)
        except KeyError:
            pass  # a block of the houses
    return found


class ArmourOfBlocks(unittest.TestCase):
    def setUp(self) -> None:
        self.armour = json.loads((ROOT / LIST).read_text())["values"]

    def test_every_block_of_a_hull_has_its_material(self) -> None:
        self.assertGreater(len(of_a_ship()), 200, "the search finds no blocks any more")
        self.assertEqual([], sorted(set(of_a_ship()) - set(self.armour)), f"enter what they are made of in {LIST}; material {LIGHT} is light, for wood, brass, trim and lamps")

    def test_every_material_is_in_the_table(self) -> None:
        known = {row["id"] for row in tomllib.loads((ROOT / "config/balance/materials.toml").read_text())["material"]}
        self.assertEqual(set(), {entry["material"] for entry in self.armour.values()} - known)

    def test_the_shapes_of_a_block_are_of_one_material(self) -> None:
        for name, entry in self.armour.items():
            for shape in ("_slab", "_upright_slab", "_stairs", "_wall", "_slope", "_steep_slope", "_shallow_slope", "_diagonal", "_pane"):
                if name.endswith(shape) and (plain := name.removesuffix(shape)) in self.armour:
                    self.assertEqual(self.armour[plain], entry, f"{name} and {plain}")

    def test_what_the_owner_decided(self) -> None:
        for name, material in {"neutron:white_ceramic": 4, "neutron:dark_iron": 2, "neutron:steel_strake": 6, "neutron:brass_strake": LIGHT, "neutron:red_canvas": LIGHT, "neutron:holdstone_bricks": 7, "minecraft:tuff": LIGHT}.items():
            self.assertEqual(material, self.armour[name]["material"], name)


if __name__ == "__main__":
    unittest.main()
