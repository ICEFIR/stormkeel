use super::*;
use crate::WorldSim;

const GROUND: u32 = 1;
/// Shields and ships share one row of numbers.
const SHIP: u32 = 9000;
const AP: u32 = 0;
const EMP: u32 = 5;
const HOME: [i32; 3] = [0; 3];
const M: Vec3 = MIDDLE;

fn header(w: &WorldSim, count: usize, flags: u32) -> StepInputHeader {
    StepInputHeader { abi_version: ABI_VERSION, _pad0: 0, tick: w.tick + 1, dt_seconds: 0.05, command_count: count as u32, flags, _reserved: 0 }
}

/// Runs the commands and then lets this many seconds pass; with 0 no time passes at all.
fn run(w: &mut WorldSim, seconds: f32, commands: &[RawCommand]) -> Vec<RawEvent> {
    let (mut seen, ticks) = (vec![], (seconds * 20.0).round() as usize);
    for n in 0..ticks.max(1) {
        let commands = if n == 0 { commands } else { &[] };
        w.step_with_commands(header(w, commands.len(), if ticks == 0 { FLAG_COMMANDS_ONLY } else { 0 }), commands);
        seen.extend_from_slice(w.last_facts());
        seen.extend_from_slice(w.last_events());
    }
    seen
}

fn placed(id: u32, space: u32, block: [i32; 3], kind: u32) -> Vec<RawCommand> {
    vec![RawCommand::shield_place(id, space, space == SHIP, block, kind), RawCommand::shield_restore(id, 1.0, 0.0, 0.0, false), RawCommand::shield_power(id, 1.0)]
}

/// One shot that may meet each of these shields, on these ways.
fn shot(tag: u32, kind: u32, damage: f32, paths: &[(u32, Vec3, Vec3)]) -> Vec<RawCommand> {
    let mut all = vec![RawCommand::shot(tag, kind, damage, 0, 1.0)];
    all.extend(paths.iter().map(|&(id, from, to)| RawCommand::shot_path(id, from, to)));
    all
}

fn at(x: f32) -> Vec3 {
    M + Vec3::X * x
}

fn hit(id: u32, damage: f32) -> Vec<RawCommand> {
    shot(9, AP, damage, &[(id, at(-20.0), at(-1.0))])
}

fn share(w: &WorldSim, id: u32) -> f32 {
    w.shields.placed.iter().find(|s| s.id == id).unwrap().volume.integrity_fraction()
}

/// Tag, shield and flags of every hit.
/// Of each hit the shot, the shield, and whether it bounced or broke it; not how heavy it was.
fn hits(events: &[RawEvent]) -> Vec<(u32, u32, u32)> {
    events.iter().filter(|e| e.opcode == EVT_SHIELD_HIT).map(|e| (e.tag_or_bloc, e.primary_u64 as u32, (e.primary_u64 >> 32) as u32 & 0xFF)).collect()
}

fn steps(events: &[RawEvent]) -> Vec<(u32, u32)> {
    events.iter().filter(|e| e.opcode == EVT_SHIELD_STATE).map(|e| (e.tag_or_bloc, e.primary_u64 as u32)).collect()
}

fn one_shield() -> WorldSim {
    let mut w = WorldSim::new();
    run(&mut w, 0.0, &placed(1, GROUND, HOME, 0));
    w
}

#[test]
fn it_drains_waits_recharges_breaks_and_comes_back() {
    let mut w = one_shield();
    assert_eq!(hits(&run(&mut w, 0.0, &hit(1, 300.0))), [(9, 1, 0)]);
    assert!((share(&w, 1) - 0.5).abs() < 1e-5);
    run(&mut w, 2.95, &[]);
    assert!((share(&w, 1) - 0.5).abs() < 1e-5, "it must wait first");
    run(&mut w, 5.05, &[]);
    assert!((share(&w, 1) - 0.5 - 5.0 * 22.0 / 600.0).abs() < 0.01, "{}", share(&w, 1));

    let events = run(&mut w, 0.0, &hit(1, 1e6));
    assert_eq!(hits(&events), [(9, 1, 4)], "the shot that breaks it is stopped");
    assert_eq!(steps(&events), [(1, u32::from(STEP_BROKEN))]);
    assert_eq!(hits(&run(&mut w, 0.0, &hit(1, 1.0))), [], "a broken shield stops nothing");
    run(&mut w, 5.9, &[]);
    assert_eq!(share(&w, 1), 0.0);
    run(&mut w, 0.2, &[]);
    assert!((share(&w, 1) - 0.35).abs() < 0.02, "{}", share(&w, 1));
    run(&mut w, 60.0, &[]);
    assert_eq!(share(&w, 1), 1.0);
}

#[test]
fn without_power_it_fades_and_stays_broken() {
    let mut w = one_shield();
    run(&mut w, 10.0, &[RawCommand::shield_power(1, 0.0)]);
    assert!((share(&w, 1) - 0.8).abs() < 0.01);
    run(&mut w, 60.0, &[]);
    assert_eq!(share(&w, 1), 0.0);
    assert_eq!(hits(&run(&mut w, 0.0, &hit(1, 1.0))), [], "an empty shield stops nothing");
    run(&mut w, 0.0, &[RawCommand::shield_restore(1, 0.0, 0.0, 6.0, true)]);
    run(&mut w, 30.0, &[]);
    assert_eq!(w.shields.placed[0].volume.state, ShieldState::OverloadedCooldown);
    run(&mut w, 0.1, &[RawCommand::shield_power(1, 0.5)]);
    assert_eq!(w.shields.placed[0].volume.state, ShieldState::Active);
}

#[test]
fn shots_from_inside_go_out_and_those_that_miss_do_nothing() {
    let mut w = one_shield();
    let up = Vec3::Y * 8.0;
    for (from, to) in [(at(-1.0), at(-20.0)), (at(-1.0), at(3.0)), (at(-7.45), at(-20.0)), (at(-7.45), at(5.0)), (at(-20.0), at(-8.0)), (at(-8.0), at(-20.0)), (at(-7.5), at(-9.0)), (at(-20.0) + up, at(20.0) + up), (at(-20.0), at(-20.0))] {
        assert_eq!(hits(&run(&mut w, 0.0, &shot(9, AP, 50.0, &[(1, from, to)]))), [], "{from} to {to}");
    }
    // A shot that was last seen exactly on the surface has not slipped in.
    assert_eq!(hits(&run(&mut w, 0.0, &shot(9, AP, 50.0, &[(1, at(-7.5), at(-1.0))]))), [(9, 1, 0)]);
}

#[test]
fn very_long_ways_are_exact_too() {
    let mut w = one_shield();
    for (height, hit) in [(0.0, true), (7.49, true), (7.51, false), (8.0, false)] {
        let h = Vec3::Y * height;
        assert_eq!(hits(&run(&mut w, 0.0, &shot(9, AP, 1.0, &[(1, at(-1e5) + h, at(1e5) + h)]))).len(), usize::from(hit), "height {height}");
    }
}

/// Blocker 1: the same flight seen from three shields, two spaces, in every order.
#[test]
fn a_shot_pays_once_at_the_earliest_shield_wherever_it_belongs() {
    let paths = [(1, at(-20.0), at(4.0)), (2, at(-12.0), at(12.0)), (3, at(-16.0), at(8.0))]; // 2 comes first, then 3, then 1
    for order in [[0, 1, 2], [2, 1, 0], [1, 0, 2]] {
        let mut w = WorldSim::new();
        run(&mut w, 0.0, &[placed(1, GROUND, HOME, 0), placed(2, SHIP, HOME, 1), placed(3, GROUND, HOME, 0)].concat());
        assert_eq!(hits(&run(&mut w, 0.0, &shot(4, AP, 60.0, &order.map(|i| paths[i])))), [(4, 2, 0)], "{order:?}");
        assert!(share(&w, 1) == 1.0 && share(&w, 3) == 1.0 && share(&w, 2) < 1.0);
    }
    // Two at once: the lower number, whatever the order.
    for order in [[1, 2], [2, 1]] {
        let mut w = WorldSim::new();
        run(&mut w, 0.0, &[placed(1, GROUND, HOME, 0), placed(2, SHIP, HOME, 0)].concat());
        assert_eq!(hits(&run(&mut w, 0.0, &shot(4, AP, 60.0, &order.map(|id| (id, at(-20.0), at(0.0)))))), [(4, 1, 0)]);
    }
}

#[test]
fn each_shot_meets_what_the_one_before_left() {
    let mut w = one_shield();
    let volley: Vec<_> = (0..4).flat_map(|tag| shot(tag, AP, 250.0, &[(1, at(-20.0), at(0.0))])).collect();
    assert_eq!(hits(&run(&mut w, 0.0, &volley)), [(0, 1, 0), (1, 1, 0), (2, 1, 4)], "the fourth flies through");
}

/// A long way may lead past more shields than one batch holds. The nearest wins wherever it stands in the line.
#[test]
fn a_shot_with_many_paths_goes_on_in_the_next_batch() {
    let paths: Vec<_> = (1..=9).map(|id| RawCommand::shot_path(id, at(-20.0 - id as f32), at(4.0 - id as f32))).collect(); // 1 is the nearest
    for nearest_last in [false, true] {
        let mut w = WorldSim::new();
        run(&mut w, 0.0, &(1..=9).flat_map(|id| placed(id, GROUND, HOME, 0)).collect::<Vec<_>>());
        let line: Vec<_> = if nearest_last { paths.iter().rev().copied().collect() } else { paths.clone() };
        let mut seen = vec![];
        for (n, some) in line.chunks(2).enumerate() {
            let mut batch = if n == 0 { vec![RawCommand::shot(0, AP, 60.0, 0, 1.0)] } else { vec![] };
            batch.extend(some);
            if n < 4 {
                batch.push(RawCommand::shot_hold());
            } else {
                batch.extend(shot(1, AP, 60.0, &[(9, at(-20.0), at(4.0))]));
            }
            seen.push(hits(&run(&mut w, 0.0, &batch)));
        }
        assert_eq!(seen, [vec![], vec![], vec![], vec![], vec![(0, 1, 0), (1, 9, 0)]], "nearest last: {nearest_last}");
    }
    // If nothing follows it lands with the next batch, whatever that is.
    let mut w = one_shield();
    run(&mut w, 0.0, &[RawCommand::shot(5, AP, 60.0, 0, 1.0), RawCommand::shot_path(1, at(-20.0), at(0.0)), RawCommand::shot_hold()]);
    assert_eq!(hits(&run(&mut w, 0.0, &[])), [(5, 1, 0)]);
}

/// The way of a shield that turns with its ship comes in pieces, and the times of all are on one scale.
#[test]
fn a_flight_in_pieces_is_met_in_the_right_one() {
    let mut w = WorldSim::new();
    run(&mut w, 0.0, &[placed(1, SHIP, HOME, 0), placed(2, GROUND, HOME, 0)].concat());
    let flight = |limit: f32| [
        RawCommand::shot(4, AP, 5.0, 0, limit), RawCommand::shot_part(0.5, 1.0), RawCommand::shot_path(1, at(-9.0), at(-6.0)), // in at 0.75
        RawCommand::shot_part(0.0, 0.5), RawCommand::shot_path(1, at(-20.0), at(-9.0)),
        RawCommand::shot_part(0.0, 1.0), RawCommand::shot_path(2, at(-15.5), at(-5.5)), // in at 0.8
    ];
    let events = run(&mut w, 0.0, &flight(1.0));
    assert_eq!(hits(&events), [(4, 1, 0)]);
    assert_eq!(f32::from_bits(events[0].d), 0.75);
    assert_eq!(hits(&run(&mut w, 0.0, &flight(0.7))), []);
}

/// Blocker 2: a wall before the shield stops the shot first.
#[test]
fn a_shot_that_something_else_stops_first_costs_nothing() {
    let mut w = one_shield();
    let path = RawCommand::shot_path(1, at(-10.0), at(-6.0)); // it would enter at 62.5% of the way
    for (limit, hit) in [(0.25, false), (0.62, false), (0.63, true), (1.0, true)] {
        assert_eq!(hits(&run(&mut w, 0.0, &[RawCommand::shot(9, AP, 5.0, 0, limit), path])).len(), usize::from(hit), "stopped at {limit}");
    }
}

/// Blocker 3: what changed is known to every hit of the same batch.
#[test]
fn changes_count_before_the_hits_of_their_batch() {
    let mut w = one_shield();
    let paths = [(1, at(-20.0), at(4.0)), (2, at(-20.0), at(4.0))];
    let mut batch = vec![RawCommand::shield_remove(1)];
    batch.extend(placed(2, GROUND, HOME, 0));
    batch.push(RawCommand::shield_helper(5, GROUND, false, HOME, 0.5));
    batch.extend(shot(4, AP, 60.0, &paths));
    assert_eq!(hits(&run(&mut w, 0.0, &batch)), [(4, 2, 0)], "the removed one is gone, the new one stands");
    assert_eq!(w.shields.placed[0].volume.bonus, 0.5);
    let blast = [RawCommand::shield_remove(2), RawCommand::blast(6, 8.0, 80.0, 0), RawCommand::blast_at(2, at(9.0)), RawCommand::blast_at(1, at(9.0))];
    assert_eq!(hits(&run(&mut w, 0.0, &blast)), []);
}

/// Blocker 4: facts are never cut, news wait.
#[test]
fn every_hit_is_answered_and_news_wait_for_room() {
    let mut w = WorldSim::new();
    let all = 1..=MAX_SHIELDS as u32;
    let mut commands: Vec<_> = all.clone().flat_map(|id| placed(id, GROUND, [id as i32 * 20, 0, 0], 0)).collect();
    commands.push(RawCommand::shield_place(9999, GROUND, false, HOME, 0));
    w.set_event_room(100);
    let events = run(&mut w, 0.0, &commands);
    let refused: Vec<_> = events.iter().filter(|e| e.opcode == EVT_SHIELD_REFUSED).map(|e| (e.tag_or_bloc, e.a)).collect();
    assert_eq!((w.shields.placed.len(), refused), (MAX_SHIELDS, vec![(9999, 0)]));
    assert_eq!(steps(&events).len(), 99, "as many as there is room beside the refusal");

    let mut blast = vec![RawCommand::blast(6, 8.0, 80.0, 0)];
    blast.extend(all.clone().map(|id| RawCommand::blast_at(id, at(9.0))));
    let events = run(&mut w, 0.0, &blast);
    assert_eq!((hits(&events).len(), steps(&events).len()), (MAX_SHIELDS, 0), "4096 hits, though there is only room for 100");

    w.set_event_room(2000);
    let mut told = std::collections::BTreeMap::new();
    for _ in 0..12 {
        told.extend(steps(&run(&mut w, 0.0, &[])));
    }
    assert_eq!(told.len(), MAX_SHIELDS, "nobody is forgotten");
}

/// Blocker 6: the mirror holds what the steps hide.
#[test]
fn the_mirror_is_exact_where_a_step_is_not() {
    let mut w = WorldSim::new();
    run(&mut w, 0.0, &[placed(3, GROUND, HOME, 0), placed(8, SHIP, HOME, 0)].concat());
    assert_eq!(steps(&run(&mut w, 0.0, &hit(8, 4.0))), [], "too little to see");
    let mut mirror = vec![0; w.shields.mirror_bytes()];
    w.shields.mirror(&mut mirror);
    let word = |m: &[u8], i: usize| u32::from_le_bytes(m[i * 4..i * 4 + 4].try_into().unwrap());
    let entry = |m: &[u8], n: usize| {
        let [strength, full, quiet, overload] = std::array::from_fn(|i| f32::from_bits(word(m, 3 + n * 6 + i)));
        (word(m, 2 + n * 6), strength, full, quiet, overload, word(m, 7 + n * 6))
    };
    assert_eq!((word(&mirror, 0), entry(&mirror, 0)), (2, (3, 600.0, 600.0, 0.0, 0.0, 0)));
    assert_eq!(entry(&mirror, 1), (8, 596.0, 600.0, 3.0, 0.0, 0));

    // Saved and set again it goes on as if nothing had happened.
    let mut twin = WorldSim::new();
    let (_, strength, full, quiet, overload, _) = entry(&mirror, 1);
    run(&mut twin, 0.0, &[RawCommand::shield_place(8, SHIP, true, HOME, 0), RawCommand::shield_restore_exact(8, strength, full, quiet, overload, false), RawCommand::shield_power(8, 1.0)]);
    for w in [&mut w, &mut twin] {
        run(w, 3.05, &[]);
    }
    let (a, b) = (&w.shields.placed[1].volume, &twin.shields.placed[0].volume);
    assert_eq!((a.integrity, a.quiet_timer), (b.integrity, b.quiet_timer), "to the last digit");

    w.shield_batch([RawCommand::blast(1, 8.0, 1e6, 0), RawCommand::blast_at(8, at(9.0))].into_iter());
    w.shields.mirror_hits(w.last_facts(), &mut mirror);
    assert_eq!(entry(&mirror, 1), (8, 0.0, 600.0, 3.0, 6.0, 1));
    assert_eq!(entry(&mirror, 0), (3, 600.0, 600.0, 0.0, 0.0, 0));
}

/// With 20 left, a hit of 20 breaks it. As a share of 600 it came back as 20.000002, held, and swallowed one shot more.
#[test]
fn a_saved_shield_breaks_at_the_very_same_hit() {
    for left in [20.0, 0.1, 7.3, 33.333, 599.99994] {
        let mut w = one_shield();
        run(&mut w, 0.0, &[RawCommand::shield_restore_exact(1, left, 600.0, 0.0, 0.0, false)]);
        let volume = &w.shields.placed[0].volume;
        assert_eq!((volume.integrity, volume.max_integrity), (left, 600.0));
        // Another crystal of the same full strength is no reason to reckon either.
        run(&mut w, 0.0, &[RawCommand::shield_tune(1, 0)]);
        let two = [1, 2].map(|tag| shot(tag, AP, left, &[(1, at(-20.0), at(-1.0))])).concat();
        assert_eq!(hits(&run(&mut w, 0.0, &two)), [(1, 1, 4)], "{left}: the first breaks it, the second meets nothing");
    }
    let mut w = one_shield();
    run(&mut w, 0.0, &[RawCommand::shield_restore_exact(1, 100.0, 400.0, 0.0, 0.0, false)]);
    assert_eq!(w.shields.placed[0].volume.integrity, 150.0, "a quarter stays a quarter if its full strength was changed");
}

/// Blocker 7: an explosion does not touch the rest of the world, and comes out the same as in a full batch.
#[test]
fn the_narrow_way_gives_the_same_as_a_full_batch() {
    let mut full = WorldSim::new();
    let mut narrow = WorldSim::new();
    let setup = [placed(1, GROUND, HOME, 0), placed(2, GROUND, [30, 0, 0], 3)].concat();
    let blast = [RawCommand::blast(6, 40.0, 20.0, IN_HALF_HEARTS), RawCommand::blast_at(1, at(9.0)), RawCommand::blast_at(2, at(-21.0))];
    run(&mut full, 0.0, &setup);
    assert!(narrow.shield_batch(setup.iter().copied()), "shields came");
    let ticks = narrow.tick;
    for _ in 0..5 {
        run(&mut full, 0.0, &blast);
        assert!(!narrow.shield_batch(blast.iter().copied()));
        assert_eq!(hits(narrow.last_facts()), [(6, 1, 0), (6, 2, 0)]);
        assert_eq!(full.last_facts(), narrow.last_facts());
    }
    assert_eq!(narrow.tick, ticks);
    assert_eq!((share(&full, 1), share(&full, 2)), (share(&narrow, 1), share(&narrow, 2)));
}

#[test]
fn a_blast_weakens_with_distance_and_spares_the_shield_around_it() {
    let mut w = WorldSim::new();
    run(&mut w, 0.0, &[placed(1, GROUND, HOME, 0), placed(2, GROUND, HOME, 0), placed(3, GROUND, HOME, 0), placed(4, SHIP, HOME, 0)].concat());
    let batch = [RawCommand::blast(9, 16.0, 200.0, 0), RawCommand::blast_at(1, at(9.0)), RawCommand::blast_at(2, at(20.0)), RawCommand::blast_at(3, at(7.4)), RawCommand::blast_at(4, at(23.6))];
    assert_eq!(hits(&run(&mut w, 0.0, &batch)), [(9, 1, 0), (9, 2, 0)]);
    assert!(share(&w, 1) < share(&w, 2) && share(&w, 2) < 1.0 && share(&w, 3) == 1.0 && share(&w, 4) == 1.0);
}

#[test]
fn a_glancing_shot_bounces_off_gold() {
    let mut w = WorldSim::new();
    run(&mut w, 0.0, &placed(1, SHIP, HOME, 1));
    let high = Vec3::Y * 7.0;
    assert_eq!(hits(&run(&mut w, 0.0, &shot(9, AP, 50.0, &[(1, at(-20.0) + high, at(20.0) + high)]))), [(9, 1, 1)]);
    assert_eq!(hits(&run(&mut w, 0.0, &hit(1, 50.0))), [(9, 1, 0)]);
}

#[test]
fn helpers_add_up_to_a_limit_on_their_own_ship_or_near_by() {
    let mut w = WorldSim::new();
    // At the border of the world a 32-bit fraction knows only whole blocks.
    let (near, far) = ([29_999_983, -61, -29_999_000], [29_999_583, -61, -29_999_000]);
    run(&mut w, 0.0, &[placed(1, GROUND, near, 0), placed(2, GROUND, far, 0), placed(3, SHIP, near, 0), placed(4, SHIP, far, 0)].concat());
    let help = |id, space, x, bonus| RawCommand::shield_helper(id, space, space == SHIP, [near[0] + x, near[1], near[2]], bonus);
    let bonuses = |w: &WorldSim| w.shields.placed.iter().map(|s| s.volume.bonus).collect::<Vec<_>>();
    run(&mut w, 0.0, &[help(10, GROUND, 16, 0.25), help(11, SHIP, 1, 0.5), help(15, GROUND, 17, 0.5)]);
    assert_eq!(bonuses(&w), [0.25, 0.0, 0.5, 0.5]);
    run(&mut w, 0.0, &[help(12, SHIP, 1, 0.25), help(13, GROUND, 1, 900.0)]);
    assert_eq!(bonuses(&w), [1.0, 0.0, 0.75, 0.75]);
    // It is a bonus: nobody can use it against a shield.
    run(&mut w, 0.0, &[help(12, SHIP, 1, -5.0), help(14, SHIP, 1, f32::NAN)]);
    assert_eq!(bonuses(&w), [1.0, 0.0, 0.75, 0.75]);
    run(&mut w, 0.0, &[help(12, SHIP, 1, 0.0), help(13, GROUND, 1, 0.0)]);
    assert_eq!(bonuses(&w), [0.25, 0.0, 0.5, 0.5]);
    run(&mut w, 2.0, &[RawCommand::shield_restore(4, 0.5, 0.0, 0.0, false), RawCommand::shield_restore(2, 0.5, 0.0, 0.0, false)]);
    assert!(((share(&w, 4) - 0.5) / (share(&w, 2) - 0.5) - 1.5).abs() < 0.01);
}

#[test]
fn neither_a_new_projector_nor_another_crystal_repairs_a_shield() {
    let mut w = WorldSim::new();
    run(&mut w, 0.0, &[RawCommand::shield_place(1, GROUND, false, HOME, 0)]);
    assert_eq!(share(&w, 1), 0.0);
    run(&mut w, 0.0, &[RawCommand::shield_restore(1, 0.4, 2.0, 0.0, false), RawCommand::shield_tune(1, 4)]);
    assert!((share(&w, 1) - 0.4).abs() < 1e-5);
    assert_eq!((w.shields.placed[0].volume.field_type, w.shields.placed[0].volume.quiet_timer), (ShieldFieldType::FaradayWard, 2.0));
    run(&mut w, 0.0, &hit(1, 1e6));
    run(&mut w, 0.0, &[RawCommand::shield_tune(1, 0)]);
    assert_eq!(w.shields.placed[0].volume.state, ShieldState::OverloadedCooldown);
}

/// Our own rounds ask the bank themselves. They must fare just as an arrow would.
#[test]
fn a_round_of_our_own_fares_as_a_shot_does() {
    let (from, to) = (Vec3::new(-20.0, 5.0, 0.0), Vec3::new(4.0, 5.0, 0.0));
    let by_command = |w: &mut WorldSim, kind: u32, damage: f32| {
        run(w, 0.0, &shot(4, kind, damage, &[(1, M + from, M + to)]));
        w.last_facts().first().copied()
    };
    let by_round = |w: &mut WorldSim, kind: DamageKind, damage: f32| {
        let mut facts = vec![];
        let mut batch = ShieldBatch::new(&w.balance.shields, &mut facts, None, Vec::new());
        let hit = w.shields.entry(1, from, to, &mut Ships::default()).and_then(|entry| w.shields.take(&entry, kind, damage, 4, &mut batch));
        assert_eq!(hit.is_some_and(|h| h.absorbed), !facts.is_empty(), "each hit is told");
        facts.first().copied()
    };
    let (mut one, mut two) = (WorldSim::new(), WorldSim::new());
    for w in [&mut one, &mut two] {
        run(w, 0.0, &placed(1, GROUND, HOME, 1)); // gold, off which much bounces
    }
    for (code, damage) in [(0, 20.0), (1, 50.0), (EMP, 60.0), (0, 400.0), (0, 400.0), (0, 400.0)] {
        let (a, b) = (by_command(&mut one, code, damage), by_round(&mut two, DamageKind::from_u8(code as u8).unwrap(), damage));
        assert_eq!(a.map(|e| (e.primary_u64 | 8 << 32, e.a, e.b, e.c, e.d)), b.map(|e| (e.primary_u64, e.a, e.b, e.c, e.d)));
        assert!(b.is_none_or(|e| e.tag_or_bloc == 4));
        assert_eq!(share(&one, 1), share(&two, 1));
    }
    assert_eq!(share(&two, 1), 0.0, "it broke");
    assert_eq!(two.shields.entry(1, from, to, &mut Ships::default()), None, "a broken one lets everything through");
}

#[test]
fn a_way_comes_in_at_the_surface_and_who_is_inside_goes_out() {
    let w = one_shield();
    let entry = w.shields.entry(1, Vec3::X * -17.5, Vec3::X * 2.5, &mut Ships::default()).unwrap();
    assert_eq!((entry.share, entry.point, entry.angle_deg), (0.5, Vec3::X * -7.5, 0.0));
    let slanted = w.shields.entry(1, Vec3::new(-20.0, 5.0, 0.0), Vec3::new(4.0, 5.0, 0.0), &mut Ships::default()).unwrap();
    assert!((slanted.point.length() - 7.5).abs() < 1e-4 && (slanted.angle_deg - (5.0_f32 / 7.5).asin().to_degrees()).abs() < 0.01, "{slanted:?}");
    assert_eq!(w.shields.entry(1, Vec3::X * -3.0, Vec3::X * -20.0, &mut Ships::default()), None);
    assert_eq!(w.shields.entry(1, Vec3::X * -20.0, Vec3::X * -8.0, &mut Ships::default()), None);
    assert_eq!(w.shields.entry(77, Vec3::X * -20.0, Vec3::ZERO, &mut Ships::default()), None, "there is no such shield");
}

#[test]
fn news_comes_only_when_a_shield_looks_different() {
    let mut w = WorldSim::new();
    assert_eq!(steps(&run(&mut w, 0.0, &placed(1, GROUND, HOME, 0))), [(1, 32)]);
    assert!(steps(&run(&mut w, 10.0, &[])).is_empty());
    let events = run(&mut w, 60.0, &[RawCommand::shield_restore(1, 0.0, 0.0, 0.0, false)]);
    assert_eq!(steps(&events).len(), 33, "empty and each of the 32 steps once");
    run(&mut w, 0.0, &[RawCommand::shields_clear()]);
    assert!(w.shields.placed.is_empty() && w.shields.helpers.is_empty());
}

#[test]
fn minecraft_damage_is_counted_in_its_own_unit() {
    let mut w = one_shield();
    run(&mut w, 0.0, &[RawCommand::shot(9, AP, 10.0, IN_HALF_HEARTS, 1.0), RawCommand::shot_path(1, at(-20.0), at(0.0))]);
    assert!((share(&w, 1) - (1.0 - 40.0 / 600.0)).abs() < 1e-5);
}

/// Its maker says how large and strong a shield is, also after another crystal; a maker nobody knows makes none.
#[test]
fn each_maker_has_a_shield_of_its_own() {
    let mut w = WorldSim::new();
    let place = |id| RawCommand::shield_place(id, GROUND, false, HOME, 0);
    run(&mut w, 0.0, &[place(1).made_by(SHIELD_MAKER_PROJECTOR), place(2).made_by(SHIELD_MAKER_FIORWING), place(3).made_by(7), RawCommand::shield_tune(2, 1), RawCommand::shield_tune(2, 0)]);
    let config = &w.balance.shields;
    let sizes: Vec<_> = w.shields.placed.iter().map(|s| (s.id, s.volume.half, s.volume.max_integrity)).collect();
    let of = |id, maker: &crate::balance::ShieldMakerSpec| (id, Vec3::splat(maker.radius), maker.strength);
    assert_eq!(sizes, [of(1, &config.projector), of(2, &config.fiorwing)]);
    assert_ne!(config.projector.radius, config.fiorwing.radius);
}

#[test]
fn numbers_that_are_none_change_nothing() {
    let mut w = one_shield();
    let before = w.state_hash();
    let nan = Vec3::new(f32::NAN, 0.0, 0.0);
    let bad = [
        RawCommand::shield_place(2, GROUND, false, HOME, 9), RawCommand::shield_restore(1, f32::NAN, 0.0, 0.0, false), RawCommand::shield_power(1, f32::INFINITY),
        RawCommand::shield_tune(1, 300), RawCommand::shield_helper(5, GROUND, false, HOME, f32::NAN), RawCommand::blast(1, 9.0, f32::NAN, 0), RawCommand::blast_at(1, at(9.0)),
        RawCommand::blast(1, 9.0, 9.0, 0), RawCommand::blast_at(1, nan), RawCommand::shot(1, 99, 5.0, 0, 1.0), RawCommand::shot_path(1, at(-20.0), at(0.0)),
        RawCommand::shot(1, AP, 5.0, 0, f32::NAN), RawCommand::shot_path(1, at(-20.0), at(0.0)), RawCommand::shot(1, AP, 5.0, 0, 1.0), RawCommand::shot_path(1, nan, at(0.0)),
        // Paths without a shot and shields that are gone are no fault, only late.
        RawCommand::shield_restore_exact(1, 5.0, 0.0, 0.0, 0.0, false), RawCommand::shot(1, AP, 5.0, 0, 1.0), RawCommand::shot_part(0.5, 0.5), RawCommand::shot_part(f32::NAN, 1.0),
        RawCommand::shield_power(77, 1.0), RawCommand::shot_part(0.0, 1.0), RawCommand::blast_at(77, at(9.0)), RawCommand::shot_path(1, at(-20.0), at(0.0)),
    ];
    let mut head = header(&w, bad.len(), FLAG_COMMANDS_ONLY);
    head.tick = w.tick;
    assert_eq!(w.step_with_commands(head, &bad).nan_sanitized_count, 13);
    assert_eq!((w.state_hash(), w.last_facts().len()), (before, 0));

    // The strongest hit there can be breaks it and leaves only numbers behind.
    run(&mut w, 0.0, &[RawCommand::shot(1, EMP, f32::MAX, IN_HALF_HEARTS, 1.0), RawCommand::shot_path(1, at(-20.0), at(0.0))]);
    assert_eq!(share(&w, 1), 0.0);
    assert!(w.to_snapshot().is_ok());
}

/// The promise is 2 ms on our own machine. GitHub's shared machines are slower and uneven: the shots at sheets take 1.0 to 1.4 ms here and 2.1
/// to 2.2 there. So they get 3 ms, which these shots still break if they become twice as slow.
fn assert_quick(what: &str, micros: f64) {
    let limit = if std::env::var_os("GITHUB_ACTIONS").is_some() { 3000.0 } else { 2000.0 };
    assert!(micros < limit, "{what} took {micros:.0} us, the limit is {limit:.0} us");
}

/// `just sim-soak`: a thousand shields under fire are a small part of a tick, and so are a thousand explosions.
#[test]
#[ignore = "run via `just sim-soak`"]
fn soak_a_thousand_shields() {
    let mut w = WorldSim::new();
    run(&mut w, 0.0, &(1..=1000).flat_map(|id| placed(id, id % 50 + 1, [id as i32 * 20, 0, 0], id % 5)).collect::<Vec<_>>());
    let fire: Vec<_> = (0..200).flat_map(|i| shot(i, AP, 20.0, &std::array::from_fn::<_, 4, _>(|n| (i * 5 + n as u32 + 1, at(-20.0), at(4.0))))).collect();
    let blasts: Vec<[_; 5]> = (0..1000).map(|i| std::array::from_fn(|n| if n == 0 { RawCommand::blast(i, 8.0, 0.5, 0) } else { RawCommand::blast_at((i + n as u32) % 1000 + 1, at(9.0)) })).collect();
    let mut fastest = [f64::INFINITY; 3];
    for _ in 0..200 {
        for (kind, commands) in [&[][..], &fire[..]].into_iter().enumerate() {
            let start = std::time::Instant::now();
            run(&mut w, 0.05, commands);
            fastest[kind] = fastest[kind].min(start.elapsed().as_secs_f64() * 1e6);
        }
        w.shield_batch((1..=1000).map(|id| RawCommand::shield_restore(id, 1.0, 0.0, 0.0, false)));
        let start = std::time::Instant::now();
        let hit: usize = blasts.iter().map(|b| { w.shield_batch(b.iter().copied()); w.last_facts().len() }).sum();
        fastest[2] = fastest[2].min(start.elapsed().as_secs_f64() * 1e6);
        assert_eq!(hit, 4000, "every blast meets four shields");
    }
    println!("1000 shields: {:.0} us a tick at rest, {:.0} us with 200 shots; 1000 blasts at four shields each: {:.0} us", fastest[0], fastest[1], fastest[2]);
    assert_quick("a tick with 200 shots at 1000 shields", fastest[1]);
    assert_quick("1000 blasts at four shields each", fastest[2]);
}

/// `just sim-soak`: a thousand heavy shots that each come at two dwarven ships, some stopped and most calling sheets, stay a small part of a tick.
#[test]
#[ignore = "run via `just sim-soak`"]
fn soak_a_thousand_shots_at_sheets() {
    const SHIPS: u32 = 100;
    let mut w = WorldSim::new();
    let sheets = (1..=SHIPS).flat_map(|id| {
        let oval = RawCommand::shield_oval(id, M, SHEETS);
        placed(id, 1, [id as i32 * 400, 0, 0], 0).into_iter().chain([oval, RawCommand::shield_sheets(id, SHEETS)])
    });
    run(&mut w, 0.0, &sheets.collect::<Vec<_>>());
    let way = Vec3::new(0.0, 0.0, -7.0);
    // Along her side, near and far, so that some come through a sheet in this tick and others would pass through a gap in some of the next.
    let from = |i: u32| M + Vec3::new((i % 37) as f32 * 5.0 - 90.0, (i % 11) as f32 * 4.0 - 20.0, 49.0 + (i % 9) as f32 * 7.0);
    let fire: Vec<_> = (0..1000).flat_map(|i| shot(i, AP, 60.0, &[0, 1].map(|n| (1 + (i + n) % SHIPS, from(i + n), from(i + n) + way)))).collect();
    let mut fastest = f64::INFINITY;
    let (mut stopped, mut moved) = (0, 0);
    for _ in 0..200 {
        w.shield_batch((1..=SHIPS).map(|id| RawCommand::shield_restore(id, 1.0, 0.0, 0.0, false)));
        let start = std::time::Instant::now();
        let events = run(&mut w, 0.05, &fire);
        fastest = fastest.min(start.elapsed().as_secs_f64() * 1e6);
        stopped = hits(&events).len();
        moved = w.shields.placed.iter().map(|s| s.sheets.as_ref().unwrap().pushes.len()).sum();
    }
    println!("1000 heavy shots, each at two of {SHIPS} dwarven ships: {fastest:.0} us a tick, {stopped} stopped, {moved} sheets on their way");
    assert!(stopped > 50 && moved > 50, "{stopped} stopped and {moved} moved prove little");
    assert_quick("a tick with 1000 heavy shots at sheets", fastest);
}

/// A long oval round a ship: shots, blasts and another crystal all meet the same one.
#[test]
fn a_ships_shield_has_the_oval_it_was_given() {
    let mut w = WorldSim::new();
    let (middle, half) = (Vec3::new(10.0, 2.0, 0.5), Vec3::new(40.0, 10.0, 12.0));
    run(&mut w, 0.0, &[placed(1, SHIP, HOME, 0), vec![RawCommand::shield_oval(1, middle, half)]].concat());
    let share_of = |w: &mut WorldSim, from: Vec3, to: Vec3| {
        let facts = run(w, 0.0, &shot(9, AP, 1.0, &[(1, middle + from, middle + to)]));
        facts.iter().find(|f| f.opcode == EVT_SHIELD_HIT).map(|f| f32::from_bits(f.d))
    };
    for _ in 0..2 {
        for from in [Vec3::X * -80.0, Vec3::Z * 24.0, Vec3::Y * 20.0] {
            assert_eq!(share_of(&mut w, from, Vec3::ZERO), Some(0.5), "from {from}");
        }
        let corner = Vec3::new(38.0, 9.0, 0.0);
        assert_eq!(share_of(&mut w, corner * 2.0, corner), None, "an oval has no corners");
        run(&mut w, 0.0, &[RawCommand::shield_tune(1, 1)]); // another crystal, the same oval
    }
    let blast = [RawCommand::blast(6, 8.0, 80.0, 0), RawCommand::blast_at(1, middle + Vec3::X * 45.0), RawCommand::blast_at(1, middle + Vec3::Y * 19.0), RawCommand::blast_at(1, middle)];
    assert_eq!(hits(&run(&mut w, 0.0, &blast)), [(6, 1, 0)], "5 blocks off, 9 above, and inside");

    // Numbers no ship can have change nothing.
    let bad = [Vec3::NAN, Vec3::ZERO, Vec3::X * -5.0, Vec3::splat(1e9)];
    run(&mut w, 0.0, &bad.map(|half| RawCommand::shield_oval(1, middle, half)));
    run(&mut w, 0.0, &[RawCommand::shield_oval(1, Vec3::INFINITY, half), RawCommand::shield_oval(99, middle, half)]);
    assert_eq!((w.shields.placed[0].volume.local_center, w.shields.placed[0].volume.half), (middle, half));
}

/// All projectors of a ship make one oval. Who shoots at her names the ship, and the lowest number that stands takes the hit,
/// whoever has just got a place, was broken in this very batch, or is gone.
#[test]
fn a_ship_is_asked_for_and_her_first_standing_projector_pays() {
    let mut w = WorldSim::new();
    let half = Vec3::new(35.133_04, 10.0, 12.0);
    let make = |id: u32, x: i32| [placed(id, SHIP, [x, 0, 0], 0), vec![RawCommand::shield_oval(id, M - Vec3::X * x as f32, half)]].concat();
    let ship = |tag, damage| shot(tag, AP, damage, &[(SHIP, at(half.x + 10.0), at(half.x - 10.0))]);
    let payers = |facts: &[RawEvent]| hits(facts).iter().map(|h| (h.0, h.1)).collect::<Vec<_>>();
    assert_eq!(payers(&run(&mut w, 0.0, &ship(1, 1.0))), [], "nobody is there");
    // A wing on the same ship has a ball of its own, and another ship is another ship.
    run(&mut w, 0.0, &[RawCommand::shield_place(3, SHIP, true, HOME, 0).made_by(SHIELD_MAKER_FIORWING), RawCommand::shield_restore(3, 1.0, 0.0, 0.0, false)]);
    run(&mut w, 0.0, &[RawCommand::shield_place(4, SHIP + 1, true, HOME, 0), RawCommand::shield_restore(4, 1.0, 0.0, 0.0, false)]);
    assert_eq!(payers(&run(&mut w, 0.0, &ship(1, 1.0))), []);
    // The second gets a place in the batch of the shot, and the first one, which waited longer, in the batch after it.
    assert_eq!(payers(&run(&mut w, 0.0, &[make(20, 30), ship(2, 1.0)].concat())), [(2, 20)]);
    assert_eq!(payers(&run(&mut w, 0.0, &[make(10, -29), ship(3, 1.0)].concat())), [(3, 10)]);
    // The first breaks, and the next shot of the same batch is the second's. Each sees it from its own block, at one moment.
    let facts = run(&mut w, 0.0, &[ship(4, 1e6), ship(5, 1.0)].concat());
    assert_eq!(payers(&facts), [(4, 10), (5, 20)]);
    let hit: Vec<_> = facts.iter().filter(|f| f.opcode == EVT_SHIELD_HIT).map(|f| (f32::from_bits(f.a), f32::from_bits(f.d))).collect();
    assert!((hit[0].0 - (0.5 + half.x + 29.0)).abs() < 1e-4 && (hit[1].0 - (0.5 + half.x - 30.0)).abs() < 1e-4, "{hit:?}");
    assert_eq!(hit[0].1, hit[1].1);
    // An explosion costs one of them, and so does the next.
    run(&mut w, 0.0, &[RawCommand::shield_restore(10, 1.0, 0.0, 0.0, false)]);
    let blast = |damage| [RawCommand::blast(6, 8.0, damage, 0), RawCommand::blast_at(SHIP, at(half.x + 1.0))];
    assert_eq!(payers(&run(&mut w, 0.0, &[blast(1e6), blast(1.0)].concat())), [(6, 10), (6, 20)]);
    assert_eq!(payers(&run(&mut w, 0.0, &[vec![RawCommand::shield_remove(20)], ship(7, 1.0)].concat())), [], "one is gone and one broken");
}

/// Half the lengths of the body that the sheets of the Mountainmover make.
const SHEETS: Vec3 = Vec3::new(112.0, 35.25, 43.5);

/// The Mountainmover with her sheets.
fn dwarven_ship() -> WorldSim {
    let mut w = WorldSim::new();
    let mut commands = placed(1, SHIP, HOME, 0);
    commands.push(RawCommand::shield_oval(1, M, SHEETS));
    commands.push(RawCommand::shield_sheets(1, SHEETS));
    run(&mut w, 0.0, &commands);
    w
}

/// A shot flies at the ship, 7 blocks in each tick, until it is stopped. Says where every sheet was told to go, and whether it was.
fn fly_at(w: &mut WorldSim, damage: f32, from: Vec3, ticks: usize) -> (Vec<(u32, [f32; 2])>, bool) {
    let (mut at, way, mut told) = (from, Vec3::new(0.0, 0.0, -7.0), vec![]);
    for _ in 0..ticks {
        let events = run(w, 0.05, &shot(4, AP, damage, &[(SHIP, at, at + way)]));
        told.extend(events.iter().filter(|e| e.opcode == EVT_SHIELD_SHEET).map(|e| (e.primary_u64 as u32 & 0xFF, [e.a, e.b].map(f32::from_bits))));
        if !hits(&events).is_empty() {
            return (told, true);
        }
        at += way;
    }
    (told, false)
}

/// Before the gap between the sheet along her side and the next one towards the bow.
const GAP_FAR: Vec3 = Vec3::new(50.5, 0.5, 115.0);

#[test]
fn only_a_heavy_shot_makes_a_sheet_come() {
    let mut w = dwarven_ship();
    assert_eq!(fly_at(&mut w, 28.0, GAP_FAR, 20), (vec![], false), "an arrow goes through the gap");
    assert_eq!(share(&w, 1), 1.0);
    let (told, stopped) = fly_at(&mut w, 60.0, GAP_FAR, 20);
    assert!(stopped && told.len() == 1 && told[0].1[0].abs() > 2.0, "{told:?}");
    assert!((share(&w, 1) - 540.0 / 600.0).abs() < 1e-4, "it pays from the one pool of strength");
    // Then it goes home, and the caller hears of it.
    let events = run(&mut w, 5.0, &[]);
    let home: Vec<_> = events.iter().filter(|e| e.opcode == EVT_SHIELD_SHEET).map(|e| (e.primary_u64 as u32, e.a, e.b)).collect();
    assert_eq!(home, [(told[0].0, 0, 0)]);
    assert!(w.shields.placed[0].sheets.as_ref().unwrap().pushes.is_empty());
}

/// The caller moves its own copy after the events of each step of time. Batches that only bring commands come in between and move nothing.
#[test]
fn the_caller_knows_where_the_sheets_are_whatever_batches_come() {
    let mut w = dwarven_ship();
    let mut heard = std::collections::BTreeMap::new();
    let (mut most, mut at) = (0.0_f32, GAP_FAR);
    for n in 0..300 {
        let commands = if n % 60 < 15 { shot(4, AP, 60.0, &[(SHIP, at, at - Vec3::Z * 7.0)]) } else { vec![] };
        at = if n % 60 < 15 { at - Vec3::Z * 7.0 } else { GAP_FAR };
        let time = n % 3 != 1; // the others bring only commands
        for e in run(&mut w, if time { 0.05 } else { 0.0 }, &commands).iter().filter(|e| e.opcode == EVT_SHIELD_SHEET) {
            heard.insert(e.primary_u64 as u8, ([e.c, e.d].map(f32::from_bits), [e.a, e.b].map(f32::from_bits), e.primary_u64 & 256 != 0));
        }
        if time {
            heard.values_mut().for_each(|(now, goal, hurries)| *now = crate::shield_sheets::moved(*now, *goal, *hurries));
        }
        let sheets = w.shields.placed[0].sheets.as_ref().unwrap();
        for (sheet, (now, ..)) in &heard {
            let is = sheets.pushes.iter().find(|p| p.sheet == *sheet).map_or([0.0; 2], |p| p.now);
            assert_eq!(*now, is, "sheet {sheet} after batch {n}");
            most = most.max(is[0].abs());
        }
    }
    assert!(most > 2.0, "one had to come");
}

#[test]
fn an_arrow_is_stopped_by_a_sheet_in_its_way() {
    let mut w = dwarven_ship();
    assert_eq!(fly_at(&mut w, 28.0, GAP_FAR - Vec3::X * 30.0, 20), (vec![], true));
}

/// The one who holds the shield is broken by the shot before: the next projector has sheets of its own, all in their places.
#[test]
fn the_sheets_belong_to_the_projector_that_holds() {
    let mut w = dwarven_ship();
    let mut second = placed(2, SHIP, [3, 0, 0], 0);
    second.push(RawCommand::shield_oval(2, M, SHEETS));
    second.push(RawCommand::shield_sheets(2, SHEETS));
    run(&mut w, 0.0, &second);
    assert!(fly_at(&mut w, 900.0, GAP_FAR, 20).1);
    let (told, stopped) = fly_at(&mut w, 100.0, GAP_FAR, 20);
    assert!(stopped && !told.is_empty());
    assert_eq!((share(&w, 1), share(&w, 2)), (0.0, 500.0 / 600.0));
}

/// A second ship lies behind the first, and the way of the shot goes on through her gap.
#[test]
fn a_shot_that_is_stopped_calls_no_sheet_behind() {
    let behind = SHIP + 1;
    for first_stops in [true, false] {
        let mut w = dwarven_ship();
        let mut second = placed(2, SHIP, HOME, 0);
        second[0] = RawCommand::shield_place(2, behind, true, HOME, 0);
        second.push(RawCommand::shield_oval(2, M, SHEETS));
        second.push(RawCommand::shield_sheets(2, SHEETS));
        run(&mut w, 0.0, &second);
        let way = Vec3::new(0.0, 0.0, -7.0);
        // Seen from the first it goes through the sheet along her side, or far over her.
        let seen = if first_stops { Vec3::new(20.5, 0.5, 46.0) } else { Vec3::new(20.5, 300.0, 46.0) };
        let events = run(&mut w, 0.0, &shot(4, AP, 60.0, &[(behind, GAP_FAR - Vec3::Z * 14.0, GAP_FAR - Vec3::Z * 14.0 + way), (SHIP, seen, seen + way)]));
        assert_eq!(hits(&events).len(), usize::from(first_stops));
        assert_eq!(w.shields.placed[1].sheets.as_ref().unwrap().pushes.is_empty(), first_stops);
    }
}

/// The caller lights the sheet and turns the arrow away from it, so it must not guess which one it was.
#[test]
fn a_hit_says_which_sheet_even_if_that_was_pushed_away() {
    let mut w = dwarven_ship();
    let (told, stopped) = fly_at(&mut w, 60.0, GAP_FAR, 20);
    assert!(stopped);
    let sheet_of = |events: &[RawEvent]| events.iter().find(|e| e.opcode == EVT_SHIELD_HIT).map(|e| (e.primary_u64 >> 40) as u32 & 255);
    // A weak one flies through what is an open gap when all are at rest.
    let (from, to) = (GAP_FAR - Vec3::Z * 60.0, GAP_FAR - Vec3::Z * 80.0);
    assert_eq!(sheet_of(&run(&mut w, 0.0, &shot(4, AP, 1.0, &[(SHIP, from, to)]))), Some(told[0].0));
    assert_eq!(sheet_of(&run(&mut dwarven_ship(), 0.0, &shot(4, AP, 1.0, &[(SHIP, from, to)]))), None);
}

/// For the eye: it grows with the damage, and neither the shield nor what is left of it matters.
#[test]
fn a_hit_says_how_heavy_it_was() {
    let mut w = one_shield();
    let mut heavy = |damage: f32| {
        run(&mut w, 0.0, &[RawCommand::shield_restore(1, 1.0, 0.0, 0.0, false)]);
        let events = run(&mut w, 0.0, &shot(4, AP, damage, &[(1, at(20.0), at(0.0))]));
        events.iter().find(|e| e.opcode == EVT_SHIELD_HIT).map(|e| (e.primary_u64 >> 48) as u32 & 0xFF).unwrap()
    };
    let all = [5.0, 28.0, 60.0, 420.0, 1600.0, 1e6].map(&mut heavy);
    assert!(all.is_sorted_by(|a, b| a < b), "{all:?}");
    assert_eq!((all[0], all[5]), (0, 255));
    assert!((40..60).contains(&all[1]) && (80..95).contains(&all[2]) && all[4] > 230, "an arrow, a gun of 100 mm and one of 800: {all:?}");
}

#[test]
fn a_ship_changes_between_sheets_and_the_oval() {
    let mut w = dwarven_ship();
    run(&mut w, 0.0, &[RawCommand::shield_sheets(1, Vec3::ZERO)]);
    assert_eq!(fly_at(&mut w, 28.0, GAP_FAR, 20), (vec![], true), "the oval has no gaps");
    for bad in [Vec3::new(1.0, 0.0, 1.0), Vec3::new(f32::NAN, 1.0, 1.0), Vec3::splat(5000.0), Vec3::splat(-2.0)] {
        run(&mut w, 0.0, &[RawCommand::shield_sheets(1, bad)]);
        assert_eq!(w.shields.placed[0].sheets, None, "{bad}");
    }
}

/// Without room for news it waits, and a world that was saved in between goes on alike.
#[test]
fn a_moving_sheet_is_saved_and_told_later() {
    let mut w = dwarven_ship();
    let (mut at, way) = (GAP_FAR, Vec3::new(0.0, 0.0, -7.0));
    w.set_event_room(0);
    for _ in 0..4 {
        let events = run(&mut w, 0.05, &shot(4, AP, 60.0, &[(SHIP, at, at + way)]));
        assert!(events.iter().all(|e| e.opcode != EVT_SHIELD_SHEET));
        at += way;
    }
    assert_eq!(w.shields.placed[0].sheets.as_ref().unwrap().pushes.len(), 1);
    let mut again = WorldSim::from_snapshot(&w.to_snapshot().unwrap()).unwrap();
    for w in [&mut w, &mut again] {
        w.set_event_room(1000);
        let (told, stopped) = fly_at(w, 60.0, at, 12);
        assert!(stopped && told.len() == 1, "{told:?}");
    }
    assert_eq!(w.state_hash(), again.state_hash());
}

#[test]
fn an_explosion_beside_all_sheets_is_not_held() {
    let mut w = dwarven_ship();
    let blast = |w: &mut WorldSim, at: Vec3| {
        let events = run(w, 0.0, &[RawCommand::blast(5, 8.0, 100.0, 0), RawCommand::blast_at(SHIP, at)]);
        hits(&events).len()
    };
    assert_eq!(blast(&mut w, Vec3::new(50.5, 0.5, 47.0)), 0, "before a gap");
    assert_eq!(blast(&mut w, Vec3::new(24.5, 2.5, 47.0)), 1, "before a sheet");
    assert_eq!(blast(&mut w, Vec3::new(24.5, 2.5, 60.0)), 0, "too far off");
}
