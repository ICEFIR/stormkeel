"""What a render of a ship draws, as `build_check` reads it: one loader for the ships of all three peoples.

The ship's nodes decide what belongs together. Everything between one joint and the next moves as one body and is carried
by the body its joint hangs on; what no joint moves belongs to the hull. A rod or ram, which aims at another body, is a
body of its own with two carriers. Nothing is guessed from names, and nothing is left out: every node that draws something
becomes blocks, a part of a machine, an effect or a fault, and every joint moves something that is drawn. What a ship says of
itself only points at something drawn, and is compared with it: the check measures the drawing, never the words.
"""
from __future__ import annotations

from collections import Counter
from collections.abc import Iterable

import numpy as np

from ship_parts.block_grid import Blocks
from ship_parts.building_checks import as_asked
from ship_parts.block_mesh import BlockMesh
from ship_parts.build_check import CAP, Machine, Moving, Pin, Placed
from ship_parts.clearance import Matter
from ship_parts.koldrun_parts import Ship
from ship_parts.motion import Node, world_matrices
from ship_parts.ship_weight import RoomRule, weigh

QUARTERS = ((1, 0), (0, 1), (-1, 0), (0, -1))  # cosine and sine


def room_rule(data: dict) -> RoomRule:
    return RoomRule(**{k: tuple(v) if isinstance(v, list) else v for k, v in data["weight"].items()})


class Bodies:
    """Which body each node of a ship belongs to. `HULL` carries what no joint moves."""

    HULL = "hull"

    def __init__(self, nodes: Iterable[Node], blocks: Iterable[str], hung: dict[str, tuple[str, str]]) -> None:
        """`blocks` names the meshes that are made of placed blocks, `hung` the nodes held by two others."""
        nodes = list(nodes)
        self.by = {n.name: n for n in nodes}
        if len(self.by) < len(nodes) or self.HULL in self.by:
            raise ValueError(f"nodes need names of their own, and {self.HULL} is taken: {[k for k, n in Counter([self.HULL, *(n.name for n in nodes)]).items() if n > 1]}")
        self.blocks, self.hung = set(blocks), hung
        if unknown := {*hung, *(name for pair in hung.values() for name in pair)} - self.by.keys():
            raise KeyError(f"no such nodes to hang anything on: {sorted(unknown)}")

    def of(self, name: str | None) -> str:
        n = self.by.get(name)
        while n:
            if n.mesh in self.blocks:
                joint = self.joint(n)
                return joint.name if joint and joint.mesh else n.name  # sleeves side by side on one axis are assemblies of their own
            if n.travel or self.links(n):
                return n.name
            n = self.by.get(n.parent)
        return self.HULL

    def joint(self, n: Node | None) -> Node | None:
        while n and not n.travel:
            n = self.by.get(n.parent)
        return n

    def links(self, n: Node) -> bool:
        """Whether a node is held by two bodies: it says so, or it points at another one than it is fixed to, as a rod does and a
        tooth on its wheel does not."""
        if n.name in self.hung:
            return True
        if not n.aim:
            return False
        end = self.by[n.aim]
        return self.of(n.parent) != (end.name if end.travel else self.of(end.parent))


def _refuse_strangers(ship: Ship) -> None:
    """What a ship says about meshes, parts and nodes has to be about her own."""
    used = {n.mesh for n in ship.nodes if n.mesh}
    names, shaped = {n.name for n in ship.nodes}, {n.name for n in ship.nodes if n.mesh}
    for what, said, there in (("meshes that no node draws", {*ship.meshes, *ship.built, *ship.machines}, used), ("meshes that do not exist", used, set(ship.meshes)),
                              ("moving parts that do not exist", ship.moving, set(ship.parts)), ("nodes that hang on two others, but do not exist", ship.hung.keys(), shaped),
                              ("joints that keep apart, but do not exist", {name for pair in ship.apart for name in pair}, {n.name for n in ship.nodes if n.travel}),
                              ("loads, or what they lie on, that are not drawn", {name for pair in ship.loads.items() for name in pair}, shaped),
                              ("pins and eyes that are not drawn", {name for pin in ship.pins for name in pin[:2]}, shaped)):
        if strange := sorted(said - there):
            raise KeyError(f"{what}: {strange[:6]}")
    for n in ship.nodes:
        if wrong := {k for k in (n.parent, n.aim) if k} - names:
            raise KeyError(f"{n.name} hangs on or aims at {sorted(wrong)}, which do not exist")
        if (n.slide is not None or n.axis and not n.aim) and not n.travel:
            raise ValueError(f"{n.name} {'slides' if n.slide is not None else 'turns'}, but has no travel")
        if n.slide is not None and not any(n.slide):
            raise ValueError(f"{n.name} slides nowhere")
    if strange := {k: v for k, v in ship.travel.items() if k not in {n.travel for n in ship.nodes} or not v[0] <= 0 <= v[1]}:
        raise ValueError(f"travel of no joint, or without the pose at rest: {strange}")
    if both := sorted(ship.built.keys() & ship.machines.keys()):
        raise ValueError(f"placed blocks and parts of a machine at once: {both[:6]}")


def placed(ship: Ship, data: dict, name: str) -> Placed:
    _refuse_strangers(ship)
    ship.merged()   # refuses parts that share a cell
    out = Placed(name, cap=min(CAP, data.get("limit", CAP)))
    whole = lambda cell: tuple(int(c) if c == int(c) else float(c) for c in cell)
    here, owner, rest = Blocks(), {}, Blocks()
    for part, g in ship.parts.items():
        if part in ship.moving:
            rest.place(g)
        else:
            here.place(g, over=True)   # one part may be let into another, which `merged` has looked at
            owner |= dict.fromkeys(g.cells, part)
    as_asked(getattr(ship, "asked", []), here)
    out.blocks = [(whole(c), state, owner[c]) for c, state in here.states().items()] + [(whole(c), state, "line") for c, state in ship.lines.items()]
    fitted = {whole(c): v for c, v in getattr(ship, "fitted", {}).items()}
    if twice := fitted.keys() & {c for c, _, _ in out.blocks}:
        raise ValueError(f"{fitted[min(twice)][1]} sets a block at {min(twice)}, where one stands already")
    out.blocks += [(c, state, room) for c, (state, room) in fitted.items()]
    out.glow = {whole(c): level for c, level in getattr(ship, "glow", {}).items()}
    full = {c for c, _, _ in out.blocks} | {whole(c) for c in rest.states()}
    if wrong := next((f"the light at {c} lies in a block" for c in out.glow if c in full), None) or next((f"the light at {c} has the level {n}, and the game knows 1 to 15" for c, n in out.glow.items() if n not in range(1, 16)), None):
        raise ValueError(wrong)
    out.feet = {whole(c): v for c, v in getattr(ship, "feet", {}).items()}
    out.carried = {part: whole(foot) for part, foot in getattr(ship, "carried", {}).items()}
    looks, world = {whole(c): s for c, s in rest.states().items()}, world_matrices(ship.nodes, {})
    bodies = Bodies(ship.nodes, ship.built, ship.hung)
    moving: dict[str, Moving] = {}
    matter: dict[str, Matter] = {}

    def body(n: Node) -> str:
        key = bodies.of(n.name)
        if key != Bodies.HULL and key not in moving:
            own = bodies.by[key]
            joint = own if bodies.links(own) else bodies.joint(own)
            moving[key] = Moving(key, Bodies.HULL, "link" if bodies.links(own) else ("piston" if joint.slide else "bearing") if joint else "", {}, by=joint.name if joint else "")
        return key

    for n in ship.nodes:
        if not n.mesh:
            continue
        mesh, m = ship.meshes[n.mesh], world[n.name]
        out.drawn.append(n.name)
        if n.effect:
            out.effects[n.name] = mesh
        elif not mesh.materials():
            out.wrong.append(f"{n.name}: its mesh {n.mesh} draws nothing")
            out.judged.append(n.name)
        elif n.mesh in ship.built:
            out.judged.append(n.name)
            shown, wrong = _stands(ship.built[n.mesh], m)
            if wrong:
                out.wrong.append(f"{n.name}: its blocks stand askew at rest")
            elif not _alike(mesh, ship.built[n.mesh]):
                out.wrong.append(f"{n.name}: its mesh {n.mesh} does not show the blocks it stands for, in their places")
            cells = moving[body(n)].blocks
            for cell, state in ((whole(np.round(c, 6)), s) for c, s in shown.items()):  # joined as it is drawn, by itself
                if (there := looks.pop(cell, None)) != state:
                    out.wrong.append(f"{n.name}: draws {state} at {cell}, where {there or 'nothing'} is placed")
                else:
                    cells[cell] = state
        elif n.mesh in ship.machines:
            if n.mesh not in matter:
                matter[n.mesh] = Matter.of(mesh, n.mesh)
            out.machines.append(Machine(n.name, ship.machines[n.mesh], matter[n.mesh].moved(m), body(n), list(mesh.made)))
        else:
            out.loose.append((n.name, mesh))

    driven = {b.by for b in moving.values()}

    def carrier(name: str | None) -> str:
        """What a node belongs to: a drawn body, or a joint without a shape of its own, which stands for all that it moves."""
        while n := bodies.by.get(name):
            if (key := bodies.of(name)) in moving:
                return key
            if n.name in driven or n.travel or bodies.links(n):
                return n.name
            name = n.parent
        return Bodies.HULL

    for name in (name for pair in ship.hung.values() for name in pair):
        if carrier(name) == Bodies.HULL and not bodies.by[name].mesh:
            raise ValueError(f"nothing can hang on {name}, of which nothing is drawn")
    for b in moving.values():
        joint = bodies.by[b.by or b.name]
        near, far = ship.hung.get(b.name, (joint.parent, joint.aim))
        b.parent = carrier(near)
        if b.joint == "link":
            b.far = carrier(far)
    fixed = {b.name: b.parent for b in moving.values()}   # what each joint is fixed to, also where a load lies on something else
    for load, under in ship.loads.items():
        b = moving.get(bodies.of(load))
        if b is None or b.joint == "link":
            raise ValueError(f"{load} is no load: {'it is part of the hull' if b is None else 'it is held at two ends'}")
        b.joint, b.parent = "load", carrier(under)
    # Joints without a shape may follow each other, along and across, up to one that moves one assembly, and nothing else: then all are one hold,
    # and that assembly itself has to touch what the first joint is fixed to. It is looked for when all is known that hangs or lies on it,
    # under the name of the assembly or that of its joint.
    bare = {n.name: carrier(n.parent) for n in ship.nodes if n.travel and n.name not in moving and n.name not in driven and not bodies.links(n)}
    holds = {b.name: {fixed[b.name], b.parent, b.far} for b in moving.values()}
    for joint in list(bare):
        while joint in bare and (before := bare[joint]) in bare and [j for j, on in bare.items() if on == before] == [joint] and not any(before in held for held in holds.values()):
            bare[joint] = bare.pop(before)
            driven.add(before)
    for joint, before in bare.items():
        riders = [b for b in moving.values() if joint in holds[b.name]]
        if len(riders) != 1 or riders[0].joint == "link" or before in bare:
            continue
        own = {riders[0].name, riders[0].by}
        if any(own & held for name, held in holds.items() if name != riders[0].name) or any(on in {joint, *own} for on in bare.values()):
            continue
        driven.add(joint)
        if riders[0].joint != "load":
            riders[0].parent = before
    out.wrong += [f"{n.name}: a joint that moves nothing drawn, so nothing says what it hangs on" for n in ship.nodes if (n.travel or bodies.links(n)) and n.name not in driven]
    for pin, eye, axis in ship.pins:
        m, turner = world[pin], bodies.by[pin]
        at, way = m[:3, 3], m[:3, "xyz".index(axis)]
        while turner and not (turner.travel or turner.aim):
            turner = bodies.by.get(turner.parent)
        turns = bool(turner and turner.slide is None and carrier(turner.parent) == bodies.of(eye))   # in the eye of what its joint is fixed to
        if turns:
            j = world[turner.name]
            about = j[:3, "xyz".index(turner.axis or "x")]
            turns = bool(np.allclose(np.cross(about, way), 0, atol=1e-6))
            at, way = (j[:3, 3], about) if turns else (at, way)   # the line comes from the joint, wherever the pin's own middle is
        out.pins.append(Pin(pin, eye if bodies.by[eye].mesh in ship.machines else bodies.of(eye), tuple(at.tolist()), tuple(way.tolist()), turns))
    out.moving = list(moving.values())
    out.wrong += [f"{state} at {c} is placed for a moving part, but no joint draws it" for c, state in looks.items()]
    if "weight" in data:
        out.planned = sum(r["total"] - r["placed"] for r in weigh(ship.parts, room_rule(data)).values())
    return out


def _grid(built: Blocks | tuple[Blocks, tuple[float, float, float]]) -> tuple[Blocks, tuple[float, float, float]]:
    """The blocks behind a mesh, and how far they were moved to its pivot. A grid without an offset lies about its pivot."""
    return built if isinstance(built, tuple) else (built, (0.0, 0.0, 0.0))


def _alike(mesh: BlockMesh, built: Blocks | tuple[Blocks, tuple[float, float, float]]) -> bool:
    """Whether a mesh is that of a grid, block by block and in the same place."""
    grid, by = _grid(built)
    own = grid.mesh().moved(by)
    key = lambda m: sorted(tuple(np.round([*s.min((0, 1)), *s.max((0, 1))], 6).tolist()) for s in m.solids)
    return Counter(mesh.made) == Counter(own.made) and key(mesh) == key(own)


def _stands(built: Blocks | tuple[Blocks, tuple[float, float, float]], m: np.ndarray) -> tuple[dict, bool]:
    """The blocks behind a mesh where its node puts them, and whether they stand askew there."""
    grid, by = _grid(built)
    turn, up, flip = m[:3, :3], m[2, 2] < 0, np.linalg.det(m[:3, :3]) * m[2, 2] < 0
    n = round(np.degrees(np.arctan2(turn[1, 0], turn[0, 0])) / 90) % 4
    c, s = QUARTERS[n]
    if not np.allclose(turn, np.array([(c, -s, 0), (s, c, 0), (0, 0, 1)]) @ np.diag((1, -1 if flip else 1, -1 if up else 1))):
        return {}, True
    grid = grid.upended() if up else grid
    out = Blocks()
    out.place(grid.mirrored() if flip else grid, tuple((turn @ by + m[:3, 3]).tolist()), n)
    return out.states(), False
