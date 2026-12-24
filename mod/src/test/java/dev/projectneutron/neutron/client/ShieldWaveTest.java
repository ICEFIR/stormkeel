package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.sim.ShieldBody;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShieldWaveTest {
    /** On a body four times as long as it is wide: a hit amidships, and the front looked for in four directions along the shield. */
    @Test
    void aHitSpreadsAsATrueCircle() {
        Vec3 half = new Vec3(120, 30, 30);
        ShieldBody oval = new ShieldBody(Vec3.ZERO, half);
        Vec3 hit = oval.towards(new Vec3(0, 0, 1));
        for (float blow : new float[] {0.3f, 0.6f, 1.0f}) {
            for (float age : new float[] {0.1f, 0.2f, 0.35f}) {
                double least = Double.POSITIVE_INFINITY;
                double most = 0.0;
                for (Vec3 way : new Vec3[] {new Vec3(1, 0, 0), new Vec3(-1, 0, 0), new Vec3(0, 1, 0), new Vec3(0.7, -0.7, 0)}) {
                    double brightest = 0.0;
                    double front = 0.0;
                    for (double turn = 0.0; turn < Math.PI; turn += 0.0005) {
                        double away = oval.towards(new Vec3(0, 0, Math.cos(turn)).add(way.scale(Math.sin(turn)))).distanceTo(hit);
                        double light = ShieldWave.at(blow, age, away, 0.0);
                        if (light > brightest) {
                            brightest = light;
                            front = away;
                        }
                    }
                    least = Math.min(least, front);
                    most = Math.max(most, front);
                }
                double wanted = ShieldWave.speed(blow) * age;
                assertTrue(most <= 1.02 * least && Math.abs(most - wanted) < 0.05 * wanted + 0.2, blow + " after " + age + " s: from " + least + " to " + most + ", not " + wanted);
            }
        }
    }

    /** An arrow makes one small ring, a shell of 100 mm one more than twice as wide, one of 800 mm a wave over the whole ship; the speed hardly changes. */
    @Test
    void aHeavierBlowIsBrighterBroaderAndRunsFarther() {
        float arrow = ShieldWave.reach(0.18f);
        float middle = ShieldWave.reach(0.33f);
        assertTrue(arrow < 25.0f && middle > 2.0f * arrow && middle < 60.0f && ShieldWave.reach(0.96f) > 240.0f);
        assertTrue(middle / ShieldWave.speed(0.33f) > 0.7f, "the ring of a gun of 100 mm can be followed with the eye");
        assertTrue(ShieldWave.speed(1.0f) / ShieldWave.speed(0.0f) < 1.4f);
        float before = 0.0f;
        for (float blow = 0.1f; blow <= 1.0f; blow += 0.1f) {
            float bright = (float) ShieldWave.at(blow, 0.1f, 0.1 * ShieldWave.speed(blow), 0.0);
            assertTrue(bright > before, blow + " shines with " + bright + " after " + before);
            assertTrue(ShieldWave.at(blow, ShieldWave.lasts(blow), 5.0, 0.0) < 0.02 && ShieldWave.lasts(blow) < 16.0f);
            before = bright;
        }
    }

    /** It dies away on the shell instead of being cut off: always less light, faster on its way, and nearly none well before its end. */
    @Test
    void theRingFadesAsItRuns() {
        for (float blow : new float[] {0.2f, 0.33f, 0.95f}) {
            float end = ShieldWave.reach(blow);
            for (float share = 0.1f; share <= 1.0f; share += 0.1f) {
                assertTrue(ShieldWave.left(blow, share * end) < ShieldWave.left(blow, (share - 0.1f) * end), share + " of the way");
            }
            float early = ShieldWave.left(blow, 0.1f * end) - ShieldWave.left(blow, 0.3f * end);
            assertTrue(ShieldWave.left(blow, 0.5f * end) - ShieldWave.left(blow, 0.7f * end) > 2.0f * early);
            assertTrue(ShieldWave.left(blow, 0.95f * end) < 0.05f && ShieldWave.left(blow, end) == 0.0f);
        }
    }

    /** What the graphics card reckons with. */
    @Test
    void theShaderHasTheSameNumbers() {
        String shader = InstancedLight.text("wave.glsl");
        Map.of("SPEED", ShieldWave.SPEED, "FASTER", ShieldWave.FASTER, "LEAST_REACH", ShieldWave.LEAST_REACH, "FARTHER", ShieldWave.FARTHER, "STEPS", ShieldWave.STEPS, "LEAST_WIDE", ShieldWave.LEAST_WIDE, "WIDER", ShieldWave.WIDER)
            .forEach((name, value) -> assertTrue(shader.contains("const float " + name + " = " + value + ";"), name + " must be " + value));
        assertTrue(shader.contains("pow(1.0 - share * share, 1.5)"), "how it fades");
        assertTrue(shader.contains("behind = " + ShieldWave.behind(0.0f) + " + " + (ShieldWave.behind(1.0f) - ShieldWave.behind(0.0f)) + " * blow"), "the second front");
        assertTrue(shader.contains("second = " + ShieldWave.SECOND + " * smoothstep(0.5, 0.9, blow)") && ShieldWave.second(0.5f) == 0.0f && ShieldWave.second(0.9f) == ShieldWave.SECOND);
        assertTrue(InstancedLight.withWave("shield.fsh").startsWith("#version 330 core\n"));
    }
}
