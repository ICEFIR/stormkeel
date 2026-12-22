//! Physical liquid & thermal vessel simulation (Honey viscous turbines, coolants, steam, sloshing; D-005).

use glam::Vec3;
use serde::{Deserialize, Serialize};

use crate::state_hash::{hashed, hashed_as_number, SHARE};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[repr(u8)]
pub enum FluidKind {
    Water = 0,
    Honey = 1,
    CryoCoolant = 2,
    Steam = 3,
    MoltenModerator = 4,
}

hashed_as_number!(FluidKind);

#[derive(Debug, Clone, Copy)]
pub struct FluidProperties {
    /// Dynamic viscosity in Pa·s (higher = stronger torque coupling & slosh damping).
    pub viscosity_pas: f32,
    /// Specific heat capacity in kJ/(kg·K).
    pub heat_capacity: f32,
    /// Density in kg/m³.
    pub density: f32,
    /// Boiling point in Kelvin.
    pub boiling_k: f32,
}

impl FluidKind {
    pub const fn properties(self) -> FluidProperties {
        match self {
            FluidKind::Water => FluidProperties {
                viscosity_pas: 0.001,
                heat_capacity: 4.18,
                density: 1000.0,
                boiling_k: 373.15,
            },
            FluidKind::Honey => FluidProperties {
                viscosity_pas: 2.5,
                heat_capacity: 2.45,
                density: 1420.0,
                boiling_k: 430.0,
            },
            FluidKind::CryoCoolant => FluidProperties {
                viscosity_pas: 0.0004,
                heat_capacity: 5.6,
                density: 820.0,
                boiling_k: 210.0,
            },
            FluidKind::Steam => FluidProperties {
                viscosity_pas: 0.000012,
                heat_capacity: 2.01,
                density: 0.6,
                boiling_k: 373.15,
            },
            FluidKind::MoltenModerator => FluidProperties {
                viscosity_pas: 0.045,
                heat_capacity: 3.1,
                density: 2350.0,
                boiling_k: 1450.0,
            },
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct FluidVessel {
    pub sub_level_id: u64,
    pub fluid: FluidKind,
    pub fill_fraction: f32,
    pub volume_m3: f32,
    pub temperature_k: f32,
    pub pressure_kpa: f32,
    /// Current ship-local sloshing center-of-mass offset fed back to Sable rigid bodies.
    pub slosh_offset: Vec3,
    pub slosh_vel: Vec3,
}

/// How far the fluid can move off the middle.
const MAX_SLOSH: f32 = 0.45;

hashed!(FluidVessel {
    sub_level_id, fluid, fill_fraction in SHARE, volume_m3 in 0.0..=1e9, temperature_k in 0.0..=1e4, pressure_kpa in 0.0..=1e6,
    slosh_offset in -0.5..=0.5, slosh_vel in -1e3..=1e3, // the first is MAX_SLOSH and a little for rounding
});

impl FluidVessel {
    pub fn new(sub_level_id: u64, fluid: FluidKind, volume_m3: f32, fill_fraction: f32) -> Self {
        Self {
            sub_level_id,
            fluid,
            fill_fraction: fill_fraction.clamp(0.0, 1.0),
            volume_m3: volume_m3.max(0.1),
            temperature_k: 295.0,
            pressure_kpa: 101.3,
            slosh_offset: Vec3::ZERO,
            slosh_vel: Vec3::ZERO,
        }
    }

    /// Estimate viscous turbine power output (Flux/tick) given pump/shaft angular speed `omega_rad_s`.
    pub fn viscous_turbine_output(&self, omega_rad_s: f32) -> f32 {
        let props = self.fluid.properties();
        // High-viscosity fluids like honey couple strongly at moderate RPM; low-viscosity fluids need pressure/steam.
        let coupling = (props.viscosity_pas.ln_1p() * 18.0 + 0.35) * self.fill_fraction;
        (coupling * omega_rad_s.abs() * (self.pressure_kpa / 101.3)).max(0.0)
    }

    /// Step thermal exchange and damped slosh oscillation under ship lateral acceleration `craft_accel`.
    pub fn step(&mut self, dt: f32, heat_input_kw: f32, craft_accel: Vec3) {
        let props = self.fluid.properties();
        let mass_kg = (self.volume_m3 * self.fill_fraction * props.density).max(1.0);
        let delta_t = (heat_input_kw * dt) / (mass_kg * props.heat_capacity);
        self.temperature_k = (self.temperature_k + delta_t).clamp(50.0, 3500.0);

        // Pressurize as fluid approaches/passes boiling point.
        if self.temperature_k > props.boiling_k {
            let superheat = self.temperature_k - props.boiling_k;
            self.pressure_kpa = 101.3 + superheat * 4.5 * self.fill_fraction;
        } else {
            self.pressure_kpa = (self.pressure_kpa - 15.0 * dt).max(101.3);
        }

        // Viscous-damped harmonic sloshing (honey damps far faster than water/cryo!).
        let damping = (1.2 + props.viscosity_pas * 3.5).min(18.0);
        let spring_k = 6.0;
        let slosh_accel = -craft_accel * 0.08 - self.slosh_offset * spring_k - self.slosh_vel * damping;
        self.slosh_vel += slosh_accel * dt;
        self.slosh_offset = (self.slosh_offset + self.slosh_vel * dt).clamp_length_max(MAX_SLOSH);
    }
}
