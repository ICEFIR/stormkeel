//! `config/balance/factions.toml`: the empires with the crafts and limits of their ships, and the factions with their
//! ranks, homes and starting relations.
//!
//! [`FactionsConfig::parse`] is the only way in. The build script uses this same module, so a broken file stops the
//! build. For that reason nothing here may use the rest of the crate.

use std::sync::LazyLock;

use serde::{Deserialize, Serialize};

pub const EMBEDDED_FACTIONS: &str = include_str!("../../../config/balance/factions.toml");

/// Two factions are at war at this relation or lower. The docs page reads the number from this line.
pub const WAR_AT: i16 = -500;
/// Limits of the relief settings, in the file and in a saved world.
pub const MOST_RELIEF_STEP: f32 = 0.1;
pub const MOST_RELIEF_LOADS: u32 = 100;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
#[repr(u8)]
pub enum EmpireId {
    /// Solaric Empire: humans on the surface (`Y = 63..130`). `solaric` in `factions.toml`.
    #[serde(alias = "solaric")]
    Solaric = 0,
    /// Koldrun Confederation: dwarves in and under the mountains (`Y = -64..140`). `koldrun` in `factions.toml`.
    #[serde(alias = "koldrun")]
    Koldrun = 1,
    /// Ilora Court: tall fae on floating islands (`Y = 180..320`). `ilora` in `factions.toml`.
    #[serde(alias = "ilora")]
    Ilora = 2,
    /// Minor branches & independent frontier actors.
    Independent = 3,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
#[repr(u8)]
pub enum PowerBlocId {
    // Solaric Empire
    SolaricHawk = 0,
    SolaricWorks = 1,
    SolaricScholars = 2,
    SolaricTrader = 3,
    // Koldrun Confederation
    KoldrunHawk = 4,
    KoldrunWorks = 5,
    KoldrunTrader = 6,
    KoldrunGuard = 7,
    // Ilora Court
    IloraHawk = 8,
    IloraScholars = 9,
    IloraFleet = 10,
    IloraTrader = 11,
    // Minor factions
    MinorForest = 12,
    MinorTowns = 13,
    MinorHills = 14,
    MinorRaiders = 15,
    MinorNomads = 16,
}

impl PowerBlocId {
    pub const COUNT: usize = 17;

    pub const ALL: [PowerBlocId; Self::COUNT] = [
        Self::SolaricHawk,
        Self::SolaricWorks,
        Self::SolaricScholars,
        Self::SolaricTrader,
        Self::KoldrunHawk,
        Self::KoldrunWorks,
        Self::KoldrunTrader,
        Self::KoldrunGuard,
        Self::IloraHawk,
        Self::IloraScholars,
        Self::IloraFleet,
        Self::IloraTrader,
        Self::MinorForest,
        Self::MinorTowns,
        Self::MinorHills,
        Self::MinorRaiders,
        Self::MinorNomads,
    ];

    /// The faction's id in `config/balance/factions.toml`. It says what the faction is; its name lives only in
    /// that file, so a rename never touches the code.
    pub const fn key(self) -> &'static str {
        match self {
            Self::SolaricHawk => "solaric_hawk",
            Self::SolaricWorks => "solaric_works",
            Self::SolaricScholars => "solaric_scholars",
            Self::SolaricTrader => "solaric_trader",
            Self::KoldrunHawk => "koldrun_hawk",
            Self::KoldrunWorks => "koldrun_works",
            Self::KoldrunTrader => "koldrun_trader",
            Self::KoldrunGuard => "koldrun_guard",
            Self::IloraHawk => "ilora_hawk",
            Self::IloraScholars => "ilora_scholars",
            Self::IloraFleet => "ilora_fleet",
            Self::IloraTrader => "ilora_trader",
            Self::MinorForest => "minor_forest",
            Self::MinorTowns => "minor_towns",
            Self::MinorHills => "minor_hills",
            Self::MinorRaiders => "minor_raiders",
            Self::MinorNomads => "minor_nomads",
        }
    }

    pub fn from_key(key: &str) -> Option<Self> {
        Self::ALL.into_iter().find(|bloc| bloc.key() == key)
    }

    pub const fn empire(self) -> EmpireId {
        match self {
            Self::SolaricHawk | Self::SolaricWorks | Self::SolaricScholars | Self::SolaricTrader => EmpireId::Solaric,
            Self::KoldrunHawk | Self::KoldrunWorks | Self::KoldrunTrader | Self::KoldrunGuard => EmpireId::Koldrun,
            Self::IloraHawk | Self::IloraScholars | Self::IloraFleet | Self::IloraTrader => EmpireId::Ilora,
            Self::MinorForest | Self::MinorTowns | Self::MinorHills | Self::MinorRaiders | Self::MinorNomads => {
                EmpireId::Independent
            }
        }
    }

    /// The rank that belongs to this id: hawks and traders lead their empire, the rest of an empire is mid.
    const fn rank(self) -> FactionRank {
        match self {
            Self::SolaricHawk | Self::SolaricTrader | Self::KoldrunHawk | Self::KoldrunTrader | Self::IloraHawk
            | Self::IloraTrader => FactionRank::Major,
            _ if matches!(self.empire(), EmpireId::Independent) => FactionRank::Minor,
            _ => FactionRank::Mid,
        }
    }
}

/// What a power source is made with. Cogs belong to nobody: the craft lies in what turns them.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Craft {
    /// Steam and other engines, copper wire, gunpowder.
    Machines,
    /// Rune-struck metal, lava, forge engines that turn heavy, slow gears.
    RunesAndForge,
    /// Crystal power, light, lift.
    CrystalMagic,
}

impl Craft {
    pub fn slug(self) -> &'static str {
        match self {
            Self::Machines => "machines",
            Self::RunesAndForge => "runes_and_forge",
            Self::CrystalMagic => "crystal_magic",
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct HarmonicStrainConfig {
    pub initial: f32,
    pub drill_pressure_per_hour: f32,
    pub ilora_stabilize_per_hour: f32,
    pub crisis_threshold: f32,
    pub max_strain: f32,
    /// What one delivery of relief takes off a town.
    pub relief_step: f32,
    /// A town above this asks for relief.
    pub relief_from: f32,
    /// Loads on their way to one town at the same time.
    pub relief_loads_at_once: u32,
    pub rest: RestingStrain,
}

/// Where the Strain of a town comes to rest when nobody helps.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct RestingStrain {
    /// Towns that dig ore.
    pub mines: f32,
    pub towns: f32,
    pub fae: f32,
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
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct FactionConfig {
    /// Says which empire the faction belongs to and what it does there.
    pub id: PowerBlocId,
    pub name: String,
    pub rank: FactionRank,
    /// Mids only: id of the major in whose capital they have their district or yard.
    #[serde(default)]
    pub home: Option<PowerBlocId>,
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
    pub between: [PowerBlocId; 2],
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
            LazyLock::new(|| FactionsConfig::parse(EMBEDDED_FACTIONS).expect("the build script has checked this file"));
        &FILE
    }

    /// Reads and checks a factions file.
    pub fn parse(text: &str) -> Result<Self, String> {
        let cfg: Self = toml::from_str(text).map_err(|e| format!("factions.toml parse error: {e}"))?;
        cfg.validate()?;
        Ok(cfg)
    }

    /// The great power behind an empire. Independent ships have none; ask for them separately.
    pub fn empire(&self, id: EmpireId) -> &EmpireConfig {
        self.empire.iter().find(|e| e.id == id).unwrap_or_else(|| panic!("{id:?} is no great power of factions.toml"))
    }

    /// What people read for an empire, where the code has only its id.
    pub fn empire_name(&self, id: EmpireId) -> &str {
        match id {
            EmpireId::Independent => "Independent",
            _ => &self.empire(id).name,
        }
    }

    /// Name of a faction's market: its town, or the faction itself when it has no town.
    pub fn market_name(&self, bloc: PowerBlocId) -> &str {
        let f = self.faction.iter().find(|f| f.id == bloc).expect("a checked file lists every faction");
        f.town.as_deref().unwrap_or(&f.name)
    }

    pub fn validate(&self) -> Result<(), String> {
        let check_f32 = |name: &str, v: f32, lo: f32, hi: f32| -> Result<(), String> {
            if !v.is_finite() || v < lo || v > hi {
                Err(format!("factions.toml invalid float '{name}' = {v} (expected finite in [{lo}, {hi}])"))
            } else {
                Ok(())
            }
        };
        let hs = &self.harmonic_strain;
        check_f32("harmonic_strain.max_strain", hs.max_strain, 0.2, 1.0)?;
        check_f32("harmonic_strain.initial", hs.initial, 0.0, hs.max_strain)?;
        check_f32("harmonic_strain.crisis_threshold", hs.crisis_threshold, 0.1, hs.max_strain)?;
        check_f32("harmonic_strain.drill_pressure_per_hour", hs.drill_pressure_per_hour, 0.0, 0.5)?;
        check_f32("harmonic_strain.ilora_stabilize_per_hour", hs.ilora_stabilize_per_hour, 0.0, 0.5)?;
        check_f32("harmonic_strain.relief_step", hs.relief_step, 0.0, MOST_RELIEF_STEP)?;
        if hs.relief_loads_at_once > MOST_RELIEF_LOADS {
            return Err(format!("factions.toml harmonic_strain.relief_loads_at_once = {} is more than {MOST_RELIEF_LOADS}", hs.relief_loads_at_once));
        }
        check_f32("harmonic_strain.relief_from", hs.relief_from, 0.0, 1.0)?;
        for (kind, level) in [("mines", hs.rest.mines), ("towns", hs.rest.towns), ("fae", hs.rest.fae)] {
            check_f32(&format!("harmonic_strain.rest.{kind}"), level, 0.05, hs.max_strain)?;
        }
        let defaults = &self.default_relation;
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
        let empty = |text: &str| text.trim().is_empty();
        let mut listed = [false; PowerBlocId::COUNT];
        for f in &self.faction {
            let id = f.id.key();
            if std::mem::replace(&mut listed[f.id as usize], true) {
                return Err(format!("factions.toml lists faction '{id}' twice"));
            }
            if empty(&f.name) || f.town.as_deref().is_some_and(empty) {
                return Err(format!("factions.toml faction '{id}' has an empty name or town"));
            }
            let fits = f.rank == f.id.rank()
                && match f.rank {
                    FactionRank::Major => f.town.is_some() && f.home.is_none(),
                    FactionRank::Mid => f.town.is_none() && f.home.is_some(),
                    FactionRank::Minor => f.home.is_none(),
                };
            if !fits {
                return Err(format!(
                    "factions.toml faction '{id}' breaks the rules of its rank: hawks and traders are majors with a \
                     capital, all others of an empire are mids with a home and no capital, the free peoples are minors"
                ));
            }
        }
        if let Some(bloc) = PowerBlocId::ALL.into_iter().find(|&b| !listed[b as usize]) {
            return Err(format!("factions.toml does not list faction '{}'", bloc.key()));
        }
        let mut hosts = Vec::new();
        for (f, home) in self.faction.iter().filter_map(|f| Some((f, f.home?))) {
            if home.rank() != FactionRank::Major || home.empire() != f.id.empire() {
                return Err(format!("factions.toml faction '{}': home '{}' is no major of its empire", f.id.key(), home.key()));
            }
            if hosts.contains(&home) {
                return Err(format!("factions.toml: two mids live in the capital of '{}'", home.key()));
            }
            hosts.push(home);
        }
        let craft = &self.craft_factor;
        check_f32("craft_factor.own", craft.own, 1.0, 3.0)?;
        check_f32("craft_factor.borrowed", craft.borrowed, 0.1, 1.0)?;
        let free = &self.independent_ships;
        check_f32("independent_ships.craft_factor", free.craft_factor, craft.borrowed, craft.own)?;
        let ships = self.empire.iter().map(|e| (e.name.as_str(), e.max_rpm, e.pump_reach_b));
        for (who, rpm, pump) in ships.chain([("independent_ships", free.max_rpm, free.pump_reach_b)]) {
            check_f32(&format!("{who} max_rpm"), rpm, 16.0, 256.0)?;
            check_f32(&format!("{who} pump_reach_b"), pump, 4.0, 64.0)?;
        }
        for craft in [Craft::Machines, Craft::RunesAndForge, Craft::CrystalMagic] {
            if self.empire.iter().filter(|e| e.first_craft == craft).count() != 1 {
                return Err(format!("factions.toml: exactly one empire must master {}", craft.slug()));
            }
        }
        for e in &self.empire {
            if e.id == EmpireId::Independent || empty(&e.name) || empty(&e.flagship) || e.ruler.as_deref().is_some_and(empty) {
                return Err(format!("factions.toml empire {:?} is no great power or has an empty field", e.id));
            }
        }
        for empire in [EmpireId::Solaric, EmpireId::Koldrun, EmpireId::Ilora] {
            if self.empire.iter().filter(|e| e.id == empire).count() != 1 {
                return Err(format!("factions.toml must list the empire {empire:?} exactly once"));
            }
        }
        let mut tied = [[false; PowerBlocId::COUNT]; PowerBlocId::COUNT];
        for tie in &self.tie {
            let [a, b] = tie.between;
            let pair = format!("factions.toml tie '{}' - '{}'", a.key(), b.key());
            if a == b {
                return Err(format!("{pair} joins a faction to itself"));
            }
            let (lo, hi) = ((a as usize).min(b as usize), (a as usize).max(b as usize));
            if std::mem::replace(&mut tied[lo][hi], true) {
                return Err(format!("{pair} is listed twice"));
            }
            if empty(&tie.reason) {
                return Err(format!("{pair} has no reason"));
            }
            check_names(&tie.reason).map_err(|e| format!("{pair}: {e}"))?;
            let range = tie.kind.start_range();
            if !range.contains(&tie.start) {
                return Err(format!(
                    "{pair}: start {} does not fit {:?} ({} to {})",
                    tie.start,
                    tie.kind,
                    range.start(),
                    range.end()
                ));
            }
        }
        Ok(())
    }
}

/// A reason names factions as `{id}`, so that a rename never touches the ties. Every brace must belong to such a name.
fn check_names(reason: &str) -> Result<(), String> {
    let mut rest = reason;
    while let Some(at) = rest.find(['{', '}']) {
        let after = &rest[at + 1..];
        let end = after.find(['{', '}']).filter(|&end| rest[at..].starts_with('{') && after[end..].starts_with('}'));
        let Some(end) = end else {
            return Err("a brace in the reason has no partner".into());
        };
        let id = &after[..end];
        PowerBlocId::from_key(id).ok_or_else(|| format!("the reason names an unknown faction '{id}'"))?;
        rest = &after[end + 1..];
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::politics::PoliticsSim;

    fn faction(f: &mut FactionsConfig, id: PowerBlocId) -> &mut FactionConfig {
        f.faction.iter_mut().find(|f2| f2.id == id).unwrap()
    }

    fn empire(f: &mut FactionsConfig, id: EmpireId) -> &mut EmpireConfig {
        f.empire.iter_mut().find(|e| e.id == id).unwrap()
    }

    #[test]
    fn a_broken_file_is_refused() {
        use EmpireId::*;
        use PowerBlocId::*;
        let base = FactionsConfig::embedded();
        let rejects = |change: fn(&mut FactionsConfig), why: &str| {
            let mut cfg = base.clone();
            change(&mut cfg);
            assert!(cfg.validate().is_err(), "{why}");
        };
        rejects(|f| f.faction.push(f.faction[0].clone()), "faction listed twice");
        rejects(|f| f.harmonic_strain.relief_step = 0.2, "relief that calms a town at once");
        rejects(|f| f.harmonic_strain.relief_step = -0.01, "relief that makes it worse");
        rejects(|f| f.harmonic_strain.relief_loads_at_once = 101, "a crowd on its way to one town");
        rejects(|f| f.harmonic_strain.relief_from = f32::NAN, "no limit for relief");
        rejects(|f| f.harmonic_strain.rest.mines = 1.1, "mines above the most Strain there is");
        rejects(|f| f.harmonic_strain.rest.fae = 0.0, "a town calmer than any can be");
        let mut off = base.clone();
        off.harmonic_strain.relief_step = 0.0;
        assert_eq!(off.validate(), Ok(()));
        rejects(|f| drop(f.faction.pop()), "missing faction");
        rejects(|f| faction(f, SolaricHawk).name.clear(), "empty name");
        rejects(|f| faction(f, SolaricHawk).town = Some(" ".into()), "empty town");
        rejects(|f| faction(f, SolaricHawk).town = None, "major without a capital");
        rejects(|f| faction(f, SolaricHawk).rank = FactionRank::Mid, "hawk that is no major");
        rejects(|f| faction(f, SolaricHawk).home = Some(SolaricTrader), "major with a home elsewhere");
        rejects(|f| faction(f, SolaricWorks).rank = FactionRank::Major, "third major in an empire");
        rejects(|f| faction(f, SolaricWorks).town = Some("A".into()), "mid with a capital");
        rejects(|f| faction(f, SolaricWorks).home = None, "mid without a home");
        rejects(|f| faction(f, SolaricWorks).home = Some(KoldrunHawk), "home in another empire");
        rejects(|f| faction(f, SolaricWorks).home = Some(SolaricScholars), "home with a mid");
        rejects(|f| faction(f, SolaricWorks).home = Some(SolaricTrader), "two mids in one capital");
        rejects(|f| faction(f, MinorTowns).rank = FactionRank::Mid, "free people as a mid");
        rejects(|f| f.empire.retain(|e| e.id != Ilora), "missing empire");
        rejects(|f| f.empire.push(f.empire[0].clone()), "empire listed twice");
        rejects(|f| empire(f, Solaric).id = Independent, "the free peoples are no great power");
        rejects(|f| empire(f, Koldrun).ruler = Some(" ".into()), "empty ruler");
        rejects(|f| empire(f, Koldrun).first_craft = Craft::Machines, "two empires with one craft");
        rejects(|f| empire(f, Solaric).max_rpm = 512.0, "faster than Create allows");
        rejects(|f| empire(f, Solaric).pump_reach_b = f32::NAN, "pump reach that is no number");
        rejects(|f| f.craft_factor.own = 0.9, "own craft weaker than plain work");
        rejects(|f| f.craft_factor.borrowed = 1.1, "borrowed craft stronger than plain work");
        rejects(|f| f.independent_ships.craft_factor = 0.5, "independent ships below a borrowed craft");
        rejects(|f| f.default_relation.same_empire = 1001, "default relation off the scale");
        rejects(|f| f.tie[0].between[1] = f.tie[0].between[0], "tie of a faction to itself");
        rejects(
            |f| {
                let mut again = f.tie[0].clone();
                again.between.reverse();
                f.tie.push(again);
            },
            "same pair twice, the other way round",
        );
        rejects(|f| f.tie[0].reason = " ".into(), "tie without a reason");
        rejects(
            |f| {
                f.tie[0].kind = TieKind::Friends;
                f.tie[0].start = -10;
            },
            "start number that does not fit the kind",
        );
        for (from, to) in [
            ("id = \"solaric_hawk\"", "id = \"solaric_hwak\""),
            ("home = \"solaric_hawk\"", "home = \"nobody\""),
            ("rank = \"major\"\n", ""),
            ("rank = \"minor\"", "rank = \"minor\"\ntwon = \"A\""),
            ("[craft_factor]", "[craft_factors]"),
        ] {
            assert!(EMBEDDED_FACTIONS.contains(from), "{from}");
            assert!(FactionsConfig::parse(&EMBEDDED_FACTIONS.replacen(from, to, 1)).is_err(), "{from} -> {to}");
        }
    }

    #[test]
    fn every_brace_in_a_reason_belongs_to_a_faction() {
        assert_eq!(check_names("{solaric_hawk} and {minor_towns}."), Ok(()));
        for bad in ["{solaric_hawk", "solaric_hawk}", "{solaric_{hawk}", "{}", "{nobody}", "a } b { c"] {
            assert!(check_names(bad).is_err(), "{bad}");
        }
        let mut cfg = FactionsConfig::embedded().clone();
        cfg.tie[0].reason = "Feud with {solaric_hawk".into();
        let [a, b] = cfg.tie[0].between.map(PowerBlocId::key);
        let error = cfg.validate().unwrap_err();
        assert!(error.contains(a) && error.contains(b), "{error}");
    }

    #[test]
    fn a_name_or_town_lives_only_in_the_file() {
        let mut cfg = FactionsConfig::embedded().clone();
        faction(&mut cfg, PowerBlocId::SolaricHawk).town = Some("Newtown".into());
        faction(&mut cfg, PowerBlocId::SolaricWorks).name = "New Works".into();
        assert_eq!(cfg.market_name(PowerBlocId::SolaricHawk), "Newtown");
        assert_eq!(cfg.market_name(PowerBlocId::SolaricWorks), "New Works", "no town: the faction's name");
    }

    /// Row and column in the order of `PowerBlocId::ALL`.
    #[rustfmt::skip]
    const START_RELATIONS: [[i16; 17]; 17] = [
        [1000, 350, 350, 50, -100, 0, 0, 0, -450, 0, -320, 0, 0, 50, 0, -450, 120],
        [350, 1000, 350, 350, 0, 550, 0, 0, 0, 0, 0, 0, 0, 0, 0, -450, 120],
        [350, 350, 1000, 350, 0, 0, 0, 0, -600, 220, 0, 0, 0, 0, 0, -450, 150],
        [50, 350, 350, 1000, 0, 0, 150, 0, 0, 0, 0, 100, -260, 0, 0, -120, 120],
        [-100, 0, 0, 0, 1000, 350, 350, -350, -750, 0, 0, 0, 0, 0, -50, -450, 120],
        [0, 550, 0, 0, 350, 1000, 350, 350, 0, 0, 0, 0, 0, 0, 0, -450, 120],
        [0, 0, 0, 150, 350, 350, 1000, 350, 0, 0, 0, 0, 0, 350, 0, -450, 120],
        [0, 0, 0, 0, -350, 350, 350, 1000, 0, 0, -650, 0, 0, 0, 0, -450, 120],
        [-450, 0, -600, 0, -750, 0, 0, 0, 1000, 350, 350, -160, -350, 0, 0, -450, 120],
        [0, 0, 220, 0, 0, 0, 0, 0, 350, 1000, 350, 350, 0, 0, 0, -450, 120],
        [-320, 0, 0, 0, 0, 0, 0, -650, 350, 350, 1000, 350, 0, 0, 0, -450, 120],
        [0, 0, 0, 100, 0, 0, 0, 0, -160, 350, 350, 1000, 50, 0, 0, -450, 120],
        [0, 0, 0, -260, 0, 0, 0, 0, -350, 0, 0, 50, 1000, 400, 0, -450, 120],
        [50, 0, 0, 0, 0, 0, 350, 0, 0, 0, 0, 0, 400, 1000, 400, -450, 120],
        [0, 0, 0, 0, -50, 0, 0, 0, 0, 0, 0, 0, 0, 400, 1000, -450, 400],
        [-450, -450, -450, -120, -450, -450, -450, -450, -450, -450, -450, -450, -450, -450, -450, 1000, -50],
        [120, 120, 150, 120, 120, 120, 120, 120, 120, 120, 120, 120, 120, 120, 400, -50, 1000],
    ];

    #[test]
    fn no_start_relation_changes_by_accident() {
        let sim = PoliticsSim::from_config(FactionsConfig::embedded());
        for a in PowerBlocId::ALL {
            for b in PowerBlocId::ALL {
                assert_eq!(sim.relation(a, b), START_RELATIONS[a as usize][b as usize], "{} - {}", a.key(), b.key());
            }
        }
    }

    #[test]
    fn the_docs_page_counts_the_wars_of_the_simulation() {
        let page = include_str!("../../../docs/design/faction-ties.md");
        let wars = |cfg: &FactionsConfig| PoliticsSim::from_config(cfg).active_border_skirmishes;
        let n = wars(FactionsConfig::embedded());
        assert!(page.contains(&format!("{n} pairs start at war")), "the page does not say {n}");
        // The same change is tested for the page in scripts/tests/test_faction_docs.py.
        let mut raiders_at_war = FactionsConfig::embedded().clone();
        raiders_at_war.default_relation.raiders = -500;
        assert_eq!(wars(&raiders_at_war), 17);
    }
}
