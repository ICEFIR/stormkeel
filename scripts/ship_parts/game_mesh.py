"""Reads the meshes of Minecraft models as NeoForge does (`ObjTokenizer`, `ObjModel` and `ObjMaterialLibrary`, 21.1.228).

Every directive those three know is followed, or passed over because the game does not use it either, or refused by name.
What the game itself fails on is refused too. Two things it reads are left out here on purpose: `Ka`, how strongly a face
glows, and a grey `Kd`, which darkens a face the way the game shades sides; a picture has lights of its own for both.
"""
from __future__ import annotations

from collections.abc import Callable, Iterator
import re
from typing import NamedTuple

Read = Callable[[str], bytes]  # a file by its path from `assets/`
CORNERS = ((0.0, 0.0), (0.0, 1.0), (1.0, 1.0), (1.0, 0.0))  # texture coordinates of a face that gives none
NAMED = ("mtllib", "s", "g", "o")  # they break off without a word behind them
UNUSED = ("map_Ka", "Ks", "map_Ks", "Ns", "d", "Tr")  # the game reads these of a material and never looks at them


class MeshFace(NamedTuple):
    texture: str                                  # as its material names it: `#key` or an id
    corners: tuple[tuple[float, float, float], ...]  # four, a triangle repeats its last
    uv: tuple[tuple[float, float], ...]           # downwards


def lines(text: str) -> Iterator[list[str]]:
    """Words of each line. A backslash at the end goes on in the next line; `#` makes a comment only as the first character."""
    rows = iter(re.split(r"\r\n|\r|\n", text))
    for row in rows:
        words: list[str] = []
        while row and not row.startswith("#"):
            more = row.endswith("\\")
            words += [w for w in re.split("[\t ]+", row[:-1] if more else row) if w]
            if not more:
                break
            row = next(rows, "")
        if words:
            yield words


def beside(model: str, file: str) -> str:
    """Path of a material file as a mesh names it: next to the mesh, or anywhere by a full id."""
    space, _, near = model.partition("/")
    path = f"{near.rpartition('/')[0]}/{file}".lstrip("/")
    if ":" in file:
        space, _, path = file.partition(":")
    if not re.fullmatch(r"[a-z0-9_.-]*", space) or not re.fullmatch(r"[a-z0-9/._-]+", path) or {"", ".", ".."} & set(path.split("/")):
        raise ValueError(f"{model}: the game cannot open a material file called {file}")
    return f"{space or 'minecraft'}/{path}"


def _numbers(words: list[str], least: int, rest: tuple[float, ...]) -> tuple[float, ...]:
    """The numbers behind a directive, filled up from `rest`; more than those are passed over."""
    if len(words) - 1 < least:
        raise ValueError(f"{words[0]} needs {least} numbers")
    given = tuple(map(float, words[1:1 + len(rest)]))
    return given + rest[len(given):]


def materials(read: Read, path: str) -> dict[str, str]:
    """The texture of each material in a file, empty for one that names none."""
    out: dict[str, str] = {}
    name = None
    for words in lines(read(path).decode()):
        kind = words[0]
        if kind == "newmtl":
            name = " ".join(words[1:])
            out[name] = ""   # a second one of the same name takes its place
            continue
        if kind not in ("Ka", "Kd", "map_Kd", "forge_TintIndex", "neoforge_TintIndex", *UNUSED):
            continue
        if name is None:
            raise ValueError(f"{path}: {kind} stands before any newmtl")
        if kind == "map_Kd":
            if len(words) < 2:
                raise ValueError(f"{path}: map_Kd of {name} names no texture")
            out[name] = words[-1]   # options stand before it
        elif kind == "Kd":
            r, g, b, a = _numbers(words, 3, (0.0, 0.0, 0.0, 1.0))
            if not r == g == b or a != 1:
                raise ValueError(f"{path}: {name} is dyed by {' '.join(words)}, which is not drawn here")
        elif kind.endswith("TintIndex") and int(words[1]) >= 0:
            raise ValueError(f"{path}: {name} is dyed by its {kind}, which is not drawn here")
    return out


def faces(read: Read, model: str, library: str | None = None, flip: bool = False) -> list[MeshFace]:
    """What a mesh draws. `library` is the material file that its JSON model may set over the mesh's own, and `flip` its word
    that the mesh counts its texture coordinates upwards."""
    points: list[tuple[float, float, float]] = []
    places: list[tuple[float, float]] = []
    out: list[MeshFace] = []
    skins = materials(read, beside(model, library)) if library else {}
    skin: str | None = None

    def index(text: str, count: int, what: str) -> int:
        n = int(text or 0)
        n = count + n if n < 0 else n - 1
        if not 0 <= n < count:
            raise ValueError(f"{model}: a face names {what} {text or 'nothing'} of {count}")
        return n

    for words in lines(read(model).decode()):
        kind = words[0]
        if kind in NAMED and len(words) < 2:
            raise ValueError(f"{model}: {kind} without a name")
        if kind == "mtllib" and not library:
            skins = materials(read, beside(model, words[1]))   # it takes the place of the one before
        elif kind == "usemtl":
            skin = " ".join(words[1:])
            if skin not in skins:
                raise KeyError(f"{model}: no material {skin} among {sorted(skins)}")
            texture = skins[skin]
        elif kind == "v":
            x, y, z, w = _numbers(words, 3, (0.0, 0.0, 0.0, 1.0))
            if not w:
                raise ValueError(f"{model}: {' '.join(words)} lies nowhere")
            points.append((x / w, y / w, z / w))
        elif kind == "vt":
            places.append(_numbers(words, 1, (0.0, 0.0)))
        elif kind == "vc":
            raise ValueError(f"{model}: vc dyes its corners, which is not drawn here")
        elif kind == "f":
            corners = [w.rstrip("/").split("/") for w in words[1:]]
            if len(corners) < 3:
                raise ValueError(f"{model}: a face of {len(corners)} corners")
            if skin is None:
                continue   # the game leaves out what has no material yet
            if not texture:
                raise KeyError(f"{model}: its material {skin} names no texture")
            four = [corners[min(i, len(corners) - 1)] for i in range(4)]   # the game draws no more than four
            uv = [places[index(c[1], len(places), "texture corner")] if len(c) > 1 and places else CORNERS[i] for i, c in enumerate(four)]
            out.append(MeshFace(texture, tuple(points[index(c[0], len(points), "corner")] for c in four), tuple((u, 1 - v if flip else v) for u, v in uv)))
    return out
