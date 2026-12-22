"""The game's own answers to how its blocks join, for the test of the block check: `just joins-table`.

`ids <file>` writes the ship blocks that the game shall answer for. `keep <file>` packs its answers into `joins_by_the_game.json`
beside the tests: states of one family that say the same are kept once, under the family's name.
"""
from __future__ import annotations

import json
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parent))

from ship_parts.build_check import FLUIDS, TABLE, read

KEPT = Path(__file__).with_name("tests") / "joins_by_the_game.json"


def ids() -> list[str]:
    return sorted({n.partition("[")[0] for k in TABLE.values() for n in k[1:] if n} | set(FLUIDS))


def key(state: str, by_family: bool = True) -> str:
    plain, kin, s = read(state)
    return f"{kin if by_family else plain}[{','.join(f'{k}={v}' for k, v in s.items() if k not in ('waterlogged', 'powered'))}]"


def packed(rows: dict[str, str]) -> dict[str, str]:
    """One answer for each state of a family, and one for each block that differs from the rest of its family."""
    out: dict[str, str] = {}
    for state, answer in rows.items():
        if out.setdefault(key(state), answer) != answer:
            out[key(state, by_family=False)] = answer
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
        kept = packed(answers(Path(f"{file}.out").read_text().splitlines()))
        KEPT.write_text("{\n" + ",\n".join(f"{json.dumps(k)}: {json.dumps(v)}" for k, v in kept.items()) + "\n}\n")
        print(f"{KEPT.name}: {len(kept)} answers")
