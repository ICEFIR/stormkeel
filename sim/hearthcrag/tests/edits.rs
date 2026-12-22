//! Ships that change and break while they fly: what holds together, who stays the ship, and what waits.

use std::collections::{BTreeMap, BTreeSet};

use glam::{DQuat, DVec3};
use hearthcrag::body::{Body, Env};
use hearthcrag::hull::{Block, Hull, MIN_HELM_PART};
use hearthcrag::scenery::{empty_sky, palette, solid_box};
use hearthcrag::world::{Ground, Terrain, Waits, World};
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
    assert_ne!(one, other, "else this shows nothing");
    assert_ne!(before[0], before[1]);
}
