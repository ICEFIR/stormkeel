//! All that flies one ship: her thrusters, whoever steers them, and what is told of it.
//!
//! The host names the thrusters once and says every tick what it asks for. An automatic control wakes and runs down here,
//! so the host only says whether there is one with power. When it is gone, the levers stay where it had them until a hand
//! moves one.

use glam::{DQuat, DVec3};

use crate::body::{Body, Env, ShipMut};
use crate::pilot::{Auto, Manner, Pilot, Wish};
use crate::thrusters::{Envelope, G, Levers, Order, Seen, Thrusters, Wrench};
use crate::world::TICK;

/// Radians per second at full wheel for a ship that turns faster by 1 rad/s² each second, and metres per second for one
/// that gets faster by 1 m/s². Both grow with the root, so that every ship needs about as long as she looks.
const TURNS: f64 = 0.8;
const MOVES: f64 = 2.4;
/// Share of the speed at which the main thrusters can push no more that a full wish asks for.
const CRUISES: f64 = 0.5;
/// How much it matters to stay below a speed that the host allows: more than all but to stay level. Less would let levers at
/// full ahead creep over it.
const BOUND: f64 = 1e5;
/// Most that this pulls, however far she is from it. It has every thruster do all it can that costs neither height nor level.
const PULLS: f64 = 10.0;
/// How much the way along the edge matters meanwhile. That is little, because an engine that can only push both ways at once
/// must not take her over the edge for it, and enough to throttle the engines instead of holding against them with the jets.
const ACROSS: f64 = 0.01;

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

    /// See [`Pilot::turn_to`].
    pub fn turn_to(&mut self, course: DVec3) {
        self.pilot.turn_to(course);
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

    /// For a tick in which something else flies the ship. Her thrusters carry her as if they had to, but push nothing, so
    /// that she does not drop when someone takes the wheel. A control forgets where it held her.
    pub fn stand_by(&mut self, ship: &ShipMut, env: &Env) {
        self.pilot = Pilot::default();
        self.fly(ship, env, None);
        self.pilot = Pilot::default();
    }

    /// Pushes and turns the ship in the next tick. Without anything asked she is left to herself: the engines stop, the
    /// wheel is amidships, and a control stays what it was.
    pub fn steer(&mut self, ship: &mut ShipMut, env: &Env, ask: Option<&Ask>) {
        if ship.body().waits().is_some() {
            // She stands still whatever pushes her, and nothing can be learned from that.
            self.stand_by(ship, env);
            return;
        }
        let rot = self.fly(ship, env, ask);
        ship.force += rot * self.given.push;
        ship.torque += rot * self.given.turn;
    }

    /// Looks which thrusters still stand.
    pub fn look(&mut self, ship: &Body) {
        self.stale |= self.thrusters.check(ship.hull());
    }

    /// Works out what the thrusters give in the next tick. Returns the axes on which that is.
    fn fly(&mut self, ship: &ShipMut, env: &Env, asked: Option<&Ask>) -> DQuat {
        let ask = asked.copied().unwrap_or(Ask {
            wish: Wish::default(),
            ..self.last
        });
        self.look(ship.body());
        let seen = &Seen::of(ship.body(), self.thrusters.bow);
        if self.stale {
            self.can = self.thrusters.envelope(*seen);
            self.stale = false;
        }
        let had = self.auto.generation;
        self.switch(&ask);
        if had >= 2 && self.auto.generation < 2 {
            self.kept = Some((self.last.levers, self.thrusters.levers(*seen)));
        }
        self.kept = self.kept.filter(|(hand, _)| *hand == ask.levers);
        if asked.is_none()
            && let Some((_, kept)) = &mut self.kept
        {
            (kept.engines, kept.wheel) = ([0.0; 2], 0.0);
        }
        let mut levers = self.kept.map_or(ask.levers, |k| k.1);
        if asked.is_none() {
            (levers.engines, levers.wheel) = ([0.0; 2], 0.0);
        }
        let can = self.thrusters.now_can(*seen, self.can);
        let manner = self.manner(seen, &can);
        let hands = (levers, ask.wish);
        let pilot = &mut self.pilot;
        let order = pilot.steer(*seen, env, &can, &manner, &self.auto, hands);
        self.given = self.thrusters.share_out(*seen, &order);
        if let Some(bound) = ask.bound {
            self.keep_to(seen, bound, order);
        }
        self.pilot.told(*seen, env, self.given);
        self.tell(seen, env, &ask, levers);
        self.last = ask;
        seen.rot
    }

    /// How fast she goes at full wish, by what she can do.
    fn manner(&self, ship: &Seen, can: &Envelope) -> Manner {
        let mass = ship.mass;
        let climbs = (can.up / mass - G).max(0.1);
        Manner {
            ahead: (CRUISES * can.fastest).max(1.0),
            side: MOVES * (can.side / mass).sqrt().max(0.1),
            climb: MOVES * climbs.sqrt(),
            turn: TURNS * (can.turn.y / ship.inertia.y_axis.y).sqrt().max(0.01),
        }
    }

    /// Shares out once more if what came of it would make her faster than she may be. It goes by what the thrusters really
    /// give, whatever asks for it.
    fn keep_to(&mut self, ship: &Seen, (way, most): (DVec3, f64), mut order: Order) {
        let own = ship.rot.conjugate() * way;
        let time = (3.0 * own.abs().dot(self.can.push_lag)).max(3.0 * TICK);
        let allowed = (most - ship.vel.dot(way)) / time * ship.mass;
        if self.given.push.dot(own) <= allowed {
            return;
        }
        // By hand nobody wants a push along the ground. While she is held back the levers do not drive her along the edge
        // either, or the side jets would have to make up for it.
        let mut push = ship.rot * order.want.push;
        if order.levers.is_some() {
            push = DVec3::Y * push.y;
        }
        push += way * (allowed - push.dot(way));
        order.want.push = ship.rot.conjugate() * push;
        // Only the way over the bound matters so much. What she cannot do across it must not cost anything there.
        order.along = [own.x, own.z];
        let far = (self.given.push.dot(own) - allowed) / (ship.mass * G);
        (order.weights[0], order.weights[2]) = (BOUND.min(PULLS / far), ACROSS);
        self.thrusters.take_back();
        self.given = self.thrusters.share_out(*ship, &order);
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
        let far = |can: f64, part: f64| match part.abs() {
            part if part > 1e-3 => can / part,
            _ => f64::INFINITY,
        };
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
