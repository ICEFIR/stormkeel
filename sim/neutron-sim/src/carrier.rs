//! Zero-GC Carrier Strike Wings (Interceptors, Torpedo Bombers, Gyro-Bombers) and
//! Dedicated Anti-Air (CIWS Rotary, HE-VT Close-Fuse Flak, SAM Pods, CAP Dogfighting).
//!
//! Strike craft run purely in Rust SoA buffers—NEVER as vanilla Minecraft `Entity` objects (D-007).
//! AA accuracy integrates v0.6.5 radar-lock stealth/ECM physics (`evaluate_radar_lock`) and
//! proximity/timed airburst fuses so AA Destroyers and Cruisers reliably screen Carriers.

use glam::Vec3;
use serde::{Deserialize, Serialize};

use crate::fire_control::evaluate_radar_lock;
use crate::state_hash::{hashed, hashed_as_number, must, sound_in, Fractional, Hashed, Sound, StateHash, PLACE, SECONDS};

pub const MAX_SQUADRONS: usize = 128;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[repr(u8)]
pub enum StrikeCraftKind {
    /// Ilora / CAP high-speed crystal-lance interceptor (low RCS, high evasion, light hull).
    Interceptor = 1,
    /// Solaric armored sky-torpedo strike bomber (high anti-capital punch, moderate armor).
    TorpedoBomber = 2,
    /// Koldrun twin-rotor armored steam-gyro bomber (heavy belly plate, slow, bomb payload).
    GyroBomber = 3,
}

impl StrikeCraftKind {
    pub fn from_u8(v: u8) -> Option<Self> {
        match v {
            1 => Some(Self::Interceptor),
            2 => Some(Self::TorpedoBomber),
            3 => Some(Self::GyroBomber),
            _ => None,
        }
    }

    /// `(hp_per_craft, speed_mps, normalized_rcs, evasion_0_to_1, payload_damage_per_craft)`
    /// `normalized_rcs` uses the same radar scale as `evaluate_radar_lock` (`1.0` = cruiser).
    pub fn profile(self) -> (f32, f32, f32, f32, f32) {
        match self {
            Self::Interceptor => (42.0, 68.0, 0.22, 0.42, 48.0),
            Self::TorpedoBomber => (85.0, 44.0, 0.45, 0.20, 145.0),
            Self::GyroBomber => (115.0, 34.0, 0.62, 0.12, 165.0),
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum AaWeaponKind {
    /// High-ROF quad rotary point-defense CIWS (deadly <= 145 m, drops off fast at range).
    CiwsRotary = 1,
    /// Radar-directed Dual-Purpose Flak / HE-VT proximity airburst (devastates clustered wings 55..=340 m).
    FlakHeVt = 2,
    /// Long-range fleet SAM interceptor battery (100..=480 m, sensitive to heavy ECM).
    SamPod = 3,
    /// Defending carrier CAP fighter interceptors (all-range dogfight interception).
    CapInterceptor = 4,
    /// Ilora hitscan Point-Defense Spell-Prism laser (slices fast interceptors, scattered by mist/spores).
    PrismPdBeam = 5,
    /// Solaric / Corsair EMP Airburst Flak & Arc-Pylons (downs planes intact for salvage).
    EmpArcFlak = 6,
    /// Create + Koldrun Pressurized Honey-Web Flak Mortar (coats wings, halving plane evasion for follow-up AA).
    HoneyWebFlak = 7,
    /// Koldrun Heavy Main-Gun "Beehive" Magma-Tungsten Shrapnel Flak (massive AoE emergency AA).
    BeehiveMainFlak = 8,
}

impl AaWeaponKind {
    pub fn from_u8(v: u8) -> Option<Self> {
        match v {
            1 => Some(Self::CiwsRotary),
            2 => Some(Self::FlakHeVt),
            3 => Some(Self::SamPod),
            4 => Some(Self::CapInterceptor),
            5 => Some(Self::PrismPdBeam),
            6 => Some(Self::EmpArcFlak),
            7 => Some(Self::HoneyWebFlak),
            8 => Some(Self::BeehiveMainFlak),
            _ => None,
        }
    }

    /// `(min_range_m, optimal_range_m, max_range_m, base_dps, aoe_splash_bonus, radar_dependency)`
    pub fn profile(self) -> (f32, f32, f32, f32, f32, f32) {
        match self {
            Self::CiwsRotary => (0.0, 95.0, 160.0, 95.0, 1.0, 0.35),
            Self::FlakHeVt => (35.0, 220.0, 360.0, 82.0, 1.55, 0.70),
            Self::SamPod => (75.0, 340.0, 500.0, 108.0, 1.15, 0.90),
            Self::CapInterceptor => (0.0, 300.0, 650.0, 90.0, 1.10, 0.25),
            Self::PrismPdBeam => (0.0, 180.0, 290.0, 105.0, 1.0, 0.20),
            Self::EmpArcFlak => (30.0, 190.0, 320.0, 74.0, 1.45, 0.55),
            Self::HoneyWebFlak => (20.0, 150.0, 240.0, 38.0, 1.70, 0.30),
            Self::BeehiveMainFlak => (80.0, 260.0, 440.0, 122.0, 1.80, 0.65),
        }
    }
}

#[derive(Debug, Clone, Copy)]
pub struct AaEngagementInput {
    pub craft_kind: StrikeCraftKind,
    pub craft_count: u32,
    pub aa_kind: AaWeaponKind,
    pub range_m: f32,
    pub exposure_seconds: f32,
    pub ecm_jamming: f32,
    pub defender_radar_range_m: f32,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct AaEngagementResult {
    pub craft_destroyed: u32,
    pub craft_surviving: u32,
    /// Craft downed *intact* by EMP Arc-Flak (salvageable wrecks).
    pub craft_disabled_intact: u32,
    /// Remaining evasion multiplier after Honey-Web wing coating (`1.0` normal, `0.50` honey-gummed).
    pub post_evasion_scale: f32,
    pub payload_delivered_frac: f32,
    pub radar_lock_quality: f32,
    pub flak_burst_triggered: bool,
}

/// Deterministic AA engagement resolver: combines radar lock (stealth RCS + ECM jamming),
/// AA range envelope, HE-VT/Beehive/EMP/Honey-Web flak effects, Prism PD mist attenuation,
/// and craft HP/evasion.
pub fn evaluate_aa_engagement(input: AaEngagementInput) -> AaEngagementResult {
    evaluate_aa_engagement_with_env(input, 0.0, 1.0)
}

/// Extended AA engagement supporting optical mist/spore scattering (`mist_density` in `0..=1`)
/// and prior Honey-Web wing-drag debuff (`incoming_evasion_scale` in `0.25..=1.0`).
pub fn evaluate_aa_engagement_with_env(
    input: AaEngagementInput,
    mist_density: f32,
    incoming_evasion_scale: f32,
) -> AaEngagementResult {
    let count = input.craft_count.min(64);
    let mist = if mist_density.is_finite() {
        mist_density.clamp(0.0, 1.0)
    } else {
        0.0
    };
    let ev_scale = if incoming_evasion_scale.is_finite() {
        incoming_evasion_scale.clamp(0.25, 1.0)
    } else {
        1.0
    };
    if count == 0 {
        return AaEngagementResult {
            craft_destroyed: 0,
            craft_surviving: 0,
            craft_disabled_intact: 0,
            post_evasion_scale: ev_scale,
            payload_delivered_frac: 0.0,
            radar_lock_quality: 0.0,
            flak_burst_triggered: false,
        };
    }

    let range_m = if input.range_m.is_finite() {
        input.range_m.max(0.0)
    } else {
        10_000.0
    };
    let exposure_s = if input.exposure_seconds.is_finite() {
        input.exposure_seconds.clamp(0.0, 30.0)
    } else {
        0.0
    };
    let ecm = if input.ecm_jamming.is_finite() {
        input.ecm_jamming.clamp(0.0, 0.95)
    } else {
        0.0
    };
    let radar_range = if input.defender_radar_range_m.is_finite() && input.defender_radar_range_m > 0.0 {
        input.defender_radar_range_m.clamp(50.0, 2000.0)
    } else {
        420.0
    };

    let (hp_per_craft, _speed, rcs_m2, evasion, _payload) = input.craft_kind.profile();
    let (min_r, opt_r, max_r, base_dps, aoe_bonus, radar_dep) = input.aa_kind.profile();

    // Cluster RCS scales mildly with wing count (formation is easier to spot on radar).
    let formation_rcs = (rcs_m2 * (1.0 + 0.14 * (count.saturating_sub(1) as f32))).min(4.0);
    let radar = evaluate_radar_lock(radar_range, range_m.max(1.0), formation_rcs, ecm);

    if range_m < min_r || range_m > max_r || exposure_s <= 0.0 {
        return AaEngagementResult {
            craft_destroyed: 0,
            craft_surviving: count,
            craft_disabled_intact: 0,
            post_evasion_scale: ev_scale,
            payload_delivered_frac: 1.0,
            radar_lock_quality: radar.lock_quality,
            flak_burst_triggered: false,
        };
    }

    // Range envelope curve: 1.0 at optimal range, graceful falloff toward max_r.
    let range_factor = if range_m <= opt_r {
        let span = (opt_r - min_r).max(1.0);
        0.75 + 0.25 * ((range_m - min_r) / span).clamp(0.0, 1.0)
    } else {
        let span = (max_r - opt_r).max(1.0);
        (1.0 - 0.65 * ((range_m - opt_r) / span).clamp(0.0, 1.0)).max(0.15)
    };

    // Tracking factor blends optical/manual baseline with radar lock quality.
    let tracking_factor = ((1.0 - radar_dep) + radar_dep * radar.lock_quality).clamp(0.10, 1.0);

    // Prism PD Beams are scattered heavily by forest-fae pollen mist / Steam Curtains (-68% at full mist).
    let optical_factor = if input.aa_kind == AaWeaponKind::PrismPdBeam {
        (1.0 - 0.68 * mist).clamp(0.25, 1.0)
    } else {
        1.0
    };

    let flak_burst_triggered = matches!(
        input.aa_kind,
        AaWeaponKind::FlakHeVt
            | AaWeaponKind::EmpArcFlak
            | AaWeaponKind::HoneyWebFlak
            | AaWeaponKind::BeehiveMainFlak
    ) && (radar.lock_quality >= 0.20 || input.aa_kind == AaWeaponKind::HoneyWebFlak);

    let base_evasion = evasion * ev_scale;
    let effective_evasion = match input.aa_kind {
        AaWeaponKind::PrismPdBeam => base_evasion * 0.22,
        AaWeaponKind::FlakHeVt | AaWeaponKind::BeehiveMainFlak => base_evasion * 0.45,
        AaWeaponKind::EmpArcFlak | AaWeaponKind::HoneyWebFlak => base_evasion * 0.40,
        AaWeaponKind::CapInterceptor => base_evasion * 0.55,
        AaWeaponKind::SamPod => base_evasion * 0.65,
        AaWeaponKind::CiwsRotary => base_evasion * 0.80,
    };

    let cluster_mult = if count >= 3 && aoe_bonus > 1.0 {
        1.0 + (aoe_bonus - 1.0) * ((count as f32 - 1.0) / 5.0).clamp(0.0, 1.25)
    } else {
        1.0
    };

    let total_aa_damage = base_dps
        * exposure_s
        * range_factor
        * tracking_factor
        * optical_factor
        * (1.0 - effective_evasion)
        * cluster_mult;
    let total_aa_damage = if total_aa_damage.is_finite() {
        total_aa_damage.max(0.0)
    } else {
        0.0
    };

    let downed = ((total_aa_damage / hp_per_craft).floor() as u32).min(count);
    let surviving = count - downed;
    let disabled_intact = if input.aa_kind == AaWeaponKind::EmpArcFlak {
        downed
    } else {
        0
    };
    let post_evasion_scale = if input.aa_kind == AaWeaponKind::HoneyWebFlak && surviving > 0 {
        (ev_scale * 0.50).max(0.25)
    } else {
        ev_scale
    };

    // Surviving planes under heavy flak or honey-web drag suffer attack dispersion.
    let suppression = if input.aa_kind == AaWeaponKind::HoneyWebFlak {
        0.78
    } else if flak_burst_triggered && downed > 0 {
        0.85
    } else {
        1.0
    };
    let payload_delivered_frac = ((surviving as f32 / count as f32) * suppression).clamp(0.0, 1.0);

    AaEngagementResult {
        craft_destroyed: downed,
        craft_surviving: surviving,
        craft_disabled_intact: disabled_intact,
        post_evasion_scale,
        payload_delivered_frac,
        radar_lock_quality: radar.lock_quality,
        flak_burst_triggered,
    }
}

/// Resolve an Outer -> Mid -> Inner multi-ring AA gauntlet (e.g., SAM -> Honey-Web + Flak -> CIWS),
/// propagating surviving craft count and sticky Honey-Web wing-drag debuffs across rings.
pub fn evaluate_multi_ring_aa(
    craft_kind: StrikeCraftKind,
    initial_count: u32,
    rings: &[(AaWeaponKind, f32, f32)],
    ecm_jamming: f32,
    mist_density: f32,
    defender_radar_range_m: f32,
) -> AaEngagementResult {
    let mut surviving = initial_count.min(64);
    let mut total_destroyed = 0u32;
    let mut total_intact = 0u32;
    let mut ev_scale = 1.0_f32;
    let mut max_lock = 0.0_f32;
    let mut any_flak = false;

    for &(aa_kind, range_m, exposure_s) in rings {
        if surviving == 0 {
            break;
        }
        let r = evaluate_aa_engagement_with_env(
            AaEngagementInput {
                craft_kind,
                craft_count: surviving,
                aa_kind,
                range_m,
                exposure_seconds: exposure_s,
                ecm_jamming,
                defender_radar_range_m,
            },
            mist_density,
            ev_scale,
        );
        total_destroyed += r.craft_destroyed;
        total_intact += r.craft_disabled_intact;
        surviving = r.craft_surviving;
        ev_scale = r.post_evasion_scale;
        max_lock = max_lock.max(r.radar_lock_quality);
        any_flak |= r.flak_burst_triggered;
    }

    let payload_frac = if initial_count > 0 {
        (surviving as f32 / initial_count.min(64) as f32).clamp(0.0, 1.0)
    } else {
        0.0
    };
    AaEngagementResult {
        craft_destroyed: total_destroyed,
        craft_surviving: surviving,
        craft_disabled_intact: total_intact,
        post_evasion_scale: ev_scale,
        payload_delivered_frac: payload_frac,
        radar_lock_quality: max_lock,
        flak_burst_triggered: any_flak,
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[repr(u8)]
pub enum SquadronPhase {
    Outbound = 0,
    AttackRun = 1,
    Returning = 2,
    Destroyed = 3,
}

hashed_as_number!(StrikeCraftKind, SquadronPhase);

#[derive(Debug, Clone, Copy)]
pub struct SquadronUpdate {
    pub slot: u32,
    pub kind: StrikeCraftKind,
    pub phase: SquadronPhase,
    pub craft_alive: u32,
    pub pos: Vec3,
    pub payload_delivered: f32,
}

/// Zero-GC SoA Strike Squadron bank managed inside `SimWorld`.
#[derive(Debug, Serialize, Deserialize)]
pub struct StrikeSquadronBank {
    #[serde(with = "crate::snapshot::array")]
    pub active: [bool; MAX_SQUADRONS],
    #[serde(with = "crate::snapshot::array")]
    pub kind: [StrikeCraftKind; MAX_SQUADRONS],
    #[serde(with = "crate::snapshot::array")]
    pub phase: [SquadronPhase; MAX_SQUADRONS],
    #[serde(with = "crate::snapshot::array")]
    pub carrier_sub_level: [u64; MAX_SQUADRONS],
    #[serde(with = "crate::snapshot::array")]
    pub craft_alive: [u32; MAX_SQUADRONS],
    #[serde(with = "crate::snapshot::array")]
    pub pos: [Vec3; MAX_SQUADRONS],
    #[serde(with = "crate::snapshot::array")]
    pub home_pos: [Vec3; MAX_SQUADRONS],
    #[serde(with = "crate::snapshot::array")]
    pub target_pos: [Vec3; MAX_SQUADRONS],
    #[serde(with = "crate::snapshot::array")]
    pub fuel_remaining: [f32; MAX_SQUADRONS],
    pub active_count: u32,
}

/// The fields of one squadron that count.
struct Squadron {
    kind: StrikeCraftKind,
    phase: SquadronPhase,
    carrier_sub_level: u64,
    craft_alive: u32,
    pos: Vec3,
    home_pos: Vec3,
    target_pos: Vec3,
    fuel_remaining: f32,
}

hashed!(Squadron {
    kind, phase, carrier_sub_level, craft_alive, pos in PLACE, home_pos in PLACE, target_pos in PLACE, fuel_remaining in SECONDS,
});

impl StrikeSquadronBank {
    fn at(&self, i: usize) -> Squadron {
        let Self { active: _, kind, phase, carrier_sub_level, craft_alive, pos, home_pos, target_pos, fuel_remaining, active_count: _ } = self;
        Squadron {
            kind: kind[i],
            phase: phase[i],
            carrier_sub_level: carrier_sub_level[i],
            craft_alive: craft_alive[i],
            pos: pos[i],
            home_pos: home_pos[i],
            target_pos: target_pos[i],
            fuel_remaining: fuel_remaining[i],
        }
    }
}

impl Hashed for StrikeSquadronBank {
    /// A free slot counts as free only: the rest is what its last squadron left, and the next overwrites it.
    fn add_to(&self, hash: &mut StateHash) {
        (&self.active, self.active_count).add_to(hash);
        for i in (0..MAX_SQUADRONS).filter(|&i| self.active[i]) {
            self.at(i).add_to(hash);
        }
    }
}

impl Sound for StrikeSquadronBank {
    fn sound(&self) -> Result<(), String> {
        let used = self.active.iter().filter(|a| **a).count();
        must(used == self.active_count as usize, || format!("{used} are flying, but {} are counted", self.active_count))?;
        (0..MAX_SQUADRONS).filter(|&i| self.active[i]).try_for_each(|i| sound_in(i, &self.at(i)))
    }

    #[cfg(test)]
    fn numbers(&mut self, see: &mut crate::state_hash::See) {
        for i in (0..MAX_SQUADRONS).filter(|&i| self.active[i]).collect::<Vec<_>>() {
            let mut one = self.at(i);
            one.numbers(see);
            (self.pos[i], self.home_pos[i], self.target_pos[i], self.fuel_remaining[i]) = (one.pos, one.home_pos, one.target_pos, one.fuel_remaining);
        }
    }
}

impl Default for StrikeSquadronBank {
    fn default() -> Self {
        Self::new()
    }
}

impl StrikeSquadronBank {
    pub fn new() -> Self {
        Self {
            active: [false; MAX_SQUADRONS],
            kind: [StrikeCraftKind::Interceptor; MAX_SQUADRONS],
            phase: [SquadronPhase::Destroyed; MAX_SQUADRONS],
            carrier_sub_level: [0; MAX_SQUADRONS],
            craft_alive: [0; MAX_SQUADRONS],
            pos: [Vec3::ZERO; MAX_SQUADRONS],
            home_pos: [Vec3::ZERO; MAX_SQUADRONS],
            target_pos: [Vec3::ZERO; MAX_SQUADRONS],
            fuel_remaining: [0.0; MAX_SQUADRONS],
            active_count: 0,
        }
    }

    pub fn launch_wing(
        &mut self,
        carrier_sub_level: u64,
        kind: StrikeCraftKind,
        craft_count: u32,
        home_pos: Vec3,
        target_pos: Vec3,
    ) -> Option<usize> {
        let count = craft_count.clamp(1, 16);
        if home_pos.within(&PLACE).is_err() || target_pos.within(&PLACE).is_err() {
            return None;
        }
        let delta = target_pos - home_pos;
        if !delta.is_finite() || !delta.length_squared().is_finite() || delta.length() > 1_000_000.0
        {
            return None;
        }
        let slot = self.active.iter().position(|&a| !a)?;
        self.active[slot] = true;
        self.kind[slot] = kind;
        self.phase[slot] = SquadronPhase::Outbound;
        self.carrier_sub_level[slot] = carrier_sub_level;
        self.craft_alive[slot] = count;
        self.pos[slot] = home_pos;
        self.home_pos[slot] = home_pos;
        self.target_pos[slot] = target_pos;
        self.fuel_remaining[slot] = 90.0;
        self.active_count += 1;
        Some(slot)
    }

    /// Zero-GC tick step writing phase transition updates into a caller-reused scratch buffer.
    pub fn step_into(&mut self, dt: f32, out: &mut Vec<SquadronUpdate>) {
        out.clear();
        if !dt.is_finite() || dt <= 0.0 {
            return;
        }
        let dt = dt.min(0.25);
        for i in 0..MAX_SQUADRONS {
            if !self.active[i] {
                continue;
            }
            if self.craft_alive[i] == 0 {
                self.active[i] = false;
                self.phase[i] = SquadronPhase::Destroyed;
                self.active_count = self.active_count.saturating_sub(1);
                continue;
            }
            let (_hp, speed, _rcs, _ev, payload_per_craft) = self.kind[i].profile();
            self.fuel_remaining[i] -= dt;
            if self.fuel_remaining[i] <= 0.0 {
                self.active[i] = false;
                self.phase[i] = SquadronPhase::Destroyed;
                self.active_count = self.active_count.saturating_sub(1);
                out.push(SquadronUpdate {
                    slot: i as u32,
                    kind: self.kind[i],
                    phase: SquadronPhase::Destroyed,
                    craft_alive: 0,
                    pos: self.pos[i],
                    payload_delivered: 0.0,
                });
                continue;
            }

            let goal = match self.phase[i] {
                SquadronPhase::Outbound | SquadronPhase::AttackRun => self.target_pos[i],
                SquadronPhase::Returning => self.home_pos[i],
                SquadronPhase::Destroyed => continue,
            };
            let to_goal = goal - self.pos[i];
            let dist = if to_goal.is_finite() {
                to_goal.length()
            } else {
                f32::INFINITY
            };
            let step_dist = speed * dt;

            if !dist.is_finite() {
                // Defensive abort if any coordinate ever went non-finite.
                self.active[i] = false;
                self.phase[i] = SquadronPhase::Destroyed;
                self.active_count = self.active_count.saturating_sub(1);
                continue;
            }

            if dist <= step_dist + 18.0 {
                match self.phase[i] {
                    SquadronPhase::Outbound | SquadronPhase::AttackRun => {
                        self.pos[i] = goal;
                        let delivered = payload_per_craft * (self.craft_alive[i] as f32);
                        self.phase[i] = SquadronPhase::Returning;
                        out.push(SquadronUpdate {
                            slot: i as u32,
                            kind: self.kind[i],
                            phase: SquadronPhase::AttackRun,
                            craft_alive: self.craft_alive[i],
                            pos: self.pos[i],
                            payload_delivered: delivered,
                        });
                    }
                    SquadronPhase::Returning => {
                        self.pos[i] = self.home_pos[i];
                        self.active[i] = false;
                        self.active_count = self.active_count.saturating_sub(1);
                        out.push(SquadronUpdate {
                            slot: i as u32,
                            kind: self.kind[i],
                            phase: SquadronPhase::Returning,
                            craft_alive: self.craft_alive[i],
                            pos: self.pos[i],
                            payload_delivered: 0.0,
                        });
                    }
                    SquadronPhase::Destroyed => {}
                }
            } else if dist > 1e-4 {
                self.pos[i] += (to_goal / dist) * step_dist;
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn flak_hevt_shreds_clustered_bombers_while_stealth_ecm_degrades_sam_lock() {
        let flak = evaluate_aa_engagement(AaEngagementInput {
            craft_kind: StrikeCraftKind::TorpedoBomber,
            craft_count: 6,
            aa_kind: AaWeaponKind::FlakHeVt,
            range_m: 210.0,
            exposure_seconds: 5.0,
            ecm_jamming: 0.05,
            defender_radar_range_m: 450.0,
        });
        assert!(flak.flak_burst_triggered);
        assert!(
            flak.craft_destroyed >= 4,
            "5s of HE-VT Flak at optimal range should shred >=4/6 bombers (killed {})",
            flak.craft_destroyed
        );
        assert!(flak.payload_delivered_frac < 0.40);

        let sam_clean = evaluate_aa_engagement(AaEngagementInput {
            craft_kind: StrikeCraftKind::Interceptor,
            craft_count: 6,
            aa_kind: AaWeaponKind::SamPod,
            range_m: 260.0,
            exposure_seconds: 4.0,
            ecm_jamming: 0.0,
            defender_radar_range_m: 500.0,
        });
        let sam_jammed = evaluate_aa_engagement(AaEngagementInput {
            craft_kind: StrikeCraftKind::Interceptor,
            craft_count: 6,
            aa_kind: AaWeaponKind::SamPod,
            range_m: 260.0,
            exposure_seconds: 4.0,
            ecm_jamming: 0.75,
            defender_radar_range_m: 500.0,
        });
        assert!(
            sam_jammed.radar_lock_quality < sam_clean.radar_lock_quality,
            "heavy ECM must degrade SAM radar lock"
        );
        assert!(
            sam_jammed.craft_destroyed <= sam_clean.craft_destroyed,
            "jammed SAM should kill fewer interceptors than clean lock"
        );

        // Prism PD Beam slices fast interceptors in clear air, but forest-fae pollen mist scatters it!
        let prism_clear = evaluate_aa_engagement_with_env(
            AaEngagementInput {
                craft_kind: StrikeCraftKind::Interceptor,
                craft_count: 6,
                aa_kind: AaWeaponKind::PrismPdBeam,
                range_m: 170.0,
                exposure_seconds: 3.0,
                ecm_jamming: 0.4,
                defender_radar_range_m: 400.0,
            },
            0.0,
            1.0,
        );
        let prism_mist = evaluate_aa_engagement_with_env(
            AaEngagementInput {
                craft_kind: StrikeCraftKind::Interceptor,
                craft_count: 6,
                aa_kind: AaWeaponKind::PrismPdBeam,
                range_m: 170.0,
                exposure_seconds: 3.0,
                ecm_jamming: 0.4,
                defender_radar_range_m: 400.0,
            },
            0.95,
            1.0,
        );
        assert!(
            prism_clear.craft_destroyed > prism_mist.craft_destroyed,
            "Spore/Steam mist must scatter Prism PD beams ({} vs {})",
            prism_clear.craft_destroyed,
            prism_mist.craft_destroyed
        );

        // Multi-ring gauntlet: Honey-Web gums wings (halving evasion) -> EMP Arc-Flak downs intact -> CIWS cleans up.
        let gauntlet = evaluate_multi_ring_aa(
            StrikeCraftKind::TorpedoBomber,
            8,
            &[
                (AaWeaponKind::HoneyWebFlak, 150.0, 2.0),
                (AaWeaponKind::EmpArcFlak, 180.0, 3.0),
                (AaWeaponKind::CiwsRotary, 90.0, 3.0),
            ],
            0.1,
            0.0,
            450.0,
        );
        assert!(gauntlet.post_evasion_scale <= 0.51);
        assert!(gauntlet.craft_disabled_intact >= 1, "EMP Arc-Flak must down salvageable intact planes");
        assert!(gauntlet.craft_destroyed >= 5);

        // NaN / Inf inputs must return finite safe results without panicking.
        let bad_aa = evaluate_aa_engagement_with_env(
            AaEngagementInput {
                craft_kind: StrikeCraftKind::Interceptor,
                craft_count: 6,
                aa_kind: AaWeaponKind::PrismPdBeam,
                range_m: f32::NAN,
                exposure_seconds: f32::INFINITY,
                ecm_jamming: f32::NEG_INFINITY,
                defender_radar_range_m: f32::NAN,
            },
            f32::NAN,
            f32::INFINITY,
        );
        assert_eq!(bad_aa.craft_destroyed, 0);
        assert!(bad_aa.payload_delivered_frac.is_finite() && bad_aa.radar_lock_quality.is_finite());
    }

    #[test]
    fn carrier_strike_wing_launches_delivers_payload_and_returns_zero_gc() {
        let mut bank = StrikeSquadronBank::new();
        let slot = bank
            .launch_wing(
                77,
                StrikeCraftKind::TorpedoBomber,
                6,
                Vec3::new(0.0, 160.0, 0.0),
                Vec3::new(220.0, 160.0, 0.0),
            )
            .expect("slot");
        assert_eq!(slot, 0);
        assert_eq!(bank.active_count, 1);

        // Overflowing finite target deltas must be rejected cleanly without poisoning state.
        assert!(
            bank.launch_wing(
                77,
                StrikeCraftKind::TorpedoBomber,
                6,
                Vec3::new(-2.0e38, 0.0, 0.0),
                Vec3::new(2.0e38, 0.0, 0.0),
            )
            .is_none(),
            "overflowing target delta must be rejected"
        );

        let mut updates = Vec::with_capacity(16);
        let mut delivered = 0.0_f32;
        let mut returned = false;
        for _ in 0..200 {
            bank.step_into(0.1, &mut updates);
            for upd in &updates {
                delivered += upd.payload_delivered;
                if upd.phase == SquadronPhase::Returning {
                    returned = true;
                }
            }
        }
        assert!(delivered > 800.0, "6 torpedo bombers should deliver >800 payload (got {delivered})");
        assert!(returned, "squadron should return to carrier after strike");
        assert_eq!(bank.active_count, 0);
    }
}
