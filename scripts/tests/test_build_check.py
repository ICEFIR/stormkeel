"""The build check: a sound ship passes, and each planted fault is found and named."""
from __future__ import annotations

from collections import Counter
import gzip
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from ship_parts.block_grid import EAST, KINDS, NORTH, SOUTH, WEST, Blocks
from ship_parts.block_mesh import BlockMesh
from ship_parts.build_check import Machine, Moving, Placed, check, structure, tidy
from ship_parts.game_textures import GameFiles, find_jars
from ship_parts.koldrun_escort import escort

IRON = "neutron:riveted_iron"


def known(state: str) -> None:
    if not state.startswith(IRON):
        raise KeyError(f"no block {state}")


def ship(**changes: object) -> Placed:
    """A raft six long and four wide, with a gun on a bearing in the middle."""
    raft = [((x, y, 0), IRON, "raft") for x in range(6) for y in range(-2, 2)]
    gun = Moving("gun", "bearing z at (2, 0, 1)", {(x, y, 1): IRON for x in range(1, 4) for y in (-1, 0)})
    p = Placed("raft", raft, [gun])
    for key, value in changes.items():
        setattr(p, key, value)
    return p


def faults(p: Placed) -> dict[str, list[str]]:
    return {k: v for k, v in check(p, known).faults.items() if v}


class BuildCheck(unittest.TestCase):
    def test_a_sound_ship_passes_with_its_shopping_list(self) -> None:
        r = check(ship(), known)
        self.assertTrue(r.buildable, r.text())
        self.assertEqual(Counter({IRON: 30}), r.shopping)
        self.assertIn("buildable YES", r.text())

    def one(self, p: Placed, title: str, *words: str) -> None:
        found = faults(p)
        self.assertEqual([title], list(found))
        for word in words:
            self.assertIn(word, found[title][0])

    def test_a_diagonal_is_named_with_its_part_and_place(self) -> None:
        m = BlockMesh()
        m.solid([(3, 0, 1), (4, 0, 1), (4, 1, 1), (3, 1, 1), (3, 0, 2), (4, 0, 3), (4, 1, 3), (3, 1, 2)], "x")
        self.one(ship(loose=[("fin", m)]), "Everything drawn is a placed block", "fin", "diagonal", "45 degrees", "4 aft of the bow")

    def test_square_geometry_that_nobody_placed_fails_too(self) -> None:
        m = BlockMesh()
        m.box((3, 4), (0, 1), (1, 2), "x")
        self.one(ship(loose=[("crate", m)]), "Everything drawn is a placed block", "crate", "square")

    def test_a_block_the_game_does_not_have(self) -> None:
        p = ship()
        p.blocks = [(c, "neutron:wishful_plate", part) for c, _, part in p.blocks]
        self.one(p, "Every block and state exists in the game", "wishful_plate", "24 times")

    def test_moving_parts(self) -> None:
        title = "Moving parts are whole and driven"
        for change in ({"how": ""}, {"askew": "its blocks do not lie on the ship's grid at rest"}, {"blocks": {(0, y, 1): IRON for y in (-1, 0)} | {(4, y, 1): IRON for y in (-1, 0)}}):
            p = ship()
            for key, value in change.items():
                setattr(p.moving[0], key, value)
            self.one(p, title, "gun")
        self.one(ship(machines=[Machine("wheel", "", BlockMesh(), (3, 1, 3))]), title, "wheel", "no reason")

    def test_two_blocks_in_one_place(self) -> None:
        p = ship()
        p.moving[0].blocks |= {(2, y, 0): IRON for y in (-1, 0)}
        self.one(p, "No block in two places", "raft and gun")

    def test_a_loose_piece_a_lopsided_part_and_the_limit(self) -> None:
        self.one(ship(blocks=ship().blocks + [((3, y, 5), IRON, "lamp") for y in (-1, 0)]), "One connected ship", "2 blocks of lamp")
        p = ship(blocks=ship().blocks + [((0, 1, 1), IRON, "crate")])
        self.one(p, "Left and right alike", "crate", "to starboard")
        p.uneven["crate"] = "Cargo."
        self.assertEqual({}, faults(p))
        self.assertIn("Cargo.", check(p, known).text())
        self.one(ship(planned=10, cap=39), "Within the block limit", "1 too many")

    def test_an_empty_ship_fails(self) -> None:
        self.assertIn("One connected ship", faults(Placed("nothing")))

    def test_any_change_to_what_is_drawn_changes_the_hash(self) -> None:
        digests = {ship().digest, ship(blocks=ship().blocks[1:]).digest, ship(moving=[]).digest, ship(effects={"smoke": ([((9, 0, 9), IRON, "smoke")], "Smoke.")}).digest}
        self.assertEqual(4, len(digests))
        self.assertEqual(ship().digest, ship(blocks=ship().blocks[::-1]).digest)

    def test_a_mirrored_module_is_its_own_mirror_image(self) -> None:
        g = Blocks()
        for facing in (SOUTH, EAST, NORTH, WEST):
            g.put(3 * facing, -4, 0, "brick", "stairs", facing)
        for y in (-6, -5):  # a roof corner: the two flights meet in one bent stair
            g.put(0, y, 6, "brick", "stairs", WEST)
        for x in (0, 1):
            g.put(x, -7, 6, "brick", "stairs", SOUTH)
        self.assertIn("shape=outer_right", g.states()[0, -7, 6])
        g.fill((0, 3), (-8, -7), (0, 1), "brick", "wall")
        other = g.mirrored().states()
        for (x, y, z), state in g.states().items():
            self.assertEqual(tidy(state, mirror=True), tidy(other[x, -y - 1, z]))

    def test_the_structure_file_holds_every_block(self) -> None:
        raw = gzip.decompress(structure(ship()))
        self.assertEqual(30, raw.count(b"\x03\x00\x05state"))
        self.assertEqual(1, raw.count(IRON.encode()))


def installed() -> bool:
    try:
        return bool(find_jars())
    except FileNotFoundError:
        return False


@unittest.skipUnless(installed(), "needs the game files of one `just mod-build`")
class RealGame(unittest.TestCase):
    def test_every_kind_in_every_shape_is_a_real_state(self) -> None:
        g, files = Blocks(), GameFiles()
        for i, (kind, k) in enumerate(KINDS.items()):
            shapes = [s for s, name in (("cube", k.cube), ("slab", k.slab), ("stairs", k.stairs), ("corner", k.stairs), ("wall", k.wall), ("own", k.other)) if name]
            for j, shape in enumerate(shapes):
                for facing in range(4):
                    g.put(3 * i, 3 * j, 4 * facing, kind, shape, facing, facing % 2 == 1)
        for state in sorted(set(g.states().values())):
            files.resolve(state)

    def test_an_invented_state_is_refused(self) -> None:
        with self.assertRaises(KeyError):
            GameFiles().resolve("minecraft:spruce_slab[type=sideways]")

    def test_the_gunboat_can_be_built(self) -> None:
        boat = Placed("gunboat", [(c, s, "gunboat") for c, s in escort().states().items()], uneven={"gunboat": "Her keep stands on one row of blocks."})
        r = check(boat, GameFiles().resolve)
        self.assertTrue(r.buildable, r.text())


if __name__ == "__main__":
    unittest.main()
