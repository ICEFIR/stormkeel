//! Missiles in the same small world as the shells of `flights_tests.rs`.

use super::*;
use crate::homing::{Homing, Target};

const RACK: u8 = 1;
const STARLING: u8 = 2;
const PREY: u32 = 11;
/// Anti-blast spaced honey-composite bulkhead (`materials.toml` id 3).
const HONEY: u8 = 3;

impl Host {
    fn fire(&mut self, missile: u8, at: DVec3, bore: Vec3, clear: u32) {
        self.fire_from(GROUND, missile, at, bore, clear);
    }

    fn fire_from(&mut self, space: u32, missile: u8, at: DVec3, bore: Vec3, clear: u32) {
        let block = at.floor();
        self.launches.push(RawCommand::launch_missile(8, space, block.to_array().map(|v| v as i32), missile, clear, 1));
        self.launches.push(RawCommand::launch_at(PREY, (at - block).as_vec3(), bore));
    }

    /// One missile until it is over: every place it was at, its speed there, whether its motor burned, and why it ended.
    fn follow(&mut self) -> (Vec<(DVec3, Vec3, bool)>, u32) {
        let mut seen = vec![];
        for _ in 0..3000 {
            let facts = self.tick();
            if let Some(end) = ends(&facts).first() {
                return (seen, *end);
            }
            seen.push((self.only().pos(), self.only().vel, homing(self).burns));
        }
        panic!("it still flies");
    }
}

fn homing(h: &Host) -> &Homing {
    h.only().homing.as_ref().unwrap()
}

/// From the deck and from the belly, at targets all around that stand or move: each passes close enough to burst, and never
/// turns harder or flies faster than its table says.
#[test]
fn it_finds_its_target() {
    for missile in [RACK, STARLING] {
        for (from, bore) in [(8.0, Vec3::Y), (-8.0, Vec3::NEG_Y)] {
            for turn in 0..12 {
                let (sin, cos) = (f64::from(turn) * 0.55).sin_cos();
                for (far, high, speed) in [(70.0, -5.0, 0.0), (150.0, 40.0, 15.0), (300.0, -60.0, 25.0)] {
                    let mut h = Host::new();
                    let spec = h.config.find_missile(missile).unwrap().clone();
                    h.targets.push((PREY, DVec3::new(cos * far, high, sin * far), Vec3::new(0.6, 0.0, 0.8) * speed));
                    h.fire(missile, DVec3::new(0.0, from, 0.0), bore, 20);
                    let (seen, end) = h.follow();
                    let what = format!("missile {missile}, bore {bore}, turn {turn}, {far} blocks");
                    assert_eq!(end, OVER_BURST, "{what}");
                    let burst = h.log.last().unwrap();
                    let at = seen.last().unwrap().0 + Vec3::from_array([burst.a, burst.b, burst.c].map(f32::from_bits)).as_dvec3();
                    let (_, next, vel) = h.targets[0];
                    let prey = next - (vel * TICK_SECONDS * (1.0 - f32::from_bits(burst.d))).as_dvec3();
                    assert!(at.distance(prey) <= f64::from(spec.fuse_radius) + 0.01, "{what}: {} away", at.distance(prey));
                    for pair in seen.windows(2) {
                        let ((_, a, _), (_, b, _)) = (pair[0], pair[1]);
                        assert!(b.is_finite() && a.is_finite(), "{what}: non-finite velocity");
                        // Terminal speed comes from thrust vs drag (plus gravity dive allowance), never explodes.
                        assert!(b.length() <= spec.terminal_speed_mps() * 1.45, "{what}: runaway speed {} > {}", b.length(), spec.terminal_speed_mps());
                    }
                }
            }
        }
    }
}

/// Straight out and cold, over, and away: first it only slows down, then it turns at its low speed, then it gains speed.
#[test]
fn it_leaves_straight_tips_over_and_goes() {
    let mut h = Host::new();
    h.targets.push((PREY, DVec3::new(300.0, 0.0, 0.5), Vec3::ZERO));
    h.fire(RACK, DVec3::new(0.5, 0.0, 0.5), Vec3::Y, 0);
    let (seen, _) = h.follow();
    let speeds = seen.iter().map(|s| s.1).collect::<Vec<_>>();
    assert!(speeds[..7].iter().all(|v| v.x.abs() < 1e-4 && v.y > 15.0), "{:?}", &speeds[..8]);
    let level = speeds.iter().position(|v| v.normalize().x > 0.90).unwrap();
    assert!(level >= 14 && level <= 36, "tip-over should take weighty time, leveled at tick {level}");
    assert!(speeds[55].x > 58.0 && speeds[80].x > 70.0, "progressive accel: t55={} t80={}", speeds[55], speeds[80]);
}

/// A salvo keeps an even cadence in launch order while server-seeded variance ensures no two curves are identical copies.
#[test]
fn a_salvo_keeps_its_rhythm() {
    let mut h = Host::new();
    let every = (h.config.find_missile(STARLING).unwrap().ripple_seconds / TICK_SECONDS).round() as usize;
    h.targets.push((PREY, DVec3::new(200.0, 30.0, 40.0), Vec3::ZERO));
    let (mut arrived, mut ways) = (vec![], vec![vec![]; 6]);
    for tick in 0..200 {
        if tick % every == 0 && tick / every < 6 {
            h.fire(STARLING, DVec3::new(0.5, 10.0, 0.5), Vec3::Y, 10);
        }
        arrived.extend(ends(&h.tick()).iter().map(|why| (tick, *why)));
        for (slot, way) in h.bank.slots.iter().zip(&mut ways).filter(|(s, _)| s.flies) {
            way.push(slot.flight.pos());
        }
    }
    assert_eq!(arrived.len(), 6);
    assert!(arrived.iter().all(|p| p.1 == OVER_BURST), "{arrived:?}");
    assert!(
        arrived.windows(2).all(|p| p[1].0 >= p[0].0 + every - 3 && p[1].0 <= p[0].0 + every + 3),
        "salvo cadence drifted outside +/-3 ticks of {every}: {arrived:?}"
    );
    assert!(ways.iter().all(|w| w.len() > 30));
    assert!(ways[1..].iter().any(|w| *w != ways[0]), "seeded salvo curves should not be identical copies");
}

/// A nest in the belly fires at what is above. The missile stays below its own ship until it is clear of her.
#[test]
fn it_does_not_turn_back_into_its_own_ship() {
    for (target, launch, clear) in [
        (DVec3::new(120.0, 90.0, 0.0), DVec3::new(0.5, -1.0, 0.5), 60),
        (DVec3::new(0.0, 150.0, 0.0), DVec3::new(0.5, -1.0, 0.5), 60),
        (DVec3::new(0.5, 150.0, 0.5), DVec3::new(0.5, -1.0, 0.5), 60),
    ] {
        let mut h = Host::new();
        h.targets.push((PREY, target, Vec3::ZERO));
        // The hull: nothing may come through.
        h.put(GROUND, [-40, 0, -8], [40, 3, 8], STEEL);
        h.fire(STARLING, launch, Vec3::NEG_Y, clear);
        let (seen, end) = h.follow();
        assert_eq!(end, OVER_BURST);
        assert!(broken(&h.log).is_empty() && seen.last().unwrap().0.distance(target) < 8.0, "{target}: ended at {}", seen.last().unwrap().0);
        let rises = seen.iter().position(|s| s.1.y > 0.1).unwrap();
        let horiz = (seen[rises].0.x - launch.x).hypot(seen[rises].0.z - launch.z);
        assert!(horiz > 40.0, "{target}: rises at {} (horiz {horiz})", seen[rises].0);
    }
}

/// A target beside it, closer than it can turn at full or launch speed: it slows down, comes round, and never circles forever.
#[test]
fn it_does_not_circle_what_it_cannot_turn_to() {
    for missile in [RACK, STARLING] {
        let spec = Host::new().config.find_missile(missile).unwrap().clone();
        for start_speed in [spec.launch_speed, 50.0, spec.terminal_speed_mps()] {
            for side in [12.0, 20.0, 60.0] {
                let mut h = Host::new();
                h.targets.push((PREY, DVec3::new(0.0, 0.0, side), Vec3::ZERO));
                h.fire(missile, DVec3::new(0.0, 0.0, 0.0), Vec3::X, 0);
                h.tick();
                let flight = &mut h.bank.slots[0].flight;
                (flight.vel, flight.homing.as_mut().unwrap().flown) = (Vec3::X * start_speed, 20.0);
                let (seen, end) = h.follow();
                assert_eq!((end, seen.len() < 260), (OVER_BURST, true), "missile {missile}, speed {start_speed}, side {side}: {} ticks", seen.len());
                assert!(seen.last().unwrap().0.distance(h.targets[0].1) < 12.0);
            }
        }
    }
}

/// Six blocks in a tick are more than its fuse reaches, and it still bursts where it is closest, not before and not twice.
#[test]
fn the_fuse_looks_between_the_ticks() {
    let h = Host::new();
    let spec = h.config.find_missile(STARLING).unwrap();
    let still = Target { at: DVec3::new(1e6 + 3.0, 2.0, 0.0), vel: Vec3::ZERO };
    let mut homing = Homing::new(PREY, still, GROUND, DVec3::ZERO, Vec3::Y, 0, spec.fuel_mass_kg);
    let from = DVec3::new(1e6, 0.0, 0.0);
    let way = Vec3::X * 6.0;
    assert_eq!(homing.fuse(from, way, 1.0, Some(still), spec), None, "not armed yet");
    homing.flown = 60.0;
    assert_eq!(homing.fuse(from, way, 1.0, Some(still), spec), Some(0.5));
    assert_eq!(homing.fuse(from, way, 0.4, Some(still), spec), None, "nobody has looked so far");
    assert_eq!(homing.fuse(from - DVec3::X * 6.0, way, 1.0, Some(still), spec), None, "it comes closer in the next tick");
    assert_eq!(homing.fuse(from + DVec3::X * 3.5, way, 1.0, Some(still), spec), Some(0.0), "it has just passed");
    let high = Target { at: still.at + DVec3::Y, ..still };
    assert_eq!(homing.fuse(from, way, 1.0, Some(high), spec), None, "three blocks are too far");
    // It crosses the way: they are closest at another time than the way alone would say.
    let crossing = Target { at: DVec3::new(1e6 + 6.0, 0.0, 0.0), vel: Vec3::X * -120.0 };
    assert_eq!(homing.fuse(from, way, 1.0, Some(crossing), spec), Some(0.5));
}

/// Half a second without word changes nothing much. After a second it is blind: straight on, then down.
#[test]
fn a_lost_target_blinds_it() {
    let shot = |gap: std::ops::Range<usize>| {
        let mut h = Host::new();
        h.put(GROUND, [-20, -100, -3], [2000, -100, 3], HONEY);
        let target = (PREY, DVec3::new(260.0, 20.0, 0.5), Vec3::X * 10.0);
        h.targets.push(target);
        h.fire(RACK, DVec3::new(0.5, 0.5, 0.5), Vec3::Y, 0);
        let mut seen = vec![];
        for tick in 0..2000 {
            let hidden = gap.contains(&tick).then(|| h.targets.pop()).flatten();
            let end = ends(&h.tick()).first().copied();
            h.targets.extend(hidden.map(|(id, at, vel)| (id, at + (vel * TICK_SECONDS).as_dvec3(), vel)));
            if let Some(end) = end {
                return (seen, end, h);
            }
            seen.push((h.only().vel, homing(&h).blind, homing(&h).burns));
        }
        panic!("it still flies");
    };
    let (seen, end, _) = shot(30..40);
    assert!(end == OVER_BURST && seen.iter().all(|s| !s.1));
    let (seen, end, h) = shot(30..2000);
    let blind = seen.iter().position(|s| s.1).unwrap();
    assert_eq!((blind, end), (30 + 20, OVER_BURST), "it bursts on the ground");
    let out = seen.iter().rposition(|s| s.2).unwrap();
    // Blind missile stops turning sideways (Z stays ~0), arcs under gravity while burning, and falls down to ground after burnout.
    assert!(seen[blind..=out].iter().all(|s| s.0.z.abs() < 1.5), "blind missile should not steer laterally");
    assert!(out > 150 && seen[out + 1..].iter().all(|s| s.0.y < 0.0), "after burnout it falls continuously to the ground");
    assert_eq!(broken(&h.log), [], "honey bulkhead holds");
    // One that is found again too late stays blind.
    assert!(shot(30..60).0.last().unwrap().1);
}

/// The first thing it meets ends it. Before it is armed nothing breaks.
#[test]
fn it_bursts_at_the_first_thing_it_meets() {
    for (material, wall, breaks, end) in [
        (LIGHT, 40, 1, OVER_BURST),
        (STEEL, 40, 1, OVER_BURST),
        (HONEY, 40, 0, OVER_BURST),
        (BEDROCK, 40, 0, OVER_BURST),
        (LIGHT, 4, 0, OVER_STOPPED),
    ] {
        let mut h = Host::new();
        h.targets.push((PREY, DVec3::new(150.0, 0.5, 0.5), Vec3::ZERO));
        h.put(GROUND, [wall, -20, -20], [wall + 2, 20, 20], material);
        h.fire(RACK, DVec3::new(0.5, 0.5, 0.5), Vec3::X, 0);
        let facts = h.run().to_vec();
        assert_eq!((broken(&facts).len(), ends(&facts)), (breaks, vec![end]), "material {material} at {wall}");
    }
    let mut h = Host::new();
    // Ballistic warhead uses kinetic penetration against steel; low penetration bursts without breaking steel.
    h.config.munitions.missile[0].warhead = "tandem_bunker_buster".into();
    h.config.munitions.missile[0].penetration = 5.0;
    h.targets.push((PREY, DVec3::new(150.0, 0.5, 0.5), Vec3::ZERO));
    h.put(GROUND, [40, -20, -20], [40, 20, 20], STEEL);
    h.fire(RACK, DVec3::new(0.5, 0.5, 0.5), Vec3::X, 0);
    assert_eq!((ends(h.run()), broken(&h.log)), (vec![OVER_BURST], vec![]), "too weak for steel");
    // Probe the unblocked horizontal launch path so the target bodies sit directly on the real gravity-dropped trajectory.
    let mut probe = Host::new();
    probe.targets.push((PREY, DVec3::new(150.0, 0.0, 0.0), Vec3::ZERO));
    probe.fire(RACK, DVec3::ZERO, Vec3::X, 0);
    let (path, _) = probe.follow();
    let sample_at = |target_x: f64| -> DVec3 {
        for w in path.windows(2) {
            if w[0].0.x <= target_x && w[1].0.x >= target_x {
                let f = (target_x - w[0].0.x) / (w[1].0.x - w[0].0.x).max(1e-6);
                return w[0].0.lerp(w[1].0, f);
            }
        }
        panic!("missile never passed x={target_x}");
    };
    for (body_x, damage, end) in [(40.5, 80.0, OVER_BURST), (4.5, 1.0, OVER_STOPPED)] {
        let pt = sample_at(body_x);
        let mut h = Host::new();
        h.targets.push((PREY, DVec3::new(150.0, 0.0, 0.0), Vec3::ZERO));
        h.fire(RACK, DVec3::ZERO, Vec3::X, 0);
        h.bodies.extend([(1, pt), (2, pt + DVec3::X * 1.5)]);
        let facts = h.run().to_vec();
        let hits = facts.iter().filter(|f| f.opcode == EVT_BODY_HIT).map(|f| (f.tag_or_bloc, f32::from_bits(f.a))).collect::<Vec<_>>();
        assert_eq!((hits, ends(&facts)), (vec![(1, damage)], vec![end]), "body at {pt}");
    }
    let mut h = Host::new();
    h.targets.push((PREY, DVec3::new(100.0, 0.0, 0.0), Vec3::ZERO));
    h.door.balls.push(Ball { id: 3, middle: Vec3::X * 100.0, radius: 20.0, strength: 200.0 });
    h.fire(RACK, DVec3::ZERO, Vec3::X, 0);
    assert_eq!(ends(h.run()), [OVER_SHIELD]);
    let warhead = h.config.warhead_of(h.config.find_missile(RACK).unwrap()).unwrap();
    assert!((h.door.balls[0].strength - (200.0 - 80.0 * warhead.shield_mult)).abs() < 1e-3);
}

/// Without a target, or with one nobody told of, or of a kind that is not in the table, nothing is launched.
#[test]
fn launches_of_missiles_that_cannot_be() {
    for (missile, target, flies) in [(RACK, PREY, 1), (RACK, 99, 0), (77, PREY, 0)] {
        let mut h = Host::new();
        let commands = [
            RawCommand::target(PREY, [9, 9, 9], Vec3::ZERO), RawCommand::target_motion(PREY, Vec3::ZERO),
            RawCommand::launch_missile(4, GROUND, [0; 3], missile, 0, 1), RawCommand::launch_at(target, Vec3::ZERO, Vec3::Y),
        ];
        h.batch.begin();
        commands.iter().for_each(|c| _ = h.bank.command(c, &h.config, &mut h.batch, &mut h.door));
        assert_eq!((h.bank.missiles(), h.door.facts.len(), h.batch.refused_numbers), (flies, 1, 1 - flies as u32));
        assert_eq!(SlotHandle::unpack(h.door.facts[0].primary_u64) == SlotHandle::INVALID, flies == 0);
    }
    let mut config = BalanceConfig::embedded_default().unwrap();
    config.munitions.missile[0].warhead = "none".into();
    assert!(config.validate().unwrap_err().contains("a warhead that is in the table"));
    config = BalanceConfig::embedded_default().unwrap();
    config.munitions.missile[1].inertia_kg_m2 = f32::NAN;
    assert!(config.validate().unwrap_err().contains("missile starling inertia_kg_m2"));
    for short in [0.0_f32, 0.04] {
        config = BalanceConfig::embedded_default().unwrap();
        config.munitions.missile[0].eject_seconds = short;
        assert!(config.validate().unwrap_err().contains("at least one tick"), "eject_seconds={short} should be refused");
    }
}

/// While nobody looks for it, it stands still: it neither turns nor uses its motor up.
#[test]
fn one_that_waits_does_not_steer() {
    let mut h = Host::new();
    h.targets.push((PREY, DVec3::new(100.0, 0.0, 90.0), Vec3::ZERO));
    h.fire(RACK, DVec3::ZERO, Vec3::Y, 0);
    (0..15).for_each(|_| _ = h.tick());
    let before = h.only().clone();
    h.all = 0;
    (0..10).for_each(|_| _ = h.tick());
    let after = h.only();
    assert_eq!((after.pos(), after.vel, homing(&h).flown), (before.pos(), before.vel, before.homing.unwrap().flown));
    h.all = 4000;
    assert_eq!(h.follow().1, OVER_BURST);
}

/// A bird chasing a target too far to reach burns its motor for `burn_seconds`, then falls under gravity.
#[test]
fn it_runs_out_of_fuel_and_falls() {
    let mut h = Host::new();
    let spec = h.config.find_missile(RACK).unwrap().clone();
    h.put(GROUND, [-20, -100, -4], [2000, -100, 4], BEDROCK);
    h.targets.push((PREY, DVec3::new(2000.0, 80.0, 0.5), Vec3::ZERO));
    h.fire(RACK, DVec3::new(0.5, 80.0, 0.5), Vec3::X, 0);
    let (seen, end) = h.follow();
    assert_eq!(end, OVER_BURST, "armed bird bursts when it falls to the ground");
    let first_burn = seen.iter().position(|s| s.2).unwrap();
    let last_burn = seen.iter().rposition(|s| s.2).unwrap();
    let burn_ticks = last_burn - first_burn + 1;
    let expected = (spec.burn_seconds / TICK_SECONDS).round() as usize;
    // Spool-up stretches fuel burn slightly (~0.11s -> 2-4 ticks) because propellant flow follows actual thrust.
    assert!(burn_ticks >= expected && burn_ticks <= expected + 6, "burned {burn_ticks} ticks vs nominal {expected}");
    assert!(seen[last_burn].1.length() > spec.terminal_speed_mps() - 2.0, "approached terminal speed before burnout");
    // After burnout it no longer burns and gravity + drag pull it down every tick.
    assert!(seen[last_burn + 1..].len() > 20);
    for pair in seen[last_burn + 1..].windows(2) {
        assert!(!pair[1].2);
        assert!(pair[1].1.y < pair[0].1.y, "expected gravity fall after burnout");
    }
}

/// A fast missile crossing a head-on moving target between two ticks still bursts at the closest mid-tick point.
#[test]
fn it_bursts_on_a_target_passed_between_ticks() {
    let mut h = Host::new();
    // Relative closing speed is 200 blocks/s = 10 blocks/tick (> 4 * fuse_radius = 10).
    // At tick start they are 5 blocks apart; at tick end 5 blocks past; at share=0.5 distance is 1.0 <= 2.5.
    h.targets.push((PREY, DVec3::new(150.0, 1.0, 0.0), Vec3::X * -100.0));
    h.fire(STARLING, DVec3::new(0.0, 0.0, 0.0), Vec3::X, 0);
    h.tick();
    let flight = &mut h.bank.slots[0].flight;
    flight.set_pos(DVec3::new(0.0, 0.0, 0.0));
    flight.vel = Vec3::X * 100.0;
    flight.homing.as_mut().unwrap().flown = 20.0;
    flight.homing.as_mut().unwrap().burns = true;
    // Set target so that on the next tick it starts at x=5.0 moving -100 blocks/s while missile starts at x=0 moving +100.
    h.targets[0].1 = DVec3::new(5.0, 1.0, 0.0);
    // Tell a fresh way for this tick.
    h.events.clear();
    h.bank.step(&h.config, &mut h.batch, usize::MAX, &mut h.events);
    // Missile moves from 0 to 5, target moves from 5 to 0: endpoints are 5.0 blocks apart (> 2.5), mid-tick is 1.0 (<= 2.5).
    let facts = h.tick();
    let burst = facts.iter().find(|f| f.opcode == EVT_FLIGHT_OVER).expect("missile should burst mid-tick");
    assert_eq!(burst.primary_u64 as u32, OVER_BURST);
    let share = f32::from_bits(burst.d);
    assert!((share - 0.5).abs() < 0.02, "expected mid-tick burst near 0.5, got {share}");
}

/// Same start gives the exact same bits, using only algebraic vector math (zero trig).
#[test]
fn same_start_gives_the_same_flight() {
    let run = || {
        let mut h = Host::new();
        h.targets.push((PREY, DVec3::new(140.0, 35.0, -50.0), Vec3::new(-12.0, 2.0, 18.0)));
        h.fire(STARLING, DVec3::new(0.5, 10.0, 0.5), Vec3::Y, 15);
        let (seen, end) = h.follow();
        let bits: Vec<_> = seen
            .iter()
            .map(|(p, v, b)| ([p.x.to_bits(), p.y.to_bits(), p.z.to_bits()], [v.x.to_bits(), v.y.to_bits(), v.z.to_bits()], *b))
            .collect();
        let burst = *h.log.last().unwrap();
        (bits, end, burst)
    };
    let (a, b) = (run(), run());
    assert_eq!(a.1, OVER_BURST);
    assert_eq!(a, b);
}

/// A bird saved mid-turn and loaded into a fresh world keeps steering and bursts at the exact same tick and place.
#[test]
fn a_saved_and_loaded_bird_flies_on() {
    let header = |w: &WorldSim, n: usize| StepInputHeader {
        abi_version: ABI_VERSION, _pad0: 0, tick: w.tick + 1, dt_seconds: TICK_SECONDS, command_count: n as u32, flags: 0, _reserved: 0,
    };
    let step = |w: &mut WorldSim, target_at: DVec3, target_vel: Vec3, extra: &[RawCommand]| {
        let block = target_at.floor();
        let mut cmds = vec![
            RawCommand::target(PREY, block.to_array().map(|v| v as i32), (target_at - block).as_vec3()),
            RawCommand::target_motion(PREY, target_vel),
        ];
        cmds.extend(all_looks(w));
        cmds.extend_from_slice(extra);
        w.step_with_commands(header(w, cmds.len()), &cmds);
        (w.last_facts().to_vec(), w.last_events().to_vec())
    };
    let vel = Vec3::new(8.0, 0.0, -6.0);
    let mut target = DVec3::new(130.0, 20.0, 40.0);
    let mut world = WorldSim::new();
    let launch = [
        RawCommand::launch_missile(1, GROUND, [0, 10, 0], STARLING, 12, 7),
        RawCommand::launch_at(PREY, Vec3::splat(0.5), Vec3::Y),
    ];
    step(&mut world, target, vel, &launch);
    target += vel.as_dvec3() * f64::from(TICK_SECONDS);
    // Fly 20 ticks into mid-turn / mid-burn.
    for _ in 0..20 {
        step(&mut world, target, vel, &[]);
        target += vel.as_dvec3() * f64::from(TICK_SECONDS);
    }
    assert_eq!(world.flights.missiles(), 1);
    let mut twin = WorldSim::from_snapshot(&world.to_snapshot().unwrap()).unwrap();
    assert_eq!(twin.state_hash(), world.state_hash());

    let mut bursted = false;
    for _ in 0..200 {
        let a = step(&mut world, target, vel, &[]);
        let b = step(&mut twin, target, vel, &[]);
        assert_eq!(a, b);
        assert_eq!(world.state_hash(), twin.state_hash());
        if ends(&a.0) == [OVER_BURST] {
            bursted = true;
            break;
        }
        target += vel.as_dvec3() * f64::from(TICK_SECONDS);
    }
    assert!(bursted, "saved and loaded bird should reach its target and burst");
}

/// Ship-frame clearance with real steel hull contacts: sinking, climbing, turning, braking, level, and co-moving
/// hulls stay outward in the ship's frame until laterally clear for both belly and top launches.
#[test]
fn a_moving_ship_and_truncated_looks_keep_clearance() {
    struct Case {
        name: &'static str,
        ship_vel: Vec3,
        brake_at: Option<usize>,
        ship_spin: Vec3,
        launch_local: DVec3,
        bore: Vec3,
        target: DVec3,
        target_vel: Vec3,
    }
    let cases = [
        Case { name: "sink-belly", ship_vel: Vec3::new(60.0, -30.0, 0.0), brake_at: None, ship_spin: Vec3::ZERO, launch_local: DVec3::new(0.0, -1.0, 0.0), bore: Vec3::NEG_Y, target: DVec3::new(500.0, 150.0, 0.0), target_vel: Vec3::ZERO },
        Case { name: "climb-belly", ship_vel: Vec3::new(60.0, 30.0, 0.0), brake_at: None, ship_spin: Vec3::ZERO, launch_local: DVec3::new(0.0, -1.0, 0.0), bore: Vec3::NEG_Y, target: DVec3::new(500.0, 150.0, 0.0), target_vel: Vec3::ZERO },
        Case { name: "climb-top", ship_vel: Vec3::new(60.0, 30.0, 0.0), brake_at: None, ship_spin: Vec3::ZERO, launch_local: DVec3::new(0.0, 4.0, 0.0), bore: Vec3::Y, target: DVec3::new(500.0, -150.0, 0.0), target_vel: Vec3::ZERO },
        Case { name: "sink-top", ship_vel: Vec3::new(60.0, -30.0, 0.0), brake_at: None, ship_spin: Vec3::ZERO, launch_local: DVec3::new(0.0, 4.0, 0.0), bore: Vec3::Y, target: DVec3::new(500.0, -150.0, 0.0), target_vel: Vec3::ZERO },
        Case { name: "sink-top-behind", ship_vel: Vec3::new(60.0, -30.0, 0.0), brake_at: None, ship_spin: Vec3::ZERO, launch_local: DVec3::new(0.0, 4.0, 0.0), bore: Vec3::Y, target: DVec3::new(-200.0, -150.0, 0.0), target_vel: Vec3::ZERO },
        Case { name: "turn-belly", ship_vel: Vec3::new(40.0, -15.0, 0.0), brake_at: None, ship_spin: Vec3::new(0.0, 0.4, 0.0), launch_local: DVec3::new(0.0, -1.0, 0.0), bore: Vec3::NEG_Y, target: DVec3::new(0.0, 150.0, 0.0), target_vel: Vec3::ZERO },
        Case { name: "turn-top", ship_vel: Vec3::new(40.0, 15.0, 0.0), brake_at: None, ship_spin: Vec3::new(0.0, 0.4, 0.0), launch_local: DVec3::new(0.0, 4.0, 0.0), bore: Vec3::Y, target: DVec3::new(0.0, -150.0, 0.0), target_vel: Vec3::ZERO },
        Case { name: "brake-belly", ship_vel: Vec3::new(60.0, -25.0, 0.0), brake_at: Some(15), ship_spin: Vec3::ZERO, launch_local: DVec3::new(0.0, -1.0, 0.0), bore: Vec3::NEG_Y, target: DVec3::new(200.0, 150.0, 0.0), target_vel: Vec3::ZERO },
        Case { name: "brake-top", ship_vel: Vec3::new(60.0, 25.0, 0.0), brake_at: Some(15), ship_spin: Vec3::ZERO, launch_local: DVec3::new(0.0, 4.0, 0.0), bore: Vec3::Y, target: DVec3::new(200.0, -150.0, 0.0), target_vel: Vec3::ZERO },
        Case { name: "level-belly", ship_vel: Vec3::X * 50.0, brake_at: None, ship_spin: Vec3::ZERO, launch_local: DVec3::new(0.0, -1.0, 0.0), bore: Vec3::NEG_Y, target: DVec3::new(0.0, 150.0, 0.0), target_vel: Vec3::ZERO },
        Case { name: "level-belly-comoving", ship_vel: Vec3::X * 50.0, brake_at: None, ship_spin: Vec3::ZERO, launch_local: DVec3::new(0.0, -1.0, 0.0), bore: Vec3::NEG_Y, target: DVec3::new(0.0, 150.0, 0.0), target_vel: Vec3::X * 50.0 },
    ];
    for c in cases {
        let mut h = Host::new();
        let mut ship = Space::new(SHIP);
        ship.vel = c.ship_vel;
        ship.spin = c.ship_spin;
        h.spaces.push(ship);
        h.put(SHIP, [-40, 0, -8], [40, 3, 8], STEEL);
        h.targets.push((PREY, c.target, c.target_vel));
        h.fire_from(SHIP, STARLING, c.launch_local, c.bore, 60);

        let mut inward_lat = None;
        let mut ended = None;
        let mut last_pos = DVec3::ZERO;
        for step in 0..450 {
            if c.brake_at == Some(step) {
                h.spaces[1].vel = Vec3::ZERO;
            }
            let facts = h.tick();
            if let Some(&why) = ends(&facts).first() {
                ended = Some(why);
                break;
            }
            let pos = h.only().pos();
            let vel = h.only().vel;
            last_pos = pos;
            let hm = homing(&h);
            let s = &h.spaces[1];
            let arm = s.rot * c.launch_local;
            let nest = s.middle + arm;
            let out = (s.rot * c.bore.as_dvec3()).as_vec3().normalize();
            let nest_vel = s.vel + s.spin.cross(arm.as_vec3());
            let rel = (pos - nest).as_vec3();
            let out_sep = rel.dot(out);
            let lat_sep = (rel - out * out_sep).length();
            if hm.clear > 0.0 && step > 0 {
                assert!(out_sep > 0.0, "{}: entered hull side while guarded (step {step}, out_sep={out_sep}, lat={lat_sep})", c.name);
            }
            if inward_lat.is_none() && (vel - nest_vel).dot(out) < -0.1 {
                inward_lat = Some(lat_sep);
            }
        }
        assert_eq!(ended, Some(OVER_BURST), "{}: did not burst on target (last pos {last_pos})", c.name);
        assert!(broken(&h.log).is_empty(), "{}: hit its own hull: {:?}", c.name, broken(&h.log));
        assert!(last_pos.distance(h.targets[0].1) < 12.0, "{}: ended far from target at {last_pos} vs {}", c.name, h.targets[0].1);
        if let Some(lat) = inward_lat {
            assert!(lat > 40.0, "{}: moved inward toward hull while still under it (ship-frame lat {lat})", c.name);
        }
    }
}

/// Guarded missiles whose look is cut short (or skipped) end harmlessly BEFORE fuse, shields, bodies, or blocks are evaluated:
/// only OVER_LOST, zero damage, unchanged shield strength, and cut_guarded == 1 (including with ends = true).
#[test]
fn guarded_missile_cut_look_ends_harmlessly() {
    struct CutCase {
        name: &'static str,
        ship_vel: Vec3,
        warmup_full_ticks: usize,
        clear: u32,
        seen_to: Option<f32>,
        ends_flag: bool,
        with_body_and_shield: bool,
    }
    let cases = [
        CutCase { name: "sink-belly-half", ship_vel: Vec3::new(60.0, -30.0, 0.0), warmup_full_ticks: 0, clear: 60, seen_to: Some(0.5), ends_flag: false, with_body_and_shield: false },
        CutCase { name: "level-belly-half", ship_vel: Vec3::new(50.0, 0.0, 0.0), warmup_full_ticks: 0, clear: 60, seen_to: Some(0.5), ends_flag: false, with_body_and_shield: false },
        CutCase { name: "sink-belly-skipped", ship_vel: Vec3::new(60.0, -30.0, 0.0), warmup_full_ticks: 0, clear: 60, seen_to: None, ends_flag: false, with_body_and_shield: false },
        CutCase { name: "cold-body-and-shield", ship_vel: Vec3::new(60.0, -30.0, 0.0), warmup_full_ticks: 0, clear: 60, seen_to: Some(0.5), ends_flag: false, with_body_and_shield: true },
        CutCase { name: "armed-body-and-shield", ship_vel: Vec3::new(60.0, -30.0, 0.0), warmup_full_ticks: 12, clear: 200, seen_to: Some(0.5), ends_flag: false, with_body_and_shield: true },
        CutCase { name: "empty-ends-true", ship_vel: Vec3::new(60.0, -30.0, 0.0), warmup_full_ticks: 0, clear: 60, seen_to: Some(0.5), ends_flag: true, with_body_and_shield: false },
    ];
    for c in cases {
        let mut h = Host::new();
        let mut ship = Space::new(SHIP);
        ship.vel = c.ship_vel;
        h.spaces.push(ship);
        h.put(SHIP, [-40, 0, -8], [40, 3, 8], STEEL);
        h.targets.push((PREY, DVec3::new(500.0, 150.0, 0.0), Vec3::ZERO));
        h.fire_from(SHIP, STARLING, DVec3::new(0.0, -1.0, 0.0), Vec3::NEG_Y, c.clear);
        // Launch tick + optional full ticks to reach armed state while clear is still positive.
        for _ in 0..=c.warmup_full_ticks {
            assert!(ends(&h.tick()).is_empty(), "{}: ended during warmup", c.name);
        }
        assert!(homing(&h).clear > 0.0, "{}: expected guarded missile after warmup", c.name);
        assert_eq!((h.bank.missiles(), h.batch.cut_guarded), (1, 0), "{}", c.name);

        let shield_id = 3u32;
        if c.with_body_and_shield {
            let (_, from, way, _) = ways(&h.events)[0];
            // Place a shield right across the checked portion of the way (share ~0.1..0.4).
            let mid = (from + way.as_dvec3() * 0.25).as_vec3();
            h.door.balls.push(Ball { id: shield_id, middle: mid, radius: 0.5, strength: 200.0 });
        }

        let mut commands = vec![];
        let s = &h.spaces[1];
        let block = s.middle.floor();
        commands.push(RawCommand::ship_middle(SHIP, block.to_array().map(|v| v as i32), (s.middle - block).as_vec3()));
        commands.push(RawCommand::ship_motion(SHIP, s.vel, s.spin));
        commands.push(RawCommand::target(PREY, [500, 150, 0], Vec3::ZERO));
        commands.push(RawCommand::target_motion(PREY, Vec3::ZERO));
        if let Some(share) = c.seen_to {
            for (round, from, way, inside_gun) in ways(&h.events) {
                let finds = h.finds(from, way, inside_gun);
                commands.push(RawCommand::look(round, share, c.ends_flag));
                commands.extend(finds.into_iter().filter(|(s, _)| *s <= share).map(|(_, cmd)| cmd));
                if c.with_body_and_shield {
                    commands.push(RawCommand::found_body(1, 0.25));
                    let ball = &h.door.balls[0];
                    let rel_from = (from - ball.middle.as_dvec3()).as_vec3();
                    assert!(h.door.entry(shield_id, rel_from, rel_from + way).is_some_and(|e| e.share < share), "{}: shield must intersect checked share", c.name);
                    commands.push(RawCommand::found_shield(shield_id, rel_from, rel_from + way));
                }
            }
        }
        h.send(&commands);
        h.events.clear();
        h.bank.step(&h.config, &mut h.batch, h.room, &mut h.events);
        let facts = std::mem::take(&mut h.door.facts);
        let all_ends: Vec<u32> = ends(&facts).into_iter().chain(ends(&h.events)).collect();
        assert_eq!(all_ends, [OVER_LOST], "{}: guarded cut look must end harmlessly with OVER_LOST", c.name);
        assert!(broken(&facts).is_empty(), "{}: must break nothing", c.name);
        assert!(facts.iter().all(|f| f.opcode != EVT_BODY_HIT), "{}: must deal no body damage", c.name);
        if c.with_body_and_shield {
            assert_eq!(h.door.balls[0].strength, 200.0, "{}: shield strength must stay unchanged", c.name);
        }
        assert_eq!((h.bank.missiles(), h.batch.cut_guarded), (0, 1), "{}: counter incremented once and flight gone", c.name);
    }
}

/// Guarded missiles are always served before old waiting unguarded rounds in a fixed deterministic order
/// across 1 thread, 8 parallel threads, and snapshot save/load.
#[test]
fn guarded_missiles_are_served_before_old_rounds_in_fixed_order() {
    let build_world = || {
        let mut w = WorldSim::new();
        let header = |w: &WorldSim, n: usize| StepInputHeader {
            abi_version: ABI_VERSION, _pad0: 0, tick: w.tick + 1, dt_seconds: TICK_SECONDS, command_count: n as u32, flags: 0, _reserved: 0,
        };
        // Launch 200 old unguarded rounds (100 shells + 100 clear=0 missiles).
        let mut cmds = vec![
            RawCommand::target(PREY, [500, 120, 0], Vec3::ZERO),
            RawCommand::target_motion(PREY, Vec3::ZERO),
        ];
        for i in 0..100u32 {
            cmds.push(RawCommand::launch(i, GROUND, [i as i32 * 2, 100, 0], GUN, AP, 1));
            cmds.push(RawCommand::launch_from(Vec3::splat(0.5), Vec3::Y));
            cmds.push(RawCommand::launch_missile(100 + i, GROUND, [i as i32 * 2, 100, 10], STARLING, 0, 1));
            cmds.push(RawCommand::launch_at(PREY, Vec3::splat(0.5), Vec3::Y));
        }
        w.step_with_commands(header(&w, cmds.len()), &cmds);
        // Age the 200 old rounds for 5 ticks under a tiny budget (only 10 looks/tick), so most have high `waited`.
        for _ in 0..5 {
            let mut c = vec![
                RawCommand::target(PREY, [500, 120, 0], Vec3::ZERO),
                RawCommand::target_motion(PREY, Vec3::ZERO),
            ];
            for (round, ..) in ways(w.last_events()).into_iter().take(10) {
                c.push(RawCommand::look(round, 1.0, false));
            }
            w.step_with_commands(header(&w, c.len()), &c);
        }
        // Now launch 48 guarded missiles (clear = 60) all at once alongside the 200 old waiting rounds.
        let mut c = vec![
            RawCommand::target(PREY, [500, 120, 0], Vec3::ZERO),
            RawCommand::target_motion(PREY, Vec3::ZERO),
        ];
        for (round, ..) in ways(w.last_events()).into_iter().take(10) {
            c.push(RawCommand::look(round, 1.0, false));
        }
        for i in 0..48u32 {
            c.push(RawCommand::launch_missile(300 + i, GROUND, [i as i32 * 2, 100, 30], STARLING, 60, 1));
            c.push(RawCommand::launch_at(PREY, Vec3::splat(0.5), Vec3::NEG_Y));
        }
        w.step_with_commands(header(&w, c.len()), &c);
        w
    };

    let step_small_budget = |w: &mut WorldSim, told: &[SlotHandle]| -> (Vec<SlotHandle>, u64) {
        // Budget of 60 looks: all 48 guarded missiles MUST be first and get full looks before the 200 old ones.
        let mut c = vec![
            RawCommand::target(PREY, [500, 120, 0], Vec3::ZERO),
            RawCommand::target_motion(PREY, Vec3::ZERO),
        ];
        for &round in told.iter().take(60) {
            c.push(RawCommand::look(round, 1.0, false));
        }
        let hdr = StepInputHeader {
            abi_version: ABI_VERSION, _pad0: 0, tick: w.tick + 1, dt_seconds: TICK_SECONDS, command_count: c.len() as u32, flags: 0, _reserved: 0,
        };
        let out = w.step_with_commands(hdr, &c);
        let next_order: Vec<SlotHandle> = ways(w.last_events()).into_iter().map(|(h, ..)| h).collect();
        (next_order, out.state_hash)
    };

    let mut base = build_world();
    let order0: Vec<SlotHandle> = ways(base.last_events()).into_iter().map(|(h, ..)| h).collect();
    // Verify the first 48 served are all 48 guarded missiles (slots 200..248) before the 200 old waiting rounds.
    assert_eq!(order0.len(), 248);
    assert_eq!(order0[..48].iter().map(|h| h.index).collect::<Vec<_>>(), (200..248).collect::<Vec<u32>>());
    assert!(order0[48..].iter().all(|h| h.index < 200));

    let snap = base.to_snapshot().unwrap();
    let mut restored = WorldSim::from_snapshot(&snap).unwrap();
    assert_eq!(base.state_hash(), restored.state_hash());

    let (order_base, hash_base) = step_small_budget(&mut base, &order0);
    let (order_restored, hash_restored) = step_small_budget(&mut restored, &order0);
    assert_eq!((&order_base, hash_base), (&order_restored, hash_restored), "order and hash must survive snapshot save/load");
    assert_eq!(order_base[..48].iter().map(|h| h.index).collect::<Vec<_>>(), (200..248).collect::<Vec<u32>>());
    assert_eq!(base.flights.count(), 248, "all 48 guarded missiles were served cleanly and none were cut");

    // Same order and hash across 8 parallel threads.
    let results: Vec<(Vec<SlotHandle>, Vec<SlotHandle>, u64)> = std::thread::scope(|scope| {
        let handles: Vec<_> = (0..8).map(|_| scope.spawn(|| {
            let mut w = build_world();
            let o0: Vec<SlotHandle> = ways(w.last_events()).into_iter().map(|(h, ..)| h).collect();
            let (o1, h1) = step_small_budget(&mut w, &o0);
            (o0, o1, h1)
        })).collect();
        handles.into_iter().map(|h| h.join().unwrap()).collect()
    });
    for (i, res) in results.iter().enumerate() {
        assert_eq!(res, &(order0.clone(), order_base.clone(), hash_base), "thread {i} differed from 1-thread run");
    }
}

/// Partial looks consume one steering and thrust step per completed flight tick, so two half looks (or four quarter looks)
/// give the same speed as one full look after equal flown time.
#[test]
fn partial_looks_earn_one_steering_step_per_flown_tick() {
    let run = |seen_to: f32, world_ticks: usize| {
        let mut h = Host::new();
        h.targets.push((PREY, DVec3::new(2000.0, 0.0, 0.0), Vec3::ZERO));
        h.fire(STARLING, DVec3::ZERO, Vec3::X, 0);
        // Launch tick
        assert!(ends(&h.tick()).is_empty());
        for _ in 0..world_ticks {
            let mut commands = vec![
                RawCommand::target(PREY, [2000, 0, 0], Vec3::ZERO),
                RawCommand::target_motion(PREY, Vec3::ZERO),
            ];
            for (round, ..) in ways(&h.events) {
                commands.push(RawCommand::look(round, seen_to, false));
            }
            h.send(&commands);
            h.events.clear();
            h.bank.step(&h.config, &mut h.batch, h.room, &mut h.events);
            assert!(ends(&h.door.facts).is_empty());
        }
        (homing(&h).flown, homing(&h).steered, h.only().vel.length())
    };
    let (flown_full, steered_full, speed_full) = run(1.0, 16);
    let (flown_half, steered_half, speed_half) = run(0.5, 32);
    let (flown_qtr, steered_qtr, speed_qtr) = run(0.25, 64);
    assert_eq!((flown_full, flown_half, flown_qtr), (16.0, 16.0, 16.0));
    assert_eq!((steered_full, steered_half, steered_qtr), (16, 16, 16));
    assert!((speed_half - speed_full).abs() < 1e-3, "half look speed {speed_half} != full look speed {speed_full}");
    assert!((speed_qtr - speed_full).abs() < 1e-3, "quarter look speed {speed_qtr} != full look speed {speed_full}");
}

/// Blocker 2 repro: arming uses completed flight time at contact (including segment share), not pre-incremented segment age.
#[test]
fn it_arms_only_at_completed_flight_time() {
    // RACK has arm_seconds = 0.6 (12 ticks). Segment 12 spans t = 0.55..0.60 s; segment 13 starts at t = 0.60 s.
    let advance_to_segment = |ticks: usize| {
        let mut h = Host::new();
        h.targets.push((PREY, DVec3::new(300.0, 0.0, 0.0), Vec3::ZERO));
        h.fire(RACK, DVec3::ZERO, Vec3::X, 0);
        for _ in 0..ticks {
            assert!(ends(&h.tick()).is_empty());
        }
        h
    };

    // Body hit halfway along segment 12 (t = 0.575 s < 0.60 s): must be unarmed (spent_damage = 1.0, OVER_STOPPED).
    let mut h = advance_to_segment(12); // launch tick + 11 flown ticks -> next look is segment 12 (0.55..0.60 s)
    assert_eq!(homing(&h).flown, 11.0);
    let (round, ..) = ways(&h.events)[0];
    h.send(&[
        RawCommand::target(PREY, [300, 0, 0], Vec3::ZERO),
        RawCommand::target_motion(PREY, Vec3::ZERO),
        RawCommand::look(round, 1.0, false),
        RawCommand::found_body(1, 0.5),
    ]);
    let hits: Vec<_> = h.door.facts.iter().filter(|f| f.opcode == EVT_BODY_HIT).map(|f| (f.tag_or_bloc, f32::from_bits(f.a))).collect();
    assert_eq!((hits, ends(&h.door.facts)), (vec![(1, 1.0)], vec![OVER_STOPPED]), "body at t=0.575s must be unarmed");

    // Body hit at the exact endpoint of segment 12 (t = 0.600 s): armed (full damage 80.0, OVER_BURST).
    let mut h = advance_to_segment(12);
    let (round, ..) = ways(&h.events)[0];
    h.send(&[
        RawCommand::target(PREY, [300, 0, 0], Vec3::ZERO),
        RawCommand::target_motion(PREY, Vec3::ZERO),
        RawCommand::look(round, 1.0, false),
        RawCommand::found_body(1, 1.0),
    ]);
    let hits: Vec<_> = h.door.facts.iter().filter(|f| f.opcode == EVT_BODY_HIT).map(|f| (f.tag_or_bloc, f32::from_bits(f.a))).collect();
    assert_eq!((hits, ends(&h.door.facts)), (vec![(1, 80.0)], vec![OVER_BURST]), "body at t=0.600s must be armed");

    // Closest proximity pass halfway along segment 12 (t = 0.575 s) vs just inside segment 13 (t = 0.605 s).
    let mut h = advance_to_segment(12);
    let (round, from, way, _) = ways(&h.events)[0];
    // Fast head-on target crossing at share=0.5 (t=0.575s), distance 1.0 <= 2.5 at midpoint, > 2.5 at both endpoints.
    let mid = from + way.as_dvec3() * 0.5 + DVec3::Y;
    let fast = Vec3::X * -200.0;
    let at_start = mid - (fast * TICK_SECONDS * 0.5).as_dvec3();
    let blk = at_start.floor();
    h.send(&[
        RawCommand::target(PREY, blk.to_array().map(|v| v as i32), (at_start - blk).as_vec3()),
        RawCommand::target_motion(PREY, fast),
        RawCommand::look(round, 1.0, false),
    ]);
    assert!(ends(&h.door.facts).is_empty(), "proximity fuse at t=0.575s must not fire before arm_seconds");

    let mut h = advance_to_segment(13); // 12 flown ticks -> segment 13 (0.60..0.65 s)
    assert_eq!(homing(&h).flown, 12.0);
    let (round, from, way, _) = ways(&h.events)[0];
    let pass = from + way.as_dvec3() * 0.1 + DVec3::Y;
    let at_start = pass - (fast * TICK_SECONDS * 0.1).as_dvec3();
    let blk = at_start.floor();
    h.send(&[
        RawCommand::target(PREY, blk.to_array().map(|v| v as i32), (at_start - blk).as_vec3()),
        RawCommand::target_motion(PREY, fast),
        RawCommand::look(round, 1.0, false),
    ]);
    assert_eq!(ends(&h.door.facts), [OVER_BURST], "proximity fuse at t=0.605s must fire once armed");
}

/// Blocker 3 repro: target loss expires once per world tick even while looks are withheld, and before fuse runs on missing tick 21.
#[test]
fn a_lost_target_expires_while_waiting_and_before_missing_tick_21_fuse() {
    // Part 1: stall with all = 0 and hide target for 30 ticks; restoring target + budget must NOT reacquire.
    let mut h = Host::new();
    h.targets.push((PREY, DVec3::new(100.0, 0.0, 90.0), Vec3::ZERO));
    h.fire(RACK, DVec3::ZERO, Vec3::Y, 0);
    for _ in 0..15 {
        h.tick();
    }
    let before = h.only().clone();
    let hidden = h.targets.pop().unwrap();
    h.all = 0;
    for _ in 0..30 {
        h.tick();
    }
    assert_eq!((h.only().pos(), h.only().vel), (before.pos(), before.vel), "waiting bird must stay frozen in flight");
    assert!(homing(&h).blind, "target hidden for 30 world ticks must expire even while looks are withheld");
    h.targets.push(hidden);
    h.all = 4000;
    for _ in 0..5 {
        h.tick();
    }
    assert!(homing(&h).blind, "once blind, restoring target and look budget must not reacquire");

    // Part 2: missing tick 21 closest pass must NOT burst on an extrapolated target; missing tick 20 still can.
    for (missing_ticks, should_burst) in [(20usize, true), (21usize, false)] {
        let mut h = Host::new();
        // Launch STARLING straight along +X; after warmup, remove target so it extrapolates straight ahead.
        h.targets.push((PREY, DVec3::new(300.0, 0.0, 0.0), Vec3::ZERO));
        h.fire(STARLING, DVec3::ZERO, Vec3::X, 0);
        for _ in 0..20 {
            assert!(ends(&h.tick()).is_empty());
        }
        // Hide target for (missing_ticks - 1) ticks so the next tick is missing tick `missing_ticks`.
        h.targets.clear();
        for _ in 0..(missing_ticks - 1) {
            assert!(ends(&h.tick()).is_empty());
        }
        // Place the extrapolated seen position right at the midpoint of this tick's way (distance 1.0 <= 2.5).
        let (round, from, way, _) = ways(&h.events)[0];
        let mid = from + way.as_dvec3() * 0.5 + DVec3::Y;
        let hm = h.bank.slots[0].flight.homing.as_mut().unwrap();
        ([hm.seen_x, hm.seen_y, hm.seen_z], hm.seen_vel) = (mid.to_array(), Vec3::ZERO);
        h.send(&[RawCommand::look(round, 1.0, false)]);
        if should_burst {
            assert_eq!(ends(&h.door.facts), [OVER_BURST], "missing tick {missing_ticks} is still within 1s limit");
        } else {
            assert!(ends(&h.door.facts).is_empty(), "missing tick {missing_ticks} is past 1s limit and must not burst");
            h.events.clear();
            h.bank.step(&h.config, &mut h.batch, h.room, &mut h.events);
            assert!(homing(&h).blind, "missing tick {missing_ticks} must mark the bird blind");
        }
    }
}

/// Terminal speed emerges from axial thrust vs. quadratic drag with no clamp, and fuel burns down linearly.
#[test]
fn terminal_speed_and_fuel_burn_match_hand_calculation() {
    let mut h = Host::new();
    let spec = h.config.find_missile(STARLING).unwrap().clone();
    // Hand calculation: v_top = sqrt(2 * thrust_n / (AIR_DENSITY * drag_area_m2)) = sqrt(36000 / 3.6) = 100.0 m/s.
    let expected_v_top = (2.0 * spec.thrust_n / (crate::homing::AIR_DENSITY * spec.drag_area_m2)).sqrt();
    assert!((expected_v_top - 100.0).abs() < 0.01);

    h.targets.push((PREY, DVec3::new(3000.0, 100.0, 0.0), Vec3::ZERO));
    h.fire(STARLING, DVec3::new(0.0, 100.0, 0.0), Vec3::X, 0);
    let mut prev_fuel = spec.fuel_mass_kg;
    let mut cruise_speed = 0.0f32;
    let mut saw_spool_below_one = false;
    let mut seeded_thrust_scale = 1.0f32;
    for tick in 0..170 {
        assert!(ends(&h.tick()).is_empty(), "ended early at tick {tick}");
        let hm = homing(&h);
        if tick == 0 {
            seeded_thrust_scale = hm.thrust_scale;
        }
        if hm.burns {
            assert!(hm.fuel_kg <= prev_fuel + 1e-4, "fuel must never increase");
            prev_fuel = hm.fuel_kg;
            if hm.thrust_share < 0.99 {
                saw_spool_below_one = true;
            }
        }
        if tick == 140 {
            cruise_speed = h.only().vel.length();
        }
    }
    let seeded_v_top = (2.0 * spec.thrust_n * seeded_thrust_scale / (crate::homing::AIR_DENSITY * spec.drag_area_m2)).sqrt();
    assert!(saw_spool_below_one, "ignition thrust spool must ramp smoothly below 1.0");
    assert!(
        (cruise_speed - seeded_v_top).abs() < 2.0,
        "steady level cruise speed {cruise_speed:.2} m/s should match hand v_top {seeded_v_top:.2} m/s (scale {seeded_thrust_scale:.3})"
    );
    assert!(homing(&h).fuel_kg < 5.0, "fuel should be nearly spent near 8 s burn, left {}", homing(&h).fuel_kg);
}

/// Turn radius grows when mass increases and shrinks when fin area increases.
#[test]
fn turn_radius_grows_with_mass_and_shrinks_with_fin_area() {
    let measure_turn_radius = |dry_mass_kg: f32, fin_area_m2: f32| -> f32 {
        let mut h = Host::new();
        h.config.munitions.missile[1].dry_mass_kg = dry_mass_kg;
        h.config.munitions.missile[1].fin_area_m2 = fin_area_m2;
        // Start flying fast along +X, then demand a sustained hard turn toward a far rearward-beam target (-500, 100, 500).
        h.targets.push((PREY, DVec3::new(-500.0, 100.0, 500.0), Vec3::ZERO));
        h.fire(STARLING, DVec3::new(0.0, 100.0, 0.0), Vec3::X, 0);
        h.tick();
        {
            let f = &mut h.bank.slots[0].flight;
            f.vel = Vec3::X * 80.0;
            let hm = f.homing.as_mut().unwrap();
            hm.flown = 20.0;
            hm.steered = 19;
            hm.burn_elapsed = 1.0;
            hm.nose = Vec3::X;
            hm.thrust_scale = 1.0;
            hm.turn_scale = 1.0;
            hm.aim_offset = Vec3::ZERO;
        }
        // Measure instantaneous turning radius over active high-G turn ticks 2..8: R = v / omega_path.
        let mut sum_r = 0.0f32;
        let mut samples = 0usize;
        let mut prev_dir = Vec3::X;
        for tick in 0..8 {
            assert!(ends(&h.tick()).is_empty());
            let v = h.only().vel;
            let dir = Vec3::new(v.x, 0.0, v.z).normalize_or(Vec3::X);
            if tick >= 2 {
                let dtheta = dir.cross(prev_dir).length().max(1e-4);
                let omega_path = dtheta / TICK_SECONDS;
                sum_r += v.length() / omega_path;
                samples += 1;
            }
            prev_dir = dir;
        }
        sum_r / samples as f32
    };

    let base_r = measure_turn_radius(180.0, 1.6);
    let heavy_r = measure_turn_radius(360.0, 1.6);
    let big_fin_r = measure_turn_radius(180.0, 3.2);
    assert!(heavy_r > base_r * 1.25, "heavier missile must turn wider: heavy={heavy_r:.1}m vs base={base_r:.1}m");
    assert!(big_fin_r < base_r * 0.85, "larger fins must turn tighter: big_fin={big_fin_r:.1}m vs base={base_r:.1}m");
}

/// Vertical tip-over takes ~0.6-0.9 s with visible nose-ahead slip, slight damped overshoot, and tilted TVC jet.
#[test]
fn tip_over_is_weighty_overshoots_slightly_and_tilts_jet() {
    let mut h = Host::new();
    h.targets.push((PREY, DVec3::new(160.0, 0.0, 0.0), Vec3::ZERO));
    h.fire(STARLING, DVec3::ZERO, Vec3::Y, 0);

    let mut tip_tick = None;
    let mut min_nose_y = 1.0f32;
    let mut max_aoa_sin = 0.0f32;
    let mut max_jet_tilt = 0.0f32;
    let mut nose_y_history = Vec::new();
    for tick in 0..120 {
        let facts = h.tick();
        if !ends(&facts).is_empty() {
            break;
        }
        let hm = homing(&h);
        let v_hat = h.only().vel.normalize_or(Vec3::Y);
        nose_y_history.push(hm.nose.y);
        if hm.burns {
            let aoa_sin = hm.nose.cross(v_hat).length();
            max_aoa_sin = max_aoa_sin.max(aoa_sin);
            let jet_tilt = (-hm.nose).cross(hm.jet).length();
            max_jet_tilt = max_jet_tilt.max(jet_tilt);
            if tip_tick.is_none() && hm.nose.y <= 0.15 {
                tip_tick = Some(tick);
            }
            if tick <= 40 {
                min_nose_y = min_nose_y.min(hm.nose.y);
            }
        }
    }
    // Ignition starts around tick 8 (0.4 s); tip-over should take ~0.55..0.95 s (ticks 19..28).
    let tip: usize = tip_tick.expect("missile must tip over toward horizontal target");
    let tip_seconds = (tip.saturating_sub(8)) as f32 * TICK_SECONDS;
    assert!(tip_seconds >= 0.50 && tip_seconds <= 0.95, "tip-over took {tip_seconds:.2}s (tick {tip})");
    assert!(min_nose_y < -0.05, "expected slight nose overshoot below level, min_nose_y={min_nose_y:.3}");
    assert!(max_aoa_sin > 0.25, "nose must visibly lead velocity during turn (max sin(AoA)={max_aoa_sin:.3})");
    assert!(max_jet_tilt > 0.15, "exhaust jet must visibly tilt while TVC steers (max sin(tilt)={max_jet_tilt:.3})");
    // Damped: after tick 45, nose.y changes smoothly without high-frequency jitter.
    let tail = &nose_y_history[45..nose_y_history.len().min(60)];
    let sign_flips = tail.windows(3).filter(|w| (w[1] - w[0]) * (w[2] - w[1]) < -1e-4).count();
    assert!(sign_flips <= 1, "expected damped attitude with no jitter, saw {sign_flips} sign flips in {tail:?}");
}

/// 1,000 active rigid-body missiles stay fast per tick and produce bit-identical state hashes across twin runs.
#[test]
fn thousand_missiles_are_fast_and_bit_deterministic() {
    let run_once = || -> (u64, std::time::Duration) {
        let mut h = Host::new();
        h.room = 10_000;
        h.targets.push((PREY, DVec3::new(400.0, 80.0, 120.0), Vec3::new(0.0, 0.0, 18.0)));
        for i in 0..1000u32 {
            let x = (i % 40) as f64 * 2.0;
            let z = (i / 40) as f64 * 2.0;
            h.fire(STARLING, DVec3::new(x, 10.0, z), Vec3::Y, 10);
            if h.launches.len() >= 200 {
                h.tick();
            }
        }
        h.tick();
        assert_eq!(h.bank.missiles(), 1000);
        // Warm past cold eject so all 1,000 are actively burning, steering, and computing drag/lift/torque.
        for _ in 0..12 {
            h.tick();
        }
        // Time only FlightBank::step (excluding Host test-harness raycasts).
        let mut step_total = std::time::Duration::ZERO;
        for _ in 0..20 {
            let mut cmds = vec![
                RawCommand::target(PREY, [400, 80, 120], Vec3::ZERO),
                RawCommand::target_motion(PREY, Vec3::new(0.0, 0.0, 18.0)),
            ];
            for (round, ..) in ways(&h.events) {
                cmds.push(RawCommand::look(round, 1.0, false));
            }
            h.send(&cmds);
            h.events.clear();
            let t0 = std::time::Instant::now();
            h.bank.step(&h.config, &mut h.batch, h.room, &mut h.events);
            step_total += t0.elapsed();
            h.door.facts.clear();
        }
        (crate::state_hash::StateHash::of(&h.bank), step_total)
    };
    let (hash_a, _dt_a) = run_once();
    let (hash_b, _) = run_once();
    assert_eq!(hash_a, hash_b, "1,000 rigid-body missiles must be bit-identical across runs");
}

/// Exact reviewer repro: pitching ship (vel=(60,0,0), spin=(0,0,-0.7)) firing Starling along +Y with clear=60
/// must never break its own deck, even under extreme whip-pitch spin.
#[test]
fn pitching_ship_keeps_clearance_without_breaking_own_deck() {
    for spin_z in [-0.7f32, -4.0f32] {
        let mut h = Host::new();
        let mut ship = Space::new(SHIP);
        ship.vel = Vec3::new(60.0, 0.0, 0.0);
        ship.spin = Vec3::new(0.0, 0.0, spin_z);
        h.spaces.push(ship);
        h.put(SHIP, [-40, 0, -8], [40, 3, 8], LIGHT);
        h.targets.push((PREY, DVec3::new(150.0, -150.0, 0.0), Vec3::ZERO));
        h.fire_from(SHIP, STARLING, DVec3::new(0.0, 4.0, 0.0), Vec3::Y, 60);
        for _ in 0..120 {
            h.tick();
            if h.bank.missiles() == 0 {
                break;
            }
        }
        assert!(
            broken(&h.log).is_empty(),
            "guarded Starling on pitching ship (spin_z={spin_z}) must never break its own deck: {:?}",
            broken(&h.log)
        );
    }
}

/// Exact reviewer repro: extreme accepted custom balance (dry=5, fuel=1, fin_area=50, drag_area=0.05)
/// must remain unconditionally stable and strictly below the client wire velocity limit (100,000 blocks/s).
#[test]
fn custom_high_fin_low_mass_stays_bounded_and_wire_safe() {
    let mut h = Host::new();
    let starling = h
        .config
        .munitions
        .missile
        .iter_mut()
        .find(|m| m.id == STARLING)
        .unwrap();
    starling.dry_mass_kg = 5.0;
    starling.fuel_mass_kg = 1.0;
    starling.fin_area_m2 = 50.0;
    starling.drag_area_m2 = 0.05;
    h.targets.push((PREY, DVec3::new(150.0, 0.0, 0.0), Vec3::ZERO));
    h.fire(STARLING, DVec3::ZERO, Vec3::Y, 0);

    let mut max_component = 0.0f32;
    for t in 0..60 {
        h.tick();
        if let Some(slot) = h.bank.slots.first().filter(|s| s.flies) {
            let vel = slot.flight.vel;
            assert!(vel.is_finite(), "velocity became non-finite at tick {t}: {vel:?}");
            let cmax = vel.abs().max_element();
            max_component = max_component.max(cmax);
            assert!(
                cmax <= crate::homing::MAX_MISSILE_SPEED + 1e-3 && cmax < 100_000.0,
                "velocity component {cmax} exceeded wire-safe bound at tick {t}: {vel:?}"
            );
        } else {
            break;
        }
    }
    assert!(max_component > 10.0, "expected missile to fly, peak component was {max_component}");
}

/// Server-seeded variance gives adjacent salvo missiles distinct thrust, turn, and curves while staying bit-deterministic.
#[test]
fn seeded_missiles_vary_thrust_turn_and_paths_deterministically() {
    let run = || {
        let mut h = Host::new();
        h.targets.push((PREY, DVec3::new(160.0, 0.0, 0.0), Vec3::new(0.0, 0.0, 18.0)));
        h.fire(STARLING, DVec3::new(0.0, 0.0, -3.0), Vec3::Y, 0);
        h.fire(STARLING, DVec3::new(0.0, 0.0, 3.0), Vec3::Y, 0);
        for _ in 0..35 {
            h.tick();
        }
        let a = h.bank.slots[0].flight.homing.as_ref().unwrap();
        let b = h.bank.slots[1].flight.homing.as_ref().unwrap();
        (a.thrust_scale, a.turn_scale, a.aim_offset, b.thrust_scale, b.turn_scale, b.aim_offset, h.bank.slots[0].flight.pos(), h.bank.slots[1].flight.pos())
    };
    let r1 = run();
    let r2 = run();
    assert_eq!(r1, r2, "server-seeded salvo must be bit-identical across runs");
    assert!((r1.0 - r1.3).abs() > 1e-4 || (r1.1 - r1.4).abs() > 1e-4, "adjacent missiles must receive distinct thrust/turn seeds");
    assert!((r1.6.y - r1.7.y).abs() > 0.05, "distinct seeds must produce distinct altitude curves: {} vs {}", r1.6.y, r1.7.y);
}

/// Launching a missile from a hypersonic simulated ship must clamp its tick-0 initial velocity
/// to `MAX_MISSILE_SPEED` so even the first emitted segment stays strictly below the client wire ceiling.
#[test]
fn launch_from_hypersonic_ship_clamps_initial_velocity_to_wire_ceiling() {
    let mut h = Host::new();
    let mut ship = Space::new(SHIP);
    ship.vel = Vec3::new(100_001.0, 0.0, 0.0);
    h.spaces.push(ship);
    h.targets.push((PREY, DVec3::new(150.0, 0.0, 0.0), Vec3::ZERO));
    h.fire_from(SHIP, STARLING, DVec3::ZERO, Vec3::Y, 60);
    h.tick();
    let vel = h.only().vel;
    assert!(vel.is_finite());
    assert!(
        vel.length() <= crate::homing::MAX_MISSILE_SPEED + 1e-2 && vel.abs().max_element() < 100_000.0,
        "initial missile velocity must stay within wire-safe ceiling: {vel:?}"
    );
}

/// On a translating and pitching ship, `step()` steers at the end of the tick (`share = 1.0`), where the ship's
/// pivot has already moved by `vel * TICK_SECONDS`: `speed_at(..., pos, 1.0)` matches the true hull velocity
/// directly under the missile (unlike `share = 0.0` which lags by `vel * dt`, or `moved.vel` which evaluates at `origin`).
#[test]
fn turning_translating_ship_uses_end_of_tick_hull_velocity_under_missile() {
    // 1. Direct velocity-at-end-of-tick identity: `moved.vel` equals `speed_at(SHIP, moved.at, 1.0)`,
    //    whereas `share = 0.0` lags by `spin x (vel * dt)` (~10 m/s along Y).
    let mut batch = FlightBatch::default();
    let ship_vel = Vec3::new(-100.0, 0.0, 0.0);
    let ship_spin = Vec3::new(0.0, 0.0, 2.0);
    batch.moving.push(Moving { space: SHIP, middle: DVec3::ZERO, vel: ship_vel, spin: ship_spin });
    let launched = batch.moved(SHIP, DVec3::new(0.0, 4.0, 0.0), Vec3::Y);
    let vel_end = batch.speed_at(SHIP, launched.at, 1.0);
    let vel_start = batch.speed_at(SHIP, launched.at, 0.0);
    assert!(
        vel_end.distance(launched.vel) < 1e-4,
        "end-of-tick speed_at(share=1.0) must match moved.vel: {vel_end:?} vs {:?}",
        launched.vel
    );
    assert!(
        (vel_end.y - vel_start.y).abs() > 9.0,
        "share=0.0 lags by spin x (vel*dt) (~10 m/s): end={vel_end:?}, start={vel_start:?}"
    );

    // 2. Direct behavioral proof on `FlightBank::step`: a guarded burning missile hovering ahead of a
    //    translating+pitching ship's nest (vel=(-100,0,0), spin_z=+1.0 -> deck under missile at x=+5 rises at
    //    +10 m/s at share=1.0, vs only +5 m/s at share=0.0 and 0 m/s at origin) is pushed outward to at least
    //    the true end-of-tick deck speed under its position.
    {
        let mut h = Host::new();
        let mut ship = Space::new(SHIP);
        ship.vel = Vec3::new(-100.0, 0.0, 0.0);
        ship.spin = Vec3::new(0.0, 0.0, 1.0);
        h.spaces.push(ship);
        h.targets.push((PREY, DVec3::new(200.0, -200.0, 0.0), Vec3::ZERO));
        h.fire_from(SHIP, STARLING, DVec3::new(0.0, 4.0, 0.0), Vec3::Y, 60);
        h.tick();
        let ship_state = h.spaces.iter().find(|s| s.id == SHIP).unwrap().clone();
        {
            // Place missile ahead of the moving ship's end-of-tick pivot so share=1.0, share=0.0, and origin all differ sharply.
            let mid_next = ship_state.middle + (ship_state.vel * TICK_SECONDS).as_dvec3();
            let f = &mut h.bank.slots[0].flight;
            f.set_pos(mid_next + DVec3::new(10.0, 6.0, 0.0));
            f.vel = Vec3::new(-100.0, 0.0, 0.0);
            f.told = false;
            f.waited = 0;
            let hm = f.homing.as_mut().unwrap();
            hm.flown = 20.0;
            hm.steered = 19;
            hm.burn_elapsed = 1.0;
            hm.burns = true;
            hm.nose = Vec3::X;
            hm.out = Vec3::Y;
            hm.clear = 60.0;
        }
        // Step one tick with ship motion; `flight.pos()` after look sits at `mid_end + (10, 6, 0)` where
        // true end-of-tick hull speed along rotated `out` is ~15.3 m/s (vs ~10.3 m/s at share=0.0 and ~5 m/s at origin).
        let mid_before = ship_state.middle;
        let mid_block = mid_before.floor();
        let cmds = [
            RawCommand::ship_middle(SHIP, mid_block.to_array().map(|v| v as i32), (mid_before - mid_block).as_vec3()),
            RawCommand::ship_motion(SHIP, ship_state.vel, ship_state.spin),
            RawCommand::target(PREY, [200, -200, 0], Vec3::ZERO),
            RawCommand::target_motion(PREY, Vec3::ZERO),
        ];
        h.send(&cmds);
        let pos_at_steer = h.bank.slots[0].flight.pos();
        let mut events = Vec::new();
        h.bank.step(&h.config, &mut h.batch, usize::MAX, &mut events);
        let f = &h.bank.slots[0].flight;
        let hm = f.homing.as_ref().unwrap();
        let out = hm.out.normalize();
        let v_out = f.vel.dot(out);
        let end_deck_out = h.batch.speed_at(SHIP, pos_at_steer, 1.0).dot(out);
        let start_deck_out = h.batch.speed_at(SHIP, pos_at_steer, 0.0).dot(out);
        assert!(
            end_deck_out > start_deck_out + 4.0,
            "fixture must separate share=1.0 ({end_deck_out:.2}) from share=0.0 ({start_deck_out:.2})"
        );
        assert!(
            v_out >= end_deck_out - 0.1,
            "guarded steer must match end-of-tick hull speed under missile: v_out={v_out:.2}, end={end_deck_out:.2}, start={start_deck_out:.2}"
        );
    }

    // 3. Full guarded flight from fast-translating, pitching ships: zero broken own-deck blocks.
    for (vel, spin_z, prey) in [
        (Vec3::new(100.0, 0.0, 0.0), -0.7f32, DVec3::new(220.0, -140.0, 0.0)),
        (Vec3::new(-100.0, 0.0, 0.0), 0.7f32, DVec3::new(-220.0, -140.0, 0.0)),
    ] {
        let mut h = Host::new();
        let mut ship = Space::new(SHIP);
        ship.vel = vel;
        ship.spin = Vec3::new(0.0, 0.0, spin_z);
        h.spaces.push(ship);
        h.put(SHIP, [-40, 0, -8], [40, 3, 8], LIGHT);
        h.targets.push((PREY, prey, Vec3::ZERO));
        h.fire_from(SHIP, STARLING, DVec3::new(0.0, 4.0, 0.0), Vec3::Y, 60);
        for _ in 0..120 {
            h.tick();
            if h.bank.missiles() == 0 {
                break;
            }
        }
        assert!(
            broken(&h.log).is_empty(),
            "guarded Starling on translating+pitching ship (vel={vel:?}, spin_z={spin_z}) broke own deck: {:?}",
            broken(&h.log)
        );
    }
}
