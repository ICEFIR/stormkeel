//! Renders a short film of the engine at work: `film <shape dir> <out dir> [scene...]` writes numbered PNG frames.
//! A plain CPU rasteriser draws the packed quads from `mesh`, so the pictures also check the draw data.

use std::path::{Path, PathBuf};

use glam::{DQuat, DVec3, Vec3};
use hearthcrag::body::{Body, Env};
use hearthcrag::character::Character;
use hearthcrag::contact::Rigid;
use hearthcrag::helm::Helm;
use hearthcrag::hull::Hull;
use hearthcrag::mesh::{DrawGrid, Quad, Section};
use hearthcrag::scenery::{self, PLATE, canyon, empty_sky, load_shape, palette};
use hearthcrag::world::{Ground, TICK, Terrain, World};
use neutron_sim::handles::SlotHandle;
use rayon::prelude::*;

const W: usize = 960;
const H: usize = 540;
const SKY: Vec3 = Vec3::new(0.62, 0.74, 0.86);

/// A rectangle in the hull space of its owner.
struct Patch {
    corners: [DVec3; 4],
    normal: DVec3,
    colour: Vec3,
}

fn patches(sections: &[Section], colour: impl Fn(&Quad, [i32; 3]) -> Vec3) -> Vec<Patch> {
    let mut out = Vec::new();
    for s in sections {
        for q in s.quads.iter().map(|&q| Quad::unpack(q)) {
            let at = [0, 1, 2].map(|a| s.at[a] * 16 + q.at[a]);
            let (u, v) = [(1, 2), (0, 2), (0, 1)][q.axis];
            let mut base = DVec3::from_array(at.map(f64::from));
            base[q.axis] += q.high as i32 as f64;
            let (mut du, mut dv, mut normal) = (DVec3::ZERO, DVec3::ZERO, DVec3::ZERO);
            du[u] = q.size[0] as f64;
            dv[v] = q.size[1] as f64;
            normal[q.axis] = if q.high { 1.0 } else { -1.0 };
            out.push(Patch {
                corners: [base, base + du, base + du + dv, base + dv],
                normal,
                colour: colour(&q, at),
            });
        }
    }
    out
}

struct Camera {
    eye: DVec3,
    target: DVec3,
}

/// A screen triangle: x, y in pixels and one over depth, which is linear on screen.
struct Tri {
    p: [Vec3; 3],
    colour: Vec3,
}

fn project(patches: &[Patch], frame: &Rigid, cam: &Camera, out: &mut Vec<Tri>) {
    let ahead = (cam.target - cam.eye).normalize();
    let right = ahead.cross(DVec3::Y).normalize();
    let up = right.cross(ahead);
    let sun = DVec3::new(0.45, 0.8, -0.4).normalize();
    let zoom = W as f64 * 0.8;
    for p in patches {
        let normal = frame.rot * p.normal;
        let world = p.corners.map(|c| frame.apply(c));
        if normal.dot(cam.eye - world[0]) <= 0.0 {
            continue;
        }
        let view = world.map(|w| {
            let d = w - cam.eye;
            DVec3::new(d.dot(right), d.dot(up), d.dot(ahead))
        });
        if view.iter().any(|v| v.z < 0.5) {
            continue;
        }
        let screen = view.map(|v| {
            Vec3::new(
                (W as f64 / 2.0 + v.x / v.z * zoom) as f32,
                (H as f64 / 2.0 - v.y / v.z * zoom) as f32,
                (1.0 / v.z) as f32,
            )
        });
        let light = 0.45 + 0.55 * normal.dot(sun).max(0.0) + 0.12 * normal.y;
        let haze = 1.0 - (-view[0].z / 900.0).exp();
        let colour = (p.colour * light as f32).lerp(SKY, haze as f32);
        out.push(Tri {
            p: [screen[0], screen[1], screen[2]],
            colour,
        });
        out.push(Tri {
            p: [screen[0], screen[2], screen[3]],
            colour,
        });
    }
}

fn draw(tris: &[Tri]) -> Vec<u8> {
    const BAND: usize = 20;
    let mut image = vec![0u8; W * H * 3];
    image
        .par_chunks_mut(W * 3 * BAND)
        .enumerate()
        .for_each(|(band, rows)| {
            let (top, height) = (band * BAND, rows.len() / (W * 3));
            let mut depth = vec![0f32; W * height];
            let mut colour = vec![SKY; W * height];
            for t in tris {
                let [a, b, c] = t.p;
                let y0 = a.y.min(b.y).min(c.y).max(top as f32).ceil() as usize;
                let y1 = a.y.max(b.y).max(c.y).min((top + height) as f32 - 1.0);
                let x0 = a.x.min(b.x).min(c.x).max(0.0).ceil() as usize;
                let x1 = a.x.max(b.x).max(c.x).min(W as f32 - 1.0);
                let area = (b.x - a.x) * (c.y - a.y) - (c.x - a.x) * (b.y - a.y);
                if area.abs() < 1e-6 || y1 < y0 as f32 || x1 < x0 as f32 {
                    continue;
                }
                for y in y0..=y1 as usize {
                    for x in x0..=x1 as usize {
                        let (px, py) = (x as f32, y as f32);
                        let wb = ((px - a.x) * (c.y - a.y) - (c.x - a.x) * (py - a.y)) / area;
                        let wc = ((b.x - a.x) * (py - a.y) - (px - a.x) * (b.y - a.y)) / area;
                        if wb < 0.0 || wc < 0.0 || wb + wc > 1.0 {
                            continue;
                        }
                        let z = a.z + (b.z - a.z) * wb + (c.z - a.z) * wc;
                        let i = (y - top) * W + x;
                        if z > depth[i] {
                            depth[i] = z;
                            colour[i] = t.colour;
                        }
                    }
                }
            }
            for (pixel, c) in rows.chunks_mut(3).zip(&colour) {
                pixel.copy_from_slice(
                    &c.to_array()
                        .map(|v| (v.clamp(0.0, 1.0).powf(0.8) * 255.0) as u8),
                );
            }
        });
    image
}

struct Film {
    out: PathBuf,
    next: usize,
    ground: Vec<Patch>,
    /// The world cell at which the ground begins.
    corner: [i32; 3],
}

impl Film {
    fn set_ground(&mut self, terrain: &Terrain) {
        let [lo, hi] = terrain.bounds().unwrap_or_default();
        let dims = [0, 1, 2].map(|a| hi[a] - lo[a]);
        let mut grid = hearthcrag::grid::BitGrid::new(dims);
        for i in 0..dims.iter().map(|&d| d as i64).product::<i64>() {
            let ([nx, ny, _], i) = (dims.map(i64::from), i);
            let c = [i % nx, i / nx % ny, i / (nx * ny)].map(|v| v as i32);
            let at = [0, 1, 2].map(|a| lo[a] + c[a]);
            grid.set(c, terrain.get(at) != Ground::Empty);
        }
        self.corner = lo;
        let material = vec![1u8; grid.dims.iter().map(|&d| d as usize).product()];
        let sections = DrawGrid {
            solid: std::borrow::Cow::Borrowed(&grid),
            material: material.into(),
        }
        .mesh();
        self.ground = patches(&sections, |q, at| {
            let speck = ((at[0] * 7 + at[1] * 13 + at[2] * 5) % 9) as f32 * 0.012;
            if q.axis == 1 {
                Vec3::new(0.36, 0.48, 0.26) + speck
            } else {
                Vec3::new(0.50, 0.44, 0.38) + speck
            }
        });
    }

    fn shoot(&mut self, world: &World, cam: &Camera) {
        let mut tris = Vec::new();
        let frame = Rigid {
            rot: glam::DMat3::IDENTITY,
            shift: DVec3::from_array(self.corner.map(f64::from)),
        };
        project(&self.ground, &frame, cam, &mut tris);
        let paints = [
            Vec3::new(0.62, 0.64, 0.70),
            Vec3::new(0.74, 0.55, 0.38),
            Vec3::new(0.45, 0.58, 0.72),
            Vec3::new(0.70, 0.68, 0.45),
        ];
        for (h, b) in world.bodies() {
            let paint = paints[h.index as usize % paints.len()];
            let mesh = patches(&DrawGrid::full(b.hull()).mesh(), |q, at| {
                let speck = ((at[0] * 3 + at[1] * 5 + at[2] * 11) % 7) as f32 * 0.012;
                if q.material == PLATE {
                    paint + speck
                } else {
                    Vec3::new(0.85, 0.42, 0.22) + speck
                }
            });
            project(&mesh, &b.frame(), cam, &mut tris);
        }
        for c in &world.characters {
            // The capsule, drawn as a box standing on the deck.
            let rot = c
                .aboard
                .and_then(|h| world.get(h))
                .map_or(DQuat::IDENTITY, |b| b.rot);
            let blocks = hearthcrag::scenery::solid_box([1, 1, 1]);
            let hull = Hull::build(&blocks, palette()).unwrap();
            let mesh = patches(&DrawGrid::full(&hull).mesh(), |_, _| {
                Vec3::new(0.95, 0.1, 0.1)
            });
            let scale = DVec3::new(0.6, 1.8, 0.6);
            let scaled: Vec<Patch> = mesh
                .into_iter()
                .map(|p| Patch {
                    corners: p
                        .corners
                        .map(|v| (v - 8.0) * scale - DVec3::new(0.3, 0.3, 0.3)),
                    ..p
                })
                .collect();
            let frame = Rigid {
                rot: glam::DMat3::from_quat(rot),
                shift: c.world_pos(world),
            };
            project(&scaled, &frame, cam, &mut tris);
        }
        let file = std::fs::File::create(self.out.join(format!("{:05}.png", self.next))).unwrap();
        self.next += 1;
        let mut png = png::Encoder::new(std::io::BufWriter::new(file), W as u32, H as u32);
        png.set_color(png::ColorType::Rgb);
        png.write_header()
            .unwrap()
            .write_image_data(&draw(&tris))
            .unwrap();
    }
}

fn placed(hull: &Hull, middle: DVec3, rot: DQuat) -> Box<Body> {
    let [lo, hi] = hull
        .bounds()
        .map(|b| DVec3::from_array(hull.to_host(b).map(f64::from)));
    Box::new(Body::new(
        hull.clone(),
        middle - rot * ((lo + hi) * 0.5),
        rot,
    ))
}

/// Adds a ship under the next free id.
fn add(world: &mut World, ship: Box<Body>) -> SlotHandle {
    let id = world
        .bodies()
        .map(|(_, b)| b.id())
        .max()
        .map_or(1, |id| id + 1);
    world.insert(id, ship).unwrap()
}

fn yaw(a: f64) -> DQuat {
    DQuat::from_rotation_y(a)
}

fn fly(film: &mut Film, big: &Hull, small: &Hull) {
    let terrain = canyon(450, 160, 3.0);
    film.set_ground(&terrain);
    let mut world = scenery::world(terrain, Env::default(), 8);
    let ship = add(
        &mut world,
        placed(big, DVec3::new(-120.0, 150.0, 40.0), DQuat::IDENTITY),
    );
    let escorts: Vec<_> = (0..4)
        .map(|i| {
            let at = DVec3::new(-150.0 + 60.0 * i as f64, 200.0, -40.0 + 40.0 * i as f64);
            add(&mut world, placed(small, at, DQuat::IDENTITY))
        })
        .collect();
    for tick in 0..180 {
        let t = tick as f64 * TICK;
        let env = world.env;
        let bank = 0.35 * (t * 0.7).sin();
        let facing = yaw(-0.08 * t) * DQuat::from_rotation_x(bank) * DQuat::from_rotation_z(0.08);
        let s = world.get_mut(ship).unwrap();
        let lead = s.pos;
        let velocity = s.rot * DVec3::X * 22.0;
        Helm {
            velocity,
            facing,
            max_accel: 6.0,
            max_turn: 0.3,
        }
        .steer(s, &env, 1.0);
        for (i, &e) in escorts.iter().enumerate() {
            let a = t * 0.5 + i as f64 * 1.57;
            let spot = lead + DVec3::new(120.0 * a.cos(), 45.0 + 6.0 * i as f64, 90.0 * a.sin());
            let e = world.get_mut(e).unwrap();
            let velocity = ((spot - e.pos) * 0.8).clamp_length_max(60.0);
            Helm {
                velocity,
                facing: yaw(-a - 1.57),
                max_accel: 30.0,
                max_turn: 2.0,
            }
            .steer(e, &env, 1.0);
        }
        world.step().unwrap();
        let target = world.get(ship).unwrap().pos;
        film.shoot(
            &world,
            &Camera {
                eye: target + DVec3::new(190.0, 95.0, -260.0),
                target,
            },
        );
    }
}

fn walk(film: &mut Film, big: &Hull) {
    film.ground.clear();
    let calm = Env {
        gravity: 9.81,
        air_density: 0.0,
        friction: 0.5,
        crushing: true,
    };
    let mut world = scenery::world(empty_sky(), calm, 1);
    let ship = add(&mut world, placed(big, DVec3::ZERO, DQuat::IDENTITY));
    // The longest walkable stretch: find the tallest block under a start point and stand on it.
    let blocks = big.block_list();
    let top = |x: i32, z: i32| {
        blocks
            .iter()
            .filter(|b| b.at[0] == x && b.at[2] == z)
            .map(|b| b.at[1])
            .max()
    };
    let run = |z: i32| {
        let line: Vec<Option<i32>> = (0..305).map(|x| top(x, z)).collect();
        let step = |a: Option<i32>, b: Option<i32>| matches!((a, b), (Some(a), Some(b)) if (a - b).abs() <= 1);
        let (mut best, mut start) = ((0, 0), 0);
        for x in 1..line.len() {
            if !step(line[x - 1], line[x]) {
                start = x;
            }
            // Prefer stretches that climb at least one step.
            let climbs = (start + 1..=x).filter(|&i| line[i] != line[i - 1]).count();
            if climbs > 0 && x - start > best.0 {
                best = (x - start, start);
            }
        }
        (best, line[best.1])
    };
    let (z, ((length, x), y)) = (40..86)
        .step_by(3)
        .map(|z| (z, run(z)))
        .max_by_key(|r| r.1.0.0)
        .unwrap();
    println!("walk: {length} blocks along z = {z} from x = {x}");
    let feet = DVec3::new(x as f64 + 1.5, y.unwrap() as f64 + 1.0, z as f64 + 0.5);
    world.characters.push(Character::on_deck(ship, feet));
    for tick in 0..140 {
        let t = tick as f64 * TICK;
        let facing = yaw(0.12 * t) * DQuat::from_rotation_x(0.3 * (t * 0.8).sin());
        let velocity = DVec3::new(10.0, 4.0 * t.sin(), 0.0);
        let s = world.get_mut(ship).unwrap();
        Helm {
            velocity,
            facing,
            max_accel: 6.0,
            max_turn: 0.5,
        }
        .steer(s, &calm, 1.0);
        world.characters[0].wish = if tick > 30 {
            DVec3::X * 4.3
        } else {
            DVec3::ZERO
        };
        world.step().unwrap();
        let target = world.characters[0].world_pos(&world);
        film.shoot(
            &world,
            &Camera {
                eye: target + DVec3::new(-7.0, 12.0, -11.0),
                target,
            },
        );
    }
    let c = &world.characters[0];
    println!(
        "walk: aboard {}, feet moved {:?}",
        c.aboard == Some(ship),
        (c.pos - feet).round()
    );
}

/// Along a rough cliff at full power: ledges are carved away as far as the ship's energy reaches.
fn grind(film: &mut Film, big: &Hull) {
    let mut world = scenery::world(canyon(450, 160, 5.0), Env::default(), 8);
    film.set_ground(world.terrain());
    let ship = add(
        &mut world,
        placed(big, DVec3::new(-200.0, 62.0, 84.0), yaw(-0.1)),
    );
    world.get_mut(ship).unwrap().vel = DVec3::X * 28.0;
    let (mut rock, mut plate) = (0, 0);
    for tick in 0..260 {
        let env = world.env;
        let s = world.get_mut(ship).unwrap();
        let velocity = DVec3::new(28.0, 0.0, 6.0);
        Helm {
            velocity,
            facing: yaw(-0.06),
            max_accel: 5.0,
            max_turn: 0.1,
        }
        .steer(s, &env, 1.0);
        world.step().unwrap();
        rock += world.wreckage.terrain.len();
        plate += world.wreckage.blocks.len();
        if !world.wreckage.terrain.is_empty() {
            film.set_ground(world.terrain());
        }
        let ship = world.get(ship).unwrap().pos;
        // After a while the camera flies close behind, along the wall at what is left of it.
        let (eye, target) = if tick < 110 {
            let target = ship + DVec3::new(20.0, 0.0, 30.0);
            (target + DVec3::new(170.0, 110.0, -190.0), target)
        } else {
            (
                DVec3::new(ship.x - 230.0, 84.0, 122.0),
                DVec3::new(ship.x - 110.0, 62.0, 160.0),
            )
        };
        film.shoot(&world, &Camera { eye, target });
    }
    let x = world.get(ship).unwrap().pos.x + 200.0;
    println!("grind: {x:.0} m, {rock} blocks of rock and {plate} of the ship crushed");
}

/// Two flagships at 60 m/s; whatever breaks, breaks by contact alone.
fn ram(film: &mut Film, big: &Hull) {
    let mut world = scenery::world(canyon(450, 300, 3.0), Env::default(), 8);
    film.set_ground(world.terrain());
    let a = add(
        &mut world,
        placed(big, DVec3::new(-260.0, 135.0, 60.0), DQuat::IDENTITY),
    );
    let b = add(
        &mut world,
        placed(big, DVec3::new(10.0, 130.0, 60.0), yaw(1.45)),
    );
    world.get_mut(a).unwrap().vel = DVec3::X * 60.0;
    let mut lost = [0, 0];
    for tick in 0..380 {
        let env = world.env;
        for h in [a, b] {
            let Some(s) = world.get_mut(h) else { continue };
            // The ram pushes for three seconds, then backs off; the other one only carries its weight.
            let (velocity, power) = match (h == a, tick < 60) {
                (true, true) => (DVec3::X * 60.0, 6.0),
                (true, false) => (DVec3::X * -25.0, 12.0),
                _ => (DVec3::ZERO, 0.5),
            };
            let facing = s.rot;
            Helm {
                velocity,
                facing,
                max_accel: power,
                max_turn: 0.05,
            }
            .steer(s, &env, 1.0);
        }
        world.step().unwrap();
        for (ship, _) in &world.wreckage.blocks {
            lost[(*ship == b) as usize] += 1;
        }
        let (eye, target) = if tick < 60 {
            (
                DVec3::new(-150.0, 260.0, -260.0),
                DVec3::new(-40.0, 125.0, 40.0),
            )
        } else {
            // Close to the struck flank, moving with the struck ship.
            let struck = world.get(b).unwrap();
            let target = struck.pos + DVec3::new(-35.0, 0.0, 0.0);
            (target + DVec3::new(-75.0, 48.0, -70.0), target)
        };
        film.shoot(&world, &Camera { eye, target });
    }
    println!(
        "ram: {lost:?} blocks crushed, {} ships at the end",
        world.bodies().count()
    );
}

fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let [shapes, out, only @ ..] = args.as_slice() else {
        eprintln!("usage: film <shape dir> <out dir> [scene...]");
        std::process::exit(2);
    };
    rayon::ThreadPoolBuilder::new()
        .num_threads(8)
        .build_global()
        .unwrap();
    std::fs::create_dir_all(out).unwrap();
    let load = |name: &str| {
        Hull::build(
            &load_shape(&Path::new(shapes).join(name)).unwrap(),
            palette(),
        )
        .unwrap()
    };
    let (big, small) = (load("real233k.shape"), load("hull1k.shape"));
    let mut film = Film {
        out: out.into(),
        next: 0,
        ground: Vec::new(),
        corner: [0; 3],
    };
    for (name, scene) in [("fly", 0), ("walk", 1), ("grind", 2), ("ram", 3)]
        .into_iter()
        .filter(|(name, _)| only.is_empty() || only.iter().any(|o| o == name))
    {
        println!("{name}: frames from {:05}", film.next);
        match scene {
            0 => fly(&mut film, &big, &small),
            1 => walk(&mut film, &big),
            2 => grind(&mut film, &big),
            _ => ram(&mut film, &big),
        }
    }
}
