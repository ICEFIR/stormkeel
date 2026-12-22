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
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * One half of a slanted wall or roof; `FACING` is the side of its high back, as with stairs.
 *
 * A steep slope runs in by half a block per block of height, with its upper half on top of the lower one. A shallow slope
 * climbs by half a block per block of length, with its upper half behind the lower one.
 */
public class SlopeBlock extends Block implements SimpleWaterloggedBlock {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    public static final EnumProperty<DoubleBlockHalf> HALF = BlockStateProperties.DOUBLE_BLOCK_HALF;
    public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;

    public enum Pitch {
        STEEP(true), SHALLOW(false);

        /** Thickness of the parts that only close a side. */
        private static final double SKIN = 0.25;

        private final boolean steep;

        /** What the body stops, felt as four steps through the middle of the slant. */
        private final Map<DoubleBlockHalf, Map<Direction, VoxelShape>> body = new EnumMap<>(DoubleBlockHalf.class);
        /** What it hides of its neighbours: nothing beyond the slant, and on each side of the block exactly the part it fills. */
        private final Map<DoubleBlockHalf, Map<Direction, VoxelShape>> cover = new EnumMap<>(DoubleBlockHalf.class);

        Pitch(boolean steep) {
            this.steep = steep;
            for (DoubleBlockHalf half : DoubleBlockHalf.values()) {
                Map<Direction, VoxelShape> steps = new EnumMap<>(Direction.class);
                Map<Direction, VoxelShape> within = new EnumMap<>(Direction.class);
                for (Direction facing : Direction.Plane.HORIZONTAL) {
                    steps.put(facing, union(IntStream.range(0, 4).mapToObj(i -> layer(facing, 4 * i, 4 * i + 4, reach(half, 4 * i + 2)))));
                    Stream<VoxelShape> inside = IntStream.range(0, 8).mapToObj(i -> layer(facing, 2 * i, 2 * i + 2, reach(half, 2 * i + 2)));
                    within.put(facing, union(Stream.concat(inside, Stream.of(layer(facing, 0, SKIN, reach(half, 0)), layer(facing, 16 - SKIN, 16, reach(half, 16)), skin(facing, steep)))));
                }
                body.put(half, steps);
                cover.put(half, within);
            }
        }

        /** Extent of the slope across its run, in sixteenths, at `along` sixteenths from its thick end. */
        private double reach(DoubleBlockHalf half, double along) {
            return (steep == (half == DoubleBlockHalf.LOWER) ? 16 : 8) - along / 2;
        }

        /** A steep slope is layered from its foot up, a shallow one from its back forward. */
        private VoxelShape layer(Direction facing, double from, double to, double reach) {
            return reach <= 0 ? Shapes.empty() : steep ? block(facing, 0, reach, from, to) : block(facing, from, to, 0, reach);
        }

        /** The one side every half fills whole: the back of a steep slope, the underside of a shallow one. */
        private static VoxelShape skin(Direction facing, boolean steep) {
            return steep ? block(facing, 0, SKIN, 0, 16) : block(facing, 0, 16, 0, SKIN);
        }

        /** A box given by its depth from the back and its height. */
        private static VoxelShape block(Direction facing, double near, double far, double low, double high) {
            return switch (facing) {
                case SOUTH -> box(0, low, 16 - far, 16, high, 16 - near);
                case WEST -> box(near, low, 0, far, high, 16);
                case EAST -> box(16 - far, low, 0, 16 - near, high, 16);
                default -> box(0, low, near, 16, high, far);
            };
        }

        private static VoxelShape union(Stream<VoxelShape> parts) {
            return parts.reduce(Shapes.empty(), Shapes::or);
        }
    }

    private final Pitch pitch;

    SlopeBlock(Pitch pitch, Properties properties) {
        super(properties);
        this.pitch = pitch;
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(HALF, DoubleBlockHalf.LOWER).setValue(WATERLOGGED, false));
    }

    public Pitch pitch() {
        return pitch;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, HALF, WATERLOGGED);
    }

    /**
     * Added to a slope of the same pitch, the new block carries it on: beside it the same half, and the other half where the
     * slant runs on. Anywhere else it turns as stairs do, with the upper half for the upper part of a wall and for ceilings.
     */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockPos pos = context.getClickedPos();
        BlockState state = defaultBlockState().setValue(WATERLOGGED, context.getLevel().getFluidState(pos).is(Fluids.WATER));
        Direction face = context.getClickedFace();
        BlockState beside = context.replacingClickedOnBlock() ? state : SubLevelAdapter.getNeighborState(context.getLevel(), pos, pos.relative(face.getOpposite()));
        if (!context.replacingClickedOnBlock() && beside.getBlock() instanceof SlopeBlock slope && slope.pitch == pitch) {
            Direction facing = beside.getValue(FACING);
            DoubleBlockHalf half = beside.getValue(HALF);
            Direction onward = pitch == Pitch.STEEP ? Direction.UP : facing;
            if (face.getAxis() == facing.getClockWise().getAxis()) {
                return state.setValue(FACING, facing).setValue(HALF, half);
            }
            if (face == (half == DoubleBlockHalf.LOWER ? onward : onward.getOpposite())) {
                return state.setValue(FACING, facing).setValue(HALF, half.getOtherHalf());
            }
        }
        boolean high = face == Direction.DOWN || face != Direction.UP && context.getClickLocation().y - pos.getY() > 0.5;
        return state.setValue(FACING, context.getHorizontalDirection()).setValue(HALF, high ? DoubleBlockHalf.UPPER : DoubleBlockHalf.LOWER);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return pitch.body.get(state.getValue(HALF)).get(state.getValue(FACING));
    }

    @Override
    protected VoxelShape getOcclusionShape(BlockState state, BlockGetter level, BlockPos pos) {
        return pitch.cover.get(state.getValue(HALF)).get(state.getValue(FACING));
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
