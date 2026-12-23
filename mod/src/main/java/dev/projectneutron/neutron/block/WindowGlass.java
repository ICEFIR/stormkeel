package dev.projectneutron.neutron.block;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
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
import org.jetbrains.annotations.Nullable;

/**
 * Glass that is one large window however many blocks it is made of: no side is drawn between two of them, and an edge only where the whole
 * ends. One rule says for all shapes where it goes on, so that both sides always agree: where the glass of two pieces ends on the same line.
 *
 * | Piece | Its lines | Goes on into |
 * |---|---|---|
 * | slant (`Leaning`) | its foot and its head, see `ends` | any slant with foot or head there, also over a ridge; a whole block with a corner there, if the slant leads away from it |
 * | slant | its two flanks | the same piece beside it |
 * | whole block | the edges of its sides | a whole block beside it; such a slant, on that very edge; round a corner of two or three walls one block thick |
 * | pane | the edges of its arms | another pane with the same arms: it stands in the middle of its space, where no other piece ends |
 *
 * A side of a whole block from which a slant right beside it leads on is not drawn, and so none of its edges is.
 *
 * Two things are decided, no faults. Thin panes end in a frame at slopes and whole blocks; at the foot of a slope use whole blocks. And since
 * the client draws anew only the blocks around a change, nothing here looks further than one block from the block that is drawn: where a
 * glass wall inside meets two others, a corner of the edge, one pixel, may show although the window goes on there.
 */
public interface WindowGlass {
    /** Pieces with the same name belong to one window. */
    String window();

    /** The way its picture points on a side: up the slant where that side is one, else as on any block. */
    default Direction head(BlockState state, Direction face, Direction plain) {
        return plain;
    }

    static boolean same(BlockState one, BlockState other) {
        return one.getBlock() instanceof WindowGlass a && other.getBlock() instanceof WindowGlass b && a.window().equals(b.window());
    }

    /** Whether the window goes on beyond one side of a face: into the next piece, or round the corner. */
    static boolean runs(BlockGetter level, BlockPos pos, Direction face, Direction to) {
        return new View(level, pos).runs(pos, face, to);
    }

    /** The same for the corner between two sides: both go on, and what lies beyond each goes on beyond the other too. */
    static boolean runs(BlockGetter level, BlockPos pos, Direction face, Direction one, Direction two) {
        View view = new View(level, pos);
        return view.runs(pos, face, one) && view.runs(pos, face, two) && view.beyond(face, one, two) && view.beyond(face, two, one);
    }

    /** A slanted piece. Its profile lies in the plane of its facing and the height. */
    interface Leaning extends WindowGlass {
        /** Where foot and head lie, in halves of a block: inward and up from the lower outer edge of its space. */
        int[][] ends(BlockState state);
    }

    /** The blocks around the one that is drawn. */
    record View(BlockGetter level, BlockPos middle) {
        private BlockState at(BlockPos pos) {
            return SubLevelAdapter.getNeighborState(level, middle, pos);
        }

        private boolean near(BlockPos pos) {
            return Math.abs(pos.getX() - middle.getX()) <= 1 && Math.abs(pos.getY() - middle.getY()) <= 1 && Math.abs(pos.getZ() - middle.getZ()) <= 1;
        }

        /** Whether there is a whole block of this window. */
        private boolean whole(BlockPos pos) {
            BlockState state = at(pos);
            return state.getBlock() instanceof Full && same(at(middle), state);
        }

        boolean runs(BlockPos pos, Direction face, Direction to) {
            BlockState own = at(pos), next = at(pos.relative(to));
            if (own.getBlock() instanceof Pane) {
                return next.getBlock() instanceof Pane && same(own, next) && (to.getAxis().isVertical() ? arm(own, face.getClockWise()) == arm(next, face.getClockWise()) && arm(own, face.getCounterClockWise()) == arm(next, face.getCounterClockWise()) : arm(own, to) && arm(next, to.getOpposite()));
            }
            if (own.getBlock() instanceof Leaning) {
                return beside(own, to) ? carries(pos, to) : partner(pos, up(own, to)) != null;
            }
            return whole(pos.relative(to)) || leaning(pos, face, to) != null || turns(pos, face, to);
        }

        static boolean arm(BlockState pane, Direction way) {
            return pane.getValue(PipeBlock.PROPERTY_BY_DIRECTION.get(way));
        }

        /** Round a corner go two walls one block thick, each on from this block, and perhaps a third that fills the place between them. Else it is the end of a wall or a thick lump, and those have edges. */
        private boolean turns(BlockPos pos, Direction face, Direction to) {
            BlockPos behind = pos.relative(face.getOpposite()), beside = pos.relative(to.getOpposite()), inside = behind.relative(to.getOpposite());
            if (at(pos.relative(to)).canOcclude() || !whole(behind) || !whole(beside)) {
                return false;
            }
            return !whole(inside) || Stream.of(Direction.values()).anyMatch(third -> third.getAxis() != face.getAxis() && third.getAxis() != to.getAxis() && near(pos.relative(third))
                && whole(pos.relative(third)) && whole(behind.relative(third)) && whole(beside.relative(third)) && !whole(inside.relative(third)));
        }

        /** Whether what lies beyond one side goes on to another side. */
        boolean beyond(Direction face, Direction one, Direction two) {
            BlockState own = at(middle);
            BlockPos next = middle.relative(one);
            if (own.getBlock() instanceof Leaning) {
                return beside(own, one) ? partner(next, up(own, two)) != null : carries(partner(middle, up(own, one)), two);
            }
            if (own.getBlock() instanceof Pane || whole(next)) {
                return runs(next, face, two);
            }
            BlockPos slant = leaning(middle, face, one);
            return slant == null || carries(slant, two);
        }

        private static boolean beside(BlockState slant, Direction to) {
            return to.getAxis() == slant.getValue(HorizontalDirectionalBlock.FACING).getClockWise().getAxis();
        }

        private static boolean up(BlockState slant, Direction to) {
            return to == Direction.UP || to == slant.getValue(HorizontalDirectionalBlock.FACING);
        }

        /** Whether the same piece stands beside this one. */
        private boolean carries(BlockPos pos, Direction to) {
            BlockState own = at(pos), next = at(pos.relative(to));
            return own.getBlock() instanceof Leaning ? own.is(next.getBlock()) && next.setValue(BlockStateProperties.WATERLOGGED, own.getValue(BlockStateProperties.WATERLOGGED)) == own : whole(pos.relative(to));
        }

        /** The piece into which a slant goes on at its head or foot. */
        private @Nullable BlockPos partner(BlockPos pos, boolean head) {
            BlockState own = at(pos);
            Direction in = own.getValue(HorizontalDirectionalBlock.FACING);
            int[] line = line(pos, own, head);
            for (BlockPos other : around(pos, in.getAxis())) {
                BlockState there = at(other);
                if (!same(own, there)) {
                    continue;
                }
                if (there.getBlock() instanceof Leaning ? there.getValue(HorizontalDirectionalBlock.FACING).getAxis() == in.getAxis() && (Arrays.equals(line, line(other, there, true)) || Arrays.equals(line, line(other, there, false)))
                    : there.getBlock() instanceof Full && Stream.of(Direction.UP, Direction.DOWN, in, in.getOpposite()).anyMatch(side -> leaves(other, side, pos, own, head) && !at(other.relative(side)).canOcclude())) {
                    return other;
                }
            }
            return null;
        }

        /** The slant into which a whole block goes on over the edge between two of its sides. */
        private @Nullable BlockPos leaning(BlockPos pos, Direction one, Direction two) {
            if (one.getAxis().isVertical() == two.getAxis().isVertical()) {
                return null;
            }
            Direction.Axis axis = one.getAxis().isVertical() ? two.getAxis() : one.getAxis();
            for (BlockPos other : around(pos, axis)) {
                BlockState there = at(other);
                if (there.getBlock() instanceof Leaning && same(at(pos), there) && there.getValue(HorizontalDirectionalBlock.FACING).getAxis() == axis) {
                    for (boolean head : new boolean[] {true, false}) {
                        boolean here = touches(pos, one, other, there, head) && touches(pos, two, other, there, head);
                        for (Direction side : List.of(one, two)) {
                            if (leaves(pos, side, other, there, head) && (here && !at(pos.relative(side)).canOcclude() || other.equals(pos.relative(side)))) {
                                return other;
                            }
                        }
                    }
                }
            }
            return null;
        }

        private static List<BlockPos> around(BlockPos pos, Direction.Axis axis) {
            Direction way = Direction.get(Direction.AxisDirection.POSITIVE, axis);
            return IntStream.range(0, 9).filter(i -> i != 4).mapToObj(i -> pos.relative(way, i % 3 - 1).above(i / 3 - 1)).toList();
        }
    }

    /** The line where a slant ends, in halves of a block along the axis of its facing and up. */
    private static int[] line(BlockPos pos, BlockState slant, boolean head) {
        Direction in = slant.getValue(HorizontalDirectionalBlock.FACING);
        int[] end = ((Leaning) slant.getBlock()).ends(slant)[head ? 1 : 0];
        return new int[] {2 * pos.get(in.getAxis()) + (in.getAxisDirection() == Direction.AxisDirection.POSITIVE ? end[0] : 2 - end[0]), 2 * pos.getY() + end[1]};
    }

    /** Whether a slant ends in the plane of one side of a whole block. */
    private static boolean touches(BlockPos block, Direction side, BlockPos pos, BlockState slant, boolean head) {
        return line(pos, slant, head)[side.getAxis().isVertical() ? 1 : 0] == 2 * block.get(side.getAxis()) + (side.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 2 : 0);
    }

    /** Whether a slant ends on an edge of one side of a whole block and leads away beyond that side. */
    private static boolean leaves(BlockPos block, Direction side, BlockPos pos, BlockState slant, boolean head) {
        Direction in = slant.getValue(HorizontalDirectionalBlock.FACING), across = side.getAxis().isVertical() ? in : Direction.UP;
        int k = side.getAxis().isVertical() ? 1 : 0, away = line(pos, slant, !head)[k] - line(pos, slant, head)[k];
        return touches(block, side, pos, slant, head) && (touches(block, across, pos, slant, head) || touches(block, across.getOpposite(), pos, slant, head))
            && (side.getAxisDirection() == Direction.AxisDirection.POSITIVE ? away > 0 : away < 0);
    }

    /** A slanted piece, steep or shallow, in two halves. Only its slant is drawn, from outside and inside, so that no steps show behind it. */
    final class Slope extends SlopeBlock implements Leaning {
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

        @Override
        public int[][] ends(BlockState state) {
            boolean upper = state.getValue(HALF) == DoubleBlockHalf.UPPER;
            return pitch() == Pitch.STEEP ? upper ? new int[][] {{1, 0}, {2, 2}} : new int[][] {{0, 0}, {1, 2}} : upper ? new int[][] {{0, 1}, {2, 2}} : new int[][] {{0, 0}, {2, 1}};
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
    final class Diagonal extends HorizontalDirectionalBlock implements Leaning, SimpleWaterloggedBlock {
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

        @Override
        public int[][] ends(BlockState state) {
            return new int[][] {{0, 0}, {2, 2}};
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
            BlockPos beyond = BlockPos.ZERO.relative(side);   // a side from which a slant leads on lies within the window
            return same(state, neighbor) && (neighbor.getBlock() instanceof Full || neighbor.getBlock() instanceof Leaning && (side.getAxis().isVertical() || neighbor.getValue(HorizontalDirectionalBlock.FACING).getAxis() == side.getAxis())
                && (leaves(BlockPos.ZERO, side, beyond, neighbor, true) || leaves(BlockPos.ZERO, side, beyond, neighbor, false)));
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
            return side.getAxis().isVertical() && neighbor.getBlock() instanceof Pane && same(state, neighbor) && Direction.Plane.HORIZONTAL.stream().allMatch(way -> !View.arm(state, way) || View.arm(neighbor, way));   // to the sides it has nothing to hide; if it said so, Create would not join the faces that look there from the inside of a corner
        }
    }
}
