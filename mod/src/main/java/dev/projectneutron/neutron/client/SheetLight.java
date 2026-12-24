package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.sim.ShieldSheets.Sheet;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;

import java.nio.FloatBuffer;
import java.util.List;

/** Draws the sheets of light of all dwarven ships of a frame: one draw for all. */
final class SheetLight {
    /** How the first sheets were drawn; larger and smaller ones have it larger and smaller. */
    private static final double WIDE = 44.0;
    private static final double HIGH = 52.0;
    /** Seven places in each row, as in the shader. */
    static final int[] RUNE = {65, 99, 54, 28, 20, 20, 28, 54, 99, 65};

    /**
     * One sheet as the camera sees it.
     *
     * @param away  from the camera to its middle
     * @param lit   how much it glows from a hit of its own, from 0 to 1, and `near` from one beside it
     * @param light how bright it is altogether
     */
    record Seen(Sheet sheet, Vec3 away, Vec3 right, Vec3 up, Vec3 out, ShieldStyle style, float lit, float near, float light) {
        /** How large it is beside the first that was drawn. */
        double scale() {
            return Math.min(sheet.width() / WIDE, sheet.height() / HIGH);
        }

        /** So far from its middle, from the camera. */
        Vec3 place(double along, double high) {
            return away.add(right.scale(along)).add(up.scale(high));
        }
    }

    private final InstancedLight light = new InstancedLight("sheet", corners(), 3, 3, 3, 3, 3, 3, 3, 3);

    /** @param sheets in the order in which they lie over each other; @param day the light of the day, from 0 to 1 */
    void draw(Matrix4f matrix, List<Seen> sheets, float day) {
        light.draw(matrix, day, sheets.size(), data -> sheets.forEach(seen -> tell(data, seen)));
    }

    private static void tell(FloatBuffer data, Seen seen) {
        ShieldLight.put(data, seen.away);
        ShieldLight.put(data, seen.right);
        ShieldLight.put(data, seen.up);
        ShieldLight.put(data, seen.out);
        data.put((float) seen.sheet.width() / 2.0f).put((float) seen.sheet.height() / 2.0f).put((float) seen.scale());
        data.put(seen.style.colour()).put(seen.style.pale());
        data.put(seen.lit).put(seen.near).put(seen.light);
    }

    /**
     * Triangles of a flat block with cut corners, counter-clockwise from outside. Of each corner: to which side it lies, up or down,
     * and 1 on the upper cut of a corner or 2 on the lower, below 0 at the back, and 2 more on the narrow sides.
     */
    private static FloatBuffer corners() {
        float[][] round = {{1, -1, 2}, {1, 1, 2}, {1, 1, 1}, {-1, 1, 1}, {-1, 1, 2}, {-1, -1, 2}, {-1, -1, 1}, {1, -1, 1}};
        FloatBuffer all = BufferUtils.createFloatBuffer(3 * (2 * 18 + 8 * 6));
        for (int i = 1; i < 7; i++) {
            for (int corner : new int[] {0, i, i + 1}) {
                all.put(round[corner]);
            }
            for (int corner : new int[] {0, i + 1, i}) {
                all.put(round[corner][0]).put(round[corner][1]).put(-round[corner][2]);
            }
        }
        for (int i = 0; i < 8; i++) {
            float[] a = round[i];
            float[] b = round[(i + 1) % 8];
            for (float[] at : new float[][] {{a[0], a[1], -a[2] - 2}, {b[0], b[1], -b[2] - 2}, {b[0], b[1], b[2] + 2}, {a[0], a[1], -a[2] - 2}, {b[0], b[1], b[2] + 2}, {a[0], a[1], a[2] + 2}}) {
                all.put(at);
            }
        }
        return all;
    }
}
