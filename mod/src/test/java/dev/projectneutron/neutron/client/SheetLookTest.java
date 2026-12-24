package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.net.NeutronShieldsPayload;
import dev.projectneutron.neutron.block.ShieldPeople;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Hit;
import dev.projectneutron.neutron.sim.ShieldBody;
import dev.projectneutron.neutron.sim.ShieldSheets;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SheetLookTest {
    private static final ShieldSheets SHEETS = new ShieldSheets(new Vec3(112, 35.25, 43.5));
    private static final ShieldBody BODY = ShieldBody.ofSheets(Vec3.ZERO, SHEETS.size());
    private static final int ONE = 1;

    /** As it is told and found again: the sheet nearest to where it was. */
    private static void hit(SheetLook look, Vec3 at, float blow, boolean broke, float now) {
        Hit hit = Hit.of(7, at, blow).breaking(broke);
        Vec3 place = BODY.towards(new Vec3(hit.x(), hit.y(), hit.z()));
        look.hit(hit, SHEETS.nearest(place), place, now);
    }

    private static double away(SheetLook look, int sheet, float time) {
        return look.middle(SHEETS, sheet, time).distanceTo(SHEETS.all().get(sheet).middle());
    }

    /** Also here many small hits never hide a heavy one, and its wave comes as far as on a smooth shield, with a second front behind it. */
    @Test
    void theWaveOfAHeavyHitComesToTheFarEndTwice() {
        ShieldSheets.Sheet sheet = SHEETS.all().get(ONE);
        int far = IntStream.range(0, ShieldSheets.COUNT).boxed().max(Comparator.comparingDouble(i -> SHEETS.all().get(i).middle().distanceTo(sheet.middle()))).orElseThrow();
        float away = (float) SHEETS.all().get(far).middle().distanceTo(sheet.middle());
        assertTrue(away > 110.0f);
        SheetLook look = new SheetLook();
        hit(look, sheet.middle(), 1.0f, false, 1.0f);
        for (int i = 0; i < 20; i++) {
            hit(look, SHEETS.all().get(20).middle(), 0.3f, false, 1.1f + 0.05f * i);
        }
        float comes = 1.0f + away / ShieldWave.speed(1.0f);
        SheetLook weak = new SheetLook();
        for (int i = 0; i < 9; i++) {
            hit(weak, SHEETS.all().get(i).middle(), i == 2 ? 0.1f : 0.9f, i == 2, 1.0f);
        }
        assertTrue(weak.lit(2, 1.2f) > 0.0f && weak.stillRuns(1.2f) && !weak.stillRuns(1.01f + ShieldWave.lasts(0.1f)), "the one that broke it stays, however light");
        ShieldLook broken = new ShieldLook(32, false, 0.0f);
        hit(broken.sheets, sheet.middle(), 1.0f, true, 1.0f);
        broken.strength(NeutronShieldsPayload.STEP_BROKEN, 1.0f);
        ShieldStyle dwarven = ShieldStyle.of(ShieldPeople.DWARF, 0);
        float late = comes + ShieldWave.behind(1.0f) / ShieldWave.speed(1.0f) + 0.1f;
        assertTrue(late > 1.0f + dwarven.breaks() && broken.isSeen(dwarven, late) && broken.whole(dwarven, broken.sheets.near(SHEETS, far, late), late) > 0.2f, "a broken one shows the wave to the far end as well");
        assertEquals(0.0f, look.near(SHEETS, far, comes - 0.02f));
        float first = look.near(SHEETS, far, comes + 0.12f);
        float second = comes + ShieldWave.behind(1.0f) / ShieldWave.speed(1.0f);
        assertTrue(first > 0.2f && look.near(SHEETS, far, second + 0.1f) > look.near(SHEETS, far, second - 0.02f) + 0.1f, "first " + first);
    }

    /** One after the other, the nearest first, and weaker the farther away. */
    @Test
    void aHeavyHitRunsOnOverTheSheetsRoundIt() {
        SheetLook look = new SheetLook();
        ShieldSheets.Sheet sheet = SHEETS.all().get(ONE);
        hit(look, sheet.middle(), 1.0f, false, 1.0f);
        List<Integer> others = IntStream.range(0, ShieldSheets.COUNT).filter(i -> i != ONE).boxed().sorted(Comparator.comparingDouble(i -> SHEETS.all().get(i).middle().distanceTo(sheet.middle()))).toList();
        float before = 1.0f;
        float brighter = look.lit(ONE, 1.2f);
        for (int other : others.subList(0, 12)) {
            float comes = before;
            while (look.near(SHEETS, other, comes) == 0.0f) {
                comes += 0.01f;
                assertTrue(comes < 5.0f, "the wave must come to " + other);
            }
            float most = 0.0f;
            for (float time = comes; time < comes + 1.3f; time += 0.02f) {
                most = Math.max(most, look.near(SHEETS, other, time));
            }
            assertTrue(most > 0.1f && most <= brighter, other + " glows with " + most + " after one with " + brighter);
            double away = SHEETS.all().get(other).middle().distanceTo(sheet.middle());
            assertEquals(away / ShieldWave.speed(1.0f), comes - 1.0f, 0.05, "it runs in every direction equally fast");
            before = comes - 0.02f;
            brighter = most + 0.01f;
        }
    }

    /** Also what comes right at a gap or a corner lights one sheet, and none is nearer. Here each is measured by many places on it. */
    @Test
    void aHitLightsTheNearestSheet() {
        List<List<Vec3>> places = SHEETS.all().stream().map(sheet -> {
            List<Vec3> all = new ArrayList<>();
            double[][] corners = sheet.corners(0.0);
            for (int i = 0; i < corners.length; i++) {
                double[] a = corners[i];
                double[] b = corners[(i + 1) % corners.length];
                for (double in = 0.0; in <= 1.0; in += 0.05) {
                    for (double along = 0.0; along <= 1.0; along += 0.05) {
                        all.add(sheet.middle().add(sheet.right().scale(in * (a[0] + along * (b[0] - a[0])))).add(sheet.up().scale(in * (a[1] + along * (b[1] - a[1])))));
                    }
                }
            }
            return all;
        }).toList();
        Random random = new Random(8);
        int elsewhere = 0;
        for (int i = 0; i < 400; i++) {
            Vec3 at = BODY.towards(i == 0 ? new Vec3(117, 25, 44) : new Vec3(random.nextGaussian(), random.nextGaussian(), random.nextGaussian()).multiply(SHEETS.size()));
            SheetLook look = new SheetLook();
            hit(look, at, 0.3f, false, 1.0f);
            int[] lit = IntStream.range(0, ShieldSheets.COUNT).filter(sheet -> look.lit(sheet, 1.2f) > 0.0f).toArray();
            assertEquals(1, lit.length);
            double[] away = places.stream().mapToDouble(all -> all.stream().mapToDouble(at::distanceTo).min().orElseThrow()).toArray();
            // It is told as a direction, in steps of half a degree, and the places are up to a block apart.
            assertTrue(away[lit[0]] < java.util.Arrays.stream(away).min().orElseThrow() + 2.5, at + " lit one that is " + away[lit[0]] + " away");
            elsewhere += lit[0] != SHEETS.facing(at) ? 1 : 0;
            if (i == 0) {
                assertEquals(18, lit[0]);
            }
        }
        assertTrue(elsewhere > 0, "beside a corner it is not the one on the face below");
    }

    /** The one that is hit glows, a light blow spares those beside it, and it swings back to its place. */
    @Test
    void aHitLightsTheSheetItWasOn() {
        SheetLook look = new SheetLook();
        ShieldSheets.Sheet sheet = SHEETS.all().get(ONE);
        Vec3 at = sheet.middle().add(sheet.right().scale(0.25 * sheet.width())).add(sheet.up().scale(-0.25 * sheet.height()));
        assertEquals(0.0f, look.lit(ONE, 1.0f));
        hit(look, at, 0.3f, false, 1.0f);
        assertTrue(look.lit(ONE, 1.2f) > 0.5f && look.lit(ONE - 1, 1.2f) == 0.0f);
        assertTrue(look.near(SHEETS, ONE - 1, 1.2f) == 0.0f && away(look, ONE, 1.2f) > 1.0);
        assertEquals(0.0f, look.lit(ONE, 3.0f));
        assertEquals(0.0, away(look, ONE, 3.0f));
    }

    /** With a shader pack the sheets are drawn by hand, without the shader. */
    @Test
    void theRuneIsTheSameInTheShaderAndFromAllSides() throws java.io.IOException {
        int[] rune = SheetLight.RUNE;
        String numbers = java.util.stream.IntStream.of(rune).mapToObj(String::valueOf).collect(java.util.stream.Collectors.joining(", "));
        try (var file = SheetLight.class.getResourceAsStream("/assets/neutron/shaders/shield/sheet.fsh")) {
            assertTrue(new String(file.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).contains("(" + numbers + ")"));
        }
        for (int row = 0; row < rune.length; row++) {
            assertEquals(rune[row], rune[rune.length - 1 - row]);
            assertEquals(rune[row], Integer.reverse(rune[row]) >>> 32 - 9);
        }
    }
}
