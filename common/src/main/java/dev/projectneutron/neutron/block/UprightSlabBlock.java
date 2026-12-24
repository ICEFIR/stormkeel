package dev.projectneutron.neutron.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** A slab on its edge. Two of them in one space make a full block, as with vanilla slabs. */
public class UprightSlabBlock extends Block implements SimpleWaterloggedBlock {
    public static final EnumProperty<Side> SIDE = EnumProperty.create("side", Side.class);
    public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;

    /** The side of its space that the slab stands against. */
    public enum Side implements StringRepresentable {
        NORTH(Direction.NORTH, box(0, 0, 0, 16, 16, 8)), EAST(Direction.EAST, box(8, 0, 0, 16, 16, 16)),
        SOUTH(Direction.SOUTH, box(0, 0, 8, 16, 16, 16)), WEST(Direction.WEST, box(0, 0, 0, 8, 16, 16)), DOUBLE(null, Shapes.block());

        private final Direction direction;
        private final VoxelShape shape;

        Side(Direction direction, VoxelShape shape) {
            this.direction = direction;
            this.shape = shape;
        }

        static Side of(Direction direction) {
            return switch (direction) {
                case EAST -> EAST;
                case SOUTH -> SOUTH;
                case WEST -> WEST;
                default -> NORTH;
            };
        }

        @Override
        public String getSerializedName() {
            return direction == null ? "double" : direction.getSerializedName();
        }
    }

    UprightSlabBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(SIDE, Side.NORTH).setValue(WATERLOGGED, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(SIDE, WATERLOGGED);
    }

    /** Against the wall that was clicked; on a floor or ceiling, along the nearest edge. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockPos pos = context.getClickedPos();
        BlockState first = context.getLevel().getBlockState(pos);
        if (first.is(this)) {   // the second half takes on the look of the first
            return first.setValue(SIDE, Side.DOUBLE).setValue(WATERLOGGED, false);
        }
        Direction face = context.getClickedFace();
        Vec3 at = context.getClickLocation().subtract(Vec3.atCenterOf(pos));
        Direction side = face.getAxis().isHorizontal() ? face.getOpposite() : Direction.getNearest(at.x, 0, at.z);
        return defaultBlockState().setValue(SIDE, Side.of(side)).setValue(WATERLOGGED, context.getLevel().getFluidState(pos).is(Fluids.WATER));
    }

    @Override
    protected boolean canBeReplaced(BlockState state, BlockPlaceContext context) {
        Direction side = state.getValue(SIDE).direction;
        return side != null && context.getItemInHand().is(asItem()) && (!context.replacingClickedOnBlock() || context.getClickedFace() == side.getOpposite());
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.getValue(SIDE).shape;
    }

    @Override
    protected boolean useShapeForLightOcclusion(BlockState state) {
        return state.getValue(SIDE) != Side.DOUBLE;
    }

    @Override
    protected boolean isPathfindable(BlockState state, PathComputationType type) {
        return type == PathComputationType.WATER && state.getFluidState().is(Fluids.WATER);
    }

    @Override
    protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED) ? Fluids.WATER.getSource(false) : super.getFluidState(state);
    }

    @Override
    public boolean canPlaceLiquid(Player player, BlockGetter level, BlockPos pos, BlockState state, Fluid fluid) {
        return state.getValue(SIDE) != Side.DOUBLE && SimpleWaterloggedBlock.super.canPlaceLiquid(player, level, pos, state, fluid);
    }

    @Override
    public boolean placeLiquid(LevelAccessor level, BlockPos pos, BlockState state, FluidState fluid) {
        return state.getValue(SIDE) != Side.DOUBLE && SimpleWaterloggedBlock.super.placeLiquid(level, pos, state, fluid);
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (state.getValue(WATERLOGGED)) {
            level.scheduleTick(pos, Fluids.WATER, Fluids.WATER.getTickDelay(level));
        }
        return super.updateShape(state, direction, neighbor, level, pos, neighborPos);
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        Direction side = state.getValue(SIDE).direction;
        return side == null ? state : state.setValue(SIDE, Side.of(rotation.rotate(side)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        Direction side = state.getValue(SIDE).direction;
        return side == null ? state : state.setValue(SIDE, Side.of(mirror.mirror(side)));
    }
}
