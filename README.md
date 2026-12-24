<div align="center">

<img src="docs/assets/concept/render-wgpu-live-battle.png" alt="A battle in the live simulation: guided missiles, shield domes and a beam" width="100%" />

# STORMKEEL

> So light your fires and lay your keel,\
> and wake the sky with storm and steel.

**Build, crew and fight colossal flying ships. A Create 6.0+ expansion for Minecraft, driven by a deterministic Rust simulation.**

[![CI](https://github.com/ICEFIR/stormkeel/actions/workflows/ci.yml/badge.svg)](https://github.com/ICEFIR/stormkeel/actions/workflows/ci.yml)
![Minecraft 1.21.1](https://img.shields.io/badge/Minecraft-1.21.1%20NeoForge-orange)
![Create 6.0+ & Sable](https://img.shields.io/badge/Create-6.0%2B%20%26%20Aeronautics%20(Sable)-c6953b)
![Rust SIMD Core](https://img.shields.io/badge/Simulation-Rust%20SIMD%20%2B%20Zero--Copy%20JNI-00bcd4)
[![Code: MIT](https://img.shields.io/badge/Code-MIT-blue.svg)](LICENSE)
[![Art: All Rights Reserved](https://img.shields.io/badge/Art-All%20Rights%20Reserved-lightgrey.svg)](LICENSE-ART.md)

</div>

The mod id, packages and commands still use the working name `neutron`.

---

## The world

Glowing **Lift-Veins** hold islands in the sky, grow crystals and feed mountain drills. Three proud empires live off them, and each needs the others:

- **The Solaric Empire:** humans of steam, brass and gunpowder, who win with missiles and numbers.
- **The Koldrun Confederation:** dwarves of deep mountain cities, who strike runes into hot metal and build the heaviest guns and armour.
- **The Ilora Court:** fae and fairies on white floating islands, masters of crystal magic: shields, lift and crystal beams.

And there is an enemy: **the Unlit**.

**Play your people:** start as a human, a dwarf or one of the fae, each with their own beginning, and crew one ship together ([planned](docs/design/world-and-gameloop.md#choose-your-people)).

---

## What you will do

This is the full design; the last part, [where it stands](#where-it-stands), says what works. Details are in the [vision](docs/design/vision.md).

**Create power + simulated fluids → crystal energy → shields, guns, missiles, beams, reactors and personal gear**

- **Shields and EMP.** Panels and bubbles move with the ship, take a finite amount of damage and need time to recover. EMP overloads them and scrambles controls.
- **Missiles and interception.** Multi-lock salvos that loft, split and curve. Small ships dodge; big ships rely on flak, defence beams, counter-missiles, flares and chaff.
- **Modular big guns.** Build barrels segment by segment from `100mm` to `800mm`, one to six per mount and three of the largest. Length, bore, cooling and recoil all matter. Shells are carried, forged aboard or fed by brass rails.
- **Working fluids.** Water, steam and coolant drive engines and cool reactors, lava feeds forges, and sloshing tanks shift the ship's balance.
- **Beams, reactors, Exo-Armor and blueprints.** Route beams through lenses and mirrors, run a reactor, board in a crystal-weave suit, and save whole ships as blueprints.
- **Hands-on controls (D-016).** Slam shells into breeches, crank valves and flip breakers in the world, with no flat menus. Crewmates see every move.
- **A living world.** Mine, trade real cargo, salvage and capture wrecks, take contracts, hire crews, deal with factions and command AI fleets ([full spec](docs/design/world-and-gameloop.md)).

---

## Architecture

```mermaid
flowchart LR
    MC["Minecraft 1.21.1 / NeoForge<br/>Create 6.0+ & Sable Sub-Levels"]
    ADAPT["SubLevelAdapter<br/>Ship-Local Anchoring & Recoil"]
    JNI["Zero-Copy Direct ByteBuffer JNI<br/>Versioned ABI · catch_unwind · NaN Guard"]
    RUST["Rust SIMD Core (neutron-sim)<br/>SoA Missiles · Shields/EMP · Fluids · Cannons · 1-Bit Voxel DDA"]
    NET["4-Tier Per-Player Bandwidth Budget<br/>P0 Critical → P3 Cosmetic Shedding"]

    MC <--> ADAPT
    ADAPT <-->|"1 batched call / tick"| JNI
    JNI <--> RUST
    ADAPT --> NET
```

| Pillar | What it means |
| :--- | :--- |
| **Rust simulation (`sim/`)** | Fluids, heat, missiles, interception, guns, beams and shields run in flat Rust buffers: no JVM garbage-collection pauses and no vanilla `Entity` for missiles. The mod JAR carries the native library of the system it was built on. One JAR for Linux, Windows and macOS is planned. |
| **One batched call per tick (`neutron-ffi`)** | Java and Rust exchange reusable direct `ByteBuffer`s through a versioned ABI. `catch_unwind` and `NaN`/`Inf` guards keep a solver fault from crashing the server. |
| **1-bit voxel cache** | Terrain and hulls are mirrored to Rust as `16×16×16` occupancy masks (512 bytes each), so collision needs no callbacks. |
| **Ships through one adapter** | Create: Aeronautics ships run on **Sable** today, reached only through `SubLevelAdapter`. Our own clean-room Rust ship engine, **Hearthcrag**, is an experiment that will replace it once measured ready (D-019). Ships already fly, collide, break and are saved on it in a separate test mod (`ships/`), where a player can steer a small one; the main mod does not use it yet. |
| **Stable multiplayer** | Deterministic CPU server authority, generational handles, P0–P3 bandwidth budgets, a battle soak (`just sim-soak`), and tests of the netcode parts and the Java ↔ Rust round trip (`just mod-nettest`). A test with many clients at once is planned. `wgpu` is optional and never authoritative. |

---

## Real renders

In the game, the graphics card draws the shields (D-080). Gun shells have models of their own; drydock outlines and simulated shots are still simple lines.

**Shaders.** Stormkeel brings a shader of its own, on by default, with the settings off, light and full (D-090). If you use a shader pack, ours steps aside. We recommend Sildur's Vibrant, which you get from its author: [how to set it up](docs/shader-pack.md).

The picture at the top comes from a second renderer that serves development (D-015): it draws the live simulation in Rust with `wgpu` (`just render-sim`), here a battle with 56 guided missiles.

---

## Textures and models

Generated and checked by `just assets-gen` and `just assets-check` ([details](docs/design/assets-and-models.md)):

| 16×16 texture atlas (8×) | Block models and `.bbmodel` geometry |
| :---: | :---: |
| <img src="docs/assets/concept/texture-atlas-preview.png" alt="16x16 pixel textures for the mod's blocks and items" width="100%" /> | <img src="docs/assets/concept/models-3d-preview.png" alt="Isometric preview of the generated block models" width="100%" /> |

---

## Repository Layout

```text
sim/
  neutron-sim/          # Pure Rust SIMD simulation core (missiles, shields, fluids, cannons, voxel DDA, soak)
  neutron-ffi/          # Zero-copy batched ByteBuffer JNI cdylib with panic/NaN isolation
  neutron-render/       # Standalone Rust wgpu live battle/debug GPU viewer (D-015)
common/                 # Gun, shield and the simulation behind them: one source folder that both mods compile
mod/                    # Minecraft 1.21.1 NeoForge + Create 6.0+ + Sable mod, resources & live JNI/netcode tests
ships/                  # Ships moved by our own engine: a mod of its own without Sable, until it replaces Sable in mod/
assets-src/blockbench/  # Generated Blockbench 4.10 `.bbmodel` mockups of the machines
docs/
  assets/concept/       # Texture atlas & 3D model previews
  design/               # Vision, architecture, ships and assets
  decisions/            # Sequential ADR log (D-001+) & auto-generated index
scripts/                # `docs-check.py`, `generate_assets.py`, `lfs/` + tests
```

---

## Quick Start (Local-First)

Prerequisites: **Rust toolchain (`cargo`)**, **JDK 21**, **Python 3.11+**, and **[`just`](https://github.com/casey/just)** (optional Pillow for regenerating PNGs via `just assets-gen`).

```bash
# Run all local checks except the GameTests (just mod-gametest)
just check

# Regenerate textures, 3D JSON models, Blockbench .bbmodel mockups & previews
just assets-gen

# Run Rust 500-missile x 2,000-tick battle soak & tests of the Java <-> Rust round trip and netcode parts
just sim-soak
just mod-nettest
```

---

## Where it stands

Stormkeel is in early development and nothing is ready to download. What works today:

- **The foundation:** the simulation in Rust, its live bridge to Java, the budget for network messages, and tests on Linux, Windows and macOS.
- **Building blocks:** more than 100 blocks of our own for human, dwarven and fae ships and towns, and still growing ([list](docs/design/assets-and-models.md#building-blocks)).
- **Create and Sable** are wired in: guns, shields and machines ride on flying ships.
- **In the simulation only:** factions, markets, convoys and wars run and are saved with the world, but players see nothing of them yet.

Until MVP 1.0, testing is automated: test suites plus battles between AI captains ([testing strategy](docs/testing-strategy.md), D-020).

---

## Documentation

- [Gameplay vision and systems](docs/design/vision.md)
- [Building your own ship: modules](docs/design/ship-modules.md)
- [Ship control: how our ships fly](docs/design/ship-control.md)
- [Game loop, economy and fleet command](docs/design/world-and-gameloop.md)
- [Technical architecture](docs/design/architecture.md)
- [Assets, models and visual direction](docs/design/assets-and-models.md)
- [Testing strategy](docs/testing-strategy.md)
- [Decisions](docs/decisions/index.md)
- [Docs map](docs/README.md)

## License

- **Code:** [MIT](LICENSE).
- **Models, textures, sounds, story, characters and names:** All Rights Reserved. Videos, streams and mod packs are welcome; [LICENSE-ART.md](LICENSE-ART.md) says what else you may do, and lists the works of others.

What was published before this split stays under the licence it had then.
