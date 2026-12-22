//! The host changes single cells of the ground while ships are around.

use std::collections::BTreeMap;

use glam::{DQuat, DVec3};
use hearthcrag::body::{Body, Env, Load};
use hearthcrag::grid::Shape;
use hearthcrag::hull::{Hull, Refused};
use hearthcrag::scenery::{self, flat_ground, palette, solid_box};
use hearthcrag::world::{Ground, MAX_CHANGES, World};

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

fn space() -> Env {
    Env {
        gravity: 0.0,
        ..still()
    }
}

/// Everything over an area of the flat ground, down to its bottom.
fn floor(half: i32, to: Ground) -> Vec<([i32; 3], Ground)> {
    let side = half * 2;
    let cell = |i: i32| {
        [
            i % side - half,
            i / (side * side) - 4,
            i / side % side - half,
        ]
    };
    (0..side * side * 4).map(|i| (cell(i), to)).collect()
}

/// The ground changes while the host has a ship somewhere else for a moment. When the ship is back before
/// the step, by the host's hand or because it was somewhere impossible, what it remembers of the ground is
/// out of date.
#[test]
fn ground_changes_behind_a_ships_back() {
    for away in [DVec3::Y * 1e4, DVec3::X * f64::INFINITY, DVec3::NAN] {
        for by_hand in [true, false] {
            // The host cannot undo what it never says, so only impossible places are put right.
            if !by_hand && away.is_finite() {
                continue;
            }
            // The floor goes.
            let mut world = scenery::world(flat_ground(24), still(), 1);
            let h = world
                .insert(1, ship([4; 3], DVec3::Y * 2.0, DVec3::ZERO))
                .unwrap();
            (0..80).for_each(|_| world.step().unwrap());
            let home = world.get(h).unwrap().pos;
            world.get_mut(h).unwrap().pos += away;
            world.edit_terrain(&floor(5, Ground::Empty)).unwrap();
            if by_hand {
                world.get_mut(h).unwrap().pos = home;
            }
            (0..20).for_each(|_| world.step().unwrap());
            let y = world.get(h).unwrap().pos.y;
            assert!(y < -2.0, "{away}, by hand {by_hand}: hangs at {y}");

            // A block appears inside the ship.
            let mut world =
                scenery::world(scenery::terrain([-16; 3], [16; 3], |_| false), space(), 1);
            let h = world
                .insert(1, ship([4; 3], DVec3::ZERO, DVec3::ZERO))
                .unwrap();
            world.step().unwrap();
            world.get_mut(h).unwrap().pos += away;
            world.edit_terrain(&[([1; 3], Ground::Hard)]).unwrap();
            if by_hand {
                world.get_mut(h).unwrap().pos = DVec3::ZERO;
            }
            world.step().unwrap();
            assert!(
                world.stats.touches > 0,
                "{away}, by hand {by_hand}: missed the block"
            );
        }
    }
}

/// A load moves the centre of mass, and with it what a position means. Writing the old position back after
/// that puts the hull elsewhere, although the number is the one from before.
#[test]
fn an_old_position_with_a_new_balance_is_a_new_place() {
    let block = |c: [i32; 3]| c == [1, 30, 1];
    let ground = scenery::terrain([-16, -16, -16], [16, 48, 16], block);
    let mut world = scenery::world(ground, space(), 1);
    let h = world
        .insert(1, ship([4, 24, 4], DVec3::new(2.0, 12.0, 2.0), DVec3::ZERO))
        .unwrap();
    // The block is six above the ship, which is known to be near nothing.
    world.step().unwrap();
    assert_eq!(world.stats.touches, 0);
    let mut b = world.get_mut(h).unwrap();
    let home = b.pos;
    b.pos.x += 3.0;
    let load = Load {
        key: 1,
        at: DVec3::new(2.0, 1.0, 2.0),
        on: [1, 1, 1],
        kg: 1e7,
    };
    assert!(b.set_load(load));
    b.pos = home;
    // The centre is near the keel now, so the hull reaches over the block.
    let keel = world.get(h).unwrap().host_to_world(DVec3::ZERO).y;
    assert!(keel > 8.0, "{keel}");
    world.step().unwrap();
    assert!(world.stats.touches > 0, "went through it");
}

/// Whatever a host does between two steps, a ship finds the ground as if it looked for the first time: a
/// second world forgets all contacts before every step, and its ships end up in the same places.
#[test]
fn memory_of_the_ground_is_never_wrong() {
    let mut worst = 0.0f64;
    for seed in 0..300u64 {
        let mut state = seed;
        let mut roll = move |n: u64| {
            state = state.wrapping_add(0x9e37_79b9_7f4a_7c15);
            let z = (state ^ state >> 30).wrapping_mul(0xbf58_476d_1ce4_e5b9);
            let z = (z ^ z >> 27).wrapping_mul(0x94d0_49bb_1331_11eb);
            (z ^ z >> 31) % n
        };
        let env = Env {
            crushing: false,
            ..still()
        };
        let mut worlds = [0, 1].map(|_| {
            let mut w = scenery::world(flat_ground(24), env, 1);
            let h = w
                .insert(1, ship([6, 4, 6], DVec3::Y * 2.0, DVec3::ZERO))
                .unwrap();
            (w, h)
        });
        for _ in 0..12 {
            let calls: Vec<(u64, u64)> = (0..roll(5)).map(|_| (roll(6), roll(1000))).collect();
            let home = worlds.each_ref().map(|(w, h)| {
                let b = w.get(*h).unwrap();
                (b.pos, b.rot)
            });
            for (i, (w, h)) in worlds.iter_mut().enumerate() {
                for &(call, n) in &calls {
                    let at = n as f64 / 100.0 - 5.0;
                    let mut b = w.get_mut(*h).unwrap();
                    match call {
                        0 => b.pos.y += 500.0,
                        1 => b.pos.x = f64::NAN,
                        2 => (b.pos, b.rot) = home[i],
                        3 => drop(b.set_load(Load {
                            key: 1,
                            at: DVec3::new(3.0, at.abs(), 3.0),
                            on: [3, 2, 3],
                            kg: 1e6,
                        })),
                        // The whole floor, or a layer on top of it, comes or goes.
                        4 => {
                            let to = if n % 2 == 0 {
                                Ground::Empty
                            } else {
                                Ground::Hard
                            };
                            w.edit_terrain(&floor(12, to)).unwrap();
                        }
                        _ => {
                            let to = if n % 2 == 0 {
                                Ground::Empty
                            } else {
                                Ground::Soft
                            };
                            let top = (0..576).map(|i| ([i % 24 - 12, 0, i / 24 - 12], to));
                            w.edit_terrain(&top.collect::<Vec<_>>()).unwrap();
                        }
                    }
                }
            }
            let ground = worlds[1].0.terrain().clone();
            worlds[1].0.set_terrain(ground);
            worlds.iter_mut().for_each(|(w, _)| w.step().unwrap());
            let [a, b] = worlds.each_ref().map(|(w, h)| w.get(*h).unwrap().pos);
            worst = worst.max((a - b).length());
            assert!(
                (a - b).length() < 0.05,
                "seed {seed}: {a} and {b} after {calls:?}"
            );
        }
    }
    println!("at most {worst:.4} blocks apart");
}

/// Many cells in one call are looked at together. The world has to end up as if each had come alone, to the
/// last bit, and the ground as if it had been built that way.
#[test]
fn many_cells_at_once_are_as_good_as_one_by_one() {
    let mut state = 5u64;
    let mut roll = |n: i32| {
        state = state.wrapping_add(0x9e37_79b9_7f4a_7c15);
        let x = (state ^ state >> 30).wrapping_mul(0xbf58_476d_1ce4_e5b9);
        ((x ^ x >> 27) % n as u64) as i32
    };
    let mut woken = 0;
    for round in 0..40 {
        let floor = || scenery::terrain([-70, -5, -40], [70, 40, 40], |c| c[1] < 0);
        let mut worlds = [1, 8].map(|threads| scenery::world(floor(), Env::default(), threads));
        for i in 0..8 {
            let at = DVec3::new(i as f64 * 16.0 - 56.0, 2.0 + roll(12) as f64, 0.0);
            let vel = DVec3::new(roll(9) as f64 - 4.0, -(roll(20) as f64), 0.0);
            let turn = DQuat::from_rotation_z(roll(3) as f64 * 0.4);
            for w in &mut worlds {
                let mut body = ship([4; 3], at, vel);
                body.rot = turn;
                w.insert(i + 1, body).unwrap();
            }
        }
        for tick in 0..12 {
            // A blob, a slab, or cells far apart; new, gone or hard, some of them twice.
            let (middle, wide) = (
                [roll(140) - 70, roll(40), roll(80) - 40],
                [1, 3, 20, 200][roll(4) as usize],
            );
            let mut cells = Vec::new();
            for _ in 0..[1, 5, 300, 3000][roll(4) as usize] {
                let c = [0, 1, 2].map(|a| middle[a] + roll(wide) - wide / 2);
                let c = [c[0].clamp(-70, 69), c[1].clamp(-5, 39), c[2].clamp(-40, 39)];
                let to = [Ground::Empty, Ground::Soft, Ground::Soft, Ground::Hard];
                cells.push((c, to[roll(4) as usize]));
            }
            let [together, alone] = &mut worlds;
            together.edit_terrain(&cells).unwrap();
            let last: BTreeMap<_, _> = cells.iter().copied().collect();
            for change in last {
                alone.edit_terrain(&[change]).unwrap();
            }
            let hashes = [together.state_hash(), alone.state_hash()];
            assert_eq!(hashes[0], hashes[1], "round {round}, tick {tick}");
            let shape = together.terrain().shape();
            let new = Shape::new(shape.solid.clone());
            for (is, should) in [
                (&shape.surface, &new.surface),
                (&shape.near, &new.near),
                (&shape.coarse, &new.coarse),
            ] {
                assert!(is.words() == should.words(), "round {round}, tick {tick}");
            }
            assert!(shape.brick_count == new.brick_count);
            for w in &mut worlds {
                w.step().unwrap();
            }
            let [a, b] = &worlds;
            assert_eq!(a.state_hash(), b.state_hash(), "round {round}, tick {tick}");
            woken += a.stats.touches;
        }
    }
    assert!(woken > 0);
}

/// More changes than any host has are refused as a whole, before anything is done.
#[test]
fn too_many_cells_are_refused() {
    let mut world = scenery::world(flat_ground(8), still(), 1);
    let mut cells = vec![([0, 1, 0], Ground::Soft); MAX_CHANGES + 1];
    cells[MAX_CHANGES].0 = [1, 1, 1];
    let before = world.state_hash();
    let refused = world.edit_terrain(&cells);
    assert_eq!(refused, Err(vec![([1, 1, 1], Refused::TooMany)]));
    assert_eq!(world.state_hash(), before);
    world.edit_terrain(&cells[1..]).unwrap();
    assert_eq!(world.terrain().get([1, 1, 1]), Ground::Soft);
}
