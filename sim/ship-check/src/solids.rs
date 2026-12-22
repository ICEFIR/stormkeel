//! Convex solids, packed small. Two of them are apart exactly when some face normal, or some product of two edges,
//! separates them.

use std::io::Read;

use glam::DVec3;

use crate::input::Numbers;
use crate::limits::{ROUND, THIN};
use crate::tree::{Aabb, Tree};

const AXES: [DVec3; 3] = [DVec3::X, DVec3::Y, DVec3::Z];
/// Blocks behind a drawn face at which its solid must be found: more than `ROUND` apart from the other side.
const BEHIND: f64 = 10.0 * ROUND;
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
    pub normals: &'a [DVec3],
    pub edges: &'a [DVec3],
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
        let solids = Solids { boxes, tree, lists, points };
        for i in 0..solids.boxes.len() as u32 {
            let thick = thickness(&solids.get(i, &mut [DVec3::ZERO; 8]));
            if thick < THIN {
                return Err(format!("a solid near {:.3} is only {thick:.6} blocks thick, too thin to check (least {THIN})", solids.boxes[i as usize].lo));
            }
        }
        Ok(solids)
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

    /// Whether one solid holds this whole outward triangle and the place right behind its middle.
    pub fn back(&self, triangle: &[DVec3; 3]) -> bool {
        let [a, b, c] = *triangle;
        let across = (b - a).cross(c - a);
        let inward = if across.length() > 1e-9 { across.normalize() * BEHIND } else { DVec3::ZERO }; // without area it shows nothing
        let held = [a, b, c, (a + b + c) / 3.0 - inward];
        let mut room = [DVec3::ZERO; 8];
        !self.tree.search(Aabb::around(*triangle).grown(ROUND), |i, _| {
            let s = self.get(i, &mut room);
            !s.normals.iter().all(|&n| {
                let ((low, high), (from, to)) = (extent(s.corners, n), extent(&held, n));
                low - ROUND <= from && to <= high + ROUND
            })
        })
    }
}

pub fn extent(points: &[DVec3], axis: DVec3) -> (f64, f64) {
    points.iter().map(|p| p.dot(axis)).fold((f64::INFINITY, f64::NEG_INFINITY), |(lo, hi), v| (lo.min(v), hi.max(v)))
}

/// Thickness of the thinnest side of a solid.
fn thickness(s: &Solid) -> f64 {
    if s.normals.is_empty() {
        return 0.0; // a point or a line has no face to measure from
    }
    let products = s.edges.iter().enumerate().flat_map(|(i, e)| s.edges[i + 1..].iter().map(|f| e.cross(*f))).filter(|c| c.length() > 1e-6).map(DVec3::normalize);
    s.normals.iter().copied().chain(products).map(|n| extent(s.corners, n)).map(|(lo, hi)| hi - lo).fold(f64::INFINITY, f64::min)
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

    fn numbers(points: &[DVec3]) -> Numbers<std::io::Cursor<Vec<u8>>> {
        let raw = points.iter().flat_map(|p| p.to_array()).flat_map(f64::to_le_bytes).collect();
        Numbers::new(std::io::Cursor::new(raw), points.len(), Some(points.len())).unwrap()
    }

    fn read(points: &[DVec3]) -> Solids {
        Solids::read(&[[points.len() / 24, 6, 4]], &mut numbers(points)).unwrap()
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
    fn a_sliver_is_refused() {
        let raw = |z: f64| Solids::read(&[[1, 6, 4]], &mut numbers(&solid(DVec3::ZERO, DVec3::new(1.0, 1.0, z), false)));
        assert!(raw(0.002).is_ok() && raw(0.0009).is_err());
        for flat in [DVec3::ZERO, DVec3::X, DVec3::new(1.0, 1.0, 0.0)] {
            assert!(Solids::read(&[[1, 6, 4]], &mut numbers(&solid(DVec3::ZERO, flat, false))).is_err(), "{flat}");
        }
    }
}
