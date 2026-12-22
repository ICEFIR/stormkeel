"""The Rust helper behind the clearance checks: it refuses nonsense in words and never outlives its Python process."""
from pathlib import Path
import os
import signal
import subprocess
import sys
import time
import unittest

import numpy as np

SCRIPTS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(SCRIPTS))

from ship_parts import ship_check
from ship_parts.block_mesh import BlockMesh
from ship_parts.clearance import Matter, Sweep, check_motion, meets, meets_each
from ship_parts.motion import Node


def box(*sides: tuple[float, float]) -> Matter:
    m = BlockMesh()
    m.box(*sides, "iron")
    return Matter.of(m)


FLOOR, SPIKE, FAR = box((0, 4), (0, 4), (-1, 0)), box((1, 1.2), (1, 1.2), (-0.5, 1)), box((1, 2), (1, 2), (0, 1))
PARENT = """
import os, sys, time
sys.path.insert(0, sys.argv[1])
from ship_parts import ship_check
from ship_parts.block_mesh import BlockMesh
from ship_parts.clearance import Matter, meets
cube = BlockMesh()
cube.box((0, 1), (0, 1), (0, 1), "iron")
assert meets(Matter.of(cube), Matter.of(cube))
if os.fork():
    print(ship_check._helper.pid, flush=True)
else:
    os.close(1)  # a worker that lives on for a while
time.sleep(20)
"""


def _running(pid: int) -> bool:
    state = subprocess.run(["ps", "-o", "stat=", "-p", str(pid)], capture_output=True, text=True).stdout.strip()
    return bool(state) and not state.startswith("Z")


class ShipCheckTests(unittest.TestCase):
    def test_every_pose_has_its_own_answer_and_it_is_the_same_from_either_side(self) -> None:
        self.assertEqual(meets_each([FAR, SPIKE, FAR + SPIKE], FLOOR), [False, True, True])
        self.assertEqual((meets(SPIKE, FLOOR), meets(FLOOR, SPIKE), meets(FAR, FLOOR), meets(FLOOR, FAR), meets(SPIKE, Matter.nothing())), (True, True, False, False, False))

    def test_nonsense_is_refused_in_words_and_the_next_request_still_works(self) -> None:
        for bad in (np.nan, 1e9):
            with self.assertRaisesRegex(ship_check.ShipCheckError, "blocks"):
                meets(Matter({(6, 4): np.full((1, 6, 4, 3), bad)}), FLOOR)
        with self.assertRaisesRegex(ship_check.ShipCheckError, "not a joint"):
            cube = BlockMesh()
            cube.box((0, 1), (0, 1), (0, 1), "iron")
            check_motion(Sweep({"A": cube}, [Node("A", mesh="A"), Node("B", mesh="A")]), {"A": [(0, 0), (1, 1)]})
        self.assertTrue(meets(SPIKE, FLOOR))

    def test_the_program_ends_with_an_error_and_never_a_panic(self) -> None:
        for sent in (b"hello\n", b"\n", b"{}\n", b'{"check":"poses","sets":[[[1,6,4]]],"others":[[1,6,4]],"points":48}\n1234', b'{"check":"poses","sets":[[[18446744073709551615,6,4]]],"others":[[9,6,4]],"points":48}\n',
                     b'{"check":"poses","sets":[[]],"others":[[1,6,4]],"points":24}\n' + bytes(576), b'{"check":"poses","sets":[],"others":[],"points":0}\n',
                     b'{"check":"motion","nodes":[],"tracks":{},"stretches":[],"shown":[],"meshes":[["a",[[1,1,1]]]],"points":1}\n' + bytes(24),
                     b'{"check":"poses","sets":[[[1,6,4]]],"others":[[1,6,4]],"points":47}\n' + bytes(47 * 24)):
            with self.subTest(sent):
                done = subprocess.run([ship_check.program()], input=sent, capture_output=True)
                self.assertEqual((done.returncode, done.stdout), (2, b""))
                self.assertTrue(done.stderr.startswith(b"ship-check: "), done.stderr)

    def test_a_helper_is_replaced_when_its_sources_change(self) -> None:
        meets(SPIKE, FLOOR)
        first = ship_check._helper.pid
        meets(SPIKE, FLOOR)
        self.assertEqual(ship_check._helper.pid, first)
        ship_check._built_from = []  # as if a source had another date now
        self.assertTrue(meets(SPIKE, FLOOR))
        self.assertNotEqual(ship_check._helper.pid, first)

    def test_a_program_built_from_other_sources_does_not_serve(self) -> None:
        self.assertEqual(subprocess.run([ship_check.program(), "--serve", str(SCRIPTS)], stdin=subprocess.DEVNULL, capture_output=True).returncode, 3)

    @unittest.skipUnless(hasattr(os, "fork"), "needs fork")
    def test_the_helper_ends_with_a_killed_parent_whatever_its_workers_do(self) -> None:
        ship_check.program()
        parent = subprocess.Popen([sys.executable, "-W", "ignore", "-c", PARENT, str(SCRIPTS)], stdout=subprocess.PIPE, start_new_session=True)
        try:
            helper = int(parent.stdout.readline())
            self.assertTrue(_running(helper))
            parent.kill()
            parent.wait()
            for _ in range(200):
                if not _running(helper):
                    break
                time.sleep(0.05)
            self.assertFalse(_running(helper))
        finally:
            parent.stdout.close()
            os.killpg(parent.pid, signal.SIGKILL)  # the worker


if __name__ == "__main__":
    unittest.main()
