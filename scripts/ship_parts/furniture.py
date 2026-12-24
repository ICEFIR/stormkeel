"""Small things that stand in the rooms of a ship: the states a room may use, what they fill, what holds them and their rough colour.

The drawing of a ship (`block_grid`) and the check of her blocks (`build_check`) both read this table. Boxes are in sixteenths of the
cell and are given for a thing that faces south, which is towards -y. The first value of a state is the one it has when nobody says more.
"""
from __future__ import annotations

from typing import NamedTuple

Span = tuple[int, int]
SIDES = ("south", "east", "north", "west")
ALL = (0, 16)
NO = ("false", "true")
DRY = {"waterlogged": ("false",)}   # the game can put it under water, a ship may not


class Piece(NamedTuple):
    states: dict[str, tuple[str, ...]]
    boxes: tuple[tuple[Span, Span, Span], ...]
    held: str = ""          # "floor", "back" or "roof" when it falls off without the block under, behind or above it
    tile: str = "timber"
    body: bool = True       # False when one walks through it: then no wall or fence below or beside it takes notice


CUBE = ((ALL, ALL, ALL),)
AXLE = (ALL, (6, 10), (6, 10))   # of what turns: given along x
CAULDRON_FEET = tuple((x, y, (0, 3)) for a in ((0, 4), (12, 16)) for b in ((0, 4), (12, 16)) for x, y in ((a, (b[0] and 14, b[1] if b[0] else 2)), ((a[0] and 14, a[1] if a[0] else 2), b)))   # an angle in each corner
POT = Piece({}, (((5, 11), (5, 11), (0, 6)),), tile="hoop")
FLAT = Piece({"facing": (*SIDES, "up", "down")} | DRY, ((ALL, (15, 16), ALL),), "back", "oak_dk", False)   # lies on the wall behind it
ROW = {"left": ("true", "false"), "right": ("true", "false")}   # ends of a piece that goes on in its neighbours, as seen from its front
FURNITURE: dict[str, Piece] = {
    "minecraft:red_bed": Piece({"facing": SIDES, "part": ("foot", "head"), "occupied": ("false",)}, ((ALL, ALL, (3, 9)),), tile="banner"),
    "minecraft:campfire": Piece({"facing": SIDES, "lit": ("true", "false"), "signal_fire": ("false",)} | DRY, ((ALL, ALL, (0, 7)),), tile="lamp"),
    "minecraft:water_cauldron": Piece({"level": ("3", "2", "1")}, ((ALL, ALL, (3, 16)), *CAULDRON_FEET), tile="iron_black"),
    "minecraft:brewing_stand": Piece({f"has_bottle_{n}": NO for n in range(3)}, (((1, 15), (1, 15), (0, 2)), ((7, 9), (7, 9), (2, 14))), tile="gilt"),
    "minecraft:chiseled_bookshelf": Piece({"facing": SIDES} | {f"slot_{n}_occupied": NO for n in range(6)}, CUBE),
    "minecraft:white_carpet": Piece({}, ((ALL, ALL, (0, 1)),), "floor", "canvas"),
    "minecraft:rail": Piece({"shape": ("north_south", "east_west", "south_east", "south_west", "north_west", "north_east")} | DRY, ((ALL, ALL, (0, 2)),), "floor", "iron_plate", False),
    "minecraft:powered_rail": Piece({"shape": ("north_south", "east_west", *(f"ascending_{side}" for side in SIDES)), "powered": NO} | DRY, ((ALL, ALL, (0, 2)),), "floor", "gilt", False),
    "minecraft:polished_blackstone_button": Piece({"face": ("floor",), "facing": SIDES, "powered": NO}, (((5, 11), (6, 10), (0, 2)),), "floor", "iron_black", False),
    "minecraft:redstone_block": Piece({}, CUBE, tile="banner"),
    "minecraft:lightning_rod": Piece({"facing": ("up",), "powered": NO} | DRY, (((7, 9), ALL, (7, 9)), ((6, 10), (0, 4), (6, 10))), tile="rust"),
    "minecraft:black_carpet": Piece({}, ((ALL, ALL, (0, 1)),), "floor", "iron_black"),
    "create:copper_valve_handle": Piece({"facing": (*SIDES, "up", "down")} | DRY, (((1, 15), (11, 16), (1, 15)),), "back", "rust"),
    "minecraft:potted_fern": POT, "minecraft:potted_red_tulip": POT,
    "neutron:rune_plate": Piece({"sign": ("bell", "flame", "gear", "helm", "keep", "mountain", "pickaxe", "shield"), "lit": NO,
                                 "orientation": (*(f"{side}_up" for side in SIDES), *(f"up_{side}" for side in SIDES))}, CUBE, tile="iron_plate"),
    "neutron:clock_face": FLAT._replace(states={"facing": (*SIDES, "up", "down"), "hour": tuple(map(str, range(12))), "quarter": tuple(map(str, range(4)))} | DRY, tile="canvas"),
    "create:cogwheel": Piece({"axis": ("x", "y", "z")} | DRY, (((4, 12), (2, 14), (2, 14)), AXLE), tile="gilt"),   # these would turn in the game
    "create:large_cogwheel": Piece({"axis": ("x", "y", "z")} | DRY, (((6, 10), ALL, ALL), AXLE), tile="gilt"),
    "neutron:tool_board": FLAT, "neutron:chalk_marks": FLAT._replace(tile="canvas"),
    "neutron:wood_carving": FLAT._replace(states={"carving": ("ship", "names", "tally"), "facing": (*SIDES, "up", "down")} | DRY),
    "neutron:kettle": Piece({"facing": SIDES, "sunk": ("0", "1", "2")} | DRY, (((3, 13), (3, 13), (0, 12)),), "floor", "iron_black", False),
    "neutron:mugs": Piece({"facing": SIDES, "mugs": ("1", "2", "3"), "sunk": ("0", "1", "2")} | DRY, (((1, 15), (1, 15), (0, 7)),), "floor", "hoop", False),
    "neutron:fae_bookshelf": Piece({"facing": SIDES, "top": ("true", "false"), "closed": NO} | ROW | dict.fromkeys(("first", "second"), ("book", "empty", "crystal")), ((ALL, (5, 16), ALL),), tile="ceramic"),
    "neutron:fae_bench": Piece({"facing": SIDES, "book": NO} | ROW | DRY, ((ALL, ALL, (0, 8)),), tile="ceramic"),
    "neutron:fae_table": Piece({"facing": SIDES, "book": NO} | ROW, ((ALL, ALL, (12, 15)),), tile="ceramic"),
    "neutron:fae_lectern": Piece({"facing": SIDES, "has_book": NO, "powered": ("false",)}, ((ALL, ALL, (0, 2)), ((4, 12), (4, 12), (2, 14)), (ALL, (1, 14), (14, 16))), tile="ceramic"),
    "neutron:crystal_reading_lamp": Piece({"facing": SIDES, "wall": NO, "aside": ("middle", "left", "right")}, (((4, 12), (4, 12), (0, 2)), ((7, 9), (7, 9), (2, 11)), ((3, 13), (3, 13), (11, 16))), "floor", "lamp"),
    "neutron:fae_stair": Piece({"facing": SIDES} | ROW, ((ALL, ALL, (0, 4)), (ALL, (4, 16), (4, 8)), (ALL, (8, 16), (8, 12)), (ALL, (12, 16), (12, 16))), tile="ivory"),
    "neutron:court_ivory_layer": Piece({"half": ("bottom", "top")}, ((ALL, ALL, (0, 1)),), "floor", "ivory"),
    "neutron:pale_ivory_layer": Piece({"half": ("bottom", "top")}, ((ALL, ALL, (0, 1)),), "floor", "ivory"),
    "neutron:fae_chandelier": Piece({"facing": SIDES} | ROW, (((1, 15), (1, 15), ALL),), tile="lamp", body=False, held="roof"),
    "neutron:fae_ring_door": Piece({"facing": SIDES} | ROW, ((ALL, (7, 9), ALL),), tile="gilt", body=False),
    "minecraft:lever": Piece({"face": ("floor",), "facing": SIDES, "powered": NO}, (((5, 11), (4, 12), (0, 3)), ((7, 9), (7, 9), (3, 10))), "floor", "hoop", False),
}


LAMP_ON_WALL = {"middle": (((5, 11), (10, 16), (4, 15)),), "left": (((0, 3), (14, 16), (4, 15)),), "right": (((13, 16), (14, 16), (4, 15)),)}   # beside the middle it hangs partly over the neighbours, which is left out


def fills(plain: str, state: dict[str, str]) -> tuple[tuple[Span, Span, Span], ...]:
    """The boxes of a thing. What lies on a wall may lie on a floor or under a ceiling as well: then its front points `up` or `down`."""
    way, axis = state.get("facing", ""), state.get("axis", "")
    if state.get("wall") == "true":
        return LAMP_ON_WALL[state.get("aside", "middle")]
    if state.get("half") == "top":
        return tuple((x, y, (16 - z[1], 16 - z[0])) for x, y, z in FURNITURE[plain].boxes)
    if axis in ("y", "z"):   # up in the game is z here, and its z runs across the ship
        return tuple((z, y, x) if axis == "y" else (y, x, z) for x, y, z in FURNITURE[plain].boxes)
    if way in ("up", "down"):
        return tuple((x, z, y if way == "down" else (16 - y[1], 16 - y[0])) for x, y, z in FURNITURE[plain].boxes)
    return FURNITURE[plain].boxes


def holder(plain: str, state: dict[str, str]) -> str:
    """The way in which the block lies that holds it, which it falls off without."""
    if state.get("half") == "top" or FURNITURE[plain].held == "roof":
        return "up"
    if FURNITURE[plain].held == "floor" and state.get("wall") != "true":
        return "down"
    return {"up": "down", "down": "up", "north": "south", "south": "north", "east": "west", "west": "east"}[state["facing"]]


def whole(plain: str) -> bool:
    """Whether a thing fills its cell, so that fences join it and lamps hang from it."""
    return FURNITURE[plain].boxes == CUBE
