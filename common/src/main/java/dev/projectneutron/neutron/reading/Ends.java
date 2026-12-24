package dev.projectneutron.neutron.reading;

import dev.projectneutron.neutron.compat.Surroundings;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;

/** Furniture that goes on in its neighbours of the same kind and heading; where it does not, it ends in a frame or a leg of its own. Left and right are as seen by who stands before it. */
public final class Ends {
    public static final BooleanProperty LEFT = BooleanProperty.create("left"), RIGHT = BooleanProperty.create("right");

    private Ends() {}

    public static Direction left(BlockState state) {
        return state.getValue(HorizontalDirectionalBlock.FACING).getClockWise();
    }

    public static boolean goesOn(BlockState state, BlockState other) {
        return other.is(state.getBlock()) && other.getValue(HorizontalDirectionalBlock.FACING) == state.getValue(HorizontalDirectionalBlock.FACING);
    }

    public static boolean endsAt(BlockState state, BlockGetter level, BlockPos pos, Direction way) {
        return !goesOn(state, Surroundings.state(level, pos, pos.relative(way)));
    }

    public static BlockState placed(BlockState state, BlockGetter level, BlockPos pos) {
        Direction left = left(state);
        return state.setValue(LEFT, endsAt(state, level, pos, left)).setValue(RIGHT, endsAt(state, level, pos, left.getOpposite()));
    }

    /** Two beside each other make a pair; a third begins the next. `left` and `right` say on which side one is wanted. */
    public static BlockState paired(BlockState state, BlockGetter level, BlockPos pos, boolean left, boolean right) {
        if (left && alone(state, level, pos, left(state))) {
            return state.setValue(LEFT, false);
        }
        return right && alone(state, level, pos, left(state).getOpposite()) ? state.setValue(RIGHT, false) : state;
    }

    private static boolean alone(BlockState state, BlockGetter level, BlockPos pos, Direction way) {
        BlockState other = Surroundings.state(level, pos, pos.relative(way));
        return goesOn(state, other) && other.getValue(LEFT) && other.getValue(RIGHT);
    }

    /** One of a pair goes on in its neighbour only if that one goes on in it. */
    public static BlockState kept(BlockState state, Direction way, BlockState neighbor) {
        Direction left = left(state);
        if (way == left) {
            return state.setValue(LEFT, !goesOn(state, neighbor) || neighbor.getValue(RIGHT));
        }
        return way == left.getOpposite() ? state.setValue(RIGHT, !goesOn(state, neighbor) || neighbor.getValue(LEFT)) : state;
    }

    public static BlockState updated(BlockState state, Direction way, BlockState neighbor) {
        Direction left = left(state);
        return way == left ? state.setValue(LEFT, !goesOn(state, neighbor)) : way == left.getOpposite() ? state.setValue(RIGHT, !goesOn(state, neighbor)) : state;
    }

    /** What the block makes of its heading alone, with left and right changed over. */
    public static BlockState mirrored(BlockState before, BlockState turned, Mirror mirror) {
        return mirror == Mirror.NONE ? turned : turned.setValue(LEFT, before.getValue(RIGHT)).setValue(RIGHT, before.getValue(LEFT));
    }
}
