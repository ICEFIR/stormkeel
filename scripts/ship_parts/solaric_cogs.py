"""The pair of round cogs in a bay of a Solaric hull: a large wheel in bright brass and a smaller one in golden brown half a block
behind it, whose teeth stand in its gaps, each on an iron axle with a bearing on the wall. Behind both glows the light of the hall.

The teeth are square boxes that are turned, not steps: a wheel stands at any angle. Drawn for the port side, in blocks, with x aft,
z up and y = 0 the face of the wall; the wheels stand before it at negative y. A wheel is drawn about its axle, its back at y = 0.
The fronts have a drawing of their own, 32 pixels a block, the same from all sides, because the wheels turn.
"""
from __future__ import annotations

from functools import lru_cache
import json
import math
from typing import NamedTuple

import numpy as np

from ship_parts import forged
from ship_parts.block_grid import KINDS
from ship_parts.block_mesh import BlockMesh
from ship_parts.koldrun_works import gear_train
from ship_parts.motion import Node
from ship_parts.part_model import Look, PartModel, Sheet, part_model
from ship_parts.sequence import TICKS

PIXEL = 1 / 16
MODULE = 15                       # pixels of pitch diameter for each tooth
TOOTH, ABOVE, BELOW = 9, 10, 13   # half width of a tooth, and how far it reaches over and under the pitch circle, in pixels
THICK, SUNK, PROUD = 20, 4, 3     # of a wheel; how deep its web lies in it, and how far the hub stands out, in pixels
HUB, RIM, AXLE = 19, 11, 8        # radius of the hub, width of the rim inside the teeth, half the axle, in pixels
ROUND, STEPS = 14, 3              # sides of a round hole, and flat pieces of rim for each tooth
PLATE, DEEP = 24, 10              # half a bearing and its thickness, in pixels
FINE = 32                         # pixels a block of the drawings


class Wheel(NamedTuple):
    name: str
    teeth: int
    holes: int
    kind: str      # of its metal, in the list of kinds
    tile: str      # the same metal in `forged.tile`
    out: float     # of its back from the wall
    shine: float   # radius of the light behind it
    size: int      # blocks its drawing is wide

    @property
    def root(self) -> float:
        return MODULE * self.teeth / 2 - BELOW

    @property
    def tip(self) -> float:
        return MODULE * self.teeth / 2 + ABOVE

    @property
    def ring(self) -> float:
        return self.root - RIM

    @property
    def middle(self) -> float:
        """Of its holes, from the axle."""
        return (self.ring + HUB) / 2

    @property
    def hole(self) -> float:
        return min((self.ring - HUB) / 2 - 3, self.middle * math.sin(math.pi / self.holes) - 4)


LARGE = Wheel("large wheel", 14, 6, "plate", "forged_brass", 5.0, 6.9, 16)
SMALL = Wheel("small wheel", 9, 5, "aged", "forged_dark_brass", 4.5, 4.9, 10)
WHEELS = LARGE, SMALL
LEAN = -11.0   # degrees by which the small wheel stands lower


def places() -> list[dict]:
    """Where the wheels stand in the plane of the wall, counted from the large one, and how each is turned."""
    return gear_train((0.0, 0.0), [w.teeth for w in WHEELS], [LEAN], MODULE * PIXEL)


def phase(w: Wheel) -> float:
    """Angle of a tooth at rest, from +x towards +z."""
    return places()[WHEELS.index(w)]["phase"]


def _slab(m: BlockMesh, quad: list[tuple[float, float]], y: tuple[float, float], mats: tuple[str, str]) -> None:
    """A flat piece from its outline in x and z: the first material before and behind, the second round it."""
    front, edge = mats
    one = BlockMesh()
    one.solid([(p[0], v, p[1]) for v in y for p in quad], front)
    m.solids += one.solids
    for q in one.quads[front][0]:
        n = np.cross(q[1] - q[0], q[3] - q[0])
        m.quads.setdefault(front if abs(n[1]) > 0.5 * np.linalg.norm(n) else edge, []).append(q[None])


def _ring(m: BlockMesh, r: tuple[float, float], y: tuple[float, float], pieces: int, mats: tuple[str, str]) -> None:
    at = lambda d, n: (d * math.cos(2 * math.pi * n / pieces), d * math.sin(2 * math.pi * n / pieces))
    for n in range(pieces):
        _slab(m, [at(r[0], n), at(r[1], n), at(r[1], n + 1), at(r[0], n + 1)], y, mats)


def wheel(w: Wheel, front: str, edge: str, iron: str) -> BlockMesh:
    """One wheel as it rests, with its axle, drawn about that: its back at y = 0, the axle running through its bearing to the wall."""
    m, both = BlockMesh(), (front, edge)
    for n in range(w.teeth):
        a = 2 * math.pi * n / w.teeth
        c, s, foot = math.cos(a), math.sin(a), w.ring + 4
        _slab(m, [(u * c - v * s, u * s + v * c) for u, v in ((foot, -TOOTH), (w.tip, -TOOTH), (w.tip, TOOTH), (foot, TOOTH))], (-THICK, 0), both)
    _ring(m, (w.ring, w.root), (-THICK, 0), STEPS * w.teeth, both)
    _ring(m, (AXLE, HUB), (-THICK - PROUD, PROUD), 12, both)
    half, low, high = math.pi / w.holes, HUB - 3, w.ring + 3   # each hole has its share of the web, which runs on into hub and rim
    ends = [(r * math.cos(a) - w.middle, r * math.sin(a)) for r in (low, high) for a in (-half, half)]
    ways = sorted({round(math.atan2(z, x) % (2 * math.pi), 9) for x, z in ends} | {2 * math.pi * q / ROUND for q in range(ROUND)})   # the corners of its share, or a gap would stay there
    lines = []
    for t in ways:
        dx, dz = math.cos(t), math.sin(t)
        near, far = w.hole, 4 * w.root
        for _ in range(40):
            r = (far + near) / 2
            x, z = w.middle + dx * r, dz * r
            near, far = (r, far) if low < math.hypot(x, z) < high and abs(math.atan2(z, x)) < half else (near, r)
        lines.append([(w.middle + dx * r, dz * r) for r in (w.hole, near)])
    for n in range(w.holes):
        c, s = math.cos(2 * n * half), math.sin(2 * n * half)
        turned = [[(x * c - z * s, x * s + z * c) for x, z in line] for line in lines]
        for (i0, o0), (i1, o1) in zip(turned, turned[1:] + turned[:1]):
            _slab(m, [i0, o0, o1, i1], (SUNK - THICK, -SUNK), both)
    m.box((-AXLE, AXLE), (-THICK - PROUD - 4, -THICK - PROUD), (-AXLE, AXLE), iron)
    m.box((-AXLE, AXLE), (PROUD, 16 * w.out), (-AXLE, AXLE), iron)
    return m.mapped(lambda g: g * PIXEL).turned("y", -phase(w))   # a right-handed turn about y takes +z to +x


def bearing(iron: str, brass: str) -> BlockMesh:
    """The block on the wall that an axle ends in, and a brass ring round it. Its back is y = 0."""
    m, bore = BlockMesh(), 12   # the corners of the axle reach 11.4
    for z in ((-PLATE, -bore), (bore, PLATE)):
        m.box((-PLATE, PLATE), (-DEEP, 0), z, iron)
        m.box(z, (-DEEP, 0), (-bore, bore), iron)
    _ring(m, (17, 22), (-DEEP - 4, -DEEP), 12, (brass, brass))
    return m.mapped(lambda g: g * PIXEL)


def foot() -> tuple[float, float, float]:
    """The middle of the underside of what stands still, as the machine's file says it, in the game's axes."""
    return 0.0, min(float(s[..., 2].min()) for s in bearings("iron", "brass").solids), 0.0


def behind(x: float, z: float) -> list[tuple[int, int]]:
    """The blocks of the wall that a bearing hides wholly, for a large wheel at x and z."""
    half, out = PLATE * PIXEL, []
    for p in places():
        a, b = x + p["at"][0], z + p["at"][1]
        out += [(i, k) for i in range(math.ceil(a - half), math.floor(a + half)) for k in range(math.ceil(b - half), math.floor(b + half))]
    return out


def stand(x: float, z: float) -> tuple[int, int]:
    """The hidden block of the wall in which the foot of the machine stands, clear of both axles, which end on whole blocks."""
    clear = lambda i, k: all(max(i - x - p["at"][0], x + p["at"][0] - i - 1, k - z - p["at"][1], z + p["at"][1] - k - 1) >= AXLE * PIXEL for p in places())
    if not (free := [c for c in behind(x, z) if clear(*c)]):
        raise ValueError(f"cog bay: with the large wheel at {(x, z)} its bearing hides no block of the wall beside the axle; stand it nearer the middle of a block")
    return free[0]


# --- Drawings ----------------------------------------------------------------------------------------------

def _plane(blocks: int, fine: int) -> tuple[np.ndarray, np.ndarray]:
    """x and z of the middle of every pixel of a drawing `blocks` wide, in pixels of a sixteenth; the first row is the uppermost."""
    c = (np.arange(blocks * fine) + 0.5) * 16 / fine - 8 * blocks
    return np.meshgrid(c, c[::-1])


def _reach(inside: np.ndarray, most: int) -> np.ndarray:
    """How far each pixel lies from the nearest one that is not inside, in pixels of the drawing, up to `most`."""
    out, around = np.full(inside.shape, float(most)), np.pad(inside, most, constant_values=False)
    h, w = inside.shape
    for j in range(-most, most + 1):
        for i in range(-most, most + 1):
            if (far := math.hypot(i, j)) < most:
                out = np.where(around[most + j:most + j + h, most + i:most + i + w], out, np.minimum(out, far))
    return out


def front(w: Wheel) -> np.ndarray:
    """The front of a wheel: light worn edges, a soft shadow in the sunk web, a rivet between the teeth and four on the hub."""
    x, z = _plane(w.size, FINE)
    d, a = np.hypot(x, z), np.degrees(np.arctan2(z, x))
    near = lambda n, first=0.0: np.radians((a - first + 180 / n) % (360 / n) - 180 / n)   # angle from the nearest of n lines
    rest = phase(w)
    tooth = near(w.teeth, rest)
    hub = d < HUB
    web = ~hub & (d <= w.ring) & (np.hypot(d * np.cos(near(w.holes, rest)) - w.middle, d * np.sin(near(w.holes, rest))) >= w.hole)
    rim = (d > w.ring) & ((d <= w.root) | (d * np.cos(tooth) <= w.tip) & (np.abs(d * np.sin(tooth)) < TOOTH))
    metal = _metal(w.tile)[..., :3].astype(float)
    fine = len(metal)
    out, light = metal[np.floor(-z * fine / 16).astype(int) % fine, np.floor(x * fine / 16).astype(int) % fine], np.ones(d.shape)
    for part in (rim, hub):
        edge = _reach(part, 7) / 2
        light = np.where(part, np.where(edge < 1.6, 1.28, np.where(edge < 2.6, 0.86, light)), light)
    shade = 0.80 - 0.22 * np.clip(1 - _reach(~(rim | hub), 10) / 10, 0, 1)
    light = np.where(web, np.where(_reach(hub | web | rim, 4) / 2 < 1.6, 1.06, shade), light)
    for n, first, r, head in ((w.teeth, rest + 180 / w.teeth, w.root - 5.2, 1.9), (4, rest + 45, 14.0, 1.6)):
        off = np.hypot(d * np.cos(near(n, first)) - r, d * np.sin(near(n, first)))
        light = np.where(off < head, 1.32, np.where(off < head + 0.8, 0.68, light))
    alpha = np.full(d.shape, 255.0)   # all of it: the shape is cut by the mesh, and a clear pixel would show at its edge
    return np.dstack([np.clip(out * light[..., None], 0, 255), alpha]).round().astype(np.uint8)


WARM = (255.0, 196.0, 96.0)
GLOW = 16   # blocks that its drawing is wide


def glow() -> np.ndarray:
    """Light on a wall: full in the middle, as good as gone at the edge of the circle."""
    x, z = _plane(GLOW, FINE)
    r = np.clip(1 - np.hypot(x, z) / (8 * GLOW), 0, 1)
    full = np.clip(1.5 * r * r * (3 - 2 * r), 0, 1)
    alpha = np.maximum(255 * full, 1)   # nowhere quite clear: in a picture with a clear pixel the game drops all that is faint when it shrinks it, and the light gets a hard rim
    return np.dstack([*(np.full(r.shape, c) for c in WARM), alpha]).round().astype(np.uint8)


SMOOTH = {("forged_steel", "soot"): "cog_iron", ("forged_steel", "plain"): "smooth_steel", ("forged_brass", ""): "cog_brass", ("forged_dark_brass", ""): "cog_dark_brass"}   # metal that goes on to all sides


def _metal(kind: str, look: str = "") -> np.ndarray:
    return np.array(forged.tile(kind, look, 255).pixels(), np.uint8)


@lru_cache
def pictures() -> dict[str, np.ndarray]:
    """All drawings of the pair, by the names of their textures."""
    return {name: _metal(*of) for of, name in SMOOTH.items()} | {f"cog_{w.name.replace(' ', '_')}": front(w) for w in WHEELS} | {"hall_glow": glow()}


def across() -> dict[str, int]:
    """How many blocks each drawing is wide."""
    return dict.fromkeys(SMOOTH.values(), 1) | {f"cog_{w.name.replace(' ', '_')}": w.size for w in WHEELS} | {"hall_glow": GLOW}


# --- The machine -------------------------------------------------------------------------------------------

def nodes(name: str, at: tuple[float, float, float], turn: str, mirror: str = "") -> list[Node]:
    """The pair on the wall at a place, both wheels turned by the joint `turn` and `turn` + " small"."""
    out = [Node(name, None, "cog bearings", at, mirror)]
    for w, p, joint in zip(WHEELS, places(), (turn, f"{turn} small")):
        out.append(Node(f"{name} {w.name}", name, w.name, (p["at"][0], -w.out, p["at"][1]), axis="y", travel=joint))
    return out


def ratio() -> float:
    return places()[1]["ratio"]


def bearings(iron: str, brass: str) -> BlockMesh:
    m = BlockMesh()
    for p in places():
        m.add(bearing(iron, brass).moved((p["at"][0], 0, p["at"][1])))
    return m


ROOT = "cog pair"
LOOP, RPM = "turn", 4       # what runs with the drive of the ship, and turns of the large wheel in a minute at full speed


class _Own:
    """Textures of blocks, of which this machine shows none: every material has its own."""

    def sides(self, block: str) -> dict:
        raise KeyError(f"{block} would show a tile of the game")

    def clear(self, block: str) -> bool:
        return False


def smooth(kind: str, look: str = "") -> Look:
    """A forged metal without the frame that a single block of it has."""
    return Look(f"neutron:{kind}" + (f"[temper={look}]" if look else ""), tile=f"neutron:block/{SMOOTH[kind, look]}")


def still_looks() -> dict[str, Look]:
    """What the small parts of a Solaric ship wear as still models: the metals of her hull, which go on over a part as they do over many
    blocks. The tile of a whole block, squeezed onto a rod or a pipe, makes a busy grid. The tips of teeth are whole blocks and keep theirs."""
    brass, dark, steel = smooth("forged_brass"), smooth("forged_dark_brass"), smooth("forged_steel", "plain")
    metal = {"plate": brass, "bright": brass, "aged": dark, "forged_dark_brass": dark, "steel": steel, "forged_steel plain": steel}
    lit = {"amber": 15, "lantern": 15}
    return {k: Look(v.cube or v.other, lit.get(k, 0)) for k, v in KINDS.items() if v.cube or v.other} | {"oak_dk": Look("minecraft:dark_oak_planks")} | metal


def machine(mirrored: bool = False) -> PartModel:
    """The pair as the game loads it; the small wheel follows the large one."""
    looks: dict[str, Look | Sheet] = {"iron": smooth("forged_steel", "soot"), "brass": smooth("forged_brass")}
    meshes = {"cog bearings": bearings("iron", "brass")}
    for w, p in zip(WHEELS, places()):
        looks[f"{w.name} edge"] = smooth(w.tile)
        looks[w.name] = Sheet(f"neutron:block/cog_{w.name.replace(' ', '_')}", (-w.size / 2, -w.size / 2), w.size)
        meshes[w.name] = wheel(w, w.name, f"{w.name} edge", "iron")
        shine, (x, z) = f"glow behind the {w.name}", p["at"]
        looks[shine] = Sheet("neutron:block/hall_glow", (x - w.shine, z - w.shine), 2 * w.shine, 15, True)
        meshes["cog bearings"].quads[shine] = [np.array([[(x - w.shine, -0.02, z - w.shine), (x + w.shine, -0.02, z - w.shine), (x + w.shine, -0.02, z + w.shine), (x - w.shine, -0.02, z + w.shine)]])]
    all_ = nodes(ROOT, (0, 0, 0), "cogs", "y" if mirrored else "")
    large, small = (n.name for n in all_[1:])
    return part_model("cog_pair_mirrored" if mirrored else "cog_pair", all_, ROOT, meshes, looks, _Own(), {n.travel: (-180.0, 180.0) for n in all_[1:]},
                      mirrored=mirrored, untouched=[n.name for n in all_], geared={small: (large, ratio())})


def moves(m: PartModel) -> dict:
    """The one loop of a machine: whole turns of both wheels, so that it ends as it began. On both sides of the ship they turn the same way."""
    joint, large, small = m.parts[1]["name"], *(w.teeth for w in WHEELS)
    turns = small // math.gcd(large, small)
    length = round(turns * 60 / RPM * TICKS)
    turn = {"joint": joint, "from": 0, "to": 360 * turns, "start": 0, "length": length, "curve": "even"}
    return {"format": 1, "machine": m.name, "rest": {joint: 0}, "sequences": {LOOP: {"length": length, "loop": True, "steps": [{"name": LOOP, "start": 0, "length": length, "moves": [turn]}]}}}


def across() -> dict[str, int]:
    """How many blocks each drawing is wide."""
    return dict.fromkeys(SMOOTH.values(), 1) | {f"cog_{w.name.replace(' ', '_')}": w.size for w in WHEELS} | {"hall_glow": GLOW}


@lru_cache
def files() -> dict[str, str]:
    """Text files of both machines, by path under src/main/resources."""
    out = {}
    for m in (machine(), machine(True)):
        out |= {f"{'data' if name.endswith('.json') else 'assets'}/neutron/machines/{name}": text for name, text in m.files().items()}
        out |= {f"data/neutron/{folder}/{m.name}.json": json.dumps(said, indent=1) + "\n" for folder, said in (("machine_moves", moves(m)), ("machine_drives", {"loop": LOOP}))}
    return out
