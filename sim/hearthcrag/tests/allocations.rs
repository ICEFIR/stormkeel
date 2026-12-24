//! A warm tick takes no memory: ships in flight, at rest and pressed together all reuse what they have,
//! and so do characters and searches that run on several threads.

use std::alloc::{GlobalAlloc, Layout, System};
use std::sync::atomic::{AtomicU64, Ordering};

use glam::{DQuat, DVec3};
use hearthcrag::body::{Body, Env};
use hearthcrag::character::Character;
use hearthcrag::drive::{Ask, Drive};
use hearthcrag::hull::Hull;
use hearthcrag::pilot::{Auto, Manner, Pilot, Wish};
use hearthcrag::scenery::{self, empty_sky, flat_ground, palette, solid_box, test_hull};
use hearthcrag::thrusters::{Aim, Levers, Make, Thruster, Thrusters};

struct Counting;

static COUNT: AtomicU64 = AtomicU64::new(0);
static BYTES: AtomicU64 = AtomicU64::new(0);

unsafe impl GlobalAlloc for Counting {
    unsafe fn alloc(&self, layout: Layout) -> *mut u8 {
        COUNT.fetch_add(1, Ordering::Relaxed);
        BYTES.fetch_add(layout.size() as u64, Ordering::Relaxed);
        unsafe { System.alloc(layout) }
    }

    unsafe fn dealloc(&self, at: *mut u8, layout: Layout) {
        unsafe { System.dealloc(at, layout) }
    }
}

#[global_allocator]
static ALLOCATOR: Counting = Counting;

#[test]
fn a_warm_tick_allocates_nothing() {
    let env = Env {
        crushing: false,
        ..Env::default()
    };
    let mut world = scenery::world(flat_ground(64), env, 1);
    let hull = Hull::build(&test_hull(32, 9, 11), palette()).unwrap();
    for (id, at) in [(1, -40.0), (2, 0.0), (3, 34.0)] {
        let at = DVec3::new(at, 0.1, 0.0);
        let ship = Box::new(Body::new(hull.clone(), at, DQuat::IDENTITY));
        world.insert(id, ship).unwrap();
    }
    let flying = world
        .insert(
            4,
            Box::new(Body::new(hull, DVec3::Y * 60.0, DQuat::IDENTITY)),
        )
        .unwrap();
    let high = DVec3::new(20.0, 5000.0, 0.0);
    world.characters.push(Character::new(high));
    let deck = DVec3::new(16.0, 9.0, 5.5);
    world.characters.push(Character::on_deck(flying, deck));
    let pushed = world.bodies().nth(1).unwrap().0;
    let mut tick = || {
        let mut b = world.get_mut(flying).unwrap();
        b.force = DVec3::Y * b.mass() * 9.81;
        // Keeps one ship pressed against its neighbour.
        let mut b = world.get_mut(pushed).unwrap();
        b.force = DVec3::X * b.mass() * 8.0;
        world.step().unwrap();
        world.stats
    };
    for _ in 0..200 {
        tick();
    }
    let before = COUNT.load(Ordering::Relaxed);
    let contacts: u64 = (0..200).map(|_| tick().contacts).sum();
    assert!(contacts > 1000);
    assert_eq!(COUNT.load(Ordering::Relaxed) - before, 0);
    drop(world);

    // A deck of 12,000 blocks sliding over the ground, searched by eight threads.
    let env = Env {
        friction: 0.0,
        ..env
    };
    let mut world = scenery::world(flat_ground(150), env, 8);
    let hull = Hull::build(&solid_box([120, 10, 100]), palette()).unwrap();
    let start = DVec3::new(-60.0, 0.0, -50.0);
    let mut ship = Box::new(Body::new(hull, start, DQuat::IDENTITY));
    ship.vel = DVec3::X * 10.0;
    world.insert(1, ship).unwrap();
    (0..40).for_each(|_| world.step().unwrap());
    let before = BYTES.load(Ordering::Relaxed);
    let touches: u64 = (0..40)
        .map(|_| {
            world.step().unwrap();
            world.stats.touches
        })
        .sum();
    assert!(touches > 400_000);
    // Which thread takes which part is chance, so buffers may still grow now and then, and the thread
    // pool keeps a queue. One search of this deck would take 3 MB if it started from nothing.
    let bytes = BYTES.load(Ordering::Relaxed) - before;
    assert!(bytes < 1_000_000, "{bytes} bytes in 40 ticks");

    a_helm_takes_no_memory();
}

/// Part of the one test, because the count is of the whole process.
fn a_helm_takes_no_memory() {
    let env = Env::default();
    let hull = Hull::build(&solid_box([12, 3, 5]), palette()).unwrap();
    let ship = Body::new(hull, DVec3::ZERO, DQuat::from_rotation_x(0.1));
    let make = |aim| Make {
        aim,
        strongest: 4.0 * ship.mass(),
        back: 0.5,
        swing: 0.3,
        swing_time: 0.2,
        spool: 0.2,
        top: 30.0,
        cruise: 1.0,
        cost: 1.0,
        draws: 0.0,
    };
    let makes = [make(Aim::Nozzle), make(Aim::Lift)];
    let one = |i: i32| Thruster {
        at: [i % 12, 0, i / 12],
        way: [DVec3::X, DVec3::Y][i as usize % 2],
        make: i as usize % 2,
        power: 1.0,
    };
    let all: Vec<_> = (0..60).map(one).collect();
    let mut thrusters = Thrusters::new(&makes, &all).unwrap();
    let (mut pilot, can) = (Pilot::default(), thrusters.envelope(&ship));
    let manner = Manner {
        ahead: 20.0,
        side: 5.0,
        climb: 5.0,
        turn: 1.0,
    };
    let mut tick = |i: u32| {
        let turn = f64::from(i % 3) - 1.0;
        let hands = (
            Levers::default(),
            Wish {
                ahead: 1.0,
                turn,
                ..Wish::default()
            },
        );
        let order = pilot.steer(&ship, &env, &can, &manner, &Auto::human(3), hands);
        let given = thrusters.share_out(&ship, &order);
        pilot.told(&ship, &env, given);
    };
    (0..10).for_each(&mut tick);
    let before = COUNT.load(Ordering::Relaxed);
    (10..200).for_each(&mut tick);
    assert_eq!(COUNT.load(Ordering::Relaxed), before);

    let mut world = scenery::world(empty_sky(), env, 1);
    let ship = world.insert(1, Box::new(ship)).unwrap();
    let mut drive = Drive::new(Thrusters::new(&makes, &all).unwrap());
    let mut ship = world.get_mut(ship).unwrap();
    let mut tick = |i: usize| {
        let ask = Ask {
            generation: (i / 40 % 4) as u8,
            bound: Some((DVec3::X, 1.0)),
            ..Ask::default()
        };
        drive.set_power([(i % 60, 0.5)].into_iter());
        drive.steer(&mut ship, &env, (i % 7 > 0).then_some(&ask));
    };
    (0..10).for_each(&mut tick);
    let before = COUNT.load(Ordering::Relaxed);
    (10..200).for_each(&mut tick);
    assert_eq!(COUNT.load(Ordering::Relaxed), before);
}
