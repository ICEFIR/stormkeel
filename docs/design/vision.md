---
kind: design
area: gameplay
status: draft
last_verified: 2026-12-24
---

# Stormkeel — Gameplay Vision & Systems

## Summary

Stormkeel is a **Create 6.0+** expansion for **Minecraft 1.21.1 (NeoForge)** about building, crewing and fighting colossal flying ships. It joins kinetic engineering, gunpowder, crystal energy, simulated fluids, shields, EMP, beams, reactors, heavy guns, Exo-Armor and blueprints, and it is built for multiplayer on moving ships. Story is seasoning, and no quest stands between a player and building or fighting.

This page is the target design. What works today is listed in the [README](../../README.md#where-it-stands).

## Megabuilds, not micro control

Create lets players tune a machine part by part. Stormkeel has another goal: **building very large things and commanding them** (D-091). It holds for every system on this page.

- **Systems find and balance themselves.** What belongs together joins up when it is built, shares its load and keeps running.
- **Many equal parts act as one group.** Forty lift cores, a row of boilers or a whole battery are one thing to the player, with one state and one control.
- **The player makes the large choices:** what to build, how big, where it sits, which controls she gets, what gets power first, when to fight and when to turn away.
- **Cause and effect stay visible.** One sees what feeds what, what is missing and what a hit has broken. A system that runs by itself is never a black box.

**Hands-on is always offered, never needed.** Whoever wants to be the helmsman takes the real wheel and lever. Whoever wants to serve a gun carries the shell and rams it home, and valves and breakers can be worked by hand. It may be faster, and it should feel better. But the work also gets done without them.

By hand is never so much better that a good captain feels forced to do it.

The controls are in [part 11](#11-hands-on-controls).

## Flying a ship

**Decided as a direction** (D-092); only a first small ship on our own engine flies like this. A ship flies the way she is built. How it works, what the generations do and what a first trial measured is on [the page about ship control](ship-control.md).

- **Every force comes from a real part.** Thrusters that swivel, lift cores, propellers and sails push where they sit. One can look at a ship and see why she turns.
- **Every helm flies by hand:** wheel, levers and engine telegraph move whole groups of parts, never single nozzles. A simple steadying keeps her from rolling over by herself.
- **The automatic control is a block of its own,** an advanced thing to craft. The simplest keeps her level, at her height and on her course. From the second generation on the captain only says where to go, how fast and which way to face. It can be switched off, and it uses power.
- **Three generations** can do more and more, and cost more. Each people builds its own: humans a **governor**, dwarves a **gyro**, fae a **crystal**.
- **Damage is felt.** With thrusters gone she picks up speed, turns and brakes more slowly; with a lift core gone she lists and sinks. An automatic control makes up for it as far as the parts that are left allow; by hand you raise the lift and hold against it yourself.
- **Ships of the computer** fly within limits counted from the same kinds of parts, without working out each part. That keeps large battles cheap.
- **One input, "who steers":** it takes the same wish from the player and from the automatic control, so that a hired helmsman can give it later too.

## Choose your people

Players start as a **human**, a **dwarf** or one of the **fae**. Each people begins somewhere else, with another craft and other ways to play: three beginnings in one sky, and a reason to start again. Nothing is locked for good, and mixed crews are welcome. The details are in the [game loop](world-and-gameloop.md#choose-your-people).

## Core resource loop

**Create power (SU/RPM) + simulated fluids (water, steam, coolant, lava) → crystal energy (Neutron Flux) → shields, beams, weapons, propulsion and personal gear.**

## Systems

### 1. Crystals

- **Resonant Crystals** grow in the world or are refined through Create sequenced assembly.
- **Light crystals,** the fuel of the fae, ripen only in a [living garden](ship-modules.md#a-living-garden). The plant grows in the game already; that it needs a garden is not built.
- **Kind and size** of a crystal change what a machine does: more storage, tighter beams, harder shields, EMP resistance, or unstable high-yield payloads. Its frequency sets itself; whoever likes tunes it by hand.

### 2. Fluids

- The Rust solver simulates viscosity, pressure, flow, heat capacity, boiling, condensing and the sloshing that shifts a ship's mass.
- **Thick fluids** can drive **viscous turbines** and torque converters: slow, high torque, with a large heat buffer. Honey is the odd one that works.
- **Coolants:** water and steam, cryogenic coolant, molten metal and liquid moderators run through radiators, exchangers and reactor cores. Thin fluids move fast; dense ones soak up spikes.
- **Breaches:** a punctured pipe or tank vents steam, leaks fluid and moves the centre of mass.

### 3. Generators and gears

- **Kinetic Flux Generators** turn SU/RPM into flux and scale with crystal cores and cooling.
- **Neutron Gears and magnetic couplings:** high-torque transmission, slip-clutches for fast turret traverse, and hydraulic couplings driven by fluid pressure.

- **Each people makes its power in its own way** (D-063, a direction, not built). Dwarves feed lava to their runes and fly like weight. Humans burn coal and fly like pressure. Fae grow light in crystals and fly like light: quick and silent, until something blocks the beam.
- **An engine is a handful of blocks and runs by itself** (D-072, not built). This holds for every people. Every ordinary engine [eats something, gives power and leaves something](ship-modules.md#what-an-engine-eats) (D-076). How the [fae engine](ship-modules.md#the-fae-engine) is built is on the modules page.

### 4. Reactors

- Modular **crystal reactors** are a separate, optional machine for bases, and for players who want something difficult. They come later and are not part of the first version (D-072). No ship and no way through the game needs one.
- They simulate flux density, core temperature, coolant flow and containment load.
- Overdrive gives a surge for shields or beams. Losing coolant or containment causes an EMP shockwave or a meltdown.

### 5. Shields and EMP

- **On the ground** directional panels and bubble shields stand round a block, in the colour of their crystal. **A ship's shield** goes round all of her and has the [look of its people](ship-modules.md#how-a-shield-looks).
- **The crystal sets the shield type (`config/balance/shields.toml`):**
  - **Balanced** (cyan): fast recharge.
  - **Kinetic Deflector** (golden amber): resists AP and railguns, bounces grazing shells.
  - **Prism Refractor** (violet): reflects beams and crystal energy.
  - **Blast Dampener** (warm orange): snuffs HE and missile shockwaves.
  - **Faraday Ward** (emerald copper): blocks instant EMP overloads.
- On large ships you choose a crystal for each zone, such as prow, deck and engine rooms. One pedestal serves all shields of a ship, and the rest sets itself.
- **A shield has a strength.** Hits from outside drain it; shots from inside go out freely. It recharges once nothing has hit it for a moment, so breaking off behind an island pays. Empty, it breaks, stays down for a while and comes back weak. A new projector starts empty.
- **It needs power.** For now a Create shaft from below turns the projector; without it the shield does not recharge and slowly fades.
- **Other blocks can only help:** each reports how much faster it makes shields recharge, for its whole ship or near by on the ground, up to a limit.
- All projectors of a ship make one shield round her. The first that stands takes the hits; when it breaks, the next one holds.
- **EMP launchers, canister shells and seekers** overload unhardened shields (`2.2–2.6×`). A direct hit on an unshielded ship briefly scrambles controls, thrusters, turrets and redstone. Counter it with Faraday wards, copper cages and mechanical backups.

### 6. Big cannons, missiles and interception

**Modular big cannons**

- Built block by block on forts and ships: barbettes turned by Neutron Gears, broadside casemates or fixed spinal mounts.
- **Assembly:** a cannon is a [module](ship-modules.md). You place its bed, add barrel pieces and close it with a muzzle, and a damaged piece can be replaced. [Sub-block detailing](assets-and-models.md#sub-block-detailing) adds the fittings automatically.
- **Barrels per mount:** `1×` to `6×`, at `800mm` up to `3×` ([limits](ship-modules.md#3-what-stays-unique)), with independent elevation, and either a **synchronised broadside** (huge recoil) or **ripple fire** (steady pressure, easier on heat and ammo supply).
- **Caliber is physical size:**

  | Tier | Bore | Barrel |
  |---|---|---|
  | Light | `100mm` | thinner than `1×1` |
  | Heavy cruiser | `203mm` | `1×1` |
  | Battleship | `380mm` | `2×2` |
  | Super-heavy | `460mm` | `3×3`, hollow bore |
  | Greatest | `800mm` | `2×2`, `24–48+` blocks long, braced by trusses, with giant elevation gears and shell hoists; up to three on one mount |

  `800mm` follows the scale of the great dwarven guns, 400 mm to a block. The smaller sizes are older and do not follow it.

- **Segments** (rifled, electromagnetic rail, accelerator coil, beam chamber, focusing lens) raise velocity, penetration, energy, focus and range, and cost mass, flux, recoil and heat.
- **Particle accelerators:** straight barrels or compact rings in the hull that charge up, then fire a piercing lance.
- **Cooling and recoil:** jackets carry water and steam, or cryogenic coolant (sustained overdrive). **Recoil cylinders** take the kick; [big guns](ship-modules.md#big-guns-from-sections) show through glass what fills theirs: honey for dwarves, steam for humans, crystal rings for fae. Overheating causes coil quench, beam spread or breech failure.

**Smaller kinetic guns**

- Combine a receiver, a barrel set (`Single Heavy Rifled`, `Multi-Barrel Rotary` with 3–8 barrels spun by Create, or `Twin-Rail Electromagnetic`), a recoil system (springs or a recoil cylinder), a feed (`Manual Breech`, `Carriable Drum/Box` or `Rail-Fed Autoloader`), and optics or muzzle brakes.
- **Design one, place many:** a gun is put together once and then placed as often as you like. A change reaches the whole battery. A single gun can still be changed by itself.
- Every shot pushes the ship and ejects a real casing.

**Ammunition**

- **Loading goes by itself:** cranes, hoists and rails bring the shells. Whoever likes carries a shell and rams it home, which is also what helps when power fails or boarders are aboard. Today the first small gun can only be loaded by hand; that is not the goal.
- **[A crane](cranes.md) reaches a shell anywhere in its field** (D-109, only in trials so far). It works by itself, with one lever for orders: deck ready, deck clear, stop. Later whoever likes will drive it by hand, and a good driver will save a second or two for each loading. Shells that lie on deck are loaded faster, but they may blow up when hit: a hole in the ship, never the end of her.
- **Gunpowder** is human craft, sold everywhere as propellant.
- **Make it aboard:** Create presses combine casing, propellant or sabot, and payload: **Tungsten AP**, **HE**, **flak**, **EMP canister**, **crystal sabot** or **honey-gel incendiary**. Set the recipe once and the workshop goes on; a special shell can be built by hand.
- **Feed it:** brass ammo rails, chain hoists and loader arms carry shells from workshop and magazine to the breech, anchored to the ship so loading keeps working in a turn.

**Missiles**

- Multi-lock on whole ships or single subsystems. A salvo leaves like that of a real warship: one missile after the other in an even rhythm, each cold and straight out of its nest, then it tips over and goes. No formations.
- Profiles: **direct**, **vertical lofting (VLS)**, **split** (bursts into micro-munitions), **crystal energy** (leaves heat and shield-drain clouds) and **EMP**.
- **Aboard, one order goes to all nests,** and they share the targets. One nest can also be aimed by hand.
- **They fly by real physics** (D-095, being built). Where a missile points and where it moves are two things: thrust pushes along the nose, and the path follows. Mass that falls as fuel burns, drag, gravity and inertia do the rest. So it tips over slowly while it is slow, slides a little through a turn and flies a wide curve to meet its target. Nothing runs as if on a rail.
- **Later built from a few large parts:** motor sections and fins first, then the nose. One sees them on the missile, and they change how it flies. The game offers no mix that cannot fly. A whole bank is loaded and set as one thing, never missile by missile.
- **Each people has missiles and torpedoes of its own** (D-126, planned), with their own body, launch, trail, sound and warhead. Only the fae one, the Starling, is in the game so far, and the dwarven one has no name yet.
- **Unguided rockets** (D-126, planned): cheap, fired in volleys from plain racks, the simple first weapon of a small ship.
- **Limited turn rate:** small craft and Exo-Armor players can dodge, big ships need layered defence.
- The Solaric **Rack Missile** is the physical kind; the Ilora **Starling** is the crystal kind.
- **Ground Missile Nest (built today, `neutron:missile_nest`):** a single block on the ground that fires one **Starling** straight up toward a locked block, simulated in Rust with zero Minecraft entities and without loading chunks. Crouch-use the nest to start aiming, keep crouching while looking at a solid block (`6–192` blocks from the muzzle in loaded terrain), and stand up to lock it (aiming cancels after `15s`, walking more than `8` blocks away, or if the nest is broken); normal use or a redstone pulse fires. Starling numbers (`config/balance/munitions.toml`): `24` blocks/s cold launch for `0.4s`, then nominal `8.0s` burn (spool-scaled; `180 kg` dry + `120 kg` fuel, `18 kN` thrust with `0.35s` spool, `3.0 m²` drag area -> `100` blocks/s terminal speed, `1.6 m²` fins, `560 kg·m²` inertia, `3.2 kN·m` tilted-jet TVC torque, gravity throughout), armed at `0.6s`, `2.5`-block fuse, `60` damage (`35` penetration, `1.32×` shield drain), `0.4s` nest cycle; if the target disappears or unloads, sight drops and the missile goes blind after `1.0s`.
- **Not built yet:** ship-mounted nests and multi-cell ripple banks, moving-target selection from the nest, ammunition items/loading, and the final Starling model (drawn today as a `6.3`-block placeholder).

**Interception and fire control (`fire_control.rs`)**

- **Fuses** are chosen by the target, or set by hand: **impact**, **proximity** (`4–12m`, with directional shrapnel) or **radar-timed** (set flight time, or after penetration).
- **Hard kill:** rotary CIWS, flak, defence beams and counter-missiles (ABM).
- **Radar:** rotating mast arrays detect ships by radar cross-section. The light timber hulls and pollen chaff of Fernelis, the forest fae, cut the lock range.
- **Ballistic solver (`solve_ballistic_intercept`):** gravity drop, muzzle velocity, own-ship motion, lead, low and high arcs and fuse timing in `< 1 µs`.
- **Soft kill:** flares, crystal chaff and EMP jammers.

**Armoured sky-torpedoes (`torpedo.rs`, `config/balance/munitions.toml`)**

- Slow, heavy warheads with their own nose armour and `35–480 HP`, so light CIWS cannot swat them.
- **Light antiship (`300mm`, `1×1×3`)** → **heavy prow (`600mm`, `1×1×5`)** → **giant siege torpedo (`2000mm`, `3×3×12`)**, winched aboard with prow hoists (D-016).
- Special types: **boarding torpedoes** that carry an Exo-Armor squad through the hull, Koldrun **magma-drill** torpedoes, and Ilora **rift** torpedoes.

**Carriers and anti-air (`carrier.rs`)**

- **Carriers (`CV` / `CVL`)** launch squadrons simulated in Rust, never entities (D-007): Solaric armoured torpedo bombers, Ilora *Crystal-Lance* interceptors and Koldrun twin-rotor gyro bombers. They punish unscreened cruisers and battleships from afar, but are lightly armoured.
- **Layered anti-air:** quad rotary CIWS, `127mm` HE-VT flak, radar SAMs, interceptors, Ilora defence beams (instant, but scattered by pollen or steam), EMP flak (downs bombers intact), honey-web mortars (`-50%` evasion) and main-gun beehive shells. Destroyers bring down incoming planes in `4–14s`.

**Counterplay.** Every weapon has an answer: shells can be dodged, bounced or shot down, and beams can be scattered, reflected or rolled away. The full matrix is in [combat-counterplay-and-coordinates.md](combat-counterplay-and-coordinates.md).

**Every empire can build everything**, across hull class, tech generation and pattern, but much weaker outside its own craft:

| Empire | First Craft | Best at |
|---|---|---|
| **Koldrun Confederation** | Runes and forge | `380mm–800mm` cast guns, magma weapons, Runic-Steel armour, heavy flak, automated yards and rails |
| **Solaric Empire** | Machines | Rack Missiles, heavy and boarding torpedoes, fleet carriers, railguns and rotary guns, copper Faraday cages |
| **Ilora Court** | Crystal magic | Shields of every type, long-range crystal beams, Starling missiles, precise EMP, Glamour, ablative crystal |

The other two still carry shields: Koldrun ships usually a Blast Dampener, Solaric ships a Faraday Ward, Ilora ships a Prism Refractor.

**Bombs** drop from ship bays and inherit the ship's motion: HE, bunker-buster, EMP, implosion, and configurable high-tier warheads with server caps on blast and griefing.

### 7. Beams

- Continuous **crystal beams** run through lenses, mirrors, prisms and splitters across terrain and moving ships.
- The beam of a [fae engine](ship-modules.md#the-fae-engine) is such a beam: it feeds whatever receiver it meets.
- They carry **wireless power** over long range, and as **weapons** they carve armour and burn down shields.

### 8. Armour and Exo-Armor

- **Slope and ricochet (`config/balance/materials.toml`):** hits use the true 3D impact angle in ship space ($T_{\text{eff}} = T_{\text{nominal}} / \cos\theta$). Shapes: **quarter plates** (`0.25×` mass) for cladding, **half plates** (`0.50×`) for belts, **full blocks**, and [plates between two points](ship-modules.md#4-free-angles) at any angle. Grazing shots bounce as live tracers with sparks and a ping, unless `380mm–800mm` rounds **overmatch** the plate.
- **Durability and reactive armour (`armor.rs`):** each armour cell stores `0..=15` durability and a reactive-tile bit in a `2-byte` cache (`8 KiB`/chunk). Steel weakens as it cracks and breaches at `0`. A live ERA brick cuts penetration (`-48%`), blast (`-58%`) and spall (`-70%`), then stays a scorched bracket until re-armed. **Tandem warheads** set the brick off first.
- **Materials trade mass for resistance:** light timber and riveted brass (agile, EMP does not conduct), **Runic-Steel** (kinetic and ricochet), **Honey-Composite** (blast and spall), **Ablative Crystal-Ceramic** (beams, but brittle against `800mm` AP) and **Faraday Copper-Weave** (EMP). Layering beats any single material.
- **A block's armour follows its material,** not its look (D-107). One table (`armour.json`) says which block is of which material, and `materials.toml` says what that material can stand. Every block that our ships are built of stands in it: fae ceramic and crystal, dwarven iron and bronze, human steel, and worked stone. Brass, wood, canvas, trim, ordinary glass and wild stone are light. A plate set at an angle has the armour of its material and thickness. Every other block that can be broken counts as a light hull, and unbreakable ones stay unbreakable.
- **Windows** (D-107; of the three armoured glasses only Veilglass is built so far): ordinary glass is weak. **Veilglass**, the armoured glass of the fae, is as hard as their white armour plates of Ablative Crystal-Ceramic, so the windows of a fae flagship are no weak spots. It is extremely expensive, and so a sign of wealth. Dwarves have **Rune Glass** and humans **Radiant Glass** (D-108). All three are far harder than ordinary glass, and [each has its own strength and weakness](assets-and-models.md#armoured-glass).
- **Crystal-Weave Exo-Armor:** a personal shield, thruster assist for boarding, EMP and radiation protection, and goggles that show flux, heat and shields.

### 9. Blueprints, damage and repair

- **Neutron Blueprints** extend Create schematics to whole armed ships, including channels, shield settings and plumbing. The same blueprint works in [every yard](cities-buildings-and-jobs.md#who-builds-which-ship).
- **Damage is local.** A cut pipe overheats only the turrets behind it. After some seconds the branch closes itself; cranking the red **isolation valve** by hand is faster (D-016). A broken ammo rail slows the guns behind it, and carrying crates helps. A cut conduit drops one flank's shield. Breakers come back with one reset at the helm; flipping the one on a deck brings that deck back sooner. A crippled ship becomes a drifting **derelict**, ready for boarding.
- **Drydock repair:** the drydock projects a hologram over the missing blocks while cranes and welding arms rebuild them layer by layer, each empire in its own style: forge sparks (Koldrun), arc welders and steam (Solaric), cyan ribbons of crystal light (Ilora). Sound cues are in [sound-and-audio.md](sound-and-audio.md); ship kits and test labs in [ship-building-and-kits.md](ship-building-and-kits.md).

### 10. World, trade and fleets

- Mining, salvage, Credits, markets, cities, contracts, crews and AI fleets are in [world-and-gameloop.md](world-and-gameloop.md) (D-014).
- **Sky-Gates and Rift-Windows** cover fast travel without replacing freight lanes: [hyperspace-and-gates.md](hyperspace-and-gates.md).

### 11. Hands-on controls

Physical controls in the world replace flat menus, and crewmates see every move (D-016). All of them are [an offer and not a duty](#megabuilds-not-micro-control): the work also gets done without them, and by hand it may be faster.

- **Tier 1, walk-up controls** (no camera lock, usable under fire): carry and load shells, crank valves, pull firing and safety levers, tune dials with a wrench, flip breakers.
- **Tier 2, focus stations** (the camera glides in; `Esc` or damage aborts at once):
  - **Munitions Workbench:** casing, propellant, warhead, press lever.
  - **Reactor Console** (comes with the optional [reactor](#4-reactors), and is difficult on purpose): control rods, bypass valves, scram switches and needle gauges.
  - **Shield and crystal pedestal:** socket crystals and turn frequency rings for radius, angle and beam frequency.
  - **Fleet holo-table and blueprint table:** drag ship tokens into formation, assign focus fire and screens, queue blueprints.
  - **Trade and contract board:** flip the ledger, drop credit tubes, pull contracts off the board.

## Invariants

- Stormkeel brings its own light: a [shader of our own](assets-and-models.md#our-own-shader-and-the-recommended-pack) that is on by default and steps aside for a shader pack (D-090). It gives the light of the hour, shadows of ships and a glow round what shines.
- Every block, weapon, shield, pipe, reactor and station works the same on the ground and on a moving ship.
- Destructive mechanics (meltdowns, large bombs, siege beams) have server-side caps.
