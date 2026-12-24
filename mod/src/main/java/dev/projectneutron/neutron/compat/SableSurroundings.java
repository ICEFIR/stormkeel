package dev.projectneutron.neutron.compat;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

/** What stands beside a block while Sable has the ships. */
public final class SableSurroundings extends Surroundings {
    @Override
    protected BlockState look(BlockGetter level, BlockPos from, BlockPos at) {
        return SubLevelAdapter.getNeighborState(level, from, at);
    }

    @Override
    protected @Nullable BlockState lookIfLoaded(Level level, BlockPos from, BlockPos at) {
        return SubLevelAdapter.getLoadedNeighborState(level, from, at);
    }

    @Override
    protected boolean touches(Level level, BlockPos pos, AABB creature, AABB part) {
        return SubLevelAdapter.reachesInto(level, pos, creature, part);
    }
}
