"""An invented engine for the tests of the mod: its files, and where the Python model has its parts in some poses.

`python3 scripts/machine_fixture.py --write` renews `mod/src/test/resources/machine/`; `test_machine_fixture.py` keeps both sides equal.
"""
from __future__ import annotations

from dataclasses import replace
import json
from pathlib import Path
import sys

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))

from even_numbers import rounded
from ship_parts.block_mesh import BlockMesh
from ship_parts.game_textures import SIDES, Side
from ship_parts.motion import Node, world_matrices
from ship_parts.part_model import GAME, Look, _short, part_model
from ship_parts.sequence import followers_of_part, joints_of_part, read

FOLDER = Path(__file__).resolve().parents[1] / "mod/src/test/resources/machine"
R, ROD, FAR = 2.0, 9.0, 8.0   # of the crank pin, of the rod, and from the wheel to the crosshead at rest
WAYS = {"wheel": (-180.0, 180.0), "head": (-6.0, 6.0), "tap": (0.0, 90.0), "needle": (-60.0, 60.0)}
POSES = (0.0, 35.0, -90.0, 180.0, 215.0, 400.0)


class Plain:
    """Every side of a block shows the texture of its name. Glass is clear."""

    def sides(self, block: str) -> dict[str, Side]:
        return {s: Side(f"made:block/{block.partition(':')[2]}", right, down) for s, (_, right, down) in SIDES.items()}

    def clear(self, block: str) -> bool:
        return "glass" in block


def _box(x, y, z, look="made:iron") -> BlockMesh:
    m = BlockMesh()
    m.box(x, y, z, look)
    return m


def crosshead(turn: float) -> float:
    """How far the crosshead has moved when the wheel has turned about y by so many degrees; its pin lies on +x at rest."""
    a = np.radians(turn)
    x, z = R * np.cos(a), -R * np.sin(a)
    return float(x - np.sqrt(ROD ** 2 - z ** 2) - (R - ROD))


def engine() -> tuple[list[Node], dict[str, BlockMesh]]:
    head = R - ROD
    return [Node("bed", None, "bed", at=(3.0, 2.0, 1.0)), Node("bed wheel", "bed", "wheel", at=(0, 0, 4.0), axis="y", travel="wheel"), Node("bed pin", "bed wheel", None, at=(R, 2.0, 0)),
            Node("bed head", "bed", "head", at=(head, 0, 4.0), slide=(1.0, 0, 0), travel="head"), Node("bed rod", "bed head", "rod", at=(0, 1.0, 0), axis="y", aim="bed pin"),
            Node("bed needle", "bed", "needle", at=(4.0, 0, 2.0), axis="x", travel="needle"), Node("bed tap", "bed", "tap", at=(-4.0, 2.0, 0.5), axis="z", travel="tap")
            ], {"bed": _box((-9, 9), (-3, 3), (-1, 0)), "wheel": _box((-3, 3), (-0.5, 0.5), (-3, 3)), "head": _box((-1, 1), (-1, 1), (-1, 1)), "rod": _box((-0.2, 0.2), (-0.2, 0.2), (0, ROD)),
                "needle": _box((-0.1, 0.1), (-0.1, 0.1), (0, 1), "lamp"), "tap": _box((-1, 1), (-1, 1), (0, 0.5), "made:glass")}


def egg() -> BlockMesh:
    """What the engine carries, where it lies at first. Its middle is on no whole number, and no two of its sides are alike."""
    return _box((-5, -3.5), (1, 1.75), (3, 5), "made:egg")


def moves() -> dict:
    """The egg goes from a lid that turns to a head that follows the wheel, then to the rod that points at the wheel's pin, and is gone."""
    move = lambda joint, was, to, start, length, curve: {"joint": joint, "from": was, "to": to, "start": start, "length": length, "curve": curve}
    return {"format": 1, "machine": "engine", "rest": {"tap": 0, "wheel": 0}, "sequences": {
        "feed": {"length": 60, "carried": {"egg": [{"by": "tap", "at": 4}, {"by": "head", "at": 23}, {"by": "rod", "at": 40}, {"by": None, "at": 55}]}, "steps": [
            {"name": "all", "start": 0, "length": 60, "wait": "steam", "moves": [move("tap", 0, 90, 0, 30, "ease"), move("tap", 90, 10, 30, 30, "power 2"), move("wheel", 0, 170, 10, 50, "heavy .5")]}]},
        "again": {"after": "feed", "length": 30, "carried": {"egg": [{"by": "tap", "at": 0}]}, "steps": [{"name": "back", "start": 0, "length": 30, "moves": [move("tap", 10, 0, 0, 30, "even"), move("wheel", 170, 0, 0, 20, "ease")]}]}}}


def held_moves() -> dict:
    """Somebody has turned the wheel to 90, and it is held there because the tap moves. While that waits, another sequence, which moves nothing, hands the egg on."""
    move = {"joint": "tap", "from": 0, "to": 60, "start": 0, "length": 10, "curve": "ease"}
    return {"format": 1, "machine": "engine", "rest": {"tap": 0}, "needs": [{"to move": "tap", "joint": "wheel", "at": 90, "server": True}], "sequences": {
        "feed": {"length": 20, "steps": [{"name": "open", "start": 0, "length": 10, "moves": [move]}, {"name": "go on", "start": 10, "length": 10, "wait": "take"}]},
        "take": {"length": 60, "carried": {"egg": [{"by": "tap", "at": 4}, {"by": "head", "at": 23}, {"by": "rod", "at": 40}, {"by": None, "at": 55}]}, "steps": [{"name": "hand on", "start": 0, "length": 60}]}}}


def by_short_names(nodes: list[Node]) -> list[Node]:
    """The same tree with the names of the part file."""
    name = lambda n: n and _short(n, "bed")
    return [replace(n, name=name(n.name), parent=name(n.parent), aim=name(n.aim) or "") for n in nodes]


def loads(data: dict, part: dict, nodes: list[Node]) -> list:
    """How the egg has gone from where it lay at first, in the game's axes, at every tick and right before and after some: sequence, clock,
    matrix by rows; no matrix while it is not there."""
    nodes = by_short_names(nodes)
    machine = read(data, joints_of_part(part), [n.name for n in nodes], followers_of_part(part))
    turn, out = np.eye(4)[[*GAME, 3]], []
    home = world_matrices(nodes, {})["base"][:3, 3]
    shift = np.eye(4)
    shift[:3, 3] = -home
    for key, seq in ((k, s) for k, s in machine.sequences.items() if s.carried):
        for t in sorted({*range(seq.length + 1), *(k + d for k in range(seq.length) for d in (0.001, 0.37, 0.999) if k in (3, 12, 22, 39, 54))}):
            way = seq.ridden("egg", nodes, t)
            out.append([key, t, None if way is None else rounded(turn @ shift @ way @ np.linalg.inv(shift) @ turn.T, 5)[:3].tolist()])
    return out


def files() -> dict[str, str]:
    nodes, meshes = engine()
    corners = [(a, crosshead(a)) for a in range(-180, 181, 5)]
    model = part_model("engine", nodes, "bed", meshes, {"lamp": Look("made:lamp", 15)}, Plain(), WAYS, untouched=[n.name for n in nodes if n.travel or n.aim or n.name == "bed"],
                       geared={"bed head": ("bed wheel", corners), "bed needle": ("bed wheel", 0.25)}, things={"egg": egg()})
    out = model.files()
    turn = np.eye(3)[list(GAME)]
    poses = []
    for wheel in POSES:
        least, most = WAYS["needle"]
        world = world_matrices(nodes, {"bed wheel": wheel, "bed head": crosshead(wheel), "bed needle": float(np.clip(wheel * 0.25, least, most))})
        rest = world_matrices(nodes, {})
        rows = {}
        for part in model.parts:
            n = "bed" if part["name"] == "base" else f"bed {part['name']}"
            m, r = world[n], rest[n]
            way = m[:3, :3] @ np.linalg.inv(r[:3, :3])   # from the part at rest, as its mesh lies, to the pose
            rows[part["name"]] = {"at": rounded(turn @ (m[:3, 3] - rest["bed"][:3, 3]), 4).tolist(), "turn": rounded(turn @ way @ turn.T, 4).tolist()}
        poses.append({"wheel": wheel, "parts": rows})
    rows = lambda data: "[" + ",\n".join(map(json.dumps, loads(data, json.loads(out["engine.json"]), nodes))) + "]\n"
    return out | {"engine_poses.json": json.dumps(poses, indent=1) + "\n", "engine.moves.json": json.dumps(moves(), indent=1) + "\n", "engine_loads.json": rows(moves()),
                  "engine_held.moves.json": json.dumps(held_moves(), indent=1) + "\n", "engine_held_loads.json": rows(held_moves())}


if __name__ == "__main__":
    if "--write" in sys.argv:
        for name, text in files().items():
            (FOLDER / name).write_text(text, encoding="utf-8")
