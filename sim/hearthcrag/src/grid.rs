//! One bit per block, packed in 64-block words along x.

use crate::digest::digested;
use crate::label::Run;

/// Side of a collision brick in blocks. Bricks are the coarse level that contact search prunes with.
pub const BRICK: i32 = 8;

/// Dense occupancy bits. Cells outside the grid read as empty.
#[derive(Clone)]
pub struct BitGrid {
    pub dims: [i32; 3],
    /// Words per x row, including one spare so reads that straddle a word never run off the row.
    stride: usize,
    words: Vec<u64>,
}

digested!(BitGrid { dims, words } skip { stride: "follows from dims" });

impl BitGrid {
    pub fn new(dims: [i32; 3]) -> Self {
        let dims = dims.map(|d| d.max(0));
        let stride = dims[0] as usize / 64 + 2;
        let words = vec![0; stride * dims[1] as usize * dims[2] as usize];
        Self {
            dims,
            stride,
            words,
        }
    }

    #[inline]
    fn row_start(&self, y: i32, z: i32) -> usize {
        (z as usize * self.dims[1] as usize + y as usize) * self.stride
    }

    #[inline]
    pub fn row(&self, y: i32, z: i32) -> &[u64] {
        let start = self.row_start(y, z);
        &self.words[start..start + self.stride]
    }

    #[inline]
    pub fn contains(&self, c: [i32; 3]) -> bool {
        (0..3).all(|a| c[a] >= 0 && c[a] < self.dims[a])
    }

    #[inline]
    pub fn get(&self, c: [i32; 3]) -> bool {
        self.contains(c) && self.row(c[1], c[2])[c[0] as usize >> 6] >> (c[0] & 63) & 1 != 0
    }

    /// Cells outside the grid stay empty.
    #[inline]
    pub fn set(&mut self, c: [i32; 3], on: bool) {
        if !self.contains(c) {
            return;
        }
        let i = self.row_start(c[1], c[2]) + (c[0] as usize >> 6);
        let bit = 1u64 << (c[0] & 63);
        if on {
            self.words[i] |= bit
        } else {
            self.words[i] &= !bit
        }
    }

    /// Calls `see` with the first and the end cell of every row that has any, and its y and z.
    pub fn each_row_ends(&self, mut see: impl FnMut([i32; 2], i32, i32)) {
        for z in 0..self.dims[2] {
            for y in 0..self.dims[1] {
                let row = self.row(y, z);
                let Some(first) = row.iter().position(|&w| w != 0) else {
                    continue;
                };
                let last = row.iter().rposition(|&w| w != 0).unwrap();
                let start = first as i32 * 64 + row[first].trailing_zeros() as i32;
                let end = last as i32 * 64 + 64 - row[last].leading_zeros() as i32;
                see([start, end], y, z);
            }
        }
    }

    /// Makes all cells empty and changes the size, in the memory there is.
    fn reset(&mut self, dims: [i32; 3]) {
        let mut words = std::mem::take(&mut self.words);
        words.clear();
        *self = Self::new([0; 3]);
        (self.dims, self.stride) = (dims, dims[0] as usize / 64 + 2);
        words.resize(self.stride * dims[1] as usize * dims[2] as usize, 0);
        self.words = words;
    }

    /// Sets `n` cells of a row from `x` on to the lowest of `bits`.
    #[inline]
    pub(crate) fn put(&mut self, [x, y, z]: [i32; 3], n: i32, bits: u64) {
        let (i, shift) = (self.row_start(y, z) + (x as usize >> 6), x & 63);
        let mask = u64::MAX >> (64 - n);
        self.words[i] = self.words[i] & !(mask << shift) | bits << shift;
        if shift + n > 64 {
            let done = 64 - shift;
            self.words[i + 1] = self.words[i + 1] & !(mask >> done) | bits >> done;
        }
    }

    /// Sixteen cells of a row from `x` on. They may lie outside, where there is nothing.
    pub(crate) fn sixteen(&self, [x, y, z]: [i32; 3]) -> u64 {
        let on = |i: i32| (self.get([x + i, y, z]) as u64) << i;
        let inside = |v: i32, a: usize| v >= 0 && v < self.dims[a];
        if !inside(y, 1) || !inside(z, 2) {
            0
        } else if inside(x, 0) && inside(x + 15, 0) {
            self.bits(x, y, z) & 0xffff
        } else {
            (0..16).map(on).sum()
        }
    }

    /// Clears the cells of a run.
    pub fn clear_run(&mut self, run: &Run) {
        let start = self.row_start(run.y, run.z);
        let mut x = run.x0;
        while x < run.x1 {
            let end = ((x | 63) + 1).min(run.x1);
            let bits = u64::MAX >> (64 - (end - x)) << (x & 63);
            self.words[start + (x as usize >> 6)] &= !bits;
            x = end;
        }
    }

    /// Moves the set bits of `x0..x1` in one row of `from` into row `(y, z)` here, starting at `x`.
    pub fn move_run(&mut self, [x, y, z]: [i32; 3], from: &mut BitGrid, run: &Run) {
        let (dst, src) = (self.row_start(y, z), from.row_start(run.y, run.z));
        let mut done = 0;
        while done < run.x1 - run.x0 {
            let (s, d) = (run.x0 + done, x + done);
            let n = (run.x1 - s).min(64 - (s & 63)).min(64 - (d & 63));
            let mask = (u64::MAX >> (64 - n)) << (s & 63);
            let word = &mut from.words[src + (s >> 6) as usize];
            let bits = (*word & mask) >> (s & 63);
            *word &= !mask;
            self.words[dst + (d >> 6) as usize] |= bits << (d & 63);
            done += n;
        }
    }

    /// The 27 cells around `c` as bits `(dz+1)*9 + (dy+1)*3 + (dx+1)`; `c` must be one cell inside the border.
    #[inline]
    pub fn around(&self, c: [i32; 3]) -> u32 {
        let (x, word) = ((c[0] - 1) & 63, (c[0] - 1) as usize >> 6);
        let mut out = 0;
        for dz in 0..3 {
            for dy in 0..3 {
                let i = self.row_start(c[1] + dy - 1, c[2] + dz - 1) + word;
                let bits = (self.words[i] >> x) | (self.words[i + 1] << 1 << (63 - x));
                out |= ((bits & 7) as u32) << (dz * 9 + dy * 3);
            }
        }
        out
    }

    /// The 64 cells of a row from `x` on, which has to lie in the grid, as the row does. Those beyond its end
    /// are empty.
    #[inline]
    pub(crate) fn bits(&self, x: i32, y: i32, z: i32) -> u64 {
        let (row, w) = (self.row(y, z), x as usize >> 6);
        let next = row.get(w + 1).map_or(0, |n| n << 1 << (63 - (x & 63)));
        row[w] >> (x & 63) | next
    }

    /// Eight bits of a brick row; `x` must be a multiple of eight.
    #[inline]
    pub fn byte(&self, x: i32, y: i32, z: i32) -> u8 {
        (self.words[self.row_start(y, z) + (x as usize >> 6)] >> (x & 63)) as u8
    }

    /// Blocks that touch at least one empty face neighbour. The outermost layer of cells must be empty.
    pub fn surface(&self) -> BitGrid {
        let mut out = BitGrid::new(self.dims);
        for z in 1..self.dims[2] - 1 {
            for y in 1..self.dims[1] - 1 {
                let here = self.row(y, z);
                let sides = [
                    self.row(y - 1, z),
                    self.row(y + 1, z),
                    self.row(y, z - 1),
                    self.row(y, z + 1),
                ];
                let start = self.row_start(y, z);
                for w in 0..self.stride {
                    let bits = here[w];
                    if bits == 0 {
                        continue;
                    }
                    let below = bits << 1 | if w > 0 { here[w - 1] >> 63 } else { 0 };
                    let above = bits >> 1
                        | if w + 1 < self.stride {
                            here[w + 1] << 63
                        } else {
                            0
                        };
                    let buried = sides.iter().fold(below & above, |m, s| m & s[w]);
                    out.words[start + w] = bits & !buried;
                }
            }
        }
        out
    }

    /// Every cell within one step of a set cell, diagonals included.
    pub fn dilated(&self) -> BitGrid {
        let mut out = self.clone();
        for start in (0..out.words.len()).step_by(self.stride) {
            let row = &mut out.words[start..start + self.stride];
            let mut carry = 0;
            for w in 0..row.len() {
                let bits = self.words[start + w];
                let next = self.words[start..start + self.stride]
                    .get(w + 1)
                    .map_or(0, |n| n << 63);
                row[w] = bits | bits << 1 | carry | bits >> 1 | next;
                carry = bits >> 63;
            }
        }
        for step in [self.stride, self.stride * self.dims[1] as usize] {
            let line = out.words.clone();
            let n = line.len();
            for (to, from) in out.words[step..].iter_mut().zip(&line[..n - step]) {
                *to |= from;
            }
            for (to, from) in out.words[..n - step].iter_mut().zip(&line[step..]) {
                *to |= from;
            }
        }
        out
    }

    /// The empty cells, for labelling air instead of blocks.
    pub fn inverted(&self) -> BitGrid {
        let mut out = BitGrid::new(self.dims);
        for z in 0..self.dims[2] {
            for y in 0..self.dims[1] {
                let start = self.row_start(y, z);
                for w in 0..self.stride {
                    let valid = match self.dims[0] - w as i32 * 64 {
                        n if n <= 0 => 0,
                        n if n >= 64 => u64::MAX,
                        n => (1 << n) - 1,
                    };
                    out.words[start + w] = !self.words[start + w] & valid;
                }
            }
        }
        out
    }

    /// One bit per 4x4x4 block of cells: set when any of them is.
    pub fn coarse(&self) -> BitGrid {
        let mut out = BitGrid::new(self.dims.map(|d| (d + 3) / 4));
        for z in 0..self.dims[2] {
            for y in 0..self.dims[1] {
                let start = out.row_start(y / 4, z / 4);
                for (w, &bits) in self.row(y, z).iter().enumerate() {
                    if bits == 0 {
                        continue;
                    }
                    out.words[start + w / 4] |= squeezed(bits) << (w % 4 * 16);
                }
            }
        }
        out
    }

    /// Whether any cell of the box `lo..=hi` is set. The box may reach outside the grid.
    #[inline]
    pub fn any_in(&self, lo: [i32; 3], hi: [i32; 3]) -> bool {
        let lo = lo.map(|v| v.max(0));
        let hi = [0, 1, 2].map(|a| hi[a].min(self.dims[a] - 1));
        let width = hi[0] - lo[0];
        if width < 0 {
            return false;
        }
        // Boxes wider than a word are only asked about by huge steps; answering yes is always safe.
        if width > 62 {
            return true;
        }
        let (word, shift) = (lo[0] as usize >> 6, lo[0] & 63);
        let mask = (1u64 << (width + 1)) - 1;
        for z in lo[2]..=hi[2] {
            for y in lo[1]..=hi[1] {
                let i = self.row_start(y, z) + word;
                let bits = (self.words[i] >> shift) | (self.words[i + 1] << 1 << (63 - shift));
                if bits & mask != 0 {
                    return true;
                }
            }
        }
        false
    }

    pub fn count(&self) -> u64 {
        self.words.iter().map(|w| w.count_ones() as u64).sum()
    }

    pub fn words(&self) -> &[u64] {
        &self.words
    }

    pub fn bytes(&self) -> usize {
        self.words.len() * 8
    }
}

/// One bit for every four of a word: set when any of them is.
#[inline]
fn squeezed(bits: u64) -> u64 {
    let pairs = bits | bits >> 1;
    let nibbles = (pairs | pairs >> 2) & 0x1111_1111_1111_1111;
    // Squeeze every fourth bit together.
    let b = (nibbles | nibbles >> 3) & 0x0303_0303_0303_0303;
    let b = (b | b >> 6) & 0x000f_000f_000f_000f;
    let b = (b | b >> 12) & 0x0000_00ff_0000_00ff;
    (b | b >> 24) & 0xffff
}

/// Occupancy prepared for contact: solid bits, surface bits and surface blocks per brick.
#[derive(Clone)]
pub struct Shape {
    pub solid: BitGrid,
    pub surface: BitGrid,
    /// Every cell within one step of a solid one.
    pub near: BitGrid,
    /// `near` in cells of four blocks, for discarding whole groups of blocks at once.
    pub coarse: BitGrid,
    pub brick_dims: [i32; 3],
    pub brick_count: Vec<u16>,
}

digested!(Shape { solid, near } skip {
    surface: "follows from solid",
    coarse: "follows from near",
    brick_dims: "follows from solid",
    brick_count: "follows from surface",
});

impl Shape {
    pub fn new(solid: BitGrid) -> Self {
        let surface = solid.surface();
        let mut shape = Self::with_surface(solid, surface);
        shape.finish();
        shape
    }

    /// Wraps two grids; call [`Shape::finish`] once the bits are final.
    pub fn with_surface(solid: BitGrid, surface: BitGrid) -> Self {
        let brick_dims = solid.dims.map(|d| (d + BRICK - 1) / BRICK);
        let brick_count = vec![0; brick_dims.iter().product::<i32>() as usize];
        Self {
            near: BitGrid::new([0; 3]),
            coarse: BitGrid::new([0; 3]),
            solid,
            surface,
            brick_dims,
            brick_count,
        }
    }

    /// Something that is only ever a target: without a surface, and with nothing in it yet.
    pub(crate) fn target(dims: [i32; 3]) -> Self {
        let mut new = Self::with_surface(BitGrid::new([0; 3]), BitGrid::new([0; 3]));
        new.clear_target(dims);
        new
    }

    /// Empties it and changes its size, in the memory there is.
    pub(crate) fn clear_target(&mut self, dims: [i32; 3]) {
        self.solid.reset(dims);
        self.near.reset(dims);
        self.coarse.reset(dims.map(|d| (d + 3) / 4));
    }

    /// Derives everything that follows from the solid and surface bits.
    pub fn finish(&mut self) {
        self.near = self.solid.dilated();
        self.coarse = self.near.coarse();
        self.count_bricks();
    }

    pub fn count_bricks(&mut self) {
        self.brick_count.fill(0);
        for z in 0..self.solid.dims[2] {
            for y in 0..self.solid.dims[1] {
                let base =
                    ((z / BRICK * self.brick_dims[1] + y / BRICK) * self.brick_dims[0]) as usize;
                for (w, &bits) in self.surface.row(y, z).iter().enumerate() {
                    for b in 0..8 {
                        let n = (bits >> (b * 8) & 0xff).count_ones();
                        if n > 0 {
                            self.brick_count[base + w * 8 + b] += n as u16;
                        }
                    }
                }
            }
        }
    }

    #[inline]
    pub fn brick_index(&self, b: [i32; 3]) -> usize {
        ((b[2] * self.brick_dims[1] + b[1]) * self.brick_dims[0] + b[0]) as usize
    }

    pub fn brick_at(&self, i: u32) -> [i32; 3] {
        let (i, [x, y, _]) = (i as i32, self.brick_dims);
        [i % x, i / x % y, i / (x * y)]
    }

    fn set_surface(&mut self, c: [i32; 3], on: bool) -> Change {
        if self.surface.get(c) == on {
            return Change::default();
        }
        self.surface.set(c, on);
        let i = self.brick_index(c.map(|v| v / BRICK));
        if on {
            self.brick_count[i] += 1;
        } else {
            self.brick_count[i] -= 1;
        }
        Change {
            surface: if on { 1 } else { -1 },
            new_brick: on && self.brick_count[i] == 1,
        }
    }

    /// Empties a solid cell and lays its neighbours bare.
    pub fn remove(&mut self, c: [i32; 3]) -> Change {
        self.solid.set(c, false);
        let mut change = self.set_surface(c, false);
        for n in face_neighbours(c) {
            if self.solid.get(n) {
                change += self.set_surface(n, true);
            }
        }
        self.leave(c);
        change
    }

    /// Follows in `near` and `coarse` that a cell is empty now.
    fn leave(&mut self, c: [i32; 3]) {
        let mut emptied = false;
        for i in 0..27 {
            let n = [c[0] + i % 3 - 1, c[1] + i / 3 % 3 - 1, c[2] + i / 9 - 1];
            if self.solid.around(n) == 0 {
                self.near.set(n, false);
                emptied = true;
            }
        }
        if emptied {
            let (lo, hi) = (c.map(|v| (v - 1) / 4), c.map(|v| (v + 1) / 4));
            for i in 0..8 {
                let at = [0, 1, 2].map(|a| if i >> a & 1 == 0 { lo[a] } else { hi[a] });
                let from = at.map(|v| v * 4);
                if !self.near.any_in(from, from.map(|v| v + 3)) {
                    self.coarse.set(at, false);
                }
            }
        }
    }

    /// Empties a solid cell of a target.
    pub(crate) fn dig(&mut self, c: [i32; 3]) {
        self.solid.set(c, false);
        self.leave(c);
    }

    /// Fills an empty cell that is at least two cells inside the border.
    pub fn add(&mut self, c: [i32; 3]) -> Change {
        self.solid.set(c, true);
        for i in 0..27 {
            let n = [c[0] + i % 3 - 1, c[1] + i / 3 % 3 - 1, c[2] + i / 9 - 1];
            self.near.set(n, true);
            self.coarse.set(n.map(|v| v / 4), true);
        }
        let mut change = Change::default();
        for n in face_neighbours(c).into_iter().chain([c]) {
            if self.solid.get(n) {
                let open = face_neighbours(n).iter().any(|&m| !self.solid.get(m));
                change += self.set_surface(n, open);
            }
        }
        change
    }

    pub fn bytes(&self) -> usize {
        self.solid.bytes()
            + self.surface.bytes()
            + self.near.bytes()
            + self.coarse.bytes()
            + self.brick_count.len() * 2
    }
}

/// What one edit did to the surface.
#[derive(Clone, Copy, Default)]
pub struct Change {
    /// Surface blocks gained or lost.
    pub surface: i64,
    /// A brick without surface blocks got its first one, so lists of bricks are out of date.
    pub new_brick: bool,
}

impl std::ops::AddAssign for Change {
    fn add_assign(&mut self, other: Self) {
        self.surface += other.surface;
        self.new_brick |= other.new_brick;
    }
}

pub fn face_neighbours(c: [i32; 3]) -> [[i32; 3]; 6] {
    let [x, y, z] = c;
    [
        [x - 1, y, z],
        [x + 1, y, z],
        [x, y - 1, z],
        [x, y + 1, z],
        [x, y, z - 1],
        [x, y, z + 1],
    ]
}
