"""Puts the drawn parts of a ship that are no blocks into her file: their shapes as one mesh file, each once, and where each of them stands.

The game writes them into the chunk sections they lie in, with the light of their place, and nothing of them is solid. `neutron:still_model`,
an unseen block, names those that lie round it: one for each cube of `CUBE` blocks, so that with one lost block not all are gone.
"""
from __future__ import annotations

from collections import defaultdict
from collections.abc import Collection, Iterable, Mapping
from dataclasses import replace
from functools import lru_cache
import json
from pathlib import Path
import re
from typing import TYPE_CHECKING

import numpy as np

from even_numbers import digits, rounded
from ship_parts.block_mesh import BlockMesh
from ship_parts.build_check import Placed, Still, count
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


def _within(poly: np.ndarray, axis: int, plane: float, sign: int) -> np.ndarray:
    """What of a flat convex polygon lies on one side of a plane across an axis."""
    far, out = sign * (poly[:, axis] - plane), []
    for i, p in enumerate(poly):
        q, a, b = poly[(i + 1) % len(poly)], far[i], far[(i + 1) % len(poly)]
        if a >= 0:
            out.append(p)
        if a * b < 0:
            out.append(p + (q - p) * (a / (a - b)))
    return np.array(out).reshape(-1, 3)


def _cut(mesh: BlockMesh) -> list[BlockMesh]:
    """A shape that is too long in cubes of its own axes, every face cut where it goes from one into the next; else the whole of it."""
    points = _points(mesh)
    if (points.max(0) - points.min(0)).max() <= LONG:
        return [mesh]
    out: dict[tuple, BlockMesh] = defaultdict(BlockMesh)
    for look, some in [*mesh.quads.items(), *mesh.tris.items()]:
        for face in (f for faces in some for f in faces):
            polys = [face]
            for axis in range(3):
                planes = lambda p: range(int(np.floor(p[:, axis].min() / CUBE)) + 1, int(np.ceil(p[:, axis].max() / CUBE)))
                polys = [piece for p in polys for k in [planes(p)] for edge in [[None, *(CUBE * i for i in k), None]] for lo, hi in zip(edge, edge[1:])
                         for piece in [p if lo is None else _within(p, axis, lo, 1)] for piece in [piece if hi is None else _within(piece, axis, hi, -1)] if len(piece) > 2]
            for p in polys:
                piece = out[tuple(np.floor(p.mean(0) / CUBE).astype(int).tolist())]
                if len(p) == 4:
                    piece.quads.setdefault(look, []).append(p[None])
                else:
                    piece.tris.setdefault(look, []).append(np.array([p[[0, i, i + 1]] for i in range(1, len(p) - 1)]))
    for one in out.values():
        one.solids = mesh.solids   # what lies behind a face hides it in the pieces too
    return [out[c] for c in sorted(out)]


def _points(mesh: BlockMesh) -> np.ndarray:
    return np.concatenate([f.reshape(-1, 3) for faces in (mesh.quads, mesh.tris) for some in faces.values() for f in some if len(f)])


def _quaternion(m: np.ndarray) -> tuple[float, float, float, float]:
    """x, y, z, w of a turn, from the largest of its four parts, so that none is lost in the noise."""
    (a, b, c), (d, e, f), (g, h, i) = m
    four = np.array([(1 + a - e - i, b + d, c + g, h - f), (b + d, 1 - a + e - i, f + h, c - g), (c + g, f + h, 1 - a - e + i, d - b), (h - f, c - g, d - b, 1 + a + e + i)])
    q = four[int(np.argmax(rounded(np.diag(four), 6)))]
    return tuple(float(v) for v in q / np.linalg.norm(q))


def _has_area(p: list[list[np.float32]]) -> bool:
    """Whether the game takes a face with these corners. It is reckoned as `MachineFaces.face` does it, in the same order and in single
    precision, where a narrow face can come out without an area though it has one."""
    n = [np.float32(0)] * 3
    a = [[x - o for x, o in zip(q, p[0])] for q in p[1:]]
    for u, w in zip(a, a[1:]):
        n = [n[k] + (u[i] * w[j] + -u[j] * w[i]) for k, (i, j) in enumerate(((1, 2), (2, 0), (0, 1)))]
    return bool(np.sqrt(n[0] * n[0] + (n[1] * n[1] + n[2] * n[2])) > np.float32(1e-9))


def _read(words: list[str], what: str) -> list[float]:
    """The numbers of a line, whatever way they are spelled. The files are never copied: `_plain` writes each number anew, so that the game reads the same."""
    out = []
    for word in words:
        try:
            out.append(float(word))
        except ValueError:
            out.append(np.nan)
        with np.errstate(over="ignore"):
            if not np.isfinite(np.float32(out[-1])):
                raise ValueError(f"{what} has a number that is none: {word}")
    return out


def _plain(numbers: Iterable[float]) -> str:
    """Numbers as a mesh file has them: digits, a point and a minus, one space between two."""
    return " ".join(np.format_float_positional(x + 0.0, trim="-") for x in numbers)


def _corner(words: list[str], what: str) -> list[float]:
    """Place of a corner, and red, green and blue if it is painted. Refused is what `MachineFaces.meshes` would refuse, and it would leave out the
    whole file for it, all good models with it."""
    if len(words) not in (3, 6):
        raise ValueError(f"{what} has {len(words)} numbers: three for its place, and three more if it is painted")
    numbers = _read(words, what)
    if wrong := [word for word, x in zip(words[3:], numbers[3:]) if not 0 <= x <= 1]:
        raise ValueError(f"{what} is painted with {wrong[0]}, which is not between 0 and 1")
    return numbers


def _material(shape: str, own: str, text: str, clear: bool) -> str:
    """What the game reads of a material, written anew."""
    out = ["d 0"] if clear else []     # what one sees through; a still model has no list of its own for that
    for word, *rest in filter(None, (line.split() for line in text.split("\n"))):
        if word in ("Ka", "Kd", "d"):
            numbers = _read(rest, f"still model {shape}, material {own}")
            if word == "Ka" and not all(0 <= x <= 1 for x in numbers):
                raise ValueError(f"still model {shape}, material {own} shines with {' '.join(rest)}, which is not between 0 and 1")
            out.append(f"{word} {_plain(numbers)}")
        elif word == "map_Kd":
            if len(rest) != 1 or not re.fullmatch(r"[a-z0-9_.-]+:[a-z0-9_./-]+", rest[0]):
                raise ValueError(f"still model {shape}, material {own} has a texture that the game cannot name so: {' '.join(rest)}")
            out.append(f"map_Kd {rest[0]}")
    return "\n".join(out) + "\n"


def _joined(name: str, models: Mapping[str, tuple[dict[str, str], np.ndarray]]) -> dict[str, str]:
    """The files of many models as one: the numbers of corners go on, the names of materials are told apart by what they show. Each model
    comes with the place in its own file that is its origin from now on. Nothing is copied from the files: all is read and written anew. A sliver
    of a face that has no area for the game, as it is written, is left out: the game would refuse the whole file for it. For the same reason a corner
    or a face that it would refuse stops the export."""
    lines, looks, v, vt = [f"mtllib {name}.mtl"], {}, 0, 0
    for shape, (files, middle) in models.items():
        obj, mtl = (next(t for f, t in files.items() if f.endswith(end)) for end in (".obj", ".mtl"))
        clear = set(json.loads(next(t for f, t in files.items() if f.endswith(".json")))["clear"])
        mine = {}
        for block in mtl.split("newmtl ")[1:]:
            own, _, rest = block.partition("\n")
            mine[own.strip()] = looks.setdefault(_material(shape, own.strip(), rest, own.strip() in clear), f"look_{len(looks)}")
        rows = [line.split() for line in obj.split("\n")]
        words, tiles = ([rest for word, *rest in filter(None, rows) if word == kind] for kind in ("v", "vt"))
        corners: dict[int, list[float]] = {}
        faces = [[tuple(int(n) for n in c.split("/")[:2]) for c in rest] for word, *rest in filter(None, rows) if word == "f"]
        for number, face in enumerate(faces, 1):
            for c, tile in face:
                if not (1 <= c <= len(words) and 1 <= tile <= len(tiles)):
                    raise ValueError(f"still model {shape}, face {number} names corner {c}/{tile}, and there are {len(words)} corners and {len(tiles)} places on a texture")
                if c not in corners:
                    corners[c] = _corner(words[c - 1], f"still model {shape}, face {number}, corner {c}")
            if len({len(corners[c]) for c, _ in face}) > 1:
                bare = next(c for c, _ in face if len(corners[c]) == 3)
                raise ValueError(f"still model {shape}, face {number}: corner {bare} is not painted and others are; it is all corners of a face or none")
        for c in range(1, len(words) + 1):
            if c not in corners:
                corners[c] = _corner(words[c - 1], f"still model {shape}, corner {c}, which no face has,")
        lines.append(f"o {shape}")
        places = {c: [float(digits(x, 5)) for x in rounded(np.array(q[:3]) - middle, 5)] for c, q in corners.items()}
        count_v, count_vt, face_at = 0, 0, iter(faces)
        for word, *rest in filter(None, rows):
            if word == "v":
                count_v += 1
                lines.append(f"v {_plain(places[count_v] + corners[count_v][3:])}")
            elif word == "vt":
                count_vt += 1
                lines.append(f"vt {_plain(_read(rest, f'still model {shape}, place {count_vt} on a texture'))}")
            elif word == "usemtl":
                lines.append(f"usemtl {mine[rest[0]]}")
            elif word == "f":
                face = next(face_at)
                if _has_area([[np.float32(x) for x in places[c]] for c, _ in face]):
                    lines.append("f " + " ".join(f"{a + v}/{b + vt}" for a, b in face))
        v, vt = v + len(words), vt + len(tiles)
    return {f"{name}.obj": "\n".join(lines) + "\n", f"{name}.mtl": "".join(f"newmtl {own}\n{rest}" for rest, own in looks.items())}


@lru_cache
def limits() -> dict[str, int]:
    """How much the game takes, from the one place where that is written."""
    text = (Path(__file__).resolve().parents[2] / "mod/src/main/java/dev/projectneutron/neutron/module/StillLimits.java").read_text(encoding="utf-8")
    return {name: int(value) for name, value in re.findall(r"public static final int (\w+) = (\d+);", text)}


def place(ship: Ship, placed: Placed, name: str, looks: Mapping[str, Look | Sheet], textures: Textures, leave: Collection[str] = (),
          upright: Mapping[str, np.ndarray] | None = None) -> dict[str, str]:
    """Makes every drawn part a still model, but those to `leave` and those that a machine's foot carries, and gives the two mesh files.
    Parts stand as they do at rest. `placed.stills` holds afterwards just these, whatever it held before; if anything is refused, it stays as it was.
    `upright` gives for a mesh that leans the turn that sets it square to its tiles, as in `part_model`."""
    if not re.fullmatch("[a-z0-9_]+", name):
        raise ValueError(f"the game takes no file called {name!r}: only small letters, digits and _")
    drawn = {m.name for m in placed.machines}
    for part, foot in sorted(placed.carried.items()):
        if part not in drawn:
            raise ValueError(f"a foot carries {part}, which the ship does not draw")
        if foot not in placed.feet:
            raise ValueError(f"{part} is said to be on the foot at {foot}, and there is none")
    most, still = limits(), drawn - set(leave) - set(placed.carried)
    by, world = {n.name: n for n in ship.nodes}, world_matrices(ship.nodes, {})
    turned = {k: v._replace(over=tuple(np.asarray(p, float) @ FLIP for p in v.over)) if isinstance(v, Look) and v.over else v for k, v in looks.items()}   # for a mirror image
    pieces: dict[tuple[str, bool], list[str]] = {}
    shapes: dict[str, tuple[dict[str, str], np.ndarray]] = {}
    middle: dict[str, np.ndarray] = {}
    stand: list[tuple[str, np.ndarray, np.ndarray]] = []
    for part in sorted(still):
        mesh, way = by[part].mesh, world[part]
        turn = way[:3, :3]
        if not np.allclose(turn @ turn.T, np.eye(3), atol=1e-6):
            raise ValueError(f"{part} is stretched: a still model is only turned")
        mirrored = bool(np.linalg.det(turn) < 0)
        if (mesh, mirrored) not in pieces:
            whole = _flipped(ship.meshes[mesh]) if mirrored else ship.meshes[mesh].mapped(lambda v: v)
            whole.made.clear()   # what lies behind clear faces was made for the ship as a whole
            cut = _cut(whole)
            lean = {"shape": FLIP @ upright[mesh] @ FLIP if mirrored else upright[mesh]} if upright and mesh in upright else None
            pieces[mesh, mirrored] = [re.sub(r"\W", "_", mesh) + "_mirrored" * mirrored + f"_piece_{n}" * (len(cut) > 1) for n in range(len(cut))]
            for shape, one in zip(pieces[mesh, mirrored], cut):
                if shape in shapes:
                    raise ValueError(f"two shapes would both be called {shape}, one of them {mesh!r}: give it another name")
                nodes = [Node("rest"), Node("shape", "rest", "shape", axis="z", travel="none")]
                files = part_model("still", nodes, "rest", {"shape": one}, turned if mirrored else looks, textures, {"none": (0.0, 0.0)}, most=10**6, untouched=["rest", "shape"], upright=lean).files()
                points = _points(one)
                middle[shape] = np.floor((points.min(0) + points.max(0)) / 2)     # a whole block, so numbers stay short and near
                shapes[shape] = files, MODEL @ middle[shape]
        turn = turn @ FLIP if mirrored else turn
        stand += [(shape, turn, way[:3, 3] + turn @ middle[shape]) for shape in pieces[mesh, mirrored]]
    files = _joined(name, shapes)
    if long := [f for f, text in files.items() if len(text.encode()) > most["BYTES"]]:
        raise ValueError(f"{long[0]} would be larger than {most['BYTES']:,} bytes")
    faces = {shape: sum((len(line.split()) - 2) // 2 for line in text.split("\n") if line.startswith("f ")) for shape, text in
             ((part.partition("\n")[0], part) for part in files[f"{name}.obj"].split("\no ")[1:])}     # as the game counts: in quads
    cubes = defaultdict(list)
    for one in stand:
        cubes[tuple(np.floor(one[2] / CUBE).astype(int).tolist())].append(one)
    full, stills = {tuple(c) for c, _, _ in placed.blocks} | {tuple(c) for m in placed.moving for c in m.blocks}, {}
    for cube, some in sorted(cubes.items()):
        if len(some) > most["MODELS"] or sum(faces[shape] for shape, _, _ in some) > most["FACES"]:
            raise ValueError(f"round {(CUBE * np.array(cube) + CUBE // 2).tolist()} stand {len(some):,} still models with {sum(faces[shape] for shape, _, _ in some):,} faces; one unseen block takes {most['MODELS']:,} and {most['FACES']:,}")
        home = _room(full, placed.glow, np.mean([at for _, _, at in some], axis=0))
        full.add(home)
        corner = WORLD @ home - (0, 0, 1)     # the south side of a block is its -y
        stills[home] = [Still(f"neutron:{name}", shape, tuple((WORLD @ at - corner).tolist()), _quaternion(WORLD @ turn @ MODEL.T)) for shape, turn, at in some]
        if (far := max(abs(v) for m in stills[home] for v in m.at)) > most["FAR"]:
            raise ValueError(f"no free place beside a block is near the still models round {some[0][2].round(1).tolist()}: the next one is {far:.0f} blocks away, and {most['FAR']} are allowed")
    if (total := sum(count(replace(placed, stills=stills)))) > placed.cap:
        raise ValueError(f"with {len(stills)} unseen blocks for still models the ship has {total:,} blocks, more than {placed.cap:,}")
    placed.stills, placed.still = stills, still
    return files


def _room(full: set[tuple], lit: Collection[tuple], near: np.ndarray) -> tuple[int, int, int]:
    """The free cell next to a place that touches a block by a face: a ship takes along only what hangs together. A light has its cell for itself and carries nothing."""
    middle = np.floor(near).astype(int)
    for r in range(1, 2 * CUBE):
        around = np.array(np.meshgrid(*[np.arange(-r, r + 1)] * 3, indexing="ij")).reshape(3, -1).T
        for off in sorted(around[np.linalg.norm(around, axis=1) <= r].tolist(), key=lambda o: (sum(v * v for v in o), o)):
            cell = tuple((middle + off).tolist())
            if cell not in full and cell not in lit and any(tuple(c) in full for c in (np.array(cell) + np.concatenate([np.eye(3, dtype=int), -np.eye(3, dtype=int)])).tolist()):
                return cell
    raise ValueError(f"no block of the ship is near the still models at {near.round(1).tolist()}")
