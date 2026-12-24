---
kind: design
area: gameplay
status: draft
last_verified: 2026-12-21
---

# Cities, Buildings & Jobs

## Summary

The landmarks, buildings and people of each empire's cities: 10 or 11 signature buildings per empire, 20 common buildings shared by all, and the jobs NPCs do in town and aboard ship. Every building has a gameplay purpose. Blocs and capitals in [empires-politics-and-trade.md](empires-politics-and-trade.md) and the economy in [world-and-gameloop.md](world-and-gameloop.md). This catalogue is design; no city is built in the mod yet.

## What each empire looks like and sells

| Empire | Place and look | Landmarks | Weapons and technology |
|---|---|---|---|
| **Koldrun Confederation** *(dwarves)* | Mountains and depths, `Y = -64–140` · deepslate caverns, spoked bronze gears, ore trains and running gantries, lava troughs, ember-lit runes | Mega-drill, great cannon forge, great yard, cliffside hangar with blast-doors | `380mm–800mm` guns, Runic-Steel armour, heavy slow gears, rails and automated yards, heavy flak |
| **Solaric Empire** *(humans)* | Surface, `Y = 63–130` · brass, copper and dark iron on warm wood, dark red canvas and banners, moving machinery in plain sight, glass apiary domes, mooring trestles | Naval school, drydock, mooring trestles, charter exchange | Steam engines, gunpowder, **Rack Missiles** (kinetic, HE, vertical-launch, split and bunker-buster), railguns, rail-fed autocannons, CIWS, on-the-fly munitions workshops, copper-caged crystal shields |
| **Ilora Court** *(fae and fairies)* | High sky, `Y = 180–320` · white calcite terraces, gold trim, vermilion accents, cyan Lift-Rings, flower-shaped lamps, wind chimes, living gardens in towns and inside ships | Lift-Ring hall, lens observatory, docking petals | **Starling missiles**, layered shields, long-range crystal beams, precise EMP, Glamour |

**Getting around:** dwarves roll on the Kragline, humans hang from or sit on the Gildwire, fae glide on the Dawn-Ribbon, in cities as in big ships (D-052, D-058, not built).

---

## Signature buildings

### Koldrun

1. **Mega-drill:** a multi-storey Create bore shaft through the middle of the city, ringed by catwalks and ore hoists. Reaches tungsten and the Lift-Veins.
2. **Great cannon forge:** casts `380mm–800mm` barrel segments in lava-lit troughs and strikes their runes.
3. **Cliffside hangar:** an armoured tunnel through the mountain. Geared blast-doors open to launch dreadnoughts straight into the sky.
4. **Honey vatworks:** amber cisterns that brew mead and fill the recoil tubes of big dwarven guns.
5. **Hall of master gears:** the clockwork transmission that sends Create SU and RPM down every shaft in the hold.
6. **Vein watch:** a deep listening room that tracks tremors, Vaults and rising Strain.
7. **Armour mill:** rolling presses and rune anvils for Runic-Steel hull plate and EMP-hardened Exo-Armor.
8. **Rail and hoist terminus:** chain lifts and ore trains, pulled by ember engines, from the lower shafts to the cliff bays.
9. **Ledger hall:** stores clan ledgers, grudge bounties, dreadnought blueprints and treaties.
10. **Great yard:** a mountain dock on rails, with gantries, presses and hammers that largely run themselves. Builds dreadnoughts.
11. **Flak crown:** a mountain-top battery of heavy flak that covers the hangar approach.

### Ilora Court

1. **Tuning school:** a terraced school with practice courts for shields and beams. Unlocks higher crystal tiers.
2. **Lift-Ring hall:** the guarded inner room where the great crystal rings that hold the island turn and hum.
3. **Lens observatory:** a crystal telescope that aims wireless power beams and scans for derelicts.
4. **Crystal garden:** sunlit glasshouses that grow pure, tuned crystal from raw geodes, and [living gardens](ship-modules.md#a-living-garden) where light crystals ripen.
5. **Shield spire:** projects the dome over the city.
6. **Lens workshop:** cuts focusing lenses, prisms, splitters and beam emitters.
7. **Starling loft:** builds and tunes crystal-driven missiles and EMP charges.
8. **Cloud condenser:** a high tower that turns cloud vapour into coolant ice.
9. **Docking petals:** cantilevered piers that open over the clouds for cruisers and visiting ships.
10. **Hall of accord:** the council room where blocs argue over drills, crystal quotas and Oath-Slips.

### Solaric Empire

1. **Naval school:** war tables and proving grounds. Trains officers and unlocks higher **AI fleet command** tiers and formations.
2. **Caged crystal works:** timber and brass halls wrapped in copper mesh, where ship's mages and crystal binders turn fae crystal into rugged ship shields and flux cores.
3. **Munitions works:** a powder mill and steam-press hall for shells and cartridges, with overhead ammo rails and automated shell and missile lines.
4. **Great drydock:** an open gantry yard that projects full-size **Neutron Blueprints** and builds cruisers and battleships.
5. **Mooring trestles and freight yard:** timber and iron trestles above the city that link its freight lines to ship berths and cargo lifts.
6. **Charter exchange:** the trading floor for Credits, charters, convoy insurance and quieter commissions.
7. **Missile and railgun foundry:** develops Rack Missile pods, electromagnetic railguns and CIWS fire control.
8. **Fleet war room:** live maps of wars, raids and drifting derelicts. Issues high-tier bounty, siege and escort contracts.
9. **Apiary domes:** iron-and-glass houses that produce honey for food and dwarven trade. The bees also warn of Strain.
10. **Envoys' court:** where guilds, dwarven smiths and fae envoys settle treaties, tariffs and exploration charters.

### Who builds which ship

One system everywhere: a **Neutron Blueprint** goes in, real materials are used up, and a ship comes out.

| Yard | Builds | Where |
|---|---|---|
| **City drydock** | Up to battleships at the Solaric great drydock; dreadnoughts at the Koldrun great yard at Kragmound, run by Skoldrim, the gun founders | Capitals |

**Flagships (proposal):** one per realm, built once as a realm-wide project over many days in the capital's largest yard.

---

## Common buildings

Every city draws on the same 20 patterns, restyled to its empire's materials by the Jigsaw generator.

### Trade, docks and logistics

1. **Docking berth:** pads for skiffs, cruisers and freighters, with cargo cranes.
2. **Refuel and rearm pylon:** pumps water and coolant, charges flux banks and restocks magazines in docked ships.
3. **Market square:** open stalls with physical 3D **trade ledgers** (D-016) and live regional prices.
4. **Contract board:** pinned contracts for escort, salvage, mining and bounties.
5. **Warehouse:** Create storage silos and crate-loading bays.
6. **Repair slipway:** scaffolding and repair arms that patch hulls and replace barrels and pipes.
7. **Customs gate:** scans cargo, which gives smugglers something to beat.

### Industry and power

8. **Shell shop:** a walk-up **Munitions Workbench** (D-016) for custom shells and rockets.
9. **Crystal substation:** generator and capacitors that recharge backtanks and docked ships.
10. **Parts workshop:** gears, shafts, brass casings and turret bearings.
11. **Cistern and pump house:** stores and moves water, steam and coolant.
12. **Reactor shed** *(optional, later; [reactors](vision.md#4-reactors))*: a **Reactor Console** station with control rods and bypass valves.
13. **Scrapyard:** buys wrecks and stripped parts for alloys and Credits.

### Crew and civic life

14. **Crew tavern:** where captains hire gunners, engineers, pilots and boarders, and hear rumours.
15. **Armour outfitter:** sells and upgrades Crystal-Weave Exo-Armor, thruster packs and boarding tools.
16. **Watch post:** patrols, flak crews and bounty officers.
17. **Town hall:** the local seat for standing, taxes and regional quests.
18. **Homes over shops:** housing above ground-floor workshops, so streets feel lived in.
19. **Infirmary:** respawn point and crew recovery.
20. **Signal beacon:** a tall light that guides ships through cloud, fog and passes.

---

## Jobs in town

- **Shipwright:** runs the drydock, prices ship assembly and offers upgrade quests.
- **Broker:** runs the exchange and markets, issues risky charters and brokers smuggling or sabotage on the quiet.
- **Munitions smith:** runs shell and missile presses and unlocks custom warheads.
- **Harbourmaster and dockhands:** berth ships, run fuel and ammo lines, collect tariffs and warn of raids.
- **Resource specialists:** drill operator (Koldrun), beekeeper (Solaric), crystal grower (Ilora). Beekeepers notice Strain first.
- **Koldrun smith:** works the forges and strikes ordinary runes.
- **Teachers:** forge-master (Koldrun), naval commandant and crystal binder (Solaric), tuning master (Ilora). They teach technology tiers and offer exploration quests.
- **Salvage appraiser and chart-seller:** buys wrecks and relics; sells charts to derelicts and Vaults.
- **Customs officer and guard:** patrols docks, mans flak and shield pylons, and flags contraband.
- **Fence** *(Raskeel outlaws)*: buys stolen goods, sells hybrid blueprints and clears bounties for a steep cut.

## Hireable ship crew

A specialist also makes parts of their own people's craft work better aboard a foreign ship.

| Role | What they do aboard | Empire specialist |
|---|---|---|
| **Turret gunner** | Aims guns, railguns and CIWS, leads moving targets, fires synchronised or rippled salvos | **Koldrun siege gunner:** faster `380mm–800mm` reload and recoil recovery · **Solaric ordnance master:** tighter broadsides and Rack Missile timing |
| **Deck engineer** | Hauls ammo, cranks steam and coolant valves, patches pipes and hull | **Koldrun forge-wright:** fast armour and pipe repair under fire |
| **Munitions operator** | Runs the ship's **munitions workshop** and switches shell and warhead types in battle | **Solaric press hand:** faster shell stamping, less wasted brass and propellant |
| **Shield and flux tuner** | Balances reactor output, angles shield panels, guides crystal missiles and restores systems after EMP | **Ilora lens-keeper:** best shield recharge, beam focus and Starling missiles · **Solaric crystal binder:** rugged shield overdrive and faster EMP restart |
| **Ship's mage** | Keeps engines, powder and compass safe with ordinary magic and one special ability | **Solaric:** trained professionals, berthed beside the chief engineer |
| **Pilot** | Flies escorts, freighters or flagships in formation, broadside orbit or evasion | **Solaric fleet pilot:** tighter formations and salvo evasion |
| **Marine** | Defends decks or boards EMP-disabled ships in Exo-Armor | **Solaric breacher:** heavy breach defence · **Raskeel raider:** faster salvage |

## Invariants

- Every city lays its main berths, market, contract board and shipyard along one open `30–60` block concourse loop, so arriving ships are always on show.
- Capitals combine handmade landmarks with modular Jigsaw districts, and entity and NPC caps are server-configurable (D-008).
