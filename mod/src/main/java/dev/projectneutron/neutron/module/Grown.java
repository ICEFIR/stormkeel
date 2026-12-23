package dev.projectneutron.neutron.module;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.projectneutron.neutron.NeutronMod;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What has grown on a foot: block looks with their places, counted from the foot as the module lies at rest and unturned.
 * Saved as each look once and one number for every block: 6 bits for each of x, y and z, then which look.
 */
public final class Grown {
    private static final int BITS = 6, HALF = 1 << BITS - 1, MASK = (1 << BITS) - 1;

    private final Map<BlockPos, BlockState> blocks = new LinkedHashMap<>();

    public Map<BlockPos, BlockState> blocks() {
        return blocks;
    }

    void save(CompoundTag tag) {
        List<BlockState> looks = blocks.values().stream().distinct().toList();
        ListTag names = new ListTag();
        looks.forEach(look -> names.add(StringTag.valueOf(BlockStateParser.serialize(look))));
        tag.put("looks", names);
        tag.putIntArray("places", blocks.entrySet().stream().mapToInt(e -> packed(e.getKey()) | looks.indexOf(e.getValue()) << 3 * BITS).toArray());
    }

    void load(CompoundTag tag) {
        blocks.clear();
        ListTag names = tag.getList("looks", Tag.TAG_STRING);
        BlockState[] looks = new BlockState[names.size()];
        for (int i = 0; i < looks.length; i++) {
            try {
                looks[i] = BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK.asLookup(), names.getString(i), false).blockState();
            } catch (CommandSyntaxException e) {
                NeutronMod.LOGGER.warn("A module has lost its parts of {}: {}", names.getString(i), e.getMessage());
            }
        }
        for (int place : tag.getIntArray("places")) {
            int which = place >>> 3 * BITS;
            BlockState look = which < looks.length ? looks[which] : null;
            if (look != null) {
                blocks.put(new BlockPos((place & MASK) - HALF, (place >> BITS & MASK) - HALF, (place >> 2 * BITS & MASK) - HALF), look);
            }
        }
    }

    private static int packed(BlockPos at) {
        return at.getX() + HALF | at.getY() + HALF << BITS | at.getZ() + HALF << 2 * BITS;
    }
}
