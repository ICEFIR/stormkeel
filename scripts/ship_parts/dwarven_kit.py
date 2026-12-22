"""Dwarven building kit: the riveted, stepped and glowing pieces every Koldrun ship is made of.

Every function adds solids to a `BlockMesh` in blocks, using the material keys of
`dwarven_materials`. Ranges are (low, high). A face is written "+x", "-y" and so on; `u` and `v` are
the ranges along the two remaining axes in x, y, z order.
"""
from __future__ import annotations

from collections.abc import Iterable, Sequence

import numpy as np

from ship_parts.block_mesh import BlockMesh

Range = Sequence[float]


def noise(*key: int) -> float:
    """Repeatable value in [0, 1) for one block, the same on every machine."""
    h = 2166136261
    for k in key:
        h = ((h ^ (int(k) & 0xFFFFFFFF)) * 16777619) & 0xFFFFFFFF
        h ^= h >> 13
    return ((h * 1274126177) & 0xFFFFFFFF) / 2**32


def on_face(m: BlockMesh, face: str, at: float, out: Range, u: Range, v: Range, mat: str) -> None:
    """Box lying on a face at height `at`, standing from out[0] to out[1] away from it."""
    axis, sign = "xyz".index(face[1]), 1 if face[0] == "+" else -1
    r: list[Range] = [u, v]
    r.insert(axis, (at + sign * out[0], at + sign * out[1]))
    m.box(*r, mat)


def bar(m: BlockMesh, p: Sequence[float], q: Sequence[float], size: tuple[float, float], normal: Sequence[float], mat: str) -> None:
    """Straight beam from p to q; `size` is its width across and its depth along `normal`."""
    p, q, n = (np.asarray(v, float) for v in (p, q, normal))
    side = np.cross(n, q - p)
    side *= 0.5 * size[0] / np.linalg.norm(side)
    n = n * (0.5 * size[1] / np.linalg.norm(n))
    m.solid([e + a * side + b * n for b in (-1, 1) for e, a in ((p, -1), (q, -1), (q, 1), (p, 1))], mat)


def cells(r: Range, pitch: float) -> list[tuple[float, float]]:
    """Split a range into equal cells as close to `pitch` as possible."""
    edges = np.linspace(r[0], r[1], max(1, round((r[1] - r[0]) / pitch)) + 1)
    return list(zip(edges[:-1], edges[1:]))


# --- Riveted plate -------------------------------------------------------------------------------

def rivets(m: BlockMesh, face: str, at: float, u: Range, v: Range, mat: str = "rivet", inset: float = 0.28, size: float = 0.2) -> None:
    for a in (u[0] + inset, u[1] - inset):
        for b in (v[0] + inset, v[1] - inset):
            on_face(m, face, at, (0, 0.09), (a - size / 2, a + size / 2), (b - size / 2, b + size / 2), mat)


def plate(m: BlockMesh, face: str, at: float, u: Range, v: Range, mat: str, pitch: tuple[float, float] = (3, 3), proud: float = 0.12, gap: float = 0.05, tones: Sequence[str] = ()) -> None:
    """Face covered in separate riveted plates. `tones` swaps the odd plate for another material."""
    for i, a in enumerate(cells(u, pitch[0])):
        for j, b in enumerate(cells(v, pitch[1])):
            pick = noise(i, j, round(at * 8), ord(face[1]))
            tone = tones[int(pick * 3 * len(tones)) % len(tones)] if tones and pick < 0.34 else mat
            pu, pv = (a[0] + gap, a[1] - gap), (b[0] + gap, b[1] - gap)
            on_face(m, face, at, (0, proud), pu, pv, tone)
            if min(pu[1] - pu[0], pv[1] - pv[0]) > 0.8:
                small = min(a[1] - a[0], b[1] - b[0]) < 1.3
                rivets(m, face, at + (proud if face[0] == "+" else -proud), pu, pv, inset=0.15 if small else 0.28, size=0.1 if small else 0.2)


def plated_box(m: BlockMesh, x: Range, y: Range, z: Range, mat: str = "iron", core: str = "iron_dk", faces: Iterable[str] = ("-x", "+x", "-y", "+y", "+z"), pitch: tuple[float, float] = (3, 3), proud: float = 0.12, tones: Sequence[str] = ("iron_lt",)) -> None:
    """Dark core whose listed faces carry riveted plates. The outside, plates included, fills the ranges."""
    r = [list(x), list(y), list(z)]
    for f in faces:
        i = "xyz".index(f[1])
        r[i][f[0] == "+"] -= proud if f[0] == "+" else -proud
    m.box(*r, core)
    for f in faces:
        i = "xyz".index(f[1])
        u, v = (r[k] for k in range(3) if k != i)
        plate(m, f, r[i][f[0] == "+"], u, v, mat, pitch, proud, tones=tones)


def framed_panel(m: BlockMesh, face: str, at: float, u: Range, v: Range, frame: str = "bronze", panel: str = "bronze_dk", border: float = 0.45, proud: float = 0.3) -> None:
    """Raised frame around a sunk panel with a riveted boss, as on the painted gun collars."""
    on_face(m, face, at, (0, proud), u, (v[0], v[0] + border), frame)
    on_face(m, face, at, (0, proud), u, (v[1] - border, v[1]), frame)
    inner = (v[0] + border, v[1] - border)
    on_face(m, face, at, (0, proud), (u[0], u[0] + border), inner, frame)
    on_face(m, face, at, (0, proud), (u[1] - border, u[1]), inner, frame)
    a, b = (u[0] + border, u[1] - border), inner
    on_face(m, face, at, (0, 0.06), a, b, panel)
    if min(a[1] - a[0], b[1] - b[0]) > 0.9:
        a, b = (a[0] + 0.3, a[1] - 0.3), (b[0] + 0.3, b[1] - 0.3)
        on_face(m, face, at, (0.06, 0.18), a, b, frame)
    rivets(m, face, at + (proud if face[0] == "+" else -proud), u, v, inset=border / 2)


# --- Stone, gold and timber ----------------------------------------------------------------------

def courses(m: BlockMesh, x: Range, y: Range, z: Range, faces: Iterable[str] = ("-x", "+x", "-y", "+y"), step: Range = (0, 0), brick: float = 2.0, seed: int = 0) -> None:
    """Offset stone courses one block high. Each course above the first pulls in by `step` (x, y);
    a negative step leans out over the one below, which gives the painted stepped wedge."""
    for k, (z0, z1) in enumerate(cells(z, 1.0)):
        cx, cy = (x[0] + k * step[0], x[1] - k * step[0]), (y[0] + k * step[1], y[1] - k * step[1])
        m.box((cx[0] + 0.3, cx[1] - 0.3), (cy[0] + 0.3, cy[1] - 0.3), (z0, z1), "stone_dk")
        for f in faces:
            along, at = (cy, cx) if f[1] == "x" else (cx, cy)
            middle, shift = 0.5 * (along[0] + along[1]), 0.5 * brick * (k % 2)
            n = int(np.ceil((along[1] - middle) / brick)) + 1
            for i in range(-n, n):  # laid out from the middle, so every course mirrors
                a = (max(middle + i * brick + shift, along[0]) + 0.03, min(middle + (i + 1) * brick + shift, along[1]) - 0.03)
                if a[1] - a[0] < 0.1:
                    continue
                pick = noise(round(abs(a[0] + a[1] - 2 * middle) * 4), k, ord(f[1]), seed)
                mat = ("stone", "stone", "stone_lt", "stone_dk", "iron")[int(pick * 5)]
                on_face(m, f, at[f[0] == "+"], (-0.32, (0.0, 0.0, 0.1, 0.18)[int(pick * 97) % 4] - 0.02), a, (z0 + 0.03, z1 - 0.03), mat)


def deck_band(m: BlockMesh, x: Range, y: Range, z: float, faces: Iterable[str] = ("-x", "+x", "-y", "+y")) -> None:
    """One course of riveted gold blocks with a timber rail on top; `z` is the bottom of the gold."""
    for f in faces:
        along, at = (y, x) if f[1] == "x" else (x, y)
        edge = at[f[0] == "+"]
        plate(m, f, edge, along, (z, z + 1), "gold", (1, 1), proud=0.22, gap=0.03, tones=("gold_dk",))
        on_face(m, f, edge, (-0.5, 0.36), along, (z + 1.0, z + 1.3), "timber")


# --- Glowing pieces ------------------------------------------------------------------------------

def lattice_lamp(m: BlockMesh, face: str, at: float, u: float, v: float, size: float = 1.0) -> None:
    """Red-orange lamp block behind a diagonal iron lattice; (u, v) is its low corner."""
    a, b = (u, u + size), (v, v + size)
    on_face(m, face, at, (0, 0.1), (a[0] + 0.1, a[1] - 0.1), (b[0] + 0.1, b[1] - 0.1), "lamp")
    for lo, hi in ((a[0], a[0] + 0.14), (a[1] - 0.14, a[1])):
        on_face(m, face, at, (0, 0.3), (lo, hi), b, "red_dk")
    for lo, hi in ((b[0], b[0] + 0.14), (b[1] - 0.14, b[1])):
        on_face(m, face, at, (0, 0.3), (a[0] + 0.14, a[1] - 0.14), (lo, hi), "red_dk")
    axis, sign = "xyz".index(face[1]), 1 if face[0] == "+" else -1
    n = np.eye(3)[axis] * sign

    def point(du: float, dv: float) -> np.ndarray:
        r = [u + du * size, v + dv * size]
        r.insert(axis, at + sign * 0.16)
        return np.array(r)

    bars = (((0.12, 0.5), (0.5, 0.88)), ((0.5, 0.88), (0.88, 0.5)), ((0.88, 0.5), (0.5, 0.12)), ((0.5, 0.12), (0.12, 0.5)), ((0.1, 0.1), (0.9, 0.9)), ((0.1, 0.9), (0.9, 0.1)))
    for i, (p, q) in enumerate(bars):  # the cross lies a little below the diamond
        bar(m, point(*p), point(*q), ((0.1 if i < 4 else 0.07) * size, 0.14 if i < 4 else 0.11), n, "red_dk")


def caged_glass(m: BlockMesh, x: Range, y: Range, z: Range, fill: str = "honey", cage: str = "bronze_dk", rib: float = 2.0, rail: float = 0.3) -> None:
    """Glowing tank (honey or lava) with square corner rails and rib hoops along its longest side."""
    r = [x, y, z]
    m.box(*[(a + 0.14, b - 0.14) for a, b in r], fill)
    axis = int(np.argmax([b - a for a, b in r]))
    p, q = (i for i in range(3) if i != axis)

    def put(along: Range, pr: Range, qr: Range) -> None:
        s: list[Range] = [(0, 0)] * 3
        s[axis], s[p], s[q] = along, pr, qr
        m.box(*s, cage)

    ends = lambda e: ((e[0], e[0] + rail), (e[1] - rail, e[1]))
    for a in ends(r[p]):
        for b in ends(r[q]):
            put(r[axis], a, b)
    edges = [c[0] for c in cells(r[axis], rib)] + [r[axis][1]]
    for e in edges:
        c = min(max(e - rail / 2, r[axis][0]), r[axis][1] - rail)
        for a in ends(r[p]):
            put((c, c + rail), a, (r[q][0] + rail, r[q][1] - rail))
        for b in ends(r[q]):
            put((c, c + rail), (r[p][0] + rail, r[p][1] - rail), b)


# --- Round things, drawn in square steps -----------------------------------------------------------

def disc(m: BlockMesh, axis: str, along: Range, centre: Range, r: float, mat: str, cell: float = 0.5, hole: float = 0.0) -> None:
    """Disc of radius r as rows of blocks, with an optional stepped hole."""
    rows: list[tuple[float, float, float, float]] = []
    n = round(r / cell)
    for k in range(-n, n):
        mid = (k + 0.5) * cell
        w = round(np.sqrt(max(r * r - mid * mid, 0)) / cell) * cell
        h = round(np.sqrt(max(hole * hole - mid * mid, 0)) / cell) * cell if hole > abs(mid) else 0.0
        if w <= h:
            continue
        if rows and rows[-1][2:] == (w, h):
            rows[-1] = (rows[-1][0], (k + 1) * cell, w, h)
        else:
            rows.append((k * cell, (k + 1) * cell, w, h))
    i = "xyz".index(axis)
    for lo, hi, w, h in rows:
        for a, b in (((-w, -h), (h, w)) if h else ((-w, w),)):
            s: list[Range] = [(centre[0] + a, centre[0] + b), (centre[1] + lo, centre[1] + hi)]
            s.insert(i, along)
            m.box(*s, mat)


def toothed_gear(m: BlockMesh, y: Range, radius: float, teeth: int, spokes: int = 8, phase: float = 0.0, tooth: float = 1.2, rim: float = 1.5, mats: tuple[str, str, str] = ("bronze", "bronze_dk", "bronze_lt")) -> None:
    """Spoked gear about the y axis through the origin.

    `radius` is the pitch radius: teeth stand half a `tooth` above and below it, and two gears mesh when
    their centres are the sum of their pitch radii apart. `phase` turns the first tooth, in degrees from +x
    toward +z.
    """
    body, dark, light = mats
    y0, y1 = y
    t = y1 - y0
    root, tip = radius - tooth / 2 - 0.08, radius + tooth / 2 - 0.08

    def sector(r: Range, a: Range, width: Range, mat: str, taper: float = 1.0) -> None:
        c = 0.5 * (a[0] + a[1])
        outer = (c + (a[0] - c) * taper, c + (a[1] - c) * taper)
        ring = [(r[0], a[0]), (r[1], outer[0]), (r[1], outer[1]), (r[0], a[1])]
        m.solid([(q * np.cos(w), v, q * np.sin(w)) for v in width for q, w in ring], mat)

    pitch = 2 * np.pi / teeth
    foot = min(root - 0.1, root * np.cos(pitch / 2) / np.cos(pitch / 4) - 0.05)   # inside the flat piece of rim it stands on
    for i in range(teeth):
        a = np.radians(phase) + i * pitch
        sector((foot, tip), (a - 0.25 * pitch, a + 0.25 * pitch), (y0, y1), light, taper=0.62 * root / tip)
        sector((root - rim, root), (a - pitch / 2, a + pitch / 2), (y0 + 0.12 * t, y1 - 0.12 * t), body)
        for lo, hi in ((y0, y0 + 0.12 * t), (y1 - 0.12 * t, y1)):  # raised lips on both faces of the rim
            sector((root - 0.45, root), (a - pitch / 2, a + pitch / 2), (lo, hi), body)
            sector((root - rim, root - rim + 0.35), (a - pitch / 2, a + pitch / 2), (lo, hi), dark)
    if not spokes:
        return
    hub = max(1.0, 0.24 * radius)
    for i in range(spokes):
        a = np.radians(phase) + (i + 0.5) * 2 * np.pi / spokes
        d = np.array([np.cos(a), 0, np.sin(a)])
        mid = np.array([0, 0.5 * (y0 + y1), 0])
        bar(m, mid + d * hub * 0.8, mid + d * (root - rim + 0.1), (0.15 * radius, 0.5 * t), (0, 1, 0), body)
        bar(m, mid + d * hub * 0.8, mid + d * (root - rim + 0.1), (0.05 * radius, 0.72 * t), (0, 1, 0), dark)
    disc(m, "y", (y0 - 0.05, y1 + 0.05), (0, 0), hub * 1.1, dark, cell=hub / 4)
    disc(m, "y", (y0 - 0.16, y1 + 0.16), (0, 0), hub * 0.75, light, cell=hub / 4)


def round_engine(m: BlockMesh, x: Range, centre: Range, r: float = 3.0) -> None:
    """Round lava engine along x with its nozzle at x[1]: stepped casing, gold hoops, caged fire."""
    length = x[1] - x[0]
    c = r / 6
    disc(m, "x", (x[0], x[1] - 0.12 * length), centre, r * 0.86, "iron", c)
    disc(m, "x", (x[0] - 0.12 * length, x[0]), centre, r * 0.6, "iron_dk", c)
    for t in (0.04, 0.36, 0.64):
        disc(m, "x", (x[0] + t * length, x[0] + (t + 0.09) * length), centre, r, "gold", c)
    disc(m, "x", (x[1] - 0.22 * length, x[1]), centre, r, "bronze", c, hole=0.68 * r)
    disc(m, "x", (x[1] - 0.14 * length, x[1] - 0.1 * length), centre, 0.7 * r, "lava", c)
    for k in (-1, 0, 1):
        m.box((x[1] - 0.1 * length, x[1] - 0.04 * length), (centre[0] - 0.72 * r, centre[0] + 0.72 * r), (centre[1] + (0.4 * k - 0.05) * r, centre[1] + (0.4 * k + 0.05) * r), "iron_dk")
        m.box((x[1] - 0.08 * length, x[1] - 0.02 * length), (centre[0] + (0.4 * k - 0.05) * r, centre[0] + (0.4 * k + 0.05) * r), (centre[1] - 0.72 * r, centre[1] + 0.72 * r), "iron_dk")
    for k, side in enumerate(("+z", "-z", "+y", "-y")):  # square cooling fins along the casing
        w = (centre[0] - 0.16 * r, centre[0] + 0.16 * r) if side[1] == "z" else (centre[1] - 0.16 * r, centre[1] + 0.16 * r)
        at = centre[side[1] == "z"] + (0.86 if side[0] == "+" else -0.86) * r
        on_face(m, side, at, (0, 0.24 * r), (x[0] + 0.14 * length, x[0] + 0.62 * length), w, "copper")


def chimney(m: BlockMesh, x: float, y: float, z: Range, half: float = 1.2) -> None:
    """Square stack: stone foot, riveted iron flue, gold crown and a glowing mouth."""
    foot = z[0] + min(2.0, 0.25 * (z[1] - z[0]))
    courses(m, (x - half - 0.3, x + half + 0.3), (y - half - 0.3, y + half + 0.3), (z[0], foot), brick=1.2)
    sides = ("-x", "+x", "-y", "+y")
    plated_box(m, (x - half, x + half), (y - half, y + half), (foot, z[1] - 1.2), faces=sides, pitch=(2 * half, 2.0))
    for lo, hi, w, mat in ((z[1] - 1.2, z[1] - 0.8, 0.35, "gold"), (z[1] - 0.8, z[1] - 0.3, 0.1, "iron_dk"), (z[1] - 0.3, z[1], 0.4, "gold")):
        h = half + w
        for s in (-1, 1):
            m.box((x + s * (half - 0.35), x + s * h), (y - h, y + h), (lo, hi), mat)
            m.box((x - half + 0.35, x + half - 0.35), (y + s * (half - 0.35), y + s * h), (lo, hi), mat)
    m.box((x - half + 0.3, x + half - 0.3), (y - half + 0.3, y + half - 0.3), (z[1] - 1.2, z[1] - 0.55), "lava")


# --- Pipes, chains and trusses -----------------------------------------------------------------------

def pipe(m: BlockMesh, points: Sequence[Sequence[float]], size: float = 0.7, mat: str = "copper", joint: str = "copper_dk", clamp: float = 3.0) -> None:
    """Square pipe through axis-aligned points with a block at every bend and clamps along the runs."""
    pts = [np.asarray(p, float) for p in points]
    h = size / 2
    for p, q in zip(pts, pts[1:]):
        lo, hi = np.minimum(p, q) - h * 0.98, np.maximum(p, q) + h * 0.98
        m.box(*zip(lo, hi), mat)
        axis = int(np.argmax(np.abs(q - p)))
        n = int(abs(q - p)[axis] // clamp)
        for k in range(n):
            c = p + (q - p) * (k + 0.5) / n
            s = np.full(3, h + 0.12)
            s[axis] = 0.16
            m.box(*zip(c - s, c + s), joint)
    for p in pts:
        m.box(*zip(p - h - 0.14, p + h + 0.14), joint)


LINK = 1.2  # height of one pair of chain links


def chain_pair(m: BlockMesh, x: float, y: float, z: float, mat: str = "chain") -> None:
    """Two square links, one across the other, hanging in [z, z + LINK]."""
    t, w = 0.15, 0.3
    for k, axis in enumerate("xy"):
        z0, z1 = z + k * LINK / 2 - 0.12, z + (k + 1) * LINK / 2 + 0.12
        c = (x, y)["xy".index(axis)]
        for a, b in (((c - w, c - w + t), (z0, z1)), ((c + w - t, c + w), (z0, z1)), ((c - w + t, c + w - t), (z0, z0 + t)), ((c - w + t, c + w - t), (z1 - t, z1))):
            across = (y - t / 2, y + t / 2) if axis == "x" else (x - t / 2, x + t / 2)
            m.box(*((a, across, b) if axis == "x" else (across, a, b)), mat)


def truss(m: BlockMesh, axis: str, along: Range, u: Range, v: Range, bay: float, post: float = 0.8, mats: tuple[str, str, str] = ("bronze", "bronze_dk", "bronze_lt"), corner: float = 1.3) -> None:
    """Box truss: four heavy corner posts, a ring at every bay, crossed braces and riveted corner gussets."""
    body, dark, _ = mats
    i = "xyz".index(axis)

    def put(a: Range, b: Range, c: Range, mat: str) -> None:
        s: list[Range] = [b, c]
        s.insert(i, a)
        m.box(*s, mat)

    ends = lambda r, w: ((r[0], r[0] + w), (r[1] - w, r[1]))
    for b in ends(u, post):
        for c in ends(v, post):
            put(along, b, c, body)
    bays = cells(along, bay)
    ring = 0.6 * post
    edges = [b[0] for b in bays] + [along[1]]
    for e in edges:
        a0 = min(max(e - ring / 2, along[0]), along[1] - ring)
        for b in ends(u, ring):
            put((a0, a0 + ring), (b[0] + 0.08, b[1] - 0.08) if ring > 0.3 else b, (v[0] + post, v[1] - post), body)
        for c in ends(v, ring):
            put((a0, a0 + ring), (u[0] + post, u[1] - post), (c[0] + 0.08, c[1] - 0.08) if ring > 0.3 else c, body)
    p, q = (k for k in range(3) if k != i)
    for normal, fixed, free, span in ((p, u, q, v), (q, v, p, u)):
        n = np.eye(3)[normal]
        for sign, at in ((-1, fixed[0]), (1, fixed[1])):
            for a, b in bays:
                for d1 in (0, 1):
                    s, e = np.zeros(3), np.zeros(3)
                    s[i], e[i] = a + 0.2, b - 0.2
                    s[free], e[free] = (span[0] + 0.6 * post, span[1] - 0.6 * post)[:: 1 if d1 else -1]
                    # Which brace lies outside depends on its lean from the centre line, so port mirrors starboard.
                    outside = (e[free] - s[free]) * (s[1] + e[1]) > 0 if normal != 1 else d1 > 0
                    s[normal] = e[normal] = at - sign * (0.32 if outside else 0.5) * post
                    bar(m, s, e, (0.42 * post, 0.3 * post), n, dark)
            face = ("-" if sign < 0 else "+") + "xyz"[normal]
            for a in edges:
                for lo, hi in ends(span, corner):  # gusset plates tie each bay ring to the posts
                    g = (max(a - corner / 2, along[0]), min(a + corner / 2, along[1]))
                    r = (g, (lo, hi)) if i < free else ((lo, hi), g)
                    on_face(m, face, at, (0, 0.14), *r, body)
                    rivets(m, face, at + sign * 0.14, *r, inset=0.3, size=0.22)


def shell(m: BlockMesh, x: float = 0.0, y: float = 0.0, z: float = 0.0) -> None:
    """800 mm round lying along x with its nose toward -x, 6.6 blocks long and centred on the origin."""
    for a, b, h, mat in ((3.0, 3.3, 0.95, "iron_dk"), (-0.6, 3.0, 1.0, "gold"), (2.0, 2.4, 1.1, "copper"), (0.0, 0.4, 1.1, "copper"), (1.0, 1.3, 1.06, "red"),
                         (-1.6, -0.6, 0.86, "gold"), (-2.3, -1.6, 0.66, "bronze"), (-2.9, -2.3, 0.44, "copper"), (-3.3, -2.9, 0.22, "iron_dk")):
        m.box((x + a, x + b), (y - h, y + h), (z - 0.74 * h, z + 0.74 * h), mat)
        m.box((x + a + 0.01, x + b - 0.01), (y - 0.74 * h, y + 0.74 * h), (z - h, z + h), mat)
