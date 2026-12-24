//! The shield of a dwarven ship: one closed body with 32 flat faces, like a cut gem. What one sees are sheets of light with narrow gaps
//! that lie on the faces (`ShieldSheets.java`), but nothing gets through a gap.
//!
//! 20 of the faces have six corners and 12 have five, as no closed body has six everywhere. There is one body for every ship. It is only
//! made as long, high and wide as she needs. Java finds its size (`ShieldFit.java`) and has the same rule; a test on both sides holds
//! them together.

use glam::{DVec3, Vec3};

use crate::shield_oval::TOUCHES;

/// Every shield has so many.
pub const FACE_COUNT: usize = 32;
/// No body is longer than so many times its width or height, or its faces would become splinters: it is roomier instead. Nor is any
/// half length less than this.
const LONGEST: f64 = 4.0;
const LEAST_HALF: f64 = 4.0;
/// What rounds to a face is outside, so that no shot slips in between two ticks.
const ROUNDED: f64 = 1e-6;
/// Whoever is out again after less than so many blocks only brushed an edge, as one who starts right on it and goes out.
const BRUSHES: f64 = 0.01;
/// The faces in one eighth of a body whose half lengths are 1; the others are their mirror images. Each is where these three, times
/// the places along its length, height and width, add up to 1. They touch a rounded box at six places round its middle, six on
/// either side that are shifted by half a step, and six more farther out. The last one is bow and stern.
const FACES: [[f64; 3]; 7] = [
    [0.0, 0.0, 1.0], [0.0, 0.8733, 0.3831], [0.2530, 0.3594, 0.8192], [0.2530, 0.9380, 0.0], [0.5607, 0.0, 0.7497], [0.5607, 0.6547, 0.2872], [1.0526, 0.0, 0.0],
];

/// All faces of the body for these half lengths. On each one a place times this adds up to 1; inside it is less.
fn faces(half: Vec3) -> [DVec3; FACE_COUNT] {
    // They may be too slim or too small.
    let half = half.as_dvec3().max(DVec3::splat((f64::from(half.max_element()) / LONGEST).max(LEAST_HALF)));
    let (along, high, wide) = match half {
        DVec3 { x, y, z } if y > x && y > z => (DVec3::Y, DVec3::X, DVec3::Z),
        DVec3 { x, z, .. } if z > x => (DVec3::Z, DVec3::Y, DVec3::X),
        _ => (DVec3::X, DVec3::Y, DVec3::Z),
    };
    let mut all = [DVec3::ZERO; FACE_COUNT];
    let mut count = 0;
    for shares in FACES {
        for mirrored in 0..8 {
            if (0..3).all(|i| mirrored >> i & 1 == 0 || shares[i] > 0.0) {
                let [x, y, z] = std::array::from_fn(|i| if mirrored >> i & 1 == 0 { shares[i] } else { -shares[i] });
                all[count] = (along * x + high * y + wide * z) / half;
                count += 1;
            }
        }
    }
    all
}

/// Where a straight way comes in: its share, the outward direction there, and the number of the face, which is the same in Java.
/// Who starts inside goes out freely.
pub fn entry_by_face(half: Vec3, from: DVec3, to: DVec3) -> Option<(f64, Vec3, u8)> {
    let mut inside = (0.0, 1.0_f64); // the part of the way that is behind all faces so far
    let mut through = None;
    for (face, number) in faces(half).into_iter().zip(0u8..) {
        let (before, after) = (face.dot(from) - 1.0, face.dot(to) - 1.0);
        if before >= -ROUNDED && after < before {
            let share = (before / (before - after)).max(0.0);
            if through.is_none() || share > inside.0 {
                (inside.0, through) = (share, Some((face, number)));
            }
        } else if before > 0.0 {
            return None; // it only gets farther from this one
        } else if after > 0.0 {
            inside.1 = inside.1.min(before / (before - after));
        }
    }
    let is_in = inside.0 < inside.1 && (inside.1 == 1.0 || (inside.1 - inside.0) * from.distance(to) > BRUSHES);
    through.filter(|_| is_in).map(|(face, number)| (inside.0, face.normalize().as_vec3(), number))
}

/// How far a place outside is from it, and the nearest place on it; nothing for a place inside. What touches it is outside.
///
/// The faces are taken one after the other. If the nearest place so far is before the next one, the nearest behind both lies on that
/// one: there the faces before it are taken in the same way, and if one of them cuts it off, on the edge of both.
pub fn away(half: Vec3, from: DVec3) -> Option<(f64, Vec3)> {
    let faces = faces(half);
    if faces.iter().all(|face| (face.dot(from) - 1.0) / face.length() < -TOUCHES) {
        return None;
    }
    let cuts = |face: DVec3, place: DVec3| face.dot(place) > 1.0 + 1e-12;
    let mut nearest = from;
    for (i, &one) in faces.iter().enumerate() {
        if !cuts(one, nearest) {
            continue;
        }
        nearest = from + one * ((1.0 - one.dot(from)) / one.length_squared());
        for (k, &other) in faces[..i].iter().enumerate() {
            let along = one.cross(other);
            if !cuts(other, nearest) || along.length_squared() < 1e-12 * one.length_squared() * other.length_squared() {
                continue;
            }
            // The place on the edge of both, and how far one may go along it before a third face ends it.
            let (a, b, ab) = (one.length_squared(), other.length_squared(), one.dot(other));
            let (to_one, to_other) = (1.0 - one.dot(from), 1.0 - other.dot(from));
            let on = from + (one * (to_one * b - to_other * ab) + other * (to_other * a - to_one * ab)) / (a * b - ab * ab);
            let (mut low, mut high) = (f64::NEG_INFINITY, f64::INFINITY);
            for third in &faces[..k] {
                let (steep, left) = (third.dot(along), 1.0 - third.dot(on));
                if steep > 0.0 {
                    high = high.min(left / steep);
                } else if steep < 0.0 {
                    low = low.max(left / steep);
                }
            }
            nearest = on + along * 0.0_f64.min(high).max(low);
        }
    }
    Some((from.distance(nearest), nearest.as_vec3()))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn entry(half: Vec3, from: DVec3, to: DVec3) -> Option<(f64, Vec3)> {
        entry_by_face(half, from, to).map(|(share, outward, _)| (share, outward))
    }

    /// `ShieldSheetsTest.java` has the same table: Java takes the direction of a hit from the number.
    #[test]
    fn the_faces_have_the_same_numbers_as_in_java() {
        let at = |x: f64, y: f64, z: f64| {
            let place = DVec3::new(x, y, z);
            entry_by_face(BODIES[0], place, DVec3::ZERO).map(|(_, _, number)| number)
        };
        assert_eq!([at(0.0, 0.0, 99.0), at(0.0, 0.0, -99.0), at(999.0, 0.0, 0.0), at(-999.0, 0.0, 0.0)], [Some(0), Some(1), Some(30), Some(31)]);
        assert_eq!([at(90.0, 0.0, 60.0), at(-90.0, 0.0, 60.0), at(0.0, 90.0, 40.0), at(0.0, -90.0, -40.0)], [Some(18), Some(19), Some(2), Some(5)]);
        // A hair beside an edge the slanted face is hit, though the place rounds to the flat one.
        let (_, outward, number) = entry_by_face(BODIES[0], DVec3::new(50.0, 0.0, 43.5), DVec3::new(47.0, 0.0, 43.499_992_37)).unwrap();
        assert!(outward.x > 0.1 && Some(number) == at(90.0, 0.0, 60.0), "{outward} {number}");
    }

    /// A long ship, a tower, one that lies across, a flat raft, a skiff.
    const BODIES: [Vec3; 5] = [Vec3::new(112.0, 35.25, 43.5), Vec3::new(20.0, 60.0, 25.0), Vec3::new(30.0, 22.0, 90.0), Vec3::new(52.0, 1.0, 30.0), Vec3::new(5.0, 4.0, 4.0)];

    fn holds(half: Vec3, p: DVec3) -> bool {
        faces(half).iter().all(|face| face.dot(p) < 1.0)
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

    #[test]
    fn it_is_closed_and_the_same_on_all_sides() {
        for half in BODIES {
            let faces = faces(half);
            assert!(faces.iter().all(|f| f.is_finite() && f.length() > 0.0), "{half}: all are there");
            for (i, face) in faces.iter().enumerate() {
                assert!(faces.iter().any(|other| (*other + *face).length() < 1e-12), "{half}: face {i} has one on the other side");
                assert!(faces[..i].iter().all(|other| (*other - *face).length() > 1e-9), "{half}: face {i} is there once");
            }
            let mut r = numbers();
            for _ in 0..5000 {
                let way = DVec3::new(r() - 0.5, r() - 0.5, r() - 0.5).normalize();
                let far = faces.iter().map(|f| f.dot(way)).fold(0.0, f64::max);
                assert!(far > 0.0 && 1.0 / far < 1.2 * half.as_dvec3().max(DVec3::splat(f64::from(half.max_element()) / LONGEST)).length(), "{half}: it ends in every direction");
            }
        }
    }

    /// Slow and simple: it goes along the way in small steps, and then halves the step that comes in.
    fn slowly(half: Vec3, from: DVec3, to: DVec3) -> Option<f64> {
        const STEPS: u32 = 1000;
        let at = |i: u32| f64::from(i) / f64::from(STEPS);
        let first = (0..=STEPS).find(|&i| holds(half, from.lerp(to, at(i))))?;
        let (mut out, mut inside) = (at(first.checked_sub(1)?), at(first));
        for _ in 0..50 {
            let t = 0.5 * (out + inside);
            *(if holds(half, from.lerp(to, t)) { &mut inside } else { &mut out }) = t;
        }
        Some(inside)
    }

    /// Nothing gets in anywhere without being stopped, from near or far: that is all there is to say about gaps.
    #[test]
    fn every_way_in_is_stopped_where_a_slow_search_finds_it() {
        let mut r = numbers();
        for half in BODIES {
            let size = half.as_dvec3().max(DVec3::splat(f64::from(half.max_element()) / LONGEST));
            let (mut hits, mut misses) = (0, 0);
            for _ in 0..3000 {
                let mut place = |far: f64| DVec3::new(r() - 0.5, r() - 0.5, r() - 0.5) * 2.0 * far * size;
                let (from, to) = (place(2.5), place(1.3));
                match (entry(half, from, to), slowly(half, from, to)) {
                    (Some((share, out)), Some(slow)) => {
                        hits += 1;
                        assert!((share - slow).abs() < 1e-9, "{half}: {share} instead of {slow}");
                        assert!(out.as_dvec3().dot(to - from) < 0.0 && (out.length() - 1.0).abs() < 1e-5, "{half}: it comes in from outside");
                    }
                    (None, None) => misses += 1,
                    // A way that only cuts a corner lies inside for less than one of the slow steps.
                    (Some((share, _)), None) => assert!((1..2000).any(|i| holds(half, from.lerp(to, share + f64::from(i) * 5e-7))) || holds(half, from.lerp(to, share + 1e-9)), "{half}: nothing is there at {share}"),
                    (None, Some(slow)) => assert!(holds(half, from), "{half}: missed a hit at {slow}, {from} to {to}"),
                }
                assert!(!holds(half, to) || holds(half, from) || entry(half, from, to).is_some(), "{half}: {to} was reached from {from}");
            }
            assert!(hits > 500 && misses > 200, "{half}: {hits} hits and {misses} misses prove little");
        }
    }

    #[test]
    fn who_is_inside_goes_out_and_who_stands_on_it_comes_in() {
        for half in BODIES {
            let mut r = numbers();
            for _ in 0..500 {
                let way = DVec3::new(r() - 0.5, r() - 0.5, r() - 0.5).normalize();
                let on = way * entry(half, way * 1e3, DVec3::ZERO).map(|(share, _)| 1e3 * (1.0 - share)).unwrap();
                assert_eq!(entry(half, on * 0.999, on * 2.0), None, "{half}: out");
                assert_eq!(entry(half, on * 1.001, on * 2.0), None, "{half}: away from it");
                assert!(entry(half, on, on * 0.9).is_some_and(|(share, _)| share < 1e-6), "{half}: in from {on}");
            }
        }
    }

    /// Beside an edge it may come along one face, or hardly move at all toward it, and still comes in through the other.
    #[test]
    fn a_way_beside_an_edge_is_stopped() {
        let half = BODIES[0];
        for depth in [0.0, 1e-9, 1e-7, 1e-5, 1e-3] {
            for end in [0.0, 1e-9, 1e-6] {
                let (from, to) = (DVec3::new(51.0, 0.0, 43.5 - depth), DVec3::new(48.0, 0.0, 43.5 - depth - end));
                assert!(!holds(half, from), "it starts outside");
                let hit = entry(half, from, to);
                assert!(hit.is_some_and(|(share, _)| (from.lerp(to, share).x - 49.998).abs() < 0.01) || !holds(half, to), "{depth} {end}: {hit:?}");
            }
        }
        // Short steps round the edges of every body: whoever is inside at the end was stopped.
        let mut r = numbers();
        let mut stopped = 0;
        for half in BODIES {
            let all = faces(half);
            for n in 0..60_000 {
                // A place in the corner of three faces, or right on one of them.
                let way = DVec3::new(r() - 0.5, r() - 0.5, r() - 0.5).normalize();
                let on = way / all.iter().map(|f| f.dot(way)).fold(0.0, f64::max);
                let step = 10.0_f64.powi(-(n % 9));
                let from = on + DVec3::new(r() - 0.5, r() - 0.5, r() - 0.5) * step;
                let to = from + DVec3::new(r() - 0.5, r() - 0.5, r() - 0.5) * step;
                if !holds(half, from) && holds(half, to) {
                    stopped += 1;
                    assert!(entry(half, from, to).is_some(), "{half}: {from:?} to {to:?}");
                }
            }
        }
        assert!(stopped > 20_000, "{stopped}");
    }

    /// From an edge out through one face: the one beside it does not hold anybody back. Right through the body it does.
    #[test]
    fn who_starts_on_an_edge_goes_out() {
        let half = Vec3::new(80.0, 24.0, 32.0);
        for z in [32.0, 31.999_999_9, 31.999_996, 31.999_9] {
            let from = DVec3::new(35.712494, 0.0, z);
            assert_eq!(entry(half, from, DVec3::new(30.712494, 0.0, z + 1.0)), None, "{z}");
        }
        assert!(entry(half, DVec3::new(35.712494, 0.0, 32.0), DVec3::new(30.0, 0.0, -50.0)).is_some_and(|(share, _)| share < 1e-6));
        assert!(entry(half, DVec3::new(0.0, 0.0, 31.999_999_9), DVec3::new(0.0, 0.0, -50.0)).is_some_and(|(share, _)| share < 1e-6));
    }

    /// Hardly below a face and all along it: that is a way through the body as any other, in one piece or in two.
    #[test]
    fn a_way_right_below_a_face_is_stopped() {
        let half = Vec3::new(8.0, 5.0, 4.0);
        for depth in [1e-9, 1e-7, 2e-6, 1e-4, 1e-2] {
            let at = |x: f64| DVec3::new(x, 0.0, 4.0 - depth);
            let (share, _) = entry(half, at(-4.0), at(4.0)).unwrap_or_else(|| panic!("{depth} below it"));
            assert!((at(-4.0).lerp(at(4.0), share).x + 3.571).abs() < 0.03, "{depth}: {share}");
            assert!(entry(half, at(-4.0), at(0.0)).is_some());
            let before = at(-3.57126);
            assert!(entry(half, at(-12.57126), before).is_some() || entry(half, before, at(5.42874)).is_some(), "{depth}: between two ticks");
        }
    }

    /// A flight is cut into ticks anywhere, also a hair before or behind the surface. One of them stops what the whole flight would not get through.
    #[test]
    fn no_shot_slips_in_between_two_ticks() {
        let mut r = numbers();
        let mut stopped = 0;
        for n in 0..60 {
            let half = if n < 5 { BODIES[n] } else { Vec3::new(4.0 + 100.0 * r() as f32, 4.0 + 40.0 * r() as f32, 4.0 + 40.0 * r() as f32) };
            let all = faces(half);
            for k in 0..1000 {
                // Every other one runs along a face, right below it.
                let mut place = |far: f64| DVec3::new(r() - 0.5, r() - 0.5, r() - 0.5) * 2.0 * far * half.as_dvec3();
                let (mut from, mut to) = (place(2.0), place(2.0));
                if k % 2 == 0 {
                    let face = all[k % FACE_COUNT];
                    let below = 10.0_f64.powi(-(k as i32 / 32 % 8) - 1);
                    from -= face * ((face.dot(from) - 1.0 + below) / face.length_squared());
                    to -= face * ((face.dot(to) - 1.0 + below) / face.length_squared());
                }
                let Some((share, _)) = entry(half, from, to) else { continue };
                // A place in floats may be off by some millionths of a block. Who never comes deeper than that flies along the surface.
                if !(0..=400).any(|i| all.iter().all(|f| f.dot(from.lerp(to, f64::from(i) / 400.0)) < 1.0 - 3e-7)) {
                    continue;
                }
                stopped += 1;
                for off in [-1e-3, -1e-6, -1e-8, -1e-10, 0.0, 1e-10, 1e-8, 1e-6, 1e-3] {
                    let cut = from.lerp(to, (share + off).clamp(0.0, 1.0));
                    // As Java sends it and as it is kept.
                    for cut in [cut, cut.as_vec3().as_dvec3()] {
                        let first = entry(half, from, cut).is_some();
                        assert!(first || entry(half, cut, to).is_some(), "{half}: {from:?} to {to:?}, cut at {cut:?}");
                    }
                }
            }
        }
        assert!(stopped > 10_000, "{stopped}");
    }

    #[test]
    fn a_blast_is_as_far_away_as_the_nearest_place() {
        let half = BODIES[0];
        assert_eq!(away(half, DVec3::new(3.0, 2.0, 43.0)), None);
        let (gap, on) = away(half, DVec3::new(3.0, 2.0, 50.5)).unwrap();
        assert!((gap - 7.0).abs() < 1e-9 && (on - Vec3::new(3.0, 2.0, 43.5)).length() < 1e-4, "{gap} {on}");
        let (gap, _) = away(half, DVec3::new(113.0, 0.0, 32.0)).unwrap();
        assert!((gap - 8.208).abs() < 1e-3, "beside an edge it is farther than any face goes on: {gap}");
        let mut r = numbers();
        for half in BODIES {
            let all = faces(half);
            for _ in 0..400 {
                let from = DVec3::new(r() - 0.5, r() - 0.5, r() - 0.5) * 3.5 * half.as_dvec3().max(DVec3::splat(f64::from(half.max_element()) / LONGEST));
                let Some((gap, on)) = away(half, from) else {
                    assert!(holds(half, from));
                    continue;
                };
                if holds(half, from) {
                    continue; // it touches it
                }
                // It lies on the body, and no other place of the body is nearer: seen from there all of it lies on the far side.
                assert!(all.iter().all(|f| f.dot(on.as_dvec3()) < 1.0 + 1e-5) && all.iter().any(|f| f.dot(on.as_dvec3()) > 1.0 - 1e-5), "{half}: {on} from {from}");
                for _ in 0..200 {
                    let way = DVec3::new(r() - 0.5, r() - 0.5, r() - 0.5).normalize();
                    let other = way / all.iter().map(|f| f.dot(way)).fold(0.0, f64::max);
                    assert!(from.distance(other) >= gap - 1e-9 && (other - on.as_dvec3()).dot(from - on.as_dvec3()) <= 1e-3 * (1.0 + gap), "{half}: {other} is nearer to {from} than {on}");
                }
            }
        }
    }

    /// Its place comes in numbers that may round to the surface or a hair below it.
    #[test]
    fn a_blast_on_the_surface_is_outside() {
        for z in [43.500_001, 43.5, 43.499_99] {
            let place = DVec3::new(0.0, 0.0, f64::from(z as f32));
            assert!(away(BODIES[0], place).is_some_and(|(gap, _)| gap < 1e-3), "{z}");
            assert!(crate::shield_oval::away(Vec3::new(112.0, 35.25, 43.5), place).is_some_and(|(gap, _)| gap < 1e-3), "{z}");
        }
        assert_eq!(away(BODIES[0], DVec3::new(0.0, 0.0, 43.49)), None);
        // Where an oval slants, the way to its middle is longer than the one straight down to it.
        let slanted = DVec3::new(f64::from(28.284_077_f32), f64::from(7.070_291_5_f32), 0.0);
        assert!(crate::shield_oval::away(Vec3::new(40.0, 10.0, 10.0), slanted).is_some());
        assert_eq!(crate::shield_oval::away(Vec3::new(40.0, 10.0, 10.0), slanted * 0.999), None);
        assert_eq!(away(BODIES[0], DVec3::ZERO), None);
        assert_eq!(crate::shield_oval::away(Vec3::splat(7.5), DVec3::ZERO), None);
    }
}
