package dev.projectneutron.neutron.flora;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** A flower one block high, on earth, moss or our pearl stone. */
class LowFlowerBlock extends BushBlock implements GrowsMore {
    private static final VoxelShape SHAPE = box(1, 0, 1, 15, 9, 15);
    private final FaeFlora.Row row;

    LowFlowerBlock(FaeFlora.Row row, Properties properties) {
        super(properties);
        this.row = row;
    }

    @Override
    protected MapCodec<? extends LowFlowerBlock> codec() {
        return simpleCodec(p -> new LowFlowerBlock(row, p));
    }

    @Override
    protected boolean mayPlaceOn(BlockState ground, BlockGetter level, BlockPos pos) {
        return super.mayPlaceOn(ground, level, pos) || ground.is(row.ground());
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }
}
