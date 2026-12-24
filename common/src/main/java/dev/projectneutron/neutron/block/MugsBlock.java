package dev.projectneutron.neutron.block;

import com.mojang.serialization.MapCodec;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;

/** One to three mugs on a table. Like candles, a click with another one adds it; sneak to put it elsewhere. */
public class MugsBlock extends StandingBlock {
    public static final int MOST = 3;
    public static final IntegerProperty MUGS = IntegerProperty.create("mugs", 1, MOST);
    private static final MapCodec<MugsBlock> CODEC = simpleCodec(MugsBlock::new);

    MugsBlock(Properties properties) {
        super(box(1, 0, 1, 15, 7, 15), properties);
        registerDefaultState(defaultBlockState().setValue(MUGS, 1));
    }

    @Override
    protected MapCodec<MugsBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(MUGS);
    }

    @Override
    protected boolean canBeReplaced(BlockState state, BlockPlaceContext context) {
        return !context.isSecondaryUseActive() && context.getItemInHand().is(asItem()) && state.getValue(MUGS) < MOST || super.canBeReplaced(state, context);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState there = context.getLevel().getBlockState(context.getClickedPos());
        return there.is(this) ? there.cycle(MUGS) : super.getStateForPlacement(context);
    }
}
