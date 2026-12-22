//! Measures the engine on exported hulls: `bench <shape dir> <out dir> [scenario...]`.
//! Writes one CSV of raw samples and prints p50, p95 and max for each. A tick does the same work in
//! every run, so `quiet max` takes the fastest run of each tick before the maximum: what is left is the
//! engine's own worst tick, without other programs interrupting it.

use std::collections::{BTreeMap, HashMap};
use std::fs::File;
use std::io::{BufWriter, Write};
use std::path::PathBuf;
use std::time::Instant;

use glam::{DQuat, DVec3};
use hearthcrag::body::{Body, Engine, Env, Push};
use hearthcrag::character::Character;
use hearthcrag::helm::Helm;
use hearthcrag::hull::{Block, Hull};
use hearthcrag::mesh::{DrawGrid, SECTION_BYTES, Section};
use hearthcrag::scenery::{self, canyon, empty_sky, flat_ground, load_shape, palette, test_hull};
use hearthcrag::snapshot::{Cells, Snapshot};
use hearthcrag::world::{TICK, Terrain, World};
use neutron_sim::handles::SlotHandle;

const FLAGSHIP: &str = "real233k";
const RUNS: usize = 5;

/// Totals over all runs of a case.
#[derive(Default)]
struct Quality {
    residual: f64,
    stuck: u32,
    faults: u32,
    limited: f64,
    capped: u32,
    yielded: u32,
    coarse: u32,
    work: u64,
}

/// The work columns of the CSV.
fn work_done(world: &World) -> String {
    let s = world.stats;
    let crushed = world.wreckage.blocks.len() + world.wreckage.terrain.len();
    format!(
        "{},{},{},{},{crushed},{:.2e},{},{},{:.1e},{},{},{}",
        s.substeps,
        s.touches,
        s.contacts,
        s.groups,
        s.limited,
        s.capped,
        s.newton_steps,
        s.residual,
        s.stuck,
        s.bad_states,
        s.work
    )
}

struct Bench {
    quality: BTreeMap<String, Quality>,
    shapes: PathBuf,
    csv: BufWriter<File>,
    samples: BTreeMap<String, Vec<(usize, f64)>>,
    load: String,
    canyons: HashMap<String, Terrain>,
}

fn load_average() -> String {
    std::fs::read_to_string("/proc/loadavg")
        .unwrap_or_default()
        .split(' ')
        .next()
        .unwrap_or("?")
        .to_string()
}

impl Bench {
    fn record(&mut self, name: &str, run: usize, tick: usize, us: f64, extra: &str) {
        writeln!(
            self.csv,
            "{name},{run},{tick},{us:.3},{},{extra}",
            self.load
        )
        .unwrap();
        self.samples
            .entry(name.to_string())
            .or_default()
            .push((tick, us));
    }

    fn time<T>(&mut self, name: &str, run: usize, tick: usize, work: impl FnOnce() -> T) -> T {
        let start = Instant::now();
        let out = work();
        self.record(name, run, tick, start.elapsed().as_secs_f64() * 1e6, "");
        out
    }

    fn step(&mut self, name: &str, run: usize, tick: usize, world: &mut World) {
        let start = Instant::now();
        world.step().unwrap();
        let us = start.elapsed().as_secs_f64() * 1e6;
        self.record(name, run, tick, us, &work_done(world));
        self.judge(name, world);
    }

    /// Keeps the worst solver error next to the timings, because a fast wrong answer is worth nothing.
    fn judge(&mut self, name: &str, world: &World) {
        let (s, q) = (
            world.stats,
            self.quality.entry(name.to_string()).or_default(),
        );
        q.residual = q.residual.max(s.residual);
        q.stuck += s.stuck;
        q.faults += s.bad_states;
        assert_eq!(s.bad_states, 0, "{name}: a tick went on without contact");
        assert!(world.bodies().all(|(_, b)| b.age().fract() == 0.0));
        q.limited += s.limited;
        q.capped += s.capped;
        q.yielded += s.yielded;
        q.coarse += s.coarse;
        q.work = q.work.max(s.work);
    }

    fn report(&mut self) {
        for (name, samples) in std::mem::take(&mut self.samples) {
            let mut best: BTreeMap<usize, f64> = BTreeMap::new();
            for &(tick, us) in &samples {
                let slot = best.entry(tick).or_insert(us);
                *slot = slot.min(us);
            }
            let quiet = best.values().copied().fold(0.0, f64::max) / 1000.0;
            let mut v: Vec<f64> = samples.iter().map(|s| s.1).collect();
            v.sort_by(f64::total_cmp);
            let at = |q: f64| v[((v.len() - 1) as f64 * q).round() as usize] / 1000.0;
            println!(
                "  {name:<46} n={:<6} p50 {:>8.4}  p95 {:>8.4}  max {:>8.4}  quiet max {quiet:>8.4} ms",
                v.len(),
                at(0.5),
                at(0.95),
                at(1.0)
            );
            if let Some(q) = self.quality.remove(&name) {
                println!(
                    "  {:<46} worst residual {:.1e} m/s, {} substeps stuck, {} faults, {} blows capped, {:.1e} J limited, {} yielded, {} coarse, work {}",
                    "",
                    q.residual,
                    q.stuck,
                    q.faults,
                    q.capped,
                    q.limited,
                    q.yielded,
                    q.coarse,
                    q.work
                );
            }
        }
    }

    /// Building terrain is slow and not measured, so each one is built once.
    fn canyon(&mut self, half_length: i32, wall: i32, rough: f64) -> Terrain {
        let key = format!("{half_length} {wall} {rough}");
        self.canyons
            .entry(key)
            .or_insert_with(|| canyon(half_length, wall, rough))
            .clone()
    }

    fn blocks(&self, name: &str) -> Vec<Block> {
        load_shape(&self.shapes.join(format!("{name}.shape"))).unwrap()
    }

    fn ship(&self, name: &str) -> Hull {
        Hull::build(&self.blocks(name), palette()).unwrap()
    }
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

fn yaw(angle: f64) -> DQuat {
    DQuat::from_rotation_y(angle)
}

/// Ship placed by the middle of its box.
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

/// Lift blocks that carry the whole weight and balance around the centre of mass, and stern thrusters.
fn fit_engines(b: &mut Body, thrust: f64) {
    let props = b.hull().mass().props();
    let com = props.com + DVec3::from_array(b.hull().origin().map(f64::from));
    let weight = b.mass() * 9.81;
    let blocks = b.hull().block_list();
    // The pair of blocks nearest to two points mirrored about the centre of mass.
    let nearest = |p: DVec3| {
        let far =
            |k: &&Block| (DVec3::from_array(k.at.map(|v| v as f64 + 0.5)) - p).length_squared();
        blocks
            .iter()
            .min_by(|a, b| far(a).total_cmp(&far(b)))
            .unwrap()
            .at
    };
    let arm = DVec3::new(60.0, 10.0, 0.0);
    let mirrored = DVec3::new(-60.0, 10.0, 0.0);
    let (fore, aft) = (nearest(com + arm), nearest(com + mirrored));
    let (df, da) = (fore[0] as f64 + 0.5 - com.x, com.x - aft[0] as f64 - 0.5);
    b.engines.push(Engine {
        at: fore,
        push: Push::Lift(weight * da / (df + da)),
    });
    b.engines.push(Engine {
        at: aft,
        push: Push::Lift(weight * df / (df + da)),
    });
    b.engines.push(Engine {
        at: nearest(com - DVec3::X * 140.0),
        push: Push::Thrust(DVec3::X * thrust),
    });
}

fn create(b: &mut Bench) {
    println!("\n== create: worker build, input copy and tick-side insert ==");
    for name in [
        "hull1k",
        "hull20k",
        "hull100k",
        "real233k",
        "solid391k",
        "real391k",
    ] {
        let blocks = b.blocks(name);
        for run in 0..RUNS * 2 {
            let copy = b.time(&format!("create/{name}/tick_copy_input"), run, 0, || {
                blocks.clone()
            });
            let body = b.time(&format!("create/{name}/worker_build"), run, 0, || {
                Box::new(Body::new(
                    Hull::build(&copy, palette()).unwrap(),
                    DVec3::ZERO,
                    DQuat::IDENTITY,
                ))
            });
            let mut world = scenery::world(empty_sky(), Env::default(), 1);
            let ship = b.time(&format!("create/{name}/tick_insert"), run, 0, || {
                add(&mut world, body)
            });
            b.time(&format!("create/{name}/tick_first_step"), run, 0, || {
                world.step().unwrap()
            });
            b.time(&format!("create/{name}/tick_remove"), run, 0, || {
                world.remove(ship)
            })
            .unwrap();
        }
        let hull = b.ship(name);
        // A host can also hand over its box of cells as one byte each, which is what the engine stores.
        for run in 0..RUNS * 2 {
            b.time(&format!("create/{name}/tick_copy_dense"), run, 0, || {
                hull.material().to_vec()
            });
        }
        let bytes = hull.shape().bytes() + hull.material().len();
        println!(
            "  {name}: {} blocks, {} surface, {:.2} MB in the engine",
            hull.blocks(),
            hull.surface_blocks(),
            bytes as f64 / 1e6
        );
    }
}

/// The same creation spread over ticks, from a live world in 16-block sections that changes all along.
fn snapshot(b: &mut Bench) {
    const PER_TICK: usize = 64;
    println!("\n== snapshot: {PER_TICK} sections a tick while 50 blocks change every tick ==");
    for name in [FLAGSHIP, "real391k"] {
        let blocks = b.blocks(name);
        let mut end = [0; 3];
        blocks
            .iter()
            .for_each(|k| (0..3).for_each(|a| end[a] = end[a].max(k.at[a] + 1)));
        let size = end.map(|v| (v + 15) / 16);
        let index = |s: [i32; 3]| ((s[2] * size[1] + s[1]) * size[0] + s[0]) as usize;
        let mut live: Vec<Cells> = vec![[0; 4096]; size.iter().product::<i32>() as usize];
        let cell = |c: [i32; 3]| ((c[2] % 16 * 16 + c[1] % 16) * 16 + c[0] % 16) as usize;
        for k in &blocks {
            live[index(k.at.map(|v| v / 16))][cell(k.at)] = k.material;
        }
        for run in 0..RUNS {
            let mut snapshot = Snapshot::new([[0; 3], end]).unwrap();
            let mut ticks = 0;
            let change = |live: &mut [Cells], snapshot: &mut Snapshot, tick: usize| {
                for i in 0..50 {
                    let at = blocks[(tick * 50 + i) * 7919 % blocks.len()].at;
                    let material = 1 + (i % 2) as u8;
                    live[index(at.map(|v| v / 16))][cell(at)] = material;
                    snapshot.changed(Block { at, material });
                }
            };
            loop {
                let done = b.time(&format!("snapshot/{name}/copy_tick"), run, ticks, || {
                    change(&mut live, &mut snapshot, ticks);
                    snapshot.copy(PER_TICK, |s, cells| cells.copy_from_slice(&live[index(s)]))
                });
                ticks += 1;
                if done {
                    break;
                }
            }
            let copied = snapshot.finish().unwrap();
            let hull = b.time(&format!("snapshot/{name}/worker_build"), run, 0, || {
                copied.build(palette()).unwrap()
            });
            for late in 0..3 {
                change(&mut live, &mut snapshot, ticks + late);
            }
            b.time(&format!("snapshot/{name}/tick_hand_over"), run, 0, || {
                let hull = snapshot.catch_up(hull).unwrap();
                let body = Body::new(hull, DVec3::ZERO, DQuat::IDENTITY);
                std::hint::black_box(Box::new(body))
            });
            if run == 0 {
                println!("  {name}: {} sections in {ticks} ticks", live.len());
            }
        }
    }
}

fn cruise(b: &mut Bench) {
    println!("\n== cruise: engines carry and drive the ship, the helm turns it ==");
    let hull = b.ship(FLAGSHIP);
    for run in 0..RUNS {
        // High over the canyon, and down in it 20 blocks above the floor, where terrain search runs.
        for (name, height) in [("cruise/high", 260.0), ("cruise/low_over_ground", 52.0)] {
            let mut world = scenery::world(b.canyon(500, 160, 0.0), Env::default(), 1);
            let mut ship = placed(&hull, DVec3::new(-250.0, height, 40.0), DQuat::IDENTITY);
            fit_engines(&mut ship, 2e8);
            let ship = add(&mut world, ship);
            for tick in 0..600 {
                let env = world.env;
                let body = world.get_mut(ship).unwrap();
                // A valley leaves room for gentle turns only.
                let swing = if height > 100.0 {
                    0.05 * tick as f64 * TICK
                } else {
                    0.1 * (tick as f64 * TICK * 0.3).sin()
                };
                let turn = Helm {
                    velocity: body.rot * DVec3::X * 15.0,
                    facing: yaw(swing),
                    max_accel: 3.0,
                    max_turn: 0.05,
                };
                turn.steer(body, &env, 0.0);
                b.step(name, run, tick, &mut world);
                assert_eq!(world.stats.contacts, 0, "cruise must be free of contact");
            }
            let s = world.get(ship).unwrap();
            assert!(s.is_finite());
            if run == 0 {
                println!(
                    "  {name}: height {:.2} m after 30 s (began at {height}), speed {:.1} m/s",
                    s.pos.y,
                    s.vel.length()
                );
            }
        }
    }
}

fn lowest_overlap(b: &Body, floor: f64) -> f64 {
    let ys = b.hull().block_list().into_iter().map(|k| {
        b.host_to_world(DVec3::from_array(k.at.map(|v| v as f64 + 0.5)))
            .y
    });
    ys.fold(f64::INFINITY, f64::min) - 0.5 - floor
}

fn rest(b: &mut Bench) {
    println!("\n== rest: drop, settle for 60 s, then watch for 60 s ==");
    let hull = b.ship(FLAGSHIP);
    for run in 0..RUNS.min(3) {
        for (name, tilted) in [("rest/level_drop", false), ("rest/tilted_drop", true)] {
            let mut world = scenery::world(flat_ground(256), Env::default(), 1);
            let rot = if tilted {
                DQuat::from_rotation_x(0.12) * DQuat::from_rotation_z(0.06)
            } else {
                DQuat::IDENTITY
            };
            let ship = add(&mut world, placed(&hull, DVec3::new(0.0, 48.0, 0.0), rot));
            for tick in 0..1200 {
                b.step(&format!("{name}/landing"), run, tick, &mut world);
            }
            let s = world.get(ship).unwrap();
            let (pos, rot) = (s.pos, s.rot);
            let (mut fastest, mut far) = (0.0f64, 0.0f64);
            for tick in 0..1200 {
                b.step(&format!("{name}/settled"), run, tick, &mut world);
                let s = world.get(ship).unwrap();
                fastest = fastest.max(s.vel.length() + s.rim_speed());
                far = far.max((s.pos - pos).length());
            }
            let s = world.get(ship).unwrap();
            if run == 0 {
                println!(
                    "  {name}: 60 s drift {far:.2e} m, turn {:.2e} rad, fastest rim {fastest:.2e} m/s, lowest block {:.4} m, up {:.4}",
                    s.rot.angle_between(rot),
                    lowest_overlap(s, 0.0),
                    (s.rot * DVec3::Y).y
                );
            }
        }
    }
}

/// Contact cases chosen to be expensive rather than likely.
fn worst(b: &mut Bench) {
    println!("\n== worst: hard contact over large areas ==");
    let hull = b.ship(FLAGSHIP);
    let mut boxy = Vec::new();
    for x in 0..300 {
        for y in 0..40 {
            for z in 0..64 {
                if y % 8 == 0 || x % 16 == 0 || y == 39 || z % 63 == 0 || x == 299 {
                    boxy.push(Block {
                        at: [x, y, z],
                        material: 1,
                    });
                }
            }
        }
    }
    let boxy = Hull::build(&boxy, palette()).unwrap();
    println!("  flat-sided box ship: {} blocks", boxy.blocks());
    for (threads, run) in [1, 8].into_iter().flat_map(|t| (0..3).map(move |r| (t, r))) {
        let case = |name: &str| format!("worst/{name}/{threads}_threads");
        // Dropped on hills, tilted, with sideways speed.
        let mut world = scenery::world(b.canyon(300, 60, 3.0), Env::default(), threads);
        let ship = add(
            &mut world,
            placed(
                &hull,
                DVec3::new(0.0, 95.0, -70.0),
                DQuat::from_rotation_z(0.1),
            ),
        );
        world.get_mut(ship).unwrap().vel = DVec3::new(10.0, -15.0, -5.0);
        for tick in 0..600 {
            b.step(&case("slam_into_hills"), run, tick, &mut world);
        }
        // Two box ships landing flush on top of each other and sliding, on flat ground.
        let mut world = scenery::world(flat_ground(256), Env::default(), threads);
        for level in 0..3 {
            let ship = add(
                &mut world,
                placed(
                    &boxy,
                    DVec3::new(0.3 * level as f64, 21.0 + 42.0 * level as f64, 0.0),
                    DQuat::IDENTITY,
                ),
            );
            world.get_mut(ship).unwrap().vel = DVec3::new(4.0 * level as f64, 0.0, 1.0);
        }
        for tick in 0..400 {
            b.step(&case("three_box_ships_flush"), run, tick, &mut world);
        }
        // Flagship driven bow first into another while both lie on the ground.
        let mut world = scenery::world(flat_ground(400), Env::default(), threads);
        let a = add(
            &mut world,
            placed(&hull, DVec3::new(-170.0, 33.0, 0.0), DQuat::IDENTITY),
        );
        add(
            &mut world,
            placed(&hull, DVec3::new(100.0, 33.0, 20.0), yaw(1.2)),
        );
        world.get_mut(a).unwrap().vel = DVec3::X * 30.0;
        for tick in 0..400 {
            let mut s = world.get_mut(a).unwrap();
            s.force = DVec3::X * s.mass() * 15.0;
            b.step(&case("pushed_ram_on_ground"), run, tick, &mut world);
        }
    }
}

fn scrape(b: &mut Bench) {
    println!("\n== scrape: 15 m/s along a cliff while pushed into it at 3 m/s ==");
    let hull = b.ship(FLAGSHIP);
    for (name, rough) in [("scrape/smooth_cliff", 0.0), ("scrape/rough_cliff", 3.0)] {
        for run in 0..RUNS.min(3) {
            let mut world = scenery::world(b.canyon(500, 160, rough), Env::default(), 1);
            let ship = add(
                &mut world,
                placed(&hull, DVec3::new(-250.0, 60.0, 90.0), DQuat::IDENTITY),
            );
            world.get_mut(ship).unwrap().vel = DVec3::X * 15.0;
            let mut touching = 0;
            for tick in 0..600 {
                let env = world.env;
                let aim = Helm {
                    velocity: DVec3::new(15.0, 0.0, 3.0),
                    facing: DQuat::IDENTITY,
                    max_accel: 3.0,
                    max_turn: 0.05,
                };
                aim.steer(world.get_mut(ship).unwrap(), &env, 1.0);
                b.step(name, run, tick, &mut world);
                touching += (world.stats.contacts > 0) as u32;
            }
            let s = world.get(ship).unwrap();
            if run == 0 {
                println!(
                    "  {name}: in contact {touching} of 600 ticks, travelled {:.0} m, final speed {:.2} m/s",
                    s.pos.x + 250.0,
                    s.vel.x
                );
            }
        }
    }
}

fn totals(world: &World) -> (DVec3, DVec3, f64) {
    world
        .bodies()
        .fold((DVec3::ZERO, DVec3::ZERO, 0.0), |(p, l, e), (_, b)| {
            (
                p + b.momentum(),
                l + b.angular_momentum(),
                e + b.kinetic_energy(),
            )
        })
}

fn ram(b: &mut Bench) {
    println!("\n== ram: flagship at 20 m/s into the side of another, no gravity or drag ==");
    let hull = b.ship(FLAGSHIP);
    let calm = Env {
        gravity: 0.0,
        air_density: 0.0,
        friction: 0.5,
        crushing: true,
    };
    for (name, angle, offset) in [
        ("ram/side", 1.571, 0.0),
        ("ram/glancing", 0.3, 45.0),
        ("ram/stacked_hulls", 0.0, 0.0),
    ] {
        for run in 0..RUNS.min(3) {
            let mut world = scenery::world(empty_sky(), calm, 1);
            let a = add(&mut world, placed(&hull, DVec3::ZERO, DQuat::IDENTITY));
            let away = if name == "ram/stacked_hulls" {
                DVec3::new(10.0, 75.0, 8.0)
            } else {
                DVec3::new(330.0, 0.0, offset)
            };
            let _ = add(&mut world, placed(&hull, away, yaw(angle)));
            world.get_mut(a).unwrap().vel = if name == "ram/stacked_hulls" {
                DVec3::Y * 10.0
            } else {
                DVec3::X * 20.0
            };
            let before = totals(&world);
            for tick in 0..400 {
                b.step(name, run, tick, &mut world);
            }
            let after = totals(&world);
            if run == 0 {
                println!(
                    "  {name}: momentum error {:.1e}, angular {:.1e}, energy kept {:.3}",
                    (after.0 - before.0).length() / before.0.length(),
                    (after.1 - before.1).length() / before.1.length(),
                    after.2 / before.2
                );
            }
        }
    }
    println!("== escort: 1k ship fired at the flagship's side ==");
    let escort = b.ship("hull1k");
    for speed in [50.0, 200.0, 600.0] {
        for run in 0..RUNS.min(3) {
            let mut world = scenery::world(empty_sky(), calm, 1);
            let big = add(&mut world, placed(&hull, DVec3::ZERO, DQuat::IDENTITY));
            let small = add(
                &mut world,
                placed(&escort, DVec3::new(3.0, 0.0, -150.0), yaw(1.2)),
            );
            world.get_mut(small).unwrap().vel = DVec3::Z * speed;
            for tick in 0..100 {
                b.step(&format!("escort/{speed}"), run, tick, &mut world);
            }
            let (s, f) = (world.get(small).unwrap(), world.get(big).unwrap());
            let z = (f.rot.conjugate() * (s.pos - f.pos)).z;
            if run == 0 {
                println!(
                    "  {speed} m/s: escort ends at beam offset {z:.1} m, on the {} side",
                    if z < 0.0 { "near" } else { "FAR" }
                );
            }
        }
    }
}

/// Whole cross-sections amidships holding as close to `want` blocks as possible.
fn slab(blocks: &[Block], want: usize) -> Vec<[i32; 3]> {
    let mut per_slice = BTreeMap::new();
    blocks
        .iter()
        .for_each(|k| *per_slice.entry(k.at[0]).or_insert(0usize) += 1);
    let start = (blocks.iter().map(|k| k.at[0]).max().unwrap() + 1) / 2;
    let off = |lo: i32, hi: i32| {
        (lo..hi)
            .map(|x| per_slice.get(&x).copied().unwrap_or(0))
            .sum::<usize>()
            .abs_diff(want)
    };
    let (lo, hi) = (start - 30..start + 30)
        .flat_map(|a| (a + 1..a + 40).map(move |z| (a, z)))
        .min_by_key(|&(a, z)| off(a, z))
        .unwrap();
    blocks
        .iter()
        .map(|k| k.at)
        .filter(|c| (lo..hi).contains(&c[0]))
        .collect()
}

fn damage(b: &mut Bench) {
    println!("\n== damage: blocks broken in one tick, mass and connectivity included ==");
    for ship_name in [FLAGSHIP, "real391k"] {
        let mut hull = b.ship(ship_name);
        // The intact ship has been drawn already.
        hull.take_dirty_sections();
        let blocks = b.blocks(ship_name);
        // A crater: the blocks nearest to a point on the flank.
        let spot = blocks[blocks.len() / 3].at;
        let mut near = blocks.clone();
        near.sort_by_key(|k| (0..3).map(|a| (k.at[a] - spot[a]).pow(2)).sum::<i32>());
        let crater = |n: usize| near[..n].iter().map(|k| k.at).collect::<Vec<_>>();
        let scattered: Vec<[i32; 3]> = blocks
            .iter()
            .step_by(blocks.len() / 5000)
            .take(5000)
            .map(|k| k.at)
            .collect();
        let cases = [
            ("break_1", crater(1)),
            ("break_100_crater", crater(100)),
            ("break_5000_crater", crater(5000)),
            ("break_5000_scattered", scattered),
            ("break_5000_slab_and_split", slab(&blocks, 5000)),
        ];
        for (name, cells) in &cases {
            for run in 0..RUNS * 4 {
                let mut world = scenery::world(empty_sky(), Env::default(), 1);
                let ship = add(&mut world, placed(&hull, DVec3::ZERO, DQuat::IDENTITY));
                let full = format!("damage/{ship_name}/{name}");
                let out = b.time(&full, run, 0, || world.break_blocks(ship, cells).unwrap());
                let mut touched = world.remove(ship).unwrap();
                let severed = out.severed.iter();
                let mut severed: Vec<_> = severed.map(|&h| world.remove(h).unwrap()).collect();
                assert_eq!(touched.hull().mass(), touched.hull().recount());
                let parts = out.severed.len();
                let sections = b.time(&format!("{full}/redraw_sections"), run, 0, || {
                    touched.take_dirty_sections().len()
                });
                let of_parts = b.time(&format!("{full}/draw_severed"), run, 0, || {
                    let parts = severed.iter_mut();
                    parts.map(|p| p.take_dirty_sections().len()).sum::<usize>()
                });
                if run == 0 {
                    let sizes: Vec<u64> = severed.iter().map(|p| p.hull().blocks()).collect();
                    println!(
                        "  {ship_name}/{name}: {} broken, {parts} severed parts {:?}, {} debris blocks, {sections} sections redrawn and {of_parts} in severed parts",
                        out.removed.len(),
                        &sizes[..sizes.len().min(4)],
                        out.debris.len()
                    );
                }
            }
        }
    }
}

/// Five thousand posts cut from a plate at once, and the tick after.
fn breakup(b: &mut Bench) {
    println!("\n== breakup: 5000 fragments from one ship ==");
    let base = (0..250 * 5 * 80).map(|i| [i % 250, i / 250 % 5, i / 1250]);
    let posts = (0..5000).flat_map(|i| (5..14).map(move |y| [i % 125 * 2, y, i / 125 * 2]));
    let blocks: Vec<Block> = base
        .chain(posts)
        .map(|at| Block { at, material: 1 })
        .collect();
    let hull = Hull::build(&blocks, palette()).unwrap();
    let feet: Vec<[i32; 3]> = (0..5000).map(|i| [i % 125 * 2, 5, i / 125 * 2]).collect();
    for run in 0..RUNS * 2 {
        let mut world = scenery::world(empty_sky(), Env::default(), 1);
        let ship = add(&mut world, placed(&hull, DVec3::ZERO, DQuat::IDENTITY));
        let out = b.time("breakup/break", run, 0, || {
            world.break_blocks(ship, &feet).unwrap()
        });
        b.step("breakup/next_tick", run, 0, &mut world);
        if run == 0 {
            println!(
                "  {} bodies, {} debris blocks",
                world.bodies().count(),
                out.debris.len()
            );
        }
    }
}

/// Flagships of one shape in growing sizes, up to the largest the game wants, to see what grows faster than
/// the number of blocks.
fn sizes(b: &mut Bench) {
    println!("\n== sizes: one shape, up to 500,000 blocks ==");
    for [length, height, beam] in [[215, 40, 48], [272, 51, 60], [350, 66, 78]] {
        let blocks = test_hull(length, height, beam);
        let hull = Hull::build(&blocks, palette()).unwrap();
        let k = hull.blocks() / 1000;
        let name = |what: &str| format!("sizes/{k:03}k/{what}");
        let record = placed(&hull, DVec3::ZERO, DQuat::IDENTITY)
            .record(0)
            .unwrap();
        println!(
            "  {k}k: {length} x {height} x {beam}, {} surface blocks, {:.1} MB in the engine, record {} bytes, block list {:.1} MB",
            hull.surface_blocks(),
            (hull.shape().bytes() + hull.material().len()) as f64 / 1e6,
            record.to_bytes().len(),
            std::mem::size_of_val(&blocks[..]) as f64 / 1e6,
        );
        for run in 0..RUNS {
            let built = b.time(&name("load_build"), run, 0, || {
                Hull::build_in(record.room, &blocks, palette()).unwrap()
            });
            b.time(&name("load_restore"), run, 0, || {
                record.restore(built, &[]).unwrap()
            });
        }
        let env = Env::default();
        for run in 0..RUNS {
            let mut world = scenery::world(empty_sky(), env, 1);
            let mut ship = placed(&hull, DVec3::Y * 200.0, DQuat::IDENTITY);
            fit_engines(&mut ship, 1e8);
            ship.vel = DVec3::X * 20.0;
            let ship = b.time(&name("insert"), run, 0, || add(&mut world, ship));
            for tick in 0..200 {
                b.step(&name("cruise"), run, tick, &mut world);
            }
            // Cut through the middle.
            let [lo, hi] = hull.bounds().map(|c| hull.to_host(c));
            let at = (lo[0] + hi[0]) / 2;
            let cut = (lo[2]..hi[2]).flat_map(|z| (lo[1]..hi[1]).map(move |y| [at, y, z]));
            let cut: Vec<_> = cut.collect();
            b.time(&name("cut_hit"), run, 0, || world.hit(ship, &cut));
            b.step(&name("cut_step"), run, 0, &mut world);
            assert_eq!(world.bodies().count(), 2);
        }
        for run in 0..RUNS {
            // Falls three blocks onto rock.
            let mut world = scenery::world(flat_ground(200), env, 1);
            let up = DVec3::Y * (height as f64 * 0.5 + 3.0);
            add(&mut world, placed(&hull, up, DQuat::IDENTITY));
            for tick in 0..200 {
                b.step(&name("landing"), run, tick, &mut world);
            }
        }
        for run in 0..RUNS {
            // Bow first into the side of another one.
            let mut world = scenery::world(
                empty_sky(),
                Env {
                    gravity: 0.0,
                    ..env
                },
                1,
            );
            let gap = (length + beam) as f64 * 0.5 + 2.0;
            let mut ram = placed(&hull, -DVec3::X * gap, DQuat::IDENTITY);
            ram.vel = DVec3::X * 60.0;
            add(&mut world, ram);
            let side = yaw(std::f64::consts::FRAC_PI_2);
            add(&mut world, placed(&hull, DVec3::Y * 0.3, side));
            let mut lost = 0;
            for tick in 0..100 {
                b.step(&name("ram"), run, tick, &mut world);
                lost += world.wreckage.blocks.len();
            }
            if run == 0 {
                println!("  {k}k: the ram breaks {lost} blocks");
            }
        }
    }
}

fn draw(b: &mut Bench) {
    println!("\n== draw data ==");
    let size = |s: &[Section]| {
        let quads: usize = s.iter().map(|s| s.quads.len()).sum();
        let faces: u32 = s.iter().map(|s| s.faces).sum();
        format!(
            "{faces} faces, {quads} quads, {} sections, {:.0} kB",
            s.len(),
            (quads * 4 + s.len() * SECTION_BYTES) as f64 / 1000.0
        )
    };
    for name in [FLAGSHIP, "real391k", "hull1k"] {
        let hull = b.ship(name);
        for run in 0..RUNS {
            let full = DrawGrid::full(&hull);
            let l0 = b.time(&format!("draw/{name}/lod0"), run, 0, || full.mesh());
            let l0s = b.time(&format!("draw/{name}/lod0_sealed"), run, 0, || {
                full.sealed().mesh()
            });
            let l1 = b.time(&format!("draw/{name}/lod1_sealed"), run, 0, || {
                full.halved().sealed().mesh()
            });
            let l2 = b.time(&format!("draw/{name}/lod2_sealed"), run, 0, || {
                full.halved().halved().sealed().mesh()
            });
            if run == 0 {
                for (label, mesh) in [
                    ("lod0 all faces", &l0),
                    ("lod0 sealed", &l0s),
                    ("lod1 sealed", &l1),
                    ("lod2 sealed", &l2),
                ] {
                    println!("  {name} {label}: {}", size(mesh));
                }
            }
        }
    }
}

/// Eight flagships and forty escorts over ground. In a battle two rows of flagships charge each other
/// at a closing speed of 30 m/s while the escorts dive on them.
fn fleet(b: &mut Bench, threads: usize, battle: bool) -> (World, Vec<SlotHandle>) {
    let (big, small) = (b.ship(FLAGSHIP), b.ship("hull1k"));
    let mut world = scenery::world(b.canyon(700, 460, 0.0), Env::default(), threads);
    let mut ships = Vec::new();
    for i in 0..8 {
        let (col, row) = (i % 4, i / 4);
        let side = if row == 0 { 1.0 } else { -1.0 };
        let gap = if battle { 160.0 } else { 260.0 };
        let height = if battle { 60.0 } else { 160.0 };
        let at = DVec3::new(-480.0 + 320.0 * col as f64, height, 90.0 + gap * row as f64);
        let mut ship = placed(&big, at, DQuat::IDENTITY);
        ship.vel = if battle {
            DVec3::Z * 15.0 * side
        } else {
            DVec3::X * 10.0
        };
        ships.push(add(&mut world, ship));
    }
    for i in 0..40 {
        let height = if battle { 150.0 } else { 300.0 };
        let at = DVec3::new(
            -500.0 + 25.0 * i as f64,
            height,
            60.0 + 45.0 * (i % 5) as f64,
        );
        let mut ship = placed(&small, at, yaw(i as f64));
        ship.vel = if battle {
            DVec3::Y * -40.0
        } else {
            DVec3::ZERO
        };
        ships.push(add(&mut world, ship));
    }
    (world, ships)
}

fn steer_fleet(world: &mut World, ships: &[SlotHandle], tick: usize, battle: bool) {
    let env = world.env;
    for (i, &h) in ships.iter().enumerate() {
        let Some(s) = world.get_mut(h) else { continue };
        let velocity = match (battle, i < 8) {
            (true, true) => DVec3::Z * if i < 4 { 15.0 } else { -15.0 },
            (true, false) => {
                DVec3::Y
                    * if (tick / 100 + i).is_multiple_of(2) {
                        -40.0
                    } else {
                        40.0
                    }
            }
            (false, true) => DVec3::X * 10.0,
            (false, false) => s.rot * DVec3::X * 30.0,
        };
        let facing = if i < 8 {
            DQuat::IDENTITY
        } else {
            yaw(i as f64 + tick as f64 * 0.01)
        };
        Helm {
            velocity,
            facing,
            max_accel: 4.0,
            max_turn: 0.3,
        }
        .steer(s, &env, 1.0);
    }
}

fn fleets(b: &mut Bench) {
    println!("\n== fleet: 8 flagships and 40 escorts of 1k blocks ==");
    let blocks = b.blocks(FLAGSHIP);
    for (label, battle) in [("battle", true), ("fly", false)] {
        for threads in [1, 8] {
            for run in 0..3 {
                let (mut world, ships) = fleet(b, threads, battle);
                let mut crushed = 0;
                for tick in 0..300 {
                    let start = Instant::now();
                    steer_fleet(&mut world, &ships, tick, battle);
                    if battle {
                        // Every tick eight shells each blow a hole of about 30 blocks into a flagship.
                        for shell in 0..8 {
                            let at = blocks[(tick * 8 + shell) * 7919 % blocks.len()].at;
                            let hole: Vec<[i32; 3]> = (0..125)
                                .map(|i| [i % 5 - 2, i / 5 % 5 - 2, i / 25 - 2])
                                .filter(|d| d.iter().map(|v| v * v).sum::<i32>() <= 4)
                                .map(|d| [at[0] + d[0], at[1] + d[1], at[2] + d[2]])
                                .collect();
                            world.hit(ships[shell], &hole);
                        }
                    }
                    world.step().unwrap();
                    let us = start.elapsed().as_secs_f64() * 1e6;
                    let s = world.stats;
                    let now = world.wreckage.blocks.len() + world.wreckage.terrain.len();
                    crushed += now;
                    assert!(tick > 0 || s.touches == 0, "ships must start apart");
                    let name = format!("fleet/{label}/{threads}_threads");
                    b.judge(&name, &world);
                    b.record(&name, run, tick, us, &work_done(&world));
                }
                assert!(world.bodies().all(|(_, b)| b.is_finite()));
                if run == 0 {
                    println!(
                        "  {label}, {threads} threads: {crushed} blocks crushed, {} bodies, hash {:016x}",
                        world.bodies().count(),
                        world.state_hash()
                    );
                }
            }
        }
    }
}

/// Ten simulated minutes of hits, crashes and landings, hashed every tick for several thread counts.
fn soak(b: &mut Bench) {
    println!("\n== soak: 12000 ticks, one flagship, 12 escorts, regular damage ==");
    let (big, small) = (b.ship(FLAGSHIP), b.ship("hull1k"));
    let mut reference: Option<Vec<u64>> = None;
    for threads in [1, 2, 8] {
        let mut world = scenery::world(b.canyon(400, 160, 2.0), Env::default(), threads);
        let flagship = add(
            &mut world,
            placed(&big, DVec3::new(0.0, 60.0, 80.0), DQuat::IDENTITY),
        );
        let mut ships = vec![flagship];
        for i in 0..12 {
            ships.push(add(
                &mut world,
                placed(
                    &small,
                    DVec3::new(-150.0 + 25.0 * i as f64, 110.0, 80.0),
                    yaw(i as f64),
                ),
            ));
        }
        world
            .characters
            .push(Character::new(DVec3::new(0.0, 130.0, 80.0)));
        let hits = b.blocks(FLAGSHIP);
        let (mut hashes, mut bad, mut deepest) = (Vec::new(), 0, 0.0f64);
        for tick in 0..12_000usize {
            let env = world.env;
            for (i, &h) in ships.iter().enumerate() {
                let Some(s) = world.get_mut(h) else { continue };
                // Everyone is drawn to the middle of the valley; lift drops out in turns, so ships land and crash.
                let centre = DVec3::new(0.0, 60.0, 80.0);
                let lifted = (tick / 600 + i) % 3 != 0;
                let velocity = ((centre - s.pos) * 0.2).clamp_length_max(20.0);
                let facing = yaw(tick as f64 * TICK * 0.05 * (1 + i % 2) as f64);
                Helm {
                    velocity,
                    facing,
                    max_accel: 4.0,
                    max_turn: 0.2,
                }
                .steer(s, &env, if lifted { 1.0 } else { 0.3 });
            }
            if tick % 100 == 50 {
                let from = tick * 7919 % (hits.len() - 100);
                let cells: Vec<[i32; 3]> = hits[from..from + 100].iter().map(|k| k.at).collect();
                ships.extend(world.break_blocks(flagship, &cells).unwrap().severed);
            }
            if tick == 9000 {
                ships.extend(
                    world
                        .break_blocks(flagship, &slab(&hits, 5000))
                        .unwrap()
                        .severed,
                );
            }
            b.step(&format!("soak/{threads}_threads"), 0, tick, &mut world);
            ships.extend(world.wreckage.splits.iter().flat_map(|s| &s.1));
            bad += world.bodies().filter(|(_, s)| !s.is_finite()).count();
            deepest = world.bodies().map(|(_, s)| s.pos.y).fold(deepest, f64::min);
            hashes.push(world.state_hash());
        }
        println!(
            "  {threads} threads: {} bodies at the end, {bad} non-finite, lowest centre {deepest:.1} m, final hash {:016x}, equal to 1 thread: {}",
            world.bodies().count(),
            hashes.last().unwrap(),
            reference.as_ref().is_none_or(|r| *r == hashes)
        );
        reference.get_or_insert(hashes);
    }
}

fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let [shapes, out, only @ ..] = args.as_slice() else {
        eprintln!("usage: bench <shape dir> <out dir> [scenario...]");
        std::process::exit(2);
    };
    type Scenario = fn(&mut Bench);
    let all: [(&str, Scenario); 13] = [
        ("create", create),
        ("snapshot", snapshot),
        ("cruise", cruise),
        ("rest", rest),
        ("scrape", scrape),
        ("worst", worst),
        ("ram", ram),
        ("damage", damage),
        ("breakup", breakup),
        ("sizes", sizes),
        ("draw", draw),
        ("fleet", fleets),
        ("soak", soak),
    ];
    for (name, run) in all
        .into_iter()
        .filter(|(n, _)| only.is_empty() || only.iter().any(|o| o == n))
    {
        let mut csv =
            BufWriter::new(File::create(PathBuf::from(out).join(format!("{name}.csv"))).unwrap());
        writeln!(csv, "case,run,tick,us,load1,substeps,touches,contacts,groups,crushed,limited_J,capped,newton,residual,stuck,faults,work").unwrap();
        let mut bench = Bench {
            shapes: shapes.into(),
            csv,
            samples: BTreeMap::new(),
            load: load_average(),
            canyons: HashMap::new(),
            quality: BTreeMap::new(),
        };
        run(&mut bench);
        println!(
            "  -- load average {} before, {} after --",
            bench.load,
            load_average()
        );
        bench.report();
    }
}
