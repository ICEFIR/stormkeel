package dev.projectneutron.neutron.block;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;

/** {@link DeepLava} in the world. Its state also says how far along a covered gutter it lies. */
public class DeepLavaBlock extends LiquidBlock {
    private static final AABB CELL = new AABB(0, 0, 0, 1, 1, 1);

    DeepLavaBlock(Properties properties) {
        super(NeutronBlocks.DEEP_LAVA_FLUID.get(), properties);
        registerDefaultState(defaultBlockState().setValue(DeepLava.RUN, 0));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(DeepLava.RUN);
    }

    static int light(BlockState state) {
        return state.getValue(DeepLava.RUN) > 0 || state.getValue(LEVEL) >= 8 ? DeepLava.STREAM_LIGHT : DeepLava.POOL_LIGHT;
    }

    @Override
    protected FluidState getFluidState(BlockState state) {
        FluidState fluid = super.getFluidState(state);
        return fluid.isSource() ? fluid : fluid.setValue(DeepLava.RUN, state.getValue(DeepLava.RUN));
    }

    @Override
    protected void entityInside(BlockState state, Level level, BlockPos pos, Entity entity) {
        DeepLava.burn(level, pos, entity, CELL);
    }
}
