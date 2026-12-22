//! Convex solids and the moment two of them first share volume.
//!
//! Convex solids are apart exactly when some face normal, or some product of two edges, separates them. For a
//! straight move each of these axes leaves one stretch of overlap, and the solids meet where all stretches do.

use std::io::Read;

use glam::{DMat3, DVec3};

use crate::input::Numbers;
use crate::tree::{Aabb, Tree};

/// Solids must share more depth than this; flush faces do not.
pub const TOUCH: f64 = 1e-4;
const AXES: [DVec3; 3] = [DVec3::X, DVec3::Y, DVec3::Z];
/// A solid that is a plain box along the axes; it needs no lists.
const BOX: [u32; 4] = [u32::MAX; 4];

/// The convex pieces of one mesh.
pub struct Solids {
    pub boxes: Vec<Aabb>,
    pub tree: Tree,
    /// Where corners, normals, edge directions of a solid begin in `points`, and where they end.
    lists: Vec<[u32; 4]>,
    points: Vec<DVec3>,
}

pub struct Solid<'a> {
    pub corners: &'a [DVec3],
    normals: &'a [DVec3],
    edges: &'a [DVec3],
}

/// Adds the directions that differ by more than their sign and length.
fn apart(into: &mut Vec<DVec3>, from: usize, d: DVec3) {
    let size = d.length();
    if size > 1e-9 && into[from..].iter().all(|e| d.dot(*e).abs() < (1.0 - 1e-12) * size) {
        into.push(d / size);
    }
}

impl Solids {
    /// Reads runs of solids: how many, faces each, corners per face.
    pub fn read(runs: &[[usize; 3]], numbers: &mut Numbers<impl Read>) -> Result<Solids, String> {
        let (mut boxes, mut lists, mut points): (Vec<Aabb>, Vec<[u32; 4]>, Vec<DVec3>) = Default::default();
        let mut raw = Vec::new();
        for &[count, faces, around] in runs {
            if faces < 4 || around < 3 {
                return Err(format!("a solid with {faces} faces of {around} corners is not closed"));
            }
            for _ in 0..count {
                raw.clear();
                for _ in 0..faces * around {
                    raw.push(numbers.point()?);
                }
                let bounds = Aabb::around(raw.iter().copied());
                boxes.push(bounds);
                let mut corners = raw.clone();
                corners.sort_by(|a, b| a.x.total_cmp(&b.x).then(a.y.total_cmp(&b.y)).then(a.z.total_cmp(&b.z)));
                corners.dedup();
                if corners.len() == 8 && bounds.corners().iter().all(|c| corners.contains(c)) {
                    lists.push(BOX);
                    continue;
                }
                let start = points.len();
                points.extend(corners);
                let normals = points.len();
                for f in raw.chunks(around) {
                    apart(&mut points, normals, (0..around).map(|k| f[k].cross(f[(k + 1) % around])).sum());
                }
                let edges = points.len();
                for f in raw.chunks(around) {
                    for k in 0..around {
                        apart(&mut points, edges, f[(k + 1) % around] - f[k]);
                    }
                }
                let at = |n: usize| u32::try_from(n).ok().filter(|n| *n < u32::MAX).ok_or("too many solids for one check");
                lists.push([at(start)?, at(normals)?, at(edges)?, at(points.len())?]);
            }
        }
        let tree = Tree::new(&boxes)?;
        Ok(Solids { boxes, tree, lists, points })
    }

    /// One solid; `room` lends space for the corners of a plain box.
    pub fn get<'a>(&'a self, i: u32, room: &'a mut [DVec3; 8]) -> Solid<'a> {
        let list = self.lists[i as usize];
        if list == BOX {
            *room = self.boxes[i as usize].corners();
            return Solid { corners: room, normals: &AXES, edges: &AXES };
        }
        let [a, b, c, d] = list.map(|k| k as usize);
        Solid { corners: &self.points[a..b], normals: &self.points[b..c], edges: &self.points[c..d] }
    }
}

pub fn extent(points: &[DVec3], axis: DVec3) -> (f64, f64) {
    points.iter().map(|p| p.dot(axis)).fold((f64::INFINITY, f64::NEG_INFINITY), |(lo, hi), v| (lo.min(v), hi.max(v)))
}

/// Moment, 0 to 1, at which solid `a` first shares more than `depth` with the still solid `b`.
///
/// `start` holds the corners of `a` where the move begins, `turned` how `a` stands, `step` the whole move.
pub fn first_shared(a: &Solid, start: &[DVec3], turned: &DMat3, step: DVec3, b: &Solid, depth: f64) -> Option<f64> {
    let (mut from, mut to) = (0.0f64, 1.0f64);
    let mut overlaps = |axis: DVec3| {
        let ((a0, a1), (b0, b1), rate) = (extent(start, axis), extent(b.corners, axis), step.dot(axis));
        for (gap, rate) in [(a1 - b0 - depth, rate), (b1 - a0 - depth, -rate)] {
            // They overlap while gap + s * rate > 0.
            if rate.abs() < 1e-12 {
                if gap <= 0.0 {
                    return false;
                }
            } else if rate > 0.0 {
                from = from.max(-gap / rate);
            } else {
                to = to.min(-gap / rate);
            }
        }
        from < to
    };
    let meet = b.normals.iter().all(|&n| overlaps(n))
        && a.normals.iter().all(|&n| overlaps(*turned * n))
        && a.edges.iter().all(|&e| {
            let e = *turned * e;
            b.edges.iter().all(|&f| {
                let c = e.cross(f);
                let size = c.length();
                size <= 1e-6 || overlaps(c / size)
            })
        });
    meet.then_some(from)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A box, optionally with its top pulled in to one edge so that it becomes a wedge.
    fn solid(lo: DVec3, hi: DVec3, wedge: bool) -> Vec<DVec3> {
        let mut c = Aabb { lo, hi }.corners();
        if wedge {
            c[5].x = lo.x;
            c[7].x = lo.x;
        }
        [[0, 2, 3, 1], [4, 5, 7, 6], [0, 1, 5, 4], [2, 6, 7, 3], [0, 4, 6, 2], [1, 3, 7, 5]].iter().flatten().map(|&i| c[i]).collect()
    }

    fn read(points: &[DVec3]) -> Solids {
        let raw: Vec<u8> = points.iter().flat_map(|p| p.to_array()).flat_map(f64::to_le_bytes).collect();
        Solids::read(&[[points.len() / 24, 6, 4]], &mut Numbers::new(&raw[..], Some(points.len())).unwrap()).unwrap()
    }

    fn hit(a: &Solids, step: DVec3, b: &Solids) -> Option<f64> {
        let (mut r, mut s) = ([DVec3::ZERO; 8], [DVec3::ZERO; 8]);
        let (a, b) = (a.get(0, &mut r), b.get(0, &mut s));
        first_shared(&a, a.corners, &DMat3::IDENTITY, step, &b, TOUCH)
    }

    #[test]
    fn a_plain_box_keeps_no_lists_and_a_wedge_does() {
        assert_eq!(read(&solid(DVec3::ZERO, DVec3::ONE, false)).lists, [BOX]);
        let w = read(&solid(DVec3::ZERO, DVec3::ONE, true));
        let mut room = [DVec3::ZERO; 8];
        let s = w.get(0, &mut room);
        assert_eq!((s.corners.len(), s.normals.len(), s.edges.len()), (6, 4, 4));
    }

    #[test]
    fn straight_moves_meet_at_the_exact_moment() {
        let cube = read(&solid(DVec3::ZERO, DVec3::ONE, false));
        let far = read(&solid(DVec3::new(3.0, 0.0, 0.0), DVec3::new(4.0, 1.0, 1.0), false));
        assert!((hit(&cube, DVec3::X * 4.0, &far).unwrap() - (2.0 + TOUCH) / 4.0).abs() < 1e-12);
        assert_eq!(hit(&cube, DVec3::X * 2.0, &far), None); // comes to rest flush against it
        assert_eq!(hit(&cube, DVec3::new(4.0, -4.0, 0.0), &far), None);
        assert_eq!(hit(&cube, DVec3::ZERO, &cube), Some(0.0));
    }

    #[test]
    fn a_slope_is_not_taken_for_its_box() {
        let wedge = read(&solid(DVec3::ZERO, DVec3::ONE, true));
        let above = read(&solid(DVec3::new(0.7, 0.0, 0.7), DVec3::new(1.7, 1.0, 1.7), false));
        assert_eq!(hit(&wedge, DVec3::ZERO, &above), None);
        assert!((hit(&wedge, DVec3::X, &above).unwrap() - 0.4).abs() < 1e-3);
    }
}
