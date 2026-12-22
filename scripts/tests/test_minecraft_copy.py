"""Minecraft copies of one checkout stay apart. Uses a fake Gradle and a fake Java, so no game starts."""
import json
import os
import signal
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "minecraft_copy.py"

# Notes when it runs, then writes what the real build leaves behind.
GRADLE = """#!/bin/sh
echo start >> builds; [ -e fail ] && exit 3; sleep 0.2; echo end >> builds
B="$PWD/build"; mkdir -p "$B/classes/java/main" "$B/resources/main" "$B/moddev"
cp source "$B/classes/java/main/Mod.class"
for r in gameTestServer server client; do echo "-Dneutron.native.dir=$PWD/../sim/target/release" > "$B/moddev/${r}RunVmArgs.txt"; done
for r in GameTestServer Server Client; do
  l=$(echo "$r" | cut -c1 | tr 'A-Z' 'a-z')$(echo "$r" | cut -c2-)
  echo "(cd '$PWD/run'; exec '$PWD/java' '@$B/moddev/${l}RunVmArgs.txt' '-Dfml.modFolders=neutron%%$B/classes/java/main' 'net.neoforged.devlaunch.Main' 'args')" > "$B/moddev/run$r.sh"
done
"""

# Tells what it was given, then waits for the file `stop` in its folder.
JAVA = """#!{python}
import json, os, sys, time
from pathlib import Path
if os.path.exists("crash"): os.kill(os.getpid(), 9)
Path("said.tmp").write_text(json.dumps(dict(args=sys.argv[1:], pid=os.getpid())))
os.rename("said.tmp", "said.json")
while not os.path.exists("stop"): time.sleep(0.02)
sys.exit(4)
"""


class MinecraftCopyTest(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name).resolve()
        self.mod, self.started = self.root / "mod", []
        (self.mod / "run").mkdir(parents=True)
        (self.root / "sim/target/release").mkdir(parents=True)
        (self.root / "sim/target/release/libneutron_ffi.so").write_text("native 1")
        (self.mod / "source").write_text("class 1")
        for name, text in (("gradlew", GRADLE), ("java", JAVA.replace("{python}", sys.executable))):
            (self.mod / name).write_text(text)
            (self.mod / name).chmod(0o755)
        self.env = {k: v for k, v in os.environ.items() if not k.startswith("MINECRAFT_")}
        self.addCleanup(self.stop_all)

    def stop_all(self) -> None:
        for process in self.started:
            process.kill()
            process.wait(30)

    def start(self, run: str, *args: str, **env: str) -> subprocess.Popen:
        process = subprocess.Popen([sys.executable, SCRIPT, run, "--root", self.root, *args], env=self.env | env,
                                   stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, text=True)
        self.addCleanup(process.stderr.close)
        self.started.append(process)
        return process

    def said(self, folder: Path, process: subprocess.Popen) -> dict:
        end = time.monotonic() + 30  # only reached when something is broken
        while not (folder / "said.json").exists():
            self.assertIsNone(process.poll(), "the game should be running")
            self.assertLess(time.monotonic(), end)
            time.sleep(0.02)
        return json.loads((folder / "said.json").read_text())

    def folder(self, name: str) -> Path:
        return self.mod / "run/copies" / name / "game"

    def test_two_copies_run_at_once_with_their_own_folder_port_and_build(self) -> None:
        a, b = self.start("server", MINECRAFT_PORT="25701"), self.start("server", MINECRAFT_PORT="25711")
        one, two = self.said(self.folder("25701"), a), self.said(self.folder("25711"), b)
        self.assertIn("server-port=25711", (self.folder("25711") / "server.properties").read_text())
        self.assertEqual((self.mod / "builds").read_text().split(), ["start", "end"] * 2)  # never two builds at once
        for said, port in ((one, "25701"), (two, "25711")):
            build = self.mod / "run/copies" / port / "build"
            self.assertIn(f"-Dfml.modFolders=neutron%%{build}/classes/java/main", said["args"])
            self.assertIn(f"-Dneutron.port={port}", said["args"])
            self.assertEqual((build / "native/libneutron_ffi.so").read_text(), "native 1")

    def test_a_later_build_does_not_change_a_running_copy(self) -> None:
        old = self.start("server", MINECRAFT_PORT="25701")
        self.said(self.folder("25701"), old)
        (self.mod / "source").write_text("class 2")
        self.said(self.folder("25711"), self.start("server", MINECRAFT_PORT="25711"))
        classes = "build/classes/java/main/Mod.class"
        self.assertEqual((self.folder("25701").parent / classes).read_text(), "class 1")
        self.assertEqual((self.folder("25711").parent / classes).read_text(), "class 2")

    def test_exit_code_and_a_crash_reach_the_caller_and_free_the_folder(self) -> None:
        game = self.start("gameTestServer", MINECRAFT_PORT="25701")
        self.said(self.folder("25701"), game)
        (self.folder("25701") / "stop").touch()
        self.assertEqual(game.wait(30), 4)
        prepared = self.root / "prepared"
        prepared.mkdir()
        (prepared / "crash").touch()
        self.assertEqual(self.start("server", "--dir", str(prepared), MINECRAFT_PORT="25701").wait(30), -signal.SIGKILL)
        (prepared / "crash").unlink()
        self.said(prepared, self.start("server", "--dir", str(prepared), MINECRAFT_PORT="25701"))

    def test_stopping_the_command_stops_the_game(self) -> None:
        game = self.start("server", MINECRAFT_PORT="25701")
        self.assertEqual(self.said(self.folder("25701"), game)["pid"], game.pid)  # one and the same process

    @unittest.skipUnless(Path("/dev/shm").is_dir(), "no memory disk")
    def test_a_game_test_world_lives_in_memory_and_is_dropped(self) -> None:
        for end, port in (("stop", "25701"), ("signal", "25711")):
            game = self.start("gameTestServer", MINECRAFT_PORT=port)
            pid = self.said(self.folder(port), game)["pid"]
            world = (self.folder(port) / "world").resolve()
            self.assertTrue(world.is_dir() and world.is_relative_to("/dev/shm"))
            if end == "stop":
                (self.folder(port) / "stop").touch()
                self.assertEqual(game.wait(30), 4)
            else:
                game.terminate()
                self.assertEqual(game.wait(30), 128 + signal.SIGTERM)
            self.assertFalse(world.exists() or Path(f"/proc/{pid}").exists())

    def test_a_folder_in_use_is_refused_and_the_next_port_is_chosen(self) -> None:
        self.said(self.folder("25701"), self.start("server", MINECRAFT_PORT="25701"))
        second = self.start("server", MINECRAFT_PORT="25701")
        self.assertEqual(second.wait(30), 1)
        self.assertIn("another copy is using", second.stderr.read())
        self.start("client")
        self.start("client")
        end = time.monotonic() + 30
        while len(found := list(self.mod.glob("run/copies/258*-client/game/said.json"))) < 2:
            self.assertLess(time.monotonic(), end, found)
            time.sleep(0.02)

    def test_a_fresh_folder_is_empty_and_a_given_one_is_kept(self) -> None:
        folder = self.folder("25701")
        (folder / "world").mkdir(parents=True)
        self.said(folder, self.start("server", MINECRAFT_PORT="25701"))
        self.assertFalse((folder / "world").exists())
        prepared = self.root / "prepared"
        (prepared / "world").mkdir(parents=True)
        self.said(prepared, self.start("client", "--dir", str(prepared), MINECRAFT_PORT="25711"))
        self.assertTrue((prepared / "world").exists())

    def test_thread_limit_and_extra_arguments(self) -> None:
        game = self.start("client", "--jvm=-Xmx1G", "--", "--username", "Bob", MINECRAFT_PORT="25701", MINECRAFT_THREADS="3")
        args = self.said(self.folder("25701-client"), game)["args"]
        self.assertIn("-XX:ActiveProcessorCount=3", args)
        self.assertLess(args.index("-Xmx3G"), args.index("-Xmx1G"))
        self.assertEqual(args[-3:], ["args", "--username", "Bob"])

    def test_a_failed_build_starts_nothing(self) -> None:
        (self.mod / "fail").touch()
        self.assertEqual(self.start("server", MINECRAFT_PORT="25701").wait(30), 3)


if __name__ == "__main__":
    unittest.main()
