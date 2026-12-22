"""Draw placed blocks with the textures the game really uses.

Block ids are followed the way the game does it, from blockstate to model to texture, in the Minecraft and Create
jars that the mod's own build has downloaded and in this repository's resources. Textures are read while rendering
and stay in memory; never save or commit them, and do not save a .blend that holds them.

    mats = make_koldrun_palette()
    use_real_textures(KINDS, mats)      # before any `Blocks.mesh()`; then build and show as always
"""
from __future__ import annotations

from collections.abc import Iterable, MutableMapping
import json
import os
from pathlib import Path
import tempfile
from typing import Any
import zipfile

import faction_blocks

RESOURCES = Path(__file__).resolve().parents[2] / "mod" / "src" / "main" / "resources"
SIDE = ("side", "all", "texture", "wall", "pane", "north", "front", "bars", "edge", "particle")
TOP = ("top", "up", "end", "all", "texture", "wall", "side", "particle")
# How strongly a block's own light shows, from its light level in game.
GLOW = {"minecraft:shroomlight": 0.8, "minecraft:glowstone": 0.8, "minecraft:ochre_froglight": 0.8, "minecraft:sea_lantern": 0.8, "minecraft:magma_block": 0.35,
        "neutron:hearth_window": 0.75, "neutron:blossom_lamp": 0.9, "neutron:crystal_panel": 0.5, "neutron:honeyglass": 0.35, "neutron:petal_glass": 0.3, "neutron:ember_plate": 0.9}


class GameFiles:
    """Read-only view of the installed game: jars first, then this repository's own blocks."""

    def __init__(self, jars: Iterable[Path] = ()) -> None:
        self.jars = [zipfile.ZipFile(p) for p in (list(jars) or find_jars())]

    def read(self, path: str) -> bytes:
        for jar in self.jars:
            try:
                return jar.read(path)
            except KeyError:
                pass
        own = RESOURCES / path
        if own.is_file():
            return own.read_bytes()
        raise FileNotFoundError(f"{path} is in none of the game jars or the mod's resources")

    def _json(self, space: str, kind: str, name: str) -> dict[str, Any]:
        return json.loads(self.read(f"assets/{space}/{kind}/{name}.json"))

    def faces(self, block: str, **state: str) -> tuple[str, str]:
        """Texture ids of a block's side and top, as `namespace:block/name`. `state` picks a variant, such as `heat="2"`."""
        space, name = _split(block)
        data = self._json(space, "blockstates", name)
        if "variants" in data:
            wanted = {f"{k}={v}" for k, v in state.items()}
            entry = next((v for k, v in data["variants"].items() if wanted <= set(k.split(","))), None)
            if entry is None:
                raise KeyError(f"{block} has no state {state}")
        else:
            entry = data["multipart"][0]["apply"]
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
                raise KeyError(f"{block}: no texture among {sorted(skin)}")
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


def load_tile(files: GameFiles, texture: str) -> tuple[Any, Any | None]:
    """Packed 16x16 image of a texture, and the part that gives light if it is one of our glowing tiles.

    Only the first frame of an animated texture is used.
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
        im.pixels.foreach_set(data.ravel())
        im.pack()
        return im

    tile = faction_blocks.shipped_tiles().get(name.removeprefix("block/")) if space == "neutron" else None
    glow = None
    if tile and tile.glow:
        lit = np.array([[k in tile.glow for k in row] for row in reversed(tile.rows)], dtype=np.float32)[..., None]
        glow = image(f"{texture} glow", px * np.concatenate([lit, lit, lit, np.ones_like(lit)], -1))
    return image(texture, px), glow


def real_material(files: GameFiles, block: str, see_through: bool = False, **state: str) -> Any:
    """The ships' clean matte response around a block's real side and top, one texture per whole block of object space."""
    import bpy
    side, top = files.faces(block, **state)
    m = bpy.data.materials.new(f"{block} {' '.join(state.values())}".strip())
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
    if not see_through:  # bars, doors and grates are modeled, so their holes take the metal's own color
        for im in (side_im, top_im):
            _fill_holes(im)
    color, alpha = sample((side_im, top_im))
    link(color, bsdf.inputs["Base Color"])
    if see_through:
        link(alpha, bsdf.inputs["Alpha"])
    strength = GLOW.get(block, 0.0)
    if strength and state.get("lit") != "false" and state.get("heat") != "0":
        link(sample((side_glow or side_im, top_glow or side_glow or top_im))[0], bsdf.inputs["Emission Color"])
        bsdf.inputs["Emission Strength"].default_value = strength
    m.diffuse_color = (*_mean(side_im), 1.0)
    return m


def _mix(nt: Any, factor: Any, a: Any, b: Any) -> Any:
    mix = nt.nodes.new("ShaderNodeMix")
    mix.data_type = "RGBA"
    nt.links.new(factor, mix.inputs["Factor"])
    for name, value in (("A", a), ("B", b)):
        nt.links.new(value, next(s for s in mix.inputs if s.name == name and s.type == "RGBA"))
    return next(s for s in mix.outputs if s.type == "RGBA")


def _mean(im: Any) -> list[float]:
    import numpy as np
    px = np.array(im.pixels[:]).reshape(-1, 4)
    return px[px[:, 3] > 0.5][:, :3].mean(0).tolist() if (px[:, 3] > 0.5).any() else [0.5] * 3


def _fill_holes(im: Any) -> None:
    import numpy as np
    px = np.array(im.pixels[:], dtype=np.float32).reshape(-1, 4)
    holes = px[:, 3] < 0.5
    if holes.any():
        px[holes, :3] = _mean(im)
        px[:, 3] = 1.0
        im.pixels.foreach_set(px.ravel())
        im.pack()


SEE_THROUGH = ("neutron:honeyglass", "neutron:petal_glass", "minecraft:glass", "minecraft:tinted_glass")
MODELED = ("minecraft:lantern", "minecraft:chain")   # no flat texture fits their outline; they keep the painted colors


def use_real_textures(kinds: MutableMapping[str, Any], mats: MutableMapping[str, Any], jars: Iterable[Path] = ()) -> list[str]:
    """Point every kind of a `block_grid` table at its real block and add the materials; returns the ids now drawn for real.

    Kinds are named tuples with `tile`, `cube` and `other`. Call it before a mesh is built, because meshes are sorted by tile.
    """
    files = GameFiles(jars)
    done = []
    for key, kind in list(kinds.items()):
        block = kind.cube or kind.other
        if not block or block in MODELED:
            continue
        if block not in mats:
            mats[block] = real_material(files, block, block in SEE_THROUGH or block.endswith("stained_glass"))
            done.append(block)
        kinds[key] = kind._replace(tile=block)
    return done
