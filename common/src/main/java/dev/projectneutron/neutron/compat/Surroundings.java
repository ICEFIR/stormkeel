package dev.projectneutron.neutron.compat;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

/**
 * What a block sees around itself. Beside the edge of a ship may lie another one, or nothing at all, whatever the level says there: only the mod that has the
 * ships knows. It puts its own answers in once, when it starts. Without ships the level itself answers.
 */
public class Surroundings {
    private static volatile Surroundings around = new Surroundings();

    protected Surroundings() {}

    public static void use(Surroundings ships) {
        around = ships;
    }

    /** What stands at a place near a block, seen from that block. Void air where nothing can be: beyond the edge of its ship. */
    public static BlockState state(BlockGetter level, BlockPos from, BlockPos at) {
        return around.look(level, from, at);
    }

    /** The same, but null where the land is not loaded. */
    public static @Nullable BlockState loadedState(Level level, BlockPos from, BlockPos at) {
        return around.lookIfLoaded(level, from, at);
    }

    /** Whether the box of a creature reaches into a part of a block, which is given from the corner of that block. */
    public static boolean reachesInto(Level level, BlockPos pos, AABB creature, AABB part) {
        return around.touches(level, pos, creature, part);
    }

    protected BlockState look(BlockGetter level, BlockPos from, BlockPos at) {
        return level.getBlockState(at);
    }

    protected @Nullable BlockState lookIfLoaded(Level level, BlockPos from, BlockPos at) {
        return level.isLoaded(at) ? look(level, from, at) : null;
    }

    protected boolean touches(Level level, BlockPos pos, AABB creature, AABB part) {
        return creature.intersects(part.move(pos));
    }
}
