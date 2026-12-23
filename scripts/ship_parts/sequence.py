"""Reads a machine's sequence file: which joint moves when, how far and with which curve. The game and the films use the same file.

`docs/design/machine-sequences.md` describes the format. Times are whole ticks of 1/20 second. `read` refuses a file with any fault
and names all it found, so whoever holds a `Machine` need not look again.
"""
from __future__ import annotations

from collections.abc import Callable, Iterable, Mapping
from dataclasses import dataclass, field
import json
from math import isfinite
from pathlib import Path
from typing import Any, NamedTuple

import numpy as np

from ship_parts.clearance import Tracks
from ship_parts.motion import Node, Pose, Travel, world_matrices

FORMAT = 1
TICKS = 20          # in a second
SAME = 1e-6         # two values of a joint that differ less are one
CLOSE = 0.005       # blocks or degrees by which the straight pieces of `tracks` may leave the curve
FINEST = 1 / 64     # tick: `tracks` cuts no finer


class Joint(NamedTuple):
    least: float
    most: float
    turns: bool     # degrees; otherwise blocks


Joints = Mapping[str, Joint]


def joints_of_part(part: Mapping[str, Any]) -> dict[str, Joint]:
    """The joints that something may drive, from a part file as `part_model.py` writes it."""
    return {p["name"]: Joint(*p[kind], kind == "turn") for p in part["parts"] for kind in ("turn", "slide") if kind in p and p["name"] not in part.get("geared", {})}


def joints_of_tree(nodes: Iterable[Node], travel: Travel) -> dict[str, Joint]:
    return {n.name: Joint(*travel[n.travel], n.slide is None) for n in nodes if n.travel}


def curve(name: str) -> Callable[[float], float]:
    """How far a move has come, 0 to 1, when `u` of its time is over, 0 to 1."""
    kind, _, number = name.partition(" ")
    if name == "even":
        return lambda u: u
    if name == "ease":
        return lambda u: u * u * (3 - 2 * u)
    if kind in ("power", "heavy"):
        try:
            n = float(number)
        except ValueError:
            n = -1.0
        if kind == "power" and 1 <= n <= 10:
            return lambda u: u ** n
        if kind == "heavy" and 0 < n <= 1:
            return lambda u: (u * u / (2 * n) if u < n else u - n / 2) / (1 - n / 2)
    raise ValueError(f'"{name}" is no curve: there are even, ease, power 1 to 10 and heavy above 0 to 1')


@dataclass(frozen=True)
class Move:
    joint: str
    start: int      # in the sequence, as all times here
    length: int
    was: float
    to: float
    curve: str
    shape: Callable[[float], float] = field(compare=False, repr=False)

    @property
    def end(self) -> int:
        return self.start + self.length

    def at(self, clock: float) -> float:
        u = min(1.0, max(0.0, (clock - self.start) / self.length))
        return self.was + (self.to - self.was) * self.shape(u)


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


@dataclass(frozen=True)
class Sequence:
    name: str
    length: int
    steps: tuple[Step, ...]
    moves: tuple[Move, ...]
    marks: tuple[Mark, ...]
    carried: Mapping[str, tuple[Ride, ...]]
    loop: int | None    # tick to which the clock goes back at the end
    start: Pose         # of every joint, before the first tick

    def _own(self, clock: float) -> float:
        """The clock brought between 0 and the end, or round the loop."""
        if self.loop is not None and clock >= self.length:
            return self.loop + (clock - self.loop) % (self.length - self.loop)
        return min(float(self.length), max(0.0, clock))

    def pose(self, clock: float) -> Pose:
        """Every joint's value when the machine's clock stands at `clock` ticks, whole or not."""
        clock, out = self._own(clock), dict(self.start)
        for m in self.moves:      # in the order of time, and moves of one joint never overlap: the last one begun counts
            if m.start <= clock:
                out[m.joint] = m.at(clock)
        return out

    def step(self, clock: float) -> Step | None:
        """The step that began last."""
        clock = self._own(clock)
        return next((s for s in reversed(self.steps) if s.start <= clock), None)

    def passed(self, before: float, now: float) -> list[Mark]:
        """The marks after `before` and up to `now`, both on the first way through. A mark at 0 needs a `before` below 0."""
        return [m for m in self.marks if before < m.at <= now]

    def tracks(self, close: float = CLOSE) -> Tracks:
        """The moves as corners with straight lines between them, for `check_motion` and `check_held`. Between two corners a joint is
        at most `close` away from its curve, or two corners lie `FINEST` apart."""
        out: Tracks = {}
        for m in self.moves:
            corners = out.setdefault(m.joint, [(0.0, self.start[m.joint])])

            def cut(a: float, b: float) -> None:
                looks = [a + (b - a) * k / 8 for k in range(1, 8)]
                if b - a > FINEST and any(abs(m.at(t) - m.at(a) - (m.at(b) - m.at(a)) * (t - a) / (b - a)) > close for t in looks):
                    cut(a, (a + b) / 2)
                    cut((a + b) / 2, b)
                else:
                    corners.append((b, m.at(b)))

            if m.start > corners[-1][0]:
                corners.append((float(m.start), m.was))
            cut(float(m.start), float(m.end))
        for corners in out.values():
            if corners[-1][0] < self.length:
                corners.append((float(self.length), corners[-1][1]))
        return out

    def ridden(self, thing: str, nodes: list[Node], clock: float) -> np.ndarray | None:
        """How far a carried thing has been moved and turned from where it lay when it first appeared, as a 4x4 matrix of the ship; None
        while it is not there. At a handover it stays where it is and follows the next one from there."""
        clock, way, here = self._own(clock), np.eye(4), self.carried[thing]
        if clock < here[0].at:
            return None
        for ride, after in zip(here, [*here[1:], None]):
            if not ride.by:
                return None
            end = clock if after is None else min(clock, after.at)
            now, was = (world_matrices(nodes, self.pose(t))[ride.by] for t in (end, ride.at))
            way = now @ np.linalg.inv(was) @ way
            if after is None or clock < after.at:
                break
        return way


class Need(NamedTuple):
    move: str
    joint: str
    at: float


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
        self.joints, self.nodes, self.faults = joints, {*nodes, *joints}, []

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

    def text(self, where: str, v: Any) -> str:
        if isinstance(v, str) and v.strip():
            return v
        self.fault(where, f"{v!r} is not a name")
        return "?"

    def tick(self, where: str, v: Any, least: int = 0) -> int:
        if isinstance(v, int) and not isinstance(v, bool) and v >= least:
            return v
        self.fault(where, f"{v!r} is not a whole number of ticks from {least} on")
        return least

    def value(self, where: str, joint: str, v: Any) -> float:
        if isinstance(v, bool) or not isinstance(v, (int, float)) or not isfinite(v):
            self.fault(where, f"{v!r} is not a number")
            return 0.0
        if (j := self.joints.get(joint)) and not j.least - SAME <= v <= j.most + SAME:
            self.fault(where, f'"{joint}" goes to {v:g}, but its way is {j.least:g} to {j.most:g}')
        return float(v)

    def joint(self, where: str, v: Any) -> str:
        name = self.text(where, v)
        if name != "?" and name not in self.joints:
            self.fault(where, f'there is no joint "{name}"')
        return name

    def node(self, where: str, v: Any) -> str:
        name = self.text(where, v)
        if name != "?" and name not in self.nodes:
            self.fault(where, f'there is no part "{name}"')
        return name

    def steps(self, where: str, rows: list[Any], length: int) -> tuple[list[Step], list[Move], list[Mark]]:
        steps, moves, marks = [], [], []
        for i, s in enumerate(rows):
            at = f"{where}, step {i + 1}"
            if not self.fields(at, s, STEP, {"wait", "moves", "marks", "repeat"}):
                continue
            name = self.text(at, s["name"])
            at = f'{where}, step "{name}"'
            start, long = self.tick(f"{at}, start", s["start"]), self.tick(f"{at}, length", s["length"], 1)
            if start + long > length:
                self.fault(at, f"ends at tick {start + long}, the sequence at {length}")
            steps.append(Step(name, start, long, self.text(f"{at}, wait", s["wait"]) if "wait" in s else ""))
            each, every = [None], 0
            if "repeat" in s and self.fields(f"{at}, repeat", s["repeat"], {"each", "every"}):
                each = [self.text(f"{at}, repeat", str(e) if isinstance(e, int) else e) for e in self.rows(f"{at}, repeat", s["repeat"]["each"])]
                every = self.tick(f"{at}, repeat", s["repeat"]["every"])
                if not each or len(set(each)) < len(each):
                    self.fault(f"{at}, repeat", "needs names that differ")
            for k, one in enumerate(each):
                put = lambda v: v.replace("#", one) if one is not None and isinstance(v, str) else v
                for m in self.rows(f"{at}, moves", s.get("moves", [])):
                    if self.fields(f"{at}, move", m, MOVE):
                        joint = self.joint(f"{at}, move", put(m["joint"]))
                        self._move(f'{at}, "{joint}"', m, joint, start + k * every, start + long, moves)
                for m in self.rows(f"{at}, marks", s.get("marks", [])):
                    if self.fields(f"{at}, mark", m, {"name", "at", "node"}, {"server"}):
                        when = start + k * every + self.tick(f"{at}, mark", m["at"])
                        if when > start + long:
                            self.fault(f"{at}, mark", f'"{m["name"]}" lies after the end of its step')
                        if not isinstance(m.get("server", False), bool):
                            self.fault(f"{at}, mark", '"server" is not true or false')
                        marks.append(Mark(when, self.text(f"{at}, mark", put(m["name"])), self.node(f"{at}, mark", put(m["node"])), m.get("server") is True))
        names = [s.name for s in steps]
        for n in sorted({n for n in names if names.count(n) > 1}):
            self.fault(where, f'two steps are called "{n}"')
        for n in sorted({m.name for m in marks if m.server and sum(m.name == o.name for o in marks) > 1}):
            self.fault(where, f'the server\'s mark "{n}" is there twice')
        return sorted(steps, key=lambda s: s.start), sorted(moves, key=lambda m: m.start), sorted(marks)

    def _move(self, where: str, m: dict[str, Any], joint: str, start: int, end: int, moves: list[Move]) -> None:
        begin, long = start + self.tick(where, m["start"]), self.tick(where, m["length"], 1)
        if begin + long > end:
            self.fault(where, "moves on after the end of its step")
        try:
            shape = curve(self.text(where, m["curve"]))
        except ValueError as e:
            self.fault(where, str(e))
            shape = curve("even")
        moves.append(Move(joint, begin, long, self.value(where, joint, m["from"]), self.value(where, joint, m["to"]), str(m["curve"]), shape))

    def joined(self, where: str, seq: Sequence) -> None:
        """Each move begins where its joint stands, and nothing is under way where the clock may stop."""
        stands, free = dict(seq.start), dict.fromkeys(seq.start, 0)
        for m in seq.moves:
            if m.joint not in stands:
                continue
            if m.start < free[m.joint]:
                self.fault(where, f'two moves of "{m.joint}" overlap at tick {m.start}')
            elif abs(m.was - stands[m.joint]) > SAME:
                self.fault(where, f'"{m.joint}" stands at {stands[m.joint]:g} at tick {m.start}, but its move begins at {m.was:g}')
            stands[m.joint], free[m.joint] = m.to, max(m.end, free[m.joint])
        for s in seq.steps:
            for m in seq.moves:
                if s.wait and m.start < s.start < m.end:
                    self.fault(where, f'"{m.joint}" is under way at tick {s.start}, where the clock waits for "{s.wait}"')
        if seq.loop is not None:
            again, end = seq.pose(seq.loop), seq.pose(np.nextafter(seq.length, 0))
            for k, v in again.items():
                off = end[k] - v
                if abs((off + 180) % 360 - 180 if k in self.joints and self.joints[k].turns else off) > 1e-3:
                    self.fault(where, f'the loop does not close: "{k}" ends at {end[k]:g} and begins at {v:g}')

    def needed(self, where: str, seq: Sequence, needs: Iterable[Need]) -> None:
        for n in needs:
            for m in seq.moves:
                if m.joint != n.move or n.joint not in seq.start:
                    continue
                off = [t for t in (m.start, m.end) if abs(seq.pose(t)[n.joint] - n.at) > SAME]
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


def read(data: Mapping[str, Any] | str | Path, joints: Joints, nodes: Iterable[str] = ()) -> Machine:
    """The machine of a sequence file, or of what is in it. `joints` are what may be driven, `nodes` the other parts that may carry a mark or a thing."""
    if isinstance(data, (str, Path)):
        data = json.loads(Path(data).read_text(), object_pairs_hook=_once)
    r = _Reader(joints, nodes)
    if not r.fields("file", data, {"format", "machine", "rest", "sequences"}, {"needs"}) or data["format"] != FORMAT:
        raise ValueError("\n".join([*r.faults, *([f"file: this reads format {FORMAT}"] if "format" in data and data["format"] != FORMAT else [])]))
    name = r.text("machine", data["machine"])
    rest = {r.joint("rest", k): r.value("rest", k, v) for k, v in r.table("rest", data["rest"]).items()}
    needs = []
    for n in r.rows("needs", data.get("needs", [])):
        if r.fields("needs", n, {"to move", "joint", "at"}):
            joint = r.joint("needs", n["joint"])
            needs.append(Need(r.joint("needs", n["to move"]), joint, r.value("needs", joint, n["at"])))
    rows = r.table("sequences", data["sequences"])
    done: dict[str, Sequence] = {}

    def build(key: str, asked: tuple[str, ...]) -> Sequence | None:
        if key in done:
            return done[key]
        where, s = f'sequence "{key}"', rows[key]
        if not r.fields(where, s, {"length", "steps"}, {"after", "loop", "carried"}):
            return None
        start = dict(rest)
        if "after" in s:
            before = r.text(where, s["after"])
            if before not in rows or before in (*asked, key):
                r.fault(where, f'cannot come after "{before}"')
            elif first := build(before, (*asked, key)):
                start = first.pose(first.length)
        length = r.tick(f"{where}, length", s["length"], 1)
        steps, moves, marks = r.steps(where, r.rows(f"{where}, steps", s["steps"]), length)
        for k in sorted({m.joint for m in moves if m.joint in joints} - rest.keys()):
            r.fault(where, f'"{k}" moves, but "rest" does not say where it stands')
        carried = {thing: r.rides(f'{where}, "{thing}"', v, length) for thing, v in r.table(f"{where}, carried", s.get("carried", {})).items()}
        loop = None
        if "loop" in s:
            loop = next((x.start for x in steps if x.name == s["loop"]), None)
            if loop is None or loop >= length:
                r.fault(where, f'there is no step "{s["loop"]}" to go back to')
                loop = None
        seq = done[key] = Sequence(key, length, tuple(steps), tuple(moves), tuple(marks), carried, loop, start)
        r.joined(where, seq)
        r.needed(where, seq, needs)
        return seq

    for key in rows:
        build(key, ())
    if r.faults:
        raise ValueError("\n".join(dict.fromkeys(r.faults)))
    return Machine(name, rest, done, tuple(needs))


def _once(pairs: list[tuple[str, Any]]) -> dict[str, Any]:
    out = dict(pairs)
    if len(out) < len(pairs):
        names = [k for k, _ in pairs]
        raise ValueError(f"written twice: {sorted({k for k in names if names.count(k) > 1})}")
    return out
