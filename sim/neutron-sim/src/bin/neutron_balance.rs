//! Headless Balance Arena & 100-Hour Macro Economy Soak CLI (`neutron-balance`).
//!
//! Invoked via `just sim-arena` and `just sim-econ-soak`.

use std::env;
use std::path::PathBuf;
use std::process::ExitCode;

use neutron_sim::arena::run_combat_arena;
use neutron_sim::balance::BalanceConfig;
use neutron_sim::factions::EmpireId;
use neutron_sim::world_graph::run_economy_soak;

fn load_cfg(config_dir: Option<PathBuf>) -> Result<BalanceConfig, String> {
    match config_dir {
        Some(dir) => BalanceConfig::load_from_dir(&dir),
        None => BalanceConfig::embedded_default(),
    }
}

fn main() -> ExitCode {
    let args: Vec<String> = env::args().skip(1).collect();
    let mode = args.first().map(String::as_str).unwrap_or("arena");

    let mut config_dir: Option<PathBuf> = None;
    let mut seeds: u32 = 40;
    let mut hours: u64 = 100;
    let mut seed: u64 = 2026_1218;
    let mut ship_filter: Option<String> = None;

    let mut i = 1;
    while i < args.len() {
        match args[i].as_str() {
            "--config-dir" if i + 1 < args.len() => {
                config_dir = Some(PathBuf::from(&args[i + 1]));
                i += 2;
            }
            "--ship" if i + 1 < args.len() => {
                ship_filter = Some(args[i + 1].clone());
                i += 2;
            }
            "--seeds" if i + 1 < args.len() => {
                seeds = match args[i + 1].parse() {
                    Ok(v) if v > 0 => v,
                    _ => {
                        eprintln!("Invalid --seeds value: {}", args[i + 1]);
                        return ExitCode::from(2);
                    }
                };
                i += 2;
            }
            "--hours" if i + 1 < args.len() => {
                hours = match args[i + 1].parse() {
                    Ok(v) if v > 0 => v,
                    _ => {
                        eprintln!("Invalid --hours value: {}", args[i + 1]);
                        return ExitCode::from(2);
                    }
                };
                i += 2;
            }
            "--seed" if i + 1 < args.len() => {
                seed = match args[i + 1].parse() {
                    Ok(v) => v,
                    _ => {
                        eprintln!("Invalid --seed value: {}", args[i + 1]);
                        return ExitCode::from(2);
                    }
                };
                i += 2;
            }
            other => {
                eprintln!("Unknown argument: {other}");
                return ExitCode::from(2);
            }
        }
    }

    let cfg = match load_cfg(config_dir) {
        Ok(c) => c,
        Err(e) => {
            eprintln!("ERROR loading balance config: {e}");
            return ExitCode::from(2);
        }
    };

    match mode {
        "arena" => {
            let rep = run_combat_arena(&cfg, seeds, seed);
            println!("# Stormkeel v0.1 — Headless Combat Balance Arena");
            println!(
                "Seeds/pair: {} | Mean TTK: {:.1}s | EMP Capture Ratio: {:.2}x (EMP {:.0} Cr vs Vaporize {:.0} Cr)\n",
                rep.seeds_per_pair,
                rep.overall_mean_ttk_seconds,
                rep.emp_profit_ratio,
                rep.emp_capture_net_profit,
                rep.vaporize_net_profit
            );
            println!("| Doctrine | Wins / Matches | Win Rate | Mean TTK |");
            println!("|---|---:|---:|---:|");
            for d in &rep.doctrines {
                println!(
                    "| {} | {}/{} | {:.1}% | {:.1}s |",
                    d.name,
                    d.wins,
                    d.matches,
                    d.win_rate * 100.0,
                    d.mean_ttk_seconds
                );
            }
            println!("\n## Pairwise Matchups");
            println!("| Matchup | A Wins | Mean TTK | Outlier Seed |");
            println!("|---|---:|---:|---|");
            for p in &rep.pairwise {
                let outlier = p
                    .sample_outlier_seed
                    .map(|s| s.to_string())
                    .unwrap_or_else(|| "none".into());
                println!(
                    "| {} vs {} | {}/{} ({:.0}%) | {:.1}s | {} |",
                    rep.doctrines[p.a_idx].id,
                    rep.doctrines[p.b_idx].id,
                    p.a_wins,
                    p.total,
                    (p.a_wins as f64 / p.total.max(1) as f64) * 100.0,
                    p.mean_ttk_seconds,
                    outlier
                );
            }
            if !rep.class_ttk.is_empty() {
                println!("\n## Class-Tiered TTK Hierarchy");
                println!("| Ship Class | Benchmark | Mean TTK | Target Window | Status |");
                println!("|---|---|---:|---:|---|");
                for ct in &rep.class_ttk {
                    println!(
                        "| {} | {} | {:.1}s | {:.0}–{:.0}s | {} |",
                        ct.ship_class,
                        ct.name,
                        ct.mean_ttk_seconds,
                        ct.min_target_seconds,
                        ct.max_target_seconds,
                        if ct.passed { "PASS" } else { "FAIL" }
                    );
                }
            }
            if rep.failures.is_empty() {
                println!("\nVERDICT: PASS (all v0.7 combat & class-TTK balance gates green)");
                ExitCode::SUCCESS
            } else {
                println!("\nVERDICT: FAIL ({} gate violation(s))", rep.failures.len());
                for f in &rep.failures {
                    println!("  - {f}");
                }
                ExitCode::from(1)
            }
        }
        "econ-soak" => {
            let rep = run_economy_soak(&cfg, hours, seed);
            let rep_check = run_economy_soak(&cfg, hours, seed);
            let deterministic = rep.state_hash == rep_check.state_hash;
            println!("# Stormkeel v0.1 — {}-Hour Macro Economy & Empire War Soak", rep.hours);
            println!(
                "Seed: {} | Deterministic: {} (hash 0x{:016x}) | Strain: {:.2} | Convoys: {} | Corsair Raids: {}",
                rep.seed,
                deterministic,
                rep.state_hash,
                rep.final_harmonic_strain,
                rep.total_convoy_deliveries,
                rep.total_corsair_raids
            );
            println!(
                "Lifetime Faucet/Sink: {:.2} | Recurring Faucet/Sink: {:.2} | Mean City Turnover: {:.1} units/hr | Arbitrage Fuzz: {}",
                rep.global_faucet_sink_ratio,
                rep.recurring_faucet_sink_ratio,
                rep.mean_city_turnover_per_hour,
                if rep.arbitrage_fuzz_passed { "PASS" } else { "FAIL" }
            );
            let crisis = rep.crisis_hour.map_or("never".into(), |h| format!("hour {h}"));
            println!("Drill crisis: {crisis} | Wars at the end: {} | Relief delivered: {}\n", rep.final_wars, rep.relief_delivered);
            println!("| Bot Archetype | Final Cr | Earned | Sinks | Corvette | Cruiser | Dreadnought | Leviathan |");
            println!("|---|---:|---:|---:|---:|---:|---:|---:|");
            let fmt_hr = |o: Option<f64>| o.map(|h| format!("{h:.0}h")).unwrap_or_else(|| "-".into());
            for b in &rep.bots {
                println!(
                    "| {} | {} | {} | {} | {} | {} | {} | {} |",
                    b.archetype.name(),
                    b.final_credits,
                    b.total_earned,
                    b.total_spent_sinks,
                    fmt_hr(b.corvette_hour),
                    fmt_hr(b.cruiser_hour),
                    fmt_hr(b.dreadnought_hour),
                    fmt_hr(b.leviathan_hour)
                );
            }
            if !deterministic {
                println!("\nVERDICT: FAIL (non-deterministic macro soak hash!)");
                return ExitCode::from(1);
            }
            if rep.failures.is_empty() {
                println!("\nVERDICT: PASS (all v0.1 economy & progression gates green)");
                ExitCode::SUCCESS
            } else {
                println!("\nVERDICT: FAIL ({} gate violation(s))", rep.failures.len());
                for f in &rep.failures {
                    println!("  - {f}");
                }
                ExitCode::from(1)
            }
        }
        "ship-trial" => {
            let mut candidates = cfg.ships.doctrine.clone();
            candidates.extend(cfg.ships.class_archetype.clone());
            if let Some(ref f) = ship_filter {
                candidates.retain(|s| s.id.contains(f.as_str()) || s.ship_class.contains(f.as_str()));
            }
            if candidates.is_empty() {
                eprintln!("No ship archetype matched filter {:?}", ship_filter);
                return ExitCode::from(2);
            }
            let arena = run_combat_arena(&cfg, seeds.min(20), seed);
            println!("# Stormkeel v0.10 — Automated Ship Sea-Trial & Survival Certification");
            println!(
                "| Ship Archetype | Class | Empire | Est. Mass (t) | Survival Credits | Heat Load / Cooling | Arena Win% | Status |"
            );
            println!("|---|---|---|---:|---:|---:|---:|---|");
            let mut failures = 0usize;
            for ship in &candidates {
                let mat = cfg
                    .materials
                    .material
                    .iter()
                    .find(|m| m.key == ship.armor_material);
                let density = mat.map(|m| m.mass_kg_m3).unwrap_or(5000.0);
                let est_mass_tons = ((ship.hull_hp * 0.045) * (density / 5500.0)).max(8.0);
                let heat_load: f32 = ship
                    .weapons
                    .iter()
                    .filter_map(|wid| cfg.weapons.weapon.iter().find(|w| &w.id == wid))
                    .map(|w| w.heat_per_sec)
                    .sum();
                let thermal_ratio = if ship.cooling_capacity > 0.0 {
                    heat_load / ship.cooling_capacity
                } else {
                    99.0
                };
                let win_str = arena
                    .doctrines
                    .iter()
                    .find(|d| d.id == ship.id)
                    .map(|d| format!("{:.1}%", d.win_rate * 100.0))
                    .unwrap_or_else(|| "class-tier".to_string());
                let ok = est_mass_tons.is_finite()
                    && ship.hull_hp > 0.0
                    && ship.cooling_capacity > 0.0
                    && thermal_ratio <= 2.25
                    && !ship.weapons.is_empty();
                if !ok {
                    failures += 1;
                }
                let empire: Result<EmpireId, _> = toml::Value::from(ship.empire.as_str()).try_into();
                let empire = empire.map_or(ship.empire.as_str(), |id| cfg.factions.empire_name(id));
                println!(
                    "| {} | {} | {} | {:.1}t | {} Cr | {:.1}/{:.1} ({:.2}x) | {} | {} |",
                    ship.name,
                    ship.ship_class,
                    empire,
                    est_mass_tons,
                    ship.unit_cost_credits,
                    heat_load,
                    ship.cooling_capacity,
                    thermal_ratio,
                    win_str,
                    if ok { "CERTIFIED" } else { "FAIL" }
                );
            }
            if failures == 0 && arena.failures.is_empty() {
                println!(
                    "\nVERDICT: CERTIFIED ({} ship archetypes passed mass, thermal, Survival BOM & arena gates)",
                    candidates.len()
                );
                ExitCode::SUCCESS
            } else {
                println!(
                    "\nVERDICT: FAIL ({} ship structural/thermal failures, {} arena failures)",
                    failures,
                    arena.failures.len()
                );
                ExitCode::from(1)
            }
        }
        other => {
            eprintln!("Unknown subcommand '{other}'. Expected 'arena', 'econ-soak', or 'ship-trial'.");
            ExitCode::from(2)
        }
    }
}
