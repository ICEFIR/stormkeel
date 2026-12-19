//! Armored Sky-Torpedoes (SoA zero-GC solver, Solaric Empire Best-In-Class Specialty).
//!
//! Unlike nimble swarm missiles, Sky-Torpedoes carry real armored nose HP & AC (`35–480 HP`),
//! slow-turning axis-angle inertial guidance, swept detonation checks, Tandem / Burrow /
//! Boarding Assault / Astral Rift payloads, and require focused PD/flak fire or evasive banking to defeat.

use glam::Vec3;

use crate::balance::TorpedoSpec;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum TorpedoStatus {
    Flying = 0,
    InterceptedDestroyed = 1,
    DetonatedOnTarget = 2,
    BoardingBreached = 3,
    FuelExpired = 4,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct TorpedoInterceptReport {
    pub status: TorpedoStatus,
    pub remaining_hp: f32,
    pub damage_dealt_to_torpedo: f32,
    pub remaining_payload_damage: f32,
    pub boarding_troops_delivered: u32,
    pub burrow_blocks: u32,
    pub shield_drain_aura: f32,
    pub sanitized: bool,
}

/// Evaluate Point-Defense / Flak / Beam interception damage against an armored Sky-Torpedo's nose.
/// Light low-pen CIWS struggles against GREAT 2000mm steel noses (`armor_ac = 58`, `480 HP`),
/// requiring focused heavy flak, PD beams, or fighter interception to destroy before impact!
pub fn evaluate_torpedo_intercept(
    spec: &TorpedoSpec,
    current_hp: f32,
    incoming_pd_damage: f32,
    incoming_pd_pen: f32,
    distance_to_target_m: f32,
) -> TorpedoInterceptReport {
    if !current_hp.is_finite()
        || !incoming_pd_damage.is_finite()
        || !incoming_pd_pen.is_finite()
        || !distance_to_target_m.is_finite()
        || current_hp < 0.0
        || incoming_pd_damage < 0.0
        || incoming_pd_pen < 0.0
        || distance_to_target_m < 0.0
    {
        return TorpedoInterceptReport {
            status: TorpedoStatus::Flying,
            remaining_hp: 0.0,
            damage_dealt_to_torpedo: 0.0,
            remaining_payload_damage: 0.0,
            boarding_troops_delivered: 0,
            burrow_blocks: 0,
            shield_drain_aura: 0.0,
            sanitized: true,
        };
    }

    let clamped_hp = current_hp.min(spec.armor_hp);
    if clamped_hp <= 0.0 {
        return TorpedoInterceptReport {
            status: TorpedoStatus::InterceptedDestroyed,
            remaining_hp: 0.0,
            damage_dealt_to_torpedo: 0.0,
            remaining_payload_damage: 0.0,
            boarding_troops_delivered: 0,
            burrow_blocks: 0,
            shield_drain_aura: 0.0,
            sanitized: false,
        };
    }

    // Armored torpedo nose mitigates weak low-penetration CIWS bursts cleanly.
    let pen_ratio = (incoming_pd_pen / spec.armor_ac.max(1.0)).clamp(0.15, 1.0);
    let effective_pd = incoming_pd_damage * pen_ratio;
    let remaining_hp = (clamped_hp - effective_pd).max(0.0);

    if remaining_hp <= 0.0 {
        return TorpedoInterceptReport {
            status: TorpedoStatus::InterceptedDestroyed,
            remaining_hp: 0.0,
            damage_dealt_to_torpedo: effective_pd,
            remaining_payload_damage: 0.0,
            boarding_troops_delivered: 0,
            burrow_blocks: 0,
            shield_drain_aura: 0.0,
            sanitized: false,
        };
    }

    // Check impact proximity detonation / boarding hull breach!
    let trigger_radius = (spec.caliber_mm / 300.0).clamp(1.5, 6.0);
    if distance_to_target_m <= trigger_radius {
        let status = if spec.boarding_capacity > 0 {
            TorpedoStatus::BoardingBreached
        } else {
            TorpedoStatus::DetonatedOnTarget
        };
        return TorpedoInterceptReport {
            status,
            remaining_hp,
            damage_dealt_to_torpedo: effective_pd,
            remaining_payload_damage: spec.raw_damage,
            boarding_troops_delivered: spec.boarding_capacity,
            burrow_blocks: spec.burrow_blocks,
            shield_drain_aura: spec.shield_drain_aura,
            sanitized: false,
        };
    }

    // While Flying, burrow_blocks & boarding_troops are 0 until hull contact; Astral Rift shield aura activates within 24m.
    TorpedoInterceptReport {
        status: TorpedoStatus::Flying,
        remaining_hp,
        damage_dealt_to_torpedo: effective_pd,
        remaining_payload_damage: spec.raw_damage,
        boarding_troops_delivered: 0,
        burrow_blocks: 0,
        shield_drain_aura: if distance_to_target_m <= 24.0 {
            spec.shield_drain_aura
        } else {
            0.0
        },
        sanitized: false,
    }
}

/// Rotate unit vector `cur` toward `desired` by at most `max_angle_rad` using exact Rodrigues axis-angle rotation,
/// with a deterministic orthogonal fallback axis when anti-parallel (`dot < -0.9999`).
fn rotate_towards(cur: Vec3, desired: Vec3, max_angle_rad: f32) -> Vec3 {
    let dot = cur.dot(desired).clamp(-1.0, 1.0);
    let angle = dot.acos();
    if angle <= max_angle_rad || angle < 1e-6 {
        return desired;
    }
    let axis = if dot < -0.9999 {
        // Deterministic orthogonal turn axis when target is directly behind the torpedo.
        let helper = if cur.y.abs() < 0.9 { Vec3::Y } else { Vec3::X };
        cur.cross(helper).normalize_or_zero()
    } else {
        cur.cross(desired).normalize_or_zero()
    };
    if axis.length_squared() < 0.5 {
        return cur;
    }
    let (s, c) = max_angle_rad.sin_cos();
    (cur * c + axis.cross(cur) * s + axis * axis.dot(cur) * (1.0 - c)).normalize_or_zero()
}

/// Minimum distance squared from point `p` to line segment `[a, b]` (prevents high-dt tunneling past targets).
fn segment_point_dist_sq(a: Vec3, b: Vec3, p: Vec3) -> f32 {
    let ab = b - a;
    let len_sq = ab.length_squared();
    if len_sq < 1e-8 {
        return a.distance_squared(p);
    }
    let t = ((p - a).dot(ab) / len_sq).clamp(0.0, 1.0);
    (a + ab * t).distance_squared(p)
}

/// Zero-GC SoA active torpedo simulation bank (mirrors `MissileBank` design).
#[derive(Debug, Default)]
pub struct TorpedoBank {
    pub active: Vec<bool>,
    pub torpedo_id: Vec<u8>,
    pub pos: Vec<Vec3>,
    pub vel: Vec<Vec3>,
    pub target_pos: Vec<Vec3>,
    pub hp: Vec<f32>,
    pub fuel_seconds: Vec<f32>,
}

impl TorpedoBank {
    pub fn with_capacity(cap: usize) -> Self {
        Self {
            active: Vec::with_capacity(cap),
            torpedo_id: Vec::with_capacity(cap),
            pos: Vec::with_capacity(cap),
            vel: Vec::with_capacity(cap),
            target_pos: Vec::with_capacity(cap),
            hp: Vec::with_capacity(cap),
            fuel_seconds: Vec::with_capacity(cap),
        }
    }

    pub fn spawn(
        &mut self,
        spec: &TorpedoSpec,
        pos: Vec3,
        launch_dir: Vec3,
        target_pos: Vec3,
    ) -> Option<usize> {
        if !(pos.is_finite() && launch_dir.is_finite() && target_pos.is_finite()) {
            return None;
        }
        let dir = launch_dir.normalize_or_zero();
        if dir.length_squared() < 0.5 {
            return None;
        }
        let vel = dir * spec.speed_mps;
        let fuel = (550.0 / spec.speed_mps.max(10.0)).clamp(8.0, 30.0);
        if let Some(slot) = self.active.iter().position(|&a| !a) {
            self.active[slot] = true;
            self.torpedo_id[slot] = spec.id;
            self.pos[slot] = pos;
            self.vel[slot] = vel;
            self.target_pos[slot] = target_pos;
            self.hp[slot] = spec.armor_hp;
            self.fuel_seconds[slot] = fuel;
            Some(slot)
        } else {
            let slot = self.active.len();
            self.active.push(true);
            self.torpedo_id.push(spec.id);
            self.pos.push(pos);
            self.vel.push(vel);
            self.target_pos.push(target_pos);
            self.hp.push(spec.armor_hp);
            self.fuel_seconds.push(fuel);
            Some(slot)
        }
    }

    /// Advance all active armored torpedoes with exact axis-angle inertial turning and swept detonation.
    pub fn step(&mut self, dt: f32, specs: &[TorpedoSpec]) -> u32 {
        if !dt.is_finite() || dt <= 0.0 {
            return 0;
        }
        let mut detonated = 0u32;
        for i in 0..self.active.len() {
            if !self.active[i] {
                continue;
            }
            self.fuel_seconds[i] -= dt;
            if !(self.fuel_seconds[i] > 0.0) || !(self.hp[i] > 0.0) {
                self.active[i] = false;
                continue;
            }
            let Some(spec) = specs.iter().find(|s| s.id == self.torpedo_id[i]) else {
                self.active[i] = false;
                continue;
            };
            let to_target = self.target_pos[i] - self.pos[i];
            let dist = to_target.length();
            let trigger_r = (spec.caliber_mm / 300.0).clamp(1.5, 6.0);
            if dist <= trigger_r {
                self.active[i] = false;
                detonated += 1;
                continue;
            }
            let cur_dir = self.vel[i].normalize_or_zero();
            let desired_dir = to_target / dist.max(1e-4);
            let max_turn_accel = spec.max_turn_g * 9.81;
            let max_rad = (max_turn_accel / spec.speed_mps.max(5.0)) * dt;
            let new_dir = if cur_dir.length_squared() < 0.5 {
                desired_dir
            } else {
                rotate_towards(cur_dir, desired_dir, max_rad)
            };
            let old_pos = self.pos[i];
            self.vel[i] = new_dir * spec.speed_mps;
            let next_pos = old_pos + self.vel[i] * dt;
            if segment_point_dist_sq(old_pos, next_pos, self.target_pos[i]) <= trigger_r * trigger_r
            {
                self.pos[i] = self.target_pos[i];
                self.active[i] = false;
                detonated += 1;
            } else {
                self.pos[i] = next_pos;
            }
        }
        detonated
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::balance::BalanceConfig;

    #[test]
    fn great_torpedo_shrugs_off_light_ciws_while_light_torpedo_dies_and_boarding_pod_breaches() {
        let cfg = BalanceConfig::embedded_default().unwrap();
        let light = cfg.find_torpedo("light_antiship_300").unwrap();
        let great = cfg.find_torpedo("great_siege_2000").unwrap();
        let boarding = cfg.find_torpedo("boarding_assault_pod").unwrap();
        let rift = cfg.find_torpedo("elf_astral_rift").unwrap();

        let r_light = evaluate_torpedo_intercept(light, light.armor_hp, 60.0, 16.0, 40.0);
        assert_eq!(r_light.status, TorpedoStatus::InterceptedDestroyed);

        let r_gig = evaluate_torpedo_intercept(great, great.armor_hp, 60.0, 16.0, 40.0);
        assert_eq!(r_gig.status, TorpedoStatus::Flying);
        assert!(r_gig.remaining_hp > 450.0);
        assert_eq!(r_gig.burrow_blocks, 0, "Flying torpedo must not report burrow_blocks before impact");

        // DetonatedOnTarget on non-boarding GREAT impact reports burrow_blocks = 2.
        let r_gig_hit = evaluate_torpedo_intercept(great, great.armor_hp, 10.0, 20.0, 3.0);
        assert_eq!(r_gig_hit.status, TorpedoStatus::DetonatedOnTarget);
        assert_eq!(r_gig_hit.burrow_blocks, 2);

        // Boarding Assault Torpedo delivers 6 Exo-Armor troops when hitting hull!
        let r_board = evaluate_torpedo_intercept(boarding, boarding.armor_hp, 20.0, 20.0, 2.0);
        assert_eq!(r_board.status, TorpedoStatus::BoardingBreached);
        assert_eq!(r_board.boarding_troops_delivered, 6);
        assert_eq!(r_board.burrow_blocks, 2);

        // Astral Rift shield-drain aura activates within 24m and is 0 outside 24m.
        let rift_far = evaluate_torpedo_intercept(rift, rift.armor_hp, 0.0, 0.0, 35.0);
        let rift_near = evaluate_torpedo_intercept(rift, rift.armor_hp, 0.0, 0.0, 18.0);
        assert_eq!(rift_far.shield_drain_aura, 0.0);
        assert!(rift_near.shield_drain_aura > 200.0);

        // Zero HP, negative, and NaN inputs are handled cleanly.
        assert_eq!(
            evaluate_torpedo_intercept(light, 0.0, 0.0, 0.0, 20.0).status,
            TorpedoStatus::InterceptedDestroyed
        );
        assert!(evaluate_torpedo_intercept(light, f32::NAN, 0.0, 0.0, 20.0).sanitized);
        assert!(evaluate_torpedo_intercept(light, 35.0, -5.0, 0.0, 20.0).sanitized);
    }

    #[test]
    fn torpedo_bank_turns_from_antiparallel_and_never_tunnels_at_high_dt() {
        let cfg = BalanceConfig::embedded_default().unwrap();
        let light = cfg.find_torpedo("light_antiship_300").unwrap();

        // High-dt swept check: 48 m/s * 0.1s = 4.8m step across (12, 0, 0) with trigger_r=1.5m must NOT tunnel!
        let mut bank = TorpedoBank::with_capacity(4);
        bank.spawn(light, Vec3::ZERO, Vec3::X, Vec3::new(12.0, 0.0, 0.0));
        let mut hits = 0;
        for _ in 0..10 {
            hits += bank.step(0.1, &cfg.munitions.torpedo);
        }
        assert_eq!(hits, 1, "swept segment detonation must prevent high-dt tunneling");

        // Anti-parallel launch (flying -X with target at +X) must turn smoothly instead of locking or collapsing to 0!
        let mut bank2 = TorpedoBank::with_capacity(4);
        let slot = bank2
            .spawn(light, Vec3::ZERO, Vec3::NEG_X, Vec3::new(100.0, 0.0, 0.0))
            .unwrap();
        bank2.step(0.1, &cfg.munitions.torpedo);
        let v1 = bank2.vel[slot];
        assert!(v1.length() > 40.0, "anti-parallel turn must preserve torpedo speed");
        assert!(v1.x > -48.0, "anti-parallel torpedo must begin turning away from -X");
    }
}
