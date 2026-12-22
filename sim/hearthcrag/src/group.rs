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
//! Fast ships need short steps, slow ones do not. So within a quarter tick, ships that nothing fast touches
//! have their contacts solved once, for the whole of it, and then coast while the others take short steps.
//! Whoever is touched by something fast meanwhile joins it.
//!
//! The work of a tick is counted, and there is a [`BUDGET`]. Once it is spent, results get coarser, never
//! kinder: nobody is slowed, and blocks still break. A search looks at some of the surface only, each
//! block standing for its neighbours, and contacts that no exact solution can be paid for are estimated,
//! those at rest first. A pair that breaks more blocks than one tick can handle holds still for the rest
//! of it and gets its motion back at the end. Counting instead of timing makes every machine decide alike.
//!
//! Every ship has its own copy of the ground around it, in which a group digs; the ground itself follows when
//! the tick ends. If anything goes wrong in here, nothing of
//! the tick counts, see [`crate::world::Fault`].

use std::panic::{AssertUnwindSafe, catch_unwind};

use glam::{DQuat, DVec3};
use rayon::prelude::*;

use crate::body::{Body, Env};
use crate::contact::{
    DIRECTIONS, LOOKAHEAD, Reducer, Rigid, Sample, Touch, any_near, cell_at, direction,
    near_bricks, spread, touches,
};
use crate::digest::digested;
use crate::grid::{BRICK, Shape};
use crate::ground::Terrain;
use crate::hull::Block;
use crate::solver::{Contact, EXACT, FIXED, Impulse, Mover, ROUGH, Rules, Solver, energy};
#[cfg(doc)]
use crate::world::MAX_SPEED;
use crate::world::{StepStats, TICK};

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
pub const MAX_CRUSH: usize = 4000;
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
/// Work a group may do in one tick before it makes do with less, once for searches and once for solving,
/// unless the host sets another [`crate::world::World::budget`].
/// A unit took 0.07 to 0.1 microseconds where this was measured, so each is about 8 ms. A strike at 600
/// m/s on a ship of 230,000 blocks takes 83,000 in all.
pub const BUDGET: u64 = 100_000;
/// Units of work per touch found and per brick searched. A contact in a Newton step counts one.
const PER_TOUCH: u64 = 2;
/// What every search may do even so: touches to find, and bricks to look at.
const LEAST_TOUCHES: u64 = 512;
const LEAST_BRICKS: usize = 512;
/// Rounds of an estimate in a substep of [`MAX_STEP`]. Shorter ones take fewer, but at least two: what is
/// left to do carries over.
const ROUNDS: u32 = 12;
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
    /// The box around them in the hull space of `a`.
    around: [DVec3; 2],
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
    /// Searches that looked at some of the surface only, so that each looks at another part.
    turn: u32,
    /// What the pair owes itself for holding still, see [`Owed`].
    owed: Owed,
    /// Work left on accounts that were closed since the ledger last looked: unused and unpaid.
    closed: (f64, f64),
}

digested!(PairState { bricks, slack, active, margin, held, travel, bearing, accounts, turn } skip {
    around: "follows from active",
    owed: "paid back before the tick ends",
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
            around: [DVec3::ZERO; 2],
            margin: f64::NEG_INFINITY,
            held: Vec::new(),
            old: Vec::new(),
            travel: f64::INFINITY,
            bearing: Vec::new(),
            accounts: Default::default(),
            turn: 0,
            owed: Owed::default(),
            closed: (0.0, 0.0),
        }
    }
}

/// What a pair took from the motion of its ships because it had broken [`MAX_CRUSH`] blocks already and had
/// to hold still. All of it goes back before the tick ends, so the blow goes on in the next.
#[derive(Clone, Copy, Default)]
struct Owed {
    /// Impulse on `a`, and what it did to the angular momentum of `a` and of `b` about their centres. On
    /// the hull axes of `a`, because the two turn as one while they hold still.
    impulse: DVec3,
    turns: [DVec3; 2],
    /// The energy it took.
    energy: f64,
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
    /// Blocks broken this tick.
    pub crushed: usize,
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

/// What a body does in the substep at hand.
#[derive(Clone, Copy, PartialEq)]
enum Role {
    /// Takes short steps, because something near it is fast.
    Fast,
    /// Has its contacts solved for the rest of the quarter tick.
    Calm,
    /// Had that done, and moves on as it does.
    Coasts,
}

type Speeds = (DVec3, f64, f64);

/// How a body moves until its contacts are solved again.
#[derive(Clone, Copy, Default)]
struct Glide {
    linear: DVec3,
    /// Spin that pushes overlap apart. Like the push in `linear` it moves the body and is no speed of it.
    turn: DVec3,
}

/// Position, attitude, speed, spin and blocks of a ship.
type Still = (DVec3, DQuat, DVec3, DVec3, usize);

fn still(b: &Body) -> Still {
    (b.pos, b.rot, b.vel, b.spin, b.hull.blocks as usize)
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
    /// Pairs of ships that have stopped, taken out of `pairs` until the tick ends. So nothing that goes over
    /// the pairs can find such a ship again.
    parted: Vec<Pair>,
    pub stats: StepStats,
    pub ledger: Ledger,
    /// Crushed ground, by the world cell.
    pub dug: Vec<[i32; 3]>,
    /// Crushed ship blocks with the index of their ship.
    pub crushed: Vec<(usize, Block)>,
    /// Something went wrong, and the group is not to be used.
    pub failed: bool,
    /// Velocity and rim speed of each body, and how much faster it moves while it is pushed apart from
    /// others, for quick bounds.
    speeds: Vec<Speeds>,
    roles: Vec<Role>,
    /// The slice up to which each body has had its forces and contacts.
    until: Vec<u32>,
    glides: Vec<Glide>,
    /// Which bodies may come to ground that nobody knows, and which stopped before it, and how. Those stay
    /// there for the rest of the tick and touch nothing, but keep their speed.
    pub edge: Vec<bool>,
    stopped: Vec<Option<Still>>,
    /// Work it may do, and work spent on searches and on solving.
    pub budget: u64,
    searched: u64,
    solved: u64,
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
    /// Their energy at those.
    energy: f64,
    /// Attitudes before the substep.
    turned: Vec<DQuat>,
    /// Longest step for each pair, sets of bodies in contact, their number of contacts, and whether they
    /// take short steps.
    fits: Vec<u32>,
    root: Vec<usize>,
    weight: Vec<usize>,
    fast: Vec<bool>,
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
    /// All touches of the bricks in which blocks are about to break.
    deep: Vec<Touch>,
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
        self.parted.clear();
        self.edge.clear();
        self.stats = StepStats::default();
        self.ledger = Ledger::default();
        self.dug.clear();
        self.crushed.clear();
        self.failed = false;
        (self.searched, self.solved) = (0, 0);
    }

    /// Advances one tick, or fails as a whole.
    pub fn step(&mut self, env: &Env, terrain: &Terrain, parallel: bool) {
        // A panic in here is a bug, but it must not take the host with it.
        let run = AssertUnwindSafe(|| self.advance(env, terrain, parallel));
        if catch_unwind(run).is_err() || !self.bodies.iter().all(|b| b.fit().is_some()) {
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
        self.roles.clear();
        self.roles.resize(n, Role::Fast);
        self.until.clear();
        self.until.resize(n, 0);
        self.glides.clear();
        self.glides.resize(n, Glide::default());
        self.stopped.clear();
        self.stopped.resize(n, None);
        let mut now = 0;
        let (mut retries, mut redone) = (0, 0);
        while now < SLICES {
            let rest = MAX_STEP - now % MAX_STEP;
            Self::note_speeds(&mut self.speeds, &self.bodies, &self.glides, &self.roles);
            self.search(env, now, parallel);
            let slices = self.choose(env, now, rest);
            let anyway = retries > MAX_RETRIES;
            // An impact may throw a body further than was searched for. Then the step is not taken; the
            // speeds it would have led to are known now, so search wider and step shorter.
            let taken = self.press(env, terrain, now, rest, Role::Calm, anyway)
                && self.press(env, terrain, now, slices, Role::Fast, anyway);
            if !taken {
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
            self.travel(slices, terrain);
            now += slices;
            self.stats.substeps += 1;
            if env.crushing {
                self.crush(terrain);
                #[cfg(test)]
                tests::fail_after(!self.crushed.is_empty());
            }
        }
        self.pairs.append(&mut self.parted);
        let full = |p: &&Pair| p.crushed >= MAX_CRUSH;
        self.stats.capped = self.pairs.iter().filter(full).count() as u32;
        self.stats.work = self.searched + self.solved;
        for (b, stop) in self.bodies.iter().zip(&self.stopped) {
            debug_assert!(
                stop.is_none_or(|s| s == still(b)),
                "touched after it stopped"
            );
        }
        self.pay_back();
    }

    /// Gives pairs that held still the motion back that this took from them.
    fn pay_back(&mut self) {
        for p in &mut self.pairs {
            let owed = std::mem::take(&mut p.state.owed);
            if owed.impulse == DVec3::ZERO {
                continue;
            }
            let rot = self.bodies[p.a].rot;
            let impulse = rot * owed.impulse;
            let sides = [
                (p.a, -impulse, rot * -owed.turns[0]),
                (p.b, impulse, rot * -owed.turns[1]),
            ];
            // Energy that a share `s` of it brings: `linear * s + square * s * s`.
            let (mut linear, mut square) = (0.0, 0.0);
            for (i, push, turn) in sides {
                if let Some(b) = self.bodies.get(i) {
                    linear += push.dot(b.vel) + turn.dot(b.spin);
                    square += push.length_squared() / b.mass();
                    square += turn.dot(b.inv_world_inertia() * turn);
                }
            }
            square *= 0.5;
            // Others may have pushed since. It brings no more energy than it took.
            let energy = owed.energy.max(0.0);
            let mut share = if linear + square > energy {
                let root = (linear * linear + 4.0 * square * energy).sqrt();
                ((root - linear) / (2.0 * square)).clamp(0.0, 1.0)
            } else {
                1.0
            };
            // Nor does it make anyone too fast. Speeds are convex in the share.
            for (i, push, turn) in sides {
                if let Some(b) = self.bodies.get(i) {
                    let vel = b.vel + push / b.mass() * share;
                    let turn = b.inv_world_inertia() * turn;
                    let pace = |vel, spin| b.speed_against(vel, spin, b.limit) / b.limit;
                    let (now, then) = (pace(b.vel, b.spin), pace(vel, b.spin + turn * share));
                    if then > 1.0 {
                        share *= ((1.0 - now) / (then - now) * (1.0 - 1e-12)).clamp(0.0, 1.0);
                    }
                }
            }
            for (i, push, turn) in sides {
                if let Some(b) = self.bodies.get_mut(i) {
                    let turn = b.inv_world_inertia() * turn;
                    let mass = b.mass();
                    b.vel += push / mass * share;
                    b.spin += turn * share;
                }
            }
            self.ledger.heat -= linear * share + square * share * share;
        }
    }

    /// Brings brick lists and contacts up to date.
    fn search(&mut self, env: &Env, now: u32, parallel: bool) {
        let (bodies, speeds) = (&self.bodies, &self.speeds);
        let (roles, until) = (&self.roles, &self.until);
        // Contacts of ships that coast are good until these are solved again.
        let looks = |i: usize| {
            until
                .get(i)
                .is_some_and(|&u| u <= now || roles[i] == Role::Fast)
        };
        let searches = &mut self.work.searches;
        if searches.len() < self.pairs.len() {
            searches.resize_with(self.pairs.len(), Scratch::default);
        }
        let expect =
            |p: &Pair| (p.speed_bound(speeds).max(p.braced.0) + spare(env)).min(p.limit(bodies));
        // What is left is shared by those that have to look, and everyone may do a little.
        let due = |p: &&Pair| {
            if !looks(p.a) && !looks(p.b) {
                return false;
            }
            let step = expect(p) * step_time(MAX_STEP);
            let stale = p.state.travel > REUSE || p.state.margin < step;
            p.state.slack < step || stale && !p.state.bricks.is_empty()
        };
        let due = self.pairs.iter().filter(due).count().max(1) as u64;
        let share = self.budget.saturating_sub(self.searched) / due;
        let allowed = (
            (share / PER_TOUCH).max(LEAST_TOUCHES),
            (share as usize).max(LEAST_BRICKS),
        );
        let work = |(p, scratch): (&mut Pair, &mut Scratch)| {
            if !looks(p.a) && !looks(p.b) {
                return [0; 3];
            }
            let bound = expect(p);
            let step = bound * step_time(MAX_STEP);
            if p.state.slack < step {
                p.find_bricks(bodies, bound * TICK * 1.25);
            }
            if p.state.bricks.is_empty() {
                p.state.held.clear();
                p.state.bearing.clear();
                p.state.active.clear();
                p.state.close_accounts(0.0);
                (p.state.travel, p.state.margin) = (f64::INFINITY, f64::NEG_INFINITY);
                [0; 3]
            } else if p.state.travel > REUSE || p.state.margin < step {
                let margin = REUSE + 3.0 * step;
                p.search(bodies, (margin, allowed), parallel, scratch)
            } else {
                [0; 3]
            }
        };
        let add = |x: [u64; 3], y: [u64; 3]| [0, 1, 2].map(|i| x[i] + y[i]);
        let [looked, touches, coarse] = if parallel && self.pairs.len() > 1 {
            let pairs = self.pairs.par_iter_mut().zip(searches);
            pairs.map(work).reduce(<_>::default, add)
        } else {
            let pairs = self.pairs.iter_mut().zip(searches);
            pairs.map(work).fold(<_>::default(), add)
        };
        self.stats.touches += touches;
        self.stats.coarse += coarse as u32;
        self.searched += looked;
    }

    fn note_speeds(out: &mut Vec<Speeds>, bodies: &[Box<Body>], glides: &[Glide], roles: &[Role]) {
        let speeds = bodies
            .iter()
            .zip(glides)
            .zip(roles)
            .map(|((b, glide), role)| {
                let push = if *role == Role::Fast {
                    0.0
                } else {
                    (glide.linear - b.vel).length() + glide.turn.length() * b.radius()
                };
                (b.vel, b.rim_speed(), push)
            });
        out.clear();
        out.extend(speeds);
    }

    /// Decides who takes short steps and who coasts, and returns the longest step in which nothing near a
    /// fast body moves past the look-ahead. `rest` is what is left of the quarter tick.
    fn choose(&mut self, env: &Env, now: u32, rest: u32) -> u32 {
        let n = self.bodies.len();
        let work = &mut self.work;
        let (bodies, speeds) = (&self.bodies, &self.speeds);
        let fits = |p: &Pair| {
            let mut slices = MAX_STEP;
            if !p.state.active.is_empty() {
                let speed = p.near_speed(bodies, speeds).max(p.braced.1) + spare(env);
                let speed = speed.min(p.limit(bodies));
                while slices > 1 && speed * step_time(slices) > MAX_TRAVEL {
                    slices /= 2;
                }
            }
            slices.min(rest)
        };
        work.fits.clear();
        work.fits.extend(self.pairs.iter().map(fits));
        // Ships in contact do the same.
        work.root.clear();
        work.root.extend(0..n);
        fn root(tree: &mut [usize], mut i: usize) -> usize {
            while tree[i] != i {
                tree[i] = tree[tree[i]];
                i = tree[i];
            }
            i
        }
        for p in self
            .pairs
            .iter()
            .filter(|p| p.b != FIXED && !p.state.held.is_empty())
        {
            let (a, b) = (root(&mut work.root, p.a), root(&mut work.root, p.b));
            work.root[a.max(b)] = a.min(b);
        }
        (0..n).for_each(|i| work.root[i] = root(&mut work.root, i));
        let root = &work.root;
        work.weight.clear();
        work.weight.resize(n, 0);
        for p in &self.pairs {
            work.weight[root[p.a]] += p.state.held.len();
        }
        work.fast.clear();
        work.fast.resize(n, false);
        let tight = || {
            self.pairs
                .iter()
                .zip(&work.fits)
                .filter(|(_, f)| **f < rest)
        };
        for (p, _) in tight() {
            if p.b == FIXED || root[p.a] == root[p.b] {
                work.fast[root[p.a]] = true;
            }
        }
        // Of two that only pass each other, one watching out is enough: the one with less to carry along.
        for (p, _) in tight().filter(|(p, _)| p.b != FIXED) {
            let (a, b) = (root[p.a], root[p.b]);
            if !work.fast[a] && !work.fast[b] {
                let lighter = (work.weight[a], a) < (work.weight[b], b);
                work.fast[if lighter { a } else { b }] = true;
            }
        }
        let any = work.fast.contains(&true);
        // Contacts have to be solved for the whole set if they have to be for one.
        let due = &mut work.weight;
        due.fill(0);
        for (i, &u) in self.until.iter().enumerate() {
            due[root[i]] += (u <= now) as usize;
        }
        for i in 0..n {
            let r = root[i];
            self.roles[i] = match (work.fast[r], due[r] > 0) {
                // Nothing acts on a ship that has stopped, neither forces nor impacts.
                _ if self.stopped[i].is_some() => Role::Coasts,
                (true, _) => Role::Fast,
                (false, true) if any => Role::Calm,
                (false, true) => Role::Fast,
                (false, false) => Role::Coasts,
            };
        }
        let fast = |i: usize| self.roles.get(i) == Some(&Role::Fast);
        let mine = |(p, f): (&Pair, &u32)| if fast(p.a) || fast(p.b) { *f } else { rest };
        let slices = self.pairs.iter().zip(&work.fits).map(mine).min();
        slices.unwrap_or(rest)
    }

    /// Applies forces and contacts for a step to all bodies of a role, or returns false and changes nothing
    /// but the expected speeds. With `anyway` it goes on whatever the speeds.
    fn press(
        &mut self,
        env: &Env,
        terrain: &Terrain,
        now: u32,
        slices: u32,
        role: Role,
        anyway: bool,
    ) -> bool {
        if !self.roles.contains(&role) {
            self.work.contacts.clear();
            self.work.pushes.clear();
            return true;
        }
        let h = step_time(slices);
        let (roles, until) = (&self.roles, &self.until);
        let work = &mut self.work;
        let mut shed = 0.0;
        work.before.clear();
        work.before
            .extend(self.bodies.iter().map(|b| (b.vel, b.spin)));
        for (i, b) in self.bodies.iter_mut().enumerate() {
            // Forces may have been applied ahead, before it was touched.
            if roles[i] == role && until[i] <= now {
                b.push_velocity(env, h);
                shed += b.limit_speed(DVec3::ZERO, b.limit);
            }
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
            if p.state.held.is_empty() || roles[p.a] != role {
                continue;
            }
            let (a, b) = (&*self.bodies[p.a], self.bodies.get(p.b).map(|b| &**b));
            let own = a.frame();
            let frame = b.map_or_else(|| a.ground.frame(), |b| b.frame());
            let centre = b.map_or(DVec3::ZERO, |b| b.pos);
            let gave = p.state.accounts.iter().any(|a| a.gave);
            let mut dent = p.state.accounts.iter().fold(0.0, |m: f64, a| m.max(a.dent));
            for (i, held) in p.state.held.iter_mut().enumerate() {
                let (on_a, on_b) = (own.apply(held.anchor), frame.apply(held.touch.point));
                let normal = frame.rot * held.touch.normal;
                let gap = held.touch.gap + (on_a - on_b).dot(normal);
                let strength = if env.crushing {
                    let hull = &a.hull;
                    let own = hull.strength(cell_at(&hull.shape, held.touch.ball()));
                    let there = |shape| cell_at(shape, held.touch.cell);
                    let other = match b {
                        Some(b) => b.hull.strength(there(&b.hull.shape)),
                        None => {
                            let cell = there(&a.ground.shape);
                            terrain.strength_at(a.ground.to_world(cell))
                        }
                    };
                    own.min(other) * held.blocks
                } else {
                    f64::INFINITY
                };
                // A pair that broke all it may holds still, see [`Owed`].
                let full = p.crushed >= MAX_CRUSH;
                let limit = if full { f64::INFINITY } else { strength * h };
                let point = (on_a + on_b) * 0.5;
                let mut contact = Contact::new(
                    &work.movers,
                    (p.a, p.b),
                    (point - a.pos, point - centre),
                    normal,
                    -gap.max(0.0) / h,
                    limit,
                    held.force.map(|f| f * h),
                );
                contact.soft = strength.is_finite();
                work.contacts.push(contact);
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
        let bodies = &self.bodies;
        let pace = |i: usize, vel: DVec3, spin: DVec3| {
            let b = &bodies[i];
            b.speed_against(vel, spin, b.limit) / b.limit
        };
        // No single step may take all that is left.
        let budget = self.budget;
        let allowance = |solved: u64| budget.saturating_sub(solved) / 4;
        let rounds = (ROUNDS * slices / MAX_STEP).max(2);
        let outcome = work.solver.solve(
            &mut work.contacts,
            &mut work.movers,
            &work.centres,
            &Rules {
                friction: env.friction,
                closed: EXACT,
                tolerance,
                allowance: allowance(self.solved),
                rounds,
                strict: true,
                pace: Some(&pace),
            },
        );
        self.solved += outcome.work;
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
        let sunk = |(c, owner): (&Contact, _)| push(owner) > 0.0 && !c.gave;
        let mut pushable = true;
        if work.contacts.iter().zip(&work.owners).any(sunk) {
            for (c, owner) in work.contacts.iter().zip(&work.owners) {
                let (at, i) = *owner;
                let floor = if c.gave {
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
                    allowance: allowance(self.solved),
                    rounds,
                    strict: false,
                    pace: None,
                },
            );
            self.stats.newton_steps += pushed.newton_steps;
            self.solved += pushed.work;
            pushable = pushed.stuck == 0;
        }

        // Contact is settled; what pushing does to speeds is taken back below.
        work.energy = 0.0;
        work.turned.clear();
        work.turned.extend(self.bodies.iter().map(|b| b.rot));
        let bodies = self.bodies.iter_mut().zip(&work.movers).zip(roles);
        for ((b, m), _) in bodies.filter(|(_, r)| **r == role) {
            if !work.pushes.is_empty() {
                work.energy += b.kinetic_energy();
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
        for (i, b) in self
            .bodies
            .iter()
            .enumerate()
            .filter(|(i, _)| roles[*i] == role)
        {
            self.speeds[i] = (b.vel, b.rim_speed(), 0.0);
        }
        let fast = |i: usize| roles.get(i) == Some(&Role::Fast);
        let calm = |i: usize| roles.get(i) == Some(&Role::Calm);
        let concerned = |p: &Pair| match role {
            Role::Fast => fast(p.a) || fast(p.b),
            _ => !fast(p.a) && !fast(p.b) && (calm(p.a) || calm(p.b)),
        };
        let pairs = self.pairs.iter_mut().filter(|p| concerned(p));
        if !Self::is_covered(&self.bodies, &self.speeds, pairs, h) && !anyway {
            for (b, before) in self.bodies.iter_mut().zip(&work.before) {
                (b.vel, b.spin) = *before;
            }
            return false;
        }
        self.ledger.limited += shed;
        self.ledger.heat += stuck_heat;
        self.stats.stuck += outcome.stuck;
        self.stats.rough += outcome.rough;
        self.stats.damped += outcome.damped;
        self.stats.yielded += outcome.yielded;
        self.stats.residual = self.stats.residual.max(outcome.residual);
        self.stats.newton_steps += outcome.newton_steps;
        self.stats.contacts += work.contacts.len() as u64;
        for (c, &(at, i)) in work.contacts.iter().zip(&work.owners) {
            let a = self.pairs[at].a;
            let full = self.pairs[at].crushed >= MAX_CRUSH;
            let state = &mut self.pairs[at].state;
            state.held[i].force = c.impulse.map(|v| v / h);
            if c.impulse == [0.0; 3] {
                continue;
            }
            let (normal, friction) = c.absorbed(&work.solved);
            self.ledger.heat += friction;
            if c.gave {
                self.ledger.crushing += normal;
                let account = &mut state.accounts[state.held[i].direction()];
                account.work += normal;
                account.gave = true;
                continue;
            }
            self.ledger.heat += normal;
            if full {
                let back = self.bodies[a].rot.conjugate();
                let impulse = c.world_impulse();
                let owed = &mut state.owed;
                owed.impulse += back * impulse;
                owed.turns[0] += back * c.ra.cross(impulse);
                owed.turns[1] -= back * c.rb.cross(impulse);
                owed.energy += normal + friction;
            }
        }
        for (c, &(at, i)) in work.pushes.iter().zip(&work.pushed) {
            self.pairs[at].state.held[i].push_force = c.impulse[0] / h;
        }
        for i in (0..self.bodies.len()).filter(|&i| roles[i] == role) {
            let b = &mut self.bodies[i];
            // Without contact the mean of old and new speed makes a constant pull exact.
            if work.touching[i] {
                self.glides[i].linear = b.vel;
            } else if self.until[i] <= now {
                self.glides[i].linear = (work.before[i].0 + b.vel) * 0.5;
            }
            self.glides[i].turn = DVec3::ZERO;
            if role == Role::Calm && !work.pushes.is_empty() {
                self.glides[i].turn = b.spin - work.kept[i].1;
                (b.vel, b.spin) = work.kept[i];
            }
            self.until[i] = self.until[i].max(now + slices);
        }
        true
    }

    /// Moves all bodies for a step, and takes back what pushing apart did to the speeds of fast ones.
    /// Coasting ones never got such a speed.
    fn travel(&mut self, slices: u32, terrain: &Terrain) {
        let h = step_time(slices);
        let work = &mut self.work;
        work.shift.clear();
        let mut stops = Vec::new();
        for (i, b) in self.bodies.iter_mut().enumerate() {
            if self.stopped[i].is_some() {
                b.age += slices as u64;
                work.shift.push(DVec3::ZERO);
                continue;
            }
            let (pos, rot, spin) = (b.pos, b.rot, b.spin);
            let linear = self.glides[i].linear;
            b.move_by(linear, h);
            b.age += slices as u64;
            work.shift.push(linear * h);
            self.moved[i].0 += linear * h;
            let turn = self.glides[i].turn;
            self.moved[i].1 += (b.rim_speed() + turn.length() * b.radius()) * h;
            if turn != DVec3::ZERO {
                // Turning the spin along keeps the energy; a trace of angular momentum goes missing.
                let turn = DQuat::from_scaled_axis(turn * h);
                b.rot = (turn * b.rot).normalize();
                b.spin = turn * b.spin;
            }
            b.hold_back();
            if self.edge[i] {
                let [lo, hi] = b.aabb();
                if !b.ground.is_known(terrain, lo, hi) {
                    (b.pos, b.rot, b.spin) = (pos, rot, spin);
                    *work.shift.last_mut().unwrap() = DVec3::ZERO;
                    stops.push(i);
                }
            }
            if self.roles[i] != Role::Fast {
                continue;
            }
            let m = &mut work.movers[i];
            (m.spin, m.inertia, m.inv_inertia) = (b.spin, b.world_inertia(), b.inv_world_inertia());
        }
        Self::note_speeds(&mut self.speeds, &self.bodies, &self.glides, &self.roles);
        for p in &mut self.pairs {
            let bound = p.speed_bound(&self.speeds) * h;
            p.state.slack -= bound;
            p.state.margin -= bound;
            if !p.state.active.is_empty() {
                let travel = p.near_speed(&self.bodies, &self.speeds) * h;
                p.state.travel += travel;
                p.state.accounts.iter_mut().for_each(|a| a.idle += travel);
            }
        }
        if !work.pushes.is_empty() {
            for c in &work.pushes {
                c.undo(&mut work.movers, &work.shift);
            }
            let fast = |i: &usize| self.roles[*i] == Role::Fast;
            for i in (0..self.bodies.len()).filter(fast) {
                let m = &work.movers[i];
                (self.bodies[i].vel, self.bodies[i].spin) = (m.vel, m.spin);
            }
            // Taking a push back where the ships are now keeps momentum exactly, and energy but nearly.
            // It may cost some. It may not make any: then every ship gets back the speeds it had, turned
            // with it, and a trace of angular momentum goes missing instead.
            let total = |bodies: &[Box<Body>]| {
                let fast = (0..bodies.len()).filter(fast);
                fast.map(|i| bodies[i].kinetic_energy()).sum::<f64>()
            };
            let kept = work.energy;
            if total(&self.bodies) > kept {
                for i in (0..self.bodies.len()).filter(fast) {
                    let ((vel, spin), rot) = (work.kept[i], work.turned[i]);
                    let b = &mut self.bodies[i];
                    (b.vel, b.spin) = (vel, b.rot * (rot.conjugate() * spin));
                }
            }
            self.ledger.heat += kept - total(&self.bodies);
        }
        for (i, b) in self.bodies.iter().enumerate() {
            if self.roles[i] == Role::Fast && work.touching[i] {
                self.glides[i].linear = b.vel;
            }
        }
        if stops.is_empty() {
            return;
        }
        for i in stops {
            self.stopped[i] = Some(still(&self.bodies[i]));
        }
        let stopped = |i: usize| self.stopped.get(i).is_some_and(|s| s.is_some());
        let parted = self
            .pairs
            .extract_if(.., |p| stopped(p.a) || stopped(p.b))
            .map(|mut p| {
                p.state.let_go();
                p
            });
        self.parted.extend(parted);
    }

    /// Whether the speeds after the impacts stay within what was searched. If not, notes the speeds to
    /// expect.
    fn is_covered<'p>(
        bodies: &[Box<Body>],
        speeds: &[Speeds],
        pairs: impl Iterator<Item = &'p mut Pair>,
        h: f64,
    ) -> bool {
        let mut covered = true;
        for p in pairs {
            let far = p.speed_bound(speeds);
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
                let near = p.near_speed(bodies, speeds);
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
        for p in &mut self.pairs {
            let count = &mut p.crushed;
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
                        let ground = &self.bodies[p.a].ground.shape;
                        let c = cell_at(ground, cell);
                        (c, ground.solid.get(c))
                    }
                };
                if !there || !hull.shape.solid.get(ball_cell) {
                    continue;
                }
                let own = hull.strength(ball_cell);
                let other = self.bodies.get(p.b).map_or_else(
                    || terrain.strength_at(self.bodies[p.a].ground.to_world(target_cell)),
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
                    None => {
                        let cell = self.bodies[p.a].ground.to_world(target_cell);
                        self.bodies.iter_mut().for_each(|b| b.ground.dig(cell));
                        self.dug.push(cell);
                    }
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
            let target = target(&self.bodies, p.a, p.b);
            p.state.held.retain(|h| {
                hull.shape.solid.get(cell_at(&hull.shape, h.touch.ball()))
                    && target.solid.get(cell_at(target, h.touch.cell))
            });
            if new_brick[p.a] {
                p.state.slack = f64::NEG_INFINITY;
                p.state.travel = f64::INFINITY;
            }
        }
    }
}

/// What the blocks of `a` can touch: `b`, or the ground if there is none.
fn target(bodies: &[Box<Body>], a: usize, b: usize) -> &Shape {
    let ground = || &bodies[a].ground.shape;
    bodies.get(b).map_or_else(ground, |b| &b.hull.shape)
}

/// Map from the balls' hull space into the target's, and the target. Without `b` that is the ground.
pub(crate) fn relative<'w>(a: &'w Body, b: Option<&'w Body>) -> (Rigid, &'w Shape) {
    let ground = || (a.ground.frame(), &a.ground.shape);
    let (frame, shape) = b.map_or_else(ground, |b| (b.frame(), &b.hull.shape));
    (a.frame().relative_to(&frame), shape)
}

impl Pair {
    fn sides<'w>(&self, bodies: &'w [Box<Body>]) -> (&'w Body, Option<&'w Body>) {
        (&bodies[self.a], bodies.get(self.b).map(|b| &**b))
    }

    fn find_bricks(&mut self, bodies: &[Box<Body>], travel: f64) {
        let (a, b) = self.sides(bodies);
        self.state.find_bricks(a, b, travel);
    }

    /// Searches contacts afresh, keeping the force of those that were there before. Beyond the touches
    /// and bricks `allowed` it looks at a sample, in which each touch stands for its neighbours too.
    /// Returns the work this took, the touches in it, and one if it was a sample.
    fn search(
        &mut self,
        bodies: &[Box<Body>],
        (margin, allowed): (f64, (u64, usize)),
        parallel: bool,
        scratch: &mut Scratch,
    ) -> [u64; 3] {
        let (a, b) = self.sides(bodies);
        let (map, target) = relative(a, b);
        let balls = &a.hull.shape;
        let state = &mut self.state;
        let mut sample = Sample {
            turn: state.turn,
            ..Sample::ALL
        };
        if state.bricks.len() > allowed.1 {
            // Odd, so that it does not keep step with the rows of bricks in a box.
            sample.bricks = state.bricks.len().div_ceil(allowed.1) | 1;
        }
        let from = Some((&state.bricks[..], sample));
        near_bricks(balls, target, &map, margin, from, &mut state.active);
        state.margin = margin;
        let bricks = (state.bricks.len() / sample.bricks) as u64;
        let (mut lo, mut hi) = ([i32::MAX; 3], [0; 3]);
        for &i in &state.active {
            let brick = balls.brick_at(i);
            for a in 0..3 {
                (lo[a], hi[a]) = (lo[a].min(brick[a]), hi[a].max(brick[a] + 1));
            }
        }
        state.around = [lo, hi].map(|c| DVec3::from_array(c.map(|v| v as f64 * BRICK as f64)));
        let Scratch {
            found,
            parts,
            reducer,
            deep,
        } = scratch;
        let active = &state.active;
        // A flat face has 64 blocks a brick. Most listed bricks turn out to be out of reach, so where that
        // would be too much, a sample tells how much there really is.
        let rate = |blocks: u64, room: u64| blocks.div_ceil(room).next_power_of_two() as u32;
        sample.every = rate(active.len() as u64 * 64, allowed.0);
        let least = allowed.0 <= LEAST_TOUCHES;
        let mut unseen = 1.0;
        found.clear();
        let mut count;
        if sample.every == 1 && !least {
            // A surface rougher than that may overdraw the budget, once.
            if parallel && active.len() > SPLIT {
                // Chunks come back in list order, so the result is the same as from one thread.
                let chunks = active.len().div_ceil(SPLIT / 2);
                if parts.len() < chunks {
                    parts.resize_with(chunks, Vec::new);
                }
                let each = active.par_chunks(SPLIT / 2).zip(&mut parts[..chunks]);
                each.for_each(|(bricks, out)| {
                    out.clear();
                    let bricks = bricks.iter().copied();
                    touches(balls, target, &map, bricks, sample, usize::MAX, out);
                });
                let parts = parts[..chunks].iter();
                parts.for_each(|p| found.extend_from_slice(p));
            } else {
                let bricks = active.iter().copied();
                touches(balls, target, &map, bricks, sample, usize::MAX, found);
            }
            count = found.len() as u64;
        } else {
            // What is allowed is a ceiling here. Bricks come in an order in which any number of them is an
            // even sample, so it does no harm to stop, and those that were seen stand for the others.
            let n = active.len();
            let order = || spread(n).map(|i| active[i]);
            let most = allowed.0 as usize;
            let looked = touches(balls, target, &map, order(), sample, most, found);
            count = found.len() as u64;
            unseen = n as f64 / looked.max(1) as f64;
            let room = allowed.0 - count;
            if looked == n && room > 0 && sample.every > 1 {
                let finer = rate(count * sample.every as u64, room);
                if finer < sample.every {
                    sample.every = finer;
                    found.clear();
                    let most = room as usize;
                    let looked = touches(balls, target, &map, order(), sample, most, found);
                    count += found.len() as u64;
                    unseen = n as f64 / looked.max(1) as f64;
                }
            }
        }
        let weight = sample.weight() * unseen;
        let coarse = weight > 1.0;
        state.turn = state.turn.wrapping_add(coarse as u32);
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
                blocks: blocks * weight,
            });
        }
        state.travel = 0.0;
        state.bearing.clear();
        for t in found.iter().filter(|t| t.gap < BEARING) {
            state.accounts[direction(t.normal)].idle = 0.0;
        }
        // Blocks break one by one, so where some are about to, all around them are needed.
        let breaks = |t: &&Touch| {
            t.gap < -DEEP || t.gap < BEARING && state.accounts[direction(t.normal)].work > 0.0
        };
        if coarse && found.iter().any(|t| breaks(&t)) {
            let brick = |t: &Touch| {
                let c = cell_at(balls, t.ball());
                balls.brick_index(c.map(|v| v / BRICK)) as u32
            };
            let mut near: Vec<u32> = found.iter().filter(breaks).map(brick).collect();
            near.sort_unstable();
            near.dedup();
            let first = state.turn as usize % near.len();
            near.rotate_left(first);
            near.truncate(2 * MAX_CRUSH / 64);
            deep.clear();
            let most = 2 * MAX_CRUSH;
            touches(
                balls,
                target,
                &map,
                near.into_iter(),
                Sample::ALL,
                most,
                deep,
            );
            count += deep.len() as u64;
            std::mem::swap(found, deep);
        }
        let bearing = found.iter().filter(|t| t.gap < BEARING);
        state
            .bearing
            .extend(bearing.map(|t| (t.gap, t.ball(), t.cell, direction(t.normal) as u8)));
        state.bearing.sort_unstable_by(|x, y| {
            x.0.total_cmp(&y.0)
                .then((x.1, x.2, x.3).cmp(&(y.1, y.2, y.3)))
        });
        state.close_accounts(GRACE);
        [bricks + count * PER_TOUCH, count, coarse as u64]
    }

    /// The closing speed that the limits of the two ships leave possible.
    fn limit(&self, bodies: &[Box<Body>]) -> f64 {
        let (a, b) = self.sides(bodies);
        a.limit + b.map_or(0.0, |b| b.limit)
    }

    /// Bound on the closing speed of any two points of the pair.
    fn speed_bound(&self, speeds: &[Speeds]) -> f64 {
        let (vel, rim, push) = speeds[self.a];
        let other = speeds.get(self.b).copied().unwrap_or_default();
        (vel - other.0).length() + rim + other.1 + push + other.2
    }

    /// The same bound over the active bricks only. A long ship turns fast at its ends, but only the part
    /// near the other body limits the substep.
    fn near_speed(&self, bodies: &[Box<Body>], speeds: &[Speeds]) -> f64 {
        let (a, b) = self.sides(bodies);
        let (vel, spin, centre) = b.map_or_else(Default::default, |b| (b.vel, b.spin, b.pos));
        let frame = a.frame();
        // Speed difference at p is `base + turn x p`.
        let turn = a.spin - spin;
        let base = a.vel - vel - a.spin.cross(a.pos) + spin.cross(centre);
        // The speed of a rigid motion grows outwards on every line, so a corner of the box is fastest.
        let [lo, hi] = self.state.around;
        let at = |i: usize| {
            let side = |a: usize| if i >> a & 1 == 0 { lo[a] } else { hi[a] };
            let corner = frame.apply(DVec3::new(side(0), side(1), side(2)));
            (base + turn.cross(corner)).length_squared()
        };
        let fastest = (0..8).map(at).fold(0.0, f64::max);
        let push = speeds[self.a].2 + speeds.get(self.b).map_or(0.0, |s| s.2);
        (fastest.sqrt() + push).min(self.speed_bound(speeds))
    }
}

impl Held {
    fn direction(&self) -> usize {
        direction(self.touch.normal)
    }
}

/// Brick lists are made with a margin of a ball and what it looks ahead.
pub(crate) const NEAR: f64 = 3.0;

impl PairState {
    /// Whether some listed brick comes close enough to touch when the two move `travel` in all.
    pub fn can_meet(&self, a: &Body, b: &Body, travel: f64) -> bool {
        let (map, target) = relative(a, Some(b));
        any_near(&a.hull.shape, target, &map, travel, &self.bricks)
    }

    /// Touches nothing any more for the rest of the tick. Whoever calls this makes the pair look again after.
    fn let_go(&mut self) {
        self.close_accounts(0.0);
        self.bricks.clear();
        self.active.clear();
        self.held.clear();
        self.bearing.clear();
        self.slack = f64::NEG_INFINITY;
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

    /// Takes note that a cell of the ground changed `away` from the ship. A new block may be missing from
    /// lists that reach that far. Contacts keep their forces, so that a ship at rest stays at rest.
    pub fn ground_changed(&mut self, away: f64, new: bool) {
        if new && away <= self.slack + NEAR {
            self.slack = f64::NEG_INFINITY;
        }
        if away <= NEAR + self.travel.min(1.0) {
            self.travel = f64::INFINITY;
        }
    }

    /// The ship has another copy of the ground, so the places of its contacts mean nothing any more. They are
    /// searched again before anyone reads them, and keep their forces.
    pub fn new_copy(&mut self) {
        self.travel = f64::INFINITY;
    }

    /// Whether [`PairState::ground_changed`] could still make a difference `away` from the ship or further.
    pub fn minds_ground(&self, away: f64, new: bool) -> bool {
        let lists = new && self.slack != f64::NEG_INFINITY && away <= self.slack + NEAR;
        lists || self.travel != f64::INFINITY && away <= NEAR + self.travel.min(1.0)
    }

    pub fn find_bricks(&mut self, a: &Body, b: Option<&Body>, travel: f64) {
        let (map, target) = relative(a, b);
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
