package dev.projectneutron.neutron.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.projectneutron.neutron.client.ShieldDomes.Placed;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.List;

/** A plainer picture of a shield, worked out by the processor: for shader packs and cards that cannot use our own shaders.
 * On a fae shield this net is the look itself (D-105), so do not make it finer: a hit is told only to the corners of 32 by 16 fields over the whole oval (10 to 37 blocks wide on a great ship),
 * is never smaller than {@link #BLOSSOM}, flows on with 60 to 81 blocks a second and shines at most three quarters strong; between the corners it melts into a haze. {@code shield.vsh} lights the same net.
 */
final class ShieldByHand {
    static final int ROUND = 32;
    static final int ALONG = 16;
    /** So large a blossom begins, as a part of the shield: a hit in the middle between four places lights at least one of them, also where its petals reach less far. */
    static final double BLOSSOM = 0.22;

    private ShieldByHand() {}

    /** @param share of its light */
    static void draw(VertexConsumer out, Matrix4f pose, Placed shield, float share, float now) {
        ShieldLook look = shield.look();
        float whole = look.broken(shield.style(), now) < 0.0f ? 1.0f : 1.0f - look.broken(shield.style(), now);
        float light = share * look.light(now) * look.woken(shield.style(), now) * whole * (0.5f + 0.5f * look.strength());
        float hitLight = share * whole;
        float firstLight = look.stands() ? hitLight : share; // the blow that broke it runs on when it is gone
        Matrix4f toCamera = shield.toCamera(pose);
        Vec3 half = shield.body().half();
        Vec3[] hits = new Vec3[ShieldLook.HITS]; // those that still show
        for (int hit = 0; hit < hits.length; hit++) {
            hits[hit] = look.told(hit, now) < 0.0f ? null : shield.hit(hit);
        }
        float petals = -shield.style().front();
        double glows = hitLight * look.glows(now);
        for (int i = 0; i < ALONG; i++) {
            for (int k = 0; k < ROUND; k++) {
                for (int corner = 0; corner < 4; corner++) {
                    Vec3 on = on(i, k, corner);
                    Vec3 place = on.multiply(half);
                    Vec3 outward = on.multiply(1.0 / half.x, 1.0 / half.y, 1.0 / half.z).normalize();
                    double slant = Math.abs(outward.dot(place.subtract(shield.eye()).normalize()));
                    double dense = light * (shield.style().rest() + shield.style().rim() * ShieldWave.hill(slant / 0.30)) + glows;
                    for (int hit = 0; hit < hits.length; hit++) {
                        if (hits[hit] != null) { // wider than on the graphics card, as there are fewer places here
                            double away = place.distanceTo(hits[hit]);
                            dense += (hit == 0 ? firstLight : hitLight) * (petals > 0.0f ? look.blossom(hit, away / ShieldWave.petal(half, hits[hit], place, petals, look.heavy(hit)), BLOSSOM * shield.body().reach(), now) + look.runsOn(hit, away, 0.07 * shield.body().reach(), now)
                                : look.light(hit, away, 0.07 * shield.body().reach(), now));
                        }
                    }
                    put(out, toCamera, place, shield.style().colour(), dense * 0.5); // both sides are seen
                }
            }
        }
    }

    /** One of the four corners of a field, on a ball of 1. */
    static Vec3 on(int along, int round, int corner) {
        double tilt = Math.PI * (along + corner / 2) / ALONG;
        double turn = 2.0 * Math.PI * (round + (corner == 1 || corner == 2 ? 1 : 0)) / ROUND;
        return new Vec3(Math.sin(tilt) * Math.sin(turn), Math.cos(tilt), Math.sin(tilt) * Math.cos(turn));
    }

    /** As the shader draws them: a line at the edge that melts inwards, and a rune in the middle of one that is hit. */
    static void sheets(VertexConsumer out, List<SheetLight.Seen> sheets, Matrix4f pose) {
        for (SheetLight.Seen seen : sheets) {
            double rune = seen.rune();
            // Those beyond the ship show their backs and stand back.
            boolean back = seen.away().dot(seen.out()) > 0.0;
            double shown = seen.light() * (back ? 0.17 + 0.83 * seen.lit() : 1.0);
            double inside = shown * (0.047 + 0.27 * seen.lit());
            double[][][] at = {seen.sheet().corners(0.0), seen.sheet().corners(1.6 * seen.fine()), seen.sheet().corners(7.0 * seen.fine())};
            double[] dense = {shown * (0.36 + 0.5 * seen.lit() + 0.2 * seen.near()), shown * (0.14 + 0.34 * seen.lit()), inside};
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

    private static void put(VertexConsumer out, Matrix4f toCamera, Vec3 place, float[] colour, double dense) {
        out.addVertex(toCamera, (float) place.x, (float) place.y, (float) place.z).setColor(colour[0], colour[1], colour[2], (float) Math.clamp(dense, 0.0, 1.0));
    }
}
