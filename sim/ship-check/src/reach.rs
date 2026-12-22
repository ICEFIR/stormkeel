//! How far a chain of joints can carry a point, and how far apart two boxes stand.

use glam::{DAffine3, DVec3};

use crate::joints::Drive;
use crate::solids::extent;
use crate::tree::Aabb;

/// One joint of a chain, in the middle of its range.
pub struct Swing {
    pub how: Drive,
    /// Axis or slide as it stands in the fixed frame, and a point the axis runs through.
    pub way: DVec3,
    pub pivot: DVec3,
    /// Half of its range, in radians or in units of its slide.
    pub half: f64,
}

/// Limits for the points of one box over a range of poses.
///
/// Take the joints from the inside out. A joint moves a point that the inner joints may already have moved by
/// `e`, somewhere within a ball. Turning by up to `h` about axis `a` shifts it along a direction `n` by at most
/// `sin h |n . a x (r + e)| + (1 - cos h) |n . (r + e)|`, `r` being its arm across the axis. So a part that turns
/// or slides along a face never moves towards it. The limits are convex in the point, so corners stand for a box.
pub struct Reach<'a> {
    /// Innermost first.
    pub joints: &'a [Swing],
    pub corners: [DVec3; 8],
}

impl Reach<'_> {
    /// How far `corner` can go in any direction, joint by joint: what the ones further in have used up, then all.
    fn loose(joint: &Swing, corner: DVec3, inner: f64) -> f64 {
        inner
            + match joint.how {
                Drive::Slide(_) => joint.way.length() * joint.half,
                Drive::Turn(_) => {
                    let r = corner - joint.pivot;
                    2.0 * (joint.half.min(std::f64::consts::PI) / 2.0).sin() * (r.reject_from_normalized(joint.way).length() + inner)
                }
            }
    }

    /// Furthest any point of the box can stray from its place in the middle pose.
    pub fn stray(&self) -> f64 {
        self.corners.iter().map(|&c| self.joints.iter().fold(0.0, |e, j| Self::loose(j, c, e))).fold(0.0, f64::max)
    }

    /// Adds to `share` how much each joint moves the box.
    pub fn shares(&self, share: &mut [f64]) {
        for &c in &self.corners {
            let mut inner = 0.0;
            for (j, s) in self.joints.iter().zip(share.iter_mut()) {
                let outer = Self::loose(j, c, inner);
                *s = s.max(outer - inner);
                inner = outer;
            }
        }
    }

    /// The stretch along unit direction `n` that the box never leaves.
    pub fn extent(&self, n: DVec3) -> (f64, f64) {
        self.corners.iter().fold((f64::INFINITY, f64::NEG_INFINITY), |(lo, hi), &c| {
            let (mut inner, mut far) = (0.0, 0.0);
            for j in self.joints {
                far += match j.how {
                    Drive::Slide(_) => n.dot(j.way).abs() * j.half,
                    Drive::Turn(_) => {
                        let h = j.half;
                        let (sin, fall) = (if h < std::f64::consts::FRAC_PI_2 { h.sin() } else { 1.0 }, if h < std::f64::consts::PI { 1.0 - h.cos() } else { 2.0 });
                        let r = c - j.pivot;
                        let across = n.cross(j.way).length();
                        sin * (n.dot(j.way.cross(r)).abs() + across * inner) + fall * (n.dot(r.reject_from_normalized(j.way)).abs() + across * inner)
                    }
                };
                inner = Self::loose(j, c, inner);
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
pub enum Stand {
    /// They share volume, by this much along the axis where it is least.
    Overlap(f64),
    /// Distance, and the way from the fixed box to the turned one.
    Apart(f64, DVec3),
    /// Farther than asked.
    Far,
}

/// Exact distance of the box with these corners from `fixed`, if less than `within`. No deeper than `touch` is distance 0.
pub fn stand(corners: &[DVec3; 8], turned: &DAffine3, fixed: &Aabb, touch: f64, within: f64) -> Stand {
    let still = fixed.corners();
    let mut wide = f64::NEG_INFINITY;
    for n in [DVec3::X, DVec3::Y, DVec3::Z].into_iter().chain(slanted(turned)) {
        wide = wide.max(gap(extent(corners, n), extent(&still, n)));
        if wide >= within {
            return Stand::Far;
        }
    }
    if wide <= 0.0 {
        return if wide < -touch { Stand::Overlap(-wide) } else { Stand::Apart(0.0, DVec3::ZERO) };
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
    Stand::Apart(way.length(), way.normalize_or_zero())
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
                out.push(Swing { how: *how, way: m.transform_vector3(match *how { Drive::Turn(a) | Drive::Slide(a) => a }), pivot: m.translation, half: if matches!(how, Drive::Turn(_)) { half.to_radians() } else { *half } });
                m *= how.at(*middle);
            }
            out.reverse();
            out
        }
    }

    #[test]
    fn no_pose_leaves_its_reach() {
        let mut r = Random(11);
        let mut tightest = f64::INFINITY;
        for _ in 0..300 {
            let chain = Chain::random(&mut r);
            let lo = r.point(5.0);
            let own = Aabb { lo, hi: lo + DVec3::ONE }.corners();
            let swings = chain.swings();
            let middle = chain.pose(|_| 0.0);
            let reach = Reach { joints: &swings, corners: own.map(|c| middle.transform_point3(c)) };
            let (n, stray) = (r.point(1.0).normalize(), reach.stray());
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
        }
        assert!(tightest < 0.2, "the limits are never reached: {tightest}");
    }

    #[test]
    fn turning_along_a_face_does_not_move_across_it() {
        let swing = [Swing { how: Drive::Turn(DVec3::Z), way: DVec3::Z, pivot: DVec3::new(3.0, 1.0, 9.0), half: 2.0 }, Swing { how: Drive::Slide(DVec3::X), way: DVec3::X, pivot: DVec3::ZERO, half: 5.0 }];
        let reach = Reach { joints: &swing, corners: Aabb { lo: DVec3::ZERO, hi: DVec3::ONE }.corners() };
        assert_eq!(reach.extent(DVec3::Z), (0.0, 1.0));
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
                Stand::Overlap(_) => {
                    overlaps += 1;
                    assert!(want < 1e-3, "{want}");
                }
                Stand::Apart(d, way) => {
                    apart += 1;
                    assert!((d - want).abs() < 2e-3, "{d} {want}");
                    assert!(d == 0.0 || gap(extent(&corners, way), extent(&fixed.corners(), way)) > d - 1e-9);
                }
                Stand::Far => panic!("nothing is infinitely far"),
            }
        }
        assert!(apart > 100 && overlaps > 20, "{apart} {overlaps}");
    }
}
