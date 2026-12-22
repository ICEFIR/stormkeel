//! The world: ships, terrain, characters and the 20 Hz tick.

use std::collections::BTreeMap;

use glam::{DQuat, DVec3};
use neutron_sim::handles::SlotHandle;
use rayon::prelude::*;

use crate::body::{Body, Env};
use crate::character::Character;
use crate::contact::{LOOKAHEAD, Rigid, Touch, near_bricks, reduce, touches};
use crate::grid::{BRICK, Shape};
use crate::hull::Block;
use crate::solver::{self, Contact, FIXED, Impulse, Mover};

/// Seconds per tick.
pub const TICK: f64 = 0.05;
/// Substep lengths are whole multiples of this fraction of a tick.
const SLICES: u32 = 128;
/// Substeps are never longer than a quarter tick.
const MAX_STEP: u32 = SLICES / 4;
/// Blocks that two surfaces may close in one substep. Below the contact look-ahead, so nothing tunnels.
const MAX_TRAVEL: f64 = 0.4;
/// Contact stays gap-free up to this speed; faster ships are slowed to it.
pub const MAX_SPEED: f64 = 1000.0;
/// Severed parts smaller than this become debris.
pub const MIN_PART: u64 = 8;

/// Fixed blocks. `origin` is the world position of cell zero; the outermost cell layer must be empty.
#[derive(Clone)]
pub struct Terrain {
    pub shape: Shape,
    pub origin: DVec3,
}

impl Terrain {
    pub fn frame(&self) -> Rigid {
        Rigid {
            rot: glam::DMat3::IDENTITY,
            shift: self.origin,
        }
    }
}

/// Contacts are searched again once a pair has moved this far; until then the old ones are carried along.
const REUSE: f64 = LOOKAHEAD - MAX_TRAVEL;

/// A contact carried from substep to substep and from tick to tick.
#[derive(Clone, Copy)]
struct Held {
    touch: Touch,
    /// The contact point in the hull space of the body that supplied the ball.
    anchor: DVec3,
    /// Force along the solver axes. Not an impulse, because substeps vary in length.
    force: Impulse,
}

/// What a pair of bodies remembers. A pair at rest searches nothing at all.
struct PairState {
    /// Sorted by touch key.
    held: Vec<Held>,
    /// Blocks the surfaces may have moved since `held` was searched.
    travel: f64,
    /// Bricks of `a` that could touch `b`, good for `slack` more blocks of travel.
    bricks: Vec<u32>,
    slack: f64,
}

impl Default for PairState {
    fn default() -> Self {
        Self {
            held: Vec::new(),
            travel: f64::INFINITY,
            bricks: Vec::new(),
            slack: f64::NEG_INFINITY,
        }
    }
}

#[derive(Default)]
struct Slot {
    generation: u32,
    body: Option<Box<Body>>,
}

/// Work done in the last tick, for profiling and tests.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct StepStats {
    pub substeps: u32,
    pub touches: u64,
    pub contacts: u64,
}

pub struct World {
    pub env: Env,
    pub terrain: Terrain,
    pub characters: Vec<Character>,
    pub stats: StepStats,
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

struct Pair {
    ids: (usize, usize),
    /// Island indices: balls come from `a`, cubes from `b`.
    a: usize,
    b: usize,
    state: PairState,
}

#[derive(Default)]
struct Island {
    ids: Vec<usize>,
    /// Boxed so that moving a ship in and out of an island moves one pointer.
    #[expect(clippy::vec_box)]
    bodies: Vec<Box<Body>>,
    pairs: Vec<Pair>,
    stats: StepStats,
}

impl World {
    /// `threads` only changes speed: islands share nothing, and inside one only the contact search of
    /// separate pairs runs at the same time, so results do not depend on it.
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
        if body.hull.blocks == 0 {
            self.remove(handle);
            return Some(Broken {
                removed: damage.removed,
                severed: Vec::new(),
                debris: damage.debris,
            });
        }
        let parts: Vec<Box<Body>> = damage
            .severed
            .into_iter()
            .map(|h| Box::new(body.severed(h)))
            .collect();
        body.after_damage();
        self.forget_contacts(handle.index as usize);
        let severed: Vec<SlotHandle> = parts.into_iter().map(|p| self.insert(p)).collect();
        for i in 0..self.characters.len() {
            if self.characters[i].aboard == Some(handle) {
                let mut character = self.characters[i].clone();
                character.follow_split(self, handle, &severed);
                self.characters[i] = character;
            }
        }
        Some(Broken {
            removed: damage.removed,
            severed,
            debris: damage.debris,
        })
    }

    /// Advances one tick.
    pub fn step(&mut self) {
        let before: Vec<Option<(DVec3, DQuat)>> = self
            .slots
            .iter()
            .map(|s| s.body.as_ref().map(|b| (b.pos, b.rot)))
            .collect();
        let mut islands = self.islands();
        let (env, terrain) = (self.env, &self.terrain);
        match &self.pool {
            Some(pool) => pool.install(|| {
                islands
                    .par_iter_mut()
                    .for_each(|i| i.step(&env, terrain, true))
            }),
            None => islands
                .iter_mut()
                .for_each(|i| i.step(&env, terrain, false)),
        }
        self.stats = StepStats::default();
        for island in islands {
            self.stats.substeps = self.stats.substeps.max(island.stats.substeps);
            self.stats.touches += island.stats.touches;
            self.stats.contacts += island.stats.contacts;
            for (id, body) in island.ids.into_iter().zip(island.bodies) {
                self.slots[id].body = Some(body);
            }
            self.memory
                .extend(island.pairs.into_iter().map(|p| (p.ids, p.state)));
        }
        let mut characters = std::mem::take(&mut self.characters);
        for c in &mut characters {
            c.step(self, &before);
        }
        self.characters = characters;
    }

    /// Takes the bodies out of their slots, grouped so that no two groups can touch this tick.
    fn islands(&mut self) -> Vec<Island> {
        let mut memory = std::mem::take(&mut self.memory);
        let live: Vec<usize> = (0..self.slots.len())
            .filter(|&i| self.slots[i].body.is_some())
            .collect();
        let body = |i: usize| self.slots[live[i]].body.as_deref().unwrap();
        let boxes: Vec<[DVec3; 2]> = (0..live.len())
            .map(|i| {
                let (b, [lo, hi]) = (body(i), body(i).aabb());
                let reach =
                    (b.vel.length() + b.rim_speed() + self.env.gravity * TICK) * TICK * 1.5 + 1.0;
                [lo - reach, hi + reach]
            })
            .collect();
        let mut group: Vec<usize> = (0..live.len()).collect();
        fn root(group: &mut [usize], mut i: usize) -> usize {
            while group[i] != i {
                group[i] = group[group[i]];
                i = group[i];
            }
            i
        }
        // Every pair is tested: fleets are tens of ships, and the test is two vector compares.
        let mut found = Vec::new();
        for i in 0..live.len() {
            for j in i + 1..live.len() {
                if boxes[i][0].cmple(boxes[j][1]).all() && boxes[j][0].cmple(boxes[i][1]).all() {
                    let (a, b) = (root(&mut group, i), root(&mut group, j));
                    group[a.max(b)] = a.min(b);
                    // The body with fewer surface blocks supplies the balls: less work for the same answer.
                    let swap = body(j).hull.surface_blocks < body(i).hull.surface_blocks;
                    found.push(if swap { (j, i) } else { (i, j) });
                }
            }
        }
        let mut islands: Vec<Island> = Vec::new();
        let mut place = vec![(0, 0); live.len()];
        for i in 0..live.len() {
            let r = root(&mut group, i);
            let at = if r == i {
                islands.push(Island::default());
                islands.len() - 1
            } else {
                place[r].0
            };
            place[i] = (at, islands[at].ids.len());
            islands[at].ids.push(live[i]);
        }
        let mut link = |island: usize, ids: (usize, usize), a: usize, b: usize| {
            let state = memory.remove(&ids).unwrap_or_default();
            islands[island].pairs.push(Pair { ids, a, b, state });
        };
        for (i, &(island, at)) in place.iter().enumerate() {
            link(island, (live[i], FIXED), at, FIXED);
        }
        for (i, j) in found {
            link(place[i].0, (live[i], live[j]), place[i].1, place[j].1);
        }
        for island in &mut islands {
            island.bodies.extend(
                island
                    .ids
                    .iter()
                    .map(|&id| self.slots[id].body.take().unwrap()),
            );
        }
        islands
    }

    /// Hash of everything that decides the future. Equal hashes mean equal worlds.
    pub fn state_hash(&self) -> u64 {
        let mut hash = 0xcbf2_9ce4_8422_2325u64;
        let mut mix = |v: u64| {
            hash = (hash ^ v)
                .wrapping_mul(0x9e37_79b9_7f4a_7c15)
                .rotate_left(29)
        };
        for (handle, b) in self.bodies() {
            mix(handle.pack());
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
            [
                ids.0 as u64,
                ids.1 as u64,
                state.travel.to_bits(),
                state.slack.to_bits(),
            ]
            .into_iter()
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

impl Island {
    fn step(&mut self, env: &Env, terrain: &Terrain, parallel: bool) {
        self.bodies.iter_mut().for_each(|b| b.gather_engines());
        let mut left = SLICES;
        while left > 0 {
            let slices = self.next_step(env, terrain, parallel).min(left);
            left -= slices;
            self.substep(env, terrain, step_time(slices), parallel);
            self.stats.substeps += 1;
        }
        for b in &mut self.bodies {
            (b.force, b.torque) = (DVec3::ZERO, DVec3::ZERO);
        }
    }

    /// Refreshes the brick lists and picks a substep short enough that nothing near moves past the look-ahead.
    fn next_step(&mut self, env: &Env, terrain: &Terrain, parallel: bool) -> u32 {
        let bodies = &self.bodies;
        let slices = |p: &mut Pair| {
            // Forces may still speed things up within the step.
            let spare = env.gravity * TICK;
            let bound = p.speed_bound(bodies) + spare;
            if p.state.slack < bound * step_time(MAX_STEP) {
                let reach = bound * TICK * 1.25;
                let (map, target) = p.map(bodies, terrain);
                let balls = &bodies[p.a].hull.shape;
                near_bricks(
                    balls,
                    target,
                    &map,
                    LOOKAHEAD + reach,
                    None,
                    &mut p.state.bricks,
                );
                p.state.slack = reach;
            }
            let mut slices = MAX_STEP;
            if !p.state.bricks.is_empty() {
                let speed = p.near_speed(bodies) + spare;
                while slices > 1 && speed * step_time(slices) > MAX_TRAVEL {
                    slices /= 2;
                }
            }
            slices
        };
        if parallel {
            self.pairs
                .par_iter_mut()
                .map(slices)
                .min()
                .unwrap_or(MAX_STEP)
        } else {
            self.pairs.iter_mut().map(slices).min().unwrap_or(MAX_STEP)
        }
    }

    fn substep(&mut self, env: &Env, terrain: &Terrain, h: f64, parallel: bool) {
        let before: Vec<DVec3> = self.bodies.iter().map(|b| b.vel).collect();
        for b in &mut self.bodies {
            b.push_velocity(env, h);
            b.vel = b.vel.clamp_length_max(MAX_SPEED);
        }
        let mut movers: Vec<Mover> = self
            .bodies
            .iter()
            .map(|b| Mover {
                vel: b.vel,
                spin: b.spin,
                inv_mass: 1.0 / b.mass(),
                inv_inertia: b.inv_world_inertia(),
            })
            .collect();
        let mut touching = vec![false; self.bodies.len()];
        let mut contacts = Vec::new();
        let bodies = &self.bodies;
        let search = |p: &mut Pair| {
            if p.state.bricks.is_empty() {
                p.state.held.clear();
                p.state.travel = f64::INFINITY;
                0
            } else if p.state.travel > REUSE {
                p.search(bodies, terrain)
            } else {
                0
            }
        };
        self.stats.touches += if parallel {
            self.pairs.par_iter_mut().map(search).sum::<u64>()
        } else {
            self.pairs.iter_mut().map(search).sum::<u64>()
        };
        for p in &mut self.pairs {
            self.stats.contacts += p.state.held.len() as u64;
            let own = self.bodies[p.a].frame();
            let frame = self.bodies.get(p.b).map_or(terrain.frame(), |b| b.frame());
            let (ca, cb) = (
                self.bodies[p.a].pos,
                self.bodies.get(p.b).map_or(DVec3::ZERO, |b| b.pos),
            );
            for held in &p.state.held {
                let (on_a, on_b) = (own.apply(held.anchor), frame.apply(held.touch.point));
                let normal = frame.rot * held.touch.normal;
                let gap = held.touch.gap + (on_a - on_b).dot(normal);
                let point = (on_a + on_b) * 0.5;
                let impulse = held.force.map(|f| f * h);
                contacts.push(Contact::new(
                    &movers,
                    (p.a, p.b),
                    point - ca,
                    point - cb,
                    normal,
                    gap,
                    impulse,
                ));
            }
            if !p.state.held.is_empty() {
                touching[p.a] = true;
                if let Some(b) = touching.get_mut(p.b) {
                    *b = true;
                }
            }
        }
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
            (movers[i].spin, movers[i].inv_inertia) = (b.spin, b.inv_world_inertia());
        }
        for p in &mut self.pairs {
            p.state.travel += p.near_speed(&self.bodies) * h;
            p.state.slack -= p.speed_bound(&self.bodies) * h;
        }
        solver::relax(&mut contacts, &mut movers, &moved, env.friction, h);
        for (b, m) in self.bodies.iter_mut().zip(&movers) {
            (b.vel, b.spin) = (m.vel, m.spin);
        }
        let solved = self
            .pairs
            .iter_mut()
            .flat_map(|p| &mut p.state.held)
            .zip(&contacts);
        solved.for_each(|(held, c)| held.force = c.impulse.map(|v| v / h));
    }
}

fn step_time(slices: u32) -> f64 {
    TICK * slices as f64 / SLICES as f64
}

impl Pair {
    /// Map from the balls' hull space into the target's, and the target.
    fn map<'w>(&self, bodies: &'w [Box<Body>], terrain: &'w Terrain) -> (Rigid, &'w Shape) {
        let (frame, shape) = match bodies.get(self.b) {
            Some(b) => (b.frame(), &b.hull.shape),
            None => (terrain.frame(), &terrain.shape),
        };
        (bodies[self.a].frame().relative_to(&frame), shape)
    }

    /// Searches contacts afresh, keeping the force of those that were there before. Returns how many
    /// touches there were before reduction.
    fn search(&mut self, bodies: &[Box<Body>], terrain: &Terrain) -> u64 {
        let (mut bricks, mut found, mut kept) = (Vec::new(), Vec::new(), Vec::new());
        let (map, target) = self.map(bodies, terrain);
        let balls = &bodies[self.a].hull.shape;
        near_bricks(
            balls,
            target,
            &map,
            LOOKAHEAD,
            Some(&self.state.bricks),
            &mut bricks,
        );
        touches(balls, target, &map, &bricks, &mut found);
        reduce(&found, &mut kept);
        let old = std::mem::take(&mut self.state.held);
        self.state.held.extend(kept.iter().map(|&touch| {
            let before = old.binary_search_by_key(&touch.key, |h| h.touch.key);
            Held {
                touch,
                anchor: map.invert(touch.point),
                force: before.map_or([0.0; 3], |i| old[i].force),
            }
        }));
        self.state.travel = 0.0;
        found.len() as u64
    }

    /// Bound on the closing speed of any two points of the pair.
    fn speed_bound(&self, bodies: &[Box<Body>]) -> f64 {
        let a = &bodies[self.a];
        let (vel, rim) = bodies
            .get(self.b)
            .map_or((DVec3::ZERO, 0.0), |b| (b.vel, b.rim_speed()));
        (a.vel - vel).length() + a.rim_speed() + rim
    }

    /// The same bound over the listed bricks only. A long ship turns fast at its ends, but only the part
    /// near the other body limits the substep.
    fn near_speed(&self, bodies: &[Box<Body>]) -> f64 {
        let a = &bodies[self.a];
        let (vel, spin, centre) = bodies
            .get(self.b)
            .map_or_else(Default::default, |b| (b.vel, b.spin, b.pos));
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
            .bricks
            .iter()
            .map(at)
            .fold(0.0, |m, s| if s > m { s } else { m });
        fastest.sqrt() + turn.length() * half * 1.7321
    }
}
