//! Stormkeel deterministic Rust SIMD simulation core.
//!
//! Server authority runs on `CpuSimdBackend` (D-003); optional `wgpu` compute accelerators
//! implement `SimBackend` without altering server authority.

pub mod abi;
pub mod cannon;
pub mod economy;
pub mod fleet;
pub mod fluid;
pub mod handles;
pub mod missile;
pub mod shield;
pub mod voxel;

use std::time::Instant;

use glam::Vec3;

use crate::abi::{StepInputHeader, StepOutputHeader, ABI_VERSION, STATUS_OK};
use crate::fluid::FluidVessel;
use crate::missile::MissileBank;
use crate::shield::ShieldVolume;

pub trait SimBackend {
    fn name(&self) -> &'static str;
    fn step_world(&mut self, world: &mut WorldSim, dt: f32) -> StepOutputHeader;
}

#[derive(Default, Debug)]
pub struct CpuSimdBackend;

#[derive(Default, Debug)]
pub struct WorldSim {
    pub tick: u64,
    pub missiles: MissileBank,
    pub shields: Vec<ShieldVolume>,
    pub fluid_vessels: Vec<FluidVessel>,
}

impl WorldSim {
    pub fn new() -> Self {
        Self {
            tick: 0,
            missiles: MissileBank::with_capacity(256),
            shields: Vec::new(),
            fluid_vessels: Vec::new(),
        }
    }

    /// Deterministic FNV-1a state hash for soak & cross-run reproducibility verification (D-008).
    pub fn state_hash(&self) -> u64 {
        let mut h: u64 = 0xcbf29ce484222325;
        let mix = |h: &mut u64, v: u64| {
            *h ^= v;
            *h = h.wrapping_mul(0x100000001b3);
        };
        mix(&mut h, self.tick);
        mix(&mut h, self.missiles.active_count() as u64);
        for (i, &active) in self.missiles.active.iter().enumerate() {
            if active {
                let p = self.missiles.pos[i];
                mix(&mut h, p.x.to_bits() as u64);
                mix(&mut h, p.y.to_bits() as u64);
                mix(&mut h, p.z.to_bits() as u64);
            }
        }
        for s in &self.shields {
            mix(&mut h, s.integrity.to_bits() as u64);
            mix(&mut h, s.state as u64);
        }
        for f in &self.fluid_vessels {
            mix(&mut h, f.temperature_k.to_bits() as u64);
            mix(&mut h, f.pressure_kpa.to_bits() as u64);
        }
        h
    }

    pub fn step_with_header(&mut self, input: StepInputHeader) -> StepOutputHeader {
        let mut backend = CpuSimdBackend;
        self.tick = input.tick;
        backend.step_world(self, input.dt_seconds.clamp(0.001, 0.1))
    }
}

impl SimBackend for CpuSimdBackend {
    fn name(&self) -> &'static str {
        "cpu-simd"
    }

    fn step_world(&mut self, world: &mut WorldSim, dt: f32) -> StepOutputHeader {
        let start = Instant::now();
        let mut nan_sanitized = 0u32;

        let detonated = world.missiles.step(dt, &mut nan_sanitized);
        for shield in &mut world.shields {
            shield.step(dt);
        }
        for vessel in &mut world.fluid_vessels {
            vessel.step(dt, 0.0, Vec3::ZERO);
        }

        StepOutputHeader {
            abi_version: ABI_VERSION,
            status_code: STATUS_OK,
            step_micros: start.elapsed().as_micros().min(u32::MAX as u128) as u32,
            active_missiles: world.missiles.active_count() as u32,
            active_shields: world.shields.len() as u32,
            active_fluid_vessels: world.fluid_vessels.len() as u32,
            event_count: detonated,
            nan_sanitized_count: nan_sanitized,
            state_hash: world.state_hash(),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::fluid::FluidKind;
    use crate::missile::{MissileKind, MissileSpawn};
    use crate::shield::ShieldState;
    use crate::voxel::VoxelChunkMask;

    #[test]
    fn abi_headers_roundtrip_exact_bytes() {
        let input = StepInputHeader {
            abi_version: ABI_VERSION,
            tick: 42,
            dt_seconds: 0.05,
            command_count: 7,
            flags: 3,
            _reserved: 0,
        };
        let decoded = StepInputHeader::from_le_bytes(&input.to_le_bytes()).unwrap();
        assert_eq!(input, decoded);

        let output = StepOutputHeader {
            abi_version: ABI_VERSION,
            status_code: STATUS_OK,
            step_micros: 120,
            active_missiles: 24,
            active_shields: 4,
            active_fluid_vessels: 8,
            event_count: 2,
            nan_sanitized_count: 0,
            state_hash: 0x1234_5678_9abc_def0,
        };
        assert_eq!(
            output,
            StepOutputHeader::from_le_bytes(&output.to_le_bytes()).unwrap()
        );
    }

    #[test]
    fn voxel_mask_raycast_hits_solid_block() {
        let mut mask = VoxelChunkMask::default();
        mask.set_solid(5, 3, 7, true);
        assert_eq!(mask.solid_count(), 1);
        let hit = mask.raycast(Vec3::new(0.5, 3.5, 7.5), Vec3::X, 16.0);
        assert!(hit.is_some());
        let (cell, dist) = hit.unwrap();
        assert_eq!(cell, [5, 3, 7]);
        assert!((dist - 4.5).abs() < 0.05);
    }

    #[test]
    fn swarm_missile_tracks_and_intercepts_moving_target() {
        let mut world = WorldSim::new();
        world.missiles.spawn(MissileSpawn {
            pos: Vec3::new(0.0, 10.0, 0.0),
            vel: Vec3::new(0.0, 12.0, 0.0),
            target_pos: Vec3::new(40.0, 15.0, 0.0),
            target_vel: Vec3::ZERO,
            kind: MissileKind::KineticDirect,
            max_speed: 65.0,
            max_lateral_accel: 120.0,
            fuel_seconds: 6.0,
            boost_seconds: 0.15,
        });

        let mut hit = false;
        for tick in 1..=120 {
            let out = world.step_with_header(StepInputHeader {
                abi_version: ABI_VERSION,
                tick,
                dt_seconds: 0.05,
                command_count: 0,
                flags: 0,
                _reserved: 0,
            });
            assert_eq!(out.nan_sanitized_count, 0);
            if out.event_count > 0 && out.active_missiles == 0 {
                hit = true;
                break;
            }
        }
        assert!(hit, "missile should intercept target within fuel budget");
    }

    #[test]
    fn shield_absorbs_and_emp_overloads_into_cooldown() {
        let mut shield = ShieldVolume::new(1, Vec3::ZERO, 6.0, 100.0);
        assert!(shield.ray_intersect(Vec3::new(-12.0, 0.0, 0.0), Vec3::X, 20.0).is_some());
        assert!(shield.absorb_hit(40.0, false));
        assert_eq!(shield.state, ShieldState::Active);
        // EMP deals 3x overload damage (25 * 3 = 75 > remaining 60).
        assert!(shield.absorb_hit(25.0, true));
        assert_eq!(shield.state, ShieldState::OverloadedCooldown);
        assert!(!shield.absorb_hit(10.0, false));
        shield.step(6.5);
        assert_eq!(shield.state, ShieldState::Active);
    }

    #[test]
    fn honey_has_stronger_viscous_coupling_and_slosh_damping_than_water() {
        let mut honey = FluidVessel::new(1, FluidKind::Honey, 4.0, 0.8);
        let mut water = FluidVessel::new(1, FluidKind::Water, 4.0, 0.8);
        assert!(honey.viscous_turbine_output(20.0) > water.viscous_turbine_output(20.0) * 5.0);

        // Apply a lateral gust, then let both damp out.
        honey.step(0.05, 0.0, Vec3::new(15.0, 0.0, 0.0));
        water.step(0.05, 0.0, Vec3::new(15.0, 0.0, 0.0));
        for _ in 0..40 {
            honey.step(0.05, 0.0, Vec3::ZERO);
            water.step(0.05, 0.0, Vec3::ZERO);
        }
        assert!(honey.slosh_offset.length() < water.slosh_offset.length());
    }

    #[test]
    fn modular_cannon_scales_with_length_coolant_and_honey_dampers() {
        use crate::cannon::{CannonKind, CannonState, ModularCannon};

        let mut short_gun = ModularCannon::new(1, CannonKind::ParticleAccelerator, 3, 1);
        let mut long_gun = ModularCannon::new(1, CannonKind::ParticleAccelerator, 12, 3);
        long_gun.honey_recoil_dampers = true;

        let mut cryo = FluidVessel::new(1, FluidKind::CryoCoolant, 4.0, 0.9);
        for _ in 0..80 {
            short_gun.step_charge_and_cooling(0.05, 25.0, None);
            long_gun.step_charge_and_cooling(0.05, 40.0, Some(&mut cryo));
        }

        assert!(cryo.temperature_k > 295.0, "coolant jacket should absorb waste heat");
        let short_shot = short_gun.fire().expect("short cannon should fire");
        let long_shot = long_gun.fire().expect("long cannon should fire");

        assert!(long_shot.energy_mj > short_shot.energy_mj * 2.5);
        assert!(long_shot.muzzle_velocity > short_shot.muzzle_velocity * 1.8);

        // Overheated cannon enters thermal quench until cooled back down.
        let mut hot = ModularCannon::new(1, CannonKind::EnergyBeamCannon, 8, 2);
        hot.barrel_temp_k = hot.quench_temp_k + 50.0;
        hot.charge = 1.0;
        hot.step_charge_and_cooling(0.05, 0.0, None);
        assert_eq!(hot.state, CannonState::QuenchedCooldown);
        assert!(hot.fire().is_none(), "quenched cannon must not fire");
    }

    #[test]
    fn kinetic_railgun_and_rotary_autocannon_require_ammo_and_spread_barrel_heat() {
        use crate::cannon::{AmmoKind, CannonKind, ModularCannon};

        // Railgun cannot fire without loaded shell from ammo rail / manual crate.
        let mut railgun = ModularCannon::new(1, CannonKind::KineticRailgun, 10, 0);
        railgun.charge = 1.0;
        assert!(railgun.fire().is_none(), "empty railgun must not fire");

        assert!(railgun.load_ammo(AmmoKind::StandardAp));
        assert!(railgun.load_ammo(AmmoKind::CrystalSabot));
        assert_eq!(railgun.ammo_count(), 2);

        let ap_shot = railgun.fire().expect("loaded AP shell should fire");
        assert_eq!(ap_shot.ammo, Some(AmmoKind::StandardAp));
        railgun.charge = 1.0;
        let crystal_shot = railgun.fire().expect("loaded CrystalSabot should fire");
        assert_eq!(crystal_shot.ammo, Some(AmmoKind::CrystalSabot));
        assert!(crystal_shot.energy_mj > ap_shot.energy_mj * 1.4);
        assert_eq!(railgun.ammo_count(), 0);

        // Multi-barrel rotary autocannon spreads heat across barrels compared to 1-barrel gun.
        let mut single = ModularCannon::new(1, CannonKind::RotaryAutocannon, 4, 0).with_barrels(1);
        let mut gatling = ModularCannon::new(1, CannonKind::RotaryAutocannon, 4, 0).with_barrels(6);
        single.charge = 1.0;
        gatling.charge = 1.0;
        for _ in 0..10 {
            assert!(single.load_ammo(AmmoKind::FlakAirburst));
            assert!(gatling.load_ammo(AmmoKind::FlakAirburst));
        }
        for _ in 0..10 {
            assert!(single.fire().is_some());
            assert!(gatling.fire().is_some());
        }
        assert!(
            gatling.barrel_temp_k < single.barrel_temp_k,
            "6-barrel rotary gun must stay cooler than 1-barrel gun across a 10-round burst"
        );
    }

    #[test]
    fn naval_multi_barrel_broadside_scales_across_calibers_and_quintuple_mounts() {
        use crate::cannon::{AmmoKind, CaliberTier, CannonKind, FireMode, ModularCannon};

        let mut twin_light = ModularCannon::new(1, CannonKind::NavalBigCannon, 5, 0)
            .with_caliber(CaliberTier::Light100mm)
            .with_barrels(2)
            .with_fire_mode(FireMode::SynchronizedBroadside);
        let mut quint_dreadnought = ModularCannon::new(1, CannonKind::NavalBigCannon, 12, 0)
            .with_caliber(CaliberTier::Dreadnought460mm)
            .with_barrels(5)
            .with_fire_mode(FireMode::SynchronizedBroadside);

        twin_light.charge = 1.0;
        quint_dreadnought.charge = 1.0;
        for _ in 0..2 {
            assert!(twin_light.load_ammo(AmmoKind::StandardAp));
        }
        for _ in 0..5 {
            assert!(quint_dreadnought.load_ammo(AmmoKind::HighExplosive));
        }

        let light_salvo = twin_light.fire().expect("twin light naval salvo should fire");
        let dread_salvo = quint_dreadnought
            .fire()
            .expect("quintuple dreadnought broadside should fire");

        assert_eq!(light_salvo.barrels_fired, 2);
        assert_eq!(dread_salvo.barrels_fired, 5);
        assert_eq!(quint_dreadnought.ammo_count(), 0);
        assert!(dread_salvo.energy_mj > light_salvo.energy_mj * 25.0);
        assert!(dread_salvo.recoil_impulse_ns > light_salvo.recoil_impulse_ns * 30.0);

        // Staggered ripple mode fires one barrel at a time from a quad turret.
        let mut quad_ripple = ModularCannon::new(1, CannonKind::NavalBigCannon, 8, 0)
            .with_caliber(CaliberTier::Battleship380mm)
            .with_barrels(4)
            .with_fire_mode(FireMode::StaggeredRipple);
        quad_ripple.charge = 1.0;
        for _ in 0..4 {
            assert!(quad_ripple.load_ammo(AmmoKind::StandardAp));
        }
        let first = quad_ripple.fire().expect("first staggered barrel fires");
        assert_eq!(first.barrels_fired, 1);
        assert_eq!(quad_ripple.ammo_count(), 3);

        // Ultra-long 32-block Triple Leviathan 800mm super-cannon dwarfs standard dreadnought mounts.
        let mut leviathan = ModularCannon::new(1, CannonKind::NavalBigCannon, 32, 0)
            .with_caliber(CaliberTier::Leviathan800mm)
            .with_barrels(3)
            .with_fire_mode(FireMode::SynchronizedBroadside);
        leviathan.charge = 1.0;
        for _ in 0..3 {
            assert!(leviathan.load_ammo(AmmoKind::CrystalSabot));
        }
        let lev_salvo = leviathan.fire().expect("triple leviathan super-cannon fires");
        assert_eq!(lev_salvo.barrels_fired, 3);
        assert!(lev_salvo.energy_mj > dread_salvo.energy_mj * 3.0);
        assert!(lev_salvo.muzzle_velocity > dread_salvo.muzzle_velocity * 1.8);
    }

    #[test]
    fn economy_market_salvage_and_fleet_broadside_command_work_deterministically() {
        use crate::economy::{evaluate_salvage_credits, Commodity, FactionId, StationMarket};
        use crate::fleet::{FleetOrder, FleetUnit, ShipRole};

        // Dynamic supply/demand + faction standing buy/sell spread.
        let mut market = StationMarket::new(101, FactionId::BrassGuild, 100);
        let neutral_buy = market.buy_unit_price(Commodity::HoneyFluid, 0);
        let allied_buy = market.buy_unit_price(Commodity::HoneyFluid, 900);
        let neutral_sell = market.sell_unit_price(Commodity::HoneyFluid, 0);
        let allied_sell = market.sell_unit_price(Commodity::HoneyFluid, 900);
        let hostile_sell = market.sell_unit_price(Commodity::HoneyFluid, -500);
        assert!(allied_buy < neutral_buy, "allied standing must discount purchases");
        assert!(allied_sell > neutral_sell, "allied standing must improve sell payouts");
        assert!(hostile_sell < neutral_sell, "hostile standing must penalize sell payouts");
        assert!(allied_sell < allied_buy, "bid-ask spread must prevent same-station arbitrage");

        // Bulk buy then immediate sell (even with Allied standing) must never profit.
        let cost_80 = market
            .buy_from_station(Commodity::HoneyFluid, 80, 900)
            .expect("should buy 80 units");
        let scarce_buy = market.buy_unit_price(Commodity::HoneyFluid, 0);
        assert!(scarce_buy > neutral_buy, "scarcity must raise subsequent ask price");
        assert!(market.buy_from_station(Commodity::HoneyFluid, 25, 0).is_none());

        let refund_80 = market.sell_to_station(Commodity::HoneyFluid, 80, 900);
        assert!(refund_80 < cost_80, "bulk buy+sell round-trip must never yield profit");

        // Single-unit buy then sell (even with cross-player Allied/Hostile collusion) must never profit.
        let cost_1 = market.buy_from_station(Commodity::HoneyFluid, 1, 900).unwrap();
        let refund_1 = market.sell_to_station(Commodity::HoneyFluid, 1, 900);
        assert!(refund_1 < cost_1, "1-unit buy+sell round-trip must never yield profit");

        // Split-order arbitrage across the 0.45 scarcity kink must be mathematically impossible.
        let mut kink_market = StationMarket::new(102, FactionId::BrassGuild, 100);
        kink_market.stock[Commodity::HoneyFluid as usize] = 320;
        let bulk_buy = kink_market
            .buy_from_station(Commodity::HoneyFluid, 320, 900)
            .unwrap();
        let split_sell = kink_market.sell_to_station(Commodity::HoneyFluid, 160, 900)
            + kink_market.sell_to_station(Commodity::HoneyFluid, 160, 900);
        assert!(
            split_sell < bulk_buy,
            "bulk buy across scarcity kink + split sell back must never yield profit ({split_sell} vs {bulk_buy})"
        );
        // Also test sell-first -> bulk-buy -> sell-back cycle from stock=100.
        let mut cycle_market = StationMarket::new(103, FactionId::BrassGuild, 100);
        let earned_a = cycle_market.sell_to_station(Commodity::HoneyFluid, 160, 900);
        let spent = cycle_market
            .buy_from_station(Commodity::HoneyFluid, 260, 900)
            .unwrap();
        let earned_b = cycle_market.sell_to_station(Commodity::HoneyFluid, 100, 900);
        assert!(
            earned_a + earned_b < spent,
            "sell->bulk-buy->sell cycle across kink must never profit"
        );

        // EMP intact capture pays significantly more salvage than obliterated wreckage, and NaN clamps safely.
        let emp_capture = evaluate_salvage_credits(10_000, 0.85, true);
        let obliterated = evaluate_salvage_credits(10_000, 0.15, false);
        let nan_salvage = evaluate_salvage_credits(10_000, f32::NAN, false);
        assert!(emp_capture > obliterated * 8);
        assert_eq!(nan_salvage, evaluate_salvage_credits(10_000, 0.05, false));

        // Fleet broadside orbit steers tangentially when already at preferred range.
        let dreadnought = FleetUnit {
            sub_level_id: 7,
            role: ShipRole::Dreadnought,
            order: FleetOrder::BroadsideOrbit,
            pos: Vec3::new(100.0, 120.0, 0.0),
            vel: Vec3::ZERO,
            max_speed: 22.0,
            preferred_range: 100.0,
            formation_offset: Vec3::ZERO,
        };
        let target = Vec3::new(0.0, 120.0, 0.0);
        let desired = dreadnought.compute_desired_velocity(target);
        assert!(desired.is_finite());
        assert!(desired.x.abs() < 0.5, "at exact broadside range radial component should be ~0");
        assert!(desired.z.abs() > 20.0, "dreadnought should orbit tangentially to bear broadside");
    }

    /// Headless battle soak test (`just sim-soak`): 500 swarm missiles, shields, viscous fluid vessels,
    /// deterministic replay hash check, zero NaNs, and tight tick budget (D-008).
    #[test]
    #[ignore = "run via `just sim-soak`"]
    fn soak_multi_ship_swarm_battle() {
        fn run_scenario() -> (u64, u32) {
            let mut world = WorldSim::new();
            for s in 0..20 {
                world.shields.push(ShieldVolume::new(s, Vec3::ZERO, 8.0, 250.0));
                world.fluid_vessels.push(FluidVessel::new(
                    s,
                    if s % 2 == 0 { FluidKind::Honey } else { FluidKind::CryoCoolant },
                    6.0,
                    0.75,
                ));
            }
            for m in 0..500 {
                let angle = (m as f32) * 0.0125;
                world.missiles.spawn(MissileSpawn {
                    pos: Vec3::new(angle.cos() * 20.0, 20.0, angle.sin() * 20.0),
                    vel: Vec3::new(angle.cos() * 10.0, 15.0, angle.sin() * 10.0),
                    target_pos: Vec3::new(120.0, 35.0, -80.0),
                    target_vel: Vec3::new(-4.0, 0.0, 3.0),
                    kind: MissileKind::EnergyPlasma,
                    max_speed: 70.0,
                    max_lateral_accel: 110.0,
                    fuel_seconds: 12.0,
                    boost_seconds: 0.25,
                });
            }

            let mut max_micros = 0u32;
            for tick in 1..=2000 {
                let out = world.step_with_header(StepInputHeader {
                    abi_version: ABI_VERSION,
                    tick,
                    dt_seconds: 0.05,
                    command_count: 0,
                    flags: 0,
                    _reserved: 0,
                });
                assert_eq!(out.nan_sanitized_count, 0, "NaN sanitized during soak at tick {tick}");
                max_micros = max_micros.max(out.step_micros);
            }
            (world.state_hash(), max_micros)
        }

        let (hash_a, max_us_a) = run_scenario();
        let (hash_b, _max_us_b) = run_scenario();
        assert_eq!(hash_a, hash_b, "soak must be bit-deterministic across runs");
        assert!(max_us_a < 5_000, "p100 step time {max_us_a}us exceeded 5ms budget");
    }
}
