package dev.projectneutron.ships;

import dev.projectneutron.neutron.compat.Surroundings;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** The level of the ships reads as barriers beyond the edge of a hull. To a block of the hull there is nothing. */
public final class ShipSurroundings extends Surroundings {
    /** A level that holds the blocks of ships, on either side. */
    public interface OfShips {
        boolean isBeyondEdge(BlockPos pos);
    }

    @Override
    protected BlockState look(BlockGetter level, BlockPos from, BlockPos at) {
        return level instanceof OfShips ships && ships.isBeyondEdge(at) ? Blocks.VOID_AIR.defaultBlockState() : level.getBlockState(at);
    }
}
