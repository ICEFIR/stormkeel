//! Swarm missile, energy missile, and interception Struct-of-Arrays (SoA) bank (D-007).
//!
//! Missiles never exist as vanilla Minecraft `Entity` objects; every active missile lives in
//! cache-friendly SoA arrays stepped with G-limited Proportional Navigation (PN).

use glam::Vec3;
use serde::{Deserialize, Serialize};

use crate::handles::SlotHandle;
use crate::state_hash::{hashed, hashed_as_number, must, sound_in, Fractional, Hashed, Sound, StateHash, PLACE, SECONDS, SPEED};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[repr(u8)]
pub enum MissileKind {
    KineticDirect = 0,
    VerticalLoft = 1,
    SplitCarrier = 2,
    EnergyPlasma = 3,
    EmpDisruptor = 4,
    CounterInterceptor = 5,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[repr(u8)]
pub enum GuidancePhase {
    EjectBoost = 0,
    CruiseLoft = 1,
    TerminalPn = 2,
    BlindedBallistic = 3,
}

hashed_as_number!(MissileKind, GuidancePhase);

#[derive(Debug, Clone, Copy)]
pub struct MissileSpawn {
    pub pos: Vec3,
    pub vel: Vec3,
    pub target_pos: Vec3,
    pub target_vel: Vec3,
    pub kind: MissileKind,
    pub max_speed: f32,
    pub max_lateral_accel: f32,
    pub fuel_seconds: f32,
    pub boost_seconds: f32,
}

#[derive(Default, Debug, Serialize, Deserialize)]
pub struct MissileBank {
    pub generations: Vec<u32>,
    pub active: Vec<bool>,
    pub kinds: Vec<MissileKind>,
    pub phases: Vec<GuidancePhase>,
    pub pos: Vec<Vec3>,
    pub vel: Vec<Vec3>,
    pub target_pos: Vec<Vec3>,
    pub target_vel: Vec<Vec3>,
    pub max_speed: Vec<f32>,
    pub max_lateral_accel: Vec<f32>,
    pub fuel_remaining: Vec<f32>,
    pub age: Vec<f32>,
    pub boost_duration: Vec<f32>,
    free_list: Vec<u32>,
    active_count: usize,
}

/// The fields of one missile that count.
struct Missile {
    kind: MissileKind,
    phase: GuidancePhase,
    pos: Vec3,
    vel: Vec3,
    target_pos: Vec3,
    target_vel: Vec3,
    max_speed: f32,
    max_lateral_accel: f32,
    fuel_remaining: f32,
    age: f32,
    boost_duration: f32,
}

hashed!(Missile {
    kind, phase, pos in PLACE, vel in SPEED, target_pos in PLACE, target_vel in SPEED, max_speed in 0.0..=1e6,
    max_lateral_accel in 0.0..=1e6, fuel_remaining in SECONDS, age in SECONDS, boost_duration in SECONDS,
});

impl MissileBank {
    fn at(&self, i: usize) -> Missile {
        let Self {
            generations: _, active: _, kinds, phases, pos, vel, target_pos, target_vel, max_speed, max_lateral_accel,
            fuel_remaining, age, boost_duration, free_list: _, active_count: _,
        } = self;
        Missile {
            kind: kinds[i],
            phase: phases[i],
            pos: pos[i],
            vel: vel[i],
            target_pos: target_pos[i],
            target_vel: target_vel[i],
            max_speed: max_speed[i],
            max_lateral_accel: max_lateral_accel[i],
            fuel_remaining: fuel_remaining[i],
            age: age[i],
            boost_duration: boost_duration[i],
        }
    }

    fn slots_fit(&self) -> Result<(), String> {
        let slots = self.active.len();
        let vectors = [&self.pos, &self.vel, &self.target_pos, &self.target_vel].map(Vec::len);
        let numbers = [&self.max_speed, &self.max_lateral_accel, &self.fuel_remaining, &self.age, &self.boost_duration].map(Vec::len);
        let others = [self.generations.len(), self.kinds.len(), self.phases.len()];
        must(vectors.iter().chain(&numbers).chain(&others).all(|n| *n == slots), || "its lists differ in length".into())?;
        let mut free = vec![false; slots];
        for &i in &self.free_list {
            let slot = free.get_mut(i as usize).ok_or_else(|| format!("slot {i} is free, but there are only {slots}"))?;
            must(!self.active[i as usize] && !*slot, || format!("slot {i} is free twice, or free and in use"))?;
            *slot = true;
        }
        let used = self.active.iter().filter(|a| **a).count();
        must(used + self.free_list.len() == slots && used == self.active_count, || {
            format!("{used} slots are in use and {} free, but there are {slots}, and {} are counted", self.free_list.len(), self.active_count)
        })
    }
}

impl Hashed for MissileBank {
    /// A free slot counts with its generation only: the rest is what its last missile left, and the next overwrites it.
    /// The order of the free slots counts, because it decides where the next missiles go.
    fn add_to(&self, hash: &mut StateHash) {
        (&self.generations, &self.active).add_to(hash);
        for i in (0..self.active.len()).filter(|&i| self.active[i]) {
            self.at(i).add_to(hash);
        }
        (&self.free_list, self.active_count).add_to(hash);
    }
}

impl Sound for MissileBank {
    fn sound(&self) -> Result<(), String> {
        self.slots_fit()?;
        (0..self.active.len()).filter(|&i| self.active[i]).try_for_each(|i| sound_in(i, &self.at(i)))
    }

    #[cfg(test)]
    fn numbers(&mut self, see: &mut crate::state_hash::See) {
        for i in (0..self.active.len()).filter(|&i| self.active[i]).collect::<Vec<_>>() {
            let mut one = self.at(i);
            one.numbers(see);
            (self.pos[i], self.vel[i], self.target_pos[i], self.target_vel[i]) = (one.pos, one.vel, one.target_pos, one.target_vel);
            (self.max_speed[i], self.max_lateral_accel[i]) = (one.max_speed, one.max_lateral_accel);
            (self.fuel_remaining[i], self.age[i], self.boost_duration[i]) = (one.fuel_remaining, one.age, one.boost_duration);
        }
    }
}

impl MissileBank {
    pub fn with_capacity(cap: usize) -> Self {
        Self {
            generations: Vec::with_capacity(cap),
            active: Vec::with_capacity(cap),
            kinds: Vec::with_capacity(cap),
            phases: Vec::with_capacity(cap),
            pos: Vec::with_capacity(cap),
            vel: Vec::with_capacity(cap),
            target_pos: Vec::with_capacity(cap),
            target_vel: Vec::with_capacity(cap),
            max_speed: Vec::with_capacity(cap),
            max_lateral_accel: Vec::with_capacity(cap),
            fuel_remaining: Vec::with_capacity(cap),
            age: Vec::with_capacity(cap),
            boost_duration: Vec::with_capacity(cap),
            free_list: Vec::new(),
            active_count: 0,
        }
    }

    /// Calls a slot free that may not be, for tests of damaged worlds.
    #[cfg(test)]
    pub(crate) fn free_slot(&mut self, i: u32) {
        self.free_list.push(i);
    }

    pub fn active_count(&self) -> usize {
        self.active_count
    }

    pub fn spawn(&mut self, spec: MissileSpawn) -> SlotHandle {
        if let Some(idx) = self.free_list.pop() {
            let i = idx as usize;
            self.generations[i] = self.generations[i].wrapping_add(1);
            self.active[i] = true;
            self.kinds[i] = spec.kind;
            self.phases[i] = GuidancePhase::EjectBoost;
            self.pos[i] = spec.pos;
            self.vel[i] = spec.vel;
            self.target_pos[i] = spec.target_pos;
            self.target_vel[i] = spec.target_vel;
            self.max_speed[i] = spec.max_speed.max(1.0);
            self.max_lateral_accel[i] = spec.max_lateral_accel.max(1.0);
            self.fuel_remaining[i] = spec.fuel_seconds.max(0.1);
            self.age[i] = 0.0;
            self.boost_duration[i] = spec.boost_seconds.max(0.0);
            self.active_count += 1;
            SlotHandle {
                index: idx,
                generation: self.generations[i],
            }
        } else {
            let idx = self.pos.len() as u32;
            self.generations.push(1);
            self.active.push(true);
            self.kinds.push(spec.kind);
            self.phases.push(GuidancePhase::EjectBoost);
            self.pos.push(spec.pos);
            self.vel.push(spec.vel);
            self.target_pos.push(spec.target_pos);
            self.target_vel.push(spec.target_vel);
            self.max_speed.push(spec.max_speed.max(1.0));
            self.max_lateral_accel.push(spec.max_lateral_accel.max(1.0));
            self.fuel_remaining.push(spec.fuel_seconds.max(0.1));
            self.age.push(0.0);
            self.boost_duration.push(spec.boost_seconds.max(0.0));
            self.active_count += 1;
            SlotHandle {
                index: idx,
                generation: 1,
            }
        }
    }

    pub fn despawn(&mut self, handle: SlotHandle) -> bool {
        let i = handle.index as usize;
        if i < self.active.len() && self.active[i] && self.generations[i] == handle.generation {
            self.active[i] = false;
            self.free_list.push(handle.index);
            self.active_count = self.active_count.saturating_sub(1);
            true
        } else {
            false
        }
    }

    /// EMP pulse blinds missile seekers within `radius`, forcing them into ballistic drift.
    pub fn apply_emp_blind(&mut self, origin: Vec3, radius: f32) -> u32 {
        let r2 = radius * radius;
        let mut blinded = 0u32;
        for i in 0..self.active.len() {
            if self.active[i] && self.pos[i].distance_squared(origin) <= r2 {
                self.phases[i] = GuidancePhase::BlindedBallistic;
                blinded += 1;
            }
        }
        blinded
    }

    /// Step all active missiles with G-limited Proportional Navigation (PN).
    /// Returns the number of missiles that reached proximity detonation or expired fuel.
    pub fn step(&mut self, dt: f32, nan_sanitized: &mut u32) -> u32 {
        const NAV_CONSTANT: f32 = 3.5;
        const PROXIMITY_RADIUS_SQ: f32 = 2.25; // 1.5 blocks
        let mut detonated = 0u32;

        for i in 0..self.active.len() {
            if !self.active[i] {
                continue;
            }

            self.age[i] += dt;
            self.fuel_remaining[i] -= dt;
            if self.fuel_remaining[i] <= 0.0 {
                self.active[i] = false;
                self.free_list.push(i as u32);
                self.active_count = self.active_count.saturating_sub(1);
                detonated += 1;
                continue;
            }

            // Transition from cold-launch ejection into terminal Proportional Navigation.
            if self.phases[i] == GuidancePhase::EjectBoost && self.age[i] >= self.boost_duration[i]
            {
                self.phases[i] = GuidancePhase::TerminalPn;
            }

            let mut p = self.pos[i];
            let mut v = self.vel[i];
            let tp = self.target_pos[i];
            let tv = self.target_vel[i];

            let accel = match self.phases[i] {
                GuidancePhase::EjectBoost => {
                    // Cold launch clears the ship hull gently before main motor ignition.
                    Vec3::new(0.0, 4.0, 0.0)
                }
                GuidancePhase::CruiseLoft | GuidancePhase::TerminalPn => {
                    let r = tp - p;
                    let dist_sq = r.length_squared();
                    if dist_sq <= PROXIMITY_RADIUS_SQ {
                        self.active[i] = false;
                        self.free_list.push(i as u32);
                        self.active_count = self.active_count.saturating_sub(1);
                        detonated += 1;
                        continue;
                    }
                    let v_rel = tv - v;
                    let omega = r.cross(v_rel) / dist_sq.max(1e-4);
                    let pn_lat = NAV_CONSTANT * v.length().max(10.0) * omega.cross(r.normalize_or_zero());
                    let forward_pull = r.normalize_or_zero() * self.max_lateral_accel[i];
                    let desired = pn_lat + forward_pull;
                    let mag = desired.length();
                    let cap = self.max_lateral_accel[i];
                    if mag > cap { desired * (cap / mag) } else { desired }
                }
                GuidancePhase::BlindedBallistic => Vec3::new(0.0, -9.81, 0.0),
            };

            v += accel * dt;
            let speed = v.length();
            let max_s = self.max_speed[i];
            if speed > max_s {
                v *= max_s / speed;
            }
            p += v * dt;

            // Not a number, or out of every world there can be.
            if p.within(&PLACE).is_err() || v.within(&SPEED).is_err() {
                *nan_sanitized += 1;
                self.active[i] = false;
                self.free_list.push(i as u32);
                self.active_count = self.active_count.saturating_sub(1);
                continue;
            }

            self.pos[i] = p;
            self.vel[i] = v;
        }
        detonated
    }
}
