//! Relief: goods that captains bring to a town whose Strain has risen, so that it falls again.
//!
//! Every delivery takes the same step off, whatever the size of the ship, and a captain can have only one on the way. So
//! it takes a group to hold the Strain of a mining town down; one captain alone only slows it.

use serde::{Deserialize, Serialize};

use crate::balance::BalanceConfig;
use crate::economy::Commodity;
use crate::great_works::{on_time, LONGEST_VOYAGE_HOURS, MOST_LOADS};
use crate::state_hash::{hashed, must, SHARE};
use crate::world_graph::MacroWorldSim;

/// Less would be no help, and more is not paid.
pub const LEAST_GOODS: u32 = 10;
pub const MOST_GOODS: u32 = 80;
/// No town gets calmer than this.
const CALMEST: f32 = 0.05;

/// Goods on their way in a captain's hold.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ReliefLoad {
    pub id: u64,
    pub captain: u64,
    pub city_idx: usize,
    pub goods: u32,
    pub arrives_at_hour: u64,
}

hashed!(ReliefLoad { id, captain, city_idx, goods, arrives_at_hour });

/// A world keeps the numbers it began with.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Relief {
    pub step: f32,
    pub from: f32,
    /// Credits for each unit of goods.
    pub pay: u32,
    pub loads: Vec<ReliefLoad>,
    pub delivered: u64,
}

hashed!(Relief { step in 0.0..=0.125, from in SHARE, pay, loads, delivered });

impl Relief {
    pub(crate) fn new(cfg: &BalanceConfig) -> Self {
        let strain = &cfg.factions.harmonic_strain;
        // Half of what a building site pays: a reason to help, not a way to get rich.
        Self { step: strain.relief_step, from: strain.relief_from, pay: cfg.economy.great_works.carry_pay / 2, loads: Vec::new(), delivered: 0 }
    }

    pub(crate) fn fits(&self, cities: usize, hour: u64) -> Result<(), String> {
        must(self.pay <= 1_000, || format!("relief pays {} Credits for each unit", self.pay))?;
        must(self.loads.len() <= MOST_LOADS, || format!("{} loads of relief are too many", self.loads.len()))?;
        let mut captains = std::collections::HashSet::new();
        for l in &self.loads {
            must((LEAST_GOODS..=MOST_GOODS).contains(&l.goods) && l.city_idx < cities, || format!("relief {} carries nothing or goes nowhere", l.id))?;
            must(on_time(l.arrives_at_hour, hour) && l.arrives_at_hour <= hour.saturating_add(LONGEST_VOYAGE_HOURS), || format!("relief {} is not on time", l.id))?;
            must(captains.insert(l.captain), || format!("captain {} has two loads of relief", l.captain))?;
        }
        Ok(())
    }
}

impl MacroWorldSim {
    pub(crate) fn step_relief(&mut self) {
        let hour = self.hour;
        self.relief.loads.retain(|l| on_time(l.arrives_at_hour, hour));
    }

    pub fn asks_for_relief(&self, city_idx: usize) -> bool {
        self.relief.step > 0.0 && self.cities.get(city_idx).is_some_and(|c| c.strain > self.relief.from)
    }

    /// Food and medicine come from the nearest other town that makes honey.
    fn relief_comes_from(&self, city_idx: usize) -> Option<usize> {
        (0..self.cities.len())
            .filter(|&i| i != city_idx && self.cities[i].produce_per_hour[Commodity::HoneyFluid as usize] > 0)
            .min_by(|&a, &b| self.blocks_between(city_idx, a).total_cmp(&self.blocks_between(city_idx, b)))
    }

    /// A captain loads `goods` for a town that asks for them. They fill that much of the hold until
    /// [`Self::hand_over_relief`].
    pub fn take_relief(&mut self, captain: u64, city_idx: usize, goods: u32) -> Option<ReliefLoad> {
        let busy = self.relief.loads.iter().any(|l| l.captain == captain) || self.relief.loads.len() >= MOST_LOADS;
        if busy || goods < LEAST_GOODS || !self.asks_for_relief(city_idx) {
            return None;
        }
        let hours = self.voyage_hours(city_idx, self.relief_comes_from(city_idx)?);
        let load = ReliefLoad { id: self.alloc_id(), captain, city_idx, goods: goods.min(MOST_GOODS), arrives_at_hour: self.hour.saturating_add(hours) };
        self.relief.loads.push(load.clone());
        Some(load)
    }

    /// Hands the goods over once the voyage is done. The town gets calmer and pays the Credits this returns.
    pub fn hand_over_relief(&mut self, load_id: u64) -> Option<u64> {
        let hour = self.hour;
        let at = self.relief.loads.iter().position(|l| l.id == load_id && l.arrives_at_hour <= hour && on_time(l.arrives_at_hour, hour))?;
        let load = self.relief.loads.remove(at);
        let city = &mut self.cities[load.city_idx];
        city.strain = (city.strain - self.relief.step).max(CALMEST);
        self.relief.delivered += 1;
        Some(u64::from(load.goods) * u64::from(self.relief.pay))
    }
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;
    use crate::great_works::LATE_AFTER_HOURS;
    use crate::politics::PowerBlocId;
    use crate::state_hash::Sound;
    use crate::world_graph::tests::{world_with_wars, SEEDS};
    use crate::world_graph::{run_economy_soak_with, BotArchetype, EconomySoakReport, Helpers};

    const NOBODY: Helpers = Helpers { trader: false, captains: 0, every_hours: 1 };
    /// Sets out again as soon as the last load is handed over.
    const ONE: Helpers = Helpers { trader: false, captains: 1, every_hours: 1 };
    /// Eight deliveries in 24 hours.
    const GROUP: Helpers = Helpers { trader: false, captains: 4, every_hours: 12 };

    /// Two loads on their way, whatever the Strain.
    pub(crate) fn send_relief(world: &mut MacroWorldSim) {
        let arrives_at_hour = world.hour + 2;
        for captain in [1, 2] {
            let id = world.alloc_id();
            world.relief.loads.push(ReliefLoad { id, captain, city_idx: 3, goods: 20, arrives_at_hour });
        }
    }

    fn digging(world: &MacroWorldSim) -> usize {
        world.cities.iter().position(|c| c.market.owner_bloc == PowerBlocId::KoldrunHawk).unwrap()
    }

    /// The standard world at an hour at which the mining towns ask for relief.
    fn tense_world() -> MacroWorldSim {
        let mut w = MacroWorldSim::canonical(&BalanceConfig::embedded_default().unwrap(), 42);
        while !w.asks_for_relief(digging(&w)) {
            w.step_macro_hour();
        }
        w
    }

    fn soaks(cfg: &BalanceConfig, helpers: &Helpers) -> Vec<EconomySoakReport> {
        SEEDS.iter().map(|&seed| run_economy_soak_with(cfg, 500, seed, helpers)).collect()
    }

    #[test]
    fn if_nobody_helps_the_shipped_world_stays_as_it_was() {
        let cfg = BalanceConfig::embedded_default().unwrap();
        let mut all_alike = cfg.clone();
        let rest = &mut all_alike.factions.harmonic_strain.rest;
        (rest.towns, rest.fae) = (rest.mines, rest.mines);
        for (now, before) in soaks(&cfg, &NOBODY).iter().zip(soaks(&all_alike, &NOBODY)) {
            assert_eq!(format!("{:?}", now.bots), format!("{:?}", before.bots), "seed {}", now.seed);
            assert!(now.failures.is_empty() && now.final_wars == 3, "seed {}: {:?}", now.seed, now.failures);
            assert!((155..=175).contains(&now.crisis_hour.unwrap()), "seed {}: {:?}", now.seed, now.crisis_hour);
        }
    }

    /// The rule before towns had a Strain of their own, written down again.
    #[test]
    fn the_same_resting_level_everywhere_gives_one_strain_for_the_whole_world() {
        let mut cfg = BalanceConfig::embedded_default().unwrap();
        let rest = &mut cfg.factions.harmonic_strain.rest;
        (rest.mines, rest.towns, rest.fae) = (0.78, 0.78, 0.78);
        let mut w = MacroWorldSim::canonical(&cfg, 42);
        let mut old = 0.28_f32;
        for hour in 1..=2000 {
            let mut rng = w.rng;
            let (drills, calm) = (0.85 + 0.35 * rng.next_f32(), 0.75 + 0.35 * rng.next_f32());
            let back = if old > 0.78 { -0.015 } else if old < 0.22 { 0.008 } else { 0.0 };
            old = (old + (0.0045 * drills - 0.0032 * calm) + back).clamp(0.05, 0.98);
            w.step_macro_hour();
            assert!(w.cities.iter().all(|c| c.strain == old), "hour {hour}");
            assert!((w.politics.harmonic_strain - old).abs() < 1e-5, "hour {hour}");
            assert_eq!(w.politics.strain_crisis_active, old >= 0.55, "hour {hour}");
        }
    }

    #[test]
    fn one_captain_delays_the_war_and_a_group_prevents_it() {
        for (wars_at_first, wars_with_a_group) in [(0, 0), (3, 2)] {
            let cfg = world_with_wars(wars_at_first);
            let [nobody, one, group] = [NOBODY, ONE, GROUP].map(|helpers| soaks(&cfg, &helpers));
            for ((nobody, one), group) in nobody.iter().zip(&one).zip(&group) {
                let seed = nobody.seed;
                let (alone, delayed) = (nobody.crisis_hour.unwrap(), one.crisis_hour.expect("one captain must not stop it"));
                assert!(delayed >= alone + 50, "seed {seed}: {alone} and {delayed}");
                assert_eq!(one.final_wars, nobody.final_wars, "seed {seed}");
                assert_eq!((group.crisis_hour, group.final_wars), (None, wars_with_a_group), "seed {seed}");
                assert!(group.relief_delivered <= 8 * 500 / 24, "seed {seed}: {}", group.relief_delivered);
                for report in [one, group] {
                    assert!(report.failures.is_empty(), "seed {seed}: {:?}", report.failures);
                }
            }
        }
    }

    #[test]
    fn a_war_that_has_begun_is_not_ended_by_the_same_group() {
        let mut w = MacroWorldSim::canonical(&world_with_wars(0), 42);
        while !w.politics.strain_crisis_active {
            w.step_macro_hour();
        }
        let town = digging(&w);
        for hour in 0..500_u64 {
            for load in w.relief.loads.iter().map(|l| l.id).collect::<Vec<_>>() {
                w.hand_over_relief(load);
            }
            for captain in (0..4).filter(|c| (hour + c).is_multiple_of(12)) {
                w.take_relief(captain, town, LEAST_GOODS);
            }
            w.step_macro_hour();
        }
        assert!(w.politics.active_border_skirmishes > 0);
    }

    #[test]
    fn relief_makes_the_trader_no_richer_than_a_fighter() {
        let cfg = BalanceConfig::embedded_default().unwrap();
        let everybody = Helpers { trader: true, ..NOBODY };
        for (with, without) in soaks(&cfg, &everybody).iter().zip(soaks(&cfg, &NOBODY)) {
            let has = |r: &EconomySoakReport, who| r.bots.iter().find(|b| b.archetype == who).unwrap().final_credits;
            let trader = has(with, BotArchetype::Trader);
            assert!(trader > has(&without, BotArchetype::Trader), "seed {}: relief must be worth a trader's while", with.seed);
            for who in BotArchetype::ALL.into_iter().filter(|w| w.fights()) {
                assert!(trader * 2 < has(with, who), "seed {}: {}", with.seed, who.name());
                assert!(has(with, who) * 10 > has(&without, who) * 9, "seed {}: {} cannot live with it", with.seed, who.name());
            }
        }
    }

    #[test]
    fn fighters_can_live_with_the_peace_of_a_group() {
        let cfg = BalanceConfig::embedded_default().unwrap();
        let saved = |reports: Vec<EconomySoakReport>, who| reports.iter().map(|r| r.bots.iter().find(|b| b.archetype == who).unwrap().final_credits).sum::<u64>();
        for who in BotArchetype::ALL.into_iter().filter(|w| w.fights()) {
            let (peace, war) = (saved(soaks(&cfg, &GROUP), who), saved(soaks(&cfg, &NOBODY), who));
            assert!(peace * 10 > war * 9, "{}: {peace} of {war}", who.name());
        }
    }

    #[test]
    fn a_delivery_calms_one_town_and_pays_the_same_step_for_every_ship() {
        let mut w = tense_world();
        let town = digging(&w);
        w.cities[town].strain = 0.6;
        for goods in [LEAST_GOODS, 10_000] {
            let load = w.take_relief(7, town, goods).unwrap();
            assert_eq!(w.hand_over_relief(load.id), None, "the voyage takes time");
            assert!(w.take_relief(7, town, LEAST_GOODS).is_none(), "one load for each captain");
            w.hour = load.arrives_at_hour;
            let before = w.cities.iter().map(|c| c.strain).collect::<Vec<_>>();
            assert_eq!(w.hand_over_relief(load.id), Some(u64::from(goods.min(MOST_GOODS)) * u64::from(w.relief.pay)));
            for (i, (city, before)) in w.cities.iter().zip(before).enumerate() {
                assert_eq!(city.strain, if i == town { before - w.relief.step } else { before }, "{}", city.name);
            }
        }
        assert_eq!(w.relief.delivered, 2);
    }

    #[test]
    fn a_calm_town_asks_for_nothing_and_zero_switches_relief_off() {
        let mut w = tense_world();
        let (town, calm) = (digging(&w), w.cities.iter().position(|c| c.market.owner_bloc == PowerBlocId::IloraHawk).unwrap());
        assert!(w.take_relief(1, calm, LEAST_GOODS).is_none());
        assert!(w.take_relief(1, 999, LEAST_GOODS).is_none());
        assert!(w.take_relief(1, town, LEAST_GOODS - 1).is_none());
        w.relief.step = 0.0;
        assert!(w.take_relief(1, town, LEAST_GOODS).is_none());
    }

    #[test]
    fn a_late_load_is_given_up() {
        let mut w = tense_world();
        let town = digging(&w);
        let load = w.take_relief(1, town, LEAST_GOODS).unwrap();
        w.hour = load.arrives_at_hour + LATE_AFTER_HOURS;
        assert_eq!(w.sound(), Ok(()));
        w.hour += 1;
        assert_eq!(w.hand_over_relief(load.id), None);
        assert!(w.sound().unwrap_err().contains("not on time"));
        w.step_macro_hour();
        assert!(w.take_relief(1, town, LEAST_GOODS).is_some());
    }
}
