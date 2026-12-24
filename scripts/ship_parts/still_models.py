"""Puts the drawn parts of a ship that are no blocks into her file: their shapes as one mesh file, each once, and where each of them stands.

The game writes them into the chunk sections they lie in, with the light of their place, and nothing of them is solid. `neutron:still_model`,
an unseen block, names those that lie round it: one for each cube of `CUBE` blocks, so that with one lost block not all are gone.
"""
from __future__ import annotations

from collections import defaultdict
from collections.abc import Collection, Mapping
import json
import re
from typing import TYPE_CHECKING

import numpy as np

from ship_parts.block_mesh import BlockMesh
from ship_parts.build_check import Placed, Still
from ship_parts.motion import Node, world_matrices
from ship_parts.part_model import Look, Sheet, Textures, part_model

if TYPE_CHECKING:
    from ship_parts.koldrun_parts import Ship

CUBE = 16
LONG = 32     # a shape that reaches further is cut into cubes, or all of a pipe along the ship would hang on one block
MODEL = np.array([(0, 1, 0), (0, 0, 1), (1, 0, 0)], float)    # of a mesh file, see `part_model.GAME`
WORLD = np.array([(1, 0, 0), (0, 0, 1), (0, -1, 0)], float)   # of a structure file, see `build_check.structure`
FLIP = np.diag([1.0, -1.0, 1.0])


def _flipped(mesh: BlockMesh) -> BlockMesh:
    """The mirror image, its faces still looking outward."""
    out = mesh.mapped(lambda v: v @ FLIP)
    for faces in (out.quads, out.tris):
        for look, some in faces.items():
            faces[look] = [f[:, ::-1] for f in some]
    out.made.clear()
    return out


def _cut(mesh: BlockMesh) -> dict[str, BlockMesh]:
    """The pieces of a shape that is too long, by the cube of its own axes that the middle of each face lies in; else the whole of it."""
    points = np.concatenate([f.reshape(-1, 3) for faces in (mesh.quads, mesh.tris) for some in faces.values() for f in some if len(f)])
    if (points.max(0) - points.min(0)).max() <= LONG:
        return {"": mesh}
    out: dict[tuple, BlockMesh] = defaultdict(BlockMesh)
    for kind in ("quads", "tris"):
        for look, some in getattr(mesh, kind).items():
            faces = np.concatenate([f for f in some if len(f)])
            cube = np.floor(faces.mean(1) / CUBE).astype(int)
            for c in np.unique(cube, axis=0):
                getattr(out[tuple(c.tolist())], kind)[look] = [faces[(cube == c).all(1)]]
    return {f" piece {n}": out[c] for n, c in enumerate(sorted(out))}


def _quaternion(m: np.ndarray) -> tuple[float, float, float, float]:
    """x, y, z, w of a turn, from the largest of its four parts, so that none is lost in the noise."""
    (a, b, c), (d, e, f), (g, h, i) = m
    four = np.array([(1 + a - e - i, b + d, c + g, h - f), (b + d, 1 - a + e - i, f + h, c - g), (c + g, f + h, 1 - a - e + i, d - b), (h - f, c - g, d - b, 1 + a + e + i)])
    q = four[int(np.argmax(np.diag(four)))]
    return tuple(float(v) for v in q / np.linalg.norm(q))


def _joined(name: str, models: list[tuple[str, dict[str, str]]]) -> dict[str, str]:
    """The files of many models as one: the numbers of corners go on, the names of materials are told apart by what they show."""
    lines, looks, v, vt = [f"mtllib {name}.mtl"], {}, 0, 0
    for shape, files in models:
        key = shape.replace(" ", "_")
        obj, mtl = (next(t for f, t in files.items() if f.endswith(end)) for end in (".obj", ".mtl"))
        clear = set(json.loads(next(t for f, t in files.items() if f.endswith(".json")))["clear"])
        mine = {}
        for block in mtl.split("newmtl ")[1:]:
            own, _, rest = block.partition("\n")
            rest = ("d 0\n" if own in clear else "") + rest     # what one sees through; a still model has no list of its own for that
            looks.setdefault(rest, f"look_{len(looks)}")
            mine[own] = looks[rest]
        lines.append(f"o {key}")
        has = [0, 0]
        for line in obj.split("\n"):
            word, _, rest = line.partition(" ")
            if word in ("v", "vt"):
                has[word == "vt"] += 1
                lines.append(line)
            elif word == "usemtl":
                lines.append(f"usemtl {mine[rest]}")
            elif word == "f":
                lines.append("f " + " ".join(f"{int(a) + v}/{int(b) + vt}" for a, b in (c.split("/") for c in rest.split())))
        v, vt = v + has[0], vt + has[1]
    return {f"{name}.obj": "\n".join(lines) + "\n", f"{name}.mtl": "".join(f"newmtl {own}\n{rest}" for rest, own in looks.items())}


def place(ship: Ship, placed: Placed, name: str, looks: Mapping[str, Look | Sheet], textures: Textures, leave: Collection[str] = ()) -> dict[str, str]:
    """Fills `placed.stills` with every drawn part but those to `leave` and those that a machine's foot carries, and gives the two mesh files.
    Parts stand as they do at rest."""
    if not re.fullmatch("[a-z0-9_]+", name):
        raise ValueError(f"the game takes no file called {name!r}: only small letters, digits and _")
    if strange := set(placed.carried) - {m.name for m in placed.machines}:
        raise ValueError(f"a foot carries {min(strange)}, which the ship does not draw")
    by, world = {n.name: n for n in ship.nodes}, world_matrices(ship.nodes, {})
    shapes: dict[str, BlockMesh] = {}
    placed.still = {m.name for m in placed.machines} - set(leave) - set(placed.carried)
    stand: list[tuple[str, np.ndarray, np.ndarray]] = []
    for part in placed.machines:
        if part.name not in placed.still:
            continue
        mesh, way = by[part.name].mesh, world[part.name]
        turn = way[:3, :3]
        if not np.allclose(turn @ turn.T, np.eye(3), atol=1e-6):
            raise ValueError(f"{part.name} is stretched: a still model is only turned")
        mirrored = np.linalg.det(turn) < 0
        shape = mesh + " mirrored" * bool(mirrored)
        if shape not in shapes:
            shapes[shape] = _flipped(ship.meshes[mesh]) if mirrored else ship.meshes[mesh].mapped(lambda v: v)
            shapes[shape].made.clear()   # what lies behind clear faces was made for the ship as a whole
        stand.append((shape, turn @ FLIP if mirrored else turn, way[:3, 3]))
    pieces = {shape: {shape + end: one for end, one in _cut(mesh).items()} for shape, mesh in shapes.items()}
    shapes = {name: one for some in pieces.values() for name, one in some.items()}
    stand = [(piece, turn, at) for shape, turn, at in stand for piece in pieces[shape]]
    models, middle = [], {}
    for shape, mesh in sorted(shapes.items()):
        nodes = [Node("rest"), Node("shape", "rest", "shape", axis="z", travel="none")]
        models.append((shape, part_model("still", nodes, "rest", {"shape": mesh}, looks, textures, {"none": (0.0, 0.0)}, most=10**6, untouched=["rest", "shape"]).files()))
        points = np.concatenate([f.reshape(-1, 3) for faces in (mesh.quads, mesh.tris) for some in faces.values() for f in some if len(f)])
        middle[shape] = (points.min(0) + points.max(0)) / 2
    cubes = defaultdict(list)
    for shape, turn, at in stand:
        cubes[tuple(np.floor((turn @ middle[shape] + at) / CUBE).astype(int).tolist())].append((shape, turn, at))
    full = {tuple(c) for c, _, _ in placed.blocks} | {tuple(c) for m in placed.moving for c in m.blocks}
    for cube, some in sorted(cubes.items()):
        home = _room(full, np.mean([turn @ middle[shape] + at for shape, turn, at in some], axis=0))
        full.add(home)
        corner = WORLD @ home - (0, 0, 1)     # the south side of a block is its -y
        placed.stills[home] = [Still(f"neutron:{name}", shape.replace(" ", "_"), tuple((WORLD @ at - corner).tolist()), _quaternion(WORLD @ turn @ MODEL.T)) for shape, turn, at in some]
    return _joined(name, models)


def _room(full: set[tuple], near: np.ndarray) -> tuple[int, int, int]:
    """The free cell next to a place that touches a block by a face: a ship takes along only what hangs together."""
    middle = np.floor(near).astype(int)
    for r in range(1, 2 * CUBE):
        around = np.array(np.meshgrid(*[np.arange(-r, r + 1)] * 3, indexing="ij")).reshape(3, -1).T
        for off in sorted(around[np.linalg.norm(around, axis=1) <= r].tolist(), key=lambda o: (sum(v * v for v in o), o)):
            cell = tuple((middle + off).tolist())
            if cell not in full and any(tuple(c) in full for c in (np.array(cell) + np.concatenate([np.eye(3, dtype=int), -np.eye(3, dtype=int)])).tolist()):
                return cell
    raise ValueError(f"no block of the ship is near the still models at {near.round(1).tolist()}")
