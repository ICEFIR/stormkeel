package dev.projectneutron.neutron.flora;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** A flower two blocks high; its bloom, and its light, are in the upper one. */
class TallFaeFlowerBlock extends DoublePlantBlock implements GrowsMore {
    private static final VoxelShape STEM = box(2, 0, 2, 14, 16, 14), BLOOM = box(0, 0, 0, 16, 15, 16);
    private final FaeFlora.Row row;

    TallFaeFlowerBlock(FaeFlora.Row row, Properties properties) {
        super(properties);
        this.row = row;
    }

    static boolean blooms(BlockState state) {
        return state.getValue(HALF) == DoubleBlockHalf.UPPER;
    }

    @Override
    public MapCodec<? extends TallFaeFlowerBlock> codec() {
        return simpleCodec(p -> new TallFaeFlowerBlock(row, p));
    }

    @Override
    protected boolean mayPlaceOn(BlockState ground, BlockGetter level, BlockPos pos) {
        return super.mayPlaceOn(ground, level, pos) || ground.is(row.ground());
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return blooms(state) ? BLOOM : STEM;
    }
}
