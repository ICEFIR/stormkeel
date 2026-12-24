package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.sim.GunTuning;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
        assertEquals(1.0f, MuzzleBlast.part(0));
        assertEquals(1.0f, MuzzleBlast.part(12));
        assertEquals(0.012f, MuzzleBlast.part(1000), 1e-6f);
    }

    @Test
    void whoStandsNearIsShakenAsStronglyAsTheShotIs() {
        assertEquals(CameraShake.degrees(1.0f, 0.0) / 8.0, CameraShake.degrees(0.125f, 0.0), 1e-9, "a deck gun beside a great one");
        assertEquals(CameraShake.degrees(1.0f, 0.0) / 2.0, CameraShake.degrees(1.0f, 30.0), 1e-9);
        assertTrue(CameraShake.degrees(1.0f, 0.0) < 2.0, "never so much that one loses the horizon");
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
