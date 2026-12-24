package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.sim.GunTuning;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class MuzzleBlastTest {
    @Test
    void theBoreComesFromTheTableOfGuns() {
        assertEquals(0.1f, GunTuning.caliber(GunTuning.DECK_GUN.id()), 1e-6f);
        assertEquals(0.8f, GunTuning.caliber(GunTuning.GREAT_GUN.id()), 1e-6f);
        assertEquals(0.0f, GunTuning.caliber(250));
        assertTrue(GunTuning.caliber(GunTuning.DECK_GUN.id()) < MuzzleBlast.GREAT && GunTuning.caliber(GunTuning.GREAT_GUN.id()) >= MuzzleBlast.GREAT);
    }

    @Test
    void aGreatGunRollsFromAfarAndComesLate() {
        assertEquals(NativeSimBridge.SOUND_LEVIATHAN_CANNON, MuzzleBlast.soundAt(MuzzleBlast.FAR, 0.8f));
        assertEquals(NativeSimBridge.SOUND_LEVIATHAN_DISTANT, MuzzleBlast.soundAt(MuzzleBlast.FAR + 1.0, 0.8f));
        assertEquals(NativeSimBridge.SOUND_LEVIATHAN_CANNON, MuzzleBlast.soundAt(MuzzleBlast.FAR + 1.0, 0.1f), "a deck gun has no such roll");
        assertEquals(0, MuzzleBlast.late(10.0));
        assertEquals(20, MuzzleBlast.late(340.0));
    }

    @Test
    void aGreatSalvoSharesItsSmoke() {
        assertEquals(1.0f, MuzzleBlast.part(0));
        assertEquals(1.0f, MuzzleBlast.part(12));
        assertEquals(0.012f, MuzzleBlast.part(1000), 1e-6f);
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
