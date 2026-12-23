package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.EnumMap;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A slope of 45 degrees that is whole in one block. As with stairs, `FACING` is the side of its full back, and the top half hangs from its
 * full upper side. Beside each other, slopes of the same turn show one long plate; `client/JoinedBlocks` draws it.
 */
public class EvenSlopeBlock extends Block implements SimpleWaterloggedBlock {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    public static final EnumProperty<Half> HALF = BlockStateProperties.HALF;
    public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;

    /** Thickness of the parts that only close a side. */
    private static final double SKIN = 0.25;
    /** What the body stops, felt as four steps through the middle of the slant. */
    private static final Map<Half, Map<Direction, VoxelShape>> BODY = new EnumMap<>(Half.class);
    /** What it hides of its neighbours: nothing beyond the slant, and its two full sides. */
    private static final Map<Half, Map<Direction, VoxelShape>> COVER = new EnumMap<>(Half.class);

    static {
        for (Half half : Half.values()) {
            BODY.put(half, new EnumMap<>(Direction.class));
            COVER.put(half, new EnumMap<>(Direction.class));
            for (Direction facing : Direction.Plane.HORIZONTAL) {
                BODY.get(half).put(facing, union(IntStream.range(0, 4).mapToObj(i -> layer(facing, half, 4 * i, 4 * i + 4, 14 - 4 * i))));
                Stream<VoxelShape> inside = IntStream.range(0, 7).mapToObj(i -> layer(facing, half, 2 * i, 2 * i + 2, 14 - 2 * i));
                COVER.get(half).put(facing, union(Stream.concat(inside, Stream.of(layer(facing, half, 0, SKIN, 16), layer(facing, half, 0, 16, SKIN)))));
            }
        }
    }

    public EvenSlopeBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(HALF, Half.BOTTOM).setValue(WATERLOGGED, false));
    }

    /** A layer between two distances from the full level side, reaching so far from the back. */
    private static VoxelShape layer(Direction facing, Half half, double from, double to, double reach) {
        double low = half == Half.BOTTOM ? from : 16 - to, high = half == Half.BOTTOM ? to : 16 - from;
        return switch (facing) {
            case SOUTH -> box(0, low, 16 - reach, 16, high, 16);
            case WEST -> box(0, low, 0, reach, high, 16);
            case EAST -> box(16 - reach, low, 0, 16, high, 16);
            default -> box(0, low, 0, 16, high, reach);
        };
    }

    private static VoxelShape union(Stream<VoxelShape> parts) {
        return parts.reduce(Shapes.empty(), Shapes::or);
    }

    /** The side of the block that lies open before the slant, for which the game keeps the slant's light and its joined tile. */
    public static Direction slant(BlockState state) {
        return state.getValue(HALF) == Half.BOTTOM ? Direction.UP : state.getValue(FACING).getOpposite();
    }

    /** Whether the plate runs on into the next slope, to the right or the left of one who looks at the slant. */
    public static boolean runsOn(BlockGetter level, BlockPos pos, BlockState state, boolean right) {
        Direction facing = state.getValue(FACING);
        BlockState next = SubLevelAdapter.getNeighborState(level, pos, pos.relative(right ? facing.getClockWise() : facing.getCounterClockWise()));
        return next.is(state.getBlock()) && next.getValue(FACING) == facing && next.getValue(HALF) == state.getValue(HALF);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, HALF, WATERLOGGED);
    }

    /** Turns as stairs do. Added to the end of a slope, the new one carries it on. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockPos pos = context.getClickedPos();
        BlockState state = defaultBlockState().setValue(WATERLOGGED, context.getLevel().getFluidState(pos).is(Fluids.WATER));
        Direction face = context.getClickedFace();
        if (!context.replacingClickedOnBlock()) {
            BlockState beside = SubLevelAdapter.getNeighborState(context.getLevel(), pos, pos.relative(face.getOpposite()));
            if (beside.getBlock() instanceof EvenSlopeBlock && face.getAxis() == beside.getValue(FACING).getClockWise().getAxis()) {
                return state.setValue(FACING, beside.getValue(FACING)).setValue(HALF, beside.getValue(HALF));
            }
        }
        boolean high = face == Direction.DOWN || face != Direction.UP && context.getClickLocation().y - pos.getY() > 0.5;
        return state.setValue(FACING, context.getHorizontalDirection()).setValue(HALF, high ? Half.TOP : Half.BOTTOM);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return BODY.get(state.getValue(HALF)).get(state.getValue(FACING));
    }

    @Override
    protected VoxelShape getOcclusionShape(BlockState state, BlockGetter level, BlockPos pos) {
        return COVER.get(state.getValue(HALF)).get(state.getValue(FACING));
    }

    @Override
    protected boolean useShapeForLightOcclusion(BlockState state) {
        return true;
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
        return state.setValue(FACING, mirror.mirror(state.getValue(FACING)));
    }
}
