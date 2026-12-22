//! Ground that comes section by section, and ships that wait for it.

use glam::{DQuat, DVec3};
use hearthcrag::body::{Body, Env};
use hearthcrag::hull::{Hull, Refused};
use hearthcrag::scenery::{palette, solid_box};
use hearthcrag::world::{Cells, Ground, Terrain, Waits, World};

type Sent = Vec<([i32; 3], Option<Cells>)>;

fn env() -> Env {
    Env {
        crushing: false,
        air_density: 0.0,
        ..Env::default()
    }
}

fn world(env: Env, threads: usize) -> World {
    World::new(Terrain::unknown(-1..8, 1e6).unwrap(), env, threads)
}

fn ship(size: [i32; 3], corner: DVec3, vel: DVec3) -> Box<Body> {
    let hull = Hull::build(&solid_box(size), palette()).unwrap();
    let mut body = Body::new(hull, corner, DQuat::IDENTITY);
    body.vel = vel;
    Box::new(body)
}

/// Rock below 0 and air above, for the sections `x` along x.
fn flat(x: std::ops::Range<i32>) -> Sent {
    let columns = x.flat_map(|x| (-12..12).map(move |z| (x, z)));
    let column =
        |(x, z)| (-1..8).map(move |y| ([x, y, z], [Ground::Empty, Ground::Soft][(y < 0) as usize]));
    columns
        .flat_map(column)
        .map(|(at, what)| (at, Some(Cells::All(what))))
        .collect()
}

#[test]
fn a_ship_waits_for_the_ground_and_goes_on_as_it_was() {
    let mut world = world(env(), 1);
    let start = DVec3::new(0.0, 60.0, 0.0);
    let vel = DVec3::new(12.0, 0.0, 0.0);
    let h = world.insert(1, ship([4; 3], start, vel)).unwrap();
    let mut mine = world.get_mut(h).unwrap();
    mine.force = DVec3::X * 1e9;
    let before = (mine.pos, mine.vel, mine.rot);
    for _ in 0..5 {
        world.step().unwrap();
        let b = world.get(h).unwrap();
        assert_eq!(b.waits(), Some(Waits::Unknown));
        assert_eq!((b.pos, b.vel, b.rot), before);
        assert_eq!(world.stats.waiting, 1);
    }
    // All but one section near it is not enough.
    let mut sent = flat(-4..4);
    let last = sent.iter().position(|s| s.0 == [0, 3, 0]).unwrap();
    let last = sent.swap_remove(last);
    world.send_ground(&sent).unwrap();
    world.step().unwrap();
    assert_eq!(world.get(h).unwrap().waits(), Some(Waits::Unknown));
    world.send_ground(&[last]).unwrap();
    world.step().unwrap();
    let b = world.get(h).unwrap();
    assert_eq!(b.waits(), None);
    // The push from before the wait is not saved up.
    assert_eq!(b.vel.x, 12.0);
    assert!(b.pos.x > before.0.x + 0.5 && b.vel.y < 0.0);
}

/// Nobody flies through a wall because it was not there yet, however fast, and it stops them once it is.
#[test]
fn a_fast_ship_stops_where_the_known_world_ends() {
    for speed in [15.0, 120.0, 700.0, 810.0, 900.0] {
        let env = Env {
            gravity: 0.0,
            ..env()
        };
        let mut world = world(env, 1);
        world.send_ground(&flat(-16..8)).unwrap();
        let h = ship([4; 3], DVec3::new(-60.0, 60.0, 0.0), DVec3::X * speed);
        let h = world.insert(1, h).unwrap();
        let mut held = 0;
        for _ in 0..400 {
            world.step().unwrap();
            let b = world.get(h).unwrap();
            held += b.waits().is_some() as u32;
            assert!(b.aabb()[1].x < 128.0, "{speed} m/s: {}", b.pos);
        }
        let b = world.get(h).unwrap();
        assert!(held > 10 && b.vel.x == speed, "{speed} m/s: {held}");
        // Now the rest, with a wall right behind the border.
        let mut rest = flat(8..40);
        for (at, cells) in &mut rest {
            if at[0] == 8 {
                *cells = Some(Cells::All(Ground::Hard));
            }
        }
        world.send_ground(&rest).unwrap();
        (0..200).for_each(|_| world.step().unwrap());
        let b = world.get(h).unwrap();
        assert!(
            b.waits().is_none() && b.aabb()[1].x < 128.5,
            "{speed} m/s: {}",
            b.pos
        );
    }
}

#[test]
fn a_ship_put_into_the_ground_is_never_thrown_out() {
    let mut world = world(env(), 1);
    world.send_ground(&flat(-6..6)).unwrap();
    // Half a block in the ground, just on it, and beside a block that reaches into it.
    let sunk = ship([4; 3], DVec3::new(-20.0, -0.5, 0.0), DVec3::ZERO);
    let rests = ship([4; 3], DVec3::new(0.0, 0.0, 0.0), DVec3::ZERO);
    let pierced = ship([4; 3], DVec3::new(20.0, 5.0, 0.0), DVec3::ZERO);
    let [sunk, rests, pierced] =
        [(1, sunk), (2, rests), (3, pierced)].map(|(id, b)| world.insert(id, b).unwrap());
    world.edit_terrain(&[([21, 6, 1], Ground::Soft)]).unwrap();
    let before = [sunk, pierced].map(|h| world.get(h).unwrap().pos);
    for _ in 0..20 {
        world.step().unwrap();
    }
    assert_eq!(before, [sunk, pierced].map(|h| world.get(h).unwrap().pos));
    let waits = |world: &World, h| world.get(h).unwrap().waits();
    assert!(
        matches!(waits(&world, sunk), Some(Waits::Inside([x, -1, _])) if (-20..-16).contains(&x))
    );
    assert_eq!(waits(&world, pierced), Some(Waits::Inside([21, 6, 1])));
    assert_eq!(waits(&world, rests), None);
    let y = world.get(rests).unwrap().aabb()[0].y;
    assert!(y.abs() < 0.02, "{y}");
    // The host lifts one and takes the block away from the other.
    world.get_mut(sunk).unwrap().pos.y += 0.5;
    world.edit_terrain(&[([21, 6, 1], Ground::Empty)]).unwrap();
    (0..60).for_each(|_| world.step().unwrap());
    for h in [sunk, pierced] {
        let b = world.get(h).unwrap();
        assert!(
            b.waits().is_none() && b.aabb()[0].y.abs() < 0.02,
            "{}",
            b.pos
        );
    }
}

/// The sections of one tick come in any order, on any number of threads, and two ships are 100,000 blocks
/// apart: the same world.
#[test]
fn order_threads_and_distance_do_not_matter() {
    let far = 100_000;
    let mut hashes = Vec::new();
    for (threads, backwards) in [(1, false), (1, true), (8, false), (8, true)] {
        let mut world = world(
            Env {
                crushing: true,
                ..env()
            },
            threads,
        );
        let here = ship(
            [6, 4, 6],
            DVec3::new(0.0, 9.0, 0.0),
            DVec3::new(4.0, -30.0, 0.0),
        );
        let there = DVec3::new((far * 16) as f64, 9.0, 0.0);
        let there = ship([6, 4, 6], there, DVec3::new(4.0, -30.0, 0.0));
        let ships = [(1, here), (2, there)].map(|(id, b)| world.insert(id, b).unwrap());
        let mut sent = flat(-4..6);
        sent.extend(flat(far - 4..far + 6));
        let mut seen = Vec::new();
        for part in sent.chunks(300) {
            let mut part = part.to_vec();
            if backwards {
                part.reverse();
            }
            world.send_ground(&part).unwrap();
            world.step().unwrap();
            seen.push(world.state_hash());
        }
        for _ in 0..40 {
            world.step().unwrap();
            seen.push(world.state_hash());
        }
        for h in ships {
            let y = world.get(h).unwrap().aabb()[0].y;
            assert!((-8.0..0.1).contains(&y), "it lies on the ground: {y}");
        }
        hashes.push(seen);
    }
    hashes.iter().for_each(|h| assert!(*h == hashes[0]));
}

/// A ship slides 600 blocks over the ground, so its copy is made anew many times. Nothing of that shows.
#[test]
fn a_long_slide_is_smooth() {
    let env = Env {
        friction: 0.0,
        ..env()
    };
    // The same slide, a few blocks further on: the copies are made at other moments.
    let ends = [0.0, 5.0, 11.0].map(|shift| {
        let mut world = world(env, 1);
        world.send_ground(&flat(-6..60)).unwrap();
        let h = ship([12, 4, 8], DVec3::new(shift, 0.0, -4.0), DVec3::X * 30.0);
        let h = world.insert(1, h).unwrap();
        for tick in 0..400 {
            world.step().unwrap();
            let b = world.get(h).unwrap();
            let low = b.aabb()[0].y;
            assert!(
                b.waits().is_none() && low.abs() < 0.02,
                "tick {tick}: {low}"
            );
            assert!(
                (b.vel.x - 30.0).abs() < 1e-6 && b.vel.y.abs() < 0.05,
                "{}",
                b.vel
            );
        }
        world.get(h).unwrap().pos - DVec3::X * shift
    });
    assert!((ends[0] - ends[1]).length() < 1e-3 && (ends[0] - ends[2]).length() < 1e-3);
}

#[test]
fn what_cannot_be_ground_is_refused_as_a_whole() {
    let mut world = world(env(), 1);
    let hash = world.state_hash();
    let solid = Some(Cells::All(Ground::Soft));
    let bad = [
        ([0, 0, 0], solid.clone()),
        ([0, 8, 0], solid.clone()),
        ([i32::MIN, 0, 0], solid.clone()),
    ];
    let named = vec![
        ([0, 128, 0], Refused::Outside),
        ([i32::MIN, 0, 0], Refused::Outside),
    ];
    assert_eq!(world.send_ground(&bad), Err(named));
    assert_eq!(world.state_hash(), hash);
    // A change where nothing was sent is no mistake: the section will have it.
    world.edit_terrain(&[([1, 1, 1], Ground::Soft)]).unwrap();
    assert_eq!(world.state_hash(), hash);
    world.send_ground(&[([0, 0, 0], solid)]).unwrap();
    assert!(world.state_hash() != hash && world.terrain().get([1, 1, 1]) == Ground::Soft);
    world.send_ground(&[([0, 0, 0], None)]).unwrap();
    assert_eq!(world.state_hash(), hash);
}

/// A section that is sent again, because it was changed behind the host's back, is noticed by those it
/// concerns: one that rests on it, and one in the air that found nothing near before.
#[test]
fn a_section_sent_again_wakes_who_is_near() {
    let mut world = world(env(), 1);
    world.send_ground(&flat(-8..8)).unwrap();
    let rests = ship([4; 3], DVec3::new(2.0, 0.0, 2.0), DVec3::ZERO);
    let rests = world.insert(1, rests).unwrap();
    let above = ship([4; 3], DVec3::new(66.0, 18.0, 2.0), DVec3::ZERO);
    let above = world.insert(2, above).unwrap();
    (0..5).for_each(|_| world.step().unwrap());
    // A floor right under the one in the air, before it has fallen far.
    let y = world.get(above).unwrap().aabb()[0].y;
    assert!((16.5..18.0).contains(&y), "{y}");
    let mut floor = [0; 64];
    // The lowest layer of the section.
    floor[..4].fill(u64::MAX);
    let floor = Some(Cells::Soft(Box::new(floor)));
    world.send_ground(&[([4, 1, 0], floor)]).unwrap();
    for _ in 0..40 {
        world.step().unwrap();
    }
    let y = world.get(above).unwrap().aabb()[0].y;
    assert!((y - 17.0).abs() < 0.02, "it fell through to {y}");
    assert_eq!(world.stats.touches, 0, "both are at rest");
    let none = Some(Cells::All(Ground::Empty));
    world.send_ground(&[([0, -1, 0], none)]).unwrap();
    (0..15).for_each(|_| world.step().unwrap());
    let y = world.get(rests).unwrap().aabb()[0].y;
    assert!(y < -1.0, "it hangs at {y}");
}

/// Also empty ground can be taken away, and then a ship that had it must not go on.
#[test]
fn a_ship_waits_again_when_ground_is_unloaded() {
    let mut world = world(env(), 1);
    let sent = flat(-4..4);
    world.send_ground(&sent).unwrap();
    let h = ship([4; 3], DVec3::new(2.0, 60.0, 2.0), DVec3::ZERO);
    let h = world.insert(1, h).unwrap();
    let waits = |world: &mut World| {
        world.step().unwrap();
        world.get(h).unwrap().waits()
    };
    assert_eq!(waits(&mut world), None);
    world.send_ground(&[([0, 3, 0], None)]).unwrap();
    assert_eq!(waits(&mut world), Some(Waits::Unknown));
    world.send_ground(&sent).unwrap();
    assert_eq!(waits(&mut world), None);
}

/// Something fast comes near a ship at rest. That ship needs a larger copy of the ground now, and goes on
/// resting on the same blocks.
#[test]
fn a_ship_at_rest_does_not_feel_a_larger_copy() {
    let mut world = world(env(), 1);
    world.send_ground(&flat(-12..12)).unwrap();
    let rests = ship([8, 4, 8], DVec3::new(0.0, 0.0, 0.0), DVec3::ZERO);
    let rests = world.insert(1, rests).unwrap();
    (0..40).for_each(|_| world.step().unwrap());
    assert_eq!(world.stats.touches, 0, "it rests");
    let before = world.get(rests).unwrap().pos;
    let flies = ship([4; 3], DVec3::new(-55.0, 6.0, 2.0), DVec3::X * 700.0);
    world.insert(2, flies).unwrap();
    for _ in 0..4 {
        world.step().unwrap();
        let moved = (world.get(rests).unwrap().pos - before).length();
        assert!(moved < 1e-3, "it moved by {moved}");
    }
}
