package dev.projectneutron.neutron.dwarven;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.reading.RowSeat;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** A bare bench of thick boards. */
public final class DwarvenBenchBlock extends RowSeat {
    private static final VoxelShape SHAPE = box(0, 0, 3, 16, 7, 13), TURNED = box(3, 0, 0, 13, 7, 16);

    DwarvenBenchBlock(Properties properties) {
        super(properties, DyeColor.BROWN);
    }

    @Override
    protected MapCodec<DwarvenBenchBlock> codec() {
        return simpleCodec(DwarvenBenchBlock::new);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.getValue(HorizontalDirectionalBlock.FACING).getAxis() == Direction.Axis.Z ? SHAPE : TURNED;
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return getShape(state, level, pos, context);
    }
}
