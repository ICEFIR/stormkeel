//! Deterministic seeded Headless Combat Balance Arena (`just sim-arena`).
//!
//! Runs cost-normalized round-robin fleet battles across all empire doctrines & hybrids,
//! verifying intransitive rock-paper-scissors diversity, TTK pacing (45-180s),
//! and EMP-capture vs blind-vaporization triangularity (Schell Lenses #37, #39, #40).

use glam::Vec3;

use crate::armor::{evaluate_armor_impact, ArmorImpactInput, ArmorPlateState, DamageKind};
use crate::balance::{
    BalanceConfig, MaterialSpec, ShieldTypeSpec, ShipDoctrineSpec, WeaponSpec,
};
use crate::economy::evaluate_salvage_credits;
use crate::fleet::{FleetOrder, FleetUnit, ShipRole};
use crate::politics::SplitMix64;
use crate::shield::{ShieldState, ShieldVolume};

#[derive(Debug, Clone)]
struct CombatShip {
    unit: FleetUnit,
    ship_class: String,
    hull_hp: f32,
    max_hull_hp: f32,
    armor_material: MaterialSpec,
    shield_spec: ShieldTypeSpec,
    hull_slope_deg: f32,
    shield: ShieldVolume,
    ciws_intercept: f32,
    aa_defense: f32,
    chaff_evasion: f32,
    emp_resist: f32,
    heat: f32,
    cooling_capacity: f32,
    emp_charge: f32,
    emp_stun_seconds: f32,
    quench_seconds: f32,
    weapons: Vec<WeaponSpec>,
}

/// Immutable start-of-tick firing snapshot so Fleet A and Fleet B fire simultaneously with zero first-mover bias.
#[derive(Debug, Clone, Copy)]
struct FiringSnapshot {
    operational: bool,
    quenched: bool,
    stun_penalty: f32,
    pos: Vec3,
}

impl CombatShip {
    fn is_operational(&self) -> bool {
        self.hull_hp > 0.0
    }

    fn is_emp_disabled(&self) -> bool {
        self.emp_stun_seconds > 0.0
            && (self.shield.state == ShieldState::OverloadedCooldown
                || self.shield.state == ShieldState::Offline)
    }

    fn firing_snapshot(&self) -> FiringSnapshot {
        FiringSnapshot {
            operational: self.is_operational(),
            quenched: self.quench_seconds > 0.0,
            stun_penalty: if self.emp_stun_seconds > 0.0 { 0.35 } else { 1.0 },
            pos: self.unit.pos,
        }
    }
}

#[derive(Debug, Clone)]
pub struct MatchOutcome {
    pub winner_is_a: bool,
    pub duration_seconds: f32,
    pub seed: u64,
    pub winner_hull_remaining_frac: f32,
    pub loser_hull_intact_frac: f32,
    pub emp_captured: bool,
    pub winner_ammo_cost: f64,
}

#[derive(Debug, Clone)]
pub struct DoctrineSummary {
    pub id: String,
    pub name: String,
    pub wins: u32,
    pub matches: u32,
    pub win_rate: f64,
    pub mean_ttk_seconds: f64,
}

#[derive(Debug, Clone)]
pub struct PairwiseCell {
    pub a_idx: usize,
    pub b_idx: usize,
    pub a_wins: u32,
    pub total: u32,
    pub mean_ttk_seconds: f64,
    pub sample_outlier_seed: Option<u64>,
}

#[derive(Debug, Clone)]
pub struct ClassTtkResult {
    pub ship_class: String,
    pub name: String,
    pub mean_ttk_seconds: f64,
    pub min_target_seconds: f64,
    pub max_target_seconds: f64,
    pub passed: bool,
}

#[derive(Debug, Clone)]
pub struct ArenaReport {
    pub seeds_per_pair: u32,
    pub doctrines: Vec<DoctrineSummary>,
    pub pairwise: Vec<PairwiseCell>,
    pub class_ttk: Vec<ClassTtkResult>,
    pub overall_mean_ttk_seconds: f64,
    pub emp_capture_net_profit: f64,
    pub vaporize_net_profit: f64,
    pub emp_profit_ratio: f64,
    pub failures: Vec<String>,
}

fn build_fleet(
    cfg: &BalanceConfig,
    spec: &ShipDoctrineSpec,
    side_sign: f32,
) -> Vec<CombatShip> {
    let mut fleet = Vec::with_capacity(spec.unit_count_per_budget as usize);
    let weapons: Vec<WeaponSpec> = spec
        .weapons
        .iter()
        .filter_map(|id| cfg.find_weapon(id).cloned())
        .collect();

    let armor_material = cfg
        .find_material(&spec.armor_material)
        .expect("validated doctrine must reference existing material")
        .clone();
    let shield_spec = cfg
        .find_shield_type(&spec.shield_type)
        .expect("validated doctrine must reference existing shield_type")
        .clone();

    for i in 0..spec.unit_count_per_budget {
        let offset_z = ((i as f32) - (spec.unit_count_per_budget as f32 - 1.0) * 0.5) * 28.0;
        let start_pos = Vec3::new(side_sign * 180.0, 150.0, offset_z);
        let shield = if spec.shield_hp > 0.0 {
            let mut s = ShieldVolume::new_typed(
                (i + 1) as u64,
                Vec3::ZERO,
                10.0,
                spec.shield_hp,
                spec.shield_regen_per_sec,
                &shield_spec,
                &cfg.shields.rules,
            );
            s.overload_cooldown = 7.0;
            s
        } else {
            let mut s = ShieldVolume::new((i + 1) as u64, Vec3::ZERO, 10.0, 1.0);
            s.integrity = 0.0;
            s.recharge_per_sec = 0.0;
            s.state = ShieldState::Offline;
            s
        };

        let role = if spec.unit_count_per_budget > 1 {
            ShipRole::EscortCorvette
        } else {
            ShipRole::Dreadnought
        };

        let weapon_aa_bonus: f32 = weapons
            .iter()
            .map(|w| w.aa_rating * 0.28)
            .sum();
        let aa_defense = (spec.ciws_intercept * 0.55 + weapon_aa_bonus).clamp(0.05, 0.90);

        fleet.push(CombatShip {
            unit: FleetUnit {
                sub_level_id: (i + 1) as u64,
                role,
                order: FleetOrder::BroadsideOrbit,
                pos: start_pos,
                vel: Vec3::ZERO,
                max_speed: spec.speed,
                preferred_range: spec.preferred_range,
                formation_offset: Vec3::ZERO,
            },
            ship_class: spec.ship_class.clone(),
            hull_hp: spec.hull_hp,
            max_hull_hp: spec.hull_hp,
            armor_material: armor_material.clone(),
            shield_spec: shield_spec.clone(),
            hull_slope_deg: spec.hull_slope_deg.clamp(0.0, 75.0),
            shield,
            ciws_intercept: spec.ciws_intercept.clamp(0.0, 0.85),
            aa_defense,
            chaff_evasion: spec.chaff_evasion.clamp(0.0, 0.70),
            emp_resist: spec.emp_resist.clamp(0.0, 0.80),
            heat: 0.0,
            cooling_capacity: spec.cooling_capacity.max(4.0),
            emp_charge: 0.0,
            emp_stun_seconds: 0.0,
            quench_seconds: 0.0,
            weapons: weapons.clone(),
        });
    }
    fleet
}

/// Simulate one deterministic 4 Hz (`dt = 0.25s`) fleet battle between two equal-budget doctrines.
/// Both sides resolve firing from start-of-tick snapshots so there is zero first-mover bias.
pub fn simulate_match(
    cfg: &BalanceConfig,
    spec_a: &ShipDoctrineSpec,
    spec_b: &ShipDoctrineSpec,
    seed: u64,
) -> MatchOutcome {
    let mut rng_a = SplitMix64::new(seed ^ 0x517c_c1b7_2722_0a95);
    let mut rng_b = SplitMix64::new(seed ^ 0x9e37_79b9_7f4a_7c15);
    let mut fleet_a = build_fleet(cfg, spec_a, -1.0);
    let mut fleet_b = build_fleet(cfg, spec_b, 1.0);

    let dt = 0.25_f32;
    let max_seconds = 360.0_f32;
    let max_steps = (max_seconds / dt) as u32;
    let mut ammo_cost_a = 0.0_f64;
    let mut ammo_cost_b = 0.0_f64;

    let mut elapsed = 0.0_f32;

    for _step in 0..max_steps {
        elapsed += dt;

        let center_a = fleet_centroid(&fleet_a);
        let center_b = fleet_centroid(&fleet_b);

        step_fleet_kinematics(&mut fleet_a, center_b, dt);
        step_fleet_kinematics(&mut fleet_b, center_a, dt);

        // Snapshot both fleets before resolving damage so salvos are strictly simultaneous.
        let snap_a: Vec<FiringSnapshot> = fleet_a.iter().map(CombatShip::firing_snapshot).collect();
        let snap_b: Vec<FiringSnapshot> = fleet_b.iter().map(CombatShip::firing_snapshot).collect();

        ammo_cost_a += fire_salvo(
            &mut fleet_a,
            &snap_a,
            &mut fleet_b,
            spec_a.emp_capture_doctrine,
            dt,
            &mut rng_a,
        );
        ammo_cost_b += fire_salvo(
            &mut fleet_b,
            &snap_b,
            &mut fleet_a,
            spec_b.emp_capture_doctrine,
            dt,
            &mut rng_b,
        );

        let a_alive = fleet_a.iter().any(CombatShip::is_operational);
        let b_alive = fleet_b.iter().any(CombatShip::is_operational);

        let b_captured = spec_a.emp_capture_doctrine
            && b_alive
            && fleet_b
                .iter()
                .filter(|s| s.is_operational())
                .all(|s| s.is_emp_disabled() && s.hull_hp < s.max_hull_hp * 0.50);
        let a_captured = spec_b.emp_capture_doctrine
            && a_alive
            && fleet_a
                .iter()
                .filter(|s| s.is_operational())
                .all(|s| s.is_emp_disabled() && s.hull_hp < s.max_hull_hp * 0.50);

        let a_won = !b_alive || b_captured;
        let b_won = !a_alive || a_captured;

        if a_won || b_won {
            let winner_is_a = if a_won && b_won {
                let fa = fleet_hull_fraction(&fleet_a);
                let fb = fleet_hull_fraction(&fleet_b);
                if (fa - fb).abs() > 1e-4 {
                    fa > fb
                } else {
                    (seed & 1) == 0
                }
            } else {
                a_won
            };
            let emp_captured = if winner_is_a { b_captured } else { a_captured };
            return MatchOutcome {
                winner_is_a,
                duration_seconds: elapsed,
                seed,
                winner_hull_remaining_frac: if winner_is_a {
                    fleet_hull_fraction(&fleet_a)
                } else {
                    fleet_hull_fraction(&fleet_b)
                },
                loser_hull_intact_frac: if winner_is_a {
                    fleet_hull_fraction(&fleet_b)
                } else {
                    fleet_hull_fraction(&fleet_a)
                },
                emp_captured,
                winner_ammo_cost: if winner_is_a { ammo_cost_a } else { ammo_cost_b },
            };
        }
    }

    let frac_a = fleet_hull_fraction(&fleet_a);
    let frac_b = fleet_hull_fraction(&fleet_b);
    let winner_is_a = if (frac_a - frac_b).abs() > 1e-4 {
        frac_a > frac_b
    } else {
        (seed & 1) == 0
    };
    MatchOutcome {
        winner_is_a,
        duration_seconds: max_seconds,
        seed,
        winner_hull_remaining_frac: if winner_is_a { frac_a } else { frac_b },
        loser_hull_intact_frac: if winner_is_a { frac_b } else { frac_a },
        emp_captured: false,
        winner_ammo_cost: if winner_is_a { ammo_cost_a } else { ammo_cost_b },
    }
}

fn fleet_centroid(fleet: &[CombatShip]) -> Vec3 {
    let mut sum = Vec3::ZERO;
    let mut n = 0.0_f32;
    for s in fleet {
        if s.is_operational() {
            sum += s.unit.pos;
            n += 1.0;
        }
    }
    if n > 0.0 {
        sum / n
    } else {
        Vec3::ZERO
    }
}

fn fleet_hull_fraction(fleet: &[CombatShip]) -> f32 {
    let mut cur = 0.0_f32;
    let mut max = 0.0_f32;
    for s in fleet {
        cur += s.hull_hp.max(0.0);
        max += s.max_hull_hp;
    }
    if max > 0.0 {
        (cur / max).clamp(0.0, 1.0)
    } else {
        0.0
    }
}

fn step_fleet_kinematics(fleet: &mut [CombatShip], enemy_center: Vec3, dt: f32) {
    for ship in fleet {
        if !ship.is_operational() {
            continue;
        }
        ship.shield.step(dt);
        ship.emp_stun_seconds = (ship.emp_stun_seconds - dt).max(0.0);
        ship.emp_charge = (ship.emp_charge - 14.0 * dt).max(0.0);
        ship.quench_seconds = (ship.quench_seconds - dt).max(0.0);
        ship.heat = (ship.heat - ship.cooling_capacity * dt).max(0.0);

        let thrust_scale = if ship.emp_stun_seconds > 0.0 { 0.25 } else { 1.0 };
        let desired = ship.unit.compute_desired_velocity(enemy_center) * thrust_scale;
        ship.unit.vel = ship.unit.vel.lerp(desired, (dt * 1.4).min(1.0));
        ship.unit.pos += ship.unit.vel * dt;
    }
}

fn pick_target(defenders: &[CombatShip], hold_fire_for_capture: bool) -> Option<usize> {
    // When capturing via EMP, prioritize living ships that are NOT yet captured (<50% & EMP-disabled)
    // so multi-ship wings cleanly disable all enemies instead of accidentally killing an already-captured ship.
    if hold_fire_for_capture {
        let non_captured = defenders
            .iter()
            .enumerate()
            .filter(|(_, d)| {
                d.is_operational() && !(d.is_emp_disabled() && d.hull_hp < d.max_hull_hp * 0.50)
            })
            .min_by(|(_, a), (_, b)| {
                a.hull_hp
                    .partial_cmp(&b.hull_hp)
                    .unwrap_or(std::cmp::Ordering::Equal)
            })
            .map(|(i, _)| i);
        if non_captured.is_some() {
            return non_captured;
        }
    }
    defenders
        .iter()
        .enumerate()
        .filter(|(_, d)| d.is_operational())
        .min_by(|(_, a), (_, b)| {
            a.hull_hp
                .partial_cmp(&b.hull_hp)
                .unwrap_or(std::cmp::Ordering::Equal)
        })
        .map(|(i, _)| i)
}

fn fire_salvo(
    attackers: &mut [CombatShip],
    snapshots: &[FiringSnapshot],
    defenders: &mut [CombatShip],
    hold_fire_for_capture: bool,
    dt: f32,
    rng: &mut SplitMix64,
) -> f64 {
    let mut total_ammo_cost = 0.0_f64;

    for (atk, snap) in attackers.iter_mut().zip(snapshots.iter()) {
        if !snap.operational || snap.quenched {
            continue;
        }
        for w in &atk.weapons {
            let Some(tidx) = pick_target(defenders, hold_fire_for_capture) else {
                return total_ammo_cost;
            };
            let target = &mut defenders[tidx];
            let dist = snap.pos.distance(target.unit.pos);
            if dist > w.range {
                continue;
            }

            atk.heat += w.heat_per_sec * dt * snap.stun_penalty;
            if atk.heat > atk.cooling_capacity * 6.5 {
                atk.quench_seconds = 3.0;
                break;
            }
            total_ammo_cost +=
                (w.ammo_cost_per_min as f64) * (dt as f64 / 60.0) * (snap.stun_penalty as f64);

            let ciws_block = if w.is_strike_wing {
                (w.interceptable * target.aa_defense * 1.15).clamp(0.0, 0.86)
            } else {
                (w.interceptable * target.ciws_intercept).clamp(0.0, 0.72)
            };
            let evade_block = if w.kind == "beam" {
                target.chaff_evasion * 0.25
            } else if w.aa_rating > 0.0 && target.ship_class == "strike_craft" {
                // Proximity HE-VT Flak & CIWS bypass most plane evasion.
                target.chaff_evasion * 0.20
            } else {
                target.chaff_evasion * 0.65
            };
            let hit_prob = ((1.0 - ciws_block) * (1.0 - evade_block)).clamp(0.14, 0.96);
            let variance = 0.85 + 0.30 * rng.next_f32();
            let aa_vs_plane_mult = if w.aa_rating > 0.0 && target.ship_class == "strike_craft" {
                1.0 + 0.55 * w.aa_rating
            } else {
                1.0
            };
            let raw_dmg = w.dps * dt * hit_prob * variance * snap.stun_penalty * aa_vs_plane_mult;

            let dmg_kind = DamageKind::from_weapon_kind(&w.kind)
                .expect("validated weapon kind must map to DamageKind");
            let maneuver_jitter = -14.0 + 36.0 * rng.next_f32();
            let impact_deg = (target.hull_slope_deg + maneuver_jitter).clamp(5.0, 82.0);

            if target.shield.state == ShieldState::Active && target.shield.integrity > 0.0 {
                // Typed energy field resolution (Golden Kinetic Deflector, Violet Prism Refractor,
                // Amber Blast Dampener, Emerald Faraday Ward, Balanced Hex).
                let scaled_shield_dmg = if dmg_kind == DamageKind::EmpPulse {
                    raw_dmg * (w.shield_mult / 2.5)
                } else {
                    raw_dmg * w.shield_mult
                };
                let _ = target.shield.absorb_typed_hit(
                    &target.shield_spec,
                    dmg_kind,
                    impact_deg,
                    scaled_shield_dmg,
                );
            } else {
                // Real material-based impact angle, ricochet, caliber overmatch & resistance solver!
                let rad = impact_deg.to_radians();
                let incoming_dir = Vec3::new(-rad.cos(), -rad.sin(), 0.0);
                let armor_res = evaluate_armor_impact(
                    &target.armor_material,
                    ArmorImpactInput {
                        incoming_dir,
                        surface_normal: Vec3::X,
                        damage_kind: dmg_kind,
                        caliber_mm: w.caliber_mm,
                        penetration: w.penetration,
                        raw_damage: raw_dmg * w.armor_mult,
                        plate: ArmorPlateState::full_pristine(),
                        is_tandem: false,
                    },
                );
                let capture_throttle =
                    if hold_fire_for_capture && target.hull_hp < target.max_hull_hp * 0.55 {
                        0.30
                    } else {
                        1.0
                    };
                let hull_dmg = armor_res.hull_damage * capture_throttle;
                target.hull_hp = (target.hull_hp - hull_dmg).max(0.0);

                // dt-independent accumulated EMP charge mitigated by both doctrine & material EMP shielding.
                if w.emp_mult > 0.05 {
                    let combined_emp_resist =
                        (target.emp_resist * 0.55 + target.armor_material.emp_resist * 0.45)
                            .clamp(0.0, 0.90);
                    target.emp_charge += raw_dmg * w.emp_mult * (1.0 - combined_emp_resist);
                    if target.emp_charge >= 42.0 {
                        target.emp_charge -= 42.0;
                        target.emp_stun_seconds = (target.emp_stun_seconds + 2.2).min(6.0);
                    }
                }
            }
        }
    }
    total_ammo_cost
}

fn mix_match_seed(base_seed: u64, i: usize, j: usize, s: u32) -> u64 {
    let mut r = SplitMix64::new(
        base_seed
            ^ ((i as u64).wrapping_mul(0x9e37_79b9_7f4a_7c15))
            ^ ((j as u64).wrapping_mul(0xbf58_476d_1ce4_e5b9))
            ^ ((s as u64).wrapping_mul(0x94d0_49bb_1331_11eb)),
    );
    r.next_u64()
}

/// Run the full cost-normalized round-robin doctrine matrix (`just sim-arena`).
/// Alternates side placement across seeds so geometry and RNG are completely symmetric.
pub fn run_combat_arena(cfg: &BalanceConfig, seeds_per_pair: u32, base_seed: u64) -> ArenaReport {
    let docs = &cfg.ships.doctrine;
    let n = docs.len();
    let mut wins = vec![0u32; n];
    let mut matches = vec![0u32; n];
    let mut ttk_sum = vec![0.0_f64; n];
    let mut pairwise = Vec::new();

    let mut total_ttk = 0.0_f64;
    let mut total_matches = 0u64;

    let mut emp_profit_sum = 0.0_f64;
    let mut emp_profit_cnt = 0u64;
    let mut vap_profit_sum = 0.0_f64;
    let mut vap_profit_cnt = 0u64;

    let repair_frac = cfg.economy.sinks.repair_cost_fraction;

    for i in 0..n {
        for j in (i + 1)..n {
            let mut a_wins = 0u32;
            let mut pair_ttk = 0.0_f64;
            let mut outlier_seed = None;

            for s in 0..seeds_per_pair {
                let seed = mix_match_seed(base_seed, i, j, s);
                let swapped = (s & 1) == 1;
                let out = if swapped {
                    simulate_match(cfg, &docs[j], &docs[i], seed)
                } else {
                    simulate_match(cfg, &docs[i], &docs[j], seed)
                };
                let i_won = if swapped { !out.winner_is_a } else { out.winner_is_a };

                matches[i] += 1;
                matches[j] += 1;
                ttk_sum[i] += out.duration_seconds as f64;
                ttk_sum[j] += out.duration_seconds as f64;
                pair_ttk += out.duration_seconds as f64;
                total_ttk += out.duration_seconds as f64;
                total_matches += 1;

                if i_won {
                    wins[i] += 1;
                    a_wins += 1;
                } else {
                    wins[j] += 1;
                }
                if out.duration_seconds < 25.0 || out.duration_seconds > 240.0 {
                    outlier_seed.get_or_insert(seed);
                }

                // Evaluate Triangularity net profit using actual post-battle hull integrity (zero survivorship drop).
                let (winner_spec, loser_spec) = if i_won {
                    (&docs[i], &docs[j])
                } else {
                    (&docs[j], &docs[i])
                };
                let loser_val =
                    loser_spec.unit_cost_credits * (loser_spec.unit_count_per_budget as u64);
                let winner_val =
                    winner_spec.unit_cost_credits * (winner_spec.unit_count_per_budget as u64);
                let base_bounty = (loser_val as f64) * 0.13;
                let intact_frac = out.loser_hull_intact_frac.max(0.16);
                let salvage =
                    evaluate_salvage_credits(loser_val / 8, intact_frac, out.emp_captured) as f64;
                let repair = (winner_val as f64)
                    * (1.0 - out.winner_hull_remaining_frac as f64)
                    * (repair_frac * 0.65);
                let net_profit = base_bounty + salvage - repair - out.winner_ammo_cost;

                if winner_spec.emp_capture_doctrine {
                    emp_profit_sum += net_profit;
                    emp_profit_cnt += 1;
                } else {
                    vap_profit_sum += net_profit;
                    vap_profit_cnt += 1;
                }
            }

            pairwise.push(PairwiseCell {
                a_idx: i,
                b_idx: j,
                a_wins,
                total: seeds_per_pair,
                mean_ttk_seconds: pair_ttk / (seeds_per_pair.max(1) as f64),
                sample_outlier_seed: outlier_seed,
            });
        }
    }

    let targets = &cfg.ships.arena_targets;
    let mut failures = Vec::new();
    let mut doctrines = Vec::with_capacity(n);

    for i in 0..n {
        let wr = (wins[i] as f64) / (matches[i].max(1) as f64);
        let mean_ttk = ttk_sum[i] / (matches[i].max(1) as f64);
        if wr < targets.min_overall_win_rate || wr > targets.max_overall_win_rate {
            failures.push(format!(
                "Doctrine '{}' win rate {:.1}% outside target [{:.0}%, {:.0}%]",
                docs[i].name,
                wr * 100.0,
                targets.min_overall_win_rate * 100.0,
                targets.max_overall_win_rate * 100.0
            ));
        }
        doctrines.push(DoctrineSummary {
            id: docs[i].id.clone(),
            name: docs[i].name.clone(),
            wins: wins[i],
            matches: matches[i],
            win_rate: wr,
            mean_ttk_seconds: mean_ttk,
        });
    }

    let overall_mean_ttk_seconds = total_ttk / (total_matches.max(1) as f64);
    if overall_mean_ttk_seconds < targets.min_mean_ttk_seconds
        || overall_mean_ttk_seconds > targets.max_mean_ttk_seconds
    {
        failures.push(format!(
            "Overall mean TTK {:.1}s outside target [{:.0}s, {:.0}s]",
            overall_mean_ttk_seconds, targets.min_mean_ttk_seconds, targets.max_mean_ttk_seconds
        ));
    }

    let emp_capture_net_profit = if emp_profit_cnt > 0 {
        emp_profit_sum / (emp_profit_cnt as f64)
    } else {
        0.0
    };
    let vaporize_net_profit = if vap_profit_cnt > 0 {
        vap_profit_sum / (vap_profit_cnt as f64)
    } else {
        1.0
    };
    let emp_profit_ratio = if vaporize_net_profit > 0.0 {
        emp_capture_net_profit / vaporize_net_profit
    } else {
        0.0
    };
    if emp_profit_cnt == 0
        || vaporize_net_profit <= 0.0
        || emp_profit_ratio < targets.min_emp_profit_ratio
        || emp_profit_ratio > targets.max_emp_profit_ratio
    {
        failures.push(format!(
            "EMP capture profit ratio {:.2}x (EMP {:.0} vs Vaporize {:.0}) outside target [{:.2}x, {:.2}x]",
            emp_profit_ratio,
            emp_capture_net_profit,
            vaporize_net_profit,
            targets.min_emp_profit_ratio,
            targets.max_emp_profit_ratio
        ));
    }

    // Run Class-Tiered TTK Hierarchy Benchmarks (Strike Craft < DD < CA <= CV < BB < Leviathan).
    // Simulates sustained attacker fire against the benchmark target class to measure true class survivability.
    let mut class_ttk = Vec::new();
    let bench_seeds = seeds_per_pair.clamp(8, 20);
    for (cb_idx, cb) in cfg.ships.class_benchmark.iter().enumerate() {
        let target_spec = cfg
            .find_ship_archetype(&cb.target_archetype)
            .expect("validated class_benchmark target");
        let attacker_spec = cfg
            .find_ship_archetype(&cb.attacker_archetype)
            .expect("validated class_benchmark attacker");
        let mut ttk_acc = 0.0_f64;
        for s in 0..bench_seeds {
            let seed = mix_match_seed(base_seed ^ 0x434c_4153_5354_544b, cb_idx, 99, s);
            ttk_acc += measure_target_ttk(cfg, target_spec, attacker_spec, seed) as f64;
        }
        let mean_ttk = ttk_acc / (bench_seeds as f64);
        let passed = mean_ttk >= cb.min_ttk_seconds && mean_ttk <= cb.max_ttk_seconds;
        if !passed {
            failures.push(format!(
                "Class '{}' ({}) TTK {:.1}s outside target [{:.0}s, {:.0}s]",
                cb.ship_class, cb.name, mean_ttk, cb.min_ttk_seconds, cb.max_ttk_seconds
            ));
        }
        class_ttk.push(ClassTtkResult {
            ship_class: cb.ship_class.clone(),
            name: cb.name.clone(),
            mean_ttk_seconds: mean_ttk,
            min_target_seconds: cb.min_ttk_seconds,
            max_target_seconds: cb.max_ttk_seconds,
            passed,
        });
    }

    ArenaReport {
        seeds_per_pair,
        doctrines,
        pairwise,
        class_ttk,
        overall_mean_ttk_seconds,
        emp_capture_net_profit,
        vaporize_net_profit,
        emp_profit_ratio,
        failures,
    }
}

/// Measure time-to-kill (in seconds) for `attacker_spec` to destroy `target_spec` under sustained
/// engagement at combat range (simulates target survivability without attacker dying early).
fn measure_target_ttk(
    cfg: &BalanceConfig,
    target_spec: &ShipDoctrineSpec,
    attacker_spec: &ShipDoctrineSpec,
    seed: u64,
) -> f32 {
    let mut rng = SplitMix64::new(seed);
    let mut targets = build_fleet(cfg, target_spec, 1.0);
    let mut attackers = build_fleet(cfg, attacker_spec, -1.0);
    // Place fleets right inside optimal engagement range so TTK reflects actual combat lethality.
    let engage_dist = attacker_spec
        .preferred_range
        .min(target_spec.preferred_range)
        .clamp(110.0, 220.0);
    for t in &mut targets {
        t.unit.pos.x = engage_dist * 0.5;
    }
    for a in &mut attackers {
        a.unit.pos.x = -engage_dist * 0.5;
    }

    let dt = 0.25_f32;
    let max_seconds = 360.0_f32;
    let max_steps = (max_seconds / dt) as u32;
    let mut elapsed = 0.0_f32;

    for _ in 0..max_steps {
        elapsed += dt;
        let center_t = fleet_centroid(&targets);
        let center_a = fleet_centroid(&attackers);
        step_fleet_kinematics(&mut targets, center_a, dt);
        step_fleet_kinematics(&mut attackers, center_t, dt);
        let snap_a: Vec<FiringSnapshot> = attackers.iter().map(CombatShip::firing_snapshot).collect();
        let _ = fire_salvo(&mut attackers, &snap_a, &mut targets, false, dt, &mut rng);
        if !targets.iter().any(CombatShip::is_operational) {
            return elapsed;
        }
    }
    max_seconds
}
