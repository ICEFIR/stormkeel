"""Materials of Solaric ships, added to the shared list of block kinds."""
from ship_parts.block_grid import KINDS, Kind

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
    "glass": Kind("glass", "minecraft:glass"),   # before the works
    "dial": Kind("dial", "minecraft:smooth_quartz"),
}
KINDS.update(SOLARIC)
