---
kind: design
area: assets
status: draft
last_verified: 2026-12-24
---

# Machine Sequences

## Summary

The game and the trailers already share a machine's shape and its joints. They do not yet share its timing: when a lid opens, a shell is pushed or a breech shuts. Each machine gets one sequence file, plain data, that the Python film scripts and the mod both read. Whoever improves a motion changes that file, and the other side follows.

- **[Exists](#exists):** the file format, and `scripts/ship_parts/sequence.py`, which reads and checks a file and makes the tables for the contact check of joints and of what they carry.
- **Also exists:** the mod reads the same files, a machine's foot can run a sequence, and [a lever](#the-lever) or the [drive of a ship](#the-drive-of-a-ship) starts it. A pair of round cogs is the first machine with files of its own.
- **[Planned](#planned):** everything else. No film uses such a file yet.

## Exists

### The file

Times are whole ticks (1/20 second). Lengths are blocks, turns are degrees, as in the part file ([assets-and-models.md](assets-and-models.md)). Times inside a step count from its start. No time and no value lies further from 0 than 1,000,000. An invented example, shortened:

```json
{
  "format": 1,
  "machine": "example_press",
  "rest": {"ladle": 0, "chain": 0, "breech": 0},
  "sequences": {
    "load": {
      "length": 100,
      "steps": [
        {"name": "ladle rises", "start": 0, "length": 30,
         "moves": [{"joint": "ladle", "from": 0, "to": 12, "start": 0, "length": 30, "curve": "heavy .5"}]},
        {"name": "shell goes in", "start": 30, "length": 30,
         "wait": "shell ready",
         "moves": [{"joint": "chain", "from": 0, "to": 20, "start": 0, "length": 30, "curve": "power 1.7"}],
         "marks": [{"name": "shell seated", "at": 30, "node": "chain", "server": true}]},
        {"name": "chain goes back", "start": 60, "length": 10,
         "moves": [{"joint": "chain", "from": 20, "to": 0, "start": 0, "length": 10, "curve": "ease"}]},
        {"name": "breech shuts", "start": 70, "length": 30,
         "moves": [{"joint": "breech", "from": 0, "to": 9, "start": 0, "length": 30, "curve": "power 2.6"}],
         "marks": [{"name": "breech slams", "at": 30, "node": "breech"}]}
      ],
      "carried": {"shell": [{"by": "ladle", "at": 0}, {"by": "chain", "at": 30}, {"by": "barrel", "at": 60}]}
    }
  },
  "needs": [{"to move": "breech", "joint": "chain", "at": 0}]
}
```

The `needs` line says that the breech moves only while the chain is back at 0. Without the step "chain goes back" the file would be refused, because the breech would shut on the chain.

| Field | Meaning |
|---|---|
| `rest` | The pose in which the machine waits: a value for every joint that moves |
| `after` | The sequence in whose last pose this one begins. Without it, a sequence begins at `rest`. |
| `steps` | Named stretches of one clock. They may overlap. |
| `moves` | One joint from one value to another. Two moves of the same joint never overlap. |
| `wait` | The clock stops at the start of this step until the server says that the named condition holds. No move may be under way there, and no mark of this step may lie on that tick. |
| `repeat` | The same moves and marks for a row of equal joints, such as many missile lids, each some ticks later: `{"each": ["a", "b", "c"], "every": 6}`. In their names `#` stands for the one whose turn it is: `"lid #"`. |
| `marks` | A moment with a place on the machine. Sound, light and steam hang on it by name. `server` marks one that also changes the game. |
| `carried` | Which joint a loose thing, such as a shell, rides on and from when. At each handover it stays where it is and follows the next one from there. `"by": null` means that it is gone. The part file lists the thing with its mesh (`things`). |
| `needs` | A joint may move only while another stands at a value |
| `loop` | `true`: the whole sequence begins again at its end, for wheels that run until stopped |

- **A wait that names a sequence** lets that one run meanwhile. It begins in the pose of the wait, must end in the same pose, and has no other place in the file.
- **Names** have at most 64 letters, because they are saved and sent. At most 8 sequences may wait for each other, one in the other.
- **A `needs` line on a joint outside `rest`**, such as a turret that a player turns, must say `"server": true`. The reader cannot check it. It only refuses a file in which a sequence could never start, because its moves ask for the same joint at different places. The moves of a sequence that waits, and of the one it waits for, count together.
- **Joints that follow others** (`geared` in the part file) never stand in this file. The reader works them out from their leader, also for the contact check. Each must keep to its own way in the part file, everywhere its leader goes, and must close a loop like all others. A ladder that slides out after seven blocks is one, and so are two hooks that open together.
- **A loop** must end in the pose in which it began; a wheel may have made whole turns. A cog that follows at half speed has made only half a turn, so the file is refused. It cannot wait, carry a thing or have marks for the server.

### Curves

A closed list. `u` runs from 0 to 1:

| Curve | Formula | Feels like |
|---|---|---|
| `even` | u | A driven wheel |
| `ease` | u² (3 − 2u) | Starts and stops softly |
| `power n`, n from 1 to 4 | uⁿ | Falls or slams, stops dead |
| `brake n`, n from 1 to 4 | 1 − (1 − u)ⁿ | Comes fast and slows down with its weight |
| `heavy s`, s from 0.01 to 1 | u² / 2s up to s, then u − s/2; both divided by 1 − s/2 | A great weight on a chain, stops dead |

### Reading a pose

These rules leave nothing to the program, so that a second reader gives the same answer:

1. The clock is a number of ticks in double precision, whole or not. No step in between is rounded.
2. Outside a loop, the clock is held between 0 and the sequence's length. In a loop it runs on over the rounds; the pose is that of the clock's remainder by the length, so at the seam the first pose counts.
3. A joint has the value of its move that began last, at or before the clock. Where one move ends and the next begins on the same tick, the later one counts. Before its first move a joint has the value it began with. After a move, and in a gap, it holds the last value.
   A pose holds every joint of `rest`, and also every joint outside `rest` that is held meanwhile, at the value at which it is held: by a need of this sequence's moves, or by a sequence that waits for this one. Joints that are free are missing.
4. In a move, `u` is the clock's way through it, held between 0 and 1, and the value is `from + (to − from) × curve(u)`.
5. Angles are not wrapped: from 90 to 450 is one full turn.
6. The step's name, for a gauge or a shot list, is that of the step that began last. Of two that begin together, it is the one further down in the file.
7. A mark is passed when the clock goes from before its tick to its tick or beyond. Marks on one tick follow their order in the file. At the seam of a loop, the marks at the end of the old round come first, then those at the start of the new one. A clock that goes back passes none.

### Checks

`read` names every fault it finds and refuses the file:

| Check | Fails when |
|---|---|
| Reading | A field, joint, part, curve or format is unknown, or a value has the wrong kind or is out of range |
| Limits | A joint, or one that follows it, leaves the travel in the part file. A turn of 360 degrees or more has no end. |
| Joining up | A move does not begin where its joint stands, two moves of one joint overlap, a loop does not close, or a move is under way at a `wait` |
| `needs` | A joint moves while the other stands elsewhere, or a sequence could never start |

`Sequence.tracks` makes the tables with which `scripts/ship_parts/clearance.py` looks for parts that run through each other. Each joint, also one that only stands, stays within 0.005 block of its curve. For a joint that turns, that is measured at the outermost corner of what rides on it, so the caller gives that distance. Where joints carry one another, their errors add up.

`Sequence.loads` adds a carried thing to that check: one part for each carrier, riding on it exactly and there only for its time. Whenever it comes, changes hands or goes, the tables have a corner with the exact pose, so that no short time falls between two looks. The check compares only parts with a joint between them, so a thing is held against the carrier before and the one after, but not against the one it rides on just then. `check_held` says whether something bears it, as long as all of it stands square to the ship.

### The same pose in both

`scripts/sequence_fixture.py` writes an invented machine that uses every field and curve, and what the Python reader says of it: the value of every joint, the step's name and the marks. `MachineMovesTest` reads the same file in Java and must agree to 0.0000001. The looks are: every tick on which a move, step or mark begins or ends, 1/64 tick before and after it, and three places inside every move that are not whole ticks. For a loop also the seam and later rounds, up to the 100,000th. A new curve goes into both readers and this machine at once.

### In the mod

`data/<namespace>/machine_moves/<name>.json` belongs to `machines/<name>.json`. The server reads both and sends both to every player. `MachineMoves` checks again all that the clock relies on, because a data pack may bring other files: limits, joints that begin where they stand, waits, loops, and joints that follow others. Only whether a sequence itself keeps `needs` between two of its own moves is left to the Python reader. A machine whose moves cannot be read keeps its joints and loses only its sequences.

**Each joint is moved by exactly one thing at a time:** its own goal, such as a turret's aim, or the running sequence. `Joints` keeps where every joint stands. `MachineClock` keeps only which sequence runs and how far. `MachineRun` holds the two together:

- **Start.** A sequence takes the joints that it moves. It starts only if each stands where the sequence begins, and if every joint that its moves need and that it does not move itself stands where it must. Those joints stay where they are for the whole run. All others remain free for goals.
- **One at a time.** A second sequence starts only while the first stands at a wait that names it. When it ends, the first one goes on by itself.
- **End.** Every joint stays where the sequence leaves it, and a goal may move it on from there. A sequence that has gone back all the way is over as well. A loop is left where it stands.
- **A gun** asks whether its barrel is free before it fires, because its kick is a goal too.
- **A joint that nobody has moved** stands at `rest`.

**A part may be there only at times.** `shown` in the part file names a joint and a range: `{"raw barrel": ["heat", 1, 2], "gun": ["heat", 2]}`. The raw barrel is there from heat 1 up to, but never at, 2; the gun from 2 upward.

- **What it carries goes with it,** all the way down. A part that rides on it may have a range of its own; then both must hold.
- **Not there** means not drawn and not solid. It still has its place, so other joints that hang on it go on. A gun whose barrel is not there keeps its shell.
- **It pushes nobody.** While somebody is where it would appear, the machine waits, also if only that joint moves. After a second they are put aside as everywhere else.
- **Whoever stands in a solid box is not thrown out by it when they move.** They may go out, but no deeper, and once out it is solid for them again. This matters for a player whose own game is some ticks ahead and shows a part before it hears that the machine waits.
- **Whoever stands on a part that goes** while another comes in its place stays on that and flies on with the ship.
- **Nothing is saved or sent for it.** It follows from the joint, so server and players agree, also after a break or a reload.
- **For the contact check** `shown_of_part` in `sequence.py` gives the times at which each part is there.

**A carried thing** is drawn on whoever holds it. Both sides know from the file how it lies on each carrier: it stays where it is at a handover, and the next carrier takes it along. So nothing is sent for it. `MachineLoadsTest` holds the places against the Python reader's.

- **Only while its sequence runs,** or waits for another one. Afterwards the game knows what became of it, for example that a gun is loaded.
- **Nobody can touch it.** It has no boxes.
- **How it lies on each holder is worked out once,** for the pose in which everything that is held stands at that tick: what the sequence moves, what its moves need, and what a sequence that waits for it holds, at whatever value.
- **It may not jump.** Both readers ask one thing of every handover: does it lie at the same place just before and just after? They ask it again with the other joints, which a goal may move, at several places along their way, alone and together. If it does not, the file is refused and the joint named. A turret that carries both holders may stand anywhere. In Python the parts must be known for that, so `Sequence.ridden` and `Sequence.loads` refuse it, not `read`.

**State**, saved and sent whole:

| Part | Meaning |
|---|---|
| Run | Counts up at every start, so that "once per run" has a meaning |
| Sequence | Its name |
| Value | The clock at `since`, double precision |
| Pace | 1 forward, 0 stopped, −1 back; between them when power is short |
| Since | The server's game time at the last change |
| Released | How many waits of this run were let go |
| Fired | How many server marks of this run have fired |
| Who | Who started this run. Saved, but not sent to players |
| Print | A number made from the whole file. A state is never played from a file with another one |

`clock = value + pace × (game time − since)`, held at the next wait that is not released, at the ends, and, going back, at the last fired server mark. A loop runs forward only.

- **Every change re-anchors:** the server works out the exact clock at this tick, stores it as `value` and sets `since` to now. Nothing is rounded, and no joint jumps.
- **Nothing is sent while the machine runs.** A client works out the same clock. It never runs past a wait that it does not know to be released. Whoever arrives late gets the whole state.
- **Unloaded, the machine stands still.** Right before its chunk goes, the world stores where it is, and it goes on from there.
- **Server marks fire exactly once per run,** also when a tick is long, the world is saved in between, or the machine is stopped or turned back before the server has ticked it. Going back fires none.
- **If the file has changed** in any way, a running sequence is dropped and its joints stay where they were. Goals can bring them home. Until the server says so, a client goes on with the old file.

### The lever

`machine_lever` is one block for all machines. The machine alone knows what it does; a lever orders it on the server and shows it, so all levers of one machine agree.

- **For a sequence** it is pulled. It starts that sequence and lies over while it runs. Pulled while that sequence waits for somebody, it lets it go on; pulled while it runs, or while another one runs in its wait, it changes nothing. If the sequence cannot start, the player reads why.
- **For a crane** it has three places, see [Cranes](cranes.md#the-lever).
- **What it is for:** sneaking with an empty hand goes through all that the machine can do, the crane first and then the sequences by name. Loops belong to the [drive](#the-drive-of-a-ship). Without that it is for the first of them when it is first pulled, and stays with it.
- **If its task is gone,** because the files have changed or its machine is no longer there, it does nothing, stands upright and says so. It never does something else instead. Another task can be picked as always.
- **Which machine:** clicked at the bed of a machine before it is placed, it is for that one. Else it takes the nearest one aboard its own ship, or on the ground, within 96 blocks.
- **Redstone** pulls it once each time it comes on, if the lever has seen it come: a signal that is there when it is placed or loaded does not count. It orders no crane, because a signal has no place to click at.
- **Whoever pulls it** fires the guns. A shot by redstone has no gunner.

### Guns

`data/<namespace>/machine_guns/<name>.json` says which server mark puts a shell into a gun, and which one fires it. Only the server reads it. The sequence file, which films share, knows nothing of guns.

```json
{"port": {"make": 1, "shell": 1, "breech": "breech port", "muzzle": "muzzle port", "loaded": "shells are in", "fired": "port fires"}}
```

`make` and `shell` are numbers of `config/balance/munitions.toml`, from 1 to 255. The bore runs from one point of the part file to the other, as the barrel stood at the mark, even if the tick ends a little later.

- **A gun is loaded** from its mark until its round has really flown. The world saves that with the machine. If the round cannot fly, the shell stays in the gun, though the barrel has run back.
- **A sequence that fires** starts only if one of its guns is loaded. One that loads starts only if all the guns it loads are empty.
- **Once in a run.** While a sequence runs, one that waits for it included, a gun is loaded or fired, and that once. A file that says otherwise is refused.
- **The shot is seen and heard by itself,** as big as the bore of its `make`. The sequence needs no mark for it.
- **On the ground only,** as for the deck gun. Aboard a flying ship such a sequence does not start yet, and a gun that has come aboard before its mark keeps its shell.
- **Whoever started the run fires its guns.** What a round may break is asked in their name. The world saves who it was. If they are no longer in the level at the mark, the shell stays in the gun.

### Cranes

A machine may have a crane that fetches shells from any place on deck. Its joints follow no sequence and no goal but the crane alone, so guns and crane work at the same time. [Cranes](cranes.md) describes it.

**Known gap**

- **A broken machine drops nothing.** What lay on its deck, in its trays and in its guns is gone with it.

### The drive of a ship

One number for each ship says how strongly her engines drive her: from 0, off, to 1, full speed. The server decides it.

- **Who sets it:** the Drive Control, a block that stands in for engines until there are any. Redstone of strength 15 asks for all of it, 7 for almost half. It gets there softly, in three seconds from nothing to all, and the world saves how far it is. Of several aboard, the strongest counts.
- **Who follows:** a machine with `data/<namespace>/machine_drives/<name>.json`, `{"loop": "turn"}`. Its loop runs at the pace of the drive and must begin at rest. Players hear of it in twelve steps. Only the server reads the file.
- **At 0** the loop stands where it is and goes on from there. It is never left, because a loop can begin only at its beginning. If its file has changed, or the drive names another loop, the joints go home first, and then the loop begins. If the drive names none any more, the old one is left where it stands.
- **One sequence at a time:** a machine whose loop runs with the drive can do nothing else. So a gun and a show wheel are two machines, and wheels that mesh are one.
- **On the ground** there is no drive, and such machines stand still.

## Planned

### Who holds what

| What | Where |
|---|---|
| Shape, joints with hinge, axis and limits | The part file |
| Order, times, curves, marks | `<machine>.moves.json` beside the part file, packed with the mod |
| Camera, cuts, slow motion, extra smoke, camera shake | The film alone |
| Aiming at a target, damage, ammunition | The game alone |

### Marks in the game

Guns are the first thing that server marks change, see [Guns](#guns). Sounds and effects play at a mark if the client learns of it less than half a second after it was passed (`MachineClock.heard`), and none play going back. Whether a client should draw a little behind the server is measured then.

### Films

A film has its own list: which stretch of the machine's clock each shot shows.

```json
{"shot": "hall", "film": [0, 4, 5, 8], "clock": [0, 60, 60, 100]}
```

Pairs of film second and clock tick, with an even run between them. This shot runs at three quarters of real speed, holds for a second, then goes on at two thirds.

- **A film may** run slower or faster, hold, cut something out, or show the same moment again from another place after a cut.
- **A film may not** run backward within a shot, start one move earlier against another, or give a joint a value of its own. If the order looks wrong in the picture, the sequence file changes, and so does the game. If a step needs longer, the machine's true time wins and the film gets longer.
- A tool will refuse a shot whose clock runs backward and print the slowest and fastest pace of each shot.

### Steps

Each step can land alone, and nothing old breaks before step 5.

| Step | Work | State or size |
|---|---|---|
| 1 | Reader, curves and quick checks in Python | Exists |
| 2 | Tables for the contact check of joints and of what they carry | Exists |
| 3 | The first machine that a film shows, as a file. A test compares it with that film's present motion at every tick; differences are either rounding or decided | Medium: the times must be sorted from the film's camera and effects |
| 4 | Reader and curves in Java, tested for the same joint values | Exists |
| 5 | That machine's film reads the file; its own times are deleted | Small, plus one preview |
| 6 | The machine's foot in the world keeps the clock: starting, waiting, saving, arriving late | Exists, seen in the running game |
| 7 | Sounds and effects at the marks in the game | Small per machine |
| 8 | Every further machine: a file and its film | Small to medium each |

Two limits to know beforehand. Whole ticks move a film's present times by at most 0.025 seconds. And cloth, fire, falling drops and a ship's recoil are not joints with a fixed way: they stay formulas on each side and start at a mark.
