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
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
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
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/** Thin crystal line on a dark bed. It stores only which faces of its space it lies on, and falls off those that lose their support. */
public class ConduitBlock extends Block implements LineBlock, SimpleWaterloggedBlock, TransformableBlock {
    /** How brightly the crystal shines: 0 dark, 3 full. */
    public static final IntegerProperty GLOW = IntegerProperty.create("glow", 0, 3);
    public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;
    public static final Map<Direction, BooleanProperty> FACES = PipeBlock.PROPERTY_BY_DIRECTION;
    private static final int[] LIGHT = {0, 3, 6, 10};
    private static final double THICK = 3;

    public ConduitBlock(Properties properties) {
        super(properties.lightLevel(state -> LIGHT[state.getValue(GLOW)]));
        BlockState state = defaultBlockState().setValue(GLOW, 2).setValue(WATERLOGGED, false);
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
        builder.add(GLOW, WATERLOGGED);
    }

    @Override
    public String family() {
        return "crystal_conduit";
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
            Surface surface = Surface.behind(level, pos, face, level.getBlockState(pos.relative(face)));
            out.add(new Strand(face, side(state), surface == null ? Surface.FULL : surface));
        }
        return out;
    }

    // --- Placing and breaking ------------------------------------------------------------------------

    private static BlockState support(LevelReader level, BlockPos pos, Direction face) {
        return level instanceof Level ship ? SubLevelAdapter.getNeighborState(ship, pos, pos.relative(face)) : level.getBlockState(pos.relative(face));
    }

    private static boolean holds(LevelReader level, BlockPos pos, Direction face) {
        return Surface.behind(level, pos, face, support(level, pos, face)) != null;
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

    /** An empty hand changes the light of one piece while its player sneaks. */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!player.isSecondaryUseActive() || !player.getMainHandItem().isEmpty() || !player.mayBuild()) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide) {
            level.setBlock(pos, state.cycle(GLOW), Block.UPDATE_ALL);
            level.playSound(null, pos, SoundEvents.CHISELED_BOOKSHELF_INSERT, SoundSource.BLOCKS, 1, 1.4f);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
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
        for (Strand strand : strands(level, pos, state)) {
            Direction face = strand.face();
            double near = strand.side() == null ? 2 : 8;
            double[] low = {2, 2, 2}, high = {14, 14, 14};
            if (strand.side() != null) {
                stretch(low, high, strand.side(), near, 0);
                stretch(low, high, strand.side().getClockWise(face.getAxis()), 16, 0);
            }
            stretch(low, high, face, THICK - strand.surface().depth(), -strand.surface().depth());
            shape = Shapes.or(shape, box(low[0], low[1], low[2], high[0], high[1], high[2]));
        }
        return shape.isEmpty() ? box(2, 0, 2, 14, THICK, 14) : shape;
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

    /** The 4 pixels wide half of a line that runs exactly between two rows of blocks; `SIDE` is the side of its space it lies against. */
    public static class Half extends ConduitBlock {
        public static final DirectionProperty FACE = DirectionProperty.create("face");
        public static final DirectionProperty SIDE = DirectionProperty.create("side");

        public Half(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(FACE, Direction.DOWN).setValue(SIDE, Direction.NORTH));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(FACE, SIDE, GLOW, WATERLOGGED);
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
            return List.of(state.getValue(FACE));
        }

        @Override
        protected BlockState without(BlockState state, Direction face) {
            return Blocks.AIR.defaultBlockState();
        }

        /** On the clicked surface, against the side of it nearest to the click. */
        @Override
        public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
            BlockPos pos = context.getClickedPos();
            Direction face = context.getClickedFace().getOpposite();
            if (!holds(context.getLevel(), pos, face)) {
                return null;
            }
            Vec3 at = context.getClickLocation().subtract(Vec3.atCenterOf(pos));
            Direction side = face.getAxis() == Direction.Axis.Y ? Direction.getNearest(at.x, 0, at.z) : face.getAxis() == Direction.Axis.X ? Direction.getNearest(0, at.y, at.z) : Direction.getNearest(at.x, at.y, 0);
            return defaultBlockState().setValue(FACE, face).setValue(SIDE, side).setValue(WATERLOGGED, context.getLevel().getFluidState(pos).is(Fluids.WATER));
        }

        @Override
        protected boolean canBeReplaced(BlockState state, BlockPlaceContext context) {
            return false;
        }

        @Override
        protected BlockState turned(BlockState state, UnaryOperator<Direction> turn) {
            return state.setValue(FACE, turn.apply(state.getValue(FACE))).setValue(SIDE, turn.apply(state.getValue(SIDE)));
        }
    }
}
