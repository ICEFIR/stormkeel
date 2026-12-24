package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.projectneutron.neutron.module.Moved.Moving;
import dev.projectneutron.neutron.module.Moved.Pose;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/** Barrels of different heat that take turns, and a finished gun with slabs on its halves. */
class ShownTest {
    static final String FORGE = """
        {"foot": [0, 0, 0], "parts": [
          {"name": "base", "parent": null, "mesh": "box", "hinge": [0, 0, 0]},
          {"name": "heat", "parent": "base", "mesh": "none", "hinge": [0, 0, 0], "axis": [0, 1, 0], "slide": [0, 4]},
          {"name": "half heat", "parent": "base", "mesh": "none", "hinge": [0, 0, 0], "axis": [0, 1, 0], "slide": [0, 2]},
          {"name": "wheel", "parent": "base", "mesh": "none", "hinge": [0, 0, 0], "axis": [0, 1, 0], "turn": [-180, 180]},
          {"name": "white", "parent": "base", "mesh": "box", "hinge": [0, 0, 0]},
          {"name": "orange", "parent": "base", "mesh": "box", "hinge": [0, 0, 0]},
          {"name": "dark", "parent": "base", "mesh": "box", "hinge": [0, 0, 0]},
          {"name": "gun", "parent": "base", "mesh": "box", "hinge": [0, 0, 0]},
          {"name": "half", "parent": "gun", "mesh": "box", "hinge": [0, 0, 0]},
          {"name": "slab", "parent": "half", "mesh": "box", "hinge": [0, 0, 0]}],
         "geared": {"half heat": ["heat", 0.5]},
         "shown": {"white": ["heat", 1, 2], "orange": ["heat", 2, 3], "dark": ["heat", 3, 4], "gun": ["heat", 4], "slab": ["half heat", 1]}}""";

    private static Machine read(String text) {
        return Machine.read("forge", JsonParser.parseString(text).getAsJsonObject());
    }

    private static List<String> there(Machine of, double heat) {
        Map<Integer, Double> values = Map.of(of.part("heat"), heat);
        return of.parts().stream().map(Machine.Part::name).filter(name -> of.there(of.part(name), values)).filter(name -> !List.of("base", "heat", "half heat", "wheel").contains(name)).toList();
    }

    @Test
    void exactlyOneIsThere() {
        Machine forge = read(FORGE);
        assertEquals(List.of(), there(forge, 0));
        assertEquals(List.of(), there(forge, 0.99));
        assertEquals(List.of("white"), there(forge, 1));
        assertEquals(List.of("white"), there(forge, 1.99));
        assertEquals(List.of("orange"), there(forge, 2));
        assertEquals(List.of("dark"), there(forge, 3));
        assertEquals(List.of("dark"), there(forge, 3.999));
        for (double end : new double[] {4, 4.0000001, 500, 3.9999999}) {      // a joint stops at its end, and a clock may be off by a hair
            assertEquals(List.of("gun", "half", "slab"), there(forge, end));
        }
        assertTrue(forge.there(forge.part("base"), Map.of()));
    }

    /** What rides on it goes with it all the way down, and a rule of its own counts besides. */
    @Test
    void whatItCarriesGoesWithIt() {
        Machine forge = read(FORGE.replace("\"slab\": [\"half heat\", 1]", "\"slab\": [\"half heat\", 0, 1]"));
        assertEquals(List.of("gun", "half"), there(forge, 4));
        assertEquals(List.of(), there(forge, 0.5));
    }

    /** A part that comes out of the lava may be there only from some height on: its own joint may say so. */
    @Test
    void itsOwnJointMayDecide() {
        Machine forge = read(FORGE.replace("\"slab\": [\"half heat\", 1]", "\"heat\": [\"heat\", 1]"));
        assertFalse(forge.there(forge.part("heat"), Map.of(forge.part("heat"), 0.5)));
        assertTrue(forge.there(forge.part("heat"), Map.of(forge.part("heat"), 1.5)));
    }

    @Test
    void whatCannotBeMeantIsRefused() {
        refused("there is no part grey", "\"white\": [", "\"grey\": [");
        refused("there is no part cold", "[\"heat\", 1, 2]", "[\"cold\", 1, 2]");
        refused("does not move", "[\"heat\", 1, 2]", "[\"dark\", 1, 2]");
        refused("without end", "[\"heat\", 1, 2]", "[\"wheel\", 1, 2]");
        refused("from a value to a higher one", "[\"heat\", 1, 2]", "[\"heat\", 2, 2]");
        refused("from a value to a higher one", "[\"heat\", 1, 2]", "[\"heat\", 2, 1]");
        refused("never", "[\"heat\", 1, 2]", "[\"heat\", 4.5]");
        refused("goes from 0.0 to 4.0", "[\"heat\", 1, 2]", "[\"heat\", -1, 2]");
        refused("goes from 0.0 to 4.0", "[\"heat\", 1, 2]", "[\"heat\", 1, 5]");
        refused("is no number", "[\"heat\", 1, 2]", "[\"heat\", 1e300]");
        refused("a joint, from where", "[\"heat\", 1, 2]", "[\"heat\"]");
        refused("a joint, from where", "[\"heat\", 1, 2]", "[\"heat\", 1, 2, 3]");
    }

    private static void refused(String why, String right, String wrong) {
        String text = FORGE.replace(right, wrong);
        assertFalse(text.equals(FORGE), right);
        String said = assertThrows(JsonParseException.class, () -> read(text), wrong).getMessage();
        assertTrue(said.contains(why), why + " is not in: " + said);
    }

    private static final Moved.World AIR = (person, way) -> way;

    private static final Pose AT = new Pose(new Vector3d(), new Quaterniond()), ON = new Pose(new Vector3d(0.5, 0, 0), new Quaterniond());

    /** What appears pushes nobody: it cannot come while somebody is in its place, also if nothing else moves. */
    @Test
    void whatAppearsWaitsForWhoIsThere() {
        Moving barrel = new Moving(List.of(new AABB(0, 0, 0, 4, 4, 4)), AT, AT, 0), old = new Moving(barrel.boxes(), AT, AT, 1);
        AABB inside = new AABB(1, 1, 1, 1.6, 2.8, 1.6);
        assertTrue(Moved.comesInto(List.of(barrel), inside));
        assertFalse(Moved.comesInto(List.of(old), inside), "that was there before");
        assertFalse(Moved.comesInto(List.of(barrel), inside.move(-3, 0, 0)));
        assertFalse(Moved.comesInto(List.of(barrel), inside.move(-1.6, 0, 0)), "to touch it is not to be in it");
    }

    /**
     * A player's own game is ahead and shows a part before it hears that the machine waits. Whoever is in a box is not pushed by it. They may go out, but
     * no deeper, and once they are out it is as solid as any; the box beside it always is.
     */
    @Test
    void whoIsInABoxMayOnlyGoOut() {
        List<Turned> boxes = solid(List.of(new Moving(List.of(new AABB(3, 0, -1, 6, 3, 1), new AABB(6, 0, -1, 7, 3, 1)), AT, AT)));
        AABB middle = new AABB(4.2, 0, -0.3, 4.8, 1.8, 0.3), edge = new AABB(2.42, 0, -0.3, 3.02, 1.8, 0.3);
        assertEquals(Vec3.ZERO, Moved.walk(AIR, boxes, middle, Vec3.ZERO), "nobody is thrown out");
        assertEquals(1.5, Moved.walk(AIR, boxes, middle, new Vec3(0, 0, 1.5)).z, 1e-9, "they walk out to the side");
        assertEquals(0, Moved.walk(AIR, boxes, edge, new Vec3(0.5, 0, 0)).x, 1e-6, "from the edge nobody walks through it");
        Vec3 along = Moved.walk(AIR, boxes, edge, new Vec3(0.3, 0, 0.3));
        assertTrue(Math.abs(along.x) < 0.02 && along.z > 0.29, "but along it: " + along);
        assertEquals(-0.5, Moved.walk(AIR, boxes, edge, new Vec3(-0.5, 0, 0)).x, 1e-9);
        AABB out = middle.move(0, 0, 1.5);
        assertTrue(Moved.walk(AIR, boxes, out, new Vec3(0, 0, -1.5)).z > -0.25, "once out it is solid again");
    }

    /** By chance, against a plain look at the end of each step: nobody comes deeper into any box than they were, and nobody goes further than they want and are pushed. */
    @Test
    void nobodyWalksDeeperIntoAnything() {
        Random chance = new Random(11);
        for (int round = 0; round < 4000; round++) {
            List<AABB> all = new ArrayList<>();
            for (int k = 1 + chance.nextInt(3); k > 0; k--) {
                double x = chance.nextDouble() * 4 - 2, z = chance.nextDouble() * 4 - 2;
                all.add(new AABB(x, 0, z, x + 0.5 + 2 * chance.nextDouble(), 3, z + 0.5 + 2 * chance.nextDouble()));
            }
            List<Turned> boxes = solid(List.of(new Moving(all, AT, AT)));
            AABB person = new AABB(-0.3, 0, -0.3, 0.3, 1.8, 0.3);
            for (int step = 0; step < 12; step++) {
                Vec3 way = new Vec3(chance.nextDouble() * 0.6 - 0.3, 0, chance.nextDouble() * 0.6 - 0.3), went = Moved.walk(AIR, boxes, person, way);
                AABB then = person.move(went);
                for (Turned box : boxes) {
                    double was = Moved.deep(List.of(box), person), is = Moved.deep(List.of(box), then);
                    assertTrue(is <= Math.max(was, Moved.PLAY) + 1e-3, "round " + round + ": from " + was + " deep to " + is);
                }
                assertTrue(went.length() <= 1.5 * way.length() + 0.05, "round " + round + ": wants " + way + " and goes " + went);
                person = then;
            }
        }
    }

    private static List<Turned> solid(List<Moving> parts) {
        return parts.stream().flatMap(part -> part.to().of(part.boxes()).stream()).toList();
    }

    /** One platform goes and another comes in its place while the ship flies on: whoever stands there flies along. */
    @Test
    void aRiderKeepsTheShipWhenPlatformsChange() {
        AABB rider = new AABB(4.2, 3, -0.3, 4.8, 4.8, 0.3);
        Moving gun = new Moving(List.of(new AABB(3, 0, -1, 6, 3, 1)), AT, ON, 0);
        assertFalse(Moved.comesInto(List.of(gun), rider));
        Vec3 moved = Moved.carry(AIR, Moved.around(List.of(gun), rider), rider);
        assertEquals(0, moved.distanceTo(new Vec3(0.5, 0, 0)), 1e-9);
    }

    /** The file has more digits than a joint's limit. */
    @Test
    void decimalLimitsAreMetExactly() {
        for (String end : List.of("1.3", "0.1", "1000.1", "2.7", "33.3")) {
            Machine of = Machine.read("m", JsonParser.parseString("""
                {"foot": [0, 0, 0], "parts": [{"name": "base", "parent": null, "mesh": "box", "hinge": [0, 0, 0]},
                  {"name": "heat", "parent": "base", "mesh": "box", "hinge": [0, 0, 0], "axis": [0, 1, 0], "slide": [-%1$s, %1$s]},
                  {"name": "low", "parent": "base", "mesh": "box", "hinge": [0, 0, 0]}, {"name": "gun", "parent": "base", "mesh": "box", "hinge": [0, 0, 0]}],
                 "shown": {"low": ["heat", -%1$s, %1$s], "gun": ["heat", %1$s]}}""".formatted(end)).getAsJsonObject());
            double most = Double.parseDouble(end);
            for (double value : new double[] {most, (float) most, Math.nextDown((float) most), most + 1e-9, most - 1e-9, 5000}) {
                assertTrue(of.there(3, Map.of(1, value)) && !of.there(2, Map.of(1, value)), end + " at " + value);
            }
            for (double value : new double[] {-most, (float) -most, 0, most * 0.999}) {
                assertTrue(!of.there(3, Map.of(1, value)) && of.there(2, Map.of(1, value)), end + " at " + value);
            }
        }
    }
}
