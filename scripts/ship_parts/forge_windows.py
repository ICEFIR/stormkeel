"""The one rule for windows of heat glass and the frame round them. `ForgeWindow.java` has the same, and both are held against
`mod/src/test/resources/forge_windows.json`, also for walls out of which blocks are broken. The file is written by `python3 scripts/ship_parts/forge_windows.py`.

An opening is all glass of one kind that touches side by side in one wall. The box round it is cut into as few columns and rows as will do,
none wider than four blocks and as even as can be. So bars run straight through, whatever outline it has. A wall is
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


def lay(glass: dict[At, str], frames: set[At]) -> tuple[dict[At, Pane], dict[At, tuple[str, str]]]:
    """A whole wall: the panes of its glass, given by kind, and side and plate of its frames. A frame without glass lies as a new one does."""
    out: dict[At, Pane] = {}
    home: dict[At, set[At]] = {}
    for at, kind in glass.items():
        if at not in home:
            cells = opening(at, lambda p, kind=kind: glass.get(p) == kind)
            home |= dict.fromkeys(cells, cells)
            out |= panes(cells)
    beams = {}
    for at in frames:
        side = way(at, glass.__contains__)
        dx, dy = WAYS[side or "up"]
        beams[at] = (side, plate(at, side, home[at[0] + dx, at[1] + dy])) if side else ("up", "first")
    return out, beams


def floor(cells: set[At]) -> dict[At, tuple[bool, bool, bool, bool]]:
    """Glass that lies in a floor, as one opening whose strips run to the right: to which sides each block goes on, back, forth, and to either side."""
    start = min(x for x, _ in cells)
    long = max(x for x, _ in cells) + 1 - start
    out = {}
    for x, y in cells:
        _, inside, last = cut(x - start, long)
        out[x, y] = inside > 0 and (x - 1, y) in cells, not last and (x + 1, y) in cells, (x, y - 1) in cells, (x, y + 1) in cells
    return out


def read(rows: list[str]) -> tuple[dict[At, str], set[At]]:
    """A drawing: `#` and `+` are two kinds of glass, `F` is frame."""
    cells = {(x, y): c for y, row in enumerate(rows) for x, c in enumerate(row)}
    return {at: c for at, c in cells.items() if c in "#+"}, {at for at, c in cells.items() if c == "F"}


def states(glass: dict[At, str], frames: set[At]) -> dict[str, str]:
    laid, beams = lay(glass, frames)
    return {f"{x},{y}": "".join(k if on else "-" for k, on in zip("lrud", p)) + str(p.gleam) for (x, y), p in sorted(laid.items())} | {f"{x},{y}": " ".join(b) for (x, y), b in sorted(beams.items())}


def example(rows: list[str], broken: bool) -> dict[str, object]:
    """One wall with the state of every block, and if `broken` what is different in it once each block of glass is gone, one at a time."""
    glass, frames = read(rows)
    whole = states(glass, frames)
    out: dict[str, object] = {"wall": rows, "states": whole}
    if broken:
        out["without"] = {f"{x},{y}": {k: v for k, v in states({p: c for p, c in glass.items() if p != (x, y)}, frames).items() if whole[k] != v} for x, y in sorted(glass)}
    return out


def framed(rows: list[str]) -> list[str]:
    glass, _ = read(rows)
    wide = max(map(len, rows))
    ring = {(x + dx, y + dy) for x, y in glass for dx, dy in WAYS.values()} - glass.keys()
    return ["".join(glass.get((x, y), "F" if (x, y) in ring else " ") for x in range(-1, wide + 1)) for y in range(-1, len(rows) + 1)]


def examples() -> list[dict[str, object]]:
    full = lambda wide, high: ["#" * wide] * high
    stepped = [" " * k + "#" * (12 - 2 * k) + " " * k for k in (3, 2, 1, 1, 0, 0, 0, 0)]
    large = [full(28, 20), full(36, 1), full(LONGEST, 2), stepped]
    small = [full(1, 1), full(7, 1), full(1, 6), full(3, 2), full(3, 6), full(5, 5), ["##  ##", "######", "## ###"], ["###", "# #", "###"], ["#", " ", "#"], ["## ##"], ["# #", "   ", "# #"], ["##++", "##++"], ["## +", "   +", "+++ "]]   # windows that share a beam or a corner, and two kinds side by side
    floors = [full(1, 1), full(5, 1), full(14, 1), full(6, 3), ["##  ", "####", " ###"]]
    lying = [{"floor": rows, "states": {f"{x},{y}": "".join(k if on else "-" for k, on in zip("bfud", sides)) for (x, y), sides in sorted(floor({(x, y) for y, row in enumerate(rows) for x, c in enumerate(row) if c == "#"}).items())}} for rows in floors]
    return [example(framed(rows), False) for rows in large] + [example(framed(rows), True) for rows in small] + lying


if __name__ == "__main__":
    EXAMPLES.write_text("[\n" + ",\n".join(json.dumps(e, separators=(",", ":")) for e in examples()) + "\n]\n")
