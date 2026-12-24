//! The whole world as bytes, so that it goes on after a restart as if nothing had happened.
//!
//! A snapshot carries what [`WorldSim::state_hash`] covers, and that hash. Only a world that has the same hash again is
//! accepted. So one check finds damage, a cut-off file, a field that was not stored and a layout that changed.

use crate::abi::MAX_SNAPSHOT_BYTES;
use crate::state_hash::Sound;
use crate::WorldSim;

const MARK: &[u8; 4] = b"NSIM";
/// Raise it when the layout of any stored struct changes. Other versions are refused, not guessed at.
const VERSION: u32 = 11;
const HEAD: usize = 4 + 4 + 8;

/// Why bytes are not a world. It ends up in the server's log.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Refused(pub String);

impl WorldSim {
    /// Refuses a world that could not be loaded again, so that it never takes the place of one that can.
    pub fn to_snapshot(&self) -> Result<Vec<u8>, Refused> {
        self.sound().map_err(Refused)?;
        let bytes = self.encode()?;
        if bytes.len() > MAX_SNAPSHOT_BYTES {
            return Err(Refused(format!("the world takes {} bytes, more than the {MAX_SNAPSHOT_BYTES} that can be loaded", bytes.len())));
        }
        Ok(bytes)
    }

    pub fn from_snapshot(bytes: &[u8]) -> Result<Self, Refused> {
        if bytes.len() > MAX_SNAPSHOT_BYTES {
            return Err(Refused(format!("{} bytes are more than the {MAX_SNAPSHOT_BYTES} allowed", bytes.len())));
        }
        let (world, hash) = Self::decode(bytes)?;
        world.sound().map_err(|why| Refused(format!("impossible world: {why}")))?;
        if world.state_hash() != hash {
            return Err(Refused("damaged: it does not give the world that was saved".into()));
        }
        Ok(world)
    }

    fn encode(&self) -> Result<Vec<u8>, Refused> {
        let head = [&MARK[..], &VERSION.to_le_bytes(), &self.state_hash().to_le_bytes()].concat();
        postcard::to_extend(self, head).map_err(|e| Refused(format!("the world cannot be written: {e}")))
    }

    /// Whatever the bytes give, and the hash it should have.
    fn decode(bytes: &[u8]) -> Result<(Self, u64), Refused> {
        let refuse = |why: String| Err(Refused(why));
        let Some((head, body)) = bytes.split_at_checked(HEAD) else {
            return refuse(format!("cut off after {} bytes", bytes.len()));
        };
        if &head[..4] != MARK {
            return refuse("not a snapshot of the simulation".into());
        }
        let version = u32::from_le_bytes([head[4], head[5], head[6], head[7]]);
        if version != VERSION {
            return refuse(format!("written in version {version}, but this is version {VERSION}"));
        }
        let hash = u64::from_le_bytes([head[8], head[9], head[10], head[11], head[12], head[13], head[14], head[15]]);
        match postcard::take_from_bytes(body) {
            Ok((world, [])) => Ok((world, hash)),
            Ok((_, rest)) => refuse(format!("damaged: {} bytes too many", rest.len())),
            Err(e) => refuse(format!("damaged or cut off: {e}")),
        }
    }
}

/// Stores arrays of any length, which `serde` does only up to 32.
pub(crate) mod array {
    use serde::{Deserialize, Deserializer, Serialize, Serializer, de::Error};

    pub fn serialize<S: Serializer, T: Serialize, const N: usize>(all: &[T; N], to: S) -> Result<S::Ok, S::Error> {
        all.as_slice().serialize(to)
    }

    pub fn deserialize<'d, D: Deserializer<'d>, T: Deserialize<'d>, const N: usize>(from: D) -> Result<[T; N], D::Error> {
        let all = Vec::<T>::deserialize(from)?;
        all.try_into().map_err(|all: Vec<T>| D::Error::custom(format!("{} entries instead of {N}", all.len())))
    }
}

/// The same for rows of such arrays on the heap.
pub(crate) mod grid {
    use serde::{Deserialize, Deserializer, Serialize, Serializer, de::Error};

    pub fn serialize<S: Serializer, T: Serialize, const N: usize, const M: usize>(all: &[[T; N]; M], to: S) -> Result<S::Ok, S::Error> {
        all.as_flattened().serialize(to)
    }

    pub fn deserialize<'d, D: Deserializer<'d>, T: Deserialize<'d> + Copy, const N: usize, const M: usize>(from: D) -> Result<Box<[[T; N]; M]>, D::Error> {
        let all = Vec::<T>::deserialize(from)?;
        let (rows, rest) = all.as_chunks::<N>();
        let rows = if rest.is_empty() { rows.to_vec() } else { vec![] };
        rows.try_into().map_err(|_| D::Error::custom(format!("{} entries instead of {}", all.len(), N * M)))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::abi::{RawCommand, StepInputHeader, ABI_VERSION};
    use crate::fluid::{FluidKind, FluidVessel};
    use crate::politics::{EmpireId, PowerBlocId, SplitMix64};
    use crate::shield::ShieldVolume;
    use crate::ship_graph::ShipSubsystemGraph;
    use crate::state_hash::tests::{changes, world};
    use crate::state_hash::Range;
    use glam::Vec3;

    fn reloaded(w: &WorldSim) -> WorldSim {
        WorldSim::from_snapshot(&w.to_snapshot().unwrap()).unwrap()
    }

    #[test]
    fn every_field_is_stored() {
        for (what, change) in changes() {
            let mut w = world();
            change(&mut w);
            // Some changes make a world that cannot be; what is stored of it must still be right.
            let (back, hash) = WorldSim::decode(&w.encode().unwrap()).unwrap();
            assert_eq!((back.state_hash(), hash), (w.state_hash(), w.state_hash()), "`{what}` is lost");
        }
    }

    /// Each of these has the hash it should have, so only the check of what it says can refuse it.
    #[test]
    fn an_impossible_world_is_neither_saved_nor_loaded() {
        macro_rules! wrong {
            ($w:ident: $($why:literal $change:expr;)*) => { [$((($why), (|$w: &mut WorldSim| { $change; }) as fn(&mut WorldSim))),*] };
        }
        let worlds = wrong! { w:
            "ships: 0: edge 2 leads" w.ships[0].edges[2].b = 999;
            "nodes: 3: hp: NaN" w.ships[0].nodes[3].hp = f32::NAN;
            "257 ships" w.ships = (0..257).map(|i| ShipSubsystemGraph::canonical_cruiser(i, EmpireId::Koldrun)).collect();
            "slots: 0: flight: x: NaN" w.flights.slots[0].flight.x = f64::NAN;
            "slots: 1: flight: homing: seen_x: inf" w.flights.slots[1].flight.homing.as_mut().unwrap().seen_x = f64::INFINITY;
            "slots: 1: flight: homing: origin_x: inf" w.flights.slots[1].flight.homing.as_mut().unwrap().origin_x = f64::INFINITY;
            "homing: clear: -1" w.flights.slots[1].flight.homing.as_mut().unwrap().clear = -1.0;
            "homing: flown: -1" w.flights.slots[1].flight.homing.as_mut().unwrap().flown = -1.0;
            "1025 rounds" w.flights.slots = vec![w.flights.slots[1].clone(); crate::abi::MAX_FLIGHTS + 1];
            "1 are flying, but 2" w.squadrons.active_count += 1;
            "squadrons: 0: " w.squadrons.target_pos[0].z = f32::NAN;
            "integrity: NaN" w.shields.placed[0].volume.integrity = f32::NAN;
            "out of order" w.shields.placed.push(w.shields.placed[0].clone());
            "out of order" w.shields.helpers.push(w.shields.helpers[0].clone());
            "4097 shields" while w.shields.placed.len() <= crate::shield_bank::MAX_SHIELDS { w.shields.add(ShieldVolume::new(1, Vec3::ZERO, 8.0, 250.0)) };
            "4097 helpers" w.shields.helpers = vec![w.shields.helpers[0].clone(); 4097];
            "slosh_vel: " w.fluid_vessels[0].slosh_vel.y = f32::NEG_INFINITY;
            "tick" w.tick = u64::MAX;
            "no cities" w.macro_world.cities.clear();
            "corridor 0 leads" w.macro_world.corridors[0].to_city = 999;
            "convoy 0 is on" w.macro_world.convoys[0].corridor_idx = 999;
            "contract 0 is for" w.macro_world.contracts[0].city_idx = 999;
            "still to be given" w.macro_world.next_id = 1;
            "in a city that is not there" w.macro_world.works.sites[0].city_idx = 999;
            "do not add up" w.macro_world.works.sites[0].taken += 1;
            "do not add up" w.macro_world.works.sites[0].needed = 0;
            "cannot pay" w.macro_world.works.sites[0].budget = 0;
            "strain: NaN" w.macro_world.cities[0].strain = f32::NAN;
            "resting_strain: 1.5" w.macro_world.cities[0].resting_strain = 1.5;
            "step: 0.5" w.macro_world.relief.step = 0.5;
            "from: -1" w.macro_world.relief.from = -1.0;
            "step: 0.11" w.macro_world.relief.step = 0.12;
            "at once are too many" w.macro_world.relief.at_once = 101;
            "on their way to town" w.macro_world.relief.at_once = 1;
            "deliveries of relief" w.macro_world.relief.delivered = u64::MAX;
            "0 towns have the mega-drills" w.macro_world.cities[6].market.owner_bloc = PowerBlocId::KoldrunWorks;
            "2 towns have the mega-drills" w.macro_world.cities[5].market.owner_bloc = PowerBlocId::KoldrunHawk;
            "a war of the drill crisis is over" {
                let politics = &mut w.macro_world.politics;
                politics.crisis_wars[1] = true;
                politics.shift_relation(PowerBlocId::KoldrunGuard, PowerBlocId::IloraFleet, -1000);
                politics.relations[PowerBlocId::KoldrunGuard as usize][PowerBlocId::IloraFleet as usize] = 0;
            };
            "carries nothing or goes nowhere" w.macro_world.relief.loads[0].goods = 0;
            "carries nothing or goes nowhere" w.macro_world.relief.loads[0].goods = 81;
            "carries nothing or goes nowhere" w.macro_world.relief.loads[0].city_idx = 999;
            "has two loads of relief" w.macro_world.relief.loads[0].captain = w.macro_world.relief.loads[1].captain;
            "relief" w.macro_world.relief.loads[0].arrives_at_hour = u64::MAX;
            "share an id" w.macro_world.relief.loads[0].id = w.macro_world.works.sites[0].id;
            "are open" w.macro_world.works.opened = u64::MAX;
            "are open" w.macro_world.works.finished += 1;
            "are open" (w.macro_world.works.opened, w.macro_world.works.finished) = (u64::MAX, u64::MAX - 1);
            "no building site may open" w.macro_world.works.next_site_at_hour = u64::MAX;
            "where something else is" w.macro_world.works.sites[0].workshop_idx = w.macro_world.works.sites[0].city_idx;
            "do not add up" {
                let works = &mut w.macro_world.works;
                works.loads.clear();
                let all = works.sites[0].needed;
                (works.sites[0].made, works.sites[0].taken, works.sites[0].delivered) = (all, all, all);
            };
            "not on time" w.macro_world.hour += 1000;
            "goes to no building site" w.macro_world.works.loads[0].arrives_at_hour = u64::MAX;
            "at_cost_percent = 101" w.macro_world.works.rules.at_cost_percent = 101;
            "share an id" w.macro_world.works.loads[0].id = w.macro_world.works.sites[0].id;
            "share an id" w.macro_world.contracts[0].id = w.macro_world.convoys[0].id;
            "war_attrition_rate: NaN" w.macro_world.war_attrition_rate = f64::NAN;
            "max_strain: 7 is not" w.macro_world.politics.max_strain = 7.0;
            "the crisis begins" w.macro_world.politics.max_strain = 0.3;
            "slosh_offset: 340" w.fluid_vessels[0].slosh_offset.x = f32::MAX;
        };
        for (why, change) in worlds {
            let mut w = world();
            change(&mut w);
            let Err(Refused(said)) = w.to_snapshot() else { panic!("saved: {why}") };
            assert!(said.contains(why), "{said}");
            let Err(Refused(said)) = WorldSim::from_snapshot(&w.encode().unwrap()) else { panic!("loaded: {why}") };
            assert!(said.contains("impossible world") && said.contains(why), "{said}");
        }
    }

    /// A copy of the world in which `new` says what each fractional number is, by its place in the list.
    fn altered(good: &[u8], mut new: impl FnMut(usize, f64, &Range) -> f64) -> (WorldSim, usize) {
        let (mut w, mut n) = (WorldSim::decode(good).unwrap().0, 0);
        w.numbers(&mut |old, range| {
            n += 1;
            new(n - 1, old, range)
        });
        (w, n)
    }

    /// Two hundred ticks of battle later it can still be saved.
    fn goes_on(mut w: WorldSim, what: &str) {
        for tick in w.tick + 1..=w.tick + 200 {
            step(&mut w, tick);
            assert_eq!(w.sound(), Ok(()), "{what}, tick {tick}");
        }
    }

    #[test]
    fn no_number_can_grow_out_of_its_range() {
        let good = world().encode().unwrap();
        let count = altered(&good, |_, old, _| old).1;
        assert!(count > 200, "only {count} numbers");
        for i in 0..count {
            for much in [f32::MAX, f32::MIN] {
                let (w, _) = altered(&good, |n, old, _| if n == i { f64::from(much) } else { old });
                let bytes = w.encode().unwrap();
                let Err(Refused(said)) = WorldSim::from_snapshot(&bytes) else { panic!("number {i} may be {much}") };
                assert!(said.contains("is not between"), "{said}");
            }
            for end in [Range::start, Range::end] {
                let (w, _) = altered(&good, |n, old, range| if n == i { *end(range) } else { old });
                match w.sound() {
                    Ok(()) => goes_on(w, &format!("number {i} at an end of its range")),
                    Err(why) => assert!(why.contains("the crisis begins"), "{why}"),
                }
            }
        }
    }

    #[test]
    fn many_numbers_at_an_end_of_their_range_go_on_too() {
        let good = world().encode().unwrap();
        let mut random = SplitMix64::new(3);
        let mut tried = 0;
        for round in 0..400 {
            let (w, _) = altered(&good, |_, old, range| match random.next_u64() % 4 {
                0 => *range.start(),
                1 => *range.end(),
                _ => old,
            });
            if w.sound().is_ok() {
                goes_on(w, &format!("round {round}"));
                tried += 1;
            }
        }
        assert!(tried > 100, "only {tried} worlds could be");
    }

    /// Hits, squadrons, trade and time, a little different every tick.
    fn step(w: &mut WorldSim, tick: u64) -> (u64, Vec<[u8; 32]>) {
        let n = tick as u32;
        let mut commands = vec![RawCommand::target(5, [300, 120, 40 - n as i32], Vec3::ZERO), RawCommand::target_motion(5, Vec3::Z * -20.0)];
        commands.extend(crate::flights::tests::all_looks(w));
        if tick % 5 == 0 {
            commands.push(RawCommand::ship_localized_hit(n, (n / 5) % 3, (n % 9) as f32, 2.0, 3.0, 2.5, 40.0));
        }
        if tick % 40 == 0 {
            commands.push(RawCommand::step_macro_hours(n, 1));
            commands.push(RawCommand::launch_strike_wing(n, 1, 0, 4, 1, 900.0, 20.0, 5.0));
        }
        if tick % 3 == 0 {
            commands.extend([RawCommand::launch_missile(n, 0, [0, 90, 0], 1, 20, 0), RawCommand::launch_at(5, Vec3::ZERO, Vec3::new(0.3, 1.0, 0.1 * (n % 7) as f32))]);
        }
        w.pose_history.record_pose(tick, 1, Vec3::splat(n as f32), Vec3::X, 9.0);
        let header = StepInputHeader { abi_version: ABI_VERSION, _pad0: 0, tick, dt_seconds: 0.05, command_count: commands.len() as u32, flags: 0, _reserved: 0 };
        let hash = w.step_with_commands(header, &commands).state_hash;
        (hash, w.last_events().iter().map(|e| e.to_le_bytes()).collect())
    }

    #[test]
    fn a_battle_goes_on_as_if_it_had_never_been_stored() {
        let mut one = world();
        for i in 2..4 {
            one.ships.push(ShipSubsystemGraph::canonical_cruiser(i, EmpireId::Solaric));
            one.shields.add(ShieldVolume::new(i, Vec3::ZERO, 8.0, 250.0));
            one.fluid_vessels.push(FluidVessel::new(i, FluidKind::CryoCoolant, 6.0, 0.5));
        }
        let mut twin = reloaded(&one);
        for tick in 2..=800 {
            one.shields.placed[0].volume.integrity -= 0.7;
            twin.shields.placed[0].volume.integrity -= 0.7;
            assert_eq!(step(&mut one, tick), step(&mut twin, tick), "tick {tick}");
            if tick <= 200 {
                twin = reloaded(&twin);
            }
        }
        assert_eq!(one.tick, 800);
        assert!(one.flights.missiles() > 10 && one.flights.slots.iter().any(|s| s.generation > 1), "{} missiles in {} slots", one.flights.missiles(), one.flights.slots.len());
        assert!(one.squadrons.active_count > 0 && one.ships.iter().any(|s| s.nodes.iter().any(|n| n.hp < n.max_hp)));
    }

    /// An overflowing stack would end the whole server, and nothing can catch it. Java threads have 1 MB.
    #[test]
    fn a_small_stack_is_enough() {
        let bytes = world().to_snapshot().unwrap();
        let read = std::thread::Builder::new().stack_size(512 << 10).spawn(move || WorldSim::from_snapshot(&bytes).unwrap().to_snapshot().unwrap().len());
        assert!(read.unwrap().join().unwrap() > HEAD);
    }

    #[test]
    fn bytes_that_are_no_snapshot_are_refused_with_a_reason() {
        let good = world().to_snapshot().unwrap();
        let longer = [&good[..], &[0]].concat();
        let version = [&good[..4], &99u32.to_le_bytes(), &good[8..]].concat();
        for (bytes, why) in [(&[][..], "cut off"), (&good[..3], "cut off"), (&b"<html>not a world at all</html>"[..], "not a snapshot"), (&longer[..], "too many"), (&version[..], "version 99"), (&vec![0; MAX_SNAPSHOT_BYTES + 1][..], "more than")] {
            let Err(Refused(said)) = WorldSim::from_snapshot(bytes) else { panic!("accepted: {why}") };
            assert!(said.contains(why), "{said}");
        }
    }

    /// Written by the code of that time. It has a tick, ships and shields, but no rounds in the air.
    #[test]
    fn saves_of_older_versions_are_refused_by_their_version() {
        // 3 is from before the guns. 4 holds three projectors, from before a shield said what makes it, 5 a shield that is still a ball, 8 is from the first missiles, 9 holds an oval round a ship, and 10 sheets of light that move.
        for (version, old) in [(3, &include_bytes!("../tests/saves/version-3.nsim")[..]), (4, include_bytes!("../tests/saves/version-4.nsim")), (5, include_bytes!("../tests/saves/version-5.nsim")), (8, include_bytes!("../tests/saves/version-8.nsim")), (9, include_bytes!("../tests/saves/version-9.nsim")), (10, include_bytes!("../tests/saves/version-10.nsim"))] {
            let Err(Refused(said)) = WorldSim::from_snapshot(old) else { panic!("version {version} was read") };
            assert_eq!(said, format!("written in version {version}, but this is version {VERSION}"));
        }
    }

    /// If only the size changes here, the layout of something stored has changed: raise the version, and keep a save of the old one.
    #[test]
    fn a_layout_belongs_to_one_version() {
        let size = |w: &WorldSim| w.encode().unwrap().len();
        let (empty, mut one) = (WorldSim::new(), WorldSim::new());
        one.shields.add(ShieldVolume::new(1, Vec3::ZERO, 8.0, 250.0));
        assert_eq!((VERSION, size(&world()), size(&one) - size(&empty)), (11, 41128, 79));
    }

    #[test]
    fn damage_anywhere_is_refused_or_changes_nothing() {
        damage(1, 600);
    }

    #[test]
    #[ignore = "tens of thousands of damaged worlds; run by the soak gate"]
    fn soak_damage_anywhere_is_refused_or_changes_nothing() {
        damage(2, 40_000);
    }

    /// Flips bits, overwrites or cuts out bytes at random places. Never a panic, and never another world.
    fn damage(seed: u64, times: usize) {
        let w = world();
        let good = w.to_snapshot().unwrap();
        let mut random = SplitMix64::new(seed);
        let mut below = |n: usize| (random.next_u64() % n as u64) as usize;
        let mut refused = 0;
        for round in 0..times {
            let mut bad = good.clone();
            // Half of it hits the first bytes, where the lists of the battle are; most of the rest is pose history.
            let at = below(if round % 2 == 0 { 700.min(good.len()) } else { good.len() });
            match round % 4 {
                0 | 1 => bad[at] ^= 1 << below(8),
                2 => bad[at..].iter_mut().take(1 + below(8)).for_each(|b| *b = below(256) as u8),
                _ => drop(bad.drain(at..(at + 1 + below(40)).min(good.len()))),
            }
            match WorldSim::from_snapshot(&bad) {
                Err(_) => refused += 1,
                // What a free slot still holds is stored but means nothing.
                Ok(back) => assert_eq!(back.state_hash(), w.state_hash(), "round {round}, byte {at}"),
            }
        }
        assert!(refused > times / 3, "{refused} of {times}");
        for end in (0..good.len()).step_by(1 + 40 * good.len() / times) {
            assert!(WorldSim::from_snapshot(&good[..end]).is_err(), "cut off after {end}");
        }
    }
}
