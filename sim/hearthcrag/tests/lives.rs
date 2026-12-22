//! Who lives, who is dead, and under which name: through parking, saving, splitting and crashes.

use std::collections::{BTreeMap, BTreeSet};

use glam::{DQuat, DVec3};
use hearthcrag::body::{Body, Engine, Env, Load, Push};
use hearthcrag::hull::{Block, Hull};
use hearthcrag::record::{Record, Stale, Unsettled};
use hearthcrag::scenery::{self, PLATE, empty_sky, palette, solid_box};
use hearthcrag::world::{FAR, World};

const SPACE: Env = Env {
    gravity: 0.0,
    air_density: 0.0,
    friction: 0.5,
    crushing: false,
};

fn ship(size: [i32; 3], pos: DVec3) -> Box<Body> {
    let hull = Hull::build(&solid_box(size), palette()).unwrap();
    let mut body = Body::new(hull, DVec3::ZERO, DQuat::IDENTITY);
    body.pos = pos;
    Box::new(body)
}

fn stored(b: &Body) -> Box<Body> {
    let record = b.record(0).unwrap();
    let hull = Hull::build_in(record.room, &b.hull().block_list(), palette()).unwrap();
    record.restore(hull, b.loads()).unwrap()
}

/// A ship that lost its last block is gone at once, so nobody can park or save it.
#[test]
fn the_dead_cannot_be_parked() {
    let mut world = scenery::world(empty_sky(), SPACE, 1);
    let h = world.insert(1, ship([1; 3], DVec3::ZERO)).unwrap();
    world.hit(h, &[[i32::MAX; 3], [0; 3], [0; 3], [i32::MIN; 3]]);
    world.park(h);
    assert!(world.parked(1).is_none() && world.get(h).is_none());
}

/// Whatever comes off a ship at the edge of the world can be stored and brought back.
#[test]
fn parts_at_the_edge_can_be_stored() {
    let mut world = scenery::world(empty_sky(), SPACE, 1);
    let mut blocks = solid_box([24, 4, 4]);
    for (id, at, first) in [
        (1, FAR - 13.0, 0),
        (2, -FAR + 13.0, 0),
        (3, 0.0, i32::MAX - 56),
    ] {
        for b in &mut blocks {
            b.at[0] = b.at[0] % 1000 + first;
        }
        let hull = Hull::build(&blocks, palette()).unwrap();
        let mut body = Body::new(hull, DVec3::ZERO, DQuat::IDENTITY);
        body.pos = DVec3::new(at, 40.0 * id as f64, 0.0);
        let h = world.insert(id, Box::new(body)).unwrap();
        let cut: Vec<_> = (0..16).map(|i| [first + 12, i % 4, i / 4]).collect();
        world.hit(h, &cut);
        for b in &mut blocks {
            b.at[0] -= first;
        }
    }
    world.step().unwrap();
    assert_eq!(world.bodies().count(), 6);
    let mut again = World::new(empty_sky(), SPACE, 1);
    for (_, b) in world.bodies() {
        again.insert(b.id(), stored(b)).unwrap();
    }
}

/// Calls for a ship that has ended do nothing, so a host may go on with the rest of its list.
#[test]
fn calls_for_the_dead_are_harmless() {
    let mut world = scenery::world(empty_sky(), SPACE, 1);
    let h = world.insert(1, ship([2, 1, 1], DVec3::ZERO)).unwrap();
    let k = world.insert(2, ship([9; 3], DVec3::Y * 40.0)).unwrap();
    let broken = world.hit(h, &[[0; 3]]);
    // One block is left of it, which is not enough.
    assert!(broken.gone && broken.removed.len() == 1 && broken.debris.len() == 1);
    let hash = world.state_hash();
    assert!(world.get_mut(h).is_none() && world.remove(h).is_none());
    assert!(world.hit(h, &[[1, 0, 0]]).removed.is_empty());
    assert!(world.break_blocks(h, &[[1, 0, 0]]).is_none());
    assert!(world.edit(h, &[]).is_none() && world.park(h).is_none());
    assert_eq!(world.state_hash(), hash);
    world.step().unwrap();
    assert!(world.get(k).is_some());
}

/// Without ids a ship cannot part. It waits, in one piece for all purposes, also on disk.
#[test]
fn a_split_waits_for_ids() {
    let mut world = World::new(empty_sky(), SPACE, 1);
    let h = world.insert(5, ship([17, 4, 4], DVec3::ZERO)).unwrap();
    let cut: Vec<_> = (0..16).map(|i| [8, i % 4, i / 4]).collect();
    assert!(world.break_blocks(h, &cut).unwrap().severed.is_empty());
    world.step().unwrap();
    let body = stored(world.get(h).unwrap());
    let mut again = World::new(empty_sky(), SPACE, 1);
    again.insert(5, body).unwrap();
    for w in [&mut world, &mut again] {
        assert_eq!(w.bodies().count(), 1);
        assert!(!w.grant(0..9), "holds the id of a ship");
        assert!(w.grant(100..102) && w.grant(200..300));
        assert!(!w.grant(150..160), "below the last one");
        assert!(w.insert(201, ship([1; 3], DVec3::Y * 99.0)).is_err());
        w.step().unwrap();
        let ids: Vec<u64> = w.bodies().map(|(_, b)| b.id()).collect();
        assert_eq!((ids, w.ids_left()), (vec![5, 100], 101));
    }
    let bytes = |w: &World| -> Vec<_> {
        w.bodies()
            .map(|(_, b)| b.record(0).unwrap().to_bytes())
            .collect()
    };
    assert_eq!(bytes(&world), bytes(&again));
}

/// A list of loads that is not the ship's own is refused.
#[test]
fn loads_come_back_whole_or_not_at_all() {
    let mut b = ship([4; 3], DVec3::ZERO);
    let load = |key, kg| Load {
        key,
        at: DVec3::splat(2.0),
        on: [1; 3],
        kg,
        own: [0.0; 6],
    };
    let all = [load(1, 1e9), load(2, 5.0)];
    assert!(all.iter().all(|&l| b.set_load(l)));
    let record = b.record(0).unwrap();
    let back = |loads: &[Load]| record.restore(b.hull().clone(), loads).map(|b| b.mass());
    let anyway = |loads: &[Load]| {
        record
            .restore_anyway(b.hull().clone(), loads)
            .map(|b| b.mass())
    };
    assert_eq!(back(&all), Ok(b.mass()));
    assert_eq!(back(&[all[1], all[0]]), Ok(b.mass()), "in any order");
    assert_eq!(back(&all[..1]), Err(Stale::Loads));
    for wrong in [load(1, 2.0), load(1, 0.0), load(3, 0.0), load(3, f64::NAN)] {
        let list = [all[0], all[1], wrong];
        assert_eq!(back(&list), Err(Stale::Load(wrong.key)), "{wrong:?}");
        assert_eq!(anyway(&list), Err(Stale::Load(wrong.key)), "{wrong:?}");
    }
}

/// What a host has on disk about one ship.
#[derive(Clone)]
struct Stored {
    record: [u8; hearthcrag::record::RECORD_BYTES],
    blocks: Vec<Block>,
    loads: Vec<Load>,
    engines: Vec<Engine>,
    parked: bool,
}

/// A save: all ships of one moment, and who had died by then.
#[derive(Clone, Default)]
struct Save {
    ships: BTreeMap<u64, Stored>,
    dead: BTreeSet<u64>,
}

/// The host: a counter that is stored before ids are given away, and saves.
struct Host {
    /// The end of what was given away, as it is on disk. It never goes back.
    counter: u64,
    save: Save,
    dead: BTreeSet<u64>,
    /// Every id that ever named a ship, in worlds long gone too.
    named: BTreeSet<u64>,
}

impl Host {
    fn block(&mut self, size: u64) -> std::ops::Range<u64> {
        self.counter += size;
        self.counter - size..self.counter
    }

    fn save(&mut self, world: &World, parked: &BTreeSet<u64>) {
        let live = world.bodies().map(|(_, b)| (b, false));
        let away = parked.iter().map(|&id| (world.parked(id).unwrap(), true));
        let ships = live.chain(away).map(|(b, parked)| {
            let stored = Stored {
                record: b.record(world.tick()).unwrap().to_bytes(),
                blocks: b.hull().block_list(),
                loads: b.loads().to_vec(),
                engines: b.engines.clone(),
                parked,
            };
            (b.id(), stored)
        });
        self.save = Save {
            ships: ships.collect(),
            dead: self.dead.clone(),
        };
    }

    /// A new world from the last save, whatever happened since.
    fn load(&mut self, env: Env) -> (World, BTreeSet<u64>) {
        let mut world = World::new(empty_sky(), env, 1);
        assert!(world.grant(self.block(5)));
        let mut parked = BTreeSet::new();
        for (&id, s) in &self.save.ships {
            let record = Record::from_bytes(&s.record).unwrap();
            let hull = Hull::build_in(record.room, &s.blocks, palette()).unwrap();
            let mut body = record.restore(hull, &s.loads).unwrap();
            body.engines = s.engines.clone();
            let h = world.insert(id, body).unwrap();
            assert_eq!(
                world
                    .get(h)
                    .unwrap()
                    .record(record.tick)
                    .unwrap()
                    .to_bytes(),
                s.record
            );
            if s.parked {
                assert_eq!(world.park(h), Some(id));
                parked.insert(id);
            }
        }
        self.dead = self.save.dead.clone();
        (world, parked)
    }

    fn name(&mut self, id: u64) {
        assert!(self.named.insert(id), "{id} was given twice");
    }
}

/// An attitude as a host may have it: rounded, so not quite of length one.
fn rounded(roll: &mut impl FnMut(u64) -> u64) -> DQuat {
    let mut part = || roll(2001) as f64 / 1000.0 - 1.0;
    let rot = match (part(), part(), part(), part()) {
        (x, y, z, w) if x * x + y * y + z * z + w * w > 0.01 => DQuat::from_xyzw(x, y, z, w),
        _ => DQuat::IDENTITY,
    };
    rot.normalize() * (1.0 + part() * 4.9e-4)
}

/// Ships are hit, mined, rammed, split, parked and saved in any order, and the server crashes in between.
/// No id is ever given twice, nothing dead comes back, and every save can be loaded.
#[test]
fn names_and_deaths_survive_crashes() {
    let env = Env {
        crushing: true,
        ..SPACE
    };
    let (mut parts, mut deaths, mut crashes, mut waits) = (0, 0, 0, 0);
    for seed in 0..250u64 {
        let mut state = seed;
        let mut roll = move |n: u64| {
            state = state.wrapping_add(0x9e37_79b9_7f4a_7c15);
            let z = (state ^ state >> 30).wrapping_mul(0xbf58_476d_1ce4_e5b9);
            let z = (z ^ z >> 27).wrapping_mul(0x94d0_49bb_1331_11eb);
            (z ^ z >> 31) % n
        };
        let mut host = Host {
            counter: 1 + roll(1 << 40),
            save: Save::default(),
            dead: BTreeSet::new(),
            named: BTreeSet::new(),
        };
        // Some of these worlds lie at the very edge.
        let edge = if roll(3) == 0 { FAR - 60.0 } else { 0.0 };
        let (mut world, mut parked) = host.load(env);
        for _ in 0..80 {
            let live: Vec<_> = world.bodies().map(|(h, b)| (h, b.id())).collect();
            if live.len() < 4 || roll(12) == 0 {
                let size = [1 + roll(50), 1 + roll(9), 1 + roll(9)].map(|v| v as i32);
                let at = |n: u64| n as f64 - 30.0;
                let pos = DVec3::new(edge + at(roll(60)), at(roll(60)), at(roll(60)));
                let mut b = ship(size, pos);
                b.vel = DVec3::new(at(roll(60)), at(roll(60)), at(roll(60))) * 6.0;
                b.spin = DVec3::Y * roll(3) as f64;
                b.rot = rounded(&mut roll);
                let on = size.map(|v| v / 2);
                let at = DVec3::new(roll(40) as f64, 0.5, 0.5);
                assert!(b.set_load(Load {
                    key: roll(9),
                    at,
                    on,
                    kg: 1.0 + roll(9000) as f64,
                    own: [0.0; 6]
                }));
                b.engines.push(Engine {
                    at: on,
                    push: Push::Lift(1e4),
                });
                let id = host.block(1).start;
                // A block of parts above it may be in the engine already; both come from one counter.
                if world.insert(id, b).is_ok() {
                    host.name(id);
                }
            } else {
                let (h, id) = live[roll(live.len() as u64) as usize];
                if roll(3) == 0 {
                    // The host sets a ship somewhere, with an attitude from its own files.
                    let mut b = world.get_mut(h).unwrap();
                    b.rot = rounded(&mut roll);
                    b.pos.x += roll(80) as f64 * if roll(2) == 0 { -0.5 } else { 0.5 };
                }
                let list = world.get(h).unwrap().hull().block_list();
                let mut cells: Vec<_> = match roll(6).saturating_sub(3) {
                    // A cut across, all but some, or a few.
                    0 => {
                        let x = list[roll(list.len() as u64) as usize].at[0];
                        list.iter().map(|b| b.at).filter(|at| at[0] == x).collect()
                    }
                    1 => {
                        let few = roll(30) as usize;
                        list.iter().map(|b| b.at).skip(few).collect()
                    }
                    _ => (0..1 + roll(9))
                        .map(|_| list[roll(list.len() as u64) as usize].at)
                        .collect(),
                };
                cells.insert(roll(cells.len() as u64 + 1) as usize, [i32::MAX; 3]);
                let broken = match roll(6) {
                    0 | 1 => world.hit(h, &cells),
                    2 => world.break_blocks(h, &cells).unwrap(),
                    3 => {
                        let edits: Vec<_> = cells
                            .iter()
                            .filter(|at| at[0] != i32::MAX)
                            .enumerate()
                            .map(|(i, &at)| Block {
                                at,
                                material: if i % 4 == 0 { PLATE } else { 0 },
                            })
                            .collect();
                        let _ = world.edit(h, &edits).unwrap();
                        Default::default()
                    }
                    _ => Default::default(),
                };
                for &part in &broken.severed {
                    host.name(world.get(part).unwrap().id());
                    parts += 1;
                }
                if broken.gone {
                    host.dead.insert(id);
                    deaths += 1;
                }
                if roll(6) == 0 && world.park(h).is_some() {
                    assert!(!broken.gone);
                    parked.insert(id);
                }
            }
            if roll(5) == 0
                && let Some(&id) = parked.iter().next()
            {
                parked.remove(&id);
                world.unpark(id).unwrap();
            }
            // Saves happen between any two calls, but not while a change of blocks waits for its step.
            let settled = world.bodies().all(|(_, b)| b.record(0).is_ok());
            if roll(6) == 0 && settled {
                host.save(&world, &parked);
            }
            if roll(3) > 0 {
                let ids: BTreeMap<_, _> = world.bodies().map(|(h, b)| (h.index, b.id())).collect();
                world.step().unwrap();
                for (h, severed) in &world.wreckage.splits {
                    assert!(ids.contains_key(&h.index));
                    for &part in severed {
                        if let Some(b) = world.get(part) {
                            host.name(b.id());
                        }
                        parts += 1;
                    }
                }
                for &(_, id) in &world.wreckage.gone {
                    host.dead.insert(id);
                    deaths += 1;
                }
                waits += world
                    .bodies()
                    .filter(|(_, b)| {
                        Hull::build(&b.hull().block_list(), palette())
                            .unwrap()
                            .in_pieces()
                    })
                    .count();
            }
            // Often too late.
            if world.ids_left() < 5 && roll(20) == 0 {
                assert!(world.grant(host.block(6)));
            }
            if roll(12) == 0 {
                (world, parked) = host.load(env);
                crashes += 1;
            }
            let all = world
                .bodies()
                .map(|(_, b)| b.id())
                .chain(parked.iter().copied());
            for id in all {
                assert!(!host.dead.contains(&id), "seed {seed}: {id} is dead");
                assert!(host.named.contains(&id), "seed {seed}: who is {id}?");
            }
        }
    }
    println!("{parts} parts, {deaths} deaths, {crashes} crashes, {waits} waits for ids");
    assert!(parts > 500 && deaths > 500 && crashes > 500 && waits > 100);
}

/// What is stored about a ship but for its name.
fn nameless(b: &Body) -> Vec<u8> {
    let mut bytes = b.record(0).unwrap().to_bytes().to_vec();
    bytes.drain(28..36);
    bytes
}

/// The pose that is checked is the pose that is kept. A long ship at the edge seems shorter if its attitude
/// is a little too short, so the attitude has to be put right first.
#[test]
fn a_rounded_attitude_does_not_reach_over_the_edge() {
    let long = || {
        let mut b = ship([1264, 4, 4], DVec3::ZERO);
        b.pos = DVec3::X * (FAR - 630.5);
        b.rot = DQuat::from_xyzw(0.0, 0.0, 0.99955, 0.0);
        b
    };
    let mut world = scenery::world(empty_sky(), SPACE, 1);
    assert!(
        world.insert(1, long()).is_err(),
        "it reaches 1.5 blocks over the edge"
    );
    let cut: Vec<_> = (0..16).map(|i| [600, i % 4, i / 4]).collect();
    // The same through the back door, then parked, split at once, or split in a step.
    for way in 0..3 {
        for off in [0.0, 1.0, 1.4, 1.6, 40.0] {
            let mut world = scenery::world(empty_sky(), SPACE, 1);
            let h = world.insert(1, ship([1264, 4, 4], DVec3::ZERO)).unwrap();
            let mut b = world.get_mut(h).unwrap();
            (b.pos, b.rot) = (long().pos - DVec3::X * off, long().rot);
            match way {
                0 => {
                    world.park(h).unwrap();
                    world.step().unwrap();
                    let b = world.parked(1).unwrap();
                    assert_eq!(nameless(&stored(b)), nameless(b));
                    continue;
                }
                1 => assert_eq!(world.break_blocks(h, &cut).unwrap().severed.len(), 1),
                _ => {
                    world.hit(h, &cut);
                    assert_eq!(world.get(h).unwrap().record(0), Err(Unsettled));
                    world.step().unwrap();
                }
            }
            // As soon as it has split, and after a step.
            for _ in 0..2 {
                for (_, b) in world.bodies() {
                    assert_eq!(
                        nameless(&stored(b)),
                        nameless(b),
                        "way {way}, {off} from the edge"
                    );
                }
                world.step().unwrap();
            }
            assert_eq!(world.bodies().count(), 2);
        }
    }
}

/// Putting a pose right once is enough: stored and brought back any number of times, not one bit changes.
/// What is no attitude at all is refused.
#[test]
fn a_kept_pose_is_never_touched_again() {
    let mut state = 7u64;
    let mut roll = move |n: u64| {
        state = state.wrapping_add(0x9e37_79b9_7f4a_7c15);
        let z = (state ^ state >> 30).wrapping_mul(0xbf58_476d_1ce4_e5b9);
        let z = (z ^ z >> 27).wrapping_mul(0x94d0_49bb_1331_11eb);
        (z ^ z >> 31) % n
    };
    let mut world = World::new(empty_sky(), SPACE, 1);
    let (mut kept, mut refused) = (0, 0);
    for id in 0..20_000 {
        let mut b = ship([1 + roll(40) as i32, 2, 3], DVec3::ZERO);
        b.rot = rounded(&mut roll);
        // Some lie within a block of the edge, on either side of it.
        let edge = [0.0, FAR - 25.0, -FAR + 25.0][roll(3) as usize];
        b.pos = DVec3::new(edge, 3.0, edge) + DVec3::X * (roll(50_000) as f64 / 1000.0 - 25.0);
        let Ok(h) = world.insert(id, b) else {
            refused += 1;
            continue;
        };
        kept += 1;
        let first = world.remove(h).unwrap();
        let mut again = stored(&first);
        for _ in 0..3 {
            let h = world.insert(id, again).unwrap();
            let b = world.remove(h).unwrap();
            assert_eq!(nameless(&b), nameless(&first));
            again = stored(&b);
        }
    }
    assert!(kept > 10_000 && refused > 1000, "{kept} {refused}");
    let bad = [
        DQuat::from_xyzw(0.0, 0.0, 0.0, 0.0),
        DQuat::from_xyzw(f64::NAN, 0.0, 0.0, 1.0),
    ];
    let bad = bad.into_iter().chain([
        DQuat::from_xyzw(f64::INFINITY, 0.0, 0.0, 1.0),
        DQuat::from_xyzw(0.0, 0.0, 0.0, 1.01),
        DQuat::from_xyzw(1e-200, 0.0, 0.0, 0.0),
    ]);
    for rot in bad {
        let mut b = ship([3; 3], DVec3::ZERO);
        b.rot = rot;
        assert!(world.insert(1 << 30, b).is_err(), "{rot}");
        let hull = Hull::build(&solid_box([3; 3]), palette()).unwrap();
        let b = Body::new(hull, DVec3::ZERO, rot);
        assert!(world.insert(1 << 30, Box::new(b)).is_err(), "{rot}");
    }
}

/// A ship that was cut and mended looks as if it might part. It must not take ids that another ship needs,
/// or a world would go on in another way than the same world from disk.
#[test]
fn a_mended_ship_does_not_hold_up_another() {
    let cells: Vec<[i32; 3]> = (0..16).map(|i| [8, i % 4, i / 4]).collect();
    let set = |material| {
        cells
            .iter()
            .map(|&at| Block { at, material })
            .collect::<Vec<_>>()
    };
    let mut world = World::new(empty_sky(), SPACE, 1);
    let a = world.insert(1, ship([17, 4, 4], DVec3::ZERO)).unwrap();
    let b = world.insert(2, ship([17, 4, 4], DVec3::Y * 50.0)).unwrap();
    world.edit(a, &set(0)).unwrap().unwrap();
    world.edit(a, &set(PLATE)).unwrap().unwrap();
    world.hit(b, &cells);
    // Without ids for parts both stay, and only one is in pieces.
    world.step().unwrap();
    let pieces = |w: &World| -> Vec<bool> { w.bodies().map(|b| b.1.hull().in_pieces()).collect() };
    assert_eq!(pieces(&world), [false, true]);
    let mut again = World::new(empty_sky(), SPACE, 1);
    for (_, b) in world.bodies() {
        again.insert(b.id(), stored(b)).unwrap();
    }
    for w in [&mut world, &mut again] {
        assert!(w.grant(50..52));
        w.step().unwrap();
        let ids: Vec<u64> = w.bodies().map(|(_, b)| b.id()).collect();
        assert_eq!((ids, w.ids_left()), (vec![1, 2, 50], 1));
    }
}

/// Blocks that a ship lost while it was away do not move the rest, however its attitude was rounded.
#[test]
fn what_is_left_comes_back_where_it_was() {
    let whole = ship([1264, 4, 4], DVec3::ZERO);
    let mut record = whole.record(0).unwrap();
    record.rot = DQuat::from_xyzw(0.0, 0.0, 0.99955, 0.0);
    let left = Hull::build_in(record.room, &solid_box([4; 3]), palette()).unwrap();
    let body = record.restore_anyway(left, &[]).unwrap();
    // Turned half around, the host origin lies half a ship ahead of the old centre.
    let origin = body.host_to_world(DVec3::ZERO);
    assert!(
        (origin - DVec3::new(632.0, 2.0, -2.0)).length() < 1e-6,
        "{origin}"
    );
}

/// A cube of four blocks that turns in empty space, one tick old.
fn turning(spin: DVec3) -> (World, neutron_sim::handles::SlotHandle) {
    let still = Env {
        gravity: 0.0,
        air_density: 0.0,
        ..Env::default()
    };
    let mut world = scenery::world(empty_sky(), still, 1);
    let mut body = ship([4; 3], DVec3::new(0.0, 30.0, 0.0));
    body.spin = spin;
    let h = world.insert(1, body).unwrap();
    world.step().unwrap();
    (world, h)
}

/// Where the host origin of a stored ship is, and how fast it moves there.
fn origin(r: &Record) -> [DVec3; 2] {
    let arm = r.rot * -r.centre;
    [r.pos + arm, r.vel + r.spin.cross(arm)]
}

/// Largest difference between two ships in place, motion and attitude, as stored and as they are.
fn apart(a: &Body, b: &Body) -> f64 {
    let (x, y) = (a.record(0).unwrap(), b.record(0).unwrap());
    let ([p, v], [q, w]) = (origin(&x), origin(&y));
    let turn = 1.0 - x.rot.normalize().dot(y.rot.normalize()).abs();
    let all = [p - q, v - w, x.spin - y.spin, x.centre - y.centre];
    all.into_iter().map(DVec3::length).fold(turn, f64::max)
}

/// A load moves the centre of mass, and a ship that is put right afterwards moves on about the new one.
#[test]
fn a_ship_put_right_keeps_moving_about_its_new_centre() {
    let load = Load {
        key: 1,
        at: DVec3::new(102.0, 2.0, 2.0),
        on: [1; 3],
        kg: 1e6,
        own: [0.0; 6],
    };
    let run = |bad: bool, first: bool| {
        let (mut world, h) = turning(DVec3::Z);
        let mut b = world.get_mut(h).unwrap();
        if first {
            assert!(b.set_load(load));
        }
        if bad {
            b.pos.x = f64::NAN;
        }
        if !first {
            assert!(b.set_load(load));
        }
        let before = b.body().record(1).unwrap();
        world.step().unwrap();
        assert_eq!(world.stats.bad_states, bad as u32);
        (before, world.get(h).unwrap().record(2).unwrap())
    };
    for first in [false, true] {
        let (good, bad) = (run(false, first), run(true, first));
        for (a, b) in [(good.0, bad.0), (good.1, bad.1)] {
            assert!((a.pos - b.pos).length() < 1e-9, "{} {}", a.pos, b.pos);
            assert!((a.vel - b.vel).length() < 1e-9, "{} {}", a.vel, b.vel);
        }
    }
}

/// A rounded attitude makes a ship seem shorter. A load far out must not move it by the difference.
#[test]
fn a_load_does_not_see_a_rounded_attitude() {
    let run = |w: f64| {
        let (mut world, h) = turning(DVec3::ZERO);
        let mut b = world.get_mut(h).unwrap();
        b.rot = DQuat::from_xyzw(0.0, 0.0, w, 0.0);
        assert!(b.set_load(Load {
            key: 1,
            at: DVec3::new(1026.0, 2.0, 2.0),
            on: [1; 3],
            kg: 1e8,
            own: [0.0; 6]
        }));
        world.step().unwrap();
        world.get(h).unwrap().host_to_world(DVec3::ZERO)
    };
    let (exact, rounded) = (run(1.0), run(0.99955));
    assert!((exact - rounded).length() < 1e-9, "{exact} {rounded}");
}

/// Loads come and go on a tumbling ship while the host also writes rounded attitudes and nonsense, in any
/// order. The ship moves as one to which only the loads happened.
#[test]
fn nonsense_leaves_no_trace_in_any_order() {
    let mut worst = 0.0f64;
    for seed in 0..200u64 {
        let mut state = seed;
        let mut roll = |n: u64| {
            state = state.wrapping_add(0x9e37_79b9_7f4a_7c15);
            let x = (state ^ state >> 30).wrapping_mul(0xbf58_476d_1ce4_e5b9);
            (x ^ x >> 27) % n
        };
        let spin = DVec3::from_array([0; 3].map(|_| roll(2001) as f64 / 1000.0 - 1.0));
        let [(mut clean, h), (mut dirty, g)] = [turning(spin), turning(spin)];
        for tick in 0..20 {
            let mut wrong = false;
            for _ in 0..roll(6) {
                let (mut a, mut b) = (clean.get_mut(h).unwrap(), dirty.get_mut(g).unwrap());
                match roll(5) {
                    0 | 1 => {
                        let at = [0; 3].map(|_| roll(201) as f64 - 100.0);
                        let load = Load {
                            key: roll(3),
                            at: DVec3::from_array(at),
                            on: [roll(4) as i32, 1, 1],
                            kg: roll(3) as f64 * 1e5,
                            own: [0.0; 6],
                        };
                        assert!(a.set_load(load) && b.set_load(load));
                    }
                    2 => {
                        let at = DVec3::from_array([0; 3].map(|_| roll(5) as f64));
                        let impulse = DVec3::new(0.0, roll(2) as f64 * 1e4, 1e4);
                        a.push(at, impulse);
                        b.push(at, impulse);
                    }
                    3 => {
                        let long = 1.0 + (roll(2001) as f64 - 1000.0) * 4.9e-7;
                        // Always from the true length: two roundings in a row would be too much.
                        if (b.rot.length() - 1.0).abs() < 0.1 {
                            b.rot = b.rot.normalize() * long;
                        }
                    }
                    _ => {
                        let bad = [f64::NAN, f64::INFINITY][roll(2) as usize];
                        match roll(5) {
                            0 => b.pos.x = bad,
                            1 => b.vel.y = bad,
                            2 => b.spin.z = bad,
                            3 => b.rot.w = bad,
                            _ => b.rot = b.rot * 3.0,
                        }
                        wrong = true;
                    }
                }
                let off = apart(clean.get(h).unwrap(), dirty.get(g).unwrap());
                assert!(off < 1e-6, "seed {seed}, before tick {tick}: {off}");
            }
            clean.step().unwrap();
            dirty.step().unwrap();
            assert_eq!(dirty.stats.bad_states, wrong as u32, "seed {seed}");
            let off = apart(clean.get(h).unwrap(), dirty.get(g).unwrap());
            assert!(off < 1e-6, "seed {seed}, tick {tick}: {off}");
            worst = worst.max(off);
        }
    }
    println!("at most {worst:.1e}");
}

/// The cells of a ship may have any numbers: only its place in the world has bounds. Until a ship is
/// finished it may be anywhere, and it does not matter whether its loads or its place come first.
#[test]
fn a_ship_is_judged_when_it_is_finished() {
    let still = Env {
        gravity: 0.0,
        air_density: 0.0,
        ..Env::default()
    };
    let place = DVec3::new(0.0, 30.0, 0.0);
    for x in [0, 200_000_000] {
        let mut blocks = solid_box([4; 3]);
        blocks.iter_mut().for_each(|b| b.at[0] += x);
        let load = Load {
            key: 1,
            at: DVec3::new(x as f64 + 1.5, 1.5, 1.5),
            on: [x + 1, 1, 1],
            kg: 100.0,
            own: [0.0; 6],
        };
        let mut seen = Vec::new();
        for load_first in [false, true] {
            let hull = Hull::build(&blocks, palette()).unwrap();
            let mut new = Box::new(Body::new(hull, DVec3::ZERO, DQuat::IDENTITY));
            if load_first {
                assert!(new.set_load(load));
            }
            // The corner of the ship goes to the same place in either order.
            let corner = new.host_to_world(blocks[0].at.map(f64::from).into());
            new.pos += place - corner;
            if !load_first {
                assert!(new.set_load(load));
            }
            let mut world = World::new(empty_sky(), still, 1);
            let h = world.insert(1, new).expect("a new ship");
            world.step().unwrap();
            let there = stored(world.get(h).unwrap());
            seen.push(there.pos);
            let mut world = World::new(empty_sky(), still, 1);
            let h = world.insert(1, there).expect("a stored ship");
            world.step().unwrap();
            assert_eq!(world.stats.bad_states, 0);
            let b = world.get(h).unwrap();
            let corner = b.host_to_world(blocks[0].at.map(f64::from).into());
            assert!((corner - place).length() < 1e-6, "{x}: {corner}");
        }
        assert!((seen[0] - seen[1]).length() < 1e-6, "{seen:?}");
    }
}

/// A ship that stands where none can be is refused, new or stored, even if a load came aboard there.
#[test]
fn a_ship_beyond_the_edge_is_refused_either_way() {
    let load = Load {
        key: 1,
        at: DVec3::splat(1.5),
        on: [1; 3],
        kg: 100.0,
        own: [0.0; 6],
    };
    let mut lost = ship([4; 3], DVec3::X * 2.0 * FAR);
    assert!(lost.set_load(load));
    let record = lost.record(0).unwrap();
    let hull = Hull::build_in(record.room, &solid_box([4; 3]), palette()).unwrap();
    assert!(matches!(record.restore(hull, &[load]), Err(Stale::Place)));
    let mut world = scenery::world(empty_sky(), Env::default(), 1);
    assert!(world.insert(1, lost).is_err());
}
