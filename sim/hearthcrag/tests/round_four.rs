//! Attacks from the fourth review: a crowd must not shield anyone, nothing passes through a hull, and what
//! the engine publishes it takes back.

use glam::{DQuat, DVec3};
use hearthcrag::body::{Body, Engine, Env, Load, Push};
use hearthcrag::digest::{Digest, Digested};
use hearthcrag::group::BUDGET;
use hearthcrag::hull::{Block, Hull};
use hearthcrag::record::Record;
use hearthcrag::scenery::{self, PLATE, empty_sky, flat_ground, palette, solid_box};
use hearthcrag::world::World;
use neutron_sim::handles::SlotHandle;

const SPACE: Env = Env {
    gravity: 0.0,
    air_density: 0.0,
    friction: 0.5,
    crushing: true,
};

fn ship(size: [i32; 3], pos: DVec3, vel: DVec3) -> Box<Body> {
    let hull = Hull::build(&solid_box(size), palette()).unwrap();
    let mut body = Body::new(hull, DVec3::ZERO, DQuat::IDENTITY);
    (body.pos, body.vel) = (pos, vel);
    Box::new(body)
}

fn momentum(world: &World) -> DVec3 {
    world.bodies().map(|(_, b)| b.momentum()).sum()
}

fn energy(world: &World) -> f64 {
    world.bodies().map(|(_, b)| b.kinetic_energy()).sum()
}

/// Two thin plates that meet off centre at the highest legal speed. Neither can stop the other without
/// spinning beyond the limit. They still may not pass through each other.
#[test]
fn plates_do_not_cross_at_any_speed() {
    let env = Env {
        crushing: false,
        ..SPACE
    };
    for speed in [600.0, 950.0, 999.0, 1000.0] {
        for off in 0..12 {
            let mut world = scenery::world(empty_sky(), env, 1);
            let plate = |side: f64| {
                let at = DVec3::new(0.55, off as f64 * 0.5, 0.0) * side;
                ship([1, 12, 4], at, DVec3::X * -speed * side)
            };
            let left = world.insert(1, plate(-1.0)).unwrap();
            let right = world.insert(2, plate(1.0)).unwrap();
            let before = energy(&world);
            world.step().unwrap();
            let (l, r) = (world.get(left).unwrap(), world.get(right).unwrap());
            let at = format!("{speed} m/s, {off} off");
            // A blow without a bounce at this distance from the middle leaves a plate that much speed. The
            // rest has become spin.
            let (arm, gyration) = (off as f64 * 0.5, (144.0 + 1.0) / 12.0);
            let most = speed * arm * arm / (arm * arm + gyration);
            assert!(l.vel.x <= most * 1.05 + 1.0, "{at}: {} of {most}", l.vel.x);
            assert!(r.vel.x >= -most * 1.05 - 1.0, "{at}: {} of {most}", r.vel.x);
            assert!(momentum(&world).length() < 1e-6 * before.sqrt(), "{at}");
            assert!(energy(&world) <= before * (1.0 + 1e-9), "{at}");
        }
    }
}

/// A ram at 600 m/s, with or without a stack of slabs that press on each other nearby.
fn ram_beside_slabs(slabs: u64, side: i32, touching: bool, budget: u64) -> (usize, World) {
    let mut world = scenery::world(empty_sky(), SPACE, 1);
    world.budget = budget;
    for i in 0..slabs {
        let speed = (slabs as f64 - 1.0 - 2.0 * i as f64) * 0.5;
        let at = DVec3::Y * (2.0 * i as f64);
        let slab = ship([side, 2, side], at, DVec3::Y * speed);
        world.insert(1 + i, slab).unwrap();
    }
    let height = 2.0 * slabs as f64 + if touching { 3.0 } else { 7.0 };
    let ram = ship([8; 3], DVec3::new(-4.1, height, 0.0), DVec3::X * 600.0);
    world.insert(100, ram).unwrap();
    let target = ship([8; 3], DVec3::new(4.0, height, 0.0), DVec3::ZERO);
    world.insert(101, target).unwrap();
    let before = momentum(&world);
    let mut lost = 0;
    let ship = |world: &World, h| world.get(h).is_some_and(|b| b.id() >= 100);
    for _ in 0..4 {
        world.step().unwrap();
        let blocks = world.wreckage.blocks.iter();
        lost += blocks.filter(|(h, _)| ship(&world, *h)).count();
    }
    if world.ledger.debris == 0.0 {
        assert!((momentum(&world) - before).length() < before.length() * 1e-9);
    }
    (lost, world)
}

/// Busy work elsewhere, or right underneath, is no armour.
#[test]
fn a_crowd_does_not_soften_a_blow() {
    let (alone, _) = ram_beside_slabs(0, 1, false, BUDGET);
    assert!(alone > 400);
    for (slabs, side) in [(4, 120), (8, 160), (16, 192)] {
        for (touching, budget) in [(false, BUDGET), (true, BUDGET), (false, 0), (true, 0)] {
            let (lost, _) = ram_beside_slabs(slabs, side, touching, budget);
            // An estimate comes a little less close.
            let least = if budget == 0 { 8 } else { 9 };
            assert!(
                lost * 10 >= alone * least,
                "{slabs} slabs, touching {touching}, budget {budget}: {lost} blocks, not {alone}"
            );
        }
    }
}

/// Nor does it slow a ship that touches nothing.
#[test]
fn a_crowd_does_not_slow_a_bystander() {
    let env = Env {
        gravity: 9.81,
        friction: 0.0,
        ..SPACE
    };
    let mut world = scenery::world(flat_ground(200), env, 1);
    for i in 0..8 {
        let at = DVec3::new(-84.0, 1.0 + 2.0 * i as f64, 0.0);
        let slab = ship([160, 2, 160], at, DVec3::ZERO);
        world.insert(1 + i, slab).unwrap();
    }
    let start = DVec3::new(8.0, 4.0, 0.0);
    let h = world.insert(100, ship([8; 3], start, DVec3::Z * 600.0));
    let h = h.unwrap();
    for tick in 1..4 {
        world.step().unwrap();
        let b = world.get(h).unwrap();
        assert!((b.pos.z - 30.0 * tick as f64).abs() < 0.1, "at {}", b.pos.z);
        assert!((b.vel.z - 600.0).abs() < 1.0, "{} m/s", b.vel.z);
    }
}

/// Slabs that all meet at once give the search a million places to look at. It looks at some of them, and
/// the pile comes to rest all the same.
#[test]
fn a_search_has_an_end() {
    for slabs in [8, 32] {
        let mut world = scenery::world(empty_sky(), SPACE, 1);
        for i in 0..slabs {
            let speed = (slabs as f64 - 1.0 - 2.0 * i as f64) * 0.5;
            let at = DVec3::Y * (2.0 * i as f64);
            let slab = ship([192, 2, 192], at, DVec3::Y * speed);
            world.insert(1 + i as u64, slab).unwrap();
        }
        for tick in 0..10 {
            world.step().unwrap();
            let work = world.stats.work;
            assert!(work < 400_000, "{slabs} slabs, tick {tick}: {work}");
        }
        let heights: Vec<f64> = world.bodies().map(|(_, b)| b.pos.y).collect();
        for (_, b) in world.bodies() {
            assert!(b.vel.length() < 0.2, "{slabs} slabs: {}", b.vel);
        }
        for pair in heights.windows(2) {
            assert!(pair[1] - pair[0] > 1.8, "{heights:?}");
        }
    }
}

/// A weapon lists its cells in any order.
#[test]
fn a_miss_does_not_protect_the_last_block() {
    let mut world = scenery::world(empty_sky(), SPACE, 1);
    let fresh = |id, world: &mut World| -> SlotHandle {
        world
            .insert(id, ship([1; 3], DVec3::Y * 9.0 * id as f64, DVec3::ZERO))
            .unwrap()
    };
    let (a, b, c) = (
        fresh(1, &mut world),
        fresh(2, &mut world),
        fresh(3, &mut world),
    );
    world.hit(a, &[[1; 3], [0; 3]]);
    world.hit(b, &[[0; 3], [1; 3]]);
    world.hit(c, &[[1; 3], [2; 3]]);
    world.step().unwrap();
    assert!(world.get(a).is_none(), "missed first");
    assert!(world.get(b).is_none(), "hit first");
    assert!(world.get(c).is_some(), "missed only");
}

/// Everything a world holds, by id.
fn marks(world: &World) -> Vec<(u64, u64)> {
    let mark = |b: &Body| {
        let mut d = Digest::default();
        b.digest(&mut d);
        d.0
    };
    world.bodies().map(|(_, b)| (b.id(), mark(b))).collect()
}

/// A new world from nothing but what a host stores: blocks, engines, loads and the bytes of the records.
fn reload(world: &World) -> World {
    let mut again = World::new(empty_sky(), world.env, 1);
    // The rest of the ids, so that both name their parts alike.
    assert!(again.grant((1 << 50) - world.ids_left()..1 << 50));
    for (_, b) in world.bodies() {
        let record = Record::from_bytes(&b.record(world.tick()).unwrap().to_bytes()).unwrap();
        let hull = Hull::build_in(record.room, &b.hull().block_list(), palette()).unwrap();
        let mut body = record.restore(hull, b.loads()).unwrap();
        body.engines = b.engines.clone();
        again.insert(record.id, body).unwrap();
    }
    again
}

fn handle(world: &World, id: u64) -> SlotHandle {
    world.bodies().find(|(_, b)| b.id() == id).unwrap().0
}

/// What the engine publishes, it takes back bit for bit, whatever happened to the ship. One world runs on,
/// its twin is stored and built again after every tick; neither may ever tell the difference.
#[test]
fn a_stored_world_goes_on_as_if_nothing_had_happened() {
    let (mut splits, mut debris, mut carried, mut met) = (0, 0, 0, 0);
    for seed in 0..400u64 {
        let mut state = seed;
        let mut roll = |n: i32| {
            state = state.wrapping_add(0x9e37_79b9_7f4a_7c15);
            let z = (state ^ state >> 30).wrapping_mul(0xbf58_476d_1ce4_e5b9);
            let z = (z ^ z >> 27).wrapping_mul(0x94d0_49bb_1331_11eb);
            ((z ^ z >> 31) % n as u64) as i32
        };
        let size = [8 + roll(80), 2 + roll(6), 4 + roll(12)];
        // Solid, or a comb that falls into many pieces.
        let mut blocks = solid_box(size);
        if roll(2) == 0 {
            blocks.retain(|b| b.at[1] == 0 || b.at[0] % 2 == 0 && b.at[2] % 2 == 0);
        }
        let mut body = Body::new(
            Hull::build(&blocks, palette()).unwrap(),
            DVec3::new(1e4 / 3.0, -70.1, 0.3),
            DQuat::from_xyzw(0.1, 0.7, -0.3, 0.6).normalize(),
        );
        (body.vel, body.spin) = (DVec3::new(30.0, 0.1, -7.0), DVec3::new(0.2, 0.9, 0.4));
        let mut cell = |over: i32| [0, 1, 2].map(|a| roll(size[a] + over));
        for key in 0..5 {
            // Hangs anywhere, not only over the cell that carries it.
            let at = DVec3::from_array(cell(0).map(f64::from)) + 0.4;
            let kg = 10f64.powi(2 + key as i32);
            let load = Load {
                key,
                at,
                on: cell(0),
                kg,
                own: [0.0; 6],
            };
            assert!(body.set_load(load));
            let push = Push::Lift(1e5);
            body.engines.push(Engine { at: cell(0), push });
        }
        let env = Env {
            crushing: false,
            ..SPACE
        };
        let mut world = scenery::world(empty_sky(), env, 1);
        world.insert(7, Box::new(body)).unwrap();
        let mut twin = reload(&world);
        for tick in 0..12 {
            let ids: Vec<u64> = world.bodies().map(|(_, b)| b.id()).collect();
            let id = ids[cell(0)[0] as usize % ids.len()];
            // A plane through the ship, or a scatter of blocks.
            let [plane, axis, how] = cell(0);
            let axis = axis as usize % 3;
            let cells: Vec<[i32; 3]> = if how % 2 == 0 {
                let mut all = solid_box(size);
                all.retain(|b| b.at[axis] == plane % size[axis]);
                all.iter().map(|b| b.at).collect()
            } else {
                (0..60).map(|_| cell(2)).collect()
            };
            for w in [&mut world, &mut twin] {
                let h = handle(w, id);
                match tick % 4 {
                    0 => drop(w.hit(h, &cells)),
                    1 => {
                        let edits = cells.iter().enumerate().map(|(i, &at)| Block {
                            at,
                            material: if i % 5 == 0 { PLATE } else { 0 },
                        });
                        let _ = w.edit(h, &edits.collect::<Vec<_>>()).unwrap();
                    }
                    2 => drop(w.break_blocks(h, &cells)),
                    _ => {}
                }
                w.step().unwrap();
            }
            // What contacts remember is not stored, so parts that drift into each other end the comparison.
            if world.stats.contacts > 0 {
                met += 1;
                break;
            }
            assert_eq!(marks(&world), marks(&twin), "seed {seed} tick {tick}");
            splits += world.wreckage.splits.len();
            debris += world.wreckage.debris.len();
            carried += world
                .bodies()
                .filter(|(_, b)| !b.loads().is_empty())
                .count();
            for (_, b) in world.bodies() {
                for &load in b.loads() {
                    let mut again = b
                        .record(0)
                        .unwrap()
                        .restore(b.hull().clone(), b.loads())
                        .unwrap();
                    assert!(
                        again.set_load(load),
                        "seed {seed}: {load:?} was taken before"
                    );
                }
            }
            if world.bodies().next().is_none() {
                break;
            }
            let again = reload(&twin);
            for ((_, a), (_, b)) in twin.bodies().zip(again.bodies()) {
                assert_eq!(a.rot, b.rot, "seed {seed} tick {tick}");
                assert_eq!((a.pos, a.vel, a.spin), (b.pos, b.vel, b.spin));
                assert_eq!((a.mass(), a.centre()), (b.mass(), b.centre()));
                assert_eq!(a.world_inertia(), b.world_inertia());
            }
            assert_eq!(marks(&twin), marks(&again), "seed {seed} tick {tick}");
            twin = again;
        }
    }
    assert!(
        splits > 100 && debris > 1000 && carried > 1000 && met < 200,
        "{splits} {debris} {carried} {met}"
    );
}

/// More blocks meet than a tick may break. The ships hold still against each other for the rest of the
/// tick, but the blow is not lost: it goes on in the next. In the end faces of any size lose the same number
/// of layers.
#[test]
fn a_blow_too_large_for_a_tick_goes_on_in_the_next() {
    let layers = |side: i32| {
        let mut world = scenery::world(empty_sky(), SPACE, 1);
        let at = DVec3::new(15.1, 0.15, 0.0);
        let a = ship([30, side, side], -at, DVec3::X * 600.0);
        let b = ship([30, side, side], at, DVec3::ZERO);
        world.insert(1, a).unwrap();
        world.insert(2, b).unwrap();
        let before = energy(&world);
        let (mut broken, mut capped, mut last) = (0, 0, before);
        for tick in 0..40 {
            world.step().unwrap();
            broken += world.wreckage.blocks.len();
            capped += world.stats.capped;
            let l = world.ledger;
            let now = energy(&world);
            let books = now + l.crushing + l.heat + l.debris + l.limited;
            assert!((books / before - 1.0).abs() < 1e-9, "tick {tick}");
            assert!(now <= last * (1.0 + 1e-9), "tick {tick}");
            last = now;
        }
        (broken as f64 / (side * side) as f64, capped)
    };
    let (small, large) = (layers(12), layers(44));
    assert!(small.1 == 0 && large.1 > 5, "{small:?} {large:?}");
    assert!(large.0 > small.0 * 0.9, "{small:?} {large:?}");
}

/// Without any budget a search still finds 512 touches, and never one more, however rough the surface is.
#[test]
fn the_least_a_search_may_do_is_also_the_most() {
    type Keep = fn([i32; 3]) -> bool;
    let shapes: [(&str, Keep); 4] = [
        ("flat", |_| true),
        ("stripes", |c| c[1] != 2 || c[0] % 2 == 0),
        ("studs", |c| c[1] != 2 || (c[0] + c[2]) % 2 == 0),
        ("few studs", |c| c[1] != 2 || c[0] % 9 == 0 && c[2] % 7 == 0),
    ];
    for (name, keep) in shapes {
        for side in [6, 20, 40, 100, 190] {
            let mut world = scenery::world(empty_sky(), SPACE, 1);
            world.budget = 0;
            let mut blocks = solid_box([side, 3, side]);
            blocks.retain(|b| keep(b.at));
            let hull = Hull::build(&blocks, palette()).unwrap();
            for (id, turn) in [(1, 0.0), (2, std::f64::consts::PI)] {
                let rot = DQuat::from_rotation_x(turn);
                let at = DVec3::new(0.0, 0.0, if id == 1 { 0.0 } else { side as f64 });
                let at = at + DVec3::Y * if id == 1 { 0.0 } else { 6.05 };
                world
                    .insert(id, Box::new(Body::new(hull.clone(), at, rot)))
                    .unwrap();
            }
            world.step().unwrap();
            // At rest there is one search in a tick.
            let found = world.stats.touches;
            assert!(found <= 512, "{name} {side}: {found}");
            assert!(
                found > 100 || side < 20 || name == "few studs",
                "{name} {side}: {found}"
            );
        }
    }
}
