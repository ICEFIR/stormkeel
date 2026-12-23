package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.block.WindowGlass;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.PipeBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What a thin pane of `WindowGlass` shows. Its arms reach from the middle of the block to its sides, so a tile of a whole block does not fit: the
 * window may end in the middle, and one arm may go on up while the other does not. Each side of the pane is therefore put together from upright
 * strips, apart for the upper and the lower half, and each strip shows the columns of a joined tile that have the right edge.
 *
 * Panes join only panes: a block or slope of the same glass stands half a block before or behind them. Nothing looks further than one block.
 */
record ThinWindow(Function<BlockPos, BlockState> blocks, BlockPos pos) {
    static final int EDGE = 3;   // pixels from the end of a window to its clear part

    /**
     * An upright strip on the side `face`, seen from outside: from `left` to `right` and from `top` to `bottom` in pixels of the block. It shows the
     * tile `joined` from its column `column` on; `whole` says that it lies where that tile has it, so that a long glint may run through.
     */
    record Strip(Direction face, int left, int right, int top, int bottom, int joined, int column, boolean whole) {}

    private boolean pane(BlockPos at) {
        return blocks.apply(at).getBlock() instanceof WindowGlass.Pane;
    }

    boolean arm(BlockPos at, Direction way) {
        return pane(at) && blocks.apply(at).getValue(PipeBlock.PROPERTY_BY_DIRECTION.get(way));
    }

    boolean arm(Direction way) {
        return arm(pos, way);
    }

    /** Whether the window goes on above or below an arm. */
    boolean on(Direction arm, Direction height) {
        return arm(pos.relative(height), arm);
    }

    boolean lone() {
        return Direction.Plane.HORIZONTAL.stream().noneMatch(this::arm);
    }

    /** Whether the pane ends in this block, and shows a narrow end to the side `way`. */
    boolean ends(Direction way) {
        return ends(pos, way);
    }

    private boolean ends(BlockPos at, Direction way) {
        return Direction.Plane.HORIZONTAL.stream().allMatch(arm -> arm(at, arm) == (arm == way.getOpposite()));
    }

    /** A part of the narrow side above or below, in pixels of the block. */
    record Cap(int x0, int z0, int x1, int z1) {}

    /** The narrow sides above or below where the window ends: those of the arms that do not go on there, and the middle unless a pane stands there; it runs through where a higher pane crosses. */
    List<Cap> caps(Direction height) {
        List<Cap> out = new ArrayList<>();
        boolean through = arm(Direction.NORTH) && arm(Direction.SOUTH) && !on(Direction.NORTH, height) && !on(Direction.SOUTH, height)
            || arm(Direction.EAST) && arm(Direction.WEST) && !on(Direction.EAST, height) && !on(Direction.WEST, height);
        if (through || !pane(pos.relative(height))) {
            out.add(new Cap(7, 7, 9, 9));
        }
        for (Direction arm : Direction.Plane.HORIZONTAL) {
            if (arm(arm) && !on(arm, height)) {
                int x = arm.getStepX(), z = arm.getStepZ();
                out.add(new Cap(x > 0 ? 9 : x < 0 ? 0 : 7, z > 0 ? 9 : z < 0 ? 0 : 7, x < 0 ? 7 : x > 0 ? 16 : 9, z < 0 ? 7 : z > 0 ? 16 : 9));
            }
        }
        return out;
    }

    /** The neighbours of an arm's glass on one side: the middle goes on, for the end there has strips of its own. */
    private int joined(Direction face, Direction arm) {
        BlockPos next = pos.relative(arm);
        boolean out = arm(next, arm.getOpposite()), right = arm == JoinedBlocks.Joined.right(face);
        int set = right ? JoinedBlocks.LEFT | (out ? JoinedBlocks.RIGHT : 0) : JoinedBlocks.RIGHT | (out ? JoinedBlocks.LEFT : 0);
        for (Direction height : Direction.Plane.VERTICAL) {
            if (on(arm, height)) {
                boolean up = height == Direction.UP;
                set |= up ? JoinedBlocks.UP | (right ? JoinedBlocks.UP_LEFT : JoinedBlocks.UP_RIGHT) : JoinedBlocks.DOWN | (right ? JoinedBlocks.DOWN_LEFT : JoinedBlocks.DOWN_RIGHT);
                if (out && arm(next.relative(height), arm.getOpposite())) {
                    set |= up ? (right ? JoinedBlocks.UP_RIGHT : JoinedBlocks.UP_LEFT) : right ? JoinedBlocks.DOWN_RIGHT : JoinedBlocks.DOWN_LEFT;
                }
            }
        }
        return set;
    }

    /** All upright glass of this block, apart from the narrow ends. */
    List<Strip> strips() {
        List<Strip> out = new ArrayList<>();
        for (Direction face : Direction.Plane.HORIZONTAL) {
            Direction right = JoinedBlocks.Joined.right(face);
            for (Direction arm : List.of(right, right.getOpposite())) {
                if (!arm(arm)) {
                    continue;
                }
                for (Direction height : Direction.Plane.VERTICAL) {
                    side(face, arm, height, out);
                }
            }
        }
        return out;
    }

    /** One side of an arm, in the upper or lower half. Distances run from the middle of the block along the arm. */
    private void side(Direction face, Direction arm, Direction height, List<Strip> out) {
        Direction other = arm.getOpposite();
        int joined = joined(face, arm), from = 0;
        if (arm(face) && !arm(other)) {
            from = 1;   // an inner corner; but where both arms go on, the glass runs through behind the third
        } else if (arm(other)) {
            if (turnsIn(other, height)) {   // here the window ends above or below this arm, and at the middle of the next block it goes on up or down with the other
                from = 1;
                Direction right = JoinedBlocks.Joined.right(face);
                int gone = height == Direction.UP ? arm == right ? JoinedBlocks.UP_RIGHT : JoinedBlocks.UP_LEFT : arm == right ? JoinedBlocks.DOWN_RIGHT : JoinedBlocks.DOWN_LEFT;
                strip(face, arm, height, 1 - EDGE, 1, 255 & ~gone, 16 - EDGE, false, out);
            } else if (turnsIn(arm, height)) {
                from = EDGE - 1;
            }
        } else if (arm(face.getOpposite())) {
            from = -1;   // an outer corner
        } else {
            from = EDGE - 1;
            boolean right = arm == JoinedBlocks.Joined.right(face);
            int near = right ? JoinedBlocks.LEFT | JoinedBlocks.UP_LEFT | JoinedBlocks.DOWN_LEFT : JoinedBlocks.RIGHT | JoinedBlocks.UP_RIGHT | JoinedBlocks.DOWN_RIGHT;
            strip(face, arm, height, -1, EDGE - 1, joined & ~near, 0, false, out);
        }
        strip(face, arm, height, from, 8, joined, 8 + from, true, out);
    }

    /** Whether, of two arms in one line, only this one goes on up or down, to a pane that ends there. */
    private boolean turnsIn(Direction arm, Direction height) {
        return arm(arm.getOpposite()) && ends(pos.relative(height), arm.getOpposite());
    }

    /** From one distance along the arm to another; `column` counts along the arm too. */
    private void strip(Direction face, Direction arm, Direction height, int from, int to, int joined, int column, boolean whole, List<Strip> out) {
        boolean right = arm == JoinedBlocks.Joined.right(face), up = height == Direction.UP;
        out.add(new Strip(face, right ? 8 + from : 8 - to, right ? 8 + to : 8 - from, up ? 0 : 8, up ? 8 : 16, joined, right ? column : 16 - column - (to - from), whole));
    }
}
