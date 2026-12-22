//! Exact mass bookkeeping. All sums are integers, so removing blocks one at a time gives bit for bit
//! the same mass, centre and inertia as counting the ship again.

use glam::{DMat3, DVec3};

use crate::digest::digested;

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct MassSums {
    pub mass: i64,
    /// Sum of mass times cell index per axis.
    first: [i64; 3],
    /// Sums for xx, yy, zz, xy, yz, zx.
    second: [i64; 6],
    /// Sum of a mark per block that names its place and material. Equal ships have equal sums.
    pub marks: u64,
}

digested!(MassSums {
    mass,
    first,
    second,
    marks
});

#[derive(Clone, Copy, Debug)]
pub struct MassProps {
    pub mass: f64,
    /// Centre of mass in hull space, where block `i` spans `i..i + 1`.
    pub com: DVec3,
    /// Inertia tensor about the centre of mass, on hull axes.
    pub inertia: DMat3,
}

impl MassSums {
    #[inline]
    pub fn add(&mut self, c: [i32; 3], (kg, mark): (i64, u64)) {
        self.marks = self.marks.wrapping_add(mark);
        let [x, y, z] = c.map(i64::from);
        self.mass += kg;
        for (sum, v) in self.first.iter_mut().zip([x, y, z]) {
            *sum += kg * v;
        }
        for (sum, v) in self
            .second
            .iter_mut()
            .zip([x * x, y * y, z * z, x * y, y * z, z * x])
        {
            *sum += kg * v;
        }
    }

    #[inline]
    pub fn remove(&mut self, c: [i32; 3], (kg, mark): (i64, u64)) {
        self.add(c, (-kg, mark.wrapping_neg()));
    }

    pub fn props(&self) -> MassProps {
        let m = self.mass as f64;
        // m * (sum of m*u*v) - (sum of m*u) * (sum of m*v) stays exact in i128; only the last division rounds.
        let about_com = |i: usize, u: usize, v: usize| {
            let exact = self.mass as i128 * self.second[i] as i128
                - self.first[u] as i128 * self.first[v] as i128;
            exact as f64 / m
        };
        let (xx, yy, zz) = (about_com(0, 0, 0), about_com(1, 1, 1), about_com(2, 2, 2));
        let (xy, yz, zx) = (about_com(3, 0, 1), about_com(4, 1, 2), about_com(5, 2, 0));
        // Each block is a solid unit cube, which adds m/6 on every axis.
        let own = m / 6.0;
        let inertia = DMat3::from_cols(
            DVec3::new(yy + zz + own, -xy, -zx),
            DVec3::new(-xy, xx + zz + own, -yz),
            DVec3::new(-zx, -yz, xx + yy + own),
        );
        let com = DVec3::from_array(self.first.map(|s| s as f64 / m + 0.5));
        MassProps {
            mass: m,
            com,
            inertia,
        }
    }
}

impl MassProps {
    /// Adds a weight in one point.
    pub(crate) fn add_point(&mut self, at: DVec3, kg: f64) {
        let total = self.mass + kg;
        let arm = at - self.com;
        let outer = DMat3::from_cols(arm * arm.x, arm * arm.y, arm * arm.z);
        let point = DMat3::from_diagonal(DVec3::splat(arm.length_squared())) - outer;
        self.inertia += point * (self.mass * kg / total);
        self.com += arm * (kg / total);
        self.mass = total;
    }
}
