#!/usr/bin/env python3
"""Deterministic 2D pixel texture, 3D Minecraft JSON model, and Blockbench (.bbmodel) pipeline (D-006).

    python3 scripts/generate_assets.py --write                 # generate textures, models, blockstates, lang, .bbmodel
    python3 scripts/generate_assets.py --check                 # validate all asset references, PNG dimensions, and .bbmodel JSON
    python3 scripts/generate_assets.py --quantize IN OUT --size 16  # quantize concept art onto Stormkeel's Create palette
"""
from __future__ import annotations

import argparse
import base64
from collections.abc import Callable
import functools
import hashlib
import importlib
import io
import json
import math
import struct
import sys
import uuid
from pathlib import Path
from typing import Any

import building_blocks
import fae_cherry
import dwarven_furniture
import fae_decor
import fae_flora
import fae_reading
import faction_blocks
from ship_parts import solaric_cogs, wing_pictures

ROOT = Path(__file__).resolve().parent.parent
MOD_ASSETS = ROOT / "common" / "src" / "main" / "resources" / "assets" / "neutron"
BB_DIR = ROOT / "assets-src" / "blockbench"
PREVIEW_OUT = ROOT / "docs" / "assets" / "concept" / "texture-atlas-preview.png"

# Stormkeel Create-aligned material palette (RGB).
PALETTE: dict[str, tuple[int, int, int]] = {
    "andesite_dark": (48, 52, 58),
    "andesite_mid": (74, 80, 88),
    "andesite_light": (106, 114, 124),
    "iron_dark": (34, 38, 46),
    "iron_mid": (62, 68, 78),
    "brass_shadow": (122, 86, 34),
    "brass_mid": (184, 138, 56),
    "brass_light": (228, 186, 92),
    "brass_bright": (248, 222, 138),
    "copper_shadow": (118, 60, 42),
    "copper_mid": (184, 102, 66),
    "copper_light": (224, 144, 98),
    "cyan_deep": (12, 82, 116),
    "cyan_mid": (32, 188, 224),
    "cyan_glow": (128, 246, 255),
    "cyan_core": (228, 255, 255),
    "violet_deep": (74, 28, 122),
    "violet_mid": (152, 68, 232),
    "violet_glow": (214, 152, 255),
    "honey_deep": (156, 86, 14),
    "honey_mid": (224, 146, 24),
    "honey_glow": (252, 206, 72),
    "glass_tint": (158, 212, 228),
}


def rgba(name: str, alpha: int = 255) -> tuple[int, int, int, int]:
    r, g, b = PALETTE[name]
    return (r, g, b, alpha)


def det_noise(x: int, y: int, seed: int) -> int:
    h = hashlib.blake2b(f"{seed}:{x}:{y}".encode(), digest_size=2).digest()
    return int.from_bytes(h, "little") % 100


def _pil() -> tuple[Any, Any]:
    from PIL import Image, ImageDraw
    return Image, ImageDraw


def make_casing_texture(
    primary: str, shadow: str, highlight: str, core: str | None, seed: int, rivets: bool = True
) -> Any:
    """Generate a 16x16 Create-style framed industrial casing texture."""
    Image, _ = _pil()
    img = Image.new("RGBA", (16, 16), rgba(primary))
    px = img.load()
    for y in range(16):
        for x in range(16):
            border = x in (0, 15) or y in (0, 15)
            inner = x in (1, 14) or y in (1, 14)
            if border:
                px[x, y] = rgba(shadow)
            elif inner:
                px[x, y] = rgba(highlight if (x == 1 or y == 1) else shadow)
            else:
                n = det_noise(x, y, seed)
                if n < 14:
                    px[x, y] = rgba(shadow)
                elif n > 86:
                    px[x, y] = rgba(highlight)
                else:
                    px[x, y] = rgba(primary)
    if rivets:
        for rx, ry in ((2, 2), (13, 2), (2, 13), (13, 13)):
            px[rx, ry] = rgba("iron_dark")
            px[rx + (1 if rx == 2 else -1), ry] = rgba(highlight)
    if core:
        for y in range(5, 11):
            for x in range(5, 11):
                if x in (5, 10) or y in (5, 10):
                    px[x, y] = rgba("iron_dark")
                else:
                    px[x, y] = rgba(core)
    return img


def make_copper_coil_texture(glow: str, glow_mid: str, seed: int) -> Any:
    """Horizontal electromagnetic / induction copper coil windings with glowing energy slots."""
    Image, _ = _pil()
    img = Image.new("RGBA", (16, 16), rgba("iron_dark"))
    px = img.load()
    for y in range(16):
        for x in range(16):
            if x in (0, 15):
                px[x, y] = rgba("brass_shadow")
            elif x in (1, 14):
                px[x, y] = rgba("brass_mid")
            elif y in (3, 7, 8, 12):
                px[x, y] = rgba(glow if 4 <= x <= 11 else glow_mid)
            elif y % 2 == 0:
                px[x, y] = rgba("copper_light" if det_noise(x, y, seed) > 30 else "copper_mid")
            else:
                px[x, y] = rgba("copper_shadow" if det_noise(x, y, seed) < 40 else "copper_mid")
    return img


def make_crystal_texture(deep: str, mid: str, glow: str, core: str, seed: int) -> Any:
    """Faceted glowing resonant crystal block texture."""
    Image, _ = _pil()
    img = Image.new("RGBA", (16, 16), rgba(deep))
    px = img.load()
    for y in range(16):
        for x in range(16):
            dist = abs(x - 7.5) + abs(y - 7.5)
            diag = (x + y) % 5
            if dist < 3.0:
                px[x, y] = rgba(core)
            elif dist < 5.5:
                px[x, y] = rgba(glow if diag != 0 else core)
            elif dist < 8.5:
                px[x, y] = rgba(mid if det_noise(x, y, seed) > 25 else glow)
            else:
                px[x, y] = rgba(deep if det_noise(x, y, seed) < 70 else mid)
    return img


def make_honey_chamber_texture() -> Any:
    """Brass-framed glass chamber filled with viscous glowing golden honey & bubbles."""
    Image, _ = _pil()
    img = Image.new("RGBA", (16, 16), rgba("honey_mid", 220))
    px = img.load()
    for y in range(16):
        for x in range(16):
            if x in (0, 15) or y in (0, 15):
                px[x, y] = rgba("brass_shadow")
            elif x in (1, 14) or y in (1, 14):
                px[x, y] = rgba("brass_light" if (x == 1 or y == 1) else "brass_mid")
            elif y <= 3:
                px[x, y] = rgba("glass_tint", 120)
            else:
                wave = int(math.sin((x + y * 0.5) * 0.7) * 10)
                if (x, y) in ((5, 7), (10, 10), (7, 12)):
                    px[x, y] = rgba("honey_glow", 245)
                elif wave > 4:
                    px[x, y] = rgba("honey_glow", 225)
                elif wave < -4:
                    px[x, y] = rgba("honey_deep", 230)
                else:
                    px[x, y] = rgba("honey_mid", 225)
    return img


def make_coolant_pipe_texture() -> Any:
    """Frosted glass cryo-coolant jacket pipe with copper flanges."""
    Image, _ = _pil()
    img = Image.new("RGBA", (16, 16), rgba("iron_dark"))
    px = img.load()
    for y in range(16):
        for x in range(16):
            if y in (0, 1, 14, 15):
                px[x, y] = rgba("copper_mid" if y in (1, 14) else "copper_shadow")
            elif x in (2, 13):
                px[x, y] = rgba("brass_mid")
            elif 3 <= x <= 12:
                px[x, y] = rgba("cyan_glow" if 6 <= x <= 9 else "cyan_mid", 235)
            else:
                px[x, y] = rgba("andesite_dark")
    return img


def make_item_crystal() -> Any:
    Image, _ = _pil()
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    px = img.load()
    for y in range(1, 15):
        half = min(y, 15 - y, 4)
        for x in range(8 - half, 8 + half):
            if x == 8 - half or x == 8 + half - 1 or y in (1, 14):
                px[x, y] = rgba("cyan_deep")
            elif x <= 7 and y <= 7:
                px[x, y] = rgba("cyan_core")
            elif x <= 8:
                px[x, y] = rgba("cyan_glow")
            else:
                px[x, y] = rgba("cyan_mid")
    return img


def make_item_emp_launcher() -> Any:
    Image, _ = _pil()
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    px = img.load()
    # Diagonal heavy brass/iron EMP cannon silhouette with violet coils.
    for i in range(2, 14):
        x, y = i, 15 - i
        for dx, dy in ((0, 0), (1, 0), (0, -1), (-1, 0)):
            nx, ny = x + dx, y + dy
            if 0 <= nx < 16 and 0 <= ny < 16:
                if i in (6, 9, 12):
                    px[nx, ny] = rgba("violet_glow" if (dx == 0 and dy == 0) else "violet_mid")
                elif i <= 4:
                    px[nx, ny] = rgba("andesite_dark")
                else:
                    px[nx, ny] = rgba("brass_light" if dy == -1 else "brass_mid")
    return img


def make_item_blueprint() -> Any:
    Image, _ = _pil()
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    px = img.load()
    for y in range(2, 14):
        for x in range(2, 14):
            if y in (2, 13) or x in (2, 13):
                px[x, y] = rgba("brass_mid")
            elif (x == 7 and 4 <= y <= 11) or (y == 7 and 4 <= x <= 11) or (x + y == 14 and 4 <= x <= 10):
                px[x, y] = rgba("cyan_glow")
            else:
                px[x, y] = rgba("cyan_deep")
    return img


def make_item_shell() -> Any:
    """A shell that stands on its brass case, with a dark pointed head."""
    Image, _ = _pil()
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    half = {1: 1, 2: 1, 3: 2, 4: 2}
    for y in range(1, 15):
        r = half.get(y, 4 if y == 14 else 3)
        for x in range(8 - r, 8 + r):
            dark, light = x >= 8 + r - 2, x == 8 - r + 1
            head = "iron_dark" if dark else "iron_mid"
            case = "brass_shadow" if dark or y == 7 else "brass_light" if light else "brass_mid"
            img.putpixel((x, y), rgba(head if y < 7 else case))
    return img


def make_item_armor_plate() -> Any:
    """A riveted plate seen slanted, with its thickness on the lower side."""
    Image, _ = _pil()
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    px = img.load()
    for x in range(1, 15):
        top = 8 - x // 2
        for y in range(top, top + 6):
            px[x, y] = rgba("andesite_light" if y == top or x == 1 else "iron_mid")
        px[x, top + 6] = rgba("iron_dark")
        px[x, top + 7] = rgba("andesite_dark")
    for x, y in ((3, 9), (12, 4), (3, 12), (12, 7)):
        px[x, y] = rgba("andesite_mid")
        px[x, y + 1] = rgba("iron_dark")
    return img


def make_item_still_water() -> Any:
    """The water in a bucket, laid over the game's own bucket: dark, with one stroke of light."""
    img = _pil()[0].new("RGBA", (16, 16), (0, 0, 0, 0))
    for y, (x0, x1) in {2: (5, 11), 3: (3, 13), 4: (4, 12), 5: (6, 10)}.items():
        for x in range(x0, x1):
            img.putpixel((x, y), (15, 36, 47, 255) if y > 2 else (12, 29, 39, 255))
    for x, shade in ((5, (24, 92, 104)), (6, (42, 146, 156)), (7, (112, 214, 214)), (8, (42, 146, 156)), (9, (24, 92, 104))):
        img.putpixel((x, 3), (*shade, 255))
    return img


def make_item_deep_lava() -> Any:
    """The lava in a bucket, laid over the game's own bucket: a bright vein beside a piece of crust."""
    from ship_parts import forge_lava
    img = _pil()[0].new("RGBA", (16, 16), (0, 0, 0, 0))
    for y, (x0, shades) in {2: (5, "555443"), 3: (3, "5568975112"), 4: (4, "56786511"), 5: (6, "5665")}.items():
        for x, shade in enumerate(shades, x0):
            img.putpixel((x, y), (*(int(v) for v in forge_lava.SHADES[int(shade)]), 255))
    return img


def build_textures() -> dict[str, Any]:
    return {
        "block/andesite_hull": make_casing_texture("andesite_mid", "andesite_dark", "andesite_light", None, 11),
        "block/brass_casing": make_casing_texture("brass_mid", "brass_shadow", "brass_light", None, 22),
        "block/shield_projector_side": make_casing_texture("brass_mid", "brass_shadow", "brass_light", "cyan_glow", 33),
        "block/shield_projector_top": make_casing_texture("iron_mid", "iron_dark", "brass_light", "cyan_core", 34),
        "block/flux_generator_side": make_copper_coil_texture("cyan_glow", "cyan_mid", 44),
        "block/viscous_turbine_side": make_honey_chamber_texture(),
        "block/emp_coil": make_copper_coil_texture("violet_glow", "violet_mid", 55),
        "block/accelerator_coil": make_copper_coil_texture("cyan_core", "cyan_mid", 66),
        "block/coolant_jacket": make_coolant_pipe_texture(),
        "block/neutron_crystal": make_crystal_texture("cyan_deep", "cyan_mid", "cyan_glow", "cyan_core", 77),
        "item/armor_plate": make_item_armor_plate(),
        "item/resonant_crystal": make_item_crystal(),
        "item/emp_launcher": make_item_emp_launcher(),
        "item/neutron_blueprint": make_item_blueprint(),
        "item/armour_piercing_shell": make_item_shell(),
        "item/still_water_bucket": make_item_still_water(),
        "item/deep_lava_bucket": make_item_deep_lava(),
    }


def tile_image(tile: faction_blocks.Tile) -> Any:
    Image, _ = _pil()
    return Image.frombytes("RGBA", (tile.size, tile.size), bytes(v for row in tile.pixels() for color in row for v in color))


def sheet_image(tiles: list[faction_blocks.Tile]) -> Any:
    """Tiles of one size side by side, 16 to a row."""
    Image, _ = _pil()
    if len(sizes := {tile.size for tile in tiles}) != 1:
        raise ValueError(f"tiles of {sorted(sizes)} pixels cannot share a sheet")
    size, = sizes
    img = Image.new("RGBA", (16 * size, size * (len(tiles) // 16)))
    for i, tile in enumerate(tiles):
        img.paste(tile_image(tile), (size * (i % 16), size * (i // 16)))
    return img


@functools.cache
def joined_file(draw: Callable[[int], faction_blocks.Tile]) -> bytes:
    """The picture of a block that joins, as a file. Drawing its 256 tiles takes long, so it is done once."""
    file = io.BytesIO()
    sheet_image([draw(k) for k in range(256)]).save(file, "PNG")
    return file.getvalue()


def write_tiling_sheet(out_path: Path) -> None:
    """Every building-block tile laid three by three, one band per empire."""
    Image, ImageDraw = _pil()
    cols, side, cell_w, cell_h, top = 6, 192, 208, 222, 34
    bands = []
    for empire, group in faction_blocks.TILES.items():
        bands.append((empire, {name: tile_image(draw()) for name, draw in group.items()}))
    height = sum(top + cell_h * math.ceil(len(t) / cols) for _, t in bands) + 8
    sheet = Image.new("RGBA", (cols * cell_w + 16, height), (22, 26, 34, 255))
    draw = ImageDraw.Draw(sheet)
    y = 0
    for empire, tiles in bands:
        draw.text((16, y + 12), empire.upper(), fill=(228, 186, 92, 255))
        y += top
        for i, (name, tile) in enumerate(tiles.items()):
            wall = Image.new("RGBA", (3 * tile.width, 3 * tile.width), (92, 112, 138, 255))  # a sky tone shows through glass
            for a in range(3):
                for b in range(3):
                    wall.alpha_composite(tile, (tile.width * a, tile.width * b))
            at = (16 + i % cols * cell_w, y + i // cols * cell_h)
            sheet.paste(wall.resize((side, side), Image.Resampling.NEAREST), at)
            draw.text((at[0], at[1] + side + 4), name, fill=(196, 212, 224, 255))
        y += cell_h * math.ceil(len(tiles) / cols)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    sheet.save(out_path)


# Pictures of forge lava, and how many the game keeps of one loop; in the slow ones it blends from each to the next.
LAVA = {"forge_lava_lake": ("lake", 40), "forge_lava_rim": ("rim", 40), "forge_lava_set": ("set", 1), "forge_lava_furnace": ("furnace", 40), "forge_lava_blaze": ("furnace", 40),
        **{f"forge_lava_stream_{k}": (k, 40) for k in ("run", "fall", "thread", "flakes")},
        **{f"deep_lava_pool_{x}_{z}": (f"liquid/pool_{x}_{z}", 40) for x in range(4) for z in range(4)},   # the liquid
        **{f"deep_lava_{way}_{k}": (f"liquid/{way}_{k}", frames) for way, frames in (("run", 128), ("fall", 64), ("brink", 64)) for k in range(8)}}
HOTTER = {"forge_lava_furnace": 1, "forge_lava_blaze": 2}   # shades above the picture as drawn
LAVA_FILES = [f"{name}.png" for name in LAVA] + [f"{name}.png.mcmeta" for name, (_, frames) in LAVA.items() if frames > 1]
WATER = {"quench_water": ("cooling_water", "rest"), "quench_water_boiling": ("cooling_water", "boiling"), **{f"still_water_{look}": ("still_water", look) for look in ("plain", "faint", "glimmer", "bright", "gold")}}   # moving pictures by texture name: who draws them, and which
LIGHT_FILES = [f"rising_light.png{end}" for end in ("", ".mcmeta")]
WATER_FILES = [f"{name}.png{end}" for name in WATER for end in ("", ".mcmeta")]


def lava_frame(sheet: str, moment: float, hotter: int = 0) -> Any:
    """One picture as numbers of its colors, first row on top."""
    from ship_parts import forge_lava
    return forge_lava.picture(sheet, moment, hotter)[::-1]


@functools.cache
def lava_size(name: str) -> tuple[int, int]:
    sheet, frames = LAVA[name]
    rows, columns = lava_frame(sheet, 0).shape
    return columns, rows * frames


@functools.cache
def lava_files() -> dict[str, bytes]:
    """All files of the lava's pictures, by name. Drawing the loops takes seconds, so it is done once."""
    from ship_parts import forge_lava
    import numpy as np
    Image, _ = _pil()
    out = {}
    for name, (sheet, frames) in LAVA.items():
        img = Image.fromarray(np.concatenate([lava_frame(sheet, i / frames, HOTTER.get(name, 0)) for i in range(frames)]).astype(np.uint8), "P")
        img.putpalette(forge_lava.SHADES.tobytes())
        file = io.BytesIO()
        img.save(file, "PNG", optimize=True)
        out[f"{name}.png"] = file.getvalue()
        if frames > 1:
            ticks = round(20 * forge_lava.sheet_of(sheet)[1] / frames)
            blends = ticks > 1 and not sheet.startswith(("liquid/run", "liquid/fall"))   # these go on by whole pixels
            out[f"{name}.png.mcmeta"] = (json.dumps({"animation": {"frametime": ticks, "interpolate": blends, "width": img.width, "height": img.height // frames}}, indent=2) + "\n").encode()
    return out


def water_size(name: str) -> tuple[int, int]:
    drawn = importlib.import_module(WATER[name][0])
    return drawn.SIZE, drawn.SIZE * drawn.FRAMES


@functools.cache
def water_files() -> dict[str, bytes]:
    out = {}
    for name, (module, kind) in WATER.items():
        drawn = importlib.import_module(module)
        img = _pil()[0].fromarray(drawn.strip(kind), "P")
        img.putpalette(drawn.SHADES.tobytes())
        file = io.BytesIO()
        img.save(file, "PNG", optimize=True)
        out |= {f"{name}.png": file.getvalue(), f"{name}.png.mcmeta": (json.dumps(drawn.mcmeta(), indent=2) + "\n").encode()}
    return out


def light_files() -> dict[str, bytes]:
    """The rising light in a band of fae glass, by file name."""
    import rising_light
    from PIL import Image
    file = io.BytesIO()
    Image.fromarray(rising_light.strip()).save(file, "PNG", optimize=True)
    return dict(zip(LIGHT_FILES, (file.getvalue(), (json.dumps(rising_light.mcmeta(), indent=2) + "\n").encode())))


def wide_pictures() -> dict[str, Any]:
    """Pictures that cover many blocks, of which each block shows its part, by texture name."""
    import hewn_stone
    import pearl_tile
    import pegged_wood
    import plate_metals
    return {stone: hewn_stone.picture(stone) for stone in hewn_stone.TONES} | {"pearl": pearl_tile.picture(), "pearl_tiles": pearl_tile.tiles(), "court_ivory": pearl_tile.ivory(), "pale_ivory": pearl_tile.ivory(stone=pearl_tile.PALE, veins=pearl_tile.FAINT)} | {metal: plate_metals.picture(metal) for metal in plate_metals.METALS} | {wood: pegged_wood.picture(wood) for wood in pegged_wood.WOODS}


def texts() -> dict[str, str]:
    """Files that are written as they are: meshes, and machines of many parts."""
    return building_blocks.meshes() | solaric_cogs.files()


WIDE = {m.id: m.wide for m in building_blocks.BLOCKS if m.wide}
RIMS = tuple(f"{m.id}_rim" for m in building_blocks.BLOCKS if m.rim)
SINGLE = ("dark_iron_tile", "dark_bronze_tile")   # one small plate, for parts that turn: these know no place
FORGE_WINDOWS = {"heat_glass": 8, "heat_glass_frame": 2, "heat_glass_floor": 1, "heat_glass_lid": 1, "heat_glass_pipe": 1, "heat_glass_ring": 1, "kindled_heat_glass": 1} | {f"forge_frame_{part}": 1 for part in ("corner", "side", *(f"{way}_{plate}" for way in ("up", "down", "left", "right") for plate in ("first", "second")))}   # of `heat_glass.py`, and the blocks each shows across


def metal_pictures() -> dict[str, Any]:
    """The rims of the forged metals, their single plates, and the glass and iron of the forge windows, by texture name."""
    import heat_glass
    import hewn_stone
    import plate_metals
    import plate_rims
    ink = lambda name: (hewn_stone if name in hewn_stone.TONES else plate_metals).ink(name)
    return {name: plate_rims.sheet(ink(name.removesuffix("_rim"))) for name in RIMS} | {name: plate_metals.tile(name.removesuffix("_tile")) for name in SINGLE} | heat_glass.pictures()


def blocks_across(name: str) -> tuple[int, int]:
    """How many blocks a texture shows side by side and one below the other, pictures of a loop included."""
    if name in LAVA:
        from ship_parts import forge_lava
        return tuple(pixels // forge_lava.PX for pixels in lava_size(name))
    if name in WATER:
        drawn = importlib.import_module(WATER[name][0])
        return drawn.BLOCKS, drawn.BLOCKS * drawn.FRAMES
    if f"{name}.png" in LIGHT_FILES:
        import rising_light
        return 1, rising_light.HIGH // rising_light.WIDE * rising_light.FRAMES
    if name in faction_blocks.joined_names() or name in RIMS:
        return 16, 16
    if name in FORGE_WINDOWS:
        return FORGE_WINDOWS[name], FORGE_WINDOWS[name]
    if name in wing_pictures.across():
        return wing_pictures.across()[name]
    wide = (WIDE | solaric_cogs.across()).get(name, 1)
    return wide, wide


def families() -> list[set[str]]:
    """Block textures that lie side by side and so must have pixels of one size: all of a material's own, with every shape and joined sheet of it, and materials that go on in each other."""
    ids = sorted((m.id for m in building_blocks.BLOCKS), key=len, reverse=True)
    owner = lambda texture: next((i for i in ids if texture == i or texture.startswith(i + "_")), "")
    of = {m.id: {m.id} for m in building_blocks.BLOCKS}
    for m in building_blocks.BLOCKS:
        for shape in m.shapes:
            models = building_blocks.SHAPES[shape](m)[1].values()
            used = {t.removeprefix("neutron:block/") for model in models for t in _textures(model) if t.startswith("neutron:block/")}
            of[m.id] |= {t for t in used if owner(t) in (m.id, "")}
    for group in building_blocks.TOUCHING:
        whole = set().union(*(of[i] for i in group))
        of |= {i: whole for i in group}
    joined = set(faction_blocks.joined_names())
    of |= {m.id: of[m.id] | {f"{m.id}_rim"} for m in building_blocks.BLOCKS if m.rim}
    return [family | {f"{t}_joined" for t in family} & joined for family in {id(f): f for f in of.values()}.values()]


def _textures(model: Any) -> list[str]:
    """All that a model shows as textures, in its parts too. The texture of its breaking particles is not part of its look."""
    if isinstance(model, dict):
        own = [v for k, v in model.get("textures", {}).items() if isinstance(v, str) and k != "particle"]
        return own + [t for k, v in model.items() if k != "textures" for t in _textures(v)]
    return [t for v in model for t in _textures(v)] if isinstance(model, list) else []


def _look(name: str, models: dict[str, Any]) -> set[str]:
    """All textures that a model of ours shows: its own, those of its parts, and what it takes over from the models above it, with every slot filled in."""
    def shown(model: Any, slots: dict[str, str]) -> set[str]:
        if isinstance(model, list):
            return set().union(*(shown(part, slots) for part in model))
        if not isinstance(model, dict):
            return set()
        line, above = [model], model.get("parent")
        while isinstance(above, str) and above.startswith("neutron:") and above.removeprefix("neutron:") in models and len(line) < 50:
            line.append(models[above.removeprefix("neutron:")])
            above = line[-1].get("parent")
        for one in reversed(line):   # the nearest word on a slot counts
            slots = slots | {k: v for k, v in one.get("textures", {}).items() if isinstance(v, str)}
        def filled(texture: str) -> str:
            for _ in range(50):
                if not texture.startswith("#"):
                    break
                texture = slots.get(texture[1:], "")
            return texture
        own = {filled(slots[k]) for one in line for k in one.get("textures", {}) if k != "particle" and k in slots}
        return own.union(*(shown(part, slots) for one in line for k, part in one.items() if k != "textures"))
    return shown(models[name], {})


def check_texture_sizes(textures: Path) -> list[str]:
    """Every texture has one of our sizes, counted in pixels for each block it shows, and those of one family, one model or one block have the same (D-084).

    From 128 upwards it needs a reason in `faction_blocks.LARGE`. 512 is for one single picture on a model that our own code draws, so it is
    refused in the folders `block` and `item`, whose pictures all go into the one atlas of the blocks.
    """
    plain = {f"block/{name}" for name, tile in faction_blocks.shipped_tiles().items() if len({ink for row in tile.rows for ink in row}) == 1}   # one color all over shows no pixels, so it fits beside any size
    errors, pixels = [], {}
    for png in sorted(textures.rglob("*.png")):
        name, where = png.relative_to(textures).with_suffix("").as_posix(), f"{png.relative_to(textures.parent)}"
        try:
            wide, high = _png_dimensions(png)
        except Exception as exc:
            errors.append(f"{where}: invalid PNG ({exc})")
            continue
        across, down = blocks_across(name.removeprefix("block/")) if name.startswith("block/") else (1, 1)
        size = wide // across
        if size not in faction_blocks.SIZES or (wide, high) != (size * across, size * down):
            wanted = ", ".join(f"{s * across}x{s * down}" for s in faction_blocks.SIZES)
            errors.append(f"{where}: {wide}x{high} pixels; it may have {wanted}")
            continue
        if size >= 128 and not faction_blocks.LARGE.get(name, "").strip():
            errors.append(f"{where}: {size} pixels a block need a reason in faction_blocks.LARGE")
        if size == 512 and name.startswith(("block/", "item/")):
            errors.append(f"{where}: 512 pixels are for one single picture outside the atlas of the blocks, not for blocks and items")
        if name not in plain:
            pixels[name] = size

    def mixed(used: Any) -> str:
        sizes = {t: pixels[t] for t in sorted({t.removeprefix("neutron:") for t in used}) if t in pixels}
        return ", ".join(f"{t.removeprefix('block/')} {s}" for t, s in sizes.items()) if len(set(sizes.values())) > 1 else ""

    for family in families():
        if found := mixed(f"block/{t}" for t in family):
            errors.append(f"textures of one family have pixels of different size: {found}")
    for group in building_blocks.DRAWN_TOGETHER:
        if found := mixed(f"block/{t}" for t in group):
            errors.append(f"textures that the game's code puts on one thing have pixels of different size: {found}")
    folder = textures.parent / "models"
    models = {path.relative_to(folder).with_suffix("").as_posix(): json.loads(path.read_text(encoding="utf-8")) for path in sorted(folder.rglob("*.json"))}
    looks = {name: _look(name, models) for name in models}
    for name, used in looks.items():
        if found := mixed(used):
            errors.append(f"models/{name}.json: one model has pixels of different size: {found}; draw a copy in the model's own size")
    for path in sorted((textures.parent / "blockstates").glob("*.json")):
        parts = {ref.removeprefix("neutron:") for ref in state_models(json.loads(path.read_text(encoding="utf-8")))}
        if not any(mixed(looks.get(part, ())) for part in parts) and (found := mixed(t for part in parts for t in looks.get(part, ()))):
            errors.append(f"blockstates/{path.name}: one block has pixels of different size: {found}")
    return errors


OWNED = Path("assets-src") / "building_blocks.json"
RESOURCES = Path("common") / "src" / "main" / "resources"
LANG = "assets/neutron/lang/en_us.json"


def owned_by_building_blocks() -> dict[str, Any]:
    """All that the building blocks put into the mod: whole files, and entries in files shared with other content."""
    tiles = [f"assets/neutron/textures/block/{name}.png" for name in faction_blocks.shipped_tiles()]
    return {"files": sorted([*building_blocks.files(), *texts(), *tiles, *(f"assets/neutron/textures/block/{n}.png" for n in faction_blocks.joined_names()), *(f"assets/neutron/textures/block/{f}" for f in (*LAVA_FILES, *WATER_FILES, *LIGHT_FILES)), *(f"assets/neutron/textures/block/{n}.png" for n in (*WIDE, *RIMS, *SINGLE, *FORGE_WINDOWS, *solaric_cogs.across(), *wing_pictures.pictures()))]), "tags": building_blocks.tags(), "names": sorted(building_blocks.names())}


def _member(value: Any) -> str:
    """Id of a tag member, which may stand alone or in an object such as `{"id": ..., "required": false}`."""
    return value["id"] if isinstance(value, dict) else value


def merged_tag(tag: dict[str, Any], ours: list[str], dropped: set[str]) -> dict[str, Any]:
    """The tag with our plain members brought up to date; everything else in it stays as it was found."""
    values = [v for v in tag.get("values", []) if not (isinstance(v, str) and v in dropped)]
    there = {_member(v) for v in values}
    return tag | {"values": values + [m for m in ours if m not in there]}


def write_building_blocks(root: Path) -> None:
    """Write the current files and entries, and remove those an earlier run made that are no longer in the list."""
    base, now = root / RESOURCES, owned_by_building_blocks()
    record = root / OWNED
    before = json.loads(record.read_text(encoding="utf-8")) if record.is_file() else {"files": [], "tags": {}, "names": []}
    for rel in set(before["files"]) - set(now["files"]):
        path = (base / rel).resolve()
        if not path.is_relative_to(base.resolve()):
            raise ValueError(f"{OWNED} names a file outside the resources: {rel}")
        path.unlink(missing_ok=True)

    def write(rel: str, data: Any) -> None:
        path = base / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

    for rel, data in building_blocks.files().items():
        write(rel, data)
    for rel, text in texts().items():
        (base / rel).parent.mkdir(parents=True, exist_ok=True)
        (base / rel).write_text(text, encoding="utf-8")
    for name, tile in faction_blocks.shipped_tiles().items():
        path = base / "assets" / "neutron" / "textures" / "block" / f"{name}.png"
        path.parent.mkdir(parents=True, exist_ok=True)
        tile_image(tile).save(path)
    for name, data in (lava_files() | water_files() | light_files()).items():
        (base / "assets" / "neutron" / "textures" / "block" / name).write_bytes(data)
    for name, picture in (wide_pictures() | metal_pictures() | solaric_cogs.pictures() | wing_pictures.pictures()).items():
        _pil()[0].fromarray(picture).save(base / "assets" / "neutron" / "textures" / "block" / f"{name}.png", optimize=True)
    import plate_rims
    (base / "assets" / "neutron" / "rim_stamps.json").write_text(json.dumps({"stamps": plate_rims.STAMPS}) + "\n", encoding="utf-8")
    for name, draw in faction_blocks.JOINED.items():
        (base / "assets" / "neutron" / "textures" / "block" / f"{name}_joined.png").write_bytes(joined_file(draw))
    for rel in sorted({*before["tags"], *now["tags"]}):
        path, ours = base / rel, now["tags"].get(rel, [])
        found = json.loads(path.read_text(encoding="utf-8")) if path.is_file() else {}
        tag = merged_tag(found or {"replace": False}, ours, set(before["tags"].get(rel, [])) - set(ours))
        if tag != found and (found or ours):
            write(rel, tag)
    lang = json.loads((base / LANG).read_text(encoding="utf-8")) if (base / LANG).is_file() else {}
    dropped = set(before["names"]) - set(now["names"])
    named = {k: v for k, v in lang.items() if k not in dropped} | building_blocks.names()
    if named != lang:
        write(LANG, named)
    record.parent.mkdir(parents=True, exist_ok=True)
    record.write_text(json.dumps(now, indent=1) + "\n", encoding="utf-8")


LFS_POINTER = "version https://git-lfs"
FETCH_MODELS = 'git lfs pull --include "common/src/main/resources/**"'


def check_building_blocks(root: Path) -> list[str]:
    """Differences between the list and the files on disk, leftovers included."""
    base, now, fix = root / RESOURCES, owned_by_building_blocks(), "run `just assets-gen`"
    record = root / OWNED
    if not record.is_file() or json.loads(record.read_text(encoding="utf-8")) != now:
        return [f"{OWNED} does not match scripts/building_blocks.py; {fix}"]
    errors = [f"{rel} is missing; {fix}" for rel in now["files"] if not (base / rel).is_file()]
    errors += [f"{rel} differs from the list; {fix}" for rel, data in building_blocks.files().items() if (base / rel).is_file() and json.loads((base / rel).read_text(encoding="utf-8")) != data]
    for rel, wanted in texts().items():
        there = (base / rel).read_text(encoding="utf-8") if (base / rel).is_file() else wanted
        if there.startswith(LFS_POINTER):
            errors.append(f"{rel} is not fetched, only its Git LFS pointer is here; run `{FETCH_MODELS}`")
        elif there != wanted:
            errors.append(f"{rel} differs from the list; {fix}")
    for rel, members in now["tags"].items():
        there = json.loads((base / rel).read_text(encoding="utf-8")).get("values", []) if (base / rel).is_file() else []
        lost = set(members) - {_member(v) for v in there}
        errors += [f"{rel} lacks {m}; {fix}" for m in sorted(lost)]
    lang = json.loads((base / LANG).read_text(encoding="utf-8"))
    return errors + [f"{LANG} lacks {k}; {fix}" for k, v in building_blocks.names().items() if lang.get(k) != v]


def state_models(blockstate: dict) -> list[str]:
    """Every model a blockstate can show, through weighted lists and multipart rules."""
    entries = [*blockstate.get("variants", {}).values(), *(p["apply"] for p in blockstate.get("multipart", []))]
    return [e["model"] for entry in entries for e in (entry if isinstance(entry, list) else [entry])]


def cube_element(
    name: str,
    from_xyz: list[float],
    to_xyz: list[float],
    faces_tex: dict[str, str],
) -> dict:
    return {
        "name": name,
        "from": from_xyz,
        "to": to_xyz,
        "faces": {
            face: {"texture": f"#{tex}"}
            for face, tex in faces_tex.items()
        },
    }


def all_faces(tex: str) -> dict[str, str]:
    return {d: tex for d in ("north", "south", "east", "west", "up", "down")}


def build_block_models() -> dict[str, dict]:
    """3D Blockbench-compatible Minecraft block models for core M1/M2 machines."""
    return {
        "shield_projector": {
            "parent": "block/block",
            "textures": {
                "base": "neutron:block/brass_casing",
                "top": "neutron:block/shield_projector_top",
                "coil": "neutron:block/flux_generator_side",
                "crystal": "neutron:block/neutron_crystal",
                "particle": "neutron:block/brass_casing",
            },
            "elements": [
                cube_element("pedestal_base", [0, 0, 0], [16, 4, 16], {**all_faces("base"), "up": "top"}),
                cube_element("emitter_collar", [2, 4, 2], [14, 9, 14], all_faces("coil")),
                cube_element("focus_ring_n", [3, 9, 2], [13, 11, 4], all_faces("base")),
                cube_element("focus_ring_s", [3, 9, 12], [13, 11, 14], all_faces("base")),
                cube_element("focus_ring_w", [2, 9, 4], [4, 11, 12], all_faces("base")),
                cube_element("focus_ring_e", [12, 9, 4], [14, 11, 12], all_faces("base")),
                cube_element("levitating_crystal", [5, 10, 5], [11, 16, 11], all_faces("crystal")),
            ],
        },
        "kinetic_flux_generator": {
            "parent": "block/block",
            "textures": {
                "frame": "neutron:block/brass_casing",
                "coil": "neutron:block/flux_generator_side",
                "core": "neutron:block/neutron_crystal",
                "particle": "neutron:block/brass_casing",
            },
            "elements": [
                cube_element("bottom_plate", [0, 0, 0], [16, 3, 16], all_faces("frame")),
                cube_element("top_plate", [0, 13, 0], [16, 16, 16], all_faces("frame")),
                cube_element("rotor_core", [4, 3, 4], [12, 13, 12], all_faces("core")),
                cube_element("coil_post_nw", [1, 3, 1], [4, 13, 4], all_faces("coil")),
                cube_element("coil_post_ne", [12, 3, 1], [15, 13, 4], all_faces("coil")),
                cube_element("coil_post_sw", [1, 3, 12], [4, 13, 15], all_faces("coil")),
                cube_element("coil_post_se", [12, 3, 12], [15, 13, 15], all_faces("coil")),
            ],
        },
        "viscous_turbine": {
            "parent": "block/block",
            "textures": {
                "frame": "neutron:block/brass_casing",
                "honey": "neutron:block/viscous_turbine_side",
                "hull": "neutron:block/andesite_hull",
                "particle": "neutron:block/viscous_turbine_side",
            },
            "elements": [
                cube_element("lower_cap", [0, 0, 0], [16, 2, 16], all_faces("frame")),
                cube_element("upper_cap", [0, 14, 0], [16, 16, 16], all_faces("frame")),
                cube_element("honey_chamber", [2, 2, 2], [14, 14, 14], all_faces("honey")),
                cube_element("strut_nw", [0, 2, 0], [2, 14, 2], all_faces("hull")),
                cube_element("strut_ne", [14, 2, 0], [16, 14, 2], all_faces("hull")),
                cube_element("strut_sw", [0, 2, 14], [2, 14, 16], all_faces("hull")),
                cube_element("strut_se", [14, 2, 14], [16, 14, 16], all_faces("hull")),
            ],
        },
        "emp_turret_base": {
            "parent": "block/block",
            "textures": {
                "hull": "neutron:block/andesite_hull",
                "brass": "neutron:block/brass_casing",
                "emp": "neutron:block/emp_coil",
                "particle": "neutron:block/andesite_hull",
            },
            "elements": [
                cube_element("turret_plinth", [0, 0, 0], [16, 5, 16], all_faces("hull")),
                cube_element("slew_ring", [2, 5, 2], [14, 8, 14], all_faces("brass")),
                cube_element("capacitor_left", [1, 8, 3], [5, 14, 11], all_faces("emp")),
                cube_element("capacitor_right", [11, 8, 3], [15, 14, 11], all_faces("emp")),
                cube_element("emp_barrel", [6, 9, 3], [10, 13, 16], all_faces("emp")),
            ],
        },
        "accelerator_breech": {
            "parent": "block/block",
            "textures": {
                "hull": "neutron:block/andesite_hull",
                "brass": "neutron:block/brass_casing",
                "coil": "neutron:block/accelerator_coil",
                "coolant": "neutron:block/coolant_jacket",
                "particle": "neutron:block/andesite_hull",
            },
            "elements": [
                cube_element("recoil_brace", [2, 0, 0], [14, 3, 16], all_faces("brass")),
                cube_element("breech_block", [0, 3, 0], [16, 15, 13], all_faces("hull")),
                cube_element("injector_core", [3, 4, 13], [13, 14, 16], all_faces("coil")),
                cube_element("coolant_rail_left", [0, 13, 1], [3, 16, 16], all_faces("coolant")),
                cube_element("coolant_rail_right", [13, 13, 1], [16, 16, 16], all_faces("coolant")),
            ],
        },
        "accelerator_coil": {
            "parent": "block/block",
            "textures": {
                "brass": "neutron:block/brass_casing",
                "coil": "neutron:block/accelerator_coil",
                "coolant": "neutron:block/coolant_jacket",
                "crystal": "neutron:block/neutron_crystal",
                "particle": "neutron:block/accelerator_coil",
            },
            "elements": [
                cube_element("coil_ring_front", [1, 1, 0], [15, 15, 3], all_faces("brass")),
                cube_element("coil_ring_back", [1, 1, 13], [15, 15, 16], all_faces("brass")),
                cube_element("accelerator_tube", [3, 3, 0], [13, 13, 16], all_faces("coil")),
                cube_element("beam_conduit", [6, 6, 0], [10, 10, 16], all_faces("crystal")),
                cube_element("coolant_pipe_top", [6, 13, 0], [10, 16, 16], all_faces("coolant")),
                cube_element("coolant_pipe_bottom", [6, 0, 0], [10, 3, 16], all_faces("coolant")),
            ],
        },
        "neutron_crystal_block": {
            "parent": "block/cube_all",
            "textures": {
                "all": "neutron:block/neutron_crystal",
            },
        },
    }


def build_bbmodel(name: str, model: dict, mod_assets: Path) -> dict:
    """Convert a Minecraft JSON block model into a valid Blockbench 4.10 `.bbmodel` mockup file."""
    tex_map = model.get("textures", {})
    # Collect unique referenced neutron:* textures (excluding `particle`) in stable order.
    tex_ref_to_idx: dict[str, int] = {}
    bb_textures: list[dict[str, Any]] = []
    for key, ref in tex_map.items():
        if key == "particle" or not ref.startswith("neutron:"):
            continue
        if ref not in tex_ref_to_idx:
            rel_tex = ref.removeprefix("neutron:")
            tex_file = mod_assets / "textures" / f"{rel_tex}.png"
            idx = len(bb_textures)
            tex_ref_to_idx[ref] = idx
            rel_from_bb = f"../../common/src/main/resources/assets/neutron/textures/{rel_tex}.png"
            b64 = base64.b64encode(tex_file.read_bytes()).decode("ascii")
            bb_textures.append(
                {
                    "name": f"{rel_tex.split('/')[-1]}.png",
                    "id": str(idx),
                    "relative_path": rel_from_bb,
                    "source": f"data:image/png;base64,{b64}",
                }
            )

    elements = []
    outliner = []
    for idx, el in enumerate(model.get("elements", [])):
        uid = str(uuid.uuid5(uuid.NAMESPACE_DNS, f"neutron.{name}.{idx}.{el['name']}"))
        f_from = el["from"]
        f_to = el["to"]
        bb_faces = {}
        for face in ("north", "east", "south", "west", "up", "down"):
            face_ref = el.get("faces", {}).get(face, {}).get("texture", "").lstrip("#")
            resolved_ref = tex_map.get(face_ref, "")
            tex_idx = tex_ref_to_idx.get(resolved_ref, 0)
            bb_faces[face] = {"uv": [0, 0, 16, 16], "texture": tex_idx}
        elements.append(
            {
                "name": el["name"],
                "from": f_from,
                "to": f_to,
                "autouv": 0,
                "color": idx % 8,
                "origin": [
                    (f_from[0] + f_to[0]) / 2.0,
                    (f_from[1] + f_to[1]) / 2.0,
                    (f_from[2] + f_to[2]) / 2.0,
                ],
                "faces": bb_faces,
                "type": "cube",
                "uuid": uid,
            }
        )
        outliner.append(uid)

    return {
        "meta": {"format_version": "4.10", "model_format": "java_block", "box_uv": False},
        "name": name,
        "model_identifier": f"neutron:{name}",
        "resolution": {"width": 16, "height": 16},
        "elements": elements,
        "outliner": outliner,
        "textures": bb_textures,
    }


def write_preview_atlas(textures: dict[str, Any], out_path: Path) -> None:
    """A showcase of all generated game textures, each as large as the others."""
    Image, ImageDraw = _pil()
    scale = 8
    tile = 16 * scale
    cols = 5
    keys = sorted(textures.keys())
    rows = math.ceil(len(keys) / cols)
    pad = 24
    label_h = 26
    w = pad + cols * (tile + pad)
    h = pad + rows * (tile + label_h + pad) + 32

    sheet = Image.new("RGBA", (w, h), (22, 26, 34, 255))
    draw = ImageDraw.Draw(sheet)
    draw.text((pad, 10), "Stormkeel - Procedural Create-Palette Texture Atlas (Nearest-Neighbor)", fill=(228, 186, 92, 255))

    for i, key in enumerate(keys):
        col = i % cols
        row = i // cols
        x = pad + col * (tile + pad)
        y = 36 + pad + row * (tile + label_h + pad)
        draw.rectangle([x - 2, y - 2, x + tile + 1, y + tile + 1], outline=(74, 80, 88, 255), fill=(34, 38, 46, 255))
        up = textures[key].resize((tile, tile), Image.Resampling.NEAREST)
        sheet.alpha_composite(up, (x, y))
        short_name = key.split("/", 1)[1]
        draw.text((x, y + tile + 6), short_name, fill=(196, 212, 224, 255))

    out_path.parent.mkdir(parents=True, exist_ok=True)
    sheet.save(out_path)


def _draw_textured_quad(
    canvas: Any,
    zbuf: list[float],
    tex: Any,
    quad_pts: list[tuple[float, float]],
    quad_depths: list[float],
    shade: float,
) -> None:
    """Affine-map a nearest-neighbor pixel texture onto a 3D isometric face with exact Z-buffering."""
    xs = [p[0] for p in quad_pts]
    ys = [p[1] for p in quad_pts]
    min_x = max(0, int(math.floor(min(xs))))
    max_x = min(canvas.width - 1, int(math.ceil(max(xs))))
    min_y = max(0, int(math.floor(min(ys))))
    max_y = min(canvas.height - 1, int(math.ceil(max(ys))))
    if max_x < min_x or max_y < min_y:
        return

    p00, p10, _p11, p01 = quad_pts
    d00, d10, _d11, d01 = quad_depths
    ux, uy = p10[0] - p00[0], p10[1] - p00[1]
    vx, vy = p01[0] - p00[0], p01[1] - p00[1]
    det = ux * vy - uy * vx
    if abs(det) < 1e-6:
        return
    inv_det = 1.0 / det

    tw, th = tex.size
    tpx = tex.convert("RGBA").load()
    cpx = canvas.load()
    w = canvas.width

    for py in range(min_y, max_y + 1):
        dy = (py + 0.5) - p00[1]
        row_off = py * w
        for px_i in range(min_x, max_x + 1):
            dx = (px_i + 0.5) - p00[0]
            u = (dx * vy - dy * vx) * inv_det
            v = (ux * dy - uy * dx) * inv_det
            if 0.0 <= u <= 1.0 and 0.0 <= v <= 1.0:
                depth = d00 + u * (d10 - d00) + v * (d01 - d00)
                idx = row_off + px_i
                if depth < zbuf[idx] - 1e-4:
                    continue
                tx = min(tw - 1, int(u * tw))
                ty = min(th - 1, int(v * th))
                r, g, b, a = tpx[tx, ty]
                if a == 0:
                    continue
                is_emissive = (b > 200 and g > 170) or (r > 190 and b > 210) or (r > 235 and g > 180 and b < 90)
                f = max(shade, 1.0) if is_emissive else shade
                sr = min(255, int(r * f))
                sg = min(255, int(g * f))
                sb = min(255, int(b * f))
                if a >= 250:
                    zbuf[idx] = depth
                    cpx[px_i, py] = (sr, sg, sb, 255)
                else:
                    br, bg, bb, _ = cpx[px_i, py]
                    af = a / 255.0
                    zbuf[idx] = depth
                    cpx[px_i, py] = (
                        int(sr * af + br * (1.0 - af)),
                        int(sg * af + bg * (1.0 - af)),
                        int(sb * af + bb * (1.0 - af)),
                        255,
                    )


def write_isometric_models_preview(models: dict[str, dict], textures: dict[str, Any], out_path: Path) -> None:
    """Real Z-buffered pixel-textured 3D isometric renderer for all multi-element Minecraft JSON block models."""
    Image, ImageDraw = _pil()
    custom = [(k, v) for k, v in models.items() if "elements" in v]
    cols = 3
    rows = math.ceil(len(custom) / cols)
    cell_w, cell_h = 300, 260
    pad = 24
    w = pad + cols * (cell_w + pad)
    h = 44 + pad + rows * (cell_h + pad)

    img = Image.new("RGBA", (w, h), (16, 20, 28, 255))
    draw = ImageDraw.Draw(img)
    for gx in range(0, w, 24):
        draw.line([(gx, 0), (gx, h)], fill=(24, 31, 44, 255), width=1)
    for gy in range(0, h, 24):
        draw.line([(0, gy), (w, gy)], fill=(24, 31, 44, 255), width=1)
    draw.text((pad, 14), "Stormkeel - Z-Buffered 3D Render of Generated Minecraft JSON & Blockbench (.bbmodel) Blocks", fill=(128, 246, 255, 255))

    tex_lookup = {f"neutron:{k}": v for k, v in textures.items()}

    def proj(x: float, y: float, z: float, ox: float, oy: float, s: float) -> tuple[float, float]:
        sx = ox + (x - z) * 0.866 * s
        sy = oy + (x + z) * 0.5 * s - y * s
        return (sx, sy)

    def cam_depth(x: float, y: float, z: float) -> float:
        # Orthographic camera looks from (+1, +1, +1) toward origin: larger (x + y + z) is closer.
        return x + y + z

    zbuf = [-1e9] * (w * h)

    for idx, (name, model) in enumerate(custom):
        col = idx % cols
        row = idx // cols
        bx = pad + col * (cell_w + pad)
        by = 48 + pad + row * (cell_h + pad)
        draw.rectangle([bx, by, bx + cell_w, by + cell_h], outline=(56, 68, 86, 255), fill=(21, 27, 38, 255))

        ox = bx + cell_w / 2.0
        oy = by + cell_h * 0.57
        scale = 6.2

        shadow_poly = [
            proj(-8.5, 0.0, -8.5, ox, oy + 4, scale),
            proj(8.5, 0.0, -8.5, ox, oy + 4, scale),
            proj(8.5, 0.0, 8.5, ox, oy + 4, scale),
            proj(-8.5, 0.0, 8.5, ox, oy + 4, scale),
        ]
        draw.polygon(shadow_poly, fill=(10, 13, 19, 255))

        tex_map = model.get("textures", {})
        for el in model["elements"]:
            x0, y0, z0 = el["from"]
            x1, y1, z1 = el["to"]
            x0 -= 8.0
            x1 -= 8.0
            z0 -= 8.0
            z1 -= 8.0

            def face_tex(face_name: str) -> Any:
                ref = el.get("faces", {}).get(face_name, {}).get("texture", "")
                resolved = tex_map.get(ref.lstrip("#"), "")
                if resolved not in tex_lookup:
                    raise KeyError(f"no picture for {name}, {face_name} face: looked for {resolved or ref or 'a texture'} among the generated ones")
                return tex_lookup[resolved]

            p_south = [
                proj(x0, y1, z1, ox, oy, scale),
                proj(x1, y1, z1, ox, oy, scale),
                proj(x1, y0, z1, ox, oy, scale),
                proj(x0, y0, z1, ox, oy, scale),
            ]
            d_south = [cam_depth(x0, y1, z1), cam_depth(x1, y1, z1), cam_depth(x1, y0, z1), cam_depth(x0, y0, z1)]

            p_east = [
                proj(x1, y1, z1, ox, oy, scale),
                proj(x1, y1, z0, ox, oy, scale),
                proj(x1, y0, z0, ox, oy, scale),
                proj(x1, y0, z1, ox, oy, scale),
            ]
            d_east = [cam_depth(x1, y1, z1), cam_depth(x1, y1, z0), cam_depth(x1, y0, z0), cam_depth(x1, y0, z1)]

            p_top = [
                proj(x0, y1, z0, ox, oy, scale),
                proj(x1, y1, z0, ox, oy, scale),
                proj(x1, y1, z1, ox, oy, scale),
                proj(x0, y1, z1, ox, oy, scale),
            ]
            d_top = [cam_depth(x0, y1, z0), cam_depth(x1, y1, z0), cam_depth(x1, y1, z1), cam_depth(x0, y1, z1)]

            _draw_textured_quad(img, zbuf, face_tex("south"), p_south, d_south, 0.76)
            _draw_textured_quad(img, zbuf, face_tex("east"), p_east, d_east, 0.92)
            _draw_textured_quad(img, zbuf, face_tex("up"), p_top, d_top, 1.08)

        draw.text((bx + 12, by + cell_h - 22), f"neutron:{name} ({len(model['elements'])} cubes)", fill=(228, 186, 92, 255))

    out_path.parent.mkdir(parents=True, exist_ok=True)
    img.save(out_path)


def quantize_to_palette(src: Path, dst: Path, size: int) -> None:
    """Downscale an image with nearest-neighbor / box filtering and snap colors to Create palette."""
    Image, _ = _pil()
    img = Image.open(src).convert("RGBA").resize((size, size), Image.Resampling.BOX)
    palette_rgb = list(PALETTE.values())
    px = img.load()
    for y in range(size):
        for x in range(size):
            r, g, b, a = px[x, y]
            if a < 128:
                px[x, y] = (0, 0, 0, 0)
                continue
            best = min(palette_rgb, key=lambda c: (c[0] - r) ** 2 + (c[1] - g) ** 2 + (c[2] - b) ** 2)
            px[x, y] = (best[0], best[1], best[2], 255)
    dst.parent.mkdir(parents=True, exist_ok=True)
    img.save(dst)


def write_still_water(mod_assets: Path) -> None:
    """Blockstate and models of the pond, one model for each look, which also knows the pictures of the others for its borders; the client turns the picture by the block's axis. Its bucket is the game's own with our water in it."""
    looks = [kind for module, kind in WATER.values() if module == "still_water"]
    files = {"blockstates/still_water": {"variants": {f"axis={axis},look={look}": {"model": f"neutron:block/still_water_{look}"} for look in looks for axis in "xz"}},
             "models/item/still_water_bucket": {"parent": "minecraft:item/generated", "textures": {"layer0": "minecraft:item/bucket", "layer1": "neutron:item/still_water_bucket"}}}
    for look in looks:
        files[f"models/block/still_water_{look}"] = {"loader": "neutron:still_water", "blocks": 8, "light": 13, "textures": {"all": f"neutron:block/still_water_{look}", "particle": "neutron:block/still_water_plain"} | {other: f"neutron:block/still_water_{other}" for other in looks}}
    for rel, data in files.items():
        path = mod_assets / f"{rel}.json"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")


def write_deep_lava(mod_assets: Path) -> None:
    """The game draws the liquid itself; its model only says of what it splashes."""
    files = {"blockstates/deep_lava": {"multipart": [{"when": {"level": "|".join(map(str, range(16))), "run": "|".join(map(str, range(33)))}, "apply": {"model": "neutron:block/deep_lava"}}]},   # one look, but the tools read here which states there are
             "models/block/deep_lava": {"textures": {"particle": "neutron:block/deep_lava_pool_0_0"}},
             "models/item/deep_lava_bucket": {"parent": "minecraft:item/generated", "textures": {"layer0": "minecraft:item/bucket", "layer1": "neutron:item/deep_lava_bucket"}}}
    for rel, data in files.items():
        (mod_assets / f"{rel}.json").write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")


def generate_all(root: Path) -> None:
    mod_assets = root / "common" / "src" / "main" / "resources" / "assets" / "neutron"
    bb_dir = root / "assets-src" / "blockbench"
    textures = build_textures()
    for rel, img in textures.items():
        path = mod_assets / "textures" / f"{rel}.png"
        path.parent.mkdir(parents=True, exist_ok=True)
        img.save(path)

    models = build_block_models()
    for name, model in models.items():
        # Block model
        mpath = mod_assets / "models" / "block" / f"{name}.json"
        mpath.parent.mkdir(parents=True, exist_ok=True)
        mpath.write_text(json.dumps(model, indent=2) + "\n", encoding="utf-8")

        # Blockstate
        bpath = mod_assets / "blockstates" / f"{name}.json"
        bpath.parent.mkdir(parents=True, exist_ok=True)
        bstate = {"variants": {"": {"model": f"neutron:block/{name}"}}}
        bpath.write_text(json.dumps(bstate, indent=2) + "\n", encoding="utf-8")

        # Block item model
        ipath = mod_assets / "models" / "item" / f"{name}.json"
        ipath.parent.mkdir(parents=True, exist_ok=True)
        ipath.write_text(json.dumps({"parent": f"neutron:block/{name}"}, indent=2) + "\n", encoding="utf-8")

        # Blockbench .bbmodel mockup for multi-element custom blocks
        if "elements" in model:
            bb_dir.mkdir(parents=True, exist_ok=True)
            (bb_dir / f"{name}.bbmodel").write_text(
                json.dumps(build_bbmodel(name, model, mod_assets), indent=2) + "\n", encoding="utf-8"
            )

    # Standalone item models
    for item_name in ("armor_plate", "resonant_crystal", "emp_launcher", "neutron_blueprint"):
        ipath = mod_assets / "models" / "item" / f"{item_name}.json"
        ipath.parent.mkdir(parents=True, exist_ok=True)
        ipath.write_text(
            json.dumps(
                {"parent": "minecraft:item/generated", "textures": {"layer0": f"neutron:item/{item_name}"}},
                indent=2,
            )
            + "\n",
            encoding="utf-8",
        )

    write_still_water(mod_assets)
    write_deep_lava(mod_assets)

    # English language file. Names of sounds and anything else already in it stay.
    lpath = mod_assets / "lang" / "en_us.json"
    lang = json.loads(lpath.read_text(encoding="utf-8")) if lpath.is_file() else {}
    named = lang | {
        "itemGroup.neutron": "Stormkeel",
        "block.neutron.shield_projector": "Energy Shield Projector",
        "block.neutron.kinetic_flux_generator": "Kinetic Flux Generator",
        "block.neutron.viscous_turbine": "Honey Viscous Turbine",
        "block.neutron.emp_turret_base": "EMP Launcher Turret",
        "block.neutron.accelerator_breech": "Particle Accelerator Breech",
        "block.neutron.accelerator_coil": "Particle Accelerator Coil Ring",
        "block.neutron.neutron_crystal_block": "Resonant Neutron Crystal Block",
        "item.neutron.armor_plate": "Armor Plate",
        "item.neutron.resonant_crystal": "Resonant Neutron Crystal",
        "item.neutron.emp_launcher": "EMP Pulse Launcher",
        "item.neutron.neutron_blueprint": "Neutron Airship Blueprint",
        "block.neutron.still_water": "Still Water",
        "item.neutron.still_water_bucket": "Still Water Bucket",
        "block.neutron.deep_lava": "Deep Lava",
        "item.neutron.deep_lava_bucket": "Deep Lava Bucket",
    }
    if named != lang:
        lpath.parent.mkdir(parents=True, exist_ok=True)
        lpath.write_text(json.dumps(named, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    write_building_blocks(root)
    fae_flora.write(root)
    fae_decor.write(root)
    fae_cherry.write(root)
    fae_reading.write(root)
    dwarven_furniture.write(root)

    write_preview_atlas(textures, root / "docs" / "assets" / "concept" / "texture-atlas-preview.png")
    write_isometric_models_preview(models, textures, root / "docs" / "assets" / "concept" / "models-3d-preview.png")


def _png_dimensions(path: Path) -> tuple[int, int]:
    """Pure-stdlib PNG signature + IHDR width/height reader so `--check` works with zero external deps."""
    raw = path.read_bytes()
    if len(raw) < 24 or raw[:8] != b"\x89PNG\r\n\x1a\n" or raw[12:16] != b"IHDR":
        raise ValueError("not a valid PNG header")
    return struct.unpack(">II", raw[16:24])


def check_all(root: Path) -> list[str]:
    errors: list[str] = []
    mod_assets = root / "common" / "src" / "main" / "resources" / "assets" / "neutron"
    bb_dir = root / "assets-src" / "blockbench"

    if not mod_assets.is_dir():
        return [f"missing mod assets directory: {mod_assets}"]

    # 1. Verify the size of every texture
    if not any((mod_assets / "textures").rglob("*.png")):
        errors.append("no PNG textures found under mod assets")
    errors += check_texture_sizes(mod_assets / "textures")

    # 2. Verify every blockstate points to a real model
    for bstate_file in sorted((mod_assets / "blockstates").glob("*.json")):
        data = json.loads(bstate_file.read_text(encoding="utf-8"))
        for ref in state_models(data):
            if ref.startswith("neutron:"):
                rel = ref.removeprefix("neutron:")
                target = mod_assets / "models" / f"{rel}.json"
                if not target.is_file():
                    errors.append(f"{bstate_file.relative_to(root)}: missing model `{ref}`")

    # 3. Verify every model references real textures and parent models (within neutron namespace)
    for model_file in sorted((mod_assets / "models").rglob("*.json")):
        data = json.loads(model_file.read_text(encoding="utf-8"))
        parent = data.get("parent", "")
        if parent.startswith("neutron:"):
            rel = parent.removeprefix("neutron:")
            if not (mod_assets / "models" / f"{rel}.json").is_file():
                errors.append(f"{model_file.relative_to(root)}: missing parent `{parent}`")
        for key, tex_ref in data.get("textures", {}).items():
            if tex_ref.startswith("neutron:"):
                rel = tex_ref.removeprefix("neutron:")
                if not (mod_assets / "textures" / f"{rel}.png").is_file():
                    errors.append(f"{model_file.relative_to(root)} texture `{key}`: missing `{tex_ref}`")

    errors += check_building_blocks(root)
    errors += fae_flora.check(root)
    errors += fae_decor.check(root)
    errors += fae_cherry.check(root)
    errors += fae_reading.check(root)
    errors += dwarven_furniture.check(root)

    # 4. Verify every Blockbench mockup parses cleanly with valid cube elements and texture refs
    bb_files = sorted(bb_dir.glob("*.bbmodel")) if bb_dir.is_dir() else []
    if not bb_files:
        errors.append("no Blockbench .bbmodel mockups found under assets-src/blockbench/")
    for bb in bb_files:
        try:
            data = json.loads(bb.read_text(encoding="utf-8"))
            elements = data.get("elements", [])
            textures = data.get("textures", [])
            if not elements:
                errors.append(f"{bb.relative_to(root)}: .bbmodel has no elements")
            if not textures:
                errors.append(f"{bb.relative_to(root)}: .bbmodel has no textures")
            for tex in textures:
                rel_p = tex.get("relative_path", "")
                if not rel_p or not (bb.parent / rel_p).resolve().is_file():
                    errors.append(f"{bb.relative_to(root)}: missing texture relative_path `{rel_p}`")
            for el in elements:
                for face, fdata in el.get("faces", {}).items():
                    tidx = fdata.get("texture")
                    if not isinstance(tidx, int) or tidx < 0 or tidx >= len(textures):
                        errors.append(
                            f"{bb.relative_to(root)}: element `{el.get('name')}` face `{face}` has out-of-range texture index `{tidx}`"
                        )
        except Exception as exc:
            errors.append(f"{bb.relative_to(root)}: invalid .bbmodel JSON ({exc})")

    return errors


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--root", type=Path, default=ROOT)
    parser.add_argument("--write", action="store_true", help="generate textures, models, blockstates, and .bbmodel")
    parser.add_argument("--check", action="store_true", help="validate all generated assets and references")
    parser.add_argument("--tile-sheet", type=Path, metavar="OUT", help="draw every building-block tile, three by three, into one picture; it is not kept in the repository")
    parser.add_argument("--quantize", nargs=2, metavar=("IN", "OUT"), help="quantize an image onto Stormkeel's Create palette")
    parser.add_argument("--size", type=int, default=16, help="target pixel size for --quantize (default: 16)")
    args = parser.parse_args(argv)

    root = args.root.resolve()
    if args.quantize:
        quantize_to_palette(Path(args.quantize[0]), Path(args.quantize[1]), args.size)
        print(f"assets: quantized {args.quantize[0]} -> {args.quantize[1]} ({args.size}x{args.size})")
        return 0

    if args.tile_sheet:
        write_tiling_sheet(args.tile_sheet)
        print(f"assets: {args.tile_sheet}")
        return 0

    if args.write:
        generate_all(root)
        print("assets: generated textures, 3D JSON models, blockstates, lang and Blockbench .bbmodel mockups")

    if args.check or not args.write:
        errors = check_all(root)
        for err in errors:
            print(f"FAIL: {err}")
        if errors:
            print(f"assets:check: {len(errors)} error(s)")
            return 1
        print("assets:check: OK (textures, models, blockstates, and .bbmodel mockups valid)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
