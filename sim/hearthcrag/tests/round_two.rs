//! Defects of the second review, each as the rule it broke.

use glam::{DQuat, DVec3};
use hearthcrag::body::{Body, Env};
use hearthcrag::hull::{Block, Hull, Refused};
use hearthcrag::scenery::{DECK, PLATE, empty_sky, palette, solid_box, terrain};
use hearthcrag::snapshot::Snapshot;
use hearthcrag::world::{TICK, World};

const SPACE: Env = Env {
    gravity: 0.0,
    air_density: 0.0,
    friction: 0.5,
    crushing: true,
};

fn ship(size: [i32; 3], material: u8, pos: DVec3, vel: DVec3) -> Box<Body> {
    let mut blocks = solid_box(size);
    blocks.iter_mut().for_each(|b| b.material = material);
    let mut body = Body::new(
        Hull::build(&blocks, palette()).unwrap(),
        DVec3::ZERO,
        DQuat::IDENTITY,
    );
    (body.pos, body.vel) = (pos, vel);
    Box::new(body)
}

/// However fast ships close, all of them live through every tick, and so do ships beside them.
#[test]
fn time_passes_for_everyone() {
    for crushing in [false, true] {
        for (size, speed, spin) in [
            ([10, 10, 10], 641.0, 0.0),
            ([10, 80, 10], 580.0, 3.0),
            ([10, 10, 10], 990.0, 0.0),
        ] {
            let mut world = World::new(empty_sky(), Env { crushing, ..SPACE }, 1);
            let mut a = ship(size, PLATE, -DVec3::X * 10.0, DVec3::X * speed);
            a.spin = DVec3::Z * spin;
            let b = ship(size, PLATE, DVec3::X * 10.0, -DVec3::X * speed);
            // Out of reach of the crash itself, but near enough to be stepped with it.
            let above = size[1] as f64 / 2.0 + 9.0;
            let c = ship([4; 3], PLATE, DVec3::Y * above, DVec3::Y * 40.0);
            let a = world.insert(1, a).unwrap();
            world.insert(2, b).unwrap();
            let c = world.insert(3, c).unwrap();
            world.step().unwrap();
            let gone = (world.get(a).unwrap().pos.x + 10.0).abs();
            assert!(gone > 0.5, "{speed}: moved {gone}");
            for _ in 1..20 {
                world.step().unwrap();
            }
            let rose = world.get(c).unwrap().pos.y - above;
            assert!((rose - 40.0).abs() < 1.0, "{speed}: bystander rose {rose}");
        }
    }
    // An angled box against a thin wall slides on along it and never comes through.
    for speed in [400.0, 600.0, 900.0] {
        let wall = terrain([0, -50, -100], [1, 50, 100], |_| true);
        let env = Env {
            crushing: false,
            ..SPACE
        };
        let mut world = World::new(wall, env, 1);
        let turn = 0.8f64;
        let vel = DVec3::new(turn.cos(), 0.0, turn.sin()) * speed;
        let mut b = ship([3, 2, 2], PLATE, -DVec3::X * 10.0, vel);
        b.rot = DQuat::from_rotation_y(turn);
        let b = world.insert(1, b).unwrap();
        for _ in 0..100 {
            let before = world.get(b).unwrap().pos;
            world.step().unwrap();
            let b = world.get(b).unwrap();
            assert!(b.pos.x < 0.0 || b.pos.z.abs() > 100.0, "{speed}: {}", b.pos);
            let went = (b.pos - before).length();
            assert!(went > 0.5 * b.vel.length() * TICK, "{speed}: went {went}");
        }
    }
}

/// Late edits pass the same checks as the first copy, and what they cut apart parts on the first tick.
#[test]
fn late_edits_are_checked_and_split_at_once() {
    let mut materials = hearthcrag::hull::Materials {
        kg: palette().kg,
        strength: palette().strength,
        key: palette().key,
    };
    materials.kg[3] = 0;
    let palette = std::sync::Arc::new(materials);
    for (id, bad) in (1..=4).flat_map(|id| [(id, false), (id, true)]) {
        let mut snapshot = Snapshot::new([[0; 3], [9, 4, 4]]).unwrap();
        snapshot.copy(1, |_, cells| cells.fill(PLATE));
        let hull = snapshot.finish().unwrap().build(palette.clone()).unwrap();
        for i in 0..80 {
            let at = [4 + i / 16, i % 4, i / 4 % 4];
            let material = [0, 3][(at[0] > 4) as usize];
            if at[0] == 4 || bad {
                snapshot.changed(Block { at, material });
            }
        }
        let hull = snapshot.catch_up(hull);
        if bad {
            assert_eq!(hull.err(), Some(Refused::BadMaterial(3)));
            continue;
        }
        let hull = hull.unwrap();
        let mut world = World::new(empty_sky(), SPACE, 1);
        let body = Body::new(hull, DVec3::ZERO, DQuat::IDENTITY);
        world.insert(id, Box::new(body)).unwrap();
        world.step().unwrap();
        assert_eq!(world.bodies().count(), 2, "id {id}");
    }
}

/// What a ship did to one floor must not break another one much later.
#[test]
fn damage_stays_where_it_was_done() {
    for speed in [150.0, 250.0] {
        let floors = terrain([-24, -124, -24], [24, 0, 24], |c| c[1] >= -4 || c[1] < -120);
        let mut world = World::new(floors, SPACE, 1);
        let b = ship([10, 20, 10], PLATE, DVec3::Y * 10.01, -DVec3::Y * speed);
        let h = world.insert(1, b).unwrap();
        while world.get(h).unwrap().pos.y > -40.0 {
            world.step().unwrap();
        }
        let mut b = world.get_mut(h).unwrap();
        (b.vel, b.spin) = (DVec3::ZERO, DVec3::ZERO);
        (0..100).for_each(|_| world.step().unwrap());
        world.get_mut(h).unwrap().vel = -DVec3::Y * 2.0;
        let mut broke = 0;
        for _ in 0..900 {
            world.step().unwrap();
            broke += world.wreckage.terrain.len();
        }
        assert_eq!(broke, 0, "{speed}");
    }
}

/// A shot that misses changes nothing, now or later.
#[test]
fn equal_hashes_mean_equal_futures_after_a_miss() {
    let run = |shoot: bool| {
        let mut world = World::new(empty_sky(), SPACE, 1);
        let small = ship([2, 2, 1], PLATE, DVec3::ZERO, DVec3::ZERO);
        let h = world.insert(1, small).unwrap();
        if shoot {
            assert!(world.hit(h, &[[999; 3]]).is_empty());
        }
        let before = world.state_hash();
        world.step().unwrap();
        (before, world.state_hash(), world.bodies().count())
    };
    assert_eq!(run(false), run(true));
}

/// Energy that leaves with fragments is in the ledger, however fast everything moves as a whole.
#[test]
fn fragments_take_their_energy_out_of_the_books() {
    for common in [0.0, 300.0] {
        let mut world = World::new(empty_sky(), SPACE, 1);
        let vel = DVec3::X * (200.0 + common);
        let a = ship([2; 3], DECK, -DVec3::X * 9.0, vel);
        world.insert(4, a).unwrap();
        let b = ship([12; 3], PLATE, DVec3::ZERO, DVec3::X * common);
        world.insert(7, b).unwrap();
        let energy = |w: &World| w.bodies().map(|(_, b)| b.kinetic_energy()).sum::<f64>();
        let before = energy(&world);
        (0..20).for_each(|_| world.step().unwrap());
        let l = world.ledger;
        let error = energy(&world) + l.crushing + l.heat + l.debris - before;
        assert!(error.abs() < before * 1e-6, "{:e}", error / before);
    }
}

/// Hundreds of thousands of blocks in fragments cost a few ticks, are counted in full and listed in part.
#[test]
fn a_flood_of_fragments_is_cleared_in_portions() {
    // Posts of 40 blocks on a plate, every other cell.
    let mut blocks = solid_box([160, 2, 80]);
    let feet: Vec<[i32; 3]> = (0..3200).map(|i| [i % 80 * 2, 2, i / 80 * 2]).collect();
    blocks.extend(feet.iter().flat_map(|&[x, _, z]| {
        (2..42).map(move |y| Block {
            at: [x, y, z],
            material: PLATE,
        })
    }));
    let hull = Hull::build(&blocks, palette()).unwrap();
    let mut world = World::new(empty_sky(), SPACE, 1);
    let body = Body::new(hull, DVec3::ZERO, DQuat::IDENTITY);
    let h = world.insert(1, Box::new(body)).unwrap();
    assert_eq!(world.hit(h, &feet).len(), feet.len());
    let (mut gone, mut ticks) = (0, 0);
    while world.get(h).unwrap().hull().blocks() > 160 * 2 * 80 {
        world.step().unwrap();
        ticks += 1;
        assert!(world.wreckage.debris.len() <= 4096);
        gone += world.wreckage.debris_count;
    }
    assert!((2..8).contains(&ticks), "{ticks}");
    assert_eq!(gone as usize, 3200 * 39);
    let hull = world.get(h).unwrap().hull();
    assert_eq!(hull.mass(), hull.recount());
}

/// Bad numbers cost the ship nothing but themselves: it flies on from where it was, at the speed it had.
#[test]
fn a_ship_given_nonsense_flies_on_without_a_jump() {
    let mut world = World::new(empty_sky(), SPACE, 1);
    let ship = ship([3; 3], PLATE, DVec3::ZERO, DVec3::X * 900.0);
    let h = world.insert(1, ship).unwrap();
    (0..5).for_each(|_| world.step().unwrap());
    world.get_mut(h).unwrap().vel.y = f64::NAN;
    world.step().unwrap();
    assert_eq!(world.stats.bad_states, 1);
    let b = world.get(h).unwrap();
    assert!((b.pos.x - 6.0 * 900.0 * TICK).abs() < 1e-6, "{}", b.pos);
    assert!((b.vel - DVec3::X * 900.0).length() < 1e-9, "{}", b.vel);
}
