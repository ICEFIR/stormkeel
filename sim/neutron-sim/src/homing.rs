//! What a missile has that a shell does not: it steers itself. It lies in the same list as everything else that flies and
//! takes the same way through the tick, see `flights.rs`.
//!
//! It leaves its nest cold and straight, tips over, and goes. Every missile flies for itself; a salvo looks even because its
//! nest fires in an even rhythm.
//!
//! - It steers at the point where it will meet its target. It turns no harder than its row in the table allows.
//! - While it is still beside its own ship it never turns back towards her, so a nest in the belly may fire at what is above.
//! - It gains speed only once it looks about where it wants to go. If it has to turn far it slows down, or it would circle
//!   round a target beside it for ever.
//! - The caller tells every tick where the targets are. One that is missing for a second is lost, and with it the missile:
//!   it flies straight on until its motor is out, and then it falls.
//! - It bursts at the first thing it meets, or where it passes its target closest if that is near enough. Before it is
//!   armed it just breaks.

use glam::{DVec3, Vec3};
use serde::{Deserialize, Serialize};

use crate::balance::MissileSpec;
use crate::flights::TICK_SECONDS;
use crate::state_hash::{PLACE, Range, SPEED, hashed};

/// So many ticks without word of its target, and it is lost.
const MOST_UNSEEN: u32 = 20;
/// Most blocks a missile can be told to stay clear of its own ship.
pub const MOST_CLEAR: u32 = (1 << 15) - 1;
const CLEAR: Range = 0.0..=MOST_CLEAR as f64;
const DIRECTION: Range = -1.01..=1.01;
const FLOWN: Range = 0.0..=2000.0;

/// Where a target is at the beginning of a tick, and how it moves in it.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Target {
    pub at: DVec3,
    pub vel: Vec3,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct Homing {
    /// The caller's number of the target.
    pub target: u32,
    /// Where the target is now, as far as is known, and how it moves.
    pub seen_x: f64,
    pub seen_y: f64,
    pub seen_z: f64,
    pub seen_vel: Vec3,
    /// Ticks since the caller last told of the target.
    pub unseen: u32,
    pub blind: bool,
    /// The space that launched it (`0` for the ground).
    pub space: u32,
    /// Where its nest is now in world coordinates, moving with `space`.
    pub origin_x: f64,
    pub origin_y: f64,
    pub origin_z: f64,
    /// Away from its own ship: the way it was launched, turning with `space`.
    pub out: Vec3,
    /// Lateral blocks from its nest in the ship's frame before it may turn against `out`; `0` once clear.
    pub clear: f32,
    /// Completed ticks of actual flight (sum of accepted `seen_to` shares).
    pub flown: f32,
    /// Whole completed flight ticks steered so far (at most one steering step per flown tick).
    pub steered: u32,
    /// The motor carries it, so it does not fall.
    pub burns: bool,
}

hashed!(Homing {
    target, seen_x in PLACE, seen_y in PLACE, seen_z in PLACE, seen_vel in SPEED, unseen, blind,
    space, origin_x in PLACE, origin_y in PLACE, origin_z in PLACE, out in DIRECTION, clear in CLEAR, flown in FLOWN, steered, burns,
});

impl Homing {
    pub fn new(target: u32, seen: Target, space: u32, origin: DVec3, out: Vec3, clear: u32) -> Self {
        let mut homing = Self { target, space, out, clear: clear.min(MOST_CLEAR) as f32, ..Self::default() };
        homing.set_launch(origin, out);
        homing.see(seen);
        homing
    }

    pub fn set_launch(&mut self, origin: DVec3, out: Vec3) {
        ([self.origin_x, self.origin_y, self.origin_z], self.out) = (origin.to_array(), out);
    }

    pub fn origin(&self) -> DVec3 {
        DVec3::new(self.origin_x, self.origin_y, self.origin_z)
    }

    /// Moves the remembered launch site and axis along with its ship for one world tick.
    pub fn move_origin(&mut self, origin: DVec3, out: Vec3) {
        if origin.to_array().iter().all(|v| PLACE.contains(v)) {
            [self.origin_x, self.origin_y, self.origin_z] = origin.to_array();
        }
        if let Some(dir) = out.try_normalize() {
            self.out = dir;
        }
    }

    /// Clears the ship-avoidance guard once actual lateral distance from the moving nest reaches `clear`.
    pub fn update_clear(&mut self, at: DVec3) {
        if self.clear > 0.0 {
            let out = self.out.normalize_or(Vec3::Y);
            let rel = (at - self.origin()).as_vec3();
            let lateral = (rel - out * rel.dot(out)).length();
            if lateral >= self.clear {
                self.clear = 0.0;
            }
        }
    }

    /// Records the accepted share of a tick actually flown.
    pub fn flew(&mut self, share: f32) {
        self.flown = (self.flown + share).clamp(0.0, *FLOWN.end() as f32);
    }

    fn seen_at(&self) -> DVec3 {
        DVec3::new(self.seen_x, self.seen_y, self.seen_z)
    }

    /// Remembers where the target is at the end of the tick.
    fn see(&mut self, target: Target) {
        let at = target.at + (target.vel * TICK_SECONDS).as_dvec3();
        let sane = at.to_array().iter().all(|v| PLACE.contains(v)) && target.vel.to_array().iter().all(|v| SPEED.contains(&f64::from(*v)));
        if sane {
            ([self.seen_x, self.seen_y, self.seen_z], self.seen_vel) = (at.to_array(), target.vel);
        } else {
            self.blind = true;
        }
    }

    /// Updates target sight and expiry once per world tick, independent of whether a look arrived.
    pub fn follow(&mut self, told: Option<Target>) {
        self.unseen = if told.is_some() { 0 } else { self.unseen.saturating_add(1) };
        self.blind |= self.unseen > MOST_UNSEEN;
        if !self.blind {
            self.see(told.unwrap_or(Target { at: self.seen_at(), vel: self.seen_vel }));
        }
    }

    /// Whether the warhead is armed at `share` along the current tick segment.
    pub fn is_armed_at(&self, share: f32, spec: &MissileSpec) -> bool {
        self.flown + share >= ticks(spec.arm_seconds) as f32
    }

    /// A tick is over: gives the speed for the next one. `spec` is `None` if the table no longer has this missile.
    pub fn steer(&mut self, at: DVec3, vel: Vec3, ship_vel: Vec3, spec: Option<&MissileSpec>) -> Vec3 {
        let Some(spec) = spec.filter(|s| {
            let eject = ticks(s.eject_seconds) as f32;
            let end = eject + ticks(s.burn_seconds) as f32;
            self.flown >= eject && self.flown < end
        }) else {
            self.burns = false;
            return vel;
        };
        let done = self.flown.floor() as u32;
        if done < self.steered.saturating_add(1) {
            return vel;
        }
        self.steered = done;
        self.burns = true;
        let speed = vel.length();
        let out = self.out.normalize_or(Vec3::Y);
        let ahead = vel.normalize_or(out);
        let ship_vel = if ship_vel.is_finite() { ship_vel } else { Vec3::ZERO };
        let gain = spec.thrust * TICK_SECONDS;
        let wish = if self.blind { ahead } else { self.wish(at, ahead, vel, ship_vel, gain, spec) };
        let most = spec.turn * TICK_SECONDS / (speed + gain).max(1.0);
        let mut heading = turned(ahead, wish, most);
        // While guarded, never let a ~180° turn bend inward toward the hull along -out.
        if self.clear > 0.0 && heading.dot(out) < ahead.dot(out).min(wish.dot(out)) {
            heading = turned(ahead, out, most);
        }
        let there = heading.dot(wish);
        let speed = if speed > spec.top_speed {
            (speed - gain).max(spec.top_speed)
        } else if there > 0.7 {
            (speed + gain).min(spec.top_speed)
        } else if there < 0.3 {
            // If the target is closer than a turn's diameter, slow down further so it cannot circle forever.
            let reach = f64::from(2.5 * speed * (speed + gain) / spec.turn.max(1.0));
            let floor = if (self.seen_at() - at).length_squared() < reach * reach {
                spec.launch_speed * 0.4
            } else {
                spec.launch_speed
            };
            (speed - gain).max(speed.min(floor))
        } else {
            speed
        };
        // No part of it is then larger than what can be stored.
        heading * speed.min(*SPEED.end() as f32)
    }

    /// The direction it wants to fly in.
    fn wish(&self, at: DVec3, ahead: Vec3, vel: Vec3, ship_vel: Vec3, gain: f32, spec: &MissileSpec) -> Vec3 {
        let away = (self.seen_at() - at).as_vec3();
        // Where they meet. Each round brings the time nearer to the right one; what is left, the next ticks put right.
        let mut aim = away;
        for _ in 0..4 {
            let seconds = (aim.length() / spec.top_speed.max(1.0)).min(spec.burn_seconds);
            aim = away + self.seen_vel * seconds;
        }
        let wish = aim.normalize_or(ahead);
        if self.clear > 0.0 {
            let out = self.out.normalize_or(Vec3::Y);
            let ref_speed = (vel.length() - gain).clamp(1.0, spec.top_speed);
            let s_out = ship_vel.dot(out);
            let w_out = wish.dot(out);
            // Guard whenever the target lies on the hull side or desired flight would move inward in the ship's frame.
            if w_out < 0.0 || w_out * ref_speed < s_out || w_out * spec.top_speed < s_out {
                let side = wish - out * w_out;
                let rel_vel = vel - ship_vel;
                let rel_ahead = rel_vel.normalize_or(ahead);
                let kept = rel_ahead - out * rel_ahead.dot(out);
                // Once moving sideways out from under its own ship (in the ship's frame), keep going outward.
                let lat_dir = if kept.length_squared() > 1e-4 && side.dot(kept) <= 0.0 {
                    kept.normalize()
                } else {
                    side.try_normalize().unwrap_or_else(|| aside(out))
                };
                // Keep world velocity outward or level in both ship and world frames (v_world.dot(out) >= max(s_out, 0)).
                let req_out = s_out.max(0.0);
                if req_out >= ref_speed {
                    return out;
                }
                let r2 = (ref_speed * ref_speed - req_out * req_out).max(0.0);
                let s_lat = ship_vel - out * s_out;
                let proj = s_lat.dot(lat_dir);
                let perp = s_lat - lat_dir * proj;
                let perp2 = perp.length_squared();
                if r2 > perp2 {
                    let u = -proj + (r2 - perp2).sqrt();
                    if u > 0.0 {
                        return (out * req_out + s_lat + lat_dir * u).normalize_or(out);
                    }
                }
                return (out * req_out + lat_dir * r2.sqrt()).normalize_or(out);
            }
        }
        wish
    }

    /// The share of this way at which it passes its target closest, if that is near enough and it does not come closer still
    /// in the next tick. Between two ticks it flies several blocks, so looking only where they end would miss.
    pub fn fuse(&self, from: DVec3, way: Vec3, seen_to: f32, told: Option<Target>, spec: &MissileSpec) -> Option<f32> {
        if self.blind || (told.is_none() && self.unseen >= MOST_UNSEEN) {
            return None;
        }
        let target = told.unwrap_or(Target { at: self.seen_at(), vel: self.seen_vel });
        let start = (from - target.at).as_vec3();
        let way = way - target.vel * TICK_SECONDS;
        let share = (-start.dot(way) / way.length_squared().max(1e-9)).max(0.0);
        if share < seen_to && self.is_armed_at(share, spec) && (start + way * share).length() <= spec.fuse_radius {
            Some(share)
        } else {
            None
        }
    }
}

fn ticks(seconds: f32) -> u32 {
    (seconds / TICK_SECONDS).round().max(0.0) as u32
}

/// Some direction square to this one, always the same.
fn aside(from: Vec3) -> Vec3 {
    from.any_orthogonal_vector().normalize_or(Vec3::X)
}

/// `ahead`, turned towards `wish`, by a sideways push of at most `most` of its speed. Only roots, no sines: these give the
/// same bits on every computer.
pub(crate) fn turned(ahead: Vec3, wish: Vec3, most: f32) -> Vec3 {
    let along = ahead.dot(wish);
    let across = wish - ahead * along;
    if along > 0.0 && across.length() <= most * along {
        return wish;
    }
    let side = if across.length_squared() > 1e-8 { across.normalize() } else { aside(ahead) };
    (ahead + side * most).normalize_or(ahead)
}
