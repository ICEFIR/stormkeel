"""Parts of Solaric (human) houses: walls, windows, steep roofs, dormers, chimneys, stairs and things of daily life.

Every wall is drawn as seen from outside through a `Side`: `u` runs to the right, `out` towards the viewer, z up. Cell
`out=0` holds the frame. Plaster is half a block thick and stands at the back of it, so posts and rails stand proud by
half a block without costing the room behind them any space.
Roofs climb 45 degrees, in slate of three close tones with dark boards along the gables. Only narrow gables are steeper.
"""
from __future__ import annotations

import re

from ship_parts.block_grid import AIR, EAST, KINDS, NORTH, SOUTH, STEP, WEST, Blocks, Cell, Kind
from ship_parts.dwarven_kit import noise

MC, CR, OURS = "minecraft:", "create:", "neutron:"


def _family(stem: str, cube: str, space: str = MC, tile: str = "wall", wall: str = "", half: str = "") -> Kind:
    return Kind(tile, space + cube, f"{space}{stem}_slab", f"{space}{stem}_stairs", wall, half=half)


HUMAN = {
    "cream": Kind("canvas", OURS + "cream_plaster", half=OURS + "cream_plaster_upright_slab"),
    "oxblood": Kind("canvas_red", OURS + "oxblood_panel"),
    "slates": _family("deepslate_tile", "deepslate_tiles", tile="hull_lt", half=OURS + "deepslate_tile_upright_slab"),
    "slate_mid": _family("deepslate_brick", "deepslate_bricks", tile="hull_lt"),
    "slate_worn": _family("tuff_brick", "tuff_bricks", tile="rock_lt"),
    "tile_red": _family("brick", "bricks", tile="red_roof"),
    "tile_worn": _family("granite", "granite", tile="red_roof"),
    "copper_cap": Kind("copper", CR + "waxed_weathered_copper_shingles", CR + "waxed_weathered_copper_shingle_slab", CR + "waxed_weathered_copper_shingle_stairs", half=OURS + "weathered_copper_shingle_upright_slab"),
    "brasswork": Kind("trim", OURS + "brass_plate", OURS + "brass_plate_slab", OURS + "brass_plate_stairs", OURS + "brass_plate_wall", half=OURS + "brass_plate_upright_slab"),
    "awning": Kind("canvas_red", OURS + "red_canvas", OURS + "red_canvas_slab", OURS + "red_canvas_stairs", half=OURS + "red_canvas_upright_slab"),
    "post": Kind("oak_dk", MC + "stripped_dark_oak_log[axis=y]"),
    "beam": Kind("oak_dk", MC + "stripped_dark_oak_log[axis=?]"),   # runs along its facing
    "oak": _family("dark_oak", "dark_oak_planks", tile="oak_dk"),
    "board": _family("spruce", "spruce_planks", tile="plank"),
    "stone": _family("stone_brick", "stone_bricks", tile="rib", wall=MC + "stone_brick_wall"),
    "cobble": _family("cobblestone", "cobblestone", tile="rock_lt", wall=MC + "cobblestone_wall"),
    "chimney": _family("brick", "bricks", tile="red_roof", wall=MC + "brick_wall"),
    "lit": Kind("window", OURS + "brass_window", other=OURS + "brass_window_pane"),
    "clear_pane": Kind("window", CR + "dark_oak_window", other=CR + "dark_oak_window_pane"),
}
KINDS.update(HUMAN)
# Everything else that stands, hangs, grows or lies about.
THINGS = frozenset("""
    red_concrete moss_block farmland azalea_leaves create:red_seat create:white_seat neutron:fishing_net neutron:great_clock_face neutron:rune_plate neutron:tool_board neutron:kettle neutron:mugs neutron:chalk_marks neutron:wood_carving neutron:crew_cloth neutron:red_bunk_bed neutron:ochre_bunk_bed neutron:green_bunk_bed neutron:violet_bunk_bed neutron:iron_stove neutron:stove_pipe neutron:dwarven_table neutron:dwarven_bench neutron:sea_chest
    neutron:dark_iron_lantern neutron:coat_hooks neutron:keepsake neutron:wall_shelf neutron:dark_oak_bookshelf neutron:sea_chart neutron:shell_trophy neutron:dwarven_stool neutron:wheel_lamp neutron:mountain_banner neutron:dwarven_carpet
    rail powered_rail redstone_block black_carpet create:copper_valve_handle andesite barrel blast_furnace bookshelf brewing_stand cake campfire carrots cartography_table chain cherry_leaves chest chiseled_bookshelf
    cobblestone crafting_table create:fluid_pipe create:large_cogwheel create:cogwheel create:shaft neutron:clock_face create:red_sail create:white_sail create:yellow_sail dark_oak_door
    dark_oak_fence dark_oak_stairs dark_oak_trapdoor dirt flower_pot grass_block gravel hay_block ladder lantern lectern lever lightning_rod loom
    mangrove_door mossy_cobblestone oak_leaves oak_log oak_trapdoor oxeye_daisy polished_blackstone_button poppy potted_azalea_bush
    potted_blue_orchid potted_fern potted_flowering_azalea_bush potted_oxeye_daisy potted_poppy potted_red_tulip potted_white_tulip red_bed red_carpet
    white_bed red_wool sand short_grass smithing_table smoker smooth_quartz_slab spruce_door spruce_fence spruce_pressure_plate spruce_stairs
    stone stone_bricks stonecutter stripped_spruce_log vine wall_torch water water_cauldron wheat white_carpet white_wool
""".split())


# Those of them that are whole blocks: firm on every side, so fences join them and lamps hang from them.
WHOLE = frozenset("""
    andesite barrel blast_furnace bookshelf cartography_table chiseled_bookshelf cobblestone crafting_table dirt grass_block gravel hay_block loom moss_block
    mossy_cobblestone oak_log red_concrete red_wool redstone_block sand smithing_table smoker stone stone_bricks stripped_spruce_log white_wool neutron:rune_plate
""".split())


_FIXED = re.compile(r"axis=[xz]|(facing|riser)=(north|east|south|west)")


def thing(block: str) -> str:
    """Name of a kind for one of the `THINGS`; `=?` leaves a property to the placement. A direction has to be left to it: written here it would not turn with its room."""
    plain = block.partition("[")[0]
    if len(_FIXED.findall(block)) == 1:   # a direction said twice is refused where the state is read
        raise ValueError(f"{block}: leave the direction open and say it where the block is placed")
    if plain not in THINGS:
        raise KeyError(f"{plain} is not among the things of a Solaric house")
    name = block if ":" in plain else MC + block
    KINDS.setdefault(name, Kind("timber", name, other=name))
    return name


def lay(g: Blocks, cell: Cell, block: str, facing: int = SOUTH, top: bool = False) -> None:
    g.put(*cell, thing(block), "cube" if block.partition("[")[0] in WHOLE else "own", facing, top)


def hang(g: Blocks, cell: Cell) -> None:
    """A lamp under the block above it. Where that has no firm middle, as a roof's boards have not, a beam takes its place."""
    above = (cell[0], cell[1], cell[2] + 1)
    b = g.cells.get(above)
    if b is None or b is AIR or b.shape != "cube" and not (b.shape == "slab" and not b.top):
        g.put(*above, "beam", "cube", EAST)
    lay(g, cell, "lantern[hanging=true]")


class Side:
    """One outside wall. `origin` is the cell at its left end as seen from outside, z included."""

    def __init__(self, g: Blocks, origin: Cell, facing: int = SOUTH) -> None:
        self.g, self.origin, self.facing = g, origin, facing

    def cell(self, u: int, out: int, z: int) -> Cell:
        x, y = u, -out
        for _ in range(self.facing):
            x, y = -y - 1, x
        if self.facing == EAST:
            x += 1
        elif self.facing == NORTH:
            x, y = x + 1, y + 1
        elif self.facing == WEST:
            y += 1
        ox, oy, oz = self.origin
        return ox + x, oy + y, oz + z

    def put(self, u: int, out: int, z: int, kind: str, shape: str = "cube", facing: int = SOUTH, top: bool = False) -> None:
        self.g.put(*self.cell(u, out, z), kind, shape, (facing + self.facing) % 4, top)

    def lay(self, u: int, out: int, z: int, block: str, facing: int = SOUTH, top: bool = False) -> None:
        self.put(u, out, z, thing(block), "cube" if block.partition("[")[0] in WHOLE else "own", facing, top)

    # --- Walls ---------------------------------------------------------------------------------------

    def wall(self, u: range, z: range, kind: str = "cream") -> None:
        thin = bool(KINDS[kind].half)
        for i in u:
            for k in z:
                self.put(i, 0, k, kind, "half" if thin else "cube", SOUTH)

    def posts(self, at: tuple[int, ...], z: range) -> None:
        for u in at:
            for k in z:
                self.put(u, 0, k, "post")

    def beam(self, u: range, z: int, out: int = 0) -> None:
        for i in u:
            self.put(i, out, z, "beam", "cube", EAST)

    def bracket(self, u: int, z: int, kind: str = "oak") -> None:
        """A knee under whatever stands out above it."""
        self.put(u, 1, z, kind, "stairs", SOUTH, True)

    # --- Openings ------------------------------------------------------------------------------------

    def window(self, u: range, z: range, lit: bool = True, sill: bool = True, pots: tuple[str, ...] = ()) -> None:
        edges = [self.g.cells.get(self.cell(i, 0, k)) for i in (u.start - 1, u.stop) for k in z]
        thin = any(b is None or b.shape == "half" for b in edges)   # a pane only joins a whole block beside it
        for i in u:
            for k in z:
                self.put(i, 0, k, "lit" if lit else "clear_pane", "cube" if thin else "own")
            if thin or sill:
                self.put(i, 0, z.start - 1, "beam", "cube", EAST)
            if pots:
                self.lay(i, 1, z.start - 1, "dark_oak_trapdoor[facing=?,half=top,open=false]", SOUTH)
        for i, flower in zip(u, pots):
            if flower:
                self.lay(i, 1, z.start, flower)

    def oriel(self, u: range, z: range, panel: str = "oxblood", foot: str = "oak") -> None:
        """A window that stands out from the wall on knees, with a seat behind it. `z` is panel, glass, glass."""
        for i in u:
            self.put(i, 1, z.start - 1, foot, "stairs", SOUTH, True)
            self.put(i, 1, z.start, panel)
            for k in z[1:]:
                self.put(i, 1, k, "lit")
            for k in z:
                self.put(i, 0, k, "air")
            self.put(i, 0, z.start, "board", "slab", SOUTH, True)

    def door(self, u: int, z: int, wood: str = "mangrove", double: bool = False, open: bool = False) -> None:
        for i, hinge in ((u, "left"), (u + 1, "right"))[:2 if double else 1]:
            for k in (0, 1):
                self.lay(i, 0, z + k, f"{wood}_door[facing=?,half={'upper' if k else 'lower'},hinge={hinge},open={str(open).lower()}]", NORTH)

    def gable(self, n: int, z: int, kind: str = "cream", steep: bool = False) -> None:
        """Fill the wall of `n` blocks under a roof whose plate lies at `z`."""
        for u in range(n):
            i = min(u, n - 1 - u)
            for k in range(z + 1, z + (2 * i if steep else i) + 1):
                self.put(u, 0, k, kind, "half" if KINDS[kind].half else "cube", SOUTH)

    def ivy(self, u: range, z: range, seed: int = 0) -> None:
        """Ivy that climbs from the ground and thins out upwards. It holds only on whole blocks, so the wall behind becomes whole."""
        for i in u:
            top = z.start + int(len(z) * (0.35 + 0.65 * noise(i, seed, 21)))
            for k in range(z.start, top):
                b = self.g.cells.get(self.cell(i, 0, k))
                if b and b.shape == "half" and b.kind == "cream":
                    self.put(i, 0, k, "cream")
                    b = self.g.cells[self.cell(i, 0, k)]
                if b and b.shape == "cube" and self.cell(i, 1, k) not in self.g.cells:
                    self.lay(i, 1, k, "vine[back=?]")

    def pipe(self, u: int, z: range) -> Cell:
        """Steam pipe up the wall, from a boiler inside to a whistle above the eaves. Returns its mouth."""
        self.put(u, 0, z.start, "brasswork")
        for k in z:
            self.lay(u, 1, k, "create:fluid_pipe[down=true,up=true,north=false,south=false,east=false,west=false]")
        return self.cell(u, 1, z.stop)

    def awning(self, u: range, z: int, depth: int = 2) -> None:
        for i in u:
            for d in range(depth):
                self.put(i, 1 + d, z - d // 2, "awning", "slab", SOUTH, d % 2 == 0)


    def clock(self, z: int, hour: int, quarter: int = 0) -> None:
        """Clock as wide as a tower of five blocks, its foot at `z`: the great clock face before a ring of twelve brass plates."""
        for u in range(5):
            for k in range(5):
                if u in (0, 4) and k in (0, 4):
                    continue   # the cut corners make it round
                if u in (0, 4) or k in (0, 4):
                    self.put(u, 0, z + k, "brasswork")
        for part in range(9):   # from the upper left to the lower right
            self.lay(1 + part % 3, 1, z + 3 - part // 3, f"neutron:great_clock_face[facing=?,hour={hour % 12},part={part},quarter={quarter}]")


# --- Roofs --------------------------------------------------------------------------------------------


def slate(a: int, b: int, high: float) -> str:
    """Tile of a slate roof: dark at the eaves, worn lighter towards the ridge, in soft patches instead of stripes."""
    patch = 0.5 * noise(a // 3, b // 2, 11) + 0.3 * noise((a + 1) // 2, b, 12) + 0.2 * noise(a, b, 13)
    t = 0.75 * high + 0.9 * (patch - 0.5)
    return "slates" if t < 0.02 else "slate_mid" if t < 0.40 else "slate_worn"


def tile(a: int, b: int, high: float) -> str:
    """A warmer roof of baked tiles, worn lighter in the same soft patches."""
    return "tile_red" if slate(a, b, high) != "slate_worn" else "tile_worn"


def gable_roof(g: Blocks, along: range, across: range, z: int, axis: str, steep: bool = False, main=slate, verge: str = "oak", cap: str = "slates", keep=lambda c: True) -> None:
    """Roof with its ridge along `axis`; `across` reaches one block past the walls on both sides and must be odd.

    The eave lies at `z`, level with the plate of the wall. The rule is one up for one across, from stairs. A steep roof,
    two up for one across, is for narrow gables. The edges along the gables are dark boards.
    """
    n = len(across)
    if n % 2 == 0:
        raise ValueError("a gable needs an odd span")
    low, high = (SOUTH, NORTH) if axis == "x" else (WEST, EAST)

    def put(a: int, b: int, k: int, kind: str, shape: str = "cube", facing: int = SOUTH, top: bool = False, free: bool = False) -> None:
        c = (a, b, k) if axis == "x" else (b, a, k)
        if keep(c) and not (free and c in g.cells):
            g.put(*c, kind, shape, facing, top)

    middle = n // 2
    for a in along:
        edge = a in (along[0], along[-1])
        for j, b in enumerate(across):
            i, down, up = (j, low, high) if j <= middle else (n - 1 - j, high, low)
            tile = verge if edge else main if isinstance(main, str) else main(a, b, i / middle)
            if steep:
                if i == 0:
                    put(a, b, z, tile, "stairs", down)
                    continue
                full = tile if not edge or verge != "oak" else "slates"
                put(a, b, z + 2 * i - 1, full)
                if i > 1 and not edge:
                    put(a, b, z + 2 * i - 2, "oak", free=True)
                if i == middle:
                    put(a, b, z + 2 * i, cap, "slab")
                elif isinstance(main, str) and not KINDS[full].half:   # a stair on the tile comes near it
                    put(a, b, z + 2 * i, full, "stairs", down)
                else:
                    put(a, b, z + 2 * i, full if KINDS[full].half else "slates", "half", (up + 2) % 4)
            elif i == middle:
                put(a, b, z + i - 1, tile)
                put(a, b, z + i, verge if edge else cap, "slab")
                put(a, b, z + i - 2, "oak", "slab", SOUTH, True, free=True)
            else:
                put(a, b, z + i, tile, "stairs", down)
                if i:   # boards under the tiles; they also carry one row on the next
                    put(a, b, z + i - 1, "oak", "stairs", up, True, free=True)


def dormer(front: Side, u: int, z: int, main: str = "slate_mid", cap: str = "slates", reach: int = 8) -> None:
    """Small gable with one window in a roof of 45 degrees, three blocks wide round `u`, standing on the wall. `z` is the plate."""
    base = z + 2
    for d in range(-1, reach):
        tile = z + d + 1   # the great roof at this depth
        if d >= 0:
            for k in range(max(z + 1, tile - 1), base + 1):
                front.put(u, -d, k, "air")
        for i in range(-2, 3):
            s = abs(i)
            side, back = (EAST, WEST) if i > 0 else (WEST, EAST)
            kind = main
            k = base + 2 - s
            if s == 0:
                if base + 1 >= tile:
                    front.put(u, -d, base + 1, kind)
                if base + 2 > tile:
                    front.put(u, -d, base + 2, cap, "slab")
            elif k > tile or d <= 0:
                front.put(u + i, -d, k, kind, "stairs", side)
                if s == 1 and d > 0 and k - 1 > tile:
                    front.put(u + i, -d, k - 1, main)
    for k in range(z + 1, base + 1):
        for i in (-1, 1):
            front.put(u + i, 0, k, "cream")
        front.put(u, 0, k, "lit", "own")
    front.put(u, 0, base + 1, "cream")


def lean_to(g: Blocks, along: range, eave: int, rows: int, z: int, facing: int) -> None:
    """Roof of one slope against a taller wall. `eave` is its outer row at height `z`; it rises away from `facing`."""
    dx, dy = STEP[facing]
    for a in along:
        for i in range(rows):
            x, y = (eave - dx * i, a) if dx else (a, eave - dy * i)
            edge = a in (along[0], along[-1])
            g.put(x, y, z + i, "oak" if edge else slate(a, i, i / rows), "stairs", facing)
            if i and not edge and (x, y, z + i - 1) not in g.cells:
                g.put(x, y, z + i - 1, "oak", "stairs", (facing + 2) % 4, True)


def lookout(g: Blocks, x: range, y: range, z: int, seat: tuple[tuple[int, int], ...], closed=lambda c: False) -> None:
    """Glazed room on a tower of 5 x 5 with a gallery round it, a cap of weathered copper and a mast for signals.

    `z` is its floor, `seat` the cells of the floor that the stairs leave free. `closed` tells where the gallery has no place.
    """
    sides = [Side(g, (x[0], y[0], 0)), Side(g, (x[-1], y[0], 0), EAST), Side(g, (x[-1], y[-1], 0), NORTH), Side(g, (x[0], y[-1], 0), WEST)]
    ring = [(i, j) for i in range(x[0] - 1, x[-1] + 2) for j in range(y[0] - 1, y[-1] + 2) if (i not in x or j not in y) and not closed((i, j, z))]
    for i, j in ring:
        g.put(i, j, z, "oak")
        corner = i not in x and j not in y
        if corner:
            g.put(i, j, z + 1, "brasswork", "wall")
        else:
            out = WEST if i < x[0] else EAST if i > x[-1] else SOUTH if j < y[0] else NORTH
            lay(g, (i, j, z + 1), "dark_oak_trapdoor[facing=?,half=bottom,open=true]", (out + 2) % 4)   # a rail at the edge leaves room to walk
    for s in sides:
        for u in (0, 2, 4):
            if s.cell(u, 1, z)[:2] in ring:
                s.bracket(u, z - 1)
        s.beam(range(5), z)
        s.posts((0, 4), range(z + 1, z + 4))
        for u in (1, 2, 3):
            s.put(u, 0, z + 1, "oxblood")
            for k in (z + 2, z + 3):
                s.put(u, 0, k, "lit", "own")
        s.beam(range(5), z + 4)
    for i, j in seat:
        g.put(i, j, z, "board")
    for i in x[1:-1]:
        for j in y[1:-1]:
            g.put(i, j, z + 4, "board")
    hang(g, (x[2], y[2], z + 3))
    for s in (sides[0], sides[2]):
        s.gable(5, z + 4, "cream", True)
        s.put(2, 0, z + 6, "lit")
    gable_roof(g, range(y[0] - 1, y[-1] + 2), range(x[0] - 1, x[-1] + 2), z + 4, "y", True, "copper_cap", "copper_cap", "brasswork")
    mast = (x[0] - 1, y[0] - 1)
    for k in range(z + 2, z + 10):
        lay(g, (*mast, k), "dark_oak_fence")
    lay(g, (*mast, z + 10), "lightning_rod[facing=up]")
    for i in (1, 2):
        lay(g, (mast[0] - i, mast[1], z + 9), "dark_oak_fence")
    for i, flags in ((1, ("red", "white")), (2, ("white", "yellow", "red"))):
        for k, colour in enumerate(flags):
            lay(g, (mast[0] - i, mast[1], z + 8 - k), f"create:{colour}_sail[facing=?]")


def chimney(g: Blocks, x: range, y: range, z: range, kind: str = "brick") -> list[Cell]:
    """Chimney of one of three kinds. Returns the mouths that smoke; `x` may be one or two blocks wide.

    `brick`: a stack with a stone course and clay pots. `stone`: broad below, one slender shaft above the roof.
    `copper`: a low brick stack that ends in a copper flue with a brass collar.
    """
    top = z.stop

    def course(k: int, what: str, *shape) -> None:
        for i in x:
            for j in y:
                g.put(i, j, k, what, *shape)

    if kind == "stone":
        for k in range(z.start, top - 3):
            course(k, "stone" if noise(k, x[0], 17) > 0.3 else "cobble")
        for i in x[1:]:
            for j in y:
                g.put(i, j, top - 3, "stone", "stairs", EAST)
        for k in range(top - 3, top):
            g.put(x[0], y[0], k, "stone")
        g.put(x[0], y[0], top, "cobble", "wall")
        return [(x[0], y[0], top)]
    if kind == "copper":
        for k in range(z.start, top - 2):
            course(k, "chimney")
        course(top - 2, "stone", "slab")
        g.put(x[0], y[0], top - 2, "brasswork")
        for k in range(top - 1, top + 2):
            lay(g, (x[0], y[0], k), "create:fluid_pipe[down=true,up=true,north=false,south=false,east=false,west=false]")
        return [(x[0], y[0], top + 1)]
    for k in z:
        course(k, "stone" if k == top - 2 else "chimney")
    for i in x:
        for j in y:
            lay(g, (i, j, top), "flower_pot")
    return [(i, j, top) for i in x for j in y]


# --- Inside -------------------------------------------------------------------------------------------


def spiral(g: Blocks, at: Cell, steps: int) -> None:
    """Winding stair in a shaft of 3 x 3 round a post, four up for one turn. It starts at the far right corner, at the level of `at`."""
    x, y, z = at
    ring = [((1, 2), EAST), ((0, 2), None), ((0, 1), NORTH), ((0, 0), None), ((1, 0), WEST), ((2, 0), None), ((2, 1), SOUTH), ((2, 2), None)]
    for s in range(steps):
        (i, j), low = ring[s % 8]
        k = z + s // 2 + 1 if low is not None else z + s // 2 + 1
        if low is None:
            g.put(x + i, y + j, k, "board", "slab", SOUTH, True)
        else:
            g.put(x + i, y + j, k, "board", "stairs", low)


def flight(g: Blocks, x: int, y: int, z: int, rise: int = 4) -> None:
    """Straight stairs that climb away from the street, from the floor at `z`; opens the floor above."""
    for i in range(rise):
        g.put(x, y + i, z + i + 1, "board", "stairs", SOUTH)
    for i in range(rise - 1):   # from the first step on: a head on the second one still reaches back over it
        g.cells.pop((x, y + i, z + rise), None)


def floor(g: Blocks, x: range, y: range, z: int, kind: str = "board") -> None:
    for i in x:
        for j in y:
            g.put(i, j, z, kind)


def clear(g: Blocks, x: range, y: range, z: range) -> None:
    for i in x:
        for j in y:
            for k in z:
                g.cells.pop((i, j, k), None)


def lamp_post(g: Blocks, x: int, y: int, z: int, height: int = 4) -> None:
    g.put(x, y, z, "brasswork", "wall")
    for k in range(1, height):
        lay(g, (x, y, z + k), "dark_oak_fence")
    lay(g, (x, y, z + height), "lantern")
