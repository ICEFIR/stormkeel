package dev.projectneutron.neutron.block.line;

import com.simibubi.create.api.contraption.transformable.TransformableBlock;
import com.simibubi.create.content.contraptions.StructureTransform;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.PipeBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/** A thin line on the surfaces around its space. It stores only which faces it lies on, and falls off those that lose their support. */
public class SurfaceLine extends Block implements LineBlock, SimpleWaterloggedBlock, TransformableBlock {
    public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;
    public static final Map<Direction, BooleanProperty> FACES = PipeBlock.PROPERTY_BY_DIRECTION;

    private final String family;
    private final double width;
    private final double height;

    /** Lines of one `family` join; `width` and `height` are the outline a player clicks, in sixteenths. */
    public SurfaceLine(String family, double width, double height, Properties properties) {
        super(properties);
        this.family = family;
        this.width = width;
        this.height = height;
        BlockState state = defaultBlockState().setValue(WATERLOGGED, false);
        if (state.hasProperty(BlockStateProperties.DOWN)) {
            for (Direction face : Direction.values()) {
                state = state.setValue(FACES.get(face), face == Direction.DOWN);
            }
        }
        registerDefaultState(state);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        FACES.values().forEach(builder::add);
        builder.add(WATERLOGGED);
    }

    @Override
    public String family() {
        return family;
    }

    /** The faces of this space a line lies on. */
    protected List<Direction> faces(BlockState state) {
        return Arrays.stream(Direction.values()).filter(face -> state.getValue(FACES.get(face))).toList();
    }

    protected @Nullable Direction side(BlockState state) {
        return null;
    }

    /** What is left when the line on `face` is gone: air after the last one, because only then the game drops it like a broken block. Its water stays. */
    protected BlockState without(BlockState state, Direction face) {
        BlockState left = state.setValue(FACES.get(face), false);
        return faces(left).isEmpty() ? Blocks.AIR.defaultBlockState() : left;
    }

    @Override
    public List<Strand> strands(BlockGetter level, BlockPos pos, BlockState state) {
        List<Strand> out = new ArrayList<>();
        for (Direction face : faces(state)) {
            Surface surface = Surface.behind(level, pos, face, SubLevelAdapter.getNeighborState(level, pos, pos.relative(face)));
            out.add(new Strand(face, side(state), surface == null ? Surface.FULL : surface));
        }
        return out;
    }

    // --- Placing and breaking ------------------------------------------------------------------------

    private static boolean holds(LevelReader level, BlockPos pos, Direction face) {
        return Surface.behind(level, pos, face, SubLevelAdapter.getNeighborState(level, pos, pos.relative(face))) != null;
    }

    /** On the clicked surface; a space that already has a line takes one more on another face. */
    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockPos pos = context.getClickedPos();
        BlockState there = context.getLevel().getBlockState(pos);
        BlockState empty = defaultBlockState().setValue(BlockStateProperties.DOWN, false).setValue(WATERLOGGED, there.getFluidState().is(Fluids.WATER));
        BlockState state = there.is(this) ? there : empty;
        List<Direction> wanted = new ArrayList<>(List.of(context.getClickedFace().getOpposite()));
        wanted.addAll(List.of(context.getNearestLookingDirections()));
        return wanted.stream().filter(face -> !state.getValue(FACES.get(face)) && holds(context.getLevel(), pos, face)).findFirst().map(face -> state.setValue(FACES.get(face), true)).orElse(null);
    }

    @Override
    protected boolean canBeReplaced(BlockState state, BlockPlaceContext context) {
        return context.getItemInHand().is(asItem()) && !context.isSecondaryUseActive() && faces(state).size() < 6;
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        return faces(state).stream().allMatch(face -> holds(level, pos, face));
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (state.getValue(WATERLOGGED)) {
            level.scheduleTick(pos, Fluids.WATER, Fluids.WATER.getTickDelay(level));
        }
        if (!faces(state).contains(direction) || holds(level, pos, direction)) {
            return state;
        }
        BlockState left = without(state, direction);
        if (left.is(this) && level instanceof Level world) {   // the last line drops with the block itself
            popResource(world, pos, new ItemStack(this));
        }
        return left;
    }

    /** A contraption sets its lines down without asking what they lie on, and may have left a support behind; so they look once when all blocks are in place. */
    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState old, boolean moved) {
        if (moved && !level.isClientSide) {
            level.scheduleTick(pos, this, 1);
        }
    }

    @Override
    protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        for (Direction face : faces(state)) {
            if (!holds(level, pos, face)) {
                BlockState left = without(level.getBlockState(pos), face);
                if (!left.is(this)) {
                    level.destroyBlock(pos, true);
                    return;
                }
                level.setBlock(pos, left, Block.UPDATE_ALL);
                popResource(level, pos, new ItemStack(this));
            }
        }
    }

    @Override
    protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED) ? Fluids.WATER.getSource(false) : super.getFluidState(state);
    }

    @Override
    protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
        return !state.getValue(WATERLOGGED);
    }

    // --- Form ----------------------------------------------------------------------------------------

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        VoxelShape shape = Shapes.empty();
        List<Strand> strands = strands(level, pos, state);
        for (Strand strand : strands) {
            Direction face = strand.face();
            double low0 = 8 - width / 2, high0 = 8 + width / 2;
            double[] low = {low0, low0, low0}, high = {high0, high0, high0};
            if (strand.side() != null) {
                stretch(low, high, strand.side(), width / 2, 0);
                stretch(low, high, strand.side().getClockWise(face.getAxis()), 16, 0);
            }
            stretch(low, high, face, height - strand.surface().depth(), -strand.surface().depth());
            shape = Shapes.or(shape, box(low[0], low[1], low[2], high[0], high[1], high[2]));
        }
        if (Joints.nearCrystal(level, family, pos, strands)) {
            for (Joints.Piece piece : Joints.of(level, pos, state)) {
                for (Map.Entry<Direction, Joints.Arm> arm : piece.arms().entrySet()) {
                    if (arm.getValue().gap() != null) {
                        shape = Shapes.or(shape, end(piece.strand(), arm.getKey(), arm.getValue().gap()));
                    }
                }
            }
        }
        return shape.isEmpty() ? box(8 - width / 2, 0, 8 - width / 2, 8 + width / 2, height, 8 + width / 2) : shape;
    }

    /** The end of a line that runs up to a crystal, from its middle on. */
    private VoxelShape end(Strand strand, Direction toward, int gap) {
        double from = 8 - width / 2, to = 8 + width / 2, deep = strand.surface().at(toward);
        double[] low = {from, from, from}, high = {to, to, to};
        if (strand.side() != null) {
            stretch(low, high, strand.side(), width / 2, 0);
        }
        stretch(low, high, toward, from, -gap);
        stretch(low, high, strand.face(), height - deep, -deep);
        return box(low[0], low[1], low[2], high[0], high[1], high[2]);
    }

    /** Sets the extent along one axis: from `far` to `near` sixteenths off the side of the space that `toward` points at. */
    private static void stretch(double[] low, double[] high, Direction toward, double far, double near) {
        int axis = toward.getAxis().ordinal();
        boolean positive = toward.getAxisDirection() == Direction.AxisDirection.POSITIVE;
        low[axis] = positive ? 16 - far : near;
        high[axis] = positive ? 16 - near : far;
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return turned(state, rotation::rotate);
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return turned(state, mirror::mirror);
    }

    /** A contraption turns about any axis, not only upright as `rotate` does. */
    @Override
    public BlockState transform(BlockState state, StructureTransform transform) {
        return turned(state, way -> transform.rotateFacing(transform.mirrorFacing(way)));
    }

    protected BlockState turned(BlockState state, UnaryOperator<Direction> turn) {
        BlockState out = state;
        for (Direction face : Direction.values()) {
            out = out.setValue(FACES.get(turn.apply(face)), state.getValue(FACES.get(face)));
        }
        return out;
    }

    /** Half of a line's width, against `SIDE` of its space: a border, or two back to back for a line exactly between two rows of blocks. */
    public static class Half extends SurfaceLine {
        public static final DirectionProperty FACE = DirectionProperty.create("face");
        public static final DirectionProperty SIDE = DirectionProperty.create("side");
        /** In an inner corner it lies on two walls: also on the one that comes after `FACE`, clockwise about the axis of `SIDE`. */
        public static final BooleanProperty CORNER = BooleanProperty.create("corner");

        public Half(String family, double width, double height, Properties properties) {
            super(family, width, height, properties);
            registerDefaultState(defaultBlockState().setValue(FACE, Direction.DOWN).setValue(SIDE, Direction.NORTH).setValue(CORNER, false));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(FACE, SIDE, CORNER, WATERLOGGED);
        }

        /** The two directions of a state always stand at a right angle; one that does not counts as lying against the next side. */
        @Override
        protected Direction side(BlockState state) {
            Direction side = state.getValue(SIDE);
            Direction face = state.getValue(FACE);
            return side.getAxis() != face.getAxis() ? side : face.getAxis() == Direction.Axis.Y ? Direction.NORTH : Direction.DOWN;
        }

        @Override
        protected List<Direction> faces(BlockState state) {
            Direction face = state.getValue(FACE);
            return state.getValue(CORNER) ? List.of(face, face.getClockWise(side(state).getAxis())) : List.of(face);
        }

        @Override
        protected BlockState without(BlockState state, Direction face) {
            List<Direction> left = faces(state).stream().filter(other -> other != face).toList();
            return left.isEmpty() ? Blocks.AIR.defaultBlockState() : state.setValue(FACE, left.getFirst()).setValue(CORNER, false);
        }

        /** The same line on two faces that meet along `SIDE`, whichever comes first. */
        private BlockState across(BlockState state, Direction one, Direction other) {
            return state.setValue(CORNER, true).setValue(FACE, one.getClockWise(side(state).getAxis()) == other ? one : other);
        }

        /** On the clicked surface, against the side of it nearest to the click; one that is there already goes on round the corner. */
        @Override
        public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
            BlockPos pos = context.getClickedPos();
            Direction face = context.getClickedFace().getOpposite();
            if (!holds(context.getLevel(), pos, face)) {
                return null;
            }
            BlockState there = context.getLevel().getBlockState(pos);
            if (there.is(this)) {
                return across(there, there.getValue(FACE), face);
            }
            Vec3 at = context.getClickLocation().subtract(Vec3.atCenterOf(pos));
            Direction side = face.getAxis() == Direction.Axis.Y ? Direction.getNearest(at.x, 0, at.z) : face.getAxis() == Direction.Axis.X ? Direction.getNearest(0, at.y, at.z) : Direction.getNearest(at.x, at.y, 0);
            return defaultBlockState().setValue(FACE, face).setValue(SIDE, side).setValue(WATERLOGGED, context.getLevel().getFluidState(pos).is(Fluids.WATER));
        }

        @Override
        protected boolean canBeReplaced(BlockState state, BlockPlaceContext context) {
            Direction face = context.getClickedFace().getOpposite();   // of the wall behind this space
            return context.getItemInHand().is(asItem()) && !context.isSecondaryUseActive() && !context.replacingClickedOnBlock() && !state.getValue(CORNER)
                && face.getAxis() != state.getValue(FACE).getAxis() && face.getAxis() != side(state).getAxis() && holds(context.getLevel(), context.getClickedPos(), face);
        }

        @Override
        protected BlockState turned(BlockState state, UnaryOperator<Direction> turn) {
            BlockState out = state.setValue(FACE, turn.apply(state.getValue(FACE))).setValue(SIDE, turn.apply(state.getValue(SIDE)));
            return state.getValue(CORNER) && state.getValue(SIDE).getAxis() != state.getValue(FACE).getAxis() ? across(out, turn.apply(faces(state).getFirst()), turn.apply(faces(state).getLast())) : out;
        }
    }
}
