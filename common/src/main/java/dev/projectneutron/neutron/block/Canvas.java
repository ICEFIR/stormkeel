package dev.projectneutron.neutron.block;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Sailcloth: a whole block to look at and to stand on, but light falls through it as through glass. So a hull under wide fins or a room under
 * a canvas roof is not black. It takes nothing away: a block that dims by even one step ends the free fall of daylight, and below it every
 * further block down costs one more. The game has one such number for daylight and lamps together, so the light of lamps passes too.
 */
public final class Canvas {
    private Canvas() {}

    /** What the game takes from light on its way through; water in a slab dims as it does everywhere. */
    private static int dims(BlockState state) {
        return state.getFluidState().isEmpty() ? 0 : 1;
    }

    static class Full extends Block {
        Full(Properties properties) {
            super(properties);
        }

        @Override
        protected int getLightBlock(BlockState state, BlockGetter level, BlockPos pos) {
            return dims(state);
        }

        @Override
        protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
            return dims(state) == 0;
        }
    }

    /** With a seam that runs like the grain of a log. */
    static class Seamed extends RotatedPillarBlock {
        Seamed(Properties properties) {
            super(properties);
        }

        @Override
        protected int getLightBlock(BlockState state, BlockGetter level, BlockPos pos) {
            return dims(state);
        }

        @Override
        protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
            return dims(state) == 0;
        }
    }

    static class Slab extends SlabBlock {
        Slab(Properties properties) {
            super(properties);
        }

        @Override
        protected int getLightBlock(BlockState state, BlockGetter level, BlockPos pos) {
            return dims(state);
        }

        @Override
        protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
            return dims(state) == 0;
        }

        @Override
        protected boolean useShapeForLightOcclusion(BlockState state) {
            return false;   // no side of it stops light
        }
    }

    static class Stairs extends StairBlock {
        Stairs(Properties properties) {
            super(BuildingBlocks.RED_CANVAS.get().defaultBlockState(), properties);
        }

        @Override
        protected int getLightBlock(BlockState state, BlockGetter level, BlockPos pos) {
            return dims(state);
        }

        @Override
        protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
            return dims(state) == 0;
        }

        @Override
        protected boolean useShapeForLightOcclusion(BlockState state) {
            return false;
        }
    }

    static class UprightSlab extends UprightSlabBlock {
        UprightSlab(Properties properties) {
            super(properties);
        }

        @Override
        protected int getLightBlock(BlockState state, BlockGetter level, BlockPos pos) {
            return dims(state);
        }

        @Override
        protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
            return dims(state) == 0;
        }

        @Override
        protected boolean useShapeForLightOcclusion(BlockState state) {
            return false;
        }
    }
}
