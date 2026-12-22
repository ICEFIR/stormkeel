"""Clearance of moving parts: posed triangles that pass through each other.

`crossings` tests single poses for surfaces that cut each other. `check_motion` follows whole tables of moves,
between the frames as well as on them, and looks for volume that two solids share. Parts that only touch are
not reported by either. Both are worked out by the Rust program behind `ship_check`.
"""
from __future__ import annotations

from collections.abc import Callable
from itertools import groupby
from math import ceil, inf, nextafter

import numpy as np

from ship_parts import ship_check
from ship_parts.block_mesh import BlockMesh
from ship_parts.motion import Node, Pose, moved, world_matrices


def crossings_each(moving: list[np.ndarray], fixed: np.ndarray) -> list[int]:
    """For every set of moving triangles, the number of pairs with `fixed` ones that pass through each other."""
    moving, fixed = [ship_check.points("moving triangles", m, None, 3, 3) for m in moving], ship_check.points("fixed triangles", fixed, None, 3, 3)
    if not moving:
        raise ValueError("no poses to look at")
    if not len(fixed) or not any(map(len, moving)):  # nothing on one side, so nothing to cross
        return [0] * len(moving)
    # The program keeps one side in memory: whichever is smaller. The moving side is nudged off the grid all the same.
    swap = len(moving) == 1 and len(moving[0]) > len(fixed)
    sets, others = ([fixed], moving[0]) if swap else (moving, fixed)
    counts = lambda v: type(v) is list and len(v) == len(moving) and all(type(n) is int and n >= 0 for n in v)
    return ship_check.ask({"check": "crossings", "sets": [len(m) for m in sets], "others": len(others), "nudge_others": swap}, [*sets, others], found=counts)["found"]


def crossings(moving: np.ndarray, fixed: np.ndarray) -> int:
    """Number of triangle pairs that pass through each other."""
    return crossings_each([moving], fixed)[0]


def near(fixed: np.ndarray, centre: np.ndarray, reach: float) -> np.ndarray:
    """Static triangles that a part sweeping `reach` around `centre` could touch."""
    a, b, c = fixed[:, 0], fixed[:, 1], fixed[:, 2]
    return fixed[((np.maximum(np.maximum(a, b), c) > centre - reach) & (np.minimum(np.minimum(a, b), c) < centre + reach)).all(1)]


def steps(limits: tuple[float, float], step: float) -> np.ndarray:
    lo, hi = limits
    return np.unique(np.append(np.linspace(lo, hi, int(np.ceil((hi - lo) / step)) + 1), 0.0))


class Sweep:
    """Posed triangles of a node tree, with one line per colliding pose range."""

    def __init__(self, meshes: dict[str, BlockMesh], nodes: list[Node]):
        self.nodes = nodes
        self.tris = {k: m.triangles() for k, m in meshes.items()}
        self.by_name = {n.name: n for n in nodes}
        self.found: list[str] = []
        self.meshes = meshes

    def carriers(self, names: list[str]) -> list[Node]:
        """The nodes that decide where `names` stand."""
        needed, left = set(), list(names)
        while left:
            n = self.by_name[left.pop()]
            if n.name not in needed:
                needed.add(n.name)
                left += [k for k in (n.parent, n.aim) if k]
        return [n for n in self.nodes if n.name in needed]

    def posed(self, names: list[str], pose: Pose) -> np.ndarray:
        unknown = [k for k in pose if k not in self.by_name or not self.by_name[k].travel]
        if unknown:
            raise KeyError(f"pose names that are not joints: {sorted(unknown)}")
        nodes = self.carriers(names)
        world = world_matrices(nodes, {n.name: pose[n.name] for n in nodes if n.name in pose})
        return np.concatenate([moved(self.tris[self.by_name[n].mesh], world[n]) for n in names])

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

    def meet(self, what: str, posed: dict[str, np.ndarray], fixed: np.ndarray) -> None:
        """Report the poses, by name, whose triangles pass through `fixed`."""
        self.report(what, [k for k, n in zip(posed, crossings_each(list(posed.values()), fixed)) if n])


# --- Whole tables of moves -----------------------------------------------------------------------------

Track = list[tuple[float, float]]  # (frame, value) corners with a constant push between them
Tracks = dict[str, Track]


def pose_from(tracks: Tracks, frame: float) -> Pose:
    return {name: float(np.interp(frame, *zip(*track))) for name, track in tracks.items()}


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


def _shown(s: Sweep, presence: Presence, first: float, last: float) -> dict[str, list[tuple[float, float]]]:
    """First and last frame of every time that begins or ends between `first` and `last`, as the program takes them."""
    for name, times in presence.items():
        if name not in s.by_name:
            raise ValueError(f"{name}: there is no such part to hide")
        if not all(a < b for a, b in times) or any(b > c for (_, b), (c, _) in zip(times, times[1:])):
            raise ValueError(f"{name}: times must rise and not overlap, but are {times}")
    return {name: [(max(a, first), min(nextafter(b, -inf), last)) for a, b in times if a <= last and b > first] for name, times in presence.items()}


def check_motion(s: Sweep, tracks: Tracks, stretches: list[tuple[float, float]] | None = None, there: Presence = {}) -> list[str]:
    """Every part of the tree against every part with a joint between them, both sides of the ship on their own.

    Every pair of convex solids is tested for shared volume, so faces on the same grid lines and solids inside
    one another count, and faces that only touch do not. A pair passes only when it is proved clear all the way:
    straight moves exactly, turns by limits on how far their paths can bend. Turning solids that come within about
    0.0002 blocks without lying flush cannot be told from contact and are reported.

    Joints without a track stand at 0, and parts at rest are looked at like all others. Not compared: parts without
    a joint between them, which are built as one piece, nodes that are only an effect, and a part while `there` says it
    is away. `ship_check` lists what is accepted; anything else is an error. All stretches in one call share the work
    between the threads.
    """
    if stretches is None:
        ends = corners(tracks) or [0.0]
        stretches = list(zip(ends, ends[1:])) or [(ends[0], ends[0])]
    if not stretches:
        raise ValueError("no stretch of frames to look at")
    stretches = [(float(a), float(b)) for a, b in stretches]
    parts = [n for n in s.nodes if n.mesh and not n.effect]
    if len(parts) < 2:
        raise ValueError("there are no two parts to compare")
    if bare := [n.name for n in parts if not s.meshes[n.mesh].solids]:
        raise ValueError(f"parts without solids, which nothing could touch: {bare}")
    used = {n.mesh: [ship_check.points(f"solid of {n.mesh}", f, None, None, 3) for f in s.meshes[n.mesh].solids] for n in parts}
    real = lambda h: (type(h) is dict and h.keys() == {"stretch", "part", "into", "at"} and type(h["stretch"]) is int and 0 <= h["stretch"] < len(stretches) and h["part"] in s.by_name and h["into"] in s.by_name
                      and ship_check.is_number(h["at"]) and stretches[h["stretch"]][0] <= h["at"] <= stretches[h["stretch"]][1])
    hits = ship_check.ask({
        "check": "motion", "nodes": ship_check.nodes_sent(s.nodes), "tracks": {k: [(float(f), float(v)) for f, v in t] for k, t in tracks.items()}, "stretches": stretches, "shown": _shown(s, there, min(a for a, _ in stretches), max(b for _, b in stretches)),
        "meshes": [(k, [(sum(1 for _ in run), *shape) for shape, run in groupby(solids, lambda f: f.shape[:2])]) for k, solids in used.items()],
    }, [f for solids in used.values() for f in solids], found=lambda v: type(v) is list and all(map(real, v)))["found"]
    found: dict[tuple[str, str], list[float]] = {}
    for h in hits:
        found.setdefault((h["part"], h["into"]), []).append(h["at"])
    return [f"{a} cuts into {b} at frame {', '.join(f'{t:.4g}' for t in at[:4])}" for (a, b), at in found.items()]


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
    Loads, holders and pushers must stand square to the ship.
    """
    needed = {*loads, *pushers.values(), *(n for holders in loads.values() for n in holders)}
    for n in reversed(s.nodes):  # parents come first in the tree, so this gathers every carrier of a carrier
        if n.name in needed and n.parent:
            needed.add(n.parent)
    nodes, tracks = [n for n in s.nodes if n.name in needed], {k: v for k, v in tracks.items() if k in needed}
    part = {n: s.by_name[n].mesh for n in {*loads, *pushers.values(), *(h for holders in loads.values() for h in holders)}}
    solids = {k: np.array([[f.min((0, 1)), f.max((0, 1))] for f in s.meshes[k].solids]) for k in {*part.values()}}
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
            body = _boxes(solids[part[load]], world[load])
            size = (body[:, 1] - body[:, 0]).prod(1)
            middle = (body.mean(1) * size[:, None]).sum(0) / size.sum()
            touch = {n: r for n, play in holders.items() if len(r := _bearing(body, _boxes(solids[part[n]], world[n]), play))}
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
                    push, way = _boxes(solids[part[pushers[load]]], world[pushers[load]]), np.sign(step[0])
                    face, back = (push[:, 1, 0], body[:, 0, 0]) if way > 0 else (-push[:, 0, 0], -body[:, 1, 0])
                    level = ((push[:, None, 1, 1:] > body[None, :, 0, 1:]) & (push[:, None, 0, 1:] < body[None, :, 1, 1:])).all(2)
                    near = (np.abs(face[:, None] - back[None]) <= CONTACT + 1e-9) & level
                    if np.abs(step[1:]).max() > 1e-9 or not near.any() or np.abs(at[pushers[load]] - was[pushers[load]] - step).max() > 1e-9:
                        found.setdefault(f"{load} moves with nothing behind it", []).append(t)
            before[load] = (set(touch), at)
    return [f"{what} at frame {times[0]:.4g} to {times[-1]:.4g}, {len(times)} looks" for what, times in found.items()]
