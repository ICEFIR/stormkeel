package dev.projectneutron.neutron.reading;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Half of a golden ring round still light; two beside each other make the whole, three blocks high, and stand one block above its floor. One walks through it, and it leads nowhere yet. */
public final class FaeRingDoorBlock extends RowBlock {
    static final int LIGHT = 10;
    private static final VoxelShape ACROSS = box(0, 0, 6, 16, 16, 10), ALONG = box(6, 0, 0, 10, 16, 16);

    FaeRingDoorBlock(Properties properties) {
        super(properties.noCollission());
    }

    @Override
    protected MapCodec<FaeRingDoorBlock> codec() {
        return simpleCodec(FaeRingDoorBlock::new);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.getValue(FACING).getAxis() == Direction.Axis.Z ? ACROSS : ALONG;
    }
}
