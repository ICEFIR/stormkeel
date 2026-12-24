---
kind: design
area: gameplay
status: draft
last_verified: 2026-12-22
---

# Balance, Headless Simulation & Iteration

## Summary

Balance is a fast, deterministic loop: data files (`config/balance/*.toml`), two headless Rust harnesses (`just sim-arena`, `just sim-econ-soak`) and agent battles. Sweeps find outliers and exploits in seconds; agent captains find what plays badly. Feel and fun are judged by people from MVP 1.0 on (D-020).

## 1. Data-Driven Balance Specs (`config/balance/`)

The balance numbers stand in seven checked TOML files. The command-line tools read them from the folder. The mod uses the copy that was built into the native library, so a change reaches the game only after `just sim-build`:
- `config/balance/factions.toml` — the single source for the names, empires, ranks, roles, towns and ties (kind, start number, reason) of the 12 blocs and 5 minor factions, the [crafts and ship limits](craft-numbers.md) of each empire, plus the Strain numbers. Strain in the file still runs `0–1`; the design scale is the bible's 0–5. A world keeps the town names, markets, trade routes, starting relations and ley-strain numbers it began with in its save, so changes to them reach new worlds only.
- `config/balance/economy.toml` — 10 commodities, base Credit prices, city production/consumption rates, tariffs, crew wages, Shipyard costs, upkeep, war and Great Works, and Hour 0→100 Credit progression targets.
- `config/balance/weapons.toml` — Koldrun multi-barrel and `800mm` guns, Solaric Rack Missiles and railguns, Ilora Starling missiles and crystal beams, EMP pods of the Raskeel outlaws, dedicated **AA batteries** (`CIWS`, `127mm HE-VT Flak`, `Radar SAM`), and **Carrier Strike Wings** (`Torpedo Bombers`, `Crystal-Lance Interceptors`, `Steam-Gyro Bombers`).
- `config/balance/materials.toml` — 7 hull/armor materials (`light_timber_brass`, `solid_runic_steel`, `spaced_honey_composite`, `ablative_crystal_ceramic`, `faraday_copper_weave`, `imperial_composite_plate`, `dressed_stone`) with mass, sloping/ricochet, overmatch, and resistance matrices.
- `config/balance/shields.toml` — how shields wait, recharge, fade and break, what a projector gives, and 5 crystal-tuned Energy Field types (`balanced_hex`, `kinetic_deflector`, `prism_refractor`, `blast_dampener`, `faraday_ward`).
- `config/balance/munitions.toml` — 9 modular cannon shell types (AP, APHE Base-Fuse, Sabot, HE, HE-VT Close-Fuse, HESH/Honey-Gel, Timed Flak, EMP Canister, Crystal Plasma), 5 missile warhead/flight profiles (including Tandem Bunker-Busters and ABMs), and 6 armored sky-torpedo classes (`300mm` → `2000mm` siege, boarding, magma-drill, rift).
- `config/balance/drives.toml` — makes of thruster, lift core, steering jet, rudder and fin, and the power an automatic control takes by generation ([ship control](ship-control.md)).
- `config/balance/ships.toml` — 8 cost-normalized `65k Cr` cruiser-tier doctrines (including Escort Sky-Carriers & AA Flak Destroyer screens) plus 6 explicit **Class-Tiered TTK Benchmarks** (`Strike Craft` → `Destroyer` → `Cruiser` → `Sky-Carrier` → `Battleship` → `Flagship`).

## 2. Two Headless Rust Simulation Harnesses

### A. Combat Balance Arena (`just sim-arena`)
Runs deterministic, cost-normalized round-robin fleet battles across seeded Monte Carlo runs using `neutron-sim` combat solvers (hex-shield overload/recharge, armor penetration, CIWS missile interception, pollen chaff soft-kill, EMP disruption, heat, and `FleetUnit` range maneuvering):
- **It cannot judge a retreat.** Its ships are under fire from the first shot to the last, and a shield recharges only after 3 seconds without a hit. So in the arena no shield that holds ever recharges, and every `shield_hp` carries that loss (rule and reason at the top of `ships.toml`). What it is worth to break off and come back is not measured yet.
- **Open: a flagship's shield is too weak for a flagship's gun.** A projector gives `600`, and one shell of 800 mm does about `1,560`, so a single hit breaks it. It is meant to stand a few such hits. Until then every such hit also looks like the worst case, because it takes all of the shield.
- **Intransitive Diversity Gate:** No single doctrine wins more than `68%` or less than `30%` overall across equal-Credit matchups (`arena_targets` in `ships.toml`).
- **Class-Tiered Time-to-Kill (TTK) Hierarchy Gate:** Enforces monotonic class survivability so strike craft and escorts die swiftly while capital flagships anchor epic fleet battles:
  - **Strike Craft (`6×` Planes vs AA Picket):** `4–14s`
  - **Destroyer (`DD` vs Cruiser):** `20–42s`
  - **Cruiser (`CA` vs Cruiser):** `45–78s`
  - **Sky-Carrier (`CV` caught unescorted vs Cruiser):** `50–90s` (high strike punch, lighter armor than Cruisers/Battleships)
  - **Battleship (`BB` vs Cruiser):** `95–155s`
- **EMP-Capture Triangularity Gate:** EMP-capture doctrines earn `1.45×–2.45×` net profit per sortie vs. blind kinetic obliteration, balanced by higher close-range hull damage taken.
- **Outliers:** the report names a seed for a matchup with an unusual length, as a hint. To repeat the fights, run the whole sweep again with the same settings.

### B. 100-Hour Macro Economy & Empire War Soak (`just sim-econ-soak`)
Ticks the full 3-altitude geopolitical world (`politics.rs`, `economy.rs`, `world_graph.rs`) — named empire capitals and minor hubs, vertical trade corridors, off-screen convoys, raids, war-sink military consumption, and 5 synthetic player bot profiles (*TraderBot*, *CreateFactoryBot*, *EmpBountyBot*, *CorsairPirateBot*, *FleetAdmiralBot*) for `100+` virtual hours in `< 3` seconds:
- **Faucet / Sink Ratio:** Verifies consumable ammo/missiles, honey and coolant use, Shipyard builds, crew wages, tariffs, flagship upkeep and war costs prevent Credit hyperinflation or deflationary stalls: at most `1.65` earned per Credit spent, tested at `100` and `500` hours with 0 to 4 and with 7 wars. What players notice is in [war and upkeep](war-and-upkeep.md).
- **War keeps demand alive:** Combat losses must keep factories, forges and apiaries buying raw materials. The soak tests this on the average of all cities.
- **Hour 0→100 Milestone Parity:** Validates that trading, Create manufacturing, EMP bounties, piracy, and fleet command reach three Credit milestones in time: `corvette` (escort) at `4–22 h`, `cruiser` at `14–50 h` and `dreadnought` at `38–98 h` (`soak_targets` in `economy.toml`). Skiff and flagship have a price but no checked time. Tested with 0 to 4 and with 7 starting wars.
- **Great Works keep peace worth it:** with fewer than three wars towns hand out [building work](war-and-upkeep.md#when-there-is-peace-great-works) (`[great_works]` in `economy.toml`). Measured with seeds 1, 7, 42, 1337 and 90210, hour of the first dreadnought:

  | Starting wars | Trader, without and with Great Works and relief | Factory owner, the same |
  |---|---|---|
  | None | `105–111`, `89–94` | `99`, `93` |
  | One | `91–102`, `79–85` | `97`, `91–92` |
  | Two | `76–80`, `60–69` | `93–95`, `87–89` |
  | Three (shipped, relief only) | `69–78`, `69–78` | `90–93`, `90–92` |

- **Fighters earn less in peace than with three wars,** on average over these five seeds. It is no law for a single world: privateers live from chance, and with seed 6 one saved about `0.1` million Credits more in peace.
- **Every town has its own Strain.** It starts at `0.28`, climbs, and comes to rest at a level that depends on the kind of town: mines `0.78`, other towns `0.35`, fae `0.20` (`[harmonic_strain]` in `factions.toml`). The world's Strain is the average. The drill crisis follows Kragmound alone and begins at `0.55`, after about `167` hours if nobody helps. It starts a war then and a second after about `222` hours, even if a world began with none. With `relief_step = 0` the economy is exactly as it was when the whole world had one Strain. The same resting level for all towns does that only while nobody delivers relief.
- **Relief is measured** with the same five seeds: one captain with `4` deliveries in 24 hours delays the crisis to hour `242–267`, a group with `8` prevents it. A full crowd, eight loads at once without a break, calms Kragmound from the crisis down to `0.41` in about `36` hours. The wars of the crisis go on all the same. Tests hold both, and that nothing changes if nobody helps. The simulated trader brings relief when no building site has work, and saves about `0.1` million Credits more in the shipped world.
- **A narrow margin in very long runs:** after `2,000` hours captains have earned `1.62–1.64` Credits for each one spent, with and without relief. The limit is `1.65`, and no test runs that long.
- **Zero-Arbitrage Fuzzing:** Verifies exact scarcity integration blocks single-station bulk/split and cooperative Allied+Hostile round-trip Credit printing.

## 3. Four-Loop Iteration Cadence

| Loop | Speed | Command / Venue | Purpose |
|---|---|---|---|
| **1. Unit Invariants** | `30–60s` | `just sim-test` | Zero arbitrage, zero `NaN`/panics, bit-deterministic replay hashes |
| **2. Headless Balance Sweep** | `5–30s` | `just sim-arena`, `just sim-econ-soak` | Matchup matrix, TTK, EMP triangularity, 100h economy & milestone curves |
| **3. In-Game "Toy Box" Gym** | `Minutes` | Local Minecraft + Create + Sable world | Pitching-deck `D-016` feel, recoil shudder, audio punch |
| **4. Agent Battles** | `Hours` | One AI captain per ship ([testing-strategy.md](../testing-strategy.md)) | Tactics, counterplay, readability, griefing and exploit hunting. Live SMP playtests start at MVP 1.0 (D-020) |

## 4. Incremental Builds, Caching & Local Disk Hygiene

- **Incremental Reuse:** All Rust crates (`neutron-sim`, `neutron-ffi`, `neutron-render`, `hearthcrag`, `ship-check`) share one `sim/target/` workspace. Debug test runs use `CARGO_INCREMENTAL=1`; release builds automatically wrap with `sccache` when installed on `PATH` (no hardcoded host paths, `D-009`).
- **Bounded Scratch:** Ephemeral gate logs and balance reports live under `.agent-tmp/` (gitignored). Run `just disk-status` to inspect workspace & cache footprints and `just disk-clean-scratch` to prune stale gate logs (`> 7` days) without nuking warm incremental build caches.
