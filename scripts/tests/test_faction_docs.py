import sys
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

    def test_a_changed_number_changes_the_page(self):
        changed = SOURCE.replace("start = -750", "start = -740")
        self.assertNotEqual(SOURCE, changed)
        self.assertNotEqual(faction_docs.generate(SOURCE)[faction_docs.PAGE], faction_docs.generate(changed)[faction_docs.PAGE])


if __name__ == "__main__":
    unittest.main()
