---
kind: reference
area: assets
status: current
last_verified: 2026-12-21
---

# Dwarven building set

Shared pieces for every Koldrun city and ship. They are made of block placements with real ids and states, each checked against the installed game.

| What | Where |
|---|---|
| Blocks, shapes and drawing | [block_grid.py](../../scripts/ship_parts/block_grid.py) |
| Ids and states the game has; refresh with `python3 scripts/ship_parts/game_blocks.py` | [game_blocks.json](../../scripts/ship_parts/game_blocks.json) |
| Modules | [dwarven_buildings.py](../../scripts/ship_parts/dwarven_buildings.py) |
| Crag generator | [crag.py](../../scripts/ship_parts/crag.py) |

Modules come together only through `Blocks.place`. It refuses a filled cell unless the call says `over=True`.

## Modules

Each is a function of a seed and a few whole-block sizes. The seed changes stones, shutters, lamps and roof type. The wall face is y = 0, the front looks along -y and the floor is z = 0. Weight is the number of blocks in the sample on the sheet; a door counts as two.

| Module | Sample | Weight | Mostly |
|---|---|---|---|
| Window | 1 or 2 wide, 2 high | 16 | andesite bars 4, shroomlight 4, spruce trapdoor 4 |
| Tall window | 3 wide, 6 high | 65 | shroomlight 21, andesite bars 19, holdstone brick wall 12 |
| Cliff window | 3 x 3 stone box with its own roof | 35 | holdstone bricks 13, dark prismarine stairs 6, cut scoria 5 |
| Door | 1 wide | 8 | spruce door 2, cut scoria slab 2, lantern 2 |
| Lamps | post, and lantern on a bracket | 6 | lantern 2, cut scoria wall 1, holdstone brick wall 1 |
| Arcade | 4 bays of 3, 6 high | 195 | holdstone bricks 60, cut scoria slab 26, andesite bars 24 |
| Battlement | 11 long | 28 | cut scoria stairs 11, cut scoria slab 11, holdstone bricks 6 |
| Stairs | 2 wide, rises 7 | 61 | holdstone bricks 35, holdstone brick stairs 14, cut scoria wall 7 |
| Terrace | 13 long, 5 high, 4 deep | 158 | holdstone bricks 63, holdstone 59, cut scoria stairs 21 |
| Buttress | 9 high, 4 deep | 21 | holdstone bricks 15, cut scoria stairs 4, cut scoria 1 |
| Gable roof | over 7 x 7 | 113 | dark prismarine stairs 72, holdstone bricks 31, dark prismarine slab 9 |
| Hip roof | over 7 x 7 | 86 | red nether brick stairs 80, spruce planks 4, red nether bricks 1 |
| Small house | 7 x 6, one floor | 232 | red nether brick stairs 70, holdstone bricks 62, cut scoria 45 |
| Tall house | 7 x 7, two floors | 438 | holdstone bricks 165, dark prismarine stairs 71, cut scoria 54 |
| Watchtower | 7 x 7, 14 to the deck | 648 | holdstone bricks 238, holdstone 117, cut scoria 78 |

## Which block each part is

Vanilla 1.21.1 and Create 6.0.10. Slabs, stairs and walls are the ones of the same stone.

| Part | Block | Also used as |
|---|---|---|
| Walls | `neutron:holdstone_bricks` | stairs, slab, wall |
| Corners, pillars, string courses | `neutron:holdstone` | stairs, slab and wall of the bricks |
| Keystone over a tall window | `neutron:holdstone_pillar` |  |
| Bronze edges | `neutron:riveted_bronze` | slab, stairs, wall |
| Dark bronze straps | `neutron:bronze_trim` | slab, stairs |
| Plinths, sills, hoods, corbels, copings, parapets | `create:cut_scoria` | slab, stairs, wall |
| Crag, main tone, lit ledges, deep patches | `minecraft:cobbled_deepslate`, `minecraft:tuff`, `minecraft:blackstone` | slab, stairs |
| House roofs | `minecraft:dark_prismarine` | slab, stairs |
| Tower roofs and one house roof in five | `minecraft:red_nether_bricks` | stairs |
| Upper floors, rafters, tie beams | `minecraft:spruce_planks` | slab, stairs |
| Great windows | `neutron:hearth_window` |  |
| Light behind a small window, and its lattice | `minecraft:shroomlight`, `create:andesite_bars` |  |
| Doors and shutters, fixed open | `minecraft:spruce_door`, `minecraft:spruce_trapdoor` |  |
| Lamps, and the chain of a hanging one | `minecraft:lantern`, `minecraft:chain` |  |

Walls, fences, bars and stairs join their neighbours by the game's own rule (`Blocks.links`), so a corner stair forms only where two flights meet. The shape `corner` asks for one all the same; the block check refuses it where the game would straighten it. The shape `half` is an upright slab, open towards its facing.

## Crag generator

`CragPlan` is the whole input: a skyline of (x, height) points, ledges as level rectangles from the lowest up, a seed, the share of ledge that gets houses, and tower corners. `Crag(plan).blocks` is the result; the same plan gives the same blocks.

1. Rock rises ledge by ledge with broken steps at each cliff foot. The top ledge carries bare spires up to the skyline.
2. Each ledge side gets an edge of terraces or battlements with buttresses, one stair where it fits, then houses, arcades and lamps against the cliff. Windows go into the bare rock above.
3. Walls over crumbled ground get footings down to the rock.

Rock is a one-block shell and rooms are empty. Every block touches the rest face to face, so no piece is left loose when the crag becomes a ship; the tests check this.


## Forge lava

[forge_lava.py](../../scripts/ship_parts/forge_lava.py) draws our own lava once for the game and for films: numbers of eleven shades from cold crust to white-hot, 16 pixels a block, every picture a closed loop.

| Picture | Repeats after | Shows |
|---|---|---|
| `lake`, `rim`, `set` | 16 x 16 blocks | Working lake, half cooled along walls, nearly set |
| `run`, `fall` | 8 blocks along the flow | A stream up to 20 wide and a fall up to 8, with one hot core and cooled sides; each block shows its lane |
| `flakes` | 8 blocks along the flow | The two lanes that carry a flake of crust in some repeats |
| `thread`, `furnace` | 8 blocks; 4 x 4 blocks | A stream one block wide; an even glow behind bars |

Hotter places move up the scale of shades. More light alone turns the lava pale. Until the game has the block, a ship lists `minecraft:lava`.

