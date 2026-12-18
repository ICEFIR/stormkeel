//! Deterministic Rust AI Fleet Command & Tactical Steering core (D-014).
//!
//! Computes formation slots, broadside orbit vectors, and point-defense screen positioning
//! in flat arrays so dozens of NPC escorts, haulers, and dreadnoughts never lag the JVM server.

use glam::Vec3;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum FleetOrder {
    HoldPosition = 0,
    EscortFormation = 1,
    BroadsideOrbit = 2,
    PointDefenseScreen = 3,
    SalvageApproach = 4,
    DockAndRearm = 5,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum ShipRole {
    CargoHauler = 0,
    EscortCorvette = 1,
    MissileCruiser = 2,
    Dreadnought = 3,
}

#[derive(Debug, Clone, Copy)]
pub struct FleetUnit {
    pub sub_level_id: u64,
    pub role: ShipRole,
    pub order: FleetOrder,
    pub pos: Vec3,
    pub vel: Vec3,
    pub max_speed: f32,
    pub preferred_range: f32,
    pub formation_offset: Vec3,
}

impl FleetUnit {
    /// Compute deterministic desired velocity vector for one tick toward `anchor_pos` (flagship, target, or dock).
    /// Zero allocations, finite-clamped output safe for direct Sable thrust application.
    pub fn compute_desired_velocity(&self, anchor_pos: Vec3) -> Vec3 {
        let max_s = self.max_speed.clamp(1.0, 120.0);
        let desired_dir = match self.order {
            FleetOrder::HoldPosition => Vec3::ZERO,
            FleetOrder::EscortFormation | FleetOrder::PointDefenseScreen => {
                let slot = anchor_pos + self.formation_offset;
                let to_slot = slot - self.pos;
                let dist = to_slot.length();
                if dist < 1.0 {
                    Vec3::ZERO
                } else {
                    to_slot.normalize_or_zero() * (dist * 0.6).min(max_s)
                }
            }
            FleetOrder::BroadsideOrbit => {
                // Orbit tangentially at `preferred_range` so port/starboard naval batteries bear on target!
                let to_target = anchor_pos - self.pos;
                let horiz = Vec3::new(to_target.x, 0.0, to_target.z);
                let dist = horiz.length().max(1.0);
                let radial = horiz / dist;
                let tangent = Vec3::new(-radial.z, 0.0, radial.x);
                let range_err = (dist - self.preferred_range.max(15.0)).clamp(-40.0, 40.0) / 40.0;
                let alt_err = (anchor_pos.y - self.pos.y).clamp(-20.0, 20.0) / 20.0;
                let blend = (tangent + radial * range_err + Vec3::Y * (alt_err * 0.4)).normalize_or_zero();
                blend * max_s
            }
            FleetOrder::SalvageApproach | FleetOrder::DockAndRearm => {
                let to_goal = anchor_pos - self.pos;
                let dist = to_goal.length();
                if dist <= 6.0 {
                    Vec3::ZERO
                } else {
                    to_goal.normalize_or_zero() * (dist * 0.4).min(max_s * 0.6)
                }
            }
        };

        if desired_dir.is_finite() {
            desired_dir
        } else {
            Vec3::ZERO
        }
    }
}
