//! What a player may rely on when a ship is flown: by hand, with a control of any generation, or by nobody aboard.

use glam::{DQuat, DVec3};
use hearthcrag::body::{Body, Env};
use hearthcrag::drive::{Ask, Drive, People};
use hearthcrag::helm::Helm;
use hearthcrag::hull::{Block, Hull};
use hearthcrag::pilot::{Auto, Manner, Pilot, Wish};
use hearthcrag::scenery::{self, empty_sky, palette, solid_box};
use hearthcrag::thrusters::{
    Aim, Envelope, Levers, Make, Order, Quarter, STEPS, Thruster, Thrusters, Wrench, carry_out,
};
use hearthcrag::world::{TICK, World};
use neutron_sim::handles::SlotHandle;

const G: f64 = 9.81;
const MANNER: Manner = Manner {
    ahead: 20.0,
    side: 6.0,
    climb: 6.0,
    turn: 1.4,
};

struct Ship {
    world: World,
    ship: SlotHandle,
    thrusters: Thrusters,
    pilot: Pilot,
    can: Envelope,
    given: Wrench,
    auto: Auto,
    npc: bool,
    levers: Levers,
    wish: Wish,
}

/// A skiff of 14 blocks. Each place carries `each` nozzles one above the other, which together are as strong as one.
fn kit(mass: f64, each: i32) -> (Vec<Make>, Vec<Thruster>) {
    let make = |aim, per_kg: f64, spool| Make {
        aim,
        strongest: per_kg * mass / each as f64,
        back: 0.0,
        swing: 0.0,
        swing_time: 0.2,
        spool,
        top: 30.0,
        cruise: 1.0,
        cost: 1.0,
        draws: 1.0,
    };
    let makes = vec![
        Make {
            back: 0.6,
            swing: 0.36,
            top: 40.0,
            cruise: 0.85,
            ..make(Aim::Nozzle, 4.0, 0.3)
        },
        make(Aim::Lift, 2.0 * G / 8.0, 0.3),
        Make {
            back: 1.0,
            cost: 5.0,
            ..make(Aim::Nozzle, 2.0, 0.1)
        },
        make(Aim::Fin, 0.05, 1.0),
    ];
    let mut all = Vec::new();
    let mut place = |make, way, x, z| {
        all.extend((0..each).map(|i| Thruster {
            at: [x, 1 + i, z],
            way,
            make,
            power: 1.0,
        }));
    };
    for z in [1, 5] {
        place(0, DVec3::X, 0, z);
        for x in [2, 5, 8, 11] {
            place(1, DVec3::Y, x, z);
        }
        place(2, DVec3::Z, 1, z);
        place(2, DVec3::Z, 12, z);
    }
    place(3, DVec3::Z, 0, 3);
    (makes, all)
}

impl Ship {
    fn new(auto: Auto, npc: bool) -> Self {
        let env = Env {
            crushing: false,
            ..Env::default()
        };
        let mut world = scenery::world(empty_sky(), env, 1);
        let hull = Hull::build(&solid_box([14, 5, 7]), palette()).unwrap();
        let body = Body::new(hull, DVec3::Y * 1000.0, DQuat::IDENTITY);
        let (makes, all) = kit(body.mass(), 1);
        let mut thrusters = Thrusters::new(&makes, &all).unwrap();
        let can = thrusters.envelope(&body);
        let ship = world.insert(1, Box::new(body)).unwrap();
        let (pilot, levers, wish) = Default::default();
        let given = Wrench::default();
        let mut new = Self {
            world,
            ship,
            thrusters,
            pilot,
            can,
            given,
            auto: Auto::human(3),
            npc,
            levers,
            wish,
        };
        new.fly(20.0);
        assert_eq!(new.thrusters.groups(), 15, "each stands on a block");
        new.auto = auto;
        new.pilot = Pilot::default();
        new
    }

    fn body(&self) -> &Body {
        self.world.get(self.ship).unwrap()
    }

    fn tick(&mut self) {
        self.decide();
        self.go();
    }

    fn decide(&mut self) {
        let (env, body) = (self.world.env, self.world.get(self.ship).unwrap());
        if self.thrusters.check(body.hull()) {
            self.can = self.thrusters.envelope(body);
        }
        let hands = (self.levers, self.wish);
        let order = self
            .pilot
            .steer(body, &env, &self.can, &MANNER, &self.auto, hands);
        if self.npc {
            self.can.follow(body, &mut self.given, &order);
        } else {
            self.given = self.thrusters.share_out(body, &order);
        }
        self.pilot.told(body, &env, self.given);
    }

    fn go(&mut self) {
        carry_out(&mut self.world.get_mut(self.ship).unwrap(), self.given);
        self.world.step().unwrap();
    }

    fn fly(&mut self, seconds: f64) {
        (0..(seconds / TICK) as usize).for_each(|_| self.tick());
    }

    /// Sine of the lean.
    fn lean(&self) -> f64 {
        (self.body().rot * DVec3::Y).with_y(0.0).length()
    }

    fn lose(&mut self, make: usize, places: &[usize]) {
        let (_, all) = kit(1.0, 1);
        let of: Vec<_> = all
            .iter()
            .filter(|t| t.make == make)
            .map(|t| t.at)
            .collect();
        let cells: Vec<_> = places.iter().map(|&i| of[i]).collect();
        self.world.hit(self.ship, &cells);
    }
}

#[test]
fn a_skiff_answers_at_once_turns_in_two_seconds_and_does_not_swing_back() {
    for npc in [false, true] {
        let mut s = Ship::new(Auto::human(2), npc);
        s.pilot.turn_to(DVec3::Z);
        let mut most = 0.0f64;
        for tick in 0..120 {
            s.tick();
            let bow = s.body().rot * DVec3::X;
            let turned = bow.z.atan2(bow.x).to_degrees();
            most = most.max(turned);
            assert!(tick != 3 || turned > 0.3, "{turned} degrees after 0.2 s");
            assert!(
                tick < 60 || (turned - 90.0).abs() < 3.0,
                "{turned} in tick {tick}"
            );
        }
        assert!(most < 93.0, "{most}");
        assert!(s.lean() < 0.02);
    }
}

/// Whatever the player did, once all is released the ship comes to rest, level, and stays there.
#[test]
fn letting_go_ends_in_calm_flight() {
    for auto in [
        Auto::human(2),
        Auto::human(3),
        Auto::dwarven(3),
        Auto::fae(3),
    ] {
        let mut s = Ship::new(auto, false);
        for (ahead, side, climb, turn) in [
            (1.0, 0.0, 1.0, 1.0),
            (0.5, 1.0, -1.0, -1.0),
            (-1.0, -1.0, 0.3, 0.6),
        ] {
            s.wish = Wish {
                ahead,
                side,
                climb,
                turn,
            };
            s.fly(3.0);
        }
        s.wish = Wish::default();
        s.fly(20.0);
        let (at, bow) = (s.body().pos, s.body().rot * DVec3::X);
        assert!(
            s.body().vel.length() < 0.05 && s.lean() < 1e-3,
            "{auto:?} {} leans {}",
            s.body().vel,
            s.lean()
        );
        s.fly(20.0);
        assert!(
            s.body().pos.distance(at) < 0.5 && bow.dot(s.body().rot * DVec3::X) > 0.9999,
            "{auto:?}"
        );
    }
}

/// At full turn and speed the bow goes along with the way, so that she flies a curve and does not skid.
#[test]
fn a_turn_at_speed_is_a_curve() {
    let mut s = Ship::new(Auto::human(2), false);
    s.wish.ahead = 1.0;
    s.fly(10.0);
    s.wish.turn = 1.0;
    s.fly(5.0);
    let (vel, bow) = (s.body().vel, s.body().rot * DVec3::X);
    assert!(
        vel.length() > 15.0 && vel.normalize().dot(bow) > 0.95,
        "{vel} {bow}"
    );
}

/// The wheel left over by hand: with fins the ship goes round in a steady curve and slides a little. She does not spin on
/// while she goes straight.
#[test]
fn a_wheel_left_over_is_a_curve() {
    let mut s = Ship::new(Auto::NONE, false);
    s.levers.engines = [1.0; 2];
    s.fly(4.0);
    s.levers.wheel = 0.5;
    s.fly(4.0);
    let (mut slides, mut round) = (0.0f64, 0.0);
    for _ in 0..200 {
        let before = s.body().vel;
        s.tick();
        let (vel, bow) = (s.body().vel, s.body().rot * DVec3::X);
        slides = slides.max(vel.angle_between(bow).to_degrees());
        round += before.angle_between(vel).to_degrees();
        assert!(before.cross(vel).y < 0.0, "always to starboard");
    }
    assert!(
        slides < 60.0 && round > 90.0,
        "slides {slides}, goes round by {round} degrees"
    );
    s.levers.wheel = 0.0;
    s.fly(5.0);
    let (vel, bow) = (s.body().vel, s.body().rot * DVec3::X);
    assert!(
        s.body().spin.length() < 0.02 && vel.angle_between(bow) < 0.1,
        "amidships she runs straight"
    );
}

/// She never tips over, by hand as little as with a control. What a control of the second generation makes up for, the
/// first only holds up, and without one she sinks slowly until somebody moves the lever.
#[test]
fn lost_thrusters_are_felt_by_generation() {
    for (generation, sinks) in [
        (0, 3.0..100.0),
        (1, -0.1..1.0),
        (2, -0.1..1.0),
        (3, -0.1..1.0),
    ] {
        let mut s = Ship::new(Auto::human(generation), false);
        let height = s.body().pos.y;
        s.lose(1, &[0]);
        let mut lean = 0.0f64;
        for _ in 0..200 {
            s.tick();
            lean = lean.max(s.lean());
        }
        assert_eq!(s.thrusters.groups(), 14);
        assert!(lean < 0.1, "generation {generation} leans {lean}");
        assert!(
            sinks.contains(&(height - s.body().pos.y)),
            "generation {generation} sinks {}",
            height - s.body().pos.y
        );
        assert!(s.body().vel.y > -10.0, "a lift core brakes the fall");
    }
    // Two on one side are too many for her. She sinks, but upright.
    let mut s = Ship::new(Auto::human(2), false);
    s.lose(1, &[0, 1]);
    s.fly(30.0);
    assert!(
        s.lean() < 0.01 && (-10.0..-0.05).contains(&s.body().vel.y),
        "{}",
        s.body().vel
    );

    let mut s = Ship::new(Auto::human(2), false);
    s.wish.ahead = 1.0;
    s.lose(0, &[0]);
    s.fly(20.0);
    let bow = s.body().rot * DVec3::X;
    assert!(
        bow.x > 0.9999 && s.body().vel.x > 15.0,
        "one main thruster is enough: {}",
        s.body().vel
    );
}

/// A power cut never jerks, and the hand finds the levers where the control had them.
#[test]
fn a_control_that_fails_lets_go_gently() {
    for auto in [Auto::human(3), Auto::dwarven(3), Auto::fae(3)] {
        let mut s = Ship::new(auto, false);
        s.wish = Wish {
            ahead: 1.0,
            turn: 0.5,
            ..Wish::default()
        };
        s.fly(8.0);
        let mut before = s.given.push;
        s.levers = Levers {
            lift: None,
            ..s.thrusters.levers(s.body())
        };
        s.auto = Auto::NONE;
        for _ in 0..100 {
            s.tick();
            let change = (s.given.push - before).length() / s.body().mass();
            assert!(change < 1.0, "{auto:?} changes by {change} m/s2 in a tick");
            before = s.given.push;
        }
        assert!(s.lean() < 0.06);
    }
}

/// Many small nozzles side by side do exactly what one large one does, and cost no more.
#[test]
fn a_cluster_is_one_thruster() {
    let hull = Hull::build(&solid_box([14, 5, 7]), palette()).unwrap();
    let mut ship = Body::new(hull, DVec3::ZERO, DQuat::from_rotation_z(0.1));
    (ship.vel, ship.spin) = (DVec3::new(8.0, -1.0, 2.0), DVec3::new(0.1, 0.2, 0.0));
    let (makes, mut many) = kit(ship.mass(), 3);
    let mut cluster = Thrusters::new(&makes, &many).unwrap();
    many.reverse();
    let mut turned = Thrusters::new(&makes, &many).unwrap();
    assert_eq!((cluster.groups(), many.len()), (15, 45));
    // One of three times the strength in the middle of each cluster.
    let (strong, mut few) = kit(ship.mass(), 1);
    few.iter_mut().for_each(|t| t.at[1] = 2);
    let mut single = Thrusters::new(&strong, &few).unwrap();
    let (mut pilot, env, can) = (Pilot::default(), Env::default(), cluster.envelope(&ship));
    assert_eq!(turned.envelope(&ship), can);
    let near = |a: Wrench, b: Wrench| {
        let weight = ship.mass() * G;
        (a.push - b.push).length() < 1e-6 * weight && (a.turn - b.turn).length() < 1e-5 * weight
    };
    let alone = single.envelope(&ship);
    assert!(
        (alone.up / can.up - 1.0).abs() < 1e-6 && (alone.turn / can.turn - 1.0).length() < 1e-6
    );
    for i in 0..50 {
        let wish = Wish {
            ahead: 1.0,
            turn: (i % 3) as f64 - 1.0,
            ..Wish::default()
        };
        let order = pilot.steer(
            &ship,
            &env,
            &can,
            &MANNER,
            &Auto::human(2),
            (Levers::default(), wish),
        );
        let given = cluster.share_out(&ship, &order);
        let same = turned.share_out(&ship, &order);
        assert_eq!(given, same, "the order they come in does not matter");
        let one = single.share_out(&ship, &order);
        assert!(near(given, one), "{given:?} {one:?}");
        assert!(cluster.steps < STEPS, "{} steps", cluster.steps);
    }
}

/// No thruster is asked for more than its make can do at this speed, nor faster than that can follow, and all that is given
/// really comes from them.
#[test]
fn every_force_has_a_place() {
    let mut s = Ship::new(Auto::human(2), false);
    let (makes, all) = kit(s.body().mass(), 1);
    let mut last = [0.0; 15];
    for i in 0..400 {
        let on = |n: i32| ((i / 37 + n) % 3 - 1) as f64;
        s.wish = Wish {
            ahead: on(0),
            side: on(1),
            climb: on(2),
            turn: on(0) * on(1),
        };
        s.decide();
        let before = s.body();
        let (mut push, mut turn) = (DVec3::ZERO, DVec3::ZERO);
        let back = before.rot.conjugate();
        let own = |v: DVec3| back * v;
        for ((_, at, p, share), last) in s.thrusters.pushes(before).zip(&mut last) {
            let block = at.floor().to_array().map(|v| v as i32);
            assert!(before.hull().has_block(block));
            push += p;
            turn += (at - before.centre()).cross(p);

            let t = all
                .iter()
                .find(|t| t.at[0] == block[0] && t.at[2] == block[2])
                .unwrap();
            let make = &makes[t.make];
            if make.aim != Aim::Fin {
                let up = make.aim == Aim::Lift;
                let way = if up { own(DVec3::Y) } else { t.way };
                let arm = at - before.centre();
                let along = (own(before.vel) + own(before.spin).cross(arm)).dot(way) / make.top;
                let step = TICK / make.spool + 1e-9;
                let most = make.cruise * (1.0 - along).clamp(0.0, 3.0);
                let least = -make.back * make.cruise * (1.0 + along).clamp(0.0, 3.0);
                // When she goes faster it may be out of bounds, but then it goes back as fast as it can.
                let within = share < most + 1e-9 && share > least - 1e-9;
                let back = (share - *last).abs() > step - 2e-9;
                assert!(within || back, "{i}: {share} of {least} to {most}");
                assert!(
                    (share - *last).abs() <= step || i == 0,
                    "{i}: {last} to {share}"
                );
                let full = make.strongest * (1.0 + make.swing * make.swing * 2.0).sqrt();
                assert!(p.length() <= full * share.abs() * (1.0 + 1e-9));
                *last = share;
            }
        }
        let weight = before.mass() * G;
        assert!((push - s.given.push).length() < 1e-9 * weight);
        assert!((turn - s.given.turn).length() < 1e-9 * weight);
        s.go();
    }
}

/// Ships of the computer lose a push with what gave it, also while they are too fast for what is left.
#[test]
fn an_envelope_that_shrinks_takes_the_push_along() {
    let hull = Hull::build(&solid_box([14, 5, 7]), palette()).unwrap();
    let mut ship = Body::new(hull, DVec3::ZERO, DQuat::IDENTITY);
    let (makes, all) = kit(ship.mass(), 1);
    let only = |makes_left: &[usize]| {
        let left = all.iter().filter(|t| makes_left.contains(&t.make));
        let left: Vec<_> = left.copied().collect();
        Thrusters::new(&makes, &left).unwrap()
    };
    let far = Wrench {
        push: DVec3::splat(1e12),
        turn: DVec3::splat(1e12),
    };
    let order = |want| Order {
        want,
        weights: [1.0; 6],
        levers: None,
        ease: 1.0,
        along: [1.0, 0.0],
        wheel: DVec3::ZERO,
    };
    let full = only(&[0, 1, 2, 3]).envelope(&ship);
    let mut given = Wrench::default();
    (0..100).for_each(|_| full.follow(&ship, &mut given, &order(far)));
    assert!(given.push.cmpgt(DVec3::ZERO).all() && given.turn.cmpgt(DVec3::ZERO).all());
    let after = |left: &[usize]| {
        let mut given = given;
        let can = only(left).envelope(&ship);
        can.follow(&ship, &mut given, &order(far));
        given
    };
    assert_eq!(after(&[]), Wrench::default());
    assert_eq!(after(&[0, 2]).push.y, 0.0);
    assert_eq!(after(&[0, 1]).push.z, 0.0);
    assert!(after(&[1, 2]).push.x < 1e-6 * given.push.x);
    ship.vel.y = full.rises + 1.0;
    full.follow(&ship, &mut given, &order(far));
    assert_eq!(given.push.y, 0.0);
}

/// However many fins there are and however strong, they only slow a ship: she never gets faster by them nor is thrown the
/// other way.
#[test]
fn fins_only_ever_take_motion_away() {
    let hull = Hull::build(&solid_box([17, 3, 3]), palette()).unwrap();
    let mut ship = Body::new(hull, DVec3::ZERO, DQuat::from_rotation_y(0.3));
    let mass = ship.mass();
    let make = |strength: f64| Make {
        strongest: strength * mass,
        ..kit(1.0, 1).0[3]
    };
    let fin = |x| Thruster {
        at: [x, 1, 1],
        way: DVec3::Z,
        make: 0,
        power: 1.0,
    };
    let nothing = Order {
        want: Wrench::default(),
        weights: [1.0; 6],
        levers: None,
        ease: 1.0,
        along: [1.0, 0.0],
        wheel: DVec3::ZERO,
    };
    let side = ship.rot * DVec3::Z;
    let all: Vec<_> = [0, 4, 8, 12, 16].map(fin).into();
    let rows = [
        (all.clone(), 0.0),
        (all, 1.0),
        (vec![fin(16)], 2.0),
        (vec![fin(0), fin(4)], -3.0),
    ];
    for (fins, spins) in rows {
        for strength in [0.01, 1.0, 1000.0] {
            let mut t = Thrusters::new(&[make(strength)], &fins).unwrap();
            ship.vel = side * 10.0 + ship.rot * DVec3::X * 5.0;
            ship.spin = DVec3::new(0.1, spins, 0.0);
            for _ in 0..40 {
                let energy = |s: &Body| {
                    s.mass() * s.vel.length_squared() + s.spin.dot(s.world_inertia() * s.spin)
                };
                let (had, went) = (energy(&ship), ship.vel.dot(side));
                let given = t.share_out(&ship, &nothing);
                let faster = ship.rot * given.push * (TICK / mass);
                ship.vel += faster;
                let turn = ship.inv_world_inertia() * (ship.rot * given.turn);
                ship.spin += turn * TICK;
                assert!(
                    energy(&ship) <= had * (1.0 + 1e-9),
                    "{} fins {strength}",
                    fins.len()
                );
                let goes = ship.vel.dot(side);
                assert!(spins != 0.0 || fins.len() < 5 || (-1e-9..=went.max(1e-9)).contains(&goes));
            }
        }
    }
}

/// What a ship can do in the long run does not depend on how she moved when it was counted.
#[test]
fn an_envelope_is_the_same_in_flight() {
    let hull = Hull::build(&solid_box([14, 5, 7]), palette()).unwrap();
    let mut ship = Body::new(hull, DVec3::ZERO, DQuat::IDENTITY);
    let (makes, all) = kit(ship.mass(), 1);
    let mut t = Thrusters::new(&makes, &all[1..]).unwrap();
    let still = t.envelope(&ship);
    ship.vel = DVec3::new(35.0, 15.0, -4.0);
    (ship.spin, ship.rot) = (DVec3::splat(0.4), DQuat::from_rotation_z(0.5));
    assert_eq!(t.envelope(&ship), still);
}

/// Nonsense for a tick, or a place without weight, leaves nothing behind.
#[test]
fn nonsense_is_forgotten() {
    let hull = Hull::build(&solid_box([14, 5, 7]), palette()).unwrap();
    let mut ship = Body::new(hull, DVec3::ZERO, DQuat::from_rotation_z(0.1));
    ship.vel = DVec3::new(3.0, 0.5, 1.0);
    let (makes, all) = kit(ship.mass(), 1);
    let nan = f64::NAN;
    let good = Order {
        want: Wrench {
            push: DVec3::Y * ship.mass() * G,
            turn: DVec3::ZERO,
        },
        weights: [1.0; 6],
        levers: None,
        ease: 1.0,
        along: [1.0, 0.0],
        wheel: DVec3::ZERO,
    };
    let worst = Order {
        want: Wrench {
            push: DVec3::splat(nan),
            turn: DVec3::splat(f64::INFINITY),
        },
        weights: [nan, 0.0, -1.0, f64::INFINITY, 1.0, 1.0],
        levers: Some(Levers {
            engines: [nan, 7.0],
            wheel: nan,
            lift: Some(nan),
            trim: [nan; 2],
        }),
        ease: nan,
        along: [nan; 2],
        wheel: DVec3::splat(nan),
    };
    let mut hurt = Thrusters::new(&makes, &all).unwrap();
    let mut clean = hurt.clone();
    let given = hurt.share_out(&ship, &worst);
    assert!(given.push.is_finite() && given.turn.is_finite());
    for _ in 0..40 {
        hurt.share_out(&ship, &good);
        clean.share_out(&ship, &good);
    }
    let (a, b) = (hurt.given(), clean.given());
    assert!(
        (a.push - b.push).length() < 1e-5 * ship.mass() * G,
        "{a:?} {b:?}"
    );

    let can = clean.envelope(&ship);
    let still = Manner {
        turn: 0.0,
        side: 0.0,
        ..MANNER
    };
    ship.spin = DVec3::ZERO;
    for gravity in [-1.0, 0.0, 9.81, nan] {
        let env = Env {
            gravity,
            ..Env::default()
        };
        for generation in 0..=3 {
            let mut pilot = Pilot::default();
            let hands = (
                worst.levers.unwrap(),
                Wish {
                    ahead: nan,
                    ..Wish::default()
                },
            );
            for hands in [hands, Default::default()] {
                let order = pilot.steer(&ship, &env, &can, &still, &Auto::fae(generation), hands);
                let want = order.want;
                assert!(
                    want.push.is_finite() && want.turn.is_finite(),
                    "{gravity} {generation}"
                );
                pilot.told(&ship, &env, clean.share_out(&ship, &order));
            }
        }
    }

    // Neither a control that makes no sense nor bad news of what was given.
    let (env, hands) = (Env::default(), Default::default());
    let auto = Auto::human(2);
    let (mut hurt, mut clean) = (Pilot::default(), Pilot::default());
    let mut t = Thrusters::new(&makes, &all).unwrap();
    for bad in [
        Auto {
            strength: nan,
            ..auto
        },
        Auto {
            strength: -1.0,
            slow: 0.0,
            ..auto
        },
        Auto {
            slow: nan,
            wheel: nan,
            generation: 200,
            ..auto
        },
    ] {
        let want = hurt.steer(&ship, &env, &can, &MANNER, &bad, hands).want;
        assert!(want.push.is_finite() && want.turn.is_finite(), "{bad:?}");
    }
    let nonsense = Wrench {
        push: DVec3::ZERO,
        turn: DVec3::splat(nan),
    };
    hurt.told(&ship, &env, nonsense);
    let mut last = [Wrench::default(); 2];
    for _ in 0..100 {
        for (pilot, last) in [&mut hurt, &mut clean].into_iter().zip(&mut last) {
            let order = pilot.steer(&ship, &env, &can, &MANNER, &auto, hands);
            pilot.told(&ship, &env, t.share_out(&ship, &order));
            *last = order.want;
        }
    }
    let [a, b] = last;
    let weight = ship.mass() * G;
    assert!((a.push - b.push).length() < 1e-2 * weight, "{a:?} {b:?}");
    assert!((a.turn - b.turn).length() < 1e-2 * weight, "{a:?} {b:?}");

    // What can never be computed with is refused at once, by its number.
    let with = |t: Thruster| Thrusters::new(&makes, &[all[0], t]).err();
    assert_eq!(with(all[0]), Some(1), "a cell twice");
    for far in [i32::MIN, i32::MAX] {
        let at = [far, 0, 0];
        assert_eq!(with(Thruster { at, ..all[1] }), Some(1));
    }
    assert_eq!(with(Thruster { make: 9, ..all[1] }), Some(1));
    assert_eq!(
        with(Thruster {
            power: nan,
            ..all[1]
        }),
        Some(1)
    );
    assert_eq!(
        with(Thruster {
            way: DVec3::ONE,
            ..all[1]
        }),
        Some(1)
    );
    for bad in [
        Make {
            cost: 0.0,
            ..makes[0]
        },
        Make {
            top: nan,
            ..makes[0]
        },
        Make {
            strongest: 0.0,
            ..makes[0]
        },
        Make {
            spool: -1.0,
            ..makes[0]
        },
    ] {
        assert_eq!(Thrusters::new(&[bad], &all[..1]).err(), Some(0));
    }
}

/// The levers as they are read when a control lets go keep every thruster at what it does, at any speed.
#[test]
fn levers_taken_over_change_nothing() {
    let hull = Hull::build(&solid_box([14, 5, 7]), palette()).unwrap();
    let mut ship = Body::new(hull, DVec3::ZERO, DQuat::IDENTITY);
    let (makes, all) = kit(ship.mass(), 1);
    // The same with engines that point astern, and so push her back at full power.
    let mut aft = all.clone();
    let mains = aft.iter_mut().filter(|t| t.make == 0);
    mains.for_each(|t| t.way = -t.way);
    for (speed, climbs, engine, all) in [
        (20.0, 5.0, 0.8, &all),
        (20.0, -9.0, -0.5, &all),
        (-10.0, 0.0, 1.0, &all),
        (0.0, 0.0, 0.3, &all),
        (20.0, 0.0, -0.7, &aft),
        (-5.0, 0.0, 0.4, &aft),
    ] {
        ship.vel = DVec3::new(speed, climbs, 0.0);
        let mut t = Thrusters::new(&makes, all).unwrap();
        let hold = |levers| Order {
            want: Wrench::default(),
            weights: [1e-9; 6],
            levers: Some(levers),
            ease: 1.0,
            along: [1.0, 0.0],
            wheel: DVec3::ZERO,
        };
        let said = Levers {
            engines: [engine; 2],
            lift: Some(0.6),
            ..Levers::default()
        };
        for _ in 0..40 {
            t.share_out(&ship, &hold(said));
        }
        let (given, mut levers) = (t.given(), t.levers(&ship));
        assert!((levers.engines[0] - engine).abs() < 1e-3, "{levers:?}");
        assert!((levers.lift.unwrap() - 0.6).abs() < 1e-3, "{levers:?}");
        for _ in 0..40 {
            t.share_out(&ship, &hold(levers));
            levers = t.levers(&ship);
        }
        let off = (t.given().push - given.push).length();
        assert!(
            off < 5e-3 * ship.mass() * G,
            "{speed}: {given:?} {:?}",
            t.given()
        );
    }
}

/// How long her side jets need counts for the way to the side, also where she is as fast to the side as ahead.
#[test]
fn each_way_has_its_own_time() {
    let s = Ship::new(Auto::NONE, false);
    let mut can = s.can;
    (can.push_lag.x, can.push_lag.z) = (0.3, 3.0);
    let asks = |side| {
        let manner = Manner { side, ..MANNER };
        let wish = Wish {
            side: 0.2 * MANNER.ahead / side,
            ..Wish::default()
        };
        let hands = (Levers::default(), wish);
        let (env, auto) = (Env::default(), Auto::human(2));
        let mut pilot = Pilot::default();
        let order = pilot.steer(s.body(), &env, &can, &manner, &auto, hands);
        order.want.push.z
    };
    assert!((asks(MANNER.ahead) / asks(1.001 * MANNER.ahead) - 1.0).abs() < 1e-3);
}

/// A ship as the host has it, with one call a tick.
struct Hosted {
    world: World,
    ship: SlotHandle,
    drive: Drive,
}

impl Hosted {
    fn new() -> Self {
        let ship = Ship::new(Auto::NONE, false);
        let (makes, all) = kit(ship.body().mass(), 1);
        Self {
            drive: Drive::new(Thrusters::new(&makes, &all).unwrap()),
            world: ship.world,
            ship: ship.ship,
        }
    }

    fn body(&self) -> &Body {
        self.world.get(self.ship).unwrap()
    }

    /// Sine of the lean.
    fn lean(&self) -> f64 {
        (self.body().rot * DVec3::Y).with_y(0.0).length()
    }

    fn fly(&mut self, seconds: f64, ask: Option<&Ask>) {
        for _ in 0..(seconds / TICK).round() as usize {
            let env = self.world.env;
            let mut ship = self.world.get_mut(self.ship).unwrap();
            self.drive.steer(&mut ship, &env, ask);
            assert!(self.drive.thrusters.steps < STEPS, "shared out badly");
            let given = self.drive.thrusters.given();
            assert!(given.push.is_finite() && given.turn.is_finite());
            self.world.step().unwrap();
        }
    }
}

/// A gyro takes its time, both ways. When it is gone, the levers stay where it had them until a hand moves one.
#[test]
fn a_control_wakes_and_runs_down() {
    let mut s = Hosted::new();
    let mut ask = Ask {
        generation: 2,
        people: People::Dwarven,
        ..Ask::default()
    };
    ask.wish.ahead = 1.0;
    s.fly(7.8, Some(&ask));
    assert_eq!(s.drive.told().generation, 0, "it wakes for eight seconds");
    assert!(s.body().vel.length() < 0.1, "and the wish waits");
    s.fly(10.0, Some(&ask));
    assert_eq!(s.drive.told().generation, 2);
    assert!(s.body().vel.x > 5.0);
    ask.generation = 0;
    s.fly(19.8, Some(&ask));
    assert_eq!(s.drive.told().generation, 2, "it runs on without power");
    s.fly(1.0, Some(&ask));
    let (told, going) = (*s.drive.told(), s.body().vel.x);
    assert_eq!(told.generation, 0);
    assert!(told.levers.lift.is_some(), "{told:?}");
    s.fly(4.0, Some(&ask));
    assert!(
        (s.body().vel.x - going).abs() < 1.0,
        "she goes on as before"
    );
    // The hand takes the levers from where they stand, and that changes nothing.
    ask.levers = s.drive.told().levers;
    s.fly(1.0, Some(&ask));
    assert_eq!(s.drive.told().levers, ask.levers);
    ask.levers.engines = [-1.0; 2];
    s.fly(1.0, Some(&ask));
    assert!(s.body().vel.x < going - 1.0, "now the hand has her");
}

/// A control that fails at full push with nobody at the helm does not leave the engines running, nor do they start again
/// when somebody comes and touches nothing.
#[test]
fn a_ship_that_is_left_alone_stops_pushing() {
    let mut s = Hosted::new();
    let mut ask = Ask {
        generation: 2,
        ..Ask::default()
    };
    ask.wish.ahead = 1.0;
    s.fly(2.0, Some(&ask));
    ask.generation = 0;
    while s.drive.told().generation > 0 {
        s.fly(TICK, Some(&ask));
    }
    assert!(s.drive.told().levers.engines[0] > 0.3);
    s.fly(2.0, None);
    assert_eq!(s.drive.told().levers.engines, [0.0; 2]);
    assert!(s.drive.told().push < 0.05, "{:?}", s.drive.told());
    s.fly(1.0, Some(&ask));
    assert!(s.drive.told().push < 0.05, "{:?}", s.drive.told());
}

/// The bound counts what the engines really push, not what the levers say on average.
#[test]
fn a_bound_holds_with_engines_that_differ() {
    // One engine on the centre line, or two of which one has little power.
    for alone in [true, false] {
        let mut s = Hosted::new();
        let (makes, mut all) = kit(s.body().mass(), 1);
        if alone {
            all.retain(|t| t.make != 0 || t.at[2] == 1);
            let main = all.iter_mut().find(|t| t.make == 0).unwrap();
            // At the height of the middle, where the fin was.
            main.at = [0, 2, 3];
            all.retain(|t| t.make != 3);
        } else {
            all.iter_mut().find(|t| t.make == 0).unwrap().power = 0.1;
        }
        s.drive = Drive::new(Thrusters::new(&makes, &all).unwrap());
        let mut ask = Ask::default();
        for engines in [[1.0, -1.0], [-1.0, 1.0]] {
            ask.levers.engines = engines;
            ask.bound = Some((DVec3::X, 0.0));
            for _ in 0..200 {
                s.fly(TICK, Some(&ask));
                assert!(
                    s.body().vel.x < 0.15,
                    "{alone} {engines:?}: {}",
                    s.body().vel
                );
            }
        }
    }
}

/// Amidships the lever for the lift means the same whether the cores had power when they were named or got it later.
#[test]
fn cores_may_get_their_power_later() {
    let climbs = |first: f64| {
        let mut s = Hosted::new();
        let (makes, mut all) = kit(s.body().mass(), 1);
        all.iter_mut().for_each(|t| t.power = first);
        s.drive = Drive::new(Thrusters::new(&makes, &all).unwrap());
        s.drive.set_power((0..all.len()).map(|i| (i, 1.0)));
        s.fly(4.0, Some(&Ask::default()));
        s.body().vel.y
    };
    let full = climbs(1.0);
    assert!(full.abs() < 1.5, "{full}");
    assert_eq!(climbs(0.0), full);
    assert_eq!(climbs(0.5), full);
}

/// Naming them again with another bow leaves every engine as warm as it was.
#[test]
fn another_bow_keeps_the_engines_running() {
    let mut s = Hosted::new();
    let mut ask = Ask::default();
    (ask.levers.engines, ask.levers.wheel) = ([1.0; 2], 0.5);
    s.fly(2.0, Some(&ask));
    let (makes, all) = kit(s.body().mass(), 1);
    let pushes = |t: &Thrusters, bow: Quarter, s: &Hosted| {
        let seen = hearthcrag::thrusters::Seen::of(s.body(), bow);
        let own = |p: (usize, DVec3, DVec3, f64)| (bow.to_own(p.1), bow.to_own(p.2));
        let mut all: Vec<_> = t.pushes(seen).map(own).collect();
        all.sort_by(|a, b| a.0.to_array().partial_cmp(&b.0.to_array()).unwrap());
        all
    };
    let before = pushes(&s.drive.thrusters, Quarter(0), &s);
    assert!(before.iter().any(|p| p.1.x > 1e6));
    for quarter in [1, 3, 2, 0] {
        let bow = Quarter(quarter);
        let named = Thrusters::turned(&makes, &all, bow).unwrap();
        s.drive.refit(named);
        let after = pushes(&s.drive.thrusters, bow, &s);
        for (a, b) in before.iter().zip(&after) {
            assert!(
                a.0.distance(b.0) < 1e-9 && a.1.distance(b.1) < 1.0,
                "{quarter}: {a:?} {b:?}"
            );
        }
    }
}

/// Without jets to the side she can still brake along her length, and says so.
#[test]
fn a_ship_without_jets_can_brake() {
    let mut s = Hosted::new();
    let (makes, mut all) = kit(s.body().mass(), 1);
    all.retain(|t| t.make != 2);
    s.drive = Drive::new(Thrusters::new(&makes, &all).unwrap());
    let mut ask = Ask::default();
    ask.levers.engines = [1.0; 2];
    s.fly(2.0, Some(&ask));
    assert!(s.drive.told().brake > 2.0, "{:?}", s.drive.told());
}

/// Whoever steers and however hard: she is never faster along the bound than the host allows, and stops as soon as the told
/// numbers promise.
#[test]
fn a_bound_holds_against_every_helm() {
    for generation in 0..=3 {
        for turned in [0.0f64, 0.7] {
            let mut s = Hosted::new();
            let mut ask = Ask {
                generation,
                ..Ask::default()
            };
            (ask.levers.engines, ask.wish.ahead) = ([1.0; 2], 1.0);
            let way = DVec3::new(turned.cos(), 0.0, turned.sin());
            ask.bound = Some((way, 6.0));
            let mut most = 0.0f64;
            for _ in 0..300 {
                s.fly(TICK, Some(&ask));
                most = most.max(s.body().vel.dot(way));
            }
            assert!(
                (5.0..6.05).contains(&most),
                "generation {generation}: {most}"
            );

            ask.bound = None;
            s.fly(6.0, Some(&ask));
            ask.bound = Some((way, 0.0));
            let (at, going) = (s.body().pos, s.body().vel.dot(way));
            assert!(going > 5.0, "generation {generation}, {turned}: {going}");
            s.fly(TICK, Some(&ask));
            let (brake, after) = (0.8 * s.drive.told().brake, s.drive.told().brakes_after);
            s.fly(20.0, Some(&ask));
            let took = (s.body().pos - at).dot(way);
            let promised = going * going / (2.0 * brake) + going * 4.0 * after;
            assert!(
                took < promised,
                "generation {generation}: {took} of {promised}"
            );
            let left = s.body().vel.dot(way);
            assert!(
                left < 0.1,
                "generation {generation}, {turned}: {left}, {took} of {promised}"
            );
        }
    }
}

/// With nobody at the helm the engines stop. Less power is less push, and a lost block gives none whatever it is said to
/// get.
#[test]
fn power_and_an_empty_helm() {
    let mut s = Hosted::new();
    let mut ask = Ask::default();
    ask.levers.engines = [1.0; 2];
    s.fly(2.0, Some(&ask));
    let full = s.drive.told().power;
    let (_, all) = kit(1.0, 1);
    let mains = || (0..all.len()).filter(|&i| all[i].make == 0);
    s.drive.set_power(mains().map(|i| (i, 0.5)));
    s.fly(2.0, Some(&ask));
    assert!(s.drive.told().power < 0.9 * full);
    let lost = mains().next().unwrap();
    let groups: Vec<usize> = s.drive.thrusters.group_of().collect();
    s.world.hit(s.ship, &[all[lost].at]);
    s.drive.set_power([(lost, 1.0)].into_iter());
    s.fly(1.0, Some(&ask));
    let left = s.drive.thrusters.pushes(s.body());
    assert!(left.map(|p| p.0).all(|group| group != groups[lost]));
    s.fly(3.0, None);
    assert!(s.drive.told().push < 0.05, "{:?}", s.drive.told());
}

/// A ship may be built with her bow any way. She flies the same.
#[test]
fn the_bow_may_point_anywhere() {
    let fly = |quarter: u8, start: DQuat| {
        let bow = Quarter(quarter);
        let own = |at: [i32; 3]| {
            let middle = DVec3::from_array(at.map(|v| f64::from(v) + 0.5));
            bow.to_own(middle).to_array().map(|v| v.floor() as i32)
        };
        let blocks = solid_box([14, 5, 7])
            .into_iter()
            .map(|b| Block { at: own(b.at), ..b });
        let hull = Hull::build(&blocks.collect::<Vec<_>>(), palette()).unwrap();
        let body = Body::new(hull, DVec3::Y * 1000.0, start);
        let (makes, all) = kit(body.mass(), 1);
        let turned = |t: Thruster| Thruster {
            at: own(t.at),
            way: bow.to_own(t.way),
            ..t
        };
        let all: Vec<_> = all.into_iter().map(turned).collect();
        let mut world = scenery::world(empty_sky(), Env::default(), 1);
        let ship = world.insert(1, Box::new(body)).unwrap();
        let mut s = Hosted {
            drive: Drive::new(Thrusters::turned(&makes, &all, bow).unwrap()),
            world,
            ship,
        };
        let mut ask = Ask {
            generation: 2,
            ..Ask::default()
        };
        (ask.wish.ahead, ask.wish.turn) = (1.0, 0.3);
        s.fly(5.0, Some(&ask));
        s.world.hit(ship, &[all[0].at]);
        s.fly(5.0, Some(&ask));
        (s.body().vel, s.drive.told().power)
    };
    let (vel, power) = fly(0, DQuat::IDENTITY);
    assert!(vel.length() > 10.0);
    for quarter in 1..4 {
        // Laid so that the bow is the same way in the world.
        let back = DQuat::from_rotation_y(-f64::from(quarter) * std::f64::consts::FRAC_PI_2);
        let (other, needs) = fly(quarter, back);
        assert!(vel.distance(other) < 1e-3, "{quarter}: {vel} {other}");
        assert!((needs / power - 1.0).abs() < 1e-3);
    }
}

/// Which of two opposite ways a jet, a rudder or a fin is named by does not matter.
#[test]
fn a_part_that_works_both_ways_may_be_named_either_way() {
    let hull = Hull::build(&solid_box([14, 5, 7]), palette()).unwrap();
    let mut ship = Body::new(hull, DVec3::ZERO, DQuat::IDENTITY);
    (ship.vel, ship.spin) = (DVec3::new(9.0, 0.0, 2.0), DVec3::Y * 0.1);
    let (mut makes, mut all) = kit(ship.mass(), 1);
    makes.push(Make {
        aim: Aim::Vane,
        strongest: 0.01 * ship.mass(),
        ..makes[2]
    });
    all.push(Thruster {
        at: [0, 2, 2],
        make: 4,
        ..*all.last().unwrap()
    });
    let mut other = all.clone();
    for t in other.iter_mut().filter(|t| t.make >= 2 && t.at[2] < 4) {
        t.way = -t.way;
    }
    assert_ne!(all, other);
    let [mut a, mut b] = [&all, &other].map(|t| Thrusters::new(&makes, t).unwrap());
    for wheel in [1.0, -0.6, 0.0] {
        let order = Order {
            want: Wrench::default(),
            weights: [1e-9; 6],
            levers: Some(Levers {
                wheel,
                ..Levers::default()
            }),
            ease: 1.0,
            along: [1.0, 0.0],
            wheel: DVec3::ZERO,
        };
        for _ in 0..20 {
            let (one, two) = (a.share_out(&ship, &order), b.share_out(&ship, &order));
            let off = (one.push - two.push).length() + (one.turn - two.turn).length();
            assert!(off < 1e-6 * ship.mass() * G, "{one:?} {two:?}");
        }
        assert!(wheel == 0.0 || a.given().turn.y * wheel < 0.0);
    }
}

/// Whoever takes the wheel of a ship that was held by other means finds her lift running: she does not drop.
#[test]
fn taking_the_wheel_does_not_drop_her() {
    for generation in [0, 2] {
        let mut s = Hosted::new();
        let env = s.world.env;
        let start = s.body().pos.y;
        for i in 0..260 {
            let hold = Helm {
                velocity: DVec3::Y * if i < 60 { 2.0 } else { 0.0 },
                facing: DQuat::IDENTITY,
                max_accel: 6.0,
                max_turn: 0.5,
            };
            hold.steer(s.world.get_mut(s.ship).unwrap(), &env, 1.0);
            s.drive.stand_by(&s.world.get_mut(s.ship).unwrap(), &env);
            s.world.step().unwrap();
        }
        let height = s.body().pos.y;
        assert!(height > start + 4.0);
        let ask = Ask {
            generation,
            ..Ask::default()
        };
        for _ in 0..100 {
            s.fly(TICK, Some(&ask));
            let off = s.body().pos.y - height;
            assert!(off.abs() < 0.1, "generation {generation}: {off}");
        }
    }
}

/// A ship without jets steers with her engines alone, also when one of two is lost at full push.
#[test]
fn engines_that_swing_hold_the_course() {
    for generation in [0, 2, 3] {
        let mut s = Hosted::new();
        let (mut makes, mut all) = kit(s.body().mass(), 1);
        all.retain(|t| t.make != 2);
        // A rudder for when she is fast and her engines have little left to do.
        makes.push(Make {
            aim: Aim::Vane,
            strongest: 0.01 * s.body().mass(),
            ..makes[2]
        });
        all.push(Thruster {
            at: [0, 2, 2],
            way: DVec3::Z,
            make: 4,
            power: 1.0,
        });
        s.drive = Drive::new(Thrusters::new(&makes, &all).unwrap());
        let mut ask = Ask {
            generation,
            ..Ask::default()
        };
        (ask.levers.engines, ask.wish.ahead) = ([1.0; 2], 1.0);
        s.fly(2.0, Some(&ask));
        let lost = all.iter().find(|t| t.make == 0).unwrap().at;
        s.world.hit(s.ship, &[lost]);
        for i in 0..400 {
            s.fly(TICK, Some(&ask));
            let bow = s.body().rot * DVec3::X;
            let most = if generation == 0 { 0.25 } else { 0.05 };
            assert!(
                bow.z.abs() < most,
                "generation {generation}, tick {i}: {bow}"
            );
        }
        assert!(s.body().vel.x > 12.0, "{generation}: {}", s.body().vel);

        // By hand nobody holds the course, she only comes round slowly. With a control she is back on it, and also turns.
        if generation >= 2 {
            let bow = s.body().rot * DVec3::X;
            assert!(bow.z.abs() < 1e-3, "{generation}: {bow}");
            s.drive.turn_to(DVec3::new(1.0, 0.0, 0.5));
            // With a rudder and one engine that has little left to do that is slow.
            s.fly(6.0, Some(&ask));
            let bow = s.body().rot * DVec3::X;
            assert!(
                (0.1..0.55).contains(&(bow.z / bow.x)),
                "{generation}: {bow}"
            );
        }
    }
}

/// Where an edge lies across her way, an engine that only pushes ahead is held back all the same, whoever steers.
#[test]
fn a_bound_across_holds_without_jets() {
    for generation in 0..=3 {
        // At half a right angle, and nearly along her way.
        for side in [1.0, -1.0, 50.0, -50.0] {
            let mut s = Hosted::new();
            let (mut makes, mut all) = kit(s.body().mass(), 1);
            all.retain(|t| t.make < 2);
            all.retain(|t| t.make != 0 || t.at[2] == 1);
            makes[0].swing = 0.0;
            all.iter_mut().find(|t| t.make == 0).unwrap().at = [0, 2, 3];
            s.drive = Drive::new(Thrusters::new(&makes, &all).unwrap());
            let way = DVec3::new(1.0, 0.0, side).normalize();
            let mut ask = Ask {
                generation,
                bound: Some((way, 0.0)),
                ..Ask::default()
            };
            // The control has woken up before.
            s.fly(1.5, Some(&ask));
            (ask.levers.engines, ask.wish.ahead) = ([1.0; 2], 1.0);
            for _ in 0..400 {
                s.fly(TICK, Some(&ask));
                let going = s.body().vel.dot(way);
                assert!(going < 0.1, "generation {generation}, {side}: {going}");
            }
        }
    }
}

/// Without jets a control still turns her the way the player wishes, both ways and at every speed.
#[test]
fn a_wish_turns_a_ship_without_jets() {
    for generation in [2, 3] {
        for way in [1.0, -1.0] {
            let mut s = Hosted::new();
            let (makes, mut all) = kit(s.body().mass(), 1);
            all.retain(|t| t.make != 2);
            s.drive = Drive::new(Thrusters::new(&makes, &all).unwrap());
            let mut ask = Ask {
                generation,
                ..Ask::default()
            };
            ask.wish.ahead = 1.0;
            s.fly(1.5, Some(&ask));
            ask.wish.turn = way;
            s.fly(1.5, Some(&ask));
            let bow = s.body().rot * DVec3::X;
            let turned = bow.z.atan2(bow.x) * way;
            assert!(turned > 0.3, "generation {generation}, {way}: {turned}");
            assert!(s.lean() < 0.1);
        }
    }
}

/// Held back at an edge with a lift core lost, she keeps her height as well.
#[test]
fn a_bound_does_not_cost_the_height() {
    for people in [People::Human, People::Fae] {
        let mut s = Hosted::new();
        let mut ask = Ask {
            generation: 2,
            people,
            ..Ask::default()
        };
        ask.wish.ahead = 1.0;
        s.fly(5.0, Some(&ask));
        let (_, all) = kit(1.0, 1);
        let core = all.iter().filter(|t| t.make == 1).nth(1).unwrap().at;
        s.world.hit(s.ship, &[core]);
        ask.bound = Some((DVec3::X, 2.0));
        let height = s.body().pos.y;
        for i in 0..400 {
            s.fly(TICK, Some(&ask));
            let off = s.body().pos.y - height;
            assert!(off.abs() < 1.5, "{people:?} {i}: {off}");
        }
        assert!(s.body().vel.x < 2.1);
    }
}
