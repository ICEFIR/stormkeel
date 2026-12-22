//! Physical behaviour against analytic answers and conservation laws.

use glam::{DMat3, DQuat, DVec3};
use hearthcrag::body::{Body, Engine, Env, Push};
use hearthcrag::character::Character;
use hearthcrag::hull::{Block, Hull};
use hearthcrag::mesh::{DrawGrid, Quad};
use hearthcrag::scenery::{self, empty_sky, flat_ground, palette, solid_box, terrain, test_hull};
use hearthcrag::world::{TICK, World};
use neutron_sim::handles::SlotHandle;

/// Adds a ship under the next free id.
fn add(world: &mut World, ship: Box<Body>) -> SlotHandle {
    let id = world
        .bodies()
        .map(|(_, b)| b.id())
        .max()
        .map_or(1, |id| id + 1);
    world.insert(id, ship).unwrap()
}

const VACUUM: Env = Env {
    gravity: 0.0,
    air_density: 0.0,
    friction: 0.5,
    crushing: false,
};

fn body(blocks: &[Block], origin: DVec3, rot: DQuat) -> Box<Body> {
    Box::new(Body::new(
        Hull::build(blocks, palette()).unwrap(),
        origin,
        rot,
    ))
}

fn tilt(x: f64, y: f64, z: f64) -> DQuat {
    DQuat::from_euler(glam::EulerRot::XYZ, x, y, z)
}

fn momentum(world: &World) -> (DVec3, DVec3) {
    world
        .bodies()
        .fold((DVec3::ZERO, DVec3::ZERO), |(p, l), (_, b)| {
            (p + b.momentum(), l + b.angular_momentum())
        })
}

#[test]
fn mass_and_inertia_match_a_solid_box() {
    let b = body(&solid_box([12, 6, 4]), DVec3::ZERO, DQuat::IDENTITY);
    let m = 12.0 * 6.0 * 4.0 * 1500.0;
    assert_eq!(b.mass(), m);
    assert!((b.pos - DVec3::new(6.0, 3.0, 2.0)).length() < 1e-12);
    let expect = DVec3::new(36.0 + 16.0, 144.0 + 16.0, 144.0 + 36.0) * m / 12.0;
    let error = b.world_inertia() - DMat3::from_diagonal(expect);
    assert!(
        error.to_cols_array().iter().all(|e| e.abs() < 1e-9 * m),
        "{error:?}"
    );
}

#[test]
fn free_fall_matches_half_g_t_squared() {
    let mut world = scenery::world(
        empty_sky(),
        Env {
            air_density: 0.0,
            ..Env::default()
        },
        1,
    );
    let ship = add(
        &mut world,
        body(&solid_box([5, 3, 4]), DVec3::ZERO, DQuat::IDENTITY),
    );
    let start = world.get(ship).unwrap().pos;
    world.get_mut(ship).unwrap().vel = DVec3::new(3.0, 20.0, -1.0);
    for _ in 0..200 {
        world.step().unwrap();
    }
    let t = 200.0 * TICK;
    let expect = start + DVec3::new(3.0, 20.0, -1.0) * t - DVec3::Y * (0.5 * 9.81 * t * t);
    assert!((world.get(ship).unwrap().pos - expect).length() < 1e-9);
}

/// A body with two equal moments spins about its own axis while that axis circles the fixed angular
/// momentum at `|L| / I_side`.
#[test]
fn torque_free_spin_precesses_at_the_analytic_rate() {
    let mut world = scenery::world(empty_sky(), VACUUM, 1);
    let ship = add(
        &mut world,
        body(&solid_box([12, 4, 4]), DVec3::ZERO, DQuat::IDENTITY),
    );
    let mut b = world.get_mut(ship).unwrap();
    b.spin = DVec3::new(1.0, 0.6, 0.0);
    let (momentum, energy) = (b.world_inertia() * b.spin, b.body().kinetic_energy());
    let side = b.world_inertia().y_axis.y;
    let t = 60.0;
    for _ in 0..(t / TICK) as u32 {
        world.step().unwrap();
    }
    let b = world.get(ship).unwrap();
    let expect =
        DQuat::from_axis_angle(momentum.normalize(), momentum.length() / side * t) * DVec3::X;
    let error = expect.angle_between(b.rot * DVec3::X);
    println!(
        "axis error after {t} s: {error:.2e} rad, energy ratio {:.9}",
        b.kinetic_energy() / energy
    );
    assert!(error < 2e-3, "{error}");
    assert!((b.world_inertia() * b.spin - momentum).length() < 1e-9 * momentum.length());
    assert!((b.kinetic_energy() / energy - 1.0).abs() < 1e-4);
}

#[test]
fn collision_conserves_momentum_and_loses_energy() {
    let mut world = scenery::world(empty_sky(), VACUUM, 1);
    let a = add(
        &mut world,
        body(&test_hull(40, 9, 12), DVec3::ZERO, tilt(0.2, 0.3, 0.1)),
    );
    let b = add(
        &mut world,
        body(
            &test_hull(30, 9, 10),
            DVec3::new(52.0, 3.0, -4.0),
            tilt(-0.3, 1.4, 0.2),
        ),
    );
    world.get_mut(a).unwrap().vel = DVec3::new(20.0, 0.0, 0.0);
    world.get_mut(b).unwrap().spin = DVec3::new(0.0, 0.4, 0.1);
    let before = momentum(&world);
    let energy = |w: &World| w.bodies().map(|(_, b)| b.kinetic_energy()).sum::<f64>();
    let start = energy(&world);
    let mut touched = 0;
    for _ in 0..100 {
        world.step().unwrap();
        touched += world.stats.contacts;
        assert!(energy(&world) < start * 1.0001);
    }
    let after = momentum(&world);
    assert!(touched > 0 && energy(&world) < 0.95 * start);
    assert!((after.0 - before.0).length() < 1e-9 * before.0.length());
    println!(
        "angular momentum error {:.2e}",
        (after.1 - before.1).length() / before.1.length()
    );
    assert!((after.1 - before.1).length() < 1e-9 * before.1.length());
}

#[test]
fn a_tilted_ship_settles_and_stays_put() {
    let mut world = scenery::world(flat_ground(64), Env::default(), 1);
    let ship = add(
        &mut world,
        body(
            &test_hull(48, 9, 14),
            DVec3::new(-20.0, 3.0, -5.0),
            tilt(0.15, 0.5, 0.1),
        ),
    );
    for _ in 0..400 {
        world.step().unwrap();
    }
    let settled = world.get(ship).unwrap();
    let (pos, rot) = (settled.pos, settled.rot);
    for _ in 0..1200 {
        world.step().unwrap();
        let b = world.get(ship).unwrap();
        assert!(
            b.vel.length() < 1e-3 && b.spin.length() < 1e-3,
            "jitter {:?} {:?}",
            b.vel,
            b.spin
        );
    }
    let b = world.get(ship).unwrap();
    println!(
        "drift over 60 s {:.2e} m, turn {:.2e} rad",
        (b.pos - pos).length(),
        b.rot.angle_between(rot)
    );
    assert!((b.pos - pos).length() < 0.01 && b.rot.angle_between(rot) < 1e-3);
    // No block may sit deeper than a small fraction of a block.
    let lowest = b.hull().block_list().into_iter().map(|k| {
        b.host_to_world(DVec3::from_array(k.at.map(|v| v as f64 + 0.5)))
            .y
    });
    let lowest = lowest.fold(f64::INFINITY, f64::min) - 0.5;
    assert!(lowest > -0.02, "sunk to {lowest}");
}

#[test]
fn friction_decides_whether_a_box_slides() {
    // On a slope of angle a, a box holds when tan(a) < mu; tilting gravity is the same as tilting the floor.
    for (slope, slides) in [(0.4, false), (0.6, true)] {
        let mut world = scenery::world(
            flat_ground(64),
            Env {
                air_density: 0.0,
                ..Env::default()
            },
            1,
        );
        let ship = add(
            &mut world,
            body(
                &solid_box([8, 3, 8]),
                DVec3::new(-60.0, 0.0, 0.0),
                DQuat::IDENTITY,
            ),
        );
        let start = world.get(ship).unwrap().pos.x;
        for _ in 0..60 {
            let mut b = world.get_mut(ship).unwrap();
            b.force = DVec3::X * b.mass() * 9.81 * slope;
            world.step().unwrap();
        }
        let moved = world.get(ship).unwrap().pos.x - start;
        let expect = if slides {
            0.5 * 9.81 * (slope - 0.5) * 9.0
        } else {
            0.0
        };
        assert!(
            (moved - expect).abs() < 0.1,
            "slope {slope}: moved {moved}, expected {expect}"
        );
    }
}

/// Lift equal to the weight holds the ship level; thrust against square-law drag follows
/// `top * tanh(t / tau)`, with `tau = m * top / thrust`.
#[test]
fn engines_hover_the_ship_and_drive_it_against_drag() {
    let mut world = scenery::world(empty_sky(), Env::default(), 1);
    // Symmetric about its centre, so engines on the centre line make no torque.
    let ship = add(
        &mut world,
        body(&solid_box([31, 5, 5]), DVec3::ZERO, DQuat::IDENTITY),
    );
    let mut b = world.get_mut(ship).unwrap();
    let (weight, thrust) = (b.mass() * 9.81, 4e6);
    b.engines = vec![
        Engine {
            at: [5, 2, 2],
            push: Push::Lift(weight / 2.0),
        },
        Engine {
            at: [25, 2, 2],
            push: Push::Lift(weight / 2.0),
        },
        Engine {
            at: [0, 2, 2],
            push: Push::Thrust(DVec3::X * thrust),
        },
    ];
    for _ in 0..2400 {
        world.step().unwrap();
    }
    let b = world.get(ship).unwrap();
    let top = (thrust / (0.5 * 1.2 * 25.0)).sqrt();
    let expect = top * (2400.0 * TICK * thrust / (b.mass() * top)).tanh();
    assert!(
        (b.vel.x - expect).abs() < 1e-3 * expect,
        "{} m/s, expected {expect}",
        b.vel.x
    );
    assert!((b.pos.y - 2.5).abs() < 1e-6 && b.spin.length() < 1e-9);
}

/// A thin wall and a small ship at up to 400 blocks per second: 20 blocks per tick.
#[test]
fn fast_escort_does_not_tunnel() {
    let wall: Vec<Block> = solid_box([1, 40, 40]);
    for speed in [30.0, 120.0, 400.0] {
        for angle in [0.0, 0.5] {
            let mut world = scenery::world(empty_sky(), VACUUM, 1);
            let target = add(
                &mut world,
                body(&wall, DVec3::new(60.0, -20.0, -20.0), DQuat::IDENTITY),
            );
            let escort = add(
                &mut world,
                body(&solid_box([5, 2, 3]), DVec3::ZERO, tilt(angle, angle, 0.0)),
            );
            world.get_mut(escort).unwrap().vel = DVec3::X * speed;
            for _ in 0..80 {
                world.step().unwrap();
                let (e, t) = (world.get(escort).unwrap(), world.get(target).unwrap());
                let side = (t.rot.conjugate() * (e.pos - t.pos)).x;
                assert!(
                    side < 0.0,
                    "through the wall at {speed} blocks/s, angle {angle}"
                );
            }
        }
    }
}

#[test]
fn damage_keeps_mass_connectivity_and_momentum_exact() {
    let mut world = scenery::world(empty_sky(), VACUUM, 1);
    let ship = add(
        &mut world,
        body(&test_hull(64, 13, 18), DVec3::ZERO, tilt(0.3, 0.2, 0.1)),
    );
    let mut b = world.get_mut(ship).unwrap();
    b.vel = DVec3::new(12.0, 1.0, -3.0);
    b.spin = DVec3::new(0.2, 0.5, -0.1);
    b.engines = vec![
        Engine {
            at: [2, 0, 9],
            push: Push::Lift(1.0),
        },
        Engine {
            at: [60, 0, 9],
            push: Push::Lift(1.0),
        },
    ];
    // Scattered hits never lose track of mass, surface or bricks.
    let list = b.body().hull().block_list();
    let hits: Vec<[i32; 3]> = list.iter().step_by(37).map(|k| k.at).collect();
    let (before, total) = (b.body().angular_momentum(), b.body().hull().blocks());
    let broken = world.break_blocks(ship, &hits).unwrap();
    assert_eq!(broken.removed.len(), hits.len());
    let b = world.get(ship).unwrap();
    let fresh = Hull::build(&b.hull().block_list(), palette()).unwrap();
    assert_eq!(b.hull().mass(), b.hull().recount());
    assert_eq!(
        (b.hull().blocks(), b.hull().surface_blocks()),
        (fresh.blocks(), fresh.surface_blocks())
    );
    let gone: DVec3 = broken.removed.iter().map(|k| cell_momentum(b, k)).sum();
    let left = total - broken.debris.len() as u64 - hits.len() as u64;
    assert_eq!(
        b.hull().blocks()
            + broken
                .severed
                .iter()
                .map(|&h| world.get(h).unwrap().hull().blocks())
                .sum::<u64>(),
        left
    );
    assert!(gone.length() > 0.0 && before.is_finite());

    // A clean cut makes two ships that together carry what the one carried, less the cut slice.
    let b = world.get(ship).unwrap();
    let slice: Vec<Block> = b
        .hull()
        .block_list()
        .into_iter()
        .filter(|k| k.at[0] == 30)
        .collect();
    let (mut p, mut l) = momentum(&world);
    let cut: Vec<[i32; 3]> = slice.iter().map(|k| k.at).collect();
    let ship_before = world.remove(ship).unwrap();
    let lost: Vec<(DVec3, DVec3)> = slice.iter().map(|k| cell_motion(&ship_before, k)).collect();
    let ship = add(&mut world, ship_before);
    let cutaway = world.break_blocks(ship, &cut).unwrap();
    assert_eq!(cutaway.severed.len(), 1);
    let whole = world.get(ship).unwrap();
    for (dp, dl) in lost
        .into_iter()
        .chain(cutaway.debris.iter().map(|k| cell_motion(whole, k)))
    {
        p -= dp;
        l -= dl;
    }
    let (p2, l2) = momentum(&world);
    assert!((p2 - p).length() < 1e-9 * p.length(), "{p2} {p}");
    assert!((l2 - l).length() < 1e-9 * l.length(), "{l2} {l}");
    // Each half keeps the engine built into it.
    let engines = |h: SlotHandle| world.get(h).unwrap().engines.clone();
    let (own, other) = (engines(ship), engines(cutaway.severed[0]));
    assert_eq!((own.len(), other.len()), (1, 1));
    assert!(own[0] != other[0]);
    let part = &world.get(cutaway.severed[0]).unwrap().hull();
    assert_eq!(part.mass(), part.recount());
    let fresh = Hull::build_in(part.room(), &part.block_list(), palette()).unwrap();
    assert_eq!(
        (part.surface_blocks(), &part.shape().brick_count),
        (fresh.surface_blocks(), &fresh.shape().brick_count)
    );
}

fn cell_momentum(b: &Body, k: &Block) -> DVec3 {
    cell_motion(b, k).0
}

/// Linear and angular momentum of one block carried by a ship, including the block's own spin.
fn cell_motion(b: &Body, k: &Block) -> (DVec3, DVec3) {
    let kg = palette().kg[k.material as usize] as f64;
    let at = b.host_to_world(DVec3::from_array(k.at.map(|v| v as f64 + 0.5)));
    let p = b.velocity_at(at) * kg;
    (p, at.cross(p) + b.spin * kg / 6.0)
}

#[test]
fn local_split_test_agrees_with_full_labelling() {
    let start = Hull::build(&test_hull(24, 9, 10), palette()).unwrap();
    let mut hull = start.clone();
    let mut parts = 0;
    let list = start.block_list();
    for i in 0..list.len() {
        // A fixed scramble visits the blocks in no particular order.
        let at = list[i * 7919 % list.len()].at;
        if i % 3 == 0 {
            parts += hull.break_blocks(&[at], 1).severed.len();
            assert_eq!(
                hearthcrag::label::label(&hull.shape().solid).sizes.len(),
                1,
                "after hit {i}"
            );
        }
        if hull.blocks() < 100 {
            break;
        }
    }
    assert!(parts > 0);
}

fn deck_ship(world: &mut World) -> SlotHandle {
    // A flat deck with a one-block step across it, then a two-block wall.
    let mut blocks = solid_box([40, 2, 15]);
    blocks.extend((0..15).flat_map(|z| {
        (15..40).map(move |x| Block {
            at: [x, 2, z],
            material: 1,
        })
    }));
    blocks.extend((0..15).flat_map(|z| {
        (3..5).map(move |y| Block {
            at: [30, y, z],
            material: 1,
        })
    }));
    add(
        world,
        body(&blocks, DVec3::new(0.0, 50.0, 0.0), DQuat::IDENTITY),
    )
}

/// Drives the deck ship through rolls, turns and climbs, and returns the character's path on deck.
fn walk_on_deck(moving: bool, walk: DVec3, ticks: u32) -> Vec<DVec3> {
    let mut world = scenery::world(empty_sky(), VACUUM, 1);
    let ship = deck_ship(&mut world);
    world
        .characters
        .push(Character::on_deck(ship, DVec3::new(5.5, 2.0, 7.5)));
    let (mut path, mut steepest) = (Vec::new(), 1.0f64);
    for tick in 0..ticks {
        let t = tick as f64 * TICK;
        let mut b = world.get_mut(ship).unwrap();
        if moving {
            b.vel = DVec3::new(25.0, 6.0 * (t * 0.7).sin(), 8.0);
            b.spin = DVec3::new(0.35 * (t * 0.9).cos(), 0.3, 0.2 * (t * 0.8).cos());
        }
        world.characters[0].wish = walk;
        world.step().unwrap();
        let up = (world.get(ship).unwrap().rot * DVec3::Y).y;
        steepest = steepest.min(up);
        assert_eq!(
            world.characters[0].aboard,
            Some(ship),
            "lost footing at tick {tick}, up {up}"
        );
        path.push(world.characters[0].pos);
    }
    println!("steepest deck {:.0} degrees", steepest.acos().to_degrees());
    path
}

#[test]
fn a_character_stands_still_and_walks_steps_on_a_moving_deck() {
    let stood = walk_on_deck(true, DVec3::ZERO, 400);
    assert!(
        stood.iter().all(|p| *p == stood[0]),
        "a standing character moved on deck"
    );

    let calm = walk_on_deck(false, DVec3::X * 4.3, 160);
    let rough = walk_on_deck(true, DVec3::X * 4.3, 160);
    let worst = calm
        .iter()
        .zip(&rough)
        .map(|(a, b)| (*a - *b).length())
        .fold(0.0, f64::max);
    println!("walk differs by {worst:.2e} between a still and a moving deck");
    assert!(worst < 1e-9);
    let end = calm.last().unwrap();
    // Up the one-block step, stopped by the two-block wall at x = 30 with a 0.3 radius.
    assert!(
        (end.y - 0.3 - 3.0).abs() < 0.01 && (end.x - 29.7).abs() < 0.02,
        "{end}"
    );
}

#[test]
fn a_character_jumps_falls_off_and_lands() {
    let mut world = scenery::world(flat_ground(64), Env::default(), 1);
    let ship = add(
        &mut world,
        body(&solid_box([10, 3, 10]), DVec3::ZERO, DQuat::IDENTITY),
    );
    world
        .characters
        .push(Character::new(DVec3::new(5.0, 6.0, 5.0)));
    for _ in 0..40 {
        world.step().unwrap();
    }
    assert_eq!(world.characters[0].aboard, Some(ship));
    world.characters[0].jump = true;
    let mut top = 0.0f64;
    for _ in 0..30 {
        world.step().unwrap();
        top = top.max(world.characters[0].world_pos(&world).y - 3.3);
    }
    assert!(
        top > 1.1 && top < 1.3 && world.characters[0].aboard == Some(ship),
        "jumped {top}"
    );
    world.characters[0].wish = DVec3::X * 4.0;
    for _ in 0..60 {
        world.step().unwrap();
    }
    let c = &world.characters[0];
    assert!(
        c.aboard.is_none() && c.grounded && (c.pos.y - 0.3).abs() < 0.02,
        "{c:?}"
    );
}

#[test]
fn a_character_goes_with_the_part_under_its_feet() {
    let mut world = scenery::world(empty_sky(), VACUUM, 1);
    let ship = add(
        &mut world,
        body(&solid_box([40, 2, 7]), DVec3::ZERO, DQuat::IDENTITY),
    );
    for x in [4.5, 35.5] {
        world
            .characters
            .push(Character::on_deck(ship, DVec3::new(x, 2.0, 3.5)));
    }
    let cut: Vec<[i32; 3]> = (0..14).map(|i| [15, i % 2, i / 2]).collect();
    let part = world.break_blocks(ship, &cut).unwrap().severed[0];
    world.get_mut(part).unwrap().vel = DVec3::new(-3.0, 5.0, 1.0);
    for _ in 0..40 {
        world.step().unwrap();
    }
    assert_eq!(
        world
            .characters
            .iter()
            .map(|c| c.aboard)
            .collect::<Vec<_>>(),
        [Some(part), Some(ship)]
    );
    assert_eq!(world.characters[0].pos, DVec3::new(4.5, 2.3, 3.5));
}

/// The energy a ram takes out of the ships is the energy that the ledger says went into blocks,
/// friction and debris, and both ships are damaged.
#[test]
fn a_ram_spends_its_energy_on_blocks() {
    let env = Env {
        crushing: true,
        ..VACUUM
    };
    let mut world = scenery::world(empty_sky(), env, 1);
    let hull = test_hull(60, 13, 18);
    let a = add(&mut world, body(&hull, DVec3::ZERO, DQuat::IDENTITY));
    let b = add(
        &mut world,
        body(&hull, DVec3::new(75.0, 2.0, 20.0), tilt(0.0, 1.5, 0.0)),
    );
    world.get_mut(a).unwrap().vel = DVec3::X * 100.0;
    let energy = |w: &World| w.bodies().map(|(_, b)| b.kinetic_energy()).sum::<f64>();
    let start = energy(&world);
    let (mut lost, mut debris) = ([0, 0], 0.0);
    for _ in 0..60 {
        let before = energy(&world);
        world.step().unwrap();
        // Free spin alone rounds a few joules up or down.
        assert!(energy(&world) <= before * (1.0 + 1e-8));
        for (ship, _) in &world.wreckage.blocks {
            lost[(*ship == b) as usize] += 1;
        }
        // Whatever leaves as debris fragments takes its motion along without passing the ledger.
        debris += world.wreckage.debris.len() as f64;
    }
    let (spent, l) = (start - energy(&world), world.ledger);
    println!("lost {lost:?} blocks, {debris} fragments, spent {spent:.3e} J, {l:?}");
    assert!(lost[0] > 5 && lost[1] > 5, "{lost:?}");
    let accounted = l.crushing + l.heat + l.debris;
    assert!(
        (accounted / spent - 1.0).abs() < 0.05,
        "{accounted:e} of {spent:e}"
    );
    // What is left over is work on blocks that have not given way yet.
    let price = 0.5 * 2e8;
    assert!(
        (l.crushing - l.broken).abs() < 5.0 * price,
        "blocks do not match the work done"
    );
}

/// Two escorts, a ram and a break, hashed every tick for one, two and eight threads.
#[test]
fn equal_inputs_give_equal_hashes_on_any_thread_count() {
    let run = |threads: usize| {
        let ground = terrain([-80, -4, -80], [80, 12, 80], |[x, y, z]| {
            y < 0 || (x * 7 + z * 3) % 41 < 2 && y < 5
        });
        let mut world = scenery::world(ground, Env::default(), threads);
        let hull = test_hull(24, 7, 9);
        let ships: Vec<SlotHandle> = (0..6)
            .map(|i| {
                let at = DVec3::new(
                    -60.0 + 22.0 * i as f64,
                    8.0 + (i % 3) as f64 * 6.0,
                    (i % 2) as f64 * 9.0,
                );
                add(
                    &mut world,
                    body(&hull, at, tilt(0.1 * i as f64, 0.7 * i as f64, 0.2)),
                )
            })
            .collect();
        let mut hashes = Vec::new();
        for tick in 0..300 {
            if tick == 50 {
                let cut: Vec<[i32; 3]> = hull.iter().map(|k| k.at).filter(|c| c[0] == 12).collect();
                world.break_blocks(ships[1], &cut);
            }
            world.step().unwrap();
            hashes.push(world.state_hash());
        }
        hashes
    };
    let one = run(1);
    assert_eq!(one, run(2));
    assert_eq!(one, run(8));
}

#[test]
fn draw_data_covers_every_exposed_face_once() {
    let mut hull = Hull::build(&test_hull(40, 13, 14), palette()).unwrap();
    let check = |hull: &Hull| {
        let grid = DrawGrid::full(hull);
        let mut seen = std::collections::HashSet::new();
        let mut faces = 0;
        for section in grid.mesh() {
            faces += section.faces;
            for q in section.quads.iter().map(|&q| Quad::unpack(q)) {
                let (u, v) = [(1, 2), (0, 2), (0, 1)][q.axis];
                for i in 0..q.size[0] {
                    for j in 0..q.size[1] {
                        let mut c = [0, 1, 2].map(|a| section.at[a] * 16 + q.at[a]);
                        c[u] += i;
                        c[v] += j;
                        let mut out = c;
                        out[q.axis] += if q.high { 1 } else { -1 };
                        assert!(hull.shape().solid.get(c) && !hull.shape().solid.get(out));
                        assert_eq!(hull.material()[hull.cell(c)], q.material);
                        assert!(seen.insert((c, q.axis, q.high)), "face drawn twice");
                    }
                }
            }
        }
        assert_eq!(seen.len() as u32, faces);
        grid.mesh()
    };
    let before = check(&hull);
    hull.take_dirty_sections();
    hull.break_blocks(&[[16, 6, 1], [16, 7, 1], [20, 12, 7]], 1);
    let rebuilt = hull.take_dirty_sections();
    let after = check(&hull);
    assert!(rebuilt.len() < before.len());
    // Rebuilding only the touched sections gives the same result as meshing again.
    for section in &after {
        let old = rebuilt
            .iter()
            .chain(&before)
            .find(|s| s.at == section.at)
            .unwrap();
        assert_eq!(old.quads, section.quads);
    }
    // Sealing drops the interior; both coarser levels stay smaller still.
    let count = |g: &DrawGrid| g.mesh().iter().map(|s| s.faces).sum::<u32>();
    let full = DrawGrid::full(&hull);
    let half = full.halved().sealed();
    assert!(count(&full.halved()) < count(&full) && count(&half.halved()) < count(&half));
}

/// Ten minutes of eight ships that fly, crash, rest and lose blocks.
#[test]
#[ignore = "soak: run with just sim-soak"]
fn soak_ten_minutes_stays_finite() {
    // Walls keep every ship over the ground, so any ship below it has sunk through.
    let arena = terrain([-124, -4, -124], [124, 80, 124], |[x, y, z]| {
        y < 0 || x.abs() > 120 || z.abs() > 120
    });
    let mut world = scenery::world(arena, Env::default(), 4);
    let hull = test_hull(32, 9, 11);
    let mut ships: Vec<SlotHandle> = (0..8)
        .map(|i| {
            let at = DVec3::new(-90.0 + 24.0 * i as f64, 10.0 + 5.0 * (i % 2) as f64, 0.0);
            add(&mut world, body(&hull, at, tilt(0.0, i as f64, 0.1)))
        })
        .collect();
    for tick in 0..12_000u32 {
        for (i, &ship) in ships.iter().enumerate() {
            let Some(mut b) = world.get_mut(ship) else {
                continue;
            };
            // Pull everyone back to the middle so that they keep colliding.
            let t = tick as f64 * TICK;
            let lift = if (t / 20.0) as usize % 3 == i % 3 || b.pos.y > 40.0 {
                0.6
            } else {
                1.05
            };
            b.force =
                b.mass() * (DVec3::new(-b.pos.x, 0.0, -b.pos.z) * 0.05 + DVec3::Y * 9.81 * lift);
            b.torque = b.world_inertia() * DVec3::Y * 0.1;
        }
        if tick % 200 == 0 {
            let ship = ships[tick as usize / 200 % ships.len()];
            if let Some(b) = world.get(ship) {
                let hits: Vec<[i32; 3]> = b
                    .hull()
                    .block_list()
                    .iter()
                    .skip(tick as usize % 50)
                    .step_by(50)
                    .map(|k| k.at)
                    .collect();
                ships.extend(world.break_blocks(ship, &hits).unwrap().severed);
            }
        }
        let ages: Vec<_> = world.bodies().map(|(h, b)| (h, b.age())).collect();
        world.step().unwrap();
        assert_eq!(world.stats.bad_states, 0, "tick {tick}");
        for (h, age) in ages {
            let lived = world.get(h).map_or(1.0, |b| b.age() - age);
            assert_eq!(lived, 1.0, "tick {tick}: a ship lost time");
        }
        for (_, b) in world.bodies() {
            assert!(b.is_finite(), "tick {tick}: {:?} {:?}", b.pos, b.vel);
            let inside = b.pos.y > 0.0 && b.pos.x.abs() < 121.0 && b.pos.z.abs() < 121.0;
            assert!(
                inside || b.pos.y > 80.0,
                "tick {tick}: escaped to {:?}",
                b.pos
            );
        }
    }
}
