package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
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

    /** What appears pushes nobody: it cannot come while somebody is in its place, also if nothing else moves. */
    @Test
    void whatAppearsWaitsForWhoIsThere() {
        Pose at = new Pose(new Vector3d(), new Quaterniond());
        Moving barrel = Moving.appears(List.of(new AABB(0, 0, 0, 4, 4, 4)), at);
        AABB inside = new AABB(1, 1, 1, 1.6, 2.8, 1.6), beside = inside.move(-3, 0, 0), against = inside.move(-1.6, 0, 0);
        assertNull(Moved.carry(AIR, List.of(barrel), inside));
        assertEquals(Vec3.ZERO, Moved.carry(AIR, List.of(barrel), beside));
        assertEquals(Vec3.ZERO, Moved.carry(AIR, List.of(barrel), against), "to touch it is not to be in it");
        Moving floor = new Moving(List.of(new AABB(-9, -1, -9, 9, 0, 9)), at, new Pose(new Vector3d(0, 1, 0), new Quaterniond()));
        assertNull(Moved.carry(AIR, List.of(floor, barrel), inside), "also while something else moves");
        assertNotNull(Moved.carry(AIR, List.of(floor, barrel), beside));
    }
}
