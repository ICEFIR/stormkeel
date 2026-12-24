"""Block pictures for Blender, and palettes that fetch one only for a material that is used.

A picture that is needed and not there stops the script; nothing takes its place. The refusals work without Blender.
"""
from __future__ import annotations

from collections.abc import Callable, Mapping
from functools import cache, partial
from pathlib import Path
from typing import Any

BLOCKS = Path(__file__).resolve().parents[2] / "common/src/main/resources/assets/neutron/textures/block"
# Koldrun tiles that show one of our own blocks, and its texture.
KOLDRUN = {"wall": "holdstone_bricks", "roof": "holdstone_bricks", "rib": "holdstone", "gilt": "riveted_bronze", "gilt_dk": "riveted_bronze", "trim": "riveted_bronze",
           "hoop": "riveted_bronze", "trim_dk": "bronze_trim", "hoop_dk": "bronze_trim", "iron_plate": "riveted_iron", "iron_worn": "riveted_iron", "cyan": "quenchglass"}
POINTER = b"version https://git-lfs"


def refuse_pointer(what: str, path: object, data: bytes) -> None:
    if data.startswith(POINTER):
        raise ValueError(f"the picture for {what} is still a Git LFS pointer, run `git lfs pull`: {path}")


def _open(path: Path) -> Any:
    import bpy
    return bpy.data.images.load(str(path), check_existing=True)


def block_picture(what: str, path: Path, load: Callable[[Path], Any] = _open) -> Any:
    """The Blender image in a file. `what` is the block or texture to name when there is none."""
    if not path.is_file():
        raise FileNotFoundError(f"no picture for {what}: looked for {path}")
    with path.open("rb") as f:
        refuse_pointer(what, path, f.read(len(POINTER)))
    image = load(path)
    if not all(image.size):  # Blender opens a file it cannot read as an empty picture
        raise ValueError(f"the picture for {what} cannot be read: {path}")
    return image


def koldrun_pictures(folder: Path = BLOCKS, load: Callable[[Path], Any] = _open) -> dict[str, Callable[[], Any]]:
    """How to fetch the picture of each tile that has one."""
    return {tile: partial(block_picture, f"neutron:{texture}", folder / f"{texture}.png", load) for tile, texture in KOLDRUN.items()}


class Palette(dict):
    """Materials by key. Those in `later` are made when they are first asked for, so a scene needs only the pictures it shows.

    Going through it, as `dict(palette)` does, finds only what has been made; `copy` keeps the rest."""

    def __init__(self, made: Mapping[str, Any], later: Mapping[str, Callable[[], Any]]):
        super().__init__(made)
        self.later = {key: cache(make) for key, make in later.items()}  # a copy gets the same material, not a second one

    def __missing__(self, key: str) -> Any:
        if key not in self.later:
            raise KeyError(key)
        self[key] = made = self.later[key]()
        return made

    def __contains__(self, key: object) -> bool:
        return super().__contains__(key) or key in self.later

    def copy(self) -> Palette:
        return Palette(self, self.later)

    def made(self, key: str) -> bool:
        return super().__contains__(key)
