package dev.projectneutron.neutron.block.line;

import dev.projectneutron.neutron.block.EvenSlopeBlock;
import dev.projectneutron.neutron.block.SlopeBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * How far below a face of an empty space its support really lies, in sixteenths: 0 for a full block, 8 for a slab, and
 * running from one edge to the other over a slope. `tilt` is what is added towards `deeper`.
 */
public record Surface(int depth, @Nullable Direction deeper, int tilt) {
    public static final Surface FULL = new Surface(0, null, 0);

    /** Depth in the middle of the edge towards `side`. */
    public int at(Direction side) {
        return side == deeper ? depth + tilt : deeper != null && side == deeper.getOpposite() ? depth - tilt : depth;
    }

    /** The support behind `face` of the space at `pos`, or nothing if there is none in the middle of that face. */
    public static @Nullable Surface behind(BlockGetter level, BlockPos pos, Direction face, BlockState support) {
        if (support.is(Blocks.PISTON_HEAD) || support.is(Blocks.MOVING_PISTON)) {   // no line hangs on to what is being pushed
            return null;
        }
        if (support.getBlock() instanceof SlopeBlock slope) {
            Direction back = support.getValue(SlopeBlock.FACING);
            boolean upper = support.getValue(SlopeBlock.HALF) == DoubleBlockHalf.UPPER;
            if (slope.pitch() == SlopeBlock.Pitch.STEEP && face == back) {
                return new Surface(upper ? 12 : 4, Direction.UP, 4);
            }
            if (slope.pitch() == SlopeBlock.Pitch.SHALLOW && face == Direction.DOWN) {
                return new Surface(upper ? 4 : 12, back.getOpposite(), 4);
            }
        }
        if (support.getBlock() instanceof EvenSlopeBlock && !Block.isFaceFull(support.getOcclusionShape(level, pos.relative(face)), face.getOpposite())) {
            return null;   // a line lies on its two full sides only
        }
        VoxelShape shape = support.getBlockSupportShape(level, pos.relative(face));
        if (shape.isEmpty()) {
            return null;
        }
        boolean outward = face.getAxisDirection() == Direction.AxisDirection.POSITIVE;
        double reach = outward ? shape.min(face.getAxis(), 0.5, 0.5) : 1 - shape.max(face.getAxis(), 0.5, 0.5);
        return reach < 0 || reach >= 1 ? null : new Surface((int) Math.round(16 * reach), null, 0);
    }
}
