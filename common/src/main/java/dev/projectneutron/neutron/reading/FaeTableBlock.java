package dev.projectneutron.neutron.reading;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** A narrow table of any length, with legs at its ends only. */
public final class FaeTableBlock extends RowBlock {
    /** An open book lies on it, for show; only who builds a ship or a structure sets it. */
    public static final BooleanProperty BOOK = BooleanProperty.create("book");
    private static final VoxelShape TOP = box(0, 12.5, 0, 16, 14.5, 16);

    FaeTableBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(BOOK, false));
    }

    @Override
    protected MapCodec<FaeTableBlock> codec() {
        return simpleCodec(FaeTableBlock::new);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(BOOK);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return TOP;
    }
}
