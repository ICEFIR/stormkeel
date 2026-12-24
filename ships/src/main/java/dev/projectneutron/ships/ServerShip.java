package dev.projectneutron.ships;

import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.network.protocol.Packet;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** One ship: a plot of the host level, the world it flies in, and what moves it. */
public final class ServerShip {
    /** One second: longer than any delay the server is willing to make up for. */
    private static final int POSES_KEPT = 20;

    private static long lastTicket;

    public final int id;
    /** The name under which its plot is kept loaded, never used again. */
    final long ticket = ++lastTicket;
    public final BlockPos origin;
    public final Vec3i size;
    public final ResourceKey<Level> world;
    public final ShipHostLevel host;
    ShipMotion motion;
    /** Where blocks were shot away since the last step, which looks for what that has cut off. Saved, for it may not come to that. */
    final Set<BlockPos> holes = new LinkedHashSet<>();
    /** Not before this tick is it tried again to put it into the engine, which has refused it as it is. */
    long unfitUntil;
    /** Whether all of its plot is there. */
    boolean loaded;
    /** Built by {@link FlightCommand}, which only has room for a few. */
    boolean trial;
    /** Set for good when the ship is on its way out of the game. Nobody boards it or sees it any more. */
    @Nullable
    ShipRemoval removal;
    /** What has left the ship and is not in the world yet. */
    final CargoLedger cargo;
    final ShipHelm helm = new ShipHelm(this);
    final ShipMark mark = new ShipMark(this);

    final Set<ServerPlayer> watchers = new LinkedHashSet<>();
    /** Chunks each watcher has not been sent yet. */
    final Map<ServerPlayer, Deque<ChunkPos>> unsent = new HashMap<>();
    /** Entities aboard, by id, that each watcher with all chunks has not been told of yet. */
    final Map<ServerPlayer, Deque<Integer>> unpaired = new HashMap<>();
    final ShipRelayPlayer relay;
    private final Runnable onChange;
    /** Poses of the last ticks: what a client shows, and acts on, is a little old. */
    private final NavigableMap<Long, ShipPose> recentPoses = new TreeMap<>();
    private ShipPose pose;
    private ShipPose previousPose;

    ServerShip(int id, BlockPos origin, Vec3i size, ResourceKey<Level> world, ShipHostLevel host, ShipPose pose, long tick, Runnable onChange) {
        this.id = id;
        this.origin = origin;
        this.size = size;
        this.world = world;
        this.host = host;
        this.motion = ShipMotion.standing(pose);
        this.cargo = new CargoLedger(this, onChange);
        this.onChange = onChange;
        this.relay = new ShipRelayPlayer(this);
        this.pose = pose;
        this.previousPose = pose;
        recentPoses.put(tick, pose);
    }

    /** What is saved of it beside its blocks is no longer up to date. */
    void changed() {
        onChange.run();
    }

    void advance(long tick) {
        previousPose = pose;
        pose = motion.poseAt(tick);
        recentPoses.put(tick, pose);
        recentPoses.headMap(tick - POSES_KEPT, true).clear();
    }

    public ShipPose pose() {
        return pose;
    }

    /** Where it was a tick ago. */
    ShipPose previousPose() {
        return previousPose;
    }

    /** Tick of the newest pose. */
    long tick() {
        return recentPoses.lastKey();
    }

    /** The pose of a recent tick, or null when a client names one that is too old or has not happened. */
    @Nullable
    ShipPose poseAt(long tick) {
        return recentPoses.get(tick);
    }

    /** World velocity of a point fixed to the ship, in blocks per tick. */
    public Vec3 velocityAt(Vec3 host) {
        return pose.toWorld(host).subtract(previousPose.toWorld(host));
    }

    public ServerLevel worldLevel() {
        return host.getServer().getLevel(world);
    }

    public BlockPos at(int x, int y, int z) {
        return origin.offset(x, y, z);
    }

    /** Whether a block position lies in the hull's box. Only these blocks exist, are saved and are sent to clients. */
    public boolean contains(BlockPos pos) {
        int x = pos.getX() - origin.getX();
        int y = pos.getY() - origin.getY();
        int z = pos.getZ() - origin.getZ();
        return x >= 0 && y >= 0 && z >= 0 && x < size.getX() && y < size.getY() && z < size.getZ();
    }

    public AABB hostBounds() {
        return AABB.encapsulatingFullBlocks(origin, origin.offset(size).offset(-1, -1, -1));
    }

    /** How far a point of the world is from the hull. Never from the pivot: the ends of a long ship are far from that. */
    public double distanceTo(Vec3 worldPos) {
        return Math.sqrt(hostBounds().distanceToSqr(pose.toHost(worldPos)));
    }

    /** Spawn protection and the world border, asked at the place in the world where the block is right now. */
    boolean worldAllows(Player player, BlockPos pos) {
        ServerLevel level = worldLevel();
        return level.mayInteract(player, BlockPos.containing(pose.toWorld(Vec3.atCenterOf(pos))));
    }

    public List<ChunkPos> chunks() {
        return ChunkPos.rangeClosed(new ChunkPos(origin), new ChunkPos(origin.offset(size).offset(-1, -1, -1))).toList();
    }

    /** Sends a vanilla or modded packet to everyone who can see the ship, addressed to the ship's level. */
    void broadcast(Packet<?> packet, @Nullable ServerPlayer except) {
        ServerShips.get().feed.live(this, packet, except);
    }
}
