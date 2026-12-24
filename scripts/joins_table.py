"""The game's own answers to how its blocks join, for the test of the block check: `just joins-table`.

`ids <file>` writes the ship blocks that the game shall answer for. `keep <file>` packs its answers into `joins_by_the_game.json`
beside the tests: states of one family that say the same are kept once, under the family's name. Beside them stands how many
states of each block the game answered for.
"""
from __future__ import annotations

from collections import Counter
from itertools import product
import json
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parent))

from ship_parts.block_grid import LINES
from ship_parts.build_check import FLUIDS, TABLE, family, read, states_of
from ship_parts.furniture import FURNITURE

UNASKED = ("waterlogged", "powered", "color", "run")   # no answer hangs on these, and `packed` sees to it
KEPT = Path(__file__).with_name("tests") / "joins_by_the_game.json"


def ids() -> list[str]:
    return sorted({n.partition("[")[0] for k in TABLE.values() for n in k[1:] if n} | {*FLUIDS, *LINES, *FURNITURE})


def states(plain: str) -> list[str]:
    """Every state that a ship may have of a block, written in full."""
    values = states_of(plain)
    return [f"{plain}[{','.join(f'{k}={v}' for k, v in zip(values, pick))}]" for pick in product(*values.values())] if values else [plain]


def key(state: str, by_family: bool = True) -> str:
    plain, kin, s = read(state)
    return f"{kin if by_family else plain}[{','.join(f'{k}={v}' for k, v in s.items() if k not in UNASKED)}]"


def packed(rows: dict[str, str]) -> dict[str, str]:
    """One answer for each state of a family, and one for each block that differs from the rest of its family."""
    out: dict[str, str] = {}
    said: dict[str, str] = {}
    for state, answer in rows.items():
        own = key(state, by_family=False)
        if said.setdefault(own, answer) != answer:
            raise ValueError(f"{own} has two answers, {said[own]} and {answer}: it hangs on one of {UNASKED}, which the table leaves out")
        if out.setdefault(key(state), answer) != answer:
            out[own] = answer
    return dict(sorted(out.items()))


def answers(lines: list[str]) -> dict[str, str]:
    """The game's lines for the states that a ship may have."""
    out = {}
    for line in lines:
        state, _, answer = line.partition(" ")
        try:
            read(state)
        except KeyError:  # under water, powered, flowing
            continue
        out[state] = answer
    return out


if __name__ == "__main__":
    what, file = sys.argv[1], Path(sys.argv[2])
    if what == "ids":
        file.write_text("\n".join(ids()) + "\n")
    else:
        rows = answers(Path(f"{file}.out").read_text().splitlines())
        if lost := sorted(set(ids()) - {state.partition("[")[0] for state in rows}):
            sys.exit(f"none of the states that the game named is known here, a property is missing in the table: {', '.join(lost)}")
        kept = {"asked": dict(sorted(Counter(state.partition("[")[0] for state in rows).items())), "answers": packed(rows)}
        KEPT.write_text("{" + ",".join(f"\n{json.dumps(part)}: {{\n" + ",\n".join(f"{json.dumps(k)}: {json.dumps(v)}" for k, v in table.items()) + "\n}" for part, table in kept.items()) + "\n}\n")
        print(f"{KEPT.name}: {len(rows)} states of {len(kept['asked'])} blocks, {len(kept['answers'])} answers")
