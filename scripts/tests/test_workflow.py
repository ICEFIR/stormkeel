#!/usr/bin/env python3
"""Run the docs and asset checks against the real repository."""
from __future__ import annotations

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parent.parent
ROOT_DIR = SCRIPTS_DIR.parent


def run_cmd(cmd: list[str], cwd: Path) -> subprocess.CompletedProcess:
    return subprocess.run(cmd, cwd=str(cwd), capture_output=True, text=True, check=False)


class WorkflowToolingTests(unittest.TestCase):
    def test_docs_check_passes_on_real_repo(self) -> None:
        res = run_cmd([sys.executable, str(SCRIPTS_DIR / "docs-check.py")], ROOT_DIR)
        self.assertEqual(res.returncode, 0, res.stdout + res.stderr)

    def test_docs_check_finds_names_of_other_games_in_code_but_not_in_ids(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            (root / "docs/decisions").mkdir(parents=True)
            (root / "docs/decisions/2026-01.md").write_text("The QZ9 missiles went.\n")
            (root / "a.rs").write_text("const SOUND_QZ9_LAUNCH: u32 = 4;\n// an QZ9 missile\n")
            (root / "c.py").write_text('EMPIRES = ("gnarl",)\ndraw("GNARL-BORN FLAGSHIP")\n')
            (root / "b.toml").write_text('id = "gnarl_beam"\nname = "Ilora (Gnarl)"\n')
            (root / "docs-check.toml").write_text('enforce = ["retired"]\nother-games = ["QZ9", "Gnarl"]\n')
            run_cmd(["git", "init", "-q", "."], root)
            run_cmd(["git", "add", "a.rs", "b.toml", "c.py", "docs/decisions"], root)
            res = run_cmd([sys.executable, str(SCRIPTS_DIR / "docs-check.py"), "--root", td, "--config", str(root / "docs-check.toml")], ROOT_DIR)
            self.assertEqual(res.returncode, 1, res.stdout + res.stderr)
            self.assertIn("a.rs: line 2 says `QZ9`", res.stdout)
            self.assertIn("b.toml: line 2 says `Gnarl`", res.stdout)
            self.assertIn("c.py: line 2 says `GNARL`", res.stdout)
            self.assertIn("3 failing", res.stdout)

    def test_docs_check_strict_covers_groups_the_config_leaves_out(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            run_cmd(["git", "init", "-q"], root)
            (root / "docs").mkdir()
            (root / "docs" / "a.md").write_text("# A\n", encoding="utf-8")
            config = root / "docs-check.toml"
            config.write_text("enforce = []\n", encoding="utf-8")
            cmd = [sys.executable, str(SCRIPTS_DIR / "docs-check.py"), "--root", td, "--config", str(config)]
            self.assertNotIn("docs/README.md: stale", run_cmd(cmd, root).stdout)
            strict = run_cmd([*cmd, "--strict"], root)
            self.assertEqual(strict.returncode, 1)
            self.assertIn("docs/README.md: stale", strict.stdout)

    def test_model_preview_refuses_a_missing_picture(self) -> None:
        sys.path.insert(0, str(SCRIPTS_DIR))
        import generate_assets

        faces = {side: {"texture": "#all"} for side in ("up", "south", "east")}
        models = {"crate": {"textures": {"all": "neutron:block/crate"}, "elements": [{"from": [0, 0, 0], "to": [16, 16, 16], "faces": faces}]}}
        with tempfile.TemporaryDirectory() as tmp:
            with self.assertRaisesRegex(KeyError, "crate.*neutron:block/crate"):
                generate_assets.write_isometric_models_preview(models, {}, Path(tmp) / "sheet.png")
            self.assertEqual(list(Path(tmp).iterdir()), [])

    def test_assets_check_passes_on_real_repo(self) -> None:
        res = run_cmd([sys.executable, str(SCRIPTS_DIR / "generate_assets.py"), "--check"], ROOT_DIR)
        self.assertEqual(res.returncode, 0, res.stdout + res.stderr)


if __name__ == "__main__":
    unittest.main()
