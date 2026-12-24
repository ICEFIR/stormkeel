---
kind: design
area: gameplay
status: draft
last_verified: 2026-12-24
---

# Sound, Music & Spatial Audio

## Summary

Sound in Stormkeel is a gameplay system. Every shot, leak, valve, repair and city has its own recognisable sound, driven by the Rust simulation (`neutron-sim`) through the zero-copy `EVT_AUDIO_EMIT` stream. The event bus and sound effects are built; adaptive and arrival music are design.

## Design pillars

- **Sound gives weight.** Breeches, valve wheels, steam leaks and `800mm` guns must sound as heavy as they are.
- **Diagnose by ear.** In smoke, crews find a burst steam line, a leaking tank, an overheating barrel or an EMP arc by its position in the ship. A hit sounds louder the more of the shield it took, so one hears when a shield is nearly gone.
- **Sound rewards.** Closing the red isolation valve cuts off a screaming leak at once. A finished drydock repair ends with a bell or horn.
- **Fleet battles stay clear.** Minecraft has about 247 OpenAL sources. During a 120-missile salvo, Rust merges, staggers, muffles and ranks (`P0–P3`) every cue before it crosses JNI.
- **Rising Strain is audible.** Chimes ring flat, then the wind dies and every sound goes dull.

## 1. How each region sounds

Players should know where they are with their eyes closed. Each region pairs a **2D ambient bed** with **3D landmarks**:

| Region | Height | Ambient bed | Landmarks |
|---|---|---|---|
| **Koldrun Confederation** | `Y = -64..140` | Cavern echo, low rumble, warm forge draft | **Mega-drill** thrum, the double ring of rune hammers, ore wagons clanking on rails, brass horns |
| **Solaric Empire** | `Y = 63..130` | Harbour wind, distant engines, busy yards | Yard bells, press stamps, departure whistles, crackle of caged crystal |
| **Ilora Court** | `Y = 180..320` | Thin high wind, open quiet with a soft shimmer | **Lift-Rings** humming in clear fifths, wind chimes, ringing glass |
| **Minor factions and wilds** | `Y = 64..220` | Forest canopy wind (Fernelis, the forest fae); howling cloud canyons (Raskeel, the outlaws) | Wooden chimes and timber creaks (Fernelis); rattling scrap and sputtering boilers (Raskeel); groaning metal and far-off klaxons (derelicts) |

## 2. Combat, guns and shields

Big weapons sound big through **staged envelopes** and **low-pass filtering over distance**, not through volume.

- **Koldrun heavy guns (`380mm–800mm`):**
  - *Close:* sub-bass breech punch (`40–90 Hz`) → sharp crack → recoil cylinder groan (a wet honey gulp on big Koldrun guns) → casing clatter → 3-second echo.
  - *Distant:* arrives late, at the speed of sound, as muffled rolling thunder.
  - **Near and far are two sounds** for guns from `300mm` on. Up to about `64m` one hears only the near one and from about `120m` only the far one; in between the first goes over into the second. Both start together and come from the same place. The far one is a sound of its own, not the near one made quieter.
- **Ricochet (`weapon.armor_ricochet`):** a metallic *ping* and whine when a grazing shell bounces off angled steel or a Kinetic Deflector.
- **Reactive armour (`weapon.era_detonate`):** a sharp outward snap and brick clatter.
- **Solaric missiles, torpedoes, CIWS and railguns:**
  - *Rack Missile salvo:* thumps `40–70 ms` apart, tearing rocket roar, then a proximity warble in the cockpit.
  - *Heavy sky-torpedo (`weapon.torpedo_launch`):* a deep pneumatic *whoom-clank*, then a low booster rumble as it clears the prow.
  - *CIWS and rotary flak:* barrel whine, high-RPM burst, then metallic pops as shots connect.
  - *Railgun:* rising charge, then a supersonic crack.
- **Ilora missiles, beams and shields:**
  - *Starling missiles:* a crystal chime for each missile, one after another at an even pace, and a ringing trail.
  - *Crystal beam:* a hum that climbs with lens heat into the sizzle of melting hull.
  - *Shields and EMP:* each people's own hit in three sizes, brass and steam, iron sheets or glass, **louder the more of the shield it took**; a crystal shatter on overload; a falling power-drain and crackling static for EMP.

## 3. Damage, hands-on controls and drydock

Tied directly to `sim/neutron-sim/src/ship_graph.rs` and [vision.md](vision.md):

| Event / State | 3D Sable-Local Sound Cue | Gameplay Purpose |
|---|---|---|
| Severed Coolant / Steam Pipe | High-pitched pressurized **steam scream** loop | Locates hidden pipe breaches in smoke by ear |
| Breached Honey Tank *(thick fluids)* | Thick rhythmic **glugging amber-honey leak** loop | Distinguishes viscous hydraulic leaks from steam |
| Overheating Gun Barrel | Metallic *tink-tink-creak* thermal expansion ticking | Warns gunners before coil quench / breech jam |
| Flowing lava, also of a forge ship | One quiet loop for each connected field, softer behind glass and gone at 16 blocks, that of a lake at 32; three loops at most, together no louder than the loudest | A hall of streams is felt without drowning speech |
| Lava runs dry | One last gulp in stages, beside a lake up to two seconds late; once for all that a closed spring fed | Tells that the spring is closed |
| EMP-Stunned Subsystem | Dead relay clicks + violet **EMP arc pop** | Signals temporary disable vs. permanent structural loss |
| Hull Critical / Sable Derelict | Deep groaning hull steel/timber stress creaks | Announces mission-kill / boarding window |
| **Emergency Isolation Valve (`D-016`)** | Gritty iron wheel crank (*CLUNK-skree-CLUNK*) + instant leak cut | Tactile hands-on confirmation & immediate audio relief |
| Manual Shell Breech Lock | Heavy brass slide + latch slam + pneumatic hiss | Reinforces physical Tier 1 crew work |
| Radar Sweep & Fire-Control Lock (`diegetic.radar_ping`) | Crisp sonar-like chime + lock chirp | Signals target acquisition & proximity fuse sync |
| **Drydock Repair (Koldrun)** | Molten forge quench hiss + heavy pneumatic hammer strikes | Tells the empire by ear |
| **Drydock Repair (Solaric)** | Electric arc-welder sizzle + pneumatic rivet gun | Tells the empire by ear |
| **Drydock Repair (Ilora)** | Rising crystal arpeggios | Tells the empire by ear |
| **Drydock Pass 3 Complete** | Simultaneous valve pressure equalize + **Shipyard Completion Horn/Bell** | Rewards the crew: ship is fit to fly |

## 4. Adaptive music

Four stems cross-fade with the live game state and duck `-4 dB` on `P0` moments (heavy gunfire, shield shatter):

1. **Layer 0, height:** sparse low strings below, airy winds and harp above.
2. **Layer 1, city:** inside safe harbours. Koldrun low brass and anvil pulse; Solaric brass, snare and steam rhythm; Ilora glass harmonica and harp.
3. **Layer 2, contact:** a tight pulsing bass when an enemy appears.
4. **Layer 3, battle:** full swells that follow how much ordnance is in the air.

### Arrival themes of the great ships

**Why they exist** (D-097): a capital ship enters a battle, and the theme is her entrance. It is not a mood piece. One should feel her coming before one sees her. It does three jobs:

1. **It warns.** The battle music falls away, and the signature sound of her people comes before she breaks through the clouds or a Rift-Window, within 500 blocks.
2. **It means hope or dread.** The same motif lifts her allies and frightens her enemies.
3. **It names the people without words.** Within five seconds one hears who is coming.

**The arc,** about a minute and a quarter, instruments only (no voices, no choir, no lyrics):

| Part | What one hears |
|---|---|
| **Silence** | The battle falls away |
| **Signature sound** | One sound of her people, small and near, then answered from far away and huge |
| **She comes** | The pulse sets in and the motif grows |
| **Held breath** | Everything stops but one held note |
| **Breach** | The one great blow: she is there |
| **Full height** | The whole orchestra carries the motif, and the ending grows out of it |

**What holds a piece together:**

- **One pulse** from the first beat to the last. If it slows down, it does so once, on purpose.
- **One hall.** All instruments and sounds stand in the same room.
- **Every transition is prepared.** Nothing starts, stops or changes key by surprise, except the breach, which the held breath announces.
- **Few things at once.** The motif, the pulse and the blows never cover each other.


**How a theme is made:**

1. **The people first.** Who comes, out of which story, and what one sees while the music plays.
2. **Then the score:** motif, key, pulse and the times of the great moments, written down before anything is played.
3. **Each group of instruments by itself,** played from the score with sampled instruments. So a mistake can be mended alone, and the game can later fade single groups in and out.
4. **Generated sound only for single elements,** such as a blow on iron or the breach, set on the beat of the score. Never for the music itself.
5. **Listen to the whole,** beside an earlier version, before it counts as done.

None plays in the game yet.

## 5. Technical Architecture & Generation Pipeline

### Rust-Driven Zero-GC Audio Bus (`EVT_AUDIO_EMIT`)
- **Packed 32-byte `RawEvent`:** `opcode = EVT_AUDIO_EMIT (8)`, `tag_or_bloc = (priority << 16) | (empire_style << 8) | sound_id` (`32` canonical events across `60` bit-exact Vorbis `.ogg` files, including `weapon.carrier_catapult` and `weapon.aa_flak_airburst`), `primary_u64 = sub_level_id` (`0` = Overworld), `a/b/c = local_pos[0..3]` (`f32` bits), `d = (gain_u8 << 24) | (pitch_u8 << 16) | (muffle_u8 << 8) | delay_ticks_u8`.
- **NeoForge 1.21.1 Runtime Delivery:** All `32` events register 1:1 in `NeutronSounds` (`DeferredRegister<SoundEvent>`), travel server → client in `NeutronSimEventsPayload` gated by per-player `NetworkBudgetManager` (`P0–P3`), and resolve ship-local coordinates via `SubLevelAdapter.toWorldPos(...)` in `NeutronClientEventDispatcher`.
- **Deterministic Priority & Coalescing (`sim/neutron-sim/src/audio.rs`):**
  - `P0` (*Critical — never dropped*): Shield shatter, heavy gunfire, EMP discharge, isolation valve toggle, derelict transition, drydock complete.
  - `P1` (*Combat — same-tick spatial coalescing within `8m`, plus `0/1/2`-tick missile ripple staggering*): Missile ripple launches, hull hits, shield impacts, flak bursts.
  - `P2` (*Ship loops — hard-capped per ship*): Pressurized steam vents, honey leaks, drydock welding/forge/weave cycles.
  - `P3` (*Distant / ambient*): Distant cannon thunder with speed-of-sound delay (`delay_ticks`) and occlusion/distance muffle (`muffle_u8`).
- **Hard Tick Budget:** `AudioCoalescer` enforces a deterministic per-tick emission cap (`MAX_AUDIO_EVENTS_PER_TICK = 48`) by priority tier so large fleet battles never clip Minecraft's OpenAL mixer or flood multiplayer packets (`D-008`).

### Where the sounds come from
- **Recorded sounds:** finished takes that no script can make. Where each comes from says [sound-sources.md](../sound-sources.md).

## Invariants

- Every 3D spatial `.ogg` asset registered in `sounds.json` must be **mono** (Minecraft/OpenAL cannot spatialize stereo buffers cleanly); only 2D ambient beds and music stems use stereo.
- `AudioCoalescer` never allocates on the tick hot path and never exceeds its deterministic per-tick voice budget.
