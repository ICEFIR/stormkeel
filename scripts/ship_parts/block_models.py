"""The faces the game itself would draw for placed blocks: every element of every model, with its texture and turn.

`block_grid` draws an outline of its own for the few shapes a ship needs. A house is full of small things, so here each
state goes from blockstate to model to texture as in the game. Chests, signs and beds are drawn by game code and have
no model; `BOXES` lends them plain boxes. No Blender in here, so tests can ask what is solid.
"""
from __future__ import annotations

from collections.abc import Iterator
from functools import cache
import io
from typing import Any, NamedTuple

import numpy as np
from PIL import Image

import heat_glass
from ship_parts import plated
from ship_parts.dwarven_kit import noise
from ship_parts.game_textures import SIDES, THIN, GameFiles, _split, _turned, shown_texture
from ship_parts.panes import STEP, pane_faces

Cell = tuple[int, int, int]
AWAY = {"down": (0, 0, -1), "up": (0, 0, 1), "north": (0, 1, 0), "south": (0, -1, 0), "west": (-1, 0, 0), "east": (1, 0, 0)}
P = 1 / 16
# Drawn by game code: boxes in sixteenths (from, to) as the block faces south, and a block texture that comes near.
BOXES: dict[str, list[tuple[tuple[float, float, float], tuple[float, float, float], str]]] = {
    "bed": [((0, 3, 0), (16, 9, 16), "{color}_wool"), ((0, 0, 0), (16, 3, 16), "dark_oak_planks")],
    "chest": [((1, 0, 1), (15, 14, 15), "spruce_planks"), ((7, 7, 15), (9, 11, 16), "iron_block")],
    "wall_sign": [((0, 4.5, 14), (16, 12.5, 16), "{wood}_planks")],
    "hanging_sign": [((1, 0, 7), (15, 10, 9), "stripped_{wood}_log"), ((3, 10, 7.5), (4, 16, 8.5), "chain_grey"), ((12, 10, 7.5), (13, 16, 8.5), "chain_grey")],
}
PAINT = {"chain_grey": (60, 62, 70)}


class Face(NamedTuple):
    corners: np.ndarray      # 4 x 3 in the cell, counter-clockwise from outside; x east, y north, z up
    uv: np.ndarray           # 4 x 2, v upwards
    texture: str
    tint: str                # what colours a grey texture: "leaves", "grass", "water" or nothing
    cull: str                # hidden when a full block stands on this side
    shade: bool


def _corners(lo: np.ndarray, hi: np.ndarray, side: str) -> np.ndarray:
    """Corners of one side of a box in game axes: top left, bottom left, bottom right, top right as seen from outside."""
    out, right, down = (np.array(v, float) for v in SIDES[side])
    pick = lambda v: np.where(v > 0, hi, np.where(v < 0, lo, 0.0))
    base = np.where(out > 0, hi, np.where(out < 0, lo, 0.0))
    return np.array([base + pick(-right) + pick(-down), base + pick(-right) + pick(down), base + pick(right) + pick(down), base + pick(right) + pick(-down)])


def _flat(p: np.ndarray, side: str) -> np.ndarray:
    """Texture coordinate, right and down in blocks, of points on a side that carries no uv of its own."""
    _, right, down = (np.array(v, float) for v in SIDES[side])
    return np.stack([p @ right + (right.sum() < 0), p @ down + (down.sum() < 0)], 1)


def _tilt(p: np.ndarray, r: dict[str, Any]) -> np.ndarray:
    k = "xyz".index(r["axis"])
    i, j = (k + 1) % 3, (k + 2) % 3
    a = np.radians(r["angle"])
    q = p - np.array(r["origin"]) * P
    out = q.copy()
    out[:, i], out[:, j] = q[:, i] * np.cos(a) - q[:, j] * np.sin(a), q[:, i] * np.sin(a) + q[:, j] * np.cos(a)
    if r.get("rescale"):
        out[:, [i, j]] /= np.cos(a)
    return out + np.array(r["origin"]) * P


class Models:
    def __init__(self, files: GameFiles) -> None:
        self.files = files
        self.faces = cache(self._faces)
        self.full = cache(self._full)
        self.thin = cache(self._thin)
        self.plate = cache(self._plate)

    def _entries(self, state: str) -> list[list[dict[str, Any]]]:
        """Models a state shows; each is a list of equal choices the game picks from by position."""
        plain, s = self.files.resolve(state)
        space, name = _split(plain)
        data = self.files._json(space, "blockstates", name)
        many = lambda e: e if isinstance(e, list) else [e]
        if "variants" in data:
            return [many(self.files._entry(plain, s))]

        def applies(when: dict[str, Any]) -> bool:
            if "OR" in when:
                return any(map(applies, when["OR"]))
            if "AND" in when:
                return all(map(applies, when["AND"]))
            return all(s.get(k, "false") in str(v).lower().split("|") for k, v in when.items())

        return [many(p["apply"]) for p in data["multipart"] if applies(p.get("when", {}))]

    def _thin(self, plain: str) -> str:
        """The model of a thin pane that the client puts together from its neighbours, or nothing for any other block."""
        space, name = _split(plain)
        if not name.endswith("_pane"):
            return ""
        model = self._entries(plain)[0][0]["model"]
        return model if self.files._json(space, "models", _split(model)[1]).get("loader") == THIN else ""

    def _plate(self, state: str) -> tuple[int, str, tuple[plated.Side, ...]]:
        """Over how many blocks the picture of a state runs, the sheet of its rim if it has one, and its sides in the game's axes."""
        plain, _, _ = state.partition("[")
        if self.thin(plain) or _split(plain)[1] in ("water", "lava", "deep_lava", "still_water") or not (entries := self._entries(state)):
            return 1, "", ()
        blocks, rim = self.files.plate(entries[0][0]["model"])
        return blocks, rim, tuple(plated.side(_game(f.corners)) for f in self.faces(state)) if blocks > 1 or rim else ()

    def _plated(self, cell: Cell, states: dict[Cell, str], shown: list[Face]) -> list[Face]:
        """The faces of a block with its part of a wide picture, each followed by the rim that lies on it."""
        blocks, rim, sides = self.plate(states[cell])
        x, y, z = cell

        def near(step: tuple[int, int, int]) -> tuple[plated.Side, ...] | None:
            other = states.get((x + step[0], y - step[2], z + step[1]))
            found = self.plate(other) if other else (1, "", ())
            return found[2] if found[1] == rim else None

        out = []
        for f, s, tiles in zip(shown, sides, plated.rims(sides, near) if rim else [[] for _ in shown]):
            game = _game(f.corners)
            out.append(f._replace(uv=_up(plated.by_place(s, game, (x, z, -y), blocks))) if blocks > 1 else f)
            for k, tile in enumerate(tiles):
                uv = (np.array([plated.flat(s.face, c) for c in game]) + (tile % 16, tile // 16)) / 16
                away = _blender(game + 0.004 * (k + 1) * np.array(s.normal))   # two in one plane would flicker
                out.append(f._replace(corners=away, uv=_up(uv), texture=":".join(_split(rim))))
        return out

    def pane(self, state: str, above: str = "", below: str = "") -> list[Face]:
        """Faces of such a pane between the blocks `above` and `below` it."""
        plain, _ = self.files.resolve(state)
        model = self.thin(plain)
        skin, _ = self.files._model(model)

        def arms(other: str) -> list[str] | None:
            name, s = self.files.resolve(other) if other else ("", {})
            return [a for a in STEP if s.get(a) == "true"] if name == plain else None

        out = []
        for corners, side, narrow in pane_faces(arms(state) or [], arms(above), arms(below)):
            game = np.stack([corners[:, 0], corners[:, 2], 1 - corners[:, 1]], 1)
            out.append(Face(corners, _up(_flat(game, side)), shown_texture(skin, "#edge" if narrow else "#pane", model, side), "", "", True))
        return out

    def _faces(self, state: str, pick: int = 0) -> list[Face]:
        plain, _, rest = state.partition("[")
        space, name = _split(plain)
        boxes = next((k for k in BOXES if name.endswith("_" + k) or name == k), "") if space == "minecraft" else ""   # our own beds and chests have models
        if name.endswith("_wall_hanging_sign") or boxes:
            return self._boxed(name, boxes, dict(p.split("=") for p in rest.rstrip("]").split(",")) if rest else {})
        if name in ("water", "lava", "deep_lava"):
            tex = "neutron:block/deep_lava_pool_0_0" if name == "deep_lava" else f"minecraft:block/{name}_still"
            c = _corners(np.zeros(3), np.array([1, 14 * P, 1]), "up")
            return [Face(_blender(c), _up(_flat(c, "up")), tex, "water" if name == "water" else "", "", True)]
        if name == "still_water":
            tex = f"neutron:block/still_water_{self.files.resolve(state)[1]['look']}"
            c = _corners(np.zeros(3), np.array([1, 14 * P, 1]), "up")
            return [Face(_blender(c), _up(_flat(c, "up")), tex, "", "", True)]
        if self.thin(plain):
            return self.pane(state)
        out = []
        if name == "fluid_pipe":   # the mod joins one pipe to the next in code
            for side in SIDES:
                if f"{side}=true" in rest:
                    skin, elements = self.files._model(f"create:block/fluid_pipe/connection/{side}")
                    for el in elements:
                        out += self._element(el, {}, skin, name)
        for choices in self._entries(state):
            e = choices[pick % len(choices)]
            skin, elements = self.files._model(e["model"])
            if name in ("heat_glass", "kindled_heat_glass"):   # by its state, in code of the game
                s = self.files.resolve(state)[1]
                e, elements = {"model": e["model"], "y": 90 * (s["axis"] == "x")}, heat_glass.elements(s, name.startswith("kindled"))
            for el in elements:
                out += self._element(el, e, skin, name)
            turn = _turn(e)
            for part, corners, uv in self.files.mesh(e["model"]):
                out.append(Face(_blender((np.array(corners) - 0.5) @ turn + 0.5), _up(np.array(uv)), shown_texture(skin, part, e["model"], "mesh"), "", "", True))
        return out

    def _element(self, el: dict[str, Any], e: dict[str, Any], skin: dict[str, str], name: str) -> Iterator[Face]:
        lo, hi = np.array(el["from"], float) * P, np.array(el["to"], float) * P
        x, y = e.get("x", 0), e.get("y", 0)
        turn = _turn(e)
        world = {side: next(n for n, (o, _, _) in SIDES.items() if o == _turned(out, x, y)) for side, (out, _, _) in SIDES.items()}
        flat = {"xyz"[i] for i in range(3) if lo[i] == hi[i]}
        for side, f in el.get("faces", {}).items():
            twin = {"north": ("z", "south"), "west": ("x", "east"), "down": ("y", "up")}.get(side)
            if twin and twin[0] in flat and twin[1] in el["faces"]:
                continue   # a leaf without thickness: its two faces lie in one plane and would shade each other black
            c = _corners(lo, hi, side)
            if "uv" in f:
                u0, v0, u1, v1 = (k * P for k in f["uv"])
                uv = np.array([(u0, v0), (u0, v1), (u1, v1), (u1, v0)])
                uv = np.roll(uv, -(f.get("rotation", 0) // 90) % 4, 0) if f.get("rotation") else uv
            else:
                uv = _flat(c, side)
                uv = np.roll(uv, -(f.get("rotation", 0) // 90) % 4, 0)
            if "rotation" in el:
                c = _tilt(c, el["rotation"])
            c = (c - 0.5) @ turn + 0.5
            if e.get("uvlock"):
                uv = _flat(c, world[side])
            tex = shown_texture(skin, f["texture"], e.get("model", name), side)
            if tex.endswith("_overlay"):   # lies on another face; two in one plane would flicker
                c = c + 0.004 * np.array(SIDES[world[side]][0], float)
            tint = "" if "tintindex" not in f else "grass" if name in ("grass_block", "short_grass", "fern", "tall_grass", "large_fern") else "leaves"
            yield Face(_blender(c), _up(uv), tex, tint, world[f["cullface"]] if f.get("cullface") in world else "", el.get("shade", True))

    def _boxed(self, name: str, kind: str, s: dict[str, str]) -> list[Face]:
        kind = kind or "hanging_sign"
        first = name.removesuffix("_wall_hanging_sign").removesuffix("_hanging_sign").removesuffix("_wall_sign").removesuffix("_bed")
        spin = {"south": 0, "west": 90, "north": 180, "east": 270}[s.get("facing", "south")]
        turn = np.array([_turned(v, 0, spin) for v in ((1, 0, 0), (0, 1, 0), (0, 0, 1))], float)
        out = []
        for lo, hi, tex in BOXES[kind]:
            tex = tex.format(color=first, wood=first)
            if kind == "bed" and s.get("part") == "head" and "wool" in tex:
                tex = "white_wool"
            for side in SIDES:
                c = _corners(np.array(lo, float) * P, np.array(hi, float) * P, side)
                out.append(Face(_blender((c - 0.5) @ turn + 0.5), _up(_flat(c, side)), f"minecraft:block/{tex}", "", "", True))
        return out

    def _full(self, state: str) -> bool:
        """Whether a block hides everything behind it: a whole cube without a hole."""
        name = _split(state.partition("[")[0])[1]
        if name in ("water", "lava", "deep_lava", "still_water") or "leaves" in name or "glass" in name:
            return False
        sides = set()
        for f in self.faces(state):
            if f.cull and np.ptp(f.corners, 0).round(6).tolist().count(1.0) == 2 and self.solid(f.texture):
                sides.add(f.cull)
        return len(sides) == 6

    def pixels(self, texture: str) -> np.ndarray:
        """First frame of a texture, RGBA 0..255, top row first."""
        short = _split(texture)[1].removeprefix("block/")
        if short in PAINT:
            return np.full((16, 16, 4), (*PAINT[short], 255), np.uint8)
        im = Image.open(io.BytesIO(self.files.picture(texture))).convert("RGBA")
        return np.asarray(im.crop((0, 0, im.width, im.width)))

    @cache
    def solid(self, texture: str) -> bool:
        return bool(self.pixels(texture)[..., 3].min() > 250)

    def draw(self, states: dict[Cell, str]) -> dict[tuple[str, str, str], tuple[np.ndarray, np.ndarray]]:
        """Visible quads of a build, by texture, tint and plain block id: corners (N, 4, 3) and uv (N, 4, 2)."""
        quads: dict[tuple[str, str, str], tuple[list, list]] = {}
        full = {c for c, s in states.items() if self.full(s)}
        for cell, state in states.items():
            x, y, z = cell
            if (x + 1, y, z) in full and (x - 1, y, z) in full and (x, y + 1, z) in full and (x, y - 1, z) in full and (x, y, z + 1) in full and (x, y, z - 1) in full:
                continue   # buried
            plain = state.partition("[")[0]
            shown = self.pane(state, states.get((x, y, z + 1), ""), states.get((x, y, z - 1), "")) if self.thin(plain) else self.faces(state, int(noise(*cell, 7) * 97))
            if self.plate(state)[2]:
                shown = self._plated(cell, states, shown)
            for f in shown:
                if f.cull:
                    d = AWAY[f.cull]
                    n = states.get((cell[0] + d[0], cell[1] + d[1], cell[2] + d[2]))
                    if n and ((cell[0] + d[0], cell[1] + d[1], cell[2] + d[2]) in full or n == state and ("glass" in plain or "water" in plain)):
                        continue
                elif plain.endswith(":water") and states.get((cell[0], cell[1], cell[2] + 1), "").startswith(plain):
                    continue
                at, uv = quads.setdefault((f.texture, f.tint, plain), ([], []))
                at.append(f.corners + cell)
                uv.append(f.uv)
        return {k: (np.array(a), np.array(b)) for k, (a, b) in quads.items()}


def _turn(e: dict[str, Any]) -> np.ndarray:
    return np.array([_turned(v, e.get("x", 0), e.get("y", 0)) for v in ((1, 0, 0), (0, 1, 0), (0, 0, 1))], float)


def _blender(c: np.ndarray) -> np.ndarray:
    return np.stack([c[:, 0], 1 - c[:, 2], c[:, 1]], 1)


def _game(c: np.ndarray) -> np.ndarray:
    """The way back from `_blender`."""
    return np.stack([c[:, 0], c[:, 2], 1 - c[:, 1]], 1)


def _up(uv: np.ndarray) -> np.ndarray:
    return np.stack([uv[:, 0], 1 - uv[:, 1]], 1)
