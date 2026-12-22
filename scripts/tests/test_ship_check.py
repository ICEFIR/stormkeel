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
from ship_parts.clearance import Sweep, check_motion, crossings, crossings_each
from ship_parts.motion import Node

FLOOR = np.array([[(0, 0, 0), (4, 0, 0), (0, 4, 0)]], float)
SPIKE = np.array([[(1, 1, -1), (1, 1, 1), (1.2, 1, 1)]], float)
PARENT = """
import os, sys, time
sys.path.insert(0, sys.argv[1])
from ship_parts import ship_check
from ship_parts.clearance import crossings
import numpy as np
one = np.array([[(0, 0, 0), (4, 0, 0), (0, 4, 0)]], float)
crossings(one, one)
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
    def test_every_set_is_counted_on_its_own_and_from_either_side(self) -> None:
        self.assertEqual(crossings_each([FLOOR, SPIKE, np.concatenate([FLOOR, SPIKE, SPIKE])], FLOOR), [0, 1, 2])
        self.assertEqual((crossings(SPIKE, FLOOR), crossings(np.concatenate([SPIKE, FLOOR]), FLOOR), crossings(FLOOR[:0], FLOOR)), (1, 1, 0))

    def test_nonsense_is_refused_in_words_and_the_next_request_still_works(self) -> None:
        for tris in (np.full((1, 3, 3), np.nan), np.full((1, 3, 3), 1e9)):
            with self.assertRaisesRegex(ship_check.ShipCheckError, "blocks"):
                crossings(tris, FLOOR)
        with self.assertRaisesRegex(ship_check.ShipCheckError, "not a joint"):
            cube = BlockMesh()
            cube.box((0, 1), (0, 1), (0, 1), "iron")
            check_motion(Sweep({"A": cube}, [Node("A", mesh="A"), Node("B", mesh="A")]), {"A": [(0, 0), (1, 1)]})
        self.assertEqual(crossings(SPIKE, FLOOR), 1)

    def test_the_program_ends_with_an_error_and_never_a_panic(self) -> None:
        for sent in (b"hello\n", b"\n", b"{}\n", b'{"check":"crossings","sets":[1],"others":1,"nudge_others":false,"points":6}\n1234', b'{"check":"crossings","sets":[18446744073709551615],"others":9,"nudge_others":false,"points":6}\n',
                     b'{"check":"motion","nodes":[],"tracks":{},"stretches":[],"shown":[],"meshes":[["a",[[1,1,1]]]],"points":1}\n' + bytes(24),
                     b'{"check":"crossings","sets":[1],"others":1,"nudge_others":false,"points":5}\n' + bytes(120)):
            with self.subTest(sent):
                done = subprocess.run([ship_check.program()], input=sent, capture_output=True)
                self.assertEqual((done.returncode, done.stdout), (2, b""))
                self.assertTrue(done.stderr.startswith(b"ship-check: "), done.stderr)

    def test_a_helper_is_replaced_when_its_sources_change(self) -> None:
        crossings(SPIKE, FLOOR)
        first = ship_check._helper.pid
        crossings(SPIKE, FLOOR)
        self.assertEqual(ship_check._helper.pid, first)
        ship_check._built_from = []  # as if a source had another date now
        self.assertEqual(crossings(SPIKE, FLOOR), 1)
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
