//! The host changes single cells of the ground while ships are around.

use std::collections::BTreeMap;

use glam::{DQuat, DVec3};
use hearthcrag::body::{Body, Env};
use hearthcrag::hull::{Hull, Refused};
use hearthcrag::scenery::{self, flat_ground, palette, solid_box};
use hearthcrag::world::{Ground, World};

fn ship(size: [i32; 3], pos: DVec3, vel: DVec3) -> Box<Body> {
    let hull = Hull::build(&solid_box(size), palette()).unwrap();
    let mut body = Body::new(hull, DVec3::ZERO, DQuat::IDENTITY);
    (body.pos, body.vel) = (pos, vel);
    Box::new(body)
}

fn still() -> Env {
    Env {
        air_density: 0.0,
        ..Env::default()
    }
}

/// The level of a host: what it has in every cell of the box that the engine knows.
type Level = BTreeMap<[i32; 3], Ground>;

fn compare(level: &Level, world: &World, when: &str) {
    for (at, ground) in level {
        assert_eq!(world.terrain().get(*at), *ground, "{when}: {at:?}");
    }
}

/// A block that is placed in the very tick in which a ship lands on it is crushed and reported once, so a
/// host can drop what was in it once. After every tick the engine's ground is the host's, cell by cell.
#[test]
fn a_block_placed_under_a_landing_ship_is_lost_once() {
    let mut world = scenery::world(flat_ground(24), still(), 1);
    let mut level = Level::new();
    for i in 0..32 * 32 * 12 {
        let at = [i % 32 - 16, i / 1024 - 6, i / 32 % 32 - 16];
        level.insert(at, world.terrain().get(at));
    }
    let h = world
        .insert(1, ship([8; 3], DVec3::Y * 40.0, -DVec3::Y * 200.0))
        .unwrap();
    let chest = [1, 0, 1];
    let (mut placed, mut lost, mut dug) = (false, 0, 0);
    for tick in 0..40 {
        let b = world.get(h).unwrap();
        // The last tick before the hull is where the chest goes.
        let keel = b.pos.y - 4.0;
        if !placed && keel - 1.0 < b.vel.length() * 0.05 {
            world
                .edit_terrain(&[(chest, Ground::Empty), (chest, Ground::Soft)])
                .unwrap();
            level.insert(chest, Ground::Soft);
            placed = true;
        }
        world.step().unwrap();
        for at in &world.wreckage.terrain {
            let had = level.insert(*at, Ground::Empty);
            assert_eq!(
                had,
                Some(Ground::Soft),
                "{at:?} was crushed twice or never there"
            );
            lost += (*at == chest) as u32;
            dug += 1;
        }
        compare(&level, &world, &format!("tick {tick}"));
    }
    assert!(placed && lost == 1 && dug > 20, "{placed} {lost} {dug}");
}

/// Ground that is taken away lets a ship fall, a wall put in its way stops it, also a fast one that was far
/// from everything when it was searched, and unbreakable blocks do not break.
#[test]
fn ships_meet_the_ground_as_it_is_now() {
    let mut world = scenery::world(flat_ground(60), still(), 1);
    let rests = world
        .insert(1, ship([4; 3], DVec3::new(-40.0, 2.0, 0.0), DVec3::ZERO))
        .unwrap();
    let flies = ship(
        [4; 3],
        DVec3::new(-20.0, 40.0, 0.0),
        DVec3::new(300.0, 0.0, 0.0),
    );
    let flies = world.insert(2, flies).unwrap();
    (0..2).for_each(|_| world.step().unwrap());
    // Inside the box the ground was made for: flat ground reaches from -4 to 0 with a rim of 8.
    let hole = (0..8 * 4 * 8).map(|i| ([i % 8 - 44, i / 64 - 4, i / 8 % 8 - 4], Ground::Empty));
    world.edit_terrain(&hole.collect::<Vec<_>>()).unwrap();
    (0..20).for_each(|_| world.step().unwrap());
    let y = world.get(rests).unwrap().pos.y;
    assert!(y < -1.0, "fell to {y}");
    assert!(world.get(flies).unwrap().pos.x > 200.0);

    // A wall two blocks high in front of a ship that slides at 300 m/s. The ship is as high as that.
    let env = Env {
        friction: 0.0,
        ..still()
    };
    let mut world = scenery::world(flat_ground(60), env, 1);
    let slide = ship([8, 2, 8], DVec3::new(-50.0, 1.0, 0.0), DVec3::X * 300.0);
    let slides = world.insert(1, slide).unwrap();
    world.step().unwrap();
    let wall = (0..2 * 3 * 40).map(|i| ([20 + i % 3, i / 120, i / 3 % 40 - 20], Ground::Hard));
    world.edit_terrain(&wall.collect::<Vec<_>>()).unwrap();
    (0..20).for_each(|_| world.step().unwrap());
    let b = world.get(slides).unwrap();
    assert!(b.pos.x < 24.0 && b.vel.x < 60.0, "{} {}", b.pos, b.vel);
    for x in 20..23 {
        assert_eq!(world.terrain().get([x, 0, 0]), Ground::Hard);
    }
}

/// An edit elsewhere wakes nobody. One right beside a ship at rest does not move it.
#[test]
fn a_ship_at_rest_stays_at_rest() {
    let mut world = scenery::world(flat_ground(60), still(), 1);
    let h = world
        .insert(1, ship([12, 4, 12], DVec3::Y * 2.0, DVec3::ZERO))
        .unwrap();
    (0..60).for_each(|_| world.step().unwrap());
    let before = world.get(h).unwrap().pos;
    for tick in 0..60 {
        let on = if tick % 2 == 0 {
            Ground::Soft
        } else {
            Ground::Empty
        };
        world
            .edit_terrain(&[([40, 0, tick - 30], on), ([41, -1, 3], on)])
            .unwrap();
        world.step().unwrap();
        assert_eq!(world.stats.touches, 0, "searched again for a block 30 away");
    }
    for tick in 0..60 {
        let on = if tick % 2 == 0 {
            Ground::Soft
        } else {
            Ground::Empty
        };
        world
            .edit_terrain(&[([8, 0, 0], on), ([3, -2, 3], on)])
            .unwrap();
        world.step().unwrap();
        assert!(world.stats.touches > 0);
    }
    let moved = (world.get(h).unwrap().pos - before).length();
    assert!(moved < 1e-3, "{moved}");
}

/// All of an edit happens or nothing, and one that changes nothing leaves no trace.
#[test]
fn edits_of_the_ground_are_whole() {
    let mut world = scenery::world(flat_ground(10), still(), 1);
    let hash = world.state_hash();
    let far = [i32::MAX, 0, i32::MIN];
    let bad = [
        ([0, -1, 0], Ground::Empty),
        (far, Ground::Soft),
        ([0, 90, 0], Ground::Soft),
    ];
    let named = vec![(far, Refused::Outside), ([0, 90, 0], Refused::Outside)];
    assert_eq!(world.edit_terrain(&bad), Err(named));
    let same = [
        ([0, -1, 0], Ground::Hard),
        ([0, -1, 0], Ground::Soft),
        ([0, 1, 0], Ground::Empty),
    ];
    world.edit_terrain(&same).unwrap();
    assert_eq!(world.state_hash(), hash);
    world.edit_terrain(&[([0, -1, 0], Ground::Hard)]).unwrap();
    assert!(world.state_hash() != hash);
    assert_eq!(world.terrain().get([0, -1, 0]), Ground::Hard);
    assert_eq!(world.terrain().get(far), Ground::Empty);
}
