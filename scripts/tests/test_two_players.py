"""The test with two clients, with small stand-ins for the games: what counts as passed, and that nothing is left behind."""
from __future__ import annotations

import os
import signal
import socket
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path

SCRIPTS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(SCRIPTS))
import two_players  # noqa: E402

HOST = """
import os, pathlib, signal, socket, sys, time
port, folder, address, how = int(sys.argv[1]), pathlib.Path(sys.argv[2]), sys.argv[3], sys.argv[4]
print("minecraft-copy: client on port 1 in", folder, flush=True)
world = folder / "saves" / ("elsewhere" if how == "lost" else "mine")
if how == "deaf":
    signal.signal(signal.SIGTERM, signal.SIG_IGN)
world.mkdir(parents=True)
(world / "level.dat").write_text("a world")
for _ in range(2):
    with socket.create_server((address, port)):
        print("[thread/INFO]: TWO PLAYERS listening", flush=True)
        time.sleep(0.3)
if how in ("hangs", "deaf"):
    time.sleep(60)
if how != "silent":
    print("[thread/INFO]: TWO PLAYERS PASSED", flush=True)
sys.exit(3 if how == "crashes" else 0)
"""
GUEST = "import sys, time; time.sleep(float(sys.argv[1]))"


class TwoPlayersTest(unittest.TestCase):
    def setUp(self) -> None:
        self.folder = Path(tempfile.mkdtemp())
        self.addCleanup(subprocess.run, ["rm", "-r", str(self.folder)])
        self.saves = self.folder / "saves"
        (self.saves / "another-run").mkdir(parents=True)
        self.world = self.saves / "mine"
        with socket.create_server(("127.0.0.1", 0)) as free:
            self.port = free.getsockname()[1]
        before = {number: signal.getsignal(number) for number in (signal.SIGINT, signal.SIGTERM)}
        self.addCleanup(lambda: [signal.signal(number, handler) for number, handler in before.items()])

    def clients(self, how: str = "", address: str = "127.0.0.1", guest: float = 60) -> dict[str, list[str]]:
        return {"Alice": [sys.executable, "-c", HOST, str(self.port), str(self.folder), address, how],
                "Bob": [sys.executable, "-c", GUEST, str(guest)]}

    def play(self, limit: float = 30, **clients) -> str | None:
        fault = two_players.play(self.clients(**clients), self.port, "mine", limit)
        self.assertFalse(self.world.exists(), "the world of this run must go")
        self.assertTrue((self.saves / "another-run").exists(), "and no other")
        return fault

    def test_passes(self) -> None:
        self.assertIsNone(self.play())

    def test_a_world_that_is_not_found_counts(self) -> None:
        self.assertIn("not where it should be", self.play(how="lost"))

    def test_a_crash_after_the_last_line_counts(self) -> None:
        self.assertIn("ended with 3", self.play(how="crashes"))

    def test_a_script_that_did_not_run_through_counts(self) -> None:
        self.assertIn("did not run through", self.play(how="silent"))

    def test_a_world_that_listens_elsewhere_ends_the_run(self) -> None:  # On another address of this computer, so nothing is really open.
        self.assertIn("on this computer alone", self.play(how="hangs", address="127.0.0.2"))

    def test_a_guest_who_leaves(self) -> None:
        self.assertIn("Bob's game ended too early", self.play(how="hangs", guest=0.1))

    def test_a_game_that_hangs(self) -> None:
        self.assertIn("more than 2 seconds", self.play(limit=2, how="hangs"))

    def test_being_stopped_leaves_nothing_behind(self) -> None:
        run = ("import signal, sys; sys.path.insert(0, sys.argv[1]); import two_players;"
               "signal.signal(signal.SIGTERM, lambda *_: sys.exit(143));"
               f"two_players.play({self.clients(how='hangs')!r}, {self.port}, 'mine')")
        process = subprocess.Popen([sys.executable, "-c", run, str(SCRIPTS)], stdout=subprocess.PIPE, text=True)
        while not self.world.exists():
            time.sleep(0.05)
        games = subprocess.run(["pgrep", "-P", str(process.pid)], capture_output=True, text=True).stdout.split()
        process.send_signal(signal.SIGTERM)
        self.assertEqual(process.wait(30), 143)
        process.stdout.close()
        self.assertEqual(len(games), 2)
        self.assertFalse([game for game in games if os.path.exists(f"/proc/{game}")], "both games must have ended")
        self.assertFalse(self.world.exists())


if __name__ == "__main__":
    unittest.main()
