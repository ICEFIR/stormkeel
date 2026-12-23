package dev.projectneutron.neutron.block;

import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

/** How a player changes the look of a placed block: sneaking, with an empty hand, one step at a time. */
public final class ByHand {
    private ByHand() {}

    public static InteractionResult cycle(BlockState state, Property<?> look, Level level, BlockPos pos, Player player, SoundEvent sound, float volume, float pitch) {
        return change(state.cycle(look), level, pos, player, sound, volume, pitch);
    }

    public static InteractionResult change(BlockState next, Level level, BlockPos pos, Player player, SoundEvent sound, float volume, float pitch) {
        if (!player.isSecondaryUseActive() || !player.getMainHandItem().isEmpty() || !player.mayBuild()) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide) {
            level.setBlock(pos, next, Block.UPDATE_ALL);
            level.playSound(null, pos, sound, SoundSource.BLOCKS, volume, pitch);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
