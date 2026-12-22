//! Proof that boxes carried by joints stay clear of fixed ones in every pose of a range, and how close they come.
//!
//! A range of poses is one box, such as a train of 20 degrees each way with a lift and a slide. In its middle pose
//! every moving box has an exact distance to the fixed ones; for the rest of the range `reach` limits how far it can
//! go along any axis. If some axis keeps the two apart all the time, the pair is done. What is left goes on to the
//! two halves of the range. So the answer holds for every pose in between and for all joints at once.

use std::collections::BTreeMap;
use std::sync::Arc;

use glam::{DAffine3, DVec3};
use serde::Serialize;

use crate::joints::{Drive, Nodes, back};
use crate::reach::{Reach, Stand, Swing, kept, stand};
use crate::solids::TOUCH;
use crate::tree::{Aabb, Below, Tree};
use crate::work;

/// Gaps are not followed beyond this many blocks.
const FAR: f64 = 8.0;
/// The smallest gap is found to within this many blocks, or this share of it.
const CLOSE: f64 = 0.05;
const SHARE: f64 = 0.1;
/// Blocks a box may still move when a range is no longer halved. What is undecided then is called contact.
const FINEST: f64 = 0.01;
/// Ranges worked on between two looks at the smallest gap so far. It must not follow the number of threads.
const ROUND: usize = 64;

pub struct Boxes {
    pub all: Vec<Aabb>,
    tree: Tree,
}

impl Boxes {
    pub fn new(all: Vec<Aabb>) -> Result<Boxes, String> {
        if all.iter().any(|b| !(b.lo.cmplt(b.hi).all())) {
            return Err("a box is flat or turned inside out".into());
        }
        let tree = Tree::new(&all)?;
        Ok(Boxes { all, tree })
    }
}

struct Joint {
    how: Drive,
    range: usize,
    /// -1 for a joint that carries the fixed boxes: it is undone.
    sign: f64,
    /// From the joint further out to this one.
    place: DAffine3,
}

/// One moving assembly: the joints between it and the fixed boxes, outermost first.
struct Part {
    name: String,
    boxes: Boxes,
    joints: Vec<Joint>,
    end: DAffine3,
}

type Range = Vec<[f64; 2]>;

#[derive(Serialize, Debug, Clone, PartialEq)]
pub struct Place {
    pub part: String,
    /// Middle of the moving box, in the frame of the fixed ones.
    pub at: [f64; 3],
    pub pose: BTreeMap<String, f64>,
    pub gap: f64,
}

#[derive(Serialize, Debug, PartialEq)]
pub struct Verdict {
    /// Where parts touch, or come nearer than asked; empty when they are clear in every pose.
    pub found: Vec<Place>,
    /// The closest pose met, if anything comes within reach.
    pub closest: Option<Place>,
    /// No pose has a smaller gap than this. Only says something when `found` is empty.
    pub proven: f64,
}

pub struct Swept {
    parts: Vec<Part>,
    fixed: Boxes,
    names: Vec<String>,
    least: f64,
}

/// A range with the branches (part, branch) of the moving boxes that are not yet proven clear in it.
struct Todo {
    range: Range,
    left: Arc<Vec<(u32, u32)>>,
}

#[derive(Default)]
struct Outcome {
    contacts: Vec<Place>,
    /// Nearest place seen, if nearer than the best before.
    nearer: Option<Place>,
    left: Vec<(u32, u32)>,
    stray: f64,
    split: usize,
}

impl Swept {
    pub fn new(nodes: &Nodes, ranges: BTreeMap<String, [f64; 2]>, parts: Vec<(String, Boxes)>, fixed: Boxes, frame: Option<&str>, least: f64) -> Result<(Swept, Range), String> {
        let (names, range): (Vec<String>, Range) = ranges.into_iter().unzip();
        if !(0.0..FAR).contains(&least) {
            return Err(format!("the smallest gap must lie between 0 and {FAR} blocks"));
        }
        let mut joints = BTreeMap::new();
        for (i, (name, [lo, hi])) in names.iter().zip(&range).enumerate() {
            let n = nodes.find(name)?;
            if nodes.all[n].drive.is_none() {
                return Err(format!("range of {name:?}: this node is not a joint"));
            }
            if lo > hi || lo.abs().max(hi.abs()) > 1e6 {
                return Err(format!("range of {name:?}: {lo} to {hi} is not a range"));
            }
            joints.insert(n, i);
        }
        let frame = frame.map(|f| nodes.find(f)).transpose()?;
        let out = parts
            .into_iter()
            .map(|(name, boxes)| {
                let node = nodes.find(&name)?;
                let carriers: Vec<usize> = nodes.carriers(node).collect();
                let below: Vec<usize> = frame.iter().flat_map(|&f| nodes.carriers(f)).take_while(|n| !carriers.contains(n)).collect();
                let shared = frame.and_then(|f| nodes.carriers(f).find(|n| carriers.contains(n)));
                let above: Vec<usize> = carriers.iter().copied().take_while(|n| Some(*n) != shared).collect();
                if nodes.all[node].aim.is_some() || frame.is_some_and(|f| nodes.all[f].aim.is_some()) {
                    return Err(format!("{name:?}: a link that aims at another part has no range of its own"));
                }
                // Out of the frame of the fixed boxes to the carrier both share, then in to the part.
                let (mut chain, mut place) = (vec![], DAffine3::IDENTITY);
                for n in below {
                    if let Some((how, &range)) = nodes.all[n].drive.zip(joints.get(&n)) {
                        chain.push(Joint { how, range, sign: -1.0, place: std::mem::replace(&mut place, DAffine3::IDENTITY) });
                    }
                    place *= back(&nodes.all[n].place);
                }
                for n in above.into_iter().rev() {
                    place *= nodes.all[n].place;
                    if let Some((how, &range)) = nodes.all[n].drive.zip(joints.get(&n)) {
                        chain.push(Joint { how, range, sign: 1.0, place: std::mem::replace(&mut place, DAffine3::IDENTITY) });
                    }
                }
                Ok(Part { name, boxes, joints: chain, end: place })
            })
            .collect::<Result<_, String>>()?;
        Ok((Swept { parts: out, fixed, names, least }, range))
    }

    pub fn certify(&self, whole: Range, threads: usize) -> Verdict {
        let left = (0..self.parts.len() as u32).filter(|&p| !self.parts[p as usize].boxes.tree.is_empty()).map(|p| (p, 0)).collect();
        let mut stack = vec![Todo { range: whole, left: Arc::new(left) }];
        let mut closest: Option<Place> = None;
        while !stack.is_empty() {
            let round = stack.split_off(stack.len().saturating_sub(ROUND));
            let best = closest.as_ref().map_or(FAR, |c| c.gap);
            let outcomes = work::each(threads, round.len(), |i| self.work(&round[round.len() - 1 - i], best));
            let mut next = vec![];
            for (o, todo) in outcomes.into_iter().zip(round.into_iter().rev()) {
                if !o.contacts.is_empty() {
                    return Verdict { closest: o.contacts.first().cloned(), found: o.contacts, proven: 0.0 };
                }
                if let Some(n) = o.nearer.filter(|n| closest.as_ref().is_none_or(|c| n.gap < c.gap)) {
                    closest = Some(n);
                }
                if o.left.is_empty() {
                    continue;
                }
                if o.stray < FINEST {
                    let (part, branch) = o.left[0];
                    let part = &self.parts[part as usize];
                    let place = self.place(part, &part.boxes.tree.bounds(branch), &todo.range, 0.0);
                    return Verdict { found: vec![place], closest, proven: 0.0 };
                }
                let left = Arc::new(o.left);
                let [a, b] = todo.range[o.split];
                for half in [[a, (a + b) / 2.0], [(a + b) / 2.0, b]] {
                    let mut range = todo.range.clone();
                    range[o.split] = half;
                    next.push(Todo { range, left: left.clone() });
                }
            }
            next.reverse();
            stack.append(&mut next);
        }
        let best = closest.as_ref().map_or(FAR, |c| c.gap);
        let found = closest.iter().filter(|c| c.gap < self.least - TOUCH).cloned().collect();
        Verdict { found, proven: self.wanted(best).max(0.0), closest }
    }

    /// Gap that must be proven for a pair to need no more work, when the smallest one met is `best`.
    fn wanted(&self, best: f64) -> f64 {
        let least = if self.least > 0.0 && best >= self.least - TOUCH { self.least - TOUCH } else { -TOUCH };
        (best - CLOSE.max(SHARE * best)).max(least)
    }

    fn place(&self, part: &Part, own: &Aabb, range: &Range, gap: f64) -> Place {
        let at = self.stands(part, range).0.transform_point3((own.lo + own.hi) / 2.0);
        let pose = self.names.iter().cloned().zip(range.iter().map(|[a, b]| (a + b) / 2.0)).collect();
        Place { part: part.name.clone(), at: at.to_array(), pose, gap }
    }

    /// The part in the middle of the range, and its joints there, innermost first.
    fn stands(&self, part: &Part, range: &Range) -> (DAffine3, Vec<Swing>) {
        let mut m = DAffine3::IDENTITY;
        let mut joints = Vec::with_capacity(part.joints.len());
        for j in &part.joints {
            m *= j.place;
            let [lo, hi] = range[j.range];
            let (way, half) = match j.how {
                Drive::Turn(axis) => (axis, ((hi - lo) / 2.0).to_radians()),
                Drive::Slide(way) => (way, (hi - lo) / 2.0),
            };
            joints.push(Swing { how: j.how, way: m.transform_vector3(way), pivot: m.translation, half });
            m *= j.how.at(j.sign * (lo + hi) / 2.0);
        }
        joints.reverse();
        (m * part.end, joints)
    }

    fn work(&self, todo: &Todo, best: f64) -> Outcome {
        let mut out = Outcome::default();
        let mut near = best;
        let mut share = vec![0.0f64; self.names.len()];
        let per_part: Vec<(usize, &[(u32, u32)])> = todo.left.chunk_by(|a, b| a.0 == b.0).map(|c| (c[0].0 as usize, c)).collect();
        let stands: Vec<_> = per_part.iter().map(|&(p, _)| self.stands(&self.parts[p], &todo.range)).collect();
        for (&(p, branches), (m, _)) in per_part.iter().zip(&stands) {
            let part = &self.parts[p];
            if let Some((i, gap)) = self.closest(part, branches, m, &mut near) {
                let place = self.place(part, &part.boxes.all[i as usize], &todo.range, gap);
                if gap < 0.0 { out.contacts.push(place) } else { out.nearer = Some(place) }
            }
        }
        if !out.contacts.is_empty() {
            return out;
        }
        let enough = self.wanted(near);
        for (&(p, branches), (m, joints)) in per_part.iter().zip(&stands) {
            let part = &self.parts[p];
            let mut mine = vec![0.0f64; joints.len()];
            for &(_, b) in branches {
                self.unproven(p as u32, b, m, joints, enough, &mut out, &mut mine);
            }
            for (s, j) in mine.iter().zip(part.joints.iter().rev()) {
                share[j.range] = share[j.range].max(*s);
            }
        }
        out.split = (0..share.len()).fold(0, |k, i| if share[i] > share[k] { i } else { k });
        out
    }

    /// The moving box nearest to the fixed ones where it stands, if nearer than `near`; a negative gap is shared depth.
    fn closest(&self, part: &Part, branches: &[(u32, u32)], m: &DAffine3, near: &mut f64) -> Option<(u32, f64)> {
        let mut found = None;
        let mut stack: Vec<u32> = branches.iter().rev().map(|b| b.1).collect();
        while let Some(branch) = stack.pop() {
            let around = |b: &Aabb| Aabb::around(b.corners().map(|c| m.transform_point3(c)));
            // Distance 0 is only beaten by shared depth, so the search never closes in further than touching.
            let bounds = around(&part.boxes.tree.bounds(branch)).grown(near.max(1e-9));
            if self.fixed.tree.search(bounds, |i, _| !self.fixed.all[i as usize].meets(&bounds)) {
                continue;
            }
            match part.boxes.tree.below(branch) {
                Below::Fork(a, b) => stack.extend([b, a]),
                Below::Leaf(items) => {
                    for &i in items {
                        let corners = part.boxes.all[i as usize].corners().map(|c| m.transform_point3(c));
                        let own = Aabb::around(corners);
                        let whole = self.fixed.tree.search(own.grown(near.max(1e-9)), |f, look| {
                            let other = &self.fixed.all[f as usize];
                            if !other.meets(look) {
                                return true;
                            }
                            match stand(&corners, m, other, TOUCH, near.max(1e-9)) {
                                Stand::Overlap(deep) => {
                                    found = Some((i, -deep));
                                    return false;
                                }
                                Stand::Apart(gap, _) if gap < *near => {
                                    *near = gap;
                                    *look = own.grown(near.max(1e-9));
                                    found = Some((i, gap));
                                }
                                _ => {}
                            }
                            true
                        });
                        if !whole {
                            return found;
                        }
                    }
                }
            }
        }
        found
    }

    /// Lists in `out.left` what of a branch may come closer than `enough` somewhere in the range. Returns whether all of it may.
    #[allow(clippy::too_many_arguments)]
    fn unproven(&self, p: u32, branch: u32, m: &DAffine3, joints: &[Swing], enough: f64, out: &mut Outcome, share: &mut [f64]) -> bool {
        let boxes = &self.parts[p as usize].boxes;
        let reach = |b: &Aabb| Reach { joints, corners: b.corners().map(|c| m.transform_point3(c)) };
        let near = reach(&boxes.tree.bounds(branch)).bounds().grown(enough);
        if self.fixed.tree.search(near, |f, _| !self.fixed.all[f as usize].meets(&near)) {
            return false;
        }
        let before = out.left.len();
        let all = match boxes.tree.below(branch) {
            Below::Fork(a, b) => {
                let first = self.unproven(p, a, m, joints, enough, out, share);
                self.unproven(p, b, m, joints, enough, out, share) && first
            }
            Below::Leaf(items) => {
                let mut any = false;
                for &i in items {
                    let reach = reach(&boxes.all[i as usize]);
                    let near = reach.bounds().grown(enough);
                    let clear = self.fixed.tree.search(near, |f, _| {
                        let other = &self.fixed.all[f as usize];
                        !other.meets(&near) || self.apart(&reach, m, other, enough)
                    });
                    if !clear {
                        any = true;
                        out.stray = out.stray.max(reach.stray());
                        reach.shares(share);
                    }
                }
                any
            }
        };
        if all {
            out.left.truncate(before);
            out.left.push((p, branch));
        }
        all
    }

    fn apart(&self, reach: &Reach, m: &DAffine3, other: &Aabb, enough: f64) -> bool {
        if kept(reach, m, other, enough, None) >= enough {
            return true;
        }
        match stand(&reach.corners, m, other, TOUCH, f64::INFINITY) {
            // Corner to corner, only the way between the nearest points shows the whole gap.
            Stand::Apart(gap, way) if gap > enough.max(0.0) && way != DVec3::ZERO => kept(reach, m, other, enough, Some(way)) >= enough,
            _ => false,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::input::NodeSpec;
    use crate::joints::tests::spec;
    use crate::random::Random;

    fn block(x: f64, y: f64, z: f64) -> Aabb {
        let lo = DVec3::new(x, y, z);
        Aabb { lo, hi: lo + DVec3::ONE }
    }

    fn blocks(r: &mut Random, count: usize, size: f64) -> Vec<Aabb> {
        (0..count).map(|_| r.point(size).floor()).map(|p| block(p.x, p.y, p.z)).collect()
    }

    /// A train, a lift on it and a slide on that, with a side arm that can carry the fixed blocks.
    fn gun(at: [DVec3; 2]) -> Nodes {
        let joint = |name: &str, parent: Option<&str>, axis: &str, at: DVec3| NodeSpec { axis: axis.into(), travel: true, at: at.to_array(), ..spec(name, parent) };
        Nodes::new(vec![
            joint("train", None, "z", DVec3::ZERO),
            NodeSpec { scale: [1.0, -1.0, 1.0], ..joint("lift", Some("train"), "y", at[0]) },
            NodeSpec { slide: Some([1.0, 0.0, 0.0]), ..joint("slide", Some("lift"), "", DVec3::ZERO) },
            joint("arm", Some("train"), "x", at[1]),
        ])
        .unwrap()
    }

    fn ranges(of: &[(&str, f64, f64)]) -> BTreeMap<String, [f64; 2]> {
        of.iter().map(|&(n, a, b)| (n.to_string(), [a, b])).collect()
    }

    fn verdict(nodes: &Nodes, moving: &[Aabb], fixed: &[Aabb], of: &[(&str, f64, f64)], frame: Option<&str>, gap: f64, threads: usize) -> Verdict {
        let parts = vec![("slide".to_string(), Boxes::new(moving.to_vec()).unwrap())];
        let (swept, range) = Swept::new(nodes, ranges(of), parts, Boxes::new(fixed.to_vec()).unwrap(), frame, gap).unwrap();
        swept.certify(range, threads)
    }

    /// Smallest gap in one pose; shared depth counts below zero.
    fn gap_at(nodes: &Nodes, moving: &[Aabb], fixed: &[Aabb], frame: Option<&str>, pose: &BTreeMap<String, f64>) -> f64 {
        let value = |n: usize| pose.get(&nodes.all[n].name).copied().unwrap_or(0.0);
        let out = frame.map_or(DAffine3::IDENTITY, |f| nodes.world(nodes.find(f).unwrap(), &value));
        let m = back(&out) * nodes.world(nodes.find("slide").unwrap(), &value);
        let mut least = f64::INFINITY;
        for a in moving {
            let corners = a.corners().map(|c| m.transform_point3(c));
            for b in fixed {
                least = least.min(match stand(&corners, &m, b, TOUCH, least.max(1e-9)) {
                    Stand::Overlap(deep) => -deep,
                    Stand::Apart(gap, _) => gap,
                    Stand::Far => f64::INFINITY,
                });
            }
        }
        least
    }

    #[test]
    fn never_clear_where_a_dense_search_finds_contact() {
        against_a_dense_search(2024, 240);
    }

    #[test]
    #[ignore = "thousands of random guns; run by the soak gate"]
    fn soak_never_clear_where_a_dense_search_finds_contact() {
        against_a_dense_search(1, 1_500);
    }

    fn against_a_dense_search(seed: u64, rounds: usize) {
        let mut r = Random(seed);
        let (mut clear, mut contact, mut close) = (0, 0, 0);
        for round in 0..rounds {
            let nodes = gun([r.point(2.0).round(), r.point(2.0).round()]);
            let moving = blocks(&mut r, 5, 2.5);
            let fixed: Vec<Aabb> = blocks(&mut r, 14, 6.0).into_iter().filter(|b| b.lo.length() > 3.5).collect();
            let wide = if round % 3 == 0 { 8.0 } else { 45.0 };
            let (a, b, c) = (r.within(-90.0, 90.0).round(), r.within(-45.0, 45.0).round(), r.within(-2.0, 2.0).round());
            let mut of = [("train", a, a + r.within(0.0, wide)), ("lift", b, b + r.within(0.0, wide)), ("slide", c, c + r.within(0.0, 2.0)), ("arm", -10.0, r.within(-10.0, 20.0))];
            if round % 2 == 0 {
                // Square to the grid in the middle of the range, where faces lie flush.
                let square = 90.0 * r.within(-1.0, 1.0).round();
                of = [("train", square - wide / 2.0, square + wide / 2.0), ("lift", -b.abs() / 9.0, b.abs() / 9.0), ("slide", c - 1.0, c + 1.0), ("arm", -5.0, 5.0)];
                of[1 + round / 2 % 3].1 = 0.0;
                of[1 + round / 2 % 3].2 = 0.0;
            }
            let frame = [None, Some("train"), Some("arm")][round % 3];
            let v = verdict(&nodes, &moving, &fixed, &of, frame, 0.0, 1);
            assert_eq!(v, verdict(&nodes, &moving, &fixed, &of, frame, 0.0, 4));

            let mut least = f64::INFINITY;
            for k in 0..600 {
                // The ends of every range as often as the middle: contact likes the corners.
                let pose = of.iter().map(|&(n, a, b)| (n.to_string(), if k == 0 { a } else { a + (b - a) * r.within(-0.3, 1.3).clamp(0.0, 1.0) })).collect();
                least = least.min(gap_at(&nodes, &moving, &fixed, frame, &pose));
            }
            if least < -TOUCH {
                assert!(!v.found.is_empty(), "round {round}: called clear, but {least} deep");
            }
            match v.found.first() {
                Some(p) => {
                    contact += 1;
                    let real = gap_at(&nodes, &moving, &fixed, frame, &p.pose);
                    assert!(real < 2.0 * FINEST, "round {round}: contact claimed {real} away");
                }
                None => {
                    clear += 1;
                    assert!(least >= v.proven - 1e-9 - TOUCH, "round {round}: {least} is nearer than the proven {}", v.proven);
                    if let Some(c) = &v.closest {
                        close += 1;
                        let real = gap_at(&nodes, &moving, &fixed, frame, &c.pose);
                        assert!(real <= c.gap + 1e-9 && real >= v.proven - 1e-9 - TOUCH, "round {round}: {real} there, not {}", c.gap);
                        assert!(c.gap - v.proven <= CLOSE.max(SHARE * c.gap) + TOUCH);
                    }
                }
            }
        }
        assert!(clear > 20 && contact > 20 && close > 20, "{clear} {contact} {close}");
    }

    #[test]
    fn flush_faces_are_clear_and_a_block_in_the_way_is_not() {
        let nodes = gun([DVec3::ZERO; 2]);
        let bar: Vec<Aabb> = (-6..0).map(|x| block(x as f64, 0.0, 0.0)).collect();
        let floor: Vec<Aabb> = (-12..12).flat_map(|x| (-12..12).map(move |y| block(x as f64, y as f64, -1.0))).collect();
        let turning = [("train", -180.0, 180.0), ("slide", 0.0, 4.0)];
        let v = verdict(&nodes, &bar, &floor, &turning, None, 0.0, 2);
        assert!(v.found.is_empty() && v.closest.unwrap().gap < 1e-9);
        // The mirrored lift carries the bar at y -1 to 0.
        let wall: Vec<Aabb> = floor.iter().copied().chain([block(4.0, -1.0, 0.0)]).collect();
        assert!(verdict(&nodes, &bar, &wall, &[("slide", 0.0, 4.0)], None, 0.0, 2).found.is_empty()); // ends flush
        assert!(!verdict(&nodes, &bar, &wall, &[("slide", 0.0, 4.001)], None, 0.0, 2).found.is_empty());
        assert!(!verdict(&nodes, &bar, &wall, &turning, None, 0.0, 2).found.is_empty());
        assert!(verdict(&nodes, &bar, &floor, &[("lift", 0.0, 20.0), ("train", 0.0, 90.0)], None, 0.0, 2).found.is_empty()); // rises off the floor
        assert!(!verdict(&nodes, &bar, &floor, &[("lift", -0.1, 20.0), ("train", 0.0, 90.0)], None, 0.0, 2).found.is_empty()); // dips into it
        assert!(verdict(&nodes, &bar, &floor, &turning, Some("train"), 0.0, 2).found.is_empty()); // rides along
    }

    #[test]
    fn a_wanted_gap_is_kept_or_reported_with_its_place() {
        let nodes = gun([DVec3::ZERO; 2]);
        let (bar, post) = ([block(0.0, 0.0, 0.0)], [block(6.5, 0.0, 0.0)]);
        let slide = [("slide", 0.0, 5.0)];
        let v = verdict(&nodes, &bar, &post, &slide, None, 0.5, 1);
        assert!(v.found.is_empty() && v.proven >= 0.5 - TOUCH, "{v:?}");
        let v = verdict(&nodes, &bar, &post, &slide, None, 0.6, 1);
        assert_eq!(v.found.len(), 1);
        assert!(v.found[0].gap < 0.6 && v.found[0].gap >= 0.5 && v.found[0].pose["slide"] > 4.8, "{v:?}");
        assert_eq!(verdict(&nodes, &bar, &[block(40.0, 0.0, 0.0)], &slide, None, 0.0, 1).closest, None);
    }

    #[test]
    fn nonsense_is_refused() {
        let nodes = gun([DVec3::ZERO; 2]);
        let one = || Boxes::new(vec![block(0.0, 0.0, 0.0)]).unwrap();
        let ask = |of: &[(&str, f64, f64)], part: &str, frame: Option<&str>, gap: f64| Swept::new(&nodes, ranges(of), vec![(part.into(), one())], one(), frame, gap).is_err();
        assert!(!ask(&[("train", 0.0, 1.0)], "slide", None, 0.0));
        assert!(ask(&[("train", 1.0, 0.0)], "slide", None, 0.0));
        assert!(ask(&[("hull", 0.0, 1.0)], "slide", None, 0.0));
        assert!(ask(&[], "hull", None, 0.0) && ask(&[], "slide", Some("hull"), 0.0) && ask(&[], "slide", None, -1.0));
        assert!(Boxes::new(vec![Aabb { lo: DVec3::ONE, hi: DVec3::ZERO }]).is_err());
    }
}
