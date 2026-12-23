package dev.projectneutron.neutron.flora;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;

/** A clipped hedge, one whole block; only the lowest of a stack has the gold line along its foot. */
public class HedgeBlock extends Block {
    private static final MapCodec<HedgeBlock> CODEC = simpleCodec(HedgeBlock::new);
    public static final BooleanProperty FOOT = BooleanProperty.create("foot");

    HedgeBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FOOT, true));
    }

    @Override
    protected MapCodec<HedgeBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FOOT);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockPos pos = context.getClickedPos();
        return defaultBlockState().setValue(FOOT, !SubLevelAdapter.getNeighborState(context.getLevel(), pos, pos.below()).is(this));
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        return direction == Direction.DOWN ? state.setValue(FOOT, !neighbor.is(this)) : state;
    }
}
