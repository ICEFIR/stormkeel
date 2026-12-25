---
kind: howto
area: platform
status: current
last_verified: 2026-12-23
---

# Playing with a shader pack

You need no shader pack: Stormkeel brings [a shader of its own](design/assets-and-models.md#our-own-shader-and-the-recommended-pack), on by default (D-090), and it can also be played with neither. If you want a pack, we recommend **Sildur's Vibrant Shaders 2.03, High** (D-089): it is the one we check everything with. The mod does not contain it, and our own shader steps aside while a pack is in use.

## What you need

| What | Version we use | Where |
|---|---|---|
| NeoForge | 21.1.262 or newer (Sodium asks for it) | [neoforged.net](https://neoforged.net/) |
| Sodium | 0.8.15 for 1.21.1, NeoForge | [Modrinth](https://modrinth.com/mod/sodium) |
| Iris | 1.8.14-beta.1 for 1.21.1, NeoForge | [Modrinth](https://modrinth.com/mod/iris) |
| Sildur's Vibrant Shaders | 2.03, High | [the author's page](https://sildurs-shaders.github.io/) |

Sable refuses older versions of Sodium 0.8: 0.8.13 does not start.

With Iris 1.8.14-beta.1 chests, machines, wings and small ship parts cast no shadow; it is cured in the source of Iris, and we wait for its release.

1. Put Sodium and Iris into the `mods` folder.
2. Put the pack into the `shaderpacks` folder as it is. Do not unpack it.
3. In the game open **Options → Video Settings → Shader Packs**, choose the pack and apply.

For fast ships we also plan to recommend two mods that load land faster, **C2ME** and **ScalableLux** (D-111). They are not in the table, and for now **please do not play with C2ME and ships together**: in our first tests a ship that was taken out of the game right after saving came back empty. We have changed how ships are saved since, and the tests in question pass now, but a full trial of the two together is still to come. Each small ship also takes more memory beside C2ME, as it keeps 841 pieces of land loaded instead of 81. ScalableLux is not tested yet. You will never need either to play.

## Change four values

In the same place open the settings of the pack:

| Where | Setting | Delivered | Change to |
|---|---|---|---|
| First page | Fog | on | **off** |
| Advanced Settings → Emissive Light | red | 1.5 | **1.2** |
| | green | 0.42 | **0.8** |
| | blue | 0.045 | **0.7** |

- **Fog off:** a ship is hundreds of blocks long, and fog hides her far end.
- **Emissive Light:** as delivered, every lamp shines orange, and blue crystal turns green at dusk and at night.

Or write them into a text file beside the pack. It has the name of the pack's file with `.txt` added, so `Sildurs_Vibrant_v2.03_High.zip.txt`:

```
Fog=false
emissive_R=1.2
emissive_G=0.8
emissive_B=0.7
```

## If it is too slow

Turn the pack off first and compare. Then lower the pack's shadow resolution and shadow distance, or take a smaller edition of the same pack. We have measured only one fast graphics card.
