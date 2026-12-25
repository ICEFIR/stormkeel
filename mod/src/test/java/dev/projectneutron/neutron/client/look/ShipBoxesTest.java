package dev.projectneutron.neutron.client.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class ShipBoxesTest {
    /** Stored far away, as ships are; 200 blocks long, 20 high and 40 wide. */
    private static final BlockPos LOW = new BlockPos(20_480_000, 100, 20_480_000);
    private static final float TURN = 0.7f;
    private static final Vec3 EYE = new Vec3(1234.5, 90.0, -987.0);

    /** Her low corner stands at this place of the world. */
    private static SubLevelAdapter.DrawnShip ship(Vec3 corner) {
        return new SubLevelAdapter.DrawnShip(UUID.randomUUID(), new Object(), LOW, LOW.offset(199, 19, 39), List.of(),
            place -> place.subtract(corner).yRot(-TURN).add(Vec3.atLowerCornerOf(LOW)));
    }

    /** A block of hers as the camera sees it. */
    private static Vector3f seen(Vec3 corner, Matrix4f view, double x, double y, double z) {
        return view.transformPosition(new Vec3(x, y, z).yRot(TURN).add(corner).subtract(EYE).toVector3f());
    }

    private static boolean holds(Matrix4f way, Vector3f place) {
        Vector3f p = way.transformPosition(place);
        return p.x >= 0 && p.y >= 0 && p.z >= 0 && p.x <= 1 && p.y <= 1 && p.z <= 1;
    }

    @Test
    void whatBelongsToAShipIsFoundHoweverSheStandsAndTheCameraLooks() {
        Matrix4f view = new Matrix4f().rotateX(0.4f).rotateY(2.1f);
        Vec3 corner = EYE.add(150, 30, 80);
        List<Matrix4f> found = ShipBoxes.beyond(List.of(ship(corner)), EYE, view, 250);
        assertEquals(1, found.size());
        for (int x = 0; x <= 200; x += 20) {
            assertTrue(holds(found.getFirst(), seen(corner, view, x, 10, 20)), "block " + x);
        }
        for (double[] beside : new double[][] {{-12, 10, 20}, {212, 10, 20}, {100, -12, 20}, {100, 32, 20}, {100, 10, -12}, {100, 10, 52}}) {
            assertTrue(!holds(found.getFirst(), seen(corner, view, beside[0], beside[1], beside[2])), beside[0] + " " + beside[1] + " " + beside[2]);
        }
    }

    @Test
    void onlyThoseCountThatReachBeyondTheLand() {
        Vec3 corner = EYE.add(20, 0, 20);
        assertEquals(0, ShipBoxes.beyond(List.of(ship(corner)), EYE, new Matrix4f(), 300).size());
        assertEquals(1, ShipBoxes.beyond(List.of(ship(corner)), EYE, new Matrix4f(), 150).size());
    }

    /** Her corners are farther off than those of the boats round her. */
    @Test
    void whoStandsAboardKeepsTheirOwnShip() {
        List<SubLevelAdapter.DrawnShip> ships = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            ships.add(ship(EYE.add(30 + i, 40, 25)));
        }
        Vec3 own = EYE.subtract(new Vec3(100, 10, 20).yRot(TURN));
        ships.add(ship(own));
        List<Matrix4f> found = ShipBoxes.beyond(ships, EYE, new Matrix4f(), 90);
        assertEquals(ShipBoxes.MOST, found.size());
        for (int x = 0; x <= 200; x += 20) {
            assertTrue(holds(found.getFirst(), seen(own, new Matrix4f(), x, 10, 20)), "block " + x);
        }
    }

    @Test
    void ofManyTheNearestAreTaken() {
        List<SubLevelAdapter.DrawnShip> ships = new ArrayList<>();
        for (int i = 30; i > 0; i--) {
            ships.add(ship(EYE.add(0, 0, 400 * i)));
        }
        List<Matrix4f> found = ShipBoxes.beyond(ships, EYE, new Matrix4f(), 150);
        assertEquals(ShipBoxes.MOST, found.size());
        assertTrue(holds(found.getFirst(), seen(EYE.add(0, 0, 400), new Matrix4f(), 100, 10, 20)));
        assertTrue(holds(found.getLast(), seen(EYE.add(0, 0, 400 * ShipBoxes.MOST), new Matrix4f(), 100, 10, 20)));
    }
}
