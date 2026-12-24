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

    @Test
    void theLastTwoHitsAreSeenAndEndByThemselves() {
        ShieldLook look = new ShieldLook(FULL, false, 0);
        assertEquals(1.0f, look.age(FAE, 0, 0));
        look.hit(new Vector3f(2, 0, 0), 1);
        look.hit(new Vector3f(0, 0, 3), 1.5f);
        look.hit(new Vector3f(), 1.6f); // from nowhere
        assertEquals(new Vector3f(0, 0, 1), look.towards(0));
        assertEquals(new Vector3f(1, 0, 0), look.towards(1));
        assertTrue(look.age(FAE, 0, 1.6f) < look.age(FAE, 1, 1.6f));
        assertEquals(1.0f, look.age(FAE, 0, 1.51f + FAE.glows()));
    }

    /** Told is only the way from the middle. The ring begins on the shield in that direction. */
    @Test
    void aHitIsShownWhereItWas() {
        ShieldLook look = new ShieldLook(FULL, false, 0);
        look.hit(new Vector3f(30, 6, 5), 1);
        ShieldBody oval = new ShieldBody(new Vec3(3, 1, 0), new Vec3(40, 12, 15));
        Dome dome = new Dome(1, 0L, BlockPos.ZERO, oval, 0, ShieldPeople.FAE, FULL);
        Vec3 on = Placed.of(look, dome, new Vec3(0, 0, 90), dome.middle(), new Vec3(1, 0, 0), new Vec3(0, 1, 0), new Vec3(0, 0, 1)).hit(0);
        assertEquals(0.0, oval.gap(on.add(oval.middle())), 1.0e-5);
        assertEquals(0.0, on.normalize().distanceTo(new Vec3(30, 6, 5).normalize()), 1.0e-6);
    }

    /** Only the humans' light runs along the ship, and longer; all three can be told apart by their colour. */
    @Test
    void eachPeopleHasItsOwnLight() {
        ShieldStyle human = ShieldStyle.of(ShieldPeople.HUMAN, 0);
        ShieldStyle dwarf = ShieldStyle.of(ShieldPeople.DWARF, 0);
        assertTrue(human.waves() && !FAE.waves() && !dwarf.waves() && human.glows() > FAE.glows());
        assertTrue(human.rest() < FAE.rest() && human.rim() < FAE.rim(), "at rest it is hardly there");
        assertTrue(FAE.colour()[2] > FAE.colour()[0] && human.colour()[1] > dwarf.colour()[1] + 0.2f, "cyan, sun gold and ember");
    }
}
