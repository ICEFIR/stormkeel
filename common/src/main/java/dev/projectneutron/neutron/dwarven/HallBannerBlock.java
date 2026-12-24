package dev.projectneutron.neutron.dwarven;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** A cloth with a sign, three blocks wide and high, flat on the wall behind it. `ACROSS` runs from its left to its right as one sees it, `ALONG` from top to bottom. The sign is one picture, so each ship's banner is a block of this kind. */
public final class HallBannerBlock extends NinePartBlock {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    private static final VoxelShape NORTH = box(0, 0, 13, 16, 16, 16);

    HallBannerBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected MapCodec<HallBannerBlock> codec() {
        return simpleCodec(HallBannerBlock::new);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(FACING);
    }

    @Override
    Direction across(BlockState state) {
        return state.getValue(FACING).getCounterClockWise();
    }

    @Override
    Direction along(BlockState state) {
        return Direction.DOWN;
    }

    @Override
    BlockState middle(BlockPlaceContext context) {
        Direction side = context.getClickedFace();
        return defaultBlockState().setValue(FACING, side.getAxis().isHorizontal() ? side : context.getHorizontalDirection().getOpposite());
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    /** Its parts change sides, so that the sign stays readable. */
    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return mirror == Mirror.NONE ? state : state.setValue(FACING, mirror.mirror(state.getValue(FACING))).setValue(ACROSS, 2 - state.getValue(ACROSS));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return WallRowBlock.turned(NORTH, state.getValue(FACING));
    }
}
