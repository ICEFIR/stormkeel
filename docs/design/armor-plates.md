---
kind: design
area: gameplay
status: draft
last_verified: 2026-12-22
---

# Armor Plates between Two Edges

A plate stands at any angle between two points that a player clicks, on the ground or aboard a ship. Code: `module/Plate.java` (shape), `module/Plates.java` (rules), `module/PlateMesh.java` (what is drawn), `client/plate/` (mouse and drawing).

## How to build one

Hold armor plates; the block in the other hand gives the look. Which blocks can: tag `neutron:plate_materials`; without one it is riveted iron.

| Do | What happens |
|---|---|
| Use on a block | First point: its corner, the middle of its edge or of its side, whichever is nearest. Use again for the second |
| Sprint and use, twice | Those two points are an edge; so a plate fits any gap |
| Use on a plate | Its nearest edge or corner. The next plate closes with it there, at any angle |
| Wheel | Width in half blocks; with sneak it turns the plate by 15°, with sprint it changes the thickness |
| Sprint and use on a plate that stands | It grows one step thicker, outward |
| Sneak and use, or hit | Cancels |

- **Size:** no side longer than 16 blocks, and it must fit in a strip 8 wide. Corners go round it without crossing or pointing inward. Three make a triangle. Four that do not lie in one plane fold along the shorter diagonal, by at most 75°.
- **Thickness:** light 4/16, normal 8/16, heavy 12/16, massive a whole block; the quarters that armor is counted in. The two edges are the inner side; thickness goes outward.
- **Cost:** one item for each square block at normal thickness. Growing costs only what is added. Breaking gives all of it back.

## What holds a plate

- **Both ends must touch** a block, an end of a plate that has a hold itself, or a plate that has one at both its ends. The search begins at the blocks, so plates in a row or a ring that lead to no block fall.
- **Beside a slab:** a space that holds another block has no room for the plate's body. The plate is seen there, but nobody can stand on it or click it just there; aim beside the slab to break it. When the block goes, the plate fills the space. In a space shared with another module a hit counts for the one whose own cells it meets; if that is unclear, nothing breaks.
- **No two in one place:** plates may meet along an edge, a part of an edge or a corner, but none may lie in another, not even a second one like it. What two have in common must lie close to one real join, a corner or a stretch of edge from which they go different ways: within 2¼ thicknesses and half of either plate's reach, and never over the middle of one. That leaves a gap at a corner free until its plate comes.
- **It must share a face:** at least one of the whole cubes that stand for it in a ship engine lies face to face with the hull or another plate. Nearly every plate from edge to edge does. If not, the game says "Only an edge touches: move a corner onto the face of a block".
- **At most 64 plates are asked.** Where a chain goes on beyond them it counts as held: a large hull never falls because a search ran out.
- A plate that has lost the hold of an end, or one of its spaces, falls and drops its items. A command that clears the very space that keeps it takes the whole plate and leaves nothing. A block it runs into may be broken as long as the end still touches something.
- **Free space:** blocks, people, other modules and water stop it. Only at its two ends may it run into the hull. For people the stepped cells count, since those are what they bump into.
- **What is not loaded** is never taken for missing: a plate whose hold may lie in an unloaded chunk stays, and is looked at again.

## What it is to the game

- Every space it passes through holds a `module_body`, which people walk on and hit, with weight in quarters of a block. One of them keeps the plate, near its middle.
- The keeper saves corners, thickness and look (a look that is missing shows riveted iron and keeps its name). Every space saves its own 4 by 4 by 4 cells, so it carries people even while the keeper is not loaded.
- **The server decides everything again:** both ends on one ship, in reach, the clicked block or plate really holding an end, and the player allowed to build in every space the plate fills; other mods are asked with NeoForge's placing event. To grow, the click names the plate; if another one stands there by then, it is refused.
- It turns and mirrors with its ship or a structure.
- **Its picture** lies by the plate's plane and the world's grid, so plates in one plane match. Limits, written out in `PlateMesh.java`: on a slope rows match only between plates with the same lowest height; at about three degrees, where a plate stops counting as level, tiles can lie a quarter turn from their neighbour; and on plates askew to the grid the columns can shift when a ship is assembled, for neighbours alike.
- **For a shell** each space of it is as thick as the plate and of the material it shows, by the same list as any block (`Armour.Varied`). Where two plates share a space the thicker one counts, of equal ones the one set first. If its keeper is not loaded, it is a light hull. The ball that a great gun tears goes by the material alone, not by the thickness. A shell that breaks one space brings the whole plate down.
- Shots are not decided here but in the simulation · D-002, D-007.

## A list of plates

Ship builders and checks exchange plates as JSON, places in blocks, y up:

```json
{"plates": [{"look": "neutron:riveted_iron", "thick": 8, "corners": [[0, 1, 5], [4, 1, 5], [4, 4, 1], [0, 4, 1]]}]}
```

| Field | Meaning |
|---|---|
| `look` | A block of the tag above |
| `thick` | 4, 8, 12 or 16 sixteenths |
| `corners` | Three or four places on the inner side, seen from outside against the clock; the first two are one end, the rest the other |

A plate that leans on another may stand before it in the list: whoever builds from it tries those without a hold again after the rest.
