package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.net.NeutronShieldsPayload.Hit;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Push;
import dev.projectneutron.neutron.sim.ShieldSheets;
import dev.projectneutron.neutron.sim.ShieldSheets.Sheet;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;

/** What each sheet of light of one shield is doing: it is pushed aside to catch a shot, glides back, and glows from a hit. */
final class SheetLook {
    /** As in Rust ({@code shield_sheets.rs}): so far a sheet is pushed in a tick, and so far it goes back at most. */
    private static final float FAST = 1.0f;
    private static final float SOFT = 0.25f;
    private static final float TICKS = 20.0f;
    /** A hit pushes it in by so many blocks for a moment. */
    private static final double GIVES_WAY = 3.5;
    /** The sheets round the one that was hit glow a little up to so many widths away, of the wider of both. */
    private static final double NEAR = 1.5;

    private final Vec2[] now = new Vec2[ShieldSheets.COUNT];
    private final Vec2[] goal = new Vec2[ShieldSheets.COUNT];
    private final float[] hitAt = new float[ShieldSheets.COUNT];
    private float seenAt;

    SheetLook(float now) {
        Arrays.fill(this.now, Vec2.ZERO);
        Arrays.fill(goal, Vec2.ZERO);
        Arrays.fill(hitAt, Float.NEGATIVE_INFINITY);
        seenAt = now;
    }

    /** All go back to their places at once: the shield has another body. */
    void rest() {
        Arrays.fill(now, Vec2.ZERO);
        Arrays.fill(goal, Vec2.ZERO);
    }

    void push(Push push, float now) {
        if (push.sheet() < ShieldSheets.COUNT) {
            glide(now);
            goal[push.sheet()] = new Vec2(push.right(), push.up());
        }
    }

    void hit(Hit hit, float now) {
        if (hit.sheet() >= 0 && hit.sheet() < ShieldSheets.COUNT) {
            hitAt[hit.sheet()] = now;
        }
    }

    /** Moves all of them to where they are at this time. */
    void glide(float time) {
        float ticks = Math.clamp((time - seenAt) * TICKS, 0.0f, 40.0f);
        seenAt = time;
        for (int i = 0; i < now.length; i++) {
            Vec2 way = goal[i].add(now[i].negated());
            float left = way.length();
            if (left == 0.0f) {
                continue;
            }
            boolean back = goal[i].equals(Vec2.ZERO);
            float step = back ? back(left, ticks) : FAST * ticks;
            now[i] = step >= left ? goal[i] : now[i].add(way.scale(step / left));
        }
    }

    /** In steps of at most a tick, as it grows slower on its way. */
    private static float back(float left, float ticks) {
        float gone = 0.0f;
        for (float rest = ticks; rest > 0.0f && gone < left; rest -= 1.0f) {
            gone += Math.min(1.0f, rest) * Math.min(SOFT, 0.12f * (left - gone) + 0.02f);
        }
        return gone;
    }

    /** How much it glows, from 0 to 1: at once, and slowly out. */
    float lit(int sheet, float time) {
        float age = (time - hitAt[sheet]) / ShieldLook.GLOWS;
        return age < 0.0f || age >= 1.0f ? 0.0f : Math.min(1.0f, 0.35f + 7.0f * age) * (1.0f - (float) Mth.smoothstep(Math.clamp((age - 0.35f) / 0.65f, 0.0f, 1.0f)));
    }

    /** How much it glows from hits of others beside it. */
    float near(ShieldSheets sheets, int sheet, float time) {
        float most = 0.0f;
        Sheet own = sheets.all().get(sheet);
        for (int i = 0; i < sheets.all().size(); i++) {
            float glow = i == sheet ? 0.0f : lit(i, time);
            if (glow > 0.0f) {
                Sheet other = sheets.all().get(i);
                double away = own.middle().distanceTo(other.middle()) / (NEAR * Math.max(own.width(), other.width()));
                most = Math.max(most, glow * (float) Math.max(0.0, 1.0 - away));
            }
        }
        return most;
    }

    /** Where its middle is, from the middle of the shield. */
    Vec3 middle(ShieldSheets sheets, int sheet, float time) {
        Sheet at = sheets.all().get(sheet);
        float age = (time - hitAt[sheet]) / ShieldLook.GLOWS;
        double in = age < 0.0f || age >= 1.0f ? 0.0 : GIVES_WAY * sheets.fineness() * Math.sin(Math.min(1.0, age / 0.5) * Math.PI) * (1.0 - age);
        return at.middle().add(at.right().scale(now[sheet].x)).add(at.up().scale(now[sheet].y)).subtract(at.out().scale(in));
    }
}
