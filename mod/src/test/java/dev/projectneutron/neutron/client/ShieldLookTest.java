package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.block.ShieldPeople;
import dev.projectneutron.neutron.client.ShieldDomes.Placed;
import dev.projectneutron.neutron.net.NeutronShieldsPayload;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Dome;
import dev.projectneutron.neutron.sim.ShieldBody;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShieldLookTest {
    private static final int FULL = NeutronShieldsPayload.STRENGTH_STEPS;
    private static final int BROKEN = NeutronShieldsPayload.STEP_BROKEN;

    private static final ShieldStyle FAE = ShieldStyle.of(ShieldPeople.FAE, 0);

    @Test
    void itStandsBreaksStaysAwayAndWakes() {
        ShieldLook look = new ShieldLook(FULL, false, 0);
        assertTrue(look.isSeen(FAE, 0) && look.stands() && look.woken(FAE, 0) == 1.0f && look.broken(FAE, 0) == -1.0f);
        look.strength(BROKEN, 1);
        assertTrue(look.isSeen(FAE, 1.5f) && !look.stands() && look.broken(FAE, 1.5f) > 0.4f);
        assertFalse(look.isSeen(FAE, 1.01f + FAE.breaks()));
        look.strength(BROKEN, 5);
        assertFalse(look.isSeen(FAE, 5), "it does not break twice");
        look.strength(10, 6);
        assertTrue(look.isSeen(FAE, 6) && look.woken(FAE, 6) == 0.0f && look.stands());
        assertTrue(look.isSeen(FAE, 9) && look.woken(FAE, 9) == 1.0f);
        assertFalse(new ShieldLook(BROKEN, true, 0).isSeen(FAE, 0));
        assertFalse(new ShieldLook(0, true, 0).isSeen(FAE, 0));
    }

    @Test
    void anEmptyOneFadesAndAWeakOneIsDimmer() {
        ShieldLook look = new ShieldLook(FULL, false, 0);
        float full = look.light(1);
        look.strength(4, 1);
        assertTrue(look.light(1) < full && look.strength() == 0.125f);
        look.strength(0, 2);
        assertTrue(look.isSeen(FAE, 2.5f) && look.broken(FAE, 2.5f) == -1.0f && look.light(3.4f) < look.light(2.1f));
        assertFalse(look.isSeen(FAE, 2.01f + ShieldLook.FADES));
    }

    /** Four are seen at once, and each ends by itself. Many small ones do not wipe out a heavy one. */
    /** What {@link ShieldWave#told} says of the heaviest and strongest hit in the moment it lands. */
    private static final float HEAVIEST = 16 * (64 * 63 + 63);

    @Test
    void theNewestHitsAreSeenButAHeavyOneStays() {
        ShieldLook look = new ShieldLook(FULL, false, 0);
        assertEquals(-1.0f, look.told(0, 0));
        look.hit(new Vector3f(2, 0, 0), 1.0f, 1.0f, false, 1);
        look.hit(new Vector3f(), 1.0f, 1.0f, false, 1.1f); // from nowhere
        for (int i = 0; i < 10; i++) {
            look.hit(new Vector3f(0, 0, 3), 0.2f, 0.2f, false, 1.2f + 0.02f * i);
        }
        assertEquals(new Vector3f(0, 0, 1), look.towards(0));
        assertEquals(new Vector3f(1, 0, 0), look.towards(ShieldLook.HITS - 1));
        assertEquals(HEAVIEST + 0.5f, look.told(ShieldLook.HITS - 1, 1.5f), 1.0e-2);
        assertEquals(-1.0f, look.told(0, 1.5f + ShieldWave.lasts(0.2f)));
        assertTrue(look.told(ShieldLook.HITS - 1, 1.5f + ShieldWave.lasts(0.2f)) > 0.0f);
        assertEquals(-1.0f, look.told(ShieldLook.HITS - 1, 1.01f + ShieldWave.lasts(1.0f)));
    }

    /** As long as its wave runs, for all that comes after it: before it was gone when it had run two thirds of its way. */
    @Test
    void aHeavyHitIsSeenToItsEnd() {
        ShieldLook look = new ShieldLook(FULL, false, 0);
        float heavy = 0.7f;
        look.hit(new Vector3f(1, 0, 0), heavy, heavy, false, 1);
        for (float now = 1.1f; now < 0.95f + ShieldWave.lasts(heavy); now += 0.05f) {
            look.hit(new Vector3f(0, 0, 1), 0.4f, 0.4f, false, now);
            float at = now;
            assertTrue(IntStream.range(0, ShieldLook.HITS).anyMatch(i -> look.towards(i).x() == 1.0f && look.told(i, at) >= 0.0f), "it must still be there at " + now);
        }
        assertEquals(1.0f, look.towards(0).z(), "and the last small one is seen as well");
        for (int i = 0; i < 6; i++) {
            look.hit(new Vector3f(0, 1, 0), 1.0f, 1.0f, false, 9 + 0.1f * i);
        }
        assertEquals(9.5f, 10 - (look.told(0, 10) - HEAVIEST), 1.0e-2, "of equal ones the newest stay");
        assertEquals(9.2f, 10 - (look.told(3, 10) - HEAVIEST), 1.0e-2);
    }

    /** An arrow and the shell that breaks it in one tick: it opens where the shell struck, whichever is told first, and the shell's wave runs on to its end. */
    @Test
    void theBlowThatBreaksItRunsOnToItsEnd() {
        for (boolean shellFirst : new boolean[] {true, false}) {
            ShieldLook look = new ShieldLook(FULL, false, 0);
            for (int i = 0; i < 6; i++) {
                boolean shell = shellFirst == (i == 0) && (shellFirst || i == 5);
                look.hit(shell ? new Vector3f(1, 0, 0) : new Vector3f(0, 0, 1), shell ? 1.0f : 0.2f, shell ? 1.0f : 0.2f, shell, 1);
            }
            look.strength(BROKEN, 1);
            assertEquals(new Vector3f(1, 0, 0), look.towards(0), "the first one is the shell's");
            float end = 1 + ShieldWave.lasts(1.0f);
            assertTrue(end > 2 + FAE.breaks() && look.isSeen(FAE, end - 0.1f) && look.told(0, end - 0.1f) > 0.0f && !look.stands());
            assertEquals(0.0f, look.whole(FAE, end - 0.1f), "only the wave is left");
            assertEquals(0.4f, look.whole(FAE, 0.4f, end - 0.1f), "and a sheet that it passes");
            assertFalse(look.isSeen(FAE, end + 0.01f));
        }
        ShieldLook weak = new ShieldLook(FULL, false, 0);
        for (int i = 0; i < 9; i++) {
            weak.hit(new Vector3f(i == 2 ? 1 : 0, 0, i == 2 ? 0 : 1), i == 2 ? 0.1f : 0.9f, i == 2 ? 0.1f : 0.9f, i == 2, 1);
        }
        weak.strength(BROKEN, 1);
        assertEquals(new Vector3f(1, 0, 0), weak.towards(0), "also a light one, among many heavier ones");
        ShieldLook look = new ShieldLook(FULL, false, 0);
        look.hit(new Vector3f(1, 0, 0), 1.0f, 1.0f, true, 1);
        look.strength(BROKEN, 1);
        look.strength(FULL, 2);
        look.hit(new Vector3f(0, 0, 1), 0.2f, 0.2f, false, 2);
        look.strength(BROKEN, 3);
        assertEquals(new Vector3f(0, 0, 1), look.towards(0), "it has stood again since");
    }

    /** Told is only the way from the middle. The ring begins on the shield in that direction. */
    @Test
    void aHitIsShownWhereItWas() {
        ShieldLook look = new ShieldLook(FULL, false, 0);
        look.hit(new Vector3f(30, 6, 5), 0.5f, 0.5f, false, 1);
        ShieldBody oval = new ShieldBody(new Vec3(3, 1, 0), new Vec3(40, 12, 15));
        Dome dome = new Dome(1, 0L, BlockPos.ZERO, oval, 0, ShieldPeople.FAE, FULL);
        Vec3 on = Placed.of(look, dome, new Vec3(0, 0, 90), dome.middle(), new Vec3(1, 0, 0), new Vec3(0, 1, 0), new Vec3(0, 0, 1)).hit(0);
        assertEquals(0.0, oval.gap(on.add(oval.middle())), 1.0e-5);
        assertEquals(0.0, on.normalize().distanceTo(new Vec3(30, 6, 5).normalize()), 1.0e-6);
    }

    /** A hit runs the same way over all of them; only the humans' light leaves a trail. All three can be told apart by their colour. */
    @Test
    void eachPeopleHasItsOwnLight() {
        ShieldStyle human = ShieldStyle.of(ShieldPeople.HUMAN, 0);
        ShieldStyle dwarf = ShieldStyle.of(ShieldPeople.DWARF, 0);
        assertTrue(human.trail() > FAE.trail() && human.trail() > dwarf.trail());
        assertTrue(human.rest() < FAE.rest() && human.rim() < FAE.rim(), "at rest it is hardly there");
        assertTrue(FAE.colour()[2] > FAE.colour()[0] && human.colour()[1] > dwarf.colour()[1] + 0.2f, "cyan, sun gold and ember");
    }

    /** Its light trembles for a second, and the more the larger the part that a hit took. */
    @Test
    void itTremblesFromAHitThatTookMuchOfIt() {
        float[] least = new float[3];
        for (int i = 0; i < 3; i++) {
            ShieldLook look = new ShieldLook(NeutronShieldsPayload.STRENGTH_STEPS, false, 0);
            look.shaken(0.03f + 0.45f * i, 1);
            look.shaken(0.01f, 1.05f); // a small one after it calms nothing
            least[i] = 1.0f;
            for (float now = 1.0f; now < 1.6f; now += 0.005f) {
                least[i] = Math.min(least[i], look.light(now));
            }
            assertEquals(1.0f, look.light(1.0f + ShieldLook.TREMBLES), 1e-6f);
        }
        assertTrue(least[0] > 0.97f && least[1] < 0.9f && least[2] < 0.7f && least[2] > 0.3f, least[0] + " " + least[1] + " " + least[2]);
    }
}
