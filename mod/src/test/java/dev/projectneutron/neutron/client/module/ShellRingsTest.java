package dev.projectneutron.neutron.client.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.client.module.MachineFaces.Face;
import java.util.List;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class ShellRingsTest {
    /** The game draws only the front of a face, so each must look the way it says; and none may lie inside the shell. */
    @Test
    void theyLookOutwardsAndLieAroundTheShell() {
        List<Face> rings = MachineRenderer.rings(2.5, 1);
        assertEquals(2 * 4 * 3, rings.size());
        for (Face f : rings) {
            Vector3f[] at = new Vector3f[4];
            for (int i = 0; i < 4; i++) {
                at[i] = new Vector3f(f.at()[3 * i], f.at()[3 * i + 1], f.at()[3 * i + 2]);
                assertTrue(Math.hypot(at[i].x, at[i].y) >= 1 && Math.abs(at[i].z) < 2.5, "it lies around the shell: " + at[i]);
            }
            Vector3f middle = new Vector3f(at[0]).add(at[1]).add(at[2]).add(at[3]).div(4);
            assertTrue(Math.max(Math.abs(middle.x), Math.abs(middle.y)) >= 1, "it is not hidden in the corners of a square shell: " + middle);
            Vector3f looks = new Vector3f(at[1]).sub(at[0]).cross(new Vector3f(at[2]).sub(at[1])).normalize();
            assertTrue(looks.dot(f.normal()) > 0.999, "it looks " + looks + " and says " + f.normal());
        }
    }
}
