package dev.projectneutron.neutron.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.projectneutron.neutron.client.ShieldDomes.Placed;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.List;

/** A plainer picture of a shield, worked out by the processor: for shader packs and cards that cannot use our own shaders. */
final class ShieldByHand {
    private static final int ROUND = 32;
    private static final int ALONG = 16;

    private ShieldByHand() {}

    /** @param share of its light */
    static void draw(VertexConsumer out, Matrix4f pose, Placed shield, float share, float now) {
        ShieldLook look = shield.look();
        float whole = look.broken(shield.style(), now) < 0.0f ? 1.0f : 1.0f - look.broken(shield.style(), now);
        float light = share * look.light(now) * look.woken(shield.style(), now) * whole * (0.5f + 0.5f * look.strength());
        float hitLight = share * whole;
        Matrix4f toCamera = shield.toCamera(pose);
        Vec3 half = shield.body().half();
        Vec3[] hits = new Vec3[ShieldLook.HITS]; // those that still show
        for (int hit = 0; hit < hits.length; hit++) {
            hits[hit] = look.age(hit, now) < 1.0f ? shield.hit(hit) : null;
        }
        for (int i = 0; i < ALONG; i++) {
            for (int k = 0; k < ROUND; k++) {
                for (int corner = 0; corner < 4; corner++) {
                    double tilt = Math.PI * (i + corner / 2) / ALONG;
                    double turn = 2.0 * Math.PI * (k + (corner == 1 || corner == 2 ? 1 : 0)) / ROUND;
                    Vec3 on = new Vec3(Math.sin(tilt) * Math.sin(turn), Math.cos(tilt), Math.sin(tilt) * Math.cos(turn));
                    Vec3 place = on.multiply(half);
                    Vec3 outward = on.multiply(1.0 / half.x, 1.0 / half.y, 1.0 / half.z).normalize();
                    double slant = Math.abs(outward.dot(place.subtract(shield.eye()).normalize()));
                    double dense = light * (shield.style().rest() + shield.style().rim() * hill(slant / 0.30));
                    for (int hit = 0; hit < hits.length; hit++) {
                        if (hits[hit] == null) {
                            continue;
                        }
                        float age = look.age(hit, now);
                        double away = place.distanceTo(hits[hit]) / shield.body().reach();
                        dense += hitLight * (1.0 - age) * 0.5 * hill((away - 0.05 - 0.30 * age) / 0.07);
                    }
                    put(out, toCamera, place, shield.style().colour(), dense * 0.5); // both sides are seen
                }
            }
        }
    }

    /** As the shader draws them: a line at the edge that melts inwards, and a rune in the middle of one that is hit. */
    static void sheets(List<SheetLight.Seen> sheets, Matrix4f pose) {
        if (sheets.isEmpty()) {
            return;
        }
        MultiBufferSource.BufferSource buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        VertexConsumer out = buffers.getBuffer(ShieldDomes.byHandType());
        for (SheetLight.Seen seen : sheets) {
            double rune = seen.rune();
            // Those beyond the ship show their backs and stand back.
            boolean back = seen.away().dot(seen.out()) > 0.0;
            double shown = seen.light() * (back ? 0.17 + 0.83 * seen.lit() : 1.0);
            double inside = shown * (0.07 + 0.25 * seen.lit());
            double[][][] at = {seen.sheet().corners(0.0), seen.sheet().corners(1.6 * seen.fine()), seen.sheet().corners(7.0 * seen.fine())};
            double[] dense = {shown * (0.36 + 0.5 * seen.lit() + 0.2 * seen.near()), shown * (0.18 + 0.3 * seen.lit()), inside};
            int count = at[0].length;
            for (int ring = 0; ring < 2; ring++) {
                for (int i = 0; i < count; i++) {
                    int next = (i + 1) % count;
                    corner(out, pose, seen, at[ring][i], dense[ring]);
                    corner(out, pose, seen, at[ring][next], dense[ring]);
                    corner(out, pose, seen, at[ring + 1][next], dense[ring + 1]);
                    corner(out, pose, seen, at[ring + 1][i], dense[ring + 1]);
                }
            }
            for (int i = 1; i < count - 1; i += 2) { // four corners at a time, the last one twice if there are only three left
                for (int k : new int[] {0, i, i + 1, Math.min(i + 2, count - 1)}) {
                    corner(out, pose, seen, at[2][k], inside);
                }
            }
            double cell = 2.1 * rune;
            for (int row = 0; seen.lit() > 0.0f && row < SheetLight.RUNE.length; row++) {
                for (int i = 0; i < 9; i++) {
                    if ((SheetLight.RUNE[row] >> i & 1) == 1) {
                        double x = (i - 4.5) * cell;
                        double y = (4.5 - row) * cell;
                        box(out, pose, seen, x, y, x + cell, y + cell, seen.style().pale(), shown * 0.86 * seen.lit());
                    }
                }
            }
        }
        buffers.endBatch(ShieldDomes.byHandType());
    }

    private static void corner(VertexConsumer out, Matrix4f pose, SheetLight.Seen seen, double[] at, double dense) {
        put(out, pose, seen.place(at[0], at[1]), seen.style().colour(), dense);
    }

    private static void box(VertexConsumer out, Matrix4f pose, SheetLight.Seen seen, double x0, double y0, double x1, double y1, float[] colour, double dense) {
        put(out, pose, seen.place(x0, y0), colour, dense);
        put(out, pose, seen.place(x1, y0), colour, dense);
        put(out, pose, seen.place(x1, y1), colour, dense);
        put(out, pose, seen.place(x0, y1), colour, dense);
    }

    private static double hill(double x) {
        return Math.exp(-x * x);
    }

    private static void put(VertexConsumer out, Matrix4f toCamera, Vec3 place, float[] colour, double dense) {
        out.addVertex(toCamera, (float) place.x, (float) place.y, (float) place.z).setColor(colour[0], colour[1], colour[2], (float) Math.clamp(dense, 0.0, 1.0));
    }
}
