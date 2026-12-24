"""Clearance of moving parts: solids that share volume.

`meets` looks at single poses, `check_motion` follows whole tables of moves, between the frames as well as on them.
Both are the same proof, worked out by the Rust program behind `ship_check`: a pose is a move that goes nowhere. Parts
that only touch, sharing up to 0.0001 blocks of depth, are not reported by either.
"""
from __future__ import annotations

from collections.abc import Callable, Iterable
from math import ceil, inf, nextafter

import numpy as np

from ship_parts import ship_check
from ship_parts.block_mesh import BlockMesh
from ship_parts.motion import Node, Pose, moved, world_matrices


class Matter:
    """Convex solids where they stand in one pose, grouped by faces and corners per face. Never empty by accident."""

    def __init__(self, groups: dict[tuple[int, int], np.ndarray]):
        if not any(map(len, groups.values())):
            raise ValueError("no solids; say `Matter.nothing()` if that is meant")
        self.groups = groups  # (N, faces, corners, 3) each

    @classmethod
    def nothing(cls) -> Matter:
        """Empty space, for a caller who means it."""
        out = cls.__new__(cls)
        out.groups = {}
        return out

    @classmethod
    def of(cls, mesh: BlockMesh, name: str = "this mesh") -> Matter:
        """All the matter of a mesh, proved to be behind everything that it draws: the only way from a mesh to matter."""
        return _proved(_copied(mesh), mesh.triangles(), name)

    @classmethod
    def join(cls, parts: Iterable[Matter]) -> Matter:
        parts, shapes = list(parts), {}
        for p in parts:
            for k, v in p.groups.items():
                shapes.setdefault(k, []).append(v)
        if parts and not shapes:
            return cls.nothing()
        return cls({k: np.concatenate(v) for k, v in shapes.items()})

    def __add__(self, other: Matter) -> Matter:
        return Matter.join([self, other])

    def __len__(self) -> int:
        return sum(map(len, self.groups.values()))

    def moved(self, matrix: np.ndarray) -> Matter:
        return Matter({k: moved(v, matrix) for k, v in self.groups.items()}) if len(self) else self

    def farthest(self, centre: np.ndarray) -> float:
        """Distance from `centre` to the farthest corner."""
        return max(float(np.linalg.norm(v - centre, axis=-1).max()) for v in self.groups.values())

    def near(self, centre: np.ndarray, reach: float) -> Matter:
        """The solids that a part sweeping `reach` around `centre` could touch; `nothing` if all are farther away."""
        out = {k: v[((v.max((1, 2)) > centre - reach) & (v.min((1, 2)) < centre + reach)).all(1)] for k, v in self.groups.items()}
        return Matter(found) if (found := {k: v for k, v in out.items() if len(v)}) else Matter.nothing()

    def runs(self) -> list[tuple[int, int, int]]:
        return [v.shape[:3] for v in self.groups.values()]


def _copied(mesh: BlockMesh) -> dict[tuple[int, int], np.ndarray]:
    """The solids of a mesh as they are now, grouped as in `Matter`. What the mesh draws may be something else."""
    shapes: dict[tuple[int, int], list[np.ndarray]] = {}
    for f in mesh.solids:
        shapes.setdefault(f.shape[:2], []).append(f)
    out = {k: np.stack(v) for k, v in shapes.items()}
    for v in out.values():
        v.flags.writeable = False
    return out


def _proved(solids: dict[tuple[int, int], np.ndarray], drawn: np.ndarray, name: str) -> Matter:
    """The matter of `name`, once each triangle it draws is proved to have one of its solids right behind it."""
    if not solids:
        raise ValueError(f"{name}: has no solids, so nothing could touch it")
    out = Matter(solids)
    numbers = [*(ship_check.points(f"{name}: solids", v, None, None, None, 3) for v in solids.values()), ship_check.points(f"{name}: faces", drawn, None, 3, 3)]
    try:
        bare = ship_check.ask({"check": "drawn", "solids": out.runs(), "triangles": len(drawn)}, numbers, bare=lambda n: type(n) is int and 0 <= n <= len(drawn))["bare"]
    except ship_check.ShipCheckError as e:
        raise ship_check.ShipCheckError(f"{name}: {e}") from None
    if bare:
        raise ValueError(f"{name}: {bare} of {len(drawn)} drawn triangles have no solid behind them, so a check would miss what they show; draw blocks with `BlockMesh.blocks`")
    return out


def meets_each(moving: list[Matter], fixed: Matter) -> list[bool]:
    """For every set of solids, whether any of them shares volume with a `fixed` one. Only `fixed` may be `nothing`."""
    if not moving or not all(map(len, moving)):
        raise ValueError("a pose without solids, which nothing could touch")
    if not len(fixed):
        return [False] * len(moving)
    numbers = [ship_check.points("solids", v, None, None, None, 3) for m in (*moving, fixed) for v in m.groups.values()]
    answers = lambda v: type(v) is list and len(v) == len(moving) and all(type(n) is bool for n in v)
    return ship_check.ask({"check": "poses", "sets": [m.runs() for m in moving], "others": fixed.runs()}, numbers, found=answers)["found"]


def meets(moving: Matter, fixed: Matter) -> bool:
    """Whether any solid shares volume with a `fixed` one."""
    return meets_each([moving], fixed)[0]


def steps(limits: tuple[float, float], step: float) -> np.ndarray:
    lo, hi = limits
    return np.unique(np.append(np.linspace(lo, hi, int(np.ceil((hi - lo) / step)) + 1), 0.0))


class Sweep:
    """Posed parts of a node tree, with one line per colliding pose range."""

    def __init__(self, meshes: dict[str, BlockMesh], nodes: list[Node]):
        self.nodes = nodes
        self.tris = {k: m.triangles() for k, m in meshes.items()}
        self.by_name = {n.name: n for n in nodes}
        self.found: list[str] = []
        self._copies = {k: _copied(m) for k, m in meshes.items()}  # what happens to a mesh later is not half seen
        self._built: dict[str, Matter] = {}

    def built(self, mesh: str, name: str = "") -> Matter:
        """Solids of a mesh as it is built, proved once to be behind all that it draws. `name` is the part to blame."""
        if mesh not in self._built:
            self._built[mesh] = _proved(self._copies[mesh], self.tris[mesh], name or mesh)
        return self._built[mesh]

    def carriers(self, names: list[str]) -> list[Node]:
        """The nodes that decide where `names` stand."""
        needed, left = set(), list(names)
        while left:
            n = self.by_name[left.pop()]
            if n.name not in needed:
                needed.add(n.name)
                left += [k for k in (n.parent, n.aim) if k]
        return [n for n in self.nodes if n.name in needed]

    def _worlds(self, names: list[str], pose: Pose) -> dict[str, np.ndarray]:
        unknown = [k for k in pose if k not in self.by_name or not self.by_name[k].travel]
        if unknown:
            raise KeyError(f"pose names that are not joints: {sorted(unknown)}")
        nodes = self.carriers(names)
        return world_matrices(nodes, {n.name: pose[n.name] for n in nodes if n.name in pose})

    def posed(self, names: list[str], pose: Pose) -> np.ndarray:
        """Triangles of these parts, to measure what is seen."""
        world = self._worlds(names, pose)
        return np.concatenate([moved(self.tris[self.by_name[n].mesh], world[n]) for n in names])

    def matter(self, names: list[str], pose: Pose) -> Matter:
        """Solids of these parts, to check what they touch. A part that has none is an error."""
        world = self._worlds(names, pose)
        return Matter.join(self.built(self.by_name[n].mesh, n).moved(world[n]) for n in names)

    def under(self, name: str) -> list[str]:
        """`name` and every real piece carried by it."""
        carried = [name]
        for n in self.nodes:
            if n.parent in carried and not n.effect:
                carried.append(n.name)
        return [n for n in carried if self.by_name[n].mesh]

    def immobile(self) -> list[str]:
        moving: set[str] = set()
        for n in self.nodes:
            if n.travel or n.aim or n.effect or n.parent in moving:
                moving.add(n.name)
        return [n.name for n in self.nodes if n.mesh and n.name not in moving]

    def report(self, what: str, angles: list[str]) -> None:
        if angles:
            self.found.append(f"{what}: {len(angles)} poses collide, {angles[0]} to {angles[-1]}")

    def meet(self, what: str, posed: dict[str, Matter], fixed: Matter) -> None:
        """Report the poses, by name, in which solids share volume with `fixed` ones."""
        self.report(what, [k for k, n in zip(posed, meets_each(list(posed.values()), fixed)) if n])


# --- Whole tables of moves -----------------------------------------------------------------------------

Track = list[tuple[float, float]]  # (frame, value) corners with a constant push between them
Tracks = dict[str, Track]


def pose_from(tracks: Tracks, frame: float) -> Pose:
    return {name: float(np.interp(frame, *zip(*track))) for name, track in tracks.items()}


LATEST = 1e6  # frames either way from 0, as in the program


def _number(what: str, v: float, endless: bool = False) -> float:
    """A plain finite number; only a time in a presence may be endless. Every number is looked at here before any sum."""
    if isinstance(v, (bool, np.bool_)) or not isinstance(v, (int, float, np.integer, np.floating)) or not (-LATEST <= v <= LATEST or endless and v in (-inf, inf)):
        raise ValueError(f"{what}: {v!r} is not a number within {LATEST:,.0f} of 0")
    return float(v)


def _numbers(what: str, rows: Iterable[Iterable[float]], endless: bool = False) -> list[tuple[float, float]]:
    return [(_number(what, a, endless), _number(what, b, endless)) for a, b in rows]


def _names(what: str, names: Iterable[str]) -> list[str]:
    listed = [] if isinstance(names, str) else list(names)
    if isinstance(names, str) or not all(isinstance(n, str) for n in listed):
        raise ValueError(f"{what}: {names!r} is not a list of names")
    return listed


def corners(tracks: Tracks) -> list[float]:
    return sorted({float(f) for track in tracks.values() for f, _ in track})


# When a part is there: from the first moment of each time until just before the second, in rising order. A part that
# is not named is always there, one with no times never.
Presence = dict[str, list[tuple[float, float]]]


def absent(presence: Presence, t: float) -> set[str]:
    """The parts that are not there at one moment."""
    return {name for name, times in presence.items() if not any(a <= t < b for a, b in times)}


def while_at_most(track: Track, limit: float) -> list[tuple[float, float]]:
    """The times at which a track is not above `limit`, for `Presence`."""
    track, limit = _numbers("track", track), _number("limit", limit)
    out: list[tuple[float, float]] = []
    begin = -inf if track[0][1] <= limit else None
    for (t, v), (u, w) in zip(track, track[1:]):
        if (v <= limit) != (w <= limit):
            at = t + (u - t) * (limit - v) / (w - v)
            if begin is None:
                begin = at
            else:
                out.append((begin, nextafter(at, inf)))
                begin = None
    return [(a, b) for a, b in [*out, *([(begin, inf)] if begin is not None else [])] if a < b]


def while_between(track: Track, low: float, high: float = inf) -> list[tuple[float, float]]:
    """The times at which a track is at `low` or above it, and below `high`, for `Presence`."""
    track, low = _numbers("track", track), _number("low", low)
    within = lambda v: low <= v < high
    looks = [(-inf, track[0][1])]      # moments with their values: all corners, all crossings, and one between any two of them
    for (t, v), (u, w) in zip(track, track[1:]):
        ends = sorted([(t, v), (u, w), *((t + (u - t) * (limit - v) / (w - v), limit) for limit in (low, high) if min(v, w) < limit < max(v, w))])
        for (a, x), (b, y) in zip(ends, ends[1:]):
            looks += [(a, x), (nextafter(a, inf), (x + y) / 2)]
    looks += [track[-1], (nextafter(track[-1][0], inf), track[-1][1])]
    out: list[tuple[float, float]] = []
    begin = None
    for t, v in looks:
        if within(v) and begin is None:
            begin = t
        elif not within(v) and begin is not None:
            out.append((begin, t))
            begin = None
    return [(a, b) for a, b in [*out, *([(begin, inf)] if begin is not None else [])] if a < b]


def both(one: list[tuple[float, float]], other: list[tuple[float, float]]) -> list[tuple[float, float]]:
    """The times that lie in both lists."""
    return sorted((max(a, c), min(b, d)) for a, b in one for c, d in other if max(a, c) < min(b, d))


def _shown(presence: Presence, first: float, last: float) -> dict[str, list[tuple[float, float]]]:
    """First and last frame of every time that begins or ends between `first` and `last`, as the program takes them."""
    for name, times in presence.items():
        if not all(a < b for a, b in times) or any(b > c for (_, b), (c, _) in zip(times, times[1:])):
            raise ValueError(f"{name}: times must rise and not overlap, but are {times}")
    return {name: [(max(a, first), min(nextafter(b, -inf), last)) for a, b in times if a <= last and b > first] for name, times in presence.items()}


def away(there: Presence, first: float, last: float) -> dict[str, list[tuple[float, float]]]:
    """For a report: the times between two frames at which a part is not there, for each part that is away at all."""
    out = {}
    for name, times in there.items():
        ends = [first, *(min(max(t, first), last) for pair in times for t in pair), last]
        if gaps := [(a, b) for a, b in zip(ends[::2], ends[1::2]) if a < b]:
            out[name] = gaps
    return out


# A surface of liquid: its name, the pools it fills (low and high x, low and high y, bottom), its height over time and
# the parts that may dip into it. All its pools share the height.
Pool = tuple[tuple[float, float], tuple[float, float], float]
Surface = tuple[str, list[Pool], Track, set[str]]
MOST_KEYS = 10_000  # pools times heights of one surface
FILM = 0.002  # a pool less deep than this counts as dry, because nothing thinner can be checked


def _liquid(name: str, pools: list[Pool], level: Track) -> dict[str, tuple[list[tuple[float, BlockMesh]], list[tuple[float, float]]]]:
    """Each pool as a box that changes its height as the level does, and the times at which it is not dry."""
    if not pools or not level or any(not a < b for (a, _), (b, _) in zip(level, level[1:])) or any(not (x[0] < x[1] and y[0] < y[1]) for x, y, _ in pools):
        raise ValueError(f"{name}: a surface needs pools with a low and a high side, and heights at rising times")
    if len(pools) * len(level) > MOST_KEYS:
        raise ValueError(f"{name}: {len(pools)} pools with {len(level)} heights are too much for one check (at most {MOST_KEYS} together)")
    out = {}
    for i, (x, y, bottom) in enumerate(pools):
        dry = bottom + FILM
        turns = {t + (u - t) * (dry - v) / (w - v) for (t, v), (u, w) in zip(level, level[1:]) if min(v, w) < dry < max(v, w)}
        keys, times = [], sorted(turns | {t for t, _ in level})
        for t, height in zip(times, np.interp(times, *zip(*level)).tolist()):
            box = BlockMesh()
            box.box(x, y, (bottom, max(dry, height)), "liquid")
            keys.append((t, box))
        out[f"{name}, pool {i}"] = keys, while_at_most([(t, -v) for t, v in level], -dry)
    return out


def check_motion(s: Sweep, tracks: Tracks, stretches: list[tuple[float, float]] | None = None, there: Presence = {}, *, shapes: dict[str, list[tuple[float, BlockMesh]]] = {},
                 allowed: Iterable[tuple[str, str, float, float, float]] = (), expected: Iterable[str] = (), surfaces: Iterable[Surface] = ()) -> list[str]:
    """Every part of the tree against every part with a joint between them, both sides of the ship on their own.

    Every pair of convex solids is tested for shared volume, so faces on the same grid lines and solids inside
    one another count, and faces that only touch do not. A pair passes only when it is proved clear all the way:
    straight moves exactly, turns by limits on how far their paths can bend. Turning solids that come within about
    0.0002 blocks without lying flush cannot be told from contact and are reported.

    Without `stretches` the whole time from the first key of any joint to the last is looked at. A call with `shapes` or
    `surfaces` must name them, because those change also while no joint moves, and so must one in which `there` lets a
    part come or go outside that time.

    Joints without a track stand at 0, and parts at rest are looked at like all others. Not compared: parts without
    a joint between them, which are built as one piece, nodes that are only an effect, and a part while `there` says it
    is away. `ship_check` lists what is accepted; anything else is an error. All stretches in one call share the work
    between the threads.

    `shapes` gives a part other meshes over time, in place of its own: the same solids in the same order, each only
    stretched along the axes and shifted. Corners move straight from one to the next; before the first and after the
    last it stays as it is. Such a part is compared with every other, also without a joint.

    `allowed` names two parts that must touch, between which frames, and how deep they may enter one another then.
    Where times overlap the greater depth counts; at all other times the pair must stay clear. As everywhere, 0.0001
    blocks more are only touching. A gap up to about 0.01 blocks is touching. A pair that never touches is reported,
    unless some of its times were looked at only in part or none of them at all.
    Depth counts for each pair of single solids, along the way on which they come apart soonest, and not for the parts
    as a whole. Thin layers can hide a deep overlap: two cubes in the same place are 1 block deep in one another, but
    with each built of ten flat layers no two layers are deeper than 0.1.

    `expected` names parts that must take part: real pieces of the tree that are there at some moment.

    `surfaces` are liquids, see `Surface`. Moving parts must stay out of them, except those that may dip. Only the space
    between bottom and level counts, and nothing while that is less than `FILM`.
    """
    tracks = {name: _numbers(f"track of {name}", track) for name, track in tracks.items()}
    there = {name: _numbers(f"times of {name}", times, endless=True) for name, times in there.items()}
    shapes = {name: [(_number(f"shapes of {name}", t), mesh) for t, mesh in keys] for name, keys in shapes.items()}
    allowed = [(*_names("allowed", (a, b)), _number("allowed", t), _number("allowed", u), _number("allowed", deep)) for a, b, t, u, deep in allowed]
    expected = _names("expected", expected)
    surfaces = [(name, [(*_numbers(name, (x, y)), _number(name, bottom)) for x, y, bottom in where], _numbers(name, level), _names(name, may)) for name, where, level, may in surfaces]
    if stretches is None:
        if shapes or surfaces:
            raise ValueError("name the stretches to look at: shapes and surfaces change also while no joint moves")
        ends = corners(tracks) or [0.0]
        for name, times in there.items():
            for t in (t for pair in times for t in pair if abs(t) != inf and not ends[0] <= t <= ends[-1]):
                raise ValueError(f"{name}: comes or goes at frame {t:g}, but only frames {ends[0]:g} to {ends[-1]:g} would be looked at; name the stretches")
        stretches = list(zip(ends, ends[1:])) or [(ends[0], ends[0])]
    if not stretches:
        raise ValueError("no stretch of frames to look at")
    stretches = _numbers("stretches", stretches)
    parts = {n.name: n for n in s.nodes if n.mesh and not n.effect}
    for name in {*shapes, *expected, *(n for a in allowed for n in a[:2]), *(n for _, _, _, dips in surfaces for n in dips)}:
        if name not in parts:
            raise ValueError(f"{name}: there is no such part in the tree, or it has no mesh or is only an effect")
    pools, liquid, dips = {}, {}, {}
    for name, where, level, may in surfaces:
        for pool, filled in _liquid(name, where, level).items():
            pools[pool], liquid[pool], dips[pool] = filled, name, sorted(may)
    if len(liquids := {name for name, *_ in surfaces}) != len(surfaces) or (liquids | pools.keys()) & s.by_name.keys():
        raise ValueError(f"surfaces need names of their own, but are called {sorted(liquids)}")
    if len(parts) + len(pools) < 2:
        raise ValueError("there are no two parts to compare")
    for name in there:
        if name not in s.by_name:
            raise ValueError(f"{name}: there is no such part to hide")
    shown = _shown({**there, **{pool: times for pool, (_, times) in pools.items()}}, min(a for a, _ in stretches), max(b for _, b in stretches))
    for name in expected:
        if name in shown and not any(a <= d and c <= b for a, b in shown[name] for c, d in stretches):
            raise ValueError(f"{name}: is expected, but never there")
    used = {n.mesh: s.built(n.mesh, n.name) for n in parts.values() if n.name not in shapes}
    changing = {name: [(t, f"{name} at frame {t:g}, shape {i}", mesh) for i, (t, mesh) in enumerate(keys)] for name, keys in {**shapes, **{pool: keys for pool, (keys, _) in pools.items()}}.items()}
    if used.keys() & (names := {label for keys in changing.values() for _, label, _ in keys}):
        raise ValueError(f"meshes are called as shapes are: {sorted(used.keys() & names)}")
    used |= {label: Matter.of(mesh, label) for keys in changing.values() for _, label, mesh in keys}
    known, depths, pairs = {*s.by_name, *pools}, {TOUCH: 0.0, **{a[4] + TOUCH: a[4] for a in allowed}}, {frozenset(a[:2]) for a in allowed}
    real = lambda h: (type(h) is dict and h.keys() == {"stretch", "part", "into", "at", "deep"} and type(h["stretch"]) is int and 0 <= h["stretch"] < len(stretches) and h["part"] in known and h["into"] in known
                      and h["deep"] in depths and ship_check.is_number(h["at"]) and stretches[h["stretch"]][0] <= h["at"] <= stretches[h["stretch"]][1])
    answer = ship_check.ask({
        "check": "motion", "nodes": ship_check.nodes_sent([*s.nodes, *(Node(pool) for pool in pools)]), "tracks": tracks, "stretches": stretches, "shown": shown,
        "meshes": [(k, m.runs()) for k, m in used.items()], "shapes": {name: [(t, label) for t, label, _ in keys] for name, keys in changing.items()}, "allowed": allowed, "liquids": dips,
    }, [ship_check.points("solids", v, None, None, None, 3) for m in used.values() for v in m.groups.values()],
        found=lambda v: type(v) is list and all(map(real, v)), untouched=lambda v: type(v) is list and all(type(p) is list and len(p) == 2 and frozenset(p) in pairs for p in v))
    found: dict[str, list[float]] = {}
    for h in answer["found"]:
        a, b = h["part"], h["into"]
        if a in pools or b in pools:
            what = f"{b} dips into {liquid[a]}" if a in pools else f"{a} dips into {liquid[b]}"
        else:
            what = f"{a} goes more than {deep:g} into {b}" if (deep := depths[h["deep"]]) else f"{a} cuts into {b}"
        found.setdefault(what, []).append(h["at"])
    return [f"{what} at frame {', '.join(f'{t:.4g}' for t in at[:4])}" for what, at in found.items()] + [f"{a} never touches {b}" for a, b in answer["untouched"]]


# --- Loads -------------------------------------------------------------------------------------------------

CONTACT = 0.02   # blocks between a load and what bears, carries or pushes it that still count as touching
STRIDE = 0.1     # blocks anything may travel between two looks at a load
TOUCH = 1e-4     # depth and overlap up to this are only touching, as in the program


def _boxes(boxes: np.ndarray, matrix: np.ndarray) -> np.ndarray:
    """Boxes (low, high) of a part where it stands; it must stand square to the ship, or its boxes would grow."""
    if ((np.abs(matrix[:3, :3]) > 1e-9).sum(1) > 1).any():
        raise ValueError("a part that may hold or push a load is not square to the ship")
    p = moved(boxes, matrix)
    return np.stack([p.min(1), p.max(1)], 1)


def _bearing(load: np.ndarray, under: np.ndarray, play: float) -> np.ndarray:
    """Plan rectangles (low, high) in which boxes `under` touch the load from below."""
    lo, hi = load[:, 0].min(0), load[:, 1].max(0)
    under = under[((under[:, 1] >= lo - play - TOUCH) & (under[:, 0] <= hi + TOUCH)).all(1)]
    lo, hi = np.maximum(load[:, None, 0, :2], under[None, :, 0, :2]), np.minimum(load[:, None, 1, :2], under[None, :, 1, :2])
    gap = load[:, None, 0, 2] - under[None, :, 1, 2]
    hit = (hi - lo > TOUCH).all(2) & (gap <= play + 1e-9) & (gap >= -TOUCH)
    return np.stack([lo[hit], hi[hit]], 1)


def check_held(s: Sweep, tracks: Tracks, loads: dict[str, dict[str, float]], pushers: dict[str, str], gone: Callable[[float], set[str]] = lambda t: set()) -> list[str]:
    """Every load carried through a whole table of moves, one line per load and kind of failure.

    `loads` names what may hold each load and the play it is allowed, usually CONTACT. At every look the holders
    must bear the load on both sides of its middle, along and across. From one look to the next one holder must
    stay, so hand-overs overlap, and a load that moves at all, up and down included, must move exactly as a holder
    does, or straight along x with its pusher touching it from behind. The play is for touching, not for drifting.
    Loads, holders and pushers must stand square to the ship. Each of their solids counts as the box around it, so a
    slope or a round part bears as if it were filled up to that box.
    """
    needed = {*loads, *pushers.values(), *(n for holders in loads.values() for n in holders)}
    for n in reversed(s.nodes):  # parents come first in the tree, so this gathers every carrier of a carrier
        if n.name in needed and n.parent:
            needed.add(n.parent)
    nodes, tracks = [n for n in s.nodes if n.name in needed], {k: v for k, v in tracks.items() if k in needed}
    solids = {n: np.concatenate([np.stack([v.min((1, 2)), v.max((1, 2))], 1) for v in s.built(s.by_name[n].mesh, n).groups.values()]) for n in {*loads, *pushers.values(), *(h for holders in loads.values() for h in holders)}}
    ends, found = corners(tracks), {}
    looks: list[float] = []
    for a, b in zip(ends, ends[1:]):
        far = max(abs(np.interp(b, *zip(*t)) - np.interp(a, *zip(*t))) for n, t in tracks.items() if s.by_name[n].slide)
        looks += np.linspace(a, b, max(2, ceil(far / STRIDE)) + 1)[:-1].tolist()
    looks.append(ends[-1])
    before: dict[str, tuple[set[str], dict[str, np.ndarray]]] = {}
    for t in looks:
        world, hidden = world_matrices(nodes, pose_from(tracks, t)), gone(t)
        for load, holders in loads.items():
            if load in hidden:
                before.pop(load, None)
                continue
            body = _boxes(solids[load], world[load])
            size = (body[:, 1] - body[:, 0]).prod(1)
            middle = (body.mean(1) * size[:, None]).sum(0) / size.sum()
            touch = {n: r for n, play in holders.items() if len(r := _bearing(body, _boxes(solids[n], world[n]), play))}
            rests = np.concatenate(list(touch.values())) if touch else np.empty((0, 2, 2))
            if not len(rests) or (rests[:, 0].min(0) > middle[:2]).any() or (rests[:, 1].max(0) < middle[:2]).any():
                found.setdefault(f"{load} is not held", []).append(t)
            at = {n: world[n][:3, 3] for n in (load, *holders, pushers[load])}
            if load in before:
                held, was = before[load]
                step = at[load] - was[load]
                if held and touch and not held & set(touch):
                    found.setdefault(f"{load} changes hands without an overlap", []).append(t)
                if np.linalg.norm(step) > 1e-9 and not any(np.abs(at[n] - was[n] - step).max() < 1e-9 for n in held & set(touch)):
                    push, way = _boxes(solids[pushers[load]], world[pushers[load]]), np.sign(step[0])
                    face, back = (push[:, 1, 0], body[:, 0, 0]) if way > 0 else (-push[:, 0, 0], -body[:, 1, 0])
                    level = ((push[:, None, 1, 1:] > body[None, :, 0, 1:]) & (push[:, None, 0, 1:] < body[None, :, 1, 1:])).all(2)
                    near = (np.abs(face[:, None] - back[None]) <= CONTACT + 1e-9) & level
                    if np.abs(step[1:]).max() > 1e-9 or not near.any() or np.abs(at[pushers[load]] - was[pushers[load]] - step).max() > 1e-9:
                        found.setdefault(f"{load} moves with nothing behind it", []).append(t)
            before[load] = (set(touch), at)
    return [f"{what} at frame {times[0]:.4g} to {times[-1]:.4g}, {len(times)} looks" for what, times in found.items()]
