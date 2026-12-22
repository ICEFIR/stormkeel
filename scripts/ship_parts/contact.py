"""Where solids meet, measured exactly: distances between convex solids, what hangs together, and a pin in its eye.

Solids come as in `Matter`: arrays (N, faces, corners, 3), closed and convex. A box that stands along the axes is measured
by its sides, everything else corner to face and edge to edge.
"""
from __future__ import annotations

from collections.abc import Callable, Iterator
from functools import cache

import numpy as np

from ship_parts.clearance import Matter

NEAR = 1 / 32          # blocks: solids this near touch
CLEARANCE = 3 / 8      # most play of a pin in its eye, on any side
DEPTH = 1 / 8          # least length of a pin that the eye has to enclose
RAYS, SLICE = 720, 1 / 16
EPS, EXACT = 1e-5, 1e-6  # how far beside a corner to look, and how well a place between two corners is found
FUZZ = 1e-9
SWEPT = 1e-6           # how deep a swept circle may lie in the eye: what is lost in reckoning
BATCH = 1500


class Lumps:
    """Many convex solids, numbered through, with the box around each."""

    def __init__(self, matter: Matter) -> None:
        self.groups = [g for g in matter.groups.values() if len(g)]
        self.group = np.concatenate([np.full(len(g), n) for n, g in enumerate(self.groups)]) if self.groups else np.zeros(0, int)
        self.row = np.concatenate([np.arange(len(g)) for g in self.groups]) if self.groups else np.zeros(0, int)
        empty = np.zeros((0, 3))
        self.low = np.concatenate([g.min((1, 2)) for g in self.groups]) if self.groups else empty
        self.high = np.concatenate([g.max((1, 2)) for g in self.groups]) if self.groups else empty
        self.square = np.concatenate([_square(g) for g in self.groups]) if self.groups else np.zeros(0, bool)

    def __len__(self) -> int:
        return len(self.group)

    def box(self) -> tuple[np.ndarray, np.ndarray]:
        return self.low.min(0), self.high.max(0)

    def pairs(self, other: Lumps, reach: float) -> np.ndarray:
        """Numbers (i, j) of solids whose boxes come within reach of each other."""
        out = []
        for i in range(0, len(self), 256):
            apart = np.maximum(self.low[i:i + 256, None] - other.high, other.low - self.high[i:i + 256, None])
            near = np.argwhere((np.maximum(apart, 0) ** 2).sum(-1) <= reach ** 2 + FUZZ)
            out.append(near + (i, 0))
        return np.concatenate(out) if out else np.zeros((0, 2), int)

    def take(self, numbers: np.ndarray) -> list[np.ndarray]:
        return [self.groups[self.group[n]][self.row[n]] for n in numbers]


def _square(g: np.ndarray) -> np.ndarray:
    """Which solids are boxes along the axes: every corner lies on a corner of the box around them, and all eight are there."""
    low, high = g.min((1, 2), keepdims=True), g.max((1, 2), keepdims=True)
    on_low, on_high = abs(g - low) < FUZZ, abs(g - high) < FUZZ
    code = (on_high * (1, 2, 4)).sum(-1).reshape(len(g), -1)
    return (on_low | on_high).all((1, 2, 3)) & np.array([len(set(c)) == 8 for c in code.tolist()], bool)


def _planes(s: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    """Outward normals and offsets of faces (P, F, C, 3)."""
    middle = s.mean((1, 2))
    normal = np.cross(s, np.roll(s, -1, 2)).sum(2)
    length = np.linalg.norm(normal, axis=-1, keepdims=True)
    normal = np.where(length > FUZZ, normal / np.maximum(length, FUZZ), 0)
    out = (normal * (s.mean(2) - middle[:, None])).sum(-1)
    normal = np.where(out[..., None] < 0, -normal, normal)
    return normal, np.einsum("pfd,pfcd->pfc", normal, s).max(2)


def _clip(a: np.ndarray, b: np.ndarray, planes: tuple[np.ndarray, np.ndarray], more: float = 0.0) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """What the half-spaces of a solid leave of segments (P, E, 3) from a to b: begin and end from 0 to 1, and whether anything is left."""
    normal, offset = planes
    at = np.einsum("pfd,ped->pef", normal, a) - offset[:, None] - more
    way = np.einsum("pfd,ped->pef", normal, b - a)
    with np.errstate(divide="ignore", invalid="ignore"):
        t = -at / way
    begin = np.where(way < -FUZZ, t, -np.inf).max(-1).clip(0, None)
    end = np.where(way > FUZZ, t, np.inf).min(-1).clip(None, 1)
    return begin, end, (begin <= end + FUZZ) & ~((abs(way) <= FUZZ) & (at > FUZZ)).any(-1)


def _edges(s: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    p = len(s)
    return s.reshape(p, -1, 3), np.roll(s, -1, 2).reshape(p, -1, 3)


def _segments(a: np.ndarray, b: np.ndarray, c: np.ndarray, d: np.ndarray) -> np.ndarray:
    """Least distance between any segment a-b (P, E, 3) and any c-d (P, G, 3), by pair."""
    a, b, c, d = a[:, :, None], b[:, :, None], c[:, None], d[:, None]
    u, v, w = b - a, d - c, a - c
    uu, vv, uv, uw, vw = ((x * y).sum(-1) for x, y in ((u, u), (v, v), (u, v), (u, w), (v, w)))
    det = uu * vv - uv * uv
    s = np.where(det > FUZZ * uu * vv, (uv * vw - vv * uw) / np.where(det > 0, det, 1), 0).clip(0, 1)
    t = ((uv * s + vw) / np.where(vv > 0, vv, 1)).clip(0, 1)
    s = ((uv * t - uw) / np.where(uu > 0, uu, 1)).clip(0, 1)   # the best for this t, which is the best of all once more
    t = ((uv * s + vw) / np.where(vv > 0, vv, 1)).clip(0, 1)
    return np.linalg.norm(w + s[..., None] * u - t[..., None] * v, axis=-1).min((1, 2))


def _corners(s: np.ndarray, other: np.ndarray, planes: tuple[np.ndarray, np.ndarray]) -> np.ndarray:
    """Least distance from a corner of `s` to a face of `other` that it stands straight above; endless when it stands above none."""
    points, (normal, offset) = s.reshape(len(s), -1, 3), planes
    high = np.einsum("pfd,pvd->pvf", normal, points) - offset[:, None]
    foot = points[:, :, None] - high[..., None] * normal[:, None]
    sides = np.cross(np.roll(other, -1, 2) - other, normal[:, :, None])
    sign = np.sign(np.einsum("pfcd,pfcd->pf", sides, other - other.mean(2, keepdims=True)))   # outward, whichever way the face runs
    out = np.einsum("pfcd,pvfcd->pvfc", sides * sign[..., None, None], foot[:, :, :, None] - other[:, None])
    return np.where((out <= FUZZ).all(-1) & (high >= 0), high, np.inf).min((1, 2))


def _distances(s: np.ndarray, o: np.ndarray, reach: float) -> np.ndarray:
    """Distance between solids of one kind and solids of another, pair by pair; endless beyond `reach`."""
    out = np.full(len(s), np.inf)
    ps, po = _planes(s), _planes(o)
    gap = np.maximum(*((np.einsum("pfd,pvd->pfv", p[0], q.reshape(len(q), -1, 3)).min(-1) - p[1]).max(-1) for p, q in ((ps, o), (po, s))))
    near = np.flatnonzero(gap <= reach)
    if len(near):
        s, o, ps, po = s[near], o[near], tuple(x[near] for x in ps), tuple(x[near] for x in po)
        es, eo = _edges(s), _edges(o)
        inside = _clip(*es, po)[2].any(-1) | _clip(*eo, ps)[2].any(-1)
        found = np.minimum(np.minimum(_corners(s, o, po), _corners(o, s, ps)), _segments(*es, *eo))
        out[near] = np.where(inside, 0.0, found)
    return out


def distances(a: Lumps, b: Lumps, pairs: np.ndarray, reach: float = NEAR) -> np.ndarray:
    """Distance of each pair (i, j) of solids; beyond `reach` it may come back endless."""
    out = np.full(len(pairs), np.inf)
    i, j = pairs[:, 0], pairs[:, 1]
    both = a.square[i] & b.square[j]
    out[both] = np.linalg.norm(np.maximum(np.maximum(a.low[i] - b.high[j], b.low[j] - a.high[i]), 0)[both], axis=1)
    for g in range(len(a.groups)):
        for h in range(len(b.groups)):
            here = np.flatnonzero(~both & (a.group[i] == g) & (b.group[j] == h))
            for k in range(0, len(here), BATCH):
                part = here[k:k + BATCH]
                out[part] = _distances(a.groups[g][a.row[i[part]]], b.groups[h][b.row[j[part]]], reach)
    return out


def touching(a: Lumps, b: Lumps) -> np.ndarray:
    """Pairs of solids that touch."""
    pairs = a.pairs(b, NEAR)
    return pairs[distances(a, b, pairs) <= NEAR + FUZZ]


def touch(a: Lumps, b: Lumps) -> bool:
    pairs = a.pairs(b, NEAR)
    return any((distances(a, b, pairs[k:k + BATCH]) <= NEAR + FUZZ).any() for k in range(0, len(pairs), BATCH))


def lumps(matter: Matter) -> list[Matter]:
    """The pieces that a shape falls into: solids that touch are one."""
    all_ = Lumps(matter)
    root = np.arange(len(all_))

    def find(n: int) -> int:
        while root[n] != n:
            root[n] = n = root[root[n]]
        return n

    pairs = all_.pairs(all_, NEAR)
    pairs = pairs[pairs[:, 0] < pairs[:, 1]]
    square = all_.square[pairs].all(1)
    for part in _parts(pairs[square]), _parts(pairs[~square]):   # the quick ones first: they leave little for the others
        for some in part:
            roots = np.array([[find(i), find(j)] for i, j in some.tolist()]).reshape(-1, 2)
            open_ = some[roots[:, 0] != roots[:, 1]]
            for i, j in open_[distances(all_, all_, open_) <= NEAR + FUZZ].tolist() if len(open_) else ():
                root[find(i)] = find(j)
    names = np.array([find(n) for n in range(len(all_))])
    out = []
    for name in dict.fromkeys(names.tolist()):
        mine: dict[tuple[int, int], list[np.ndarray]] = {}
        for s in all_.take(np.flatnonzero(names == name)):
            mine.setdefault(s.shape[:2], []).append(s)
        out.append(Matter({k: np.stack(v) for k, v in mine.items()}))
    return out


def _parts(pairs: np.ndarray) -> Iterator[np.ndarray]:
    return (pairs[k:k + BATCH] for k in range(0, len(pairs), BATCH))


def places(a: Lumps, b: Lumps) -> np.ndarray:
    """Corners of the places where `a` meets `b`."""
    out = [np.zeros((0, 3))]
    for i, j in touching(a, b).tolist():
        s, o = a.take(np.array([i]))[0][None], b.take(np.array([j]))[0][None]
        for one, other in ((s, o), (o, s)):
            begin, end = _edges(one)
            t0, t1, left = _clip(begin, end, _planes(other), NEAR + FUZZ)
            for t in (t0, t1):
                out.append((begin + (end - begin) * t[..., None])[left])
    return np.concatenate(out)


def _slab(matter: Lumps, at: np.ndarray, axis: np.ndarray) -> list[tuple[np.ndarray, np.ndarray, np.ndarray]]:
    """Solids by kind, with how far along a line each begins and ends."""
    reach = [((g - at) @ axis).reshape(len(g), -1) for g in matter.groups]
    return [(g, r.min(1), r.max(1)) for g, r in zip(matter.groups, reach)]


def _rays(kinds: list[tuple[np.ndarray, np.ndarray, np.ndarray]], z: float, begin: np.ndarray, ways: np.ndarray, far: float) -> tuple[np.ndarray, np.ndarray]:
    """How far from `begin` rays first enter a solid, and how far they last leave one; endless where they meet none."""
    enter, leave = np.full(len(ways), np.inf), np.full(len(ways), -np.inf)
    for g, low, high in kinds:
        if len(g := g[(low <= z) & (z <= high)]):
            a = np.broadcast_to(begin, (len(g), len(ways), 3))
            t0, t1, hit = _clip(a, a + ways * far, _planes(g))
            enter, leave = np.minimum(enter, np.where(hit, t0 * far, np.inf).min(0)), np.maximum(leave, np.where(hit, t1 * far, -np.inf).max(0))
    return enter, leave


def _section(kinds: list[tuple[np.ndarray, np.ndarray, np.ndarray]], *heights: float) -> list[np.ndarray]:
    """Solids given flat, their third number along the line: the corners of what planes at one or more heights cut from each. With
    no corner between two heights, those of both span all that lies between as it is seen along the line."""
    out = []
    for g, low, high in kinds:
        for solid in g[(low <= max(heights)) & (high >= min(heights))]:
            a, b = solid.reshape(-1, 3), np.roll(solid, -1, 1).reshape(-1, 3)
            cut = []
            for z in heights:
                on = (np.minimum(a[:, 2], b[:, 2]) <= z) & (z <= np.maximum(a[:, 2], b[:, 2])) & (abs(b[:, 2] - a[:, 2]) > FUZZ)
                cut.append(a[on, :2] + (b[on, :2] - a[on, :2]) * ((z - a[on, 2]) / (b[on, 2] - a[on, 2]))[:, None])
            if len(points := np.unique(np.concatenate(cut).round(12), axis=0)):
                out.append(points)
    return out


def _off(spots: np.ndarray, shapes: list[np.ndarray]) -> np.ndarray:
    """How far points of a plane lie from the nearest of some convex shapes, each given by its corners in any order."""
    least = np.full(len(spots), np.inf)
    for points in shapes:
        a, b = (points[n] for n in np.triu_indices(len(points)))   # its sides are among these lines, and none of them leaves it
        way, to = b - a, spots[:, None] - a
        t = ((to * way).sum(-1) / np.maximum((way * way).sum(-1), FUZZ ** 2)).clip(0, 1)
        far = np.linalg.norm(to - t[..., None] * way, axis=-1).min(1)
        round_ = np.sort(np.arctan2(*(points - spots[:, None]).transpose(2, 0, 1)[::-1]), axis=1)
        inside = np.diff(round_, axis=1, append=round_[:, :1] + 2 * np.pi).max(1) < np.pi
        least = np.minimum(least, np.where(inside, 0, far))
    return least


def through(pin: Matter, eye: Matter, at: np.ndarray, axis: np.ndarray, turns: bool = False) -> np.ndarray:
    """Where a pin about the line through `at` along `axis` goes through an eye that closes round it: both ends of each such stretch
    of the line, as they are drawn, or nothing.

    The pin fits where, in every direction from the line, it ends and then the eye begins, no more than `CLEARANCE` behind it. A pin
    that fills the eye from face to face has to fit over `DEPTH`. One that ends inside, as a barrel does in its sleeve, has to come
    out at the other face and to fit over its own width. What lies in the eye and comes out nowhere is not held. A gap in the eye
    that is narrower than one of `RAYS` directions is not seen.

    A pin that `turns` about the line is as thick as the circle its farthest corner sweeps. If that circle cuts the eye anywhere
    along the way on which the eye closes round it, nothing fits. Its play is how far it can shift before it meets the eye: a circle
    moved by `CLEARANCE`, whichever way, has to be stopped. Both are measured on the corners of the solids, and a doubt refuses:
    a tapered pin with hardly any room is taken at its thickest, over 1/16 block at a time."""
    if not len(eye):
        return np.zeros((0, 2, 3))
    axis = np.asarray(axis, float) / np.linalg.norm(axis)
    p, e = Lumps(pin), Lumps(eye)
    side = np.cross(axis, np.eye(3)[np.argmin(abs(axis))])
    side /= np.linalg.norm(side)
    turn = np.arange(RAYS) * 2 * np.pi / RAYS
    ways = np.cos(turn)[:, None] * side + np.sin(turn)[:, None] * np.cross(axis, side)
    pins, eyes = _slab(p, at, axis), _slab(e, at, axis)
    widest = lambda kinds: float(max(np.linalg.norm(np.cross(g - at, axis), axis=-1).max() for g, *_ in kinds))
    far = widest(eyes) + NEAR if turns else widest(pins) + CLEARANCE + NEAR   # what turns can hit an eye that is far too wide to hold it
    across = np.array([side, np.cross(axis, side), axis])
    flat_pin, flat_eye = ([((g - at) @ across.T, low, high) for g, low, high in kinds] for kinds in (pins, eyes))
    shifted = CLEARANCE * np.column_stack([np.cos(turn), np.sin(turn)])
    swept = lambda *heights: max((float(np.linalg.norm(points, axis=1).max()) for points in _section(flat_pin, *heights)), default=0.0)
    foot, head = min(k[1].min() for k in pins), max(k[2].max() for k in pins)

    @cache
    def look(z: float) -> tuple[bool, bool, float]:
        """In one place: whether the eye closes round the line, whether the pin is there, and its least half width if it fits."""
        begin = at + axis * z
        if not np.isfinite(_rays(eyes, z, begin, ways[::90], far)[0]).all() or not np.isfinite(wall := _rays(eyes, z, begin, ways, far)[0]).all():
            return False, False, 0.0
        leave = _rays(pins, z, begin, ways, far)[1]
        there = bool(np.isfinite(leave).all())
        if turns and there:   # between two of the shifted places the wall can be farther off by half the way from one to the next
            stopped = _off(shifted, _section(flat_eye, z)).max() <= swept(z) - CLEARANCE * np.pi / RAYS
            return True, True, float(leave.min()) if stopped else 0.0
        return True, there, float(leave.min()) if there and ((wall >= leave - NEAR) & (wall - leave <= CLEARANCE + FUZZ)).all() else 0.0

    # Nothing new begins or ends but at a corner; between two corners a slanted face may still pass a limit, and that place is searched.
    corners = np.unique(np.concatenate([((g - at) @ axis).ravel() for g, *_ in (*pins, *eyes)]).round(9))
    corners = [foot, *corners[(corners > foot + 2 * EPS) & (corners < head - 2 * EPS)].tolist(), head]
    spots = [foot - EPS]
    for a, b in zip(corners, corners[1:]):
        spots += [a + EPS, *np.arange(a + SLICE, b - EPS, SLICE).tolist(), b - EPS] if b - a > 2 * EPS else []
    spots.append(head + EPS)
    closed, there, fits = ((lambda z, k=k: bool(look(z)[k])) for k in range(3))

    def stretches(what: Callable[[float], bool]) -> list[tuple[float, float]]:
        """Where something holds, from place to place. One that still holds beyond an end of the pin has no end."""
        out, begin = [], -np.inf if what(spots[0]) else None
        for a, b in zip(spots, spots[1:]):
            if what(a) != what(b):
                corner = next((c for c in corners if a < c < b), None)
                while corner is None and b - a > EXACT:
                    middle = (a + b) / 2
                    a, b = (middle, b) if what(middle) == what(a) else (a, middle)
                place = (a + b) / 2 if corner is None else corner
                if begin is None:
                    begin = place
                else:
                    out, begin = [*out, (begin, place)], None
        return out + ([(begin, np.inf)] if begin is not None else [])

    if turns:
        for a, b in zip(spots[1:], spots[2:-1]):
            if b - a > 3 * EPS and (closed(a) or closed(b)) and _off(np.zeros((1, 2)), _section(flat_eye, a, b))[0] < swept(a, b) - SWEPT:
                return np.zeros((0, 2, 3))
    out = []
    for a, b in stretches(closed):
        for c, d in stretches(fits):
            if a <= c and d <= b:
                here = [(u, v) for u, v in stretches(there) if u <= c and d <= v]
                filled = any(u <= a and b <= v for u, v in here)
                comes_out = any(u <= a and foot < a - EXACT or b <= v and head > b + EXACT for u, v in here)
                width = 2 * min(look(z)[2] for z in spots if c < z < d)
                if d - c >= (DEPTH if filled else width if comes_out else np.inf) - 2 * EXACT:
                    out.append((at + axis * c, at + axis * d))
    return np.array(out).reshape(-1, 2, 3)
