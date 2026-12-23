package dev.projectneutron.ships;

import dev.projectneutron.neutron.ship.EngineWorld;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The hull as the physics engine wants it: full solid cubes in ship-local cells, each with a material. Torches, shafts,
 * stairs and all else that is no full cube stay out, as the contract with the engine says.
 */
record HullBlocks(List<EngineWorld.Material> materials, EngineWorld.Blocks blocks) {
    static HullBlocks of(ServerShip ship) {
        Map<Block, Integer> numbers = new LinkedHashMap<>();
        List<EngineWorld.Material> materials = new ArrayList<>();
        EngineWorld.Blocks blocks = new EngineWorld.Blocks();
        BlockPos far = ship.at(ship.size.getX() - 1, ship.size.getY() - 1, ship.size.getZ() - 1);
        for (BlockPos pos : BlockPos.betweenClosed(ship.origin, far)) {
            BlockState state = ship.host.getBlockState(pos);
            if (!state.isCollisionShapeFullBlock(ship.host, pos)) {
                continue;
            }
            int number = numbers.computeIfAbsent(state.getBlock(), block -> {
                materials.add(materialOf(state));
                return materials.size();
            });
            BlockPos cell = pos.subtract(ship.origin);
            blocks.add(cell.getX(), cell.getY(), cell.getZ(), number);
        }
        return new HullBlocks(materials, blocks);
    }

    /** Rough weights by the sound a block makes: the first flight needs a ship with a sensible centre, not a table. */
    private static EngineWorld.Material materialOf(BlockState state) {
        SoundType sound = state.getSoundType();
        int kilograms = 2000;
        if (sound == SoundType.WOOD || sound == SoundType.CHERRY_WOOD || sound == SoundType.BAMBOO_WOOD || sound == SoundType.NETHER_WOOD) {
            kilograms = 600;
        } else if (sound == SoundType.METAL || sound == SoundType.COPPER || sound == SoundType.NETHERITE_BLOCK) {
            kilograms = 4000; // Hull plates are not cast solid.
        } else if (sound == SoundType.WOOL) {
            kilograms = 100;
        }
        return new EngineWorld.Material(keyOf(state.getBlock()), kilograms, 2.0E7);
    }

    /** FNV-1a over the block's registry name. */
    private static long keyOf(Block block) {
        long hash = 0xcbf29ce484222325L;
        for (byte each : BuiltInRegistries.BLOCK.getKey(block).toString().getBytes(StandardCharsets.UTF_8)) {
            hash = (hash ^ each & 0xff) * 0x100000001b3L;
        }
        return hash;
    }
}
