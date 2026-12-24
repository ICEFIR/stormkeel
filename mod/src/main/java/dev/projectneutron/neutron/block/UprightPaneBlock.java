package dev.projectneutron.neutron.block;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.EnumMap;
import java.util.Map;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Direction.Plane;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * An upright pane from corner to corner of its space, for a window in a wall that runs at 45 degrees: it lies in the plane of the long side of a
 * `WedgeBlock` and has the same `FACING`. It goes on into the pane one along and one in, and into the one above or below; the client draws the edge
 * only where the window ends.
 */
public class UprightPaneBlock extends HorizontalDirectionalBlock implements SimpleWaterloggedBlock {
    public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;
    private static final MapCodec<UprightPaneBlock> CODEC = simpleCodec(UprightPaneBlock::new);
    private static final Map<Direction, VoxelShape> STEPS = new EnumMap<>(Direction.class);

    static {
        for (Direction facing : Plane.HORIZONTAL) {
            boolean falls = facing.getAxis() == Direction.Axis.Z;   // from north-west to south-east, else from north-east to south-west
            STEPS.put(facing, IntStream.range(0, 4).mapToObj(i -> falls ? box(4 * i, 0, 4 * i, 4 * i + 4, 16, 4 * i + 4) : box(12 - 4 * i, 0, 4 * i, 16 - 4 * i, 16, 4 * i + 4)).reduce(Shapes.empty(), Shapes::or));
        }
    }

    public UprightPaneBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(WATERLOGGED, false));
    }

    @Override
    protected MapCodec<UprightPaneBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, WATERLOGGED);
    }

    /** Where the window goes on beside this pane, for one who looks at its face `face` and turns to `right`. */
    public static BlockPos beside(BlockState state, BlockPos pos, Direction right) {
        Direction facing = state.getValue(FACING), one = facing.getClockWise();   // its line runs from the open end of the left wall to the open end of the right one
        return right == one || right == facing.getOpposite() ? pos.relative(one).relative(facing.getOpposite()) : pos.relative(one.getOpposite()).relative(facing);
    }

    /** Whether the other one is part of the same window: seen from behind, a pane stands on the same line. */
    public static boolean joins(BlockState state, BlockState other) {
        return other.is(state.getBlock()) && other.getValue(FACING).getAxis() == state.getValue(FACING).getAxis();
    }

    /** As a wedge would lie; put against the top or foot of another, it carries that one on. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockPos pos = context.getClickedPos();
        BlockState against = SubLevelAdapter.getNeighborState(context.getLevel(), pos, pos.relative(context.getClickedFace().getOpposite()));
        Direction seen = Direction.fromYRot(context.getRotation() - 45);
        return defaultBlockState().setValue(FACING, against.is(this) && !context.replacingClickedOnBlock() ? against.getValue(FACING) : seen).setValue(WATERLOGGED, context.getLevel().getFluidState(pos).is(Fluids.WATER));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return STEPS.get(state.getValue(FACING));
    }

    @Override
    protected VoxelShape getOcclusionShape(BlockState state, BlockGetter level, BlockPos pos) {
        return Shapes.empty();
    }

    @Override
    protected VoxelShape getVisualShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return Shapes.empty();
    }

    @Override
    protected float getShadeBrightness(BlockState state, BlockGetter level, BlockPos pos) {
        return 1;
    }

    @Override
    protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
        return !state.getValue(WATERLOGGED);
    }

    @Override
    protected boolean isPathfindable(BlockState state, PathComputationType type) {
        return false;
    }

    @Override
    protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED) ? Fluids.WATER.getSource(false) : super.getFluidState(state);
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
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return mirror == Mirror.NONE ? state : state.setValue(FACING, mirror.mirror(state.getValue(FACING).getClockWise()));
    }
}
