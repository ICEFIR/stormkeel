"""Signs of work for the walls and slabs of a store: chalk tally marks, a kettle, and a board with tongs and gloves.

Boxes in sixteenths as someone in front sees them: x to the right, y up, z towards the viewer from the wall. The models look north.
"""
from __future__ import annotations

from typing import Any

Json = dict[str, Any]
Box = tuple[str, tuple[float, float, float], tuple[float, float, float]]   # texture, from, to
IRON, LIGHT_IRON, DARK, BRONZE = "kettle_iron", "forged_iron", "shell_groove", "shell_bronze"
LEATHER, SHADE, CUFF = "leather", "leather_shade", "leather_cuff"
MARKS = 3   # pictures of chalk marks
TURNS = {"north": (0, 0), "east": (0, 90), "south": (0, 180), "west": (0, 270), "down": (90, 0), "up": (270, 180)}   # lying as a bearing leaves them, their heads are north


def kettle() -> list[Box]:
    return [(DARK, (5, 0, 5), (11, 1, 11)), (IRON, (3, 1, 3), (13, 5, 13)), (IRON, (4, 5, 4), (12, 7, 12)), (LIGHT_IRON, (5, 7, 5), (11, 8, 11)), (BRONZE, (7, 8, 7), (9, 9, 9)),
            (IRON, (13, 2, 7), (14, 4, 9)), (IRON, (14, 3, 7), (15, 6, 9)), (LIGHT_IRON, (15, 5, 7), (16, 7, 9)),   # the spout rises in three steps
            (DARK, (4, 7, 7), (5, 11, 9)), (DARK, (11, 7, 7), (12, 11, 9)), (LIGHT_IRON, (4, 11, 7), (12, 12, 9))]   # its upper edge catches light, or it is lost in a dim store


def board() -> list[Box]:
    out: list[Box] = [("tool_board", (0, 0, 0), (16, 16, 1)), (LIGHT_IRON, (0, 13, 1), (16, 14, 2))]
    out += [(LIGHT_IRON, (x, low, 2), (x + 1, high, 3)) for x, low, high in ((0, 10, 14), (4, 10, 14), (1, 8, 10), (3, 8, 10), (0, 3, 6), (4, 3, 6), (1, 2, 3), (3, 2, 3))]   # two arms and round jaws
    out += [(LIGHT_IRON, (1, 6, 2), (4, 8, 3)), (BRONZE, (2, 6, 3), (3, 7, 3.5))]   # the rivet where they cross
    for x, thumb, line in ((7, 5, 6), (11, 15, 14)):   # gloves hung by their cuffs, thumbs outward, each with a dark line beside the hand
        tip = x + (thumb > x)
        out += [(CUFF, (x, 11, 1), (x + 3, 13, 4)), (SHADE, (x, 10, 1), (x + 3, 11, 3)), (LEATHER, (x, 5, 1), (x + 3, 10, 3)), (LEATHER, (tip, 4, 1), (tip + 2, 5, 3)),
                (SHADE, (line, 6, 1), (line + 1, 10, 2)), (LEATHER, (thumb, 6, 1), (thumb + 1, 9, 3))]
    return out


def model(boxes: list[Box], sunk: float = 0) -> Json:
    """Boxes turned to look north, and lowered onto something that does not fill its space."""
    elements = []
    for texture, (x0, y0, z0), (x1, y1, z1) in boxes:
        w, h, d = x1 - x0, y1 - y0, z1 - z0
        size = {"north": (w, h), "south": (w, h), "east": (d, h), "west": (d, h), "up": (w, d), "down": (w, d)}
        at = (x0 % 8, (16 - y1) % 8)
        faces = {side: {"uv": [min(at[0], 16 - a), min(at[1], 16 - b), min(at[0], 16 - a) + a, min(at[1], 16 - b) + b], "texture": f"#{texture}"} for side, (a, b) in size.items() if not (side == "south" and z0 == 0)}
        elements.append({"from": [16 - x1, y0 - sunk, 16 - z1], "to": [16 - x0, y1 - sunk, 16 - z0], "faces": faces})
    return {"parent": "minecraft:block/block", "textures": {t: f"neutron:block/{t}" for t, _, _ in boxes} | {"particle": f"neutron:block/{boxes[1][0]}"}, "elements": elements}


def chalk(k: int) -> Json:
    """A drawing just off the wall."""
    skin = f"neutron:block/chalk_marks_{k}"
    return {"parent": "minecraft:block/block", "render_type": "minecraft:translucent", "textures": {"marks": skin, "particle": skin}, "elements": [{"from": [0, 0, 15.9], "to": [16, 16, 15.9], "faces": {"north": {"uv": [0, 0, 16, 16], "texture": "#marks"}}}]}


def models(name: str) -> tuple[dict[str, Any], dict[str, Json]]:
    """Blockstate variants, as model, x and y turn, and the models."""
    if name == "chalk_marks":   # the game picks a picture by place
        return {f"facing={f}": [(f"{name}_{k}", *t) for k in range(MARKS)] for f, t in TURNS.items()}, {f"{name}_{k}": chalk(k) for k in range(MARKS)}
    if name == "tool_board":
        return {f"facing={f}": [(name, *t)] for f, t in TURNS.items()}, {name: model(board())}
    return {f"facing={f},sunk={s}": [(f"{name}_{s}", *TURNS[f])] for f in ("north", "east", "south", "west") for s in range(3)}, {f"{name}_{s}": model(kettle(), 4 * s) for s in range(3)}
