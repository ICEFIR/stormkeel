package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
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
 * Each block keeps on which sides its pane goes on. Whoever places or breaks one by hand sets that anew for the whole opening; see
 * `ForgeWindow`. Anything else, such as a ship or a structure, keeps what it was built with.
 */
public class HeatGlassBlock extends TransparentBlock {
    public static final EnumProperty<Direction.Axis> AXIS = BlockStateProperties.HORIZONTAL_AXIS;
    /** Whether the pane goes on to that side; left is where x, or z, grows smaller. */
    public static final BooleanProperty LEFT = BooleanProperty.create("left"), RIGHT = BooleanProperty.create("right"), UP = BlockStateProperties.UP, DOWN = BlockStateProperties.DOWN;
    /** The part of a gleam that crosses this block, or 0: how many blocks it is from the pane's upper left corner, counted along both sides. */
    public static final IntegerProperty GLEAM = IntegerProperty.create("gleam", 0, 3);
    /** Whether left and right have changed places since the gleam was laid, as on a ship that turned round; the picture then lies the other way round. */
    public static final BooleanProperty TURNED = BooleanProperty.create("turned");

    HeatGlassBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(AXIS, Direction.Axis.Z).setValue(LEFT, false).setValue(RIGHT, false).setValue(UP, false).setValue(DOWN, false).setValue(GLEAM, 0).setValue(TURNED, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(AXIS, LEFT, RIGHT, UP, DOWN, GLEAM, TURNED);
    }

    /** The way to the right along a window that one looks through along this axis. */
    public static Direction right(Direction.Axis axis) {
        return axis == Direction.Axis.Z ? Direction.EAST : Direction.SOUTH;
    }

    /** The property for a side, or nothing for the front and the back. */
    static @Nullable BooleanProperty goesOn(Direction.Axis axis, Direction side) {
        return side == Direction.UP ? UP : side == Direction.DOWN ? DOWN : side == right(axis) ? RIGHT : side == right(axis).getOpposite() ? LEFT : null;
    }

    static BlockState with(BlockState state, ForgeWindow.Pane pane) {
        return state.setValue(LEFT, pane.left()).setValue(RIGHT, pane.right()).setValue(UP, pane.up()).setValue(DOWN, pane.down()).setValue(GLEAM, pane.gleam()).setValue(TURNED, false);
    }

    private boolean joins(BlockState state, BlockState other) {
        return other.is(this) && other.getValue(AXIS) == state.getValue(AXIS);
    }

    /** Stands across the way one looks, or in the same wall as the glass it is put against; nowhere if the opening would become too large. */
    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction face = context.getClickedFace();
        BlockPos pos = context.getClickedPos();
        BlockState on = SubLevelAdapter.getNeighborState(context.getLevel(), pos, pos.relative(face.getOpposite()));
        Direction.Axis axis = on.getBlock() instanceof HeatGlassBlock && face.getAxis() != on.getValue(AXIS) ? on.getValue(AXIS) : context.getHorizontalDirection().getAxis();
        BlockState state = defaultBlockState().setValue(AXIS, axis);
        return ForgeWindow.fits(context.getLevel(), pos, state) ? state : null;
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!level.isClientSide) {
            ForgeWindow.placed(level, pos, state);
        }
    }

    @Override
    public boolean onDestroyedByPlayer(BlockState state, Level level, BlockPos pos, Player player, boolean willHarvest, FluidState fluid) {
        boolean gone = super.onDestroyedByPlayer(state, level, pos, player, willHarvest, fluid);
        if (gone && !level.isClientSide) {
            ForgeWindow.broken(level, pos, state);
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
        return right == right(axis) ? out : out.setValue(LEFT, state.getValue(RIGHT)).setValue(RIGHT, state.getValue(LEFT)).cycle(TURNED);
    }
}
