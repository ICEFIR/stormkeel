//! One hash over everything that decides how the world goes on. Two runs with the same input must agree on it after
//! every step (D-008).
//!
//! Every struct lists its fields through [`hashed!`], which takes it apart without `..`: a new field does not compile
//! until someone puts it in the hash or, with a reason, under `leaves out`.
//!
//! The same lists say whether a world is sound: every fractional number lies in the range its field gives, and what one
//! struct says about another holds. Only a sound world is saved or loaded. The ranges are far wider than play needs, but
//! close enough that no step computes its way out of them or to infinity; a fractional field without one does not compile.

use std::ops::RangeInclusive;

use glam::Vec3;

use crate::politics::SplitMix64;

pub(crate) struct StateHash {
    hash: u64,
    /// A value of up to 32 bits that waits for a second one, so that both take the time of one.
    half: Option<u32>,
}

impl StateHash {
    pub(crate) fn of(state: &impl Hashed) -> u64 {
        let mut hash = Self {
            hash: 0xcbf2_9ce4_8422_2325,
            half: None,
        };
        state.add_to(&mut hash);
        hash.word(u64::from(hash.half.unwrap_or(0)));
        hash.hash
    }

    /// One step of SplitMix64 (Steele, Lea and Flood 2014, with the constants of Vigna's `splitmix64.c`), started from
    /// the hash so far with the word mixed in. It spreads every bit of a word over all 64 bits before the next word
    /// comes, and no two words lead to the same hash from the same start.
    #[inline]
    pub(crate) fn word(&mut self, v: u64) {
        self.hash = SplitMix64::new(self.hash ^ v).next_u64();
    }

    #[inline]
    pub(crate) fn half(&mut self, v: u32) {
        match self.half.take() {
            None => self.half = Some(v),
            Some(first) => self.word(u64::from(first) | u64::from(v) << 32),
        }
    }
}

pub(crate) type Range = RangeInclusive<f64>;

/// A coordinate in blocks. Minecraft's border is at 30 million.
pub(crate) const PLACE: Range = -1e8..=1e8;
/// One part of a speed, in blocks per second.
pub(crate) const SPEED: Range = -1e6..=1e6;
/// Hit points and shield strength, and what comes back of them per second.
pub(crate) const HEALTH: Range = 0.0..=1e9;
/// A share of a whole, or a chance.
pub(crate) const SHARE: Range = 0.0..=1.0;
/// Seconds. A 32-bit clock that runs in ticks stands still long before the end.
pub(crate) const SECONDS: Range = 0.0..=1e7;

pub(crate) trait Hashed {
    fn add_to(&self, hash: &mut StateHash);
}

pub(crate) trait Sound {
    /// What is wrong in here, with the way to it; an error if this cannot be part of a world that goes on.
    fn sound(&self) -> Result<(), String>;

    /// Shows a test every fractional number and its range.
    #[cfg(test)]
    fn numbers(&mut self, _see: &mut See) {}
}

/// Fractional numbers. They are sound only within a range, so they have no `sound` of their own.
pub(crate) trait Fractional {
    fn within(&self, range: &Range) -> Result<(), String>;

    #[cfg(test)]
    fn numbers_in(&mut self, range: &Range, see: &mut See);
}

/// Gets a number and its range and returns what the number shall be.
#[cfg(test)]
pub(crate) type See<'a> = dyn FnMut(f64, &Range) -> f64 + 'a;

/// `sound` of a part, with its name in front of what is wrong.
pub(crate) fn sound_in(name: impl std::fmt::Display, part: &impl Sound) -> Result<(), String> {
    named(name, part.sound())
}

pub(crate) fn named(name: impl std::fmt::Display, found: Result<(), String>) -> Result<(), String> {
    found.map_err(|why| format!("{name}: {why}"))
}

/// `Ok` if this holds, otherwise the reason.
pub(crate) fn must(holds: bool, why: impl FnOnce() -> String) -> Result<(), String> {
    if holds { Ok(()) } else { Err(why()) }
}

/// Hashes a struct field by field and checks each field; `in` gives the range of a fractional one. `leaves out` names
/// the fields that do not count, `when` one without which the others mean nothing, `if` a function that checks how the
/// fields fit together.
macro_rules! hashed {
    ($name:ty { $($field:ident $(in $range:expr)?),* $(,)? } $(leaves out { $($out:ident),* $(,)? })? $(when $flag:ident)? $(if $fits:path)?) => {
        impl $crate::state_hash::Hashed for $name {
            #[inline]
            fn add_to(&self, hash: &mut $crate::state_hash::StateHash) {
                let Self { $($field,)* $($($out: _,)*)? $($flag,)? } = self;
                $($crate::state_hash::Hashed::add_to($flag, hash);
                if !*$flag {
                    return;
                })?
                $($crate::state_hash::Hashed::add_to($field, hash);)*
            }
        }

        impl $crate::state_hash::Sound for $name {
            fn sound(&self) -> Result<(), String> {
                let Self { $($field,)* $($($out: _,)*)? $($flag,)? } = self;
                $(if !*$flag {
                    return Ok(());
                })?
                $($crate::state_hash::named(stringify!($field), $crate::state_hash::field!(sound $field $(in $range)?))?;)*
                $($fits(self)?;)?
                Ok(())
            }

            #[cfg(test)]
            fn numbers(&mut self, see: &mut $crate::state_hash::See) {
                let Self { $($field,)* $($($out: _,)*)? $($flag,)? } = self;
                $(if !*$flag {
                    return;
                })?
                $($crate::state_hash::field!(numbers $field $(in $range)?, see);)*
            }
        }
    };
}

macro_rules! field {
    (sound $field:ident) => { $crate::state_hash::Sound::sound($field) };
    (sound $field:ident in $range:expr) => { $crate::state_hash::Fractional::within($field, &$range) };
    (numbers $field:ident, $see:ident) => { $crate::state_hash::Sound::numbers($field, $see) };
    (numbers $field:ident in $range:expr, $see:ident) => { $crate::state_hash::Fractional::numbers_in($field, &$range, $see) };
}

/// Hashes enums without fields and plain numbers of up to 32 bits by their value.
macro_rules! hashed_as_number {
    ($($name:ty),* $(,)?) => {
        $(impl $crate::state_hash::Hashed for $name {
            #[inline]
            fn add_to(&self, hash: &mut $crate::state_hash::StateHash) {
                hash.half(*self as u32);
            }
        }

        impl $crate::state_hash::Sound for $name {
            /// Reading it has already refused values that are not of this type.
            fn sound(&self) -> Result<(), String> {
                Ok(())
            }
        })*
    };
}

pub(crate) use {field, hashed, hashed_as_number};

hashed_as_number!(bool, u8, u32, u16, i16, i32);

impl Hashed for u64 {
    #[inline]
    fn add_to(&self, hash: &mut StateHash) {
        hash.word(*self);
    }
}

impl Hashed for usize {
    #[inline]
    fn add_to(&self, hash: &mut StateHash) {
        hash.word(*self as u64);
    }
}

impl<T: Hashed + ?Sized> Hashed for &T {
    #[inline]
    fn add_to(&self, hash: &mut StateHash) {
        (**self).add_to(hash);
    }
}

impl<A: Hashed, B: Hashed> Hashed for (A, B) {
    #[inline]
    fn add_to(&self, hash: &mut StateHash) {
        self.0.add_to(hash);
        self.1.add_to(hash);
    }
}

impl Hashed for f32 {
    #[inline]
    fn add_to(&self, hash: &mut StateHash) {
        hash.half(self.to_bits());
    }
}

impl Hashed for f64 {
    #[inline]
    fn add_to(&self, hash: &mut StateHash) {
        hash.word(self.to_bits());
    }
}

impl Hashed for Vec3 {
    #[inline]
    fn add_to(&self, hash: &mut StateHash) {
        [self.x, self.y, self.z].add_to(hash);
    }
}

impl Hashed for String {
    fn add_to(&self, hash: &mut StateHash) {
        self.as_bytes().add_to(hash);
    }
}

impl<T: Hashed> Hashed for [T] {
    #[inline]
    fn add_to(&self, hash: &mut StateHash) {
        hash.word(self.len() as u64);
        self.iter().for_each(|v| v.add_to(hash));
    }
}

impl<T: Hashed> Hashed for Box<T> {
    #[inline]
    fn add_to(&self, hash: &mut StateHash) {
        (**self).add_to(hash);
    }
}

impl<T: Hashed> Hashed for Option<T> {
    #[inline]
    fn add_to(&self, hash: &mut StateHash) {
        self.is_some().add_to(hash);
        self.iter().for_each(|v| v.add_to(hash));
    }
}

impl<T: Hashed> Hashed for Vec<T> {
    #[inline]
    fn add_to(&self, hash: &mut StateHash) {
        self.as_slice().add_to(hash);
    }
}

impl<T: Hashed, const N: usize> Hashed for [T; N] {
    #[inline]
    fn add_to(&self, hash: &mut StateHash) {
        self.iter().for_each(|v| v.add_to(hash));
    }
}

macro_rules! always_sound {
    ($($name:ty),*) => {
        $(impl Sound for $name {
            fn sound(&self) -> Result<(), String> {
                Ok(())
            }
        })*
    };
}

always_sound!(u64, usize, String);

impl<T: Sound> Sound for [T] {
    fn sound(&self) -> Result<(), String> {
        self.iter().enumerate().try_for_each(|(i, v)| sound_in(i, v))
    }

    #[cfg(test)]
    fn numbers(&mut self, see: &mut See) {
        self.iter_mut().for_each(|v| v.numbers(see));
    }
}

impl<T: Sound> Sound for Option<T> {
    fn sound(&self) -> Result<(), String> {
        self.as_ref().map_or(Ok(()), Sound::sound)
    }

    #[cfg(test)]
    fn numbers(&mut self, see: &mut See) {
        self.iter_mut().for_each(|v| v.numbers(see));
    }
}

macro_rules! sound_as_slice {
    ($([$($generics:tt)*] $name:ty),*) => {
        $(impl<$($generics)*> Sound for $name {
            fn sound(&self) -> Result<(), String> {
                self[..].sound()
            }

            #[cfg(test)]
            fn numbers(&mut self, see: &mut See) {
                self[..].numbers(see);
            }
        })*
    };
}

sound_as_slice!([T: Sound] Vec<T>, [T: Sound, const N: usize] [T; N], [T: Sound, const N: usize] Box<[T; N]>);

impl Fractional for f64 {
    /// A number that is not one is in no range.
    fn within(&self, range: &Range) -> Result<(), String> {
        must(range.contains(self), || format!("{self} is not between {} and {}", range.start(), range.end()))
    }

    #[cfg(test)]
    fn numbers_in(&mut self, range: &Range, see: &mut See) {
        *self = see(*self, range);
    }
}

impl Fractional for f32 {
    fn within(&self, range: &Range) -> Result<(), String> {
        f64::from(*self).within(range)
    }

    #[cfg(test)]
    fn numbers_in(&mut self, range: &Range, see: &mut See) {
        *self = see(f64::from(*self), range) as f32;
    }
}

impl Fractional for Vec3 {
    fn within(&self, range: &Range) -> Result<(), String> {
        self.as_ref().within(range)
    }

    #[cfg(test)]
    fn numbers_in(&mut self, range: &Range, see: &mut See) {
        self.as_mut().numbers_in(range, see);
    }
}

impl<const N: usize> Fractional for [f32; N] {
    fn within(&self, range: &Range) -> Result<(), String> {
        self.iter().try_for_each(|v| v.within(range))
    }

    #[cfg(test)]
    fn numbers_in(&mut self, range: &Range, see: &mut See) {
        self.iter_mut().for_each(|v| v.numbers_in(range, see));
    }
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;
    use crate::carrier::{SquadronPhase, StrikeCraftKind};
    use crate::economy::Commodity;
    use crate::fluid::{FluidKind, FluidVessel};
    use crate::politics::{EmpireId, PowerBlocId};
    use crate::shield::{ShieldFieldType, ShieldState, ShieldVolume};
    use crate::shield_sheets::{Push, Sheets};
    use crate::shield_bank::ShieldHelper;
    use crate::ship_graph::{LinkKind, ShipSubsystemGraph, SubsystemKind};
    use crate::world_graph::{ContractKind, SettlementTier};
    use crate::WorldSim;

    /// A world with something in every list.
    pub(crate) fn world() -> WorldSim {
        let mut w = WorldSim::new();
        for _ in 0..1000 {
            if !w.macro_world.convoys.is_empty() && !w.macro_world.contracts.is_empty() {
                break;
            }
            w.macro_world.step_macro_hour();
        }
        let (convoys, contracts) = (w.macro_world.convoys.len(), w.macro_world.contracts.len());
        assert!(convoys > 0 && contracts > 0, "after 1000 hours there are {convoys} convoys and {contracts} contracts, but the tests need one of each");
        crate::great_works::tests::start_building(&mut w.macro_world);
        crate::relief::tests::send_relief(&mut w.macro_world);
        w.shields.add(ShieldVolume::new(1, Vec3::ZERO, 8.0, 250.0));
        let push = Push { sheet: 3, now: [1.0, -0.5], goal: [2.0, -1.0], waits: 9, told: [2.0, -1.0], told_hurries: false };
        w.shields.placed[0].sheets = Some(Sheets::new(Vec3::new(112.0, 35.25, 43.5)));
        w.shields.placed[0].sheets.as_mut().unwrap().pushes.push(push);
        w.shields.helpers.push(ShieldHelper { id: 1, space: 1, block: [0; 3], bonus: 0.5 });
        w.fluid_vessels
            .push(FluidVessel::new(1, FluidKind::Honey, 6.0, 0.75));
        w.ships.push(ShipSubsystemGraph::canonical_cruiser(
            1,
            EmpireId::Koldrun,
        ));
        w.squadrons
            .launch_wing(1, StrikeCraftKind::Interceptor, 4, Vec3::ONE, Vec3::ONE)
            .unwrap();
        w.pose_history.record_pose(1, 1, Vec3::ONE, Vec3::ONE, 8.0);
        crate::flights::tests::one_of_each_in_the_air(&mut w);
        w
    }

    /// The name of a change and what it does.
    type Change = (&'static str, fn(&mut WorldSim));

    /// One change of every field that counts.
    pub(crate) fn changes() -> Vec<Change> {
        macro_rules! changes {
            ($w:ident: $($change:expr;)*) => { vec![$((stringify!($change), (|$w: &mut WorldSim| { $change; }) as fn(&mut WorldSim))),*] };
        }
        changes! { w:
            w.tick += 1;
            w.shields.placed.clear();
            w.shields.placed[0].id += 1;
            w.shields.placed[0].aboard ^= true;
            w.shields.placed[0].block[1] -= 1;
            w.shields.tell(1, &mut vec![]);
            w.shields.placed[0].sheets = None;
            w.shields.placed[0].sheets.as_mut().unwrap().size.y += 1.0;
            w.shields.placed[0].sheets.as_mut().unwrap().pushes.clear();
            w.shields.placed[0].sheets.as_mut().unwrap().pushes[0].sheet += 1;
            w.shields.placed[0].sheets.as_mut().unwrap().pushes[0].now[1] += 0.5;
            w.shields.placed[0].sheets.as_mut().unwrap().pushes[0].goal[0] += 0.5;
            w.shields.placed[0].sheets.as_mut().unwrap().pushes[0].waits += 1;
            w.shields.placed[0].sheets.as_mut().unwrap().pushes[0].told[0] += 0.5;
            w.shields.helpers.clear();
            w.shields.helpers[0].id += 1;
            w.shields.helpers[0].space += 1;
            w.shields.helpers[0].block[1] -= 1;
            w.shields.helpers[0].bonus += 0.1;
            w.shields.placed[0].volume.sub_level_id += 1;
            w.shields.placed[0].volume.local_center.y = 1.0;
            w.shields.placed[0].volume.half.z += 1.0;
            w.shields.placed[0].volume.field_type = other(w.shields.placed[0].volume.field_type, [ShieldFieldType::BalancedHex, ShieldFieldType::FaradayWard]);
            w.shields.placed[0].volume.integrity -= 1.0;
            w.shields.placed[0].volume.max_integrity += 1.0;
            w.shields.placed[0].volume.recharge_per_sec += 1.0;
            w.shields.placed[0].volume.fade_per_sec += 1.0;
            w.shields.placed[0].volume.quiet_seconds += 1.0;
            w.shields.placed[0].volume.quiet_timer += 1.0;
            w.shields.placed[0].volume.power -= 0.5;
            w.shields.placed[0].volume.bonus += 0.1;
            w.shields.placed[0].volume.overload_timer += 1.0;
            w.shields.placed[0].volume.return_share -= 0.1;
            w.shields.placed[0].volume.overload_cooldown += 1.0;
            w.shields.placed[0].volume.state = other(w.shields.placed[0].volume.state, [ShieldState::Offline, ShieldState::Active]);
            w.fluid_vessels.clear();
            w.fluid_vessels[0].sub_level_id += 1;
            w.fluid_vessels[0].fluid = FluidKind::CryoCoolant;
            w.fluid_vessels[0].fill_fraction -= 0.1;
            w.fluid_vessels[0].volume_m3 += 1.0;
            w.fluid_vessels[0].temperature_k += 1.0;
            w.fluid_vessels[0].pressure_kpa += 1.0;
            w.fluid_vessels[0].slosh_offset.x += 0.1;
            w.fluid_vessels[0].slosh_vel.x += 0.1;
            w.ships.clear();
            w.ships[0].sub_level_id += 1;
            w.ships[0].empire_style = EmpireId::Ilora;
            w.ships[0].derelict = true;
            w.ships[0].leak_mass_shift.z += 0.1;
            w.ships[0].nodes[3].id += 100;
            w.ships[0].nodes[3].kind = other(w.ships[0].nodes[3].kind, [SubsystemKind::Reactor, SubsystemKind::FluidTank]);
            w.ships[0].nodes[3].local_pos.x += 1.0;
            w.ships[0].nodes[3].hp -= 1.0;
            w.ships[0].nodes[3].max_hp += 1.0;
            w.ships[0].nodes[3].emp_stun_seconds += 1.0;
            w.ships[0].nodes[3].valve_closed ^= true;
            w.ships[0].nodes[3].is_honey_fluid ^= true;
            w.ships[0].nodes[3].powered ^= true;
            w.ships[0].nodes[3].cooled ^= true;
            w.ships[0].nodes[3].kinetic_fed ^= true;
            w.ships[0].nodes[3].ammo_fed ^= true;
            w.ships[0].nodes[3].leaking ^= true;
            w.ships[0].edges[0].a += 100;
            w.ships[0].edges[0].b += 100;
            w.ships[0].edges[0].kind = other(w.ships[0].edges[0].kind, [LinkKind::PowerConduit, LinkKind::CoolantPipe]);
            w.ships[0].edges[0].intact ^= true;
            w.squadrons.active[0] = false;
            w.squadrons.active_count += 1;
            w.squadrons.kind[0] = StrikeCraftKind::TorpedoBomber;
            w.squadrons.phase[0] = SquadronPhase::Returning;
            w.squadrons.carrier_sub_level[0] += 1;
            w.squadrons.craft_alive[0] -= 1;
            w.squadrons.pos[0].x += 1.0;
            w.squadrons.home_pos[0].x += 1.0;
            w.squadrons.target_pos[0].x += 1.0;
            w.squadrons.fuel_remaining[0] -= 1.0;
            w.pose_history.clear();
            w.pose_history.record_pose(1, 1, Vec3::X, Vec3::ONE, 8.0);
            w.pose_history.record_pose(1, 1, Vec3::ONE, Vec3::X, 8.0);
            w.pose_history.record_pose(1, 1, Vec3::ONE, Vec3::ONE, 9.0);
            w.pose_history.record_pose(1, 2, Vec3::ONE, Vec3::ONE, 8.0);
            w.pose_history.record_pose(17, 1, Vec3::ONE, Vec3::ONE, 8.0);
            w.flights.slots[0].generation += 1;
            w.flights.slots[0].flies = false;
            w.flights.slots[0].flight.x += 1.0;
            w.flights.slots[0].flight.y += 1.0;
            w.flights.slots[0].flight.z += 1.0;
            w.flights.slots[0].flight.vel.x += 1.0;
            w.flights.slots[0].flight.told ^= true;
            w.flights.slots[0].flight.gun += 1;
            w.flights.slots[0].flight.shell += 1;
            w.flights.slots[0].flight.owner += 1;
            w.flights.slots[0].flight.penetration += 1.0;
            w.flights.slots[0].flight.damage += 1.0;
            w.flights.slots[0].flight.hull += 1.0;
            w.flights.slots[0].flight.ticks += 1;
            w.flights.slots.pop();
            w.flights.slots[1].flight.homing = None;
            w.flights.slots[1].flight.homing.as_mut().unwrap().target += 1;
            w.flights.slots[1].flight.homing.as_mut().unwrap().seen_x += 1.0;
            w.flights.slots[1].flight.homing.as_mut().unwrap().seen_y += 1.0;
            w.flights.slots[1].flight.homing.as_mut().unwrap().seen_z += 1.0;
            w.flights.slots[1].flight.homing.as_mut().unwrap().seen_vel.x += 1.0;
            w.flights.slots[1].flight.homing.as_mut().unwrap().unseen += 1;
            w.flights.slots[1].flight.homing.as_mut().unwrap().blind ^= true;
            w.flights.slots[1].flight.homing.as_mut().unwrap().space += 1;
            w.flights.slots[1].flight.homing.as_mut().unwrap().origin_x += 1.0;
            w.flights.slots[1].flight.homing.as_mut().unwrap().origin_y += 1.0;
            w.flights.slots[1].flight.homing.as_mut().unwrap().origin_z += 1.0;
            w.flights.slots[1].flight.homing.as_mut().unwrap().out.x -= 0.5;
            w.flights.slots[1].flight.homing.as_mut().unwrap().clear += 1.0;
            w.flights.slots[1].flight.homing.as_mut().unwrap().flown += 1.0;
            w.flights.slots[1].flight.homing.as_mut().unwrap().steered += 1;
            w.flights.slots[1].flight.homing.as_mut().unwrap().burns ^= true;
            w.macro_world.hour += 1;
            w.macro_world.rng.next_u64();
            w.macro_world.next_id += 1;
            w.macro_world.total_convoy_deliveries += 1;
            w.macro_world.total_corsair_raids += 1;
            w.macro_world.total_city_turnover += 1;
            w.macro_world.war_attrition_rate += 1e-9;
            w.macro_world.politics.relations[1][2] += 1;
            w.macro_world.politics.harmonic_strain += 1.0;
            w.macro_world.politics.max_strain += 1.0;
            w.macro_world.politics.crisis_threshold += 1.0;
            w.macro_world.politics.drill_pressure_per_hour += 1.0;
            w.macro_world.politics.ilora_stabilize_per_hour += 1.0;
            w.macro_world.politics.strain_crisis_active ^= true;
            w.macro_world.politics.active_border_skirmishes += 1;
            w.macro_world.cities.pop();
            w.macro_world.cities[0].id += 100;
            w.macro_world.cities[0].name.push('x');
            w.macro_world.cities[0].tier = other(w.macro_world.cities[0].tier, [SettlementTier::Tier1Outpost, SettlementTier::Tier2Domain]);
            w.macro_world.cities[0].position[1] += 1.0;
            w.macro_world.cities[0].produce_per_hour[0] += 1;
            w.macro_world.cities[0].consume_per_hour[0] += 1;
            w.macro_world.cities[0].market.station_id += 100;
            w.macro_world.cities[0].market.owner_bloc = other(w.macro_world.cities[0].market.owner_bloc, PowerBlocId::ALL);
            w.macro_world.cities[0].market.stock[0] += 1;
            w.macro_world.cities[0].market.target_stock[0] += 1;
            w.macro_world.cities[0].market.base_prices[0] += 1;
            w.macro_world.corridors.pop();
            w.macro_world.corridors[0].from_city += 1;
            w.macro_world.corridors[0].to_city += 1;
            w.macro_world.corridors[0].commodity = other(w.macro_world.corridors[0].commodity, Commodity::ALL);
            w.macro_world.corridors[0].distance_blocks += 1.0;
            w.macro_world.corridors[0].corsair_risk += 1.0;
            w.macro_world.convoys.pop();
            w.macro_world.convoys[0].id += 100;
            w.macro_world.convoys[0].owner_bloc = other(w.macro_world.convoys[0].owner_bloc, PowerBlocId::ALL);
            w.macro_world.convoys[0].corridor_idx += 1;
            w.macro_world.convoys[0].progress += 1.0;
            w.macro_world.convoys[0].commodity = other(w.macro_world.convoys[0].commodity, Commodity::ALL);
            w.macro_world.convoys[0].cargo_qty += 1;
            w.macro_world.convoys[0].hull_fraction -= 0.1;
            w.macro_world.convoys[0].hydrated ^= true;
            w.macro_world.contracts.pop();
            w.macro_world.contracts[0].id += 100;
            w.macro_world.contracts[0].issuer_bloc = other(w.macro_world.contracts[0].issuer_bloc, PowerBlocId::ALL);
            w.macro_world.contracts[0].city_idx += 1;
            w.macro_world.contracts[0].kind = other(w.macro_world.contracts[0].kind, [ContractKind::EmpBounty, ContractKind::VaultSalvage]);
            w.macro_world.contracts[0].commodity = other(w.macro_world.contracts[0].commodity, Commodity::ALL);
            w.macro_world.contracts[0].qty += 1;
            w.macro_world.contracts[0].reward_credits += 1;
            w.macro_world.contracts[0].remaining_hours += 1;
            w.macro_world.cities[0].strain += 0.1;
            w.macro_world.cities[0].resting_strain += 0.1;
            w.macro_world.relief.step += 0.001;
            w.macro_world.relief.from += 0.1;
            w.macro_world.relief.at_once += 1;
            w.macro_world.politics.crisis_wars[0] ^= true;
            w.macro_world.politics.crisis_wars[1] ^= true;
            w.macro_world.relief.delivered += 1;
            w.macro_world.relief.loads.pop();
            w.macro_world.relief.loads[0].id += 100;
            w.macro_world.relief.loads[0].captain += 100;
            w.macro_world.relief.loads[0].city_idx += 1;
            w.macro_world.relief.loads[0].goods += 1;
            w.macro_world.relief.loads[0].arrives_at_hour += 1;
            w.macro_world.works.opened += 1;
            w.macro_world.works.finished += 1;
            w.macro_world.works.next_site_at_hour += 1;
            w.macro_world.works.rules.parts_per_site += 1;
            w.macro_world.works.rules.hours_between_sites += 1;
            w.macro_world.works.rules.yard_parts_per_hour += 1;
            w.macro_world.works.rules.make_pay += 1;
            w.macro_world.works.rules.carry_pay += 1;
            w.macro_world.works.rules.at_cost_percent += 1;
            w.macro_world.works.rules.thanks_per_ten_parts += 1;
            w.macro_world.works.sites.pop();
            w.macro_world.works.sites[0].id += 100;
            w.macro_world.works.sites[0].city_idx += 1;
            w.macro_world.works.sites[0].workshop_idx += 1;
            w.macro_world.works.sites[0].needed += 1;
            w.macro_world.works.sites[0].made += 1;
            w.macro_world.works.sites[0].taken += 1;
            w.macro_world.works.sites[0].delivered += 1;
            w.macro_world.works.sites[0].budget += 1;
            w.macro_world.works.loads.pop();
            w.macro_world.works.loads[0].id += 100;
            w.macro_world.works.loads[0].site_id += 1;
            w.macro_world.works.loads[0].parts += 1;
            w.macro_world.works.loads[0].arrives_at_hour += 1;
            w.macro_world.works.loads[0].at_cost ^= true;
        }
    }

    #[test]
    fn every_field_counts() {
        let mut seen = std::collections::HashMap::from([(world().state_hash(), "nothing")]);
        assert_eq!(world().state_hash(), world().state_hash());
        for (what, change) in changes() {
            let mut w = world();
            change(&mut w);
            if let Some(same) = seen.insert(w.state_hash(), what) {
                panic!("`{what}` gives the same hash as `{same}`");
            }
        }
    }

    fn other<T: PartialEq, const N: usize>(than: T, all: [T; N]) -> T {
        all.into_iter().find(|o| *o != than).unwrap()
    }

    #[test]
    fn what_a_free_slot_still_holds_does_not_count() {
        let mut w = world();
        let before = w.state_hash();
        w.squadrons.pos[5] = Vec3::ONE;
        assert_eq!(w.state_hash(), before);
    }

    #[test]
    fn sign_changes_of_one_missile_do_not_cancel_out() {
        let (mut before, mut w) = (world(), world());
        let signs = |w: &mut WorldSim, sign: f32| {
            let flight = &mut w.flights.slots[1].flight;
            (flight.vel, flight.homing.as_mut().unwrap().seen_vel) = (Vec3::new(sign, 1.0, 1.0), Vec3::new(1.0, sign, sign));
        };
        signs(&mut before, 1.0);
        signs(&mut w, -1.0);
        assert_ne!(w.state_hash(), before.state_hash());
    }

    #[test]
    fn no_two_flipped_bits_of_a_missile_give_an_equal_hash() {
        let mut bank = world().flights;
        let mut seen = std::collections::HashSet::from([StateHash::of(&bank)]);
        let start = [bank.slots[1].flight.vel, bank.slots[1].flight.homing.as_ref().unwrap().seen_vel];
        let bits = 6 * 32;
        for a in 0..bits {
            for b in a..bits {
                let mut numbers = [start[0].to_array(), start[1].to_array()].concat();
                for bit in if a == b { vec![a] } else { vec![a, b] } {
                    numbers[bit / 32] =
                        f32::from_bits(numbers[bit / 32].to_bits() ^ 1 << (bit % 32));
                }
                let flight = &mut bank.slots[1].flight;
                (flight.vel, flight.homing.as_mut().unwrap().seen_vel) = (
                    Vec3::from_slice(&numbers[..3]),
                    Vec3::from_slice(&numbers[3..]),
                );
                assert!(
                    seen.insert(StateHash::of(&bank)),
                    "bits {a} and {b} give a hash that was there before"
                );
            }
        }
        assert_eq!(seen.len(), 1 + bits * (bits + 1) / 2);
    }
}
