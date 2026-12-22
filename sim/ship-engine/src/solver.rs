//! Contact solver for one island: small substeps, soft contacts and a relax pass, so that overlap is
//! pushed out without adding energy. Impulses act equally and oppositely at one shared point, which
//! conserves linear and angular momentum exactly.

use std::f64::consts::TAU;

use glam::{DMat3, DVec3};

/// Overlap left alone, in blocks, so resting contacts stay in contact.
const SLOP: f64 = 0.005;
/// Fastest speed at which overlap is pushed apart, m/s.
const MAX_PUSH: f64 = 4.0;
const DAMPING: f64 = 10.0;
const PUSH_ROUNDS: usize = 6;
const RELAX_ROUNDS: usize = 3;

/// Index of a contact side that never moves.
pub const FIXED: usize = usize::MAX;

#[derive(Clone, Copy)]
pub struct Mover {
    pub vel: DVec3,
    pub spin: DVec3,
    pub inv_mass: f64,
    pub inv_inertia: DMat3,
}

const WALL: Mover = Mover {
    vel: DVec3::ZERO,
    spin: DVec3::ZERO,
    inv_mass: 0.0,
    inv_inertia: DMat3::ZERO,
};

/// Impulses remembered between substeps, along the normal and the two tangents.
pub type Impulse = [f64; 3];

pub struct Contact {
    a: usize,
    b: usize,
    ra: DVec3,
    rb: DVec3,
    axes: [DVec3; 3],
    mass: [f64; 3],
    gap: f64,
    /// Most normal impulse the blocks can take before they crush.
    limit: f64,
    /// Relative velocity before any impulse of this substep.
    start: DVec3,
    pub impulse: Impulse,
}

/// Unit vectors that complete `n` to a frame.
fn tangents(n: DVec3) -> [DVec3; 2] {
    let side = if n.x.abs() < 0.6 { DVec3::X } else { DVec3::Y };
    let t = n.cross(side).normalize();
    [t, n.cross(t)]
}

fn pair<'m>(movers: &'m [Mover], c: &Contact) -> (&'m Mover, &'m Mover) {
    (
        movers.get(c.a).unwrap_or(&WALL),
        movers.get(c.b).unwrap_or(&WALL),
    )
}

impl Contact {
    /// `normal` points from `b` to `a`; `ra` and `rb` are the point relative to each centre of mass.
    /// `strength` is the greatest normal force, `h` the step length.
    #[expect(clippy::too_many_arguments)]
    pub fn new(
        movers: &[Mover],
        (a, b): (usize, usize),
        ra: DVec3,
        rb: DVec3,
        normal: DVec3,
        gap: f64,
        force: Impulse,
        strength: f64,
        h: f64,
    ) -> Self {
        let [t, u] = tangents(normal);
        let mut c = Self {
            a,
            b,
            ra,
            rb,
            axes: [normal, t, u],
            mass: [0.0; 3],
            gap,
            limit: strength * h,
            start: DVec3::ZERO,
            impulse: force.map(|f| f * h),
        };
        c.start = c.slip(movers);
        let (ma, mb) = pair(movers, &c);
        c.mass = c.axes.map(|axis| {
            let (ta, tb) = (ra.cross(axis), rb.cross(axis));
            let give = ma.inv_mass
                + mb.inv_mass
                + ta.dot(ma.inv_inertia * ta)
                + tb.dot(mb.inv_inertia * tb);
            1.0 / give
        });
        c
    }

    fn slip(&self, movers: &[Mover]) -> DVec3 {
        let (a, b) = pair(movers, self);
        a.vel + a.spin.cross(self.ra) - b.vel - b.spin.cross(self.rb)
    }

    /// Energy the contact took out of the ships this substep, as (normal, friction), and whether the
    /// blocks gave way. An impulse changes kinetic energy by itself times the mean relative velocity
    /// before and after, so summed over all contacts this is the exact loss.
    pub fn absorbed(&self, movers: &[Mover]) -> (f64, f64, bool) {
        let mean = (self.start + self.slip(movers)) * 0.5;
        let normal = -self.impulse[0] * mean.dot(self.axes[0]);
        let slide = self.axes[1] * self.impulse[1] + self.axes[2] * self.impulse[2];
        let gave_way = self.impulse[0] > 0.0 && self.impulse[0] >= self.limit * 0.999;
        (normal, -slide.dot(mean), gave_way)
    }

    fn push(&self, movers: &mut [Mover], p: DVec3) {
        if let Some(a) = movers.get_mut(self.a) {
            a.vel += p * a.inv_mass;
            a.spin += a.inv_inertia * self.ra.cross(p);
        }
        if let Some(b) = movers.get_mut(self.b) {
            b.vel -= p * b.inv_mass;
            b.spin -= b.inv_inertia * self.rb.cross(p);
        }
    }
}

/// Applies last substep's impulses and stops all approaching contacts, pushing overlap apart.
pub fn solve(contacts: &mut [Contact], movers: &mut [Mover], friction: f64, h: f64) {
    for c in contacts.iter() {
        c.push(
            movers,
            c.axes[0] * c.impulse[0] + c.axes[1] * c.impulse[1] + c.axes[2] * c.impulse[2],
        );
    }
    let omega = TAU * (0.25 / h).min(30.0);
    let a1 = 2.0 * DAMPING + h * omega;
    let a2 = h * omega * a1;
    let soft = Soft {
        rate: omega / a1,
        mass: a2 / (1.0 + a2),
        leak: 1.0 / (1.0 + a2),
    };
    for _ in 0..PUSH_ROUNDS {
        round(contacts, movers, friction, h, Some(&soft));
    }
}

/// Removes the speed that pushing overlap apart added. Run after positions moved; `moved` is how far
/// each centre of mass went.
pub fn relax(
    contacts: &mut [Contact],
    movers: &mut [Mover],
    moved: &[DVec3],
    friction: f64,
    h: f64,
) {
    let travel = |i: usize| moved.get(i).copied().unwrap_or(DVec3::ZERO);
    for c in contacts.iter_mut() {
        c.gap += c.slip(movers).dot(c.axes[0]) * h;
        // Both sides keep pushing at the same point in space, or angular momentum would leak.
        c.ra -= travel(c.a);
        c.rb -= travel(c.b);
    }
    for _ in 0..RELAX_ROUNDS {
        round(contacts, movers, friction, h, None);
    }
}

struct Soft {
    rate: f64,
    mass: f64,
    leak: f64,
}

fn round(
    contacts: &mut [Contact],
    movers: &mut [Mover],
    friction: f64,
    h: f64,
    soft: Option<&Soft>,
) {
    for c in contacts.iter_mut() {
        let slip = c.slip(movers);
        let (mut bias, mut stiff, mut leak) = (0.0, 1.0, 0.0);
        if c.gap > 0.0 {
            bias = c.gap / h;
        } else if let Some(s) = soft {
            bias = (s.rate * (c.gap + SLOP).min(0.0)).max(-MAX_PUSH);
            (stiff, leak) = (s.mass, s.leak);
        }
        let step = -c.mass[0] * stiff * (slip.dot(c.axes[0]) + bias) - leak * c.impulse[0];
        let normal = (c.impulse[0] + step).max(0.0).min(c.limit);
        if normal == 0.0 && c.impulse == [0.0; 3] {
            // Most contacts are only predicted and carry nothing; there is no friction to work out either.
            continue;
        }
        let p = c.axes[0] * (normal - c.impulse[0]);
        c.impulse[0] = normal;
        c.push(movers, p);

        let slip = c.slip(movers);
        let mut t = c.impulse[1] - c.mass[1] * slip.dot(c.axes[1]);
        let mut u = c.impulse[2] - c.mass[2] * slip.dot(c.axes[2]);
        let (size, limit) = ((t * t + u * u).sqrt(), friction * normal);
        if size > limit {
            (t, u) = (t * limit / size, u * limit / size);
        }
        let p = c.axes[1] * (t - c.impulse[1]) + c.axes[2] * (u - c.impulse[2]);
        (c.impulse[1], c.impulse[2]) = (t, u);
        c.push(movers, p);
    }
}
