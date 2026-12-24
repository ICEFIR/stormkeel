---
kind: design
area: assets
status: draft
last_verified: 2026-12-24
---

# Still Models of a Ship

Parts of a ship that are no blocks and never move against her: a gun wheel at rest, a pipe, a banner, a clock. They are only seen. Blocks stay blocks, armor stays [plates](armor-plates.md), and what moves is a [machine](machine-sequences.md).

Code: `module/StillModel*.java` (which stands where), `client/module/StillModels.java` (drawing), `scripts/ship_parts/still_models.py` (exporter).

## Where they are kept

| What | Where |
|---|---|
| **Shapes**, each once | `assets/<namespace>/still/<file>.obj` and `.mtl`, in the form that `part_model.py` writes for machines, read by the same reader. `d 0` in the `.mtl` marks what one sees through. A corner `v x y z r g b` is painted: its texture is multiplied by that colour, which darkens or tints it but adds no light. Each of the three is a number from 0 to 1, and all corners of a face are painted or none |
| **Places** | In the ship, in the unseen block `neutron:still_model`: `{models: [{file, shape, at: [x, y, z], turn: [x, y, z, w]}, ...]}` |

`at` counts from the corner of that block; `turn` is a quaternion and may be missing. The block turns with a structure or ship. A mirrored part is a shape of its own. A model that cannot be read is left out, and the rest stays.

**Limits** stand in one place, `module/StillLimits.java`; the exporter reads them there. An unseen block that asks for more shows nothing, and the log says why.

## How they are drawn

- **One mesh for each unseen block:** all that it names lies on the graphics card as one mesh, drawn like a part of a machine. So it does not matter how far a model reaches or whether there are blocks around it. Chunk sections would not do: aboard a ship, and with Sodium anywhere, an empty one is not drawn, and Sodium cannot store what reaches more than 8 blocks out of its section.
- **Light:** each face has that of its own place. The mesh remembers it, and each place is compared with what is there now once in 20 ticks, a few in every tick; if one is another, the mesh is made anew, at most every 10 ticks. Beside the chunks of a ship the client has none, and the sky lights a place there in full, whatever the game says (`ShipLight`, the one rule for still models, machines, wings and plates). The blocks of a ship do not know where she flies, so the sky lights a face no more than it does its place in the world: her models darken with her in a hall. With a shader pack neither does.
- **See-through faces** are sent anew in every frame, so a model should have few of them. Solid ones are too, if the ship leans and is so far off that fog falls on them.

## What the exporter does

- It takes every drawn part that no foot of a machine carries. Two feet cannot carry one part, so nothing is there twice.
- It sets one unseen block for each cube of 16 blocks that holds models, in a free place beside a block of the ship. With one of them lost, only its own models are gone. These blocks count toward the ship's limit like any other.
- A shape longer than 32 blocks is cut into pieces, its faces too.
- An export takes the place of the one before. It refuses a part on a foot that is not there, two shapes of one name, and what the game would not take, such as a corner painted beyond 0 to 1: it names the model, the face and the corner.

## Not there yet

With a shader pack they cast no shadow in Iris 1.8.14-beta.1, like chests, machines and every other block entity: a fault of Iris that is cured in its source since 2026-10-29 and not released yet. Whether they cast one aboard a ship then must be tried.

People and shots go through still models. A model does not hang on a certain block or plate, so it stays when the wall behind it is shot away.
