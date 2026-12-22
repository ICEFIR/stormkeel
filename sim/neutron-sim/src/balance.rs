//! Data-driven TOML balance configuration loader for `neutron-sim`.
//!
//! Loads from `config/balance/*.toml` on disk when iterating locally or falls back cleanly
//! to compile-time embedded defaults so bundled JNI native libraries need zero external paths.

use std::fs;
use std::path::Path;
use std::sync::LazyLock;

use serde::{Deserialize, Serialize};

use crate::economy::Commodity;
use crate::politics::{EmpireId, PowerBlocId};
use crate::ship_csp::Craft;

const EMBEDDED_FACTIONS: &str = include_str!("../../../config/balance/factions.toml");
const EMBEDDED_ECONOMY: &str = include_str!("../../../config/balance/economy.toml");
const EMBEDDED_WEAPONS: &str = include_str!("../../../config/balance/weapons.toml");
const EMBEDDED_SHIPS: &str = include_str!("../../../config/balance/ships.toml");
const EMBEDDED_MATERIALS: &str = include_str!("../../../config/balance/materials.toml");
const EMBEDDED_SHIELDS: &str = include_str!("../../../config/balance/shields.toml");
const EMBEDDED_MUNITIONS: &str = include_str!("../../../config/balance/munitions.toml");

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct HarmonicStrainConfig {
    pub initial: f32,
    pub drill_pressure_per_hour: f32,
    pub ilora_stabilize_per_hour: f32,
    pub crisis_threshold: f32,
    pub max_strain: f32,
}

/// Start relation of pairs without their own entry, on the `[-1000, 1000]` scale.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct DefaultRelationConfig {
    /// Any pair with the outlaws (`minor_raiders`).
    pub raiders: i32,
    /// Two factions of the same empire.
    pub same_empire: i32,
    /// Any pair with the sky nomads (`minor_nomads`).
    pub nomads: i32,
    pub others: i32,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum FactionRank {
    /// Leads its empire's war or trade from its own capital. Two per empire.
    Major,
    /// No capital, but one craft nobody can replace. Two per empire.
    Mid,
    /// A free people outside the empires.
    Minor,
}

/// What a major faction leads for its empire.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum FactionRole {
    /// War.
    Hawk,
    /// Trade.
    Trader,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct FactionConfig {
    pub id: String,
    pub name: String,
    pub empire: EmpireId,
    pub rank: FactionRank,
    /// Majors only: one hawk and one trader per empire.
    #[serde(default)]
    pub role: Option<FactionRole>,
    /// Mids only: id of the major in whose capital they have their district or yard.
    #[serde(default)]
    pub home: Option<String>,
    /// The capital of a major, the first town of a minor. Factions without one leave this out.
    #[serde(default)]
    pub town: Option<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum TieKind {
    Friends,
    UneasyTrade,
    SecretDeal,
    Hostile,
}

impl TieKind {
    /// Start numbers that fit this kind of tie.
    pub const fn start_range(self) -> std::ops::RangeInclusive<i32> {
        match self {
            Self::Friends => 300..=1000,
            Self::UneasyTrade | Self::SecretDeal => -299..=299,
            Self::Hostile => -1000..=-300,
        }
    }
}

/// A pair of factions with its own start relation and the reason for it.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct TieConfig {
    pub between: [String; 2],
    pub kind: TieKind,
    pub start: i32,
    pub reason: String,
}

/// Output of a power source as a share of its built size.
#[derive(Debug, Clone, Copy, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct CraftFactorConfig {
    /// In the ship's own craft.
    pub own: f32,
    /// In a borrowed craft.
    pub borrowed: f32,
}

/// Ships that belong to no empire and master no craft.
#[derive(Debug, Clone, Copy, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct IndependentShipsConfig {
    pub craft_factor: f32,
    pub max_rpm: f32,
    pub pump_reach_b: f32,
}

/// A great power above the factions. Name, ruler and flagship are for the docs; the rest shapes its ships.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct EmpireConfig {
    pub id: EmpireId,
    pub name: String,
    /// Not a faction. Left out while the empire has no ruler or it is undecided.
    #[serde(default)]
    pub ruler: Option<String>,
    pub flagship: String,
    pub first_craft: Craft,
    /// Fastest shaft.
    pub max_rpm: f32,
    /// How far one pump reaches, in blocks.
    pub pump_reach_b: f32,
    /// Can send flux through the air, crystal to crystal.
    #[serde(default)]
    pub wireless_relays: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct FactionsConfig {
    pub harmonic_strain: HarmonicStrainConfig,
    pub default_relation: DefaultRelationConfig,
    pub craft_factor: CraftFactorConfig,
    pub independent_ships: IndependentShipsConfig,
    pub empire: Vec<EmpireConfig>,
    pub faction: Vec<FactionConfig>,
    pub tie: Vec<TieConfig>,
}

impl FactionsConfig {
    /// The factions file this build was made with. Ship design uses it, so a design is judged the same everywhere.
    pub fn embedded() -> &'static Self {
        static FILE: LazyLock<FactionsConfig> =
            LazyLock::new(|| toml::from_str(EMBEDDED_FACTIONS).expect("the embedded factions.toml is checked by tests"));
        &FILE
    }

    /// Name of a faction's market: its town, or the faction itself when it has no town.
    pub fn market_name(&self, bloc: PowerBlocId) -> String {
        self.faction
            .iter()
            .find(|f| f.id == bloc.key())
            .map_or_else(|| bloc.key().to_string(), |f| f.town.clone().unwrap_or_else(|| f.name.clone()))
    }
}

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

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ShieldsConfig {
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

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MunitionsConfig {
    pub shell: Vec<ShellSpec>,
    pub missile_warhead: Vec<MissileWarheadSpec>,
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
        let factions: FactionsConfig =
            toml::from_str(factions_s).map_err(|e| format!("factions.toml parse error: {e}"))?;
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

        // Validate factions.toml
        let hs = &self.factions.harmonic_strain;
        check_f32("harmonic_strain.max_strain", hs.max_strain, 0.2, 1.0)?;
        check_f32("harmonic_strain.initial", hs.initial, 0.0, hs.max_strain)?;
        check_f32("harmonic_strain.crisis_threshold", hs.crisis_threshold, 0.1, hs.max_strain)?;
        check_f32("harmonic_strain.drill_pressure_per_hour", hs.drill_pressure_per_hour, 0.0, 0.5)?;
        check_f32("harmonic_strain.ilora_stabilize_per_hour", hs.ilora_stabilize_per_hour, 0.0, 0.5)?;
        let defaults = &self.factions.default_relation;
        for (key, relation) in [
            ("raiders", defaults.raiders),
            ("same_empire", defaults.same_empire),
            ("nomads", defaults.nomads),
            ("others", defaults.others),
        ] {
            if !(-1000..=1000).contains(&relation) {
                return Err(format!("factions.toml default_relation.{key} = {relation} is outside -1000..=1000"));
            }
        }
        let mut listed = [false; PowerBlocId::COUNT];
        for f in &self.factions.faction {
            let bloc =
                PowerBlocId::from_key(&f.id).ok_or_else(|| format!("factions.toml unknown faction id '{}'", f.id))?;
            if std::mem::replace(&mut listed[bloc as usize], true) {
                return Err(format!("factions.toml lists faction '{}' twice", f.id));
            }
            if f.name.trim().is_empty() || f.town.as_ref().is_some_and(|t| t.trim().is_empty()) {
                return Err(format!("factions.toml faction '{}' has an empty name or town", f.id));
            }
            let in_empire = f.empire != EmpireId::Independent;
            let fits = match f.rank {
                FactionRank::Major => in_empire && f.role.is_some() && f.town.is_some() && f.home.is_none(),
                FactionRank::Mid => in_empire && f.role.is_none() && f.town.is_none() && f.home.is_some(),
                FactionRank::Minor => !in_empire && f.role.is_none() && f.home.is_none(),
            };
            if !fits {
                return Err(format!(
                    "factions.toml faction '{}' breaks the rules of its rank: a major has an empire, a role and a \
                     capital; a mid has an empire and a home but no role and no capital; a minor has no empire, no role and no home",
                    f.id
                ));
            }
        }
        if let Some(bloc) = PowerBlocId::ALL.into_iter().find(|&b| !listed[b as usize]) {
            return Err(format!("factions.toml does not list faction '{}'", bloc.key()));
        }
        let mut hosts: Vec<&str> = Vec::new();
        for (f, home) in self.factions.faction.iter().filter_map(|f| Some((f, f.home.as_deref()?))) {
            let is_capital = |m: &FactionConfig| m.id == home && m.rank == FactionRank::Major && m.empire == f.empire;
            if !self.factions.faction.iter().any(is_capital) {
                return Err(format!("factions.toml faction '{}': home '{home}' is no major of its empire", f.id));
            }
            if hosts.contains(&home) {
                return Err(format!("factions.toml: two mids live in the capital of '{home}'"));
            }
            hosts.push(home);
        }
        let craft = &self.factions.craft_factor;
        check_f32("craft_factor.own", craft.own, 1.0, 3.0)?;
        check_f32("craft_factor.borrowed", craft.borrowed, 0.1, 1.0)?;
        let free = &self.factions.independent_ships;
        check_f32("independent_ships.craft_factor", free.craft_factor, craft.borrowed, craft.own)?;
        let ships = self.factions.empire.iter().map(|e| (e.name.as_str(), e.max_rpm, e.pump_reach_b));
        for (who, rpm, pump) in ships.chain([("independent_ships", free.max_rpm, free.pump_reach_b)]) {
            check_f32(&format!("{who} max_rpm"), rpm, 16.0, 256.0)?;
            check_f32(&format!("{who} pump_reach_b"), pump, 4.0, 64.0)?;
        }
        for craft in [Craft::Machines, Craft::RunesAndForge, Craft::CrystalMagic] {
            if self.factions.empire.iter().filter(|e| e.first_craft == craft).count() != 1 {
                return Err(format!("factions.toml: exactly one empire must master {}", craft.slug()));
            }
        }
        let empty = |text: &str| text.trim().is_empty();
        for e in &self.factions.empire {
            if e.id == EmpireId::Independent || empty(&e.name) || empty(&e.flagship) || e.ruler.as_deref().is_some_and(empty) {
                return Err(format!("factions.toml empire {:?} is no great power or has an empty field", e.id));
            }
        }
        for empire in [EmpireId::Solaric, EmpireId::Koldrun, EmpireId::Ilora] {
            if self.factions.empire.iter().filter(|e| e.id == empire).count() != 1 {
                return Err(format!("factions.toml must list the empire {empire:?} exactly once"));
            }
            let count = |rank, role| {
                let factions = &self.factions.faction;
                factions.iter().filter(|f| f.empire == empire && f.rank == rank && f.role == role).count()
            };
            let hawks = count(FactionRank::Major, Some(FactionRole::Hawk));
            let traders = count(FactionRank::Major, Some(FactionRole::Trader));
            let mids = count(FactionRank::Mid, None);
            if (hawks, traders, mids) != (1, 1, 2) {
                return Err(format!(
                    "factions.toml {empire:?} needs two majors (one hawk, one trader) and two mids, \
                     but has {hawks} hawks, {traders} traders and {mids} mids"
                ));
            }
        }
        let mut tied = [[false; PowerBlocId::COUNT]; PowerBlocId::COUNT];
        for tie in &self.factions.tie {
            let [a_id, b_id] = &tie.between;
            let bloc =
                |id: &str| PowerBlocId::from_key(id).ok_or_else(|| format!("factions.toml tie: unknown faction '{id}'"));
            let (a, b) = (bloc(a_id)? as usize, bloc(b_id)? as usize);
            if a == b {
                return Err(format!("factions.toml ties '{a_id}' to itself"));
            }
            if std::mem::replace(&mut tied[a.min(b)][a.max(b)], true) {
                return Err(format!("factions.toml lists the tie '{a_id}' - '{b_id}' twice"));
            }
            if tie.reason.trim().is_empty() {
                return Err(format!("factions.toml tie '{a_id}' - '{b_id}' has no reason"));
            }
            // Names appear in a reason as {id}, so that renaming a faction never touches the ties.
            for part in tie.reason.split('{').skip(1) {
                let id = part.split_once('}').map_or(part, |(id, _)| id);
                bloc(id)?;
            }
            let range = tie.kind.start_range();
            if !range.contains(&tie.start) {
                return Err(format!(
                    "factions.toml tie '{a_id}' - '{b_id}': start {} does not fit {:?} ({} to {})",
                    tie.start,
                    tie.kind,
                    range.start(),
                    range.end()
                ));
            }
        }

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
        assert!(toml::from_str::<UpkeepConfig>("leviathan_fighting = 1\nleviathan_tradding = 1").is_err());
    }

    #[test]
    fn factions_file_must_list_every_faction_once_with_a_name() {
        let base = BalanceConfig::embedded_default().unwrap();
        let rejects = |change: fn(&mut FactionsConfig), why: &str| {
            let mut cfg = base.clone();
            change(&mut cfg.factions);
            assert!(cfg.validate().is_err(), "{why}");
        };
        rejects(|f| f.faction[0].id = "solaric_hwak".into(), "unknown faction id");
        rejects(|f| f.faction.push(f.faction[0].clone()), "faction listed twice");
        rejects(|f| drop(f.faction.pop()), "missing faction");
        rejects(|f| f.faction[0].name.clear(), "empty name");
        rejects(|f| f.faction[0].town = Some(" ".into()), "empty town");
        rejects(|f| drop(f.empire.pop()), "missing empire");
        rejects(|f| f.empire.push(f.empire[0].clone()), "empire listed twice");
        rejects(|f| f.empire[0].id = EmpireId::Independent, "the free peoples are no great power");
        rejects(|f| f.empire[1].ruler = Some(" ".into()), "empty ruler");
        rejects(|f| f.empire[1].first_craft = Craft::Machines, "two empires with one craft");
        rejects(|f| f.empire[0].max_rpm = 512.0, "faster than Create allows");
        rejects(|f| f.empire[0].pump_reach_b = f32::NAN, "pump reach that is no number");
        rejects(|f| f.craft_factor.own = 0.9, "own craft weaker than plain work");
        rejects(|f| f.craft_factor.borrowed = 1.1, "borrowed craft stronger than plain work");
        rejects(|f| f.independent_ships.craft_factor = 0.5, "independent ships below a borrowed craft");
        // The first faction is a major hawk, the second a mid, the last a minor.
        rejects(|f| f.faction[0].rank = FactionRank::Minor, "minor inside an empire");
        rejects(|f| f.faction[0].town = None, "major without a capital");
        rejects(|f| f.faction[0].role = None, "major that leads nothing");
        rejects(|f| f.faction[0].role = Some(FactionRole::Trader), "two traders and no hawk");
        rejects(|f| f.faction[1].town = Some("A".into()), "mid with a capital");
        rejects(|f| f.faction[1].home = None, "mid without a home");
        rejects(|f| f.faction[1].home = Some("koldrun_hawk".into()), "home in another empire");
        rejects(|f| f.faction[1].home = Some("solaric_scholars".into()), "home with a mid");
        rejects(|f| f.faction[1].home = f.faction[2].home.clone(), "two mids in one capital");
        rejects(|f| f.faction[0].home = Some("solaric_trader".into()), "major with a home elsewhere");
        rejects(|f| f.faction[1].empire = EmpireId::Koldrun, "three mids in one empire, one in another");
        rejects(|f| f.faction[16].empire = EmpireId::Solaric, "minor that belongs to an empire");
        rejects(|f| f.default_relation.same_empire = 1001, "default relation off the scale");
        rejects(|f| f.tie[0].between[1] = "nobody".into(), "unknown id in a tie");
        rejects(|f| f.tie[0].between[1] = f.tie[0].between[0].clone(), "tie of a faction to itself");
        rejects(
            |f| {
                let mut again = f.tie[0].clone();
                again.between.reverse();
                f.tie.push(again);
            },
            "same pair twice, the other way round",
        );
        rejects(|f| f.tie[0].reason = " ".into(), "tie without a reason");
        rejects(|f| f.tie[0].reason = "The {nobody} did it.".into(), "unknown id in a reason");
        rejects(
            |f| {
                f.tie[0].kind = TieKind::Friends;
                f.tie[0].start = -10;
            },
            "start number that does not fit the kind",
        );

        // A new name or town in the file is all it takes.
        let mut renamed = base.factions.clone();
        renamed.faction[0].town = Some("Newtown".into());
        renamed.faction[1].name = "New Works".into();
        assert_eq!(renamed.market_name(PowerBlocId::SolaricHawk), "Newtown");
        assert_eq!(renamed.market_name(PowerBlocId::SolaricWorks), "New Works", "no town: the faction's name");
        assert!(toml::from_str::<FactionConfig>("id = 'a'\nname = 'A'\nempire = 'independent'").is_err(), "no rank");
        assert!(toml::from_str::<FactionConfig>(
            "id = 'minor_forest'\nname = 'A'\nempire = 'independent'\nrank = 'minor'\ntwon = 'B'"
        )
        .is_err());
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
