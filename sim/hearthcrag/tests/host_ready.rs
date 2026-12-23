//! What a host has to be able to rely on before it lets the engine move its ships. Each test is a
//! defect of the third review.

use std::collections::HashMap;

use glam::{DQuat, DVec3};
use hearthcrag::body::{Body, Env, Load};
use hearthcrag::hull::{Block, Hull, Refused};
use hearthcrag::record::{RECORD_BYTES, Record, Stale};
use hearthcrag::scenery::{self, PLATE, empty_sky, flat_ground, palette, solid_box, terrain};
use hearthcrag::world::{Ground, Unwelcome, World};

const SPACE: Env = Env {
    gravity: 0.0,
    air_density: 0.0,
    friction: 0.5,
    crushing: false,
};

fn ship(size: [i32; 3], pos: DVec3, vel: DVec3) -> Box<Body> {
    let hull = Hull::build(&solid_box(size), palette()).unwrap();
    let mut body = Body::new(hull, DVec3::ZERO, DQuat::IDENTITY);
    (body.pos, body.vel) = (pos, vel);
    Box::new(body)
}

fn totals(world: &World) -> (DVec3, DVec3, f64) {
    let zero = (DVec3::ZERO, DVec3::ZERO, 0.0);
    world.bodies().fold(zero, |(p, l, e), (_, b)| {
        (
            p + b.momentum(),
            l + b.angular_momentum(),
            e + b.kinetic_energy(),
        )
    })
}

/// A body that has lived in another world under the same id knows its pose already. It must still be
/// searched for contacts from nothing. Exchanging it in place does not compile, see `Motion`.
#[test]
fn a_replacement_lands_like_a_new_ship() {
    let env = Env {
        gravity: 9.81,
        ..SPACE
    };
    let mut world = scenery::world(flat_ground(40), env, 1);
    let mut other = scenery::world(empty_sky(), SPACE, 1);
    let size = [6, 2, 6];
    let h = world.insert(1, ship(size, DVec3::Y * 100.0, DVec3::X * 500.0));
    let k = other.insert(1, ship(size, DVec3::Y, DVec3::ZERO)).unwrap();
    world.step().unwrap();
    world.remove(h.unwrap()).unwrap();
    world.insert(1, other.remove(k).unwrap()).unwrap();
    for _ in 0..20 {
        world.step().unwrap();
    }
    let y = world.bodies().next().unwrap().1.pos.y;
    assert!((y - 1.0).abs() < 0.01, "ended at {y}");
}

/// One break makes at most two new ships, however long it takes to clear the rest.
#[test]
fn one_break_makes_at_most_two_ships() {
    let mut blocks = solid_box([160, 2, 80]);
    let feet: Vec<[i32; 3]> = (0..3200).map(|i| [i % 80 * 2, 2, i / 80 * 2]).collect();
    blocks.extend(feet.iter().flat_map(|&[x, _, z]| {
        (2..67).map(move |y| Block {
            at: [x, y, z],
            material: PLATE,
        })
    }));
    let whole = blocks.len();
    let hull = Hull::build(&blocks, palette()).unwrap();
    let mut world = scenery::world(empty_sky(), SPACE, 1);
    let body = Body::new(hull, DVec3::ZERO, DQuat::IDENTITY);
    let h = world.insert(4, Box::new(body)).unwrap();
    let mut gone = world.hit(h, &feet).removed.len();
    for _ in 0..10 {
        world.step().unwrap();
        gone += world.wreckage.debris.len() as usize;
        assert!(world.bodies().count() <= 3, "{}", world.bodies().count());
    }
    let left: u64 = world.bodies().map(|(_, b)| b.hull().blocks()).sum();
    assert_eq!(gone + left as usize, whole);
}

/// Speed limits take energy, never momentum: whatever two ships do to each other, they do equally.
#[test]
fn a_crash_at_the_speed_limit_keeps_momentum() {
    for size in [[3, 6, 4], [3, 2, 2], [12, 4, 2], [20, 8, 4]] {
        for offset in [0.5, 2.5, 5.5] {
            let mut world = scenery::world(empty_sky(), SPACE, 1);
            let mut a = ship([10, 6, 4], -DVec3::X * 5.055, DVec3::ZERO);
            let at = DVec3::new(size[0] as f64 * 0.5, offset, 0.0);
            let mut b = ship(size, at, DVec3::ZERO);
            let push = a.mass().min(b.mass()) * 950.0;
            a.vel = DVec3::X * (push / a.mass());
            b.vel = -DVec3::X * (push / b.mass());
            world.insert(1, a).unwrap();
            world.insert(2, b).unwrap();
            let (p, l, e) = totals(&world);
            for tick in 0..3 {
                world.step().unwrap();
                let (q, m, f) = totals(&world);
                assert!((q - p).length() < push * 1e-9, "{size:?} {offset}: {q}");
                let turned = (m - l).length() / (push * 10.0);
                // Scrap this small loses spin between ticks.
                assert!(
                    tick > 0 || turned < 1e-3,
                    "{size:?} {offset}: angular {turned:e}"
                );
                assert!(f <= e * (1.0 + 1e-9), "{size:?} {offset}: {}", f / e);
            }
        }
    }
}

/// Spin is no brake: a ship whose blocks are all under the limit keeps its speed.
#[test]
fn a_spinning_ship_under_the_limit_keeps_its_speed() {
    for (size, spin) in [([18, 1, 1], 1200.0), ([18, 4, 4], 300.0)] {
        let mut world = scenery::world(empty_sky(), SPACE, 1);
        let mut b = ship(size, DVec3::ZERO, DVec3::X * 450.0);
        b.spin = DVec3::X * spin;
        let h = world.insert(1, b).unwrap();
        assert_eq!(world.get(h).unwrap().vel, DVec3::X * 450.0, "{size:?}");
        world.step().unwrap();
        assert_eq!(world.get(h).unwrap().vel, DVec3::X * 450.0, "{size:?}");
    }
    // And no armour: the same rod digs no less for turning.
    let dug = |spin: f64| {
        let rock = terrain([0, -2, -2], [220, 3, 3], |_| true);
        let env = Env {
            friction: 0.0,
            crushing: true,
            ..SPACE
        };
        let mut world = scenery::world(rock, env, 1);
        let mut b = ship([18, 1, 1], DVec3::new(-10.0, 0.5, 0.5), DVec3::X * 450.0);
        b.spin = DVec3::X * spin;
        world.insert(1, b).unwrap();
        (0..40)
            .map(|_| {
                world.step().unwrap();
                world.wreckage.terrain.len()
            })
            .sum::<usize>()
    };
    let (still, turning) = (dug(0.0), dug(1200.0));
    assert!(turning * 10 >= still * 9, "{turning} against {still}");
}

/// Small errors in an attitude, as from a float, are put right on the way in.
#[test]
fn attitudes_are_made_unit_length() {
    for length in [0.9996, 1.0, 1.0004] {
        let mut world = scenery::world(empty_sky(), SPACE, 1);
        let mut a = ship([8, 3, 4], DVec3::ZERO, DVec3::ZERO);
        a.spin = DVec3::new(0.5, 1.0, 2.0);
        a.rot = DQuat::from_xyzw(0.0, 0.0, 0.0, length);
        let h = world.insert(1, a).unwrap();
        let before = totals(&world).2;
        for _ in 0..3 {
            world.step().unwrap();
            let after = totals(&world).2;
            assert!((after / before - 1.0).abs() < 1e-9, "{length}");
            // The host may hand the same pose in again and again.
            let mut b = world.get_mut(h).unwrap();
            b.rot = b.rot * length;
        }
    }
}

/// The last block of a ship can be shot away like any other.
#[test]
fn a_single_block_can_be_shot() {
    let mut world = scenery::world(empty_sky(), SPACE, 1);
    let h = world.insert(3, ship([1; 3], DVec3::ZERO, DVec3::ZERO));
    let h = h.unwrap();
    let mut lost = world.hit(h, &[[0; 3]]).removed.len();
    world.step().unwrap();
    lost += world.wreckage.debris.len() as usize;
    assert_eq!((lost, world.bodies().count()), (1, 0));
}

/// A piece of scrap that spins near a stack of large ships must not make all of them expensive.
#[test]
fn spinning_scrap_does_not_slow_everyone_down() {
    let mut world = scenery::world(flat_ground(80), Env::default(), 1);
    for i in 0..3 {
        let at = DVec3::Y * (5.0 + 10.0 * i as f64);
        world
            .insert(1 + i, ship([60, 10, 50], at, DVec3::ZERO))
            .unwrap();
    }
    let mut scrap = ship([4; 3], DVec3::Y * 37.0, DVec3::ZERO);
    scrap.spin = DVec3::Y * 300.0;
    let h = world.insert(500, scrap).unwrap();
    for tick in 0..24 {
        let mut b = world.get_mut(h).unwrap();
        b.force = DVec3::Y * b.mass() * 9.81;
        world.step().unwrap();
        let steps = world.stats.substeps;
        assert!(steps <= 16, "tick {tick}: {steps} substeps");
    }
}

/// Two decks joined by posts, so that cutting posts makes pieces of every size.
fn decks() -> Vec<Block> {
    let mut blocks = solid_box([60, 2, 40]);
    for i in 0..600 {
        let (x, z) = (i % 30 * 2, i / 30 * 2);
        blocks.extend((2..20).map(|y| Block {
            at: [x, y, z],
            material: PLATE,
        }));
    }
    for i in 0..2400 {
        blocks.push(Block {
            at: [i % 60, 20, i / 60],
            material: PLATE,
        });
    }
    blocks
}

/// A host that applies nothing but what a step reports ends up with the engine's own blocks: what stays,
/// the new parts and what is lost are together the ship from before, without overlap, and every cell that
/// lives on is where it was in the world.
#[test]
fn a_host_can_follow_every_block() {
    let blocks = decks();
    let hull = Hull::build(&blocks, palette()).unwrap();
    let env = Env {
        crushing: true,
        ..SPACE
    };
    let mut world = scenery::world(empty_sky(), env, 1);
    let mut body = Body::new(hull, DVec3::ZERO, DQuat::IDENTITY);
    body.spin = DVec3::new(0.1, 0.3, 0.0);
    let h = world.insert(9, Box::new(body)).unwrap();
    // Rams the lower deck while the posts are being shot away.
    let ram = ship([8; 3], DVec3::new(-10.0, 1.0, 20.0), DVec3::X * 150.0);
    let ram = world.insert(10, ram).unwrap();
    type Cells = HashMap<[i32; 3], u8>;
    let cells = |b: &Body| -> Cells {
        let list = b.hull().block_list();
        list.iter().map(|b| (b.at, b.material)).collect()
    };
    let mut mirror: HashMap<u64, Cells> = world.bodies().map(|(_, b)| (b.id(), cells(b))).collect();
    let mut parts = 0;
    for tick in 0..16 {
        if tick == 2 {
            // Every post is cut at the bottom, and all but some at the top.
            let post = |i: i32, y: i32| [i % 30 * 2, y, i / 30 * 2];
            let cut = (0..600).map(|i| post(i, 2));
            let cut: Vec<_> = cut.chain((40..600).map(|i| post(i, 19))).collect();
            for lost in world.hit(h, &cut).removed {
                assert_eq!(mirror.get_mut(&9).unwrap().remove(&lost.at), Some(PLATE));
            }
        }
        let id = |w: &World, h| w.get(h).map(|b| b.id());
        let ids = [(h, id(&world, h)), (ram, id(&world, ram))];
        world.step().unwrap();
        let name = |h| ids.iter().find(|i| i.0 == h).unwrap().1.unwrap();
        let w = &world.wreckage;
        for (h, b) in &w.blocks {
            let had = mirror.get_mut(&name(*h)).unwrap().remove(&b.at);
            assert_eq!(had, Some(b.material), "crushed twice or unknown");
        }
        for (parent, severed) in &w.splits {
            for part in severed {
                let part = world.get(*part).unwrap();
                assert!(part.id() >= 1 << 40, "from the block for parts");
                let took = cells(part);
                let old = mirror.get_mut(&name(*parent)).unwrap();
                assert!(took.iter().all(|(at, m)| old.remove(at) == Some(*m)));
                mirror.insert(part.id(), took);
                parts += 1;
            }
        }
        for (h, b) in &w.debris {
            let had = mirror.get_mut(&name(*h)).unwrap().remove(&b.at);
            assert_eq!(had, Some(b.material), "listed twice or unknown");
        }
        for (_, id) in &w.gone {
            mirror.remove(id);
        }
        let real: HashMap<u64, Cells> = world.bodies().map(|(_, b)| (b.id(), cells(b))).collect();
        assert!(mirror == real, "tick {tick}");
    }
    assert!(parts > 0 && world.ledger.broken > 0.0);
}

/// Large pieces are never debris, however many there are.
#[test]
fn large_pieces_all_live_on() {
    // Four thick slabs in a row, joined by single blocks.
    let mut blocks = Vec::new();
    for slab in 0..4 {
        for mut b in solid_box([10, 21, 20]) {
            b.at[0] += slab * 11;
            blocks.push(b);
        }
    }
    let joints = [[10, 5, 5], [21, 5, 5], [32, 5, 5]];
    let joint = |at| Block {
        at,
        material: PLATE,
    };
    blocks.extend(joints.map(joint));
    let hull = Hull::build(&blocks, palette()).unwrap();
    let mut world = scenery::world(empty_sky(), SPACE, 1);
    let body = Body::new(hull, DVec3::ZERO, DQuat::IDENTITY);
    let h = world.insert(1, Box::new(body)).unwrap();
    let broken = world.break_blocks(h, &joints).unwrap();
    assert_eq!((broken.severed.len(), broken.debris.len()), (3, 0));
}

/// Which pieces live on does not depend on where a search begins: the largest, and of equal ones that
/// with the lowest cell by y, then z, then x.
#[test]
fn equal_pieces_are_told_apart_by_their_lowest_cell() {
    // Five equal cubes around a hub. The hub is the smallest piece.
    let corners = [[8, 4, 0], [0, 4, 8], [16, 4, 8], [8, 0, 8], [8, 4, 16]];
    let mut blocks = Vec::new();
    for corner in corners {
        for mut b in solid_box([5; 3]) {
            (0..3).for_each(|a| b.at[a] += corner[a]);
            blocks.push(b);
        }
    }
    let arm = |at| Block {
        at,
        material: PLATE,
    };
    let hub = [10, 6, 10];
    let arms = (5..16).flat_map(|i| [[10, 6, i], [i, 6, 10]]);
    let known: std::collections::HashSet<_> = blocks.iter().map(|b| b.at).collect();
    let mut arms: Vec<_> = arms.chain([[10, 5, 10]]).collect();
    arms.sort_unstable();
    arms.dedup();
    arms.retain(|at| !known.contains(at));
    blocks.extend(arms.iter().copied().map(arm));
    assert!(arms.contains(&hub));
    let hull = Hull::build(&blocks, palette()).unwrap();
    let mut world = scenery::world(empty_sky(), SPACE, 1);
    let body = Body::new(hull, DVec3::ZERO, DQuat::IDENTITY);
    let h = world.insert(1, Box::new(body)).unwrap();
    let broken = world.break_blocks(h, &arms).unwrap();
    let lives = |h, at: [i32; 3]| world.get(h).unwrap().hull().has_block(at);
    assert!(lives(h, corners[3]), "lowest y keeps the id");
    assert_eq!(broken.severed.len(), 2);
    assert!(lives(broken.severed[0], corners[0]), "then lowest z");
    assert!(lives(broken.severed[1], corners[1]), "then lowest x");
}

/// Building on a ship: placed blocks weigh and collide, and a bad edit changes nothing at all.
#[test]
fn edits_happen_whole_or_not_at_all() {
    let env = Env {
        gravity: 9.81,
        ..SPACE
    };
    let mut world = scenery::world(flat_ground(40), env, 1);
    // A deck in a box with room for four more layers underneath.
    let mut snapshot = hearthcrag::snapshot::Snapshot::new([[0; 3], [8, 6, 8]]).unwrap();
    snapshot.copy(1, |_, cells| {
        for i in 0..64 {
            cells[(i / 8 * 16 + 4) * 16 + i % 8] = PLATE;
        }
    });
    let hull = snapshot.finish().unwrap().build(palette()).unwrap();
    let hull = snapshot.catch_up(hull).unwrap();
    let mut body = Body::new(hull, DVec3::new(0.0, -2.0, 0.0), DQuat::IDENTITY);
    body.vel = DVec3::ZERO;
    let h = world.insert(1, Box::new(body)).unwrap();
    (0..40).for_each(|_| world.step().unwrap());
    let keel = world.get(h).unwrap().host_to_world(DVec3::ZERO).y;
    assert!((keel + 4.0).abs() < 0.02, "deck lies on the ground: {keel}");

    let block = |at, material| Block { at, material };
    let hash = world.state_hash();
    let bad = [
        block([1, 5, 1], PLATE),
        block([8 + 16, 0, 0], PLATE),
        block([2, 5, 2], 0),
        block([0, 5, 0], PLATE),
        block([-20, 0, 0], 0),
    ];
    let refused = world.edit(h, &bad).unwrap().unwrap_err();
    let outside = [
        ([24, 0, 0], Refused::Outside),
        ([-20, 0, 0], Refused::Outside),
    ];
    assert_eq!(refused, outside);
    let all: Vec<Block> = world.get(h).unwrap().hull().block_list();
    let none: Vec<Block> = all.iter().map(|b| block(b.at, 0)).collect();
    let refused = world.edit(h, &none).unwrap().unwrap_err();
    assert_eq!(refused[0].1, Refused::Empty);
    assert_eq!(world.state_hash(), hash, "a refusal left a trace");

    // A leg of three blocks under the deck lifts it.
    let mass = world.get(h).unwrap().mass();
    let leg = |x, z| (1..4).map(move |y| block([x, y, z], PLATE));
    let legs: Vec<Block> = leg(0, 0)
        .chain(leg(7, 0))
        .chain(leg(0, 7))
        .chain(leg(7, 7))
        .collect();
    world.get_mut(h).unwrap().pos.y += 3.5;
    world.edit(h, &legs).unwrap().unwrap();
    assert!(world.get(h).unwrap().mass() > mass);
    (0..200).for_each(|_| world.step().unwrap());
    let keel = world.get(h).unwrap().host_to_world(DVec3::ZERO).y;
    assert!((keel + 1.0).abs() < 0.05, "stands on its legs: {keel}");
    // Mined through, it parts.
    let line: Vec<Block> = (0..8).map(|z| block([3, 4, z], 0)).collect();
    world.edit(h, &line).unwrap().unwrap();
    (0..4).for_each(|_| world.step().unwrap());
    assert_eq!(world.get(h).unwrap().hull().blocks(), 32 + 6);
}

/// What the host stores brings the ship back where it was, moving as it did, and knows its blocks.
#[test]
fn a_stored_ship_comes_back() {
    let mut world = scenery::world(empty_sky(), SPACE, 1);
    let mut b = ship([12, 5, 7], DVec3::new(50.0, 80.0, -3.0), DVec3::X * 20.0);
    b.spin = DVec3::new(0.3, 1.0, -0.2);
    let h = world.insert(77, b).unwrap();
    let cut: Vec<_> = (0..35).map(|i| [4, i % 5, i / 5]).collect();
    let first = world.break_blocks(h, &cut).unwrap().severed.len();
    assert_eq!(first, 1);
    (0..5).for_each(|_| world.step().unwrap());
    let stored = world
        .get(h)
        .unwrap()
        .record(world.tick())
        .unwrap()
        .to_bytes();
    let hull = world.get(h).unwrap().hull().clone();

    let record = Record::from_bytes(&stored).unwrap();
    assert_eq!((record.id, record.tick), (77, 5));
    let mut again = scenery::world(empty_sky(), SPACE, 1);
    let k = again.insert(record.id, record.restore(hull.clone(), &[]).unwrap());
    let k = k.unwrap();
    for _ in 0..100 {
        world.step().unwrap();
        again.step().unwrap();
    }
    let (a, b) = (world.get(h).unwrap(), again.get(k).unwrap());
    assert!((a.pos - b.pos).length() < 1e-9 && (a.spin - b.spin).length() < 1e-9);

    // Other blocks, another version or half a record are noticed.
    let mut other = hull.block_list();
    other[3].material = hearthcrag::scenery::DECK;
    let other = Hull::build_in(hull.room(), &other, palette()).unwrap();
    assert_eq!(
        record.restore(other.clone(), &[]).err(),
        Some(Stale::Blocks)
    );
    assert_eq!(
        record.restore_anyway(other, &[]).unwrap().hull().blocks(),
        hull.blocks()
    );
    let mut newer = stored;
    newer[0] = 9;
    assert_eq!(Record::from_bytes(&newer), Err(Stale::Version(9)));
    let half = Record::from_bytes(&stored[..RECORD_BYTES / 2]);
    assert_eq!(half, Err(Stale::Length(RECORD_BYTES / 2)));
    // A new balance of weights is no other ship.
    let mut heavy = hearthcrag::hull::Materials {
        kg: palette().kg,
        strength: palette().strength,
        key: palette().key,
    };
    heavy.kg[PLATE as usize] *= 3;
    let heavy = std::sync::Arc::new(heavy);
    let heavy = Hull::build_in(hull.room(), &hull.block_list(), heavy).unwrap();
    assert!(record.restore(heavy, &[]).is_ok());
}

/// A parked ship keeps still and safe, keeps its id, and goes on as it was.
#[test]
fn a_parked_ship_waits_unharmed() {
    let mut world = scenery::world(empty_sky(), SPACE, 1);
    let h = world.insert(5, ship([6, 3, 6], DVec3::ZERO, DVec3::X * 9.0));
    let id = world.park(h.unwrap()).unwrap();
    world.step().unwrap();
    assert_eq!(world.parked(id).unwrap().pos, DVec3::ZERO);
    let twin = ship([2; 3], DVec3::Y * 50.0, DVec3::ZERO);
    assert_eq!(world.insert(5, twin), Err(Unwelcome::IdTaken));
    let h = world.unpark(id).unwrap();
    world.step().unwrap();
    assert_eq!(world.get(h).unwrap().vel, DVec3::X * 9.0);
    assert!((world.get(h).unwrap().pos.x - 0.45).abs() < 1e-12);
}

/// Cargo weighs the ship down where it stands, and goes with the piece it stands on.
#[test]
fn loads_shift_the_balance_and_follow_their_block() {
    let mut world = scenery::world(empty_sky(), SPACE, 1);
    let mut b = ship([20, 2, 10], DVec3::ZERO, DVec3::ZERO);
    b.spin = DVec3::Y * 0.5;
    let load = |key, x, kg| Load {
        key,
        // Each hangs over the other half and is carried from its own.
        at: DVec3::new(20.0 - x, 1.5, 5.0),
        on: [x as i32, 1, 5],
        kg,
        own: [0.0; 6],
    };
    let (mass, start) = (b.mass(), b.host_to_world(DVec3::ZERO));
    assert!(b.set_load(load(1, 18.5, mass)));
    assert!(b.set_load(load(2, 1.5, 1000.0)));
    assert!(!b.set_load(load(3, 25.0, 1.0)), "outside");
    assert!(!b.set_load(load(3, 2.0, f64::NAN)));
    assert!((b.host_to_world(DVec3::ZERO) - start).length() < 1e-9);
    assert!((b.mass() - 2.0 * mass - 1000.0).abs() < 1e-3);
    let h = world.insert(1, b).unwrap();
    let cut: Vec<_> = (0..20).map(|i| [12, i % 2, i / 2]).collect();
    let part = world.break_blocks(h, &cut).unwrap().severed[0];
    let keys = |h| -> Vec<u64> {
        world
            .get(h)
            .unwrap()
            .loads()
            .iter()
            .map(|l| l.key)
            .collect()
    };
    assert_eq!((keys(h), keys(part)), (vec![2], vec![1]));
}

/// Ground that is marked so does not break, and the ship pays for it.
#[test]
fn unbreakable_ground_holds() {
    let crash = |hard: bool| {
        let env = Env {
            crushing: true,
            ..SPACE
        };
        let mut grid = hearthcrag::grid::BitGrid::new([40, 4, 40]);
        let cells = (0..6400).map(|i| [i % 40, i / 1600, i / 40 % 40]);
        cells.clone().for_each(|c| grid.set(c, true));
        let corner = [-20, -4, -20];
        let ground = hearthcrag::world::Terrain::new(&grid, corner, 1e6).unwrap();
        let mut world = scenery::world(ground, env, 1);
        if hard {
            let hard = cells.map(|c| ([0, 1, 2].map(|a| c[a] + corner[a]), Ground::Hard));
            world.edit_terrain(&hard.collect::<Vec<_>>()).unwrap();
        }
        let body = ship([8; 3], DVec3::Y * 5.0, -DVec3::Y * 80.0);
        world.insert(1, body).unwrap();
        let (mut dug, mut lost) = (Vec::new(), 0);
        for _ in 0..20 {
            world.step().unwrap();
            dug.extend_from_slice(&world.wreckage.terrain);
            lost += world.wreckage.blocks.len();
        }
        (dug, lost)
    };
    let (dug, lost) = crash(false);
    assert!(dug.len() > 20 && lost == 0);
    // Reported by the world cell.
    assert!(
        dug.iter()
            .all(|c| (-4..0).contains(&c[1]) && c[0].abs() < 8)
    );
    let (dug, lost) = crash(true);
    assert!(dug.is_empty() && lost > 0, "{} {lost}", dug.len());
}

/// A ship that skims over a pile of slabs costs the group many short steps. It keeps its speed all the
/// same, and the pile is not searched again in each of them.
#[test]
fn many_steps_do_not_cost_many_searches() {
    let mut world = scenery::world(empty_sky(), SPACE, 1);
    for i in 0..4 {
        let at = DVec3::Y * (10.0 * i as f64);
        let slab = ship([120, 10, 100], at, DVec3::Z * 0.5);
        world.insert(1 + i, slab).unwrap();
    }
    let fast = ship([10; 3], DVec3::new(-20.0, 42.0, 0.0), DVec3::X * 950.0);
    let fast = world.insert(9, fast).unwrap();
    world.step().unwrap();
    let stats = world.stats;
    assert!(stats.work < 300_000, "{stats:?}");
    assert_eq!(world.get(fast).unwrap().vel, DVec3::X * 950.0);
    for (_, b) in world.bodies().take(4) {
        assert!((b.vel - DVec3::Z * 0.5).length() < 1e-3, "{}", b.vel);
    }
}

/// Hulls that are built on other threads while the world goes on, and join in ticks fixed beforehand, give the same
/// world as hulls built on the spot, whatever was ready first and with however many threads the world works.
#[test]
fn hulls_built_beside_the_tick_give_the_same_world() {
    let size = |id: u64| [14 + id as i32, 4, 6];
    let run = |threads: usize, beside: bool| {
        let mut world = scenery::world(empty_sky(), Env::default(), threads);
        std::thread::scope(|scope| {
            // All start at once, the largest first, so they are ready in any order.
            let build = |id: u64| Hull::build(&solid_box(size(id)), palette()).unwrap();
            let mut built = HashMap::new();
            if beside {
                (1..=8)
                    .rev()
                    .for_each(|id| _ = built.insert(id, scope.spawn(move || build(id))));
            }
            let mut hashes = Vec::new();
            for tick in 0..100u64 {
                // Two join in every eighth tick, on a course into the others.
                for id in (1..=8).filter(|id| (id - 1) / 2 * 8 == tick) {
                    let hull = match built.remove(&id) {
                        Some(hull) => hull.join().unwrap(),
                        None => build(id),
                    };
                    let at = DVec3::new(id as f64 * 12.0, 3.0 * (id % 3) as f64, 0.0);
                    let mut body = Body::new(hull, at, DQuat::IDENTITY);
                    body.vel = DVec3::X * (40.0 - 10.0 * id as f64);
                    world.insert(id, Box::new(body)).unwrap();
                }
                world.step().unwrap();
                hashes.push(world.state_hash());
            }
            hashes
        })
    };
    let here = run(1, false);
    for threads in [1, 2, 8] {
        assert_eq!(run(threads, true), here, "{threads} threads");
    }
}
