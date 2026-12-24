package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.projectneutron.neutron.module.Moved.Moving;
import dev.projectneutron.neutron.module.Moved.Pose;
import java.util.List;
import java.util.Map;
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
     * A player's own game is ahead and shows the part before it hears that the machine waits. Until then it is not there for whoever is in it, however they
     * move; for everybody else it is as solid as any, and also for them once they are out.
     */
    @Test
    void whoIsInWhatHasJustComeIsNotPushedByIt() {
        AABB inside = new AABB(4.2, 0, -0.3, 4.8, 1.8, 0.3);
        List<AABB> raw = List.of(new AABB(3, 0, -1, 6, 3, 1));
        for (int age = 0; age < Moving.NEW; age++) {
            List<Moving> parts = List.of(new Moving(raw, AT, AT, age));
            Vec3 step = new Vec3(0.01, 0, 0);
            assertEquals(step, Moved.walk(AIR, solid(Moved.around(parts, inside)), inside, step), "tick " + age);
            assertEquals(1, Moved.around(parts, inside.move(0, 0, 3)).size());
        }
        assertEquals(1, Moved.around(List.of(new Moving(raw, AT, AT, Moving.NEW)), inside).size(), "in the long run nobody stays in it");
        assertEquals(1, Moved.around(List.of(new Moving(raw, AT, AT)), inside).size());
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
