package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.client.ShieldBlows.Heard;
import dev.projectneutron.neutron.life.Scope;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Hit;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShieldBlowsTest {
    private ShieldBlows blows;
    private ShieldOptions before;

    @BeforeEach
    void afresh() {
        before = ShieldOptions.chosen; // another test may have left settings that no file was read for
        ShieldOptions.chosen = ShieldOptions.PLAIN;
        blows = ShieldBlows.HERE.get();
    }

    @AfterEach
    void clean() {
        Scope.CLIENT_WORLD.end();
        ShieldOptions.chosen = before;
    }

    @Test
    void whoSwitchesItOffFeelsNothingFromThenOn() {
        blows.add(5.0f, 1.0);
        blows.add(7.0f, 1.0);
        assertTrue(blows.degrees(5.1f) > 0.0);
        ShieldOptions.chosen = new ShieldOptions(() -> false, ShieldOptions.PLAIN.faeHits());
        assertEquals(0.0, blows.degrees(5.2f), "one that is felt just now");
        ShieldOptions.chosen = ShieldOptions.PLAIN;
        assertEquals(0.0, blows.degrees(7.1f), "one that was still on its way");
    }

    @Test
    void aBlowIsFeltWhenItsWaveArrivesAndThenDies() {
        blows.add(5.0f, 1.0);
        assertEquals(0.0, blows.degrees(4.9f));
        assertTrue(blows.degrees(5.05f) > 0.7 && blows.degrees(5.05f) > 2.0 * blows.degrees(5.3f));
        assertEquals(0.0, blows.degrees(6.5f), "also if the game stood still in between, as the ring is gone too");
    }

    /** After a long way in one world the server tells all shields anew; blows from before belong to the place one has left. */
    @Test
    void nothingIsLeftOfShieldsThatAreToldAnew() {
        blows.add(5.0f, 1.0);
        blows.add(7.0f, 1.0);
        assertTrue(blows.degrees(5.1f) > 0.0);
        blows.toldAnew();
        assertEquals(0.0, blows.degrees(5.2f) + blows.degrees(7.1f));
    }

    /** The world of the client ends: nothing of the old one is felt or heard in the next, and nothing is kept. */
    @Test
    void nothingIsLeftOfAWorldThatIsGone() {
        Heard first = heard(1, 1, 0.5, 1.0f);
        blows.add(5.0f, 1.0);
        blows.choose(List.of(heard(1, 0, 0.5, 1.0f)), 0, 4);
        for (int i = 0; i < ShieldBlows.MOST_SOUNDS; i++) {
            assertEquals(1, blows.begin(heard(2, i, 0.5, 0.0f)).size());
        }
        assertEquals(ShieldBlows.MOST_SOUNDS, blows.playing(false, sound -> true));
        Scope.CLIENT_WORLD.end();
        assertEquals(0.0, blows.degrees(5.1f));
        assertEquals(List.of(), blows.arrived(5.0f));
        assertEquals(0, blows.playing(false, sound -> true), "nor of what is heard just then");
        assertNull(ShieldBlows.HERE.ifMade());
        assertEquals(0.0, ShieldBlows.degreesNow(5.1f));

        ShieldBlows next = ShieldBlows.HERE.get();
        assertNotSame(blows, next);
        next.add(6.0f, 1.0);
        next.choose(List.of(first), 0, 4);
        ShellRenderer.forget(); // the shells forget theirs without taking the hits along
        assertEquals(0.0, next.degrees(5.1f));
        assertTrue(next.degrees(6.1f) > 0.0);
        assertEquals(List.of(first), next.arrived(5.1f));
        assertEquals(1, next.begin(first).size(), "and all the room is free");
    }

    /** Blocks turned down to nothing and up again: Minecraft still calls the stopped ones active, and they keep no room. */
    @Test
    void whatWasStoppedLeavesItsRoom() {
        for (int i = 0; i < ShieldBlows.MOST_SOUNDS; i++) {
            assertEquals(1, blows.begin(heard(1, i, 1, 0)).size());
        }
        assertEquals(List.of(), blows.begin(heard(1, 0, 1, 0)), "one too many");
        assertEquals(ShieldBlows.MOST_SOUNDS, blows.playing(false, sound -> true));
        assertEquals(0, blows.playing(true, sound -> true));
        assertEquals(0, blows.playing(false, sound -> true));
    }

    /** A great hit goes over into its dull sound, both shares together as loud as one. */
    @Test
    void aGreatHitSoundsDullFromAfar() {
        ResourceLocation near = ResourceLocation.fromNamespaceAndPath("neutron", "near");
        ResourceLocation far = ResourceLocation.fromNamespaceAndPath("neutron", "far");
        assertEquals(List.of(near), files(new Heard(1, 2, near, far, 0.0, Vec3.ZERO, 0.8, 0.0f, false)));
        assertEquals(List.of(near, far), files(new Heard(1, 2, near, far, 0.25, Vec3.ZERO, 0.8, 0.0f, false)));
        assertEquals(List.of(far), files(new Heard(1, 2, near, far, 1.0, Vec3.ZERO, 0.8, 0.0f, false)));
    }

    /** One that goes over into its dull sound plays two files and is still one hit. */
    @Test
    void aHitWithTwoSoundsTakesOnePlace() {
        ResourceLocation near = ResourceLocation.fromNamespaceAndPath("neutron", "near");
        ResourceLocation far = ResourceLocation.fromNamespaceAndPath("neutron", "far");
        for (int i = 0; i < ShieldBlows.MOST_SOUNDS; i++) {
            assertEquals(2, blows.begin(new Heard(i, 2, near, far, 0.5, Vec3.ZERO, 0.8, 0.0f, false)).size(), "hit " + i);
            assertEquals(i + 1, blows.playing(false, sound -> true));
        }
        assertEquals(List.of(), blows.begin(heard(1, 0, 1, 0)));
        assertEquals(ShieldBlows.MOST_SOUNDS, blows.playing(false, sound -> sound.getLocation().equals(far)), "its other sound still plays");
        assertEquals(ShieldBlows.MOST_SOUNDS, blows.playing(false, sound -> sound.getLocation().equals(near)));
        assertEquals(List.of(), blows.begin(new Heard(1, 2, near, far, 0.5, Vec3.ZERO, 0.8, 0.0f, false)), "or it would get only half of its sound");
        assertEquals(0, blows.playing(false, sound -> false));
        assertEquals(2, blows.begin(new Heard(1, 2, near, far, 0.5, Vec3.ZERO, 0.8, 0.0f, false)).size(), "the room is free again");
    }

    private List<ResourceLocation> files(Heard one) {
        return blows.begin(one).stream().map(SoundInstance::getLocation).toList();
    }

    /** Small hits come as thick as rain on many shields: ten a second are heard, and every great one between them. */
    @Test
    void aHailIsNoWallOfSound() {
        int small = 0;
        int great = 0;
        for (int tick = 0; tick < 100; tick++) {
            float now = 10.0f + tick * 0.05f;
            List<Heard> hail = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                hail.add(new Heard(i, 0, ResourceLocation.fromNamespaceAndPath("neutron", "small" + i % 3), null, 0.0, Vec3.ZERO, 0.5, 0.0f, false));
            }
            if (tick % 20 == 0) {
                hail.add(new Heard(99, 2, ResourceLocation.fromNamespaceAndPath("neutron", "great"), null, 0.0, Vec3.ZERO, 0.9, 0.0f, false));
            }
            blows.choose(hail, 0, now);
            for (Heard one : blows.arrived(now)) {
                small += one.size() == 0 ? 1 : 0;
                great += one.size() == 2 ? 1 : 0;
            }
        }
        assertTrue(small >= 30 && small <= 50, small + " in five seconds");
        assertEquals(5, great);
    }

    @Test
    void gunsAndShieldsTogetherShakeNoMoreThanTheGreatestShot() {
        double most = CameraShake.degrees(1.0f, 0.0);
        assertEquals(most, CameraShake.together(most, 1.5));
        assertEquals(0.5, CameraShake.together(0.3, 0.4), 1e-9);
        assertEquals(0.4, CameraShake.together(0.0, 0.4), 1e-9);
    }

    /** Aboard at the place all are heard, half a ship away only the greatest, and one that broke the shield is heard as that alone. */
    @Test
    void howFarAHitIsHeardGoesWithItsWeight() {
        Hit arrow = Hit.of(1, new Vec3(0, 0, 1), 0.18f);
        Hit great = Hit.of(1, new Vec3(0, 0, 1), 0.95f);
        Hit gun = Hit.of(1, new Vec3(0, 0, 1), 0.34f);
        double sixDecibels = 0.5;
        assertEquals(sixDecibels, ShieldBlows.loud(great, 108) / ShieldBlows.loud(great, 35), 0.02);
        assertTrue(ShieldBlows.loud(great, 35) > 0.85 && ShieldBlows.loud(great, 250) > 0.05, "near it stays as it was, and it carries far");
        assertEquals(2.0, ShieldBlows.loud(arrow, 35) / (0.467 * (1.0 - 35.0 / 80.8)), 0.1, "a small one is twice as loud as it was");
        assertEquals(1.0, ShieldBlows.loud(gun, 35) / (0.571 * (1.0 - 35.0 / 112.1)), 0.05, "one of 100 mm as it was");
        assertTrue(ShieldBlows.loud(arrow, 4) > 0.3 && ShieldBlows.loud(arrow, 40) > 0.2 && ShieldBlows.loud(arrow, 90) == 0.0 && ShieldBlows.loud(great, 150) > 0.3);
        assertTrue(ShieldBlows.loud(arrow.taking(0.9f), 50) > 1.7 * ShieldBlows.loud(arrow, 50), "on a shield that is nearly empty");
        assertEquals(List.of(0, 1, 2), Stream.of(0.18f, 0.34f, 0.95f).map(ShieldBlows::size).toList());
    }

    private static Heard heard(int shield, int sound, double loud, float arrives) {
        return new Heard(shield, 1, ResourceLocation.fromNamespaceAndPath("neutron", "hit" + sound), null, 0.0, Vec3.ZERO, loud, arrives, false);
    }

    /** Of each shield the one that is loudest here sounds, once, however many are alike; and none of a shield that broke. */
    @Test
    void ofEachShieldOneIsHeard() {
        Heard near = heard(1, 0, 0.4, 0.05f);
        blows.choose(List.of(near, near, heard(1, 2, 0.1, 1.9f), near), 0, 1);
        assertEquals(List.of(), blows.arrived(1.04f), "its wave is still on the way");
        assertEquals(List.of(near), blows.arrived(1.06f));
        assertEquals(List.of(), blows.arrived(9.0f));
        Heard broke = new Heard(1, 1, near.sound(), null, 0.0, Vec3.ZERO, 0.9, 0.0f, true);
        Heard other = heard(2, 1, 0.3, 0.2f);
        blows.choose(List.of(near, broke, near, other, heard(3, 0, 0.0, 0.1f)), 0, 1);
        assertEquals(List.of(other), blows.arrived(1.3f), "the third is too far away");
        blows.choose(List.of(near, heard(2, 0, 0.3, 0.06f)), 0, 1);
        assertEquals(List.of(near), blows.arrived(1.3f), "two alike in one moment");
    }

    /** A hail on 64 ships for ten seconds, each sound three seconds long. */
    @Test
    void aBattleLeavesRoomForOtherSounds() {
        List<Float> ends = new ArrayList<>();
        int begun = 0;
        for (float now = 0; now < 10; now += 0.05f) {
            float at = now;
            ends.removeIf(end -> end < at);
            blows.choose(IntStream.range(0, 64).mapToObj(i -> heard(i, i % 3, 0.2 + 0.01 * i, 0.03f * i)).toList(), ends.size(), now);
            for (Heard one : blows.arrived(now)) {
                ends.add(now + 3.0f);
                begun++;
            }
            assertTrue(ends.size() <= ShieldBlows.MOST_SOUNDS, ends.size() + " at " + now);
        }
        assertTrue(begun > 20, "and it does not fall silent: " + begun);
    }

    /** What waited is gone after a pause or once the shields are told anew, and leaves its room to others. */
    @Test
    void nothingIsMadeUpForAfterAPause() {
        List<Heard> many = IntStream.range(0, 40).mapToObj(i -> heard(i, i, 0.5, 1.0f)).toList();
        blows.choose(many, 0, 1);
        assertEquals(List.of(), blows.arrived(11.0f), "ten seconds later");
        blows.choose(many, 0, 11);
        blows.toldAnew();
        assertEquals(List.of(), blows.arrived(12.1f));
        blows.choose(many, 5, 13);
        assertEquals(ShieldBlows.MOST_SOUNDS - 5, blows.arrived(14.1f).size());
    }

    @Test
    void thePlayerIsAskedOnce() {
        ModConfigSpec.Builder options = new ModConfigSpec.Builder();
        CombatClient.defineOptions(options);
        assertTrue(options.build().getSpec().contains("shieldShake"));
    }
}
