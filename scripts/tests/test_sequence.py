"""A machine's sequence file: poses, marks and carried things, and that each planted fault is refused."""
import json
from pathlib import Path
import re
import sys
import tempfile
import unittest

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from ship_parts.block_mesh import BlockMesh
from ship_parts.clearance import Sweep, check_motion, pose_from
from ship_parts.motion import Node
from ship_parts.sequence import Joint, curve, joints_of_part, joints_of_tree, read

PAGE = Path(__file__).resolve().parents[2] / "docs/design/machine-sequences.md"
JOINTS = {"ladle": Joint(0, 12, False), "chain": Joint(0, 20, False), "breech": Joint(0, 9, False)}
NODES = ("barrel",)


def press() -> dict:
    """The example on the page, so that the page stays true."""
    return json.loads(re.findall(r"```json\n(.*?)```", PAGE.read_text(), re.S)[0])


def small(*moves, length=40, **more) -> dict:
    """One sequence with one step: moves as (joint, from, to, start, length, curve)."""
    keys = ("joint", "from", "to", "start", "length", "curve")
    return {"format": 1, "machine": "m", "rest": {"ladle": 0, "chain": 0, "breech": 0}, "sequences": {"s": {"length": length, "steps": [
        {"name": "all", "start": 0, "length": length, "moves": [dict(zip(keys, m)) for m in moves]}], **more}}}


class CurveTests(unittest.TestCase):
    def test_every_curve_runs_from_0_to_1_without_turning_back(self) -> None:
        u = np.linspace(0, 1, 201)
        for name in ("even", "ease", "power 1.7", "power 2.6", "heavy .35", "heavy 1"):
            y = np.array([curve(name)(v) for v in u])
            with self.subTest(name):
                self.assertAlmostEqual(y[0], 0)
                self.assertAlmostEqual(y[-1], 1)
                self.assertGreaterEqual(np.diff(y).min(), 0)

    def test_values_in_between(self) -> None:
        for name, u, y in (("even", .25, .25), ("ease", .25, .15625), ("power 2", .5, .25), ("heavy .5", .25, 1 / 12), ("heavy .5", .75, 2 / 3)):
            self.assertAlmostEqual(curve(name)(u), y, msg=name)

    def test_other_names_are_refused(self) -> None:
        for name in ("", "bounce", "power", "power 0.5", "power nan", "heavy 0", "heavy 2", "ease 2"):
            with self.subTest(name), self.assertRaisesRegex(ValueError, "is no curve"):
                curve(name)


class PoseTests(unittest.TestCase):
    def setUp(self) -> None:
        self.load = read(press(), JOINTS, NODES).sequences["load"]

    def test_the_example_of_the_page(self) -> None:
        self.assertEqual(self.load.pose(0), {"ladle": 0, "chain": 0, "breech": 0})
        self.assertEqual(self.load.pose(60), {"ladle": 12, "chain": 20, "breech": 0})
        self.assertAlmostEqual(self.load.pose(65)["chain"], 10)
        self.assertEqual(self.load.pose(999), {"ladle": 12, "chain": 0, "breech": 9})
        self.assertEqual(self.load.pose(-5), self.load.pose(0))
        self.assertEqual((self.load.step(29.9).name, self.load.step(30).wait), ("ladle rises", "shell ready"))

    def test_a_mark_is_passed_once_however_long_the_tick(self) -> None:
        self.assertEqual([m.name for m in self.load.passed(59, 60)], ["shell seated"])
        self.assertEqual(self.load.passed(60, 61), [])
        self.assertEqual([(m.name, m.server) for m in self.load.passed(-1, 100)], [("shell seated", True), ("breech slams", False)])

    def test_a_thing_follows_its_carriers_and_stays_where_it_is_left(self) -> None:
        nodes = [Node("ladle", travel="l", slide=(0, 0, 1)), Node("chain", travel="c", slide=(-1, 0, 0)), Node("breech", travel="b", slide=(0, 1, 0)), Node("barrel")]
        at = lambda t: self.load.ridden("shell", nodes, t)[:3, 3].round(6).tolist()
        self.assertEqual(at(0), [0, 0, 0])
        self.assertEqual(at(30), [0, 0, 12])
        self.assertEqual(at(60), [-20, 0, 12])
        self.assertEqual(at(70), [-20, 0, 12])      # the chain goes back alone
        data = press()
        data["sequences"]["load"]["carried"]["shell"] = [{"by": "ladle", "at": 5}, {"by": None, "at": 30}]
        gone = read(data, JOINTS, NODES).sequences["load"]
        self.assertIsNone(gone.ridden("shell", nodes, 4))
        self.assertIsNone(gone.ridden("shell", nodes, 30))
        self.assertIsNotNone(gone.ridden("shell", nodes, 29))

    def test_a_thing_turns_with_what_carries_it(self) -> None:
        nodes = [Node("arm", at=(1, 0, 0), axis="z", travel="a")]
        data = {"format": 1, "machine": "m", "rest": {"arm": 0}, "sequences": {"s": {"length": 10, "carried": {"egg": [{"by": "arm", "at": 0}]}, "steps": [
            {"name": "turn", "start": 0, "length": 10, "moves": [{"joint": "arm", "from": 0, "to": 90, "start": 0, "length": 10, "curve": "even"}]}]}}}
        way = read(data, joints_of_tree(nodes, {"a": (0, 90)})).sequences["s"].ridden("egg", nodes, 10)
        np.testing.assert_allclose(way @ (2, 0, 0, 1), (1, 1, 0, 1), atol=1e-9)

    def test_a_row_of_equal_joints(self) -> None:
        joints = {f"lid {k}": Joint(0, 3, False) for k in "abc"}
        data = {"format": 1, "machine": "m", "rest": dict.fromkeys(joints, 0), "sequences": {"open": {"length": 20, "steps": [
            {"name": "lids", "start": 2, "length": 18, "repeat": {"each": ["a", "b", "c"], "every": 6},
             "moves": [{"joint": "lid #", "from": 0, "to": 3, "start": 0, "length": 5, "curve": "even"}], "marks": [{"name": "clack #", "at": 5, "node": "lid #", "server": True}]}]}}}
        seq = read(data, joints).sequences["open"]
        self.assertEqual(seq.pose(8), {"lid a": 3, "lid b": 0, "lid c": 0})
        self.assertEqual([(m.at, m.name) for m in seq.marks], [(7, "clack a"), (13, "clack b"), (19, "clack c")])
        data["sequences"]["open"]["steps"][0]["repeat"]["every"] = 7
        with self.assertRaisesRegex(ValueError, "after the end of its step"):
            read(data, joints)

    def test_a_wheel_runs_round_and_round(self) -> None:
        joints = {"wheel": Joint(0, 450, True)}
        data = {"format": 1, "machine": "m", "rest": {"wheel": 0}, "sequences": {"run": {"length": 30, "loop": "round", "steps": [
            {"name": "start", "start": 0, "length": 10, "moves": [{"joint": "wheel", "from": 0, "to": 90, "start": 0, "length": 10, "curve": "power 2"}]},
            {"name": "round", "start": 10, "length": 20, "moves": [{"joint": "wheel", "from": 90, "to": 450, "start": 0, "length": 20, "curve": "even"}]}]}}}
        run = read(data, joints).sequences["run"]
        self.assertAlmostEqual(run.pose(15)["wheel"], 180)
        self.assertAlmostEqual(run.pose(30)["wheel"], 90)
        self.assertAlmostEqual(run.pose(20 * 1000 + 15)["wheel"], 180)
        with self.assertRaisesRegex(ValueError, "the loop does not close"):
            read(data, {"wheel": Joint(0, 450, False)})      # a slide is not back after 360 blocks

    def test_one_sequence_goes_on_where_another_ended(self) -> None:
        data = small(("ladle", 0, 5, 0, 10, "even"))
        data["sequences"] = {"back": {"after": "s", "length": 10, "steps": [{"name": "down", "start": 0, "length": 10, "moves": [
            {"joint": "ladle", "from": 5, "to": 0, "start": 0, "length": 10, "curve": "even"}]}]}, **data["sequences"]}
        self.assertEqual(read(data, JOINTS).sequences["back"].pose(0)["ladle"], 5)
        data["sequences"]["s"]["after"] = "back"
        with self.assertRaisesRegex(ValueError, "cannot come after"):
            read(data, JOINTS)


class TrackTests(unittest.TestCase):
    def test_straight_pieces_stay_close_to_the_curve(self) -> None:
        seq = read(small(("ladle", 0, 12, 3, 9, "power 2.6"), ("chain", 0, 20, 0, 40, "heavy .35"), ("ladle", 12, 1, 20, 20, "ease")), JOINTS).sequences["s"]
        tracks = seq.tracks()
        for t in np.linspace(0, 40, 4001):
            for k, v in pose_from(tracks, t).items():
                self.assertLess(abs(v - seq.pose(t)[k]), 0.0051, f"{k} at {t}")
        self.assertLess(sum(map(len, tracks.values())), 200)

    def test_the_contact_check_finds_a_breech_that_shuts_on_the_chain(self) -> None:
        def box(*sides) -> BlockMesh:
            m = BlockMesh()
            m.box(*sides, "iron")
            return m

        nodes = [Node("chain", mesh="chain", travel="c", slide=(1, 0, 0)), Node("breech", mesh="breech", travel="b", slide=(0, -1, 0))]
        sweep = Sweep({"chain": box((-40, 1), (0, 1), (0, 1)), "breech": box((4, 5), (9.5, 12), (0, 1))}, nodes)
        for back, faults in ((70, 0), (110, 1)):
            data = press()
            del data["needs"]
            load = data["sequences"]["load"]
            load["length"], load["steps"][2]["start"] = 130, back - 10
            load["steps"][2]["moves"][0]["start"], load["steps"][2]["length"] = 0, 10
            tracks = read(data, JOINTS, NODES).sequences["load"].tracks()
            del tracks["ladle"]
            self.assertEqual(len(check_motion(sweep, tracks, expected=("chain", "breech"))), faults, back)


class RefusedTests(unittest.TestCase):
    def refused(self, data: dict, words: str, joints=JOINTS) -> None:
        with self.assertRaisesRegex(ValueError, words):
            read(data, joints, NODES)

    def test_planted_faults(self) -> None:
        def change(*path, to):
            data = press()
            at = data
            for k in path[:-1]:
                at = at[k]
            at[path[-1]] = to
            return data

        step = ("sequences", "load", "steps", 1)
        move = (*step, "moves", 0)
        for path, to, words in (
            (("format",), 2, "reads format 1"),
            (("colour",), "red", 'unknown field "colour"'),
            ((*move, "speed"), 2, 'unknown field "speed"'),
            ((*move, "joint"), "claw", 'no joint "claw"'),
            ((*move, "curve"), "bounce", "is no curve"),
            ((*move, "start"), 0.5, "whole number of ticks"),
            ((*move, "length"), 0, "whole number of ticks"),
            ((*move, "to"), 21, "its way is 0 to 20"),
            ((*move, "to"), float("nan"), "is not a number"),
            ((*move, "to"), 19, "stands at 19 at tick 60, but its move begins at 20"),
            ((*move, "length"), 31, "after the end of its step"),
            ((*step, "length"), 90, "the sequence at 100"),
            ((*step, "name"), "ladle rises", "two steps are called"),
            ((*step, "marks", 0, "node"), "claw", 'no part "claw"'),
            ((*step, "marks", 0, "server"), 1, "not true or false"),
            (("sequences", "load", "steps", 2, "wait"), "x" * 0, "is not a name"),
            (("sequences", "load", "carried", "shell"), [], "carriers at rising times"),
            (("sequences", "load", "loop"), "nowhere", "to go back to"),
            (("rest",), {"ladle": 0, "chain": 0}, '"rest" does not say'),
            (("needs", 0, "at"), 5, '"breech" moves at tick 70, but "chain" is not at 5'),
        ):
            with self.subTest(words):
                self.refused(change(*path, to=to), words)

    def test_the_breech_may_not_move_before_the_chain_is_back(self) -> None:
        data = press()
        del data["sequences"]["load"]["steps"][2]
        self.refused(data, '"breech" moves at tick 70, but "chain" is not at 0 then')
        both = small(("chain", 0, 5, 0, 5, "even"), ("chain", 5, 0, 5, 5, "even"), ("breech", 0, 9, 0, 40, "even"))
        both["needs"] = [{"to move": "breech", "joint": "chain", "at": 0}]
        self.refused(both, '"chain" is not at 0 then')      # it is home again at both ends of the breech's way, but not between

    def test_moves_that_overlap_and_a_wait_in_the_middle_of_a_move(self) -> None:
        self.refused(small(("ladle", 0, 5, 0, 10, "even"), ("ladle", 5, 0, 9, 5, "even")), "overlap at tick 9")
        data = small(("ladle", 0, 5, 0, 10, "even"))
        data["sequences"]["s"]["steps"].append({"name": "b", "start": 5, "length": 5, "wait": "steam"})
        self.refused(data, 'under way at tick 5, where the clock waits for "steam"')

    def test_all_faults_are_named_at_once_and_a_name_written_twice_too(self) -> None:
        data = press()
        for s in data["sequences"]["load"]["steps"][:2]:
            s["moves"][0]["curve"] = "bounce"
        with self.assertRaises(ValueError) as e:
            read(data, JOINTS, NODES)
        self.assertEqual(len(str(e.exception).splitlines()), 2)
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / "m.moves.json"
            p.write_text(json.dumps(press()))
            self.assertEqual(read(p, JOINTS, NODES).name, "example_press")
            p.write_text('{"format": 1, "format": 1}')
            with self.assertRaisesRegex(ValueError, "written twice"):
                read(p, JOINTS)

    def test_a_geared_part_cannot_be_driven(self) -> None:
        part = {"parts": [{"name": "wheel", "turn": [0, 360]}, {"name": "cog", "turn": [0, 360]}, {"name": "foot"}], "geared": {"cog": ["wheel", -2]}}
        self.assertEqual(joints_of_part(part), {"wheel": Joint(0, 360, True)})


if __name__ == "__main__":
    unittest.main()
