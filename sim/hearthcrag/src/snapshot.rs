//! Copying a ship's blocks out of a live world without stalling a tick.
//!
//! The host copies a few sections per tick while players and machines go on changing blocks. It reports
//! every change as it happens. A change in a section already copied is written into the copy; one in a
//! section still to come needs nothing, because the copy will see it. So the finished copy equals the
//! live blocks at that moment, although no two sections were read at the same time. Changes made while
//! a worker then builds the hull wait in a short list and are applied when the ship is handed over.

use crate::hull::{Block, Hull, Palette, Refused, SECTION};

/// Cells of one section, x fastest, then y, then z.
pub type Cells = [u8; (SECTION * SECTION * SECTION) as usize];

pub struct Snapshot {
    /// Lowest section, and the number of sections along each axis.
    first: [i32; 3],
    size: [i32; 3],
    /// The part of the box that belongs to the ship, in host cells.
    bounds: [[i32; 3]; 2],
    /// Sections copied so far, one after the other.
    copied: Vec<Cells>,
    /// Changes after the copy was handed to a worker.
    late: Vec<Block>,
    handed_over: bool,
}

/// A finished copy, ready to be built on any thread.
pub struct Copied {
    first: [i32; 3],
    size: [i32; 3],
    bounds: [[i32; 3]; 2],
    sections: Vec<Cells>,
}

impl Snapshot {
    /// Starts a copy of the host cells `bounds[0]..bounds[1]`.
    pub fn new(bounds: [[i32; 3]; 2]) -> Result<Self, Refused> {
        Hull::check_box(bounds)?;
        let first = bounds[0].map(|v| v.div_euclid(SECTION));
        let end = bounds[1].map(|v| (v - 1).div_euclid(SECTION) + 1);
        Ok(Self {
            first,
            size: [0, 1, 2].map(|a| end[a] - first[a]),
            bounds,
            copied: Vec::new(),
            late: Vec::new(),
            handed_over: false,
        })
    }

    pub fn sections(&self) -> usize {
        self.size.iter().product::<i32>() as usize
    }

    /// Copies up to `count` more sections. `read` fills one, given its section coordinate. Returns
    /// whether the copy is complete.
    pub fn copy(&mut self, count: usize, mut read: impl FnMut([i32; 3], &mut Cells)) -> bool {
        let end = self.sections().min(self.copied.len().saturating_add(count));
        while self.copied.len() < end {
            let i = self.copied.len() as i32;
            let [x, y, _] = self.size;
            let at = [i % x, i / x % y, i / (x * y)];
            self.copied.push([0; size_of::<Cells>()]);
            let cells = self.copied.last_mut().unwrap();
            read([0, 1, 2].map(|a| self.first[a] + at[a]), cells);
        }
        end == self.sections()
    }

    /// Tells the snapshot that a block of the live world changed; material 0 means it is gone.
    pub fn changed(&mut self, block: Block) {
        if (0..3).any(|a| block.at[a] < self.bounds[0][a] || block.at[a] >= self.bounds[1][a]) {
            return;
        }
        if self.handed_over {
            self.late.push(block);
            return;
        }
        let (section, cell) = locate(self.first, self.size, block.at);
        if let Some(cells) = self.copied.get_mut(section) {
            cells[cell] = block.material;
        }
    }

    /// Hands the complete copy to a worker. From here on changes are kept for [`Snapshot::catch_up`].
    /// Returns nothing before the copy is complete or when it is gone already.
    pub fn finish(&mut self) -> Option<Copied> {
        if self.handed_over || self.copied.len() < self.sections() {
            return None;
        }
        self.handed_over = true;
        Some(Copied {
            first: self.first,
            size: self.size,
            bounds: self.bounds,
            sections: std::mem::take(&mut self.copied),
        })
    }

    /// Applies the changes that came in while the hull was being built, on the tick that takes it over.
    /// The hull that comes back equals the live blocks, and passed the same checks as one built from
    /// them, with one exception: blocks that no longer hang together are fine, and part on the first
    /// tick in the world.
    pub fn catch_up(self, mut hull: Hull) -> Result<Hull, Refused> {
        for block in self.late {
            hull.set_block(block)?;
        }
        if hull.blocks == 0 {
            return Err(Refused::Empty);
        }
        Ok(hull)
    }
}

/// Section index and cell index of a host cell.
fn locate(first: [i32; 3], size: [i32; 3], at: [i32; 3]) -> (usize, usize) {
    let s = [0, 1, 2].map(|a| at[a].div_euclid(SECTION) - first[a]);
    let c = at.map(|v| v.rem_euclid(SECTION));
    let index = |v: [i32; 3], x: i32, y: i32| ((v[2] * y + v[1]) * x + v[0]) as usize;
    (index(s, size[0], size[1]), index(c, SECTION, SECTION))
}

impl Copied {
    /// Builds the hull. Touches no world state, so it can run on any thread.
    pub fn build(&self, palette: Palette) -> Result<Hull, Refused> {
        let mut hull = Hull::try_empty(self.bounds, palette)?;
        let [x, y, _] = self.size;
        for (i, cells) in self.sections.iter().enumerate() {
            let i = i as i32;
            let section = [i % x, i / x % y, i / (x * y)];
            let base = [0, 1, 2].map(|a| (self.first[a] + section[a]) * SECTION);
            for (j, &material) in cells.iter().enumerate().filter(|(_, m)| **m != 0) {
                let j = j as i32;
                let cell = [j % SECTION, j / SECTION % SECTION, j / (SECTION * SECTION)];
                let at = [0, 1, 2].map(|a| base[a] + cell[a]);
                if (0..3).all(|a| at[a] >= self.bounds[0][a] && at[a] < self.bounds[1][a]) {
                    hull.fill(hull.to_hull(at), material);
                }
            }
        }
        hull.finish()
    }
}
