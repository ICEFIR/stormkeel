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

    /** The same table is in {@code shield_sheets_tests.rs}: ships, how many sheets each has, and all numbers of these added up with weights. */
    @Test
    void rustHasTheSameSheets() {
        double[][] ships = {
            {84.5, 23.5, 36, 28, 78934.654558}, {165, 55, 60, 28, 139723.188649}, {210, 60, 75, 20, 137662.783681}, {60, 15, 17, 14, 35669.385221}, {12, 3.5, 4, 6, 8408.994277},
            {6, 2, 2.5, 6, 5586.221384}, {36, 23.5, 84.5, 28, 64535.297572}, {84.5, 84.5, 84.5, 24, 141275.645230}, {20, 150, 20, 22, 69639.907848},
        };
        for (double[] ship : ships) {
            List<Sheet> sheets = new ShieldSheets(new Vec3(ship[0], ship[1], ship[2])).all();
            double sum = 0.0;
            int i = 0;
            for (Sheet s : sheets) {
                for (Vec3 v : new Vec3[] {s.middle(), s.right(), s.up(), s.out(), new Vec3(s.width() / 2.0, s.height() / 2.0, (s.width() + s.height()) / 2.0 - s.edges()[1][2] * Math.sqrt(2.0))}) {
                    for (double number : new double[] {v.x, v.y, v.z}) {
                        sum += (i++ % 97 + 1) * number;
                    }
                }
            }
            assertEquals(ship[3], sheets.size());
            assertEquals(ship[4], sum, 1.0e-5);
        }
    }

    /** A place before a sheet, beside it and behind it. */
    @Test
    void itKnowsWhatLiesBeforeAndBehindThem() {
        ShieldSheets sheets = new ShieldSheets(SHIPS[0]);
        Sheet side = sheets.all().stream().filter(s -> s.middle().distanceTo(new Vec3(24, -1, 49)) < 1.0e-9).findFirst().orElseThrow();
        Vec3 before = side.middle().add(side.out().scale(3.0));
        assertTrue(sheets.isBefore(before) && !sheets.holds(before));
        assertTrue(sheets.isBefore(new Vec3(0, 5, 52)), "a sheet may be pushed into the gap");
        assertTrue(sheets.holds(Vec3.ZERO) && !sheets.isBefore(Vec3.ZERO));
        assertEquals(sheets.all().indexOf(side), sheets.at(side.middle().add(side.right().scale(9.0))));
    }

    /** As in Rust: only its real outline counts, also of one with slanted sides that stands aslant itself. */
    @Test
    void whatIsBesideASlantedEdgeIsBesideTheSheet() {
        Vec3 right = new Vec3(0.6, 0.0, 0.8);
        Vec3 up = new Vec3(0.0, 1.0, 0.0);
        Sheet trapezoid = Sheet.of(new Vec3(5, 6, 7), right, up, right.cross(up), new double[][] {{34, -10}, {34, 10}, {-34, 20}, {-34, -20}});
        double[][] over = {{0, 0}, {33, 9}, {-33, 19}, {-33, -19}, {0, 14}};
        double[][] beside = {{33, 12}, {0, 16}, {35, 0}, {-35, 0}, {0, -16}};
        for (double[] at : over) {
            assertTrue(trapezoid.past(trapezoid.middle().add(right.scale(at[0])).add(up.scale(at[1]))) < 0.0, "over it: " + at[0] + ", " + at[1]);
        }
        for (double[] at : beside) {
            assertTrue(trapezoid.past(trapezoid.middle().add(right.scale(at[0])).add(up.scale(at[1]))) > 0.0, "beside it: " + at[0] + ", " + at[1]);
        }
        assertEquals(1.0, trapezoid.past(trapezoid.middle().add(right.scale(35.0))), 1.0e-9);
        assertEquals(68.0, trapezoid.width());
        assertEquals(40.0, trapezoid.height());
    }

    @Test
    void theApprovedShipHasTheApprovedSheets() {
        List<Sheet> sheets = new ShieldSheets(SHIPS[0]).all();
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
            List<Sheet> sheets = new ShieldSheets(half).all();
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
