"""Pictures of placed blocks with the game's own models and textures, by day, at dusk, or as a black outline.

    blender -b --factory-startup --python-exit-code 1 --python scripts/render_placed_blocks.py -- scene.json --out DIR
        [--shots street:day above:dusk] [--size 1600x900] [--samples 96] [--gpu] [--threads 4] [--resources <mod resources>]

The scene file is written by `ship_parts.block_scene.save`. Only pictures come out, never a scene: they hold other games'
pixels, so keep them out of this public repository.
"""
from __future__ import annotations

import argparse
import json
import math
from pathlib import Path
import sys

import bpy
from mathutils import Vector
import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))

from preview_real_textures import use_gpu
from ship_parts import blender_stage as stage
from ship_parts import game_textures
from ship_parts.block_models import Models

TINT = {"leaves": (0.30, 0.46, 0.13), "grass": (0.36, 0.55, 0.20), "water": (0.10, 0.27, 0.42)}
LIGHT = {"lantern": 60.0, "brass_lantern": 60.0, "campfire": 60.0, "shroomlight": 60.0, "torch": 40.0, "wall_torch": 40.0, "candle": 15.0, "copper_bulb": 60.0, "brass_window": 14.0, "brass_window_pane": 9.0, "redstone_lamp": 60.0, "great_clock_face": 12.0}
WARM = (1.0, 0.62, 0.28)
SKIES = {   # sun strength, colour, sky at the horizon and above, strength, exposure, glow of lamps
    "day": dict(sun=3.6, warm=(1.0, 0.93, 0.80), low=(0.78, 0.86, 0.94), high=(0.30, 0.52, 0.85), sky=0.85, exposure=0.35, lamps=0.12, glow=1.2),
    "dusk": dict(sun=0.22, warm=(1.0, 0.45, 0.28), low=(0.62, 0.30, 0.26), high=(0.035, 0.06, 0.17), sky=0.50, exposure=0.8, lamps=1.6, glow=5.0),
}


def base(plain: str) -> str:
    return plain.split(":")[1]


def material(models: Models, texture: str, tint: str, plain: str, look: dict) -> bpy.types.Material:
    m = bpy.data.materials.new(f"{texture} {tint} {plain}")
    m.use_nodes = True
    nt = m.node_tree
    bsdf = nt.nodes["Principled BSDF"]
    metal = any(k in texture for k in ("brass", "copper", "bronze", "gold"))
    for key, value in (("Metallic", 0.0), ("Roughness", 0.55 if metal else 0.88), ("Specular IOR Level", 0.35 if metal else 0.12)):
        bsdf.inputs[key].default_value = value
    px = models.pixels(texture).astype(np.float32)[::-1] / 255
    im = bpy.data.images.new(texture, px.shape[1], px.shape[0], alpha=True)
    im.alpha_mode = "CHANNEL_PACKED"
    im.pixels.foreach_set(px.ravel())
    im.update()
    tex = nt.nodes.new("ShaderNodeTexImage")
    tex.image, tex.interpolation = im, "Closest"
    color = tex.outputs["Color"]
    if tint:
        mix = nt.nodes.new("ShaderNodeVectorMath")
        mix.operation = "MULTIPLY"
        nt.links.new(color, mix.inputs[0])
        mix.inputs[1].default_value = [c * (2.2 if "vine" in plain else 1.6 if tint != "water" else 1.0) for c in TINT[tint]]
        color = mix.outputs[0]
    nt.links.new(color, bsdf.inputs["Base Color"])
    if tint == "water":
        bsdf.inputs["Roughness"].default_value, bsdf.inputs["Specular IOR Level"].default_value = 0.08, 0.6
        bsdf.inputs["Alpha"].default_value = 0.86
    elif px[..., 3].min() < 0.99:
        nt.links.new(tex.outputs["Alpha"], bsdf.inputs["Alpha"])
    name = base(plain)
    if name in LIGHT and not ("campfire" in name and "log" in texture and "lit" not in texture) and not ("clock" in name and "dial" not in texture):
        lum = px[..., :3] @ np.array([0.3, 0.59, 0.11], np.float32)
        bright = lum > (0.55 if "window" in name else 0.45)
        shine = np.concatenate([px[..., :3] * bright[..., None], np.ones_like(px[..., 3:])], -1).astype(np.float32)
        em = bpy.data.images.new(texture + " light", px.shape[1], px.shape[0])
        em.pixels.foreach_set(shine.ravel())
        em.update()
        light = nt.nodes.new("ShaderNodeTexImage")
        light.image, light.interpolation = em, "Closest"
        nt.links.new(light.outputs["Color"], bsdf.inputs["Emission Color"])
        bsdf.inputs["Emission Strength"].default_value = look["glow"] * (0.55 if "window" in name else 0.16 if "clock" in name else 1.0)
        m.cycles.emission_sampling = "NONE"   # the lamps placed beside them do the lighting
    return m


def add_blocks(scene: bpy.types.Scene, models: Models, states: dict, look: dict) -> None:
    for (texture, tint, plain), (quads, uv) in models.draw(states).items():
        me = bpy.data.meshes.new(texture)
        n = len(quads)
        me.from_pydata(quads.reshape(-1, 3).tolist(), [], np.arange(n * 4).reshape(-1, 4).tolist())
        me.uv_layers.new().data.foreach_set("uv", uv.astype(np.float32).ravel())
        me.materials.append(material(models, texture, tint, plain, look))
        ob = bpy.data.objects.new(f"{plain} {texture}", me)
        ob.visible_shadow = base(plain) not in LIGHT   # the lamp stands inside
        scene.collection.objects.link(ob)


def add_lamps(scene: bpy.types.Scene, states: dict, look: dict) -> None:
    shared: dict[float, bpy.types.Light] = {}
    for (x, y, z), state in states.items():
        watts = LIGHT.get(base(state.partition("[")[0]))
        if not watts or "lit=false" in state or "part=" in state and "part=4" not in state and "clock" in state:   # a great clock has its light in the middle
            continue
        if watts not in shared:
            lamp = shared[watts] = bpy.data.lights.new("lamp", "POINT")
            lamp.energy, lamp.color, lamp.shadow_soft_size = watts * look["lamps"], WARM, 0.16
        ob = bpy.data.objects.new("lamp", shared[watts])
        ob.location = (x + 0.5, y + 0.5, z + 0.42)
        ob.visible_camera = False
        scene.collection.objects.link(ob)


def add_steam(scene: bpy.types.Scene, vents: list, look: dict) -> None:
    """Soft puffs above chimneys: an effect like the game's own smoke, no part of the build."""
    m = bpy.data.materials.new("steam")
    m.use_nodes = True
    bsdf = m.node_tree.nodes["Principled BSDF"]
    bsdf.inputs["Base Color"].default_value = (0.9, 0.9, 0.92, 1)
    fade = m.node_tree.nodes.new("ShaderNodeObjectInfo")
    m.node_tree.links.new(fade.outputs["Alpha"], bsdf.inputs["Alpha"])
    cube = bpy.data.meshes.new("puff")
    v = [(a, b, c) for a in (-0.5, 0.5) for b in (-0.5, 0.5) for c in (-0.5, 0.5)]
    cube.from_pydata(v, [], [(0, 1, 3, 2), (4, 6, 7, 5), (0, 4, 5, 1), (2, 3, 7, 6), (0, 2, 6, 4), (1, 5, 7, 3)])
    cube.materials.append(m)
    for k, (x, y, z) in enumerate(vents):
        for i in range(9):
            ob = bpy.data.objects.new("puff", cube)
            s = 0.35 + 0.13 * i
            ob.location = (x + 0.5 + 0.045 * i * i + 0.3 * math.sin(i * 1.7 + k), y + 0.5 + 0.25 * math.cos(i * 2.1 + k), z + 0.4 + 0.75 * i)
            ob.scale = (s, s, s)
            ob.color = (1, 1, 1, 0.50 * (1 - i / 9) ** 1.2)
            ob.visible_shadow = False
            scene.collection.objects.link(ob)


def add_sky(scene: bpy.types.Scene, look: dict) -> None:
    world = scene.world = bpy.data.worlds.new("sky")
    world.use_nodes = True
    nt = world.node_tree
    coord, sep, ramp = (nt.nodes.new(t) for t in ("ShaderNodeTexCoord", "ShaderNodeSeparateXYZ", "ShaderNodeValToRGB"))
    nt.links.new(coord.outputs["Generated"], sep.inputs[0])
    nt.links.new(sep.outputs["Z"], ramp.inputs[0])
    ramp.color_ramp.elements[0].color, ramp.color_ramp.elements[1].color = (*look["low"], 1), (*look["high"], 1)
    ramp.color_ramp.elements[1].position = 0.55
    nt.links.new(ramp.outputs["Color"], nt.nodes["Background"].inputs["Color"])
    nt.nodes["Background"].inputs["Strength"].default_value = look["sky"]


def aim(scene: bpy.types.Scene, name: str, view: dict) -> None:
    cam = stage.add_camera(name, scene.collection)
    cam.data.clip_start = 0.05
    cam.location = view["eye"]
    cam.rotation_euler = (Vector(view["look"]) - Vector(view["eye"])).to_track_quat("-Z", "Y").to_euler()
    if "span" in view:
        cam.data.type, cam.data.ortho_scale = "ORTHO", view["span"]
    else:
        cam.data.lens = view["lens"]
    scene.camera = cam


def outline(scene: bpy.types.Scene) -> None:
    black = bpy.data.materials.new("black")
    black.use_nodes = True
    black.node_tree.nodes["Principled BSDF"].inputs["Base Color"].default_value = (0, 0, 0, 1)
    black.node_tree.nodes["Principled BSDF"].inputs["Specular IOR Level"].default_value = 0
    scene.view_layers[0].material_override = black
    nt = scene.world.node_tree
    for link in list(nt.nodes["Background"].inputs["Color"].links):
        nt.links.remove(link)
    nt.nodes["Background"].inputs["Color"].default_value = (1, 1, 1, 1)
    nt.nodes["Background"].inputs["Strength"].default_value = 1.0
    scene.view_settings.view_transform = "Standard"
    scene.cycles.samples = 16


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("scene", type=Path)
    ap.add_argument("--out", type=Path, required=True)
    ap.add_argument("--shots", nargs="+", help="view:light pairs; light is day, dusk or outline")
    ap.add_argument("--size", default="1600x900")
    ap.add_argument("--samples", type=int, default=96)
    ap.add_argument("--gpu", action="store_true")
    ap.add_argument("--threads", type=int, default=0)
    ap.add_argument("--resources", type=Path, help="resources of a mod copy that holds blocks this one lacks")
    args = ap.parse_args(sys.argv[sys.argv.index("--") + 1:])
    data = json.loads(args.scene.read_text(encoding="utf-8"))
    states = {tuple(c): data["palette"][i] for *c, i in data["blocks"]}
    ground = {tuple(c): data["palette"][i] for *c, i in data.get("ground", [])}
    if args.resources:
        game_textures.RESOURCES = args.resources.resolve()
    models = Models(game_textures.GameFiles())
    args.out.mkdir(parents=True, exist_ok=True)
    shots = [s.split(":") for s in args.shots or data["shots"]]
    for light in dict.fromkeys(s[1] for s in shots):
        bpy.ops.wm.read_factory_settings(use_empty=True)
        scene = bpy.context.scene
        look = SKIES.get(light, SKIES["day"]) | data.get("light", {}).get(light, {})
        add_blocks(scene, models, states if light == "outline" else ground | states, look)
        add_sky(scene, look)
        if light == "outline":
            outline(scene)
        else:
            add_lamps(scene, states, look)
            add_steam(scene, data.get("vents", []), look)
            stage.add_sun("sun", tuple(data.get("sun", (-0.5, -0.7, 0.62))), look["sun"], look["warm"], scene.collection)
            scene.view_settings.view_transform, scene.view_settings.look = "AgX", "AgX - Medium High Contrast"
            scene.view_settings.exposure = look["exposure"]
            scene.cycles.samples = args.samples
            if light == "dusk":
                stage.add_bloom(scene, 1.6, 0.25)
        scene.render.engine = "CYCLES"
        scene.cycles.use_denoising, scene.cycles.max_bounces, scene.cycles.transparent_max_bounces = True, 6, 24
        if args.gpu:
            use_gpu(scene)
        elif args.threads:
            scene.render.threads_mode, scene.render.threads = "FIXED", args.threads
        scene.render.resolution_x, scene.render.resolution_y = map(int, args.size.split("x"))
        scene.render.image_settings.file_format = "PNG"
        for view in [s[0] for s in shots if s[1] == light]:
            aim(scene, view, data["views"][view])
            scene.render.filepath = str((args.out / f"{view}_{light}.png").absolute())
            bpy.ops.render.render(write_still=True)
            print("picture:", scene.render.filepath)


if __name__ == "__main__":
    main()
