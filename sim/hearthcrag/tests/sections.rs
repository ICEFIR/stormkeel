//! Ground that comes section by section, and ships that wait for it.

use glam::{DQuat, DVec3};
use hearthcrag::body::{Body, Env};
use hearthcrag::hull::{Hull, Refused};
use hearthcrag::record::Record;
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

// ---- Found in review.

fn block(at: f64) -> Box<Body> {
    ship([1; 3], DVec3::splat(at), DVec3::ZERO)
}

fn one_layer(env: Env) -> World {
    World::new(Terrain::unknown(0..1, 1e6).unwrap(), env, 1)
}

fn air(at: [i32; 3]) -> ([i32; 3], Option<Cells>) {
    (at, Some(Cells::All(Ground::Empty)))
}

/// A blow makes a ship far faster than it could have become by itself. It still does not get into ground
/// that nobody knows, and the wall that comes with that ground stops it.
#[test]
fn a_blow_throws_nobody_into_unknown_ground() {
    let still = Env {
        gravity: 0.0,
        ..env()
    };
    for known in [true, false] {
        let mut world = one_layer(still);
        let ends = if known { 24 } else { 12 };
        let sent: Sent = (-12..ends)
            .flat_map(|x| (-10..10).map(move |z| air([x, 0, z])))
            .collect();
        world.send_ground(&sent).unwrap();
        let wall = [([192, 8, 8], Ground::Hard)];
        world.edit_terrain(&wall).unwrap();
        // A frame that is hollow in the middle, so that the wall would go through unnoticed.
        let mut frame = solid_box([160, 3, 1]);
        frame.retain(|b| b.at[1] != 1 || b.at[0] == 0 || b.at[0] == 159);
        let hull = Hull::build(&frame, palette()).unwrap();
        let frame = Body::new(hull, DVec3::new(24.0, 7.0, 8.0), DQuat::IDENTITY);
        let frame = world.insert(1, Box::new(frame)).unwrap();
        let mut heavy = palette();
        std::sync::Arc::get_mut(&mut heavy).unwrap().kg[1] = 100_000;
        let hull = Hull::build(&solid_box([20, 3, 3]), heavy).unwrap();
        let mut ram = Body::new(hull, DVec3::new(4.0, 7.0, 7.0), DQuat::IDENTITY);
        ram.vel.x = 700.0;
        let ram = world.insert(2, Box::new(ram)).unwrap();
        world.step().unwrap();
        // Once it has stopped, it is out of the way. Against one that stood still but had its speed there would
        // be no end of contacts.
        assert!(world.stats.touches < 30, "{}", world.stats.touches);
        world.remove(ram);
        let bow = |world: &World| world.get(frame).unwrap().aabb()[1].x;
        assert!(bow(&world) <= 192.01, "known {known}: {}", bow(&world));
        let thrown = world.get(frame).unwrap().vel;
        if known {
            continue;
        }
        assert!(thrown.x > 300.0, "{thrown}");
        for _ in 0..2 {
            world.step().unwrap();
            let b = world.get(frame).unwrap();
            assert_eq!((b.waits(), b.vel), (Some(Waits::Unknown), thrown));
        }
        let rest: Sent = (12..36)
            .flat_map(|x| (-10..10).map(move |z| air([x, 0, z])))
            .collect();
        world.send_ground(&rest).unwrap();
        world.edit_terrain(&wall).unwrap();
        for _ in 0..5 {
            world.step().unwrap();
            assert!(bow(&world) <= 192.01, "{}", bow(&world));
        }
        assert!(
            bow(&world) > 191.9,
            "it flew on to the wall: {}",
            bow(&world)
        );
    }
}

/// There is no way out within reach, so no contact shows that it is inside.
#[test]
fn a_ship_buried_deep_in_the_ground_waits() {
    for size in [1, 3] {
        let mut world = one_layer(env());
        let hard = Some(Cells::All(Ground::Hard));
        let near = (0..9).map(|i| ([i % 3 - 1, 0, i / 3 - 1], hard.clone()));
        world.send_ground(&near.collect::<Sent>()).unwrap();
        let h = world
            .insert(1, ship([size; 3], DVec3::splat(7.0), DVec3::ZERO))
            .unwrap();
        for _ in 0..3 {
            world.step().unwrap();
            let b = world.get(h).unwrap();
            assert_eq!(b.waits(), Some(Waits::Inside([7, 7, 7])));
            assert_eq!(b.vel, DVec3::ZERO);
        }
    }
}

/// Worlds that go on differently never look the same.
#[test]
fn the_hash_knows_what_is_unknown() {
    let hash = |ground: Terrain| {
        let mut world = World::new(ground, env(), 1);
        world.insert(1, block(8.0)).unwrap();
        world.state_hash()
    };
    let unknown = |heights| hash(Terrain::unknown(heights, 1e6).unwrap());
    let mut all = vec![unknown(0..1), unknown(1..2), unknown(0..2), unknown(-1..1)];
    let grid = hearthcrag::grid::BitGrid::new([1; 3]);
    all.push(hash(Terrain::new(&grid, [0; 3], 1e6).unwrap()));
    all.sort_unstable();
    all.dedup();
    assert_eq!(all.len(), 5);

    // Two parked ships that differ in nothing but whether they have moved.
    let parked = |entered: bool| {
        let mut world = one_layer(env());
        let hull = Hull::build(&solid_box([1; 3]), palette()).unwrap();
        let record = block(8.0).record(0).unwrap();
        let body = Record { entered, ..record }.restore(hull, &[]).unwrap();
        let h = world.insert(1, body).unwrap();
        let there = world.state_hash();
        world.park(h).unwrap();
        [there, world.state_hash()]
    };
    let (moved, new) = (parked(true), parked(false));
    assert!(moved[0] != new[0] && moved[1] != new[1]);
}

/// A ship that had moved goes on after a restart as it would have, also with a block inside.
#[test]
fn a_restart_remembers_who_has_moved() {
    let mut world = one_layer(env());
    world.send_ground(&[air([0; 3])]).unwrap();
    let h = world.insert(1, block(8.0)).unwrap();
    world.step().unwrap();
    world.edit_terrain(&[([8; 3], Ground::Hard)]).unwrap();
    let b = world.get(h).unwrap();
    let bytes = b.record(world.tick()).unwrap().to_bytes();
    let record = Record::from_bytes(&bytes).unwrap();
    let hull = Hull::build_in(record.room, &b.hull().block_list(), palette()).unwrap();
    let mut again = World::new(world.terrain().clone(), world.env, 1);
    let twin = again.insert(1, record.restore(hull, &[]).unwrap()).unwrap();
    for _ in 0..3 {
        world.step().unwrap();
        again.step().unwrap();
        let (a, b) = (world.get(h).unwrap(), again.get(twin).unwrap());
        assert_eq!((a.waits(), b.waits()), (None, None));
        assert!((a.pos - b.pos).length() < 0.01, "{} {}", a.pos, b.pos);
    }
    // One that never moved is stored like that too.
    let new = one_layer(env()).insert(1, block(8.0)).is_ok();
    assert!(new && !block(8.0).record(0).unwrap().entered && record.entered);
}

#[test]
fn waiting_changes_nothing_and_ends_with_its_cause() {
    let mut world = one_layer(env());
    let mut spins = block(8.0);
    spins.spin = DVec3::X * 200.0;
    let h = world.insert(1, spins).unwrap();
    let before = world.get(h).unwrap().spin;
    for _ in 0..3 {
        world.step().unwrap();
        let b = world.get(h).unwrap();
        assert_eq!((b.waits(), b.spin), (Some(Waits::Unknown), before));
    }
    // It is limited once it moves, as scrap always is.
    world.set_terrain(hearthcrag::scenery::empty_sky());
    world.step().unwrap();
    let b = world.get(h).unwrap();
    assert_eq!((b.waits(), world.stats.waiting), (None, 0));
    assert!(b.vel.y < 0.0 && b.spin.length() < 100.0);
}

/// What was said twice in one call counts as it was said last, and nobody notices the first.
#[test]
fn the_last_word_about_a_section_counts() {
    let mut hashes = Vec::new();
    for twice in [false, true] {
        let mut world = one_layer(env());
        world.send_ground(&[air([0; 3])]).unwrap();
        world.insert(1, block(8.0)).unwrap();
        world.step().unwrap();
        let hard = ([0; 3], Some(Cells::All(Ground::Hard)));
        let said = [hard, ([0; 3], None), air([0; 3])];
        world
            .send_ground(&said[if twice { 0 } else { 2 }..])
            .unwrap();
        hashes.push(world.state_hash());
        world.step().unwrap();
        hashes.push(world.state_hash());
    }
    assert_eq!(hashes[..2], hashes[2..]);
}

/// A ship may lie across all axes and be as fast as any, and still every cell of the ground around it has
/// a number, in memory that a server has.
#[test]
fn a_hull_too_large_for_its_ground_is_refused() {
    // Found in review: one block thick, but turned it would need 8 billion cells.
    let side = 1792;
    let rim = |i: i32| [[i, 0, 0], [i, side - 1, 0], [0, i, 0], [side - 1, i, 0]];
    let frame: Vec<_> = (0..side)
        .flat_map(rim)
        .map(|at| hearthcrag::hull::Block { at, material: 1 })
        .collect();
    let refused = Hull::build(&frame, palette()).err();
    assert_eq!(refused, Some(Refused::TooLarge));
    assert!(Hull::build(&solid_box([1264, 8, 8]), palette()).is_ok());
    let refused = Hull::build(&solid_box([1265, 8, 8]), palette()).err();
    assert_eq!(refused, Some(Refused::TooLarge));
}

/// A ship breaks through the ground at a slant, so its copy is made anew with other numbers for the same
/// cells while blocks break. What breaks is always ground that the ship was at.
#[test]
fn what_breaks_is_where_the_ship_is() {
    let env = Env {
        gravity: 0.0,
        crushing: true,
        ..env()
    };
    let mut world = World::new(Terrain::unknown(-20..8, 1e4).unwrap(), env, 1);
    let ground = (0..40 * 28 * 6).map(|i| {
        let at = [i % 40 - 4, i / 240 - 20, i / 40 % 6 - 3];
        let what = [Ground::Soft, Ground::Empty][(at[1] >= 0) as usize];
        (at, Some(Cells::All(what)))
    });
    world.send_ground(&ground.collect::<Sent>()).unwrap();
    let vel = DVec3::new(90.0, -60.0, 0.0);
    let h = world
        .insert(1, ship([8; 3], DVec3::new(0.0, 4.0, 0.0), vel))
        .unwrap();
    let mut dug = 0;
    for _ in 0..40 {
        let from = world.get(h).unwrap().aabb();
        world.step().unwrap();
        let to = world.get(h).unwrap().aabb();
        let (lo, hi) = (from[0].min(to[0]) - 1.5, from[1].max(to[1]) + 1.5);
        for cell in &world.wreckage.terrain {
            let c = DVec3::from_array(cell.map(f64::from)) + 0.5;
            assert!(
                c.cmpge(lo).all() && c.cmple(hi).all(),
                "{cell:?}: {lo} {hi}"
            );
            assert_eq!(world.terrain().get(*cell), Ground::Empty);
        }
        dug += world.wreckage.terrain.len();
    }
    let b = world.get(h).unwrap();
    assert!(
        dug > 1000 && b.pos.x > 40.0 && b.pos.y < -20.0,
        "{dug} {}",
        b.pos
    );
}

/// A ship that has stopped at the border takes no part in the rest of the tick, however many short steps
/// others need: no pull, no push and no rounding. It waits with the speed it had when it stopped.
#[test]
fn nothing_acts_on_a_ship_that_has_stopped() {
    // The fall speed that it has after the quarter tick in which it stops: by gravity alone, or thrown
    // down by a ram that hits it above the middle.
    for (bottom, falls) in [(7.0, -0.122_625), (9.0, -7.641_880_08)] {
        let mut world = one_layer(env());
        let sent = (-12..12).flat_map(|x| (-10..10).map(move |z| air([x, 0, z])));
        world.send_ground(&sent.collect::<Sent>()).unwrap();
        let mut frame = solid_box([160, 3, 1]);
        frame.retain(|b| b.at[1] != 1 || b.at[0] == 0 || b.at[0] == 159);
        let hull = Hull::build(&frame, palette()).unwrap();
        let frame = Body::new(hull, DVec3::new(24.0, 7.0, 8.0), DQuat::IDENTITY);
        let frame = world.insert(1, Box::new(frame)).unwrap();
        let mut heavy = palette();
        std::sync::Arc::get_mut(&mut heavy).unwrap().kg[1] = 100_000;
        let hull = Hull::build(&solid_box([20, 3, 3]), heavy).unwrap();
        let corner = DVec3::new(4.0, bottom, 7.0);
        let mut ram = Body::new(hull, corner, DQuat::IDENTITY);
        ram.vel.x = 700.0;
        world.insert(2, Box::new(ram)).unwrap();
        // One close behind keeps the others in short steps.
        let behind = DVec3::new(3.0, 8.0, 8.0);
        world
            .insert(3, ship([1; 3], behind, DVec3::X * 701.0))
            .unwrap();
        world.step().unwrap();
        let b = world.get(frame).unwrap();
        let (vel, spin) = (b.vel, b.spin);
        assert!(b.aabb()[1].x < 192.0 && vel.x > 300.0, "{vel}");
        assert!((vel.y - falls).abs() < 1e-6, "{} instead of {falls}", vel.y);
        for _ in 0..2 {
            world.step().unwrap();
            let b = world.get(frame).unwrap();
            assert_eq!(
                (b.waits(), b.vel, b.spin),
                (Some(Waits::Unknown), vel, spin)
            );
        }
    }
}

/// A ram that hits a pipe from behind loses a block after the pipe has stopped. What lay behind that block
/// makes it look for contacts again, but not with the pipe.
#[test]
fn damage_does_not_bring_back_a_ship_that_has_stopped() {
    let still = Env {
        gravity: 0.0,
        crushing: true,
        ..env()
    };
    let mut world = one_layer(still);
    let sent = (-12..12).flat_map(|x| (-10..10).map(move |z| air([x, 0, z])));
    world.send_ground(&sent.collect::<Sent>()).unwrap();
    world.edit_terrain(&[([35, 10, 10], Ground::Hard)]).unwrap();
    let strong = |kg: Option<u32>| {
        let mut palette = palette();
        let p = std::sync::Arc::get_mut(&mut palette).unwrap();
        (p.strength[1], p.strength[2]) = (f64::INFINITY, 1.0);
        kg.into_iter().for_each(|kg| p.kg[1..3].fill(kg));
        palette
    };
    let mut pipe = solid_box([160, 17, 17]);
    pipe.retain(|b| b.at[1..].iter().any(|&v| v == 0 || v == 16));
    let hull = Hull::build(&pipe, strong(None)).unwrap();
    let pipe = Body::new(hull, DVec3::X * 24.0, DQuat::IDENTITY);
    let pipe = world.insert(1, Box::new(pipe)).unwrap();
    let mut blocks = solid_box([17; 3]);
    let weak = |b: &&mut hearthcrag::hull::Block| b.at == [16, 10, 10];
    blocks.iter_mut().find(weak).unwrap().material = 2;
    let hull = Hull::build(&blocks, strong(Some(100_000))).unwrap();
    let mut ram = Body::new(hull, DVec3::X * 7.0, DQuat::IDENTITY);
    ram.vel.x = 700.0;
    world.insert(2, Box::new(ram)).unwrap();
    world.step().unwrap();
    assert_eq!(world.wreckage.blocks.len(), 1);
    let b = world.get(pipe).unwrap();
    assert!(b.aabb()[1].x < 192.0, "it stopped");
    assert!((b.vel.x - 678.778_668).abs() < 1e-5, "{}", b.vel);
    assert_eq!((b.vel.y, b.vel.z, b.spin), (0.0, 0.0, DVec3::ZERO));
}

/// A ship that is stuck is only looked at again when something changed. Whatever that is, it is noticed.
#[test]
fn a_stuck_ship_notices_every_way_out() {
    for way in 0..5 {
        let mut world = world(env(), 1);
        world.send_ground(&flat(-6..6)).unwrap();
        world
            .edit_terrain(&[([3, 40, 3], Ground::Hard), ([5, 40, 3], Ground::Hard)])
            .unwrap();
        let h = ship([8, 4, 8], DVec3::new(1.0, 38.0, 1.0), DVec3::ZERO);
        let h = world.insert(1, h).unwrap();
        let waits = |world: &mut World| {
            world.step().unwrap();
            world.get(h).unwrap().waits()
        };
        for _ in 0..3 {
            assert_eq!(waits(&mut world), Some(Waits::Inside([3, 40, 3])));
        }
        // With its opposite, so that the ship stays where it is.
        let gone = |x: i32| {
            [[x, 2, 2], [7 - x, 1, 5]].map(|at| hearthcrag::hull::Block { at, material: 0 })
        };
        match way {
            // One goes and the other is still there.
            0 => {
                world.edit_terrain(&[([3, 40, 3], Ground::Empty)]).unwrap();
                assert_eq!(waits(&mut world), Some(Waits::Inside([5, 40, 3])));
                world.edit_terrain(&[([5, 40, 3], Ground::Empty)]).unwrap();
            }
            1 => world.send_ground(&[air([0, 2, 0])]).unwrap(),
            2 => world.get_mut(h).unwrap().pos.y += 4.0,
            // The ship makes room by itself.
            3 => {
                world.edit(h, &gone(2)).unwrap().unwrap();
                assert_eq!(waits(&mut world), Some(Waits::Inside([5, 40, 3])));
                world.edit(h, &gone(4)).unwrap().unwrap();
            }
            _ => world.set_terrain(hearthcrag::scenery::empty_sky()),
        }
        assert_eq!(waits(&mut world), None, "way {way}");
        // Another change far away is none.
        world.edit_terrain(&[([-60, 3, 3], Ground::Soft)]).unwrap();
        assert_eq!(waits(&mut world), None);
    }
}

/// A ship that is stuck by a hair needs a larger copy of the ground. That copy begins elsewhere, and there a
/// rounding decides otherwise. Whether something close by made it look again before must not matter.
#[test]
fn a_stuck_ship_remembers_nothing_from_an_older_copy() {
    let ends = [false, true].map(|again| {
        let mut world = one_layer(env());
        let sent = (-12..12).flat_map(|x| (-12..12).map(move |z| air([x, 0, z])));
        world.send_ground(&sent.collect::<Sent>()).unwrap();
        world.edit_terrain(&[([8, 0, 8], Ground::Hard)]).unwrap();
        let h = ship([1; 3], DVec3::new(8.0, 0.9, 8.0), DVec3::ZERO);
        let h = world.insert(1, h).unwrap();
        world.step().unwrap();
        let stuck = Some(Waits::Inside([8, 0, 8]));
        assert_eq!(world.get(h).unwrap().waits(), stuck);
        world.get_mut(h).unwrap().vel.x = 700.0;
        for ground in [Ground::Hard, Ground::Empty].into_iter().filter(|_| again) {
            world.edit_terrain(&[([10, 0, 10], ground)]).unwrap();
        }
        let before = world.state_hash();
        world.step().unwrap();
        (before, world.state_hash(), world.get(h).unwrap().pos)
    });
    assert_eq!(ends[0], ends[1]);
}

/// With this key the block in the middle adds nothing to the fingerprint, and the ship's middle stays where
/// it is too. It is gone all the same, and with it what was stuck.
#[test]
fn a_block_without_a_mark_is_missed_as_well() {
    let ends = [false, true].map(|again| {
        let mut world = one_layer(env());
        let sent = (-12..12).flat_map(|x| (-12..12).map(move |z| air([x, 0, z])));
        world.send_ground(&sent.collect::<Sent>()).unwrap();
        world.edit_terrain(&[([8; 3], Ground::Hard)]).unwrap();
        let mut unmarked = palette();
        std::sync::Arc::get_mut(&mut unmarked).unwrap().key[1] = 0xcbc2_5cd4_a2f3_62c5;
        let hull = Hull::build(&solid_box([3; 3]), unmarked).unwrap();
        let ship = Body::new(hull, DVec3::splat(7.0), DQuat::IDENTITY);
        let h = world.insert(1, Box::new(ship)).unwrap();
        world.step().unwrap();
        let b = world.get(h).unwrap();
        assert_eq!(b.waits(), Some(Waits::Inside([8; 3])));
        let was = (b.pos, b.hull().fingerprint());
        world.break_blocks(h, &[[1; 3]]);
        let b = world.get(h).unwrap();
        assert_eq!((b.pos, b.hull().fingerprint()), was, "nothing shows it");
        assert_eq!(b.hull().blocks(), 26);
        for ground in [Ground::Hard, Ground::Empty].into_iter().filter(|_| again) {
            world.edit_terrain(&[([10; 3], ground)]).unwrap();
        }
        let before = world.state_hash();
        world.step().unwrap();
        assert_eq!(world.get(h).unwrap().waits(), None);
        (before, world.state_hash())
    });
    assert_eq!(ends[0], ends[1]);
}
