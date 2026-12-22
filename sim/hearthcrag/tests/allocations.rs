//! A warm tick takes no memory: ships in flight, at rest and pressed together all reuse what they have,
//! and so do characters and searches that run on several threads.

use std::alloc::{GlobalAlloc, Layout, System};
use std::sync::atomic::{AtomicU64, Ordering};

use glam::{DQuat, DVec3};
use hearthcrag::body::{Body, Env};
use hearthcrag::character::Character;
use hearthcrag::hull::Hull;
use hearthcrag::scenery::{flat_ground, palette, solid_box, test_hull};
use hearthcrag::world::World;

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
    let mut world = World::new(flat_ground(64), env, 1);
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
    let mut world = World::new(flat_ground(150), env, 8);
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
}
