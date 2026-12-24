//! The shield of a dwarven ship: a few thin sheets of light round her, with gaps. Nothing invisible stops anything: a shot is
//! caught by a sheet that is there, or it goes through a gap.
//!
//! Each sheet keeps its place. When a heavy shot would pass beside it, it is pushed aside a little, fast, waits for the shot and
//! goes softly back. It can only do that for one shot at a time and needs a moment, so from close by, or when two come at once,
//! some get through. Whether a shot is heavy enough depends on its damage alone (`calls_sheet_from` in `shields.toml`).
//!
//! Where the sheets stand follows from the length of the ship along each axis. Java has the same rule, to draw them
//! (`ShieldSheets.java`), and a test on both sides holds them together.

use glam::{DVec2, DVec3, Vec2, Vec3};
use serde::{Deserialize, Serialize};

use crate::shield_oval::{self, MOST_HALF};
use crate::state_hash::{hashed, must};

/// No ship has more; a large one has larger sheets.
pub const MOST_SHEETS: usize = 30;
/// So many ticks ahead a shot is looked at.
pub const LOOK_AHEAD: f64 = 10.0;
const GAP: f64 = 4.0;
/// The ship for which the sheets were drawn first, and theirs. All others follow from her.
const LENGTH: f64 = 169.0;
const WIDE: f64 = 44.0;
const HIGH: f64 = 52.0;
/// So much is cut off their corners.
const CUT: f64 = 7.0;
/// The sheets that stand lean outwards by five degrees.
const LEAN: f64 = 0.087_488_663_525_924_01;
/// By so many blocks a sheet is pushed in a tick, and goes back at most.
const FAST: f32 = 1.0;
const SOFT: f32 = 0.25;
/// Farther from its place no sheet is pushed.
const MOST_PUSH: f32 = 8.0;
/// So far from its edge a sheet wants to catch a shot, and so near it is still content.
const SURE: f64 = 1.5;
const CONTENT: f64 = 0.5;
/// A sheet that waits for a shot follows it this far, as a shot falls on its way.
const FOLLOWS: f64 = 1.0;
/// Ticks it stays after the shot.
const STAYS: u8 = 8;
/// What rounds to a sheet is before it.
const ROUNDED: f64 = 1e-4;

/// Where one sheet stands, seen from the middle of the shield.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Sheet {
    pub middle: DVec3,
    pub right: DVec3,
    pub up: DVec3,
    pub out: DVec3,
    pub outline: Outline,
}

/// No sheet has more edges.
pub const MOST_EDGES: usize = 8;

/// The outline of a sheet: any flat shape with straight edges that nowhere bends inwards. A place is over it if it lies on the inner side
/// of every edge.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Outline {
    /// Of each edge the direction straight out, one long, and how far it is from the middle of the sheet.
    edges: [(DVec2, f64); MOST_EDGES],
    count: usize,
}

impl Outline {
    /// @param corners in order, counter-clockwise as seen from outside, three to eight of them, round the middle of the sheet
    pub fn new(corners: &[DVec2]) -> Self {
        let mut edges = [(DVec2::ZERO, 0.0); MOST_EDGES];
        for (i, edge) in edges.iter_mut().enumerate().take(corners.len()) {
            let along = (corners[(i + 1) % corners.len()] - corners[i]).normalize();
            let out = DVec2::new(along.y, -along.x);
            *edge = (out, out.dot(corners[i]));
        }
        Self { edges, count: corners.len() }
    }

    fn edges(&self) -> &[(DVec2, f64)] {
        &self.edges[..self.count]
    }

    /// By how much a place is past the edge that it is past most; below 0 inside.
    pub fn past(&self, at: DVec2) -> f64 {
        self.edges().iter().map(|(out, reach)| out.dot(at) - reach).fold(f64::NEG_INFINITY, f64::max)
    }

    pub fn holds(&self, at: DVec2) -> bool {
        self.edges().iter().all(|(out, reach)| out.dot(at) <= *reach)
    }

    /// The shortest way that the sheet has to go until this place is so far inside its edge. All 0 if it is. A sheet that is nowhere
    /// so wide comes with its middle.
    pub fn way_to(&self, at: DVec2, room: f64) -> DVec2 {
        let past = |place: DVec2, (out, reach): &(DVec2, f64)| out.dot(place) - (reach - room);
        if self.past(at) <= -room {
            return DVec2::ZERO;
        }
        let mut best = (f64::INFINITY, at);
        let mut take = |place: DVec2| {
            let away = at.distance_squared(place);
            if away < best.0 && self.edges().iter().all(|edge| past(place, edge) <= 1e-9) {
                best = (away, at - place);
            }
        };
        // The nearest place inside lies on an edge that this one is past, or at one of its ends.
        for (i, edge) in self.edges().iter().enumerate().filter(|(_, edge)| past(at, edge) > 0.0) {
            take(at - edge.0 * past(at, edge));
            for (_, other) in self.edges().iter().enumerate().filter(|(k, _)| *k != i) {
                let across = edge.0.perp_dot(other.0);
                if across.abs() > 1e-9 {
                    let (a, b) = (edge.1 - room, other.1 - room);
                    take(DVec2::new(a * other.0.y - b * edge.0.y, b * edge.0.x - a * other.0.x) / across);
                }
            }
        }
        best.1
    }
}

impl Sheet {
    /// Where a place lies over the sheet, from its middle.
    fn across(&self, place: DVec3) -> DVec2 {
        let from = place - self.middle;
        DVec2::new(from.dot(self.right), from.dot(self.up))
    }

    fn before(&self, place: DVec3) -> f64 {
        (place - self.middle).dot(self.out)
    }

    fn holds(&self, push: Vec2, across: DVec2) -> bool {
        self.outline.holds(across - push.as_dvec2())
    }
}

/// So many of about one size, with gaps, that they are together as long as this.
#[derive(Clone, Copy)]
struct Row {
    count: usize,
    size: f64,
}

impl Row {
    fn of(length: f64, size: f64) -> Self {
        let count = ((length + GAP) / (size + GAP) + 0.5).floor().max(1.0);
        Self { count: count as usize, size: (length + GAP) / count - GAP }
    }

    fn at(self, i: usize) -> f64 {
        (i as f64 - (self.count - 1) as f64 / 2.0) * (self.size + GAP)
    }

    fn reach(self) -> f64 {
        self.count as f64 * (self.size + GAP) / 2.0
    }
}

/// A rectangle whose corners are cut off.
fn without_corners(half: DVec2, cut: f64) -> Outline {
    let (x, y) = (half.x, half.y);
    Outline::new(&[(x, cut - y), (x, y - cut), (x - cut, y), (cut - x, y), (-x, y - cut), (-x, cut - y), (cut - x, -y), (x - cut, -y)].map(DVec2::from))
}

/// All sheets of a ship: a row along each side, some before bow and stern, and some flat above and below.
fn round(ship: Vec3) -> Vec<Sheet> {
    let half = ship.as_dvec3();
    let along_z = half.z > half.x;
    let (length, width) = (half.x.max(half.z), half.x.min(half.z));
    let large = (2.0 * length / LENGTH).min(1.0);
    let mut grow = (2.0 * length / LENGTH).max(1.0);
    let side = width + 5.0 + 8.0 * large;
    let (along, up, across, ends) = loop {
        let along = Row::of(2.0 * length + 19.0 * large, WIDE * grow);
        let up = Row::of(2.0 * half.y + 5.0 * large, HIGH * grow);
        let across = Row::of(2.0 * side + 10.0 * large, HIGH * grow);
        let ends = Row::of(2.0 * side - 6.0 * large, WIDE * grow);
        if 2 * (up.count * (along.count + ends.count) + across.count * along.count) <= MOST_SHEETS {
            break (along, up, across, ends);
        }
        grow *= 1.1;
    };
    let end = along.reach() + 3.0 + 4.0 * large;
    let flat = up.reach() - GAP / 2.0 + 4.0 + 5.0 * large;
    let turned = |v: DVec3| if along_z { DVec3::new(-v.z, v.y, v.x) } else { v };
    let sheet = |middle: DVec3, out: DVec3, upwards: DVec3, width: f64, height: f64| {
        let (out, about) = (turned(out).normalize(), turned(upwards));
        let up = (about - out * about.dot(out)).normalize();
        Sheet { middle: turned(middle), right: up.cross(out), up, out, outline: without_corners(DVec2::new(width, height) / 2.0, CUT * (width / WIDE).min(height / HIGH)) }
    };
    let mut all = Vec::with_capacity(MOST_SHEETS);
    for way in [-1.0, 1.0] {
        for j in 0..up.count {
            for i in 0..along.count {
                all.push(sheet(DVec3::new(along.at(i), up.at(j) - large, way * side), DVec3::new(0.0, LEAN, way), DVec3::Y, along.size, up.size));
            }
            for i in 0..ends.count {
                all.push(sheet(DVec3::new(way * end, up.at(j) - large, ends.at(i)), DVec3::new(way, LEAN, 0.0), DVec3::Y, ends.size, up.size));
            }
        }
        for j in 0..across.count {
            for i in 0..along.count {
                all.push(sheet(DVec3::new(along.at(i), way * flat - large, across.at(j)), DVec3::new(0.0, way, 0.0), DVec3::Z, along.size, across.size));
            }
        }
    }
    all
}

/// A sheet that is not at rest.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
pub struct Push {
    pub sheet: u8,
    /// How far from its place it is now, along its width and height, and how far it is to be.
    pub now: [f32; 2],
    pub goal: [f32; 2],
    /// Ticks that it still waits for the shot. At 0 it goes back.
    pub waits: u8,
    /// The goal the caller knows.
    pub told: [f32; 2],
}

/// The sheets of one shield.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(from = "Stored", into = "Stored")]
pub struct Sheets {
    /// Half the length of the ship along each axis.
    pub ship: Vec3,
    /// Only those that are not at rest, sorted by their number.
    pub pushes: Vec<Push>,
    /// Where all of them rest. It follows from the ship, and is worked out once.
    places: Vec<Sheet>,
}

/// What is saved of them.
#[derive(Clone, Serialize, Deserialize)]
struct Stored {
    ship: Vec3,
    pushes: Vec<Push>,
}

impl From<Stored> for Sheets {
    fn from(Stored { ship, pushes }: Stored) -> Self {
        // Whoever reads a save asks whether it is sound only afterwards, and then this one is refused.
        Self { ship, pushes, places: if is_sound(ship) { round(ship) } else { vec![] } }
    }
}

impl From<Sheets> for Stored {
    fn from(Sheets { ship, pushes, .. }: Sheets) -> Self {
        Self { ship, pushes }
    }
}

/// Whether there can be a ship of this size.
pub fn is_sound(ship: Vec3) -> bool {
    ship.is_finite() && ship.min_element() >= 0.5 && ship.max_element() <= MOST_HALF
}

const REST: [f32; 2] = [0.0; 2];
const PUSHED: std::ops::RangeInclusive<f64> = -MOST_PUSH as f64..=MOST_PUSH as f64;
hashed!(Push { sheet, now in PUSHED, goal in PUSHED, waits, told in PUSHED });
hashed!(Sheets { ship in 0.5..=MOST_HALF as f64, pushes } leaves out { places } if Self::fits);

/// So far, and no farther than this in one step.
fn towards(from: [f32; 2], to: [f32; 2], step: f32) -> [f32; 2] {
    let way = Vec2::from(to) - Vec2::from(from);
    let length = way.length();
    if length <= step { to } else { (Vec2::from(from) + way * (step / length)).into() }
}

impl Sheets {
    /// @param ship half her length along each axis; must be [sound](is_sound)
    pub fn new(ship: Vec3) -> Self {
        Self { ship, pushes: Vec::new(), places: round(ship) }
    }

    fn fits(&self) -> Result<(), String> {
        must(is_sound(self.ship), || format!("no ship is {} long", self.ship * 2.0))?;
        must(self.pushes.iter().all(|p| usize::from(p.sheet) < self.places.len()), || "a sheet has too high a number".into())?;
        must(self.pushes.is_sorted_by(|a, b| a.sheet < b.sheet), || "sheets are out of order".into())
    }

    fn push_of(&self, sheet: usize) -> Option<&Push> {
        self.pushes.iter().find(|p| usize::from(p.sheet) == sheet)
    }

    fn now(&self, sheet: usize) -> Vec2 {
        self.push_of(sheet).map_or(Vec2::ZERO, |p| p.now.into())
    }

    /// Where a way comes from outside through a sheet as it is now: its share, and the direction out. Who comes from inside goes
    /// out freely.
    pub fn entry(&self, from: DVec3, to: DVec3) -> Option<(f64, Vec3)> {
        let mut first: Option<(f64, Vec3)> = None;
        for (i, sheet) in self.places.iter().enumerate() {
            let (before, after) = (sheet.before(from), sheet.before(to));
            if before < -ROUNDED || after > 0.0 || after >= before {
                continue;
            }
            let share = (before / (before - after)).clamp(0.0, 1.0);
            if first.is_none_or(|(best, _)| share < best) && sheet.holds(self.now(i), sheet.across(from.lerp(to, share))) {
                first = Some((share, sheet.out.as_vec3()));
            }
        }
        first
    }

    /// How far a place is before the nearest sheet that it is right before, and the place on that one.
    pub fn away(&self, from: DVec3) -> Option<(f64, Vec3)> {
        let gaps = self.places.iter().enumerate().filter_map(|(i, sheet)| {
            let gap = sheet.before(from);
            (gap >= 0.0 && sheet.holds(self.now(i), sheet.across(from))).then(|| (gap, (from - sheet.out * gap).as_vec3()))
        });
        gaps.min_by(|a, b| a.0.total_cmp(&b.0))
    }

    /// A heavy shot is there and flies so far in each tick. If no sheet will be in its way, the one that needs the shortest push
    /// and can be there in time gets it.
    pub fn call(&mut self, oval: Vec3, at: DVec3, way: DVec3) {
        let inside = (at / oval.as_dvec3()).length_squared() <= 1.0;
        if !inside && shield_oval::entry(oval, at, at + way * 1e3).is_none() {
            return;
        }
        let mut best: Option<(f32, usize, Vec2, u8)> = None;
        for (i, sheet) in self.places.iter().enumerate() {
            let (before, closing) = (sheet.before(at), -way.dot(sheet.out));
            if before < 0.0 || closing <= 0.0 || before > closing * LOOK_AHEAD {
                continue;
            }
            let ticks = (before / closing).ceil().max(1.0) as u8;
            let across = sheet.across(at + way * (before / closing));
            let (now, goal, waits) = self.push_of(i).map_or((Vec2::ZERO, Vec2::ZERO, 0), |p| (p.now.into(), if p.waits > 0 { p.goal.into() } else { Vec2::ZERO }, p.waits));
            let past = |room: f64| sheet.outline.way_to(across - goal.as_dvec2(), room);
            if past(CONTENT) == DVec2::ZERO {
                if let Some(push) = self.pushes.iter_mut().find(|p| usize::from(p.sheet) == i && p.waits > 0) {
                    push.waits = push.waits.max(ticks + STAYS);
                }
                return;
            }
            let more = past(SURE).as_vec2();
            let new = goal + more;
            let in_time = (new - now).length() <= FAST * f32::from(ticks);
            let free = waits == 0 || past(0.0).length() <= FOLLOWS;
            if free && in_time && new.length() <= MOST_PUSH && best.is_none_or(|(least, ..)| new.length() < least) {
                best = Some((new.length(), i, new, ticks + STAYS));
            }
        }
        let Some((_, i, goal, waits)) = best else { return };
        let sheet = i as u8;
        match self.pushes.binary_search_by_key(&sheet, |p| p.sheet) {
            Ok(at) => self.pushes[at] = Push { goal: goal.into(), waits: self.pushes[at].waits.max(waits), ..self.pushes[at] },
            Err(at) => self.pushes.insert(at, Push { sheet, now: REST, goal: goal.into(), waits, told: REST }),
        }
    }

    /// One tick: quick out, soft back.
    pub fn step(&mut self) {
        for push in &mut self.pushes {
            if push.waits > 0 {
                push.now = towards(push.now, push.goal, FAST);
                push.waits -= 1;
            }
            if push.waits == 0 {
                push.goal = REST;
                push.now = towards(push.now, REST, back(Vec2::from(push.now).length()));
            }
        }
        self.pushes.retain(|p| p.waits > 0 || p.now != REST || p.told != REST);
    }
}

/// How far a sheet goes back in a tick: it slows down towards its place.
fn back(left: f32) -> f32 {
    (0.12 * left + 0.02).min(SOFT)
}

#[cfg(test)]
#[path = "shield_sheets_tests.rs"]
mod tests;
