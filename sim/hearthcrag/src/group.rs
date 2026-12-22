//! A contact group: ships that could touch each other this tick, stepped together on one thread's
//! schedule with their own step length.
//!
//! Every ship lives through every tick in full. What makes that possible is a limit on speed: before
//! the tick each ship gets a top speed that no block of it may exceed, twice that of the fastest ship it
//! could touch, and never more than [`MAX_SPEED`]. The grouping keeps groups so far apart that ships
//! within their limits cannot meet another group, and the shortest substep is short enough for two
//! ships at [`MAX_SPEED`] to close in on each other within the contact look-ahead. If an impact would
//! throw a ship faster, the impact is made weaker, so that no momentum is lost.
//!
//! The work of a tick is counted, and there is a [`BUDGET`]. A group that has spent it slows down: all
//! motion within it is cut to [`CALM`], which the rest of the tick needs few substeps for. Counting
//! instead of timing makes every machine decide alike.
//!
//! Terrain is dug in a private overlay until the tick ends. If anything goes wrong in here, nothing of
//! the tick counts, see [`crate::world::Fault`].

use std::panic::{AssertUnwindSafe, catch_unwind};

use glam::{DQuat, DVec3};
use rayon::prelude::*;

use crate::body::{Body, Env};
use crate::contact::{
    DIRECTIONS, Dug, LOOKAHEAD, Reducer, Rigid, Target, Touch, any_near, cell_at, direction,
    near_bricks, touches,
};
use crate::digest::digested;
use crate::grid::{BRICK, Shape};
use crate::hull::Block;
use crate::solver::{Contact, EXACT, FIXED, Impulse, Mover, ROUGH, Rules, Solver, energy};
#[cfg(doc)]
use crate::world::MAX_SPEED;
use crate::world::{StepStats, TICK, Terrain};

/// Substep lengths are whole multiples of this fraction of a tick. In one slice two ships at
/// [`MAX_SPEED`] close in by 0.39 blocks, less than [`MAX_TRAVEL`].
pub(crate) const SLICES: u32 = 256;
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
pub const MAX_CRUSH: usize = 2000;
/// Overlap left alone, in blocks, so that resting contacts stay in contact.
const SLOP: f64 = 0.005;
/// Share of the overlap pushed out per substep, and the fastest push, m/s.
const PUSH_SHARE: f64 = 0.2;
const MAX_PUSH: f64 = 4.0;
/// Blocks that unsolved contacts may close in one substep before the group sticks together instead.
const MAX_INTRUSION: f64 = 0.002;
/// Times a step is redone with the speeds that impacts turned out to give, before it is taken with room
/// for any speed the limits allow.
const MAX_RETRIES: u32 = 4;
/// Steps a group may redo in one tick. After that it takes only steps that need no second try.
const MAX_REDONE: u32 = 24;
/// Work a group may do in one tick before it has to slow down. A unit took 0.07 to 0.1 microseconds
/// where this was measured, so the budget is about 8 ms. A strike at 600 m/s on a ship of 230,000 blocks
/// takes 83,000.
pub const BUDGET: u64 = 100_000;
/// Work after which contacts are no longer solved: ships that touch move on as one piece for the rest
/// of the tick, unless the last known impulses still hold. That takes next to no work.
const SOLVE_BUDGET: u64 = 2 * BUDGET;
/// Units of work per touch found and per brick searched. A contact in a Newton step counts one.
const PER_TOUCH: u64 = 2;
/// Fastest any block may move as seen from its group once the budget is spent, m/s. Any two then close
/// in by at most [`MAX_TRAVEL`] in a sixteenth of a tick.
pub const CALM: f64 = 64.0;
/// Blocks that surfaces may slide on without bearing before the contact counts as over. A broken block
/// leaves a gap of one until the next bears.
const GRACE: f64 = 1.5;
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

digested!(Held { touch, anchor, force, push_force, blocks } skip {
    push: "set again before use",
});

/// Damage done in one direction of contact. It lives as long as the contact: when the surfaces part,
/// unused work has become heat, unpaid work is forgiven, and nothing carries over to other blocks.
#[derive(Clone, Copy, Default)]
struct Account {
    /// Energy spent on crushing that has not yet paid for a whole block. Negative when a block had to go
    /// before it was paid for.
    work: f64,
    /// Overlap that crushing made. It is a dent, not an error to push apart: springing back would lift
    /// the ship for free and leave it standing on a few points that crush in turn.
    dent: f64,
    /// Whether blocks gave way in the last substep.
    gave: bool,
    /// Blocks the surfaces moved since something last bore load.
    idle: f64,
}

digested!(Account {
    work,
    dent,
    gave,
    idle
});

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
    /// Bearing touches from the last search as (gap, ball cell, target cell, direction), deepest first.
    bearing: Vec<(f64, u32, u32, u8)>,
    accounts: [Account; DIRECTIONS],
    /// Work left on accounts that were closed since the ledger last looked: unused and unpaid.
    closed: (f64, f64),
}

digested!(PairState { bricks, slack, active, margin, held, travel, bearing, accounts } skip {
    meets: "decided again before use",
    old: "kept for its memory",
    closed: "on its way to the ledger",
});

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
            accounts: Default::default(),
            closed: (0.0, 0.0),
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
    /// Spent on blocks that gave way. Work that no longer pays for a block moves on to `heat`, so in the
    /// end this equals `broken`; until then the difference is work on blocks still under load.
    pub crushing: f64,
    /// Price of the blocks that broke: strength times [`CRUSH_DEPTH`].
    pub broken: f64,
    /// Lost to friction and to touches too soft to break anything.
    pub heat: f64,
    /// Carried off as motion of the broken blocks and of fragments.
    pub debris: f64,
    /// Taken from ships that would have been faster than their limit.
    pub limited: f64,
}

impl std::ops::AddAssign for Ledger {
    fn add_assign(&mut self, other: Self) {
        self.crushing += other.crushing;
        self.broken += other.broken;
        self.heat += other.heat;
        self.debris += other.debris;
        self.limited += other.limited;
    }
}

#[derive(Default)]
pub(crate) struct Group {
    /// Bodies by slot, in order of their ids.
    pub slots: Vec<usize>,
    /// Boxed so that moving a ship in and out of a group moves one pointer.
    #[expect(clippy::vec_box)]
    pub bodies: Vec<Box<Body>>,
    /// How far each body went and how far its rim turned.
    pub moved: Vec<(DVec3, f64)>,
    pub pairs: Vec<Pair>,
    pub stats: StepStats,
    pub ledger: Ledger,
    pub dug: Dug,
    /// Crushed ship blocks with the index of their ship.
    pub crushed: Vec<(usize, Block)>,
    /// Something went wrong, and the group is not to be used.
    pub failed: bool,
    /// Velocity that motion within the group is seen from, and how fast that motion may be.
    frame: DVec3,
    calm: f64,
    work: Buffers,
}

/// Memory reused from step to step and from tick to tick.
#[derive(Default)]
struct Buffers {
    /// One for each pair.
    searches: Vec<Scratch>,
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
    /// Movers as the contacts left them.
    solved: Vec<Mover>,
    /// Velocities to go on with once overlap is pushed apart.
    kept: Vec<(DVec3, DVec3)>,
    /// Attitudes before the substep.
    turned: Vec<DQuat>,
    crushed: Vec<usize>,
    /// Which bodies lost blocks in this substep, and which show a brick for the first time.
    hit: Vec<bool>,
    new_brick: Vec<bool>,
}

/// Memory for one search: the touches found, as the helpers found them, and what reduction needs.
#[derive(Default)]
struct Scratch {
    found: Vec<Touch>,
    parts: Vec<Vec<Touch>>,
    reducer: Reducer,
}

/// Speed that gravity may add within a tick.
fn spare(env: &Env) -> f64 {
    env.gravity.abs() * TICK
}

fn step_time(slices: u32) -> f64 {
    TICK * slices as f64 / SLICES as f64
}

impl Group {
    /// Ids of its ships.
    pub fn ids(&self) -> impl Iterator<Item = u64> {
        self.bodies.iter().map(|b| b.id())
    }

    /// Empties the group but keeps its memory.
    pub fn reset(&mut self) {
        self.slots.clear();
        self.bodies.clear();
        self.moved.clear();
        self.pairs.clear();
        self.stats = StepStats::default();
        self.ledger = Ledger::default();
        self.dug.clear();
        self.crushed.clear();
        self.failed = false;
        (self.frame, self.calm) = (DVec3::ZERO, f64::INFINITY);
    }

    /// Advances one tick, or fails as a whole.
    pub fn step(&mut self, env: &Env, terrain: &Terrain, parallel: bool) {
        // A panic in here is a bug, but it must not take the host with it.
        let run = AssertUnwindSafe(|| self.advance(env, terrain, parallel));
        if catch_unwind(run).is_err() || !self.bodies.iter().all(|b| b.is_sound()) {
            self.failed = true;
            return;
        }
        for b in &mut self.bodies {
            // Tumbling shifts speeds a little, and nothing but spin can have grown.
            self.ledger.limited += b.limit_speed(DVec3::ZERO, b.limit);
            b.note_pose();
            // Should the host write nonsense before the next tick, the ship goes on from here.
            b.mark_sound();
            (b.force, b.torque) = (DVec3::ZERO, DVec3::ZERO);
        }
        for p in &mut self.pairs {
            p.state.settle(&mut self.ledger);
        }
    }

    fn advance(&mut self, env: &Env, terrain: &Terrain, parallel: bool) {
        let n = self.bodies.len();
        self.moved.resize(n, (DVec3::ZERO, 0.0));
        self.work.crushed.clear();
        self.work.crushed.resize(self.pairs.len(), 0);
        let mut left = SLICES;
        let (mut retries, mut redone) = (0, 0);
        while left > 0 {
            self.search(env, terrain, parallel);
            if self.stats.work > BUDGET && self.calm == f64::INFINITY {
                self.calm_down();
            }
            let slices = self.next_step(env).min(left);
            // An impact may throw a body further than was searched for. Then the step is not taken; the
            // speeds it would have led to are known now, so search wider and step shorter.
            if !self.substep(env, terrain, slices, retries > MAX_RETRIES) {
                (retries, redone) = (retries + 1, redone + 1);
                if retries == MAX_RETRIES || redone == MAX_REDONE {
                    retries = MAX_RETRIES;
                    for p in &mut self.pairs {
                        p.braced = (f64::INFINITY, f64::INFINITY);
                    }
                }
                continue;
            }
            if redone < MAX_REDONE {
                if retries >= MAX_RETRIES {
                    self.pairs.iter_mut().for_each(|p| p.braced = (0.0, 0.0));
                }
                retries = 0;
            }
            left -= slices;
            self.stats.substeps += 1;
            if env.crushing {
                self.crush(terrain);
                #[cfg(test)]
                tests::fail_after(!self.crushed.is_empty());
            }
        }
        let full = |&&n: &&usize| n >= MAX_CRUSH;
        self.stats.capped = self.work.crushed.iter().filter(full).count() as u32;
    }

    /// Cuts all motion within the group to [`CALM`]. Fast ships lose spin first, then speed, and the
    /// momentum they lose goes to the whole group; near the ground it goes into the ground.
    fn calm_down(&mut self) {
        let grounded = |p: &Pair| p.b == FIXED && !p.state.bricks.is_empty();
        let grounded = self.pairs.iter().any(grounded);
        let mass: f64 = self.bodies.iter().map(|b| b.mass()).sum();
        if !grounded {
            let momentum: DVec3 = self.bodies.iter().map(|b| b.momentum()).sum();
            self.frame = momentum / mass;
        }
        self.calm = CALM;
        self.stats.calmed = 1;
        let frame = self.frame;
        let total = |bodies: &[Box<Body>]| bodies.iter().map(|b| b.kinetic_energy()).sum::<f64>();
        let before = total(&self.bodies);
        // Passing momentum on can push another ship over the line, by less each time.
        for _ in 0..8 {
            let mut lost = DVec3::ZERO;
            let mut any = false;
            for b in &mut self.bodies {
                if b.speed_against(b.vel - frame, b.spin, CALM) > CALM {
                    let old = b.momentum();
                    b.limit_speed(frame, CALM * 0.9);
                    lost += old - b.momentum();
                    any = true;
                }
            }
            if !any {
                break;
            }
            if !grounded {
                self.bodies.iter_mut().for_each(|b| b.vel += lost / mass);
            }
        }
        // Slowing all alike keeps momentum too, and settles whatever is left.
        let pace = |b: &Body| b.speed_against(b.vel - frame, b.spin, CALM) / CALM;
        let top = self.bodies.iter().map(|b| pace(b)).fold(1.0, f64::max);
        if top > 1.0 {
            for b in &mut self.bodies {
                b.vel = frame + (b.vel - frame) / top;
                b.spin /= top;
            }
        }
        self.ledger.limited += before - total(&self.bodies);
    }

    /// Brings brick lists and contacts up to date.
    fn search(&mut self, env: &Env, terrain: &Terrain, parallel: bool) {
        let (bodies, dug) = (&self.bodies, &self.dug);
        let calm = (self.calm, self.frame);
        let searches = &mut self.work.searches;
        if searches.len() < self.pairs.len() {
            searches.resize_with(self.pairs.len(), Scratch::default);
        }
        let work = |(p, scratch): (&mut Pair, &mut Scratch)| {
            let bound =
                (p.speed_bound(bodies).max(p.braced.0) + spare(env)).min(p.limit(bodies, calm));
            let step = bound * step_time(MAX_STEP);
            if p.state.slack < step {
                p.find_bricks(bodies, terrain, bound * TICK * 1.25);
            }
            if p.state.bricks.is_empty() {
                p.state.held.clear();
                p.state.bearing.clear();
                p.state.active.clear();
                p.state.close_accounts(0.0);
                (p.state.travel, p.state.margin) = (f64::INFINITY, f64::NEG_INFINITY);
                0
            } else if p.state.travel > REUSE || p.state.margin < step {
                p.search(bodies, terrain, dug, REUSE + 3.0 * step, parallel, scratch)
            } else {
                0
            }
        };
        let found = if parallel && self.pairs.len() > 1 {
            let pairs = self.pairs.par_iter_mut().zip(searches);
            pairs.map(work).sum::<u64>()
        } else {
            self.pairs.iter_mut().zip(searches).map(work).sum::<u64>()
        };
        self.stats.touches += found;
        let bricks: usize = self.pairs.iter().map(|p| p.state.active.len()).sum();
        self.stats.work += found * PER_TOUCH + bricks as u64;
    }

    /// The longest step in which nothing near moves past the look-ahead.
    fn next_step(&self, env: &Env) -> u32 {
        let fits = |p: &Pair| {
            let mut slices = MAX_STEP;
            if !p.state.active.is_empty() {
                let speed = p.near_speed(&self.bodies).max(p.braced.1) + spare(env);
                let speed = speed.min(p.limit(&self.bodies, (self.calm, self.frame)));
                while slices > 1 && speed * step_time(slices) > MAX_TRAVEL {
                    slices /= 2;
                }
            }
            slices
        };
        self.pairs.iter().map(fits).min().unwrap_or(MAX_STEP)
    }

    /// Takes one substep, or returns false and changes nothing but the expected speeds. With `anyway` it
    /// takes the step whatever the speeds.
    fn substep(&mut self, env: &Env, terrain: &Terrain, slices: u32, anyway: bool) -> bool {
        let h = step_time(slices);
        let work = &mut self.work;
        let mut shed = 0.0;
        work.before.clear();
        work.before
            .extend(self.bodies.iter().map(|b| (b.vel, b.spin)));
        for b in &mut self.bodies {
            b.push_velocity(env, h);
            shed += b.limit_speed(DVec3::ZERO, b.limit);
            shed += b.limit_speed(self.frame, self.calm);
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
            let gave = p.state.accounts.iter().any(|a| a.gave);
            let mut dent = p.state.accounts.iter().fold(0.0, |m: f64, a| m.max(a.dent));
            for (i, held) in p.state.held.iter_mut().enumerate() {
                let (on_a, on_b) = (own.apply(held.anchor), frame.apply(held.touch.point));
                let normal = frame.rot * held.touch.normal;
                let gap = held.touch.gap + (on_a - on_b).dot(normal);
                // Beyond the most a tick may crush, blocks hold until the next one.
                let strength = if env.crushing && work.crushed[at] < MAX_CRUSH {
                    let hull = &a.hull;
                    let own = hull.strength(cell_at(&hull.shape, held.touch.ball()));
                    let target = b.map_or(&terrain.shape, |b| &b.hull.shape);
                    let cell = cell_at(target, held.touch.cell);
                    let other =
                        b.map_or_else(|| terrain.strength_at(cell), |b| b.hull.strength(cell));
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
                // Overlap is pushed apart in a separate pass that leaves no speed behind, but for dents.
                // Edges turn from one direction to another while they crush, so all of them count.
                let account = &mut p.state.accounts[held.direction()];
                if gave {
                    account.dent = account.dent.max(-gap);
                    dent = dent.max(-gap);
                }
                let excess = -gap - dent.max(SLOP);
                held.push = (excess * PUSH_SHARE / h).clamp(0.0, MAX_PUSH);
                work.touching[p.a] = true;
                if let Some(b) = work.touching.get_mut(p.b) {
                    *b = true;
                }
            }
            p.state.accounts.iter_mut().for_each(|a| a.gave = false);
        }
        work.centres.clear();
        work.centres.extend(self.bodies.iter().map(|b| b.pos));
        let tolerance = MAX_INTRUSION / h;
        let free = energy(&work.movers);
        let (bodies, frame, calm) = (&self.bodies, self.frame, self.calm);
        let pace = |i: usize, vel: DVec3, spin: DVec3| {
            let b = &bodies[i];
            let mut share = b.speed_against(vel, spin, b.limit) / b.limit;
            if calm.is_finite() {
                share = share.max(b.speed_against(vel - frame, spin, calm) / calm);
            }
            share
        };
        let outcome = work.solver.solve(
            &mut work.contacts,
            &mut work.movers,
            &work.centres,
            &Rules {
                friction: env.friction,
                closed: EXACT,
                tolerance,
                allowance: SOLVE_BUDGET.saturating_sub(self.stats.work),
                pace: Some(&pace),
            },
        );
        work.solved.clone_from(&work.movers);
        // Where ships had to stick together, impulses do not tell the whole loss.
        let mut stuck_heat = 0.0;
        if outcome.stuck + outcome.damped + outcome.yielded > 0 {
            let told = |c: &Contact| c.absorbed(&work.solved);
            let told = work.contacts.iter().map(told).map(|(n, f)| n + f);
            stuck_heat = free - energy(&work.solved) - told.sum::<f64>();
        }
        work.kept.clear();
        for (b, m) in self.bodies.iter_mut().zip(&work.movers) {
            (b.vel, b.spin) = (m.vel, m.spin);
            work.kept.push((m.vel, m.spin));
        }

        let pairs = &self.pairs;
        let push = |&(at, i): &(usize, usize)| pairs[at].state.held[i].push;
        let sunk = |(c, owner)| push(owner) > 0.0 && !Contact::gave_way(c);
        let mut pushable = true;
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
            let pushed = work.solver.solve(
                pushes,
                movers,
                &work.centres,
                &Rules {
                    friction: 0.0,
                    closed: ROUGH,
                    tolerance,
                    allowance: SOLVE_BUDGET.saturating_sub(self.stats.work + outcome.work),
                    pace: None,
                },
            );
            self.stats.newton_steps += pushed.newton_steps;
            self.stats.work += pushed.work;
            pushable = pushed.stuck == 0;
        }

        // Contact is settled; what pushing does to speeds is taken back below.
        let mut kept = 0.0;
        work.turned.clear();
        work.turned.extend(self.bodies.iter().map(|b| b.rot));
        for (b, m) in self.bodies.iter_mut().zip(&work.movers) {
            if !work.pushes.is_empty() {
                kept += b.kinetic_energy();
            }
            (b.vel, b.spin) = (m.vel, m.spin);
        }
        let slow = |b: &Body| b.speed_against(b.vel, b.spin, b.limit) <= b.limit;
        pushable &= self.bodies.iter().all(|b| slow(b));
        if !work.pushes.is_empty() && !pushable {
            // No way or no room to push overlap apart; that can wait.
            work.pushes.clear();
            for ((b, m), &(vel, spin)) in
                self.bodies.iter_mut().zip(&mut work.movers).zip(&work.kept)
            {
                (b.vel, b.spin, m.vel, m.spin) = (vel, spin, vel, spin);
            }
        }
        self.stats.work += outcome.work;
        if !Self::is_covered(&self.bodies, &mut self.pairs, h) && !anyway {
            for (b, before) in self.bodies.iter_mut().zip(&work.before) {
                (b.vel, b.spin) = *before;
            }
            return false;
        }
        self.ledger.limited += shed;
        self.ledger.heat += stuck_heat;
        self.stats.stuck += outcome.stuck;
        self.stats.damped += outcome.damped;
        self.stats.yielded += outcome.yielded;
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
            b.age += slices as u64;
            work.shift.push(linear * h);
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
                let travel = p.near_speed(&self.bodies) * h;
                p.state.travel += travel;
                p.state.accounts.iter_mut().for_each(|a| a.idle += travel);
            }
        }
        for (c, &(at, i)) in work.pushes.iter().zip(&work.pushed) {
            c.undo(&mut work.movers, &work.shift);
            self.pairs[at].state.held[i].push_force = c.impulse[0] / h;
        }
        for (b, m) in self.bodies.iter_mut().zip(&work.movers) {
            (b.vel, b.spin) = (m.vel, m.spin);
        }
        if !work.pushes.is_empty() {
            // Taking a push back where the ships are now keeps momentum exactly, and energy but nearly.
            // It may cost some. It may not make any: then every ship gets back the speeds it had, turned
            // with it, and a trace of angular momentum goes missing instead.
            let total =
                |bodies: &[Box<Body>]| bodies.iter().map(|b| b.kinetic_energy()).sum::<f64>();
            if total(&self.bodies) > kept {
                for ((b, &(vel, spin)), &rot) in
                    self.bodies.iter_mut().zip(&work.kept).zip(&work.turned)
                {
                    (b.vel, b.spin) = (vel, b.rot * (rot.conjugate() * spin));
                }
            }
            self.ledger.heat += kept - total(&self.bodies);
        }
        for (c, &(at, i)) in work.contacts.iter().zip(&work.owners) {
            let state = &mut self.pairs[at].state;
            state.held[i].force = c.impulse.map(|v| v / h);
            if c.impulse == [0.0; 3] {
                continue;
            }
            let (normal, friction) = c.absorbed(&work.solved);
            self.ledger.heat += friction;
            if c.gave_way() {
                self.ledger.crushing += normal;
                let account = &mut state.accounts[state.held[i].direction()];
                account.work += normal;
                account.gave = true;
            } else {
                self.ledger.heat += normal;
            }
        }
        true
    }

    /// Whether the speeds after the impacts stay within what was searched. If not, notes the speeds to
    /// expect.
    fn is_covered(bodies: &[Box<Body>], pairs: &mut [Pair], h: f64) -> bool {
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
        covered
    }

    /// Breaks overlapping blocks as far as the work done in their direction of contact pays for it.
    fn crush(&mut self, terrain: &Terrain) {
        let (hit, new_brick) = (&mut self.work.hit, &mut self.work.new_brick);
        for flags in [&mut *hit, &mut *new_brick] {
            flags.clear();
            flags.resize(self.bodies.len(), false);
        }
        let mut any = false;
        for (p, count) in self.pairs.iter_mut().zip(&mut self.work.crushed) {
            // Overlap alone is no reason to look: resting blocks have no work done on them.
            let sunk = p.state.bearing.first().is_some_and(|d| d.0 < -DEEP);
            let worked = p.state.accounts.iter().any(|a| a.work > 0.0);
            if *count >= MAX_CRUSH || p.state.bearing.is_empty() || !sunk && !worked {
                continue;
            }
            for &(gap, ball, cell, direction) in &p.state.bearing {
                let account = &mut p.state.accounts[direction as usize];
                // A block pushed in past its middle has to go even if that leaves a debt.
                let pushed_in = gap <= -CRUSH_DEPTH;
                if account.work <= 0.0 && !pushed_in {
                    continue;
                }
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
                let other = self.bodies.get(p.b).map_or_else(
                    || terrain.strength_at(target_cell),
                    |b| b.hull.strength(target_cell),
                );
                let price = own.min(other) * CRUSH_DEPTH;
                if account.work < price && !pushed_in || !price.is_finite() {
                    continue;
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
                account.work -= price;
                self.ledger.broken += price;
                *count += 1;
                if *count >= MAX_CRUSH {
                    break;
                }
            }
        }
        if !any {
            return;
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
        scratch: &mut Scratch,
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
        let Scratch {
            found,
            parts,
            reducer,
        } = scratch;
        found.clear();
        if parallel && state.active.len() > SPLIT {
            // Chunks come back in list order, so the result is the same as from one thread.
            let count = state.active.len().div_ceil(SPLIT / 2);
            if parts.len() < count {
                parts.resize_with(count, Vec::new);
            }
            let chunks = state.active.par_chunks(SPLIT / 2);
            chunks.zip(&mut parts[..count]).for_each(|(bricks, out)| {
                out.clear();
                touches(balls, target, &map, bricks, out);
            });
            parts[..count]
                .iter()
                .for_each(|p| found.extend_from_slice(p));
        } else {
            touches(balls, target, &map, &state.active, found);
        }
        std::mem::swap(&mut state.held, &mut state.old);
        state.held.clear();
        for &(touch, blocks) in reducer.reduce(found) {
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
        state.travel = 0.0;
        state.bearing.clear();
        let bearing = found.iter().filter(|t| t.gap < BEARING);
        state
            .bearing
            .extend(bearing.map(|t| (t.gap, t.ball(), t.cell, direction(t.normal) as u8)));
        state.bearing.sort_unstable_by(|x, y| {
            x.0.total_cmp(&y.0)
                .then((x.1, x.2, x.3).cmp(&(y.1, y.2, y.3)))
        });
        for b in &state.bearing {
            state.accounts[b.3 as usize].idle = 0.0;
        }
        state.close_accounts(GRACE);
        found.len() as u64
    }

    /// The closing speed that the limits of the two ships leave possible.
    fn limit(&self, bodies: &[Box<Body>], (calm, frame): (f64, DVec3)) -> f64 {
        let (a, b) = self.sides(bodies);
        let apart = calm + b.map_or(frame.length(), |_| calm);
        (a.limit + b.map_or(0.0, |b| b.limit)).min(apart)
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
        (fastest.sqrt() + turn.length() * half * 1.7321).min(self.speed_bound(bodies))
    }
}

impl Held {
    fn direction(&self) -> usize {
        direction(self.touch.normal)
    }
}

impl PairState {
    /// Whether some listed brick comes close enough to touch when the two move `travel` in all.
    pub fn can_meet(&self, a: &Body, b: &Body, terrain: &Terrain, travel: f64) -> bool {
        let (map, target) = relative(a, Some(b), terrain);
        any_near(&a.hull.shape, target, &map, travel, &self.bricks)
    }

    /// Closes the accounts of directions in which the surfaces moved further than `grace` without bearing.
    fn close_accounts(&mut self, grace: f64) {
        for a in &mut self.accounts {
            if a.idle > grace || grace == 0.0 {
                self.closed.0 += a.work.max(0.0);
                self.closed.1 += a.work.min(0.0);
                *a = Account::default();
            }
        }
    }

    /// Books what closed accounts had left.
    pub fn settle(&mut self, ledger: &mut Ledger) {
        let (unused, unpaid) = std::mem::take(&mut self.closed);
        ledger.crushing -= unused;
        ledger.heat += unused;
        ledger.broken += unpaid;
    }

    /// Ends the contact for good.
    pub fn end(&mut self, ledger: &mut Ledger) {
        self.close_accounts(0.0);
        self.settle(ledger);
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

#[cfg(test)]
pub(crate) mod tests {
    use std::cell::Cell;

    thread_local! {
        /// Makes the next step fail right after it has crushed something.
        pub static SABOTAGE: Cell<bool> = const { Cell::new(false) };
    }

    pub fn fail_after(crushed: bool) {
        assert!(!(crushed && SABOTAGE.get()), "sabotaged");
    }
}
