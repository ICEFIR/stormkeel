package dev.projectneutron.ships;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** A ring on a stand. Whoever clicks it marks the target for everybody aboard, see {@link ShipMark}. */
final class SightingRingBlock extends Block implements MarkLamp {
    private static final VoxelShape SHAPE = Block.box(2, 0, 2, 14, 13, 14);

    SightingRingBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(LIT, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(LIT);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (player instanceof ServerPlayer sailor) {
            ServerShip ship = level instanceof ShipHostLevel ? ServerShips.get().byHostPos(pos.getX(), pos.getZ()) : null;
            Component answer = ship == null ? Component.translatable("message.neutron_ships.ring_ashore") : ship.mark.take(sailor, pos);
            sailor.displayClientMessage(answer, true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
