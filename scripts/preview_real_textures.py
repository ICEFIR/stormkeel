"""Picture of a finished .blend with the textures the game really uses. Opens the scene, swaps materials, renders, exits.

    just preview-real ship.blend ship.png --camera bow --size 1600x900 --gpu

A material stands for the block in its custom property `block`, or else for the one `surface_blocks.py` gives its name
(`DW_` and `KD_` materials are Koldrun, `FQ_` are Ilora). Others keep their paint and are listed. This process has no way
to save a scene: other games' pixels must not end up in this public repository.
"""
from __future__ import annotations

import argparse
from pathlib import Path
import sys

import bpy

sys.path.insert(0, str(Path(__file__).resolve().parent))

from ship_parts.game_textures import MODELED, GameFiles, real_material
from ship_parts.surface_blocks import ILORA, KOLDRUN

TABLES = {"DW": KOLDRUN, "KD": KOLDRUN, "FQ": ILORA}


def block_of(m: bpy.types.Material) -> str:
    """Block a painted material stands for, or nothing."""
    if "block" in m:
        return m["block"]
    prefix, _, key = m.name.split(".")[0].partition("_")
    surface = TABLES.get(prefix, {}).get(key)
    return (surface.cube or surface.other) if surface else ""


def swap(files: GameFiles) -> None:
    real: dict[str, bpy.types.Material] = {}
    for paint in [m for m in bpy.data.materials if m.users]:
        block = block_of(paint)
        if not block or block in MODELED:
            print(f"painted: {paint.name}")
            continue
        key = files.key(block)
        if key not in real:
            real[key] = real_material(files, key)
        paint.user_remap(real[key])
        print(f"real: {paint.name} -> {key}")


def use_gpu(scene: bpy.types.Scene) -> None:
    prefs = bpy.context.preferences.addons["cycles"].preferences
    prefs.compute_device_type = "OPTIX"
    prefs.get_devices()
    for d in prefs.devices:
        d.use = d.type == "OPTIX"
    scene.cycles.device = "GPU"


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("blend", type=Path)
    ap.add_argument("--out", type=Path, required=True)
    ap.add_argument("--camera", help="name of a camera object; the scene's own if not given")
    ap.add_argument("--size", help="such as 1600x900")
    ap.add_argument("--samples", type=int)
    ap.add_argument("--gpu", action="store_true")
    ap.add_argument("--jars", type=Path, nargs="+", default=(), help="other game files than those of the mod's own build")
    args = ap.parse_args(sys.argv[sys.argv.index("--") + 1:])
    if args.out.suffix != ".png":
        ap.error("--out must be a .png")
    bpy.ops.wm.open_mainfile(filepath=str(args.blend.resolve()), load_ui=False, use_scripts=False)
    scene = bpy.context.scene
    if args.camera:
        scene.camera = bpy.data.objects[args.camera]
    swap(GameFiles(args.jars))
    if args.size:
        scene.render.resolution_x, scene.render.resolution_y = map(int, args.size.split("x"))
        scene.render.resolution_percentage = 100
    if args.samples:
        scene.cycles.samples = args.samples
    if args.gpu:
        use_gpu(scene)
    for tree in bpy.data.node_groups:   # a scene's own file outputs would write beside the picture
        for node in tree.nodes:
            node.mute |= node.type == "OUTPUT_FILE"
    scene.render.image_settings.media_type, scene.render.image_settings.file_format = "IMAGE", "PNG"
    scene.render.use_stamp_filename = False   # a PNG would name the scene's folder
    scene.render.filepath = str(args.out.resolve())
    bpy.ops.render.render(write_still=True)


if __name__ == "__main__":
    main()
