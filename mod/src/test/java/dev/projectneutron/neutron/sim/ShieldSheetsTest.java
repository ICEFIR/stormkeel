package dev.projectneutron.neutron.sim;

import dev.projectneutron.neutron.sim.ShieldSheets.Sheet;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShieldSheetsTest {
    /** The Mountainmover, one about as large as Kraganvil, a cruiser, a gunboat, a skiff, a boat, and one that lies the other way. */
    private static final Vec3[] SHIPS = {new Vec3(84.5, 23.5, 36), new Vec3(165, 55, 60), new Vec3(210, 60, 75), new Vec3(60, 15, 17), new Vec3(30, 8, 9), new Vec3(12, 3.5, 4), new Vec3(6, 2, 2.5), new Vec3(36, 23.5, 84.5)};

    @Test
    void theApprovedShipHasTheApprovedSheets() {
        List<Sheet> sheets = ShieldSheets.round(SHIPS[0]);
        assertEquals(28, sheets.size());
        for (Sheet sheet : sheets) {
            assertEquals(44.0, sheet.width(), 1.0e-9);
            assertEquals(52.0, sheet.height(), 1.0e-9);
        }
        for (Vec3 middle : new Vec3[] {new Vec3(-72, -1, 49), new Vec3(24, -1, -49), new Vec3(103, -1, 24), new Vec3(-24, 34, 28), new Vec3(72, -36, -28)}) {
            assertTrue(sheets.stream().anyMatch(sheet -> sheet.middle().distanceTo(middle) < 1.0e-9), "one must stand at " + middle);
        }
    }

    @Test
    void everyShipHasAFewThatTouchNeitherHerNorEachOther() {
        for (Vec3 half : SHIPS) {
            List<Sheet> sheets = ShieldSheets.round(half);
            assertTrue(sheets.size() >= 6 && sheets.size() <= 30, half + " has " + sheets.size());
            List<List<Vec3>> places = new ArrayList<>();
            for (Sheet sheet : sheets) {
                assertEquals(1.0, sheet.right().cross(sheet.up()).dot(sheet.out()), 1.0e-9);
                assertTrue(sheet.middle().dot(sheet.out()) > 0.0, "it must look away from her");
                List<Vec3> own = new ArrayList<>();
                for (int i = 0; i <= 12; i++) {
                    for (int k = 0; k <= 12; k++) {
                        Vec3 at = sheet.middle().add(sheet.right().scale(sheet.width() * (i / 12.0 - 0.5))).add(sheet.up().scale(sheet.height() * (k / 12.0 - 0.5)));
                        own.add(at);
                        assertTrue(Math.abs(at.x) > half.x + 2.0 || Math.abs(at.y) > half.y + 2.0 || Math.abs(at.z) > half.z + 2.0, half + ": one touches the ship at " + at);
                    }
                }
                for (List<Vec3> other : places) {
                    double least = own.stream().mapToDouble(a -> other.stream().mapToDouble(a::distanceTo).min().orElseThrow()).min().orElseThrow();
                    assertTrue(least > 2.0, half + ": two are only " + least + " apart");
                }
                places.add(own);
            }
        }
    }
}
