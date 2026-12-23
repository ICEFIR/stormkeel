package dev.projectneutron.neutron.block;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.EnumMap;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Direction.Plane;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.PipeBlock;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.TransparentBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Glass that is one large window however many blocks and panes it is made of: no side is drawn between two of them, and an edge only
 * where the whole ends, not where it goes on round a corner. The client asks `runs` for each side of each face.
 */
public interface WindowGlass {
    /** Blocks and panes with the same name belong to one window. */
    String window();

    /** The way its picture points on a side: up the slant where that side is one, else as on any block. */
    default Direction head(BlockState state, Direction face, Direction plain) {
        return plain;
    }

    static boolean same(BlockState one, BlockState other) {
        return one.getBlock() instanceof WindowGlass a && other.getBlock() instanceof WindowGlass b && a.window().equals(b.window());
    }

    /**
     * Whether the window goes on beyond one side of a face: into the next piece, or round the corner into the piece behind. Looks at the
     * blocks around only, since the game draws no others anew after a change.
     */
    static boolean runs(BlockGetter level, BlockPos pos, Direction face, Direction to) {
        BlockState own = SubLevelAdapter.getNeighborState(level, pos, pos), next = SubLevelAdapter.getNeighborState(level, pos, pos.relative(to));
        if (own.getBlock() instanceof Slope) {
            return Slope.runs(level, pos, own, next, to);
        }
        if (own.getBlock() instanceof Diagonal) {
            return Diagonal.runs(level, pos, own, next, to);
        }
        boolean pane = own.getBlock() instanceof Pane;
        if (same(own, next)) {
            return !pane || joins(own, next, to);
        }
        if (to == Direction.DOWN && Slope.endsUnder(level, pos, own, face)) {
            return true;
        }
        BlockPos behind = pos.relative(face.getOpposite()), beside = pos.relative(to.getOpposite()), inside = behind.relative(to.getOpposite());
        if (pane || next.canOcclude() || !same(own, SubLevelAdapter.getNeighborState(level, pos, behind)) || !same(own, SubLevelAdapter.getNeighborState(level, pos, beside))) {
            return false;   // round a corner go two walls, each on from this block
        }
        return !same(own, SubLevelAdapter.getNeighborState(level, pos, inside)) || Stream.of(Direction.values()).anyMatch(third -> third.getAxis() != face.getAxis() && third.getAxis() != to.getAxis()   // where a third wall meets them, that one fills the place inside
            && same(own, SubLevelAdapter.getNeighborState(level, pos, pos.relative(third))) && same(own, SubLevelAdapter.getNeighborState(level, pos, behind.relative(third))) && same(own, SubLevelAdapter.getNeighborState(level, pos, beside.relative(third)))
            && !same(own, SubLevelAdapter.getNeighborState(level, pos, inside.relative(third))));   // else it is a thick block of glass, which has edges
    }

    /** The same for the corner between two sides. */
    static boolean runs(BlockGetter level, BlockPos pos, Direction face, Direction one, Direction two) {
        BlockState own = SubLevelAdapter.getNeighborState(level, pos, pos);
        return runs(level, pos, face, one) && runs(level, pos, face, two)
            && (!same(own, SubLevelAdapter.getNeighborState(level, pos, pos.relative(one))) || runs(level, pos.relative(one), face, two))
            && (!same(own, SubLevelAdapter.getNeighborState(level, pos, pos.relative(two))) || runs(level, pos.relative(two), face, one));
    }

    private static boolean joins(BlockState own, BlockState next, Direction to) {
        return to.getAxis().isVertical() || (own.getBlock() instanceof Pane ? own.getValue(PipeBlock.PROPERTY_BY_DIRECTION.get(to)) : !(next.getBlock() instanceof Pane) || next.getValue(PipeBlock.PROPERTY_BY_DIRECTION.get(to.getOpposite())));
    }

    /** A slanted piece, steep or shallow, in two halves. Only its slant is drawn, from outside and inside, so that no steps show behind it. */
    final class Slope extends SlopeBlock implements WindowGlass {
        private final String window;

        Slope(String window, Pitch pitch, Properties properties) {
            super(pitch, properties);
            this.window = window;
        }

        @Override
        public String window() {
            return window;
        }

        @Override
        public Direction head(BlockState state, Direction face, Direction plain) {
            return pitch() == Pitch.SHALLOW && face.getAxis().isVertical() ? state.getValue(FACING) : plain;
        }

        /**
         * Beside it the same half or a whole piece. Up and down the slant the other half, then whatever meets its head or foot: the next pair,
         * steep or shallow, a whole piece that stands or lies there, or at a ridge the slant from the other side.
         */
        private static boolean runs(BlockGetter level, BlockPos pos, BlockState own, BlockState next, Direction to) {
            Direction in = own.getValue(FACING);
            boolean steep = ((Slope) own.getBlock()).pitch() == Pitch.STEEP, upper = own.getValue(HALF) == DoubleBlockHalf.UPPER;
            boolean onward = to == (steep ? Direction.UP : in), back = to == (steep ? Direction.DOWN : in.getOpposite());
            if (!onward && !back) {
                return same(own, next) && (!(next.getBlock() instanceof Slope beside) || beside.pitch() == ((Slope) own.getBlock()).pitch() && next.getValue(FACING) == in && next.getValue(HALF) == own.getValue(HALF));
            }
            if (same(own, next) && (steep || onward || upper)) {
                return true;
            }
            BlockPos head = pos.above(), foot = pos.below();
            return onward && upper && same(own, SubLevelAdapter.getNeighborState(level, pos, head.relative(in)))
                || back && !upper && (same(own, SubLevelAdapter.getNeighborState(level, pos, foot.relative(in.getOpposite()))) || same(own, SubLevelAdapter.getNeighborState(level, pos, foot)));
        }

        /** Whether a slant ends in its upper edge towards the block above and behind, where this face begins. */
        private static boolean endsUnder(BlockGetter level, BlockPos pos, BlockState own, Direction face) {
            return face.getAxis().isHorizontal() && Stream.of(face, face.getOpposite()).anyMatch(out -> SubLevelAdapter.getNeighborState(level, pos, pos.below().relative(out)) instanceof BlockState slope
                && same(own, slope) && (slope.getBlock() instanceof Slope && slope.getValue(HALF) == DoubleBlockHalf.UPPER || slope.getBlock() instanceof Diagonal) && slope.getValue(FACING) == out.getOpposite());
        }

        @Override
        protected VoxelShape getOcclusionShape(BlockState state, BlockGetter level, BlockPos pos) {
            return Shapes.empty();
        }

        @Override
        protected boolean useShapeForLightOcclusion(BlockState state) {
            return false;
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
    }

    /** A pane at 45 degrees through one space, from its lower outer edge to its upper inner one; `FACING` is the side of its high back, as with stairs. The next one lies one block up and one in. */
    final class Diagonal extends HorizontalDirectionalBlock implements WindowGlass, SimpleWaterloggedBlock {
        public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;
        private static final Map<Direction, VoxelShape> STEPS = new EnumMap<>(Direction.class);

        static {
            for (Direction in : Plane.HORIZONTAL) {   // four small steps along the slant, that leave the room under it free
                STEPS.put(in, IntStream.range(0, 4).mapToObj(i -> switch (in) {
                    case NORTH -> box(0, 4 * i, 12 - 4 * i, 16, 4 * i + 4, 16 - 4 * i);
                    case SOUTH -> box(0, 4 * i, 4 * i, 16, 4 * i + 4, 4 * i + 4);
                    case WEST -> box(12 - 4 * i, 4 * i, 0, 16 - 4 * i, 4 * i + 4, 16);
                    default -> box(4 * i, 4 * i, 0, 4 * i + 4, 4 * i + 4, 16);
                }).reduce(Shapes.empty(), Shapes::or));
            }
        }

        private final String window;

        Diagonal(String window, Properties properties) {
            super(properties);
            this.window = window;
            registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(WATERLOGGED, false));
        }

        @Override
        protected MapCodec<Diagonal> codec() {
            return simpleCodec(p -> new Diagonal(window, p));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(FACING, WATERLOGGED);
        }

        @Override
        public String window() {
            return window;
        }

        @Override
        public Direction head(BlockState state, Direction face, Direction plain) {
            return face.getAxis().isVertical() ? state.getValue(FACING) : plain;
        }

        private static boolean runs(BlockGetter level, BlockPos pos, BlockState own, BlockState next, Direction to) {
            Direction in = own.getValue(FACING);
            if (to.getAxis() == in.getAxis()) {   // at its head the next one, a standing or lying piece, or at a ridge the slant from the other side; at its foot the one before or what stands there
                BlockPos beyond = to == in ? pos.above() : pos.below();
                return same(own, SubLevelAdapter.getNeighborState(level, pos, beyond.relative(to))) || same(own, to == in ? next : SubLevelAdapter.getNeighborState(level, pos, beyond));
            }
            return same(own, next) && (!(next.getBlock() instanceof Diagonal || next.getBlock() instanceof Slope) || next == own.setValue(WATERLOGGED, next.getValue(WATERLOGGED)));
        }

        /** Turns as stairs do; put against the side of another, it carries that one on. */
        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            BlockPos pos = context.getClickedPos();
            Direction face = context.getClickedFace();
            BlockState beside = SubLevelAdapter.getNeighborState(context.getLevel(), pos, pos.relative(face.getOpposite()));
            boolean onward = beside.is(this) && !context.replacingClickedOnBlock() && face.getAxis() == beside.getValue(FACING).getClockWise().getAxis();
            return defaultBlockState().setValue(FACING, onward ? beside.getValue(FACING) : context.getHorizontalDirection()).setValue(WATERLOGGED, context.getLevel().getFluidState(pos).is(Fluids.WATER));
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
    }

    final class Full extends TransparentBlock implements WindowGlass {
        private final String window;

        Full(String window, Properties properties) {
            super(properties);
            this.window = window;
        }

        @Override
        public String window() {
            return window;
        }

        @Override
        protected boolean skipRendering(BlockState state, BlockState neighbor, Direction side) {
            return same(state, neighbor) && joins(state, neighbor, side);
        }
    }

    final class Pane extends IronBarsBlock implements WindowGlass {
        private final String window;

        Pane(String window, Properties properties) {
            super(properties);
            this.window = window;
        }

        @Override
        public String window() {
            return window;
        }

        @Override
        protected boolean skipRendering(BlockState state, BlockState neighbor, Direction side) {
            return side.getAxis().isVertical() && same(state, neighbor);   // to the sides it has nothing to hide; if it said so, Create would not join the faces that look there from the inside of a corner
        }
    }
}
