//! Bounded zero-GC Server-Side Lag Compensation (`PoseHistoryRing`, max rewind `<= 200 ms`).
//!
//! Stores a fixed 16-tick (`800 ms` at 20 Hz) ring buffer of ship/shield poses in flat arrays so
//! high-speed beams, railguns, and cannon shots evaluate hit detection against what a `100-200 ms`
//! gunner actually aimed at—while strictly clamping rewind to `MAX_LAG_COMP_TICKS = 4` (`200 ms`)
//! to block lag-switch exploits and NEVER rewinding global physics or Create/Sable contraptions.

use glam::Vec3;
use serde::{Deserialize, Serialize};

use crate::state_hash::{hashed, Hashed, StateHash};

pub const POSE_HISTORY_TICKS: usize = 16;
pub const MAX_TRACKED_SHIPS: usize = 64;
/// Hard anti-lag-switch clamp: `4` ticks at 20 Hz = `200 ms` maximum rewind.
pub const MAX_LAG_COMP_TICKS: u64 = 4;

#[derive(Debug, Clone, Copy, Default, Serialize, Deserialize)]
pub struct ShipPoseSample {
    pub valid: bool,
    pub tick: u64,
    pub sub_level_id: u64,
    pub pos: Vec3,
    pub vel: Vec3,
    pub radius: f32,
}

impl Hashed for ShipPoseSample {
    /// An empty slot counts as empty only: nothing reads the rest.
    #[inline]
    fn add_to(&self, hash: &mut StateHash) {
        let Self { valid, tick, sub_level_id, pos, vel, radius } = self;
        valid.add_to(hash);
        if *valid {
            (tick, sub_level_id).add_to(hash);
            ([*pos, *vel], radius).add_to(hash);
        }
    }

    fn sound(&self) -> Result<(), String> {
        if self.valid { ([self.pos, self.vel], self.radius).sound() } else { Ok(()) }
    }
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct LagCompRayHit {
    pub hit: bool,
    pub clamped_rewind_ticks: u32,
    pub hit_distance: f32,
    /// Impact angle in degrees (`0 deg` = head-on normal, `89 deg` = extreme grazing).
    pub impact_angle_deg: f32,
    /// Hit point expressed in ship-local coordinates (`world_hit - historical_ship_pos`) so
    /// damage applies immediately in the present tick anchored to the moving Sable ship!
    pub ship_local_hit: Vec3,
    pub sanitized: bool,
}

/// Fixed-size zero-GC 16-tick ship pose history ring: about 57 KiB, allocated once. Not kept in the struct itself, or
/// every move of a world would copy it over the stack.
#[derive(Debug, Serialize, Deserialize)]
pub struct PoseHistoryRing {
    #[serde(with = "crate::snapshot::grid")]
    slots: Box<[[ShipPoseSample; MAX_TRACKED_SHIPS]; POSE_HISTORY_TICKS]>,
}

hashed!(PoseHistoryRing { slots });

impl Default for PoseHistoryRing {
    fn default() -> Self {
        Self::new()
    }
}

impl PoseHistoryRing {
    pub fn new() -> Self {
        Self {
            slots: Box::new([[ShipPoseSample::default(); MAX_TRACKED_SHIPS]; POSE_HISTORY_TICKS]),
        }
    }

    pub fn clear(&mut self) {
        for tick_row in self.slots.iter_mut() {
            for sample in tick_row.iter_mut() {
                sample.valid = false;
            }
        }
    }

    /// Record or update a ship's authoritative pose for `tick`. Returns `false` if inputs were non-finite.
    pub fn record_pose(
        &mut self,
        tick: u64,
        sub_level_id: u64,
        pos: Vec3,
        vel: Vec3,
        radius: f32,
    ) -> bool {
        if !(pos.is_finite() && vel.is_finite() && radius.is_finite())
            || radius <= 0.1
            || radius > 500.0
            || pos.length_squared() > 1.0e14
        {
            return false;
        }
        let row_idx = (tick as usize) % POSE_HISTORY_TICKS;
        let row = &mut self.slots[row_idx];

        // Update existing entry for this (tick, sub_level_id) or take first free/stale slot.
        let mut free_idx = None;
        for (i, s) in row.iter_mut().enumerate() {
            if s.valid && s.tick == tick && s.sub_level_id == sub_level_id {
                s.pos = pos;
                s.vel = vel;
                s.radius = radius;
                return true;
            }
            if free_idx.is_none() && (!s.valid || s.tick != tick) {
                free_idx = Some(i);
            }
        }
        if let Some(i) = free_idx {
            row[i] = ShipPoseSample {
                valid: true,
                tick,
                sub_level_id,
                pos,
                vel,
                radius,
            };
            return true;
        }
        false
    }

    /// Look up the ship pose at `requested_tick` clamped to `[current_tick - MAX_LAG_COMP_TICKS, current_tick]`.
    /// Falls back to the nearest recorded sample within the clamped window if an exact tick was skipped.
    pub fn lookup_clamped(
        &self,
        current_tick: u64,
        requested_tick: u64,
        sub_level_id: u64,
    ) -> Option<(ShipPoseSample, u32)> {
        let min_allowed = current_tick.saturating_sub(MAX_LAG_COMP_TICKS);
        let target_tick = requested_tick.clamp(min_allowed, current_tick);
        let rewind = current_tick.saturating_sub(target_tick) as u32;

        // Exact tick lookup first (O(MAX_TRACKED_SHIPS), zero allocation).
        let row = &self.slots[(target_tick as usize) % POSE_HISTORY_TICKS];
        for s in row {
            if s.valid && s.tick == target_tick && s.sub_level_id == sub_level_id {
                return Some((*s, rewind));
            }
        }

        // Nearest recorded sample inside the allowed lag-comp window.
        let mut best: Option<(u64, ShipPoseSample)> = None;
        for t in min_allowed..=current_tick {
            let r = &self.slots[(t as usize) % POSE_HISTORY_TICKS];
            for s in r {
                if s.valid && s.tick == t && s.sub_level_id == sub_level_id {
                    let dist = target_tick.abs_diff(t);
                    if best.map(|(bd, _)| dist < bd).unwrap_or(true) {
                        best = Some((dist, *s));
                    }
                }
            }
        }
        best.map(|(_, s)| (s, current_tick.saturating_sub(s.tick) as u32))
    }

    /// Perform an analytic ray-sphere hit & impact-angle check against the clamped historical ship pose.
    pub fn raycast_clamped(
        &self,
        current_tick: u64,
        requested_tick: u64,
        sub_level_id: u64,
        ray_origin: Vec3,
        ray_dir: Vec3,
        max_range: f32,
    ) -> LagCompRayHit {
        let miss = |sanitized: bool, rewind: u32| LagCompRayHit {
            hit: false,
            clamped_rewind_ticks: rewind,
            hit_distance: 0.0,
            impact_angle_deg: 0.0,
            ship_local_hit: Vec3::ZERO,
            sanitized,
        };

        if !(ray_origin.is_finite() && ray_dir.is_finite() && max_range.is_finite())
            || max_range <= 0.0
            || max_range > 10_000.0
        {
            return miss(true, 0);
        }
        let dir_len_sq = ray_dir.length_squared();
        if !dir_len_sq.is_finite() || dir_len_sq <= 1e-8 {
            return miss(true, 0);
        }
        let dir = ray_dir / dir_len_sq.sqrt();

        let Some((pose, rewind)) = self.lookup_clamped(current_tick, requested_tick, sub_level_id)
        else {
            return miss(false, 0);
        };

        let oc = ray_origin - pose.pos;
        if !oc.is_finite() || !oc.length_squared().is_finite() {
            return miss(true, rewind);
        }
        let b = oc.dot(dir);
        let c = oc.length_squared() - pose.radius * pose.radius;
        let disc = b * b - c;
        if !disc.is_finite() || disc < 0.0 {
            return miss(false, rewind);
        }
        let sqrt_d = disc.sqrt();
        let mut t = -b - sqrt_d;
        if t < 0.0 {
            t = -b + sqrt_d;
        }
        if t < 0.0 || t > max_range || !t.is_finite() {
            return miss(false, rewind);
        }

        let world_hit = ray_origin + dir * t;
        let local_hit = world_hit - pose.pos;
        let normal = if local_hit.length_squared() > 1e-8 {
            local_hit.normalize()
        } else {
            -dir
        };
        let cos_theta = (-dir).dot(normal).clamp(0.0, 1.0);
        let impact_angle_deg = cos_theta.acos().to_degrees().clamp(0.0, 89.0);

        LagCompRayHit {
            hit: true,
            clamped_rewind_ticks: rewind,
            hit_distance: t,
            impact_angle_deg,
            ship_local_hit: local_hit,
            sanitized: false,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn lag_comp_hits_moving_ship_within_200ms_and_blocks_lag_switch_exploit() {
        let mut ring = PoseHistoryRing::new();
        // Fast airship moving along +X at 20 m/s (1.0 block/tick) across ticks 10..=20
        for t in 10u64..=20 {
            let x = (t as f32) * 1.0;
            assert!(ring.record_pose(t, 42, Vec3::new(x, 120.0, 0.0), Vec3::new(20.0, 0.0, 0.0), 6.0));
        }

        // At current_tick=20, ship is at x=20.0. A 150ms (3-tick) gunner aimed at tick 17 (x=17.0)
        // shooting straight along +Z from (12.0, 120.0, -50.0) — misses x=20.0 (dist 8 > radius 6),
        // but HITS the lag-compensated tick 17 pose (dist 5 < radius 6)!
        let hit_150ms = ring.raycast_clamped(
            20,
            17,
            42,
            Vec3::new(12.0, 120.0, -50.0),
            Vec3::Z,
            200.0,
        );
        assert!(hit_150ms.hit, "150ms gunner should cleanly hit historical tick 17 pose");
        assert_eq!(hit_150ms.clamped_rewind_ticks, 3);
        assert!(hit_150ms.impact_angle_deg > 40.0 && hit_150ms.impact_angle_deg < 70.0);
        assert!(hit_150ms.ship_local_hit.length() <= 6.05);

        // Anti-lag-switch test: a 500ms (10-tick) client claiming tick 10 (x=10.0) is CLAMPED to tick 16 (x=16.0),
        // so shooting at x=8.0 (which would hit x=10.0, dist 2) MUST MISS (dist from x=16.0 is 8 > radius 6)!
        let blocked_lagswitch = ring.raycast_clamped(
            20,
            10,
            42,
            Vec3::new(8.0, 120.0, -50.0),
            Vec3::Z,
            200.0,
        );
        assert!(!blocked_lagswitch.hit, "500ms lag-switch must be clamped to 200ms and miss");
        assert_eq!(blocked_lagswitch.clamped_rewind_ticks, 4);

        // Non-finite inputs must sanitize cleanly.
        let bad = ring.raycast_clamped(20, 18, 42, Vec3::NAN, Vec3::Z, 200.0);
        assert!(bad.sanitized && !bad.hit);
    }
}
