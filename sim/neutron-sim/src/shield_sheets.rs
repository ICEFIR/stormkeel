//! The shield of a dwarven ship: a few thin sheets of light round her, with gaps. Nothing invisible stops anything: a shot is
//! caught by a sheet that is there, or it goes through a gap.
//!
//! Each sheet keeps its place. When a heavy shot would pass beside it, it is pushed aside a little, fast, waits for the shot and
//! goes softly back. It can only do that for one shot at a time and needs a moment, so from close by, or when two come at once,
//! some get through. Whether a shot is heavy enough depends on its damage alone (`calls_sheet_from` in `shields.toml`).
//!
//! Together the sheets are the faces of one long body with straight edges that wraps round the ship: the same cross-section all along
//! her middle part, drawn in towards bow and stern. All shares are fixed (`FORM`), so every ship has the same faces and only the size of
//! the body differs. Java finds that size (`ShieldFit.java`) and has the same rule to draw the sheets (`ShieldSheets.java`); a test on
//! both sides holds them together.

use glam::{DVec2, DVec3, Vec2, Vec3};
use serde::{Deserialize, Serialize};

use crate::shield_oval::{self, MOST_HALF};
use crate::state_hash::{hashed, must};

/// No shield has more.
pub const MOST_SHEETS: usize = 30;
/// So many ticks ahead a shot is looked at.
pub const LOOK_AHEAD: f64 = 10.0;
/// Between two sheets, also straight across an edge where they meet at an angle. On a small body it is less.
const GAP: f64 = 4.0;

/// The shape of the body, in shares of its half lengths.
struct Form {
    /// The corners of the cross-section in its first quarter, from the side up to the roof: along the width and the height.
    corners: [(f64, f64); 2],
    /// The part of the length where the cross-section stays the same, how large it still is at bow and stern, and into how many
    /// sheets the middle part is cut.
    middle: f64,
    end: f64,
    split: usize,
}

/// An octagon that lies round the ship.
const FORM: Form = Form { corners: [(1.0, 0.40), (0.52, 1.0)], middle: 0.56, end: 0.46, split: 1 };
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

/// How large gaps are beside those of a large ship, up to 1. A body from 162 blocks on has the full ones, unless it is very flat.
fn fineness(half: DVec3) -> f64 {
    (half.x.max(half.z) / 81.0).min(half.min_element() / 24.0).min(1.0)
}

/// The faces of the body, their corners counter-clockwise as seen from outside, for one that lies along x.
fn faces(form: &Form, half: DVec3) -> Vec<Vec<DVec3>> {
    let mut ring: Vec<(f64, f64)> = vec![];
    let there = form.corners.iter();
    let back = form.corners.iter().rev();
    let quarters = there.clone().map(|&(z, y)| (z, y)).chain(back.clone().map(|&(z, y)| (-z, y))).chain(there.map(|&(z, y)| (-z, -y))).chain(back.map(|&(z, y)| (z, -y)));
    quarters.for_each(|corner| if ring.last() != Some(&corner) { ring.push(corner) });
    if ring.first() == ring.last() {
        ring.pop();
    }
    let at = |x: f64, share: f64, (z, y): (f64, f64)| DVec3::new(x * half.x, y * share * half.y, z * share * half.z);
    let mut all = vec![];
    for (i, &p) in ring.iter().enumerate() {
        let q = ring[(i + 1) % ring.len()];
        for part in 0..form.split {
            let x = |i: usize| form.middle * (2.0 * i as f64 / form.split as f64 - 1.0);
            all.push(vec![at(x(part), 1.0, p), at(x(part + 1), 1.0, p), at(x(part + 1), 1.0, q), at(x(part), 1.0, q)]);
        }
        for way in [-1.0, 1.0] {
            all.push(vec![at(way * form.middle, 1.0, p), at(way, form.end, p), at(way, form.end, q), at(way * form.middle, 1.0, q)]);
        }
    }
    for way in [-1.0, 1.0] {
        all.push(ring.iter().map(|&p| at(way, form.end, p)).collect());
    }
    all.iter_mut().filter(|face| straight_out(face).dot(face[0]) < 0.0).for_each(|face| face.reverse());
    all
}

fn straight_out(face: &[DVec3]) -> DVec3 {
    (face[1] - face[0]).cross(face[2] - face[0]).normalize()
}

/// All sheets of a shield: each lies on a face of the body, smaller by half a gap to every side.
///
/// @param size half the length of the body along each axis. It is never longer than four times its width or height
fn round(form: &Form, size: Vec3) -> Vec<Sheet> {
    let size = size.as_dvec3().max(DVec3::splat(f64::from(size.max_element()) / 4.0));
    let along_z = size.z > size.x;
    let half = if along_z { DVec3::new(size.z, size.y, size.x) } else { size };
    let gap = GAP * fineness(half);
    let faces = faces(form, half);
    let outs: Vec<DVec3> = faces.iter().map(|face| straight_out(face)).collect();
    let turned = |v: DVec3| if along_z { DVec3::new(-v.z, v.y, v.x) } else { v };
    faces.iter().zip(&outs).enumerate().map(|(i, (face, &out))| {
        let up = upwards(face, out);
        let right = up.cross(out);
        let count = face.len();
        let middle = face.iter().sum::<DVec3>() / count as f64;
        let edges: Vec<(DVec2, f64)> = (0..count).map(|k| {
            let (a, b) = (face[k], face[(k + 1) % count]);
            let beside = (0..faces.len()).find(|&n| n != i && [a, b].iter().all(|c| faces[n].iter().any(|d| c.distance_squared(*d) < 1e-12))).expect("a body is closed");
            // So much that the edges are a whole gap apart straight across the corner.
            let inset = gap / 2.0 / ((1.0 + out.dot(outs[beside])) / 2.0).sqrt();
            let aside = (b - a).normalize().cross(out);
            (DVec2::new(aside.dot(right), aside.dot(up)), aside.dot(a - middle) - inset)
        }).collect();
        let corners: Vec<DVec2> = (0..count).map(|k| {
            let ((a, m), (b, n)) = (edges[(k + count - 1) % count], edges[k]);
            DVec2::new(m * b.y - n * a.y, n * a.x - m * b.x) / a.perp_dot(b)
        }).collect();
        let (low, high) = corners.iter().fold((DVec2::INFINITY, DVec2::NEG_INFINITY), |(low, high), &c| (low.min(c), high.max(c)));
        let center = (low + high) / 2.0;
        let moved: Vec<DVec2> = corners.iter().map(|&c| c - center).collect();
        Sheet { middle: turned(middle + right * center.x + up * center.y), right: turned(right), up: turned(up), out: turned(out), outline: Outline::new(&moved) }
    }).collect()
}

/// Which way is up on a sheet: across its length, so that its rune stands straight on it. On the ends it is up.
fn upwards(face: &[DVec3], out: DVec3) -> DVec3 {
    let up = if out.y.abs() < 0.9 { DVec3::Y } else { DVec3::Z };
    let &[a, b, c, d] = face else { return (up - out * up.dot(out)).normalize() };
    let (one, other) = ((c + d - a - b), (d + a - b - c));
    let along = if one.x.abs() > other.x.abs() { one } else { other };
    let across = along.cross(out).normalize();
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
    /// The goal the caller knows.
    pub told: [f32; 2],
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
        Self { size, pushes, places: if is_sound(size) { round(&FORM, size) } else { vec![] } }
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
hashed!(Push { sheet, now in PUSHED, goal in PUSHED, waits, told in PUSHED });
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
        Self { size, pushes: Vec::new(), places: round(&FORM, size) }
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
