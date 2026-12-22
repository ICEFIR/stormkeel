"""Materials of Solaric ships, added to the shared list of block kinds.

Plate, aged, canvas and amber stand in until the brass plate, red canvas and brass window blocks exist. Create's brass
has no stairs, slab or wall, so nothing may ask for them; the dwarven bronze stands in for brass in the shade. A sail is drawn as a full block; Create's own is thinner.
"""
from ship_parts.block_grid import KINDS, Kind

SOLARIC = {
    "plate": Kind("plate", "create:brass_block"),
    "aged": Kind("aged", "neutron:riveted_bronze", "neutron:riveted_bronze_slab", "neutron:riveted_bronze_stairs", "neutron:riveted_bronze_wall"),
    "canvas": Kind("canvas", "minecraft:red_wool"),
    "sail": Kind("sail", "create:red_sail[facing=up]"),
    "amber": Kind("amber", "neutron:hearth_window"),
}
KINDS.update(SOLARIC)
