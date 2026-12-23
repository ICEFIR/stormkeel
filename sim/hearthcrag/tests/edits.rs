//! Ships that change and break while they fly: what holds together, who stays the ship, and what waits.

use std::collections::{BTreeMap, BTreeSet};
use std::sync::atomic::{AtomicU64, Ordering};

use glam::{DMat3, DQuat, DVec3};
use hearthcrag::body::{Body, Env, Load};
use hearthcrag::digest::{Digest, Digested};
use hearthcrag::hull::{Block, Hull, MIN_HELM_PART};
use hearthcrag::record::{Record, Unsettled};
use hearthcrag::scenery::{empty_sky, palette, solid_box};
use hearthcrag::world::{Ground, Terrain, Tie, Waits, World};
use neutron_sim::handles::SlotHandle;

fn still() -> Env {
    Env {
        gravity: 0.0,
        air_density: 0.0,
        // Ships grow into each other here, and only edits shall take blocks.
        crushing: false,
        ..Env::default()
    }
}

fn space(threads: usize) -> World {
    World::new(empty_sky(), still(), threads)
}

fn body(cells: impl IntoIterator<Item = [i32; 3]>, corner: DVec3) -> Box<Body> {
    let block = |at| Block { at, material: 1 };
    let blocks: Vec<_> = cells.into_iter().map(block).collect();
    let hull = Hull::build(&blocks, palette()).unwrap();
    Box::new(Body::new(hull, corner, DQuat::IDENTITY))
}

fn cells(from: [i32; 3], size: [i32; 3]) -> Vec<[i32; 3]> {
    let add = |at: [i32; 3]| [0, 1, 2].map(|a| at[a] + from[a]);
    solid_box(size).iter().map(|b| add(b.at)).collect()
}

fn away(cells: &[[i32; 3]]) -> Vec<Block> {
    let gone = |&at: &[i32; 3]| Block { at, material: 0 };
    cells.iter().map(gone).collect()
}

fn ids(world: &World) -> Vec<(u64, u64)> {
    let one = |(_, b): (_, &Body)| (b.id(), b.hull().blocks());
    world.bodies().map(one).collect()
}

/// Two boxes joined by a rod, the left one with so many blocks, cut apart.
fn cut(left: u64, helm: Option<[i32; 3]>) -> (World, SlotHandle) {
    let mut all = cells([0; 3], [4, 4, 4]);
    all.extend((64..left as i32).map(|i| [i - 64, 4, 0]));
    all.truncate(left as usize);
    all.extend(cells([4, 0, 0], [4, 1, 1]));
    all.extend(cells([8, 0, 0], [6, 6, 6]));
    let mut world = space(1);
    let h = world.insert(7, body(all, DVec3::ZERO)).unwrap();
    assert!(world.grant(100..200));
    world.get_mut(h).unwrap().helm = helm;
    let rod = away(&cells([4, 0, 0], [4, 1, 1]));
    world.edit(h, &rod).unwrap().unwrap();
    world.step().unwrap();
    (world, h)
}

#[test]
fn the_piece_with_the_helm_stays_the_ship() {
    let on = Some([0, 1, 1]);
    // Without a helm the largest does.
    assert_eq!(ids(&cut(64, None).0), [(7, 216), (100, 64)]);
    let (world, h) = cut(64, on);
    assert_eq!(ids(&world), [(7, 64), (100, 216)]);
    assert_eq!(world.get(h).unwrap().helm, on);
    // One block less would be debris, so the ship is the other piece and has no helm any more.
    assert_eq!(MIN_HELM_PART, 64);
    let (world, h) = cut(63, on);
    assert_eq!(ids(&world), [(7, 216)]);
    assert_eq!(world.wreckage.debris.len(), 63);
    assert_eq!(world.get(h).unwrap().helm, None);
    // A helm that is shot away decides nothing either.
    let (world, h) = cut(65, Some([4, 0, 0]));
    assert_eq!(ids(&world), [(7, 216), (100, 65)]);
    assert_eq!(world.get(h).unwrap().helm, None);
}

/// Of equal pieces the lowest cell decides, by y, then z, then x.
#[test]
fn equal_pieces_go_by_their_lowest_cell() {
    for (low, high) in [
        ([0, 0, 0], [9, 0, 0]),
        ([9, 0, 0], [0, 0, 5]),
        ([9, 0, 9], [0, 1, 0]),
    ] {
        let mut all = cells(low, [4; 3]);
        all.extend(cells(high, [4; 3]));
        // They only touch when something joins them, so they come in pieces.
        let mut world = space(1);
        let h = world.insert(7, body(all, DVec3::ZERO)).unwrap();
        world.grant(100..200);
        world.step().unwrap();
        assert_eq!(ids(&world), [(7, 64), (100, 64)]);
        assert!(world.get(h).unwrap().hull().has_block(low), "{low:?}");
    }
}

/// While ids are short the ship stays whole and loses nothing, and it breaks once there are enough.
#[test]
fn a_ship_waits_for_ids_and_loses_nothing() {
    let mut all = cells([0; 3], [6, 6, 6]);
    all.extend(cells([6, 0, 0], [1, 1, 1]));
    all.extend(cells([7, 0, 0], [5, 5, 5]));
    // And a crumb.
    all.extend(cells([0, 6, 0], [1, 1, 1]));
    all.extend(cells([0, 7, 0], [2, 2, 2]));
    let whole = all.len() as u64;
    let mut world = space(1);
    let h = world.insert(7, body(all, DVec3::ZERO)).unwrap();
    // One would do, but there may always be two parts.
    assert!(world.grant(100..101));
    let joints = away(&[[6, 0, 0], [0, 6, 0]]);
    world.edit(h, &joints).unwrap().unwrap();
    for _ in 0..5 {
        world.step().unwrap();
        assert_eq!(ids(&world), [(7, whole - 2)]);
        assert!(world.wreckage.debris.is_empty() && world.wreckage.splits.is_empty());
        assert!(world.get(h).unwrap().hull().in_pieces());
        assert_eq!(world.ids_left(), 1);
    }
    assert!(world.grant(101..102));
    world.step().unwrap();
    assert_eq!(ids(&world), [(7, 216), (100, 125)]);
    assert_eq!(world.wreckage.debris.len(), 8);
    assert!(!world.get(h).unwrap().hull().in_pieces());
    // The same for room.
    let mut world = cut(64, None).0;
    world.most_ships = 3;
    let h = world.bodies().next().unwrap().0;
    let slice = away(&cells([10, 0, 0], [1, 6, 6]));
    world.edit(h, &slice).unwrap().unwrap();
    world.step().unwrap();
    assert_eq!(ids(&world), [(7, 180), (100, 64)]);
    world.most_ships = 4;
    world.step().unwrap();
    assert_eq!(ids(&world), [(7, 108), (100, 64), (101, 72)]);
}

/// Large ships that all break in one tick take turns, by id. Threads and the order in which they came do not
/// matter, and small ones need not wait for a tick of their own.
#[test]
fn only_so_much_breaks_in_one_tick() {
    // A box of 3.3 million cells, so that two of them are too much for one tick.
    let large = || {
        let rod = (0..600).map(|x| [x, 0, 0]);
        let mast = (1..70).flat_map(|y| [[0, y, 0], [599, y, 0]]);
        let beam = (1..70).flat_map(|z| [[0, 0, z], [599, 0, z]]);
        rod.chain(mast).chain(beam).collect::<Vec<_>>()
    };
    let small = || cells([0; 3], [200, 1, 1]);
    let mut worlds = [1, 3].map(|threads| {
        let mut world = space(threads);
        let mut fleet: Vec<u64> = (1..=8).collect();
        if threads == 3 {
            fleet.reverse();
        }
        for id in fleet {
            let shape = if id > 5 { small() } else { large() };
            let ship = body(shape, DVec3::Y * 1000.0 * id as f64);
            world.insert(id, ship).unwrap();
        }
        assert!(world.grant(100..200));
        let all: Vec<_> = world.bodies().map(|(h, b)| (h, b.id())).collect();
        for (h, id) in all {
            let middle = if id > 5 { 100 } else { 300 };
            let done = world.edit(h, &away(&[[middle, 0, 0]]));
            done.unwrap().unwrap();
        }
        world
    });
    let mut order = Vec::new();
    for tick in 0..8 {
        let broke = worlds.each_mut().map(|world| {
            world.step().unwrap();
            let id = |h: &SlotHandle| world.get(*h).unwrap().id();
            let splits = world.wreckage.splits.iter();
            splits.map(|(h, _)| id(h)).collect::<Vec<_>>()
        });
        assert_eq!(broke[0], broke[1]);
        assert_eq!(worlds[0].state_hash(), worlds[1].state_hash(), "{tick}");
        order.push(broke[0].clone());
        assert!(broke[0].iter().filter(|&&id| id <= 5).count() <= 1);
        // A new break of the first one does not push itself in front of the others.
        for world in &mut worlds {
            let h = world.bodies().next().unwrap().0;
            let more = away(&[[200 - 20 * tick, 0, 0]]);
            world.edit(h, &more).unwrap().unwrap();
        }
    }
    order.truncate(6);
    let turns = [
        vec![1],
        vec![2],
        vec![3],
        vec![4],
        vec![5, 6, 7, 8],
        vec![1],
    ];
    assert_eq!(order, turns);
}

/// A ship that waits for the ground can be hit as well.
#[test]
fn a_ship_that_waits_breaks_too() {
    let mut world = World::new(Terrain::unknown(0..1, 1e6).unwrap(), still(), 1);
    let mut all = cells([0; 3], [4, 4, 4]);
    all.extend(cells([4, 0, 0], [1, 1, 1]));
    all.extend(cells([5, 0, 0], [5, 5, 5]));
    let h = world.insert(7, body(all, DVec3::splat(8.0))).unwrap();
    assert!(world.grant(100..200));
    world.edit(h, &away(&[[4, 0, 0]])).unwrap().unwrap();
    world.step().unwrap();
    assert_eq!(ids(&world), [(7, 125), (100, 64)]);
    world.step().unwrap();
    let waits = |(_, b): (_, &Body)| b.waits() == Some(Waits::Unknown);
    assert!(world.bodies().all(waits));
    world
        .edit_terrain(&[([0; 3], Ground::Hard)])
        .expect("nobody knows it yet, so it is left out");
}

/// Splitmix.
fn dice(mut state: u64) -> impl FnMut(i32) -> i32 {
    move |n| {
        state = state.wrapping_add(0x9e37_79b9_7f4a_7c15);
        let x = (state ^ state >> 30).wrapping_mul(0xbf58_476d_1ce4_e5b9);
        let x = (x ^ x >> 27).wrapping_mul(0x94d0_49bb_1331_11eb);
        ((x ^ x >> 31) % n as u64) as i32
    }
}

/// Pieces of a set of cells, each sorted, found the slow way.
fn pieces(cells: &BTreeSet<[i32; 3]>) -> Vec<BTreeSet<[i32; 3]>> {
    let (mut left, mut out) = (cells.clone(), Vec::new());
    while let Some(first) = left.pop_first() {
        let (mut piece, mut next) = (BTreeSet::from([first]), vec![first]);
        while let Some(c) = next.pop() {
            for (a, d) in (0..3).flat_map(|a| [(a, 1), (a, -1)]) {
                let mut n = c;
                n[a] += d;
                if left.remove(&n) {
                    piece.insert(n);
                    next.push(n);
                }
            }
        }
        out.push(piece);
    }
    out
}

/// Random batches of blocks that come and go, plates and holes and single cells, in any order. The ships are
/// always the pieces that a slow search finds, with the same blocks, and nothing is lost on the way.
#[test]
fn ships_are_what_hangs_together() {
    let (mut broke, mut debris) = (0, 0);
    for seed in 0..60 {
        let mut roll = dice(seed);
        let mut world = space(1);
        assert!(world.grant(1000..100_000));
        let start = cells([0; 3], [40, 4, 8]);
        world.insert(1, body(start, DVec3::ZERO)).unwrap();
        let mut level: BTreeMap<u64, BTreeMap<[i32; 3], u8>> = BTreeMap::new();
        for _ in 0..25 {
            let all: Vec<_> = world.bodies().map(|(h, b)| (h, b.id())).collect();
            let (h, id) = all[roll(all.len() as i32) as usize];
            let hull = world.get(h).unwrap().hull();
            let [lo, hi] = hull.room();
            let ours = level.entry(id).or_insert_with(|| {
                let list = hull.block_list();
                list.iter().map(|b| (b.at, b.material)).collect()
            });
            let mut batch = Vec::new();
            for _ in 0..1 + roll(4) {
                let from = [0, 1, 2].map(|a| lo[a] + roll(hi[a] - lo[a]));
                let mut size = [0; 3].map(|_| 1 + roll(5));
                size[roll(3) as usize] = 1;
                let material = [0, 0, 1, 2][roll(4) as usize];
                let inside = |at: &[i32; 3]| (0..3).all(|a| at[a] < hi[a]);
                let some = cells(from, size).into_iter().filter(inside);
                batch.extend(some.map(|at| Block { at, material }));
            }
            if roll(3) == 0 {
                // A cut through all of it, often with a bridge left.
                let x = lo[0] + roll(hi[0] - lo[0]);
                let size = [1, hi[1] - lo[1], hi[2] - lo[2] - roll(2)];
                batch.extend(away(&cells([x, lo[1], lo[2]], size)));
            }
            for i in 0..batch.len() {
                let j = roll(batch.len() as i32) as usize;
                batch.swap(i, j);
            }
            let mut then = ours.clone();
            for b in &batch {
                then.insert(b.at, b.material);
            }
            then.retain(|_, m| *m != 0);
            let done = world.edit(h, &batch).unwrap();
            assert_eq!(done.is_err(), then.is_empty());
            if done.is_err() {
                continue;
            }
            *ours = then;
            if roll(2) == 0 {
                // It is looked at only after the next change.
                continue;
            }
            if roll(3) == 0 {
                let helm = ours.keys().nth(roll(ours.len() as i32) as usize);
                let helm = helm.copied();
                world.get_mut(h).unwrap().helm = helm;
            }
            world.step().unwrap();
            let name = |h: &SlotHandle| world.get(*h).map(Body::id);
            let lost = world.wreckage.debris.iter();
            let lost = lost.map(|(h, b)| (name(h).unwrap(), b.at));
            let family: BTreeMap<_, _> = (world.wreckage.splits.iter())
                .flat_map(|(h, parts)| {
                    parts
                        .iter()
                        .map(move |p| (name(p).unwrap(), name(h).unwrap()))
                })
                .collect();
            let mut lost: BTreeSet<_> = lost.collect();
            debris += lost.len();
            broke += world.wreckage.splits.len();
            let old: Vec<u64> = level.keys().copied().collect();
            for id in old {
                let ours = level.remove(&id).unwrap();
                let set: BTreeSet<_> = ours.keys().copied().collect();
                for piece in pieces(&set) {
                    // Which ship is it now? It has these cells and no others.
                    let first = piece.first().unwrap();
                    let holds = |b: &&Body| {
                        let list = b.hull().block_list();
                        let of_us = b.id() == id || family.get(&b.id()) == Some(&id);
                        of_us && list.iter().any(|b| b.at == *first)
                    };
                    let Some(ship) = world.bodies().map(|b| b.1).find(holds) else {
                        assert!(piece.iter().all(|c| lost.remove(&(id, *c))), "{seed}");
                        continue;
                    };
                    let list = ship.hull().block_list();
                    assert_eq!(list.len(), piece.len(), "{seed}");
                    let same = |b: &Block| ours.get(&b.at) == Some(&b.material);
                    assert!(list.iter().all(same), "{seed}");
                    assert_eq!(ship.hull().mass(), ship.hull().recount());
                }
            }
            assert!(lost.is_empty(), "{seed}: {lost:?}");
            // What the host reads by sections is the same.
            for (_, b) in world.bodies() {
                let hull = b.hull();
                let [lo, hi] = hull.room().map(|c| c.map(|v| v.div_euclid(16)));
                for s in (lo[0] - 1..=hi[0] + 1).map(|x| [x, lo[1], hi[2]]) {
                    let bits = hull.section(s);
                    for i in 0..4096 {
                        let c = [i & 15, i >> 8, i >> 4 & 15];
                        let at = [0, 1, 2].map(|a| s[a] * 16 + c[a]);
                        let bit = bits[i as usize >> 6] >> (i & 63) & 1 == 1;
                        assert_eq!(bit, hull.has_block(at), "{at:?}");
                    }
                }
            }
        }
    }
    println!("{broke} broke, {debris} blocks of debris");
    assert!(broke > 50 && debris > 500, "{broke} {debris}");
}

/// A ship that seems to be in pieces in every tick, but never is, takes all the room there is each time. One that
/// really broke comes first all the same, because it has waited longer.
#[test]
fn nobody_keeps_others_waiting() {
    let mut world = space(1);
    let hull = Hull::build_in([[0; 3], [32; 3]], &solid_box([4; 3]), palette()).unwrap();
    let ship = Body::new(hull, DVec3::ZERO, DQuat::IDENTITY);
    let busy = world.insert(1, Box::new(ship)).unwrap();
    let rod = body(cells([0; 3], [129, 1, 1]), DVec3::Y * 200.0);
    let rod = world.insert(2, rod).unwrap();
    world.most_ships = 4;
    assert!(world.grant(100..4196));
    let again = |world: &mut World| {
        for material in [1, 0] {
            let one = Block {
                at: [20; 3],
                material,
            };
            world.edit(busy, &[one]).unwrap().unwrap();
        }
        world.step().unwrap();
    };
    (0..5).for_each(|_| again(&mut world));
    world.edit(rod, &away(&[[64, 0, 0]])).unwrap().unwrap();
    again(&mut world);
    // In the first tick both are equally early, and the lower id goes first.
    assert_eq!(ids(&world), [(1, 64), (2, 128)]);
    again(&mut world);
    again(&mut world);
    assert_eq!(ids(&world), [(1, 64), (2, 64), (100, 64)]);
}

/// The same for the work of a tick: a large ship that breaks anew in every tick, against another one.
#[test]
fn a_ship_that_breaks_again_goes_to_the_end() {
    let long = || {
        let rod = (0..600).map(|x| [x, 0, 0]);
        rod.chain((1..90).flat_map(|i| [[0, i, 0], [0, 0, i]]))
    };
    let mut world = space(1);
    for id in 1..=3 {
        let ship = body(long(), DVec3::Y * 1000.0 * id as f64);
        world.insert(id, ship).unwrap();
    }
    assert!(world.grant(100..1000));
    let all: Vec<_> = world.bodies().map(|b| b.0).collect();
    for &h in &all {
        world.edit(h, &away(&[[500, 0, 0]])).unwrap().unwrap();
    }
    let mut order = Vec::new();
    for tick in 0..5 {
        world.step().unwrap();
        for (h, _) in &world.wreckage.splits {
            order.push(world.get(*h).unwrap().id());
        }
        // The first one breaks once more, whatever happens.
        let more = away(&[[499 - 70 * (tick + 1), 0, 0]]);
        world.edit(all[0], &more).unwrap().unwrap();
    }
    assert_eq!(order, [1, 2, 3, 1, 1]);
}

/// What was done to a ship before decides how much work it takes to search it, and so whether another ship still
/// has its turn in this tick. Two worlds in which that differs do not have the same hash.
#[test]
fn equal_hashes_break_alike() {
    let mut twins = [false, true].map(|redo| {
        let mut world = space(1);
        let mut shape = cells([0; 3], [13; 3]);
        shape.extend(cells([14, 0, 0], [13; 3]));
        shape.push([13, 6, 6]);
        let a = world.insert(1, body(shape, DVec3::ZERO)).unwrap();
        world.edit(a, &away(&[[13, 6, 6]])).unwrap().unwrap();
        world.step().unwrap();
        let block = |at| Block { at, material: 1 };
        if redo {
            // Out and in again, so the blocks are the same, but nobody knows any longer that it is in pieces.
            let some = [[6, 6, 6], [20, 6, 6]];
            world.edit(a, &away(&some)).unwrap().unwrap();
            world.edit(a, &some.map(block)).unwrap().unwrap();
        } else {
            world.edit(a, &[block([6, 6, 6])]).unwrap().unwrap();
        }
        let room = [[0; 3], [200; 3]];
        let rod = Hull::build_in(room, &solid_box([129, 1, 1]), palette()).unwrap();
        let rod = Body::new(rod, DVec3::Y * 500.0, DQuat::IDENTITY);
        let b = world.insert(2, Box::new(rod)).unwrap();
        world.edit(b, &away(&[[64, 0, 0]])).unwrap().unwrap();
        assert!(world.grant(100..102));
        world
    });
    let before = twins.each_ref().map(World::state_hash);
    twins.iter_mut().for_each(|w| w.step().unwrap());
    let [one, other] = twins.each_ref().map(ids);
    assert!(one == other || before[0] != before[1]);
}

/// Two ships are cut, and one is mended before anybody has looked. In between there is nothing to store, for what was
/// lost is needed to see at once that it is whole again. After the step there is, and parking a ship is enough too.
#[test]
fn nobody_stores_a_ship_between_two_edits() {
    let mut world = space(1);
    let rod = || cells([0; 3], [129, 1, 1]);
    let ships = [1, 2].map(|id| {
        let ship = body(rod(), DVec3::Y * 200.0 * id as f64);
        world.insert(id, ship).unwrap()
    });
    assert!(world.grant(100..102));
    let record = |world: &World, i: usize| world.get(ships[i]).unwrap().record(world.tick());
    assert!(record(&world, 0).is_ok());
    for h in ships {
        world.edit(h, &away(&[[64, 0, 0]])).unwrap().unwrap();
    }
    assert_eq!([0, 1].map(|i| record(&world, i)), [Err(Unsettled); 2]);
    let back = Block {
        at: [64, 0, 0],
        material: 1,
    };
    world.edit(ships[0], &[back]).unwrap().unwrap();
    assert_eq!(record(&world, 0), Err(Unsettled));
    world.step().unwrap();
    assert_eq!(ids(&world), [(1, 129), (2, 64), (100, 64)]);
    assert!([0, 1].iter().all(|&i| record(&world, i).is_ok()));
    // Hits count, misses do not, and neither does a load.
    world.hit(ships[0], &[[300, 0, 0]]);
    let load = Load {
        key: 1,
        at: DVec3::ZERO,
        on: [0; 3],
        kg: 5.0,
        own: [0.0; 6],
    };
    assert!(world.get_mut(ships[0]).unwrap().set_load(load));
    assert!(record(&world, 0).is_ok());
    world.hit(ships[0], &[[0, 0, 0]]);
    assert_eq!(record(&world, 0), Err(Unsettled));
    world.park(ships[0]).unwrap();
    assert!(world.parked(1).unwrap().record(0).is_ok());
}

/// A block that is changed and changed back leaves the same ship, but until the step it cannot be stored, so the hash
/// tells it from one that nobody touched. After the step they are the same. Breaking blocks directly looks at once.
#[test]
fn the_hash_knows_who_can_be_stored() {
    let mut worlds = [0; 2].map(|_| {
        let mut world = space(1);
        world.grant(100..200);
        let ship = body(cells([0; 3], [8, 4, 4]), DVec3::ZERO);
        world.insert(1, ship).unwrap();
        world.step().unwrap();
        world
    });
    let h = worlds[0].bodies().next().unwrap().0;
    let hashes = |w: &[World; 2]| w.each_ref().map(World::state_hash);
    let stores = |w: &World| w.get(h).unwrap().record(0).is_ok();
    let [a, b] = hashes(&worlds);
    assert_eq!(a, b);
    for material in [2, 1] {
        let at = [3, 3, 3];
        let one = Block { at, material };
        worlds[0].edit(h, &[one]).unwrap().unwrap();
    }
    assert_eq!(worlds.each_ref().map(stores), [false, true]);
    let [a, b] = hashes(&worlds);
    assert_ne!(a, b);
    worlds.iter_mut().for_each(|w| w.step().unwrap());
    assert_eq!(worlds.each_ref().map(stores), [true, true]);
    let [a, b] = hashes(&worlds);
    assert_eq!(a, b);
    worlds[0].break_blocks(h, &[[3, 3, 3]]).unwrap();
    assert!(stores(&worlds[0]));
}

/// Middle and own inertia of solid cubes of the same weight, block by block.
fn spread(cells: &[[i32; 3]], kg: f64) -> (DVec3, DMat3) {
    let at = |c: &[i32; 3]| DVec3::from_array(c.map(|v| f64::from(v) + 0.5));
    let middle = cells.iter().map(at).sum::<DVec3>() / cells.len() as f64;
    let mut own = DMat3::ZERO;
    for c in cells {
        let r = at(c) - middle;
        let outer = DMat3::from_cols(r * r.x, r * r.y, r * r.z);
        own += DMat3::from_diagonal(DVec3::splat(r.length_squared() + 1.0 / 6.0)) - outer;
    }
    (middle, own * kg)
}

fn six(m: DMat3) -> [f64; 6] {
    [
        m.x_axis.x, m.y_axis.y, m.z_axis.z, m.x_axis.y, m.y_axis.z, m.z_axis.x,
    ]
}

fn close(a: DMat3, b: DMat3, share: f64) -> bool {
    let most = b.x_axis.x.max(b.y_axis.y).max(b.z_axis.z) * share;
    (a - b).to_cols_array().iter().all(|v| v.abs() <= most)
}

/// What leaves the hull as a load weighs, balances and turns as it did as blocks, in every entry of the inertia. Turned
/// by a quarter it does so too, compared with a ship that is built that way.
#[test]
fn a_turret_and_a_petal_turn_like_their_blocks() {
    let kg = f64::from(palette().kg[1]);
    // A wide disc on a narrow foot, with a long barrel at one side. It turns around the middle of the foot.
    let foot = cells([15, 0, 15], [3, 1, 3]);
    let mut turret = cells([0, 1, 0], [33, 1, 33]);
    turret.extend(cells([20, 2, 5], [2, 2, 40]));
    // The plate alone, which has no such side.
    let plate = cells([0, 1, 0], [33, 1, 33]);
    let deck = cells([0; 3], [60, 3, 30]);
    let petal = cells([10, 3, 15], [33, 20, 1]);
    let y = |[x, y, z]: [i32; 3]| [16 + (z - 16), y, 16 - (x - 16)];
    // It lies down on the deck, around the edge of cells that its lowest row stands on.
    let x = |[x, y, z]: [i32; 3]| [x, 3 + (15 - z), 15 + (y - 3)];
    let up = DQuat::from_rotation_y(std::f64::consts::FRAC_PI_2);
    let down = DQuat::from_rotation_x(std::f64::consts::FRAC_PI_2);
    type Turn<'a> = &'a dyn Fn([i32; 3]) -> [i32; 3];
    let cases: [(&[_], &[_], _, Turn, _); 3] = [
        (&foot, &plate, [16, 0, 16], &y, up),
        (&foot, &turret, [16, 0, 16], &y, up),
        (&deck, &petal, [26, 2, 15], &x, down),
    ];
    for (i, (hull, moves, on, turn, by)) in cases.into_iter().enumerate() {
        // The ship lies askew in the world.
        let askew = DQuat::from_euler(glam::EulerRot::XYZ, 0.3, -1.1, 2.0);
        let launch = |moving: &[[i32; 3]]| {
            let block = |&at: &[i32; 3]| Block { at, material: 1 };
            let all: Vec<_> = hull.iter().chain(moving).map(block).collect();
            // With room for it however it is turned.
            let hull = Hull::build_in([[-32; 3], [64; 3]], &all, palette()).unwrap();
            let mut ship = Box::new(Body::new(
                hull,
                DVec3::new(30.0, -20.0, 10.0),
                DQuat::IDENTITY,
            ));
            (ship.rot, ship.spin) = (askew, DVec3::new(0.02, 0.01, -0.03));
            let mut world = space(1);
            let h = world.insert(1, ship).unwrap();
            (world, h)
        };
        let told = |world: &mut World, h| {
            let b = world.get_mut(h).unwrap();
            (b.mass(), b.world_inertia(), b.body().centre(), b.spin)
        };
        let (mut world, h) = launch(moves);
        let (mass, inertia, centre, spin) = told(&mut world, h);
        let (middle, own) = spread(moves, kg);
        let load = |at, own, kg| Load {
            key: 3,
            at,
            on,
            kg,
            own: six(own),
        };
        let weight = kg * moves.len() as f64;
        world
            .change(h, &away(moves), &[load(middle, own, weight)], &[])
            .unwrap()
            .unwrap();
        let out = told(&mut world, h);
        assert_eq!((out.0, out.3), (mass, spin), "{i}");
        assert!((out.2 - centre).length() < 1e-12, "{i}");
        assert!(close(out.1, inertia, 1e-11), "{i}: {} {inertia}", out.1);
        // A point instead would be far off, so this would tell.
        world
            .change(h, &[], &[load(middle, DMat3::ZERO, weight)], &[])
            .unwrap()
            .unwrap();
        assert!(!close(told(&mut world, h).1, inertia, 0.01), "{i}");

        let turned: Vec<_> = moves.iter().map(|&c| turn(c)).collect();
        let (mut twin, t) = launch(&turned);
        let should = told(&mut twin, t);
        let r = DMat3::from_quat(by);
        let own = r * own * r.transpose();
        let middle = spread(&turned, kg).0;
        world
            .change(h, &[], &[load(middle, own, weight)], &[])
            .unwrap()
            .unwrap();
        let now = told(&mut world, h);
        assert_eq!(now.0, should.0);
        assert!((now.2 - should.2).length() < 1e-12, "{i}");
        assert!(close(now.1, should.1, 1e-11), "{i}: {} {}", now.1, should.1);
        // Back as blocks it is that ship.
        let blocks: Vec<_> = turned.iter().map(|&at| Block { at, material: 1 }).collect();
        world
            .change(h, &blocks, &[load(middle, DMat3::ZERO, 0.0)], &[])
            .unwrap()
            .unwrap();
        assert_eq!(told(&mut world, h).1, should.1, "{i}");
    }
}

/// How hard a load is to turn is stored with it by the host, is in the hash and goes with the part that carries it.
#[test]
fn the_inertia_of_a_load_is_part_of_it() {
    let kg = f64::from(palette().kg[1]);
    let (middle, own) = spread(&cells([0, 9, 0], [20, 1, 5]), kg);
    let load = |own: DMat3| Load {
        key: 3,
        at: middle,
        on: [1, 1, 1],
        kg: 100.0 * kg,
        own: six(own),
    };
    let mut all = cells([0; 3], [4; 3]);
    all.extend(cells([4, 0, 0], [4, 1, 1]));
    all.extend(cells([8, 0, 0], [6, 6, 6]));
    let mut world = space(1);
    let h = world.insert(7, body(all, DVec3::ZERO)).unwrap();
    world.grant(100..200);
    let before = mark(world.get(h).unwrap());
    world
        .change(h, &[], &[load(own * 0.5)], &[])
        .unwrap()
        .unwrap();
    let half = mark(world.get(h).unwrap());
    world.change(h, &[], &[load(own)], &[]).unwrap().unwrap();
    let whole = mark(world.get(h).unwrap());
    assert!(before != half && half != whole);
    world
        .edit(h, &away(&cells([4, 0, 0], [4, 1, 1])))
        .unwrap()
        .unwrap();
    world.step().unwrap();
    let part = world.wreckage.splits[0].1[0];
    assert_eq!(world.get(part).unwrap().loads(), [load(own)]);
    let inertia = world.get_mut(part).unwrap().world_inertia();
    assert!(inertia.x_axis.x > own.x_axis.x);

    let mut again = restored(&world, 200);
    for (_, b) in world.bodies() {
        let (a, _) = again.bodies().find(|a| a.1.id() == b.id()).unwrap();
        assert_eq!(mark(again.get(a).unwrap()), mark(b));
        let now = again.get_mut(a).unwrap().world_inertia();
        assert!(b.id() != 100 || now == inertia);
    }
    let b = world.get(part).unwrap();
    let hull = || Hull::build_in(b.hull().room(), &b.hull().block_list(), palette()).unwrap();
    let record = b.record(world.tick()).unwrap();
    assert!(record.restore(hull(), b.loads()).is_ok());
    assert!(record.restore(hull(), &[load(own * 0.5)]).is_err());
    assert!(record.restore_anyway(hull(), &[load(-own)]).is_err());
}

/// Some weights in some places are always taken, however they are turned, also when they lie on a line. What no
/// weights could give never is.
#[test]
fn only_real_bodies_are_loads() {
    let mut roll = dice(5);
    let mut ship = body(cells([0; 3], [2; 3]), DVec3::ZERO);
    let mut take = |kg: f64, own: [f64; 6]| {
        let at = DVec3::new(1.5, 0.5, 0.5);
        let load = Load {
            key: 1,
            at,
            on: [1, 0, 0],
            kg,
            own,
        };
        let before = mark(&ship);
        let taken = ship.set_load(load);
        assert!(taken || mark(&ship) == before);
        let finite = ship.world_inertia().is_finite() && ship.is_finite();
        assert!(finite, "{own:?}");
        taken
    };
    let (mut flat, mut refused) = (0, 0);
    for i in 0..20_000 {
        let some = |roll: &mut dyn FnMut(i32) -> i32| f64::from(roll(2001) - 1000) / 1000.0;
        let turn =
            DQuat::from_xyzw(some(&mut roll), some(&mut roll), some(&mut roll), 1.01).normalize();
        let count = 1 + roll(5);
        let size = 10f64.powi(roll(6) - 3);
        // The spread along three axes, from weights that may all lie on one or in a plane.
        let mut spread = DMat3::ZERO;
        let mut kg = 0.0;
        for _ in 0..count {
            let mut p = DVec3::new(some(&mut roll), some(&mut roll), some(&mut roll)) * size;
            p.y *= f64::from(i % 3 / 2);
            p.z *= f64::from((i % 3 + 1) / 2);
            let one = 10f64.powi(roll(9) - 3);
            kg += one;
            spread += DMat3::from_cols(p * p.x, p * p.y, p * p.z) * one;
        }
        let trace = |m: DMat3| m.x_axis.x + m.y_axis.y + m.z_axis.z;
        if trace(spread) == 0.0 {
            continue;
        }
        let r = DMat3::from_quat(turn);
        let own = |s: DMat3| {
            let s = r * s * r.transpose();
            six(DMat3::from_diagonal(DVec3::splat(trace(s))) - s)
        };
        assert!(take(kg, own(spread)), "{i}: {spread}");
        flat += (i % 3 < 2) as u32;
        // Less than nothing along one axis.
        let axis = roll(3) as usize;
        let mut less = spread;
        less.col_mut(axis)[axis] -= spread.col(axis)[axis] + trace(spread) * 1e-6;
        assert!(!take(kg, own(less)), "{i}: {less}");
        refused += 1;
    }
    assert!(flat > 5000 && refused > 10_000, "{flat} {refused}");
    let good = [2.0, 3.0, 4.0, 0.1, -0.1, 0.2];
    assert!(take(1.0, good));
    for (i, bad) in [f64::NAN, f64::INFINITY, -1.0, 1e300, 9.0]
        .into_iter()
        .enumerate()
    {
        // Beside the diagonal less than nothing is fine.
        for k in 0..if bad == -1.0 { 3 } else { 6 } {
            let mut own = good;
            own[k] = bad;
            assert!(!take(1.0, own), "{i} {k}");
        }
    }
    // As far out as a ship can be, and not a bit farther. Nothing that weighs nothing is hard to turn.
    let far = 1280.0f64.powi(2);
    assert!(take(2.0, [2.0 * far, 2.0 * far, 0.0, 0.0, 0.0, 0.0]));
    assert!(!take(2.0, [2.1 * far, 2.1 * far, 0.0, 0.0, 0.0, 0.0]));
    assert!(!take(0.0, good) && take(0.0, [0.0; 6]));
}

/// A petal that opens leaves the hull and is a load while it swings out and back. Weight and middle stay where they
/// are when it changes from one to the other, and after a hundred times everything is as in the beginning.
#[test]
fn a_petal_that_opens_and_closes_leaves_no_trace() {
    let deck = cells([0; 3], [60, 3, 30]);
    let petal = cells([10, 3, 15], [33, 20, 1]);
    let all: Vec<_> = deck.iter().chain(&petal).copied().collect();
    let closed: Vec<_> = petal.iter().map(|&at| Block { at, material: 1 }).collect();
    let open = away(&petal);
    let kg = palette().kg[1] as f64 * petal.len() as f64;
    let own = spread(&petal, palette().kg[1] as f64).1;
    let (hinge, middle) = (DVec3::new(26.5, 3.0, 15.5), DVec3::new(26.5, 13.0, 15.5));
    let load = |at: DVec3, kg: f64, angle: f64| {
        let r = DMat3::from_rotation_x(angle);
        let own = r * own * r.transpose() * f64::from(kg > 0.0);
        Load {
            key: 5,
            at,
            on: [26, 2, 15],
            kg,
            own: six(own),
        }
    };
    // One flies straight on, one turns around all axes, and each has a twin that never opens.
    for spin in [DVec3::ZERO, DVec3::new(0.03, 0.05, -0.02)] {
        let [mut world, mut twin] = [0; 2].map(|_| {
            let mut ship = body(all.iter().copied(), DVec3::new(1000.0, 500.0, -300.0));
            (ship.vel, ship.spin) = (DVec3::new(12.0, -3.0, 5.0), spin);
            let mut world = space(1);
            world.insert(1, ship).unwrap();
            world
        });
        let h = world.bodies().next().unwrap().0;
        let told = |world: &World| {
            let b = world.get(h).unwrap();
            (
                b.mass(),
                b.centre(),
                b.vel,
                b.spin,
                b.host_to_world(DVec3::ZERO),
            )
        };
        let start = told(&world);
        let mut most = 0.0f64;
        for round in 0..100 {
            let before = told(&world);
            let same = |world: &World| {
                let now = told(world);
                assert_eq!((now.0, now.3), (before.0, before.3), "weight and spin");
                assert!((now.1 - before.1).length() < 1e-12, "{round}");
                assert!((now.2 - before.2).length() < 1e-12, "{round}");
                assert!((now.4 - before.4).length() < 1e-9, "{round}");
            };
            let done = world.change(h, &open, &[load(middle, kg, 0.0)], &[]);
            done.unwrap().unwrap();
            same(&world);
            // Out and back again.
            for step in 0..=10 {
                let angle = f64::from(step.min(10 - step)) * 0.3;
                let arm = DQuat::from_rotation_x(angle) * (middle - hinge);
                let done = world.change(h, &[], &[load(hinge + arm, kg, angle)], &[]);
                done.unwrap().unwrap();
                most = most.max((told(&world).1 - before.1).length());
                world.step().unwrap();
                twin.step().unwrap();
                assert_eq!(told(&world).0, start.0);
                assert!(world.wreckage.splits.is_empty());
                if step < 10 {
                    continue;
                }
                let back = told(&world);
                let done = world.change(h, &closed, &[load(middle, 0.0, 0.0)], &[]);
                done.unwrap().unwrap();
                let now = told(&world);
                assert_eq!((now.0, now.1, now.3), (start.0, start.1, back.3));
            }
        }
        assert!(most > 0.5, "the middle moved while it was out: {most}");
        let [now, twin] = [&world, &twin].map(told);
        assert!(world.get(h).unwrap().loads().is_empty());
        if spin == DVec3::ZERO {
            assert_eq!(now.3, DVec3::ZERO);
            assert!((now.2 - twin.2).length() < 1e-12 && (now.4 - twin.4).length() < 1e-9);
        } else {
            println!("spin {} twin {}", now.3, twin.3);
            assert!((now.3.length() - twin.3.length()).abs() < 0.05 * twin.3.length());
        }
    }
}

// ---- What hangs on a block.

/// Two boxes with a rod between them, a plate of 6 by 6 in front of the small one, and one that spans the rod
/// and touches both boxes. The first hangs on `[9, 4, 6]`, the other on `[2, 2, 3]`.
fn plated() -> (World, SlotHandle, [Vec<[i32; 3]>; 2]) {
    let mut all = cells([0; 3], [4, 4, 4]);
    all.extend(cells([4, 0, 0], [4, 1, 1]));
    all.extend(cells([8, 0, 0], [6, 6, 6]));
    let mut plates = [cells([8, 0, 6], [6, 6, 1]), cells([2, 1, 4], [6, 2, 1])];
    all.extend(plates.concat());
    plates.iter_mut().for_each(|p| p.sort_unstable());
    let mut world = space(1);
    let mut ship = body(all, DVec3::ZERO);
    ship.vel = DVec3::new(1.0, 2.0, 3.0);
    ship.spin = DVec3::new(0.1, 0.0, 0.2);
    let h = world.insert(7, ship).unwrap();
    assert!(world.grant(100..200));
    let ties = [tie(1, [9, 4, 5], &plates[0]), tie(2, [2, 2, 3], &plates[1])];
    world.change(h, &[], &[], &ties).unwrap().unwrap();
    (world, h, plates)
}

fn tie(key: u64, to: [i32; 3], cells: &[[i32; 3]]) -> Tie<'_> {
    let to = Some(to);
    Tie { key, to, cells }
}

fn no_tie(key: u64) -> Tie<'static> {
    let (to, cells) = (None, &[][..]);
    Tie { key, to, cells }
}

/// Ties that fell in the newest step: ship, key and cells.
fn fell(world: &World) -> Vec<(SlotHandle, u64, Vec<[i32; 3]>)> {
    let sorted = |blocks: &Vec<Block>| {
        let mut cells: Vec<_> = blocks.iter().map(|b| b.at).collect();
        cells.sort_unstable();
        cells
    };
    let fallen = world.wreckage.fallen.iter();
    fallen.map(|(h, key, b)| (*h, *key, sorted(b))).collect()
}

#[test]
fn a_plate_falls_with_its_block_in_the_same_step() {
    for shot in [false, true] {
        let (mut world, h, plates) = plated();
        world.step().unwrap();
        assert_eq!((ids(&world), fell(&world)), (vec![(7, 332)], vec![]));
        if shot {
            let broken = world.hit(h, &[[9, 4, 5]]);
            assert_eq!((broken.removed.len(), broken.debris.len()), (1, 0));
        } else {
            world.edit(h, &away(&[[9, 4, 5]])).unwrap().unwrap();
        }
        let speed = world.get(h).unwrap().vel;
        world.step().unwrap();
        assert_eq!(fell(&world), [(h, 1, plates[0].clone())]);
        assert_eq!(ids(&world), [(7, 332 - 1 - 36)]);
        assert!(world.wreckage.debris.is_empty() && world.wreckage.splits.is_empty());
        let ship = world.get(h).unwrap();
        // It weighs what is left, and what fell took its share of the motion along.
        let anew = Hull::build(&ship.hull().block_list(), palette()).unwrap();
        assert_eq!(
            ship.mass(),
            Body::new(anew, DVec3::ZERO, DQuat::IDENTITY).mass()
        );
        assert!((ship.vel - speed).length() < 2.0, "{} {speed}", ship.vel);
        world.step().unwrap();
        assert_eq!(fell(&world), []);
    }
}

/// The plate over the rod touches both boxes, and still they part when the rod goes. Each takes its own plate.
#[test]
fn a_plate_holds_nothing_together() {
    let (mut world, h, plates) = plated();
    world
        .edit(h, &away(&cells([4, 0, 0], [4, 1, 1])))
        .unwrap()
        .unwrap();
    world.step().unwrap();
    assert_eq!(ids(&world), [(7, 216 + 36), (100, 64 + 12)]);
    assert_eq!(fell(&world), []);
    let part = world.wreckage.splits[0].1[0];
    let ties = |world: &World, h| world.get(h).unwrap().hull().ties().collect::<Vec<_>>();
    assert_eq!(ties(&world, h), [(1, [9, 4, 5])]);
    assert_eq!(ties(&world, part), [(2, [2, 2, 3])]);
    // It still falls there, under the same key.
    world.hit(part, &[[2, 2, 3]]);
    world.step().unwrap();
    assert_eq!(fell(&world), [(part, 2, plates[1].clone())]);
}

/// Another block in the cell, or another cell for the tie, keeps the plate, in any order within the tick.
#[test]
fn a_plate_stays_if_it_gets_a_hold_in_time() {
    let gone = away(&[[9, 4, 5]]);
    let back = [Block {
        at: [9, 4, 5],
        material: 2,
    }];
    for way in 0..5 {
        let (mut world, h, plates) = plated();
        let other = [tie(1, [10, 4, 5], &plates[0])];
        let mut go =
            |blocks: &[Block], ties: &[Tie]| world.change(h, blocks, &[], ties).unwrap().unwrap();
        match way {
            0 => (go(&gone, &[]), go(&back, &[])).0,
            1 => go(&back, &[]),
            2 => (go(&gone, &[]), go(&[], &other)).0,
            3 => (go(&[], &other), go(&gone, &[])).0,
            _ => go(&gone, &other),
        }
        world.step().unwrap();
        assert_eq!(fell(&world), [], "{way}");
        let left = 332 - (way > 1) as u64;
        assert_eq!(ids(&world), [(7, left)], "{way}");
    }
    // One tick too late it can still be set again under the same key.
    let (mut world, h, plates) = plated();
    world.edit(h, &gone).unwrap().unwrap();
    world.step().unwrap();
    let blocks: Vec<Block> = plates[0]
        .iter()
        .map(|&at| Block { at, material: 1 })
        .collect();
    let other = [tie(1, [10, 4, 5], &plates[0])];
    world.change(h, &blocks, &[], &other).unwrap().unwrap();
    world.step().unwrap();
    assert_eq!((ids(&world), fell(&world)), (vec![(7, 331)], vec![]));
}

/// Nothing of a change happens if one of its ties cannot be. An end to a tie always can.
#[test]
fn a_tie_that_cannot_be_is_refused() {
    let (mut world, h, plates) = plated();
    let before = mark(world.get(h).unwrap());
    let new = [Block {
        at: [0, 0, 0],
        material: 0,
    }];
    let one = [[13, 5, 0]];
    let (air, hung) = ([[7, 5, 5]], [plates[0][3]]);
    for (bad, at) in [
        (tie(3, air[0], &one), air[0]),
        (tie(3, [8, 0, 0], &air), air[0]),
        (tie(3, [0, 0, 0], &one), [0, 0, 0]),
        (tie(3, hung[0], &one), hung[0]),
        (tie(3, one[0], &one), one[0]),
        (tie(3, [8, 0, 0], &[[2, 2, 3]]), [2, 2, 3]),
        (tie(3, [i32::MAX; 3], &one), [i32::MAX; 3]),
        (tie(3, [8, 0, 0], &[[i32::MIN; 3]]), [i32::MIN; 3]),
    ] {
        let refused = world.change(h, &new, &[], &[bad]).unwrap().unwrap_err();
        assert_eq!(refused, [(at, hearthcrag::hull::Refused::BadTie)]);
        assert_eq!(mark(world.get(h).unwrap()), before);
    }
    let ends = [no_tie(9), no_tie(1)];
    world.change(h, &[], &[], &ends).unwrap().unwrap();
    // It is hull now, and nothing falls with its block.
    world.hit(h, &[[9, 4, 5]]);
    world.step().unwrap();
    assert_eq!((ids(&world), fell(&world)), (vec![(7, 331)], vec![]));
}

/// A plate whose neighbours have all of its blocks, or that lost its own, still hangs on its block. When that goes
/// it is told, once, also on a part, on a ship that was stored, and on a fragment.
#[test]
fn a_plate_without_blocks_is_told_once() {
    let mut told = 0;
    for way in 0..5 {
        let (mut world, mut h, plates) = plated();
        let bare = |to| tie(5, to, &[]);
        let mut on = [9, 4, 5];
        match way {
            // It never had any, or its neighbour took them.
            0 => world.change(h, &[], &[], &[bare(on)]).unwrap().unwrap(),
            1 => {
                let ties = [tie(5, on, &plates[0]), tie(1, [10, 4, 5], &plates[0])];
                world.change(h, &[], &[], &ties).unwrap().unwrap();
            }
            // They were shot away one after the other.
            2 => {
                let own = [tie(5, on, &plates[0][..3])];
                world.change(h, &[], &[], &own).unwrap().unwrap();
                for c in &plates[0][..3] {
                    world.hit(h, &[*c]);
                    world.step().unwrap();
                    assert_eq!(fell(&world), []);
                }
            }
            // It leaves with a part, or with a fragment.
            _ => {
                on = [3, 3, 3];
                world.change(h, &[], &[], &[bare(on)]).unwrap().unwrap();
                let mut gone = cells([4, 0, 0], [4, 1, 1]);
                if way == 4 {
                    gone.extend(cells([0, 0, 0], [4, 4, 2]));
                }
                world.hit(h, &gone);
                world.step().unwrap();
                if way == 4 {
                    assert_eq!(ids(&world), [(7, 216 + 36)]);
                    let keys: Vec<_> = fell(&world).iter().map(|f| (f.1, f.2.len())).collect();
                    assert_eq!(keys, [(2, 12), (5, 0)]);
                    world.step().unwrap();
                    assert_eq!(fell(&world), []);
                    told += 1;
                    continue;
                }
                h = world.wreckage.splits[0].1[0];
            }
        }
        world.step().unwrap();
        assert_eq!(fell(&world), [], "{way}");
        // The same once more as a host brings it back.
        let id = world.get(h).unwrap().id();
        let ties: Vec<_> = world.get(h).unwrap().hull().ties().collect();
        assert!(ties.contains(&(5, on)), "{way}");
        let mut again = restored(&world, 200);
        let a = again.bodies().find(|b| b.1.id() == id).unwrap().0;
        again.change(a, &[], &[], &[bare(on)]).unwrap().unwrap();
        for (world, h) in [(&mut world, h), (&mut again, a)] {
            let before = world.get(h).unwrap().hull().blocks();
            world.hit(h, &[on]);
            world.step().unwrap();
            let bare: Vec<_> = fell(world).into_iter().filter(|f| f.1 == 5).collect();
            assert_eq!(bare, [(h, 5, vec![])], "{way}");
            let others: usize = fell(world).iter().map(|f| f.2.len()).sum();
            let left = world.get(h).unwrap().hull().blocks();
            assert_eq!(left, before - 1 - others as u64, "{way}");
            world.step().unwrap();
            assert_eq!(fell(world), [], "{way}");
            told += 1;
        }
    }
    assert_eq!(told, 9);
}

/// A plate of two ties: the cells they share go with the one that named them last.
#[test]
fn a_shared_block_belongs_to_the_last_tie() {
    for last in [1, 2] {
        let mut all = cells([0; 3], [9, 4, 4]);
        let (left, right) = (cells([0, 4, 0], [5, 1, 4]), cells([4, 4, 0], [5, 1, 4]));
        all.extend(cells([0, 4, 0], [9, 1, 4]));
        let mut world = space(1);
        let h = world.insert(7, body(all, DVec3::ZERO)).unwrap();
        let mut ties = [tie(1, [1, 3, 1], &left), tie(2, [7, 3, 1], &right)];
        if last == 1 {
            ties.reverse();
        }
        world.change(h, &[], &[], &ties).unwrap().unwrap();
        world.hit(h, &[[1, 3, 1]]);
        world.step().unwrap();
        let count = if last == 1 { 20 } else { 16 };
        assert_eq!(fell(&world)[0].2.len(), count);
        assert_eq!(ids(&world), [(7, 180 - 1 - count as u64)]);
    }
}

/// The last blocks of a ship are debris, those that hung on it too. And a ship can be put away right after a hit.
#[test]
fn what_hangs_on_a_ship_that_ends() {
    let launch = || {
        let mut world = space(1);
        let all = [cells([0; 3], [5, 1, 1]), cells([0, 1, 0], [5, 1, 1])].concat();
        let h = world.insert(7, body(all.clone(), DVec3::ZERO)).unwrap();
        let ties = [tie(1, [0, 0, 0], &all[5..])];
        world.change(h, &[], &[], &ties).unwrap().unwrap();
        (world, h)
    };
    let (mut world, h) = launch();
    let broken = world.hit(h, &[[4, 0, 0], [3, 0, 0], [2, 0, 0]]);
    assert_eq!((broken.gone, broken.debris.len()), (true, 7));
    world.step().unwrap();
    assert_eq!(fell(&world), []);
    // Here so little is left only once the plate is off.
    let (mut world, h) = launch();
    assert!(!world.hit(h, &[[0, 0, 0]]).gone);
    world.step().unwrap();
    assert_eq!(fell(&world)[0].2.len(), 5);
    assert_eq!(world.wreckage.gone, [(h, 7)]);
    assert_eq!(world.wreckage.debris.len(), 4);
    assert_eq!(ids(&world), []);

    let (mut world, h, _) = plated();
    world.hit(h, &[[9, 4, 5]]);
    assert_eq!(world.park(h), Some(7));
    assert_eq!(fell(&world).len(), 1);
}

/// The hash tells ships apart that will break in different ways, and a stored ship that got its ties again goes
/// on as before.
#[test]
fn ties_are_in_the_hash_and_survive_a_save() {
    let (mut world, _, plates) = plated();
    let (mut other, o, _) = plated();
    let hash = |w: &World| w.bodies().map(|b| mark(b.1)).collect::<Vec<_>>();
    assert_eq!(hash(&world), hash(&other));
    other
        .change(o, &[], &[], &[tie(1, [10, 4, 5], &plates[0])])
        .unwrap()
        .unwrap();
    assert_ne!(hash(&world), hash(&other));
    world.step().unwrap();
    let mut again = restored(&world, 200);
    let a = again.bodies().next().unwrap().0;
    let ties = [tie(2, [2, 2, 3], &plates[1]), tie(1, [9, 4, 5], &plates[0])];
    again.change(a, &[], &[], &ties).unwrap().unwrap();
    for world in [&mut world, &mut again] {
        let h = world.bodies().next().unwrap().0;
        world.step().unwrap();
        world.hit(h, &[[9, 4, 5], [5, 0, 0]]);
        world.step().unwrap();
    }
    assert_eq!(ids(&world), ids(&again));
    assert_eq!(fell(&world).len(), 1);
    let marks = |w: &World| w.bodies().map(|b| mark(b.1)).collect::<Vec<_>>();
    assert_eq!(marks(&world), marks(&again));
}

/// What damage loosens is damage, also when it only falls ticks later or after a save. What an edit loosens is not,
/// whatever hangs on the block.
#[test]
fn only_damage_ends_a_small_ship() {
    let rod = |n: i32, ties: &[Tie]| {
        let mut world = space(1);
        let h = world
            .insert(7, body(cells([0; 3], [n, 1, 1]), DVec3::ZERO))
            .unwrap();
        world.change(h, &[], &[], ties).unwrap().unwrap();
        world.step().unwrap();
        (world, h)
    };
    let two = [[8, 0, 0], [9, 0, 0]];
    for mined in [false, true] {
        let take = |world: &mut World, h, c: [i32; 3]| {
            if mined {
                world.edit(h, &away(&[c])).unwrap().unwrap();
            } else {
                world.hit(h, &[c]);
            }
        };
        // Seven are left once the plate is off.
        for parked in [false, true] {
            let (mut world, h) = rod(10, &[tie(1, [7, 0, 0], &two)]);
            take(&mut world, h, [7, 0, 0]);
            if parked {
                assert_eq!(world.park(h), mined.then_some(7));
            } else {
                world.step().unwrap();
            }
            assert_eq!(fell(&world), [(h, 1, two.to_vec())]);
            let gone: &[_] = if mined { &[] } else { &[(h, 7)] };
            assert_eq!(world.wreckage.gone, gone);
            assert_eq!(world.wreckage.debris.len(), if mined { 0 } else { 7 });
        }
        // Without blocks a tie takes nothing, and mining leaves seven.
        let (mut world, h) = rod(8, &[tie(1, [7, 0, 0], &[])]);
        take(&mut world, h, [7, 0, 0]);
        world.step().unwrap();
        assert_eq!(ids(&world), if mined { vec![(7, 7)] } else { vec![] });
        assert_eq!(fell(&world).len(), mined as usize);
        // A cut that has to wait for ids, and over a save, still knows what made it.
        let (mut world, h) = rod(15, &[]);
        take(&mut world, h, [7, 0, 0]);
        world.step().unwrap();
        assert_eq!(ids(&world), [(7, 14)]);
        let mut again = restored(&world, 0);
        for world in [&mut world, &mut again] {
            assert!(world.grant(100..200));
            world.step().unwrap();
            assert_eq!(ids(world), if mined { vec![(7, 7)] } else { vec![] });
            let lost = if mined { 7 } else { 14 };
            assert_eq!(world.wreckage.debris.len(), lost);
        }
    }
}

/// Both halves of a ship that was broken up count as damaged until the step, whichever keeps the name.
#[test]
fn both_halves_of_a_break_were_damaged() {
    for steps in [false, true] {
        let mut world = space(1);
        let h = world
            .insert(7, body(cells([0; 3], [129, 1, 1]), DVec3::ZERO))
            .unwrap();
        assert!(world.grant(100..200));
        let part = world.break_blocks(h, &[[64, 0, 0]]).unwrap().severed[0];
        if steps {
            world.step().unwrap();
        }
        for h in [h, part] {
            // Mined down to seven in a row and one apart, which falls off.
            let list = world.get(h).unwrap().hull().block_list();
            let mut all: Vec<_> = list.iter().map(|b| b.at).collect();
            all.sort_unstable();
            let gone: Vec<_> = (7..64).filter(|i| *i != 8).map(|i| all[i]).collect();
            world.edit(h, &away(&gone)).unwrap().unwrap();
        }
        world.step().unwrap();
        // What was settled by a step before is no damage any more.
        let left = if steps {
            vec![(7, 7), (100, 7)]
        } else {
            vec![]
        };
        assert_eq!(ids(&world), left);
    }
}

/// A small ship as a slow model has it: its blocks, each with the tie it hangs on, and where the ties hang.
#[derive(Clone, Default)]
struct Slow {
    blocks: BTreeMap<[i32; 3], Option<u64>>,
    ties: BTreeMap<u64, [i32; 3]>,
    /// Damage came before, and something may still fall for it.
    hurt: bool,
}

/// What became of it: ties that fell with their cells, debris, and whether it ended.
#[derive(Clone, Debug, Default, PartialEq)]
struct End {
    fallen: BTreeMap<u64, Vec<[i32; 3]>>,
    debris: BTreeSet<[i32; 3]>,
    gone: bool,
}

impl Slow {
    fn frame(&self) -> BTreeSet<[i32; 3]> {
        let holds = self.blocks.iter().filter(|b| b.1.is_none());
        holds.map(|b| *b.0).collect()
    }

    fn drop_ties(&mut self, lost: impl Fn(&[i32; 3]) -> bool, end: &mut End) {
        let keys: Vec<u64> = self
            .ties
            .iter()
            .filter(|t| lost(t.1))
            .map(|t| *t.0)
            .collect();
        for key in keys {
            self.ties.remove(&key);
            let cells: Vec<_> = self
                .blocks
                .iter()
                .filter(|b| *b.1 == Some(key))
                .map(|b| *b.0)
                .collect();
            cells.iter().for_each(|c| _ = self.blocks.remove(c));
            end.fallen.insert(key, cells);
        }
    }

    /// Whatever hangs on nothing falls, then all but the largest piece. `worn` if damage took blocks just now.
    fn fall_apart(&mut self, splits: bool, mut worn: bool) -> End {
        let (mut end, before) = (End::default(), self.blocks.len());
        let frame = self.frame();
        self.drop_ties(|c| !frame.contains(c), &mut end);
        let mut all = pieces(&frame);
        if splits && all.len() > 1 {
            let low = |p: &BTreeSet<[i32; 3]>| p.iter().map(|c| (c[1], c[2], c[0])).min();
            all.sort_by_key(|p| (std::cmp::Reverse(p.len()), low(p)));
            for piece in all.drain(1..) {
                self.drop_ties(|c| piece.contains(c), &mut end);
                piece.iter().for_each(|c| _ = self.blocks.remove(c));
                end.debris.extend(piece);
            }
        }
        worn |= self.hurt && self.blocks.len() < before;
        if worn && self.blocks.len() < 8 {
            end.debris
                .extend(std::mem::take(&mut self.blocks).into_keys());
            end.gone = true;
        }
        // Everything hung on the last block that was mined.
        end.gone |= self.blocks.is_empty();
        end
    }
}

/// Small ships with plates are mined, shot, broken up, parked, stored and brought back, in any order, and ids come late.
/// They lose what a slow model says, in the same tick, and end only by damage. One that was brought back goes on
/// exactly as the first.
#[test]
fn small_ships_end_only_by_damage_whatever_happens() {
    let all = std::thread::scope(|scope| {
        let some = |i: u64| scope.spawn(move || (0..500).map(|n| mishaps(i * 500 + n)).collect());
        let all: Vec<_> = (0..8).map(some).collect();
        let all: Vec<Vec<[usize; 7]>> = all.into_iter().map(|t| t.join().unwrap()).collect();
        all.concat()
    });
    let sum: [usize; 7] = std::array::from_fn(|k| all.iter().map(|a| a[k]).sum());
    println!(
        "fell, ended in a step, by a hit, by parking, small ones alive, twins, twins that waited: {sum:?}"
    );
    let least = [2000, 100, 300, 20, 300, 2000, 100];
    assert!(sum.iter().zip(least).all(|(s, l)| *s > l), "{sum:?}");
}

fn mishaps(seed: u64) -> [usize; 7] {
    let mut roll = dice(seed + 31_000);
    let mut seen = [0; 7];
    let n = 9 + roll(14);
    let mut start: BTreeSet<_> = cells([0; 3], [n, 1, 1]).into_iter().collect();
    for _ in 0..roll(20) {
        let from = *start.iter().nth(roll(start.len() as i32) as usize).unwrap();
        let next = [from[0] + roll(2), from[1] + roll(2), from[2] + roll(2)];
        start.insert(next);
    }
    start = pieces(&start)
        .into_iter()
        .max_by_key(BTreeSet::len)
        .unwrap();
    let mut slow = Slow::default();
    slow.blocks.extend(start.iter().map(|&c| (c, None)));
    let mut world = space(1);
    world.insert(7, body(start, DVec3::ZERO)).unwrap();
    let mut worlds = vec![world];
    let granted_at = roll(8);
    for tick in 0..12 {
        let when = format!("seed {seed}, tick {tick}");
        if tick == granted_at {
            worlds.iter_mut().for_each(|w| assert!(w.grant(100..200)));
        }
        let splits = tick >= granted_at;
        for _ in 0..roll(4) {
            let list: Vec<_> = slow.blocks.keys().copied().collect();
            let mut some: Vec<_> = (0..1 + roll(2))
                .map(|_| list[roll(list.len() as i32) as usize])
                .collect();
            // Mostly what something hangs on.
            if roll(2) == 0 && !slow.ties.is_empty() {
                some = vec![
                    *slow
                        .ties
                        .values()
                        .nth(roll(slow.ties.len() as i32) as usize)
                        .unwrap(),
                ];
            }
            let mut end = End::default();
            let way = roll(6);
            match way {
                // Mined, or set again.
                0 | 1 => {
                    let material = u8::from(roll(4) == 0);
                    let mut then = slow.blocks.clone();
                    for c in &some {
                        let on = then.remove(c).flatten();
                        if material > 0 {
                            then.insert(*c, on);
                        }
                    }
                    let batch: Vec<_> = some.iter().map(|&at| Block { at, material }).collect();
                    for world in &mut worlds {
                        let h = world.bodies().next().unwrap().0;
                        assert_eq!(world.edit(h, &batch).unwrap().is_err(), then.is_empty());
                    }
                    if !then.is_empty() {
                        slow.blocks = then;
                    }
                    continue;
                }
                // A plate, perhaps without blocks.
                2 | 3 => {
                    let frame: Vec<_> = slow.frame().into_iter().collect();
                    let carries = |c: &[i32; 3]| slow.ties.values().any(|t| t == c);
                    let to = frame.get(roll(frame.len().max(1) as i32) as usize).copied();
                    let Some(to) = to else { continue };
                    let mut hung: Vec<_> = (0..roll(5))
                        .map(|_| list[roll(list.len() as i32) as usize])
                        .collect();
                    hung.retain(|c| *c != to && !carries(c));
                    let key = roll(3) as u64;
                    for on in slow.blocks.values_mut().filter(|on| **on == Some(key)) {
                        *on = None;
                    }
                    hung.iter()
                        .for_each(|c| _ = slow.blocks.insert(*c, Some(key)));
                    slow.ties.insert(key, to);
                    for world in &mut worlds {
                        let h = world.bodies().next().unwrap().0;
                        world
                            .change(h, &[], &[], &[tie(key, to, &hung)])
                            .unwrap()
                            .unwrap();
                    }
                    continue;
                }
                _ => {}
            }
            // Shot, or broken up at once. A miss changes nothing.
            if !some.iter().any(|c| slow.blocks.contains_key(c)) {
                continue;
            }
            some.iter().for_each(|c| _ = slow.blocks.remove(c));
            slow.hurt = true;
            if way == 5 {
                end = slow.fall_apart(splits, true);
            } else if slow.blocks.len() < 8 {
                end.gone = true;
                end.debris = std::mem::take(&mut slow.blocks).into_keys().collect();
            }
            for world in &mut worlds {
                let h = world.bodies().next().unwrap().0;
                let broken = if way == 5 {
                    world.break_blocks(h, &some).unwrap()
                } else {
                    world.hit(h, &some)
                };
                let told = End {
                    fallen: broken.fallen.iter().map(|f| (f.0, sorted(&f.1))).collect(),
                    debris: broken.debris.iter().map(|b| b.at).collect(),
                    gone: broken.gone,
                };
                assert_eq!(told, end, "{when}");
            }
            seen[0] += end.fallen.len();
            if end.gone {
                seen[2] += 1;
                return seen;
            }
        }
        // Then a step, or it is parked, perhaps for good, and comes back.
        let parks = roll(3) == 0;
        let end = slow.fall_apart(splits && !parks, false);
        for world in &mut worlds {
            let h = world.bodies().next().unwrap().0;
            let w = &world.wreckage;
            let old = if parks {
                [w.fallen.len(), w.debris.len(), w.gone.len()]
            } else {
                [0; 3]
            };
            if parks {
                assert_eq!(world.park(h).is_none(), end.gone, "{when}");
            } else {
                world.step().unwrap();
            }
            let w = &world.wreckage;
            let told = End {
                fallen: w.fallen[old[0]..]
                    .iter()
                    .map(|f| (f.1, sorted(&f.2)))
                    .collect(),
                debris: w.debris[old[1]..].iter().map(|b| b.1.at).collect(),
                gone: w.gone.len() > old[2],
            };
            assert_eq!(told, end, "{when}, parks {parks}");
        }
        seen[0] += end.fallen.len();
        if end.gone {
            seen[if parks { 3 } else { 1 }] += 1;
            return seen;
        }
        let look = |w: &World| -> (u64, Record, Hull, Vec<Load>) {
            let b = if parks {
                w.parked(7).unwrap()
            } else {
                w.bodies().next().unwrap().1
            };
            let hull = Hull::build_in(b.hull().room(), &b.hull().block_list(), palette()).unwrap();
            (
                mark(b),
                b.record(w.tick()).unwrap(),
                hull,
                b.loads().to_vec(),
            )
        };
        let (now, record, mut hull, loads) = look(&worlds[0]);
        let cells: BTreeSet<_> = hull.block_list().iter().map(|b| b.at).collect();
        assert!(cells.iter().eq(slow.blocks.keys()), "{when}");
        assert!(
            worlds.iter().all(|w| look(w).0 == now),
            "{when}: the twin is another ship"
        );
        // A look close by may leave a doubt where nothing is loose.
        assert!(pieces(&slow.frame()).len() < 2 || record.doubt != hearthcrag::hull::Doubt::None);
        slow.hurt &= record.doubt != hearthcrag::hull::Doubt::None;
        assert_eq!(record.hurt, slow.hurt, "{when}");
        seen[4] += (cells.len() < 8) as usize;
        if roll(3) == 0 {
            worlds.truncate(1);
            let hung: Vec<(u64, [i32; 3], Vec<_>)> = slow
                .ties
                .iter()
                .map(|(k, to)| {
                    (
                        *k,
                        *to,
                        slow.blocks
                            .iter()
                            .filter(|b| *b.1 == Some(*k))
                            .map(|b| *b.0)
                            .collect(),
                    )
                })
                .collect();
            let ties: Vec<_> = hung
                .iter()
                .map(|(k, to, cells)| tie(*k, *to, cells))
                .collect();
            hull.tie(&ties).unwrap();
            let bytes = record.to_bytes();
            let ship = Record::from_bytes(&bytes)
                .unwrap()
                .restore(hull, &loads)
                .unwrap();
            let mut twin = space(1);
            let h = twin.insert(7, ship).unwrap();
            if splits {
                assert!(twin.grant(100..200));
            }
            if parks {
                assert_eq!(twin.park(h), Some(7));
            }
            assert_eq!(look(&twin).0, now, "{when}: brought back as another ship");
            worlds.push(twin);
            seen[5] += 1;
            seen[6] += record.hurt as usize;
        }
        if parks {
            worlds.iter_mut().for_each(|w| _ = w.unpark(7).unwrap());
        }
    }
    seen
}

fn sorted(blocks: &[Block]) -> Vec<[i32; 3]> {
    let mut cells: Vec<_> = blocks.iter().map(|b| b.at).collect();
    cells.sort_unstable();
    cells
}

// ---- The rule for all of them.

/// What decides how a ship goes on, as a number.
fn mark(b: &Body) -> u64 {
    let mut d = Digest::default();
    b.digest(&mut d);
    d.0
}

/// A world as a host brings it back from what it stored.
fn restored(old: &World, granted: u64) -> World {
    let mut world = space(3);
    world.most_ships = old.most_ships;
    let mut all: Vec<_> = old.bodies().map(|b| b.1).collect();
    all.reverse();
    for b in all {
        let bytes = b.record(old.tick()).unwrap().to_bytes();
        let record = Record::from_bytes(&bytes).unwrap();
        let blocks = b.hull().block_list();
        let hull = Hull::build_in(record.room, &blocks, palette()).unwrap();
        let mut ship = record.restore(hull, b.loads()).unwrap();
        ship.helm = b.helm;
        world.insert(record.id, ship).unwrap();
    }
    if old.ids_left() > 0 {
        assert!(world.grant(granted - old.ids_left()..granted));
    }
    world
}

/// Many ships that change all the time, few ids and little room. Whoever is in pieces breaks, at the latest after as
/// many ticks with room for it as there were ships when it began to wait: in each of them at least one of those that
/// waited before it goes. And a world that was stored and brought back goes on exactly as the old one.
///
/// The host moves each new part out of the way, because what ships that touch remember of each other is not stored.
#[test]
fn everybody_gets_a_turn_and_a_save_changes_nothing() {
    let next = AtomicU64::new(0);
    let run = || {
        let (mut broke, mut longest, mut full) = (0, 0, 0);
        loop {
            let seed = next.fetch_add(1, Ordering::Relaxed);
            if seed >= 24 {
                return (broke, longest, full);
            }
            let one = crowd(seed);
            (broke, longest, full) = (broke + one.0, longest.max(one.1), full + one.2);
        }
    };
    let all = std::thread::scope(|scope| {
        let threads = [0; 8].map(|_| scope.spawn(run));
        threads.map(|t| t.join().unwrap())
    });
    let broke: usize = all.iter().map(|a| a.0).sum();
    let longest = all.iter().map(|a| a.1).max().unwrap();
    let full: u32 = all.iter().map(|a| a.2).sum();
    println!("{broke} broke, longest wait {longest} ticks with room, {full} ticks without any");
    assert!(
        broke > 300 && longest > 9 && full > 1000,
        "{broke} {longest} {full}"
    );
}

/// How many broke, the longest that one waited while there was room, and the ticks in which there was none.
fn crowd(seed: u64) -> (usize, usize, u32) {
    let (mut broke, mut longest, mut full, mut refusals) = (0, 0, 0, 0);
    {
        let mut roll = dice(seed + 7000);
        let mut world = space(1);
        let mut granted = 1000;
        for id in 1..=20 {
            // Some in boxes so large that only one of them is searched in a tick.
            let large = roll(8) == 0;
            let room = if large { [260, 140, 130] } else { [64, 8, 16] };
            let size = [40 + roll(24), 1 + roll(3), 3];
            let hull = Hull::build_in([[0; 3], room], &solid_box(size), palette()).unwrap();
            let at = DVec3::new(0.0, 400.0 * id as f64, 0.0);
            let mut ship = Body::new(hull, at, DQuat::IDENTITY);
            ship.spin = DVec3::new(0.01, 0.0, 0.02);
            world.insert(id, Box::new(ship)).unwrap();
        }
        let mut worlds = vec![world];
        // By id: ticks with room since it is in pieces, and how many there were then.
        let mut waits: BTreeMap<u64, (usize, usize)> = BTreeMap::new();
        let stored_at = 5 + roll(60);
        for tick in 0..stored_at + 100 {
            let names: Vec<u64> = worlds[0].bodies().map(|b| b.1.id()).collect();
            let grants = u64::from(roll(3) == 0) * roll(4) as u64;
            let room = 20 + roll(9) as usize;
            let mut edits: Vec<(u64, Vec<Block>)> = Vec::new();
            for &id in &names {
                if roll(2) == 0 {
                    continue;
                }
                let one = |at: [i32; 3], material| (id, vec![Block { at, material }]);
                let at = [roll(64), roll(3), roll(3)];
                let far = [roll(64), 5, 7];
                match roll(5) {
                    0 => edits.push((id, away(&cells([at[0], 0, 0], [1, 3, 3])))),
                    1 => edits.push(one(at, 1)),
                    2 => edits.push(one(far, 1)),
                    // It seems to be in pieces, and is not.
                    _ => edits.extend([one(far, 1), one(far, 0)]),
                }
            }
            let gone = (names.len() > 24).then(|| names[roll(names.len() as i32) as usize]);
            let mut told = Vec::new();
            for part in 0..2 {
                for world in &mut worlds {
                    let at = |w: &World, id| w.bodies().find(|b| b.1.id() == id).map(|b| b.0);
                    if part == 0 {
                        world.most_ships = room;
                        if grants > 0 {
                            assert!(world.grant(granted..granted + grants));
                        }
                        gone.map(|id| world.remove(at(world, id).unwrap()));
                        for (id, batch) in &edits {
                            // Not into the void, and not the last block.
                            if let Some(h) = at(world, *id) {
                                let _ = world.edit(h, batch).unwrap();
                            }
                        }
                        continue;
                    }
                    let free = world.most_ships.saturating_sub(world.bodies().count()) as u64;
                    let free = free.min(world.ids_left());
                    if told.is_empty() {
                        let count = world.bodies().count();
                        let mut now = BTreeMap::new();
                        for (_, b) in world.bodies() {
                            let list = b.hull().block_list();
                            let set: BTreeSet<_> = list.iter().map(|b| b.at).collect();
                            if pieces(&set).len() > 1 {
                                let (ticks, then) = *waits.get(&b.id()).unwrap_or(&(0, count));
                                let enough = b.hull().blocks() / 4096 + 2 <= free;
                                now.insert(b.id(), (ticks + enough as usize, then));
                            }
                        }
                        waits = now;
                        full += (free < 2 && !waits.is_empty()) as u32;
                    }
                    world.step().unwrap();
                    let name = |h: &SlotHandle| world.get(*h).map(Body::id);
                    let splits = world.wreckage.splits.iter();
                    let splits: Vec<_> = splits
                        .map(|(h, p)| (name(h), p.iter().map(name).collect::<Vec<_>>()))
                        .collect();
                    let debris = world.wreckage.debris.iter();
                    let debris: Vec<_> = debris.map(|(h, b)| (name(h), b.at)).collect();
                    // The large ones take long.
                    let small = |b: &Body| b.hull().material().len() < 1 << 20;
                    let all = (tick - stored_at) % 20 == 1;
                    let seen = world.bodies().map(|b| b.1);
                    let ships: Vec<_> = seen
                        .map(|b| {
                            let r = b.record(0).unwrap();
                            let queue = (r.doubt, r.waited);
                            (b.id(), queue, if all || small(b) { mark(b) } else { 0 })
                        })
                        .collect();
                    broke += splits.len();
                    let parts = world.wreckage.splits.iter().flat_map(|s| s.1.clone());
                    for part in parts.collect::<Vec<_>>() {
                        let mut part = world.get_mut(part).unwrap();
                        let id = part.body().id() as f64;
                        part.pos += DVec3::X * 200.0 * id;
                    }
                    told.push((ships, splits, debris, world.ids_left()));
                }
                if part == 0 {
                    granted += grants;
                }
                if part == 0 {
                    // Whoever was changed cannot be stored now.
                    let changed: BTreeSet<_> = edits.iter().map(|e| e.0).collect();
                    for (_, b) in worlds[0].bodies() {
                        let refused = b.record(0) == Err(Unsettled);
                        assert!(!refused || changed.contains(&b.id()));
                        refusals += refused as u32;
                    }
                }
                if tick == stored_at && part == 1 {
                    let twin = restored(&worlds[0], granted);
                    worlds.push(twin);
                }
            }
            if let [one, other] = &told[..] {
                assert_eq!(one, other, "seed {seed}, {} after", tick - stored_at);
            }
            // Those that are whole again have had their turn.
            for (_, b) in worlds[0].bodies() {
                let Some(&(ticks, ships)) = waits.get(&b.id()) else {
                    continue;
                };
                let list = b.hull().block_list();
                let set: BTreeSet<_> = list.iter().map(|b| b.at).collect();
                if pieces(&set).len() == 1 {
                    waits.remove(&b.id());
                    longest = longest.max(ticks);
                    continue;
                }
                assert!(
                    ticks < ships,
                    "seed {seed} tick {tick}: {} waited {ticks}",
                    b.id()
                );
            }
        }
    }
    assert!(refusals > 100, "{refusals}");
    (broke, longest, full)
}
