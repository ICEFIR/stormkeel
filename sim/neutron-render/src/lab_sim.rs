//! Deterministic real-time Fleet Battle Sandbox engine for `neutron_lab` (egui + wgpu).
//!
//! Runs directly against `neutron_sim` (`BalanceConfig`, `armor`, `shield`, `carrier`,
//! `fire_control`, `torpedo`, `ship_graph`) with bounded arrays, finite-math guards, and
//! reproducible SplitMix64 seeding so players can playtest 1v1 / 3v3 / 5v5 fleet battles in
//! <0.5s without launching Minecraft.

use std::collections::VecDeque;
use std::path::Path;

use glam::{Vec2, Vec3};
use neutron_sim::armor::{evaluate_armor_impact, ArmorImpactInput, ArmorPlateState, DamageKind};
use neutron_sim::balance::{BalanceConfig, MaterialSpec, ShieldTypeSpec, ShipDoctrineSpec, WeaponSpec};
use neutron_sim::carrier::{evaluate_aa_engagement, AaEngagementInput, AaWeaponKind, StrikeCraftKind};
use neutron_sim::fire_control::{evaluate_beam_counterplay, BeamCounterplayInput};
use neutron_sim::politics::{EmpireId, SplitMix64};
use neutron_sim::shield::{ShieldState, ShieldVolume};
use neutron_sim::ship_graph::ShipSubsystemGraph;
use neutron_sim::torpedo::{evaluate_torpedo_intercept, TorpedoStatus};

const MAX_PROJECTILES: usize = 256;
const MAX_BEAMS: usize = 64;
const MAX_SQUADRONS: usize = 32;
const MAX_FLAK_BURSTS: usize = 64;
const MAX_LOG_LINES: usize = 24;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum FleetTeam {
    Red,
    Blue,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TacticalOrder {
    BroadsideOrbit,
    FocusFire,
    AaScreen,
    EmpCapture,
    Retreat,
}

impl TacticalOrder {
    pub const ALL: [TacticalOrder; 5] = [
        TacticalOrder::BroadsideOrbit,
        TacticalOrder::FocusFire,
        TacticalOrder::AaScreen,
        TacticalOrder::EmpCapture,
        TacticalOrder::Retreat,
    ];

    pub fn label(self) -> &'static str {
        match self {
            TacticalOrder::BroadsideOrbit => "Broadside Orbit",
            TacticalOrder::FocusFire => "Focus Fire",
            TacticalOrder::AaScreen => "AA Screen",
            TacticalOrder::EmpCapture => "EMP Capture",
            TacticalOrder::Retreat => "Retreat",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum FleetSize {
    Duel1v1,
    Skirmish3v3,
    Fleet5v5,
}

impl FleetSize {
    pub const ALL: [FleetSize; 3] = [
        FleetSize::Duel1v1,
        FleetSize::Skirmish3v3,
        FleetSize::Fleet5v5,
    ];

    pub fn ships_per_side(self) -> usize {
        match self {
            FleetSize::Duel1v1 => 1,
            FleetSize::Skirmish3v3 => 3,
            FleetSize::Fleet5v5 => 5,
        }
    }

    pub fn label(self) -> &'static str {
        match self {
            FleetSize::Duel1v1 => "1v1 Duel",
            FleetSize::Skirmish3v3 => "3v3 Skirmish",
            FleetSize::Fleet5v5 => "5v5 Fleet",
        }
    }
}

#[derive(Debug, Clone)]
pub struct LabShip {
    pub id: u32,
    pub team: FleetTeam,
    pub name: String,
    pub ship_class: String,
    pub empire: String,
    pub pos: Vec2,
    pub vel: Vec2,
    pub heading: f32,
    pub radius: f32,
    pub hull_hp: f32,
    pub max_hull_hp: f32,
    pub shield: ShieldVolume,
    pub shield_spec: ShieldTypeSpec,
    pub armor: MaterialSpec,
    pub hull_slope_deg: f32,
    pub speed: f32,
    pub preferred_range: f32,
    pub ciws_intercept: f32,
    pub fire_cooldown: f32,
    pub dwell_seconds: f32,
    pub emp_stun_seconds: f32,
    pub weapons: Vec<WeaponSpec>,
}

impl LabShip {
    pub fn alive(&self) -> bool {
        self.hull_hp > 0.0
    }

    pub fn shield_frac(&self) -> f32 {
        if self.shield.max_integrity > 0.0 {
            (self.shield.integrity / self.shield.max_integrity).clamp(0.0, 1.0)
        } else {
            0.0
        }
    }

    pub fn hull_frac(&self) -> f32 {
        if self.max_hull_hp > 0.0 {
            (self.hull_hp / self.max_hull_hp).clamp(0.0, 1.0)
        } else {
            0.0
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ProjectileKind {
    SwarmMissile,
    ArtilleryShell,
    GreatTorpedo,
}

#[derive(Debug, Clone)]
pub struct LabProjectile {
    pub team: FleetTeam,
    pub kind: ProjectileKind,
    pub pos: Vec2,
    pub vel: Vec2,
    pub target_ship_id: u32,
    pub damage: f32,
    pub penetration: f32,
    pub caliber_mm: f32,
    pub armor_hp: f32,
    pub ttl: f32,
    pub curve_phase: f32,
    pub trail: VecDeque<Vec2>,
}

#[derive(Debug, Clone)]
pub struct LabBeam {
    pub team: FleetTeam,
    pub from: Vec2,
    pub to: Vec2,
    pub mist_attenuated: bool,
    pub intensity: f32,
    pub ttl: f32,
}

#[derive(Debug, Clone)]
pub struct LabSquadron {
    pub team: FleetTeam,
    pub pos: Vec2,
    pub target_ship_id: u32,
    pub craft_alive: u32,
    pub craft_kind: StrikeCraftKind,
    pub ttl: f32,
}

#[derive(Debug, Clone)]
pub struct LabFlakBurst {
    pub pos: Vec2,
    pub radius: f32,
    pub ttl: f32,
    pub is_era_or_hit: bool,
}

#[derive(Debug, Clone)]
pub struct MistCloud {
    pub pos: Vec2,
    pub radius: f32,
    pub ttl: f32,
}

pub struct FleetBattleSandbox {
    pub config: BalanceConfig,
    pub roster: Vec<ShipDoctrineSpec>,
    pub red_doctrine_idx: usize,
    pub blue_doctrine_idx: usize,
    pub fleet_size: FleetSize,
    pub red_order: TacticalOrder,
    pub blue_order: TacticalOrder,
    pub seed: u64,
    pub rng: SplitMix64,
    pub paused: bool,
    pub time_scale: f32,
    pub elapsed_sec: f32,
    pub ticks: u64,
    pub ships: Vec<LabShip>,
    pub projectiles: Vec<LabProjectile>,
    pub beams: Vec<LabBeam>,
    pub squadrons: Vec<LabSquadron>,
    pub flak_bursts: Vec<LabFlakBurst>,
    pub mist_clouds: Vec<MistCloud>,
    pub flagship_graph: ShipSubsystemGraph,
    pub flagship_leaks: u32,
    pub flagship_valve_closed: bool,
    pub flagship_repair_progress: f32,
    pub red_kills: u32,
    pub blue_kills: u32,
    pub total_damage_dealt: f64,
    pub event_log: VecDeque<String>,
}

impl FleetBattleSandbox {
    pub fn new() -> Self {
        let config = BalanceConfig::load_from_dir(Path::new("config/balance"))
            .unwrap_or_else(|why| {
                eprintln!("lab: config/balance is not used, the built-in numbers are: {why}");
                BalanceConfig::embedded_default().expect("embedded balance config valid")
            });
        let mut roster = config.ships.doctrine.clone();
        roster.extend(config.ships.class_archetype.clone());
        let blue_idx = if roster.len() > 2 { 2 } else { 0 };
        let mut sim = Self {
            config,
            roster,
            red_doctrine_idx: 0,
            blue_doctrine_idx: blue_idx,
            fleet_size: FleetSize::Skirmish3v3,
            red_order: TacticalOrder::BroadsideOrbit,
            blue_order: TacticalOrder::FocusFire,
            seed: 2026_1219,
            rng: SplitMix64::new(2026_1219),
            paused: false,
            time_scale: 1.0,
            elapsed_sec: 0.0,
            ticks: 0,
            ships: Vec::new(),
            projectiles: Vec::new(),
            beams: Vec::new(),
            squadrons: Vec::new(),
            flak_bursts: Vec::new(),
            mist_clouds: Vec::new(),
            flagship_graph: ShipSubsystemGraph::canonical_cruiser(1, EmpireId::Solaric),
            flagship_leaks: 0,
            flagship_valve_closed: false,
            flagship_repair_progress: 1.0,
            red_kills: 0,
            blue_kills: 0,
            total_damage_dealt: 0.0,
            event_log: VecDeque::with_capacity(MAX_LOG_LINES),
        };
        sim.reset();
        sim
    }

    pub fn log(&mut self, msg: impl Into<String>) {
        if self.event_log.len() >= MAX_LOG_LINES {
            self.event_log.pop_front();
        }
        self.event_log.push_back(msg.into());
    }

    pub fn reset(&mut self) {
        self.rng = SplitMix64::new(self.seed);
        self.elapsed_sec = 0.0;
        self.ticks = 0;
        self.ships.clear();
        self.projectiles.clear();
        self.beams.clear();
        self.squadrons.clear();
        self.flak_bursts.clear();
        self.mist_clouds.clear();
        self.flagship_graph = ShipSubsystemGraph::canonical_cruiser(1, EmpireId::Solaric);
        self.flagship_leaks = 0;
        self.flagship_valve_closed = false;
        self.flagship_repair_progress = 1.0;
        self.red_kills = 0;
        self.blue_kills = 0;
        self.total_damage_dealt = 0.0;
        self.event_log.clear();

        let count = self.fleet_size.ships_per_side();
        let red_spec = self.roster[self.red_doctrine_idx.min(self.roster.len().saturating_sub(1))].clone();
        let blue_spec = self.roster[self.blue_doctrine_idx.min(self.roster.len().saturating_sub(1))].clone();

        let mut next_id = 1u32;
        for i in 0..count {
            let offset_y = (i as f32 - (count as f32 - 1.0) * 0.5) * 85.0;
            let ship = self.spawn_ship(next_id, FleetTeam::Red, &red_spec, Vec2::new(-240.0, offset_y), 0.0);
            self.ships.push(ship);
            next_id += 1;
        }
        for i in 0..count {
            let offset_y = (i as f32 - (count as f32 - 1.0) * 0.5) * 85.0;
            let ship = self.spawn_ship(next_id, FleetTeam::Blue, &blue_spec, Vec2::new(240.0, offset_y), std::f32::consts::PI);
            self.ships.push(ship);
            next_id += 1;
        }
        self.log(format!(
            "Battle reset ({}): {} vs {}",
            self.fleet_size.label(),
            red_spec.name,
            blue_spec.name
        ));
    }

    fn spawn_ship(
        &self,
        id: u32,
        team: FleetTeam,
        spec: &ShipDoctrineSpec,
        pos: Vec2,
        heading: f32,
    ) -> LabShip {
        let armor = self
            .config
            .materials
            .material
            .iter()
            .find(|m| m.key == spec.armor_material)
            .cloned()
            .unwrap_or_else(|| self.config.materials.material[0].clone());
        let shield_spec = self
            .config
            .shields
            .shield_type
            .iter()
            .find(|s| s.key == spec.shield_type)
            .cloned()
            .unwrap_or_else(|| self.config.shields.shield_type[0].clone());
        let mut weapons: Vec<WeaponSpec> = spec
            .weapons
            .iter()
            .filter_map(|wid| self.config.weapons.weapon.iter().find(|w| &w.id == wid).cloned())
            .collect();
        if weapons.is_empty() {
            weapons.push(self.config.weapons.weapon[0].clone());
        }
        let shield = ShieldVolume::new_typed(
            id as u64,
            Vec3::ZERO,
            12.0,
            spec.shield_hp.max(1.0),
            spec.shield_regen_per_sec.max(1.0),
            &shield_spec,
            &self.config.shields.rules,
        );
        let radius = match spec.ship_class.as_str() {
            "strike_craft" => 7.0,
            "destroyer" => 11.0,
            "cruiser" => 15.0,
            "carrier" => 18.0,
            "battleship" => 21.0,
            "leviathan" => 27.0,
            _ => 14.0,
        };
        LabShip {
            id,
            team,
            name: format!("{} #{}", spec.name, id),
            ship_class: spec.ship_class.clone(),
            empire: spec.empire.clone(),
            pos,
            vel: Vec2::ZERO,
            heading,
            radius,
            hull_hp: spec.hull_hp.max(100.0),
            max_hull_hp: spec.hull_hp.max(100.0),
            shield,
            shield_spec,
            armor,
            hull_slope_deg: spec.hull_slope_deg,
            speed: spec.speed.clamp(8.0, 90.0),
            preferred_range: spec.preferred_range.clamp(90.0, 420.0),
            ciws_intercept: spec.ciws_intercept.clamp(0.0, 0.95),
            fire_cooldown: 0.4 + (id as f32) * 0.12,
            dwell_seconds: 0.0,
            emp_stun_seconds: 0.0,
            weapons,
        }
    }

    pub fn trigger_spore_mist(&mut self) {
        self.mist_clouds.push(MistCloud {
            pos: Vec2::new(0.0, (self.rng.next_f32() - 0.5) * 120.0),
            radius: 135.0,
            ttl: 18.0,
        });
        if self.mist_clouds.len() > 6 {
            self.mist_clouds.remove(0);
        }
        self.log("Deployed Spore/Steam Mist curtain (-70% beam scatter)");
    }

    pub fn trigger_carrier_strike_wing(&mut self, team: FleetTeam) {
        let Some(origin) = self.ships.iter().find(|s| s.team == team && s.alive()).map(|s| s.pos) else {
            return;
        };
        let Some(target) = self.ships.iter().find(|s| s.team != team && s.alive()).map(|s| s.id) else {
            return;
        };
        if self.squadrons.len() >= MAX_SQUADRONS {
            self.squadrons.remove(0);
        }
        self.squadrons.push(LabSquadron {
            team,
            pos: origin,
            target_ship_id: target,
            craft_alive: 6,
            craft_kind: StrikeCraftKind::TorpedoBomber,
            ttl: 16.0,
        });
        self.log(format!("{:?} launched 6x Carrier Torpedo Bombers!", team));
    }

    pub fn trigger_great_torpedo(&mut self, team: FleetTeam) {
        let Some((origin, target_id, target_pos)) = self
            .ships
            .iter()
            .find(|s| s.team == team && s.alive())
            .and_then(|src| {
                self.ships
                    .iter()
                    .find(|t| t.team != team && t.alive())
                    .map(|t| (src.pos, t.id, t.pos))
            })
        else {
            return;
        };
        let dir = (target_pos - origin).normalize_or_zero();
        if self.projectiles.len() >= MAX_PROJECTILES {
            self.projectiles.remove(0);
        }
        self.projectiles.push(LabProjectile {
            team,
            kind: ProjectileKind::GreatTorpedo,
            pos: origin + dir * 20.0,
            vel: dir * 68.0,
            target_ship_id: target_id,
            damage: 2400.0,
            penetration: 340.0,
            caliber_mm: 2000.0,
            armor_hp: 950.0,
            ttl: 14.0,
            curve_phase: 0.0,
            trail: VecDeque::with_capacity(24),
        });
        self.log(format!("{:?} fired 2000mm Great Siege Torpedo!", team));
    }

    pub fn trigger_flagship_pipe_breach(&mut self) {
        let mut vfx = Vec::new();
        let report = self
            .flagship_graph
            .apply_localized_hit(Vec3::new(2.0, 0.0, 0.0), 3.0, 45.0, 0.0, &mut vfx);
        self.flagship_leaks = report.active_leaks;
        let intact = self.flagship_graph.nodes.iter().filter(|n| n.hp >= n.max_hp).count() as f32;
        let total = self.flagship_graph.nodes.len().max(1) as f32;
        self.flagship_repair_progress = (intact / total).clamp(0.0, 1.0);
        self.log(format!(
            "Flagship Pipe Breach: {} leaks, {} turrets offline",
            report.active_leaks, report.turrets_disconnected
        ));
    }

    pub fn trigger_flagship_isolation_valve(&mut self) {
        self.flagship_valve_closed = !self.flagship_valve_closed;
        let _ = self.flagship_graph.set_isolation_valve(1, self.flagship_valve_closed);
        self.flagship_leaks = self
            .flagship_graph
            .nodes
            .iter()
            .filter(|n| n.leaking)
            .count() as u32;
        self.log(format!(
            "Flagship Isolation Valve {} (active leaks: {})",
            if self.flagship_valve_closed { "CLOSED" } else { "OPEN" },
            self.flagship_leaks
        ));
    }

    pub fn trigger_flagship_drydock_repair(&mut self) {
        let mut vfx = Vec::new();
        let rep = self.flagship_graph.step_blueprint_drydock_repair(12, &mut vfx);
        self.flagship_repair_progress = rep.progress_fraction;
        self.flagship_leaks = self
            .flagship_graph
            .nodes
            .iter()
            .filter(|n| n.leaking)
            .count() as u32;
        self.log(format!(
            "Drydock Blueprint Weld: {:.0}% complete ({} nodes restored)",
            rep.progress_fraction * 100.0,
            rep.nodes_repaired
        ));
    }

    pub fn step(&mut self, dt_raw: f32) {
        if !dt_raw.is_finite() || dt_raw <= 0.0 {
            return;
        }
        let dt = dt_raw.clamp(0.001, 0.05);
        self.ticks += 1;
        self.elapsed_sec += dt;

        // 1. Decay clouds, beams, and flak bursts
        for cloud in &mut self.mist_clouds {
            cloud.ttl -= dt;
        }
        self.mist_clouds.retain(|c| c.ttl > 0.0);

        for b in &mut self.beams {
            b.ttl -= dt;
        }
        self.beams.retain(|b| b.ttl > 0.0);

        for f in &mut self.flak_bursts {
            f.ttl -= dt;
            f.radius += 18.0 * dt;
        }
        self.flak_bursts.retain(|f| f.ttl > 0.0);

        // 2. Move ships & regenerate shields
        let snapshots: Vec<(u32, FleetTeam, Vec2, bool)> = self
            .ships
            .iter()
            .map(|s| (s.id, s.team, s.pos, s.alive()))
            .collect();

        for ship in &mut self.ships {
            if !ship.alive() {
                continue;
            }
            ship.shield.step(dt);
            ship.emp_stun_seconds = (ship.emp_stun_seconds - dt).max(0.0);
            ship.fire_cooldown = (ship.fire_cooldown - dt).max(0.0);

            let order = match ship.team {
                FleetTeam::Red => self.red_order,
                FleetTeam::Blue => self.blue_order,
            };

            let target_pos = snapshots
                .iter()
                .filter(|(_, t, _, alive)| *t != ship.team && *alive)
                .min_by(|a, b| {
                    let da = a.2.distance_squared(ship.pos);
                    let db = b.2.distance_squared(ship.pos);
                    da.total_cmp(&db)
                })
                .map(|(_, _, p, _)| *p);

            if let Some(tp) = target_pos {
                let to_target = tp - ship.pos;
                let dist = to_target.length().max(1.0);
                let dir = to_target / dist;
                let tangent = Vec2::new(-dir.y, dir.x);
                let desired_vel = match order {
                    TacticalOrder::BroadsideOrbit => {
                        let radial_err = ((dist - ship.preferred_range) / 80.0).clamp(-1.0, 1.0);
                        (dir * radial_err * 0.65 + tangent * 0.85).normalize_or_zero() * ship.speed
                    }
                    TacticalOrder::FocusFire => {
                        let radial_err = ((dist - ship.preferred_range * 0.82) / 60.0).clamp(-1.0, 1.0);
                        (dir * radial_err + tangent * 0.35).normalize_or_zero() * ship.speed
                    }
                    TacticalOrder::AaScreen => (tangent * 0.7 - dir * 0.25).normalize_or_zero() * (ship.speed * 0.75),
                    TacticalOrder::EmpCapture => (dir * 0.9 + tangent * 0.4).normalize_or_zero() * ship.speed,
                    TacticalOrder::Retreat => (-dir).normalize_or_zero() * ship.speed,
                };
                let speed_scale = if ship.emp_stun_seconds > 0.0 { 0.35 } else { 1.0 };
                ship.vel = ship.vel.lerp(desired_vel * speed_scale, (2.2 * dt).clamp(0.0, 1.0));
                ship.pos += ship.vel * dt;
                ship.pos.x = ship.pos.x.clamp(-520.0, 520.0);
                ship.pos.y = ship.pos.y.clamp(-340.0, 340.0);
                if ship.vel.length_squared() > 0.5 {
                    ship.heading = ship.vel.y.atan2(ship.vel.x);
                }
            }
        }

        // 3. Fire weapons (beams, swarm missiles, artillery shells)
        let mut pending_beams: Vec<(usize, usize, f32, bool)> = Vec::new();
        let ship_count = self.ships.len();
        for i in 0..ship_count {
            if !self.ships[i].alive() || self.ships[i].fire_cooldown > 0.0 {
                continue;
            }
            let team = self.ships[i].team;
            let pos = self.ships[i].pos;
            let order = match team {
                FleetTeam::Red => self.red_order,
                FleetTeam::Blue => self.blue_order,
            };

            let target_idx = (0..ship_count)
                .filter(|&j| self.ships[j].team != team && self.ships[j].alive())
                .min_by(|&a, &b| match order {
                    TacticalOrder::FocusFire => self.ships[a].hull_hp.total_cmp(&self.ships[b].hull_hp),
                    _ => self.ships[a]
                        .pos
                        .distance_squared(pos)
                        .total_cmp(&self.ships[b].pos.distance_squared(pos)),
                });
            let Some(t_idx) = target_idx else { continue };
            let target_id = self.ships[t_idx].id;
            let target_pos = self.ships[t_idx].pos;
            let dist = pos.distance(target_pos);
            let weapon = self.ships[i].weapons[0].clone();
            let stun_mult = if self.ships[i].emp_stun_seconds > 0.0 { 0.4 } else { 1.0 };

            if weapon.kind.contains("beam") || weapon.kind.contains("arcane") {
                self.ships[i].dwell_seconds = (self.ships[i].dwell_seconds + 0.45).min(3.5);
                let mist_density = self.mist_density_along_segment(pos, target_pos);
                let bc = evaluate_beam_counterplay(BeamCounterplayInput {
                    base_dps: weapon.dps * stun_mult,
                    distance_m: dist,
                    optimal_focal_range_m: weapon.range.max(120.0),
                    mist_density,
                    continuous_dwell_seconds: self.ships[i].dwell_seconds,
                    impact_angle_deg: self.ships[t_idx].hull_slope_deg,
                    surface_reflectivity: self.ships[t_idx].armor.beam_reflectivity,
                });
                pending_beams.push((i, t_idx, bc.effective_dps * 0.45, mist_density > 0.2));
                self.ships[i].fire_cooldown = 0.45;
            } else if weapon.kind.contains("missile") || weapon.kind.contains("torp") {
                let dir = (target_pos - pos).normalize_or_zero();
                let perp = Vec2::new(-dir.y, dir.x);
                let phase = (self.rng.next_f32() - 0.5) * 2.4;
                if self.projectiles.len() < MAX_PROJECTILES {
                    self.projectiles.push(LabProjectile {
                        team,
                        kind: ProjectileKind::SwarmMissile,
                        pos: pos + perp * phase * 6.0,
                        vel: (dir * 0.8 + perp * phase * 0.55).normalize_or_zero() * 145.0,
                        target_ship_id: target_id,
                        damage: weapon.dps * 0.85 * stun_mult,
                        penetration: weapon.penetration,
                        caliber_mm: weapon.caliber_mm.max(120.0),
                        armor_hp: 25.0,
                        ttl: 6.5,
                        curve_phase: phase,
                        trail: VecDeque::with_capacity(14),
                    });
                }
                self.ships[i].fire_cooldown = 0.72;
            } else {
                let dir = (target_pos - pos).normalize_or_zero();
                if self.projectiles.len() < MAX_PROJECTILES {
                    self.projectiles.push(LabProjectile {
                        team,
                        kind: ProjectileKind::ArtilleryShell,
                        pos: pos + dir * (self.ships[i].radius + 4.0),
                        vel: dir * 240.0,
                        target_ship_id: target_id,
                        damage: weapon.dps * 0.95 * stun_mult,
                        penetration: weapon.penetration,
                        caliber_mm: weapon.caliber_mm.max(200.0),
                        armor_hp: 40.0,
                        ttl: 4.5,
                        curve_phase: 0.0,
                        trail: VecDeque::with_capacity(8),
                    });
                }
                self.ships[i].fire_cooldown = 0.80;
            }
        }

        for (src_idx, dst_idx, dmg, misted) in pending_beams {
            let from = self.ships[src_idx].pos;
            let to = self.ships[dst_idx].pos;
            let team = self.ships[src_idx].team;
            if self.beams.len() >= MAX_BEAMS {
                self.beams.remove(0);
            }
            self.beams.push(LabBeam {
                team,
                from,
                to,
                mist_attenuated: misted,
                intensity: if misted { 0.35 } else { 1.0 },
                ttl: 0.32,
            });
            self.apply_ship_damage(dst_idx, DamageKind::EnergyBeam, 0.0, 120.0, dmg);
        }

        // 4. Advance projectiles & resolve impacts + CIWS interception
        let mut hits: Vec<(usize, DamageKind, f32, f32, f32, Vec2)> = Vec::new();
        let mut new_bursts: Vec<LabFlakBurst> = Vec::new();
        let ship_positions: Vec<(u32, Vec2, f32, f32, bool)> = self
            .ships
            .iter()
            .map(|s| (s.id, s.pos, s.radius, s.ciws_intercept, s.alive()))
            .collect();
        let torp_spec = self
            .config
            .munitions
            .torpedo
            .iter()
            .find(|t| t.id == 3)
            .cloned();

        for p in &mut self.projectiles {
            p.ttl -= dt;
            if p.trail.len() >= 14 {
                p.trail.pop_front();
            }
            p.trail.push_back(p.pos);

            if let Some((idx, (_, tpos, trad, tciws, alive))) = ship_positions
                .iter()
                .enumerate()
                .find(|(_, (id, _, _, _, _))| *id == p.target_ship_id)
            {
                if *alive {
                    let to_t = *tpos - p.pos;
                    let dist = to_t.length().max(0.1);
                    let dir = to_t / dist;
                    match p.kind {
                        ProjectileKind::SwarmMissile => {
                            let speed = p.vel.length().max(120.0);
                            let steer = (dir * speed - p.vel) * (4.2 * dt).clamp(0.0, 1.0);
                            p.vel = (p.vel + steer).normalize_or_zero() * speed;
                        }
                        ProjectileKind::GreatTorpedo => {
                            let speed = 72.0;
                            p.vel = p.vel.lerp(dir * speed, (1.8 * dt).clamp(0.0, 1.0));
                            // CIWS attrition on armored torpedo inside 110m
                            if dist < 110.0 {
                                if let Some(ref spec) = torp_spec {
                                    let res = evaluate_torpedo_intercept(
                                        spec,
                                        p.armor_hp,
                                        320.0 * (*tciws + 0.25) * dt,
                                        36.0,
                                        dist,
                                    );
                                    p.armor_hp = res.remaining_hp;
                                    if res.status == TorpedoStatus::InterceptedDestroyed {
                                        p.ttl = -1.0;
                                        new_bursts.push(LabFlakBurst {
                                            pos: p.pos,
                                            radius: 14.0,
                                            ttl: 0.45,
                                            is_era_or_hit: false,
                                        });
                                        continue;
                                    }
                                }
                            }
                        }
                        ProjectileKind::ArtilleryShell => {}
                    }
                    p.pos += p.vel * dt;
                    if p.pos.distance(*tpos) <= trad + 6.0 {
                        let dmg_kind = match p.kind {
                            ProjectileKind::SwarmMissile => DamageKind::ExplosiveHe,
                            ProjectileKind::ArtilleryShell => DamageKind::KineticAp,
                            ProjectileKind::GreatTorpedo => DamageKind::ExplosiveHe,
                        };
                        hits.push((idx, dmg_kind, p.caliber_mm, p.penetration, p.damage, p.pos));
                        p.ttl = -1.0;
                    }
                } else {
                    p.pos += p.vel * dt;
                }
            } else {
                p.pos += p.vel * dt;
            }
        }
        self.projectiles.retain(|p| p.ttl > 0.0);

        for (dst_idx, kind, cal, pen, dmg, pos) in hits {
            let attacker_order = if self.ships[dst_idx].team == FleetTeam::Red {
                self.blue_order
            } else {
                self.red_order
            };
            let effective_kind = if attacker_order == TacticalOrder::EmpCapture {
                DamageKind::EmpPulse
            } else {
                kind
            };
            self.apply_ship_damage(dst_idx, effective_kind, cal, pen, dmg);
            new_bursts.push(LabFlakBurst {
                pos,
                radius: 9.0,
                ttl: 0.35,
                is_era_or_hit: true,
            });
        }

        // 5. Advance Carrier Strike Squadrons + Multi-Ring AA Flak
        let mut sq_hits: Vec<(usize, f32, Vec2)> = Vec::new();
        for sq in &mut self.squadrons {
            sq.ttl -= dt;
            if sq.craft_alive == 0 {
                sq.ttl = -1.0;
                continue;
            }
            if let Some((idx, (_, tpos, trad, tciws, alive))) = ship_positions
                .iter()
                .enumerate()
                .find(|(_, (id, _, _, _, _))| *id == sq.target_ship_id)
            {
                if !*alive {
                    sq.ttl = -1.0;
                    continue;
                }
                let to_t = *tpos - sq.pos;
                let dist = to_t.length().max(0.1);
                sq.pos += (to_t / dist) * 105.0 * dt;
                if dist < 170.0 && self.ticks % 8 == 0 {
                    let aa = evaluate_aa_engagement(AaEngagementInput {
                        craft_kind: sq.craft_kind,
                        craft_count: sq.craft_alive,
                        aa_kind: AaWeaponKind::FlakHeVt,
                        range_m: dist,
                        exposure_seconds: 1.6 + *tciws,
                        ecm_jamming: 0.12,
                        defender_radar_range_m: 420.0,
                    });
                    if aa.craft_destroyed > 0 {
                        sq.craft_alive = sq.craft_alive.saturating_sub(aa.craft_destroyed);
                        new_bursts.push(LabFlakBurst {
                            pos: sq.pos,
                            radius: 12.0,
                            ttl: 0.42,
                            is_era_or_hit: false,
                        });
                    }
                }
                if dist <= trad + 14.0 && sq.craft_alive > 0 {
                    sq_hits.push((idx, (sq.craft_alive as f32) * 280.0, sq.pos));
                    sq.ttl = -1.0;
                }
            }
        }
        self.squadrons.retain(|s| s.ttl > 0.0 && s.craft_alive > 0);
        for (dst_idx, dmg, pos) in sq_hits {
            self.apply_ship_damage(dst_idx, DamageKind::ExplosiveHe, 450.0, 220.0, dmg);
            new_bursts.push(LabFlakBurst {
                pos,
                radius: 16.0,
                ttl: 0.50,
                is_era_or_hit: true,
            });
        }

        for b in new_bursts {
            if self.flak_bursts.len() >= MAX_FLAK_BURSTS {
                self.flak_bursts.remove(0);
            }
            self.flak_bursts.push(b);
        }
    }

    fn apply_ship_damage(
        &mut self,
        ship_idx: usize,
        kind: DamageKind,
        caliber_mm: f32,
        penetration: f32,
        raw_damage: f32,
    ) {
        if !raw_damage.is_finite() || raw_damage <= 0.0 || !self.ships[ship_idx].alive() {
            return;
        }
        let ship = &mut self.ships[ship_idx];
        let mut remaining = raw_damage;
        if ship.shield.state == ShieldState::Active && ship.shield.integrity > 0.0 {
            let hit = ship
                .shield
                .absorb_typed_hit(&ship.shield_spec, kind, ship.hull_slope_deg, raw_damage);
            if hit.absorbed && !hit.overloaded {
                remaining = 0.0;
            } else if hit.overloaded {
                remaining = (raw_damage - hit.damage_applied).max(0.0);
            }
        }
        if remaining > 0.0 {
            if kind == DamageKind::EmpPulse {
                ship.emp_stun_seconds = (ship.emp_stun_seconds + 2.5).min(6.0);
            }
            let theta = ship.hull_slope_deg.clamp(0.0, 89.0).to_radians();
            let incoming_dir = Vec3::new(theta.sin(), 0.0, -theta.cos());
            let res = evaluate_armor_impact(
                &ship.armor,
                ArmorImpactInput {
                    damage_kind: kind,
                    incoming_dir,
                    surface_normal: Vec3::Z,
                    caliber_mm,
                    penetration,
                    raw_damage: remaining,
                    plate: ArmorPlateState::full_pristine(),
                    is_tandem: false,
                },
            );
            let total = (res.hull_damage + res.penetrating_damage + res.spall_damage).max(0.0);
            ship.hull_hp = (ship.hull_hp - total).max(0.0);
            self.total_damage_dealt += total as f64;
            if ship.hull_hp <= 0.0 {
                match ship.team {
                    FleetTeam::Red => self.blue_kills += 1,
                    FleetTeam::Blue => self.red_kills += 1,
                }
                let sunk_name = ship.name.clone();
                self.log(format!("{} destroyed!", sunk_name));
            }
        }
    }

    fn mist_density_along_segment(&self, a: Vec2, b: Vec2) -> f32 {
        let ab = b - a;
        let len_sq = ab.length_squared().max(1.0);
        let mut max_density = 0.0_f32;
        for c in &self.mist_clouds {
            let t = ((c.pos - a).dot(ab) / len_sq).clamp(0.0, 1.0);
            let closest = a + ab * t;
            let d = closest.distance(c.pos);
            if d < c.radius {
                let local = (1.0 - d / c.radius).clamp(0.25, 1.0);
                max_density = max_density.max(local);
            }
        }
        max_density
    }

    pub fn team_totals(&self, team: FleetTeam) -> (usize, f32, f32, f32, f32) {
        let mut alive = 0usize;
        let mut hull = 0.0;
        let mut max_hull = 0.0;
        let mut shield = 0.0;
        let mut max_shield = 0.0;
        for s in &self.ships {
            if s.team == team {
                if s.alive() {
                    alive += 1;
                }
                hull += s.hull_hp.max(0.0);
                max_hull += s.max_hull_hp.max(1.0);
                shield += s.shield.integrity.max(0.0);
                max_shield += s.shield.max_integrity.max(1.0);
            }
        }
        (alive, hull, max_hull.max(1.0), shield, max_shield.max(1.0))
    }

    pub fn state_hash(&self) -> u64 {
        let mut h = 0xcbf29ce484222325u64;
        for s in &self.ships {
            h ^= s.hull_hp.to_bits() as u64;
            h = h.wrapping_mul(0x100000001b3);
            h ^= s.shield.integrity.to_bits() as u64;
            h = h.wrapping_mul(0x100000001b3);
            h ^= s.pos.x.to_bits() as u64;
            h = h.wrapping_mul(0x100000001b3);
            h ^= s.pos.y.to_bits() as u64;
            h = h.wrapping_mul(0x100000001b3);
        }
        h ^ self.ticks
    }
}

impl Default for FleetBattleSandbox {
    fn default() -> Self {
        Self::new()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn headless_sandbox_smoke_is_deterministic_and_finite() {
        let mut a = FleetBattleSandbox::new();
        let mut b = FleetBattleSandbox::new();
        a.trigger_spore_mist();
        b.trigger_spore_mist();
        a.trigger_carrier_strike_wing(FleetTeam::Red);
        b.trigger_carrier_strike_wing(FleetTeam::Red);
        a.trigger_great_torpedo(FleetTeam::Blue);
        b.trigger_great_torpedo(FleetTeam::Blue);
        a.trigger_flagship_pipe_breach();
        b.trigger_flagship_pipe_breach();
        a.trigger_flagship_isolation_valve();
        b.trigger_flagship_isolation_valve();
        a.trigger_flagship_drydock_repair();
        b.trigger_flagship_drydock_repair();

        for _ in 0..160 {
            a.step(0.05);
            b.step(0.05);
        }

        assert_eq!(a.state_hash(), b.state_hash(), "sandbox must be bit-deterministic");
        assert!(a.total_damage_dealt > 0.0, "fleet battle must deal combat damage");
        for s in &a.ships {
            assert!(s.pos.is_finite() && s.hull_hp.is_finite());
        }
    }
}
