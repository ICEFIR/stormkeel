package dev.projectneutron.neutron.compat;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Abstraction boundary between Stormkeel gameplay code and Sable / Create: Aeronautics
 * sub-levels (D-001). Gameplay code must route spatial queries and physics impulses through this
 * adapter instead of calling raw `Level#getBlockState` or assuming world-only coordinates.
 */
public interface SubLevelAdapter {
    long MAIN_WORLD_SUBLEVEL_ID = 0L;

    /**
     * Resolve block state across both terrain and any overlapping Sable sub-level.
     */
    BlockState getBlockState(Level level, long subLevelId, BlockPos localPos);

    /**
     * Transform a sub-level-local position into world coordinates.
     */
    Vec3 toWorldPos(Level level, long subLevelId, Vec3 localPos);

    /**
     * Apply a recoil, blast, or fluid-slosh impulse to the target Sable rigid body (no-op for static terrain).
     */
    void applyImpulse(Level level, long subLevelId, Vec3 localOrigin, Vec3 worldImpulse);

    /**
     * Fallback adapter used when Sable is not installed or for static main-world grids.
     */
    SubLevelAdapter VANILLA_FALLBACK = new SubLevelAdapter() {
        @Override
        public BlockState getBlockState(Level level, long subLevelId, BlockPos localPos) {
            return level.getBlockState(localPos);
        }

        @Override
        public Vec3 toWorldPos(Level level, long subLevelId, Vec3 localPos) {
            return localPos;
        }

        @Override
        public void applyImpulse(Level level, long subLevelId, Vec3 localOrigin, Vec3 worldImpulse) {
            // Static terrain absorbs impulses without rigid-body motion.
        }
    };
}
