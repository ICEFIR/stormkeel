package dev.projectneutron.neutron.reading;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.SupportType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/** A small crystal that gives a soft light to read by, on a stand of its own or on a wall. */
public final class ReadingLampBlock extends HorizontalDirectionalBlock {
    /** On the wall behind it, away from which it faces. */
    public static final BooleanProperty WALL = BooleanProperty.create("wall");
    /** Which end of the shelf behind it has the pillar that it hangs on. */
    public static final EnumProperty<Aside> ASIDE = EnumProperty.create("aside", Aside.class);
    static final int LIGHT = 14;
    private static final VoxelShape STAND = Shapes.or(box(4, 0, 4, 12, 2, 12), box(7, 2, 7, 9, 11, 9), box(3.5, 11, 3.5, 12.5, 13, 12.5), box(6, 13, 6, 10, 23.5, 10));
    private static final Map<Direction, VoxelShape> HELD = Map.of(
        Direction.NORTH, box(5.5, 4, 10, 10.5, 14.5, 16), Direction.SOUTH, box(5.5, 4, 0, 10.5, 14.5, 6), Direction.WEST, box(10, 4, 5.5, 16, 14.5, 10.5), Direction.EAST, box(0, 4, 5.5, 6, 14.5, 10.5));

    ReadingLampBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(WALL, false).setValue(ASIDE, Aside.MIDDLE));
    }

    @Override
    protected MapCodec<ReadingLampBlock> codec() {
        return simpleCodec(ReadingLampBlock::new);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, WALL, ASIDE);
    }

    private static Direction held(BlockState state) {
        return state.getValue(WALL) ? state.getValue(FACING).getOpposite() : Direction.DOWN;
    }

    /** On the wall that is clicked, else on the floor. */
    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState standing = defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
        Direction side = context.getClickedFace();
        return Stream.of(side.getAxis().isHorizontal() ? defaultBlockState().setValue(FACING, side).setValue(WALL, true) : standing, standing)
            .map(state -> fitted(state, SubLevelAdapter.getNeighborState(context.getLevel(), context.getClickedPos(), context.getClickedPos().relative(held(state)))))
            .filter(state -> state.canSurvive(context.getLevel(), context.getClickedPos())).findFirst().orElse(null);
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        Direction way = held(state);
        BlockPos holder = pos.relative(way);
        BlockState behind = SubLevelAdapter.getNeighborState(level, pos, holder);
        return behind.isFaceSturdy(level, holder, way.getOpposite(), SupportType.CENTER) || fitted(state, behind).getValue(ASIDE) != Aside.MIDDLE;
    }

    /** On the front of a shelf it goes to a pillar, never before the books. */
    private static BlockState fitted(BlockState state, BlockState behind) {
        boolean shelf = state.getValue(WALL) && behind.getBlock() instanceof FaeBookshelfBlock && behind.getValue(FACING) == state.getValue(FACING);
        return state.setValue(ASIDE, shelf && behind.getValue(Ends.LEFT) ? Aside.LEFT : shelf && behind.getValue(Ends.RIGHT) ? Aside.RIGHT : Aside.MIDDLE);
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        return direction != held(state) ? state : state.canSurvive(level, pos) ? fitted(state, neighbor) : Blocks.AIR.defaultBlockState();
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (!state.getValue(WALL)) {
            return STAND;
        }
        Direction front = state.getValue(FACING);
        VoxelShape held = HELD.get(front);
        if (state.getValue(ASIDE) == Aside.MIDDLE) {
            return held;
        }
        Direction way = state.getValue(ASIDE) == Aside.LEFT ? front.getClockWise() : front.getCounterClockWise();
        double back = FaeBookshelfBlock.FRONT / 16;
        return held.move(way.getStepX() / 2.0 - front.getStepX() * back, 0, way.getStepZ() / 2.0 - front.getStepZ() * back);
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        Aside aside = state.getValue(ASIDE);
        BlockState turned = super.mirror(state, mirror);
        return mirror == Mirror.NONE || aside == Aside.MIDDLE ? turned : turned.setValue(ASIDE, aside == Aside.LEFT ? Aside.RIGHT : Aside.LEFT);
    }

    /** Where a lamp on a wall hangs, as seen by who stands before it. */
    public enum Aside implements StringRepresentable {
        MIDDLE, LEFT, RIGHT;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }
}
