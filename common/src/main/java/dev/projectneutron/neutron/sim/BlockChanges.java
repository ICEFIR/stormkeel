package dev.projectneutron.neutron.sim;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.Nullable;

import java.util.function.BiConsumer;

/**
 * Who wants to know when a block in a loaded chunk becomes another one. Chunks tell this and not the guns: a game that has the
 * code of the guns but does not start them must not wake them up.
 */
public final class BlockChanges {
    private static @Nullable BiConsumer<ServerLevel, BlockPos> listener;

    private BlockChanges() {}

    /** Once, when the game starts. */
    public static void listen(BiConsumer<ServerLevel, BlockPos> who) {
        if (listener != null) {
            throw new IllegalStateException("somebody listens already");
        }
        listener = who;
    }

    /** The place is only lent. */
    public static void tell(ServerLevel level, BlockPos pos) {
        if (listener != null) {
            listener.accept(level, pos);
        }
    }
}
