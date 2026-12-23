package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.net.NeutronShieldsPayload;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShieldLookTest {
    private static final int FULL = NeutronShieldsPayload.STRENGTH_STEPS;
    private static final int BROKEN = NeutronShieldsPayload.STEP_BROKEN;
    private static final Vector3f OUTSIDE = new Vector3f(0, 0, 4);
    private static final Vector3f LEFT = new Vector3f(-1, 0, 0.2f);

    private static final class Seen {
        int pieces;
        double light;
        double brightest;
        double lightLeft;
        double lightBelow;
    }

    private static Seen see(ShieldLook look, Vector3f eye, float now) {
        Seen seen = new Seen();
        look.draw((a, b, c, d, red, green, blue, alpha) -> {
            for (Vector3f corner : new Vector3f[] {a, b, c, d}) {
                assertTrue(corner.isFinite());
            }
            assertTrue(alpha > 0 && alpha <= 1 && red >= 0 && red <= 1 && green >= 0 && green <= 1 && blue >= 0 && blue <= 1);
            seen.pieces++;
            seen.light += alpha;
            seen.brightest = Math.max(seen.brightest, alpha);
            seen.lightLeft += a.x < 0 ? alpha : 0;
            seen.lightBelow += a.y < 0 ? alpha : 0;
        }, eye, 10, new float[] {0.2f, 0.9f, 1f}, now);
        return seen;
    }

    @Test
    void atRestItIsHardlyThere() {
        ShieldLook look = new ShieldLook(3, FULL, false, 0);
        assertTrue(see(look, OUTSIDE, 1).brightest < 0.25);
        assertTrue(see(look, new Vector3f(), 1).brightest < 0.03, "from the middle there is no rim");
    }

    @Test
    void aHitLightsItsSideAndIsGoneAfterAMoment() {
        ShieldLook look = new ShieldLook(3, FULL, false, 0);
        look.hit(LEFT, 1);
        look.hit(new Vector3f(), 1); // no direction: nothing to show
        Seen soon = see(look, OUTSIDE, 1.05f);
        assertTrue(soon.brightest > 0.5 && soon.lightLeft > 0.5 * soon.light, soon.brightest + " " + soon.lightLeft / soon.light);
        assertTrue(see(look, new Vector3f(0, 0, 0.1f), 1.05f).brightest < 0.4, "the crew is not blinded");
        assertEquals(see(new ShieldLook(3, FULL, false, 0), OUTSIDE, 2.5f).light, see(look, OUTSIDE, 2.5f).light, 1.0e-3);
    }

    @Test
    void onlyAWeakOneHasCracksAndMoreTheWeakerItIs() {
        int whole = see(new ShieldLook(3, FULL, false, 0), OUTSIDE, 1).pieces;
        assertTrue(see(new ShieldLook(3, FULL / 2, false, 0), OUTSIDE, 1).pieces <= whole);
        int cracked = see(new ShieldLook(3, FULL / 4, false, 0), OUTSIDE, 1).pieces;
        int nearlyBroken = see(new ShieldLook(3, 1, false, 0), OUTSIDE, 1).pieces;
        assertTrue(whole + 40 < cracked && cracked + 200 < nearlyBroken, whole + " " + cracked + " " + nearlyBroken);
    }

    @Test
    void cracksGatherWhereItWasHit() {
        ShieldLook hit = new ShieldLook(3, 1, false, 0);
        ShieldLook other = new ShieldLook(3, 1, false, 0);
        for (int i = 0; i < 4; i++) {
            hit.hit(new Vector3f(-1, 0.1f * i, 0), 1);
            other.hit(new Vector3f(1, 0.1f * i, 0), 1);
        }
        Seen left = see(hit, OUTSIDE, 3); // the light of the hits is long gone
        Seen right = see(other, OUTSIDE, 3);
        assertTrue(left.lightLeft > 0.7 * left.light && right.lightLeft < 0.3 * right.light, left.lightLeft / left.light + " " + right.lightLeft / right.light);
    }

    @Test
    void itFailsFromTheHitOnStaysAwayAndComesBackFromBelow() {
        ShieldLook look = new ShieldLook(3, FULL, false, 0);
        look.hit(LEFT, 1);
        look.strength(BROKEN, 1);
        assertTrue(see(look, OUTSIDE, 1.1f).brightest > 0.3);
        Seen half = see(look, OUTSIDE, 1.7f);
        assertTrue(half.pieces > 100 && half.pieces < 500 && half.lightLeft < 0.35 * half.light, half.pieces + " " + half.lightLeft / half.light);
        look.strength(BROKEN, 1.8f); // told twice: it does not fail twice
        assertEquals(0, see(look, OUTSIDE, 1.01f + ShieldLook.FAIL_S).pieces);
        look.hit(LEFT, 3);
        assertEquals(0, see(look, OUTSIDE, 3.1f).pieces, "nothing is there to be hit");
        look.strength(FULL / 2, 4);
        Seen early = see(look, OUTSIDE, 4.3f);
        assertTrue(early.pieces > 0 && early.lightBelow > 0.95 * early.light);
        look.strength(FULL / 2 + 1, 4.4f); // it goes on rising
        assertTrue(see(look, OUTSIDE, 4.4f).pieces < 400);
        assertTrue(see(look, OUTSIDE, 4.01f + ShieldLook.RISE_S).pieces > 500);
    }

    @Test
    void anEmptyOneFadesWithoutABang() {
        ShieldLook look = new ShieldLook(3, 2, false, 0);
        look.strength(0, 1);
        assertTrue(see(look, OUTSIDE, 1.1f).brightest < 0.8);
        assertEquals(0, see(look, OUTSIDE, 1.01f + ShieldLook.FADE_S).pieces);
        look.strength(BROKEN, 3); // it is down already
        assertEquals(0, see(look, OUTSIDE, 3.1f).pieces);
        assertFalse(see(new ShieldLook(3, 0, true, 0), OUTSIDE, 1).pieces > 0);
    }
}
