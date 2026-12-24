"""The invented engine that the mod's tests read is the one the exporter writes today."""
import json
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import numpy as np

from machine_fixture import FOLDER, by_short_names, egg, engine, files, held_moves, moves
from ship_parts.clearance import pose_from
from ship_parts.motion import moved, world_matrices
from ship_parts.sequence import followers_of_part, joints_of_part, read


class MachineFixtureTest(unittest.TestCase):
    def test_the_mod_tests_what_the_exporter_writes(self) -> None:
        for name, text in files().items():
            with self.subTest(name):
                self.assertEqual((FOLDER / name).read_text(encoding="utf-8"), text, "run scripts/machine_fixture.py --write")

    def test_what_loads_adds_stands_where_ridden_says_in_the_public_pose(self) -> None:
        """At every tick, also where a waiting sequence holds the wheel at 90, which `rest` does not name."""
        corners = lambda mesh: np.concatenate([solid.reshape(-1, 3) for solid in mesh.solids])
        nodes, _ = engine()
        nodes = by_short_names(nodes)
        part = json.loads((FOLDER / "engine.json").read_text(encoding="utf-8"))
        for data in (moves(), held_moves()):
            for seq in read(data, joints_of_part(part), [n.name for n in nodes], followers_of_part(part)).sequences.values():
                if not seq.carried:
                    continue
                meshes, parts, there = seq.loads("egg", egg(), nodes)
                tracks = seq.tracks({k: 12.0 for k in (*seq.start, *seq.followers)})
                for t in range(seq.length + 1):
                    way = seq.ridden("egg", nodes, t)
                    mine = [n for n in parts if there[n.name][0][0] <= t < there[n.name][0][1]]
                    self.assertEqual(len(mine), way is not None)
                    for pose, near in ((seq.pose(t), 1e-9), (pose_from(tracks, t), 0.03)):
                        if mine:
                            np.testing.assert_allclose(moved(corners(meshes[mine[0].name]), world_matrices([*nodes, *parts], pose)[mine[0].name]), moved(corners(egg()), way), atol=near, err_msg=f"{seq.name} at {t}")
        self.assertEqual(seq.pose(23), {"tap": 60, "wheel": 90, "head": seq.pose(0)["head"], "needle": 22.5})


if __name__ == "__main__":
    unittest.main()
