"""Reads a machine's sequence file: which joint moves when, how far and with which curve. The game and the films use the same file.

`docs/design/machine-sequences.md` describes the format. Times are whole ticks of 1/20 second. `read` refuses a file with any fault
and names all it found, so whoever holds a `Machine` need not look again.
"""
from __future__ import annotations

from collections.abc import Callable, Iterable, Mapping
from dataclasses import dataclass, field
from functools import reduce
import json
from math import degrees, floor, inf, isfinite
from pathlib import Path
from typing import Any, NamedTuple

import numpy as np

from ship_parts.block_mesh import BlockMesh
from ship_parts.clearance import Presence, Track, Tracks, both, while_between
from ship_parts.motion import Node, Pose, Travel, world_matrices

FORMAT = 1
TICKS = 20          # in a second
STILL = 2e-3        # blocks, or parts of a turn, by which a thing may lie elsewhere right after a handover, as in the mod
SAME = 1e-6         # two values of a joint that differ less are one
LIKE = 1e-4         # the same for a joint that follows another, whose corners are rounded in the part file
CLOSE = 0.005       # blocks by which the straight pieces of `tracks` may leave the curve
MOST = 1_000_000    # ticks, blocks or degrees: no time and no value lies further from 0
LONGEST = 64        # letters of a name: the game saves it with every machine
HOSTS = 8           # so many sequences may wait for each other, one in the other
STEEPEST = 4        # highest power of a curve


class Joint(NamedTuple):
    least: float
    most: float
    turns: bool     # degrees; otherwise blocks

    def holds(self, value: float) -> bool:
        """Whether it may go there. A turn of 360 degrees or more has no end, as in the game."""
        return self.turns and self.most - self.least >= 360 or self.least - SAME <= value <= self.most + SAME


Joints = Mapping[str, Joint]


def joints_of_part(part: Mapping[str, Any]) -> dict[str, Joint]:
    """The joints that something may drive, from a part file as `part_model.py` writes it."""
    return {p["name"]: Joint(*p[kind], kind == "turn") for p in part["parts"] for kind in ("turn", "slide") if kind in p and p["name"] not in part.get("geared", {})}


class Follower(NamedTuple):
    """A joint that nothing drives: it takes its value from the one it follows, as `geared` in a part file says."""

    leader: str
    how: float | tuple[tuple[float, float], ...]    # times this, or straight between corners (value there, value here)
    joint: Joint    # its own way

    def _round(self) -> bool:
        """Whether the corners cover a whole turn of the leader and end as they began: then they repeat."""
        return not isinstance(self.how, (int, float)) and abs(self.how[-1][0] - self.how[0][0] - 360) < SAME and abs(self.how[-1][1] - self.how[0][1]) < SAME

    def at(self, value: float) -> float:
        if isinstance(self.how, (int, float)):
            return value * self.how
        first = self.how[0][0]
        return float(np.interp(first + (value - first) % 360 if self._round() else value, *zip(*self.how)))

    def steepest(self) -> float:
        if isinstance(self.how, (int, float)):
            return abs(self.how)
        return max(abs((d - b) / (c - a)) for (a, b), (c, d) in zip(self.how, self.how[1:]))

    def _corners(self, low: float, high: float) -> list[float]:
        """Values of the leader strictly between two others at which this list has a corner. Where the list begins again, its first corner speaks for its last."""
        if isinstance(self.how, (int, float)):
            return []
        if not self._round():
            return [c for c, _ in self.how if low < c < high]
        first = self.how[0][0]
        return [v for k in range(floor((low - first) / 360), floor((high - first) / 360) + 1) for c, _ in self.how[:-1] if low < (v := c + 360 * k) < high]

    def over(self, low: float, high: float) -> tuple[float, float]:
        """Least and greatest value while the leader goes from one to the other."""
        values = [self.at(v) for v in (low, *self._corners(low, high), high)]
        return min(values), max(values)

    def track(self, leader: Track) -> Track:
        """This joint's corners from those of its leader, with one more wherever the leader passes a corner of the list. Times always rise."""
        out = [(leader[0][0], self.at(leader[0][1]))]
        for (t, v), (u, w) in zip(leader, leader[1:]):
            for c in sorted(self._corners(min(v, w), max(v, w)), reverse=w < v):
                if out[-1][0] < (when := t + (u - t) * (c - v) / (w - v)) < u:      # else it lies on a corner of the leader but for the last digit
                    out.append((when, self.at(c)))
            out.append((u, self.at(w)))
        return out


def followers_of_part(part: Mapping[str, Any]) -> dict[str, Follower]:
    """The joints that follow another one, from the same file."""
    ways = {p["name"]: Joint(*p[kind], kind == "turn") for p in part["parts"] for kind in ("turn", "slide") if kind in p}
    return {k: Follower(leader, how if isinstance(how, (int, float)) else tuple(map(tuple, how)), ways[k]) for k, (leader, how) in part.get("geared", {}).items()}


def shown_of_part(part: Mapping[str, Any], tracks: Tracks) -> Presence:
    """When each part is there that `shown` in the part file, or in that of a part it rides on, lets come and go. For `check_motion`, together with the
    times of `Sequence.loads`. `tracks` are those of `Sequence.tracks`."""
    own = part.get("shown", {})
    if missing := sorted({joint for joint, *_ in own.values()} - set(tracks)):
        raise ValueError(f'"{missing[0]}" says when a part is there, but has no track: hold it in the sequence')
    up, out = {p["name"]: p.get("parent") for p in part["parts"]}, Presence()
    for name in up:       # a part stands behind the one that carries it
        times = [out[up[name]]] if up[name] in out else []
        if name in own:
            joint, *span = own[name]
            times.append(while_between(tracks[joint], *(v - SAME for v in span)))
        if times:
            out[name] = both(*times) if len(times) == 2 else times[0]
    return out


def joints_of_tree(nodes: Iterable[Node], travel: Travel, followers: Iterable[str] = ()) -> dict[str, Joint]:
    return {n.name: Joint(*travel[n.travel], n.slide is None) for n in nodes if n.travel and n.name not in followers}


class Curve(NamedTuple):
    """How far a move has come, 0 to 1, when `u` of its time is over, 0 to 1. On either side of `bend` the slope only grows or only falls."""

    way: Callable[[float], float]
    slope: Callable[[float], float]
    bend: float | None = None


def curve(name: str) -> Curve:
    kind, _, number = name.partition(" ")
    if name == "even":
        return Curve(lambda u: u, lambda u: 1.0)
    if name == "ease":
        return Curve(lambda u: u * u * (3 - 2 * u), lambda u: 6 * u * (1 - u), 0.5)
    if kind in ("power", "brake", "heavy"):
        try:
            n = float(number)
        except ValueError:
            n = -1.0
        if kind == "power" and 1 <= n <= STEEPEST:
            return Curve(lambda u: u ** n, lambda u: n * u ** (n - 1))
        if kind == "brake" and 1 <= n <= STEEPEST:
            return Curve(lambda u: 1 - (1 - u) ** n, lambda u: n * (1 - u) ** (n - 1))
        if kind == "heavy" and 0.01 <= n <= 1:
            return Curve(lambda u: (u * u / (2 * n) if u < n else u - n / 2) / (1 - n / 2), lambda u: min(u / n, 1.0) / (1 - n / 2))
    raise ValueError(f'"{name}" is no curve: there are even, ease, power 1 to {STEEPEST}, brake 1 to {STEEPEST} and heavy 0.01 to 1')


@dataclass(frozen=True)
class Move:
    joint: str
    start: int      # in the sequence, as all times here
    length: int
    was: float
    to: float
    curve: str
    shape: Curve = field(compare=False, repr=False)

    @property
    def end(self) -> int:
        return self.start + self.length

    def at(self, clock: float) -> float:
        u = min(1.0, max(0.0, (clock - self.start) / self.length))
        return self.was + (self.to - self.was) * self.shape.way(u)


class Mark(NamedTuple):
    at: int
    name: str
    node: str
    server: bool


class Step(NamedTuple):
    name: str
    start: int
    length: int
    wait: str       # what the server must see before the clock goes on; "" for nothing


class Ride(NamedTuple):
    at: int
    by: str         # node; "" when the thing is gone


class Hand(NamedTuple):
    """A thing lies like this on what carries it, from `at` on: the way from where it lay at first to the carrier's own axes."""

    at: int
    by: str
    way: np.ndarray


@dataclass(frozen=True)
class Sequence:
    name: str
    length: int
    steps: tuple[Step, ...]
    moves: tuple[Move, ...]
    marks: tuple[Mark, ...]
    carried: Mapping[str, tuple[Ride, ...]]
    loop: bool          # begins again at its end
    start: Pose         # before the first tick, of every joint in `rest` and of every other one that is held; all poses begin here
    turning: frozenset[str]     # the joints that turn; the others slide
    followers: Mapping[str, Follower]   # leaders first
    held: frozenset[str] = frozenset()      # joints that no goal can move while it runs: what it moves, what its moves need, and what a sequence that waits for it holds
    ways: Joints = field(default_factory=dict)                  # of all joints of the machine
    train: Mapping[str, Follower] = field(default_factory=dict)      # all that follow, also those that follow a joint outside `start`
    _hands: dict[str, tuple[list[Node], list[Hand]]] = field(default_factory=dict, compare=False, repr=False)

    def _own(self, clock: float) -> float:
        """The clock brought between 0 and the end, or into its round."""
        return clock % self.length if self.loop else min(float(self.length), max(0.0, clock))

    def _pose(self, clock: float) -> Pose:
        out = dict(self.start)
        for m in self.moves:      # in the order of time, and moves of one joint never overlap: the last one begun counts
            if m.start <= clock:
                out[m.joint] = m.at(clock)
        return out

    def _whole(self, pose: Pose) -> Pose:
        """With the joints that follow others."""
        for k, f in self.train.items():
            if f.leader in pose:
                pose[k] = f.at(pose[f.leader])
        return pose

    def _looks(self) -> list[tuple[str, Pose]]:
        """Places at which to look at the joints that are not held, which goals may move: each alone, then all together. The mod looks at the same ones."""
        free = {k: j for k, j in self.ways.items() if k not in self.held}
        at = lambda j, share: j.least + share * (j.most - j.least)
        out = []
        for name, j in free.items():
            places = [at(j, share) for share in (0, 0.21, 0.5, 0.83, 1)]
            for follower in self.train:
                chain = [self.train[follower]]
                while chain[-1].leader in self.train:
                    chain.append(self.train[chain[-1].leader])
                if chain[-1].leader == name:
                    looks = [at(j, k / 256) for k in range(257)] + [c for c, _ in (() if isinstance(chain[-1].how, (int, float)) else chain[-1].how) if j.least <= c <= j.most]
                    value = lambda v, chain=chain: reduce(lambda led, f: f.at(led), reversed(chain), v)
                    places += [min(looks, key=value), max(looks, key=value)]
            out += [(name, {name: v}) for v in places]
        return out + [(" and ".join(sorted(free)), {k: at(j, share) for k, j in free.items()}) for share in (0.21, 0.83) if free]

    def _handed(self, thing: str, nodes: list[Node]) -> list[Hand]:
        """How a thing lies on each of its carriers. This is the one place where that is worked out: at a handover it stays where it is, for the pose
        in which all that is held stands then. A handover at which it would jump if a goal had moved another joint is refused."""
        if thing in self._hands and self._hands[thing][0] == nodes:
            return self._hands[thing][1]
        there = {n.name for n in nodes if n.travel}
        out: list[Hand] = []
        lies = np.eye(4)
        for ride in self.carried[thing]:
            here = world_matrices(nodes, self.pose(ride.at))
            last = out[-1] if out else None
            if last:
                lies = here[last.by] @ last.way
            if not ride.by:
                out.append(Hand(ride.at, "", np.eye(4)))
                break
            out.append(Hand(ride.at, ride.by, np.linalg.inv(here[ride.by]) @ lies))
            for name, free in self._looks() if last else ():
                now = world_matrices(nodes, self.pose(ride.at) | {k: v for k, v in self._whole(self._pose(ride.at) | free).items() if k in there})
                if np.abs(now[last.by] @ last.way - now[ride.by] @ out[-1].way).max() > STILL:
                    raise ValueError(f'sequence "{self.name}" hands "{thing}" to "{ride.by}", but there it would jump: nothing holds {name} still, so a joint that moves must need it at one place')
        self._hands[thing] = list(nodes), out
        return out

    def pose(self, clock: float) -> Pose:
        """The value of every joint that the file knows or holds, and of those that follow one, when the machine's clock stands at `clock` ticks,
        whole or not. In a loop the clock runs on over the rounds. A joint that is missing is free: a goal may have put it anywhere."""
        return self._whole(self._pose(self._own(clock)))

    def end(self) -> Pose:
        """The pose at the very end, in a loop before it begins again."""
        return self._whole(self._pose(self.length))

    def step(self, clock: float) -> Step | None:
        """The step that began last; of two that begin together, the one further down in the file."""
        clock = self._own(clock)
        return next((s for s in reversed(self.steps) if s.start <= clock), None)

    def passed(self, before: float, now: float) -> list[Mark]:
        """The marks after `before` and up to `now`, in their order; none when the clock went back. In a loop both clocks run on over the
        rounds, and at the seam the marks of the ending round come before those of the new one. A mark at 0 needs a `before` below 0."""
        if now <= before:
            return []
        if not self.loop:
            return [m for m in self.marks if before < m.at <= now]
        rounds = range(max(0, floor(before / self.length) - 1), floor(now / self.length) + 1)
        return [m for k in rounds for m in self.marks if before < k * self.length + m.at <= now]

    def tracks(self, reach: Mapping[str, float] | None = None, close: float = CLOSE) -> Tracks:
        """Every joint, also one that only stands, as corners with straight lines between them, for `check_motion` and `check_held`.

        No joint by itself takes anything further than `close` blocks from its curve. For a joint that turns this needs `reach`: how far,
        in blocks, the outermost corner of all that rides on it lies from its axis. Where several joints carry one another, their errors add up.

        Whenever a carried thing comes, changes hands or goes, every joint has a corner with its exact value. So no time of `loads` falls
        between two looks, and a thing lies in the new hand as it lay in the old one.
        """
        if not 0 < close < MOST:
            raise ValueError(f"close: {close!r} is not a distance")

        def allowed(joint: str, turns: bool) -> float:
            """In the joint's own unit, for itself and for all that follow it."""
            may = close
            if turns:
                if not 0 < (far := (reach or {}).get(joint, 0)) < MOST:
                    raise ValueError(f'"{joint}" turns: say in `reach` how many blocks its outermost corner lies from its axis')
                may = degrees(close / far)
            return min([may, *(allowed(k, f.joint.turns) / f.steepest() for k, f in self.followers.items() if f.leader == joint and f.steepest())])

        out: Tracks = {joint: [(0.0, v)] for joint, v in self.start.items()}
        moving = {m.joint for m in self.moves}
        hands = {float(ride.at) for rides in self.carried.values() for ride in rides}
        limits = {joint: allowed(joint, joint in self.turning) for joint in moving}
        for m in self.moves:
            corners, may = out[m.joint], limits[m.joint]
            if m.start > corners[-1][0]:
                corners.append((float(m.start), m.was))
            ends = sorted({float(m.start), float(m.end), *(k for k in hands if m.start < k < m.end), *([m.start + m.shape.bend * m.length] if m.shape.bend else [])})
            left = list(zip(ends, ends[1:]))[::-1]
            while left:     # where the slope only grows or only falls, a chord is off by at most a quarter of its length times the change of slope
                a, b = left.pop()
                if abs(m.to - m.was) * (b - a) / m.length / 4 * abs(m.shape.slope((b - m.start) / m.length) - m.shape.slope((a - m.start) / m.length)) > may:
                    left += [((a + b) / 2, b), (a, (a + b) / 2)]
                else:
                    corners.append((b, m.at(b)))
        for corners in out.values():
            if corners[-1][0] < self.length:
                corners.append((float(self.length), corners[-1][1]))
            stands = hands - {at for at, _ in corners}      # in every move they are there already
            corners += [(at, float(np.interp(at, *zip(*corners)))) for at in stands]
            corners.sort()
        for k, f in self.followers.items():
            out[k] = f.track(out[f.leader])
        return out

    def ridden(self, thing: str, nodes: list[Node], clock: float) -> np.ndarray | None:
        """How far a carried thing has been moved and turned from where it lay when it first appeared, as a 4x4 matrix of the ship; None
        while it is not there. At a handover it stays where it is and follows the next one from there."""
        clock = self._own(clock)
        hand = next((h for h in reversed(self._handed(thing, nodes)) if h.at <= clock), None)
        if hand is None or not hand.by:
            return None
        return world_matrices(nodes, self.pose(clock))[hand.by] @ hand.way

    def loads(self, thing: str, mesh: BlockMesh, nodes: list[Node]) -> tuple[dict[str, BlockMesh], list[Node], Presence]:
        """A carried thing for the contact check: one part for each carrier, that rides on it exactly and is there only for its time. Add the
        meshes and nodes to those of the machine, and give the times to `check_motion` as `there`, to `check_held` through `absent`.

        `mesh` is the thing where it lies in the ship when it first appears. The parts are called "shell 1 on ladle", "shell 2 on chain".
        The check compares no parts without a joint between them. So a thing is never held against the carrier it rides on just then, only
        against the one before and the one after."""
        meshes, parts, there = {}, [], {}
        here = self._handed(thing, nodes)
        for i, (ride, after) in enumerate(zip(here, [*here[1:], None])):
            if not ride.by:
                break
            name, local = f"{thing} {i + 1} on {ride.by}", ride.way
            if name in {n.name for n in nodes}:
                raise ValueError(f'there is a part "{name}" already')
            step = -1 if np.linalg.det(local[:3, :3]) < 0 else 1      # a mirrored carrier: the faces must look outward in its own space
            meshes[name] = mesh.mapped(lambda g, m=local, step=step: (g @ m[:3, :3].T + m[:3, 3])[..., ::step, :])
            parts.append(Node(name, parent=ride.by, mesh=name))
            there[name] = [(float(ride.at), inf if after is None else float(after.at))]
        return meshes, parts, there


class Need(NamedTuple):
    move: str
    joint: str
    at: float
    server: bool    # the joint is steered by something else than a sequence: nothing here can look at it, the server must


@dataclass(frozen=True)
class Machine:
    name: str
    rest: Pose
    sequences: Mapping[str, Sequence]
    needs: tuple[Need, ...]


# --- Reading ------------------------------------------------------------------------------------------------

STEP = {"name", "start", "length"}
MOVE = {"joint", "from", "to", "start", "length", "curve"}


class _Reader:
    def __init__(self, joints: Joints, nodes: Iterable[str]):
        self.joints, self.nodes, self.faults = joints, {*nodes, *joints}, list[str]()

    def fault(self, where: str, what: str) -> None:
        self.faults.append(f"{where}: {what}")

    def fields(self, where: str, v: Any, must: set[str], may: set[str] = frozenset()) -> bool:
        if not isinstance(v, dict):
            self.fault(where, "is not a table of fields")
            return False
        for k in sorted(v.keys() - must - may):
            self.fault(where, f'unknown field "{k}"')
        for k in sorted(must - v.keys()):
            self.fault(where, f'"{k}" is missing')
        return must <= v.keys()

    def rows(self, where: str, v: Any) -> list[Any]:
        if isinstance(v, list):
            return v
        self.fault(where, "is not a list")
        return []

    def table(self, where: str, v: Any) -> dict[str, Any]:
        if isinstance(v, dict):
            return v
        self.fault(where, "is not a table")
        return {}

    def text(self, where: str, v: Any) -> str | None:
        if isinstance(v, str) and v.strip() and len(v) <= LONGEST:
            return v
        self.fault(where, f"{_short(v)} is not a name of at most {LONGEST} letters")
        return None

    def tick(self, where: str, v: Any, least: int = 0) -> int:
        if type(v) is int and least <= v <= MOST:
            return v
        self.fault(where, f"{_short(v)} is not a whole number of ticks from {least} to {MOST}")
        return least

    def yes(self, where: str, v: Any) -> bool:
        if type(v) is not bool:
            self.fault(where, f"{_short(v)} is not true or false")
        return v is True

    def value(self, where: str, joint: str | None, v: Any) -> float:
        if type(v) not in (int, float) or not -MOST <= v <= MOST:      # a comparison with NaN is false
            self.fault(where, f"{_short(v)} is not a number from -{MOST} to {MOST}")
            return 0.0
        if (j := self.joints.get(joint)) and not j.holds(v):
            self.fault(where, f'"{joint}" goes to {v:g}, but its way is {j.least:g} to {j.most:g}')
        return float(v)

    def joint(self, where: str, v: Any) -> str | None:
        name = self.text(where, v)
        if name is not None and name not in self.joints:
            self.fault(where, f'there is no joint "{name}"')
            return None
        return name

    def node(self, where: str, v: Any) -> str:
        name = self.text(where, v)
        if name is not None and name not in self.nodes:
            self.fault(where, f'there is no part "{name}"')
        return name or "?"      # with a fault nothing is handed out

    def steps(self, where: str, rows: list[Any], length: int) -> tuple[list[Step], list[Move], list[Mark]]:
        steps: list[Step] = []
        moves: list[Move] = []
        marks: list[Mark] = []
        for i, s in enumerate(rows):
            at = f"{where}, step {i + 1}"
            if not self.fields(at, s, STEP, {"wait", "moves", "marks", "repeat"}):
                continue
            name = self.text(at, s["name"]) or "?"
            at = f'{where}, step "{name}"'
            start, long = self.tick(f"{at}, start", s["start"]), self.tick(f"{at}, length", s["length"], 1)
            if start + long > length:
                self.fault(at, f"ends at tick {start + long}, the sequence at {length}")
            steps.append(Step(name, start, long, self.text(f"{at}, wait", s["wait"]) or "" if "wait" in s else ""))
            each, every = [None], 0
            if "repeat" in s and self.fields(f"{at}, repeat", s["repeat"], {"each", "every"}):
                each = [self.text(f"{at}, repeat", e) for e in self.rows(f"{at}, repeat", s["repeat"]["each"])]
                every = self.tick(f"{at}, repeat", s["repeat"]["every"])
                if not each or len(set(each)) < len(each):
                    self.fault(f"{at}, repeat", "needs names that differ")
            for k, one in enumerate(each):
                put = lambda v: v.replace("#", one) if one is not None and isinstance(v, str) else v
                for m in self.rows(f"{at}, moves", s.get("moves", [])):
                    if self.fields(f"{at}, move", m, MOVE):
                        if joint := self.joint(f"{at}, move", put(m["joint"])):
                            self._move(f'{at}, "{joint}"', m, joint, start + k * every, start + long, moves)
                for m in self.rows(f"{at}, marks", s.get("marks", [])):
                    if self.fields(f"{at}, mark", m, {"name", "at", "node"}, {"server"}):
                        when = start + k * every + self.tick(f"{at}, mark", m["at"])
                        if when > start + long:
                            self.fault(f"{at}, mark", f'{_short(m["name"])} lies after the end of its step')
                        if when == start and "wait" in s:
                            self.fault(f"{at}, mark", f'{_short(m["name"])} lies at the very tick where the clock waits: nobody could tell on which side')
                        marks.append(Mark(when, self.text(f"{at}, mark", put(m["name"])) or "?", self.node(f"{at}, mark", put(m["node"])), self.yes(f"{at}, mark", m.get("server", False))))
        names = [s.name for s in steps]
        for n in sorted({n for n in names if names.count(n) > 1}):
            self.fault(where, f'two steps are called "{n}"')
        for n in sorted({m.name for m in marks if m.server and sum(m.name == o.name for o in marks) > 1}):
            self.fault(where, f'the server\'s mark "{n}" is there twice')
        return sorted(steps, key=lambda s: s.start), sorted(moves, key=lambda m: m.start), sorted(marks, key=lambda m: m.at)

    def _move(self, where: str, m: dict[str, Any], joint: str, start: int, end: int, moves: list[Move]) -> None:
        begin, long = start + self.tick(where, m["start"]), self.tick(where, m["length"], 1)
        if begin + long > end:
            self.fault(where, "moves on after the end of its step")
        try:
            shape = curve(self.text(where, m["curve"]) or "even")
        except ValueError as e:
            self.fault(where, str(e))
            shape = curve("even")
        moves.append(Move(joint, begin, long, self.value(where, joint, m["from"]), self.value(where, joint, m["to"]), str(m["curve"]), shape))

    def joined(self, where: str, seq: Sequence) -> None:
        """Each move begins where its joint stands, and nothing is under way where the clock may stop."""
        stands, free = dict(seq.start), dict.fromkeys(seq.start, 0)
        for m in seq.moves:
            if m.start < free[m.joint]:
                self.fault(where, f'two moves of "{m.joint}" overlap at tick {m.start}')
            elif abs(m.was - stands[m.joint]) > SAME:
                self.fault(where, f'"{m.joint}" stands at {stands[m.joint]:g} at tick {m.start}, but its move begins at {m.was:g}')
            stands[m.joint], free[m.joint] = m.to, max(m.end, free[m.joint])
        for s in seq.steps:
            for m in seq.moves:
                if s.wait and m.start < s.start < m.end:
                    self.fault(where, f'"{m.joint}" is under way at tick {s.start}, where the clock waits for "{s.wait}"')
        low, high = dict(seq.start), dict(seq.start)
        for m in seq.moves:
            low[m.joint], high[m.joint] = min(low[m.joint], m.was, m.to), max(high[m.joint], m.was, m.to)
        for k, f in seq.followers.items():
            low[k], high[k] = f.over(low[f.leader], high[f.leader])
            for v in (low[k], high[k]):
                if not f.joint.holds(v):
                    self.fault(where, f'"{k}" follows "{f.leader}" to {v:g}, but its way is {f.joint.least:g} to {f.joint.most:g}')
        if seq.loop:
            begins, ends = seq._whole(dict(seq.start)), seq.end()
            for k, end in ends.items():
                off = end - begins[k]
                turns = seq.followers[k].joint.turns if k in seq.followers else k in seq.turning
                if abs((off + 180) % 360 - 180 if turns else off) > (LIKE if k in seq.followers else SAME):
                    self.fault(where, f'the loop does not close: "{k}" begins at {begins[k]:g} and ends at {end:g}')
            if any(s.wait for s in seq.steps) or any(m.server for m in seq.marks) or seq.carried:
                self.fault(where, "a loop cannot wait, carry a thing or have marks for the server")

    def needed(self, where: str, seq: Sequence, needs: Iterable[Need]) -> None:
        for n in needs:
            for m in seq.moves:
                if m.joint != n.move or n.joint not in seq.start:     # `read` has already spoken of a joint that is not there
                    continue
                off = [t for t in (m.start, m.end) if abs(seq._pose(t)[n.joint] - n.at) > SAME]
                busy = [o.start for o in seq.moves if o.joint == n.joint and o.start < m.end and m.start < o.end]
                if off or busy:
                    self.fault(where, f'"{m.joint}" moves at tick {max(m.start, min(off + busy))}, but "{n.joint}" is not at {n.at:g} then')

    def rides(self, where: str, v: Any, length: int) -> tuple[Ride, ...]:
        out = []
        for r in self.rows(where, v):
            if self.fields(where, r, {"by", "at"}):
                out.append(Ride(self.tick(where, r["at"]), "" if r["by"] is None else self.node(where, r["by"])))
        times = [r.at for r in out]
        if not out or times != sorted(set(times)) or times[-1] > length or any(not r.by for r in out[:-1]) or not out[0].by:
            self.fault(where, "needs carriers at rising times within the sequence; only the last may be null, for gone")
        return tuple(out)


def read(data: Mapping[str, Any] | str | Path, joints: Joints, nodes: Iterable[str] = (), followers: Mapping[str, Follower] | None = None) -> Machine:
    """The machine of a sequence file, or of what is in it. `joints` are what may be driven, `nodes` the other parts that may carry a mark or a thing,
    `followers` the joints that others take along."""
    followers = _ordered(followers or {}, joints)
    if isinstance(data, (str, Path)):
        try:
            data = json.loads(Path(data).read_text(), object_pairs_hook=_once)
        except (ValueError, RecursionError) as e:
            raise ValueError(f"file: cannot be read: {e}") from None
    r = _Reader(joints, [*nodes, *followers])
    if r.fields("file", data, {"format", "machine", "rest", "sequences"}, {"needs"}) and not (type(data["format"]) is int and data["format"] == FORMAT):
        r.fault("file", f'format is {_short(data["format"])}, but this reads format {FORMAT}')
    if r.faults:
        raise ValueError("\n".join(r.faults))
    name = r.text("machine", data["machine"]) or "?"
    rest = {k: r.value("rest", k, v) for k, v in r.table("rest", data["rest"]).items() if r.joint("rest", k)}
    needs: list[Need] = []
    for n in r.rows("needs", data.get("needs", [])):
        if r.fields("needs", n, {"to move", "joint", "at"}, {"server"}):
            move, joint, server = r.joint("needs", n["to move"]), r.joint("needs", n["joint"]), r.yes("needs", n.get("server", False))
            if move is None or joint is None:
                continue
            need = Need(move, joint, r.value("needs", joint, n["at"]), server)
            if move not in rest:
                r.fault("needs", f'"{move}" is to move, but "rest" does not name it')
            if server == (joint in rest):
                r.fault("needs", f'"{joint}" is in "rest", so it is looked at here and not by the server' if server else f'"rest" does not name "{joint}": add it, or "server": true if something else steers it')
            if move == joint or any(o.move == move and o.joint == joint and abs(o.at - need.at) > SAME for o in needs):
                r.fault("needs", f'"{move}" asks for "{joint}" at {need.at:g}, which cannot be together with the rest of the file')
            needs.append(need)
    rows = {k: v for k, v in r.table("sequences", data["sequences"]).items() if r.text("sequences", k)}
    hosts: dict[str, list[str]] = {}      # sequences that run while another one waits for them
    for key, s in rows.items():
        for step in s["steps"] if isinstance(s, dict) and isinstance(s.get("steps"), list) else []:
            if isinstance(step, dict) and isinstance(step.get("wait"), str) and step["wait"] in rows:
                hosts.setdefault(step["wait"], []).append(key)
    for key in rows:
        chain, up = [key], key
        while up in hosts and hosts[up][0] not in chain:     # a ring is refused below
            up = hosts[up][0]
            chain.append(up)
        if len(chain) > HOSTS + 1:
            r.faults.append(f'sequence "{key}": more than {HOSTS} sequences wait for each other')
            raise ValueError("\n".join(dict.fromkeys(r.faults)))
    done: dict[str, Sequence] = {}

    def build(key: str, asked: tuple[str, ...]) -> Sequence | None:
        if key in done:
            return done[key]
        where, s = f'sequence "{key}"', rows[key]
        if not r.fields(where, s, {"length", "steps"}, {"after", "loop", "carried"}):
            return None
        start = dict(rest)
        before = hosts[key][0] if key in hosts else r.text(where, s["after"]) if "after" in s else None
        if key in hosts and ("after" in s or "loop" in s or len(hosts[key]) > 1):
            r.fault(where, "a wait names it, so it begins there: it can have no other place, and no loop")
        if before is not None:
            if before not in rows or before in (*asked, key):
                r.fault(where, f'cannot come after "{before}"')
            elif first := build(before, (*asked, key)):
                start = first._pose(next((x.start for x in first.steps if x.wait == key), 0)) if key in hosts else {k: v for k, v in first._pose(first.length).items() if k in rest}
        length = r.tick(f"{where}, length", s["length"], 1)
        steps, moves, marks = r.steps(where, r.rows(f"{where}, steps", s["steps"]), length)
        for k in sorted({m.joint for m in moves} - rest.keys()):
            r.fault(where, f'"{k}" moves, but "rest" does not say where it stands')
        carried = {thing: r.rides(f'{where}, "{thing}"', v, length) for thing, v in r.table(f"{where}, carried", s.get("carried", {})).items() if r.text(f"{where}, carried", thing)}
        needed = [n for n in needs if any(m.joint == n.move for m in moves)]
        start = {n.joint: n.at for n in needed} | start      # what is in `rest` keeps its own value here, and `needed` compares it below
        held = {m.joint for m in moves} | {n.joint for n in needed} | (done[before].held if key in hosts and before in done else set())
        seq = Sequence(key, length, tuple(steps), tuple(m for m in moves if m.joint in rest), tuple(marks), carried, r.yes(f"{where}, loop", s.get("loop", False)), start,
                       frozenset(k for k in start if joints[k].turns), {k: f for k, f in followers.items() if _root(followers, k) in start},
                       frozenset(held), dict(joints), followers)
        done[key] = seq
        r.joined(where, seq)
        r.needed(where, seq, needs)
        for k, v in seq._pose(length).items() if key in hosts else ():
            if abs(v - start[k]) > SAME:
                r.fault(where, f'"{hosts[key][0]}" waits for it and goes on from its own pose, but "{k}" ends at {v:g} and began at {start[k]:g}')
        return seq

    for key in rows:
        build(key, ())
    for key in done:      # the server holds a steered joint through the whole run, also while a sequence runs for which this one waits
        held: dict[str, Need] = {}
        run: str | None = key
        seen: set[str] = set()
        while run in done and run not in seen:
            seen.add(run)
            for n in needs:
                if n.server and any(m.joint == n.move for m in done[run].moves) and abs(held.setdefault(n.joint, n).at - n.at) > SAME:
                    r.fault(f'sequence "{key}"', f'can never start: "{held[n.joint].move}" asks for "{n.joint}" at {held[n.joint].at:g} and "{n.move}" at {n.at:g}')
            run = hosts[run][0] if run in hosts else None
    if r.faults:
        raise ValueError("\n".join(dict.fromkeys(r.faults)))
    return Machine(name, rest, done, tuple(needs))


def _root(followers: Mapping[str, Follower], name: str) -> str:
    while name in followers:
        name = followers[name].leader
    return name


def _ordered(followers: Mapping[str, Follower], joints: Joints) -> dict[str, Follower]:
    """Leaders before those who follow them."""
    out: dict[str, Follower] = {}
    for k, f in followers.items():
        if k in joints:
            raise ValueError(f'"{k}" follows "{f.leader}", so it cannot be driven too')
        numbers = [f.how] if isinstance(f.how, (int, float)) else [v for c in f.how for v in c]
        if not all(map(isfinite, numbers)) or not isinstance(f.how, (int, float)) and (len(f.how) < 2 or any(b[0] <= a[0] for a, b in zip(f.how, f.how[1:]))):
            raise ValueError(f'"{k}" follows "{f.leader}" by neither a number nor corners with rising values')
        way, up = [k], f.leader
        while up in followers and up not in out:
            if up in way:
                raise ValueError(f'"{k}" follows itself')
            way.append(up)
            up = followers[up].leader
        if up not in joints and up not in out:
            raise ValueError(f'"{way[-1]}" follows "{up}", which is no joint')
        out |= {n: followers[n] for n in reversed(way)}
    return out


def _short(v: Any) -> str:
    """A value as a report shows it, however long it is."""
    try:
        text = repr(v)
    except (ValueError, RecursionError):      # Python writes out no whole number of more than 4300 digits
        text = f"a {type(v).__name__}"
    return text if len(text) < 60 else text[:56] + " ..."


def _once(pairs: list[tuple[str, Any]]) -> dict[str, Any]:
    out = dict(pairs)
    if len(out) < len(pairs):
        names = [k for k, _ in pairs]
        raise ValueError(f"written twice: {sorted({k for k in names if names.count(k) > 1})}")
    return out
