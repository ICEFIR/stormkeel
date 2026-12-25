---
kind: design
area: assets
status: current
last_verified: 2026-12-24
---

# Assets, 3D Models & Visual Direction

## Summary

**Our own look comes before the vanilla look** (D-112). Our concept art leads, and blocks, textures, light, water, sky and models may differ from the vanilla game wherever that comes closer to it, as long as Stormkeel stays consistent with itself: [one light](#our-own-shader-and-the-recommended-pack), [one style for each people](#one-surface-language-for-each-ship), [one texture size for each family](#texture-sizes), blocky shapes. Characters keep Minecraft's block heads and proportions ([D-099](../decisions/2026-12.md#d-099--2026-12-23--owner--every-character-must-feel-like-minecraft)).

Stormkeel works together with **Create 6.0+** and borrows from its language of machines, but its look is its own. Riveted brass, oxidized copper and dark andesite stand against high-energy cyan resonant crystals, violet EMP arcs, and the glowing golden honey tubes of the Koldrun dreadnoughts (D-006). All in-game textures, Minecraft 1.21.1 blockstates/models, and Blockbench `.bbmodel` mockups are generated and validated deterministically by `scripts/generate_assets.py`.


## Material Palette

Defined centrally in `scripts/generate_assets.py` (`PALETTE`) and enforced for both procedural textures and quantized concept imports (`--quantize`):

- **Structural metals:** Andesite dark/mid/light (`#30343A`–`#6A727C`), Industrial Iron (`#22262E`–`#3E444E`)
- **Create brass & copper:** Brass shadow/mid/light/bright (`#7A5622`–`#F8DE8A`), Copper coils (`#763C2A`–`#E09062`)
- **Crystal & cryo energy:** Deep/mid/glow/core cyan (`#0C5274`–`#E4FFFF`)
- **EMP & disruption:** Deep/mid/glow violet (`#4A1C7A`–`#D698FF`)
- **Viscous honey & thermal buffers:** Deep/mid/glow amber (`#9C560E`–`#FCCE48`)

## Matte block surfaces

Every render and in-game texture uses clean matte block surfaces. Brass, copper, and iron describe the color, block construction, and subtle bevel wear—not glossy metallic shaders or noisy micro-bump:

| Parameter | Official Target | Visual Intent |
|---|---|---|
| **Shader Response (Opaque Blocks)** | `Metallic = 0.0`, `Roughness = 0.86`, `Specular IOR Level = 0.14`, `Coat = 0.0`, **unmodified normals** | Crisp, clean Create-style block planes shaped by sunlight, sky fill, contact shadows, and warm bounce—zero metallic glare or noisy bump static. |
| **Tile Construction** | Smooth restrained dark charcoal/steel & ochre-brass faces with crisp thin pale catch-edges and dark border joints | Every full block reads cleanly side-by-side at thumbnail and `10×` crop scale; zero noisy speckle or repeated diagonal chevrons across flat walls. |
| **Material Differentiation** | **Iron/Steel:** charcoal face + subtle cool-grey bevel; **Brass/Gold:** warm ochre face + pale top bevel + dark joint; **Copper:** red-brown body; **Oak:** matte warm planks | Distinct silhouette & color readability even in deep shadow without relying on specular highlights. |
| **Reflective / Luminous Exceptions** | Water, sight glass (`IOR 1.46`), glowing honey chambers, cyan accelerator bands, pilot lamps, shield fields | Reserve specular reflection and emission strictly for fluids, glazing, and active energy/light sources. |

- **Ordnance & Effects Invariants:** Keep VLS missile launcher blast covers full-height and structurally sealable; show a hit on a shield as soft rings that spread from the point struck, as many and as strong as the blow asks for (D-093), without obscuring hull silhouettes; keep `Guide crystal` bus tiles 100% pure luminous white-cyan (`Emission = 1.45`)

## How something becomes beautiful here

For every block, machine, ship and effect, in this order:

1. **Begin with the plainest version.** Add only what is missed when one looks at it.
2. **Stay true to the picture that was liked.** Lay the two side by side after each round, not from memory.
3. **Big shapes before details.** If the outline and the large areas are wrong, no detail saves them.
4. **Judge it in the running game,** [in all the ways people play](../testing-strategy.md#looking-at-the-running-game). A render or a preview is not enough.
5. **Where plain blocks fail, use a model or a finer texture of our own.** It stays simple and blocky, and fits the rest of Stormkeel (D-112).
6. **Measure the frames** with many of them in sight, not with one.

## Our own shader and the recommended pack

Stormkeel always brings a shader of its own, and it is on by default (D-090). It does six things. The sky is painted while the game draws its own, the rest over the finished picture of the world (`OwnShader`, `LookCard`):

- **A sky of our own** (`SkyTable`, `dome.glsl`): pale rose at dawn, gold at dusk only round the sun, then rose, then blue away from it, also below the horizon, with a faint rose belt on the other side, and a deep blue hour once the sun has set. Its colours follow the height of the sun and not the clock. It lies over the game's dome; sun, moon and stars are still the game's, and what has set is hidden, however high a ship flies. In rain and thunder the game's own colours take over. Land that fades away fades into this sky. **Ships do not end at the view distance** (`ShipBoxes`): while our shader draws, the game's own fog is off, the land fades in our last step, and what lies in the box of a ship is left out of that. She fades by the air alone, counted from 0.85 of the view distance on: about one hundredth after 200 blocks, and after 3,000 a sixth of her own colour is left. This holds for the eight nearest ships that reach beyond the land. Land inside such a box does not fade either. Under water, blind or before a boss the game's fog stays. Nothing here draws a part of a ship that the game does not draw at all.
- **The light of the hour** (`SunHour`, `sun.glsl`): bright, clear days with cool shade, on which sides the sun meets at a slant are a little darker than the top, so that a white hull has form, a golden evening, and a moon by which ships, hills and shore can be read. Faces that look down get a little light back from sky and land. The path of sun and moon is tilted by 30 degrees to the south, because straight overhead they would throw every shadow under the thing itself; what one sees in the sky is tilted with it. With "full" the side of each surface is worked out from the depths: turned to the sun or moon, up into the sky, or away. With "light" the brightness of a colour has to do for that. Gold and brass keep their colour by day and are warmed at dusk, because gold beside a rose hull looks green otherwise.
- **Shadows of ships**, only with "full" (`ShipMaps`, `shadow.fsh`): by day, at dusk and by moonlight, on themselves, on each other and on the land. Each ship has a map of her solid half blocks in her own frame, so a ship that turns needs no new one. One ray for every second point of the picture, across and down, runs through that map towards the light, at most 64 steps far. Where the shadows of two ships meet, the darker one counts. Their edges get softer with the distance to what throws them (`edges.fsh`).
- **Contact lines**, only with "full" (`last.fsh`): a soft darker line where one plate meets the next, worked out from the depths alone. Aboard a ship that flies in the open they are in her rooms too, where they give furniture a footing on the floor. Closed rooms on land have none.
- **A glow round what shines.** It finds lights by their bright, full colours. White and pale yellow lamps are missed so far: by its colour alone such a lamp cannot be told from gold or brass, and those must not glow by themselves. A list of what shines will replace the guess.
- **The light of lamps** (`LampLight`, `LampMap`, `lamps.glsl`): white stays white beside a lamp, wood and brass glow amber. See "Rooms" below.

**Machines, wings and still models** cast shadows too (`DrawnThing`, `DrawnPart`). The half blocks that their faces run through join those of the blocks. They are asked up to ten times a second where they stand, less often when there is much to do, and worked out anew once they have moved about a quarter of a block or got another shape. A part of a machine that is hidden casts none. All ships together may keep 16 MiB of such half blocks in the game's memory; a thing for which there is no room, or that would need more than 2 MiB alone, casts none. If old and new shape do not fit side by side, the old one goes first. All of this goes in small steps of a fixed size, in turns, so a large model never holds up the others. Their shadows reach at most 48 blocks beyond the ship's own blocks.

**What the shadows leave out:** land, players and plates cast none. Glass, panes, bars and chains let all light through. A slope counts as steps of half blocks. Those steps would show as teeth where plates stand close together, so the shadow of something thin and less than about two blocks away fades, and the contact lines do its work. So low things on a deck throw hardly any. A ray that has not arrived after its 64 steps counts as light. The eight ships that look the largest within 512 blocks cast shadows. When a ship appears, hers build up over some seconds, because she is read in little by little, in turns with the others: each frame may take a twenty-fifth of the time since the last one for it, at least 0.4 and at most 2 ms.

**What the shadows may take** (`MapRoom`): all maps together never more than 32 MiB on the card and as much beside it, for blocks. A ship for whom there is no room gets a map in whole blocks, or in two or four at a time, and her shadows get coarser; one that fits not even so casts none. She keeps that map as long as she is near. Four times a second the ships and their chunks are listed anew, and what is no longer there leaves the map. Leaving "full" or the world gives everything back, and so does reading the resource files anew. Under water no ship casts; after five seconds there the maps go, and they build up again above it.

**Rooms.** A roof makes a place dark in the game already, so the shader must not shade it once more. Aboard a ship, with "full", it looks whether the watcher stands in a room (`Shelter`) and then leaves alone what lies under a roof, except where the sun falls in. On land, and with "light", it knows no roofs and asks only how much sky the **watcher** sees: in a closed room the sun colours nothing. Whoever looks in from outside sees the room tinted. **Lamps** (`LampLight`): the game lets lamp light turn yellow-brown as it fades, and then white walls look olive. With our shader it is brighter around the lamp and fades through amber to red-brown, white stays white beside it, and dim daylight in a room is a little brighter. That alone cannot make a thing brighter than its own colour. So the shader also holds a small map of the light the game knows, `96 x 64 x 96` blocks round the watcher (`LampMap`, `lamps.glsl`): beside a lamp wood and brass glow amber, white gets brighter and hardly warmer, the edges of the game's light squares are gone, and lamp glass is brighter than any paint. Aboard, the map is that of the ship and turns with her. A new or broken lamp counts from the next frame on. If there is more to read than 0.4 ms allow, the part of the map that has waited longest goes first, and of those that wait equally long the nearest. After a jump the light of the old place is never seen: what is not read yet stays as the game has it, and comes in from the watcher outwards. "Light" and "full" have the same lamps; only the direction the light comes from is left to "full". This happens where the game mixes its light (`LightTexture`), because in the finished picture nobody can tell a dim white wall from a sand-coloured one.

**White is white.** The rule for every colour of the shader: at noon and in the shade pale things are neutral or a breath cool, in dim rooms neutral or faintly rose, never yellow or olive. Only beside a lamp and while the sun is low are they warm.

**Not built yet:** reflections in glass and water, coloured light from windows, haze over the land. Menus are not touched. The hand is drawn after the shader and only gets the lighter table of lamp light, like all the game draws.

It needs OpenGL 3.2, as the game does. Only its last draw touches the game's picture. When its own pictures are made, for the first frame of each size, it checks that they are complete and that OpenGL reports no fault; that last draw is checked each time to have a picture it can draw into. If one of these checks or a program other than that of the shadows fails, the shader switches itself off until the next start and the plain picture stays. The sky has a fuse of its own, and without it the game's stays. The maps of lamp light have one too, and without them lamps shine as the game has them; so does the table. Whatever belongs to a world ends with it (`LookStore`), also when no frame comes after it. So have the shadows (`Fuse`): whenever ships are listed or maps are filled, first the copy of the picture is asked for faults and then they are, and after any failure of theirs they stay off until the next start, with one line in the log, while the light goes on. Any other fault the driver reports at another time is not noticed. The settings of OpenGL it changes are put back afterwards, and while it rests its pictures are given back; its programs stay.

| How somebody plays | What they see | What we promise |
|---|---|---|
| **With our shader**, the normal case | Our own light, glow and the shadows of ships today; reflection and haze are the aim. The player can set it to **off**, **light** or **full**. "Full" is the default: at 1920 x 1080 its light, glow and sky took 0.1 to 0.3 ms a frame on a strong card (RTX 5090 laptop) and 3.2 to 5.3 ms on a small chip built into a processor (Intel Arrow Lake, at full clock); "light" took 1.9 to 2.8 ms there (24 December 2026). The shadows of ships come on top with "full"; their maps for three flagships took 9 MiB. "Light" has no shadows | This is how Stormkeel is meant to look |
| **With a shader pack** | Ours steps aside as soon as a pack is in use. We recommend one: Sildur's Vibrant 2.03 High, with [our settings](../shader-pack.md) (D-089) | Looks good with the recommended pack. We never ship a pack or offer one for download |
| **Plain**, with neither | The painted textures and the light of the blocks | Readable and without faults: nothing black, missing or see-through that should not be |

**Who does what:**

- **The shader does the light.** Light, glow, reflection, haze, and the play of warm and cool belong to it. Textures no longer paint them in, except in a restrained version, so that the plain game stays readable.
- **White is white** (D-125): by day, in shade and in a dim room. Light is warm only close to a lamp and at sunset. For lamps this is being built.
- **The texture does the thing itself:** its material, joints, edges and colour, on [matte surfaces](#matte-block-surfaces).
- **Things that shine give real light** at their true level, never only a bright picture. Our shader and a pack both start from it. Material maps in the labPBR format wait: the recommended pack does not read them.
- **Shaders of single things**, such as the [shields](architecture.md#create-aeronautics--sable-integration) (D-080), also step aside for a pack. If any shader of ours does not compile, a painted or simply drawn version takes its place.
- **No layer that only adds light under a pack** (`RenderType.lightning()`, `RenderType.eyes(...)`). Some packs draw it black. All trails and flames go through `Glow`, which draws them as plain, fully lit surfaces then. Where something bright lies beneath, as in a wing window, the layer is left out.
- **Our own work only.** No code from other packs, and no mixins into the drawing of other mods.
- **Only a picture.** The server and the rules of the game never depend on a shader (D-003).

A new visual is finished when somebody has [looked at it in the running game](../testing-strategy.md#looking-at-the-running-game).

### What the shader does, and what comes

| Part | State |
|---|---|
| **Sky and light of the hour:** dawn, day, dusk, blue hour, night | Today |
| **Shadows of ships,** with their machines, wings and still models; soft edges, contact lines | Today, with "full" |
| **Glow** round what shines | Today, found by colour; a list of what shines will replace the guess |
| **Light and haze on far land,** so that near and far look like one country | Agreed, with a "hazy" and a "clear" setting (D-115); it follows as soon as far land itself, which is being built, draws. Far land shall reach 1,024 chunks by default, players can lower that, and it has to look right with our shader and with the recommended pack |
| **Dawn, dusk and twilight,** each with a light of its own | Being worked on; dusk is the furthest |
| **Reflections** in glass | Planned (D-098) |
| **Coloured light** from windows and lamps | Planned |
| **[Nature](#nature):** water, mist, rain, storm, clouds and sky | Planned (D-110) |

### Nature

**Planned, not built yet** (D-110). Water, weather and sky belong to our own shader.

| | What one sees |
|---|---|
| **Water** | It mirrors the sky, and with "full" also ships and shore as far as they are in the picture. Gentle waves in blocky steps, foam at the edge, clear in the shallows and deeper blue further out |
| **Mist** | It lies in valleys and over water and thins with height, so that one looks down on it from a ship |
| **Rain** | Cooler light, wet surfaces that shine, rings on the water. Never indoors |
| **Storm** | A dark wall of cloud, and lightning that really lights ships and land for a moment |
| **Clouds** | Heaps with body and lit edges, round but still stepping a little, and their shadows on the land |
| **Sunbeams** | Shafts of light where something really throws a shadow: ships first, then clouds |
| **Sky** | Stars and northern lights |

Snow, sand, leaves and fireflies are shared work: the shader changes the light and the air, and the [effects system](#glass-glow-and-effects) draws whatever one could point at.

**What we aim for** (chosen by the owner; our own look leads, D-112). Water is one water in different wind: clear to the ground close by and a mirror further out, calm in bays and still weather, a living sea with strong waves, foam and a path of sunlight far out. A storm is one storm at different hours: heavy and dark by day, torn open by a band of warm light in the evening.

**Inside a storm** (D-114) sight gets short. In its inner half one sees only one's own deck and what is near: a place to hide in and to fear. Its clouds hang about 200 blocks above the sea. One wind, the same for everybody, takes the one sea from calm to rough. The server also shortens how far guns, sensors and crews find a ship in there, the same for all, with the shader on or off; otherwise it would be no place to hide. Where exactly and by how much is open and comes with sensors.

**A storm can belong to a place,** not only to the weather. The server says where it stands, so everybody sees the same one.

**Rules:**

- **Blocky and calm.** Few steps, slow movement, no fine ripples and no noise. Lightning is rare, never fills the picture with white, and can be turned off.
- **Only a picture.** The server and the rules of the game never depend on the shader. Only inside the inner half of a storm may mist hide an enemy that could otherwise be seen. Apart from that, the server shortens how far ships are found in storms, for everybody and with the shader on or off (D-114).
- **One haze** for near land and far land (D-115). "Hazy" is the default, because it shows how far away things are, and a player can choose "clear". The higher one flies, the thinner it gets.
- **On small chips we cheat more** (planned). A weak chip, built into a processor or simply old, gets the same beauty by cheaper tricks instead of going without: drawn instead of calculated, at half the size, or renewed less often. That is what "light" is for. At the first start the game shortly measures what "full" costs, and begins with "light" if that is more than about `3 ms` a frame (a first value). So the small chip of a laptop will mostly start in "light". It goes by what a chip can do and not by its name, and a player can always choose. Only what no trick can save drops out. The colour of water, haze, the darker light in rain and dry rooms always stay, and so does the lightning of a called storm, unless the player has switched it off.
- **Nobody loses anything.** The plain game keeps its own water, rain and clouds. With the recommended pack ours rests, and a called storm shows what the pack can show.
- **Our own work only,** as for the whole shader.

**Order** (D-128): water first, then clouds and sunbeams, then mist, rain, the storm and the rest of the sky. What each step costs is written here once it has been measured.

## Glass, glow and effects

**Planned, not built yet** (D-098).

- **One reflecting crystal glass for all peoples.** Sky, sun and light show in it. A people gives it its own tint and frame, so nobody makes a new special glass for each ship. Forge windows keep their own heat glass, because they have to show fire.
- **One list says what shines and what reflects,** block by block and with its strength. Our shader, the reflections and the light in the world all read that list.
- **A joined window looks the same in whatever order its blocks were laid.** The frame follows the finished outline, never the way it was built.
- **With a shader pack** the glass must hold up as well: some packs take over the drawing of the sky, and then our reflections need a sky of their own.
- **One system for all effects.** Flash, smoke, sparks, flames and splinters of every weapon go through one system on the graphics card, each as a few lines in a table. No weapon gets a system of its own.
- **An effect is as strong as its cause.** Its size, brightness and length follow the strength of the shot, the blow or the engine behind it, as with [hits on shields](ship-modules.md#how-a-shield-looks) (D-093).

### Armoured glass

Every people has a glass for its ships that is far harder than ordinary glass, which stays weak (D-108). Which one a ship carries shows whose she is. Veilglass stands as [a block](#building-blocks) with the armour of the white plates; that it throws beams back is not built yet, and neither are the other two. **Radiant Glass** is a hardened composite: layers of glass and hardened material, infused with radiant magic.

| Glass | Strong | Weak | Look |
|---|---|---|---|
| **Veilglass** (fae) | Throws beams and energy back | By far the most expensive; the heaviest shells crack it, as they do the white armour plates | Night blue from outside, clear from inside |
| **Rune Glass** (dwarves) | Best against shells; needs no power | Very heavy; small, thick panes; weaker against beams | Deep amber; a rune lights up where it is hit |
| **Radiant Glass** (humans) | Cheap; large panes, quick to mend; harder while the ship feeds it light | Without power a step below the other two | Clear, with thin layers of gold inside |

**Numbers are open** and come with the blocks. Planned: Rune Glass as hard as Runic-Steel, and Radiant Glass as hard as human armour plate while it is fed and clearly less without power. For that a block needs a second value for its other state, which is not built.

## Texture sizes

The standard for everything of ours, blocks and models alike, is **32 pixels a block** (D-084). A texture may have more where the thing needs it. Allowed are 16, 32, 64, 128, 256 and 512.

| Pixels a block | For |
|---|---|
| 16 | Only what is meant to melt into Minecraft's own blocks, and older families until they are drawn anew |
| 32 | The standard |
| 64 | Things near the eye: blossoms, carvings, cloth, small machines |
| 128 and 256 | Hero pieces: a ruler's gown and face, a throne, a great tree, emblems, name plates |
| 512 | One large single picture on a model that our own code draws, never blocks and items |

- **From 128 upwards a reason is needed**, one line in `LARGE` in [faction_blocks.py](../../scripts/faction_blocks.py).
- **One size where things meet.** Blocks of one family that touch, and all textures within one model or one block, have the same size. So have those that our own code draws on one thing (`DRAWN_TOGETHER` in [building_blocks.py](../../scripts/building_blocks.py)). If a model borrows a texture of another size, it gets its own copy. Only a texture of one plain color fits beside any size. `just assets-check` refuses such mixes and any other size.
- **Drawn anew, never enlarged.** Doubling the pixels of an old tile gains nothing. Each family is redrawn as a whole, one after the other.
- **The look stays.** Clear blocky shapes, matte and calm. No photo textures and no noise. The finer pixels serve material, thin lines, quiet surfaces and a little soft shading; the rest of the light is [the shader's work](#our-own-shader-and-the-recommended-pack).
- **Judge it in the running game**, close up and from 15 blocks away. Very thin lines can flicker from far away, because Minecraft shrinks all block textures in four steps only.
- **Joined blocks and moving pictures cost the most.** A joined sheet holds 256 tiles, and a moving picture is sent to the graphics card again and again.
- **Large single pictures belong outside the block atlas**, as textures of their own. Models that our own code draws can use such textures; plain block models cannot.

## Building blocks

Ships and towns are built from placed blocks, and Minecraft and Create are the starting palette, not the limit (D-021). For every surface:

1. **Vanilla** if it gives the look.
2. **Create** if vanilla does not.
3. **Our own block** if neither does, or if the ship needs the block to do something.
4. **Our own line or model** where a whole block is too coarse, such as a cable, a tube or a valve (D-042). A player places it like any other block.

Each empire gets a small set of strong, reusable blocks, about 8 to 12, instead of a large catalogue. **Status: all three sets are registered** in their own creative tab and still growing. The Solaric set (D-023) is small on purpose: copper is waxed cut copper, decks are spruce, and turning sails are Create's.

| Set | Block | Shapes | Used for | Why our own |
|---|---|---|---|---|
| Koldrun | `riveted_iron` | full, stairs, slab, upright slab, wall, trapdoor | Hull plate, girders, doors | Warm dark iron as in the ship paintings; Create's iron block is a cooler grey and has no stairs, slab or wall |
| Koldrun | `riveted_bronze` | full, stairs, slab, upright slab, wall | Polished, golden brown: deck bands, gears, bodies of rings and collars | Create brass turns to sandstone at ship scale |
| Koldrun | `bronze_trim` | full, stairs, slab, upright slab | Dark, red-brown: edges of rings and collars, engines, teeth under a band | No dark bronze exists |
| Koldrun | `blackened_iron` | full, slab, upright slab | The skin of a great gun | Near-black and still warm, as iron after many shots |
| Koldrun | `aged_bronze` | full, slab | Collars and small parts on black iron | Deep gold, between the bright bronze and the red-brown trim |
| Koldrun | `dark_iron_ladder` | on a wall | Ladders in halls, shafts and hulls | The game's is wood, Create's pale or shining; this one stays quiet on dark stone, and a run of them has no seam |
| Koldrun | `dark_iron_chain` | along any axis | Cranes, hoists, anchors | The chain of the dwarves; every people gets one of its own. Links half a block wide, two to a block, with a light edge, so that it reads against the sky; the game's chain vanishes from afar. On purpose heavier than the game's: it needs a stone pickaxe and resists blasts as the other forged iron does |
| Koldrun | `dark_iron_lamp_chain` | along any axis | Hanging lamps | The same chain, four pixels wide; it runs without a seam into the loop of the hanging `dark_iron_lantern` |
| Koldrun | `dark_iron_lamp` | full | Lamps let into piers and floors | Fire behind dark amber glass in an iron frame; nothing stands out of the block, so loads and trolleys pass. A frame of its own on each block; level 15 |
| Solaric | `studded_steel_chain` | along any axis | Anchors, cranes, loads | The chain of the humans: a ship's anchor chain with a brass stud across every link |
| Ilora | `pearl_chain` | along any axis | Work and loads | Long narrow pearl links on small gold rings, never heavy iron |
| Ilora | `crystal_chain` | along any axis | Halls, lamps and gardens | Slim crystals on fine gold rings; gives no light. The builder of a place picks the fae chain that fits it |
| Koldrun | `umber_bronze`, `riveted_umber_bronze` | full, stairs, slab, upright slab | Dwarven hulls and window walls | Dark brown with gold on edges and rivets, so that lit windows stand out in the evening; a redder brown looked like rust on a whole ship; the bright bronze stays for others |
| Koldrun | `holdstone` | full | Town and citadel walls | Grey-taupe between Create's cut scoria and cut tuff, as in the ship paintings; neither game has it |
| Koldrun | `holdstone_bricks` | full, stairs, slab, wall | Tall walls, stepped stone roofs, battlements | Same stone |
| Koldrun | `holdstone_pillar` | full, any direction | Ribs, pinnacles | Same stone |
| Koldrun | `honeyglass` | full, pane | Recoil tubes, engine hearts | Honey blocks are sticky; Create's tank is copper |
| Koldrun | `amberglass` | full, pane | Windows one can see through | One pane of any size with a frame only around all of it; the thin pane has none. A broad streak of light here and there. It glows honey gold at night. Orange stained glass is flat and gives no light |
| Koldrun | `clearglass` | full, upright diagonal | Thick windows of any size to look out of | Quite clear, with one thin bronze rim round the whole window and a faint stroke of light in its corner; vanilla glass shows every block |
| Koldrun | `heat_glass`, `kindled_heat_glass` | full | Great windows before a forge and its channels; the kindled one where nothing bright stands behind | Thick amber panes up to four by four blocks in iron bars with bronze plates on the crossings. The kindled one has a sheet of amber inside and gives a little light; both leave the glow of the fire to the fire |
| Koldrun | `heat_glass_floor` | full | Streams of lava under a floor or a stair | Thicker and browner, so that the fire below shows as an ember. Panes of up to four blocks along the strip between iron bars, a thin edge beside it, and a pane on every side that stands free |
| Koldrun | `heat_glass_lid`, `heat_glass_riser` | thin lid, upright pane | Closing a gutter of `deep_lava`, on the level and on a stair | Clear, for the lava is what one should see. The lid lies in the block above the lava and is cut like the floor; aimed at the surface of lava it is laid over it, so one closes a full gutter lid by lid; the riser stands before a fall of one block, and both fit in one block |
| Koldrun | `heat_glass_pipe` | upright pipe | `deep_lava` falling through a hall in sight | Holds the lava in its own block, fills from above and drains when that stops. Bronze rings at its ends, more by hand |
| Koldrun | `forge_frame` | full | Round heat glass | Forged iron with a bronze band along the opening, and a bronze piece in each corner |
| Koldrun | `quenchglass` | full, pane | Cooling water beside the honey rings of a barrel | Dark, moving water with few bubbles behind clear glass and hoops; gives no light. Its state `boiling` is for the time after a shot; no gun sets it yet (D-068) |
| Koldrun | `gun_shell` | a quarter: foot, band, body, nose; points any way | Shells of great guns in stores, lifts and trays, two by two blocks thick | For show only. Four whole blocks look like a crate |
| Koldrun | `gun_coil`, `gun_coil_half` | winding on a plate, looks any way, barrel any way; the half one leaves the inner half free | Electric guns, behind glass | Five steps from dark to the shot, with light; windings side by side make one bar. The winding is a texture of its own, so a moving barrel changes only that |
| Koldrun | `chalk_marks`, `kettle`, `tool_board` | flat on a wall; standing on a floor, slab or pipe; flat on a wall | Signs that people work here: tally strokes in fives, a kettle, tongs and gloves | For show only. Neither game has them |
| Koldrun | `mugs`, `wood_carving`, `crew_cloth` | one to three on a floor, table or slab; flat on a wall; flat on a wall | Small signs of life: mugs on a table; a ship, tally strokes or names cut into the wood; a red cloth with a hammer over a bucket | For show only. The signs in the names are our own |
| Koldrun | `ember_plate` | full | Flues, engine throats, hot rock | Shows four heat levels; magma cannot cool |
| Koldrun | `forge_lava` | full | Lakes of lava | Slow, heavy and dark-crusted, in one picture 16 blocks wide; stays where it is put. `crust` lake, rim or set, and furnace or blaze for windows; burns like magma until it has set |
| Koldrun | `forge_lava_stream` | full, flows four ways | Streams on a stair and falls | One picture as wide as the stream, 1 to 20 blocks: hot core in the middle, cooled sides; wider ones part into several. Burns like magma, always |
| Koldrun | `ember_seam` | full, foot in any direction | A thin line of heat along a hull, throat or ceiling | No dark block carries one; a full lava seam is too bright for trim |
| Koldrun | `rune_plate` | full, facing any side | One of eight signs in dark iron with a bronze edge | Dark or lit; an empty hand picks the sign, and lights it when sneaking |
| Koldrun | `rune_inlay` | full | Large signs, one block for each square | Dark, dull red or lit, with a seam that keeps the blocks of a sign apart; sneak with an empty hand to change it |
| Koldrun | `ember_line` | full | Unbroken glowing lines: ring seams, arches, gaps between slabs | The inlay without its seam; the line of `ember_seam` is thin and sits in a plate |
| Koldrun | `hearth_window` | full, pane | Lit windows in a wall one block thick | Shroomlight behind bars needs two |
| Koldrun | `lantern_glass` | full, facing any of four ways | Windows of a bridge or hall in which people keep watch | `hearth_window` is a wall from inside; this one burns outward like it, joins it, and is clear from within |
| Koldrun | `crimson_canvas`, `teal_canvas`, `ochre_canvas` | full, slab, upright slab | Banners on ships and towers, cloth in halls and cabins | The weave of `red_canvas` in dark, heavy colors; wool is bright indoors and has no thin pieces |
| Koldrun | `hewn_stone`, `dark_hewn_stone` | full, stairs, slab, upright slab, slope, wedge | Walls of older ships and strongholds; the dark one for the heavy courses below | Large rough blocks with a smooth margin and straight joints that run on over 16 blocks and all shapes, with a worn edge only where the wall ends; the game's stones repeat in every block |
| Koldrun | `dark_iron`, `dark_bronze` | full, stairs, slab, upright slab, slope, wedge | Forged hulls, great guns, towers | Riveted plates four blocks long and two high that run on through all shapes, with a rim only where the metal ends |
| Koldrun | `worn_iron`, `old_bronze` | full, slope; worn iron also slab | Where a plate was mended; old guns | The same plates in lighter iron and duller bronze |
| Ilora | `faeglass` | full, pane, steep and shallow slope, diagonal | Windows and glass roofs one looks out of | Clear to look through, yet one sees that it is there: one edge of shadow, pearl and blue light round the whole window, a cool tint toward it, long glints across all blocks; vanilla glass shows every block and has no slopes |
| Ilora | `veilglass` | full, blue on any of its four sides | Bridges from which people keep watch | Deep night blue from outside and nothing at all from within: no frame, no joint, no tint. Where a wall goes in steps, one block deep and up to two long, one straight slant goes over each step from corner to corner, so that nobody within sees the side of the next; across longer steps, as at the inner corner of two walls, one still sees the outside of the other. The view out counts more than the look. Placed from the room it is blue to the outside, sneaking the other way round; a wrench adds or takes a blue side, and turns the block from above or below. From within it is as clear with a shader pack; outside, the light of the pack changes the blue a little. Crystal grown into it by fae magic makes it as hard as the white armour, to tools and to shells (D-107); all other glass is a light hull. It is to be the dearest glass of all, from the rarest fae crystal and Create's machines, and has no recipe until that is made |
| Ilora | `white_ceramic` | full, stairs, slab, upright slab, wall, steep and shallow slope | Hulls and terraces | Quartz has no plate joints |
| Ilora | `pearl` | full, stairs, slab, upright slab | Walls and pillars of rooms inside | White, rose and blue drift over the wall in one dull picture 16 blocks wide; no block of either game does that |
| Ilora | `pearl_tiles` | full, stairs, slab | Floors and walks beside the pearl | Grey pearl in quiet tiles of 2 by 2 blocks, joints on every even line; the white pearl is too bright under one's feet |
| Ilora | `pearl_ladder` | on a wall | Ways up in rooms where nobody should notice them | Four thin rungs without bars; both games have only ladders with a frame |
| Ilora | `gilded_ceramic` | full | A thin gold line on white | None exists |
| Ilora | `gold_trim` | full, stairs, slab, upright slab | Hull lines, wing edges, pillars | Smooth metal with one fine line around each block; the gold block is harsher and has no shapes |
| Ilora | `vermilion_inlay` | full, slab | Red bands between gold lines | Red concrete is plain and has no slab |
| Ilora | `vermilion_lacquer` | full, slab | Long plain red strokes | The red of the inlay without its gold lines |
| Ilora | `dusk_rib` | full, stairs, slab, upright slab, steep slope | Ribs, undersides, plinths | Basalt is not blue and has no stairs |
| Ilora | `dusk_plate` | full, stairs, slab, upright slab, steep slope | Dark hull between the white armor | Same, and darker than the rib |
| Ilora | `night_blue` | full, upright slab | Bands and niches beside the pearl | Deep, dull blue, bluer than the dusk plate |
| Ilora | `midnight_plate` | full | Quiet dark walls and domes | Nearly black with a breath of violet and hardly a joint; the dusk plate turns black under weak lamps |
| Ilora | `dusk_window` | full | Rows of small lit windows in the dark hull | Six patterns picked by position, so a long flank shows no repeat |
| Ilora | `gallery_window` | full, steep slope | Even rows of small lights along a gallery | Two lights in white, blue or amber, chosen per block; by position, a few have one out or brighter |
| Ilora | `crystal_panel` | full, slab, upright slab | Windows, engines, wing petals of smaller ships | No vanilla block glows blue; can be lit or dark, and the full block hot |
| Ilora | `petal_glass` | full, thin panel | Wing crystals of smaller ships | Shows cyan, amber or gold |
| Ilora | `petal_glass_vein` | full | The dark V in such a wing crystal, and other line patterns | A line drawn over many blocks; see below |
| Ilora | `crystal_window` | full | Large framed crystals | One frame around any outline; see below |
| Ilora | `crystal_conduit`, `crystal_conduit_half` | line on any face | Energy lines along decks, walls and slopes | Joins by itself; see below |
| Ilora | `vermilion_line`, `gold_line`, `gold_hairline`, `vermilion_border`, `gold_border` | flat line on any face | Thin painted lines over decks and steps; borders along the foot of a wall | A line in its own blocks breaks at every step; these join like the conduit |
| Ilora | `light_band`, `light_band_half` | line of light on any face | Light for rooms without a window, as a line along walls and floors, never as a glowing ceiling | Pale, even and still, level 14; joins like the conduit. It carries nobody: a Dawn-Ribbon is another block |
| Ilora | `blue_light_band`, `blue_light_band_half`, `bare_blue_light_band`, `wide_blue_light_band` | line of light on any face | Night lines along a hull, that fade toward the bow; the bare one without the pale rail, for windows in a dark wall; the wide one, half a block and also without a rail, up window posts | `glow` 0 to 5: from an unlit band to the blue of a lit crystal panel, light level 0 to 10. `color` is blue or gold: a click with yellow or blue dye |
| Ilora | `crystal_spire` | base, shaft, tip, points any way | Slender towers with a crystal point that glows softly | Neither game has one |
| Ilora | `cut_crystal` | points any way | Large single crystals in a golden cup, with the same soft glow | Amethyst is purple and has no setting |
| Ilora | `crystal_blade` | bud, foot, shaft, shoulder, tip; upright, in eight directions | Clear blades of light in rooms and gardens, one block high or as tall as wanted | Pieces choose their part by what stands above and below; light 14 at the foot down to 9 at the tip |
| Ilora | `round_rim`, `round_steps`, `round_foot` | 14, 9 and 2 pieces, turned and mirrored | Round things in still water: a wide gold rim, low steps, and the foot of a single pillar | They lie on the course over the water. A new piece goes on round the middle of the one beside it |
| Ilora | `ceramic_barrel` | tube, muzzle, any way | Barrels of small guns | Eight-sided; no round white block exists |
| Ilora | `petal_hinge` | axle, drum, any axis | Where the wing petals turn | Create's shafts are thin and grey |
| Ilora | `blossom_lamp` | full | Flower lamps | The sea lantern is green and plain |
| Koldrun | `deep_lava` | a liquid, by the bucket | Lava in the gutters, pipes and falls of a hall | In the open it runs as far as lava. In a gutter one block wide with a cover it runs on for 32 blocks from its source or from the foot of a fall, then lies still. On a stair behind risers it shows as one stream from top to bottom. It burns who touches it, lights nothing around it, and tanks and pipes take it as lava |
| Ilora | `still_water` | a liquid, by the bucket | Ponds in halls and courts, and round an engine's crystal | Lies still, aboard a ship and beside a hole too, and light lies only where the builder wants it; vanilla water runs out and shows no light |
| Solaric | `brass_plate` | full, stairs, slab, upright slab, wall | Hull plate, bands, the crown | Create's brass block is pale, framed and has no shapes |
| Solaric | `forged_steel`, `bolted_steel`, `forged_brass`, `forged_dark_brass`, `forged_bronze` | full | Great guns, their carriages, turrets | One forged piece over many blocks; Create's iron shows a frame round each |
| Solaric | `steel_hoop`, `brass_hoop` | full, any axis | Riveted hoops and brass rings about a barrel | No ring closes over the steps of a round barrel |
| Solaric | `brass_strake`, `dark_brass_strake`, `steel_strake` | full | Long planks, level or upright, on hulls, armour walls and frames | Plates look like stacked bricks on a large hull |
| Solaric | `cog_crest` | four by four, any way | The ship's cog, let into blue steel | A picture this large needs its own blocks |
| Solaric | `brass_window` | full, pane | Lit windows of bridge and galleries | Create's windows give no light |
| Solaric | `brass_lantern` | standing or hanging | Lanterns under the ports and ceilings of a ship | The game's lantern in brass with amber glass, so that it goes with the lit windows; its light is the same |
| Solaric | `sash_window`, `brass_sash_window` | one block | Windows of houses and shops, with a real room behind | Vanilla panes have no bars or sill; Create's frames are thick and their glass is blue |
| Solaric | `red_canvas`, `red_canvas_seam` | full, slab, upright slab, and stairs of `red_canvas` | Fin sails, gun covers, awnings, the carpet on a flight of steps | Create's sail is a thin panel; wool has no shapes or seams |
| Solaric | `pegged_spruce`, `pegged_dark_oak`, `pegged_oak` | full, stairs, slab | Hull, decks and floors of ships | Broad and narrow boards, three to five blocks long, with wooden pegs, in one picture of 8 by 8 blocks; the planks of the game end at every block |
| Solaric | `cream_plaster` | full, upright slab | House walls between timber | Quartz is cold, sandstone yellow, limestone grey |
| Solaric | `oxblood_panel` | full | Painted panels, shop fronts | Mangrove is brick red, red nether brick nearly black |
| Solaric | `clock_face`, `great_clock_face` | one block, three by three | Clocks on towers, stations and shops | Eight sides, a bronze rim and two hands that stand at any quarter hour; neither game has a wall clock of this size |
| Solaric | `fishing_net` | on a wall, hanging free, thrown over a block, heap | Harbours | No net exists; cobweb is white and holds you |
| Solaric | `deepslate_tile`, `copper_shingle`, `weathered_copper_shingle` | upright slab | Steep roofs in slate, bright and green waxed copper | Neither game has upright slabs; these point to the games' own textures |


How those that need more than a click behave:

- **Upright slab:** stands against the wall you click, or along the nearest edge of a floor or ceiling. A second one fills the space. Neither vanilla nor Create has one that is a plain block. A steep roof is one full block with an upright slab on top, then one block further in: two up, one across.
- **Mugs and carvings:** click with another mug to add it, up to three, as with candles; sneak to put it elsewhere. Sneak with an empty hand to pick another carving. Chalk marks, tool boards, carvings and crew cloth need something behind them that is not replaceable, also a stair, glass or a fence; they fall off two ticks after it is gone, so a wall that is only being moved or replaced keeps them.
- **Gun shell:** four quarters side by side turn themselves into one ring, in any order and wherever you click; a full ring takes no more, so shells may stand close together. All four become the same part. On top of one, a new quarter goes on with the next part: foot, band, two plain pieces, nose. It stands on a floor and sticks out of a wall; sneak to lay it down the way you look. Sneak with an empty hand to change the part of all four.
- **Slope:** a slanted wall (steep, two up for one across) or roof (shallow, one up for two along) in two halves. It turns like stairs; placed on another slope, it carries the slant on. Bodies feel four small steps. The `slope` of the gun plates has 45 degrees and is whole in one block, standing or hanging as stairs do; beside its like it makes one long plate.
- **Petal glass vein:** the line climbs four blocks for each one across. A new block carries on the line it touches, so a V is one point with blocks stacked on it. An empty hand picks the next piece.
- **Joined bands and panes:** `amberglass`, `clearglass`, `faeglass`, `crystal_window`, `crystal_panel`, `petal_glass` and `hearth_window` become one pane of any outline with one frame. The burning side of `lantern_glass` runs on into `hearth_window`. Its fire also runs round every corner where two walls of it meet; for a cut corner, lay steps of blocks that touch side by side. `faeglass` also joins blocks with slopes wherever their glass ends on the same line: round corners, from a steep slope to a shallow one and over a ridge. Its thin panes join only thin panes, also where one arm goes on and the other does not: at a block or slope of glass they end in an edge, since they stand half a block behind its face. Its `diagonal` is a pane at 45 degrees in one block; the next one goes one up and one in. Two such rows touch only along an edge, so on a moving Create machine give each row something beside it to be glued to, or the upper one stays behind. These see-through and glowing blocks have been looked at without shader packs only. `bronze_trim` and `vermilion_inlay` become one band of any width. Only the client draws this, with Create's connected textures and one sheet of tiles per texture; the world stores nothing. Hull materials such as `white_ceramic` and the riveted metals stay single: joined, a broken block took the client more than twice as long to redraw.
- **Heat glass:** all glass that touches in one wall is one opening. The box round it is cut into as few columns and rows as will do, four blocks at most and as even as can be: 28 give seven of four, 6 give two of three, 7 give four and three. So bars run straight through, whatever the outline. This is done anew whenever a player lays or breaks a block, and turns the forge frame round it too; an opening may be 64 blocks wide and high, and glass beyond that cannot be placed. The bars belong to the glass, so there is no bar block. Each block keeps on which sides its pane goes on, so a ship or a structure may have other panes, built in any order. It looks the same from both sides; `axis` is the way one looks through, and left is where x, or z, grows smaller.
- **Diagonal walls:** a `_wedge` is half a block cut upright from corner to corner, whole or half as high. It fills the notches of a wall at 45 degrees, so that wall, edge and window run smooth; `clearglass_upright_diagonal` is the pane for it. `facing` is its wall on the left as one looks at the long side from outside, the other wall is the next one clockwise.
- **Forged plates:** `dark_iron`, `dark_bronze`, `worn_iron` and `old_bronze` wear one picture of 8 by 8 blocks, laid by the block's place, and over it a rim where the metal ends. The rule is one for all shapes, those to come included: a pixel has a rim if from there it is less than two pixels to a place where the surface does not go on, or where the same metal stands on it. It follows from the outlines in the models alone. A shape finer than half a block needs new stamps in [plate_rims.py](../../scripts/plate_rims.py); the tests say so. Any material can have this: `wide` and `rim` in [building_blocks.py](../../scripts/building_blocks.py), its picture and one small function for the rim. Parts that turn know no place, so they wear `dark_iron_tile` or `dark_bronze_tile`.
- **Forged metal:** the five forged and bolted blocks join like the bands above, steel of every `temper` with each other, with `bolted_steel` and with the `cog_crest`. A hoop shows a border only where it ends along its axis, so it runs round every step of a barrel. Use them for guns and machines, not for hulls. A `strake` joins nothing, so a hull of it costs no more than one of plates: its ends are open, and `plank` sets the way it runs and the joint where it ends. A cog crest beside another part goes on with the picture.
- **Still water:** a liquid of our own that never flows, never makes a new source and is not pushed away by running water. One swims, drowns and rows in it, it puts out fire and breaks a fall. Take a wall away and it stays as it is. The bucket is made of an empty one, a snow block and a lily pad. Each block has a `look`: `plain`, `faint`, `glimmer`, `bright` or `gold`; put the bright ones at the foot of what shines, then fainter ones, and `gold` only along a rim. Sneak with an empty hand to pick the next one. The light is painted on the water, so it lies in the same place from wherever you look; its strokes run across the way you looked when you poured (`axis`). At the ends of its strokes a brighter block gives way to a fainter neighbour, each stroke at another place. In a room without any light the pond fades too. The surface is opaque. One climbs out over a shore up to half a block above the water's block, but not over one a whole block above it: build a step there. The game's lily pad does not grow on it.
- **Sash window:** clear glass in thin bars of real depth, in the middle of its space. Windows that look the same way join into one of any outline, with one frame and one sill; the client draws that and the world stores nothing. It gives no light of its own: put a lamp in the room. An empty hand hangs white, red or blue curtains.
- **Crystal conduit:** the look of the fae [energy line](ship-modules.md#2-the-modules); it carries nothing yet. A line on the surface you click, up to six in one space. It joins every neighbour whose end it meets: straight on, round inner and outer corners, up a step of half a block or a whole one, over slabs and slopes. The half conduit lies against one side of its space; two back to back make a line exactly between two rows of blocks, and a whole one can branch off beside them. In an inner corner a click on the second wall takes it round. A strand that ends in front of a crystal, one of the tag `crystal_conduit_ends`, runs up to it; that is only its shape, no light or signal passes on. `glow` 0 to 3 is its steady light, and a single slow change is fine; a light that runs along a line, or along a row of runes, has to be a glow the client draws over the blocks. Measured on flat ground with a software graphics driver, a wave through 1,800 blocks at 10 blocks a tick changed 26 blocks each tick, which cost the server 0.2 ms, but each client 6 ms of its drawing thread and 9 ms of helper threads, and a hull full of blocks will cost more. Without support it falls off. A piston makes it drop, whether it pushes the line or the block below; on a moving Create contraption it rides along with the blocks it lies on, without glue, turns with them about any axis, and lets go of what stayed behind when it is set down. Only the faces are stored, so a ship can turn without breaking a joint; the rules are in `block/line/Joints.java`, and in `lines.py` for the previews. At the very edge of a ship's plot a line or a joined pane may be drawn joined to a neighbouring plot; nothing is stored.
- **Canvas lets light through:** in all colours and shapes, as glass does, for daylight and lamps. It stays a whole block to look at and to stand on. So the hull under wide fin sails is lit, and so is a room under a canvas roof.
- **Red canvas seam:** a stripe along the middle that runs like the grain of a log, on full blocks and both slabs. You place it where you want it, about every third block; nothing moves it afterwards.
- **Clocks:** an empty hand moves the hands on by a quarter of an hour, sneaking by a full one. They stand still until someone sets them. The great clock fills three by three blocks and needs them all free. It stands whole or not at all: break any part and all nine go, for one item. Pistons leave it alone, and a schematic cannon leaves it out. A ring of `brass_plate` round it makes a tower clock of five by five.
- **Fishing net:** it hangs on the wall you click, free in the middle of its space under a ceiling, and lies in a heap on a floor. Sneak with an empty hand to change the form. The thrown one belongs on top of a barrel or crate and falls down the side it faces; to break or change it, aim at its top.
- **On a moving Create contraption** clocks and nets ride along with the block they lie on, without glue. Clocks turn with it about any axis, and lie flat if it does. Ropes hang down, so a net that is turned over drops as an item when it is set down. Neither needs a wall: take it away and they stay.

`just tile-sheet` draws every tile, laid three by three, into one picture.

**State.** `ember_plate` has `heat` 0 to 3, `petal_glass` has `tone` calm, amber or gold, `crystal_panel` has `lit`, and its full block `tone` as well. `rune_plate` has `lit`, `rune_inlay` and `ember_line` have `glow` dark, dull or lit, both gallery windows have `lights` white, blue or amber, the conduits have `glow` 0 to 3, `forged_steel` has `temper` from black over plain to blue, and the strakes have `plank`. The server sets these plain block states; by hand, sneaking with an empty hand, players can change the runes, the ember line, the windows' color, the conduits, the steel's color, a plank's joint and the part of a crest. Brighter states give more light. No ship system drives them yet; until one does, use `/setblock` or `/fill`.

**Where things live.** [building_blocks.py](../../scripts/building_blocks.py) lists every block and writes its blockstates, models, tags, drops, recipes and names; `assets-src/building_blocks.json` records what the generator owns, so it removes its own leftovers and nothing else. [faction_blocks.py](../../scripts/faction_blocks.py) draws the tiles. [surface_blocks.py](../../scripts/ship_parts/surface_blocks.py) names the block behind each ship and town surface. The registry is `BuildingBlocks.java`, and GameTests fail when it and the list disagree in either direction. Two patches with new blocks meet in shared lists: [merge_lists.py](../../scripts/merge_lists.py) joins the JSON ones entry by entry and says how to give it to Git; lists written by hand have one entry a line, sorted. After such a merge, run `just assets-gen` and `python3 scripts/ship_parts/game_blocks.py`.

**Judge color at ship scale.** A tile that looks right alone can pale on a long run: the first bronze turned to sandstone and the first gold to khaki. Painted stand-ins hide such surprises, so try a color on a long band, an engine ring or a high wall beside real vanilla and Create blocks: `just preview-real <scene.blend> <picture.png>` draws a finished scene with the real textures. It takes each material's block from its `block` property, such as `neutron:crystal_panel[lit=false]`, or else from [surface_blocks.py](../../scripts/ship_parts/surface_blocks.py). It runs in a process of its own that writes only the picture, because this repository must not carry other games' textures.

Rules for every new block:

- **Chains, lamps, rails and hooks come in a variant for each people from the start.** They hang and run everywhere, so one plain kind for all would make every ship look the same.
- It fits the rest of Stormkeel, not the vanilla look (D-112): full block scale, a [texture size](#texture-sizes) that fits its use, square edges, matte, clean tiling, no noise or painted shadows.
- It is drawn from scratch by the asset generator. No texture is copied from Minecraft, Create or another mod.
- It comes in the shapes builders expect for its use: stairs, slab and wall for stone; pane for glass; pillar for trim.
- Its name is short, readable and free of franchise names.
- A block whose look shows state gets that state from the server.
- Ship and town models name the real block behind every surface. Only moving machinery and fittings inside a block's own space may use finer geometry.

### One surface language for each ship

The rule for the big ships (D-065). It is being brought in ship by ship.

- **What moves is forged.** Guns, wheels and other moving parts look like one piece, because their blocks join.
- **What stands is planked.** Hulls and walls are made of long plates or planks, laid by the block's place, with a [rim](#building-blocks) at most. Never join them as panes are joined. What counts is the time in which the client works out the faces of a chunk section anew, which it does wherever a block breaks. On a hollow hull of nothing else that takes 0.6 ms for plain riveted iron, 0.9 ms for rimmed plates and 1.9 ms for blocks joined by Create's textures. On a real ship with rimmed plates for a third of her blocks it rose from 0.36 to 0.40 ms in the middle, and the pictures came as fast as before. Small bands and panes that join today stay as they are.
- **Two materials never meet tile against tile.** Between them runs a band, a frame or a step of at least one block.
- **Each people has its own metal:** brass and dark steel for humans, bronze and dark iron for dwarves. The fae have pearl, dark blue and thin gold.


### Fae plants

Eighteen Ilora plants, all listed in [fae_flora.py](../../scripts/fae_flora.py). Eight come in four quiet colours: Lirabel (low), Rosalor (tall), Nirelot (water lily), Alorvine (climber), Sorelume (hanging lantern), Veralis (bells), Liraspire (spire) and Alenorb (round bush). The others are Sorefan (fern), Miremoss (carpet), Calireed (reed), Nireve (opens at night), Elorgarland (garland), Talenhedge (hedge), Alorcrown (showpiece), Alenbark (tree), Fiorlume (light crystal) and Alorrose, the only crimson one.

- **One row, one block.** A row names the shape, petal colour, light, ground, growth and recipe. `just assets-gen` writes the rest, and the mod registers every row of `data/neutron/fae_flora.json`. Only a new shape needs drawing, and only a shape that behaves in a new way needs Java.
- **Look.** Petals and leaves are thin tilted sheets with a drawn outline, at most 24 parts to a flower. Greens are fresh and lush and run from a cool shade to a yellow-green tip: middle green for flowers and trees, bright for ferns, warm for moss, deep for vines and lily leaves. Petals are strong at the rim and bright at the heart; white stays clean white. Only hearts, lanterns and the two riper crystals shine at night.
- **Where they stand.** Soil plants take earth, moss, pearl and white ceramic (`neutron:fae_soil`). The lily takes water and whatever is in `neutron:fae_lily_waters`; the climber needs a solid wall, the lantern a ceiling or another lantern.
- **By hand.** Sneaking with an empty hand changes the lily (open, bud, pad) and the size of a crown. Bone meal gives another of the same flower, small ones included, because none grows wild. Petals give dye.
- **Trees are built.** Stacked boughs grow thinner upwards, bend once and spread roots. A crown sits on the trunk or hangs beside it in either half of its space, and the trunk reaches out an arm to it.
- **The night flower** opens in four steps. Each one notices dusk and dawn with its own random tick and folds at its own pace, so a bed never moves together; in between it does nothing.
- **Reed, garland, hedge.** Reed stands on land, or a little taller in water one block deep. A garland hangs on whatever stands behind it and reaches back to a thin railing. Only the lowest hedge of a stack has a gold foot.
- **The light crystal** grows in three steps, by day under the open sky, and needs two free blocks to ripen. A harvest gives one crystal and leaves the bud.
- **Decor** is listed the same way in [fae_decor.py](../../scripts/fae_decor.py). Pot, vase, hanging basket and window box are empty and take any small flower, ours or the game's; the urn and the planter also take Liraspire and Alenorb (`neutron:fits_small_holders`, `neutron:fits_large_holders`). An empty hand takes the last flower out. As soon as a flower stands in it, leaves spill over the edge in two or three places and leave the rim in sight. A holder shows the flower's own model, so a new flower needs no new drawing, and shines as bright as the flower in it. The wreath hangs like the garland; the pearl railing joins like a wall.
- **The fae cherry** is listed in [fae_cherry.py](../../scripts/fae_cherry.py): Cerisel in rose with warm wood, Lunarel with white blossoms on dark leaves. A sapling grows into one of four shapes, which are small drawings in the table, and every tree can also be built from trunk and crown. A crown is a shelf that joins its neighbours: blossoms stand on open sides only, a shadow lies below each layer, and a few tails hang from open edges. Its pictures have 32 pixels a block. Bush, petals in three densities and hanging branch go with it. At night Lunarel's blossoms glow softly and its buds shine; its leaves stay dark.
### Furniture

- **Reading furniture** is listed in [fae_reading.py](../../scripts/fae_reading.py), in ivory, gold and dark blue with 32 pixels a block: bookshelf, bench, table, lectern, crystal lamp and ring door. Bench and table go on in their neighbours. Most books of a shelf are part of it. Two places are open for a book, a crystal or another item of the tag `neutron:shelf_things`; what shows there in a new ship is decoration and gives nothing. Only a shelf that holds something real has a block entity; its state tells real things (`kept_…`) from decoration. Two beside each other share a frame of two pillars and a round arch, and a longer wall becomes a row of arches, filled up to a ceiling right above. A crystal lamp hung on a shelf goes to the pillar at its end. The lectern is Minecraft's too, and the bench is a seat of Create. Two halves of the ring door make a ring three blocks high round still light; it leads nowhere yet. A slim door is Minecraft's own with an ivory leaf in gold. A stair of low open steps has the same gold and ivory railing at its outer sides. The chandelier is one small gold ring with crystal drops; two beside each other hang as one large one, its middle between them. `court_ivory` is the veined stone of floors, walls and ceilings; it also comes as a layer as thin as a carpet, where the blocks of a floor or ceiling must stay. `pale_ivory` is a lighter one for ceilings, whose underside is not shaded.
- **Dwarven furniture** is listed in [dwarven_furniture.py](../../scripts/dwarven_furniture.py), in dark oak, dark iron and bronze with 32 pixels a block. Bunk beds in four colours of wool are beds of the game, only lower, so that two fit over each other. The table joins on all four sides, the bench is a seat of Create, and the sea chest keeps things as a barrel does. The iron stove gives light, goes out by a shovel and burns again by fire; it cooks nothing. Keepsake (twelve things), coat hooks and wall shelf are decoration, and an empty hand takes their next look. The bookshelf is half a block deep and holds nothing. The dark iron lantern is the brass one in another metal; it stands, hangs, or hangs from an arm on a wall. For the hall there are a wheel lamp and a banner, both three blocks wide, put down by their middle and gone as a whole. A banner's sign is one drawing of 96 pixels, cut into a picture for each block; a new sign is one entry in `SIGNS`, with a block of its own. Two sea charts beside each other make one, the carpet joins like the table, and the shell trophy reaches into the block above it. Ends and seat are shared with the reading furniture.

## Block silhouettes in cinematic shots

**Finished ships are buildable (D-032).** A ship shown as finished is made of real blocks on the grid, stairs, slabs and our own slope blocks included. Moving parts may stand at an angle, and so may fixed parts that [span two points](ship-modules.md#4-free-angles), such as armour plates (D-044).

The Minecraft block is the scale reference for the entire shot. Keep long straight armor courses, stepped keels, squared cargo, chunky turrets and terraced mountain silhouettes visible at trailer size. Allow diagonals where the machinery needs them. A pitched barrel carries its own local cross-section with it.

- **Large forms.** Start with full blocks, slabs and stairs. Use flat broad faces on receivers, housings, ammunition and engines. A large shaft can suggest a circle with a stair cut at each corner. The opening through a jacket stays square and centered. Keep the teeth, paddles and outer steps readable against the sky.
- **Structural slopes.** Use a continuous flat diagonal when a single plate spans two supports. Keep the plate thick, with sharp corners, a squared seat and a recessed face. Check the dark outer edge and the lit inset separately. Pixel staircasing alone is weak evidence for modeled treads. Keep genuine steps where repeated horizontal tops and vertical risers are visible.
- **Fine detail.** Reserve fractional geometry for ledges, clips, copper ribs, seals, guides and fasteners. Use hard pixel transitions for material patterns. Paint short, narrow highlights on brass and red-brown turns distinct on copper.
- **Effects.** Keep a shield dome and beam physically coherent in space. Give contact rings, compression fronts, missile bodies and exhaust fragments visible square cells. Use soft sun shafts, bounce, smoke and haze to separate depth. Watch for bloom that merges the stairs into smooth hoops.

Run the thumbnail, end-view and enlarged-crop checks before accepting a change to the art direction.

## Sub-block detailing

The [modular cannon design](vision.md#6-big-cannons-missiles-and-interception) gives players control over the machinery. A placed section supplies its own fine geometry. The same principle applies to selected ship parts such as engine nacelles, winches and armor edges. No player chiseling or inventory of individual rivets is required.

| Part | Player choice | Automatic detail |
|---|---|---|
| Barrel | Caliber, length, number of bores | Recessed muzzle, stepped liner, locking pins, joint bands |
| Accelerator | Coil count and coolant connections | Split collars, clamps, bus bars, connected pipe elbows |
| Turret | Bed, elevation assembly and ammo feed | Bearings, gear teeth, recoil slides, shell guides |
| Engine and hull | Nacelle, armor run and end pieces | Shaft bosses, access panels, corner trim and fasteners |

**Art direction.** Keep the stepped silhouette legible across a valley. At deck distance, use modeled recesses and projecting edges to catch light. Put scratches and flush seams in the pixel texture. Keep the bore center, connection sockets and moving pivots aligned at every distance. The Blender sets use one unit per block and include fittings as thin as 1/16 block. They are visual studies with their own proportions, independent of gameplay caliber and collision.



**Proposed game rendering.** Start with the existing generated cuboids and Blockbench workflow. [NeoForge 1.21.1 model elements](https://docs.neoforged.net/docs/1.21.1/resources/client/models/) use sixteenths of a block. Prototype 1/16-block geometry and test half-unit offsets for finer edges where useful. Texture resolution is independent of geometry precision. Use connected variants for exposed ends, joins and service ports. Instance repeated moving parts in the existing OpenGL/Flywheel path (D-015). Drop small fittings at distance while retaining the profile and lit rings.

The server owns functional sections, occupied space, assembly cost and firing clearance in ship-local coordinates (D-010, D-013, D-019). Decorative detail stays within the reserved envelope and adds no separate blocks, collision bodies, ticking entities or network state. The prototype plan covers the open choices.

## Real GPU Renders (Blender Cycles OptiX & Rust `wgpu`, D-015)

![Rust wgpu Live Sim Battle](../../docs/assets/concept/render-wgpu-live-battle.png)


### From a ship's Python model to the game

`scripts/ship_parts/part_model.py` writes a drawn part, such as a turret with its barrels, as three files. The mod draws them on a machine foot. The first machine of ours is a pair of round cogs (`scripts/ship_parts/solaric_cogs.py`, `cog_pair` and its mirror image); `just assets-gen` writes it. A flat front may show one drawing of its own (`Sheet`) instead of a block's tiles.

- **`.obj` and `.mtl`:** each mesh once, in the textures the game already has. A material is a block's name; a grid of placed blocks looks like those blocks. No face crosses the edge of a tile, because a texture cannot repeat in the game's atlas. What other pieces hide is left out, but not what one sees through glass: a block is clear when its picture is.
- **`.json`:** which part carries which mesh, its hinge, its axis, how far it turns or slides, which part follows which, its coarse solid boxes, and places such as muzzles. The drawn skin may stand out of the boxes by half a block at most, and by an eighth where one can stand, so nobody walks or falls through a part. What nobody ever touches is marked `touch: none` and has no box. The round cogs are marked so too, for now: they are only seen, and one can walk through them. The form is described at the top of the script.
- **Limit:** `6,000` faces for one part. Beyond it the export stops and names the part, unless the model asks for more.

## Generated In-Game Resources & Blockbench Mockups

![Texture Atlas Preview](../../docs/assets/concept/texture-atlas-preview.png)

![3D Block Model Preview](../../docs/assets/concept/models-3d-preview.png)

| Asset ID | Minecraft Resource Paths | Blockbench Mockup |
|---|---|---|
| `neutron:shield_projector` | `blockstates/`, `models/block/`, `models/item/` | `assets-src/blockbench/shield_projector.bbmodel` |
| `neutron:kinetic_flux_generator` | `blockstates/`, `models/block/`, `models/item/` | `assets-src/blockbench/kinetic_flux_generator.bbmodel` |
| `neutron:viscous_turbine` | `blockstates/`, `models/block/`, `models/item/` | `assets-src/blockbench/viscous_turbine.bbmodel` |
| `neutron:emp_turret_base` | `blockstates/`, `models/block/`, `models/item/` | `assets-src/blockbench/emp_turret_base.bbmodel` |
| `neutron:accelerator_breech` | `blockstates/`, `models/block/`, `models/item/` | `assets-src/blockbench/accelerator_breech.bbmodel` |
| `neutron:accelerator_coil` | `blockstates/`, `models/block/`, `models/item/` | `assets-src/blockbench/accelerator_coil.bbmodel` |
| `neutron:neutron_crystal_block` | `blockstates/`, `models/block/`, `models/item/` | standard `block/cube_all` |
| `neutron:resonant_crystal`, `emp_launcher`, `neutron_blueprint` | `models/item/`, `textures/item/` | Generated item sprites |

## Commands & Invariants

- **Regenerate assets & previews:** `just assets-gen` (requires Pillow).
- **Validate all references & PNG dimensions:** `just assets-check` (pure Python stdlib; runs in `just check` and CI).
- **Render live `neutron-sim` battle via Rust `wgpu`:** `just render-sim` (runs on host Vulkan/DX12/Metal GPU).
- **Quantize concept art to Create palette:** `python3 scripts/generate_assets.py --quantize <in.png> <out.png> --size 16`.
- Every blockstate must resolve to an existing model, every model texture reference in `neutron:` must resolve to a valid PNG of an allowed [size](#texture-sizes), and every `.bbmodel` must parse with non-empty cube geometry.
