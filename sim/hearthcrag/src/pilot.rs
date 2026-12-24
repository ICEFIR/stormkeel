//! What stands between the player's hands and the thrusters.
//!
//! Every helm can be driven by hand: levers move whole kinds of thrusters, and all that is done for the player is that the
//! ship does not tip over. An automatic control aboard takes more upon itself, by its generation. It is always the same
//! sum, only with more wishes in it:
//!
//! | Generation | Takes upon itself |
//! |---|---|
//! | 0, none | that she does not tip over, and that a turn runs out |
//! | 1 | level, height, and the course while the wheel is amidships |
//! | 2 | and all the rest: the player says where. It learns what pushes the ship, and what was lost |
//! | 3 | and holds a place, and braces for its own guns |

use glam::DVec3;

use crate::body::Env;
use crate::thrusters::{Envelope, Levers, Order, Seen, Wrench, tame};
use crate::world::TICK;

/// Each from -1 to 1.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Wish {
    pub ahead: f64,
    /// To starboard.
    pub side: f64,
    pub climb: f64,
    /// To starboard, seen from above.
    pub turn: f64,
}

/// How fast the ship goes at full stick, in metres and radians per second.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Manner {
    pub ahead: f64,
    pub side: f64,
    pub climb: f64,
    pub turn: f64,
}

impl Wish {
    fn tamed(self) -> Self {
        let share = |v| tame(v, -1.0, 1.0, 0.0);
        Self {
            ahead: share(self.ahead),
            side: share(self.side),
            climb: share(self.climb),
            turn: share(self.turn),
        }
    }
}

impl Manner {
    /// The same with speeds that can be divided by.
    fn tamed(&self) -> Self {
        let speed = |v| tame(v, 1e-3, 1e4, 1e-3);
        Self {
            ahead: speed(self.ahead),
            side: speed(self.side),
            climb: speed(self.climb),
            turn: speed(self.turn),
        }
    }
}

/// An automatic control. Everything in which those of one people differ from the others is a number here.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Auto {
    /// 0 for none, up to 3.
    pub generation: u8,
    /// How long it takes to answer, next to the human one.
    pub slow: f64,
    /// Share of what the thrusters can do that it dares to use.
    pub strength: f64,
    /// A heavy wheel: with how much it resists any turn about the level axes, as a share of the ship's weight at her
    /// end for each radian per second.
    pub wheel: f64,
    /// Seconds from switching it on until it has the ship, and for which it goes on without power.
    pub wakes: f64,
    pub fades: f64,
}

impl Auto {
    pub const NONE: Self = Self {
        generation: 0,
        slow: 1.0,
        strength: 1.0,
        wheel: 0.0,
        wakes: 0.0,
        fades: 0.0,
    };

    /// A governor of brass: strong and quick while there is pressure.
    pub const fn human(generation: u8) -> Self {
        Self {
            generation,
            wakes: 1.0,
            fades: 0.5,
            ..Self::NONE
        }
    }

    /// A gyro: steady, slow to wake, and long in running down.
    pub const fn dwarven(generation: u8) -> Self {
        Self {
            generation,
            slow: 1.5,
            strength: 0.9,
            wheel: 0.5,
            wakes: 8.0,
            fades: 20.0,
        }
    }

    /// A floating crystal: quick, and dead at once without light.
    pub const fn fae(generation: u8) -> Self {
        Self {
            generation,
            slow: 0.6,
            strength: 0.8,
            wheel: 0.0,
            wakes: 0.1,
            fades: 0.0,
        }
    }
}

impl Auto {
    /// The same with numbers that can be computed with.
    fn tamed(&self) -> Self {
        Self {
            generation: self.generation.min(3),
            slow: tame(self.slow, 0.01, 100.0, 1.0),
            strength: tame(self.strength, 0.0, 1.0, 0.0),
            wheel: tame(self.wheel, 0.0, 100.0, 0.0),
            ..*self
        }
    }
}

/// Seconds after which a control has learned about what pushes the ship.
const LEARNS: f64 = 0.4;
/// Sine of the list that nobody helps against by hand. Beyond it she is held.
const LIST: f64 = 0.05;
/// Share of the lift she can use level that is asked for at most.
const LIFTS: f64 = 0.9;
/// How much faster a hand can turn her than a control does.
const HARD: f64 = 1.3;
/// How quickly thrusters follow while a control lets go of them, and for how long at most.
const EASE: f64 = 0.15;
/// Share of what the ship can do with which it plans to stop. The rest is for what comes in between.
const CALM: f64 = 0.5;
/// What matters when there is not enough for all: first to stay level, then height, then the turn, then speed.
const LEVEL: f64 = 1e6;
const HEIGHT: f64 = 100.0;
const TURN: f64 = 10.0;
const SPEED: f64 = 1.0;
/// Who cannot get faster to the side by so many m/s² lets herself drift that way.
const SLIDES: f64 = 0.02;
/// Of no matter: the levers say it.
const FREE: f64 = 1e-9;

#[derive(Clone, Debug, Default)]
pub struct Pilot {
    /// Where the bow shall point, level and of length 1, once the ship has stopped turning.
    course: Option<DVec3>,
    height: Option<f64>,
    place: Option<DVec3>,
    /// How the ship moved a tick ago, and how fast it should have become faster since.
    before: Option<[DVec3; 4]>,
    /// By how much more it became faster, in the world.
    drift: DVec3,
    twist: DVec3,
    /// A shot that is about to come: newton seconds in the world, over how many ticks it is met, and how many are left.
    kick: (DVec3, f64, f64),
    /// The generation a tick ago, and for how many seconds the thrusters still follow gently after a change.
    last: u8,
    gentle: f64,
}

/// How fast to go towards something that is `off` away, to stop there with `brake`. Close by it is `off / time`.
fn approach(off: f64, brake: f64, time: f64) -> f64 {
    let near = brake * time;
    ((2.0 * brake * off.abs() + near * near).sqrt() - near).copysign(off)
}

/// The course and starboard as they lie on the map.
fn level_axes(ship: &Seen) -> (DVec3, DVec3) {
    let bow = (ship.rot * DVec3::X).with_y(0.0);
    let bow = bow.try_normalize().unwrap_or(DVec3::X);
    (bow, bow.cross(DVec3::Y))
}

impl Pilot {
    /// Turns to a course and holds it, until the player turns.
    pub fn turn_to(&mut self, course: DVec3) {
        self.course = course.with_y(0.0).try_normalize();
    }

    /// Flies to a place and holds it, until the player goes elsewhere. Only the third generation can.
    pub fn go_to(&mut self, place: DVec3) {
        if place.is_finite() {
            (self.place, self.height) = (Some(place), Some(place.y));
        }
    }

    /// Says that the ship's guns will push her with so many newton seconds, in the world. The third generation begins to
    /// push against it `ticks` before the shot, and is done as long after.
    pub fn brace(&mut self, impulse: DVec3, ticks: f64) {
        if impulse.is_finite() && ticks.is_finite() && ticks > 0.0 {
            self.kick = (impulse, 2.0 * ticks, 2.0 * ticks);
        }
    }

    /// Learns from how the ship moved since the last call.
    fn learn(&mut self, ship: &Seen, auto: &Auto) {
        if auto.generation < 2 {
            (self.drift, self.twist) = (DVec3::ZERO, DVec3::ZERO);
        } else if let (Some([vel, spin, faster, turning]), false) = (self.before, self.kick.2 > 0.0)
        {
            let share = (TICK / (LEARNS * auto.slow)).min(1.0);
            let (dv, dw) = ((ship.vel - vel) / TICK, (ship.spin - spin) / TICK);
            self.drift += (dv - faster - self.drift) * share;
            self.twist += (dw - turning - self.twist) * share;
        }
    }

    /// Something else moved the ship, or nothing could.
    pub fn look_away(&mut self) {
        self.before = None;
    }

    /// Has to be told what really came of the push and turn, on hull axes, so that it can learn from it.
    pub fn told(&mut self, ship: impl Into<Seen>, env: &Env, given: Wrench) {
        let ship = ship.into();
        let env = env.tamed();
        let faster = ship.rot * given.push / ship.mass - DVec3::Y * env.gravity;
        let own = ship.spin.cross(ship.inertia * ship.spin);
        let turning = ship.inv_inertia * (ship.rot * given.turn - own);
        // From what is no number nothing can be learned.
        let sample = [ship.vel, ship.spin, faster, turning];
        self.before = sample.iter().all(|v| v.is_finite()).then_some(sample);
    }

    /// What is to be done in the next tick. Below the second generation the levers count, above it the wish.
    pub fn steer(
        &mut self,
        ship: impl Into<Seen>,
        env: &Env,
        can: &Envelope,
        manner: &Manner,
        auto: &Auto,
        (levers, wish): (Levers, Wish),
    ) -> Order {
        let ship = &ship.into();
        let (env, auto) = (&env.tamed(), &auto.tamed());
        let (manner, levers, wish) = (&manner.tamed(), levers.tamed(), wish.tamed());
        self.learn(ship, auto);
        let (mass, pos, vel, spin) = (ship.mass, ship.pos, ship.vel, ship.spin);
        let (bow, starboard) = level_axes(ship);
        let (inertia, back) = (ship.inertia, ship.rot.conjugate());
        // Most that it can turn faster about an axis, and how long it takes to answer there.
        let own = |axis: DVec3| {
            let a = (back * axis).abs();
            let most = auto.strength * a.dot(can.turn) / axis.dot(inertia * axis);
            (
                most,
                (3.0 * auto.slow * a.dot(can.turn_lag)).max(3.0 * TICK),
            )
        };
        let lag = |lag: f64| (3.0 * auto.slow * lag).max(3.0 * TICK);
        let says = auto.generation >= 2;
        let slides = can.side < SLIDES * mass;
        let mut weights = [FREE, HEIGHT, FREE, LEVEL, TURN, LEVEL];
        if auto.generation < self.last {
            self.gentle = can.push_lag.max_element() + 0.5;
        }
        self.last = auto.generation;
        let ease = if self.gentle > 0.0 { EASE } else { 1.0 };
        self.gentle -= TICK;

        // Level.
        let lean = (ship.rot * DVec3::Y).cross(DVec3::Y);
        let mut turn = DVec3::ZERO;
        for (axis, trim) in [(bow, levers.trim[1]), (starboard, levers.trim[0])] {
            // More hurried than all else.
            let (most, time) = own(axis);
            let time = (0.6 * time).max(3.0 * TICK);
            let mut lean = lean.dot(axis);
            if auto.generation == 0 {
                lean -= lean.clamp(-LIST, LIST);
            }
            let wanted = approach(lean, CALM * most, 1.5 * time);
            let faster = ((wanted - spin.dot(axis)) / time).clamp(-most, most);
            let trim = if says { 0.0 } else { trim * most };
            turn += axis * (faster + trim - self.twist.dot(axis));
        }

        // Turn. To starboard is against the sun, seen from above.
        let over = if says { wish.turn } else { levers.wheel };
        let (most, time) = own(DVec3::Y);
        let turning = spin.dot(DVec3::Y);
        if auto.generation >= 1 && (says || over == 0.0) {
            let wanted = if over != 0.0 {
                self.course = None;
                // Not faster than the thrusters can bend her way along with the bow, or she would only skid. One
                // without jets does that anyway, and her fins bend it.
                let speed = vel.with_y(0.0).length().max(1e-3);
                let bends = if says && !slides {
                    auto.strength * can.side / mass / speed
                } else {
                    f64::MAX
                };
                -over * manner.turn.min(bends)
            } else {
                if self.course.is_none() && turning.abs() < 0.05 * manner.turn {
                    self.course = Some(bow);
                }
                let to = self.course.unwrap_or(bow);
                // Twice the sine of half the angle, which does for the angle itself.
                let off = (2.0 - 2.0 * bow.dot(to)).max(0.0).sqrt();
                let off = off.copysign(bow.cross(to).y);
                approach(off, CALM * most, 1.5 * time).clamp(-manner.turn, manner.turn)
            };
            turn.y = ((wanted - turning) / time).clamp(-most, most) - self.twist.y;
        } else {
            self.course = None;
            // A wheel that is left over leads to a steady turn, somewhat faster than any control takes.
            turn.y = -most * (over + turning / (HARD * manner.turn));
        }

        // Height. Without a control the lever says how much she lifts, amidships just what she weighed when she was whole.
        let mut push = DVec3::Y * env.gravity;
        if says || auto.generation == 1 && levers.lift.is_none() {
            // Something of the kind also where there is little weight to compare it with, or none.
            let usual = env.gravity.abs().max(1.0);
            let most = (auto.strength * can.up / mass - env.gravity).clamp(0.02 * usual, usual);
            let time = lag(can.push_lag.y);
            let wanted = if says && wish.climb != 0.0 {
                self.height = None;
                wish.climb * manner.climb
            } else {
                if self.height.is_none() && vel.y.abs() < 0.05 * manner.climb {
                    self.height = Some(pos.y);
                }
                let off = self.height.map_or(0.0, |h| h - pos.y);
                approach(off, CALM * most, 1.5 * time).clamp(-manner.climb, manner.climb)
            };
            push.y += ((wanted - vel.y) / time).clamp(-most, most) - self.drift.y;
        } else {
            self.height = None;
            let share = levers.lift.unwrap_or(mass * env.gravity / can.built);
            push.y = share * can.lift * can.lifts(ship) / mass;
        }

        // Speed over ground.
        if says {
            // A ship without jets drifts to the side when her engines hold the course. To fight that would cost the course.
            (weights[0], weights[2]) = (SPEED, if slides { FREE } else { SPEED });
            let resting = wish.ahead == 0.0 && wish.side == 0.0;
            if !resting || auto.generation < 3 {
                self.place = None;
            } else if self.place.is_none() && vel.with_y(0.0).length() < 0.05 * manner.ahead {
                self.place = Some(pos);
            }
            let ahead = [can.astern, can.ahead];
            for (axis, full, most, after, wish) in [
                (bow, manner.ahead, ahead, can.push_lag.x, wish.ahead),
                (
                    starboard,
                    manner.side,
                    [can.side; 2],
                    can.push_lag.z,
                    wish.side,
                ),
            ] {
                let going = vel.dot(axis);
                let off = self.place.map_or(0.0, |p| (p - pos).dot(axis));
                let time = lag(after);
                let brake = CALM * auto.strength * most[(off < 0.0) as usize] / mass;
                let wanted = wish * full + approach(off, brake, 1.5 * time).clamp(-full, full);
                let [least, most] = most.map(|m| auto.strength * m / mass);
                push +=
                    axis * (((wanted - going) / time).clamp(-least, most) - self.drift.dot(axis));
            }
        } else {
            self.place = None;
        }
        // Beyond her weight never so much lift that nothing is left to stay level with. What cannot be had would only pull
        // at the rest.
        let most = can.up * can.lifts(ship) / mass;
        push.y = push.y.min((LIFTS * most).max(most.min(env.gravity)));
        let mut want = Wrench {
            push: back * push * mass,
            // With what it takes to turn a ship that is heavier on one side about an axis at all.
            turn: back * (inertia * turn + spin.cross(inertia * spin)),
        };

        // The shot is met by the same, the other way, before and after.
        let (impulse, ticks, left) = self.kick;
        if left > 0.0 {
            self.kick.2 -= 1.0;
            if auto.generation >= 3 {
                want.push -= back * impulse / (ticks * TICK);
            }
        }
        let tips = back * (spin - DVec3::Y * spin.y);
        Order {
            want,
            weights,
            along: [1.0, 0.0],
            levers: (!says).then_some(levers),
            ease,
            wheel: -tips * (auto.wheel * mass * env.gravity * ship.radius),
        }
    }
}
