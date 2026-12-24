"""The dwarven gun shell: four parts, each a quarter of a round body two blocks across, stepped so that it stays blocky.

Lengths in sixteenths. A part stands with its nose up, and widths are measured outward from the shell's axis.
"""
from __future__ import annotations

from typing import Any

from even_numbers import rounded

Json = dict[str, Any]
# Part: its layers from the foot up, as (from, to, half of its width, material).
LAYERS: dict[str, tuple[tuple[int, int, int, str], ...]] = {
    "base": ((0, 3, 16, "bronze"), (3, 4, 15, "groove"), (4, 16, 16, "iron")),
    "band": ((0, 3, 16, "iron"), (3, 4, 15, "groove"), (4, 11, 16, "bronze"), (11, 12, 15, "groove"), (12, 16, 16, "iron")),
    "body": ((0, 16, 16, "iron"),),
    "nose": ((0, 6, 16, "iron"), (6, 10, 13, "iron"), (10, 13, 10, "iron"), (13, 15, 7, "iron"), (15, 16, 4, "bronze")),
}
WHOLE = ("base", "band", "body", "body", "nose")
CORNERS = ((-1, -1), (1, -1), (1, 1), (-1, 1))   # where a quarter lies from the axis, as x and z: north west, then with the clock
SKIN = {"iron": "shell_iron", "bronze": "shell_bronze", "groove": "shell_groove", "foot": "shell_foot"}


def steps(r: int) -> list[tuple[tuple[int, int], tuple[int, int]]]:
    """The outline of a quarter as boxes that do not overlap: its two flat sides, and one step between them."""
    flat, step = round(r / 2), round(r * 0.75)
    return [((0, r), (0, flat)), ((0, step), (flat, step)), ((0, flat), (step, r))]


def _uv(near: float, far: float) -> tuple[float, float]:
    """Columns of a texture whose last one is the light outer edge, for a face that ends there."""
    return 16 - (far - near), 16


def quarter(part: str, corner: int) -> Json:
    """A part as a model of boxes. Faces towards the axis and at its ends go when the next piece covers them."""
    sx, sz = CORNERS[corner]
    place = lambda sign, span: span if sign > 0 else (16 - span[1], 16 - span[0])
    along = lambda sign, span: _uv(*span) if sign > 0 else _uv(*span)[::-1]   # columns from low to high coordinates
    out, inward = {"x": "east" if sx > 0 else "west", "z": "south" if sz > 0 else "north"}, {"x": "west" if sx > 0 else "east", "z": "north" if sz > 0 else "south"}
    elements, layers = [], LAYERS[part]
    for n, (low, high, r, material) in enumerate(layers):
        below, above = (layers[n - 1][2] if n else 0), (layers[n + 1][2] if n + 1 < len(layers) else 0)
        for a, b in steps(r):
            x, z, u, w = place(sx, a), place(sz, b), along(sx, a), along(sz, b)
            v, side = (16 - high, 16 - low), lambda c: [c[0], 16 - high, c[1], 16 - low]
            faces: Json = {out["x"]: {"uv": side(w[::-1] if sx > 0 else w), "texture": f"#{material}"}, out["z"]: {"uv": side(u if sz > 0 else u[::-1]), "texture": f"#{material}"}}
            if a[0] == 0:
                faces[inward["x"]] = {"uv": [0, v[0], b[1] - b[0], v[1]], "texture": "#groove", "cullface": inward["x"]}
            if b[0] == 0:
                faces[inward["z"]] = {"uv": [0, v[0], a[1] - a[0], v[1]], "texture": "#groove", "cullface": inward["z"]}
            if above < r:
                faces["up"] = {"uv": [u[0], w[0], u[1], w[1]], "texture": f"#{material}"} | ({"cullface": "up"} if high == 16 else {})
            if below < r:
                foot = part == "base" and n == 0   # its picture is measured from the axis
                at = lambda sign, span: span if sign > 0 else span[::-1]
                faces["down"] = {"uv": [at(sx, a)[0], at(sz, b)[1], at(sx, a)[1], at(sz, b)[0]] if foot else [u[0], w[1], u[1], w[0]], "texture": "#foot" if foot else f"#{material}"} | ({"cullface": "down"} if low == 0 else {})
            elements.append({"from": [x[0], low, z[0]], "to": [x[1], high, z[1]], "faces": faces})
    used = {f["texture"][1:] for e in elements for f in e["faces"].values()}
    return {"parent": "minecraft:block/block", "textures": {k: f"neutron:block/{v}" for k, v in SKIN.items() if k in used} | {"particle": "neutron:block/shell_iron"}, "elements": elements}


def icon() -> Json:
    """The whole shell, small enough for one block."""
    k, elements = 16 / 80, []
    for n, part in enumerate(WHOLE):
        for low, high, r, material in LAYERS[part]:
            flat, step = round(r / 2), round(r * 0.75)
            for x, z0, z1 in ((r, -flat, flat), (step, flat, step), (step, -step, -flat), (flat, step, r), (flat, -r, -step)):
                box = [[8 - x * k, (16 * n + low) * k, 8 + z0 * k], [8 + x * k, (16 * n + high) * k, 8 + z1 * k]]
                faces = {f: {"uv": [0, 0, 8, 16] if f in ("up", "down") else [2, 16 - high, 14, 16 - low], "texture": f"#{material}"} for f in ("north", "south", "east", "west", "up", "down")}
                elements.append({"from": [rounded(c, 4) for c in box[0]], "to": [rounded(c, 4) for c in box[1]], "faces": faces})
    return {"parent": "minecraft:block/block", "textures": {m: f"neutron:block/{SKIN[m]}" for m in ("iron", "bronze", "groove")} | {"particle": "neutron:block/shell_iron"}, "elements": elements,
            "display": {"gui": {"rotation": [30, 225, 0], "scale": [0.95, 0.95, 0.95]}}}
