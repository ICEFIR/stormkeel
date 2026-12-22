//! Rigid motion of one ship.

use glam::{DMat3, DQuat, DVec3};

use crate::contact::Rigid;
use crate::hull::Hull;

/// Surroundings shared by every ship.
#[derive(Clone, Copy, Debug)]
pub struct Env {
    /// Downward acceleration, m/s^2.
    pub gravity: f64,
    /// kg/m^3. Zero switches drag off.
    pub air_density: f64,
    pub friction: f64,
    /// Whether contact can crush blocks. Without it ships and terrain are perfectly rigid.
    pub crushing: bool,
}

impl Default for Env {
    fn default() -> Self {
        Self {
            gravity: 9.81,
            air_density: 1.2,
            friction: 0.5,
            crushing: true,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Push {
    /// Newtons along hull axes; turns with the ship.
    Thrust(DVec3),
    /// Newtons straight up in the world, whatever the attitude.
    Lift(f64),
}

/// A block that pushes the ship. It belongs to the block: break it and the push is gone, sever it and
/// the push goes with the severed part.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Engine {
    /// Host cell.
    pub at: [i32; 3],
    pub push: Push,
}

pub struct Body {
    pub hull: Hull,
    pub engines: Vec<Engine>,
    /// World position of the centre of mass.
    pub pos: DVec3,
    pub rot: DQuat,
    pub vel: DVec3,
    /// World angular velocity, rad/s.
    pub spin: DVec3,
    /// World force and torque for the next tick only, e.g. recoil or a helm.
    pub force: DVec3,
    pub torque: DVec3,
    com: DVec3,
    mass: f64,
    inertia: DMat3,
    inv_inertia: DMat3,
    drag: DVec3,
    spin_drag: DVec3,
    radius: f64,
    engine_force: DVec3,
    engine_torque: DVec3,
    lift: f64,
    lift_arm: DVec3,
}

impl Body {
    /// Places a hull so that hull space is turned by `rot` and its host origin sits at `origin`.
    pub fn new(hull: Hull, origin: DVec3, rot: DQuat) -> Self {
        let mut body = Self {
            hull,
            engines: Vec::new(),
            pos: origin,
            rot,
            vel: DVec3::ZERO,
            spin: DVec3::ZERO,
            force: DVec3::ZERO,
            torque: DVec3::ZERO,
            com: DVec3::ZERO,
            mass: 0.0,
            inertia: DMat3::ZERO,
            inv_inertia: DMat3::ZERO,
            drag: DVec3::ZERO,
            spin_drag: DVec3::ZERO,
            radius: 0.0,
            engine_force: DVec3::ZERO,
            engine_torque: DVec3::ZERO,
            lift: 0.0,
            lift_arm: DVec3::ZERO,
        };
        body.refresh();
        let host_zero = DVec3::from_array(body.hull.origin.map(|v| -v as f64));
        body.pos = origin - rot * (host_zero - body.com);
        body
    }

    /// Re-reads mass and extent from the hull. The caller keeps `pos` on the centre of mass.
    fn refresh(&mut self) {
        let props = self.hull.mass.props();
        (self.com, self.mass, self.inertia) = (props.com, props.mass, props.inertia);
        self.inv_inertia = props.inertia.inverse();
        let [lo, hi] = self
            .hull
            .bounds
            .map(|b| DVec3::from_array(b.map(f64::from)));
        self.radius = (lo - self.com).abs().max((hi - self.com).abs()).length();
        // Flat-plate drag of the bounding box: half * Cd * area, with Cd = 1.
        let s = hi - lo;
        self.drag = 0.5 * DVec3::new(s.y * s.z, s.z * s.x, s.x * s.y);
        // The same plates turning about the centre: integral of half * r^3 over each side.
        let turn = |len: f64, width: f64| width * len.powi(4) / 64.0;
        self.spin_drag = DVec3::new(
            turn(s.y, s.x) + turn(s.z, s.x),
            turn(s.z, s.y) + turn(s.x, s.y),
            turn(s.x, s.z) + turn(s.y, s.z),
        );
    }

    /// Follows the hull after blocks were removed. Blocks that stay keep their velocity, so the centre
    /// of mass takes over the velocity of the point it moved to and the spin does not change.
    pub fn after_damage(&mut self) {
        let old = self.com;
        self.refresh();
        let shift = self.rot * (self.com - old);
        self.pos += shift;
        self.vel += self.spin.cross(shift);
        self.engines.retain(|e| self.hull.has_block(e.at));
    }

    /// The body of a part that broke off this one, moving exactly as it did while attached.
    /// Call before [`Body::after_damage`].
    pub fn severed(&self, hull: Hull) -> Body {
        let mut part = Body::new(hull, self.host_to_world(DVec3::ZERO), self.rot);
        part.vel = self.velocity_at(part.pos);
        part.spin = self.spin;
        part.engines = self
            .engines
            .iter()
            .copied()
            .filter(|e| part.hull.has_block(e.at))
            .collect();
        part
    }

    pub fn mass(&self) -> f64 {
        self.mass
    }

    /// Bounding radius about the centre of mass.
    pub fn radius(&self) -> f64 {
        self.radius
    }

    /// Hull space to world.
    pub fn frame(&self) -> Rigid {
        self.frame_at(self.pos, self.rot)
    }

    /// Hull space to world if the ship were at another pose.
    pub fn frame_at(&self, pos: DVec3, rot: DQuat) -> Rigid {
        let rot = DMat3::from_quat(rot);
        Rigid {
            rot,
            shift: pos - rot * self.com,
        }
    }

    pub fn host_to_world(&self, p: DVec3) -> DVec3 {
        self.pos + self.rot * (p - DVec3::from_array(self.hull.origin.map(f64::from)) - self.com)
    }

    pub fn velocity_at(&self, world: DVec3) -> DVec3 {
        self.vel + self.spin.cross(world - self.pos)
    }

    pub fn world_inertia(&self) -> DMat3 {
        let r = DMat3::from_quat(self.rot);
        r * self.inertia * r.transpose()
    }

    pub fn inv_world_inertia(&self) -> DMat3 {
        let r = DMat3::from_quat(self.rot);
        r * self.inv_inertia * r.transpose()
    }

    pub fn momentum(&self) -> DVec3 {
        self.vel * self.mass
    }

    /// Angular momentum about the world origin.
    pub fn angular_momentum(&self) -> DVec3 {
        self.world_inertia() * self.spin + self.pos.cross(self.momentum())
    }

    pub fn kinetic_energy(&self) -> f64 {
        0.5 * (self.vel.dot(self.momentum()) + self.spin.dot(self.world_inertia() * self.spin))
    }

    /// World box around the blocks.
    pub fn aabb(&self) -> [DVec3; 2] {
        let f = self.frame();
        let [lo, hi] = self
            .hull
            .bounds
            .map(|b| DVec3::from_array(b.map(f64::from)));
        let centre = f.apply((lo + hi) * 0.5);
        let h = (hi - lo) * 0.5;
        let half = f.rot.x_axis.abs() * h.x + f.rot.y_axis.abs() * h.y + f.rot.z_axis.abs() * h.z;
        [centre - half, centre + half]
    }

    /// Upper bound on how fast any block moves relative to the centre of mass.
    pub fn rim_speed(&self) -> f64 {
        self.spin.length() * self.radius
    }

    /// Sums the engines once per tick; their positions relative to the hull do not change within it.
    pub fn gather_engines(&mut self) {
        (self.engine_force, self.engine_torque) = (DVec3::ZERO, DVec3::ZERO);
        (self.lift, self.lift_arm) = (0.0, DVec3::ZERO);
        for e in &self.engines {
            let c = self.hull.to_hull(e.at);
            let arm = DVec3::from_array(c.map(|v| v as f64 + 0.5)) - self.com;
            match e.push {
                Push::Thrust(f) => {
                    self.engine_force += f;
                    self.engine_torque += arm.cross(f);
                }
                Push::Lift(f) => {
                    self.lift += f;
                    self.lift_arm += arm * f;
                }
            }
        }
    }

    pub fn push_velocity(&mut self, env: &Env, h: f64) {
        let up = DVec3::Y * self.lift;
        let force = self.force + self.rot * self.engine_force + up;
        let torque = self.torque
            + self.rot * self.engine_torque
            + (self.rot * self.lift_arm).cross(DVec3::Y);
        self.vel += (force / self.mass - DVec3::Y * env.gravity) * h;
        self.spin += self.inv_world_inertia() * torque * h;
        if env.air_density > 0.0 {
            // Quadratic drag per hull axis, taken implicitly so that it can only slow the ship.
            let back = self.rot.conjugate();
            let v = back * self.vel;
            let k = self.drag * (env.air_density * v.length() * h / self.mass);
            self.vel = self.rot * (v / (DVec3::ONE + k));
            let w = back * self.spin;
            let moment = DVec3::new(
                self.inertia.x_axis.x,
                self.inertia.y_axis.y,
                self.inertia.z_axis.z,
            );
            let k = self.spin_drag * (env.air_density * w.length() * h) / moment;
            self.spin = self.rot * (w / (DVec3::ONE + k));
        }
    }

    pub fn move_by(&mut self, linear: DVec3, h: f64) {
        self.pos += linear * h;
        // Midpoint step that carries angular momentum over unchanged, so free spin cannot gain or lose it.
        let momentum = self.world_inertia() * self.spin;
        let start = self.rot;
        self.rot = turned(start, self.spin * (h * 0.5));
        let mid_spin = self.inv_world_inertia() * momentum;
        self.rot = turned(start, mid_spin * h);
        self.spin = self.inv_world_inertia() * momentum;
    }

    pub fn is_finite(&self) -> bool {
        self.pos.is_finite()
            && self.vel.is_finite()
            && self.spin.is_finite()
            && self.rot.is_finite()
    }
}

/// `rot` turned by a world rotation vector. Uses only basic arithmetic and square roots, which are
/// rounded the same way on every platform; library sine and cosine are not.
fn turned(rot: DQuat, by: DVec3) -> DQuat {
    // tan(a/2) / a, good to 1e-9 for the small angles of one substep.
    let q = by.length_squared();
    let half_tan = by * (0.5 + q * (1.0 / 24.0 + q * (1.0 / 240.0 + q * 17.0 / 40320.0)));
    (DQuat::from_xyzw(half_tan.x, half_tan.y, half_tan.z, 1.0) * rot).normalize()
}
