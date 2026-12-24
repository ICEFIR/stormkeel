use std::collections::BTreeMap;

use glam::DQuat;

use super::*;

#[path = "homing_tests.rs"]
mod homing_tests;

use crate::WorldSim;
use crate::politics::SplitMix64;

const LIGHT: u8 = 1;
const STEEL: u8 = 2;
/// In no table.
const BEDROCK: u8 = 200;
const FULL: u8 = PlateThickness::Full as u8;
const GUN: u8 = 1;
const AP: u8 = 1;
const GROUND: u32 = 0;
const SHIP: u32 = 7;

/// Blocks that move together. Theirs are the coordinates around `middle`; the ground does not move.
#[derive(Clone)]
struct Space {
    id: u32,
    middle: DVec3,
    rot: DQuat,
    vel: Vec3,
    spin: Vec3,
    blocks: BTreeMap<[i32; 3], u8>,
}

impl Space {
    fn new(id: u32) -> Self {
        Self { id, middle: DVec3::ZERO, rot: DQuat::IDENTITY, vel: Vec3::ZERO, spin: Vec3::ZERO, blocks: BTreeMap::new() }
    }

    fn pose(&self, share: f64) -> (DVec3, DQuat) {
        let dt = share * f64::from(TICK_SECONDS);
        (self.middle + self.vel.as_dvec3() * dt, DQuat::from_scaled_axis(self.spin.as_dvec3() * dt) * self.rot)
    }

    fn cell(&self, at: DVec3, share: f64) -> ([i32; 3], DVec3) {
        let (middle, rot) = self.pose(share);
        let local = rot.inverse() * (at - middle);
        (local.floor().to_array().map(|v| v as i32), local)
    }
}

/// A shield as a ball in the world, with so much strength left.
struct Ball {
    id: u32,
    middle: Vec3,
    radius: f32,
    strength: f32,
}

#[derive(Default)]
struct Door {
    balls: Vec<Ball>,
    facts: Vec<RawEvent>,
    /// Which shield was told that a round comes, and where it is then.
    came: Vec<(u32, Vec3)>,
}

impl Shields for Door {
    fn entry(&mut self, id: u32, from: Vec3, to: Vec3) -> Option<ShieldEntry> {
        let ball = self.balls.iter().find(|b| b.id == id && b.strength > 0.0)?;
        let steps = 10_000;
        let inside = |i: usize| from.lerp(to, i as f32 / steps as f32).length() < ball.radius;
        let first = (0..=steps).find(|&i| inside(i)).filter(|i| *i > 0)?;
        let share = first as f32 / steps as f32;
        Some(ShieldEntry { id, share, point: from.lerp(to, share), angle_deg: 0.0, sheet: 0 })
    }

    fn comes(&mut self, number: u32, at: Vec3, _: Vec3, _: f32) {
        self.came.push((number, at));
    }

    fn take(&mut self, entry: &ShieldEntry, _: DamageKind, damage: f32, _: u32) -> bool {
        let Some(ball) = self.balls.iter_mut().find(|b| b.id == entry.id && b.strength > 0.0) else { return false };
        ball.strength -= damage;
        true
    }

    fn facts(&mut self) -> &mut Vec<RawEvent> {
        &mut self.facts
    }
}

struct Host {
    config: BalanceConfig,
    bank: FlightBank,
    batch: FlightBatch,
    door: Door,
    spaces: Vec<Space>,
    /// Bodies stand still, each half a block around its place.
    bodies: Vec<(u32, DVec3)>,
    /// What missiles aim at: number, place at the beginning of the tick, speed.
    targets: Vec<(u32, DVec3, Vec3)>,
    /// Blocks of the gun, by space.
    own: Vec<(u32, [i32; 3])>,
    events: Vec<RawEvent>,
    launches: Vec<RawCommand>,
    /// Most finds for one round, and commands about rounds for all in a tick.
    each: usize,
    all: usize,
    /// Room for ways.
    room: usize,
    log: Vec<RawEvent>,
}

/// A told way: the round, where it is, where it goes, and whether it is still in its gun.
fn ways(events: &[RawEvent]) -> Vec<(SlotHandle, DVec3, Vec3, bool)> {
    let pairs = events.iter().filter(|e| matches!(e.opcode, EVT_FLIGHT | EVT_FLIGHT_WAY)).collect::<Vec<_>>();
    let way = |p: &[&RawEvent]| {
        let (at, way) = (p[0], p[1]);
        assert_eq!((at.opcode, way.opcode, at.tag_or_bloc), (EVT_FLIGHT, EVT_FLIGHT_WAY, way.tag_or_bloc));
        let f = f32::from_bits;
        let offset = Vec3::new(f(way.primary_u64 as u32), f((way.primary_u64 >> 32) as u32), f(way.a));
        (SlotHandle::unpack(at.primary_u64), place([at.a, at.b, at.c], offset), Vec3::new(f(way.b), f(way.c), f(way.d)), at.d >> 16 & 1 == 1)
    };
    pairs.chunks(2).map(way).collect()
}

impl Host {
    fn new() -> Self {
        Self {
            config: BalanceConfig::embedded_default().unwrap(),
            bank: FlightBank::default(),
            batch: FlightBatch::default(),
            door: Door::default(),
            spaces: vec![Space::new(GROUND)],
            bodies: vec![],
            targets: vec![],
            own: vec![],
            events: vec![],
            launches: vec![],
            each: 64,
            all: 4000,
            room: usize::MAX,
            log: vec![],
        }
    }

    fn put(&mut self, space: u32, from: [i32; 3], to: [i32; 3], material: u8) {
        let s = self.spaces.iter_mut().find(|s| s.id == space).unwrap();
        for x in from[0]..=to[0] {
            for y in from[1]..=to[1] {
                (from[2]..=to[2]).for_each(|z| _ = s.blocks.insert([x, y, z], material));
            }
        }
    }

    /// Everything on a way, found in small steps.
    fn finds(&self, from: DVec3, way: Vec3, inside_gun: bool) -> Vec<(f32, RawCommand)> {
        let mut out = vec![];
        let steps = (f64::from(way.length()) * 400.0).ceil().max(1.0) as usize;
        for space in &self.spaces {
            let mut last = space.cell(from, 0.0);
            for i in 1..=steps {
                let share = i as f64 / steps as f64;
                let now = space.cell(from + way.as_dvec3() * share, share);
                if now.0 != last.0 && let Some(&material) = space.blocks.get(&now.0) {
                    let own = self.own.contains(&(space.id, now.0));
                    if !own || inside_gun {
                        // The side it came in by.
                        let step = now.1 - last.1;
                        let axis = (0..3).filter(|&a| now.0[a] != last.0[a]).max_by(|&a, &b| step[a].abs().total_cmp(&step[b].abs())).unwrap();
                        let mut side = DVec3::ZERO;
                        side[axis] = -step[axis].signum();
                        let normal = (space.pose(share).1 * side).as_vec3();
                        out.push((share as f32, RawCommand::found_block(space.id, now.0, material, FULL, own, normal, share as f32)));
                    }
                }
                last = now;
            }
        }
        for &(id, at) in &self.bodies {
            let near = |i: &usize| (from + way.as_dvec3() * (*i as f64 / steps as f64)).distance(at) < 0.5;
            if !near(&0) && let Some(i) = (1..=steps).find(near) {
                let share = i as f32 / steps as f32;
                out.push((share, RawCommand::found_body(id, share)));
            }
        }
        out.sort_by(|a, b| a.0.total_cmp(&b.0));
        out
    }

    /// One tick as the game does it. Gives the facts.
    fn tick(&mut self) -> Vec<RawEvent> {
        let mut commands = vec![];
        for s in self.spaces.iter().filter(|s| s.id != GROUND) {
            let block = s.middle.floor();
            commands.push(RawCommand::ship_middle(s.id, block.to_array().map(|v| v as i32), (s.middle - block).as_vec3()));
            commands.push(RawCommand::ship_motion(s.id, s.vel, s.spin));
        }
        for (id, at, vel) in &mut self.targets {
            let block = at.floor();
            commands.push(RawCommand::target(*id, block.to_array().map(|v| v as i32), (*at - block).as_vec3()));
            commands.push(RawCommand::target_motion(*id, *vel));
            *at += vel.as_dvec3() * f64::from(TICK_SECONDS);
        }
        let mut left = self.all;
        for (round, from, way, inside_gun) in ways(&self.events) {
            if left == 0 {
                break;
            }
            let mut finds = self.finds(from, way, inside_gun);
            let mut seen_to = 1.0;
            let most = self.each.min(left - 1);
            if finds.len() > most {
                finds.truncate(most);
                seen_to = finds.last().map_or(0.0, |f| f.0);
            }
            left -= finds.len() + 1;
            commands.push(RawCommand::look(round, seen_to, false));
            // The order must not matter.
            commands.extend(finds.iter().rev().map(|f| f.1));
            for ball in &self.door.balls {
                let from = (from - ball.middle.as_dvec3()).as_vec3();
                commands.push(RawCommand::found_shield(ball.id, from, from + way));
            }
        }
        commands.append(&mut self.launches);
        self.send(&commands);
        self.events.clear();
        self.bank.step(&self.config, &mut self.batch, self.room, &mut self.events);
        for s in &mut self.spaces {
            (s.middle, s.rot) = s.pose(1.0);
        }
        let facts = std::mem::take(&mut self.door.facts);
        for broken in facts.iter().filter(|f| f.opcode == EVT_BLOCK_BROKEN) {
            let s = self.spaces.iter_mut().find(|s| s.id == broken.tag_or_bloc).unwrap();
            let block = [broken.a, broken.b, broken.c].map(|v| v as i32);
            assert!(s.blocks.remove(&block).is_some(), "{block:?} was broken twice");
        }
        self.log.extend_from_slice(&facts);
        facts
    }

    fn send(&mut self, commands: &[RawCommand]) {
        self.batch.begin();
        for cmd in commands {
            assert!(self.bank.command(cmd, &self.config, &mut self.batch, &mut self.door));
        }
        self.bank.finish(&self.config, &mut self.batch, &mut self.door);
        assert!(self.door.facts.len() <= commands.len(), "more facts than commands");
        assert_eq!(self.batch.refused_numbers, 0);
    }

    fn launch(&mut self, space: u32, at: DVec3, bore: Vec3) {
        let block = at.floor();
        self.launches.push(RawCommand::launch(5, space, block.to_array().map(|v| v as i32), GUN, AP, 1));
        self.launches.push(RawCommand::launch_from((at - block).as_vec3(), bore));
    }

    /// Until nothing flies any more.
    fn run(&mut self) -> &[RawEvent] {
        for _ in 0..3000 {
            self.tick();
            if self.bank.count() == 0 && self.launches.is_empty() {
                return &self.log;
            }
        }
        panic!("something still flies");
    }

    fn only(&self) -> &Flight {
        &self.bank.slots.iter().find(|s| s.flies).unwrap().flight
    }
}

/// For the tests of the whole world: a shell and a missile.
pub(crate) fn one_of_each_in_the_air(w: &mut WorldSim) {
    let mut door = Door::default();
    let config = BalanceConfig::embedded_default().unwrap();
    let mut batch = FlightBatch::default();
    let all = [RawCommand::launch(1, GROUND, [3, 70, -4], GUN, AP, 9), RawCommand::launch_from(Vec3::splat(0.5), Vec3::ONE)];
    let missile = [
        RawCommand::target(6, [90, 80, 7], Vec3::ZERO), RawCommand::target_motion(6, Vec3::ONE),
        RawCommand::launch_missile(2, GROUND, [3, 90, -4], 1, 30, 9), RawCommand::launch_at(6, Vec3::splat(0.5), Vec3::ONE),
    ];
    all.iter().chain(&missile).for_each(|cmd| _ = w.flights.command(cmd, &config, &mut batch, &mut door));
    assert_eq!((w.flights.count(), w.flights.missiles()), (2, 1));
}

/// Looks for everything that has been told a way, and finds nothing.
pub(crate) fn all_looks(w: &WorldSim) -> Vec<RawCommand> {
    let told = w.flights.slots.iter().enumerate().filter(|(_, s)| s.flies && s.flight.told);
    told.map(|(i, s)| RawCommand::look(SlotHandle { index: i as u32, generation: s.generation }, 1.0, false)).collect()
}

fn broken(facts: &[RawEvent]) -> Vec<(u32, [i32; 3])> {
    facts.iter().filter(|f| f.opcode == EVT_BLOCK_BROKEN).map(|f| (f.tag_or_bloc, [f.a, f.b, f.c].map(|v| v as i32))).collect()
}

fn ends(facts: &[RawEvent]) -> Vec<u32> {
    facts.iter().filter(|f| f.opcode == EVT_FLIGHT_OVER).map(|f| f.primary_u64 as u32).collect()
}

fn speed_in(f: &RawEvent) -> Vec3 {
    Vec3::from_array([f.b, f.c, f.d].map(f32::from_bits))
}

/// It falls as it should, also at the far end of the world, and its speed is that of the table.
#[test]
fn a_shell_flies_and_falls() {
    for corner in [0.0, 29_999_000.0] {
        let mut h = Host::new();
        let from = DVec3::new(corner + 0.5, 100.25, -corner - 0.5);
        let bore = Vec3::new(0.6, 0.8, 0.0);
        h.launch(GROUND, from, bore);
        let facts = h.tick();
        assert_eq!(facts.len(), 1);
        let (push, start) = (f32::from_bits(facts[0].a), speed_in(&facts[0]));
        assert!((start - bore * 136.6).length() < 0.2 && push > 100.0, "{start} {push}");
        for _ in 0..80 {
            assert_eq!(h.tick(), []);
        }
        let t = 80.0 * f64::from(TICK_SECONDS);
        let should = from + start.as_dvec3() * t - DVec3::Y * (0.5 * f64::from(GRAVITY) * t * t);
        assert!(h.only().pos().distance(should) < 1e-3, "{} {should}", h.only().pos());
        assert!((h.only().vel - (start - Vec3::Y * GRAVITY * t as f32)).length() < 1e-3);
    }
}

/// Each gun fires as fast as the table says, whatever its caliber and barrel. The great gun pushes harder and goes deeper.
#[test]
fn every_gun_has_a_speed_of_its_own() {
    let mut seen = std::collections::BTreeMap::new();
    for gun in Host::new().config.munitions.gun.clone() {
        let mut h = Host::new();
        h.put(GROUND, [30, -3, -3], [90, 3, 3], LIGHT);
        h.launches.push(RawCommand::launch(5, GROUND, [0, 0, 0], gun.id, AP, 1));
        h.launches.push(RawCommand::launch_from(Vec3::splat(0.5), Vec3::X));
        let start = h.tick()[0];
        assert!((speed_in(&start) - Vec3::X * gun.muzzle_speed).length() < 1e-3, "{}", gun.key);
        let facts = h.run().to_vec();
        assert_eq!(ends(&facts), [OVER_STOPPED], "{}", gun.key);
        seen.insert(gun.id, (f32::from_bits(start.a), broken(&facts).len()));
    }
    println!("push in newton seconds, and light hull it goes through: {seen:?}");
    let (small, great) = (seen[&1], seen[&2]);
    assert!(great.0 > 10.0 * small.0 && great.1 > 3 * small.1, "{seen:?}");
}

/// The factor of the table counts, and three shots of the great gun push a great ship so that one feels it: from half a
/// block to two within ten seconds.
#[test]
fn the_blow_of_a_gun_is_felt() {
    let push = |recoil: Option<f32>| {
        let mut h = Host::new();
        let rules = &mut h.config.munitions.flight;
        rules.recoil = recoil.unwrap_or(rules.recoil);
        h.launches.push(RawCommand::launch(5, GROUND, [0, 0, 0], 2, AP, 1));
        h.launches.push(RawCommand::launch_from(Vec3::splat(0.5), Vec3::X));
        f32::from_bits(h.tick()[0].a)
    };
    assert_eq!((push(Some(0.0)), push(Some(20.0))), (0.0, 20.0 * push(Some(1.0))));
    let moved = 3.0 * push(None) / 148.0e6 * 10.0;
    assert!((0.5..2.0).contains(&moved), "{moved}");
}

/// Two walls of light hull break, the third stops it; steel and what is in no table stop it at once.
#[test]
fn armour_stops_it_or_breaks() {
    for (material, breaks) in [(LIGHT, 2), (STEEL, 0), (BEDROCK, 0)] {
        let mut h = Host::new();
        h.put(GROUND, [10, -3, -3], [10, 3, 3], material);
        h.put(GROUND, [14, -3, -3], [18, 3, 3], material);
        h.launch(GROUND, DVec3::new(0.5, 0.5, 0.5), Vec3::X);
        let facts = h.run().to_vec();
        let should = [10, 14].map(|x| (GROUND, [x, 0, 0]));
        assert_eq!(broken(&facts), should[..breaks]);
        assert_eq!(ends(&facts), [OVER_STOPPED]);
    }
}

/// A flat hit bounces off, loses speed and flies on the other way in the next tick, not through the wall.
#[test]
fn a_flat_hit_bounces() {
    let mut h = Host::new();
    h.put(GROUND, [0, -1, -2], [60, -1, 2], STEEL);
    let bore = Vec3::new(1.0, -0.2, 0.0).normalize();
    h.launch(GROUND, DVec3::new(0.5, 1.5, 0.5), bore);
    let mut before = Vec3::ZERO;
    for _ in 0..4 {
        let facts = h.tick();
        if let Some(b) = facts.iter().find(|f| f.opcode == EVT_FLIGHT_BOUNCED) {
            let after = Vec3::from_array([b.a, b.b, b.c].map(f32::from_bits));
            assert!(after.y > 0.0 && after.x > 0.0);
            assert!((after.length() - before.length() * h.config.munitions.flight.bounce_keeps).abs() < 1.0);
            let height = h.only().y;
            assert!((0.0..0.1).contains(&height), "{height}");
            h.tick();
            assert!(h.only().y > height);
            assert!(broken(&h.log).is_empty());
            return;
        }
        before = h.only().vel;
    }
    panic!("it did not bounce");
}

/// Whatever comes first in time is met first: a shield before a wall takes it, a wall behind it stands. Through a wall it
/// still meets the shield behind. A broken shield lets the next one through, also within the same tick.
#[test]
fn shields_and_walls_in_their_order() {
    let ball = |strength| Ball { id: 3, middle: Vec3::new(20.0, 0.5, 0.5), radius: 5.0, strength };
    let shoot = |wall: i32, strength: f32, rounds: usize| {
        let mut h = Host::new();
        h.put(GROUND, [wall, -3, -3], [wall, 3, 3], LIGHT);
        h.door.balls.push(ball(strength));
        (0..rounds).for_each(|_| h.launch(GROUND, DVec3::new(0.5, 0.5, 0.5), Vec3::X));
        h.put(GROUND, [40, -9, -9], [40, 9, 9], BEDROCK);
        let facts = h.run().to_vec();
        (broken(&facts).len(), ends(&facts))
    };
    assert_eq!(shoot(18, 1e6, 1), (0, vec![OVER_SHIELD]));
    assert_eq!(shoot(12, 1e6, 1), (1, vec![OVER_SHIELD]));
    assert_eq!(shoot(18, 1.0, 2), (1, vec![OVER_SHIELD, OVER_STOPPED]));
    assert_eq!(shoot(18, 0.0, 1), (1, vec![OVER_STOPPED]));
}

/// A shield makes room for nobody who does not arrive.
#[test]
fn a_round_that_is_stopped_comes_to_no_shield_behind() {
    for (strength, arrives) in [(1e6, false), (0.0, true)] {
        let mut h = Host::new();
        h.door.balls.push(Ball { id: 3, middle: Vec3::new(20.0, 0.5, 0.5), radius: 5.0, strength });
        h.door.balls.push(Ball { id: 4, middle: Vec3::new(40.0, 9.0, 0.5), radius: 5.0, strength: 1e6 });
        h.put(GROUND, [60, -9, -9], [60, 9, 9], BEDROCK);
        h.launch(GROUND, DVec3::new(0.5, 0.5, 0.5), Vec3::X);
        h.run();
        let beyond = h.door.came.iter().filter(|(id, at)| *id == 4 && at.x + 40.0 > 15.0).count();
        assert_eq!(beyond > 0, arrives, "{:?}", h.door.came);
    }
}

/// What bounces flies another way, so no shield on the old one is told of it.
#[test]
fn a_round_that_bounces_comes_to_no_shield_on_its_old_way() {
    let mut h = Host::new();
    h.door.balls.push(Ball { id: 4, middle: Vec3::new(20.0, 9.0, 9.0), radius: 5.0, strength: 1e6 });
    h.put(GROUND, [0, -1, -2], [60, -1, 2], STEEL);
    h.launch(GROUND, DVec3::new(0.5, 4.5, 0.5), Vec3::new(1.0, -0.1, 0.0).normalize());
    for _ in 0..40 {
        let before = h.door.came.len();
        let bounced = h.tick().iter().any(|f| f.opcode == EVT_FLIGHT_BOUNCED);
        if bounced {
            assert!(before > 0, "it is told while the round flies straight on");
            assert_eq!(h.door.came.len(), before);
            return;
        }
    }
    panic!("it did not bounce");
}

/// The second round of the same tick flies through the hole of the first, and is as strong behind it as the first was before.
#[test]
fn two_rounds_and_one_block() {
    let mut h = Host::new();
    h.put(GROUND, [10, -1, -1], [10, 1, 1], LIGHT);
    h.put(GROUND, [14, -1, -1], [30, 1, 1], LIGHT);
    (0..2).for_each(|_| h.launch(GROUND, DVec3::new(0.5, 0.5, 0.5), Vec3::X));
    let facts = h.run().to_vec();
    assert_eq!(broken(&facts).len(), 4);
}

/// Somebody who stands in the way is hit once, and before the wall behind them.
#[test]
fn a_body_is_hit_once() {
    let mut h = Host::new();
    h.bodies = vec![(77, DVec3::new(9.0, 0.5, 0.5)), (78, DVec3::new(15.0, 0.5, 0.5)), (79, DVec3::new(9.0, 5.0, 0.5))];
    h.put(GROUND, [12, -1, -1], [12, 1, 1], STEEL);
    h.launch(GROUND, DVec3::new(0.5, 0.5, 0.5), Vec3::X);
    let facts = h.run().to_vec();
    let hit: Vec<_> = facts.iter().filter(|f| f.opcode == EVT_BODY_HIT).map(|f| (f.tag_or_bloc, f32::from_bits(f.a))).collect();
    assert_eq!(hit, [(77, 60.0)]);
}

/// Its own gun does not count until it has left it. Then it does.
#[test]
fn a_round_leaves_its_own_gun() {
    let mut h = Host::new();
    // A barrel as long as three ticks, and all of it is gun.
    h.put(GROUND, [-1, 0, 0], [20, 0, 0], STEEL);
    h.own = (-1..=20).map(|x| (GROUND, [x, 0, 0])).collect();
    h.launch(GROUND, DVec3::new(0.5, 0.5, 0.5), Vec3::X);
    (0..6).for_each(|_| assert!(ends(&h.tick()).is_empty()));
    assert!(h.only().left_gun);
    // Straight up, and it comes down on it again.
    let mut h = Host::new();
    h.put(GROUND, [-9, 0, -9], [9, 0, 9], STEEL);
    h.own = h.spaces[0].blocks.keys().map(|c| (GROUND, *c)).collect();
    h.launch(GROUND, DVec3::new(0.5, 0.5, 0.5), Vec3::Y);
    h.tick();
    h.own.clear(); // the host sends them as any other block now
    assert_eq!(ends(h.run()), [OVER_STOPPED]);
}

/// A hull as long as a street hangs down and turns so fast that its end moves four blocks in a tick. It is hit exactly where
/// it is at that moment. And one that stands aside is only hit because it swings into the way.
#[test]
fn a_fast_shell_meets_a_turning_ship() {
    for turns in [false, true] {
        let mut h = Host::new();
        let mut ship = Space::new(SHIP);
        ship.middle = DVec3::new(50.0, 80.0, 0.0);
        ship.spin = if turns { Vec3::new(0.0, 0.0, 2.0) } else { Vec3::ZERO };
        h.spaces.push(ship);
        h.put(SHIP, [-1, -40, -2], [0, -1, 1], LIGHT);
        // Through its lower end.
        h.launch(GROUND, DVec3::new(30.0, 41.5, 0.5), Vec3::X);
        let mut hits = 0;
        for _ in 0..12 {
            let before = h.spaces[1].clone();
            let told = ways(&h.events);
            let facts = h.tick();
            for f in facts.iter().filter(|f| f.opcode == EVT_BLOCK_BROKEN) {
                let share = f64::from(f32::from_bits(f.d));
                let (_, from, way, _) = told[0];
                let (cell, _) = before.cell(from + way.as_dvec3() * (share + 1e-6), share);
                assert_eq!(cell, [f.a, f.b, f.c].map(|v| v as i32));
                hits += 1;
            }
        }
        // At rest it is always there. Turning, the end may have swung away before the shell comes.
        assert!(hits > 0 || turns, "{turns} {hits}");
    }
    // It comes in from outside of the way.
    let mut hits = [0; 2];
    for (i, spin) in [0.0, -1.6].into_iter().enumerate() {
        let mut h = Host::new();
        let mut ship = Space::new(SHIP);
        (ship.middle, ship.rot) = (DVec3::new(50.0, 80.0, 0.0), DQuat::from_rotation_z(0.5));
        ship.spin = Vec3::new(0.0, 0.0, spin);
        h.spaces.push(ship);
        h.put(SHIP, [-1, -40, -2], [0, -1, 1], LIGHT);
        h.launch(GROUND, DVec3::new(4.0, 41.0, 0.5), Vec3::X);
        (0..14).for_each(|_| hits[i] += broken(&h.tick()).len());
    }
    assert!(hits[0] == 0 && hits[1] > 0, "{hits:?}");
}

/// Armour that flees from a shell is hit by the difference only, and one that comes is hit harder.
#[test]
fn what_counts_is_the_speed_against_the_block() {
    let through = |speed: f32| {
        let mut h = Host::new();
        let mut ship = Space::new(SHIP);
        (ship.middle, ship.vel) = (DVec3::new(30.0, 0.0, 0.0), Vec3::X * speed);
        h.spaces.push(ship);
        for x in [0, 3, 6, 9, 12] {
            h.put(SHIP, [x, -9, -2], [x, 9, 2], LIGHT);
        }
        h.launch(GROUND, DVec3::new(0.5, 0.5, 0.5), Vec3::X);
        (0..40).for_each(|_| _ = h.tick());
        broken(&h.log).len()
    };
    let [flees, stands, comes] = [90.0, 0.0, -120.0].map(through);
    assert!(flees < stands && stands < comes, "{flees} {stands} {comes}");
    // The same walls at the end of a long arm that swings towards it, while the ship itself stays.
    let mut h = Host::new();
    let mut ship = Space::new(SHIP);
    (ship.middle, ship.spin) = (DVec3::new(30.0, 60.0, 0.0), Vec3::new(0.0, 0.0, -2.0));
    h.spaces.push(ship);
    for x in [0, 3, 6, 9, 12] {
        h.put(SHIP, [x, -75, -2], [x, -45, 2], LIGHT);
    }
    h.launch(GROUND, DVec3::new(0.5, 0.5, 0.5), Vec3::X);
    (0..12).for_each(|_| _ = h.tick());
    assert!(broken(&h.log).len() > stands, "{} {stands}", broken(&h.log).len());
}

/// Aboard a ship that flies, however fast and wherever to, a shell hits the same blocks of the ship as it does at rest. It
/// leaves from where the muzzle is once the ship has moved on, and takes its speed along, that of the turn too.
#[test]
fn a_shell_takes_the_speed_of_its_ship_along() {
    let shoot = |vel: Vec3, spin: Vec3| {
        let mut h = Host::new();
        let mut ship = Space::new(SHIP);
        (ship.middle, ship.vel, ship.spin) = (DVec3::new(1000.0, 300.0, -500.0), vel, spin);
        h.spaces.push(ship);
        h.put(SHIP, [30, -8, -8], [31, 8, 8], LIGHT);
        let muzzle = DVec3::new(5.5, 0.5, 0.5);
        h.launch(SHIP, h.spaces[1].middle + muzzle, Vec3::X);
        let start = speed_in(&h.tick()[0]);
        (0..20).for_each(|_| _ = h.tick());
        (start, broken(&h.log))
    };
    let (still, target) = shoot(Vec3::ZERO, Vec3::ZERO);
    assert_eq!(target.len(), 2);
    for vel in [Vec3::new(40.0, 0.0, 0.0), Vec3::new(-25.0, 30.0, 60.0)] {
        let (start, hit) = shoot(vel, Vec3::ZERO);
        assert!((start - still - vel).length() < 1e-3);
        assert_eq!(hit, target, "{vel}");
    }
    // A quarter turn a second: for each tick the shell sees the ship turned a little further.
    let spin = Vec3::Y * 1.5;
    let (start, _) = shoot(Vec3::ZERO, spin);
    let turned = Quat::from_scaled_axis(spin * TICK_SECONDS);
    let should = turned * still + spin.cross(turned * Vec3::new(5.5, 0.5, 0.5));
    assert!((start - should).length() < 1e-3, "{start} {should}");
}

/// With hardly any looks to give, everybody gets one in turn. What breaks in the end is the same, only later, and none is
/// lost or flies through.
#[test]
fn few_looks_are_shared_fairly() {
    let shoot = |each: usize, all: usize, room: usize| {
        let mut h = Host::new();
        (h.each, h.all, h.room) = (each, all, room);
        for row in 0..60 {
            h.put(GROUND, [10, 5 * row, 0], [11, 5 * row + 2, 2], LIGHT);
            h.put(GROUND, [20, 5 * row - 2, 0], [20, 5 * row + 2, 2], STEEL);
            h.launch(GROUND, DVec3::new(0.5, f64::from(5 * row) + 1.5, 1.5), Vec3::X);
        }
        let (mut longest, mut ticks) = (0, 0);
        while h.bank.count() > 0 || ticks == 0 {
            h.tick();
            longest = h.bank.slots.iter().filter(|s| s.flies).map(|s| s.flight.waited).max().unwrap_or(0).max(longest);
            ticks += 1;
            assert!(ticks < 2000);
        }
        let mut all = broken(&h.log);
        all.sort_unstable();
        assert_eq!(ends(&h.log), [OVER_STOPPED; 60]);
        (all, longest, ticks)
    };
    let (best, waited, fast) = shoot(64, 4000, usize::MAX);
    assert_eq!((best.len(), waited), (120, 0));
    for (each, all, room) in [(1, 4000, usize::MAX), (3, 7, usize::MAX), (64, 4000, 20)] {
        let (some, waited, ticks) = shoot(each, all, room);
        assert_eq!(some, best, "{each} {all} {room}");
        println!("{each} each, {all} in all, room {room}: waited {waited}, {ticks} ticks instead of {fast}");
        // At worst every other round is before it.
        assert!(waited <= 61, "{waited}");
    }
}

/// Rounds that never come down do not keep the others from flying: all get equally far, though only some move in each tick.
#[test]
fn whoever_waited_goes_first() {
    let mut h = Host::new();
    h.all = 7;
    (0..60).for_each(|i| h.launch(GROUND, DVec3::new(f64::from(i) + 0.5, 0.5, 0.5), Vec3::Y));
    (0..120).for_each(|_| _ = h.tick());
    let heights: Vec<f64> = h.bank.slots.iter().map(|s| s.flight.y).collect();
    let (least, most) = (heights.iter().copied().fold(f64::MAX, f64::min), heights.iter().copied().fold(0.0, f64::max));
    assert!(least > 60.0 && most - least < 14.0, "{least} to {most}");
    assert!(h.bank.slots.iter().all(|s| s.flight.waited <= 9));
}

/// Everything that cannot be is refused, and leaves nothing behind.
#[test]
fn launches_that_cannot_be() {
    let mut h = Host::new();
    let launch = |gun, shell, offset: Vec3, bore: Vec3| [RawCommand::launch(8, GROUND, [1, 2, 3], gun, shell, 0), RawCommand::launch_from(offset, bore)];
    let nan = Vec3::splat(f32::NAN);
    for pair in [launch(99, AP, Vec3::ZERO, Vec3::X), launch(GUN, 99, Vec3::ZERO, Vec3::X), launch(GUN, AP, nan, Vec3::X), launch(GUN, AP, Vec3::ZERO, nan), launch(GUN, AP, Vec3::ZERO, Vec3::ZERO)] {
        h.batch.begin();
        pair.iter().for_each(|c| _ = h.bank.command(c, &h.config, &mut h.batch, &mut h.door));
        let facts = std::mem::take(&mut h.door.facts);
        assert_eq!((facts.len(), facts[0].tag_or_bloc, facts[0].primary_u64 as u32), (1, 8, u32::MAX));
        assert_eq!((h.batch.refused_numbers, h.bank.count()), (1, 0));
    }
    // As many as there may be, and one more. Its place is free again when one has gone, under another name.
    for i in 0..=MAX_FLIGHTS {
        h.batch.begin();
        launch(GUN, AP, Vec3::ZERO, Vec3::Y).iter().for_each(|c| _ = h.bank.command(c, &h.config, &mut h.batch, &mut h.door));
        let got = std::mem::take(&mut h.door.facts)[0].primary_u64 as u32;
        assert_eq!(got, if i < MAX_FLIGHTS { i as u32 } else { u32::MAX });
    }
    h.events.clear();
    h.bank.step(&h.config, &mut h.batch, usize::MAX, &mut h.events);
    let old = ways(&h.events)[5].0;
    let gone = RawCommand::look(old, 0.5, true);
    h.send(&[gone]);
    assert_eq!(ends(&std::mem::take(&mut h.door.facts)), [OVER_LOST]);
    h.send(&launch(GUN, AP, Vec3::ZERO, Vec3::Y));
    let new = SlotHandle::unpack(std::mem::take(&mut h.door.facts)[0].primary_u64);
    assert_eq!((new.index, new.generation), (old.index, old.generation + 1));
    h.send(&[gone]);
    assert!(h.bank.get(new).is_some() && h.bank.get(old).is_none());
}

/// In a world that is stored in mid-flight and brought back everything goes on as in the old one, but for the tick in which
/// nobody has been told a way yet.
#[test]
fn a_world_is_stored_with_what_flies() {
    let header = |w: &WorldSim, n: usize| StepInputHeader { abi_version: ABI_VERSION, _pad0: 0, tick: w.tick + 1, dt_seconds: 0.05, command_count: n as u32, flags: 0, _reserved: 0 };
    let step = |w: &mut WorldSim, commands: &[RawCommand]| {
        w.step_with_commands(header(w, commands.len()), commands);
        (w.last_facts().to_vec(), w.last_events().to_vec())
    };
    let looks = |events: &[RawEvent]| ways(events).iter().map(|w| RawCommand::look(w.0, 1.0, false)).collect::<Vec<_>>();
    let mut world = WorldSim::new();
    let empty = world.state_hash();
    let mut events = step(&mut world, &[RawCommand::launch(1, GROUND, [0, 90, 0], GUN, AP, 4), RawCommand::launch_from(Vec3::splat(0.5), Vec3::ONE)]).1;
    assert_ne!(world.state_hash(), empty);
    for _ in 0..10 {
        events = step(&mut world, &looks(&events)).1;
    }
    let mut twin = WorldSim::from_snapshot(&world.to_snapshot().unwrap()).unwrap();
    assert_eq!(twin.state_hash(), world.state_hash());
    // The host of the twin knows no ways yet, so nobody looks in either.
    let (a, b) = (step(&mut world, &[]), step(&mut twin, &[]));
    assert_eq!(a.0, b.0);
    let (mut a, mut b) = (a.1, b.1);
    assert_eq!(ways(&a).len(), 1);
    for _ in 0..10 {
        assert_eq!(ways(&a), ways(&b));
        (a, b) = (step(&mut world, &looks(&a)).1, step(&mut twin, &looks(&b)).1);
        assert_eq!(world.state_hash(), twin.state_hash());
    }
}

/// The real shields of a world: one stops a round and says whose it was, at the right moment of the tick. An arrow before it
/// in the same batch comes first, and through the shield it broke the round flies on.
#[test]
fn a_real_shield_stops_a_round() {
    let step = |w: &mut WorldSim, commands: &[RawCommand]| {
        let header = StepInputHeader { abi_version: ABI_VERSION, _pad0: 0, tick: w.tick + 1, dt_seconds: 0.05, command_count: commands.len() as u32, flags: 0, _reserved: 0 };
        w.step_with_commands(header, commands);
        (w.last_facts().to_vec(), w.last_events().to_vec())
    };
    for broken_before in [false, true] {
        let mut w = WorldSim::new();
        let up = [RawCommand::shield_place(3, GROUND, false, [40, 90, 0], 0), RawCommand::shield_restore(3, 1.0, 0.0, 0.0, false), RawCommand::shield_power(3, 1.0)];
        step(&mut w, &up);
        let mut events = step(&mut w, &[RawCommand::launch(1, GROUND, [0, 90, 0], GUN, AP, 4), RawCommand::launch_from(Vec3::splat(0.5), Vec3::X)]).1;
        let middle = DVec3::new(40.5, 90.5, 0.5);
        let mut seen = vec![];
        for _ in 0..8 {
            let Some(&(round, at, way, _)) = ways(&events).first() else { break };
            let (from, to) = ((at - middle).as_vec3(), (at + way.as_dvec3() - middle).as_vec3());
            let half = from.lerp(to, 0.5);
            let mut commands = vec![];
            if broken_before {
                commands.extend([RawCommand::shot(9, 0, 1e6, 0, 1.0), RawCommand::shot_path(3, Vec3::X * -30.0, Vec3::ZERO)]);
            }
            commands.extend([RawCommand::look(round, 1.0, false), RawCommand::found_part(0.0, 0.5), RawCommand::found_shield(3, from, half)]);
            commands.extend([RawCommand::found_part(0.5, 1.0), RawCommand::found_shield(3, half, to)]);
            // The next look ends this one in the middle of the batch.
            commands.push(RawCommand::look(SlotHandle::INVALID, 1.0, false));
            let (facts, next) = step(&mut w, &commands);
            let radius = w.shields.placed[0].volume.half.x;
            for hit in facts.iter().filter(|f| f.opcode == EVT_SHIELD_HIT && f.primary_u64 >> 35 & 1 == 1) {
                let entered = (from.lerp(to, f32::from_bits(hit.d))).length();
                assert!((entered - radius).abs() < 0.05, "it is told where it came in: {entered} of {radius}");
                assert_eq!(hit.tag_or_bloc, round.index);
            }
            seen.extend(facts);
            events = next;
        }
        let ours = seen.iter().filter(|f| f.opcode == EVT_SHIELD_HIT && f.primary_u64 >> 35 & 1 == 1).count();
        assert_eq!((ours, ends(&seen), w.flights.count()), if broken_before { (0, vec![], 1) } else { (1, vec![OVER_SHIELD], 0) });
        assert_eq!(w.shields.placed[0].volume.integrity_fraction() > 0.8, !broken_before);
    }
}

/// The oval of a ship lies round her middle, not round the block that makes it. Two blocks make the same one: the ship
/// is asked for, and the first that stands takes the hit.
#[test]
fn a_round_meets_the_oval_where_it_is() {
    let step = |w: &mut WorldSim, commands: &[RawCommand]| {
        let header = StepInputHeader { abi_version: ABI_VERSION, _pad0: 0, tick: w.tick + 1, dt_seconds: 0.05, command_count: commands.len() as u32, flags: 0, _reserved: 0 };
        w.step_with_commands(header, commands);
        (w.last_facts().to_vec(), w.last_events().to_vec())
    };
    const SHIP: u32 = 5;
    let half = Vec3::new(35.133_04, 10.0, 12.0);
    // Block 3 is 30 west of her middle and block 4 is 29 east of it.
    let (west, east) = (Vec3::X * 30.0, Vec3::X * -29.0);
    for low_is_up in [true, false] {
        let mut w = WorldSim::new();
        let mut up = vec![];
        for (id, x, middle) in [(3, 0, west), (4, 59, east)] {
            up.extend([RawCommand::shield_place(id, SHIP, true, [x, 90, 0], 0), RawCommand::shield_oval(id, middle + 0.5, half), RawCommand::shield_power(id, 1.0)]);
            up.push(RawCommand::shield_restore(id, 1.0, 0.0, 1e3, id == 3 && !low_is_up));
        }
        step(&mut w, &up);
        let events = step(&mut w, &[RawCommand::launch(1, GROUND, [0, 90, 0], GUN, AP, 4), RawCommand::launch_from(Vec3::splat(0.5), Vec3::X)]).1;
        let round = ways(&events)[0].0;
        // Whatever the way of the round was, this is where the ship sees it: from 36.01 to 34.01 east of her middle.
        let commands = [RawCommand::look(round, 1.0, false), RawCommand::found_part(0.0, 1.0), RawCommand::found_shield(SHIP, Vec3::X * 36.01, Vec3::X * 34.01)];
        let facts = step(&mut w, &commands).0;
        let hit: Vec<_> = facts.iter().filter(|f| f.opcode == EVT_SHIELD_HIT).collect();
        let (id, middle) = if low_is_up { (3, west) } else { (4, east) };
        assert_eq!((hit.len(), hit[0].primary_u64 as u32), (1, id));
        assert!((f32::from_bits(hit[0].d) - (36.01 - half.x) / 2.0).abs() < 1e-4, "after {}", f32::from_bits(hit[0].d));
        let point = Vec3::from_array([hit[0].a, hit[0].b, hit[0].c].map(f32::from_bits));
        assert!((point - (middle + 0.5 + Vec3::X * half.x)).length() < 1e-3, "it is told where the block sees it: {point}");
    }
}

/// At the edge of what can be stored a round is over, whether it flies out or bounces out, and the world can still be saved.
#[test]
fn a_round_at_the_edge_leaves_a_world_that_can_be_saved() {
    let edge = *PLACE.end() as i32;
    for bounce in [false, true] {
        let mut w = WorldSim::new();
        let step = |w: &mut WorldSim, commands: &[RawCommand]| {
            let header = StepInputHeader { abi_version: ABI_VERSION, _pad0: 0, tick: w.tick + 1, dt_seconds: 0.05, command_count: commands.len() as u32, flags: 0, _reserved: 0 };
            w.step_with_commands(header, commands);
            (w.last_facts().to_vec(), w.last_events().to_vec())
        };
        // Along the edge if it bounces: the block throws it out over the edge.
        let bore = if bounce { Vec3::new(0.05, 0.0, 1.0) } else { Vec3::X };
        let events = step(&mut w, &[RawCommand::launch(1, GROUND, [edge, 90, 0], GUN, AP, 4), RawCommand::launch_from(Vec3::ZERO, bore)]).1;
        let round = ways(&events)[0].0;
        w.to_snapshot().unwrap();
        let mut commands = vec![RawCommand::look(round, 1.0, false)];
        if bounce {
            // It comes from below this face, flat, and glances off to the outside.
            w.flights.slots[0].flight.vel.x = -10.0;
            w.flights.slots[0].flight.way.x = -0.5;
            commands.push(RawCommand::found_block(GROUND, [edge - 1, 90, 0], STEEL, FULL, false, Vec3::X, 0.0));
        }
        let facts = step(&mut w, &commands).0;
        assert_eq!((ends(&facts), w.flights.count()), (vec![OVER_LOST], 0), "bounce {bounce}: {facts:?}");
        let stored = w.to_snapshot().expect("it can be saved");
        assert_eq!(WorldSim::from_snapshot(&stored).unwrap().state_hash(), w.state_hash());
        // Its place is used again, under another name.
        let again = step(&mut w, &[RawCommand::launch(2, GROUND, [0, 90, 0], GUN, AP, 4), RawCommand::launch_from(Vec3::ZERO, Vec3::X)]).0;
        let new = SlotHandle::unpack(again[0].primary_u64);
        assert_eq!((new.index, new.generation), (round.index, round.generation + 1));
    }
}

/// Nobody ever looks for this round. It stands still and is over after a minute, and the caller is told.
#[test]
fn a_round_that_nobody_looks_for_ends_too() {
    let mut h = Host::new();
    h.send(&[RawCommand::launch(8, GROUND, [1, 2, 3], GUN, AP, 0), RawCommand::launch_from(Vec3::ZERO, Vec3::X)]);
    for tick in 0..=MOST_TICKS + 1 {
        assert_eq!(h.bank.count(), 1, "tick {tick}");
        h.events.clear();
        // Without room to tell it, it stays.
        h.bank.step(&h.config, &mut h.batch, 0, &mut h.events);
        assert!(h.events.is_empty());
    }
    h.bank.step(&h.config, &mut h.batch, 9, &mut h.events);
    assert_eq!((h.bank.count(), ends(&h.events)), (0, vec![OVER_OLD]));
}

/// The table says how much is left after a bounce, and when a round has stopped.
#[test]
fn the_rules_of_flight_come_from_the_table() {
    let glance = |keeps: f32, spent: f32| {
        let mut h = Host::new();
        (h.config.munitions.flight.bounce_keeps, h.config.munitions.flight.spent_damage) = (keeps, spent);
        h.put(GROUND, [0, 60, -1], [80, 60, 1], STEEL);
        h.launch(GROUND, DVec3::new(0.5, 63.0, 0.5), Vec3::new(1.0, -0.15, 0.0));
        let facts = (0..8).flat_map(|_| h.tick()).collect::<Vec<_>>();
        let speed = facts.iter().find(|f| f.opcode == EVT_FLIGHT_BOUNCED).map(|f| speed_in(f).length());
        (speed.unwrap(), h.bank.count())
    };
    let ((half, flies), (nine, _), (_, stopped)) = (glance(0.5, 1.0), glance(0.9, 1.0), glance(0.5, 50.0));
    assert!((nine / half - 1.8).abs() < 0.02, "{half} and {nine}");
    assert_eq!((flies, stopped), (1, 0), "what is left of 60 is less than 50");
}

/// Whatever is sent, in whatever order: no panic, no more facts than commands, and a world that can be stored.
#[test]
fn nonsense_does_no_harm() {
    let mut rng = SplitMix64::new(4);
    let mut world = WorldSim::new();
    let odd = [0, 1, 7, 255, 0x3f80_0000, 0x3f00_0000, 0xbf80_0000, 0x7fc0_0000, 0x7f80_0000, 0x4f80_0000, u32::MAX, i32::MIN as u32];
    let mut flew = 0;
    for tick in 1..1500 {
        let mut commands: Vec<RawCommand> = ways(world.last_events()).iter().filter(|_| tick % 3 > 0).map(|w| RawCommand::look(w.0, 1.0, tick % 40 == 0)).collect();
        for _ in 0..rng.next_u64() % 40 {
            let mut word = || match rng.next_u64() {
                v if v % 4 == 0 => (v >> 32) as u32,
                v => odd[(v >> 8) as usize % odd.len()],
            };
            let words: [u32; 8] = std::array::from_fn(|_| word());
            let [op, tag, p0, p1, p2, p3, p4, p5] = words;
            let opcode = CMD_FLIGHT_FIRST + op % (CMD_FLIGHT_LAST - CMD_FLIGHT_FIRST + 1);
            commands.push(RawCommand { opcode, tag: tag % 9, p0, p1, p2, p3, p4, p5 });
            if op % 7 == 0 {
                commands.extend([RawCommand::target(tag % 9, [p0 as i32 % 500, 80, 0], Vec3::ZERO), RawCommand::target_motion(tag % 9, Vec3::X * (p1 % 90) as f32)]);
                commands.extend([RawCommand::launch_missile(2, 0, [0, 90, 0], 1 + (p2 % 2) as u8, p3 % 99, 0), RawCommand::launch_at(tag % 9, Vec3::ZERO, Vec3::Y)]);
            }
            if op % 5 == 0 {
                commands.push(RawCommand::launch(1, 0, [0; 3], GUN, AP, 0));
                commands.push(RawCommand::launch_from(Vec3::ZERO, Vec3::Y));
            }
        }
        let header = StepInputHeader { abi_version: ABI_VERSION, _pad0: 0, tick, dt_seconds: 0.05, command_count: commands.len() as u32, flags: 0, _reserved: 0 };
        world.step_with_commands(header, &commands);
        assert!(world.last_facts().len() <= commands.len());
        flew = flew.max(world.flights.count());
        if tick % 50 == 0 {
            world.to_snapshot().unwrap();
        }
    }
    assert!(flew > 20, "{flew}");
}

#[test]
fn normals_survive_the_wire() {
    for n in [Vec3::X, Vec3::NEG_Y, Vec3::Z, Vec3::new(0.3, -0.5, 0.81).normalize()] {
        assert!(unpack_normal(pack_normal(n)).distance(n) < 3e-3);
    }
}

/// How long the most rounds take that there may be, each past as many blocks as fit into a batch. With `--ignored`.
#[test]
#[ignore = "a measurement"]
fn a_full_sky_takes_this_long() {
    let mut h = Host::new();
    let (mut batch, mut events) = (FlightBatch::default(), vec![]);
    batch.begin();
    for i in 0..MAX_FLIGHTS as i32 {
        for cmd in [RawCommand::launch(1, GROUND, [i, 90, 0], GUN, AP, 9), RawCommand::launch_from(Vec3::splat(0.5), Vec3::Y)] {
            h.bank.command(&cmd, &h.config, &mut batch, &mut h.door);
        }
    }
    let mut times = vec![];
    for tick in 0..200 {
        h.bank.step(&h.config, &mut batch, usize::MAX, &mut events);
        let mut commands = vec![];
        for (round, ..) in ways(&events) {
            commands.push(RawCommand::look(round, 1.0, false));
            // They move away from it, so it looks at each and flies on.
            commands.extend((0..2).map(|k| RawCommand::found_block(GROUND, [k, tick, 5], LIGHT, FULL, false, Vec3::Y, 0.3 * k as f32)));
        }
        h.door.facts.clear();
        events.clear();
        let start = std::time::Instant::now();
        batch.begin();
        commands.iter().for_each(|c| _ = h.bank.command(c, &h.config, &mut batch, &mut h.door));
        h.bank.finish(&h.config, &mut batch, &mut h.door);
        times.push(start.elapsed().as_secs_f64() * 1e3);
    }
    times.sort_by(f64::total_cmp);
    println!("{} rounds, 3 commands each: {:.3} ms in the middle, {:.3} at worst", h.bank.count(), times[100], times[199]);
}

/// A ship that moves and turns: how fast a point of her is at any time in the tick, against where it is a little before and after.
#[test]
fn a_point_of_a_ship_that_moves_and_turns_has_its_real_speed() {
    let ship = Space { middle: DVec3::new(500.0, 80.0, -40.0), vel: Vec3::new(100.0, 0.0, -20.0), spin: Vec3::new(0.3, 2.0, -0.7), ..Space::new(SHIP) };
    let mut batch = FlightBatch::default();
    batch.moving.push(Moving { space: SHIP, middle: ship.middle, vel: ship.vel, spin: ship.spin });
    let aboard = DVec3::new(30.0, -6.0, 45.0);
    let at = |share: f64| {
        let (middle, rot) = ship.pose(share);
        middle + rot * aboard
    };
    for share in [0.0, 0.3, 0.8, 1.0] {
        let real = (at(share + 1e-3) - at(share - 1e-3)) / (2e-3 * f64::from(TICK_SECONDS));
        let told = batch.speed_at(SHIP, at(share), share as f32).as_dvec3();
        assert!(told.distance(real) < 0.05, "at {share}: {told} against {real}");
    }
}
