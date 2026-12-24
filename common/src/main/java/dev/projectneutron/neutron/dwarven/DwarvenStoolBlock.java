package dev.projectneutron.neutron.dwarven;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.reading.PlainSeat;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** A stool for one. */
public final class DwarvenStoolBlock extends PlainSeat {
    private static final VoxelShape SHAPE = box(3, 0, 3, 13, 7, 13);

    DwarvenStoolBlock(Properties properties) {
        super(properties, DyeColor.BROWN);
    }

    @Override
    protected MapCodec<DwarvenStoolBlock> codec() {
        return simpleCodec(DwarvenStoolBlock::new);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }
}
