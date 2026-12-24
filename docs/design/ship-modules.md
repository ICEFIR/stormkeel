---
kind: design
area: gameplay
status: draft
last_verified: 2026-12-24
---

# Building Your Own Ship: Modules

## Summary

Players shape their own ships from modules: guns, wings, engines, sails, shields and plates, each in the size, number, length and angle they like (D-044). Only the unique weapons of the flagships cannot be built. It should feel like this: "I built this strange ship myself, and I can see why it flies."

**This is the target design.** Almost none of it works in the game yet; the column "Exists today" in [part 2](#2-the-modules) says what does. Details without a decision may still change.

**Megabuilds, not micro control** ([the rule](vision.md#megabuilds-not-micro-control), D-091). For modules this means: place a part and it finds its supply, equal modules work as one group, and a big ship needs no more care than a small one. The choices that count are size, number, place and shape. Whoever likes to work a module by hand always can, but no module needs it.

## 1. The one idea

**A module is a foot, a body and an end.** You place the foot. You add body blocks, and it grows. You close it with an end block, and it works.

| Part | What it does | Gun | Fiorwing |
|---|---|---|---|
| **Foot** | Holds the module, takes in power, decides the people's look and craft | Turntable | Root with hinge |
| **Body** | Repeat it: more blocks, bigger module | Barrel pieces | Petal rows |
| **End** | Finishes it | Muzzle | Petal tip |

- **Parts that stand still and only span a gap** need no foot: armour plates, struts, sails, energy lines, rails. You click two points and the part joins them, like Create's belts and tracks ([below](#4-free-angles)).
- **Five gestures for everything:** place, add more, connect two points, turn with the wrench, switch with an empty hand. No building menu.
- **Bigger means more feet.** Feet placed side by side join, like Create's fluid tanks. The size of the foot limits how long the body may get.
- **You see it work.** Humans and dwarves show gears and pipes. Fae ships show no machinery (D-024), so their modules show it with light and moving petals.
- **The foot decides the craft.** A fae wing on a human ship works, but much weaker. See the three crafts.

**Each people has its own foot.** The three feet work the same and look their own way, so you see at once what you have.

## 2. The modules

**What you build and what it costs.** Every module weighs something; the last column names the other price of a bigger one.

| Module | Parts | You choose | Bigger costs |
|---|---|---|---|
| **Gun turret** | Turntable, breech, barrels, muzzle | Barrels 1–6, length, bore | Recoil, heat, gunners |
| **Big cannon,** steam guns too | Cradle, breech, [sections](#big-guns-from-sections), muzzle | Bore up to `800mm`, number and kind of sections | Strong recoil, steam, water or flux, a crane |
| **Propeller, engine** | Shaft foot, hub, blades or nozzle | Blades, length, angle | Turning power or steam, noise |
| **Lift** | Lift cores that act as one group | Number, place | Flux. A lost core costs its share of the lift |
| **Wing** | Root, petal rows, tip | Petals, length, angle | Bare flank while open |
| **Sail** | Masts and spars, canvas between two points | Height, width, angle | Easy to hit, slow to turn |
| **Shield** | Projector, crystal, ring | Radius, type, direction | Much flux, recharge time |
| **Angled armour** | Plate between two points | Material, thickness, length, angle | Weight, room inside ([below](#4-free-angles)) |
| **Sensors** | Mast, dish or lens | Height, dish size | Power; seen from afar |
| **Crane, loading** | Rail between two points, bridge, grab | Span, grabs, reach | Turning power, free deck |
| **Steam engine, boiler** | Tank or casing, outlet | Any size, number | Fuel, water, heat; bursts when hit |
| **[Fae engine](#the-fae-engine)** | Heart crystal, rings, mirrors, receivers | Rings `0`–`3`, way of the beam | Ripe crystals, a clear path for the beam |
| **Launch rails** | Rail between two points, lid | Rails, length, rocket or small craft | Magazine room, crew |
| **Energy line** | Line between two points, or laid block by block | Width, way, number of lines | Easier to hit |
| **Crystal beam gun** | Gathering chamber, focusing rings, petals | Number of focusing rings | Flux, heat |
| **Doors** | Hinge or slide, panels | Size, opening way | Turning power, weak spot in the armour |

**How it looks, and what exists.** Only what stands behind "In game" works.

| Module | Humans | Dwarves | Fae | Exists today |
|---|---|---|---|---|
| **Gun turret** | Brass house, fast gears | Iron block, heavy wheels | White, slim, crystal at the back | Nothing that players can build |
| **Big cannon** | Steam cylinders on a slick barrel | Square cast barrel, honey or lava | White barrel, crystal rings | In game: a [deck gun](architecture.md#rounds-in-the-air) on the ground that a player aims and fires, and that breaks armour. The values of an `800mm` gun are listed, but it has no block yet |
| **Propeller, engine** | Brass propellers, steam bells | Twin propellers, lava engine | Crystal ring engines | Nothing that players can build |
| **Lift** | Borrowed crystal in a copper cage | Crystal in a rune-struck cradle | Open crystal | Nothing |
| **Wing** | Copper cooling fins | Iron louvers | Fiorwing: crystal petals | In game: the Fiorwing grows on its foot, opens and shuts, and holds a shield while shut. Vent and Flak do nothing yet |
| **Sail** | Dark red canvas | Iron storm vanes | Light sails | In game: canvas blocks |
| **[Shield](#how-a-shield-looks)** | Warm gold oval | Ember sheets of light | Pale cyan oval | In game: one projector that works |
| **Angled armour** | Riveted brass | Rune-struck steel | White ceramic | In game: [plates between two points](armor-plates.md), and fixed slope blocks |
| **Sensors** | Turning dish, signal mast | Listening horn | Lens on a spire | Nothing that works |
| **Crane, loading** | Steam crane | Gantry on rails | Shells float on light | In game: [a crane that works by itself](cranes.md), only in trials |
| **Engine, boiler** | Steam engines, small to huge | Lava forge engine | Heart crystal with golden rings | Create's own. In game: flux generator and turbine, simple |
| **Launch rails** | Rack Missiles, catapult | Heavy torpedoes | Starlings under lids | Nothing that works |
| **Energy line** | Copper steam pipes | Lava channels or rune lines | Crystal light | In game: a crystal conduit that joins by itself; it carries nothing |
| **Crystal beam gun** | Rings in a brass tube | Rings struck with runes | Slim, open rings of gold and crystal | Nothing that players can build |
| **Doors** | Folding, geared | Thick slabs, chains | Sliding without a sound | Create's bearings work |

**Energy lines** (D-046). Two clicks lay a line, and it finds its own way to what it feeds; whoever likes lays it block by block. Lines side by side melt into one wider band. **Width is how much energy a line carries:** behind a wider one, a big gun or shield charges faster, but it is easier to hit. A cut line means slow charging or none. So you hide it under armour, or lay a second one. The rules are the same for every people.

**The Fiorwing** (D-047, say FEE-or-wing) is the petal wing of fae ships, and any player can build it. Its petals are built from blocks, in steps, on an eight-sided drum with a crystal window.

| Job | Petals | What it does | Price |
|---|---|---|---|
| **Ward** | Closed | A shield over its own flank | Stores the heat of every hit |
| **Vent** | Open | Lets the ship's heat out as golden light | No shield on that flank |
| **Flak** | Open, focused | Spends stored heat in bursts against missiles and small craft | Same bare flank, and a pause after each burst |

The wings of one side are one group and get their job from the helm. A single wing can still be switched by hand.

### What an engine eats

A direction, not built (D-072, D-076). **Every ordinary engine eats something, gives power and leaves something.** An engine is a handful of blocks and runs by itself.

| | Dwarves | Humans | Fae |
|---|---|---|---|
| **Engine** | Rune hearth | Create's own steam engine | [Heart crystal](#the-fae-engine) |
| **Eats** | Lava, from a pipe or tank | Water and coal | Ripe light crystals |
| **Gives** | Turning power | Turning power | A beam; a light wheel makes turning power of it |
| **Leaves** | Cobblestone; the thrifty new engine leaves basalt | Steam | Spent crystals, to plant again |
| **When hungry** | Lava crusts over, runes go dim, the hammer slows | Fire sinks, pistons weaken | Beam grows thin and pale |

- **Short of food, our engines turn slower.** The machines on the shaft then need less too, so the line does not stop. Lift and helm slow down last. Create's steam engine keeps its own rule: it gets weaker, and a line that asks too much of it stops.
- **Empty, an engine rests.** Nothing breaks.
- **Too much is never dangerous.** A full engine takes no more, and the pipe or belt waits.
- **No way round it:** the lava from melting stone must always give less power than the melting cost. Otherwise the stone an engine leaves would feed it for ever.

**The rune hearth.** Runes draw the fire out of the lava and turn a wheel, and cold stone falls out below. A hammer, driven by the same wheel, keeps the runes awake. It gives no power itself. Create's water wheel may be the part that turns, but lava only running past it is not enough: the hearth uses its lava up.

**Flagships** have the same parts, only larger, in the machinery round their heart. So whoever has built the small one understands the big one at sight.

### The fae engine

A direction, not built (D-072). **Put crystals into it, and light comes out.**

| Part | What it does |
|---|---|
| **Heart crystal** | The engine itself. It floats, holds ripe crystals and sends one beam out of the side it points to. Alone it is a small engine |
| **Golden ring,** none to three | Goes round the heart. Each ring makes the beam stronger, as more burners do on Create's boiler. It does nothing else |
| **Mirror and splitter** | A mirror turns the beam and snaps to the next receiver. A splitter shares it between two ways by need. Both can be set by hand |
| **Receiver** | Whatever the beam meets: a thruster, shield, wing or great weapon |
| **Light wheel** | A receiver that gives Create ordinary turning power |

- **It runs by itself** as long as it has crystals and the beam meets a receiver. There is no screen and nothing to tune.
- **Filling it:** garden, engine and crew keep it going: ripe crystals go in, and spent ones are planted again in the [living garden](#a-living-garden). You can do all of it by hand too, or with funnels, belts and arms.
- **A blocked beam is the fault you can see:** something stands in the way, and the light ends there.
- **A broken ring** only makes the beam weaker. Put the piece back.
- **Reading it:** the brighter the heart and the beam, the more power. Create's goggles show the number.

**First version:** heart, rings, mirror, one receiver and the light wheel. Balancing the crystals or sharing power by hand is not in it. Both may come later as an option. The goal stays the same: the engine balances itself.


### A living garden

A direction. In the game so far the crystal grows by day under the open sky, whatever stands beside it. **A light crystal is alive. It ripens only where a garden lives.** It works like bookshelves round an enchanting table:

- **Plant** a spent crystal in soil. It ripens by daylight when living things stand close: flowers, leaves, moss, water with lilies.
- **More kinds, faster.** Each kind of flower counts once, up to a limit. So a garden of many flowers beats a field of one.
- **You see it:** the crystal glows brighter from bud to ripe.
- **Without a garden it only waits.** It stays pale, and nothing is lost.
- **Nobody has to be there.** Bees and fairies help it along.
- **[Fae plants](assets-and-models.md#fae-plants)** (D-078) are in the game, many kinds of one family, and more follow. The light crystal is one of them. In a garden vanilla flowers count as well (proposal).

A small pot garden feeds a small ship. The numbers are open.

### How a shield looks

There are **three major looks, one for each people**, so you know at sight whose shield it is (D-079, D-082, D-094). All are simple and calm: round the whole ship, and nearly unseen at rest.

| What you see | What it tells you |
|---|---|
| **Shape** | One plain oval round the whole ship: fae and human. 32 thin sheets of light with narrow gaps between them, like a honeycomb: dwarven. The gaps are only drawn, and nothing slips through (D-117) |
| **Colour** | Pale cyan: fae. Warm sun gold: human. Deep ember: dwarven. Only a shield of nobody's craft shows its [type](vision.md#5-shields-and-emp) |
| **A hit** | Light that spreads from the place of the hit, at the same speed in blocks in every direction (D-093). On a fae shield it is a soft haze that swells and flows on (D-105; a player who likes rings better sets `faeShieldHits` in `neutron-client.toml`), on a human one it is a ring that leaves a trail. On a dwarven ship the struck sheet lights up with its rune and gives way for a moment, and a heavy blow lights those round it one after the other |
| **How large it is** | How heavy the blow was. An arrow makes a thin ring that dies after some `20` blocks, a shell of 100 mm one of some `50`; one of 800 mm a broad front over the whole ship, with a second one behind it. Then the shield gives way a little where it was hit, and whoever is behind it is shaken for a moment (`shieldShake` in `neutron-client.toml` switches that off). Many small hits never hide a heavy one |
| **How bright it is** | How heavy the blow was, and more if it took much of what the shield still had. So a strong shield answers a small shot calmly, and one that is nearly empty fiercely, with a light that trembles for a second |
| **How it sounds** | Whose shield it is, and how heavy the blow was: brass and steam, iron sheets, or glass. It is heard as the wave arrives |
| **Dimmer, with a slow flicker** | It is weak |

**A shield's look is not its logic** (D-117). For the game every shield is one closed body, whatever its people. It stops arrows, shells and explosions everywhere alike, as long as it has strength left. Only a blast from inside is not held.

**The dwarven shield has a shape of its own** (D-117): a closed body with slanted faces, like a cut gem. Because its faces are slanted, it holds better against solid blows; against energy it is a shield like any other. **Solid** are shells, arrows, railgun rounds, ramming, missiles with an ordinary warhead and explosions. **Energy** are beams, magic and EMP, also when a missile carries them, as the Starling carries magic. How much better is settled with the balance: for now the damage of a solid blow is multiplied by `0.8` (`gem_solid_share` in `shields.toml`), before the usual rules for the shield's type and the angle. Ramming touches no people's shield yet: that is not built.

**How dwarven sheets look:** they are the faces of that one long body, which follows the ship's real blocks, the same 32 for a raft and for a flagship. A very slim or flat ship gets a roomier body. Gaps are `4` blocks wide on a large ship and finer on a small one, down to half a block. Where a shot strikes, the nearest sheet lights up, also when it strikes at a gap. A heavy hit pushes that sheet inward for a moment.

**One side stronger** (D-113, not built): from a crew station the shield can be made stronger on one side, and the other side loses as much. So the crew must know from where the danger comes. Each people's shield keeps its own look.

Small variants by faction and technical generation are a later idea.

**Known gaps:**

- Nobody has measured the slowest tick when many ships load at once, as each new ship is measured in her first tick, nor a battle of a thousand ships with a thousand shots.
- A ship that is first measured for a shot or an explosion is measured again at the start of the next tick.
- With all 4,096 places taken: if a waiting projector is unloaded just as it gets a place, the next one keeps waiting until another place is free.
- If a shot goes on in the next batch and that one brings no more of it and has too little room for answers, the news of its hit is lost. Nothing in the game sends one like that.
- With all 4,096 places taken, players can briefly see a waiting shield before another projector takes the free place.
- What Sable does when it splits a ship by itself is not tested for shields.

### Big guns from sections

All numbers here are a proposal. A big gun is a row of sections that can be read from outside. It starts with cradle and breech and ends with the muzzle. You choose what goes between.

| Section | More of it | Dwarves | Humans | Fae |
|---|---|---|---|---|
| **Damper** | Less recoil | Honey behind glass (D-048) | Steam buffer with a gauge | Crystal ring that takes the kick |
| **Water jacket** | Cools faster | Dark, moving water behind glass (D-068) | Copper jacket with a sight glass | Crystal ring that turns from cyan to gold; needs no water |
| **Plain barrel** | Faster shell | Cast iron | Riveted steel and brass | White ceramic |

A gun driven by steam cylinders or coils has them in place of plain pieces.

**The blocks of a gun are the gun** (D-103). This holds for every gun of every people. Plain pieces and coils give the shell its speed. Speed, weight and shape of the shell give the energy with which it hits. That energy decides how deep it goes, how wide a hole it tears and what it costs a shield, so a faster shell of the same kind always goes deeper. Dampers, jackets and brake decide recoil, aim and cooling. A block that is shot away is missing from the next shot on, and counts again once it is mended.

**Not built.** Today a shot takes its values from a table by the make of its gun, and the blocks only look. A shell that has lost speed on its way goes less deep, but a gun with a higher muzzle speed does not go through more armour.

| Block | Does | What one sees when it is missing *(proposal)* |
|---|---|---|
| **Plain piece** | Guides the shell for longer, so it leaves faster | A shorter barrel; the shell drops sooner and goes less deep |
| **Coil or steam cylinder** | Drives the shell on, far more than a plain piece | One light or puff fewer runs along the barrel; the shell leaves slower |
| **Damper** | Takes part of the kick | The barrel slams back, the ship jolts, and the next shot strays |
| **Water jacket** | Cools the barrel | The barrel stays hot for longer. The next shot waits only if the gun has to cool down first |
| **Muzzle brake** | Sends smoke out to the sides, which pulls the gun forward | All smoke goes ahead, and the gun kicks harder |
| **Breech** | Holds the charge | The gun does not fire |
| **Shell** | Heavier hits harder. *Proposal:* pointed goes deeper, blunt tears wider | Nothing to fire |

| Sections | Damper: recoil left | Water jacket: cooling time |
|---:|---:|---:|
| `0` | `100%` | `100%` |
| `1` | `72%` | `80%` |
| `2` | `65%` | `65%` |
| `3` (most) | `58%` | `55%` |

| Plain sections | `3` (least) | `6` | `9` | `12` |
|---|---:|---:|---:|---:|
| Shell speed | `70%` | `85%` | `95%` | `100%` |

**The limit is twelve sections on one barrel,** all kinds together. Every damper or jacket takes the place of a plain piece. A full one also weighs as much as two plain ones, so the gun turns more slowly.

**Lengths at `800mm`:** a plain piece is `4` blocks long, a damper or water jacket `8` and the muzzle `5`. A barrel of `8` blocks counts as two plain pieces.


**Heat** (D-096, not built): a gun that fires while still warm must cool down completely before it fires again. This holds for every gun of every people. Loading and cooling are two numbers of a gun, and it cools while it loads. A cold gun can thus strike twice, as fast as it is loaded, and then needs a long breath. A shot from a warm gun adds a whole cooling time to what is left of the last one.


| Example | Plain, damper, jacket | Speed | Recoil | Cooling time |
|---|---|---:|---:|---:|
| **Far and hard,** up to `460mm` | `12`, `0`, `0` | `100%` | `100%` | `100%` |
| **Fast and gentle** | `6`, `3`, `3` | `85%` | `58%` | `55%` |

An `800mm` gun always needs at least one damper. A gun never fires faster than it is loaded. More jackets help only while loading takes less time than cooling; behind a slower crane they do nothing.

**The liquid shows the state:**

| You see | It means |
|---|---|
| Honey squeezed to one end, then flowing back | The gun has fired and is returning |
| Water boiling, steam from the vents | Cooling; each jacket boils away `140 mB` a shot |
| Half-empty glass | It cools or damps less |
| Empty water glass | The gun fires on by itself, but cools as slowly as without a jacket |
| Empty honey glass | The full kick goes into the ship |
| Cracked glass, a puddle below | A hit. The glass is the weak point. After some seconds the jacket shuts itself, and the crew mends it. Closing the valve and mending by hand is faster |

## 3. What stays unique

A few great weapons belong to one flagship each, and nobody can build them in pieces. Players build lesser ones from the same kind of parts.


## 4. Free angles

**Parts that stand still: connect two points.** Hold a plate, click one block edge, then another. The plate spans between them, and the angle comes by itself. The next plate snaps to the edge of the last one, so a whole sloped side grows plate by plate. Struts, sails, energy lines and rails work the same way.

- **Points** are the edges and corners of blocks, so both sides of a ship match without measuring.
- **A plate can have a stepped face:** one sloped plate for armour and shots, with a relief of small tiles for the eye. Later the other peoples get a pattern of their own.
- **Thickness is yours to choose:** light, normal, heavy or massive, which is a quarter, a half, three quarters or a whole block. Thicker means more protection, weight and cost. The plate grows outward, so the rooms behind it keep their size. The angle table below multiplies the thickness.
- **Length has a limit** for each material, and a longer plate costs more of it.
- **Both ends must hold on to something.** A plate that loses one end hangs and creaks for a few seconds, then falls; mend the end in time and it is saved. If both ends are lost, it falls at once.

**Parts that move: foot and wrench.** Petals, shutters and turrets stand on a foot, and each click of the wrench turns them by one step. Turn one petal or shutter and its whole row follows; sneaking turns only the one (proposal).

The steps are `15°`, so petals on both sides match. Finer steps come later as a second setting.

**You see it before you build it:**

| Moment | Parts between two points | Parts that move |
|---|---|---|
| **Aim** | The point you aim at lights up | The part you would turn lights up |
| **Before you decide** | After the first click a see-through ghost of the real plate follows your aim and snaps. The wheel sets its width. It shows length, angle and cost | You see where the petal or turret will swing, and what is in its way |
| **It cannot be done** | It says why in a few words | The same |
| **Several pieces at once** | Plates and lines go on from the last edge | Drag along the barrel or wing: a see-through run of pieces shows length and cost, one click builds it |
| **Do it** | The second click builds exactly what you saw | The wrench turns it exactly as shown |

You can cancel at any time.

**What an angle does.** A flat hit glances off. The armour code of the simulation already works like this, and the [plates](armor-plates.md) stand in the game. For an ordinary armour-piercing shot that comes in level and hits an intact, thick enough plate, with some angles as examples:

| Plate leans back | Counts as thick as | Plates needed for the same height | Glances off |
|---|---:|---:|---|
| `0°` | `1.0×` | `1.0×` | No |
| `30°` | `1.2×` | `1.2×` | No |
| `45°` | `1.4×` | `1.4×` | No |
| `60°` | `2.0×` | `2.0×` | Dwarven steel only |
| `75°` | `3.9×` | `3.9×` | All materials |

**Why it is no free win:**
- **Thickness is paid in full.** The same height needs just as many more plates. Glancing off is the only gift.
- **It works from one side.** A shot from above can meet the leaning plate flat.
- **It eats room** for crew, engines and magazines.
- **Some shots need more.** Against railguns a plate must lean `10°` further, and very big shells do not glance off plates that are too thin for them.
- **The ends are the weak points.** Lose one, and you have seconds to save the plate.

So there is a real choice: steep and narrow against guns ahead, or upright and roomy against attacks from everywhere.

### People at moving parts

Whoever stands on a part is carried along and turns with it, also out over an edge. Whoever is beside it is pushed gently aside. No part ever crushes or hurts a person. One rule holds for every machine, on the ground and aboard, in battle or not:

1. Everybody at a machine aboard is counted in the ship's own frame, their place and the part's from the same moment, so the speed of the ship cannot matter.
2. All machines that touch the same people are one group, and a group makes its step as a whole or not at all.
3. Before the step it is tried for everybody in the group, riders, people beside it and people in a jump, with the very calculation that then moves them; if one of them would be left in a part, in a wall or over a deep drop, the whole group stays.
4. After one second of waiting, one person at a time is put on good ground near by; groups take turns, and whoever finds no place waits a second before the next search, also after a leap.
5. If there is no place, the group stands until there is one.

- **One group** is every moving machine within about 8 blocks of the same person, whether it touches them or not.
- **A deep drop** is more than 3 blocks.
- **One exception:** with only a drop and no ground within 6 blocks the machine goes on and pushes them. Otherwise a perch would hold a gun for ever.
- **A place** always has ground under it. Nobody is put into the air, so somebody who hovers where a part has to go holds the machine until they leave.
- **A gun held by somebody does not fire.** It asks before the shot whether its kick has room, not during the kick.
- **What this costs:** neighbours stop together, and a crowd holds a machine for a second or more per person.
- **What others see:** the server alone decides who rides on which part and where on it, and tells whoever sees them, only when that changes and within the byte budget of each player. Their computer draws them on that part and lets the crosshair find them there, so one hits what one sees. Where the game itself has them is never touched, and every hit is decided as before.
- **The first seconds:** the game first measures a player's delay after 15 seconds. Until then a far player may be seen a little off their spot.

The rule was tried with a real player on ships of up to 19 blocks a second.

### Turrets with sloped plates

This is a proposal and not built yet. Blocks and steps give a turret its shape. Sloped plates are armour parts on top of that, and they turn with it. A shot is tested against the true angle of the plate at that moment, so a gunner who turns the thick front to the enemy is better protected.

- **Blocks in its way** stop it, and it shows which ones.

## 5. From the first skiff to your own dreadnought

| Step | New modules | How you learn it without a text |
|---|---|---|
| **First skiff** | Boiler, propeller, lift, one small gun | A wrecked skiff near home lacks one propeller blade. Add it and it turns |
| **Escort** | Turret, doors, armour plates | A yard worker joins two edges with a plate. Practice shots at the range glance off or stick |
| **Cruiser** | Shield, wing, sensors, launch rails, sail | A fae wreck with a wing that opens on one side only |
| **Dreadnought** | Big cannon, crane, bigger engines | Your gun outgrows your arms: shells get too heavy to carry, so you want a crane |

- **Every module has a tiny version that works.** Nobody has to save up to try one.
- **Unfinished looks unfinished.** An open barrel shows its raw edge, so the next block explains itself.
- **Each people starts with another favourite:** humans with the propeller, dwarves with the gun, fae with the wing. What you may build never depends on your choices in the story.

## 6. How the game tells you what is wrong

**A block may always be placed. A module with a fault does not run, and it shows why.**

| Fault | What you see and hear |
|---|---|
| **Hangs in the air** | The loose blocks tremble and crumble dust |
| **Hits something when it turns** | It moves slowly to the spot, stops with a clank, and the two blocks flash |
| **Too heavy, too little lift** | She stays on her struts and groans. Goggles show weight and lift as two bars |
| **Leans to one side** | A water level at the helm, and she really tilts, until you correct her at the helm or an automatic control does ([flying](ship-control.md)) |
| **Too little power, too hot** | Slow gears, red glow, steam |

**Planned in two steps:** a quick check of one module while you build, and a full check of the finished ship in a dock. The checks for our own ships already find loose blocks and contacts of moving parts, but only outside the game.

## 7. What comes first

1. **The Fiorwing.** It grows, moves and holds a shield in the game; its other two jobs are missing. It tests what every moving module needs: a foot, growing, turning, and a check for contact.
2. **The [armour plate](armor-plates.md)** between two points. It is in the game.
3. **A small gun turret,** which also needs aiming, ammunition and damage.

**The smallest useful wing:** one foot, one petal of three to eight rows and one tip. The wrench turns it in steps, and a lever opens and closes it. It stops and shows the spot when it would hit something. It works on a flying ship and is still there after a restart.
