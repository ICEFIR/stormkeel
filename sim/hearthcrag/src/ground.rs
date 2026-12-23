//! The ground: fixed blocks, kept by section, so that ships may be any distance apart.
//!
//! A search for contacts needs its target in one dense grid. So every ship carries a [`Piece`]: a copy of
//! the sections around it. The layers that a search skips empty space with are kept ready in each section,
//! so that a piece is only copied and can be cut within the tick that needs it.

use std::collections::HashMap;
use std::hash::{BuildHasherDefault, Hash, Hasher};
use std::ops::Range;

use glam::{DMat3, DVec3};

use crate::contact::Rigid;
use crate::digest::{Digest, Digested, digested};
use crate::grid::{BRICK, BitGrid, Shape};
use crate::hull::{Refused, SECTION};
use crate::world::FAR;

/// What is in a cell of the ground.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Ground {
    Empty,
    /// Breaks under enough force.
    Soft,
    /// Never breaks.
    Hard,
}

/// Why a ship does not move, see [`Terrain::unknown`].
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Waits {
    /// Something within its reach is not known yet.
    Unknown,
    /// It has never moved in any world, and this cell of the ground is inside it.
    Inside([i32; 3]),
}

/// One bit for each of the 16 x 16 x 16 cells of a section: bit `y << 8 | z << 4 | x`.
pub type Bits = [u64; 64];

/// What a host sends of a section.
#[derive(Clone, Debug, PartialEq)]
pub enum Cells {
    /// The same everywhere.
    All(Ground),
    /// Which cells hold a block. All of them can break.
    Soft(Box<Bits>),
}

/// Bits that are often all the same.
#[derive(Clone, Debug, PartialEq, Eq)]
enum Layer {
    None,
    All,
    Some(Box<Bits>),
}

impl Layer {
    /// Takes memory only if the bits were all the same before and are not now.
    fn set(&mut self, bits: &Bits) {
        if *bits == [0; 64] {
            *self = Self::None;
        } else if *bits == [u64::MAX; 64] {
            *self = Self::All;
        } else if let Self::Some(old) = self {
            **old = *bits;
        } else {
            *self = Self::Some(Box::new(*bits));
        }
    }

    fn bits(&self) -> &Bits {
        match self {
            Self::None => &[0; 64],
            Self::All => &[u64::MAX; 64],
            Self::Some(bits) => bits,
        }
    }
}

/// The 16 cells along x of a section at `y` and `z`.
#[inline]
fn row(bits: &Bits, y: usize, z: usize) -> u64 {
    bits[y * 4 + z / 4] >> (z % 4 * 16) & 0xffff
}

fn bit([x, y, z]: [i32; 3]) -> (usize, u64) {
    let i = y << 8 | z << 4 | x;
    (i as usize >> 6, 1 << (i & 63))
}

#[derive(Clone)]
struct Section {
    /// Whether the host has said what is here. If not, only `near` can hold something.
    sent: bool,
    solid: Layer,
    hard: Layer,
    /// Every cell within one step of a solid one, those of other sections included.
    near: Layer,
    /// `near` in boxes of four cells: bit `(y / 4) << 4 | (z / 4) << 2 | x / 4`.
    coarse: u64,
}

impl Section {
    const NOTHING: Self = Self {
        sent: false,
        solid: Layer::None,
        hard: Layer::None,
        near: Layer::None,
        coarse: 0,
    };

    /// Its share of [`Terrain::hash`].
    fn mark(&self, at: [i32; 3], sky: bool) -> u64 {
        // Where nothing has to be sent, an empty section is none.
        if !self.sent || sky && self.solid == Layer::None {
            return 0;
        }
        let mut d = Digest::default();
        (at, 1u8).digest(&mut d);
        self.solid.bits().iter().for_each(|w| w.digest(&mut d));
        if self.hard != Layer::None {
            self.hard.bits().iter().for_each(|w| w.digest(&mut d));
        }
        d.0
    }
}

/// What a section is of which nothing was sent.
#[derive(Clone, Debug, PartialEq)]
enum Unsent {
    Empty,
    /// Nobody knows, between these heights in sections. Beyond them there is nothing.
    Unknown(Range<i32>),
}

/// Place of a section, as a key. Hosts choose their own places, so nobody can gain by finding bad ones, and
/// the map is never gone through in its own order.
#[derive(Clone, Copy, PartialEq, Eq)]
struct Key([i32; 3]);

impl Hash for Key {
    fn hash<H: Hasher>(&self, state: &mut H) {
        let [x, y, z] = self.0.map(|v| v as u32 as u64);
        state.write_u64(x << 32 | z);
        state.write_u64(y);
    }
}

#[derive(Clone, Default)]
pub(crate) struct Quick(u64);

impl Hasher for Quick {
    fn write(&mut self, _: &[u8]) {
        unreachable!("keys are whole numbers");
    }

    fn write_u64(&mut self, v: u64) {
        let h = (self.0 ^ v).wrapping_mul(0x9e37_79b9_7f4a_7c15);
        self.0 = h ^ h >> 32;
    }

    fn finish(&self) -> u64 {
        self.0
    }
}

/// Most entries that lists for changes of the ground keep room for. That is enough for all sections that
/// 9,000 others border on.
pub(crate) const KEPT: usize = 1 << 18;

/// Sections whose layers have to be derived again, because of what changed.
#[derive(Default)]
pub struct Changed(Vec<[i32; 3]>);

impl Digested for Unsent {
    fn digest(&self, d: &mut Digest) {
        match self {
            Self::Empty => 0u8.digest(d),
            Self::Unknown(height) => (1u8, height.start, height.end).digest(d),
        }
    }
}

/// Fixed blocks.
#[derive(Clone)]
pub struct Terrain {
    sections: HashMap<Key, Section, BuildHasherDefault<Quick>>,
    unsent: Unsent,
    /// Force in newtons that crushes one block.
    strength: f64,
    /// The sum of what all sections hold, so that it does not matter in which order they came.
    hash: u64,
}

digested!(Terrain { hash, strength, unsent } skip {
    sections: "`hash` follows them",
});

/// Most cells in a copy of the ground, so that each has a number of 32 bits, with one to spare for the sign.
///
/// The box around a turned ship has sides that add up to at most √3 times those of the ship, whatever the
/// turn. To each comes on both sides how far the fastest ship looks ahead, what is spare, and the rest of a
/// section and a brick at the end: less than 175. Of all boxes whose sides add up to that, the cube is the
/// largest.
pub const MOST_CELLS: f64 = 2147483648.0;
const _: () = {
    let side = (1.7321 * crate::hull::MAX_SIDES as f64 + 6.0 * 175.0) / 3.0;
    assert!(side * side * side < MOST_CELLS);
    assert!(crate::world::FARTHEST_LOOK + SECTION as f64 + (BRICK as f64) < 175.0);
};

/// Farthest section a ship can come near, along each axis.
const FARTHEST: i32 = FAR as i32 / SECTION + 64;

impl Changed {
    pub fn clear(&mut self) {
        self.0.clear();
        self.0.shrink_to(KEPT);
    }

    /// Which sections see a difference between two states of one: itself, and those it borders on with a
    /// cell that differs.
    fn note(&mut self, at: [i32; 3], old: &Bits, new: &Bits) {
        // The cells that differ, as seen along x: all of them, and those of the first and last y and z.
        let mut rows = [[0u64; 3]; 3];
        for y in 0..16 {
            let words: [u64; 4] = std::array::from_fn(|k| old[y * 4 + k] ^ new[y * 4 + k]);
            let all = words.iter().fold(0, |m, w| m | w);
            let all = all | all >> 32;
            let of = [words[0], all | all >> 16, words[3] >> 48].map(|w| w & 0xffff);
            for (dy, here) in [y == 0, true, y == 15].into_iter().enumerate() {
                if here {
                    (0..3).for_each(|dz| rows[dz][dy] |= of[dz]);
                }
            }
        }
        let sides: [bool; 27] =
            std::array::from_fn(|j| rows[j / 9][j / 3 % 3] & [1, 0xffff, 1 << 15][j % 3] != 0);
        for (j, _) in sides.iter().enumerate().filter(|s| *s.1) {
            let j = j as i32;
            let to = [at[0] + j % 3 - 1, at[1] + j / 3 % 3 - 1, at[2] + j / 9 - 1];
            self.0.push(to);
        }
    }
}

impl Terrain {
    /// Ground of which every section has to be sent before a ship can move there, but for those outside of
    /// `height`, in sections along y, where there is nothing.
    pub fn unknown(height: Range<i32>, strength: f64) -> Result<Self, Refused> {
        Self::with(Unsent::Unknown(height), strength)
    }

    /// Ground from blocks whose cell zero lies at `origin`. Around them there is nothing.
    pub fn new(solid: &BitGrid, origin: [i32; 3], strength: f64) -> Result<Self, Refused> {
        let mut new = Self::with(Unsent::Empty, strength)?;
        let end = |a: usize| origin[a] as i64 + solid.dims[a] as i64;
        let far = FARTHEST as i64 * SECTION as i64;
        if (0..3).any(|a| (origin[a] as i64) < -far || end(a) > far) {
            return Err(Refused::TooLarge);
        }
        let first = origin.map(|v| v.div_euclid(SECTION));
        let last = [0, 1, 2].map(|a| (end(a) as i32 - 1).div_euclid(SECTION));
        let mut changed = Changed::default();
        for at in boxed(first, last) {
            let mut bits = [0; 64];
            for y in 0..SECTION {
                for z in 0..SECTION {
                    let c = [0, y, z];
                    let from = [0, 1, 2].map(|a| at[a] * SECTION + c[a] - origin[a]);
                    let (word, _) = bit(c);
                    bits[word] |= solid.sixteen(from) << (z % 4 * 16);
                }
            }
            if bits != [0; 64] {
                new.put(at, &bits, None, &mut changed);
            }
        }
        new.make_ready(&mut changed);
        Ok(new)
    }

    fn with(unsent: Unsent, strength: f64) -> Result<Self, Refused> {
        if strength.is_nan() || strength <= 0.0 {
            return Err(Refused::BadMaterial(0));
        }
        Ok(Self {
            sections: HashMap::default(),
            unsent,
            strength,
            hash: 0,
        })
    }

    fn section(&self, at: [i32; 3]) -> &Section {
        self.sections.get(&Key(at)).unwrap_or(&Section::NOTHING)
    }

    /// Whether it is known what a section holds.
    pub fn knows(&self, at: [i32; 3]) -> bool {
        match &self.unsent {
            Unsent::Empty => true,
            Unsent::Unknown(height) => !height.contains(&at[1]) || self.section(at).sent,
        }
    }

    /// Whether ships may have to wait for ground.
    pub(crate) fn has_gaps(&self) -> bool {
        self.unsent != Unsent::Empty
    }

    /// Whether the host may say what a section holds.
    pub fn takes(&self, at: [i32; 3]) -> bool {
        let high = match &self.unsent {
            Unsent::Empty => true,
            Unsent::Unknown(height) => height.contains(&at[1]),
        };
        high && at.iter().all(|v| (-FARTHEST..=FARTHEST).contains(v))
    }

    /// What a world cell holds. Where nothing was sent there is nothing.
    pub fn get(&self, cell: [i32; 3]) -> Ground {
        let section = self.section(cell.map(|v| v.div_euclid(SECTION)));
        let (word, mask) = bit(cell.map(|v| v.rem_euclid(SECTION)));
        if section.solid.bits()[word] & mask == 0 {
            Ground::Empty
        } else if section.hard.bits()[word] & mask == 0 {
            Ground::Soft
        } else {
            Ground::Hard
        }
    }

    /// Newtons that crush the block in a world cell.
    pub(crate) fn strength_at(&self, cell: [i32; 3]) -> f64 {
        match self.get(cell) {
            Ground::Hard => f64::INFINITY,
            _ => self.strength,
        }
    }

    /// Sets what a section holds, but for the layers that [`Terrain::make_ready`] derives.
    fn put(&mut self, at: [i32; 3], solid: &Bits, hard: Option<&Bits>, changed: &mut Changed) {
        let sky = self.unsent == Unsent::Empty;
        let section = self.sections.entry(Key(at)).or_insert(Section::NOTHING);
        let before = section.mark(at, sky);
        changed.note(at, section.solid.bits(), solid);
        section.sent = true;
        section.solid.set(solid);
        section.hard.set(hard.unwrap_or(&[0; 64]));
        let after = section.mark(at, sky);
        self.hash = self.hash.wrapping_sub(before).wrapping_add(after);
    }

    /// Takes what a host sends of a section that can hold something, see [`Terrain::takes`]. Tells whether
    /// some block came or went.
    pub(crate) fn send(&mut self, at: [i32; 3], cells: &Cells, changed: &mut Changed) -> bool {
        let (none, all) = (&[0; 64], &[u64::MAX; 64]);
        let (solid, hard) = match cells {
            Cells::All(Ground::Empty) => (none, None),
            Cells::All(Ground::Soft) => (all, None),
            Cells::All(Ground::Hard) => (all, Some(all)),
            Cells::Soft(bits) => (&**bits, None),
        };
        let different = self.section(at).solid.bits() != solid;
        self.put(at, solid, hard, changed);
        different
    }

    /// Makes a section unknown again. Tells whether it had a block.
    pub(crate) fn forget(&mut self, at: [i32; 3], changed: &mut Changed) -> bool {
        let sky = self.unsent == Unsent::Empty;
        let Some(section) = self.sections.get_mut(&Key(at)) else {
            return false;
        };
        self.hash = self.hash.wrapping_sub(section.mark(at, sky));
        changed.note(at, section.solid.bits(), &[0; 64]);
        // Not only what is there changes, but also that it is known.
        changed.0.push(at);
        let had = section.solid != Layer::None;
        (section.sent, section.solid, section.hard) = (false, Layer::None, Layer::None);
        had
    }

    /// Changes cells of one section, given within it and once each. Of those that are something else now,
    /// tells `differs` where they are and whether they were empty. A section nobody knows stays unknown: when
    /// it is sent, the change will be in it.
    pub(crate) fn set(
        &mut self,
        at: [i32; 3],
        cells: impl Iterator<Item = ([i32; 3], Ground)>,
        changed: &mut Changed,
        mut differs: impl FnMut([i32; 3], bool),
    ) {
        if !self.knows(at) {
            return;
        }
        let section = self.section(at);
        let (mut solid, mut hard) = (*section.solid.bits(), *section.hard.bits());
        let mut any = false;
        for (c, to) in cells {
            let (word, mask) = bit(c);
            let now = (to != Ground::Empty, to == Ground::Hard);
            let was = (solid[word] & mask != 0, hard[word] & mask != 0);
            if now == was {
                continue;
            }
            any = true;
            differs(c, !was.0);
            for (bits, on) in [(&mut solid, now.0), (&mut hard, now.1)] {
                bits[word] = bits[word] & !mask | if on { mask } else { 0 };
            }
        }
        if any {
            self.put(at, &solid, Some(&hard), changed);
        }
    }

    /// Derives the layers of all sections that changed or have a neighbour that did. Leaves them in
    /// `changed`, once each and by rising x, y and z.
    pub(crate) fn make_ready(&mut self, changed: &mut Changed) {
        changed.0.sort_unstable();
        changed.0.dedup();
        for &at in &changed.0 {
            let (near, coarse) = self.reach(at);
            let empty = coarse == 0;
            let section = match self.sections.get_mut(&Key(at)) {
                Some(section) => section,
                None if empty => continue,
                None => self.sections.entry(Key(at)).or_insert(Section::NOTHING),
            };
            section.near.set(&near);
            section.coarse = coarse;
            if empty && (!section.sent || self.unsent == Unsent::Empty) {
                self.sections.remove(&Key(at));
            }
        }
    }

    /// The cells of a section within one step of a solid one, and the same in boxes of four.
    fn reach(&self, at: [i32; 3]) -> (Bits, u64) {
        if self.section(at).solid == Layer::All {
            return ([u64::MAX; 64], u64::MAX);
        }
        let around: [&Layer; 27] = std::array::from_fn(|i| {
            let i = i as i32;
            &self
                .section([at[0] + i % 3 - 1, at[1] + i / 3 % 3 - 1, at[2] + i / 9 - 1])
                .solid
        });
        if around.iter().all(|&l| *l == Layer::None) {
            return ([0; 64], 0);
        }
        let around = around.map(Layer::bits);
        // A word holds four rows along x, one for each z. Along x first, with one more plane on either side
        // along y and one more word along z.
        const FIRST: u64 = 0x0001_0001_0001_0001;
        const LAST: u64 = FIRST << 15;
        let mut wide = [[0u64; 6]; 18];
        for (y, plane) in wide.iter_mut().enumerate() {
            let (dy, sy) = (y.div_ceil(16), (y + 15) % 16);
            for (z, out) in plane.iter_mut().enumerate() {
                let (dz, sz) = (z.div_ceil(4), (z + 3) % 4);
                let [low, here, high] =
                    [0, 1, 2].map(|dx| around[dz * 9 + dy * 3 + dx][sy * 4 + sz]);
                let up = (here & !LAST) << 1 | (low & LAST) >> 15;
                let down = (here & !FIRST) >> 1 | (high & FIRST) << 15;
                *out = here | up | down;
            }
        }
        // Then along z, by one row.
        let flat = wide.map(|plane| {
            [1, 2, 3, 4].map(|z| {
                let (here, before, after) = (plane[z], plane[z - 1], plane[z + 1]);
                here | here << 16 | before >> 48 | here >> 16 | after << 48
            })
        });
        let (mut near, mut coarse) = ([0; 64], 0);
        for y in (0..16).step_by(4) {
            for z in 0..4 {
                let mut any = 0;
                for y in y..y + 4 {
                    let bits = flat[y][z] | flat[y + 1][z] | flat[y + 2][z];
                    near[y * 4 + z] = bits;
                    any |= bits;
                }
                let any = any | any >> 32;
                let any = any | any >> 16;
                let any = any | any >> 1;
                let any = (any | any >> 2) & 0x1111;
                let four = (any | any >> 3 | any >> 6 | any >> 9) & 15;
                coarse |= four << ((y + z) * 4);
            }
        }
        (near, coarse)
    }

    /// A box around all blocks: its first cell and the one past its last, to whole sections.
    pub fn bounds(&self) -> Option<[[i32; 3]; 2]> {
        let filled = self.sections.iter().filter(|s| s.1.solid != Layer::None);
        let around = |b: Option<[[i32; 3]; 2]>, at: [i32; 3]| {
            let [lo, hi] = b.unwrap_or([at, at]);
            Some([0, 1].map(|i| [0, 1, 2].map(|a| [lo[a].min(at[a]), hi[a].max(at[a])][i])))
        };
        let ends = filled.map(|(k, _)| k.0).fold(None, around)?;
        Some([
            ends[0].map(|v| v * SECTION),
            ends[1].map(|v| (v + 1) * SECTION),
        ])
    }

    pub fn bytes(&self) -> usize {
        let layer = |l: &Layer| matches!(l, Layer::Some(_)) as usize * size_of::<Bits>();
        let one = |s: &Section| layer(&s.solid) + layer(&s.hard) + layer(&s.near);
        let own = self.sections.len() * size_of::<(Key, Section)>();
        own + self.sections.values().map(one).sum::<usize>()
    }
}

/// All sections of a box, its last ones included, by rising x, then y, then z.
fn boxed(lo: [i32; 3], hi: [i32; 3]) -> impl Iterator<Item = [i32; 3]> {
    let line = move |x| (lo[1]..=hi[1]).flat_map(move |y| (lo[2]..=hi[2]).map(move |z| [x, y, z]));
    (lo[0]..=hi[0]).flat_map(line)
}

/// Some sections in a box: the first one, and how many there are along each axis.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
struct Extent {
    first: [i32; 3],
    size: [i32; 3],
}

digested!(Extent { first, size });

impl Extent {
    fn holds(&self, [lo, hi]: [[i32; 3]; 2]) -> bool {
        (0..3).all(|a| lo[a] >= self.first[a] && hi[a] < self.first[a] + self.size[a])
    }

    /// Cells of a grid with these sections and an empty brick around them.
    fn dims(&self) -> [i32; 3] {
        self.size.map(|n| n * SECTION + 2 * BRICK)
    }

    /// The world cell at which that grid begins.
    fn corner(&self) -> [i32; 3] {
        self.first.map(|v| v * SECTION - BRICK)
    }

    fn frame(&self) -> Rigid {
        Rigid {
            rot: DMat3::IDENTITY,
            shift: DVec3::from_array(self.corner().map(f64::from)),
        }
    }

    fn to_world(self, c: [i32; 3]) -> [i32; 3] {
        let corner = self.corner();
        [0, 1, 2].map(|a| corner[a] + c[a])
    }

    /// The place of a world cell in the grid, if it lies in one of the sections.
    fn place(&self, cell: [i32; 3]) -> Option<[i32; 3]> {
        let at = cell.map(|v| v.div_euclid(SECTION));
        let corner = self.corner();
        self.holds([at, at])
            .then(|| [0, 1, 2].map(|a| cell[a] - corner[a]))
    }
}

/// A copy of the ground around a ship.
#[derive(Clone)]
pub struct Piece {
    extent: Extent,
    /// Solid cells and what is near them, with an empty brick around. The ground is only ever a target, so
    /// it has no surface.
    pub(crate) shape: Shape,
    /// There is no ground in it, so the grid takes no memory yet.
    hollow: bool,
    /// Every section in it is known. If not, that has to be looked at again.
    whole: bool,
    /// The last cell that was found inside the ship, and how the ship lay then. Whatever changes the copy or
    /// the ship's blocks drops it, so it is always what a fresh look would find. Even the same ground in a
    /// copy that begins elsewhere may give another answer, by a rounding.
    inside: Option<(Rigid, [i32; 3])>,
}

digested!(Piece { extent } skip {
    shape: "follows from the terrain",
    hollow: "only saves memory",
    whole: "only shortens a look",
    inside: "what a fresh look would find",
});

impl Default for Piece {
    fn default() -> Self {
        Self {
            extent: Extent::default(),
            shape: Shape::target([0; 3]),
            hollow: true,
            whole: false,
            inside: None,
        }
    }
}

/// The sections that a box in the world lies in: the first and the last.
fn sections_of(lo: DVec3, hi: DVec3) -> [[i32; 3]; 2] {
    // Nothing gets further than this, and it keeps the sums below in range.
    let most = (FARTHEST * SECTION) as f64;
    [lo, hi].map(|p| {
        p.to_array()
            .map(|v| (v.clamp(-most, most) / SECTION as f64).floor() as i32)
    })
}

impl Piece {
    pub(crate) fn covers(&self, lo: DVec3, hi: DVec3) -> bool {
        self.extent.holds(sections_of(lo, hi))
    }

    /// Whether everything in it was known when it was made and still is.
    pub(crate) fn is_whole(&self) -> bool {
        self.whole
    }

    /// Whether everything in a box is known.
    pub(crate) fn is_known(&self, terrain: &Terrain, lo: DVec3, hi: DVec3) -> bool {
        let [first, last] = sections_of(lo, hi);
        self.whole && self.extent.holds([first, last])
            || boxed(first, last).all(|at| terrain.knows(at))
    }

    /// Copies the ground of a box and of the sections it reaches into.
    pub(crate) fn cut(&mut self, terrain: &Terrain, lo: DVec3, hi: DVec3) {
        let [first, last] = sections_of(lo, hi);
        self.extent = Extent {
            first,
            size: [0, 1, 2].map(|a| last[a] - first[a] + 1),
        };
        self.shape.clear_target([0; 3]);
        (self.hollow, self.whole, self.inside) = (true, true, None);
        for at in boxed(first, last) {
            // The grid is empty already, and most of a box is air.
            let section = terrain.section(at);
            if section.near != Layer::None {
                self.copy(at, section);
            }
            self.whole &= terrain.knows(at);
        }
    }

    /// Follows changes of the terrain, given all sections that look different now.
    pub(crate) fn follow(&mut self, terrain: &Terrain, changed: &Changed) {
        // They come by rising x.
        let changed = &changed.0;
        let from = changed.partition_point(|c| c[0] < self.extent.first[0]);
        let end = self.extent.first[0] + self.extent.size[0];
        for &at in changed[from..].iter().take_while(|c| c[0] < end) {
            if self.extent.holds([at, at]) {
                self.copy(at, terrain.section(at));
                self.whole &= terrain.knows(at);
            }
        }
    }

    fn copy(&mut self, at: [i32; 3], section: &Section) {
        self.inside = None;
        if self.hollow {
            if section.near == Layer::None {
                return;
            }
            self.shape.clear_target(self.extent.dims());
            self.hollow = false;
        }
        let c = [0, 1, 2].map(|a| (at[a] - self.extent.first[a]) * SECTION + BRICK);
        for (grid, layer) in [
            (&mut self.shape.solid, &section.solid),
            (&mut self.shape.near, &section.near),
        ] {
            let bits = layer.bits();
            for z in 0..SECTION {
                for y in 0..SECTION {
                    let row = row(bits, y as usize, z as usize);
                    grid.put([c[0], c[1] + y, c[2] + z], 16, row);
                }
            }
        }
        let c = c.map(|v| v / 4);
        for i in 0..16 {
            let bits = section.coarse >> (i * 4) & 15;
            let at = [c[0], c[1] + i / 4, c[2] + i % 4];
            self.shape.coarse.put(at, 4, bits);
        }
    }

    pub(crate) fn frame(&self) -> Rigid {
        self.extent.frame()
    }

    pub(crate) fn to_world(&self, c: [i32; 3]) -> [i32; 3] {
        self.extent.to_world(c)
    }

    /// Empties a cell of the world, if it is in here and solid.
    pub(crate) fn dig(&mut self, cell: [i32; 3]) {
        if let Some(c) = self.extent.place(cell)
            && self.shape.solid.get(c)
        {
            self.shape.dig(c);
            self.inside = None;
        }
    }

    /// To be called whenever the ship's blocks change. No sum over them would do instead: it can stay the
    /// same when a block goes.
    pub(crate) fn forget_inside(&mut self) {
        self.inside = None;
    }

    /// The cell of this ground that is inside a ship that lies like this, by `look`, or as it was found
    /// before.
    pub(crate) fn inside(
        &mut self,
        ship: Rigid,
        look: impl Fn(&Self) -> Option<[i32; 3]>,
    ) -> Option<[i32; 3]> {
        if let Some((was, cell)) = self.inside
            && was == ship
        {
            debug_assert_eq!(look(self), Some(cell), "remembered something else");
            return Some(cell);
        }
        let cell = look(self);
        self.inside = cell.map(|cell| (ship, cell));
        cell
    }
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;
    use crate::contact::cell_in;

    fn dice(seed: u64) -> impl FnMut(i32) -> i32 {
        let mut state = seed;
        move |n| {
            state = state.wrapping_add(0x9e37_79b9_7f4a_7c15);
            let x = (state ^ state >> 30).wrapping_mul(0xbf58_476d_1ce4_e5b9);
            ((x ^ x >> 27) % n as u64) as i32
        }
    }

    /// A copy of the ground is what one would derive from all its cells, but for its rim, where it ends.
    pub fn check(piece: &Piece, terrain: &Terrain, when: &str) {
        let dims = piece.extent.dims();
        let mut solid = BitGrid::new(dims);
        for i in 0..dims.iter().product::<i32>() {
            let c = cell_in(dims, i as u32);
            let inside = piece.extent.place(piece.to_world(c)).is_some();
            let full = terrain.get(piece.to_world(c)) != Ground::Empty;
            solid.set(c, full);
            assert_eq!(piece.shape.solid.get(c), inside && full, "{when}: {c:?}");
        }
        // With the true surroundings in the rim, everything inside has to agree.
        let (near, coarse) = (solid.dilated(), solid.dilated().coarse());
        for i in 0..dims.iter().product::<i32>() {
            let c = cell_in(dims, i as u32);
            if piece.extent.place(piece.to_world(c)).is_some() {
                assert_eq!(piece.shape.near.get(c), near.get(c), "{when}: near {c:?}");
                let q = c.map(|v| v / 4);
                assert_eq!(piece.shape.coarse.get(q), coarse.get(q), "{when}: {q:?}");
            }
        }
    }

    fn rough(roll: &mut impl FnMut(i32) -> i32) -> Cells {
        let kinds = [Ground::Empty, Ground::Soft, Ground::Hard];
        match roll(6) {
            k @ 0..3 => Cells::All(kinds[k as usize]),
            3 => {
                // A single cell, often at a side, an edge or a corner.
                let mut bits = [0; 64];
                let c = [(); 3].map(|_| [0, 15, roll(16)][roll(3) as usize]);
                let (word, mask) = bit(c);
                bits[word] = mask;
                Cells::Soft(Box::new(bits))
            }
            _ => {
                let (every, mut bits) = (1 + roll(9), [0; 64]);
                bits.iter_mut()
                    .for_each(|w| (0..64).for_each(|i| *w |= ((roll(every) == 0) as u64) << i));
                Cells::Soft(Box::new(bits))
            }
        }
    }

    /// Sections and changes come in any order, and copies are made at any moment: in the end everybody has
    /// the same ground, and every copy is what it would be if it were made then.
    #[test]
    fn the_order_of_arrival_does_not_matter() {
        for seed in 0..40 {
            let mut roll = dice(seed);
            let open = seed % 4 == 0;
            let new = || match open {
                true => Terrain::with(Unsent::Empty, 1.0).unwrap(),
                false => Terrain::unknown(-1..2, 1.0).unwrap(),
            };
            let places: Vec<_> = boxed([-2, -1, -2], [1, 1, 1]).collect();
            let sent: Vec<_> = places.iter().map(|&at| (at, rough(&mut roll))).collect();
            // Changes come after their section, those of one cell in their order.
            let edits: Vec<_> = (0..300)
                .map(|_| {
                    let cell = [roll(64) - 32, roll(48) - 16, roll(64) - 32];
                    (
                        cell,
                        [Ground::Empty, Ground::Soft, Ground::Hard][roll(3) as usize],
                    )
                })
                .collect();
            let mut worlds = Vec::new();
            for turn in 0..3 {
                let mut order: Vec<usize> = (0..sent.len()).collect();
                (1..order.len()).for_each(|i| order.swap(i, roll(i as i32 + 1) as usize));
                let mut terrain = new();
                let mut pieces = Vec::new();
                let mut changed = Changed::default();
                let copy = |terrain: &Terrain, roll: &mut dyn FnMut(i32) -> i32| {
                    let mut piece = Piece::default();
                    let lo = DVec3::new(-20.0, -10.0, -30.0) + roll(16) as f64;
                    piece.cut(terrain, lo, lo + 5.0 + roll(30) as f64);
                    piece
                };
                for some in order.chunks(1 + roll(7) as usize) {
                    changed.clear();
                    for &i in some {
                        if roll(4) == 0 {
                            // Something else was there first, or it is sent twice.
                            terrain.send(sent[i].0, &rough(&mut roll), &mut changed);
                        }
                        if roll(6) == 0 {
                            terrain.forget(sent[i].0, &mut changed);
                        }
                        terrain.send(sent[i].0, &sent[i].1, &mut changed);
                    }
                    terrain.make_ready(&mut changed);
                    let follow = |p: &mut Piece| p.follow(&terrain, &changed);
                    pieces.iter_mut().for_each(follow);
                    pieces.push(copy(&terrain, &mut roll));
                }
                for some in edits.chunks(1 + roll(60) as usize) {
                    changed.clear();
                    for &(cell, to) in some {
                        let within = cell.map(|v| v.rem_euclid(SECTION));
                        let at = cell.map(|v| v.div_euclid(SECTION));
                        terrain.set(at, [(within, to)].into_iter(), &mut changed, |_, _| {});
                    }
                    terrain.make_ready(&mut changed);
                    let follow = |p: &mut Piece| p.follow(&terrain, &changed);
                    pieces.iter_mut().for_each(follow);
                }
                pieces.push(copy(&terrain, &mut roll));
                for (i, piece) in pieces.iter().enumerate().step_by(5) {
                    check(
                        piece,
                        &terrain,
                        &format!("seed {seed}, order {turn}, copy {i}"),
                    );
                }
                worlds.push(terrain);
            }
            for other in &worlds[1..] {
                assert_eq!(worlds[0].hash, other.hash, "seed {seed}");
                for cell in boxed([-34, -18, -34], [33, 33, 33]).step_by(3) {
                    assert_eq!(worlds[0].get(cell), other.get(cell), "{cell:?}");
                }
            }
        }
    }

    /// What is taken back leaves nothing behind, and a change where nothing was sent is left out.
    #[test]
    fn nothing_is_left_of_what_is_forgotten() {
        let mut roll = dice(3);
        let mut terrain = Terrain::unknown(0..4, 1.0).unwrap();
        let clean = terrain.hash;
        let mut changed = Changed::default();
        let places: Vec<_> = boxed([0; 3], [2; 3]).collect();
        for &at in &places {
            terrain.send(at, &rough(&mut roll), &mut changed);
        }
        terrain.make_ready(&mut changed);
        assert!(terrain.hash != clean && places.iter().all(|&at| terrain.knows(at)));
        changed.clear();
        places
            .iter()
            .for_each(|&at| _ = terrain.forget(at, &mut changed));
        terrain.make_ready(&mut changed);
        assert!(terrain.sections.is_empty() && terrain.hash == clean);
        assert!(!terrain.knows([1, 1, 1]) && terrain.knows([1, 4, 1]) && terrain.knows([1, -1, 1]));
        let hard = [([0; 3], Ground::Hard)].into_iter();
        terrain.set([1, 1, 1], hard, &mut changed, |_, _| {
            panic!("nobody knows it")
        });
        assert!(terrain.sections.is_empty() && !terrain.takes([0, 4, 0]));
    }
}
