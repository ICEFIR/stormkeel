package dev.projectneutron.neutron.compat;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import dev.projectneutron.neutron.life.Full;
import dev.projectneutron.neutron.life.Keeper;
import dev.projectneutron.neutron.life.LimitedMap;
import dev.projectneutron.neutron.life.Scope;
import dev.projectneutron.neutron.module.ModuleBodyBlock;
import dev.projectneutron.neutron.net.NeutronShipIdsPayload;
import dev.projectneutron.neutron.net.PlayerSyncState;
import dev.projectneutron.neutron.sim.NeutronWorldSavedData;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelObserver;
import dev.ryanhcode.sable.companion.ClientSubLevelAccess;
import dev.ryanhcode.sable.companion.SableCompanion;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.platform.SableEventPlatform;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.plot.LevelPlot;
import dev.ryanhcode.sable.sublevel.plot.PlotChunkHolder;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import it.unimi.dsi.fastutil.HashCommon;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.jetbrains.annotations.Nullable;
import org.joml.Intersectiond;
import org.joml.AxisAngle4d;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.LongConsumer;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * Boundary between Stormkeel gameplay code and Sable / Create: Aeronautics sub-levels (D-001).
 *
 * <p>Sable stores a sub-level's blocks in a plot of the same {@link Level}, about 20 million blocks from the
 * origin, and draws them at the pose of a rigid body. Neutron anchors ship systems to
 * {@code (subLevelId, localPos)}, where {@code localPos} is relative to the plot's centre block. That keeps
 * local coordinates small enough for the {@code float} positions in the native ABI and network payloads.
 *
 * <p>A plot is only an address: Sable gives it to another sub-level as soon as one is removed, even within a tick.
 * Identity is the sub-level's id. The server numbers sub-levels as they are first anchored to and does not reuse a
 * number within one save history, so an id kept after its sub-level is gone resolves to nothing.
 * {@link NeutronWorldSavedData} keeps the numbers, and clients learn those they need from {@link NeutronShipIdsPayload}.
 */
public final class SubLevelAdapter {
    /** So far a body may lie in a space and still only touch it, in blocks. */
    private static final double TOUCHING = 1.0e-3;
    /** Terrain: local coordinates are world coordinates. */
    public static final long MAIN_WORLD_SUBLEVEL_ID = 0L;

    /** Ids the server has told this client. Client main thread only. */
    private static final Keeper<LimitedMap<Long, UUID>> CLIENT_SHIP_IDS =
        new Keeper<>(Scope.GAME, "ships the server told of", 1, life -> new LimitedMap<>(life, PlayerSyncState.MOST_SHIPS, Full.refuseNew()));

    /** Where a block belongs: its sub-level and its position in that sub-level's local frame. */
    public record Anchor(long subLevelId, BlockPos localPos) {}

    private SubLevelAdapter() {}

    /**
     * Follow sub-levels as they come and go.
     *
     * @param onShipGone receives the id of each sub-level that is removed or unloaded, while its blocks still exist
     */
    public static void registerShipListener(LongConsumer onShipGone) {
        SableEventPlatform.INSTANCE.onSubLevelContainerReady((level, container) -> {
            if (level instanceof ServerLevel serverLevel) {
                container.addObserver(new SubLevelObserver() {
                    @Override
                    public void onSubLevelAdded(SubLevel subLevel) {
                        // Minecraft remembers the last chunks it looked up, which may be the plot's previous ones.
                        serverLevel.getChunkSource().clearCache();
                    }

                    @Override
                    public void onSubLevelRemoved(SubLevel subLevel, SubLevelRemovalReason reason) {
                        NeutronWorldSavedData ids = shipIds(serverLevel);
                        Long id = ids.shipIds().get(subLevel.getUniqueId());
                        if (id != null) {
                            onShipGone.accept(id);
                            if (reason == SubLevelRemovalReason.REMOVED) {
                                ids.removeShipId(subLevel.getUniqueId());
                            }
                        }
                    }
                });
            }
        });
    }

    /**
     * To be called before every save. A ship that has just landed or lost its last block has no body any more, but is only cleared away in the
     * next tick; Sable 2.0.7 would try to save it until then, and that ends the server in the middle of saving.
     */
    public static void clearLostShips(ServerLevel level) {
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        if (container != null) {
            container.processSubLevelRemovals();
        }
    }

    /** Numbered sub-levels whose blocks and pose Sable currently sends to a player. */
    public static Map<Long, UUID> shipsTrackedBy(ServerPlayer player) {
        ServerSubLevelContainer container = SubLevelContainer.getContainer(player.serverLevel());
        Map<UUID, Long> ids = shipIds(player.serverLevel()).shipIds();
        Map<Long, UUID> tracked = new LinkedHashMap<>();
        for (ServerSubLevel subLevel : container.getAllSubLevels()) {
            Long id = ids.get(subLevel.getUniqueId());
            if (id != null && !subLevel.isRemoved() && subLevel.getTrackingPlayers().contains(player.getUUID())) {
                tracked.put(id, subLevel.getUniqueId());
            }
        }
        return tracked;
    }

    public static void acceptShipIds(NeutronShipIdsPayload payload) {
        payload.retired().forEach(CLIENT_SHIP_IDS.get()::remove);
        payload.ships().forEach(ship -> CLIENT_SHIP_IDS.get().put(ship.id(), ship.shipUuid()));
    }

    public static void clearClientShipIds() {
        CLIENT_SHIP_IDS.end();
    }

    /** Anchor the block stored at {@code levelPos}, the position Minecraft passes to block callbacks. */
    public static Anchor anchorOf(ServerLevel level, BlockPos levelPos) {
        if (SableCompanion.INSTANCE.getContaining(level, levelPos) instanceof SubLevel subLevel) {
            return new Anchor(idOf(level, subLevel), levelPos.subtract(subLevel.getPlot().getCenterBlock()));
        }
        return new Anchor(MAIN_WORLD_SUBLEVEL_ID, levelPos.immutable());
    }

    /** Anchor a block entity, or null if it is not the one its ship or the terrain now holds at that position. */
    public static @Nullable Anchor anchorOf(ServerLevel level, BlockEntity blockEntity) {
        Anchor anchor = anchorOf(level, blockEntity.getBlockPos());
        return getBlockEntity(level, anchor) == blockEntity ? anchor : null;
    }

    public static @Nullable BlockEntity getBlockEntity(ServerLevel level, Anchor anchor) {
        if (anchor.subLevelId() == MAIN_WORLD_SUBLEVEL_ID) {
            return isTerrain(level, anchor.localPos()) ? level.getBlockEntity(anchor.localPos()) : null;
        }
        SubLevel subLevel = resolve(level, anchor.subLevelId());
        if (subLevel == null) {
            return null;
        }
        BlockPos plotPos = anchor.localPos().offset(subLevel.getPlot().getCenterBlock());
        LevelChunk chunk = ownChunk(subLevel, plotPos);
        return chunk == null ? null : chunk.getBlockEntity(plotPos, LevelChunk.EntityCreationType.IMMEDIATE);
    }

    /** Block at a local position, or {@code void_air} outside the plot or when the sub-level is no longer loaded. */
    public static BlockState getBlockState(Level level, long subLevelId, BlockPos localPos) {
        if (subLevelId == MAIN_WORLD_SUBLEVEL_ID) {
            return isTerrain(level, localPos) ? level.getBlockState(localPos) : Blocks.VOID_AIR.defaultBlockState();
        }
        SubLevel subLevel = resolve(level, subLevelId);
        if (subLevel == null) {
            return Blocks.VOID_AIR.defaultBlockState();
        }
        BlockPos plotPos = localPos.offset(subLevel.getPlot().getCenterBlock());
        LevelChunk chunk = ownChunk(subLevel, plotPos);
        return chunk == null ? Blocks.VOID_AIR.defaultBlockState() : chunk.getBlockState(plotPos);
    }

    /**
     * What a block at {@code levelPos}, the position Minecraft passes to block callbacks, finds at a position beside it:
     * a block of the same ship, or of the terrain if it stands there, else {@code void_air}.
     *
     * <p>Reads terrain as vanilla does, even if that loads the chunk next door: a block that keeps what it saw in its
     * state would otherwise keep a wrong picture for good.
     */
    public static BlockState getNeighborState(Level level, BlockPos levelPos, BlockPos neighborPos) {
        if (SableCompanion.INSTANCE.getContaining(level, levelPos) instanceof SubLevel subLevel) {
            LevelChunk chunk = ownChunk(subLevel, neighborPos);
            return chunk == null ? Blocks.VOID_AIR.defaultBlockState() : chunk.getBlockState(neighborPos);
        }
        return getBlockState(level, MAIN_WORLD_SUBLEVEL_ID, neighborPos);
    }

    /** As {@link #getNeighborState}, but null if it stands in terrain that is not there yet: this loads none and waits for none. A ship is always there. */
    public static @Nullable BlockState getLoadedNeighborState(Level level, BlockPos levelPos, BlockPos neighborPos) {
        boolean terrain = isTerrain(level, levelPos) && isTerrain(level, neighborPos);
        return terrain && level.getChunkSource().getChunkNow(neighborPos.getX() >> 4, neighborPos.getZ() >> 4) == null ? null : getNeighborState(level, levelPos, neighborPos);
    }

    /**
     * The same for code that is also given copies of blocks, such as a moving contraption or a section being drawn; those are read as they are.
     * A copy does not say which ship a block belongs to, so at the very edge of a plot a line or pane may be drawn joined to a neighbouring plot.
     */
    public static BlockState getNeighborState(BlockGetter blocks, BlockPos levelPos, BlockPos neighborPos) {
        return blocks instanceof Level level ? getNeighborState(level, levelPos, neighborPos) : blocks.getBlockState(neighborPos);
    }

    /** A cube of sixteen blocks of the ground or of a ship; `corner` is its lowest one in the level. */
    public record Section(BlockPos corner, LevelChunkSection blocks) {
        /** Every block of a kind in it. */
        public void each(Predicate<BlockState> kind, BiConsumer<BlockPos, BlockState> visit) {
            for (int i = 0; i < 4096; i++) {
                BlockState state = blocks.getBlockState(i & 15, i >> 8, i >> 4 & 15);
                if (kind.test(state)) {
                    visit.accept(corner.offset(i & 15, i >> 8, i >> 4 & 15), state);
                }
            }
        }

        /** What stands beside one of its blocks, as {@link SubLevelAdapter#getNeighborState} says, but mostly without asking whose it is. */
        public BlockState beside(Level level, BlockPos pos, Direction side) {
            int x = pos.getX() - corner.getX() + side.getStepX(), y = pos.getY() - corner.getY() + side.getStepY(), z = pos.getZ() - corner.getZ() + side.getStepZ();
            return ((x | y | z) & ~15) == 0 ? blocks.getBlockState(x, y, z) : getNeighborState(level, pos, pos.relative(side));
        }
    }

    /** What of the ground or of one ship lies in a cube; `low` is its lowest corner in the level. */
    public record Near(BlockPos low, List<Section> sections) {}

    /**
     * Where a kind of blocks may be found so far around a place in the world, on the ground and aboard every ship as it lies now. It loads nothing
     * and costs little, for a chunk knows by sections what kinds it has; to go through the blocks is left to who asks.
     */
    public static List<Near> near(Level level, Vec3 world, int reach, Predicate<BlockState> kind) {
        List<Near> found = new ArrayList<>();
        nearIn(level, world, reach, (x, z) -> isTerrain(level, new BlockPos(x << 4, 0, z << 4)) ? level.getChunkSource().getChunkNow(x, z) : null, kind, found);
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        if (container != null) {
            for (SubLevel subLevel : container.getAllSubLevels()) {
                if (!subLevel.isRemoved() && subLevel.boundingBox().toMojang().inflate(reach).contains(world)) {
                    LevelPlot plot = subLevel.getPlot();
                    nearIn(level, poseNow(subLevel).transformPositionInverse(world), reach, (x, z) -> plot.getChunk(plot.toLocal(new ChunkPos(x, z))), kind, found);
                }
            }
        }
        return found;
    }

    private static void nearIn(Level level, Vec3 middle, int reach, BiFunction<Integer, Integer, LevelChunk> chunks, Predicate<BlockState> kind, List<Near> found) {
        BlockPos low = BlockPos.containing(middle).offset(-reach, -reach, -reach), high = low.offset(2 * reach, 2 * reach, 2 * reach);
        List<Section> sections = new ArrayList<>();
        for (int chunkX = low.getX() >> 4; chunkX <= high.getX() >> 4; chunkX++) {
            for (int chunkZ = low.getZ() >> 4; chunkZ <= high.getZ() >> 4; chunkZ++) {
                LevelChunk chunk = chunks.apply(chunkX, chunkZ);
                for (int y = Math.max(low.getY() >> 4, level.getMinSection()); chunk != null && y <= Math.min(high.getY() >> 4, level.getMaxSection() - 1); y++) {
                    LevelChunkSection section = chunk.getSection(chunk.getSectionIndexFromSectionY(y));
                    if (!section.hasOnlyAir() && section.maybeHas(kind)) {
                        sections.add(new Section(new BlockPos(chunkX << 4, y << 4, chunkZ << 4), section));
                    }
                }
            }
        }
        if (!sections.isEmpty()) {
            found.add(new Near(low, sections));
        }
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
        return poseNow(subLevel).transformPosition(toPlotPos(subLevel, localPos));
    }

    /** As it is drawn on a client, and as physics has it on the server. */
    private static Pose3dc poseNow(SubLevel subLevel) {
        return subLevel instanceof ClientSubLevelAccess client ? client.renderPose() : subLevel.logicalPose();
    }

    /** Whether a ship is drawn as large as its blocks are, by the same measure as in {@link #posesOf}. True for the ground; false if it is not there. */
    public static boolean isTrueToSize(Level level, long subLevelId) {
        return subLevelId == MAIN_WORLD_SUBLEVEL_ID || resolve(level, subLevelId) instanceof SubLevel subLevel && isTrueToSize(poseNow(subLevel));
    }

    static boolean isTrueToSize(Pose3dc pose) {
        return pose.scale().equals(new Vector3d(1.0), 1.0e-9);
    }

    /** Where the block stored at {@code levelPos} is seen in the world: its lower corner, and how its ship is turned. Render thread. */
    public record View(Vec3 corner, Quaterniondc turn) {}

    public static View viewOf(Level level, BlockPos levelPos) {
        Vec3 corner = Vec3.atLowerCornerOf(levelPos);
        if (SableCompanion.INSTANCE.getContaining(level, levelPos) instanceof ClientSubLevelAccess ship) {
            Pose3dc pose = ship.renderPose();
            return new View(pose.transformPosition(corner), pose.orientation());
        }
        return new View(corner, new Quaterniond());
    }

    /**
     * A ship as she is drawn.
     *
     * @param self   what she is to the engine: a ship that comes back is another one, even with the same name
     * @param low    the lowest corner of the chunk sections that hold her where she is stored, and {@code high} the highest block in them
     * @param aboard from a place in the world to the same place where she is stored, as she stands at the moment it is asked
     */
    public record DrawnShip(UUID id, Object self, BlockPos low, BlockPos high, List<LevelChunk> chunks, UnaryOperator<Vec3> aboard) {}

    /** Every ship a client knows, as long as she has blocks. It goes through all their chunks, so not for every frame. Render thread. */
    public static List<DrawnShip> shipsDrawn(Level level) {
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        List<DrawnShip> ships = new ArrayList<>();
        if (container == null) {
            return ships;
        }
        for (SubLevel ship : container.getAllSubLevels()) {
            if (ship.isRemoved()) {
                continue;
            }
            List<LevelChunk> chunks = new ArrayList<>();
            BlockPos low = null, high = null;
            for (PlotChunkHolder holder : ship.getPlot().getLoadedChunks()) {
                LevelChunk chunk = holder.getChunk();
                for (int i = 0; chunk != null && i < chunk.getSectionsCount(); i++) {
                    if (!chunk.getSection(i).hasOnlyAir()) {
                        BlockPos corner = SectionPos.of(chunk.getPos(), chunk.getSectionYFromSectionIndex(i)).origin();
                        low = low == null ? corner : BlockPos.min(low, corner);
                        high = high == null ? corner : BlockPos.max(high, corner);
                    }
                }
                if (chunk != null) {
                    chunks.add(chunk);
                }
            }
            if (low != null) {
                ships.add(new DrawnShip(ship.getUniqueId(), ship, low, high.offset(15, 15, 15), chunks, place -> poseNow(ship).transformPositionInverse(place)));
            }
        }
        return ships;
    }

    /**
     * Where the block stored at {@code levelPos} is in this tick, or was in the one before. `ship` is null on the ground. Of the two, a
     * ship's people have gone along with the later one only after their own turn in the tick.
     */
    public record Frame(Vec3 corner, Quaterniond turn, @Nullable UUID ship) {}

    public static Frame frameOf(Level level, BlockPos levelPos, boolean before) {
        Vec3 corner = Vec3.atLowerCornerOf(levelPos);
        if (SableCompanion.INSTANCE.getContaining(level, levelPos) instanceof SubLevel ship) {
            Pose3dc pose = before ? ship.lastPose() : ship.logicalPose();
            return new Frame(pose.transformPosition(corner), new Quaterniond(pose.orientation()), ship.getUniqueId());
        }
        return new Frame(corner, new Quaterniond(), null);
    }

    /** Whether a ship takes this one along by itself, for they stand on its blocks. */
    public static boolean ridesOnBlocks(Entity entity) {
        return SableCompanion.INSTANCE.getTrackingSubLevel(entity) != null;
    }

    /** The solid boxes of a ship's blocks in an area, both counted from the corner of the block at {@code levelPos}, which must be one of the ship. */
    public static List<AABB> solidNear(Level level, BlockPos levelPos, AABB area) {
        List<AABB> found = new ArrayList<>();
        BlockPos lo = BlockPos.containing(area.getMinPosition()), hi = BlockPos.containing(area.getMaxPosition());
        for (BlockPos at : BlockPos.betweenClosed(lo, hi)) {
            BlockPos there = levelPos.offset(at);
            Vec3 corner = Vec3.atLowerCornerOf(at);
            getNeighborState(level, levelPos, there).getCollisionShape(level, there).forAllBoxes((x0, y0, z0, x1, y1, z1) -> found.add(new AABB(x0, y0, z0, x1, y1, z1).move(corner)));
        }
        return found;
    }

    /** Local point of a world position, at the current physics pose. Null when the sub-level is no longer loaded. */
    public static @Nullable Vec3 toLocalPos(ServerLevel level, long subLevelId, Vec3 worldPos) {
        if (subLevelId == MAIN_WORLD_SUBLEVEL_ID) {
            return worldPos;
        }
        SubLevel subLevel = resolve(level, subLevelId);
        return subLevel == null ? null : subLevel.logicalPose().transformPositionInverse(worldPos).subtract(Vec3.atLowerCornerOf(subLevel.getPlot().getCenterBlock()));
    }

    /**
     * One ship over the tick that begins: it goes on moving and turning as in the tick before. Its own turning point moves
     * straight on and everything else turns about it, so a point on the axis is not swung about. Terrain rests.
     */
    public static final class Motion {
        /** So far may a straight piece be from the arc it stands for, in blocks. */
        private static final double PIECE_ERROR = 0.01;
        private static final int MAX_PIECES = 64;
        /** Boxes this close touch: Minecraft says no if they only share a face, and rounding may part them. */
        private static final double TOUCH = 1.0e-3;
        private static final Motion REST = new Motion(null, null, Vec3.ZERO);

        private final @Nullable Pose3dc now;
        private final Vec3 plot;
        private final Vector3d pivot = new Vector3d();
        private final Vector3d drift = new Vector3d();
        private final Vector3d axis = new Vector3d(0.0, 1.0, 0.0);
        private final double angle;

        Motion(@Nullable Pose3dc now, @Nullable Pose3dc before, Vec3 plot) {
            this.now = now;
            this.plot = plot;
            if (now == null) {
                angle = 0.0;
                return;
            }
            now.transformPosition(now.rotationPoint(), pivot);
            before.transformPosition(now.rotationPoint(), drift).sub(pivot).negate();
            AxisAngle4d turn = new AxisAngle4d(now.orientation().mul(before.orientation().invert(new Quaterniond()), new Quaterniond()).normalize());
            // The short way round.
            boolean far = turn.angle > Math.PI;
            angle = far ? 2.0 * Math.PI - turn.angle : turn.angle;
            axis.set(turn.x, turn.y, turn.z).mul(far ? -1.0 : 1.0);
        }

        /** Where a point of the ship is in the world, from the beginning of the tick (0) to its end (1). */
        public Vec3 worldAt(Vec3 local, double time) {
            if (now == null) {
                return local;
            }
            Vec3 start = now.transformPosition(local.add(plot));
            Vector3d arm = new Vector3d(start.x, start.y, start.z).sub(pivot);
            arm.rotateAxis(angle * time, axis.x, axis.y, axis.z).add(pivot).fma(time, drift);
            return new Vec3(arm.x, arm.y, arm.z);
        }

        /** Which point of the ship is at this place in the world at that time. */
        public Vec3 localAt(Vec3 world, double time) {
            if (now == null) {
                return world;
            }
            Vector3d arm = new Vector3d(world.x, world.y, world.z).sub(pivot).fma(-time, drift);
            arm.rotateAxis(-angle * time, axis.x, axis.y, axis.z).add(pivot);
            return now.transformPositionInverse(new Vec3(arm.x, arm.y, arm.z)).subtract(plot);
        }

        /** Null if the ship is scaled. */
        @Nullable Poses poses() {
            if (!isTrueToSize(now)) {
                return null;
            }
            Vec3 middle = new Vec3(now.rotationPoint().x(), now.rotationPoint().y(), now.rotationPoint().z());
            Quaterniond start = new Quaterniond(now.orientation()).normalize();
            return new Poses(
                new ShipPose(new Vec3(pivot.x, pivot.y, pivot.z), start, middle),
                new ShipPose(
                    new Vec3(pivot.x + drift.x, pivot.y + drift.y, pivot.z + drift.z),
                    new Quaterniond().rotationAxis(angle, axis.x, axis.y, axis.z).mul(start), middle
                )
            );
        }

        /** So far at most does anything within these bounds in the world get in one tick. */
        double reach(AABB bounds) {
            double x = Math.max(Math.abs(bounds.minX - pivot.x), Math.abs(bounds.maxX - pivot.x));
            double y = Math.max(Math.abs(bounds.minY - pivot.y), Math.abs(bounds.maxY - pivot.y));
            double z = Math.max(Math.abs(bounds.minZ - pivot.z), Math.abs(bounds.maxZ - pivot.z));
            return drift.length() + angle * Math.sqrt(x * x + y * y + z * z);
        }

        /** Whether anything within these bounds may touch the box in this tick, if only with its face. The way counts twice, in case the bounds are still those of the tick before. */
        boolean mayTouch(AABB bounds, AABB box) {
            return bounds.inflate(2.0 * reach(bounds) + TOUCH).intersects(box);
        }

        /** Into how many straight pieces the way of this point is cut: one, unless it swings about the axis. */
        public int pieces(Vec3 local) {
            if (angle == 0.0) {
                return 1;
            }
            Vec3 start = now.transformPosition(local.add(plot));
            double arm = new Vector3d(start.x, start.y, start.z).sub(pivot).cross(axis).length();
            return Math.clamp((int) Math.ceil(angle * Math.sqrt(arm / (8.0 * PIECE_ERROR))), 1, MAX_PIECES);
        }

        /** So far at most is a straight way in the world from a straight way in the eyes of the ship. */
        public double bulge(Vec3 start, Vec3 end) {
            if (angle == 0.0) {
                return 0.0;
            }
            double far = Math.max(pivot.distance(start.x, start.y, start.z), pivot.distance(end.x, end.y, end.z)) + drift.length();
            return angle * angle / 8.0 * far + angle * start.distanceTo(end) / 2.0;
        }
    }

    /** A ship at the beginning of a tick and at its end, which is foreseen: it goes on as in the tick before, see {@link Motion}. */
    public record Poses(ShipPose before, ShipPose now) {}

    /**
     * One ship over the tick that begins. Null if it is not loaded, and for the ground. A ship drawn larger or smaller than it is
     * counts as not loaded, as a {@link ShipPose} has no scale: for whoever asks here shells fly through it and its shields stop nothing.
     */
    public static @Nullable Poses posesOf(ServerLevel level, long subLevelId) {
        Motion motion = subLevelId == MAIN_WORLD_SUBLEVEL_ID ? null : motionOf(level, subLevelId);
        return motion == null ? null : motion.poses();
    }

    /** Ids of the loaded ships that touch this box in the world at some time in the tick that begins. It may name one too many. */
    public static LongList shipsNear(ServerLevel level, AABB world) {
        LongList near = new LongArrayList();
        for (ServerSubLevel subLevel : SubLevelContainer.getContainer(level).getAllSubLevels()) {
            if (!subLevel.isRemoved()) {
                Motion motion = new Motion(subLevel.logicalPose(), subLevel.lastPose(), Vec3.ZERO);
                if (motion.mayTouch(subLevel.boundingBox().toMojang(), world)) {
                    near.add(idOf(level, subLevel));
                }
            }
        }
        return near;
    }

    /** Null if the ship is not loaded. */
    public static @Nullable Motion motionOf(ServerLevel level, long subLevelId) {
        if (subLevelId == MAIN_WORLD_SUBLEVEL_ID) {
            return Motion.REST;
        }
        SubLevel subLevel = resolve(level, subLevelId);
        return subLevel == null ? null : new Motion(subLevel.logicalPose(), subLevel.lastPose(), Vec3.atLowerCornerOf(subLevel.getPlot().getCenterBlock()));
    }

    /**
     * Clips a world-space ray against terrain and Sable ships, returning the hit location and outward face normal in
     * world coordinates (never raw ship plot coordinates). Returns {@code null} on miss.
     */
    public static @Nullable Ships.WorldHit clipWorld(Level level, Vec3 from, Vec3 to) {
        BlockHitResult hit = level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
        if (hit.getType() == HitResult.Type.MISS) {
            return null;
        }
        Vec3 rawPoint = hit.getLocation();
        Vec3 rawNormal = Vec3.atLowerCornerOf(hit.getDirection().getNormal());
        return SableCompanion.INSTANCE.getContaining(level, hit.getBlockPos()) instanceof SubLevel ship
            ? transformHit(poseNow(ship), rawPoint, rawNormal)
            : new Ships.WorldHit(rawPoint, rawNormal);
    }

    /** Projects a plot-space hit point and block face normal into world space using {@code pose}. */
    public static Ships.WorldHit transformHit(Pose3dc pose, Vec3 plotPoint, Vec3 localNormal) {
        Vec3 worldPoint = pose.transformPosition(plotPoint);
        Vector3d rot = pose.orientation().transform(new Vector3d(localNormal.x, localNormal.y, localNormal.z));
        Vec3 worldNormal = new Vec3(rot.x, rot.y, rot.z);
        return new Ships.WorldHit(worldPoint, worldNormal.lengthSqr() > 1e-8 ? worldNormal.normalize() : localNormal);
    }

    /** Where a position in the level is in the world: on a ship if it lies in the ship's plot, else where it says. */
    public static Vec3 outOfPlot(ServerLevel level, Vec3 levelPos) {
        return SableCompanion.INSTANCE.projectOutOfSubLevel(level, levelPos);
    }

    /**
     * How far something can fly from one place in the world to another before a block stops it: one of the terrain, or of a
     * ship, whose place Minecraft gives in its plot.
     */
    public static double freeWay(ServerLevel level, Entity flying, Vec3 from, Vec3 to) {
        HitResult hit = level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, flying));
        return hit.getType() == HitResult.Type.MISS ? from.distanceTo(to) : wayTo(level, from, hit);
    }

    /** How far from there a block was hit, wherever the block belongs. */
    public static double wayTo(ServerLevel level, Vec3 from, HitResult block) {
        return outOfPlot(level, block.getLocation()).distanceTo(outOfPlot(level, from));
    }

    /**
     * Where many positions of a level are in the world, such as all blocks of one explosion. Only for use at once, as ships
     * move: it remembers the ship of the position before, so that a crowd of blocks costs one search and not one each.
     */
    public static final class Places {
        /** Plots lie about 20 million blocks out, so what is this near to a place in the world is in the world too. */
        private static final double SAME_WORLD = 1024.0;

        private final ServerLevel level;
        private final Vec3 near;
        private @Nullable SubLevel last;

        /** @param near a place in the world, not in a plot */
        public Places(ServerLevel level, Vec3 near) {
            this.level = level;
            this.near = near;
        }

        /** Whether this position is surely not in a plot, so that it is where it says. */
        public boolean isInWorld(double x, double z) {
            return Math.abs(x - near.x) < SAME_WORLD && Math.abs(z - near.z) < SAME_WORLD;
        }

        public Vec3 outOfPlot(Vec3 levelPos) {
            if (last == null || !last.getPlot().contains(levelPos)) {
                last = SableCompanion.INSTANCE.getContaining(level, levelPos) instanceof SubLevel subLevel ? subLevel : null;
            }
            return last == null ? levelPos : last.logicalPose().transformPosition(levelPos);
        }
    }

    /**
     * People and animals in an area around the block at {@code levelPos}, both in the positions Minecraft passes to block callbacks.
     * Each is the box around it as seen from the ship: a little too large when the ship leans, never too small.
     */
    public static List<AABB> creaturesNear(Level level, BlockPos levelPos, AABB area) {
        List<AABB> found = new ArrayList<>();
        if (!(SableCompanion.INSTANCE.getContaining(level, levelPos) instanceof SubLevel subLevel)) {
            level.getEntitiesOfClass(LivingEntity.class, area, e -> !e.isSpectator()).forEach(e -> found.add(e.getBoundingBox()));
            return found;
        }
        Pose3dc pose = subLevel.logicalPose();
        for (LivingEntity creature : level.getEntitiesOfClass(LivingEntity.class, around(area, pose::transformPosition), e -> !e.isSpectator())) {
            AABB box = around(creature.getBoundingBox(), pose::transformPositionInverse);
            if (box.intersects(area)) {
                found.add(box);
            }
        }
        return found;
    }

    /** A place in the world in the positions Minecraft passes to block callbacks at {@code levelPos}: where a player's eye is as seen from a ship. */
    public static Vec3 asSeenFrom(Level level, BlockPos levelPos, Vec3 world) {
        if (!(SableCompanion.INSTANCE.getContaining(level, levelPos) instanceof SubLevel subLevel)) {
            return world;
        }
        Pose3dc pose = subLevel instanceof ClientSubLevelAccess client ? client.renderPose() : subLevel.logicalPose();
        return pose.transformPositionInverse(world);
    }

    /** Whether a body reaches into a space of the block at {@code levelPos}, both as they really lie: on a turned ship the body stands askew to it. To touch is not enough. */
    public static boolean reachesInto(Level level, BlockPos levelPos, AABB body, AABB space) {
        return reachesInto(body, space.move(levelPos), world -> asSeenFrom(level, levelPos, world));
    }

    /** The same with whatever turns a place in the world into one beside the space. */
    static boolean reachesInto(AABB body, AABB space, UnaryOperator<Vec3> seen) {
        Vec3 there = body.getCenter(), at = seen.apply(there), off = at.subtract(space.getCenter());
        Vec3 x = seen.apply(there.add(1, 0, 0)).subtract(at), y = seen.apply(there.add(0, 1, 0)).subtract(at), z = seen.apply(there.add(0, 0, 1)).subtract(at);
        return Intersectiond.testObOb(0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 1, space.getXsize() / 2 - TOUCHING, space.getYsize() / 2 - TOUCHING, space.getZsize() / 2 - TOUCHING,
            off.x, off.y, off.z, x.x, x.y, x.z, y.x, y.y, y.z, z.x, z.y, z.z, body.getXsize() / 2, body.getYsize() / 2, body.getZsize() / 2);
    }

    /** Which ship a place belongs to, or null for the ground. A ship that comes to lie where another one was has an id of its own. */
    public static @Nullable UUID shipAt(Level level, BlockPos levelPos) {
        return SableCompanion.INSTANCE.getContaining(level, levelPos) instanceof SubLevel subLevel ? subLevel.getUniqueId() : null;
    }

    /** The first block that a player's look meets, on any ship or on the ground; its place is the one Minecraft passes to block callbacks there. */
    public static BlockHitResult look(Player player, Vec3 eye, Vec3 end) {
        return player.level().clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
    }

    /** Which way things fall at a block, as seen from its ship. */
    public static Vec3 downAt(Level level, BlockPos levelPos) {
        Vec3 down = new Vec3(0, -1, 0);
        return SableCompanion.INSTANCE.getContaining(level, levelPos) instanceof SubLevel subLevel ? subLevel.logicalPose().transformNormalInverse(down) : down;
    }

    public static boolean hasSignal(Level level, BlockPos levelPos, BlockPos at) {
        return signalAt(level, levelPos, at) > 0;
    }

    /** How strong the redstone is that reaches a block from its own ship or terrain, 0 to 15, never from the ship in the next plot; `levelPos` is a block of the same one. */
    public static int signalAt(Level level, BlockPos levelPos, BlockPos at) {
        int most = 0;
        for (Direction side : Direction.values()) {
            BlockPos beside = at.relative(side);
            BlockState state = getNeighborState(level, levelPos, beside);
            if (state.is(Blocks.VOID_AIR)) {
                continue;
            }
            most = Math.max(most, state.getSignal(level, beside, side));
            if (state.shouldCheckWeakPower(level, beside, side)) {
                for (Direction way : Direction.values()) {
                    BlockPos behind = beside.relative(way);
                    most = Math.max(most, getNeighborState(level, levelPos, behind).getDirectSignal(level, behind, way));
                }
            }
        }
        return most;
    }

    private static AABB around(AABB box, UnaryOperator<Vec3> moved) {
        AABB out = null;
        for (int i = 0; i < 8; i++) {
            Vec3 corner = moved.apply(new Vec3((i & 1) == 0 ? box.minX : box.maxX, (i & 2) == 0 ? box.minY : box.maxY, (i & 4) == 0 ? box.minZ : box.maxZ));
            out = out == null ? new AABB(corner, corner) : out.minmax(new AABB(corner, corner));
        }
        return out;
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

    /** One number for where the blocks of a ship are, see {@link BlocksMark}. 0 if it is not loaded. */
    static long blocksMark(ServerLevel level, long subLevelId) {
        SubLevel subLevel = resolve(level, subLevelId);
        long mark = 0L;
        if (subLevel != null) {
            for (PlotChunkHolder holder : subLevel.getPlot().getLoadedChunks()) {
                LevelChunk chunk = holder.getChunk(); // they come in no order, so this only adds up
                mark += HashCommon.mix(chunk.getPos().toLong() + 1L) + ((BlocksMark) chunk).neutron$blocksMark();
            }
        }
        return mark;
    }

    /** See {@link Ships.Ship#eachColumn}. */
    static void eachColumn(ServerLevel level, long subLevelId, Ships.Columns visit) {
        SubLevel subLevel = resolve(level, subLevelId);
        if (subLevel == null) {
            return;
        }
        LevelPlot plot = subLevel.getPlot();
        for (PlotChunkHolder holder : plot.getLoadedChunks()) {
            LevelChunk chunk = holder.getChunk();
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    int low = edge(chunk, x, z, 1);
                    if (low != Integer.MIN_VALUE) {
                        visit.column(chunk.getPos().getBlockX(x), chunk.getPos().getBlockZ(z), low, edge(chunk, x, z, -1) + 1);
                    }
                }
            }
        }
        for (PlotChunkHolder holder : plot.getLoadedChunks()) {
            for (BlockEntity block : holder.getChunk().getBlockEntities().values()) {
                if (block instanceof MovesOnItsOwn moves) {
                    moves.atRest(box -> visitBox(box, visit));
                }
            }
        }
        // Create takes the blocks of a machine out of the level while it moves, and remembers where they stood.
        AABB all = new AABB(plot.getChunkMin().getMinBlockX(), level.getMinBuildHeight(), plot.getChunkMin().getMinBlockZ(),
            plot.getChunkMax().getMaxBlockX() + 1, level.getMaxBuildHeight(), plot.getChunkMax().getMaxBlockZ() + 1);
        for (AbstractContraptionEntity machine : level.getEntitiesOfClass(AbstractContraptionEntity.class, all)) {
            BlockPos rest = machine.getContraption().anchor;
            for (BlockPos block : machine.getContraption().getBlocks().keySet()) {
                int y = rest.getY() + block.getY();
                visit.column(rest.getX() + block.getX(), rest.getZ() + block.getZ(), y, y + 1);
            }
        }
    }

    private static void visitBox(AABB box, Ships.Columns visit) {
        for (int x = Mth.floor(box.minX); x < Mth.ceil(box.maxX); x++) {
            for (int z = Mth.floor(box.minZ); z < Mth.ceil(box.maxZ); z++) {
                visit.column(x, z, Mth.floor(box.minY), Mth.ceil(box.maxY));
            }
        }
    }

    /** The lowest block of a column, or the highest if it looks downwards; the least number if there is none. */
    private static int edge(LevelChunk chunk, int x, int z, int step) {
        LevelChunkSection[] sections = chunk.getSections();
        for (int i = step > 0 ? 0 : sections.length - 1; i >= 0 && i < sections.length; i += step) {
            if (!sections[i].hasOnlyAir()) {
                for (int y = step > 0 ? 0 : 15; y >= 0 && y < 16; y += step) {
                    BlockState state = sections[i].getBlockState(x, y, z);
                    if (!state.isAir() && !(state.getBlock() instanceof ModuleBodyBlock)) {
                        return SectionPos.sectionToBlockCoord(chunk.getSectionYFromSectionIndex(i), y);
                    }
                }
            }
        }
        return Integer.MIN_VALUE;
    }

    /** Plots are never terrain, not even one whose sub-level has just been removed. */
    private static boolean isTerrain(Level level, BlockPos pos) {
        return !SableCompanion.INSTANCE.isInPlotGrid(level, pos);
    }

    /** The sub-level's own chunk, never a neighbour's or a previous occupant's. Null outside its plot. */
    private static @Nullable LevelChunk ownChunk(SubLevel subLevel, BlockPos plotPos) {
        LevelPlot plot = subLevel.getPlot();
        return plot.getChunk(plot.toLocal(new ChunkPos(plotPos)));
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
        return known != null ? known : ids.assignShipId(uuid);
    }

    /** Drawing may ask from another thread before the server has told of any ship, and must not be the one who opens the map. */
    private static @Nullable UUID toldOnClient(long subLevelId) {
        LimitedMap<Long, UUID> told = CLIENT_SHIP_IDS.ifMade();
        return told == null ? null : told.get(subLevelId);
    }

    private static @Nullable SubLevel resolve(Level level, long subLevelId) {
        UUID uuid = level instanceof ServerLevel serverLevel
            ? shipIds(serverLevel).shipUuid(subLevelId)
            : toldOnClient(subLevelId);
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        if (uuid == null || container == null) {
            return null;
        }
        SubLevel subLevel = container.getSubLevel(uuid);
        return subLevel == null || subLevel.isRemoved() ? null : subLevel;
    }
}
