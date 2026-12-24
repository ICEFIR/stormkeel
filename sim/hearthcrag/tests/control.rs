//! What a player may rely on when a ship is flown: by hand, with a control of any generation, or by nobody aboard.

use glam::{DQuat, DVec3};
use hearthcrag::body::{Body, Env};
use hearthcrag::drive::{Ask, Drive, People};
use hearthcrag::hull::{Block, Hull};
use hearthcrag::pilot::{Auto, Manner, Pilot, Wish};
use hearthcrag::scenery::{self, empty_sky, palette, solid_box};
use hearthcrag::thrusters::{
    Aim, Envelope, Levers, Make, Quarter, Thruster, Thrusters, Wrench, carry_out,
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
        let mut thrusters = Thrusters::new(&makes, &all);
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
    let mut cluster = Thrusters::new(&makes, &many);
    many.reverse();
    let mut turned = Thrusters::new(&makes, &many);
    assert_eq!((cluster.groups(), many.len()), (15, 45));
    let (mut pilot, env, can) = (Pilot::default(), Env::default(), cluster.envelope(&ship));
    assert_eq!(turned.envelope(&ship), can);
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
        assert_eq!(
            cluster.share_out(&ship, &order),
            turned.share_out(&ship, &order),
            "the order they come in does not matter"
        );
        assert!(cluster.steps < 30, "{} steps", cluster.steps);
    }
}

/// No thruster is asked for more than it can do, and all that is given really comes from them.
#[test]
fn every_force_has_a_place() {
    let mut s = Ship::new(Auto::human(2), false);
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
        for (_, at, p, share) in s.thrusters.pushes(before) {
            let block = at.floor().to_array().map(|v| v as i32);
            assert!(share.abs() <= 3.0 && before.hull().has_block(block));
            push += p;
            turn += (at - before.centre()).cross(p);
        }
        let weight = before.mass() * G;
        assert!((push - s.given.push).length() < 1e-9 * weight);
        assert!((turn - s.given.turn).length() < 1e-9 * weight);
        s.go();
    }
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
            drive: Drive::new(Thrusters::new(&makes, &all)),
            world: ship.world,
            ship: ship.ship,
        }
    }

    fn body(&self) -> &Body {
        self.world.get(self.ship).unwrap()
    }

    fn fly(&mut self, seconds: f64, ask: Option<&Ask>) {
        for _ in 0..(seconds / TICK).round() as usize {
            let env = self.world.env;
            let mut ship = self.world.get_mut(self.ship).unwrap();
            self.drive.steer(&mut ship, &env, ask);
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
                (5.0..6.3).contains(&most),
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
            drive: Drive::new(Thrusters::turned(&makes, &all, bow)),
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
