package dev.projectneutron.ships;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;

/** The automatic control of a ship. For now its three generations are a switch on one block: a click takes the next. */
final class ControlBlock extends Block {
    static final IntegerProperty GENERATION = IntegerProperty.create("generation", 1, 3);

    ControlBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(GENERATION, 1));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(GENERATION);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!level.isClientSide) {
            BlockState next = state.cycle(GENERATION);
            level.setBlockAndUpdate(pos, next);
            player.displayClientMessage(Component.translatable("message.neutron_ships.generation", next.getValue(GENERATION)), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
