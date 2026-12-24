---
kind: design
area: gameplay
status: current
last_verified: 2026-12-22
---

# Ship Building & Test Labs

## Summary

Building a 48-block warship in Survival should feel like assembling a **Create** train or factory, never like sculpting. This page covers:
- **Create-Native Modular Ship Building** (modules, real SU/fluid plumbing, three frictionless entry paths, and real-time clearance/engineering overlays).
- **Test Lab & Automated Player Journey** (in-game Minecraft Lab UI + standalone Rust `egui` Fleet Sandbox + automated headless sea-trial & Survival `GameTest` journey).

---

## Making Ship Building Feel Like Create Mod

### A. Modules
Guns, wings, engines, sails and armour are [modules](ship-modules.md): a foot, a body that grows and an end, or a plate between two points. The cannon assembly plan tests how a gun is put together by hand.

### B. Every Visible Pipe, Gear & Shaft Works
- **Create Rotational Power (SU / RPM):** Drives **Propeller Pods**, **Turret Traverse Bearings**, **Rotary CIWS Spin-Up**, and **Chain Shell-Hoists**. Higher RPM yields snappier turret tracking and denser CIWS fire at higher SU/heat cost.
- **Create Fluid Plumbing:** **Water, Steam and Cryo Lines** feed breeches and reactors. A severed line visibly leaks, with particles and sound. After some seconds its branch closes itself; cranking the red **Emergency Isolation Valve** (`D-016`) by hand stops the leak at once.

### C. Three Frictionless Entry Paths + Real-Time Engineering HUD
1. **Starter Blueprints & Drydock Slipways:** Drop a free starter Skiff/Destroyer/Cruiser blueprint onto a **Drydock Slipway**, feed materials via hoppers or Create belts, pull the lever, and watch gantry cranes assemble it layer-by-layer. Koldrun yards do the same on rails.
2. **Modular In-Place Refit:** Swap modules in a Drydock. The ship herself [shows what is wrong](ship-modules.md#6-how-the-game-tells-you-what-is-wrong); goggles add the numbers for weight, lift, power and heat.
3. **Scratch Sandbox Engineering:** Symmetry Wands + Create Schematics for bespoke dreadnoughts and flagships.

---


## Test Lab & Automated Ship Journey

- **Tier 1 — In-Game Minecraft "Test Lab" (`/neutron lab`):** Native NeoForge 1.21.1 creative/dev screen (`NeutronLabScreen`, zero external UI mod dependencies) + live telemetry HUD (`NeutronLabHudOverlay`) + **one-click premade demo ships** (*Starter Gunboat Skiff*, a Koldrun flak destroyer, a Solaric cruiser with a borrowed crystal beam, *Drydock Slipway*) and **one-click live scenarios** (*Missile Salvo vs. Shield*, *Carrier vs. AA Flak*, *Pipe Breach → Valve → Drydock Repair*).
- **Tier 2 — Standalone Rust Fleet Battle Sandbox (`just render-lab`, `egui` + `wgpu`):** Native desktop app directly atop `neutron-sim` (`egui` immediate-mode UI over real-time tactical fleet battles). Supports all 8 empire doctrines & 6 ship classes, AI fleet orders, time scale (`0.25×–8×`), live triggers (pollen mist, siege torpedo, carrier wing, pipe breach), and runs that repeat exactly. Replaying a seed of the arena is not built yet.
- **Automated Ship Journey & Regression Harness:**
  1. `just ship-trial` — A quick check of the ships in `ships.toml`, without Minecraft.
  2. `just mod-gametest` — Tests on a real Minecraft server without a screen. One of them builds demo ships and runs lab scenarios such as a pipe breach and its repair. No player plays it.
