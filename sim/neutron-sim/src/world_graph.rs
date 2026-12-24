//! Macro <-> Micro 3-altitude geopolitical world graph, off-screen convoys,
//! bubble hydration events, dynamic contract generation, atomic snapshot persistence,
//! and the 100-hour economy & empire war soak harness (`just sim-econ-soak`).

use glam::Vec3;
use serde::{Deserialize, Serialize};

use crate::balance::BalanceConfig;
use crate::economy::{evaluate_salvage_credits, Commodity, StationMarket};
use crate::great_works::{GreatWorks, PartsLoad};
use crate::politics::{EmpireId, PoliticsSim, PowerBlocId, SplitMix64};
use crate::relief::{Relief, ReliefLoad, LEAST_GOODS};
use crate::state_hash::{hashed, hashed_as_number, must, StateHash, PLACE, SHARE};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[repr(u8)]
pub enum SettlementTier {
    Tier1Outpost = 1,
    Tier2Domain = 2,
    Tier3Capital = 3,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CityNode {
    pub id: u64,
    pub name: String,
    pub tier: SettlementTier,
    pub position: [f32; 3],
    pub market: StationMarket,
    pub produce_per_hour: [u32; Commodity::COUNT],
    pub consume_per_hour: [u32; Commodity::COUNT],
    pub strain: f32,
    /// Where the Strain comes to rest when nobody helps.
    pub resting_strain: f32,
}

hashed!(CityNode { id, name, tier, position in PLACE, market, produce_per_hour, consume_per_hour, strain in SHARE, resting_strain in SHARE });

#[derive(Debug, Clone, Copy, Serialize, Deserialize)]
pub struct TradeCorridor {
    pub from_city: usize,
    pub to_city: usize,
    pub commodity: Commodity,
    pub distance_blocks: f32,
    pub corsair_risk: f32,
}

hashed!(TradeCorridor { from_city, to_city, commodity, distance_blocks in 1.0..=1e9, corsair_risk in SHARE });

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MacroConvoy {
    pub id: u64,
    pub owner_bloc: PowerBlocId,
    pub corridor_idx: usize,
    pub progress: f32,
    pub commodity: Commodity,
    pub cargo_qty: u32,
    pub hull_fraction: f32,
    pub hydrated: bool,
}

hashed!(MacroConvoy { id, owner_bloc, corridor_idx, progress in SHARE, commodity, cargo_qty, hull_fraction in SHARE, hydrated });

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum BubbleEventKind {
    HydrateFleetActor,
    DehydrateFleetActor,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize)]
pub struct BubbleEvent {
    pub convoy_id: u64,
    pub owner_bloc: PowerBlocId,
    pub kind: BubbleEventKind,
    pub world_pos: [f32; 3],
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum ContractKind {
    ShortageDelivery,
    ConvoyEscort,
    EmpBounty,
    VaultSalvage,
}

hashed_as_number!(SettlementTier, ContractKind);

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DynamicContract {
    pub id: u64,
    pub issuer_bloc: PowerBlocId,
    pub city_idx: usize,
    pub kind: ContractKind,
    pub commodity: Commodity,
    pub qty: u32,
    pub reward_credits: u64,
    pub remaining_hours: u32,
}

hashed!(DynamicContract { id, issuer_bloc, city_idx, kind, commodity, qty, reward_credits, remaining_hours });

/// Complete server-authoritative living world state (serializable into Minecraft `SavedData`).
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MacroWorldSim {
    pub hour: u64,
    pub rng: SplitMix64,
    pub politics: PoliticsSim,
    pub cities: Vec<CityNode>,
    pub corridors: Vec<TradeCorridor>,
    pub convoys: Vec<MacroConvoy>,
    pub contracts: Vec<DynamicContract>,
    pub works: GreatWorks,
    pub relief: Relief,
    pub next_id: u64,
    pub total_convoy_deliveries: u64,
    pub total_corsair_raids: u64,
    pub total_city_turnover: u64,
    pub war_attrition_rate: f64,
}

hashed!(MacroWorldSim {
    hour, rng, politics, cities, corridors, convoys, contracts, works, relief, next_id, total_convoy_deliveries, total_corsair_raids,
    total_city_turnover, war_attrition_rate in SHARE,
} if Self::fits);

impl MacroWorldSim {
    /// Build the standard world: fourteen markets on the surface, in the mountains, in mid-sky and in the high sky.
    /// Town names come from `config/balance/factions.toml`.
    pub fn canonical(cfg: &BalanceConfig, seed: u64) -> Self {
        let prices = cfg.economy.commodities.as_array();
        let strain = &cfg.factions.harmonic_strain;
        let mut cities = Vec::new();
        let mut add_city = |id: u64,
                            tier: SettlementTier,
                            bloc: PowerBlocId,
                            pos: [f32; 3],
                            target: u32,
                            prod: &[(Commodity, u32)],
                            cons: &[(Commodity, u32)]| {
            let mut produce_per_hour = [0u32; Commodity::COUNT];
            let mut consume_per_hour = [0u32; Commodity::COUNT];
            for &(c, v) in prod {
                produce_per_hour[c as usize] = v;
            }
            for &(c, v) in cons {
                consume_per_hour[c as usize] = v;
            }
            let mut market = StationMarket::with_prices(id, bloc, target, prices);
            // Seed realistic initial surplus/deficit gradients so trade corridors are alive on Hour 0.
            for c in Commodity::ALL {
                let i = c as usize;
                if produce_per_hour[i] > consume_per_hour[i] {
                    market.stock[i] = (target as f32 * 1.45) as u32;
                } else if consume_per_hour[i] > produce_per_hour[i] {
                    market.stock[i] = (target as f32 * 0.55) as u32;
                }
            }
            cities.push(CityNode {
                id,
                name: cfg.factions.market_name(bloc).to_string(),
                tier,
                position: pos,
                market,
                produce_per_hour,
                consume_per_hour,
                strain: strain.initial,
                resting_strain: if produce_per_hour[Commodity::TungstenOre as usize] > 0 {
                    strain.rest.mines
                } else if bloc.empire() == EmpireId::Ilora {
                    strain.rest.fae
                } else {
                    strain.rest.towns
                },
            });
        };

        // 0: trade and honey capital, surface
        add_city(
            1,
            SettlementTier::Tier3Capital,
            PowerBlocId::SolaricTrader,
            [0.0, 72.0, 0.0],
            260,
            &[(Commodity::HoneyFluid, 36), (Commodity::ArtilleryShells, 14)],
            &[
                (Commodity::TungstenOre, 18),
                (Commodity::ResonantCrystal, 12),
                (Commodity::TimberWeave, 10),
            ],
        );
        // 1: shell and missile works, surface
        add_city(
            2,
            SettlementTier::Tier3Capital,
            PowerBlocId::SolaricWorks,
            [1800.0, 76.0, 400.0],
            240,
            &[
                (Commodity::PhysicalMissiles, 26),
                (Commodity::ArtilleryShells, 28),
            ],
            &[
                (Commodity::TungstenOre, 28),
                (Commodity::HoneyFluid, 18),
                (Commodity::CryoCoolant, 10),
            ],
        );
        // 2: war fleet and naval school, surface
        add_city(
            3,
            SettlementTier::Tier3Capital,
            PowerBlocId::SolaricHawk,
            [-1600.0, 82.0, 600.0],
            240,
            &[(Commodity::ArtilleryShells, 16), (Commodity::HoneyFluid, 12)],
            &[
                (Commodity::PhysicalMissiles, 20),
                (Commodity::ResonantCrystal, 10),
                (Commodity::SalvageScrap, 12),
            ],
        );
        // 3: crystal research, surface
        add_city(
            4,
            SettlementTier::Tier3Capital,
            PowerBlocId::SolaricScholars,
            [700.0, 88.0, -1700.0],
            180,
            &[(Commodity::ArcaneCharges, 14)],
            &[
                (Commodity::ResonantCrystal, 16),
                (Commodity::CryoCoolant, 12),
                (Commodity::WildBlossomHoney, 8),
            ],
        );
        // 4: honey and rail port, foothill cliff
        add_city(
            5,
            SettlementTier::Tier3Capital,
            PowerBlocId::KoldrunTrader,
            [1200.0, 118.0, 2100.0],
            220,
            &[(Commodity::TungstenOre, 30), (Commodity::ArtilleryShells, 18)],
            &[
                (Commodity::HoneyFluid, 30),
                (Commodity::WildBlossomHoney, 10),
                (Commodity::TimberWeave, 8),
            ],
        );
        // 5: gun foundries, inside the mountain
        add_city(
            6,
            SettlementTier::Tier3Capital,
            PowerBlocId::KoldrunWorks,
            [2400.0, 32.0, 2600.0],
            220,
            &[(Commodity::TungstenOre, 36), (Commodity::ArtilleryShells, 26)],
            &[
                (Commodity::HoneyFluid, 24),
                (Commodity::CryoCoolant, 12),
                (Commodity::ResonantCrystal, 8),
            ],
        );
        // 6: mega-drill, deep underground
        add_city(
            7,
            SettlementTier::Tier3Capital,
            PowerBlocId::KoldrunHawk,
            [2900.0, -40.0, 2900.0],
            200,
            &[(Commodity::TungstenOre, 42), (Commodity::SalvageScrap, 16)],
            &[
                (Commodity::HoneyFluid, 18),
                (Commodity::CryoCoolant, 16),
                (Commodity::PhysicalMissiles, 10),
            ],
        );
        // 7: lowest open floating port
        add_city(
            8,
            SettlementTier::Tier3Capital,
            PowerBlocId::IloraTrader,
            [-400.0, 192.0, -1200.0],
            220,
            &[
                (Commodity::ResonantCrystal, 30),
                (Commodity::CryoCoolant, 28),
                (Commodity::ArcaneCharges, 18),
            ],
            &[
                (Commodity::TungstenOre, 20),
                (Commodity::HoneyFluid, 14),
                (Commodity::TimberWeave, 10),
            ],
        );
        // 8: lens and shield workshops, high sky
        add_city(
            9,
            SettlementTier::Tier3Capital,
            PowerBlocId::IloraScholars,
            [-1400.0, 245.0, -2100.0],
            200,
            &[
                (Commodity::ResonantCrystal, 26),
                (Commodity::ArcaneCharges, 24),
                (Commodity::CryoCoolant, 20),
            ],
            &[
                (Commodity::SalvageScrap, 18),
                (Commodity::TungstenOre, 12),
                (Commodity::WildBlossomHoney, 8),
            ],
        );
        // 9: giant forest, surface
        add_city(
            10,
            SettlementTier::Tier2Domain,
            PowerBlocId::MinorForest,
            [-1100.0, 86.0, -400.0],
            140,
            &[
                (Commodity::TimberWeave, 26),
                (Commodity::WildBlossomHoney, 22),
            ],
            &[
                (Commodity::TungstenOre, 8),
                (Commodity::ResonantCrystal, 6),
            ],
        );
        // 10: first town of a new captain, surface
        add_city(
            11,
            SettlementTier::Tier2Domain,
            PowerBlocId::MinorTowns,
            [-550.0, 68.0, 350.0],
            120,
            &[(Commodity::HoneyFluid, 18), (Commodity::TimberWeave, 12)],
            &[
                (Commodity::ArtilleryShells, 10),
                (Commodity::TungstenOre, 10),
            ],
        );
        // 11: outlaw haven, mid-sky
        add_city(
            12,
            SettlementTier::Tier2Domain,
            PowerBlocId::MinorRaiders,
            [600.0, 152.0, 950.0],
            110,
            &[(Commodity::SalvageScrap, 24)],
            &[
                (Commodity::PhysicalMissiles, 14),
                (Commodity::ArcaneCharges, 10),
                (Commodity::HoneyFluid, 10),
            ],
        );
        // 12: home of the fae guard above the clouds; the court's fleet buys here too
        add_city(
            13,
            SettlementTier::Tier3Capital,
            PowerBlocId::IloraHawk,
            [-2200.0, 260.0, -1500.0],
            180,
            &[
                (Commodity::ResonantCrystal, 14),
                (Commodity::CryoCoolant, 12),
            ],
            &[
                (Commodity::ArcaneCharges, 22),
                (Commodity::TungstenOre, 10),
                (Commodity::WildBlossomHoney, 6),
            ],
        );
        // 13: small hill camp that patches skiffs and sells starter guns, foothills; the smallest market of all
        add_city(
            14,
            SettlementTier::Tier2Domain,
            PowerBlocId::MinorHills,
            [1700.0, 96.0, 1500.0],
            70,
            &[
                (Commodity::ArtilleryShells, 9),
                (Commodity::SalvageScrap, 3),
            ],
            &[(Commodity::TimberWeave, 14), (Commodity::HoneyFluid, 6)],
        );

        let corr = |a: usize, b: usize, c: Commodity, risk: f32| {
            let pa = Vec3::from_array(cities[a].position);
            let pb = Vec3::from_array(cities[b].position);
            TradeCorridor {
                from_city: a,
                to_city: b,
                commodity: c,
                distance_blocks: pa.distance(pb).max(100.0),
                corsair_risk: risk,
            }
        };

        let corridors = vec![
            // The Amber-Iron Spine (Honey <-> Tungsten/Shells)
            corr(0, 4, Commodity::HoneyFluid, 0.08),
            corr(4, 1, Commodity::TungstenOre, 0.09),
            corr(5, 0, Commodity::TungstenOre, 0.11),
            corr(6, 5, Commodity::TungstenOre, 0.04),
            // The Cloud Stair (Metals/Supplies <-> Crystals/Cryo)
            corr(7, 0, Commodity::ResonantCrystal, 0.14),
            corr(7, 1, Commodity::CryoCoolant, 0.12),
            corr(7, 3, Commodity::ResonantCrystal, 0.10),
            corr(8, 7, Commodity::ArcaneCharges, 0.05),
            corr(4, 7, Commodity::TungstenOre, 0.16),
            // The fae guard: metal that the open port imported, and charges for its missiles
            corr(7, 12, Commodity::TungstenOre, 0.05),
            corr(8, 12, Commodity::ArcaneCharges, 0.04),
            // The Canopy Run (forest <-> free towns & trade capital)
            corr(9, 10, Commodity::TimberWeave, 0.06),
            corr(9, 4, Commodity::WildBlossomHoney, 0.09),
            corr(10, 0, Commodity::HoneyFluid, 0.05),
            // River timber and bread for starter guns (free towns <-> hill camps)
            corr(10, 13, Commodity::TimberWeave, 0.06),
            corr(13, 10, Commodity::ArtilleryShells, 0.06),
            // Military Supply & Salvage Lines
            corr(1, 2, Commodity::PhysicalMissiles, 0.07),
            corr(11, 8, Commodity::SalvageScrap, 0.18),
        ];

        let mut sim = Self {
            hour: 0,
            rng: SplitMix64::new(seed),
            politics: PoliticsSim::from_config(&cfg.factions),
            cities,
            corridors,
            convoys: Vec::with_capacity(32),
            contracts: Vec::with_capacity(24),
            works: GreatWorks::new(&cfg.economy.great_works),
            relief: Relief::new(cfg),
            next_id: 1000,
            total_convoy_deliveries: 0,
            total_corsair_raids: 0,
            total_city_turnover: 0,
            war_attrition_rate: cfg.economy.sinks.war_attrition_rate_per_hour,
        };
        sim.spawn_initial_convoys();
        sim.refresh_contracts();
        sim
    }

    pub(crate) fn average_strain(&self) -> f32 {
        self.cities.iter().map(|c| c.strain).sum::<f32>() / self.cities.len().max(1) as f32
    }

    /// The town with the mega-drills. A sound world has exactly one.
    pub(crate) fn drill_towns(&self) -> impl Iterator<Item = usize> {
        (0..self.cities.len()).filter(|&i| self.cities[i].market.owner_bloc == PowerBlocId::KoldrunHawk)
    }

    pub(crate) fn alloc_id(&mut self) -> u64 {
        let id = self.next_id;
        self.next_id = self.next_id.wrapping_add(1);
        id
    }

    fn spawn_initial_convoys(&mut self) {
        for idx in 0..self.corridors.len() {
            let c = self.corridors[idx];
            let owner = self.cities[c.from_city].market.owner_bloc;
            let id = self.alloc_id();
            self.convoys.push(MacroConvoy {
                id,
                owner_bloc: owner,
                corridor_idx: idx,
                progress: (idx as f32 * 0.13) % 0.9,
                commodity: c.commodity,
                cargo_qty: 24,
                hull_fraction: 1.0,
                hydrated: false,
            });
        }
    }

    pub fn convoy_world_pos(&self, convoy: &MacroConvoy) -> Vec3 {
        let corr = self.corridors[convoy.corridor_idx];
        let a = Vec3::from_array(self.cities[corr.from_city].position);
        let b = Vec3::from_array(self.cities[corr.to_city].position);
        a.lerp(b, convoy.progress.clamp(0.0, 1.0))
    }

    /// Zero-allocation variant writing `HydrateFleetActor` / `DehydrateFleetActor` events
    /// into a caller-owned reusable scratch `Vec<BubbleEvent>`.
    pub fn update_player_bubbles_into(
        &mut self,
        player_positions: &[Vec3],
        hydrate_radius: f32,
        dehydrate_radius: f32,
        out: &mut Vec<BubbleEvent>,
    ) {
        out.clear();
        let h_sq = hydrate_radius.max(32.0).powi(2);
        let d_sq = dehydrate_radius.max(hydrate_radius + 32.0).powi(2);
        for idx in 0..self.convoys.len() {
            let pos = self.convoy_world_pos(&self.convoys[idx]);
            let min_dist_sq = player_positions
                .iter()
                .map(|&p| p.distance_squared(pos))
                .fold(f32::INFINITY, f32::min);
            let convoy = &mut self.convoys[idx];
            if !convoy.hydrated && min_dist_sq <= h_sq {
                convoy.hydrated = true;
                out.push(BubbleEvent {
                    convoy_id: convoy.id,
                    owner_bloc: convoy.owner_bloc,
                    kind: BubbleEventKind::HydrateFleetActor,
                    world_pos: pos.to_array(),
                });
            } else if convoy.hydrated && min_dist_sq >= d_sq {
                convoy.hydrated = false;
                out.push(BubbleEvent {
                    convoy_id: convoy.id,
                    owner_bloc: convoy.owner_bloc,
                    kind: BubbleEventKind::DehydrateFleetActor,
                    world_pos: pos.to_array(),
                });
            }
        }
    }

    /// Evaluate Macro <-> Micro bubble hydration against active player positions.
    /// Emits `HydrateFleetActor` / `DehydrateFleetActor` events for Java's thin Sable shell.
    pub fn update_player_bubbles(
        &mut self,
        player_positions: &[Vec3],
        hydrate_radius: f32,
        dehydrate_radius: f32,
    ) -> Vec<BubbleEvent> {
        let mut events = Vec::new();
        self.update_player_bubbles_into(player_positions, hydrate_radius, dehydrate_radius, &mut events);
        events
    }

    /// Advance the entire 3-altitude geopolitical world by one macro hour.
    pub fn step_macro_hour(&mut self) {
        self.hour += 1;

        // 1. Politics and the Strain of every town (mega-drills against the fae hawks).
        let drill_activity = 0.85 + 0.35 * self.rng.next_f32();
        let elven_calm = 0.75 + 0.35 * self.rng.next_f32();
        for city in &mut self.cities {
            city.strain = self.politics.town_strain(city.strain, city.resting_strain, 1.0, drill_activity, elven_calm);
        }
        let average = self.average_strain();
        let digging = self.drill_towns().next().map_or(average, |i| self.cities[i].strain);
        self.politics.step_hours(1.0, average, digging);

        // 2. Living-city production & war-sink consumption.
        let war_mult = 1.0
            + self.war_attrition_rate * (self.politics.active_border_skirmishes.min(8) as f64)
            + if self.politics.harmonic_bore_crisis_active {
                0.22
            } else {
                0.0
            };

        for city in &mut self.cities {
            let turnover = city.market.step_production_and_consumption(
                &city.produce_per_hour,
                &city.consume_per_hour,
                war_mult,
            );
            self.total_city_turnover += turnover as u64;
        }

        // 3. Advance off-screen convoys along 3D vertical trade corridors.
        let crisis_raid_boost = if self.politics.harmonic_bore_crisis_active {
            0.05
        } else {
            0.0
        };
        let pirate_city_idx = self
            .cities
            .iter()
            .position(|c| c.market.owner_bloc == PowerBlocId::MinorRaiders);

        for i in 0..self.convoys.len() {
            let corr = self.corridors[self.convoys[i].corridor_idx];
            // Average freighter cruise ~1,400 blocks/hour across vertical corridors.
            let step = (1400.0 / corr.distance_blocks.max(100.0)).clamp(0.18, 0.85);
            self.convoys[i].progress += step;

            // Mid-sky Corsair raid roll.
            if self.convoys[i].cargo_qty > 0
                && self.rng.next_f32() < (corr.corsair_risk * 0.45 + crisis_raid_boost)
            {
                self.total_corsair_raids += 1;
                let lost = (self.convoys[i].cargo_qty / 3).max(1);
                self.convoys[i].cargo_qty = self.convoys[i].cargo_qty.saturating_sub(lost);
                self.convoys[i].hull_fraction = (self.convoys[i].hull_fraction - 0.25).max(0.25);
                if let Some(pidx) = pirate_city_idx {
                    let scrap = &mut self.cities[pidx].market.stock[Commodity::SalvageScrap as usize];
                    *scrap = scrap.saturating_add(lost / 2);
                }
            }

            if self.convoys[i].progress >= 1.0 {
                let delivered = self.convoys[i].cargo_qty;
                let comm = self.convoys[i].commodity;
                let dest = corr.to_city;
                let src = corr.from_city;
                if delivered > 0 {
                    let cap = self.cities[dest].market.target_stock[comm as usize].saturating_mul(3);
                    let cur = self.cities[dest].market.stock[comm as usize];
                    self.cities[dest].market.stock[comm as usize] =
                        cur.saturating_add(delivered).min(cap);
                    self.total_convoy_deliveries += 1;
                }
                // Reload next voyage strictly from real origin stock (zero phantom minting).
                let avail = self.cities[src].market.stock[comm as usize];
                let load = avail.min(28);
                self.cities[src].market.stock[comm as usize] -= load;
                self.convoys[i].progress = 0.0;
                self.convoys[i].cargo_qty = load;
                self.convoys[i].hull_fraction = 1.0;
            }
        }

        // 4. Refresh dynamic contracts from live shortages & border wars.
        self.refresh_contracts();

        // 5. Towns that need no guns build.
        self.step_great_works();
        self.step_relief();
    }

    fn refresh_contracts(&mut self) {
        self.contracts.retain_mut(|c| {
            c.remaining_hours = c.remaining_hours.saturating_sub(1);
            c.remaining_hours > 0
        });
        if self.contracts.len() < 14 {
            // Rotate starting city by hour so no single city monopolizes the contract board,
            // and deduplicate `(city_idx, commodity)` shortage contracts.
            let n = self.cities.len().max(1);
            let start = (self.hour as usize) % n;
            for offset in 0..n {
                if self.contracts.len() >= 14 {
                    break;
                }
                let ci = (start + offset) % n;
                for c in Commodity::ALL {
                    let idx = c as usize;
                    let target = self.cities[ci].market.target_stock[idx] as u64;
                    let stock = self.cities[ci].market.stock[idx] as u64;
                    let already_listed = self.contracts.iter().any(|ct| {
                        ct.kind == ContractKind::ShortageDelivery
                            && ct.city_idx == ci
                            && ct.commodity == c
                    });
                    if !already_listed
                        && self.cities[ci].consume_per_hour[idx] > 0
                        && stock * 10 < target * 6
                    {
                        let id = self.alloc_id();
                        let qty = 16;
                        let unit = self.cities[ci].market.buy_unit_price(c, 0);
                        self.contracts.push(DynamicContract {
                            id,
                            issuer_bloc: self.cities[ci].market.owner_bloc,
                            city_idx: ci,
                            kind: ContractKind::ShortageDelivery,
                            commodity: c,
                            qty,
                            reward_credits: (unit * qty as u64 * 13) / 10,
                            remaining_hours: 6,
                        });
                        break;
                    }
                }
            }
        }
        // Issue EMP Bounty contracts only when Corsair raids are actually occurring (capped at 2 active).
        let active_bounties = self
            .contracts
            .iter()
            .filter(|c| c.kind == ContractKind::EmpBounty)
            .count();
        if self.total_corsair_raids > 0 && active_bounties < 2 && self.contracts.len() < 16 {
            let adm_city = self
                .cities
                .iter()
                .position(|c| c.market.owner_bloc == PowerBlocId::SolaricHawk)
                .unwrap_or(0);
            let id = self.alloc_id();
            self.contracts.push(DynamicContract {
                id,
                issuer_bloc: PowerBlocId::SolaricHawk,
                city_idx: adm_city,
                kind: ContractKind::EmpBounty,
                commodity: Commodity::SalvageScrap,
                qty: 1,
                reward_credits: 4200,
                remaining_hours: 8,
            });
        }
    }

    /// How the parts fit together. The range of each number is checked with the fields.
    fn fits(&self) -> Result<(), String> {
        let few = |what: &str, count: usize, most: usize| must(count <= most, || format!("{count} {what} are more than the {most} allowed"));
        must(!self.cities.is_empty(), || "there are no cities".into())?;
        few("cities", self.cities.len(), 256)?;
        let drill_towns = self.drill_towns().count();
        must(drill_towns == 1, || format!("{drill_towns} towns have the mega-drills instead of one"))?;
        few("corridors", self.corridors.len(), 2048)?;
        few("convoys", self.convoys.len(), 2048)?;
        few("contracts", self.contracts.len(), 512)?;
        for (i, c) in self.corridors.iter().enumerate() {
            must(c.from_city < self.cities.len() && c.to_city < self.cities.len(), || format!("corridor {i} leads to a city that is not there"))?;
        }
        let route = self.convoys.iter().position(|c| c.corridor_idx >= self.corridors.len());
        must(route.is_none(), || format!("convoy {} is on a corridor that is not there", route.unwrap_or_default()))?;
        let place = self.contracts.iter().position(|c| c.city_idx >= self.cities.len());
        must(place.is_none(), || format!("contract {} is for a city that is not there", place.unwrap_or_default()))?;
        self.works.fits(self.cities.len(), self.hour)?;
        self.relief.fits(self.cities.len(), self.hour)?;
        let others = self.works.sites.iter().map(|s| s.id).chain(self.works.loads.iter().map(|l| l.id)).chain(self.relief.loads.iter().map(|l| l.id));
        let mut ids: Vec<u64> = self.convoys.iter().map(|c| c.id).chain(self.contracts.iter().map(|c| c.id)).chain(others).collect();
        ids.sort_unstable();
        must(ids.windows(2).all(|w| w[0] < w[1]) && ids.last().is_none_or(|last| *last < self.next_id), || {
            format!("two convoys, contracts, building sites or loads share an id, or one has an id from {} on, which are still to be given", self.next_id)
        })?;
        let p = &self.politics;
        must(p.crisis_threshold <= p.max_strain, || format!("the crisis begins at a strain of {}, but {} is the most", p.crisis_threshold, p.max_strain))
    }

    pub fn state_hash(&self) -> u64 {
        StateHash::of(self)
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum BotArchetype {
    Trader,
    CreateFactory,
    EmpBounty,
    CorsairPirate,
    FleetAdmiral,
}

impl BotArchetype {
    pub const ALL: [BotArchetype; 5] = [
        Self::Trader,
        Self::CreateFactory,
        Self::EmpBounty,
        Self::CorsairPirate,
        Self::FleetAdmiral,
    ];

    /// Captains who live from fighting. Traders and factory owners do not pay for wars.
    pub const fn fights(self) -> bool {
        !matches!(self, Self::Trader | Self::CreateFactory)
    }

    pub const fn name(self) -> &'static str {
        match self {
            Self::Trader => "TraderBot (Vertical Hauler)",
            Self::CreateFactory => "CreateFactoryBot (Manufactorum)",
            Self::EmpBounty => "EmpBountyBot (Intact Capture)",
            Self::CorsairPirate => "CorsairPirateBot (Smuggler)",
            Self::FleetAdmiral => "FleetAdmiralBot (Escort+Siege)",
        }
    }
}

#[derive(Debug, Clone)]
pub struct BotSoakSummary {
    pub archetype: BotArchetype,
    pub final_credits: u64,
    pub total_earned: u64,
    pub total_spent_sinks: u64,
    pub corvette_hour: Option<f64>,
    pub cruiser_hour: Option<f64>,
    pub dreadnought_hour: Option<f64>,
    pub leviathan_hour: Option<f64>,
}

#[derive(Debug, Clone)]
pub struct EconomySoakReport {
    pub hours: u64,
    pub seed: u64,
    pub state_hash: u64,
    pub final_harmonic_strain: f32,
    /// The first hour of the drill crisis.
    pub crisis_hour: Option<u64>,
    pub final_wars: u32,
    pub relief_delivered: u64,
    pub total_convoy_deliveries: u64,
    pub total_corsair_raids: u64,
    pub mean_city_turnover_per_hour: f64,
    pub global_faucet_sink_ratio: f64,
    pub recurring_faucet_sink_ratio: f64,
    pub arbitrage_fuzz_passed: bool,
    pub bots: Vec<BotSoakSummary>,
    pub failures: Vec<String>,
}

/// What a factory owner pays for raw goods, as a share of what the finished ones bring.
const RAW_INPUT_SHARE: f64 = 0.42;

/// Run a deterministic N-hour macro economy, politics & 5-bot progression soak (`just sim-econ-soak`).
pub fn run_economy_soak(cfg: &BalanceConfig, hours: u64, seed: u64) -> EconomySoakReport {
    run_economy_soak_with(cfg, hours, seed, &Helpers { trader: true, captains: 0, every_hours: 1 })
}

/// Who brings relief in a soak.
#[derive(Debug, Clone, Copy)]
pub struct Helpers {
    /// The simulated trader, for the town that needs it most, as long as no building site has work for that hold space.
    pub trader: bool,
    /// More captains, who help only the town with the mega-drills. Each sets out every so many hours.
    pub captains: u64,
    pub every_hours: u64,
}

pub fn run_economy_soak_with(cfg: &BalanceConfig, hours: u64, seed: u64, helpers: &Helpers) -> EconomySoakReport {
    let mut world = MacroWorldSim::canonical(cfg, seed);
    let mut fuzz_rng = SplitMix64::new(seed ^ 0xdead_beef_cafe_babe);
    let m = &cfg.economy.milestones_credits;
    let sinks = &cfg.economy.sinks;
    let (upkeep, war) = (&cfg.economy.upkeep, &cfg.economy.war);

    struct BotState {
        archetype: BotArchetype,
        credits: u64,
        tier: u8,
        total_earned: u64,
        total_spent_sinks: u64,
        recurring_sinks: u64,
        parts: Option<PartsLoad>,
        relief: Option<ReliefLoad>,
        corvette_hour: Option<f64>,
        cruiser_hour: Option<f64>,
        dreadnought_hour: Option<f64>,
        leviathan_hour: Option<f64>,
    }

    let mut bots: Vec<BotState> = BotArchetype::ALL
        .iter()
        .map(|&a| BotState {
            archetype: a,
            credits: 1_800,
            tier: 0,
            total_earned: 0,
            total_spent_sinks: 0,
            recurring_sinks: 0,
            parts: None,
            relief: None,
            corvette_hour: None,
            cruiser_hour: None,
            dreadnought_hour: None,
            leviathan_hour: None,
        })
        .collect();

    let mut arbitrage_fuzz_passed = true;
    let mut crisis_hour = None;

    for h in 1..=hours {
        world.step_macro_hour();
        if crisis_hour.is_none() && world.politics.harmonic_bore_crisis_active {
            crisis_hour = Some(h);
        }
        for (captain, load) in world.relief.loads.iter().filter(|l| l.captain > 0).map(|l| (l.captain, l.id)).collect::<Vec<_>>() {
            world.hand_over_relief(captain, load);
        }
        let digging = world.drill_towns().next();
        if let Some(digging) = digging {
            for captain in (1..=helpers.captains).filter(|c| (h + c).is_multiple_of(helpers.every_hours.max(1))) {
                world.take_relief(captain, digging, LEAST_GOODS);
            }
        }

        // Fuzz single-station bulk, split, 1-unit, sell-first-across-kink, and Allied/Hostile collusion
        // using an isolated RNG so fuzzing never mutates `world.rng`.
        if h % 5 == 0 {
            let ci = (fuzz_rng.next_u64() as usize) % world.cities.len();
            let comm = Commodity::ALL[(fuzz_rng.next_u64() as usize) % Commodity::COUNT];
            let mut probe = world.cities[ci].market.clone();
            let qty = probe.stock[comm as usize].min(40).max(2);
            if let Some(cost) = probe.buy_from_station(comm, qty, 900) {
                let half = qty / 2;
                let back = probe.sell_to_station(comm, half, 900)
                    + probe.sell_to_station(comm, qty - half, 900);
                if back >= cost {
                    arbitrage_fuzz_passed = false;
                }
            }
            // Sell-first across kink + buy-back + sell remaining (Allied + Hostile check).
            let mut probe2 = world.cities[ci].market.clone();
            let a = probe2.sell_to_station(comm, 120, 900);
            if let Some(spent) = probe2.buy_from_station(comm, 121, 900) {
                let b = probe2.sell_to_station(comm, 1, -500);
                if a + b >= spent {
                    arbitrage_fuzz_passed = false;
                }
            }
        }

        // Step each synthetic player bot strictly against live markets, contracts, and working capital.
        let active_shortage_bonus: u64 = (world
            .contracts
            .iter()
            .filter(|c| c.kind == ContractKind::ShortageDelivery)
            .count() as u64)
            * 45;
        let active_raid_demand = (world.total_corsair_raids.min(40) as f64) / 40.0;

        let wars = f64::from(world.politics.active_border_skirmishes);

        for bot in &mut bots {
            let scale = match bot.tier {
                0 => 1.0,
                1 => 1.8,
                2 => 3.2,
                3 => 5.8,
                4 => 9.8,
                _ => 13.5,
            };

            let (gross_income, ops_sink) = match bot.archetype {
                BotArchetype::Trader => {
                    // Real bulk-quote arbitrage across all 3D vertical corridors + live shortage contracts:
                    // previews exact bulk buy/sell integral before committing working capital.
                    let hold = (24.0 * scale) as u32;
                    // A quarter of the hold is for a building site, and full until the parts are there.
                    let reward = bot.parts.as_ref().and_then(|load| world.hand_over_parts(load.id));
                    // Paid, or given up by the town.
                    bot.parts.take_if(|load| world.works.loads.iter().all(|l| l.id != load.id));
                    if bot.parts.is_none() {
                        let sites: Vec<u64> = world.works.sites.iter().map(|s| s.id).collect();
                        bot.parts = sites.into_iter().find_map(|site| world.take_parts(site, hold / 4, false));
                    }
                    let relief_pay = bot.relief.as_ref().and_then(|load| world.hand_over_relief(load.captain, load.id)).unwrap_or(0);
                    bot.relief.take_if(|load| world.relief.loads.iter().all(|l| l.id != load.id));
                    if helpers.trader && bot.parts.is_none() && bot.relief.is_none() {
                        let tense = (0..world.cities.len()).max_by(|&a, &b| world.cities[a].strain.total_cmp(&world.cities[b].strain));
                        bot.relief = tense.and_then(|town| world.take_relief(0, town, hold / 4));
                    }
                    let cargo_cap = hold - bot.parts.as_ref().map_or(0, |load| load.parts) - bot.relief.as_ref().map_or(0, |load| load.goods);
                    let mut best_net = 0u64;
                    let mut best_trade = None;
                    for corr in &world.corridors {
                        let unit_ask = world.cities[corr.from_city]
                            .market
                            .buy_unit_price(corr.commodity, 250);
                        let affordable =
                            (bot.credits / unit_ask.max(1)).min(cargo_cap as u64) as u32;
                        let avail = world.cities[corr.from_city].market.stock[corr.commodity as usize];
                        let qty = avail.min(affordable);
                        if qty < 4 {
                            continue;
                        }
                        let mut src_preview = world.cities[corr.from_city].market.clone();
                        let mut dst_preview = world.cities[corr.to_city].market.clone();
                        if let Some(cost) = src_preview.buy_from_station(corr.commodity, qty, 250) {
                            let rev = dst_preview.sell_to_station(corr.commodity, qty, 250);
                            let tariff = ((rev as f64) * sinks.docking_tariff_rate) as u64;
                            if rev > cost + tariff && (rev - cost - tariff) > best_net {
                                best_net = rev - cost - tariff;
                                best_trade = Some((corr.from_city, corr.to_city, corr.commodity, qty));
                            }
                        }
                    }
                    // Plus completing a live shortage delivery contract from `world.contracts`.
                    let mut earned = (active_shortage_bonus.min(750) as f64 * scale) as u64 + reward.map_or(0, |r| r.credits) + relief_pay;
                    let mut spent = (180.0 * scale) as u64;
                    if let Some((src, dst, comm, qty)) = best_trade {
                        if let Some(buy_cost) =
                            world.cities[src].market.buy_from_station(comm, qty, 250)
                        {
                            let revenue = world.cities[dst].market.sell_to_station(comm, qty, 250);
                            let tariff = ((revenue as f64) * sinks.docking_tariff_rate) as u64;
                            spent += tariff;
                            if revenue >= buy_cost {
                                earned += revenue - buy_cost;
                            } else {
                                spent += buy_cost - revenue;
                            }
                        }
                    }
                    (earned, spent)
                }
                BotArchetype::CreateFactory => {
                    // Buys raw Tungsten/Honey or harvests locally at real market-linked input cost,
                    // refines into high-demand Physical Missiles / Artillery Shells, and sells to live shortages.
                    let candidates = [
                        Commodity::PhysicalMissiles,
                        Commodity::ArtilleryShells,
                        Commodity::HoneyFluid,
                    ];
                    let comm = candidates[(h as usize) % candidates.len()];
                    // Sells where the whole load brings most: a small market pays well for the first pieces only.
                    let mut batch = (19.0 * scale) as u32;
                    let best_city = |world: &MacroWorldSim, batch: u32| {
                        (0..world.cities.len())
                            .map(|ci| (world.cities[ci].market.clone().sell_to_station(comm, batch, 350), ci))
                            .max()
                            .unwrap_or_default()
                    };
                    // A quarter of the workshop makes parts for a building site when that pays better than these goods.
                    // The town brings the material.
                    let mut wage = 0;
                    if f64::from(world.works.rules.make_pay) * f64::from(batch) > best_city(&world, batch).0 as f64 * (1.0 - RAW_INPUT_SHARE) {
                        let sites: Vec<u64> = world.works.sites.iter().map(|s| s.id).collect();
                        let made = sites.into_iter().map(|site| world.make_parts(site, batch / 4)).find(|made| made.0 > 0).unwrap_or_default();
                        batch -= made.0;
                        wage = made.1;
                    }
                    let best_city = best_city(&world, batch).1;
                    let revenue = world.cities[best_city]
                        .market
                        .sell_to_station(comm, batch, 350);
                    let raw_input_cost = ((revenue as f64) * RAW_INPUT_SHARE) as u64 + (190.0 * scale) as u64;
                    (revenue + wage, raw_input_cost)
                }
                BotArchetype::EmpBounty => {
                    // Tied to live Corsair raid activity & Admiralty bounty contracts.
                    let raid_factor = 0.85 + 0.35 * active_raid_demand;
                    let ship_val = (1_350.0 * scale * raid_factor) as u64;
                    let salvage = evaluate_salvage_credits(ship_val, 0.70, true);
                    let bounty = (620.0 * scale * raid_factor) as u64;
                    let ammo_and_repair = ((sinks.ammo_burn_credits_per_sortie as f64) * scale * 1.10)
                        as u64
                        + ((ship_val as f64) * sinks.repair_cost_fraction * 1.50) as u64;
                    (salvage + bounty, ammo_and_repair)
                }
                BotArchetype::CorsairPirate => {
                    // Raids cloud lanes & fences loot at outlaw market prices.
                    let roll = world.rng.next_f32();
                    let loot = if roll > 0.22 {
                        let base = (2_500.0 * scale) as u64;
                        evaluate_salvage_credits(base, 0.70, true) + (340.0 * scale) as u64
                    } else {
                        (450.0 * scale) as u64
                    };
                    let fence_cut_and_repairs = ((loot as f64) * 0.32) as u64
                        + ((sinks.ammo_burn_credits_per_sortie as f64) * scale * 0.85) as u64;
                    (loot, fence_cut_and_repairs)
                }
                BotArchetype::FleetAdmiral => {
                    // Runs escort/siege contracts driven by live border skirmishes & Strain.
                    let war_bonus = (world.politics.active_border_skirmishes.min(6) as f64) * 140.0;
                    let contract_pay = ((2_250.0 + war_bonus) * scale) as u64;
                    let combat_sink = ((sinks.ammo_burn_credits_per_sortie as f64) * scale * 1.30) as u64
                        + (480.0 * scale) as u64;
                    (contract_pay, combat_sink)
                }
            };

            // War pays bounty hunters and privateers, makes every fighting ship dearer to run, and a Leviathan
            // needs care of her own.
            let war_pay = match bot.archetype {
                BotArchetype::EmpBounty => war.bounty_hunter_pay,
                BotArchetype::CorsairPirate => war.privateer_pay,
                _ => 0,
            };
            let gross_income = gross_income + (war_pay as f64 * wars * scale) as u64;
            let fights = bot.archetype.fights();
            let dearer = if fights { (ops_sink as f64 * war.running_cost_per_war * wars) as u64 } else { 0 };
            let care = match (bot.tier, fights) {
                (5, true) => upkeep.leviathan_fighting,
                (5, false) => upkeep.leviathan_trading,
                _ => 0,
            };
            let ops_sink = ops_sink + dearer + care;

            let wage = match bot.tier {
                0 => 0,
                1 => sinks.crew_wage_per_hour_skiff,
                2 => sinks.crew_wage_per_hour_corvette,
                3 => sinks.crew_wage_per_hour_cruiser,
                _ => sinks.crew_wage_per_hour_dreadnought,
            };
            let total_sink = ops_sink + wage;
            bot.total_earned += gross_income;
            bot.credits = bot.credits.saturating_add(gross_income);
            let paid = total_sink.min(bot.credits);
            bot.credits -= paid;
            bot.total_spent_sinks += paid;
            bot.recurring_sinks += paid;

            // Purchase next hull tier at Blueprint Shipyard when affordable (+20% operating reserve).
            let next_upgrade = match bot.tier {
                0 => Some((1u8, m.skiff)),
                1 => Some((2u8, m.corvette)),
                2 => Some((3u8, m.cruiser)),
                3 => Some((4u8, m.dreadnought)),
                4 => Some((5u8, m.leviathan)),
                _ => None,
            };
            if let Some((next_tier, cost)) = next_upgrade {
                let reserve = cost / 5;
                if bot.credits >= cost + reserve {
                    bot.credits -= cost;
                    bot.total_spent_sinks += cost;
                    bot.tier = next_tier;
                    match next_tier {
                        2 => bot.corvette_hour = Some(h as f64),
                        3 => bot.cruiser_hour = Some(h as f64),
                        4 => bot.dreadnought_hour = Some(h as f64),
                        5 => bot.leviathan_hour = Some(h as f64),
                        _ => {}
                    }
                }
            }
        }
    }

    let total_faucets: u64 = bots.iter().map(|b| b.total_earned).sum();
    let total_sinks: u64 = bots.iter().map(|b| b.total_spent_sinks).sum();
    let total_recurring_sinks: u64 = bots.iter().map(|b| b.recurring_sinks).sum();
    let global_faucet_sink_ratio = if total_sinks == 0 {
        f64::INFINITY
    } else {
        (total_faucets as f64) / (total_sinks as f64)
    };
    let recurring_faucet_sink_ratio = if total_recurring_sinks == 0 {
        f64::INFINITY
    } else {
        (total_faucets as f64) / (total_recurring_sinks as f64)
    };

    let mean_city_turnover_per_hour = (world.total_city_turnover as f64)
        / ((hours.max(1) as f64) * (world.cities.len().max(1) as f64));

    let t = &cfg.economy.soak_targets;
    let mut failures = Vec::new();
    if !arbitrage_fuzz_passed {
        failures.push("Arbitrage fuzz check FAILED: round-trip trade printed Credits".into());
    }
    if global_faucet_sink_ratio < t.min_faucet_sink_ratio
        || global_faucet_sink_ratio > t.max_faucet_sink_ratio
    {
        failures.push(format!(
            "Global faucet/sink ratio {:.2} outside target [{:.2}, {:.2}]",
            global_faucet_sink_ratio, t.min_faucet_sink_ratio, t.max_faucet_sink_ratio
        ));
    }
    if recurring_faucet_sink_ratio > t.max_faucet_sink_ratio * 1.65 {
        failures.push(format!(
            "Steady-state recurring faucet/sink ratio {:.2} indicates late-game inflation (max {:.2})",
            recurring_faucet_sink_ratio,
            t.max_faucet_sink_ratio * 1.65
        ));
    }
    if mean_city_turnover_per_hour < t.min_city_turnover_per_hour {
        failures.push(format!(
            "Mean city turnover {:.1}/hr below liveness minimum {:.1}/hr",
            mean_city_turnover_per_hour, t.min_city_turnover_per_hour
        ));
    }

    let summaries: Vec<BotSoakSummary> = bots
        .into_iter()
        .map(|b| {
            let check_ms = |label: &str, val: Option<f64>, lo: f64, hi: f64, fails: &mut Vec<String>| {
                match val {
                    Some(hr) if hr >= lo && hr <= hi => {}
                    Some(hr) => fails.push(format!(
                        "{} hit {} at {:.1}h (target {:.1}h..{:.1}h)",
                        b.archetype.name(),
                        label,
                        hr,
                        lo,
                        hi
                    )),
                    None => fails.push(format!(
                        "{} never reached {} within {}h (target {:.1}h..{:.1}h)",
                        b.archetype.name(),
                        label,
                        hours,
                        lo,
                        hi
                    )),
                }
            };
            if hours >= 100 {
                check_ms("Corvette", b.corvette_hour, t.min_corvette_hour, t.max_corvette_hour, &mut failures);
                check_ms("Cruiser", b.cruiser_hour, t.min_cruiser_hour, t.max_cruiser_hour, &mut failures);
                check_ms("Dreadnought", b.dreadnought_hour, t.min_dreadnought_hour, t.max_dreadnought_hour, &mut failures);
            }
            BotSoakSummary {
                archetype: b.archetype,
                final_credits: b.credits,
                total_earned: b.total_earned,
                total_spent_sinks: b.total_spent_sinks,
                corvette_hour: b.corvette_hour,
                cruiser_hour: b.cruiser_hour,
                dreadnought_hour: b.dreadnought_hour,
                leviathan_hour: b.leviathan_hour,
            }
        })
        .collect();

    EconomySoakReport {
        hours,
        seed,
        state_hash: world.state_hash(),
        final_harmonic_strain: world.politics.harmonic_strain,
        crisis_hour,
        final_wars: world.politics.active_border_skirmishes,
        relief_delivered: world.relief.delivered,
        total_convoy_deliveries: world.total_convoy_deliveries,
        total_corsair_raids: world.total_corsair_raids,
        mean_city_turnover_per_hour,
        global_faucet_sink_ratio,
        recurring_faucet_sink_ratio,
        arbitrage_fuzz_passed,
        bots: summaries,
        failures,
    }
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;
    use crate::factions::TieKind;

    pub(crate) const SEEDS: [u64; 5] = [1, 7, 42, 1337, 90210];

    /// The agreed limit of Credits earned per Credit spent. It stands here too, so that a higher value in the file does not raise it.
    const MOST_EARNED_PER_SPENT: f64 = 1.65;

    /// The standard world, but only the `wars` bitterest pairs start at war. With fewer than two, the drill crisis brings
    /// more after some 170 hours.
    pub(crate) fn world_with_wars(wars: usize) -> BalanceConfig {
        let mut cfg = BalanceConfig::embedded_default().unwrap();
        let mut hostile: Vec<_> = cfg.factions.tie.iter_mut().filter(|t| t.kind == TieKind::Hostile).collect();
        hostile.sort_by_key(|t| t.start);
        for (i, tie) in hostile.into_iter().enumerate() {
            tie.start = if i < wars { tie.start.min(-550) } else { tie.start.max(-499) };
        }
        let start = PoliticsSim::from_config(&cfg.factions).active_border_skirmishes;
        assert_eq!(start as usize, wars);
        cfg
    }

    /// Credits all captains of one kind keep, over all seeds.
    fn kept(cfg: &BalanceConfig, who: BotArchetype) -> i64 {
        let runs = SEEDS.iter().map(|&seed| run_economy_soak(cfg, 500, seed));
        runs.map(|r| r.bots.iter().find(|b| b.archetype == who).unwrap().final_credits as i64).sum()
    }

    #[test]
    fn the_economy_holds_with_three_four_and_seven_wars() {
        for wars in [3, 4, 7] {
            let cfg = world_with_wars(wars);
            for hours in [100, 500] {
                for seed in SEEDS {
                    // `failures` holds the limits of the file, such as the hours of the first ships.
                    let report = run_economy_soak(&cfg, hours, seed);
                    assert!(report.failures.is_empty(), "{wars} wars, {hours} h, seed {seed}: {:?}", report.failures);
                    let ratio = report.global_faucet_sink_ratio;
                    assert!(ratio <= MOST_EARNED_PER_SPENT, "{wars} wars, {hours} h, seed {seed}: {ratio:.3}");
                }
            }
        }
    }

    /// Best profit of one voyage with any whole load that fits and is in stock, after the tariff the trader pays.
    /// No captain sails for a loss.
    fn voyage(world: &MacroWorldSim, lane: &TradeCorridor, hold: u32, tariff: f64) -> u64 {
        let (from, to) = (&world.cities[lane.from_city].market, &world.cities[lane.to_city].market);
        let profit = |load: u32| {
            let cost = from.clone().buy_from_station(lane.commodity, load, 250)?;
            let revenue = to.clone().sell_to_station(lane.commodity, load, 250);
            revenue.checked_sub(cost + (revenue as f64 * tariff) as u64)
        };
        (1..=hold.min(from.stock[lane.commodity as usize])).filter_map(profit).max().unwrap_or(0)
    }

    /// The markets of the fae guard and of the small hill camp.
    fn guard_and_camp(world: &MacroWorldSim) -> [usize; 2] {
        [PowerBlocId::IloraHawk, PowerBlocId::MinorHills]
            .map(|bloc| world.cities.iter().position(|c| c.market.owner_bloc == bloc).unwrap())
    }

    /// Only what the markets are set to hold, make and use: what really moves depends on shortages and is not checked.
    #[test]
    fn the_hill_camp_has_the_smallest_configured_size() {
        let world = MacroWorldSim::canonical(&BalanceConfig::embedded_default().unwrap(), 42);
        let size = |c: &CityNode| {
            let flow: u32 = c.produce_per_hour.iter().chain(&c.consume_per_hour).sum();
            (c.market.target_stock.iter().sum::<u32>(), flow)
        };
        let [_, camp] = guard_and_camp(&world);
        let small = size(&world.cities[camp]);
        for (_, city) in world.cities.iter().enumerate().filter(|(i, _)| *i != camp) {
            let (stock, flow) = size(city);
            assert!(small.0 * 3 <= stock * 2 && small.1 * 3 <= flow * 2, "{} is as small as the hill camp", city.name);
        }
    }

    /// With a small and a big hold, no lane of the two new markets beats the best lane between the others, in none
    /// of the first hundred hours and not over all of them together.
    #[test]
    fn no_lane_of_the_new_markets_is_a_gold_mine() {
        let cfg = BalanceConfig::embedded_default().unwrap();
        let tariff = cfg.economy.sinks.docking_tariff_rate;
        for hold in [24, 77, 324] {
            for seed in SEEDS {
                let mut world = MacroWorldSim::canonical(&cfg, seed);
                let new = guard_and_camp(&world);
                let mut sum = vec![0; world.corridors.len()];
                for hour in 0..100 {
                    let mut now = vec![0; world.corridors.len()];
                    for ((total, lane), n) in sum.iter_mut().zip(&world.corridors).zip(&mut now) {
                        *n = voyage(&world, lane, hold, tariff);
                        *total += *n;
                    }
                    let best = |of_new: bool, sum: &[u64]| {
                        let lanes = sum.iter().zip(&world.corridors);
                        lanes.filter(|(_, l)| (new.contains(&l.from_city) || new.contains(&l.to_city)) == of_new).map(|(t, _)| *t).max().unwrap()
                    };
                    let (ours, others) = (best(true, &now), best(false, &now));
                    assert!(ours < others, "hold {hold}, seed {seed}, hour {hour}: {ours} against {others}");
                    if hour == 99 {
                        let (ours, others) = (best(true, &sum), best(false, &sum));
                        assert!(0 < ours && ours < others, "hold {hold}, seed {seed}, 100 hours: {ours} against {others}");
                    }
                    world.step_macro_hour();
                }
            }
        }
    }

    /// No war at the start and none later.
    pub(crate) fn world_at_peace() -> BalanceConfig {
        let mut cfg = world_with_wars(0);
        cfg.factions.harmonic_strain.crisis_threshold = 1.0;
        cfg
    }

    #[test]
    fn great_works_bring_the_first_ships_in_time_without_a_war() {
        for (what, cfg) in [("lasting peace", world_at_peace()), ("no war at first", world_with_wars(0)), ("one war", world_with_wars(1)), ("two wars", world_with_wars(2))] {
            for hours in [100, 500] {
                for seed in SEEDS {
                    let report = run_economy_soak(&cfg, hours, seed);
                    assert!(report.failures.is_empty(), "{what}, {hours} h, seed {seed}: {:?}", report.failures);
                    let ratio = report.global_faucet_sink_ratio;
                    assert!(ratio <= MOST_EARNED_PER_SPENT, "{what}, {hours} h, seed {seed}: {ratio:.3}");
                }
            }
        }
        let mut idle = world_with_wars(0);
        idle.economy.great_works.parts_per_site = 0;
        assert!(!run_economy_soak(&idle, 100, 42).failures.is_empty(), "peace no longer needs the building sites");
    }

    #[test]
    fn peace_leaves_no_fighter_richer_than_war() {
        let war = world_with_wars(3);
        for peace in [world_at_peace(), world_with_wars(0)] {
            for who in BotArchetype::ALL.into_iter().filter(|who| who.fights()) {
                assert!(kept(&peace, who) < kept(&war, who), "{}", who.name());
            }
        }
    }

    #[test]
    fn great_works_change_nothing_in_the_shipped_world() {
        let shipped = BalanceConfig::embedded_default().unwrap();
        let mut idle = shipped.clone();
        idle.economy.great_works.parts_per_site = 0;
        for seed in SEEDS {
            let [with, without] = [&shipped, &idle].map(|cfg| run_economy_soak(cfg, 500, seed));
            assert_eq!(format!("{:?}", with.bots), format!("{:?}", without.bots), "seed {seed}");
        }
    }

    #[test]
    fn war_pays_but_costs_too() {
        let (calm, war) = (world_with_wars(3), world_with_wars(7));
        let gain = |calm: &BalanceConfig, war: &BalanceConfig| {
            kept(war, BotArchetype::FleetAdmiral) as f64 / kept(calm, BotArchetype::FleetAdmiral) as f64
        };
        let free_of_charge = |mut cfg: BalanceConfig| {
            (cfg.economy.upkeep.leviathan_fighting, cfg.economy.upkeep.leviathan_trading) = (0, 0);
            (cfg.economy.war.running_cost_per_war, cfg.economy.war.bounty_hunter_pay, cfg.economy.war.privateer_pay) = (0.0, 0, 0);
            cfg
        };
        let with_costs = gain(&calm, &war);
        assert!(with_costs > 1.05, "an admiral must still want a war: {with_costs:.2}");
        assert!(with_costs < gain(&free_of_charge(calm.clone()), &free_of_charge(war.clone())) - 0.05, "{with_costs:.2}");
        for who in [BotArchetype::EmpBounty, BotArchetype::CorsairPirate] {
            assert!(kept(&war, who) > kept(&calm, who), "{} must not lose from a war", who.name());
        }
        // Switched off, the drift this is made for comes back.
        let drift = run_economy_soak(&free_of_charge(calm), 500, 42).global_faucet_sink_ratio;
        assert!(drift > MOST_EARNED_PER_SPENT, "{drift:.2}");
    }
}
