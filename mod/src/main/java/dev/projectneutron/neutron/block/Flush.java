package dev.projectneutron.neutron.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Tells whether a surface runs on from one block into the next. A large plate ends at every step, so that a stepped hull still reads as steps. */
public final class Flush {
    /** The surface of a slope is made of small steps; half a block lower, as on a slab, is a real one. */
    private static final double LEVEL = 0.8;
    private static final double[] ACROSS = {0.25, 0.75};

    private Flush() {}

    /** Whether the side `face` of the full block at `pos` goes on at the same height in `state`, the block at `other` next to it or diagonally, where the two touch. */
    public static boolean runsOn(BlockGetter level, BlockPos pos, BlockPos other, BlockState state, Direction face) {
        VoxelShape shape = state.getShape(level, other);
        if (shape.isEmpty()) {
            return false;
        }
        Direction.Axis out = face.getAxis(), a = Direction.Axis.values()[(out.ordinal() + 1) % 3], b = Direction.Axis.values()[(out.ordinal() + 2) % 3];
        BlockPos way = other.subtract(pos);
        for (double u : touching(way.get(a))) {
            for (double v : touching(way.get(b))) {
                double height = face.getAxisDirection() == Direction.AxisDirection.POSITIVE ? shape.max(out, u, v) : 1 - shape.min(out, u, v);
                if (height >= LEVEL && height <= 1) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Where to look across the other block: close to the common edge, or in both halves along it. */
    private static double[] touching(int way) {
        return way > 0 ? new double[] {0.02} : way < 0 ? new double[] {0.98} : ACROSS;
    }
}
