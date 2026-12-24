---
kind: design
area: gameplay
status: draft
last_verified: 2026-12-22
---

# Empires, Minor Factions, Politics & Trade

## Summary

How the three empires, their power blocs and the minor factions deal, trade and fight with each other. Buildings and jobs are in [cities-buildings-and-jobs.md](cities-buildings-and-jobs.md).

**What is built.** The Rust simulation already runs twelve blocs, five minor factions, bloc relations, markets, convoys and raids (`politics.rs`, `economy.rs`, `world_graph.rs`). Names, towns and starting relations come from `config/balance/factions.toml`; the [faction ties](faction-ties.md) page shows every tie with its reason and a map. Fourteen factions have a market in the simulation; in the mod its [time moves while somebody plays](world-and-gameloop.md#the-worlds-clock); one without a town of its own is named after its faction. Galdward buys in Brundpeak and Danelor in Alenora, where they live. Shalecut is set up as the smallest market of all. Sorendel's travelling market comes later. The settlements, quests and people on this page are design.

---

## 1. Blocs of the three empires

### Ranks

The three empires are the **great powers**. Each has a flagship and may have a ruler, who stands above the factions and is not one of them. Every faction below them has one of three ranks (D-038):

| Rank | Who | What it means |
|---|---|---|
| **Major** | Six blocs: one hawk and one trader in each empire | Leads its empire's war or trade. Has a capital, a full questline and a say in war and peace |
| **Mid** | Six blocs, two in each empire | Has no capital, but one craft nobody can replace. Its home is a district or yard in the capital of a major of its empire, one mid per capital |
| **Minor** | The five free peoples | Belongs to no empire. Small towns or camps, one speciality, first jobs and shelter for new captains |

### Solaric Empire *(humans, surface, `Y = 63–130`)*

**Tension:** shipyards, missiles and rail must be paid for, and nobody agrees who pays.

| Bloc | City | What it does | Friction |
|---|---|---|---|
| **Solvaunt** *(major, hawk)* | **Solvarn** | Commands the war fleet and its flagship, garrisons Sky-Gates, runs the naval school | Fights Auremark over war taxes and gate tariffs; distrusts Torveil |
| **Auremark** *(major, trader)* | **Ferracrest** | Runs the Credit exchanges, honey apiaries, ground-to-sky freight and charter houses | Its rival houses quietly hire Raskeel crews to raid each other's convoys |
| **Gantrel** *(mid)* | in Solvarn | Stamps shells, Rack Missiles and railguns, and works the drydocks | Natural partner of Skoldrim; resents fleet paperwork that slows its presses |
| **Torveil** *(mid)* | in Ferracrest | Studies fae crystal inside copper cages and turns it into rugged ship shields | Swaps crystal research with Vesperil while dodging fleet inspectors |

### Koldrun Confederation *(dwarves, mountains and depths, `Y = -64–140`)*

**Tension:** how deep is too deep to drill, and should the holds stay closed or trade?

| Bloc | City | What it does | Friction |
|---|---|---|---|
| **Thrundak** *(major, hawk)* | **Kragmound** | Drives the mega-drills past `Y = -50` into the Lift-Veins and opens Vaults for rare alloys | Clashes with Galdward over cavern safety; its tremors anger Talenis |
| **Ambrund** *(major, trader)* | **Brundpeak** | Ferments honey, brews mead and runs rail freight through the lower passes | Accused by Galdward of selling clan heritage; squeezed on price by Auremark |
| **Skoldrim** *(mid)* | in Kragmound | Casts the `380mm–800mm` guns and runs the great yard, where dreadnoughts are built on rails | Condemns reckless drilling, yet buys the tungsten it brings up; resents what Ambrund charges for the honey in the recoil tubes of big guns |
| **Galdward** *(mid)* | in Brundpeak | Guards the peaks with heavy flak and tries to halt reckless drilling | Blocks Thrundak from opening Vaults; taxes Ambrund's foreign caravans |

### Ilora Court *(fae and fairies, high sky, `Y = 180–320`)*

**Tension:** close the sky, strike the drills, or keep trading while the islands tremble?

| Bloc | City | What it does | Friction |
|---|---|---|---|
| **Talenis** *(major, hawk)* | **Alenora** | Guards the Lift-Rings and wants the dwarven mega-drills stopped by force | Calls Nirelen careless; polices what Vesperil may build |
| **Nirelen** *(major, trader)* | **Lirath** | Runs the lowest open floating port, `Y = 175–200`; sells certified crystal and coolant ice | Threatened with sanctions by Talenis; squeezed by Auremark and raided by Raskeel |
| **Vesperil** *(mid)* | in Lirath | Cuts lenses, tunes shields, beams and Starling missiles, and studies derelicts | Trades crystal cuts and Vault findings with Torveil behind Talenis' back |
| **Danelor** *(mid)* | in Alenora | Sails the court's fleets and their escorts | Thinks Vesperil is full of dreamers, yet needs the metal that Nirelen imports |

---

## 2. Minor factions

They fill the forests, foothills, rivers and mid-sky lanes between the capitals, and give new captains somewhere safe to start.

| Faction | Settlements | What players go there for |
|---|---|---|
| **Fernelis** *(wild fae, giant forests)* | **Mossbough**, **Sapperch** | Light timber frames for scouts and boarding skiffs, wild honey, pollen chaff that blinds seekers. They stayed on the ground when the islands rose, and resent smoke, drills and court ceremony alike. |
| **Trelhaven** *(free townships)* | **Alderdock**, **Reedslip**, **Millbend** | The first hours of the game: starter skiffs, affordable crew, low-tax trade |
| **Bramscree** *(dwarven hill-camps)* | **Shalecut**, **Tinledge**, **Pickstep** | Field repair and rearming in the mountains, starter `100mm–203mm` guns, early defence and cave-in contracts that hint at Vaults below |
| **Raskeel** *(mid-sky outlaws)* | **Boltroost**, **Tinhollow**, **Rivetrock** | EMP ambushes, black-market fences, stolen hybrid blueprints |
| **Sorendel** *(sky nomads)* | Cabled salvage trains, always moving | Vault charts, odd hybrid parts and rumours from every empire |

---

## 3. Settlement spacing

| Tier | Spacing | Settlements | Purpose |
|---|---|---|---|
| **1 — Camps and pylons** | `300–600` blocks | Small Bramscree camps, apiary hamlets, Fernelis perches, mid-sky refuel pylons | Early finds, emergency fuel and repair, first side jobs |
| **2 — Towns** | `800–1,400` blocks | Fernelis villages, Trelhaven, larger Bramscree camps, Raskeel roosts, outer fae islands | Mid-game trade and each faction's specialty |
| **3 — Capitals** | `1,800–3,200` blocks | Solvarn, Ferracrest, Kragmound, Brundpeak, Alenora, Lirath | Horizon landmarks, academies, great forges, drydocks, politics |

---

## 4. Conflicts, trade and quests

### Three flashpoints

1. **The drill crisis** *(border war)*. Kragmound's mega-drills shake the Lift-Veins. Alenora answers with Starling missile strikes on cliffside drill heads, and Galdward replies with flak and `800mm` guns. Drilling also raises regional Strain.
2. **The crystal circuit** *(smuggling)*. Torveil, Vesperil and brokers in Ferracrest swap pure crystal cuts and Vault findings in mid-sky. Talenis patrols and Solaric customs hunt them.
3. **The cloud-lane trade war** *(piracy)*. Rival houses in Ferracrest pay Raskeel crews to EMP-cripple freighters hauling honey, steel and crystal between Brundpeak, Lirath and the human ports.

### Trade corridors

Bulk freight flies. Rift-Windows cost too much crystal for cargo, and Sky-Gates only link major hubs for a tariff ([hyperspace-and-gates.md](hyperspace-and-gates.md)).

- **Amber-Iron Spine:** Ferracrest and Trelhaven (honey, grain) ↔ Brundpeak (tungsten, gears, gun barrels).
- **Cloud Stair:** Ferracrest and Solvarn (copper, brass, timber, glass-sand, grain) ↕ Lirath (cut crystal, lenses, coolant ice, cloud-tea, sweets).
- **Canopy Run:** Mossbough (timber frames, wild honey, pollen chaff) ↔ Trelhaven. Quiet and low-tariff, so smugglers like it.
- **Guard's Stair:** Lirath (metal it imported) and Vesperil (arcane charges) → Alenora, for the ships and missiles that guard the Lift-Rings.
- **Scree Path:** Trelhaven (river timber) ↔ Shalecut (shells for starter guns). Short and small, good for a first skiff.
- **Salvage Loop:** mid-sky derelicts and deep Vaults → Sorendel, Vesperil, Kragmound or a Raskeel fence.

### Crown or Company

There is no single right way to play, and **no good or evil meter**. Each town and people remembers what you did to *them*. Charters and companies are a human invention, but anyone may use them. This is design; the details are proposals.

| Path | What you do | How the world answers |
|---|---|---|
| **The Company** *(greedy)* | Buy a charter, buy cheap and sell dear, own stations, set tolls, corner a good, lend money, hire private gunships | Money and fleets grow fast. So do smugglers, rival companies, angry towns and closed ports |
| **The Crown** *(selfless)* | Escort, rescue, rebuild towns, carry medicine at cost, guard other people's trade routes | Money grows slowly. Free docks, volunteers, gifts, master crafters who work only for you, allies who come when called |

Players can do a little of both. [Great Works](war-and-upkeep.md#when-there-is-peace-great-works), the first contract that lets a captain choose between full pay and thanks, is built in the economy simulation. So far thanks are only counted.

- **Every greedy tool has an answer** that other players can use: smuggling, boycotts, blockades, raids or simply a better offer.
- **Both paths can win everything important.** Neither gets weaker ships. A closed door can always be opened with money: paid access, a bought charter, or Raskeel at a higher price. Standing decides the price and who is willing, never whether it is possible.
- **Two ways to a charter:** earn it in the first human quest, or buy it.
- **Cornering a good** means holding a large share of it. The normal price rules still apply, so the price cannot run away.
- **Players name their own companies.** The game only speaks of a "chartered company". Player companies and lending are later content.

### The Lantern Fair

A festival in peace time (D-060, planned). A town celebrates, and fae and fairies come as guests. Warships fly in formation and guard the barges. That is paid work for fighters when there is no war, beside the [Great Works](war-and-upkeep.md#when-there-is-peace-great-works) for builders and traders.

### First quests

Players start in a small home of [the people they chose](world-and-gameloop.md#choose-your-people), with no faction lock. Once the first skiff flies, from a Trelhaven dock for humans, three questlines open side by side. The wider story is the bible's 0–100 hour trail.

1. **Solaric Empire:** escort a honey convoy into Ferracrest or Solvarn, earn a charter licence, and choose which bloc to work for.
2. **Koldrun Confederation:** relieve a besieged Bramscree camp, win passage through the blast-doors of Brundpeak, and see the mega-drill at Kragmound.
3. **Ilora Court:** trade with Fernelis for a light airframe or cold-proof seals, climb through the clouds to Lirath, and earn a patron while Talenis watches.

## Invariants

- Reputation is tracked **per bloc** and, as a proposal, **per town** too (human duchies count as blocs), never per empire and never as good or evil, so players can play blocs against each other, smuggle for both sides and build hybrid ships from every empire's parts.
- Border fights, market swings and settlement caps are server-authoritative and configurable (D-004, D-008).
