"""The runner of the script tests finds what unittest finds, and no kind of failure passes it."""
from __future__ import annotations

import json
import os
from pathlib import Path
import re
import signal
import subprocess
import sys
import tempfile
import textwrap
import time
import unittest

ROOT = Path(__file__).resolve().parents[2]
RUNNER = ROOT / "scripts" / "run_tests.py"

GOOD = """
    import os, subprocess, sys, unittest

    class First(unittest.TestCase):
        built = 0
        @classmethod
        def setUpClass(cls):
            cls.built += 1
        def test_a(self): self.assertEqual(self.built, 1)
        def test_b(self): self.assertEqual(self.built, 1)

    class Loud(unittest.TestCase):
        def test_what_it_and_its_child_print_is_no_answer(self):
            print('{"ran": []}', flush=True)
            subprocess.run([sys.executable, "-c", "print('noise'); import sys; print('noise', file=sys.stderr)"], check=True)
        @unittest.skip("not today")
        def test_skipped(self): pass

    class Skips(unittest.TestCase):
        @classmethod
        def setUpClass(cls): raise unittest.SkipTest("nothing to test with")
        def test_c(self): self.fail()
"""


def alive(pid: int) -> bool:
    """Ended processes that nobody has collected yet do not count."""
    done = subprocess.run(["ps", "-o", "stat=", "-p", str(pid)], capture_output=True, text=True)
    return bool(done.stdout.strip()) and not done.stdout.strip().startswith("Z")


class RunTests(unittest.TestCase):
    def setUp(self) -> None:
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name).resolve()
        self.write("test_good", GOOD)

    def write(self, name: str, text: str) -> None:
        (self.folder / f"{name}.py").write_text(textwrap.dedent(text), encoding="utf-8")

    def run_it(self, *args: str) -> subprocess.CompletedProcess:
        return subprocess.run([sys.executable, str(RUNNER), "--folder", str(self.folder), *args], capture_output=True, text=True, timeout=120)

    def test_it_finds_and_runs_what_unittest_does(self) -> None:
        plain = subprocess.run([sys.executable, "-m", "unittest", "discover", "-s", str(self.folder)], capture_output=True, text=True, timeout=120)
        for jobs in "1", "3":
            done = self.run_it("-j", jobs)
            self.assertEqual(done.returncode, 0, done.stdout + done.stderr)
            self.assertIn("Found 5 tests, ran 4", done.stdout)
            self.assertIn(re.search(r"Ran (\d+) tests", plain.stderr)[0].replace("Ran 4 tests", "ran 4"), done.stdout)
            self.assertIn("skipped: test_good.Loud.test_skipped: not today", done.stdout)
            self.assertIn("nothing to test with", done.stdout)
            self.assertNotIn("noise", done.stdout)

    def test_every_kind_of_failure_turns_the_run_red_wherever_it_lies(self) -> None:
        test = "import os, unittest\nclass Bad(unittest.TestCase):\n    "
        for name, text, said in (
            ("fails", test + "def test_it(self): print('a hint'); self.assertEqual(1, 2)", "a hint"),
            ("breaks", test + "def test_it(self): 1 / 0", "ZeroDivisionError"),
            ("part", test + "def test_it(self):\n        for i in range(3):\n            with self.subTest(i=i): self.assertNotEqual(i, 1)", "(i=1)"),
            ("class", test + "@classmethod\n    def setUpClass(cls): 1 / 0\n    def test_it(self): pass", "ZeroDivisionError"),
            ("after", test + "@classmethod\n    def tearDownClass(cls): 1 / 0\n    def test_it(self): pass", "ZeroDivisionError"),
            ("import", "import nothing_of_that_name", "nothing_of_that_name"),
            ("dies", test + "def test_it(self): os._exit(0)", "gave no result"),
            ("exits", test + "def test_it(self): raise SystemExit(0)", "SystemExit"),
            ("afterwards", test + "def test_it(self):\n        import atexit\n        atexit.register(os._exit, 17)", "ended with 17"),
            ("hides", "import atexit, os\natexit.register(os._exit, 0)\n" + test + "def test_it(self): self.fail('seen')", "seen"),
            ("passes", test + "@unittest.expectedFailure\n    def test_it(self): pass", "UNEXPECTED SUCCESS"),
        ):
            with self.subTest(name):
                self.write("test_bad", text)
                done = self.run_it("-j", "2")
                self.assertEqual(done.returncode, 1, done.stdout + done.stderr)
                self.assertIn(said, done.stdout)
                self.assertRegex(done.stdout, r"FAILED \(1\)\s*$")
                self.assertIn("ran 4" if name in ("class", "import", "dies") else "ran 5", done.stdout)  # the others still ran

    def test_a_file_or_package_that_puts_its_tests_together_itself_is_refused(self) -> None:
        word = "load" + "_tests"  # in two parts: the runner refuses the whole word in this file too
        (self.folder / "cases").mkdir()
        self.write("cases/checks", """
            import unittest
            class Example(unittest.TestCase):
                value = True
                def test_configured(self): self.assertTrue(self.value)
        """)
        for file in "cases/__init__", "test_own":
            self.write(file, f"""
                import unittest
                def {word}(loader, tests, pattern):
                    from cases.checks import Example
                    case = Example("test_configured")
                    case.value = False
                    return unittest.TestSuite([case])
            """)
            for names in (), (file.split("/")[0],):
                with self.subTest(file, names=names):
                    done = self.run_it(*names)
                    self.assertEqual(done.returncode, 1, done.stdout)
                    self.assertIn(f"stands in {file}.py", done.stderr)
            self.write(file, "")

    def test_a_test_that_is_found_twice_is_refused(self) -> None:
        done = self.run_it("test_good.First", "test_good.First.test_a")
        self.assertEqual(done.returncode, 1, done.stdout)
        self.assertIn("found twice: test_good.First.test_a", done.stderr)

    def test_the_longest_goes_first_and_only_a_class_without_a_set_up_is_spread(self) -> None:
        self.write("test_long", """
            import os, unittest
            class Free(unittest.TestCase):
                def test_x(self): pass
                def test_y(self): pass
        """)
        sys.path.insert(0, str(ROOT / "scripts"))
        self.addCleanup(sys.path.remove, str(ROOT / "scripts"))
        import run_tests
        code, found = run_tests.search(self.folder, [])
        self.assertEqual(code, 0)
        groups = found["groups"]
        x, y, a, b = "test_long.Free.test_x", "test_long.Free.test_y", "test_good.First.test_a", "test_good.First.test_b"
        self.assertIn([x, y], run_tests.units(groups, {}))
        self.assertEqual(run_tests.units(groups, {x: 20, y: 25, a: 40, b: 40})[:3], [[a, b], [y], [x]])

    def test_a_search_that_does_not_end_well_is_red(self) -> None:
        for code in 0, 17:
            self.write("test_bad", f"import os\nos._exit({code})")
            done = self.run_it()
            self.assertEqual(done.returncode, 1, done.stdout)
            self.assertIn(f"the search for the tests ended with {code} and found nothing", done.stderr)

    def test_a_name_that_does_not_exist_and_an_empty_folder_are_red(self) -> None:
        self.assertEqual(self.run_it("test_good.First").returncode, 0)
        self.assertEqual(self.run_it("test_good.Nobody").returncode, 1)
        (self.folder / "test_good.py").unlink()
        self.assertEqual(self.run_it().returncode, 1)

    def test_broken_times_change_nothing(self) -> None:
        times = self.folder / "script-test-times.json"
        for text in "{", "[1]", '{"a": "b"}':
            times.write_text(text)
            self.assertEqual(self.run_it().returncode, 0)
        self.assertIn("test_good.First.test_a", json.loads(times.read_text()))

    @unittest.skipIf(os.name == "nt", "Windows ends a process without a signal")
    def test_a_stopped_or_killed_run_leaves_no_process_behind(self) -> None:
        waits = """
            import os, pathlib, subprocess, sys, unittest
            def wait():
                here = pathlib.Path(__file__).parent
                child = subprocess.Popen([sys.executable, "-c", "import time; time.sleep(100)"])
                (here / "pids.new").write_text(f"{os.getpid()} {child.pid}"); (here / "pids.new").rename(here / "pids")
                child.wait()
        """
        in_a_test = """
            class Slow(unittest.TestCase):
                def test_it(self): wait()
        """
        for where, text in ("in a test", waits + in_a_test), ("in the search", waits + "    wait()\n"):
            self.write("test_slow", text)
            for how, code in (signal.SIGTERM, 130), (signal.SIGKILL, -signal.SIGKILL):
                with self.subTest(where, how=how.name):
                    run = subprocess.Popen([sys.executable, str(RUNNER), "--folder", str(self.folder)], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
                    self.addCleanup(run.wait)
                    self.addCleanup(run.kill)
                    end = time.monotonic() + 60
                    while not (self.folder / "pids").exists():
                        self.assertLess(time.monotonic(), end)
                        time.sleep(0.05)
                    left = [int(n) for n in (self.folder / "pids").read_text().split()]
                    (self.folder / "pids").unlink()
                    run.send_signal(how)
                    self.assertEqual(run.wait(30), code)
                    while left := [n for n in left if alive(n)]:
                        self.assertLess(time.monotonic(), end, f"still running: {left}")
                        time.sleep(0.05)


if __name__ == "__main__":
    unittest.main()
