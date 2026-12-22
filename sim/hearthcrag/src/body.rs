//! Rigid motion of one ship.

use glam::{DMat3, DQuat, DVec3};

use crate::contact::Rigid;
use crate::digest::{Digest, Digested, digested};
use crate::hull::Hull;
use crate::mesh::Section;
use crate::world::{FAR, TICK};

/// Largest turn in one step of the rotation, in radians.
const MAX_TURN: f64 = 0.05;
/// Largest force in newtons, or torque, that counts as a load; anything beyond is a host error.
const MAX_LOAD: f64 = 1e18;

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

digested!(Env {
    gravity,
    air_density,
    friction,
    crushing
});

impl Env {
    /// The same surroundings with every value in a range that can be computed with.
    pub(crate) fn tamed(&self) -> Self {
        let within = |v: f64, lo: f64, hi: f64| if v.is_nan() { 0.0 } else { v.clamp(lo, hi) };
        Self {
            gravity: within(self.gravity, -1000.0, 1000.0),
            air_density: within(self.air_density, 0.0, 1e4),
            friction: within(self.friction, 0.0, 100.0),
            crushing: self.crushing,
        }
    }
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

digested!(Engine { at, push });

impl Digested for Push {
    fn digest(&self, d: &mut Digest) {
        match self {
            Push::Thrust(f) => (0u8, *f).digest(d),
            Push::Lift(f) => (1u8, *f).digest(d),
        }
    }
}

pub struct Body {
    pub(crate) hull: Hull,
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
    /// Farthest any block reaches from the centre of mass along each hull axis.
    reach: DVec3,
    engine_force: DVec3,
    engine_torque: DVec3,
    lift: f64,
    lift_arm: DVec3,
    /// Names the ship in every ordering decision; the world sets it.
    pub(crate) id: u64,
    /// Parts split off so far, for naming the next one.
    pub(crate) parts: u64,
    /// Loose blocks are dealt with next tick rather than in turn: the ship is new in the world and may
    /// have arrived in pieces, or a breakup left more fragments than one tick clears.
    pub(crate) fresh: bool,
    /// Lost blocks since the world last looked whether enough is left.
    pub(crate) worn: bool,
    /// Fastest any point of the ship may move this tick, m/s.
    pub(crate) limit: f64,
    /// Substep slices the ship was moved through.
    pub(crate) age: u64,
    /// Host origin, attitude, velocity and spin when they were last known to be sound.
    sound: (DVec3, DQuat, DVec3, DVec3),
    /// Pose at the end of the last tick. Any other pose means that the host moved the ship.
    seen: (DVec3, DQuat),
}

digested!(Body {
    hull, engines, pos, rot, vel, spin, force, torque, com, mass, drag, spin_drag, radius, reach, id,
    parts, fresh, worn, sound, seen,
} skip {
    inertia: "follows from hull",
    inv_inertia: "follows from hull",
    engine_force: "summed again before use",
    engine_torque: "summed again before use",
    lift: "summed again before use",
    lift_arm: "summed again before use",
    limit: "set again before use",
    age: "nothing reads it but the host",
});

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
            reach: DVec3::ZERO,
            engine_force: DVec3::ZERO,
            engine_torque: DVec3::ZERO,
            lift: 0.0,
            lift_arm: DVec3::ZERO,
            id: 0,
            parts: 0,
            fresh: true,
            worn: false,
            limit: 0.0,
            age: 0,
            sound: (origin, rot, DVec3::ZERO, DVec3::ZERO),
            seen: (origin, rot),
        };
        body.place(origin, rot);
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
        self.reach = (lo - self.com).abs().max((hi - self.com).abs());
        self.radius = self.reach.length();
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
    pub(crate) fn after_damage(&mut self) {
        let old = self.com;
        let untouched = self.seen == (self.pos, self.rot);
        self.refresh();
        let shift = self.rot * (self.com - old);
        self.pos += shift;
        self.vel += self.spin.cross(shift);
        if untouched {
            self.seen = (self.pos, self.rot);
        }
        self.worn = true;
        self.engines.retain(|e| self.hull.has_block(e.at));
        self.gather_engines();
    }

    pub fn hull(&self) -> &Hull {
        &self.hull
    }

    /// Rebuilds the draw sections touched by damage since the last call.
    pub fn take_dirty_sections(&mut self) -> Vec<Section> {
        self.hull.take_dirty_sections()
    }

    /// Puts the hull where its host origin is at `origin`.
    pub(crate) fn place(&mut self, origin: DVec3, rot: DQuat) {
        self.refresh();
        let host_zero = DVec3::from_array(self.hull.origin.map(|v| -v as f64));
        self.rot = rot;
        self.pos = origin - rot * (host_zero - self.com);
    }

    /// The body of a part that broke off this one, moving exactly as it did while attached.
    /// Call before [`Body::after_damage`].
    pub(crate) fn severed(&self, hull: Hull) -> Body {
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

    /// The identity the host gave the ship, or that was derived when it broke off.
    pub fn id(&self) -> u64 {
        self.id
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

    pub fn world_to_host(&self, p: DVec3) -> DVec3 {
        self.rot.conjugate() * (p - self.pos)
            + self.com
            + DVec3::from_array(self.hull.origin.map(f64::from))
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
        let (w, r) = ((self.rot.conjugate() * self.spin).abs(), self.reach);
        let bound = DVec3::new(
            w.y * r.z + w.z * r.y,
            w.z * r.x + w.x * r.z,
            w.x * r.y + w.y * r.x,
        );
        bound.length().min(self.spin.length() * self.radius)
    }

    /// Upper bound on the speed of any block.
    pub fn top_speed(&self) -> f64 {
        self.vel.length() + self.rim_speed()
    }

    /// Upper bound on the speed of any block after a tick without contact.
    pub(crate) fn expected_speed(&self, env: &Env) -> f64 {
        let push = self.force.length() + self.engine_force.length() + self.lift.abs();
        let turn = self.torque.length() + self.engine_torque.length() + self.lift_arm.length();
        let i = self.inv_inertia;
        let least = (i.x_axis.length_squared() + i.y_axis.length_squared()).max(0.0);
        let gain = turn * (least + i.z_axis.length_squared()).sqrt() * self.radius;
        self.top_speed() + (push / self.mass + env.gravity.abs() + gain) * TICK
    }

    /// Slows the ship as a whole until no block is faster than `top`. Returns the energy this took.
    pub(crate) fn limit_speed(&mut self, top: f64) -> f64 {
        let speed = self.top_speed();
        if speed <= top {
            return 0.0;
        }
        let before = self.kinetic_energy();
        let share = top / speed * (1.0 - 1e-12);
        self.vel *= share;
        self.spin *= share;
        before - self.kinetic_energy()
    }

    /// Sums the engines; their positions relative to the hull do not change until blocks break.
    pub(crate) fn gather_engines(&mut self) {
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

    pub(crate) fn push_velocity(&mut self, env: &Env, h: f64) {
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
            // Spin slows as a whole by the power that drag takes, so that no axis can gain from it.
            let w = back * self.spin;
            let power = env.air_density * w.length() * (self.spin_drag * w).dot(w);
            let twice_energy = w.dot(self.inertia * w);
            if twice_energy > 0.0 {
                self.spin /= 1.0 + power * h / twice_energy;
            }
        }
    }

    pub(crate) fn move_by(&mut self, linear: DVec3, h: f64) {
        self.pos = (self.pos + linear * h).clamp(DVec3::splat(-FAR), DVec3::splat(FAR));
        self.turn(h);
    }

    /// Free rotation by the implicit midpoint rule in the turning frame. Energy and momentum are both
    /// quadratic in the angular momentum there, and this rule keeps every quadratic quantity exactly,
    /// however slender the ship and however long the step; only the timing of the motion is approximate.
    fn turn(&mut self, h: f64) {
        let mut local = self.inertia * (self.rot.conjugate() * self.spin);
        let steps = (self.spin.length() * h / MAX_TURN).ceil().clamp(1.0, 512.0);
        for _ in 0..steps as u32 {
            // Stretches the step so that the turn about a steady axis has the right angle, to fourth order.
            let angle = (self.inv_inertia * local).length_squared() * (h / steps) * (h / steps);
            let half = 0.5 * h / steps * (1.0 + angle / 12.0);
            let mut mid = local;
            for _ in 0..8 {
                let spin = self.inv_inertia * mid;
                let off = mid - local - mid.cross(spin) * half;
                if off.length_squared() <= local.length_squared() * 1e-32 {
                    break;
                }
                let slope = DMat3::IDENTITY - (cross(mid) * self.inv_inertia - cross(spin)) * half;
                mid -= slope.inverse() * off;
            }
            let v = self.inv_inertia * mid * half;
            self.rot = (self.rot * DQuat::from_xyzw(v.x, v.y, v.z, 1.0)).normalize();
            local = mid * 2.0 - local;
        }
        self.spin = self.rot * (self.inv_inertia * local);
    }

    /// Remembers the present state as one to return to.
    pub(crate) fn mark_sound(&mut self) {
        let origin = self.host_to_world(DVec3::ZERO);
        self.sound = (origin, self.rot, self.vel, self.spin);
    }

    /// Returns to the last sound state.
    pub(crate) fn recover(&mut self) {
        let (origin, rot, vel, spin) = self.sound;
        self.place(origin, rot);
        (self.vel, self.spin) = (vel, spin);
    }

    /// Forgets loads that are absurd or not numbers, and engines without a block. Returns whether there
    /// were any.
    pub(crate) fn drop_bad_loads(&mut self) -> bool {
        let sane = |v: DVec3| v.is_finite() && v.abs().max_element() <= MAX_LOAD;
        let engines = self.engines.len();
        let hull = &self.hull;
        self.engines.retain(|e| {
            let good = match e.push {
                Push::Thrust(f) => sane(f),
                Push::Lift(f) => f.abs() <= MAX_LOAD,
            };
            good && hull.has_block(e.at)
        });
        let bad = !sane(self.force) || !sane(self.torque);
        if bad {
            (self.force, self.torque) = (DVec3::ZERO, DVec3::ZERO);
        }
        bad || self.engines.len() != engines
    }

    pub fn is_finite(&self) -> bool {
        self.pos.is_finite()
            && self.vel.is_finite()
            && self.spin.is_finite()
            && self.rot.is_finite()
    }

    /// Whether the state is one the engine can go on from. Speed is not checked, because too much of it
    /// is only cut down.
    pub(crate) fn is_sound(&self) -> bool {
        let speeds = self.vel.abs().max(self.spin.abs()).max_element();
        self.is_finite()
            && self.pos.abs().max_element() <= FAR
            && (self.rot.length_squared() - 1.0).abs() < 1e-3
            && speeds <= 1e12
    }

    /// Makes the present pose the one the engine knows about. Returns whether it already was.
    pub(crate) fn note_pose(&mut self) -> bool {
        let known = self.seen == (self.pos, self.rot);
        self.seen = (self.pos, self.rot);
        known
    }

    /// Ticks the ship was moved through. It counts substeps, so a part of a tick would show.
    pub fn age(&self) -> f64 {
        self.age as f64 / crate::group::SLICES as f64
    }
}

/// Matrix that takes the cross product with `v` from the left.
fn cross(v: DVec3) -> DMat3 {
    DMat3::from_cols(
        DVec3::new(0.0, v.z, -v.y),
        DVec3::new(-v.z, 0.0, v.x),
        DVec3::new(v.y, -v.x, 0.0),
    )
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::scenery::{palette, solid_box};

    /// Blocks break between substeps, so an engine has to fall silent there and then, and the others
    /// have to push at the new lever arm.
    #[test]
    fn a_broken_engine_stops_at_once() {
        let hull = Hull::build(&solid_box([8, 4, 4]), palette()).unwrap();
        let mut body = Body::new(hull, DVec3::ZERO, DQuat::IDENTITY);
        let push = Push::Lift(1e6);
        body.engines = vec![
            Engine {
                at: [7, 0, 0],
                push,
            },
            Engine {
                at: [0, 0, 0],
                push,
            },
        ];
        body.gather_engines();
        body.hull.crush(body.hull.to_hull([7, 0, 0]));
        body.after_damage();
        let left = (body.lift, body.lift_arm);
        body.gather_engines();
        assert_eq!(left, (body.lift, body.lift_arm));
        assert_eq!(body.lift, 1e6);
    }
}
