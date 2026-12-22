"""Blender side of a ship built from `BlockMesh` pieces and `motion.Node` joints: objects, cameras, light, renderer."""
from __future__ import annotations

import math

import bpy
from mathutils import Vector
import numpy as np

from ship_parts.block_mesh import BlockMesh
from ship_parts.motion import Node, Travel


def mesh_data(name: str, mesh: BlockMesh, key: str, mat: bpy.types.Material) -> bpy.types.Mesh:
    quads, tris = mesh.faces(key)
    faces = np.arange(quads.size // 3).reshape(-1, 4).tolist() + (np.arange(tris.size // 3).reshape(-1, 3) + quads.size // 3).tolist()
    me = bpy.data.meshes.new(name)
    me.from_pydata(np.concatenate([quads.reshape(-1, 3), tris.reshape(-1, 3)]).tolist(), [], faces)
    me.materials.append(mat)
    return me


def add_empty(name: str, pivot: tuple[float, float, float], parent: bpy.types.Object | None, col: bpy.types.Collection) -> bpy.types.Object:
    e = bpy.data.objects.new(name, None)
    e.location = pivot
    e.parent = parent
    col.objects.link(e)
    return e


def slid(n: Node, value: float) -> Vector:
    """Location of a sliding pivot. Its own mirror turns the slide, though Blender would not."""
    return Vector(n.at) + Vector([a * b for a, b in zip(n.slide, n.scale)]) * value


def add_nodes(nodes: list[Node], data: dict[str, list[bpy.types.Mesh]], root: bpy.types.Object, col: bpy.types.Collection, travel: Travel) -> dict[str, bpy.types.Object]:
    """One empty per pivot, children under parents, with travel limits and ram aiming as constraints."""
    pivots: dict[str, bpy.types.Object] = {}
    for n in nodes:
        parent, at, scale = pivots[n.parent] if n.parent else root, n.at, n.scale
        if n.mirror and n.travel and not n.slide:  # Blender's limit on a turn forgets that its pivot is mirrored, so the mirror gets a pivot of its own
            parent = add_empty(f"{n.name} mirror", at, parent, col)
            parent.scale, at, scale = scale, (0.0, 0.0, 0.0), (1.0, 1.0, 1.0)
        pivot = pivots[n.name] = add_empty(n.name, at, parent, col)
        pivot.scale = scale
        for me in data.get(n.mesh, []):  # repeated pieces share their mesh data
            ob = bpy.data.objects.new(f"{n.name} {me.name}", me)
            ob.parent = pivot
            col.objects.link(ob)
        if n.travel:
            lo, hi = travel[n.travel]
            pivot["joint"], pivot["travel_blocks" if n.slide else "travel_deg"] = n.travel, (lo, hi)
            limit = pivot.constraints.new("LIMIT_LOCATION" if n.slide else "LIMIT_ROTATION")
            limit.owner_space = "LOCAL"
            for i, axis in enumerate("xyz"):
                if n.slide:
                    ends = sorted(slid(n, v)[i] for v in (lo, hi))
                    setattr(limit, f"use_min_{axis}", True)
                    setattr(limit, f"use_max_{axis}", True)
                else:
                    ends = (math.radians(lo), math.radians(hi)) if axis == n.axis else (0.0, 0.0)
                    setattr(limit, f"use_limit_{axis}", True)
                setattr(limit, f"min_{axis}", ends[0])
                setattr(limit, f"max_{axis}", ends[1])
    for n in nodes:
        if n.aim:
            track = pivots[n.name].constraints.new("DAMPED_TRACK")
            # Aim at a passive twin of the other pivot: two links tracking each other would be a cycle.
            other = next(o for o in nodes if o.name == n.aim)
            track.target = add_empty(f"{other.name} anchor", other.at, pivots[other.parent] if other.parent else root, col)
            track.track_axis = "TRACK_Z" if n.aim_axis > 0 else "TRACK_NEGATIVE_Z"
    return pivots


def add_camera(name: str, col: bpy.types.Collection) -> bpy.types.Object:
    cam = bpy.data.cameras.new(name)
    cam.clip_start, cam.clip_end = 1.0, 5000.0
    ob = bpy.data.objects.new(name, cam)
    col.objects.link(ob)
    return ob


def drive(node: Node, pivot: bpy.types.Object, value: float) -> tuple[str, int]:
    """Set one joint and return the (data path, index) that holds it, ready to be keyed."""
    if node.slide:
        pivot.location = slid(node, value)
        return "location", max(range(3), key=lambda k: abs(node.slide[k]))
    i = "xyz".index(node.axis)
    pivot.rotation_euler[i] = math.radians(value)
    return "rotation_euler", i


def add_sun(name: str, source: tuple[float, float, float], energy: float, color: tuple[float, float, float], col: bpy.types.Collection) -> bpy.types.Object:
    sun = bpy.data.lights.new(name, "SUN")
    sun.energy, sun.color, sun.angle = energy, color, 0.02
    ob = bpy.data.objects.new(name, sun)
    ob.rotation_euler = Vector(source).to_track_quat("Z", "Y").to_euler()
    col.objects.link(ob)
    return ob


def add_bloom(scene: bpy.types.Scene, threshold: float = 1.1, strength: float = 0.32) -> None:
    tree = bpy.data.node_groups.new("Bloom", "CompositorNodeTree")
    tree.interface.new_socket(name="Image", in_out="OUTPUT", socket_type="NodeSocketColor")
    layers, glare, out = (tree.nodes.new(t) for t in ("CompositorNodeRLayers", "CompositorNodeGlare", "NodeGroupOutput"))
    for key, value in (("Type", "Fog Glow"), ("Quality", "High"), ("Threshold", threshold), ("Strength", strength), ("Size", 0.5)):
        glare.inputs[key].default_value = value
    tree.links.new(layers.outputs["Image"], glare.inputs["Image"])
    tree.links.new(glare.outputs["Image"], out.inputs["Image"])
    scene.compositing_node_group = tree


def configure(scene: bpy.types.Scene, mode: str, samples: int, sun_from: tuple[float, float, float]) -> None:
    if mode == "clay":
        scene.render.engine = "BLENDER_WORKBENCH"
        sh = scene.display.shading
        sh.light, sh.color_type, sh.show_shadows, sh.show_cavity = "STUDIO", "MATERIAL", True, True
        scene.display.light_direction = Vector(sun_from).normalized()
        scene.view_settings.view_transform = "Standard"
        return
    scene.render.engine = "CYCLES"
    prefs = bpy.context.preferences.addons["cycles"].preferences
    prefs.compute_device_type = "OPTIX"
    prefs.get_devices()
    for d in prefs.devices:
        d.use = d.type == "OPTIX"
    scene.cycles.device = "GPU"
    scene.cycles.samples = samples
    scene.cycles.use_denoising = True
    scene.cycles.denoising_use_gpu = True
    scene.cycles.max_bounces = 6
    scene.view_settings.view_transform = "AgX"
    scene.view_settings.look = "AgX - Medium High Contrast"
