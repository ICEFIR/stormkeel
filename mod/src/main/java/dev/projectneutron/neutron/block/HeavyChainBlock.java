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

/** A chain that carries great shells: the game's own in everything but its width. */
public class HeavyChainBlock extends ChainBlock {
    private static final double LOW = 3.5, HIGH = 12.5;
    private static final Map<Direction.Axis, VoxelShape> SHAPES = Map.of(Direction.Axis.X, Block.box(0, LOW, LOW, 16, HIGH, HIGH), Direction.Axis.Y, Block.box(LOW, 0, LOW, HIGH, 16, HIGH), Direction.Axis.Z, Block.box(LOW, LOW, 0, HIGH, HIGH, 16));

    public HeavyChainBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES.get(state.getValue(AXIS));
    }
}
