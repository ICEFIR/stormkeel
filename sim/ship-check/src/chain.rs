//! The joints between a part and what it is compared with, and how they move around one moment.

use glam::{DAffine3, DVec3};

use crate::joints::{Drive, Nodes, back, turn};
use crate::limits::{DEEPEST, MOST_TURN, NEAREST, ROUND, WIDE};
use crate::reach::{Reach, Swing};

/// A target must stay this many times farther from the pivot of its link than it moves in one step of a proof.
const CALM: f64 = 2.0;

enum Joint {
    Driven { node: usize, how: Drive },
    /// A link that turns towards its target; the chain leads from the link to the target.
    Aimed { node: usize, axis: DVec3, end: f64, target: Box<Chain> },
}

struct Step {
    joint: Joint,
    /// -1 for a joint on the side of the frame: it is undone.
    sign: f64,
    /// From the joint further out to this one.
    place: DAffine3,
}

/// From the frame out to the carrier it shares with the part, then in to the part.
pub struct Chain {
    steps: Vec<Step>,
    end: DAffine3,
}

/// Where a part stands in the middle of a step of a proof, and its joints there, innermost first.
pub struct Stand {
    pub place: DAffine3,
    pub joints: Vec<Swing>,
}

impl Chain {
    /// The joints between `node` and `frame` (or the ship) for which `moves` holds; the others stand at 0.
    pub fn new(nodes: &Nodes, node: usize, frame: Option<usize>, moves: &impl Fn(usize) -> bool) -> Chain {
        let mut chain = Chain { steps: vec![], end: DAffine3::IDENTITY };
        chain.walk(nodes, node, frame, true, moves);
        chain
    }

    fn step(&mut self, joint: Joint, sign: f64) {
        self.steps.push(Step { joint, sign, place: std::mem::replace(&mut self.end, DAffine3::IDENTITY) });
    }

    fn aim(&mut self, nodes: &Nodes, node: usize, sign: f64, moves: &impl Fn(usize) -> bool) {
        if let Some((target, axis, end)) = nodes.all[node].aim {
            let mut to = Chain { steps: vec![], end: DAffine3::IDENTITY };
            to.walk(nodes, target, Some(node), false, moves);
            self.step(Joint::Aimed { node, axis, end, target: Box::new(to) }, sign);
        }
    }

    /// Out from the frame to the carrier it shares with `node`, which holds both as it stands in the end, and in to
    /// `node`. A link turns what rides on it along. The two ends count as `aimed` or as they stand before that: a link
    /// is aimed from there at the pivot of its target, which aiming does not move. `Nodes` has refused endless rounds.
    fn walk(&mut self, nodes: &Nodes, node: usize, frame: Option<usize>, aimed: bool, moves: &impl Fn(usize) -> bool) {
        let inward: Vec<usize> = nodes.carriers(node).collect();
        let shared = frame.and_then(|f| nodes.carriers(f).find(|n| inward.contains(n)));
        let driven = |n: usize| nodes.all[n].drive.filter(|_| moves(n)).map(|how| Joint::Driven { node: n, how });
        for n in frame.iter().flat_map(|&f| nodes.carriers(f)).take_while(|n| Some(*n) != shared) {
            if aimed || Some(n) != frame {
                self.aim(nodes, n, -1.0, moves);
            }
            if let Some(joint) = driven(n) {
                self.step(joint, -1.0);
            }
            self.end *= back(&nodes.all[n].place);
        }
        for &n in inward.iter().take_while(|n| Some(**n) != shared).collect::<Vec<_>>().into_iter().rev() {
            self.end *= nodes.all[n].place;
            if let Some(joint) = driven(n) {
                self.step(joint, 1.0);
            }
            if aimed || n != node {
                self.aim(nodes, n, 1.0, moves);
            }
        }
    }

    /// Whether a link that aims stands anywhere between the part and its frame.
    pub fn aims(&self) -> bool {
        self.steps.iter().any(|s| matches!(s.joint, Joint::Aimed { .. }))
    }

    /// Whether `moves` holds for any joint in the chain, those that move a target included.
    pub fn any(&self, moves: &impl Fn(usize) -> bool) -> bool {
        self.steps.iter().any(|s| match &s.joint {
            Joint::Driven { node, .. } => moves(*node),
            Joint::Aimed { target, .. } => target.any(moves),
        })
    }

    /// Nodes of the driven joints, innermost first, as `Stand` lists them. Only for chains without aimed links.
    pub fn driven(&self) -> impl Iterator<Item = usize> + '_ {
        self.steps.iter().rev().filter_map(|s| if let Joint::Driven { node, .. } = s.joint { Some(node) } else { None })
    }

    /// The part in the middle of a step. `values` gives each joint its middle value and what it adds until the end
    /// of the step, at a constant rate. `None` when an aimed link turns too fast to follow in one step.
    pub fn stand(&self, nodes: &Nodes, values: &impl Fn(usize) -> (f64, f64)) -> Result<Option<Stand>, String> {
        if self.steps.len() > DEEPEST {
            return Err(format!("a part hangs on more than {DEEPEST} joints"));
        }
        let mut m = DAffine3::IDENTITY;
        let mut joints = Vec::with_capacity(self.steps.len());
        for s in &self.steps {
            m *= s.place;
            near(m.translation)?;
            // A mirrored part turns the other way round.
            let hand = m.matrix3.determinant().signum();
            let (swing, turned) = match &s.joint {
                Joint::Driven { node, how } => {
                    let (middle, more) = values(*node);
                    let swing = match *how {
                        Drive::Slide(way) => {
                            near(way * (middle.abs() + more.abs()))?;
                            Swing { turns: false, way: m.transform_vector3(way), pivot: m.translation, rate: s.sign * more, half: more.abs(), bend: 0.0 }
                        }
                        Drive::Turn(axis) => {
                            if middle.abs() + more.abs() > MOST_TURN {
                                return Err(format!("joint {:?} turns by more than {MOST_TURN} degrees", nodes.all[*node].name));
                            }
                            let rate = more.to_radians();
                            Swing { turns: true, way: m.transform_vector3(axis) * hand, pivot: m.translation, rate: s.sign * rate, half: rate.abs(), bend: 0.0 }
                        }
                    };
                    (swing, how.at(s.sign * middle))
                }
                Joint::Aimed { node, axis, end, target } => {
                    let Some(to) = target.stand(nodes, values)? else { return Ok(None) };
                    let reach = Reach::new(&to.joints, [to.place.translation; 8]);
                    let (d, v) = (to.place.translation * *end, reach.speed(0) * *end);
                    let [stray, speed, bend] = reach.limits(0, 0.0);
                    // Across the axis the link must point at (c, s) of its target.
                    let ((s_, c), (vs, vc)) = if *axis == DVec3::X { ((-d.y, d.z), (-v.y, v.z)) } else { ((d.x, d.z), (v.x, v.z)) };
                    let far = s_.hypot(c);
                    let least = far - stray - ROUND;
                    if far < NEAREST || (least < NEAREST && stray < NEAREST / 100.0) {
                        return Err(format!("the target of link {:?} comes nearer than {NEAREST} blocks to the pivot of the link", nodes.all[*node].name));
                    }
                    if least < NEAREST || far < CALM * stray {
                        return Ok(None);
                    }
                    // How far off the direction may be, because either end may be off by `ROUND`.
                    let slack = 2.0 * ROUND / least;
                    let (half, bend) = (speed / least + slack, bend / least + (speed / least).powi(2) + 2.0 * slack);
                    let rate = (vs * c - s_ * vc) / (far * far);
                    let swing = Swing { turns: true, way: m.transform_vector3(*axis) * hand, pivot: m.translation, rate: s.sign * rate, half, bend };
                    (swing, turn(*axis, s.sign * s_.atan2(c)))
                }
            };
            joints.push(swing);
            m *= turned;
        }
        m *= self.end;
        near(m.translation)?;
        joints.reverse();
        Ok(Some(Stand { place: m, joints }))
    }
}

fn near(at: DVec3) -> Result<(), String> {
    if at.length() <= WIDE { Ok(()) } else { Err(format!("a joint carries a part more than {WIDE} blocks away")) }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::input::NodeSpec;
    use crate::joints::tests::spec;
    use crate::random::Random;
    use crate::reach::{bend, speed};

    /// Every node of a random tree, seen from every other one, during steps in which all joints move at once.
    #[test]
    fn parts_stay_within_the_limits_of_their_chain() {
        let mut r = Random(77);
        let (mut steps, mut fullest) = (0, 0.0f64);
        for round in 0..400 {
            let any = |r: &mut Random, name: &str, parent: Option<&str>| NodeSpec { at: r.point(4.0).to_array(), scale: [1.0, if r.unit() < 0.5 { -1.0 } else { 1.0 }, 1.0], ..spec(name, parent) };
            let nodes = Nodes::new(vec![
                NodeSpec { axis: "z".into(), travel: true, ..any(&mut r, "turn", None) },
                NodeSpec { slide: Some(r.point(1.0).to_array()), travel: true, ..any(&mut r, "slide", Some("turn")) },
                NodeSpec { axis: ["x", "y"][round % 2].into(), aim: "slide".into(), aim_axis: [1.0, -1.0][round / 2 % 2], ..any(&mut r, "link", None) },
                NodeSpec { axis: "x".into(), aim: "link".into(), ..any(&mut r, "back link", Some("slide")) },
                any(&mut r, "bolt", Some("link")),
                NodeSpec { axis: "y".into(), travel: true, ..any(&mut r, "nut", Some("bolt")) },
                NodeSpec { axis: ["y", "x"][round % 2].into(), aim: "nut".into(), ..any(&mut r, "far link", None) },
                NodeSpec { axis: "x".into(), aim: "turn".into(), ..any(&mut r, "link on nut", Some("nut")) },
                any(&mut r, "tip", Some("link on nut")),
            ])
            .unwrap();
            let [half, middle] = [[20.0, 3.0, 20.0], [90.0, 3.0, 90.0]].map(|most: [f64; 3]| most.map(|m| r.within(-m, m)));
            let half = half.map(|h| h * [1.0, 0.1][round / 4 % 2]);
            let joint = |n: usize| [0, 1, 5].iter().position(|k| *k == n);
            let values = |n: usize| joint(n).map_or((0.0, 0.0), |k| (middle[k], half[k]));
            for (a, b) in (0..9).flat_map(|a| (0..9).map(move |b| (a, b))) {
                let chain = Chain::new(&nodes, a, Some(b), &|n| joint(n).is_some());
                let Some(stand) = chain.stand(&nodes, &values).unwrap() else { continue };
                steps += 1;
                let (own, n) = (r.point(6.0), r.point(1.0).normalize());
                let at = stand.place.transform_point3(own);
                let (speed, limit) = (speed(&stand.joints, at), bend(&stand.joints, at, n, 0.0));
                let reach = Reach::new(&stand.joints, [at; 8]);
                for k in 0..=20 {
                    let u = k as f64 / 10.0 - 1.0;
                    let now = |n: usize| joint(n).map_or(0.0, |k| middle[k] + u * half[k]);
                    let p = back(&nodes.world(b, &now)).transform_point3(nodes.world(a, &now).transform_point3(own));
                    let off = (p - at - speed * u).dot(n).abs();
                    assert!(off <= limit * u * u / 2.0 + ROUND, "{off} off the path, {} allowed", limit * u * u / 2.0);
                    assert!(p.distance(at) <= reach.stray(0.0) + ROUND);
                    if u.abs() > 0.5 && limit > 1e-2 {
                        fullest = fullest.max(off / (limit * u * u / 2.0));
                    }
                }
            }
        }
        assert!(steps > 20_000 && fullest > 0.5, "{steps} steps, at most {fullest} of the limit used");
    }

    #[test]
    fn what_cannot_be_reckoned_is_refused() {
        let slide = |name: &str, parent, way: f64| NodeSpec { slide: Some([way, 0.0, 0.0]), travel: true, ..spec(name, parent) };
        let nodes = Nodes::new(vec![slide("out", None, 4e3), slide("in", Some("out"), -4e3)]).unwrap();
        let chain = Chain::new(&nodes, 1, None, &|_| true);
        assert!(chain.stand(&nodes, &|_| (1.0, 0.0)).is_ok());
        assert!(chain.stand(&nodes, &|_| (1.1, 0.0)).is_err()); // comes back, but by way of a place too far out
        assert!(chain.stand(&nodes, &|_| (0.6, 0.6)).is_err());
    }

    /// The same place by way of the limits and directly. Out to a far pivot, round and back by the same angle, and back
    /// again leaves nothing but the rounding; all lengths are sums of powers of two, so the direct way is exact.
    #[test]
    fn rounding_stays_far_below_what_the_proofs_allow() {
        let mut r = Random(4096);
        let exact = |v: DVec3| (v * 1024.0).round() / 1024.0;
        let mut worst = 0.0f64;
        for round in 0..200 {
            let (mut specs, mut values) = (vec![], vec![]);
            let mut parent: Option<String> = None;
            for k in 0..DEEPEST / 2 {
                let (far, axis, turn) = (exact(r.point(2300.0)), ["x", "y", "z"][(k + round) % 3], r.within(-0.999 * MOST_TURN, 0.999 * MOST_TURN));
                let names = [format!("out {k}"), format!("back {k}"), format!("home {k}")];
                specs.push(NodeSpec { at: far.to_array(), axis: axis.into(), travel: true, ..spec(&names[0], parent.as_deref()) });
                specs.push(NodeSpec { axis: axis.into(), travel: true, ..spec(&names[1], Some(&names[0])) });
                specs.push(NodeSpec { at: (-far).to_array(), ..spec(&names[2], Some(&names[1])) });
                values.extend([turn, -turn, 0.0]);
                parent = Some(names[2].clone());
            }
            let last = specs.len() - 1;
            let nodes = Nodes::new(specs).unwrap();
            let stand = Chain::new(&nodes, last, None, &|_| true).stand(&nodes, &|n| (values[n], 0.0)).unwrap().unwrap();
            let corner = r.point(1.0).normalize() * WIDE;
            worst = worst.max(stand.place.transform_point3(corner).distance(corner));
        }
        assert!(worst > 0.0 && worst < ROUND / 10.0, "off by {worst}");
    }
}
