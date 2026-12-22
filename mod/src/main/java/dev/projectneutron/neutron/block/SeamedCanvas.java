package dev.projectneutron.neutron.block;

import net.minecraft.core.Direction;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.SlabType;

/** Slabs of sailcloth with a seam along the middle. The full block is a plain pillar; the seam is where its builder put it. */
public final class SeamedCanvas {
    private SeamedCanvas() {}

    /** Flat cloth; the seam runs along `AXIS`, the way the player looked. */
    public static class Slab extends SlabBlock {
        public static final EnumProperty<Direction.Axis> AXIS = BlockStateProperties.HORIZONTAL_AXIS;

        Slab(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(AXIS, Direction.Axis.X));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(AXIS);
        }

        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            BlockState state = super.getStateForPlacement(context);
            return state.getValue(TYPE) == SlabType.DOUBLE ? state : state.setValue(AXIS, context.getHorizontalDirection().getAxis());
        }

        @Override
        protected BlockState rotate(BlockState state, Rotation rotation) {
            boolean quarter = rotation == Rotation.CLOCKWISE_90 || rotation == Rotation.COUNTERCLOCKWISE_90;
            return quarter ? state.setValue(AXIS, state.getValue(AXIS) == Direction.Axis.X ? Direction.Axis.Z : Direction.Axis.X) : state;
        }
    }

    /** Hanging cloth; the seam is level, or upright if placed on a floor or ceiling. No turn or mirror changes that. */
    public static class UprightSlab extends UprightSlabBlock {
        public static final EnumProperty<Seam> SEAM = EnumProperty.create("seam", Seam.class);

        public enum Seam implements StringRepresentable {
            LEVEL("level"), UPRIGHT("upright");

            private final String id;

            Seam(String id) {
                this.id = id;
            }

            @Override
            public String getSerializedName() {
                return id;
            }
        }

        UprightSlab(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(SEAM, Seam.LEVEL));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(SEAM);
        }

        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            BlockState state = super.getStateForPlacement(context);
            return state.getValue(SIDE) == Side.DOUBLE ? state : state.setValue(SEAM, context.getClickedFace().getAxis().isVertical() ? Seam.UPRIGHT : Seam.LEVEL);
        }
    }
}
