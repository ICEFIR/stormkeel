package dev.projectneutron.neutron.compat;

import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.companion.ClientSubLevelAccess;
import dev.ryanhcode.sable.companion.SableCompanion;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Boundary between Stormkeel gameplay code and Sable / Create: Aeronautics sub-levels (D-001).
 *
 * <p>Sable stores a sub-level's blocks in a plot of the same {@link Level}, about 20 million blocks from the
 * origin, and draws them at the pose of a rigid body. Neutron anchors ship systems to
 * {@code (subLevelId, localPos)}, where {@code localPos} is relative to the plot's centre block. That keeps
 * local coordinates small enough for the {@code float} positions in the native ABI and network payloads.
 *
 * <p>A sub-level id packs the plot's centre chunk with bits of the sub-level's UUID. Server and client derive the
 * same id, it survives a save, and an id kept after its sub-level is gone does not match the plot's next owner.
 */
public final class SubLevelAdapter {
    /** Terrain: local coordinates are world coordinates. */
    public static final long MAIN_WORLD_SUBLEVEL_ID = 0L;

    private static final int FIELD_BITS = 21;
    private static final long FIELD_MASK = (1L << FIELD_BITS) - 1L;

    /** Where a block belongs: its sub-level and its position in that sub-level's local frame. */
    public record Anchor(long subLevelId, BlockPos localPos) {}

    private SubLevelAdapter() {}

    /** Anchor the block stored at {@code levelPos}, the position Minecraft passes to block callbacks. */
    public static Anchor anchorOf(Level level, BlockPos levelPos) {
        if (SableCompanion.INSTANCE.getContaining(level, levelPos) instanceof SubLevel subLevel) {
            return new Anchor(idOf(subLevel), levelPos.subtract(subLevel.getPlot().getCenterBlock()));
        }
        return new Anchor(MAIN_WORLD_SUBLEVEL_ID, levelPos.immutable());
    }

    /** Block at a local position, or {@code void_air} when the sub-level is no longer loaded. */
    public static BlockState getBlockState(Level level, long subLevelId, BlockPos localPos) {
        if (subLevelId == MAIN_WORLD_SUBLEVEL_ID) {
            return level.getBlockState(localPos);
        }
        SubLevel subLevel = resolve(level, subLevelId);
        return subLevel == null
            ? Blocks.VOID_AIR.defaultBlockState()
            : level.getBlockState(localPos.offset(subLevel.getPlot().getCenterBlock()));
    }

    /**
     * World position of a local point: at the current physics pose on the server and the interpolated render pose
     * on the client. Null when the sub-level is no longer loaded.
     */
    public static @Nullable Vec3 toWorldPos(Level level, long subLevelId, Vec3 localPos) {
        if (subLevelId == MAIN_WORLD_SUBLEVEL_ID) {
            return localPos;
        }
        SubLevel subLevel = resolve(level, subLevelId);
        if (subLevel == null) {
            return null;
        }
        Pose3dc pose = subLevel instanceof ClientSubLevelAccess client ? client.renderPose() : subLevel.logicalPose();
        return pose.transformPosition(toPlotPos(subLevel, localPos));
    }

    /**
     * Apply a world-space recoil, blast or slosh impulse at a local point of a ship's rigid body.
     *
     * <p>A newly assembled body has no effective mass until its first physics step, so an impulse in the tick that
     * assembled it has no effect.
     *
     * @return whether a body received it; terrain and unloaded sub-levels do not
     */
    public static boolean applyImpulse(ServerLevel level, long subLevelId, Vec3 localOrigin, Vec3 worldImpulse) {
        if (subLevelId == MAIN_WORLD_SUBLEVEL_ID || !(resolve(level, subLevelId) instanceof ServerSubLevel subLevel)) {
            return false;
        }
        RigidBodyHandle body = RigidBodyHandle.of(subLevel);
        if (body == null || !body.isValid()) {
            return false;
        }
        // Sable takes the point in plot coordinates and the impulse in the body's own axes.
        body.applyImpulseAtPoint(
            toPlotPos(subLevel, localOrigin),
            subLevel.logicalPose().transformNormalInverse(worldImpulse)
        );
        return true;
    }

    private static Vec3 toPlotPos(SubLevel subLevel, Vec3 localPos) {
        return localPos.add(Vec3.atLowerCornerOf(subLevel.getPlot().getCenterBlock()));
    }

    private static long idOf(SubLevel subLevel) {
        ChunkPos center = subLevel.getPlot().getCenterChunk();
        UUID uuid = subLevel.getUniqueId();
        return (uuid.getLeastSignificantBits() & FIELD_MASK) << (2 * FIELD_BITS)
            | (center.x & FIELD_MASK) << FIELD_BITS
            | (center.z & FIELD_MASK);
    }

    private static @Nullable SubLevel resolve(Level level, long subLevelId) {
        int chunkX = (int) (subLevelId >>> FIELD_BITS & FIELD_MASK);
        int chunkZ = (int) (subLevelId & FIELD_MASK);
        return SableCompanion.INSTANCE.getContaining(level, chunkX, chunkZ) instanceof SubLevel subLevel
            && !subLevel.isRemoved()
            && idOf(subLevel) == subLevelId ? subLevel : null;
    }
}
