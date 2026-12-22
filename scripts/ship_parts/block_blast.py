"""Blocky gun blast: fire cubes, smoke cubes, pressure rings and shot wakes on the barrel's own grid.

Local frame: origin in the muzzle, shot leaving toward -x. Everything travels in straight lines away from
the muzzle, one step per frame, and cubes shrink in halves instead of fading.
"""
from __future__ import annotations

import numpy as np

from ship_parts.block_mesh import BlockMesh
from ship_parts.dwarven_kit import noise

FRAMES = 22
BEST = 5  # the frame used for stills


def _cube(m: BlockMesh, c: np.ndarray, size: float, mat: str) -> None:
    m.box(*((v - size / 2, v + size / 2) for v in c), mat)


def _grid(radius: int):
    r = range(-radius, radius + 1)
    return [(j, k) for j in r for k in r if j * j + k * k <= radius * radius + 1]


def _fire(m: BlockMesh, age: int, seed: int) -> None:
    head, tail = 34 * (1 - np.exp(-(age + 1) / 3.0)), max(0.0, 3.2 * (age - 5))
    burn = max(0.0, 1 - age / 13)
    for i in range(int(tail), int(head) + 1):
        t = (i - tail) / max(head - tail, 1)
        wide = (1.7 + 6.4 * np.sin(np.pi * min(1.0, t * 0.62 + 0.10)) ** 1.25) * (0.55 + 0.45 * burn)
        if t > 0.62:
            wide *= 1 - 0.75 * (t - 0.62) / 0.38
        for j, k in _grid(9):
            r = np.hypot(j, k)
            # The pattern rides along with the shot, in tongues several blocks long.
            ride = i - 3 * age
            tongue = 0.62 + 0.75 * noise(ride // 5, j // 2, k // 2, seed) + 0.25 * noise(ride, j, k, seed)
            q = r / (wide * tongue)
            if q > 1:
                continue
            heat = (1 - q) * 1.25 + 0.55 * (1 - t) - 0.075 * age + 0.22 * (noise(i, j, k, seed, 9) - 0.5)
            mat = "fire_white" if heat > 0.98 else "fire_yellow" if heat > 0.62 else "fire_orange" if heat > 0.26 else "fire_red"
            solid = q < 0.55 and burn > 0.35
            _cube(m, np.array([-i - 0.5, j, k], float), 1.0 if solid else (1.0, 0.75, 0.5)[int(noise(j, k, i, seed, 4) * 3)], mat)


def _smoke(m: BlockMesh, age: int, seed: int) -> None:
    """Two-block cubes that roll out behind the fire and thin out from the edge."""
    if age < 2:
        return
    head, tail = 26 * (1 - np.exp(-age / 6.0)), 0.5 * max(0, age - 8)
    for i in range(int(tail // 2) - 1, int(head // 2) + 1):
        t = i * 2 / max(head, 1)
        wide = (2.2 + 0.30 * age) * (0.75 + 0.8 * np.sin(np.pi * np.clip(t * 0.85 + 0.12, 0, 1)))
        for j, k in _grid(5):
            r = 2 * np.hypot(j, k)
            edge = wide * (0.65 + 0.7 * noise(i - age // 3, j, k, seed, 21))
            if r > edge or noise(i, j, k, seed, 22) < 0.05 * max(0, age - 6):
                continue
            if age < 9 and r < 0.45 * wide:  # still burning inside
                continue
            _cube(m, np.array([-2.0 * i - 2, 2.0 * j, 2.0 * k + 0.12 * age]), 2.0 if r < 0.7 * edge else 1.5, "smoke")


def _ring(m: BlockMesh, x: float, radius: float, width: float, cell: float) -> None:
    n = int(np.ceil((radius + width) / cell))
    for j in range(-n, n):
        for k in range(-n, n):
            c = np.array([(j + 0.5) * cell, (k + 0.5) * cell])
            if abs(np.hypot(*c) - radius) < width / 2:
                size = cell * (1.0 if noise(j, k, int(radius)) > 0.25 else 0.6)
                _cube(m, np.array([x, *c]), size, "vapor")


def _wake(m: BlockMesh, age: int, seed: int) -> None:
    """The round's cyan wake: long straight bars, stepped back at both ends."""
    nose, tail = 12.0 * (age + 1), max(6.0, 6.5 * (age - 2))
    if tail >= nose or age > 14:
        return
    for j, k in _grid(3):
        r = np.hypot(j, k)
        a, b = nose - 5 * r - 6 * noise(j, k, seed, 31), tail + 6 * r + 9 * noise(j, k, seed, 32)
        while b < a:  # broken into bars so the sky shows between them
            length = 3 + 7 * noise(j, k, int(b), seed)
            if noise(j, k, int(b), seed, 5) > 0.2 + 0.12 * r:
                w = 0.44 if r < 1.5 else 0.3
                m.box((-min(a, b + length), -b), (0.8 * j - w, 0.8 * j + w), (0.8 * k - w, 0.8 * k + w), "wake_hot" if r < 1.1 else "wake")
            b += length + 0.6


def _sparks(m: BlockMesh, age: int, seed: int) -> None:
    for i in range(110):
        life = 5 + 15 * noise(i, seed, 41)
        if age > life:
            continue
        side = 2 * np.pi * noise(i, seed, 42)
        out = 0.25 + 1.0 * noise(i, seed, 43)
        d = np.array([-1.0 - 0.6 * noise(i, seed, 45), out * np.cos(side), out * np.sin(side)])
        reach = (6 + 26 * noise(i, seed, 44)) * (1 - np.exp(-(age + 1) / 5.0))
        size = 0.42 if i % 3 else 0.6
        for back in range(3):  # a spark is a short straight trail of shrinking cubes
            _cube(m, np.round((d * (reach - 0.75 * back) - (0, 0, 0.012 * age * age)) * 4) / 4, size * (1 - 0.28 * back), "spark" if back else "fire_yellow")


def build_blast(age: int, seed: int = 0) -> BlockMesh:
    """One frame of the discharge, `age` frames after the shot."""
    m = BlockMesh()
    if age <= 13:
        _fire(m, age, seed)
    _smoke(m, age, seed)
    if age <= 12:
        _ring(m, 5.0 + 0.7 * age, 4.6 + 1.0 * age, 1.0, 0.5)
        if age >= 2:
            _ring(m, 1.0 + 0.6 * age, 3.0 + 0.8 * age, 0.9, 0.5)
    _wake(m, age, seed)
    _sparks(m, age, seed)
    return m
