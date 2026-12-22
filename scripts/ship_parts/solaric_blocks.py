"""Materials of Solaric ships, added to the shared list of block kinds.

Plate, aged, canvas and amber stand in until the brass plate, red canvas and brass window blocks exist. Create's brass
has no stairs, slab or wall, so nothing may ask for them; the dwarven bronze stands in for brass in the shade. Sails are full blocks of wool until the canvas brings its thin panel.
"""
from ship_parts.block_grid import KINDS, Kind

SOLARIC = {
    "plate": Kind("plate", "create:brass_block"),
    "aged": Kind("aged", "neutron:riveted_bronze", "neutron:riveted_bronze_slab", "neutron:riveted_bronze_stairs", "neutron:riveted_bronze_wall"),
    "canvas": Kind("canvas", "minecraft:red_wool"),
    "amber": Kind("amber", "neutron:hearth_window"),
}
KINDS.update(SOLARIC)
