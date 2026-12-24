#!/usr/bin/env python3
"""Start one Minecraft copy that shares nothing with the others, so several can run from one checkout.

    python3 scripts/minecraft_copy.py gameTestServer
    python3 scripts/minecraft_copy.py server --port 25700
    python3 scripts/minecraft_copy.py client --gradle=-Pname=value -- --username Bob --width 1280

Gradle compiles the mod, one build at a time per checkout. The copy then takes its own snapshot of that build and
starts as a direct child process, not under the Gradle daemon. So a later build cannot change a running game, and
stopping this command stops the game.

Each copy gets a fresh folder, mod/runs/<port>, with its own world, config and logs. It is emptied when the next
copy takes the same port. `--from` fills the fresh folder with a copy of one you prepared, and
gives saved players without gravity their weight back: such a player hangs in the air and climbs no step. `--keep` plays in the one
lasting folder of the checkout, mod/run, instead. Game tests take neither, keep their world in memory and drop it at
the end: writing it to a busy disk took longer than the tests.
A client that is sent into a world (`-- --quickPlaySingleplayer NAME`) ends with an error if the mod refuses that world.
`--project ships` starts the ship module in ships/ instead of the mod in mod/; its folders and build are its own.
Environment: MINECRAFT_PORT sets the port, MINECRAFT_THREADS limits the threads the game thinks it has.

A game test run succeeds only if the game says that all required tests passed, and names at least as many as the
source has. The game itself holds the locks on its port and folders, so they stay taken until it has ended.
"""
from __future__ import annotations

import argparse
import ctypes
import fcntl
import gzip
import hashlib
import os
import re
import shlex
import shutil
import signal
import socket
import stat
import struct
import subprocess
import sys
import tempfile
import zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
TESTS, CLIENT = "gameTestServer", "client"
HEAP = {CLIENT: "3G"}  # every other run gets 2G; Java would otherwise take a quarter of the machine
MEMORY_DISK = Path("/dev/shm")
PORTS = range(25800, 25900)  # used when nobody gave a port
MARK = ".minecraft-copy"  # inside each folder this script made; only such a folder is ever deleted
NO_MEMORY = "Terminating due to java.lang.OutOfMemoryError"  # Java itself says so with ExitOnOutOfMemoryError
PASSED = re.compile(r"\[minecraft/GameTestServer\]: All (\d+) required tests passed")
# Said by the mod when the server has stopped: whether anything of ours still leads to its worlds (D-119).
NOTHING_LEFT = re.compile(r"/INFO\] \[[^]]*\]: Nothing is left of the server$")
STILL_THERE = re.compile(r"/ERROR\] \[[^]]*\]: STILL THERE of (.*)")
# Game tests must compile and run this checkout's mod, so nothing that could skip or replace that is accepted.
SAFE_GRADLE = re.compile(r"-P\w[\w.-]*=.*")
SAFE_JVM = re.compile(r"-Xm[sx]\w+|-XX:(?!Flags=|VMOptionsFile=).+|-Dneutron\.(?!native\.)[\w.]+=.*")
PR_SET_PDEATHSIG = 1
GRAVITY = 0.08  # of a player, in blocks per tick and tick
ENDS = {signal.SIGINT, signal.SIGTERM, signal.SIGHUP}


def fail(why: str):
    sys.exit(f"minecraft-copy: {why}")


# --- locks: open files that the game inherits, so they last exactly as long as the game ---

def take_file(path: Path, wait: bool = False) -> int | None:
    lock = os.open(path, os.O_RDWR | os.O_CREAT | os.O_NOFOLLOW, 0o600)
    try:
        fcntl.flock(lock, fcntl.LOCK_EX | (0 if wait else fcntl.LOCK_NB))
    except BlockingIOError:
        os.close(lock)
        return None
    os.set_inheritable(lock, True)
    return lock


def runtime_folder() -> Path:
    """One folder for all checkouts of this user."""
    folder = Path(os.environ.get("XDG_RUNTIME_DIR") or f"{tempfile.gettempdir()}/user-{os.getuid()}") / "minecraft-copy"
    folder.mkdir(mode=0o700, parents=True, exist_ok=True)
    if folder.is_symlink() or folder.stat().st_uid != os.getuid():
        fail(f"{folder} does not belong to you")
    return folder


def port_is_free(port: int) -> bool:
    with socket.socket() as s:
        s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        try:
            s.bind(("", port))
            return True
        except OSError:
            return False


def take_port(port: int, run: str, runs: Path) -> tuple[Path, list[int]] | None:
    """Claim a port in every checkout, and its folder in this one. A client only borrows its server's number."""
    locks = []
    if run != CLIENT:
        locks.append(take_file(runtime_folder() / f"{port}.lock"))
        if locks[0] is None:
            return None
    folder = runs / (f"{port}-client" if run == CLIENT else str(port))
    locks.append(take_file(runs / f"{folder.name}.lock"))
    if locks[-1] is not None and (run == CLIENT or port_is_free(port)):
        return folder, locks
    for lock in locks:
        if lock is not None:
            os.close(lock)
    return None


# --- folders this script makes, and may therefore delete ---

def mark_of(folder: Path) -> str:
    """Names this very folder: a copy of it, or another one put in its place, does not match."""
    info = os.lstat(folder)
    return f"made by minecraft_copy.py: {info.st_dev}:{info.st_ino}\n"


def remove(folder: Path) -> None:
    if not os.path.lexists(folder):
        return
    info, mark = os.lstat(folder), folder / MARK
    if not stat.S_ISDIR(info.st_mode) or info.st_uid != os.getuid() or mark.is_symlink() or not mark.is_file() \
            or mark.read_text() != mark_of(folder):
        fail(f"{folder} was not made by this script, so it is not deleted; move it away")
    shutil.rmtree(folder)  # never follows links, and any error ends the run


def make_fresh(folder: Path) -> None:
    remove(folder)
    folder.mkdir()
    (folder / MARK).write_text(mark_of(folder))


def replace_file(path: Path, text: str) -> None:
    """Put a new file in place of the old one. A link there is replaced, never followed."""
    with tempfile.NamedTemporaryFile("w", dir=path.parent, delete=False) as new:
        new.write(text)
    os.chmod(new.name, 0o644)
    os.replace(new.name, path)


# --- build ---

# --- worlds ---

def own_gravity(data: bytes, player: tuple[str, ...]) -> tuple[int, float] | None:
    """Where the base value of a saved player's gravity stands in a file (NBT, unpacked), and the value. `player` is the
    way to the player from the root. What they ride or carry has attributes too, but lies on another way."""
    sizes = {1: 1, 2: 2, 3: 4, 4: 8, 5: 4, 6: 8}
    entry = (*player, "attributes", "[]")
    found = None

    def number(kind: str, at: int) -> float:
        return struct.unpack_from(kind, data, at)[0]

    def text(at: int) -> tuple[str, int]:
        end = at + 2 + number(">H", at)
        return data[at + 2:end].decode(errors="replace"), end

    def skip(kind: int, at: int, way: tuple[str, ...]) -> int:
        """Reads one value and returns where the next begins."""
        nonlocal found
        if at > len(data):
            raise ValueError("the file ends too early")
        if kind in sizes:
            return at + sizes[kind]
        if kind in (7, 11, 12):
            return at + 4 + number(">i", at) * {7: 1, 11: 4, 12: 8}[kind]
        if kind == 8:
            return text(at)[1]
        if kind == 9:
            inner, count, at = data[at], max(number(">i", at + 1), 0), at + 5
            if inner in sizes:
                return at + count * sizes[inner]
            for _ in range(count):
                at = skip(inner, at, (*way, "[]"))
            return at
        if kind != 10:
            raise ValueError(f"no kind {kind} of value")
        name = base = None
        while inner := data[at]:
            key, at = text(at + 1)
            if (inner, key) == (8, "id"):
                name = text(at)[0]
            elif (inner, key) == (6, "base"):
                base = at
            at = skip(inner, at, (*way, key))
        if way == entry and name == "minecraft:generic.gravity" and base is not None:
            found = base, number(">d", base)
        return at + 1

    if data[:1] == b"\x0a":
        skip(10, text(1)[1], ())
    return found


def restore_gravity(folder: Path) -> None:
    """A tour that hovers saves its player with gravity 0, and every later walk in a copy of that world sticks."""
    players = [(file, ("Data", "Player")) for file in folder.rglob("level.dat")] + [(file, ()) for file in folder.rglob("playerdata/*.dat")]
    for file, player in sorted(players):
        try:
            data = bytearray(gzip.decompress(file.read_bytes()))
            gravity = own_gravity(data, player)
        except (OSError, EOFError, ValueError, IndexError, RecursionError, struct.error, zlib.error):
            continue  # the game says better than we could what is wrong with a world
        if gravity and gravity[1] == 0:  # any other value was somebody's wish
            struct.pack_into(">d", data, gravity[0], GRAVITY)
            file.write_bytes(gzip.compress(data))
            print(f"minecraft-copy: gravity of the saved player was 0, now {GRAVITY}: {file.relative_to(folder)}", flush=True)


def compile_mod(project: Path, run: str, gradle_args: list[str], lock: int) -> None:
    task = run[0].upper() + run[1:]
    (project / f"build/moddev/run{task}.sh").unlink(missing_ok=True)  # so an old one can never be used
    command = [str(project.parent / "mod/gradlew"), "-q", "classes", f"prepare{task}Run", f"create{task}LaunchScript", *gradle_args]
    code = subprocess.run(command, cwd=project, pass_fds=[lock], preexec_fn=end_with_parent).returncode
    if code:
        sys.exit(code if code > 0 else 128 - code)


def snapshot(project: Path, run: str, to: Path) -> list[str]:
    """Copy what a later build could replace, and return the command that starts the game from the copy."""
    build, native = project / "build", project.parent / "sim/target/release"
    (to / "moddev/artifacts").mkdir(parents=True)
    (to / "native").mkdir()
    for part in ("classes/java/main", "resources/main"):
        if (build / part).is_dir():
            shutil.copytree(build / part, to / part)
    for name in ("libneutron_ffi.so", "libneutron_ffi.dylib"):
        if (native / name).is_file():
            shutil.copy2(native / name, to / "native")

    script = build / f"moddev/run{run[0].upper()}{run[1:]}.sh"
    if not script.is_file():
        fail(f"the build did not write {script}")
    texts = {path.name: path.read_text() for path in [script, *(build / "moddev").glob(f"{run}*")]}
    for jar in (build / "moddev/artifacts").glob("*.jar"):
        if any(str(jar) in text for text in texts.values()):
            shutil.copy2(jar, to / "moddev/artifacts")
    for name in texts:
        for part in ("classes", "resources", "moddev"):
            texts[name] = texts[name].replace(f"{build / part}/", f"{to / part}/")
        texts[name] = texts[name].replace(str(native), str(to / "native"))
        (to / "moddev" / name).write_text(texts[name])
    start = texts[script.name]
    return shlex.split(start[start.index("exec ") + 5:].rstrip().removesuffix(")"))


def tests_in_source(project: Path) -> int:
    return sum(len(re.findall(r"^\s*@GameTest\b", path.read_text(), re.MULTILINE))
               for path in (project / "src").rglob("*.java"))


# --- run ---

def end_with_parent() -> None:
    if sys.platform == "linux":  # never outlive the command that started it
        ctypes.CDLL(None).prctl(PR_SET_PDEATHSIG, signal.SIGTERM)


def run_tests(command: list[str], locks: list[int], expected: int) -> int:
    """Run the tests, show their output, and accept them only with proof that enough of them passed.

    The caller has blocked ENDS. They are let through once the game is known. It has ended when this returns or raises.
    """
    def begin() -> None:
        end_with_parent()
        for number in ENDS:
            signal.signal(number, signal.SIG_DFL)  # one that waits already ends the game before it starts
        signal.pthread_sigmask(signal.SIG_UNBLOCK, ENDS)

    game = subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, errors="replace",
                            pass_fds=locks, preexec_fn=begin)
    try:
        for number in ENDS:
            signal.signal(number, lambda n, _: game.send_signal(n))
        signal.pthread_sigmask(signal.SIG_UNBLOCK, ENDS)
        servers, no_memory, looked, unseen, still_there = [], "", False, False, []  # how many tests passed on each
        for line in game.stdout:
            print(line, end="", flush=True)
            if NO_MEMORY in line:
                no_memory = line.partition(NO_MEMORY)[2].strip(" :\n") or "out of memory"
            if found := PASSED.search(line):
                unseen |= bool(servers) and not looked  # each server is looked at after its own tests
                servers.append(int(found[1]))
                looked = False
            looked |= bool(NOTHING_LEFT.search(line.rstrip()))
            if found := STILL_THERE.search(line):
                still_there.append(found[1].strip())
        code = game.wait()
    finally:
        game.kill()  # does nothing if it has ended
        game.wait()
    if no_memory:
        print(f"minecraft-copy: FAILED: the game had no memory left ({no_memory}) and was ended at once, or it might have waited for ever; "
              f"what it was testing need not be at fault. --jvm=-Xmx3G gives it more", file=sys.stderr)
        return code or 1
    if code:
        return 128 - code if code < 0 else code
    passed = min(servers, default=0)
    if passed < max(1, expected):
        print(f"minecraft-copy: FAILED: {passed} required tests passed, but the source has {expected}", file=sys.stderr)
        return 1
    if still_there or unseen or not looked:
        print(f"minecraft-copy: FAILED: all tests passed, but " + (f"something was left of {'; '.join(still_there)}" if still_there
              else "nobody looked at the end whether anything of the server was left"), file=sys.stderr)
        return 1
    return 0


def main(argv: list[str]) -> None:
    split = argv.index("--") if "--" in argv else len(argv)
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter,
                                     allow_abbrev=False)
    parser.add_argument("run", help="a run from build.gradle: gameTestServer, server or client")
    parser.add_argument("--project", choices=("mod", "ships"), action="append", help="the Gradle project to start (default mod)")
    parser.add_argument("--port", type=int, default=int(os.environ.get("MINECRAFT_PORT") or 0))
    where = parser.add_mutually_exclusive_group()
    where.add_argument("--keep", action="store_true", help="play in mod/run, which keeps its world and settings")
    where.add_argument("--from", type=Path, dest="source", metavar="DIR", help="start with a copy of this game folder")
    parser.add_argument("--gradle", action="append", default=[], metavar="ARG", help="extra Gradle argument, e.g. -Pname=value")
    parser.add_argument("--jvm", action="append", default=[], metavar="ARG", help="extra Java argument")
    options, game_args = parser.parse_args(argv[:split]), argv[split + 1:]
    if len(options.project or []) > 1:  # each recipe names its own, so its name says what ran
        fail("the project is chosen already; use the recipe of the other project")
    # "check:gameTestServer" only checks the options. It is part of the first word, which the recipe writes, so that no
    # option of a caller can turn a test run into a mere check.
    run, only_check = options.run.removeprefix("check:"), options.run.startswith("check:")
    project = ROOT / (options.project or ["mod"])[0]
    if not re.fullmatch(r"[a-z]\w*", run):
        fail(f"'{run}' is not a run")
    if run == TESTS:
        refused = [a for a in options.gradle if not SAFE_GRADLE.fullmatch(a)]
        refused += [a for a in options.jvm if not SAFE_JVM.fullmatch(a)] + game_args
        refused += ["--keep"] * options.keep + ["--from"] * bool(options.source)
        if refused:
            fail(f"game tests do not accept {' '.join(refused)}: it could skip or change what is tested")
        for variable in ("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS"):  # the same options through a side door
            os.environ.pop(variable, None)

    if only_check:
        return

    runs = project / "runs"
    runs.mkdir(parents=True, exist_ok=True)
    if runs.resolve() != runs:
        fail(f"{runs} is a link")
    source = options.source.resolve() if options.source else None
    if source and (not source.is_dir() or source.is_relative_to(runs) or runs.is_relative_to(source)):
        fail(f"--from needs a folder outside {runs}, not {source}")

    ports = [options.port] if options.port else PORTS
    port, claimed = next(((p, c) for p in ports if (c := take_port(p, run, runs))), (0, None))
    if not claimed:
        fail(f"port {options.port} is in use by another copy or program" if options.port else "no free port left")
    copy, locks = claimed
    if options.keep:
        locks.append(take_file(runs / "keep.lock"))
        if locks[-1] is None:
            fail(f"another copy is using {project.name}/run")
    memory = MEMORY_DISK / f"minecraft-copy-{os.getuid()}-{hashlib.sha256(str(copy).encode()).hexdigest()[:16]}"
    remove(memory)  # left behind if an earlier run was killed; its game has ended, or we would not hold the port
    make_fresh(copy)
    folder = project / "run" if options.keep else copy / "game"
    if source:
        shutil.copytree(source, folder)  # links become real files, so the game never writes outside its folder
        restore_gravity(folder)
    folder.mkdir(exist_ok=True)
    if folder.resolve() != folder:
        fail(f"{folder} is a link")

    build_lock = ROOT / f".agent-tmp/gates/{project.name}.lock"
    build_lock.parent.mkdir(parents=True, exist_ok=True)
    building = take_file(build_lock, wait=True)
    compile_mod(project, run, options.gradle, building)
    command = snapshot(project, run, copy / "build")
    expected = tests_in_source(project)
    os.close(building)

    if run == "server":
        properties = folder / "server.properties"
        lines = properties.read_text().splitlines() if properties.exists() else []
        kept = [line for line in lines if not line.startswith(("server-port=", "query.port="))]
        replace_file(properties, "\n".join([*kept, f"server-port={port}", f"query.port={port}"]) + "\n")
        eula = project / "run/eula.txt"  # accepted once per checkout, by a person
        if eula.is_file() and not (folder / "eula.txt").exists():
            replace_file(folder / "eula.txt", eula.read_text())
    java = [f"-Xmx{HEAP.get(run, '2G')}"]
    if run == TESTS:
        java.append("-XX:+ExitOnOutOfMemoryError")  # else the game may wait for ever for a thread that died of it
    if threads := os.environ.get("MINECRAFT_THREADS"):
        java.append(f"-XX:ActiveProcessorCount={threads}")
    if any(arg.startswith("--quickPlaySingleplayer") for arg in game_args):  # it visits a world by itself; else it would wait for ever at the screen that says why not
        java.append("-Dneutron.endIfRefused=true")
    main_class = command.index("net.neoforged.devlaunch.Main")
    # Later Java arguments win, so what the run or the caller asks for beats our defaults.
    command = [command[0], *java, *command[1:main_class], *options.jvm, *command[main_class:], *game_args]
    print(f"minecraft-copy: {run} on port {port} in {folder}", flush=True)
    os.chdir(folder)
    if run != TESTS:
        end_with_parent()
        os.execv(command[0], command)
    # From here on being stopped waits, or it would leave the world behind.
    signal.pthread_sigmask(signal.SIG_BLOCK, ENDS)
    try:
        if MEMORY_DISK.is_dir():
            make_fresh(memory)
            (memory / "world").mkdir()
            (folder / "world").symlink_to(memory / "world")
        code = run_tests(command, locks, expected)
    finally:
        if (folder / "world").is_symlink():
            (folder / "world").unlink()
        remove(memory)
    sys.exit(code)


if __name__ == "__main__":
    main(sys.argv[1:])
