"""Draw placed blocks with the textures the game really uses.

Block ids are followed the way the game does it, from blockstate to model to texture, in the Minecraft and Create
jars that the mod's own build has downloaded and in this repository's resources. A block may carry a state, written as
in a command: `neutron:crystal_panel[lit=false]`. Without one it has the state of a newly placed block.

This repository is public and must not carry another game's pixels: use the Blender part only in a process that never
saves, as `scripts/preview_real_textures.py` does.
"""
from __future__ import annotations

from collections.abc import Iterable, Iterator
import io
import json
import os
from pathlib import Path
import tempfile
from typing import Any, NamedTuple
import zipfile

import building_blocks
import faction_blocks
from ship_parts.furniture import DWARVEN
from ship_parts.game_blocks import parse
from ship_parts.game_mesh import MeshFace, faces
from ship_parts.pictures import refuse_pointer

COMPOSITE = "neoforge:composite"
LINE = "neutron:line"  # thin lines join their neighbours; `lines` draws them
THIN = "neutron:thin_window"  # thin panes that join; `panes` draws them
PICTURE, RIMMED = "neutron:picture", "neutron:rimmed"
HEAT_GLASS = "neutron:heat_glass"  # panes with their bars; `heat_glass.elements` has their faces
POND = "neutron:still_water"  # `block_models` draws its surface
RESOURCES = Path(__file__).resolve().parents[2] / "common" / "src" / "main" / "resources"
SIDE = ("side", "all", "texture", "wall", "pane", "north", "front", "bars", "edge", "particle")
TOP = ("top", "up", "end", "all", "texture", "wall", "side", "edge", "pane", "particle")
# How strongly a block's own light shows. Ours go by material, with the inks of its tile that shine, and only in states that give light.
GLOW = {
    "amberglass": (0.3, "opq"),
    "blossom_lamp": (0.9, "lmns"),
    "bare_blue_light_band": (0.6, ""),
    "blue_light_band": (0.6, ""),
    "blue_light_band_half": (0.6, ""),
    "brass_lantern": (0.8, "opq"),
    "brass_window": (0.75, "opq"),
    "crystal_blade": (0.5, ""),
    "crystal_conduit": (0.5, ""),
    "crystal_conduit_half": (0.5, ""),
    "crystal_panel": (0.5, "abcde"),
    "crystal_spire": (0.5, ""),
    "crystal_window": (0.3, "uvmn"),
    "cut_crystal": (0.5, ""),
    "dark_iron_lamp": (0.8, "nopq"),
    "deep_lava": (0.9, ""),
    "dusk_window": (0.9, "wlg"),
    "ember_line": (0.3, "abc"),
    "ember_plate": (0.9, "st"),
    "ember_seam": (0.9, "st"),
    "forge_lava": (0.9, ""),
    "forge_lava_stream": (0.9, ""),
    "gallery_window": (0.9, "wlg"),
    "great_clock_face": (0.25, "abcde"),
    "hearth_window": (0.75, "opq"),
    "honeyglass": (0.35, "hijk"),
    "light_band": (0.9, ""),
    "light_band_half": (0.9, ""),
    "petal_glass": (0.3, "uvwx"),
    "petal_glass_vein": (0.3, "uvwx"),
    "rune_inlay": (0.3, "abcdefghi"),
    "rune_plate": (0.9, "z"),
    "wide_blue_light_band": (0.6, ""),
}
OTHER_GLOW = {f"minecraft:{k}": v for k, v in {
    "glowstone": 0.8, "sea_lantern": 0.8, "shroomlight": 0.8, "ochre_froglight": 0.8, "verdant_froglight": 0.8, "pearlescent_froglight": 0.8, "jack_o_lantern": 0.5, "beacon": 0.8,
    "lantern": 0.8, "soul_lantern": 0.6, "campfire": 0.6, "soul_campfire": 0.5, "end_rod": 0.8, "torch": 0.8, "soul_torch": 0.6, "crying_obsidian": 0.4, "magma_block": 0.35,
    "lava": 0.9, "wall_torch": 0.8, "soul_wall_torch": 0.6, "redstone_lamp": 0.8, "copper_bulb": 0.8, "waxed_copper_bulb": 0.8}.items()}
OTHER_GLOW |= {"create:experience_block": 0.8, "create:refined_radiance_casing": 0.5, "neutron:neutron_crystal_block": 0.6}
# Newly placed vanilla and Create blocks. The jars do not say, so these come from the running game; a property that is
# not here, and that changes the look, has to be given.
DEFAULTS = {"axis": "y", "facing": "north", "half": ("bottom", "lower"), "type": ("bottom", "single", "normal"), "shape": ("straight", "north_south"), "hinge": "left", "open": "false",
            "powered": "false", "lit": "false", "snowy": "false", "waterlogged": "false", "up": ("true", "false"), "part": "foot", "level": "0", "age": "0", "face": "wall"}
DEFAULTS |= dict.fromkeys(("north", "east", "south", "west"), ("none", "false"))
UNUSUAL: dict[str, dict[str, str]] = {f"minecraft:{k}": {"lit": "true"} for k in ("campfire", "soul_campfire", "redstone_torch", "redstone_wall_torch")} | {
    "minecraft:light": {"level": "15"}, "create:smart_chute": {"powered": "true"}} | {name: {key: values[0] for key, values in piece.states.items()} for name, piece in DWARVEN.items()}
# States the game has but its files do not name, because they do not change a model or because code draws the block.
_SIDEWAYS = {"north", "east", "south", "west"}
SHELF = {place: {"empty", "book", "crystal", "kept_book", "kept_crystal", "kept_other"} for place in ("first", "second")}
UNNAMED = {"_leaves": {"distance": set("1234567"), "persistent": {"true", "false"}}, ":chest": {"facing": _SIDEWAYS}, "_bed": {"facing": _SIDEWAYS, "part": {"head", "foot"}}, "_bunk_bed": {"occupied": {"true", "false"}},
           **dict.fromkeys((":dwarven_bench", ":keepsake", ":fae_bench", ":sea_chart", ":dwarven_stool"), {"waterlogged": {"true", "false"}}),
           ":fae_bookshelf": SHELF, ":fae_wall_case": SHELF | {"closed": {"true", "false"}},
           "_oak_hanging_sign": {"rotation": {str(k) for k in range(16)}},
           **dict.fromkeys(("_conduit_half", "_band_half"), {way: {"down", "up", "north", "south", "west", "east"} for way in ("face", "side")} | {"corner": {"true", "false"}})}   # the client draws it
MODELED = ("minecraft:lantern", "neutron:brass_lantern", "minecraft:chain")   # no flat texture fits their outline; they keep the painted colors
MODELED_ENDS = ("_bars", "_door", "_trapdoor", "_ladder", "_scaffolding")   # drawn as solid parts, so holes in the texture are not glass


Vec = tuple[float, float, float]
# Sides of a block in the game's axes (x east, y up, z south): outward direction, and which way a texture's right and
# down run across it when nothing is turned.
SIDES: dict[str, tuple[Vec, Vec, Vec]] = {
    "down": ((0, -1, 0), (1, 0, 0), (0, 0, -1)), "up": ((0, 1, 0), (1, 0, 0), (0, 0, 1)), "north": ((0, 0, -1), (-1, 0, 0), (0, -1, 0)),
    "south": ((0, 0, 1), (1, 0, 0), (0, -1, 0)), "west": ((-1, 0, 0), (0, 0, 1), (0, -1, 0)), "east": ((1, 0, 0), (0, 0, -1), (0, -1, 0)),
}


class Side(NamedTuple):
    """Texture on one side of a placed block. At point `p`, in blocks, it shows `u = right.p + offset[0]`, `v = down.p + offset[1]`."""

    texture: str
    right: Vec
    down: Vec
    offset: tuple[float, float] = (0.0, 0.0)


def _dot(a: Iterable[float], b: Iterable[float]) -> float:
    return sum(x * y for x, y in zip(a, b))


def _times(v: Vec, k: float) -> Vec:
    return tuple(k * c for c in v)


def _turned(v: Vec, x: int, y: int) -> Vec:
    """Direction after a blockstate's `x` and `y` turns: x takes up to north, y takes north to east."""
    for _ in range(x // 90):
        v = (v[0], v[2], -v[1])
    for _ in range(y // 90):
        v = (-v[2], v[1], v[0])
    return v


def any_way(block: str) -> str:
    """The name of a block without what its placement fills in, such as `facing=?`: enough for a material, which all its directions share."""
    plain, _, rest = block.partition("[")
    given = [p for p in rest.rstrip("]").split(",") if p and not p.endswith("=?")]
    return f"{plain}[{','.join(given)}]" if given else plain


class GameFiles:
    """Read-only view of the installed game: the jars, and this repository for our own blocks."""

    def __init__(self, jars: Iterable[Path] | None = None) -> None:
        """Without `jars` they are looked for; an empty list leaves only our own blocks."""
        self.jars = [zipfile.ZipFile(p) for p in (find_jars() if jars is None else jars)]

    def read(self, path: str) -> bytes:
        """Our own namespace comes from this repository and nowhere else, everything else from the jars."""
        if path.startswith("assets/neutron/"):
            return (RESOURCES / path).read_bytes()
        for jar in self.jars:
            try:
                return jar.read(path)
            except KeyError:
                pass
        raise FileNotFoundError(f"{path} is in none of the game jars")

    def picture(self, texture: str) -> bytes:
        """The PNG file of a texture."""
        space, name = _split(texture)
        path = f"assets/{space}/textures/{name}.png"
        try:
            data = self.read(path)
        except FileNotFoundError as e:
            raise FileNotFoundError(f"no picture for {texture}: {e}") from e
        refuse_pointer(texture, path, data)
        if not data.startswith(b"\x89PNG"):
            raise ValueError(f"the picture for {texture} is no PNG file: {path}")
        return data

    def _json(self, space: str, kind: str, name: str) -> dict[str, Any]:
        return json.loads(self.read(f"assets/{space}/{kind}/{name}.json"))

    def choices(self, block: str) -> dict[str, set[str]]:
        """Every property of a block with the values its files know."""
        space, name = _split(block)
        out: dict[str, set[str]] = {}
        for key, value in self._pairs(self._json(space, "blockstates", name)):
            out.setdefault(key, set()).add(value)
        for end, states in UNNAMED.items():
            if f"{space}:{name}".endswith(end):
                out |= states
        if space == "neutron" and (ours := building_blocks.find(name)):
            for key, value in building_blocks.default_state(*ours).items():
                out.setdefault(key, {value})
        return {k: v | {"true", "false"} if v & {"true", "false"} else v for k, v in out.items()}  # files name a switch only where it shows

    def resolve(self, block: str) -> tuple[str, dict[str, str]]:
        """Plain id and full state of a block such as `neutron:crystal_panel[lit=false]`, with defaults for what is not given."""
        plain, given = parse(block)
        space, name = _split(plain)
        plain = f"{space}:{name}"
        choices = self.choices(plain)
        ours = building_blocks.find(name) if space == "neutron" else None
        if ours:
            state = building_blocks.default_state(*ours)
        else:
            state = {}
            for key, values in choices.items():
                usual = UNUSUAL.get(plain, {}).get(key) or DEFAULTS.get(key, ())
                hit = next((v for v in ((usual,) if isinstance(usual, str) else usual) if v in values), None)
                if hit is not None or key in given:
                    state[key] = given.get(key, hit)
        for key, value in given.items():
            if value not in choices.get(key, ()):
                raise KeyError(f"{plain} has no state {key}={value}")
        return plain, state | given

    @staticmethod
    def _pairs(data: dict[str, Any]) -> Iterator[tuple[str, str]]:
        """Every property and value a blockstate file mentions."""
        for key in data.get("variants", {}):
            yield from (tuple(p.split("=", 1)) for p in key.split(",") if p)
        stack = [p["when"] for p in data.get("multipart", []) if "when" in p]
        while stack:
            for key, value in stack.pop().items():
                if key in ("OR", "AND"):
                    stack += value
                else:
                    yield from ((key, v) for v in str(value).lower().split("|"))

    def _entry(self, block: str, state: dict[str, str]) -> Any:
        """What the blockstate file shows for a state: the matching variant, or the first part that applies."""
        data = self._json(*_split(block)[:1], "blockstates", _split(block)[1])
        if "variants" in data:
            fits = [v for k, v in data["variants"].items() if all(state.get(a, b) == b for a, b in (p.split("=", 1) for p in k.split(",") if p))]
            if not fits:
                raise KeyError(f"{block} is never {state}")
            if len(fits) > 1 and len({self._skin(v) for v in fits}) > 1:
                raise KeyError(f"{block}: its look hangs on a state that has to be given, one of {list(data['variants'])[:6]}")
            return fits[0]

        def applies(when: dict[str, Any]) -> bool:
            if "OR" in when:
                return any(applies(w) for w in when["OR"])
            if "AND" in when:
                return all(applies(w) for w in when["AND"])
            return all(state.get(k) in str(v).lower().split("|") for k, v in when.items())

        parts = data["multipart"]
        return next((p for p in parts if applies(p.get("when", {}))), parts[0])["apply"]

    def faces(self, block: str) -> tuple[str, str]:
        """Texture ids of a block's side and top, as `namespace:block/name`."""
        plain, state = self.resolve(block)
        return self._skin(self._entry(plain, state))

    def key(self, block: str) -> str:
        """One name for a block in one state: the plain id for a newly placed one, else with what differs from that."""
        plain, state = self.resolve(block)
        _, usual = self.resolve(plain)
        extra = ",".join(f"{k}={v}" for k, v in sorted(state.items()) if usual.get(k) != v)
        return f"{plain}[{extra}]" if extra else plain

    def _model(self, name: str) -> tuple[dict[str, str], list[dict[str, Any]]]:
        """Textures and elements of a model with all its parents."""
        skin: dict[str, str] = {}
        elements: list[dict[str, Any]] = []
        seen: list[str] = []
        while name and not _split(name)[1].startswith("builtin/"):
            if name in seen:
                raise KeyError(f"models {' -> '.join([*seen[seen.index(name):], name])} are each other's parents")
            seen.append(name)
            space, path = _split(name)
            data = below(self._json(space, "models", path))
            skin = data.get("textures", {}) | skin
            if not elements and data.get("loader") == COMPOSITE:
                extra, elements = self._pieces(name, data)
                skin = extra | skin
            elements = elements or data.get("elements", [])
            name = data.get("parent", "")
        return skin, elements

    def _pieces(self, name: str, data: dict[str, Any]) -> tuple[dict[str, str], list[dict[str, Any]]]:
        """Textures and elements of a model of several pieces, each with textures of its own. Where two pieces have the same side of the same box, the first is
        taken: the client shows only one of them, as on the narrow side of lantern glass, and in a picture two faces in one place would flicker."""
        skin, elements, taken = {}, [], set()
        for piece, model in data["children"].items():
            own, boxes, parent = dict(model.get("textures", {})), model.get("elements", []), model.get("parent", "")
            if parent:
                above, more = self._model(parent)
                own, boxes = above | own, boxes or more
            skin |= {f"{piece}/{k}": f"#{piece}/{v[1:]}" if v.startswith("#") else v for k, v in own.items()}
            for e in boxes:
                place = (tuple(e["from"]), tuple(e["to"]), json.dumps(e.get("rotation"), sort_keys=True))
                sides = {side: f | {"texture": f"#{piece}/{f['texture'].removeprefix('#')}"} for side, f in e.get("faces", {}).items() if (place, side) not in taken}
                taken |= {(place, side) for side in sides}
                elements.append(e | {"faces": sides})
        return skin, elements

    def plate(self, name: str) -> tuple[int, str]:
        """Over how many blocks the picture of a model runs, and the sheet of its rim; 1 and nothing for most models."""
        space, path = _split(name)
        data = self._json(space, "models", path)
        rim = data["textures"]["rim"] if data.get("loader") == RIMMED else ""
        data = data["base"] if rim else data
        return data["blocks"] if data.get("loader") == PICTURE else 1, rim

    def mesh(self, name: str) -> list[MeshFace]:
        """Faces of a model that is a mesh, in game axes; empty for a model of boxes. A model takes the mesh of its parent."""
        space, path = _split(name)
        data = below(self._json(space, "models", path))
        kind = data.get("loader", "")
        if not kind and "elements" not in data and "parent" in data and not _split(data["parent"])[1].startswith("builtin/"):
            return self.mesh(data["parent"])
        pieces = data.get("children", {}).values() if kind == COMPOSITE else ()
        if kind in ("", LINE, THIN, POND, HEAT_GLASS) or pieces and not any("loader" in piece for piece in pieces):
            return []
        if kind != "neoforge:obj" or (more := {"transform", "visibility"} & data.keys()):
            raise ValueError(f"model {name}: {kind if kind != 'neoforge:obj' else ' and '.join(more)} is not drawn here")
        space, path = _split(data["model"])
        return faces(lambda file: self.read(f"assets/{file}"), f"{space}/{path}", data.get("mtl_override"), data.get("flip_v", False))

    def _skin(self, entry: Any) -> tuple[str, str]:
        skin, _ = self._model((entry[0] if isinstance(entry, list) else entry)["model"])

        def pick(keys: tuple[str, ...]) -> str:
            only = next(iter(skin.values())) if len(skin) == 1 else ""   # in a shape of the game, whose own names stand in its file, one picture is all there is to say
            ref = _texture(skin, next((skin[k] for k in keys if k in skin), only))
            if not ref:
                raise KeyError(f"no texture among {sorted(skin)}")
            return ref

        return pick(SIDE), pick(TOP)

    def patterns(self, block: str) -> list[str]:
        """Side textures of a block that the game draws in several patterns, as likely as each other, by position; one for any other block."""
        entry = self._entry(*self.resolve(block))
        return [self._skin(e)[0] for e in entry if entry[0].get("weight", 1) == e.get("weight", 1)] if isinstance(entry, list) else [self._skin(entry)[0]]

    def clear(self, block: str) -> bool:
        """Whether one can see through a block, even a little: then its pictures are not opaque everywhere."""
        from PIL import Image

        return any(Image.open(io.BytesIO(self.picture(t))).convert("RGBA").getchannel("A").getextrema()[0] < 255 for t in {s.texture for s in self.sides(block).values()})

    def sides(self, block: str) -> dict[str, Side]:
        """What each side of a placed block shows, turned as its state turns the model."""
        plain, state = self.resolve(block)
        entry = self._entry(plain, state)
        entry = entry[0] if isinstance(entry, list) else entry
        skin, elements = self._model(entry["model"])
        side, top = self._skin(entry)
        out = {}
        for name, (outward, right, down) in SIDES.items():
            shown = Side(top if name in ("up", "down") else side, right, down)
            area, element = max(((abs(_dot(right, e["to"]) - _dot(right, e["from"])) * abs(_dot(down, e["to"]) - _dot(down, e["from"])), e)
                                 for e in elements if name in e.get("faces", {}) and "rotation" not in e), key=lambda c: c[0], default=(0, {}))
            if area >= 128 and not plain.endswith(MODELED_ENDS):   # smaller parts say little about a whole side
                shown = _drawn(element, element["faces"][name], shown, shown_texture(skin, element["faces"][name]["texture"], entry["model"], name))
            if "slant" in skin and name == ("up" if "_shallow_slope" in entry["model"] else "south"):   # its texture runs evenly along this axis too
                shown = shown._replace(texture=_texture(skin, "#slant"))
            x, y = entry.get("x", 0), entry.get("y", 0)
            world = next(n for n, (o, _, _) in SIDES.items() if o == _turned(outward, x, y))
            if entry.get("uvlock"):
                out[world] = Side(shown.texture, *SIDES[world][1:])
            else:
                out[world] = shown._replace(right=_turned(shown.right, x, y), down=_turned(shown.down, x, y))
        return out


def below(data: dict[str, Any]) -> dict[str, Any]:
    """The plain model under a rim and under a picture that lies on it by place."""
    data = data["base"] if data.get("loader") == RIMMED else data
    return data.get("shape", {"parent": "minecraft:block/cube_all", "textures": data["textures"]}) if data.get("loader") == PICTURE else data


def _texture(skin: dict[str, str], ref: str) -> str:
    seen: list[str] = []
    while ref.startswith("#"):
        if ref in seen:
            raise KeyError(f"{' -> '.join([*seen[seen.index(ref):], ref])} goes in a circle")
        seen.append(ref)
        ref = skin.get(ref[1:], "")
    return ":".join(_split(ref)) if ref else ""


def shown_texture(skin: dict[str, str], ref: str, model: str, face: str) -> str:
    """The texture that a face of a model names. One that leads nowhere is an error, never another picture."""
    try:
        texture = _texture(skin, ref)
    except KeyError as e:
        raise KeyError(f"model {model}, {face} face: {e.args[0]}") from None
    if not texture:
        raise KeyError(f"model {model}, {face} face: {ref or 'no texture'} leads to no picture, it has {sorted(skin)}")
    return texture


def main_face(element: dict[str, Any], skin: dict[str, str], model: str) -> str:
    """The texture that stands for a whole box where one has to: its south face, else its top, else the first it has."""
    faces = element.get("faces", {})
    side = next((s for s in ("south", "up", *faces) if s in faces), None)
    if side is None:
        raise KeyError(f"model {model}: a box without a face")
    return shown_texture(skin, faces[side].get("texture", ""), model, side)


def _drawn(element: dict[str, Any], face: dict[str, Any], plain: Side, texture: str) -> Side:
    """A side as a model's own face draws it, with the face's turn, mirroring and place in the texture; never stretched."""
    middle = [(a + b) / 32 for a, b in zip(element["from"], element["to"])]
    right, down = plain.right, plain.down
    at = _dot(right, middle), _dot(down, middle)
    for _ in range(face.get("rotation", 0) // 90):   # clockwise
        right, down = down, _times(right, -1)
    if "uv" in face:
        u0, v0, u1, v1 = face["uv"]
        right, down, at = _times(right, 1 if u1 >= u0 else -1), _times(down, 1 if v1 >= v0 else -1), ((u0 + u1) / 32, (v0 + v1) / 32)
    return Side(texture, right, down, ((at[0] - _dot(right, middle)) % 1, (at[1] - _dot(down, middle)) % 1))


def _split(name: str) -> tuple[str, str]:
    space, _, path = name.rpartition(":")
    return space or "minecraft", path


def find_jars() -> list[Path]:
    """The Minecraft client and Create, from the Gradle cache that `just mod-build` fills."""
    versions = dict(line.split("=", 1) for line in (Path(__file__).resolve().parents[2] / "mod" / "gradle.properties").read_text(encoding="utf-8").splitlines() if "=" in line and not line.startswith("#"))
    caches = Path(os.environ.get("GRADLE_USER_HOME") or Path.home() / ".gradle") / "caches"
    mc, create = versions["minecraft_version"].strip(), versions["create_version"].strip()
    client = caches / "neoformruntime" / "artifacts" / f"minecraft_{mc}_client.jar"
    found = [client] if client.is_file() else []
    found += sorted((caches / "modules-2" / "files-2.1" / "com.simibubi.create" / f"create-{mc}").glob(f"{create}/*/create-{mc}-{create}-slim.jar"))[:1]
    if len(found) < 2:
        raise FileNotFoundError(f"Minecraft {mc} and Create {create} are not under {caches}; run `just mod-build` once")
    return found


def game_is_here() -> bool:
    """Whether the files of the game are on this machine; where they are not, as in the online run, tests that need them are skipped."""
    try:
        return bool(find_jars())
    except FileNotFoundError:
        return False


# --- Blender -----------------------------------------------------------------------------------------


def load_tile(files: GameFiles, textures: list[str], inks: str = "") -> tuple[Any, Any | None]:
    """Image of a texture in its own size, or of several side by side, and the part drawn in `inks` if they are tiles of ours.

    Only the first frame of an animated texture is used.
    """
    import bpy
    import numpy as np

    def pixels(texture: str) -> Any:
        with tempfile.TemporaryDirectory() as td:
            file = Path(td) / "tile.png"
            file.write_bytes(files.picture(texture))
            source = bpy.data.images.load(str(file))
            w, h = source.size
            if not (w and h):
                raise ValueError(f"the picture for {texture} cannot be read, though it is a PNG file")
            px = np.array(source.pixels[:], dtype=np.float32).reshape(h, w, 4)[h - w:]
            bpy.data.images.remove(source)
        return px

    def image(label: str, data: Any) -> Any:
        im = bpy.data.images.new(label, data.shape[1], data.shape[0], alpha=True)
        im.alpha_mode = "CHANNEL_PACKED"
        im.pixels.foreach_set(data.ravel())
        im.update()
        return im

    drawings = [pixels(t) for t in textures]
    if len({d.shape for d in drawings}) > 1:
        raise ValueError(f"patterns of one block have pixels of different size: {', '.join(f'{t} {d.shape[1]}' for t, d in zip(textures, drawings))}")
    px = np.concatenate(drawings, 1)
    glow = None
    if inks:
        drawn = [faction_blocks.shipped_tiles()[_split(t)[1].removeprefix("block/")].rows for t in textures]
        lit = np.concatenate([np.array([[k in inks for k in row] for row in reversed(rows)], dtype=np.float32) for rows in drawn], 1)[..., None]
        glow = image(f"{textures[0]} glow", px * np.concatenate([lit, lit, lit, np.ones_like(lit)], -1))
    return image(textures[0], px), glow


def real_material(files: GameFiles, block: str) -> Any:
    """The ships' clean matte response around a block's real side and top, one texture per whole block of object space."""
    import bpy
    sides = files.sides(block)
    m = bpy.data.materials.new(files.key(block))
    m.use_nodes = True
    nt = m.node_tree
    link = nt.links.new
    bsdf = nt.nodes["Principled BSDF"]
    for key, value in (("Metallic", 0.0), ("Roughness", 0.86), ("Specular IOR Level", 0.14)):
        bsdf.inputs[key].default_value = value
    uv, facing = _uv(nt, sides)
    entry = files._entry(*files.resolve(block))
    blocks, _ = files.plate((entry[0] if isinstance(entry, list) else entry)["model"])
    if blocks > 1:   # its picture runs over so many blocks each way
        node = nt.nodes.new("ShaderNodeVectorMath")
        node.operation = "SCALE"
        link(uv, node.inputs[0])
        node.inputs["Scale"].default_value = 1 / blocks
        uv = node.outputs["Vector"]

    def sample(images: dict[str, Any]) -> list[Any]:
        """Color and alpha of the texture on the side being drawn."""
        color = alpha = None
        for texture, im in images.items():
            tex = nt.nodes.new("ShaderNodeTexImage")
            tex.image, tex.interpolation = im, "Closest"
            link(_one_of(nt, uv, len(patterns)) if texture == patterns[0] and len(patterns) > 1 else uv, tex.inputs["Vector"])
            here = facing[texture]
            color = _mix(nt, here, color, tex.outputs["Color"]) if color else tex.outputs["Color"]
            alpha = _mix(nt, here, alpha, tex.outputs["Alpha"]) if alpha else tex.outputs["Alpha"]
        return [color, alpha]

    strength, inks = glow_of(files, block)
    patterns = files.patterns(block)
    tiles = {texture: load_tile(files, patterns if texture == patterns[0] else [texture], inks) for texture in facing}
    images = {texture: im for texture, (im, _) in tiles.items()}
    modeled = files.resolve(block)[0].endswith(MODELED_ENDS) and "glass" not in block
    see_through = not modeled and any(_pixels(im)[:, 3].min() < 0.99 for im in images.values())
    if modeled:  # their holes take the metal's own color
        for im in images.values():
            _fill_holes(im)
    color, alpha = sample(images)
    link(color, bsdf.inputs["Base Color"])
    if see_through:
        link(alpha, bsdf.inputs["Alpha"])
    if strength:
        link(sample({texture: glow or im for texture, (im, glow) in tiles.items()})[0], bsdf.inputs["Emission Color"])
        bsdf.inputs["Emission Strength"].default_value = strength
    m.diffuse_color = (*_mean(_pixels(images[sides["south"].texture])), 1.0)
    return m


def _uv(nt: Any, sides: dict[str, Side]) -> tuple[Any, dict[str, Any]]:
    """Texture coordinate of the side a surface faces, in object space where one unit is a block, and for each texture where it shows."""
    new, link = nt.nodes.new, nt.links.new

    def math(operation: str, a: Any, b: Any = 0.0) -> Any:
        node = new("ShaderNodeMath")
        node.operation = operation
        for socket, value in zip(node.inputs, (a, b)):
            if isinstance(value, (int, float)):
                socket.default_value = value
            else:
                link(value, socket)
        return node.outputs[0]

    def vector(operation: str, a: Any, b: Any) -> Any:
        node = new("ShaderNodeVectorMath")
        node.operation = operation
        for socket, value in ((node.inputs[0], a), (node.inputs["Scale" if operation == "SCALE" else 1], b)):
            if isinstance(value, tuple):
                socket.default_value = value
            else:
                link(value, socket)
        return node.outputs["Value" if operation == "DOT_PRODUCT" else "Vector"]

    coord, normal = new("ShaderNodeTexCoord"), new("ShaderNodeSeparateXYZ")
    link(coord.outputs["Normal"], normal.inputs["Vector"])
    x, y, z = normal.outputs
    level = math("GREATER_THAN", math("ABSOLUTE", z), 0.7)
    upright = math("SUBTRACT", 1.0, level)
    along_x = math("MULTIPLY", upright, math("GREATER_THAN", math("ABSOLUTE", x), math("ABSOLUTE", y)))
    along_y = math("SUBTRACT", upright, along_x)
    here = {}
    for ahead, behind, axis, value in (("up", "down", level, z), ("east", "west", along_x, x), ("north", "south", along_y, y)):
        here[ahead] = math("MULTIPLY", axis, math("GREATER_THAN", value, 0.0))
        here[behind] = math("SUBTRACT", axis, here[ahead])

    blender = lambda v: (float(v[0]), float(-v[2]), float(v[1]))   # y runs north and z up; images are read from the bottom
    rows: list[Any] = [None, None, None]
    shows: dict[str, Any] = {}
    for name, side in sides.items():
        values = blender(side.right), blender(_times(side.down, -1)), (float(side.offset[0]), float(-side.offset[1]), 0.0)
        for i, value in enumerate(values):
            part = vector("SCALE", value, here[name])
            rows[i] = vector("ADD", rows[i], part) if rows[i] else part
        shows[side.texture] = math("ADD", shows[side.texture], here[name]) if side.texture in shows else here[name]
    point = new("ShaderNodeCombineXYZ")
    for socket, row in zip(point.inputs, rows[:2]):
        link(vector("DOT_PRODUCT", coord.outputs["Object"], row), socket)
    return vector("ADD", point.outputs[0], rows[2]), shows


def _one_of(nt: Any, uv: Any, count: int) -> Any:
    """The coordinate moved into one of `count` tiles that lie side by side in an image; every block of object space draws its own."""
    new, link = nt.nodes.new, nt.links.new

    def vector(operation: str, *inputs: Any) -> Any:
        node = new("ShaderNodeVectorMath")
        node.operation = operation
        for socket, value in zip(node.inputs, inputs):
            if isinstance(value, tuple):
                socket.default_value = value
            else:
                link(value, socket)
        return node.outputs["Vector"]

    coord, noise = new("ShaderNodeTexCoord"), new("ShaderNodeTexWhiteNoise")
    link(vector("FLOOR", vector("MULTIPLY_ADD", coord.outputs["Normal"], (-0.25,) * 3, coord.outputs["Object"])), noise.inputs["Vector"])
    pick = vector("FLOOR", vector("MULTIPLY", noise.outputs["Value"], (count, 0.0, 0.0)))
    return vector("MULTIPLY", vector("ADD", vector("FRACTION", uv), pick), (1 / count, 1.0, 1.0))


def glow_of(files: GameFiles, block: str) -> tuple[float, str]:
    """Strength of a block's own light in its state, 0 if it gives none, and the inks that shine if it is ours."""
    plain, state = files.resolve(block)
    space, name = _split(plain)
    ours = building_blocks.find(name) if space == "neutron" else None
    if not ours:
        return 0.0 if state.get("lit") == "false" else OTHER_GLOW.get(plain, 0.0), ""
    m = ours[0]
    level = next(v for k, v in building_blocks.lights(m).items() if not k or state.get(k.split("=")[0]) == k.split("=")[1])
    return GLOW[m.id] if level else (0.0, "")


def _mix(nt: Any, factor: Any, a: Any, b: Any) -> Any:
    mix = nt.nodes.new("ShaderNodeMix")
    mix.data_type = "RGBA"
    nt.links.new(factor, mix.inputs["Factor"])
    for name, value in (("A", a), ("B", b)):
        nt.links.new(value, next(s for s in mix.inputs if s.name == name and s.type == "RGBA"))
    return next(s for s in mix.outputs if s.type == "RGBA")


def _pixels(im: Any) -> Any:
    import numpy as np
    return np.array(im.pixels[:], dtype=np.float32).reshape(-1, 4)


def _mean(px: Any) -> list[float]:
    seen = px[px[:, 3] > 0.5]
    return seen[:, :3].mean(0).tolist() if len(seen) else [0.5] * 3


def _fill_holes(im: Any) -> None:
    px = _pixels(im)
    holes = px[:, 3] < 0.5
    if holes.any():
        px[holes, :3] = _mean(px)
        px[:, 3] = 1.0
        im.pixels.foreach_set(px.ravel())
        im.update()
