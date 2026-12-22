"""Block pictures from disk for Blender. A picture that is not there stops the script; nothing takes its place."""
from __future__ import annotations

from pathlib import Path

import bpy


def block_picture(block: str, path: Path) -> bpy.types.Image:
    if not path.is_file():
        raise FileNotFoundError(f"no picture for {block}: looked for {path}")
    image = bpy.data.images.load(str(path), check_existing=True)
    if not all(image.size):  # Blender loads a file it cannot read as an empty picture
        bpy.data.images.remove(image)
        raise ValueError(f"the picture for {block} cannot be read: {path}")
    return image
