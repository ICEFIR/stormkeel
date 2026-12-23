#!/usr/bin/env python3
"""Run the script tests, spread over several processes.

    run_tests.py [-j N] [TEST...]     N processes (default: WORKFLOW_JOBS, else 2); a TEST is `module`, `module.Class` or `module.Class.test`

It finds exactly the tests that `python -m unittest discover -s scripts/tests` finds. One class stays in one process, so
what it builds once is still built once. Only a long class that prepares nothing of its own is spread test by test.
The longest go first, by the times of earlier runs, which lie beside git's own files and so serve every worktree.
The word `load_tests` is refused anywhere under the folder: a test is handed out by its name, so no file may put its
tests together itself.
Prints failures and a summary. Ends with 1 if a test fails, does not run, or a process does not end well.
"""
from __future__ import annotations

import argparse
from collections import Counter, defaultdict
import json
import os
from pathlib import Path
import queue
import signal
import subprocess
import sys
import tempfile
import threading
import time
from typing import IO
import unittest

ROOT = Path(__file__).resolve().parents[1]
TESTS = ROOT / "scripts" / "tests"
LONG = 30.0  # seconds; a longer class may be spread
FIXTURES = ("setUpClass", "tearDownClass")


def as_discover(folder: Path) -> None:
    """The same import path as `python -m unittest discover -s scripts/tests` has, without this script's own folder."""
    sys.path[:] = [str(folder), str(ROOT), *(p for p in sys.path if p and Path(p).resolve() not in (ROOT / "scripts", ROOT, folder))]


def flat(suite: unittest.TestSuite) -> list[unittest.TestCase]:
    return [t for part in suite for t in (flat(part) if isinstance(part, unittest.TestSuite) else [part])]


def times_file() -> Path:
    try:
        git = subprocess.run(["git", "rev-parse", "--path-format=absolute", "--git-common-dir"], cwd=ROOT, capture_output=True, text=True, check=True).stdout.strip()
        return Path(git) / "script-test-times.json"
    except (OSError, subprocess.CalledProcessError):
        return ROOT / "build" / "script-test-times.json"


def read_times(file: Path) -> dict[str, float]:
    try:
        return {str(k): float(v) for k, v in json.loads(file.read_text(encoding="utf-8")).items()}
    except (OSError, ValueError, AttributeError, TypeError):
        return {}  # only the order depends on it


def write_times(file: Path, times: dict[str, float]) -> None:
    try:
        file.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.NamedTemporaryFile("w", dir=file.parent, prefix=file.name, delete=False, encoding="utf-8") as f:
            json.dump(times, f, indent=0, sort_keys=True)
        os.replace(f.name, file)
    except OSError as e:
        print(f"run_tests: the times were not kept: {e}", file=sys.stderr)


def units(groups: list[tuple[bool, list[str]]], times: dict[str, float]) -> list[list[str]]:
    """What goes to a process as a whole, longest first. A test nobody has timed yet counts as long: it must not come last."""
    out = []
    for free, ids in groups:
        out += [[i] for i in ids] if free and sum(times.get(i, 0.0) for i in ids) > LONG else [ids]
    return sorted(out, key=lambda ids: sum(times.get(i, 5.0) for i in ids), reverse=True)


def find(folder: Path, names: list[str]) -> dict:
    """The tests, in groups that stay together, each with whether it may be spread; and what cannot be run at all."""
    as_discover(folder)
    loader = unittest.defaultTestLoader
    found = flat(loader.loadTestsFromNames(names) if names else loader.discover(str(folder)))
    broken, groups = [], defaultdict(list)
    for t in found:
        cls, module = type(t), sys.modules[type(t).__module__]
        if cls.__module__ == "unittest.loader":  # a file that cannot be imported, a name that does not exist
            result = unittest.TestResult()
            t.run(result)
            broken.append((t.id(), "\n".join(why for _, why in result.errors)))
        else:
            whole = any(hasattr(module, f) for f in ("setUpModule", "tearDownModule"))
            free = not whole and all(getattr(cls, f).__func__ is getattr(unittest.TestCase, f).__func__ for f in FIXTURES)
            groups[cls.__module__, "" if whole else cls.__qualname__, free].append(t.id())
    return {"groups": [(free, ids) for (_, _, free), ids in groups.items()], "broken": broken}


def end_tree(pid: int) -> None:
    """End a process that `start` has started, with all that it has started itself."""
    if os.name == "nt":
        subprocess.run(["taskkill", "/T", "/F", "/PID", str(pid)], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    else:
        try:
            os.killpg(pid, signal.SIGKILL)
        except ProcessLookupError:
            pass


def start(*args: str) -> subprocess.Popen:
    """This script again, as the leader of a group of its own. It ends with its group when its input closes too early."""
    return subprocess.Popen([sys.executable, __file__, *args], cwd=ROOT, stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, encoding="utf-8", process_group=None if os.name == "nt" else 0)


def search(folder: Path, names: list[str]) -> tuple[int, dict | None]:
    """The tests, found by a process of its own: what a test file does to its process must not reach the verdict."""
    finder = start("--find", str(folder), *names)
    try:
        said = finder.stdout.read()
        code = finder.wait()
    except BaseException:
        end_tree(finder.pid)
        finder.wait()
        raise
    finally:
        finder.stdin.close()
        finder.stdout.close()
    try:
        return code, json.loads(said)
    except ValueError:
        return code, None


# --- one process ---


class Result(unittest.TestResult):
    def __init__(self) -> None:
        super().__init__()
        self.ran: list[str] = []
        self.times: dict[str, float] = {}

    def startTest(self, test: unittest.TestCase) -> None:
        super().startTest(test)
        self.ran.append(test.id())
        self._since = time.perf_counter()

    def stopTest(self, test: unittest.TestCase) -> None:
        self.times[test.id()] = time.perf_counter() - self._since
        super().stopTest(test)


def memory() -> float:
    """The most this process has held so far, in GB; 0 where the system does not say."""
    try:
        import resource
    except ImportError:  # Windows
        return 0.0
    return resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / (1e9 if sys.platform == "darwin" else 1e6)


def listen(asked: IO[str], units_: queue.Queue, busy: threading.Event) -> None:
    """Take the units. If the runner is gone in the middle of one, nobody waits for the answer: end, children too."""
    for line in asked:
        busy.set()
        units_.put(line)
    if busy.is_set():
        end_tree(os.getpid())
        os._exit(1)
    units_.put(None)


def own_ends() -> tuple[int, int]:
    """Input and output for this process alone. The tests and their children read nothing, and print to the errors."""
    ends = os.dup(0), os.dup(1)
    os.dup2(os.open(os.devnull, os.O_RDONLY), 0)
    os.dup2(2, 1)
    return ends


def answer_find(folder: Path, names: list[str]) -> None:
    asked, answers = own_ends()

    def watch() -> None:
        os.read(asked, 1)  # nothing is ever sent: this returns when the runner is gone
        end_tree(os.getpid())
        os._exit(1)

    threading.Thread(target=watch, daemon=True).start()
    found = json.dumps(find(folder, names))
    with os.fdopen(answers, "w", encoding="utf-8") as out:
        out.write(found)


def work(folder: Path) -> None:
    """Read one unit a line, answer one line. What the tests and their children print goes to a file of this process."""
    ends = own_ends()
    asked, answers = os.fdopen(ends[0], encoding="utf-8"), os.fdopen(ends[1], "w", encoding="utf-8")
    units_, busy = queue.Queue(), threading.Event()
    threading.Thread(target=listen, args=(asked, units_, busy), daemon=True).start()
    as_discover(folder)
    with tempfile.TemporaryFile("w+", encoding="utf-8", errors="replace") as said:
        os.dup2(said.fileno(), 1)
        os.dup2(said.fileno(), 2)
        while line := units_.get():
            said.seek(0)
            said.truncate()
            result, start = Result(), time.perf_counter()
            unittest.defaultTestLoader.loadTestsFromNames(json.loads(line)).run(result)
            sys.stdout.flush()
            sys.stderr.flush()
            spent = time.perf_counter() - start
            bad = [("ERROR", str(t), why) for t, why in result.errors] + [("FAIL", str(t), why) for t, why in result.failures]
            bad += [("UNEXPECTED SUCCESS", str(t), "") for t in result.unexpectedSuccesses]
            said.seek(0)
            json.dump({"ran": result.ran, "times": result.times, "spent": spent, "bad": bad, "said": said.read()[-20000:] if bad else "",
                       "skipped": [(t.id(), why) for t, why in result.skipped], "memory": memory()}, answers)
            answers.write("\n")
            busy.clear()  # before the answer is out: the end of the work may follow at once
            answers.flush()


# --- the one that hands out ---


class Run:
    def __init__(self, waiting: list[list[str]], folder: Path) -> None:
        self.folder, self.waiting, self.lock, self.answers, self.processes, self.over = folder, waiting[::-1], threading.Lock(), [], set(), False

    def serve(self) -> None:
        """One thread for each process. A process that dies loses its unit, which counts as failed; a new one goes on."""
        worker = None
        while True:
            with self.lock:
                if self.over or not self.waiting:
                    break
                unit = self.waiting.pop()
                if worker is None:
                    worker = start("--worker", str(self.folder))
                    self.processes.add(worker)
            try:
                worker.stdin.write(json.dumps(unit) + "\n")
                worker.stdin.flush()
                answer = json.loads(worker.stdout.readline())
            except (OSError, ValueError):
                end_tree(worker.pid)
                why = f"its process ended with {self.gone(worker)} and gave no result; it had to run: {', '.join(unit)}"
                answer, worker = {"ran": [], "times": {}, "spent": 0.0, "bad": [("ERROR", unit[0], why)], "said": "", "skipped": [], "memory": 0.0}, None
            with self.lock:
                self.answers.append((unit, answer))
                if answer["bad"] and not self.over:
                    show(answer)
        if worker is not None:
            worker.stdin.close()
            code = self.gone(worker)
            with self.lock:
                if code and not self.over:  # something went wrong after its last test, as an `atexit` can
                    answer = {"ran": [], "times": {}, "spent": 0.0, "bad": [("ERROR", "the end of a process", f"it ended with {code}, after all its tests")], "said": "", "skipped": [], "memory": 0.0}
                    self.answers.append(([], answer))
                    show(answer)

    def gone(self, worker: subprocess.Popen) -> int:
        code = worker.wait()
        with self.lock:
            self.processes.discard(worker)  # its number may soon belong to somebody else
        return code

    def stop(self) -> None:
        with self.lock:
            self.over = True
            for p in self.processes:
                end_tree(p.pid)


def show(answer: dict) -> None:
    for kind, test, why in answer["bad"]:
        print(f"{'=' * 70}\n{kind}: {test}\n{'-' * 70}\n{why}", flush=True)
    if answer["said"].strip():
        print(f"{'-' * 70}\nprinted meanwhile:\n{answer['said'].rstrip()}", flush=True)


def main() -> int:
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("-j", "--jobs", type=int, default=int(os.environ.get("WORKFLOW_JOBS") or 2))
    p.add_argument("--folder", type=lambda f: Path(f).resolve(), default=TESTS, help="where the tests lie")
    p.add_argument("tests", nargs="*")
    args = p.parse_args()
    if args.jobs < 1:
        p.error("at least one process is needed")
    signal.signal(signal.SIGTERM, signal.default_int_handler)  # a stopped gate leaves no process behind
    since = time.perf_counter()
    own = sorted(f.relative_to(args.folder).as_posix() for f in args.folder.rglob("*.py") if b"load_tests" in f.read_bytes())
    if own:
        print(f"run_tests: `load_tests` is not allowed here, but stands in {', '.join(own)}", file=sys.stderr)
        return 1
    try:
        code, found = search(args.folder, args.tests)
    except KeyboardInterrupt:
        print("run_tests: stopped", file=sys.stderr)
        return 130
    if code or found is None:
        print(f"run_tests: the search for the tests ended with {code}{'' if found else ' and found nothing'}", file=sys.stderr)
        return 1
    broken, tests = found["broken"], [i for _, ids in found["groups"] for i in ids]
    for test, why in broken:
        show({"bad": [("ERROR", test, why)], "said": ""})
    twice = sorted(i for i, n in Counter(tests).items() if n > 1)
    if twice:
        print(f"run_tests: found twice: {', '.join(twice)}", file=sys.stderr)
        return 1
    if not tests:
        print("run_tests: no tests found", file=sys.stderr)
        return 1

    file = times_file() if args.folder == TESTS else args.folder / "script-test-times.json"
    known = read_times(file)
    run = Run(units(found["groups"], known), args.folder)
    threads = [threading.Thread(target=run.serve, daemon=True) for _ in range(min(args.jobs, len(run.waiting)))]
    try:
        for t in threads:
            t.start()
        for t in threads:
            t.join()
    except KeyboardInterrupt:
        run.stop()
        print("run_tests: stopped", file=sys.stderr)
        return 130

    answers = [a for _, a in run.answers]
    ran = {i for a in answers for i in a["ran"]}
    skipped = [s for a in answers for s in a["skipped"]]
    bad = len(broken) + sum(len(a["bad"]) for a in answers)
    # A class that skips itself as a whole starts none of its tests. Any other test that did not start is a fault.
    excused = {i for unit, a in run.answers if any(s.startswith("setUp") for s, _ in a["skipped"]) or a["bad"] for i in unit}
    missing = sorted(set(tests) - ran - excused)
    for i in missing:
        print(f"ERROR: {i} was found but never started")
    write_times(file, {**known, **{i: round(s, 2) for a in answers for i, s in a["times"].items()}})

    slow = sorted(((s, i) for a in answers for i, s in a["times"].items()), reverse=True)[:5]
    print("Slowest: " + ", ".join(f"{i.split('.', 1)[1]} {s:.0f} s" for s, i in slow))
    for i, why in skipped:
        print(f"skipped: {i}: {why}")
    print(f"Found {len(tests) + len(broken)} tests, ran {len(ran)} in {time.perf_counter() - since:.0f} s ({sum(a['spent'] for a in answers):.0f} s of work, {len(threads)} processes of up to {max((a['memory'] for a in answers), default=0):.1f} GB), skipped {len(skipped)}")
    print("OK" if not bad and not missing else f"FAILED ({bad + len(missing)})")
    return int(bool(bad or missing))


if __name__ == "__main__":
    if sys.argv[1:2] == ["--worker"]:
        work(Path(sys.argv[2]))
    elif sys.argv[1:2] == ["--find"]:
        answer_find(Path(sys.argv[2]), sys.argv[3:])
    else:
        sys.exit(main())
