"""Writes the drawn parts of a ship as files the game loads: one mesh file, its materials, and a list of the parts that move.

`<name>.obj` holds every mesh once, in blocks, counted from the hinge of the part that carries it. `<name>.json` says which part carries
which mesh, where its hinge lies, and how it turns or slides. The same files serve a model that stands still and one that moves:

    {"foot":   [x, y, z],                         the middle of the underside of what stands still
     "parts":  [{"name", "parent", "mesh", "faces": how many, "hinge": [x, y, z], "axis": [x, y, z], "turn" or "slide": [least, most]}, ...],
     "boxes":  [{"part", "from", "to"}, ...],     the coarse solid shape
     "points": [{"name", "part", "at"}, ...],     muzzles and the like
     "clear":  [material, ...],                   what one sees through
     "geared": {part: [part it follows, times], or [part it follows, [[value there, value here], ...]]},
     "shown":  {part: [joint, from], or [joint, from, to]},
     "things": [{"name", "mesh", "faces", "at": [x, y, z]}, ...]}      what parts carry for a time, such as a shell

Hinges, axes, boxes and points count from the origin of the whole model, everything at rest; there nothing is turned, so a part is
drawn by moving to its hinge, turning or sliding, and drawing its mesh. A part with `"touch": "none"` has no box. A part without an
axis stands still on its parent. A link that points at a place on another part has `"aim": {"part", "at", "axis"}` instead: it turns
about that axis alone, and lies in its mesh as it does at rest. Turns are in degrees by the right-hand rule, slides in blocks. Axes are the game's: x east, y up, z south,
the bow to the north. A geared part takes its value from the one it follows: times a number, or straight between the corners of a
list, which repeats if it covers a whole turn of the other and ends as it began; nobody else drives it. The file never asks for a
mirror image: it holds that as a mesh of its own. A part in `shown`, with all it carries, is there only while that joint stands at `from` or above, and
below `to`; the list is left out if there are none. A thing's mesh counts from its middle, and `at` is where that lies when the thing
first appears in a sequence; the sequence file says who carries it from then on. The list is left out if there are none.
"""
from __future__ import annotations

from collections import Counter
from collections.abc import Collection, Mapping, Sequence
from dataclasses import dataclass, field
import json
from pathlib import Path
import re
from typing import NamedTuple, Protocol

import numpy as np

from even_numbers import digits, rounded
from ship_parts.block_grid import Blocks
from ship_parts.block_mesh import BlockMesh
from ship_parts.game_textures import SIDES, Side
from ship_parts.motion import Node, Travel, world_matrices

GAME = (1, 2, 0)      # a ship's y, z and x are the game's x, y and z: she looks to -x, the game's north is -z
MOST_THINGS, LONGEST = 64, 64    # what one machine may carry, and letters of a name: the game refuses more
MOST_FACES = 6000     # of one part
SLACK = 0.5           # so far the drawn skin may stand out of the boxes that make a part solid
FOOTING = 0.125       # the same for what one can stand on; with a look at every `LOOK` no gap is wider than half a block, and a player is 0.6 wide
LOOK = 0.25
STEEP = np.cos(np.radians(60.01))   # a face can be stood on if this much of its normal points up: slopes of 60 degrees, whatever they are rounded to
NEAR = 1e-3           # so far in front of a face lies what hides it
THING = "carried"     # marks the meshes of things that are carried, whose names may be those of parts
THIN = 1e-7           # a face of less area is nothing
JOINED = {"neutron:clearglass", "neutron:amberglass"}   # one frame round the whole window, from a sheet of 16 by 16 tiles, one for every set of the eight neighbours

Span = tuple[Sequence[float], Sequence[float]]


class Look(NamedTuple):
    """A material of the game: a block by its name and state, and the light it gives by itself, 0 to 15. With `tile` all its sides show
    that texture instead, for metal without the frame that a single block has. With a `spot`, a part of its picture (left, top, right,
    bottom, each 0 to 1), every face shows just that part, whole and upright: one drawing for one face. `span` is how many
    blocks one picture covers each way, for joined surfaces. With `over`, a corner and the whole width and height as vectors in the mesh's own
    axes, one picture lies over a flat place, whatever pieces it is made of."""

    block: str
    light: int = 0
    tile: str = ""
    spot: tuple[float, float, float, float] | None = None
    span: int = 1
    over: tuple[Sequence[float], Sequence[float], Sequence[float]] | None = None


class Sheet(NamedTuple):
    """One drawing over a whole flat front, instead of a block's tile on every block. The front looks along y, and the drawing's own up is z."""

    texture: str                 # by its name in the game
    low: tuple[float, float]     # x and z of the corner of the mesh where it begins, at the lower left seen from -y
    size: float                  # blocks it is wide and high
    light: int = 0
    clear: bool = False


class Textures(Protocol):
    def sides(self, block: str) -> dict[str, Side]: ...

    def clear(self, block: str) -> bool: ...


class Face(NamedTuple):
    texture: str
    light: int
    corners: np.ndarray   # (n, 3), convex, against the clock seen from outside
    uv: np.ndarray        # (n, 2), v downwards


def _strips(poly: np.ndarray, along: np.ndarray) -> list[np.ndarray]:
    """A convex polygon cut where `along`, a value for each corner, passes a whole number."""
    out, rest, at = [], poly, along
    for k in range(int(np.floor(along.min() + 1e-6)) + 1, int(np.ceil(along.max() - 1e-6))):
        low, high, high_at = [], [], []
        for p, q, a, b in zip(rest, np.roll(rest, -1, 0), at, np.roll(at, -1)):
            if a <= k + 1e-9:
                low.append(p)
            if a >= k - 1e-9:
                high.append(p)
                high_at.append(a)
            if (a - k) * (b - k) < 0 and min(abs(a - k), abs(b - k)) > 1e-9:
                cut = p + (q - p) * (k - a) / (b - a)
                low.append(cut)
                high.append(cut)
                high_at.append(float(k))
        if len(low) > 2:
            out.append(np.array(low))
        rest, at = np.array(high), np.array(high_at)
    return [*out, rest]


def _normal(poly: np.ndarray) -> np.ndarray:
    """Twice the area of a flat polygon, as a vector to the outside."""
    d = poly - poly[0]
    return np.cross(d[1:-1], d[2:]).sum(0)


def _flat(quad: np.ndarray) -> list[np.ndarray]:
    """A quad as it is, or as two triangles if its corners do not lie in one plane."""
    n = _normal(quad)
    size = np.linalg.norm(n)
    if len(quad) == 4 and size > THIN and np.abs((quad - quad[0]) @ n).max() / size > 1e-6:
        return [quad[[0, 1, 2]], quad[[0, 2, 3]]]
    return [quad]


def _laid(poly: np.ndarray, sides: dict[str, Side]) -> tuple[Side, np.ndarray, np.ndarray]:
    """The side of a block that a face shows, and the ways to the right and down on it. On a slanting face they run down the slope."""
    n = _normal(poly)
    n = n / np.linalg.norm(n)
    side = sides[max(SIDES, key=lambda s: rounded(float(np.dot(SIDES[s][0], n)), 6))]   # half way between two it is the first of them, not what the last bits say
    right, down = np.array(side.right, float), np.array(side.down, float)
    down -= n * (n @ down)
    down /= np.linalg.norm(down)
    right -= n * (n @ right) + down * (down @ right)
    return side, right / np.linalg.norm(right), down


def _spread(poly: np.ndarray, sides: dict[str, Side], look: Look, way: np.ndarray) -> list[Face]:
    """A face with the look's spot of the picture spread over all of it, upright and never mirrored once `way` has turned the mesh into the model."""
    if np.linalg.norm(_normal(poly)) < THIN:
        return []
    there = poly @ way.T
    side, right, down = _laid(there if np.linalg.det(way) > 0 else there[::-1], sides)
    at, low, high = np.column_stack([there @ right, there @ down]), np.array(look.spot[:2]), np.array(look.spot[2:])
    uv = low + (at - at.min(0)) / np.ptp(at, 0) * (high - low)
    return [Face(side.texture, look.light, poly[at], uv[at]) for at in ([0, *range(i, min(i + 3, len(poly)))] for i in range(1, len(poly) - 1, 2))]


def _covered(poly: np.ndarray, sides: dict[str, Side], look: Look) -> list[Face]:
    """A face with its part of a picture that lies over a whole place; what stands on its edge shows the colour there."""
    if np.linalg.norm(_normal(poly)) < THIN:
        return []
    corner, wide, high = (np.asarray(v, float)[list(GAME)] for v in look.over)
    texture, uv = _laid(poly, sides)[0].texture, np.column_stack([(poly - corner) @ v / (v @ v) for v in (wide, high)])
    if uv.min() < -0.01 or uv.max() > 1.01:
        raise ValueError(f"a face lies beside the picture {texture} that shall cover it: {uv.min(0)} to {uv.max(0)}")
    return [Face(texture, look.light, poly[at], np.clip(uv[at], 0, 1)) for at in ([0, *range(i, min(i + 3, len(poly)))] for i in range(1, len(poly) - 1, 2))]


def _cut(poly: np.ndarray, sides: dict[str, Side], light: int) -> list[Face]:
    """A face in pieces that each lie on one tile of its texture: in the game's atlas a texture cannot go on beyond its edge."""
    if np.linalg.norm(_normal(poly)) < THIN:
        return []
    side, right, down = _laid(poly, sides)
    out = []
    for strip in _strips(poly, poly @ right + side.offset[0]):
        for piece in _strips(strip, strip @ down + side.offset[1]):
            if len(piece) < 3 or np.linalg.norm(_normal(piece)) < THIN:
                continue
            uv = np.column_stack([piece @ right + side.offset[0], piece @ down + side.offset[1]])
            uv = np.clip(uv - np.floor(uv.mean(0)), 0, 1)
            out.append(Face(side.texture, light, piece, uv))
    return out


def _joined(a: np.ndarray, b: np.ndarray, normal: np.ndarray) -> np.ndarray | None:
    """Two flat polygons with an edge in common as one, if that is convex; rows of (corner, uv)."""
    near = np.abs(a[:, None, :3] - b[None, :, :3]).max(2) < 1e-6
    for i in range(len(a)):
        k = (i + 1) % len(a)
        for j in np.flatnonzero(near[k]):
            if near[i, (j + 1) % len(b)]:
                ring = np.concatenate([np.roll(a, -k, 0), np.roll(b, -((j + 1) % len(b)), 0)[1:-1]])
                before, after = ring[:, :3] - np.roll(ring, 1, 0)[:, :3], np.roll(ring, -1, 0)[:, :3] - ring[:, :3]
                bend = np.cross(before, after) @ normal / np.maximum(np.linalg.norm(before, axis=1) * np.linalg.norm(after, axis=1), 1e-12)
                return ring[bend > 1e-6] if (bend > -1e-6).all() else None
    return None


def _whole(faces: list[Face]) -> list[Face]:
    """The same skin in fewer pieces: what lies side by side on one tile is joined, for round ends come in as splinters. In the end no
    piece has more than four corners, because the game draws no more."""
    tiles: dict[tuple, list[np.ndarray]] = {}
    for f in faces:
        n = _normal(f.corners)
        n = n / np.linalg.norm(n)
        origin = f.corners[0] - np.linalg.lstsq((f.uv[1:] - f.uv[0]), f.corners[1:] - f.corners[0], rcond=None)[0].T @ f.uv[0]   # where the tile begins
        key = (f.texture, f.light, *rounded(n, 4), *rounded(origin, 3))
        rest, mine = tiles.setdefault(key, []), np.hstack([f.corners, f.uv])
        k = 0
        while k < len(rest):
            both = _joined(mine, rest[k], n)
            if both is None:
                k += 1
            else:
                rest.pop(k)
                mine, k = both, 0
        rest.append(mine)
    out = []
    for (texture, light, *_), pieces in tiles.items():
        for p in pieces:
            for i in range(1, len(p) - 1, 2):
                four = [0, *range(i, min(i + 3, len(p)))]
                out.append(Face(texture, light, p[four, :3], p[four, 3:]))
    return out


def _halves(poly: np.ndarray, plane: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    """What of a convex polygon lies behind a plane (normal, distance), and what before it; empty where nothing does."""
    at = poly @ plane[:3] - plane[3]
    parts: tuple[list, list] = [], []
    for p, q, a, b in zip(poly, np.roll(poly, -1, 0), at, np.roll(at, -1)):
        for part, sign in zip(parts, (-1, 1)):
            if a * sign >= 0:
                part.append(p)
            if a * b < 0:
                part.append(p + (q - p) * a / (a - b))
    behind, before = (np.array(p) if len(p) > 2 and np.linalg.norm(_normal(np.array(p))) > THIN else np.empty((0, 3)) for p in parts)
    return behind, before


def _unseen(faces: list[Face], solids: list[np.ndarray]) -> np.ndarray:
    """Which faces the convex solids hide wholly, alone or together: from each what a solid covers is cut away until nothing is left."""
    if not solids:
        return np.zeros(len(faces), bool)
    most = max(len(f.corners) for f in faces)
    corners = np.array([np.concatenate([f.corners, np.repeat(f.corners[-1:], most - len(f.corners), 0)]) for f in faces])
    normals = np.array([_normal(f.corners) for f in faces])
    size = np.linalg.norm(normals, axis=1)
    corners += (normals / size[:, None])[:, None] * NEAR
    ends = np.array([(s.reshape(-1, 3).min(0), s.reshape(-1, 3).max(0)) for s in solids])
    low, high, planes, out = corners.min(1), corners.max(1), [], np.zeros(len(faces), bool)
    for solid, (a, b) in zip(solids, ends):
        middle, n = solid.reshape(-1, 3).mean(0), np.array([_normal(f) for f in solid])
        long = np.linalg.norm(n, axis=1)
        n, at = n[long > THIN] / long[long > THIN, None], solid[long > THIN, 0]
        n *= np.where(((at - middle) * n).sum(1) < 0, -1.0, 1.0)[:, None]
        planes.append(np.column_stack([n, (at * n).sum(1)]))
        near = np.flatnonzero(~out & (low >= a - THIN).all(1) & (high <= b + THIN).all(1))
        out[near] = (corners[near] @ n.T <= planes[-1][:, 3] + THIN).all((1, 2))   # most are hidden by one alone
    for i in np.flatnonzero(~out):
        rest = [corners[i, :len(faces[i].corners)]]
        for k in np.flatnonzero((ends[:, 0] < high[i] - THIN).all(1) & (ends[:, 1] > low[i] + THIN).all(1)):
            if (corners[i] @ planes[k][:, :3].T >= planes[k][:, 3] - THIN).all(0).any():
                continue
            left = []
            for part in rest:
                for plane in planes[k]:
                    part, before = _halves(part, plane)
                    if len(before):
                        left.append(before)
                    if not len(part):
                        break
            rest = left
            if not rest:
                break
        out[i] = sum(np.linalg.norm(_normal(p)) for p in rest) < 1e-4 * size[i]
    return out


def _on_sheet(poly: np.ndarray, sheet: Sheet, name: str) -> Face:
    """A face with its part of a drawing, in the game's axes."""
    n = _normal(poly)
    x, z = poly[:, GAME.index(0)], poly[:, GAME.index(2)]
    uv = np.column_stack([x - sheet.low[0], sheet.low[1] + sheet.size - z]) / sheet.size
    if abs(n[GAME.index(1)]) < (1 - 1e-6) * np.linalg.norm(n) or uv.min() < -1e-6 or uv.max() > 1 + 1e-6:
        raise ValueError(f"the drawing of {name} is for a front that looks along y and lies inside it")
    return Face(sheet.texture, sheet.light, poly, np.clip(uv, 0, 1))


def _pane(face: Face, sides: dict[str, Side], block: str, states: Mapping[tuple[int, int, int], str]) -> Face:
    """A side of placed glass with the tile that the game shows there: its frame is left out towards the same glass, unless more of it stands before
    that. The order of the tiles is that of `JoinedBlocks`. The few glints inside large panes, which the game picks by their place, are left out."""
    n = _normal(face.corners)
    n = np.round(n / np.linalg.norm(n))
    side, right, down = _laid(face.corners, sides)
    cell = np.floor(face.corners.mean(0) - n * 0.5)
    same = lambda at: states.get(tuple(int(v) for v in at[np.argsort(GAME)])) == block
    runs = lambda step: same(cell + step) and not same(cell + step + n)
    up, on, below, left = (runs(step) for step in (-down, right, down, -right))
    corners = (up and on and runs(right - down), below and on and runs(right + down), below and left and runs(down - right), up and left and runs(-down - right))
    tile = sum(int(yes) << k for k, yes in enumerate((up, on, below, left, *corners)))
    return face._replace(texture=side.texture + "_joined", uv=(face.uv + (tile % 16, tile // 16)) / 16)


def _tiled(mesh: BlockMesh, looks: Mapping[str, Look | Sheet], textures: Textures, way: np.ndarray = np.eye(3), upright: np.ndarray = np.eye(3),
           states: Mapping[tuple[int, int, int], str] | None = None) -> list[Face]:
    """All faces of a mesh in whole tiles, in the game's axes. A material that names a block needs no entry in `looks`. `way` is how the
    mesh will be turned or mirrored in the model, in the ship's axes: a drawing on a whole face stands upright there. The tiles lie square
    to the mesh as the turn `upright` sets it, so that on a leaning part they lean along. `states` are the placed blocks, if the mesh was made of some:
    glass that joins in the game then joins here too."""
    way, back = (np.asarray(m, float)[np.ix_(GAME, GAME)] for m in (way, upright))
    if lost := [m for m in mesh.materials() if m not in looks and ":" not in m]:
        raise KeyError(f"no block of the game is named for {', '.join(map(repr, lost))}")
    out = []
    for m in mesh.materials():
        look = looks.get(m) or Look(m)
        if isinstance(look, Sheet):
            out += [_on_sheet(poly[np.r_[True, np.abs(np.diff(poly, axis=0)).max(1) > 1e-9]], look, m) for group in mesh.faces(m) for poly in group[..., GAME]]
            continue
        sides = {s: Side(look.tile, right, down) for s, (_, right, down) in SIDES.items()} if look.tile else textures.sides(look.block)
        for group in mesh.faces(m):
            for poly in group[..., GAME]:
                for flat in _flat(poly):
                    if look.spot or look.over:
                        out += _spread(flat, sides, look, way) if look.spot else _covered(flat, sides, look)
                    else:
                        pieces = _cut(flat @ back.T / look.span, sides, look.light)
                        if states and look == Look(look.block, look.light) and look.block in JOINED:
                            pieces = [_pane(f, sides, look.block, states) for f in pieces]
                        out += [f._replace(corners=f.corners @ back * look.span) for f in pieces]
    return out


@dataclass
class PartModel:
    """All files of one model. `meshes` holds the faces of each mesh by its name, `parts` what the list of parts says."""

    name: str
    foot: list[float]
    meshes: dict[str, list[Face]] = field(default_factory=dict)
    parts: list[dict] = field(default_factory=list)
    boxes: list[dict] = field(default_factory=list)
    points: list[dict] = field(default_factory=list)
    clear: set[str] = field(default_factory=set)   # textures one sees through
    geared: dict[str, list] = field(default_factory=dict)
    shown: dict[str, list] = field(default_factory=dict)
    things: list[dict] = field(default_factory=list)

    def drawn(self) -> int:
        """Faces of the whole model as it stands, a mesh counted for every part that carries it."""
        return sum(len(self.meshes[p["mesh"]]) for p in self.parts)

    def looks(self) -> dict[tuple[str, int], str]:
        """Names of the materials by texture and light."""
        kinds = sorted({(f.texture, f.light) for faces in self.meshes.values() for f in faces})
        tails = Counter(texture.rpartition("/")[2] for texture in {texture for texture, _ in kinds})
        out = {}
        for texture, light in kinds:
            tail = texture.rpartition("/")[2]
            plain = re.sub("[^a-z0-9]+", "_", tail if tails[tail] == 1 else texture)   # two mods may have a texture of one name
            out[texture, light] = f"{plain}_light_{light}" if light else plain
        return out

    def files(self) -> dict[str, str]:
        looks = self.looks()
        lines, places, tiles = ["# Generated by scripts/ship_parts/part_model.py", f"mtllib {self.name}.mtl"], {}, {}
        for name, faces in self.meshes.items():
            lines.append(f"o {name}")
            for look in looks:
                mine = [f for f in faces if (f.texture, f.light) == look]
                lines += [f"usemtl {looks[look]}"] if mine else []
                for f in mine:
                    corner = []
                    for p, t in zip(f.corners, f.uv):
                        v, vt = " ".join(digits(x, 5) for x in rounded(p, 5)), " ".join(digits(x, 4) for x in rounded(t, 4))
                        for word, text, known in (("v", v, places), ("vt", vt, tiles)):
                            if text not in known:
                                known[text] = len(known) + 1
                                lines.append(f"{word} {text}")
                        corner.append(f"{places[v]}/{tiles[vt]}")
                    lines.append("f " + " ".join(corner))
        shine = lambda light: f"{light / 15:.4g}"
        library = "".join(f"newmtl {name}\nKa {' '.join([shine(light)] * 3)}\nKd 1 1 1\nmap_Kd {texture}\n" for (texture, light), name in looks.items())
        rows = ",\n ".join(f'"{key}": [\n  ' + ",\n  ".join(json.dumps(r) for r in rows) + "\n ]" if rows else f'"{key}": []' for key, rows in (("parts", self.parts), ("boxes", self.boxes), ("points", self.points)))
        things = f',\n "things": {json.dumps(self.things)}' if self.things else ""
        shown = f',\n "shown": {json.dumps(self.shown)}' if self.shown else ""
        return {f"{self.name}.obj": "\n".join(lines) + "\n", f"{self.name}.mtl": library, f"{self.name}.json": f'{{"foot": {json.dumps(self.foot)},\n {rows},\n "clear": {json.dumps(sorted(n for (t, _), n in looks.items() if t in self.clear))},\n "geared": {json.dumps(self.geared)}{shown}{things}}}\n'}

    def write(self, folder: Path) -> None:
        folder.mkdir(parents=True, exist_ok=True)
        for name, text in self.files().items():
            (folder / name).write_text(text)


def _places(face: Face) -> np.ndarray:
    """Points all over a face, its edges too, nowhere farther apart than `LOOK`."""
    out = []
    for i in range(1, len(face.corners) - 1):
        a, b, c = face.corners[[0, i, i + 1]]
        n = int(np.ceil(max(np.linalg.norm(b - a), np.linalg.norm(c - a), np.linalg.norm(c - b)) / LOOK - 1e-9))
        u, v = (k.ravel() / n for k in np.mgrid[:n + 1, :n + 1])
        inside = u + v <= 1 + 1e-9
        out.append(a + u[inside, None] * (b - a) + v[inside, None] * (c - a))
    return np.concatenate(out)


def _bare(faces: list[Face], spans: list[np.ndarray]) -> tuple[np.ndarray, bool] | None:
    """The place on a part's skin that stands farthest out of its boxes, if that is too far, and whether one could stand on it."""
    worst, found = 0.0, None
    for up in (True, False):
        mine = [f for f in faces if (_normal(f.corners)[1] > STEEP * np.linalg.norm(_normal(f.corners))) == up]
        if not mine:
            continue
        at = np.concatenate([_places(f) for f in mine])
        out = np.min([np.maximum(s.min(0) - at, at - s.max(0)).max(1) for s in spans], 0) - (FOOTING if up else SLACK)
        if out.max() > max(worst, 1e-6):
            worst, found = out.max(), (at[out.argmax()], up)
    return found


def _opaque(mesh: BlockMesh, clear: set[str]) -> list[np.ndarray]:
    """The solids of a mesh that hide what is behind them: all but those that carry a face of a clear material."""
    faces = [f for m in clear & set(mesh.materials()) for group in mesh.faces(m) for f in group]
    if not faces:
        return mesh.solids
    middle, way = np.array([f.mean(0) for f in faces]), np.array([_normal(f) for f in faces])
    way /= np.maximum(np.linalg.norm(way, axis=1), 1e-12)[:, None]
    out = []
    for solid in mesh.solids:
        inside, on = np.ones(len(faces), bool), np.zeros(len(faces), bool)
        for f in solid:
            n = _normal(f)
            if (long := np.linalg.norm(n)) > THIN:
                n = n / long * (np.sign(n @ (f[0] - solid.reshape(-1, 3).mean(0))) or 1.0)
                far = (middle - f[0]) @ n
                inside &= far < 1e-6
                on |= (np.abs(far) < 1e-6) & (way @ n > 1 - 1e-6)
        if not (inside & on).any():
            out.append(solid)
    return out


def _checked(nodes: Sequence[Node], root: str, travel: Travel) -> dict[str, Node]:
    """The nodes by name, if they hang together and every joint can move."""
    by = {n.name: n for n in nodes}
    if root not in by:
        raise KeyError(f"no node {root!r}")
    for n in nodes:
        seen, up = {n.name}, n.parent
        while up is not None:
            if up not in by:
                raise KeyError(f"{n.name} hangs on {up!r}, which does not exist")
            if up in seen:
                raise ValueError(f"{n.name} hangs on itself, by way of {n.parent}")
            seen.add(up)
            up = by[up].parent
        if not n.travel:
            continue
        if n.travel not in travel:
            raise KeyError(f"no way is given for {n.travel!r}, by which {n.name} moves")
        least, most = travel[n.travel]
        if not (np.isfinite([least, most]).all() and least <= most):
            raise ValueError(f"{n.name} cannot go from {least} to {most}")
        if n.slide is None and n.axis not in ("x", "y", "z"):
            raise ValueError(f"{n.name} moves, but says neither about what it turns nor where it slides")
        if n.slide is not None and not (np.isfinite(n.slide).all() and np.linalg.norm(n.slide) > 1e-9):
            raise ValueError(f"{n.name} slides nowhere: {n.slide}")
    return by


def _followers(geared: Mapping[str, tuple[str, float | Sequence[tuple[float, float]]]], joints: dict[str, Node], root: str) -> dict[str, list]:
    """Who follows whom, for the file: its slides are in blocks, whatever the length of a node's own `slide`."""
    long = {k: 1.0 if n.slide is None else float(np.linalg.norm(n.slide)) for k, n in joints.items()}
    out = {}
    for k, (leader, how) in geared.items():
        if strange := [j for j in (k, leader) if j not in joints]:
            raise KeyError(f"{k} cannot follow {leader}: {strange[0]!r} is no joint of {root}")
        seen, up = {k}, leader
        while up in geared:
            if up in seen:
                raise ValueError(f"{k} follows itself, by way of {leader}")
            seen.add(up)
            up = geared[up][0]
        corners = None if np.ndim(how) == 0 else np.array(how, float)
        if corners is None:
            if not np.isfinite(how):
                raise ValueError(f"{k} follows {leader} by {how}, which is no number")
            said = round(float(how) * long[k] / long[leader], 12)      # over many turns fewer digits add up, and a loop of 9 and 14 teeth would not close
        else:
            if corners.ndim != 2 or corners.shape[1] != 2 or len(corners) < 2 or not np.isfinite(corners).all() or (np.diff(corners[:, 0]) <= 0).any():
                raise ValueError(f"{k} follows {leader} by a list that is not at least two corners with rising values")
            if not corners[0, 0] <= 0 <= corners[-1, 0] or abs(np.interp(0.0, *corners.T)) > 1e-3:
                raise ValueError(f"{k} is not at rest while {leader} is")
            said = [_numbers(c) for c in corners * (long[leader], long[k])]
        out[_short(k, root)] = [_short(leader, root), said]
    return out


def _spans(shown: Mapping[str, tuple], joints: dict[str, Node], travel: Travel, root: str) -> dict[str, list]:
    """When what is there, for the file."""
    out = {}
    for k, (joint, *span) in shown.items():
        if joint not in joints:
            raise KeyError(f"{k} cannot be shown by {joint}: {joint!r} is no joint of {root}")
        n = joints[joint]
        least, most = travel[n.travel]
        if len(span) not in (1, 2) or not np.isfinite(span).all() or len(span) == 2 and not span[0] < span[1]:
            raise ValueError(f"{k} is shown by {joint} from a value on, or from a value to a higher one, not {tuple(span)}")
        if n.slide is None and most - least >= 360 or not least <= span[0] <= most or span[-1] > most:
            raise ValueError(f"{k} is shown by {joint} at {tuple(span)}, but that goes from {least:g} to {most:g}" + (", without end" if n.slide is None and most - least >= 360 else ""))
        out[_short(k, root)] = [_short(joint, root), *_numbers(np.array(span) * (1 if n.slide is None else np.linalg.norm(n.slide)))]
    return out


def _numbers(v: Sequence[float]) -> list[float]:
    return [rounded(float(x), 5) for x in v]


def _short(name: str, root: str) -> str:
    return re.sub("[^a-z0-9]+", "_", name.removeprefix(root).strip().lower()) or "base"


def part_model(name: str, nodes: Sequence[Node], root: str, meshes: Mapping[str, BlockMesh | Blocks], looks: Mapping[str, Look | Sheet], textures: Textures, travel: Travel,
               boxes: Mapping[str, Sequence[Span]] | None = None, points: Mapping[str, tuple[str, Sequence[float]]] | None = None, mirrored: bool = False, most: int = MOST_FACES,
               untouched: Collection[str] = (), geared: Mapping[str, tuple[str, float | Sequence[tuple[float, float]]]] | None = None,
               things: Mapping[str, BlockMesh | Blocks] | None = None, upright: Mapping[str, np.ndarray] | None = None,
               shown: Mapping[str, tuple[str, float] | tuple[str, float, float]] | None = None) -> PartModel:
    """The node `root` with everything on it as one model, its origin where that node stands.

    A mesh may also be a grid of placed blocks, which then looks as those blocks do in the game. Nodes that do not move are drawn as
    one with what carries them. The keys of `travel` give the widest a joint can go. `boxes` are for the nodes that move, or the root,
    in the axes of their own mesh; one that stands at an angle becomes the upright box round it. The drawn skin may stand out of them
    by `SLACK` at most, and by `FOOTING` where one can stand. Without any a part has one box round its mesh. What nobody ever touches,
    such as a high mast or a light, is named in `untouched`: it has no box, and the list says so. `geared` says of a joint which other
    one it follows, in the values of the nodes: times a number, or by corners (value there, value here). `shown` names a joint and the values
    from which on, and below which, a node is there with all it carries; such a node is a part of its own, also if it does not move. `points` give a node and a
    place on its mesh. `things` are what the parts carry for a time, each as a mesh that lies in the ship where the thing first appears,
    as `Sequence.loads` takes it. A model comes out as if its root were not mirrored, because a model that is its own mirror image serves both
    sides; `mirrored` keeps the mirror image. `upright` gives for a mesh that leans the turn that sets it square to its tiles."""
    if not re.fullmatch("[a-z0-9_]+", name):
        raise ValueError(f"the game takes no file called {name!r}: only small letters, digits and _")
    by = _checked(nodes, root, travel)
    mine: list[Node] = []
    for n in nodes:
        up: str | None = n.name
        while up is not None and up != root:
            up = by[up].parent
        if up == root:
            mine.append(n)
    world = world_matrices(list(nodes), {})
    turn = np.eye(3) if mirrored else np.linalg.inv(world[root][:3, :3])
    here = {n.name: np.block([[turn @ world[n.name][:3, :3], (turn @ (world[n.name][:3, 3] - world[root][:3, 3]))[:, None]], [np.zeros((1, 3)), 1]]) for n in mine}
    if absent := [k for k in shown or {} if k not in here or k == root]:
        raise KeyError(f"{root} carries all and is always there" if absent[0] == root else f"{absent[0]!r} is not on {root}")
    moves = {n.name for n in mine if n.name == root or n.travel or n.aim or n.name in (shown or {})}
    drawn, hiding, placed, known_clear = {}, {}, {}, {}

    def clear(block: str) -> bool:
        if block not in known_clear:
            known_clear[block] = textures.clear(block)
        return known_clear[block]

    loose = things or {}
    for k, m in [*((k, meshes[k]) for k in {n.mesh for n in mine if n.mesh}), *(((THING, k), m) for k, m in loose.items())]:
        if isinstance(m, Blocks):
            states = m.states()
            glass = {s for s in states.values() if clear(s)}
            drawn[k], placed[k] = m.mesh(exact=True, clear=glass), states
            hiding[k] = [s for s in drawn[k].solids if states[tuple(np.floor(s.reshape(-1, 3).mean(0)).astype(int).tolist())] not in glass]
        else:
            if inner := sorted({s for s in m.made if clear(s)}):
                raise ValueError(f"{k} was made of blocks, {inner[0]} among them, and has no faces behind it: hand over the grid of blocks itself")
            drawn[k], hiding[k] = m, _opaque(m, {s for s in m.materials() if (s in looks or ":" in s) and (look.clear if isinstance(look := looks.get(s) or Look(s), Sheet) else clear(look.block))})

    def carrier(n: Node | None) -> str | None:
        while n is not None and n.name not in moves:
            n = by[n.parent] if n.parent else None
        return n.name if n is not None else None

    def stiff() -> set[str]:
        """Links that point at a place on the very part they stand on: they never move against it."""
        return {n.name for n in mine if n.name in moves and n.name != root and n.name not in (shown or {}) and n.aim in here and carrier(by[n.aim]) == carrier(by[n.parent])}

    while still := stiff():   # one may stand on another
        moves -= still

    def on(n: Node, place: np.ndarray) -> np.ndarray:
        """Points on a node's mesh, seen from the hinge of the part it belongs to."""
        return np.asarray(place, float) @ here[n.name][:3, :3].T + here[n.name][:3, 3] - here[carrier(n)][:3, 3]

    stands = [on(n, np.asarray(s, float).reshape(-1, 3)) for n in mine if carrier(n) == root and n.mesh for s in drawn[n.mesh].solids]
    out, known = PartModel(name, _numbers((0, min(s[:, 2].min() for s in stands) if stands else 0, 0))), {}
    out.clear = {s.texture for b, yes in known_clear.items() if yes for s in textures.sides(b).values()} | {s.texture + "_joined" for b, yes in known_clear.items() if yes and b in JOINED for s in textures.sides(b).values()} | {s.texture for s in looks.values() if isinstance(s, Sheet) and s.clear}
    strange = [k for k in {**(boxes or {}), **{node: 0 for node, _ in (points or {}).values()}} if k not in here]
    if strange:
        raise KeyError(f"{', '.join(map(repr, strange))} is not on {root}")
    if odd := [k for k in untouched if k in (boxes or {}) or (k not in moves and (k not in here or not by[k].aim or carrier(by[k]) not in untouched))]:
        raise ValueError(f"{', '.join(map(repr, odd))} cannot be left untouched: it has boxes, or it is no part of its own")
    if still := [k for k in boxes or {} if k not in moves]:
        raise KeyError(f"{', '.join(map(repr, still))} does not move, so its boxes belong to what carries it")

    def kept(who: str, stem: str, faces: list[Face]) -> str:
        """The name under which these faces are in the file; the same faces are there once."""
        if len(faces) > most:
            raise ValueError(f"{who} needs {len(faces):,} faces, and a part may have {most:,}: leave out what is too fine to be seen, make it from larger pieces, or allow more for this model with `most`")
        same = tuple(sorted((f.texture, f.light, *sorted(map(tuple, rounded(np.hstack([f.corners, f.uv]), 4).tolist()))) for f in faces))
        if same not in known:
            known[same] = next(s for s in (stem, *(f"{stem}_{k}" for k in range(2, 999))) if s not in out.meshes)
            out.meshes[known[same]] = faces
        return known[same]

    for n in (n for n in mine if n.name in moves):
        faces: list[Face] = []
        solids: list[np.ndarray] = []
        opaque: list[np.ndarray] = []
        for m in (m for m in mine if carrier(m) == n.name and m.mesh):
            flip = np.linalg.det(here[m.name][:3, :3]) < 0
            for f in _tiled(drawn[m.mesh], looks, textures, here[m.name][:3, :3], (upright or {}).get(m.mesh, np.eye(3)), placed.get(m.mesh)):
                c = on(m, f.corners[:, np.argsort(GAME)])[:, GAME]
                faces.append(f._replace(corners=c[::-1] if flip else c, uv=f.uv[::-1] if flip else f.uv))
            solids += [on(m, s)[..., GAME] for s in drawn[m.mesh].solids]
            opaque += [on(m, s)[..., GAME] for s in hiding[m.mesh]]
        faces = _whole([f for f, gone in zip(faces, _unseen(faces, opaque)) if not gone]) if faces else []
        mesh = kept(n.name, _short(n.mesh or n.name, ""), faces)
        way = here[n.name][:3, :3]
        part = {"name": _short(n.name, root), "parent": _short(carrier(by[n.parent]), root) if n.name != root else None, "mesh": mesh, "faces": len(faces), "hinge": _numbers(here[n.name][:3, 3][list(GAME)])}
        if n.aim:
            if n.aim not in here:
                raise ValueError(f"{n.name} points at {n.aim}, which is not on {root}")
            about = way[:, "xyz".index(n.axis or "x")][list(GAME)]
            part["aim"] = {"part": _short(carrier(by[n.aim]), root), "at": _numbers(here[n.aim][:3, 3][list(GAME)]), "axis": _numbers(about / np.linalg.norm(about))}
        elif n.travel and n.name != root:
            axis = way @ np.array(n.slide, float) if n.slide is not None else way @ np.eye(3)["xyz".index(n.axis)] * np.sign(np.linalg.det(way))
            long = np.linalg.norm(axis)
            part |= {"axis": _numbers(axis[list(GAME)] / long), "turn" if n.slide is None else "slide": _numbers(np.array(travel[n.travel]) * (1 if n.slide is None else long))}
        out.parts.append(part)
        if n.name in untouched:
            part["touch"] = "none"
            continue
        spans = [on(n, np.stack(np.meshgrid(*np.transpose(np.array(b, float))), -1).reshape(-1, 3))[:, GAME] for b in (boxes or {}).get(n.name, ())] or ([np.concatenate([s.reshape(-1, 3) for s in solids])] if solids else [])
        if faces and not spans:
            raise ValueError(f"{n.name} is drawn, but its mesh has no solids: give it boxes, or name it in `untouched`")
        if faces and (bare := _bare(faces, spans)):
            raise ValueError(f"people would {'fall' if bare[1] else 'walk'} through {n.name}: its boxes leave out {_numbers(bare[0] + here[n.name][:3, 3][list(GAME)])}, in the game's axes")
        for s in spans:
            s = s + here[n.name][:3, 3][list(GAME)]
            out.boxes.append({"part": part["name"], "from": _numbers(s.min(0)), "to": _numbers(s.max(0))})
    if len(loose) > MOST_THINGS or any(not k.strip() or len(k) > LONGEST for k in loose):
        raise ValueError(f"a machine may carry {MOST_THINGS} things, each with a name of 1 to {LONGEST} letters")
    for k in loose:
        middle = np.concatenate([s.reshape(-1, 3) for s in drawn[THING, k].solids])
        middle = (middle.min(0) + middle.max(0)) / 2
        here_too = lambda p, middle=middle: ((np.asarray(p, float) - middle) @ turn.T)[..., GAME]
        flip = np.linalg.det(turn) < 0
        faces = []
        for f in _tiled(drawn[THING, k], looks, textures, turn, states=placed.get((THING, k))):
            c = here_too(f.corners[:, np.argsort(GAME)])
            faces.append(f._replace(corners=c[::-1] if flip else c, uv=f.uv[::-1] if flip else f.uv))
        faces = _whole([f for f, gone in zip(faces, _unseen(faces, [here_too(s) for s in hiding[THING, k]])) if not gone])
        out.things.append({"name": k, "mesh": kept(k, _short(k, ""), faces), "faces": len(faces), "at": _numbers((turn @ (middle - world[root][:3, 3]))[list(GAME)])})
    if len({p["name"] for p in out.parts}) < len(out.parts):
        raise ValueError(f"two parts of {root} get the same name in the file")
    out.geared = _followers(geared or {}, {n.name: n for n in mine if n.name in moves and n.travel and n.name != root}, root)
    out.shown = _spans(shown or {}, {n.name: n for n in mine if n.name in moves and n.travel and n.name != root}, travel, root)
    for label, (node, at) in (points or {}).items():
        n = by[node]
        out.points.append({"name": label, "part": _short(carrier(n), root), "at": _numbers((on(n, np.array(at, float)) + here[carrier(n)][:3, 3])[list(GAME)])})
    return out
