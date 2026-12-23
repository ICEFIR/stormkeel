package dev.projectneutron.neutron.net;

import io.netty.buffer.Unpooled;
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

    private void receive(NeutronShipIdsPayload payload) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        NeutronShipIdsPayload.STREAM_CODEC.encode(buf, payload);
        assertTrue(buf.readableBytes() <= payload.wireBytes(), "the budget must cover the encoded size");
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
            NeutronShipIdsPayload payload = sync.syncShips(tracked);
            assertTrue(payload.wireBytes() <= PlayerSyncState.SHIP_ID_BYTES_PER_TICK, "tick " + tick + " is over its share");
            assertTrue(sync.remainingBytes() >= BUDGET - PlayerSyncState.SHIP_ID_BYTES_PER_TICK);
            receive(payload);
        }
        throw new AssertionError("client never caught up");
    }

    @Test
    void whoMovesIsToldWhichShieldsAreAroundNow() {
        PlayerSyncState sync = new PlayerSyncState();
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
        PlayerSyncState sync = new PlayerSyncState();
        Map<Long, UUID> tracked = ships(5000);
        assertTrue(ticksToMatch(sync, tracked) > 1, "5000 ships must be spread over ticks");
        ticksToMatch(sync, Map.of());
        assertFalse(sync.knows(1L));

        sync.beginTick(BUDGET);
        assertTrue(sync.syncShips(Map.of()).isEmpty(), "an unchanged player costs nothing");
        assertEquals(BUDGET, sync.remainingBytes());
    }

    @Test
    void criticalCuesBringTheirShipAlongWithoutBudget() {
        PlayerSyncState sync = new PlayerSyncState();
        sync.beginTick(0);
        receive(sync.introduceShips(Set.of(1L), Set.of(1L, 2L), ships(2)));
        assertTrue(sync.knows(1L), "a critical cue must introduce its ship");
        assertFalse(sync.knows(2L), "a cosmetic cue must not exceed the budget");

        sync.beginTick(BUDGET);
        receive(sync.introduceShips(Set.of(), Set.of(2L, 3L), ships(2)));
        assertTrue(sync.knows(2L));
        assertFalse(sync.knows(3L), "a ship the player does not track must stay unknown");
        assertEquals(ships(2), client);
    }

    @Test
    void snapshotsGoOutOnlyWhenTheyChange() {
        PlayerSyncState sync = new PlayerSyncState();
        sync.beginTick(BUDGET);
        var holo = new NeutronBattleSnapshotPayload.DrydockHoloDto(0L, 1f, 2f, 3f, 0.5f, 1);
        var snapshot = new NeutronBattleSnapshotPayload(1L, true, List.of(holo));
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        NeutronBattleSnapshotPayload.encode(buf, snapshot);
        assertTrue(buf.readableBytes() <= snapshot.wireBytes(), "the budget must cover the encoded size");

        assertTrue(sync.updateSnapshot(snapshot));
        assertEquals(BUDGET - snapshot.wireBytes(), sync.remainingBytes());
        assertFalse(sync.updateSnapshot(new NeutronBattleSnapshotPayload(2L, true, List.of(holo))));
        assertTrue(sync.updateSnapshot(new NeutronBattleSnapshotPayload(3L, true, List.of())));
    }
}
