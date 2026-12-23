package dev.projectneutron.ships;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import org.jetbrains.annotations.Nullable;

/**
 * Everything the players near ships are sent about them, counted in bytes for each player. What happens now goes out at
 * once, even beyond the limit: a block change that is dropped or late leaves a wrong ship, which is worse than a slow one.
 * Ships and things that come into sight wait in line and take what is left. While nothing is left they take a small amount
 * that is always theirs. So the limit holds for what waits, not for what happens.
 */
final class ShipFeed {
    /** For one player and tick, before compression: 1.3 MB a second. The piece that uses it up is still sent whole. */
    static final int BYTES_PER_TICK = 64 * 1024;
    /** However much happens, what waits always gets this much, or a busy ship would never arrive. */
    private static final int LEAST = 8 * 1024;

    private final ServerShips ships;
    private final Map<ServerPlayer, Integer> sent = new IdentityHashMap<>();
    /** For tests: the most each player was sent in one tick, how far what waited went beyond what was left, and the largest piece. */
    final Map<ServerPlayer, Integer> most = new IdentityHashMap<>();
    int furthestBeyond;
    int largestPiece;

    ShipFeed(ServerShips ships) {
        this.ships = ships;
    }

    /** Something has happened aboard. Clients ignore news of things they have not been told of yet. */
    void live(ServerShip ship, Packet<?> packet, @Nullable ServerPlayer except) {
        int size = -1;
        for (ServerPlayer watcher : ship.watchers) {
            if (watcher != except) {
                ShipNetwork.ToClient payload = new ShipNetwork.ToClient(ship.id, packet);
                size = size < 0 ? ShipNetwork.sizeOf(watcher, payload) : size;
                ShipNetwork.send(watcher, payload);
                sent.merge(watcher, size, Integer::sum);
            }
        }
    }

    /** Where a ship is, for one player. */
    void live(ServerPlayer watcher, CustomPacketPayload payload) {
        ShipNetwork.send(watcher, payload);
        sent.merge(watcher, ShipNetwork.sizeOf(watcher, payload), Integer::sum);
    }

    void watch(ServerShip ship, ServerPlayer player) {
        ship.unsent.put(player, new ArrayDeque<>(ship.chunks()));
    }

    void forget(ServerShip ship, ServerPlayer player) {
        ship.unsent.remove(player);
        ship.unpaired.remove(player);
    }

    /** Players who still wait for chunks get it with everything else aboard, once they have the blocks it stands on. */
    void cameAboard(ServerShip ship, int entityId) {
        for (ServerPlayer watcher : ship.watchers) {
            if (!ship.unsent.containsKey(watcher)) {
                ship.unpaired.computeIfAbsent(watcher, key -> new ArrayDeque<>()).add(entityId);
            }
        }
    }

    /**
     * Once per tick. A chunk is read when it is sent, so changes made while it waited are in it. The nearest ship goes
     * first, whole: nobody can board half a ship, and one in the distance must not hold up the boat beside you.
     */
    void sendWaiting(Collection<ServerPlayer> players, Collection<ServerShip> all) {
        for (ServerPlayer player : players) {
            List<ServerShip> waiting = all.stream().filter(ship -> ship.unsent.containsKey(player) || ship.unpaired.containsKey(player))
                .sorted(Comparator.comparingDouble(ship -> ship.distanceTo(player.position()))).toList();
            int live = sent.getOrDefault(player, 0);
            int left = Math.max(LEAST, BYTES_PER_TICK - live);
            int used = 0;
            for (ServerShip ship : waiting) {
                used += sendChunks(player, ship, left - used);
                used += sendEntities(player, ship, left - used);
            }
            furthestBeyond = Math.max(furthestBeyond, used - left);
            if (live + used > 0) {
                most.merge(player, live + used, Math::max);
            }
        }
        sent.clear();
        most.keySet().removeIf(player -> player.isRemoved() || player.hasDisconnected()); // Whoever dies comes back as another object.
    }

    private int sendChunks(ServerPlayer player, ServerShip ship, int budget) {
        Deque<ChunkPos> chunks = ship.unsent.get(player);
        if (chunks == null) {
            return 0;
        }
        int used = 0;
        for (Iterator<ChunkPos> it = chunks.iterator(); used < budget && it.hasNext();) {
            ChunkPos chunk = it.next();
            // Until a chunk ticks, Minecraft forgets to pass on changes of its light, so a new ship would stay dark.
            if (!ship.host.getChunkSource().isPositionTicking(chunk.toLong())) {
                continue;
            }
            it.remove();
            used += piece(player, ship, new ClientboundLevelChunkWithLightPacket(ship.host.getChunk(chunk.x, chunk.z), ship.host.getLightEngine(), null, null));
        }
        if (chunks.isEmpty()) {
            ship.unsent.remove(player);
            ship.unpaired.put(player, EntityTraffic.trackedAboard(ships, ship));
        }
        return used;
    }

    /** Each as it is now. What has left meanwhile is skipped. */
    private int sendEntities(ServerPlayer player, ServerShip ship, int budget) {
        Deque<Integer> entities = ship.unpaired.get(player);
        if (entities == null) {
            return 0;
        }
        int used = 0;
        while (used < budget && !entities.isEmpty()) {
            for (Packet<?> packet : EntityTraffic.introduce(ships, ship, player, entities.poll())) {
                used += piece(player, ship, packet);
            }
        }
        if (entities.isEmpty()) {
            ship.unpaired.remove(player);
        }
        return used;
    }

    private int piece(ServerPlayer player, ServerShip ship, Packet<?> packet) {
        ShipNetwork.ToClient payload = new ShipNetwork.ToClient(ship.id, packet);
        int size = ShipNetwork.sizeOf(player, payload);
        ShipNetwork.send(player, payload);
        largestPiece = Math.max(largestPiece, size);
        return size;
    }
}
