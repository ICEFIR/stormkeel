//! A simple helm: steers a ship toward a velocity and an attitude with limited force and torque.

use glam::{DQuat, DVec3};

use crate::body::{Env, ShipMut};

#[derive(Clone, Copy, Debug)]
pub struct Helm {
    /// World velocity to reach.
    pub velocity: DVec3,
    /// Attitude to hold.
    pub facing: DQuat,
    /// Strongest push, m/s^2, on top of the lift that carries the ship.
    pub max_accel: f64,
    /// Strongest turn, rad/s^2.
    pub max_turn: f64,
}

impl Helm {
    /// Sets the force and torque for the next tick. `lift` is the share of the weight the helm carries;
    /// engines in the hull carry the rest.
    pub fn steer(&self, mut ship: ShipMut, env: &Env, lift: f64) {
        let push = ((self.velocity - ship.vel) * 1.0).clamp_length_max(self.max_accel);
        let mass = ship.mass();
        ship.force += (push + DVec3::Y * (env.gravity * lift)) * mass;
        let mut off = self.facing * ship.rot.conjugate();
        if off.w < 0.0 {
            off = -off;
        }
        // Twice the vector part is the rotation vector for small errors, and points the right way for large ones.
        let turn = off.xyz() * 2.0 * 0.25 - ship.spin;
        let inertia = ship.world_inertia();
        ship.torque += inertia * turn.clamp_length_max(self.max_turn);
    }
}
