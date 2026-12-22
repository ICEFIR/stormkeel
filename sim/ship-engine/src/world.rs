//! The world: ships, terrain, characters and the 20 Hz tick.

use glam::{DQuat, DVec3};
use neutron_sim::handles::SlotHandle;
use rayon::prelude::*;

use crate::body::{Body, Env, Push};
use crate::character::Character;
use crate::contact::Rigid;
use crate::grid::{BRICK, BitGrid, Shape};
pub use crate::group::GROUND;
use crate::group::{Group, Ledger, Pair, PairState, spare};
use crate::hull::{Block, Damage};
use crate::solver::FIXED;

/// Seconds per tick.
pub const TICK: f64 = 0.05;
/// Contact stays gap-free up to this speed; faster ships are slowed to it.
pub const MAX_SPEED: f64 = 1000.0;
/// Blocks a ship may be shoved within a tick on top of its present speed before its group has to stop.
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
    pub shape: Shape,
    /// World position of cell zero of `shape`.
    pub origin: DVec3,
    /// Force in newtons that crushes one block.
    pub strength: f64,
    /// Follows every change to the blocks.
    hash: u64,
}

impl Terrain {
    /// Terrain from blocks whose cell zero lies at `origin`.
    pub fn new(solid: &BitGrid, origin: DVec3, strength: f64) -> Self {
        // Contact looks at the neighbours of every block, so there has to be room around all of them.
        let shape = Shape::new(solid.padded());
        let mut hash = Hash::default();
        shape.solid.words().iter().for_each(|&w| hash.mix(w));
        shape.solid.dims.iter().for_each(|&d| hash.mix(d as u64));
        Self {
            shape,
            origin: origin - BRICK as f64,
            strength,
            hash: hash.0,
        }
    }

    pub fn frame(&self) -> Rigid {
        Rigid {
            rot: glam::DMat3::IDENTITY,
            shift: self.origin,
        }
    }

    fn dig(&mut self, c: [i32; 3]) {
        self.shape.remove(c);
        let mut hash = Hash(self.hash);
        c.iter().for_each(|&v| hash.mix(v as u64));
        self.hash = hash.0;
    }
}

struct Hash(u64);

impl Default for Hash {
    fn default() -> Self {
        Self(0xcbf2_9ce4_8422_2325)
    }
}

impl Hash {
    fn mix(&mut self, v: u64) {
        self.0 = (self.0 ^ v)
            .wrapping_mul(0x9e37_79b9_7f4a_7c15)
            .rotate_left(29);
    }

    fn mix_all(&mut self, values: &[f64]) {
        values.iter().for_each(|v| self.mix(v.to_bits()));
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
    /// Largest part of the tick that some group put off, see [`crate::group`].
    pub held_back: f64,
    /// Ships whose state came in broken and groups whose tick was undone because one came out broken.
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
    /// Fragments too small to live on, also in host coordinates of their ship.
    pub debris: Vec<(SlotHandle, Block)>,
}

/// Why a ship cannot enter the world.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Unwelcome {
    /// Another ship has this id, or it is [`GROUND`].
    IdTaken,
    /// Position, attitude or velocity is not a number.
    NotFinite,
}

pub struct World {
    pub env: Env,
    pub terrain: Terrain,
    pub characters: Vec<Character>,
    pub stats: StepStats,
    pub wreckage: Wreckage,
    /// Energy taken by contacts since the world began.
    pub ledger: Ledger,
    tick: u64,
    /// Ships that lost blocks to weapons since the last tick.
    worn: Vec<SlotHandle>,
    slots: Vec<Slot>,
    free: Vec<u32>,
    /// Ids and slots of all ships, by id. The id decides every order in the world, so neither the slot
    /// nor the moment a ship was made has any influence.
    live: Vec<(u64, usize)>,
    /// What pairs of ships remember, by ids; [`GROUND`] stands for the terrain.
    memory: Vec<((u64, u64), PairState)>,
    plan: Plan,
    pool: Option<rayon::ThreadPool>,
}

/// Memory for planning a tick, reused from tick to tick.
#[derive(Default)]
struct Plan {
    groups: Vec<Group>,
    /// Groups in use this tick.
    count: usize,
    before: Vec<Option<(DVec3, DQuat)>>,
    allowance: Vec<f64>,
    boxes: Vec<[DVec3; 2]>,
    /// Ships by the low end of their box, and those the sweep is passing through.
    sweep: Vec<usize>,
    open: Vec<usize>,
    met: Vec<(usize, usize)>,
    near: Vec<(usize, usize, PairState)>,
    root: Vec<usize>,
    place: Vec<(usize, usize)>,
    moved: Vec<(DVec3, f64)>,
}

/// Outcome of [`World::break_blocks`].
pub struct Broken {
    pub removed: Vec<Block>,
    pub severed: Vec<SlotHandle>,
    pub debris: Vec<Block>,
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
            worn: Vec::new(),
            slots: Vec::new(),
            free: Vec::new(),
            live: Vec::new(),
            memory: Vec::new(),
            plan: Plan::default(),
            pool: (threads > 1).then(build).and_then(Result::ok),
        }
    }

    /// The whole tick-side cost of creating a ship: the body arrives finished from a worker. `id` names
    /// the ship for good, across saves and servers. Equal worlds give equal ids to equal ships.
    pub fn insert(&mut self, id: u64, mut body: Box<Body>) -> Result<SlotHandle, Unwelcome> {
        if !body.is_finite() {
            return Err(Unwelcome::NotFinite);
        }
        let Err(at) = self.live.binary_search_by_key(&id, |l| l.0) else {
            return Err(Unwelcome::IdTaken);
        };
        if id == GROUND {
            return Err(Unwelcome::IdTaken);
        }
        body.id = id;
        body.mark_sound();
        let index = self.free.pop().unwrap_or_else(|| {
            self.slots.push(Slot::default());
            self.slots.len() as u32 - 1
        });
        self.slots[index as usize].body = Some(body);
        self.live.insert(at, (id, index as usize));
        Ok(self.handle(index as usize))
    }

    /// Takes a ship out. The host may drop it on a worker.
    pub fn remove(&mut self, handle: SlotHandle) -> Option<Box<Body>> {
        let id = self.get(handle)?.id;
        self.forget_contacts(id);
        let at = self.live.binary_search_by_key(&id, |l| l.0).unwrap();
        self.live.remove(at);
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

    fn forget_contacts(&mut self, id: u64) {
        self.memory.retain(|(ids, _)| ids.0 != id && ids.1 != id);
    }

    /// Breaks blocks given in host coordinates. Severed parts join the world at once; a ship that
    /// loses its last block disappears.
    pub fn break_blocks(&mut self, handle: SlotHandle, cells: &[[i32; 3]]) -> Option<Broken> {
        let damage = self.get_mut(handle)?.hull.break_blocks(cells, MIN_PART);
        let removed = damage.removed.clone();
        let (severed, debris) = self.take_damage(handle, damage);
        Some(Broken {
            removed,
            severed,
            debris,
        })
    }

    /// Breaks blocks like [`World::break_blocks`], but leaves the check for loose parts to the next
    /// ticks, where it runs on the workers. This is the call for weapons.
    pub fn hit(&mut self, handle: SlotHandle, cells: &[[i32; 3]]) -> Vec<Block> {
        let Some(body) = self.get_mut(handle) else {
            return Vec::new();
        };
        let (mut lost, mut new_brick) = (Vec::new(), false);
        for &host in cells {
            // The last block stays, so that the body keeps a mass until the next tick clears it away.
            if body.hull.blocks > 1 {
                let (block, first) = body.hull.crush(body.hull.to_hull(host));
                lost.extend(block);
                new_brick |= first;
            }
        }
        body.after_damage();
        let id = body.id;
        self.worn.push(handle);
        for (ids, state) in &mut self.memory {
            if ids.0 == id || ids.1 == id {
                state.expire(new_brick);
            }
        }
        lost
    }

    /// Brings the world in line with a hull that lost blocks and perhaps came apart.
    fn take_damage(&mut self, handle: SlotHandle, damage: Damage) -> (Vec<SlotHandle>, Vec<Block>) {
        let body = self.get_mut(handle).unwrap();
        let id = body.id;
        if body.hull.blocks == 0 {
            self.remove(handle);
            return (Vec::new(), damage.debris);
        }
        let parts = damage.severed.into_iter();
        let parts: Vec<Box<Body>> = parts.map(|h| Box::new(body.severed(h))).collect();
        body.after_damage();
        self.forget_contacts(id);
        let severed: Vec<SlotHandle> = parts
            .into_iter()
            .map(|part| {
                let id = self.name_part(handle);
                self.insert(id, part)
                    .expect("a part of a sound ship is sound")
            })
            .collect();
        for i in 0..self.characters.len() {
            if self.characters[i].aboard == Some(handle) {
                let mut character = self.characters[i].clone();
                character.follow_split(self, handle, &severed);
                self.characters[i] = character;
            }
        }
        (severed, damage.debris)
    }

    /// An unused id for the next part of a ship, which depends on nothing but the ship and its past.
    fn name_part(&mut self, ship: SlotHandle) -> u64 {
        loop {
            let body = self.get_mut(ship).unwrap();
            body.parts += 1;
            let mut hash = Hash::default();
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
        self.stats = StepStats::default();
        for slot in &mut self.slots {
            if let Some(b) = &mut slot.body {
                self.stats.bad_loads += b.drop_bad_loads() as u32;
                if !b.is_finite() {
                    b.recover();
                    self.stats.faults += 1;
                }
            }
        }
        let mut plan = std::mem::take(&mut self.plan);
        plan.before.clear();
        let pose = |s: &Slot| s.body.as_ref().map(|b| (b.pos, b.rot));
        plan.before.extend(self.slots.iter().map(pose));
        self.group(&mut plan, parallel);
        let (env, terrain) = (self.env, &self.terrain);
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
        for c in &mut characters {
            c.step(self, &plan.before);
        }
        self.characters = characters;
        self.plan = plan;
    }

    /// Puts bodies and memories back and gathers what the groups report.
    fn collect(&mut self, plan: &mut Plan) {
        self.wreckage.blocks.clear();
        self.wreckage.terrain.clear();
        self.wreckage.splits.clear();
        self.wreckage.debris.clear();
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
            all.held_back = all.held_back.max(one.held_back);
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
            let ids = (self.live[a].0, self.live[b].0);
            self.memory.push((ids, state));
        }
        self.memory.sort_unstable_by_key(|m| m.0);
    }

    /// Removes ships of which next to nothing is left.
    fn clear_remnants(&mut self) {
        let mut worn = std::mem::take(&mut self.worn);
        worn.extend(self.wreckage.blocks.iter().map(|b| b.0));
        worn.dedup();
        for handle in worn.drain(..) {
            if self.get(handle).is_some_and(|b| b.hull.blocks < REMNANT) {
                let gone = self.remove(handle).unwrap();
                let rest = gone.hull.block_list().into_iter().map(|b| (handle, b));
                self.wreckage.debris.extend(rest);
            }
        }
        self.worn = worn;
    }

    /// Separates crushed ships whose turn it is into the parts that still hang together.
    fn split_loose(&mut self, parallel: bool) {
        let tick = self.tick;
        let due = |slot: &Slot| {
            let b = slot.body.as_ref();
            b.is_some_and(|b| b.hull.loose && tick.wrapping_add(b.id).is_multiple_of(SPLIT_EVERY))
        };
        if !self.slots.iter().any(due) {
            return;
        }
        let turn = |slot: &mut Slot| {
            if !due(slot) {
                return None;
            }
            let body = slot.body.as_mut()?;
            let mut damage = Damage::default();
            body.hull.separate(MIN_PART, &mut damage);
            let whole = damage.severed.is_empty() && damage.debris.is_empty();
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
            let (parts, debris) = self.take_damage(handle, damage);
            let debris = debris.into_iter().map(|b| (handle, b));
            self.wreckage.debris.extend(debris);
            if !parts.is_empty() {
                self.wreckage.splits.push((handle, parts));
            }
        }
    }

    /// Takes the bodies out of their slots into groups, so that no two groups can touch this tick.
    /// Pairs that are close but belong to different groups stay in `plan.near`.
    fn group(&mut self, plan: &mut Plan, parallel: bool) {
        let (live, slots) = (&self.live, &self.slots);
        let body = |i: usize| slots[live[i].1].body.as_deref().unwrap();
        plan.allowance.clear();
        plan.boxes.clear();
        for i in 0..live.len() {
            // Room for the present speed, for a blow that is known to come, and for a good shove on top.
            let b = body(i);
            let speed = (b.vel.length() + b.rim_speed()).max(b.braced);
            let allowance = (speed + spare(&self.env)) * TICK * 1.25 + SHOVE;
            let [lo, hi] = b.aabb();
            plan.allowance.push(allowance);
            plan.boxes
                .push([lo - allowance - 1.0, hi + allowance + 1.0]);
        }

        // Sweep along x: a ship can only meet those whose box has begun and not yet ended.
        plan.sweep.clear();
        plan.sweep.extend(0..live.len());
        let boxes = &plan.boxes;
        let start = |i: usize| boxes[i][0].x;
        plan.sweep
            .sort_unstable_by(|&i, &j| start(i).total_cmp(&start(j)).then(i.cmp(&j)));
        plan.open.clear();
        plan.met.clear();
        for &i in &plan.sweep {
            let [lo, hi] = boxes[i];
            plan.open.retain(|&j| boxes[j][1].x >= lo.x);
            for &j in &plan.open {
                let [low, high] = boxes[j];
                if low.y <= hi.y && lo.y <= high.y && low.z <= hi.z && lo.z <= high.z {
                    plan.met.push((i.min(j), i.max(j)));
                }
            }
            plan.open.push(i);
        }
        plan.met.sort_unstable();

        let memory = &mut self.memory;
        let mut recall = |ids: (u64, u64)| {
            let at = memory.binary_search_by_key(&ids, |m| m.0).ok()?;
            Some(std::mem::take(&mut memory[at].1))
        };
        plan.near.clear();
        for (i, &(id, _)) in live.iter().enumerate() {
            let state = recall((id, GROUND)).unwrap_or_default();
            plan.near.push((i, FIXED, state));
        }
        for &(i, j) in &plan.met {
            // The body with fewer surface blocks supplies the balls: less work for the same answer. A
            // pair that met before keeps its order, and with it its contacts.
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
        self.memory.clear();
        let allowance = &plan.allowance;
        // Brick lists reach further than this tick needs, so that they last for some more. Whether two
        // ships can meet now is a narrower question.
        let refresh = |(a, b, state): &mut (usize, usize, PairState)| {
            let needed = allowance[*a] + allowance.get(*b).unwrap_or(&0.0);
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

        plan.root.clear();
        plan.root.extend(0..live.len());
        fn root(group: &mut [usize], mut i: usize) -> usize {
            while group[i] != i {
                group[i] = group[group[i]];
                i = group[i];
            }
            i
        }
        for (a, b, state) in &plan.near {
            if state.meets {
                let (a, b) = (root(&mut plan.root, *a), root(&mut plan.root, *b));
                plan.root[a.max(b)] = a.min(b);
            }
        }
        plan.count = 0;
        plan.place.clear();
        for i in 0..live.len() {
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
            group.slots.push(live[i].1);
            group.allowance.push(plan.allowance[i]);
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
        for group in &mut plan.groups[..plan.count] {
            let slots = &mut self.slots;
            let take = |&i: &usize| slots[i].body.take().unwrap();
            group.bodies.extend(group.slots.iter().map(take));
        }
    }

    /// Hash of everything that decides the future: ships with materials, engines and loads, terrain,
    /// surroundings, characters, and what contacts remember. It does not depend on slots or on the
    /// order in which ships were made.
    pub fn state_hash(&self) -> u64 {
        let mut hash = Hash::default();
        hash.mix(self.tick);
        hash.mix(self.terrain.hash);
        hash.mix_all(&self.terrain.origin.to_array());
        let env = &self.env;
        hash.mix_all(&[
            env.gravity,
            env.air_density,
            env.friction,
            self.terrain.strength,
        ]);
        hash.mix(env.crushing as u64);
        for (_, b) in self.bodies() {
            hash.mix(b.id);
            hash.mix(b.parts);
            hash.mix_all(&[b.braced]);
            hash.mix_all(&b.rot.to_array());
            for v in [b.pos, b.vel, b.spin, b.force, b.torque] {
                hash.mix_all(&v.to_array());
            }
            hash.mix(b.engines.len() as u64);
            for e in &b.engines {
                e.at.iter().for_each(|&v| hash.mix(v as u64));
                match e.push {
                    Push::Thrust(f) => hash.mix_all(&f.to_array()),
                    Push::Lift(f) => hash.mix_all(&[f]),
                }
            }
            b.hull.hash(&mut |v| hash.mix(v));
        }
        for (ids, state) in &self.memory {
            hash.mix(ids.0);
            hash.mix(ids.1);
            state.hash(&mut |v| hash.mix(v));
        }
        for c in &self.characters {
            let ship = c.aboard.and_then(|h| self.get(h));
            hash.mix(ship.map_or(GROUND, |b| b.id));
            hash.mix(c.grounded as u64 | (c.jump as u64) << 1);
            for v in [c.pos, c.vel, c.wish] {
                hash.mix_all(&v.to_array());
            }
        }
        hash.0
    }
}
