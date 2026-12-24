package dev.projectneutron.neutron.dwarven;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.reading.RowBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Log books in dark oak, half a block deep. For show: it holds nothing. */
public final class DarkBookshelfBlock extends RowBlock {
    private static final VoxelShape NORTH = box(0, 0, 8, 16, 16, 16);

    DarkBookshelfBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<DarkBookshelfBlock> codec() {
        return simpleCodec(DarkBookshelfBlock::new);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return WallRowBlock.turned(NORTH, state.getValue(FACING));
    }
}
