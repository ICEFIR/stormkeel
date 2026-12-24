package dev.projectneutron.neutron.block;

import com.mojang.serialization.MapCodec;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** An upright pane of heat glass before a fall of lava one block wide, in the block in front of it. `FACING` is the side it stands on, where the lava is. */
public class HeatGlassRiserBlock extends HorizontalDirectionalBlock {
    static final Map<Direction, VoxelShape> SHAPES = Map.of(Direction.NORTH, box(0, 0, 0, 16, 16, 2), Direction.EAST, box(14, 0, 0, 16, 16, 16), Direction.SOUTH, box(0, 0, 14, 16, 16, 16), Direction.WEST, box(0, 0, 0, 2, 16, 16));

    HeatGlassRiserBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() {
        return simpleCodec(HeatGlassRiserBlock::new);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES.get(state.getValue(FACING));
    }

    @Override
    protected boolean canBeReplaced(BlockState state, BlockPlaceContext context) {
        return context.getItemInHand().is(BuildingBlocks.HEAT_GLASS_LID.asItem());
    }

    /** Against the block that was clicked, or on the far side; on a lid that lies there already it becomes a part of that. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState there = context.getLevel().getBlockState(context.getClickedPos());
        Direction side = context.getClickedFace().getAxis().isHorizontal() && !context.replacingClickedOnBlock() ? context.getClickedFace().getOpposite() : context.getHorizontalDirection();
        return there.getBlock() instanceof HeatGlassLidBlock ? there.setValue(HeatGlassLidBlock.RISER, HeatGlassLidBlock.Riser.at(side)) : defaultBlockState().setValue(FACING, side);
    }
}
