#!/usr/bin/env python3
"""Two real clients on one flying ship: `just ships-two-players`. Run by hand, it needs a display and about 7 GB.

Alice hosts a throwaway world, Bob joins it. Both follow a script (`TwoPlayers.java`), and Alice's server judges. Once she
closes the world and opens it again. Nobody has to log in there, so it must listen on this computer alone: each time it
opens, this command looks at the address and ends the run if anyone else could reach it.

The run passes only if the script ran through and Alice's game then ended by itself without an error. Neither client
outlives this command, which ends after five minutes, and the world is deleted however it ends. The output has the logs.
"""
from __future__ import annotations

import os
import re
import shutil
import signal
import subprocess
import sys
import threading
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
LIMIT = 300  # seconds, with the build
OPENED = "TWO PLAYERS listening"
PASSED = "TWO PLAYERS PASSED"
FOLDER = re.compile(r"minecraft-copy: client on port \d+ in (.+)")
OPENINGS = 2  # before and after the restart
LOOPBACK = {"0100007F", "0000000000000000FFFF00000100007F"}  # 127.0.0.1, which Bob calls, and the same as Linux writes it for IPv6 sockets


def listeners(port: int) -> set[str]:
    """The addresses on which this computer takes connections to a port, as the kernel writes them."""
    found = set()
    for table in ("/proc/net/tcp", "/proc/net/tcp6"):
        for line in Path(table).read_text().splitlines()[1:]:
            address, state = line.split()[1], line.split()[3]
            if state == "0A" and int(address.split(":")[1], 16) == port:
                found.add(address.split(":")[0])
    return found


def play(clients: dict[str, list[str]], port: int, world: str, limit: float = LIMIT) -> str | None:
    """Runs both to the end and cleans up. The reason if it did not pass. The first client is the host and says where it plays."""
    faults: list[str] = []
    openings = 0
    folder: Path | None = None
    passed = threading.Event()

    def show(name: str, client: subprocess.Popen) -> None:
        nonlocal openings, folder
        for line in client.stdout:
            print(f"{name}: {line}", end="", flush=True)
            if name != host:
                continue
            if found := FOLDER.match(line):
                folder = Path(found[1])
            elif line.rstrip().endswith(PASSED):
                passed.set()
            elif line.rstrip().endswith(OPENED):
                openings += 1
                if not (heard := listeners(port)) or not heard <= LOOPBACK:
                    faults.append(f"the world must listen on this computer alone, it listens on {sorted(heard) or 'nothing'}")

    host = next(iter(clients))
    games: dict[str, subprocess.Popen] = {}
    readers = []
    try:
        for name, command in clients.items():
            games[name] = subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, errors="replace")
            readers.append(threading.Thread(target=show, args=(name, games[name]), daemon=True))
            readers[-1].start()
        end = time.monotonic() + limit
        while games[host].poll() is None and not faults:
            early = [name for name, game in games.items() if name != host and game.poll() is not None]
            if early and not passed.is_set():
                faults.append(f"{early[0]}'s game ended too early")
            elif time.monotonic() > end:
                faults.append(f"it took more than {limit} seconds")
            else:
                time.sleep(0.1)
        code = games[host].poll()
        readers[0].join(5 if code is not None else 0)  # the last lines
        if not faults:
            if code:
                faults.append(f"{host}'s game ended with {code}")
            elif not passed.is_set():
                faults.append("the script did not run through")
            elif openings != OPENINGS:
                faults.append(f"the world opened {openings} times, not {OPENINGS}")
    finally:
        # Each is the game itself or the start of it, never a wrapper. Being stopped again must not leave one behind.
        for number in (signal.SIGINT, signal.SIGTERM):
            signal.signal(number, signal.SIG_IGN)
        for game in games.values():
            game.terminate()
        for game in games.values():
            try:
                game.wait(20)
            except subprocess.TimeoutExpired:
                game.kill()
                game.wait()
        for reader in readers:
            reader.join(5)
        for game in games.values():
            game.stdout.close()
        if folder and (saved := folder / "saves" / world).exists():  # Its name is of this run alone.
            try:
                shutil.rmtree(saved)
            except OSError as why:
                faults.append(f"the world could not be deleted: {why}")
        elif not faults:
            faults.append(f"the world of this run is not where it should be, in {folder}")
    return faults[0] if faults else None


def main() -> int:
    first = int(os.environ.get("MINECRAFT_PORT") or 25890)
    world = f"two-players-{os.getpid()}-{time.time_ns()}"
    signal.signal(signal.SIGTERM, lambda *_: sys.exit(143))
    clients = {
        name: [sys.executable, str(ROOT / "scripts/minecraft_copy.py"), "client", "--project", "ships", "--port", str(first + number),
               "--jvm=-Xmx2G", f"--jvm=-Dneutron.ships.player={name}", f"--jvm=-Dneutron.ships.port={first + 2}",
               f"--jvm=-Dneutron.ships.world={world}", "--", "--username", name]
        for number, name in enumerate(("Alice", "Bob"))
    }
    fault = play(clients, first + 2, world)
    print(f"two-players: FAILED: {fault}" if fault else "two-players: passed", flush=True)
    return 1 if fault else 0


if __name__ == "__main__":
    sys.exit(main())
