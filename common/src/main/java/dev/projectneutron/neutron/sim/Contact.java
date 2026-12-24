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
 * @param at    where it is: a place counts only together with its space
 * @param hull  the ship it belongs to, or null on the ground
 * @param share of the way, as it went to Rust
 */
record Contact(At at, @Nullable Hull hull, BlockState state, float share) {
    /** A block by the number that Rust knows its ship or dimension by, and its place in that one's level. */
    record At(int space, BlockPos block) {}

    /** Those at the same share in the order in which Rust takes them. */
    private static final Comparator<Contact> IN_ORDER = Comparator.<Contact>comparingInt(c -> c.at.space).thenComparingInt(c -> c.at.block.getX())
        .thenComparingInt(c -> c.at.block.getY()).thenComparingInt(c -> c.at.block.getZ());

    /** The block that stopped a round after this share or threw it off; null if it ended there for another reason. */
    static @Nullable Contact at(List<Contact> all, float share, Predicate<At> isGone) {
        return all.stream().filter(c -> c.share == share && !isGone.test(c.at)).min(IN_ORDER).orElse(null);
    }

    static @Nullable Contact with(List<Contact> all, At at) {
        return all.stream().filter(c -> c.at.equals(at)).findFirst().orElse(null);
    }
}
