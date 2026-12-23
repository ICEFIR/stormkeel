package dev.projectneutron.neutron.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.projectneutron.neutron.client.ShieldDomes.Placed;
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
        Matrix4f toCamera = shield.toCamera(pose);
        if (shield.body().isStone()) {
            stone(out, toCamera, shield, light, share * whole, now);
        } else {
            oval(out, toCamera, shield, light, share * whole, now);
        }
    }

    private static void oval(VertexConsumer out, Matrix4f toCamera, Placed shield, float light, float hitLight, float now) {
        Vec3 half = shield.body().half();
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
                    for (int hit = 0; hit < ShieldLook.HITS; hit++) {
                        float age = shield.look().age(hit, now);
                        double away = place.distanceTo(shield.hit(hit)) / shield.body().reach();
                        dense += hitLight * (1.0 - age) * 0.5 * hill((away - 0.05 - 0.30 * age) / 0.07);
                    }
                    put(out, toCamera, place, shield.style().colour(), dense * 0.5); // both sides are seen
                }
            }
        }
    }

    private static void stone(VertexConsumer out, Matrix4f toCamera, Placed shield, float light, float hitLight, float now) {
        ShieldStyle style = shield.style();
        List<List<Vec3>> corners = shield.body().corners();
        List<ShieldSigns.Place> signs = ShieldSigns.places(shield.body(), corners);
        for (int i = 0; i < corners.size(); i++) {
            List<Vec3> face = corners.get(i);
            Vec3 outward = shield.body().faces().get(i).outward();
            double glow = 0.0;
            for (int hit = 0; hit < ShieldLook.HITS && shield.showsSigns(); hit++) {
                float left = 1.0f - shield.look().age(hit, now);
                if (left > 0.0f && (int) shield.hit(hit).x == i) {
                    glow = Math.max(glow, hitLight * left);
                }
            }
            for (int k = 0; k < face.size(); k++) {
                Vec3 a = face.get(k);
                Vec3 b = face.get((k + 1) % face.size());
                Vec3 inwards = outward.cross(b.subtract(a)).normalize();
                if (k > 0 && k + 1 < face.size()) {
                    quad(out, toCamera, style.colour(), light * style.rest() + 0.24 * glow, face.get(0), a, b, b);
                }
                quad(out, toCamera, style.colour(), light * style.rim(), a, b, b.add(inwards), a.add(inwards));
            }
            if (glow > 0.0) {
                ShieldSigns.Place sign = signs.get(i);
                for (float[] s : ShieldSigns.SIGNS[sign.sign()]) {
                    Vec3 a = sign.middle().add(sign.right().scale(s[0] * sign.size())).add(sign.up().scale(s[1] * sign.size()));
                    Vec3 b = sign.middle().add(sign.right().scale(s[2] * sign.size())).add(sign.up().scale(s[3] * sign.size()));
                    Vec3 side = outward.cross(b.subtract(a)).normalize().scale(0.07 * sign.size());
                    quad(out, toCamera, style.pale(), 0.8 * glow, a.add(side), b.add(side), b.subtract(side), a.subtract(side));
                }
            }
        }
    }

    private static double hill(double x) {
        return Math.exp(-x * x);
    }

    private static void quad(VertexConsumer out, Matrix4f toCamera, float[] colour, double dense, Vec3... corners) {
        for (Vec3 corner : corners) {
            put(out, toCamera, corner, colour, dense);
        }
    }

    private static void put(VertexConsumer out, Matrix4f toCamera, Vec3 place, float[] colour, double dense) {
        out.addVertex(toCamera, (float) place.x, (float) place.y, (float) place.z).setColor(colour[0], colour[1], colour[2], (float) Math.clamp(dense, 0.0, 1.0));
    }
}
