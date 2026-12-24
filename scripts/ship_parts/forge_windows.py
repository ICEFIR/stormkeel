"""The one rule for windows of heat glass and the frame round them. `ForgeWindow.java` has the same, and both are held against
`mod/src/test/resources/forge_windows.json`, which `python3 scripts/ship_parts/forge_windows.py` writes.

An opening is all glass of one kind that touches side by side in one wall. The box round it is cut into as few columns and rows as will do,
none wider than four blocks and as even as can be, the longer ones first. So bars run straight through, whatever outline it has. A wall is
seen from its front here: a cell is (steps to the right, steps down).
"""
from __future__ import annotations

from collections.abc import Callable, Iterable
import json
from pathlib import Path
from typing import NamedTuple

At = tuple[int, int]
PANE, LONGEST = 4, 64          # blocks of a pane at most, and of an opening each way; a larger one is refused
WAYS = {"up": (0, -1), "down": (0, 1), "left": (-1, 0), "right": (1, 0), "up_left": (-1, -1), "up_right": (1, -1), "down_left": (-1, 1), "down_right": (1, 1)}   # where a frame looks for its glass, in this order
EXAMPLES = Path(__file__).resolve().parents[2] / "mod/src/test/resources/forge_windows.json"


class Pane(NamedTuple):
    """To which sides the pane of a block goes on, and which part of a gleam it shows."""

    left: bool
    right: bool
    up: bool
    down: bool
    gleam: int


def opening(start: At, glass: Callable[[At], bool]) -> set[At]:
    """All glass that hangs together with a cell. Each cell is looked at once."""
    seen, found, todo = {start}, {start}, [start]
    x0 = x1 = start[0]
    y0 = y1 = start[1]
    while todo:
        x, y = todo.pop()
        x0, x1, y0, y1 = min(x0, x), max(x1, x), min(y0, y), max(y1, y)
        if max(x1 - x0, y1 - y0) >= LONGEST:
            raise ValueError(f"an opening of heat glass may be {LONGEST} blocks wide and high, no more")
        for at in ((x + 1, y), (x - 1, y), (x, y + 1), (x, y - 1)):
            if at not in seen:
                seen.add(at)
                if glass(at):
                    found.add(at)
                    todo.append(at)
    return found


def cut(at: int, length: int) -> tuple[int, int, bool]:
    """Number of the pane, place in it, and whether it ends there."""
    panes = -(-length // PANE)
    starts = [-(-i * length // panes) for i in range(panes + 1)]
    pane = next(i for i in range(panes) if starts[i] <= at < starts[i + 1])
    return pane, at - starts[pane], at + 1 == starts[pane + 1]


def panes(cells: set[At]) -> dict[At, Pane]:
    x0, y0 = (min(c[i] for c in cells) for i in (0, 1))
    wide, high = (max(c[i] for c in cells) + 1 - low for i, low in enumerate((x0, y0)))
    columns, rows = [cut(i, wide) for i in range(wide)], [cut(i, high) for i in range(high)]
    out = {}
    for x, y in cells:
        (column, i, right), (row, j, foot) = columns[x - x0], rows[y - y0]
        shines = (3 * column + 5 * row + column * row) % 4 == 0 and i + j < PANE
        out[x, y] = Pane(i > 0 and (x - 1, y) in cells, not right and (x + 1, y) in cells, j > 0 and (x, y - 1) in cells, not foot and (x, y + 1) in cells, (i + j) * shines)
    return out


def way(at: At, glass: Callable[[At], bool]) -> str:
    """The side of a frame on which there is glass, or the corner across which it lies; nothing if there is none."""
    return next((name for name, (dx, dy) in WAYS.items() if glass((at[0] + dx, at[1] + dy))), "")


def plate(at: At, side: str, cells: Iterable[At]) -> str:
    """Which end of a plate two blocks long a beam is, counted from the corner of the opening it lies along."""
    axis = 0 if side in ("up", "down") else 1
    return "first" if "_" in side or (at[axis] - min(c[axis] for c in cells)) % 2 == 0 else "second"


def around(cells: set[At]) -> list[At]:
    """The cells round an opening, corners too."""
    return sorted({(x + dx, y + dy) for x, y in cells for dx, dy in WAYS.values()} - cells)


def example(rows: list[str]) -> dict[str, object]:
    """One drawing with what the rule makes of it. It has one opening."""
    cells = {(x, y) for y, row in enumerate(rows) for x, c in enumerate(row) if c == "#"}
    found = opening(min(cells), cells.__contains__)
    assert found == cells, rows
    frame = {at: way(at, cells.__contains__) for at in around(cells)}
    return {"window": rows, "panes": {f"{x},{y}": "".join(k if on else "-" for k, on in zip("lrud", p)) + str(p.gleam) for (x, y), p in sorted(panes(cells).items())},
            "frame": {f"{x},{y}": f"{side} {plate((x, y), side, cells)}" for (x, y), side in frame.items()}}


def examples() -> list[dict[str, object]]:
    full = lambda wide, high: ["#" * wide] * high
    stepped = [" " * k + "#" * (12 - 2 * k) + " " * k for k in (3, 2, 1, 1, 0, 0, 0, 0)]
    return [example(rows) for rows in (full(1, 1), full(7, 1), full(1, 6), full(3, 2), full(3, 6), full(28, 20), full(36, 1), full(LONGEST, 2), stepped, ["##  ##", "######", "## ###"], ["###", "# #", "###"])]


if __name__ == "__main__":
    EXAMPLES.write_text("[\n" + ",\n".join(json.dumps(e) for e in examples()) + "\n]\n")
