package dev.projectneutron.neutron.net;

import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import dev.projectneutron.neutron.life.Alone;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayerSyncStateTest {
    private static final int BUDGET = 4096;

    /** Applies payloads as a client does, after a trip through the codec. */
    private final Map<Long, UUID> client = new HashMap<>();

    private void receive(PlayerSyncState.ShipNews news) {
        NeutronShipIdsPayload payload = new NeutronShipIdsPayload(news.more().stream().map(id -> new NeutronShipIdsPayload.Entry(id, new UUID(id, -id))).toList(), news.noLonger());
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        NeutronShipIdsPayload.STREAM_CODEC.encode(buf, payload);
        assertTrue(buf.readableBytes() <= news.bytes(), "the budget must cover the encoded size");
        NeutronShipIdsPayload decoded = NeutronShipIdsPayload.STREAM_CODEC.decode(buf);
        assertEquals(payload, decoded);
        decoded.retired().forEach(client::remove);
        decoded.ships().forEach(ship -> client.put(ship.id(), ship.shipUuid()));
    }

    private static Map<Long, UUID> ships(int count) {
        Map<Long, UUID> ships = new HashMap<>();
        for (long id = 1; id <= count; id++) {
            ships.put(id, new UUID(id, -id));
        }
        return ships;
    }

    private int ticksToMatch(PlayerSyncState sync, Map<Long, UUID> tracked) {
        for (int tick = 0; tick < 1000; tick++) {
            if (client.equals(tracked)) {
                return tick;
            }
            sync.beginTick(BUDGET);
            PlayerSyncState.ShipNews payload = sync.syncShips(new LongOpenHashSet(tracked.keySet()));
            assertTrue(payload.bytes() <= PlayerSyncState.SHIP_ID_BYTES_PER_TICK, "tick " + tick + " is over its share");
            assertTrue(sync.remainingBytes() >= BUDGET - PlayerSyncState.SHIP_ID_BYTES_PER_TICK);
            receive(payload);
        }
        throw new AssertionError("client never caught up");
    }

    @Test
    void whoMovesIsToldWhichShieldsAreAroundNow() {
        PlayerSyncState sync = new PlayerSyncState(Alone.life());
        Vec3 home = new Vec3(20_000_000.5, 70, 0);
        assertTrue(sync.needsShields(Level.OVERWORLD, home));
        assertFalse(sync.needsShields(Level.OVERWORLD, home));
        assertFalse(sync.needsShields(Level.OVERWORLD, home.add(7.9, 0, 0)));
        assertTrue(sync.needsShields(Level.OVERWORLD, home.add(8, 0, 0)));
        assertFalse(sync.needsShields(Level.OVERWORLD, home.add(15.9, 0, 0)), "it counts from the last look");
        assertTrue(sync.needsShields(Level.NETHER, home.add(15.9, 0, 0)));
    }

    @Test
    void thousandsOfShipsArriveAndRetireWithinTheTickShare() {
        PlayerSyncState sync = new PlayerSyncState(Alone.life());
        Map<Long, UUID> tracked = ships(5000);
        assertTrue(ticksToMatch(sync, tracked) > 1, "5000 ships must be spread over ticks");
        ticksToMatch(sync, Map.of());
        assertFalse(sync.knows(1L));

        sync.beginTick(BUDGET);
        int changes = sync.shipChanges();
        assertTrue(sync.syncShips(LongSet.of()).isEmpty() && sync.shipChanges() == changes, "an unchanged player costs nothing");
        assertEquals(BUDGET, sync.remainingBytes());
    }

    /** Whoever flies fast past one group of ships after another must not know more and more of them. */
    @Test
    void shipsLeftBehindAreForgottenAsFastAsNewOnesAreTold() {
        PlayerSyncState sync = new PlayerSyncState(Alone.life());
        int around = 300;
        for (long tick = 0; tick < 2000; tick++) {
            LongOpenHashSet tracked = new LongOpenHashSet();
            for (long id = 1; id <= around; id++) {
                tracked.add(tick * 42 + id);
            }
            sync.beginTick(BUDGET);
            receive(sync.syncShips(tracked));
            assertTrue(client.size() <= around + 42, "in tick " + tick + " the client still knows " + client.size());
        }
        assertTrue(client.size() > around / 2, "it must be told of those around, but knows " + client.size());
    }

    @Test
    void moreShipsThanAPlayerMayKnowAreNotShown() {
        PlayerSyncState sync = new PlayerSyncState(Alone.life());
        LongOpenHashSet tracked = new LongOpenHashSet(ships(PlayerSyncState.MOST_SHIPS + 10).keySet());
        for (int tick = 0; tick < 1000; tick++) {
            sync.beginTick(BUDGET);
            receive(sync.syncShips(tracked));
        }
        assertEquals(PlayerSyncState.MOST_SHIPS, client.size());
        long unknown = tracked.longStream().filter(ship -> !sync.knows(ship)).findFirst().orElseThrow();
        receive(sync.introduceShips(Set.of(unknown), Set.of(), tracked));
        assertFalse(sync.knows(unknown), "there is no room, and both sides must agree on that");
        assertEquals(PlayerSyncState.MOST_SHIPS, client.size());

        long left = tracked.longStream().filter(sync::knows).findFirst().orElseThrow();
        tracked.remove(left);
        sync.beginTick(0);
        receive(sync.introduceShips(Set.of(unknown), Set.of(), tracked));
        assertTrue(sync.knows(unknown) && !sync.knows(left), "a critical cue takes the place of a ship that is out of sight");
        assertEquals(PlayerSyncState.MOST_SHIPS, client.size());
    }

    @Test
    void criticalCuesBringTheirShipAlongWithoutBudget() {
        PlayerSyncState sync = new PlayerSyncState(Alone.life());
        sync.beginTick(0);
        receive(sync.introduceShips(Set.of(1L), Set.of(1L, 2L), new LongOpenHashSet(ships(2).keySet())));
        assertEquals(1, sync.shipChanges(), "whoever tells of ships must learn that there are others");
        assertTrue(sync.knows(1L), "a critical cue must introduce its ship");
        assertFalse(sync.knows(2L), "a cosmetic cue must not exceed the budget");

        sync.beginTick(BUDGET);
        receive(sync.introduceShips(Set.of(), Set.of(2L, 3L), new LongOpenHashSet(ships(2).keySet())));
        assertTrue(sync.knows(2L));
        assertFalse(sync.knows(3L), "a ship the player does not track must stay unknown");
        assertEquals(ships(2), client);
    }
}
