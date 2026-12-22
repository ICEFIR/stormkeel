"""Grow a rock crag with a dwarven town on it from a small plan: a skyline, stepped ledges and a seed.

The plan is data; the same plan always gives the same blocks. Rock is a one-block shell, because
the inside is never seen and every block of a flying crag has weight.
"""
from __future__ import annotations

from dataclasses import dataclass

import numpy as np

from ship_parts import dwarven_buildings as kit
from ship_parts.block_grid import AIR, Blocks
from ship_parts.dwarven_kit import Range, noise


@dataclass(frozen=True)
class Ledge:
    """Level ground at height z over a rectangle. The next ledge up stands inside this one."""

    z: int
    x: Range
    y: Range


@dataclass(frozen=True)
class CragPlan:
    skyline: tuple[tuple[int, int], ...]  # (x, height) points, the silhouette seen from the front
    ledges: tuple[Ledge, ...]             # lowest first; the last one carries the bare peak
    seed: int = 1
    batter: int = 2                       # how far a cliff leans out at its foot
    houses: tuple[float, ...] = (0.75,) * 4  # share of the free ledge that gets a house: front, right, back, left
    upper: float = 1.0                    # that share again on every ledge above the first
    roofs: tuple[str, ...] = ("",)        # house roofs to pick from; empty leaves it to the house
    edges: float = 1.0                    # share of a ledge's edge that is walled; the rest stays raw rock
    arcades: float = 0.15                 # share of the free ledge that gets a gallery
    towers: tuple[tuple[int, int], ...] = ()  # (ledge, corner); corners count from front left, to the right


class Crag:
    def __init__(self, plan: CragPlan) -> None:
        self.plan = plan
        self.x0, self.y0 = plan.ledges[0].x[0] - plan.batter, plan.ledges[0].y[0] - plan.batter
        self.height = self._heights()
        self.town = Blocks()
        self.counts: dict[str, int] = {}
        self._settle()
        self.rock = self._rock()
        self.blocks = Blocks()
        self.blocks.place(self.rock)
        self.blocks.place(self.town, over=True)

    def _settle(self) -> None:
        for i in range(len(self.plan.ledges) - 1):
            self._towers(i)
            for side in range(4):
                self._street(i, side)

    # --- Rock ---------------------------------------------------------------------------------------

    def _heights(self) -> np.ndarray:
        p, base = self.plan, self.plan.ledges[0]
        nx, ny = (hi - lo + 2 * p.batter for lo, hi in (base.x, base.y))
        h = np.zeros((nx, ny), int)
        xs, zs = zip(*p.skyline)
        top = p.ledges[-1]
        for i in range(nx):
            for j in range(ny):
                x, y = i + self.x0, j + self.y0
                rough = noise(x // 3, y // 3, p.seed)
                best = 0
                for n, l in enumerate(p.ledges):
                    out = max(l.x[0] - x, x - l.x[1] + 1, l.y[0] - y, y - l.y[1] + 1)
                    if out <= 0:
                        best = l.z
                    elif out <= p.batter:  # broken steps down the cliff face
                        drop = l.z - (p.ledges[n - 1].z if n else 0)
                        best = max(best, l.z - round(drop * (0.25 + 0.5 * noise(x // 2, y // 2, n, p.seed)) * out / p.batter + rough))
                sky = float(np.interp(x, xs, zs))
                if best >= top.z:  # the peak: blocky spires, tallest along the middle
                    mid = abs(y - (top.y[0] + top.y[1] - 1) / 2) / max(1, (top.y[1] - top.y[0]) / 2)
                    best = max(top.z, round(top.z + (sky - top.z) * (1 - 0.8 * mid) * (0.5 + 0.5 * rough)))
                h[i, j] = min(best, round(sky))
        return h

    def ground(self, x: int, y: int) -> int:
        i, j = x - self.x0, y - self.y0
        return int(self.height[i, j]) if 0 <= i < self.height.shape[0] and 0 <= j < self.height.shape[1] else 0

    def floor(self, x: int, y: int) -> int:
        """Height where the rock starts."""
        return 0

    def _rock(self) -> Blocks:
        g, seed = Blocks(), self.plan.seed
        for i in range(self.height.shape[0]):
            for j in range(self.height.shape[1]):
                x, y = i + self.x0, j + self.y0
                h = self.ground(x, y)
                low = min(self.ground(x + a, y + b) for a, b in ((1, 0), (-1, 0), (0, 1), (0, -1)))
                for z in range(max(self.floor(x, y), min(low, h) - 1), h):
                    n = noise((x + z // 4) // 3, (y + z // 5) // 3, z // 4, seed)
                    kind = "rock_dk" if n < 0.24 else "rock_lt" if n > 0.80 or (z == h - 1 and n > 0.62) else "rock"
                    g.put(x, y, z, kind)
        for (x, y, z), b in self.town.cells.items():  # stairs and rooms cut into the rock get rock behind them
            if b is AIR:
                for c in ((x + 1, y, z), (x - 1, y, z), (x, y + 1, z), (x, y - 1, z), (x, y, z - 1), (x, y, z + 1)):
                    if self.floor(c[0], c[1]) <= c[2] < self.ground(c[0], c[1]) and c not in self.town.cells and c not in g.cells:
                        g.put(*c, "rock_dk")
        return g

    # --- Town ---------------------------------------------------------------------------------------

    def _frame(self, i: int, side: int) -> tuple[int, int, int, int]:
        """Length of a ledge side, its depth, and the depth of the ledges round its left and right corner."""
        a, b = self.plan.ledges[i], self.plan.ledges[i + 1]
        gap = (b.y[0] - a.y[0], a.x[1] - b.x[1], a.y[1] - b.y[1], b.x[0] - a.x[0])
        length = (a.x[1] - a.x[0], a.y[1] - a.y[0])[side % 2]
        return length, gap[side], gap[side - 1], gap[(side + 1) % 4]

    def _rise(self, i: int, side: int) -> int:
        """Height of the cliff behind a ledge."""
        return self.plan.ledges[i + 1].z - self.plan.ledges[i].z

    def _drop(self, i: int) -> int:
        """Height of the cliff below a ledge."""
        return self.plan.ledges[i].z - (self.plan.ledges[i - 1].z if i else 0)

    def _share(self, i: int, side: int) -> float:
        return self.plan.houses[side] * (self.plan.upper if i else 1.0)

    def _roof(self, k: int) -> str:
        return ""

    def _peak(self, i: int) -> int:
        """How far the cliff runs on above the ledge behind it; the last one goes on into the peak."""
        return 10 if i == len(self.plan.ledges) - 2 else 0

    def _climbs(self, i: int, side: int) -> bool:
        """Whether a stair leads up from here."""
        return side == (i + self.plan.seed) % 2

    def _at(self, i: int, side: int, u: int, v: int) -> tuple[int, int]:
        """Corner point u along a ledge side and v in from its edge."""
        l = self.plan.ledges[i]
        return ((l.x[0] + u, l.y[0] + v), (l.x[1] - v, l.y[0] + u), (l.x[1] - u, l.y[1] - v), (l.x[0] + v, l.y[1] - u))[side]

    def _cell(self, i: int, side: int, u: int, v: int) -> tuple[int, int]:
        x, y = self._at(i, side, u, v)
        return ((x, y), (x - 1, y), (x - 1, y - 1), (x, y - 1))[side]

    def _build(self, name: str, module: Blocks, i: int, side: int, u: int, v: int, z: int = 0, footing: bool = False) -> None:
        x, y = self._at(i, side, u, v)
        at = (x, y, self.plan.ledges[i].z + z)
        placed = Blocks()
        placed.place(module, at, side)
        if footing:  # walls reach down to the rock wherever the ledge has crumbled away
            foot: dict[tuple[int, int], int] = {}
            for (cx, cy, cz), b in placed.cells.items():
                if b.shape == "cube":
                    foot[cx, cy] = min(cz, foot.get((cx, cy), cz))
            for (cx, cy), cz in foot.items():
                if cz < at[2] + 1:
                    for k in range(max(cz - 12, self.ground(cx, cy)), cz):
                        placed.put(cx, cy, k, "brick")
        self.town.place(placed, over=True)
        self.counts[name] = self.counts.get(name, 0) + 1

    def _towers(self, i: int) -> None:
        for ledge, corner in self.plan.towers:
            if ledge == i:
                length, depth, left, _ = self._frame(i, corner)
                w = min(7, depth - 1, left - 1)
                w -= 1 - w % 2
                self._build("watchtower", kit.watchtower(self.plan.seed + corner, w, 12 + 2 * (corner % 2)), i, corner, 1, 1, footing=True)

    def _street(self, i: int, side: int) -> None:
        """Fill one side of a ledge: a parapet along the edge, then stairs, houses and lamps behind it."""
        p = self.plan
        length, depth, left, right = self._frame(i, side)
        salt = p.seed * 131 + i * 17 + side * 5
        rise, drop = self._rise(i, side), self._drop(i)
        start = left if (i, side) in p.towers else 0
        end = length - (right if (i, (side + 1) % 4) in p.towers else 0)
        if depth < 3:
            return
        self._edge(i, side, start, end, drop, salt)
        share = self._share(i, side)
        u, end = left + 1, length - right
        if depth >= 5 and self._climbs(i, side) and end - u > rise + 9:
            flight = Blocks()
            for s in range(rise):
                flight.fill((s, s + 1), (-2, 0), (s, min(rise + 1, s + 5)), "air")
            flight.place(kit.stairs(salt, rise))
            self._build("stairs", flight, i, side, end - rise, depth, footing=True)
            self._cliff(i, side, end - rise, end, rise, salt)
            end -= rise + 2
        k = 0
        while u < end:
            k += 1
            n = noise(salt, k)
            w = 5 + 2 * int(3 * noise(salt, k, 1))
            deep = min(depth - 2, 7)
            if n < share and deep >= 4 and u + w <= end:
                floors = 2 if rise > 9 and noise(salt, k, 2) < 0.45 else 1
                self._build("house", kit.house(salt + k, w, deep, floors, p.roofs[int(noise(salt, k, 4) * len(p.roofs))]), i, side, u, depth - deep, footing=True)
                self._cliff(i, side, u, u + w, rise, salt + k, 4 * floors + deep // 2 + 4)
                u += w + 1 + int(2 * noise(salt, k, 3))
            elif n < share + p.arcades and u + 7 <= end and rise >= 7:
                bays = min(3, (end - u - 1) // 3)
                self._build("arcade", kit.arcade(salt + k, bays, 6), i, side, u, depth - p.batter, footing=True)
                self._cliff(i, side, u, u + 3 * bays + 1, rise, salt + k, 9)
                u += 3 * bays + 2
            else:
                self._build("lamp", kit.lamp_post(), i, side, u + 1, max(1, depth - p.batter - 2))
                self._cliff(i, side, u, u + 4, rise, salt + k)
                u += 4

    def _edge(self, i: int, side: int, start: int, end: int, drop: int, salt: int) -> None:
        u, k = start, 0
        while end - u >= 5:
            k += 1
            n = noise(salt, k, 9)
            size = min(end - u, 9 + 4 * int(2 * noise(salt, k, 10)))
            size -= 1 - size % 2
            if noise(salt, k, 12) > self.plan.edges:
                pass  # raw rock
            elif n < 0.5 and drop >= 4:
                h = min(drop, 5 + int(4 * noise(salt, k, 11)))
                self._build("terrace", kit.terrace(salt + k, size, h, 2), i, side, u, 0, -h, footing=True)
            elif n < 0.85:
                self._build("battlement", kit.battlement(salt + k, size), i, side, u, 1)
                if drop >= 8:
                    self._build("buttress", kit.buttress(salt, min(drop, 10), 3), i, side, u + size // 2, 0, -min(drop, 10), footing=True)
            u += size + 1

    def _cliff(self, i: int, side: int, u0: int, u1: int, rise: int, salt: int, clear: int = 3) -> None:
        """Windows cut into the bare cliff between u0 and u1, above whatever stands at its foot."""
        z0 = self.plan.ledges[i].z
        rise += self._peak(i)
        for z in range(clear, rise - 3, 4):
            u = u0 + 1 + int((u1 - u0 - 2) * noise(salt, z, 21))
            for v in range(self._frame(i, side)[1] + 3):
                if self.ground(*self._cell(i, side, u, v)) > z0 + z + 1:
                    self._build("cliff window", kit.cliff_window(salt + z, self._roof(salt + z)), i, side, u, v, z)
                    break


def demo_plan(seed: int = 7) -> CragPlan:
    """Generic 40-block corner of a hill town, used for tests and the review still."""
    return CragPlan(
        skyline=((-3, 14), (2, 22), (8, 34), (15, 47), (20, 43), (25, 52), (30, 40), (37, 26), (43, 14)),
        ledges=(Ledge(9, (0, 40), (0, 38)), Ledge(20, (8, 33), (9, 32)), Ledge(31, (14, 28), (16, 28))),
        seed=seed, towers=((0, 0), (0, 1), (1, 1)),
    )
