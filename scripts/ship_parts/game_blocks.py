"""The game blocks our builds may use, with every state each of them has.

The list beside this file is made from the installed game by `python3 scripts/ship_parts/game_blocks.py`, and a test
compares the two. So a wrong id or state is found where blocks leave a build, also on a machine without the game.
"""
from __future__ import annotations

from functools import lru_cache
import json
from pathlib import Path
import sys

if __name__ == "__main__":
    sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

LIST = Path(__file__).with_name("game_blocks.json")
States = dict[str, dict[str, list[str]]]  # id: property: values


@lru_cache
def listed() -> States:
    return json.loads(LIST.read_text())


def parse(block: str) -> tuple[str, dict[str, str]]:
    """Id and properties of a block written as in a command. Nothing may be said twice, for only one of the two would count."""
    plain, _, rest = block.partition("[")
    pairs = [tuple(pair.split("=", 1)) for pair in rest.removesuffix("]").split(",")] if rest else []
    state = dict(pairs)
    if len(state) < len(pairs):
        raise KeyError(f"{block} gives a property twice")
    return plain, state


@lru_cache(maxsize=None)
def real(block: str) -> str:
    """The block, written as in a command, if the game has it in that state."""
    plain, state = parse(block)
    if plain not in listed():
        raise KeyError(f"{block}: no block {plain} in {LIST.name}")
    for key, value in state.items():
        if value not in listed()[plain].get(key, ()):
            raise KeyError(f"{block}: {plain} has no state {key}={value}")
    return block


def installed(names: set[str], files) -> States:
    """The same list read from the game's own files."""
    return {name: {key: sorted(values) for key, values in sorted(files.choices(name).items())} for name in sorted(names)}


if __name__ == "__main__":
    from ship_parts import solaric_blocks  # noqa: F401  (its kinds are listed too)
    from ship_parts.block_grid import used_ids
    from ship_parts.game_textures import GameFiles

    rows = installed(used_ids(), GameFiles())
    LIST.write_text("{\n" + ",\n".join(f"  {json.dumps(k)}: {json.dumps(v)}" for k, v in rows.items()) + "\n}\n")
