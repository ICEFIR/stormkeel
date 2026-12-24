package dev.projectneutron.neutron.reading;

import com.mojang.serialization.MapCodec;
import java.util.EnumMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Four low steps up a block, open below. Its front is the foot of the flight. Beside others it makes a wider flight, with a railing at the outer sides only. */
public final class FaeStairBlock extends RowBlock {
    private static final int STEPS = 4;
    /** By where the front looks: the steps, the railing on the left and the one on the right. */
    private static final Map<Direction, VoxelShape[]> PARTS = new EnumMap<>(Direction.class);

    static {
        for (Direction front : Direction.Plane.HORIZONTAL) {
            VoxelShape[] parts = {Shapes.empty(), Shapes.empty(), Shapes.empty()};
            for (int k = 0; k < STEPS; k++) {
                double at = 4 * k;
                parts[0] = Shapes.or(parts[0], turned(front, 0, at, at, 16, at + 4, 16));
                parts[1] = Shapes.or(parts[1], turned(front, 0, at + 4, at, 1.5, at + 16, at + 4));
                parts[2] = Shapes.or(parts[2], turned(front, 14.5, at + 4, at, 16, at + 16, at + 4));
            }
            PARTS.put(front, parts);
        }
    }

    FaeStairBlock(Properties properties) {
        super(properties);
    }

    /** A box as who stands before the front sees it: `x` from their left, `z` away from them. */
    private static VoxelShape turned(Direction front, double x0, double y0, double z0, double x1, double y1, double z1) {
        return switch (front) {
            case SOUTH -> box(x0, y0, 16 - z1, x1, y1, 16 - z0);
            case EAST -> box(16 - z1, y0, 16 - x1, 16 - z0, y1, 16 - x0);
            case WEST -> box(z0, y0, x0, z1, y1, x1);
            default -> box(16 - x1, y0, z0, 16 - x0, y1, z1);
        };
    }

    @Override
    protected MapCodec<FaeStairBlock> codec() {
        return simpleCodec(FaeStairBlock::new);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        VoxelShape[] parts = PARTS.get(state.getValue(FACING));
        VoxelShape out = parts[0];
        out = state.getValue(Ends.LEFT) ? Shapes.or(out, parts[1]) : out;
        return state.getValue(Ends.RIGHT) ? Shapes.or(out, parts[2]) : out;
    }

    /** The steps alone: the railing stands higher than the block, and with it no side would count as whole. */
    @Override
    protected VoxelShape getBlockSupportShape(BlockState state, BlockGetter level, BlockPos pos) {
        return PARTS.get(state.getValue(FACING))[0];
    }
}
