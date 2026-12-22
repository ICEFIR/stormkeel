//! One compact test per defect found in review, each checking the rule that was broken.

use glam::{DQuat, DVec3};
use hearthcrag::body::{Body, Engine, Env, Push};
use hearthcrag::character::Character;
use hearthcrag::hull::{Block, Hull, Refused};
use hearthcrag::scenery::{
    self, PLATE, empty_sky, flat_ground, palette, solid_box, terrain, test_hull,
};
use hearthcrag::world::{GROUND, Unwelcome, World};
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

/// A box placed by its centre.
fn solid(size: [i32; 3], centre: DVec3, rot: DQuat) -> Box<Body> {
    let hull = Hull::build(&solid_box(size), palette()).unwrap();
    let half = DVec3::from_array(size.map(|v| v as f64 / 2.0));
    Box::new(Body::new(hull, centre - rot * half, rot))
}

/// Overlap of two boxes along the axis that separates them best; negative when they are apart.
fn overlap(a: &Body, sa: [i32; 3], b: &Body, sb: [i32; 3]) -> f64 {
    let axes = |r: DQuat| [r * DVec3::X, r * DVec3::Y, r * DVec3::Z];
    let (x, y) = (axes(a.rot), axes(b.rot));
    let cross = x.iter().flat_map(|u| y.iter().map(move |v| u.cross(*v)));
    let all = x.iter().chain(&y).copied().chain(cross);
    let reach = |axes: [DVec3; 3], s: [i32; 3], n: DVec3| -> f64 {
        (0..3)
            .map(|i| axes[i].dot(n).abs() * s[i] as f64 / 2.0)
            .sum()
    };
    all.filter(|n| n.length() > 1e-6)
        .map(|n| n.normalize())
        .map(|n| reach(x, sa, n) + reach(y, sb, n) - (b.pos - a.pos).dot(n).abs())
        .fold(f64::INFINITY, f64::min)
}

/// Thousands of loose fragments must not become thousands of ships.
#[test]
fn a_breakup_adds_few_bodies_and_loses_no_block() {
    let base = (0..250 * 5 * 80).map(|i| [i % 250, i / 250 % 5, i / 1250]);
    let posts = (0..5000).flat_map(|i| (5..14).map(move |y| [i % 125 * 2, y, i / 125 * 2]));
    let blocks: Vec<Block> = base
        .chain(posts)
        .map(|at| Block { at, material: 1 })
        .collect();
    let hull = Hull::build(&blocks, palette()).unwrap();
    let mut world = scenery::world(empty_sky(), VACUUM, 1);
    let ship = add(
        &mut world,
        Box::new(Body::new(hull, DVec3::ZERO, DQuat::IDENTITY)),
    );
    let feet: Vec<[i32; 3]> = (0..5000).map(|i| [i % 125 * 2, 5, i / 125 * 2]).collect();
    let broken = world.break_blocks(ship, &feet).unwrap();
    world.step().unwrap();
    assert!(
        world.bodies().count() <= 3,
        "{} bodies",
        world.bodies().count()
    );
    let kept: u64 = world.bodies().map(|(_, b)| b.hull().blocks()).sum();
    let counted = kept as usize + broken.debris_count as usize + broken.removed.len();
    assert_eq!(counted, blocks.len());
}

/// A body thrown forward by an impact meets the next one, however late in the tick it starts moving.
#[test]
fn a_struck_body_does_not_pass_through_the_next() {
    for (n, gap, speed) in [
        (1, 2.05, 80.0),
        (2, 2.05, 160.0),
        (2, 2.2, 80.0),
        (3, 6.0, 300.0),
    ] {
        let mut world = scenery::world(empty_sky(), VACUUM, 1);
        let (ram, small) = ([100, 40, 40], [n; 3]);
        let a = add(
            &mut world,
            solid(ram, DVec3::X * (-50.01 - 0.5 * n as f64), DQuat::IDENTITY),
        );
        let b = add(&mut world, solid(small, DVec3::ZERO, DQuat::IDENTITY));
        let c = add(
            &mut world,
            solid(small, DVec3::X * (n as f64 + gap), DQuat::IDENTITY),
        );
        world.get_mut(a).unwrap().vel = DVec3::X * speed;
        for tick in 0..10 {
            world.step().unwrap();
            let [a, b, c] = [a, b, c].map(|h| world.get(h).unwrap());
            for (x, sx, y, sy) in [(a, ram, b, small), (b, small, c, small), (a, ram, c, small)] {
                let deep = overlap(x, sx, y, sy);
                assert!(
                    deep < 0.05,
                    "size {n} gap {gap} speed {speed} tick {tick}: {deep}"
                );
            }
        }
        assert!(
            world.get(c).unwrap().vel.x > 0.9 * speed,
            "the last one was never pushed"
        );
    }
}

/// Two boxes that stick after a face-on ram turn with the spin that momentum alone prescribes.
#[test]
fn a_plastic_ram_ends_with_the_analytic_spin() {
    let mut world = scenery::world(empty_sky(), VACUUM, 1);
    let a = add(&mut world, solid([12, 6, 6], DVec3::ZERO, DQuat::IDENTITY));
    let b = add(
        &mut world,
        solid([6, 8, 10], DVec3::new(14.0, 1.5, 3.0), DQuat::IDENTITY),
    );
    world.get_mut(a).unwrap().vel = DVec3::X * 10.0;
    for _ in 0..11 {
        world.step().unwrap();
    }
    let expect = DVec3::new(0.003139, -0.206881, 0.109429);
    for h in [a, b] {
        let spin = world.get(h).unwrap().spin;
        assert!(
            (spin - expect).length() < 1e-3,
            "{spin} instead of {expect}"
        );
    }
}

/// A light body between two heavy ones holds them apart, whatever the mass ratio.
#[test]
fn a_small_box_between_two_ships_is_not_squeezed_flat() {
    for (n, speed) in [(2, 5.0), (2, 20.0), (5, 20.0), (10, 20.0)] {
        let mut world = scenery::world(empty_sky(), VACUUM, 1);
        let ship = [100, 40, 40];
        let apart = 51.0 + n as f64 / 2.0;
        let a = add(&mut world, solid(ship, DVec3::X * -apart, DQuat::IDENTITY));
        add(&mut world, solid([n; 3], DVec3::ZERO, DQuat::IDENTITY));
        let c = add(&mut world, solid(ship, DVec3::X * apart, DQuat::IDENTITY));
        world.get_mut(a).unwrap().vel = DVec3::X * speed;
        world.get_mut(c).unwrap().vel = DVec3::X * -speed;
        for tick in 0..30 {
            world.step().unwrap();
            let gap = -overlap(world.get(a).unwrap(), ship, world.get(c).unwrap(), ship);
            assert!(
                gap > n as f64 - 0.05,
                "size {n} speed {speed} tick {tick}: gap {gap}"
            );
        }
    }
}

/// Nothing gains energy from turning, however slender it is.
#[test]
fn free_spin_never_gains_energy() {
    for (size, rate, air) in [
        // Long enough not to count as scrap, which is slowed between ticks.
        ([600, 1, 1], 1.0, 0.0),
        ([520, 1, 1], 2.0, 1.2),
        ([520, 1, 1], 2.0, 0.0),
        ([200, 3, 1], 3.0, 0.0),
    ] {
        let env = Env {
            air_density: air,
            ..VACUUM
        };
        let mut world = scenery::world(empty_sky(), env, 1);
        let ship = add(&mut world, solid(size, DVec3::ZERO, DQuat::IDENTITY));
        world.get_mut(ship).unwrap().spin = DVec3::new(rate, rate, 0.0);
        let start = world.get(ship).unwrap();
        let (energy, momentum) = (start.kinetic_energy(), start.angular_momentum());
        for tick in 0..1200 {
            world.step().unwrap();
            let b = world.get(ship).unwrap();
            let ratio = b.kinetic_energy() / energy;
            assert!(
                ratio < 1.0 + 1e-6,
                "{size:?} tick {tick}: energy ratio {ratio}"
            );
            if air == 0.0 {
                assert!(
                    ratio > 1.0 - 1e-6,
                    "{size:?} tick {tick}: energy ratio {ratio}"
                );
                let lost = (b.angular_momentum() - momentum).length();
                assert!(lost < 1e-9 * momentum.length());
            }
        }
    }
}

/// Walking from one deck to the next changes ship; so does everything the new deck does afterwards.
#[test]
fn a_character_walks_from_ship_to_ship() {
    let mut world = scenery::world(empty_sky(), VACUUM, 1);
    let a = add(
        &mut world,
        solid([10, 2, 6], DVec3::new(5.0, 0.0, 0.0), DQuat::IDENTITY),
    );
    let b = add(
        &mut world,
        solid([10, 2, 6], DVec3::new(15.05, 0.0, 0.0), DQuat::IDENTITY),
    );
    world
        .characters
        .push(Character::on_deck(a, DVec3::new(8.0, 2.0, 3.0)));
    world.characters[0].wish = DVec3::X * 4.0;
    for _ in 0..25 {
        world.step().unwrap();
    }
    assert_eq!(world.characters[0].aboard, Some(b));
    world.characters[0].wish = DVec3::ZERO;
    let before = world.characters[0].world_pos(&world);
    world.get_mut(b).unwrap().vel = DVec3::new(0.0, 4.0, 2.0);
    for _ in 0..20 {
        world.step().unwrap();
    }
    let moved = world.characters[0].world_pos(&world) - before;
    assert!(
        (moved - DVec3::new(0.0, 4.0, 2.0)).length() < 1e-6,
        "{moved}"
    );
}

#[test]
fn a_fast_fall_lands_on_a_thin_deck() {
    for speed in [30.0, 140.0, 900.0] {
        let mut world = scenery::world(empty_sky(), VACUUM, 1);
        let deck = add(&mut world, solid([10, 1, 10], DVec3::ZERO, DQuat::IDENTITY));
        world
            .characters
            .push(Character::new(DVec3::new(0.0, 5.5, 0.0)));
        world.characters[0].vel = DVec3::Y * -speed;
        for _ in 0..10 {
            world.step().unwrap();
        }
        assert_eq!(
            world.characters[0].aboard,
            Some(deck),
            "fell through at {speed} m/s"
        );
    }
}

/// How much room a terrain grid leaves around its blocks is the host's business, not physics.
#[test]
fn resting_depth_does_not_depend_on_terrain_padding() {
    let depth = |floor: i32, half: i32| {
        let ground = terrain([-half, -floor, -half], [half, 0, half], |_| true);
        let mut world = scenery::world(
            ground,
            Env {
                crushing: false,
                ..Env::default()
            },
            1,
        );
        let b = add(
            &mut world,
            solid([6, 2, 6], DVec3::Y * 1.0, DQuat::IDENTITY),
        );
        for _ in 0..200 {
            world.step().unwrap();
        }
        1.0 - world.get(b).unwrap().pos.y
    };
    for (floor, half) in [(4, 16), (5, 16), (6, 16), (7, 15), (6, 3)] {
        let deep = depth(floor, half);
        assert!(deep.abs() < 0.01, "floor {floor} half {half}: sunk {deep}");
    }
}

/// A box shot at a thin wall from any angle stops at its surface.
#[test]
fn a_shot_does_not_sink_into_a_wall() {
    for speed in [30.0, 300.0, 900.0] {
        for angle in [0.0, 0.4, 0.8] {
            let mut world = scenery::world(empty_sky(), VACUUM, 1);
            let (wall, shot) = ([1, 40, 40], [5, 2, 3]);
            let w = add(&mut world, solid(wall, DVec3::X * 60.0, DQuat::IDENTITY));
            let rot = DQuat::from_rotation_y(angle);
            let s = add(&mut world, solid(shot, DVec3::ZERO, rot));
            world.get_mut(s).unwrap().vel = DVec3::X * speed;
            for _ in 0..60 {
                world.step().unwrap();
                let deep = overlap(world.get(w).unwrap(), wall, world.get(s).unwrap(), shot);
                // Corners are rounded by half a block, which hides up to 0.37 of their depth.
                assert!(deep < 0.42, "speed {speed} angle {angle}: {deep}");
            }
        }
    }
}
/// The world depends on which ships there are, not on when each was made or where it is stored.
#[test]
fn creation_order_does_not_matter() {
    let run = |order: [u64; 4]| {
        let env = Env {
            crushing: true,
            ..Env::default()
        };
        let mut world = scenery::world(flat_ground(64), env, 1);
        // An early removal leaves a free slot, so slots differ too.
        let spare = world
            .insert(99, solid([2; 3], DVec3::Y * 50.0, DQuat::IDENTITY))
            .unwrap();
        if order[0] == 3 {
            world.remove(spare);
        }
        for id in order {
            let at = DVec3::new(
                -20.0 + 11.0 * id as f64,
                6.0 + (id % 2) as f64 * 5.0,
                0.4 * id as f64,
            );
            let mut ship = solid([12, 6, 6], at, DQuat::from_rotation_y(0.3 * id as f64));
            ship.vel = DVec3::new(if id % 2 == 0 { 30.0 } else { -30.0 }, -5.0, 0.0);
            world.insert(id, ship).unwrap();
        }
        world.remove(spare);
        let hashes: Vec<u64> = (0..200)
            .map(|_| {
                world.step().unwrap();
                world.state_hash()
            })
            .collect();
        assert!(world.ledger.broken > 0.0, "the ships never met");
        hashes
    };
    let first = run([0, 1, 2, 3]);
    assert_eq!(first, run([3, 1, 0, 2]));
    assert_eq!(first, run([2, 3, 1, 0]));
}

/// Two worlds with one hash have one future: whatever can change it must change the hash.
#[test]
fn the_hash_covers_everything_that_decides_the_future() {
    let world = |change: &dyn Fn(&mut World, SlotHandle)| {
        let mut world = scenery::world(flat_ground(16), VACUUM, 1);
        let ship = add(
            &mut world,
            solid([4, 2, 4], DVec3::Y * 5.0, DQuat::IDENTITY),
        );
        world
            .characters
            .push(Character::on_deck(ship, DVec3::new(2.0, 2.0, 2.0)));
        change(&mut world, ship);
        world.state_hash()
    };
    let plain = world(&|_, _| {});
    assert_eq!(plain, world(&|_, _| {}));
    type Change = dyn Fn(&mut World, SlotHandle);
    let changes: [&Change; 9] = [
        &|w, s| assert_eq!(w.hit(s, &[[1, 1, 1]]).removed.len(), 1),
        &|w, s| w.get_mut(s).unwrap().force.x = 1.0,
        &|w, s| {
            w.get_mut(s).unwrap().engines.push(Engine {
                at: [0; 3],
                push: Push::Lift(1.0),
            })
        },
        &|w, _| w.env.gravity = 1.0,
        &|w, _| w.set_terrain(terrain([-16, -4, -16], [16, 0, 16], |c| c != [0, -1, 0])),
        &|w, _| w.characters[0].wish.x = 1.0,
        &|w, _| w.characters[0].jump = true,
        &|w, _| w.characters[0].grounded = false,
        &|w, _| w.step().unwrap(),
    ];
    for (i, change) in changes.iter().enumerate() {
        assert_ne!(plain, world(change), "change {i} left no trace");
    }
}

#[test]
fn bad_input_is_refused_before_it_does_harm() {
    let build = |blocks: &[Block]| Hull::build(blocks, palette()).map(|h| h.blocks());
    let at = |at: [i32; 3]| Block {
        at,
        material: PLATE,
    };
    assert_eq!(build(&[]), Err(Refused::Empty));
    assert_eq!(
        build(&[at([0; 3]), at([i32::MAX, 0, 0])]),
        Err(Refused::TooLarge)
    );
    assert_eq!(build(&[at([i32::MIN; 3])]), Err(Refused::TooLarge));
    assert_eq!(build(&[at([0; 3]), at([1; 3])]), Ok(2), "parts later");
    let mut weightless = hearthcrag::hull::Materials {
        kg: [0; 256],
        strength: [1.0; 256],
        key: [0; 256],
    };
    let hull = |m| Hull::build(&solid_box([2; 3]), std::sync::Arc::new(m)).map(|h| h.blocks());
    weightless.kg[7] = 1;
    assert_eq!(hull(weightless), Err(Refused::BadMaterial(PLATE)));

    let mut world = scenery::world(flat_ground(16), Env::default(), 1);
    let ship = world
        .insert(5, solid([4, 2, 4], DVec3::Y * 1.0, DQuat::IDENTITY))
        .unwrap();
    let other = || solid([2; 3], DVec3::Y * 20.0, DQuat::IDENTITY);
    assert_eq!(world.insert(5, other()), Err(Unwelcome::IdTaken));
    assert_eq!(world.insert(GROUND, other()), Err(Unwelcome::IdTaken));
    let mut lost = other();
    lost.pos.x = f64::NAN;
    assert_eq!(world.insert(6, lost), Err(Unwelcome::NotFinite));

    // Broken loads and states cost one tick of that ship, not the world.
    world
        .characters
        .push(Character::new(DVec3::new(8.0, 0.0, 8.0)));
    world.characters[0].wish = DVec3::splat(f64::INFINITY);
    let mut body = world.get_mut(ship).unwrap();
    body.force.y = f64::NAN;
    body.engines.push(Engine {
        at: [0; 3],
        push: Push::Lift(f64::INFINITY),
    });
    world.step().unwrap();
    assert_eq!(world.stats.bad_loads, 1);
    world.get_mut(ship).unwrap().vel.x = f64::NAN;
    world.step().unwrap();
    assert_eq!(world.stats.bad_states, 1);
    for _ in 0..50 {
        world.step().unwrap();
    }
    assert!(
        world
            .bodies()
            .all(|(_, b)| b.is_finite() && b.pos.length() < 10.0)
    );
    assert!(world.characters[0].pos.is_finite());
}

/// Work per tick grows with the neighbours a ship has, not with the square of the fleet.
#[test]
fn far_ships_are_not_compared() {
    let mut world = scenery::world(empty_sky(), VACUUM, 1);
    let hull = Hull::build(&test_hull(24, 7, 9), palette()).unwrap();
    for i in 0..1000 {
        let at = DVec3::new((i % 100) as f64 * 40.0, 0.0, (i / 100) as f64 * 60.0);
        add(
            &mut world,
            Box::new(Body::new(hull.clone(), at, DQuat::IDENTITY)),
        );
    }
    world.step().unwrap();
    assert_eq!((world.stats.pairs, world.stats.groups), (0, 1000));
}

/// Searches large enough to be split between threads, several at a time in one group: no worker may
/// trip over another's memory, and the result may not depend on how many there are.
#[test]
fn split_searches_do_not_disturb_each_other() {
    let run = |threads: usize| {
        let env = Env {
            crushing: true,
            ..Env::default()
        };
        let mut world = scenery::world(flat_ground(140), env, threads);
        for level in 0..4 {
            let at = DVec3::new(
                3.0 * level as f64,
                4.0 + 8.02 * level as f64,
                2.0 * level as f64,
            );
            let mut slab = solid([200, 8, 100], at, DQuat::IDENTITY);
            slab.vel = DVec3::new(5.0 * level as f64, -4.0, 0.0);
            world.insert(level, slab).unwrap();
        }
        let mut touches = 0;
        for _ in 0..30 {
            world.step().unwrap();
            assert_eq!(world.stats.bad_states, 0);
            touches += world.stats.touches;
        }
        assert!(touches > 100_000);
        world.state_hash()
    };
    let one = run(1);
    for _ in 0..3 {
        assert_eq!(one, run(8));
    }
}
