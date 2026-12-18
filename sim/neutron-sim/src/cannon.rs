//! Modular Big Cannons & Customizable Kinetic Weapons: length-scaled Railguns, Multi-Barrel
//! Rotary Autocannons, Particle Accelerators, and Energy Beam Cannons with rail-fed autoloader
//! queues, active liquid cooling, and Sable recoil impulse calculation (D-010, D-012).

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
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum CannonState {
    Idle = 0,
    Charging = 1,
    Firing = 2,
    QuenchedCooldown = 3,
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
    /// Effective shot kinetic / particle / beam energy in MJ.
    pub energy_mj: f32,
    /// Muzzle velocity in blocks/sec (for beams, represents effective range / coherence factor).
    pub muzzle_velocity: f32,
    /// Recoil impulse magnitude (N·s) to apply opposite the barrel axis on the host Sable rigid body.
    pub recoil_impulse_ns: f32,
    /// Consumed ammunition payload for kinetic/railgun weapons (`None` for pure energy/particle lances).
    pub ammo: Option<AmmoKind>,
}

#[derive(Debug, Clone)]
pub struct ModularCannon {
    pub sub_level_id: u64,
    pub kind: CannonKind,
    pub state: CannonState,
    /// Number of modular accelerator coils, rail segments, or beam amplifier barrels.
    pub barrel_length: u32,
    /// Number of parallel/rotary barrels (`1..=8`; spreads firing heat across rotary clusters).
    pub barrel_count: u32,
    /// Number of focusing lenses / magnetic collars (tightens spread / beam coherence).
    pub lens_count: u32,
    /// Stored capacitor / cyclotron ring charge in `[0.0, 1.0]`.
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
        let default_barrels = if kind == CannonKind::RotaryAutocannon { 6 } else { 1 };
        let default_cap = match kind {
            CannonKind::RotaryAutocannon => 64,
            CannonKind::KineticRailgun => 8,
            CannonKind::ParticleAccelerator | CannonKind::EnergyBeamCannon => 0,
        };
        Self {
            sub_level_id,
            kind,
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
            },
            honey_recoil_dampers: false,
            autoloader_capacity: default_cap,
            autoloader_queue: VecDeque::with_capacity(default_cap),
        }
    }

    pub fn with_barrels(mut self, count: u32) -> Self {
        self.barrel_count = count.clamp(1, 8);
        self
    }

    pub fn requires_ammo(&self) -> bool {
        matches!(
            self.kind,
            CannonKind::KineticRailgun | CannonKind::RotaryAutocannon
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

    /// Charge capacitors / rotary spin-up and exchange convective heat with attached coolant jacket.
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
                _ => 10.0 + (self.barrel_length as f32) * 3.5,
            };
            self.charge = (self.charge + (flux_input_mw * dt) / energy_cap).clamp(0.0, 1.0);
            self.state = if self.charge > 0.01 {
                CannonState::Charging
            } else {
                CannonState::Idle
            };
            // Charging accelerator coils generates ohmic waste heat proportional to input power.
            let charge_heat_factor = if self.kind == CannonKind::RotaryAutocannon {
                0.08
            } else {
                0.45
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

        let barrel_thermal_mass =
            8.0 + (self.barrel_length as f32) * 2.2 * (self.barrel_count as f32).powf(0.65);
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

    /// Discharge the modular weapon. Returns `None` if quenched, under-charged, or out of ammo.
    pub fn fire(&mut self) -> Option<CannonShotOutput> {
        if self.state == CannonState::QuenchedCooldown || self.charge < 0.25 {
            return None;
        }

        let ammo = if self.requires_ammo() {
            Some(self.autoloader_queue.pop_front()?)
        } else {
            None
        };

        let len = self.barrel_length as f32;
        let lens_bonus = 1.0 + (self.lens_count as f32) * 0.12;
        let length_scale = len.powf(0.82);
        let ammo_energy = ammo.map_or(1.0, AmmoKind::energy_multiplier);
        let ammo_recoil = ammo.map_or(1.0, AmmoKind::recoil_multiplier);

        let (energy_mj, muzzle_velocity, base_recoil, charge_consumed) = match self.kind {
            CannonKind::KineticRailgun => (
                12.0 * length_scale * self.charge * ammo_energy,
                85.0 + 28.0 * length_scale * self.charge,
                420.0 * length_scale * self.charge * ammo_recoil,
                self.charge,
            ),
            CannonKind::RotaryAutocannon => (
                2.4 * length_scale * ammo_energy,
                60.0 + 14.0 * length_scale,
                68.0 * length_scale * ammo_recoil,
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

        // Multi-barrel rotary assemblies distribute shot heat across barrels.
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
            ammo,
        })
    }
}
