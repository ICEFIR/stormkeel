package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.net.NeutronShieldsPayload;
import dev.projectneutron.neutron.block.ShieldPeople;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Hit;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Push;
import dev.projectneutron.neutron.sim.SheetWay;
import dev.projectneutron.neutron.sim.ShieldBody;
import dev.projectneutron.neutron.sim.ShieldSheets;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SheetLookTest {
    private static final ShieldSheets SHEETS = new ShieldSheets(new Vec3(112, 35.25, 43.5));
    private static final int ONE = 1;

    private static double away(SheetLook look, int sheet, float time) {
        look.glide(time);
        return look.middle(SHEETS, sheet, time).distanceTo(SHEETS.all().get(sheet).middle());
    }

    /** Whatever the picture rate: out at a block in a tick, softly back, and the others stay where they are. */
    @Test
    void aSheetGoesQuicklyOutAndSoftlyBack() {
        for (float frame : new float[] {0.004f, 0.016f, 0.05f, 0.13f}) {
            SheetLook look = new SheetLook(10.0f);
            look.push(new Push(7, ONE, 3.0f, 0.0f, 1.0f, 0.0f, true), 10.0f);
            assertEquals(2.0, away(look, ONE, 10.1f), 1.0e-3);
            assertEquals(3.0, away(look, ONE, 10.2f), 1.0e-3);
            assertEquals(3.0, away(look, ONE, 11.0f), 1.0e-3);
            look.push(new Push(7, ONE, 0.0f, 0.0f, 3.0f, 0.0f, false), 11.0f);
            double before = 3.0;
            int frames = 0;
            for (float time = 11.0f + frame; time < 14.0f; time += frame, frames++) {
                double now = away(look, ONE, time);
                assertTrue(now <= before && before - now <= 0.25 * 20.0 * frame + 1.0e-3, "it must go back softly: " + before + ", then " + now);
                assertEquals(0.0, away(look, ONE + 1, time));
                before = now;
            }
            assertTrue(frames > 10 && before == 0.0, "it must be back after three seconds, not " + before);
        }
    }

    /** Who comes while it is out sees it there and not at its place, and one that is needed at its place again hurries home. */
    @Test
    void aSheetIsSeenWhereItIsAlsoByWhoComesLater() {
        SheetLook look = new SheetLook(10.0f);
        look.push(new Push(7, ONE, 0.0f, 0.0f, 4.0f, 0.0f, false), 10.0f);
        assertEquals(4.0, away(look, ONE, 10.0f), 1.0e-6);
        assertTrue(away(look, ONE, 10.2f) > 2.9, "it glides");
        SheetWay way = new SheetWay(new Vec2(4.0f, 0.0f), Vec2.ZERO, false).after(4.0f);
        assertEquals(way.now().x, away(look, ONE, 10.2f), 1.0e-3, "whether in one step or in several");
        look.push(new Push(7, ONE, 0.0f, 0.0f, way.now().x, 0.0f, true), 10.2f);
        assertEquals(0.0, away(look, ONE, 10.4f), "now it hurries");
        look.rest();
        look.push(new Push(7, ONE, 0.0f, 0.0f, 1.2f, 0.0f, false), 15.0f);
        assertEquals(1.2, away(look, ONE, 15.0f), 1.0e-3, "also the last bit of its way home");
        assertTrue(away(look, ONE, 15.3f) > 0.3);
        look.push(new Push(7, ONE, 5.0f, 0.0f, 1.0f, 0.0f, true), 20.0f);
        assertEquals(0.0, away(look, ONE, 20.0f), "what is only a little late does not jump");
    }

    /** Also here many small hits never hide a heavy one, and its wave comes as far as on a smooth shield, with a second front behind it. */
    @Test
    void theWaveOfAHeavyHitComesToTheFarEndTwice() {
        ShieldBody body = ShieldBody.ofSheets(Vec3.ZERO, SHEETS.size());
        ShieldSheets.Sheet sheet = SHEETS.all().get(ONE);
        int far = IntStream.range(0, ShieldSheets.COUNT).boxed().max(Comparator.comparingDouble(i -> SHEETS.all().get(i).middle().distanceTo(sheet.middle()))).orElseThrow();
        float away = (float) SHEETS.all().get(far).middle().distanceTo(sheet.middle());
        assertTrue(away > 110.0f);
        SheetLook look = new SheetLook(0.0f);
        look.hit(Hit.on(7, body, ONE, sheet.middle(), 1.0f), SHEETS, 1.0f);
        for (int i = 0; i < 20; i++) {
            look.hit(Hit.on(7, body, 20, SHEETS.all().get(20).middle(), 0.3f), SHEETS, 1.1f + 0.05f * i);
        }
        float comes = 1.0f + away / ShieldWave.speed(1.0f);
        SheetLook weak = new SheetLook(0.0f);
        for (int i = 0; i < 9; i++) {
            weak.hit(Hit.on(7, body, i, SHEETS.all().get(i).middle(), i == 2 ? 0.1f : 0.9f).breaking(i == 2), SHEETS, 1.0f);
        }
        assertTrue(weak.lit(2, 1.2f) > 0.0f && weak.stillRuns(1.2f) && !weak.stillRuns(1.01f + ShieldWave.lasts(0.1f)), "the one that broke it stays, however light");
        ShieldLook broken = new ShieldLook(32, false, 0.0f);
        broken.sheets.hit(Hit.on(7, body, ONE, sheet.middle(), 1.0f).breaking(true), SHEETS, 1.0f);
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
        SheetLook look = new SheetLook(0.0f);
        ShieldSheets.Sheet sheet = SHEETS.all().get(ONE);
        look.hit(Hit.on(7, ShieldBody.ofSheets(Vec3.ZERO, SHEETS.size()), ONE, sheet.middle(), 1.0f), SHEETS, 1.0f);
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

    /** The one that is hit glows, a light blow spares those beside it, and it swings back to its place. */
    @Test
    void aHitLightsTheSheetItWasOn() {
        SheetLook look = new SheetLook(0.0f);
        ShieldBody body = ShieldBody.ofSheets(Vec3.ZERO, SHEETS.size());
        ShieldSheets.Sheet sheet = SHEETS.all().get(ONE);
        Hit hit = Hit.on(7, body, ONE, sheet.middle().add(sheet.right().scale(0.25 * sheet.width())).add(sheet.up().scale(-0.25 * sheet.height())), 0.3f);
        assertEquals(ONE, hit.sheet());
        assertEquals(0.0, hit.place(SHEETS).distanceTo(sheet.middle().add(sheet.right().scale(0.25 * sheet.width())).add(sheet.up().scale(-0.25 * sheet.height()))), 1.0);
        assertEquals(0.25, hit.y(), 0.01);
        assertEquals(-0.25, hit.z(), 0.01);
        assertEquals(0.0f, look.lit(ONE, 1.0f));
        look.hit(hit, SHEETS, 1.0f);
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
