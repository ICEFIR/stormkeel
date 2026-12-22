//! Test worlds and hulls that need no external files, plus the reader for exported hull files.

use std::io;
use std::path::Path;
use std::sync::Arc;

use glam::DVec3;

use crate::body::Env;
use crate::grid::BitGrid;
use crate::hull::{Block, Materials, Palette};
use crate::world::{Terrain, World};

pub const PLATE: u8 = 1;
pub const DECK: u8 = 2;

/// Newtons that crush a block of rock: 40 MPa, a fissured cliff rather than a flawless sample.
pub const ROCK: f64 = 4e7;

/// Steel-like armour plate, five times as strong as rock, and light interior structure a little stronger
/// than it.
pub fn palette() -> Palette {
    let mut materials = Materials {
        kg: [1000; 256],
        strength: [ROCK; 256],
        key: std::array::from_fn(|i| i as u64),
    };
    (
        materials.kg[PLATE as usize],
        materials.strength[PLATE as usize],
    ) = (1500, 2e8);
    (
        materials.kg[DECK as usize],
        materials.strength[DECK as usize],
    ) = (500, 5e7);
    Arc::new(materials)
}

/// Reads a hull file: a big-endian i32 count, then four i16 per block: length, up, beam, kind. The file
/// runs from bow to stern; the hull is turned half around so that its bow points along +x.
pub fn load_shape(path: &Path) -> io::Result<Vec<Block>> {
    let bytes = std::fs::read(path)?;
    let bad = || {
        io::Error::new(
            io::ErrorKind::InvalidData,
            "block count does not match the file size",
        )
    };
    let (count, records) = bytes.split_first_chunk::<4>().ok_or_else(bad)?;
    let (records, rest) = records.as_chunks::<8>();
    if records.len() != i32::from_be_bytes(*count) as usize || !rest.is_empty() {
        return Err(bad());
    }
    let field = |r: &[u8; 8], i: usize| i16::from_be_bytes([r[i * 2], r[i * 2 + 1]]) as i32;
    let last = |i: usize| records.iter().map(|r| field(r, i)).max().unwrap_or(0);
    let (length, beam) = (last(0), last(2));
    let block = |r| Block {
        at: [length - field(r, 0), field(r, 1), beam - field(r, 2)],
        material: if field(r, 3) == 0 { PLATE } else { DECK },
    };
    Ok(records.iter().map(block).collect())
}

/// A solid box of armour plate.
pub fn solid_box(size: [i32; 3]) -> Vec<Block> {
    let [nx, ny, nz] = size;
    (0..nx * ny * nz)
        .map(|i| Block {
            at: [i % nx, i / nx % ny, i / (nx * ny)],
            material: PLATE,
        })
        .collect()
}

/// A hollow hull with a pointed bow, one plate thick, with a deck every four blocks and an open top deck.
pub fn test_hull(length: i32, height: i32, beam: i32) -> Vec<Block> {
    let inside = |x: i32, y: i32, z: i32| {
        let taper = (length - 1 - x).min(beam) * beam / (2 * beam);
        let half = taper.min(beam / 2).max(1) - (height / 2 - y).max(0) / 3;
        x >= 0 && x < length && y >= 0 && y < height && (2 * z + 1 - beam).abs() <= 2 * half.max(1)
    };
    let mut out = Vec::new();
    for z in 0..beam {
        for y in 0..height {
            for x in 0..length {
                if !inside(x, y, z) {
                    continue;
                }
                let sides = [
                    [1, 0, 0],
                    [-1, 0, 0],
                    [0, 1, 0],
                    [0, -1, 0],
                    [0, 0, 1],
                    [0, 0, -1],
                ];
                let shell = sides.iter().any(|s| !inside(x + s[0], y + s[1], z + s[2]));
                if shell {
                    out.push(Block {
                        at: [x, y, z],
                        material: PLATE,
                    });
                } else if y % 4 == 0 || x % 16 == 0 {
                    out.push(Block {
                        at: [x, y, z],
                        material: DECK,
                    });
                }
            }
        }
    }
    out
}

/// Terrain from a rule over world cells `lo..hi`.
pub fn terrain(lo: [i32; 3], hi: [i32; 3], solid: impl Fn([i32; 3]) -> bool) -> Terrain {
    let mut grid = BitGrid::new([0, 1, 2].map(|a| hi[a] - lo[a]));
    for z in lo[2]..hi[2] {
        for y in lo[1]..hi[1] {
            for x in lo[0]..hi[0] {
                if solid([x, y, z]) {
                    grid.set([x - lo[0], y - lo[1], z - lo[2]], true);
                }
            }
        }
    }
    Terrain::new(&grid, DVec3::from_array(lo.map(f64::from)), ROCK).expect("scenery fits")
}

pub fn flat_ground(half: i32) -> Terrain {
    terrain([-half, -4, -half], [half, 0, half], |_| true)
}

pub fn empty_sky() -> Terrain {
    terrain([0; 3], [1; 3], |_| false)
}

/// Repeatable noise in 0..1 with the given feature size.
fn noise(x: i32, y: i32, z: i32, size: i32, seed: u32) -> f64 {
    let corner = |x: i32, y: i32, z: i32| {
        let mut h =
            seed ^ (x as u32).wrapping_mul(0x8da6_b343) ^ (y as u32).wrapping_mul(0xd816_3841);
        h = (h ^ (z as u32).wrapping_mul(0xcb1a_b31f)).wrapping_mul(0x9e37_79b1);
        h = (h ^ h >> 15).wrapping_mul(0x85eb_ca77);
        (h ^ h >> 13) as f64 / u32::MAX as f64
    };
    let split = |v: i32| (v.div_euclid(size), v.rem_euclid(size) as f64 / size as f64);
    let ((cx, fx), (cy, fy), (cz, fz)) = (split(x), split(y), split(z));
    let ease = |t: f64| t * t * (3.0 - 2.0 * t);
    let mix = |a: f64, b: f64, t: f64| a + (b - a) * ease(t);
    let edge = |y: i32, z: i32| mix(corner(cx, y, z), corner(cx + 1, y, z), fx);
    let face = |z: i32| mix(edge(cy, z), edge(cy + 1, z), fy);
    mix(face(cz), face(cz + 1), fz)
}

/// A valley along x between hills. The wall at `z = wall` is a cliff 110 blocks high with an uneven face
/// (up to `rough` blocks) and overhanging shelves; the valley floor is flat near `z = 0`.
pub fn canyon(half_length: i32, wall: i32, rough: f64) -> Terrain {
    let depth = wall + 40;
    terrain(
        [-half_length, -8, -160],
        [half_length, 120, depth],
        move |[x, y, z]| {
            if y < 0 {
                return true;
            }
            let hill = (noise(x, 0, z, 48, 1) * 0.7 + noise(x, 0, z, 16, 2) * 0.3)
                * ((-z - 60).max(0) as f64 * 0.5);
            if z < 0 {
                return (y as f64) < hill;
            }
            let face = wall as f64 + rough * noise(x, y, 0, 12, 3);
            let shelf = if y > 90 {
                8.0 * noise(x, 0, 0, 40, 4)
            } else {
                0.0
            };
            y < 110 && z as f64 + 0.5 > face - shelf
        },
    )
}

/// A world for tests: it has ids for more parts than will ever come off.
pub fn world(terrain: Terrain, env: Env, threads: usize) -> World {
    let mut world = World::new(terrain, env, threads);
    assert!(world.grant(1 << 40..1 << 50));
    world
}
