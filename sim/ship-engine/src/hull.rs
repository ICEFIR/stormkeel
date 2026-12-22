//! A ship's blocks: occupancy, materials, mass, damage and splitting.

use std::sync::Arc;

use crate::grid::{BRICK, BitGrid, Shape};
use crate::label::{Labels, label};
use crate::mass::MassSums;

/// Side of a draw section in blocks.
pub const SECTION: i32 = 16;
/// Kilograms per material id. Id 0 is air.
pub type Palette = Arc<[u32; 256]>;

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
    pub shape: Shape,
    pub origin: [i32; 3],
    pub material: Vec<u8>,
    pub mass: MassSums,
    pub blocks: u64,
    pub surface_blocks: u64,
    /// Extent of the blocks when the hull was built or last split; single breaks do not shrink it.
    pub bounds: [[i32; 3]; 2],
    /// Draw sections whose faces may have changed since the host last took them.
    pub dirty: Vec<bool>,
    palette: Palette,
}

/// What a batch of broken blocks did to a hull.
#[derive(Default)]
pub struct Damage {
    /// Blocks actually removed by the batch; cells that were already empty are ignored.
    pub removed: Vec<Block>,
    /// Sections large enough to live on as ships.
    pub severed: Vec<Hull>,
    /// Blocks of fragments below the size limit, for the host to turn into effects or items.
    pub debris: Vec<Block>,
}

impl Hull {
    /// Builds a hull from host blocks. Touches no world state, so it can run on any thread.
    pub fn build(blocks: &[Block], palette: Palette) -> Option<Self> {
        let mut bounds = [[i32::MAX; 3], [i32::MIN; 3]];
        for b in blocks.iter().filter(|b| b.material != 0) {
            for a in 0..3 {
                bounds[0][a] = bounds[0][a].min(b.at[a]);
                bounds[1][a] = bounds[1][a].max(b.at[a] + 1);
            }
        }
        if bounds[0][0] > bounds[1][0] {
            return None;
        }
        let mut hull = Self::empty(bounds, palette);
        for b in blocks.iter().filter(|b| b.material != 0) {
            let c = hull.to_hull(b.at);
            let i = hull.cell(c);
            if hull.material[i] == 0 {
                hull.material[i] = b.material;
                hull.shape.solid.set(c, true);
                hull.mass.add(c, hull.palette[b.material as usize] as i64);
                hull.blocks += 1;
            }
        }
        hull.shape = Shape::new(hull.shape.solid);
        hull.surface_blocks = hull.shape.surface.count();
        Some(hull)
    }

    /// An empty hull with room for host cells `bounds[0]..bounds[1]`.
    fn empty(bounds: [[i32; 3]; 2], palette: Palette) -> Self {
        let origin = bounds[0].map(|v| v - BRICK);
        let size = |a: usize| (bounds[1][a] - origin[a] + 2 * BRICK - 1) / BRICK * BRICK;
        let dims = [size(0), size(1), size(2)];
        let grid = BitGrid::new(dims);
        let sections = dims.map(|d| (d + SECTION - 1) / SECTION);
        Self {
            shape: Shape::with_surface(grid.clone(), grid),
            origin,
            material: vec![0; dims.iter().map(|&d| d as usize).product()],
            mass: MassSums::default(),
            blocks: 0,
            surface_blocks: 0,
            bounds: bounds.map(|b| [b[0] - origin[0], b[1] - origin[1], b[2] - origin[2]]),
            dirty: vec![true; sections.iter().product::<i32>() as usize],
            palette,
        }
    }

    pub fn to_hull(&self, host: [i32; 3]) -> [i32; 3] {
        [
            host[0] - self.origin[0],
            host[1] - self.origin[1],
            host[2] - self.origin[2],
        ]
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
            sums.add(self.to_hull(b.at), self.palette[b.material as usize] as i64);
        }
        sums
    }

    /// Removes host cells, then separates whatever no longer hangs together. The largest part stays here.
    /// Parts under `min_part` blocks become debris.
    pub fn break_blocks(&mut self, host_cells: &[[i32; 3]], min_part: u64) -> Damage {
        let mut damage = Damage::default();
        let mut whole = true;
        for &host in host_cells {
            let c = self.to_hull(host);
            if !self.shape.solid.get(c) {
                continue;
            }
            // Removing a block cannot split the ship while its neighbours still join up around it.
            // Only when that local proof fails is the whole ship labelled.
            whole = whole && neighbours_stay_joined(self.shape.solid.around(c));
            damage.removed.push(Block {
                at: host,
                material: self.material[self.cell(c)],
            });
            self.remove(c);
        }
        if !whole && self.blocks > 0 {
            self.separate(min_part, &mut damage);
        }
        damage
    }

    fn remove(&mut self, c: [i32; 3]) {
        let i = self.cell(c);
        self.mass
            .remove(c, self.palette[self.material[i] as usize] as i64);
        self.material[i] = 0;
        self.blocks -= 1;
        self.shape.solid.set(c, false);
        self.surface_blocks -= self.shape.surface.get(c) as u64;
        self.shape.set_surface(c, false);
        self.mark_dirty(c);
        for a in 0..3 {
            for step in [-1, 1] {
                let mut n = c;
                n[a] += step;
                self.mark_dirty(n);
                if self.shape.solid.get(n) && !self.shape.surface.get(n) {
                    self.shape.set_surface(n, true);
                    self.surface_blocks += 1;
                }
            }
        }
    }

    fn mark_dirty(&mut self, c: [i32; 3]) {
        let [sx, sy, _] = self.section_dims();
        let s = c.map(|v| v / SECTION);
        self.dirty[((s[2] * sy + s[1]) * sx + s[0]) as usize] = true;
    }

    fn separate(&mut self, min_part: u64, damage: &mut Damage) {
        let labels = label(&self.shape.solid);
        if labels.sizes.len() < 2 {
            return;
        }
        let largest = *labels.sizes.iter().max().unwrap();
        let keep = labels.sizes.iter().position(|&s| s == largest).unwrap() as u32;
        let bounds = self.part_bounds(&labels);
        let is_part = |i: usize| i as u32 != keep && labels.sizes[i] >= min_part;
        let make = |(i, &b): (usize, &_)| is_part(i).then(|| Hull::empty(b, self.palette.clone()));
        let mut parts: Vec<Option<Hull>> = bounds.iter().enumerate().map(make).collect();
        self.bounds = bounds[keep as usize].map(|b| self.to_hull(b));
        for (run, &component) in labels.runs.iter().zip(&labels.component) {
            if component == keep {
                continue;
            }
            for x in run.x0..run.x1 {
                self.mark_dirty([x, run.y, run.z]);
            }
            let Some(part) = &mut parts[component as usize] else {
                for x in run.x0..run.x1 {
                    let c = [x, run.y, run.z];
                    damage.debris.push(Block {
                        at: self.to_host(c),
                        material: self.material[self.cell(c)],
                    });
                    self.remove(c);
                }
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
                let kg = self.palette[material as usize] as i64;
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
