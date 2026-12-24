package dev.projectneutron.neutron.sim;

import dev.projectneutron.neutron.net.NeutronShieldsPayload.Hit;
import dev.projectneutron.neutron.sim.ShieldSheets.Sheet;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShieldSheetsTest {
    /** Bodies round the Mountainmover, the Leviathan and a small ship, one that lies the other way, a cube, a flat one, a tower, and a tiny one. */
    private static final Vec3[] BODIES = {
        new Vec3(112, 35.25, 43.5), new Vec3(108, 40.75, 42.75), new Vec3(28, 11, 13.5), new Vec3(43.5, 35.25, 112), new Vec3(60, 60, 60), new Vec3(100, 6, 9), new Vec3(12, 70, 15), new Vec3(5, 4.5, 4.25)
    };

    /** The same table is in {@code shield_sheets_tests.rs}: bodies, and all numbers of their sheets added up with weights. */
    @Test
    void rustHasTheSameSheets() {
        double[] sums = {174192.574140, 176129.328742, 48843.568956, 177778.646915, 172268.694302, 133157.270834, 91883.062371, 13191.620693};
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
            assertEquals(ShieldSheets.COUNT, sheets.size());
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
        assertTrue(sheets.isBefore(new Vec3(50, 0, 46.5)), "a sheet may be pushed into the gap");
        assertTrue(sheets.holds(Vec3.ZERO) && !sheets.isBefore(Vec3.ZERO));
    }

    /** What one sees is what holds: a sheet between a blow and a block, wherever it is now, and nothing in a gap. An oval has none. */
    @Test
    void aBlowReachesThroughAGapAndNotThroughASheet() {
        ShieldBody body = ShieldBody.ofSheets(new Vec3(0.0, 2.0, 0.0), BODIES[0]);
        Vec3 out = body.middle().add(50.0, 0.0, 44.5);
        Vec3 in = out.add(0.0, 0.0, -3.0);
        int nearest = -1;
        Vec2[] atRest = new Vec2[ShieldSheets.COUNT];
        Arrays.fill(atRest, Vec2.ZERO);
        // Along the side until it is before a gap: from there on a blow outside reaches a block inside.
        while (body.covers(out, in, atRest, false)) {
            out = out.add(0.05, 0.0, 0.0);
            in = in.add(0.05, 0.0, 0.0);
            assertTrue(out.x < BODIES[0].x, "there must be a gap");
        }
        out = out.add(1.5, 0.0, 0.0);
        in = in.add(1.5, 0.0, 0.0);
        assertTrue(!body.covers(out, in, atRest, false) && body.holds(in) && !body.holds(out), "straight through the gap");
        assertTrue(body.covers(out, in.add(-12.0, 0.0, 0.0), atRest, false), "aslant behind the sheet beside it");
        List<Sheet> sheets = body.sheets().all();
        for (int i = 0; i < sheets.size(); i++) {
            if (sheets.get(i).out().z > 0.99 && (nearest < 0 || sheets.get(i).past(out) < sheets.get(nearest).past(out))) {
                nearest = i;
            }
        }
        // The sheet beside the gap slips into it, and leaves another one behind.
        Vec2[] pushed = atRest.clone();
        double way = Math.signum(out.subtract(body.middle()).subtract(sheets.get(nearest).middle()).dot(sheets.get(nearest).right()));
        pushed[nearest] = new Vec2((float) (4.0 * way), 0.0f);
        assertTrue(body.covers(out, in, pushed, false), "now a sheet is before the gap");
        Vec3 left = sheets.get(nearest).middle().add(body.middle()).add(sheets.get(nearest).right().scale(-way * (sheets.get(nearest).width() / 2.0 - 1.0)));
        assertTrue(body.covers(left.add(0.0, 0.0, 1.0), left.add(0.0, 0.0, -1.0), atRest, false), "it was covered");
        assertFalse(body.covers(left.add(0.0, 0.0, 1.0), left.add(0.0, 0.0, -1.0), pushed, false), "and is not any more");
        assertFalse(body.covers(in, in.add(3.0, 0.0, 0.0), atRest, false), "nothing lies between two places inside");

        ShieldBody oval = new ShieldBody(Vec3.ZERO, new Vec3(20, 10, 10));
        assertTrue(oval.covers(new Vec3(0, 0, 11), new Vec3(0, 0, 9), atRest, false));
        assertTrue(oval.covers(new Vec3(0, 0, 8), new Vec3(0, 0, 9), atRest, false), "it came up after the blow");
        assertFalse(oval.covers(new Vec3(0, 0, 8), new Vec3(0, 0, 9), atRest, true), "the round had come through it");
        assertFalse(oval.covers(new Vec3(0, 0, 11), new Vec3(0, 0, 10.5), atRest, false));
    }

    /** Small ones have finer gaps, and a very flat one as well. */
    @Test
    void aSmallShieldIsFiner() {
        assertEquals(1.0, new ShieldSheets(BODIES[0]).fineness());
        assertEquals(11.0 / 34.0, new ShieldSheets(BODIES[2]).fineness(), 1.0e-9);
        assertEquals(25.0 / 34.0, new ShieldSheets(BODIES[5]).fineness(), 1.0e-9, "it counts as a quarter as high as it is long");
        assertEquals(0.125, new ShieldSheets(BODIES[7]).fineness(), 1.0e-9, "a gap can always be seen");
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

    /** Eight arrows and a great shell in one tick: the shell is seen, whenever it came. */
    @Test
    void theHeaviestOfManyHitsIsShown() {
        for (int at = 0; at < 20; at++) {
            List<Hit> hits = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                ShieldSystem.show(hits, Hit.of(1, new Vec3(i, 1, 0), i == at ? 1.0f : 0.1f + 0.001f * i));
            }
            assertEquals(8, hits.size());
            assertEquals(1, hits.stream().filter(hit -> hit.blow() == 1.0f).count(), "at place " + at);
        }
        List<Hit> hits = new ArrayList<>();
        ShieldSystem.show(hits, Hit.of(1, new Vec3(0, 1, 0), 0.1f).breaking(true));
        for (int i = 0; i < 20; i++) {
            ShieldSystem.show(hits, Hit.of(1, new Vec3(i, 1, 0), 0.9f));
        }
        assertEquals(1, hits.stream().filter(Hit::broke).count(), "the one that broke it always is");
    }
}
