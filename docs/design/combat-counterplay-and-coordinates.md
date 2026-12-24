---
kind: design
area: gameplay
status: current
last_verified: 2026-12-24
---

# Weapon Play, Counterplay & Ship-Local vs. Global Coordinates

Reference for **all 9 weapon classes**, **beam and shell interception mechanics**, and the **Ship-Local (`SubLevel`) ↔ Global World (`Overworld`) coordinate boundary** on moving Create: Aeronautics / Sable warships. Implemented deterministically in `sim/neutron-sim/src/fire_control.rs`, `armor.rs`, `shield.rs`, `torpedo.rs`, `carrier.rs`, `lag_comp.rs`, and `ship_graph.rs`.

---

## 1. Beam & Shell Interception Mechanics

### A. Continuous Beam Interception & Counterplay (`fire_control.rs#evaluate_beam_counterplay`)
Crystal and particle beams travel as instant rays and cannot be shot down with bullets; counterplay is **optical, thermal, and geometric**:
1. **Refractive Mist / Steam / Pollen Curtains (`mist_density ∈ [0, 1]`):** Venting superheated boiler steam (a Solaric specialty) or pollen mist from Fernelis (the forest fae) scatters incident beam energy by up to **`-70%`**.
2. **Thermal Dwell Ramp & Hull Rolling:** Sustained focus on one hull spot ramps damage from **`1.0× → 1.85×`** over `3.0 s`; actively rolling or yawing the craft resets thermal dwell back to `1.0×`.
3. **Oblique Reflection & Prism Shields:** Angling **Crystal-Ceramic** armor plates or **Prism Refractor Shields** at `≥ 42°` reflects up to **`85%`** of beam power harmlessly away.
4. **Focal Range Falloff:** Beyond `optimal_focal_range_m`, beam intensity drops smoothly by inverse-square attenuation ($1 / r^2$, floor `0.12×`).

### B. Ballistic Shell Interception & Counterplay (`fire_control.rs`, `armor.rs`)
1. **Active Mid-Air Interception (Heavy Slow Siege Shells Only):** High-tier **Point-Defense Prism Beams** and **Radar-Timed Flak** can shoot down slow, bus-sized siege shells (**`≥ 300mm`, `≤ 240 m/s`**) mid-flight — reducing a direct citadel strike to a **`25%`** distant airburst. Small fast shells and **hyper-velocity railguns (`> 260 m/s`)** cannot be intercepted mid-air.
2. **Evasive Break of Quartic Lead:** Changing course, pitch, or roll during `2–6 s` shell flight breaks the attacker's quartic ballistic lead solution (`solve_ballistic_intercept`).
3. **ECM / Chaff Dispersion:** Electronic jamming and Fernelis pollen chaff degrade radar lock quality (`0.10..1.0`), widening angular dispersion up to `3.0°`.
4. **Layered Armor Triangularity:** Angled **Runic-Steel** (`45°` bilge) and **Kinetic Deflector Shields** ricochet grazing AP; outer **ERA tiles / Quarter-Plates** pre-detonate APHE/HE fuses before the citadel (`-48%` AP / `-58%` blast / `-70%` spall); **Honey-Composite** bulkheads soak internal spall; thin hulls suffer only `35%` over-penetration against heavy APHE whose arming thickness isn't met.
5. **Turn the thick front to the enemy (planned):** sloped plates on a turret turn with it, and each shot meets them at their [true angle at that moment](ship-modules.md#turrets-with-sloped-plates).

### C. Ramming

Ships that meet damage each other (D-071). So far only ships on [our own engine](architecture.md#target-stack) do, and no shield takes part.

- **First, in small steps:** where two hulls touch, blocks break. Large pieces of wreckage that tear off come later.

---

## 2. Complete Play & Counterplay Matrix (All 9 Weapon Classes)

| Weapon Class | Play (Strength & Tactical Role) | Active Counterplay (Pilot / Crew) | Passive / Ship-Build Counterplay |
|---|---|---|---|
| **1. Heavy Naval Cannons (`203–800mm` AP / APHE / HE)** | Citadel-cracking alpha strikes, caliber overmatch, plunging fire | Evasive roll/turn in flight; **PD Prism / Flak mid-air intercept** on `≥300mm, ≤240 m/s`; ECM/chaff | Sloped **Runic-Steel**, **Kinetic Deflector Shield**, outer **ERA / Quarter-Plates**, **Honey-Composite** spall liner |
| **2. Railguns & Particle Accelerators (`> 260 m/s`)** | Near-instant velocity; un-interceptable mid-air; punches ERA | Break enemy **Radar Lock** (ECM/stealth); target enemy capacitor banks | Thick spaced **Runic-Steel + Kinetic Deflector**; thin hulls trigger `35%` APHE over-penetration |
| **3. Continuous Crystal & Particle Beams** | Instant hitscan; **`1.0× → 1.85×`** thermal dwell over `3 s` | Pop **Boiler Steam / Pollen Mist (`-70%`)**; **roll hull** to reset dwell; pull past focal range | **Prism Refractor Shield**, **Ablative Crystal-Ceramic** (`≥ 42°` oblique reflection) |
| **4. Swarm Missiles (such as Rack Missiles)** | Multi-lock ripple salvos, lofting/splitting arcs, saturates weak PD | **Quad Rotary CIWS**, **127mm HE-VT Close-Fuse Flak**, **ABM Counter-Missiles**, flares, high-G dodge | **Blast Dampener Shield**, overlapping multi-ring CIWS arcs |
| **5. Crystal Energy Missiles (such as Starlings)** | High-G curving arcs draining shields & leaving thermal clouds | **PD Prism Lasers**, **EMP Arc-Flak**, **Crystal Chaff** decoying crystal seekers | **Prism Refractor** + **Blast Dampener** zoned shields, Crystal-Ceramic cladding |
| **6. Armored Sky-Torpedoes (`300–2000mm`, siege and boarding)** | Heavy armored nose (`35–480 HP` — shrugs off light CIWS); citadel-kill or delivers Exo-Armor boarders | Focus **127mm HE-VT / Beehive Flak / Interceptors**; turn outside low-G turn cone; repel boarders in `1×2` halls | **Honey-Composite** `45°` bilge torpedo blister, compartmentalized bulkheads, **Blast Dampener** |
| **7. Sky-Carrier Strike Wings** | Standoff multi-vector torpedo/lance strikes outside main-gun range | **CAP Interceptors**, **SAM Pods**, **HE-VT Flak**, **Honey-Web Flak** (`-50%` evasion), **EMP Arc-Flak** | Dedicated **AA Destroyer (`DD`)** screen + dorsal rotary CIWS crowns |
| **8. EMP Launchers / Seekers / Canisters** | **`2.2–2.6×`** shield overload; stuns unhardened radars, controls & drives | Destroy/jam EMP platform; fall back to **local manual gun/valve overrides** (`L57`) | **Faraday Aegis Ward**, **Faraday Copper-Weave** inner cages, **Koldrun rune-struck gear trains** |
| **9. Rotary Autocannons & Flak (`CIWS / HE-VT`)** | Shreds fighters, missiles, skiffs, and exposed exterior utility runs | Out-range with standoff beams/cannons; bounce light rounds on Runic-Steel belts | Keep critical trunks inside **`InternalOnly` / `Hybrid`** chases + red **IsolationValves** on exterior pipes |

---

## 3. Ship-Local (`SubLevel`) vs. Global World Coordinate Architecture

Flying Create: Aeronautics / Sable warships pitch, roll, yaw, and cruise continuously across the Overworld. Stormkeel **never** mixes raw world block lookups with ship interiors — every system belongs strictly to one of two frames bridged by each ship's rigid-body transform `T_ship = (pos_world, quat_rot, vel_world, ang_vel)`:

| Frame | Coordinate Convention | What Lives Here | Why It Never Breaks in Flight |
|---|---|---|---|
| **Ship-Local (`SubLevel`)** | Integer Minecraft voxel grid `(x, y, z)` anchored to the ship (`+X` bow→stern, `+Y` port→stbd, `+Z` up from Deck 0) | All hull & armor blocks, 5-deck interior rooms, **Rust CSP 3D A\* pipes/shafts/conduits**, 3-fetcher crane sweeps, aft barbette chain shell-hoists, `ship_graph.rs` subsystem topology, `2-byte/voxel` armor durability/ERA cache, zoned shield ellipsoids, turret mounts, `D-016` walk-up valves/levers | Anchored 1:1 to `sub_level_id`: cranes, hoisted shells, crew corridors, fluid sloshing tanks, and shields never slide, clip, or trail behind moving craft under banking or network latency (`D-008`, `D-019`). |
| **Global World (`Overworld`)** | Continuous `f32`/`f64` world coordinates | Unattached entities traveling between ships/terrain: ballistic shells, swarm missiles, armored torpedoes, carrier strike squadrons, radar LOS checks, mist clouds, inter-ship beam rays | Independent of any single ship's orientation; supports multi-ship fleet battles and terrain occlusion seamlessly. |

### The Per-Tick Transform Bridge (`20 Hz` Batched JNI + `SubLevelAdapter`)
1. **Firing (`Local → Global`):** Muzzle origin and bore vector transform via `p_world = T_ship * p_local`, inheriting full ship velocity (`v_shell = v_ship + R_ship * v_muzzle`), while recoil impulse & torque (`r_local × F_recoil`) feed directly back into the host Sable rigid body.
2. **Hit & Raycast (`Global → Local`):** When a world-space projectile, missile, or beam enters a target ship's bounding sphere, Rust transforms the ray into the target's local frame (`ray_local = T_ship⁻¹ * ray_world`), using the 16-tick **`PoseHistoryRing`** (**hard-capped at `200 ms` / 4 ticks** in `lag_comp.rs` for fair multiplayer lag compensation without world rollback).
3. **Local SIMD 3D-DDA Resolution:** Rust steps the transformed ray straight through the target's integer local `2-byte/voxel` armor cache (`armor.rs`) to compute true 3D impact angle $\theta$, ricochet vs. ERA vs. penetration, and localized `ship_graph.rs` subsystem disconnects — with **zero per-block JNI callbacks** and identical physics whether docked at a floating city or banking `25°` mid-battle.
