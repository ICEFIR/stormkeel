package dev.projectneutron.ships;

import com.google.common.collect.Iterables;
import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.actors.seat.SeatEntity;
import com.simibubi.create.content.contraptions.glue.SuperGlueEntity;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import net.neoforged.neoforge.network.bundle.PacketAndPayloadAcceptor;
import org.jetbrains.annotations.Nullable;

/**
 * Moves entities between the world and the ship they stand on. Aboard, an entity really lives in the host level:
 * vanilla physics, mob paths, hoppers and Create see it there, and "down" is the deck's down. Players are the
 * exception; they stay in the world and are carried by {@link ServerShips}.
 *
 * <p>Who owns what: every loose thing is in exactly one level at a time, and that level alone ticks, saves and sends it.
 * It changes hands here and nowhere else. On the way out the ship's {@link CargoLedger} owns it until the world has it,
 * nearly always within the same tick. What is fixed to blocks belongs to the level of those blocks and never changes hands.
 */
final class EntityTraffic {
    /** Room above the hull that still counts as aboard. */
    private static final double HEAD_ROOM = 3;
    /** An entity leaves a little outside where it may board, so it cannot flicker on the edge. */
    private static final double EDGE = 0.5;
    /** Things that appear this close to a rider were dropped by them and share their motion. */
    private static final double DROP_DISTANCE = 2.5;

    private EntityTraffic() {}

    static void tick(ServerShips ships) {
        startTracking(ships);
        for (Entity entity : aboard(ships)) {
            ServerShip ship = ships.byHostPos(entity.getX(), entity.getZ());
            if (ship != null && !entity.isPassenger() && !staysWithBlocks(entity)
                && !space(ship).inflate(entity.tickCount < 2 ? 0 : EDGE).contains(entity.position())) { // Born outside: never was aboard.
                disembark(entity, ship);
            }
        }
        for (ServerShip ship : ships.all()) {
            if (ship.removal != null) {
                continue;
            }
            board(ship);
            ships.riders(ship).forEach(EntityTraffic::pickUp);
        }
    }

    private static List<Entity> aboard(ServerShips ships) {
        List<Entity> list = new ArrayList<>();
        ships.host().getAllEntities().forEach(list::add);
        return list;
    }

    static AABB space(ServerShip ship) {
        return ship.hostBounds().expandTowards(0, HEAD_ROOM, 0);
    }

    /** Contraptions are blocks in motion; glue, seats, paintings and frames hold on to blocks. */
    private static boolean staysWithBlocks(Entity entity) {
        return entity instanceof AbstractContraptionEntity || entity instanceof SuperGlueEntity || entity instanceof SeatEntity
            || entity instanceof HangingEntity;
    }

    // --- World to ship. ---

    private static void board(ServerShip ship) {
        ServerLevel world = ship.worldLevel();
        for (Entity entity : world.getEntities((Entity) null, worldBox(ship), entity -> mayBoard(entity) && isLanding(entity, ship))) {
            ShipPose pose = ship.pose();
            Vec3 hostPos = pose.toHost(entity.position());
            Vec3 velocity = pose.directionToHost(entity.getDeltaMovement().subtract(ship.velocityAt(hostPos)));
            List<CompoundTag> before = entity.getSelfAndPassengers().map(EntityTraffic::alone).toList();
            Entity boarded = entity.changeDimension(new DimensionTransition(
                ship.host, hostPos, velocity, entity.getYRot() - pose.yawDegrees(), entity.getXRot(), DimensionTransition.DO_NOTHING
            ));
            if (boarded != null && !boarded.isRemoved()) {
                // Vanilla does not look whether the level took them. Whom it refused is in neither now, and goes back.
                before.stream().filter(each -> each.hasUUID("UUID") && ship.host.getEntity(each.getUUID("UUID")) == null
                    && world.getEntity(each.getUUID("UUID")) == null).forEach(ship.cargo::put);
            }
        }
    }

    private static CompoundTag alone(Entity entity) {
        CompoundTag tag = new CompoundTag();
        entity.saveAsPassenger(tag);
        tag.remove("Passengers");
        return tag;
    }

    private static boolean mayBoard(Entity entity) {
        return !entity.isPassenger() && !(entity instanceof Player)
            && !Iterables.any(entity.getIndirectPassengers(), Player.class::isInstance)
            && !(entity instanceof LightningBolt) && !staysWithBlocks(entity);
    }

    /** It touches the hull, or will within a tick. Flying past does not count. */
    private static boolean isLanding(Entity entity, ServerShip ship) {
        Vec3 hostPos = ship.pose().toHost(entity.position());
        if (!space(ship).contains(hostPos) || !ship.host.isPositionEntityTicking(BlockPos.containing(hostPos))) {
            return false;
        }
        Vec3 approach = ship.pose().directionToHost(entity.getDeltaMovement().subtract(ship.velocityAt(hostPos)));
        AABB swept = entity.getDimensions(entity.getPose()).makeBoundingBox(hostPos).inflate(0.1).expandTowards(approach);
        return ship.host.getBlockCollisions(null, swept).iterator().hasNext();
    }

    private static AABB worldBox(ServerShip ship) {
        AABB space = space(ship);
        AABB box = null;
        for (double x : new double[] {space.minX, space.maxX}) {
            for (double y : new double[] {space.minY, space.maxY}) {
                for (double z : new double[] {space.minZ, space.maxZ}) {
                    Vec3 corner = ship.pose().toWorld(new Vec3(x, y, z));
                    box = box == null ? new AABB(corner, corner) : box.minmax(new AABB(corner, corner));
                }
            }
        }
        return box;
    }

    /** What a rider throws, or drops on death, starts aboard: its speed is meant relative to the deck. */
    static void onJoinWorld(EntityJoinLevelEvent event) {
        Entity entity = event.getEntity();
        if (event.loadedFromDisk() || !(event.getLevel() instanceof ServerLevel) || event.getLevel() instanceof ShipHostLevel
            || !(entity instanceof ItemEntity || entity instanceof ExperienceOrb) || entity.tickCount > 0) {
            return;
        }
        for (ServerShip ship : ServerShips.get().all()) {
            Vec3 hostPos = ship.pose().toHost(entity.position());
            boolean byRider = ship.removal == null && ship.world == event.getLevel().dimension() && space(ship).contains(hostPos)
                && ServerShips.get().riders(ship).stream().anyMatch(rider -> rider.feet().closerThan(hostPos, DROP_DISTANCE));
            if (byRider) {
                event.setCanceled(true);
                entity.level = ship.host;
                entity.setPos(hostPos);
                entity.setDeltaMovement(ship.pose().directionToHost(entity.getDeltaMovement()));
                if (!ship.host.addFreshEntity(entity) && !entity.isRemoved()) {
                    ship.cargo.take(entity);
                }
                return;
            }
        }
    }

    // --- Ship to world. ---

    /** If something does not let it go, it stays aboard. */
    private static void disembark(Entity entity, ServerShip ship) {
        ServerLevel world = ship.worldLevel();
        if (!CommonHooks.onTravelToDimension(entity, world.dimension()) || ship.cargo.take(entity)) {
            return;
        }
        ShipPose pose = ship.pose(); // Fishing hooks and the like are never saved, so they cannot be written down.
        Vec3 velocity = pose.directionToWorld(entity.getDeltaMovement()).add(ship.velocityAt(entity.position()));
        entity.changeDimension(new DimensionTransition(
            world, pose.toWorld(entity.position()), velocity, entity.getYRot() + pose.yawDegrees(), entity.getXRot(), DimensionTransition.DO_NOTHING
        ));
    }

    // --- Riders. ---

    /** Vanilla's own pick-up, run with the player standing at their place on the deck. */
    static void pickUp(ShipPlayer rider) {
        ServerPlayer player = rider.player();
        ServerShip ship = rider.ridden();
        if (player.isSpectator() || player.isDeadOrDying()) {
            return;
        }
        AABB reach = player.getDimensions(player.getPose()).makeBoundingBox(rider.feet()).inflate(1, 0.5, 1);
        List<Entity> near = ship.host.getEntities((Entity) null, reach);
        if (!near.isEmpty()) {
            ShipFrame.runOnDeck(player, ship, rider.feet(), () -> near.forEach(entity -> {
                if (!entity.isRemoved()) {
                    entity.playerTouch(player);
                }
            }));
        }
    }

    /** A player cannot sit on something in another level; vanilla would try. */
    static void onMount(EntityMountEvent event) {
        if (event.isMounting() && event.getEntityMounting() instanceof Player && event.getEntityBeingMounted().level() instanceof ShipHostLevel) {
            event.setCanceled(true);
        }
    }

    // --- Tracking: the relay sees every entity of its ship, at any distance. ---

    private static void startTracking(ServerShips ships) {
        for (ChunkMap.TrackedEntity tracked : ships.host().getChunkSource().chunkMap.entityMap.values()) {
            ServerShip ship = ships.byHostPos(tracked.entity.getX(), tracked.entity.getZ());
            if (ship != null && tracked.seenBy.add(ship.relay.connection)) {
                ship.relay.deaf = true;
                try {
                    tracked.serverEntity.addPairing(ship.relay);
                } finally {
                    ship.relay.deaf = false;
                }
                ships.feed.cameAboard(ship, tracked.entity.getId());
            }
        }
    }

    /** The ids of everything aboard, for a player who has just come into sight. */
    static Deque<Integer> trackedAboard(ServerShips ships, ServerShip ship) {
        Deque<Integer> aboard = new ArrayDeque<>();
        for (ChunkMap.TrackedEntity tracked : ships.host().getChunkSource().chunkMap.entityMap.values()) {
            if (isOf(ships, tracked, ship)) {
                aboard.add(tracked.entity.getId());
            }
        }
        return aboard;
    }

    /** What a player has to be told to know one of them as it is now. */
    static List<Packet<? super ClientGamePacketListener>> introduce(ServerShips ships, ServerShip ship, ServerPlayer player, int entityId) {
        List<Packet<? super ClientGamePacketListener>> packets = new ArrayList<>();
        ChunkMap.TrackedEntity tracked = ships.host().getChunkSource().chunkMap.entityMap.get(entityId);
        if (tracked != null && isOf(ships, tracked, ship)) {
            tracked.serverEntity.sendPairingData(player, new PacketAndPayloadAcceptor<>(packets::add));
        }
        return packets;
    }

    private static boolean isOf(ServerShips ships, ChunkMap.TrackedEntity tracked, ServerShip ship) {
        return ships.byHostPos(tracked.entity.getX(), tracked.entity.getZ()) == ship && tracked.seenBy.contains(ship.relay.connection);
    }
}
