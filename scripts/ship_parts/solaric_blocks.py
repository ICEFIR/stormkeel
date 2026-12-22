"""Materials of Solaric ships, added to the shared list of block kinds."""
from ship_parts.block_grid import KINDS, SOUTH, Kind
from ship_parts.named_blocks import Named

SOLARIC = {
    "plate": Kind("plate", *(f"neutron:brass_plate{shape}" for shape in ("", "_slab", "_stairs", "_wall"))),
    "aged": Kind("aged", *(f"neutron:riveted_bronze{shape}" for shape in ("", "_slab", "_stairs", "_wall"))),   # brass in the shade
    "bright": Kind("bright", "create:brass_block"),   # light brass, only where the eye should go
    "steel": Kind("steel", "create:industrial_iron_block", wall="minecraft:polished_deepslate_wall"),   # slate iron, cooler than the dwarven riveted iron
    "old_copper": Kind("old_copper", "minecraft:waxed_exposed_cut_copper"),   # large faces; bright copper is for pipes
    "storey": Kind("storey", "minecraft:oak_planks", "minecraft:oak_slab", "minecraft:oak_stairs"),   # tower walls
    "canvas": Kind("canvas", "neutron:red_canvas", "neutron:red_canvas_slab"),
    "canvas_seam": Kind("canvas_seam", "neutron:red_canvas_seam[axis=x]"),   # every third row of a sail
    "amber": Kind("amber", "neutron:brass_window"),
    "enamel": Kind("enamel", "minecraft:red_concrete"),   # painted spokes
    "dial": Kind("dial", "minecraft:smooth_quartz"),
}
KINDS.update(SOLARIC)


def least(what: str, low: int = 1, **sizes: float) -> None:
    """Refuse sizes that are too small to build anything from."""
    for name, size in sizes.items():
        if size < low:
            raise ValueError(f"{what}: {name} is {size}, and must be at least {low}")


class Drawn(Named):
    """Named blocks with one feature at a time in hand: whatever is put belongs to it, until the next one is taken up.

    Every feature must leave a block that can be seen. Take it up before the loop that draws it, so that a loop which
    runs zero times is noticed too."""

    now = ""

    def feature(self, name: str) -> "Drawn":
        self.needed.add(name)
        self.now = name
        return self

    def put(self, x: int, y: int, z: int, kind: str, shape: str = "cube", facing: int = SOUTH, top: bool = False) -> None:
        super().put(x, y, z, kind, shape, facing, top)
        self.owner[x, y, z] = self.now
