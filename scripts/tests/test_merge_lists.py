from __future__ import annotations

import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))

from merge_lists import Contradiction, merged, style


def git(*args: str, cwd: Path = ROOT) -> str:
    return subprocess.run(["git", *args], cwd=cwd, check=True, capture_output=True, text=True).stdout


class MergeLists(unittest.TestCase):
    def test_both_additions_stay_and_removals_count(self) -> None:
        base = {"a": 1, "b": [1, 2, 3], "c": {"x": 1}}
        self.assertEqual({"a": 1, "b": [2, 3, 4, 5], "c": {"x": 1, "y": 2}, "d": 4, "e": 5}, merged(base, base | {"b": [2, 3, 4], "c": {"x": 1, "y": 2}, "d": 4}, base | {"b": [1, 2, 3, 5], "e": 5}))
        self.assertEqual({"b": [3]}, merged({"a": 1, "b": [1, 2, 3]}, {"b": [1, 3]}, {"a": 1, "b": [2, 3]}))
        self.assertEqual(["b", "c", "d"], merged(["c"], ["b", "c"], ["c", "d"]))
        self.assertEqual({"a": ["x"]}, merged({}, {"a": ["x"]}, {"a": ["x"]}))

    def test_a_contradiction_is_never_settled_silently(self) -> None:
        for base, ours, theirs in (({"a": 1}, {"a": 2}, {"a": 3}), ({}, {"a": 2}, {"a": 3}), ({"a": 1}, {}, {"a": 3}), ({"a": 1}, {"a": [1]}, {"a": {"b": 1}})):
            with self.assertRaises(Contradiction):
                merged(base, ours, theirs)

    def test_every_marked_file_can_be_written_as_it_is(self) -> None:
        marked = [line.split(": ")[0] for line in git("check-attr", "merge", "--", *git("ls-files", "*.json").split()).splitlines() if line.endswith(": lists")]
        self.assertGreater(len(marked), 8)
        for name in marked:
            with self.subTest(name):
                text = (ROOT / name).read_text(encoding="utf-8")
                self.assertEqual(text, style(text)(json.loads(text)))

    def test_git_uses_it(self) -> None:
        with tempfile.TemporaryDirectory() as d:
            at = Path(d)
            write = lambda table: (at / "names.json").write_text(json.dumps(table, indent=2) + "\n")
            run = lambda *args: git("-c", "user.name=t", "-c", "user.email=t@example.invalid", "-c", "commit.gpgsign=false", "-c", f"merge.lists.driver={sys.executable} {ROOT}/scripts/merge_lists.py %O %A %B %P", *args, cwd=at)
            run("init", "-q", "-b", "main")
            (at / ".gitattributes").write_text("*.json merge=lists\n")
            write({"a": "A"})
            run("add", ".")
            run("commit", "-qm", "base")
            run("checkout", "-qb", "other")
            write({"a": "A", "c": "C"})
            run("commit", "-qam", "c")
            run("checkout", "-q", "main")
            write({"a": "A", "b": "B"})
            run("commit", "-qam", "b")
            run("merge", "-q", "--no-edit", "other")
            self.assertEqual({"a": "A", "b": "B", "c": "C"}, json.loads((at / "names.json").read_text()))
            write({"a": "ours", "b": "B", "c": "C"})
            run("commit", "-qam", "ours")
            run("checkout", "-q", "other")
            write({"a": "theirs", "c": "C"})
            run("commit", "-qam", "theirs")
            run("checkout", "-q", "main")
            with self.assertRaises(subprocess.CalledProcessError):
                run("merge", "-q", "--no-edit", "other")


if __name__ == "__main__":
    unittest.main()
