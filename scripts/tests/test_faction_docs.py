import re
import shutil
import subprocess
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))
import faction_docs  # noqa: E402

SOURCE = (ROOT / faction_docs.SOURCE).read_text()


class FactionDocsTest(unittest.TestCase):
    def test_page_and_map_show_every_tie_and_faction(self):
        docs = faction_docs.generate(SOURCE)
        page, svg = docs[faction_docs.PAGE], docs[faction_docs.MAP]
        self.assertEqual(page.count(" ↔ "), SOURCE.count("[[tie]]"))
        ns = "{http://www.w3.org/2000/svg}"
        curves = [p for p in ET.fromstring(svg).iter(f"{ns}path") if "Q" in p.get("d")]
        labels = {t.text for t in ET.fromstring(svg).iter(f"{ns}text")}
        self.assertEqual(len(curves), SOURCE.count("[[tie]]"))
        for faction in faction_docs.tomllib.loads(SOURCE)["faction"]:
            self.assertIn(faction["name"], labels)
            self.assertIn(f"| {faction['name']} | {faction['rank'].capitalize()} |", page)

    def test_craft_numbers_follow_the_file(self):
        page = faction_docs.generate(SOURCE)[faction_docs.CRAFTS_PAGE]
        self.assertIn("| **Machines** | **`1.30×`** | `0.60×` | `0.60×` | `1.00×` |", page)
        self.assertIn("| Fastest shaft | `256 RPM` | `128 RPM` | `128 RPM` | `192 RPM` |", page)
        changed = faction_docs.generate(SOURCE.replace("own = 1.30", "own = 1.40"))[faction_docs.CRAFTS_PAGE]
        self.assertEqual(changed.count("**`1.40×`**"), 3)

    def test_a_changed_number_changes_the_page(self):
        changed = SOURCE.replace("start = -750", "start = -740")
        self.assertNotEqual(SOURCE, changed)
        self.assertNotEqual(faction_docs.generate(SOURCE)[faction_docs.PAGE], faction_docs.generate(changed)[faction_docs.PAGE])

    def copy_pages(self, root: Path) -> list[str]:
        listed = subprocess.run(["git", "-C", str(ROOT), "ls-files", "*.md", "config/balance/factions.toml", "config/docs-check.toml", "config/old-names.toml"],
                                capture_output=True, text=True, check=True).stdout.split()
        for path in listed:
            (root / path).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(ROOT / path, root / path)
        subprocess.run(["git", "init", "-q", str(root)], check=True)
        subprocess.run(["git", "-C", str(root), "add", "-A"], check=True)
        return listed

    def test_a_name_in_use_is_refused_and_nothing_is_written(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            listed = self.copy_pages(root)
            before = {p: (root / p).read_text() for p in listed}
            data = faction_docs.tomllib.loads(SOURCE)
            other = next(f for f in data["faction"] if f["id"] == "solaric_trader")
            retired = [n for f in ("config/docs-check.toml", "config/old-names.toml") for n in faction_docs.tomllib.loads(before.get(f, "retired = []"))["retired"]][:1]
            for taken in (other["name"], other["name"].lower(), other["town"], "Kraganvil", "Sapperch", *retired):
                for field in ("name", "town"):
                    with self.assertRaises(SystemExit, msg=taken):
                        faction_docs.rename(root, "solaric_hawk", taken, field)
            self.assertEqual(before, {p: (root / p).read_text() for p in listed})

    def test_a_name_that_holds_another_name_is_refused_in_both_orders(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            listed = self.copy_pages(root)
            before = {p: (root / p).read_text() for p in listed}
            for held in ("Auremark", "Ferracrest"):  # another faction's name and its town
                for new in (f"North {held}", f"{held} North", f"{held}-North", f"North-{held}", f"{held}'s Rest", f"{held.lower()}s", held[:5]):
                    for field in ("name", "town"):
                        with self.assertRaises(SystemExit, msg=new):
                            faction_docs.rename(root, "solaric_hawk", new, field)
            self.assertEqual(before, {p: (root / p).read_text() for p in listed})

            # An overlap typed into the file by hand: the shorter name is held back until the longer one has changed.
            by_hand = SOURCE.replace('name = "Solvaunt"', 'name = "North-Auremark"')
            page = root / "docs/design/vision.md"
            (root / faction_docs.SOURCE).write_text(by_hand)
            page.write_text("Auremark, North-Auremark's fleet and Auremark's fleet.\n")
            with self.assertRaises(SystemExit):
                faction_docs.rename(root, "solaric_trader", "Newmark")
            self.assertEqual(by_hand, (root / faction_docs.SOURCE).read_text())
            faction_docs.rename(root, "solaric_hawk", "Hawkhold")
            faction_docs.rename(root, "solaric_trader", "Newmark")
            self.assertEqual("Newmark, Hawkhold's fleet and Newmark's fleet.\n", page.read_text())

    def test_wars_are_counted_over_all_pairs(self):
        data = faction_docs.tomllib.loads(SOURCE)
        self.assertEqual(faction_docs.wars(data), 3)
        data["default_relation"]["raiders"] = faction_docs.WAR_AT  # the Rust test in factions.rs expects the same
        self.assertEqual(faction_docs.wars(data), 17)
        self.assertIn("17 pairs start at war", faction_docs.page(data))

    def test_one_rename_reaches_every_page_and_the_map(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            listed = self.copy_pages(root)
            pages = [p for p in listed if p.endswith(".md") and not p.startswith("docs/decisions/") and p != faction_docs.PAGE]
            before = {p: (root / p).read_text() for p in pages}
            new_names = {}
            for faction in faction_docs.tomllib.loads(SOURCE)["faction"]:
                for field in ("name", "town"):
                    if field in faction:
                        new = f"Zz{field.title()}{faction['id'].title().replace('_', '')}"
                        faction_docs.rename(root, faction["id"], new, field)
                        new_names[faction[field]] = new
            source = (root / faction_docs.SOURCE).read_text()
            renamed = faction_docs.tomllib.loads(source)
            in_file = {f[field] for f in renamed["faction"] for field in ("name", "town") if field in f}
            self.assertEqual(in_file, set(new_names.values()))
            # Every page holds the names of the file, each where its old name stood, and nothing else has changed.
            whole = re.compile(r"(?<!\w)(?:" + "|".join(map(re.escape, new_names)) + r")(?!\w)")
            for page, text in before.items():
                self.assertEqual(whole.sub(lambda m: new_names[m[0]], text), (root / page).read_text(), page)
            for text in [*faction_docs.generate(source).values(), source]:
                self.assertIsNone(whole.search(text))
            self.assertEqual(renamed["tie"], faction_docs.tomllib.loads(SOURCE)["tie"])

    def test_ids_and_reasons_hold_no_names(self):
        data = faction_docs.tomllib.loads(SOURCE)
        names = [f["name"] for f in data["faction"]] + [f["town"] for f in data["faction"] if "town" in f]
        fixed = " ".join([f["id"] for f in data["faction"]] + [t["reason"] for t in data["tie"]])
        code = [p.read_text() for folder in ("sim", "mod/src", "common/src") for ext in ("rs", "java")
                for p in (ROOT / folder).rglob(f"*.{ext}") if "target" not in p.parts]
        for name in names:
            for text in [fixed, *code]:
                self.assertNotIn(name, text)


if __name__ == "__main__":
    unittest.main()
