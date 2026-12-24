//! Every place is as good as the middle of the world. Positions are kept in 64 bits from there, so ten million blocks out
//! they still hold a millionth of a hundredth of a block.

use glam::{DQuat, DVec3};
use hearthcrag::body::{Body, Env};
use hearthcrag::grid::BitGrid;
use hearthcrag::hull::{Hull, Materials};
use hearthcrag::scenery::{self, solid_box};
use hearthcrag::world::Terrain;
use std::sync::Arc;

/// A tilted ship that turns comes down on stone and slides. What is left of it after each tick, seen from `far`.
fn landing(far: [i32; 3], speed: f64) -> Vec<(u64, DVec3, DQuat, DVec3)> {
    let env = Env {
        gravity: 9.81,
        air_density: 0.0,
        friction: 0.5,
        crushing: true,
    };
    let mut ground = BitGrid::new([64, 3, 64]);
    for i in 0..64 * 3 * 64 {
        ground.set([i % 64, i / 64 / 64, i / 64 % 64], true);
    }
    // Harder than the ship, so that the ship breaks and not the ground.
    let corner = [far[0] - 32, far[1], far[2] - 32];
    let mut world = scenery::world(Terrain::new(&ground, corner, 4e6).unwrap(), env, 1);
    let palette = Arc::new(Materials {
        kg: [2000; 256],
        strength: [2e6; 256],
        key: std::array::from_fn(|i| i as u64),
    });
    let hull = Hull::build(&solid_box([8, 4, 6]), palette).unwrap();
    let middle = DVec3::from_array(far.map(f64::from));
    let mut body = Body::new(hull, DVec3::ZERO, DQuat::from_rotation_z(0.2));
    body.pos = middle + DVec3::new(0.0, 9.0, 0.0);
    body.vel = DVec3::new(3.0, -speed, 1.0);
    body.spin = DVec3::new(0.1, 0.3, 0.0);
    let id = world.insert(1, Box::new(body)).unwrap();
    let seen = (0..120).map(|_| {
        world.step().unwrap();
        let body = world.get(id).unwrap();
        (body.hull().blocks(), body.pos - middle, body.rot, body.vel)
    });
    seen.collect()
}

#[test]
fn a_ship_lands_and_breaks_far_out_as_in_the_middle() {
    for speed in [2.0, 25.0] {
        let near = landing([0, 0, 0], speed);
        assert!(
            near.last().unwrap().2.dot(near[0].2).abs() < 0.9999,
            "it must have turned"
        );
        let left = near.last().unwrap().0;
        assert!(
            0 < left && (left < 192 || speed < 20.0),
            "a hard landing breaks some of it, but {left} of 192 blocks are left"
        );
        for far in [
            [10_000_000, 0, 0],
            [-15_000_000, 0, 15_000_000],
            [29_999_900, 256, -29_999_900],
        ] {
            for (tick, (a, b)) in near.iter().zip(landing(far, speed)).enumerate() {
                let off = (a.1 - b.1).length().max((a.3 - b.3).length());
                assert!(
                    a.0 == b.0 && off < 1e-4 && a.2.dot(b.2).abs() > 1.0 - 1e-9,
                    "{far:?}, {speed} m/s, tick {tick}: {} and {} blocks, {off} off, turned like {} and {}",
                    a.0,
                    b.0,
                    a.2,
                    b.2
                );
            }
        }
    }
}
