---
kind: design
area: gameplay
status: draft
last_verified: 2026-12-24
---

# Ship Control: How Our Ships Fly

## Summary

A ship flies the way she is built, and she stays easy to fly (D-092). Every push comes from a real part, every helm can be steered by hand, and an automatic control is a block one builds. The short version is in the [vision](vision.md#flying-a-ship).

**State:** it works on [our own ship engine](architecture.md#target-stack) only, in the ship module `ships/`. There a small ship flies by hand from her helm, in the running game. Helm, thruster, lift core, steering jet, rudder, fin and automatic control are blocks (makes in `config/balance/drives.toml`). Still missing are power for them, the look of each people, the devices of its helm, and a price for the three generations, which one click switches for now. All strengths are first guesses, chosen for the feel and not worked out from real parts.

## The four ideas

1. **Every force has a place.** A thruster pushes at its own block, as hard, as fast and in such directions as its make allows. The faster the ship already goes its way, the less it pushes, which gives every ship a natural top speed. Fins hold against air from the side, so a ship follows her bow. A lift core pushes harder when it is forced down, so a crippled ship sinks and does not drop.
2. **Neighbours act as one.** Thrusters of one make side by side are one group, like joined tanks. A player thinks in "port engines" and "bow lift", never in single nozzles.
3. **One calculation for all.** It shares the wanted push and turn among the groups that still work. If there is not enough for everything, the order is: stay level, hold the height, turn, then speed.
4. **One input, "who steers".** It takes either a wish (where to, how fast, which way to face) or the levers, and a small table says what the one who steers is able to do. Player, automatic control and later a hired helmsman or captain all use the same input.

## By hand and by automatic control

| | By hand, at every helm | 1st generation | 2nd generation | 3rd generation |
|---|---|---|---|---|
| **You give** | Levers | Levers | Where to go | Where to go |
| **Done for you** | She does not tip over, and a turn runs out by itself | Also level, height, and the course while the wheel stands in the middle | All of it; it learns what pushes her | Also holds a place and braces for her own guns |
| **A lift core is lost** | She lists a little and sinks until you raise the lift | A small drop, then level again | The same | The same |
| **A gust from the side** | It carries her away | The same | She stays almost where she is | The same, still closer |

- **By hand has its reward:** full thrust, faster turns and shorter stops. The second generation uses only a part of the main thrust and turns only as fast as the ship can follow. By hand she turns about two to four times as tight, and slides.
- **It never becomes a duty.** A good captain does not feel forced to steer by hand.
- **When the control stops,** because it is switched off, has no power or is shot away, nothing jerks. The thrusters ease over to the levers, which stand where the control had them. A lamp and a sound tell when it takes over or lets go.

Each people builds its own control, with a character of its own (first test):

| People | Control | Character |
|---|---|---|
| **Humans** | Brass **governor**, driven by steam or turning power | Strong and quick; stops half a second after the pressure is gone |
| **Dwarves** | **Gyro**, a great heavy wheel | Answers slowest, needs `8 s` to wake, runs on for `20 s` without power |
| **Fae** | Floating **crystal** | Answers fastest and stops at once without power |

## Helm and parts for each people

Names and looks are proposals.

| | Humans | Dwarves | Fae |
|---|---|---|---|
| **Wheel** | Spoked, of brass | Heavy iron capstan wheel | Slender crystal ring |
| **Engines** | Telegraph with a bell for port and starboard | Two thick chain levers | Two light petals |
| **Lift** | Long lever with a notch for "hang" | Counterweight on a rail | A pearl that rises and sinks |
| **Main push** | Steam bells that swing, propellers | Forge jets, twin propellers | Crystal ring engines |
| **Lifting parts** | Boiler-fed lift drums | Lift stones under runes | Floating crystals |
| **Steering parts** | Steam jets at bow and stern | Short lava vents | Light jets |
| **Holds her course at speed** | Rudder and keel | Heavy fins | Sails and wings |

Every helm shows the same four plain bars: lift, push, turn and reserve.

## What a builder should know

- **Lift in reserve is her life insurance.** In the trial a ship with eight lift cores and `1.5` times the lift she needs survived the loss of one core. With twice the lift she survived two on the same side. This is advice for a good ship; the limits a ship must keep are lower.
- **A turn at speed needs push from the side.** Without it the bow swings and the ship skids on. Without fins she spins like a top and flies straight ahead.
- **To steer she needs steering jets, or main thrusters that swing together with a rudder.** Steered by hand, both trial ships without jets kept their course even with one main thruster lost, because the other one swung its push aside. But thrusters steer only while they push, and at steady speed they have little to do: there the rudder has to help, and she turns slowly. Fixed thrusters without jets have not been tried.
- **Two main thrusters are better than one.** With one of them lost at full push, both trial ships kept their course, by hand too: the steering jets and the other thruster hold against the uneven push. But she picks up speed only about half as fast. At steady speed she loses nothing, because the air hardly brakes her.

## Recoil and heavy damage

Decided for the feel of it:

- **Recoil can be felt.** By real numbers a salvo would hardly move a great ship. So its push on the ship is made much stronger, by one factor in the balance table.
- **When a great ship fires, her bow may nod:** slowly and heavily, and over before the next aimed shot.
- **A badly hit great ship sinks** at about `10` blocks a second. She does not fall out of the sky.

## Measured in the trial

A skiff of about `300` blocks and a great dwarven ship, both in the engine alone:

| | Skiff (twice the lift she needs) | Great ship (`1.5` times) |
|---|---|---|
| **Her bow visibly moves after** | `0.15 s` | `0.75 s` |
| **Quarter turn on the spot,** 2nd generation | `2.2 s` | `24 s` |
| **The same by hand,** steered by a simple script | Swings about it for `6 s` | `27 s` |
| **Full circle at speed,** 2nd generation | `98` blocks across in `16 s` | `892` blocks across in `184 s` |
| **The same by hand,** wheel at 60%, one engine eased | `37` blocks, `7 s` | `428` blocks, `86 s` |
| **The same by hand,** wheel hard over, both engines full | `22` blocks, `4 s`; she slides widely | `238` blocks, `54 s` |
| **Stop from full speed,** by hand / 2nd generation | `34` / `52` blocks | `279` / `400` blocks |
| **Two of eight lift cores lost on one side,** 2nd generation | Holds her height | Leans `16` degrees (by hand `30`), rights herself and sinks |

**Cost:** the control of a player's ship with ten groups took `0.9 µs` a tick, and that of `1,000` ships of the computer `0.15 ms` together. This is the control alone, without the physics of the ships. Ships of the computer use limits that are counted once, and again after a loss.

## Planned order

1. Thruster, lift core and helm as blocks: built. Create's turning power sets their power: not built.
2. The calculation within the one call per tick that already exists (D-002). It touches a ship only by forces at blocks, so it does not depend on which ship engine carries her. Built for our own engine.
3. Levers and wishes from the player to the server: built. Nozzles and wheel that move on the screen come next.
4. The control blocks with their power use and sounds. Crew at single levers comes after that.

**Not known yet:**

- What the parts really push, and how much power the controls use.
- Lift, steering and braking of the great ships: the parts for that are not designed.
- Flying to a point is untested, and keeping station beside another ship does not exist.
- Whether it feels right in the hand. Only a player at a wheel can tell.
