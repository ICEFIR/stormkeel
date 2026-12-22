package dev.projectneutron.neutron.compat;

import dev.projectneutron.neutron.net.NeutronShipIdsPayload;
import dev.projectneutron.neutron.sim.NeutronWorldSavedData;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelObserver;
import dev.ryanhcode.sable.companion.ClientSubLevelAccess;
import dev.ryanhcode.sable.companion.SableCompanion;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.platform.SableEventPlatform;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Boundary between Stormkeel gameplay code and Sable / Create: Aeronautics sub-levels (D-001).
 *
 * <p>Sable stores a sub-level's blocks in a plot of the same {@link Level}, about 20 million blocks from the
 * origin, and draws them at the pose of a rigid body. Neutron anchors ship systems to
 * {@code (subLevelId, localPos)}, where {@code localPos} is relative to the plot's centre block. That keeps
 * local coordinates small enough for the {@code float} positions in the native ABI and network payloads.
 *
 * <p>The server numbers sub-levels as they are first anchored to and never reuses a number, so an id kept after its
 * sub-level is gone resolves to nothing. {@link NeutronWorldSavedData} keeps the numbers across saves, and clients
 * learn them from {@link NeutronShipIdsPayload}.
 */
public final class SubLevelAdapter {
    /** Terrain: local coordinates are world coordinates. */
    public static final long MAIN_WORLD_SUBLEVEL_ID = 0L;

    /** Client copy of the server's ids. Client main thread only. */
    private static final Map<Long, UUID> CLIENT_SHIP_IDS = new HashMap<>();

    /** Where a block belongs: its sub-level and its position in that sub-level's local frame. */
    public record Anchor(long subLevelId, BlockPos localPos) {}

    private SubLevelAdapter() {}

    /** Forget the ids of sub-levels that Sable deletes. Unloaded ones keep theirs. */
    public static void registerSableListeners() {
        SableEventPlatform.INSTANCE.onSubLevelContainerReady((level, container) -> {
            if (level instanceof ServerLevel serverLevel) {
                container.addObserver(new SubLevelObserver() {
                    @Override
                    public void onSubLevelRemoved(SubLevel subLevel, SubLevelRemovalReason reason) {
                        if (reason == SubLevelRemovalReason.REMOVED) {
                            shipIds(serverLevel).removeShipId(subLevel.getUniqueId());
                        }
                    }
                });
            }
        });
    }

    public static void sendShipIds(ServerPlayer player) {
        NeutronShipIdsPayload.allOf(shipIds(player.serverLevel()).shipIds())
            .forEach(packet -> PacketDistributor.sendToPlayer(player, packet));
    }

    public static void acceptShipIds(NeutronShipIdsPayload payload) {
        payload.ships().forEach(ship -> CLIENT_SHIP_IDS.put(ship.id(), ship.subLevel()));
    }

    public static void clearClientShipIds() {
        CLIENT_SHIP_IDS.clear();
    }

    /** Anchor the block stored at {@code levelPos}, the position Minecraft passes to block callbacks. */
    public static Anchor anchorOf(ServerLevel level, BlockPos levelPos) {
        if (SableCompanion.INSTANCE.getContaining(level, levelPos) instanceof SubLevel subLevel) {
            return new Anchor(idOf(level, subLevel), levelPos.subtract(subLevel.getPlot().getCenterBlock()));
        }
        return new Anchor(MAIN_WORLD_SUBLEVEL_ID, levelPos.immutable());
    }

    /** Block at a local position, or {@code void_air} outside the plot or when the sub-level is no longer loaded. */
    public static BlockState getBlockState(Level level, long subLevelId, BlockPos localPos) {
        if (subLevelId == MAIN_WORLD_SUBLEVEL_ID) {
            return level.getBlockState(localPos);
        }
        SubLevel subLevel = resolve(level, subLevelId);
        if (subLevel == null) {
            return Blocks.VOID_AIR.defaultBlockState();
        }
        BlockPos plotPos = localPos.offset(subLevel.getPlot().getCenterBlock());
        return SableCompanion.INSTANCE.getContaining(level, plotPos) == subLevel
            ? level.getBlockState(plotPos)
            : Blocks.VOID_AIR.defaultBlockState();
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

    private static NeutronWorldSavedData shipIds(ServerLevel level) {
        return NeutronWorldSavedData.getOrCreate(level.getServer().overworld());
    }

    private static long idOf(ServerLevel level, SubLevel subLevel) {
        NeutronWorldSavedData ids = shipIds(level);
        UUID uuid = subLevel.getUniqueId();
        Long known = ids.shipIds().get(uuid);
        if (known != null) {
            return known;
        }
        long id = ids.assignShipId(uuid);
        PacketDistributor.sendToAllPlayers(new NeutronShipIdsPayload(List.of(new NeutronShipIdsPayload.Entry(id, uuid))));
        return id;
    }

    private static @Nullable SubLevel resolve(Level level, long subLevelId) {
        UUID uuid = level instanceof ServerLevel serverLevel
            ? shipIds(serverLevel).shipUuid(subLevelId)
            : CLIENT_SHIP_IDS.get(subLevelId);
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        if (uuid == null || container == null) {
            return null;
        }
        SubLevel subLevel = container.getSubLevel(uuid);
        return subLevel == null || subLevel.isRemoved() ? null : subLevel;
    }
}
