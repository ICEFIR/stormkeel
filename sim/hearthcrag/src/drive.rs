//! All that flies one ship: her thrusters, whoever steers them, and what is told of it.
//!
//! The host names the thrusters once and says every tick what it asks for. An automatic control wakes and runs down here,
//! so the host only says whether there is one with power. When it is gone, the levers stay where it had them until a hand
//! moves one.

use glam::DVec3;

use crate::body::{Env, ShipMut};
use crate::pilot::{Auto, Manner, Pilot, Wish};
use crate::thrusters::{Envelope, Levers, Order, Seen, Thrusters, Wrench};
use crate::world::TICK;

/// Radians per second at full wheel for a ship that turns faster by 1 rad/s² each second, and metres per second for one
/// that gets faster by 1 m/s². Both grow with the root, so that every ship needs about as long as she looks.
const TURNS: f64 = 0.8;
const MOVES: f64 = 2.4;
/// Share of the speed at which the main thrusters can push no more that a full wish asks for.
const CRUISES: f64 = 0.5;
/// How much it matters to stay below a speed that the host allows: more than all but to stay level. Less would let levers at
/// full ahead creep over it.
const BOUND: f64 = 1000.0;

/// Whose control it is.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum People {
    #[default]
    Human,
    Dwarven,
    Fae,
}

/// What is asked for in one tick.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Ask {
    pub levers: Levers,
    pub wish: Wish,
    /// Of the control that has power now, 0 for none.
    pub generation: u8,
    pub people: People,
    /// A level direction in the world, of length 1, and the highest speed along it. Whoever steers, she keeps to it as well
    /// as her thrusters can.
    pub bound: Option<(DVec3, f64)>,
}

/// What a helm shows, and what the host has to know.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Told {
    /// Share of what she can lift, push ahead or astern, and turn that is in use.
    pub lift: f64,
    pub push: f64,
    pub turn: f64,
    /// All that she can lift, next to her weight. Below 1 she sinks.
    pub reserve: f64,
    /// How hard she could brake against the bound, or without one against the way she goes, in m/s², and the seconds until
    /// the thrusters do.
    pub brake: f64,
    pub brakes_after: f64,
    /// Watts of thrusters and control.
    pub power: f64,
    /// Where the levers stand.
    pub levers: Levers,
    /// Of the control that flies her now. It comes later than its power and goes later.
    pub generation: u8,
}

#[derive(Clone, Debug)]
pub struct Drive {
    pub thrusters: Thrusters,
    pilot: Pilot,
    can: Envelope,
    /// Something changed since that was counted.
    stale: bool,
    auto: Auto,
    /// Seconds that a control has had power and not woken up, and for which the one that flies her still can.
    awake: f64,
    left: f64,
    /// Where the levers stood when a control let go: those of the hand and those of the control. The latter count until
    /// the hand moves one.
    kept: Option<(Levers, Levers)>,
    given: Wrench,
    last: Ask,
    told: Told,
}

impl Drive {
    pub fn new(thrusters: Thrusters) -> Self {
        Self {
            thrusters,
            pilot: Pilot::default(),
            can: Envelope::default(),
            stale: true,
            auto: Auto::NONE,
            awake: 0.0,
            left: 0.0,
            kept: None,
            given: Wrench::default(),
            last: Ask::default(),
            told: Told::default(),
        }
    }

    /// Other thrusters from now on. Whoever steers goes on, and what was there before keeps pushing as it did.
    pub fn refit(&mut self, mut thrusters: Thrusters) {
        thrusters.take_over(&self.thrusters);
        (self.thrusters, self.stale) = (thrusters, true);
    }

    pub fn told(&self) -> &Told {
        &self.told
    }

    /// See [`Thrusters::set_power`].
    pub fn set_power(&mut self, powers: impl Iterator<Item = (usize, f64)>) {
        self.stale |= self.thrusters.set_power(powers);
    }

    /// Someone who steers can say so before a gun fires, see [`Pilot::brace`].
    pub fn brace(&mut self, impulse: DVec3, ticks: f64) {
        self.pilot.brace(impulse, ticks);
    }

    /// Wakes a control, or lets it run down.
    fn switch(&mut self, ask: &Ask) {
        let there = match ask.people {
            People::Human => Auto::human(ask.generation),
            People::Dwarven => Auto::dwarven(ask.generation),
            People::Fae => Auto::fae(ask.generation),
        };
        if ask.generation > 0 {
            self.awake += TICK;
            if self.auto.generation > 0 || self.awake >= there.wakes {
                (self.auto, self.left, self.kept) = (there, there.fades, None);
            }
        } else {
            self.awake = 0.0;
            self.left -= TICK;
            if self.auto.generation > 0 && self.left <= 0.0 {
                self.auto = Auto::NONE;
            }
        }
    }

    /// Pushes and turns the ship in the next tick. Without anything asked she is left to herself: the engines stop, the
    /// wheel is amidships, and a control stays what it was.
    pub fn steer(&mut self, ship: &mut ShipMut, env: &Env, ask: Option<&Ask>) {
        let ask = ask.copied().unwrap_or(Ask {
            levers: Levers {
                engines: [0.0; 2],
                wheel: 0.0,
                ..self.last.levers
            },
            wish: Wish::default(),
            ..self.last
        });
        if ship.body().waits().is_some() {
            // She stands still whatever pushes her, and nothing can be learned from that.
            self.pilot.look_away();
            return;
        }
        let gone = self.thrusters.check(ship.body().hull());
        let seen = &Seen::of(ship.body(), self.thrusters.bow);
        if gone || self.stale {
            self.can = self.thrusters.envelope(*seen);
            self.stale = false;
        }
        let had = self.auto.generation;
        self.switch(&ask);
        if had >= 2 && self.auto.generation < 2 {
            self.kept = Some((self.last.levers, self.thrusters.levers(*seen)));
        }
        self.kept = self.kept.filter(|(hand, _)| *hand == ask.levers);
        let levers = self.kept.map_or(ask.levers, |k| k.1);
        let manner = self.manner(seen);
        let hands = (levers, ask.wish);
        let pilot = &mut self.pilot;
        let mut order = pilot.steer(*seen, env, &self.can, &manner, &self.auto, hands);
        if let Some(bound) = ask.bound {
            self.keep_to(seen, bound, &mut order);
        }
        self.given = self.thrusters.share_out(*seen, &order);
        self.pilot.told(*seen, env, self.given);
        self.tell(seen, env, &ask, levers);
        self.last = ask;
        ship.force += seen.rot * self.given.push;
        ship.torque += seen.rot * self.given.turn;
    }

    /// How fast she goes at full wish, by what she can do.
    fn manner(&self, ship: &Seen) -> Manner {
        let mass = ship.mass;
        let climbs = (self.can.up / mass - crate::thrusters::G).max(0.1);
        Manner {
            ahead: (CRUISES * self.can.fastest).max(1.0),
            side: MOVES * (self.can.side / mass).sqrt().max(0.1),
            climb: MOVES * climbs.sqrt(),
            turn: TURNS * (self.can.turn.y / ship.inertia.y_axis.y).sqrt().max(0.01),
        }
    }

    /// Changes what is asked where it would make her faster than she may be.
    fn keep_to(&self, ship: &Seen, (way, most): (DVec3, f64), order: &mut Order) {
        let own = ship.rot.conjugate() * way;
        let time = (3.0 * own.abs().dot(self.can.push_lag)).max(3.0 * TICK);
        let allowed = (most - ship.vel.dot(way)) / time;
        let mut push = ship.rot * order.want.push;
        // By hand nobody wants a push along the ground. The levers give it: soon as much as they say. While she is held back
        // they do not drive her along the edge either, or the side jets would have to make up for it.
        if let Some(Levers {
            engines: [a, b], ..
        }) = order.levers
        {
            let says = (a + b) / 2.0;
            let full = if says > 0.0 {
                self.can.ahead
            } else {
                self.can.astern
            };
            let along = ship.rot * DVec3::new(says * full, 0.0, self.given.push.z);
            push = way * along.dot(way) + DVec3::Y * push.y;
        }
        let excess = push.dot(way) - allowed * ship.mass;
        if excess > 0.0 {
            order.want.push = ship.rot.conjugate() * (push - way * excess);
            (order.weights[0], order.weights[2]) = (BOUND, BOUND);
        }
    }

    fn tell(&mut self, ship: &Seen, env: &Env, ask: &Ask, levers: Levers) {
        let (can, given) = (&self.can, &self.given);
        let share = |does: f64, can: f64| {
            if can > 0.0 {
                (does.abs() / can).min(1.0)
            } else {
                0.0
            }
        };
        let along = given.push.x;
        let bow = (ship.rot * DVec3::X).with_y(0.0).normalize_or(DVec3::X);
        let going = ship.vel.with_y(0.0).try_normalize().unwrap_or(bow);
        let against = ship.rot.conjugate() * -ask.bound.map_or(going, |b| b.0);
        let ends = if against.x > 0.0 {
            can.ahead
        } else {
            can.astern
        };
        // As far as both can go together that way.
        let far = |can: f64, part: f64| can / part.abs().max(1e-9);
        self.told = Told {
            lift: share(given.push.y, can.up),
            push: share(along, if along > 0.0 { can.ahead } else { can.astern }),
            turn: share(given.turn.y, can.turn.y),
            reserve: can.up / (ship.mass * env.gravity),
            brake: far(ends, against.x).min(far(can.side, against.z)) / ship.mass,
            brakes_after: against.abs().dot(can.push_lag),
            power: self.thrusters.power(),
            levers: if self.auto.generation >= 2 {
                self.thrusters.levers(*ship)
            } else {
                levers
            },
            generation: self.auto.generation,
        };
    }
}
