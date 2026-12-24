package dev.projectneutron.neutron.reading;

import com.mojang.serialization.MapCodec;
import com.simibubi.create.content.contraptions.actors.seat.SeatBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;

/** A cushioned bench of any length. One sits on it as on a seat of Create, whose block it is. */
public final class FaeBenchBlock extends SeatBlock {
    FaeBenchBlock(Properties properties) {
        super(properties, DyeColor.BLUE);
        registerDefaultState(defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.NORTH).setValue(Ends.LEFT, true).setValue(Ends.RIGHT, true).setValue(FaeTableBlock.BOOK, false));
    }

    @Override
    protected MapCodec<FaeBenchBlock> codec() {
        return simpleCodec(FaeBenchBlock::new);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(HorizontalDirectionalBlock.FACING, Ends.LEFT, Ends.RIGHT, FaeTableBlock.BOOK);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState state = super.getStateForPlacement(context);
        return state == null ? null : Ends.placed(state.setValue(HorizontalDirectionalBlock.FACING, context.getHorizontalDirection().getOpposite()), context.getLevel(), context.getClickedPos());
    }

    @Override
    public BlockState updateShape(BlockState state, Direction direction, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        return Ends.updated(super.updateShape(state, direction, neighbor, level, pos, neighborPos), direction, neighbor);
    }

    /** A dye would make it one of Create's own seats, so nothing in the hand counts here. */
    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        return super.useItemOn(ItemStack.EMPTY, state, level, pos, player, hand, hit);
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(HorizontalDirectionalBlock.FACING, rotation.rotate(state.getValue(HorizontalDirectionalBlock.FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return Ends.mirrored(state, rotate(state, mirror.getRotation(state.getValue(HorizontalDirectionalBlock.FACING))), mirror);
    }
}
