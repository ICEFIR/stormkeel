//! How far a chain of joints can carry a point, and how far apart two boxes stand.

use glam::{DAffine3, DVec3};

use crate::limits::ROUND;
use crate::solids::extent;
use crate::tree::Aabb;

/// One joint of a chain in the middle of a step, which runs from -1 to 1.
pub struct Swing {
    pub turns: bool,
    /// Unit axis or slide as it stands in the fixed frame, and a point the axis runs through.
    pub way: DVec3,
    pub pivot: DVec3,
    /// Radians, or units of the slide, by which it moves per unit of the step in the middle.
    pub rate: f64,
    /// The most it moves per unit of the step anywhere, so also the farthest it gets from its middle.
    pub half: f64,
    /// The most its rate can change per unit of the step.
    pub bend: f64,
}

/// How far a corner may have strayed from its middle, its speed and its change of speed, by the joints further in.
type Limits = [f64; 3];

/// Limits for the points of one box over a step.
///
/// Take the joints from the inside out. A joint moves a point that the inner joints may already have moved by
/// `e`, somewhere within a ball. Turning by up to `h` about axis `a` shifts it along a direction `n` by at most
/// `sin h |n . a x (r + e)| + (1 - cos h) |n . (r + e)|`, `r` being its arm across the axis. So a part that turns
/// or slides along a face never moves towards it. Speeds and their changes add up the same way. The limits are
/// convex in the point, so corners stand for a box.
pub struct Reach<'a> {
    /// Innermost first.
    joints: &'a [Swing],
    pub corners: [DVec3; 8],
}

fn chord(j: &Swing) -> f64 {
    2.0 * (j.half.min(std::f64::consts::PI) / 2.0).sin()
}

/// Limits after a joint, from those of the joints further in.
fn outward(j: &Swing, corner: DVec3, [stray, speed, bend]: Limits) -> Limits {
    if !j.turns {
        let far = j.way.length() * j.half;
        return [stray + far, speed + far, bend];
    }
    let arm = (corner - j.pivot).reject_from_normalized(j.way).length() + stray;
    [stray + chord(j) * arm, speed + j.half * arm, bend + (j.half * j.half + j.bend) * arm + 2.0 * j.half * speed]
}

/// Speed of a point in the middle of the step.
pub fn speed(joints: &[Swing], at: DVec3) -> DVec3 {
    joints.iter().map(|j| if j.turns { j.way.cross(at - j.pivot) * j.rate } else { j.way * j.rate }).sum()
}

/// The most the path of `corner` can bend along unit direction `n`, twice its distance from a straight one at the end.
/// `own` is how far the corner itself moves in its part per unit of the step, as if on a slide inside all joints.
pub fn bend(joints: &[Swing], corner: DVec3, n: DVec3, own: f64) -> f64 {
    let (mut inner, mut most) = ([own, own, 0.0], 0.0);
    for j in joints {
        if j.turns {
            let r = corner - j.pivot;
            let across = n.cross(j.way).length();
            let [stray, speed, bend] = inner;
            let off = across * (chord(j) * (r.reject_from_normalized(j.way).length() + stray) + stray);
            most += j.half * j.half * (n.dot(r.reject_from_normalized(j.way)).abs() + off) + j.bend * (n.dot(j.way.cross(r)).abs() + off) + 2.0 * j.half * across * speed + across * chord(j) * bend;
        }
        inner = outward(j, corner, inner);
    }
    most
}

impl<'a> Reach<'a> {
    pub fn new(joints: &'a [Swing], corners: [DVec3; 8]) -> Self {
        Reach { joints, corners }
    }

    pub fn speed(&self, corner: usize) -> DVec3 {
        speed(self.joints, self.corners[corner])
    }

    pub fn limits(&self, corner: usize, own: f64) -> Limits {
        self.joints.iter().fold([own, own, 0.0], |inner, j| outward(j, self.corners[corner], inner))
    }

    /// Furthest any point of the box can stray from its place in the middle, if it moves by up to `own` in the box.
    pub fn stray(&self, own: f64) -> f64 {
        (0..8).map(|c| self.limits(c, own)[0]).fold(0.0, f64::max)
    }

    /// Adds to `share` how much each joint moves the box.
    pub fn shares(&self, share: &mut [f64]) {
        for &c in &self.corners {
            let mut inner = [0.0; 3];
            for (j, s) in self.joints.iter().zip(share.iter_mut()) {
                let outer = outward(j, c, inner);
                *s = s.max(outer[0] - inner[0]);
                inner = outer;
            }
        }
    }

    /// The stretch along unit direction `n` that the box never leaves, whatever each joint does within its limits.
    pub fn extent(&self, n: DVec3) -> (f64, f64) {
        self.corners.iter().fold((f64::INFINITY, f64::NEG_INFINITY), |(lo, hi), &c| {
            let (mut inner, mut far) = ([0.0; 3], ROUND);
            for j in self.joints {
                far += if j.turns {
                    let h = j.half;
                    let (sin, fall) = (if h < std::f64::consts::FRAC_PI_2 { h.sin() } else { 1.0 }, if h < std::f64::consts::PI { 1.0 - h.cos() } else { 2.0 });
                    let r = c - j.pivot;
                    let off = n.cross(j.way).length() * inner[0];
                    sin * (n.dot(j.way.cross(r)).abs() + off) + fall * (n.dot(r.reject_from_normalized(j.way)).abs() + off)
                } else {
                    n.dot(j.way).abs() * j.half
                };
                inner = outward(j, c, inner);
            }
            let at = c.dot(n);
            (lo.min(at - far), hi.max(at + far))
        })
    }

    pub fn bounds(&self) -> Aabb {
        let [x, y, z] = [DVec3::X, DVec3::Y, DVec3::Z].map(|n| self.extent(n));
        Aabb { lo: DVec3::new(x.0, y.0, z.0), hi: DVec3::new(x.1, y.1, z.1) }
    }
}

fn gap(a: (f64, f64), b: (f64, f64)) -> f64 {
    (b.0 - a.1).max(a.0 - b.1)
}

/// The twelve axes beside the fixed ones that can separate a turned box from a square one.
pub fn slanted(turned: &DAffine3) -> impl Iterator<Item = DVec3> {
    let m = turned.matrix3;
    let own = [m.x_axis, m.y_axis, m.z_axis];
    let products = own.into_iter().flat_map(|e| [DVec3::X, DVec3::Y, DVec3::Z].map(|f| e.cross(f))).filter(|c| c.length() > 1e-6).map(DVec3::normalize);
    own.into_iter().chain(products)
}

/// Gap that is left between the box and the fixed one in every pose, seen along its best axis.
pub fn kept(reach: &Reach, turned: &DAffine3, fixed: &Aabb, enough: f64, more: Option<DVec3>) -> f64 {
    let still = fixed.corners();
    let mut best = f64::NEG_INFINITY;
    for n in [DVec3::X, DVec3::Y, DVec3::Z].into_iter().chain(slanted(turned)).chain(more) {
        best = best.max(gap(reach.extent(n), extent(&still, n)));
        if best >= enough {
            break;
        }
    }
    best
}

/// Where a turned box stands to a square one.
pub enum Where {
    /// They share volume, by this much along the axis where it is least.
    Overlap(f64),
    /// Distance, and the way from the fixed box to the turned one.
    Apart(f64, DVec3),
    /// Farther than asked.
    Far,
}

/// Exact distance of the box with these corners from `fixed`, if less than `within`. No deeper than `touch` is distance 0.
pub fn stand(corners: &[DVec3; 8], turned: &DAffine3, fixed: &Aabb, touch: f64, within: f64) -> Where {
    let still = fixed.corners();
    let mut wide = f64::NEG_INFINITY;
    for n in [DVec3::X, DVec3::Y, DVec3::Z].into_iter().chain(slanted(turned)) {
        wide = wide.max(gap(extent(corners, n), extent(&still, n)));
        if wide >= within {
            return Where::Far;
        }
    }
    if wide <= 0.0 {
        return if wide < -touch { Where::Overlap(-wide) } else { Where::Apart(0.0, DVec3::ZERO) };
    }
    // The nearest points of two boxes that are apart are a corner and any point, or lie on two edges.
    let mut way = DVec3::INFINITY;
    let mut closer = |d: DVec3| {
        if d.length_squared() < way.length_squared() {
            way = d;
        }
    };
    let origin = corners[0];
    let sides = [corners[1] - origin, corners[2] - origin, corners[4] - origin];
    for c in corners {
        closer(*c - c.clamp(fixed.lo, fixed.hi));
    }
    for s in &still {
        let inside = sides.iter().fold(origin, |p, &e| p + e * ((*s - origin).dot(e) / e.length_squared()).clamp(0.0, 1.0));
        closer(inside - *s);
    }
    for (p, u) in edges(corners) {
        for (q, v) in edges(&still) {
            closer(between(p, u, q, v));
        }
    }
    Where::Apart(way.length(), way.normalize_or_zero())
}

/// Start and direction of the twelve edges of a box.
fn edges(c: &[DVec3; 8]) -> impl Iterator<Item = (DVec3, DVec3)> + '_ {
    [1usize, 2, 4].into_iter().flat_map(move |k| (0..8).filter(move |i| i & k == 0).map(move |i| (c[i], c[i | k] - c[i])))
}

/// Shortest way from edge q + t v to edge p + s u, when it ends inside both; ends are met by the corners.
fn between(p: DVec3, u: DVec3, q: DVec3, v: DVec3) -> DVec3 {
    let (w, a, b, c) = (p - q, u.dot(u), u.dot(v), v.dot(v));
    let det = a * c - b * b;
    if det <= 1e-12 * a * c {
        return DVec3::INFINITY;
    }
    let (d, e) = (u.dot(w), v.dot(w));
    let (s, t) = ((b * e - c * d) / det, (a * e - b * d) / det);
    if (0.0..=1.0).contains(&s) && (0.0..=1.0).contains(&t) { w + u * s - v * t } else { DVec3::INFINITY }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::joints::{Drive, turn};
    use crate::random::Random;

    /// Two or three nested joints with random ranges, and the pose at fractions -1 to 1 of each half range.
    struct Chain(Vec<(DAffine3, Drive, f64, f64)>);

    impl Chain {
        fn random(r: &mut Random) -> Chain {
            Chain(
                (0..2 + (r.unit() * 2.0) as usize)
                    .map(|_| {
                        let axis = [DVec3::X, DVec3::Y, DVec3::Z][(r.unit() * 3.0) as usize];
                        let place = DAffine3::from_translation(r.point(4.0)) * turn(DVec3::Y, r.within(-1.0, 1.0));
                        if r.unit() < 0.3 { (place, Drive::Slide(axis), r.within(-3.0, 3.0), r.within(0.0, 3.0)) } else { (place, Drive::Turn(axis), r.within(-90.0, 90.0), r.within(0.0, 120.0)) }
                    })
                    .collect(),
            )
        }

        fn pose(&self, at: impl Fn(usize) -> f64) -> DAffine3 {
            self.0.iter().enumerate().fold(DAffine3::IDENTITY, |m, (k, (place, how, middle, half))| m * *place * how.at(middle + half * at(k)))
        }

        fn swings(&self) -> Vec<Swing> {
            let mut m = DAffine3::IDENTITY;
            let mut out = vec![];
            for (place, how, middle, half) in &self.0 {
                m *= *place;
                let turns = matches!(how, Drive::Turn(_));
                let half = if turns { half.to_radians() } else { *half };
                out.push(Swing { turns, way: m.transform_vector3(match *how { Drive::Turn(a) | Drive::Slide(a) => a }), pivot: m.translation, rate: half, half, bend: 0.0 });
                m *= how.at(*middle);
            }
            out.reverse();
            out
        }
    }

    #[test]
    fn no_pose_leaves_its_reach() {
        let mut r = Random(11);
        let (mut tightest, mut fullest) = (f64::INFINITY, 0.0f64);
        for _ in 0..300 {
            let chain = Chain::random(&mut r);
            let lo = r.point(5.0);
            let own = Aabb { lo, hi: lo + DVec3::ONE }.corners();
            let swings = chain.swings();
            let middle = chain.pose(|_| 0.0);
            let reach = Reach::new(&swings, own.map(|c| middle.transform_point3(c)));
            let (n, stray) = (r.point(1.0).normalize(), reach.stray(0.0));
            let (lo, hi) = reach.extent(n);
            for _ in 0..200 {
                let f: Vec<f64> = (0..3).map(|_| r.within(-1.3, 1.3).clamp(-1.0, 1.0)).collect();
                let m = chain.pose(|k| f[k]);
                let inside = DVec3::new(r.unit(), r.unit(), r.unit());
                let p = own[0] + inside;
                let (q, at) = (m.transform_point3(p), middle.transform_point3(p));
                assert!(q.dot(n) > lo - 1e-9 && q.dot(n) < hi + 1e-9);
                assert!(q.distance(at) < stray + 1e-9);
                tightest = tightest.min(hi - q.dot(n));
            }
            // All joints together at a constant rate: a straight path, bent by no more than the limit.
            for k in 0..=40 {
                let u = k as f64 / 20.0 - 1.0;
                let m = chain.pose(|_| u);
                for (corner, at) in own.iter().zip(reach.corners) {
                    let off = (m.transform_point3(*corner) - at - speed(&swings, at) * u).dot(n).abs();
                    let limit = bend(&swings, at, n, 0.0) * u * u / 2.0;
                    assert!(off <= limit + 1e-9, "{off} {limit}");
                    if limit > 1e-3 && u.abs() > 0.05 {
                        fullest = fullest.max(off / limit);
                    }
                }
            }
        }
        assert!(tightest < 0.2, "the limits are never reached: {tightest}");
        assert!(fullest > 0.8, "the limits of bending are never reached: {fullest}");
    }

    #[test]
    fn turning_along_a_face_does_not_move_across_it() {
        let turn = Swing { turns: true, way: DVec3::Z, pivot: DVec3::new(3.0, 1.0, 9.0), rate: 2.0, half: 2.0, bend: 1.0 };
        let slide = Swing { turns: false, way: DVec3::X, pivot: DVec3::ZERO, rate: 5.0, half: 5.0, bend: 0.0 };
        let joints = [turn, slide];
        let reach = Reach::new(&joints, Aabb { lo: DVec3::ZERO, hi: DVec3::ONE }.corners());
        assert_eq!(reach.extent(DVec3::Z), (-ROUND, 1.0 + ROUND));
        assert_eq!(bend(&joints, DVec3::ONE, DVec3::Z, 0.0), 0.0);
    }

    #[test]
    fn distances_match_a_search() {
        let mut r = Random(5);
        let fixed = Aabb { lo: DVec3::ZERO, hi: DVec3::ONE };
        let (mut apart, mut overlaps) = (0, 0);
        for _ in 0..400 {
            let m = DAffine3::from_translation(r.point(2.5) + 0.5) * turn(r.point(1.0).normalize(), r.within(0.0, 3.0));
            let corners = Aabb { lo: DVec3::splat(-0.5), hi: DVec3::splat(0.5) }.corners().map(|c| m.transform_point3(c));
            // Nearest points by going back and forth between the boxes.
            let mut p = m.translation;
            for _ in 0..3000 {
                let q = p.clamp(fixed.lo, fixed.hi);
                p = m.transform_point3(m.inverse().transform_point3(q).clamp(DVec3::splat(-0.5), DVec3::splat(0.5)));
            }
            let want = p.distance(p.clamp(fixed.lo, fixed.hi));
            match stand(&corners, &m, &fixed, 1e-4, f64::INFINITY) {
                Where::Overlap(_) => {
                    overlaps += 1;
                    assert!(want < 1e-3, "{want}");
                }
                Where::Apart(d, way) => {
                    apart += 1;
                    assert!((d - want).abs() < 2e-3, "{d} {want}");
                    assert!(d == 0.0 || gap(extent(&corners, way), extent(&fixed.corners(), way)) > d - 1e-9);
                }
                Where::Far => panic!("nothing is infinitely far"),
            }
        }
        assert!(apart > 100 && overlaps > 20, "{apart} {overlaps}");
    }
}
