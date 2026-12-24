---
kind: rule
area: platform
last_verified: 2026-12-23
---

# Testing strategy

Binding for every change in Stormkeel (D-011). Every test belongs in the cheapest layer that can catch the bug, runs deterministically without wall-clock flakiness.

## The layers, cheapest first

| Layer | Command | Typical time | Proves |
|---|---|---|---|
| 0. Docs & workflow | `just docs-check`, `just workflow-test` | <1s, 1–3 min | Doc caps, frontmatter, links, decision IDs, asset & verifier tooling |
| 1. Rust sim & FFI unit | `just sim-test` | 30–60s | Missile PN guidance, shield/EMP math, viscous fluid/thermal solver, modular cannon scaling, 1-bit voxel DDA, ABI encoding, FFI panic/NaN isolation |
| 2. Rust battle & balance soak | `just sim-soak`, `just sim-arena`, `just sim-econ-soak` | ~10–45s | a large missile battle that stays fast and repeatable, and the other long checks of the Rust code (`sim-soak`); cost-normalized doctrine win-rate/TTK/EMP-triangularity matrix (`sim-arena`); 100h 3-empire economy/inflation/milestone soak (`sim-econ-soak`, [balance-and-simulation.md](design/balance-and-simulation.md)) |
| 3. Java FFI & netcode | `just mod-nettest` | ~2–4s | Live Java ↔ Rust direct `ByteBuffer` JNI round-trip, ABI version check, 4-tier P0–P3 per-player bandwidth budgeting, cosmetic shedding, and prediction after packet loss and rejection |
| 4. NeoForge GameTests | `just mod-gametest` | ~20–45s | Own blocks and recipes, blocks on Create contraptions, Sable sub-level anchoring, the save file, and what a player is sent who joins or respawns near ships |
| 5. Live client / server, scripted | `just run-client` / `just run-server` | minutes | Shields, crystal beam rendering, missile trails, Create: Aeronautics flight & multiplayer feel |
| 6. Eyes on the running game | [the visual check](#looking-at-the-running-game) | minutes for each thing | That every new visual looks right with our own shader and with the recommended pack, and has no faults without either |

`just ships-build` and `just ships-gametest` do the same for the ship module in `ships/`. It is built without Sable: every compile first checks all class paths and fails if a library or file there has the name of Sable or of a known mod built on it (Aeronautics, Simulated). `just ships-build` also compiles `common/`, which both mods share, once by itself: a class there that reaches into a mod or into Sable fails the build. `just ships-two-players` lets two real clients ride one flying ship: one leaves, one loses the connection and returns. It needs about 7 GB and a display, so it runs by hand before a change to riding, network or flight lands.

## Several Minecraft copies at once

`just mod-gametest`, `just run-client` and `just run-server` start through `scripts/minecraft_copy.py` (`--project ships` for the ship module). Gradle compiles one build at a time per checkout. Each copy then takes a snapshot of that build and runs on its own:

- **Own folder.** World, config and logs are in `mod/runs/<port>/game` (`<port>-client` for a client), emptied when the next copy takes that name. Only folders the script made and marked itself are ever deleted. `--from <folder>` starts with a copy of a folder you prepared; a saved player whose gravity is 0 gets the normal one back, and the log says so. `--keep` plays in `mod/run`, the one lasting world of the checkout. GameTests take neither; their world stays in memory and is dropped.
- **Own port.** `MINECRAFT_PORT` or `--port`, else the lowest free one from 25800. No two servers get the same one, in any checkout; a client may share the number of the server it joins. A server finds it in `server.properties`.
- **Own native library.** `-Dneutron.native.dir` points into the snapshot, so a later build never changes a running game.
- **Bounded.** 2 GB of Java heap (3 GB for a client); `MINECRAFT_THREADS` limits the threads. `--jvm=`, `--gradle=` and game arguments after `--` override and extend a run.
- **Proof.** A GameTest run passes only if the game reports that all required tests passed and counts at least as many as there are lines starting with `@GameTest` in the source. When the server has stopped, no static field of ours may still lead to its worlds as far as the look at the end can follow, and the run has to say so ([look at the end](design/architecture.md#lifetimes)). Arguments that could skip compiling or replace the tested mod are refused.
- **Always the same place.** Both modules put their GameTests near the middle of the world. Far out a ship may fall through the ground: in our measurement this began between 8.3 and 8.5 million blocks from the middle, in x or z. The game itself would choose a place within 15 million blocks at random (`GameTestServerMixin`).
- **The land round a test runs.** Every chunk within 64 blocks of a test's room runs from its start to its end (`GameTestInfoMixin`); the game alone wakes only the room. In sleeping land nothing falls, much is not found and a ship is put away, and whether it slept hung on where the test stood, so a new test could break another. A test that goes further out sees to its land itself, mostly with `Awake.land`. One that needs sleeping land goes hundreds of blocks away.
- **A test that fails, fails alone.** After its first failure a test takes no further step of its sequences, and whatever goes wrong in such a step, a null as well, fails only that test (`GameTestSequenceMixin`). The game itself went on with the steps of that tick, so what they built stood in the place of the next test, and any error but a failed check ended the server. What a test hangs into the game or leaves standing it takes back with `Awake.whenOver`, set where it is hung in or built: a later step may never come. Only `whenOver` itself must not go wrong.
- **What a GameTest cannot show: the stop.** The test server ends with it. That the server still saves everything when a ship is lost at that moment (D-081) was tried by hand on 2026-12-23, in a throwaway build: in `ServerStoppingEvent` a ship of one block is assembled and its block set to air. The log must then say that all dimensions are saved. Repeat it when Sable or that code changes.

## Moving parts of ship models

`sim/ship-check` is a developer tool that proves the moving parts of a ship model touch nothing; the mod never contains it. Python scripts build the model and call it through `scripts/ship_parts/clearance.py` (solids in single poses and through whole tables of moves) and `swing_check.py` (every pose in a range of joints, with the smallest gap). `check_motion` also takes parts that change shape, contacts that must happen, and liquid surfaces. They build the program themselves when its sources change. It uses 2 threads unless `SHIP_CHECK_THREADS` says otherwise. What it cannot prove clear is reported. What lies outside its limits (`sim/ship-check/src/limits.rs`), a broken answer or silence beyond `SHIP_CHECK_SECONDS` (900) is an error; no check may read these as clear. Its Rust tests run in `sim-test`, and longer random comparisons with a dense search in `sim-soak`.

## Looking at the running game

Every new visual is looked at in the running game before it counts as finished: ship, hall, machine, effect or character (D-090). No automatic test can say that it looks right.

| Look at it | It must |
|---|---|
| **With our own shader**, the normal case | Look as it is meant to |
| **With the recommended pack** and [our settings](shader-pack.md) | Look good too |
| **Plain**, with neither | Be readable and without faults: nothing black, missing or see-through that should not be |

A player switches [our own shader](design/assets-and-models.md#our-own-shader-and-the-recommended-pack) in the list of mods, under Stormkeel, or in `config/neutron-client.toml`.

**For the author and the reviewer:**

- Near and from 15 blocks away, by day and by night. What moves is looked at while it moves.
- Beside the picture it was made from, where there is one.
- Glass, water, glow and thin parts against the sky and in front of each other. That is where a pack breaks things first.
- Same place and same camera in every row, with one picture each. The review names what was looked at and what was not.
- A fault that a test could catch gets one, at the lowest layer that can see it.

## Agent battles

Until MVP 1.0 no layer depends on a human player (D-020). Whole battles are tested by agents instead:

- **One agent, one ship.** Each agent sees only what its crew could see and gives orders a captain could give. It never reads simulation internals.
- **The battle waits for its captains.** The simulation pauses while agents decide, so results depend on choices and not on response time.
- **Every order is recorded.** The seed and the order log replay the battle exactly, without any agent.
- **Reports need proof.** Each complaint names the replay and the tick. A repeated fault becomes a regression test at the lowest layer that catches it.
- **Agents do not measure fun.** They find what is broken, unfair, confusing or ignored. No report may claim the game feels good.

## Nothing is left behind

`RawThingsTest` reads our compiled classes and fails when something that must be freed is made outside a [lifetime](design/architecture.md#lifetimes): graphics objects, native memory, threads, looping sounds, handles into Rust, and whatever of ours has a `close()`. It also fails for a plain collection that grows in a static field, in a field of a block entity, entity, level or saved data, or in an object of ours that such a field leads to.

- **It cannot see:** a thing in the wrong lifetime, a wrong way to free it, what Minecraft or a method of ours makes behind an ordinary call, whether a `close()` in the same method is reached on every way out, a list handed over from elsewhere, or a collection in an object that only an event listener or an object of Minecraft holds.
- **Old places** are listed with their reasons in `old_places_*.txt`. `OldPlacesTest` holds their number and a sum over the lines. A place that is mended leaves the list, and the number goes down with it. A higher number, or another sum with the same number, needs a reviewer's agreement in the review record.

## Rules for every test

- **Put new tests at the lowest layer that catches the bug.** Never write a slow GameTest to prove math that belongs in `neutron-sim` (`cargo test`). If a bug escapes to a GameTest or live run, add a regression test at the lowest layer that would have caught it.
- **No wall-clock timing dependence.** Step simulation ticks explicitly (`dt = 0.05`); never use `Thread.sleep` or loose timers to synchronize assertions.
- **Zero-warning tolerance.** Rust `cargo test` and Java `compileJava` must stay warning-free.
- **Deterministic replay invariant.** Any simulation change must keep `just sim-soak` bit-deterministic across repeated runs.

## What runs when

- **While iterating:** Run the narrowest target that owns your change (`just sim-test`, `just mod-nettest`, or a single Cargo/JUnit test).
- **Before every push to `main`:** Run `just check`, plus `just mod-gametest` when world, block or contraption behavior changed. Non-doc changes also need an independent review of every changed line. If something new can be seen, the review asks for [its pictures](#looking-at-the-running-game).
- **On `main` CI (`.github/workflows/ci.yml`):** Fix a red `main` before starting new feature work.
