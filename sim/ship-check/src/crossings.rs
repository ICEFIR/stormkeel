//! Triangles that cut through each other in one pose.

use std::io::Read;

use glam::DVec3;

use crate::input::Numbers;
use crate::tree::{Aabb, Tree};
use crate::work;

type Triangle = [DVec3; 3];

/// Shifts that break exact alignment, where a crossing would look like contact, each with the share of a triangle
/// along its rim that does not count. The first is wider than some plates are thick and could carry one right out of
/// another; the second is a tenth of the thinnest that `limits` allows and catches those.
const NUDGES: [(DVec3, f64); 2] = [(DVec3::new(0.0021, 0.0017, 0.0013), 1e-6), (DVec3::new(0.000105, 0.000085, 0.000065), 1e-9)];
/// Other triangles in memory at a time, and how many of them one thread takes at once.
const BATCH: usize = 1 << 16;
const SHARE: usize = 1 << 11;

/// Whether the segment p-q passes through the inside of triangle t.
fn pierces(p: DVec3, q: DVec3, t: &Triangle, rim: f64) -> bool {
    let (a, u, v) = (t[0], t[1] - t[0], t[2] - t[0]);
    let n = u.cross(v);
    let (dp, dq) = ((p - a).dot(n), (q - a).dot(n));
    if dp * dq >= 0.0 {
        return false;
    }
    let w = p + (q - p) * (dp / (dp - dq)) - a;
    let nn = n.dot(n).max(1e-18);
    let (b, c) = (u.cross(w).dot(n) / nn, w.cross(v).dot(n) / nn);
    b > rim && c > rim && b + c < 1.0 - rim
}

/// Whether two triangles cross when `a` is moved by either nudge, one way or the other.
fn cross(a: &Triangle, b: &Triangle, way: f64) -> bool {
    NUDGES.iter().any(|&(nudge, rim)| {
        let a = a.map(|p| p + nudge * way);
        (0..3).any(|k| pierces(a[k], a[(k + 1) % 3], b, rim) || pierces(b[k], b[(k + 1) % 3], &a, rim))
    })
}

/// For every set of triangles, how many pairs with the others pass through each other.
///
/// The others stream past a tree of the sets, so a hull of any size needs no room.
pub fn count(sets: &[usize], others: usize, nudge_others: bool, numbers: &mut Numbers<impl Read>, threads: usize) -> Result<Vec<u64>, String> {
    let way = if nudge_others { -1.0 } else { 1.0 };
    let reach = NUDGES[0].0.max_element();
    let mut set = Vec::new();
    let mut parts: Vec<Triangle> = Vec::new();
    for (k, &n) in sets.iter().enumerate() {
        for _ in 0..n {
            set.push(k as u32);
            parts.push([numbers.point()?, numbers.point()?, numbers.point()?]);
        }
    }
    let boxes: Vec<Aabb> = parts.iter().map(|t| Aabb::around(*t)).collect();
    let tree = Tree::new(&boxes)?;
    let mut found = vec![0u64; sets.len()];
    let mut batch: Vec<Triangle> = Vec::new();
    let mut left = others;
    while left > 0 {
        batch.clear();
        for _ in 0..left.min(BATCH) {
            batch.push([numbers.point()?, numbers.point()?, numbers.point()?]);
        }
        left -= batch.len();
        let shares: Vec<&[Triangle]> = batch.chunks(SHARE).collect();
        let hits = work::each(threads, shares.len(), |i| {
            let mut hits = Vec::new();
            for f in shares[i] {
                let near = Aabb::around(*f).grown(reach);
                tree.search(near, |m, _| {
                    if boxes[m as usize].meets(&near) && cross(&parts[m as usize], f, way) {
                        hits.push(set[m as usize]);
                    }
                    true
                });
            }
            hits
        });
        for k in hits.into_iter().flatten() {
            found[k as usize] += 1;
        }
    }
    Ok(found)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::random::Random;

    fn bytes(triangles: &[Triangle]) -> Vec<u8> {
        triangles.iter().flatten().flat_map(|p| p.to_array()).flat_map(f64::to_le_bytes).collect()
    }

    fn counted(sets: &[Vec<Triangle>], fixed: &[Triangle], threads: usize) -> Vec<u64> {
        let sizes: Vec<usize> = sets.iter().map(Vec::len).collect();
        let raw = [bytes(&sets.concat()), bytes(fixed)].concat();
        count(&sizes, fixed.len(), false, &mut Numbers::new(&raw[..], raw.len() / 24, Some(raw.len() / 24)).unwrap(), threads).unwrap()
    }

    #[test]
    fn counts_what_trying_every_pair_counts() {
        let mut r = Random(3);
        let mut some = |n: usize| -> Vec<Triangle> {
            (0..n)
                .map(|_| {
                    let c = r.point(6.0);
                    std::array::from_fn(|_| c + r.point(1.5))
                })
                .collect()
        };
        let (sets, fixed) = ([some(300), vec![], some(200)], some(5000));
        let want: Vec<u64> = sets
            .iter()
            .map(|s| s.iter().map(|a| fixed.iter().filter(|b| cross(a, b, 1.0)).count() as u64).sum())
            .collect();
        assert!(want[0] > 100 && want[1] == 0);
        assert_eq!(counted(&sets, &fixed, 1), want);
        assert_eq!(counted(&sets, &fixed, 5), want);
    }

    #[test]
    fn a_flat_pair_does_not_cross_and_a_pierced_one_does() {
        let floor = [DVec3::ZERO, DVec3::X * 4.0, DVec3::Y * 4.0];
        let spike = [DVec3::new(1.0, 1.0, -1.0), DVec3::new(1.0, 1.0, 1.0), DVec3::new(1.2, 1.0, 1.0)];
        assert_eq!(counted(&[vec![floor], vec![spike]], &[floor], 1), [0, 1]);
    }
}
