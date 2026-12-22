//! Contact generation. Every surface block of one body acts as a ball of radius one half; the other
//! body is the exact union of its unit cubes. A ball has one clear closest point on that union, so
//! seams between coplanar blocks never produce a false normal.

use glam::{DMat3, DVec3};

use std::collections::BTreeMap;

use crate::grid::{BRICK, Shape};

/// Contacts are reported this far ahead of touching, so the solver stops motion before overlap.
pub const LOOKAHEAD: f64 = 0.5;
const BALL: f64 = 0.5;
/// How deep a ball centre may sit inside solid blocks and still find its way out.
const MAX_DEPTH: i32 = 4;

/// Rigid map from one hull space to another.
#[derive(Clone, Copy)]
pub struct Rigid {
    pub rot: DMat3,
    pub shift: DVec3,
}

impl Rigid {
    #[inline]
    pub fn apply(&self, p: DVec3) -> DVec3 {
        self.rot * p + self.shift
    }

    #[inline]
    pub fn invert(&self, p: DVec3) -> DVec3 {
        self.rot.transpose() * (p - self.shift)
    }

    /// `self` after undoing `base`: maps this body's hull space into the hull space of `base`.
    pub fn relative_to(&self, base: &Rigid) -> Rigid {
        let back = base.rot.transpose();
        Rigid {
            rot: back * self.rot,
            shift: back * (self.shift - base.shift),
        }
    }
}

/// Terrain cells a contact group dug out this tick. The terrain itself is shared between threads and
/// only changes when the tick ends.
#[derive(Default)]
pub struct Dug {
    /// Bits by brick, eight cells to a byte along x.
    bricks: BTreeMap<usize, [u64; 8]>,
    pub cells: Vec<[i32; 3]>,
}

impl Dug {
    fn bit(c: [i32; 3]) -> (usize, u64) {
        let [x, y, z] = c.map(|v| v & (BRICK - 1));
        (z as usize, 1 << (y * 8 + x))
    }

    pub fn add(&mut self, shape: &Shape, c: [i32; 3]) {
        let (word, bit) = Self::bit(c);
        let brick = shape.brick_index(c.map(|v| v / BRICK));
        self.bricks.entry(brick).or_default()[word] |= bit;
        self.cells.push(c);
    }

    fn has(&self, shape: &Shape, c: [i32; 3]) -> bool {
        let (word, bit) = Self::bit(c);
        let brick = self.bricks.get(&shape.brick_index(c.map(|v| v / BRICK)));
        brick.is_some_and(|b| b[word] & bit != 0)
    }
}

/// The cubes that balls collide with.
#[derive(Clone, Copy)]
pub struct Target<'a> {
    pub shape: &'a Shape,
    pub dug: Option<&'a Dug>,
}

impl<'a> From<&'a Shape> for Target<'a> {
    fn from(shape: &'a Shape) -> Self {
        Self { shape, dug: None }
    }
}

impl Target<'_> {
    #[inline]
    pub fn solid(&self, c: [i32; 3]) -> bool {
        self.shape.solid.get(c) && !self.dug.is_some_and(|d| d.has(self.shape, c))
    }

    #[inline]
    fn around(&self, c: [i32; 3]) -> u32 {
        let near = self.shape.solid.around(c);
        match self.dug {
            Some(dug) if !dug.cells.is_empty() => {
                let gone = |i: &u32| {
                    let i = *i as i32;
                    let n = [c[0] + i % 3 - 1, c[1] + i / 3 % 3 - 1, c[2] + i / 9 - 1];
                    near >> i & 1 != 0 && dug.has(self.shape, n)
                };
                (0..27).filter(gone).fold(near, |near, i| near & !(1 << i))
            }
            _ => near,
        }
    }
}

/// A touch or near touch in the target's hull space.
#[derive(Clone, Copy, Debug)]
pub struct Touch {
    /// Stable identity: ball cell and target feature. Lets the solver reuse last step's impulse.
    pub key: u64,
    pub point: DVec3,
    /// From target to ball.
    pub normal: DVec3,
    /// Negative when overlapping.
    pub gap: f64,
    /// The cell of the target that is touched, as an index into its grid.
    pub cell: u32,
}

impl Touch {
    /// The cell of the ball, as an index into its grid.
    pub fn ball(&self) -> u32 {
        (self.key >> 6) as u32
    }
}

/// Calls `emit(feature, normal, gap)` for each separate feature of `target` within `reach` of a ball.
#[inline]
pub fn ball_touches(
    target: Target,
    p: DVec3,
    radius: f64,
    reach: f64,
    mut emit: impl FnMut(u32, DVec3, f64),
) {
    let cell = p.floor();
    let c = [cell.x as i32, cell.y as i32, cell.z as i32];
    let dims = target.shape.solid.dims;
    if (0..3).any(|a| c[a] < 1 || c[a] >= dims[a] - 1) {
        return;
    }
    if !target.shape.near.get(c) {
        return;
    }
    let near = target.around(c);
    let low = p - cell;
    let solid = |i: usize| near >> i & 1 != 0;
    if solid(13) {
        if let Some((feature, normal, depth)) = way_out(target, c, low) {
            emit(feature, normal, -depth - radius);
        }
        return;
    }
    // Distance to the neighbour cell on each side: index 0 is the low side, 1 is this cell, 2 the high side.
    let to_side = |a: usize, side: usize| [low[a], 0.0, 1.0 - low[a]][side];
    const STRIDE: [usize; 3] = [1, 3, 9];
    let limit = radius + reach;
    for a in 0..3 {
        for side in [0, 2] {
            let i = 13 + STRIDE[a] * side - STRIDE[a];
            let d = to_side(a, side);
            if solid(i) && d < limit {
                let mut n = DVec3::ZERO;
                n[a] = 1.0 - side as f64;
                emit(i as u32, n, d - radius);
            }
        }
    }
    // An edge or corner only counts when nothing covers it; otherwise it is an interior seam.
    // Cells of the patch at offset -1 and +1 along x, y and z.
    const SIDES: [(usize, u32); 6] = [
        (12, 0o111_111_111),
        (14, 0o444_444_444),
        (10, 0o007_007_007),
        (16, 0o700_700_700),
        (4, 0o777),
        (22, 0o777 << 18),
    ];
    let mut rest = near & !(1 << 13);
    for (face, side) in SIDES {
        if solid(face) {
            rest &= !side;
        }
    }
    while rest != 0 {
        let i = rest.trailing_zeros() as usize;
        rest &= rest - 1;
        let side = [i % 3, i / 3 % 3, i / 9];
        // Faces are ruled out above, so a corner can only be covered by one of its three edges.
        let corner = side.iter().all(|&s| s != 1);
        if corner && (0..3).any(|a| solid(i + STRIDE[a] - STRIDE[a] * side[a])) {
            continue;
        }
        let away =
            DVec3::from_array([0, 1, 2].map(|a| to_side(a, side[a]) * (1.0 - side[a] as f64)));
        let d = away.length();
        if d < limit && d > 1e-9 {
            emit(i as u32, away / d, d - radius);
        }
    }
}

/// Shortest straight way from inside a solid cell to open space.
fn way_out(target: Target, c: [i32; 3], low: DVec3) -> Option<(u32, DVec3, f64)> {
    let mut best: Option<(u32, DVec3, f64)> = None;
    for a in 0..3 {
        for (side, sign) in [(0u32, -1), (1, 1)] {
            let first = if sign < 0 { low[a] } else { 1.0 - low[a] };
            for k in 1..=MAX_DEPTH {
                let depth = first + (k - 1) as f64;
                if best.is_some_and(|b| b.2 <= depth) {
                    break;
                }
                let mut n = c;
                n[a] += sign * k;
                if !target.solid(n) {
                    let mut normal = DVec3::ZERO;
                    normal[a] = sign as f64;
                    best = Some((27 + a as u32 * 2 + side, normal, depth));
                    break;
                }
            }
        }
    }
    best
}

fn index(dims: [i32; 3], c: [i32; 3]) -> u32 {
    ((c[2] * dims[1] + c[1]) * dims[0] + c[0]) as u32
}

pub fn cell_at(shape: &Shape, i: u32) -> [i32; 3] {
    let (i, [x, y, _]) = (i as i32, shape.solid.dims);
    [i % x, i / x % y, i / (x * y)]
}

/// Tests boxes of ball centres against the cells near a target.
struct Cull<'a> {
    target: &'a Shape,
    map: Rigid,
    /// Half extent of a box one block to each side, seen from the target.
    turned: DVec3,
}

impl<'a> Cull<'a> {
    fn new(target: &'a Shape, map: &Rigid) -> Self {
        let r = map.rot;
        Self {
            target,
            map: *map,
            turned: r.x_axis.abs() + r.y_axis.abs() + r.z_axis.abs(),
        }
    }

    /// Whether a ball centred within `half` of `centre` on every axis may touch after moving `travel`.
    #[inline]
    fn hits(&self, centre: DVec3, half: f64, travel: f64) -> bool {
        let centre = self.map.apply(centre);
        let half = self.turned * half + DVec3::splat(travel);
        let lo = ((centre - half) * 0.25).floor().as_ivec3().to_array();
        let hi = ((centre + half) * 0.25).floor().as_ivec3().to_array();
        self.target.coarse.any_in(lo, hi)
    }
}

/// Bricks of `balls` that could come within [`LOOKAHEAD`] of `target` after moving `travel`.
pub fn near_bricks(
    balls: &Shape,
    target: &Shape,
    map: &Rigid,
    travel: f64,
    from: Option<&[u32]>,
    out: &mut Vec<u32>,
) {
    out.clear();
    let cull = Cull::new(target, map);
    let half = BRICK as f64 / 2.0;
    let mut test = |i: u32| {
        if balls.brick_count[i as usize] != 0 {
            let corner = DVec3::from_array(balls.brick_at(i).map(|v| (v * BRICK) as f64));
            if cull.hits(corner + half, half - 0.5, travel) {
                out.push(i);
            }
        }
    };
    match from {
        Some(list) => list.iter().copied().for_each(&mut test),
        None => (0..balls.brick_count.len() as u32).for_each(&mut test),
    }
}

/// Adds all touches between the listed bricks and `target`.
pub fn touches(balls: &Shape, target: Target, map: &Rigid, bricks: &[u32], out: &mut Vec<Touch>) {
    let [nx, ny, _] = balls.solid.dims;
    let cull = Cull::new(target.shape, map);
    for &brick in bricks {
        let corner = balls.brick_at(brick).map(|v| v * BRICK);
        // Eighths of a brick: most of a brick near a surface is still too far from it.
        for part in 0..8 {
            let [bx, by, bz] = [
                corner[0] + (part & 1) * 4,
                corner[1] + (part >> 1 & 1) * 4,
                corner[2] + (part >> 2) * 4,
            ];
            let base = DVec3::new(bx as f64, by as f64, bz as f64);
            if !cull.hits(base + 2.0, 1.5, 0.0) {
                continue;
            }
            for z in bz..bz + 4 {
                for y in by..by + 4 {
                    let bits = balls.surface.byte(corner[0], y, z) >> (bx - corner[0]);
                    let mut bits = bits & 15;
                    if bits == 0 {
                        continue;
                    }
                    let start = DVec3::new(bx as f64 + 0.5, y as f64 + 0.5, z as f64 + 0.5);
                    let row = map.apply(start);
                    while bits != 0 {
                        let i = bits.trailing_zeros() as i32;
                        bits &= bits - 1;
                        let p = row + map.rot.x_axis * i as f64;
                        let id = ((z * ny + y) * nx + bx + i) as u64;
                        ball_touches(target, p, BALL, LOOKAHEAD, |feature, normal, gap| {
                            let mut c = p.floor().as_ivec3().to_array();
                            if feature < 27 {
                                let f = feature as i32;
                                c = [c[0] + f % 3 - 1, c[1] + f / 3 % 3 - 1, c[2] + f / 9 - 1];
                            }
                            out.push(Touch {
                                key: id << 6 | feature as u64,
                                point: p - normal * (BALL + gap * 0.5),
                                normal,
                                gap,
                                cell: index(target.shape.solid.dims, c),
                            });
                        });
                    }
                }
            }
        }
    }
}

/// Below this many touches nothing is dropped.
const KEEP_ALL: usize = 24;
/// Touches this close to the deepest one share the load with it, as do all that overlap.
const LEVEL: f64 = 0.02;

/// Keeps the touches that decide the motion, each with the number of blocks it stands for. For touches
/// with one normal the approach speed is linear in position, so stopping the outermost ones also stops
/// everything between them.
pub fn reduce(all: &[Touch]) -> Vec<(Touch, f64)> {
    if all.len() <= KEEP_ALL {
        let mut out: Vec<(Touch, f64)> = all.iter().map(|&t| (t, 1.0)).collect();
        out.sort_unstable_by_key(|t| t.0.key);
        return out;
    }
    // One bucket per normal direction, by the sign of each clearly non-zero component.
    let bucket = |n: DVec3| {
        let digit = |v: f64| (v > 0.35) as usize * 2 + (v.abs() <= 0.35) as usize;
        digit(n.x) + digit(n.y) * 3 + digit(n.z) * 9
    };
    let mut buckets: [Vec<u32>; 27] = Default::default();
    for (i, t) in all.iter().enumerate() {
        buckets[bucket(t.normal)].push(i as u32);
    }
    let mut kept: Vec<(u32, f64)> = Vec::new();
    let (mut gaps, mut us, mut vs) = (Vec::new(), Vec::new(), Vec::new());
    for ids in buckets.iter().filter(|b| !b.is_empty()) {
        // Flat arrays: the scans below are the hot part when whole decks touch.
        let n = all[ids[0] as usize].normal.abs();
        let (u, v) = if n.x >= n.y && n.x >= n.z {
            (DVec3::Y, DVec3::Z)
        } else if n.y >= n.z {
            (DVec3::Z, DVec3::X)
        } else {
            (DVec3::X, DVec3::Y)
        };
        gaps.clear();
        us.clear();
        vs.clear();
        for t in ids.iter().map(|&i| &all[i as usize]) {
            gaps.push(t.gap);
            us.push(t.point.dot(u));
            vs.push(t.point.dot(v));
        }
        // The deepest touch, then the outermost of the level ones, then the outermost of all.
        let deepest = gaps
            .iter()
            .fold(f64::INFINITY, |a, &b| if b < a { b } else { a });
        // Overlapping touches all carry load while blocks crush, however uneven the overlap is.
        let level = (deepest + LEVEL).max(0.0);
        let mut picked = vec![gaps.iter().position(|&g| g == deepest).unwrap()];
        for limit in [level, f64::INFINITY] {
            for (a, b) in OUTWARD {
                picked.push(farthest(&gaps, &us, &vs, limit, a, b));
            }
        }
        picked.sort_unstable();
        picked.dedup();
        let loaded = gaps.iter().filter(|&&g| g <= level).count();
        let bearing = picked.iter().filter(|&&i| gaps[i] <= level).count();
        let share = loaded as f64 / bearing as f64;
        kept.extend(
            picked
                .iter()
                .map(|&i| (ids[i], if gaps[i] <= level { share } else { 1.0 })),
        );
    }
    let mut out: Vec<(Touch, f64)> = kept.iter().map(|&(i, n)| (all[i as usize], n)).collect();
    out.sort_unstable_by_key(|t| t.0.key);
    out
}

/// Directions in which the outermost touches are kept.
const OUTWARD: [(f64, f64); 8] = [
    (1.0, 0.0),
    (0.0, 1.0),
    (1.0, 1.0),
    (1.0, -1.0),
    (-1.0, 0.0),
    (0.0, -1.0),
    (-1.0, -1.0),
    (-1.0, 1.0),
];

/// First index with the greatest `a * u + b * v` among touches no higher than `limit`.
fn farthest(gaps: &[f64], us: &[f64], vs: &[f64], limit: f64, a: f64, b: f64) -> usize {
    const LANES: usize = 8;
    let score = |i: usize| {
        if gaps[i] <= limit {
            a * us[i] + b * vs[i]
        } else {
            f64::NEG_INFINITY
        }
    };
    let mut best = [f64::NEG_INFINITY; LANES];
    let (whole, _) = gaps.as_chunks::<LANES>();
    for ((g, u), v) in whole
        .iter()
        .zip(us.as_chunks::<LANES>().0)
        .zip(vs.as_chunks::<LANES>().0)
    {
        for k in 0..LANES {
            let s = if g[k] <= limit {
                a * u[k] + b * v[k]
            } else {
                f64::NEG_INFINITY
            };
            best[k] = if s > best[k] { s } else { best[k] };
        }
    }
    let tail = (whole.len() * LANES..gaps.len()).map(score);
    let top = best
        .into_iter()
        .chain(tail)
        .fold(f64::NEG_INFINITY, |m, s| if s > m { s } else { m });
    (0..gaps.len()).find(|&i| score(i) == top).unwrap()
}
