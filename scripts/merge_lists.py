"""Merges JSON lists that many patches add to, entry by entry: names, tags, catalogues, the game's answers.

Two patches that each add a block put lines in the same place, and Git calls that a conflict. As data there is none. Git asks
this script for the files that `.gitattributes` marks with `merge=lists`, if it is told how:

    git -c merge.lists.driver='python3 scripts/merge_lists.py %O %A %B %P' merge <branch>

Without that it merges them as text, as ever. Where both sides changed one entry in different ways, or one of them has an entry twice, the file stays in conflict.
"""
from __future__ import annotations

from collections.abc import Callable
import json
from pathlib import Path
import sys
from typing import Any


class Contradiction(Exception):
    pass


def _rows(table: dict[str, Any], indent: str) -> str:
    return ",\n".join(f"{indent}{json.dumps(k)}: {json.dumps(v)}" for k, v in table.items())


# How the marked files are written: by the generator, its record, `ship_parts/game_blocks.py` and `joins_table.py`.
STYLES: tuple[Callable[[Any], str], ...] = (
    lambda d: json.dumps(d, indent=2, ensure_ascii=False) + "\n",
    lambda d: json.dumps(d, indent=1) + "\n",
    lambda d: "{\n" + _rows(d, "  ") + "\n}\n",
    lambda d: "{" + ",".join(f"\n{json.dumps(part)}: {{\n{_rows(table, '')}\n}}" for part, table in d.items()) + "\n}\n",
)


def style(text: str) -> Callable[[Any], str]:
    data = json.loads(text)
    for write in STYLES:
        try:
            if write(data) == text:
                return write
        except AttributeError:   # not a table of tables
            continue
    raise Contradiction("written in a way that is not known here")


_GONE = object()
ORDERED = {"grid"}   # lists in which place and number count, as in a recipe: each is one value, never put together from two sides


def _once(pairs: list[tuple[str, Any]], where: str = "") -> dict[str, Any]:
    """A table from its entries. One that stands there twice is an error: Python and the game would keep one of them and say nothing."""
    out = dict(pairs)
    if len(out) < len(pairs):
        names = [k for k, _ in pairs]
        raise Contradiction(f"{next(k for k in names if names.count(k) > 1)} stands twice in {where or 'one table'}")
    return out


def _ordered(where: str) -> bool:
    return where.rpartition("/")[2] in ORDERED


def _by_name(members: list[Any], where: str) -> dict[str, Any]:
    """The members of a list by what they name: a tag may write one as `"a:b"` or as `{"id": "a:b", "required": false}`, and both are the same block."""
    return _once([(v["id"] if isinstance(v, dict) and isinstance(v.get("id"), str) else v if isinstance(v, str) else json.dumps(v, sort_keys=True), v) for v in members], where)


def _read(file: str) -> str:
    return Path(file).read_text(encoding="utf-8")


def _parsed(text: str) -> Any:
    """What a file says, looked through to the bottom before anything is merged: a merge takes whole parts over unread where only one side changed them."""
    data = json.loads(text, object_pairs_hook=_once)
    parts = [("", data)]
    while parts:
        where, part = parts.pop()
        inner = part if isinstance(part, dict) else _by_name(part, where) if isinstance(part, list) and not _ordered(where) else {}
        parts += [(f"{where}/{k}", v) for k, v in inner.items()]
    return data


def merged(base: Any, ours: Any, theirs: Any, where: str = "") -> Any:
    if ours == theirs or theirs == base:
        return ours
    if ours == base:
        return theirs
    if isinstance(ours, dict) and isinstance(theirs, dict) and (base is _GONE or isinstance(base, dict)):
        old = {} if base is _GONE else base
        out = {}
        for k in [*ours, *(k for k in theirs if k not in ours)]:
            value = merged(old.get(k, _GONE), ours.get(k, _GONE), theirs.get(k, _GONE), f"{where}/{k}")
            if value is not _GONE:
                out[k] = value
        return dict(sorted(out.items())) if list(ours) == sorted(ours) and list(theirs) == sorted(theirs) else out
    if isinstance(ours, list) and isinstance(theirs, list) and not _ordered(where) and (base is _GONE or isinstance(base, list)):
        out = list(merged({} if base is _GONE else _by_name(base, where), _by_name(ours, where), _by_name(theirs, where), where).values())
        return sorted(out) if all(isinstance(v, str) for v in out) and ours == sorted(ours) and theirs == sorted(theirs) else out
    raise Contradiction(f"both sides changed {where or 'the file'}")


def main(base: str, ours: str, theirs: str, name: str) -> int:
    try:
        text, old = _read(ours), _read(base)
        data = merged(_parsed(old) if old.strip() else _GONE, _parsed(text), _parsed(_read(theirs)))
        Path(ours).write_text(style(text)(data), encoding="utf-8")
    except (Contradiction, ValueError) as e:
        print(f"{name}: {e}; merge it by hand", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(*sys.argv[1:5]))
