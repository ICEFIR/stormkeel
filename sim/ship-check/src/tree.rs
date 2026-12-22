//! Boxes along the axes, and a tree that finds the ones near a place.

use glam::DVec3;

const LEAF: usize = 4;
/// Every fork halves its items and there are at most 2^32, so no search ever has more branches waiting.
const DEEPEST: usize = 40;

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Aabb {
    pub lo: DVec3,
    pub hi: DVec3,
}

impl Aabb {
    pub const EMPTY: Aabb = Aabb { lo: DVec3::INFINITY, hi: DVec3::NEG_INFINITY };

    pub fn around(points: impl IntoIterator<Item = DVec3>) -> Aabb {
        points.into_iter().fold(Self::EMPTY, |b, p| Aabb { lo: b.lo.min(p), hi: b.hi.max(p) })
    }

    pub fn join(self, other: Aabb) -> Aabb {
        Aabb { lo: self.lo.min(other.lo), hi: self.hi.max(other.hi) }
    }

    pub fn grown(self, by: f64) -> Aabb {
        Aabb { lo: self.lo - by, hi: self.hi + by }
    }

    /// Whether both share volume; boxes that only touch do not.
    pub fn meets(&self, other: &Aabb) -> bool {
        self.lo.cmplt(other.hi).all() && self.hi.cmpgt(other.lo).all()
    }

    pub fn corners(&self) -> [DVec3; 8] {
        std::array::from_fn(|i| DVec3::new(if i & 1 == 0 { self.lo.x } else { self.hi.x }, if i & 2 == 0 { self.lo.y } else { self.hi.y }, if i & 4 == 0 { self.lo.z } else { self.hi.z }))
    }
}

struct Branch {
    bounds: Aabb,
    /// First item of a leaf, or the second child; the first child is the next branch.
    at: u32,
    /// Items in a leaf, 0 for a fork.
    count: u32,
}

/// What lies below a branch: two smaller branches or a few items.
pub enum Below<'a> {
    Fork(u32, u32),
    Leaf(&'a [u32]),
}

pub struct Tree {
    branches: Vec<Branch>,
    items: Vec<u32>,
}

impl Tree {
    /// The same boxes always give the same tree.
    pub fn new(boxes: &[Aabb]) -> Result<Tree, String> {
        let count = u32::try_from(boxes.len()).map_err(|_| "too many pieces for one check")?;
        let mut tree = Tree { branches: Vec::new(), items: (0..count).collect() };
        if count > 0 {
            let mut items = std::mem::take(&mut tree.items);
            tree.grow(&mut items, 0, boxes);
            tree.items = items;
        }
        Ok(tree)
    }

    fn grow(&mut self, items: &mut [u32], first: u32, boxes: &[Aabb]) {
        let whole = items.iter().fold(Aabb::EMPTY, |b, &i| b.join(boxes[i as usize]));
        let here = self.branches.len();
        self.branches.push(Branch { bounds: whole, at: first, count: items.len() as u32 });
        if items.len() <= LEAF {
            return;
        }
        let middle = |i: u32| {
            let b = &boxes[i as usize];
            b.lo + b.hi
        };
        let spread = Aabb::around(items.iter().map(|&i| middle(i)));
        let size = spread.hi - spread.lo;
        let axis = if size.x >= size.y && size.x >= size.z { 0 } else if size.y >= size.z { 1 } else { 2 };
        let half = items.len() / 2;
        items.select_nth_unstable_by(half, |&i, &j| middle(i)[axis].total_cmp(&middle(j)[axis]).then(i.cmp(&j)));
        let (left, right) = items.split_at_mut(half);
        self.grow(left, first, boxes);
        let second = self.branches.len() as u32;
        self.grow(right, first + half as u32, boxes);
        self.branches[here].at = second;
        self.branches[here].count = 0;
    }

    pub fn is_empty(&self) -> bool {
        self.branches.is_empty()
    }

    pub fn bounds(&self, branch: u32) -> Aabb {
        self.branches[branch as usize].bounds
    }

    pub fn below(&self, branch: u32) -> Below<'_> {
        let b = &self.branches[branch as usize];
        if b.count == 0 { Below::Fork(branch + 1, b.at) } else { Below::Leaf(&self.items[b.at as usize..(b.at + b.count) as usize]) }
    }

    /// Calls `visit` for every item in a leaf that meets `near`, until it answers `false`. `visit` may shrink the
    /// search by lowering `near`. Returns whether the search ran to its end.
    pub fn search(&self, mut near: Aabb, mut visit: impl FnMut(u32, &mut Aabb) -> bool) -> bool {
        if self.is_empty() || !self.bounds(0).meets(&near) {
            return true;
        }
        let mut stack = [0u32; DEEPEST];
        let mut waiting = 1;
        while waiting > 0 {
            waiting -= 1;
            let at = stack[waiting];
            if !self.bounds(at).meets(&near) {
                continue;
            }
            match self.below(at) {
                Below::Fork(a, b) => {
                    stack[waiting] = b;
                    stack[waiting + 1] = a;
                    waiting += 2;
                }
                Below::Leaf(items) => {
                    for &i in items {
                        if !visit(i, &mut near) {
                            return false;
                        }
                    }
                }
            }
        }
        true
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::random::Random;

    #[test]
    fn finds_exactly_the_boxes_that_meet() {
        let mut r = Random(7);
        let boxes: Vec<Aabb> = (0..500)
            .map(|_| {
                let lo = r.point(20.0).floor();
                Aabb { lo, hi: lo + DVec3::ONE }
            })
            .collect();
        let tree = Tree::new(&boxes).unwrap();
        for _ in 0..200 {
            let lo = r.point(20.0).floor();
            let near = Aabb { lo, hi: lo + DVec3::splat(3.0) };
            let mut got = vec![];
            tree.search(near, |i, _| {
                if boxes[i as usize].meets(&near) {
                    got.push(i);
                }
                true
            });
            got.sort();
            let want: Vec<u32> = (0..500).filter(|&i| boxes[i as usize].meets(&near)).collect();
            assert_eq!(got, want);
        }
    }

    #[test]
    fn an_empty_tree_finds_nothing() {
        assert!(Tree::new(&[]).unwrap().search(Aabb { lo: DVec3::ZERO, hi: DVec3::ONE }, |_, _| false));
    }
}
