//! Server-authoritative world economy, regional supply/demand markets,
//! salvage valuation (with EMP intact-capture bonuses), and faction standing (D-014).

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum Commodity {
    ResonantCrystal = 0,
    HoneyFluid = 1,
    CryoCoolant = 2,
    ArtilleryShells = 3,
    TungstenOre = 4,
    SalvageScrap = 5,
}

impl Commodity {
    pub const COUNT: usize = 6;

    pub const fn base_price_credits(self) -> u64 {
        match self {
            Commodity::ResonantCrystal => 240,
            Commodity::HoneyFluid => 65,
            Commodity::CryoCoolant => 110,
            Commodity::ArtilleryShells => 95,
            Commodity::TungstenOre => 80,
            Commodity::SalvageScrap => 150,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum FactionId {
    BrassGuild = 0,
    ResonantOrder = 1,
    FreeSkyCorsairs = 2,
    IronBastion = 3,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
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

/// Fixed-size regional market at a Sky-City, Mining Outpost, or Foundry Station.
/// Uses integer Credits (`u64`) and symmetric midpoint stock pricing with a strict bid-ask spread
/// so neither single-player nor multi-player round-trip trades can print Credits.
#[derive(Debug, Clone)]
pub struct StationMarket {
    pub station_id: u64,
    pub owner_faction: FactionId,
    pub stock: [u32; Commodity::COUNT],
    pub target_stock: [u32; Commodity::COUNT],
}

impl StationMarket {
    pub fn new(station_id: u64, owner_faction: FactionId, target_stock: u32) -> Self {
        let tgt = target_stock.max(1);
        Self {
            station_id,
            owner_faction,
            stock: [tgt; Commodity::COUNT],
            target_stock: [tgt; Commodity::COUNT],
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

    /// Quoted ask price per unit for buying 1 unit at current stock.
    pub fn buy_unit_price(&self, commodity: Commodity, player_standing: i32) -> u64 {
        let cur = self.stock[commodity as usize] as f64;
        let lo = (cur - 1.0).max(0.0);
        let area = self.integrate_scarcity(commodity, lo, lo + 1.0);
        let raw = (commodity.base_price_credits() as f64)
            * area
            * DiplomaticRelation::from_standing(player_standing).buy_multiplier();
        (raw.ceil() as u64).max(1)
    }

    /// Quoted bid payout per unit for selling 1 unit at current stock.
    pub fn sell_unit_price(&self, commodity: Commodity, player_standing: i32) -> u64 {
        let cur = self.stock[commodity as usize] as f64;
        let area = self.integrate_scarcity(commodity, cur, cur + 1.0);
        let raw = (commodity.base_price_credits() as f64)
            * area
            * DiplomaticRelation::from_standing(player_standing).sell_multiplier();
        (raw.floor() as u64).max(1)
    }

    /// Player buys `qty` units from the station market. Returns total Credits cost or `None` if short on stock.
    /// Integrates the exact scarcity curve over `[stock - qty, stock]` with `ceil` rounding.
    pub fn buy_from_station(&mut self, commodity: Commodity, qty: u32, player_standing: i32) -> Option<u64> {
        let idx = commodity as usize;
        if qty == 0 || self.stock[idx] < qty {
            return None;
        }
        let after = (self.stock[idx] - qty) as f64;
        let before = self.stock[idx] as f64;
        let area = self.integrate_scarcity(commodity, after, before);
        let raw = (commodity.base_price_credits() as f64)
            * area
            * DiplomaticRelation::from_standing(player_standing).buy_multiplier();
        let total = (raw.ceil() as u64).max(qty as u64);
        self.stock[idx] -= qty;
        Some(total)
    }

    /// Player sells `qty` units into the station market. Returns Credits earned.
    /// Integrates the exact scarcity curve over `[stock, stock + qty]` with `floor` rounding so
    /// neither bulk nor split round-trip trades across the scarcity kink can ever print Credits.
    pub fn sell_to_station(&mut self, commodity: Commodity, qty: u32, player_standing: i32) -> u64 {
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
        let raw = (commodity.base_price_credits() as f64)
            * area
            * DiplomaticRelation::from_standing(player_standing).sell_multiplier();
        let total = (raw.floor() as u64).max(1);
        self.stock[idx] = new_stock;
        total
    }
}

/// Evaluate salvage yield & bounty payout from a disabled/destroyed enemy Sable craft.
/// Intact EMP captures preserve far more valuable hardware than total kinetic/explosive obliteration.
pub fn evaluate_salvage_credits(base_ship_value: u64, hull_integrity_fraction: f32, emp_disabled: bool) -> u64 {
    let intact = if hull_integrity_fraction.is_finite() {
        hull_integrity_fraction.clamp(0.05, 1.0)
    } else {
        0.05
    };
    let capture_bonus = if emp_disabled { 1.65 } else { 0.75 };
    ((base_ship_value as f64) * (intact as f64) * capture_bonus).round() as u64
}
