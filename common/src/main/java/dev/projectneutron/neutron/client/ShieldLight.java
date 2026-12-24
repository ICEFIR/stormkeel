package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.client.ShieldDomes.Placed;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;

import java.nio.FloatBuffer;
import java.util.List;

/** Draws all ovals of a frame on the graphics card: one draw for all. */
final class ShieldLight {
    private static final int ROUND = 64;
    private static final int ALONG = 32;

    private final InstancedLight light = new InstancedLight("shield", oval(), 3, 3, 3, 3, 3, 3, 3, 3, 3, 4, 4, 4, 4, 4, 4);

    /** @param shields in the order in which they lie over each other; @param day the light of the day, from 0 to 1 */
    void draw(Matrix4f matrix, List<Placed> shields, float day, float now) {
        light.draw(matrix, day, shields.size(), data -> shields.forEach(shield -> tell(data, shield, now)));
    }

    private static void tell(FloatBuffer data, Placed shield, float now) {
        ShieldLook look = shield.look();
        ShieldStyle style = shield.style();
        put(data, shield.away());
        put(data, shield.x());
        put(data, shield.y());
        put(data, shield.z());
        put(data, shield.body().half());
        put(data, shield.eye());
        data.put(style.colour()).put(style.pale()).put(style.cold());
        data.put(style.rest()).put(style.rim()).put(style.rimAtNight()).put(style.trail());
        data.put(look.woken(style, now)).put(look.strength()).put(look.light(now)).put(look.broken(style, now));
        for (int i = 0; i < ShieldLook.HITS; i++) {
            put(data, shield.hit(i));
            data.put(look.told(i, now));
        }
    }

    static void put(FloatBuffer data, Vec3 v) {
        data.put((float) v.x).put((float) v.y).put((float) v.z);
    }

    /** Triangles of a ball of size 1, counter-clockwise from outside. */
    private static FloatBuffer oval() {
        FloatBuffer corners = BufferUtils.createFloatBuffer(18 * ROUND * ALONG);
        for (int i = 0; i < ALONG; i++) {
            for (int k = 0; k < ROUND; k++) {
                for (int[] at : new int[][] {{i, k}, {i + 1, k + 1}, {i, k + 1}, {i, k}, {i + 1, k}, {i + 1, k + 1}}) {
                    double tilt = Math.PI * at[0] / ALONG;
                    double turn = 2.0 * Math.PI * at[1] / ROUND;
                    corners.put((float) (Math.sin(tilt) * Math.sin(turn))).put((float) Math.cos(tilt)).put((float) (Math.sin(tilt) * Math.cos(turn)));
                }
            }
        }
        return corners;
    }
}
