//! Whole tables of moves: volume that two parts share at any moment, between the frames as well as on them.

use std::collections::{BTreeMap, HashMap};

use glam::{DAffine3, DVec3};
use serde::Serialize;

use crate::joints::{Drive, Nodes, Tracks, back};
use crate::solids::{Solids, TOUCH, first_shared};
use crate::tree::Aabb;
use crate::work;

/// Blocks a turning solid may leave the straight path it is tested along; straight moves leave it by none.
const SLOP: f64 = 0.005;
/// Degrees a pair may turn before its boxes are renewed.
const TURN: f64 = 10.0;
/// An aimed link follows its target, never through more than a right angle.
const AIMED: f64 = 90.0;

pub struct Moves {
    pub nodes: Nodes,
    pub tracks: Tracks,
    pub meshes: HashMap<String, Solids>,
    pub stretches: Vec<[f64; 2]>,
    /// (stretch, node) to the frames between which the node is there.
    pub shown: BTreeMap<(usize, usize), (f64, f64)>,
}

/// The first moment in a stretch at which one part cuts into another.
#[derive(Serialize, Debug, PartialEq)]
pub struct Hit {
    pub stretch: usize,
    pub part: String,
    pub into: String,
    pub at: f64,
}

struct Swept {
    node: usize,
    bounds: Aabb,
    turn: f64,
}

struct Pair {
    stretch: usize,
    a: usize,
    b: usize,
    from: f64,
    to: f64,
    pieces: usize,
}

fn pieces(turn: f64) -> usize {
    ((turn / TURN).ceil() as usize).max(1)
}

fn along(from: f64, to: f64, k: usize, n: usize) -> f64 {
    if k == n { to } else { from + (to - from) * k as f64 / n as f64 }
}

fn largest(m: &DAffine3, n: &DAffine3) -> f64 {
    m.to_cols_array().iter().zip(n.to_cols_array()).map(|(a, b)| (a - b).abs()).fold(0.0, f64::max)
}

impl Moves {
    pub fn check(&self, threads: usize) -> Result<Vec<Hit>, String> {
        for &[a, b] in &self.stretches {
            if a > b {
                return Err(format!("a stretch runs backwards, from {a} to {b}"));
            }
        }
        for n in self.nodes.all.iter().filter(|n| !n.effect) {
            if let Some(m) = n.mesh.as_ref().filter(|m| !self.meshes.contains_key(*m)) {
                return Err(format!("node {:?} wants mesh {m:?}, which was not sent", n.name));
            }
        }
        let pairs: Vec<Pair> = work::each(threads, self.stretches.len(), |s| self.pairs(s)).into_iter().flatten().collect();
        let hits = work::each(threads, pairs.len(), |i| self.hit(&pairs[i]));
        Ok(pairs
            .iter()
            .zip(hits)
            .filter_map(|(p, at)| Some(Hit { stretch: p.stretch, part: self.nodes.all[p.a].name.clone(), into: self.nodes.all[p.b].name.clone(), at: at? }))
            .collect())
    }

    fn world(&self, node: usize, t: f64) -> DAffine3 {
        self.nodes.world(node, &|n| self.tracks.value(n, t))
    }

    fn solids(&self, node: usize) -> Option<&Solids> {
        self.nodes.all[node].mesh.as_ref().and_then(|m| self.meshes.get(m)).filter(|s| !s.boxes.is_empty())
    }

    fn seen(&self, stretch: usize, node: usize) -> (f64, f64) {
        let [a, b] = self.stretches[stretch];
        self.shown.get(&(stretch, node)).map_or((a, b), |&(from, to)| (from.max(a), to.min(b)))
    }

    /// Room a part sweeps during a stretch, and the degrees it may turn.
    fn swept(&self, stretch: usize, node: usize) -> Option<Swept> {
        let solids = self.solids(node).filter(|_| !self.nodes.all[node].effect)?;
        let [t0, t1] = self.stretches[stretch];
        let (from, to) = self.seen(stretch, node);
        if from > to || (from == to && t0 < t1) {
            return None;
        }
        let (mut pivots, mut turn, mut slid) = (vec![], 0.0, 0.0);
        for n in self.nodes.carriers(node) {
            let n_ = &self.nodes.all[n];
            let push = if self.tracks.driven(n) { (self.tracks.value(n, t0) - self.tracks.value(n, t1)).abs() } else { 0.0 };
            match n_.drive {
                Some(Drive::Slide(way)) => slid += push * way.length(),
                drive if push > 0.0 || n_.aim.is_some() => {
                    pivots.push(n);
                    turn += if drive.is_some() { push } else { AIMED };
                }
                _ => {}
            }
        }
        let parts = pieces(turn);
        let ends = solids.tree.bounds(0).corners();
        let (mut bounds, mut arm) = (Aabb::EMPTY, 0.0f64);
        for k in 0..=parts {
            let t = along(t0, t1, k, parts);
            let m = self.world(node, t);
            let at = ends.map(|p| m.transform_point3(p));
            bounds = bounds.join(Aabb::around(at));
            for &p in &pivots {
                let pivot = self.world(p, t).translation;
                arm = at.iter().map(|q| q.distance(pivot)).fold(arm, f64::max);
            }
        }
        let w = (turn / parts as f64).to_radians();
        let slack = (arm * w * w + 2.0 * w * slid / parts as f64) / 8.0; // an arc leaves its chord by no more
        Some(Swept { node, bounds: bounds.grown(slack), turn })
    }

    fn pairs(&self, stretch: usize) -> Vec<Pair> {
        let parts: Vec<Swept> = (0..self.nodes.all.len()).filter_map(|n| self.swept(stretch, n)).collect();
        let size = |s: &Swept| self.solids(s.node).map_or(0, |m| m.boxes.len());
        let mut out = vec![];
        for (i, a) in parts.iter().enumerate() {
            for b in &parts[i + 1..] {
                if !a.bounds.grown(-TOUCH).meets(&b.bounds) {
                    continue;
                }
                let ((a0, a1), (b0, b1)) = (self.seen(stretch, a.node), self.seen(stretch, b.node));
                let (from, to) = (a0.max(b0), a1.min(b1));
                if from < to {
                    let (a_, b_) = if size(a) <= size(b) { (a, b) } else { (b, a) };
                    out.push(Pair { stretch, a: a_.node, b: b_.node, from, to, pieces: pieces(a.turn + b.turn) });
                }
            }
        }
        out
    }

    fn hit(&self, p: &Pair) -> Option<f64> {
        let (sa, sb) = (self.solids(p.a)?, self.solids(p.b)?);
        let all: Vec<u32> = (0..sa.boxes.len() as u32).collect();
        (0..p.pieces).find_map(|k| self.first_hit(p, sa, sb, along(p.from, p.to, k, p.pieces), along(p.from, p.to, k + 1, p.pieces), &all))
    }

    /// Frame at which any of `some` solids of `a` cuts into `b`. All is seen from `b`, where its solids stand still.
    fn first_hit(&self, p: &Pair, sa: &Solids, sb: &Solids, t0: f64, t1: f64, some: &[u32]) -> Option<f64> {
        let tm = (t0 + t1) / 2.0;
        let [m0, m, m1] = [t0, tm, t1].map(|t| back(&self.world(p.b, t)) * self.world(p.a, t));
        if largest(&m0, &m1).max(largest(&m0, &m)) < 1e-9 {
            return None; // they travel together; their contact was seen when they last moved
        }
        let (mut first, mut bent) = (None::<f64>, vec![]);
        let (mut room_a, mut room_b) = ([DVec3::ZERO; 8], [DVec3::ZERO; 8]);
        let (mut start, mut near) = (vec![], vec![]);
        for &i in some {
            let a = sa.get(i, &mut room_a);
            // The path of its middle, and the solid as it stands halfway, slid back to the beginning.
            let middle = a.corners.iter().sum::<DVec3>() / a.corners.len() as f64;
            let step = m1.transform_point3(middle) - m0.transform_point3(middle);
            start.clear();
            start.extend(a.corners.iter().map(|&c| m.transform_point3(c) - step / 2.0));
            let stray = a.corners.iter().zip(&start).fold(0.0f64, |s, (&c, &p)| {
                s.max((m0.transform_point3(c) - p).abs().max_element()).max((m1.transform_point3(c) - p - step).abs().max_element())
            });
            let begin = Aabb::around(start.iter().copied());
            let swept = begin.join(Aabb { lo: begin.lo + step, hi: begin.hi + step }).grown(1.5 * stray - TOUCH);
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
            if stray > SLOP {
                bent.push(i);
                continue;
            }
            let depth = if stray < 1e-9 { TOUCH } else { SLOP };
            for &j in &near {
                let b = sb.get(j, &mut room_b);
                if let Some(s) = first_shared(&a, &start, &m.matrix3, step, &b, depth) {
                    let t = t0 + (t1 - t0) * s;
                    first = Some(first.map_or(t, |f| f.min(t)));
                }
            }
        }
        if !bent.is_empty() {
            let mut later = self.first_hit(p, sa, sb, t0, tm, &bent);
            if later.is_none() && first.is_none_or(|f| f > tm) {
                later = self.first_hit(p, sa, sb, tm, t1, &bent);
            }
            first = first.into_iter().chain(later).reduce(f64::min);
        }
        first
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::input::{NodeSpec, Numbers};
    use crate::joints::tests::spec;
    use crate::random::Random;
    use crate::reach::{Stand, stand};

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
        Solids::read(&[[boxes.len(), 6, 4]], &mut Numbers::new(&raw[..], Some(boxes.len() * 24)).unwrap()).unwrap()
    }

    fn some(r: &mut Random, count: usize) -> Vec<Aabb> {
        (0..count).map(|_| r.point(3.0).floor()).map(|lo| Aabb { lo, hi: lo + DVec3::ONE }).collect()
    }

    /// Smallest gap of two parts at one frame; shared depth counts below zero, and more than a block is as good as any.
    fn gap(moves: &Moves, a: usize, b: usize, t: f64) -> f64 {
        let m = back(&moves.world(b, t)) * moves.world(a, t);
        let mut least = f64::INFINITY;
        for own in &moves.solids(a).unwrap().boxes {
            let corners = own.corners().map(|c| m.transform_point3(c));
            for other in &moves.solids(b).unwrap().boxes {
                least = least.min(match stand(&corners, &m, other, 0.0, least.clamp(1e-9, 1.0)) {
                    Stand::Overlap(deep) => -deep,
                    Stand::Apart(gap, _) => gap,
                    Stand::Far => f64::INFINITY,
                });
            }
        }
        least
    }

    #[test]
    fn finds_every_contact_a_dense_search_finds() {
        against_a_dense_search(99, 120);
    }

    #[test]
    #[ignore = "thousands of random machines; run by the soak gate"]
    fn soak_finds_every_contact_a_dense_search_finds() {
        against_a_dense_search(1, 1_500);
    }

    fn against_a_dense_search(seed: u64, rounds: usize) {
        let mut r = Random(seed);
        let (mut hits_seen, mut clear) = (0, 0);
        for round in 0..rounds {
            let joint = |name: &str, parent: Option<&str>, axis: &str, at: DVec3| NodeSpec { axis: axis.into(), travel: true, at: at.to_array(), mesh: Some(name.into()), ..spec(name, parent) };
            let nodes = Nodes::new(vec![
                NodeSpec { mesh: Some("hull".into()), ..spec("hull", None) },
                joint("turn", None, ["x", "y", "z"][round % 3], (r.point(6.0)).round()),
                NodeSpec { slide: Some([0.0, 0.0, 1.0]), scale: [1.0, -1.0, 1.0], ..joint("push", Some("turn"), "", r.point(4.0).round()) },
            ])
            .unwrap();
            let mut track = |size: f64| vec![[0.0, 0.0], [1.0, r.within(-size, size).round()], [2.0, r.within(-size, size)]];
            let tracks = BTreeMap::from([("turn".to_string(), track(60.0)), ("push".to_string(), track(6.0))]);
            let meshes = ["hull", "turn", "push"].map(|n| (n.to_string(), mesh(&some(&mut r, 4)))).into();
            let shown = if round % 4 == 0 { BTreeMap::from([((1, 2), (1.0, 1.5))]) } else { BTreeMap::new() };
            let moves = Moves { tracks: Tracks::new(&nodes, tracks).unwrap(), nodes, meshes, stretches: vec![[0.0, 1.0], [1.0, 2.0]], shown };
            let hits = moves.check(1).unwrap();
            assert_eq!(hits, moves.check(3).unwrap());
            for h in &hits {
                let [a, b] = [&h.part, &h.into].map(|n| moves.nodes.find(n).unwrap());
                assert!(gap(&moves, a, b, h.at) < 2.0 * SLOP, "round {round}: {h:?} is no contact");
            }
            hits_seen += hits.len();
            for (stretch, [t0, t1]) in [[0.0, 1.0], [1.0, 2.0]].into_iter().enumerate() {
                for (a, b) in [(0, 1), (0, 2), (1, 2)] {
                    let hit = hits.iter().find(|h| h.stretch == stretch && [&h.part, &h.into].iter().all(|n| [a, b].iter().any(|&k| moves.nodes.all[k].name == **n)));
                    let (from, to) = (moves.seen(stretch, a).0.max(moves.seen(stretch, b).0).max(t0), moves.seen(stretch, a).1.min(moves.seen(stretch, b).1).min(t1));
                    let seen = |t: f64| back(&moves.world(b, t)) * moves.world(a, t);
                    if largest(&seen(from), &seen(to)) < 1e-9 {
                        continue; // they do not move against each other
                    }
                    let first = (0..=150).map(|k| from + (to - from) * k as f64 / 150.0).find(|&t| gap(&moves, a, b, t) < -2.0 * SLOP - TOUCH);
                    match (first, hit) {
                        (Some(t), None) => panic!("round {round}: missed contact at {t}"),
                        (Some(t), Some(h)) => assert!(h.at <= t + 1e-9, "round {round}: contact at {t}, reported {}", h.at),
                        (None, None) => clear += 1,
                        _ => {}
                    }
                }
            }
        }
        assert!(hits_seen > 50 && clear > 50, "{hits_seen} {clear}");
    }
}
