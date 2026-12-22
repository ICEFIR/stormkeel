//! A ship's blocks: occupancy, materials, mass, damage and splitting.

use std::sync::Arc;

use crate::digest::digested;
use crate::grid::{BRICK, BitGrid, Shape, face_neighbours};
use crate::label::{Labels, MOST_LOST, Run, label, still_joined};
use crate::mass::MassSums;

/// Side of a draw section in blocks.
pub const SECTION: i32 = 16;
/// Pieces of this many blocks always live on as ships. Of smaller ones only so many per break do, the
/// largest first; whatever else came loose turns to debris.
pub const BIG_PART: u64 = 4096;
pub const MAX_PARTS: usize = 2;
/// Smallest piece that stays the ship because the helm is on it. A smaller one could not live on.
pub const MIN_HELM_PART: u64 = 64;

/// Properties by material id. Id 0 is air.
pub struct Materials {
    pub kg: [u32; 256],
    /// Force in newtons that crushes one block.
    pub strength: [f64; 256],
    /// What names the material for good, for instance a hash of the block's name. It marks which blocks a
    /// [`crate::record::Record`] belongs to.
    pub key: [u64; 256],
}

digested!(Materials { kg, strength, key });

pub type Palette = Arc<Materials>;

/// A block in host coordinates.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Block {
    pub at: [i32; 3],
    pub material: u8,
}

/// Blocks in *hull space*: cell `i` spans `i..i + 1`, with at least one empty brick around the blocks.
/// Host coordinates are hull cells plus `origin`, and stay valid through damage and splits.
#[derive(Clone)]
pub struct Hull {
    pub(crate) shape: Shape,
    pub(crate) origin: [i32; 3],
    pub(crate) material: Vec<u8>,
    pub(crate) mass: MassSums,
    pub(crate) blocks: u64,
    pub(crate) surface_blocks: u64,
    /// Extent of the blocks.
    pub(crate) bounds: [[i32; 3]; 2],
    /// A block at its edge is gone, so the extent may have shrunk.
    frayed: bool,
    /// Draw sections whose faces may have changed since the host last took them.
    pub(crate) dirty: Vec<bool>,
    /// See [`Hull::in_pieces`].
    pub(crate) loose: bool,
    /// It was looked at and is in pieces, and nothing has changed since.
    parted: bool,
    /// Blocks came or went, and nobody has looked yet whether they still hang together.
    unsettled: bool,
    /// Whether `lost` tells all cells that were lost since the hull was last known to be in one piece. What
    /// was added since hung together with the rest when it came. Kept from the first doubt on.
    traced: bool,
    lost: Vec<[i32; 3]>,
    palette: Palette,
    /// Materials that may enter this hull. Every way in asks here.
    allowed: [bool; 256],
    /// A block of a material that may not was offered while the hull was being built.
    refused: Option<u8>,
}

digested!(Hull { shape, origin, material, mass, bounds, frayed, loose, parted, unsettled, palette } skip {
    blocks: "follows from material",
    surface_blocks: "follows from shape",
    dirty: "only tells the host what to draw",
    traced: "the world hashes it, see `Hull::trace`",
    lost: "the world hashes it, see `Hull::trace`",
    allowed: "follows from palette and size",
    refused: "always empty in a finished hull",
});

/// Whether the blocks of a ship hang together.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(u32)]
pub enum Doubt {
    None = 0,
    /// Only a search through the whole ship can tell.
    Open = 1,
    /// They do not.
    Parted = 2,
}

/// Why a list of blocks cannot become a ship.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Refused {
    /// No block, or only air.
    Empty,
    /// The sides of the box around the blocks add up to more than [`MAX_SIDES`].
    TooLarge,
    /// Some block weighs nothing or too much for a ship of this size (200 t in the largest, far more in
    /// any other), or its strength is not a positive number.
    BadMaterial(u8),
    /// The cell is not in the box the hull was built for.
    Outside,
    /// The call has more entries than [`crate::world::MAX_CHANGES`]. The first one beyond is named.
    TooMany,
    /// A load with a weight or a place that cannot be, see [`crate::body::ShipMut::set_load`]. The cell that
    /// should carry it is named.
    BadLoad,
}

/// Most that the three sides of a hull may add up to, in blocks, after each is rounded up to whole bricks. A
/// ship may lie across all axes, and then a box around it is far larger than the ship. With this limit the
/// ground around it always fits into [`crate::ground::MOST_CELLS`].
pub const MAX_SIDES: i64 = 1280;

/// The mark of one block in [`Hull::fingerprint`], by the stable key of its material and its cell in host
/// coordinates. The fingerprint of a ship is the sum of the marks of its blocks, modulo 2^64, so a host can
/// keep the same sum: add a block's mark when it comes, subtract it when it goes.
///
/// All numbers are 64 bits wide and wrap; `x`, `y` and `z` are taken as 32-bit two's complement. Starting
/// from `h = 0`, for each `v` of `key`, `x | y << 32` and `z` in this order:
///
/// ```text
/// h = h + 0x9e3779b97f4a7c15 + v
/// h = (h ^ (h >> 30)) * 0xbf58476d1ce4e5b9
/// h = (h ^ (h >> 27)) * 0x94d049bb133111eb
/// h = h ^ (h >> 31)
/// ```
///
/// Two ships may have the same sum by chance, about once in 2^64. It is a check against mistakes, not
/// against someone who looks for such a pair. Stored ships depend on it. If it changes,
/// [`crate::record::VERSION`] has to change too.
pub fn block_mark(key: u64, at: [i32; 3]) -> u64 {
    let [x, y, z] = at.map(|v| v as u32 as u64);
    [key, x | y << 32, z].into_iter().fold(0u64, |h, v| {
        let h = h.wrapping_add(0x9e37_79b9_7f4a_7c15).wrapping_add(v);
        let h = (h ^ h >> 30).wrapping_mul(0xbf58_476d_1ce4_e5b9);
        let h = (h ^ h >> 27).wrapping_mul(0x94d0_49bb_1331_11eb);
        h ^ h >> 31
    })
}

/// Memory for [`Hull::set_blocks`]: the cells that are new, which of them hold on, and where to go on from.
#[derive(Default)]
pub(crate) struct Added {
    cells: Vec<[i32; 3]>,
    held: Vec<bool>,
    next: Vec<usize>,
}

/// What a batch of broken blocks did to a hull.
#[derive(Default)]
pub struct Damage {
    /// Blocks actually removed by the batch; cells that were already empty are ignored.
    pub removed: Vec<Block>,
    /// Sections large enough to live on as ships, the largest first.
    pub severed: Vec<Hull>,
    /// All blocks of smaller fragments, by z, then y, then x.
    pub debris: Vec<Block>,
}

impl Hull {
    /// Builds a hull from host blocks. Touches no world state, so it can run on any thread.
    /// If a cell is listed twice, the first entry counts. Blocks in several pieces are fine: the ship
    /// parts in its first step.
    pub fn build(blocks: &[Block], palette: Palette) -> Result<Self, Refused> {
        let mut bounds = [[i32::MAX; 3], [i32::MIN; 3]];
        for b in blocks.iter().filter(|b| b.material != 0) {
            for a in 0..3 {
                bounds[0][a] = bounds[0][a].min(b.at[a]);
                bounds[1][a] = bounds[1][a].max(b.at[a].saturating_add(1));
            }
        }
        Self::build_in(bounds, blocks, palette)
    }

    /// The same in a box with room for blocks to come, see [`Hull::room`].
    pub fn build_in(
        room: [[i32; 3]; 2],
        blocks: &[Block],
        palette: Palette,
    ) -> Result<Self, Refused> {
        let mut hull = Self::try_empty(room, palette)?;
        for b in blocks.iter().filter(|b| b.material != 0) {
            let c = hull.to_hull(b.at);
            if !hull.is_inside(c) {
                return Err(Refused::Outside);
            }
            hull.fill(c, b.material);
        }
        hull.finish()
    }

    /// The box in which blocks can be set, in host cells: from the first cell to past the last. It is the
    /// box the hull was built for, made larger to whole bricks. A hull built again in it is the same.
    pub fn room(&self) -> [[i32; 3]; 2] {
        let dims = self.shape.solid.dims;
        [
            self.origin.map(|v| v + BRICK),
            [0, 1, 2].map(|a| self.origin[a] + dims[a] - BRICK),
        ]
    }

    pub(crate) fn is_inside(&self, c: [i32; 3]) -> bool {
        (0..3).all(|a| c[a] >= BRICK && c[a] < self.shape.solid.dims[a] - BRICK)
    }

    /// Checks a box before any memory is taken for it.
    pub(crate) fn check_box(bounds: [[i32; 3]; 2]) -> Result<(), Refused> {
        let side = |a: usize| bounds[1][a] as i64 - bounds[0][a] as i64;
        let sides = [side(0), side(1), side(2)];
        if sides.iter().any(|&s| s <= 0) {
            return Err(Refused::Empty);
        }
        // Boxes grow to whole bricks. A box that has grown must pass again.
        let sides = sides.map(|s| (s + BRICK as i64 - 1) / BRICK as i64 * BRICK as i64);
        let ends = [0, 1, 2].map(|a| bounds[0][a] as i64 + sides[a]);
        // Room for the empty rim must exist in host coordinates too.
        let rim = 4 * BRICK as i64;
        let near_end = |v: i64| v.abs() > i32::MAX as i64 - rim;
        if sides.iter().sum::<i64>() > MAX_SIDES
            || ends.into_iter().any(near_end)
            || bounds[0].into_iter().any(|v| near_end(v as i64))
        {
            return Err(Refused::TooLarge);
        }
        Ok(())
    }

    pub(crate) fn try_empty(bounds: [[i32; 3]; 2], palette: Palette) -> Result<Self, Refused> {
        Self::check_box(bounds)?;
        Ok(Self::empty(bounds, palette))
    }

    /// Puts a block into an empty cell while the hull is being built.
    #[inline]
    pub(crate) fn fill(&mut self, c: [i32; 3], material: u8) {
        let i = self.cell(c);
        if !self.allowed[material as usize] {
            self.refused = self.refused.or(Some(material));
        } else if self.material[i] == 0 {
            self.material[i] = material;
            self.shape.solid.set(c, true);
            self.mass.add(c, self.weigh(c, material));
            self.blocks += 1;
        }
    }

    /// Checks the filled hull and derives the rest.
    pub(crate) fn finish(mut self) -> Result<Self, Refused> {
        if let Some(m) = self.refused {
            return Err(Refused::BadMaterial(m));
        }
        if self.blocks == 0 {
            return Err(Refused::Empty);
        }
        self.loose = label(&self.shape.solid).sizes.len() > 1;
        self.frayed = true;
        self.tighten();
        self.shape = Shape::new(self.shape.solid);
        self.surface_blocks = self.shape.surface.count();
        Ok(self)
    }

    /// An empty hull with room for host cells `bounds[0]..bounds[1]`.
    fn empty(bounds: [[i32; 3]; 2], palette: Palette) -> Self {
        let origin = bounds[0].map(|v| v - BRICK);
        let size = |a: usize| (bounds[1][a] - origin[a] + 2 * BRICK - 1) / BRICK * BRICK;
        let dims = [size(0), size(1), size(2)];
        let grid = BitGrid::new(dims);
        let sections = dims.map(|d| (d + SECTION - 1) / SECTION);
        // The mass sums are 64-bit integers; a hull full of the heaviest material must fit.
        let far = *dims.iter().max().unwrap() as i64;
        let most = i64::MAX / (dims.iter().map(|&d| d as i64).product::<i64>() * far * far);
        let allowed = std::array::from_fn(|m| {
            let kg = palette.kg[m] as i64;
            m != 0 && kg > 0 && kg <= most && palette.strength[m] > 0.0
        });
        Self {
            shape: Shape::with_surface(grid.clone(), grid),
            origin,
            material: vec![0; dims.iter().map(|&d| d as usize).product()],
            mass: MassSums::default(),
            blocks: 0,
            surface_blocks: 0,
            bounds: bounds.map(|b| [b[0] - origin[0], b[1] - origin[1], b[2] - origin[2]]),
            dirty: vec![true; sections.iter().product::<i32>() as usize],
            frayed: false,
            loose: false,
            parted: false,
            unsettled: false,
            traced: false,
            lost: Vec::new(),
            palette,
            allowed,
            refused: None,
        }
    }

    pub fn shape(&self) -> &Shape {
        &self.shape
    }

    pub fn origin(&self) -> [i32; 3] {
        self.origin
    }

    /// Material of every cell, see [`Hull::cell`].
    pub fn material(&self) -> &[u8] {
        &self.material
    }

    pub fn mass(&self) -> MassSums {
        self.mass
    }

    /// Whether the blocks may not all hang together. After a step only a ship that waits for ids for its
    /// parts is like that.
    pub fn in_pieces(&self) -> bool {
        self.loose
    }

    pub fn blocks(&self) -> u64 {
        self.blocks
    }

    pub fn surface_blocks(&self) -> u64 {
        self.surface_blocks
    }

    pub fn bounds(&self) -> [[i32; 3]; 2] {
        self.bounds
    }

    /// A number that names the blocks: equal for equal blocks in equal places, whatever they weigh.
    pub fn fingerprint(&self) -> u64 {
        self.mass.marks
    }

    /// Weight of a block and its mark in the fingerprint.
    #[inline]
    fn weigh(&self, c: [i32; 3], material: u8) -> (i64, u64) {
        let mark = block_mark(self.palette.key[material as usize], self.to_host(c));
        (self.palette.kg[material as usize] as i64, mark)
    }

    /// Which cells of a section of 16 blocks a side are solid. The section is counted in host
    /// coordinates; cell `x, y, z` in it is bit `y << 8 | z << 4 | x`.
    pub fn section(&self, section: [i32; 3]) -> [u64; 64] {
        let mut out = [0; 64];
        let base = section.map(|v| v.saturating_mul(SECTION));
        for i in 0..256 {
            let (y, z) = (i >> 4, i & 15);
            let host = [0, y, z];
            let c = self.to_hull([0, 1, 2].map(|a| base[a].saturating_add(host[a])));
            // Nothing is this far out, and the row ends in range.
            if c[0] > -SECTION && c[0] < self.shape.solid.dims[0] {
                out[i as usize >> 2] |= self.shape.solid.sixteen(c) << (z % 4 * 16);
            }
        }
        out
    }

    pub fn to_hull(&self, host: [i32; 3]) -> [i32; 3] {
        // Saturating, so that a cell far outside stays outside.
        [0, 1, 2].map(|a| host[a].saturating_sub(self.origin[a]))
    }

    pub fn to_host(&self, c: [i32; 3]) -> [i32; 3] {
        [
            c[0] + self.origin[0],
            c[1] + self.origin[1],
            c[2] + self.origin[2],
        ]
    }

    #[inline]
    pub fn cell(&self, c: [i32; 3]) -> usize {
        let [nx, ny, _] = self.shape.solid.dims;
        ((c[2] * ny + c[1]) * nx + c[0]) as usize
    }

    pub fn has_block(&self, host: [i32; 3]) -> bool {
        self.shape.solid.get(self.to_hull(host))
    }

    pub fn section_dims(&self) -> [i32; 3] {
        self.shape.solid.dims.map(|d| (d + SECTION - 1) / SECTION)
    }

    /// Every block in host coordinates, in scan order.
    pub fn block_list(&self) -> Vec<Block> {
        let labels = label(&self.shape.solid);
        let cells = labels
            .runs
            .iter()
            .flat_map(|r| (r.x0..r.x1).map(move |x| [x, r.y, r.z]));
        cells
            .map(|c| Block {
                at: self.to_host(c),
                material: self.material[self.cell(c)],
            })
            .collect()
    }

    /// Mass counted from scratch, to check the incremental sums against.
    pub fn recount(&self) -> MassSums {
        let mut sums = MassSums::default();
        for b in self.block_list() {
            let c = self.to_hull(b.at);
            sums.add(c, self.weigh(c, b.material));
        }
        sums
    }

    /// Removes host cells, then separates whatever no longer hangs together. The largest part stays here,
    /// up to [`MAX_PARTS`] more of at least `min_part` blocks become hulls, and the rest is debris.
    pub fn break_blocks(&mut self, host_cells: &[[i32; 3]], min_part: u64) -> Damage {
        let mut damage = Damage::default();
        for &host in host_cells {
            damage.removed.extend(self.crush(self.to_hull(host)).0);
        }
        self.separate(min_part, None, &mut damage);
        damage
    }

    /// Removes one cell in hull space without checking for loose parts. Also tells whether a brick of
    /// the hull got its first surface block.
    pub fn crush(&mut self, c: [i32; 3]) -> (Option<Block>, bool) {
        if !self.shape.solid.get(c) {
            return (None, false);
        }
        // Removing a block cannot split the ship while its neighbours still join up around it.
        // Only when that local proof fails does the whole ship have to be labelled.
        // From then on the lost cells are remembered, so that a wider look can still prove it.
        if !self.loose {
            self.loose = !neighbours_stay_joined(self.shape.solid.around(c));
            self.traced = self.loose;
            self.lost.clear();
        }
        (self.parted, self.unsettled) = (false, true);
        if self.traced {
            self.lost.push(c);
            self.traced = self.lost.len() <= MOST_LOST;
        }
        let block = Block {
            at: self.to_host(c),
            material: self.material[self.cell(c)],
        };
        (Some(block), self.remove(c))
    }

    fn remove(&mut self, c: [i32; 3]) -> bool {
        let i = self.cell(c);
        self.mass.remove(c, self.weigh(c, self.material[i]));
        self.material[i] = 0;
        self.blocks -= 1;
        let change = self.shape.remove(c);
        self.surface_blocks = self.surface_blocks.wrapping_add_signed(change.surface);
        self.mark_around(c);
        let [lo, hi] = self.bounds;
        self.frayed |= (0..3).any(|a| c[a] == lo[a] || c[a] == hi[a] - 1);
        change.new_brick
    }

    /// Moves the bounds in to where the outermost blocks are.
    pub(crate) fn tighten(&mut self) {
        if !std::mem::take(&mut self.frayed) || self.blocks == 0 {
            return;
        }
        for a in 0..3 {
            for side in 0..2 {
                loop {
                    let [mut lo, mut hi] = self.bounds;
                    // The outermost layer on this side.
                    if side == 0 {
                        hi[a] = lo[a] + 1;
                    } else {
                        lo[a] = hi[a] - 1;
                    }
                    // The grid answers exactly for up to 63 blocks along x.
                    let last = hi.map(|v| v - 1);
                    let part = |x: i32| {
                        let end = [last[0].min(x + 62), last[1], last[2]];
                        self.shape.solid.any_in([x, lo[1], lo[2]], end)
                    };
                    if (lo[0]..hi[0]).step_by(63).any(part) {
                        break;
                    }
                    self.bounds[side][a] += 1 - 2 * side as i32;
                }
            }
        }
    }

    /// Whether [`Hull::set_block`] would take a block.
    pub(crate) fn check_block(&self, block: Block) -> Result<(), Refused> {
        let c = self.to_hull(block.at);
        if !self.is_inside(c) {
            return Err(Refused::Outside);
        }
        if block.material != 0 && !self.allowed[block.material as usize] {
            return Err(Refused::BadMaterial(block.material));
        }
        Ok(())
    }

    /// Sets one block, or clears it with material 0. Late edits to a ship under construction use this.
    /// The hull may be empty or in pieces afterwards. A refused block changes nothing.
    pub(crate) fn set_block(&mut self, block: Block) -> Result<(), Refused> {
        self.check_block(block)?;
        let c = self.to_hull(block.at);
        let i = self.cell(c);
        if block.material != 0 && self.material[i] != 0 {
            // Another material in the same place changes nothing about what holds together.
            self.mass.remove(c, self.weigh(c, self.material[i]));
            self.mass.add(c, self.weigh(c, block.material));
            self.material[i] = block.material;
            self.mark_around(c);
            self.unsettled = true;
            return Ok(());
        }
        self.crush(c);
        if block.material != 0 && !self.add(c, block.material) {
            (self.loose, self.traced) = (true, false);
        }
        Ok(())
    }

    /// Puts a block into an empty cell. Tells whether it touches one that is there.
    fn add(&mut self, c: [i32; 3], material: u8) -> bool {
        let i = self.cell(c);
        self.material[i] = material;
        self.mass.add(c, self.weigh(c, material));
        self.blocks += 1;
        let change = self.shape.add(c);
        self.surface_blocks = self.surface_blocks.wrapping_add_signed(change.surface);
        self.mark_around(c);
        for a in 0..3 {
            self.bounds[0][a] = self.bounds[0][a].min(c[a]);
            self.bounds[1][a] = self.bounds[1][a].max(c[a] + 1);
        }
        (self.parted, self.unsettled) = (false, true);
        let holds = |n: [i32; 3]| self.shape.solid.get(n);
        face_neighbours(c).into_iter().any(holds)
    }

    /// Sets blocks that were checked, once each and in rising order of their cells. First goes what goes, so
    /// what is new may hold on to anything that is there in the end.
    pub(crate) fn set_blocks(&mut self, blocks: &[Block], added: &mut Added) {
        let Added { cells, held, next } = added;
        cells.clear();
        for b in blocks {
            let c = self.to_hull(b.at);
            if b.material != 0 && !self.shape.solid.get(c) {
                cells.push(c);
            } else if b.material != 0 {
                self.set_block(*b).expect("it was checked");
            } else {
                self.crush(c);
            }
        }
        let mut holds = true;
        let new = blocks.iter().filter(|b| b.material != 0);
        let mut at = 0;
        for b in new {
            let c = self.to_hull(b.at);
            if cells.get(at) == Some(&c) {
                at += 1;
                holds &= self.add(c, b.material);
            }
        }
        if holds {
            return;
        }
        // One came before what it holds on to. So go from those that touch older blocks to all they reach.
        held.clear();
        held.resize(cells.len(), false);
        next.clear();
        for (i, &c) in cells.iter().enumerate() {
            let old = |n: &[i32; 3]| self.shape.solid.get(*n) && cells.binary_search(n).is_err();
            if face_neighbours(c).iter().any(old) {
                held[i] = true;
                next.push(i);
            }
        }
        while let Some(i) = next.pop() {
            for n in face_neighbours(cells[i]) {
                if let Ok(j) = cells.binary_search(&n)
                    && !held[j]
                {
                    held[j] = true;
                    next.push(j);
                }
            }
        }
        if held.contains(&false) {
            (self.loose, self.traced) = (true, false);
        }
    }

    /// Newtons that crush the block in a hull cell.
    pub fn strength(&self, c: [i32; 3]) -> f64 {
        self.palette.strength[self.material[self.cell(c)] as usize]
    }

    /// Looks whether the blocks really are in pieces, and remembers it.
    pub(crate) fn recheck(&mut self) {
        if self.is_in_doubt() && !self.parted {
            self.parted = label(&self.shape.solid).sizes.len() > 1;
            self.loose = self.parted;
        }
    }

    /// Whether it takes a search through the whole hull to tell if the blocks hang together.
    pub(crate) fn is_in_doubt(&mut self) -> bool {
        self.loose = self.loose && self.blocks > 0 && (self.parted || !self.is_joined());
        self.loose
    }

    /// The cells that a look close by would go by. They decide whether it takes a search, and so who has to
    /// wait for one. After a step there are none.
    pub(crate) fn trace(&self) -> &[[i32; 3]] {
        let traced = self.loose && self.traced && !self.parted;
        if traced { &self.lost } else { &[] }
    }

    /// Looks close to the blocks that were lost, once for all changes up to now, and forgets them. Tells whether
    /// it still takes a search through the whole hull.
    pub(crate) fn settle(&mut self) -> bool {
        let doubt = self.is_in_doubt();
        (self.traced, self.unsettled) = (false, false);
        doubt
    }

    pub(crate) fn is_unsettled(&self) -> bool {
        self.unsettled
    }

    /// What there is to know about loose parts, once it is settled.
    pub(crate) fn doubt(&self) -> Doubt {
        match (self.loose, self.parted) {
            (false, _) => Doubt::None,
            (true, true) => Doubt::Parted,
            (true, false) => Doubt::Open,
        }
    }

    pub(crate) fn set_doubt(&mut self, doubt: Doubt) {
        (self.loose, self.parted) = (doubt != Doubt::None, doubt == Doubt::Parted);
        self.traced = false;
    }

    /// It is known to be in pieces.
    pub(crate) fn is_parted(&self) -> bool {
        self.parted
    }

    /// Whether the cells around everything that was lost prove that nothing came loose.
    fn is_joined(&self) -> bool {
        self.traced && still_joined(&self.shape.solid, &self.lost)
    }

    /// Cells of the grid, which is what a search through the whole hull goes by.
    pub(crate) fn cells(&self) -> u64 {
        self.material.len() as u64
    }

    fn mark_around(&mut self, c: [i32; 3]) {
        for n in face_neighbours(c).into_iter().chain([c]) {
            self.mark_dirty(n);
        }
    }

    fn mark_dirty(&mut self, c: [i32; 3]) {
        let [sx, sy, _] = self.section_dims();
        let s = c.map(|v| v / SECTION);
        self.dirty[((s[2] * sy + s[1]) * sx + s[0]) as usize] = true;
    }

    /// Splits off loose parts, if blocks were lost that could have held some. The piece with the cell `helm`
    /// stays here if it is large enough to live on, else the largest one.
    pub fn separate(&mut self, min_part: u64, helm: Option<[i32; 3]>, damage: &mut Damage) {
        let doubt = self.settle();
        (self.loose, self.parted) = (false, false);
        if !doubt {
            return;
        }
        let labels = label(&self.shape.solid);
        if labels.sizes.len() < 2 {
            return;
        }
        let bounds = self.part_bounds(&labels);
        // The largest first; of equal ones that with the lowest cell by y, then z, then x.
        let mut lowest = vec![(i32::MAX, 0, 0); labels.sizes.len()];
        for (run, &component) in labels.runs.iter().zip(&labels.component) {
            let low = &mut lowest[component as usize];
            *low = (*low).min((run.y, run.z, run.x0));
        }
        let mut by_size: Vec<usize> = (0..labels.sizes.len()).collect();
        by_size.sort_by_key(|&i| (std::cmp::Reverse(labels.sizes[i]), lowest[i]));
        let piece_of = |helm: [i32; 3]| {
            let [x, y, z] = self.to_hull(helm);
            let has = |r: &Run| (r.y, r.z) == (y, z) && (r.x0..r.x1).contains(&x);
            let piece = labels.component[labels.runs.iter().position(has)?] as usize;
            let large = labels.sizes[piece] >= MIN_HELM_PART;
            large.then(|| by_size.iter().position(|&i| i == piece))?
        };
        let keep = by_size.remove(helm.and_then(piece_of).unwrap_or(0)) as u32;
        by_size.retain(|&i| labels.sizes[i] >= min_part);
        let big = by_size.partition_point(|&i| labels.sizes[i] >= BIG_PART);
        by_size.truncate(big + MAX_PARTS);
        let is_part = |i: usize| by_size.contains(&i);
        // The box of a part begins on a brick of this one, so it ends inside it: what fits into this hull's
        // limits fits into those of its parts.
        let make = |(i, b): (usize, &[[i32; 3]; 2])| {
            let lo = self.to_hull(b[0]).map(|v| v / BRICK * BRICK);
            is_part(i).then(|| {
                let mut part = Hull::empty([self.to_host(lo), b[1]], self.palette.clone());
                part.bounds = b.map(|c| part.to_hull(c));
                part
            })
        };
        let mut parts: Vec<Option<Hull>> = bounds.iter().enumerate().map(make).collect();
        self.bounds = bounds[keep as usize].map(|b| self.to_hull(b));
        self.frayed = false;
        let mut crumbs = Vec::new();
        for (run, &component) in labels.runs.iter().zip(&labels.component) {
            if component == keep {
                continue;
            }
            self.mark_run(run);
            let Some(part) = &mut parts[component as usize] else {
                crumbs.push(*run);
                continue;
            };
            // Parts never touch face to face, so every surface bit stays right and moves over as it is.
            let to = part.to_hull(self.to_host([run.x0, run.y, run.z]));
            let len = (run.x1 - run.x0) as usize;
            let (from_cell, to_cell) = (self.cell([run.x0, run.y, run.z]), part.cell(to));
            part.shape.solid.move_run(to, &mut self.shape.solid, run);
            part.shape
                .surface
                .move_run(to, &mut self.shape.surface, run);
            for i in 0..len {
                let material = std::mem::take(&mut self.material[from_cell + i]);
                part.material[to_cell + i] = material;
                let c = [run.x0 + i as i32, run.y, run.z];
                let weight = self.weigh(c, material);
                self.mass.remove(c, weight);
                part.mass.add([to[0] + i as i32, to[1], to[2]], weight);
            }
            part.blocks += len as u64;
            self.blocks -= len as u64;
        }
        for i in by_size {
            let mut part = parts[i].take().unwrap();
            part.shape.finish();
            part.surface_blocks = part.shape.surface.count();
            damage.severed.push(part);
        }
        for run in crumbs {
            for x in run.x0..run.x1 {
                let c = [x, run.y, run.z];
                let i = self.cell(c);
                let material = std::mem::take(&mut self.material[i]);
                self.mass.remove(c, self.weigh(c, material));
                self.blocks -= 1;
                let at = self.to_host(c);
                damage.debris.push(Block { at, material });
            }
            // Fragments touch nothing that stays, so no surface but their own changes.
            self.shape.solid.clear_run(&run);
            self.shape.surface.clear_run(&run);
        }
        self.shape.finish();
        self.surface_blocks = self.shape.surface.count();
    }

    fn mark_run(&mut self, run: &Run) {
        for x in (run.x0..run.x1).step_by(SECTION as usize) {
            self.mark_dirty([x, run.y, run.z]);
        }
        self.mark_dirty([run.x1 - 1, run.y, run.z]);
    }

    /// Host extent of each component.
    fn part_bounds(&self, labels: &Labels) -> Vec<[[i32; 3]; 2]> {
        let mut bounds = vec![[[i32::MAX; 3], [i32::MIN; 3]]; labels.sizes.len()];
        for (run, &component) in labels.runs.iter().zip(&labels.component) {
            let b = &mut bounds[component as usize];
            let (lo, hi) = (
                self.to_host([run.x0, run.y, run.z]),
                self.to_host([run.x1, run.y + 1, run.z + 1]),
            );
            for a in 0..3 {
                b[0][a] = b[0][a].min(lo[a]);
                b[1][a] = b[1][a].max(hi[a]);
            }
        }
        bounds
    }
}

/// Whether the face neighbours of the centre of a 3x3x3 patch connect to each other without the centre.
fn neighbours_stay_joined(patch: u32) -> bool {
    const FACES: u32 = 1 << 4 | 1 << 10 | 1 << 12 | 1 << 14 | 1 << 16 | 1 << 22;
    /// Cells of the patch with dx = 0, dx = 2, dy = 0, dy = 2.
    const X0: u32 = 0o111_111_111;
    const X2: u32 = X0 << 2;
    const Y0: u32 = 0o007_007_007;
    const Y2: u32 = Y0 << 6;
    let open = patch & !(1 << 13);
    let faces = open & FACES;
    let mut reached = faces.isolate_lowest_one();
    loop {
        let grown = reached
            | (reached & !X2) << 1
            | (reached & !X0) >> 1
            | (reached & !Y2) << 3
            | (reached & !Y0) >> 3
            | reached << 9
            | reached >> 9;
        let grown = grown & open;
        if faces & !grown == 0 {
            return true;
        }
        if grown == reached {
            return false;
        }
        reached = grown;
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::digest::{Digest, Digested};
    use crate::scenery::palette;

    /// A hull may prove close to its holes that it is still in one piece. A twin always looks at the whole
    /// ship, and both have to come apart into the same pieces, whatever was lost, added or cut before.
    #[test]
    fn a_look_close_by_never_misses_a_loose_part() {
        let mut state = 11u64;
        let mut roll = |n: i32| {
            state = state.wrapping_add(0x9e37_79b9_7f4a_7c15);
            let x = (state ^ state >> 30).wrapping_mul(0xbf58_476d_1ce4_e5b9);
            ((x ^ x >> 27) % n as u64) as i32
        };
        let told = |hull: &Hull, damage: &Damage| {
            let mut d = Digest::default();
            hull.digest(&mut d);
            damage.severed.iter().for_each(|h| h.digest(&mut d));
            let debris: Vec<_> = damage.debris.iter().map(|b| (b.at, b.material)).collect();
            (d.0, debris)
        };
        let (mut proven, mut whole, mut parted) = (0, 0, 0);
        for _ in 0..100 {
            // Walls and decks at random distances, with random holes from the start, across words.
            let size = [90, 20 + roll(20), 20 + roll(20)];
            let (gaps, thin) = ([0; 3].map(|_| 3 + roll(9)), roll(12));
            let mut blocks = Vec::new();
            for i in 0..size.iter().product::<i32>() {
                let at = [i % size[0], i / size[0] % size[1], i / (size[0] * size[1])];
                if (0..3).any(|a| at[a] % gaps[a] == 0) && roll(100) >= thin {
                    blocks.push(Block { at, material: 1 });
                }
            }
            let mut hull = Hull::build(&blocks, palette()).unwrap();
            for _ in 0..12 {
                for _ in 0..1 + roll(4) {
                    let at = [0, 1, 2].map(|a| roll(size[a]));
                    let kind = roll(10);
                    let reach = [1, 2, 2, 4, 6][roll(5) as usize];
                    let normal = [0; 3].map(|_| roll(7) - 3);
                    for b in &blocks {
                        let d = [0, 1, 2].map(|a| b.at[a] - at[a]);
                        let far = d.iter().map(|v| v * v).sum::<i32>();
                        let plane = (0..3).map(|a| d[a] * normal[a]).sum::<i32>().abs();
                        let hit = match kind {
                            // Cut free all around, or nearly.
                            0 => (36..=60).contains(&far) && roll(200) > 0,
                            1 => plane <= 3 && far < 900,
                            2 => false,
                            _ => far <= reach * reach,
                        };
                        if hit {
                            hull.crush(hull.to_hull(b.at));
                        } else if kind == 2 && far <= 9 {
                            hull.set_block(*b).unwrap();
                        }
                    }
                }
                if hull.blocks == 0 {
                    break;
                }
                if roll(4) == 0 {
                    // More is lost before anyone looks.
                    continue;
                }
                let mut twin = hull.clone();
                twin.traced = false;
                if hull.loose {
                    let pieces = label(&hull.shape.solid).sizes.len();
                    assert!(!hull.is_joined() || pieces == 1);
                    proven += hull.is_joined() as u32;
                    whole += (pieces == 1) as u32;
                }
                if roll(3) == 0 {
                    hull.recheck();
                    twin.recheck();
                    assert_eq!(hull.loose, twin.loose);
                    continue;
                }
                let (mut a, mut b) = (Damage::default(), Damage::default());
                hull.separate(64, None, &mut a);
                twin.separate(64, None, &mut b);
                assert_eq!(told(&hull, &a), told(&twin, &b));
                assert_eq!(label(&hull.shape.solid).sizes.len(), 1);
                parted += (!a.debris.is_empty() || !a.severed.is_empty()) as u32;
            }
        }
        // It has to be good for something, and the test has to have both answers in it.
        assert!(
            proven * 2 > whole && parted > 80,
            "{proven} of {whole}, {parted}"
        );
    }

    fn built(cells: impl IntoIterator<Item = [i32; 3]>) -> Hull {
        let block = |at| Block { at, material: 1 };
        let blocks: Vec<Block> = cells.into_iter().map(block).collect();
        Hull::build(&blocks, palette()).unwrap()
    }

    fn lose(hull: &mut Hull, cells: &[[i32; 3]]) {
        for &c in cells {
            assert!(hull.crush(hull.to_hull(c)).0.is_some());
        }
    }

    /// The number of pieces it comes apart into, debris left out.
    fn pieces(hull: &mut Hull) -> usize {
        let mut damage = Damage::default();
        hull.separate(8, None, &mut damage);
        1 + damage.severed.len()
    }

    /// One cut leaves a ring whole, a second one opposite does not, however close together they come. Each
    /// hole on its own looks harmless from its other side.
    #[test]
    fn a_ring_cut_twice_comes_apart() {
        for side in [9, 40] {
            let edge = |v: i32| v == 0 || v == side - 1;
            let ring = (0..side * side).map(|i| [i % side, i / side, 0]);
            let ring: Vec<_> = ring.filter(|c| edge(c[0]) || edge(c[1])).collect();
            let mut hull = built(ring.iter().copied());
            lose(&mut hull, &[[side / 2, 0, 0]]);
            // For the small ring that shows close by.
            assert_eq!(hull.is_joined(), side == 9);
            let mut once = hull.clone();
            assert_eq!(pieces(&mut once), 1);
            for again in [&mut hull, &mut once] {
                lose(again, &[[side / 2, side - 1, 0]]);
                assert!(!again.is_joined());
                assert_eq!(pieces(again), 2);
            }
        }
    }

    /// Two blocks joined by a bridge that ends where one word of a row ends and the next begins. Without it
    /// they touch along an edge only, and that does not hold.
    #[test]
    fn an_edge_across_two_words_does_not_hold() {
        for last in 60..68 {
            // In hull space the first cell is a brick from the side.
            let x = last - BRICK;
            let left = (0..64).map(|i| [x - i % 4, i / 4 % 4, i / 16]);
            let right = (0..64).map(|i| [x + 1 + i % 4, 4 + i / 4 % 4, i / 16]);
            let far = [[0, 0, 0]].into_iter().chain((1..x - 3).map(|x| [x, 0, 0]));
            let bridge = [x + 1, 3, 0];
            let mut hull = built(far.chain(left).chain(right).chain([bridge]));
            assert_eq!(hull.to_hull([x, 0, 0])[0], last);
            assert!(!hull.loose);
            lose(&mut hull, &[bridge]);
            assert!(hull.loose && !hull.is_joined());
            assert_eq!(pieces(&mut hull), 2, "{last}");
        }
    }

    /// The only way around a hole winds to and fro through everything near it. The look close by gives up
    /// after a fixed amount of work, though it would find the way in the end.
    #[test]
    fn a_winding_passage_is_left_to_the_whole_search() {
        const SIDE: i32 = 22;
        let mut grid = BitGrid::new([48; 3]);
        let mut set = |c: [i32; 3]| grid.set(c.map(|v| v + 12), true);
        // To and fro along y on every other z, then back again two further along x.
        let (mut y, mut z, mut up, mut along) = (0, 0, 1, 1);
        for x in (0..SIDE).step_by(2) {
            loop {
                set([x, y, z]);
                if (0..SIDE).contains(&(y + along)) {
                    y += along;
                } else if (0..SIDE).contains(&(z + 2 * up)) {
                    set([x, y, z + up]);
                    (z, along) = (z + 2 * up, -along);
                } else {
                    break;
                }
            }
            set([x + 1, y, z]);
            (up, along) = (-up, -along);
        }
        assert_eq!(label(&grid).sizes.len(), 1);
        // The hole runs along three edges of all this and touches many of its turns.
        let lost = (0..SIDE).flat_map(|i| [[i, -1, 0], [0, -1, i], [-1, i, 0]]);
        let lost: Vec<_> = lost.map(|c| c.map(|v| v + 12)).collect();
        assert!(!still_joined(&grid, &lost), "it did not give up");
        // A short way it finds.
        assert!(still_joined(&grid, &lost[..1]));
    }
}
