"""Materials of Solaric ships, added to the shared list of block kinds.

Plate, aged, canvas and amber stand in until the brass plate, red canvas and brass window blocks exist. Create's brass
has no stairs, slab or wall; the dwarven bronze lends them, and stands for brass in the shade. Sails are full blocks of wool until the canvas brings its thin panel.
"""
from ship_parts.block_grid import KINDS, Kind

SOLARIC = {
    "plate": Kind("plate", "create:brass_block", "neutron:riveted_bronze_slab", "neutron:riveted_bronze_stairs", "neutron:riveted_bronze_wall"),
    "storey": Kind("storey", "minecraft:oak_planks", "minecraft:oak_slab", "minecraft:oak_stairs"),   # tower walls
    "glass": Kind("glass", "create:framed_glass"),
    "old_copper": Kind("old_copper", "minecraft:waxed_exposed_cut_copper"),   # large faces; bright copper is for pipes
    "enamel": Kind("enamel", "minecraft:red_concrete"),   # painted spokes
    "dial": Kind("dial", "minecraft:smooth_quartz"),
    "steel": Kind("steel", "create:industrial_iron_block", wall="minecraft:polished_deepslate_wall"),   # her slate iron, cooler than the dwarven riveted iron
    "bright": Kind("bright", "create:brass_block"),   # light brass, only where the eye should go
    "aged": Kind("aged", "neutron:riveted_bronze", "neutron:riveted_bronze_slab", "neutron:riveted_bronze_stairs", "neutron:riveted_bronze_wall"),
    "canvas": Kind("canvas", "minecraft:red_wool"),
    "canvas_seam": Kind("canvas_seam", "minecraft:red_wool"),   # every third row of a sail
    "amber": Kind("amber", "neutron:hearth_window"),
}
KINDS.update(SOLARIC)
