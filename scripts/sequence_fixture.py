"""An invented machine for the tests of the mod: its sequence file, and what the Python reader makes of it at many moments.

`python3 scripts/sequence_fixture.py --write` renews `mod/src/test/resources/moves/`; `test_sequence_fixture.py` keeps both sides equal.
"""
from __future__ import annotations

import json
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parent))

from ship_parts.sequence import Joint, Sequence, read

FOLDER = Path(__file__).resolve().parents[1] / "mod/src/test/resources/moves"
JOINTS = {**{f"lid {k}": Joint(0, 3, False) for k in "abc"}, "ladle": Joint(0, 14.4, False), "tip": Joint(0, 90, True), "wheel": Joint(0, 450, True), "tap": Joint(0, 5, False), "turret": Joint(-180, 180, True)}
NEAR = 1 / 64


def _move(joint, was, to, start, length, curve) -> dict:
    return {"joint": joint, "from": was, "to": to, "start": start, "length": length, "curve": curve}


def works() -> dict:
    """Every field and every curve; moves that share a tick, that leave a gap, and steps that overlap or begin together."""
    return {
        "format": 1, "machine": "works", "rest": {"lid a": 0, "lid b": 0, "lid c": 0, "ladle": 14.4, "tip": 90, "wheel": 0, "tap": 0},
        "needs": [{"to move": "ladle", "joint": "turret", "at": 0, "server": True}, {"to move": "tap", "joint": "lid a", "at": 3}],
        "sequences": {
            "vent": {"length": 14, "steps": [{"name": "open and shut", "start": 0, "length": 14, "moves": [_move("tap", 0, 5, 1, 6, "ease"), _move("tap", 5, 0, 7, 7, "power 2.6")],
                                              "marks": [{"name": "hiss", "at": 3, "node": "tap"}]}]},
            "load": {"length": 90, "carried": {"shell": [{"by": "ladle", "at": 0}, {"by": "tip", "at": 40}, {"by": None, "at": 80}]}, "steps": [
                {"name": "ladle rises", "start": 5, "length": 30, "moves": [_move("ladle", 14.4, 0, 0, 30, "heavy .5")]},
                {"name": "ladle swings", "start": 28, "length": 22, "moves": [_move("tip", 90, 20.5, 0, 9, "power 1.7"), _move("tip", 20.5, 0, 9, 13, "heavy .35")]},
                {"name": "lids", "start": 28, "length": 20, "repeat": {"each": ["a", "b", "c"], "every": 6}, "moves": [_move("lid #", 0, 3, 1, 7, "ease")],
                 "marks": [{"name": "clack #", "at": 8, "node": "lid #", "server": True}]},
                {"name": "steam goes off", "start": 60, "length": 30, "wait": "vent", "moves": [_move("ladle", 0, 0.1, 11, 1, "even"), _move("ladle", 0.1, 2, 20, 10, "power 4")],
                 "marks": [{"name": "done", "at": 30, "node": "ladle", "server": True}, {"name": "bell", "at": 30, "node": "tap"}]}]},
            "round": {"after": "start", "length": 40, "loop": True, "steps": [{"name": "round", "start": 0, "length": 40, "moves": [_move("wheel", 90, 450, 0, 40, "even")],
                                                                              "marks": [{"name": "first", "at": 0, "node": "wheel"}, {"name": "click", "at": 13, "node": "wheel"}, {"name": "last", "at": 40, "node": "wheel"}]}]},
            "start": {"after": "load", "length": 20, "steps": [{"name": "start", "start": 0, "length": 20, "moves": [_move("wheel", 0, 90, 0, 20, "brake 1.8")]}]}}}


def clocks(seq: Sequence) -> list[float]:
    """Every tick at which something begins or ends, a little before and after it, and places inside every move that are no whole ticks."""
    ticks = {0, seq.length, *(t for s in seq.steps for t in (s.start, s.start + s.length)), *(m.at for m in seq.marks), *(t for m in seq.moves for t in (m.start, m.end))}
    out = {t + d for t in ticks for d in (-NEAR, 0, NEAR)} | {m.start + m.length * u + 0.001 for m in seq.moves for u in (0.21, 0.5, 0.83)}
    return sorted(out | ({t + seq.length * k for t in out for k in (1, 7, 100_000)} if seq.loop else set()))


def files() -> dict[str, str]:
    data = works()
    rows = {}
    for name, seq in read(data, JOINTS).sequences.items():
        at = clocks(seq)
        rows[name] = {"poses": [[t, seq.step(t).name if seq.step(t) else None, {k: v for k, v in sorted(seq.pose(t).items())}] for t in at],
                      "marks": [[a, b, [m.name for m in seq.passed(a, b)]] for a, b in [*((a, b) for a, b in zip(at, at[1:]) if b - a < 200), (-1.0, float(seq.length)), (at[-1], at[0]), (3.0, 3.0), *([(39.0, 121.5)] if seq.loop else [])]]}
    lines = ",\n".join(f'"{name}": {{"poses": [\n' + ",\n".join(map(json.dumps, r["poses"])) + '],\n"marks": [\n' + ",\n".join(map(json.dumps, r["marks"])) + "]}" for name, r in rows.items())
    return {"works.moves.json": json.dumps(data, indent=1) + "\n", "works_looks.json": "{" + lines + "}\n"}


if __name__ == "__main__":
    if "--write" in sys.argv:
        FOLDER.mkdir(parents=True, exist_ok=True)
        for name, text in files().items():
            (FOLDER / name).write_text(text, encoding="utf-8")
