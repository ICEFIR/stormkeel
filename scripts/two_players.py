#!/usr/bin/env python3
"""Two real clients on one flying ship: `just ships-two-players`. Run by hand, it needs a display and about 7 GB.

Alice hosts a throwaway world and opens it to the local network of this machine, Bob joins it. Both follow a script
(`TwoPlayers.java`), and Alice's server judges. Once she closes the world and opens it again. Neither client outlives this command, and it ends after five minutes.
"""
from __future__ import annotations

import os
import signal
import subprocess
import sys
import threading
import time
from pathlib import Path

COPY = Path(__file__).with_name("minecraft_copy.py")
LIMIT = 300  # seconds, with the build


def start(name: str, port: int, game_port: int) -> subprocess.Popen:
    command = [sys.executable, str(COPY), "client", "--project", "ships", "--port", str(port), "--jvm=-Xmx2G",
               f"--jvm=-Dneutron.ships.player={name}", f"--jvm=-Dneutron.ships.port={game_port}", "--", "--username", name]
    return subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, errors="replace")


def main() -> int:
    first = int(os.environ.get("MINECRAFT_PORT") or 25890)
    passed = threading.Event()

    def show(name: str, client: subprocess.Popen) -> None:
        for line in client.stdout:
            print(f"{name}: {line}", end="", flush=True)
            if name == "Alice" and line.rstrip().endswith("TWO PLAYERS PASSED"):
                passed.set()

    signal.signal(signal.SIGTERM, lambda *_: sys.exit(143))
    clients = []
    try:
        for number, name in enumerate(("Alice", "Bob")):
            clients.append(start(name, first + number, first + 2))
            threading.Thread(target=show, args=(name, clients[-1]), daemon=True).start()
        end = time.monotonic() + LIMIT
        while clients[0].poll() is None and time.monotonic() < end:
            if clients[1].poll() is not None:
                print("two-players: Bob's client ended too early", file=sys.stderr)
                break
            time.sleep(0.5)
        time.sleep(1)  # the last lines
    finally:
        for client in clients:
            client.terminate()  # each is the game itself or the start of it, never a wrapper
        for client in clients:
            try:
                client.wait(20)
            except subprocess.TimeoutExpired:
                client.kill()
    print("two-players: passed" if passed.is_set() else "two-players: FAILED", flush=True)
    return 0 if passed.is_set() else 1


if __name__ == "__main__":
    sys.exit(main())
