"""Geometry checks for the numpy ship-part builder (no Blender needed)."""
from __future__ import annotations

from pathlib import Path
import sys
import unittest

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from ship_parts.block_mesh import BlockMesh, cut_corners, inset

SQUARE = [(0, 0), (4, 0), (4, 2), (0, 2)]


def volume(m: BlockMesh) -> float:
    """Signed volume; positive only when every face points outward."""
    t = m.triangles()
    return float((t[:, 0] * np.cross(t[:, 1], t[:, 2])).sum() / 6)


class BlockMeshTest(unittest.TestCase):
    def test_solids_face_outward_whatever_the_input_order(self):
        for poly in (SQUARE, SQUARE[::-1]):
            for z in ((0, 3), (3, 0)):
                m = BlockMesh()
                m.prism(poly, z, "a")
                self.assertAlmostEqual(volume(m), 24)
        for ring, axes, at in (([(0, 0), (4, 0), (4, 2), (0, 2)], (1, 2), 0), ([(0, 0), (4, 0), (4, 2), (0, 2)], (0, 2), 1)):
            for order in (1, -1):
                for ends in ((0, 3), (3, 0)):
                    m = BlockMesh()
                    rings = [np.insert(np.array(ring[::order], float), at, v, axis=1) for v in ends]
                    m.loft(rings, axes, "a")
                    self.assertAlmostEqual(volume(m), 24)

    def test_staves_close_a_ring_of_the_right_size(self):
        m = BlockMesh()
        sides = 64
        for i in range(sides):
            m.stave_x((2, 5), (1, -1), (i + 0.5) * 2 * np.pi / sides, np.pi / sides, (3, 4), "a")
        self.assertAlmostEqual(volume(m), 3 * np.pi * (16 - 9), delta=0.2)
        np.testing.assert_allclose(m.moved((1, 2, 3)).triangles().min((0, 1)), m.triangles().min((0, 1)) + (1, 2, 3))

    def test_wells_leave_closed_solids(self):
        m = BlockMesh()
        m.box((0, 10), (0, 4), (0, 5), "a")
        m.solid([(0, 0, 5), (10, 0, 5), (10, 4, 5), (0, 4, 5), (2, 0, 7), (8, 0, 7), (8, 4, 7), (2, 4, 7)], "a")
        self.assertAlmostEqual(volume(m), 264)
        m.carve([((3, 5), (1, 3), (2, 9)), ((6, 7), (1, 3), (-1, 9))])
        self.assertAlmostEqual(volume(m), 264 - 4 * 5 - 2 * 7)
        flat = m.triangles()
        np.testing.assert_allclose(np.cross(flat[:, 1] - flat[:, 0], flat[:, 2] - flat[:, 0]).sum(0), 0, atol=1e-9)

    def test_blocks_nobody_sees_do_not_stop_a_well(self):
        m = BlockMesh()
        m.box((0, 4), (0, 4), (0, 4), "a")
        m.blocks(np.array([[(1, 1, 1), (2, 2, 2)]]), np.empty((0, 4, 3)), "core")
        m.carve([((3, 5), (1, 3), (2, 9))])
        self.assertEqual((m.materials(), len(m.solids)), (["a"], 5))

    def test_mirroring_keeps_faces_outward(self):
        m = BlockMesh()
        m.box((0, 2), (1, 2), (3, 6), "a")
        for axes, flipped in (("y", (1, -1, 1)), ("z", (1, 1, -1)), ("yz", (1, -1, -1))):
            r = BlockMesh()
            r.add(m, axes)
            self.assertAlmostEqual(volume(r), 6)
            np.testing.assert_allclose(r.triangles().reshape(-1, 3).mean(0), m.triangles().reshape(-1, 3).mean(0) * flipped, atol=1.0)

    def test_inset_moves_edges_and_cut_corners_stays_inside(self):
        np.testing.assert_allclose(inset(SQUARE, 0.5), [(0.5, 0.5), (3.5, 0.5), (3.5, 1.5), (0.5, 1.5)])
        np.testing.assert_allclose(inset(SQUARE[::-1], 0.5).min(0), (0.5, 0.5))
        cut = cut_corners(SQUARE, 0.4)
        self.assertEqual(len(cut), 8)
        np.testing.assert_allclose((cut.min(0), cut.max(0)), ((0, 0), (4, 2)))


if __name__ == "__main__":
    unittest.main()
