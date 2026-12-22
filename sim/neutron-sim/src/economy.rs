//! Server-authoritative world economy, regional supply/demand markets,
//! salvage valuation (with EMP intact-capture bonuses), and power-bloc standing (D-014).

use serde::{Deserialize, Serialize};

use crate::politics::PowerBlocId;
use crate::state_hash::{hashed, hashed_as_number};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[repr(u8)]
pub enum Commodity {
    ResonantCrystal = 0,
    HoneyFluid = 1,
    WildBlossomHoney = 2,
    CryoCoolant = 3,
    ArtilleryShells = 4,
    PhysicalMissiles = 5,
    ArcaneCharges = 6,
    TungstenOre = 7,
    TimberWeave = 8,
    SalvageScrap = 9,
}

hashed_as_number!(Commodity);

impl Commodity {
    pub const COUNT: usize = 10;

    pub const ALL: [Commodity; Self::COUNT] = [
        Self::ResonantCrystal,
        Self::HoneyFluid,
        Self::WildBlossomHoney,
        Self::CryoCoolant,
        Self::ArtilleryShells,
        Self::PhysicalMissiles,
        Self::ArcaneCharges,
        Self::TungstenOre,
        Self::TimberWeave,
        Self::SalvageScrap,
    ];

    pub const fn base_price_credits(self) -> u64 {
        match self {
            Commodity::ResonantCrystal => 240,
            Commodity::HoneyFluid => 65,
            Commodity::WildBlossomHoney => 135,
            Commodity::CryoCoolant => 115,
            Commodity::ArtilleryShells => 95,
            Commodity::PhysicalMissiles => 130,
            Commodity::ArcaneCharges => 185,
            Commodity::TungstenOre => 85,
            Commodity::TimberWeave => 90,
            Commodity::SalvageScrap => 155,
        }
    }

    pub const fn display_name(self) -> &'static str {
        match self {
            Commodity::ResonantCrystal => "Resonant Crystal",
            Commodity::HoneyFluid => "Honey Fluid",
            Commodity::WildBlossomHoney => "Wild Blossom Honey",
            Commodity::CryoCoolant => "Cryo Coolant",
            Commodity::ArtilleryShells => "Artillery Shells",
            Commodity::PhysicalMissiles => "Physical Swarm Missiles",
            Commodity::ArcaneCharges => "Arcane Charges",
            Commodity::TungstenOre => "Tungsten Ore",
            Commodity::TimberWeave => "Timber-Weave",
            Commodity::SalvageScrap => "Salvage Scrap",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[repr(u8)]
pub enum DiplomaticRelation {
    Hostile = 0,
    Neutral = 1,
    Friendly = 2,
    Allied = 3,
}

impl DiplomaticRelation {
    pub fn from_standing(standing: i32) -> Self {
        if standing <= -250 {
            DiplomaticRelation::Hostile
        } else if standing < 250 {
            DiplomaticRelation::Neutral
        } else if standing < 750 {
            DiplomaticRelation::Friendly
        } else {
            DiplomaticRelation::Allied
        }
    }

    /// Ask multiplier when a player buys from a station (always >= 1.04).
    pub const fn buy_multiplier(self) -> f64 {
        match self {
            DiplomaticRelation::Allied => 1.04,
            DiplomaticRelation::Friendly => 1.08,
            DiplomaticRelation::Neutral => 1.12,
            DiplomaticRelation::Hostile => 1.38,
        }
    }

    /// Bid multiplier when a player sells to a station (always <= 0.92 < min buy_multiplier).
    /// Guarantees even cooperating Allied + Hostile players cannot arbitrage the same station.
    pub const fn sell_multiplier(self) -> f64 {
        match self {
            DiplomaticRelation::Allied => 0.92,
            DiplomaticRelation::Friendly => 0.86,
            DiplomaticRelation::Neutral => 0.80,
            DiplomaticRelation::Hostile => 0.55,
        }
    }
}

/// Fixed-size regional market at a Capital City, Minor Hold, Canopy Sanctuary, or Outpost.
/// Uses integer Credits (`u64`) and exact definite scarcity integration with a strict bid-ask spread
/// so neither single-player nor multi-player round-trip trades can print Credits.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StationMarket {
    pub station_id: u64,
    pub owner_bloc: PowerBlocId,
    pub stock: [u32; Commodity::COUNT],
    pub target_stock: [u32; Commodity::COUNT],
    pub base_prices: [u64; Commodity::COUNT],
}

hashed!(StationMarket { station_id, owner_bloc, stock, target_stock, base_prices });

impl StationMarket {
    pub fn new(station_id: u64, owner_bloc: PowerBlocId, target_stock: u32) -> Self {
        let mut base_prices = [1u64; Commodity::COUNT];
        for c in Commodity::ALL {
            base_prices[c as usize] = c.base_price_credits();
        }
        Self::with_prices(station_id, owner_bloc, target_stock, base_prices)
    }

    pub fn with_prices(
        station_id: u64,
        owner_bloc: PowerBlocId,
        target_stock: u32,
        base_prices: [u64; Commodity::COUNT],
    ) -> Self {
        let tgt = target_stock.max(1);
        Self {
            station_id,
            owner_bloc,
            stock: [tgt; Commodity::COUNT],
            target_stock: [tgt; Commodity::COUNT],
            base_prices,
        }
    }

    /// Exact O(1) definite integral of the piecewise-linear scarcity curve
    /// `f(x) = max(0.45, 1.95 - 0.95 * (x / target))` over `[lo, hi]` (`0 <= lo <= hi`).
    ///
    /// Integrating the exact area makes pricing path-independent across the `0.45` kink,
    /// eliminating split-order vs bulk-order arbitrage.
    fn integrate_scarcity(&self, commodity: Commodity, lo: f64, hi: f64) -> f64 {
        if hi <= lo {
            return 0.0;
        }
        let target = self.target_stock[commodity as usize].max(1) as f64;
        let x_flat = target * (1.50 / 0.95);
        let f_lin = |x: f64| 1.95 - 0.95 * (x / target);

        let lin_lo = lo.min(x_flat);
        let lin_hi = hi.min(x_flat);
        let area_lin = if lin_hi > lin_lo {
            (lin_hi - lin_lo) * 0.5 * (f_lin(lin_lo) + f_lin(lin_hi))
        } else {
            0.0
        };

        let flat_lo = lo.max(x_flat);
        let flat_hi = hi.max(x_flat);
        let area_flat = if flat_hi > flat_lo {
            (flat_hi - flat_lo) * 0.45
        } else {
            0.0
        };

        area_lin + area_flat
    }

    fn base_price(&self, commodity: Commodity) -> f64 {
        self.base_prices[commodity as usize].max(1) as f64
    }

    /// Quoted ask price per unit for buying 1 unit at current stock.
    pub fn buy_unit_price(&self, commodity: Commodity, player_standing: i32) -> u64 {
        let cur = self.stock[commodity as usize] as f64;
        let lo = (cur - 1.0).max(0.0);
        let area = self.integrate_scarcity(commodity, lo, lo + 1.0);
        let raw = self.base_price(commodity)
            * area
            * DiplomaticRelation::from_standing(player_standing).buy_multiplier();
        (raw.ceil() as u64).max(1)
    }

    /// Quoted bid payout per unit for selling 1 unit at current stock.
    pub fn sell_unit_price(&self, commodity: Commodity, player_standing: i32) -> u64 {
        let cur = self.stock[commodity as usize] as f64;
        let area = self.integrate_scarcity(commodity, cur, cur + 1.0);
        let raw = self.base_price(commodity)
            * area
            * DiplomaticRelation::from_standing(player_standing).sell_multiplier();
        (raw.floor() as u64).max(1)
    }

    /// Player buys `qty` units from the station market. Returns total Credits cost or `None` if short on stock.
    pub fn buy_from_station(
        &mut self,
        commodity: Commodity,
        qty: u32,
        player_standing: i32,
    ) -> Option<u64> {
        let idx = commodity as usize;
        if qty == 0 || self.stock[idx] < qty {
            return None;
        }
        let after = (self.stock[idx] - qty) as f64;
        let before = self.stock[idx] as f64;
        let area = self.integrate_scarcity(commodity, after, before);
        let raw = self.base_price(commodity)
            * area
            * DiplomaticRelation::from_standing(player_standing).buy_multiplier();
        let total = (raw.ceil() as u64).max(qty as u64);
        self.stock[idx] -= qty;
        Some(total)
    }

    /// Player sells `qty` units into the station market. Returns Credits earned.
    pub fn sell_to_station(
        &mut self,
        commodity: Commodity,
        qty: u32,
        player_standing: i32,
    ) -> u64 {
        if qty == 0 {
            return 0;
        }
        let idx = commodity as usize;
        let before = self.stock[idx] as f64;
        let new_stock = self.stock[idx].saturating_add(qty);
        if new_stock == self.stock[idx] {
            return 0;
        }
        let after = new_stock as f64;
        let area = self.integrate_scarcity(commodity, before, after);
        let raw = self.base_price(commodity)
            * area
            * DiplomaticRelation::from_standing(player_standing).sell_multiplier();
        let total = (raw.floor() as u64).max(1);
        self.stock[idx] = new_stock;
        total
    }

    /// Step local production & war/civil consumption for one macro hour.
    /// Returns total physical units produced + consumed (for X4 warehouse liveness telemetry).
    pub fn step_production_and_consumption(
        &mut self,
        produce_per_hour: &[u32; Commodity::COUNT],
        consume_per_hour: &[u32; Commodity::COUNT],
        war_sink_multiplier: f64,
    ) -> u32 {
        let mut turnover = 0u32;
        let war_mult = if war_sink_multiplier.is_finite() {
            war_sink_multiplier.clamp(1.0, 3.0)
        } else {
            1.0
        };
        for i in 0..Commodity::COUNT {
            let cap = self.target_stock[i].saturating_mul(3).max(10);
            let added = produce_per_hour[i].min(cap.saturating_sub(self.stock[i]));
            self.stock[i] = self.stock[i].saturating_add(added);
            let raw_consume = ((consume_per_hour[i] as f64) * war_mult).round() as u32;
            let removed = raw_consume.min(self.stock[i]);
            self.stock[i] = self.stock[i].saturating_sub(removed);
            turnover = turnover.saturating_add(added).saturating_add(removed);
        }
        turnover
    }
}

/// Evaluate salvage yield & bounty payout from a disabled/destroyed enemy Sable craft.
/// Intact EMP captures preserve far more valuable hardware than total kinetic/explosive obliteration.
pub fn evaluate_salvage_credits(
    base_ship_value: u64,
    hull_integrity_fraction: f32,
    emp_disabled: bool,
) -> u64 {
    let intact = if hull_integrity_fraction.is_finite() {
        hull_integrity_fraction.clamp(0.05, 1.0)
    } else {
        0.05
    };
    let capture_bonus = if emp_disabled { 1.65 } else { 0.75 };
    ((base_ship_value as f64) * (intact as f64) * capture_bonus).round() as u64
}
