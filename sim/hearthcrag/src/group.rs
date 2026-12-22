//! A contact group: ships that could touch each other this tick, stepped together on one thread's
//! schedule with their own step length.
//!
//! A group shares nothing with other groups. Ships may move only as far as their *allowance*, which the
//! grouping took into account, and terrain is dug in a private overlay until the tick ends. If a group
//! would break either rule, or would crush more blocks than one tick may, it stops early: its clock
//! falls behind by the rest of the tick and nothing else is lost, neither speed nor energy nor damage.

use std::cell::RefCell;
use std::panic::{AssertUnwindSafe, catch_unwind};

use glam::DVec3;
use rayon::prelude::*;

use crate::body::{Body, Env};
use crate::contact::{
    Dug, LOOKAHEAD, Reducer, Rigid, Target, Touch, any_near, cell_at, near_bricks, touches,
};
use crate::grid::{BRICK, Shape};
use crate::hull::Block;
use crate::solver::{Contact, EXACT, FIXED, Impulse, Mover, ROUGH, Solver};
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
/// Overlap left alone, in blocks, so that resting contacts stay in contact.
const SLOP: f64 = 0.005;
/// Share of the overlap pushed out per substep, and the fastest push, m/s.
const PUSH_SHARE: f64 = 0.2;
const MAX_PUSH: f64 = 4.0;
/// Blocks that unsolved contacts may close in one substep before the group sticks together instead.
const MAX_INTRUSION: f64 = 0.002;
/// Times a tick may redo a step because an impact was faster than expected.
const MAX_RETRIES: u32 = 24;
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
    /// Speed at which overlap is being pushed apart, and the force that took last time.
    push: f64,
    push_force: f64,
    /// Blocks that share this contact's load.
    blocks: f64,
}

/// What a pair of bodies remembers. A pair at rest searches nothing at all.
pub(crate) struct PairState {
    /// Bricks of `a` that could touch `b`, good for `slack` more blocks of travel.
    pub bricks: Vec<u32>,
    pub slack: f64,
    /// Whether the two ships could meet this tick.
    pub meets: bool,
    /// The bricks among them that matter for the next `margin` blocks of travel.
    active: Vec<u32>,
    margin: f64,
    /// Sorted by touch key.
    pub held: Vec<Held>,
    /// The contacts before those, kept for its memory.
    old: Vec<Held>,
    /// Blocks the surfaces may have moved since `held` was searched.
    pub travel: f64,
    /// Bearing touches from the last search as (gap, ball cell, target cell), deepest first.
    bearing: Vec<(f64, u32, u32)>,
    /// Energy spent on crushing that has not yet paid for a whole block. Negative when a block had to go
    /// before it was paid for.
    pub work: f64,
    /// Blocks gave way since the two last came into contact.
    dented: bool,
}

impl Default for PairState {
    fn default() -> Self {
        Self {
            bricks: Vec::new(),
            slack: f64::NEG_INFINITY,
            meets: false,
            active: Vec::new(),
            margin: f64::NEG_INFINITY,
            held: Vec::new(),
            old: Vec::new(),
            travel: f64::INFINITY,
            bearing: Vec::new(),
            work: 0.0,
            dented: false,
        }
    }
}

pub(crate) struct Pair {
    /// Ids of the bodies, [`GROUND`] for the terrain.
    pub ids: (u64, u64),
    /// Indices within the group: balls come from `a`, cubes from `b`.
    pub a: usize,
    pub b: usize,
    pub state: PairState,
    /// Closing speeds to expect this tick, for any two points and for the active bricks.
    pub braced: (f64, f64),
}

/// The terrain's id in pairs. No ship may use it.
pub const GROUND: u64 = u64::MAX;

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
    /// Bodies by slot, in order of their ids.
    pub slots: Vec<usize>,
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
    /// Crushed ship blocks with the index of their ship.
    pub crushed: Vec<(usize, Block)>,
    work: Buffers,
}

/// Memory reused from step to step and from tick to tick.
#[derive(Default)]
struct Buffers {
    solver: Solver,
    contacts: Vec<Contact>,
    /// Pair and held contact behind each solver contact.
    owners: Vec<(usize, usize)>,
    pushes: Vec<Contact>,
    pushed: Vec<(usize, usize)>,
    movers: Vec<Mover>,
    /// Velocities before the substep.
    before: Vec<(DVec3, DVec3)>,
    shift: Vec<DVec3>,
    centres: Vec<DVec3>,
    touching: Vec<bool>,
    used: Vec<f64>,
    crushed: Vec<usize>,
    /// Which bodies lost blocks in this substep, and which show a brick for the first time.
    hit: Vec<bool>,
    new_brick: Vec<bool>,
}

thread_local! {
    /// Touches of the search at hand, before and during reduction.
    static SEARCH: RefCell<(Vec<Touch>, Reducer)> = RefCell::default();
}

/// Speed that gravity and similar forces may add within a tick.
pub(crate) fn spare(env: &Env) -> f64 {
    env.gravity * TICK
}

fn step_time(slices: u32) -> f64 {
    TICK * slices as f64 / SLICES as f64
}

impl Group {
    /// Empties the group but keeps its memory.
    pub fn reset(&mut self) {
        self.slots.clear();
        self.bodies.clear();
        self.allowance.clear();
        self.moved.clear();
        self.pairs.clear();
        self.stats = StepStats::default();
        self.ledger = Ledger::default();
        self.dug.clear();
        self.crushed.clear();
    }

    /// Advances one tick. If a ship comes out with a broken state, the group stays where it was.
    pub fn step(&mut self, env: &Env, terrain: &Terrain, parallel: bool) {
        self.bodies.iter_mut().for_each(|b| b.mark_sound());
        // A panic in here is a bug, but it must not take the ships with it.
        let run = AssertUnwindSafe(|| self.advance(env, terrain, parallel));
        let panicked = catch_unwind(run).is_err();
        if panicked || !self.bodies.iter().all(|b| b.is_finite()) {
            self.bodies.iter_mut().for_each(|b| b.recover());
            self.moved.clear();
            self.moved.resize(self.bodies.len(), (DVec3::ZERO, 0.0));
            self.pairs.iter_mut().for_each(|p| p.state.expire(true));
            self.stats.faults += 1;
        }
        for b in &mut self.bodies {
            (b.force, b.torque) = (DVec3::ZERO, DVec3::ZERO);
        }
    }

    fn advance(&mut self, env: &Env, terrain: &Terrain, parallel: bool) {
        for b in &mut self.bodies {
            b.gather_engines();
            b.braced = 0.0;
        }
        let n = self.bodies.len();
        self.moved.resize(n, (DVec3::ZERO, 0.0));
        self.work.used.clear();
        self.work.used.resize(n, 0.0);
        self.work.crushed.clear();
        self.work.crushed.resize(self.pairs.len(), 0);
        let mut left = SLICES;
        let mut retries = 0;
        while left > 0 {
            self.search(env, terrain, parallel);
            let slices = self.next_step(env).min(left);
            let h = step_time(slices);
            let room = |(i, b): (usize, &Body)| {
                let speed = (b.vel.length() + b.rim_speed()).max(b.braced);
                self.work.used[i] + (speed + spare(env)) * h <= self.allowance[i]
            };
            if !self.bodies.iter().map(|b| &**b).enumerate().all(room) {
                break;
            }
            if !self.substep(env, terrain, h) {
                // An impact threw a body further than was searched for. The step was not taken; the
                // speeds it would have led to are known now, so search wider and step shorter.
                retries += 1;
                if retries > MAX_RETRIES {
                    break;
                }
                continue;
            }
            left -= slices;
            self.stats.substeps += 1;
            if env.crushing && self.crush(terrain) {
                break;
            }
        }
        self.stats.held_back = left as f64 / SLICES as f64;
        if left == 0 {
            self.bodies.iter_mut().for_each(|b| b.braced = 0.0);
        }
    }

    /// Brings brick lists and contacts up to date.
    fn search(&mut self, env: &Env, terrain: &Terrain, parallel: bool) {
        let (bodies, dug) = (&self.bodies, &self.dug);
        let work = |p: &mut Pair| {
            let bound = p.speed_bound(bodies).max(p.braced.0) + spare(env);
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
                let speed = p.near_speed(&self.bodies).max(p.braced.1) + spare(env);
                while slices > 1 && speed * step_time(slices) > MAX_TRAVEL {
                    slices /= 2;
                }
            }
            slices
        };
        self.pairs.iter().map(fits).min().unwrap_or(MAX_STEP)
    }

    /// Takes one substep, or returns false and changes nothing but the expected speeds.
    fn substep(&mut self, env: &Env, terrain: &Terrain, h: f64) -> bool {
        let work = &mut self.work;
        work.before.clear();
        work.before
            .extend(self.bodies.iter().map(|b| (b.vel, b.spin)));
        for b in &mut self.bodies {
            b.push_velocity(env, h);
            b.vel = b.vel.clamp_length_max(MAX_SPEED);
        }
        work.movers.clear();
        work.movers.extend(self.bodies.iter().map(|b| Mover {
            vel: b.vel,
            spin: b.spin,
            mass: b.mass(),
            inertia: b.world_inertia(),
            inv_inertia: b.inv_world_inertia(),
        }));
        work.touching.clear();
        work.touching.resize(self.bodies.len(), false);
        work.contacts.clear();
        work.owners.clear();
        work.pushes.clear();
        work.pushed.clear();
        for (at, p) in self.pairs.iter_mut().enumerate() {
            if p.state.held.is_empty() {
                continue;
            }
            let (a, b) = (&*self.bodies[p.a], self.bodies.get(p.b).map(|b| &**b));
            let own = a.frame();
            let frame = b.map_or(terrain.frame(), |b| b.frame());
            let centre = b.map_or(DVec3::ZERO, |b| b.pos);
            for (i, held) in p.state.held.iter_mut().enumerate() {
                let (on_a, on_b) = (own.apply(held.anchor), frame.apply(held.touch.point));
                let normal = frame.rot * held.touch.normal;
                let gap = held.touch.gap + (on_a - on_b).dot(normal);
                let strength = if env.crushing {
                    let hull = &a.hull;
                    let own = hull.strength(cell_at(&hull.shape, held.touch.ball()));
                    let other = b.map_or(terrain.strength, |b| {
                        b.hull.strength(cell_at(&b.hull.shape, held.touch.cell))
                    });
                    own.min(other) * held.blocks
                } else {
                    f64::INFINITY
                };
                let point = (on_a + on_b) * 0.5;
                work.contacts.push(Contact::new(
                    &work.movers,
                    (p.a, p.b),
                    (point - a.pos, point - centre),
                    normal,
                    -gap.max(0.0) / h,
                    strength * h,
                    held.force.map(|f| f * h),
                ));
                work.owners.push((at, i));
                // Overlap is pushed apart in a separate pass that leaves no speed behind.
                // Overlap that crushing made is a dent, not an error: springing back would lift the ship
                // for free and leave it standing on a few points that crush in turn.
                held.push = if p.state.dented {
                    0.0
                } else {
                    ((-gap - SLOP) * PUSH_SHARE / h).clamp(0.0, MAX_PUSH)
                };
                work.touching[p.a] = true;
                if let Some(b) = work.touching.get_mut(p.b) {
                    *b = true;
                }
            }
        }
        work.centres.clear();
        work.centres.extend(self.bodies.iter().map(|b| b.pos));
        let tolerance = MAX_INTRUSION / h;
        let outcome = work.solver.solve(
            &mut work.contacts,
            &mut work.movers,
            &work.centres,
            env.friction,
            EXACT,
            tolerance,
        );

        let pairs = &self.pairs;
        let push = |&(at, i): &(usize, usize)| pairs[at].state.held[i].push;
        let sunk = |(c, owner)| push(owner) > 0.0 && !Contact::gave_way(c);
        if work.contacts.iter().zip(&work.owners).any(sunk) {
            for (c, owner) in work.contacts.iter().zip(&work.owners) {
                let (at, i) = *owner;
                let floor = if c.gave_way() {
                    f64::NEG_INFINITY
                } else {
                    push(owner)
                };
                if floor.is_finite() {
                    // Contacts that are apart may close by what is left of their gap.
                    let floor = if floor > 0.0 { floor } else { c.floor };
                    let normal = c.axes.x_axis;
                    let arms = (c.ra, c.rb);
                    let ends = (c.a, c.b);
                    let guess = [pairs[at].state.held[i].push_force * h, 0.0, 0.0];
                    let movers = &work.movers;
                    let new = Contact::new(movers, ends, arms, normal, floor, c.limit, guess);
                    work.pushes.push(new);
                    work.pushed.push((at, i));
                }
            }
            let (pushes, movers) = (&mut work.pushes, &mut work.movers);
            let pushed = work
                .solver
                .solve(pushes, movers, &work.centres, 0.0, ROUGH, tolerance);
            self.stats.newton_steps += pushed.newton_steps;
        }

        for (b, m) in self.bodies.iter_mut().zip(&work.movers) {
            (b.vel, b.spin) = (m.vel, m.spin);
        }
        if !Self::is_covered(
            &mut self.bodies,
            &mut self.pairs,
            &work.used,
            &self.allowance,
            h,
        ) {
            for (b, before) in self.bodies.iter_mut().zip(&work.before) {
                (b.vel, b.spin) = *before;
            }
            return false;
        }
        self.stats.stuck += outcome.stuck;
        self.stats.residual = self.stats.residual.max(outcome.residual);
        self.stats.newton_steps += outcome.newton_steps;
        self.stats.contacts += work.contacts.len() as u64;
        work.shift.clear();
        for (i, b) in self.bodies.iter_mut().enumerate() {
            // Without contact the mean of old and new speed makes a constant pull exact.
            let linear = if work.touching[i] {
                b.vel
            } else {
                (work.before[i].0 + b.vel) * 0.5
            };
            b.move_by(linear, h);
            work.shift.push(linear * h);
            work.used[i] += (b.vel.length() + b.rim_speed()) * h;
            self.moved[i].0 += linear * h;
            self.moved[i].1 += b.rim_speed() * h;
            let m = &mut work.movers[i];
            (m.spin, m.inertia, m.inv_inertia) = (b.spin, b.world_inertia(), b.inv_world_inertia());
        }
        for p in &mut self.pairs {
            let bound = p.speed_bound(&self.bodies) * h;
            p.state.slack -= bound;
            p.state.margin -= bound;
            if !p.state.active.is_empty() {
                p.state.travel += p.near_speed(&self.bodies) * h;
            }
        }
        for (c, &(at, i)) in work.pushes.iter().zip(&work.pushed) {
            c.undo(&mut work.movers, &work.shift);
            self.pairs[at].state.held[i].push_force = c.impulse[0] / h;
        }
        for (b, m) in self.bodies.iter_mut().zip(&work.movers) {
            (b.vel, b.spin) = (m.vel, m.spin);
        }
        for (c, &(at, i)) in work.contacts.iter().zip(&work.owners) {
            let state = &mut self.pairs[at].state;
            state.held[i].force = c.impulse.map(|v| v / h);
            if c.impulse == [0.0; 3] {
                continue;
            }
            let (normal, friction) = c.absorbed(&work.movers);
            self.ledger.heat += friction;
            if c.gave_way() {
                self.ledger.crushing += normal;
                state.work += normal;
                state.dented = true;
            } else {
                self.ledger.heat += normal;
            }
        }
        true
    }

    /// Whether the speeds after the impacts stay within what was searched and allowed. If not, notes
    /// the speeds to expect.
    fn is_covered(
        bodies: &mut [Box<Body>],
        pairs: &mut [Pair],
        used: &[f64],
        allowance: &[f64],
        h: f64,
    ) -> bool {
        let mut covered = true;
        for p in pairs {
            let far = p.speed_bound(bodies);
            let reach = if p.state.bricks.is_empty() {
                p.state.slack
            } else {
                p.state.slack.min(p.state.margin)
            };
            if far * h > reach {
                p.braced.0 = p.braced.0.max(far * 1.1);
                covered = false;
            }
            if !p.state.active.is_empty() {
                let near = p.near_speed(bodies);
                if p.state.travel + near * h > LOOKAHEAD {
                    p.braced.1 = p.braced.1.max(near * 1.1);
                    covered = false;
                }
            }
        }
        for (i, b) in bodies.iter_mut().enumerate() {
            let speed = b.vel.length() + b.rim_speed();
            if used[i] + speed * h > allowance[i] {
                b.braced = b.braced.max(speed * 1.1);
                covered = false;
            }
        }
        covered
    }

    /// Breaks overlapping blocks as far as the work done on them pays for it. Returns whether some pair
    /// reached its limit for this tick.
    fn crush(&mut self, terrain: &Terrain) -> bool {
        let (hit, new_brick) = (&mut self.work.hit, &mut self.work.new_brick);
        for flags in [&mut *hit, &mut *new_brick] {
            flags.clear();
            flags.resize(self.bodies.len(), false);
        }
        let (mut any, mut full) = (false, false);
        for (p, count) in self.pairs.iter_mut().zip(&mut self.work.crushed) {
            // Overlap alone is no reason to look: resting blocks have no work done on them.
            let sunk = p.state.bearing.first().is_some_and(|d| d.0 < -DEEP);
            if p.state.bearing.is_empty() || !sunk && p.state.work <= 0.0 {
                continue;
            }
            for &(gap, ball, cell) in &p.state.bearing {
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
                        self.crushed.push((i, block.unwrap()));
                        hit[i] = true;
                        new_brick[i] |= first;
                    }
                    None => self.dug.add(&terrain.shape, target_cell),
                }
                any = true;
                // What lay behind the block is in contact now.
                p.state.travel = f64::INFINITY;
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
        for (b, _) in self.bodies.iter_mut().zip(&*hit).filter(|(_, hit)| **hit) {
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
        // Taken out rather than borrowed: while this thread waits for its helpers it may be handed the
        // search of another pair, which then starts with memory of its own.
        let (mut found, mut reducer) = SEARCH.take();
        found.clear();
        if parallel && state.active.len() > SPLIT {
            // Chunks come back in list order, so the result is the same as from one thread.
            let part = |bricks: &[u32]| {
                let mut out = Vec::new();
                touches(balls, target, &map, bricks, &mut out);
                out
            };
            let chunks = state.active.par_chunks(SPLIT / 2);
            let parts: Vec<Vec<Touch>> = chunks.map(part).collect();
            found.extend(parts.into_iter().flatten());
        } else {
            touches(balls, target, &map, &state.active, &mut found);
        }
        std::mem::swap(&mut state.held, &mut state.old);
        state.held.clear();
        for &(touch, blocks) in reducer.reduce(&found) {
            let before = state.old.binary_search_by_key(&touch.key, |h| h.touch.key);
            state.held.push(Held {
                touch,
                anchor: map.invert(touch.point),
                force: before.map_or([0.0; 3], |i| state.old[i].force),
                push: 0.0,
                push_force: before.map_or(0.0, |i| state.old[i].push_force),
                blocks,
            });
        }
        state.dented &= !state.held.is_empty();
        state.travel = 0.0;
        state.bearing.clear();
        let bearing = found.iter().filter(|t| t.gap < BEARING);
        state
            .bearing
            .extend(bearing.map(|t| (t.gap, t.ball(), t.cell)));
        state
            .bearing
            .sort_unstable_by(|x, y| x.0.total_cmp(&y.0).then((x.1, x.2).cmp(&(y.1, y.2))));
        let count = found.len() as u64;
        SEARCH.set((found, reducer));
        count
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
    /// Whether some listed brick comes close enough to touch when the two move `travel` in all.
    pub fn can_meet(&self, a: &Body, b: &Body, terrain: &Terrain, travel: f64) -> bool {
        let (map, target) = relative(a, Some(b), terrain);
        any_near(&a.hull.shape, target, &map, travel, &self.bricks)
    }

    /// Feeds everything that later ticks depend on to a hash.
    pub fn hash(&self, mix: &mut impl FnMut(u64)) {
        for v in [self.travel, self.slack, self.margin, self.work] {
            mix(v.to_bits());
        }
        mix(self.dented as u64);
        for list in [&self.bricks, &self.active] {
            mix(list.len() as u64);
            list.iter().for_each(|&b| mix(b as u64));
        }
        for h in &self.held {
            mix(h.touch.key);
            mix(h.touch.cell as u64);
            for v in [h.touch.point, h.touch.normal, h.anchor] {
                v.to_array().iter().for_each(|v| mix(v.to_bits()));
            }
            let rest = [h.touch.gap, h.blocks, h.push_force];
            rest.iter().chain(&h.force).for_each(|v| mix(v.to_bits()));
        }
        for &(gap, ball, cell) in &self.bearing {
            mix(gap.to_bits());
            mix((ball as u64) << 32 | cell as u64);
        }
    }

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
