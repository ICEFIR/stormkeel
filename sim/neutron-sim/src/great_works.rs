//! Great Works: big buildings that towns put up when no war needs their yards and crews.
//!
//! A site needs a fixed number of parts and has a fixed budget. Factory owners make parts, captains carry them from the
//! workshop to the site, and the site is gone when the building stands. With no war three sites can be open, with one
//! war two, with two wars one. When a war begins, the oldest sites go on and the others rest until there is peace again.
//! From three wars on all of them rest. What is already under way still arrives.
//!
//! The town owns the parts, so no goods leave a market and no price moves.

use glam::Vec3;
use serde::{Deserialize, Serialize};

use crate::politics::PowerBlocId;
use crate::state_hash::{hashed, must};
use crate::world_graph::MacroWorldSim;

/// From this many wars on, every yard makes guns.
const NO_WORK_AT_WARS: u32 = 3;
/// How far a loaded ship gets in an hour, like the convoys.
const BLOCKS_PER_HOUR: f32 = 1400.0;
/// A captain who does not hand over a load this long after it could be there has lost the contract.
pub(crate) const LATE_AFTER_HOURS: u64 = 48;
pub(crate) const MOST_LOADS: usize = 4096;
pub(crate) const LONGEST_VOYAGE_HOURS: u64 = 10_000;

/// Whether a load that could arrive at one hour is still waited for at another.
pub(crate) fn on_time(arrives_at_hour: u64, hour: u64) -> bool {
    hour <= arrives_at_hour.saturating_add(LATE_AFTER_HOURS)
}

/// `[great_works]` in `economy.toml`. A world keeps the numbers it began with.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct WorksConfig {
    /// `0` switches the contracts off.
    pub parts_per_site: u32,
    /// The least time between two openings, so that finished sites do not bring money without end.
    pub hours_between_sites: u32,
    /// Parts the town's own yard makes, so that a site gets ready without a factory owner too.
    pub yard_parts_per_hour: u32,
    pub make_pay: u32,
    pub carry_pay: u32,
    /// What a captain who works for thanks is paid, in percent of the full pay.
    pub at_cost_percent: u32,
    /// Standing with the town for every ten parts carried at cost.
    pub thanks_per_ten_parts: u32,
}

hashed!(WorksConfig { parts_per_site, hours_between_sites, yard_parts_per_hour, make_pay, carry_pay, at_cost_percent, thanks_per_ten_parts } if Self::fits);

impl WorksConfig {
    pub fn fits(&self) -> Result<(), String> {
        for (name, value, most) in [
            ("parts_per_site", self.parts_per_site, 10_000),
            ("hours_between_sites", self.hours_between_sites, 10_000),
            ("yard_parts_per_hour", self.yard_parts_per_hour, 1_000),
            ("make_pay", self.make_pay, 1_000),
            ("carry_pay", self.carry_pay, 1_000),
            ("at_cost_percent", self.at_cost_percent, 100),
            ("thanks_per_ten_parts", self.thanks_per_ten_parts, 100),
        ] {
            must(value <= most, || format!("great_works.{name} = {value} is more than {most}"))?;
        }
        Ok(())
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct BuildingSite {
    pub id: u64,
    pub city_idx: usize,
    /// Where the parts are made.
    pub workshop_idx: usize,
    pub needed: u32,
    pub made: u32,
    /// Parts that left the workshop, delivered ones among them.
    pub taken: u32,
    pub delivered: u32,
    pub budget: u64,
}

hashed!(BuildingSite { id, city_idx, workshop_idx, needed, made, taken, delivered, budget });

/// Parts on their way in a captain's hold.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PartsLoad {
    pub id: u64,
    pub site_id: u64,
    pub parts: u32,
    pub arrives_at_hour: u64,
    pub at_cost: bool,
}

impl PartsLoad {
    /// Whether the town still waits for it. Only such a load is paid, and only such a load can be in a saved world.
    fn on_time(&self, hour: u64) -> bool {
        on_time(self.arrives_at_hour, hour)
    }
}

hashed!(PartsLoad { id, site_id, parts, arrives_at_hour, at_cost });

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct GreatWorks {
    pub rules: WorksConfig,
    pub sites: Vec<BuildingSite>,
    pub loads: Vec<PartsLoad>,
    pub opened: u64,
    pub finished: u64,
    pub next_site_at_hour: u64,
}

hashed!(GreatWorks { rules, sites, loads, opened, finished, next_site_at_hour });

/// What a town gives for a load.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Reward {
    pub credits: u64,
    /// Standing with `town`.
    pub thanks: u32,
    pub town: PowerBlocId,
}

impl GreatWorks {
    pub(crate) fn new(rules: &WorksConfig) -> Self {
        Self { rules: rules.clone(), sites: Vec::new(), loads: Vec::new(), opened: 0, finished: 0, next_site_at_hour: 0 }
    }

    /// How the parts fit together, in a world of this many cities at this hour.
    pub(crate) fn fits(&self, cities: usize, hour: u64) -> Result<(), String> {
        must(self.sites.len() <= NO_WORK_AT_WARS as usize, || format!("{} building sites are too many", self.sites.len()))?;
        must(self.loads.len() <= MOST_LOADS, || format!("{} loads of parts are too many", self.loads.len()))?;
        must(self.finished <= self.opened && self.opened <= hour && self.opened - self.finished == self.sites.len() as u64, || {
            format!("{} building sites opened and {} finished by hour {hour}, but {} are open", self.opened, self.finished, self.sites.len())
        })?;
        must(self.next_site_at_hour <= hour.saturating_add(u64::from(self.rules.hours_between_sites)), || format!("no building site may open before hour {}", self.next_site_at_hour))?;
        for (i, s) in self.sites.iter().enumerate() {
            must(s.city_idx < cities && s.workshop_idx < cities, || format!("building site {} is in a city that is not there", s.id))?;
            must(s.city_idx != s.workshop_idx && self.sites[..i].iter().all(|o| o.city_idx != s.city_idx), || format!("building site {} is where something else is", s.id))?;
            let under_way = self.loads.iter().filter(|l| l.site_id == s.id).map(|l| u64::from(l.parts)).sum::<u64>();
            let counts = s.delivered <= s.taken && s.taken <= s.made && s.made <= s.needed && s.delivered < s.needed && s.needed == self.rules.parts_per_site;
            must(counts && under_way == u64::from(s.taken - s.delivered), || format!("the parts of building site {} do not add up", s.id))?;
            let owed = u64::from(s.needed - s.made) * u64::from(self.rules.make_pay) + u64::from(s.needed - s.delivered) * u64::from(self.rules.carry_pay);
            must(owed <= s.budget && s.budget <= self.budget(), || format!("building site {} cannot pay for its parts", s.id))?;
        }
        let stray = self.loads.iter().find(|l| l.parts == 0 || self.sites.iter().all(|s| s.id != l.site_id) || !l.on_time(hour) || l.arrives_at_hour > hour.saturating_add(LONGEST_VOYAGE_HOURS));
        must(stray.is_none(), || format!("load {} goes to no building site or is not on time", stray.map_or(0, |l| l.id)))
    }

    /// Everything a site can ever pay.
    fn budget(&self) -> u64 {
        u64::from(self.rules.parts_per_site) * (u64::from(self.rules.make_pay) + u64::from(self.rules.carry_pay))
    }
}

impl MacroWorldSim {
    fn works_wanted(&self) -> usize {
        NO_WORK_AT_WARS.saturating_sub(self.politics.active_border_skirmishes) as usize
    }

    /// The place of a site in the list if it works now. The list is in the order in which they opened.
    fn working_site(&self, site_id: u64) -> Option<usize> {
        self.works.sites.iter().take(self.works_wanted()).position(|s| s.id == site_id)
    }

    pub(crate) fn step_great_works(&mut self) {
        let hour = self.hour;
        let GreatWorks { sites, loads, .. } = &mut self.works;
        loads.retain(|l| {
            let on_time = l.on_time(hour);
            if !on_time && let Some(site) = sites.iter_mut().find(|s| s.id == l.site_id) {
                site.taken -= l.parts; // the parts are found and lie in the workshop again
            }
            on_time
        });
        let wanted = self.works_wanted();
        if wanted == 0 || self.works.rules.parts_per_site == 0 {
            return;
        }
        for site in self.works.sites.iter_mut().take(wanted) {
            site.made = (site.made + self.works.rules.yard_parts_per_hour).min(site.needed);
        }
        if self.works.sites.len() < wanted && hour >= self.works.next_site_at_hour {
            self.open_site();
        }
    }

    /// The next town in turn that has none yet. Outlaws do not build.
    pub(crate) fn open_site(&mut self) {
        let builds = |i: usize| self.cities[i].market.owner_bloc != PowerBlocId::MinorRaiders;
        let n = self.cities.len();
        let Some(city_idx) = (0..n)
            .map(|i| (self.works.opened as usize % n + i) % n)
            .find(|&i| builds(i) && self.works.sites.iter().all(|s| s.city_idx != i))
        else {
            return;
        };
        let Some(workshop_idx) = (0..n)
            .filter(|&i| i != city_idx && builds(i))
            .min_by(|&a, &b| self.blocks_between(city_idx, a).total_cmp(&self.blocks_between(city_idx, b)))
        else {
            return;
        };
        let id = self.alloc_id();
        let works = &mut self.works;
        let (needed, budget) = (works.rules.parts_per_site, works.budget());
        works.sites.push(BuildingSite { id, city_idx, workshop_idx, needed, made: 0, taken: 0, delivered: 0, budget });
        works.opened += 1;
        works.next_site_at_hour = self.hour.saturating_add(u64::from(works.rules.hours_between_sites));
    }

    /// There and back.
    pub(crate) fn voyage_hours(&self, a: usize, b: usize) -> u64 {
        (2.0 * self.blocks_between(a, b) / BLOCKS_PER_HOUR).ceil().clamp(1.0, LONGEST_VOYAGE_HOURS as f32) as u64
    }

    pub(crate) fn blocks_between(&self, a: usize, b: usize) -> f32 {
        Vec3::from_array(self.cities[a].position).distance(Vec3::from_array(self.cities[b].position))
    }

    /// A factory owner makes up to `most` parts for a site and is paid at once. Returns the parts and the Credits.
    pub fn make_parts(&mut self, site_id: u64, most: u32) -> (u32, u64) {
        let Some(i) = self.working_site(site_id) else {
            return (0, 0);
        };
        let pay = self.works.rules.make_pay;
        let site = &mut self.works.sites[i];
        let parts = most.min(site.needed - site.made);
        let credits = u64::from(parts) * u64::from(pay);
        site.made += parts;
        site.budget -= credits;
        (parts, credits)
    }

    /// A captain loads up to `most` parts, for full pay or at cost. They fill that much of the hold until
    /// [`Self::hand_over_parts`]. The voyage goes to the workshop and on to the site.
    pub fn take_parts(&mut self, site_id: u64, most: u32, at_cost: bool) -> Option<PartsLoad> {
        if self.works.loads.len() >= MOST_LOADS {
            return None;
        }
        let site = self.working_site(site_id)?;
        let BuildingSite { city_idx, workshop_idx, made, taken, .. } = self.works.sites[site];
        let parts = most.min(made - taken);
        if parts == 0 {
            return None;
        }
        let hours = self.voyage_hours(city_idx, workshop_idx);
        let load = PartsLoad { id: self.alloc_id(), site_id, parts, arrives_at_hour: self.hour.saturating_add(hours), at_cost };
        self.works.sites[site].taken += parts;
        self.works.loads.push(load.clone());
        Some(load)
    }

    /// Hands a load over once the voyage is done and before the town gives it up. The last one finishes the building; what is left of the budget stays
    /// with the town.
    pub fn hand_over_parts(&mut self, load_id: u64) -> Option<Reward> {
        let works = &mut self.works;
        let at = works.loads.iter().position(|l| l.id == load_id && l.arrives_at_hour <= self.hour && l.on_time(self.hour))?;
        let load = works.loads.remove(at);
        let i = works.sites.iter().position(|s| s.id == load.site_id)?;
        let site = &mut works.sites[i];
        let full = u64::from(load.parts) * u64::from(works.rules.carry_pay);
        let (credits, thanks) = if load.at_cost {
            (full * u64::from(works.rules.at_cost_percent) / 100, load.parts * works.rules.thanks_per_ten_parts / 10)
        } else {
            (full, 0)
        };
        site.budget -= credits;
        site.delivered += load.parts;
        let town = self.cities[site.city_idx].market.owner_bloc;
        if site.delivered == site.needed {
            works.sites.remove(i);
            works.finished += 1;
        }
        Some(Reward { credits, thanks, town })
    }
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;
    use crate::balance::BalanceConfig;
    use crate::state_hash::Sound;
    use crate::world_graph::tests::{world_at_peace, world_with_wars};

    /// A site with parts of every state and a load on its way, whatever the wars.
    pub(crate) fn start_building(world: &mut MacroWorldSim) {
        world.step_macro_hour(); // none opens before the first hour is over
        world.open_site();
        let ids = [world.alloc_id(), world.alloc_id()];
        let arrives_at_hour = world.hour + 2;
        let site = world.works.sites.last_mut().unwrap();
        (site.made, site.taken, site.delivered) = (30, 20, 5);
        let site_id = site.id;
        world.works.loads.extend(ids.into_iter().zip([7, 8]).map(|(id, parts)| PartsLoad { id, site_id, parts, arrives_at_hour, at_cost: false }));
    }

    fn world(cfg: &BalanceConfig) -> MacroWorldSim {
        MacroWorldSim::canonical(cfg, 42)
    }

    fn wait(world: &mut MacroWorldSim, hours: u64) {
        for _ in 0..hours {
            world.step_macro_hour();
            assert_eq!(world.sound(), Ok(()), "hour {}", world.hour);
        }
    }

    fn voyage(world: &mut MacroWorldSim, site: u64, most: u32, at_cost: bool) -> Reward {
        let load = world.take_parts(site, most, at_cost).unwrap();
        assert!(load.arrives_at_hour > world.hour);
        assert_eq!(world.hand_over_parts(load.id), None, "the voyage takes time");
        let hours = load.arrives_at_hour - world.hour;
        wait(world, hours);
        world.hand_over_parts(load.id).unwrap()
    }

    #[test]
    fn fewer_wars_open_more_sites() {
        for wars in 0..=4 {
            let mut w = world(&world_with_wars(wars));
            wait(&mut w, 100);
            assert_eq!(w.works.sites.len(), 3_usize.saturating_sub(wars), "{wars} wars");
        }
    }

    #[test]
    fn a_building_ends_and_never_pays_more_than_its_budget() {
        let mut w = world(&world_at_peace());
        wait(&mut w, 1);
        let site = w.works.sites[0].clone();
        let mut paid = 0;
        let mut voyages = 0;
        while w.works.finished == 0 {
            paid += w.make_parts(site.id, 50).1;
            paid += voyage(&mut w, site.id, 60, false).credits;
            voyages += 1;
            assert!(voyages < 50);
        }
        assert!(voyages > 5 && paid > site.budget / 2 && paid <= site.budget, "{voyages} voyages, {paid} of {}", site.budget);
        assert!(w.works.sites.iter().all(|s| s.id != site.id));
        assert_eq!((w.make_parts(site.id, 50), w.take_parts(site.id, 50, false).is_none()), ((0, 0), true));
        assert_eq!(w.sound(), Ok(()));
    }

    #[test]
    fn many_buildings_bring_no_more_than_one_budget_a_day() {
        let mut w = world(&world_at_peace());
        let (days, mut paid) = (50, 0);
        for _ in 0..days * 24 {
            wait(&mut w, 1);
            for id in w.works.loads.iter().map(|l| l.id).collect::<Vec<_>>() {
                paid += w.hand_over_parts(id).map_or(0, |r| r.credits);
            }
            for id in w.works.sites.iter().map(|s| s.id).collect::<Vec<_>>() {
                paid += w.make_parts(id, u32::MAX).1;
                w.take_parts(id, u32::MAX, false);
            }
        }
        assert!(w.works.finished > 40, "only {} buildings", w.works.finished);
        assert!(w.works.opened <= days + 1 && paid <= w.works.opened * w.works.budget(), "{paid}");
    }

    #[test]
    fn work_at_cost_brings_thanks_and_less_money() {
        let mut w = world(&world_at_peace());
        wait(&mut w, 1);
        let site = w.works.sites[0].clone();
        w.make_parts(site.id, 80);
        let [full, at_cost] = [false, true].map(|at_cost| voyage(&mut w, site.id, 40, at_cost));
        assert_eq!((full.credits, full.thanks), (40 * u64::from(w.works.rules.carry_pay), 0));
        assert_eq!((at_cost.credits, at_cost.thanks), (full.credits / 4, 40));
        assert_eq!(at_cost.town, w.cities[site.city_idx].market.owner_bloc);
    }

    #[test]
    fn no_goods_leave_a_market_for_a_building() {
        let mut w = world(&world_at_peace());
        wait(&mut w, 1);
        let stocks = |w: &MacroWorldSim| w.cities.iter().map(|c| c.market.stock).collect::<Vec<_>>();
        let before = stocks(&w);
        let id = w.works.sites[0].id;
        w.make_parts(id, 80);
        w.take_parts(id, 40, false).unwrap();
        w.hour = w.works.loads[0].arrives_at_hour;
        let load = w.works.loads[0].id;
        w.hand_over_parts(load).unwrap();
        assert_eq!(before, stocks(&w));
    }

    #[test]
    fn a_new_war_stops_new_work_but_not_a_ship_on_her_way() {
        let mut w = world(&world_at_peace());
        wait(&mut w, 1);
        let id = w.works.sites[0].id;
        w.make_parts(id, 80);
        let load = w.take_parts(id, 40, false).unwrap();
        w.politics = world(&world_with_wars(3)).politics;
        assert!(w.take_parts(id, 40, false).is_none());
        assert_eq!(w.make_parts(id, 40), (0, 0));
        let hours = load.arrives_at_hour - w.hour;
        wait(&mut w, hours);
        assert!(w.hand_over_parts(load.id).is_some());
    }

    #[test]
    fn a_new_war_lets_the_oldest_sites_go_on_and_the_others_rest() {
        let mut w = world(&world_at_peace());
        wait(&mut w, 60);
        let ids: Vec<u64> = w.works.sites.iter().map(|s| s.id).collect();
        assert_eq!(ids.len(), 3);
        for wars in [0, 1, 2, 3, 2, 1, 0] {
            w.politics = world(&world_with_wars(wars)).politics;
            let made = |w: &MacroWorldSim| w.works.sites.iter().map(|s| s.made).collect::<Vec<_>>();
            let before = made(&w);
            wait(&mut w, 1);
            let by_the_yard = made(&w);
            for (i, &id) in ids.iter().enumerate() {
                let works = i < 3 - wars;
                assert_eq!(by_the_yard[i] > before[i], works, "{wars} wars, site {i}");
                assert_eq!(w.make_parts(id, 5).0 == 5, works, "{wars} wars, site {i}");
                let load = w.take_parts(id, 1, false);
                assert_eq!(load.is_some(), works, "{wars} wars, site {i}");
            }
        }
        let still_there: Vec<u64> = w.works.sites.iter().map(|s| s.id).collect();
        assert_eq!(ids, still_there);
    }

    #[test]
    fn a_late_load_is_neither_paid_nor_saved() {
        let mut w = world(&world_at_peace());
        wait(&mut w, 1);
        let id = w.works.sites[0].id;
        w.make_parts(id, 80);
        let load = w.take_parts(id, 40, false).unwrap();
        w.hour = load.arrives_at_hour + LATE_AFTER_HOURS;
        assert_eq!(w.sound(), Ok(()));
        assert!(w.clone().hand_over_parts(load.id).is_some(), "the last hour still counts");
        w.hour += 1;
        assert_eq!(w.hand_over_parts(load.id), None);
        assert!(w.sound().unwrap_err().contains("not on time"));
    }

    #[test]
    fn a_load_that_never_comes_goes_back_to_the_workshop() {
        let mut w = world(&world_at_peace());
        wait(&mut w, 1);
        let id = w.works.sites[0].id;
        w.make_parts(id, 80);
        let load = w.take_parts(id, 40, false).unwrap();
        let hours = load.arrives_at_hour - w.hour + LATE_AFTER_HOURS;
        wait(&mut w, hours);
        assert_eq!(w.works.sites[0].taken, 40);
        wait(&mut w, 1);
        assert_eq!((w.works.sites[0].taken, w.hand_over_parts(load.id)), (0, None));
    }
}
