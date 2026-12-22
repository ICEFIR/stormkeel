"""Runs the Rust program `sim/ship-check`, which does the heavy part of `clearance` and `swing_check`.

The program is built on first use and again whenever its sources change. Every Python process keeps one helper of
its own, never shared, that takes one request after the other. It ends when this process does, however that ends.
Whatever goes wrong is an error, never an empty answer.
"""
from __future__ import annotations

import atexit
from collections.abc import Callable
import json
import math
import os
from pathlib import Path
import subprocess
import threading
from typing import IO, Any

import numpy as np

from ship_parts.motion import Node

SIM = Path(__file__).resolve().parents[2] / "sim"
PROGRAM = SIM / "target" / "release" / ("ship-check.exe" if os.name == "nt" else "ship-check")
THREADS = int(os.environ.get("SHIP_CHECK_THREADS", 2))  # few enough to run beside other work

SECONDS = float(os.environ.get("SHIP_CHECK_SECONDS", 900))  # after this long without an answer a check has failed
SOURCES = [SIM / "Cargo.toml", SIM / "Cargo.lock", SIM / "ship-check" / "Cargo.toml"]

_helper: subprocess.Popen | None = None
_built_from: list[tuple[str, int, int]] = []
_turn = threading.Lock()


class ShipCheckError(RuntimeError):
    """The program refused a request, gave no proper answer or could not be built. The ship is then not checked."""


def _sources() -> list[tuple[str, int, int]]:
    """Changes when a source does."""
    return [(f.name, (at := f.stat()).st_mtime_ns, at.st_size) for f in [*SOURCES, *sorted((SIM / "ship-check" / "src").glob("*.rs"))]]


def _start() -> subprocess.Popen:
    """A helper built from the present sources; it compares them with its own before it says it is ready.

    Cargo's own lock lets several processes ask for a build at once."""
    for _ in range(3):
        try:
            helper = subprocess.Popen([PROGRAM, "--serve", SIM, "--threads", str(THREADS)], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        except OSError:  # not built yet
            pass
        else:
            if helper.stdout.readline() == b"ready\n":
                return helper
            _end(helper)
        try:
            done = subprocess.run(["cargo", "build", "--release", "--quiet", "--package", "ship-check", "--manifest-path", str(SIM / "Cargo.toml"), "--target-dir", str(SIM / "target")], capture_output=True, text=True)
        except FileNotFoundError:
            raise ShipCheckError("checking a ship needs the Rust toolchain: cargo is not on the path") from None
        if done.returncode:
            raise ShipCheckError(f"cannot build ship-check:\n{done.stderr}")
    raise ShipCheckError("ship-check does not match its sources however often it is built; are they being edited?")


def program() -> Path:
    """The program, built from the present sources."""
    _end(_start())
    return PROGRAM


def _closed(pipe: IO[bytes]) -> IO[bytes]:
    try:
        pipe.close()
    except BrokenPipeError:  # it stopped listening before it had everything
        pass
    return pipe


def _end(helper: subprocess.Popen) -> None:
    helper.kill()  # it holds nothing worth saving, and may not be listening
    for pipe in (helper.stdin, helper.stdout, helper.stderr):
        _closed(pipe)
    helper.wait()


def close() -> None:
    """End this process's helper."""
    global _helper
    helper, _helper = _helper, None
    if helper:
        _end(helper)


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


def points(what: str, a: np.ndarray, *shape: int | None) -> np.ndarray:
    """The array as it is sent, if it has this shape; None stands for any length."""
    a = np.asarray(a)
    if a.ndim != len(shape) or any(want is not None and want != have for want, have in zip(shape, a.shape)):
        raise ValueError(f"{what}: expected an array of shape {shape}, not {a.shape}")
    return np.ascontiguousarray(a, "<f8")


def ask(request: dict[str, Any], numbers: list[np.ndarray], **wanted: Callable[[Any], bool]) -> dict[str, Any]:
    """The program's answer to one request and the points it announces, (..., 3) each.

    `wanted` names every field of a proper answer with its test. Anything else, and silence beyond `SECONDS`, is an
    error and ends the helper: a check that was not made must never look like a clear ship."""
    global _helper, _built_from
    text = json.dumps(request | {"points": sum(a.size for a in numbers) // 3}).encode() + b"\n"
    late = threading.Event()
    with _turn:
        if _helper is not None and _built_from != _sources():
            close()
        if _helper is None:
            _built_from = _sources()
            _helper = _start()
        helper, line, said = _helper, b"", ""

        def stop() -> None:
            late.set()
            helper.kill()

        clock = threading.Timer(SECONDS, stop)
        clock.daemon = True
        clock.start()
        answer = None
        try:
            helper.stdin.write(text)
            for a in numbers:
                if a.size:
                    helper.stdin.write(a.data.cast("B"))
            helper.stdin.flush()
        except BrokenPipeError:
            pass
        try:
            line = helper.stdout.readline()
            answer = json.loads(line) if line.endswith(b"\n") else None
        except ValueError:
            pass
        finally:
            good = isinstance(answer, dict) and answer.keys() == wanted.keys() and all(test(answer[k]) for k, test in wanted.items())
            if not good:  # refused, broken or interrupted halfway: this helper must not take another request
                if not line:
                    _closed(helper.stdin)
                    said = helper.stderr.read().decode(errors="replace").strip()
                close()
            clock.cancel()
    if late.is_set() and not good:
        raise ShipCheckError(f"ship-check gave no answer within {SECONDS:g} seconds")
    if not good:
        raise ShipCheckError(said or f"ship-check stopped or answered nonsense: {line[:200]!r}")
    return answer


def is_number(v: Any) -> bool:
    return type(v) in (int, float) and math.isfinite(v)


def nodes_sent(nodes: list[Node]) -> list[dict[str, Any]]:
    plain = lambda v: [float(x) for x in v]
    return [{"name": n.name, "parent": n.parent or None, "mesh": n.mesh or None, "at": plain(n.at), "scale": plain(n.scale), "axis": n.axis, "travel": bool(n.travel),
             "slide": None if n.slide is None else plain(n.slide), "effect": n.effect, "aim": n.aim, "aim_axis": float(n.aim_axis)} for n in nodes]
