//! The node tree of a ship, as `scripts/ship_parts/motion.py` defines it: joints that turn or push, and links that aim.

use std::collections::{BTreeMap, HashMap};

use glam::{DAffine3, DMat3, DVec3};

use crate::input::NodeSpec;
use crate::limits::{LATEST, NESTED, WIDE};

#[derive(Clone, Copy, PartialEq)]
pub enum Drive {
    /// Degrees about one of the node's own axes.
    Turn(DVec3),
    /// Blocks along this direction, times its length.
    Slide(DVec3),
}

pub struct Node {
    pub name: String,
    pub parent: Option<usize>,
    pub mesh: Option<String>,
    /// Where it sits in its parent.
    pub place: DAffine3,
    pub drive: Option<Drive>,
    pub effect: bool,
    /// The node a link points at, the axis it turns about and the end it points with.
    pub aim: Option<(usize, DVec3, f64)>,
}

pub struct Nodes {
    pub all: Vec<Node>,
    names: HashMap<String, usize>,
    aims: Vec<usize>,
}

fn axis(letter: &str) -> Option<DVec3> {
    match letter {
        "x" => Some(DVec3::X),
        "y" => Some(DVec3::Y),
        "z" => Some(DVec3::Z),
        _ => None,
    }
}

pub fn turn(axis: DVec3, radians: f64) -> DAffine3 {
    DAffine3::from_mat3(DMat3::from_axis_angle(axis, radians))
}

impl Drive {
    pub fn at(self, value: f64) -> DAffine3 {
        match self {
            Drive::Turn(axis) => turn(axis, value.to_radians()),
            Drive::Slide(way) => DAffine3::from_translation(way * value),
        }
    }
}

/// Inverse of a placement that turns, mirrors and moves but never stretches.
pub fn back(m: &DAffine3) -> DAffine3 {
    let r = m.matrix3.transpose();
    DAffine3 { matrix3: r, translation: -(r * m.translation) }
}

impl Nodes {
    pub fn new(specs: Vec<NodeSpec>) -> Result<Nodes, String> {
        let mut names = HashMap::new();
        for (i, s) in specs.iter().enumerate() {
            if names.insert(s.name.clone(), i).is_some() {
                return Err(format!("two nodes are called {:?}", s.name));
            }
        }
        let mut all = Vec::with_capacity(specs.len());
        for (i, s) in specs.into_iter().enumerate() {
            let fail = |what: &str| Err(format!("node {:?}: {what}", s.name));
            let parent = match &s.parent {
                None => None,
                Some(p) => match names.get(p) {
                    Some(&k) if k < i => Some(k),
                    _ => return fail("its parent must stand before it in the list"),
                },
            };
            if s.scale.iter().any(|k| k.abs() != 1.0) {
                return fail("only mirrored, never stretched");
            }
            if s.at.iter().chain(s.slide.iter().flatten()).any(|v| v.abs() > WIDE) {
                return fail(&format!("farther than {WIDE} blocks from the origin"));
            }
            let drive = match (s.travel, s.slide, axis(&s.axis)) {
                (false, ..) => None,
                (true, Some(way), _) => Some(Drive::Slide(way.into())),
                (true, None, Some(axis)) => Some(Drive::Turn(axis)),
                (true, None, None) => return fail("a joint needs an axis x, y or z, or a slide"),
            };
            if !s.aim.is_empty() && s.aim_axis.abs() != 1.0 {
                return fail(&format!("aim_axis must be 1 or -1, not {}", s.aim_axis));
            }
            let aim = match (s.aim.as_str(), names.get(&s.aim), s.axis.as_str()) {
                ("", ..) => None,
                (_, None, _) => return fail("aims at a node that does not exist"),
                (_, Some(&k), "" | "x") => Some((k, DVec3::X, s.aim_axis)),
                (_, Some(&k), "y") => Some((k, DVec3::Y, s.aim_axis)),
                _ => return fail("a link aims about x or y"),
            };
            let place = DAffine3 { matrix3: DMat3::from_diagonal(s.scale.into()), translation: s.at.into() };
            all.push(Node { name: s.name, parent, mesh: s.mesh, place, drive, effect: s.effect, aim });
        }
        let mut nodes = Nodes { all, names, aims: vec![] };
        nodes.aims = nodes.count_aims()?;
        Ok(nodes)
    }

    /// For every node how many aims, each waiting for the next, decide where it stands in the end; 0 when nothing that
    /// carries it aims. Where a node stands hangs on its parent and, if it aims, on the parent of its target; this
    /// follows both. Refuses links whose aim depends on itself, and more than `NESTED` levels.
    fn count_aims(&self) -> Result<Vec<usize>, String> {
        let mut aims: Vec<Option<usize>> = vec![None; self.all.len()];
        let mut open: Vec<(usize, usize)> = vec![];
        for start in 0..self.all.len() {
            open.push((start, 0));
            while let Some((n, looked)) = open.last_mut() {
                let (n, node) = (*n, &self.all[*n]);
                let next = [node.parent, node.aim.and_then(|(target, ..)| self.all[target].parent)];
                let step = next.get(*looked).copied();
                *looked += 1;
                match step {
                    None => {
                        let most = next.iter().flatten().filter_map(|&k| aims[k]).max().unwrap_or(0) + usize::from(node.aim.is_some());
                        if most > NESTED {
                            return Err(format!("link {:?}: more than {NESTED} links in a row wait for one another's aim", node.name));
                        }
                        aims[n] = Some(most);
                        open.pop();
                    }
                    Some(Some(k)) if aims[k].is_none() => {
                        if let Some(from) = open.iter().position(|o| o.0 == k) {
                            let links: Vec<&str> = open[from..].iter().map(|o| &self.all[o.0]).filter(|n| n.aim.is_some()).map(|n| n.name.as_str()).collect();
                            return Err(format!("links cannot aim at what rides on them: {} -> {}", links.join(" -> "), links[0]));
                        }
                        open.push((k, 0));
                    }
                    Some(_) => {}
                }
            }
        }
        Ok(aims.into_iter().flatten().collect())
    }

    pub fn find(&self, name: &str) -> Result<usize, String> {
        self.names.get(name).copied().ok_or_else(|| format!("there is no node {name:?}"))
    }

    /// Whether a node aims or rides on a link that does.
    pub fn follows_an_aim(&self, node: usize) -> bool {
        self.aims[node] > 0
    }

    /// The node and everything that carries it, inside out.
    pub fn carriers(&self, node: usize) -> impl Iterator<Item = usize> + '_ {
        std::iter::successors(Some(node), |&n| self.all[n].parent)
    }
}

/// Values of every driven joint over time, straight between their corners.
pub struct Tracks(Vec<Option<Vec<[f64; 2]>>>);

impl Tracks {
    pub fn new(nodes: &Nodes, tracks: BTreeMap<String, Vec<[f64; 2]>>) -> Result<Tracks, String> {
        let mut out: Vec<Option<Vec<[f64; 2]>>> = nodes.all.iter().map(|_| None).collect();
        for (name, track) in tracks {
            let n = nodes.find(&name)?;
            if nodes.all[n].drive.is_none() {
                return Err(format!("track of {name:?}: this node is not a joint"));
            }
            if track.is_empty() || track.windows(2).any(|w| w[0][0] >= w[1][0]) {
                return Err(format!("track of {name:?}: needs at least one corner, and its frames must rise, without jumps"));
            }
            if track.iter().flatten().any(|v| !(-LATEST..=LATEST).contains(v)) {
                return Err(format!("track of {name:?}: frames and values must stay within a million; blocks and degrees even less"));
            }
            out[n] = Some(track);
        }
        Ok(Tracks(out))
    }

    /// Whether a joint has different values at any two frames from `from` to `to`.
    pub fn moves(&self, node: usize, from: f64, to: f64) -> bool {
        let start = self.value(node, from);
        start != self.value(node, to) || self.0[node].iter().flatten().any(|c| from < c[0] && c[0] < to && c[1] != start)
    }

    /// Every frame at which a joint may change its rate.
    pub fn corners(&self) -> Vec<f64> {
        let mut all: Vec<f64> = self.0.iter().flatten().flatten().map(|c| c[0]).collect();
        all.sort_by(f64::total_cmp);
        all.dedup();
        all
    }

    pub fn value(&self, node: usize, frame: f64) -> f64 {
        let Some(track) = &self.0[node] else { return 0.0 };
        let next = track.partition_point(|c| c[0] <= frame);
        if next == 0 {
            return track[0][1];
        }
        let [x, y] = track[next - 1];
        match track.get(next) {
            Some([x2, y2]) => y + (y2 - y) / (x2 - x) * (frame - x),
            None => y,
        }
    }
}

#[cfg(test)]
pub mod tests {
    use super::*;

    /// Places by plain multiplication, to hold the chains of the checks against.
    impl Nodes {
        /// Where a node stands before it is aimed itself.
        fn placed(&self, node: usize, value: &impl Fn(usize) -> f64) -> DAffine3 {
            let n = &self.all[node];
            n.parent.map_or(DAffine3::IDENTITY, |p| self.world(p, value)) * n.place * n.drive.map_or(DAffine3::IDENTITY, |d| d.at(value(node)))
        }

        pub fn world(&self, node: usize, value: &impl Fn(usize) -> f64) -> DAffine3 {
            let m = self.placed(node, value);
            let Some((target, axis, end)) = self.all[node].aim else { return m };
            let d = back(&m).transform_point3(self.placed(target, value).translation) * end;
            m * turn(axis, if axis == DVec3::X { -d.y } else { d.x }.atan2(d.z))
        }
    }

    pub fn spec(name: &str, parent: Option<&str>) -> NodeSpec {
        NodeSpec { name: name.into(), parent: parent.map(Into::into), mesh: None, at: [0.0; 3], scale: [1.0; 3], axis: String::new(), travel: false, slide: None, effect: false, aim: String::new(), aim_axis: 1.0 }
    }

    #[test]
    fn a_mirrored_joint_turns_the_other_way() {
        let nodes = Nodes::new(vec![NodeSpec { scale: [1.0, -1.0, 1.0], at: [5.0, 0.0, 0.0], ..spec("side", None) }, NodeSpec { axis: "z".into(), travel: true, ..spec("arm", Some("side")) }]).unwrap();
        let tip = nodes.world(1, &|_| 90.0).transform_point3(DVec3::X);
        assert!((tip - DVec3::new(5.0, -1.0, 0.0)).length() < 1e-12);
        let m = nodes.world(1, &|_| 33.0);
        assert!((back(&m).transform_point3(m.transform_point3(DVec3::new(1.0, 2.0, 3.0))) - DVec3::new(1.0, 2.0, 3.0)).length() < 1e-12);
    }

    #[test]
    fn a_link_points_at_its_target() {
        let link = NodeSpec { aim: "hook".into(), at: [1.0, 1.0, 1.0], ..spec("link", None) };
        let nodes = Nodes::new(vec![link, NodeSpec { at: [1.0, 5.0, -2.0], ..spec("hook", None) }]).unwrap();
        let tip = nodes.world(0, &|_| 0.0).transform_point3(DVec3::Z * 5.0);
        assert!((tip - DVec3::new(1.0, 5.0, -2.0)).length() < 1e-12);
    }

    #[test]
    fn a_link_that_waits_for_its_own_aim_is_refused() {
        let aimed = |name: &str, parent, at: &str| NodeSpec { aim: at.into(), ..spec(name, parent) };
        let refused = |specs| Nodes::new(specs).err().unwrap_or_default();
        assert!(refused(vec![aimed("link", None, "tip"), spec("tip", Some("link"))]).ends_with("link -> link"));
        let two = |at: &str| vec![aimed("one", None, at), spec("on one", Some("one")), aimed("other", None, "on one"), spec("on other", Some("other"))];
        assert!(refused(two("on other")).ends_with("one -> other -> one"));
        let long = vec![aimed("link", None, "tip"), spec("mid", Some("link")), spec("tip", Some("mid"))];
        assert!(refused(long).ends_with(": link -> link")); // only the links are named
        assert!(Nodes::new(two("other")).is_ok()); // the pivot of the other does not wait for its aim
    }

    /// Every level multiplies the steps of a chain; at 25 they would fill the memory.
    #[test]
    fn too_many_aims_in_a_row_are_refused() {
        let row = |count: usize| {
            let links = (0..count).map(|k| NodeSpec { at: [0.0, 0.0, 1.0], aim: "goal".into(), parent: k.checked_sub(1).map(|p| format!("link {p}")), ..spec(&format!("link {k}"), None) });
            Nodes::new([NodeSpec { at: [0.0, 0.0, 100.0], ..spec("goal", None) }].into_iter().chain(links).collect())
        };
        assert!(row(NESTED).is_ok());
        for count in [NESTED + 1, 25, 60] {
            assert!(row(count).err().unwrap().contains("link \"link 4\": more than 4 links in a row"));
        }
    }

    #[test]
    fn tracks_run_straight_and_hold_their_ends() {
        let nodes = Nodes::new(vec![NodeSpec { slide: Some([1.0, 0.0, 0.0]), travel: true, ..spec("a", None) }]).unwrap();
        let tracks = Tracks::new(&nodes, BTreeMap::from([("a".into(), vec![[1.0, 10.0], [3.0, 0.0], [4.0, 1.0]])])).unwrap();
        assert_eq!([0.0, 1.0, 2.0, 3.0, 3.5, 9.0].map(|t| tracks.value(0, t)), [10.0, 10.0, 5.0, 0.0, 0.5, 1.0]);
        assert!(Tracks::new(&nodes, BTreeMap::from([("a".into(), vec![[1.0, 0.0], [1.0, 1.0]])])).is_err());
        assert!(Tracks::new(&nodes, BTreeMap::from([("b".into(), vec![[1.0, 0.0]])])).is_err());
    }
}
