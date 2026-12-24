package dev.projectneutron.neutron.block;

import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChainBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** A chain of one of the peoples: the game's own in everything but its width. Their shapes are in `scripts/chains.py`. */
public class HeavyChainBlock extends ChainBlock {
    private final Map<Direction.Axis, VoxelShape> shapes;

    /** `width` is that of its links, in sixteenths. */
    public HeavyChainBlock(double width, Properties properties) {
        super(properties);
        double low = 8 - width / 2, high = 8 + width / 2;
        shapes = Map.of(Direction.Axis.X, Block.box(0, low, low, 16, high, high), Direction.Axis.Y, Block.box(low, 0, low, high, 16, high), Direction.Axis.Z, Block.box(low, low, 0, high, high, 16));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shapes.get(state.getValue(AXIS));
    }
}
