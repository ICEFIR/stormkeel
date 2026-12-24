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

    /** An arrow makes one small ring, a shell of 800 mm a wave over the whole ship; the speed hardly changes. */
    @Test
    void aHeavierBlowIsBrighterBroaderAndRunsFarther() {
        assertTrue(ShieldWave.reach(0.19f) < 25.0f && ShieldWave.reach(0.34f) < 40.0f && ShieldWave.reach(0.96f) > 240.0f);
        assertTrue(ShieldWave.speed(1.0f) / ShieldWave.speed(0.0f) < 1.4f);
        float before = 0.0f;
        for (float blow = 0.1f; blow <= 1.0f; blow += 0.1f) {
            float bright = (float) ShieldWave.at(blow, 0.1f, 0.1 * ShieldWave.speed(blow), 0.0);
            assertTrue(bright > before, blow + " shines with " + bright + " after " + before);
            assertTrue(ShieldWave.at(blow, ShieldWave.lasts(blow), 5.0, 0.0) < 0.02 && ShieldWave.lasts(blow) < 16.0f);
            before = bright;
        }
    }

    /** What the graphics card reckons with. */
    @Test
    void theShaderHasTheSameNumbers() {
        String shader = InstancedLight.text("wave.glsl");
        Map.of("SPEED", ShieldWave.SPEED, "FASTER", ShieldWave.FASTER, "LEAST_REACH", ShieldWave.LEAST_REACH, "FARTHER", ShieldWave.FARTHER, "LEAST_WIDE", ShieldWave.LEAST_WIDE, "WIDER", ShieldWave.WIDER)
            .forEach((name, value) -> assertTrue(shader.contains("const float " + name + " = " + value + ";"), name + " must be " + value));
        assertTrue(shader.contains("behind = " + ShieldWave.behind(0.0f) + " + " + (ShieldWave.behind(1.0f) - ShieldWave.behind(0.0f)) + " * blow"), "the second front");
        assertTrue(shader.contains("second = " + ShieldWave.SECOND + " * smoothstep(0.5, 0.9, blow)") && ShieldWave.second(0.5f) == 0.0f && ShieldWave.second(0.9f) == ShieldWave.SECOND);
        assertTrue(InstancedLight.withWave("shield.fsh").startsWith("#version 330 core\n"));
    }
}
