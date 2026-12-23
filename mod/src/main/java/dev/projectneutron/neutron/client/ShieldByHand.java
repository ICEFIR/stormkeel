package dev.projectneutron.neutron.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.projectneutron.neutron.client.ShieldDomes.Placed;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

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

    private static double hill(double x) {
        return Math.exp(-x * x);
    }

    private static void put(VertexConsumer out, Matrix4f toCamera, Vec3 place, float[] colour, double dense) {
        out.addVertex(toCamera, (float) place.x, (float) place.y, (float) place.z).setColor(colour[0], colour[1], colour[2], (float) Math.clamp(dense, 0.0, 1.0));
    }
}
