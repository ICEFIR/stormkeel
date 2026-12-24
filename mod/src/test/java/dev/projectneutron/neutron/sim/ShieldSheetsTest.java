package dev.projectneutron.neutron.sim;

import dev.projectneutron.neutron.sim.ShieldSheets.Sheet;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShieldSheetsTest {
    /** Bodies round the Mountainmover, the Leviathan and a small ship, one that lies the other way, a cube, and a flat one. */
    private static final Vec3[] BODIES = {new Vec3(114, 29.625, 46), new Vec3(119.25, 36.5, 40.75), new Vec3(29, 9.625, 14.125), new Vec3(46, 29.625, 114), new Vec3(60, 60, 60), new Vec3(100, 6, 9)};

    /** The same table is in {@code shield_sheets_tests.rs}: bodies, and all numbers of their sheets added up with weights. */
    @Test
    void rustHasTheSameSheets() {
        double[] sums = {122993.690017, 127494.373237, 33647.609031, 127125.817718, 112482.246144, 96367.062101};
        for (int n = 0; n < BODIES.length; n++) {
            List<Sheet> sheets = new ShieldSheets(BODIES[n]).all();
            List<Double> numbers = new ArrayList<>();
            for (Sheet s : sheets) {
                for (Vec3 v : new Vec3[] {s.middle(), s.right(), s.up(), s.out()}) {
                    numbers.addAll(List.of(v.x, v.y, v.z));
                }
                for (double[] edge : s.edges()) {
                    numbers.addAll(List.of(edge[0], edge[1], edge[2]));
                }
            }
            double sum = 0.0;
            for (int i = 0; i < numbers.size(); i++) {
                sum += (i % 97 + 1) * numbers.get(i);
            }
            assertEquals(26, sheets.size());
            assertEquals(sums[n], sum, 1.0e-5, BODIES[n].toString());
        }
    }

    /** A place before a sheet, beside it and behind it. */
    @Test
    void itKnowsWhatLiesBeforeAndBehindThem() {
        ShieldSheets sheets = new ShieldSheets(BODIES[0]);
        Sheet side = sheets.all().stream().filter(s -> s.out().z > 0.99).findFirst().orElseThrow();
        Vec3 before = side.middle().add(side.out().scale(3.0));
        assertTrue(sheets.isBefore(before) && !sheets.holds(before));
        assertTrue(sheets.isBefore(new Vec3(63.84, 2, 49)), "a sheet may be pushed into the gap");
        assertTrue(sheets.holds(Vec3.ZERO) && !sheets.isBefore(Vec3.ZERO));
        assertEquals(sheets.all().indexOf(side), sheets.at(side.middle().add(side.right().scale(9.0))));
    }

    /** Small ones have finer gaps, and a very flat one as well. */
    @Test
    void aSmallShieldIsFiner() {
        assertEquals(1.0, new ShieldSheets(BODIES[0]).fineness());
        assertEquals(29.0 / 81.0, new ShieldSheets(BODIES[2]).fineness(), 1.0e-9);
        assertEquals(1.0, new ShieldSheets(BODIES[5]).fineness(), "it counts as a quarter as high as it is long");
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
}
