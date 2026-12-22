"""Can this ship be built in the game? One check for every ship, on the blocks that are drawn.

A ship is a list of placed blocks plus the assemblies that move. Whatever a picture shows beside them is an error,
named with its part and place. The plan of a ship (rooms, bearings, bays) is checked elsewhere, by `just verify-ship`.
Axes: x from bow to stern, y to starboard, z up, one unit a block.
"""
from __future__ import annotations

from collections import Counter
from collections.abc import Callable, Iterable
from dataclasses import dataclass, field
import gzip
import hashlib
import json
from pathlib import Path
import struct

import numpy as np
from scipy import ndimage

from ship_parts.block_mesh import BlockMesh

Cell = tuple[int, int, int]
CAP = 500_000
RECORDS = Path(__file__).resolve().parents[2] / ".agent-tmp" / "verify-build"
SWAP = {"north": "south", "south": "north", "left": "right", "right": "left", "outer_left": "outer_right", "outer_right": "outer_left", "inner_left": "inner_right", "inner_right": "inner_left"}
CLOCKWISE = {"north": "east", "east": "south", "south": "west", "west": "north"}


@dataclass
class Moving:
    """An assembly that moves as a whole: blocks at rest, turned about a bearing or slid along a piston."""

    name: str
    how: str                 # the joint in words, `bearing z at (1, 2, 3)`; empty when nothing drives it
    blocks: dict[Cell, str]  # at rest, in the ship's cells
    askew: str = ""          # why its blocks do not lie on the grid at rest
    pivot: tuple[float, float, float] | None = None  # of a bearing


@dataclass
class Machine:
    """Exception to the rule of blocks: one animated machine like a Create part, with the reason it is one."""

    name: str
    reason: str
    mesh: BlockMesh
    size: tuple[float, float, float]


@dataclass
class Placed:
    name: str
    blocks: list[tuple[Cell, str, str]] = field(default_factory=list)  # cell, id with state, part
    moving: list[Moving] = field(default_factory=list)
    machines: list[Machine] = field(default_factory=list)
    loose: list[tuple[str, BlockMesh]] = field(default_factory=list)   # drawn, but placed by nobody: part, mesh in the ship
    uneven: dict[str, str] = field(default_factory=dict)               # part that differs left and right, and why
    painted: dict[str, str] = field(default_factory=dict)              # id drawn in an intended colour, not its own texture
    effects: dict[str, tuple[list[tuple[Cell, str, str]], str]] = field(default_factory=dict)  # drawn round the ship, and why it is no part of her
    planned: int = 0                                                   # floors and walls inside that nobody has placed yet
    cap: int = CAP

    @property
    def digest(self) -> str:
        """Identity of what is drawn. A picture carries it, so it can be traced to the build that passed."""
        h = hashlib.sha256()
        for row in sorted((c, s) for c, s, _ in [*self.blocks, *(b for cells, _ in self.effects.values() for b in cells)]):
            h.update(repr(row).encode())
        for m in sorted(self.moving, key=lambda m: m.name):
            h.update(repr((m.name, m.how, sorted(m.blocks.items()))).encode())
        for name, mesh in [(m.name, m.mesh) for m in self.machines] + self.loose:
            h.update(name.encode())
            for key in mesh.materials():
                for faces in mesh.faces(key):
                    h.update(key.encode() + np.round(faces, 4).tobytes())
        return h.hexdigest()[:16]


@dataclass
class Report:
    name: str
    digest: str
    faults: dict[str, list[str]]
    notes: list[str]
    exceptions: list[str]
    shopping: Counter
    planned: int
    cap: int

    @property
    def buildable(self) -> bool:
        return not any(self.faults.values())

    def text(self, rows: int = 12) -> str:
        placed = sum(self.shopping.values())
        out = [f"{self.name}: buildable {'YES' if self.buildable else 'NO'}", f"build {self.digest}",
               f"{placed:,} blocks placed" + (f" and {self.planned:,} planned inside" if self.planned else "") + f", of {self.cap:,} allowed"]
        for title, found in self.faults.items():
            out += ["", f"{title}: {len(found)} found" if found else f"{title}: ok"] + [f"  - {f}" for f in found[:rows]]
            out += [f"  - and {len(found) - rows} more"] if len(found) > rows else []
        for title, found in (("Exceptions", self.exceptions), ("Notes", self.notes)):
            out += ["", f"{title}: none" if not found else f"{title}:"] + [f"  - {f}" for f in found]
        out += ["", "Shopping list:"] + [f"  {n:>8,}  {block}" for block, n in self.shopping.most_common()]
        return "\n".join(out)


def tidy(state: str, mirror: bool = False) -> str:
    """One spelling for each look of a block; with `mirror`, of its image across the centreline."""
    plain, _, rest = state.partition("[")
    if not rest:
        return plain
    s = dict(p.split("=") for p in rest.removesuffix("]").split(","))
    if mirror:
        s = {SWAP.get(k, k): SWAP.get(v, v) for k, v in s.items()}
    if s.get("shape", "").endswith("_right"):  # the same corner as a left one, a quarter turn on
        s |= {"shape": s["shape"].replace("right", "left"), "facing": CLOCKWISE[s["facing"]]}
    return f"{plain}[{','.join(f'{k}={v}' for k, v in sorted(s.items()))}]"


def spot(p: Iterable[float]) -> str:
    x, y, z = p
    side = "on the centreline" if abs(y) < 1 else f"{abs(y):.0f} to {'port' if y < 0 else 'starboard'}"
    return f"{x:.0f} aft of the bow, {side}, height {z:.0f}"


def _drawn(part: str, mesh: BlockMesh) -> str:
    """What is wrong with geometry that comes from no placed block: diagonals first, they can never be built."""
    faces = [f[:, :3] for key in mesh.materials() for f in mesh.faces(key) if len(f)]
    if not faces:
        return ""
    t = np.concatenate(faces)
    n = np.cross(t[:, 1] - t[:, 0], t[:, 2] - t[:, 0])
    area = np.linalg.norm(n, axis=1)
    t, n, area = t[area > 1e-9], n[area > 1e-9], area[area > 1e-9]
    lean = np.degrees(np.arccos(np.clip(np.abs(n).max(1) / area, 0, 1)))
    slanted = lean > 0.05
    if slanted.any():
        k = np.argmax(area * slanted)
        return f"{part}: {slanted.sum():,} of {len(t):,} faces are diagonal; the largest leans {lean[k]:.0f} degrees, {spot(t[k].mean(0))}"
    off = (np.abs(t * 16 - np.round(t * 16)) > 1e-3).any((1, 2))
    where = t[np.argmax(area * off if off.any() else area)].mean(0)
    return f"{part}: {len(t):,} square faces that no placed block accounts for" + (f", {off.sum():,} of them off the pixel grid" if off.any() else "") + f"; the largest {spot(where)}"


def _pieces(cells: set[Cell]) -> list[set[Cell]]:
    """Groups of cells that touch face to face, the largest first."""
    if not cells:
        return []
    at = np.array(sorted(cells))
    low = at.min(0)
    grid = np.zeros(at.max(0) - low + 1, bool)
    grid[tuple((at - low).T)] = True
    label, n = ndimage.label(grid)
    group = label[tuple((at - low).T)]
    order = np.argsort(-np.bincount(group, minlength=n + 1)[1:]) + 1
    return [set(map(tuple, at[group == k].tolist())) for k in order]


def check(ship: Placed, real: Callable[[str], object]) -> Report:
    """`real` looks a block state up in the game and raises when there is none such."""
    drawn = [d for part, mesh in ship.loose if (d := _drawn(part, mesh))]
    states = Counter(s for _, s, _ in ship.blocks) + Counter(s for m in ship.moving for s in m.blocks.values())
    unknown = []
    for state, n in sorted(states.items()):
        try:
            real(state)
        except (KeyError, FileNotFoundError) as e:
            unknown.append(f"{state}, used {n} times: {e.args[0]}")
    stiff = [f"{m.name}: moves without a bearing or piston" for m in ship.moving if not m.how] + [f"{m.name}: {m.askew}" for m in ship.moving if m.askew]
    stiff += [f"{m.name}: no reason given for drawing it as a machine" for m in ship.machines if not m.reason]
    for m in ship.moving:
        if len(parts := _pieces(set(m.blocks))) > 1:
            stiff.append(f"{m.name}: falls into {len(parts)} pieces, a loose one {spot(min(parts[1]))}")
    owner: dict[Cell, str] = {}
    twice = []
    for cell, name in [(c, part) for c, _, part in ship.blocks] + [(c, m.name) for m in ship.moving for c in m.blocks]:
        if cell in owner:
            twice.append(f"{owner[cell]} and {name}: {spot(cell)}")
        owner[cell] = name
    apart = [f"{len(g):,} blocks of {owner[min(g)]} hang free, {spot(min(g))}" for g in _pieces(set(owner))[1:]]
    here = {c: s for c, s, _ in ship.blocks} | {c: s for m in ship.moving for c, s in m.blocks.items()}
    odd: dict[str, list[Cell]] = {}
    for (x, y, z), s in here.items():
        other = here.get((x, -y - 1, z))
        if other is None or tidy(other, mirror=True) != tidy(s):
            pair = owner[x, y, z], owner.get((x, -y - 1, z), "")
            odd.setdefault(next((p for p in pair if p in ship.uneven), pair[0]), []).append((x, y, z))
    uneven = [f"{part}: {len(cells):,} blocks differ from the other side, one {spot(min(cells))}" for part, cells in odd.items() if part not in ship.uneven]
    shopping = Counter()
    for s, n in states.items():
        if "half=upper" not in s:  # the lower half of a door brings the upper one
            shopping[s.partition("[")[0]] += n
    total = sum(states.values()) + ship.planned
    faults = {"Everything drawn is a placed block": drawn, "Every block and state exists in the game": unknown, "Moving parts are whole and driven": stiff,
              "No block in two places": twice, "One connected ship": apart, "Left and right alike": uneven,
              "Within the block limit": [f"{total:,} blocks, {total - ship.cap:,} too many"] if total > ship.cap else []}
    if not ship.blocks:
        faults["One connected ship"].append("no block is placed at all")
    exceptions = [f"{m.name}, {' x '.join(f'{s:.0f}' for s in m.size)}: animated machine. {m.reason}" for m in ship.machines]
    exceptions += [f"{part}: {len(cells):,} blocks drawn as an effect. {why}" for part, (cells, why) in ship.effects.items()]
    exceptions += [f"{part}: {len(odd[part]):,} blocks differ left and right. {why}" for part, why in ship.uneven.items() if part in odd]
    painted = [b for b in sorted(ship.painted) if b in shopping]
    notes = [f"{b} is painted. {ship.painted[b]}" for b in painted if ship.painted[b]]
    if painted:
        notes.append(f"{len(painted)} of {len(shopping)} kinds of block are painted in an intended colour, not shown in their real texture: {', '.join(painted)}")
    corner = [m.name for m in ship.moving if m.pivot and any(abs(c % 1 - 0.5) > 1e-6 for c in m.pivot)]
    if corner:
        notes.append(f"{len(corner)} of {sum(1 for m in ship.moving if m.pivot)} turning parts turn about a point between blocks; Create's bearing turns about the middle of a block, so these need our own: {', '.join(corner[:4])}{' ...' if len(corner) > 4 else ''}")
    return Report(ship.name, ship.digest, faults, notes, exceptions, shopping, ship.planned, ship.cap)


# --- The pass, and pictures made from it --------------------------------------------------------------


def save(report: Report) -> Path:
    RECORDS.mkdir(parents=True, exist_ok=True)
    path = RECORDS / f"{report.digest}.json"
    path.write_text(json.dumps({"ship": report.name, "build": report.digest, "buildable": report.buildable, "blocks": sum(report.shopping.values()), "faults": report.faults}, indent=1))
    path.with_suffix(".txt").write_text(report.text(10_000) + "\n")
    return path


def standing(ship: Placed) -> tuple[bool, str]:
    """Whether this very build has passed, and the line to write into its pictures."""
    path = RECORDS / f"{ship.digest}.json"
    if not path.exists():
        return False, f"build {ship.digest}: not checked"
    ok = json.loads(path.read_text())["buildable"]
    return ok, f"build {ship.digest}: {'passed' if ok else 'FAILED'} verify-build"


# --- Export -------------------------------------------------------------------------------------------


def structure(ship: Placed) -> bytes:
    """The ship at rest as a Minecraft structure file. The game's y is up and its south is -y here."""
    cells = {c: s for c, s, _ in ship.blocks} | {c: s for m in ship.moving for c, s in m.blocks.items()}
    at = {(x, z, -y - 1): s for (x, y, z), s in cells.items()}
    low = [min(c[a] for c in at) for a in range(3)]
    palette = {s: i for i, s in enumerate(sorted(set(at.values())))}
    text = lambda s: struct.pack(">H", len(s.encode())) + s.encode()
    named = lambda kind, name, body: bytes([kind]) + text(name) + body
    many = lambda kind, items: bytes([kind]) + struct.pack(">i", len(items)) + b"".join(items)
    ints = lambda v: many(3, [struct.pack(">i", i) for i in v])

    def entry(state: str) -> bytes:
        plain, _, rest = state.partition("[")
        props = b"".join(named(8, k, text(v)) for k, v in (p.split("=") for p in rest.removesuffix("]").split(","))) if rest else b""
        return named(8, "Name", text(plain)) + (named(10, "Properties", props + b"\0") if rest else b"") + b"\0"

    blocks = [named(9, "pos", ints([c[a] - low[a] for a in range(3)])) + named(3, "state", struct.pack(">i", palette[s])) + b"\0" for c, s in sorted(at.items())]
    root = named(3, "DataVersion", struct.pack(">i", 3955)) + named(9, "size", ints([max(c[a] for c in at) - low[a] + 1 for a in range(3)]))
    root += named(9, "palette", many(10, [entry(s) for s in palette])) + named(9, "blocks", many(10, blocks)) + named(9, "entities", many(10, []))
    return gzip.compress(named(10, "", root + b"\0"), mtime=0)
