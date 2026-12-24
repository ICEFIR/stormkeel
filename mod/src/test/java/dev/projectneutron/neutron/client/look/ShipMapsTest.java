package dev.projectneutron.neutron.client.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.client.look.ShipMaps.Seen;
import dev.projectneutron.neutron.client.look.ShipMaps.Ship;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class ShipMapsTest {
    /** Ships are stored that far out, at negative places too. */
    private static final int FAR_OUT = 20_480_000;

    /** A chunk of which one section is full of whole blocks. */
    private record Column(Object chunk, long mark, int section) implements ShipMap.Column {
        @Override
        public boolean isEmpty(int sectionY) {
            return sectionY != section;
        }

        @Override
        public void halves(int sectionY, byte[] into) {
            Arrays.fill(into, (byte) 255);
        }
    }

    private final FakeMapCard card = new FakeMapCard();
    private long now;
    /** What one question for the time takes. */
    private long pace;
    private final ShipMaps maps = new ShipMaps(card, 2048, () -> now += pace);

    private static Ship ship(UUID id, Object self, int x, int chunks, Map<Long, ShipMap.Column> columns) {
        return new Ship(id, self, new BlockPos(x, 64, 0), new BlockPos(x + 16 * chunks - 1, 79, 15), columns, place -> place.add(x, 64, 0));
    }

    private static Map<Long, ShipMap.Column> columns(int x, int chunks) {
        Map<Long, ShipMap.Column> columns = new HashMap<>();
        for (int i = 0; i < chunks; i++) {
            columns.put(ChunkPos.asLong((x >> 4) + i, 0), new Column(new Object(), 0, 4));
        }
        return columns;
    }

    private List<Seen> look(Ship... ships) {
        now += ShipMaps.AGAIN;
        assertTrue(maps.asks());
        return maps.look(() -> List.of(ships), Vec3.ZERO, new Matrix4f());
    }

    private int solid(Seen seen) {
        return FakeMapCard.count(card.held.get(seen.cells()));
    }

    @Test
    void whatIsGoneCastsNoLonger() {
        for (int x : new int[] {0, FAR_OUT, -FAR_OUT}) {
            maps.at("level " + x);
            UUID id = UUID.randomUUID();
            Object self = new Object();
            Map<Long, ShipMap.Column> three = columns(x, 3), two = new HashMap<>(three);
            two.remove(ChunkPos.asLong((x >> 4) + 1, 0));
            assertEquals(3 * 32768, solid(look(ship(id, self, x, 3, three)).getFirst()));
            Seen less = look(ship(id, self, x, 3, two)).getFirst();
            assertEquals(2 * 32768, solid(less), "the middle chunk was unloaded");
            assertFalse(FakeMapCard.solid(card.held.get(less.cells()), 40, 3, 3));
            assertEquals(3 * 32768, solid(look(ship(id, self, x, 3, three)).getFirst()), "and came back");
        }
    }

    @Test
    void aChunkFilledAnewIsReadAgain() {
        UUID id = UUID.randomUUID();
        Object self = new Object(), chunk = new Object();
        long at = ChunkPos.asLong(0, 0);
        look(ship(id, self, 0, 1, Map.of(at, new Column(chunk, 7, 4))));
        int writes = card.writes;
        look(ship(id, self, 0, 1, Map.of(at, new Column(chunk, 7, 4))));
        assertEquals(writes, card.writes, "nothing has changed");
        Seen seen = look(ship(id, self, 0, 1, Map.of(at, new Column(chunk, 8, 9)))).getFirst();
        assertEquals(0, solid(seen), "the same chunk, but its section is elsewhere now");
        seen = look(ship(id, self, 0, 1, Map.of(at, new Column(new Object(), 8, 4)))).getFirst();
        assertEquals(32768, solid(seen), "another chunk with the same mark");
    }

    @Test
    void anotherShipWithTheSameNameBeginsAnew() {
        UUID id = UUID.randomUUID();
        look(ship(id, new Object(), 0, 2, columns(0, 2)));
        Seen seen = look(ship(id, new Object(), 0, 2, columns(0, 1))).getFirst();
        assertEquals(32768, solid(seen));
        assertEquals(2, card.held.size(), "and the old map is given back");
    }

    @Test
    void nothingIsHeldWithoutNeed() {
        maps.at("overworld");
        look(ship(UUID.randomUUID(), new Object(), 0, 2, columns(0, 2)), ship(UUID.randomUUID(), new Object(), 160, 1, columns(160, 1)));
        assertEquals(4, card.held.size());
        maps.at("overworld");
        assertEquals(4, card.held.size());
        maps.at("nether");
        assertEquals(0, card.held.size(), "another level, even if no shadow is drawn there");
        look(ship(UUID.randomUUID(), new Object(), 0, 1, columns(0, 1)));
        maps.at(null);
        assertEquals(0, card.held.size(), "no shadows wanted any more");
        look(ship(UUID.randomUUID(), new Object(), 0, 1, columns(0, 1)));
        look();
        assertEquals(0, card.held.size(), "the ship has gone");
    }

    @Test
    void allMapsTogetherStayInTheirRoom() {
        List<Ship> fleet = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            Map<Long, ShipMap.Column> ends = new HashMap<>(columns(0, 1));
            ends.put(ChunkPos.asLong(95, 95), new Column(new Object(), 0, 4));
            fleet.add(new Ship(UUID.randomUUID(), new Object(), new BlockPos(0, 64, 0), new BlockPos(1535, 319, 1535), ends, place -> place));
        }
        List<Seen> seen = look(fleet.toArray(Ship[]::new));
        assertTrue(!seen.isEmpty() && seen.size() <= ShipMaps.SHIPS);
        long bytes = card.held.values().stream().mapToLong(one -> one.numbers().length).sum() * 4;
        assertTrue(bytes <= 4 * MapRoom.ALL, "even with a whole number for each byte of the coarse level");
        for (Seen one : seen) {
            assertTrue(solid(one) > 0, "thin and wide ships cast too, in coarser cells");
        }
    }

    @Test
    void sayWhenTheyWillTouchTheCard() {
        pace = ShipMaps.READS;
        Ship one = ship(UUID.randomUUID(), new Object(), 0, 2, columns(0, 2));
        look(one);
        assertTrue(maps.asks(), "the second chunk still waits");
        maps.look(() -> List.of(one), Vec3.ZERO, new Matrix4f());
        pace = 0;
        int writes = card.writes;
        assertFalse(maps.asks());
        maps.look(() -> {
            throw new AssertionError("no refresh is due");
        }, Vec3.ZERO, new Matrix4f());
        assertEquals(writes, card.writes);
    }

    @Test
    void noRoomForTheSecondTextureLeavesNothingBehind() {
        card.failsAt = 2;
        assertThrows(IllegalStateException.class, () -> look(ship(UUID.randomUUID(), new Object(), 0, 1, columns(0, 1))));
        assertEquals(0, card.held.size());
    }

    @Test
    void aFaultInALaterFrameIsToldAndAllCanBeGivenBack() {
        UUID id = UUID.randomUUID();
        Object self = new Object();
        look(ship(id, self, 0, 2, columns(0, 2)));
        card.faulty = true;
        assertThrows(IllegalStateException.class, () -> look(ship(id, self, 0, 2, columns(0, 2))));
        maps.release();
        assertEquals(0, card.held.size());
    }

    @Test
    void theLastShipGetsOnWhileTheFirstNeverEnds() {
        pace = ShipMaps.READS;   // time is up after a single section
        UUID busy = UUID.randomUUID(), small = UUID.randomUUID();
        Object one = new Object(), two = new Object();
        Map<Long, ShipMap.Column> still = columns(3200, 1);
        Seen last = null;
        for (int frame = 0; frame < 8; frame++) {
            // the large one has all its chunks new every time
            for (Seen seen : look(ship(busy, one, 0, 100, columns(0, 100)), ship(small, two, 320, 1, still(still)))) {
                if (seen.size().x < 100) {
                    last = seen;
                }
            }
        }
        assertEquals(32768, solid(last));
    }

    private static Map<Long, ShipMap.Column> still(Map<Long, ShipMap.Column> from) {
        return Map.of(ChunkPos.asLong(20, 0), from.values().iterator().next());
    }

    @Test
    void farOutAHalfBlockIsStillAHalfBlock() {
        for (int x : new int[] {0, FAR_OUT, -FAR_OUT}) {
            maps.at("place " + x);
            Seen seen = look(ship(UUID.randomUUID(), new Object(), x, 1, columns(x, 1))).getFirst();
            Vector3f cell = seen.toCells().transformPosition(new Vector3f(3.25f, 1.5f, 2.75f));
            assertEquals(new Vector3f(6.5f, 3.0f, 5.5f), cell, "at " + x);
        }
    }
}
