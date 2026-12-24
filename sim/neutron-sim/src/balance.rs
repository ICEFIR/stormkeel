//! Data-driven TOML balance configuration loader for `neutron-sim`.
//!
//! Loads from `config/balance/*.toml` on disk when iterating locally or falls back cleanly
//! to compile-time embedded defaults so bundled JNI native libraries need zero external paths.

use std::fs;
use std::path::Path;

use serde::{Deserialize, Serialize};

use crate::economy::Commodity;
use crate::cannon::CaliberTier;
use crate::factions::{FactionsConfig, EMBEDDED_FACTIONS};
use crate::great_works::WorksConfig;

const EMBEDDED_ECONOMY: &str = include_str!("../../../config/balance/economy.toml");
const EMBEDDED_WEAPONS: &str = include_str!("../../../config/balance/weapons.toml");
const EMBEDDED_SHIPS: &str = include_str!("../../../config/balance/ships.toml");
const EMBEDDED_MATERIALS: &str = include_str!("../../../config/balance/materials.toml");
const EMBEDDED_SHIELDS: &str = include_str!("../../../config/balance/shields.toml");
const EMBEDDED_MUNITIONS: &str = include_str!("../../../config/balance/munitions.toml");

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MilestonesCredits {
    pub skiff: u64,
    pub corvette: u64,
    pub cruiser: u64,
    pub dreadnought: u64,
    pub leviathan: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SoakTargets {
    pub min_faucet_sink_ratio: f64,
    pub max_faucet_sink_ratio: f64,
    pub min_corvette_hour: f64,
    pub max_corvette_hour: f64,
    pub min_cruiser_hour: f64,
    pub max_cruiser_hour: f64,
    pub min_dreadnought_hour: f64,
    pub max_dreadnought_hour: f64,
    pub min_city_turnover_per_hour: f64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct EconomySinks {
    pub docking_tariff_rate: f64,
    pub crew_wage_per_hour_skiff: u64,
    pub crew_wage_per_hour_corvette: u64,
    pub crew_wage_per_hour_cruiser: u64,
    pub crew_wage_per_hour_dreadnought: u64,
    pub repair_cost_fraction: f64,
    pub ammo_burn_credits_per_sortie: u64,
    pub war_attrition_rate_per_hour: f64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CommodityPrices {
    pub resonant_crystal: u64,
    pub honey_fluid: u64,
    pub wild_blossom_honey: u64,
    pub cryo_coolant: u64,
    pub artillery_shells: u64,
    pub physical_missiles: u64,
    pub arcane_charges: u64,
    pub tungsten_ore: u64,
    pub timber_weave: u64,
    pub salvage_scrap: u64,
}

impl CommodityPrices {
    pub fn as_array(&self) -> [u64; Commodity::COUNT] {
        [
            self.resonant_crystal.max(1),
            self.honey_fluid.max(1),
            self.wild_blossom_honey.max(1),
            self.cryo_coolant.max(1),
            self.artillery_shells.max(1),
            self.physical_missiles.max(1),
            self.arcane_charges.max(1),
            self.tungsten_ore.max(1),
            self.timber_weave.max(1),
            self.salvage_scrap.max(1),
        ]
    }
}

/// Care for a Leviathan: coal, food and parts, in Credits per hour on top of wages.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct UpkeepConfig {
    pub leviathan_fighting: u64,
    pub leviathan_trading: u64,
}

/// What each war changes for captains.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct WarConfig {
    /// Extra share of a fighting captain's running costs per war.
    pub running_cost_per_war: f64,
    /// Credits per hour and war, times the size of the ship.
    pub bounty_hunter_pay: u64,
    pub privateer_pay: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct EconomyConfig {
    pub milestones_credits: MilestonesCredits,
    pub soak_targets: SoakTargets,
    pub sinks: EconomySinks,
    pub upkeep: UpkeepConfig,
    pub war: WarConfig,
    pub great_works: WorksConfig,
    pub commodities: CommodityPrices,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct WeaponSpec {
    pub id: String,
    pub name: String,
    pub kind: String,
    pub caliber_mm: f32,
    pub penetration: f32,
    pub dps: f32,
    pub shield_mult: f32,
    pub armor_mult: f32,
    pub emp_mult: f32,
    pub interceptable: f32,
    pub range: f32,
    pub heat_per_sec: f32,
    pub ammo_cost_per_min: f32,
    #[serde(default)]
    pub aa_rating: f32,
    #[serde(default)]
    pub is_strike_wing: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct WeaponsConfig {
    pub weapon: Vec<WeaponSpec>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MaterialSpec {
    pub id: u8,
    pub key: String,
    pub name: String,
    pub mass_kg_m3: f32,
    pub thickness_mm: f32,
    pub kinetic_ac: f32,
    pub ricochet_angle_deg: f32,
    pub overmatch_ratio: f32,
    pub explosive_resist: f32,
    pub spall_damping: f32,
    pub energy_resist: f32,
    pub beam_reflectivity: f32,
    pub emp_resist: f32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MaterialsConfig {
    pub material: Vec<MaterialSpec>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ShieldTypeSpec {
    pub id: u8,
    pub key: String,
    pub name: String,
    pub capacity_scale: f32,
    pub recharge_scale: f32,
    pub kinetic_ap_mult: f32,
    pub kinetic_railgun_mult: f32,
    pub explosive_he_mult: f32,
    pub energy_beam_mult: f32,
    pub arcane_energy_mult: f32,
    pub emp_pulse_mult: f32,
    pub ricochet_angle_deg: f32,
    pub beam_reflect_prob: f32,
}

/// How every shield recharges, fades and breaks.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ShieldRules {
    pub quiet_seconds: f32,
    pub break_seconds: f32,
    pub return_share: f32,
    pub fade_share_per_sec: f32,
    pub max_bonus: f32,
    pub ground_reach: f32,
    pub gem_solid_share: f32,
}

/// What only the game needs. Java reads the same file; it is checked here with the rest.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MinecraftShieldRules {
    pub per_half_heart: f32,
    pub full_speed_rpm: f32,
    pub stress_per_rpm: f32,
    pub bounce_speed: f32,
    pub blast_per_block: f32,
    pub small_fireball: f32,
    pub large_fireball: f32,
    pub wither_skull: f32,
    pub wind_charge: f32,
    pub other_fireball: f32,
}

/// The shield of one maker before its crystal changes it.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ShieldMakerSpec {
    pub radius: f32,
    pub strength: f32,
    pub recharge_per_sec: f32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ShieldsConfig {
    pub rules: ShieldRules,
    pub projector: ShieldMakerSpec,
    pub fiorwing: ShieldMakerSpec,
    pub minecraft: MinecraftShieldRules,
    pub shield_type: Vec<ShieldTypeSpec>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ShellSpec {
    pub id: u8,
    pub key: String,
    pub name: String,
    pub damage_kind: String,
    pub fuse_kind: String,
    pub penetration_mult: f32,
    pub shield_mult: f32,
    pub spall_mult: f32,
    pub burst_damage_mult: f32,
    pub arming_thickness_mm: f32,
    pub proximity_radius_m: f32,
    pub is_tandem: bool,
    pub ammo_cost_mult: f32,
}

/// What one shot of a gun does. Its recoil follows from caliber and barrel, see `cannon.rs`.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct GunSpec {
    pub id: u8,
    pub key: String,
    pub name: String,
    /// One of the calibers in `cannon.rs`.
    pub caliber_mm: f32,
    /// In blocks, with the muzzle.
    pub barrel_length: u32,
    /// In blocks per second.
    pub muzzle_speed: f32,
    pub penetration: f32,
    /// Of one round.
    pub damage: f32,
    /// What it takes to shoot the round down.
    pub shell_hull: f32,
    // How it turns and loads is the game's business; here it is only checked.
    pub turn_deg_per_s: f32,
    /// To each side.
    pub traverse_deg: f32,
    pub lowest_deg: f32,
    pub highest_deg: f32,
    pub reload_seconds: f32,
    /// How wide the hole is that a round drills, and the ball that it tears where it gets stuck.
    pub bore_blocks: f32,
    pub blast_blocks: f32,
}

impl GunSpec {
    pub fn caliber(&self) -> Option<CaliberTier> {
        use CaliberTier::*;
        [Light100mm, Cruiser203mm, Battleship380mm, Dreadnought460mm, Leviathan800mm].into_iter().find(|c| c.caliber_mm() as f32 == self.caliber_mm)
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MissileWarheadSpec {
    pub id: u8,
    pub key: String,
    pub name: String,
    pub flight_profile: String,
    pub damage_kind: String,
    pub penetration_mult: f32,
    pub shield_mult: f32,
    pub top_attack_slope_reduction_deg: f32,
    pub is_tandem: bool,
    pub interceptable: f32,
}

/// One missile that steers itself through rigid-body forces and torques, see `homing.rs`. SI units (kg, m, s, N).
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MissileSpec {
    pub id: u8,
    pub key: String,
    pub name: String,
    /// The key of its warhead.
    pub warhead: String,
    pub caliber_mm: f32,
    pub penetration: f32,
    pub damage: f32,
    /// What it takes to shoot it down.
    pub hull: f32,
    /// Out of the nest, before its motor burns (m/s).
    pub launch_speed: f32,
    pub eject_seconds: f32,
    pub burn_seconds: f32,
    /// Empty body + warhead + seeker + fins mass (kg).
    pub dry_mass_kg: f32,
    /// Propellant mass burned proportionally to thrust spool at nominal full-thrust duration `burn_seconds` (kg).
    pub fuel_mass_kg: f32,
    /// Axial motor thrust along the nose when fully spooled (N).
    pub thrust_n: f32,
    /// Effective zero-AoA drag area `C_d0 * A_ref` (m^2); sets terminal speed `sqrt(2*thrust / (rho * drag_area))`.
    pub drag_area_m2: f32,
    /// Total aerodynamic fin area (m^2); scales fin lift, control torque, weathercock stability, and pitch damping.
    pub fin_area_m2: f32,
    /// Pitch/yaw moment of inertia of the missile body (kg*m^2).
    pub inertia_kg_m2: f32,
    /// Maximum thrust-vectoring (tilted-jet) steering torque while burning (N*m).
    pub tvc_torque_nm: f32,
    pub arm_seconds: f32,
    /// It bursts if it passes its target so close (m).
    pub fuse_radius: f32,
    /// From one launch of a salvo to the next. The launcher keeps this rhythm; here it is only checked.
    pub ripple_seconds: f32,
}

impl MissileSpec {
    /// Theoretical level-flight terminal speed where axial thrust equals zero-AoA quadratic drag (m/s).
    pub fn terminal_speed_mps(&self) -> f32 {
        (2.0 * self.thrust_n / (crate::homing::AIR_DENSITY * self.drag_area_m2)).sqrt()
    }

    /// Every value lies where flying with it works.
    fn check(&self, check_f32: impl Fn(&str, f32, f32, f32) -> Result<(), String>) -> Result<(), String> {
        let one_tick = crate::flights::TICK_SECONDS;
        if !self.eject_seconds.is_finite() || self.eject_seconds < one_tick {
            return Err(format!("missile {} eject_seconds ({}) must be at least one tick ({one_tick} s)", self.key, self.eject_seconds));
        }
        let ranges = [
            ("caliber_mm", self.caliber_mm, 10.0, 3000.0), ("penetration", self.penetration, 1.0, 1e5), ("damage", self.damage, 1.0, 1e5),
            ("hull", self.hull, 1.0, 1e5), ("launch_speed", self.launch_speed, 1.0, 200.0), ("eject_seconds", self.eject_seconds, one_tick, 5.0),
            ("burn_seconds", self.burn_seconds, 0.1, 55.0),
            ("dry_mass_kg", self.dry_mass_kg, 5.0, 5e4), ("fuel_mass_kg", self.fuel_mass_kg, 1.0, 5e4),
            ("thrust_n", self.thrust_n, 100.0, 5e6), ("drag_area_m2", self.drag_area_m2, 0.05, 100.0),
            ("fin_area_m2", self.fin_area_m2, 0.05, 50.0), ("inertia_kg_m2", self.inertia_kg_m2, 5.0, 1e6),
            ("tvc_torque_nm", self.tvc_torque_nm, 0.0, 1e6),
            ("arm_seconds", self.arm_seconds, 0.0, 10.0), ("fuse_radius", self.fuse_radius, 0.0, 16.0),
            ("ripple_seconds", self.ripple_seconds, 0.05, 60.0),
        ];
        ranges.into_iter().try_for_each(|(name, v, least, most)| check_f32(&format!("missile {} {name}", self.key), v, least, most))
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct TorpedoSpec {
    pub id: u8,
    pub key: String,
    pub name: String,
    pub empire: String,
    pub damage_kind: String,
    pub caliber_mm: f32,
    pub speed_mps: f32,
    pub max_turn_g: f32,
    pub armor_hp: f32,
    pub armor_ac: f32,
    pub raw_damage: f32,
    pub penetration: f32,
    pub is_tandem: bool,
    pub burrow_blocks: u32,
    pub boarding_capacity: u32,
    pub shield_drain_aura: f32,
}

/// What holds for every gun and every round in the air.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct FlightRules {
    /// Share of speed, damage and penetration that is left after a bounce.
    pub bounce_keeps: f32,
    /// A round with less damage than this has stopped.
    pub spent_damage: f32,
    /// How many times harder a shot pushes its gun than `cannon.rs` works out.
    pub recoil: f32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MunitionsConfig {
    pub flight: FlightRules,
    pub gun: Vec<GunSpec>,
    pub shell: Vec<ShellSpec>,
    pub missile_warhead: Vec<MissileWarheadSpec>,
    pub missile: Vec<MissileSpec>,
    pub torpedo: Vec<TorpedoSpec>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ArenaTargets {
    pub min_overall_win_rate: f64,
    pub max_overall_win_rate: f64,
    pub min_mean_ttk_seconds: f64,
    pub max_mean_ttk_seconds: f64,
    pub min_emp_profit_ratio: f64,
    pub max_emp_profit_ratio: f64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ShipDoctrineSpec {
    pub id: String,
    pub name: String,
    #[serde(default = "default_ship_class")]
    pub ship_class: String,
    pub empire: String,
    pub armor_material: String,
    pub shield_type: String,
    pub hull_slope_deg: f32,
    pub unit_cost_credits: u64,
    pub unit_count_per_budget: u32,
    pub hull_hp: f32,
    pub shield_hp: f32,
    pub shield_regen_per_sec: f32,
    pub ciws_intercept: f32,
    pub chaff_evasion: f32,
    pub emp_resist: f32,
    pub cooling_capacity: f32,
    pub speed: f32,
    pub preferred_range: f32,
    pub emp_capture_doctrine: bool,
    pub weapons: Vec<String>,
}

fn default_ship_class() -> String {
    "cruiser".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ClassBenchmarkSpec {
    pub ship_class: String,
    pub name: String,
    pub min_ttk_seconds: f64,
    pub max_ttk_seconds: f64,
    pub target_archetype: String,
    pub attacker_archetype: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ShipsConfig {
    pub arena_targets: ArenaTargets,
    pub doctrine: Vec<ShipDoctrineSpec>,
    #[serde(default)]
    pub class_benchmark: Vec<ClassBenchmarkSpec>,
    #[serde(default)]
    pub class_archetype: Vec<ShipDoctrineSpec>,
}

#[derive(Debug, Clone)]
pub struct BalanceConfig {
    pub factions: FactionsConfig,
    pub economy: EconomyConfig,
    pub weapons: WeaponsConfig,
    pub ships: ShipsConfig,
    pub materials: MaterialsConfig,
    pub shields: ShieldsConfig,
    pub munitions: MunitionsConfig,
}

impl BalanceConfig {
    pub fn embedded_default() -> Result<Self, String> {
        Self::from_toml_strs(
            EMBEDDED_FACTIONS,
            EMBEDDED_ECONOMY,
            EMBEDDED_WEAPONS,
            EMBEDDED_SHIPS,
            EMBEDDED_MATERIALS,
            EMBEDDED_SHIELDS,
            EMBEDDED_MUNITIONS,
        )
    }

    pub fn load_from_dir(dir: &Path) -> Result<Self, String> {
        let read = |name: &str| {
            let p = dir.join(name);
            fs::read_to_string(&p).map_err(|e| format!("failed reading {}: {e}", p.display()))
        };
        Self::from_toml_strs(
            &read("factions.toml")?,
            &read("economy.toml")?,
            &read("weapons.toml")?,
            &read("ships.toml")?,
            &read("materials.toml")?,
            &read("shields.toml")?,
            &read("munitions.toml")?,
        )
    }

    #[allow(clippy::too_many_arguments)]
    pub fn from_toml_strs(
        factions_s: &str,
        economy_s: &str,
        weapons_s: &str,
        ships_s: &str,
        materials_s: &str,
        shields_s: &str,
        munitions_s: &str,
    ) -> Result<Self, String> {
        let factions = FactionsConfig::parse(factions_s)?;
        let economy: EconomyConfig =
            toml::from_str(economy_s).map_err(|e| format!("economy.toml parse error: {e}"))?;
        let weapons: WeaponsConfig =
            toml::from_str(weapons_s).map_err(|e| format!("weapons.toml parse error: {e}"))?;
        let ships: ShipsConfig =
            toml::from_str(ships_s).map_err(|e| format!("ships.toml parse error: {e}"))?;
        let materials: MaterialsConfig =
            toml::from_str(materials_s).map_err(|e| format!("materials.toml parse error: {e}"))?;
        let shields: ShieldsConfig =
            toml::from_str(shields_s).map_err(|e| format!("shields.toml parse error: {e}"))?;
        let munitions: MunitionsConfig =
            toml::from_str(munitions_s).map_err(|e| format!("munitions.toml parse error: {e}"))?;

        let cfg = Self {
            factions,
            economy,
            weapons,
            ships,
            materials,
            shields,
            munitions,
        };
        cfg.validate()?;
        Ok(cfg)
    }

    pub fn validate(&self) -> Result<(), String> {

        let check_f32 = |name: &str, v: f32, lo: f32, hi: f32| -> Result<(), String> {
            if !v.is_finite() || v < lo || v > hi {
                Err(format!("invalid float '{name}' = {v} (expected finite in [{lo}, {hi}])"))
            } else {
                Ok(())
            }
        };
        let check_f64 = |name: &str, v: f64, lo: f64, hi: f64| -> Result<(), String> {
            if !v.is_finite() || v < lo || v > hi {
                Err(format!("invalid float '{name}' = {v} (expected finite in [{lo}, {hi}])"))
            } else {
                Ok(())
            }
        };

        self.factions.validate()?;

        // Validate economy.toml
        let s = &self.economy.sinks;
        check_f64("sinks.docking_tariff_rate", s.docking_tariff_rate, 0.0, 0.5)?;
        let (upkeep, war) = (&self.economy.upkeep, &self.economy.war);
        check_f64("war.running_cost_per_war", war.running_cost_per_war, 0.0, 0.5)?;
        for (name, credits, most) in [
            ("upkeep.leviathan_fighting", upkeep.leviathan_fighting, 100_000),
            ("upkeep.leviathan_trading", upkeep.leviathan_trading, 100_000),
            ("war.bounty_hunter_pay", war.bounty_hunter_pay, 2_000),
            ("war.privateer_pay", war.privateer_pay, 2_000),
        ] {
            if credits > most {
                return Err(format!("economy.toml {name} = {credits} is more than {most} Credits per hour"));
            }
        }
        self.economy.great_works.fits().map_err(|e| format!("economy.toml {e}"))?;
        check_f64("sinks.repair_cost_fraction", s.repair_cost_fraction, 0.0, 1.0)?;
        check_f64("sinks.war_attrition_rate_per_hour", s.war_attrition_rate_per_hour, 0.0, 1.0)?;
        for &p in &self.economy.commodities.as_array() {
            if p < 5 {
                return Err(format!("economy.toml commodity base price {p} must be >= 5 Credits"));
            }
        }

        // Validate materials.toml
        if self.materials.material.is_empty() {
            return Err("materials.toml must define at least one material".into());
        }
        let mut seen_mat_ids = [false; 16];
        let mut seen_mat_keys = std::collections::HashSet::new();
        for m in &self.materials.material {
            if m.id == 0 || m.id >= 16 {
                return Err(format!("material '{}' id {} must be in 1..=15", m.key, m.id));
            }
            if seen_mat_ids[m.id as usize] {
                return Err(format!("duplicate material id {}", m.id));
            }
            seen_mat_ids[m.id as usize] = true;
            if m.key.trim().is_empty() || !seen_mat_keys.insert(m.key.as_str()) {
                return Err(format!("empty or duplicate material key '{}'", m.key));
            }
            check_f32(&format!("material.{}.mass_kg_m3", m.key), m.mass_kg_m3, 50.0, 25_000.0)?;
            check_f32(&format!("material.{}.thickness_mm", m.key), m.thickness_mm, 10.0, 2_000.0)?;
            check_f32(&format!("material.{}.kinetic_ac", m.key), m.kinetic_ac, 1.0, 500.0)?;
            check_f32(&format!("material.{}.ricochet_angle_deg", m.key), m.ricochet_angle_deg, 30.0, 84.0)?;
            check_f32(&format!("material.{}.overmatch_ratio", m.key), m.overmatch_ratio, 1.1, 6.0)?;
            check_f32(&format!("material.{}.explosive_resist", m.key), m.explosive_resist, 0.0, 0.92)?;
            check_f32(&format!("material.{}.spall_damping", m.key), m.spall_damping, 0.0, 0.95)?;
            check_f32(&format!("material.{}.energy_resist", m.key), m.energy_resist, 0.0, 0.92)?;
            check_f32(&format!("material.{}.beam_reflectivity", m.key), m.beam_reflectivity, 0.0, 0.90)?;
            check_f32(&format!("material.{}.emp_resist", m.key), m.emp_resist, 0.0, 0.95)?;
        }

        // Validate shields.toml
        if self.shields.shield_type.is_empty() {
            return Err("shields.toml must define at least one shield_type".into());
        }
        let rules = &self.shields.rules;
        check_f32("shield rules.quiet_seconds", rules.quiet_seconds, 0.0, 60.0)?;
        check_f32("shield rules.break_seconds", rules.break_seconds, 0.0, 120.0)?;
        check_f32("shield rules.fade_share_per_sec", rules.fade_share_per_sec, 0.0, 1.0)?;
        check_f32("shield rules.max_bonus", rules.max_bonus, 0.0, 10.0)?;
        check_f32("shield rules.ground_reach", rules.ground_reach, 1.0, 128.0)?;
        check_f32("shield rules.gem_solid_share", rules.gem_solid_share, 0.05, 1.0)?;
        check_f32("shield rules.return_share", rules.return_share, 0.0, 1.0)?;
        let game = &self.shields.minecraft;
        for (name, value, low, high) in [
            ("per_half_heart", game.per_half_heart, 0.01, 1_000.0),
            ("full_speed_rpm", game.full_speed_rpm, 1.0, 256.0),
            ("stress_per_rpm", game.stress_per_rpm, 0.0, 1_024.0),
            ("bounce_speed", game.bounce_speed, 0.0, 1.0),
            ("blast_per_block", game.blast_per_block, 0.0, 1_000.0),
            ("small_fireball", game.small_fireball, 0.0, 1_000.0),
            ("large_fireball", game.large_fireball, 0.0, 1_000.0),
            ("wither_skull", game.wither_skull, 0.0, 1_000.0),
            ("wind_charge", game.wind_charge, 0.0, 1_000.0),
            ("other_fireball", game.other_fireball, 0.0, 1_000.0),
        ] {
            check_f32(&format!("shield minecraft.{name}"), value, low, high)?;
        }
        for (name, maker) in [("projector", &self.shields.projector), ("fiorwing", &self.shields.fiorwing)] {
            check_f32(&format!("shield {name}.radius"), maker.radius, 1.0, 64.0)?;
            check_f32(&format!("shield {name}.strength"), maker.strength, 1.0, 1_000_000.0)?;
            check_f32(&format!("shield {name}.recharge_per_sec"), maker.recharge_per_sec, 0.0, 100_000.0)?;
        }
        let mut seen_shield_ids = [false; 16];
        let mut seen_shield_keys = std::collections::HashSet::new();
        for sh in &self.shields.shield_type {
            if sh.id >= 16 || seen_shield_ids[sh.id as usize] {
                return Err(format!("invalid or duplicate shield_type id {}", sh.id));
            }
            seen_shield_ids[sh.id as usize] = true;
            if sh.key.trim().is_empty() || !seen_shield_keys.insert(sh.key.as_str()) {
                return Err(format!("empty or duplicate shield_type key '{}'", sh.key));
            }
            check_f32(&format!("shield.{}.capacity_scale", sh.key), sh.capacity_scale, 0.2, 3.0)?;
            check_f32(&format!("shield.{}.recharge_scale", sh.key), sh.recharge_scale, 0.2, 3.0)?;
            check_f32(&format!("shield.{}.kinetic_ap_mult", sh.key), sh.kinetic_ap_mult, 0.1, 4.0)?;
            check_f32(&format!("shield.{}.kinetic_railgun_mult", sh.key), sh.kinetic_railgun_mult, 0.1, 4.0)?;
            check_f32(&format!("shield.{}.explosive_he_mult", sh.key), sh.explosive_he_mult, 0.1, 4.0)?;
            check_f32(&format!("shield.{}.energy_beam_mult", sh.key), sh.energy_beam_mult, 0.1, 4.0)?;
            check_f32(&format!("shield.{}.arcane_energy_mult", sh.key), sh.arcane_energy_mult, 0.1, 4.0)?;
            check_f32(&format!("shield.{}.emp_pulse_mult", sh.key), sh.emp_pulse_mult, 0.1, 5.0)?;
            check_f32(&format!("shield.{}.ricochet_angle_deg", sh.key), sh.ricochet_angle_deg, 30.0, 90.0)?;
            check_f32(&format!("shield.{}.beam_reflect_prob", sh.key), sh.beam_reflect_prob, 0.0, 0.90)?;
        }

        // Validate munitions.toml
        check_f32("flight bounce_keeps", self.munitions.flight.bounce_keeps, 0.0, 1.0)?;
        check_f32("flight spent_damage", self.munitions.flight.spent_damage, 0.0, 100_000.0)?;
        check_f32("flight recoil", self.munitions.flight.recoil, 0.0, 1000.0)?;
        let guns = &self.munitions.gun;
        for (i, gun) in guns.iter().enumerate() {
            if gun.caliber().is_none() || guns[..i].iter().any(|g| g.id == gun.id) || !(1..=128).contains(&gun.barrel_length) {
                return Err(format!("munitions.toml gun {}: an id of its own, a known caliber and a barrel of 1 to 128 blocks", gun.key));
            }
            for (name, v) in [("muzzle_speed", gun.muzzle_speed), ("penetration", gun.penetration), ("damage", gun.damage), ("shell_hull", gun.shell_hull)] {
                check_f32(&format!("gun {} {name}", gun.key), v, 1.0, 100_000.0)?;
            }
            let turns = [("turn_deg_per_s", gun.turn_deg_per_s, 0.1, 3600.0), ("traverse_deg", gun.traverse_deg, 0.0, 180.0), ("reload_seconds", gun.reload_seconds, 0.0, 600.0),
                // The game looks at every block in the cube around such a ball.
                ("bore_blocks", gun.bore_blocks, 1.0, 9.0), ("blast_blocks", gun.blast_blocks, 0.0, 15.0)];
            for (name, v, least, most) in turns.into_iter().chain([("lowest_deg", gun.lowest_deg, -90.0, 90.0), ("highest_deg", gun.highest_deg, gun.lowest_deg, 90.0)]) {
                check_f32(&format!("gun {} {name}", gun.key), v, least, most)?;
            }
        }
        let missiles = &self.munitions.missile;
        for (i, missile) in missiles.iter().enumerate() {
            missile.check(check_f32)?;
            if missiles[..i].iter().any(|m| m.id == missile.id || m.key == missile.key) || self.warhead_of(missile).is_none() {
                return Err(format!("munitions.toml missile {}: an id and key of its own, and a warhead that is in the table", missile.key));
            }
        }
        if self.munitions.shell.is_empty()
            || self.munitions.missile_warhead.is_empty()
            || self.munitions.torpedo.is_empty()
        {
            return Err("munitions.toml must define shells, missile_warheads, and torpedoes".into());
        }
        let mut seen_shell_ids = [false; 32];
        let mut seen_shell_keys = std::collections::HashSet::new();
        for sh in &self.munitions.shell {
            if sh.id == 0 || sh.id >= 32 || seen_shell_ids[sh.id as usize] {
                return Err(format!("invalid or duplicate shell id {}", sh.id));
            }
            seen_shell_ids[sh.id as usize] = true;
            if sh.key.trim().is_empty() || !seen_shell_keys.insert(sh.key.as_str()) {
                return Err(format!("empty or duplicate shell key '{}'", sh.key));
            }
            if crate::armor::DamageKind::from_weapon_kind(&sh.damage_kind).is_none() {
                return Err(format!("shell '{}' has unknown damage_kind '{}'", sh.key, sh.damage_kind));
            }
            if crate::fire_control::FuseKind::from_key(&sh.fuse_kind).is_none() {
                return Err(format!("shell '{}' has unknown fuse_kind '{}'", sh.key, sh.fuse_kind));
            }
            check_f32(&format!("shell.{}.penetration_mult", sh.key), sh.penetration_mult, 0.1, 4.0)?;
            check_f32(&format!("shell.{}.shield_mult", sh.key), sh.shield_mult, 0.1, 5.0)?;
            check_f32(&format!("shell.{}.spall_mult", sh.key), sh.spall_mult, 0.0, 4.0)?;
            check_f32(&format!("shell.{}.burst_damage_mult", sh.key), sh.burst_damage_mult, 0.0, 5.0)?;
            check_f32(&format!("shell.{}.arming_thickness_mm", sh.key), sh.arming_thickness_mm, 0.0, 1000.0)?;
            check_f32(&format!("shell.{}.proximity_radius_m", sh.key), sh.proximity_radius_m, 0.0, 40.0)?;
            check_f32(&format!("shell.{}.ammo_cost_mult", sh.key), sh.ammo_cost_mult, 0.1, 5.0)?;
        }
        let mut seen_torp_ids = [false; 32];
        let mut seen_torp_keys = std::collections::HashSet::new();
        for t in &self.munitions.torpedo {
            if t.id == 0 || t.id >= 32 || seen_torp_ids[t.id as usize] {
                return Err(format!("invalid or duplicate torpedo id {}", t.id));
            }
            seen_torp_ids[t.id as usize] = true;
            if t.key.trim().is_empty() || !seen_torp_keys.insert(t.key.as_str()) {
                return Err(format!("empty or duplicate torpedo key '{}'", t.key));
            }
            if !matches!(
                t.empire.as_str(),
                "solaric" | "koldrun" | "ilora" | "independent"
            ) {
                return Err(format!("torpedo '{}' unknown empire '{}'", t.key, t.empire));
            }
            if crate::armor::DamageKind::from_weapon_kind(&t.damage_kind).is_none() {
                return Err(format!("torpedo '{}' unknown damage_kind '{}'", t.key, t.damage_kind));
            }
            check_f32(&format!("torpedo.{}.caliber_mm", t.key), t.caliber_mm, 100.0, 3_000.0)?;
            check_f32(&format!("torpedo.{}.speed_mps", t.key), t.speed_mps, 5.0, 120.0)?;
            check_f32(&format!("torpedo.{}.max_turn_g", t.key), t.max_turn_g, 0.05, 10.0)?;
            check_f32(&format!("torpedo.{}.armor_hp", t.key), t.armor_hp, 5.0, 5_000.0)?;
            check_f32(&format!("torpedo.{}.armor_ac", t.key), t.armor_ac, 1.0, 200.0)?;
            check_f32(&format!("torpedo.{}.raw_damage", t.key), t.raw_damage, 10.0, 50_000.0)?;
            check_f32(&format!("torpedo.{}.penetration", t.key), t.penetration, 1.0, 500.0)?;
            check_f32(&format!("torpedo.{}.shield_drain_aura", t.key), t.shield_drain_aura, 0.0, 5_000.0)?;
        }
        let mut seen_warhead_ids = [false; 32];
        let mut seen_warhead_keys = std::collections::HashSet::new();
        for mw in &self.munitions.missile_warhead {
            if mw.id == 0 || mw.id >= 32 || seen_warhead_ids[mw.id as usize] {
                return Err(format!("invalid or duplicate missile_warhead id {}", mw.id));
            }
            seen_warhead_ids[mw.id as usize] = true;
            if mw.key.trim().is_empty() || !seen_warhead_keys.insert(mw.key.as_str()) {
                return Err(format!("empty or duplicate missile_warhead key '{}'", mw.key));
            }
            if !matches!(
                mw.flight_profile.as_str(),
                "direct_high_g" | "vls_top_attack" | "split_mirv" | "arcane_weaving"
            ) {
                return Err(format!("missile_warhead '{}' unknown flight_profile '{}'", mw.key, mw.flight_profile));
            }
            if crate::armor::DamageKind::from_weapon_kind(&mw.damage_kind).is_none() {
                return Err(format!("missile_warhead '{}' unknown damage_kind '{}'", mw.key, mw.damage_kind));
            }
            check_f32(&format!("warhead.{}.penetration_mult", mw.key), mw.penetration_mult, 0.1, 4.0)?;
            check_f32(&format!("warhead.{}.shield_mult", mw.key), mw.shield_mult, 0.1, 5.0)?;
            check_f32(&format!("warhead.{}.top_attack_slope_reduction_deg", mw.key), mw.top_attack_slope_reduction_deg, 0.0, 60.0)?;
            check_f32(&format!("warhead.{}.interceptable", mw.key), mw.interceptable, 0.0, 1.0)?;
        }

        // Validate weapons.toml
        if self.weapons.weapon.is_empty() {
            return Err("weapons.toml must define at least one weapon".into());
        }
        let mut seen_weapon_ids = std::collections::HashSet::new();
        for w in &self.weapons.weapon {
            if w.id.trim().is_empty() || !seen_weapon_ids.insert(w.id.as_str()) {
                return Err(format!("empty or duplicate weapon id '{}'", w.id));
            }
            if crate::armor::DamageKind::from_weapon_kind(&w.kind).is_none() {
                return Err(format!("weapon '{}' has unknown kind '{}'", w.id, w.kind));
            }
            check_f32(&format!("weapon.{}.caliber_mm", w.id), w.caliber_mm, 0.0, 2_000.0)?;
            check_f32(&format!("weapon.{}.penetration", w.id), w.penetration, 1.0, 1_000.0)?;
            check_f32(&format!("weapon.{}.dps", w.id), w.dps, 0.1, 10_000.0)?;
            check_f32(&format!("weapon.{}.range", w.id), w.range, 10.0, 5_000.0)?;
            check_f32(&format!("weapon.{}.shield_mult", w.id), w.shield_mult, 0.0, 10.0)?;
            check_f32(&format!("weapon.{}.armor_mult", w.id), w.armor_mult, 0.0, 10.0)?;
            check_f32(&format!("weapon.{}.emp_mult", w.id), w.emp_mult, 0.0, 10.0)?;
            check_f32(&format!("weapon.{}.interceptable", w.id), w.interceptable, 0.0, 1.0)?;
            check_f32(&format!("weapon.{}.heat_per_sec", w.id), w.heat_per_sec, 0.0, 500.0)?;
            check_f32(&format!("weapon.{}.ammo_cost_per_min", w.id), w.ammo_cost_per_min, 0.0, 50_000.0)?;
            check_f32(&format!("weapon.{}.aa_rating", w.id), w.aa_rating, 0.0, 2.0)?;
        }

        // Validate ships.toml arena_targets & doctrines
        let at = &self.ships.arena_targets;
        check_f64("arena_targets.min_overall_win_rate", at.min_overall_win_rate, 0.0, 1.0)?;
        check_f64("arena_targets.max_overall_win_rate", at.max_overall_win_rate, at.min_overall_win_rate, 1.0)?;
        check_f64("arena_targets.min_mean_ttk_seconds", at.min_mean_ttk_seconds, 1.0, 3600.0)?;
        check_f64("arena_targets.max_mean_ttk_seconds", at.max_mean_ttk_seconds, at.min_mean_ttk_seconds, 3600.0)?;
        check_f64("arena_targets.min_emp_profit_ratio", at.min_emp_profit_ratio, 0.1, 100.0)?;
        check_f64("arena_targets.max_emp_profit_ratio", at.max_emp_profit_ratio, at.min_emp_profit_ratio, 100.0)?;

        if self.ships.doctrine.len() < 2 {
            return Err("ships.toml must define at least two doctrines".into());
        }
        let mut seen_doc_ids = std::collections::HashSet::new();
        for d in self.ships.doctrine.iter().chain(self.ships.class_archetype.iter()) {
            if d.id.trim().is_empty() || !seen_doc_ids.insert(d.id.as_str()) {
                return Err(format!("empty or duplicate ship doctrine/archetype id '{}'", d.id));
            }
            if !matches!(
                d.ship_class.as_str(),
                "strike_craft" | "destroyer" | "cruiser" | "carrier" | "battleship" | "leviathan"
            ) {
                return Err(format!("doctrine '{}' has unknown ship_class '{}'", d.id, d.ship_class));
            }
            if !matches!(
                d.empire.as_str(),
                "solaric" | "koldrun" | "ilora" | "independent"
            ) {
                return Err(format!("doctrine '{}' has unknown empire '{}'", d.id, d.empire));
            }
            if d.unit_count_per_budget == 0 || d.unit_cost_credits == 0 || d.weapons.is_empty() {
                return Err(format!("invalid ship doctrine counts/weapons for {}", d.id));
            }
            check_f32(&format!("doctrine.{}.hull_slope_deg", d.id), d.hull_slope_deg, 0.0, 75.0)?;
            if self.find_material(&d.armor_material).is_none() {
                return Err(format!(
                    "doctrine {} references unknown armor_material '{}'",
                    d.id, d.armor_material
                ));
            }
            if self.find_shield_type(&d.shield_type).is_none() {
                return Err(format!(
                    "doctrine {} references unknown shield_type '{}'",
                    d.id, d.shield_type
                ));
            }
            check_f32(&format!("doctrine.{}.hull_hp", d.id), d.hull_hp, 1.0, 1_000_000.0)?;
            check_f32(&format!("doctrine.{}.shield_hp", d.id), d.shield_hp, 0.0, 1_000_000.0)?;
            check_f32(&format!("doctrine.{}.shield_regen_per_sec", d.id), d.shield_regen_per_sec, 0.0, 10_000.0)?;
            check_f32(&format!("doctrine.{}.ciws_intercept", d.id), d.ciws_intercept, 0.0, 0.85)?;
            check_f32(&format!("doctrine.{}.chaff_evasion", d.id), d.chaff_evasion, 0.0, 0.70)?;
            check_f32(&format!("doctrine.{}.emp_resist", d.id), d.emp_resist, 0.0, 0.80)?;
            check_f32(&format!("doctrine.{}.cooling_capacity", d.id), d.cooling_capacity, 0.1, 1_000.0)?;
            check_f32(&format!("doctrine.{}.speed", d.id), d.speed, 1.0, 200.0)?;
            check_f32(&format!("doctrine.{}.preferred_range", d.id), d.preferred_range, 10.0, 2_000.0)?;
            for wid in &d.weapons {
                if self.find_weapon(wid).is_none() {
                    return Err(format!("doctrine {} references unknown weapon {wid}", d.id));
                }
            }
        }
        for cb in &self.ships.class_benchmark {
            check_f64(&format!("class_benchmark.{}.min_ttk_seconds", cb.ship_class), cb.min_ttk_seconds, 1.0, 600.0)?;
            check_f64(&format!("class_benchmark.{}.max_ttk_seconds", cb.ship_class), cb.max_ttk_seconds, cb.min_ttk_seconds, 600.0)?;
            if self.find_ship_archetype(&cb.target_archetype).is_none() {
                return Err(format!("class_benchmark '{}' references unknown target '{}'", cb.ship_class, cb.target_archetype));
            }
            if self.find_ship_archetype(&cb.attacker_archetype).is_none() {
                return Err(format!("class_benchmark '{}' references unknown attacker '{}'", cb.ship_class, cb.attacker_archetype));
            }
        }
        Ok(())
    }

    pub fn find_ship_archetype(&self, id: &str) -> Option<&ShipDoctrineSpec> {
        self.ships
            .doctrine
            .iter()
            .chain(self.ships.class_archetype.iter())
            .find(|d| d.id == id)
    }

    pub fn find_weapon(&self, id: &str) -> Option<&WeaponSpec> {
        self.weapons.weapon.iter().find(|w| w.id == id)
    }

    pub fn find_material(&self, key: &str) -> Option<&MaterialSpec> {
        self.materials.material.iter().find(|m| m.key == key)
    }

    pub fn find_material_by_id(&self, id: u8) -> Option<&MaterialSpec> {
        self.materials.material.iter().find(|m| m.id == id)
    }

    pub fn find_shield_type(&self, key: &str) -> Option<&ShieldTypeSpec> {
        self.shields.shield_type.iter().find(|s| s.key == key)
    }

    pub fn find_shield_type_by_id(&self, id: u8) -> Option<&ShieldTypeSpec> {
        self.shields.shield_type.iter().find(|s| s.id == id)
    }

    pub fn find_shell(&self, key: &str) -> Option<&ShellSpec> {
        self.munitions.shell.iter().find(|s| s.key == key)
    }

    pub fn find_missile(&self, id: u8) -> Option<&MissileSpec> {
        self.munitions.missile.iter().find(|m| m.id == id)
    }

    pub fn warhead_of(&self, missile: &MissileSpec) -> Option<&MissileWarheadSpec> {
        self.munitions.missile_warhead.iter().find(|w| w.key == missile.warhead)
    }

    pub fn find_shell_by_id(&self, id: u8) -> Option<&ShellSpec> {
        self.munitions.shell.iter().find(|s| s.id == id)
    }

    pub fn find_missile_warhead(&self, key: &str) -> Option<&MissileWarheadSpec> {
        self.munitions.missile_warhead.iter().find(|m| m.key == key)
    }

    pub fn find_missile_warhead_by_id(&self, id: u8) -> Option<&MissileWarheadSpec> {
        self.munitions.missile_warhead.iter().find(|m| m.id == id)
    }

    pub fn find_torpedo(&self, key: &str) -> Option<&TorpedoSpec> {
        self.munitions.torpedo.iter().find(|t| t.key == key)
    }

    pub fn find_torpedo_by_id(&self, id: u8) -> Option<&TorpedoSpec> {
        self.munitions.torpedo.iter().find(|t| t.id == id)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn upkeep_and_war_costs_have_limits_and_an_off_switch() {
        let base = BalanceConfig::embedded_default().unwrap();
        let valid = |change: fn(&mut EconomyConfig)| {
            let mut cfg = base.clone();
            change(&mut cfg.economy);
            cfg.validate().is_ok()
        };
        assert!(valid(|e| (e.upkeep.leviathan_fighting, e.upkeep.leviathan_trading) = (0, 0)));
        assert!(valid(|e| (e.war.running_cost_per_war, e.war.bounty_hunter_pay, e.war.privateer_pay) = (0.0, 0, 0)));
        assert!(!valid(|e| e.upkeep.leviathan_fighting = 100_001));
        assert!(!valid(|e| e.war.running_cost_per_war = -0.05));
        assert!(!valid(|e| e.war.running_cost_per_war = f64::NAN));
        assert!(!valid(|e| e.war.privateer_pay = 2_001));
        assert!(valid(|e| e.great_works.parts_per_site = 0));
        assert!(!valid(|e| e.great_works.at_cost_percent = 101));
        assert!(!valid(|e| e.great_works.carry_pay = 1_001));
        assert!(toml::from_str::<UpkeepConfig>("leviathan_fighting = 1\nleviathan_tradding = 1").is_err());
    }

    #[test]
    fn balance_validator_rejects_duplicate_keys_unknown_weapon_kind_and_bad_targets() {
        let mut cfg = BalanceConfig::embedded_default().unwrap();
        assert!(cfg.validate().is_ok());

        let mut dup_mat = cfg.clone();
        let mut extra = dup_mat.materials.material[0].clone();
        extra.id = 15;
        dup_mat.materials.material.push(extra);
        assert!(dup_mat.validate().is_err(), "duplicate material key must fail validation");

        let mut bad_weapon = cfg.clone();
        bad_weapon.weapons.weapon[0].kind = "laser_typo".into();
        assert!(bad_weapon.validate().is_err(), "unknown weapon kind must fail validation");

        cfg.ships.arena_targets.min_overall_win_rate = 0.8;
        cfg.ships.arena_targets.max_overall_win_rate = 0.2;
        assert!(cfg.validate().is_err(), "inverted arena_targets bounds must fail validation");

        // Negative validation tests for shields.toml, munitions.toml, and doctrine.shield_type
        let base = BalanceConfig::embedded_default().unwrap();
        let mut dup_shield = base.clone();
        let mut sh2 = dup_shield.shields.shield_type[0].clone();
        sh2.id = 15;
        dup_shield.shields.shield_type.push(sh2);
        assert!(dup_shield.validate().is_err(), "duplicate shield_type key must fail");

        let mut bad_shell = base.clone();
        bad_shell.munitions.shell[0].damage_kind = "invalid_kind".into();
        assert!(bad_shell.validate().is_err(), "unknown shell damage_kind must fail");

        let mut bad_profile = base.clone();
        bad_profile.munitions.missile_warhead[0].flight_profile = "teleport".into();
        assert!(bad_profile.validate().is_err(), "unknown warhead flight_profile must fail");

        let mut bad_doc_shield = base.clone();
        bad_doc_shield.ships.doctrine[0].shield_type = "nonexistent_shield".into();
        assert!(bad_doc_shield.validate().is_err(), "unknown doctrine shield_type must fail");

        let mut bad_fuse = base.clone();
        bad_fuse.munitions.shell[0].fuse_kind = "nuclear_typo".into();
        assert!(bad_fuse.validate().is_err(), "unknown shell fuse_kind must fail");

        let mut bad_torp_emp = base.clone();
        bad_torp_emp.munitions.torpedo[0].empire = "unknown_empire".into();
        assert!(bad_torp_emp.validate().is_err(), "unknown torpedo empire must fail");

        let mut dup_torp = base.clone();
        let mut t2 = dup_torp.munitions.torpedo[0].clone();
        t2.id = 31;
        dup_torp.munitions.torpedo.push(t2);
        assert!(dup_torp.validate().is_err(), "duplicate torpedo key must fail");

        let mut bad_torp_speed = base.clone();
        bad_torp_speed.munitions.torpedo[0].speed_mps = 999.0;
        assert!(bad_torp_speed.validate().is_err(), "out-of-bounds torpedo speed must fail");
    }
}
