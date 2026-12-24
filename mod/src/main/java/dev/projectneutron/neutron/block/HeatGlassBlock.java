package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.TransparentBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.FluidState;
import org.jetbrains.annotations.Nullable;

/**
 * Thick amber glass before a forge, in panes of up to four by four blocks with an iron bar where two of them meet. A whole block, the same
 * from both sides; `AXIS` is the way one looks through it.
 *
 * Each block keeps on which sides its pane goes on. Whoever places or breaks one by hand sets that anew for the row and the column it is in:
 * they are cut into as few panes as will do, as even as can be. Anything else, such as a ship or a structure, keeps what it was built with.
 */
public class HeatGlassBlock extends TransparentBlock {
    public static final EnumProperty<Direction.Axis> AXIS = BlockStateProperties.HORIZONTAL_AXIS;
    /** Whether the pane goes on to that side; left is where x, or z, grows smaller. */
    public static final BooleanProperty LEFT = BooleanProperty.create("left"), RIGHT = BooleanProperty.create("right"), UP = BlockStateProperties.UP, DOWN = BlockStateProperties.DOWN;
    /** The part of a gleam that crosses this block, or 0: how many blocks it is from the pane's upper left corner, counted along both sides. */
    public static final IntegerProperty GLEAM = IntegerProperty.create("gleam", 0, 3);
    public static final int PANE = 4;
    /** So far a row is followed each way. No window is wider, and a wall of glass must not make one click slow. */
    static final int REACH = 32;

    HeatGlassBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(AXIS, Direction.Axis.Z).setValue(LEFT, false).setValue(RIGHT, false).setValue(UP, false).setValue(DOWN, false).setValue(GLEAM, 0));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(AXIS, LEFT, RIGHT, UP, DOWN, GLEAM);
    }

    /** The way to the right along a window that one looks through along this axis. */
    public static Direction right(Direction.Axis axis) {
        return axis == Direction.Axis.Z ? Direction.EAST : Direction.SOUTH;
    }

    /** The property for a side, or nothing for the front and the back. */
    static @Nullable BooleanProperty goesOn(Direction.Axis axis, Direction side) {
        return side == Direction.UP ? UP : side == Direction.DOWN ? DOWN : side == right(axis) ? RIGHT : side == right(axis).getOpposite() ? LEFT : null;
    }

    private boolean joins(BlockState state, BlockState other) {
        return other.is(this) && other.getValue(AXIS) == state.getValue(AXIS);
    }

    /** Stands across the way one looks, or in the same wall as the glass it is put against. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction face = context.getClickedFace();
        BlockState on = SubLevelAdapter.getNeighborState(context.getLevel(), context.getClickedPos(), context.getClickedPos().relative(face.getOpposite()));
        Direction.Axis axis = on.getBlock() instanceof HeatGlassBlock && face.getAxis() != on.getValue(AXIS) ? on.getValue(AXIS) : context.getHorizontalDirection().getAxis();
        return defaultBlockState().setValue(AXIS, axis);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        arrange(level, pos, state);
    }

    @Override
    public boolean onDestroyedByPlayer(BlockState state, Level level, BlockPos pos, Player player, boolean willHarvest, FluidState fluid) {
        boolean gone = super.onDestroyedByPlayer(state, level, pos, player, willHarvest, fluid);
        if (gone) {
            for (Direction side : Direction.values()) {
                BlockPos beside = pos.relative(side);
                BlockState other = SubLevelAdapter.getNeighborState(level, pos, beside);
                if (side.getAxis() != state.getValue(AXIS) && joins(state, other)) {
                    arrange(level, beside, other);
                }
            }
        }
        return gone;
    }

    /**
     * What the client draws: a pane whose neighbour is gone, as after a blast, ends there. The state itself keeps what was built, so that a
     * window may be put together in any order, block after block.
     */
    public static BlockState shown(BlockGetter level, BlockPos pos, BlockState state) {
        BlockState out = state;
        for (Direction side : Direction.values()) {
            BooleanProperty on = goesOn(state.getValue(AXIS), side);
            if (on != null && state.getValue(on) && !((HeatGlassBlock) state.getBlock()).joins(state, SubLevelAdapter.getNeighborState(level, pos, pos.relative(side)))) {
                out = out.setValue(on, false);
            }
        }
        return out;
    }

    /** Where a block lies in its row or column of glass: its number from the start, and the length. */
    record Place(int at, int length) {
        /** The first block of a pane, when the length is cut into as few panes of at most four as will do; the longer ones come first. */
        private static int start(int pane, int length) {
            int panes = (length + PANE - 1) / PANE;
            return (pane * length + panes - 1) / panes;
        }

        int pane() {
            int pane = 0;
            while (start(pane + 1, length) <= at) {
                pane++;
            }
            return pane;
        }

        /** Its number within the pane. */
        int inside() {
            return at - start(pane(), length);
        }

        boolean first() {
            return inside() == 0;
        }

        boolean last() {
            return at + 1 == start(pane() + 1, length);
        }
    }

    /** All glass in line with a block, from the end that lies against `way`. */
    private List<BlockPos> line(Level level, BlockPos pos, BlockState state, Direction way) {
        List<BlockPos> line = new ArrayList<>(List.of(pos));
        for (Direction side : new Direction[] {way.getOpposite(), way}) {
            BlockPos last = pos;
            for (int i = 0; i < REACH; i++) {
                BlockPos next = last.relative(side);
                if (!joins(state, SubLevelAdapter.getNeighborState(level, last, next))) {
                    break;
                }
                line.add(side == way ? line.size() : 0, next);
                last = next;
            }
        }
        return line;
    }

    private Place place(Level level, BlockPos pos, BlockState state, Direction way) {
        List<BlockPos> line = line(level, pos, state, way);
        return new Place(line.indexOf(pos), line.size());
    }

    /** Cuts the row and the column of a block into panes. */
    private void arrange(Level level, BlockPos pos, BlockState state) {
        if (level.isClientSide) {
            return;
        }
        Direction right = right(state.getValue(AXIS));
        Set<BlockPos> changed = new LinkedHashSet<>(line(level, pos, state, right));
        changed.addAll(line(level, pos, state, Direction.DOWN));
        for (BlockPos at : changed) {
            BlockState old = SubLevelAdapter.getNeighborState(level, pos, at);
            BlockState now = arranged(old, place(level, at, old, right), place(level, at, old, Direction.DOWN));
            if (now != old) {
                level.setBlock(at, now, Block.UPDATE_CLIENTS);
            }
        }
    }

    static BlockState arranged(BlockState state, Place along, Place down) {
        int gleam = along.inside() + down.inside(), pane = along.pane(), row = down.pane();
        boolean shines = (3 * pane + 5 * row + pane * row) % 4 == 0 && gleam < PANE;
        return state.setValue(LEFT, !along.first()).setValue(RIGHT, !along.last()).setValue(UP, !down.first()).setValue(DOWN, !down.last()).setValue(GLEAM, shines ? gleam : 0);
    }

    /** Between two blocks of one wall there is nothing to see. */
    @Override
    protected boolean skipRendering(BlockState state, BlockState other, Direction side) {
        return side.getAxis() != state.getValue(AXIS) && joins(state, other);
    }

    @Override
    protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
        return true;
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return moved(state, rotation::rotate);
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return moved(state, mirror::mirror);
    }

    private static BlockState moved(BlockState state, UnaryOperator<Direction> turn) {
        Direction right = turn.apply(right(state.getValue(AXIS)));
        Direction.Axis axis = right.getAxis() == Direction.Axis.X ? Direction.Axis.Z : Direction.Axis.X;
        BlockState out = state.setValue(AXIS, axis);
        return right == right(axis) ? out : out.setValue(LEFT, state.getValue(RIGHT)).setValue(RIGHT, state.getValue(LEFT)).setValue(GLEAM, 0);
    }
}
