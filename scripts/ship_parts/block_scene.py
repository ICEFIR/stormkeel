"""A block build with its views and its smoke as one file, for `scripts/render_placed_blocks.py`."""
from __future__ import annotations

import json
from pathlib import Path

from ship_parts.block_grid import Blocks, Cell


def save(path: Path, build: Blocks, views: dict[str, dict], ground: Blocks | None = None, vents: list[Cell] = (), **more) -> None:
    """`ground` is left out of the black outline. A view has `eye`, `look` and a `lens`, or a `span` for a flat one."""
    palette: dict[str, int] = {}
    rows = lambda g: [[*map(int, c), palette.setdefault(s, len(palette))] for c, s in g.states().items()] if g else []
    data = {"blocks": rows(build), "ground": rows(ground), "palette": [], "views": views, "vents": [list(map(int, v)) for v in vents], **more}
    data["palette"] = list(palette)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data), encoding="utf-8")
