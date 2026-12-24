package dev.projectneutron.neutron.reading;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** A slim bookshelf, white and behind glass, with one line of light under its upper rail. It holds things just as the other does. */
public final class FaeWallCaseBlock extends FaeBookshelfBlock {
    /** Half a block deep, so that it lies flush in a wall of half blocks; `SLIM` in `scripts/fae_reading.py`. */
    private static final double SLIM = 8;
    /** Of the line of light, which only the uppermost has. */
    static final int LIGHT = 7;

    FaeWallCaseBlock(Properties properties) {
        super(properties.lightLevel(state -> state.getValue(TOP) ? LIGHT : 0));
    }

    @Override
    public MapCodec<FaeWallCaseBlock> codec() {
        return simpleCodec(FaeWallCaseBlock::new);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return standing(state, SLIM);
    }
}
