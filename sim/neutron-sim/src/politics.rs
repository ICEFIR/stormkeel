//! Deterministic geopolitical simulation for Stormkeel's three Great Empires,
//! twelve internal power blocs, five minor regional branches, and the Strain index.
//!
//! Zero heap churn in hot ticks; fixed 17x17 inter-bloc hostility matrix with explicit seeding.

use serde::{Deserialize, Serialize};

use crate::factions::{FactionsConfig, WAR_AT};
pub use crate::factions::{EmpireId, PowerBlocId};
use crate::state_hash::{hashed, hashed_as_number, must, SHARE};

/// Deterministic, zero-dependency 64-bit PRNG for bit-identical replay across platforms (D-003).
/// Stores state as `(lo, hi)` `u32` halves so TOML/JSON serializers (which cap integers at `i64::MAX`)
/// never reject high-bit PRNG states during `SavedData` snapshot encoding.
#[derive(Debug, Clone, Copy, Serialize, Deserialize)]
pub struct SplitMix64 {
    state_lo: u32,
    state_hi: u32,
}

hashed!(SplitMix64 { state_lo, state_hi });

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

hashed_as_number!(EmpireId, PowerBlocId);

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
    /// Average vein strain of all towns, `[0.0, max_strain]`.
    pub harmonic_strain: f32,
    pub max_strain: f32,
    pub crisis_threshold: f32,
    pub drill_pressure_per_hour: f32,
    pub elven_stabilize_per_hour: f32,
    pub harmonic_bore_crisis_active: bool,
    /// Which of [`CRISIS_PAIRS`] the drill crisis has driven into a war. Calm drills do not end it.
    pub crisis_wars: [bool; 2],
    pub active_border_skirmishes: u32,
}

/// Who the drill crisis sets against each other: those who drill and those who guard the Lift-Rings, and their fleets.
const CRISIS_PAIRS: [(PowerBlocId, PowerBlocId); 2] = [(PowerBlocId::KoldrunHawk, PowerBlocId::IloraHawk), (PowerBlocId::KoldrunGuard, PowerBlocId::IloraFleet)];

hashed!(PoliticsSim {
    relations, harmonic_strain in SHARE, max_strain in 0.2..=1.0, crisis_threshold in 0.1..=1.0, drill_pressure_per_hour in 0.0..=0.5,
    elven_stabilize_per_hour in 0.0..=0.5,
    harmonic_bore_crisis_active, crisis_wars, active_border_skirmishes,
} if Self::fits);

impl PoliticsSim {
    pub fn from_config(cfg: &FactionsConfig) -> Self {
        let start = |relation: i32| relation.clamp(-1000, 1000) as i16;
        let mut relations = [[0i16; PowerBlocId::COUNT]; PowerBlocId::COUNT];
        for a in PowerBlocId::ALL {
            for b in PowerBlocId::ALL {
                let val = if a == b {
                    1000
                } else if a == PowerBlocId::MinorRaiders || b == PowerBlocId::MinorRaiders {
                    start(cfg.default_relation.raiders)
                } else if a.empire() == b.empire() && a.empire() != EmpireId::Independent
                {
                    start(cfg.default_relation.same_empire)
                } else if a == PowerBlocId::MinorNomads || b == PowerBlocId::MinorNomads {
                    start(cfg.default_relation.nomads)
                } else {
                    start(cfg.default_relation.others)
                };
                relations[a as usize][b as usize] = val;
            }
        }
        for tie in &cfg.tie {
            let [a, b] = tie.between;
            relations[a as usize][b as usize] = start(tie.start);
            relations[b as usize][a as usize] = start(tie.start);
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
            elven_stabilize_per_hour: sanitize_clamp(cfg.harmonic_strain.elven_stabilize_per_hour, 0.0, 0.5, 0.003),
            harmonic_bore_crisis_active: initial_strain >= threshold,
            crisis_wars: [false; 2],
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
        let mut next = (cur + delta as i32).clamp(-1000, 1000) as i16;
        if let Some(i) = CRISIS_PAIRS.iter().position(|&pair| pair == (a, b) || pair == (b, a)) {
            if self.crisis_wars[i] {
                next = next.min(WAR_AT);
            } else if self.harmonic_bore_crisis_active && cur > i32::from(WAR_AT) && next <= WAR_AT {
                self.crisis_wars[i] = true;
            }
        }
        self.relations[a as usize][b as usize] = next;
        self.relations[b as usize][a as usize] = next;
    }

    fn fits(&self) -> Result<(), String> {
        let over = CRISIS_PAIRS.iter().zip(self.crisis_wars).find(|((a, b), war)| *war && self.relation(*a, *b) > WAR_AT);
        must(over.is_none(), || "a war of the drill crisis is over, but it cannot end".into())
    }

    /// The Strain of a town after `hours`. It climbs with the drills, the fae calm it, and it comes to rest at `rest`.
    pub fn town_strain(&self, strain: f32, rest: f32, hours: f32, drill_activity: f32, elven_calm: f32) -> f32 {
        let h = sanitize_clamp(hours, 0.0, 24.0, 0.0);
        let d = sanitize_clamp(drill_activity, 0.0, 2.0, 1.0);
        let e = sanitize_clamp(elven_calm, 0.0, 2.0, 1.0);
        let upper = sanitize_clamp(self.max_strain, 0.2, 1.0, 1.0);
        let cur = sanitize_clamp(strain, 0.05, upper, 0.25);
        let net = (self.drill_pressure_per_hour * d - self.elven_stabilize_per_hour * e) * h;
        let back = if cur > rest {
            -0.015 * h
        } else if cur < 0.22 {
            0.008 * h
        } else {
            0.0
        };
        sanitize_clamp(cur + net + back, 0.05, upper.min(0.98), cur)
    }

    /// Advance macro geopolitical state by `hours` (e.g. `1.0` per macro hour tick). `average` is the Strain of all
    /// towns together, `digging` that of the town with the mega-drills, which decides about the crisis.
    pub fn step_hours(&mut self, hours: f32, average: f32, digging: f32) {
        if !hours.is_finite() || hours <= 0.0 {
            return;
        }
        let h = hours.clamp(0.0, 24.0);
        self.harmonic_strain = sanitize_clamp(average, 0.0, 1.0, self.harmonic_strain);
        let digging = sanitize_clamp(digging, 0.0, 1.0, self.harmonic_strain);
        self.harmonic_bore_crisis_active = digging >= self.crisis_threshold;

        let step_units = h.round().max(1.0) as i16;
        if self.harmonic_bore_crisis_active {
            for ((a, b), worse) in CRISIS_PAIRS.into_iter().zip([-3_i16, -2]) {
                self.shift_relation(a, b, worse.saturating_mul(step_units));
            }
        } else {
            let (a, b) = CRISIS_PAIRS[0];
            self.shift_relation(a, b, step_units);
        }
        self.recompute_skirmish_count();
    }

    fn recompute_skirmish_count(&mut self) {
        let mut count = 0u32;
        for i in 0..PowerBlocId::COUNT {
            for j in (i + 1)..PowerBlocId::COUNT {
                if self.relations[i][j] <= WAR_AT {
                    count += 1;
                }
            }
        }
        self.active_border_skirmishes = count;
    }
}
