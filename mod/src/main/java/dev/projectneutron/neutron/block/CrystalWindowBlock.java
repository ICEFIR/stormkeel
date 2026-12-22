package dev.projectneutron.neutron.block;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;

/**
 * Crystal behind a frame that finds its own edges: blocks side by side, facing the same way, show one window of any size.
 *
 * `up`, `right`, `down` and `left`, as seen from the front, say where the window runs on.
 */
public class CrystalWindowBlock extends HorizontalDirectionalBlock {
    public static final BooleanProperty UP = BooleanProperty.create("up");
    public static final BooleanProperty RIGHT = BooleanProperty.create("right");
    public static final BooleanProperty DOWN = BooleanProperty.create("down");
    public static final BooleanProperty LEFT = BooleanProperty.create("left");
    private static final MapCodec<CrystalWindowBlock> CODEC = simpleCodec(CrystalWindowBlock::new);

    CrystalWindowBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(UP, false).setValue(RIGHT, false).setValue(DOWN, false).setValue(LEFT, false));
    }

    @Override
    protected MapCodec<CrystalWindowBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, UP, RIGHT, DOWN, LEFT);
    }

    /** Faces the player, or the same way as the window it is added to. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockPos pos = context.getClickedPos();
        BlockState clicked = SubLevelAdapter.getNeighborState(context.getLevel(), pos, pos.relative(context.getClickedFace().getOpposite()));
        Direction facing = clicked.is(this) && clicked.getValue(FACING).getAxis() != context.getClickedFace().getAxis() ? clicked.getValue(FACING) : context.getHorizontalDirection().getOpposite();
        BlockState state = defaultBlockState().setValue(FACING, facing);
        for (Direction side : Direction.values()) {
            state = joined(state, side, SubLevelAdapter.getNeighborState(context.getLevel(), pos, pos.relative(side)));
        }
        return state;
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        return joined(state, direction, level instanceof Level ship ? SubLevelAdapter.getNeighborState(ship, pos, neighborPos) : neighbor);
    }

    private BlockState joined(BlockState state, Direction side, BlockState neighbor) {
        Direction facing = state.getValue(FACING);
        if (side.getAxis() == facing.getAxis()) {
            return state;
        }
        BooleanProperty opening = side == Direction.UP ? UP : side == Direction.DOWN ? DOWN : side == facing.getClockWise() ? LEFT : RIGHT;
        return state.setValue(opening, neighbor.is(this) && neighbor.getValue(FACING) == facing);
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    /** A mirror also swaps the left and the right of the picture. */
    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return mirror == Mirror.NONE ? state
            : state.setValue(FACING, mirror.mirror(state.getValue(FACING))).setValue(LEFT, state.getValue(RIGHT)).setValue(RIGHT, state.getValue(LEFT));
    }
}
