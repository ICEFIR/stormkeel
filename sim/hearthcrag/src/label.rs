//! Connected components over x runs. A ship has far fewer runs than blocks, so a full pass is cheap
//! enough to run inside the tick whenever a break might have cut something loose.

use crate::grid::BitGrid;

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
