//! Contact generation. Every surface block of one body acts as a ball of radius one half; the other
//! body is the exact union of its unit cubes. A ball has one clear closest point on that union, so
//! seams between coplanar blocks never produce a false normal.

use glam::{DMat3, DVec3, IVec3};

use crate::digest::digested;
use crate::grid::{BRICK, BitGrid, Shape};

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
    /// As large as the terrain, but memory is only taken where something was dug.
    gone: Option<BitGrid>,
    pub cells: Vec<[i32; 3]>,
    /// Smallest box around the cells.
    lo: IVec3,
    hi: IVec3,
}

impl Dug {
    pub fn add(&mut self, shape: &Shape, c: [i32; 3]) {
        let dims = shape.solid.dims;
        let gone = self.gone.take().filter(|g| g.dims == dims);
        let mut gone = gone.unwrap_or_else(|| BitGrid::new(dims));
        gone.set(c, true);
        self.gone = Some(gone);
        let at = IVec3::from_array(c);
        (self.lo, self.hi) = if self.cells.is_empty() {
            (at, at)
        } else {
            (self.lo.min(at), self.hi.max(at))
        };
        self.cells.push(c);
    }

    pub fn clear(&mut self) {
        for c in self.cells.drain(..) {
            self.gone.as_mut().unwrap().set(c, false);
        }
    }

    /// The dug ones among the 27 cells around `c`, in the order of [`BitGrid::around`].
    #[inline]
    fn around(&self, c: [i32; 3]) -> u32 {
        let at = IVec3::from_array(c);
        let far = at.cmplt(self.lo - 1).any() || at.cmpgt(self.hi + 1).any();
        match &self.gone {
            Some(gone) if !self.cells.is_empty() && !far => gone.around(c),
            _ => 0,
        }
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
        let gone = |d: &Dug| d.gone.as_ref().is_some_and(|g| g.get(c));
        self.shape.solid.get(c) && !self.dug.is_some_and(gone)
    }

    #[inline]
    fn around(&self, c: [i32; 3]) -> u32 {
        self.shape.solid.around(c) & !self.dug.map_or(0, |d| d.around(c))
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

digested!(Touch {
    key,
    point,
    normal,
    gap,
    cell
});

impl Touch {
    /// The cell of the ball, as an index into its grid.
    pub fn ball(&self) -> u32 {
        (self.key >> 6) as u32
    }
}

/// The cell a point lies in, if it is at least one cell inside the border. Checking the range first
/// makes truncation round down, which matters: without a rounding instruction, as on plain x86-64,
/// `floor` is a library call and the slowest part of the search.
#[inline]
fn cell_of(grid: &BitGrid, p: DVec3) -> Option<[i32; 3]> {
    let [x, y, z] = grid.dims.map(|d| (d - 1) as f64);
    let inside = p.x >= 1.0 && p.y >= 1.0 && p.z >= 1.0 && p.x < x && p.y < y && p.z < z;
    inside.then_some([p.x as i32, p.y as i32, p.z as i32])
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
    let Some(c) = cell_of(&target.shape.solid, p) else {
        return;
    };
    if !target.shape.near.get(c) {
        return;
    }
    let near = target.around(c);
    let low = p - DVec3::from_array(c.map(f64::from));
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
        let (lo, hi) = ((centre - half) * 0.25, (centre + half) * 0.25);
        if hi.x < 0.0 || hi.y < 0.0 || hi.z < 0.0 {
            return false;
        }
        // Truncation rounds up below zero, where the grid has nothing anyway.
        let lo = [lo.x as i32, lo.y as i32, lo.z as i32];
        let hi = [hi.x as i32, hi.y as i32, hi.z as i32];
        self.target.coarse.any_in(lo, hi)
    }
}

/// Which part of the surface a search looks at, if all of it would take too long.
#[derive(Clone, Copy)]
pub struct Sample {
    /// One block in so many, a power of two. They are spread evenly over a face in any direction.
    pub every: u32,
    /// One listed brick in so many.
    pub bricks: usize,
    /// Which of them: searches in turn see all.
    pub turn: u32,
}

impl Sample {
    pub const ALL: Self = Self {
        every: 1,
        bricks: 1,
        turn: 0,
    };

    /// How many blocks each one that is looked at stands for.
    pub fn weight(&self) -> f64 {
        self.every as f64 * self.bricks as f64
    }

    /// Bits of the eight blocks from `x` on along a row that are looked at.
    #[inline]
    fn row(&self, x: i32, y: i32, z: i32) -> u8 {
        let at = (x + 89 * y + 101 * z) as u32;
        // The first one is this many blocks on.
        let first = at.wrapping_add(self.turn.wrapping_mul(37)).wrapping_neg() & (self.every - 1);
        let bits = match self.every {
            1 => 0xff,
            2 => 0x55,
            4 => 0x11,
            _ => 1u32,
        };
        if first < 8 { (bits << first) as u8 } else { 0 }
    }
}

/// Bricks of `balls` that could come within [`LOOKAHEAD`] of `target` after moving `travel`, by rising
/// number.
pub fn near_bricks(
    balls: &Shape,
    target: &Shape,
    map: &Rigid,
    travel: f64,
    from: Option<(&[u32], Sample)>,
    out: &mut Vec<u32>,
) {
    out.clear();
    let cull = Cull::new(target, map);
    let half = BRICK as f64 / 2.0;
    let mut test = |i: u32, at: [i32; 3]| {
        if balls.brick_count[i as usize] != 0 {
            let corner = DVec3::from_array(at.map(|v| (v * BRICK) as f64));
            if cull.hits(corner + half, half - 0.5, travel) {
                out.push(i);
            }
        }
    };
    if let Some((list, sample)) = from {
        let first = sample.turn as usize % sample.bricks;
        let some = list.iter().skip(first).step_by(sample.bricks);
        return some.for_each(|&i| test(i, balls.brick_at(i)));
    }
    // Most of a large ship is far away, so boxes of bricks come first. A layer of them fits these masks.
    const MOST: i32 = 64;
    let dims = balls.brick_dims;
    let mut side = 4;
    while dims[0].max(dims[1]) > side * MOST {
        side *= 2;
    }
    let boxes = dims.map(|n| (n + side - 1) / side);
    let half = (side * BRICK) as f64 / 2.0;
    for bz in 0..boxes[2] {
        let mut open = [0u64; MOST as usize];
        for by in 0..boxes[1] {
            for bx in 0..boxes[0] {
                let corner = DVec3::from_array([bx, by, bz].map(|v| (v * side * BRICK) as f64));
                // The box ends where its outer bricks do. Rounding must not lose one of them.
                if cull.hits(corner + half, half - 0.49, travel) {
                    open[by as usize] |= 1 << bx;
                }
            }
        }
        if open == [0; MOST as usize] {
            continue;
        }
        for z in bz * side..dims[2].min((bz + 1) * side) {
            for y in 0..dims[1] {
                let mut row = open[(y / side) as usize];
                while row != 0 {
                    let first = row.trailing_zeros() as i32 * side;
                    row &= row - 1;
                    for x in first..dims[0].min(first + side) {
                        test(balls.brick_index([x, y, z]) as u32, [x, y, z]);
                    }
                }
            }
        }
    }
}

/// Whether one of the listed bricks could touch `target` after moving `travel`.
pub fn any_near(balls: &Shape, target: &Shape, map: &Rigid, travel: f64, bricks: &[u32]) -> bool {
    let cull = Cull::new(target, map);
    let half = BRICK as f64 / 2.0;
    bricks.iter().any(|&i| {
        let corner = DVec3::from_array(balls.brick_at(i).map(|v| (v * BRICK) as f64));
        cull.hits(corner + half, half - 0.5, travel)
    })
}

/// All numbers below `n` in an order in which any first few are spread evenly.
pub fn spread(n: usize) -> impl Iterator<Item = usize> {
    let gcd = |mut a: usize, mut b: usize| {
        while b != 0 {
            (a, b) = (b, a % b);
        }
        a
    };
    // Steps of the golden section never crowd.
    let near = n * 618 / 1000 + 1;
    let step = (near..).find(|&s| gcd(s, n.max(1)) == 1).unwrap();
    (0..n).map(move |i| i * step % n)
}

/// Adds the touches between the listed bricks and `target`, until there are `most` in `out`. Returns how
/// many bricks it looked at.
pub fn touches(
    balls: &Shape,
    target: Target,
    map: &Rigid,
    bricks: impl Iterator<Item = u32>,
    sample: Sample,
    most: usize,
    out: &mut Vec<Touch>,
) -> usize {
    let [nx, ny, _] = balls.solid.dims;
    let cull = Cull::new(target.shape, map);
    let mut looked = 0;
    for brick in bricks {
        if out.len() >= most {
            break;
        }
        looked += 1;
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
                    let bits = balls.surface.byte(corner[0], y, z) & sample.row(corner[0], y, z);
                    let bits = bits >> (bx - corner[0]);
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
                            if out.len() >= most {
                                return;
                            }
                            let mut c = cell_of(&target.shape.solid, p).unwrap();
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
    looked
}

/// Kinds of normals that [`direction`] tells apart.
pub const DIRECTIONS: usize = 27;

/// Number of a normal by the sign of each clearly non-zero component.
pub fn direction(n: DVec3) -> usize {
    let digit = |v: f64| (v > 0.35) as usize * 2 + (v.abs() <= 0.35) as usize;
    digit(n.x) + digit(n.y) * 3 + digit(n.z) * 9
}

/// Below this many touches nothing is dropped.
const KEEP_ALL: usize = 24;
/// Touches this close to the deepest one share the load with it, as do all that overlap.
const LEVEL: f64 = 0.02;

/// Reduces touches to few, reusing its memory.
#[derive(Default)]
pub struct Reducer {
    buckets: [Vec<u32>; DIRECTIONS],
    /// Flat arrays of one bucket: the scans over them are the hot part when whole decks touch.
    gaps: Vec<f64>,
    us: Vec<f64>,
    vs: Vec<f64>,
    out: Vec<(Touch, f64)>,
}

impl Reducer {
    /// Keeps the touches that decide the motion, each with the number of blocks it stands for, sorted by
    /// key. For touches with one normal the approach speed is linear in position, so stopping the
    /// outermost ones also stops everything between them.
    pub fn reduce(&mut self, all: &[Touch]) -> &[(Touch, f64)] {
        self.out.clear();
        if all.len() <= KEEP_ALL {
            self.out.extend(all.iter().map(|&t| (t, 1.0)));
            self.out.sort_unstable_by_key(|t| t.0.key);
            return &self.out;
        }
        self.buckets.iter_mut().for_each(Vec::clear);
        for (i, t) in all.iter().enumerate() {
            self.buckets[direction(t.normal)].push(i as u32);
        }
        let (gaps, us, vs) = (&mut self.gaps, &mut self.us, &mut self.vs);
        for ids in self.buckets.iter().filter(|b| !b.is_empty()) {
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
            let least = |a, &b| if b < a { b } else { a };
            let deepest = gaps.iter().fold(f64::INFINITY, least);
            // Overlapping touches all carry load while blocks crush, however uneven the overlap is.
            let level = (deepest + LEVEL).max(0.0);
            let mut picked = [0; 1 + 2 * OUTWARD.len()];
            picked[0] = gaps.iter().position(|&g| g == deepest).unwrap();
            let limits = [level, f64::INFINITY];
            let wanted = limits
                .iter()
                .flat_map(|l| OUTWARD.iter().map(move |d| (l, d)));
            for (slot, (&limit, &(a, b))) in picked[1..].iter_mut().zip(wanted) {
                *slot = farthest(gaps, us, vs, limit, a, b);
            }
            picked.sort_unstable();
            let first = |k: usize| k == 0 || picked[k] != picked[k - 1];
            let distinct = || (0..picked.len()).filter(|&k| first(k)).map(|k| picked[k]);
            let loaded = gaps.iter().filter(|&&g| g <= level).count();
            let bearing = distinct().filter(|&i| gaps[i] <= level).count();
            let share = loaded as f64 / bearing as f64;
            let weight = |i: usize| if gaps[i] <= level { share } else { 1.0 };
            self.out
                .extend(distinct().map(|i| (all[ids[i] as usize], weight(i))));
        }
        self.out.sort_unstable_by_key(|t| t.0.key);
        &self.out
    }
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
