//! Ship-local Typed Energy Fields & Shields with Kinetic Deflection, Prism Beam Reflection,
//! Blast Dampening, Faraday EMP Hardening, and overload recharge state machine (D-001, D-016).

use glam::Vec3;
use serde::{Deserialize, Serialize};

use crate::armor::DamageKind;
use crate::balance::ShieldTypeSpec;
use crate::state_hash::{hashed, hashed_as_number, HEALTH, PLACE, SECONDS};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[repr(u8)]
pub enum ShieldState {
    Active = 0,
    OverloadedCooldown = 1,
    Offline = 2,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[repr(u8)]
pub enum ShieldFieldType {
    BalancedHex = 0,
    KineticDeflector = 1,
    PrismRefractor = 2,
    BlastDampener = 3,
    FaradayWard = 4,
}

hashed_as_number!(ShieldState, ShieldFieldType);

impl ShieldFieldType {
    pub fn from_u8(v: u8) -> Option<Self> {
        match v {
            0 => Some(Self::BalancedHex),
            1 => Some(Self::KineticDeflector),
            2 => Some(Self::PrismRefractor),
            3 => Some(Self::BlastDampener),
            4 => Some(Self::FaradayWard),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct ShieldHitResult {
    pub absorbed: bool,
    pub deflected: bool,
    pub reflected: bool,
    pub overloaded: bool,
    pub damage_applied: f32,
    pub remaining_integrity_frac: f32,
    pub sanitized: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ShieldVolume {
    pub sub_level_id: u64,
    pub local_center: Vec3,
    pub radius: f32,
    pub field_type: ShieldFieldType,
    pub integrity: f32,
    pub max_integrity: f32,
    pub recharge_per_sec: f32,
    pub overload_timer: f32,
    pub overload_cooldown: f32,
    pub state: ShieldState,
}

hashed!(ShieldVolume {
    sub_level_id, local_center in PLACE, radius in 0.0..=1e6, field_type, integrity in HEALTH, max_integrity in HEALTH,
    recharge_per_sec in HEALTH, overload_timer in SECONDS, overload_cooldown in SECONDS, state,
});

impl ShieldVolume {
    pub fn new(sub_level_id: u64, local_center: Vec3, radius: f32, max_integrity: f32) -> Self {
        let safe_max = if max_integrity.is_finite() && max_integrity > 0.0 {
            max_integrity
        } else {
            1.0
        };
        let safe_rad = if radius.is_finite() {
            radius.max(0.5)
        } else {
            0.5
        };
        let safe_center = if local_center.is_finite() {
            local_center
        } else {
            Vec3::ZERO
        };
        Self {
            sub_level_id,
            local_center: safe_center,
            radius: safe_rad,
            field_type: ShieldFieldType::BalancedHex,
            integrity: safe_max,
            max_integrity: safe_max,
            recharge_per_sec: safe_max * 0.12,
            overload_timer: 0.0,
            overload_cooldown: 6.0,
            state: ShieldState::Active,
        }
    }

    pub fn new_typed(
        sub_level_id: u64,
        local_center: Vec3,
        radius: f32,
        base_max_integrity: f32,
        base_recharge_per_sec: f32,
        spec: &ShieldTypeSpec,
    ) -> Self {
        let raw_max = base_max_integrity * spec.capacity_scale;
        let max_int = if raw_max.is_finite() && raw_max > 0.0 {
            raw_max
        } else {
            1.0
        };
        let raw_rech = base_recharge_per_sec * spec.recharge_scale;
        let recharge = if raw_rech.is_finite() && raw_rech >= 0.0 {
            raw_rech
        } else {
            0.0
        };
        let mut vol = Self::new(sub_level_id, local_center, radius, max_int);
        vol.field_type = ShieldFieldType::from_u8(spec.id).unwrap_or(ShieldFieldType::BalancedHex);
        vol.recharge_per_sec = recharge;
        vol
    }

    /// Legacy simple hit helper (maps to generic or EMP damage).
    pub fn absorb_hit(&mut self, raw_damage: f32, is_emp: bool) -> bool {
        if self.state != ShieldState::Active
            || !self.integrity.is_finite()
            || self.integrity <= 0.0
            || !raw_damage.is_finite()
            || raw_damage <= 0.0
        {
            return false;
        }
        let effective = if is_emp { raw_damage * 3.0 } else { raw_damage };
        if !effective.is_finite() {
            self.integrity = 0.0;
            self.state = ShieldState::OverloadedCooldown;
            self.overload_timer = self.overload_cooldown;
            return true;
        }
        self.integrity -= effective;
        if self.integrity <= 0.0 {
            self.integrity = 0.0;
            self.state = ShieldState::OverloadedCooldown;
            self.overload_timer = self.overload_cooldown;
        }
        true
    }

    /// Typed energy-field damage resolution using `config/balance/shields.toml` multipliers,
    /// Golden Kinetic Deflector grazing ricochets, and Violet Prism Refractor beam reflections.
    pub fn absorb_typed_hit(
        &mut self,
        spec: &ShieldTypeSpec,
        damage_kind: DamageKind,
        impact_angle_deg: f32,
        raw_damage: f32,
    ) -> ShieldHitResult {
        if !self.integrity.is_finite()
            || !self.max_integrity.is_finite()
            || self.max_integrity <= 0.0
            || !impact_angle_deg.is_finite()
            || !raw_damage.is_finite()
            || impact_angle_deg < 0.0
            || impact_angle_deg > 89.0
            || raw_damage < 0.0
        {
            return ShieldHitResult {
                absorbed: false,
                deflected: false,
                reflected: false,
                overloaded: false,
                damage_applied: 0.0,
                remaining_integrity_frac: self.integrity_fraction(),
                sanitized: true,
            };
        }
        if raw_damage == 0.0 || self.state != ShieldState::Active || self.integrity <= 0.0 {
            return ShieldHitResult {
                absorbed: false,
                deflected: false,
                reflected: false,
                overloaded: false,
                damage_applied: 0.0,
                remaining_integrity_frac: self.integrity_fraction(),
                sanitized: false,
            };
        }

        let base_mult = match damage_kind {
            DamageKind::KineticAp => spec.kinetic_ap_mult,
            DamageKind::KineticRailgun => spec.kinetic_railgun_mult,
            DamageKind::ExplosiveHe => spec.explosive_he_mult,
            DamageKind::EnergyBeam => spec.energy_beam_mult,
            DamageKind::ArcaneEnergy => spec.arcane_energy_mult,
            DamageKind::EmpPulse => spec.emp_pulse_mult,
        };

        // Golden Kinetic Deflector bounces grazing AP shells (`impact_angle_deg >= spec.ricochet_angle_deg`).
        let mut deflected =
            damage_kind == DamageKind::KineticAp && impact_angle_deg >= spec.ricochet_angle_deg;
        // Continuous beam reflectivity mitigation when struck obliquely; `reflected` triggers visual/VFX bounce at >= 0.40.
        let oblique_beam = damage_kind == DamageKind::EnergyBeam && impact_angle_deg >= 25.0;
        let mut reflected = oblique_beam && spec.beam_reflect_prob >= 0.40;

        let effective_mult = if deflected {
            base_mult * 0.25
        } else if oblique_beam {
            base_mult * (1.0 - spec.beam_reflect_prob.clamp(0.0, 0.90) * 0.55)
        } else {
            base_mult
        };

        let raw_applied = raw_damage * effective_mult;
        let (damage_applied, sanitized) = if raw_applied.is_finite() {
            (raw_applied, false)
        } else {
            // Clamp finite-input multiplication overflow cleanly so `f32::INFINITY` never leaks across FFI (D-008).
            (self.integrity, true)
        };

        self.integrity -= damage_applied;
        let overloaded = if !self.integrity.is_finite() || self.integrity <= 0.0 {
            self.integrity = 0.0;
            self.state = ShieldState::OverloadedCooldown;
            self.overload_timer = self.overload_cooldown;
            // A shattering shield cannot simultaneously claim to have deflected/reflected the fatal blow.
            deflected = false;
            reflected = false;
            true
        } else {
            false
        };

        ShieldHitResult {
            absorbed: true,
            deflected,
            reflected,
            overloaded,
            damage_applied,
            remaining_integrity_frac: self.integrity_fraction(),
            sanitized,
        }
    }

    pub fn integrity_fraction(&self) -> f32 {
        if self.integrity.is_finite() && self.max_integrity.is_finite() && self.max_integrity > 0.0
        {
            (self.integrity / self.max_integrity).clamp(0.0, 1.0)
        } else {
            0.0
        }
    }

    pub fn step(&mut self, dt: f32) {
        if !dt.is_finite() || dt <= 0.0 {
            return;
        }
        match self.state {
            ShieldState::Active => {
                if self.integrity.is_finite()
                    && self.recharge_per_sec.is_finite()
                    && self.recharge_per_sec > 0.0
                    && self.integrity < self.max_integrity
                {
                    self.integrity =
                        (self.integrity + self.recharge_per_sec * dt).min(self.max_integrity);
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

#[cfg(test)]
mod tests {
    use super::*;
    use crate::balance::BalanceConfig;

    #[test]
    fn typed_energy_fields_specialize_against_kinetic_beam_blast_and_emp() {
        let cfg = BalanceConfig::embedded_default().unwrap();
        let kinetic_spec = cfg.find_shield_type("kinetic_deflector").unwrap();
        let prism_spec = cfg.find_shield_type("prism_refractor").unwrap();
        let blast_spec = cfg.find_shield_type("blast_dampener").unwrap();
        let faraday_spec = cfg.find_shield_type("faraday_ward").unwrap();
        let hex_spec = cfg.find_shield_type("balanced_hex").unwrap();

        let mut kin = ShieldVolume::new_typed(1, Vec3::ZERO, 8.0, 1000.0, 20.0, kinetic_spec);
        let r_kin = kin.absorb_typed_hit(kinetic_spec, DamageKind::KineticAp, 60.0, 200.0);
        assert!(r_kin.absorbed && r_kin.deflected && !r_kin.overloaded);
        assert!(r_kin.damage_applied < 30.0);

        let mut prism = ShieldVolume::new_typed(1, Vec3::ZERO, 8.0, 1000.0, 20.0, prism_spec);
        let r_beam = prism.absorb_typed_hit(prism_spec, DamageKind::EnergyBeam, 40.0, 200.0);
        assert!(r_beam.absorbed && r_beam.reflected);
        assert!(r_beam.damage_applied < 70.0);

        let mut blast = ShieldVolume::new_typed(1, Vec3::ZERO, 8.0, 1000.0, 20.0, blast_spec);
        let r_he_blast = blast.absorb_typed_hit(blast_spec, DamageKind::ExplosiveHe, 0.0, 200.0);
        let r_he_prism = prism.absorb_typed_hit(prism_spec, DamageKind::ExplosiveHe, 0.0, 200.0);
        assert!(r_he_blast.damage_applied < r_he_prism.damage_applied * 0.45);

        let mut faraday = ShieldVolume::new_typed(1, Vec3::ZERO, 8.0, 500.0, 15.0, faraday_spec);
        let mut hex = ShieldVolume::new_typed(1, Vec3::ZERO, 8.0, 500.0, 15.0, hex_spec);
        let r_emp_far = faraday.absorb_typed_hit(faraday_spec, DamageKind::EmpPulse, 0.0, 250.0);
        let r_emp_hex = hex.absorb_typed_hit(hex_spec, DamageKind::EmpPulse, 0.0, 250.0);
        assert!(!r_emp_far.overloaded && faraday.state == ShieldState::Active);
        assert!(r_emp_hex.overloaded && hex.state == ShieldState::OverloadedCooldown);
    }

    #[test]
    fn shield_handles_zero_damage_sub_unit_max_overflow_and_overload_deflect_exclusivity() {
        let cfg = BalanceConfig::embedded_default().unwrap();
        let kinetic_spec = cfg.find_shield_type("kinetic_deflector").unwrap();
        let hex_spec = cfg.find_shield_type("balanced_hex").unwrap();

        // Sub-unit max_integrity (0.5 / 0.5) preserves exact 1.0 integrity fraction and 0-damage does not trigger deflect.
        let mut tiny = ShieldVolume::new(1, Vec3::ZERO, 5.0, 0.5);
        let r_zero = tiny.absorb_typed_hit(kinetic_spec, DamageKind::KineticAp, 60.0, 0.0);
        assert!(!r_zero.absorbed && !r_zero.deflected && !r_zero.sanitized);
        assert!((r_zero.remaining_integrity_frac - 1.0).abs() < 1e-5);

        // Fatal blow on 1-HP Kinetic Deflector overloads cleanly and clears `deflected`.
        let mut low = ShieldVolume::new(1, Vec3::ZERO, 5.0, 100.0);
        low.integrity = 1.0;
        let r_fatal = low.absorb_typed_hit(kinetic_spec, DamageKind::KineticAp, 60.0, 500.0);
        assert!(r_fatal.overloaded && !r_fatal.deflected);

        // f32::MAX * 2.5x EMP overflow is sanitized without leaking f32::INFINITY.
        let mut ovf = ShieldVolume::new(1, Vec3::ZERO, 5.0, 500.0);
        let r_ovf = ovf.absorb_typed_hit(hex_spec, DamageKind::EmpPulse, 0.0, f32::MAX);
        assert!(r_ovf.sanitized && r_ovf.damage_applied.is_finite() && r_ovf.overloaded);

        // step() ignores negative / NaN dt cleanly.
        let before = tiny.integrity;
        tiny.step(f32::NAN);
        tiny.step(-5.0);
        assert_eq!(tiny.integrity, before);
    }
}
