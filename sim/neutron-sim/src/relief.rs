//! Relief: goods that captains bring to a town whose Strain has risen, so that it falls again.
//!
//! Every delivery takes the same step off, whatever the size of the ship, and a captain can have only one on the way. So
//! it takes a group to hold the Strain of a mining town down; one captain alone only slows it.

use serde::{Deserialize, Serialize};

use crate::balance::BalanceConfig;
use crate::economy::Commodity;
use crate::factions::{MOST_RELIEF_LOADS, MOST_RELIEF_STEP};
use crate::great_works::{on_time, LONGEST_VOYAGE_HOURS};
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
    /// Loads on their way to one town at the same time.
    pub at_once: u32,
    pub loads: Vec<ReliefLoad>,
    pub delivered: u64,
}

hashed!(Relief { step in 0.0..=MOST_RELIEF_STEP as f64, from in SHARE, at_once, loads, delivered });

impl Relief {
    pub(crate) fn new(cfg: &BalanceConfig) -> Self {
        let strain = &cfg.factions.harmonic_strain;
        Self { step: strain.relief_step, from: strain.relief_from, at_once: strain.relief_loads_at_once, loads: Vec::new(), delivered: 0 }
    }

    pub(crate) fn fits(&self, cities: usize, hour: u64) -> Result<(), String> {
        must(self.at_once <= MOST_RELIEF_LOADS, || format!("{} loads of relief at once are too many", self.at_once))?;
        // Every voyage takes an hour at least.
        let most = hour.saturating_mul(cities as u64).saturating_mul(u64::from(self.at_once));
        must(self.delivered <= most, || format!("{} deliveries of relief by hour {hour} are too many", self.delivered))?;
        let crowded = (0..cities).find(|&town| self.on_the_way_to(town) > self.at_once as usize);
        must(crowded.is_none(), || format!("too many loads of relief are on their way to town {}", crowded.unwrap_or_default()))?;
        let mut captains = std::collections::HashSet::new();
        for l in &self.loads {
            must((LEAST_GOODS..=MOST_GOODS).contains(&l.goods) && l.city_idx < cities, || format!("relief {} carries nothing or goes nowhere", l.id))?;
            must(on_time(l.arrives_at_hour, hour) && l.arrives_at_hour <= hour.saturating_add(LONGEST_VOYAGE_HOURS), || format!("relief {} is not on time", l.id))?;
            must(captains.insert(l.captain), || format!("captain {} has two loads of relief", l.captain))?;
        }
        Ok(())
    }

    fn on_the_way_to(&self, city_idx: usize) -> usize {
        self.loads.iter().filter(|l| l.city_idx == city_idx).count()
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

    /// Credits for each unit of goods: half of what a building site pays. A reason to help, not a way to get rich.
    pub fn relief_pay(&self) -> u32 {
        self.works.rules.carry_pay / 2
    }

    /// A captain loads `goods` for a town that asks for them. They fill that much of the hold until
    /// [`Self::hand_over_relief`].
    ///
    /// `captain` is the player's account. The server takes it from the connection and never from what a player sends or
    /// is called: one captain can have one load on the way, and only that captain can hand it over.
    pub fn take_relief(&mut self, captain: u64, city_idx: usize, goods: u32) -> Option<ReliefLoad> {
        let busy = self.relief.loads.iter().any(|l| l.captain == captain) || self.relief.on_the_way_to(city_idx) >= self.relief.at_once as usize;
        if busy || goods < LEAST_GOODS || !self.asks_for_relief(city_idx) {
            return None;
        }
        let hours = self.voyage_hours(city_idx, self.relief_comes_from(city_idx)?);
        let load = ReliefLoad { id: self.alloc_id(), captain, city_idx, goods: goods.min(MOST_GOODS), arrives_at_hour: self.hour.saturating_add(hours) };
        self.relief.loads.push(load.clone());
        Some(load)
    }

    /// The captain who took the load hands the goods over once the voyage is done. The town gets calmer and pays the Credits this returns.
    pub fn hand_over_relief(&mut self, captain: u64, load_id: u64) -> Option<u64> {
        let hour = self.hour;
        let at = self.relief.loads.iter().position(|l| l.id == load_id && l.captain == captain && l.arrives_at_hour <= hour && on_time(l.arrives_at_hour, hour))?;
        let load = self.relief.loads.remove(at);
        let city = &mut self.cities[load.city_idx];
        city.strain = (city.strain - self.relief.step).max(CALMEST);
        self.relief.delivered = self.relief.delivered.saturating_add(1);
        self.politics.harmonic_strain = self.average_strain();
        Some(u64::from(load.goods) * u64::from(self.relief_pay()))
    }
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;
    use crate::factions::WAR_AT;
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
        world.drill_towns().next().unwrap()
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
    fn a_step_of_zero_is_the_economy_without_relief() {
        let mut off = BalanceConfig::embedded_default().unwrap();
        off.factions.harmonic_strain.relief_step = 0.0;
        let everybody = Helpers { trader: true, ..GROUP };
        for (off, nobody) in soaks(&off, &everybody).iter().zip(soaks(&BalanceConfig::embedded_default().unwrap(), &NOBODY)) {
            assert_eq!((off.relief_delivered, format!("{:?}", off.bots)), (0, format!("{:?}", nobody.bots)), "seed {}", off.seed);
        }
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
    fn the_same_resting_level_everywhere_gives_one_strain_while_nobody_delivers() {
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
            assert_eq!(w.politics.harmonic_bore_crisis_active, old >= 0.55, "hour {hour}");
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

    /// The worst a crowd can do: every load a town accepts, again and again, each from another captain.
    fn crowd(w: &mut MacroWorldSim, town: usize) -> u64 {
        let due: Vec<_> = w.relief.loads.iter().map(|l| (l.captain, l.id)).collect();
        let paid = due.into_iter().filter_map(|(captain, load)| w.hand_over_relief(captain, load)).sum();
        for captain in 0..5_000 {
            w.take_relief(captain, town, u32::MAX);
        }
        paid
    }

    #[test]
    fn no_crowd_ends_a_war_of_the_crisis_but_older_wars_can_end() {
        let pairs = [(PowerBlocId::KoldrunHawk, PowerBlocId::IloraHawk), (PowerBlocId::KoldrunGuard, PowerBlocId::IloraFleet)];
        let mut w = MacroWorldSim::canonical(&world_with_wars(0), 42);
        while w.politics.active_border_skirmishes < 2 {
            w.step_macro_hour();
        }
        let town = digging(&w);
        let mut calm = 0;
        for hour in 0..2_000 {
            crowd(&mut w, town);
            w.step_macro_hour();
            calm += u32::from(!w.politics.harmonic_bore_crisis_active);
            for (a, b) in pairs {
                assert!(w.politics.relation(a, b) <= WAR_AT, "hour {hour}: {a:?} and {b:?}");
            }
        }
        assert!(calm > 1_500, "the crowd must have calmed the drills, or this shows nothing: {calm} hours");

        // The shipped world began with a war between the hawks. A calm town still ends it, as before.
        let mut w = MacroWorldSim::canonical(&BalanceConfig::embedded_default().unwrap(), 42);
        for _ in 0..500 {
            crowd(&mut w, town);
            w.step_macro_hour();
        }
        assert!(w.politics.relation(pairs[0].0, pairs[0].1) > WAR_AT);
    }

    #[test]
    fn a_town_accepts_eight_loads_at_once_and_so_its_pay_is_bounded() {
        let mut w = tense_world();
        let town = digging(&w);
        let (hours, mut paid, mut fastest) = (240, 0, None);
        for hour in 0..hours {
            w.cities[town].strain = w.cities[town].strain.max(0.6); // always tense, so that the crowd never waits
            paid += crowd(&mut w, town);
            fastest = fastest.or((paid > 0).then_some(hour));
            assert_eq!(w.relief.loads.len(), 8);
            assert_eq!(w.sound(), Ok(()));
            w.step_macro_hour();
        }
        let voyage = fastest.unwrap();
        assert!(paid <= (hours / voyage) * 8 * u64::from(MOST_GOODS) * u64::from(w.relief_pay()), "{paid}");
    }

    #[test]
    fn only_the_captain_who_took_a_load_hands_it_over() {
        let mut w = tense_world();
        let town = digging(&w);
        let load = w.take_relief(7, town, LEAST_GOODS).unwrap();
        w.hour = load.arrives_at_hour;
        assert_eq!(w.hand_over_relief(8, load.id), None);
        assert!(w.take_relief(7, town, LEAST_GOODS).is_none(), "still on the way");
        assert!(w.hand_over_relief(7, load.id).is_some());
        assert_eq!(w.hand_over_relief(7, load.id), None, "paid once");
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
            assert_eq!(w.hand_over_relief(7, load.id), None, "the voyage takes time");
            assert!(w.take_relief(7, town, LEAST_GOODS).is_none(), "one load for each captain");
            w.hour = load.arrives_at_hour;
            let before = w.cities.iter().map(|c| c.strain).collect::<Vec<_>>();
            assert_eq!(w.hand_over_relief(7, load.id), Some(u64::from(goods.min(MOST_GOODS)) * u64::from(w.relief_pay())));
            assert_eq!(w.politics.harmonic_strain, w.average_strain(), "the world knows at once");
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
        assert_eq!(w.hand_over_relief(1, load.id), None);
        assert!(w.sound().unwrap_err().contains("not on time"));
        w.step_macro_hour();
        assert!(w.take_relief(1, town, LEAST_GOODS).is_some());
    }
}
