"""Dwarven furniture: every state of a block has its model, the boxes keep to the game's limits, and the numbers told twice agree."""
from __future__ import annotations

from itertools import combinations, product
import json
from pathlib import Path
import re
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))

import chains
import dwarven_furniture as dwarven
import fae_flora
from ship_parts.build_check import WAYS, beside, pieces, pierced, read, torn, unheld
from ship_parts.furniture import DWARVEN, FURNITURE, fills
from ship_parts.game_textures import GameFiles
from ship_parts.room_light import shines

JAVA = ROOT / "common/src/main/java/dev/projectneutron/neutron/dwarven"
UNSEEN = {"occupied", "waterlogged"}   # states that look alike


class DwarvenFurnitureTest(unittest.TestCase):
    def test_it_writes_what_it_checks_and_nothing_of_others(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "assets-src").mkdir()
            for _ in range(2):
                fae_flora.write(root)
                dwarven.write(root)
            self.assertEqual(fae_flora.check(root) + dwarven.check(root), [])

    def test_models_fit_the_game(self) -> None:
        for name, model in dwarven.models().items():
            if "elements" not in model:
                continue   # a shape of the game
            self.assertLessEqual(len(model["elements"]), 96, name)
            for e in model["elements"]:
                self.assertTrue(all(-16 <= a < b <= 32 for a, b in zip(e["from"], e["to"])), f"{name}: {e}")
                self.assertTrue(all(0 <= u <= 16 for face in e["faces"].values() for u in face["uv"]), f"{name}: {e}")

    def test_every_picture_has_32_pixels(self) -> None:
        for name, rows in dwarven.pictures().items():
            self.assertEqual({len(rows), *map(len, rows)}, {32}, name)

    def test_every_state_is_drawn_and_every_model_is_used(self) -> None:
        used = set()
        for name in dwarven.NAMES:
            states = {k: v for k, v in FURNITURE[f"neutron:{name}"].states.items() if k not in UNSEEN}
            wanted = {",".join(sorted(f"{k}={v}" for k, v in zip(states, some))) for some in product(*states.values())}
            drawn = dwarven.files()[f"assets/neutron/blockstates/{name}.json"]["variants"]
            told = {",".join(sorted(key.split(","))): [one["model"].rpartition("/")[2] for one in (use if isinstance(use, list) else [use])] for key, use in drawn.items()}
            self.assertEqual(wanted, {key for key in told if "facing=up" not in key and "facing=down" not in key}, name)
            used |= {model for some in told.values() for model in some}
        self.assertEqual(used, set(dwarven.models()))

    def test_every_state_of_a_ship_can_be_drawn(self) -> None:
        """With all that `build_check` says of it, also what does not change the look."""
        files = GameFiles([])
        for name, piece in DWARVEN.items():
            for some in product(*piece.states.values()):
                state = f"{name}[{','.join(f'{k}={v}' for k, v in zip(piece.states, some))}]"
                self.assertEqual(files.resolve(state)[1] | dict(zip(piece.states, some)), files.resolve(state)[1], state)
                self.assertTrue(files._entry(name, files.resolve(state)[1]), state)

    def test_a_bare_name_means_what_the_game_places(self) -> None:
        """The first look of each block as Java registers it, for the drawing, the check and the light."""
        java = JAVA.parent
        rows, stands = ["reading/RowBlock.java"], ["block/OrnamentBlock.java", "block/StandingBlock.java"]
        places = {"dwarven_bench": ["reading/RowSeat.java"], "keepsake": [*stands, "dwarven/KeepsakeBlock.java"], "iron_stove": ["dwarven/IronStoveBlock.java"], "stove_pipe": ["dwarven/StovePipeBlock.java"], "dark_oak_bookshelf": rows, "dark_iron_lantern": ["dwarven/IronLanternBlock.java"],
                  "sea_chart": [*stands, "dwarven/SeaChartBlock.java"], "shell_trophy": ["dwarven/ShellTrophyBlock.java"], "wheel_lamp": ["dwarven/NinePartBlock.java"], "mountain_banner": ["dwarven/NinePartBlock.java", "dwarven/HallBannerBlock.java"],
                  "coat_hooks": [*rows, "Hooks"], "wall_shelf": [*rows, "Shelf"]}
        told = {name: {} for name in places}
        for name, files in places.items():
            for file in files:
                text = (java / "dwarven/WallRowBlock.java").read_text().partition(f"class {file} ")[2] if ".java" not in file else (java / file).read_text()
                line = re.search(r"registerDefaultState\((.*)\);", text)[1]
                told[name] |= {key.lower(): value.rpartition(".")[2].lower() for key, value in re.findall(r"setValue\((?:\w+\.)?(\w+), ([\w.]+)\)", line)}
        # said in a loop, or by the game's own bed and barrel
        told |= {"dwarven_carpet": {}, "dwarven_stool": {}, "dwarven_table": {"axis": "x"} | dict.fromkeys(("north", "east", "south", "west"), "false"), "sea_chest": {"facing": "north", "open": "false"}} | {f"{wool}_bunk_bed": {"facing": "north", "part": "foot", "occupied": "false"} for wool in dwarven.WOOL}
        self.assertEqual({f"neutron:{name}" for name in told}, set(DWARVEN))
        files = GameFiles([])
        for name, state in told.items():
            name = f"neutron:{name}"
            self.assertEqual({k: files.resolve(name)[1][k] for k in DWARVEN[name].states}, {k: state.get(k, "false") for k in DWARVEN[name].states}, name)
            self.assertEqual({k: read(name)[2][k] for k in DWARVEN[name].states}, {k: state.get(k, "false") for k in DWARVEN[name].states}, name)

    def test_a_keepsake_stands_on_a_table_as_in_the_game(self) -> None:
        table, low = "neutron:dwarven_table", "neutron:keepsake[sunk=1]"
        self.assertEqual(unheld({(0, 0, 0): table, (0, 0, 1): low}), [])
        self.assertEqual(unheld({(0, 0, 1): low}), [(0, 0, 1)])
        self.assertEqual(unheld({(0, 0, 0): table, (0, 0, 1): "neutron:keepsake"}), [(0, 0, 1)])

    def test_the_ship_check_misses_no_part_of_a_whole(self) -> None:
        """Each thing of several blocks passes as the game makes it, turned any way, and fails without any one of its parts."""
        things = {}
        clock = ("north", "east", "south", "west")
        for n, way in enumerate(clock):
            right, left, back = clock[n - 1], clock[(n + 1) % 4], clock[(n + 2) % 4]
            step = lambda cell, side, by=1: beside(cell, WAYS[side][0], WAYS[side][1] * by)
            things[f"bed {way}"] = {(0, 0, 0): f"neutron:red_bunk_bed[facing={way},part=foot]", step((0, 0, 0), way): f"neutron:red_bunk_bed[facing={way},part=head]"}
            things[f"chart {way}"] = {(0, 0, 0): f"neutron:sea_chart[facing={way},left=true,right=false,sunk=1]", step((0, 0, 0), right): f"neutron:sea_chart[facing={way},left=false,right=true,sunk=1]"}
            things[f"banner {way}"] = {step(step((0, 0, 5), right, a - 1), "down", b - 1): f"neutron:mountain_banner[facing={way},across={a},along={b}]" for a, b in dwarven.PARTS}
        things["wheel"] = {step(step((0, 0, 0), "east", a - 1), "south", b - 1): f"neutron:wheel_lamp[across={a},along={b}]" for a, b in dwarven.PARTS}
        for name, cells in things.items():
            self.assertEqual(torn(cells), [], name)
            for gone in cells:
                self.assertTrue(torn({c: s for c, s in cells.items() if c != gone}), f"{name} without {gone}")
        self.assertEqual(torn({(0, 0, 0): "neutron:sea_chart[facing=north,left=true,right=true]"}), [])
        self.assertEqual(torn({(0, 0, 0): "neutron:sea_chart[left=false,sunk=1]", (1, 0, 0): "neutron:sea_chart[right=false,sunk=0]"}), [(0, 0, 0), (1, 0, 0)])   # over a step
        for bed in ("minecraft:red_bed", "minecraft:white_bed", "neutron:red_bunk_bed"):   # north when nobody says more, as in the game
            self.assertEqual(torn({(0, 0, 0): bed, (0, 1, 0): f"{bed}[part=head]"}), [], bed)
            self.assertEqual(len(torn({(0, 0, 0): bed, (0, -1, 0): f"{bed}[part=head]"})), 2, bed)

    def test_nothing_stands_in_the_head_of_a_shell(self) -> None:
        shell = "neutron:shell_trophy[facing=north]"
        self.assertEqual(pierced({(0, 0, 0): shell}), [])
        self.assertEqual(pierced({(0, 0, 0): shell, (0, 0, 2): "neutron:holdstone_bricks"}), [])
        for over in ("neutron:holdstone_bricks", "neutron:wall_shelf[facing=north]", "neutron:round_rim[facing=north,mirrored=false,piece=0,waterlogged=false]"):
            self.assertEqual(pierced({(0, 0, 0): shell, (0, 0, 1): over}), [((0, 0, 0), (0, 0, 1))], over)

    def test_a_table_has_a_leg_at_each_free_corner(self) -> None:
        for open_ in dwarven.TABLES:
            legs = sum(b.skin == "post" for b in dwarven.table(open_))
            self.assertEqual(legs, sum(a in open_ and b in open_ for a, b in product(("front", "back"), ("left", "right"))), open_)

    def test_a_turned_table_joins_the_neighbour_it_names(self) -> None:
        """Turned by 90 degrees the north side of a model looks east."""
        turn = {"north": "east", "east": "south", "south": "west", "west": "north"}
        front = {"front": "north", "back": "south", "left": "east", "right": "west"}
        for key, use in dwarven.files()["assets/neutron/blockstates/dwarven_table.json"]["variants"].items():
            state = dict(p.split("=") for p in key.split(","))
            name = use["model"].rpartition("dwarven_table_")[2].split("_")
            for side, way in front.items():
                way = turn[way] if use.get("y") == 90 else way
                self.assertEqual(state[way] == "false", side in name, key)

    def test_a_lamp_and_a_banner_are_cut_without_loss(self) -> None:
        """The nine parts together are the whole, and none reaches out of its block but the fringe."""
        room = lambda b: (b.x[1] - b.x[0]) * (b.y[1] - b.y[0]) * (b.z[1] - b.z[0])
        self.assertAlmostEqual(sum(room(b) for part in dwarven.PARTS for b in dwarven.wheel_part(*part)), sum(map(room, dwarven.wheel())), places=3)
        for part in dwarven.PARTS:
            for b in dwarven.wheel_part(*part):
                self.assertTrue(all(0 <= v <= 32 for span in (b.x, b.y, b.z) for v in span), f"{part}: {b}")
            lanterns = sum(b.skin == "lantern" for b in dwarven.wheel_part(*part))
            self.assertEqual(lanterns, int((part[0] == 1) != (part[1] == 1)), part)   # one in each block beside the middle, whole
        cloth, parts = dwarven._banner(dwarven.SIGNS["mountain"]), dwarven.pictures()
        rows = [[p for a in range(3) for p in parts[f"dwarven_furniture_sign_mountain_{a}_{b}"][y]] for b in range(3) for y in range(32)]
        self.assertEqual(rows, cloth)
        for a, b in dwarven.PARTS:
            front, back = (dwarven.models()[f"mountain_banner_{a}_{b}"]["elements"][0]["faces"][side]["uv"] for side in ("north", "south"))
            self.assertEqual(front, [0, 1 if b == 0 else 0, 16, 16])   # a row of blocks' upper edge is inside the pole
            self.assertEqual(back, [16, front[1], 0, 16])

    def test_the_wheel_hangs_with_its_north_in_the_north(self) -> None:
        """A model looks from the north with the east on the left; `across` counts from the west."""
        hub = lambda part: [b for b in dwarven.wheel_part(*part) if b.skin == "bronze"]
        self.assertTrue(any(b.y == (16, 19) for b in hub((1, 1))))
        self.assertEqual({b.x for b in dwarven.wheel_part(0, 1) if b.skin == "lantern"}, {(18.5, 30.5)})   # in the west block it hangs to the west, the viewer's right
        self.assertEqual({b.z for b in dwarven.wheel_part(1, 0) if b.skin == "lantern"}, {(1.5, 13.5)})

    def test_a_wheel_lamp_hangs_on_its_chain(self) -> None:
        """For the ship check, too, its shaft touches the chain above, and nothing else of it does."""
        lamp = lambda across, along: f"neutron:wheel_lamp[across={across},along={along}]"
        self.assertEqual({part for part in dwarven.PARTS if any(box[2][1] == 16 for box in fills("neutron:wheel_lamp", {"across": str(part[0]), "along": str(part[1])}))}, {(1, 1)})
        for a, b in dwarven.PARTS:   # each lantern is where it is drawn: a model looks from the north, with the east on its left
            low = [box for box in fills("neutron:wheel_lamp", {"across": str(a), "along": str(b)}) if box[2][0] == 0]
            drawn = [q for q in dwarven.wheel_part(a, b) if q.skin == "lantern"]
            self.assertEqual(len(low), len(drawn))
            for (x, y, _), q in zip(low, drawn):
                self.assertTrue(x[0] <= 16 - q.x[1] / 2 and 16 - q.x[0] / 2 <= x[1] and y[0] <= 16 - q.z[1] / 2 and 16 - q.z[0] / 2 <= y[1], (a, b))
        shaft = next(b for b in dwarven.wheel() if b.y[1] == 32)
        self.assertTrue(shaft.x[0] / 2 < 8 < shaft.x[1] / 2 and shaft.y[0] / 2 <= 13)
        self.assertEqual(len(pieces({(0, 0, 0): lamp(1, 1), (0, 0, 1): "minecraft:chain[axis=y]"})), 1)

    def test_two_beds_fit_over_each_other(self) -> None:
        for head in (False, True):
            self.assertLess(max(b.y[1] for b in dwarven.bed(head, "red")), 32)

    def test_a_sleeper_lies_as_deep_as_the_bed_is_low(self) -> None:
        cover = next(b.y[1] for b in dwarven.bed(False, "red") if b.skin == "wool_red")
        lower = re.search(r"LOWER = \(9 - ([\d.]+)\) / 16", (JAVA / "BunkBedBlock.java").read_text())
        self.assertAlmostEqual(cover / 2, float(lower[1]))

    def test_the_light_of_a_room_counts_ours(self) -> None:
        stove = int(re.search(r"LIGHT = (\d+)", (JAVA / "IronStoveBlock.java").read_text())[1])
        cases = {k.lower(): int(v) for k, v in re.findall(r"case (\w+) -> (\d+)", (JAVA / "KeepsakeBlock.java").read_text())}
        self.assertEqual((shines("neutron:iron_stove[lit=true]"), shines("neutron:iron_stove[lit=false]"), shines("neutron:iron_stove")), (stove, 0, stove))
        for thing in dwarven.KEEPSAKES:
            self.assertEqual(shines(f"neutron:keepsake[thing={thing}]"), cases.get(thing, 0), thing)

    def test_names_of_looks_are_the_same_in_java(self) -> None:
        listed = lambda file, after: re.search(after + r" implements StringRepresentable \{\s*([A-Z_, ]+);", (JAVA / file).read_text())[1].lower().split(", ")
        self.assertEqual(listed("KeepsakeBlock.java", "Thing"), list(dwarven.KEEPSAKES))
        self.assertEqual(listed("WallRowBlock.java", "Hung"), list(dwarven.COATS))
        self.assertEqual(listed("WallRowBlock.java", "Kept"), list(dwarven.KEPT))
        self.assertEqual(tuple(dwarven.THINGS), dwarven.KEEPSAKES)

    def test_no_two_colours_share_a_plane(self) -> None:
        """Else the two flicker through each other. Where a third box covers the place, or the floor does, nobody sees it."""
        sides = {"left": (0, 0), "right": (0, 1), "down": (1, 0), "up": (1, 1), "front": (2, 0), "back": (2, 1)}
        shapes = {f"bed {h}": dwarven.bed(h, "red") for h in (False, True)} | {f"table {sorted(o)}": dwarven.table(o) for o in dwarven.TABLES} | {f"bench {e}": dwarven.bench(*e) for e in dwarven.OPEN}
        shapes |= {name: draw() for name, draw in dwarven.THINGS.items()} | {f"chest {o}": dwarven.chest(o) for o in (False, True)} | {"stove": dwarven.stove(True)} | {f"pipe {t}": dwarven.stove_pipe(t) for t in (False, True)}
        shapes |= {f"hooks {n}": dwarven.hooks(h, True, True, c) for n, (h, c) in dwarven.COATS.items()} | {f"shelf {k}": dwarven.shelf(True, True, k) for k in range(4)} | {f"books {e} {k}": dwarven.bookcase(*e, k) for e in dwarven.OPEN for k in range(3)}
        shapes |= {"stool": dwarven.stool(), "trophy": dwarven.shell_trophy(), "wheel": dwarven.wheel()} | {f"chart {e}": dwarven.sea_chart(*e) for e in dwarven.OPEN if any(e)} | {f"carpet {sorted(o)}": dwarven.carpet(o) for o in dwarven.TABLES} | {f"banner {p}": dwarven.banner("mountain", *p) for p in dwarven.PARTS}
        found = []
        for name, boxes in shapes.items():
            for a, b in combinations(boxes, 2):
                p, q = (a.x, a.y, a.z), (b.x, b.y, b.z)
                for side, (axis, end) in sides.items():
                    if a.skin == b.skin or side in a.bare.split() or side in b.bare.split() or p[axis][end] != q[axis][end]:
                        continue
                    shared = [(max(p[i][0], q[i][0]), min(p[i][1], q[i][1])) for i in range(3)]
                    if side == "down" and p[1][0] <= 0 or any(low >= high for i, (low, high) in enumerate(shared) if i != axis):
                        continue
                    before = p[axis][end] + (0.05 if end else -0.05)
                    spots = product(*([before] if i == axis else [low + (high - low) * part for part in (0.02, 0.25, 0.5, 0.75, 0.98)] for i, (low, high) in enumerate(shared)))
                    if any(not any(c.x[0] <= x <= c.x[1] and c.y[0] <= y <= c.y[1] and c.z[0] <= z <= c.z[1] for c in boxes) for x, y, z in spots):
                        found.append(f"{name}, {side}: {a.skin} {p} and {b.skin} {q}")
        self.assertFalse(found, "\n" + "\n".join(found))

    def test_the_lantern_hangs_on_the_lamp_chain_without_a_seam(self) -> None:
        def cut(elements: list, y: float) -> set:   # what one looks at where the block is cut through, at its lower or its upper end
            return {(e["from"][0], e["to"][0], e["from"][2], e["to"][2]) for e in elements if e["from"][1] <= y <= e["to"][1]}
        chain, lantern = chains.elements("dark_iron_lamp_chain"), dwarven.models()["dark_iron_lantern_ceiling"]["elements"]
        sides = {(7.5, 8.5, 6, 7), (7.5, 8.5, 9, 10)}   # the two bars of the link that lies in both blocks
        self.assertEqual(sides, cut(lantern, 16))
        for state, use in dwarven._states()["dark_iron_lantern"]["variants"].items():   # whichever way it looks, the chain above it does not turn
            if "face=ceiling" in state:
                self.assertEqual({"model"}, set(use), state)
        self.assertEqual(sides, cut(chain, 16))
        self.assertLessEqual(sides, cut(chain, 0))
        for e in lantern:
            for way, face in e["faces"].items():
                if way in chains.SIDES and face["texture"] == "#steel":   # its picture is cut, not squeezed
                    self.assertEqual(e["to"][1] - e["from"][1], face["uv"][3] - face["uv"][1])

    def test_nothing_stands_out_of_the_lamp_in_a_pier(self) -> None:
        *bars, pane = json.loads((ROOT / "common/src/main/resources/assets/neutron/models/block/dark_iron_lamp.json").read_text())["elements"]
        self.assertEqual(12, len(bars))
        self.assertEqual({0, 3, 13, 16}, {v for b in bars for v in (*b["from"], *b["to"])})
        self.assertEqual(([1, 1, 1], [15, 15, 15]), (pane["from"], pane["to"]))
        for axis, far in chains.FACE.values():   # the frame fills the rim of each side, and leaves its middle to the pane
            flush = [[(b["from"][i], b["to"][i]) for i in range(3) if i != axis] for b in bars if (b["to"] if far else b["from"])[axis] == 16 * far]
            self.assertEqual(256 - 100, sum((u[1] - u[0]) * (v[1] - v[0]) for u, v in flush))


if __name__ == "__main__":
    unittest.main()
