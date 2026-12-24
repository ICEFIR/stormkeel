package dev.projectneutron.neutron.block;

import com.mojang.serialization.MapCodec;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * Eight-sided clock on a wall. It shows the time it was set to: an empty hand moves it on by a quarter of an hour, sneaking by an hour.
 *
 * Twelve o'clock is up, or north on a clock that a bearing has laid down. A clock rolled about its own middle is stored as the
 * same picture with other hands: a quarter turn to the right adds three hours and one quarter.
 */
public class ClockFaceBlock extends OrnamentBlock {
    public static final DirectionProperty FACING = BlockStateProperties.FACING;
    public static final IntegerProperty HOUR = IntegerProperty.create("hour", 0, 11);
    /** Quarters past the hour. */
    public static final IntegerProperty QUARTER = IntegerProperty.create("quarter", 0, 3);
    private static final MapCodec<ClockFaceBlock> CODEC = simpleCodec(ClockFaceBlock::new);

    ClockFaceBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(HOUR, 0).setValue(QUARTER, 0));
    }

    @Override
    protected MapCodec<? extends ClockFaceBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(FACING, HOUR, QUARTER);
    }

    /** Where twelve o'clock is on a clock that looks this way. */
    static Direction top(Direction facing) {
        return facing.getAxis() == Direction.Axis.Y ? Direction.NORTH : Direction.UP;
    }

    /** Where three o'clock is, on the right of whoever looks at the clock. */
    static Direction right(Direction facing) {
        return Direction.getNearest(Vec3.atLowerCornerOf(top(facing).getNormal().cross(facing.getNormal())));
    }

    /** Looks away from the wall it is put on, elsewhere at the player. */
    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction face = context.getClickedFace();
        return defaultBlockState()
            .setValue(FACING, face.getAxis().isHorizontal() ? face : context.getHorizontalDirection().getOpposite())
            .setValue(WATERLOGGED, inWater(context.getLevel(), context.getClickedPos()));
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!player.getMainHandItem().isEmpty() || !player.mayBuild()) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide) {
            boolean hour = player.isSecondaryUseActive() || state.getValue(QUARTER) == 3;
            BlockState next = player.isSecondaryUseActive() ? state : state.cycle(QUARTER);
            set(level, pos, hour ? next.cycle(HOUR) : next);
            level.playSound(null, pos, SoundEvents.COMPARATOR_CLICK, SoundSource.BLOCKS, 0.4f, 0.8f);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /** Shows the time of `state`, which stands at `pos`. */
    void set(Level level, BlockPos pos, BlockState state) {
        level.setBlock(pos, state, UPDATE_ALL);
    }

    @Override
    boolean belongsTo(Level level, BlockPos pos, BlockState state, Direction way) {
        return way == state.getValue(FACING).getOpposite();
    }

    /** The clock keeps its time under a mirror; its picture is never drawn mirrored. */
    @Override
    BlockState turned(BlockState state, UnaryOperator<Direction> turn) {
        Direction from = state.getValue(FACING);
        Direction facing = turn.apply(from);
        Direction head = turn.apply(top(from));
        int rolled = head == top(facing) ? 0 : head == right(facing) ? 1 : head == top(facing).getOpposite() ? 2 : 3;
        return state.setValue(FACING, facing).setValue(HOUR, (state.getValue(HOUR) + 3 * rolled) % 12).setValue(QUARTER, (state.getValue(QUARTER) + rolled) % 4);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return against(state.getValue(FACING), 1, 1, 15, 15, 3);
    }

    /** A box on the wall behind a clock, from (`left`, `low`) to (`right`, `high`) as one looks at it, in sixteenths. */
    static VoxelShape against(Direction facing, double left, double low, double right, double high, double thick) {
        double[] from = new double[3], to = new double[3];
        span(from, to, right(facing), left, right);
        span(from, to, top(facing), low, high);
        span(from, to, facing, 0, thick);
        return box(from[0], from[1], from[2], to[0], to[1], to[2]);
    }

    private static void span(double[] from, double[] to, Direction way, double near, double far) {
        boolean ahead = way.getAxisDirection() == Direction.AxisDirection.POSITIVE;
        from[way.getAxis().ordinal()] = ahead ? near : 16 - far;
        to[way.getAxis().ordinal()] = ahead ? far : 16 - near;
    }
}
