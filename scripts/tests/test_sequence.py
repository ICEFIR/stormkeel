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
from ship_parts.clearance import CONTACT, Sweep, absent, check_held, check_motion, pose_from
from ship_parts.motion import Node, world_matrices
from ship_parts.sequence import MOST, Follower, Joint, Sequence, curve, followers_of_part, joints_of_part, joints_of_tree, read, shown_of_part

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
        for name in ("even", "ease", "power 1.7", "power 4", "brake 1", "brake 1.8", "brake 4", "heavy .01", "heavy .35", "heavy 1"):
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
        for name, u, y in (("even", .25, .25), ("ease", .25, .15625), ("power 2", .5, .25), ("brake 2", .25, .4375), ("heavy .5", .25, 1 / 12), ("heavy .5", .75, 2 / 3)):
            self.assertAlmostEqual(curve(name).way(u), y, msg=name)

    def test_other_names_are_refused(self) -> None:
        for name in ("", "bounce", "power", "power 0.5", "power 4.1", "power nan", "power 1e999", "brake 0.9", "brake 5", "heavy 0", "heavy 0.001", "heavy 2", "ease 2"):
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

    def handed(self, turret_need: dict | None = None, both: bool = False) -> tuple[Sequence, list[Node]]:
        """A shell goes from a tray to a barrel on the hull. The tray stands on a turret that somebody turns; with `both` what takes it stands there too."""
        nodes = [Node("turret", axis="z", travel="t"), Node("tray", parent="turret", at=(3, 0, 0), travel="s", slide=(0, 0, 1)), Node("barrel", at=(3, 0, 5)), Node("breech", parent="turret", at=(3, 0, 5))]
        data = {"format": 1, "machine": "m", "rest": {"tray": 0}, "needs": [turret_need] if turret_need else [], "sequences": {"load": {
            "length": 20, "carried": {"shell": [{"by": "tray", "at": 0}, {"by": "breech" if both else "barrel", "at": 10}]},
            "steps": [{"name": "up", "start": 0, "length": 10, "moves": [{"joint": "tray", "from": 0, "to": 5, "start": 0, "length": 10, "curve": "even"}]}]}}}
        return read(data, joints_of_tree(nodes, {"t": (-180, 180), "s": (0, 5)}), [n.name for n in nodes]).sequences["load"], nodes

    def test_a_handover_that_depends_on_a_free_joint_is_refused(self) -> None:
        load, nodes = self.handed()
        with self.assertRaisesRegex(ValueError, 'hands "shell" to "barrel", but there it would jump: nothing holds turret still'):
            load.ridden("shell", nodes, 0)
        with self.assertRaisesRegex(ValueError, "nothing holds turret still"):
            load.loads("shell", BlockMesh(), nodes)

    def test_a_joint_that_carries_both_may_stand_anywhere(self) -> None:
        load, nodes = self.handed(both=True)
        np.testing.assert_allclose(load.ridden("shell", nodes, 20)[:3, 3], (0, 0, 5))

    def test_a_joint_that_is_held_away_from_rest_counts_where_it_is_held(self) -> None:
        load, nodes = self.handed({"to move": "tray", "joint": "turret", "at": 90, "server": True})
        np.testing.assert_allclose(load.ridden("shell", nodes, 9.999999)[:3, 3], load.ridden("shell", nodes, 10)[:3, 3], atol=1e-5)
        self.assertEqual(load.tracks()["turret"], [(0, 90), (10, 90), (20, 90)])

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
        for how in ("ease", "power 1", "power 1.2", "power 4", "brake 1.2", "brake 4", "heavy .01", "heavy .35"):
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


class FollowerTests(unittest.TestCase):
    CRANK = ((0.0, 0.0), (90.0, 2.0), (270.0, -2.0), (360.0, 0.0))
    ROD, FREE = Joint(-2, 2, False), Joint(-180, 180, True)

    def machine(self, moves, followers, rest=("wheel",), joints=None):
        data = small(*moves)
        data["rest"] = dict.fromkeys(rest, 0)
        return read(data, joints or {"wheel": Joint(-1000, 1000, True), "ladle": Joint(0, 14, False)}, (), followers).sequences["s"]

    def test_poses_and_tables_agree(self) -> None:
        followers = {"rod": Follower("cog", self.CRANK, self.ROD), "cog": Follower("wheel", -2, self.FREE), "stage": Follower("ladle", ((0.0, 0.0), (7.0, 0.0), (14.0, 7.0)), Joint(0, 7, False))}
        seq = self.machine([("wheel", 0, 500, 0, 30, "ease"), ("wheel", 500, -100, 30, 10, "power 2"), ("ladle", 0, 14, 0, 40, "heavy .5")], followers, ("wheel", "ladle"))
        self.assertEqual(list(seq.followers), ["cog", "rod", "stage"])
        tracks = seq.tracks({"wheel": 3, "cog": 9})
        for t in np.linspace(0, 40, 3001):
            pose, table = seq.pose(t), pose_from(tracks, t)
            for k, far in (("wheel", 3), ("cog", 9), ("rod", None), ("ladle", None), ("stage", None)):
                off = abs(pose[k] - table[k])
                self.assertLess(np.radians(off) * far if far else off, 0.005 + 1e-9, f"{k} at {t}")
        self.assertAlmostEqual(self.machine([("wheel", 0, 45, 0, 40, "even")], {"rod": Follower("wheel", self.CRANK, self.ROD)}).end()["rod"], 1)
        with self.assertRaisesRegex(ValueError, '"cog" turns: say in `reach`'):
            seq.tracks({"wheel": 3})

    def test_a_follower_of_a_joint_that_the_file_leaves_alone_is_left_out(self) -> None:
        self.assertEqual(self.machine([("wheel", 0, 5, 0, 40, "even")], {"stage": Follower("ladle", 2, self.ROD)}).pose(0), {"wheel": 0})

    def test_only_one_full_turn_that_ends_as_it_began_begins_again(self) -> None:
        for corners, looks in ((((0.0, 0.0), (360.0, 2.0)), {360: 2, 400: 2, -5: 0}), (((0.0, 0.0), (360.0, 1.0), (720.0, 0.0)), {360: 1, 720: 0, 1080: 0}),
                               (((-0.1, 0.12345), (90.0, 2.0), (359.9, 0.12345)), {-270: 2, 450: 2, 810: 2})):
            for at, value in looks.items():
                self.assertAlmostEqual(Follower("wheel", corners, self.ROD).at(at), value, 4, (corners, at))

    def test_faults(self) -> None:
        for followers, words in (({"wheel": Follower("ladle", 1, self.FREE)}, "cannot be driven too"), ({"a": Follower("b", 1, self.FREE), "b": Follower("a", 1, self.FREE)}, "follows itself"),
                                 ({"a": Follower("claw", 1, self.FREE)}, '"a" follows "claw", which is no joint'), ({"a": Follower("wheel", float("nan"), self.FREE)}, "neither a number nor corners"),
                                 ({"a": Follower("wheel", ((1.0, 0.0), (0.0, 1.0)), self.FREE)}, "neither a number nor corners")):
            with self.subTest(words), self.assertRaisesRegex(ValueError, words):
                self.machine([], followers)
        with self.assertRaisesRegex(ValueError, 'no joint "cog"'):
            self.machine([("cog", 0, 5, 0, 40, "even")], {"cog": Follower("wheel", 1, self.FREE)})

    def test_a_loop_closes_only_if_its_followers_do(self) -> None:
        def loop(followers):
            data = small(("wheel", 0, 360, 0, 40, "even"), loop=True)
            data["rest"] = {"wheel": 0}
            return read(data, {"wheel": self.FREE}, (), followers)

        loop({"cog": Follower("wheel", -2, self.FREE), "rod": Follower("cog", self.CRANK, self.ROD)})
        for followers, who in (({"slow": Follower("wheel", 0.5, self.FREE)}, '"slow" begins at 0 and ends at 180'), ({"rack": Follower("wheel", 0.01, Joint(0, 9, False))}, '"rack" begins at 0 and ends at 3.6'),
                               ({"slow": Follower("wheel", 1.25, self.FREE), "rod": Follower("slow", self.CRANK, self.ROD)}, '"rod" begins at 0 and ends at 2')):      # by way of another one
            with self.subTest(who), self.assertRaisesRegex(ValueError, f"the loop does not close: {who}"):
                loop(followers)

    def test_a_follower_keeps_to_its_own_way_also_between_the_ends(self) -> None:
        hill = ((0.0, 0.0), (90.0, 2.0), (360.0, 0.0))
        for to, most, fine in ((360, 2, True), (360, 1, False), (40, 1, True), (-300, 1, False), (720, 1.99, False)):
            followers = {"rod": Follower("wheel", hill, Joint(0, most, False))}
            with self.subTest(to=to, most=most):
                if fine:
                    self.machine([("wheel", 0, to, 0, 40, "even")], followers)
                else:
                    with self.assertRaisesRegex(ValueError, f'"rod" follows "wheel" to 2, but its way is 0 to {most}'):
                        self.machine([("wheel", 0, to, 0, 40, "even")], followers)
        with self.assertRaisesRegex(ValueError, '"tip" follows "rod" to 6'):       # by way of another one
            self.machine([("wheel", 0, 360, 0, 40, "even")], {"rod": Follower("wheel", hill, Joint(0, 2, False)), "tip": Follower("rod", 3, Joint(0, 5, False))})

    def test_a_turn_without_end_may_go_on_and_a_short_one_not(self) -> None:
        self.machine([("wheel", 0, 5000, 0, 40, "even")], {}, joints={"wheel": Joint(-180, 180, True)})
        with self.assertRaisesRegex(ValueError, "its way is -90 to 90"):
            self.machine([("wheel", 0, 91, 0, 40, "even")], {}, joints={"wheel": Joint(-90, 90, True)})
        with self.assertRaisesRegex(ValueError, "its way is -180 to 180"):      # blocks have an end
            self.machine([("wheel", 0, 181, 0, 40, "even")], {}, joints={"wheel": Joint(-180, 180, False)})

    def test_times_always_rise(self) -> None:
        for first in (-0.1, 0.1, -1 / 3, 0.7, -123.456):
            follower = Follower("wheel", ((first, 0.0), (first + 90.3, 1.0), (first + 200, -1.0), (first + 360, 0.0)), self.ROD)
            for leader in ([(0.0, -360.0), (40.0, 360.0)], [(0.0, 1080.0), (7.0, first), (40.0, -1080.0)], [(0.0, first - 360), (13.0, first + 720), (14.0, first + 720), (40.0, first)]):
                track = follower.track(leader)
                self.assertTrue((np.diff([t for t, _ in track]) > 0).all(), (first, leader))
                looks = np.linspace(0, 40, 4001)
                np.testing.assert_allclose(np.interp(looks, *zip(*track)), [follower.at(v) for v in np.interp(looks, *zip(*leader))], atol=1e-9)

    def test_from_a_part_file(self) -> None:
        part = {"parts": [{"name": "wheel", "turn": [0, 360]}, {"name": "rod", "slide": [-2, 2]}, {"name": "cog", "turn": [0, 720]}], "geared": {"rod": ["wheel", [[0, 0], [360, 2]]], "cog": ["wheel", -2]}}
        self.assertEqual(followers_of_part(part), {"rod": Follower("wheel", ((0, 0), (360, 2)), Joint(-2, 2, False)), "cog": Follower("wheel", -2, Joint(0, 720, True))})


class WhenAPartIsThere(unittest.TestCase):
    PART = {"parts": [{"name": "base", "parent": None}, {"name": "raw", "parent": "base"}, {"name": "gun", "parent": "base"}, {"name": "half", "parent": "gun"}, {"name": "slab", "parent": "half"}],
            "shown": {"raw": ["heat", 1, 2], "gun": ["heat", 2], "slab": ["lift", 0, 5]}}

    def test_times_come_from_the_joints(self) -> None:
        tracks = {"heat": [(0.0, 0.0), (10.0, 0.0), (11.0, 1.0), (30.0, 1.0), (31.0, 2.0), (60.0, 2.0), (62.0, 0.0), (80.0, 0.0)], "lift": [(0.0, 0.0), (40.0, 0.0), (50.0, 10.0), (80.0, 10.0)]}
        there = shown_of_part(self.PART, tracks)
        self.assertEqual(set(there), {"raw", "gun", "half", "slab"})
        for t in np.arange(0, 80, 0.125):
            heat, lift = (float(np.interp(t, *zip(*tracks[k]))) for k in ("heat", "lift"))
            gone = {name for name, yes in {"raw": 1 <= heat < 2, "gun": heat >= 2, "half": heat >= 2, "slab": heat >= 2 and lift < 5}.items() if not yes}
            self.assertEqual(absent(there, float(t)), gone, f"at {t}")

    def test_by_chance_as_a_plain_look_says(self) -> None:
        chance = np.random.default_rng(3)
        for _ in range(200):
            track = [(float(t), float(v)) for t, v in enumerate(chance.integers(0, 5, 12))]
            low = int(chance.integers(0, 5))
            span = [low] if chance.random() < 0.3 else [low, low + int(chance.integers(1, 3))]
            there = shown_of_part({"parts": [{"name": "base", "parent": None}, {"name": "raw", "parent": "base"}], "shown": {"raw": ["heat", *span]}}, {"heat": track})
            for t in np.arange(0, 11, 0.0625):
                heat = float(np.interp(t, *zip(*track)))
                if t == int(t) or min(abs(heat - v) for v in span) > 1e-3:      # between two corners a sum may miss a whole value by a hair
                    self.assertEqual("raw" not in absent(there, float(t)), low <= heat < (span[1] if len(span) == 2 else np.inf), (track, span, t))

    def test_a_joint_without_a_track_is_refused(self) -> None:
        with self.assertRaisesRegex(ValueError, '"heat"'):
            shown_of_part(self.PART, {"lift": [(0.0, 0.0)]})


def box(*sides) -> BlockMesh:
    m = BlockMesh()
    m.box(*sides, "iron")
    return m


class LoadTests(unittest.TestCase):
    """A tray turns over a block's width above the floor, and a chain pushes the shell off it into a barrel."""

    def setUp(self) -> None:
        self.nodes = [Node("arm", at=(0, 0, 5), mirror="y", axis="x", travel="arm"), Node("tray", parent="arm", mesh="tray"), Node("chain", mesh="chain", travel="chain", slide=(1, 0, 0)), Node("barrel", mesh="barrel")]
        self.meshes = {"tray": box((0, 6), (-1, 1), (-2, -1)), "chain": box((-9, 0), (-1, 1), (4, 6)), "barrel": box((6, 20), (-1, 1), (3, 4))}
        self.joints = joints_of_tree(self.nodes, {"arm": (0, 90), "chain": (0, 20)})
        self.shell = box((0, 6), (-1, 1), (4, 6)).mapped(lambda g: g - (0, 0, 5)).turned("x", -90).moved((0, 0, 5))      # it lies on the tray, which is turned by 90 degrees and mirrored
        self.data = {"format": 1, "machine": "m", "rest": {"arm": 90, "chain": 0}, "sequences": {"s": {"length": 30, "carried": {"shell": [{"by": "tray", "at": 0}, {"by": "chain", "at": 12}, {"by": "barrel", "at": 24}]}, "steps": [
            {"name": "all", "start": 0, "length": 30, "moves": [{"joint": "arm", "from": 90, "to": 0, "start": 0, "length": 10, "curve": "ease"},
                                                                 {"joint": "chain", "from": 0, "to": 8, "start": 12, "length": 12, "curve": "power 1.7"}]}]}}}

    def run_checks(self, data=None, **meshes) -> tuple[list[str], list[str]]:
        seq = read(data or self.data, self.joints, ("tray", "barrel")).sequences["s"]
        more, parts, there = seq.loads("shell", self.shell, self.nodes)
        sweep, tracks = Sweep(self.meshes | meshes | more, [*self.nodes, *parts]), seq.tracks({"arm": 8})
        chain = "shell 2 on chain"      # looked at only while the arm lies level: `check_held` takes parts square to the ship
        held = check_held(sweep, {k: [(t, v) for t, v in track if t >= 12] for k, track in tracks.items()},
                          {chain: {"tray": CONTACT, "barrel": CONTACT}}, {chain: "chain"}, lambda t: absent(there, t))
        return check_motion(sweep, tracks, [(0, 30)], there), held

    def test_each_part_stands_where_the_thing_is(self) -> None:
        seq = read(self.data, self.joints, ("tray", "barrel")).sequences["s"]
        meshes, parts, there = seq.loads("shell", self.shell, self.nodes)
        self.assertEqual({k: v[0] for k, v in there.items()}, {"shell 1 on tray": (0, 12), "shell 2 on chain": (12, 24), "shell 3 on barrel": (24, float("inf"))})
        for t in (0, 3.3, 11.9, 12, 17.7, 24, 30):
            name = next(k for k, ((a, b),) in there.items() if a <= t < b)
            world, way = world_matrices([*self.nodes, *parts], seq.pose(t))[name], seq.ridden("shell", self.nodes, t)
            corners = lambda mesh, m: np.sort((mesh.triangles() @ m[:3, :3].T + m[:3, 3]).reshape(-1, 3).round(6) + 0.0, 0)
            np.testing.assert_allclose(corners(meshes[name], world), corners(self.shell, way), atol=1e-5)

    def test_a_clean_loading_and_planted_faults(self) -> None:
        self.assertEqual(self.run_checks(), ([], []))
        hit, _ = self.run_checks(barrel=box((6, 20), (-1, 1), (3, 4.5)))        # the barrel's floor stands in the way
        self.assertIn("barrel cuts into shell 2 on chain", [line.split(" at ")[0] for line in hit])
        _, loose = self.run_checks(barrel=box((11, 20), (-1, 1), (3, 4)))       # the gap before the barrel is so wide that the shell tips
        self.assertIn("shell 2 on chain is not held", loose[0])
        late = json.loads(json.dumps(self.data))
        late["sequences"]["s"]["carried"]["shell"][1]["at"] = 16               # the chain runs already, the shell still lies there
        self.assertIn("cuts into", self.run_checks(late)[0][0])

    def test_a_thing_that_nobody_holds_is_seen_however_short_its_time(self) -> None:
        nodes = [Node("slide", mesh="slide", travel="slide", slide=(1, 0, 0))]
        data = {"format": 1, "machine": "m", "rest": {"slide": 0}, "sequences": {"s": {"length": 40, "steps": [], "carried": {"shell": [{"by": "slide", "at": 1}, {"by": None, "at": 2}]}}}}
        seq = read(data, {"slide": Joint(0, 9, False)}).sequences["s"]
        for high, words in ((10, ["shell 1 on slide is not held"]), (1, [])):
            more, parts, there = seq.loads("shell", box((0, 1), (0, 1), (high, high + 1)), nodes)
            name = parts[0].name
            found = check_held(Sweep({"slide": box((0, 1), (0, 1), (0, 1))} | more, [*nodes, *parts]), seq.tracks(), {name: {"slide": CONTACT}}, {name: "slide"}, lambda t: absent(there, t))
            self.assertEqual([line.split(" at ")[0] for line in found], words)

    def test_a_handover_in_the_middle_of_a_move_is_exact_in_the_table(self) -> None:
        self.data["sequences"]["s"]["carried"]["shell"] = [{"by": "tray", "at": 3}, {"by": "chain", "at": 13}, {"by": "barrel", "at": 17}]
        followed = {"cam": Follower("arm", ((0.0, 0.0), (50.0, 1.0), (90.0, 0.0)), Joint(0, 1, False))}
        seq = read(self.data, self.joints, ("tray", "barrel"), followed).sequences["s"]
        nodes = [*self.nodes, Node("cam", travel="cam", slide=(1, 0, 0))]
        more, parts, _ = seq.loads("shell", self.shell, nodes)
        for close in (0.005, 5):        # also in the coarsest table
            tracks = seq.tracks({"arm": 8}, close)
            for tick in (3, 13, 17):
                for k, v in seq.pose(tick).items():
                    self.assertIn(tick, [t for t, _ in tracks[k]])
                    self.assertAlmostEqual(pose_from(tracks, tick)[k], v, 12)
            for tick, old, new in ((13, *parts[:2]), (17, *parts[1:])):
                world = world_matrices([*nodes, *parts], pose_from(tracks, tick))
                a, b = (np.sort((more[n.name].triangles() @ world[n.name][:3, :3].T + world[n.name][:3, 3]).reshape(-1, 3).round(7) + 0.0, 0) for n in (old, new))
                np.testing.assert_allclose(a, b, atol=1e-6)

    def test_a_thing_that_is_gone(self) -> None:
        self.data["sequences"]["s"]["carried"]["shell"] = [{"by": "tray", "at": 3}, {"by": None, "at": 9}]
        _, parts, there = read(self.data, self.joints, ("tray",)).sequences["s"].loads("shell", self.shell, self.nodes)
        self.assertEqual((len(parts), there), (1, {"shell 1 on tray": [(3, 9)]}))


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

    def test_names_and_waits_have_a_limit(self) -> None:
        self.refused(small(**{"after": "x" * 65}), "is not a name of at most 64 letters")
        def nested(deep: int) -> dict:
            data = small(length=1)
            data["sequences"] = {f"s{k}": {"length": 1, "steps": [{"name": "a", "start": 0, "length": 1, **({"wait": f"s{k + 1}"} if k < deep else {})}]} for k in range(deep + 1)}
            return data
        read(nested(8), JOINTS)
        self.refused(nested(9), 'sequence "s9": more than 8 sequences wait for each other')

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
