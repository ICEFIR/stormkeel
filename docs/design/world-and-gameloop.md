---
kind: design
area: gameplay
status: draft
last_verified: 2026-12-22
---

# Game Loop, Economy & Fleet Command

## Summary

Stormkeel joins ship engineering and combat to a sandbox world in three heights (D-014): **dwarven mountain cities**, **human surface cities** and **fae floating cities**. Players [choose their people](#choose-your-people), start in a small home of that people and follow quests, trade, salvage and politics from there. It works for a lone captain, a crewed warship or a persistent server.

**What is built.** In the Rust simulation and its tests:

- prices, trade, bloc relations, wars, convoys, raids and fleet steering
- [upkeep, war costs, Great Works and relief for tense towns](war-and-upkeep.md)
- Strain for every town
- saving: the whole simulation goes on after a server restart; a world whose file is damaged is not opened, and a screen says why

Cities, quests, NPC crews and the fleet table are design. Simulated captains can take the contracts; players cannot yet.

### The world's clock

In the mod, trade, wars and Strain move by themselves:

- **One hour played is one hour of the world.** It counts while at least one player is online, idle or not. More players do not make it faster.
- **It stands still** on an empty server, in a frozen game and in a paused single-player game. A slow server has a slow world, because server ticks are counted, not real time.
- **The server sets the speed:** `worldSpeedPercent` in `config/neutron-server.toml`, from `0` (off) to `10000`; `100` is normal. A copy of the file in a world's `serverconfig/` folder wins for that world.
- **A restart loses nothing.** After a crash, the clock and the world both go back to the last save.
- **For tests,** an operator can still skip ahead with `/neutron stress <hours>`.

**What players notice today: nothing.** No convoy, war or price shows in the game yet. Only an operator can find traces of it: `/neutron trade` answers with the money and stock of the moment. Players also cannot help a tense town yet, so its crisis comes after about `167` hours played.

## Three loops

- **Micro (30 s – 5 min, hands-on):** aim, feel recoil rock the hull, haul shells across a pitching deck, crank coolant valves, angle shields, intercept missiles, fire broadsides (D-016).
- **Meso (15 – 45 min, one sortie):** fit and load at a drydock → cross trade lanes and cloud canyons → choose between a safe haul, an EMP capture or a derelict raid → return for Credits, parts and blueprints, and refit.
- **Macro (many sessions):** follow quests across empires → build standing with blocs → unlock drydocks, crystal cuts, `460mm–800mm` guns, crews and fleet command → build outposts, contest lanes and lead sieges.

## Choose your people

The choice sets a player's home, first ship, first quests, craft and look (D-037).

| People | How it feels | Two ways to play |
|---|---|---|
| **Humans** | Steam, brass, trade, big fleets | [**The Company** or **the Crown**](empires-politics-and-trade.md#crown-or-company) |
| **Dwarves** | Rails, forges, machines that run by themselves, runes | **The Master Smith:** rare metals, runes and one perfect piece. **The Rail Lord:** mines, ore trains and automated yards |
| **Fae** | Crystal magic, flight, beauty, secrets | **The Keeper:** closes rifts and guards wild places. **The Wanderer:** collects wonders and secrets, and trades in favours |

**Small homes, not great cities.** All three start in the normal world, and the big cities are places to travel to:

- **Humans:** a harbour village.
- **Dwarves:** a mountain halt with a mine, a forge and a short railway.
- **Fae:** a crystal glade in a forest. Fae live in forests too, not only in the high sky.

**Rules:**

- **Ways are examples, not classes.** There is no menu and no lock. What you do decides what you become, and you can do both.
- **Nothing is closed for good.** Anyone can fly any ship and use every craft, weaker outside their own. You can live with another people and earn a home there.
- **Same strength, different strengths.** No people is the easy one.
- **Mixed crews are better together:** a human captain, a dwarf at the engines, a fairy as lookout. Friends may start as different peoples and meet as rivals or as one crew.
- **Start again in the same world.** A new character of another people keeps the world, and old deeds stay remembered.

**Not built yet.** That players choose their people at the start is decided (D-037). The details of each start are proposals: the dwarven and fae homes, the dwarven and fae ways, player bodies of different size, and flight for the fae with clear limits.

## Pillars

### 1. Mining and supply

- **Depths:** tungsten and iron, forge alloys, and the Lift-Veins reached by mega-drills.
- **Surface:** honey, timber, crops, propellant and brass casings.
- **High sky:** pure crystal geodes, lenses and coolant ice.
- **Harvesting with ships:** crystal beams double as mining and salvage cutters. Create drills and chutes feed ore straight into shipboard processing and munitions workshops.
- Drilling and over-harvesting raise regional Strain.

### 2. Salvage and capture

- Ships stripped of power or propulsion stay in the world as physical derelicts.
- Crews board them in Exo-Armor or cut them open with salvage beams for crystals, gun barrels, ammo, reactor cores and **Neutron Blueprints**.
- **Capturing pays better than destroying.** Disabling a ship cleanly with EMP keeps far more parts intact and earns far more than breaking it with an `800mm` salvo.

**What battles leave behind.** Kept simple and cheap on purpose (D-031):

- **Crumbs and single blocks** are an effect and vanish after a few seconds.
- **Small chunks** fall and crumble when they land.
- **Ship-sized pieces** really fall. Once still, unpowered and empty of players, they turn into ordinary world blocks: a wreck to explore and salvage, with chests and contents kept. They fill only empty space and respect protected land; where they may not be placed, they stay as a still wreck.
- **Wreck blocks are world blocks.** They never rejoin a ship by themselves; salvage them and build. Wrecks stay until salvaged, with a server setting to clear old ones.
- **What holds a ship together:** touching solid blocks, no glue. Shafts, chains and other thin parts do not; launching warns when only those join two halves.

### 3. Money and markets

- **Credits** are the server-authoritative currency. Regional supply and demand sets prices in every capital, town and outpost.
- Cargo travels physically in Create vaults, crates and tanks: surface honey into mountain forges, dwarven steel up to floating islands, fae crystal down to human yards. That makes escorts and piracy real.
- **Sinks:** casings, propellant, coolant, lenses, shipyard fees, crew wages, docking tariffs and the [care of a flagship](war-and-upkeep.md) keep inflation down on long-running servers.

### 4. Empires and factions

No player is locked to a faction, whatever [people](#choose-your-people) they chose. Each empire has one First Craft, and players can mix all three. What each builds best is in the [vision](vision.md#6-big-cannons-missiles-and-interception).

Blocs, capitals, minor factions, conflicts and trade routes are in [empires-politics-and-trade.md](empires-politics-and-trade.md). **Vaults** are ruins with no living faction, watched by old machines; they hold late-game blueprints.

**Greedy or selfless?** Players may build a chartered trading company, be everybody's hero, or both: [Crown or Company](empires-politics-and-trade.md#crown-or-company). Good standing makes drydocks, big guns and fleet command cheaper and easier to get; with bad standing they cost more, but money still opens the door.

**Player factions** can claim frontier sectors, build sky or mountain outposts, set tariffs and treaties, and contest trade lanes.

### 5. Cities, stations and outposts

- **Cities** have berths, a drydock, a market, physical trade ledgers and contract boards (D-016), and a shield dome or flak defence. See the [building catalogue](cities-buildings-and-jobs.md).
- **Refuel and rearm stations** along the trade lanes pump water and coolant, recharge flux banks and restock ammo rails in docked ships.
- **Sky-Gates and Rift-Windows** move ships between regions without replacing freight lanes. Rules and costs: [hyperspace-and-gates.md](hyperspace-and-gates.md).
- **Player outposts** can run shields, munitions presses and trade beacons.

### 6. Crews and fleet command

- **Hired crew:** gunners for turrets, railguns and CIWS; deck engineers for presses, ammo and repairs; pilots.
- **Fleet orders** go out from the bridge's holo-table, where captains move glowing ship tokens (D-016):
  - `Escort / Follow Formation` (wedge, line of battle, defensive screen)
  - `Engage / Focus-Fire Target` (broadside orbit, bombardment, missile standoff)
  - `Point-Defense Screen` (protect flagships or cargo ships)
  - `Salvage & Loot`, `Auto-Trade Route`, `Dock & Rearm`
- **Fleet brain in Rust:** steering, broadside angles, target choice and markets tick in `neutron-sim`, so dozens of NPC ships stay cheap on a server.

### 7. Quests and contracts

- **Exploration quests** lead new players to their first human shipyard, dwarven mega-drill and floating city.
- **Contracts:** escorts, bounties, EMP captures, derelict and Vault expeditions, munitions orders, border fights and sieges.

## Two layers

- **Layer 1 — engineering and combat.** Works alone in any Create world: fluids, crystals, shields, EMP, guns, missiles, hands-on controls and the Rust simulation.
- **Layer 2 — the living world** *(server-configurable)*. Adds the three heights, settlements, markets, crews, quests and wars, driven by Rust's off-screen simulation ([architecture.md](architecture.md)).

## From first hour to hundredth

What players build along the way:

1. **First Create (`0–3h`):** survival, waterwheels, presses, bee farms; meet the free towns of Trelhaven, the hill camps of Bramscree and the forest fae of Fernelis; build the first skiff.
2. **Base becomes industry (`3–15h`):** automate casings, missiles, dampers and crystal cuts, or trade for them, while surviving ambushes by Raskeel outlaws.
3. **Own designs (`15–50h`):** build ships that are flying Create factories, save them as Neutron Blueprints for the drydock, and hire crews.
4. **Endgame (`50h+`):** fortify outposts, command AI fleets.

## Invariants

- Balances, prices, reputation, quest progress and fleet orders are server-authoritative (D-004, D-014).
- NPC ship counts, derelict lifetimes and city spacing have server-side caps, so worlds stay stable around the clock (D-008).
- Safe zones in cities and server caps on blasts and meltdowns stop cheap griefing while the frontier stays dangerous.
