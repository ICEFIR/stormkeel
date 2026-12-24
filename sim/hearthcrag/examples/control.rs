//! Flies a skiff and a dreadnought through the same manoeuvres: `control <out dir> [ship file]`.
//! Writes the paths as CSV and prints what a player would feel, and what it costs. A ship file has one record of four
//! little-endian i32 for each block: cell and kilograms.

use std::fmt::Write as _;
use std::sync::Mutex;
use std::sync::atomic::{AtomicUsize, Ordering::Relaxed};
use std::time::Instant;

use glam::{DQuat, DVec3};
use hearthcrag::body::{Body, Env, Load};
use hearthcrag::hull::{Block, Hull, Materials};
use hearthcrag::pilot::{Auto, Manner, Pilot, Wish};
use hearthcrag::scenery::{self, empty_sky, palette, solid_box, test_hull};
use hearthcrag::thrusters::{Aim, Envelope, Levers, Make, Thruster, Thrusters, Wrench, carry_out};
use hearthcrag::world::{TICK, World};
use neutron_sim::handles::SlotHandle;

const G: f64 = 9.81;
const START: DVec3 = DVec3::new(0.0, 1000.0, 0.0);

struct Kit {
    name: &'static str,
    hull: Hull,
    makes: Vec<Make>,
    thrusters: Vec<Thruster>,
    manner: Manner,
    /// Main thrusters to port and all lift cores by place, to be shot.
    mains: Vec<[i32; 3]>,
    cores: Vec<Vec<[i32; 3]>>,
    /// How much longer everything takes than on a skiff.
    slow: f64,
}

/// Newtons for one kilogram of the ship, in each place, and how quick it is. Places are shares of the box, from the
/// middle: ahead, up, starboard.
struct Plan {
    name: &'static str,
    nozzles: usize,
    main: (f64, f64),
    lift: (f64, f64),
    jet: (f64, f64),
    swing: (f64, f64),
    vane: f64,
    fin: f64,
    manner: Manner,
    slow: f64,
    /// Speed at which the main thrusters and all others can push no more.
    top: (f64, f64),
}

fn kit(plan: Plan, blocks: &[Block], hull: Hull) -> Kit {
    let mass = Body::new(hull.clone(), DVec3::ZERO, DQuat::IDENTITY).mass();
    let size = |a: usize| {
        let all = blocks.iter().map(|b| b.at[a]);
        (all.clone().min().unwrap() as f64, all.max().unwrap() as f64)
    };
    let box_: Vec<_> = (0..3).map(size).collect();
    let n = plan.nozzles;
    let make = |aim, per_kg: f64, spool: f64, places: f64, cost: f64| Make {
        aim,
        strongest: per_kg * mass / places / n as f64,
        back: 0.0,
        swing: 0.0,
        swing_time: 0.2,
        spool,
        top: plan.top.1,
        cruise: 1.0,
        cost,
        draws: 0.0,
    };
    let makes = vec![
        Make {
            back: 0.6,
            top: plan.top.0,
            cruise: 0.85,
            swing: plan.swing.0,
            swing_time: plan.swing.1,
            ..make(Aim::Nozzle, plan.main.0, plan.main.1, 2.0, 1.0)
        },
        make(Aim::Lift, plan.lift.0, plan.lift.1, 8.0, 1.0),
        Make {
            back: 1.0,
            ..make(Aim::Nozzle, plan.jet.0, plan.jet.1, 4.0, 5.0)
        },
        Make {
            swing_time: 2.0 * plan.jet.1,
            ..make(Aim::Vane, plan.vane, 1.0, 1.0, 0.5)
        },
        make(Aim::Fin, plan.fin, 1.0, 1.0, 1.0),
    ];
    // The blocks nearest to a place carry its nozzles.
    let place = |make: usize, way: DVec3, at: [f64; 3]| -> Vec<Thruster> {
        let to: Vec<f64> = (0..3)
            .map(|a| (box_[a].0 + box_[a].1) / 2.0 + at[a] * (box_[a].1 - box_[a].0) / 2.0)
            .collect();
        let far = |b: &Block| {
            (0..3)
                .map(|a| (b.at[a] as f64 - to[a]).powi(2))
                .sum::<f64>()
        };
        let mut near: Vec<_> = blocks.iter().map(|b| (far(b), b.at)).collect();
        near.sort_by(|a, b| a.partial_cmp(b).unwrap());
        let one = |(_, at): &(f64, [i32; 3])| Thruster {
            at: *at,
            way,
            make,
            power: 1.0,
        };
        near[..n].iter().map(one).collect()
    };
    let mut thrusters = Vec::new();
    for side in [-0.5, 0.5] {
        thrusters.extend(place(0, DVec3::X, [-1.0, -0.2, side]));
    }
    let mains: Vec<_> = thrusters[..n].iter().map(|t| t.at).collect();
    for along in [0.7, 0.25, -0.25, -0.7] {
        for side in [-0.7, 0.7] {
            thrusters.extend(place(1, DVec3::Y, [along, -0.6, side]));
        }
    }
    let cores: Vec<Vec<_>> = thrusters[2 * n..]
        .chunks(n)
        .map(|c| c.iter().map(|t| t.at).collect())
        .collect();
    for along in [0.85, -0.85] {
        for side in [-1.0, 1.0] {
            thrusters.extend(place(2, DVec3::Z, [along, -0.1, side]));
        }
    }
    thrusters.extend(place(3, DVec3::Z, [-1.0, 0.2, 0.0]));
    thrusters.extend(place(4, DVec3::Z, [-0.25, -0.3, 0.0]));
    // A block carries one thruster.
    let mut seen = std::collections::HashSet::new();
    thrusters.retain(|t| seen.insert(t.at));
    Kit {
        name: plan.name,
        hull,
        makes,
        thrusters,
        manner: plan.manner,
        mains,
        cores,
        slow: plan.slow,
    }
}

fn skiff() -> Kit {
    let blocks = test_hull(16, 5, 7);
    let hull = Hull::build(&blocks, palette()).unwrap();
    let plan = Plan {
        name: "skiff",
        nozzles: 1,
        main: (8.0, 0.3),
        lift: (2.0 * G, 0.3),
        jet: (8.0, 0.1),
        swing: (0.36, 0.2),
        vane: 0.01,
        fin: 0.06,
        manner: Manner {
            ahead: 20.0,
            side: 6.0,
            climb: 6.0,
            turn: 1.4,
        },
        slow: 1.0,
        top: (40.0, 30.0),
    };
    kit(plan, &blocks, hull)
}

fn dreadnought(file: Option<&str>) -> Kit {
    let (blocks, hull) = match file {
        Some(file) => {
            let bytes = std::fs::read(file).unwrap();
            let numbers: Vec<i32> = bytes
                .as_chunks::<4>()
                .0
                .iter()
                .map(|b| i32::from_le_bytes(*b))
                .collect();
            let mut kinds = Vec::new();
            let blocks: Vec<Block> = numbers[1..]
                .chunks(4)
                .map(|r| {
                    let kind = kinds.iter().position(|k| *k == r[3]).unwrap_or_else(|| {
                        kinds.push(r[3]);
                        kinds.len() - 1
                    });
                    Block {
                        at: [r[0], r[1], r[2]],
                        material: kind as u8 + 1,
                    }
                })
                .collect();
            let p = palette();
            let mut m = Materials {
                kg: p.kg,
                strength: p.strength,
                key: p.key,
            };
            kinds
                .iter()
                .enumerate()
                .for_each(|(i, kg)| m.kg[i + 1] = *kg as u32);
            let hull = Hull::build(&blocks, m.into()).unwrap();
            (blocks, hull)
        }
        None => {
            let blocks = test_hull(180, 34, 40);
            let hull = Hull::build(&blocks, palette()).unwrap();
            (blocks, hull)
        }
    };
    let plan = Plan {
        name: "leviathan",
        nozzles: 6,
        main: (0.7, 4.0),
        lift: (1.5 * G, 2.0),
        jet: (0.55, 1.0),
        swing: (0.36, 2.0),
        vane: 0.001,
        fin: 0.008,
        manner: Manner {
            ahead: 16.0,
            side: 3.0,
            climb: 3.0,
            turn: 0.1,
        },
        slow: 12.0,
        top: (28.0, 25.0),
    };
    kit(plan, &blocks, hull)
}

struct Flight<'a> {
    kit: &'a Kit,
    world: World,
    ship: SlotHandle,
    thrusters: Thrusters,
    pilot: Pilot,
    can: Envelope,
    given: Wrench,
    auto: Auto,
    /// Nobody aboard flies her.
    npc: bool,
    wish: Wish,
    levers: Levers,
    wind: DVec3,
}

impl<'a> Flight<'a> {
    /// Hangs still, or flies ahead.
    fn new(kit: &'a Kit, npc: bool, ahead: bool) -> Self {
        let env = Env {
            crushing: false,
            ..Env::default()
        };
        let mut world = scenery::world(empty_sky(), env, 1);
        let mut body = Body::new(kit.hull.clone(), DVec3::ZERO, DQuat::IDENTITY);
        body.pos = START;
        let ship = world.insert(1, Box::new(body)).unwrap();
        let mut thrusters = Thrusters::new(&kit.makes, &kit.thrusters).unwrap();
        let can = thrusters.envelope(world.get(ship).unwrap());
        let mut all = Self {
            kit,
            world,
            ship,
            thrusters,
            pilot: Pilot::default(),
            can,
            given: Wrench::default(),
            auto: Auto::human(3),
            npc,
            wish: Wish::default(),
            levers: Levers::default(),
            wind: DVec3::ZERO,
        };
        (0..1200).for_each(|_| all.tick());
        if ahead {
            all.wish.ahead = 1.0;
            (0..if kit.slow > 1.0 { 2400 } else { 300 }).for_each(|_| all.tick());
        }
        let mut there = all.world.get_mut(ship).unwrap();
        there.pos = START;
        if !ahead {
            (there.vel, there.spin) = (DVec3::ZERO, DVec3::ZERO);
        }
        all.levers = all.thrusters.levers(all.body());
        all.levers.lift = None;
        all.pilot = Pilot::default();
        all
    }

    fn body(&self) -> &Body {
        self.world.get(self.ship).unwrap()
    }

    fn tick(&mut self) {
        let env = self.world.env;
        let body = self.world.get(self.ship).unwrap();
        if self.thrusters.check(body.hull()) {
            self.can = self.thrusters.envelope(body);
        }
        let order = self.pilot.steer(
            body,
            &env,
            &self.can,
            &self.kit.manner,
            &self.auto,
            (self.levers, self.wish),
        );
        if self.npc {
            self.can.follow(body, &mut self.given, &order);
        } else {
            self.given = self.thrusters.share_out(body, &order);
        }
        self.pilot.told(body, &env, self.given);
        let mut ship = self.world.get_mut(self.ship).unwrap();
        carry_out(&mut ship, self.given);
        ship.force += self.wind;
        self.world.step().unwrap();
    }

    fn bow(&self) -> DVec3 {
        self.body().rot * DVec3::X
    }
}

fn degrees(sine: f64) -> f64 {
    sine.clamp(-1.0, 1.0).asin().to_degrees()
}

#[derive(Default)]
struct Track(Vec<[f64; 9]>);

impl Track {
    fn note(&mut self, f: &Flight) {
        let (b, bow) = (f.body(), f.bow());
        let up = b.rot * DVec3::Y;
        let p = b.pos - START;
        let course = (-bow.z).atan2(bow.x).to_degrees();
        self.0.push([
            self.0.len() as f64 * TICK,
            p.x,
            p.y,
            p.z,
            course,
            degrees(bow.y),
            degrees((b.rot * DVec3::Z).y),
            b.vel.length(),
            up.y,
        ]);
    }

    fn most(&self, at: impl Fn(&[f64; 9]) -> f64) -> f64 {
        self.0.iter().map(at).fold(f64::MIN, f64::max)
    }

    /// The first moment from which on it always holds.
    fn settled(&self, holds: impl Fn(&[f64; 9]) -> bool) -> f64 {
        self.0
            .iter()
            .rposition(|r| !holds(r))
            .map_or(0.0, |i| (i + 1) as f64 * TICK)
    }

    fn first(&self, is: impl Fn(&[f64; 9]) -> bool) -> f64 {
        self.0
            .iter()
            .position(is)
            .map_or(f64::NAN, |i| i as f64 * TICK)
    }
}

/// Who flies her.
#[derive(Clone, Copy)]
struct Who {
    name: &'static str,
    auto: Auto,
    npc: bool,
}

const HAND: Who = Who {
    name: "by hand",
    auto: Auto::NONE,
    npc: false,
};
const FIRST: Who = Who {
    name: "1st",
    auto: Auto::human(1),
    npc: false,
};
const SECOND: Who = Who {
    name: "2nd",
    auto: Auto::human(2),
    npc: false,
};
const THIRD: Who = Who {
    name: "3rd",
    auto: Auto::human(3),
    npc: false,
};
const DWARVEN: Who = Who {
    name: "3rd dwarven",
    auto: Auto::dwarven(3),
    npc: false,
};
const FAE: Who = Who {
    name: "3rd fae",
    auto: Auto::fae(3),
    npc: false,
};
const NPC: Who = Who {
    name: "npc",
    auto: Auto::human(2),
    npc: true,
};

type Act = Box<dyn Fn(&mut Flight, f64) + Send + Sync>;
type Say = Box<dyn Fn(&Track) -> String + Send + Sync>;

struct Job {
    what: &'static str,
    who: Who,
    seconds: f64,
    ahead: bool,
    act: Act,
    say: Say,
}

fn fly(kit: &Kit, job: &Job) -> Track {
    let mut f = Flight::new(kit, job.who.npc, job.ahead);
    f.auto = job.who.auto;
    let mut track = Track::default();
    for i in 0..(job.seconds / TICK) as usize {
        (job.act)(&mut f, i as f64 * TICK);
        track.note(&f);
        f.tick();
    }
    track.note(&f);
    track
}

fn lean(t: &Track) -> f64 {
    t.most(|r| r[5].abs().max(r[6].abs()))
}

/// Most degrees between the bow and the way she goes.
fn skid(t: &Track) -> f64 {
    let each = |w: &[[f64; 9]]| {
        let way = (-(w[1][3] - w[0][3])).atan2(w[1][1] - w[0][1]).to_degrees();
        ((w[0][4] - way + 540.0).rem_euclid(360.0) - 180.0).abs()
    };
    t.0.windows(2).map(each).fold(0.0, f64::max)
}

fn off(r: &[f64; 9]) -> f64 {
    r[1].hypot(r[3])
}

/// A hand moves levers twice a second at most.
fn moment(t: f64) -> bool {
    (t / 0.5 + 1e-6).fract() < 0.9 * TICK / 0.5
}

fn jobs(kit: &Kit) -> Vec<Job> {
    let (slow, full) = (kit.slow, kit.manner.ahead);
    let mut all = Vec::new();
    let mut add = |what, who, seconds: f64, ahead, act: Act, say: Say| {
        all.push(Job {
            what,
            who,
            seconds: seconds * slow,
            ahead,
            act,
            say,
        })
    };
    for who in [HAND, FIRST, SECOND, NPC] {
        let hand = who.auto.generation < 2;
        add(
            "start",
            who,
            6.0,
            false,
            Box::new(move |f, _| {
                f.wish.ahead = 1.0;
                f.levers.engines = [1.0; 2];
            }),
            Box::new(move |t| {
                format!(
                    "5 cm after {:.2} s, {:.0} m/s after {:.1} s, height off {:.2} m",
                    t.first(|r| r[1] > 0.05),
                    0.9 * full,
                    t.first(|r| r[7] > 0.9 * full),
                    t.most(|r| r[2].abs())
                )
            }),
        );
        add(
            "stop",
            who,
            9.0,
            true,
            Box::new(move |f, t| {
                f.wish.ahead = 0.0;
                if hand && moment(t) {
                    // Full astern, and stop just before she would go back.
                    let going = f.body().vel.dot(f.bow());
                    let astern = going > 0.05 * full && (t == 0.0 || f.levers.engines[0] < 0.0);
                    f.levers.engines = if astern { [-0.6; 2] } else { [0.0; 2] };
                }
            }),
            Box::new(move |t| {
                let end = t.0.last().unwrap();
                format!(
                    "from {:.1} m/s: under 1 m/s after {:.1} s, {:.0} m on, {:.2} m/s left, height off {:.2}",
                    t.0[0][7],
                    t.first(|r| r[7] < 1.0),
                    end[1],
                    end[7],
                    t.most(|r| r[2].abs())
                )
            }),
        );
        add(
            "turn",
            who,
            6.0,
            false,
            Box::new(move |f, t| {
                if t == 0.0 {
                    f.pilot.turn_to(DVec3::Z);
                }
                if hand && moment(t) {
                    let bow = f.bow();
                    let left = 90.0 - bow.z.atan2(bow.x).to_degrees();
                    let rate = -f.body().spin.y.to_degrees();
                    let brake =
                        0.6 * (f.can.turn.y / f.body().world_inertia().y_axis.y).to_degrees();
                    // Over, then the other way as soon as she would just come to rest there, then amidships.
                    let left = left - rate * rate.abs() / (2.0 * brake);
                    let wheel = if left.abs() < 2.0 && rate.abs() < 0.2 * brake {
                        0.0
                    } else {
                        (left / 20.0).clamp(-1.0, 1.0)
                    };
                    f.levers.wheel = (wheel * 4.0).round() / 4.0;
                }
            }),
            Box::new(move |t| {
                format!(
                    "90 deg on the spot: 1 deg after {:.2} s, within 3 deg after {:.1} s, {:.1} too far, {:.2} deg from it at the end, lean {:.2}, drifts {:.1} m",
                    t.first(|r| r[4] < -1.0),
                    t.settled(|r| (r[4] + 90.0).abs() < 3.0),
                    t.most(|r| -r[4]) - 90.0,
                    t.0.last().unwrap()[4] + 90.0,
                    lean(t),
                    t.most(off)
                )
            }),
        );
        add(
            "curve",
            who,
            6.0,
            true,
            Box::new(move |f, _| {
                f.wish = Wish {
                    ahead: 1.0,
                    turn: 1.0,
                    ..Wish::default()
                };
                f.levers.engines = [1.0, 0.6];
                f.levers.wheel = 0.6;
            }),
            Box::new(move |t| {
                let back = t.first(|r| r[4] > 0.0 && r[0] > 1.0);
                format!(
                    "{:.0} m across, half round after {:.1} s, bow {:.0} deg off her way at most, lean {:.2}, height off {:.2}",
                    t.most(|r| r[3]),
                    back,
                    skid(t),
                    lean(t),
                    t.most(|r| r[2].abs())
                )
            }),
        );
    }
    for who in [HAND, FIRST, SECOND, THIRD, NPC] {
        let push = 0.8 / slow.powf(0.8);
        add(
            "gust",
            who,
            6.0,
            false,
            Box::new(move |f, t| {
                f.wind = if t < 2.0 * slow {
                    DVec3::Z * push * f.body().mass()
                } else {
                    DVec3::ZERO
                }
            }),
            Box::new(move |t| {
                format!(
                    "of {push:.2} m/s2 for {:.0} s: {:.2} m away at most, {:.2} at the end, course off {:.2}",
                    2.0 * slow,
                    t.most(off),
                    off(t.0.last().unwrap()),
                    t.most(|r| r[4].abs())
                )
            }),
        );
        let hit = |cells: Vec<[i32; 3]>| -> Act {
            Box::new(move |f, t| {
                if t == TICK {
                    f.world.hit(f.ship, &cells);
                }
            })
        };
        let trouble = |t: &Track| {
            let (end, last) = (t.0[t.0.len() - 1], t.0[t.0.len() - 21]);
            format!(
                "lean {:.2} deg (end {:.2}), sinks {:.2} m, {:.2} m/s down at the end, course off {:.1}, speed {:.1}",
                lean(t),
                end[5].abs().max(end[6].abs()),
                -t.0.iter().map(|r| r[2]).fold(f64::MAX, f64::min),
                last[2] - end[2],
                t.most(|r| r[4].abs()),
                end[7]
            )
        };
        add(
            "main lost",
            who,
            6.0,
            true,
            hit(kit.mains.clone()),
            Box::new(trouble),
        );
        add(
            "core lost",
            who,
            6.0,
            false,
            hit(kit.cores[0].clone()),
            Box::new(trouble),
        );
        add(
            "two cores lost",
            who,
            6.0,
            false,
            hit([kit.cores[0].clone(), kit.cores[2].clone()].concat()),
            Box::new(trouble),
        );
        let on = kit.cores[0][0];
        add(
            "load",
            who,
            6.0,
            false,
            Box::new(move |f, t| {
                if t == TICK {
                    let kg = 0.08 * f.body().mass();
                    let at = DVec3::from_array(on.map(|v| v as f64 + 0.5));
                    let mut ship = f.world.get_mut(f.ship).unwrap();
                    assert!(ship.set_load(Load {
                        key: 1,
                        at,
                        on,
                        kg,
                        own: [0.0; 6]
                    }));
                    f.can = f.thrusters.envelope(f.world.get(f.ship).unwrap());
                }
            }),
            Box::new(trouble),
        );
    }
    for who in [HAND, FIRST, SECOND, THIRD, DWARVEN, FAE] {
        // Three shots ahead, above the middle of the ship.
        let start = 2.0 * slow.sqrt();
        add(
            "salvo",
            who,
            6.0,
            false,
            Box::new(move |f, t| {
                let near = |at: f64| (t - at).abs() < 0.5 * TICK;
                let (mass, up) = (f.body().mass(), 0.12 * f.body().radius());
                let each = f.bow() * (-0.5 / slow.powf(0.5) / 3.0 * mass);
                let at = |i: f64, f: &Flight| {
                    f.body().centre() + DVec3::new(0.0, up, (i - 1.0) * 0.05 * f.body().radius())
                };
                let ahead = 0.5 * slow.sqrt();
                if near(start - ahead) {
                    f.pilot.brace(each * 3.0, ahead / TICK);
                }
                for i in 0..3 {
                    if near(start + 0.3 * i as f64) {
                        let point = at(i as f64, f);
                        let turned = f.body().rot.conjugate() * each;
                        f.world.get_mut(f.ship).unwrap().push(point, turned);
                    }
                }
            }),
            Box::new(move |t| {
                let after = |r: &[f64; 9]| {
                    r[5].abs().max(r[6].abs()) < 0.1 && r[4].abs() < 0.1 && r[7] < 0.1
                };
                format!(
                    "lean {:.2} deg, course off {:.2}, {:.2} m away at most, {:.2} at the end, steady to aim again {:.1} s after the first shot",
                    lean(t),
                    t.most(|r| r[4].abs()),
                    t.most(off),
                    off(t.0.last().unwrap()),
                    (t.settled(after) - start).max(0.0)
                )
            }),
        );
    }
    for who in [THIRD, DWARVEN, FAE] {
        // Power fails in a curve, and nobody touches anything.
        add(
            "power cut",
            who,
            6.0,
            true,
            Box::new(move |f, t| {
                f.wish = Wish {
                    ahead: 1.0,
                    turn: 0.5,
                    ..Wish::default()
                };
                if (t - 1.5 * slow - f.auto.fades).abs() < 0.5 * TICK {
                    f.levers = f.thrusters.levers(f.body());
                    f.levers.lift = None;
                    f.auto = Auto::NONE;
                }
            }),
            Box::new(move |t| {
                let jerk =
                    t.0.windows(3)
                        .map(|w| ((w[2][7] - w[1][7]) - (w[1][7] - w[0][7])).abs() / TICK)
                        .fold(0.0, f64::max);
                format!(
                    "runs on for {:.1} s; most change of push from tick to tick {jerk:.3} m/s2, lean {:.2}, height off {:.1} at the end",
                    who.auto.fades,
                    lean(t),
                    t.0.last().unwrap()[2]
                )
            }),
        );
    }
    all
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let out = std::path::PathBuf::from(&args[1]);
    std::fs::create_dir_all(&out).unwrap();
    let mut csv = String::from("ship,what,who,t,x,y,z,course,pitch,roll,speed,up\n");
    for kit in [skiff(), dreadnought(args.get(2).map(String::as_str))] {
        let f = Flight::new(&kit, false, false);
        let (b, can) = (f.body(), f.can);
        let i = b.world_inertia();
        println!(
            "\n== {}: {} blocks, {:.0} t, {} thrusters in {} groups ==\nmost: ahead {:.2} m/s2 (astern {:.2}, side {:.2}), climb {:.2}, turn {:.4} rad/s2; hangs {:.3} deg off",
            kit.name,
            b.hull().blocks(),
            b.mass() / 1e3,
            kit.thrusters.len(),
            f.thrusters.groups(),
            can.ahead / b.mass(),
            can.astern / b.mass(),
            can.side / b.mass(),
            can.up / b.mass() - G,
            can.turn.y / i.y_axis.y,
            degrees((b.rot * DVec3::X).y),
        );
        let jobs = jobs(&kit);
        let done: Vec<Mutex<Option<Track>>> = jobs.iter().map(|_| Mutex::new(None)).collect();
        let next = AtomicUsize::new(0);
        std::thread::scope(|s| {
            for _ in 0..4 {
                s.spawn(|| {
                    while let Some(job) = jobs
                        .get(next.load(Relaxed))
                        .and_then(|_| jobs.get(next.fetch_add(1, Relaxed)))
                    {
                        let at = jobs.iter().position(|j| std::ptr::eq(j, job)).unwrap();
                        *done[at].lock().unwrap() = Some(fly(&kit, job));
                    }
                });
            }
        });
        for (job, track) in jobs.iter().zip(done) {
            let track = track.into_inner().unwrap().unwrap();
            println!("{:<15}{:<12} {}", job.what, job.who.name, (job.say)(&track));
            for r in &track.0 {
                let row: Vec<String> = r.iter().map(|v| format!("{v:.4}")).collect();
                writeln!(
                    csv,
                    "{},{},{},{}",
                    kit.name,
                    job.what,
                    job.who.name,
                    row.join(",")
                )
                .unwrap();
            }
        }
    }
    std::fs::write(out.join("paths.csv"), csv).unwrap();
    cost();
}

/// What a tick costs the helm.
fn cost() {
    println!(
        "\n== cost, load {} ==",
        std::fs::read_to_string("/proc/loadavg")
            .unwrap()
            .split(' ')
            .next()
            .unwrap()
    );
    let blocks = solid_box([120, 6, 30]);
    let hull = Hull::build(&blocks, palette()).unwrap();
    let env = Env::default();
    let mut body = Body::new(hull, DVec3::ZERO, DQuat::IDENTITY);
    body.vel = DVec3::new(3.0, 0.2, 1.0);
    body.spin = DVec3::new(0.01, 0.02, -0.01);
    let mass = body.mass();
    let manner = Manner {
        ahead: 15.0,
        side: 3.0,
        climb: 3.0,
        turn: 0.2,
    };
    for (count, groups) in [(4, 4), (10, 10), (50, 50), (200, 200), (200, 8), (2000, 8)] {
        let make = |aim, per_kg: f64, back, swing| Make {
            aim,
            strongest: per_kg * mass * 3.0 / count as f64,
            back,
            swing,
            swing_time: 1.0,
            spool: 1.0,
            top: 50.0,
            cruise: 1.0,
            cost: 1.0,
            draws: 0.0,
        };
        let makes = [
            make(Aim::Nozzle, 1.0, 0.0, 0.36),
            make(Aim::Lift, 1.5 * G, 0.0, 0.0),
            make(Aim::Nozzle, 1.0, 1.0, 0.0),
        ];
        let each = count / groups;
        let mut all = Vec::new();
        for g in 0..groups {
            // Groups stand apart, those in one side by side.
            let (gx, gz) = ((g % 20) as i32 * 6, (g / 20) as i32 * 3);
            let (gx, gz) = if groups <= 10 {
                (g as i32 * 12, (g as i32 % 2) * 24)
            } else {
                (gx, gz)
            };
            for i in 0..each as i32 {
                all.push(Thruster {
                    at: [gx + i / 30, i % 6, gz + i / 6 % 5],
                    way: [DVec3::X, DVec3::Y, DVec3::Z][g % 3],
                    make: g % 3,
                    power: 1.0,
                });
            }
        }
        let mut t = Thrusters::new(&makes, &all).unwrap();
        let start = Instant::now();
        let can = (0..20).map(|_| t.envelope(&body)).last().unwrap();
        let once = start.elapsed().as_secs_f64() * 1e6 / 20.0;
        let mut pilot = Pilot::default();
        let mut us = Vec::new();
        for i in 0..4000 {
            let wish = Wish {
                ahead: ((i / 40) % 3) as f64 - 1.0,
                turn: ((i / 25) % 3) as f64 - 1.0,
                side: 0.0,
                climb: ((i / 60) % 3) as f64 - 1.0,
            };
            let start = Instant::now();
            let order = pilot.steer(
                &body,
                &env,
                &can,
                &manner,
                &Auto::human(3),
                (Levers::default(), wish),
            );
            let given = t.share_out(&body, &order);
            pilot.told(&body, &env, given);
            us.push(start.elapsed().as_secs_f64() * 1e6);
            // No tick is like the one before.
            body.vel.z = (i % 7) as f64 * 0.1;
            body.spin.y = (i % 5) as f64 * 0.01;
        }
        us.sort_by(f64::total_cmp);
        println!(
            "{count} thrusters in {} groups: {:.1} us a tick, p95 {:.1}, p99.9 {:.1}; counted once into an envelope: {once:.0} us",
            t.groups(),
            us[2000],
            us[3800],
            us[3996]
        );
        if count == 50 {
            let mut fleet: Vec<_> = (0..1000)
                .map(|_| (Pilot::default(), Wrench::default()))
                .collect();
            let mut us = Vec::new();
            for i in 0..200 {
                let wish = Wish {
                    ahead: 1.0,
                    turn: ((i / 25) % 3) as f64 - 1.0,
                    ..Wish::default()
                };
                let start = Instant::now();
                for (pilot, given) in &mut fleet {
                    let order = pilot.steer(
                        &body,
                        &env,
                        &can,
                        &manner,
                        &Auto::human(2),
                        (Levers::default(), wish),
                    );
                    can.follow(&body, given, &order);
                    pilot.told(&body, &env, *given);
                }
                us.push(start.elapsed().as_secs_f64() * 1e6);
            }
            us.sort_by(f64::total_cmp);
            println!(
                "1,000 ships the simple way: {:.0} us a tick, p95 {:.0}",
                us[100], us[190]
            );
        }
    }
    // As many as a ship may have, laid out so that each looks at the most others.
    let make = Make {
        aim: Aim::Lift,
        strongest: 1e6,
        back: 0.0,
        swing: 0.0,
        swing_time: 1.0,
        spool: 1.0,
        top: 50.0,
        cruise: 1.0,
        cost: 1.0,
        draws: 0.0,
    };
    let all: Vec<_> = (0..4096)
        .map(|i| Thruster {
            at: [i % 64, 0, i / 64],
            way: DVec3::Y,
            make: 0,
            power: 1.0,
        })
        .collect();
    let mut us: Vec<_> = (0..20)
        .map(|_| {
            let start = Instant::now();
            let t = Thrusters::new(&[make], &all).unwrap();
            assert!(t.groups() > 1);
            start.elapsed().as_secs_f64() * 1e6
        })
        .collect();
    us.sort_by(f64::total_cmp);
    println!(
        "4,096 thrusters in a plate, named at once: {:.0} us",
        us[10]
    );
}
