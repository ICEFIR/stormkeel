//! The shield of a dwarven ship: a few thin sheets of light round her, with gaps. Nothing invisible stops anything: a shot is
//! caught by a sheet that is there, or it goes through a gap.
//!
//! Each sheet keeps its place. When a heavy shot would pass beside it, it is pushed aside a little, fast, waits for the shot and
//! goes softly back. It can only do that for one shot at a time and needs a moment, so from close by, or when two come at once,
//! some get through. Whether a shot is heavy enough depends on its damage alone (`calls_sheet_from` in `shields.toml`).
//!
//! Together the sheets are the faces of one long body with straight edges that wraps round the ship like a honeycomb: 20 of them have six
//! corners and 12 have five, as no closed body has six everywhere. There is one body for every ship. It is only made as long, high and
//! wide as she needs (`FACES`), and that never changes which faces meet. Java finds its size (`ShieldFit.java`) and has the same rule to
//! draw the sheets (`ShieldSheets.java`); a test on both sides holds them together.

use glam::{DVec2, DVec3, Vec2, Vec3};
use serde::{Deserialize, Serialize};

use crate::shield_oval::{self, MOST_HALF};
use crate::state_hash::{hashed, must};

/// Every shield has so many.
pub const SHEETS: usize = 32;
/// So many ticks ahead a shot is looked at.
pub const LOOK_AHEAD: f64 = 10.0;
/// Between two sheets, also straight across an edge where they meet at an angle. On a small body it is less, but never less than
/// can be seen.
const GAP: f64 = 4.0;
const LEAST_GAP: f64 = 0.5;
/// No body is longer than so many times its width or height, or its sheets would become splinters: it is roomier instead. Nor is any
/// half length less than this.
const LONGEST: f64 = 4.0;
const LEAST_HALF: f64 = 4.0;
/// The faces in one eighth of a body whose half lengths are 1; the others are their mirror images. Each is where these three, times
/// the places along its length, height and width, add up to 1. They touch a rounded box at six places round its middle, six on
/// either side that are shifted by half a step, and six more farther out. The last one is bow and stern.
const FACES: [[f64; 3]; 7] = [
    [0.0, 0.0, 1.0], [0.0, 0.8733, 0.3831], [0.2530, 0.3594, 0.8192], [0.2530, 0.9380, 0.0], [0.5607, 0.0, 0.7497], [0.5607, 0.6547, 0.2872], [1.0526, 0.0, 0.0],
];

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

/// Half the lengths of the body for this size, which may be too slim or too small.
fn body(size: Vec3) -> DVec3 {
    size.as_dvec3().max(DVec3::splat((f64::from(size.max_element()) / LONGEST).max(LEAST_HALF)))
}

/// How large gaps are beside those of a large ship, up to 1. A body from 162 blocks on has the full ones, unless it is very flat.
fn fineness(half: DVec3) -> f64 {
    (half.max_element() / 81.0).min(half.min_element() / 34.0).clamp(LEAST_GAP / GAP, 1.0)
}

/// All sheets of a shield. Each lies on a face of the body, smaller by half a gap to every side.
///
/// @param size half the length of the body along each axis. It lies along the longest
fn round(size: Vec3) -> Vec<Sheet> {
    let half = body(size);
    let (along, high, wide) = match half {
        DVec3 { x, y, z } if y > x && y > z => (DVec3::Y, DVec3::X, DVec3::Z),
        DVec3 { x, z, .. } if z > x => (DVec3::Z, DVec3::Y, DVec3::X),
        _ => (DVec3::X, DVec3::Y, DVec3::Z),
    };
    let gap = GAP * fineness(half);
    // Of each face the direction straight out, and how far it is from the middle.
    let mut faces: Vec<(DVec3, f64)> = Vec::with_capacity(SHEETS);
    for [a, b, c] in FACES {
        for mirrored in 0..8 {
            let [x, y, z] = [(a, 1), (b, 2), (c, 4)].map(|(share, bit)| if mirrored & bit == 0 { Some(share) } else { (share > 0.0).then_some(-share) });
            if let (Some(x), Some(y), Some(z)) = (x, y, z) {
                let out = (along * x + high * y + wide * z) / half;
                faces.push((out.normalize(), 1.0 / out.length()));
            }
        }
    }
    faces.iter().enumerate().map(|(i, &(out, reach))| {
        let up = upwards(out, along);
        let right = up.cross(out);
        // Everything within reach of the face, cut along each other face; most are too far away to touch it.
        let far = 2.0 * half.length();
        let mut corners = vec![DVec2::new(far, -far), DVec2::new(far, far), DVec2::new(-far, far), DVec2::new(-far, -far)];
        for &(other, its_reach) in faces.iter().enumerate().filter(|(n, _)| *n != i).map(|(_, face)| face) {
            let (across, straight) = (DVec2::new(other.dot(right), other.dot(up)), other.dot(out));
            if across.length_squared() < 1e-12 {
                continue; // the one on the other side
            }
            // So much is left out that the edges are a whole gap apart straight across the corner.
            let inset = gap / 2.0 / ((1.0 + straight) / 2.0).sqrt();
            let edge = (its_reach - straight * reach) / across.length() - inset;
            corners = cut(&corners, across.normalize(), edge);
        }
        let (low, high) = corners.iter().fold((DVec2::INFINITY, DVec2::NEG_INFINITY), |(low, high), &c| (low.min(c), high.max(c)));
        let center = (low + high) / 2.0;
        corners.iter_mut().for_each(|c| *c -= center);
        Sheet { middle: out * reach + right * center.x + up * center.y, right, up, out, outline: Outline::new(&corners) }
    }).collect()
}

/// What is left of a flat shape on the inner side of an edge.
fn cut(corners: &[DVec2], out: DVec2, reach: f64) -> Vec<DVec2> {
    let mut left = Vec::with_capacity(corners.len() + 1);
    for (k, &from) in corners.iter().enumerate() {
        let to = corners[(k + 1) % corners.len()];
        let (a, b) = (out.dot(from) - reach, out.dot(to) - reach);
        if a <= 0.0 {
            left.push(from);
        }
        if a < 0.0 && b > 0.0 || a > 0.0 && b < 0.0 {
            left.push(from + (to - from) * (a / (a - b)));
        }
    }
    left
}

/// Which way is up on a sheet: across the length of the body, so that its rune stands straight on it. On the ends and all round a tower
/// it is up.
fn upwards(out: DVec3, along: DVec3) -> DVec3 {
    let up = if out.y.abs() < 0.9 { DVec3::Y } else if along.z > 0.0 { DVec3::X } else { DVec3::Z };
    let lengthwise = along - out * along.dot(out);
    if along.y > 0.0 || lengthwise.length() < 0.5 {
        return (up - out * up.dot(out)).normalize();
    }
    let across = lengthwise.cross(out).normalize();
    if across.dot(up) < 0.0 { -across } else { across }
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
    /// The goal the caller knows, and whether it knows that the sheet hurries.
    pub told: [f32; 2],
    pub told_hurries: bool,
}

impl Push {
    /// On its way to a shot, which may also be back at its place. Else it glides home.
    pub fn hurries(&self) -> bool {
        self.waits > 0
    }

    /// Whether the caller does not know yet what it does.
    pub fn is_news(&self) -> bool {
        self.told != self.goal || self.told_hurries != self.hurries()
    }
}

/// The sheets of one shield.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(from = "Stored", into = "Stored")]
pub struct Sheets {
    /// Half the length of their body along each axis.
    pub size: Vec3,
    /// Only those that are not at rest, sorted by their number.
    pub pushes: Vec<Push>,
    /// Where all of them rest. It follows from the ship, and is worked out once.
    places: Vec<Sheet>,
}

/// What is saved of them.
#[derive(Clone, Serialize, Deserialize)]
struct Stored {
    size: Vec3,
    pushes: Vec<Push>,
}

impl From<Stored> for Sheets {
    fn from(Stored { size, pushes }: Stored) -> Self {
        // Whoever reads a save asks whether it is sound only afterwards, and then this one is refused.
        Self { size, pushes, places: if is_sound(size) { round(size) } else { vec![] } }
    }
}

impl From<Sheets> for Stored {
    fn from(Sheets { size, pushes, .. }: Sheets) -> Self {
        Self { size, pushes }
    }
}

/// Whether there can be a body of this size.
pub fn is_sound(size: Vec3) -> bool {
    size.is_finite() && size.min_element() >= 0.5 && size.max_element() <= MOST_HALF
}

const REST: [f32; 2] = [0.0; 2];
const PUSHED: std::ops::RangeInclusive<f64> = -MOST_PUSH as f64..=MOST_PUSH as f64;
hashed!(Push { sheet, now in PUSHED, goal in PUSHED, waits, told in PUSHED, told_hurries });
hashed!(Sheets { size in 0.5..=MOST_HALF as f64, pushes } leaves out { places } if Self::fits);

/// So far, and no farther than this in one step.
fn towards(from: [f32; 2], to: [f32; 2], step: f32) -> [f32; 2] {
    let way = Vec2::from(to) - Vec2::from(from);
    let length = way.length();
    if length <= step { to } else { (Vec2::from(from) + way * (step / length)).into() }
}

impl Sheets {
    /// @param size half the length of the body along each axis; must be [sound](is_sound)
    pub fn new(size: Vec3) -> Self {
        Self { size, pushes: Vec::new(), places: round(size) }
    }

    fn fits(&self) -> Result<(), String> {
        must(is_sound(self.size), || format!("no shield is {} long", self.size * 2.0))?;
        must(self.pushes.iter().all(|p| usize::from(p.sheet) < self.places.len()), || "a sheet has too high a number".into())?;
        must(self.pushes.is_sorted_by(|a, b| a.sheet < b.sheet), || "sheets are out of order".into())
    }

    fn push_of(&self, sheet: usize) -> Option<&Push> {
        self.pushes.iter().find(|p| usize::from(p.sheet) == sheet)
    }

    fn now(&self, sheet: usize) -> Vec2 {
        self.push_of(sheet).map_or(Vec2::ZERO, |p| p.now.into())
    }

    /// Where a way comes from outside through a sheet as it is now: its share, the direction out, and which sheet. Who comes from
    /// inside goes out freely.
    pub fn entry(&self, from: DVec3, to: DVec3) -> Option<(f64, Vec3, u8)> {
        let mut first: Option<(f64, Vec3, u8)> = None;
        for (i, sheet) in self.places.iter().enumerate() {
            let (before, after) = (sheet.before(from), sheet.before(to));
            if before < -ROUNDED || after > 0.0 || after >= before {
                continue;
            }
            let share = (before / (before - after)).clamp(0.0, 1.0);
            if first.is_none_or(|(best, ..)| share < best) && sheet.holds(self.now(i), sheet.across(from.lerp(to, share))) {
                first = Some((share, sheet.out.as_vec3(), i as u8));
            }
        }
        first
    }

    /// How far a place is before the nearest sheet that it is right before, the place on that one, and which it is.
    pub fn away(&self, from: DVec3) -> Option<(f64, Vec3, u8)> {
        let gaps = self.places.iter().enumerate().filter_map(|(i, sheet)| {
            let gap = sheet.before(from);
            (gap >= 0.0 && sheet.holds(self.now(i), sheet.across(from))).then(|| (gap, (from - sheet.out * gap).as_vec3(), i as u8))
        });
        gaps.min_by(|a, b| a.0.total_cmp(&b.0))
    }

    /// A heavy shot is there and flies so far in each tick. If no sheet will be in its way, the one that needs the shortest push
    /// and can be there in time gets it.
    pub fn call(&mut self, at: DVec3, way: DVec3) {
        // What misses the oval in the body misses the ship.
        let oval = body(self.size).as_vec3();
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
            // One that waits is on its way to its goal. One that goes back does so slowly and may not be home in time.
            let there = if waits > 0 { towards(now.into(), goal.into(), FAST * f32::from(ticks)) } else { (0..ticks).fold(now.into(), |at, _| homewards(at)) };
            if sheet.outline.way_to(across - Vec2::from(there).as_dvec2(), CONTENT) == DVec2::ZERO {
                if let Some(push) = self.pushes.iter_mut().find(|p| usize::from(p.sheet) == i && p.waits > 0) {
                    push.waits = push.waits.max(ticks + STAYS);
                }
                return;
            }
            let past = |room: f64| sheet.outline.way_to(across - goal.as_dvec2(), room);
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
            Err(at) => self.pushes.insert(at, Push { sheet, now: REST, goal: goal.into(), waits, told: REST, told_hurries: false }),
        }
    }

    /// One tick: quick out, soft back.
    pub fn step(&mut self) {
        for push in &mut self.pushes {
            push.now = moved(push.now, push.goal, push.hurries());
            push.waits = push.waits.saturating_sub(1);
            if !push.hurries() {
                push.goal = REST;
            }
        }
        self.pushes.retain(|p| p.waits > 0 || p.now != REST || p.is_news());
    }
}

/// Where a sheet is a tick later. The caller moves them by the same rule, see `SheetWay.java`, from what it was told last: first it is
/// told, then they move.
pub fn moved(now: [f32; 2], goal: [f32; 2], hurries: bool) -> [f32; 2] {
    if hurries { towards(now, goal, FAST) } else { homewards(now) }
}

/// Where a sheet that goes back is a tick later: it slows down towards its place.
fn homewards(now: [f32; 2]) -> [f32; 2] {
    towards(now, REST, (0.12 * Vec2::from(now).length() + 0.02).min(SOFT))
}

#[cfg(test)]
#[path = "shield_sheets_tests.rs"]
mod tests;
