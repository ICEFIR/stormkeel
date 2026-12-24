package dev.projectneutron.neutron.sim;

import dev.projectneutron.neutron.net.NeutronShieldsPayload.Hit;
import dev.projectneutron.neutron.sim.ShieldSheets.Sheet;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShieldSheetsTest {
    /** Bodies round two great ships and a small one, one that lies the other way, a cube, a flat one, a tower, and a tiny one. */
    static final Vec3[] BODIES = {
        new Vec3(112, 35.25, 43.5), new Vec3(108, 40.75, 42.75), new Vec3(28, 11, 13.5), new Vec3(43.5, 35.25, 112), new Vec3(60, 60, 60), new Vec3(100, 6, 9), new Vec3(12, 70, 15), new Vec3(5, 4.5, 4.25)
    };

    /** What one sees lies on what holds: every sheet on its own face, all of them apart from each other, and between them only narrow gaps. */
    @Test
    void theSheetsLieOnTheClosedBody() {
        for (Vec3 half : BODIES) {
            ShieldBody body = ShieldBody.ofSheets(new Vec3(0.0, 2.0, 0.0), half);
            ShieldSheets sheets = body.sheets();
            assertEquals(ShieldSheets.COUNT, sheets.all().size());
            double gap = ShieldSheets.GAP * sheets.fineness();
            for (int i = 0; i < ShieldSheets.COUNT; i++) {
                Sheet sheet = sheets.all().get(i);
                assertEquals(i, sheets.facing(sheet.middle()), half.toString());
                assertEquals(0.0, sheet.out().subtract(body.outward(body.middle().add(sheet.middle()), body.sheets().facing(sheet.middle()))).length(), 1.0e-9);
                for (double[] corner : sheet.corners(0.0)) {
                    Vec3 at = sheet.middle().add(sheet.right().scale(corner[0])).add(sheet.up().scale(corner[1]));
                    assertEquals(i, sheets.facing(at), half + ": the corners of a sheet are over its own face");
                    assertEquals(0.0, body.gap(body.middle().add(at)), 1.0e-6, half.toString());
                    // From the corner outward the next sheet begins soon.
                    Vec3 beyond = at.subtract(sheet.middle()).normalize().scale(2.0 * gap).add(at);
                    assertTrue(sheets.facing(beyond) != i, half + ": the face ends right behind its sheet");
                }
            }
        }
    }

    /** It holds every place inside and nothing else, and no part of it is farther out than it says. */
    @Test
    void itSheltersAllThatIsInside() {
        Random random = new Random(3);
        for (Vec3 half : BODIES) {
            ShieldBody body = ShieldBody.ofSheets(new Vec3(0.0, 2.0, 0.0), half);
            for (int i = 0; i < 2000; i++) {
                Vec3 way = new Vec3(random.nextGaussian(), random.nextGaussian(), random.nextGaussian());
                Vec3 on = body.towards(way);
                Vec3 outside = body.middle().add(on.scale(1.001));
                Vec3 inside = body.middle().add(on.scale(0.999));
                assertTrue(on.length() <= body.reach(), half + " reaches farther than " + body.reach() + ": " + on);
                assertTrue(body.holds(inside) && !body.holds(outside) && body.gap(inside) < 0.0 && body.gap(outside) > 0.0, half.toString());
                assertTrue(body.covers(inside, false) && !body.covers(outside, false));
                assertTrue(!body.covers(inside, true), "the round had come through it");
                assertTrue(body.entry(outside, inside) <= 1.0 && body.entry(inside, outside) > 1.0 && body.entry(outside, body.middle().add(on.scale(2.0))) > 1.0, half.toString());
                assertTrue(body.grown(0.5).entry(outside.add(on.normalize().scale(5.0)), inside) < body.entry(outside.add(on.normalize().scale(5.0)), inside), half.toString());
            }
        }
        ShieldBody oval = new ShieldBody(Vec3.ZERO, new Vec3(20, 10, 10));
        assertTrue(oval.covers(new Vec3(0, 0, 9), false) && !oval.covers(new Vec3(0, 0, 9), true) && !oval.covers(new Vec3(0, 0, 10.5), false));
    }

    /** Small ones have finer gaps, and a very flat one as well. */
    @Test
    void aSmallShieldIsFiner() {
        assertEquals(1.0, new ShieldSheets(BODIES[0]).fineness());
        assertEquals(11.0 / 34.0, new ShieldSheets(BODIES[2]).fineness(), 1.0e-9);
        assertEquals(25.0 / 34.0, new ShieldSheets(BODIES[5]).fineness(), 1.0e-9, "it counts as a quarter as high as it is long");
        assertEquals(0.125, new ShieldSheets(BODIES[7]).fineness(), 1.0e-9, "a gap can always be seen");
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

    /** `shield_gem.rs` has the same table: a hit comes with the number of the face, and an arrow bounces off that one. */
    @Test
    void theFacesHaveTheSameNumbersAsInRust() {
        ShieldSheets sheets = new ShieldSheets(new Vec3(112.0, 35.25, 43.5));
        assertEquals(List.of(0, 1, 30, 31), Stream.of(new Vec3(0, 0, 99), new Vec3(0, 0, -99), new Vec3(999, 0, 0), new Vec3(-999, 0, 0)).map(sheets::facing).toList());
        assertEquals(List.of(18, 19, 2, 5), Stream.of(new Vec3(90, 0, 60), new Vec3(-90, 0, 60), new Vec3(0, 90, 40), new Vec3(0, -90, -40)).map(sheets::facing).toList());
        // Rust says that the slanted face is hit here; the place alone rounds to the flat one beside it.
        assertEquals(0, sheets.facing(new Vec3(49.99750137f, 0.0, 43.5f)));
        assertTrue(sheets.outward(18).x > 0.1 && sheets.outward(0).x == 0.0);
    }
}
