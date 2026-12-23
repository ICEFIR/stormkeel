package dev.projectneutron.neutron.client.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParseException;
import dev.projectneutron.neutron.module.Machine;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class MachineFacesTest {
    private static String text(String name) throws IOException {
        try (var in = MachineFacesTest.class.getResourceAsStream("/machine/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static MachineFaces engine() throws IOException {
        return MachineFaces.read("engine", text("engine.json"), text("engine.obj"), text("engine.mtl"));
    }

    private static double area(MachineFaces faces, String part) {
        double sum = 0;
        for (MachineFaces.Face f : faces.of(faces.machine().part(part))) {
            Vector3f[] c = new Vector3f[4];
            for (int i = 0; i < 4; i++) {
                c[i] = new Vector3f(f.at()[3 * i], f.at()[3 * i + 1], f.at()[3 * i + 2]);
            }
            sum += new Vector3f(c[2]).sub(c[0]).cross(new Vector3f(c[3]).sub(c[1])).dot(f.normal()) / 2;
        }
        return sum;
    }

    /** Twice each pair of sides of the boxes in `machine_fixture.py`; a face turned inside out would count as less. */
    @Test
    void everyPartHasItsWholeSkinLookingOutward() throws IOException {
        MachineFaces faces = engine();
        assertEquals(2 * (6 * 6 + 6 + 6), area(faces, "wheel"), 1e-2);
        assertEquals(6 * 4, area(faces, "head"), 1e-2);
        assertEquals(2 * 0.16 + 4 * 0.4 * 9, area(faces, "rod"), 1e-2);
    }

    @Test
    void lampsShineAndGlassIsClear() throws IOException {
        MachineFaces faces = engine();
        assertTrue(faces.of(faces.machine().part("needle")).stream().allMatch(f -> f.light() == 15 && !f.clear()));
        assertTrue(faces.of(faces.machine().part("tap")).stream().allMatch(MachineFaces.Face::clear));
        assertTrue(faces.of(0).stream().noneMatch(f -> f.clear() || f.light() > 0));
    }

    /** Turned in any way, all faces of a side are equally bright, so one number is enough for them. */
    @Test
    void theSidesOfAPartAreAllItsSolidFacesByTheWayTheyLook() throws IOException {
        MachineFaces faces = engine();
        for (Machine.Part part : faces.machine().parts()) {
            MachineFaces.Shape shape = faces.shape(faces.machine().part(part.name()));
            assertEquals(shape.solid().size(), shape.sides().stream().mapToInt(side -> side.faces().size()).sum());
            for (MachineFaces.Side side : shape.sides()) {
                assertTrue(side.faces().stream().allMatch(f -> f.normal().distance(side.normal()) < 0.03f && f.light() == side.light()));
            }
        }
        assertEquals(6, faces.shape(faces.machine().part("wheel")).sides().size());
    }

    @Test
    void nothingEverLeavesTheBoxThatIsLookedFor() throws IOException {
        assertTrue(engine().reach() >= 9 + 1);
        assertTrue(engine().reach() < 30);
    }

    @Test
    void aMissingMeshIsNamed() throws IOException {
        String json = text("engine.json").replace("\"mesh\": \"rod\"", "\"mesh\": \"stick\""), obj = text("engine.obj"), mtl = text("engine.mtl");
        assertTrue(assertThrows(JsonParseException.class, () -> MachineFaces.read("engine", json, obj, mtl)).getMessage().contains("no mesh stick for rod"));
        assertThrows(JsonParseException.class, () -> MachineFaces.read("engine", text("engine.json"), obj.replace("f 1/", "f 99999/"), mtl));
    }
}
