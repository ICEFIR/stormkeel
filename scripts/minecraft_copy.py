#!/usr/bin/env python3
"""Start one Minecraft copy that shares nothing with the others, so several can run from one checkout.

    python3 scripts/minecraft_copy.py gameTestServer
    python3 scripts/minecraft_copy.py server --port 25700
    python3 scripts/minecraft_copy.py client --gradle=-Pharness=crew -- --username Bob --width 1280

Gradle compiles the mod, one build at a time per checkout. The copy then takes its own snapshot of the classes,
resources and native library and starts as a direct child process, not under the Gradle daemon. So a later build
cannot change a running game, and stopping this command stops the game.

Each copy gets a fresh folder, mod/run/copies/<port>, with its own world, config and logs. It is emptied when the
next copy takes the same port. `--dir` uses a folder you prepared instead and never empties it. Game tests keep
their fresh world in memory and drop it at the end: writing it to a busy disk took longer than the tests.
Environment: MINECRAFT_PORT sets the port, MINECRAFT_THREADS limits the threads the game thinks it has.
"""
from __future__ import annotations

import argparse
import ctypes
import fcntl
import os
import shlex
import shutil
import signal
import socket
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
JDK_21 = Path("/usr/lib/jvm/java-21-openjdk")
HEAP = {"client": "3G"}  # every other run gets 2G; Java would otherwise take a quarter of the machine
MEMORY_DISK = Path("/dev/shm")
PORTS = range(25800, 25900)  # used when nobody gave a port
PR_SET_PDEATHSIG = 1


def port_is_free(port: int) -> bool:
    with socket.socket() as s:
        try:
            s.bind(("127.0.0.1", port))
            return True
        except OSError:
            return False


def claim(folder: Path):
    """Hold the folder for as long as the game lives; None if another copy has it. The lock file sits beside it."""
    folder.parent.mkdir(parents=True, exist_ok=True)
    lock = open(folder.with_name(folder.name + ".lock"), "w")
    try:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except BlockingIOError:
        lock.close()
        return None
    os.set_inheritable(lock.fileno(), True)  # the game process keeps it
    return lock


def claim_or_exit(folder: Path):
    if held := claim(folder):
        return held
    sys.exit(f"minecraft-copy: another copy is using {folder}")


def choose_port(copies: Path, name: str) -> tuple[int, Path, object]:
    """The lowest port that no copy and no other program uses, so the folders do not pile up."""
    for port in PORTS:
        folder = copies / name.format(port)
        if port_is_free(port) and (held := claim(folder)):
            return port, folder, held
    sys.exit("minecraft-copy: no free port left")


def compile_mod(root: Path, run: str, gradle_args: list[str]) -> None:
    task = run[0].upper() + run[1:]
    env = dict(os.environ)
    if not env.get("JAVA_HOME") and JDK_21.is_dir():
        env["JAVA_HOME"] = str(JDK_21)
    command = ["./gradlew", "-q", "classes", f"prepare{task}Run", f"create{task}LaunchScript", *gradle_args]
    code = subprocess.run(command, cwd=root / "mod", env=env).returncode
    if code:
        sys.exit(code)


def snapshot(root: Path, run: str, to: Path) -> list[str]:
    """Copy what a later build could replace, and return the command that starts the game from the copy."""
    build = root / "mod" / "build"
    shutil.rmtree(to, ignore_errors=True)
    (to / "moddev").mkdir(parents=True)
    for part in ("classes/java/main", "resources/main"):
        if (build / part).is_dir():
            shutil.copytree(build / part, to / part)
    native = root / "sim" / "target" / "release"
    (to / "native").mkdir()
    for name in ("libneutron_ffi.so", "libneutron_ffi.dylib"):
        if (native / name).is_file():
            shutil.copy2(native / name, to / "native")

    moved = {str(build / "classes"): str(to / "classes"), str(build / "resources"): str(to / "resources"),
             str(build / "moddev" / run): str(to / "moddev" / run), str(native): str(to / "native")}

    def own(text: str) -> str:
        for old, new in moved.items():
            text = text.replace(old, new)
        return text

    for path in (build / "moddev").glob(f"{run}*"):
        (to / "moddev" / path.name).write_text(own(path.read_text()))
    script = own((build / "moddev" / f"run{run[0].upper()}{run[1:]}.sh").read_text())
    return shlex.split(script[script.index("exec ") + 5:].rstrip().removesuffix(")"))


def write_port(folder: Path, port: int) -> None:
    path = folder / "server.properties"
    lines = path.read_text().splitlines() if path.exists() else []
    kept = [line for line in lines if not line.startswith(("server-port=", "query.port="))]
    path.write_text("\n".join([*kept, f"server-port={port}", f"query.port={port}"]) + "\n")


def play(command: list[str]) -> int:
    """Run the game as a child, pass signals on to it and return its exit code."""
    signals = (signal.SIGINT, signal.SIGTERM, signal.SIGHUP)
    child: list[subprocess.Popen] = []
    for number in signals:
        signal.signal(number, lambda n, _: child[0].send_signal(n) if child else sys.exit(128 + n))
    child.append(subprocess.Popen(command, preexec_fn=end_with_parent))
    code = child[0].wait()
    return 128 - code if code < 0 else code


def end_with_parent() -> None:
    if sys.platform == "linux":  # never outlive the command that started it
        ctypes.CDLL(None).prctl(PR_SET_PDEATHSIG, signal.SIGTERM)


def main(argv: list[str]) -> None:
    split = argv.index("--") if "--" in argv else len(argv)
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("run", help="a run from mod/build.gradle: gameTestServer, server or client")
    parser.add_argument("--port", type=int, default=int(os.environ.get("MINECRAFT_PORT") or 0))
    parser.add_argument("--dir", type=Path, help="game folder to use as it is, instead of a fresh one")
    parser.add_argument("--gradle", action="append", default=[], metavar="ARG", help="extra Gradle argument, e.g. -Pname=value")
    parser.add_argument("--jvm", action="append", default=[], metavar="ARG", help="extra Java argument")
    parser.add_argument("--root", type=Path, default=ROOT, help=argparse.SUPPRESS)
    options, game_args = parser.parse_args(argv[:split]), argv[split + 1:]
    root, port = options.root.resolve(), options.port
    copies = root / "mod" / "run" / "copies"
    name = "{}-client" if options.run == "client" else "{}"  # a client may share the port of the server it joins
    if port:
        copy = copies / name.format(port)
        held = [claim_or_exit(copy)]
    else:
        port, copy, lock = choose_port(copies, name)
        held = [lock]
    shutil.rmtree(copy, ignore_errors=True)
    folder = options.dir.resolve() if options.dir else copy / "game"
    if options.dir:
        held.append(claim_or_exit(folder))
    folder.mkdir(parents=True, exist_ok=True)

    build_lock = root / ".agent-tmp" / "gates" / "mod.lock"
    build_lock.parent.mkdir(parents=True, exist_ok=True)
    with open(build_lock, "w") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        compile_mod(root, options.run, options.gradle)
        command = snapshot(root, options.run, copy / "build")

    if options.run != "client":
        write_port(folder, port)
        eula = root / "mod" / "run" / "eula.txt"  # accepted once per checkout, by a person
        if eula.exists() and not (folder / "eula.txt").exists():
            shutil.copy2(eula, folder)
    java = [f"-Xmx{HEAP.get(options.run, '2G')}", f"-Dneutron.port={port}"]
    if threads := os.environ.get("MINECRAFT_THREADS"):
        java.append(f"-XX:ActiveProcessorCount={threads}")
    main_class = command.index("net.neoforged.devlaunch.Main")
    # Later Java arguments win, so what the run or the caller asks for beats our defaults.
    command = [command[0], *java, *command[1:main_class], *options.jvm, *command[main_class:], *game_args]
    print(f"minecraft-copy: {options.run} on port {port} in {folder}", flush=True)
    os.chdir(folder)
    end_with_parent()
    if options.run == "gameTestServer" and not options.dir and MEMORY_DISK.is_dir():
        with tempfile.TemporaryDirectory(prefix="minecraft-copy-", dir=MEMORY_DISK) as memory:
            (folder / "world").symlink_to(memory)
            code = play(command)
            (folder / "world").unlink()
        sys.exit(code)
    os.execv(command[0], command)


if __name__ == "__main__":
    main(sys.argv[1:])
