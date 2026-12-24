"""Minecraft copies of one checkout stay apart. Uses a fake Gradle and a fake Java, so no game starts."""
import contextlib
import fcntl
import gzip
import hashlib
import json
import os
import shutil
import signal
import socket
import struct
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
id=neutron; native="-Dneutron.native.dir=$(dirname "$PWD")/sim/target/release"
[ "$(basename "$PWD")" = ships ] && id=neutron_ships
for r in gameTestServer server client; do echo "$native" > "$B/moddev/${r}RunVmArgs.txt"; done
for r in GameTestServer Server Client; do
  l=$(echo "$r" | cut -c1 | tr 'A-Z' 'a-z')$(echo "$r" | cut -c2-)
  echo "(cd '$PWD/run'; exec '$PWD/java' '@$B/moddev/${l}RunVmArgs.txt' '-Dfml.modFolders=$id%%$B/classes/java/main' 'net.neoforged.devlaunch.Main' 'args')" > "$B/moddev/run$r.sh"
done
"""

# Tells what it was given, then waits for the file `stop` in its folder. TESTS: how many tests it says have passed.
JAVA = """#!{python}
import json, os, sys, time
from pathlib import Path
if os.path.exists("crash"): os.kill(os.getpid(), 9)
if os.environ.get("STUBBORN"):
    import signal; signal.signal(signal.SIGTERM, lambda *_: Path("asked").touch())
Path("said.tmp").write_text(json.dumps(dict(args=sys.argv[1:], pid=os.getpid())))
os.rename("said.tmp", "said.json")
while not (os.path.exists("stop") or "TESTS" in os.environ): time.sleep(0.02)
if "SAYS" in os.environ: print(os.environ["SAYS"])
if n := os.environ.get("TESTS"): print(f"[02:14:26] [Server thread/INFO] [minecraft/GameTestServer]: All {n} required tests passed :)")
if n and "UNSEEN" not in os.environ: print("[02:14:27] [Server thread/INFO] [Stormkeel/]: Nothing is left of the server")
sys.exit(int(os.environ.get("CODE", 4)))
"""

# Starts the script, but in the moment between the game's process and its program, those named in STOP get a stop signal.
STOPPED_AT_START = """
import os, runpy, signal, subprocess, sys
class Popen(subprocess.Popen):
    def __init__(self, command, *args, preexec_fn=None, **options):
        def begin():
            for who, pid in (("child", os.getpid()), ("parent", os.getppid())):
                if who in os.environ["STOP"]: os.kill(pid, signal.SIGTERM)
            preexec_fn()
        game = str(command[0]).endswith("/java")
        super().__init__(command, *args, preexec_fn=begin if game else preexec_fn, **options)
subprocess.Popen = Popen
sys.argv = sys.argv[1:]
runpy.run_path(sys.argv[0], run_name="__main__")
"""


def free_ports(count: int = 40) -> list[str]:
    """A block of free ports that no other run of these tests takes. Real games use 25700 and up, so it lies below."""
    folder = Path(os.environ.get("XDG_RUNTIME_DIR") or tempfile.gettempdir()) / f"minecraft-copy-tests-{os.getuid()}"
    folder.mkdir(mode=0o700, exist_ok=True)
    if folder.is_symlink() or folder.stat().st_uid != os.getuid():
        raise RuntimeError(f"{folder} does not belong to you")
    for base in range(20000, 25600, count):
        lock = None
        try:
            lock = os.open(folder / f"{base}.lock", os.O_RDWR | os.O_CREAT | os.O_NOFOLLOW, 0o600)  # held until this process ends
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            for port in range(base, base + count):
                with socket.socket() as s:
                    s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
                    s.bind(("", port))
        except OSError:  # somebody has it, or one of its ports
            if lock is not None:
                os.close(lock)
            continue
        return [str(port) for port in range(base, base + count)]
    raise RuntimeError("no free block of ports")


class MinecraftCopyTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        global P
        P = free_ports()

    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.tmp, self.started = Path(tmp.name).resolve(), []
        self.root = self.checkout("one")
        self.mod = self.root / "mod"
        self.env = {k: v for k, v in os.environ.items() if not k.startswith("MINECRAFT_")}
        self.env["XDG_RUNTIME_DIR"] = str(self.tmp)
        self.addCleanup(self.stop_all)

    def checkout(self, name: str) -> Path:
        root = self.tmp / name
        mod = root / "mod"
        (mod / "src").mkdir(parents=True)
        (mod / "run").mkdir()
        (mod / "src/Tests.java").write_text("    @GameTest(template = \"a\")\n    @GameTest\n// not @GameTest\n@GameTestHolder\n")
        (root / "sim/target/release").mkdir(parents=True)
        (root / "sim/target/release/libneutron_ffi.so").write_text("native 1")
        (mod / "source").write_text("class 1")
        (root / "scripts").mkdir()
        shutil.copy2(SCRIPT, root / "scripts")
        for file, text in (("gradlew", GRADLE), ("java", JAVA.replace("{python}", sys.executable))):
            (mod / file).write_text(text)
            (mod / file).chmod(0o755)
        return root

    def stop_all(self) -> None:
        for process in self.started:
            process.kill()
            process.wait(30)

    def start(self, run: str, *args: str, root: Path | None = None, **env: str) -> subprocess.Popen:
        process = subprocess.Popen([sys.executable, (root or self.root) / "scripts/minecraft_copy.py", run, *args], env=self.env | env,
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
        return self.mod / "runs" / name / "game"

    def test_two_copies_run_at_once_with_their_own_folder_port_and_build(self) -> None:
        a, b = self.start("server", MINECRAFT_PORT=P[1]), self.start("server", MINECRAFT_PORT=P[11])
        one, two = self.said(self.folder(P[1]), a), self.said(self.folder(P[11]), b)
        self.assertIn(f"server-port={P[11]}", (self.folder(P[11]) / "server.properties").read_text())
        self.assertEqual((self.mod / "builds").read_text().split(), ["start", "end"] * 2)  # never two builds at once
        for said, port in ((one, P[1]), (two, P[11])):
            build = self.mod / "runs" / port / "build"
            self.assertIn(f"-Dfml.modFolders=neutron%%{build}/classes/java/main", said["args"])
            self.assertEqual((build / "native/libneutron_ffi.so").read_text(), "native 1")

    def test_the_ship_module_has_its_own_build_folders_and_tests(self) -> None:
        ships = self.root / "ships"
        (ships / "src").mkdir(parents=True)
        (ships / "src/Tests.java").write_text("    @GameTest\n" * 3)
        (ships / "source").write_text("class of the ships")
        shutil.copy2(self.mod / "java", ships / "java")
        copy = self.start("server", "--project", "ships", MINECRAFT_PORT=P[1])
        said = self.said(ships / f"runs/{P[1]}/game", copy)
        self.assertIn(f"-Dfml.modFolders=neutron_ships%%{ships}/runs/{P[1]}/build/classes/java/main", said["args"])
        self.assertEqual((ships / f"runs/{P[1]}/build/classes/java/main/Mod.class").read_text(), "class of the ships")
        self.assertEqual((ships / f"runs/{P[1]}/build/native/libneutron_ffi.so").read_text(), "native 1")
        arguments = (ships / f"runs/{P[1]}/build/moddev/serverRunVmArgs.txt").read_text()
        self.assertEqual(arguments.strip(), f"-Dneutron.native.dir={ships}/runs/{P[1]}/build/native")
        self.assertEqual(sorted(p.name for p in self.mod.iterdir()), ["gradlew", "java", "run", "source", "src"])  # the mod is untouched
        for tests, result in (("2", 1), ("3", 0)):  # counts the tests of the ships, not of the mod
            run = self.start("gameTestServer", "--project", "ships", MINECRAFT_PORT=P[11], TESTS=tests, CODE="0")
            self.assertEqual(run.wait(30), result)

    @unittest.skipUnless(shutil.which("just"), "needs just")
    def test_a_recipe_tests_the_project_it_is_named_after(self) -> None:
        shutil.copy2(SCRIPT.parents[1] / "justfile", self.root)
        tools = self.tmp / "tools"
        tools.mkdir()
        (tools / "cargo").write_text(f"#!/bin/sh\necho ran >> '{self.tmp}/cargo-ran'\n")
        (tools / "cargo").chmod(0o755)
        ships = self.root / "ships"
        (ships / "src").mkdir(parents=True)
        (ships / "src/Tests.java").write_text("    @GameTest\n" * 3)
        (ships / "source").write_text("class of the ships")
        shutil.copy2(self.mod / "java", ships / "java")

        def just(*args: str) -> subprocess.CompletedProcess:
            env = self.env | {"PATH": f"{tools}:{os.environ['PATH']}", "TESTS": "2", "CODE": "0", "MINECRAFT_PORT": P[1]}
            return subprocess.run(["just", "--justfile", self.root / "justfile", *args], env=env, capture_output=True, text=True, timeout=30)

        self.assertEqual(just("mod-gametest").returncode, 0)  # two tests passed, the mod has two
        self.assertNotEqual(just("ships-gametest").returncode, 0)  # but the ships have three
        traces = [self.mod / "builds", ships / "builds", self.tmp / "cargo-ran"]
        for trace in traces:
            trace.unlink()  # fails if it was not left
        for recipe in ("mod-gametest", "ships-gametest", "run-client", "run-server"):
            for other in (["--project", "mod"], ["--project=ships"]):
                with self.subTest(recipe=recipe, other=other):
                    result = just(recipe, *other)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn("the project is chosen already", result.stderr)
        for recipe in ("mod-gametest", "ships-gametest"):  # nobody can ask for the check instead of the tests
            self.assertNotEqual(just(recipe, "check:gameTestServer").returncode, 0)
        self.assertEqual([trace for trace in traces if trace.exists()], [])  # all refused before anything is built

    def test_game_tests_and_another_start_of_a_project_build_one_after_the_other(self) -> None:
        ships = self.root / "ships"
        (ships / "src").mkdir(parents=True)
        (ships / "src/Tests.java").write_text("    @GameTest\n" * 2)
        (ships / "source").write_text("class of the ships")
        shutil.copy2(self.mod / "java", ships / "java")
        for number, project in enumerate((self.mod, ships)):
            with self.subTest(project=project.name):
                ports = P[1 + 10 * number:4 + 10 * number]
                runs = [self.start(run, "--project", project.name, MINECRAFT_PORT=port, TESTS="2", CODE="0")
                        for run, port in zip(("gameTestServer", "server", "gameTestServer"), ports)]
                self.assertEqual([run.wait(30) for run in runs], [0, 0, 0])
                self.assertEqual((project / "builds").read_text().split(), ["start", "end"] * 3)
        self.assertEqual(sorted(p.name for p in (self.root / ".agent-tmp/gates").iterdir()), ["mod.lock", "ships.lock"])

    def test_a_later_build_does_not_change_a_running_copy(self) -> None:
        old = self.start("server", MINECRAFT_PORT=P[1])
        self.said(self.folder(P[1]), old)
        (self.mod / "source").write_text("class 2")
        self.said(self.folder(P[11]), self.start("server", MINECRAFT_PORT=P[11]))
        classes = "build/classes/java/main/Mod.class"
        self.assertEqual((self.folder(P[1]).parent / classes).read_text(), "class 1")
        self.assertEqual((self.folder(P[11]).parent / classes).read_text(), "class 2")

    def test_exit_code_and_a_crash_reach_the_caller_and_free_the_folder(self) -> None:
        game = self.start("server", MINECRAFT_PORT=P[1])
        self.said(self.folder(P[1]), game)
        (self.folder(P[1]) / "stop").touch()
        self.assertEqual(game.wait(30), 4)
        (self.mod / "run/crash").touch()
        self.assertEqual(self.start("server", "--keep", MINECRAFT_PORT=P[1]).wait(30), -signal.SIGKILL)
        (self.mod / "run/crash").unlink()
        self.said(self.mod / "run", self.start("server", "--keep", MINECRAFT_PORT=P[1]))

    def test_stopping_the_command_stops_the_game(self) -> None:
        game = self.start("server", MINECRAFT_PORT=P[1])
        self.assertEqual(self.said(self.folder(P[1]), game)["pid"], game.pid)  # one and the same process

    @unittest.skipUnless(Path("/dev/shm").is_dir(), "no memory disk")
    def test_a_game_test_world_lives_in_memory_and_is_dropped(self) -> None:
        for end, port in (("stop", P[1]), ("signal", P[11])):
            game = self.start("gameTestServer", MINECRAFT_PORT=port)
            pid = self.said(self.folder(port), game)["pid"]
            world = (self.folder(port) / "world").resolve()
            self.assertTrue(world.is_dir() and world.is_relative_to("/dev/shm"))
            if end == "stop":
                (self.folder(port) / "stop").touch()
                self.assertEqual(game.wait(30), 4)  # the fake game's own exit code
            else:
                game.terminate()
                self.assertEqual(game.wait(30), 128 + signal.SIGTERM)
            self.assertFalse(world.exists() or Path(f"/proc/{pid}").exists())

    @unittest.skipUnless(Path("/dev/shm").is_dir(), "no memory disk")
    def test_a_start_that_is_stopped_or_fails_leaves_no_world(self) -> None:
        copy = self.mod / "runs" / P[1]
        memory = Path("/dev/shm") / f"minecraft-copy-{os.getuid()}-{hashlib.sha256(str(copy).encode()).hexdigest()[:16]}"
        self.addCleanup(shutil.rmtree, memory, ignore_errors=True)
        for stop, code in (("child", 143), ("parent", 143), ("child parent", 143), ("", 1)):
            with self.subTest(stop=stop or "no game to start"):
                shutil.rmtree(memory, ignore_errors=True)
                if not stop:
                    (self.mod / "java").unlink()
                run = subprocess.run([sys.executable, "-c", STOPPED_AT_START, self.root / "scripts/minecraft_copy.py", "gameTestServer"],
                                     env=self.env | {"MINECRAFT_PORT": P[1], "STOP": stop}, capture_output=True, text=True, timeout=30)
                self.assertFalse(memory.exists() or (copy / "game/world").is_symlink(), "the world was left behind")
                self.assertEqual(run.returncode, code, run.stderr)

    def test_a_folder_in_use_is_refused_and_the_next_port_is_chosen(self) -> None:
        self.said(self.folder(P[1]), self.start("server", MINECRAFT_PORT=P[1]))
        second = self.start("server", MINECRAFT_PORT=P[1])
        self.assertEqual(second.wait(30), 1)
        self.assertIn("in use by another copy or program", second.stderr.read())
        self.start("client")
        self.start("client")
        end = time.monotonic() + 30
        while len(found := list(self.mod.glob("runs/258*-client/game/said.json"))) < 2:
            self.assertLess(time.monotonic(), end, found)
            time.sleep(0.02)

    def test_a_fresh_folder_is_empty(self) -> None:
        for _ in range(2):
            game = self.start("server", MINECRAFT_PORT=P[1])
            self.said(self.folder(P[1]), game)
            self.assertFalse((self.folder(P[1]) / "world").exists())
            (self.folder(P[1]) / "world").mkdir()
            (self.folder(P[1]) / "stop").touch()
            game.wait(30)
            (self.folder(P[1]) / "said.json").unlink()  # so the next round waits for the next game

    def test_a_prepared_folder_is_copied_and_never_used_itself(self) -> None:
        prepared, outside = self.tmp / "prepared", self.tmp / "outside.txt"
        (prepared / "world").mkdir(parents=True)
        (prepared / "world/level.dat").write_text("mine")
        outside.write_text("motd=x")
        (prepared / "server.properties").symlink_to(outside)
        games = {port: self.start("server", "--from", str(prepared), MINECRAFT_PORT=port) for port in (P[1], P[11])}
        for port, game in games.items():  # two copies of one prepared folder at the same time
            self.said(self.folder(port), game)
            self.assertEqual((self.folder(port) / "world/level.dat").read_text(), "mine")
            self.assertEqual((self.folder(port) / "server.properties").read_text().split(),
                             ["motd=x", f"server-port={port}", f"query.port={port}"])
        self.assertEqual(outside.read_text(), "motd=x")
        self.assertEqual(sorted(p.name for p in prepared.iterdir()), ["server.properties", "world"])

    def test_only_a_saved_players_own_missing_gravity_is_given_back(self) -> None:
        text = lambda s: struct.pack(">H", len(s)) + s.encode()
        holds = lambda name, *inside: b"\x0a" + text(name) + b"".join(inside) + b"\0"
        entry = lambda name, base: b"\x08" + text("id") + text(name) + b"\x0b" + text("modifiers") + struct.pack(">3i", 2, 6, 6) + b"\x06" + text("base") + struct.pack(">d", base) + b"\0"
        attributes = lambda *all_: b"\x09" + text("attributes") + b"\x0a" + struct.pack(">i", len(all_)) + b"".join(entry(*a) for a in all_)
        own = "minecraft:generic.gravity"

        def player(gravity: float) -> list[bytes]:
            ridden = holds("RootVehicle", holds("Entity", attributes((own, 0))))
            return [ridden, attributes(("minecraft:generic.movement_speed", 0), ("custom:generic.gravity", 0), (own, gravity)), b"\x01" + text("OnGround") + b"\1"]

        level = lambda gravity: holds("", holds("Data", b"\x08" + text("LevelName") + text("x"), holds("Player", *player(gravity))))
        alone = lambda gravity: holds("", *player(gravity))
        deep = b"\x0a" + text("") + (b"\x0a" + text("a")) * 5000
        cases = {  # file: as prepared, as it must be in the copy
            "saves/hovers/level.dat": (level(0), level(0.08)),
            "saves/hovers/playerdata/one.dat": (alone(0), alone(0.08)),
            "saves/walks/level.dat": (level(0.08), None),
            "saves/moon/level.dat": (level(0.02), None),
            "saves/moon/playerdata/one.dat": (alone(-0.01), None),
            "saves/nobody/level.dat": (holds("", holds("Data", holds("Other", attributes((own, 0))), attributes((own, 0)))), None),
            "saves/nobody/playerdata/one.dat": (holds("", holds("Data", holds("Player", attributes((own, 0))))), None),
            "saves/broken/level.dat": (deep, None),
            "saves/broken/playerdata/one.dat": (alone(0)[:-40], None),
            "saves/broken/playerdata/two.dat": (b"\x0a" + text("") + b"\x09" + text("l") + b"\x01" + struct.pack(">i", 2**31 - 1), None),
        }
        prepared = self.tmp / "prepared"
        for file, (before, _) in cases.items():
            (prepared / file).parent.mkdir(parents=True, exist_ok=True)
            (prepared / file).write_bytes(gzip.compress(before, mtime=1))
        packed = {file: (prepared / file).read_bytes() for file in cases}
        game = subprocess.Popen([sys.executable, self.root / "scripts/minecraft_copy.py", "server", "--from", str(prepared)], env=self.env | {"MINECRAFT_PORT": P[1]},
                                stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True)
        self.addCleanup(game.stdout.close)
        self.started.append(game)
        self.said(self.folder(P[1]), game)
        changed = {file for file, (_, after) in cases.items() if after}
        self.assertEqual({f"minecraft-copy: gravity of the saved player was 0, now 0.08: {file}\n" for file in changed}, {game.stdout.readline() for _ in changed})
        self.assertIn(" on port ", game.stdout.readline())  # and nothing more was said
        for file, (_, after) in cases.items():
            copied = (self.folder(P[1]) / file).read_bytes()
            self.assertEqual(after, gzip.decompress(copied), file) if after else self.assertEqual(packed[file], copied, file)
            self.assertEqual(packed[file], (prepared / file).read_bytes(), file)

    def test_the_lasting_folder_is_kept_used_by_one_and_links_are_not_followed(self) -> None:
        run, outside = self.mod / "run", self.tmp / "outside.txt"
        outside.write_text("motd=x")
        (run / "world").mkdir()
        (run / "server.properties").symlink_to(outside)
        self.said(run, self.start("server", "--keep", MINECRAFT_PORT=P[1]))
        self.assertTrue((run / "world").is_dir())
        self.assertEqual(outside.read_text(), "motd=x")
        self.assertIn(f"server-port={P[1]}", (run / "server.properties").read_text())
        self.refused("another copy is using mod/run", "client", "--keep", MINECRAFT_PORT=P[11])

    def test_the_eula_is_carried_over_and_a_dangling_link_writes_nothing(self) -> None:
        prepared = self.tmp / "prepared"
        prepared.mkdir()
        (self.mod / "run/eula.txt").write_text("eula=true")
        self.said(self.folder(P[1]), self.start("server", "--from", str(prepared), MINECRAFT_PORT=P[1]))
        self.assertEqual((self.folder(P[1]) / "eula.txt").read_text(), "eula=true")
        (prepared / "eula.txt").symlink_to(self.tmp / "nowhere")
        self.assertEqual(self.start("server", "--from", str(prepared), MINECRAFT_PORT=P[11]).wait(30), 1)
        self.assertFalse((self.tmp / "nowhere").exists())

    def refused(self, why: str, *args: str, **env: str) -> None:
        run = self.start(*args, **env)
        self.assertEqual(run.wait(30), 1)
        self.assertIn(why, run.stderr.read())

    def test_only_folders_made_by_the_script_are_deleted(self) -> None:
        runs, outside = self.mod / "runs", self.tmp / "outside"
        for folder in (runs / f"{P[1]}/game", outside / "build"):
            folder.mkdir(parents=True)
            (folder / "precious").touch()
        (runs / P[2]).symlink_to(outside)
        self.refused("was not made by this script", "server", MINECRAFT_PORT=P[1])
        self.refused("was not made by this script", "server", MINECRAFT_PORT=P[2])
        self.refused("needs a folder outside", "server", "--from", str(runs / f"{P[1]}/game"), MINECRAFT_PORT=P[1])
        self.refused("needs a folder outside", "server", "--from", str(self.mod), MINECRAFT_PORT=P[3])
        # A mark that came along with a copied folder is not enough.
        game = self.start("server", MINECRAFT_PORT=P[4])
        self.said(self.folder(P[4]), game)
        (runs / P[5]).mkdir()
        (runs / f"{P[5]}/.minecraft-copy").write_text((runs / f"{P[4]}/.minecraft-copy").read_text())
        self.refused("was not made by this script", "server", MINECRAFT_PORT=P[5])
        self.assertTrue((runs / f"{P[1]}/game/precious").exists() and (outside / "build/precious").exists())

    def test_a_folder_that_cannot_be_emptied_ends_the_run(self) -> None:
        game = self.start("server", MINECRAFT_PORT=P[1])
        self.said(self.folder(P[1]), game)
        (self.folder(P[1]) / "stop").touch()
        game.wait(30)
        self.folder(P[1]).chmod(0o500)
        self.addCleanup(self.folder(P[1]).chmod, 0o700)
        again = self.start("server", MINECRAFT_PORT=P[1])
        self.assertEqual(again.wait(30), 1)
        self.assertIn("Permission denied", again.stderr.read())

    def test_two_checkouts_never_share_a_port(self) -> None:
        other = self.checkout("two")
        self.said(self.folder(P[1]), self.start("server", MINECRAFT_PORT=P[1]))
        self.refused("in use by another copy", "server", root=other, MINECRAFT_PORT=P[1])
        ports = set()
        for root in (self.root, other):
            game = self.start("server", root=root)
            end = time.monotonic() + 30
            while not (found := list(root.glob("mod/runs/258*/game/said.json"))):
                self.assertLess(time.monotonic(), end)
                self.assertIsNone(game.poll())
                time.sleep(0.02)
            ports.add(found[0].parents[1].name)
        self.assertEqual(len(ports), 2)

    def test_a_port_used_by_another_program_is_refused(self) -> None:
        with socket.socket() as s:
            s.bind(("", 0))
            s.listen()
            self.refused("in use by another copy or program", "server", MINECRAFT_PORT=str(s.getsockname()[1]))

    def test_a_killed_wrapper_keeps_port_and_folder_until_its_game_has_ended(self) -> None:
        wrapper = self.start("gameTestServer", MINECRAFT_PORT=P[1], STUBBORN="1")
        pid, folder = self.said(self.folder(P[1]), wrapper)["pid"], self.folder(P[1])
        world = (folder / "world").resolve()
        wrapper.kill()
        wrapper.wait(30)
        end = time.monotonic() + 30
        while not (folder / "asked").exists():  # the game was told to stop, and takes its time
            self.assertLess(time.monotonic(), end)
            time.sleep(0.02)
        self.refused("in use by another copy", "gameTestServer", MINECRAFT_PORT=P[1])
        self.assertTrue((folder / "said.json").exists() and world.is_dir())
        os.kill(pid, signal.SIGKILL)
        with contextlib.suppress(OSError):  # it may be gone between one look and the next
            while "State:\tZ" not in Path(f"/proc/{pid}/status").read_text():
                time.sleep(0.02)
        again = self.start("gameTestServer", MINECRAFT_PORT=P[1], TESTS="2", CODE="0")
        self.assertEqual(again.wait(30), 0)
        self.assertFalse(world.exists())  # what the killed run left in memory is gone too

    def test_a_killed_wrapper_keeps_the_build_lock_until_gradle_has_ended(self) -> None:
        (self.mod / "gradlew").write_text("#!/bin/sh\ntrap '' TERM\necho $$ > building.new; mv building.new building; exec sleep 60\n")
        wrapper = self.start("server", MINECRAFT_PORT=P[1])
        end = time.monotonic() + 30
        while not (self.mod / "building").exists():
            self.assertLess(time.monotonic(), end)
            time.sleep(0.02)
        wrapper.kill()
        wrapper.wait(30)
        with open(self.root / ".agent-tmp/gates/mod.lock") as lock:
            with self.assertRaises(BlockingIOError):
                fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            os.kill(int((self.mod / "building").read_text()), signal.SIGKILL)
            fcntl.flock(lock, fcntl.LOCK_EX)

    def test_game_tests_need_proof(self) -> None:
        for tests, code, result in (("", "0", 1), ("0", "0", 1), ("1", "0", 1), ("2", "0", 0), ("3", "0", 0), ("2", "5", 5)):
            with self.subTest(tests=tests, code=code):
                run = self.start("gameTestServer", MINECRAFT_PORT=P[1], TESTS=tests, CODE=code)
                self.assertEqual(run.wait(30), result)
        (self.mod / "src/Tests.java").unlink()  # nothing in the source: still not a success without a test
        self.assertEqual(self.start("gameTestServer", MINECRAFT_PORT=P[1], TESTS="0", CODE="0").wait(30), 1)

    def test_game_tests_need_a_look_at_what_is_left(self) -> None:
        run = self.start("gameTestServer", MINECRAFT_PORT=P[1], TESTS="2", CODE="0", UNSEEN="1")
        self.assertEqual(run.wait(30), 1)
        self.assertIn("nobody looked at the end", run.stderr.read())
        run = self.start("gameTestServer", MINECRAFT_PORT=P[1], TESTS="2", CODE="0", SAYS="[02:14:25] [Server thread/ERROR] [Stormkeel/]: STILL THERE of the server: [Shots.ALL[] -> ServerLevel]")
        self.assertEqual(run.wait(30), 1)
        self.assertIn("something was left of the server: [Shots.ALL[] -> ServerLevel]", run.stderr.read())

    def test_each_server_is_looked_at_after_its_own_tests(self) -> None:
        first = "[02:14:20] [Server thread/INFO] [Stormkeel/]: Nothing is left of the server"
        for says in first, "[02:14:20] [Server thread/INFO] [chat/]: somebody said: Nothing is left of the server":
            run = self.start("gameTestServer", MINECRAFT_PORT=P[1], TESTS="2", CODE="0", UNSEEN="1", SAYS="[02:14:19] [Server thread/INFO] [minecraft/GameTestServer]: All 2 required tests passed :)\n" + says)
            self.assertEqual(run.wait(30), 1, says)
            self.assertIn("nobody looked at the end", run.stderr.read())
        tests = "[02:14:19] [Server thread/INFO] [minecraft/GameTestServer]: All 2 required tests passed :)"
        run = self.start("gameTestServer", MINECRAFT_PORT=P[1], TESTS="2", CODE="0", SAYS=tests)  # only the second one was looked at
        self.assertEqual(run.wait(30), 1)
        for says in tests.replace("2 required", "0 required"), tests.replace("2 required", "0 required") + "\n" + first:  # one without a test, looked at or not
            self.assertEqual(self.start("gameTestServer", MINECRAFT_PORT=P[1], TESTS="2", CODE="0", SAYS=says).wait(30), 1)
        run = self.start("gameTestServer", MINECRAFT_PORT=P[1], TESTS="2", CODE="0", SAYS=tests + "\n" + first)
        self.assertEqual(run.wait(30), 0)

    def test_game_tests_without_memory_end_at_once_and_say_so(self) -> None:
        for code, ends in ("3", 3), ("0", 1):
            run = self.start("gameTestServer", MINECRAFT_PORT=P[1], TESTS="2", CODE=code, SAYS="Terminating due to java.lang.OutOfMemoryError: Java heap space")
            self.assertEqual(run.wait(30), ends)
            self.assertIn("had no memory left (Java heap space)", run.stderr.read())
            self.assertIn("-XX:+ExitOnOutOfMemoryError", json.loads((self.folder(P[1]) / "said.json").read_text())["args"])
        server = self.start("server", MINECRAFT_PORT=P[2])
        self.assertNotIn("-XX:+ExitOnOutOfMemoryError", self.said(self.folder(P[2]), server)["args"])

    def test_game_tests_refuse_ways_around_the_build_or_the_game(self) -> None:
        for args in (["--gradle=--dry-run"], ["--gradle=-x"], ["--gradle=classes"], ["--jvm=-version"], ["--", "--help"],
                     ["--jvm=-Dfml.modFolders=x"], ["--jvm=-Dneutron.native.dir=x"], ["--jvm=@file"], ["--jvm=-XX:Flags=x"], ["--keep"], ["--from=."]):
            with self.subTest(args):
                self.refused("game tests do not accept", "gameTestServer", *args)
        for gone in ("--root=.", "--dir=."):
            self.assertEqual(self.start("gameTestServer", gone, TESTS="2", CODE="0").wait(30), 2)
        ok = self.start("gameTestServer", "--gradle=-Pa=b", "--jvm=-Xmx1G", "--jvm=-Dneutron.build=x", TESTS="2", CODE="0")
        self.assertEqual(ok.wait(30), 0)

    def test_an_old_launch_file_is_never_used(self) -> None:
        self.assertEqual(self.start("gameTestServer", TESTS="2", CODE="0").wait(30), 0)
        (self.mod / "gradlew").write_text("#!/bin/sh\nexit 0\n")
        self.refused("the build did not write", "gameTestServer", TESTS="2", CODE="0")

    def test_thread_limit_and_extra_arguments(self) -> None:
        game = self.start("client", "--jvm=-Xmx1G", "--", "--quickPlayPath", "played.json", "--username", "Bob", MINECRAFT_PORT=P[1], MINECRAFT_THREADS="3")
        args = self.said(self.folder(f"{P[1]}-client"), game)["args"]
        self.assertIn("-XX:ActiveProcessorCount=3", args)
        self.assertLess(args.index("-Xmx3G"), args.index("-Xmx1G"))
        self.assertEqual(args[-3:], ["played.json", "--username", "Bob"])
        self.assertNotIn("-Dneutron.endIfRefused=true", args)  # somebody plays, and reads the screen; the path is only a log
        visit = self.start("client", "--", "--quickPlaySingleplayer", "look", MINECRAFT_PORT=P[2])
        self.assertIn("-Dneutron.endIfRefused=true", self.said(self.folder(f"{P[2]}-client"), visit)["args"])

    def test_a_failed_build_starts_nothing(self) -> None:
        (self.mod / "fail").touch()
        self.assertEqual(self.start("server", MINECRAFT_PORT=P[1]).wait(30), 3)


if __name__ == "__main__":
    unittest.main()
