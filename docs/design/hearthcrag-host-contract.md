---
kind: design
area: sim
status: draft
last_verified: 2026-12-22
---

# Hearthcrag — Contract with the Host

Hearthcrag (`sim/hearthcrag`) is our ship engine · D-019. This page is what it and its host build against. The host is the Minecraft side, first the Create-on-ship level. "Cell" means a block position in the ship's own coordinates. `tests/ground.rs`, `tests/host_ready.rs`, `tests/lives.rs`, `tests/round_four.rs`, `tests/saving.rs` and `tests/stress.rs` check the engine's side.

## Who owns what

| Thing | Owner |
|---|---|
| Blocks, block entities, items, fluids, riders, saving | Host, always |
| Position, attitude, velocity, spin of a ship in the world | Engine, from a successful `insert` until `remove`, `park` or a failed step |
| A ship being captured or built | Host, all of it; nothing moves yet |

- One world of the engine per dimension.
- The engine's `Character` is a test figure. Riders are the host's.
- **Which blocks to send.** Every cell sent is a full solid cube with weight. Leave out torches, shafts and other blocks that should not collide. Cells hold together where they share a face, whatever they are made of.

## The bridge from Java

`dev.projectneutron.neutron.ship.EngineWorld`, in the ship module `ships/`, is the only way in; `sim/neutron-ffi/src/ships.rs` holds the layout of its buffers. So far it can open and close a world, insert and remove whole ships, change their blocks, shoot them, steer, push, step, tell what the ground is, and read poses, cells, splits and records. Whether collisions break blocks is said when a world is opened. The ship module measures a hull once, at launch: blocks placed or broken aboard in flight change neither its weight nor its shape for the engine until it is launched anew. It gives the engine no ids for parts and decides itself what a hit has cut off, because the level also knows the stairs and chests that hold pieces together. For now a piece of up to a tenth of the ship is lost, a larger one stays with the ship though nothing holds it, and none flies on by itself. Of a ship in several pieces the engine gets the largest at launch; the others fly along without weight and touch nothing. Ships crush each other. The strength of a block follows from its hardness and its blast resistance, with plain stone as 1; armour counts 4, and the data map `neutron_ships:hull` sets strength and weight for any block or tag. A crushed block drops nothing, but what it held does. The blocks of a large ship are read over several ticks, a fixed number of steps in each for all ships together, and then its hull is built on the `Slipway`. Until it joins it neither flies nor is pushed. What is shot away meanwhile is told in the tick of joining, or the ship is read again if that is too much; a parked one is read the earlier, the larger it is. A parked ship is not in the engine. It is put there before a moving ship could reach it within a second, holds its place against the blow, and leaves again after two quiet seconds.

- One crossing per tick for all ships of a dimension: at most 256 ships that the host brings in and 1,024 with their parts, 1,024 commands, 64 rough sections of the ground and 8,192 other entries about it, 64 batches of changes with 8,192 cells, 1,024 loads and 1,024 ties in all. More is refused, never cut off; `roughLeft`, `plainLeft`, `batchesLeft`, `setsLeft`, `loadsLeft` and `tiesLeft` say what still fits.
- A world belongs to the thread that opened it, which must be a platform thread.
- The ground of a tick is taken before its commands: whole sections first, then single cells. So read a section in the tick you send it, and report every change of a cell from then on.
- **Memory.** After a few ticks of the same kind, a tick without news about the ground takes no memory from the system, in Java or in Rust. Neither does the work on news: reading, checking and sorting. Only ground that is new in the world does: 512 bytes for each layer of a section that was the same everywhere and is not any more. A section has three: its blocks, those that never break, and the cells next to a block, of its own or a neighbour's. So sending or changing a section that is rough already takes nothing, forgetting one hardly ever does, and a solid section among empty ones takes 26. The limits per tick bound it. A new place also makes the table of sections grow now and then, a ship takes a larger copy when it first comes near ground or gets faster, and one that is stuck looks again after each change.
- **Changes of ships** come after the ground and before the commands, batch by batch. `edit` sets cells to what the level has now and may name the cell of the helm; `damage` shoots cells away. A batch happens whole or not at all. One that is refused stops neither the others nor the tick: the result names it, its reason and the first bad cell. Then level and engine differ, so the host undoes the change or takes the ship out, and logs it once for each ship.
- **What moves with a ship** and is no block, such as a petal while it opens or a turret, is a load: a weight with its middle at a point, how hard it is to turn around that, and the cell that carries it. Take the blocks away and set the load in the same batch, move and turn the load every tick, and at the end put the blocks back and take the load away in one batch. The weight, the middle and the whole inertia tensor of the ship then stay as they are at both changes: the middle to 1e-12 blocks, the tensor to 1e-11 of its largest entry, and after it closes all are exactly those from before. The ship keeps its speed and its spin. `Moving` adds up the cells that leave, with the weights the ship had for them, and `load` turns the result. The engine takes any six entries of the tensor, on ship axes, that some spread of that weight within 1,280 blocks could have, and refuses others. **Cargo and fuel** may be a point, without inertia of their own; a wide part may not, or the ship spins far too easily: with a disc of 33 × 33 on a foot of 3 × 3, 14,600 times. Such a thing pushes nothing and touches nothing while it moves, and the air sees only the box around the blocks.
- **What hangs on a block,** such as a plate, comes with the ship or in a batch: `tie` hangs the blocks set just before it on one block, under a key. `fallen` names the ties that fell in a tick. See Plates.
- The result of a tick also names splits and ships that ended, and how many blocks fell off. A second call tells the cells: `cells` for a ship, section by section, `lost` for the blocks, each with whether contact crushed it, and `dug` for the cells of the ground that ships crushed. Blocks that a batch took away are not among them; one that it set and a crash broke in the same tick is. All of this can be read until the next tick, also if the ship was taken out meanwhile. On our workstation, with other work running, two hollow ships of 66,000 blocks that ram each other at 60 m/s each take 12 ms a tick on average and 24 at worst; at 150 m/s 14, and once 52.
- **Cost** of a petal of 660 blocks that opens or closes on a hollow ship of 310,000 blocks, through Java, on our workstation: 0.2 ms in the air, and about 4 ms, rarely above 20, while all of the ship's flat bottom rests on the ground, because it looks for all its contacts again. It takes no memory once that has happened before. Damage and splits do.
- Every ship tells whether it waits, and which cell is inside it. A ship is moved by taking it out and putting it in again elsewhere.
- The results are one view that the next tick changes. Copy what you want to keep.
- **A large ship joins in two steps.** `Hull.build` makes the hull from its blocks on any thread, without a world. `join` then takes some microseconds, whatever the size. A hull joins once, is used up even if the ship is refused, and has to be closed if it never joins. `insert` does both at once, for small ships.
- **`Slipway`** builds hulls on one thread for the whole server. The tick of joining is fixed when a ship is laid down, by sizes alone: 200,000 blocks count as one tick, at most 4 ships join in one with no more blocks than that together, or one larger ship alone, first come, first served, and never in the tick of laying down. At most 512 may wait. The host takes each ship in the very tick it is due, in the order they were laid down, or calls her off. A hull that is late makes that tick wait, which `waits` counts. What changes aboard in between goes to `edit` or `damage` in the tick of joining, so the ship has it before she moves. If that is more than a tick takes, or a block outside the box of those the hull was built from, call the launch off and begin again: the engine would refuse it and she would move without it.
- **Cost** of joining, through Java, on our busy workstation, at 230,400 and at 500,000 blocks: 0.05 ms, at worst 0.15, and 0.2 to 0.3 ms for her first tick. Building takes 3 to 8 ms beside the tick.
- **Refused** input changes nothing, and the world goes on. If one `steer` or `push` is refused, only that one is missing, and those before it stay for the tick; if the native side refuses a tick, none of its commands happens and no ship moves. After a **fault** only `close` works. Until ships can be restored from their records, they stand still at their last pose then.
- Positions are those of the ship's own (0, 0, 0), velocities those of its centre of mass, which comes with every pose. Draw a turn around that centre.

## Capture and hand-over

1. The host opens a `Snapshot` of the ship's box, copies some sections each tick, and reports every change with `changed`.
2. A worker builds the hull. A refusal names the reason. Nothing has changed hands.
3. On the tick that takes over: `catch_up`, then `insert`. If either refuses, the host still owns everything; it drops the snapshot and may start again.
4. Blocks may be in pieces, from the start or after late edits. The ship then parts in its first step, if there are ids for its parts.
5. A change outside the snapshot's box is not in the copy. If it belongs to the ship, start again.
6. For later, if it is cheap: the ring of chunks around a new ship should be active before players can drop things from it. Today this took up to 70 ticks for 41 small ships in game tests. Until then, what goes overboard is hidden, and it arrives in the world late, once.

## Terrain copy

Owner: the host for the level and the reports, the engine for its copy.

- Before every `step` the engine's terrain equals the level's blocks in all sections that were sent, with every reported change up to then.
- **Ground comes by section** of 16³ cells, in the bit order of `Hull::section`. The world starts with `Terrain::unknown(height, strength)`: nothing is known between these heights, given in sections, and nothing is there beyond them. `World::send_ground` says what sections hold, all empty, all solid or 64 words, or that one is no longer known. It is needed only near ships, and ships may be any distance apart.
- **Later changes** go cell by cell to `World::edit_terrain`, before `edit` and `hit`. All of a call happens or nothing, the last entry for one cell counts, and ships that are not near notice nothing. A change in a section that was not sent is left out, because the section will have it. So neither the order of sections nor that of changes to different cells matters. `World::terrain().get` reads a cell.
- Send what changed in a tick in one call where the order allows it. On our workstation, with 100 ships around, one call with 10,000 cells takes about 0.5 ms, and 200 calls of 50 cells about 3 ms. 64 rough sections with 200 empty or solid ones take about 1 ms.
- Some code writes sections without telling anyone. So the host also compares a few sections per tick and reports what differs. A missed change is late, not lost.
- Ships within about 3 blocks of a change look for contacts again, whether it matters to them or not. The ones further away do so only if a new block may come within their reach. A ship whose pose the host changed since the last step, even for a moment, looks again wherever the change is; that is harmless.
- A cell may be placed inside a ship. The ship is pushed out slowly, or blocks break where the two press on each other. Cells deep inside may stay there until it has moved away. Do not place blocks inside ships on purpose.
- What a step crushes is gone from the engine's copy. The host removes that cell's present block right after the step, drops its contents, and does not send the change back. To keep a block, it sends the cell again.
- **A ship waits** while something within its reach is not known: it stays where it is, keeps its motion and loses the forces of that tick, and `Body::waits` says `Unknown`. The reach is about 7 blocks for a slow ship and 135 for the fastest. Other ships pass through one that waits. The host tells the player if this lasts. **No hull ever moves into ground that is not known**, not even after a hard blow: the ship stops before it, up to a quarter of a tick early, touches nothing for the rest of that tick, and then waits with the speed it had.
- **A ship that enters inside the ground** does not move either: `Waits::Inside` names a cell. Lying exactly on a block is no overlap. Lift the ship or take the block away. This holds only until the ship has moved for the first time; its record remembers that. Parts of a ship that has moved have moved too.

Test: a chest is placed under a landing ship in the tick that crushes its cell. Its items exist exactly once, and level and copy are equal. A cell changed by a direct section write is found by the sweep.

## One tick

The order is fixed, once per server tick:

1. The host's machines and players have run. Their results are collected.
2. `edit_terrain`, then `edit`, then `hit`, then loads, then pushes and forces. Loads move the centre of mass that a push turns the ship around. If two hits name the same cell, the first gets it.
3. `step`.
4. The host reads the result and applies all of it before any machine runs again.

- Changes the host makes while applying a result are not sent back. What they cause (a torch falls off) is an edit for the next tick.
- Poses belong to `World::tick`.
- `push` spreads its impulse evenly over the tick, so a thruster does not jolt.

## Edits

- `edit` takes the final material of each cell, 0 for none, anywhere in the box the ship was built for. The last entry for a cell counts, but every entry has to be valid.
- **All or nothing.** If a cell is refused, nothing has changed, and every bad cell is named with its reason: `Outside` or `BadMaterial`. `Empty` means no block would be left; call `remove`.
- What an edit or a hit cuts loose parts in the next step, also from a ship that waits for the ground. After a step every ship is one piece, unless a split waits: because ids or room ran out, see Identity, or because too much breaks at once. Mostly a look close to the lost blocks shows that all still hangs together. Where it does not, the whole ship is searched, about 10 ms for 310,000 blocks in a box of 5 million cells. In one tick that is done for boxes of 6 million cells in all, but always for one ship. The ship that has waited longest is first, of equal ones the one with the lowest id. A search ends the wait, whether the ship breaks or was whole after all. One for which ids or room do not suffice is passed over and keeps its place. So a ship waits at most for as many ticks with room for it as there were ships when it began, whatever the others do. One without enough ids or room that only seems to be in pieces is found out when a tick has work to spare, or else once there are ids and room; until then `Hull::in_pieces` stays true. How long it has waited is in its record, so a world that was stored goes on with the same one.
- `Hull::room` is that box, rounded up to 8 blocks. A severed part's is only as large as the part and does not start at 0. To build beyond it, build the hull again with `Hull::build_in` in a larger one and use `Record::restore_anyway`.
- Blocks that are not sent neither hold, weigh nor collide: two halves joined only by a shaft are two ships. If their weight matters, make it a load.

## Plates

A tie hangs blocks on one block of the hull, under a key that is the host's name for it on this ship. Through the bridge `tie`, in the engine `World::change` or `Hull::tie`.

- They weigh, collide and break like other blocks, but **hold nothing together**: two halves joined only by a plate are two ships. They do not count towards the sizes that decide what stays a ship.
- **When the block they hang on goes, all of them fall** in the next step, through the bridge in the same tick. `wreckage.fallen` gives ship, key and blocks, `fallen` ship and key. They are not debris and not among the `lost`. They stay if a block is in that cell again by then, or if the tie names another one.
- **When it leaves with a part,** they go along under the same key. On a fragment they fall, reported like the others.
- A block belongs to the tie that named it last. A tie with a key that is there replaces the old one, and blocks of that one that are not named again are hull. Loads have keys of their own.
- **A tie belongs to the block it hangs on, not to its own blocks.** It may have none, because neighbours named them all, or lose all of them; blocks only add weight and shape. It ends when its block goes, and is told exactly once, or when the host ends it: `untie`, in the engine a tie without `to`. So a host that takes a plate away itself ends its tie too. The ties of a ship that ends are not told one by one.
- Refused, with the cell: a tied cell without a block or with one that carries others, and a carrier that is not there or hangs on another itself. So a plate on a plate is tied to the block at the end of the chain, which may carry any number.
- A plate that needs a hold at both ends is the host's to watch: a tie knows one block.
- **Cost** with 3,000 plates of 49 blocks on a hollow ship of 309,000, through Java, on our workstation, with other work running: a plate that falls or is set again 0.02 ms, a hundred at once 2 ms, cutting the ship in two about 19 ms, against 13 with the same blocks as hull. It takes memory; a tick in which no plate changes does not.
- Ties are not in the record. Name them again after loading, like engines, helm and loads. When the last blocks of a ship are lost because it ends, those that hung on it are among them.

## Splits

- The engine splits inside `step`, and the host cannot refuse. The host applies a split in full or not at all. A part it cannot house yet goes to `park`, stays unharmed and is tried again.
- What stays, the new parts and the lost blocks are together exactly the cells from before, without overlap. A cell is at the same place in the world before and after, and keeps its ship coordinates.
- The piece with the helm keeps the id, `Motion::helm`, if it has at least 64 blocks, else the largest one. The host names the cell of the helm and does so again after loading, like the engines. Each piece of 4,096 blocks or more becomes a ship. Of smaller ones, the two largest with at least 64 blocks do. The rest is debris. Of equal pieces, the one with the lowest cell comes first (y, then z, then x). One break is decided once. If too few ids are left for the parts, the whole split waits, debris included.
- `Body::hull().section` gives the cells of any piece: 16³ cells as 64 words, bit `y << 8 | z << 4 | x`.
- An engine goes with its cell and ends with it. A load goes with the cell that carries it, which need not be the cell it is over: a contraption can hang from its bearing. If that cell is lost, the load stays with the ship.

### Riders, loose items and unsent blocks

Owner: the host. The engine supplies the cells.

- There is no "below", so a ship's roll does not matter. A rider, mob or loose item aboard goes with the piece that has the nearest remaining cell, measured in ship coordinates from the feet or the middle to the cell's cube. Ties go to the lowest y, then z, then x. If none is within 2 blocks, it goes into the world with the ship's speed at that point.
- Unsent blocks that touch by a face hang together. Each goes with the remaining cell it reaches in the fewest steps from block to block; same ties. A group that touches no remaining cell drops as items, contents included.

Test: the same cut at a roll of 0, 90 and 180 degrees, with a rider, an item, a torch, a full chest and a mast of fences. Everything exists exactly once, on the same piece each time.

### Pending ticks, machines and networks

Owner: the host. The engine reports a split once and changes nothing until the next step.

- **Stored moves, derived is built again.** A scheduled block or fluid tick moves with its cell and keeps its due time, priority and order; with a lost cell it ends. A block entity moves with all its data, or drops its contents. Positions stored inside moved data are moved too; a reference to a block on another piece is cleared. Networks are dissolved and built again from the block entities of each piece.
- **All at once,** after the step and before any machine, tick or player acts. If a part of it fails, nothing is applied and all pieces are parked. While a split waits to be applied, nothing on that ship changes its blocks or contents. A save then holds the records and block lists of all pieces, the contents undivided by ship cell, and the list of lost blocks with how each was lost; loading applies the split again. That list is the host's: the engine reports each lost block once and does not keep it.
- **Tanks and vaults** across the cut are divided first. Surviving blocks are filled first. Items that fit nowhere drop. Fluid that fits nowhere is lost, which takes destroyed tank blocks: the host shows it with particles and a sound at the cut and logs it, but places no fluid blocks, so nobody is flooded.
- **A moving contraption** goes with the cell of its bearing or anchor. If that is lost, it drops as items, contents included, and the host takes its load away.
- **Super glue** goes with the cells it covers; glue across the cut ends. **Logistics networks** keep their id, so both halves share one. A request in flight ends cleanly: packed items, also those inside a packager, exist once, in one half or dropped. Promises are counts, not items. **Trains and tracks** aboard are not supported: assembling a ship with any is refused with a message, so nobody finds out by losing a train. What another mod keeps outside its block entities is not covered.

Test: a ship with a running gearbox, a vault and a tank across the cut, one tank block destroyed, a repeater in mid-delay, items on a belt and a glued contraption is cut in two. Every item exists exactly once, only fluid beyond the remaining room is missing, the repeater fires on the same tick as in an uncut twin, and each half turns only if it has a source. The same again with a save and a load while the split waits, and once with a logistics request in flight: all items in both halves and on the ground add up to the total before.

## Lost blocks

Each lost block is reported exactly once over all of these lists together, before the next step. So a block that was shot away or crushed is never debris as well, and the host may drop what a cell held as soon as it meets it:

| Where | What |
|---|---|
| Return value of `hit`, `break_blocks` | Blocks shot away, the last one included; debris, and `gone` if the ship ended. `break_blocks` also returns the parts, at once; after `hit` they come with the next step. Either may have to wait for ids. Cells without a block, in any order, do no harm |
| `wreckage.blocks`, `wreckage.terrain` | Crushed by contact. Terrain by the world cell |
| `wreckage.debris` | Fragments: every block, however many. First what fell off ships that broke, in rising order of id, each by z, then y, then x. Then what was left of ships that ended, in falling order of id. A ship that breaks and ends in one tick is in both |
| `wreckage.fallen` | Plates that lost their hold, by ship and key. After `hit` they come with the next step |
| `wreckage.gone` | Ships that ended. None of their blocks is left |

A ship ends at once when damage leaves fewer than 8 blocks, so nothing dead can be parked or saved. Every call with the handle of a ship that ended returns nothing and changes nothing: count it, and go on with the list. Mining it down with `edit` does not end it, whatever falls off then, unless nothing at all is left because everything hung on the last block of the hull. Damage counts until all that it loosened has fallen, also over ticks in which a split waits, and over a save: what falls in a tick in which a ship was both shot and mined is damage.

## Identity

- **One counter, the host's,** for all ships, parts and dimensions of a server. `2^64 - 1` is the ground.
- The engine names parts from blocks of ids that the host gives it: raise the stored counter first, then call `World::grant(from..to)`, about 4,096 at a time. So no id is ever given twice, whatever crashes and whichever save is loaded. What is left of a block when a world ends is lost.
- Blocks lie above each other, and no ship of the host's has an id from one. The engine checks what it knows: ids granted and not used yet, and ships in the world and parked. That no id comes twice over the years is the host's counter's work. A second block may wait behind the first: grant one when `World::ids_left` falls below about 1,024.
- Parts take their ids in order: parents by id, then the largest part first. Equal grants, equal replays.
- A ship for whose parts there may be too few ids (2, and 1 for every 4,096 blocks) stays one body, in pieces, `Hull::in_pieces`, until there are enough. It can be parked and saved like that.
- Through the bridge the counter is `ShipIds`. It hands the end of each block to the host, which stores it, before the first id of the block is used, for ships and for parts. Call `topUp` before every tick. While a world is open it refuses the id of a ship that ended there; one that was taken out may come in again.
- `World::most_ships` limits ships like ids do: a ship whose parts might be too many waits in pieces and loses nothing.
- Handles are for the running world only. Never store them.
- To exchange a ship, remove it and insert the new one. `get_mut` gives access to motion only.

## Pause and save

- `park` takes a ship out of the simulation as it is; `unpark` puts it back at the speed it had. What lost its hold since the last step falls first and is added to `wreckage`; if damage leaves fewer than 8 blocks then, the ship ends and `park` returns nothing. Use it for ships whose surroundings are not loaded.
- **What a step leaves, the engine takes back, bit for bit**, parked ships too. To store: `body.record(world.tick()).to_bytes()` (208 bytes, cheap enough for every tick), `hull().block_list()`, `loads()` and `engines`. To bring back: `Record::from_bytes(&bytes)?`, `Hull::build_in(record.room, &blocks, palette)?`, `record.restore(hull, &loads)?`, set the engines and ties, `insert(record.id, body)?`, and `park` if it was parked. Save after a step, before anything changes blocks.
- `restore` refuses other blocks, another box or version, a place beyond the edge of the world, and any list of loads but the ship's own; a key twice or a weight of 0 too. Nothing is dropped silently. `restore_anyway` takes blocks, box and valid loads as they are.
- Save the loads as the engine has them or as you last sent them. Tanks and chests have changed since.
- **There is no record between a change of blocks and the next step.** `Body::record` says `Unsettled` then. Whether the blocks still hang together is looked at in the step, close to the cells that were lost, and a record does not hold those. The engine does not look earlier for a save, or taking one would change what happens. Through the bridge nobody comes across this: changes travel with the tick and are done in it, so `records` always gives those of the newest tick. Parking a ship settles it as well, and so does `break_blocks` called directly, which looks for loose parts at once unless ids or room may not suffice.
- **What comes back** from a save after a step:
  - **The whole world,** with all its ships, parked ones too, and the ids that were left: every ship parts in the same tick, into the same pieces with the same ids, as it would have done.
  - **A ship alone, or with other ids left:** it parts into the same pieces, but perhaps in another tick, because ships wait for each other, and with other ids for its parts. Nothing is lost or doubled.
  - Forces and pushes sent since the last step are not in the record. Send them after the save, or again after loading.
  - This is exact for a ship that touches nothing. For one in contact the rule below holds: contact forces are not saved, so it may settle by a hair. **In the middle of a crash it is far more:** how far two ships have worked into each other is not saved either, so the next tick may break another number of blocks and share them out differently (578 and 619 in one test). Two restores of one save still agree. Before ships in flight are saved, the save has to hold what each pair in contact remembers, or the host waits until the crash is over.
- **The fingerprint** uses the stable key of each material, not its weight. It is the sum of one mark per block, modulo 2^64, and `hull::block_mark(key, cell)` gives that mark; its description has the formula. So the host can keep the same sum from the level's side, one addition or subtraction for each block that comes or goes. At every save it compares the sum with `hull().fingerprint()` and its number of blocks with `hull().blocks()`; the record holds both. That finds mistakes. Two different ships agree by chance about once in 2^64. The mark never changes within a version of the record.
- Forces and contacts are not stored. A ship at rest settles again by under 0.01 blocks, and a restored world does not repeat the old one bit for bit.

## When something goes wrong

- **`step` returns a `Fault`:** a bug in the engine. Nothing of the tick is published. The world is spent and holds no ships. Do not read anything from it, terrain and ledger included. See below for the recovery.
- **Any other panic** through the interface: treat the world as spent too · D-008.
- An attitude may be rounded: the squared length of the quaternion may be off by 0.001. It is put right before anything is checked, and that value is kept and stored. Anything else is refused.
- **Bad numbers from the host:** the ship goes on from the end of the last tick, `stats.bad_states`. Bad forces are dropped, `stats.bad_loads`.

## What the engine promises

- Every ship in the world lives through every tick in full.
- Same input, same result, whatever the thread count and the order of insertion. Checked on x86-64 only.
- Equal `state_hash`, equal future, given equal input.
- Contacts add no energy, and what they take is in `World::ledger`. Two ships push each other equally, also at the speed limit. Only spin is cut on its own.
- Damage in progress ends with the contact it was done in.

## How the ship module treats the ground

- It sends the sections around every ship in the engine and keeps their land loaded, and lets it go when no ship needs it any more. Land is never waited for on the server's thread.
- **The edge is gentle.** A ship looks as far ahead as it needs to stop at 6 m/s² from the speed it is meant to get, and three seconds more, but at most 512 blocks. That is enough up to 72 m/s. If land is missing there, it slows down, rests before the edge, and goes on when the land comes. The player aboard sees a message if it waits longer than a second.
- **Not gentle:** a ship thrown faster than it can brake, by a gun or a ram, is stopped hard by the engine at the edge. It keeps its speed and goes on with it.
- A push at a ship whose ground is not known yet comes when it is known, once. That also holds if only the engine sees that the push would throw it too far; it then holds the ship back for that tick, and we load more land first.
- Ships dig any ground that their weight and speed can crush, whoever owns it. Bedrock never breaks. An iron hull that hits it at 80 m/s is gone.
- Other ships pass through one that waits, see above.
- Blocks placed aboard while a ship is read, built or waits count from its next launch.

## How the ship module is flown

- **One player at a wheel.** A click takes it, on the deck only. Sneaking, walking off, leaving the game or a broken wheel gives it back, and the ship comes to rest. So does everything that ends her course: a command, a launch that is refused, or the end of her engine. A ship that lies still is launched by it.
- **Keys only.** The client says which keys are down, and says so again twice a second. After two seconds of silence none counts. What they mean for the ship is worked out on the server.
- **By hand or by wish.** By hand each lever stays where it is left. With an automatic control of generation 2 or 3 aboard, the keys say where to go, and without a key she stops. The player can switch to the levers at any time.
- Thrusters, lift cores, steering jets, rudders and fins work with the strengths of `drives.toml`, from the next launch on. Only those count that hang on her hull, and with more than 4,096 she is refused. A part that is shot away is missing at once. A ship without any of them is carried by the engine itself.
- **At the edge** she brakes with four fifths of what her own thrusters can do, and looks ahead as far as that needs, at most 512 blocks. The pilot reads why she waits. Only the way towards the missing land is closed, on two sides if it is a corner: back, along the edge and turning stay free. A ship on a course keeps to it and waits. The brakes are reckoned for the way she points now. If she turns a weak side towards the edge at high speed, she can still reach it, and then the engine holds her until the land comes.
- With nobody at the wheel the engine holds her by itself, not by her thrusters.
- **One target for all aboard.** Whoever works the sighting ring looks at a ship or at the land and clicks; while nobody does, whoever steers can. The client sends only where its player looked, and the server finds what lies there, up to 512 blocks away and no farther than the loaded land. Red stones on the devices light up, and everybody aboard sees the mark, which each player can hide. One player works at one place. The mark stays with the ship it was set on, goes when that ship goes, and is not saved.
- `/flight skiff` gives the smallest ship with all of these parts.

## Limits

| What | Limit | Beyond it |
|---|---|---|
| Speed of any block | 1,000 m/s | On entry and by engines: spin is cut first, then speed. In a crash: the ships end up moving together, turning no faster than allowed; the blocks still take the blow |
| Speed after a blow | Twice the fastest ship it could touch, plus 15 m/s | Same |
| Spin of ships under 512 blocks | Blocks move at most 60 m/s around the middle | Slowed at the start of the next tick |
| Work of ships close to each other per tick | `World::budget`, 100,000 units each for searching and for solving | Results get coarser, see below |
| Crushed per pair and tick | 4,000 blocks | The two hold still against each other for the rest of the tick and then get their motion back; the blow goes on in the next, `stats.capped` |
| Distance from the origin, per axis | 100,000,000 blocks, for the ship's whole box | A ship stops there; a new one is refused. What breaks off lies inside its ship's box, so it always passes too |
| Ship size | The three sides of the box around the blocks, each rounded up to 8, add up to at most 1,280 | `Refused::TooLarge` |
| Block weight | Above 0; 200 t in the largest box, far more in others | `Refused::BadMaterial` |
| Load | 1,000,000 t each; its cell in the ship's box, its point at most 1,280 blocks from that cell along each axis, its inertia one that such a weight can have | Refused |
| Ties through the bridge | 65,536 with a ship that comes in, 1,024 in a tick | Refused |
| Terrain | As far as ships can go; about 1 KB for each rough section. A ship's own copy of the ground around it grows with its box in the world and its speed: at least 20 MB for a hull of 300 × 8 × 8 at full speed that lies along an axis, more when it lies across them, and hundreds of MB for the longest hulls allowed. The limit on a hull's sides does not limit this memory | `Refused::Outside`, naming the cell |
| Sections in one `send_ground` | 65,536 entries | `Refused::TooMany`, naming the first one beyond |
| Cells in one `edit_terrain` | 16,777,216 entries | `Refused::TooMany`, naming the first one beyond |

**When there is too much to do.** Work is counted, not timed, so every machine decides alike. Beyond the budget results get coarser or later, never kinder: nobody is slowed, and blocks still break.

- **Searching.** Each pair of ships may still look at 512 bricks and find 512 touches per search, and no more. It looks at an even sample of the surface, each block standing for its neighbours, and at another one each time. A single block that sticks out may be noticed a few hundredths of a second late. `stats.coarse`
- **Solving.** The fastest impact is solved first. What is left gets an estimate that respects how strong the blocks are. Piles at rest may shift a little. `stats.rough`
- **Slow neighbours.** Ships that nothing fast touches are handled once per quarter tick, whatever happens around them.

Before that point a very rough surface can overdraw the budget once. Where blocks are about to break, up to 8,000 touches more are looked at. When ships come near each other, each pair looks through the smaller one's bricks about once a tick: first boxes of 4 × 4 × 4 bricks, then single bricks in the boxes that are close. So size still counts, but less. There are at most 280 searches a tick for a pair. Limit pairs, surface and box size, not only the number of ships.

The budget is a setting, not saved: set it from the server's configuration after `World::new`, before the first step. Worlds that must agree need the same one, as `state_hash` shows.

**Very large hulls.** A hull of 2,000 × 300 × 400 with 5,000,000 blocks meets four walls besides the limit on the sides. Each has to go before such a ship can fly. "About" marks an estimate; the rest was measured on one thread of our workstation.

| Wall | Now | For that hull |
|---|---|---|
| Storage | A hull keeps every cell of its box and of a rim around it, empty or not, about 1.4 bytes each | 268,369,920 cells, about 370 MB |
| Cutting a ship in two | All in one tick: 4 ms with 299,000 blocks, 14 ms with 1,340,000, 67 ms with 6,150,000 in a box of 24,000,000 cells | Some hundred ms, about, where a tick has 50 |
| Handing it over from Java | At most 1,048,576 blocks in one hull | Has to go in parts |
| Its place in the level | The plots of our flight code are 1,024 blocks wide with a margin of 64 on each side, so 896 at most, and no higher than the level | Does not fit. About 3,100 chunks to load and send |

Contacts and the solver are no wall: their work has a budget, whatever the size.

## What the host must do

- **Limit what enters**, before a tick is accepted: ships and pairs within reach of each other, blocks in all, parts a battle may leave, memory. Many wide flat ships that meet at once are the costliest: 32 slabs of 192 × 192 take 26 ms in their first tick on our workstation.
- **One save.** Blocks, block entities, items, riders, engines, loads, terrain, records, palette keys, parked ships and id counters belong to the same tick, or none of them count. A save made of two ticks is refused as `Stale::Blocks` at best.
- **Parked ships** live only in memory and are gone after a fault. Save their records and contents like those of the others, with a note that they are parked. The same goes for a part that could not be housed.
- **Ids.** Store the counter before ids are used, see Identity. A save of older parents with newer parts still holds blocks twice; ids do not show that, the tick of each record does.
- **Blocks the engine refuses.** Undo the change in the level, or keep the ship out of the engine until it is built again. Level and engine must not differ after a tick.
- **Pushes** are in newton seconds, at a point in ship coordinates, along ship axes.
- **At the border** check every number and buffer length, the sides of a terrain grid before memory is taken for it, and catch every panic.

**Recovery from a fault**

1. Take the last complete state: blocks, records, loads and engines from after the last good step. Grant each new world a new block of ids. `World::tick` starts at 0; keep the server's own tick beside it.
2. Edits and hits since then are the host's, and so is the list. Edits stay in the level, so build the hulls from the blocks as they are now and use `restore_anyway`. Drop hits and pushes, or repeat them once: what `hit` and `break_blocks` returned in the failed tick is void.
3. If the fault names ships and comes again, keep those parked.
4. If it names none and comes again, park half of the ships, then the other half, until the one that causes it is found. Keep it parked and report it.

## Not promised

- A fixed time per tick.
- Bending or tearing. Blocks crush one by one, edges act rounded by half a block, and nothing bounces.
- Characters or items that push ships.
