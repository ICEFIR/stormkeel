//! The shape of every shield but that of a dwarven ship (`shield_gem.rs`): a plain oval, seen from its middle, with
//! half its length along each axis of its ship or of the world. A ball is one with three equal lengths. Where a way comes in is one small exact calculation, and the picture is drawn
//! from the same three numbers.

use glam::{DVec3, Vec3};

/// No ship is longer than twice this.
pub const MOST_HALF: f32 = 2048.0;
/// What rounds to the surface is outside, so that no shot slips in between two ticks.
const ROUNDED: f64 = 1e-6;
/// A blast so close below the surface is right on it: its place comes in numbers that are no more exact than that.
pub const TOUCHES: f64 = 1e-3;

/// Where a straight way comes in: its share, and the outward direction there. Who starts inside goes out freely. Seen in half
/// lengths an oval is a ball of size 1. Twice as exact as the input, as a long way squared would swallow the oval.
pub fn entry(half: Vec3, from: DVec3, to: DVec3) -> Option<(f64, Vec3)> {
    let half = half.as_dvec3();
    let (start, way) = (from / half, (to - from) / half);
    let (length, inward) = (way.length_squared(), -start.dot(way));
    if inward <= 0.0 || start.length() < 1.0 - ROUNDED {
        return None;
    }
    let miss = start.cross(way).length_squared() / length;
    let share = if miss < 1.0 { (inward / length - ((1.0 - miss) / length).sqrt()).max(0.0) } else { return None };
    (share <= 1.0).then(|| (share, ((start + way * share) / half).normalize_or(DVec3::Y).as_vec3()))
}

/// How far a place outside is from it, and the nearest place on it; nothing for a place inside. What touches it is outside.
pub fn away(half: Vec3, from: DVec3) -> Option<(f64, Vec3)> {
    let half = half.as_dvec3();
    let squares = half * half;
    let size = (from / half).length();
    if size <= 1.0 {
        let steep = (from / squares).length() / size; // so much it falls in a block straight down
        return (1.0 - size < TOUCHES * steep).then(|| (0.0, from.as_vec3()));
    }
    // The nearest place is h²·p/(h² + t) for the one t that puts it on the surface. Along no axis alone may it be farther out than
    // that, which is where the search begins; from below, Newton's steps never go past it. For a ball it takes a few, for an oval hardly more.
    let mut t = (half * from.abs() - squares).max_element().max(0.0);
    for _ in 0..50 {
        let place = from * half / (squares + t);
        let out = place.length_squared() - 1.0;
        if out <= 1e-13 {
            break;
        }
        t += 0.5 * out / (place * place / (squares + t)).element_sum();
    }
    let nearest = squares * from / (squares + t);
    Some((from.distance(nearest), nearest.as_vec3()))
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Three great ships, a small skiff, and a ball on the ground.
    const OVALS: [Vec3; 5] = [Vec3::new(186.8, 50.5, 99.5), Vec3::new(147.4, 71.3, 79.2), Vec3::new(118.5, 37.4, 46.0), Vec3::new(9.0, 5.0, 4.0), Vec3::splat(7.5)];

    fn holds(half: Vec3, p: DVec3) -> bool {
        (p / half.as_dvec3()).length_squared() < 1.0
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
    fn slowly(half: Vec3, from: DVec3, to: DVec3) -> Option<f64> {
        let holds_at = |t: f64| holds(half, from.lerp(to, t));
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
        for (n, &half) in OVALS.iter().enumerate() {
            let size = half.as_dvec3();
            let (mut hits, mut misses) = (0, 0);
            for _ in 0..4000 {
                let mut place = |far: f64| DVec3::new(r() - 0.5, r() - 0.5, r() - 0.5) * 2.0 * far * size;
                let (from, to) = (place(2.5), place(1.3));
                let (found, slow) = (entry(half, from, to), slowly(half, from, to));
                match (found, slow) {
                    (Some((share, outward)), Some(slow)) => {
                        hits += 1;
                        assert!((share - slow).abs() < 1e-9, "oval {n}: {share} instead of {slow}");
                        assert!((outward.length() - 1.0).abs() < 1e-5 && outward.as_dvec3().dot(to - from) < 0.0, "oval {n}: it comes in from outside");
                        let step = from.lerp(to, share) + outward.as_dvec3() * 0.01;
                        assert!(!holds(half, step), "oval {n}: outward leads out");
                    }
                    (None, None) => misses += 1,
                    // A way that only grazes it lies inside for less than one of the slow steps.
                    (Some((share, _)), None) => {
                        let deepest = (0..=200_000).any(|i| holds(half, from.lerp(to, share + f64::from(i) * 1e-8)));
                        assert!(deepest || holds(half, from.lerp(to, share + 1e-10)), "oval {n}: nothing is there at {share}");
                    }
                    (None, Some(slow)) => panic!("oval {n}: missed a hit at {slow}, {from} to {to}"),
                }
            }
            assert!(hits > 800 && misses > 300, "oval {n}: {hits} hits and {misses} misses prove little");
        }
    }

    #[test]
    fn who_is_inside_goes_out_and_who_stands_on_it_comes_in() {
        for half in OVALS {
            let (_, side) = away(half, DVec3::Z * 1e3).unwrap();
            let side = side.as_dvec3();
            assert_eq!(entry(half, DVec3::ZERO, side * 9.0), None);
            assert_eq!(entry(half, side * 0.99, DVec3::ZERO), None);
            assert_eq!(entry(half, side, side * 2.0), None);
            assert_eq!(entry(half, side, DVec3::ZERO).map(|(share, _)| share < 1e-6), Some(true));
            assert_eq!(entry(half, side * 2.0, side * 2.0), None, "it stands still");
        }
    }

    #[test]
    fn the_nearest_place_is_on_it_and_no_other_is_nearer() {
        let mut r = numbers();
        for (n, &half) in OVALS.iter().enumerate() {
            let size = half.as_dvec3();
            for _ in 0..300 {
                let from = DVec3::new(r() - 0.5, r() - 0.5, r() - 0.5) * 5.0 * size;
                let Some((gap, place)) = away(half, from) else {
                    assert!(holds(half, from * (1.0 - 1e-9)), "oval {n}: {from} is outside");
                    continue;
                };
                assert!(!holds(half, from) && (from.distance(place.as_dvec3()) - gap).abs() < 1e-3);
                for _ in 0..50 {
                    let way = DVec3::new(r() - 0.5, r() - 0.5, r() - 0.5);
                    let (share, _) = entry(half, way.normalize() * 1e4, DVec3::ZERO).unwrap();
                    let other = way.normalize() * 1e4 * (1.0 - share);
                    assert!(from.distance(other) > gap - 1e-3, "oval {n}: {other} is nearer to {from} than {place}");
                }
                assert!(((place / half).length() - 1.0).abs() < 1e-4, "oval {n}: {place} lies on it");
            }
        }
    }
}
