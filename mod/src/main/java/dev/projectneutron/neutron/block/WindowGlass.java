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
import net.minecraft.world.level.block.IronBarsBlock;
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
 * Glass that is one large window however many blocks it is made of: no side is drawn between two of them, and an edge only where the whole
 * ends. `WindowJoins` holds the rule. The client asks `runs` for each side of each face.
 */
public interface WindowGlass {
    /** Pieces with the same name belong to one window. */
    String window();

    /** Its form, for the rule. */
    WindowJoins.Piece piece(BlockState state);

    /** The way its picture points on a side: up the slant where that side is one, else as on any block. */
    default Direction head(BlockState state, Direction face, Direction plain) {
        return plain;
    }

    static WindowJoins joins(BlockGetter level, BlockPos pos) {
        String window = SubLevelAdapter.getNeighborState(level, pos, pos).getBlock() instanceof WindowGlass own ? own.window() : "";
        return new WindowJoins(at -> piece(window, SubLevelAdapter.getNeighborState(level, pos, at)), pos);
    }

    private static WindowJoins.Piece piece(String window, BlockState state) {
        return state.getBlock() instanceof WindowGlass glass && glass.window().equals(window) ? glass.piece(state) : state.canOcclude() ? WindowJoins.Piece.OPAQUE : WindowJoins.Piece.AIR;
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

        @Override
        public WindowJoins.Piece piece(BlockState state) {
            boolean upper = state.getValue(HALF) == DoubleBlockHalf.UPPER;
            Direction in = state.getValue(FACING);
            return pitch() == Pitch.STEEP ? upper ? WindowJoins.Piece.slant(in, 1, 0, 2, 2) : WindowJoins.Piece.slant(in, 0, 0, 1, 2) : upper ? WindowJoins.Piece.slant(in, 0, 1, 2, 2) : WindowJoins.Piece.slant(in, 0, 0, 2, 1);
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

        @Override
        public WindowJoins.Piece piece(BlockState state) {
            return WindowJoins.Piece.slant(state.getValue(FACING), 0, 0, 2, 2);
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

    /** A thin pane with four arms. It joins only its own kind, since it stands half a block behind the face of a block; `ThinWindow` says what it shows. */
    final class Pane extends IronBarsBlock {
        Pane(Properties properties) {
            super(properties);
        }

        /** Its model leaves out by itself what lies within the window. */
        @Override
        protected boolean skipRendering(BlockState state, BlockState neighbor, Direction side) {
            return false;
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
        public WindowJoins.Piece piece(BlockState state) {
            return WindowJoins.Piece.WHOLE;
        }

        @Override
        protected boolean skipRendering(BlockState state, BlockState neighbor, Direction side) {
            return WindowJoins.hides(side, WindowGlass.piece(window, neighbor));
        }
    }
}
