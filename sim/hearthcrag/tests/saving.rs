//! What a host can rely on when it saves ships and compares them with its level.

use glam::{DQuat, DVec3};
use hearthcrag::body::{Body, Engine, Env, Load, Push};
use hearthcrag::hull::{Block, Hull, block_mark};
use hearthcrag::record::{Record, Stale, Unsettled};
use hearthcrag::scenery::{self, empty_sky, palette, test_hull};
use hearthcrag::world::World;

fn dice(seed: u64) -> impl FnMut(usize) -> usize {
    let mut state = seed;
    move |n| {
        state = state.wrapping_add(0x9e37_79b9_7f4a_7c15);
        let x = (state ^ state >> 30).wrapping_mul(0xbf58_476d_1ce4_e5b9);
        ((x ^ x >> 27) % n as u64) as usize
    }
}

/// Hosts keep the same sum. These values were worked out from the description, not with this code. If one
/// has to change, so does the version of the record.
#[test]
fn the_mark_of_a_block_is_fixed() {
    assert_eq!(hearthcrag::record::VERSION, 7);
    for (key, at, mark) in [
        (0, [0, 0, 0], 0x2382_75bc_38fc_be91),
        (1, [1, 0, 0], 0xd515_9b73_432a_2795),
        (2, [2, 0, 0], 0x8279_d540_0be2_eba6),
        (1, [1, 2, 3], 0x56e5_19d2_9a3f_f6a6),
        (
            0x0123_4567_89ab_cdef,
            [-1, -64, 200_000_000],
            0x6fbf_6a57_5485_f6d8,
        ),
        (u64::MAX, [i32::MIN, i32::MAX, -1], 0xc34a_b30a_948f_4ae5),
    ] {
        assert_eq!(block_mark(key, at), mark, "{key} {at:?}");
    }
}

/// No block counts nothing and no two count the same, all over the box of a flagship with a few materials,
/// and in a smaller box with all of them. Zero lies inside, so all signs are there.
#[test]
fn every_block_has_a_mark_of_its_own() {
    let keys = &palette().key;
    let few = [1, 2, 3, u64::MAX, 0x9e37_79b9_7f4a_7c15];
    let boxes: [(&[u64], [i32; 3]); 2] = [(&few, [350, 66, 78]), (keys, [32; 3])];
    for (keys, size) in boxes {
        let mut all = Vec::new();
        for &key in keys {
            for i in 0..size.iter().product::<i32>() {
                let at = [i % size[0], i / size[0] % size[1], i / (size[0] * size[1])];
                all.push(block_mark(key, [0, 1, 2].map(|a| at[a] - size[a] / 2)));
            }
        }
        all.sort_unstable();
        assert_ne!(all[0], 0);
        assert!(all.windows(2).all(|w| w[0] != w[1]));
    }
}

/// One step in place or one bit in the material changes about half of all bits, and never just a few.
#[test]
fn neighbours_look_nothing_alike() {
    let mut roll = dice(4);
    let (mut least, mut sum, mut n) = (64, 0, 0u32);
    for _ in 0..20_000 {
        let at = [(); 3].map(|_| roll(400) as i32 - 200);
        let key = [roll(256) as u64, roll(usize::MAX) as u64][roll(2)];
        let mark = block_mark(key, at);
        let step = |a: usize| {
            let mut c = at;
            c[a] += 1;
            block_mark(key, c)
        };
        let others = [step(0), step(1), step(2), block_mark(key + 1, at)];
        for other in others
            .into_iter()
            .chain([block_mark(key ^ 1 << roll(64), at)])
        {
            let bits = (mark ^ other).count_ones();
            (least, sum, n) = (least.min(bits), sum + bits, n + 1);
        }
    }
    let mean = f64::from(sum) / f64::from(n);
    assert!(least >= 8 && (mean - 32.0).abs() < 0.1, "{least} {mean}");
}

/// Found in review: two blocks of plate joined by a single one. If that is shot away, a list of blocks from
/// before does not pass for the ship as it is now.
#[test]
fn a_list_from_before_is_refused() {
    let cube = |x: i32| (0..64).map(move |i| [x + i % 4, i / 4 % 4, i / 16]);
    let bridge = [1, 0, 0];
    let cells = cube(-3).chain(cube(2)).chain([bridge]);
    let before: Vec<Block> = cells.map(|at| Block { at, material: 1 }).collect();
    let mut world = World::new(empty_sky(), Env::default(), 1);
    let hull = Hull::build(&before, palette()).unwrap();
    let body = Body::new(hull, DVec3::ZERO, DQuat::IDENTITY);
    let h = world.insert(1, Box::new(body)).unwrap();
    assert_eq!(world.hit(h, &[bridge]).removed.len(), 1);
    // Nobody gave ids for parts, so it stays in pieces.
    world.step().unwrap();
    let record = world.get(h).unwrap().record(0).unwrap();
    let load = |blocks: &[Block]| {
        let hull = Hull::build_in(record.room, blocks, palette()).unwrap();
        record.restore(hull, &[]).map(|b| b.hull().in_pieces())
    };
    assert_eq!(load(&before), Err(Stale::Blocks));
    let now = world.get(h).unwrap().hull().block_list();
    assert_eq!(load(&now), Ok(true));
    // The number of blocks is compared by itself, whatever the sum says.
    let forged = Record {
        fingerprint: Hull::build(&before, palette()).unwrap().fingerprint(),
        ..record
    };
    let hull = Hull::build_in(record.room, &before, palette()).unwrap();
    assert!(matches!(forged.restore(hull, &[]), Err(Stale::Blocks)));
}

/// Ships as a save sees them: motion, blocks and fingerprint, by id.
type Told = Vec<(u64, u64, [DVec3; 3], DQuat, Vec<([i32; 3], u8)>)>;

fn told(world: &World) -> Told {
    let ship = |b: &Body| {
        let r = b.record(0).unwrap();
        let blocks = b.hull().block_list();
        let blocks = blocks.iter().map(|b| (b.at, b.material)).collect();
        (b.id(), r.fingerprint, [r.pos, r.vel, r.spin], r.rot, blocks)
    };
    world.bodies().map(|(_, b)| ship(b)).collect()
}

/// All that a host keeps of a ship.
struct Saved {
    record: Vec<u8>,
    blocks: Vec<Block>,
    loads: Vec<Load>,
    engines: Vec<Engine>,
}

fn save(b: &Body) -> Saved {
    Saved {
        record: b.record(1).unwrap().to_bytes().to_vec(),
        blocks: b.hull().block_list(),
        loads: b.loads().to_vec(),
        engines: b.engines.clone(),
    }
}

fn load(world: &mut World, saved: &Saved) {
    let record = Record::from_bytes(&saved.record).unwrap();
    let hull = Hull::build_in(record.room, &saved.blocks, palette()).unwrap();
    let mut body = record.restore(hull, &saved.loads).unwrap();
    body.engines = saved.engines.clone();
    world.insert(record.id, body).unwrap();
}

/// Between a change of blocks and the next step there is no record. The fingerprint is right at once, also against
/// a sum the host kept by itself. If the parts then have to wait for ids, the ship that was stored meanwhile and
/// comes back parts exactly as the one that was never stored.
#[test]
fn a_save_while_parts_wait_changes_nothing() {
    let mut roll = dice(1);
    let (mut splits, mut pieces) = (0, 0);
    let env = Env {
        gravity: 5.0,
        ..Env::default()
    };
    let key = palette().key;
    let mark = |b: &Block| block_mark(key[b.material as usize], b.at);
    for round in 0..300 {
        let blocks = test_hull(40, 12, 12);
        let mut world = World::new(empty_sky(), env, 1);
        let hull = Hull::build(&blocks, palette()).unwrap();
        let mut body = Body::new(hull, DVec3::Y * 50.0, DQuat::from_rotation_z(0.3));
        body.vel = DVec3::new(3.0, 1.0, 2.0);
        body.spin = DVec3::new(0.4, 0.2, -0.3);
        assert!(body.set_load(Load {
            key: 4,
            at: DVec3::splat(3.0),
            on: [3; 3],
            kg: 5e4,
            own: [0.0; 6]
        }));
        body.engines = [[4, 2, 6], [35, 2, 6]]
            .map(|at| Engine {
                at,
                push: Push::Lift(4e5),
            })
            .to_vec();
        let h = world.insert(1, Box::new(body)).unwrap();
        world.step().unwrap();
        let mut sum = blocks.iter().fold(0u64, |s, b| s.wrapping_add(mark(b)));
        for _ in 0..1 + roll(3) {
            let (x, wide, plane) = (4 + roll(30) as i32, roll(2) as i32, roll(3) > 0);
            let near = |c: &[i32; 3]| {
                let d = [c[0] - x, c[1] - 6, c[2] - 6];
                let round = d.iter().map(|v| v * v).sum::<i32>() < 30;
                if plane { d[0].abs() <= wide } else { round }
            };
            let there = world.get(h).unwrap().hull();
            let cut: Vec<Block> = there.block_list();
            let cut: Vec<Block> = cut.into_iter().filter(|b| near(&b.at)).collect();
            if roll(2) == 0 {
                let cells: Vec<[i32; 3]> = cut.iter().map(|b| b.at).collect();
                let broken = world.hit(h, &cells);
                assert!(!broken.gone);
                for b in &broken.removed {
                    sum = sum.wrapping_sub(mark(b));
                }
            } else {
                let away: Vec<Block> = cut.iter().map(|b| Block { material: 0, ..*b }).collect();
                world.edit(h, &away).unwrap().unwrap();
                cut.iter().for_each(|b| sum = sum.wrapping_sub(mark(b)));
                // Something new, perhaps in mid-air.
                let new = Block {
                    at: [x, 1, 1],
                    material: 1,
                };
                if roll(3) == 0 && !world.get(h).unwrap().hull().has_block(new.at) {
                    world.edit(h, &[new]).unwrap().unwrap();
                    sum = sum.wrapping_add(mark(&new));
                }
            }
        }
        let b = world.get(h).unwrap();
        assert_eq!(b.hull().fingerprint(), sum, "round {round}");
        assert_eq!(b.record(1), Err(Unsettled), "round {round}");
        world.step().unwrap();
        let b = world.get(h).unwrap();
        assert_eq!(b.hull().fingerprint(), sum, "round {round}");
        pieces += b.hull().in_pieces() as u32;
        let mut again = World::new(empty_sky(), env, 1);
        load(&mut again, &save(b));
        assert_eq!(told(&world), told(&again), "round {round}");
        assert!(world.grant(100..200) && again.grant(100..200));
        for w in [&mut world, &mut again] {
            w.step().unwrap();
        }
        let debris =
            |w: &World| -> Vec<[i32; 3]> { w.wreckage.debris.iter().map(|d| d.1.at).collect() };
        assert_eq!(debris(&world), debris(&again), "round {round}");
        assert_eq!(told(&world), told(&again), "round {round}");
        splits += world.wreckage.splits.len();
    }
    assert!(splits > 100 && pieces > 100, "{splits} {pieces}");
}

/// A block with a plate, on which stand many thousand crumbs, and the cells of the plate.
fn comb() -> (Vec<Block>, Vec<[i32; 3]>) {
    let block = |at| Block { at, material: 1 };
    let mut all: Vec<Block> = scenery::solid_box([12; 3]);
    let plate: Vec<[i32; 3]> = (0..180 * 90).map(|i| [12 + i % 180, 0, i / 180]).collect();
    let on = plate.iter().filter(|c| c[0] % 2 == 1 && c[2] % 2 == 0);
    all.extend(on.flat_map(|c| [1, 2].map(|y| block([c[0], y, c[2]]))));
    all.extend(plate.iter().map(|&at| block(at)));
    // Across zero, where sections and signs change.
    let shift = |c: [i32; 3]| [c[0] - 70, c[1] - 1, c[2] - 30];
    all.iter_mut().for_each(|b| b.at = shift(b.at));
    (all, plate.into_iter().map(shift).collect())
}

/// Every block that turns to debris is named exactly once, however many there are and however many ships
/// break in one tick. A host has to find each of them, or what it held is lost.
#[test]
fn no_debris_goes_unnamed() {
    let env = Env {
        gravity: 0.0,
        ..Env::default()
    };
    let (blocks, plate) = comb();
    let sorted = |mut v: Vec<([i32; 3], u8)>| {
        v.sort_unstable();
        v
    };
    let all = sorted(blocks.iter().map(|b| (b.at, b.material)).collect());
    let mut lists = Vec::new();
    for (at_once, threads) in [(false, 1), (false, 8), (true, 1)] {
        let mut world = scenery::world(empty_sky(), env, threads);
        let ships: Vec<_> = (0..3)
            .map(|i| {
                let hull = Hull::build(&blocks, palette()).unwrap();
                let place = DVec3::Y * 500.0 * i as f64;
                let body = Body::new(hull, place, DQuat::IDENTITY);
                world.insert(i + 1, Box::new(body)).unwrap()
            })
            .collect();
        let mut lost: Vec<Vec<Block>> = Vec::new();
        for &h in &ships {
            let broken = if at_once {
                world.break_blocks(h, &plate).unwrap()
            } else {
                world.hit(h, &plate)
            };
            assert_eq!(broken.debris.is_empty(), !at_once);
            lost.push(broken.removed.into_iter().chain(broken.debris).collect());
        }
        world.step().unwrap();
        let list = world.wreckage.debris.clone();
        assert_eq!(list.len(), if at_once { 0 } else { 3 * 8100 });
        lists.push(list.clone());
        for (i, &h) in ships.iter().enumerate() {
            lost[i].extend(list.iter().filter(|d| d.0 == h).map(|d| d.1));
            // With what is left it is the whole ship again, nothing missing and nothing twice.
            let left = world.get(h).unwrap().hull().block_list();
            let told = left.iter().chain(&lost[i]).map(|b| (b.at, b.material));
            assert!(sorted(told.collect()) == all, "ship {i}");
        }
        // The room for all that is given back.
        world.step().unwrap();
        assert!(world.wreckage.debris.capacity() < 20_000);
    }
    assert!(lists[0] == lists[1], "the order depends on the threads");
}

/// Found in review: two ships break and there are ids for the parts of one. The world that comes back whole
/// with the ids that were left goes on exactly as the old one, whoever is put in first. A ship that comes
/// back alone has no one to wait for, so it parts at once, but into the same pieces.
#[test]
fn ships_that_wait_for_ids_wait_after_loading_too() {
    let env = Env {
        gravity: 3.0,
        ..Env::default()
    };
    let bare = |threads| World::new(empty_sky(), env, threads);
    let bar: Vec<Block> = (0..17 * 16)
        .map(|i| [i % 17, i / 17 % 4, i / 68])
        .map(|at| Block { at, material: 1 })
        .collect();
    let cut: Vec<[i32; 3]> = (0..16).map(|i| [8, i % 4, i / 4]).collect();
    let mut world = bare(1);
    for id in [1, 2] {
        let hull = Hull::build(&bar, palette()).unwrap();
        let place = DVec3::X * 300.0 * id as f64;
        let body = Body::new(hull, place, DQuat::from_rotation_y(0.2));
        world.insert(id, Box::new(body)).unwrap();
    }
    world.step().unwrap();
    let ships: Vec<_> = world.bodies().map(|(h, _)| h).collect();
    for h in ships {
        assert_eq!(world.hit(h, &cut).removed.len(), cut.len());
    }
    world.step().unwrap();
    assert_eq!(world.bodies().count(), 2);
    assert!(world.grant(100..102));
    let saved: Vec<Saved> = world.bodies().map(|(_, b)| save(b)).collect();
    let mut again: Vec<World> = [(1, false), (8, false), (1, true), (8, true)]
        .into_iter()
        .map(|(threads, last_first)| {
            let mut w = bare(threads);
            assert!(w.grant(100..102));
            let order: [usize; 2] = if last_first { [1, 0] } else { [0, 1] };
            order.into_iter().for_each(|i| load(&mut w, &saved[i]));
            w
        })
        .collect();
    let mut seen = Vec::new();
    for tick in 0..6 {
        // The second ship gets its turn once there are ids again.
        if tick == 3 {
            for w in again.iter_mut().chain([&mut world]) {
                assert!(w.grant(200..210));
            }
        }
        world.step().unwrap();
        seen.push(world.bodies().count());
        for w in &mut again {
            w.step().unwrap();
            assert_eq!(told(w), told(&world), "tick {tick}");
        }
    }
    assert_eq!(seen, [3, 3, 3, 4, 4, 4]);
    let mut alone = bare(1);
    assert!(alone.grant(100..102));
    load(&mut alone, &saved[1]);
    alone.step().unwrap();
    let pieces = |w: &World, ids: &[u64]| -> Vec<Vec<([i32; 3], u8)>> {
        let ours = told(w).into_iter().filter(|t| ids.contains(&t.0));
        ours.map(|t| t.4).collect()
    };
    assert_eq!(pieces(&alone, &[2, 100]), pieces(&world, &[2, 101]));
}

/// A ship can lose a piece and end in the same tick. Then its blocks stand in two places of the list: what
/// fell off by rising id, what was left by falling id, on any number of threads.
#[test]
fn the_order_of_debris_when_ships_end() {
    let env = Env {
        gravity: 0.0,
        ..Env::default()
    };
    let row: Vec<Block> = (0..9)
        .map(|x| [x, 0, 0])
        .map(|at| Block { at, material: 1 })
        .collect();
    let mut lists = Vec::new();
    for (threads, order) in [(1, [1, 2]), (8, [2, 1])] {
        let mut world = scenery::world(empty_sky(), env, threads);
        for id in order {
            let hull = Hull::build(&row, palette()).unwrap();
            let body = Body::new(hull, DVec3::Y * 50.0 * id as f64, DQuat::IDENTITY);
            world.insert(id, Box::new(body)).unwrap();
        }
        let ships: Vec<_> = world.bodies().map(|(h, b)| (h, b.id())).collect();
        for (h, _) in &ships {
            world.hit(*h, &[[4, 0, 0]]);
        }
        world.step().unwrap();
        assert_eq!(world.bodies().count(), 0);
        let id = |h| ships.iter().find(|s| s.0 == h).unwrap().1;
        let list = world.wreckage.debris.iter().map(|d| (id(d.0), d.1.at[0]));
        lists.push(list.collect::<Vec<_>>());
    }
    let run = |id: u64, xs: std::ops::Range<i32>| xs.map(move |x| (id, x));
    let first = run(1, 5..9).chain(run(2, 5..9));
    let should: Vec<_> = first.chain(run(2, 0..4)).chain(run(1, 0..4)).collect();
    assert_eq!(lists, [should.clone(), should]);
}

/// Several ships are cut in the same tick and saved while they have no ids for their parts. After loading they
/// part into the same ships under the same ids, on one thread and on many.
#[test]
fn many_ships_saved_while_they_wait_part_alike() {
    let env = Env {
        gravity: 0.0,
        ..Env::default()
    };
    let blocks = test_hull(60, 14, 14);
    let mut world = World::new(empty_sky(), env, 1);
    let ids = [9, 2, 7, 4, 11];
    for (i, id) in ids.into_iter().enumerate() {
        let hull = Hull::build(&blocks, palette()).unwrap();
        let body = Body::new(hull, DVec3::X * 200.0 * i as f64, DQuat::IDENTITY);
        world.insert(id, Box::new(body)).unwrap();
    }
    world.step().unwrap();
    let ships: Vec<_> = world.bodies().map(|(h, b)| (h, b.id())).collect();
    for (h, id) in ships {
        let through = |x: i32| blocks.iter().map(|b| b.at).filter(move |c| c[0] == x);
        // Ship 4 only gets a hole, and stays one.
        let cut: Vec<_> = if id == 4 {
            through(20).filter(|c| c[1] < 4).collect()
        } else {
            through(12 + id as i32).chain(through(40)).collect()
        };
        assert_eq!(world.hit(h, &cut).removed.len(), cut.len());
    }
    world.step().unwrap();
    let saved: Vec<_> = world
        .bodies()
        .map(|(_, b)| (b.record(1).unwrap(), b.hull().block_list()))
        .collect();
    assert_eq!(saved.len(), ids.len());
    assert!(world.grant(100..200));
    world.step().unwrap();
    let after = told(&world);
    assert_eq!(after.len(), ids.len() + 2 * (ids.len() - 1));
    for threads in [1, 8] {
        let mut again = World::new(empty_sky(), env, threads);
        assert!(again.grant(100..200));
        for (record, blocks) in saved.iter().rev() {
            let hull = Hull::build_in(record.room, blocks, palette()).unwrap();
            let body = record.restore(hull, &[]).unwrap();
            again.insert(record.id, body).unwrap();
        }
        again.step().unwrap();
        assert_eq!(told(&again), after, "{threads} threads");
    }
}
