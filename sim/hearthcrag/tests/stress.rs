//! Random worlds that try to break the engine: absurd speeds, spins, loads and shapes, hits, late edits,
//! ships moved, swapped and removed by hand. After every tick the promises made to the host are checked.

use std::collections::HashMap;
use std::sync::atomic::{AtomicU64, Ordering};

use glam::{DQuat, DVec3};
use hearthcrag::body::{Body, Engine, Env, Load, Push};
use hearthcrag::character::Character;
use hearthcrag::group::BUDGET;
use hearthcrag::hull::{Block, Hull, Materials, Palette};
use hearthcrag::record::Record;
use hearthcrag::scenery::{
    self, canyon, empty_sky, flat_ground, palette, solid_box, terrain, test_hull,
};
use hearthcrag::snapshot::Snapshot;
use hearthcrag::world::{Cells, Ground, MAX_SPEED, TICK, Terrain, Waits, World};
use neutron_sim::handles::SlotHandle;

/// Splitmix: enough randomness for shapes and dice.
#[derive(Clone)]
struct Dice(u64);

impl Dice {
    fn roll(&mut self) -> u64 {
        self.0 = self.0.wrapping_add(0x9e37_79b9_7f4a_7c15);
        let z = (self.0 ^ self.0 >> 30).wrapping_mul(0xbf58_476d_1ce4_e5b9);
        let z = (z ^ z >> 27).wrapping_mul(0x94d0_49bb_1331_11eb);
        z ^ z >> 31
    }

    fn below(&mut self, n: u64) -> u64 {
        self.roll() % n
    }

    fn one_in(&mut self, n: u64) -> bool {
        self.below(n) == 0
    }

    /// Between -1 and 1.
    fn unit(&mut self) -> f64 {
        self.roll() as f64 / u64::MAX as f64 * 2.0 - 1.0
    }

    fn vector(&mut self, size: f64) -> DVec3 {
        DVec3::new(self.unit(), self.unit(), self.unit()) * size
    }

    fn pick<T: Copy>(&mut self, from: &[T]) -> T {
        from[self.below(from.len() as u64) as usize]
    }

    fn turn(&mut self) -> DQuat {
        if self.one_in(3) {
            return DQuat::IDENTITY;
        }
        let v = self.vector(1.0);
        DQuat::from_xyzw(v.x, v.y, v.z, self.unit() + 1.5).normalize()
    }

    /// Now and then something that is not a sane number at all.
    fn number(&mut self, size: f64) -> f64 {
        match self.below(40) {
            0 => f64::NAN,
            1 => f64::INFINITY,
            2 => -1e300,
            3 => 1e17,
            _ => self.unit() * size,
        }
    }

    fn cell(&mut self, reach: i32) -> [i32; 3] {
        if self.one_in(30) {
            return [0; 3].map(|_| self.pick(&[i32::MIN, i32::MAX, 0, -1, 1 << 20]));
        }
        [0; 3].map(|_| self.below(reach as u64 + 4) as i32 - 2)
    }
}

/// Material 3 weighs nothing, 4 is too heavy for any sum, 5 is very light, 6 never breaks.
fn materials() -> Palette {
    let mut m = Materials {
        kg: palette().kg,
        strength: palette().strength,
        key: palette().key,
    };
    (m.kg[3], m.kg[4], m.kg[5]) = (0, u32::MAX, 1);
    m.strength[6] = f64::INFINITY;
    std::sync::Arc::new(m)
}

fn shape(dice: &mut Dice) -> Vec<Block> {
    let mut blocks = match dice.below(6) {
        0 => solid_box([1 + dice.below(4) as i32, 1, 1]),
        1 => solid_box([1; 3].map(|v| v + dice.below(9) as i32)),
        2 => solid_box([40 + dice.below(200) as i32, 1 + dice.below(2) as i32, 1]),
        3 => test_hull(14 + dice.below(30) as i32, 7, 9),
        // Two blocks joined by a thread.
        4 => {
            let mut b = solid_box([13, 5, 5]);
            b.retain(|b| !(5..8).contains(&b.at[0]) || b.at[1] == 2 && b.at[2] == 2);
            b
        }
        // A random walk.
        _ => {
            let mut at = [0; 3];
            let walk = (0..20 + dice.below(200)).map(|_| {
                at[dice.below(3) as usize] += dice.pick(&[-1, 1]);
                Block { at, material: 1 }
            });
            walk.collect()
        }
    };
    let main = dice.pick(&[1, 1, 2, 5, 6]);
    let other = if dice.one_in(20) {
        dice.pick(&[3, 4])
    } else {
        2
    };
    for b in &mut blocks {
        b.material = if dice.one_in(9) { other } else { main };
    }
    blocks
}

/// Makes the same ship as often as asked.
type Maker = Box<dyn Fn() -> Box<Body>>;

/// A hull straight from blocks, or through a snapshot whose world keeps changing.
fn hull(dice: &mut Dice) -> Option<Hull> {
    let blocks = shape(dice);
    if dice.one_in(2) {
        return Hull::build(&blocks, materials()).ok();
    }
    let (mut lo, mut hi) = ([i32::MAX; 3], [i32::MIN; 3]);
    for b in &blocks {
        for a in 0..3 {
            (lo[a], hi[a]) = (lo[a].min(b.at[a]), hi[a].max(b.at[a] + 1));
        }
    }
    if dice.one_in(20) {
        // Nonsense boxes have to be refused, not tried.
        let box_ = [dice.cell(1000), dice.cell(i32::MAX - 9)];
        if let Ok(s) = Snapshot::new(box_) {
            assert!(s.sections() > 0);
        }
    }
    let mut live: HashMap<[i32; 3], u8> = blocks.iter().map(|b| (b.at, b.material)).collect();
    let mut snapshot = Snapshot::new([lo, hi]).unwrap();
    let edit = |live: &mut HashMap<[i32; 3], u8>, s: &mut Snapshot, dice: &mut Dice| {
        for _ in 0..dice.below(12) {
            let at = dice.pick(&blocks).at;
            let material = dice.pick(&[0, 0, 1, 2, 5]);
            let material = if dice.one_in(60) { 3 } else { material };
            live.insert(at, material);
            s.changed(Block { at, material });
            let far = dice.cell(1 << 20);
            let inside = (0..3).all(|a| far[a] >= lo[a] && far[a] < hi[a]);
            if !inside {
                s.changed(Block { at: far, material });
            }
        }
    };
    loop {
        edit(&mut live, &mut snapshot, dice);
        let done = snapshot.copy(1 + dice.below(3) as usize, |section, cells| {
            for (i, cell) in cells.iter_mut().enumerate() {
                let i = i as i32;
                let at = [i % 16, i / 16 % 16, i / 256];
                let at = [0, 1, 2].map(|a| section[a] * 16 + at[a]);
                *cell = live.get(&at).copied().unwrap_or(0);
            }
        });
        if done {
            break;
        }
    }
    let copied = snapshot.finish().unwrap();
    edit(&mut live, &mut snapshot, dice);
    let hull = snapshot.catch_up(copied.build(materials()).ok()?).ok()?;
    let mut got: Vec<_> = hull
        .block_list()
        .iter()
        .map(|b| (b.at, b.material))
        .collect();
    let mut want: Vec<_> = live.into_iter().filter(|l| l.1 != 0).collect();
    got.sort_unstable();
    want.sort_unstable();
    assert_eq!(got, want);
    Some(hull)
}

fn fresh_box() -> Box<Body> {
    let hull = Hull::build(&solid_box([1; 3]), palette()).unwrap();
    Box::new(Body::new(hull, DVec3::ZERO, DQuat::IDENTITY))
}

fn ground(dice: &mut Dice) -> Terrain {
    match dice.below(5) {
        0 => empty_sky(),
        1 => flat_ground(60),
        2 => terrain([-60, -40, -1], [60, 60, 0], |_| true),
        3 => canyon(60, 40, 4.0),
        _ => terrain([-40, -40, -40], [40, 40, 40], |c| {
            c.iter().filter(|v| v.rem_euclid(13) < 2).count() >= 2
        }),
    }
}

/// How deep blocks of two ships sit inside each other, measured by block centres.
fn overlap(world: &World) -> f64 {
    let ships: Vec<&Body> = world.bodies().map(|b| b.1).collect();
    let mut worst = 0.0f64;
    for (i, a) in ships.iter().enumerate() {
        for b in ships.iter().skip(i + 1) {
            if (a.pos - b.pos).length() > a.radius() + b.radius() {
                continue;
            }
            for k in a.hull().block_list() {
                let p = a.host_to_world(DVec3::from_array(k.at.map(|v| v as f64 + 0.5)));
                let q = b.world_to_host(p);
                let c = q.floor();
                if b.hull().has_block(c.to_array().map(|v| v as i32)) {
                    let to_side = (q - c).min(DVec3::ONE - (q - c)).min_element();
                    worst = worst.max(0.5 + to_side);
                }
            }
        }
    }
    worst
}

fn mark(b: &Body) -> u64 {
    let mut d = hearthcrag::digest::Digest::default();
    hearthcrag::digest::Digested::digest(b, &mut d);
    d.0
}

/// The ship after a trip through what a host stores.
fn stored(b: &Body, tick: u64) -> Box<Body> {
    let record = Record::from_bytes(&b.record(tick).unwrap().to_bytes()).unwrap();
    let hull = Hull::build_in(record.room, &b.hull().block_list(), materials()).unwrap();
    let mut body = record.restore(hull, b.loads()).unwrap();
    body.engines = b.engines.clone();
    let mut world = World::new(empty_sky(), Env::default(), 1);
    let h = world.insert(record.id, body).unwrap();
    world.remove(h).unwrap()
}

fn energy(world: &World) -> f64 {
    world.bodies().map(|(_, b)| b.kinetic_energy()).sum()
}

#[derive(Default)]
struct Totals {
    ticks: AtomicU64,
    ships: AtomicU64,
    broken: AtomicU64,
    splits: AtomicU64,
    limited: AtomicU64,
    capped: AtomicU64,
    stuck: AtomicU64,
    substeps: AtomicU64,
    yielded: AtomicU64,
    coarse: AtomicU64,
    /// Most work of a group in one tick.
    work: AtomicU64,
    /// Worst error of the energy books in closed worlds, in parts per billion of the energy at the start.
    books: AtomicU64,
    /// Most energy a tick added to a closed world, in the same measure.
    gain: AtomicU64,
    /// Deepest overlap between ships that did not start in each other, in thousandths of a block.
    overlap: AtomicU64,
}

/// One random world, together with a twin that is built in another order, runs on another number of
/// threads and gets extra calls that must not matter.
fn run(seed: u64, ticks: u64, totals: &Totals) {
    let mut dice = Dice(seed);
    // Closed worlds are left alone, so that energy can only go where the ledger says.
    let closed = dice.one_in(3);
    let gravity = if closed {
        0.0
    } else {
        dice.pick(&[0.0, 9.81, -3.0])
    };
    let env = Env {
        gravity,
        air_density: if closed { 0.0 } else { dice.pick(&[0.0, 1.2]) },
        friction: dice.pick(&[0.0, 0.5, 3.0]),
        crushing: !dice.one_in(3),
    };
    let ground = ground(&mut dice);
    // With nothing to push against and nothing lost, momentum can go nowhere.
    let floating = closed && !env.crushing && ground.bounds().is_none();
    let twin_threads = if seed.is_multiple_of(50) { 2 } else { 1 };
    let mut worlds = [
        scenery::world(ground.clone(), env, 1),
        scenery::world(ground, env, twin_threads),
    ];
    // Every other world has no budget at all, so that whatever is left out when there is too much to do is
    // left out all the time.
    let budget = if seed.is_multiple_of(2) { BUDGET } else { 0 };
    worlds.iter_mut().for_each(|w| w.budget = budget);
    let speed = dice.pick(&[1.0, 20.0, 200.0, 900.0, 5000.0]);
    let spin = dice.pick(&[0.0, 1.0, 30.0, 1e4]);
    let mut fleet: Vec<(u64, Maker)> = Vec::new();
    let mut next_id = 1u64;
    let new_ship = |dice: &mut Dice| -> Option<Maker> {
        let hull = hull(dice)?;
        let (pos, rot) = (dice.vector(45.0) + DVec3::Y * 12.0, dice.turn());
        let (vel, spin) = (dice.vector(speed), dice.vector(spin));
        Some(Box::new(move || {
            let mut b = Body::new(hull.clone(), pos, rot);
            (b.vel, b.spin) = (vel, spin);
            Box::new(b)
        }))
    };
    for _ in 0..1 + dice.below(7) {
        if let Some(ship) = new_ship(&mut dice) {
            fleet.push((next_id * 7919, ship));
            next_id += 1;
        }
    }
    let mut handles: HashMap<u64, [SlotHandle; 2]> = HashMap::new();
    for (i, world) in worlds.iter_mut().enumerate() {
        let mut order: Vec<usize> = (0..fleet.len()).collect();
        if i == 1 {
            order.reverse();
        }
        for at in order {
            let (id, ship) = &fleet[at];
            let h = world.insert(*id, ship()).unwrap();
            handles.entry(*id).or_insert([h; 2])[i] = h;
        }
    }
    let apart = overlap(&worlds[0]) == 0.0;
    let start = energy(&worlds[0]) + worlds[0].ledger.limited;
    for (i, world) in worlds.iter_mut().enumerate() {
        for k in 0..2 {
            let at = DVec3::new(k as f64 * 9.0, 40.0, 3.0);
            world.characters.push(Character::new(at));
        }
        assert_eq!(world.stats.bad_states, 0, "{i}");
    }
    let trace = std::env::var("HEARTHCRAG_TRACE").is_ok();
    let mut expect_faults = 0;
    for tick in 0..ticks {
        let ids: Vec<u64> = worlds[0].bodies().map(|(_, b)| b.id()).collect();
        for (i, world) in worlds.iter().enumerate() {
            for (h, b) in world.bodies() {
                handles.entry(b.id()).or_insert([h; 2])[i] = h;
            }
        }
        if !closed && !ids.is_empty() && dice.one_in(4) {
            let id = dice.pick(&ids);
            let action = dice.below(17);
            if trace {
                println!("tick {tick}: {action} on {id}");
            }
            let state = dice.clone();
            let mut faults = [0; 2];
            let fresh = if action == 6 || action == 7 {
                new_ship(&mut dice)
            } else {
                None
            };
            for (i, world) in worlds.iter_mut().enumerate() {
                let mut dice = state.clone();
                let h = handles[&id][i];
                let mut ship = world.get_mut(h).unwrap();
                match action {
                    0 => ship.force = DVec3::new(dice.number(1e9), dice.number(1e12), 0.0),
                    1 => ship.torque = DVec3::new(0.0, dice.number(1e13), dice.number(1e8)),
                    2 => {
                        let push = Push::Thrust(DVec3::new(dice.number(1e8), 0.0, 1e5));
                        let at = dice.cell(9);
                        ship.engines.push(Engine { at, push });
                        let push = Push::Lift(dice.number(1e7));
                        ship.engines.push(Engine { at: [0; 3], push });
                    }
                    3 | 4 => {
                        let cells: Vec<_> = (0..dice.below(40)).map(|_| dice.cell(12)).collect();
                        if action == 3 {
                            world.hit(h, &cells);
                        } else {
                            world.break_blocks(h, &cells);
                        }
                    }
                    5 => {
                        ship.vel = DVec3::new(dice.number(1e4), dice.number(1e4), 0.0);
                        ship.spin.x = dice.number(1e3);
                        let sane = |v: DVec3| v.abs().max_element() <= 1e12 && v.is_finite();
                        faults[i] += (!sane(ship.vel) || !sane(ship.spin)) as u32;
                    }
                    6 => {
                        if let Some(fresh) = &fresh {
                            let _ = world.insert(next_id * 7919, fresh());
                        }
                    }
                    // Another ship in its place.
                    7 => {
                        if let Some(fresh) = &fresh {
                            world.remove(h).unwrap();
                            world.insert(id, fresh()).unwrap();
                        }
                    }
                    // Building and mining: all of an edit happens or nothing.
                    12 | 13 => {
                        let hull = ship.body().hull();
                        let list = hull.block_list();
                        let near = |dice: &mut Dice| {
                            let mut at = dice.pick(&list).at;
                            at[dice.below(3) as usize] += dice.pick(&[-1, 0, 1]);
                            let material = dice.pick(&[0, 1, 1, 2, 5]);
                            let bad = dice.one_in(60);
                            Block {
                                at: if bad { dice.cell(1 << 20) } else { at },
                                material: if dice.one_in(60) { 3 } else { material },
                            }
                        };
                        let edits: Vec<_> = (0..dice.below(30)).map(|_| near(&mut dice)).collect();
                        let before = hull.fingerprint();
                        let done = world.edit(h, &edits).unwrap().is_ok();
                        let hull = world.get(h).unwrap().hull();
                        assert_eq!(hull.mass(), hull.recount());
                        assert!(done || hull.fingerprint() == before);
                        for b in edits.iter().rev().filter(|_| done) {
                            let later = edits.iter().rfind(|e| e.at == b.at).unwrap();
                            assert_eq!(hull.has_block(b.at), later.material != 0);
                        }
                    }
                    14 => {
                        let kg = dice.number(1e6);
                        let at = dice.vector(6.0) + 3.0;
                        ship.set_load(Load {
                            key: 1,
                            at,
                            on: dice.cell(9),
                            kg,
                            own: [0.0; 6],
                        });
                        ship.push(at, dice.vector(1e6));
                    }
                    // Out and in again: parked, or through what the host stores.
                    15 => {
                        let stored = ship.body().record(tick).unwrap().to_bytes();
                        if dice.one_in(2) {
                            assert_eq!(world.park(h), Some(id));
                            assert!(world.insert(id, fresh_box()).is_err());
                            world.unpark(id).unwrap();
                        } else {
                            let record = Record::from_bytes(&stored).unwrap();
                            let old = world.remove(h).unwrap();
                            let body = record.restore(old.hull().clone(), old.loads()).unwrap();
                            let moved = (body.pos - old.pos).length();
                            // The host may just have set the ship somewhere.
                            assert!(moved <= 1e-6 * (1.0 + old.pos.length()));
                            world.insert(id, body).unwrap();
                        }
                    }
                    8 => ship.pos += dice.vector(30.0),
                    9 => {
                        ship.pos.x = dice.number(1e7);
                        faults[i] += (ship.pos.x.is_nan() || ship.pos.x.abs() > 1e8) as u32;
                    }
                    10 => drop(world.remove(h)),
                    // Ground comes and goes under and around the ship.
                    16 => {
                        let near = ship
                            .body()
                            .pos
                            .clamp(DVec3::splat(-50.0), DVec3::splat(50.0));
                        let mut cells: Vec<_> = (0..dice.below(60))
                            .map(|_| {
                                let at = (near + dice.vector(9.0)).floor().to_array();
                                let ground = [Ground::Empty, Ground::Soft, Ground::Hard];
                                (at.map(|v| v as i32), dice.pick(&ground))
                            })
                            .collect();
                        cells.sort_unstable_by_key(|c| c.0);
                        cells.dedup_by_key(|c| c.0);
                        if i == 1 {
                            cells.reverse();
                        }
                        let done = world.edit_terrain(&cells).is_ok();
                        for (at, ground) in cells.iter().filter(|_| done) {
                            assert_eq!(world.terrain().get(*at), *ground);
                        }
                    }
                    _ => {
                        let c = &mut world.characters[0];
                        c.jump = true;
                        c.wish = DVec3::new(dice.number(9.0), 0.0, 1.0);
                        c.vel.y = dice.number(300.0);
                    }
                }
            }
            next_id += 1;
            expect_faults = faults[0];
        }
        if dice.one_in(5) && !ids.is_empty() {
            // Things that change nothing: a miss, looking at the draw data, an id that is taken.
            let h = handles[&dice.pick(&ids)][1];
            worlds[1].hit(h, &[[5000; 3], [i32::MIN; 3]]);
            worlds[1].break_blocks(h, &[[-5000; 3]]);
            if let Some(mut b) = worlds[1].get_mut(h) {
                b.take_dirty_sections();
            }
        }
        let last = energy(&worlds[0]);
        let momentum = |w: &World| w.bodies().map(|(_, b)| b.momentum()).sum::<DVec3>();
        let blocks = |w: &World| w.bodies().map(|(_, b)| b.hull().blocks()).sum::<u64>();
        let (pushed, whole) = (momentum(&worlds[0]), blocks(&worlds[0]));
        let moving: f64 = worlds[0].bodies().map(|(_, b)| b.momentum().length()).sum();
        // Contacts are solved to 5e-5 m/s, so an impulse can be out by its size times that.
        let slack = |(_, b): (_, &Body)| b.mass() * b.top_speed() * 5e-5;
        let slack: f64 = worlds[0].bodies().map(slack).sum();
        let hash = worlds[0].state_hash();
        if hash != worlds[1].state_hash() {
            for w in &worlds {
                let one = |b: &Body| {
                    let mut d = hearthcrag::digest::Digest::default();
                    hearthcrag::digest::Digested::digest(b, &mut d);
                    (
                        b.id(),
                        d.0,
                        b.pos,
                        b.rot,
                        b.vel,
                        b.spin,
                        b.force,
                        b.torque,
                        b.engines.len(),
                    )
                };
                println!("{:?}", w.bodies().map(|b| one(b.1)).collect::<Vec<_>>());
            }
        }
        assert_eq!(
            hash,
            worlds[1].state_hash(),
            "seed {seed} tick {tick} before"
        );

        let ages: Vec<_> = worlds[0]
            .bodies()
            .map(|(h, b)| (h, b.age(), b.pos, b.radius()))
            .collect();
        worlds.iter_mut().for_each(|w| w.step().unwrap());

        let at = format!("seed {seed} tick {tick}");
        let world = &worlds[0];
        assert_eq!(
            world.state_hash(),
            worlds[1].state_hash(),
            "{at}: twins part"
        );
        let stats = world.stats;
        let w = &world.wreckage;
        let accounted = blocks(world) + w.blocks.len() as u64 + w.debris.len() as u64;
        assert_eq!(accounted, whole, "{at}: blocks went missing");
        if trace {
            let l = world.ledger;
            let now = energy(world) + l.crushing + l.heat + l.debris + l.limited;
            println!(
                "{at}: apart {apart} {env:?} off {:e} of {start:e}, {stats:?} {l:?}",
                now - start
            );
            for (_, b) in world.bodies() {
                println!(
                    "   {} {} at {:.2} vel {:.2} spin {:.2} r {:.1}",
                    b.id(),
                    b.hull().blocks(),
                    b.pos,
                    b.vel,
                    b.spin,
                    b.radius()
                );
            }
        }
        // Debris takes its momentum along.
        if floating && world.wreckage.debris.is_empty() {
            let gone = (momentum(world) - pushed).length();
            assert!(gone <= moving * 1e-9, "{at}: {gone:e} of {moving:e}");
        }
        // A second fault may only come from the host's own numbers.
        assert!(stats.bad_states <= expect_faults, "{at}: {stats:?}");
        expect_faults = 0;
        for (h, age, pos, radius) in ages {
            // Ships only vanish by being broken or crushed to bits.
            let Some(b) = world.get(h) else { continue };
            assert_eq!(b.age(), age + 1.0, "{at}: lost time");
            // Where the host puts nonsense, the ship goes back to its last sound place.
            if !pos.is_finite() || pos.abs().max_element() > 1e8 {
                continue;
            }
            let went = (b.pos - pos).length();
            // Crushing moves the centre of mass, at most from one end of the old ship to the other.
            let shift = radius * 2.0;
            assert!(went <= MAX_SPEED * TICK * 1.01 + shift, "{at}: went {went}");
        }
        for (_, b) in world.bodies() {
            assert!(b.is_finite(), "{at}");
            if (seed + tick + b.id()).is_multiple_of(4) {
                assert_eq!(
                    mark(b),
                    mark(&stored(b, tick)),
                    "{at}: {} is not itself",
                    b.id()
                );
            }
            assert!(
                b.top_speed() <= MAX_SPEED * (1.0 + 1e-9),
                "{at}: {}",
                b.top_speed()
            );
            assert!(b.hull().blocks() > 0, "{at}");
        }
        assert!(world.characters.iter().all(|c| c.pos.is_finite()), "{at}");
        if tick % 16 == 0 {
            for (_, b) in world.bodies() {
                assert_eq!(b.hull().mass(), b.hull().recount(), "{at}");
            }
        }
        if closed && start > 0.0 {
            let l = world.ledger;
            let now = energy(world) + l.crushing + l.heat + l.debris + l.limited;
            let error = ((now - start) / start).abs();
            assert!(error < 1e-6, "{at}: books are off by {error:e}, {l:?}");
            totals
                .books
                .fetch_max((error * 1e9) as u64, Ordering::Relaxed);
            let gain = (energy(world) - last) / start;
            totals
                .gain
                .fetch_max((gain * 1e9) as u64, Ordering::Relaxed);
            assert!(
                gain * start < 1e-6 * start + 4.0 * slack,
                "{at}: gained {gain:e}"
            );
        }
        if closed && apart && tick % 4 == 0 {
            let deep = overlap(world);
            totals
                .overlap
                .fetch_max((deep * 1e3) as u64, Ordering::Relaxed);
        }
        let add = |to: &AtomicU64, n: u64| to.fetch_add(n, Ordering::Relaxed);
        add(&totals.ticks, 1);
        add(&totals.broken, world.wreckage.blocks.len() as u64);
        add(&totals.splits, world.wreckage.splits.len() as u64);
        add(&totals.limited, (stats.limited > 0.0) as u64);
        add(&totals.capped, stats.capped as u64);
        add(&totals.stuck, stats.stuck as u64);
        add(&totals.yielded, stats.yielded as u64);
        add(&totals.coarse, stats.coarse as u64);
        totals.work.fetch_max(stats.work, Ordering::Relaxed);
        // One budget each for searching and solving, and beyond that a little for every pair and substep.
        let most = 2 * BUDGET + 4 * stats.substeps as u64 * stats.pairs.max(4) as u64 * 1000;
        assert!(stats.work <= most, "{at}: {stats:?}");
        add(&totals.substeps, stats.substeps as u64);
    }
    totals.ships.fetch_add(next_id, Ordering::Relaxed);
}

fn storm(seeds: std::ops::Range<u64>, ticks: u64) {
    let (totals, next) = (Totals::default(), AtomicU64::new(seeds.start));
    let began = std::time::Instant::now();
    let verbose = std::env::var("HEARTHCRAG_VERBOSE").is_ok();
    std::thread::scope(|scope| {
        for _ in 0..8 {
            scope.spawn(|| {
                loop {
                    let seed = next.fetch_add(1, Ordering::Relaxed);
                    if seed >= seeds.end {
                        break;
                    }
                    let began = std::time::Instant::now();
                    if verbose {
                        println!("seed {seed}");
                    }
                    run(seed, ticks, &totals);
                    let took = began.elapsed().as_secs_f64();
                    if took > 2.0 {
                        println!("seed {seed} took {took:.1} s");
                    }
                }
            });
        }
    });
    let of = |v: &AtomicU64| v.load(Ordering::Relaxed);
    println!(
        "{} ticks, {} ships, {} blocks crushed, {} splits, {} ticks with a speed limit, {} capped, {} stuck, \
         {} yielded, {} coarse, most work {}, {} substeps, books within {:.1e}, gain {:.1e}, overlap {:.3}, {:.0} s",
        of(&totals.ticks),
        of(&totals.ships),
        of(&totals.broken),
        of(&totals.splits),
        of(&totals.limited),
        of(&totals.capped),
        of(&totals.stuck),
        of(&totals.yielded),
        of(&totals.coarse),
        of(&totals.work),
        of(&totals.substeps),
        of(&totals.books) as f64 * 1e-9,
        of(&totals.gain) as f64 * 1e-9,
        of(&totals.overlap) as f64 * 1e-3,
        began.elapsed().as_secs_f64()
    );
}

#[test]
fn random_worlds_keep_every_promise() {
    storm(0..64, 60);
    // Worlds in which friction that did not settle once added energy.
    storm(16075..16076, 10);
    storm(18408..18409, 25);
    // Contacts that took eight times the budget to solve in one tick.
    storm(10789..10790, 190);
}

/// `HEARTHCRAG_SEEDS=from..to` picks the worlds.
#[test]
#[ignore = "soak: run with just sim-soak"]
fn soak_random_worlds_keep_every_promise() {
    let seeds = std::env::var("HEARTHCRAG_SEEDS").unwrap_or("1000..1200".into());
    let (from, to) = seeds.split_once("..").expect("from..to");
    storm(from.parse().unwrap()..to.parse().unwrap(), 200);
}

/// Long hollow ships close to where the known ground ends, rammed from behind among scattered blocks, so
/// that they stop within a tick while others go on and break. Debug builds check in every tick that nothing
/// touched a ship after it stopped. Returns how many stopped.
fn border(seed: u64) -> u32 {
    const END: i32 = 192;
    let mut dice = Dice(seed ^ 0xb0de);
    let env = Env {
        gravity: dice.pick(&[0.0, 9.81]),
        air_density: dice.pick(&[0.0, 1.2]),
        friction: dice.pick(&[0.0, 0.5]),
        crushing: !dice.one_in(4),
    };
    let sections = (-12..END / 16).flat_map(|x| (-12..12).map(move |z| [x, 0, z]));
    let sent: Vec<_> = sections
        .map(|at| (at, Some(Cells::All(Ground::Empty))))
        .collect();
    let mut rocks: Vec<_> = (0..dice.below(80))
        .map(|_| {
            let [x, y, z] = [40, 15, 36].map(|n| dice.below(n) as i32);
            ([x + 28, y, z], dice.pick(&[Ground::Soft, Ground::Hard]))
        })
        .collect();
    rocks.sort_unstable_by_key(|r| r.0);
    rocks.dedup_by_key(|r| r.0);
    let mut fleet = Vec::new();
    let mut add = |blocks: &[Block], kg: u32, pos: DVec3, vel: DVec3, spin: DVec3| {
        let mut m = materials();
        let own = std::sync::Arc::get_mut(&mut m).unwrap();
        own.kg[1] = kg;
        (own.strength[2], own.kg[2]) = (1.0, kg);
        let hull = Hull::build(blocks, m).unwrap();
        fleet.push((pos, vel, spin, hull));
    };
    let tail = 24.0 + dice.unit() * 3.0;
    for n in 0..1 + dice.below(2) {
        let beside = n as f64 * 20.0;
        let side = dice.pick(&[17, 17, 3, 5, 9, 14]);
        let long = END - 8 - 24 - dice.below(8) as i32;
        let mut pipe = solid_box([long, side, side]);
        pipe.retain(|b| b.at[1..].iter().any(|&v| v == 0 || v == side - 1));
        let main = dice.pick(&[1, 6]);
        for b in &mut pipe {
            b.material = if dice.one_in(50) { 2 } else { main };
        }
        let at = DVec3::new(tail, dice.unit(), beside + dice.unit());
        // A ship that starts in the ground would only wait. Inside the pipe there is room.
        rocks.retain(|(rock, _)| {
            let clear = |a: usize| {
                let v = rock[a] as f64 - at[a];
                (1.5..side as f64 - 2.5).contains(&v)
            };
            let beyond = |a: usize| {
                let v = rock[a] as f64 - at[a];
                !(-1.5..side as f64 + 0.5).contains(&v)
            };
            clear(1) && clear(2) || beyond(1) || beyond(2)
        });
        add(&pipe, 800, at, dice.vector(3.0), DVec3::ZERO);
    }
    for n in 0..1 + dice.below(4) {
        let beside = (n % 2) as f64 * 20.0;
        // Thick ones have a core that shows only once a block over it is gone.
        let thick = dice.one_in(2);
        let size = if thick {
            [17; 3]
        } else {
            [4 + dice.below(14), 2 + dice.below(12), 2 + dice.below(12)]
        };
        let mut ram = solid_box(size.map(|v| v as i32));
        let main = dice.pick(&[1, 6]);
        for b in &mut ram {
            b.material = if dice.one_in(if thick { 3 } else { 20 }) {
                2
            } else {
                main
            };
        }
        let far = size[0] as f64 + dice.pick(&[0.0, 0.0, 6.0, 20.0]);
        let at = DVec3::new(tail - far, dice.unit() * 3.0, beside + dice.unit() * 3.0);
        let vel = DVec3::X * (500.0 + 200.0 * dice.unit()) + dice.vector(5.0);
        add(&ram, 100_000, at, vel, dice.vector(0.5));
    }
    let mut worlds = [1, 2].map(|threads| {
        let mut world = World::new(Terrain::unknown(0..1, 1e6).unwrap(), env, threads);
        world.send_ground(&sent).unwrap();
        world.edit_terrain(&rocks).unwrap();
        let mut order: Vec<_> = fleet.iter().zip(1..).collect();
        if threads == 2 {
            order.reverse();
        }
        for ((pos, vel, spin, hull), id) in order {
            let mut b = Body::new(hull.clone(), *pos, DQuat::IDENTITY);
            (b.vel, b.spin) = (*vel, *spin);
            world.insert(id, Box::new(b)).unwrap();
        }
        world
    });
    let mut stopped = 0;
    for tick in 0..4 {
        let before: Vec<_> = worlds[0]
            .bodies()
            .map(|(h, b)| (h, b.waits(), b.vel, b.spin, b.pos, b.aabb()[1].x))
            .collect();
        worlds.iter_mut().for_each(|w| w.step().unwrap());
        let world = &worlds[0];
        assert_eq!(world.state_hash(), worlds[1].state_hash(), "{seed} {tick}");
        for (h, waited, vel, spin, pos, bow) in before {
            let Some(b) = world.get(h) else { continue };
            let known = b.aabb()[1].x < END as f64;
            assert!(known, "{seed} {tick}: in unknown ground");
            if b.waits().is_some() {
                assert_eq!((b.vel, b.spin, b.pos), (vel, spin, pos), "{seed} {tick}");
            } else if waited.is_none() && vel.x < 10.0 {
                // Thrown so fast in this tick that it would be past the end by now.
                stopped += (b.vel.x * TICK * 0.7 > END as f64 - bow) as u32;
            }
        }
    }
    stopped
}

#[test]
fn nothing_touches_ships_that_stop_at_the_border() {
    let next = AtomicU64::new(0);
    let stopped = AtomicU64::new(0);
    std::thread::scope(|scope| {
        for _ in 0..8 {
            scope.spawn(|| {
                loop {
                    let seed = next.fetch_add(1, Ordering::Relaxed);
                    if seed >= 300 {
                        break;
                    }
                    stopped.fetch_add(border(seed) as u64, Ordering::Relaxed);
                }
            });
        }
    });
    let stopped = stopped.into_inner();
    println!("{stopped} stopped");
    assert!(stopped > 80, "{stopped}");
}

/// A ship that is stuck in the ground, often by a hair, while the host changes things around it. Its twin has
/// to look afresh in every tick, and nothing tells the two apart. Returns for how many ticks they were stuck.
fn stuck(seed: u64) -> u32 {
    let mut dice = Dice(seed ^ 0x57c4);
    let env = Env {
        air_density: 0.0,
        crushing: dice.one_in(2),
        ..Env::default()
    };
    let sent: Vec<_> = (-12..12)
        .flat_map(|x| (-12..12).map(move |z| [x, 0, z]))
        .map(|at| (at, Some(Cells::All(Ground::Empty))))
        .collect();
    let cells = |dice: &mut Dice| -> Vec<_> {
        let n = 1 + dice.below(3);
        let cell = |dice: &mut Dice| [0; 3].map(|_| 6 + dice.below(5) as i32);
        (0..n).map(|_| (cell(dice), Ground::Hard)).collect()
    };
    let rocks = cells(&mut dice);
    let size = [0; 3].map(|_| 1 + dice.below(4) as i32);
    let hull = Hull::build(&solid_box(size), palette()).unwrap();
    // On top of the first rock, sunk in by what is just allowed.
    let mut corner = DVec3::from_array(rocks[0].0.map(f64::from));
    corner.y += dice.pick(&[0.9, 0.9, 0.5]);
    let rot = if dice.one_in(3) {
        dice.turn()
    } else {
        DQuat::IDENTITY
    };
    let mut worlds = [0; 2].map(|_| {
        let mut world = World::new(Terrain::unknown(0..2, 1e6).unwrap(), env, 1);
        world.send_ground(&sent).unwrap();
        let above: Vec<_> = sent
            .iter()
            .map(|(at, c)| ([at[0], 1, at[2]], c.clone()))
            .collect();
        world.send_ground(&above).unwrap();
        world.edit_terrain(&rocks).unwrap();
        world
    });
    let handles = worlds.each_mut().map(|w| {
        let body = Body::new(hull.clone(), corner, rot);
        w.insert(1, Box::new(body)).unwrap()
    });
    for tick in 0..12 {
        let action = dice.below(8);
        let state = dice.clone();
        for (world, h) in worlds.iter_mut().zip(handles) {
            dice = state.clone();
            let mut ship = world.get_mut(h).unwrap();
            match action {
                0 | 1 => ship.vel = dice.vector(700.0),
                2 => ship.pos.y += dice.pick(&[0.01, -0.01, 1e-15]),
                3 => {
                    world.edit_terrain(&cells(&mut dice)).unwrap();
                }
                4 => {
                    let at = [0; 3].map(|_| dice.below(3) as i32);
                    let material = dice.pick(&[0, 1]);
                    let _ = world.edit(h, &[Block { at, material }]);
                }
                5 => {
                    let load = Load {
                        key: 1,
                        at: DVec3::splat(0.5),
                        on: [0; 3],
                        kg: 5e3,
                        own: [0.0; 6],
                    };
                    ship.set_load(load);
                }
                _ => {}
            }
        }
        for ground in [Ground::Hard, Ground::Empty] {
            worlds[1].edit_terrain(&[([3, 14, 3], ground)]).unwrap();
        }
        let same = |worlds: &[World; 2], when: &str| {
            let [a, b] = worlds.each_ref().map(World::state_hash);
            assert_eq!(a, b, "seed {seed} tick {tick} {when}, action {action}");
        };
        same(&worlds, "before");
        worlds.iter_mut().for_each(|w| w.step().unwrap());
        same(&worlds, "after");
        let waits = |b: &Body| matches!(b.waits(), Some(Waits::Inside(_)));
        if !worlds[0].get(handles[0]).is_some_and(waits) {
            return tick;
        }
    }
    12
}

#[test]
fn a_stuck_ship_remembers_only_what_it_would_find() {
    let ticks: u32 = (0..400).map(stuck).sum();
    println!("{ticks} ticks");
    assert!(ticks > 1000, "{ticks}");
}
