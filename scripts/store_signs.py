"""Small signs that people live and work here: chalk tally marks, a kettle, a board with tongs and gloves, mugs, and carvings in wood.

Boxes in sixteenths as someone in front sees them: x to the right, y up, z towards the viewer from the wall. The models look north.
"""
from __future__ import annotations

from typing import Any

Json = dict[str, Any]
Box = tuple[str, tuple[float, float, float], tuple[float, float, float]]   # texture, from, to
IRON, LIGHT_IRON, DARK, BRONZE = "kettle_iron", "forged_iron", "shell_groove", "shell_bronze"
LEATHER, SHADE, CUFF = "leather", "leather_shade", "leather_cuff"
MARKS = 3   # pictures of chalk marks
CARVINGS = ("ship", "tally", "names")
# Smooth light takes the corners of a face from the blocks around it. On faces this small, deep inside their space, those are the table below or the
# wall behind, and single faces turn dark with a seam across; so small things take the light of their own space, as the game's own do.
EVEN: Json = {"ambientocclusion": False}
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
    return {"parent": "minecraft:block/block", **EVEN, "textures": {t: f"neutron:block/{t}" for t, _, _ in boxes} | {"particle": f"neutron:block/{boxes[1][0]}"}, "elements": elements}


MUGS = (("pewter", "mug_ale", (4.5, 4.5), 22.5, -1), ("shell_bronze", "", (11, 5.5), -22.5, 1), ("pewter", "mug_empty", (7, 11.5), 0, 1))   # metal, what one sees in it (else foam), its middle, how far it is turned, and the side of its handle


def mugs(count: int, sunk: float) -> Json:
    """One to three mugs with a wide foot, each turned its own way."""
    elements: list[Json] = []
    skins: set[str] = set()
    for metal, inside, (cx, cz), angle, hand in MUGS[:count]:
        parts = [(metal, -2.5, 0, -2.5, 2.5, 1, 2.5), (metal, -2, 1, -2, 2, 6, 2)]
        for near, far, low, high in ((2, 3, 4, 5), (2, 3, 2, 3), (3, 4, 2, 5)):   # the handle
            x0, x1 = sorted((hand * near, hand * far))
            parts.append((metal, x0, low, -0.5, x1, high, 0.5))
        if not inside:   # foam stands over the rim, and some ran down
            parts += [("ale_foam", -1.5, 6, -1.5, 1.5, 7, 1.5), ("ale_foam", -1, 4, -2.5, 0, 6, -2)]
        for texture, x0, y0, z0, x1, y1, z1 in parts:
            size = {"north": (x1 - x0, y1 - y0), "south": (x1 - x0, y1 - y0), "east": (z1 - z0, y1 - y0), "west": (z1 - z0, y1 - y0), "up": (x1 - x0, z1 - z0), "down": (x1 - x0, z1 - z0)}
            faces = {side: {"uv": [4, 0, 4 + w, h], "texture": f"#{texture}"} for side, (w, h) in size.items()}
            if inside and (y0, y1) == (1, 6):
                faces["up"]["texture"] = f"#{inside}"
                skins.add(inside)
            skins.add(texture)
            element = {"from": [cx + x0, y0 - sunk, cz + z0], "to": [cx + x1, y1 - sunk, cz + z1], "faces": faces}
            elements.append(element | ({"rotation": {"origin": [cx, 0, cz], "axis": "y", "angle": angle}} if angle else {}))
    return {"parent": "minecraft:block/block", **EVEN, "textures": {s: f"neutron:block/{s}" for s in sorted(skins)} | {"particle": "neutron:block/pewter"}, "elements": elements}


def cloth() -> Json:
    """A thin cloth in front of the wall, seen from both sides, on a wooden pole that is a little wider."""
    face = {"uv": [0, 1, 16, 16], "texture": "#cloth"}
    pole = {side: {"uv": [0, 0, 16 if side in ("north", "up", "down") else 1, 1], "texture": "#pole"} for side in ("north", "up", "down", "east", "west")}
    return {"parent": "minecraft:block/block", "render_type": "minecraft:cutout", "textures": {"cloth": "neutron:block/crew_cloth", "pole": "neutron:block/tool_board", "particle": "neutron:block/crew_cloth"},
            "elements": [{"from": [0, 0, 15.5], "to": [16, 15, 15.5], "faces": {"north": face, "south": face}}, {"from": [0, 15, 15], "to": [16, 16, 16], "faces": pole}]}


def drawing(name: str) -> Json:
    """A drawing just off the wall."""
    skin = f"neutron:block/{name}"
    return {"parent": "minecraft:block/block", "render_type": "minecraft:translucent", "textures": {"marks": skin, "particle": skin}, "elements": [{"from": [0, 0, 15.9], "to": [16, 16, 15.9], "faces": {"north": {"uv": [0, 0, 16, 16], "texture": "#marks"}}}]}


def models(name: str) -> tuple[dict[str, Any], dict[str, Json]]:
    """Blockstate variants, as model, x and y turn, and the models."""
    if name == "chalk_marks":   # the game picks a picture by place
        return {f"facing={f}": [(f"{name}_{k}", *t) for k in range(MARKS)] for f, t in TURNS.items()}, {f"{name}_{k}": drawing(f"{name}_{k}") for k in range(MARKS)}
    if name == "crew_cloth":
        return {f"facing={f}": [(name, *t)] for f, t in TURNS.items()}, {name: cloth()}
    if name == "wood_carving":
        return {f"carving={c},facing={f}": [(f"{name}_{c}", *t)] for c in CARVINGS for f, t in TURNS.items()}, {f"{name}_{c}": drawing(f"{name}_{c}") for c in CARVINGS}
    if name == "mugs":
        return {f"facing={f},mugs={n},sunk={s}": [(f"{name}_{n}_{s}", *TURNS[f])] for f in ("north", "east", "south", "west") for n in (1, 2, 3) for s in range(3)}, {f"{name}_{n}_{s}": mugs(n, 4 * s) for n in (1, 2, 3) for s in range(3)}
    if name == "tool_board":
        return {f"facing={f}": [(name, *t)] for f, t in TURNS.items()}, {name: model(board())}
    return {f"facing={f},sunk={s}": [(f"{name}_{s}", *TURNS[f])] for f in ("north", "east", "south", "west") for s in range(3)}, {f"{name}_{s}": model(kettle(), 4 * s) for s in range(3)}
