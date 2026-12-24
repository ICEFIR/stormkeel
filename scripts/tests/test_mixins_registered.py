"""Every mixin class must stand in the list of its own package: a merge that drops a name breaks the game without a word."""

import json
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
MODULES = ("common", "mod", "ships")


class MixinsRegistered(unittest.TestCase):
    def test_every_mixin_stands_in_exactly_one_list_and_every_name_has_a_class(self):
        listed = []
        for module in MODULES:
            for path in (ROOT / module / "src/main/resources").glob("*.mixins.json"):
                config = json.loads(path.read_text())
                for side in ("mixins", "client", "server"):
                    listed += [f"{module}:{config['package']}.{name}" for name in config.get(side, [])]
        classes = []
        for module in MODULES:
            source = ROOT / module / "src/main/java"
            for path in source.rglob("*.java"):
                if re.search(r"^@Mixin\b", path.read_text(), re.M):
                    classes.append(f"{module}:" + ".".join(path.relative_to(source).with_suffix("").parts))
        self.assertGreater(len(classes), 20, "the search finds no mixins any more")
        self.assertEqual(sorted(listed), sorted(classes))


if __name__ == "__main__":
    unittest.main()
