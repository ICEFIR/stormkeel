package dev.projectneutron.neutron.block;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;

import java.util.function.UnaryOperator;

/**
 * One of the sixteen blocks of a brass cog let into forged steel, four wide and four high. `PART` counts from the upper left, row by row, as
 * seen from the side it faces. A block set beside another part goes on with the picture.
 */
public class CogCrestBlock extends DirectionalBlock {
    public static final int SIDE = 4;
    public static final IntegerProperty PART = IntegerProperty.create("part", 0, SIDE * SIDE - 1);
    private static final MapCodec<CogCrestBlock> CODEC = simpleCodec(CogCrestBlock::new);

    CogCrestBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(PART, 0));
    }

    @Override
    protected MapCodec<CogCrestBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, PART);
    }

    /** Where the head of the picture points; its model is never turned, so on a floor that is north and on a ceiling south. */
    private static Direction up(Direction facing) {
        return facing == Direction.UP ? Direction.NORTH : facing == Direction.DOWN ? Direction.SOUTH : Direction.UP;
    }

    private static Direction right(Direction facing) {
        return facing.getAxis().isHorizontal() ? facing.getCounterClockWise() : Direction.EAST;
    }

    /** Where a part lies from the middle of its cog, in half blocks. */
    public static Vec3i fromMiddle(Direction facing, int part) {
        return Vec3i.ZERO.relative(right(facing), 2 * (part % SIDE) - SIDE + 1).relative(up(facing), SIDE - 1 - 2 * (part / SIDE));
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction facing = context.getClickedFace();
        BlockState state = defaultBlockState().setValue(FACING, facing);
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        for (Direction way : new Direction[] {right(facing).getOpposite(), up(facing), right(facing), up(facing).getOpposite()}) {
            BlockState there = SubLevelAdapter.getNeighborState(level, pos, pos.relative(way));
            if (!there.is(this) || there.getValue(FACING) != facing) {
                continue;
            }
            int column = there.getValue(PART) % SIDE - along(way, right(facing)), row = there.getValue(PART) / SIDE + along(way, up(facing));
            if (column >= 0 && column < SIDE && row >= 0 && row < SIDE) {
                return state.setValue(PART, row * SIDE + column);
            }
        }
        return state;
    }

    private static int along(Direction way, Direction axis) {
        return way == axis ? 1 : way == axis.getOpposite() ? -1 : 0;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        return ByHand.cycle(state, PART, level, pos, player, SoundEvents.CHISELED_BOOKSHELF_INSERT, 1, 0.7f);
    }

    /** On a floor or a ceiling the model keeps its head, so there the parts change places instead. */
    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        BlockState out = state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
        if (state.getValue(FACING).getAxis().isHorizontal()) {
            return out;
        }
        Direction facing = state.getValue(FACING);
        int column = state.getValue(PART) % SIDE, row = state.getValue(PART) / SIDE;
        return out.setValue(PART, moved(facing, 2 * column - SIDE + 1, SIDE - 1 - 2 * row, rotation::rotate));
    }

    /** A cog looks the same from both sides, so a mirrored one stays whole when its columns change places. */
    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        Direction facing = state.getValue(FACING), now = mirror.mirror(facing);
        int column = state.getValue(PART) % SIDE, row = state.getValue(PART) / SIDE;
        int x = 2 * column - SIDE + 1, y = SIDE - 1 - 2 * row;
        if (facing.getAxis().isHorizontal()) {
            boolean flipped = mirror.mirror(right(facing)) != right(now);
            return state.setValue(FACING, now).setValue(PART, part(flipped ? -x : x, y));
        }
        return state.setValue(PART, moved(facing, x, y, mirror::mirror));
    }

    /** The part at a place `x` right and `y` up of the middle, in half blocks, after its ways have been turned. */
    private static int moved(Direction facing, int x, int y, UnaryOperator<Direction> turn) {
        Direction right = right(facing), up = up(facing), a = turn.apply(right), b = turn.apply(up);
        return part(x * along(a, right) + y * along(b, right), x * along(a, up) + y * along(b, up));
    }

    private static int part(int x, int y) {
        return (SIDE - 1 - y) / 2 * SIDE + (x + SIDE - 1) / 2;
    }
}
