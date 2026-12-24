package dev.projectneutron.neutron.sim;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

/**
 * A block on the way of a round, as Rust was told of it. Rust only says after which share of the way something happened, so
 * this is how we know what was hit, without looking into the world again.
 *
 * @param share of the way, as it went to Rust
 */
record Contact(BlockPos block, BlockState state, float share) {
    /** Those at the same share in the order in which Rust takes them. */
    private static final Comparator<Contact> IN_ORDER = Comparator.<Contact>comparingInt(c -> c.block.getX())
        .thenComparingInt(c -> c.block.getY()).thenComparingInt(c -> c.block.getZ());

    /** The block that stopped a round after this share or threw it off; null if it ended there for another reason. */
    static @Nullable Contact at(List<Contact> all, float share, Predicate<BlockPos> isGone) {
        return all.stream().filter(c -> c.share == share && !isGone.test(c.block)).min(IN_ORDER).orElse(null);
    }

    static @Nullable Contact with(List<Contact> all, BlockPos block) {
        return all.stream().filter(c -> c.block.equals(block)).findFirst().orElse(null);
    }
}
