//! Triangles that cut through each other in one pose.

use std::io::Read;

use glam::DVec3;

use crate::input::Numbers;
use crate::tree::{Aabb, Tree};
use crate::work;

type Triangle = [DVec3; 3];

/// Breaks exact alignment, where a crossing would look like contact.
const NUDGE: DVec3 = DVec3::new(0.0021, 0.0017, 0.0013);
const EPS: f64 = 1e-6;
/// Other triangles in memory at a time, and how many of them one thread takes at once.
const BATCH: usize = 1 << 16;
const SHARE: usize = 1 << 11;

/// Whether the segment p-q passes through the inside of triangle t.
fn pierces(p: DVec3, q: DVec3, t: &Triangle) -> bool {
    let (a, u, v) = (t[0], t[1] - t[0], t[2] - t[0]);
    let n = u.cross(v);
    let (dp, dq) = ((p - a).dot(n), (q - a).dot(n));
    if dp * dq >= 0.0 {
        return false;
    }
    let w = p + (q - p) * (dp / (dp - dq)) - a;
    let nn = n.dot(n).max(1e-18);
    let (b, c) = (u.cross(w).dot(n) / nn, w.cross(v).dot(n) / nn);
    b > EPS && c > EPS && b + c < 1.0 - EPS
}

fn cross(a: &Triangle, b: &Triangle) -> bool {
    (0..3).any(|k| pierces(a[k], a[(k + 1) % 3], b) || pierces(b[k], b[(k + 1) % 3], a))
}

/// For every set of triangles, how many pairs with the others pass through each other.
///
/// The others stream past a tree of the sets, so a hull of any size needs no room.
pub fn count(sets: &[usize], others: usize, nudge_others: bool, numbers: &mut Numbers<impl Read>, threads: usize) -> Result<Vec<u64>, String> {
    let (nudge, nudge_other) = if nudge_others { (DVec3::ZERO, NUDGE) } else { (NUDGE, DVec3::ZERO) };
    let mut set = Vec::new();
    let mut parts: Vec<Triangle> = Vec::new();
    for (k, &n) in sets.iter().enumerate() {
        for _ in 0..n {
            set.push(k as u32);
            parts.push([numbers.point()? + nudge, numbers.point()? + nudge, numbers.point()? + nudge]);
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
            batch.push([numbers.point()? + nudge_other, numbers.point()? + nudge_other, numbers.point()? + nudge_other]);
        }
        left -= batch.len();
        let shares: Vec<&[Triangle]> = batch.chunks(SHARE).collect();
        let hits = work::each(threads, shares.len(), |i| {
            let mut hits = Vec::new();
            for f in shares[i] {
                let near = Aabb::around(*f);
                tree.search(near, |m, _| {
                    if boxes[m as usize].meets(&near) && cross(&parts[m as usize], f) {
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
            .map(|s| s.iter().map(|a| fixed.iter().filter(|b| cross(&a.map(|p| p + NUDGE), b)).count() as u64).sum())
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
