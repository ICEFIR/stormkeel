package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.net.NeutronFlightsPayload;
import dev.projectneutron.neutron.sim.GunTuning;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class MuzzleBlastTest {
    @Test
    void theBoreComesFromTheTableOfGuns() {
        assertEquals(new GunTuning.Bore(0.1f, 4.0f), GunTuning.bore(GunTuning.DECK_GUN.id()));
        assertEquals(new GunTuning.Bore(0.0f, 0.0f), GunTuning.bore(250));
        assertTrue(GunTuning.bore(GunTuning.DECK_GUN.id()).caliber() < MuzzleBlast.GREAT && GunTuning.bore(GunTuning.GREAT_GUN.id()).caliber() >= MuzzleBlast.GREAT);
    }

    @Test
    void aGreatGunRollsFromAfarAndComesLate() {
        assertEquals(0.0, MuzzleBlast.far(MuzzleBlast.ONLY_NEAR));
        assertEquals(0.5, MuzzleBlast.far((MuzzleBlast.ONLY_NEAR + MuzzleBlast.ONLY_FAR) / 2.0), 1e-9);
        assertEquals(1.0, MuzzleBlast.far(MuzzleBlast.ONLY_FAR));
        assertEquals(0, MuzzleBlast.late(8.0));
        assertEquals(20, MuzzleBlast.late(343.0));
    }

    @Test
    void aGreatSalvoSharesItsSmoke() {
        double[] felt = new double[1000];
        Arrays.fill(felt, 0.5);
        assertEquals(1.0f, MuzzleBlast.part(new double[]{0.5}, 0));
        assertEquals(1.0f, MuzzleBlast.part(Arrays.copyOf(felt, 12), 11));
        for (int shot : new int[]{0, 500, 999}) {
            assertEquals(0.012f, MuzzleBlast.part(felt, shot), 1e-6f, "guns of one battery share alike");
        }
    }

    @Test
    void aGreatGunNearByLosesNothingToACrowd() {
        GunTuning.Bore deckGun = GunTuning.bore(GunTuning.DECK_GUN.id()), greatGun = GunTuning.bore(GunTuning.GREAT_GUN.id());
        for (double away : new double[]{0.0, 100.0, 400.0}) {      // beside the viewer, just heard, and not heard at all
            double[] felt = new double[1001];
            Arrays.fill(felt, MuzzleBlast.felt(deckGun, away));
            felt[0] = MuzzleBlast.felt(greatGun, 50.0);
            assertTrue(felt[0] > felt[1], "it comes first");
            assertTrue(MuzzleBlast.isHeard(felt[0], 0));
            assertEquals(1.0f, MuzzleBlast.part(felt, 0));
            assertEquals(away < 200.0, MuzzleBlast.isHeard(felt[1], 1), "a gun out of earshot takes no place");
            assertFalse(MuzzleBlast.isHeard(felt[12], 12));
        }
        assertTrue(MuzzleBlast.felt(greatGun, 50.0) > MuzzleBlast.felt(greatGun, 200.0), "of two alike the nearer comes first");
    }

    @Test
    void whoStandsNearIsShakenAsStronglyAsTheShotIs() {
        assertEquals(CameraShake.degrees(1.0f, 0.0) / 8.0, CameraShake.degrees(0.125f, 0.0), 1e-9, "a deck gun beside a great one");
        assertEquals(CameraShake.degrees(1.0f, 0.0) / 2.0, CameraShake.degrees(1.0f, 30.0), 1e-9);
        assertTrue(CameraShake.degrees(1.0f, 0.0) < 2.0, "never so much that one loses the horizon");
    }

    @Test
    void theFireIsAsLargeAsItShouldBe() {
        double tongue = MuzzleBlast.reach(MuzzleBlast.TONGUE), ball = MuzzleBlast.breadth(MuzzleBlast.BALL), smoke = MuzzleBlast.reach(MuzzleBlast.SMOKE_AHEAD);
        assertTrue(tongue >= 25.0 && tongue <= 30.0, "tongue " + tongue);
        assertEquals(21.0, ball, 2.0, "three times a barrel that is seven wide");
        assertTrue(smoke >= 33.0 && smoke <= 42.0, "smoke " + smoke);
    }

    @Test
    void nothingIsLeftOfAWorldThatIsGone() {
        ShellRenderer.forget();
        CameraShake.add(1.0f, 0.0, 0);
        CameraShake.tick();
        assertTrue(CameraShake.now() > 0.0);
        CameraShake.add(1.0f, 100.0, 3);
        GunSmoke.flash(Vec3.ZERO, 20.0, 100);
        assertTrue(GunSmoke.lit(Vec3.ZERO, 50, 100) > 0.0f);

        ShellRenderer.forget();
        assertEquals(0.0, CameraShake.now());
        assertEquals(0.0f, GunSmoke.lit(Vec3.ZERO, 50, 100));
        for (int i = 0; i < 10; i++) {
            CameraShake.tick();
            assertEquals(0.0, CameraShake.now(), "a blow that was still on its way");
        }
    }

    @Test
    void aFlashMakesRoomAsSoonAsItIsOut() {
        ShellRenderer.forget();
        for (int i = 0; i < 16; i++) {
            GunSmoke.flash(Vec3.ZERO, 20.0, 100);
        }
        Vec3 elsewhere = new Vec3(500.0, 0.0, 0.0);
        GunSmoke.flash(elsewhere, 20.0, 103);
        assertEquals(0.0f, GunSmoke.lit(elsewhere, 50, 103), "all places are taken as long as they glow");
        GunSmoke.flash(elsewhere, 20.0, 104);
        assertEquals(1.0f, GunSmoke.lit(elsewhere, 50, 104));
        ShellRenderer.forget();
    }

    @Test
    void anUnknownGunTakesNothingFromTheOthers() {
        long shots = Stream.concat(Stream.of(round(NeutronFlightsPayload.LAUNCHED, GunTuning.GREAT_GUN.id()), round(NeutronFlightsPayload.LAUNCHED | NeutronFlightsPayload.MISSILE, 0)),
            Stream.generate(() -> round(NeutronFlightsPayload.LAUNCHED, 250)).limit(100)).filter(MuzzleBlast::isShot).count();
        assertEquals(1, shots);
        assertFalse(MuzzleBlast.isShot(round(NeutronFlightsPayload.WHY_MASK, GunTuning.GREAT_GUN.id())), "it flies already");
    }

    private static NeutronFlightsPayload.Round round(int why, int gun) {
        return new NeutronFlightsPayload.Round(1, why, Vec3.ZERO, new Vec3(1.0, 0.0, 0.0), gun);
    }

    @Test
    void theThunderOfAGreatGunFadesOutAt512Blocks() {
        for (GunTuning.Bore bore : new GunTuning.Bore[]{new GunTuning.Bore(0.8f, 30.0f), new GunTuning.Bore(1.6f, 60.0f)}) {
            assertEquals(1.0, MuzzleBlast.loud(bore, 0.0));
            double inside = MuzzleBlast.loud(bore, 511.0);
            assertTrue(inside > 0.0 && inside < 0.01, "it does not break off");
            assertEquals(0.0, MuzzleBlast.loud(bore, 512.0));
        }
    }

    @Test
    void noGunIsHeardLessFarThanSixtyFourBlocks() {
        double before = 64.0;
        for (int millimetres = 1; millimetres <= 800; millimetres++) {
            double heard = new GunTuning.Bore(millimetres / 1000.0f, 1.0f).heard();
            assertTrue(heard > before, "strength adds to it");
            assertTrue(heard >= 0.64 * millimetres - 1e-3, "not less than before");
            before = heard;
        }
    }

    @Test
    void whoHearsAShotIsToldOfItAndOfNothingElseSoFarAway() {
        Vec3 far = new Vec3(511.0, 0.0, 0.0), near = new Vec3(383.0, 0.0, 0.0);
        int great = GunTuning.GREAT_GUN.id(), small = GunTuning.DECK_GUN.id();
        assertTrue(round(NeutronFlightsPayload.LAUNCHED, great).concerns(far));
        assertFalse(round(NeutronFlightsPayload.LAUNCHED, great).concerns(new Vec3(513.0, 0.0, 0.0)));
        assertFalse(round(NeutronFlightsPayload.LAUNCHED, small).concerns(new Vec3(385.0, 0.0, 0.0)), "nobody hears it there");
        assertTrue(round(NeutronFlightsPayload.LAUNCHED, small).concerns(near));
        for (int why : new int[]{NeutronFlightsPayload.FLIES_ON, NeutronFlightsPayload.BOUNCED, NeutronFlightsPayload.LAUNCHED | NeutronFlightsPayload.MISSILE}) {
            assertFalse(round(why, great).concerns(far));
            assertTrue(round(why, great).concerns(near));
        }
    }

    @Test
    void smokeStaysWholeAndThenFallsApart() {
        assertEquals(0, GunSmoke.step(0, 100));
        assertEquals(0, GunSmoke.step(55, 100));
        assertEquals(1, GunSmoke.step(56, 100));
        assertEquals(GunSmoke.STEPS - 1, GunSmoke.step(99, 100));
        for (int n = 0; n < GunSmoke.SHAPES * GunSmoke.STEPS; n++) {
            assertNotNull(getClass().getResource("/assets/neutron/textures/particle/gun_smoke_%02d.png".formatted(n)));
        }
    }
}
