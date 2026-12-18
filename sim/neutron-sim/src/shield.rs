//! Ship-local Energy Shields with EMP overload & recharge state machine (vehicle builders-inspired).

use glam::Vec3;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum ShieldState {
    Active = 0,
    OverloadedCooldown = 1,
    Offline = 2,
}

#[derive(Debug, Clone)]
pub struct ShieldVolume {
    pub sub_level_id: u64,
    pub local_center: Vec3,
    pub radius: f32,
    pub integrity: f32,
    pub max_integrity: f32,
    pub recharge_per_sec: f32,
    pub overload_timer: f32,
    pub overload_cooldown: f32,
    pub state: ShieldState,
}

impl ShieldVolume {
    pub fn new(sub_level_id: u64, local_center: Vec3, radius: f32, max_integrity: f32) -> Self {
        Self {
            sub_level_id,
            local_center,
            radius: radius.max(0.5),
            integrity: max_integrity.max(1.0),
            max_integrity: max_integrity.max(1.0),
            recharge_per_sec: max_integrity * 0.12,
            overload_timer: 0.0,
            overload_cooldown: 6.0,
            state: ShieldState::Active,
        }
    }

    /// Apply damage (with EMP multiplier). Returns `true` if the shield absorbed the hit.
    pub fn absorb_hit(&mut self, raw_damage: f32, is_emp: bool) -> bool {
        if self.state != ShieldState::Active {
            return false;
        }
        let effective = if is_emp { raw_damage * 3.0 } else { raw_damage };
        self.integrity -= effective.max(0.0);
        if self.integrity <= 0.0 {
            self.integrity = 0.0;
            self.state = ShieldState::OverloadedCooldown;
            self.overload_timer = self.overload_cooldown;
        }
        true
    }

    pub fn step(&mut self, dt: f32) {
        match self.state {
            ShieldState::Active => {
                if self.integrity < self.max_integrity {
                    self.integrity = (self.integrity + self.recharge_per_sec * dt).min(self.max_integrity);
                }
            }
            ShieldState::OverloadedCooldown => {
                self.overload_timer -= dt;
                if self.overload_timer <= 0.0 {
                    self.overload_timer = 0.0;
                    self.integrity = self.max_integrity * 0.35;
                    self.state = ShieldState::Active;
                }
            }
            ShieldState::Offline => {}
        }
    }

    /// Ray-sphere intersection in sub-level local space. Returns nearest entry distance `t >= 0`.
    pub fn ray_intersect(&self, origin: Vec3, dir: Vec3, max_dist: f32) -> Option<f32> {
        if self.state != ShieldState::Active {
            return None;
        }
        let d = dir.normalize_or_zero();
        if d.length_squared() < 0.5 {
            return None;
        }
        let oc = origin - self.local_center;
        let b = oc.dot(d);
        let c = oc.length_squared() - self.radius * self.radius;
        let disc = b * b - c;
        if disc < 0.0 {
            return None;
        }
        let t = -b - disc.sqrt();
        if t >= 0.0 && t <= max_dist {
            Some(t)
        } else {
            None
        }
    }
}
