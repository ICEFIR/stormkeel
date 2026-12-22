//! The world: ships, terrain, characters and the 20 Hz tick.

use glam::{DQuat, DVec3};
use neutron_sim::handles::SlotHandle;
use rayon::prelude::*;

use crate::body::{Body, Env};
use crate::character::{Character, Near};
use crate::contact::Rigid;
use crate::digest::{Digest, Digested};
use crate::grid::{BRICK, BitGrid, Shape};
pub use crate::group::GROUND;
use crate::group::{Group, Ledger, Pair, PairState};
use crate::hull::{Block, Damage, Hull, MAX_DEBRIS, Refused};
use crate::solver::FIXED;

/// Seconds per tick.
pub const TICK: f64 = 0.05;
/// Fastest any block of any ship may move, m/s: 50 blocks a tick. Faster ships are slowed as a whole.
pub const MAX_SPEED: f64 = 1000.0;
/// Farthest from the origin along each axis that ships can go, in blocks.
pub const FAR: f64 = 1e8;
/// A blow may give a ship this many times the speed of the fastest ship it could touch, plus the speed
/// that covers `SHOVE` blocks in a tick.
const LEVERAGE: f64 = 2.0;
const SHOVE: f64 = 0.75;
/// Severed parts smaller than this become debris.
pub const MIN_PART: u64 = 64;
/// A ship crushed down to fewer blocks than this is gone.
const REMNANT: u64 = 8;
/// Crushed ships are checked for loose parts every so many ticks, each in its turn.
const SPLIT_EVERY: u64 = 4;

/// Fixed blocks.
#[derive(Clone)]
pub struct Terrain {
    pub(crate) shape: Shape,
    /// World position of cell zero of `shape`.
    pub(crate) origin: DVec3,
    /// Force in newtons that crushes one block.
    pub(crate) strength: f64,
    /// Follows every change to the blocks.
    hash: u64,
}

impl Terrain {
    /// Terrain from blocks whose cell zero lies at `origin`.
    pub fn new(solid: &BitGrid, origin: DVec3, strength: f64) -> Result<Self, Refused> {
        let cells = solid.dims.map(|d| d as i64 + 3 * BRICK as i64);
        let many = cells.iter().try_fold(1i64, |n, &d| n.checked_mul(d));
        let near = origin.is_finite() && origin.abs().max_element() <= FAR;
        if !near || many.is_none_or(|n| n > i32::MAX as i64) {
            return Err(Refused::TooLarge);
        }
        if strength.is_nan() || strength <= 0.0 {
            return Err(Refused::BadMaterial(0));
        }
        // Contact looks at the neighbours of every block, so there has to be room around all of them.
        let shape = Shape::new(solid.padded());
        let mut hash = Digest::default();
        shape.solid.digest(&mut hash);
        Ok(Self {
            shape,
            origin: origin - BRICK as f64,
            strength,
            hash: hash.0,
        })
    }

    pub fn shape(&self) -> &Shape {
        &self.shape
    }

    pub fn frame(&self) -> Rigid {
        Rigid {
            rot: glam::DMat3::IDENTITY,
            shift: self.origin,
        }
    }

    fn dig(&mut self, c: [i32; 3]) {
        self.shape.remove(c);
        let mut hash = Digest(self.hash);
        c.digest(&mut hash);
        self.hash = hash.0;
    }
}

#[derive(Default)]
struct Slot {
    generation: u32,
    body: Option<Box<Body>>,
}

/// Work done in the last tick, for profiling and tests.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct StepStats {
    pub groups: u32,
    /// Pairs whose boxes were close enough to look at.
    pub pairs: u32,
    /// Substeps of the group that took most.
    pub substeps: u32,
    pub touches: u64,
    pub contacts: u64,
    pub newton_steps: u32,
    /// Fastest speed at which a contact that should hold still closed, m/s.
    pub residual: f64,
    /// Sets of ships whose contacts could not be solved, so that they stuck together instead.
    pub stuck: u32,
    /// Sets of ships whose solution was drawn towards sticking together, because it would have added
    /// energy.
    pub damped: u32,
    /// Energy taken from ships that would have been faster than their limit, see [`crate::group`].
    pub limited: f64,
    /// Pairs that crushed as many blocks as one tick may; the rest of the blow met unyielding blocks.
    pub capped: u32,
    /// Ships whose state came in broken, and groups that moved on without contact because one came out
    /// broken.
    pub faults: u32,
    /// Ships that came with loads that are not numbers. The loads were dropped.
    pub bad_loads: u32,
}

/// What contact destroyed in one tick, for the host to show and to mirror.
#[derive(Default)]
pub struct Wreckage {
    /// Crushed blocks in host coordinates of the ship that had them.
    pub blocks: Vec<(SlotHandle, Block)>,
    /// Crushed terrain, in cells of its shape.
    pub terrain: Vec<[i32; 3]>,
    /// Ships that broke, with the parts that came off.
    pub splits: Vec<(SlotHandle, Vec<SlotHandle>)>,
    /// Fragments too small to live on, also in host coordinates of their ship: the first
    /// [`MAX_DEBRIS`] blocks of this tick, for show. The sections they left are marked dirty.
    pub debris: Vec<(SlotHandle, Block)>,
    /// How many such blocks there were in all.
    pub debris_count: u64,
}

/// Why a ship cannot enter the world.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Unwelcome {
    /// Another ship has this id, or it is [`GROUND`].
    IdTaken,
    /// Position, attitude or velocity is not a number, the attitude is no rotation, or the ship is
    /// beyond [`FAR`].
    NotFinite,
}

pub struct World {
    pub env: Env,
    pub(crate) terrain: Terrain,
    pub characters: Vec<Character>,
    pub stats: StepStats,
    pub wreckage: Wreckage,
    /// Energy taken by contacts since the world began.
    pub ledger: Ledger,
    tick: u64,
    slots: Vec<Slot>,
    free: Vec<u32>,
    /// Ids and slots of all ships, by id. The id decides every order in the world, so neither the slot
    /// nor the moment a ship was made has any influence.
    live: Vec<(u64, usize)>,
    /// What pairs of ships remember, by ids; [`GROUND`] stands for the terrain.
    memory: Vec<((u64, u64), PairState)>,
    plan: Plan,
    pool: Option<rayon::ThreadPool>,
    /// Broken states found between ticks.
    faults: u32,
    /// Memory for moving characters.
    near: Near,
}

/// Memory for planning a tick, reused from tick to tick.
#[derive(Default)]
struct Plan {
    groups: Vec<Group>,
    /// Groups in use this tick.
    count: usize,
    before: Vec<Option<(DVec3, DQuat)>>,
    /// Speed to expect of each ship, and the most it is allowed.
    speed: Vec<f64>,
    limit: Vec<f64>,
    boxes: Vec<[DVec3; 2]>,
    /// Ships by the low end of their box, and those the sweep is passing through.
    sweep: Vec<usize>,
    open: Vec<usize>,
    /// Pairs found so far this tick, and those the last sweep added.
    met: Vec<(usize, usize)>,
    fresh: Vec<(usize, usize)>,
    near: Vec<(usize, usize, PairState)>,
    root: Vec<usize>,
    place: Vec<(usize, usize)>,
    moved: Vec<(DVec3, f64)>,
}

/// Outcome of [`World::break_blocks`].
#[derive(Default)]
pub struct Broken {
    pub removed: Vec<Block>,
    pub severed: Vec<SlotHandle>,
    /// The first [`MAX_DEBRIS`] blocks of fragments too small to live on, and how many there were.
    pub debris: Vec<Block>,
    pub debris_count: u64,
}

impl World {
    /// `threads` only changes speed: contact groups share nothing, and inside one only searches that
    /// write to separate places run at the same time, so results do not depend on it. If the threads
    /// cannot be had, the world runs on the caller's.
    pub fn new(terrain: Terrain, env: Env, threads: usize) -> Self {
        let build = || rayon::ThreadPoolBuilder::new().num_threads(threads).build();
        Self {
            env,
            terrain,
            characters: Vec::new(),
            stats: StepStats::default(),
            wreckage: Wreckage::default(),
            ledger: Ledger::default(),
            tick: 0,
            slots: Vec::new(),
            free: Vec::new(),
            live: Vec::new(),
            memory: Vec::new(),
            plan: Plan::default(),
            faults: 0,
            near: Near::default(),
            pool: (threads > 1).then(build).and_then(Result::ok),
        }
    }

    /// The whole tick-side cost of creating a ship: the body arrives finished from a worker. `id` names
    /// the ship for good, across saves and servers. Equal worlds give equal ids to equal ships. A ship
    /// faster than [`MAX_SPEED`] is slowed. If its blocks do not hang together, it parts on the first tick.
    pub fn insert(&mut self, id: u64, mut body: Box<Body>) -> Result<SlotHandle, Unwelcome> {
        if !body.is_sound() {
            return Err(Unwelcome::NotFinite);
        }
        if id == GROUND || self.live.binary_search_by_key(&id, |l| l.0).is_ok() {
            return Err(Unwelcome::IdTaken);
        }
        self.ledger.limited += body.limit_speed(MAX_SPEED);
        Ok(self.admit(id, body))
    }

    /// Adds a sound ship under an id that is free.
    fn admit(&mut self, id: u64, mut body: Box<Body>) -> SlotHandle {
        body.id = id;
        body.fresh = true;
        body.note_pose();
        body.mark_sound();
        let index = self.free.pop().unwrap_or_else(|| {
            self.slots.push(Slot::default());
            self.slots.len() as u32 - 1
        });
        self.slots[index as usize].body = Some(body);
        let at = self.live.partition_point(|l| l.0 < id);
        self.live.insert(at, (id, index as usize));
        self.handle(index as usize)
    }

    pub fn terrain(&self) -> &Terrain {
        &self.terrain
    }

    /// Replaces the ground, for instance after the host changed it.
    pub fn set_terrain(&mut self, terrain: Terrain) {
        self.terrain = terrain;
        self.forget_contacts(GROUND);
    }

    /// Takes a ship out. The host may drop it on a worker.
    pub fn remove(&mut self, handle: SlotHandle) -> Option<Box<Body>> {
        self.get(handle)?;
        let at = self.place_of(handle);
        let (id, _) = self.live.remove(at);
        self.forget_contacts(id);
        let slot = &mut self.slots[handle.index as usize];
        slot.generation += 1;
        self.free.push(handle.index);
        let body = slot.body.take()?;
        for c in &mut self.characters {
            if c.aboard == Some(handle) {
                c.step_off(&body);
            }
        }
        Some(body)
    }

    pub fn get(&self, handle: SlotHandle) -> Option<&Body> {
        let slot = self.slots.get(handle.index as usize)?;
        slot.body
            .as_deref()
            .filter(|_| slot.generation == handle.generation)
    }

    pub fn get_mut(&mut self, handle: SlotHandle) -> Option<&mut Body> {
        let slot = self.slots.get_mut(handle.index as usize)?;
        slot.body
            .as_deref_mut()
            .filter(|_| slot.generation == handle.generation)
    }

    /// All ships, by id.
    pub fn bodies(&self) -> impl Iterator<Item = (SlotHandle, &Body)> {
        let body = |&(_, i): &(u64, usize)| Some((self.handle(i), self.slots[i].body.as_deref()?));
        self.live.iter().filter_map(body)
    }

    fn handle(&self, index: usize) -> SlotHandle {
        SlotHandle {
            index: index as u32,
            generation: self.slots[index].generation,
        }
    }

    /// Where a ship of this world stands in `live`.
    fn place_of(&self, handle: SlotHandle) -> usize {
        let is_it = |l: &(u64, usize)| l.1 == handle.index as usize;
        self.live.iter().position(is_it).unwrap()
    }

    fn forget_contacts(&mut self, id: u64) {
        let ledger = &mut self.ledger;
        self.memory.retain_mut(|(ids, state)| {
            let concerned = ids.0 == id || ids.1 == id;
            if concerned {
                state.end(ledger);
            }
            !concerned
        });
    }

    /// Checks what the host may have done to a ship through [`World::get_mut`].
    fn check(&mut self, at: usize) {
        let (id, slot) = self.live[at];
        let body = self.slots[slot].body.as_deref_mut().unwrap();
        if !body.is_sound() {
            body.recover();
            self.faults += 1;
        }
        self.ledger.limited += body.limit_speed(MAX_SPEED);
        let same = std::mem::replace(&mut body.id, id) == id;
        if !body.note_pose() || !same {
            // Moved by hand, so contacts have to be searched from nothing.
            self.forget_contacts(id);
        }
    }

    /// Breaks blocks given in host coordinates. Severed parts join the world at once; a ship that
    /// loses its last block disappears. Fragments go at once too, or over the next ticks if there are
    /// very many.
    pub fn break_blocks(&mut self, handle: SlotHandle, cells: &[[i32; 3]]) -> Option<Broken> {
        let hull = &self.get(handle)?.hull;
        if !cells.iter().any(|&c| hull.has_block(c)) {
            // A miss leaves no trace at all.
            return Some(Broken::default());
        }
        self.check(self.place_of(handle));
        let mut damage = self.get_mut(handle)?.hull.break_blocks(cells, MIN_PART);
        let removed = std::mem::take(&mut damage.removed);
        let mut broken = Broken {
            debris: std::mem::take(&mut damage.debris),
            debris_count: damage.debris_count,
            severed: Vec::new(),
            removed,
        };
        if !broken.removed.is_empty() || broken.debris_count > 0 || !damage.severed.is_empty() {
            broken.severed = self.take_damage(handle, damage.severed);
        }
        Some(broken)
    }

    /// Breaks blocks like [`World::break_blocks`], but leaves the check for loose parts to the next
    /// ticks, where it runs on the workers. This is the call for weapons.
    pub fn hit(&mut self, handle: SlotHandle, cells: &[[i32; 3]]) -> Vec<Block> {
        let has_block = |b: &Body| cells.iter().any(|&c| b.hull.has_block(c));
        if !self.get(handle).is_some_and(has_block) {
            return Vec::new();
        }
        let at = self.place_of(handle);
        self.check(at);
        let id = self.live[at].0;
        let body = self.get_mut(handle).unwrap();
        let (mut lost, mut new_brick) = (Vec::new(), false);
        for &host in cells {
            // The last block stays, so that the body keeps a mass until the next tick clears it away.
            if body.hull.blocks > 1 {
                let (block, first) = body.hull.crush(body.hull.to_hull(host));
                lost.extend(block);
                new_brick |= first;
            }
        }
        if lost.is_empty() {
            return lost;
        }
        let before = body.kinetic_energy();
        body.after_damage();
        let gone = before - body.kinetic_energy();
        let limited = body.limit_speed(MAX_SPEED);
        self.ledger.debris += gone;
        self.ledger.limited += limited;
        for (ids, state) in &mut self.memory {
            if ids.0 == id || ids.1 == id {
                state.expire(new_brick);
            }
        }
        lost
    }

    /// Brings the world in line with a hull that lost blocks and perhaps came apart.
    fn take_damage(&mut self, handle: SlotHandle, severed: Vec<Hull>) -> Vec<SlotHandle> {
        let body = self.get_mut(handle).unwrap();
        // The body still has the mass from before.
        let mut energy = body.kinetic_energy();
        if body.hull.blocks == 0 {
            self.ledger.debris += energy;
            self.remove(handle);
            return Vec::new();
        }
        let parts = severed.into_iter();
        let parts: Vec<Box<Body>> = parts.map(|h| Box::new(body.severed(h))).collect();
        let id = body.id;
        body.after_damage();
        // Fragments may be left to clear away.
        body.fresh |= body.hull.loose;
        energy -= body.kinetic_energy();
        // A new centre of mass can make a ship seem a little faster.
        let mut limited = body.limit_speed(MAX_SPEED);
        self.forget_contacts(id);
        let mut severed = Vec::new();
        for mut part in parts {
            energy -= part.kinetic_energy();
            limited += part.limit_speed(MAX_SPEED);
            let id = self.name_part(handle);
            severed.push(self.admit(id, part));
        }
        self.ledger.debris += energy;
        self.ledger.limited += limited;
        for i in 0..self.characters.len() {
            if self.characters[i].aboard == Some(handle) {
                let mut character = self.characters[i].clone();
                character.follow_split(self, handle, &severed);
                self.characters[i] = character;
            }
        }
        severed
    }

    /// An unused id for the next part of a ship, which depends on nothing but the ship and its past.
    fn name_part(&mut self, ship: SlotHandle) -> u64 {
        loop {
            let body = self.get_mut(ship).unwrap();
            body.parts += 1;
            let mut hash = Digest::default();
            hash.mix(body.id);
            hash.mix(body.parts);
            // One more round spreads the last value over all bits.
            hash.mix(0);
            if hash.0 != GROUND && self.live.binary_search_by_key(&hash.0, |l| l.0).is_err() {
                return hash.0;
            }
        }
    }

    /// Advances one tick.
    pub fn step(&mut self) {
        // The pool leaves the world while it is in use, because the closure borrows the world.
        match self.pool.take() {
            Some(pool) => {
                pool.install(|| self.advance(true));
                self.pool = Some(pool);
            }
            None => self.advance(false),
        }
    }

    fn advance(&mut self, parallel: bool) {
        let env = self.env.tamed();
        let limited = self.ledger.limited;
        self.stats = StepStats::default();
        for at in 0..self.live.len() {
            self.check(at);
            let body = self.slots[self.live[at].1].body.as_deref_mut().unwrap();
            self.stats.bad_loads += body.drop_bad_loads() as u32;
            body.gather_engines();
        }
        self.stats.faults = std::mem::take(&mut self.faults);
        let mut plan = std::mem::take(&mut self.plan);
        plan.before.clear();
        let pose = |s: &Slot| s.body.as_ref().map(|b| (b.pos, b.rot));
        plan.before.extend(self.slots.iter().map(pose));
        self.group(&mut plan, &env, parallel);
        let terrain = &self.terrain;
        let groups = &mut plan.groups[..plan.count];
        if parallel {
            let step = |g: &mut Group| g.step(&env, terrain, true);
            groups.par_iter_mut().for_each(step);
        } else {
            let step = |g: &mut Group| g.step(&env, terrain, false);
            groups.iter_mut().for_each(step);
        }
        self.collect(&mut plan);
        self.clear_remnants();
        self.split_loose(parallel);
        self.tick += 1;
        let mut characters = std::mem::take(&mut self.characters);
        let mut near = std::mem::take(&mut self.near);
        for c in &mut characters {
            c.step(self, &env, &plan.before, &mut near);
        }
        (self.characters, self.near) = (characters, near);
        self.stats.limited = self.ledger.limited - limited;
        self.plan = plan;
    }

    /// Puts bodies and memories back and gathers what the groups report.
    fn collect(&mut self, plan: &mut Plan) {
        self.wreckage.blocks.clear();
        self.wreckage.terrain.clear();
        self.wreckage.splits.clear();
        self.wreckage.debris.clear();
        self.wreckage.debris_count = 0;
        self.stats.groups = plan.count as u32;
        self.stats.pairs = plan.met.len() as u32;
        plan.moved.clear();
        plan.moved.resize(self.live.len(), (DVec3::ZERO, 0.0));
        for group in &mut plan.groups[..plan.count] {
            let (all, one) = (&mut self.stats, &group.stats);
            all.substeps = all.substeps.max(one.substeps);
            all.touches += one.touches;
            all.contacts += one.contacts;
            all.newton_steps += one.newton_steps;
            all.residual = all.residual.max(one.residual);
            all.stuck += one.stuck;
            all.damped += one.damped;
            all.capped += one.capped;
            all.faults += one.faults;
            self.ledger += group.ledger;
            for &(i, block) in &group.crushed {
                let handle = self.handle(group.slots[i]);
                self.wreckage.blocks.push((handle, block));
            }
            let slots = group.slots.iter().zip(&group.moved);
            for (body, (&slot, &moved)) in group.bodies.drain(..).zip(slots) {
                let at = self.live.binary_search_by_key(&body.id, |l| l.0).unwrap();
                plan.moved[at] = moved;
                self.slots[slot].body = Some(body);
            }
            self.memory
                .extend(group.pairs.drain(..).map(|p| (p.ids, p.state)));
            group.dug.cells.iter().for_each(|&c| self.terrain.dig(c));
            self.wreckage.terrain.extend(&group.dug.cells);
        }
        // Pairs that belonged to two groups only lost some distance.
        for (a, b, mut state) in plan.near.drain(..) {
            let ((da, ra), (db, rb)) = (plan.moved[a], plan.moved[b]);
            state.slack -= (da - db).length() + ra + rb;
            state.end(&mut self.ledger);
            let ids = (self.live[a].0, self.live[b].0);
            self.memory.push((ids, state));
        }
        self.memory.sort_unstable_by_key(|m| m.0);
    }

    /// Removes ships of which next to nothing is left.
    fn clear_remnants(&mut self) {
        for at in (0..self.live.len()).rev() {
            let handle = self.handle(self.live[at].1);
            let body = self.get_mut(handle).unwrap();
            if std::mem::take(&mut body.worn) && body.hull.blocks < REMNANT {
                self.ledger.debris += self.get(handle).unwrap().kinetic_energy();
                let gone = self.remove(handle).unwrap();
                self.show_debris(handle, gone.hull.block_list(), gone.hull.blocks);
            }
        }
    }

    fn show_debris(&mut self, ship: SlotHandle, blocks: Vec<Block>, count: u64) {
        let room = MAX_DEBRIS - self.wreckage.debris.len();
        let some = blocks.into_iter().take(room).map(|b| (ship, b));
        self.wreckage.debris.extend(some);
        self.wreckage.debris_count += count;
    }

    /// Separates crushed ships whose turn it is into the parts that still hang together.
    fn split_loose(&mut self, parallel: bool) {
        let tick = self.tick;
        let due = |slot: &Slot| {
            let b = slot.body.as_ref();
            b.is_some_and(|b| {
                let turn = b.fresh || tick.wrapping_add(b.id).is_multiple_of(SPLIT_EVERY);
                b.hull.loose && turn
            })
        };
        for body in self.slots.iter_mut().filter_map(|s| s.body.as_mut()) {
            body.fresh &= body.hull.loose;
        }
        if !self.slots.iter().any(due) {
            return;
        }
        let turn = |slot: &mut Slot| {
            if !due(slot) {
                return None;
            }
            let body = slot.body.as_mut()?;
            body.fresh = false;
            let mut damage = Damage::default();
            body.hull.separate(MIN_PART, &mut damage);
            let whole = damage.severed.is_empty() && damage.debris_count == 0;
            (!whole).then_some((body.id, damage))
        };
        let mut split: Vec<(u64, Damage)> = if parallel {
            self.slots.par_iter_mut().filter_map(turn).collect()
        } else {
            self.slots.iter_mut().filter_map(turn).collect()
        };
        split.sort_unstable_by_key(|s| s.0);
        for (id, damage) in split {
            let at = self.live.binary_search_by_key(&id, |l| l.0).unwrap();
            let handle = self.handle(self.live[at].1);
            let parts = self.take_damage(handle, damage.severed);
            self.show_debris(handle, damage.debris, damage.debris_count);
            if !parts.is_empty() {
                self.wreckage.splits.push((handle, parts));
            }
        }
    }

    /// Takes the bodies out of their slots into groups, so that no two groups can touch this tick.
    /// Pairs that are close but belong to different groups stay in `plan.near`.
    fn group(&mut self, plan: &mut Plan, env: &Env, parallel: bool) {
        let (live, slots) = (&self.live, &self.slots);
        let body = |i: usize| slots[live[i].1].body.as_deref().unwrap();
        let memory = &mut self.memory;
        let mut recall = |ids: (u64, u64)| {
            let at = memory.binary_search_by_key(&ids, |m| m.0).ok()?;
            Some(std::mem::take(&mut memory[at].1))
        };
        plan.near.clear();
        plan.met.clear();
        plan.speed.clear();
        plan.limit.clear();
        let limit = |speed: f64| (speed * LEVERAGE + SHOVE / TICK).min(MAX_SPEED);
        for (i, &(id, _)) in live.iter().enumerate() {
            let state = recall((id, GROUND)).unwrap_or_default();
            plan.near.push((i, FIXED, state));
            let speed = body(i).expected_speed(env).min(MAX_SPEED);
            plan.speed.push(speed);
            plan.limit.push(limit(speed));
        }
        plan.root.clear();
        plan.root.extend(0..live.len());
        // Ships that can meet share their fastest speed, which may bring more ships within reach.
        loop {
            plan.sweep_boxes(|i| body(i).aabb());
            for at in 0..plan.fresh.len() {
                let (i, j) = plan.fresh[at];
                // The body with fewer surface blocks supplies the balls: less work for the same answer.
                // A pair that met before keeps its order, and with it its contacts.
                let ids = (live[i].0, live[j].0);
                let entry = if let Some(state) = recall(ids) {
                    (i, j, state)
                } else if let Some(state) = recall((ids.1, ids.0)) {
                    (j, i, state)
                } else if body(j).hull.surface_blocks < body(i).hull.surface_blocks {
                    (j, i, PairState::default())
                } else {
                    (i, j, PairState::default())
                };
                plan.near.push(entry);
            }
            let limits = &plan.limit;
            // Brick lists reach further than this tick needs, so that they last for some more. Whether
            // two ships can meet now is a narrower question.
            let refresh = |(a, b, state): &mut (usize, usize, PairState)| {
                let needed = (limits[*a] + limits.get(*b).unwrap_or(&0.0)) * TICK * 1.01;
                let other = (*b != FIXED).then(|| body(*b));
                if state.slack < needed {
                    state.find_bricks(body(*a), other, &self.terrain, needed * 1.5);
                }
                state.meets = !state.bricks.is_empty()
                    && other.is_some_and(|b| state.can_meet(body(*a), b, &self.terrain, needed));
            };
            if parallel {
                plan.near.par_iter_mut().for_each(refresh);
            } else {
                plan.near.iter_mut().for_each(refresh);
            }
            for (a, b, _) in plan.near.iter().filter(|p| p.2.meets) {
                let (a, b) = (root(&mut plan.root, *a), root(&mut plan.root, *b));
                let (a, b) = (a.min(b), a.max(b));
                plan.root[b] = a;
                plan.speed[a] = plan.speed[a].max(plan.speed[b]);
            }
            let mut grown = false;
            for i in 0..live.len() {
                let limit = limit(plan.speed[root(&mut plan.root, i)]);
                grown |= limit > plan.limit[i];
                plan.limit[i] = limit;
            }
            if !grown {
                break;
            }
        }
        // Whoever is not remembered by now has parted.
        for (_, mut state) in self.memory.drain(..) {
            state.end(&mut self.ledger);
        }
        plan.count = 0;
        plan.place.clear();
        for (i, &(_, slot)) in live.iter().enumerate() {
            let r = root(&mut plan.root, i);
            let at = if r == i {
                if plan.count == plan.groups.len() {
                    plan.groups.push(Group::default());
                }
                plan.groups[plan.count].reset();
                plan.count += 1;
                plan.count - 1
            } else {
                plan.place[r].0
            };
            let group = &mut plan.groups[at];
            plan.place.push((at, group.slots.len()));
            group.slots.push(slot);
        }
        let (groups, place) = (&mut plan.groups, &plan.place);
        plan.near.retain_mut(|(a, b, state)| {
            let ids = (live[*a].0, live.get(*b).map_or(GROUND, |l| l.0));
            let (at, a) = place[*a];
            let b = match place.get(*b) {
                Some(&(other, _)) if other != at => return true,
                Some(&(_, b)) => b,
                None => FIXED,
            };
            groups[at].pairs.push(Pair {
                ids,
                a,
                b,
                state: std::mem::take(state),
                braced: (0.0, 0.0),
            });
            false
        });
        for (i, &(_, slot)) in self.live.iter().enumerate() {
            self.slots[slot].body.as_mut().unwrap().limit = plan.limit[i];
        }
        for group in &mut plan.groups[..plan.count] {
            let slots = &mut self.slots;
            let take = |&i: &usize| slots[i].body.take().unwrap();
            group.bodies.extend(group.slots.iter().map(take));
        }
    }

    /// Hash of everything that decides the future. It does not depend on slots or on the order in which
    /// ships were made. Like every [`Digested`] type it names all fields, so none can be forgotten.
    pub fn state_hash(&self) -> u64 {
        let Self {
            env,
            terrain,
            characters,
            tick,
            memory,
            live,
            // Decided by the above: bodies are hashed by id, slots are only storage.
            slots: _,
            free: _,
            // Reports about the past. The ledger is never read, and faults are only counted.
            stats: _,
            wreckage: _,
            ledger: _,
            faults: _,
            // Memory and threads.
            plan: _,
            pool: _,
            near: _,
        } = self;
        let Terrain {
            shape: _, // `hash` follows its blocks
            origin,
            strength,
            hash,
        } = terrain;
        let d = &mut Digest::default();
        (*tick, *hash, *origin, *strength).digest(d);
        env.digest(d);
        live.len().digest(d);
        self.bodies().for_each(|(_, b)| b.digest(d));
        memory.digest(d);
        for c in characters {
            let Character {
                aboard,
                grounded,
                pos,
                vel,
                wish,
                jump,
            } = c;
            // Which slot a ship has is chance; its id is not.
            let ship = aboard.and_then(|h| self.get(h));
            (ship.map_or(GROUND, |b| b.id), *grounded, *jump).digest(d);
            (*pos, *vel, *wish).digest(d);
        }
        d.0
    }
}

fn root(group: &mut [usize], mut i: usize) -> usize {
    while group[i] != i {
        group[i] = group[group[i]];
        i = group[i];
    }
    i
}

impl Plan {
    /// Sweeps along x for ships whose boxes, widened by what their limits allow, overlap: one can only
    /// meet those whose box has begun and not yet ended. Pairs that are new land in `fresh`.
    fn sweep_boxes(&mut self, bounds: impl Fn(usize) -> [DVec3; 2]) {
        self.boxes.clear();
        self.boxes
            .extend(self.limit.iter().enumerate().map(|(i, l)| {
                let ([lo, hi], reach) = (bounds(i), l * TICK + 1.0);
                [lo - reach, hi + reach]
            }));
        self.sweep.clear();
        self.sweep.extend(0..self.boxes.len());
        let boxes = &self.boxes;
        let start = |i: usize| boxes[i][0].x;
        self.sweep
            .sort_unstable_by(|&i, &j| start(i).total_cmp(&start(j)).then(i.cmp(&j)));
        self.open.clear();
        self.fresh.clear();
        for &i in &self.sweep {
            let [lo, hi] = boxes[i];
            self.open.retain(|&j| boxes[j][1].x >= lo.x);
            for &j in &self.open {
                let [low, high] = boxes[j];
                if low.y <= hi.y && lo.y <= high.y && low.z <= hi.z && lo.z <= high.z {
                    self.fresh.push((i.min(j), i.max(j)));
                }
            }
            self.open.push(i);
        }
        let met = &self.met;
        self.fresh.retain(|p| met.binary_search(p).is_err());
        self.fresh.sort_unstable();
        self.met.extend(&self.fresh);
        self.met.sort_unstable();
    }
}
