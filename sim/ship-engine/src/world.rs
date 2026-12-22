//! The world: ships, terrain, characters and the 20 Hz tick.

use std::collections::BTreeMap;

use glam::{DQuat, DVec3};
use neutron_sim::handles::SlotHandle;
use rayon::prelude::*;

use crate::body::{Body, Env};
use crate::character::Character;
use crate::contact::Rigid;
use crate::grid::Shape;
use crate::group::{Group, Ledger, Pair, PairState, spare};
use crate::hull::{Block, Damage};
use crate::solver::FIXED;

/// Seconds per tick.
pub const TICK: f64 = 0.05;
/// Contact stays gap-free up to this speed; faster ships are slowed to it.
pub const MAX_SPEED: f64 = 1000.0;
/// Severed parts smaller than this become debris.
pub const MIN_PART: u64 = 64;
/// A ship crushed down to fewer blocks than this is gone.
const REMNANT: u64 = 8;
/// Crushed ships are checked for loose parts every so many ticks, each in its turn.
const SPLIT_EVERY: u64 = 4;

/// Fixed blocks. `origin` is the world position of cell zero; the outermost cell layer must be empty.
#[derive(Clone)]
pub struct Terrain {
    pub shape: Shape,
    pub origin: DVec3,
    /// Force in newtons that crushes one block.
    pub strength: f64,
}

impl Terrain {
    pub fn frame(&self) -> Rigid {
        Rigid {
            rot: glam::DMat3::IDENTITY,
            shift: self.origin,
        }
    }
}

/// A pair by slot that is close but belongs to two groups.
type Idle = ((usize, usize), PairState);

#[derive(Default)]
struct Slot {
    generation: u32,
    body: Option<Box<Body>>,
}

/// Work done in the last tick, for profiling and tests.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct StepStats {
    pub groups: u32,
    /// Substeps of the group that took most.
    pub substeps: u32,
    pub touches: u64,
    pub contacts: u64,
    /// Largest part of the tick that some group put off, see [`crate::group`].
    pub held_back: f64,
}

/// What contact destroyed in one tick, for the host to show and to mirror.
#[derive(Default)]
pub struct Wreckage {
    /// Crushed blocks in host coordinates of the ship that had them.
    pub blocks: Vec<(SlotHandle, Block)>,
    /// Crushed terrain, in terrain cells.
    pub terrain: Vec<[i32; 3]>,
    /// Ships that broke, with the parts that came off.
    pub splits: Vec<(SlotHandle, Vec<SlotHandle>)>,
    /// Fragments too small to live on, also in host coordinates of their ship.
    pub debris: Vec<(SlotHandle, Block)>,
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
    /// Changes whenever terrain is dug.
    terrain_hash: u64,
    slots: Vec<Slot>,
    free: Vec<u32>,
    /// Contacts by body pair; `FIXED` stands for the terrain.
    memory: BTreeMap<(usize, usize), PairState>,
    pool: Option<rayon::ThreadPool>,
}

/// Outcome of [`World::break_blocks`].
pub struct Broken {
    pub removed: Vec<Block>,
    pub severed: Vec<SlotHandle>,
    pub debris: Vec<Block>,
}

impl World {
    /// `threads` only changes speed: contact groups share nothing, and inside one only searches that
    /// write to separate places run at the same time, so results do not depend on it.
    pub fn new(terrain: Terrain, env: Env, threads: usize) -> Self {
        let pool = (threads > 1).then(|| {
            rayon::ThreadPoolBuilder::new()
                .num_threads(threads)
                .build()
                .unwrap()
        });
        Self {
            env,
            terrain,
            characters: Vec::new(),
            stats: StepStats::default(),
            wreckage: Wreckage::default(),
            ledger: Ledger::default(),
            tick: 0,
            worn: Vec::new(),
            terrain_hash: 0,
            slots: Vec::new(),
            free: Vec::new(),
            memory: BTreeMap::new(),
            pool,
        }
    }

    /// The whole tick-side cost of creating a ship: the body arrives finished from a worker.
    pub fn insert(&mut self, body: Box<Body>) -> SlotHandle {
        let index = self.free.pop().unwrap_or_else(|| {
            self.slots.push(Slot::default());
            self.slots.len() as u32 - 1
        });
        let slot = &mut self.slots[index as usize];
        slot.body = Some(body);
        SlotHandle {
            index,
            generation: slot.generation,
        }
    }

    /// Takes a ship out. The host may drop it on a worker.
    pub fn remove(&mut self, handle: SlotHandle) -> Option<Box<Body>> {
        self.get(handle)?;
        self.forget_contacts(handle.index as usize);
        let slot = &mut self.slots[handle.index as usize];
        slot.generation += 1;
        self.free.push(handle.index);
        let body = slot.body.take();
        for c in self
            .characters
            .iter_mut()
            .filter(|c| c.aboard == Some(handle))
        {
            c.step_off(body.as_ref().unwrap());
        }
        body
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

    pub fn bodies(&self) -> impl Iterator<Item = (SlotHandle, &Body)> {
        self.slots.iter().enumerate().filter_map(|(i, s)| {
            Some((
                SlotHandle {
                    index: i as u32,
                    generation: s.generation,
                },
                s.body.as_deref()?,
            ))
        })
    }

    fn forget_contacts(&mut self, id: usize) {
        self.memory.retain(|ids, _| ids.0 != id && ids.1 != id);
    }

    /// Breaks blocks given in host coordinates. Severed parts join the world at once; a ship that
    /// loses its last block disappears.
    pub fn break_blocks(&mut self, handle: SlotHandle, cells: &[[i32; 3]]) -> Option<Broken> {
        let body = self.get_mut(handle)?;
        let damage = body.hull.break_blocks(cells, MIN_PART);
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
        self.worn.push(handle);
        let id = handle.index as usize;
        for (ids, state) in &mut self.memory {
            if ids.0 == id || ids.1 == id {
                state.expire(new_brick);
            }
        }
        lost
    }

    /// Brings the world in line with a hull that lost blocks and perhaps came apart.
    fn take_damage(&mut self, handle: SlotHandle, damage: Damage) -> (Vec<SlotHandle>, Vec<Block>) {
        self.forget_contacts(handle.index as usize);
        let body = self.get_mut(handle).unwrap();
        if body.hull.blocks == 0 {
            self.remove(handle);
            return (Vec::new(), damage.debris);
        }
        let parts = damage.severed.into_iter();
        let parts: Vec<Box<Body>> = parts.map(|h| Box::new(body.severed(h))).collect();
        body.after_damage();
        let severed: Vec<SlotHandle> = parts.into_iter().map(|p| self.insert(p)).collect();
        for i in 0..self.characters.len() {
            if self.characters[i].aboard == Some(handle) {
                let mut character = self.characters[i].clone();
                character.follow_split(self, handle, &severed);
                self.characters[i] = character;
            }
        }
        (severed, damage.debris)
    }

    fn handle(&self, index: usize) -> SlotHandle {
        SlotHandle {
            index: index as u32,
            generation: self.slots[index].generation,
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
        let pose = |s: &Slot| s.body.as_ref().map(|b| (b.pos, b.rot));
        let before: Vec<Option<(DVec3, DQuat)>> = self.slots.iter().map(pose).collect();
        let (mut groups, idle) = self.groups(parallel);
        let (env, terrain) = (self.env, &self.terrain);
        if parallel {
            let step = |g: &mut Group| g.step(&env, terrain, true);
            groups.par_iter_mut().for_each(step);
        } else {
            groups.iter_mut().for_each(|g| g.step(&env, terrain, false));
        }
        self.wreckage = Wreckage::default();
        self.stats = StepStats {
            groups: groups.len() as u32,
            ..StepStats::default()
        };
        let mut moved = vec![(DVec3::ZERO, 0.0); self.slots.len()];
        let mut hurt = Vec::new();
        for group in groups {
            self.stats.substeps = self.stats.substeps.max(group.stats.substeps);
            self.stats.touches += group.stats.touches;
            self.stats.contacts += group.stats.contacts;
            self.stats.held_back = self.stats.held_back.max(group.stats.held_back);
            self.ledger += group.ledger;
            for ((&id, body), m) in group.ids.iter().zip(group.bodies).zip(group.moved) {
                self.slots[id].body = Some(body);
                moved[id] = m;
            }
            let states = group.pairs.into_iter().map(|p| (p.ids, p.state));
            self.memory.extend(states);
            for (id, block) in group.crushed {
                self.wreckage.blocks.push((self.handle(id), block));
            }
            for &c in &group.dug.cells {
                self.terrain.shape.remove(c);
                let cell = c.iter().fold(0u64, |h, &v| h << 20 | v as u64);
                self.terrain_hash = (self.terrain_hash ^ cell).wrapping_mul(0x9e37_79b9_7f4a_7c15);
            }
            hurt.extend(group.dug.cells);
        }
        self.wreckage.terrain = hurt;
        let mut worn = std::mem::take(&mut self.worn);
        worn.extend(self.wreckage.blocks.iter().map(|b| b.0));
        worn.dedup();
        for handle in worn {
            if self.get(handle).is_some_and(|b| b.hull.blocks < REMNANT) {
                let gone = self.remove(handle).unwrap();
                let rest = gone.hull.block_list().into_iter().map(|b| (handle, b));
                self.wreckage.debris.extend(rest);
            }
        }
        for (ids, mut state) in idle {
            let ((da, ra), (db, rb)) = (moved[ids.0], moved[ids.1]);
            state.slack -= (da - db).length() + ra + rb;
            self.memory.insert(ids, state);
        }
        self.split_loose(parallel);
        self.tick += 1;
        let mut characters = std::mem::take(&mut self.characters);
        for c in &mut characters {
            c.step(self, &before);
        }
        self.characters = characters;
    }

    /// Separates crushed ships whose turn it is into the parts that still hang together.
    fn split_loose(&mut self, parallel: bool) {
        let tick = self.tick;
        let turn = |(i, slot): (usize, &mut Slot)| {
            let hull = &mut slot.body.as_mut()?.hull;
            if !hull.loose || !(tick + i as u64).is_multiple_of(SPLIT_EVERY) {
                return None;
            }
            let mut damage = Damage::default();
            hull.separate(MIN_PART, &mut damage);
            let whole = damage.severed.is_empty() && damage.debris.is_empty();
            (!whole).then_some((i, damage))
        };
        let split: Vec<Option<(usize, Damage)>> = if parallel {
            self.slots.par_iter_mut().enumerate().map(turn).collect()
        } else {
            self.slots.iter_mut().enumerate().map(turn).collect()
        };
        for (i, damage) in split.into_iter().flatten() {
            let handle = self.handle(i);
            let (parts, debris) = self.take_damage(handle, damage);
            self.wreckage
                .debris
                .extend(debris.into_iter().map(|b| (handle, b)));
            if !parts.is_empty() {
                self.wreckage.splits.push((handle, parts));
            }
        }
    }

    /// Takes the bodies out of their slots, grouped so that no two groups can touch this tick. Also
    /// returns pairs that are close but belong to different groups.
    fn groups(&mut self, parallel: bool) -> (Vec<Group>, Vec<Idle>) {
        let mut memory = std::mem::take(&mut self.memory);
        let live: Vec<usize> = (0..self.slots.len())
            .filter(|&i| self.slots[i].body.is_some())
            .collect();
        let body = |i: usize| self.slots[live[i]].body.as_deref().unwrap();
        // Room for the present speed and for a good shove on top.
        let allowance: Vec<f64> = (0..live.len())
            .map(|i| {
                let b = body(i);
                (b.vel.length() + b.rim_speed() + spare(&self.env)) * TICK * 1.25 + 1.0
            })
            .collect();
        let boxes: Vec<[DVec3; 2]> = (0..live.len())
            .map(|i| {
                let [lo, hi] = body(i).aabb();
                [lo - allowance[i] - 1.0, hi + allowance[i] + 1.0]
            })
            .collect();
        // Every pair is tested: fleets are tens of ships, and the test is two vector compares.
        let mut near = Vec::new();
        for i in 0..live.len() {
            near.push((
                i,
                FIXED,
                memory.remove(&(live[i], FIXED)).unwrap_or_default(),
            ));
            for j in i + 1..live.len() {
                if boxes[i][0].cmple(boxes[j][1]).all() && boxes[j][0].cmple(boxes[i][1]).all() {
                    // The body with fewer surface blocks supplies the balls: less work for the same
                    // answer. A pair that met before keeps its order, and with it its contacts.
                    let known = |i: usize, j: usize| memory.contains_key(&(live[i], live[j]));
                    let fewer = body(j).hull.surface_blocks < body(i).hull.surface_blocks;
                    let swap = known(j, i) || fewer && !known(i, j);
                    let (a, b) = if swap { (j, i) } else { (i, j) };
                    let state = memory.remove(&(live[a], live[b])).unwrap_or_default();
                    near.push((a, b, state));
                }
            }
        }
        let refresh = |(a, b, state): &mut (usize, usize, PairState)| {
            let needed = allowance[*a] + allowance.get(*b).unwrap_or(&0.0);
            if state.slack < needed {
                let other = (*b != FIXED).then(|| body(*b));
                state.find_bricks(body(*a), other, &self.terrain, needed * 1.5);
            }
        };
        if parallel {
            near.par_iter_mut().for_each(refresh);
        } else {
            near.iter_mut().for_each(refresh);
        }

        let mut group: Vec<usize> = (0..live.len()).collect();
        fn root(group: &mut [usize], mut i: usize) -> usize {
            while group[i] != i {
                group[i] = group[group[i]];
                i = group[i];
            }
            i
        }
        for (a, b, state) in &near {
            if *b != FIXED && !state.bricks.is_empty() {
                let (a, b) = (root(&mut group, *a), root(&mut group, *b));
                group[a.max(b)] = a.min(b);
            }
        }
        let mut groups: Vec<Group> = Vec::new();
        let mut place = vec![(0, 0); live.len()];
        for i in 0..live.len() {
            let r = root(&mut group, i);
            let at = if r == i {
                groups.push(Group::default());
                groups.len() - 1
            } else {
                place[r].0
            };
            place[i] = (at, groups[at].ids.len());
            groups[at].ids.push(live[i]);
            groups[at].allowance.push(allowance[i]);
        }
        let mut idle = Vec::new();
        for (a, b, state) in near {
            let ids = (live[a], live.get(b).copied().unwrap_or(FIXED));
            let (at, a) = place[a];
            match place.get(b) {
                Some(&(other, _)) if other != at => idle.push((ids, state)),
                b => groups[at].pairs.push(Pair {
                    ids,
                    a,
                    b: b.map_or(FIXED, |b| b.1),
                    state,
                }),
            }
        }
        for group in &mut groups {
            let take = |&id: &usize| self.slots[id].body.take().unwrap();
            group.bodies = group.ids.iter().map(take).collect();
        }
        (groups, idle)
    }

    /// Hash of everything that decides the future. Equal hashes mean equal worlds.
    pub fn state_hash(&self) -> u64 {
        let mut hash = 0xcbf2_9ce4_8422_2325u64;
        let mut mix = |v: u64| {
            hash = (hash ^ v)
                .wrapping_mul(0x9e37_79b9_7f4a_7c15)
                .rotate_left(29)
        };
        mix(self.tick);
        mix(self.terrain_hash);
        for (handle, b) in self.bodies() {
            mix(handle.pack());
            mix(b.hull.loose as u64);
            for v in [b.pos, b.vel, b.spin]
                .iter()
                .flat_map(|v| v.to_array())
                .chain(b.rot.to_array())
            {
                mix(v.to_bits());
            }
            b.hull.shape.solid.words().iter().for_each(|&w| mix(w));
        }
        for (ids, state) in &self.memory {
            let floats = [state.travel, state.slack, state.work].map(f64::to_bits);
            [ids.0 as u64, ids.1 as u64]
                .into_iter()
                .chain(floats)
                .for_each(&mut mix);
            for h in &state.held {
                mix(h.touch.key);
                h.force
                    .iter()
                    .chain(&[h.touch.gap])
                    .for_each(|v| mix(v.to_bits()));
            }
        }
        for c in &self.characters {
            c.pos
                .to_array()
                .iter()
                .chain(&c.vel.to_array())
                .for_each(|v| mix(v.to_bits()));
        }
        hash
    }
}
