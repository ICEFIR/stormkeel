//! A ship's blocks: occupancy, materials, mass, damage and splitting.

use std::sync::Arc;

use crate::digest::digested;
use crate::grid::{BRICK, BitGrid, Shape, face_neighbours};
use crate::label::{Labels, label};
use crate::mass::MassSums;

/// Side of a draw section in blocks.
pub const SECTION: i32 = 16;
/// Most parts one breakup may add to the world. Whatever else came loose turns to debris.
pub const MAX_PARTS: usize = 2;
/// Most blocks listed one by one when fragments fall off. All of them are counted.
pub const MAX_DEBRIS: usize = 4096;
/// Most blocks of fragments removed at a time. The rest hangs on until the next tick.
const MAX_CLEARED: u64 = 60_000;

/// Properties by material id. Id 0 is air.
pub struct Materials {
    pub kg: [u32; 256],
    /// Force in newtons that crushes one block.
    pub strength: [f64; 256],
}

digested!(Materials { kg, strength });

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
    /// Extent of the blocks when the hull was built or last split; single breaks do not shrink it.
    pub(crate) bounds: [[i32; 3]; 2],
    /// Draw sections whose faces may have changed since the host last took them.
    pub(crate) dirty: Vec<bool>,
    /// Blocks were crushed since the hull was last known to hang together.
    pub(crate) loose: bool,
    palette: Palette,
    /// Materials that may enter this hull. Every way in asks here.
    allowed: [bool; 256],
    /// A block of a material that may not was offered while the hull was being built.
    refused: Option<u8>,
}

digested!(Hull { shape, origin, material, mass, bounds, loose, palette } skip {
    blocks: "follows from material",
    surface_blocks: "follows from shape",
    dirty: "only tells the host what to draw",
    allowed: "follows from palette and size",
    refused: "always empty in a finished hull",
});

/// Why a list of blocks cannot become a ship.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Refused {
    /// No block, or only air.
    Empty,
    /// The box around the blocks is longer than [`MAX_LENGTH`] or larger than [`MAX_CELLS`].
    TooLarge,
    /// Some block weighs nothing or too much for a ship of this size (16 t in the largest, far more in
    /// any other), or its strength is not a positive number.
    BadMaterial(u8),
    /// The blocks form this many pieces that do not touch face to face.
    Pieces(usize),
    /// The cell is not in the box the hull was built for.
    Outside,
}

/// Longest side and largest box of a hull, in blocks.
pub const MAX_LENGTH: i64 = 2048;
pub const MAX_CELLS: i64 = 1 << 27;

/// What a batch of broken blocks did to a hull.
#[derive(Default)]
pub struct Damage {
    /// Blocks actually removed by the batch; cells that were already empty are ignored.
    pub removed: Vec<Block>,
    /// Sections large enough to live on as ships.
    pub severed: Vec<Hull>,
    /// Blocks of smaller fragments, for the host to turn into effects or items: the first
    /// [`MAX_DEBRIS`] of them. What is left of a ship tells its dirty sections.
    pub debris: Vec<Block>,
    /// How many there were in all.
    pub debris_count: u64,
}

impl Hull {
    /// Builds a hull from host blocks. Touches no world state, so it can run on any thread.
    /// If a cell is listed twice, the first entry counts.
    pub fn build(blocks: &[Block], palette: Palette) -> Result<Self, Refused> {
        let mut bounds = [[i32::MAX; 3], [i32::MIN; 3]];
        for b in blocks.iter().filter(|b| b.material != 0) {
            for a in 0..3 {
                bounds[0][a] = bounds[0][a].min(b.at[a]);
                bounds[1][a] = bounds[1][a].max(b.at[a].saturating_add(1));
            }
        }
        let mut hull = Self::try_empty(bounds, palette)?;
        for b in blocks.iter().filter(|b| b.material != 0) {
            hull.fill(hull.to_hull(b.at), b.material);
        }
        hull.finish()
    }

    /// Checks a box before any memory is taken for it.
    pub(crate) fn check_box(bounds: [[i32; 3]; 2]) -> Result<(), Refused> {
        let side = |a: usize| bounds[1][a] as i64 - bounds[0][a] as i64;
        let sides = [side(0), side(1), side(2)];
        if sides.iter().any(|&s| s <= 0) {
            return Err(Refused::Empty);
        }
        // Room for the empty rim must exist in host coordinates too.
        let rim = 4 * BRICK as i64;
        let near_end = |v: &i32| (*v as i64).abs() > i32::MAX as i64 - rim;
        let cells = sides
            .iter()
            .map(|s| s.min(&MAX_LENGTH) + rim)
            .product::<i64>();
        if sides.iter().any(|&s| s > MAX_LENGTH)
            || cells > MAX_CELLS
            || bounds.iter().flatten().any(near_end)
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
            self.mass.add(c, self.palette.kg[material as usize] as i64);
            self.blocks += 1;
        }
    }

    /// Checks the filled hull and derives the rest.
    pub(crate) fn finish(mut self) -> Result<Self, Refused> {
        if let Some(m) = self.refused {
            return Err(Refused::BadMaterial(m));
        }
        match label(&self.shape.solid).sizes.len() {
            0 => return Err(Refused::Empty),
            1 => {}
            n => return Err(Refused::Pieces(n)),
        }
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
            loose: false,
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

    pub fn blocks(&self) -> u64 {
        self.blocks
    }

    pub fn surface_blocks(&self) -> u64 {
        self.surface_blocks
    }

    pub fn bounds(&self) -> [[i32; 3]; 2] {
        self.bounds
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
            sums.add(
                self.to_hull(b.at),
                self.palette.kg[b.material as usize] as i64,
            );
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
        self.separate(min_part, &mut damage);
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
        self.loose = self.loose || !neighbours_stay_joined(self.shape.solid.around(c));
        let block = Block {
            at: self.to_host(c),
            material: self.material[self.cell(c)],
        };
        (Some(block), self.remove(c))
    }

    fn remove(&mut self, c: [i32; 3]) -> bool {
        let i = self.cell(c);
        self.mass
            .remove(c, self.palette.kg[self.material[i] as usize] as i64);
        self.material[i] = 0;
        self.blocks -= 1;
        let change = self.shape.remove(c);
        self.surface_blocks = self.surface_blocks.wrapping_add_signed(change.surface);
        self.mark_around(c);
        change.new_brick
    }

    /// Sets one block, or clears it with material 0. Late edits to a ship under construction use this.
    /// The hull may be empty or in pieces afterwards. A refused block changes nothing.
    pub(crate) fn set_block(&mut self, block: Block) -> Result<(), Refused> {
        let c = self.to_hull(block.at);
        let inside = |a: usize| c[a] >= BRICK && c[a] < self.shape.solid.dims[a] - BRICK;
        if !(0..3).all(inside) {
            return Err(Refused::Outside);
        }
        if block.material != 0 && !self.allowed[block.material as usize] {
            return Err(Refused::BadMaterial(block.material));
        }
        self.crush(c);
        if block.material != 0 {
            let i = self.cell(c);
            self.material[i] = block.material;
            self.mass
                .add(c, self.palette.kg[block.material as usize] as i64);
            self.blocks += 1;
            let change = self.shape.add(c);
            self.surface_blocks = self.surface_blocks.wrapping_add_signed(change.surface);
            self.mark_around(c);
            for a in 0..3 {
                self.bounds[0][a] = self.bounds[0][a].min(c[a]);
                self.bounds[1][a] = self.bounds[1][a].max(c[a] + 1);
            }
            self.loose = true;
        }
        Ok(())
    }

    /// Newtons that crush the block in a hull cell.
    pub fn strength(&self, c: [i32; 3]) -> f64 {
        self.palette.strength[self.material[self.cell(c)] as usize]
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

    /// Splits off loose parts, if blocks were lost that could have held some.
    pub fn separate(&mut self, min_part: u64, damage: &mut Damage) {
        if !std::mem::take(&mut self.loose) || self.blocks == 0 {
            return;
        }
        let labels = label(&self.shape.solid);
        if labels.sizes.len() < 2 {
            return;
        }
        let largest = *labels.sizes.iter().max().unwrap();
        let keep = labels.sizes.iter().position(|&s| s == largest).unwrap() as u32;
        let bounds = self.part_bounds(&labels);
        // The largest first; equal ones in scan order.
        let mut by_size: Vec<usize> = (0..labels.sizes.len())
            .filter(|&i| i as u32 != keep && labels.sizes[i] >= min_part)
            .collect();
        by_size.sort_by_key(|&i| std::cmp::Reverse(labels.sizes[i]));
        by_size.truncate(MAX_PARTS);
        let is_part = |i: usize| by_size.contains(&i);
        let make = |(i, &b): (usize, &_)| is_part(i).then(|| Hull::empty(b, self.palette.clone()));
        let mut parts: Vec<Option<Hull>> = bounds.iter().enumerate().map(make).collect();
        for (run, &component) in labels.runs.iter().zip(&labels.component) {
            if component == keep {
                continue;
            }
            for x in (run.x0..run.x1).step_by(SECTION as usize) {
                self.mark_dirty([x, run.y, run.z]);
            }
            self.mark_dirty([run.x1 - 1, run.y, run.z]);
            let Some(part) = &mut parts[component as usize] else {
                if damage.debris_count >= MAX_CLEARED {
                    self.loose = true;
                    continue;
                }
                // Nothing else touches these blocks, so no surface but their own changes.
                self.shape.solid.clear_run(run);
                self.shape.surface.clear_run(run);
                let start = self.cell([run.x0, run.y, run.z]);
                for (i, x) in (run.x0..run.x1).enumerate() {
                    let c = [x, run.y, run.z];
                    let material = std::mem::take(&mut self.material[start + i]);
                    self.mass
                        .remove(c, self.palette.kg[material as usize] as i64);
                    if damage.debris.len() < MAX_DEBRIS {
                        let at = self.to_host(c);
                        damage.debris.push(Block { at, material });
                    }
                }
                let count = (run.x1 - run.x0) as u64;
                self.blocks -= count;
                damage.debris_count += count;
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
                let kg = self.palette.kg[material as usize] as i64;
                self.mass.remove([run.x0 + i as i32, run.y, run.z], kg);
                part.mass.add([to[0] + i as i32, to[1], to[2]], kg);
            }
            part.blocks += len as u64;
            self.blocks -= len as u64;
        }
        for mut part in parts.into_iter().flatten() {
            part.shape.finish();
            part.surface_blocks = part.shape.surface.count();
            damage.severed.push(part);
        }
        if !self.loose {
            self.bounds = bounds[keep as usize].map(|b| self.to_hull(b));
        }
        self.shape.count_bricks();
        self.surface_blocks = self.shape.surface.count();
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
