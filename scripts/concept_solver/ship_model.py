"""Single-source parametric ship model: one JSON spec -> landmarks, mesh, orthos and overlays.

Every coordinate in a spec is a number or an arithmetic expression over `params` and `derived`,
so a dimension can only be changed in one place. Axes: X bow (0) -> stern, Y port (-) ->
starboard (+), Z up; 1 unit = 1 block.
"""
from __future__ import annotations

import ast
from dataclasses import dataclass
import json
import math
from pathlib import Path
from typing import Any, Sequence

import numpy as np

_FUNCS = {"min": min, "max": max, "abs": abs, "tan": lambda deg: math.tan(math.radians(deg))}
_NODES = (
    ast.Expression, ast.BinOp, ast.UnaryOp, ast.Call, ast.Name, ast.Load, ast.Constant,
    ast.Add, ast.Sub, ast.Mult, ast.Div, ast.USub, ast.UAdd,
)
_CODE: dict[str, Any] = {}


def evaluate(expr: Any, env: dict[str, float]) -> Any:
    """Evaluate a number, expression string, or nested list of them."""
    if isinstance(expr, (list, tuple)):
        return [evaluate(e, env) for e in expr]
    if not isinstance(expr, str):
        return float(expr)
    code = _CODE.get(expr)
    if code is None:
        tree = ast.parse(expr, mode="eval")
        for node in ast.walk(tree):
            if not isinstance(node, _NODES):
                raise ValueError(f"unsupported syntax in {expr!r}: {type(node).__name__}")
        code = _CODE[expr] = compile(tree, expr, "eval")
    return float(eval(code, {"__builtins__": {}, **_FUNCS}, env))


@dataclass(frozen=True)
class Mesh:
    tris: np.ndarray  # (N, 3, 3)
    part: np.ndarray  # (N,) index into names
    names: list[str]
    colors: list[tuple[int, int, int]]

    def select(self, names: Sequence[str]) -> "Mesh":
        missing = set(names) - set(self.names)
        if missing:
            raise KeyError(f"unknown parts: {sorted(missing)}")
        keep = np.isin(self.part, [i for i, n in enumerate(self.names) if n in names])
        return Mesh(self.tris[keep], self.part[keep], self.names, self.colors)


class ShipSpec:
    def __init__(self, path: Path):
        self.path = Path(path)
        self.data = json.loads(self.path.read_text())
        self.param_names = list(self.data["params"])
        self.views = self.data["views"]

    def image_path(self, view: str) -> Path:
        return self.path.parent / self.views[view]["image"]

    def initial(self) -> dict[str, float]:
        return {k: float(v["init"]) for k, v in self.data["params"].items()}

    def env(self, params: dict[str, float]) -> dict[str, float]:
        env = dict(params)
        for name, expr in self.data.get("derived", {}).items():
            env[name] = evaluate(expr, env)
        return env

    def landmark_points(self, params: dict[str, float]) -> dict[str, np.ndarray]:
        env = self.env(params)
        return {k: np.array(evaluate(v["at"], env)) for k, v in self.data["landmarks"].items()}

    def mesh(self, params: dict[str, float]) -> Mesh:
        env = self.env(params)
        tris, ids, names, colors = [], [], [], []
        for i, part in enumerate(self.data["parts"]):
            base = _part_tris(part, env)
            copies = [base]
            rep = part.get("repeat")
            if rep:
                dx = evaluate(rep["dx"], env)
                copies = [base + np.array([k * dx, 0.0, 0.0]) for k in range(int(rep["n"]))]
            for axis, flag in ((1, "mirror_y"), (2, "mirror_z")):
                if part.get(flag):
                    flip = np.ones(3)
                    flip[axis] = -1.0
                    copies += [(c * flip)[:, ::-1] for c in copies]
            t = np.concatenate(copies)
            tris.append(t)
            ids.append(np.full(len(t), i))
            names.append(part["name"])
            colors.append(tuple(part.get("color", (205, 205, 210))))
        return Mesh(np.concatenate(tris), np.concatenate(ids), names, colors)


def _ear_clip(poly: np.ndarray) -> list[tuple[int, int, int]]:
    """Triangulate a simple 2D polygon."""
    def cross(o, a, b):
        return (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0])

    idx = list(range(len(poly)))
    area = sum(poly[i][0] * poly[(i + 1) % len(poly)][1] - poly[(i + 1) % len(poly)][0] * poly[i][1] for i in idx)
    if area < 0:
        idx.reverse()
    out = []
    while len(idx) > 3:
        for k in range(len(idx)):
            i, j, m = idx[k - 1], idx[k], idx[(k + 1) % len(idx)]
            a, b, c = poly[i], poly[j], poly[m]
            if cross(a, b, c) < -1e-9:
                continue
            if any(
                cross(a, b, poly[q]) > 1e-9 and cross(b, c, poly[q]) > 1e-9 and cross(c, a, poly[q]) > 1e-9
                for q in idx if q not in (i, j, m)
            ):
                continue
            out.append((i, j, m))
            idx.pop(k)
            break
        else:
            raise ValueError("polygon is self-intersecting")
    out.append(tuple(idx))
    return out


def _loft(rings: list[np.ndarray], cap_axes: tuple[int, int]) -> np.ndarray:
    """Join equal-length 3D rings and cap both ends (rings are planar in cap_axes)."""
    tris = []
    n = len(rings[0])
    if any(len(r) != n for r in rings):
        raise ValueError("loft sections need equal vertex counts")
    for a, b in zip(rings[:-1], rings[1:]):
        for i in range(n):
            j = (i + 1) % n
            tris += [(a[i], a[j], b[j]), (a[i], b[j], b[i])]
    for ring in (rings[0], rings[-1]):
        tris += [(ring[i], ring[j], ring[k]) for i, j, k in _ear_clip(ring[:, cap_axes])]
    return np.array(tris, dtype=float)


def _part_tris(part: dict, env: dict[str, float]) -> np.ndarray:
    kind = part["type"]
    if kind == "loft":  # sections: [[x, [[y, z], ...]], ...]
        rings = []
        for x, poly in part["sections"]:
            yz = np.array(evaluate(poly, env))
            rings.append(np.column_stack([np.full(len(yz), evaluate(x, env)), yz]))
        return _loft(rings, (1, 2))
    if kind == "prism":  # poly in XY, extruded between z[0] and z[1]
        xy = np.array(evaluate(part["poly"], env))
        return _loft([np.column_stack([xy, np.full(len(xy), z)]) for z in evaluate(part["z"], env)], (0, 1))
    if kind == "profile":  # poly in XZ, extruded between y[0] and y[1]
        xz = np.array(evaluate(part["poly"], env))
        return _loft([np.column_stack([xz[:, 0], np.full(len(xz), y), xz[:, 1]]) for y in evaluate(part["y"], env)], (0, 2))
    if kind == "slab":  # planar face extruded by a vector
        face = np.array(evaluate(part["face"], env))
        normal = np.abs(np.cross(face[1] - face[0], face[2] - face[0]))
        axes = tuple(i for i in range(3) if i != int(np.argmax(normal)))
        return _loft([face, face + np.array(evaluate(part["extrude"], env))], axes)
    if kind in ("disc", "tube"):  # center = start of the axis run
        c = np.array(evaluate(part["center"], env))
        r, length = evaluate(part["r"], env), evaluate(part["length"], env)
        axis = {"x": 0, "z": 2}[part["axis"]]
        a, b = [i for i in range(3) if i != axis]
        ang = np.linspace(0, 2 * math.pi, 33)[:-1]

        def ring(radius: float, offset: float) -> np.ndarray:
            p = np.tile(c, (len(ang), 1))
            p[:, a] += radius * np.cos(ang)
            p[:, b] += radius * np.sin(ang)
            p[:, axis] += offset
            return p

        if kind == "disc":
            return _loft([ring(r, 0.0), ring(r, length)], (a, b))
        ri = evaluate(part["r_inner"], env)
        loop = [ring(r, 0.0), ring(r, length), ring(ri, length), ring(ri, 0.0)]
        tris = []
        for p, q in zip(loop, loop[1:] + loop[:1]):
            for i in range(len(ang)):
                j = (i + 1) % len(ang)
                tris += [(p[i], p[j], q[j]), (p[i], q[j], q[i])]
        return np.array(tris, dtype=float)
    raise ValueError(f"unknown part type {kind!r} in {part.get('name')}")


def rasterize(mesh: Mesh, screen: np.ndarray, depth: np.ndarray, size: tuple[int, int]) -> tuple[np.ndarray, np.ndarray]:
    """Z-buffer projected triangles. `screen` is (N,3,2) pixels, `depth` (N,3), linear in screen
    space (use 1/z negated for perspective); smaller is nearer. Returns (depth, triangle index or -1)."""
    w, h = size
    zbuf = np.full((h, w), np.inf)
    tid = np.full((h, w), -1, dtype=np.int32)
    for i, (p, d) in enumerate(zip(screen, depth)):
        x0, y0 = np.maximum(np.floor(p.min(0)).astype(int), 0)
        x1, y1 = np.minimum(np.ceil(p.max(0)).astype(int), (w - 1, h - 1))
        if x1 < x0 or y1 < y0:
            continue
        (ax, ay), (bx, by), (cx, cy) = p
        det = (by - cy) * (ax - cx) + (cx - bx) * (ay - cy)
        if abs(det) < 1e-9:
            continue
        xs = np.arange(x0, x1 + 1) + 0.5
        ys = (np.arange(y0, y1 + 1) + 0.5)[:, None]
        l0 = ((by - cy) * (xs - cx) + (cx - bx) * (ys - cy)) / det
        l1 = ((cy - ay) * (xs - cx) + (ax - cx) * (ys - cy)) / det
        l2 = 1.0 - l0 - l1
        z = l0 * d[0] + l1 * d[1] + l2 * d[2]
        win = zbuf[y0:y1 + 1, x0:x1 + 1]
        hit = (l0 >= -1e-9) & (l1 >= -1e-9) & (l2 >= -1e-9) & (z < win)
        win[hit] = z[hit]
        tid[y0:y1 + 1, x0:x1 + 1][hit] = i
    return zbuf, tid


def shade(mesh: Mesh, tid: np.ndarray, background: tuple[int, int, int] = (20, 27, 38)) -> np.ndarray:
    """Flat clay shading plus part outlines."""
    n = np.cross(mesh.tris[:, 1] - mesh.tris[:, 0], mesh.tris[:, 2] - mesh.tris[:, 0])
    n /= np.maximum(np.linalg.norm(n, axis=1, keepdims=True), 1e-9)
    light = 0.42 + 0.40 * np.abs(n[:, 2]) + 0.16 * np.abs(n[:, 1]) + 0.05 * np.abs(n[:, 0])
    rgb = np.array(mesh.colors, float)[mesh.part] * light[:, None]
    out = np.empty((*tid.shape, 3))
    out[:] = background
    hit = tid >= 0
    out[hit] = rgb[tid[hit]]
    key = np.where(hit, mesh.part[np.maximum(tid, 0)], -1)
    edge = np.zeros_like(hit)
    edge[:, 1:] |= key[:, 1:] != key[:, :-1]
    edge[1:] |= key[1:] != key[:-1]
    out[edge] *= 0.45
    return np.clip(out, 0, 255).astype(np.uint8)


ORTHO_AXES = {"top": (0, 1, 2), "side": (0, 2, 1), "aft": (1, 2, 0)}


def render_ortho(mesh: Mesh, view: str, scale: float, bounds: tuple[float, float, float, float]) -> tuple[np.ndarray, np.ndarray]:
    """Orthographic (depth, tid): top (from above), side (from port) or aft (from astern)."""
    a, b, d = ORTHO_AXES[view]
    u0, u1, v0, v1 = bounds
    screen = np.stack([(mesh.tris[:, :, a] - u0) * scale, (v1 - mesh.tris[:, :, b]) * scale], -1)
    depth = mesh.tris[:, :, d] * (1.0 if view == "side" else -1.0)
    return rasterize(mesh, screen, depth, (math.ceil((u1 - u0) * scale), math.ceil((v1 - v0) * scale)))
