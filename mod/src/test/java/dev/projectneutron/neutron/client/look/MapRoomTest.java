package dev.projectneutron.neutron.client.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MapRoomTest {
    private static final int WIDEST = 2048;

    @Test
    void eightFlagshipsFitInHalfBlocks() {
        long left = MapRoom.ALL;
        for (int i = 0; i < 8; i++) {
            assertEquals(1, MapRoom.scale(320, 80, 128, left, WIDEST));
            left -= MapRoom.bytes(320, 80, 128, 1);
        }
        assertTrue(left > 0);
    }

    @Test
    void aThinWideShipGetsCoarserCellsAndNeverMoreThanTheRoom() {
        // In half blocks this one alone would ask for 864 MiB.
        int scale = MapRoom.scale(1536, 384, 1536, MapRoom.ALL, WIDEST);
        assertTrue(scale > 1);
        assertTrue(MapRoom.bytes(1536, 384, 1536, scale) <= MapRoom.ALL);
        assertTrue(MapRoom.bytes(1536, 384, 1536, scale / 2) > MapRoom.ALL, "the finest that fits");
    }

    @Test
    void whatDoesNotFitGetsNone() {
        assertEquals(0, MapRoom.scale(16, 16, 16, 10, WIDEST));
        assertEquals(0, MapRoom.scale(Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, MapRoom.ALL, WIDEST));
        assertEquals(0, MapRoom.scale(100_000, 16, 16, MapRoom.ALL, WIDEST), "longer than any texture");
        assertEquals(2, MapRoom.scale(4096, 16, 16, MapRoom.ALL, WIDEST), "the card's own limit counts too");
    }

    @Test
    void isWhatAMapReallyTakes() {
        for (int scale : new int[] {1, 2, 4, 8}) {
            BlockBits bits = new BlockBits(Math.ceilDiv(336, scale), Math.ceilDiv(80, scale), Math.ceilDiv(144, scale));
            assertEquals(4L * bits.cells.length + bits.coarse.length, MapRoom.bytes(336, 80, 144, scale));
        }
    }
}
