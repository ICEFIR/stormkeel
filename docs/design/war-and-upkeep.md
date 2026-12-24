---
kind: design
area: gameplay
status: draft
last_verified: 2026-12-23
---

# War and Upkeep: What a Player Notices

## Summary

A great ship wants care, a war is a chance with a price, peace has work of its own, and a tense town can be helped. This page says in plain words what that means for a captain.

**What is built.** Today all of it is only numbers in the economy simulation, which plays five kinds of captain for hundreds of hours. Nothing here is something a player does in the game yet, and although this world [moves while somebody plays](world-and-gameloop.md#the-worlds-clock), players see nothing of it so far. The numbers stand in `config/balance/economy.toml`, those of relief and Strain in `factions.toml`. `just sim-econ-soak` reads them from there. The mod carries them inside its native library, so a server with other numbers needs that library [built anew](balance-and-simulation.md#1-data-driven-balance-specs-configbalance); a settings file for them does not exist yet.


## When factions go to war

**In the simulation today,** every war changes this:

| Who you are | What changes with every war |
|---|---|
| **Fleet admiral** | More and better paid work, but all costs of that work rise by `5%`. A war is still worth it, less than before. The bonus pay stops growing at six wars; the costs do not |
| **Bounty hunter** | The same higher costs, and `60` Credits an hour, more with a bigger ship |
| **Privateer** | The same higher costs, and `80` Credits an hour, more with a bigger ship |
| **Trader** | All cities use more goods, so good cargo pays better. No extra costs |
| **Factory owner** | Cities use more shells and missiles. No extra costs |

The war pay comes every hour, whatever the captain does, and no faction pays for it.

**Planned for the game:** the majors at war pay it from their war chests. A bounty hunter is paid for every raider captured. A privateer carries a letter from one side and sells it what was taken from the other.

## When there is peace: Great Works

Towns build when no war needs their yards and crews: a harbour, a rail viaduct, a Lift-Ring hall. It is work for captains who do not live from fighting.

**In the simulation today:**

- **A building site needs `400` parts and has a budget of `32,000` Credits.** Nothing is paid beyond that. When the last part arrives, the building stands and the contract is over.
- **Factory owners make the parts** for `50` Credits each. The town brings the material.
- **Traders carry them** from the nearest workshop for `30` Credits each. The voyage takes hours, and the parts fill that much of the hold until they are handed over.
- **Full pay or thanks.** A captain can also carry at cost, for a quarter of the pay. That captain gets thanks from the town as a number, and nothing uses that number yet. The simulated captains always take the full pay.
- **The fewer wars, the more sites:** three at once with no war, two with one war, one with two. When a war begins, the oldest sites go on and the others rest. A resting site goes on when peace returns, or when an older one is finished, even during the war. From three wars on, all of them rest. The shipped world starts with three, so nothing changes there as long as those wars last.
- **No price moves.** The town owns the parts, so nothing is bought from a market.
- **A load that never comes** is given up after two days. Its parts lie in the workshop again for someone else.

**Planned for the game:** the building grows with every delivery, so everyone can see what they helped to build. Towns remember who worked for thanks: standing stays, and with enough of it come better prices.

## Helping a tense town: relief

Drills make the ground shake, and Strain rises. Every town has its own: mining towns grow tense, other towns stay calmer, and fae towns are calmest. When Kragmound gets too tense, the drill crisis begins, and with it a war between dwarves and fae.

**In the simulation today:**

- **A tense town asks for relief** once its Strain passes `0.40`, which is `2` on the bible's scale. Kragmound gets there after about `73` hours.
- **A captain brings food and medicine** from the nearest town that makes honey. To Kragmound that takes `6` hours, and the goods fill part of the hold.
- **Every delivery helps the same,** whatever the size of the ship. Each captain can have one on the way, and a town accepts eight at the same time.
- **It pays a little:** half of what a building site pays for the same hold space.

| Who helps Kragmound | Deliveries in 24 hours | What happens |
|---|---|---|
| Nobody | `0` | The crisis comes after about `167` hours |
| One captain without a break | `4` | It comes after about `250` hours |
| A group | `7` | No crisis in `500` hours, but Strain still rises slowly: this only buys time |
| A group, such as four captains twice a day | `8` | It does not come, as long as they go on |

- **A war that has begun cannot be ended this way.** Help has to come before the crisis. Later deliveries calm the town, but a war that the crisis started goes on. An older war, like the one between Thrundak and Talenis in the shipped world, can still end while Kragmound stays calm.
- **Others' peace is no disaster for a fighter.** In the shipped world such a group costs an admiral about `5%` of the savings after `500` hours, and a bounty hunter less than `1%`.

**An hour here is an hour played.** The [world's clock](world-and-gameloop.md#the-worlds-clock) stands still on an empty server, so no war begins while everyone is away.

**Planned for the game:** the harbour shows how tense the town is and what the last deliveries did, so that everyone can see whether the help is enough or only buys time.

## What stays fair

- **Money keeps its worth.** All captains together earn at most `1.65` Credits for each Credit they spend. A test holds this after `100` and `500` hours, with none to four and with seven wars.
- **First ships come in time when a world starts with up to four wars or with seven.** The shipped world starts with three. Escort, cruiser and dreadnought then stay within [their hours](balance-and-simulation.md#b-100-hour-macro-economy--empire-war-soak-just-sim-econ-soak). With no war or one, it is Great Works that bring traders and factory owners their dreadnought in time as well.
- **Peace is no gold mine for fighters.** After `500` hours every kind of fighting captain has saved more with three wars than in peace, on average over five test worlds.
- **Nobody has to fight.** Traders and factory owners never pay for a war.

**Two numbers that are easy to mix up:**

| Number | What it compares | Today |
|---|---|---|
| **Earned per Credit spent** | Everything all captains earn with everything they spend. It tells whether money loses its worth | About `1.5` after `500` hours. The limit is `1.65`, and a test holds it |
| **Gap between the richest and the poorest kind of captain** | What a bounty hunter has saved with what a trader or a factory owner has saved | About nine times after `500` hours and three wars, seven times with seven wars. Measured only: no limit and no test yet |

## Later

Real losses are still missing: more raids on the lanes near a war, cargo that can be lost, and a sunk ship that costs part of her price even when insured.
