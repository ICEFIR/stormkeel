//! Material-based armor penetration, sub-block plates (`1/4`, `1/2`, `3/4`, `Full`),
//! kinetic impact-angle sloping, live ricochet deflection, caliber overmatch,
//! Explosive Reactive Armor (ERA + Tandem counterplay), live per-voxel durability,
//! and compact 8 KiB zero-alloc 3D-DDA voxel-material raymarching (`config/balance/materials.toml`).

use glam::Vec3;

use crate::balance::{BalanceConfig, MaterialSpec};

/// Distinct damage physics channels resolved against material & shield resistance matrices.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum DamageKind {
    KineticAp = 0,
    KineticRailgun = 1,
    ExplosiveHe = 2,
    EnergyBeam = 3,
    ArcaneEnergy = 4,
    EmpPulse = 5,
}

impl DamageKind {
    pub fn from_u8(v: u8) -> Option<Self> {
        match v {
            0 => Some(Self::KineticAp),
            1 => Some(Self::KineticRailgun),
            2 => Some(Self::ExplosiveHe),
            3 => Some(Self::EnergyBeam),
            4 => Some(Self::ArcaneEnergy),
            5 => Some(Self::EmpPulse),
            _ => None,
        }
    }

    pub fn from_weapon_kind(kind: &str) -> Option<Self> {
        match kind {
            "ballistic" => Some(Self::KineticAp),
            "railgun" => Some(Self::KineticRailgun),
            "physical_missile" => Some(Self::ExplosiveHe),
            "beam" => Some(Self::EnergyBeam),
            "arcane_missile" => Some(Self::ArcaneEnergy),
            "emp_missile" => Some(Self::EmpPulse),
            _ => None,
        }
    }
}

/// Sub-block plate thickness classes (NeoForge 1/16th models & Create Copycat paneling).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum PlateThickness {
    /// 4/16 block (quarter-plate cladding / standoff slat screen) — 0.25x thickness & mass.
    Quarter = 0,
    /// 8/16 block (half vertical/horizontal plate) — 0.50x thickness & mass.
    Half = 1,
    /// 12/16 block (reinforced bulkhead plate) — 0.75x thickness & mass.
    ThreeQuarter = 2,
    /// 16/16 full armor block — 1.00x thickness & mass.
    Full = 3,
}

impl PlateThickness {
    pub fn from_u8(v: u8) -> Option<Self> {
        match v {
            0 => Some(Self::Quarter),
            1 => Some(Self::Half),
            2 => Some(Self::ThreeQuarter),
            3 => Some(Self::Full),
            _ => None,
        }
    }

    #[inline]
    pub fn scale(self) -> f32 {
        match self {
            Self::Quarter => 0.25,
            Self::Half => 0.50,
            Self::ThreeQuarter => 0.75,
            Self::Full => 1.00,
        }
    }
}

/// Per-plate live engineering state (thickness, 0..=15 durability, armed ERA brick, spall liner).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ArmorPlateState {
    pub thickness: PlateThickness,
    /// Live structural integrity in `0..=15` (`15` = pristine, `0` = breached).
    pub durability: u8,
    /// Armed single-use Explosive Reactive Armor (or Crystal-Reactive) brick on outer face.
    pub reactive_armed: bool,
    /// Internal honey-gel / ceramic spall liner backing.
    pub spall_liner: bool,
}

impl Default for ArmorPlateState {
    fn default() -> Self {
        Self::full_pristine()
    }
}

impl ArmorPlateState {
    pub const MAX_DURABILITY: u8 = 15;

    pub const fn full_pristine() -> Self {
        Self {
            thickness: PlateThickness::Full,
            durability: Self::MAX_DURABILITY,
            reactive_armed: false,
            spall_liner: false,
        }
    }

    /// Physical mass density (`kg/m^3` equivalent per occupied block cell) scaling with plate thickness.
    pub fn effective_mass_kg(self, mat: &MaterialSpec) -> f32 {
        let base = mat.mass_kg_m3 * self.thickness.scale();
        let era_mass = if self.reactive_armed { 180.0 } else { 0.0 };
        let liner_mass = if self.spall_liner { 140.0 } else { 0.0 };
        base + era_mass + liner_mass
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum ArmorOutcomeKind {
    Stopped = 0,
    Ricochet = 1,
    Penetrated = 2,
    Overmatched = 3,
    Reflected = 4,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct ArmorImpactInput {
    pub incoming_dir: Vec3,
    pub surface_normal: Vec3,
    pub damage_kind: DamageKind,
    pub caliber_mm: f32,
    pub penetration: f32,
    pub raw_damage: f32,
    pub plate: ArmorPlateState,
    /// True for Tandem Bunker-Buster warheads whose precursor pops ERA before main penetrator hits.
    pub is_tandem: bool,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct ArmorImpactResult {
    pub outcome: ArmorOutcomeKind,
    /// Angle in degrees between incoming travel axis and surface normal (`0` = perpendicular, `90` = grazing).
    pub impact_angle_deg: f32,
    /// Line-of-sight effective thickness (`thickness_mm * plate_scale / cos(theta)`), clamped.
    pub effective_thickness_mm: f32,
    /// Damage applied directly to the struck outer armor plate / hull HP (always bounded by `raw_damage`).
    pub hull_damage: f32,
    /// Surviving damage that punches through to internal subsystems / next armor layer.
    pub penetrating_damage: f32,
    /// Secondary internal fragmentation/spall damage damped by `spall_damping` + `spall_liner`.
    pub spall_damage: f32,
    /// Specular 3D deflection vector for live ricochet tracers or reflected laser beams.
    pub deflected_dir: Vec3,
    /// True when an armed ERA / Crystal-Reactive tile detonated on this impact (now spent!).
    pub era_triggered: bool,
    /// Structural durability points (`0..=15`) stripped from this plate by the impact.
    pub durability_loss: u8,
    /// True if any non-finite or invalid input was sanitized safely.
    pub sanitized: bool,
}

#[inline]
fn is_valid_unit_candidate(v: Vec3) -> bool {
    if !v.is_finite() {
        return false;
    }
    let len_sq = v.length_squared();
    len_sq.is_finite() && len_sq >= 1e-8
}

/// Resolve a single armor plate impact deterministically against `MaterialSpec` + `ArmorPlateState`.
pub fn evaluate_armor_impact(mat: &MaterialSpec, input: ArmorImpactInput) -> ArmorImpactResult {
    let plate_scale = input.plate.thickness.scale();
    let nominal_thickness_mm = mat.thickness_mm * plate_scale;

    if !is_valid_unit_candidate(input.incoming_dir)
        || !is_valid_unit_candidate(input.surface_normal)
        || !input.caliber_mm.is_finite()
        || !input.penetration.is_finite()
        || !input.raw_damage.is_finite()
        || input.caliber_mm < 0.0
        || input.penetration < 0.0
        || input.raw_damage < 0.0
    {
        return ArmorImpactResult {
            outcome: ArmorOutcomeKind::Stopped,
            impact_angle_deg: 0.0,
            effective_thickness_mm: nominal_thickness_mm,
            hull_damage: 0.0,
            penetrating_damage: 0.0,
            spall_damage: 0.0,
            deflected_dir: Vec3::ZERO,
            era_triggered: false,
            durability_loss: 0,
            sanitized: true,
        };
    }

    let d = input.incoming_dir.normalize();
    let mut n = input.surface_normal.normalize();
    if d.dot(n) > 0.0 {
        n = -n;
    }
    let raw_cos = (-d.dot(n)).clamp(0.0, 1.0);
    let impact_angle_deg = raw_cos.acos().to_degrees();
    let slope_factor = (1.0 / raw_cos.max(0.25)).clamp(1.0, 4.0);
    let effective_thickness_mm = nominal_thickness_mm * slope_factor;

    if input.raw_damage == 0.0 {
        return ArmorImpactResult {
            outcome: ArmorOutcomeKind::Stopped,
            impact_angle_deg,
            effective_thickness_mm,
            hull_damage: 0.0,
            penetrating_damage: 0.0,
            spall_damage: 0.0,
            deflected_dir: Vec3::ZERO,
            era_triggered: false,
            durability_loss: 0,
            sanitized: false,
        };
    }

    // Already breached plate (durability == 0) offers no protection and never triggers ERA.
    let dur = input.plate.durability.min(ArmorPlateState::MAX_DURABILITY);
    if dur == 0 {
        return ArmorImpactResult {
            outcome: ArmorOutcomeKind::Penetrated,
            impact_angle_deg,
            effective_thickness_mm: 0.0,
            hull_damage: 0.0,
            penetrating_damage: input.raw_damage,
            spall_damage: 0.0,
            deflected_dir: Vec3::ZERO,
            era_triggered: false,
            durability_loss: 0,
            sanitized: false,
        };
    }

    // Cracked armor (<50% durability) loses kinetic AC, material resistance, and ricochet stability.
    let dur_factor = if dur >= 8 {
        1.0
    } else {
        0.65 + (dur as f32 / 8.0) * 0.35
    };
    let dur_ricochet_penalty = if dur >= 8 {
        0.0
    } else {
        (8 - dur) as f32 * 1.1
    };
    // Sub-block plate thickness scales non-kinetic material resistances too so 1/4 plates don't match full blocks.
    let resist_scale = (0.55 + 0.45 * plate_scale) * dur_factor;

    let reflected = (d - 2.0 * d.dot(n) * n).normalize_or_zero();
    let mut raw = input.raw_damage;
    let mut pen = input.penetration;
    let cal = input.caliber_mm;

    // Explosive Reactive Armor (ERA) & Crystal-Reactive tile counter-blast logic:
    // Detonates on meaningful hits (>= 12 dmg): non-tandem slashes kinetic pen (-48%), kinetic energy (-35%),
    // HE/Arcane/Energy/EMP blast (-58%), and spall (-70% mult); Tandem precursor pops ERA cleanly (-10% pen, -8% dmg).
    let era_applicable = match input.damage_kind {
        DamageKind::KineticAp
        | DamageKind::KineticRailgun
        | DamageKind::ExplosiveHe
        | DamageKind::ArcaneEnergy => true,
        DamageKind::EnergyBeam | DamageKind::EmpPulse => mat.beam_reflectivity >= 0.45,
    };
    let era_triggered = input.plate.reactive_armed && era_applicable && raw >= 12.0;
    let mut era_spall_mult = 1.0_f32;
    if era_triggered {
        if input.is_tandem {
            pen *= 0.90;
            raw *= 0.92;
            era_spall_mult = 0.85;
        } else {
            pen *= 0.52;
            if matches!(
                input.damage_kind,
                DamageKind::ExplosiveHe
                    | DamageKind::ArcaneEnergy
                    | DamageKind::EnergyBeam
                    | DamageKind::EmpPulse
            ) {
                raw *= 0.42;
            } else {
                raw *= 0.65;
            }
            era_spall_mult = 0.30;
        }
    }

    let liner_spall_mult = if input.plate.spall_liner { 0.50 } else { 1.0 };
    let spall_mult = era_spall_mult * liner_spall_mult;
    let scaled_kinetic_ac = (mat.kinetic_ac * plate_scale * dur_factor).max(1.0);

    let compute_dur_loss = |hull_dmg: f32, ablative_bonus: u8| -> u8 {
        let denom = (nominal_thickness_mm * 0.14).max(4.0);
        let base = (hull_dmg / denom).ceil().clamp(0.0, 15.0) as u8;
        let min_chip = if hull_dmg >= 6.0 { 1 } else { 0 };
        base.max(min_chip).saturating_add(ablative_bonus).min(15)
    };

    match input.damage_kind {
        DamageKind::KineticAp | DamageKind::KineticRailgun => {
            let is_rail = input.damage_kind == DamageKind::KineticRailgun;
            let overmatched = pen > 0.0 && cal >= mat.overmatch_ratio * nominal_thickness_mm;
            let ricochet_limit = (mat.ricochet_angle_deg
                + if is_rail { 10.0 } else { 0.0 }
                + dur_ricochet_penalty)
                .min(84.0);

            if !overmatched && impact_angle_deg >= ricochet_limit {
                let hull_dmg = raw * 0.05;
                return ArmorImpactResult {
                    outcome: ArmorOutcomeKind::Ricochet,
                    impact_angle_deg,
                    effective_thickness_mm,
                    hull_damage: hull_dmg,
                    penetrating_damage: 0.0,
                    spall_damage: 0.0,
                    deflected_dir: reflected,
                    era_triggered,
                    durability_loss: if raw >= 40.0 { 1 } else { 0 },
                    sanitized: false,
                };
            }

            let eff_ac = if overmatched {
                scaled_kinetic_ac * 0.45
            } else {
                scaled_kinetic_ac * slope_factor
            };
            let pen_ratio = (pen / eff_ac.max(1.0)).clamp(0.0, 2.5);
            let stop_threshold = if overmatched { 0.25 } else { 0.55 };

            if pen <= 0.0 || pen_ratio < stop_threshold {
                let spall = raw * 0.14 * (1.0 - mat.spall_damping) * spall_mult;
                let hull_dmg = (raw * 0.15 + spall).min(raw);
                return ArmorImpactResult {
                    outcome: ArmorOutcomeKind::Stopped,
                    impact_angle_deg,
                    effective_thickness_mm,
                    hull_damage: hull_dmg,
                    penetrating_damage: 0.0,
                    spall_damage: spall,
                    deflected_dir: Vec3::ZERO,
                    era_triggered,
                    durability_loss: compute_dur_loss(hull_dmg, 0),
                    sanitized: false,
                };
            }

            let pass_frac = ((pen_ratio - 0.25) / 1.15).clamp(0.22, 1.0);
            let penetrating = raw * pass_frac;
            let spall_scale = if is_rail { 0.18 } else { 0.35 };
            let spall = penetrating * spall_scale * (1.0 - mat.spall_damping) * spall_mult;
            let hull_dmg = (raw * (0.35 + 0.65 * pass_frac) + spall * 0.35).min(raw);
            ArmorImpactResult {
                outcome: if overmatched {
                    ArmorOutcomeKind::Overmatched
                } else {
                    ArmorOutcomeKind::Penetrated
                },
                impact_angle_deg,
                effective_thickness_mm,
                hull_damage: hull_dmg,
                penetrating_damage: penetrating,
                spall_damage: spall,
                deflected_dir: Vec3::ZERO,
                era_triggered,
                durability_loss: compute_dur_loss(hull_dmg, 0),
                sanitized: false,
            }
        }
        DamageKind::ExplosiveHe => {
            let scaled_blast_res = (mat.explosive_resist * resist_scale).clamp(0.0, 0.92);
            let pass_blast = (1.0 - scaled_blast_res).clamp(0.12, 1.0);
            let spall = raw * 0.42 * pass_blast * (1.0 - mat.spall_damping) * spall_mult;
            let hull_dmg = (raw * pass_blast * 0.75 + spall).min(raw);
            let pen_bleed = raw * pass_blast * (1.0 - mat.spall_damping) * 0.55 * spall_mult;
            ArmorImpactResult {
                outcome: if pen_bleed > raw * 0.18 {
                    ArmorOutcomeKind::Penetrated
                } else {
                    ArmorOutcomeKind::Stopped
                },
                impact_angle_deg,
                effective_thickness_mm,
                hull_damage: hull_dmg,
                penetrating_damage: pen_bleed,
                spall_damage: spall,
                deflected_dir: Vec3::ZERO,
                era_triggered,
                durability_loss: compute_dur_loss(hull_dmg, 0),
                sanitized: false,
            }
        }
        DamageKind::EnergyBeam => {
            let oblique_bonus = 0.65 + 0.35 * (1.0 - raw_cos);
            let reflect_frac = (mat.beam_reflectivity * oblique_bonus * resist_scale).clamp(0.0, 0.85);
            let absorbed = raw
                * (1.0 - reflect_frac)
                * (1.0 - mat.energy_resist * resist_scale).clamp(0.15, 1.0);
            let is_reflected = reflect_frac >= 0.42;
            let ablative_burn = if mat.beam_reflectivity >= 0.45 && raw >= 10.0 {
                1
            } else {
                0
            };
            let hull_dmg = absorbed.min(raw);
            ArmorImpactResult {
                outcome: if is_reflected {
                    ArmorOutcomeKind::Reflected
                } else {
                    ArmorOutcomeKind::Penetrated
                },
                impact_angle_deg,
                effective_thickness_mm,
                hull_damage: hull_dmg,
                penetrating_damage: (absorbed * 0.70).min(raw),
                spall_damage: 0.0,
                deflected_dir: if is_reflected { reflected } else { Vec3::ZERO },
                era_triggered,
                durability_loss: compute_dur_loss(hull_dmg, ablative_burn),
                sanitized: false,
            }
        }
        DamageKind::ArcaneEnergy => {
            let resist =
                ((mat.energy_resist * 0.82 + mat.explosive_resist * 0.18) * resist_scale)
                    .clamp(0.0, 0.85);
            let dmg = raw * (1.0 - resist);
            let hull_dmg = dmg.min(raw);
            ArmorImpactResult {
                outcome: ArmorOutcomeKind::Penetrated,
                impact_angle_deg,
                effective_thickness_mm,
                hull_damage: hull_dmg,
                penetrating_damage: (dmg * 0.65).min(raw),
                spall_damage: dmg * 0.12 * (1.0 - mat.spall_damping) * spall_mult,
                deflected_dir: Vec3::ZERO,
                era_triggered,
                durability_loss: compute_dur_loss(hull_dmg, 0),
                sanitized: false,
            }
        }
        DamageKind::EmpPulse => {
            let emp_pass = (1.0 - mat.emp_resist * resist_scale).clamp(0.08, 1.0);
            let bleed = raw * emp_pass;
            let hull_breach =
                raw * (1.0 - mat.explosive_resist * 0.50 * resist_scale).clamp(0.35, 1.0) * 0.85;
            let hull_dmg = hull_breach.min(raw);
            ArmorImpactResult {
                outcome: if emp_pass < 0.25 {
                    ArmorOutcomeKind::Stopped
                } else {
                    ArmorOutcomeKind::Penetrated
                },
                impact_angle_deg,
                effective_thickness_mm,
                hull_damage: hull_dmg,
                penetrating_damage: bleed,
                spall_damage: 0.0,
                deflected_dir: Vec3::ZERO,
                era_triggered,
                durability_loss: compute_dur_loss(hull_dmg * 0.5, 0),
                sanitized: false,
            }
        }
    }
}

/// Compact 8 KiB per-chunk ship armor voxel cache (2 bytes per voxel, `u16`):
/// - bits `[0..4]`:  `material_id` (`0` = Air, `1..=15` = `materials.toml` IDs)
/// - bits `[4..6]`:  `thickness` (`0` = 1/4 Quarter, `1` = 1/2 Half, `2` = 3/4, `3` = Full block)
/// - bits `[6..9]`:  `slope_hint` (`0` = full cube using exact 3D-DDA entry-face normal; `1..=7` = angled wedge normals)
/// - bits `[9..13]`: `durability` (`0..=15`, `0` = breached hole skipped on subsequent rays!)
/// - bit  `[13]`:    `reactive_armed` (live ERA / Crystal-Reactive tile armed)
/// - bit  `[14]`:    `spall_liner` (internal honey-gel/ceramic spall liner)
/// - bit  `[15]`:    `had_reactive_mount` (remembers ERA bracket so Drydock repair re-arms spent tiles!)
#[derive(Debug, Clone)]
pub struct VoxelMaterialChunk {
    cells: Box<[u16; 4096]>,
}

impl Default for VoxelMaterialChunk {
    fn default() -> Self {
        Self::new()
    }
}

enum CellAccess<'a> {
    Read(&'a [u16; 4096]),
    Write(&'a mut [u16; 4096]),
}

impl<'a> CellAccess<'a> {
    #[inline]
    fn get(&self, idx: usize) -> u16 {
        match self {
            Self::Read(s) => s[idx],
            Self::Write(s) => s[idx],
        }
    }

    #[inline]
    fn set(&mut self, idx: usize, val: u16) {
        if let Self::Write(s) = self {
            s[idx] = val;
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct LayerRaymarchResult {
    pub final_outcome: ArmorOutcomeKind,
    pub layers_hit: u32,
    pub total_hull_damage: f32,
    pub remaining_damage: f32,
    pub total_spall_damage: f32,
    pub era_detonations: u32,
    pub cells_breached: u32,
    pub exit_or_stop_cell: [u8; 3],
    pub deflected_dir: Vec3,
}

impl VoxelMaterialChunk {
    pub fn new() -> Self {
        Self {
            cells: Box::new([0u16; 4096]),
        }
    }

    #[inline]
    fn idx(x: u8, y: u8, z: u8) -> usize {
        ((y as usize) << 8) | ((z as usize) << 4) | (x as usize)
    }

    #[inline]
    fn pack_cell(
        material_id: u8,
        thickness: PlateThickness,
        slope_hint: u8,
        durability: u8,
        reactive_armed: bool,
        spall_liner: bool,
        had_reactive_mount: bool,
    ) -> u16 {
        ((material_id & 0x0F) as u16)
            | (((thickness as u8 & 0x03) as u16) << 4)
            | (((slope_hint & 0x07) as u16) << 6)
            | (((durability & 0x0F) as u16) << 9)
            | (u16::from(reactive_armed) << 13)
            | (u16::from(spall_liner) << 14)
            | (u16::from(had_reactive_mount) << 15)
    }

    /// Place a pristine full-thickness armor block (convenience wrapper).
    pub fn set_cell(&mut self, x: u8, y: u8, z: u8, material_id: u8, slope_hint: u8) {
        self.set_plate(x, y, z, material_id, PlateThickness::Full, slope_hint, false, false);
    }

    /// Place a pristine sub-block armor plate (`1/4`, `1/2`, `3/4`, `Full`) with optional ERA & spall liner.
    /// `material_id == 0` or `>= 16` clears the cell cleanly to Air (`0`).
    #[allow(clippy::too_many_arguments)]
    pub fn set_plate(
        &mut self,
        x: u8,
        y: u8,
        z: u8,
        material_id: u8,
        thickness: PlateThickness,
        slope_hint: u8,
        reactive_armed: bool,
        spall_liner: bool,
    ) {
        if x < 16 && y < 16 && z < 16 {
            if material_id == 0 || material_id >= 16 {
                self.cells[Self::idx(x, y, z)] = 0;
            } else {
                self.cells[Self::idx(x, y, z)] = Self::pack_cell(
                    material_id,
                    thickness,
                    slope_hint,
                    ArmorPlateState::MAX_DURABILITY,
                    reactive_armed,
                    spall_liner,
                    reactive_armed,
                );
            }
        }
    }

    pub fn set_breached(&mut self, x: u8, y: u8, z: u8, breached: bool) {
        if x < 16 && y < 16 && z < 16 {
            let i = Self::idx(x, y, z);
            let mut c = self.cells[i];
            c &= !(0x0F << 9);
            if !breached && (c & 0x0F) != 0 {
                c |= (ArmorPlateState::MAX_DURABILITY as u16) << 9;
            }
            self.cells[i] = c;
        }
    }

    pub fn durability(&self, x: u8, y: u8, z: u8) -> u8 {
        if x < 16 && y < 16 && z < 16 {
            ((self.cells[Self::idx(x, y, z)] >> 9) & 0x0F) as u8
        } else {
            0
        }
    }

    pub fn is_breached(&self, x: u8, y: u8, z: u8) -> bool {
        self.material_id(x, y, z) != 0 && self.durability(x, y, z) == 0
    }

    pub fn is_reactive_armed(&self, x: u8, y: u8, z: u8) -> bool {
        if x < 16 && y < 16 && z < 16 {
            ((self.cells[Self::idx(x, y, z)] >> 13) & 1) != 0
        } else {
            false
        }
    }

    pub fn material_id(&self, x: u8, y: u8, z: u8) -> u8 {
        if x < 16 && y < 16 && z < 16 {
            (self.cells[Self::idx(x, y, z)] & 0x0F) as u8
        } else {
            0
        }
    }

    pub fn thickness(&self, x: u8, y: u8, z: u8) -> PlateThickness {
        if x < 16 && y < 16 && z < 16 {
            PlateThickness::from_u8(((self.cells[Self::idx(x, y, z)] >> 4) & 0x03) as u8)
                .unwrap_or(PlateThickness::Full)
        } else {
            PlateThickness::Full
        }
    }

    pub fn slope_hint(&self, x: u8, y: u8, z: u8) -> u8 {
        if x < 16 && y < 16 && z < 16 {
            ((self.cells[Self::idx(x, y, z)] >> 6) & 0x07) as u8
        } else {
            0
        }
    }

    pub fn plate_state(&self, x: u8, y: u8, z: u8) -> ArmorPlateState {
        if x < 16 && y < 16 && z < 16 {
            let c = self.cells[Self::idx(x, y, z)];
            ArmorPlateState {
                thickness: PlateThickness::from_u8(((c >> 4) & 0x03) as u8)
                    .unwrap_or(PlateThickness::Full),
                durability: ((c >> 9) & 0x0F) as u8,
                reactive_armed: ((c >> 13) & 1) != 0,
                spall_liner: ((c >> 14) & 1) != 0,
            }
        } else {
            ArmorPlateState::full_pristine()
        }
    }

    /// Animated Blueprint Drydock step: welds damaged/breached plates back to 15/15 and re-arms spent ERA tiles.
    /// When `max_ops >= 2`, can weld durability and re-arm the same cell's ERA brick within one step.
    /// Returns `(plates_repaired, era_tiles_rearmed)`.
    pub fn repair_chunk_step(&mut self, max_ops: u32) -> (u32, u32) {
        let mut ops = 0u32;
        let mut plates_repaired = 0u32;
        let mut era_rearmed = 0u32;

        for c in self.cells.iter_mut() {
            if ops >= max_ops {
                break;
            }
            let mat_id = (*c & 0x0F) as u8;
            if mat_id == 0 {
                continue;
            }
            let dur = ((*c >> 9) & 0x0F) as u8;
            if dur < ArmorPlateState::MAX_DURABILITY {
                *c = (*c & !(0x0F << 9)) | ((ArmorPlateState::MAX_DURABILITY as u16) << 9);
                plates_repaired += 1;
                ops += 1;
                if ops >= max_ops {
                    break;
                }
            }
            let armed = ((*c >> 13) & 1) != 0;
            let had_mount = ((*c >> 15) & 1) != 0;
            if had_mount && !armed {
                *c |= 1 << 13;
                era_rearmed += 1;
                ops += 1;
            }
        }
        (plates_repaired, era_rearmed)
    }

    fn decode_normal(slope_hint: u8, entry_face_normal: Vec3) -> Vec3 {
        match slope_hint {
            0 => entry_face_normal,
            1 => Vec3::new(0.70710677, 0.70710677, 0.0),
            2 => Vec3::new(-0.70710677, 0.70710677, 0.0),
            3 => Vec3::new(0.0, 0.70710677, 0.70710677),
            4 => Vec3::new(0.0, 0.70710677, -0.70710677),
            5 => Vec3::new(0.5, 0.0, 0.8660254),
            6 => Vec3::new(-0.5, 0.0, 0.8660254),
            7 => Vec3::new(0.5, 0.8660254, 0.0),
            _ => entry_face_normal,
        }
    }

    /// Zero-allocation read-only exact 3D DDA traversal (does not mutate chunk durability or ERA).
    #[allow(clippy::too_many_arguments)]
    pub fn raymarch_penetration(
        &self,
        cfg: &BalanceConfig,
        origin: Vec3,
        dir: Vec3,
        max_dist: f32,
        damage_kind: DamageKind,
        caliber_mm: f32,
        penetration: f32,
        remaining_damage: f32,
        is_tandem: bool,
    ) -> LayerRaymarchResult {
        Self::raymarch_core(
            CellAccess::Read(&self.cells),
            cfg,
            origin,
            dir,
            max_dist,
            damage_kind,
            caliber_mm,
            penetration,
            remaining_damage,
            is_tandem,
        )
    }

    /// Exact 3D DDA traversal through layered sub-block armor voxels that applies live durability
    /// wear (`15 -> 0` auto-breaching) and consumes armed ERA tiles on detonation.
    #[allow(clippy::too_many_arguments)]
    pub fn raymarch_penetration_mut(
        &mut self,
        cfg: &BalanceConfig,
        origin: Vec3,
        dir: Vec3,
        max_dist: f32,
        damage_kind: DamageKind,
        caliber_mm: f32,
        penetration: f32,
        remaining_damage: f32,
        is_tandem: bool,
    ) -> LayerRaymarchResult {
        Self::raymarch_core(
            CellAccess::Write(&mut self.cells),
            cfg,
            origin,
            dir,
            max_dist,
            damage_kind,
            caliber_mm,
            penetration,
            remaining_damage,
            is_tandem,
        )
    }

    #[allow(clippy::too_many_arguments)]
    fn raymarch_core(
        mut cells: CellAccess<'_>,
        cfg: &BalanceConfig,
        origin: Vec3,
        dir: Vec3,
        max_dist: f32,
        damage_kind: DamageKind,
        caliber_mm: f32,
        mut penetration: f32,
        mut remaining_damage: f32,
        is_tandem: bool,
    ) -> LayerRaymarchResult {
        if !origin.is_finite()
            || !is_valid_unit_candidate(dir)
            || !max_dist.is_finite()
            || max_dist <= 0.0
            || !caliber_mm.is_finite()
            || caliber_mm < 0.0
            || !penetration.is_finite()
            || penetration < 0.0
            || !remaining_damage.is_finite()
            || remaining_damage <= 0.0
        {
            return LayerRaymarchResult {
                final_outcome: ArmorOutcomeKind::Stopped,
                layers_hit: 0,
                total_hull_damage: 0.0,
                remaining_damage: 0.0,
                total_spall_damage: 0.0,
                era_detonations: 0,
                cells_breached: 0,
                exit_or_stop_cell: [0, 0, 0],
                deflected_dir: Vec3::ZERO,
            };
        }

        let ray_dir = dir.normalize();
        let clamped_max = max_dist.min(32.0);
        let initial_damage = remaining_damage;

        let mut x = origin.x.floor() as i32;
        let mut y = origin.y.floor() as i32;
        let mut z = origin.z.floor() as i32;

        let step_x = if ray_dir.x >= 0.0 { 1 } else { -1 };
        let step_y = if ray_dir.y >= 0.0 { 1 } else { -1 };
        let step_z = if ray_dir.z >= 0.0 { 1 } else { -1 };

        let t_delta_x = if ray_dir.x.abs() > 1e-6 {
            1.0 / ray_dir.x.abs()
        } else {
            f32::INFINITY
        };
        let t_delta_y = if ray_dir.y.abs() > 1e-6 {
            1.0 / ray_dir.y.abs()
        } else {
            f32::INFINITY
        };
        let t_delta_z = if ray_dir.z.abs() > 1e-6 {
            1.0 / ray_dir.z.abs()
        } else {
            f32::INFINITY
        };

        let mut t_max_x = if ray_dir.x > 1e-6 {
            ((x as f32 + 1.0) - origin.x) * t_delta_x
        } else if ray_dir.x < -1e-6 {
            (origin.x - x as f32) * t_delta_x
        } else {
            f32::INFINITY
        };
        let mut t_max_y = if ray_dir.y > 1e-6 {
            ((y as f32 + 1.0) - origin.y) * t_delta_y
        } else if ray_dir.y < -1e-6 {
            (origin.y - y as f32) * t_delta_y
        } else {
            f32::INFINITY
        };
        let mut t_max_z = if ray_dir.z > 1e-6 {
            ((z as f32 + 1.0) - origin.z) * t_delta_z
        } else if ray_dir.z < -1e-6 {
            (origin.z - z as f32) * t_delta_z
        } else {
            f32::INFINITY
        };

        let mut entry_normal = -ray_dir;
        let mut layers_hit = 0u32;
        let mut total_hull_damage = 0.0_f32;
        let mut total_spall_damage = 0.0_f32;
        let mut era_detonations = 0u32;
        let mut cells_breached = 0u32;
        // Rays passing exclusively through air or breached cells pass cleanly (`Penetrated`).
        let mut final_outcome = ArmorOutcomeKind::Penetrated;
        let mut stop_cell = [0u8; 3];
        let mut deflected_dir = Vec3::ZERO;
        let mut tandem_ready = is_tandem;

        for _ in 0..96 {
            if (0..16).contains(&x) && (0..16).contains(&y) && (0..16).contains(&z) {
                let (ux, uy, uz) = (x as u8, y as u8, z as u8);
                let ci = Self::idx(ux, uy, uz);
                let c = cells.get(ci);
                let mat_id = (c & 0x0F) as u8;
                let plate = ArmorPlateState {
                    thickness: PlateThickness::from_u8(((c >> 4) & 0x03) as u8)
                        .unwrap_or(PlateThickness::Full),
                    durability: ((c >> 9) & 0x0F) as u8,
                    reactive_armed: ((c >> 13) & 1) != 0,
                    spall_liner: ((c >> 14) & 1) != 0,
                };
                let slope_hint = ((c >> 6) & 0x07) as u8;

                if mat_id != 0 && plate.durability > 0 {
                    if let Some(mat) = cfg.find_material_by_id(mat_id) {
                        layers_hit += 1;
                        stop_cell = [ux, uy, uz];
                        let normal = Self::decode_normal(slope_hint, entry_normal);
                        let res = evaluate_armor_impact(
                            mat,
                            ArmorImpactInput {
                                incoming_dir: ray_dir,
                                surface_normal: normal,
                                damage_kind,
                                caliber_mm,
                                penetration,
                                raw_damage: remaining_damage,
                                plate,
                                is_tandem: tandem_ready,
                            },
                        );

                        let era_used_tandem = tandem_ready;
                        if res.era_triggered {
                            era_detonations += 1;
                            tandem_ready = false;
                        }
                        let new_dur = plate.durability.saturating_sub(res.durability_loss);
                        if new_dur == 0 {
                            cells_breached += 1;
                        }
                        let mut updated = c;
                        if res.era_triggered {
                            updated &= !(1 << 13);
                        }
                        updated = (updated & !(0x0F << 9)) | (((new_dur & 0x0F) as u16) << 9);
                        cells.set(ci, updated);

                        // Strict energy conservation: every unit of hull damage deducted from `remaining_damage`,
                        // guaranteeing `total_hull_damage + remaining_damage <= initial_damage`.
                        let next_remaining;
                        let absorbed_energy;
                        if res.penetrating_damage > 0.0 {
                            let min_plate_cut =
                                (remaining_damage * (0.08 * plate.thickness.scale())).min(remaining_damage);
                            let raw_absorbed = (remaining_damage - res.penetrating_damage)
                                .max(min_plate_cut)
                                .min(remaining_damage);
                            absorbed_energy = raw_absorbed;
                            next_remaining = (remaining_damage - absorbed_energy).max(0.0);
                        } else {
                            absorbed_energy = res.hull_damage.min(remaining_damage);
                            next_remaining = 0.0;
                        }

                        total_hull_damage = (total_hull_damage + absorbed_energy).min(initial_damage);
                        total_spall_damage =
                            (total_spall_damage + res.spall_damage).min(initial_damage);
                        final_outcome = res.outcome;
                        deflected_dir = res.deflected_dir;
                        remaining_damage = next_remaining;

                        // Persist ERA penetration penalty across subsequent backing layers!
                        if res.era_triggered {
                            penetration *= if era_used_tandem { 0.90 } else { 0.52 };
                        }
                        penetration =
                            (penetration - mat.kinetic_ac * plate.thickness.scale() * 0.78).max(0.0);

                        if matches!(
                            res.outcome,
                            ArmorOutcomeKind::Stopped
                                | ArmorOutcomeKind::Ricochet
                                | ArmorOutcomeKind::Reflected
                        ) || remaining_damage <= 1.0
                        {
                            break;
                        }
                    }
                }
            }

            if t_max_x <= t_max_y && t_max_x <= t_max_z {
                if t_max_x > clamped_max {
                    break;
                }
                x += step_x;
                t_max_x += t_delta_x;
                entry_normal = Vec3::new(-(step_x as f32), 0.0, 0.0);
            } else if t_max_y <= t_max_z {
                if t_max_y > clamped_max {
                    break;
                }
                y += step_y;
                t_max_y += t_delta_y;
                entry_normal = Vec3::new(0.0, -(step_y as f32), 0.0);
            } else {
                if t_max_z > clamped_max {
                    break;
                }
                z += step_z;
                t_max_z += t_delta_z;
                entry_normal = Vec3::new(0.0, 0.0, -(step_z as f32));
            }
        }

        LayerRaymarchResult {
            final_outcome,
            layers_hit,
            total_hull_damage,
            remaining_damage,
            total_spall_damage,
            era_detonations,
            cells_breached,
            exit_or_stop_cell: stop_cell,
            deflected_dir,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sub_block_plates_scale_thickness_and_mass_and_era_stops_non_tandem_ap() {
        let cfg = BalanceConfig::embedded_default().unwrap();
        let steel = cfg.find_material("solid_runic_steel").unwrap();
        let crystal = cfg.find_material("ablative_crystal_ceramic").unwrap();

        let quarter = ArmorPlateState {
            thickness: PlateThickness::Quarter,
            ..ArmorPlateState::full_pristine()
        };
        let half = ArmorPlateState {
            thickness: PlateThickness::Half,
            ..ArmorPlateState::full_pristine()
        };
        assert!((quarter.effective_mass_kg(steel) - steel.mass_kg_m3 * 0.25).abs() < 1.0);
        assert!((half.effective_mass_kg(steel) - steel.mass_kg_m3 * 0.50).abs() < 1.0);

        // Quarter-plate Ablative Crystal offers less beam protection than a Full block.
        let beam_q = evaluate_armor_impact(
            crystal,
            ArmorImpactInput {
                incoming_dir: Vec3::NEG_X,
                surface_normal: Vec3::X,
                damage_kind: DamageKind::EnergyBeam,
                caliber_mm: 0.0,
                penetration: 50.0,
                raw_damage: 100.0,
                plate: quarter,
                is_tandem: false,
            },
        );
        let beam_full = evaluate_armor_impact(
            crystal,
            ArmorImpactInput {
                incoming_dir: Vec3::NEG_X,
                surface_normal: Vec3::X,
                damage_kind: DamageKind::EnergyBeam,
                caliber_mm: 0.0,
                penetration: 50.0,
                raw_damage: 100.0,
                plate: ArmorPlateState::full_pristine(),
                is_tandem: false,
            },
        );
        assert!(beam_q.hull_damage > beam_full.hull_damage);

        // Armed ERA defeats non-tandem 380mm AP; Tandem Bunker-Buster pops ERA and penetrates!
        let era_plate = ArmorPlateState {
            thickness: PlateThickness::Full,
            durability: 15,
            reactive_armed: true,
            spall_liner: true,
        };
        let non_tandem = evaluate_armor_impact(
            steel,
            ArmorImpactInput {
                incoming_dir: Vec3::NEG_X,
                surface_normal: Vec3::X,
                damage_kind: DamageKind::KineticAp,
                caliber_mm: 380.0,
                penetration: 64.0,
                raw_damage: 140.0,
                plate: era_plate,
                is_tandem: false,
            },
        );
        assert!(non_tandem.era_triggered);
        assert_eq!(non_tandem.outcome, ArmorOutcomeKind::Stopped);

        let tandem = evaluate_armor_impact(
            steel,
            ArmorImpactInput {
                incoming_dir: Vec3::NEG_X,
                surface_normal: Vec3::X,
                damage_kind: DamageKind::KineticAp,
                caliber_mm: 380.0,
                penetration: 64.0,
                raw_damage: 140.0,
                plate: era_plate,
                is_tandem: true,
            },
        );
        assert!(tandem.era_triggered);
        assert_eq!(tandem.outcome, ArmorOutcomeKind::Penetrated);

        // ArcaneEnergy Tandem always deals more damage than non-tandem against armed ERA (no inversion!).
        let arc_nt = evaluate_armor_impact(
            steel,
            ArmorImpactInput {
                incoming_dir: Vec3::NEG_X,
                surface_normal: Vec3::X,
                damage_kind: DamageKind::ArcaneEnergy,
                caliber_mm: 120.0,
                penetration: 34.0,
                raw_damage: 100.0,
                plate: era_plate,
                is_tandem: false,
            },
        );
        let arc_tan = evaluate_armor_impact(
            steel,
            ArmorImpactInput {
                incoming_dir: Vec3::NEG_X,
                surface_normal: Vec3::X,
                damage_kind: DamageKind::ArcaneEnergy,
                caliber_mm: 120.0,
                penetration: 34.0,
                raw_damage: 100.0,
                plate: era_plate,
                is_tandem: true,
            },
        );
        assert!(arc_tan.hull_damage > arc_nt.hull_damage);

        // Tiny damage (< 12) does not waste ERA; breached plate (dur=0) never triggers ERA; cracked plate loses AC.
        let tiny = evaluate_armor_impact(
            steel,
            ArmorImpactInput {
                incoming_dir: Vec3::NEG_X,
                surface_normal: Vec3::X,
                damage_kind: DamageKind::KineticAp,
                caliber_mm: 20.0,
                penetration: 10.0,
                raw_damage: 5.0,
                plate: era_plate,
                is_tandem: false,
            },
        );
        assert!(!tiny.era_triggered);

        let breached = evaluate_armor_impact(
            steel,
            ArmorImpactInput {
                incoming_dir: Vec3::NEG_X,
                surface_normal: Vec3::X,
                damage_kind: DamageKind::KineticAp,
                caliber_mm: 380.0,
                penetration: 64.0,
                raw_damage: 100.0,
                plate: ArmorPlateState {
                    durability: 0,
                    ..era_plate
                },
                is_tandem: false,
            },
        );
        assert!(!breached.era_triggered && breached.outcome == ArmorOutcomeKind::Penetrated);

        let cracked = evaluate_armor_impact(
            steel,
            ArmorImpactInput {
                incoming_dir: Vec3::NEG_X,
                surface_normal: Vec3::X,
                damage_kind: DamageKind::KineticAp,
                caliber_mm: 180.0,
                penetration: 48.0,
                raw_damage: 100.0,
                plate: ArmorPlateState {
                    thickness: PlateThickness::Full,
                    durability: 2,
                    reactive_armed: false,
                    spall_liner: false,
                },
                is_tandem: false,
            },
        );
        let pristine = evaluate_armor_impact(
            steel,
            ArmorImpactInput {
                incoming_dir: Vec3::NEG_X,
                surface_normal: Vec3::X,
                damage_kind: DamageKind::KineticAp,
                caliber_mm: 180.0,
                penetration: 48.0,
                raw_damage: 100.0,
                plate: ArmorPlateState::full_pristine(),
                is_tandem: false,
            },
        );
        assert!(cracked.penetrating_damage > pristine.penetrating_damage);
    }

    #[test]
    fn sloped_runic_steel_ricochets_grazing_ap_but_800mm_leviathan_overmatches_light_hull() {
        let cfg = BalanceConfig::embedded_default().unwrap();
        let steel = cfg.find_material("solid_runic_steel").unwrap();
        let light = cfg.find_material("light_timber_brass").unwrap();

        let make_angle = |deg: f32| {
            let r = deg.to_radians();
            Vec3::new(-r.cos(), -r.sin(), 0.0)
        };
        let ap_ric = evaluate_armor_impact(
            steel,
            ArmorImpactInput {
                incoming_dir: make_angle(58.5),
                surface_normal: Vec3::X,
                damage_kind: DamageKind::KineticAp,
                caliber_mm: 380.0,
                penetration: 64.0,
                raw_damage: 100.0,
                plate: ArmorPlateState::full_pristine(),
                is_tandem: false,
            },
        );
        assert_eq!(ap_ric.outcome, ArmorOutcomeKind::Ricochet);
        assert_eq!(ap_ric.penetrating_damage, 0.0);
        assert!(ap_ric.deflected_dir.x > 0.25);

        let rail_pen = evaluate_armor_impact(
            steel,
            ArmorImpactInput {
                incoming_dir: make_angle(62.0),
                surface_normal: Vec3::X,
                damage_kind: DamageKind::KineticRailgun,
                caliber_mm: 180.0,
                penetration: 140.0,
                raw_damage: 100.0,
                plate: ArmorPlateState::full_pristine(),
                is_tandem: false,
            },
        );
        assert_eq!(rail_pen.outcome, ArmorOutcomeKind::Penetrated);

        let over = evaluate_armor_impact(
            light,
            ArmorImpactInput {
                incoming_dir: make_angle(74.0),
                surface_normal: Vec3::X,
                damage_kind: DamageKind::KineticAp,
                caliber_mm: 800.0,
                penetration: 115.0,
                raw_damage: 250.0,
                plate: ArmorPlateState::full_pristine(),
                is_tandem: false,
            },
        );
        assert_eq!(over.outcome, ArmorOutcomeKind::Overmatched);
        assert!(over.penetrating_damage > 180.0);
    }

    #[test]
    fn live_chunk_durability_wear_era_consumption_pen_persistence_and_drydock_rearm() {
        let cfg = BalanceConfig::embedded_default().unwrap();
        let mut chunk = VoxelMaterialChunk::new();
        // Full 16-bit bitfield roundtrip + Air/out-of-range sanitization.
        chunk.set_plate(2, 4, 4, 2, PlateThickness::Half, 5, true, true);
        assert_eq!(chunk.material_id(2, 4, 4), 2);
        assert_eq!(chunk.thickness(2, 4, 4), PlateThickness::Half);
        assert_eq!(chunk.slope_hint(2, 4, 4), 5);
        assert_eq!(chunk.durability(2, 4, 4), 15);
        assert!(chunk.is_reactive_armed(2, 4, 4));
        assert!(chunk.plate_state(2, 4, 4).spall_liner);

        chunk.set_plate(0, 0, 0, 0, PlateThickness::Full, 0, true, true);
        assert!(!chunk.is_reactive_armed(0, 0, 0));
        chunk.set_plate(0, 0, 1, 16, PlateThickness::Full, 0, true, true);
        assert_eq!(chunk.durability(0, 0, 1), 0);

        // Two-layer ERA cladding (Quarter Runic-Steel with ERA at x=2) + Full backing steel at x=3:
        // Outer ERA penalty persists to backing steel, stopping non-tandem 380mm AP!
        let mut era_stack = VoxelMaterialChunk::new();
        era_stack.set_plate(2, 4, 4, 2, PlateThickness::Quarter, 0, true, false);
        era_stack.set_plate(3, 4, 4, 2, PlateThickness::Full, 0, false, false);
        let hit_stack = era_stack.raymarch_penetration_mut(
            &cfg,
            Vec3::new(0.1, 4.5, 4.5),
            Vec3::X,
            8.0,
            DamageKind::KineticAp,
            380.0,
            64.0,
            140.0,
            false,
        );
        assert_eq!(hit_stack.era_detonations, 1);
        assert_eq!(hit_stack.final_outcome, ArmorOutcomeKind::Stopped);
        assert!(!era_stack.is_reactive_armed(2, 4, 4));

        // Single Drydock call with max_ops >= 2 welds durability AND re-arms spent ERA in one step!
        let (rep, era) = era_stack.repair_chunk_step(4);
        assert!(rep >= 1 && era == 1);
        assert_eq!(era_stack.durability(2, 4, 4), 15);
        assert!(era_stack.is_reactive_armed(2, 4, 4));
    }

    #[test]
    fn dda_voxel_chunk_conserves_energy_across_quarter_plates_and_skips_breached_air() {
        let cfg = BalanceConfig::embedded_default().unwrap();

        // Empty/breached chunk returns Penetrated with full remaining_damage.
        let empty = VoxelMaterialChunk::new();
        let air_hit = empty.raymarch_penetration(
            &cfg,
            Vec3::new(0.1, 4.5, 4.5),
            Vec3::X,
            8.0,
            DamageKind::KineticAp,
            380.0,
            64.0,
            100.0,
            false,
        );
        assert_eq!(air_hit.layers_hit, 0);
        assert_eq!(air_hit.final_outcome, ArmorOutcomeKind::Penetrated);
        assert_eq!(air_hit.remaining_damage, 100.0);

        // 4 Quarter light plates hit by 250-dmg 800mm Leviathan: total_hull + remaining MUST NOT exceed 250!
        let mut quarters = VoxelMaterialChunk::new();
        for x in 2..=5 {
            quarters.set_plate(x, 4, 4, 1, PlateThickness::Quarter, 0, false, false);
        }
        let q_res = quarters.raymarch_penetration(
            &cfg,
            Vec3::new(0.1, 4.5, 4.5),
            Vec3::X,
            10.0,
            DamageKind::KineticAp,
            800.0,
            115.0,
            250.0,
            false,
        );
        assert_eq!(q_res.layers_hit, 4);
        assert!(
            q_res.total_hull_damage + q_res.remaining_damage <= 250.01,
            "strict energy conservation violated: hull={} + rem={} > 250",
            q_res.total_hull_damage,
            q_res.remaining_damage
        );
    }
}
