# Stormkeel — Agent Guide

Binding for every contributor and coding agent in this repository; linked docs hold the detail.
Decisions: [docs/decisions](docs/decisions/index.md). Doc caps and frontmatter: `config/docs-check.toml`.

Read [vision.md](docs/design/vision.md) (gameplay pillars and systems) and [architecture.md](docs/design/architecture.md) (Rust SIMD simulation, JNI/FFI boundary, Sable integration, asset pipeline) before changing code.

## Never

- **No third-party ship engines, no copied ones.** Our own Rust ship engine, Hearthcrag, is the target; never add Valkyrien Skies, and never read, decompile or copy Sable's source for it. Gameplay code reaches ships only through the sub-level adapter, so Sable works until ours replaces it · D-019.
- **No JVM hot-loop simulation or vanilla missile entities.** Never put fluid, thermal, missile/interception, beam-raycast, ballistic, or shield-field solvers on the JVM heap, and never spawn vanilla Minecraft `Entity` objects for missile salvos; all high-frequency simulation lives in Rust SoA buffers (`neutron-sim`) with zero per-tick JNI allocations · D-002, D-007.
- **No panics across FFI.** Every `neutron-ffi` entry point must wrap in `catch_unwind` and sanitize `NaN`/`Inf` outputs so a solver bug never crashes the JVM server · D-008.
- **No non-deterministic server state.** Never depend on client GPU compute for authoritative simulation; CPU SIMD in Rust is the server authority, and GPU compute (`wgpu`) is strictly an optional accelerator/client visual path · D-003.
- **No raw world coordinates across sub-levels.** Never call raw `Level#getBlockState` or world-space raycasts in gameplay code without going through the Sable sub-level adapter so contraptions and flying craft behave identically to terrain · D-019.
- **No shims before release.** Never leave parallel old/new code paths, stopgaps, or "delete later" compatibility layers; delete what a change replaces in the same commit.
- **No agent workspace files.** Agent process rules, skills and infrastructure live outside this repository; never add `.agents/`, `.claude/`, `docs/agents/`, `CLAUDE.md` or `GEMINI.md` here · D-018.

## Core invariants

- **Server authority & multiplayer stability first.** Every shield hit, EMP disruption, missile/interception outcome, fluid/reactor tick, beam hit, and recoil impulse is decided on the server with ship-local anchoring, generational handles, and prioritized per-player bandwidth budgets · D-004, D-008.
- **Local-first builds (farm-ready).** Run all builds and tests locally through `just` recipes; never hardcode host-specific paths · D-009.
- **Zero-copy batched FFI.** Cross the Java ↔ Rust boundary once per tick per world/sim step via reusable direct `ByteBuffer` slabs—never per-block or per-particle JNI calls · D-002. One named exception: explosions at shields · D-062.
- **Cross-platform native parity.** Every native library change must build cleanly for `linux-x86_64`, `linux-aarch64`, `windows-x86_64`, and `macos-aarch64` (and `macos-x86_64` while supported) · D-002.
- **Cheapest tests first.** Put math, fluid, thermal, shield, EMP, and wire-format tests in Rust (`cargo test`), world/block/contraption sync in NeoForge GameTests, and shader/visual checks in live client runs ([testing-strategy.md](docs/testing-strategy.md)).

## Commands

| Task | Command |
|---|---|
| Validate docs, assets & workflow tooling | `just docs-check` / `just assets-check` / `just workflow-test` |
| Generate textures, 3D models & `.bbmodel` | `just assets-gen` |
| Rust sim unit, SIMD & soak tests | `just sim-test` / `just sim-soak` |
| Build native library for host | `just sim-build` |
| Java/NeoForge build, FFI/netcode tests & GameTests | `just mod-build` / `just mod-nettest` / `just mod-gametest` |
| All local checks except the GameTests | `just check` |
| Launch dev client / server | `just run-client` / `just run-server` |
