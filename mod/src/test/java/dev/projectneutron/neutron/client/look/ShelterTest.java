package dev.projectneutron.neutron.client.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

class ShelterTest {
    /** A deck at 4, and above a part of it a roof at 12. */
    private static BlockBits ship(int roofFrom, int roofTo) {
        BlockBits bits = new BlockBits(64, 32, 64);
        for (int x = 0; x < 64; x++) {
            for (int z = 0; z < 64; z++) {
                bits.set(x, 4, z, 255);
                if (x >= roofFrom && x < roofTo && z >= roofFrom && z < roofTo) {
                    bits.set(x, 12, z, 255);
                }
            }
        }
        return bits;
    }

    /** The watcher at a place in blocks, the ship turned by an angle about the axis along which she flies. */
    private static Matrix4f at(double x, double y, double z, float leans) {
        return new Matrix4f().translation((float) (2 * x), (float) (2 * y), (float) (2 * z)).rotateX(leans).scale(2.0f);
    }

    @Test
    void aRoomIsOneAndTheOpenDeckIsNone() {
        BlockBits ship = ship(8, 56);
        assertEquals(1.0f, Shelter.of(ship, at(32, 7, 32, 0)));
        assertEquals(1.0f, Shelter.of(ship, at(32, 7, 32, 0.2f)), "she leans");
        assertEquals(0.0f, Shelter.of(ship, at(3, 7, 3, 0)));
        assertEquals(0.0f, Shelter.of(ship, at(32, 14, 32, 0)), "on the roof");
        assertEquals(0.0f, Shelter.of(ship, at(-20, 7, 32, 0)), "beside the ship");
        assertEquals(0.0f, Shelter.of(ship, at(32, 1, 32, 0)) - 1.0f, "below deck");
    }

    @Test
    void underANarrowWingOneIsStillOutside() {
        assertEquals(0.0f, Shelter.of(ship(30, 34), at(32, 7, 32, 0)));
    }

    @Test
    void onTheWayInItGrowsAndNeverFallsBack() {
        BlockBits ship = ship(20, 64);
        float before = 0.0f;
        for (double x = 10; x < 40; x += 0.25) {
            float now = Shelter.of(ship, at(x, 7, 42, 0));
            assertTrue(now >= before, "at " + x);
            before = now;
        }
        assertEquals(1.0f, before);
    }
}
