//! Modular Big Cannons & Customizable Kinetic Weapons: Naval Multi-Barrel Turrets (Twin, Triple,
//! Quad, Quintuple, Sextuple+ across calibers & lengths), Railguns, Multi-Barrel Rotary
//! Autocannons, Particle Accelerators, and Energy Beam Cannons with rail-fed autoloader queues,
//! active liquid cooling, and Sable recoil impulse calculation (D-010, D-012, D-013).

use std::collections::VecDeque;

use glam::Vec3;

use crate::fluid::{FluidKind, FluidVessel};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum CannonKind {
    KineticRailgun = 0,
    ParticleAccelerator = 1,
    EnergyBeamCannon = 2,
    RotaryAutocannon = 3,
    NavalBigCannon = 4,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum CannonState {
    Idle = 0,
    Charging = 1,
    Firing = 2,
    QuenchedCooldown = 3,
}

/// Naval and modular gun caliber tiers scaling shell energy, recoil, and thermal mass (D-013).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum CaliberTier {
    Light100mm = 0,
    Cruiser203mm = 1,
    Battleship380mm = 2,
    Dreadnought460mm = 3,
    Leviathan800mm = 4,
}

impl CaliberTier {
    pub const fn caliber_mm(self) -> u32 {
        match self {
            CaliberTier::Light100mm => 100,
            CaliberTier::Cruiser203mm => 203,
            CaliberTier::Battleship380mm => 380,
            CaliberTier::Dreadnought460mm => 460,
            CaliberTier::Leviathan800mm => 800,
        }
    }

    pub const fn energy_scale(self) -> f32 {
        match self {
            CaliberTier::Light100mm => 0.55,
            CaliberTier::Cruiser203mm => 1.0,
            CaliberTier::Battleship380mm => 2.15,
            CaliberTier::Dreadnought460mm => 3.4,
            CaliberTier::Leviathan800mm => 7.5,
        }
    }

    pub const fn recoil_scale(self) -> f32 {
        match self {
            CaliberTier::Light100mm => 0.45,
            CaliberTier::Cruiser203mm => 1.0,
            CaliberTier::Battleship380mm => 2.4,
            CaliberTier::Dreadnought460mm => 3.85,
            CaliberTier::Leviathan800mm => 9.2,
        }
    }
}

/// Multi-barrel naval salvo behavior: synchronized full broadside vs staggered ripple fire (D-013).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum FireMode {
    StaggeredRipple = 0,
    SynchronizedBroadside = 1,
}

/// Custom ammunition payloads fabricated in shipboard Create munitions workshops and fed via
/// carriable crates or automated brass ammo-loading rails (D-012).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum AmmoKind {
    StandardAp = 0,
    HighExplosive = 1,
    FlakAirburst = 2,
    EmpCanister = 3,
    CrystalSabot = 4,
    HoneyIncendiary = 5,
}

impl AmmoKind {
    pub const fn energy_multiplier(self) -> f32 {
        match self {
            AmmoKind::StandardAp => 1.0,
            AmmoKind::HighExplosive => 1.15,
            AmmoKind::FlakAirburst => 0.85,
            AmmoKind::EmpCanister => 0.75,
            AmmoKind::CrystalSabot => 1.45,
            AmmoKind::HoneyIncendiary => 1.05,
        }
    }

    pub const fn recoil_multiplier(self) -> f32 {
        match self {
            AmmoKind::StandardAp => 1.0,
            AmmoKind::HighExplosive => 1.1,
            AmmoKind::FlakAirburst => 0.9,
            AmmoKind::EmpCanister => 0.85,
            AmmoKind::CrystalSabot => 1.25,
            AmmoKind::HoneyIncendiary => 0.95,
        }
    }

    pub const fn is_emp(self) -> bool {
        matches!(self, AmmoKind::EmpCanister)
    }
}

#[derive(Debug, Clone, Copy)]
pub struct CannonShotOutput {
    /// Effective shot kinetic / particle / beam energy in MJ (total across all barrels fired in this salvo).
    pub energy_mj: f32,
    /// Muzzle velocity in blocks/sec (for beams, represents effective range / coherence factor).
    pub muzzle_velocity: f32,
    /// Total recoil impulse magnitude (N·s) to apply opposite the barrel axis on the host Sable rigid body.
    pub recoil_impulse_ns: f32,
    /// Number of barrels discharged in this firing event (`1` for single/staggered, `2..=8` for naval broadsides).
    pub barrels_fired: u32,
    /// Consumed ammunition payload for the lead barrel (`None` for pure energy/particle lances).
    pub ammo: Option<AmmoKind>,
}

#[derive(Debug, Clone)]
pub struct ModularCannon {
    pub sub_level_id: u64,
    pub kind: CannonKind,
    pub caliber: CaliberTier,
    pub fire_mode: FireMode,
    pub state: CannonState,
    /// Number of modular barrel segments, accelerator coils, rail segments, or beam amplifier chambers.
    pub barrel_length: u32,
    /// Number of parallel/rotary barrels (`1..=8`: single, twin, triple, quad, quintuple, sextuple+).
    pub barrel_count: u32,
    /// Number of focusing lenses / magnetic collars (tightens spread / beam coherence).
    pub lens_count: u32,
    /// Stored capacitor / breech readiness / rotary spin-up in `[0.0, 1.0]`.
    pub charge: f32,
    /// Barrel core temperature in Kelvin.
    pub barrel_temp_k: f32,
    /// Thermal quench threshold in Kelvin; exceeding triggers forced cooldown.
    pub quench_temp_k: f32,
    /// Whether viscous honey recoil dampers are mounted on the breech carriage.
    pub honey_recoil_dampers: bool,
    /// Max rounds held in the rail-fed / manual breech autoloader queue.
    pub autoloader_capacity: usize,
    autoloader_queue: VecDeque<AmmoKind>,
}

impl ModularCannon {
    pub fn new(sub_level_id: u64, kind: CannonKind, barrel_length: u32, lens_count: u32) -> Self {
        let default_barrels = match kind {
            CannonKind::RotaryAutocannon => 6,
            CannonKind::NavalBigCannon => 3, // Classic triple naval turret default
            _ => 1,
        };
        let default_cap = match kind {
            CannonKind::RotaryAutocannon => 64,
            CannonKind::NavalBigCannon => 24,
            CannonKind::KineticRailgun => 8,
            CannonKind::ParticleAccelerator | CannonKind::EnergyBeamCannon => 0,
        };
        let default_caliber = match kind {
            CannonKind::RotaryAutocannon => CaliberTier::Light100mm,
            CannonKind::NavalBigCannon => CaliberTier::Battleship380mm,
            _ => CaliberTier::Cruiser203mm,
        };
        let default_fire_mode = match kind {
            CannonKind::NavalBigCannon => FireMode::SynchronizedBroadside,
            _ => FireMode::StaggeredRipple,
        };
        Self {
            sub_level_id,
            kind,
            caliber: default_caliber,
            fire_mode: default_fire_mode,
            state: CannonState::Idle,
            barrel_length: barrel_length.max(1),
            barrel_count: default_barrels,
            lens_count,
            charge: 0.0,
            barrel_temp_k: 295.0,
            quench_temp_k: match kind {
                CannonKind::ParticleAccelerator => 1100.0,
                CannonKind::EnergyBeamCannon => 950.0,
                CannonKind::KineticRailgun => 1250.0,
                CannonKind::RotaryAutocannon => 1050.0,
                CannonKind::NavalBigCannon => 1350.0,
            },
            honey_recoil_dampers: false,
            autoloader_capacity: default_cap,
            autoloader_queue: VecDeque::with_capacity(default_cap),
        }
    }

    /// Configure barrel count (`1..=8`: Single, Twin, Triple, Quad, Quintuple, Sextuple, Septuple, Octuple).
    pub fn with_barrels(mut self, count: u32) -> Self {
        self.barrel_count = count.clamp(1, 8);
        self
    }

    pub fn with_caliber(mut self, caliber: CaliberTier) -> Self {
        self.caliber = caliber;
        self
    }

    pub fn with_fire_mode(mut self, mode: FireMode) -> Self {
        self.fire_mode = mode;
        self
    }

    pub fn requires_ammo(&self) -> bool {
        matches!(
            self.kind,
            CannonKind::KineticRailgun | CannonKind::RotaryAutocannon | CannonKind::NavalBigCannon
        )
    }

    /// Feed one shell into the breech autoloader queue (via brass ammo rail or manual crate carry).
    pub fn load_ammo(&mut self, ammo: AmmoKind) -> bool {
        if self.autoloader_queue.len() >= self.autoloader_capacity {
            return false;
        }
        self.autoloader_queue.push_back(ammo);
        true
    }

    pub fn ammo_count(&self) -> usize {
        self.autoloader_queue.len()
    }

    /// Charge capacitors / breech cycle / rotary spin-up and exchange heat with attached coolant jacket.
    pub fn step_charge_and_cooling(
        &mut self,
        dt: f32,
        flux_input_mw: f32,
        mut coolant: Option<&mut FluidVessel>,
    ) {
        if self.state == CannonState::QuenchedCooldown {
            self.charge = (self.charge - 0.5 * dt).max(0.0);
        } else if flux_input_mw > 0.0 {
            let energy_cap = match self.kind {
                CannonKind::RotaryAutocannon => 2.5 + (self.barrel_count as f32) * 0.4,
                CannonKind::NavalBigCannon => {
                    (6.0 + (self.barrel_length as f32) * 1.6) * self.caliber.energy_scale().sqrt()
                }
                _ => 10.0 + (self.barrel_length as f32) * 3.5,
            };
            self.charge = (self.charge + (flux_input_mw * dt) / energy_cap).clamp(0.0, 1.0);
            self.state = if self.charge > 0.01 {
                CannonState::Charging
            } else {
                CannonState::Idle
            };
            let charge_heat_factor = match self.kind {
                CannonKind::RotaryAutocannon | CannonKind::NavalBigCannon => 0.08,
                _ => 0.45,
            };
            self.barrel_temp_k += flux_input_mw * charge_heat_factor * dt;
        }

        // Convective liquid cooling from attached Coolant Jacket vessel (transfers heat into the fluid!).
        let ambient_k = 295.0;
        let mut heat_removed_kw = (self.barrel_temp_k - ambient_k).max(0.0) * 0.35;
        if let Some(vessel) = coolant.as_deref_mut() {
            let props = vessel.fluid.properties();
            let temp_diff = (self.barrel_temp_k - vessel.temperature_k).max(0.0);
            let flow_factor = match vessel.fluid {
                FluidKind::CryoCoolant => 3.4,
                FluidKind::Water => 2.1,
                FluidKind::MoltenModerator => 1.8,
                FluidKind::Honey => 1.45,
                FluidKind::Steam => 0.4,
            };
            let fluid_transfer_kw = temp_diff * flow_factor * props.heat_capacity * vessel.fill_fraction;
            heat_removed_kw += fluid_transfer_kw;
            vessel.step(dt, fluid_transfer_kw, Vec3::ZERO);
        }

        let barrel_thermal_mass = (8.0 + (self.barrel_length as f32) * 2.2)
            * (self.barrel_count as f32).powf(0.65)
            * self.caliber.energy_scale().sqrt();
        self.barrel_temp_k = (self.barrel_temp_k - (heat_removed_kw * dt) / barrel_thermal_mass)
            .clamp(ambient_k, 3500.0);

        if self.barrel_temp_k >= self.quench_temp_k {
            self.state = CannonState::QuenchedCooldown;
        } else if self.state == CannonState::QuenchedCooldown
            && self.barrel_temp_k <= self.quench_temp_k * 0.65
        {
            self.state = CannonState::Idle;
        }
    }

    /// Discharge the modular weapon (single shot, staggered ripple, or synchronized multi-barrel broadside).
    pub fn fire(&mut self) -> Option<CannonShotOutput> {
        if self.state == CannonState::QuenchedCooldown || self.charge < 0.25 {
            return None;
        }

        let requested_barrels = match (self.kind, self.fire_mode) {
            (CannonKind::NavalBigCannon, FireMode::SynchronizedBroadside)
            | (CannonKind::KineticRailgun, FireMode::SynchronizedBroadside) => self.barrel_count,
            _ => 1,
        };

        let mut barrels_fired = 0u32;
        let mut lead_ammo: Option<AmmoKind> = None;
        let mut ammo_energy_sum = 0.0f32;
        let mut ammo_recoil_sum = 0.0f32;

        if self.requires_ammo() {
            for _ in 0..requested_barrels {
                if let Some(shell) = self.autoloader_queue.pop_front() {
                    if lead_ammo.is_none() {
                        lead_ammo = Some(shell);
                    }
                    ammo_energy_sum += shell.energy_multiplier();
                    ammo_recoil_sum += shell.recoil_multiplier();
                    barrels_fired += 1;
                } else {
                    break;
                }
            }
            if barrels_fired == 0 {
                return None;
            }
        } else {
            barrels_fired = 1;
            ammo_energy_sum = 1.0;
            ammo_recoil_sum = 1.0;
        }

        let len = self.barrel_length as f32;
        let lens_bonus = 1.0 + (self.lens_count as f32) * 0.12;
        let length_scale = len.powf(0.82);
        let cal_e = self.caliber.energy_scale();
        let cal_r = self.caliber.recoil_scale();

        let (energy_mj, muzzle_velocity, base_recoil, charge_consumed) = match self.kind {
            CannonKind::KineticRailgun => (
                12.0 * length_scale * cal_e * self.charge * ammo_energy_sum,
                85.0 + 28.0 * length_scale * self.charge,
                420.0 * length_scale * cal_r * self.charge * ammo_recoil_sum,
                self.charge,
            ),
            CannonKind::NavalBigCannon => (
                10.5 * length_scale * cal_e * self.charge * ammo_energy_sum,
                68.0 + 22.0 * length_scale * self.charge,
                390.0 * length_scale * cal_r * self.charge * ammo_recoil_sum,
                if self.fire_mode == FireMode::SynchronizedBroadside {
                    self.charge
                } else {
                    (self.charge / (self.barrel_count as f32)).min(self.charge)
                },
            ),
            CannonKind::RotaryAutocannon => (
                2.4 * length_scale * ammo_energy_sum,
                60.0 + 14.0 * length_scale,
                68.0 * length_scale * ammo_recoil_sum,
                0.0, // Rotary autocannons stay spun up while Create RPM/SU drives them.
            ),
            CannonKind::ParticleAccelerator => (
                22.0 * length_scale * lens_bonus * self.charge,
                160.0 + 55.0 * length_scale * self.charge,
                310.0 * length_scale * self.charge,
                self.charge,
            ),
            CannonKind::EnergyBeamCannon => (
                16.0 * length_scale * lens_bonus * self.charge,
                90.0 + 35.0 * lens_bonus * length_scale,
                65.0 * length_scale * self.charge,
                self.charge,
            ),
        };

        let recoil_impulse_ns = if self.honey_recoil_dampers {
            base_recoil * 0.58
        } else {
            base_recoil
        };

        // Multi-barrel assemblies distribute shot heat across barrels.
        let heat_spread = (self.barrel_count as f32).powf(0.65);
        self.barrel_temp_k += (energy_mj * 9.5) / heat_spread;
        self.charge = (self.charge - charge_consumed).max(0.0);
        self.state = if self.barrel_temp_k >= self.quench_temp_k {
            CannonState::QuenchedCooldown
        } else {
            CannonState::Firing
        };

        Some(CannonShotOutput {
            energy_mj,
            muzzle_velocity,
            recoil_impulse_ns,
            barrels_fired,
            ammo: lead_ammo,
        })
    }
}
