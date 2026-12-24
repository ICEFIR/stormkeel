package dev.projectneutron.neutron.dwarven;

import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

/** Decoration with several looks: an empty hand takes the next one. */
final class Looks {
    private Looks() {}

    static InteractionResult next(BlockState state, Property<?> look, Level level, BlockPos pos, Player player) {
        if (!player.getMainHandItem().isEmpty() || !player.mayBuild()) {
            return InteractionResult.PASS;
        }
        level.setBlock(pos, state.cycle(look), Block.UPDATE_ALL);
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
