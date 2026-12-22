//! The whole world as bytes, so that it goes on after a restart as if nothing had happened.
//!
//! A snapshot carries what [`WorldSim::state_hash`] covers, and that hash. Only a world that has the same hash again is
//! accepted. So one check finds damage, a cut-off file, a field that was not stored and a layout that changed.

use crate::abi::MAX_SNAPSHOT_BYTES;
use crate::WorldSim;

const MARK: &[u8; 4] = b"NSIM";
/// Raise it when the layout of any stored struct changes. Other versions are refused, not guessed at.
const VERSION: u32 = 1;
const HEAD: usize = 4 + 4 + 8;

/// Why bytes are not a world. It ends up in the server's log.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Refused(pub String);

impl WorldSim {
    /// Fails only if the world has grown too large to be loaded again.
    pub fn to_snapshot(&self) -> Result<Vec<u8>, Refused> {
        let head = [&MARK[..], &VERSION.to_le_bytes(), &self.state_hash().to_le_bytes()].concat();
        let bytes = postcard::to_extend(self, head).map_err(|e| Refused(format!("the world cannot be written: {e}")))?;
        if bytes.len() > MAX_SNAPSHOT_BYTES {
            return Err(Refused(format!("the world takes {} bytes, more than the {MAX_SNAPSHOT_BYTES} that can be loaded", bytes.len())));
        }
        Ok(bytes)
    }

    pub fn from_snapshot(bytes: &[u8]) -> Result<Self, Refused> {
        let refuse = |why: String| Err(Refused(why));
        if bytes.len() > MAX_SNAPSHOT_BYTES {
            return refuse(format!("{} bytes are more than the {MAX_SNAPSHOT_BYTES} allowed", bytes.len()));
        }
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
        let (world, rest) = match postcard::take_from_bytes::<Self>(body) {
            Ok(read) => read,
            Err(e) => return refuse(format!("damaged or cut off: {e}")),
        };
        if !rest.is_empty() || !world.missiles.is_whole() || world.state_hash() != hash {
            return refuse("damaged: it does not give the world that was saved".into());
        }
        world.macro_world.validate().map_err(Refused)?;
        Ok(world)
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
    use crate::missile::MissileSpawn;
    use crate::politics::EmpireId;
    use crate::shield::ShieldVolume;
    use crate::ship_graph::ShipSubsystemGraph;
    use crate::state_hash::tests::{changes, missile, world};
    use glam::Vec3;

    fn reloaded(w: &WorldSim) -> WorldSim {
        WorldSim::from_snapshot(&w.to_snapshot().unwrap()).unwrap()
    }

    #[test]
    fn every_field_is_stored() {
        for (what, change) in changes() {
            let mut w = world();
            change(&mut w);
            let bytes = w.to_snapshot().unwrap();
            match WorldSim::from_snapshot(&bytes) {
                Ok(back) => assert_eq!(back.state_hash(), w.state_hash(), "`{what}` is lost"),
                // Some changes make a world that cannot be. It must be refused for that, not for a field that was lost.
                Err(Refused(why)) => assert!(!why.contains("damaged"), "`{what}`: {why}"),
            }
        }
    }

    /// Hits, squadrons, trade and time, a little different every tick.
    fn step(w: &mut WorldSim, tick: u64) -> (u64, Vec<[u8; 32]>) {
        let n = tick as u32;
        let mut commands = vec![];
        if tick % 5 == 0 {
            commands.push(RawCommand::ship_localized_hit(n, (n / 5) % 3, (n % 9) as f32, 2.0, 3.0, 2.5, 40.0));
        }
        if tick % 40 == 0 {
            commands.push(RawCommand::step_macro_hours(n, 1));
            commands.push(RawCommand::launch_strike_wing(n, 1, 0, 4, 1, 900.0, 20.0, 5.0));
        }
        if tick % 3 == 0 {
            w.missiles.spawn(MissileSpawn { target_pos: Vec3::splat(9e3), fuel_seconds: 3.0, ..missile() });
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
            one.shields.push(ShieldVolume::new(i, Vec3::ZERO, 8.0, 250.0));
            one.fluid_vessels.push(FluidVessel::new(i, FluidKind::CryoCoolant, 6.0, 0.5));
        }
        let mut twin = reloaded(&one);
        for tick in 2..=800 {
            one.shields[0].integrity -= 0.7;
            twin.shields[0].integrity -= 0.7;
            assert_eq!(step(&mut one, tick), step(&mut twin, tick), "tick {tick}");
            if tick <= 200 {
                twin = reloaded(&twin);
            }
        }
        assert_eq!(one.tick, 800);
        assert!(one.missiles.active_count() > 10 && one.missiles.active_count() < one.missiles.active.len(), "{} missiles in {} slots", one.missiles.active_count(), one.missiles.active.len());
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
    fn damaged_bytes_are_refused_or_change_nothing_that_counts() {
        let w = world();
        let good = w.to_snapshot().unwrap();
        for end in (0..good.len()).step_by(211).chain(good.len() - 5..good.len()) {
            assert!(WorldSim::from_snapshot(&good[..end]).is_err(), "cut off after {end}");
        }
        let mut refused = 0;
        // Every byte at the start, where the lists of the battle are, and some of the long rest.
        for at in (0..500).chain((500..good.len()).step_by(83)) {
            let mut bad = good.clone();
            bad[at] ^= 1 << (at % 8);
            match WorldSim::from_snapshot(&bad) {
                Err(_) => refused += 1,
                // What a free slot still holds is stored but means nothing.
                Ok(back) => assert_eq!(back.state_hash(), w.state_hash(), "byte {at}"),
            }
        }
        assert!(refused > 100, "{refused}");
        let longer = [&good[..], &[0]].concat();
        for (bytes, why) in [(&good[..3], "cut off"), (&b"<html>not a world at all</html>"[..], "not a snapshot"), (&longer[..], "damaged"), (&[&good[..4], &9u32.to_le_bytes(), &good[8..]].concat()[..], "version 9")] {
            let Err(Refused(said)) = WorldSim::from_snapshot(bytes) else { panic!("accepted: {why}") };
            assert!(said.contains(why), "{said}");
        }
    }
}
