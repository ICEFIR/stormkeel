package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.net.NeutronShieldsPayload.Hit;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Push;
import dev.projectneutron.neutron.sim.ShieldBody;
import dev.projectneutron.neutron.sim.ShieldSheets;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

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
            look.push(new Push(7, ONE, 3.0f, 0.0f), 10.0f);
            assertEquals(2.0, away(look, ONE, 10.1f), 1.0e-3);
            assertEquals(3.0, away(look, ONE, 10.2f), 1.0e-3);
            assertEquals(3.0, away(look, ONE, 11.0f), 1.0e-3);
            look.push(new Push(7, ONE, 0.0f, 0.0f), 11.0f);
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

    /** The one that is hit glows, those beside it a little, and it swings back to its place. */
    @Test
    void aHitLightsTheSheetItWasOn() {
        SheetLook look = new SheetLook(0.0f);
        ShieldBody body = ShieldBody.ofSheets(Vec3.ZERO, SHEETS.size());
        ShieldSheets.Sheet sheet = SHEETS.all().get(ONE);
        Hit hit = Hit.on(7, body, ONE, sheet.middle().add(sheet.right().scale(0.25 * sheet.width())).add(sheet.up().scale(-0.25 * sheet.height())), 0.5f);
        assertEquals(ONE, hit.sheet());
        assertEquals(0.25, hit.y(), 0.01);
        assertEquals(-0.25, hit.z(), 0.01);
        assertEquals(0.0f, look.lit(ONE, 1.0f));
        look.hit(hit, 1.0f);
        assertTrue(look.lit(ONE, 1.2f) > 0.9f && look.lit(ONE - 1, 1.2f) == 0.0f);
        assertTrue(look.near(SHEETS, ONE - 1, 1.2f) > 0.3f && look.near(SHEETS, ONE, 1.2f) == 0.0f);
        assertTrue(away(look, ONE, 1.2f) > 1.0);
        assertEquals(0.0f, look.lit(ONE, 1.0f + ShieldLook.GLOWS));
        assertEquals(0.0, away(look, ONE, 1.0f + ShieldLook.GLOWS));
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
