package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.PipeBlock;
import net.minecraft.world.level.block.TransparentBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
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
        boolean pane = own.getBlock() instanceof Pane;
        if (same(own, next)) {
            return !pane || joins(own, next, to);
        }
        if (to == Direction.DOWN && Slope.endsUnder(level, pos, own, face)) {
            return true;
        }
        BlockPos behind = pos.relative(face.getOpposite());
        return !pane && !next.canOcclude() && same(own, SubLevelAdapter.getNeighborState(level, pos, behind)) && !same(own, SubLevelAdapter.getNeighborState(level, pos, behind.relative(to.getOpposite())));   // else it is a thick block of glass, which has edges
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

        /** The way its picture points on a side: up the slant, as far as that side is the slant. */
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

        /** Whether a slant comes up to the lower edge of this face, one block in front of it or behind it. */
        private static boolean endsUnder(BlockGetter level, BlockPos pos, BlockState own, Direction face) {
            return face.getAxis().isHorizontal() && Stream.of(face, face.getOpposite()).anyMatch(out -> SubLevelAdapter.getNeighborState(level, pos, pos.below().relative(out)) instanceof BlockState slope
                && same(own, slope) && slope.getBlock() instanceof Slope && slope.getValue(FACING) == out.getOpposite() && slope.getValue(HALF) == DoubleBlockHalf.UPPER);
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
            return same(state, neighbor) && joins(state, neighbor, side);
        }
    }
}
