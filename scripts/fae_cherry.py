"""The fae cherry in two colourings: a slim bent trunk placed by parts, crown shelves with blossoms, and the sapling that grows into one of several trees.

`TREES` holds the grown shapes as small drawings, one storey after the other; `data/neutron/fae_cherry.json` carries them to the mod. A shelf knows its
neighbours: faces between shelves are left out, strands of blossoms hang only where nothing is below, and sprigs stand only on open edges.
Greens, writing and checking come from `fae_flora`. `assets-src/fae_cherry.json` records what this script owns. Standard library only.
"""
from __future__ import annotations

import math
from pathlib import Path
from typing import NamedTuple

import fae_flora
from fae_flora import NORTH, NS, Box, Json, Part, Pixel, Sheet, _ink, model, turned

RECORD = Path("assets-src/fae_cherry.json")
Pos = tuple[int, int, int]


class Kind(NamedTuple):
    """One colouring; every block of it takes the name."""

    id: str
    title: str
    green: bool          # leaves show between the blossoms, or petals do
    buds: int            # light of the hanging buds; 0 for none


KINDS = (Kind("cerisel", "Cerisel", False, 0), Kind("lunarel", "Lunarel", True, 4))

fae_flora.RAMPS |= {
    "bark_cerisel": ("7A5335", "986B45", "B48659", "CB9F6D", "E0BB8A"), "bark_lunarel": ("20202C", "2E2F40", "404257", "575A72", "7C819B"),
    "bloom_cerisel": ("D2577F", "E27F9E", "F7A9BC", "FCC6D2", "FFE4E9"), "bloom_lunarel": ("9FA9D8", "C9D0EC", "E3E8F8", "F5F7FD", "FFFFFF"),
    "deep_cerisel": ("A84768", "C4607F", "DB7C98", "EA97AE", "F4B3C4"),
}

# --- Pictures ------------------------------------------------------------------------------------------

FINE = 32   # pixels a block, twice the game's: a petal needs a pale rim, a deep throat and a heart
PETAL = {   # from the dark gap between two petals to the pale rim, seven steps
    "cerisel": ("A93A63", "C75480", "DD759A", "EC95B0", "F6B2C5", "FCCFDA", "FFE9ED"),
    "lunarel": ("8C97C9", "ABB5DD", "C6CEEB", "DADFF4", "EAEDF9", "F6F7FD", "FFFFFF"),
}
GLOW = ("E4F1FF", "FFFFFF")   # of the buds at night
HEART = ("C9772B", "F0A83C", "FFD76E")
LEAF = ("17452C", "236B36", "35913A", "5CB045", "93CF58")
Fine = list[list[Pixel]]


def _hex(h: str) -> tuple[int, int, int, int]:
    return int(h[:2], 16), int(h[2:4], 16), int(h[4:], 16), 255


class Dice:
    """Small numbers that are the same on every machine."""

    def __init__(self, seed: int) -> None:
        self.n = seed * 7919 + 17

    def roll(self, low: float, high: float) -> float:
        self.n = (self.n * 1103515245 + 12345) % 2147483648
        return low + (high - low) * ((self.n >> 8) % 4096) / 4095


def _clear() -> Fine:
    return [[None] * FINE for _ in range(FINE)]


def flower(g: Fine, kind: str, cx: float, cy: float, size: float, turn: float, light: float = 0, wrap: bool = False) -> None:
    """Five round petals with a notch between them: pale at the rim, deep at the throat, lit from the upper left, with a golden heart."""
    reach = math.ceil(size) + 1
    for y in range(math.floor(cy) - reach, math.floor(cy) + reach + 1):
        for x in range(math.floor(cx) - reach, math.floor(cx) + reach + 1):
            if not wrap and not (0 <= x < FINE and 0 <= y < FINE):
                continue
            a, b = x + 0.5 - cx, y + 0.5 - cy
            far, way = math.hypot(a, b), math.atan2(b, a) - turn
            lobe = abs(math.cos(2.5 * way))          # 1 in the middle of a petal, 0 between two
            rim = size * (0.60 + 0.40 * lobe ** 0.6)
            if far > rim:
                continue
            if far < size * 0.17:
                color = _hex(HEART[1])
            elif far < size * 0.30:
                color = _hex(HEART[2 if (x + y) % 2 else 0]) if size > 4.5 else _hex(HEART[2])
            else:
                step = 2.0 + 3.6 * (far / rim) ** 1.3 - 1.7 * (lobe < 0.32) - 0.9 * (a + b) / size + light
                color = _hex(PETAL[kind][max(0, min(6, round(step)))])
            g[y % FINE][x % FINE] = color


def bud(g: Fine, kind: str, x: int, y: int) -> None:
    for a, b, step in ((0, 0, 3), (1, 0, 4), (0, 1, 2), (1, 1, 3), (0, 2, 1), (1, 2, 2)):
        if 0 <= x + a < FINE and 0 <= y + b < FINE:
            g[y + b][x + a] = _hex(PETAL[kind][step])


def leaf(g: Fine, cx: float, cy: float, long: float, turn: float, light: int = 0, wrap: bool = False) -> None:
    """A pointed leaf with a pale rib, lit on its upper half."""
    reach = math.ceil(long) + 1
    for y in range(math.floor(cy) - reach, math.floor(cy) + reach + 1):
        for x in range(math.floor(cx) - reach, math.floor(cx) + reach + 1):
            if not wrap and not (0 <= x < FINE and 0 <= y < FINE):
                continue
            a, b = x + 0.5 - cx, y + 0.5 - cy
            along, off = a * math.cos(turn) + b * math.sin(turn), -a * math.sin(turn) + b * math.cos(turn)
            half = long * 0.36 * max(0.0, 1 - (along / long) ** 2)
            if abs(along) <= long and abs(off) <= half:
                step = 2 + light + (abs(off) < 0.5) - (off * math.cos(turn) > 0.6) + (along > long * 0.55)
                g[y % FINE][x % FINE] = _hex(LEAF[max(0, min(4, step))])


def _shaded(picture: Fine, r: float, gr: float, b: float) -> Fine:
    return [[c and (min(255, round(c[0] * r)), min(255, round(c[1] * gr)), min(255, round(c[2] * b)), c[3]) for c in row] for row in picture]


def _under(picture: Fine, green: bool) -> Fine:
    """The shadow of a shelf above: deep at the upper edge, gone in the lower third."""
    out: Fine = []
    for y, row in enumerate(picture):
        dark = max(0.0, 1 - y / 21)
        out += _shaded([row], 1 - 0.36 * dark, 1 - 0.32 * dark, 1 - 0.22 * dark) if green else _shaded([row], 1 - 0.26 * dark, 1 - 0.42 * dark, 1 - 0.28 * dark)
    return out


def core(k: Kind, seed: int) -> Fine:
    """The dark inside: leaves and petals in the shade, with holes. It goes on across every edge."""
    g, dice = _clear(), Dice(40 + seed)
    for n in range(84):
        x, y = dice.roll(0, FINE), dice.roll(0, FINE)
        if n % 3 or k.green:
            leaf(g, x, y, dice.roll(3.5, 5.5), dice.roll(0, 6.28), -2 + (n > 66), True)
        else:
            flower(g, k.id, x, y, dice.roll(3, 4.6), dice.roll(0, 6.28), -3, True)
    return _shaded(g, *((0.70, 0.80, 0.82) if k.green else (0.72, 0.62, 0.72)))


# Blossoms that lie across the left and right edge are the same in all pictures of a side, so that any two fit together.
ACROSS = ((0, 10, 6.0, 0.4), (0, 21, 4.4, 1.7), (32, 25.5, 3.2, 0.2))
RIM = 3.5   # clear pixels above and below the blossoms of a shelf: two that lie on each other keep a dark line between them


def cluster(k: Kind, seed: int, joined: bool, light: float = 0, many: int = 9, rim: float = RIM) -> Fine:
    """Blossoms in two sizes with leaves behind them and air between; none is cut above or below. `joined` ones go on to the left and right."""
    g, dice, placed = _clear(), Dice(seed), []
    for _ in range(11):
        leaf(g, dice.roll(6.5, 25.5), dice.roll(6, 26), dice.roll(3.2, 5), dice.roll(0, 6.28), round(light))
    if joined:
        placed = [(x, y, r) for x, y, r, _ in ACROSS] + [(x - 32 if x else 32, y, r) for x, y, r, _ in ACROSS]
    _strew(g, k, dice, placed, many + len(placed), light, rim)
    if joined:
        for x, y, r, turn in ACROSS:
            flower(g, k.id, x % 32, y, r, turn, light)
            flower(g, k.id, x % 32 + 32, y, r, turn, light)
    return g


def _strew(g: Fine, k: Kind, dice: Dice, placed: list[tuple[float, float, float]], many: int, light: float, rim: float) -> None:
    """Blossoms beside those already placed, two thirds of them large; the large ones lie in front."""
    given = len(placed)
    for _ in range(400):
        large = len(placed) - given < (many - given) * 0.6
        r = dice.roll(5.4, 6.8) if large else dice.roll(3.2, 4.2)
        x, y = dice.roll(r + 1, FINE - r - 1), dice.roll(r + rim, FINE - r - rim)
        if len(placed) < many and all(math.hypot(x - a, y - b) > (r + c) * 0.86 for a, b, c in placed):
            placed.append((x, y, r))
    for x, y, r in sorted(placed[given:], key=lambda p: p[2]):
        flower(g, k.id, x, y, r, dice.roll(0, 1.26), light - (dice.roll(0, 1) < 0.4))   # some lie deeper in the shade


def foliage(seed: int, rim: float = RIM) -> Fine:
    """Leaves only, dark ones behind and fresh ones in front; those across the left and right edge are the same in all pictures."""
    g, dice, edge = _clear(), Dice(200 + seed), Dice(199)
    for n in range(54):
        same = n % 4 == 3
        d = edge if same else dice
        x = d.roll(-3, 3) if same else d.roll(6.5, 25.5)
        long, turn = d.roll(3.4, 5), d.roll(0, 6.28)
        leaf(g, x % 32, d.roll(long + rim - 1, FINE - long - rim + 1), long, turn, -2 + n // 18, True)
    return g


def scattered(k: Kind, seed: int, many: int, light: float = 0) -> Fine:
    """Single blossoms and nothing else, so that they alone can glow."""
    g = _clear()
    _strew(g, k, Dice(seed), [], many, light, RIM - 1)
    return g


def strands(k: Kind, seed: int) -> Fine:
    """Two sprigs that hang down, one long and one short: thin stalks with a few leaves and blossoms that grow smaller to a bud at the tip."""
    g, dice = _clear(), Dice(90 + seed)
    for n, x in enumerate((9, 23)):
        long = (24, 13)[(n + seed) % 2]
        at = [x + 1.6 * math.sin(y * 0.33 + n * 2 + seed) for y in range(FINE)]
        for y in range(long - 1):
            g[y][max(0, min(31, round(at[y])))] = _hex(LEAF[1])
        for m, y in enumerate(range(3 + n, long - 3, 7) if not k.green else ()):
            leaf(g, at[y] + (2.6 if m % 2 else -2.6), y, 2.8, (0.7 if m % 2 else 2.4), (m > 1))
        for m, y in enumerate(range(5, long - 4, 7)):
            size = 5.4 - 2.4 * y / long
            flower(g, k.id, max(size, min(FINE - size, at[y] + (-1.4 if m % 2 else 1.4))), y, size, dice.roll(0, 1.26), 0)
        bud(g, k.id, max(0, min(30, round(at[long - 2]))), long - 2)
    return g


def closed(k: Kind) -> Fine:
    """The dark inside without holes, for the underside: seen from a flat angle, holes would break it up into streaks."""
    deep = _shaded([[_hex(LEAF[0])]], 0.6, 0.7, 0.7)[0][0]
    return [[c or deep for c in row] for row in core(k, 0)]


def tuft(k: Kind, seed: int, bloom: bool = True) -> Fine:
    """Fresh leaves and one or two blossoms that stand on top; the lower half of the picture."""
    g, dice = _clear(), Dice(130 + seed)
    for n in range(9):
        x = dice.roll(6, 26)
        leaf(g, x, dice.roll(22, 28), dice.roll(2.6, 4), dice.roll(-2.6, -0.5), n % 2 + bloom)
    if bloom:
        flower(g, k.id, dice.roll(8, 24), 26, dice.roll(3.4, 4.8), dice.roll(0, 1.26), 1)
    return g


def bark(k: Kind) -> Fine:
    """Long upright ridges that wander, in two tones with a few fine cracks."""
    g = _clear()
    for y in range(FINE):
        for x in range(FINE):
            ridge = math.sin((x + 1.3 * math.sin(y * 0.2)) * math.pi / 4) + 0.5 * math.sin(x * math.pi / 8 + 1 + 0.7 * math.sin(y * math.pi / 16))
            step = 2 + (ridge > 0.35) + (ridge > 1.05) - (ridge < -0.75) - (ridge < -1.2)
            g[y][x] = _ink(f"bark_{k.id}", step - (step > 1 and (x * 13 + y * 7) % 41 == 0))
    return g


def strewn(k: Kind, dense: int) -> Fine:
    """Petals on the ground, seen from above: a few, many, or a carpet with whole blossoms and leaves in it. They go on across every edge."""
    g, dice = _clear(), Dice(150)
    for n in range((10, 36, 120)[dense]):
        x, y, turn, tone = dice.roll(0, FINE), dice.roll(0, FINE), dice.roll(0, 6.28), 2 + int(dice.roll(0, 4.9))
        for b in range(-2, 3):
            for a in range(-2, 3):
                along, off = a * math.cos(turn) + b * math.sin(turn), -a * math.sin(turn) + b * math.cos(turn)
                if (along / 2.1) ** 2 + (off / 1.4) ** 2 <= 1:
                    g[int(y + b) % FINE][int(x + a) % FINE] = _hex(PETAL[k.id][max(0, min(6, tone - (along > 0.9)))])
    for n in range((0, 3, 9)[dense]):
        leaf(g, dice.roll(0, FINE), dice.roll(0, FINE), 2.8, dice.roll(0, 6.28), n % 2, True)
    for n in range((1, 4, 11)[dense]):
        flower(g, k.id, dice.roll(0, FINE), dice.roll(0, FINE), dice.roll(3.2, 4.8), dice.roll(0, 1.26), 0.3, True)
    return g


def falling(k: Kind, n: int) -> Fine:
    """One petal in the air, 16 by 16 pixels, seen from another side in each picture."""
    out: Fine = [[None] * 16 for _ in range(16)]
    wide, turn = (2.0, 1.2, 1.7)[n], (0.5, 1.4, 2.5)[n]
    for y in range(16):
        for x in range(16):
            a, b = (x - 7.5) / 2, (y - 7.5) / 2
            along, off = a * math.cos(turn) + b * math.sin(turn), -a * math.sin(turn) + b * math.cos(turn)
            if (along / 3.4) ** 2 + (off / wide) ** 2 <= 1 and not (along > 2.6 and abs(off) < 0.5):
                out[y][x] = _hex(PETAL[k.id][max(2, min(6, 4 + (along > 1) - (along < -1.6) - (off > 0.8)))])
    return out


def spray(k: Kind, tip: bool) -> Fine:
    """The blossoms of a hanging branch, left and right of its wood in turn; towards the tip they come together and grow smaller."""
    g, dice = _clear(), Dice(170 + tip)
    for n, y in enumerate((5, 8, 12, 16, 20, 23, 26.5) if not tip else (5, 8, 12, 16, 20, 25)):
        size = dice.roll(4.2, 5.4) if not tip else 5.4 - 0.09 * y
        out = dice.roll(4, 8) if not tip else max(0.8, 7.5 - 0.27 * y)
        flower(g, k.id, 16 + (out if n % 2 else -out), max(size, min(FINE - size, y)), size, dice.roll(0, 1.26), 0.4 - (n % 3 == 0))
    return g


def sprigs(tip: bool) -> Fine:
    """The leaves of a hanging branch, pointing outwards and down."""
    g, dice = _clear(), Dice(180 + tip)
    for n, y in enumerate((3, 7, 12, 17, 22, 27) if not tip else (3, 7, 12, 17, 22)):
        side, out = 1 if n % 2 == 0 else -1, dice.roll(5, 9) * (1 - 0.02 * y * tip)
        leaf(g, 16 + side * out, y, dice.roll(3.2, 4.4), 0.7 if side > 0 else 2.44, n % 2)
        for step in range(int(out)):   # its stalk
            g[max(0, min(31, round(y - 2 + step * 0.25)))][round(16 + side * step)] = _hex(LEAF[1])
    return g


TIERS = {"low": (15, 10.5), "high": (11, 14.5)}   # the two rings of a bush: how wide and high, in the game's pixels


def thicket(k: Kind, tier: str, seed: int, bloom: bool) -> Fine:
    """One side of a bush with round shoulders, standing on the lower edge: leaves all over and green at the foot, or its blossoms."""
    wide, high = TIERS[tier][0] * 2, TIERS[tier][1] * 2
    g, dice = _clear(), Dice(210 + seed)
    left, top = 16 - wide / 2, FINE - high
    if bloom:
        placed: list[tuple[float, float, float]] = []
        for _ in range(500):
            size = dice.roll(4.6, 6.2) if len(placed) < 5 else dice.roll(3, 4)
            x, y = dice.roll(left + size, 32 - left - size), dice.roll(top + size, FINE - size - (1 if k.green else 4))
            if len(placed) < (7 if k.green else 17) and all(math.hypot(x - a, y - b) > (size + c) * (1.05 if k.green else 0.72) for a, b, c in placed):
                placed.append((x, y, size))
        for x, y, size in sorted(placed, key=lambda p: p[2]):
            flower(g, k.id, x, y, size, dice.roll(0, 1.26), 0.4 - (dice.roll(0, 1) < 0.3))
        return g
    for n in range(110):
        leaf(g, dice.roll(left + 1, 31 - left), dice.roll(top + 2, 30), dice.roll(3, 4.8), dice.roll(0, 6.28), -2 + n // 40)
    for n in range(0 if k.green else 22):
        flower(g, k.id, dice.roll(left + 2, 30 - left), dice.roll(top + 3, FINE - 9), dice.roll(3.6, 5.6), dice.roll(0, 1.26), -1.4 + n // 11)
    for y in range(FINE):   # round shoulders
        for x in range(FINE):
            a, b = max(0.0, abs(x + 0.5 - 16) - (wide / 2 - 7)), max(0.0, top + 7 - (y + 0.5))
            if math.hypot(a, b) > 7 + 0.8 * math.sin(x * 1.9 + y * 1.3) and b > 0 or abs(x + 0.5 - 16) > wide / 2 or y < top:
                g[y][x] = None
    return g


VARIANTS = 4
LIGHT = {"": (1, 1, 1), "_dusk": (0.90, 0.86, 0.93), "_deep": (0.95, 0.91, 0.96)}
COOL = {"": (1, 1, 1), "_dusk": (0.86, 0.89, 0.95), "_deep": (0.93, 0.94, 0.98)}   # white turns blue in the shade, not lilac
LIGHT_OF = {False: LIGHT, True: COOL}   # each: to the north and south, to the east and west, and below another shelf


def pictures() -> dict[str, Fine]:
    out: dict[str, Fine] = {}
    for k in KINDS:
        for n in range(VARIANTS):
            side = foliage(n) if k.green else cluster(k, 3 + n, True, -1.3)
            loose = scattered(k, 23 + n, 6, 0.6) if k.green else cluster(k, 23 + n, False, 0.6, 5)
            for name, light in LIGHT_OF[k.green].items():
                out |= {f"{what}{name}_{n}_{k.id}": _shaded(_under(picture, k.green) if name == "_deep" else picture, *light) for what, picture in (("side", side), ("loose", loose))}
        for n in range(2):
            out |= {f"core_{n}_{k.id}": core(k, n), f"crest_{n}_{k.id}": foliage(8 + n, 0) if k.green else cluster(k, 63 + n, True, 1, 10, 0), f"strands_{n}_{k.id}": strands(k, n), f"tuft_{n}_{k.id}": tuft(k, n)}
        for n in range(3):
            out[f"petals_{n + 1}_{k.id}"] = strewn(k, n)
        out |= {f"spray_{k.id}": spray(k, False), f"spray_tip_{k.id}": spray(k, True), f"sprigs_{k.id}": sprigs(False), f"sprigs_tip_{k.id}": sprigs(True)}
        out |= {f"thicket_{tier}_{n}_{k.id}": thicket(k, tier, 3 * n + (tier == "high"), False) for tier in TIERS for n in range(2)} | {f"loose_{tier}_{n}_{k.id}": thicket(k, tier, 20 + 3 * n + (tier == "high"), True) for tier in TIERS for n in range(2)}
        out |= {f"closed_{k.id}": closed(k)} | ({f"tuft_leaves_{n}_{k.id}": tuft(k, 5 + n, False) for n in range(2)} if k.green else {})
        one = _clear()
        flower(one, k.id, 7, 7, 6.9, 0.3, 0.6)
        flower(one, k.id, 21, 5, 4.9, 0.9, 0.3)
        out |= {f"cherry_bark_{k.id}": bark(k), f"petal_{k.id}": one}
        if k.buds:
            out[f"glow_{k.id}"] = [[_hex(GLOW[(x // 4 + y // 4) % 2]) for x in range(FINE)] for y in range(FINE)]
    return {f"fae_flora_{name}": rows for name, rows in out.items()}


# --- Trunk ---------------------------------------------------------------------------------------------

def _bark(k: Kind, x: tuple[float, float], y: tuple[float, float], z: tuple[float, float]) -> Box:
    return Box((x[0], y[0], z[0]), (x[1], y[1], z[1]), f"cherry_bark_{k.id}", 0, "all")


def beam(foot: tuple[float, float], long: float, thick: float, angle: float) -> Json:
    """A piece that leans to the east, or to the west if the angle is less than 0; told by where the middle of its foot is."""
    x, y = foot
    half, z0, z1 = thick / 2, 8 - thick / 2, 8 + thick / 2
    left, tall = 8 - half, min(16, long)
    sides = {side: {"uv": [left, 16 - tall, left + thick, 16], "texture": "#bark"} for side in ("north", "south", "west", "east")}
    ends = {side: {"uv": [left, left, left + thick, left + thick], "texture": "#bark"} for side in ("up", "down")}
    return {"from": [x - half, y, z0], "to": [x + half, y + long, z1], "rotation": {"origin": [x, y, 8], "axis": "z", "angle": -angle}, "faces": sides | ends}


FORMS = ("foot", "straight", "slim", "lean", "land", "fork", "branch")   # in the order in which a hand goes through them
THICK = 7


def trunk(k: Kind, form: str) -> Json:
    """All but the foot and the straight piece lead to the east. `lean` leaves its block at the upper edge there, and `land` takes it up in the next one."""
    a, b = 8 - THICK / 2, 8 + THICK / 2
    parts: list[Part] = []
    beams: list[Json] = []
    if form == "foot":
        parts = [_bark(k, (a, b), (0, 16), (a, b)), _bark(k, (a - 1, b + 1), (0, 5), (a - 1, b + 1)), _bark(k, (a - 2.2, b + 1.8), (0, 2), (a - 1.6, b + 2.4)),
                 _bark(k, (6, 9), (0, 1.4), (0.6, 3)), _bark(k, (12.4, 15.2), (0, 1.2), (7.4, 10)), _bark(k, (1, 4), (0, 1.3), (6, 8.6)), _bark(k, (7.4, 10), (0, 1.1), (13, 15.6))]
    elif form == "straight":
        parts = [_bark(k, (a, b), (0, 16), (a, b))]
    elif form == "slim":   # its core goes on a little, into a shelf above it
        parts = [_bark(k, (5.6, 10.4), (0, 16), (5.6, 10.4)), _bark(k, (6.2, 9.8), (16, 23), (6.2, 9.8))]
    elif form == "lean":
        beams = [beam((8.6, -1), 19, THICK, 22.5)]
    elif form == "land":
        beams = [beam((-0.5, -1.4), 13, THICK - 0.2, 22.5), beam((4, 8.4), 6.4, THICK - 0.5, 45)]   # a knee instead of a kink
        parts = [_bark(k, (a + 0.1, b - 0.1), (12, 16), (a + 0.1, b - 0.1))]
    elif form == "fork":
        parts = [_bark(k, (a, b), (0, 16), (a, b))]
        beams = [beam((8.6, 5), 15.5, 5, 45), beam((7.4, 6), 14.5, 4.8, -45)]
    else:
        beams = [beam((-5, 2.8), 15, 4.4, 67.5), beam((7.6, 8), 16, 3, 67.5)]   # it tapers and reaches into the shelf
        parts = []
    out = model(parts) if parts else {"parent": "minecraft:block/block", "render_type": "minecraft:cutout", "ambientocclusion": False, "textures": {}, "elements": []}
    for e in beams:   # the game turns by 45 degrees at most, so a flat one is drawn lying
        out["elements"].append(e if abs(e["rotation"]["angle"]) <= 45 else _lying(e))
    skin = f"{NS}:block/fae_flora_cherry_bark_{k.id}"
    out["textures"] |= {"bark": skin, "particle": skin}
    return out


def _lying(e: Json) -> Json:
    (x0, y0, z0), (_, y1, z1), (ox, oy, _) = e["from"], e["to"], e["rotation"]["origin"]
    half, long, angle = ox - x0, y1 - y0, 90 + e["rotation"]["angle"]
    left, wide = 8 - half, min(16, long)
    sides = {side: {"uv": [16 - wide, left, 16, left + 2 * half], "texture": "#bark", "rotation": 0} for side in ("north", "south", "up", "down")}
    ends = {side: {"uv": [left, left, left + 2 * half, left + 2 * half], "texture": "#bark"} for side in ("west", "east")}
    return {"from": [ox, oy - half, z0], "to": [ox + long, oy + half, z1], "rotation": {"origin": [ox, oy, 8], "axis": "z", "angle": angle}, "faces": sides | ends}


# --- Crown ---------------------------------------------------------------------------------------------

SOFT: Json = {"neoforge_data": {"block_light": 8, "sky_light": 0, "ambient_occlusion": False}}
BOTTOM, TOP = 5, 13.5   # of the dark inside; blossoms reach over it, so that single shelves stay slim


def _pane(skin: str, out: float, y: float, high: float, start: float = 0, both: bool = True, **more: float) -> Sheet:
    """A cut-out sheet on the north side; without its back where nobody sees it."""
    return Sheet((8, y, 8), out, 16, high, (skin, 0, start), (skin, 0, start), **more)


def _layers(*sheets: tuple[Sheet, bool]) -> Json:
    """Drawn without the game's shade, which turns rose to brown; the pictures hold light and dark."""
    out = model([s for s, _ in sheets])
    for e, (sheet, both) in zip(out["elements"], sheets):
        if not both:
            e["faces"] = {side: f for side, f in e["faces"].items() if side in ("north", "up")}
    return out


def crown(k: Kind) -> dict[str, Json]:
    """The layers of a shelf, each drawn for the north side: dark inside, blossoms before it and loose ones before those; corners, crest, strands and underside."""
    out: dict[str, Json] = {}
    for n in range(VARIANTS):
        for dusk in LIGHT:
            side, loose, inner = f"side{dusk}_{n}_{k.id}", f"loose{dusk}_{(n + 1) % 4}_{k.id}", f"core_{n % 2}_{k.id}"
            out[f"side{dusk}_{n}"] = _layers((_pane(inner, 6.2, BOTTOM - 1, TOP - BOTTOM + 1.5, 2), False), (_pane(side, 8.15 + 0.1 * n, 1, 16), True), (_pane(loose, 9.5 + 0.2 * n, (1.5, 0, 2, 0.5)[n], 16), True))
        corner = f"loose_{n}_{k.id}"
        out[f"corner_{n}"] = _layers((Sheet((8, (2, 0, 1, 3)[n], 8), 9.4, 16, 16, (corner, 0, 0), (corner, 0, 0), diagonal=True), True))
        crest, tuft_ = f"crest_{n % 2}_{k.id}", f"tuft_{n % 2}_{k.id}"
        lying = lambda skin, y, lean=0.0: Sheet((8, y, 8), -8, 16, 16, (skin, 0, 0), (skin, 0, 0), lies=True, lean=lean, quarter=n)
        out[f"crest_{n}"] = _layers((lying(f"core_{n % 2}_{k.id}", TOP - 1), False), (lying(crest, TOP + 0.7 + 0.1 * n), True), (Sheet((8, TOP - 1, 8), (n - 1.5) * 2, 16, 8, (tuft_, 0, 8), (tuft_, 0, 8), quarter=n), True))
        hang = f"strands_{n % 2}_{k.id}"
        out[f"gap_{n}"] = _layers((_pane(f"core_{n % 2}_{k.id}", 5.6, BOTTOM - 10, 11, 3), False))   # to the shelf below: half a block of dark leaves, not of sky
        out[f"hem_{n}"] = _layers((_pane(hang, 7.0 + 0.25 * n, BOTTOM - 14 + n % 2, 16), True))
        out[f"under_{n}"] = _layers((Sheet((8, BOTTOM, 8), -8, 16, 16, (f"closed_{k.id}", 0, 0), (f"closed_{k.id}", 0, 0), lies=True, quarter=n), True), (Sheet((8, BOTTOM - 13, 8), 0, 16, 13, (hang, 0, 0), (hang, 0, 0), quarter=n), True))
    out["none"] = {"parent": "minecraft:block/block", "render_type": "minecraft:cutout", "textures": {"particle": f"{NS}:block/fae_flora_petal_{k.id}"}, "elements": []}
    if k.green:   # white blossoms keep a pale light of their own at night; the leaves do not
        for name in [m for m in out if m.startswith("side")]:
            out[name]["elements"][2] |= SOFT
        for n in range(VARIANTS):
            out[f"hem_{n}"]["elements"][0] |= SOFT
            out[f"under_{n}"]["elements"][1] |= SOFT
            out[f"crest_{n}"]["elements"][2:] = [_layers((lying(f"loose_{n}_{k.id}", TOP + 1.3 + 0.1 * n), True))["elements"][0] | SOFT]
            out[f"crest_{n}"]["textures"][f"loose_{n}_{k.id}"] = f"{NS}:block/fae_flora_loose_{n}_{k.id}"
    if k.buds:
        out["buds"] = model([Box((x, y, z), (x + 1.6, y + 1.8, z + 1.6), "heart", 0, "up") for x, y, z in ((5.4, -6.4, 7.2), (8.6, -4.6, 8.4))])
        out["buds"]["textures"] = {name: f"{NS}:block/fae_flora_glow_{k.id}" for name in out["buds"]["textures"]}
    return out


def sapling(k: Kind) -> Json:
    """A small crooked tree with an open blossom at every end; it stands on the ground, in a pot or in a vase."""
    wood = lambda x, y, z, thick=1.2: _bark(k, x, y, (z - thick / 2, z + thick / 2))
    parts: list[Part] = [wood((6.8, 9.2), (0, 3.4), 8, 2.4), wood((8, 10), (3, 6.4), 8.1, 2), wood((6.6, 8.6), (6, 9.6), 8, 1.8), wood((7.6, 9.2), (9.4, 13.2), 8.1, 1.4),
                         wood((9.6, 13), (5, 6.4), 8.2, 1.4), wood((12, 13.2), (6.2, 9.6), 8.1, 1.2), wood((3.2, 6.9), (7.6, 8.9), 7.9, 1.3), wood((2.8, 4), (8.7, 11.4), 8, 1.1),
                         _bark(k, (7, 8.2), (8.4, 9.5), (3.6, 7.4)), _bark(k, (8, 9.2), (5, 6.1), (8.8, 12.4))]
    for n, (x, y, z, size) in enumerate(((12.7, 11.4, 8.1, 7), (3.3, 13, 8, 7), (8.6, 15.6, 8.1, 7), (7.5, 11, 3.2, 7), (8.6, 8, 12.8, 7), (13.6, 6.6, 7.4, 5), (3, 8.4, 9, 5), (10.4, 12.6, 9.6, 5))):
        petal = (f"petal_{k.id}", 0 if size == 7 else 8, 0)
        for quarter in (0, 1):   # two that cross, so that a blossom is open to every side
            parts.append(Sheet((x + 0.05 * n, y - size / 2, z + 0.05 * n), 0.02, size, size, petal, petal, quarter=quarter, diagonal=n % 2 == 1))
    green = (f"tuft_0_{k.id}", 3.5, 9)
    return _glowing(k, model([*parts, Sheet((11, 7.4, 8.7), 0, 7, 6, green, green), Sheet((6, 9.6, 7.4), 0, 7, 6, green, green, quarter=1)]))


def bush(k: Kind) -> Json:
    """Round and dense: blossoms on every side and corner, leaves at the foot, and a tuft of fresh ones on top."""
    parts: list[Sheet] = []
    for quarter in range(4):   # a broad ring, and a smaller one that rises out of it
        n = quarter % 2
        for tier, out in (("low", 6.2), ("high", 3.6)):
            for skin, before in ((f"thicket_{tier}_{n}_{k.id}", 0), (f"loose_{tier}_{(n + quarter // 2) % 2}_{k.id}", 0.7)):
                parts.append(Sheet((8, 0, 8), out + before + 0.05 * quarter, 16, 16, (skin, 0, 0), (skin, 0, 0), quarter=quarter))
        parts.append(Sheet((8, 0, 8), 7.3, 10, 11, (f"loose_low_{n}_{k.id}", 3, 5), (f"loose_low_{n}_{k.id}", 3, 5), diagonal=True, quarter=quarter))
        parts.append(Sheet((8, 0, 8), 6.3, 11, 9, (f"thicket_low_{n}_{k.id}", 2.5, 7), (f"thicket_low_{n}_{k.id}", 2.5, 7), diagonal=True, quarter=quarter))
    flat = lambda skin, y, wide: Sheet((8, y, 8), -wide / 2, wide, wide, *[(skin, 8 - wide / 2, 8 - wide / 2)] * 2, lies=True)
    parts += [flat(f"core_0_{k.id}", 8.8, 12), flat(f"loose_2_{k.id}", 10, 13), flat(f"crest_1_{k.id}" if k.green else f"core_1_{k.id}", 13.2, 10 if k.green else 8), flat(f"loose_1_{k.id}", 14, 9)]
    parts += [Sheet((8, 13, 8), 0.3, 9, 6, *[(f"tuft_{n}_{k.id}", 3.5, 10)] * 2, quarter=n) for n in range(2)] if not k.green else []
    if k.green:   # loose leaves over every edge, and blossoms that stand out from the shoulders
        for n in range(4):
            leaves, bloom = (f"tuft_leaves_{n % 2}_{k.id}", 2.5, 9), (f"loose_high_{n % 2}_{k.id}", 3.5, 2)
            parts += [Sheet((8, 6.4, 8), 6.0, 11, 7, leaves, leaves, lean=22.5, quarter=n), Sheet((8, 7, 8), 5.4, 11, 7, leaves, leaves, diagonal=True, quarter=n), Sheet((8, 4.6, 8), 6, 9, 9, bloom, bloom, diagonal=True, quarter=n)]
        parts += [Sheet((8, 11, 8), 2.4 - 4.2 * n, 9, 7, *[(f"tuft_leaves_{n}_{k.id}", 3.5, 9)] * 2, quarter=q) for q in range(2) for n in range(2)]
    return _glowing(k, _layers(*((sheet, True) for sheet in parts)))


def petals(k: Kind, dense: int) -> Json:
    skin = (f"petals_{dense}_{k.id}", 0, 0)
    out = _layers((Sheet((8, 0.3, 8), -8, 16, 16, skin, skin, lies=True), True))
    return _glowing(k, out)


def branch(k: Kind, tip: bool) -> Json:
    """Hangs from a ceiling, as long as one likes: wood that wanders a little, leaves and blossoms all round."""
    end = "_tip" if tip else ""
    leaves, bloom = (f"sprigs{end}_{k.id}", 0, 0), (f"spray{end}_{k.id}", 0, 0)
    wood = [_bark(k, (7.3, 8.6), (8, 16), (7.3, 8.6)), _bark(k, (7.5, 8.7), (0 if not tip else 5, 8), (7.4, 8.6))]
    sheets_ = [Sheet((8, 0, 8), 0.05, 16, 16, leaves, leaves, quarter=n) for n in range(2)] + [Sheet((8, 0, 8), 0.05, 16, 16, bloom, bloom, diagonal=True, quarter=n) for n in range(2)]
    sheets_ += [Sheet((8, 0, 8), 1.4, 16, 16, bloom, bloom, quarter=n) for n in (0, 3)]
    out = model([*wood, *sheets_])
    if tip and k.buds:
        lamps = model([Box((x, y, z), (x + 1.8, y + 2, z + 1.8), "heart", y + 2, "up") for x, y, z in ((5.8, 0.6, 7), (8.8, 1.4, 7.6))])
        for e in lamps["elements"]:
            e["faces"] = {side: f | {"texture": "#glow"} for side, f in e["faces"].items()}
        out["elements"] += lamps["elements"]
        out["textures"]["glow"] = f"{NS}:block/fae_flora_glow_{k.id}"
    return _glowing(k, out)


def _glowing(k: Kind, out: Json) -> Json:
    """White blossoms keep a pale light of their own at night; leaves and wood do not."""
    if k.green:
        for e in out["elements"]:
            if all(f["texture"].startswith(("#loose", "#petal", "#spray")) for f in e["faces"].values()):
                e |= SOFT
    return out


# --- Trees ---------------------------------------------------------------------------------------------

# From the ground up, each storey seen from above with north at the top; the foot is in the lowest one, at the same place in all.
# o shelf; f foot, | straight, Y fork that opens to east and west; > < ^ v lean that way, and ) ( n u land after a lean to the east, west, north, south;
# i a slim one for the upper trunk; r l p b branch to the east, west, north, south
PARTS: dict[str, tuple[str, str]] = {
    "f": ("foot", "east"), "|": ("straight", "east"), "i": ("slim", "east"), "Y": ("fork", "east"), "Z": ("fork", "south"), ">": ("lean", "east"), "<": ("lean", "west"), "^": ("lean", "north"), "v": ("lean", "south"),
    ")": ("land", "east"), "(": ("land", "west"), "n": ("land", "north"), "u": ("land", "south"), "r": ("branch", "east"), "l": ("branch", "west"), "p": ("branch", "north"), "b": ("branch", "south"),
}
TREES: dict[str, tuple[str, ...]] = {
    # like a tree bent by the wind: one shelf low on the left, one on the right, and a dome of three steps in which the trunk is lost
    "bent": (
        "......./......./...f.../......./.......", "......./......./...>.../......./.......", "......./.oo..../oool)../.oo..../.......", "......./....ooo/....|ro/...ooo./.......",
        "..ooo../.ooooo./ooooio./.ooooo./..ooo..", "...o.../.oooo../.oooio./..ooo../.......", "......./...o.../..ooo../...o.../......."),
    # leans to the south, with one shelf to each side and a wide dome above both
    "bowed": (
        "......./......./...f.../......./.......", "......./......./...v.../......./.......", "......./......./......./...u.../.......", "......./......./oo...oo/ool|roo/.o...o.",
        "..ooo../.ooooo./ooooooo/oooiooo/.ooooo.", "......./..oo.../.oooo../..oioo./..ooo..", "......./......./..oo.../..ooo../...o..."),
    # three limbs from one fork, wide and low like an umbrella
    "forked": (
        "......./......./...f.../......./.......", "......./......./...|.../......./.......", "......./......./...Y.../......./.......", "..ooo../ooooooo/ooo|ooo/ooooooo/..ooo..",
        "...oo../.ooooo./.ooiooo/..oooo./.......", "......./..ooo../..ooo../...o.../......."),
    # an old tree for wide decks: shelves in turn to the left and right, with air between them, and a dome on top
    "tall": (
        "......../......../...f..../......../........", "......../......../...|..../......../........", "......../......../...>..../......../........", "......../.oo...../oool).../.oo...../........",
        "......../.....oo./....|roo/.....oo./........", "......../.oo...../oool|.../.oo...../........", "...ooo../.oooooo./ooooiooo/.oooooo./..ooo...", "......../...ooo../..ooioo./..oooo../........", "......../...oo.../...ooo../....o.../........"),
}


def grown(name: str) -> dict[Pos, tuple[str, str]]:
    """A tree by place, seen from its foot: ("shelf", "") or the form of a piece of trunk and the way it looks."""
    plans = [storey.split("/") for storey in TREES[name]]
    x0, z0 = next((x, z) for z, row in enumerate(plans[0]) for x, c in enumerate(row) if c == "f")
    return {(x - x0, y, z - z0): ("shelf", "") if c == "o" else PARTS[c] for y, plan in enumerate(plans) for z, row in enumerate(plan) for x, c in enumerate(row) if c != "."}


STEPS: dict[str, Pos] = {"north": (0, 0, -1), "east": (1, 0, 0), "south": (0, 0, 1), "west": (-1, 0, 0), "up": (0, 1, 0), "down": (0, -1, 0)}


def shelf_state(k: Kind) -> Json:
    """`true` on a side where the tree goes on. The game picks one of several pictures for each place."""
    use = lambda part, y=0: [fae_flora._use(f"{k.id}_crown_{part}_{n}", y) for n in range(VARIANTS)]
    some = lambda part, y=0: use(part, y)[:2] + [fae_flora._use(f"{k.id}_crown_none") | {"weight": 2}]   # an even lower edge with a few tails, not a fringe
    ways = list(NORTH.items())
    rows = [{"when": {way: "false", "up": "false"}, "apply": use("side_dusk" if way in ("east", "west") else "side", y)} for way, y in ways]
    rows += [{"when": {way: "false", "up": "true"}, "apply": use("side_deep", y)} for way, y in ways]
    rows += [{"when": {way: "false", ways[n - 1][0]: "false"}, "apply": use("corner", y)} for n, (way, y) in enumerate(ways)]
    rows += [{"when": {way: "false", "down": "false"}, "apply": some("hem", y)} for way, y in ways] + [{"when": {way: "false", "down": "true"}, "apply": use("gap", y)} for way, y in ways]
    rows += [{"when": {"up": "false"}, "apply": use("crest")}, {"when": {"down": "false"}, "apply": use("under")}]
    return {"multipart": rows + ([{"when": {"down": "false"}, "apply": [fae_flora._use(f"{k.id}_crown_buds"), fae_flora._use(f"{k.id}_crown_none")]}] if k.buds else [])}


def trunk_state(k: Kind) -> Json:
    return {"variants": {f"facing={way},form={form}": fae_flora._use(f"{k.id}_trunk_{form}", y) for way, y in fae_flora.EAST.items() for form in FORMS}}


def drops(name: str) -> Json:
    return {"type": "minecraft:block", "pools": [{"rolls": 1.0, "bonus_rolls": 0.0, "entries": [{"type": "minecraft:item", "name": f"{NS}:{name}"}], "conditions": [{"condition": "minecraft:survives_explosion"}]}], "random_sequence": f"{NS}:blocks/{name}"}


DATA = f"data/{NS}/fae_cherry.json"


def files() -> dict[str, Json]:
    """Every file written whole, by its path under src/main/resources."""
    assets, data, out = f"assets/{NS}", f"data/{NS}", {}
    out |= {f"{assets}/models/block/{name}.json": m for name, m in models().items()}
    for k in KINDS:
        out[f"{assets}/blockstates/{k.id}_trunk.json"] = trunk_state(k)
        out[f"{assets}/blockstates/{k.id}_crown.json"] = shelf_state(k)
        out[f"{assets}/blockstates/{k.id}_sapling.json"] = {"variants": {"": [fae_flora._use(f"{k.id}_sapling", y) for y in (0, 90, 180, 270)]}}
        out[f"{assets}/models/item/{k.id}_trunk.json"] = {"parent": fae_flora._block(f"{k.id}_trunk_foot")}
        whole = crown(k)
        sides = [whole["side_0"], *(whole[part] for part in ("hem_0", "crest_0"))]
        turned_ = [e for quarter in range(4) for sheet in (_pane(f"side_{quarter}_{k.id}", 7.6, 1, 16), _pane(f"core_0_{k.id}", 6.2, 4, 10, 2)) for e in model([turned(sheet, quarter)])["elements"]]
        skins = {f"side_{q}_{k.id}": f"{NS}:block/fae_flora_side_{q}_{k.id}" for q in range(4)}
        out[f"{assets}/models/item/{k.id}_crown.json"] = sides[2] | {"textures": sides[0]["textures"] | sides[2]["textures"] | skins, "elements": [*turned_, *sides[2]["elements"]]}
        out[f"{assets}/models/item/{k.id}_sapling.json"] = {"parent": fae_flora._block(f"{k.id}_sapling")}
        out[f"{assets}/blockstates/{k.id}_bush.json"] = {"variants": {"": [fae_flora._use(f"{k.id}_bush", y) for y in (0, 90, 180, 270)]}}
        out[f"{assets}/blockstates/{k.id}_petals.json"] = {"variants": {f"dense={n}": [fae_flora._use(f"{k.id}_petals_{n}", y) for y in (0, 90, 180, 270)] for n in (1, 2, 3)}}
        out[f"{assets}/blockstates/{k.id}_branch.json"] = {"variants": {f"tip={str(tip).lower()}": [fae_flora._use(f"{k.id}_branch{'_tip' if tip else ''}", y) for y in (0, 90, 180, 270)] for tip in (False, True)}}
        out[f"{assets}/models/item/{k.id}_bush.json"] = {"parent": fae_flora._block(f"{k.id}_bush")}
        flat = lambda *skins: {"parent": "minecraft:item/generated", "textures": {f"layer{n}": f"{NS}:block/fae_flora_{skin}_{k.id}" for n, skin in enumerate(skins)}}
        out |= {f"{assets}/models/item/{k.id}_petals.json": flat("petals_2"), f"{assets}/models/item/{k.id}_branch.json": flat("sprigs_tip", "spray_tip")}
        out[f"{assets}/particles/{k.id}_petal.json"] = {"textures": [f"{NS}:{k.id}_petal_{n}" for n in range(3)]}
        flower = "pink_petals" if not k.green else "white_tulip"
        craft = lambda made_of, name, n: fae_flora._shapeless(made_of, f"{NS}:{k.id}_{name}", n, "building")
        out |= {f"{data}/recipe/{k.id}_bush.json": craft((f"{NS}:{k.id}_crown", "moss_block"), "bush", 2), f"{data}/recipe/{k.id}_petals.json": craft((f"{NS}:{k.id}_crown",), "petals", 8), f"{data}/recipe/{k.id}_branch.json": craft((f"{NS}:{k.id}_crown", "stick"), "branch", 3)}
        out |= {f"{data}/recipe/{k.id}_sapling.json": craft(("cherry_sapling", flower, "amethyst_shard"), "sapling", 1), f"{data}/recipe/{k.id}_trunk.json": craft((f"{NS}:{k.id}_sapling", "stick", "stick"), "trunk", 4),
                f"{data}/recipe/{k.id}_crown.json": craft((f"{NS}:{k.id}_sapling", "bone_meal"), "crown", 6)}
        out |= {f"{data}/loot_table/blocks/{k.id}_{name}.json": drops(f"{k.id}_{name}") for name in PIECES}
        entry = out[f"{data}/loot_table/blocks/{k.id}_petals.json"]["pools"][0]["entries"][0]
        entry["functions"] = [{"function": "minecraft:set_count", "count": n, "add": False, "conditions": [{"condition": "minecraft:block_state_property", "block": f"{NS}:{k.id}_petals", "properties": {"dense": str(n)}}]} for n in (2, 3)]
    trees = {name: [[*at, what, way] for at, (what, way) in sorted(grown(name).items(), key=lambda p: (p[0][1], p[0]))] for name in TREES}
    out[DATA] = {"kinds": [{"id": k.id, "buds": k.buds} for k in KINDS], "trees": trees}
    return out


PIECES = {"trunk": "Trunk", "crown": "Crown", "sapling": "Sapling", "bush": "Bush", "petals": "Petals", "branch": "Branch"}


def tags() -> dict[str, list[str]]:
    of = lambda name: [f"{NS}:{k.id}_{name}" for k in KINDS]
    return {f"data/minecraft/tags/{tag}.json": of(name) for tag, name in (("block/mineable/axe", "trunk"), ("block/saplings", "sapling"), ("item/saplings", "sapling"), ("block/leaves", "crown"), ("item/leaves", "crown"))} | {"data/minecraft/tags/block/mineable/hoe.json": of("crown") + of("bush")}


def owned() -> fae_flora.Owned:
    names = {f"block.{NS}.{k.id}_{name}": f"{k.title} {title}" for k in KINDS for name, title in PIECES.items()}
    return fae_flora.Owned(RECORD, "scripts/fae_cherry.py", fae_flora.whole(files(), pictures()) | {f"assets/{NS}/textures/particle/{k.id}_petal_{n}.png": fae_flora._png(falling(k, n)) for k in KINDS for n in range(3)}, tags(), names)


def write(root: Path) -> None:
    fae_flora.write(root, owned())


def check(root: Path) -> list[str]:
    return fae_flora.check(root, owned())


def models() -> dict[str, Json]:
    out = {}
    for k in KINDS:
        out |= {f"{k.id}_trunk_{form}": trunk(k, form) for form in FORMS} | {f"{k.id}_crown_{part}": m for part, m in crown(k).items()} | {f"{k.id}_sapling": sapling(k), f"{k.id}_bush": bush(k)} | {f"{k.id}_petals_{n}": petals(k, n) for n in (1, 2, 3)} | {f"{k.id}_branch": branch(k, False), f"{k.id}_branch_tip": branch(k, True)}
    return out
