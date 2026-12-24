package dev.projectneutron.neutron.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

class ShipLightTest {
    /** Places in and beside a small ship: she has the chunk from 0 to 15, and the client knows of none beside it. */
    private static final BlockPos ABOARD = new BlockPos(3, 127, 3), BESIDE = new BlockPos(-4, 127, 3);
    private static final int DARK = 0, DAY = LightTexture.pack(0, 15);

    /** What the game says of the light at some places; it says that all others are dark, also where it has no chunk. */
    private record Ship(Map<BlockPos, Integer> says) implements ShipLight.Places {
        @Override
        public boolean there(BlockPos at) {
            return at.getX() >= 0 && at.getX() < 16;
        }

        @Override
        public int light(BlockPos at) {
            return says.getOrDefault(at, DARK);
        }
    }

    /** The muzzles of the Fae Queen were black: her turrets had broken off as small ships of their own, and the barrels reached beyond their chunks. */
    @Test
    void aPartBesideTheChunksOfItsShipIsNotBlack() {
        assertEquals(DAY, ShipLight.brightest(new Ship(Map.of()), true, List.of(BESIDE, BESIDE.north(), BESIDE.west(3))));
        assertEquals(DAY, ShipLight.brightest(new Ship(Map.of()), true, List.of(ABOARD, BESIDE)), "half of it aboard");
    }

    @Test
    void aClosedDarkRoomStaysDark() {
        assertEquals(DARK, ShipLight.brightest(new Ship(Map.of()), true, List.of(ABOARD, ABOARD.north(), ABOARD.below(20))));
        int lamp = LightTexture.pack(9, 0);
        assertEquals(lamp, ShipLight.brightest(new Ship(Map.of(ABOARD.north(), lamp)), true, List.of(ABOARD, ABOARD.north())), "with a lamp it has the light of the lamp");
    }

    @Test
    void theBrightestCounts() {
        assertEquals(LightTexture.pack(4, 7), ShipLight.brightest(new Ship(Map.of(ABOARD, LightTexture.pack(4, 2), ABOARD.east(), LightTexture.pack(1, 7))), true, List.of(ABOARD, ABOARD.east())));
    }

    /** Where a world has no sky, there is none to light a ship. */
    @Test
    void noSkyNoLight() {
        assertEquals(DARK, ShipLight.brightest(new Ship(Map.of()), false, List.of(BESIDE)));
    }
}
