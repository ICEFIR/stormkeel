//! Connected components over x runs. A ship has far fewer runs than blocks, so a full pass is cheap
//! enough to run inside the tick whenever a break might have cut something loose.

use std::cell::RefCell;

use crate::grid::{BitGrid, face_neighbours};

#[derive(Clone, Copy, Debug)]
pub struct Run {
    pub x0: i32,
    pub x1: i32,
    pub y: i32,
    pub z: i32,
}

crate::digest::digested!(Run { x0, x1, y, z });

pub struct Labels {
    pub runs: Vec<Run>,
    /// Component of each run, numbered in scan order.
    pub component: Vec<u32>,
    /// Blocks per component.
    pub sizes: Vec<u64>,
}

fn root(parent: &mut [u32], mut i: u32) -> u32 {
    while parent[i as usize] != i {
        parent[i as usize] = parent[parent[i as usize] as usize];
        i = parent[i as usize];
    }
    i
}

/// Labels set cells that touch face to face.
pub fn label(grid: &BitGrid) -> Labels {
    let [nx, ny, nz] = grid.dims;
    let mut runs: Vec<Run> = Vec::new();
    let mut parent: Vec<u32> = Vec::new();
    let mut row_start = vec![0u32; (ny * nz) as usize + 1];
    for z in 0..nz {
        for y in 0..ny {
            let row = (z * ny + y) as usize;
            let first = runs.len();
            row_start[row] = first as u32;
            push_runs(grid.row(y, z), nx, y, z, &mut runs);
            parent.extend(first as u32..runs.len() as u32);
            if first == runs.len() {
                continue;
            }
            for (open, back) in [(y > 0, 1), (z > 0, ny as usize)] {
                if open {
                    let (mut a, end) = (
                        row_start[row - back] as usize,
                        row_start[row - back + 1] as usize,
                    );
                    let mut b = first;
                    while a < end && b < runs.len() {
                        if runs[a].x0 < runs[b].x1 && runs[b].x0 < runs[a].x1 {
                            let (ra, rb) =
                                (root(&mut parent, a as u32), root(&mut parent, b as u32));
                            parent[ra.max(rb) as usize] = ra.min(rb);
                        }
                        if runs[a].x1 < runs[b].x1 {
                            a += 1
                        } else {
                            b += 1
                        }
                    }
                }
            }
            // The row just finished is the previous row of the next one.
            row_start[row + 1] = runs.len() as u32;
        }
    }
    let (mut component, mut sizes) = (vec![0u32; runs.len()], Vec::new());
    for i in 0..runs.len() {
        // Roots are the smallest index of their set, so they are always numbered first.
        let r = root(&mut parent, i as u32) as usize;
        if r == i {
            component[i] = sizes.len() as u32;
            sizes.push(0);
        } else {
            component[i] = component[r];
        }
        sizes[component[i] as usize] += (runs[i].x1 - runs[i].x0) as u64;
    }
    Labels {
        runs,
        component,
        sizes,
    }
}

/// More lost cells than this are not looked at one by one.
pub const MOST_LOST: usize = 2048;

/// Memory for [`still_joined`].
#[derive(Default)]
struct Memory {
    holes: Vec<[[i32; 3]; 2]>,
    /// Rows that are solid, reached, and around a hole.
    solid: Vec<u64>,
    reached: Vec<u64>,
    around: Vec<u64>,
}

thread_local! {
    static MEMORY: RefCell<Memory> = RefCell::default();
}

/// Whether a grid that was in one piece still is after it lost these cells, as far as that shows close by.
///
/// Lost cells that touch belong to one hole. If all cells around a hole still join up without it, then every
/// way that led through the hole can go around it. If that holds for every hole, nothing came loose. It is
/// only looked for in a window around each hole, so `false` means no more than that it did not show.
pub fn still_joined(grid: &BitGrid, lost: &[[i32; 3]]) -> bool {
    MEMORY.with_borrow_mut(|memory| look_around(grid, lost, memory))
}

fn look_around(grid: &BitGrid, lost: &[[i32; 3]], memory: &mut Memory) -> bool {
    /// Cells around a hole in which the ways around it are looked for.
    const MARGIN: i32 = 8;
    const MOST_HOLES: usize = 32;
    /// Longest side of a hole. With the margin it fits a word, and giving up stays cheap.
    const LONGEST: i32 = 24;
    /// Rows looked at for all holes together. Counted, not timed, so that every machine gives up at the
    /// same place. Beyond it, as in a winding passage, the whole ship is cheaper.
    const MOST_ROWS: usize = 1 << 15;
    type Box = [[i32; 3]; 2];
    let touch = |a: &Box, b: &Box| (0..3).all(|i| a[0][i] <= b[1][i] + 1 && b[0][i] <= a[1][i] + 1);
    let join = |a: Box, b: Box| -> Box {
        let lo = [0, 1, 2].map(|i| a[0][i].min(b[0][i]));
        [lo, [0, 1, 2].map(|i| a[1][i].max(b[1][i]))]
    };
    if lost.len() > MOST_LOST {
        return false;
    }
    // Boxes around the holes. Two that touch become one, so no hole is ever taken for two.
    let Memory {
        holes,
        solid,
        reached,
        around,
    } = memory;
    holes.clear();
    for &c in lost {
        let mut new = [c, c];
        if let Some(last) = holes.last_mut()
            && touch(last, &new)
        {
            new = join(*last, new);
            if *last == new {
                continue;
            }
            holes.pop();
        }
        while let Some(i) = holes.iter().position(|h| touch(h, &new)) {
            new = join(holes.swap_remove(i), new);
        }
        holes.push(new);
        // Nothing close by helps against a cut through the whole ship.
        let long = (0..3).any(|a| new[1][a] - new[0][a] >= LONGEST);
        if long || holes.len() > MOST_HOLES {
            return false;
        }
    }
    let mut rows = 0;
    holes.iter().all(|hole| {
        let lo = hole[0].map(|v| (v - MARGIN).max(0));
        let hi = [0, 1, 2].map(|a| (hole[1][a] + MARGIN).min(grid.dims[a] - 1));
        let [wide, ny, nz] = [0, 1, 2].map(|a| (hi[a] - lo[a] + 1) as usize);
        let place = |c: [i32; 3]| {
            let [x, y, z] = [0, 1, 2].map(|a| (c[a] - lo[a]) as usize);
            (z * ny + y, 1u64 << x)
        };
        solid.clear();
        for z in lo[2]..=hi[2] {
            for y in lo[1]..=hi[1] {
                solid.push(grid.bits(lo[0], y, z) & (u64::MAX >> (64 - wide)));
            }
        }
        around.clear();
        around.resize(ny * nz, 0u64);
        let mut start = None;
        let inside = |c: &&[i32; 3]| (0..3).all(|a| c[a] >= hole[0][a] && c[a] <= hole[1][a]);
        for &c in lost.iter().filter(inside) {
            for n in face_neighbours(c).into_iter().filter(|&n| grid.get(n)) {
                let (row, bit) = place(n);
                around[row] |= bit;
                start = Some((row, bit));
            }
        }
        let Some((row, bit)) = start else {
            // Nothing is left beside it. Whether that was all there was is for others to say.
            return false;
        };
        reached.clear();
        reached.resize(ny * nz, 0u64);
        reached[row] = bit;
        loop {
            rows += 2 * ny * nz;
            if rows > MOST_ROWS {
                return false;
            }
            let mut grown = false;
            let mut spread = |i: usize, reached: &mut [u64]| {
                let (y, z) = (i % ny, i / ny);
                let mut near = reached[i];
                near |= if y > 0 { reached[i - 1] } else { 0 };
                near |= if y + 1 < ny { reached[i + 1] } else { 0 };
                near |= if z > 0 { reached[i - ny] } else { 0 };
                near |= if z + 1 < nz { reached[i + ny] } else { 0 };
                let new = fill(solid[i], near);
                grown |= new != reached[i];
                reached[i] = new;
            };
            (0..ny * nz).for_each(|i| spread(i, reached));
            (0..ny * nz).rev().for_each(|i| spread(i, reached));
            if around.iter().zip(&*reached).all(|(a, r)| a & !r == 0) {
                return true;
            }
            if !grown {
                return false;
            }
        }
    })
}

/// All bits of the runs in `runs` that `from` touches.
fn fill(runs: u64, from: u64) -> u64 {
    // Adding a bit of a run carries through to its end.
    let up = |runs: u64, from: u64| (runs.wrapping_add(from & runs) ^ runs | from) & runs;
    up(runs, from) | up(runs.reverse_bits(), from.reverse_bits()).reverse_bits()
}

fn push_runs(row: &[u64], nx: i32, y: i32, z: i32, out: &mut Vec<Run>) {
    let mut open: Option<i32> = None;
    for (w, &bits) in row.iter().enumerate() {
        let base = w as i32 * 64;
        let mut at = 0u32;
        while at < 64 {
            let rest = if open.is_some() { !bits } else { bits } >> at;
            if rest == 0 {
                break;
            }
            at += rest.trailing_zeros();
            match open.take() {
                Some(x0) => out.push(Run {
                    x0,
                    x1: base + at as i32,
                    y,
                    z,
                }),
                None => open = Some(base + at as i32),
            }
        }
    }
    if let Some(x0) = open {
        out.push(Run { x0, x1: nx, y, z });
    }
}
