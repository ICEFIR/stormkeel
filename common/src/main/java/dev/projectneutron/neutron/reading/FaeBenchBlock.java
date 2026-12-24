package dev.projectneutron.neutron.reading;

import com.mojang.serialization.MapCodec;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;

/** A cushioned bench, on which a book may lie. */
public final class FaeBenchBlock extends RowSeat {
    FaeBenchBlock(Properties properties) {
        super(properties, DyeColor.BLUE);
        registerDefaultState(defaultBlockState().setValue(FaeTableBlock.BOOK, false));
    }

    @Override
    protected MapCodec<FaeBenchBlock> codec() {
        return simpleCodec(FaeBenchBlock::new);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(FaeTableBlock.BOOK);
    }
}
