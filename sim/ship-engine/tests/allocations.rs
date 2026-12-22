//! A warm tick takes no memory: ships in flight, at rest and pressed together all reuse what they have.

use std::alloc::{GlobalAlloc, Layout, System};
use std::sync::atomic::{AtomicU64, Ordering};

use glam::{DQuat, DVec3};
use ship_engine::body::{Body, Env};
use ship_engine::hull::Hull;
use ship_engine::scenery::{flat_ground, palette, test_hull};
use ship_engine::world::World;

struct Counting;

static COUNT: AtomicU64 = AtomicU64::new(0);

unsafe impl GlobalAlloc for Counting {
    unsafe fn alloc(&self, layout: Layout) -> *mut u8 {
        COUNT.fetch_add(1, Ordering::Relaxed);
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
    let pushed = world.bodies().nth(1).unwrap().0;
    let mut tick = || {
        let b = world.get_mut(flying).unwrap();
        b.force = DVec3::Y * b.mass() * 9.81;
        // Keeps one ship pressed against its neighbour.
        let b = world.get_mut(pushed).unwrap();
        b.force = DVec3::X * b.mass() * 8.0;
        world.step();
        world.stats
    };
    for _ in 0..200 {
        tick();
    }
    let before = COUNT.load(Ordering::Relaxed);
    let contacts: u64 = (0..200).map(|_| tick().contacts).sum();
    assert!(contacts > 1000);
    assert_eq!(COUNT.load(Ordering::Relaxed) - before, 0);
}
