---
kind: design
area: gameplay
status: draft
last_verified: 2026-12-24
---

# Cranes

## Summary

A crane rolls on two rails and fetches things from any place between them: shells for the guns first. It works by itself, and whoever likes can drive it by hand. Players build their own as a [module](ship-modules.md).

**State:** a machine can have a crane, and it works by itself: it looks at the deck, fetches shells into the trays of the guns, and is saved, sent and taken aboard. One lever says whether shells lie ready on deck. The game tests do it with an invented crane. It also works in the running game. There is no driving by hand.

## Exists

### Places

All places are in the crane's own frame, in blocks: x along the rails away from the guns, y across them to starboard, z up. Zero is on deck, midway between the rails, at their end towards the guns. A thing's place is its middle. Shells lie along x, so no grab ever has to turn.

### The way: up, over, down

| Part | What happens |
|---|---|
| **Up** | Every grab rises to the clear height: one block above the highest thing under the whole way, and at least three above the deck, so that loads pass over people. The feet of the open jaws count, not the shell. Whatever lies on deck counts, also the shell that is to be fetched |
| **Over** | The portal rolls and the grabs glide, all with one clock |
| **Down** | The grabs that work go straight down and move their jaws |

- **A tidy deck is a fast deck,** because loads need not go up far.
- **What is too high closes the way,** over the whole beam, like a thing on the rails: behind it nothing is reached. Too high is what a grab cannot pass over even at its highest place. The planner says why: out of reach, too close together, place covered or way blocked.
- **An open hatch** is a place whose floor lies deeper.
- **It may begin anywhere,** also in the middle of another trip. So a crane that was stopped or driven by hand finds on. Whoever asks for the new trip says which grabs hold something, and opens jaws that stopped half shut.

### Several grabs on one beam

They cannot pass each other. Between two neighbours there is always a least distance, so each grab reaches only its own part of the beam. Grabs without work make room. As all move with one clock, two of them are never nearer to each other than at one of the two ends of the way.

### Which grab takes which shell

A trip brings as many shells as there is any way to bring, of those that lie free when it begins and whose goal is free. Two things are promised: nothing is touched, and no way would bring more.

That several shells are taken at one stop is only a preference. Of the choices it looks at, the crane takes the one that fills the most grabs, and then the one it reaches sooner; sometimes there is a trip with fewer stops. In a full row each grab begins its own part, so the next trips find as many shells as this one. Grabs that hold something ride along. At the end all stand above their goals behind the guns, where the loading sequence of the machine will take over.

### What is in the way

`CraneDeck` alone answers that, for every part of every trip: all that stands there and every shell that lies there. Two things are left out: shells that hang in a grab already, and on the last straight way down the one shell the grab goes down to. An order to take a shell names only its number; where it lies, the deck says. So nobody can send a grab beside it.

### The list of shells

A lying shell is an entry with a number, a kind and a place, and no body. No two lie in one place, and at most 256 lie on a deck. The list can be saved with the world. A number is never given twice.

### One trip, a few numbers

A trip is a start and its stops. Everything in between follows from that and the clock, so nothing has to be sent while the crane moves. In a rough measurement on a busy computer, planning a trip with 16 shells on deck took about `0.2 ms`, once for each trip, and with 48 shells about `0.3 ms`. Reading a pose took about `1.3 µs`.

**How it is tested.** `CraneSearchTest` makes whole trips by chance: one to four grabs, any start, loaded or not, shells, hatches, masts, things on the goals and on the rails, wrong orders; and single orders, right and wrong, as somebody at the levers gives them. A slow checker that shares no code with the planner walks each trip in half ticks against the shape of everything, and tries every way to share out the shells to see whether more could have been fetched. The normal tests run 400 trips.

### A crane at work

`CraneWork` holds one crane: where it is, what hangs in its grabs, what waits in the trays, and the deck. A shell is always in exactly one of these places and keeps its number.

- **By itself** it does the first of these that is possible: come up out of the trays, whatever the lever says; put down what hangs over the trays, once nothing of the guns is in the way there; bring what it holds; fetch a shell for each empty tray; fill or clear the deck, as the lever says.
- **While a trip runs nothing is written down.** Who has which shell follows from the trip and the clock, for the server and for every player. Only when it ends or is broken off the server writes down what became of it.
- **A trip is planned over the very deck on which it runs:** shells that come up under the hatch for it are laid there first.
- **Where the crane itself hangs no shell comes up** under the hatch: it rises first.
- **A trip can be broken off** at any tick, except while a grab moves its jaws: a shell is held or it is not.
- **No shell can be laid** in the way down into the trays.
- **One rule puts every shell in its place,** in play and out of a save: a grab and a tray hold one, a tray only what the guns can fire, on deck no two lie in one place. A shell that finds its place taken or gone, because a file has changed or a save is damaged, is left over and comes back as soon as there is a place for it.
- **No trip is saved,** only where the crane, its lever and all shells are. After loading it plans anew from there.

### The lever

One lever with three places orders the crane (D-109).

| Place | What the crane does | Good for |
|---|---|---|
| **Deck ready** | Feeds the guns from the deck and fills the cradles there again from the store | Loading fast |
| **Deck clear** | Feeds the guns from the store and stows what lies on deck | Being shot at |
| **Stop** | Stands still. Only out of the trays it still comes up | Working on deck |

- **No tray stays empty while there is a shell for it** anywhere. The lever only says where to look first.
- **It obeys at once:** the trip under way is broken off, at the latest when the jaws have finished, and the crane decides anew.
- **The [lever](machine-sequences.md#the-lever)** is that of all machines, clicked where it shall go: left ready, in the middle stop, right clear. All levers of one crane show the same.
- **What comes next is seen on deck:** a shell that the crane is on its way to fetch wears two glowing rings until it is lifted.

**People on the hatch:** shut, it is firm ground. Whoever stands on it when it opens rides with the leaf to the edge of the deck and then falls in. Who is in its way when it shuts holds the crane for a second and is put on good ground near by, as at any [machine](machine-sequences.md).

**The store** below deck only counts its shells, each with its number. The next ones lie ready under a hatch, and what the crane sets down there is stowed when the place is needed. Each grab has its own place under the hatch, as it has its own tray. For now the store takes everything.

### In a machine

`data/<namespace>/machine_cranes/<name>.json` belongs to `machines/<name>.json` and says which joints are the crane. The server sends it to the players with the machine. A shortened example:

```json
{
  "zero": [0.5, 0, 1.5],
  "rails": {"portal": [3, 13], "legs": [6, 7], "leg": 1, "joint": ["portal", -3, 1]},
  "beam": {"side": 4, "apart": 4, "under": 10},
  "grab": {"high": 9, "low": -4, "feet": 1, "long": 1.5, "wide": 1.5},
  "speed": {"roll": 0.5, "glide": 0.5, "lift": 0.5, "ramp": 4, "jaws": 4},
  "grabs": [{"glide": ["crab", 0, 1], "lift": ["yoke", -9, 1], "jaws": ["jaw", 0, 1]}],
  "shell": {"thing": "shell", "long": 1, "round": 0.5, "kind": "iron"},
  "trays": {"part": "house", "x": 3, "above": 7, "at": 2, "places": [0], "needs": {"ram": 0}},
  "feed": {"run": "ram", "emptied": "taken"},
  "cradles": [[12, -2, 1], [12, 2, 1]],
  "store": {"x": 8, "at": -3, "places": [0]},
  "closed": [[1, 5, -4, 4, 2]]
}
```

| Field | Meaning |
|---|---|
| `zero` | The place of the crane's zero in the machine |
| `joint`, `glide`, `lift`, `jaws` | A joint, its value where the crane counts 0, and how much it moves for each step. Jaws count 0 open and 1 shut |
| `portal`, `legs`, `leg` | How far the portal's middle rolls; where the legs begin and end on both sides; half their length |
| `high` in `rails` | How high the rails stand over the deck, if the legs run on any. What is higher there stops the crane |
| `home` in `rails` | Where the portal stands when there is nothing to do, with each grab right up over the line of its tray. Without it the crane stays where its last trip has ended, but rises out of a hatch that can shut |
| `niche` in `rails` | From and to along the rails: there the feet of the legs run in under something of the ship, and so high they have room |
| `under` | The lower edge of the beam |
| `long`, `wide` | Half of what a grab with its load needs along and across; for the shell half its length, `round` half its thickness |
| `off` in `shell` | How far the middle of a shell lies from where a grab holds it, away from the guns. The crane counts all places by its grabs. Need not be there |
| `trays` | The part they ride on, how high shells hang ready and lie, and where other joints must stand before a grab may go down |
| `feed` | The sequence that takes the shells out of the trays, and its server mark from which on they are gone |
| `cradles` | Where the crane lays shells on deck by itself: the middle of each shell. Need not be there |
| `store` | Where its next shells lie under the hatch: x, height, and the y of one place for each grab. Need not be there |
| `hatch` in `store` | `{"ticks": 27, "open": {"leaf": 4}}`: how long it takes to open, and where the joints of its leaves then stand; shut they stand at 0. `ticks` is a whole number from 1 to 1000. It is open a tick before a grab comes down and shuts when all are up again; if a new file comes while a grab is below deck, it stands open at once. A trip that would come too soon waits. Need not be there: then the hatch is always open. Each leaf needs a [box](assets-and-models.md), or the file is refused: people walk over it |
| `closed` | Parts of the machine that stand in the field: from and to along the rails, from and to across, and their height |

- **Every shell lies on a cradle** as high as the jaws need, so that they find room under it. In a cradle named in the file, blocks wholly under the shell may carry it: a grab that goes straight down to that shell reaches in beside them. For everything else, such as a leg or a grab that passes, they are in the way like any other block.
- **A file that does not fit** is refused by name. The files of all machines, with their moves, cranes, guns and drives, are one set. A reload checks the new set by itself and then takes it over in one step. If anything is wrong with it, nothing changes but a line in the log: no trip stops, and nobody is told anything. When a world is opened there is no old set. Then what is good is used, and the guns of a crane whose file is bad stand still.
- **A machine whose files are the same as before** does not notice a reload at all.
- **The deck** is read block by block when a trip is planned, and once in five seconds while it runs. If something has changed, the trip is broken off and planned again.
- **The run that feeds the guns** starts only when all trays are full, and nothing that the trays need moves while a grab is in one.

## Known gaps

- **A shell that another one covers** is fetched by a later trip, even if this one takes the other away.
- **A shell in another grab's part of the beam** is not handed on. If all shells lie on one side, a trip brings fewer than it could.
- **Shells that lie too near to each other** cannot be taken: the open jaws need room beside and before the shell.
- **People** stop the crane as they stop any part of a machine that has boxes. The shell itself has none, and nothing has been tried with a load over somebody.
- **Something built in its way** is seen up to five seconds late, so the crane can touch what is put right in front of it.
- **What the guns cannot fire** and hangs in a grab stays there if the crane has neither store nor cradles.
- **Nothing fills the store** of a ship yet: shells are no items. Shells on deck are stowed in it.
- **What is no creature,** such as a dropped item, falls through the shut hatch.

## Planned order

1. By hand, with levers for roll, glide, lift and jaws.
2. The first crane of a ship.
3. Rails, portals and grabs that players build.
4. Shells on deck that go off when a heavy shot hits them: a hole, never the end of the ship.
