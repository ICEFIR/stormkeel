package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.sim.ShieldSheets;
import dev.projectneutron.neutron.sim.ShieldSheets.Sheet;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;

import java.nio.FloatBuffer;
import java.util.List;

/** Draws the sheets of light of all dwarven ships of a frame: one draw for all. */
final class SheetLight {
    /** No sheet has more corners. */
    private static final int CORNERS = 6;
    /** The rune fills a sheet of this size well. */
    private static final double RUNE_WIDE = 26.0;
    private static final double RUNE_HIGH = 38.0;
    private static final double LARGEST_RUNE = 1.15;
    /** Nine places in each row, as in the shader: a square between two hammer heads. It shows only while a sheet glows from a hit. */
    static final int[] RUNE = {511, 511, 16, 124, 68, 84, 68, 124, 16, 511, 511};

    /**
     * One sheet as the camera sees it.
     *
     * @param fine  how fine its line and thickness are, see {@link ShieldSheets#fineness}
     * @param away  from the camera to its middle
     * @param lit   how much it glows from a hit of its own, from 0 to 1, and `near` from one beside it
     * @param light how bright it is altogether
     */
    record Seen(Sheet sheet, float fine, Vec3 away, Vec3 right, Vec3 up, Vec3 out, ShieldStyle style, float lit, float near, float light) {
        /** How large its rune is. */
        double rune() {
            return Math.min(LARGEST_RUNE, Math.min(sheet.width() / RUNE_WIDE, sheet.height() / RUNE_HIGH));
        }

        /** So far from its middle, from the camera. */
        Vec3 place(double along, double high) {
            return away.add(right.scale(along)).add(up.scale(high));
        }
    }

    private final InstancedLight light = new InstancedLight("sheet", corners(), 3, 3, 3, 3, 3, 3, 3, 3, 4, 4, 4);

    /** @param sheets in the order in which they lie over each other; @param day the light of the day, from 0 to 1 */
    void draw(Matrix4f matrix, List<Seen> sheets, float day) {
        light.draw(matrix, day, sheets.size(), data -> sheets.forEach(seen -> tell(data, seen)));
    }

    private static void tell(FloatBuffer data, Seen seen) {
        ShieldLight.put(data, seen.away);
        ShieldLight.put(data, seen.right);
        ShieldLight.put(data, seen.up);
        ShieldLight.put(data, seen.out);
        data.put(seen.fine).put((float) seen.rune()).put(0.0f);
        data.put(seen.style.colour()).put(seen.style.pale());
        data.put(seen.lit).put(seen.near).put(seen.light);
        double[][] corners = seen.sheet.corners(0.0);
        for (int i = 0; i < CORNERS; i++) {
            double[] corner = corners[Math.min(i, corners.length - 1)];
            data.put((float) corner[0]).put((float) corner[1]);
        }
    }

    /** Triangles of a flat block, counter-clockwise from outside. Of each corner: its number, 1 at the front and -1 at the back, and 1 on the narrow sides. */
    private static FloatBuffer corners() {
        FloatBuffer all = BufferUtils.createFloatBuffer(3 * (2 * 3 * (CORNERS - 2) + 6 * CORNERS));
        for (int i = 1; i < CORNERS - 1; i++) {
            all.put(0).put(1).put(0).put(i).put(1).put(0).put(i + 1).put(1).put(0);
            all.put(0).put(-1).put(0).put(i + 1).put(-1).put(0).put(i).put(-1).put(0);
        }
        for (int i = 0; i < CORNERS; i++) {
            int next = (i + 1) % CORNERS;
            for (int[] at : new int[][] {{i, -1}, {next, -1}, {next, 1}, {i, -1}, {next, 1}, {i, 1}}) {
                all.put(at[0]).put(at[1]).put(1);
            }
        }
        return all;
    }
}
