//! Deterministic geopolitical simulation for Stormkeel's three Great Empires,
//! twelve internal power blocs, five minor regional branches, and the Strain index.
//!
//! Zero heap churn in hot ticks; fixed 17x17 inter-bloc hostility matrix with explicit seeding.

use serde::{Deserialize, Serialize};

use crate::balance::FactionsConfig;

/// Deterministic, zero-dependency 64-bit PRNG for bit-identical replay across platforms (D-003).
/// Stores state as `(lo, hi)` `u32` halves so TOML/JSON serializers (which cap integers at `i64::MAX`)
/// never reject high-bit PRNG states during `SavedData` snapshot encoding.
#[derive(Debug, Clone, Copy, Serialize, Deserialize)]
pub struct SplitMix64 {
    state_lo: u32,
    state_hi: u32,
}

impl SplitMix64 {
    pub const fn new(seed: u64) -> Self {
        Self {
            state_lo: seed as u32,
            state_hi: (seed >> 32) as u32,
        }
    }

    pub fn next_u64(&mut self) -> u64 {
        let cur = (self.state_lo as u64) | ((self.state_hi as u64) << 32);
        let next = cur.wrapping_add(0x9e37_79b9_7f4a_7c15);
        self.state_lo = next as u32;
        self.state_hi = (next >> 32) as u32;
        let mut z = next;
        z = (z ^ (z >> 30)).wrapping_mul(0xbf58_476d_1ce4_e5b9);
        z = (z ^ (z >> 27)).wrapping_mul(0x94d0_49bb_1331_11eb);
        z ^ (z >> 31)
    }

    /// Uniform float in `[0.0, 1.0)`.
    pub fn next_f32(&mut self) -> f32 {
        ((self.next_u64() >> 40) as f32) / ((1u32 << 24) as f32)
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
#[repr(u8)]
pub enum EmpireId {
    /// Human Gothic-Industrial Overworld Surface Metropolises (`Y = 63..130`).
    Solaric = 0,
    /// Dwarven Runic-Brass Mountains & Underground Sanctuary Holds (`Y = -64..140`).
    Koldrun = 1,
    /// Ilora Mystical Arcane Floating Sky-Cities (`Y = 180..320`).
    Ilora = 2,
    /// Minor branches & independent frontier actors.
    Independent = 3,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
#[repr(u8)]
pub enum PowerBlocId {
    // Solaric Empire (Human — Gothic-Industrial)
    SolaricHawk = 0,
    SolaricWorks = 1,
    SolaricScholars = 2,
    SolaricTrader = 3,
    // Koldrun Confederation (Dwarven — Mountains & Underground Mega-Drills)
    KoldrunHawk = 4,
    KoldrunWorks = 5,
    KoldrunTrader = 6,
    KoldrunGuard = 7,
    // Ilora Dominion (Ilora — Arcane Floating Sky-Cities)
    IloraHawk = 8,
    IloraScholars = 9,
    IloraFleet = 10,
    IloraTrader = 11,
    // Minor Factions & Frontier Wildcards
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

    pub const fn empire(self) -> EmpireId {
        match self {
            Self::SolaricHawk
            | Self::SolaricWorks
            | Self::SolaricScholars
            | Self::SolaricTrader => EmpireId::Solaric,
            Self::KoldrunHawk
            | Self::KoldrunWorks
            | Self::KoldrunTrader
            | Self::KoldrunGuard => EmpireId::Koldrun,
            Self::IloraHawk
            | Self::IloraScholars
            | Self::IloraFleet
            | Self::IloraTrader => EmpireId::Ilora,
            Self::MinorForest
            | Self::MinorTowns
            | Self::MinorHills
            | Self::MinorRaiders
            | Self::MinorNomads => EmpireId::Independent,
        }
    }

    pub const fn display_name(self) -> &'static str {
        match self {
            Self::SolaricHawk => "Solvaunt (Solvarn)",
            Self::SolaricWorks => "Gantrel (Gantrel)",
            Self::SolaricScholars => "Torveil (Torveil)",
            Self::SolaricTrader => "Auremark (Ferracrest)",
            Self::KoldrunHawk => "Thrundak (Kragmound)",
            Self::KoldrunWorks => "Skoldrim (Skoldrim)",
            Self::KoldrunTrader => "Ambrund (Brundpeak)",
            Self::KoldrunGuard => "Galdward (Galdward)",
            Self::IloraHawk => "Talenis (Alenora)",
            Self::IloraScholars => "Vesperil (Alenora)",
            Self::IloraFleet => "Danelor (Danelor)",
            Self::IloraTrader => "Nirelen (Lirath)",
            Self::MinorForest => "Fernelis (Mossbough)",
            Self::MinorTowns => "Trelhaven (Alderdock)",
            Self::MinorHills => "Bramscree (Shalecut)",
            Self::MinorRaiders => "Raskeel (Boltroost)",
            Self::MinorNomads => "Sorendel",
        }
    }

    pub fn from_key(key: &str) -> Option<Self> {
        match key {
            "solaric_hawk" => Some(Self::SolaricHawk),
            "solaric_works" => Some(Self::SolaricWorks),
            "solaric_scholars" => Some(Self::SolaricScholars),
            "solaric_trader" => Some(Self::SolaricTrader),
            "koldrun_hawk" => Some(Self::KoldrunHawk),
            "koldrun_works" => Some(Self::KoldrunWorks),
            "koldrun_trader" => Some(Self::KoldrunTrader),
            "koldrun_guard" => Some(Self::KoldrunGuard),
            "ilora_hawk" => Some(Self::IloraHawk),
            "ilora_scholars" => Some(Self::IloraScholars),
            "ilora_fleet" => Some(Self::IloraFleet),
            "ilora_trader" => Some(Self::IloraTrader),
            "minor_forest" => Some(Self::MinorForest),
            "minor_towns" => Some(Self::MinorTowns),
            "minor_hills" => Some(Self::MinorHills),
            "minor_raiders" => Some(Self::MinorRaiders),
            "minor_nomads" => Some(Self::MinorNomads),
            _ => None,
        }
    }
}

fn sanitize_clamp(v: f32, lo: f32, hi: f32, fallback: f32) -> f32 {
    if v.is_finite() {
        v.clamp(lo, hi)
    } else {
        fallback.clamp(lo, hi)
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PoliticsSim {
    /// Symmetric inter-bloc hostility/affinity matrix in `[-1000, 1000]`.
    pub relations: [[i16; PowerBlocId::COUNT]; PowerBlocId::COUNT],
    /// Planetary lift-vein strain `[0.0, max_strain]` driven by Kragmound mega-drills vs Ilora stabilization.
    pub harmonic_strain: f32,
    pub max_strain: f32,
    pub crisis_threshold: f32,
    pub drill_pressure_per_hour: f32,
    pub ilora_stabilize_per_hour: f32,
    pub strain_crisis_active: bool,
    pub active_border_skirmishes: u32,
}

impl PoliticsSim {
    pub fn from_config(cfg: &FactionsConfig) -> Self {
        let mut relations = [[0i16; PowerBlocId::COUNT]; PowerBlocId::COUNT];
        for a in PowerBlocId::ALL {
            for b in PowerBlocId::ALL {
                let val = if a == b {
                    1000
                } else if a == PowerBlocId::MinorRaiders
                    || b == PowerBlocId::MinorRaiders
                {
                    -450
                } else if a.empire() == b.empire() && a.empire() != EmpireId::Independent {
                    350
                } else if a == PowerBlocId::MinorNomads || b == PowerBlocId::MinorNomads {
                    120
                } else {
                    0
                };
                relations[a as usize][b as usize] = val;
            }
        }
        for ov in &cfg.hostility_override {
            if let (Some(a), Some(b)) = (PowerBlocId::from_key(&ov.a), PowerBlocId::from_key(&ov.b))
            {
                if a == b {
                    continue;
                }
                let clamped = ov.relation.clamp(-1000, 1000) as i16;
                relations[a as usize][b as usize] = clamped;
                relations[b as usize][a as usize] = clamped;
            }
        }

        let max_strain = sanitize_clamp(cfg.harmonic_strain.max_strain, 0.2, 1.0, 1.0);
        let initial_strain = sanitize_clamp(cfg.harmonic_strain.initial, 0.0, max_strain, 0.25);
        let threshold = sanitize_clamp(cfg.harmonic_strain.crisis_threshold, 0.1, max_strain, 0.55);
        let mut sim = Self {
            relations,
            harmonic_strain: initial_strain,
            max_strain,
            crisis_threshold: threshold,
            drill_pressure_per_hour: sanitize_clamp(cfg.harmonic_strain.drill_pressure_per_hour, 0.0, 0.5, 0.004),
            ilora_stabilize_per_hour: sanitize_clamp(cfg.harmonic_strain.ilora_stabilize_per_hour, 0.0, 0.5, 0.003),
            strain_crisis_active: initial_strain >= threshold,
            active_border_skirmishes: 0,
        };
        sim.recompute_skirmish_count();
        sim
    }

    pub fn relation(&self, a: PowerBlocId, b: PowerBlocId) -> i16 {
        self.relations[a as usize][b as usize]
    }

    pub fn shift_relation(&mut self, a: PowerBlocId, b: PowerBlocId, delta: i16) {
        if a == b {
            return;
        }
        let cur = self.relations[a as usize][b as usize] as i32;
        let next = (cur + delta as i32).clamp(-1000, 1000) as i16;
        self.relations[a as usize][b as usize] = next;
        self.relations[b as usize][a as usize] = next;
    }

    /// Advance macro geopolitical state by `hours` (e.g. `1.0` per macro hour tick).
    pub fn step_hours(&mut self, hours: f32, drill_activity: f32, ilora_calm: f32) {
        if !hours.is_finite() || hours <= 0.0 {
            return;
        }
        let h = hours.clamp(0.0, 24.0);
        let d = sanitize_clamp(drill_activity, 0.0, 2.0, 1.0);
        let e = sanitize_clamp(ilora_calm, 0.0, 2.0, 1.0);
        let upper = sanitize_clamp(self.max_strain, 0.2, 1.0, 1.0);
        let cur = sanitize_clamp(self.harmonic_strain, 0.05, upper, 0.25);
        let net = (self.drill_pressure_per_hour * d - self.ilora_stabilize_per_hour * e) * h;
        // Mean-revert gently near upper/lower extremes so long servers oscillate organically.
        let relief = if cur > upper * 0.78 {
            -0.015 * h
        } else if cur < 0.22 {
            0.008 * h
        } else {
            0.0
        };
        self.harmonic_strain = sanitize_clamp(cur + net + relief, 0.05, upper.min(0.98), cur);
        self.strain_crisis_active = self.harmonic_strain >= self.crisis_threshold;

        let step_units = h.round().max(1.0) as i16;
        if self.strain_crisis_active {
            self.shift_relation(
                PowerBlocId::KoldrunHawk,
                PowerBlocId::IloraHawk,
                -3_i16.saturating_mul(step_units),
            );
            self.shift_relation(
                PowerBlocId::KoldrunGuard,
                PowerBlocId::IloraFleet,
                -2_i16.saturating_mul(step_units),
            );
        } else {
            self.shift_relation(
                PowerBlocId::KoldrunHawk,
                PowerBlocId::IloraHawk,
                step_units,
            );
        }
        self.recompute_skirmish_count();
    }

    fn recompute_skirmish_count(&mut self) {
        let mut count = 0u32;
        for i in 0..PowerBlocId::COUNT {
            for j in (i + 1)..PowerBlocId::COUNT {
                if self.relations[i][j] <= -500 {
                    count += 1;
                }
            }
        }
        self.active_border_skirmishes = count;
    }

    /// Deterministic FNV-1a state hash for soak parity.
    pub fn state_hash(&self) -> u64 {
        let mut h: u64 = 0xcbf2_9ce4_8422_2325;
        let mix = |h: &mut u64, v: u64| {
            *h ^= v;
            *h = h.wrapping_mul(0x0000_0100_0000_01b3);
        };
        mix(&mut h, self.harmonic_strain.to_bits() as u64);
        mix(&mut h, self.active_border_skirmishes as u64);
        for row in &self.relations {
            for &v in row {
                mix(&mut h, (v as u16) as u64);
            }
        }
        h
    }
}
