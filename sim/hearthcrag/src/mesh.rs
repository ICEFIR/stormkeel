//! Draw data: exposed faces merged into rectangles, four bytes each, grouped by 16-block section.
//!
//! A quad packs, from bit 0: x, y, z (4 bits each, within the section), face (3 bits: axis * 2 + high
//! side), width - 1 and height - 1 (4 bits each, along the next two axes in xyz order), material (8).

use std::borrow::Cow;

use crate::grid::BitGrid;
use crate::hull::{Hull, SECTION};
use crate::label::label;

#[derive(Clone, Debug, Default)]
pub struct Section {
    pub at: [i32; 3],
    /// Faces before merging.
    pub faces: u32,
    pub quads: Vec<u32>,
}

/// Bytes the host needs per non-empty section besides its quads: position and range.
pub const SECTION_BYTES: usize = 16;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Quad {
    pub at: [i32; 3],
    pub axis: usize,
    pub high: bool,
    pub size: [i32; 2],
    pub material: u8,
}

impl Quad {
    pub fn unpack(q: u32) -> Self {
        let bits = |at: u32, n: u32| (q >> at & ((1 << n) - 1)) as i32;
        Self {
            at: [bits(0, 4), bits(4, 4), bits(8, 4)],
            axis: bits(12, 3) as usize / 2,
            high: bits(12, 3) & 1 == 1,
            size: [bits(15, 4) + 1, bits(19, 4) + 1],
            material: bits(23, 8) as u8,
        }
    }

    fn pack(&self) -> u32 {
        let face = self.axis as u32 * 2 + self.high as u32;
        self.at[0] as u32
            | (self.at[1] as u32) << 4
            | (self.at[2] as u32) << 8
            | face << 12
            | (self.size[0] as u32 - 1) << 15
            | (self.size[1] as u32 - 1) << 19
            | (self.material as u32) << 23
    }
}

/// Blocks to draw at one level of detail. Coarse cells span `1 << level` blocks of hull space.
pub struct DrawGrid<'h> {
    pub solid: Cow<'h, BitGrid>,
    pub material: Cow<'h, [u8]>,
}

impl<'h> DrawGrid<'h> {
    /// Full detail, interiors included.
    pub fn full(hull: &'h Hull) -> Self {
        Self {
            solid: Cow::Borrowed(&hull.shape.solid),
            material: Cow::Borrowed(&hull.material),
        }
    }

    /// Halves the resolution. A coarse cell is solid if any of its blocks is, so plating never vanishes;
    /// it takes the material that fills most of it.
    pub fn halved(&self) -> DrawGrid<'static> {
        let from = self.solid.dims;
        let dims = from.map(|d| d / 2 + 2);
        let mut solid = BitGrid::new(dims);
        let mut material = vec![0; dims.iter().map(|&d| d as usize).product()];
        for z in 0..from[2] / 2 {
            for y in 0..from[1] / 2 {
                for x in 0..from[0] / 2 {
                    let mut seen = [0u8; 8];
                    for (i, m) in seen.iter_mut().enumerate() {
                        let [dx, dy, dz] = [i & 1, i >> 1 & 1, i >> 2].map(|v| v as i32);
                        *m = self.material[index(from, [x * 2 + dx, y * 2 + dy, z * 2 + dz])];
                    }
                    if seen == [0; 8] {
                        continue;
                    }
                    let votes = |m: u8| {
                        (
                            seen.iter().filter(|&&s| s == m).count(),
                            std::cmp::Reverse(m),
                        )
                    };
                    let best = seen
                        .into_iter()
                        .filter(|&m| m != 0)
                        .max_by_key(|&m| votes(m))
                        .unwrap();
                    solid.set([x, y, z], true);
                    material[index(dims, [x, y, z])] = best;
                }
            }
        }
        DrawGrid {
            solid: Cow::Owned(solid),
            material: Cow::Owned(material),
        }
    }

    /// Fills every space that open air cannot reach, which removes interior faces seen only from inside.
    pub fn sealed(&self) -> DrawGrid<'static> {
        let air = label(&self.solid.inverted());
        // Cell zero is always outside, and its run is the first one labelled.
        let outside = air.component[0];
        let mut solid = self.solid.clone().into_owned();
        for (run, &component) in air.runs.iter().zip(&air.component) {
            if component != outside {
                (run.x0..run.x1).for_each(|x| solid.set([x, run.y, run.z], true));
            }
        }
        DrawGrid {
            solid: Cow::Owned(solid),
            material: Cow::Owned(self.material.to_vec()),
        }
    }

    pub fn section_dims(&self) -> [i32; 3] {
        self.solid.dims.map(|d| (d + SECTION - 1) / SECTION)
    }

    /// All non-empty sections.
    pub fn mesh(&self) -> Vec<Section> {
        let [sx, sy, sz] = self.section_dims();
        let all = (0..sx * sy * sz).map(|i| [i % sx, i / sx % sy, i / (sx * sy)]);
        all.map(|at| self.mesh_section(at))
            .filter(|s| !s.quads.is_empty())
            .collect()
    }

    pub fn mesh_section(&self, at: [i32; 3]) -> Section {
        const N: usize = SECTION as usize;
        let mut out = Section {
            at,
            ..Section::default()
        };
        let base = at.map(|v| v * SECTION);
        let dims = self.solid.dims;
        // Rows of the section and its surroundings: bit x + 1 is block x.
        let mut rows = [[0u32; N + 2]; N + 2];
        let mut any = 0;
        for (z, plane) in rows.iter_mut().enumerate() {
            for (y, row) in plane.iter_mut().enumerate() {
                let (gy, gz) = (base[1] + y as i32 - 1, base[2] + z as i32 - 1);
                if gy >= 0 && gy < dims[1] && gz >= 0 && gz < dims[2] {
                    *row = bits18(self.solid.row(gy, gz), base[0] - 1);
                    any |= *row;
                }
            }
        }
        if any == 0 {
            return out;
        }
        for axis in 0..3 {
            for high in [false, true] {
                // masks[layer][v] has bit u set where the face is open; u, v are the other two axes in order.
                let mut masks = [[0u16; N]; N];
                for z in 0..N {
                    for y in 0..N {
                        let row = rows[z + 1][y + 1];
                        let hidden = match (axis, high) {
                            (0, false) => row << 1,
                            (0, true) => row >> 1,
                            (1, false) => rows[z + 1][y],
                            (1, true) => rows[z + 1][y + 2],
                            (_, false) => rows[z][y + 1],
                            (_, true) => rows[z + 2][y + 1],
                        };
                        let mut open = (row & !hidden) >> 1 & 0xffff;
                        out.faces += open.count_ones();
                        match axis {
                            0 => {
                                while open != 0 {
                                    masks[open.trailing_zeros() as usize][z] |= 1 << y;
                                    open &= open - 1;
                                }
                            }
                            1 => masks[y][z] = open as u16,
                            _ => masks[z][y] = open as u16,
                        }
                    }
                }
                for (layer, mask) in masks.iter_mut().enumerate() {
                    self.merge(base, axis, high, layer, mask, &mut out.quads);
                }
            }
        }
        out
    }

    /// Greedy rectangles of one material over one layer.
    fn merge(
        &self,
        base: [i32; 3],
        axis: usize,
        high: bool,
        layer: usize,
        mask: &mut [u16; 16],
        out: &mut Vec<u32>,
    ) {
        let place = |u: usize, v: usize| match axis {
            0 => [layer, u, v],
            1 => [u, layer, v],
            _ => [u, v, layer],
        };
        let material = |u: usize, v: usize| {
            let c = place(u, v);
            self.material[index(self.solid.dims, [0, 1, 2].map(|a| base[a] + c[a] as i32))]
        };
        for v in 0..16 {
            while mask[v] != 0 {
                let u = mask[v].trailing_zeros() as usize;
                let m = material(u, v);
                let mut w = 1;
                while u + w < 16 && mask[v] >> (u + w) & 1 == 1 && material(u + w, v) == m {
                    w += 1;
                }
                let span = (((1u32 << w) - 1) << u) as u16;
                let mut h = 1;
                while v + h < 16
                    && mask[v + h] & span == span
                    && (u..u + w).all(|i| material(i, v + h) == m)
                {
                    h += 1;
                }
                mask[v..v + h].iter_mut().for_each(|row| *row &= !span);
                let at = place(u, v).map(|c| c as i32);
                out.push(
                    Quad {
                        at,
                        axis,
                        high,
                        size: [w as i32, h as i32],
                        material: m,
                    }
                    .pack(),
                );
            }
        }
    }
}

impl Hull {
    /// Rebuilds the draw sections touched by damage since the last call.
    pub fn take_dirty_sections(&mut self) -> Vec<Section> {
        let [sx, sy, _] = self.section_dims();
        let dirty: Vec<i32> = (0..self.dirty.len() as i32)
            .filter(|&i| self.dirty[i as usize])
            .collect();
        self.dirty.fill(false);
        let grid = DrawGrid::full(self);
        dirty
            .into_iter()
            .map(|i| grid.mesh_section([i % sx, i / sx % sy, i / (sx * sy)]))
            .collect()
    }
}

#[inline]
fn index(dims: [i32; 3], c: [i32; 3]) -> usize {
    ((c[2] * dims[1] + c[1]) * dims[0] + c[0]) as usize
}

/// Eighteen bits of a row starting at `x`, which may be -1.
fn bits18(row: &[u64], x: i32) -> u32 {
    let word = |i: i32| row.get(i as usize).copied().unwrap_or(0) as u128;
    let bits = if x < 0 {
        word(0) << 1
    } else {
        (word(x / 64) | word(x / 64 + 1) << 64) >> (x % 64)
    };
    bits as u32 & 0x3ffff
}
