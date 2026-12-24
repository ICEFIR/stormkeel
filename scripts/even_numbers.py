"""The one rule by which numbers are rounded that are written into files of the game, so that every computer writes the same bytes.

The last bits of a sum hang on the processor and on the build of numpy: 0.15625 may come out a hair below or above, and then rounds to
0.1562 on one computer and to 0.1563 on another. So the noise goes first, at nine places, and only then comes the rounding that is wanted. A choice between two that may be alike, such as the
side a slanting face looks to, is made with `rounded` numbers too.
"""
from __future__ import annotations

from typing import Any

NOISE = 9   # places that are kept at first: far finer than any size we draw, far coarser than what sums get wrong


def rounded(x: Any, places: int) -> Any:
    """A number or an array of them to so many places, and never -0.0. Whole numbers stay what they are."""
    if isinstance(x, int):
        return x
    if hasattr(x, "round"):
        return x.round(NOISE).round(places) + 0.0
    return round(round(float(x), NOISE), places) + 0.0


def digits(x: float, most: int = 6) -> str:
    """A number as it stands in a mesh file, with at most so many digits that count."""
    return f"{rounded(x, NOISE):.{most}g}"
