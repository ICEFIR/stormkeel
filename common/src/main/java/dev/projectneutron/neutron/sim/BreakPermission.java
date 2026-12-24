package dev.projectneutron.neutron.sim;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.level.BlockEvent;
import org.jetbrains.annotations.Nullable;

/**
 * Whether a shot may break a block: only if whoever fired it could break it by hand. The one place that asks spawn
 * protection, the world's border and other mods, such as those that let players claim land.
 *
 * <p>It is asked while a shell looks for its way, before anything is decided. So a mod may be asked about a block that the
 * shell then does not break, because it is stopped there or before.
 */
final class BreakPermission {
    private BreakPermission() {}

    static boolean given(ServerLevel level, BlockPos pos, BlockState state, @Nullable Entity shooter) {
        return given(level, pos, state, shooter, level, pos);
    }

    /**
     * For a block aboard a ship. Her blocks may lie far away from where she flies: spawn protection and the border go by the place in
     * the world. Other mods are told of the block where it lies, as when somebody breaks it by hand.
     */
    static boolean given(ServerLevel level, BlockPos pos, BlockState state, @Nullable Entity shooter, ServerLevel world, BlockPos seen) {
        Player player = shooter instanceof Player someone ? someone : FakePlayerFactory.getMinecraft(level);
        return player.mayBuild() && world.mayInteract(player, seen)
            && !NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, pos, state, player)).isCanceled();
    }
}
