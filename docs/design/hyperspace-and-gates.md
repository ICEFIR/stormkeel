---
kind: design
area: gameplay
status: draft
last_verified: 2026-12-21
---

# Sky-Gates, Rift-Windows & Strategic Travel

Fast travel along the Lift-Veins. **Sky-Gates** are fixed rings that slide a ship along a vein. **Rift-Windows** are torn open by a ship's own core. This page is design; nothing on it is built yet.

One rule shapes everything: **ordinary flight, freight lanes, refuel stations, escorts and piracy must stay the heart of the economy.** Jumping is costly, loud and counterable, never a cheap way to move cargo.


---

## 1. Three ways to travel

| Method | Who uses it | Cost | Grows with mass | Cargo profit | Reach | Strain |
|---|---|---|---|---|---|---|
| **Flying** | Everyone | Low: SU, coal, steam, flux | Linearly (drag and lift) | **Highest.** All bulk freight | Everywhere, and the only way to reach uncharted sectors, caves and mines | None |
| **Sky-Gates** | Skiffs, convoys, escorts, capitals. No onboard hardware | **Medium:** tariff in Credits, flux surcharge, queue | By gate size (`48×48` or `96×96`) | **Good for trunk routes** between major hubs | Hub to hub and across dimensions, never to frontier mines or camps | None |
| **Rift-Windows** | Tier 2–4 warships, carriers, fleet leaders | **Very high:** rare jump-crystals, a fixed ignition cost, heat, cooldown | **Faster than linearly (`M^1.25`)** | **Loses money on bulk cargo** | Not underground, inside cities or into uncharted sky | **Raises it** |

---

## 2. Limits on Rift-Windows

### 2.1 Cost

$$C_{\text{jump}} = C_{\text{ignition}} + k_{\text{mass}} \cdot \left(\frac{M_{\text{total}}}{1{,}000\text{ t}}\right)^{1.25} \cdot \left(1 + \alpha \cdot \frac{D}{1{,}000\text{ b}}\right)$$

- **Ignition floor ($C_{\text{ignition}}$).** Even a `500 b` hop pays the full price of opening the rift in crystal, capacitor charge and core heat. Nobody commutes or dodges broadsides by jumping.
- **Mass exponent ($M^{1.25}$).** A loaded freighter burns more crystal than its cargo earns, so merchants fly or pay a gate toll.
- **Crystal sink.** Jump-crystals are refined from high-sky geodes and Vault cores, which gives late-game Credits somewhere to go ([world-and-gameloop.md](world-and-gameloop.md)).

### 2.2 Short and long jumps

| | Short, tactical (`400 – 3,000 b`) | Long, strategic (`3,000 – 30,000+ b`) |
|---|---|---|
| **Spool-up** | `8 – 12 s`, engines throttled, shields capped at `50%` | `20 – 45 s`, large radar bloom |
| **Fuel** | Crystal slugs or dust; the ignition floor still applies | Faceted, high-purity jump-crystals |
| **Core cooldown** | `90 – 180 s` | `5 – 15 min`, server-configurable |
| **Target lock** | Radar fix, visual horizon or a friendly **Spotter beacon** | A surveyed chart position: someone must have flown there first |
| **Arrival scatter** | `±80–160 b` blind, `±15 b` on a friendly beacon | `±200–400 b` in charted sky, `±40 b` at an allied relay or gate |
| **Warning before arrival** | `3.5 s` visible and audible tear | `5.0 s` tear and a fleet-wide alert |

Regional Strain widens scatter: at Strain 4 it is wild.

### 2.3 Places and cargo

1. **Clearance (`>= 120 b`).** No windows underground, inside mountain hangars or straight off a ground drydock. Ships must launch and climb first.
2. **Still-Anchors (`600 – 1,000 b` radius).** Capitals and protected drydocks run permanent anchors. Fleets arrive outside and fly in past customs and defences.
3. **Loose cargo.** Unbaffled liquids, pressurised lava and dense ore slosh and overheat in a jump unless carried in smaller **jump-stabilised vaults**, so ordinary freighters keep their payload advantage.
4. **Gate limits.** Gates link only major hubs and dimensions, so all last-mile and vertical hauling is flown. They have recharge times, mass caps, queues and tariffs, and in wartime a faction can raise tolls or close them.

---

## 3. Sky-Gates

Framed rings, run by the three empires.

- **Sizes:** a **regional gate** (`48 × 48 b` clear) takes Tier 1 and 2 ships and freighters. A **grand gate** (`96 × 96 b` clear) takes Tier 3 dreadnoughts and Tier 4 flagships.
- **Power:** station-side Create kinetic arrays and crystal pylons, or an optional [reactor](vision.md#4-reactors). Ships need no jump hardware.
- **Dialling (D-016):** operators turn physical crystal rings to the destination, pay the tariff tube and throw the surge lever.
- **Dimensions:** gates are the main link between the Overworld, high-sky realms, deep vaults and any later dimension or server shard.
- **Chokepoints:** EMP or siege fire on a gate's power ring closes the route, so gatehouses are worth fighting over.

---

## 4. Rift-Windows

- **Look:** no instant blink. After spool-up a thin vertical sheet of light opens ahead of the bow. The ship glides through it bow to stern and the sheet snaps shut with a deep *thwump*.
- **Arrival:** a tear warns defenders (times above), then the ship glides out. It takes a heat spike that forces its louvers or petals open, and its fire control stays locked for `3–5 s`. Arrivals are dramatic, not free kills.

### By empire

| Empire | Window | Strength | Weakness |
|---|---|---|---|
| **Ilora Court** | Clean cyan sheet with soft ripples | **Best at jumping.** Compact cores down to Tier 2 battlecruisers | EMP and inhibitors drain her capacitors mid-spool; petals must open on arrival |
| **Solaric Empire** | Jagged amber tear wrapped in steam | **Spotter beacons:** scouts or boarding torpedoes drop beacons for `±15 b` jumps into broadside range | Loud and impossible to miss; boiler pressure drops after the jump |
| **Koldrun Confederation** | Heavy molten-orange octagon, forced open by flywheels | **Armoured gates:** fixed gates inside cliff faces that EMP cannot stop, and **gate-tender ships** that assemble temporary gates at the front | Slowest capital recharge; arrival heat slams the quench louvers open |

---

## 5. Stopping a jump

- **Inhibitors** on interdictor cruisers and fortress pylons project a sphere (`radius 400–800 b`):
  1. **Trap:** no ship inside can start or finish a spool-up.
  2. **Snag:** an incoming jump line that crosses the sphere is pulled out at its edge.
- **Interrupting spool-up:** shields sit at `50%` and speed is throttled for the whole `8–45 s`. An EMP canister or direct damage to the caged rift core aborts the jump and forces a `60 s` cooldown.

---

## 6. Server design

### 6.1 Moving the ship

1. **Spool and preload (`8–45 s`).** The server checks cost, coordinates, clearance (`>= 120 b`) and inhibitors, then loads the destination chunks through NeoForge's `TicketManager`, so arrival causes no tick spike.
2. **Client cutting plane.** One synced plane, `dot(worldPos - planeOrigin, planeNormal) > 0`, clips the ship's mesh as it glides into the window.
3. **Atomic move.** Once the ship is fully past the plane, the server moves the ship's sub-level in one step, keeping players, crew, docked craft, tanks and `neutron-sim` handles, and plays the reverse at the destination.


## Invariants

- Bulk freight must always earn more by flying, or by Sky-Gate on trunk routes, than by Rift-Window.
- Every jump check, crystal burn, chunk ticket, snag and move is server-authoritative (D-004, D-008).
- No jumps into uncharted sky, underground (`< 120 b` clearance) or inside a Still-Anchor's radius.
