//! The shape of a shield, seen from its middle: a plain oval, or a stone cut from a box. Where a way comes in is one small
//! exact calculation for each, and the picture is drawn from the same few numbers.

use glam::{DVec3, Vec3};
use serde::{Deserialize, Serialize};

use crate::state_hash::{hashed, must, PLACE};

/// No ship is longer than twice this.
pub const MOST_HALF: f32 = 2048.0;
pub const MOST_CUTS: usize = 16;
/// What rounds to the surface is outside, so that no shot slips in between two ticks.
const ROUNDED: f64 = 1e-6;

/// A flat face that takes a corner or an edge off the box.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
pub struct Cut {
    pub outward: Vec3,
    pub distance: f32,
}

hashed!(Cut { outward in PLACE, distance in 0.0..=1e6 });

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ShieldBody {
    /// Half its length along each axis of its ship or of the world.
    pub half: Vec3,
    /// Flat faces instead of a round body.
    pub stone: bool,
    pub cuts: Vec<Cut>,
}

hashed!(ShieldBody { half in 0.0..=1e6, stone, cuts } if Self::fits);

impl ShieldBody {
    pub fn ball(radius: f32) -> Self {
        Self { half: Vec3::splat(radius), stone: false, cuts: vec![] }
    }

    fn fits(&self) -> Result<(), String> {
        must(self.cuts.len() <= MOST_CUTS, || format!("{} cuts are more than the {MOST_CUTS} allowed", self.cuts.len()))
    }

    /// Outward direction and distance of every flat face.
    fn faces(&self) -> impl Iterator<Item = (DVec3, f64)> + '_ {
        let half = self.half.as_dvec3();
        let sides = [(DVec3::X, half.x), (DVec3::NEG_X, half.x), (DVec3::Y, half.y), (DVec3::NEG_Y, half.y), (DVec3::Z, half.z), (DVec3::NEG_Z, half.z)];
        sides.into_iter().chain(self.cuts.iter().map(|c| (c.outward.as_dvec3(), f64::from(c.distance))))
    }

    /// Where a straight way comes in: its share, and the outward direction there. Who starts inside goes out freely.
    /// Twice as exact as the input, as a long way squared would swallow the body.
    pub fn entry(&self, from: DVec3, to: DVec3) -> Option<(f64, Vec3)> {
        if self.stone { self.into_stone(from, to) } else { self.into_oval(from, to) }
    }

    /// Seen in half lengths an oval is a ball of size 1.
    fn into_oval(&self, from: DVec3, to: DVec3) -> Option<(f64, Vec3)> {
        let half = self.half.as_dvec3();
        let (start, way) = (from / half, (to - from) / half);
        let (length, inward) = (way.length_squared(), -start.dot(way));
        if inward <= 0.0 || start.length() < 1.0 - ROUNDED {
            return None;
        }
        let miss = start.cross(way).length_squared() / length;
        let share = if miss < 1.0 { (inward / length - ((1.0 - miss) / length).sqrt()).max(0.0) } else { return None };
        (share <= 1.0).then(|| (share, ((start + way * share) / half).normalize_or(DVec3::Y).as_vec3()))
    }

    /// The last face it comes in through, if it has not gone out through another by then.
    fn into_stone(&self, from: DVec3, to: DVec3) -> Option<(f64, Vec3)> {
        let (mut enters, mut leaves) = (None, 1.0);
        for (outward, distance) in self.faces() {
            let (start, end) = (outward.dot(from) - distance, outward.dot(to) - distance);
            if start >= -ROUNDED * distance {
                if end >= start {
                    return None;
                }
                let share = start.max(0.0) / (start - end);
                if enters.is_none_or(|(best, _)| share > best) {
                    enters = Some((share, outward.as_vec3()));
                }
            } else if end > 0.0 {
                leaves = f64::min(leaves, start / (start - end));
            }
        }
        enters.filter(|(share, _)| *share <= leaves)
    }

    /// How far a place outside is from it, and the nearest place on it; nothing for a place inside.
    pub fn away(&self, from: DVec3) -> Option<(f64, Vec3)> {
        if self.stone {
            // Beside an edge the edge is a little farther than the face; the force of a blast there is that of the face.
            let (gap, outward) = self.faces().map(|(outward, distance)| (outward.dot(from) - distance, outward)).max_by(|a, b| a.0.total_cmp(&b.0))?;
            return (gap > 0.0).then(|| (gap, (from - outward * gap).as_vec3()));
        }
        let squares = (self.half * self.half).as_dvec3();
        let seen = |t: f64| from * self.half.as_dvec3() / (squares + t);
        if seen(0.0).length_squared() <= 1.0 {
            return None;
        }
        // The nearest place is h²·p/(h² + t) for the one t that puts it on the surface; it lies between these two.
        let (mut low, mut high) = (0.0, (from * self.half.as_dvec3()).length());
        for _ in 0..60 {
            let t = 0.5 * (low + high);
            *(if seen(t).length_squared() > 1.0 { &mut low } else { &mut high }) = t;
        }
        let nearest = squares * from / (squares + high);
        Some((from.distance(nearest), nearest.as_vec3()))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The Fae Queen, the Cinder Monarch, a small skiff, a ball on the ground, and the Mountainmover with her cuts.
    fn bodies() -> Vec<ShieldBody> {
        let oval = |x, y, z| ShieldBody { half: Vec3::new(x, y, z), stone: false, cuts: vec![] };
        let cut = |x: f32, y: f32, z: f32, distance| Cut { outward: Vec3::new(x, y, z).normalize(), distance };
        let mut stone = ShieldBody { stone: true, ..oval(86.0, 26.5, 39.0) };
        stone.cuts = vec![cut(1.0, -3.0, 0.0, 41.1), cut(-1.0, 3.0, 0.0, 39.0), cut(-1.0, -3.0, 0.0, 42.1), cut(5.0, 3.0, 0.0, 76.0),
            cut(0.0, 3.0, 5.0, 36.2), cut(0.0, 3.0, -5.0, 36.2), cut(0.0, -1.0, 3.0, 38.5), cut(0.0, -1.0, -3.0, 38.5)];
        vec![oval(186.8, 50.5, 99.5), oval(147.4, 71.3, 73.4), oval(9.0, 5.0, 4.0), ShieldBody::ball(7.5), stone]
    }

    fn holds(body: &ShieldBody, p: DVec3) -> bool {
        if body.stone { body.faces().all(|(outward, distance)| outward.dot(p) < distance) } else { (p / body.half.as_dvec3()).length_squared() < 1.0 }
    }

    /// Numbers from 0 to 1 that are the same every time.
    fn numbers() -> impl FnMut() -> f64 {
        let mut x = 88172645463325252u64;
        move || {
            x ^= x << 13;
            x ^= x >> 7;
            x ^= x << 17;
            (x >> 11) as f64 / (1u64 << 53) as f64
        }
    }

    /// Slow and simple: it goes along the way in small steps and then halves the step that comes in.
    fn slowly(body: &ShieldBody, from: DVec3, to: DVec3) -> Option<f64> {
        let holds_at = |t: f64| holds(body, from.lerp(to, t));
        const STEPS: u32 = 2000;
        let at = |i: u32| f64::from(i) / f64::from(STEPS);
        let first = (0..=STEPS).find(|&i| holds_at(at(i)))?;
        if first == 0 {
            return None;
        }
        let (mut out, mut inside) = (at(first - 1), at(first));
        for _ in 0..50 {
            let t = 0.5 * (out + inside);
            *(if holds_at(t) { &mut inside } else { &mut out }) = t;
        }
        Some(inside)
    }

    #[test]
    fn every_way_comes_in_where_a_slow_search_finds_it() {
        let mut r = numbers();
        for (n, body) in bodies().iter().enumerate() {
            let half = body.half.as_dvec3();
            let (mut hits, mut misses) = (0, 0);
            for _ in 0..4000 {
                let mut place = |size: f64| DVec3::new(r() - 0.5, r() - 0.5, r() - 0.5) * 2.0 * size * half;
                let (from, to) = (place(2.5), place(1.3));
                let (found, slow) = (body.entry(from, to), slowly(body, from, to));
                match (found, slow) {
                    (Some((share, outward)), Some(slow)) => {
                        hits += 1;
                        assert!((share - slow).abs() < 1e-9, "body {n}: {share} instead of {slow}");
                        assert!((outward.length() - 1.0).abs() < 1e-5 && outward.as_dvec3().dot(to - from) < 0.0, "body {n}: it comes in from outside");
                        let step = from.lerp(to, share) + outward.as_dvec3() * 0.01;
                        assert!(!holds(body, step), "body {n}: outward leads out");
                    }
                    (None, None) => misses += 1,
                    // A way that only grazes it lies inside for less than one of the slow steps.
                    (Some((share, _)), None) => {
                        let deepest = (0..=200_000).any(|i| holds(body, from.lerp(to, share + f64::from(i) * 1e-8)));
                        assert!(deepest || holds(body, from.lerp(to, share + 1e-10)), "body {n}: nothing is there at {share}");
                    }
                    (None, Some(slow)) => panic!("body {n}: missed a hit at {slow}, {from} to {to}"),
                }
            }
            assert!(hits > 800 && misses > 300, "body {n}: {hits} hits and {misses} misses prove little");
        }
    }

    #[test]
    fn who_is_inside_goes_out_and_who_stands_on_it_comes_in() {
        for body in bodies() {
            let (_, side) = body.away(DVec3::Z * 1e3).unwrap();
            let side = side.as_dvec3();
            assert_eq!(body.entry(DVec3::ZERO, side * 9.0), None);
            assert_eq!(body.entry(side * 0.99, DVec3::ZERO), None);
            assert_eq!(body.entry(side, side * 2.0), None);
            assert_eq!(body.entry(side, DVec3::ZERO).map(|(share, _)| share < 1e-6), Some(true));
            assert_eq!(body.entry(side * 2.0, side * 2.0), None, "it stands still");
        }
    }

    #[test]
    fn the_nearest_place_is_on_it_and_no_other_is_nearer() {
        let mut r = numbers();
        for (n, body) in bodies().iter().enumerate() {
            let half = body.half.as_dvec3();
            for _ in 0..300 {
                let from = DVec3::new(r() - 0.5, r() - 0.5, r() - 0.5) * 5.0 * half;
                let Some((gap, place)) = body.away(from) else {
                    assert!(holds(body, from * (1.0 - 1e-9)), "body {n}: {from} is outside");
                    continue;
                };
                assert!(!holds(body, from) && (from.distance(place.as_dvec3()) - gap).abs() < 1e-3);
                for _ in 0..50 {
                    let way = DVec3::new(r() - 0.5, r() - 0.5, r() - 0.5);
                    let (share, _) = body.entry(way.normalize() * 1e4, DVec3::ZERO).unwrap();
                    let other = way.normalize() * 1e4 * (1.0 - share);
                    assert!(from.distance(other) > gap - 1e-3, "body {n}: {other} is nearer to {from} than {place}");
                }
                assert!(body.stone || (((place / body.half).length() - 1.0).abs() < 1e-4), "body {n}: {place} lies on it");
            }
        }
    }
}
