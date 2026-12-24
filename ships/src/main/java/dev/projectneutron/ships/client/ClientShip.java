package dev.projectneutron.ships.client;

import dev.projectneutron.ships.ShipNetwork;
import dev.projectneutron.ships.ShipPose;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Vec3i;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.joml.Quaterniond;

/** A ship as this client sees it: its level, its mesh, and poses played back two ticks behind the server. */
public final class ClientShip {
    private static final int PLAYBACK_DELAY = 2;
    private static final int RELIGHT_TICKS = 10;
    /** Steps of other riders arrive in bursts, so each tick closes a third of the gap, on the deck and not in the world. */
    private static final int CREW_SMOOTHING = 3;
    /** Farther than this is no walk but a correction, which is shown at once. */
    private static final double CREW_JUMP = 4;

    public final int id;
    public final ShipClientLevel level;
    final BlockPos origin;
    final Vec3i size;
    final ShipMesh mesh = new ShipMesh(this);
    private final ClientLevel world;
    private final TreeMap<Long, Moment> moments = new TreeMap<>();
    /** The server's tick that is shown now, mostly between two of them. */
    private double playTick;
    private ShipPose previous;
    private ShipPose current;
    private long currentTick;
    private Map<Integer, Vec3> previousCrew = Map.of();
    private Map<Integer, Vec3> currentCrew = Map.of();
    /** Where the server last had them; what is shown follows. */
    private Map<Integer, Vec3> crewTargets = Map.of();
    private final Long2LongOpenHashMap sampledLight = new Long2LongOpenHashMap();

    /** Pose and deck positions of one server tick; played back together, so crew never slide against the deck. */
    private record Moment(ShipPose pose, Map<Integer, Vec3> crew) {}

    ClientShip(ShipNetwork.AddShip packet, ClientLevel world, ClientPacketListener connection) {
        id = packet.id();
        origin = packet.origin();
        size = packet.size();
        previous = packet.pose();
        current = packet.pose();
        currentTick = packet.tick();
        playTick = packet.tick() - PLAYBACK_DELAY;
        moments.put(packet.tick(), new Moment(packet.pose(), Map.of()));
        this.world = world;
        level = ShipClientLevel.create(this, world, connection, origin, size);
    }

    void receive(ShipNetwork.MoveShip packet) {
        Map<Integer, Vec3> crew = new HashMap<>();
        packet.crew().forEach(member -> crew.put(member.entityId(), Vec3.atLowerCornerOf(origin).add(member.x(), member.y(), member.z())));
        moments.put(packet.tick(), new Moment(new ShipPose(packet.position(), new Quaterniond(packet.rotation()), current.pivot()), crew));
    }

    /**
     * Plays on by about one tick. The two clocks never run quite alike, and on a busy machine poses come in bursts. So the
     * playback goes a little faster or slower to stay as far behind as it should, instead of standing still and jumping.
     */
    void advance() {
        double behind = moments.lastKey() - playTick;
        if (behind > 20) {
            playTick = moments.lastKey() - PLAYBACK_DELAY;
        } else {
            playTick = Math.min(moments.lastKey(), playTick + 1 + Math.clamp(0.1 * (behind - 1 - PLAYBACK_DELAY), -0.2, 0.2));
        }
        previous = current;
        previousCrew = currentCrew;
        var entry = moments.floorEntry((long) Math.floor(playTick));
        if (entry != null) {
            var next = moments.higherEntry(entry.getKey());
            double on = next == null ? 0 : Math.clamp((playTick - entry.getKey()) / (next.getKey() - entry.getKey()), 0, 1);
            current = on == 0 ? entry.getValue().pose() : ShipPose.lerp(entry.getValue().pose(), next.getValue().pose(), (float) on);
            crewTargets = entry.getValue().crew();
            currentTick = entry.getKey();
            moments.headMap(entry.getKey(), false).clear();
        }
        currentCrew = new HashMap<>();
        crewTargets.forEach((id, target) -> {
            Vec3 shown = previousCrew.get(id);
            boolean walks = shown != null && shown.closerThan(target, CREW_JUMP);
            currentCrew.put(id, walks ? shown.lerp(target, 1.0 / CREW_SMOOTHING) : target);
        });
    }

    /** Pose at the end of the current client tick. */
    public ShipPose pose() {
        return current;
    }

    /** The server tick {@link #pose()} belongs to. */
    long poseTick() {
        return currentTick;
    }

    public ShipPose pose(float partialTick) {
        return ShipPose.lerp(previous, current, partialTick);
    }

    /** Stands another crew member on this client's picture of the deck, wherever the network last put them. */
    void placeCrew(RemotePlayer player) {
        Vec3 now = currentCrew.get(player.getId());
        if (now == null) {
            return;
        }
        Vec3 before = previousCrew.getOrDefault(player.getId(), now);
        Vec3 worldBefore = previous.toWorld(before);
        player.setPos(current.toWorld(now));
        player.xo = player.xOld = worldBefore.x;
        player.yo = player.yOld = worldBefore.y;
        player.zo = player.zOld = worldBefore.z;
        player.walkAnimation.setSpeed((float) Math.min(now.subtract(before).horizontalDistance() * 4, 1));
    }

    Vec3 velocityAt(Vec3 host) {
        return current.toWorld(host).subtract(previous.toWorld(host));
    }

    AABB bounds() {
        return new AABB(Vec3.atLowerCornerOf(origin), Vec3.atLowerCornerOf(origin.offset(size)));
    }

    boolean contains(BlockPos pos) {
        return bounds().contains(Vec3.atCenterOf(pos));
    }

    /** The nearest block or entity on a ray, in host coordinates; a miss has type MISS. */
    HitResult pick(Player player, Vec3 worldFrom, Vec3 worldTo, ShipPose pose) {
        Vec3 from = pose.toHost(worldFrom);
        Vec3 to = pose.toHost(worldTo);
        BlockHitResult block = level.clip(new ClipContext(from, to, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, CollisionContext.empty()));
        double reach = Math.min(player.entityInteractionRange(), block.getLocation().distanceTo(from));
        Vec3 end = from.add(to.subtract(from).normalize().scale(reach));
        EntityHitResult entity = ProjectileUtil.getEntityHitResult(
            level, player, from, end, new AABB(from, end).inflate(1), other -> !other.isSpectator() && other.isPickable(), 0
        );
        return entity == null ? block : entity;
    }

    void markDirty(long section) {
        mesh.markDirty(section);
    }

    /**
     * Vertex light is baked, so a section is relit when the world's light around it changes. Each section is sampled at
     * 27 points up to just outside the hull, and a tenth of the sections each tick, which keeps a flagship cheap to watch.
     */
    void relight(long tick) {
        int index = 0;
        for (long key : mesh.sections()) {
            if (index++ % RELIGHT_TICKS == tick % RELIGHT_TICKS) {
                SectionPos section = SectionPos.of(key);
                long light = sampleWorldLight(section);
                if (sampledLight.put(key, light) != light) {
                    level.getChunkSource().onLightUpdate(LightLayer.SKY, section);
                }
            }
        }
    }

    private long sampleWorldLight(SectionPos section) {
        AABB part = bounds().inflate(0.5).intersect(AABB.encapsulatingFullBlocks(section.origin(), section.origin().offset(15, 15, 15)).inflate(0.5));
        long result = 0;
        for (int point = 0; point < 27; point++) {
            result = result * 31 + sample(new Vec3(
                Mth.lerp(point % 3 / 2.0, part.minX, part.maxX), Mth.lerp(point / 3 % 3 / 2.0, part.minY, part.maxY),
                Mth.lerp(point / 9 / 2.0, part.minZ, part.maxZ)
            ));
        }
        return result;
    }

    private int sample(Vec3 host) {
        BlockPos at = BlockPos.containing(current.toWorld(host));
        return world.getBrightness(LightLayer.SKY, at) << 4 | world.getBrightness(LightLayer.BLOCK, at);
    }

    static boolean isHit(HitResult hit) {
        return hit != null && hit.getType() != HitResult.Type.MISS;
    }
}
