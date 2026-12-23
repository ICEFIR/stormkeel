package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.block.ShieldPeople;
import dev.projectneutron.neutron.client.ShieldDomes.Placed;
import dev.projectneutron.neutron.net.NeutronShieldsPayload;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Dome;
import dev.projectneutron.neutron.sim.ShieldBody;
import dev.projectneutron.neutron.sim.ShieldBody.Face;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShieldLookTest {
    private static final int FULL = NeutronShieldsPayload.STRENGTH_STEPS;
    private static final int BROKEN = NeutronShieldsPayload.STEP_BROKEN;

    private static final ShieldStyle FAE = ShieldStyle.of(ShieldPeople.FAE, 0);

    static final ShieldBody STONE = ShieldBody.stone(new Vec3(3, 1, 0), new Vec3(40, 12, 15), List.of(
        new Face(new Vec3(1, 1, 0).normalize(), 30), new Face(new Vec3(0, 1, 1).normalize(), 15), new Face(new Vec3(0, 1, -1).normalize(), 15)));

    private static Placed placed(ShieldBody body, ShieldPeople people, ShieldLook look) {
        Dome dome = new Dome(1, 0L, BlockPos.ZERO, body, 0, people, FULL);
        return Placed.of(look, dome, new Vec3(0, 0, 90), dome.middle(), new Vec3(1, 0, 0), new Vec3(0, 1, 0), new Vec3(0, 0, 1));
    }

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
        assertEquals(1.0f, look.age(0, 0));
        look.hit(new Vector3f(2, 0, 0), 1);
        look.hit(new Vector3f(0, 0, 3), 1.5f);
        look.hit(new Vector3f(), 1.6f); // from nowhere
        assertEquals(new Vector3f(0, 0, 1), look.towards(0));
        assertEquals(new Vector3f(1, 0, 0), look.towards(1));
        assertTrue(look.age(0, 1.6f) < look.age(1, 1.6f));
        assertEquals(1.0f, look.age(0, 1.51f + ShieldLook.GLOWS));
    }

    /** Told is only the way from the middle. On an oval the ring begins at the surface there, on a stone the sign stands on the face that the way leaves through. */
    @Test
    void aHitIsShownWhereItWas() {
        ShieldLook look = new ShieldLook(FULL, false, 0);
        look.hit(new Vector3f(30, 6, 5), 1);
        ShieldBody oval = new ShieldBody(Vec3.ZERO, new Vec3(40, 12, 15), List.of());
        Vec3 on = placed(oval, ShieldPeople.FAE, look).hit(0);
        assertEquals(0.0, oval.gap(on), 1.0e-6);
        assertEquals(0.0, on.normalize().distanceTo(new Vec3(30, 6, 5).normalize()), 1.0e-6);

        assertTrue(placed(STONE, ShieldPeople.DWARF, look).showsSigns());
        assertFalse(placed(oval, ShieldPeople.DWARF, look).showsSigns(), "a round one has no faces");
        for (int i = 0; i < STONE.faces().size(); i++) {
            List<Vec3> face = STONE.corners().get(i);
            Vec3 middle = face.stream().reduce(Vec3.ZERO, Vec3::add).scale(1.0 / face.size());
            look.hit(middle.toVector3f(), 2);
            assertEquals(i, placed(STONE, ShieldPeople.DWARF, look).hit(0).x);
            assertEquals(0.0, STONE.gap(placed(STONE, ShieldPeople.FAE, look).hit(0).add(STONE.middle())), 1.0e-4, "a ring on a stone begins on its surface");
        }
    }

    /** A sign lies on its face, inside its edges, upright, and no neighbour bears the same. */
    @Test
    void signsStandInTheirFaces() {
        List<List<Vec3>> corners = STONE.corners();
        List<ShieldSigns.Place> places = ShieldSigns.places(STONE, corners);
        Set<Integer> used = new HashSet<>();
        for (int i = 0; i < corners.size(); i++) {
            Face face = STONE.faces().get(i);
            ShieldSigns.Place sign = places.get(i);
            used.add(sign.sign());
            assertTrue(sign.size() > 1.0, "face " + i);
            assertEquals(0.0, sign.right().cross(sign.up()).distanceTo(face.outward()), 1.0e-9, "seen from outside it is not mirrored");
            for (double x = -1; x <= 1; x += 2) {
                for (double y = -1; y <= 1; y += 2) {
                    Vec3 corner = sign.middle().add(sign.right().scale(x * sign.size())).add(sign.up().scale(y * sign.size()));
                    assertEquals(face.distance(), corner.dot(face.outward()), 1.0e-9);
                    assertTrue(STONE.faces().stream().allMatch(other -> corner.dot(other.outward()) <= other.distance() + 1.0e-9), "face " + i);
                }
            }
        }
        assertEquals(ShieldSigns.SIGNS.length, used.size());
        assertTrue(places.get(4).turn() == 0.0 && places.get(1).turn() == 1.0, "the lowest face wakes first, the top last");
    }

    @Test
    void theStrokesReachTheShader() {
        long strokes = ShieldSigns.glsl().split("vec4\\(").length - 1;
        assertEquals(List.of(ShieldSigns.SIGNS).stream().mapToInt(sign -> sign.length).sum(), strokes);
        List<Float> all = new ArrayList<>();
        for (float[][] sign : ShieldSigns.SIGNS) {
            for (float[] stroke : sign) {
                for (float end : stroke) {
                    all.add(Math.abs(end));
                }
            }
        }
        assertTrue(all.stream().allMatch(end -> end <= 1.0f));
    }
}
