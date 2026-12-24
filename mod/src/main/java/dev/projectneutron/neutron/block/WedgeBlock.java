package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.StringRepresentable;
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
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * An upright wedge: seen from above half a block, cut from corner to corner. It fills the notches of a wall that runs at 45 degrees and makes it
 * smooth. `FACING` is the wall on the left of one who looks at its long side from outside; the other wall is the next one clockwise.
 */
public class WedgeBlock extends Block implements SimpleWaterloggedBlock {
    /** How much of its height a wedge has. */
    public enum Part implements StringRepresentable {
        FULL(0, 16), LOWER(0, 8), UPPER(8, 16);

        final int low, high;

        Part(int low, int high) {
            this.low = low;
            this.high = high;
        }

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    public static final EnumProperty<Part> HALF = EnumProperty.create("half", Part.class);
    public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;

    /** Thickness of the parts that only close a side. */
    private static final double SKIN = 0.25;
    /** What the body stops, felt as four steps through the middle of the long side. */
    private static final Map<Part, Map<Direction, VoxelShape>> BODY = new EnumMap<>(Part.class);
    /** What it hides of its neighbours: nothing beyond the long side, and its two walls. */
    private static final Map<Part, Map<Direction, VoxelShape>> COVER = new EnumMap<>(Part.class);

    static {
        for (Part part : Part.values()) {
            BODY.put(part, new EnumMap<>(Direction.class));
            COVER.put(part, new EnumMap<>(Direction.class));
            for (Direction facing : Direction.Plane.HORIZONTAL) {
                BODY.get(part).put(facing, union(IntStream.range(0, 4).mapToObj(i -> piece(facing, part, 4 * i, 4 * i + 4, 4 * i + 2))));
                Stream<VoxelShape> inside = IntStream.range(0, 7).mapToObj(i -> piece(facing, part, 2 * i, 2 * i + 2, 2 * i + 2));
                COVER.get(part).put(facing, union(Stream.concat(inside, Stream.of(piece(facing, part, 0, SKIN, 0), piece(facing, part, 0, 16, 16 - SKIN)))));
            }
        }
    }

    public WedgeBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(HALF, Part.FULL).setValue(WATERLOGGED, false));
    }

    /** What lies between two distances from the wall it faces, and so far from the open end of that wall up to the other one. */
    private static VoxelShape piece(Direction facing, Part part, double from, double to, double start) {
        return switch (facing) {
            case EAST -> box(16 - to, part.low, start, 16 - from, part.high, 16);
            case SOUTH -> box(0, part.low, 16 - to, 16 - start, part.high, 16 - from);
            case WEST -> box(from, part.low, 0, to, part.high, 16 - start);
            default -> box(start, part.low, from, 16, part.high, to);
        };
    }

    private static VoxelShape union(Stream<VoxelShape> parts) {
        return parts.reduce(Shapes.empty(), Shapes::or);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, HALF, WATERLOGGED);
    }

    /** It turns its long side to the player. Where that leaves one of its walls without a block behind it, it goes into the corner that has both. A sneaking player lays half of one. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockPos pos = context.getClickedPos();
        Direction seen = Direction.fromYRot(context.getRotation() - 45), facing = seen;
        if (!inCorner(context, pos, seen)) {
            facing = Direction.Plane.HORIZONTAL.stream().filter(one -> inCorner(context, pos, one)).findFirst().orElse(seen);
        }
        Part part = !context.isSecondaryUseActive() ? Part.FULL
            : context.getClickedFace() == Direction.DOWN || context.getClickedFace() != Direction.UP && context.getClickLocation().y - pos.getY() > 0.5 ? Part.UPPER : Part.LOWER;
        return defaultBlockState().setValue(FACING, facing).setValue(HALF, part).setValue(WATERLOGGED, context.getLevel().getFluidState(pos).is(Fluids.WATER));
    }

    private static boolean inCorner(BlockPlaceContext context, BlockPos pos, Direction facing) {
        return Stream.of(facing, facing.getClockWise()).allMatch(side -> {
            BlockPos beside = pos.relative(side);
            return SubLevelAdapter.getNeighborState(context.getLevel(), pos, beside).isFaceSturdy(context.getLevel(), beside, side.getOpposite());
        });
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return BODY.get(state.getValue(HALF)).get(state.getValue(FACING));
    }

    @Override
    protected VoxelShape getOcclusionShape(BlockState state, BlockGetter level, BlockPos pos) {
        return COVER.get(state.getValue(HALF)).get(state.getValue(FACING));
    }

    /** Fences, torches and the like hold on both of its walls alike; the steps of its body would close only one of them. */
    @Override
    protected VoxelShape getBlockSupportShape(BlockState state, BlockGetter level, BlockPos pos) {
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

    /** In a mirror the right wall becomes the left one. */
    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return mirror == Mirror.NONE ? state : state.setValue(FACING, mirror.mirror(state.getValue(FACING).getClockWise()));
    }
}
