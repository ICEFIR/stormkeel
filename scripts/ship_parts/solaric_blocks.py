"""Materials of Solaric ships, added to the shared list of block kinds."""
from ship_parts import forged
from ship_parts.block_grid import AIR, KINDS, LANTERNS, Block, Blocks, Cell, Kind
from ship_parts.named_blocks import Named

SOLARIC = {
    "plate": Kind("plate", *(f"neutron:brass_plate{shape}" for shape in ("", "_slab", "_stairs", "_wall"))),
    "aged": Kind("aged", *(f"neutron:riveted_bronze{shape}" for shape in ("", "_slab", "_stairs", "_wall"))),   # brass in the shade
    "bright": Kind("bright", "create:brass_block"),   # light brass, only where the eye should go
    "steel": Kind("steel", "create:industrial_iron_block", wall="minecraft:polished_deepslate_wall"),   # slate iron, cooler than the dwarven riveted iron
    "old_copper": Kind("old_copper", "minecraft:waxed_exposed_cut_copper"),   # large faces; bright copper is for pipes
    "storey": Kind("storey", "minecraft:oak_planks", "minecraft:oak_slab", "minecraft:oak_stairs"),   # tower walls
    "canvas": Kind("canvas", "neutron:red_canvas", "neutron:red_canvas_slab"),
    "canvas_seam": Kind("canvas_seam", "neutron:red_canvas_seam[axis=?]"),   # every third row of a sail; its seam runs along its facing
    "amber": Kind("amber", "neutron:brass_window"),
    "enamel": Kind("enamel", "minecraft:red_concrete"),   # painted spokes
    "clear_glass": Kind("clear_glass", "minecraft:glass"),
    "sticker": Kind("sticker", "create:sticker[facing=up]"),   # lets go of its load at a pulse of redstone
    "pale_bricks": Kind("pale_bricks", "minecraft:stone_bricks"),
    "dark_bricks": Kind("dark_bricks", "minecraft:deepslate_bricks"),   # behind dark machinery
    "machine_foot": Kind("plate", other="neutron:machine_foot[facing=?]"),   # carries a machine of moving parts
    "brass_lantern": Kind("lamp", other="neutron:brass_lantern"),   # amber as her windows
    "brass_bars": Kind("trim", other="create:brass_bars"),   # a slim rail
    "white_wool": Kind("canvas", "minecraft:white_wool"),
    "copper_pan": Kind("copper", slab="minecraft:waxed_cut_copper_slab"),   # a wide copper pan on a stove
    "straw": Kind("ochre", "minecraft:hay_block[axis=?]"), "melon": Kind("leaf", "minecraft:melon"), "pumpkin": Kind("ochre", "minecraft:pumpkin"),
    **{f"pegged {wood}": Kind(tile, *(f"neutron:pegged_{wood}{shape}" for shape in ("", "_slab", "_stairs"))) for wood, tile in (("spruce", "plank"), ("dark_oak", "oak_dk"), ("oak", "storey"))},   # her planking, see `forged.pegged`
    "dial": Kind("dial", "minecraft:smooth_quartz"),
}
SOLARIC |= {k: Kind(k, f"neutron:forged_steel[temper={k.split()[1]}]") for k in (f"forged_steel {t}" for t in forged.TEMPER)}
SOLARIC |= {k: Kind(k, f"neutron:{k}") for k in ("forged_brass", "forged_bronze", "forged_dark_brass", "bolted_steel")}
SOLARIC |= {k: Kind(k, f"neutron:{k}[axis=?]") for k in ("steel_hoop", "brass_hoop")}
SOLARIC |= {f"{s} {k}": Kind(f"{s} {k}", f"neutron:{s}[plank={k}]") for s in ("brass_strake", "steel_strake", "dark_brass_strake") for k in ("run", "butt", "up_run", "up_butt")}
SOLARIC |= {f"cog_crest {n}{way}": Kind(f"cog_crest {n}{way}", f"neutron:cog_crest[facing={way.strip() or '?'},part={n}]") for n in range(forged.CREST ** 2) for way in ("", " up")}
if taken := KINDS.keys() & SOLARIC.keys():   # another people's houses would change with ours
    raise ValueError(f"other blocks go by these names already: {sorted(taken)}")
KINDS.update(SOLARIC)


def least(what: str, low: int = 1, **sizes: float) -> None:
    """Refuse sizes that are too small to build anything from."""
    for name, size in sizes.items():
        if size < low:
            raise ValueError(f"{what}: {name} is {size}, and must be at least {low}")


SEEN_THROUGH = {"fence", *LANTERNS, "chain", "bars", "brass_bars"}


class Drawn(Named):
    """Named blocks with one feature at a time in hand: whatever is put belongs to it, until the next one is taken up.

    Every feature must leave a block that can be seen; take it up before the loop that draws it, so that a loop which runs
    zero times is noticed too. A `whole` feature, such as a door or a flight of steps, must keep every block of it. Glass
    that is given a `view` must have air before it, and a lantern something that holds it. `check` proves all four, in the
    drawing and again in the finished ship, where both sides are there."""

    now = ""

    def __init__(self, exclusive: bool = False) -> None:
        super().__init__(exclusive)
        self.entire: set[str] = set()
        self.kept: dict[Cell, tuple[str, Block]] = {}      # what was drawn of whole features, whatever happened to it later
        self.views: dict[Cell, tuple[str, Cell, int, bool]] = {}   # glass: its feature, the way out and how many cells must be free

    def feature(self, name: str, whole: bool = False) -> "Drawn":
        self.needed.add(name)
        self.now = name
        if whole:
            self.entire.add(name)
        return self

    def put(self, x: int, y: int, z: int, kind: str, shape: str = "cube", facing: int | None = None, top: bool = False) -> None:
        super().put(x, y, z, kind, shape, facing, top)
        self.owner[x, y, z] = self.now
        if self.now in self.entire and kind != "air":
            self._keep((x, y, z), (self.now, self.cells[x, y, z]))

    def _keep(self, cell: Cell, block: tuple[str, Block]) -> None:
        """Remember a block of a whole feature. No second one may want the same place."""
        if self.kept.get(cell, block) != block:
            raise ValueError(f"the {block[0]} and the {self.kept[cell][0]} both need the place at {cell}")
        self.kept[cell] = block

    def view(self, glass: Cell, way: Cell, far: int = 2, open_: bool = False) -> None:
        """Nothing solid may stand before this block; before a door, which is `open_`, nothing at all."""
        self.views[glass] = self.now, way, far, open_

    def place(self, other: Blocks, at: Cell = (0, 0, 0), turns: int = 0, over: bool = False) -> None:
        super().place(other, at, turns, over)
        if isinstance(other, Drawn):
            if turns % 4 and (other.kept or other.views):
                raise ValueError("a drawing with whole features or views is placed as it is, not turned")
            move = lambda c: (c[0] + at[0], c[1] + at[1], c[2] + at[2])
            self.entire |= other.entire
            for c, k in other.kept.items():
                self._keep(move(c), k)
            self.views |= {move(c): v for c, v in other.views.items()}

    def mirrored(self) -> "Drawn":
        named, g = super().mirrored(), Drawn(self.exclusive)
        g.cells, g.owner, g.needed, g.entire = named.cells, named.owner, named.needed, set(self.entire)
        over = lambda c: (c[0], -c[1] - 1, c[2])
        whole = Blocks()
        whole.cells = {c: b for c, (_, b) in self.kept.items()}
        turned = whole.mirrored().cells
        g.kept = {over(c): (name, turned[over(c)]) for c, (name, _) in self.kept.items()}
        g.views = {over(c): (name, (way[0], -way[1], way[2]), *more) for c, (name, way, *more) in self.views.items()}
        return g

    def check(self, within: Blocks | None = None) -> None:
        super().check(within)
        cells, wrong = (within or self).cells, []
        there = lambda c: cells.get(c, AIR)
        lost: dict[str, list[Cell]] = {}
        for c, (name, b) in self.kept.items():
            if there(c) != b:
                lost.setdefault(name, []).append(c)
        wrong += [f"{name} has lost {len(at)} of its blocks, such as the one at {at[0]}" for name, at in lost.items()]
        for c, (name, way, far, open_) in self.views.items():
            for n in range(1, far + 1):
                b = there(tuple(p + n * q for p, q in zip(c, way)))
                if b is not AIR and (open_ or b.kind not in SEEN_THROUGH):
                    wrong.append(f"{name}: {b.kind} stands before the {'door' if open_ else 'glass'} at {c}")
                    break
        for (x, y, z), b in self.cells.items():
            if b is not AIR and b.kind in LANTERNS and there((x, y, z)) == b and there((x, y, z + 1 if b.top else z - 1)) is AIR:
                wrong.append(f"the lantern at {(x, y, z)} {'hangs' if b.top else 'stands'} on nothing")
        if wrong:
            raise ValueError("; ".join(wrong[:4]))


def adrift(g: Blocks) -> set[Cell]:
    """Blocks that no chain of neighbours joins to the largest piece."""
    left, pieces = {c for c, b in g.cells.items() if b is not AIR}, []
    while left:
        todo = [left.pop()]
        piece = set(todo)
        while todo:
            x, y, z = todo.pop()
            for n in ((x + 1, y, z), (x - 1, y, z), (x, y + 1, z), (x, y - 1, z), (x, y, z + 1), (x, y, z - 1)):
                if n in left:
                    left.remove(n)
                    piece.add(n)
                    todo.append(n)
        pieces.append(piece)
    return set().union(*sorted(pieces, key=len)[:-1])


def both(g: Blocks, x: tuple[int, int], d: tuple[int, int], z: tuple[int, int], kind: str, shape: str = "cube", top: bool = False) -> None:
    """A box to port and its image to starboard; d counts blocks from the centreline."""
    g.fill(x, (-d[1], -d[0]), z, kind, shape, top=top)
    g.fill(x, d, z, kind, shape, top=top)
