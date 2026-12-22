//! What a host can rely on when it saves ships and compares them with its level.

use glam::{DQuat, DVec3};
use hearthcrag::body::{Body, Env, Load};
use hearthcrag::hull::{Block, Hull, block_mark};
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
    assert_eq!(hearthcrag::record::VERSION, 3);
    for (key, at, mark) in [
        (1, [0, 0, 0], 0x3142_c870_030d_fbb7),
        (1, [1, 2, 3], 0x1261_3e6f_f38d_0cce),
        (
            0x0123_4567_89ab_cdef,
            [-1, -64, 200_000_000],
            0xa98a_947c_e665_d2aa,
        ),
        (u64::MAX, [i32::MIN, i32::MAX, -1], 0xe0b5_d112_fc30_5cff),
    ] {
        assert_eq!(block_mark(key, at), mark, "{key} {at:?}");
    }
}

/// Ships as a save sees them: motion, blocks and fingerprint, by id.
type Told = Vec<(u64, u64, [DVec3; 3], DQuat, Vec<([i32; 3], u8)>)>;

fn told(world: &World) -> Told {
    let ship = |b: &Body| {
        let r = b.record(0);
        let blocks = b.hull().block_list();
        let blocks = blocks.iter().map(|b| (b.at, b.material)).collect();
        (b.id(), r.fingerprint, [r.pos, r.vel, r.spin], r.rot, blocks)
    };
    world.bodies().map(|(_, b)| ship(b)).collect()
}

/// A save may fall between a change of blocks and the next step. The fingerprint is right at once, also
/// against a sum the host kept by itself, and the ship that comes back parts in its first step exactly as
/// the one that was never stored.
#[test]
fn a_save_between_a_change_and_the_step_changes_nothing() {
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
        let mut world = scenery::world(empty_sky(), env, 1);
        let hull = Hull::build(&blocks, palette()).unwrap();
        let mut body = Body::new(hull, DVec3::Y * 50.0, DQuat::from_rotation_z(0.3));
        body.vel = DVec3::new(3.0, 1.0, 2.0);
        body.spin = DVec3::new(0.4, 0.2, -0.3);
        assert!(body.set_load(Load {
            key: 4,
            at: DVec3::splat(3.0),
            on: [3; 3],
            kg: 5e4,
        }));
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
        let (record, loads) = (b.record(1), b.loads().to_vec());
        let hull = Hull::build_in(record.room, &b.hull().block_list(), palette()).unwrap();
        pieces += hull.in_pieces() as u32;
        let mut again = scenery::world(empty_sky(), env, 1);
        let back = record.restore(hull, &loads).unwrap();
        again.insert(record.id, back).unwrap();
        assert_eq!(told(&world), told(&again), "round {round}");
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
        let list = &world.wreckage.debris;
        assert_eq!(list.len(), if at_once { 0 } else { 3 * 8100 });
        lists.push(list.clone());
        for (i, &h) in ships.iter().enumerate() {
            lost[i].extend(list.iter().filter(|d| d.0 == h).map(|d| d.1));
            // With what is left it is the whole ship again, nothing missing and nothing twice.
            let left = world.get(h).unwrap().hull().block_list();
            let told = left.iter().chain(&lost[i]).map(|b| (b.at, b.material));
            assert!(sorted(told.collect()) == all, "ship {i}");
        }
    }
    assert!(lists[0] == lists[1], "the order depends on the threads");
}
