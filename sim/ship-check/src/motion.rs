//! Whole tables of moves: volume that two parts share at any moment, between the frames as well as on them.
//!
//! A pair counts as clear only when that is proved. Over a step of time every corner of a moving solid runs along a
//! straight line, bent by no more than `reach` allows. So each axis that can separate two solids does so for one
//! stretch of the step at least; when the stretches of all axes cover the step, the pair is clear in it. A straight
//! move of rigid parts is settled at once and exactly. What is left of a turn goes on to the two halves of the step, until the
//! solids move less than `FINEST` in it. What is undecided then lies that close to contact and is called contact.
//!
//! The same proof answers for parts that may enter one another to some depth, with that depth in place of `TOUCH`, and
//! whether two parts come near each other at all, with a depth below zero. A part that changes its shape moves its
//! corners straight, as if each were on a slide of its own. A liquid is such a part, which only rises and falls.

use std::collections::{BTreeMap, BTreeSet, HashMap};

use glam::{DAffine3, DVec3};
use serde::Serialize;

use crate::chain::{Chain, Stand};
use crate::joints::{Nodes, Tracks};
use crate::limits::{LATEST, MOST_LOOKS, NEAR, ROUND, TOUCH, WIDE};
use crate::reach::{Reach, Swing, bend, speed};
use crate::solids::{Room, Solid, Solids, extent};
use crate::tree::Aabb;
use crate::work;

/// Blocks a solid may still move when a step is no longer halved.
const FINEST: f64 = 2e-4;
/// Radians a joint may turn in half a step before anything is tested; only saves work.
const WIDEST: f64 = 0.1;

pub struct Moves {
    pub nodes: Nodes,
    pub tracks: Tracks,
    pub meshes: HashMap<String, Solids>,
    pub stretches: Vec<[f64; 2]>,
    /// For nodes that are not always there, the first and last frame of every time that they are.
    pub shown: BTreeMap<usize, Vec<[f64; 2]>>,
    /// Nodes that change their shape, in place of their mesh.
    pub shapes: BTreeMap<usize, Solids>,
    pub allowed: Vec<Allowed>,
    /// Nodes that are liquid, each with the parts that may dip into it. Other parts must stay out if they move.
    pub liquids: BTreeMap<usize, BTreeSet<usize>>,
}

/// Two parts that must touch, and may enter one another by `deep` blocks from one frame to another.
#[derive(Clone, Copy)]
pub struct Allowed {
    pub parts: [usize; 2],
    pub from: f64,
    pub to: f64,
    pub deep: f64,
}

impl Allowed {
    fn joins(&self, a: usize, b: usize) -> bool {
        self.parts == [a, b] || self.parts == [b, a]
    }

    fn covers(&self, from: f64, to: f64) -> bool {
        self.from <= from && to <= self.to
    }
}

#[derive(Serialize, Debug, PartialEq)]
pub struct Answer {
    pub found: Vec<Hit>,
    /// Pairs that were allowed to touch, were watched all that time and never did.
    pub untouched: Vec<[String; 2]>,
}

/// The first moment in a stretch at which one part cuts into another.
#[derive(Serialize, Debug, PartialEq)]
pub struct Hit {
    pub stretch: usize,
    pub part: String,
    pub into: String,
    pub at: f64,
    /// Blocks that it may enter then, `TOUCH` included.
    pub deep: f64,
}

/// A part of a stretch in which every joint keeps its rate.
struct Cut {
    stretch: usize,
    from: f64,
    to: f64,
}

/// Two parts that may meet between two frames; `a` is the one with fewer solids.
struct Pair {
    stretch: usize,
    a: usize,
    b: usize,
    from: f64,
    to: f64,
    /// Blocks they may share, or below zero the gap they must keep.
    deep: f64,
}

#[derive(Clone, Copy)]
struct Found {
    at: f64,
    /// Whether the two moved against each other then.
    moving: bool,
}

fn halves(t0: f64, t1: f64) -> Option<f64> {
    let tm = t0 + (t1 - t0) / 2.0;
    (t0 < tm && tm < t1).then_some(tm)
}

fn wild(joints: &[Swing]) -> bool {
    joints.iter().any(|j| j.turns && j.half > WIDEST)
}

/// Shortens the part of a step in which `u * rate <= room`.
fn hold(stretch: &mut [f64; 2], room: f64, rate: f64) {
    if rate.abs() < 1e-15 {
        if room < 0.0 {
            stretch[1] = f64::NEG_INFINITY;
        }
    } else if rate > 0.0 {
        stretch[1] = stretch[1].min(room / rate);
    } else {
        stretch[0] = stretch[0].max(room / rate);
    }
}

/// One moving solid during a step, seen from the still one.
struct Path<'a> {
    joints: &'a [Swing],
    place: &'a DAffine3,
    solid: &'a Solid<'a>,
    /// Corners in the middle of the step and their speeds.
    at: &'a [DVec3],
    speed: &'a [DVec3],
    straight: bool,
    deep: f64,
}

/// Directions of the shortest way between two solids that ends on a corner of one and on a corner or an edge of the other.
fn from_corners(a: &[DVec3], b: &[DVec3], edges: &[DVec3]) -> impl Iterator<Item = DVec3> {
    a.iter().flat_map(move |&p| b.iter().map(move |&q| p - q)).flat_map(move |d| [d].into_iter().chain(edges.iter().map(move |&e| d.reject_from(e)))).filter(|d| d.length() > 1e-6).map(DVec3::normalize)
}

impl Path<'_> {
    /// The part of the step, -1 to 1, that no axis proves clear of `b`: its first moment, or `None` when all is clear.
    fn open(&self, b: &Solid) -> Option<f64> {
        let mut clear: Vec<[f64; 2]> = vec![];
        let turned = &self.place.matrix3;
        let own = self.solid.edges.iter().flat_map(|&e| {
            let e = *turned * e;
            b.edges.iter().map(move |&f| e.cross(f)).filter(|c| c.length() > 1e-6).map(DVec3::normalize)
        });
        for n in b.normals.iter().copied().chain(self.solid.normals.iter().map(|&n| *turned * n)).chain(own) {
            if self.apart(b, n, &mut clear) {
                return None;
            }
        }
        if self.deep < 0.0 {
            // Only shared volume shows along faces and edges alone; a gap may be widest from a corner.
            let edges: Vec<DVec3> = self.solid.edges.iter().map(|&e| *turned * e).chain(b.edges.iter().copied()).collect();
            if from_corners(self.at, b.corners, &edges).any(|n| self.apart(b, n, &mut clear)) {
                return None;
            }
        }
        clear.sort_by(|a, b| a[0].total_cmp(&b[0]));
        let mut done = -1.0;
        for [from, to] in clear {
            if from > done {
                break;
            }
            done = f64::max(done, to);
        }
        (done < 1.0).then_some(done)
    }

    /// Adds the stretches in which direction `n` separates the two. Returns whether one of them is the whole step.
    fn apart(&self, b: &Solid, n: DVec3, clear: &mut Vec<[f64; 2]>) -> bool {
        let (low, high) = extent(b.corners, n);
        let turned = &self.place.matrix3;
        let (mut below, mut above) = ([-1.0f64, 1.0f64], [-1.0f64, 1.0f64]);
        for (i, (&p, &v)) in self.at.iter().zip(self.speed).enumerate() {
            let (at, rate) = (p.dot(n), v.dot(n));
            let own = self.solid.shift.get(i).map_or(DVec3::ZERO, |&s| *turned * s);
            let rate = rate + own.dot(n);
            let off = ROUND - self.deep + if self.straight { 0.0 } else { bend(self.joints, p, n, own.length()) / 2.0 };
            if b.shift.is_empty() {
                hold(&mut below, low - off - at, rate);
                hold(&mut above, at - off - high, -rate);
            }
            for (q, s) in b.corners.iter().zip(b.shift) {
                let (still, other) = (q.dot(n), s.dot(n));
                hold(&mut below, still - off - at, rate - other);
                hold(&mut above, at - off - still, other - rate);
            }
        }
        for s in [below, above] {
            if s[0] <= -1.0 && s[1] >= 1.0 {
                return true;
            }
            if s[0] <= s[1] {
                clear.push(s);
            }
        }
        false
    }
}

/// Whether any solid of `a` shares volume with one of `b`, all standing where they are: a move that goes nowhere.
pub fn share_volume(a: &Solids, b: &Solids) -> bool {
    let (mut room_a, mut room_b) = (Room::default(), Room::default());
    let still = [DVec3::ZERO; 8];
    (0..a.boxes.len() as u32).any(|i| {
        let near = a.boxes[i as usize].grown(ROUND - TOUCH);
        let solid = a.get(i, &mut room_a);
        let speeds = if solid.corners.len() <= 8 { &still[..solid.corners.len()] } else { &vec![DVec3::ZERO; solid.corners.len()] };
        let path = Path { joints: &[], place: &DAffine3::IDENTITY, solid: &solid, at: solid.corners, speed: speeds, straight: true, deep: TOUCH };
        !b.tree.search(near, |j, _| !b.boxes[j as usize].meets(&near) || path.open(&b.get(j, &mut room_b)).is_none())
    })
}

impl Moves {
    pub fn check(&self, threads: usize) -> Result<Answer, String> {
        let spans = self.stretches.iter().chain(self.shown.values().flatten()).flatten().copied();
        let events = self.shapes.values().flat_map(|s| s.keys().iter().copied()).chain(self.allowed.iter().flat_map(|a| [a.from, a.to]));
        if let Some(t) = spans.chain(events).find(|t| !(-LATEST..=LATEST).contains(t)) {
            return Err(format!("frame {t} is not within {LATEST} of 0"));
        }
        for &[a, b] in &self.stretches {
            if a > b {
                return Err(format!("a stretch runs backwards, from {a} to {b}"));
            }
        }
        if self.stretches.is_empty() {
            return Err("there is no stretch of frames to look at".into());
        }
        if (0..self.nodes.all.len()).filter(|&n| self.compared(n)).count() < 2 {
            return Err("there are no two parts to compare".into());
        }
        for n in (0..self.nodes.all.len()).filter(|&n| self.compared(n)) {
            if self.solids(n).is_none() {
                return Err(format!("part {:?} has no solids, so nothing could touch it", self.nodes.all[n].name));
            }
        }
        for a in &self.allowed {
            let [x, y] = a.parts;
            if x == y || !self.compared(x) || !self.compared(y) || !self.related(x, y) {
                return Err(format!("{:?} and {:?} may touch, but are not compared: both must be parts, with a joint between them", self.nodes.all[x].name, self.nodes.all[y].name));
            }
            if !(a.from <= a.to && a.deep >= 0.0) {
                return Err(format!("{:?} and {:?} may touch from {} to {} and {} deep, which makes no sense", self.nodes.all[x].name, self.nodes.all[y].name, a.from, a.to, a.deep));
            }
        }
        let cuts = self.cuts()?;
        let look = |wanted: &(dyn Fn([f64; 2], usize, usize) -> Option<f64> + Sync)| -> Result<(Vec<Pair>, Vec<Option<Found>>), String> {
            let pairs: Vec<Pair> = work::each(threads, cuts.len(), |i| self.pairs(&cuts[i], wanted)).into_iter().collect::<Result<Vec<_>, _>>()?.into_iter().flatten().collect();
            let found = work::each(threads, pairs.len(), |i| self.hit(&pairs[i])).into_iter().collect::<Result<_, _>>()?;
            Ok((pairs, found))
        };
        let (pairs, found) = look(&|[from, to], a, b| self.related(a, b).then(|| self.allowed.iter().filter(|w| w.joins(a, b) && w.covers(from, to)).map(|w| w.deep + TOUCH).fold(TOUCH, f64::max)))?;
        // The first contact of each pair in each stretch, in the order of the nodes.
        let mut first = BTreeMap::new();
        for (p, f) in pairs.iter().zip(found) {
            if let Some(f) = f {
                let earliest = first.entry((p.stretch, p.a.min(p.b), p.a.max(p.b))).or_insert((p, f));
                if f.at < earliest.1.at {
                    *earliest = (p, f);
                }
            }
        }
        // Parts that stay in contact at rest are told once: where they came to it, or here if they began that way.
        let mut told = BTreeSet::new();
        let hits = first.into_iter().filter(|(k, (_, f))| told.insert((k.1, k.2)) || f.moving);
        let name = |n: usize| self.nodes.all[n].name.clone();
        let found = hits.map(|(_, (p, f))| Hit { stretch: p.stretch, part: name(p.a), into: name(p.b), at: f.at, deep: p.deep }).collect();
        let mut due = self.due();
        if !due.is_empty() {
            let (pairs, near) = look(&|[from, to], a, b| (due.contains(&[a.min(b), a.max(b)]) && self.allowed.iter().any(|w| w.joins(a, b) && w.covers(from, to))).then_some(-NEAR))?;
            for (p, _) in pairs.iter().zip(near).filter(|(_, f)| f.is_some()) {
                due.remove(&[p.a.min(p.b), p.a.max(p.b)]);
            }
        }
        Ok(Answer { found, untouched: due.into_iter().map(|p| p.map(name)).collect() })
    }

    /// The stretches, cut wherever anything begins or ends: a rate, a shape, an allowance or the presence of a part.
    /// An allowance for a single moment is a cut that takes no time.
    fn cuts(&self) -> Result<Vec<Cut>, String> {
        let mut events = self.tracks.corners();
        events.extend(self.shapes.values().flat_map(|s| s.keys()));
        events.extend(self.shown.values().flatten().flatten());
        events.extend(self.allowed.iter().flat_map(|a| [a.from, a.to]));
        let mut moments: Vec<f64> = self.allowed.iter().filter(|a| a.from == a.to).map(|a| a.from).collect();
        for times in [&mut events, &mut moments] {
            times.sort_by(f64::total_cmp);
            times.dedup();
        }
        // Only an event inside a stretch cuts it, but a moment may also lie on its ends.
        let inside = |[from, to]: [f64; 2]| {
            let first = events.partition_point(|t| *t <= from);
            first..events.partition_point(|t| *t < to).max(first)
        };
        let within = |[from, to]: [f64; 2]| moments.partition_point(|t| *t < from)..moments.partition_point(|t| *t <= to);
        let count: usize = self.stretches.iter().map(|&s| 1 + inside(s).len() + within(s).len()).sum();
        let parts = (0..self.nodes.all.len()).filter(|&n| self.compared(n)).count();
        if count.saturating_mul(parts * (parts - 1) / 2) > MOST_LOOKS {
            return Err(format!("too much for one check: {count} cuts of the time and {parts} parts; at most {MOST_LOOKS} cuts times pairs. Check fewer stretches at once"));
        }
        let mut cuts = Vec::with_capacity(count);
        for (stretch, &[from, to]) in self.stretches.iter().enumerate() {
            let ends: Vec<f64> = [from].into_iter().chain(events[inside([from, to])].iter().copied()).chain([to]).collect();
            cuts.extend(ends.windows(2).map(|w| Cut { stretch, from: w[0], to: w[1] }));
            cuts.extend(moments[within([from, to])].iter().map(|&t| Cut { stretch, from: t, to: t }));
        }
        Ok(cuts)
    }

    /// Pairs that must have touched by the end: all their times that were looked at at all were looked at in full.
    fn due(&self) -> BTreeSet<[usize; 2]> {
        let mut stretches = self.stretches.clone();
        stretches.sort_by(|a, b| a[0].total_cmp(&b[0]));
        let (mut due, mut open) = (BTreeSet::new(), BTreeSet::new());
        for a in &self.allowed {
            let pair = [a.parts[0].min(a.parts[1]), a.parts[0].max(a.parts[1])];
            if !stretches.iter().any(|s| s[0] <= a.to && a.from <= s[1]) {
                continue;
            }
            let mut done = a.from;
            for s in &stretches {
                if s[0] <= done {
                    done = done.max(s[1]);
                }
            }
            if done >= a.to && stretches.iter().any(|s| s[0] <= a.from && a.from <= s[1]) { due.insert(pair) } else { open.insert(pair) };
        }
        &due - &open
    }

    /// Whether two parts can move against each other, so that they are looked at.
    fn related(&self, a: usize, b: usize) -> bool {
        let joint = || self.chain(a, Some(b)).any(&|_| true);
        let changes = |n: usize| self.shapes.contains_key(&n);
        let (liquid, part) = if self.liquids.contains_key(&a) { (a, b) } else { (b, a) };
        match self.liquids.get(&liquid) {
            None => changes(a) || changes(b) || joint(),
            Some(dips) => !self.liquids.contains_key(&part) && !dips.contains(&part) && (changes(part) || joint()),
        }
    }

    /// Whether a node is a part: it has a mesh and is not just smoke or light.
    fn compared(&self, node: usize) -> bool {
        (self.nodes.all[node].mesh.is_some() || self.shapes.contains_key(&node)) && !self.nodes.all[node].effect
    }

    fn solids(&self, node: usize) -> Option<&Solids> {
        self.shapes.get(&node).or_else(|| self.meshes.get(self.nodes.all[node].mesh.as_ref()?)).filter(|s| !s.boxes.is_empty())
    }

    /// Every time the node is there during a cut, first and last frame.
    fn seen(&self, cut: &Cut, node: usize) -> Vec<(f64, f64)> {
        let whole = [[cut.from, cut.to]];
        let times = self.shown.get(&node).map_or(&whole[..], Vec::as_slice);
        times.iter().map(|&[from, to]| (from.max(cut.from), to.min(cut.to))).filter(|(from, to)| from <= to).collect()
    }

    fn chain(&self, node: usize, frame: Option<usize>) -> Chain {
        Chain::new(&self.nodes, node, frame, &|_| true)
    }

    fn stand(&self, chain: &Chain, t0: f64, t1: f64) -> Result<Option<Stand>, String> {
        chain.stand(&self.nodes, &|n| {
            let (a, b) = (self.tracks.value(n, t0), self.tracks.value(n, t1));
            (a + (b - a) / 2.0, (b - a) / 2.0)
        })
    }

    /// Room a part never leaves between two frames.
    fn room(&self, chain: &Chain, part: &Aabb, t0: f64, t1: f64) -> Result<Aabb, String> {
        let stand = self.stand(chain, t0, t1)?;
        if let Some(s) = stand.as_ref().filter(|s| !wild(&s.joints)) {
            return Ok(Reach::new(&s.joints, part.corners().map(|c| s.place.transform_point3(c))).bounds());
        }
        let Some(tm) = halves(t0, t1) else { return Err(format!("frame {t0}: a part moves too fast to follow")) };
        Ok(self.room(chain, part, t0, tm)?.join(self.room(chain, part, tm, t1)?))
    }

    /// What may meet during a cut, of the pairs for which `wanted` tells how deep, given the time when both are there.
    fn pairs(&self, cut: &Cut, wanted: &dyn Fn([f64; 2], usize, usize) -> Option<f64>) -> Result<Vec<Pair>, String> {
        let mut parts = vec![];
        for n in 0..self.nodes.all.len() {
            if !self.compared(n) {
                continue;
            }
            let Some(solids) = self.solids(n) else { return Err("a part lost its solids".into()) };
            for (from, to) in self.seen(cut, n) {
                let room = self.room(&self.chain(n, None), &solids.tree.bounds(0), from, to)?;
                if room.lo.min_element() < -WIDE || room.hi.max_element() > WIDE {
                    return Err(format!("part {:?} gets more than {WIDE} blocks away from the origin", self.nodes.all[n].name));
                }
                parts.push((n, from, to, room, solids.boxes.len()));
            }
        }
        let mut out = vec![];
        for (i, &(a, a0, a1, ref room, size)) in parts.iter().enumerate() {
            for &(b, b0, b1, ref other, more) in &parts[i + 1..] {
                let (from, to) = (a0.max(b0), a1.min(b1));
                if a == b || from > to || !room.grown(NEAR).meets(other) {
                    continue;
                }
                if let Some(deep) = wanted([from, to], a, b) {
                    let (a, b) = if size <= more { (a, b) } else { (b, a) };
                    out.push(Pair { stretch: cut.stretch, a, b, from, to, deep });
                }
            }
        }
        Ok(out)
    }

    fn hit(&self, p: &Pair) -> Result<Option<Found>, String> {
        let (Some(sa), Some(sb)) = (self.solids(p.a), self.solids(p.b)) else { return Err("a part lost its solids".into()) };
        let chain = self.chain(p.a, Some(p.b));
        let [t0, t1] = self.stretches[p.stretch];
        let moving = chain.any(&|n| self.tracks.moves(n, t0, t1)) || sa.changes(t0, t1) || sb.changes(t0, t1);
        let all: Vec<u32> = (0..sa.boxes.len() as u32).collect();
        // At rest one look is enough.
        let to = if moving { p.to } else { p.from };
        Ok(self.first_hit(&chain, [sa, sb], p.deep, p.from, to, &all)?.map(|at| Found { at, moving }))
    }

    /// Frame at which any of `some` solids of `a` first enters `b` by more than `deep`. All is seen from `b`, where its solids stand still.
    fn first_hit(&self, chain: &Chain, [sa, sb]: [&Solids; 2], deep: f64, t0: f64, t1: f64, some: &[u32]) -> Result<Option<f64>, String> {
        let stand = self.stand(chain, t0, t1)?;
        let (mut first, mut open) = (None::<f64>, vec![]);
        if let Some(Stand { place, joints }) = stand.filter(|s| !wild(&s.joints)) {
            let straight = joints.iter().all(|j| !j.turns || j.half == 0.0);
            // A gap runs from other points at every moment, and the faces of a part that changes turn.
            let settled = straight && deep >= 0.0 && !sa.changes(t0, t1) && !sb.changes(t0, t1);
            let (mut room_a, mut room_b) = (Room::default(), Room::default());
            let (mut at, mut speeds, mut near) = (vec![], vec![], vec![]);
            for &i in some {
                let reach = Reach::new(&joints, sa.boxes[i as usize].corners().map(|c| place.transform_point3(c)));
                let swept = reach.bounds().grown(-deep);
                near.clear();
                sb.tree.search(swept, |j, _| {
                    if sb.boxes[j as usize].meets(&swept) {
                        near.push(j);
                    }
                    true
                });
                if near.is_empty() {
                    continue;
                }
                let solid = sa.during(i, t0, t1, &mut room_a);
                at.clear();
                at.extend(solid.corners.iter().map(|&c| place.transform_point3(c)));
                speeds.clear();
                speeds.extend(at.iter().map(|&p| speed(&joints, p)));
                let path = Path { joints: &joints, place: &place, solid: &solid, at: &at, speed: &speeds, straight, deep };
                let far = |s: &Solid| s.shift.iter().map(|d| d.length()).fold(0.0, f64::max);
                let (mut u, mut other) = (None::<f64>, 0.0f64);
                for &j in &near {
                    let b = sb.during(j, t0, t1, &mut room_b);
                    if let Some(from) = path.open(&b) {
                        u = Some(u.map_or(from, |u| u.min(from)));
                        other = other.max(far(&b));
                    }
                }
                let Some(u) = u else { continue };
                if settled || reach.stray(far(&solid)) + other < FINEST || halves(t0, t1).is_none() {
                    let t = (t0 + (t1 - t0) * (u + 1.0) / 2.0).clamp(t0, t1);
                    first = Some(first.map_or(t, |f| f.min(t)));
                } else {
                    open.push(i);
                }
            }
        } else {
            open.extend(some);
        }
        if !open.is_empty() {
            let Some(tm) = halves(t0, t1) else { return Err(format!("frame {t0}: a part moves too fast to follow")) };
            let mut later = self.first_hit(chain, [sa, sb], deep, t0, tm, &open)?;
            if later.is_none() && first.is_none_or(|f| f > tm) {
                later = self.first_hit(chain, [sa, sb], deep, tm, t1, &open)?;
            }
            first = first.into_iter().chain(later).reduce(f64::min);
        }
        Ok(first)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::input::{NodeSpec, Numbers};
    use crate::joints::back;
    use crate::joints::tests::spec;
    use crate::random::Random;
    use crate::reach::{Where, stand};
    use crate::limits::THIN;

    fn mesh(boxes: &[Aabb]) -> Solids {
        let raw: Vec<u8> = boxes
            .iter()
            .flat_map(|b| {
                let c = b.corners();
                [0, 2, 3, 1, 4, 5, 7, 6, 0, 1, 5, 4, 2, 6, 7, 3, 0, 4, 6, 2, 1, 3, 7, 5].map(|i| c[i])
            })
            .flat_map(|p| p.to_array())
            .flat_map(f64::to_le_bytes)
            .collect();
        let points = boxes.len() * 24;
        Solids::read(&[[boxes.len(), 6, 4]], &mut Numbers::new(&raw[..], points, Some(points)).unwrap()).unwrap()
    }

    fn some(r: &mut Random, count: usize, thin: bool) -> Vec<Aabb> {
        (0..count)
            .map(|_| {
                let (lo, mut size) = (r.point(3.0).floor(), DVec3::ONE);
                if thin {
                    size[(r.unit() * 3.0) as usize] = r.within(THIN * 1.01, 0.02);
                }
                Aabb { lo, hi: lo + size }
            })
            .collect()
    }

    impl Moves {
        fn seen_from(&self, a: usize, b: usize, t: f64) -> DAffine3 {
            let value = |n: usize| self.tracks.value(n, t);
            back(&self.nodes.world(b, &value)) * self.nodes.world(a, &value)
        }

        /// Smallest gap of two parts at one frame; shared depth counts below zero, and more than a block is as good as any.
        fn gap(&self, a: usize, b: usize, t: f64) -> f64 {
            let m = self.seen_from(a, b, t);
            let mut least = f64::INFINITY;
            let boxes = |n: usize| {
                let s = self.solids(n).unwrap();
                (0..s.boxes.len() as u32).map(|i| Aabb::around(s.during(i, t, t, &mut Room::default()).corners.iter().copied())).collect::<Vec<_>>()
            };
            let others = boxes(b);
            for own in boxes(a) {
                let corners = own.corners().map(|c| m.transform_point3(c));
                for other in &others {
                    least = least.min(match stand(&corners, &m, other, 0.0, least.clamp(1e-9, 1.0)) {
                        Where::Overlap(deep) => -deep,
                        Where::Apart(gap, _) => gap,
                        Where::Far => f64::INFINITY,
                    });
                }
            }
            least
        }
    }

    #[test]
    fn finds_every_contact_a_dense_search_finds() {
        against_a_dense_search(99, 240);
    }

    #[test]
    #[ignore = "thousands of random machines; run by the soak gate"]
    fn soak_finds_every_contact_a_dense_search_finds() {
        against_a_dense_search(1, 500);
    }

    /// Frames at which much begins and ends at once in the random search.
    const TOGETHER: [f64; 6] = [0.0, 0.5, 0.7, 1.0, 1.4, 2.0];

    /// Random machines: a turning part with a sliding one on it, and a link that aims at the slide with a bolt on it.
    /// Some have thin plates, some parts that are there for a moment only, some a target that passes close by its link, some parts
    /// that change their shape, and some pairs that may or must touch. Some of these times begin and end together.
    fn against_a_dense_search(seed: u64, rounds: usize) {
        let mut r = Random(seed);
        let (mut found, mut clear, mut refused, mut brief, mut close) = (0, 0, 0, 0, 0);
        let (mut deeper, mut changed, mut untouched, mut touched) = (0, 0, 0, 0);
        for round in 0..rounds {
            let joint = |name: &str, parent: Option<&str>, axis: &str, at: DVec3| NodeSpec { axis: axis.into(), travel: true, at: at.to_array(), mesh: Some(name.into()), ..spec(name, parent) };
            let (turn, push) = (r.point(6.0).round(), r.point(4.0).round());
            let mut track = |size: f64| vec![[0.0, 0.0], [1.0, r.within(-size, size).round()], [1.4, r.within(-size, size)], [2.0, r.within(-size, size)]];
            let tracks = BTreeMap::from([("turn".to_string(), track(60.0)), ("push".to_string(), track(6.0))]);
            // Beside the path of the slide, so that the link whips round when the slide passes.
            let beside = turn + push + DVec3::new(r.within(-0.3, 0.3), r.within(-0.3, 0.3), r.within(-4.0, 4.0));
            let bolt = r.point(3.0).round();
            let nodes = Nodes::new(vec![
                NodeSpec { mesh: Some("hull".into()), ..spec("hull", None) },
                joint("turn", None, ["x", "y", "z"][round % 3], turn),
                NodeSpec { slide: Some([0.0, 0.0, 1.0]), scale: [1.0, if round % 2 == 0 { -1.0 } else { 1.0 }, 1.0], ..joint("push", Some("turn"), "", push) },
                NodeSpec { mesh: Some("link".into()), at: beside.to_array(), axis: ["x", "y"][round % 2].into(), aim: "push".into(), aim_axis: [1.0, -1.0][round / 2 % 2], scale: [1.0, 1.0, if round % 5 == 0 { -1.0 } else { 1.0 }], ..spec("link", None) },
                NodeSpec { mesh: Some("bolt".into()), at: bolt.to_array(), ..spec("bolt", Some("link")) },
            ])
            .unwrap();
            let parts = ["hull", "turn", "push", "link", "bolt"].map(|n| (n, some(&mut r, 4, round % 4 == 1)));
            let mut shapes = BTreeMap::new();
            for (n, (_, boxes)) in parts.iter().enumerate().filter(|(n, _)| round % 4 == 2 && (round / 4 + n) % 3 == 0) {
                let mut keys = vec![(r.within(-0.2, 0.3), mesh(boxes))];
                for t in [r.within(0.4, 1.0), r.within(1.1, 2.2)] {
                    keys.push((t, mesh(&boxes.iter().map(|b| { let lo = b.lo + r.point(0.8); Aabb { lo, hi: lo + (b.hi - b.lo) * (r.point(0.9) + 1.1) } }).collect::<Vec<_>>())));
                }
                shapes.insert(n, Solids::changing(keys).unwrap());
            }
            let mut allowed = vec![];
            if round % 5 < 2 {
                for parts in [[0, 1], [2, 0], [1, 2], [3, 2], [0, 3]] {
                    let (mut from, mut to) = (r.within(0.0, 1.0), r.within(1.0, 2.0));
                    if round % 2 == 0 {
                        let k = (r.unit() * 4.0) as usize;
                        (from, to) = (TOGETHER[k], TOGETHER[k + (r.unit() * 3.0) as usize]);
                    }
                    allowed.push(Allowed { parts, from, to, deep: [0.0, 0.05, 0.4][(r.unit() * 3.0) as usize] });
                }
                allowed.push(Allowed { from: 0.3, to: 0.6, deep: 0.2, ..allowed[0] });
            }
            let meshes = parts.map(|(n, boxes)| (n.to_string(), mesh(&boxes))).into();
            let mut shown = BTreeMap::new();
            if round % 3 == 0 {
                let from = r.within(1.0, 2.0);
                shown.insert(2, vec![[0.1, 0.1 + r.within(0.0, 0.2)], [from, from + [0.3, 1e-3, 1e-9, 0.0][round / 3 % 4]]]);
                shown.insert(1, [vec![[0.0, 1e-10], [0.2, 0.25], [1.0, 1.9]], vec![[0.7, 0.7], [1.2, 1.3]], vec![]][round / 3 % 3].clone());
            }
            if round % 5 == 1 {
                let [a, b, c, d, e, f] = TOGETHER;
                shown.insert(2, vec![[b, c], [d, d], [e, f]]);
                shown.insert(1, vec![[a, b], [c, d]]); // shares no more than two instants with the other
            }
            let stretches = if round % 7 == 0 { vec![[0.0, 1.0], [1.0, 2.0]] } else { vec![[0.0, 0.7], [0.7, 2.0]] };
            let moves = Moves { tracks: Tracks::new(&nodes, tracks).unwrap(), nodes, meshes, stretches, shown, shapes, allowed, liquids: BTreeMap::new() };
            let hits = moves.check(1);
            assert_eq!(hits, moves.check(3));
            let (hits, never) = match hits {
                Ok(hits) => (hits.found, hits.untouched),
                Err(why) => {
                    assert!(why.contains("comes nearer than 0.01"), "{why}");
                    refused += 1;
                    continue;
                }
            };
            let of = |h: &Hit| [&h.part, &h.into].map(|n| moves.nodes.find(n).unwrap());
            let deep = |a: usize, b: usize, t: f64| moves.allowed.iter().filter(|w| w.joins(a, b) && w.from <= t && t <= w.to).map(|w| w.deep + TOUCH).fold(TOUCH, f64::max);
            let there = |n: usize, t: f64| moves.shown.get(&n).is_none_or(|w| w.iter().any(|w| w[0] <= t && t <= w[1]));
            for h in &hits {
                let [a, b] = of(h);
                let gap = moves.gap(a, b, h.at);
                // Forbidden at that moment, or right beside it where an allowance begins or ends.
                let beside = [h.at, h.at - 1e-7, h.at + 1e-7].into_iter().filter(|&t| (0.0..=2.0).contains(&t) && there(a, t) && there(b, t));
                assert!(beside.into_iter().any(|t| moves.gap(a, b, t) < 4.0 * FINEST - deep(a, b, t)), "round {round}: {h:?} was allowed");
                assert!(gap < 4.0 * FINEST - h.deep, "round {round}: {h:?} is no contact but {gap} away");
                deeper += usize::from(h.deep > TOUCH);
                changed += usize::from(moves.shapes.contains_key(&a) || moves.shapes.contains_key(&b));
            }
            found += hits.len();
            for pair in moves.due() {
                let [a, b] = pair;
                // All times at which both are there and may touch.
                let mut times = vec![];
                for w in moves.allowed.iter().filter(|w| w.joins(a, b)) {
                    let cut = Cut { stretch: 0, from: w.from.max(0.0), to: w.to.min(2.0) };
                    for (a0, a1) in moves.seen(&cut, a) {
                        times.extend(moves.seen(&cut, b).into_iter().map(|(b0, b1)| (a0.max(b0), a1.min(b1))).filter(|(from, to)| from <= to));
                    }
                }
                let look = |from: f64, to: f64, count: usize| (0..=count).map(move |k| from + (to - from) * k as f64 / count as f64).map(|t| moves.gap(a, b, t)).fold(f64::INFINITY, f64::min);
                let least = times.iter().map(|&(from, to)| look(from, to, 300)).fold(f64::INFINITY, f64::min);
                let names = pair.map(|n| moves.nodes.all[n].name.clone());
                if never.contains(&names) {
                    untouched += 1;
                    assert!(least > NEAR, "round {round}: {names:?} are {least} apart, but called untouched");
                } else {
                    touched += 1;
                    // A link that whips round may come close for a ten-thousandth of a frame: look into every dip.
                    let dips = times.iter().flat_map(|&(from, to)| {
                        let at = move |k: usize| from + (to - from) * k.min(300) as f64 / 300.0;
                        let gaps: Vec<f64> = (0..=300).map(|k| moves.gap(a, b, at(k))).collect();
                        (0..=300usize).filter(|&k| gaps[k] <= gaps[k.saturating_sub(1)] && gaps[k] <= gaps[(k + 1).min(300)] && gaps[k].is_finite()).map(|k| look(at(k.saturating_sub(1)), at(k + 1), 2000)).collect::<Vec<_>>()
                    });
                    let gap = if least < NEAR { least } else { dips.fold(least, f64::min) };
                    assert!(gap < NEAR + 4.0 * FINEST, "round {round}: {names:?} are {gap} apart, but called touching");
                }
            }
            for (stretch, &[t0, t1]) in moves.stretches.iter().enumerate() {
                for (a, b) in [(0, 1), (0, 2), (1, 2), (0, 3), (1, 3), (2, 3), (0, 4), (1, 4), (2, 4)] {
                    let of_pair: Vec<&Hit> = hits.iter().filter(|h| of(h) == [a, b] || of(h) == [b, a]).collect();
                    let cut = Cut { stretch, from: t0, to: t1 };
                    let mut first = None;
                    for ((a0, a1), (b0, b1)) in moves.seen(&cut, a).into_iter().flat_map(|x| moves.seen(&cut, b).into_iter().map(move |y| (x, y))) {
                        let (from, to) = (a0.max(b0), a1.min(b1));
                        if from <= to {
                            brief += usize::from(to - from < 1e-3);
                            first = first.or_else(|| (0..=150).map(|k| from + (to - from) * k as f64 / 150.0).find(|&t| moves.gap(a, b, t) < -deep(a, b, t) - ROUND));
                        }
                    }
                    let rests = !moves.chain(a, Some(b)).any(&|n| moves.tracks.moves(n, t0, t1)) && ![a, b].iter().any(|n| moves.solids(*n).unwrap().changes(t0, t1));
                    match (first, of_pair.iter().find(|h| h.stretch == stretch || (rests && h.stretch < stretch))) {
                        (Some(t), None) => panic!("round {round}: {a} and {b} meet at {t}, but {of_pair:?}"),
                        (Some(t), Some(h)) => assert!(h.at <= t + 1e-9, "round {round}: contact at {t}, reported {}", h.at),
                        (None, None) => clear += 1,
                        (None, Some(_)) => close += 1,
                    }
                }
            }
        }
        assert!(found > rounds / 2 && clear > rounds / 2 && brief > rounds / 20 && refused < rounds / 20, "{found} {clear} {brief} {close} {refused}");
        assert!(deeper > rounds / 40 && changed > rounds / 10 && untouched > rounds / 40 && touched > rounds / 10, "{deeper} {changed} {untouched} {touched}");
    }

    #[test]
    fn poses_share_volume_exactly_when_they_are_deeper_than_touching() {
        let mut r = Random(5);
        let (mut hits, mut clear) = (0, 0);
        for _ in 0..3000 {
            let thick = [0.0019, 0.02, 1.0][(r.unit() * 3.0) as usize];
            let m = crate::joints::turn(r.point(1.0).normalize(), r.within(0.0, 3.0)) * DAffine3::from_translation(r.point(0.6));
            let own = Aabb { lo: DVec3::ZERO, hi: DVec3::new(thick, 1.0, 1.0) };
            let other = Aabb { lo: DVec3::ZERO, hi: DVec3::new(0.0019, 1.0, 1.0) };
            // The second box stands square, the first is turned: seen from the first it is the other way round.
            let turned = |b: &Aabb, m: &DAffine3| {
                let c = b.corners().map(|c| m.transform_point3(c));
                let raw: Vec<u8> = [0, 2, 3, 1, 4, 5, 7, 6, 0, 1, 5, 4, 2, 6, 7, 3, 0, 4, 6, 2, 1, 3, 7, 5].iter().flat_map(|&i| c[i].to_array()).flat_map(f64::to_le_bytes).collect();
                Solids::read(&[[1, 6, 4]], &mut Numbers::new(&raw[..], 24, Some(24)).unwrap()).unwrap()
            };
            let deep = match stand(&own.corners().map(|c| m.transform_point3(c)), &m, &other, 0.0, 1.0) {
                Where::Overlap(deep) => deep,
                _ => 0.0,
            };
            if (deep - TOUCH).abs() < 2.0 * ROUND {
                continue;
            }
            let both = crate::joints::turn(DVec3::Z, r.within(0.0, 3.0)); // and the same with both turned
            for whole in [DAffine3::IDENTITY, both] {
                let (a, b) = (turned(&own, &(whole * m)), turned(&other, &whole));
                assert_eq!((share_volume(&a, &b), share_volume(&b, &a)), (deep > TOUCH, deep > TOUCH), "{deep} deep");
            }
            if deep > TOUCH { hits += 1 } else { clear += 1 }
        }
        assert!(hits > 300 && clear > 300, "{hits} {clear}");
    }

    #[test]
    fn a_turn_past_a_near_corner_is_told_from_one_that_scrapes_it() {
        // A bar of length 9 that sweeps past a block whose nearest corner is 9.001 or 8.999 from the pivot.
        for (far, scrapes) in [(9.001, false), (8.999, true)] {
            let nodes = Nodes::new(vec![NodeSpec { mesh: Some("bar".into()), axis: "z".into(), travel: true, ..spec("bar", None) }, NodeSpec { mesh: Some("post".into()), ..spec("post", None) }]).unwrap();
            let tracks = Tracks::new(&nodes, BTreeMap::from([("bar".into(), vec![[0.0, -40.0], [1.0, 50.0]])])).unwrap();
            let bar = Aabb { lo: DVec3::ZERO, hi: DVec3::new((81.0f64 - 1.0).sqrt(), 1.0, 1.0) };
            let post = Aabb { lo: DVec3::new(far, -0.5, 0.0), hi: DVec3::new(far + 1.0, 0.5, 1.0) };
            let moves = Moves { nodes, tracks, meshes: [("bar".into(), mesh(&[bar])), ("post".into(), mesh(&[post]))].into(), stretches: vec![[0.0, 1.0]], shown: BTreeMap::new(), shapes: BTreeMap::new(), allowed: vec![], liquids: BTreeMap::new() };
            assert_eq!(!moves.check(1).unwrap().found.is_empty(), scrapes, "{far}");
        }
    }

    #[test]
    fn a_bent_path_is_not_taken_for_a_straight_one() {
        // A narrow block (a wide one tilts more than its path bends) whose inner face passes 9 blocks from the pivot,
        // over a corner that stands 9.0015 or 8.9985 out: cut for a moment or not at all, wherever that falls in a step.
        for phase in 0..40 {
            let angle = (15.0 + 1.5 * phase as f64).to_radians();
            for (far, cut) in [(9.0015, true), (8.9985, false)] {
                for aimed in [false, true] {
                    let corner = DVec3::new(0.5, far * angle.sin(), far * angle.cos());
                    let post = Aabb { lo: corner - DVec3::ONE, hi: corner };
                    let block = Aabb { lo: DVec3::new(-0.5, -0.02, 9.0), hi: DVec3::new(0.5, 0.02, 10.0) };
                    let arm = NodeSpec { mesh: Some("arm".into()), axis: "x".into(), ..spec("arm", None) };
                    let (nodes, track) = if aimed {
                        let target = NodeSpec { slide: Some([0.0, 1.0, 0.0]), travel: true, at: [0.0, 0.0, 1.5], ..spec("target", None) };
                        (vec![NodeSpec { aim: "target".into(), ..arm }, target], ("target", 0.2, 9.0))
                    } else {
                        (vec![NodeSpec { travel: true, ..arm }], ("arm", 0.0, -90.0))
                    };
                    let nodes = Nodes::new(nodes.into_iter().chain([NodeSpec { mesh: Some("post".into()), ..spec("post", None) }]).collect()).unwrap();
                    let tracks = Tracks::new(&nodes, BTreeMap::from([(track.0.to_string(), vec![[0.0, track.1], [1.0, track.2]])])).unwrap();
                    let moves = Moves { nodes, tracks, meshes: [("arm".into(), mesh(&[block])), ("post".into(), mesh(&[post]))].into(), stretches: vec![[0.0, 1.0]], shown: BTreeMap::new(), shapes: BTreeMap::new(), allowed: vec![], liquids: BTreeMap::new() };
                    assert_eq!(!moves.check(1).unwrap().found.is_empty(), cut, "corner at {angle}, {far} out, aimed {aimed}");
                }
            }
        }
    }
}
