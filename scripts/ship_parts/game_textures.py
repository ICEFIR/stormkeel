"""Draw placed blocks with the textures the game really uses.

Block ids are followed the way the game does it, from blockstate to model to texture, in the Minecraft and Create
jars that the mod's own build has downloaded and in this repository's resources. A block may carry a state, written as
in a command: `neutron:crystal_panel[lit=false]`. Without one it has the state of a newly placed block.

Foreign textures live in memory only. They are never packed, and a save hook strips them from any .blend, where a flat
color takes their place; this repository is public and must not carry another game's pixels.

    mats = make_koldrun_palette()
    use_real_textures(KINDS, mats)      # before any `Blocks.mesh()`; then build and show as always
"""
from __future__ import annotations

from collections.abc import Iterable, Iterator, MutableMapping
import json
import os
from pathlib import Path
import tempfile
from typing import Any
import zipfile

import building_blocks
import faction_blocks

RESOURCES = Path(__file__).resolve().parents[2] / "mod" / "src" / "main" / "resources"
SIDE = ("side", "all", "texture", "wall", "pane", "north", "front", "bars", "edge", "particle")
TOP = ("top", "up", "end", "all", "texture", "wall", "side", "edge", "pane", "particle")
# How strongly a block's own light shows. Ours go by material, and only in states that give light.
GLOW = {"hearth_window": 0.75, "blossom_lamp": 0.9, "crystal_panel": 0.5, "honeyglass": 0.35, "petal_glass": 0.3, "ember_plate": 0.9}
OTHER_GLOW = {f"minecraft:{k}": v for k, v in {
    "glowstone": 0.8, "sea_lantern": 0.8, "shroomlight": 0.8, "ochre_froglight": 0.8, "verdant_froglight": 0.8, "pearlescent_froglight": 0.8, "jack_o_lantern": 0.5, "beacon": 0.8,
    "lantern": 0.8, "soul_lantern": 0.6, "campfire": 0.6, "soul_campfire": 0.5, "end_rod": 0.8, "torch": 0.8, "soul_torch": 0.6, "crying_obsidian": 0.4, "magma_block": 0.35,
    "lava": 0.9, "wall_torch": 0.8, "soul_wall_torch": 0.6, "redstone_lamp[lit=true]": 0.8, "copper_bulb[lit=true]": 0.8, "waxed_copper_bulb[lit=true]": 0.8}.items()}
OTHER_GLOW |= {"create:experience_block": 0.8, "create:refined_radiance_casing": 0.5, "neutron:neutron_crystal_block": 0.6}
# Newly placed vanilla and Create blocks. The jars do not say, so these come from the running game; a property that is
# not here, and that changes the look, has to be given.
DEFAULTS = {"axis": "y", "facing": "north", "half": ("bottom", "lower"), "type": ("bottom", "single", "normal"), "shape": ("straight", "north_south"), "hinge": "left", "open": "false",
            "powered": "false", "lit": "false", "snowy": "false", "waterlogged": "false", "up": ("true", "false"), "part": "foot", "level": "0", "age": "0", "face": "wall"}
DEFAULTS |= dict.fromkeys(("north", "east", "south", "west"), ("none", "false"))
UNUSUAL: dict[str, dict[str, str]] = {f"minecraft:{k}": {"lit": "true"} for k in ("campfire", "soul_campfire", "redstone_torch", "redstone_wall_torch")} | {
    "minecraft:light": {"level": "15"}, "create:smart_chute": {"powered": "true"}}
MODELED = ("minecraft:lantern", "minecraft:chain")   # no flat texture fits their outline; they keep the painted colors
MODELED_ENDS = ("_bars", "_door", "_trapdoor", "_ladder", "_scaffolding")   # drawn as solid parts, so holes in the texture are not glass


class GameFiles:
    """Read-only view of the installed game: the jars, and this repository for our own blocks."""

    def __init__(self, jars: Iterable[Path] = ()) -> None:
        self.jars = [zipfile.ZipFile(p) for p in (list(jars) or find_jars())]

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

    def _json(self, space: str, kind: str, name: str) -> dict[str, Any]:
        return json.loads(self.read(f"assets/{space}/{kind}/{name}.json"))

    def resolve(self, block: str) -> tuple[str, dict[str, str]]:
        """Plain id and full state of a block such as `neutron:crystal_panel[lit=false]`, with defaults for what is not given."""
        plain, _, rest = block.partition("[")
        given = dict(pair.split("=", 1) for pair in rest.removesuffix("]").split(",")) if rest else {}
        space, name = _split(plain)
        plain = f"{space}:{name}"
        choices: dict[str, set[str]] = {}
        for key, value in self._pairs(self._json(space, "blockstates", name)):
            choices.setdefault(key, set()).add(value)
        ours = building_blocks.find(name) if space == "neutron" else None
        if ours:
            state = building_blocks.default_state(*ours)
            for key, value in state.items():
                choices.setdefault(key, {value})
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

    def _skin(self, entry: Any) -> tuple[str, str]:
        model = (entry[0] if isinstance(entry, list) else entry)["model"]
        skin: dict[str, str] = {}
        while model:
            space, name = _split(model)
            if name.startswith("builtin/"):
                break
            data = self._json(space, "models", name)
            skin = data.get("textures", {}) | skin
            model = data.get("parent", "")

        def pick(keys: tuple[str, ...]) -> str:
            ref = next((skin[k] for k in keys if k in skin), "")
            while ref.startswith("#"):
                ref = skin.get(ref[1:], "")
            if not ref:
                raise KeyError(f"no texture among {sorted(skin)}")
            return ":".join(_split(ref))

        return pick(SIDE), pick(TOP)


def _split(name: str) -> tuple[str, str]:
    space, _, path = name.rpartition(":")
    return space or "minecraft", path


def find_jars() -> list[Path]:
    """The Minecraft client and Create, from the Gradle cache that `just mod-build` fills."""
    versions = dict(line.split("=", 1) for line in (RESOURCES.parents[2] / "gradle.properties").read_text(encoding="utf-8").splitlines() if "=" in line and not line.startswith("#"))
    caches = Path(os.environ.get("GRADLE_USER_HOME") or Path.home() / ".gradle") / "caches"
    mc, create = versions["minecraft_version"].strip(), versions["create_version"].strip()
    client = caches / "neoformruntime" / "artifacts" / f"minecraft_{mc}_client.jar"
    found = [client] if client.is_file() else []
    found += sorted((caches / "modules-2" / "files-2.1" / "com.simibubi.create" / f"create-{mc}").glob(f"{create}/*/create-{mc}-{create}-slim.jar"))[:1]
    if len(found) < 2:
        raise FileNotFoundError(f"Minecraft {mc} and Create {create} are not under {caches}; run `just mod-build` once")
    return found


# --- Blender -----------------------------------------------------------------------------------------


def _save_clean() -> None:
    """Hook into saving, once: no foreign pixels and no folder of this computer in the file."""
    import bpy
    from bpy.app.handlers import persistent
    if any(h.__name__ == "_strip_foreign" for h in bpy.app.handlers.save_pre):
        return
    kept: list[tuple[Any, str, Any]] = []

    @persistent
    def _strip_foreign(*_: Any) -> None:
        for im in bpy.data.images:
            if im.get(FOREIGN) and im.packed_file:   # someone packed it after us
                im.unpack(method="REMOVE")
                im.source = "GENERATED"
        kept.clear()
        for screen in bpy.data.screens:   # Blender's file browser remembers the home folder
            for params in (s.params for a in screen.areas for s in a.spaces if s.type == "FILE_BROWSER" and s.params):
                kept.append((params, "directory", params.directory))
                params.directory = b"//"
        for scene in bpy.data.scenes:
            if Path(scene.render.filepath).is_absolute():
                kept.append((scene.render, "filepath", scene.render.filepath))
                scene.render.filepath = "//" + Path(scene.render.filepath).name

    @persistent
    def _restore(*_: Any) -> None:
        for owner, name, value in kept:
            setattr(owner, name, value)
        kept.clear()

    bpy.app.handlers.save_pre.append(_strip_foreign)
    bpy.app.handlers.save_post.append(_restore)
    bpy.app.handlers.save_post_fail.append(_restore)


FOREIGN = "foreign_texture"   # marks an image, and every copy of it, whose pixels are not ours


def load_tile(files: GameFiles, texture: str) -> tuple[Any, Any | None]:
    """16x16 image of a texture, and the part that gives light if it is one of our glowing tiles.

    Only the first frame of an animated texture is used. Our own tiles are packed; foreign ones stay in memory.
    """
    import bpy
    import numpy as np
    space, name = _split(texture)
    with tempfile.TemporaryDirectory() as td:
        file = Path(td) / "tile.png"
        file.write_bytes(files.read(f"assets/{space}/textures/{name}.png"))
        source = bpy.data.images.load(str(file))
        w, h = source.size
        px = np.array(source.pixels[:], dtype=np.float32).reshape(h, w, 4)[h - w:]
        bpy.data.images.remove(source)

    def image(label: str, data: Any) -> Any:
        im = bpy.data.images.new(label, w, w, alpha=True)
        im.alpha_mode = "CHANNEL_PACKED"
        if space != "neutron":
            im[FOREIGN] = True
            im.generated_color = (*_mean(data), 1.0)   # all that a saved scene keeps of it
        im.pixels.foreach_set(data.ravel())
        im.update()
        if space == "neutron":
            im.pack()
        return im

    if space != "neutron":
        _save_clean()

    tile = faction_blocks.shipped_tiles().get(name.removeprefix("block/")) if space == "neutron" else None
    glow = None
    if tile and tile.glow:
        lit = np.array([[k in tile.glow for k in row] for row in reversed(tile.rows)], dtype=np.float32)[..., None]
        glow = image(f"{texture} glow", px * np.concatenate([lit, lit, lit, np.ones_like(lit)], -1))
    return image(texture, px), glow


def real_material(files: GameFiles, block: str) -> Any:
    """The ships' clean matte response around a block's real side and top, one texture per whole block of object space."""
    import bpy
    side, top = files.faces(block)
    m = bpy.data.materials.new(files.key(block))
    m.use_nodes = True
    nt = m.node_tree
    new, link = nt.nodes.new, nt.links.new
    bsdf = nt.nodes["Principled BSDF"]
    for key, value in (("Metallic", 0.0), ("Roughness", 0.86), ("Specular IOR Level", 0.14)):
        bsdf.inputs[key].default_value = value
    coord, split = new("ShaderNodeTexCoord"), new("ShaderNodeSeparateXYZ")
    link(coord.outputs["Normal"], split.inputs["Vector"])
    level, flat = new("ShaderNodeMath"), new("ShaderNodeMath")
    level.operation, flat.operation, flat.inputs[1].default_value = "ABSOLUTE", "GREATER_THAN", 0.7
    link(split.outputs["Z"], level.inputs[0])
    link(level.outputs[0], flat.inputs[0])

    def sample(images: tuple[Any, Any]) -> Any:
        """Color of a pair of images, the second one on level faces. Box projection turns sides the right way round but tops by a quarter."""
        nodes = []
        for im, projection in zip(images, ("BOX", "FLAT")):
            tex = new("ShaderNodeTexImage")
            tex.image, tex.interpolation, tex.projection = im, "Closest", projection
            link(coord.outputs["Object"], tex.inputs["Vector"])
            nodes.append(tex)
        return [_mix(nt, flat.outputs[0], *(n.outputs[out] for n in nodes)) for out in ("Color", "Alpha")]

    (side_im, side_glow), (top_im, top_glow) = load_tile(files, side), load_tile(files, top)
    modeled = files.resolve(block)[0].endswith(MODELED_ENDS) and "glass" not in block
    see_through = not modeled and any(_pixels(im)[:, 3].min() < 0.99 for im in (side_im, top_im))
    if modeled:  # their holes take the metal's own color
        for im in (side_im, top_im):
            _fill_holes(im)
    color, alpha = sample((side_im, top_im))
    link(color, bsdf.inputs["Base Color"])
    if see_through:
        link(alpha, bsdf.inputs["Alpha"])
    strength = glow_of(files, block)
    if strength:
        link(sample((side_glow or side_im, top_glow or side_glow or top_im))[0], bsdf.inputs["Emission Color"])
        bsdf.inputs["Emission Strength"].default_value = strength
    m.diffuse_color = (*_mean(_pixels(side_im)), 1.0)
    return m


def glow_of(files: GameFiles, block: str) -> float:
    """Strength of a block's own light in its state, 0 if it gives none."""
    plain, state = files.resolve(block)
    space, name = _split(plain)
    ours = building_blocks.find(name) if space == "neutron" else None
    if not ours:
        return OTHER_GLOW.get(files.key(block), 0.0)
    m = ours[0]
    level = next(v for k, v in building_blocks.lights(m).items() if not k or state.get(k.split("=")[0]) == k.split("=")[1])
    return GLOW[m.id] if level else 0.0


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
    px = px.reshape(-1, 4)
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
        if not im.get(FOREIGN):
            im.pack()


def use_real_textures(kinds: MutableMapping[str, Any], mats: MutableMapping[str, Any], jars: Iterable[Path] = ()) -> list[str]:
    """Point every kind of a `block_grid` table at its real block and add the materials; returns what is now drawn for real.

    Kinds are named tuples with `tile`, `cube` and `other`; a block may carry a state, and each state gets its own material. Call it before a mesh is built, because meshes are sorted by tile.
    """
    files = GameFiles(jars)
    done = []
    for key, kind in list(kinds.items()):
        block = kind.cube or kind.other
        if not block or block in MODELED:
            continue
        name = files.key(block)
        if name not in mats:
            mats[name] = real_material(files, name)
            done.append(name)
        kinds[key] = kind._replace(tile=name)
    return done
