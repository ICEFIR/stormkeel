package dev.projectneutron.neutron.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.projectneutron.neutron.block.ShieldPeople;
import dev.projectneutron.neutron.client.ShieldDomes.Placed;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Dome;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Hit;
import dev.projectneutron.neutron.sim.ShieldBody;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShieldWaveTest {
    private ShieldOptions before;

    /** Another test may have left settings that no file was read for. */
    @BeforeEach
    void plainOptions() {
        before = ShieldOptions.chosen;
        ShieldOptions.chosen = ShieldOptions.PLAIN;
    }

    @AfterEach
    void optionsAsTheyWere() {
        ShieldOptions.chosen = before;
    }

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
                        double light = ShieldWave.at(blow, blow, age, away, 0.0);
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
            float bright = (float) ShieldWave.at(blow, blow, 0.1f, 0.1 * ShieldWave.speed(blow), 0.0);
            assertTrue(bright > before, blow + " shines with " + bright + " after " + before);
            assertTrue(ShieldWave.at(blow, blow, ShieldWave.lasts(blow), 5.0, 0.0) < 0.02 && ShieldWave.lasts(blow) < 16.0f);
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

    /** Five petals: at their tips it is as far as a ring would be, between them a good part less, and everywhere it opens at one steady speed. */
    @Test
    void aBlossomHasItsPetals() {
        Vec3 half = new Vec3(180, 50, 100);
        Vec3 hit = new ShieldBody(Vec3.ZERO, half).towards(new Vec3(0.2, 0.1, 1));
        int tips = 0;
        double before = ShieldWave.petal(half, hit, hit.add(Math.sin(-0.01), Math.cos(-0.01), 0), 5, 0.95f);
        double here = ShieldWave.petal(half, hit, hit.add(0, 1, 0), 5, 0.95f);
        for (int i = 1; i <= 628; i++) {
            double after = ShieldWave.petal(half, hit, hit.add(Math.sin(0.01 * i), Math.cos(0.01 * i), 0), 5, 0.95f);
            assertTrue(after >= 0.6 && after <= 1.0);
            tips += here > 0.99 && here >= before && here > after ? 1 : 0;
            before = here;
            here = after;
        }
        assertEquals(5, tips);
        assertEquals(ShieldWave.petal(half, hit, hit.add(3, 4, 0), 5, 0.95f), ShieldWave.petal(half, hit, hit.add(30, 40, 0), 5, 0.95f), 1e-9, "the same shape in every size");
    }

    /** A haze if nobody says otherwise; the ring at once for whoever chooses it, without a trail as it was, and nothing else changes for anybody. */
    @Test
    void aPlayerMayHaveRingsOnFaeShields() {
        ShieldStyle fae = ShieldStyle.of(ShieldPeople.FAE, 0);
        ShieldStyle human = ShieldStyle.of(ShieldPeople.HUMAN, 0);
        assertEquals(-5.0f, fae.front());
        ShieldOptions.chosen = new ShieldOptions(ShieldOptions.PLAIN.shakes(), () -> FaeHits.RING);
        try {
            assertEquals(0.0f, fae.front());
            assertEquals(human.trail(), human.front());
        } finally {
            ShieldOptions.chosen = before;
        }
    }

    /** The greatest gun reaches all of the ship: as the flower fades, one ring runs on from it as fast as every wave. Smaller ones leave none. */
    @Test
    void aGreatBlossomLeavesARing() {
        float blow = 0.95f;
        assertEquals(0.0, ShieldWave.runsOn(blow, blow, 0.2f, ShieldWave.speed(blow) * 0.2, 0.01), 1e-6, "as long as it opens there is only the flower");
        double before = 1.0;
        for (float age = 1.2f; age < 3.6f; age += 0.2f) {
            double front = ShieldWave.speed(blow) * age;
            double light = ShieldWave.runsOn(blow, blow, age, front, 0.01);
            assertTrue(light < before && (front > 200 || light > 0.1), light + " at " + front);
            assertTrue(ShieldWave.runsOn(blow, blow, age, front - 15, 0.01) < 0.01 && ShieldWave.runsOn(blow, blow, age, front + 15, 0.01) < 0.01, "it is thin");
            before = light;
        }
        for (float age = 0.0f; age < 1.0f; age += 0.05f) {
            assertEquals(0.0, ShieldWave.runsOn(0.34f, 1.0f, age, ShieldWave.speed(0.34f) * age, 0.01), "100 mm, however fierce");
        }
    }

    /** On a ship of 306 blocks a great one is gone when its petals have come a third of her length, so that one sees a flower and never only its arcs. A small one blooms as long as a ring would run. */
    @Test
    void aGreatBlossomIsGoneWhileItIsStillAFlower() {
        for (float age = 0.1f; age < 3.0f; age += 0.1f) {
            float front = ShieldWave.speed(0.95f) * age;
            double most = ShieldWave.blossom(0.95f, 0.95f, age, 0.8 * front, 0.01);
            assertTrue(front < 65 ? most > 0.3 : front < 108 || most == 0.0, most + " at " + front);
        }
        assertTrue(ShieldWave.blossom(0.34f, 0.34f, 0.5f, 25, 0.01) > 0.1);
        assertTrue(ShieldWave.blossom(0.95f, 0.95f, 0.5f, 32, 0.01) > 2.0 * ShieldWave.blossom(0.95f, 0.95f, 0.5f, 12, 0.01), "its light is in the outer part");
    }

    /** Drawn by the processor the shield has few places. The smallest hit lights one of them wherever it lands and as long as it lasts: a fifth at least of what a full spot has by then. */
    @Test
    void aSmallBlossomDoesNotFallThroughTheGrid() {
        for (Vec3 half : new Vec3[] {new Vec3(8, 8, 8), new Vec3(16, 16, 16), new Vec3(32, 32, 32), new Vec3(40, 30, 187), new Vec3(187, 30, 40), new Vec3(187, 187, 187)}) {
            ShieldBody oval = new ShieldBody(Vec3.ZERO, half);
            double least = ShieldByHand.BLOSSOM * oval.reach();
            Random random = new Random(1);
            for (int n = 0; n < 60; n++) {
                Vec3 middle = Vec3.ZERO;
                for (int corner = 0; corner < 4; corner++) {
                    middle = middle.add(ShieldByHand.on(n % 16, 7 * n % 32, corner));
                }
                Vec3 there = ShieldByHand.on(n % 16, 7 * n % 32, 0);
                // Right on a place, where the others are farthest; in the middle between four; or anywhere.
                Vec3 hit = oval.towards(n < 20 ? there.multiply(half) : n < 40 ? middle.multiply(half) : new Vec3(random.nextGaussian(), random.nextGaussian(), random.nextGaussian()));
                double[] away = new double[16 * 32 * 4];
                for (int i = 0; i < away.length; i++) {
                    Vec3 place = ShieldByHand.on(i / 128, i / 4 % 32, i % 4).multiply(half);
                    away[i] = place.distanceTo(hit) / ShieldWave.petal(half, hit, place, 5, 0.0f);
                }
                for (float age = 0.0f; age < 0.066f; age += 0.002f) {
                    float then = age;
                    double most = Arrays.stream(away).map(one -> ShieldWave.blossom(0.0f, 0.0f, then, one, least)).max().orElseThrow();
                    double full = ShieldWave.blossom(0.0f, 0.0f, age, 0.0, 1.0e6);
                    assertTrue(most > 0.2 * full, half + " hit at " + hit + " after " + age + ": " + most + " of " + full);
                }
            }
        }
    }

    /**
     * The soft haze that the coarse net makes of a hit on a fae shield is wanted (D-105), so it is held here as it is: a heavy hit on a great ship's shield, seen from beside her.
     * Whoever makes the net finer, its spots smaller or its light stronger changes the look that all others are measured by.
     */
    @Test
    void theHazeOfTheCoarseNetStaysAsItIs() {
        try {
            Dome dome = new Dome(1, -1L, BlockPos.ZERO, new ShieldBody(Vec3.ZERO, new Vec3(200, 50, 100)), 0, ShieldPeople.FAE, 32);
            // Seconds, the strongest light, that of all of it, and how it lies along the ship, up and across.
            double[][] wanted = {{0.1, 0.5191, 0.2117, -0.0009, 0.0017, 0.0272}, {0.3, 0.4815, 0.1913, -0.0007, 0.0019, 0.0261}, {0.6, 0.4112, 0.1737, -0.0005, 0.0023, 0.0242}, {1.0, 0.6744, 0.1859, -0.0033, -0.0001, 0.0343}, {1.8, 0.5395, 0.1866, -0.0022, 0.0044, 0.0196}};
            for (double[] one : wanted) {
                ShieldLook look = new ShieldLook(32, false, 0.0f);
                look.hit(new Vector3f(-0.25f, -0.1f, 1.0f), 0.95f, 0.95f, false, 10.0f);
                Corners struck = new Corners();
                Placed placed = Placed.of(look, dome, new Vec3(0, 5, 353), Vec3.ZERO, new Vec3(1, 0, 0), new Vec3(0, 1, 0), new Vec3(0, 0, 1));
                ShieldByHand.draw(struck, new Matrix4f(), placed, 1.0f, 10.0f + (float) one[0]);
                assertEquals(32 * 16 * 4, struck.dense.size(), "the net");
                double[] seen = new double[6];
                seen[0] = one[0];
                for (int i = 0; i < struck.dense.size(); i++) {
                    double dense = struck.dense.get(i);
                    Vec3 on = ShieldByHand.on(i / 128, i / 4 % 32, i % 4);
                    seen[1] = Math.max(seen[1], dense);
                    seen[2] += dense / struck.dense.size();
                    seen[3] += dense * on.x / struck.dense.size();
                    seen[4] += dense * on.y / struck.dense.size();
                    seen[5] += dense * on.z / struck.dense.size();
                }
                assertArrayEquals(one, seen, 0.002, () -> Arrays.toString(seen));
            }
        } finally {
            ShieldOptions.chosen = before;
        }
    }

    /** What the net was told of its corners. */
    private static final class Corners implements VertexConsumer {
        final List<Float> dense = new ArrayList<>();

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            return this;
        }

        @Override
        public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            return this;
        }

        @Override
        public VertexConsumer setColor(float red, float green, float blue, float alpha) {
            dense.add(alpha);
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            return this;
        }
    }

    /** What a hit took of the shield only adds: on a strong shield all is as heavy as the shot, on one that is nearly empty a small shot is fierce, but stays small. */
    @Test
    void theShareThatAHitTookMakesItFiercerAndNoLarger() {
        Hit calm = Hit.of(1, new Vec3(0, 0, 1), 0.2f);
        Hit fierce = calm.taking(0.9f);
        assertEquals(calm.blow(), calm.force(), 1e-6f);
        assertEquals(1.0f - 0.8f * 0.1f, fierce.force(), 0.01f);
        assertEquals(calm.blow(), fierce.blow());
        assertTrue(ShieldWave.at(fierce.blow(), fierce.force(), 0.1f, 6.0, 0.0) > 1.5 * ShieldWave.at(calm.blow(), calm.force(), 0.1f, 6.0, 0.0));
        assertTrue(Hit.of(1, new Vec3(0, 0, 1), 0.95f).taking(0.03f).force() - 0.95f < 0.01f, "a great gun on a strong shield looks as it always did");
        for (float part = 0.0f; part < 1.0f; part += 0.1f) {
            assertTrue(calm.taking(part + 0.1f).force() > calm.taking(part).force());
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
        assertTrue(shader.contains("0.13 * smoothstep(0.55, 1.0, forceOf(hit)) * exp(-2.5 * ageOf(hit))") && ShieldWave.whole(1.0f, 0.0f) == 0.13);
        String haze = InstancedLight.text("shield.vsh");
        assertTrue(haze.contains("const float RUNS_ON = " + ShieldWave.RUNS_ON + ";") && haze.contains("const float BLOSSOM = " + ShieldByHand.BLOSSOM + ";") && haze.contains("const vec2 NET = vec2(" + ShieldByHand.ALONG + ".0, " + ShieldByHand.ROUND + ".0);"), "the net");
        assertTrue(ShieldLight.ALONG == 2 * ShieldByHand.ALONG && ShieldLight.ROUND == 2 * ShieldByHand.ROUND, "every second corner of the shader's oval lies on the net");
        assertTrue(haze.contains("return low == high ? hazes(low) : 0.5 * (hazes(low) + hazes(high));") && haze.contains("hazed = looks.w < 0.0 ? onTheNet() : 0.0;"), "and only there it is lit");
        assertTrue(haze.contains("return min(2.0, (1.0 + day) * (haze(hitA, field) + whole * ("), "no corner is brighter than full light, by day neither");
        assertTrue(haze.contains("notch = 0.28 + 0.12 * blow") && haze.contains("vec3(0.37, 0.61, 0.83)"), "the petals");
        assertTrue(haze.contains("reach(blow) * (1.0 - 0.6 * smoothstep(0.34, 0.95, blow))") && haze.contains("pow(1.0 - share * share, 1.2)"), "how long it blooms");
        assertTrue(InstancedLight.text("shield.fsh").contains("seen.x = min(1.0, seen.x + glow);"), "one hit looks as it did when each brought its own glow");
        assertEquals(16.0f * (64 * 63 + 32) + 0.5f, ShieldWave.told(32 / 63.0f, 1.0f, 0.5f), "how strong, how heavy and how old in one number");
        assertTrue(InstancedLight.withWave("shield.fsh").startsWith("#version 330 core\n"));
    }
}
