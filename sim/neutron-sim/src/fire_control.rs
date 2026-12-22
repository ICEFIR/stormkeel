//! Radar Detection, Stealth RCS, ECM Jamming, AP/APHE/HE/HE-VT Close/Timed Cannon Fuses,
//! and Exact Quartic Moving-Target Ballistic Fire-Control Solver (`< 1 us` deterministic Rust math).
//!
//! Solves exact gravity drop, muzzle velocity, moving-ship momentum inheritance,
//! low-arc direct vs. high-arc plunging solutions (via analytical cubic-derivative monotonic bracketing),
//! and fuse arming / proximity detonation!

use glam::Vec3;

use crate::balance::ShellSpec;

/// Selectable artillery & flak fuse modes (`config/balance/munitions.toml`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum FuseKind {
    ImpactInstant = 0,
    BaseDelayAphe = 1,
    ProximityCloseFuse = 2,
    RadarTimedAirburst = 3,
}

impl FuseKind {
    pub fn from_u8(v: u8) -> Option<Self> {
        match v {
            0 => Some(Self::ImpactInstant),
            1 => Some(Self::BaseDelayAphe),
            2 => Some(Self::ProximityCloseFuse),
            3 => Some(Self::RadarTimedAirburst),
            _ => None,
        }
    }

    pub fn from_key(key: &str) -> Option<Self> {
        match key {
            "impact_instant" => Some(Self::ImpactInstant),
            "base_delay_aphe" => Some(Self::BaseDelayAphe),
            "proximity_close_fuse" => Some(Self::ProximityCloseFuse),
            "radar_timed_airburst" => Some(Self::RadarTimedAirburst),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum FuseOutcome {
    NotTriggered = 0,
    DetonatedExterior = 1,
    /// APHE punched through outer armor >= arming_thickness_mm and burst inside the citadel!
    ApheInternalCitadelBurst = 2,
    /// APHE struck armor thinner than arming_thickness_mm and over-penetrated without fusing!
    ApheOverPenetrated = 3,
    /// Close-Fuse / Timed Flak airbursted within proximity radius of target!
    ProximityAirburst = 4,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct FuseEvalResult {
    pub outcome: FuseOutcome,
    pub total_damage: f32,
    pub internal_blast_damage: f32,
    pub sanitized: bool,
}

fn finalize_fuse_output(
    outcome: FuseOutcome,
    total_damage: f32,
    internal_blast_damage: f32,
) -> FuseEvalResult {
    if !total_damage.is_finite() || !internal_blast_damage.is_finite() {
        FuseEvalResult {
            outcome: FuseOutcome::NotTriggered,
            total_damage: 0.0,
            internal_blast_damage: 0.0,
            sanitized: true,
        }
    } else {
        FuseEvalResult {
            outcome,
            total_damage: total_damage.max(0.0),
            internal_blast_damage: internal_blast_damage.max(0.0),
            sanitized: false,
        }
    }
}

/// Evaluate shell fuse behavior (AP, APHE Base-Fuse arming/over-pen, HE Contact, HE-VT Close Fuse, Radar-Timed Flak).
pub fn evaluate_shell_fuse(
    shell: &ShellSpec,
    base_damage: f32,
    struck_thickness_mm: f32,
    closest_approach_m: f32,
    elapsed_flight_sec: f32,
    programmed_fuse_sec: f32,
) -> FuseEvalResult {
    if !(base_damage.is_finite()
        && struck_thickness_mm.is_finite()
        && closest_approach_m.is_finite()
        && elapsed_flight_sec.is_finite()
        && programmed_fuse_sec.is_finite())
        || base_damage < 0.0
        || struck_thickness_mm < 0.0
        || closest_approach_m < 0.0
        || elapsed_flight_sec < 0.0
        || programmed_fuse_sec < 0.0
    {
        return FuseEvalResult {
            outcome: FuseOutcome::NotTriggered,
            total_damage: 0.0,
            internal_blast_damage: 0.0,
            sanitized: true,
        };
    }
    let Some(fuse) = FuseKind::from_key(&shell.fuse_kind) else {
        return FuseEvalResult {
            outcome: FuseOutcome::NotTriggered,
            total_damage: 0.0,
            internal_blast_damage: 0.0,
            sanitized: true,
        };
    };

    match fuse {
        FuseKind::ImpactInstant => {
            if closest_approach_m <= 1.2 {
                let internal = base_damage * shell.burst_damage_mult * 0.25;
                finalize_fuse_output(FuseOutcome::DetonatedExterior, base_damage, internal)
            } else {
                finalize_fuse_output(FuseOutcome::NotTriggered, 0.0, 0.0)
            }
        }
        FuseKind::BaseDelayAphe => {
            if closest_approach_m > 1.2 {
                return finalize_fuse_output(FuseOutcome::NotTriggered, 0.0, 0.0);
            }
            if struck_thickness_mm >= shell.arming_thickness_mm {
                let internal = base_damage * shell.burst_damage_mult;
                let total = base_damage * 0.65 + internal;
                finalize_fuse_output(FuseOutcome::ApheInternalCitadelBurst, total, internal)
            } else {
                finalize_fuse_output(FuseOutcome::ApheOverPenetrated, base_damage * 0.35, 0.0)
            }
        }
        FuseKind::ProximityCloseFuse => {
            if shell.proximity_radius_m > 0.0 && closest_approach_m <= shell.proximity_radius_m {
                let falloff =
                    (1.0 - (closest_approach_m / shell.proximity_radius_m) * 0.65).clamp(0.25, 1.0);
                // Honor configured `burst_damage_mult` verbatim (e.g. `emp_canister = 0.25`).
                let burst_scale = if shell.burst_damage_mult > 0.0 {
                    shell.burst_damage_mult
                } else {
                    1.0
                };
                let dmg = base_damage * burst_scale * falloff;
                finalize_fuse_output(FuseOutcome::ProximityAirburst, dmg, 0.0)
            } else {
                finalize_fuse_output(FuseOutcome::NotTriggered, 0.0, 0.0)
            }
        }
        FuseKind::RadarTimedAirburst => {
            // Require a valid positive programmed fuse time so unprogrammed shells (0.0s) don't burst at the muzzle.
            if programmed_fuse_sec <= 0.0 {
                return finalize_fuse_output(FuseOutcome::NotTriggered, 0.0, 0.0);
            }
            let timing_err = (elapsed_flight_sec - programmed_fuse_sec).abs();
            let r = shell.proximity_radius_m.max(4.0);
            if timing_err <= 0.12 && closest_approach_m <= r {
                let falloff = (1.0 - (closest_approach_m / r) * 0.60).clamp(0.25, 1.0);
                let burst_scale = if shell.burst_damage_mult > 0.0 {
                    shell.burst_damage_mult
                } else {
                    1.0
                };
                let dmg = base_damage * burst_scale * falloff;
                finalize_fuse_output(FuseOutcome::ProximityAirburst, dmg, 0.0)
            } else {
                finalize_fuse_output(FuseOutcome::NotTriggered, 0.0, 0.0)
            }
        }
    }
}

/// Radar detection & lock-quality calculation factoring target RCS (forest-fae stealth!) and ECM/chaff jamming.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct RadarLockResult {
    pub detected: bool,
    /// `0.0` = no lock, `1.0` = crisp fire-control lock (minimizes gun dispersion & programs timed fuses).
    pub lock_quality: f32,
    pub effective_range_m: f32,
    pub angular_dispersion_deg: f32,
}

pub fn evaluate_radar_lock(
    radar_base_range_m: f32,
    distance_m: f32,
    target_rcs: f32,
    ecm_jamming: f32,
) -> RadarLockResult {
    if !(radar_base_range_m.is_finite()
        && distance_m.is_finite()
        && target_rcs.is_finite()
        && ecm_jamming.is_finite())
        || radar_base_range_m <= 0.0
        || distance_m < 0.0
    {
        return RadarLockResult {
            detected: false,
            lock_quality: 0.0,
            effective_range_m: 0.0,
            angular_dispersion_deg: 6.0,
        };
    }
    // Detection range scales with RCS^0.35 (smooth stealth curve), attenuated by active ECM / Spore Chaff.
    let rcs_scale = target_rcs.clamp(0.15, 4.0).powf(0.35);
    let ecm_scale = (1.0 - ecm_jamming.clamp(0.0, 0.85)).clamp(0.15, 1.0);
    let effective_range = radar_base_range_m * rcs_scale * ecm_scale;
    if !effective_range.is_finite() || effective_range <= 0.0 {
        return RadarLockResult {
            detected: false,
            lock_quality: 0.0,
            effective_range_m: 0.0,
            angular_dispersion_deg: 6.0,
        };
    }
    if distance_m > effective_range {
        return RadarLockResult {
            detected: false,
            lock_quality: 0.0,
            effective_range_m: effective_range,
            angular_dispersion_deg: 5.5,
        };
    }
    let ratio = (distance_m / effective_range.max(1e-6)).clamp(0.0, 1.0);
    let lock_quality = ((1.0 - ratio * 0.65) * ecm_scale).clamp(0.10, 1.0);
    let angular_dispersion_deg = 0.20 + (1.0 - lock_quality) * 2.8;
    RadarLockResult {
        detected: true,
        lock_quality,
        effective_range_m: effective_range,
        angular_dispersion_deg,
    }
}

/// Counterplay resolver for continuous Energy & Spell-Prism Beams:
/// - **Refractive Mist / Spore / Steam Curtains (`mist_density`):** scatters beam power by up to `-70%`.
/// - **Focal Range Attenuation:** loses intensity smoothly past `optimal_focal_range_m`.
/// - **Thermal Dwell Ramp:** sustained focus ramps `1.0x -> 1.85x` over `3.0s`; rolling the hull resets dwell to `0`.
/// - **Mirror / Prism Reflection:** oblique angles (`>= 42 deg`) reflect energy off crystal shields & ceramic plates.
#[derive(Debug, Clone, Copy)]
pub struct BeamCounterplayInput {
    pub base_dps: f32,
    pub distance_m: f32,
    pub optimal_focal_range_m: f32,
    pub mist_density: f32,
    pub continuous_dwell_seconds: f32,
    pub impact_angle_deg: f32,
    pub surface_reflectivity: f32,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct BeamCounterplayResult {
    pub effective_dps: f32,
    pub reflected_dps: f32,
    pub mist_attenuation_frac: f32,
    pub dwell_multiplier: f32,
    pub sanitized: bool,
}

pub fn evaluate_beam_counterplay(input: BeamCounterplayInput) -> BeamCounterplayResult {
    if !(input.base_dps.is_finite()
        && input.distance_m.is_finite()
        && input.optimal_focal_range_m.is_finite()
        && input.mist_density.is_finite()
        && input.continuous_dwell_seconds.is_finite()
        && input.impact_angle_deg.is_finite()
        && input.surface_reflectivity.is_finite())
        || input.base_dps < 0.0
        || input.distance_m < 0.0
        || input.optimal_focal_range_m <= 0.0
    {
        return BeamCounterplayResult {
            effective_dps: 0.0,
            reflected_dps: 0.0,
            mist_attenuation_frac: 0.0,
            dwell_multiplier: 1.0,
            sanitized: true,
        };
    }

    let range_ratio = input.distance_m / input.optimal_focal_range_m.max(1.0);
    let focal_scale = if range_ratio <= 1.0 {
        1.0
    } else {
        (1.0 / (range_ratio * range_ratio)).clamp(0.12, 1.0)
    };

    let mist = input.mist_density.clamp(0.0, 1.0);
    let mist_attenuation_frac = 0.70 * mist;
    let mist_scale = 1.0 - mist_attenuation_frac;

    let dwell = input.continuous_dwell_seconds.clamp(0.0, 6.0);
    let dwell_multiplier = 1.0 + 0.85 * (dwell / 3.0).clamp(0.0, 1.0);

    let angle = input.impact_angle_deg.clamp(0.0, 89.0);
    let refl = input.surface_reflectivity.clamp(0.0, 0.85);
    let reflect_frac = if angle >= 42.0 {
        let oblique = ((angle - 42.0) / 42.0).clamp(0.0, 1.0);
        (refl * (0.45 + 0.55 * oblique)).clamp(0.0, 0.85)
    } else {
        refl * 0.20
    };

    let incident = input.base_dps * focal_scale * mist_scale * dwell_multiplier;
    if !incident.is_finite() {
        return BeamCounterplayResult {
            effective_dps: 0.0,
            reflected_dps: 0.0,
            mist_attenuation_frac,
            dwell_multiplier,
            sanitized: true,
        };
    }
    let reflected_dps = incident * reflect_frac;
    let effective_dps = (incident - reflected_dps).max(0.0);

    BeamCounterplayResult {
        effective_dps,
        reflected_dps,
        mist_attenuation_frac,
        dwell_multiplier,
        sanitized: false,
    }
}

/// Hard-kill mid-air interception for slow, ultra-heavy artillery shells (`>= 300mm`, `<= 240 m/s`)
/// shot down by Point-Defense Prism Beams or Radar-Timed Flak before striking the citadel.
/// Hyper-velocity railguns (`> 260 m/s`) and small shells cannot be intercepted mid-air.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct ShellInterceptResult {
    pub intercepted_midair: bool,
    pub residual_splash_damage: f32,
    pub intercept_probability: f32,
    pub sanitized: bool,
}

pub fn evaluate_shell_interception(
    caliber_mm: f32,
    shell_speed_mps: f32,
    base_damage: f32,
    pd_tracking_power: f32,
    radar_lock_quality: f32,
) -> ShellInterceptResult {
    if !(caliber_mm.is_finite()
        && shell_speed_mps.is_finite()
        && base_damage.is_finite()
        && pd_tracking_power.is_finite()
        && radar_lock_quality.is_finite())
        || caliber_mm < 0.0
        || shell_speed_mps <= 0.0
        || base_damage < 0.0
    {
        return ShellInterceptResult {
            intercepted_midair: false,
            residual_splash_damage: 0.0,
            intercept_probability: 0.0,
            sanitized: true,
        };
    }

    if caliber_mm < 300.0 || shell_speed_mps > 240.0 {
        return ShellInterceptResult {
            intercepted_midair: false,
            residual_splash_damage: base_damage,
            intercept_probability: 0.0,
            sanitized: false,
        };
    }

    let size_bonus = ((caliber_mm - 250.0) / 550.0).clamp(0.15, 1.0);
    let speed_factor = (1.0 - ((shell_speed_mps - 80.0) / 180.0).clamp(0.0, 0.85)).clamp(0.15, 1.0);
    let prob = (pd_tracking_power.clamp(0.0, 1.0)
        * radar_lock_quality.clamp(0.0, 1.0)
        * size_bonus
        * speed_factor)
        .clamp(0.0, 0.78);
    let intercepted = prob >= 0.35;
    let residual = if intercepted {
        base_damage * 0.25
    } else {
        base_damage
    };
    ShellInterceptResult {
        intercepted_midair: intercepted,
        residual_splash_damage: residual,
        intercept_probability: prob,
        sanitized: false,
    }
}

/// Ballistic Fire-Control Intercept Solution (exact gravity drop + moving shooter/target lead!).
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct BallisticSolution {
    pub solvable: bool,
    /// Turret horizontal bearing in radians (`atan2(dx, dz)`).
    pub yaw_rad: f32,
    /// Turret barrel elevation pitch in radians (`+` = upward).
    pub pitch_rad: f32,
    /// Exact time of flight in seconds (directly programs Radar-Timed Flak & Close Fuses!).
    pub flight_time_sec: f32,
    /// Unit world-space firing direction vector (pre-momentum).
    pub aim_dir: Vec3,
    /// Predicted 3D intercept coordinate.
    pub intercept_pos: Vec3,
    pub sanitized: bool,
}

/// Analytically find all real roots of the cubic `a*t^3 + b*t^2 + c*t + d = 0` (`a > 0`)
/// using depressed-cubic Cardano / trigonometric formulas in `f64`.
fn solve_cubic_real(a: f64, b: f64, c: f64, d: f64) -> ([f64; 3], usize) {
    let mut out = [0.0_f64; 3];
    if a.abs() < 1e-14 {
        return (out, 0);
    }
    let p_norm = b / a;
    let q_norm = c / a;
    let r_norm = d / a;

    let shift = p_norm / 3.0;
    let p = q_norm - p_norm * p_norm / 3.0;
    let q = (2.0 * p_norm * p_norm * p_norm) / 27.0 - (p_norm * q_norm) / 3.0 + r_norm;
    let disc = (q * 0.5) * (q * 0.5) + (p / 3.0) * (p / 3.0) * (p / 3.0);

    if disc > 1e-14 {
        let sd = disc.sqrt();
        let u = (-q * 0.5 + sd).cbrt();
        let v = (-q * 0.5 - sd).cbrt();
        out[0] = u + v - shift;
        (out, 1)
    } else if disc < -1e-14 {
        let r = (-p / 3.0).max(0.0).sqrt();
        let cos_phi = (-q / (2.0 * r * r * r)).clamp(-1.0, 1.0);
        let phi = cos_phi.acos();
        for k in 0..3 {
            out[k] = 2.0 * r * ((phi + 2.0 * std::f64::consts::PI * (k as f64)) / 3.0).cos() - shift;
        }
        (out, 3)
    } else {
        // Repeated root(s)
        let u = (-q * 0.5).cbrt();
        out[0] = 2.0 * u - shift;
        out[1] = -u - shift;
        (out, 2)
    }
}

/// Solve exact ballistic intercept for a moving shooter and moving target under constant gravity `gravity_mps2 >= 0`.
/// Uses the exact quartic flight-time equation `||p_rel + v_rel*t + 0.5*g*t^2*Y||^2 - (v*t)^2 = 0` in `f64`
/// bracketed by the exact analytical roots of `P'(t) = 0` so both low-arc direct naval fire, high-arc plunging
/// deck fire, closely-spaced root pairs, and exact max-range tangent shots are solved cleanly with zero missed roots.
#[allow(clippy::too_many_arguments)]
pub fn solve_ballistic_intercept(
    shooter_pos: Vec3,
    shooter_vel: Vec3,
    target_pos: Vec3,
    target_vel: Vec3,
    muzzle_speed_mps: f32,
    gravity_mps2: f32,
    high_arc: bool,
) -> BallisticSolution {
    let unsolvable = |sanitized: bool| BallisticSolution {
        solvable: false,
        yaw_rad: 0.0,
        pitch_rad: 0.0,
        flight_time_sec: 0.0,
        aim_dir: Vec3::ZERO,
        intercept_pos: Vec3::ZERO,
        sanitized,
    };

    if !(shooter_pos.is_finite()
        && shooter_vel.is_finite()
        && target_pos.is_finite()
        && target_vel.is_finite()
        && muzzle_speed_mps.is_finite()
        && gravity_mps2.is_finite())
        || muzzle_speed_mps <= 1.0
        || gravity_mps2 < 0.0
    {
        return unsolvable(true);
    }

    // Perform all relative subtractions and magnitudes in f64 to avoid f32 overflow/precision loss.
    let px = target_pos.x as f64 - shooter_pos.x as f64;
    let py = target_pos.y as f64 - shooter_pos.y as f64;
    let pz = target_pos.z as f64 - shooter_pos.z as f64;
    let vx = target_vel.x as f64 - shooter_vel.x as f64;
    let vy = target_vel.y as f64 - shooter_vel.y as f64;
    let vz = target_vel.z as f64 - shooter_vel.z as f64;
    let v = muzzle_speed_mps as f64;
    let g = gravity_mps2 as f64;

    // P(t) = (0.25*g^2)*t^4 + (g*vy)*t^3 + (vx^2+vy^2+vz^2 + g*py - v^2)*t^2 + 2*(p·rv)*t + ||p||^2 = 0
    let c4 = 0.25 * g * g;
    let c3 = g * vy;
    let rv_sq = vx * vx + vy * vy + vz * vz;
    let c2 = rv_sq + g * py - v * v;
    let c1 = 2.0 * (px * vx + py * vy + pz * vz);
    let c0 = px * px + py * py + pz * pz;

    if !(c4.is_finite() && c3.is_finite() && c2.is_finite() && c1.is_finite() && c0.is_finite()) {
        return unsolvable(true);
    }
    if c0 < 1e-8 {
        return unsolvable(false);
    }

    let eval_p = |t: f64| -> f64 { (((c4 * t + c3) * t + c2) * t + c1) * t + c0 };

    let mut roots = [0.0_f64; 4];
    let mut root_count = 0usize;
    let mut push_root = |r: f64| {
        if r.is_finite() && r > 1e-6 && root_count < 4 {
            for &existing in &roots[..root_count] {
                if (existing - r).abs() < 1e-4 {
                    return;
                }
            }
            roots[root_count] = r;
            root_count += 1;
        }
    };

    if g < 1e-6 {
        // Cancellation-free Citardauq quadratic formula for c2*t^2 + c1*t + c0 = 0
        if c2.abs() < 1e-12 {
            if c1 < -1e-12 {
                push_root(-c0 / c1);
            }
        } else {
            let disc = c1 * c1 - 4.0 * c2 * c0;
            if disc >= 0.0 {
                let sd = disc.sqrt();
                let q = -0.5 * (c1 + sd.copysign(c1));
                if q.abs() > 1e-14 {
                    push_root(q / c2);
                    push_root(c0 / q);
                } else {
                    push_root((-c1 - sd) / (2.0 * c2));
                    push_root((-c1 + sd) / (2.0 * c2));
                }
            }
        }
    } else {
        // Exact analytical critical points of P'(t) = 4*c4*t^3 + 3*c3*t^2 + 2*c2*t + c1 = 0
        // partition [0, max_t] into strictly monotonic sub-intervals (at most 4), catching ALL roots including tangent double roots!
        let rv_len = rv_sq.sqrt();
        let max_t = ((2.0 * (v + rv_len) / g) + (c0.sqrt() / v) + 6.0).clamp(1.0, 120.0);
        let (crit, crit_n) = solve_cubic_real(4.0 * c4, 3.0 * c3, 2.0 * c2, c1);

        let mut pts = [0.0_f64; 5];
        let mut pt_n = 0usize;
        pts[pt_n] = 0.0;
        pt_n += 1;
        for &cr in &crit[..crit_n] {
            if cr.is_finite() && cr > 1e-7 && cr < max_t {
                pts[pt_n] = cr;
                pt_n += 1;
            }
        }
        pts[pt_n] = max_t;
        pt_n += 1;
        pts[..pt_n].sort_by(|a, b| a.total_cmp(b));

        // First check tangent / near-zero local minima at interior critical points!
        for &cr in &pts[1..pt_n - 1] {
            let val = eval_p(cr);
            let scale = c0 + c4 * cr * cr * cr * cr + 1.0;
            if val.abs() <= 1e-6 * scale {
                push_root(cr);
            }
        }

        // Bisect every strictly monotonic interval with an opposite-sign crossing.
        for w in 0..(pt_n - 1) {
            let mut lo = pts[w];
            let mut hi = pts[w + 1];
            if hi - lo < 1e-9 {
                continue;
            }
            let mut f_lo = eval_p(lo);
            let f_hi = eval_p(hi);
            if f_lo == 0.0 {
                push_root(lo);
                continue;
            }
            if f_hi == 0.0 {
                push_root(hi);
                continue;
            }
            if (f_lo < 0.0) != (f_hi < 0.0) {
                for _ in 0..48 {
                    let mid = 0.5 * (lo + hi);
                    let f_mid = eval_p(mid);
                    if (f_lo < 0.0) == (f_mid < 0.0) {
                        lo = mid;
                        f_lo = f_mid;
                    } else {
                        hi = mid;
                    }
                }
                push_root(0.5 * (lo + hi));
            }
        }
    }

    if root_count == 0 {
        return unsolvable(false);
    }

    roots[..root_count].sort_by(|a, b| a.total_cmp(b));
    let t = if high_arc {
        roots[root_count - 1]
    } else {
        roots[0]
    };

    let inv_vt = 1.0 / (v * t);
    let aim = Vec3::new(
        ((px + vx * t) * inv_vt) as f32,
        ((py + vy * t + 0.5 * g * t * t) * inv_vt) as f32,
        ((pz + vz * t) * inv_vt) as f32,
    )
    .normalize_or_zero();

    let t32 = t as f32;
    let intercept_pos = Vec3::new(
        (target_pos.x as f64 + target_vel.x as f64 * t) as f32,
        (target_pos.y as f64 + target_vel.y as f64 * t) as f32,
        (target_pos.z as f64 + target_vel.z as f64 * t) as f32,
    );

    if !t32.is_finite()
        || t32 <= 0.0
        || !aim.is_finite()
        || aim.length_squared() < 0.5
        || !intercept_pos.is_finite()
    {
        return unsolvable(true);
    }

    let pitch_rad = aim.y.clamp(-1.0, 1.0).asin();
    let yaw_rad = aim.x.atan2(aim.z);

    BallisticSolution {
        solvable: true,
        yaw_rad,
        pitch_rad,
        flight_time_sec: t32,
        aim_dir: aim,
        intercept_pos,
        sanitized: false,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::balance::BalanceConfig;

    #[test]
    fn ballistic_fire_control_hits_moving_target_under_gravity_both_low_and_high_arc() {
        let shooter_pos = Vec3::new(0.0, 120.0, 0.0);
        let shooter_vel = Vec3::new(8.0, 0.0, -4.0);
        let target_pos = Vec3::new(220.0, 145.0, 90.0);
        let target_vel = Vec3::new(-12.0, 2.5, 18.0);
        let muzzle_speed = 95.0;
        let g = 9.81;

        for high_arc in [false, true] {
            let sol = solve_ballistic_intercept(
                shooter_pos,
                shooter_vel,
                target_pos,
                target_vel,
                muzzle_speed,
                g,
                high_arc,
            );
            assert!(sol.solvable, "expected valid solution for high_arc={high_arc}");
            let t = sol.flight_time_sec;
            let shell_v0 = shooter_vel + sol.aim_dir * muzzle_speed;
            let shell_at_t = shooter_pos + shell_v0 * t - Vec3::new(0.0, 0.5 * g * t * t, 0.0);
            let target_at_t = target_pos + target_vel * t;
            let miss_err = shell_at_t.distance(target_at_t);
            assert!(
                miss_err < 0.01,
                "fire-control miss error {miss_err}m too high (high_arc={high_arc}, t={t:.2}s)"
            );
        }
    }

    #[test]
    fn ballistic_solver_handles_exact_max_range_tangent_zero_gravity_out_of_range_and_overflow() {
        // Exact max-range tangent root: v=95, g=9.81 -> r_max = v^2 / g = 919.9796m at 45 degrees!
        let r_max = (95.0_f64 * 95.0_f64 / 9.81_f64) as f32;
        let tangent = solve_ballistic_intercept(
            Vec3::ZERO,
            Vec3::ZERO,
            Vec3::new(r_max, 0.0, 0.0),
            Vec3::ZERO,
            95.0,
            9.81,
            false,
        );
        assert!(tangent.solvable, "exact max-range 45-degree tangent shot must be solvable");
        assert!((tangent.pitch_rad.to_degrees() - 45.0).abs() < 0.5);

        // Out-of-range target returns solvable=false cleanly.
        let oob = solve_ballistic_intercept(
            Vec3::ZERO,
            Vec3::ZERO,
            Vec3::new(r_max * 1.5, 0.0, 0.0),
            Vec3::ZERO,
            95.0,
            9.81,
            false,
        );
        assert!(!oob.solvable && !oob.sanitized);

        // Zero-gravity railgun lead when ||rv|| == v (c2 == 0 edge case, Citardauq stability).
        let rail = solve_ballistic_intercept(
            Vec3::ZERO,
            Vec3::ZERO,
            Vec3::new(100.0, 0.0, 0.0),
            Vec3::new(-100.0, 0.0, 0.0),
            100.0,
            0.0,
            false,
        );
        assert!(rail.solvable);
        assert!((rail.flight_time_sec - 0.5).abs() < 0.005);

        // Huge finite identical velocities (2.5e38, t=2.0 -> 5e38 > f32::MAX) causing intercept_pos overflow must sanitize cleanly.
        let ovf = solve_ballistic_intercept(
            Vec3::ZERO,
            Vec3::new(2.5e38, 0.0, 0.0),
            Vec3::new(200.0, 0.0, 0.0),
            Vec3::new(2.5e38, 0.0, 0.0),
            100.0,
            0.0,
            false,
        );
        assert!(!ovf.solvable && ovf.sanitized);
    }

    #[test]
    fn aphe_base_fuse_arms_on_heavy_steel_overpens_light_hull_and_close_fuse_airbursts() {
        let cfg = BalanceConfig::embedded_default().unwrap();
        let aphe = cfg.find_shell("aphe_base_fuse").unwrap();
        let he = cfg.find_shell("he_shell").unwrap();
        let he_vt = cfg.find_shell("he_vt_proximity").unwrap();
        let flak = cfg.find_shell("flak_airburst").unwrap();
        let emp = cfg.find_shell("emp_canister").unwrap();

        // ImpactInstant contact HE
        let contact = evaluate_shell_fuse(he, 100.0, 100.0, 0.5, 1.0, 0.0);
        assert_eq!(contact.outcome, FuseOutcome::DetonatedExterior);
        assert_eq!(contact.total_damage, 100.0);

        // APHE vs 260mm Runic-Steel (>= 90mm arming) -> internal citadel burst!
        let armed = evaluate_shell_fuse(aphe, 150.0, 260.0, 0.0, 1.5, 1.5);
        assert_eq!(armed.outcome, FuseOutcome::ApheInternalCitadelBurst);
        assert!(armed.internal_blast_damage > 200.0);

        // APHE overflow sanitization (f32::MAX must never leak INFINITY)
        let ovf = evaluate_shell_fuse(aphe, f32::MAX, 260.0, 0.0, 1.5, 1.5);
        assert!(ovf.sanitized && ovf.total_damage == 0.0);

        // APHE vs 50mm light skiff (< 90mm arming) -> over-penetrates without fusing!
        let overpen = evaluate_shell_fuse(aphe, 150.0, 50.0, 0.0, 1.5, 1.5);
        assert_eq!(overpen.outcome, FuseOutcome::ApheOverPenetrated);
        assert_eq!(overpen.internal_blast_damage, 0.0);

        // HE-VT Close Fuse & EMP Canister (honors burst_damage_mult=0.25 without 0.5 floor!)
        let prox = evaluate_shell_fuse(he_vt, 120.0, 0.0, 5.0, 2.0, 0.0);
        assert_eq!(prox.outcome, FuseOutcome::ProximityAirburst);
        assert!(prox.total_damage > 40.0);

        let emp_prox = evaluate_shell_fuse(emp, 100.0, 0.0, 0.0, 1.0, 0.0);
        assert_eq!(emp_prox.outcome, FuseOutcome::ProximityAirburst);
        assert!((emp_prox.total_damage - 25.0).abs() < 0.01);

        // Radar-Timed Flak detonates at programmed flight time, never on unprogrammed 0.0s!
        let unprog = evaluate_shell_fuse(flak, 100.0, 0.0, 1.0, 0.05, 0.0);
        assert_eq!(unprog.outcome, FuseOutcome::NotTriggered);
        let timed = evaluate_shell_fuse(flak, 100.0, 0.0, 4.0, 2.45, 2.50);
        assert_eq!(timed.outcome, FuseOutcome::ProximityAirburst);
    }

    #[test]
    fn radar_lock_respects_fernelis_stealth_rcs_ecm_chaff_and_overflow() {
        let dreadnought = evaluate_radar_lock(350.0, 300.0, 2.0, 0.0);
        assert!(dreadnought.detected && dreadnought.lock_quality > 0.45);

        let stealth_fernelis = evaluate_radar_lock(350.0, 300.0, 0.35, 0.45);
        assert!(!stealth_fernelis.detected);

        let ovf = evaluate_radar_lock(f32::MAX, 100.0, 4.0, 0.0);
        assert!(!ovf.detected && ovf.effective_range_m.is_finite());
    }

    #[test]
    fn beam_counterplay_responds_to_mist_dwell_rolling_and_oblique_reflection() {
        let locked_clear = evaluate_beam_counterplay(BeamCounterplayInput {
            base_dps: 100.0,
            distance_m: 180.0,
            optimal_focal_range_m: 220.0,
            mist_density: 0.0,
            continuous_dwell_seconds: 3.0,
            impact_angle_deg: 10.0,
            surface_reflectivity: 0.10,
        });
        let countered = evaluate_beam_counterplay(BeamCounterplayInput {
            base_dps: 100.0,
            distance_m: 180.0,
            optimal_focal_range_m: 220.0,
            mist_density: 0.85,
            continuous_dwell_seconds: 0.0,
            impact_angle_deg: 65.0,
            surface_reflectivity: 0.75,
        });
        assert!(locked_clear.effective_dps > 170.0, "3s dwell should ramp beam DPS");
        assert!(
            countered.effective_dps < 25.0,
            "Spore mist + hull roll + angled ceramic should slash beam to <25 DPS (got {})",
            countered.effective_dps
        );
        assert!(countered.reflected_dps > 15.0);

        let slow_800 = evaluate_shell_interception(800.0, 120.0, 1000.0, 0.90, 0.90);
        assert!(slow_800.intercepted_midair);
        assert!((slow_800.residual_splash_damage - 250.0).abs() < 0.01);

        let railgun = evaluate_shell_interception(180.0, 450.0, 500.0, 1.0, 1.0);
        assert!(!railgun.intercepted_midair);
        assert_eq!(railgun.residual_splash_damage, 500.0);

        // NaN / overflow inputs must be sanitized cleanly.
        let bad_beam = evaluate_beam_counterplay(BeamCounterplayInput {
            base_dps: f32::MAX,
            distance_m: 100.0,
            optimal_focal_range_m: 200.0,
            mist_density: 0.0,
            continuous_dwell_seconds: 3.0,
            impact_angle_deg: 10.0,
            surface_reflectivity: 0.1,
        });
        assert!(bad_beam.sanitized && bad_beam.effective_dps == 0.0);

        let bad_shell = evaluate_shell_interception(f32::NAN, 120.0, 500.0, 0.9, 0.9);
        assert!(bad_shell.sanitized && bad_shell.residual_splash_damage == 0.0);
    }
}
