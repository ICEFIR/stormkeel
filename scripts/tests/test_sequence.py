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
from ship_parts.sequence import MOST, Joint, curve, joints_of_part, joints_of_tree, read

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
        for name in ("even", "ease", "power 1.7", "power 4", "heavy .01", "heavy .35", "heavy 1"):
            y = np.array([curve(name).way(v) for v in u])
            with self.subTest(name):
                self.assertAlmostEqual(y[0], 0)
                self.assertAlmostEqual(y[-1], 1)
                self.assertGreaterEqual(np.diff(y).min(), 0)
                slope = np.array([curve(name).slope(v) for v in u])
                np.testing.assert_allclose(np.diff(y) * 200, (slope[1:] + slope[:-1]) / 2, atol=0.6)
                bend = curve(name).bend or 1.0      # `tracks` counts on this
                for part in (slope[u <= bend], slope[u >= bend]):
                    self.assertTrue((np.diff(part) >= -1e-12).all() or (np.diff(part) <= 1e-12).all())

    def test_values_in_between(self) -> None:
        for name, u, y in (("even", .25, .25), ("ease", .25, .15625), ("power 2", .5, .25), ("heavy .5", .25, 1 / 12), ("heavy .5", .75, 2 / 3)):
            self.assertAlmostEqual(curve(name).way(u), y, msg=name)

    def test_other_names_are_refused(self) -> None:
        for name in ("", "bounce", "power", "power 0.5", "power 4.1", "power nan", "power 1e999", "heavy 0", "heavy 0.001", "heavy 2", "ease 2"):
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
        def wheel(name: str, was: float, to: float, how: str, **more) -> dict:
            return {name: {"length": 20, **more, "steps": [{"name": name, "start": 0, "length": 20, "marks": [{"name": "click", "at": 5, "node": "wheel"}],
                                                            "moves": [{"joint": "wheel", "from": was, "to": to, "start": 0, "length": 20, "curve": how}]}]}}

        joints = {"wheel": Joint(0, 450, True)}
        data = {"format": 1, "machine": "m", "rest": {"wheel": 0}, "sequences": {**wheel("start", 0, 90, "power 2"), **wheel("round", 90, 450, "even", after="start", loop=True)}}
        run = read(data, joints).sequences["round"]
        self.assertAlmostEqual(run.pose(5)["wheel"], 180)       # angles are not wrapped: 90 to 450 is a full turn
        self.assertAlmostEqual(run.pose(20)["wheel"], 90)
        self.assertAlmostEqual(run.pose(20 * 1000 + 5)["wheel"], 180)
        self.assertEqual(run.end(), {"wheel": 450})
        self.assertEqual([len(run.passed(a, b)) for a, b in ((4, 5), (5, 24), (5, 25), (0, 100), (25, 5), (2005, 2025))], [1, 0, 1, 5, 0, 1])
        with self.assertRaisesRegex(ValueError, "the loop does not close"):
            read(data, {"wheel": Joint(0, 450, False)})      # a slide is not back after 360 blocks
        data["sequences"]["round"]["steps"][0]["marks"][0]["server"] = True
        with self.assertRaisesRegex(ValueError, "a loop cannot wait, carry a thing or have marks for the server"):
            read(data, joints)

    def test_at_the_seam_the_old_round_speaks_first(self) -> None:
        data = small(loop=True)
        data["sequences"]["s"]["steps"][0]["marks"] = [{"name": n, "at": at, "node": "ladle"} for n, at in (("start", 0), ("end", 40), ("end too", 40), ("start too", 0))]
        seq = read(data, JOINTS).sequences["s"]
        self.assertEqual([m.name for m in seq.passed(39, 40)], ["end", "end too", "start", "start too"])
        self.assertEqual([m.name for m in seq.passed(-1, 0)], ["start", "start too"])
        self.assertEqual([m.name for m in seq.passed(79.5, 80.5)], ["end", "end too", "start", "start too"])
        self.assertEqual(seq.passed(40, 79), [])

    def test_the_later_move_counts_at_a_shared_end_and_a_gap_holds(self) -> None:
        seq = read(small(("ladle", 0, 5, 0, 10, "even"), ("ladle", 5, 0, 10, 10, "even"), ("ladle", 0, 8, 30, 10, "power 2")), JOINTS).sequences["s"]
        self.assertEqual([seq.pose(t)["ladle"] for t in (10, 12.5, 20, 25.5, 30, 35)], [5, 3.75, 0, 0, 0, 2])

    def test_of_two_steps_that_begin_together_the_later_in_the_file_gives_the_name(self) -> None:
        data = small(length=10)
        data["sequences"]["s"]["steps"] = [{"name": n, "start": 0, "length": 5} for n in ("b", "a")]
        self.assertEqual(read(data, JOINTS).sequences["s"].step(3).name, "a")

    def test_a_sequence_may_run_while_another_waits_for_it(self) -> None:
        def data(home: float) -> dict:
            d = press()
            d["needs"] = []
            d["sequences"]["load"]["steps"][1]["wait"] = "gate"
            d["sequences"] = {"gate": {"length": 20, "steps": [{"name": "open and shut", "start": 0, "length": 20, "moves": [
                {"joint": "breech", "from": 0, "to": 5, "start": 0, "length": 10, "curve": "even"}, {"joint": "breech", "from": 5, "to": home, "start": 10, "length": 10, "curve": "even"}]}]}, **d["sequences"]}
            return d

        self.assertEqual(read(data(0), JOINTS, NODES).sequences["gate"].pose(10), {"ladle": 12, "chain": 0, "breech": 5})
        with self.assertRaisesRegex(ValueError, '"load" waits for it and goes on from its own pose, but "breech" ends at 1 and began at 0'):
            read(data(1), JOINTS, NODES)
        for more in ({"after": "load"}, {"loop": True}):
            twice = data(0)
            twice["sequences"]["gate"] |= more
            with self.assertRaisesRegex(ValueError, "no other place, and no loop"):
                read(twice, JOINTS, NODES)
        itself = data(0)
        itself["sequences"]["gate"]["steps"][0]["wait"] = "load"
        with self.assertRaisesRegex(ValueError, "cannot come after"):
            read(itself, JOINTS, NODES)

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
        for how in ("ease", "power 1", "power 1.2", "power 4", "heavy .01", "heavy .35"):
            for long in (1, 9, 40):
                with self.subTest(how, long=long):
                    seq = read(small(("chain", 0, 20, 0, long, how)), JOINTS).sequences["s"]
                    track = seq.tracks()["chain"]
                    looks = np.linspace(0, long, 20011)
                    off = np.interp(looks, *zip(*track)) - [seq.pose(t)["chain"] for t in looks]
                    self.assertLess(np.abs(off).max(), 0.005 + 1e-9)
                    self.assertLess(len(track), 200)

    def test_a_turning_joint_is_measured_at_its_outermost_corner(self) -> None:
        nodes = [Node("arm", axis="z", travel="a")]
        data = small()
        data["rest"] = {"arm": 0}
        data["sequences"]["s"]["steps"][0]["moves"] = [{"joint": "arm", "from": 0, "to": 90, "start": 0, "length": 5, "curve": "power 3"}]
        seq = read(data, joints_of_tree(nodes, {"a": (0, 90)})).sequences["s"]
        for no in (None, {}, {"arm": 0}, {"arm": float("nan")}):
            with self.assertRaisesRegex(ValueError, "how many blocks its outermost corner lies from its axis"):
                seq.tracks(no)
        for far in (1, 40):
            track = seq.tracks({"arm": far})["arm"]
            off = [abs(np.interp(t, *zip(*track)) - seq.pose(t)["arm"]) for t in np.linspace(0, 5, 5003)]
            self.assertLess(np.radians(max(off)) * far, 0.005 + 1e-9)

    def test_a_joint_that_only_stands_is_in_the_table(self) -> None:
        data = small(("chain", 0, 20, 5, 10, "even"))
        data["rest"]["ladle"] = 7
        self.assertEqual(read(data, JOINTS).sequences["s"].tracks(), {"ladle": [(0, 7), (40, 7)], "chain": [(0, 0), (5, 0), (15, 20), (40, 20)], "breech": [(0, 0), (40, 0)]})

    def test_the_contact_check_sees_a_pose_left_by_the_sequence_before(self) -> None:
        nodes = [Node("chain", mesh="chain", travel="c", slide=(1, 0, 0)), Node("ladle", mesh="ladle", travel="l", slide=(0, 0, 1))]
        cube = BlockMesh()
        cube.box((0, 1), (0, 1), (0, 1), "iron")
        over = BlockMesh()
        over.box((9, 10), (0, 1), (-7, -6), "iron")      # in the way of the chain only when the ladle is up at 7
        sweep = Sweep({"chain": cube, "ladle": over}, nodes)
        for up, faults in ((7, ["chain cuts into ladle at frame 4"]), (3, [])):
            data = small(("ladle", 0, up, 0, 10, "even"))
            del data["rest"]["breech"]
            data["sequences"]["push"] = {"after": "s", "length": 10, "steps": [{"name": "push", "start": 0, "length": 10, "moves": [
                {"joint": "chain", "from": 0, "to": 20, "start": 0, "length": 10, "curve": "even"}]}]}
            self.assertEqual(check_motion(sweep, read(data, JOINTS).sequences["push"].tracks(), expected=("chain", "ladle")), faults)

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
            del tracks["ladle"]     # it is not in this small tree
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
            (("format",), True, "format is True, but this reads format 1"),
            (("format",), None, "format is None"),
            (("machine",), None, "None is not a name"),
            (("rest",), None, "rest: is not a table"),
            (("rest", "ladle"), 10 ** 400, "is not a number from"),
            (("rest", "ladle"), 10 ** 5000, "a int is not a number from"),
            (("rest", "?"), 0, 'no joint "[?]"'),
            (("sequences", ""), {}, "'' is not a name"),
            (("sequences", "load"), None, "is not a table of fields"),
            (("sequences", "load", "steps"), None, "is not a list"),
            (("sequences", "load", "length"), 10 ** 400, "whole number of ticks"),
            (("sequences", "load", "length"), MOST + 1, "whole number of ticks"),
            (("sequences", "load", "loop"), 1, "1 is not true or false"),
            (step, None, "step 2: is not a table of fields"),
            ((*step, "repeat"), {"each": ["a", 1], "every": 1}, "1 is not a name"),
            ((*move, "joint"), "?", 'no joint "[?]"'),
            ((*move, "joint"), ["chain"], "is not a name"),
            ((*move, "curve"), None, "None is not a name"),
            ((*move, "to"), True, "True is not a number"),
            ((*step, "marks", 0, "node"), "?", 'no part "[?]"'),
            ((*step, "marks", 0, "name"), None, "None is not a name"),
            ((*step, "marks", 0, "at"), 0, "at the very tick where the clock waits"),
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
            (("rest",), {"ladle": 0, "chain": 0}, '"rest" does not say'),
            (("needs", 0, "server"), True, "looked at here and not by the server"),
            (("needs", 0, "joint"), "breech", "cannot be together"),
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

    def test_a_condition_on_a_joint_that_something_else_steers(self) -> None:
        joints = JOINTS | {"turret": Joint(-90, 90, True)}
        data = press()
        data["needs"].append({"to move": "breech", "joint": "turret", "at": 0})
        self.refused(data, '"rest" does not name "turret": add it, or "server": true', joints)
        data["needs"][1]["server"] = True
        self.assertEqual([(n.joint, n.server) for n in read(data, joints, NODES).needs], [("chain", False), ("turret", True)])
        data["needs"].append({"to move": "breech", "joint": "turret", "at": 10, "server": True})
        self.refused(data, '"breech" asks for "turret" at 10, which cannot be together', joints)
        data["needs"][1:] = [{"to move": "turret", "joint": "chain", "at": 0}]
        self.refused(data, '"turret" is to move, but "rest" does not name it', joints)

    def test_a_sequence_that_could_never_start(self) -> None:
        joints = JOINTS | {"turret": Joint(-90, 90, True)}
        data = press()
        data["needs"] += [{"to move": m, "joint": "turret", "at": at, "server": True} for m, at in (("chain", 0), ("breech", 10))]
        self.refused(data, 'sequence "load": can never start: "chain" asks for "turret" at 0 and "breech" at 10', joints)
        move = lambda joint, was, to, start: {"joint": joint, "from": was, "to": to, "start": start, "length": 5, "curve": "even"}
        shut = {"length": 10, "steps": [{"name": "shut", "start": 0, "length": 10, "moves": [move("breech", 0, 9, 0), move("breech", 9, 0, 5)]}]}
        data["sequences"]["load"]["steps"][3]["moves"] = []
        data["sequences"]["shut"] = shut
        read(data, joints, NODES)       # in two runs the turret may stand at two places
        data["sequences"]["load"]["steps"][1]["wait"] = "shut"
        self.refused(data, 'sequence "shut": can never start: "breech" asks for "turret" at 10 and "chain" at 0', joints)

    def test_an_odd_value_anywhere_is_refused_by_name_or_does_no_harm(self) -> None:
        def places(v, path=()):
            yield path
            for k, w in v.items() if isinstance(v, dict) else enumerate(v) if isinstance(v, list) else ():
                yield from places(w, (*path, k))

        whole = press()
        whole["sequences"]["load"] |= {"after": "none", "loop": False}
        whole["sequences"]["none"] = {"length": 1, "steps": []}
        whole["sequences"]["load"]["steps"][0]["repeat"] = {"each": ["a"], "every": 0}
        whole["needs"][0]["server"] = False
        read(whole, JOINTS, NODES)
        kept = 0
        for path in list(places(whole))[1:]:
            for odd in (None, True, -1, 0, 7, 10 ** 400, 0.5, float("inf"), float("nan"), "", "?", "load", [], [None], [[]], {}, {"a": None}):
                data = json.loads(json.dumps(whole))
                at = data
                for k in path[:-1]:
                    at = at[k]
                at[path[-1]] = odd
                with self.subTest(path=path, odd=str(odd)[:20]):
                    try:
                        machine = read(data, JOINTS, NODES)
                    except ValueError as e:
                        self.assertRegex(str(e), r"^\w+.*: ")
                        continue
                    kept += 1
                    for seq in machine.sequences.values():
                        seq.pose(seq.length / 2), seq.tracks(), seq.passed(-1, seq.length)
        self.assertGreater(kept, 20)

    def test_what_is_no_file_at_all(self) -> None:
        for data in (None, [], 3, {}):
            self.refused(data, "file: ")
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / "m.moves.json"
            for text in ("", "null", "[" * 100_000, '{"format": 1' + "0" * 5000 + "}"):
                p.write_text(text)
                self.refused(p, "file: ")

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
