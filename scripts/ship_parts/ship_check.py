"""Runs the Rust program `sim/ship-check`, which does the heavy part of `clearance` and `swing_check`.

The program is built on first use and again whenever its sources change. Every Python process keeps one helper of
its own, never shared, that takes one request after the other. It ends when this process does, however that ends.
"""
from __future__ import annotations

import atexit
import hashlib
import json
import os
from pathlib import Path
import subprocess
import threading
from typing import IO, Any, Iterable

import numpy as np

from ship_parts.motion import Node

SIM = Path(__file__).resolve().parents[2] / "sim"
PROGRAM = SIM / "target" / "release" / ("ship-check.exe" if os.name == "nt" else "ship-check")
THREADS = int(os.environ.get("SHIP_CHECK_THREADS", 2))  # few enough to run beside other work

_helper: subprocess.Popen | None = None
_turn = threading.Lock()


class ShipCheckError(RuntimeError):
    """The program refused a request or could not be built."""


def _state() -> str:
    """Changes with the sources and with the program built from them."""
    sources = hashlib.sha256()
    for f in sorted([SIM / "Cargo.toml", SIM / "Cargo.lock", SIM / "ship-check" / "Cargo.toml", *(SIM / "ship-check" / "src").glob("*.rs")]):
        sources.update(f.name.encode() + b"\0" + f.read_bytes() + b"\0")
    built = PROGRAM.stat() if PROGRAM.exists() else None
    return f"{sources.hexdigest()} {built and (built.st_mtime_ns, built.st_size)}"


def program() -> Path:
    """The program, built from the present sources. Cargo's own lock lets several processes ask at once."""
    note = PROGRAM.with_name("ship-check.built")
    if not (note.exists() and note.read_text() == _state()):
        try:
            done = subprocess.run(["cargo", "build", "--release", "--quiet", "--package", "ship-check", "--manifest-path", str(SIM / "Cargo.toml"), "--target-dir", str(SIM / "target")], capture_output=True, text=True)
        except FileNotFoundError:
            raise ShipCheckError("checking a ship needs the Rust toolchain: cargo is not on the path") from None
        if done.returncode:
            raise ShipCheckError(f"cannot build ship-check:\n{done.stderr}")
        mine = note.with_suffix(f".{os.getpid()}")
        mine.write_text(_state())
        mine.replace(note)
    return PROGRAM


def _closed(pipe: IO[bytes]) -> IO[bytes]:
    try:
        pipe.close()
    except BrokenPipeError:  # it stopped listening before it had everything
        pass
    return pipe


def close() -> None:
    """End this process's helper."""
    global _helper
    helper, _helper = _helper, None
    if helper:
        for pipe in (helper.stdin, helper.stdout, helper.stderr):
            _closed(pipe)
        helper.wait()


def _forget() -> None:
    """In a forked child: let go of the parent's helper, whose input would otherwise stay open after the parent is gone."""
    global _helper, _turn
    helper, _helper, _turn = _helper, None, threading.Lock()
    if helper:
        nothing = os.open(os.devnull, os.O_RDWR)
        for pipe in (helper.stdin, helper.stdout, helper.stderr):
            os.dup2(nothing, pipe.fileno())
        os.close(nothing)
        helper.returncode = 0  # not this process's child


atexit.register(close)
if hasattr(os, "register_at_fork"):
    os.register_at_fork(after_in_child=_forget)


def ask(request: dict[str, Any], numbers: Iterable[np.ndarray]) -> Any:
    """The program's answer to one request and the arrays it announces."""
    global _helper
    with _turn:
        if _helper is None:
            _helper = subprocess.Popen([program(), "--serve", "--threads", str(THREADS)], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        helper, answer = _helper, b""
        try:
            helper.stdin.write(json.dumps(request).encode() + b"\n")
            for a in numbers:
                if a.size:
                    helper.stdin.write(np.ascontiguousarray(a, "<f8").data.cast("B"))
            helper.stdin.flush()
            answer = helper.stdout.readline()
        except BrokenPipeError:
            pass
        finally:  # refused, or interrupted halfway: this helper must not take another request
            if not answer:
                _closed(helper.stdin)
                said = helper.stderr.read().decode().strip()
                close()
    if not answer:
        raise ShipCheckError(said or "ship-check stopped without an answer")
    return json.loads(answer)


def nodes_sent(nodes: list[Node]) -> list[dict[str, Any]]:
    plain = lambda v: [float(x) for x in v]
    return [{"name": n.name, "parent": n.parent or None, "mesh": n.mesh or None, "at": plain(n.at), "scale": plain(n.scale), "axis": n.axis, "travel": bool(n.travel),
             "slide": None if n.slide is None else plain(n.slide), "effect": n.effect, "aim": n.aim, "aim_axis": float(n.aim_axis)} for n in nodes]
