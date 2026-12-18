//! Modular Big Cannons: length-scaled Railguns, Particle Accelerators, and Energy Beam Cannons
//! with active liquid cooling and Sable recoil impulse calculation (D-010).

use glam::Vec3;

use crate::fluid::{FluidKind, FluidVessel};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum CannonKind {
    KineticRailgun = 0,
    ParticleAccelerator = 1,
    EnergyBeamCannon = 2,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum CannonState {
    Idle = 0,
    Charging = 1,
    Firing = 2,
    QuenchedCooldown = 3,
}

#[derive(Debug, Clone, Copy)]
pub struct CannonShotOutput {
    /// Effective shot kinetic / particle / beam energy in MJ.
    pub energy_mj: f32,
    /// Muzzle velocity in blocks/sec (for beams, represents effective range / coherence factor).
    pub muzzle_velocity: f32,
    /// Recoil impulse magnitude (N·s) to apply opposite the barrel axis on the host Sable rigid body.
    pub recoil_impulse_ns: f32,
}

#[derive(Debug, Clone)]
pub struct ModularCannon {
    pub sub_level_id: u64,
    pub kind: CannonKind,
    pub state: CannonState,
    /// Number of modular accelerator coils, rail segments, or beam amplifier barrels.
    pub barrel_length: u32,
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
}

impl ModularCannon {
    pub fn new(sub_level_id: u64, kind: CannonKind, barrel_length: u32, lens_count: u32) -> Self {
        Self {
            sub_level_id,
            kind,
            state: CannonState::Idle,
            barrel_length: barrel_length.max(1),
            lens_count,
            charge: 0.0,
            barrel_temp_k: 295.0,
            quench_temp_k: match kind {
                CannonKind::ParticleAccelerator => 1100.0,
                CannonKind::EnergyBeamCannon => 950.0,
                CannonKind::KineticRailgun => 1250.0,
            },
            honey_recoil_dampers: false,
        }
    }

    /// Charge rate slows slightly with longer barrels (more magnetic/ring energy to spin up).
    pub fn step_charge_and_cooling(
        &mut self,
        dt: f32,
        flux_input_mw: f32,
        mut coolant: Option<&mut FluidVessel>,
    ) {
        if self.state == CannonState::QuenchedCooldown {
            self.charge = (self.charge - 0.5 * dt).max(0.0);
        } else if flux_input_mw > 0.0 {
            let energy_cap = 10.0 + (self.barrel_length as f32) * 3.5;
            self.charge = (self.charge + (flux_input_mw * dt) / energy_cap).clamp(0.0, 1.0);
            self.state = if self.charge > 0.01 {
                CannonState::Charging
            } else {
                CannonState::Idle
            };
            // Charging accelerator coils generates ohmic waste heat proportional to barrel length.
            self.barrel_temp_k += flux_input_mw * 0.45 * dt;
        }

        // Convective liquid cooling from attached Coolant Jacket vessel (transfers heat into the fluid!).
        let ambient_k = 295.0;
        let mut heat_removed_kw = (self.barrel_temp_k - ambient_k).max(0.0) * 0.35;
        if let Some(vessel) = coolant.as_deref_mut() {
            let props = vessel.fluid.properties();
            let temp_diff = (self.barrel_temp_k - vessel.temperature_k).max(0.0);
            // Low-viscosity coolants circulate fast; cryo cools hardest; honey absorbs sudden spikes.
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

        let barrel_thermal_mass = 8.0 + (self.barrel_length as f32) * 2.2;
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

    /// Discharge the modular cannon. Returns `None` if quenched or under minimum charge.
    pub fn fire(&mut self) -> Option<CannonShotOutput> {
        if self.state == CannonState::QuenchedCooldown || self.charge < 0.25 {
            return None;
        }

        let len = self.barrel_length as f32;
        let lens_bonus = 1.0 + (self.lens_count as f32) * 0.12;
        let length_scale = len.powf(0.82);

        let (energy_mj, muzzle_velocity, base_recoil) = match self.kind {
            CannonKind::KineticRailgun => (
                12.0 * length_scale * self.charge,
                85.0 + 28.0 * length_scale * self.charge,
                420.0 * length_scale * self.charge,
            ),
            CannonKind::ParticleAccelerator => (
                22.0 * length_scale * lens_bonus * self.charge,
                160.0 + 55.0 * length_scale * self.charge,
                310.0 * length_scale * self.charge,
            ),
            CannonKind::EnergyBeamCannon => (
                16.0 * length_scale * lens_bonus * self.charge,
                90.0 + 35.0 * lens_bonus * length_scale,
                65.0 * length_scale * self.charge,
            ),
        };

        let recoil_impulse_ns = if self.honey_recoil_dampers {
            base_recoil * 0.58
        } else {
            base_recoil
        };

        self.barrel_temp_k += energy_mj * 9.5;
        self.charge = 0.0;
        self.state = if self.barrel_temp_k >= self.quench_temp_k {
            CannonState::QuenchedCooldown
        } else {
            CannonState::Firing
        };

        Some(CannonShotOutput {
            energy_mj,
            muzzle_velocity,
            recoil_impulse_ns,
        })
    }
}
