//! Everything that was fired and flies: one list, whatever it is. Shells fall; missiles steer themselves, see `homing.rs`.
//!
//! Rust knows no blocks. At the end of a tick it tells the way each round takes in the next one, and the caller looks along
//! exactly that way, in every space it crosses. With the next batch it sends what it found, each find with its share of the
//! tick. Then the round flies, meets the finds by their time, and what happened is told. So there is one call per tick and
//! no copy of the world.
//!
//! - Every round has an end: after a minute at the latest, also if nobody looks for it.
//! - A round flies no farther than the caller looked. The rest comes in the next tick, so no find is ever dropped.
//! - The order in which ways are told is the order to look: guarded missiles (`clear > 0`) first, then who has waited
//!   longest, then the lowest slot. An unguarded round nobody looked for stands still for that tick, and is among the
//!   first in the next; a guarded missile whose look is cut short (`seen_to < 1`) or skipped ends harmlessly (`OVER_LOST`,
//!   before fuse or finds, no blast or damage) so a moving hull can never overrun it.
//! - What counts of a ship is its motion in the tick in which the way is looked along. Armour meets the speed of the round
//!   against that of the block.
//! - A round starts where its muzzle is at the end of the tick in which it is launched, because the ship moves on until then.
//! - A bounce ends the way, because the caller looked along the straight one only.
//! - What a round broke is gone for all others in the same batch.
//! - A round does not meet its own gun until it has left it.
//!
//! What decides are *facts*, as with shields: at most one for each command, so the caller knows how much room it needs.

use glam::{DVec3, Quat, Vec3};
use serde::{Deserialize, Serialize};

use crate::abi::*;
use crate::armor::{ArmorImpactInput, ArmorOutcomeKind, ArmorPlateState, DamageKind, PlateThickness, evaluate_armor_impact};
use crate::balance::{BalanceConfig, FlightRules, GunSpec, MissileSpec};
use crate::cannon::{AmmoKind, CannonKind, ModularCannon};
use crate::handles::SlotHandle;
use crate::homing::{Homing, Target};
use crate::shield_bank::ShieldEntry;
use crate::state_hash::{HEALTH, PLACE, SPEED, hashed, must};

pub const TICK_SECONDS: f32 = 0.05;
/// Blocks per second, each second.
pub const GRAVITY: f32 = 9.81;
/// After a minute it is gone, wherever it is.
const MOST_TICKS: u32 = 1200;
/// So far before the surface a round goes on after a bounce, in blocks.
const OFF_SURFACE: f64 = 0.01;

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct Flight {
    pub x: f64,
    pub y: f64,
    pub z: f64,
    pub vel: Vec3,
    /// Its way in the next tick, if it is told.
    way: Vec3,
    pub(crate) told: bool,
    /// The make of the gun, or of the missile if it steers itself.
    pub gun: u8,
    pub shell: u8,
    /// The caller's number of the gun that fired it.
    pub owner: u32,
    /// What it still has to give. It loses both on its way through armour.
    pub penetration: f32,
    pub damage: f32,
    /// Its speed against its gun when it left. Penetration counts for this speed.
    muzzle_speed: f32,
    /// What it takes to shoot it down.
    pub hull: f32,
    left_gun: bool,
    pub ticks: u32,
    /// Ticks since somebody last looked for it.
    waited: u32,
    /// Only what steers itself has this.
    pub homing: Option<Homing>,
}

hashed!(Flight {
    x in PLACE, y in PLACE, z in PLACE, vel in SPEED, way in SPEED, told, gun, shell, owner, penetration in HEALTH, damage in HEALTH,
    muzzle_speed in SPEED, hull in HEALTH, left_gun, ticks, waited, homing,
});

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct FlightSlot {
    pub generation: u32,
    pub flies: bool,
    pub flight: Flight,
}

hashed!(FlightSlot { generation, flies, flight });

impl FlightSlot {
    /// Nothing of a round stays once it is over: where it ended may be out of all bounds, and everything here is stored.
    fn clear_if_over(&mut self) {
        if !self.flies {
            self.flight = Flight::default();
        }
    }
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct FlightBank {
    pub slots: Vec<FlightSlot>,
}

hashed!(FlightBank { slots } if Self::fits);

/// The way to the shields, and to the facts that both share.
pub trait Shields {
    /// Where this way comes into the shield or the ship with this number, if it is up, and which shield takes the hit.
    fn entry(&mut self, number: u32, from: Vec3, to: Vec3) -> Option<ShieldEntry>;
    /// The shield takes this hit, if it is still up. Whatever hits it ends there.
    fn take(&mut self, entry: &ShieldEntry, kind: DamageKind, damage: f32, tag: u32) -> bool;
    fn facts(&mut self) -> &mut Vec<RawEvent>;
}

/// How a ship moves in this tick. The ground has none.
#[derive(Debug, Clone, Copy)]
struct Moving {
    space: u32,
    middle: DVec3,
    vel: Vec3,
    spin: Vec3,
}

#[derive(Debug, Clone, Copy, PartialEq)]
enum What {
    Block { space: u32, block: [i32; 3], material: u8, plate: u8, own: bool, normal: Vec3 },
    Shield(ShieldEntry),
    Body(u32),
}

#[derive(Debug, Clone, Copy, PartialEq)]
struct Find {
    share: f32,
    what: What,
}

impl Find {
    /// By time. What is found at the same moment has an order too, whatever order it was sent in: the shield stands
    /// outside, somebody stands before a wall.
    fn rank(&self) -> (u8, u32, [i32; 3]) {
        match self.what {
            What::Shield(entry) => (0, entry.id, [0; 3]),
            What::Body(id) => (1, id, [0; 3]),
            What::Block { space, block, .. } => (2, space, block),
        }
    }
}

#[derive(Debug, Clone, Copy)]
struct Look {
    handle: SlotHandle,
    seen_to: f32,
    /// There is nothing beyond: the world is not loaded there.
    ends: bool,
}

/// A batch being worked off. It gathers what belongs together and forgets all of it at the end.
#[derive(Debug, Default)]
pub struct FlightBatch {
    moving: Vec<Moving>,
    middle: Option<(u32, DVec3)>,
    targets: Vec<(u32, Target)>,
    target: Option<(u32, DVec3)>,
    launch: Option<RawCommand>,
    look: Option<Look>,
    /// The part of the way that the next shields are about.
    part: (f32, f32),
    finds: Vec<Find>,
    broken: Vec<(u32, [i32; 3])>,
    order: Vec<(bool, std::cmp::Reverse<u32>, u32)>,
    /// Commands with numbers that were not usable.
    pub refused_numbers: u32,
    /// Guarded missiles ended harmlessly because their look was cut short or skipped.
    pub cut_guarded: u32,
}

impl FlightBatch {
    pub fn begin(&mut self) {
        self.moving.clear();
        self.targets.clear();
        self.finds.clear();
        self.broken.clear();
        (self.middle, self.target, self.launch, self.look, self.refused_numbers, self.cut_guarded) = (None, None, None, None, 0, 0);
    }

    fn refuse(&mut self) {
        self.refused_numbers = self.refused_numbers.saturating_add(1);
    }

    fn target(&self, id: u32) -> Option<Target> {
        let at = self.targets.binary_search_by_key(&id, |t| t.0).ok()?;
        Some(self.targets[at].1)
    }

    fn set_target(&mut self, id: u32, target: Target) {
        match self.targets.binary_search_by_key(&id, |t| t.0) {
            Ok(at) => self.targets[at].1 = target,
            Err(at) => self.targets.insert(at, (id, target)),
        }
    }

    /// How fast a point of a space moves after this share of the tick, the turn of a ship included. What she turns around has moved on by then.
    fn speed_at(&self, space: u32, at: DVec3, share: f32) -> Vec3 {
        let ship = self.moving.iter().find(|m| m.space == space);
        ship.map_or(Vec3::ZERO, |m| m.vel + m.spin.cross((at - m.middle - (m.vel * TICK_SECONDS * share).as_dvec3()).as_vec3()))
    }

    /// Where a point of a space and a direction in it are at the end of the tick, and how the ship moves then.
    fn moved(&self, space: u32, at: DVec3, bore: Vec3) -> Launched {
        let Some(ship) = self.moving.iter().find(|m| m.space == space) else { return Launched { at, bore, vel: Vec3::ZERO } };
        let turn = Quat::from_scaled_axis(ship.spin * TICK_SECONDS);
        let arm = turn * (at - ship.middle).as_vec3();
        let middle = ship.middle + (ship.vel * TICK_SECONDS).as_dvec3();
        Launched { at: middle + arm.as_dvec3(), bore: turn * bore, vel: ship.vel + ship.spin.cross(arm) }
    }
}

/// A muzzle at the end of the tick in which it fires.
struct Launched {
    at: DVec3,
    bore: Vec3,
    vel: Vec3,
}

/// A place in the world: a block, and where in or near it.
fn place(block: [u32; 3], offset: Vec3) -> DVec3 {
    DVec3::from_array(block.map(|v| f64::from(v as i32))) + offset.as_dvec3()
}

fn fact(opcode: u32, tag: u32, primary: u64, words: [u32; 4]) -> RawEvent {
    let [a, b, c, d] = words;
    RawEvent { opcode, tag_or_bloc: tag, primary_u64: primary, a, b, c, d }
}

fn bits(v: Vec3) -> [u32; 3] {
    v.to_array().map(f32::to_bits)
}

/// Three numbers of ten bits each, from -1 to 1.
pub fn pack_normal(n: Vec3) -> u32 {
    let ten = |v: f32| ((v.clamp(-1.0, 1.0) * 511.0).round() as i32 & 0x3FF) as u32;
    ten(n.x) | ten(n.y) << 10 | ten(n.z) << 20
}

fn unpack_normal(v: u32) -> Vec3 {
    let ten = |shift: u32| (((v >> shift) << 22) as i32 >> 22) as f32 / 511.0;
    Vec3::new(ten(0), ten(10), ten(20)).normalize_or_zero()
}

impl Flight {
    pub fn pos(&self) -> DVec3 {
        DVec3::new(self.x, self.y, self.z)
    }

    fn set_pos(&mut self, at: DVec3) {
        [self.x, self.y, self.z] = at.to_array();
    }

    /// What pulls it down. Missiles integrate real gravity inside `homing.rs`; shells fall here.
    fn gravity(&self) -> f32 {
        if self.homing.is_some() { 0.0 } else { GRAVITY }
    }

    /// Falling is worked out exactly; within a tick the way is the straight line to where it leads.
    fn next_way(&self) -> Vec3 {
        self.vel * TICK_SECONDS - Vec3::Y * (0.5 * self.gravity() * TICK_SECONDS * TICK_SECONDS)
    }

    fn vel_after(&self, share: f32) -> Vec3 {
        self.vel - Vec3::Y * (self.gravity() * TICK_SECONDS * share)
    }

    fn is_guarded(&self) -> bool {
        self.homing.as_ref().is_some_and(|h| h.clear > 0.0)
    }

    fn is_sane(&self) -> bool {
        let inside = |v: f64| PLACE.contains(&v);
        self.pos().to_array().into_iter().all(inside) && self.vel.to_array().into_iter().all(|v| SPEED.contains(&f64::from(v)))
    }
}

/// What a gun of this make does with one round: speed, and the push that the gun gets, in newton seconds.
fn fire(gun: &GunSpec, rules: &FlightRules) -> Option<(f32, f32)> {
    let mut cannon = ModularCannon::new(0, CannonKind::NavalBigCannon, gun.barrel_length, 0).with_barrels(1).with_caliber(gun.caliber()?);
    cannon.charge = 1.0;
    cannon.load_ammo(AmmoKind::StandardAp);
    let shot = cannon.fire()?;
    Some((gun.muzzle_speed, shot.recoil_impulse_ns * rules.recoil))
}

/// A shell and the push on its gun, if the table has both. Its place and direction are still open.
fn shell(what: u32, config: &BalanceConfig) -> Option<(Flight, f32)> {
    let [gun_id, shell_id, ..] = what.to_le_bytes();
    let gun = config.munitions.gun.iter().find(|g| g.id == gun_id)?;
    let shell = config.find_shell_by_id(shell_id)?;
    let (muzzle_speed, push) = fire(gun, &config.munitions.flight)?;
    let penetration = gun.penetration * shell.penetration_mult;
    Some((Flight { gun: gun_id, shell: shell_id, penetration, damage: gun.damage, muzzle_speed, hull: gun.shell_hull, ..Flight::default() }, push))
}

/// The same for a missile. It needs a target that this batch tells of, and is thrown out so gently that nothing is pushed.
fn missile(what: u32, space: u32, target: u32, config: &BalanceConfig, batch: &FlightBatch) -> Option<(Flight, f32)> {
    let gun = what as u8;
    let spec = config.find_missile(gun)?;
    let homing = Some(Homing::new(target, batch.target(target)?, space, DVec3::ZERO, Vec3::Y, what >> 17, spec.fuel_mass_kg));
    let penetration = spec.penetration * config.warhead_of(spec)?.penetration_mult;
    Some((Flight { gun, penetration, damage: spec.damage, muzzle_speed: spec.launch_speed, hull: spec.hull, homing, ..Flight::default() }, 0.0))
}

impl FlightBank {
    fn fits(&self) -> Result<(), String> {
        must(self.slots.len() <= MAX_FLIGHTS, || format!("{} rounds are more than the {MAX_FLIGHTS} allowed", self.slots.len()))
    }

    pub fn count(&self) -> usize {
        self.slots.iter().filter(|s| s.flies).count()
    }

    pub fn missiles(&self) -> usize {
        self.slots.iter().filter(|s| s.flies && s.flight.homing.is_some()).count()
    }

    pub fn get(&self, handle: SlotHandle) -> Option<&Flight> {
        let slot = self.slots.get(handle.index as usize)?;
        (slot.flies && slot.generation == handle.generation).then_some(&slot.flight)
    }

    /// Works off one command. Says whether it was one about flights.
    pub fn command(&mut self, cmd: &RawCommand, config: &BalanceConfig, batch: &mut FlightBatch, shields: &mut impl Shields) -> bool {
        if !(CMD_FLIGHT_FIRST..=CMD_FLIGHT_LAST).contains(&cmd.opcode) {
            return false;
        }
        if !matches!(cmd.opcode, CMD_FOUND_BLOCK | CMD_FOUND_BODY | CMD_FOUND_PART | CMD_FOUND_SHIELD) {
            self.fly(config, batch, shields);
        }
        match cmd.opcode {
            CMD_SHIP_MIDDLE => {
                let offset = cmd.last_pos();
                batch.middle = offset.is_finite().then(|| (cmd.tag, place([cmd.p0, cmd.p1, cmd.p2], offset)));
                if batch.middle.is_none() {
                    batch.refuse();
                }
            }
            CMD_SHIP_MOTION => match batch.middle.take() {
                Some((space, middle)) if space == cmd.tag && cmd.first_pos().is_finite() && cmd.last_pos().is_finite() => {
                    batch.moving.push(Moving { space, middle, vel: cmd.first_pos(), spin: cmd.last_pos() });
                }
                _ => batch.refuse(),
            },
            CMD_TARGET => {
                let offset = cmd.last_pos();
                let at = place([cmd.p0, cmd.p1, cmd.p2], offset);
                batch.target = (offset.is_finite() && at.to_array().into_iter().all(|v| PLACE.contains(&v))).then_some((cmd.tag, at));
                if batch.target.is_none() {
                    batch.refuse();
                }
            }
            CMD_TARGET_MOTION => match batch.target.take() {
                Some((id, at)) if id == cmd.tag && cmd.first_pos().to_array().into_iter().all(|v| SPEED.contains(&f64::from(v))) => {
                    batch.set_target(id, Target { at, vel: cmd.first_pos() });
                }
                _ => batch.refuse(),
            },
            CMD_LAUNCH => batch.launch = Some(*cmd),
            CMD_LAUNCH_FROM => self.launch(cmd, config, batch, shields),
            CMD_LOOK => {
                let seen_to = f32::from_bits(cmd.p1);
                if (0.0..=1.0).contains(&seen_to) {
                    batch.look = Some(Look { handle: SlotHandle { index: cmd.tag, generation: cmd.p0 }, seen_to, ends: cmd.p2 != 0 });
                    batch.part = (0.0, 1.0);
                } else {
                    batch.refuse();
                }
            }
            CMD_FOUND_BLOCK => {
                let (share, normal) = (f32::from_bits(cmd.p5), unpack_normal(cmd.p4));
                if !(0.0..=1.0).contains(&share) || normal == Vec3::ZERO {
                    batch.refuse();
                } else {
                    let [material, plate, own, _] = cmd.p3.to_le_bytes();
                    let block = [cmd.p0, cmd.p1, cmd.p2].map(|v| v as i32);
                    batch.finds.push(Find { share, what: What::Block { space: cmd.tag, block, material, plate, own: own != 0, normal } });
                }
            }
            CMD_FOUND_BODY => {
                let share = f32::from_bits(cmd.p0);
                if (0.0..=1.0).contains(&share) {
                    batch.finds.push(Find { share, what: What::Body(cmd.tag) });
                } else {
                    batch.refuse();
                }
            }
            CMD_FOUND_PART => {
                let (from, to) = (f32::from_bits(cmd.p0), f32::from_bits(cmd.p1));
                if 0.0 <= from && from < to && to <= 1.0 {
                    batch.part = (from, to);
                } else {
                    batch.refuse();
                }
            }
            CMD_FOUND_SHIELD => {
                let (from, to) = (cmd.first_pos(), cmd.last_pos());
                if !(from.is_finite() && to.is_finite()) {
                    batch.refuse();
                } else if let Some(entry) = shields.entry(cmd.tag, from, to) {
                    let share = batch.part.0 + (batch.part.1 - batch.part.0) * entry.share;
                    batch.finds.push(Find { share, what: What::Shield(ShieldEntry { share, ..entry }) });
                }
            }
            _ => batch.refuse(),
        }
        true
    }

    fn launch(&mut self, from: &RawCommand, config: &BalanceConfig, batch: &mut FlightBatch, shields: &mut impl Shields) {
        let (offset, bore) = (from.first_pos(), from.last_pos());
        let Some(cmd) = batch.launch.take() else { return batch.refuse() };
        let refused = fact(EVT_LAUNCHED, cmd.tag, SlotHandle::INVALID.pack(), [0; 4]);
        let round = if cmd.p4 & IS_MISSILE == 0 { shell(cmd.p4, config) } else { missile(cmd.p4, cmd.p0, from.tag, config, batch) };
        let (Some((round, push)), Some(bore), true) = (round, bore.try_normalize(), offset.is_finite()) else {
            batch.refuse();
            return shields.facts().push(refused);
        };
        let Launched { at, bore, vel } = batch.moved(cmd.p0, place([cmd.p1, cmd.p2, cmd.p3], offset), bore);
        let free = self.slots.iter().position(|s| !s.flies);
        if free.is_none() && self.slots.len() >= MAX_FLIGHTS {
            return shields.facts().push(refused);
        }
        let raw_vel = bore * round.muzzle_speed + vel;
        let launch_vel = if round.homing.is_some() { crate::homing::clamp_speed(raw_vel) } else { raw_vel };
        let mut flight = Flight { vel: launch_vel, owner: cmd.p5, ..round };
        if let Some(homing) = &mut flight.homing {
            homing.set_launch(at, bore);
        }
        flight.set_pos(at);
        if !flight.is_sane() {
            batch.refuse();
            return shields.facts().push(refused);
        }
        let index = free.unwrap_or_else(|| {
            self.slots.push(FlightSlot::default());
            self.slots.len() - 1
        });
        let slot = &mut self.slots[index];
        (slot.generation, slot.flies) = (slot.generation.wrapping_add(1), true);
        let handle = SlotHandle { index: index as u32, generation: slot.generation };
        if let Some(homing) = &mut flight.homing {
            homing.apply_seed(crate::homing::launch_seed(handle.index, handle.generation, from.tag, [cmd.p1, cmd.p2, cmd.p3]));
        }
        let [x, y, z] = bits(flight.vel);
        slot.flight = flight;
        shields.facts().push(fact(EVT_LAUNCHED, cmd.tag, handle.pack(), [push.to_bits(), x, y, z]));
    }

    /// All finds of one round are known: it flies as far as somebody looked, and meets them by their time.
    fn fly(&mut self, config: &BalanceConfig, batch: &mut FlightBatch, shields: &mut impl Shields) {
        let Some(Look { handle, seen_to, ends }) = batch.look.take() else {
            if !batch.finds.is_empty() {
                batch.finds.clear();
                batch.refuse();
            }
            return;
        };
        let mut finds = std::mem::take(&mut batch.finds);
        finds.retain(|f| f.share <= seen_to);
        finds.sort_unstable_by(|a, b| a.share.total_cmp(&b.share).then_with(|| a.rank().cmp(&b.rank())));
        let slot = self.slots.get_mut(handle.index as usize).filter(|s| s.flies && s.generation == handle.generation && s.flight.told);
        if let Some(slot) = slot {
            slot.flies = meet(&mut slot.flight, handle, &finds, seen_to, ends, config, batch, shields);
            slot.clear_if_over();
        }
        finds.clear();
        batch.finds = finds;
    }

    /// The end of a batch.
    pub fn finish(&mut self, config: &BalanceConfig, batch: &mut FlightBatch, shields: &mut impl Shields) {
        self.fly(config, batch, shields);
        if batch.launch.take().is_some() || batch.middle.take().is_some() || batch.target.take().is_some() {
            batch.refuse();
        }
    }

    /// A tick is over. Whoever was told a way and got no look stood still, and does not steer either. Then the ways of the next tick are told, as many as
    /// there is room for, in the order in which they shall be looked at.
    pub fn step(&mut self, config: &BalanceConfig, batch: &mut FlightBatch, room: usize, events: &mut Vec<RawEvent>) {
        batch.order.clear();
        for (i, slot) in self.slots.iter_mut().enumerate().filter(|(_, s)| s.flies) {
            let flight = &mut slot.flight;
            flight.ticks += 1;
            if flight.told || flight.waited > 0 {
                flight.waited += 1;
            }
            flight.told = false;
            // Whoever looks ends it when its time is up. This is for a round that nobody looks for.
            if flight.ticks > MOST_TICKS + 1 && events.len() < room {
                let gone = u64::from(slot.generation) << 32 | u64::from(OVER_OLD);
                events.push(fact(EVT_FLIGHT_OVER, i as u32, gone, [0; 4]));
                slot.flies = false;
                slot.clear_if_over();
                continue;
            }
            // A guarded missile that got no look at all would be overrun by its moving hull: end it harmlessly.
            if flight.waited > 0 && flight.is_guarded() && events.len() < room {
                batch.cut_guarded = batch.cut_guarded.saturating_add(1);
                let gone = u64::from(slot.generation) << 32 | u64::from(OVER_LOST);
                events.push(fact(EVT_FLIGHT_OVER, i as u32, gone, [0; 4]));
                slot.flies = false;
                slot.clear_if_over();
                continue;
            }
            let pos = flight.pos();
            if let Some(homing) = &mut flight.homing {
                if flight.ticks > 1 {
                    let moved = batch.moved(homing.space, homing.origin(), homing.out);
                    homing.move_origin(moved.at, moved.bore);
                    homing.follow(batch.target(homing.target));
                }
                // Velocity of the launching ship directly under the missile at the end of this tick (share = 1.0),
                // matching both freshly launched rounds (already placed by `batch.moved`) and flown rounds after `meet`.
                let hull_vel = batch.speed_at(homing.space, pos, 1.0);
                if flight.waited == 0 {
                    homing.update_clear(pos);
                    flight.vel = homing.steer(pos, flight.vel, hull_vel, config.find_missile(flight.gun));
                }
            }
            batch.order.push((!flight.is_guarded(), std::cmp::Reverse(flight.waited), i as u32));
        }
        batch.order.sort_unstable();
        for &(_, _, index) in &batch.order {
            let FlightSlot { generation, flight, .. } = &mut self.slots[index as usize];
            let steers = flight.homing.is_some();
            if events.len() + if steers { 3 } else { 2 } > room {
                // Not told is not looked for: it stands still, and is among the first next time.
                flight.waited = flight.waited.max(1);
                continue;
            }
            (flight.way, flight.told) = (flight.next_way(), true);
            let block = flight.pos().floor();
            let offset = bits((flight.pos() - block).as_vec3());
            let [x, y, z] = block.to_array().map(|v| v as i32 as u32);
            let handle = SlotHandle { index, generation: *generation };
            let burns = flight.homing.as_ref().is_some_and(|h| h.burns);
            let flags = u32::from(!flight.left_gun) | u32::from(steers) << 1 | u32::from(burns) << 2;
            let what = u32::from(flight.gun) | u32::from(flight.shell) << 8 | flags << 16;
            events.push(fact(EVT_FLIGHT, index, handle.pack(), [x, y, z, what]));
            let [wx, wy, wz] = bits(flight.way);
            events.push(fact(EVT_FLIGHT_WAY, index, u64::from(offset[0]) | u64::from(offset[1]) << 32, [offset[2], wx, wy, wz]));
            if let Some(homing) = &flight.homing {
                events.push(fact(
                    EVT_FLIGHT_ATTITUDE,
                    index,
                    handle.pack(),
                    [pack_normal(homing.nose), pack_normal(homing.jet), homing.thrust_share.to_bits(), 0],
                ));
            }
        }
    }
}

/// A round goes along its way. Says whether it flies on.
#[allow(clippy::too_many_arguments)]
fn meet(
    flight: &mut Flight, handle: SlotHandle, finds: &[Find], seen_to: f32, ends: bool, config: &BalanceConfig, batch: &mut FlightBatch,
    shields: &mut impl Shields,
) -> bool {
    flight.told = false;
    if let Some(homing) = &flight.homing {
        if seen_to < 1.0 && homing.clear > 0.0 {
            batch.cut_guarded = batch.cut_guarded.saturating_add(1);
            shields.facts().push(over(handle, flight.way, 0.0, OVER_LOST));
            return false;
        }
        let spec = config.find_missile(flight.gun);
        let told = batch.target(homing.target);
        let fuse = spec.and_then(|s| homing.fuse(flight.pos(), flight.way, seen_to, told, s));
        return meet_as_missile(flight, handle, finds, seen_to, ends, fuse, spec, config, batch, shields);
    }
    let (start, way) = (flight.pos(), flight.way);
    let along = |share: f32| start + (way * share).as_dvec3();
    let over = |share: f32, why: u32| over(handle, way, share, why);
    let rules = &config.munitions.flight;
    let mut touches_gun = false;
    let kind = config.find_shell_by_id(flight.shell).and_then(|s| DamageKind::from_weapon_kind(&s.damage_kind)).unwrap_or(DamageKind::KineticAp);
    for find in finds {
        let share = find.share;
        let vel = flight.vel_after(share);
        match find.what {
            What::Shield(entry) => {
                if shields.take(&entry, kind, flight.damage, handle.index) {
                    shields.facts().push(over(share, OVER_SHIELD));
                    return false;
                }
            }
            What::Body(id) => {
                let [x, y, z] = bits(vel);
                shields.facts().push(fact(EVT_BODY_HIT, id, handle.pack(), [flight.damage.to_bits(), x, y, z]));
            }
            What::Block { own: true, .. } if !flight.left_gun => touches_gun = true,
            What::Block { space, block, .. } if batch.broken.contains(&(space, block)) => {}
            What::Block { space, block, material, plate, normal, .. } => {
                let ground = batch.speed_at(space, along(share), share);
                let against = vel - ground;
                if against.dot(normal) >= 0.0 {
                    continue; // the block moves away from it
                }
                let armour = config.materials.material.iter().find(|m| m.id == material);
                let (Some(armour), Some(thickness)) = (armour, PlateThickness::from_u8(plate)) else {
                    // Nothing breaks this one.
                    shields.facts().push(over(share, OVER_STOPPED));
                    return false;
                };
                let speed = against.length();
                let force = (speed / flight.muzzle_speed.max(1.0)).min(2.0);
                let gun = config.munitions.gun.iter().find(|g| g.id == flight.gun);
                let hit = evaluate_armor_impact(armour, ArmorImpactInput {
                    incoming_dir: against,
                    surface_normal: normal,
                    damage_kind: kind,
                    caliber_mm: gun.map_or(0.0, |g| g.caliber_mm),
                    penetration: flight.penetration * force,
                    raw_damage: flight.damage,
                    plate: ArmorPlateState { thickness, ..ArmorPlateState::full_pristine() },
                    is_tandem: false,
                });
                match hit.outcome {
                    ArmorOutcomeKind::Penetrated | ArmorOutcomeKind::Overmatched => {
                        batch.broken.push((space, block));
                        let [x, y, z] = block.map(|v| v as u32);
                        shields.facts().push(fact(EVT_BLOCK_BROKEN, space, handle.pack(), [x, y, z, share.to_bits()]));
                        // The same as going through the layers of a hull in `armor.rs`.
                        let scale = thickness.scale();
                        flight.damage = hit.penetrating_damage.min(flight.damage * (1.0 - 0.08 * scale));
                        flight.penetration = (flight.penetration - armour.kinetic_ac * scale * 0.78 / force.max(0.01)).max(0.0);
                        // What is left of it lies in the hole. The next find would stop it at once.
                    }
                    ArmorOutcomeKind::Ricochet | ArmorOutcomeKind::Reflected => {
                        flight.set_pos(along(share) + (normal.as_dvec3() * OFF_SURFACE));
                        flight.vel = hit.deflected_dir * (speed * rules.bounce_keeps) + ground;
                        flight.damage *= rules.bounce_keeps;
                        flight.penetration *= rules.bounce_keeps;
                        (flight.waited, flight.left_gun) = (0, flight.left_gun || !touches_gun);
                        if !flight.is_sane() {
                            shields.facts().push(over(share, OVER_LOST));
                            return false;
                        }
                        let [x, y, z] = bits(flight.vel);
                        shields.facts().push(fact(EVT_FLIGHT_BOUNCED, handle.index, handle.pack(), [x, y, z, share.to_bits()]));
                        return true;
                    }
                    ArmorOutcomeKind::Stopped => {
                        shields.facts().push(over(share, OVER_STOPPED));
                        return false;
                    }
                }
            }
        }
    }
    go_on(flight, handle, seen_to, ends, touches_gun, rules, shields)
}

/// Where and why a round is over.
fn over(handle: SlotHandle, way: Vec3, share: f32, why: u32) -> RawEvent {
    let [x, y, z] = bits(way * share);
    fact(EVT_FLIGHT_OVER, handle.index, u64::from(handle.generation) << 32 | u64::from(why), [x, y, z, share.to_bits()])
}

/// The same for a missile: whatever it meets first ends it, and at `fuse` it bursts by itself.
#[allow(clippy::too_many_arguments)]
fn meet_as_missile(
    flight: &mut Flight, handle: SlotHandle, finds: &[Find], seen_to: f32, ends: bool, fuse: Option<f32>, spec: Option<&MissileSpec>,
    config: &BalanceConfig, batch: &mut FlightBatch, shields: &mut impl Shields,
) -> bool {
    let rules = &config.munitions.flight;
    let way = flight.way;
    let warhead = spec.and_then(|s| config.warhead_of(s));
    let kind = warhead.and_then(|w| DamageKind::from_weapon_kind(&w.damage_kind)).unwrap_or(DamageKind::KineticAp);
    let mut touches_gun = false;
    for find in finds.iter().filter(|f| fuse.is_none_or(|fuse| f.share <= fuse)) {
        let share = find.share;
        let armed = spec.is_some_and(|s| flight.homing.as_ref().is_some_and(|h| h.is_armed_at(share, s)));
        // One that is not armed only breaks.
        let (damage, end) = if armed { (flight.damage, OVER_BURST) } else { (rules.spent_damage.min(flight.damage), OVER_STOPPED) };
        match find.what {
            What::Shield(entry) => {
                if shields.take(&entry, kind, damage * warhead.map_or(1.0, |w| w.shield_mult), handle.index) {
                    shields.facts().push(over(handle, way, share, OVER_SHIELD));
                    return false;
                }
                continue;
            }
            What::Body(id) => {
                let [x, y, z] = bits(flight.vel_after(share));
                shields.facts().push(fact(EVT_BODY_HIT, id, handle.pack(), [damage.to_bits(), x, y, z]));
            }
            What::Block { own: true, .. } if !flight.left_gun => {
                touches_gun = true;
                continue;
            }
            What::Block { space, block, .. } if batch.broken.contains(&(space, block)) => continue,
            What::Block { space, .. }
                if flight.is_guarded() && flight.homing.as_ref().is_some_and(|h| h.space != 0 && h.space == space) =>
            {
                // A guarded missile that still meets its own moving/rotating ship ends harmlessly with zero damage.
                shields.facts().push(over(handle, way, share, OVER_LOST));
                return false;
            }
            What::Block { space, block, material, plate, normal, .. } => {
                let against = flight.vel_after(share) - batch.speed_at(space, flight.pos() + (way * share).as_dvec3(), share);
                if against.dot(normal) >= 0.0 {
                    continue; // the block moves away from it
                }
                let armour = config.materials.material.iter().find(|m| m.id == material);
                if armed && let (Some(armour), Some(thickness)) = (armour, PlateThickness::from_u8(plate)) {
                    let hit = evaluate_armor_impact(armour, ArmorImpactInput {
                        incoming_dir: against,
                        surface_normal: normal,
                        damage_kind: kind,
                        caliber_mm: spec.map_or(0.0, |s| s.caliber_mm),
                        penetration: flight.penetration,
                        raw_damage: damage,
                        plate: ArmorPlateState { thickness, ..ArmorPlateState::full_pristine() },
                        is_tandem: warhead.is_some_and(|w| w.is_tandem),
                    });
                    if matches!(hit.outcome, ArmorOutcomeKind::Penetrated | ArmorOutcomeKind::Overmatched) {
                        batch.broken.push((space, block));
                        let [x, y, z] = block.map(|v| v as u32);
                        shields.facts().push(fact(EVT_BLOCK_BROKEN, space, handle.pack(), [x, y, z, share.to_bits()]));
                    }
                }
            }
        }
        shields.facts().push(over(handle, way, share, end));
        return false;
    }
    if let Some(share) = fuse {
        shields.facts().push(over(handle, way, share, OVER_BURST));
        return false;
    }
    go_on(flight, handle, seen_to, ends, touches_gun, rules, shields)
}

/// Nothing stopped it: it flies as far as somebody looked. Says whether it flies on.
fn go_on(flight: &mut Flight, handle: SlotHandle, seen_to: f32, ends: bool, touches_gun: bool, rules: &FlightRules, shields: &mut impl Shields) -> bool {
    let way = flight.way;
    flight.set_pos(flight.pos() + (way * seen_to).as_dvec3());
    flight.vel = flight.vel_after(seen_to);
    if seen_to > 0.0 {
        flight.waited = 0;
        flight.left_gun |= !touches_gun;
        if let Some(homing) = &mut flight.homing {
            homing.flew(seen_to);
        }
    } else {
        flight.waited = flight.waited.max(1);
    }
    let gone = if ends || !flight.is_sane() {
        OVER_LOST
    } else if flight.ticks >= MOST_TICKS {
        OVER_OLD
    } else if flight.damage < rules.spent_damage {
        OVER_STOPPED
    } else {
        return true;
    };
    shields.facts().push(over(handle, way, seen_to, gone));
    false
}

#[cfg(test)]
#[path = "flights_tests.rs"]
pub(crate) mod tests;
