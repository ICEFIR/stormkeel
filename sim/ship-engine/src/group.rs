//! A contact group: ships that could touch each other this tick, stepped together on one thread's
//! schedule with their own step length.
//!
//! A group shares nothing with other groups. Ships may move only as far as their *allowance*, which the
//! grouping took into account, and terrain is dug in a private overlay until the tick ends. If a group
//! would break either rule, or would crush more blocks than one tick may, it stops early: its clock
//! falls behind by the rest of the tick and nothing else is lost, neither speed nor energy nor damage.

use glam::DVec3;
use rayon::prelude::*;

use crate::body::{Body, Env};
use crate::contact::{Dug, LOOKAHEAD, Rigid, Target, Touch, cell_at, near_bricks, reduce, touches};
use crate::grid::{BRICK, Shape};
use crate::hull::Block;
use crate::solver::{self, Contact, FIXED, Impulse, Mover};
use crate::world::{MAX_SPEED, StepStats, TICK, Terrain};

/// Substep lengths are whole multiples of this fraction of a tick.
const SLICES: u32 = 128;
/// Substeps are never longer than a quarter tick.
const MAX_STEP: u32 = SLICES / 4;
/// Blocks that two surfaces may close in one substep. Below the contact look-ahead, so nothing tunnels.
const MAX_TRAVEL: f64 = 0.4;
/// Contacts are searched again once a pair has moved this far; until then the old ones are carried along.
const REUSE: f64 = LOOKAHEAD - MAX_TRAVEL;
/// Distance over which a block resists before it is gone. Strength times this is the energy it costs.
pub const CRUSH_DEPTH: f64 = 0.5;
/// Overlap that counts as crushing rather than resting.
const DEEP: f64 = 0.05;
/// Touches up to this gap bear load and may break once enough work was done on them.
const BEARING: f64 = 0.02;
/// Most blocks one pair may crush per tick.
pub const MAX_CRUSH: usize = 800;
/// Touches with a wider gap than this, and not about to close it, are left out of the solver.
const SKIP: f64 = 0.1;
/// Lists shorter than this are not worth splitting between threads.
const SPLIT: usize = 64;

/// A contact carried from substep to substep and from tick to tick.
#[derive(Clone, Copy)]
pub(crate) struct Held {
    pub touch: Touch,
    /// The contact point in the hull space of the body that supplied the ball.
    anchor: DVec3,
    /// Force along the solver axes. Not an impulse, because substeps vary in length.
    pub force: Impulse,
    /// Blocks that share this contact's load.
    blocks: f64,
}

/// What a pair of bodies remembers. A pair at rest searches nothing at all.
pub(crate) struct PairState {
    /// Bricks of `a` that could touch `b`, good for `slack` more blocks of travel.
    pub bricks: Vec<u32>,
    pub slack: f64,
    /// The bricks among them that matter for the next `margin` blocks of travel.
    active: Vec<u32>,
    margin: f64,
    /// Sorted by touch key.
    pub held: Vec<Held>,
    /// Blocks the surfaces may have moved since `held` was searched.
    pub travel: f64,
    /// Bearing touches from the last search as (gap, ball cell, target cell), deepest first.
    bearing: Vec<(f64, u32, u32)>,
    /// Energy spent on crushing that has not yet paid for a whole block. Negative when a block had to go
    /// before it was paid for.
    pub work: f64,
}

impl Default for PairState {
    fn default() -> Self {
        Self {
            bricks: Vec::new(),
            slack: f64::NEG_INFINITY,
            active: Vec::new(),
            margin: f64::NEG_INFINITY,
            held: Vec::new(),
            travel: f64::INFINITY,
            bearing: Vec::new(),
            work: 0.0,
        }
    }
}

pub(crate) struct Pair {
    pub ids: (usize, usize),
    /// Indices within the group: balls come from `a`, cubes from `b`.
    pub a: usize,
    pub b: usize,
    pub state: PairState,
}

/// Where the energy that contacts took from the ships went, in joules.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Ledger {
    /// Spent on blocks that gave way.
    pub crushing: f64,
    /// Price of the blocks that broke: strength times [`CRUSH_DEPTH`].
    pub broken: f64,
    /// Lost to friction and to touches too soft to break anything.
    pub heat: f64,
    /// Carried off as motion of the broken blocks.
    pub debris: f64,
}

impl std::ops::AddAssign for Ledger {
    fn add_assign(&mut self, other: Self) {
        self.crushing += other.crushing;
        self.broken += other.broken;
        self.heat += other.heat;
        self.debris += other.debris;
    }
}

#[derive(Default)]
pub(crate) struct Group {
    pub ids: Vec<usize>,
    /// Boxed so that moving a ship in and out of a group moves one pointer.
    #[expect(clippy::vec_box)]
    pub bodies: Vec<Box<Body>>,
    /// Blocks each body may move, rim included, before it could meet a ship of another group.
    pub allowance: Vec<f64>,
    /// How far each body went and how far its rim turned.
    pub moved: Vec<(DVec3, f64)>,
    pub pairs: Vec<Pair>,
    pub stats: StepStats,
    pub ledger: Ledger,
    pub dug: Dug,
    /// Crushed ship blocks with the slot of their ship.
    pub crushed: Vec<(usize, Block)>,
}

/// Speed that gravity and similar forces may add within a tick.
pub(crate) fn spare(env: &Env) -> f64 {
    env.gravity * TICK
}

fn step_time(slices: u32) -> f64 {
    TICK * slices as f64 / SLICES as f64
}

impl Group {
    pub fn step(&mut self, env: &Env, terrain: &Terrain, parallel: bool) {
        for b in &mut self.bodies {
            b.gather_engines();
        }
        self.moved = vec![(DVec3::ZERO, 0.0); self.bodies.len()];
        let mut used = vec![0.0; self.bodies.len()];
        let mut crushed = vec![0; self.pairs.len()];
        let mut left = SLICES;
        while left > 0 {
            self.search(env, terrain, parallel);
            let slices = self.next_step(env).min(left);
            let h = step_time(slices);
            let room = |(i, b): (usize, &Body)| {
                used[i] + (b.vel.length() + b.rim_speed() + spare(env)) * h <= self.allowance[i]
            };
            if !self.bodies.iter().map(|b| &**b).enumerate().all(room) {
                break;
            }
            left -= slices;
            self.substep(env, terrain, h);
            for (used, b) in used.iter_mut().zip(&self.bodies) {
                *used += (b.vel.length() + b.rim_speed()) * h;
            }
            self.stats.substeps += 1;
            if env.crushing && self.crush(terrain, &mut crushed) {
                break;
            }
        }
        self.stats.held_back = left as f64 / SLICES as f64;
        for b in &mut self.bodies {
            (b.force, b.torque) = (DVec3::ZERO, DVec3::ZERO);
        }
    }

    /// Brings brick lists and contacts up to date.
    fn search(&mut self, env: &Env, terrain: &Terrain, parallel: bool) {
        let (bodies, dug) = (&self.bodies, &self.dug);
        let work = |p: &mut Pair| {
            let bound = p.speed_bound(bodies) + spare(env);
            let step = bound * step_time(MAX_STEP);
            if p.state.slack < step {
                p.find_bricks(bodies, terrain, bound * TICK * 1.25);
            }
            if p.state.bricks.is_empty() {
                p.state.held.clear();
                p.state.bearing.clear();
                p.state.active.clear();
                (p.state.travel, p.state.margin) = (f64::INFINITY, f64::NEG_INFINITY);
                0
            } else if p.state.travel > REUSE || p.state.margin < step {
                p.search(bodies, terrain, dug, REUSE + 3.0 * step, parallel)
            } else {
                0
            }
        };
        self.stats.touches += if parallel && self.pairs.len() > 1 {
            self.pairs.par_iter_mut().map(work).sum::<u64>()
        } else {
            self.pairs.iter_mut().map(work).sum::<u64>()
        };
    }

    /// The longest step in which nothing near moves past the look-ahead.
    fn next_step(&self, env: &Env) -> u32 {
        let fits = |p: &Pair| {
            let mut slices = MAX_STEP;
            if !p.state.active.is_empty() {
                let speed = p.near_speed(&self.bodies) + spare(env);
                while slices > 1 && speed * step_time(slices) > MAX_TRAVEL {
                    slices /= 2;
                }
            }
            slices
        };
        self.pairs.iter().map(fits).min().unwrap_or(MAX_STEP)
    }

    fn substep(&mut self, env: &Env, terrain: &Terrain, h: f64) {
        let before: Vec<DVec3> = self.bodies.iter().map(|b| b.vel).collect();
        for b in &mut self.bodies {
            b.push_velocity(env, h);
            b.vel = b.vel.clamp_length_max(MAX_SPEED);
        }
        let mover = |b: &Body| Mover {
            vel: b.vel,
            spin: b.spin,
            inv_mass: 1.0 / b.mass(),
            inv_inertia: b.inv_world_inertia(),
        };
        let mut movers: Vec<Mover> = self.bodies.iter().map(|b| mover(b)).collect();
        let mut touching = vec![false; self.bodies.len()];
        let mut contacts = Vec::new();
        let mut owners = Vec::new();
        for (at, p) in self.pairs.iter_mut().enumerate() {
            if p.state.held.is_empty() {
                continue;
            }
            let own = self.bodies[p.a].frame();
            let frame = self.bodies.get(p.b).map_or(terrain.frame(), |b| b.frame());
            let centre = self.bodies.get(p.b).map_or(DVec3::ZERO, |b| b.pos);
            let (a, b) = (&self.bodies[p.a], self.bodies.get(p.b).map(|b| &**b));
            for (i, held) in p.state.held.iter_mut().enumerate() {
                let (on_a, on_b) = (own.apply(held.anchor), frame.apply(held.touch.point));
                let normal = frame.rot * held.touch.normal;
                let gap = held.touch.gap + (on_a - on_b).dot(normal);
                // Touches that are far from closing within the step have no say in it.
                let slip = a.velocity_at(on_a) - b.map_or(DVec3::ZERO, |b| b.velocity_at(on_b));
                if gap > SKIP + 2.0 * h * (-slip.dot(normal)).max(0.0) {
                    held.force = [0.0; 3];
                    continue;
                }
                let strength = if env.crushing {
                    let hull = &self.bodies[p.a].hull;
                    let own = hull.strength(cell_at(&hull.shape, held.touch.ball()));
                    let other = self.bodies.get(p.b).map_or(terrain.strength, |b| {
                        b.hull.strength(cell_at(&b.hull.shape, held.touch.cell))
                    });
                    own.min(other) * held.blocks
                } else {
                    f64::INFINITY
                };
                let point = (on_a + on_b) * 0.5;
                contacts.push(Contact::new(
                    &movers,
                    (p.a, p.b),
                    point - self.bodies[p.a].pos,
                    point - centre,
                    normal,
                    gap,
                    held.force,
                    strength,
                    h,
                ));
                owners.push((at, i));
                touching[p.a] = true;
                if let Some(b) = touching.get_mut(p.b) {
                    *b = true;
                }
            }
        }
        self.stats.contacts += contacts.len() as u64;
        solver::solve(&mut contacts, &mut movers, env.friction, h);
        let mut moved = Vec::with_capacity(movers.len());
        for (i, b) in self.bodies.iter_mut().enumerate() {
            (b.vel, b.spin) = (movers[i].vel, movers[i].spin);
            // Without contact the mean of old and new speed makes a constant pull exact.
            let linear = if touching[i] {
                b.vel
            } else {
                (before[i] + b.vel) * 0.5
            };
            b.move_by(linear, h);
            moved.push(linear * h);
            self.moved[i].0 += linear * h;
            self.moved[i].1 += b.rim_speed() * h;
            (movers[i].spin, movers[i].inv_inertia) = (b.spin, b.inv_world_inertia());
        }
        for p in &mut self.pairs {
            let bound = p.speed_bound(&self.bodies) * h;
            p.state.slack -= bound;
            p.state.margin -= bound;
            if !p.state.active.is_empty() {
                p.state.travel += p.near_speed(&self.bodies) * h;
            }
        }
        solver::relax(&mut contacts, &mut movers, &moved, env.friction, h);
        for (b, m) in self.bodies.iter_mut().zip(&movers) {
            (b.vel, b.spin) = (m.vel, m.spin);
        }
        for (c, &(at, i)) in contacts.iter().zip(&owners) {
            let state = &mut self.pairs[at].state;
            state.held[i].force = c.impulse.map(|v| v / h);
            let (normal, friction, gave_way) = c.absorbed(&movers);
            self.ledger.heat += friction;
            if gave_way {
                self.ledger.crushing += normal;
                state.work += normal;
            } else {
                self.ledger.heat += normal;
            }
        }
    }

    /// Breaks overlapping blocks as far as the work done on them pays for it. Returns whether some pair
    /// reached its limit for this tick.
    fn crush(&mut self, terrain: &Terrain, crushed: &mut [usize]) -> bool {
        let mut hit = vec![false; self.bodies.len()];
        let mut new_brick = vec![false; self.bodies.len()];
        let (mut any, mut full) = (false, false);
        for (p, count) in self.pairs.iter_mut().zip(crushed) {
            // Overlap alone is no reason to look: resting blocks have no work done on them.
            let sunk = p.state.bearing.first().is_some_and(|d| d.0 < -DEEP);
            if p.state.bearing.is_empty() || !sunk && p.state.work <= 0.0 {
                continue;
            }
            let bearing = std::mem::take(&mut p.state.bearing);
            // Overlap changes with every step, so look again before the next one.
            p.state.travel = f64::INFINITY;
            for (gap, ball, cell) in bearing {
                let hull = &self.bodies[p.a].hull;
                let ball_cell = cell_at(&hull.shape, ball);
                let (target_cell, there) = match self.bodies.get(p.b) {
                    Some(b) => {
                        let c = cell_at(&b.hull.shape, cell);
                        (c, b.hull.shape.solid.get(c))
                    }
                    None => {
                        let c = cell_at(&terrain.shape, cell);
                        (c, target(&self.bodies, p.b, terrain, &self.dug).solid(c))
                    }
                };
                if !there || !hull.shape.solid.get(ball_cell) {
                    continue;
                }
                let own = hull.strength(ball_cell);
                let other = self
                    .bodies
                    .get(p.b)
                    .map_or(terrain.strength, |b| b.hull.strength(target_cell));
                let price = own.min(other) * CRUSH_DEPTH;
                // A block pushed in past its middle has to go even if that leaves a debt.
                if p.state.work < price && gap > -CRUSH_DEPTH {
                    break;
                }
                // The weaker block goes; between equals the position decides, so both ships suffer.
                let coin = (ball ^ cell).count_ones() % 2 == 0;
                let victim = if own < other || (own == other && coin) {
                    Some((p.a, ball_cell))
                } else if p.b != FIXED {
                    Some((p.b, target_cell))
                } else {
                    None
                };
                match victim {
                    Some((i, c)) => {
                        // The last block stays, so that the body keeps a mass.
                        if self.bodies[i].hull.blocks < 2 {
                            continue;
                        }
                        let (block, first) = self.bodies[i].hull.crush(c);
                        self.crushed.push((self.ids[i], block.unwrap()));
                        hit[i] = true;
                        new_brick[i] |= first;
                    }
                    None => self.dug.add(&terrain.shape, target_cell),
                }
                any = true;
                p.state.work -= price;
                self.ledger.broken += price;
                *count += 1;
                if *count >= MAX_CRUSH {
                    full = true;
                    break;
                }
            }
        }
        if !any {
            return false;
        }
        for (b, _) in self.bodies.iter_mut().zip(&hit).filter(|(_, hit)| **hit) {
            let energy = b.kinetic_energy();
            b.after_damage();
            self.ledger.debris += energy - b.kinetic_energy();
        }
        for p in &mut self.pairs {
            let hull = &self.bodies[p.a].hull;
            let target = target(&self.bodies, p.b, terrain, &self.dug);
            p.state.held.retain(|h| {
                hull.shape.solid.get(cell_at(&hull.shape, h.touch.ball()))
                    && target.solid(cell_at(target.shape, h.touch.cell))
            });
            if new_brick[p.a] {
                p.state.slack = f64::NEG_INFINITY;
                p.state.travel = f64::INFINITY;
            }
        }
        full
    }
}

fn target<'w>(bodies: &'w [Box<Body>], b: usize, terrain: &'w Terrain, dug: &'w Dug) -> Target<'w> {
    match bodies.get(b) {
        Some(b) => Target::from(&b.hull.shape),
        None => Target {
            shape: &terrain.shape,
            dug: Some(dug),
        },
    }
}

/// Map from the balls' hull space into the target's, and the target. Without `b` that is the terrain.
pub(crate) fn relative<'w>(
    a: &Body,
    b: Option<&'w Body>,
    terrain: &'w Terrain,
) -> (Rigid, &'w Shape) {
    let (frame, shape) = b.map_or((terrain.frame(), &terrain.shape), |b| {
        (b.frame(), &b.hull.shape)
    });
    (a.frame().relative_to(&frame), shape)
}

impl Pair {
    fn sides<'w>(&self, bodies: &'w [Box<Body>]) -> (&'w Body, Option<&'w Body>) {
        (&bodies[self.a], bodies.get(self.b).map(|b| &**b))
    }

    fn find_bricks(&mut self, bodies: &[Box<Body>], terrain: &Terrain, travel: f64) {
        let (a, b) = self.sides(bodies);
        self.state.find_bricks(a, b, terrain, travel);
    }

    /// Searches contacts afresh, keeping the force of those that were there before. Returns how many
    /// touches there were before reduction.
    fn search(
        &mut self,
        bodies: &[Box<Body>],
        terrain: &Terrain,
        dug: &Dug,
        margin: f64,
        parallel: bool,
    ) -> u64 {
        let (a, b) = self.sides(bodies);
        let (map, shape) = relative(a, b, terrain);
        let balls = &a.hull.shape;
        let state = &mut self.state;
        near_bricks(
            balls,
            shape,
            &map,
            margin,
            Some(&state.bricks),
            &mut state.active,
        );
        state.margin = margin;
        let target = target(bodies, self.b, terrain, dug);
        let mut found = Vec::new();
        if parallel && state.active.len() > SPLIT {
            // Chunks come back in list order, so the result is the same as from one thread.
            let part = |bricks: &[u32]| {
                let mut out = Vec::new();
                touches(balls, target, &map, bricks, &mut out);
                out
            };
            let parts: Vec<Vec<Touch>> = state.active.par_chunks(SPLIT / 2).map(part).collect();
            found.extend(parts.into_iter().flatten());
        } else {
            touches(balls, target, &map, &state.active, &mut found);
        }
        let old = std::mem::take(&mut state.held);
        state
            .held
            .extend(reduce(&found).into_iter().map(|(touch, blocks)| {
                let before = old.binary_search_by_key(&touch.key, |h| h.touch.key);
                Held {
                    touch,
                    anchor: map.invert(touch.point),
                    force: before.map_or([0.0; 3], |i| old[i].force),
                    blocks,
                }
            }));
        state.travel = 0.0;
        state.bearing.clear();
        let bearing = found.iter().filter(|t| t.gap < BEARING);
        state
            .bearing
            .extend(bearing.map(|t| (t.gap, t.ball(), t.cell)));
        state
            .bearing
            .sort_unstable_by(|x, y| x.0.total_cmp(&y.0).then((x.1, x.2).cmp(&(y.1, y.2))));
        found.len() as u64
    }

    /// Bound on the closing speed of any two points of the pair.
    fn speed_bound(&self, bodies: &[Box<Body>]) -> f64 {
        let (a, b) = self.sides(bodies);
        let (vel, rim) = b.map_or((DVec3::ZERO, 0.0), |b| (b.vel, b.rim_speed()));
        (a.vel - vel).length() + a.rim_speed() + rim
    }

    /// The same bound over the active bricks only. A long ship turns fast at its ends, but only the part
    /// near the other body limits the substep.
    fn near_speed(&self, bodies: &[Box<Body>]) -> f64 {
        let (a, b) = self.sides(bodies);
        let (vel, spin, centre) = b.map_or_else(Default::default, |b| (b.vel, b.spin, b.pos));
        let frame = a.frame();
        // Speed difference at p is `base + turn x p`.
        let turn = a.spin - spin;
        let base = a.vel - vel - a.spin.cross(a.pos) + spin.cross(centre);
        let half = BRICK as f64 / 2.0;
        let at = |&i: &u32| {
            let corner = DVec3::from_array(a.hull.shape.brick_at(i).map(|v| (v * BRICK) as f64));
            (base + turn.cross(frame.apply(corner + half))).length_squared()
        };
        let fastest = self
            .state
            .active
            .iter()
            .map(at)
            .fold(0.0, |m, s| if s > m { s } else { m });
        fastest.sqrt() + turn.length() * half * 1.7321
    }
}

impl PairState {
    /// Makes the next substep search again, because blocks changed. A brick that got its first surface
    /// block is missing from the brick list too.
    pub fn expire(&mut self, new_brick: bool) {
        if new_brick {
            self.slack = f64::NEG_INFINITY;
        }
        self.travel = f64::INFINITY;
        self.held.clear();
    }

    pub fn find_bricks(&mut self, a: &Body, b: Option<&Body>, terrain: &Terrain, travel: f64) {
        let (map, target) = relative(a, b, terrain);
        let mut bricks = std::mem::take(&mut self.bricks);
        near_bricks(&a.hull.shape, target, &map, travel, None, &mut bricks);
        self.bricks = bricks;
        self.slack = travel;
        // The active list was cut from the old one.
        self.margin = f64::NEG_INFINITY;
    }
}
