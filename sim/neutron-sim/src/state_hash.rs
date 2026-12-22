//! One hash over everything that decides how the world goes on. Two runs with the same input must agree on it after
//! every step (D-008).
//!
//! Every struct lists its fields through [`hashed!`], which takes it apart without `..`: a new field does not compile
//! until someone puts it in the hash or, with a reason, under `leaves out`.
//!
//! The same lists say whether a world is sound: every number in it is finite, and what one struct says about another
//! holds. Only a sound world is saved or loaded.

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

pub(crate) trait Hashed {
    fn add_to(&self, hash: &mut StateHash);

    /// What is wrong in here, with the way to it; an error if this cannot be part of a world that goes on.
    fn sound(&self) -> Result<(), String>;
}

/// `sound` of a part, with its name in front of what is wrong.
pub(crate) fn sound_in(name: impl std::fmt::Display, part: &impl Hashed) -> Result<(), String> {
    part.sound().map_err(|why| format!("{name}: {why}"))
}

/// `Ok` if this holds, otherwise the reason.
pub(crate) fn must(holds: bool, why: impl FnOnce() -> String) -> Result<(), String> {
    if holds { Ok(()) } else { Err(why()) }
}

/// Hashes a struct field by field and checks each field. `leaves out` names the fields that do not count, `if` a
/// function that checks how the fields fit together.
macro_rules! hashed {
    ($name:ty { $($field:ident),* $(,)? } $(leaves out { $($out:ident),* $(,)? })? $(if $fits:path)?) => {
        impl $crate::state_hash::Hashed for $name {
            #[inline]
            fn add_to(&self, hash: &mut $crate::state_hash::StateHash) {
                let Self { $($field,)* $($($out: _,)*)? } = self;
                $($crate::state_hash::Hashed::add_to($field, hash);)*
            }

            fn sound(&self) -> Result<(), String> {
                let Self { $($field,)* $($($out: _,)*)? } = self;
                $($crate::state_hash::sound_in(stringify!($field), $field)?;)*
                $($fits(self)?;)?
                Ok(())
            }
        }
    };
}

/// Hashes enums without fields and plain numbers of up to 32 bits by their value.
macro_rules! hashed_as_number {
    ($($name:ty),* $(,)?) => {
        $(impl $crate::state_hash::Hashed for $name {
            #[inline]
            fn add_to(&self, hash: &mut $crate::state_hash::StateHash) {
                hash.half(*self as u32);
            }

            /// Reading it has already refused values that are not of this type.
            fn sound(&self) -> Result<(), String> {
                Ok(())
            }
        })*
    };
}

pub(crate) use {hashed, hashed_as_number};

hashed_as_number!(bool, u8, u32, u16, i16);

impl Hashed for u64 {
    #[inline]
    fn add_to(&self, hash: &mut StateHash) {
        hash.word(*self);
    }

    fn sound(&self) -> Result<(), String> {
        Ok(())
    }
}

impl Hashed for usize {
    #[inline]
    fn add_to(&self, hash: &mut StateHash) {
        hash.word(*self as u64);
    }

    fn sound(&self) -> Result<(), String> {
        Ok(())
    }
}

impl<T: Hashed + ?Sized> Hashed for &T {
    #[inline]
    fn add_to(&self, hash: &mut StateHash) {
        (**self).add_to(hash);
    }

    fn sound(&self) -> Result<(), String> {
        (**self).sound()
    }
}

impl<A: Hashed, B: Hashed> Hashed for (A, B) {
    #[inline]
    fn add_to(&self, hash: &mut StateHash) {
        self.0.add_to(hash);
        self.1.add_to(hash);
    }

    fn sound(&self) -> Result<(), String> {
        self.0.sound()?;
        self.1.sound()
    }
}

impl Hashed for f32 {
    #[inline]
    fn add_to(&self, hash: &mut StateHash) {
        hash.half(self.to_bits());
    }

    fn sound(&self) -> Result<(), String> {
        must(self.is_finite(), || format!("{self} is not a finite number"))
    }
}

impl Hashed for f64 {
    #[inline]
    fn add_to(&self, hash: &mut StateHash) {
        hash.word(self.to_bits());
    }

    fn sound(&self) -> Result<(), String> {
        must(self.is_finite(), || format!("{self} is not a finite number"))
    }
}

impl Hashed for Vec3 {
    #[inline]
    fn add_to(&self, hash: &mut StateHash) {
        [self.x, self.y, self.z].add_to(hash);
    }

    fn sound(&self) -> Result<(), String> {
        must(self.is_finite(), || format!("{self} is not finite"))
    }
}

impl Hashed for String {
    fn add_to(&self, hash: &mut StateHash) {
        self.as_bytes().add_to(hash);
    }

    fn sound(&self) -> Result<(), String> {
        Ok(())
    }
}

impl<T: Hashed> Hashed for [T] {
    #[inline]
    fn add_to(&self, hash: &mut StateHash) {
        hash.word(self.len() as u64);
        self.iter().for_each(|v| v.add_to(hash));
    }

    fn sound(&self) -> Result<(), String> {
        self.iter().enumerate().try_for_each(|(i, v)| sound_in(i, v))
    }
}

impl<T: Hashed> Hashed for Box<T> {
    #[inline]
    fn add_to(&self, hash: &mut StateHash) {
        (**self).add_to(hash);
    }

    fn sound(&self) -> Result<(), String> {
        (**self).sound()
    }
}

impl<T: Hashed> Hashed for Vec<T> {
    #[inline]
    fn add_to(&self, hash: &mut StateHash) {
        self.as_slice().add_to(hash);
    }

    fn sound(&self) -> Result<(), String> {
        self.as_slice().sound()
    }
}

impl<T: Hashed, const N: usize> Hashed for [T; N] {
    #[inline]
    fn add_to(&self, hash: &mut StateHash) {
        self.iter().for_each(|v| v.add_to(hash));
    }

    fn sound(&self) -> Result<(), String> {
        self.as_slice().sound()
    }
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;
    use crate::carrier::{SquadronPhase, StrikeCraftKind};
    use crate::economy::Commodity;
    use crate::fluid::{FluidKind, FluidVessel};
    use crate::missile::{GuidancePhase, MissileKind, MissileSpawn};
    use crate::politics::{EmpireId, PowerBlocId};
    use crate::shield::{ShieldFieldType, ShieldState, ShieldVolume};
    use crate::ship_graph::{LinkKind, ShipSubsystemGraph, SubsystemKind};
    use crate::world_graph::{ContractKind, SettlementTier};
    use crate::WorldSim;

    pub(crate) fn missile() -> MissileSpawn {
        MissileSpawn {
            pos: Vec3::ONE,
            vel: Vec3::ONE,
            target_pos: Vec3::ONE,
            target_vel: Vec3::ONE,
            kind: MissileKind::EnergyPlasma,
            max_speed: 70.0,
            max_lateral_accel: 110.0,
            fuel_seconds: 12.0,
            boost_seconds: 0.25,
        }
    }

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
        w.shields.push(ShieldVolume::new(1, Vec3::ZERO, 8.0, 250.0));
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
        w.missiles.spawn(missile());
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
            w.shields.clear();
            w.shields[0].sub_level_id += 1;
            w.shields[0].local_center.y = 1.0;
            w.shields[0].radius += 1.0;
            w.shields[0].field_type = other(w.shields[0].field_type, [ShieldFieldType::BalancedHex, ShieldFieldType::FaradayWard]);
            w.shields[0].integrity -= 1.0;
            w.shields[0].max_integrity += 1.0;
            w.shields[0].recharge_per_sec += 1.0;
            w.shields[0].overload_timer += 1.0;
            w.shields[0].overload_cooldown += 1.0;
            w.shields[0].state = other(w.shields[0].state, [ShieldState::Offline, ShieldState::Active]);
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
            w.missiles.active[0] = false;
            w.missiles.generations[0] += 1;
            w.missiles.kinds[0] = MissileKind::EmpDisruptor;
            w.missiles.phases[0] = other(w.missiles.phases[0], [GuidancePhase::EjectBoost, GuidancePhase::TerminalPn]);
            w.missiles.pos[0].x += 1.0;
            w.missiles.vel[0].x += 1.0;
            w.missiles.target_pos[0].x += 1.0;
            w.missiles.target_vel[0].x += 1.0;
            w.missiles.max_speed[0] += 1.0;
            w.missiles.max_lateral_accel[0] += 1.0;
            w.missiles.fuel_remaining[0] += 1.0;
            w.missiles.age[0] += 1.0;
            w.missiles.boost_duration[0] += 1.0;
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
    fn the_order_of_free_missile_slots_counts() {
        let freed = |order: [usize; 2]| {
            let mut w = world();
            let slots = [w.missiles.spawn(missile()), w.missiles.spawn(missile())];
            for i in order {
                assert!(w.missiles.despawn(slots[i]));
            }
            w.state_hash()
        };
        assert_eq!(freed([0, 1]), freed([0, 1]));
        assert_ne!(freed([0, 1]), freed([1, 0]));
    }

    #[test]
    fn what_a_free_slot_still_holds_does_not_count() {
        let mut w = world();
        let gone = w.missiles.spawn(missile());
        w.missiles.despawn(gone);
        let before = w.state_hash();
        w.missiles.pos[1] = Vec3::ZERO;
        w.squadrons.pos[5] = Vec3::ONE;
        assert_eq!(w.state_hash(), before);
    }

    #[test]
    fn sign_changes_of_one_missile_do_not_cancel_out() {
        let (before, mut w) = (world(), world());
        w.missiles.pos[0] = Vec3::new(1.0, -1.0, -1.0);
        w.missiles.vel[0] = Vec3::new(-1.0, 1.0, 1.0);
        assert_ne!(w.state_hash(), before.state_hash());
    }

    #[test]
    fn no_two_flipped_bits_of_a_missile_give_an_equal_hash() {
        let mut bank = world().missiles;
        let mut seen = std::collections::HashSet::from([StateHash::of(&bank)]);
        let start = [bank.pos[0], bank.vel[0]];
        let bits = 6 * 32;
        for a in 0..bits {
            for b in a..bits {
                let mut numbers = [start[0].to_array(), start[1].to_array()].concat();
                for bit in if a == b { vec![a] } else { vec![a, b] } {
                    numbers[bit / 32] =
                        f32::from_bits(numbers[bit / 32].to_bits() ^ 1 << (bit % 32));
                }
                (bank.pos[0], bank.vel[0]) = (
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
