"""Clearance of moving parts: posed triangles that pass through each other.

`crossings` tests single poses for surfaces that cut each other. `check_motion` follows whole tables of moves,
between the frames as well as on them, and looks for volume that two solids share. Parts that only touch are
not reported by either. Both are worked out by the Rust program behind `ship_check`.
"""
from __future__ import annotations

from collections.abc import Callable
from itertools import groupby

import numpy as np

from ship_parts import ship_check
from ship_parts.block_mesh import BlockMesh
from ship_parts.motion import Node, Pose, moved, world_matrices


def crossings_each(moving: list[np.ndarray], fixed: np.ndarray) -> list[int]:
    """For every set of moving triangles, the number of pairs with `fixed` ones that pass through each other."""
    if not len(fixed) or not any(map(len, moving)):
        return [0] * len(moving)
    # The program keeps one side in memory: whichever is smaller. The moving side is nudged off the grid all the same.
    swap = len(moving) == 1 and len(moving[0]) > len(fixed)
    sets, others = ([fixed], moving[0]) if swap else (moving, fixed)
    return ship_check.ask({"check": "crossings", "sets": [len(m) for m in sets], "others": len(others), "nudge_others": swap}, [*sets, others])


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


def _shown(s: Sweep, stretches: list[tuple[float, float]], gone: Callable[[float], set[str]]) -> list[tuple[int, str, float, float]]:
    """(stretch, part, from, to) for every part that `gone` hides in some of a stretch, to the last bit of the moment."""
    out, seen = [], {}

    def hidden(t: float) -> set[str]:
        if t not in seen:
            seen[t] = gone(t)
        return seen[t]

    for i, (t0, t1) in enumerate(stretches):
        for name in sorted((hidden(t0) | hidden(t1)) & s.by_name.keys()):
            before, after = name in hidden(t0), name in hidden(t1)
            if before and after:
                out.append((i, name, t1, t0))
                continue
            a, b = t0, t1
            while a < (m := (a + b) / 2) < b:
                a, b = (m, b) if (name in hidden(m)) == before else (a, m)
            out.append((i, name, b, t1) if before else (i, name, t0, b))
    return out


def check_motion(s: Sweep, tracks: Tracks, stretches: list[tuple[float, float]] | None = None, gone: Callable[[float], set[str]] = lambda t: set()) -> list[str]:
    """Every part of the tree against every part that moves relative to it, both sides of the ship on their own.

    Every pair of convex solids is tested for shared volume, so faces on the same grid lines and solids inside
    one another count, and faces that only touch do not. Straight moves are exact along their whole path. A turn
    is cut into chords that leave its arc by at most 0.005 blocks, so contact shallower than twice that, or between
    solids thinner than that, can pass. Not compared: parts fixed to each other, and what `gone` hides, which must
    not come and go again within one stretch. All stretches in one call share the work between the threads.
    """
    if stretches is None:
        ends = corners(tracks)
        stretches = list(zip(ends, ends[1:]))
    stretches = [(float(a), float(b)) for a, b in stretches]
    used = {n.mesh: s.meshes[n.mesh].solids for n in s.nodes if n.mesh and not n.effect}
    hits = ship_check.ask({
        "check": "motion", "nodes": ship_check.nodes_sent(s.nodes), "tracks": {k: [(float(f), float(v)) for f, v in t] for k, t in tracks.items()}, "stretches": stretches, "shown": _shown(s, stretches, gone),
        "meshes": [(k, [(sum(1 for _ in run), *shape) for shape, run in groupby(solids, lambda f: f.shape[:2])]) for k, solids in used.items()],
    }, (f for solids in used.values() for f in solids))
    found: dict[tuple[str, str], list[float]] = {}
    for h in hits:
        found.setdefault((h["part"], h["into"]), []).append(h["at"])
    return [f"{a} cuts into {b} at frame {', '.join(f'{t:.4g}' for t in at[:4])}" for (a, b), at in found.items()]
