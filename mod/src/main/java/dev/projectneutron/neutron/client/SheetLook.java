package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.net.NeutronShieldsPayload.Hit;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Push;
import dev.projectneutron.neutron.sim.ShieldSheets;
import dev.projectneutron.neutron.sim.ShieldSheets.Sheet;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** What each sheet of light of one shield is doing: it is pushed aside to catch a shot, glides back, and glows from a hit. */
final class SheetLook {
    /** As in Rust ({@code shield_sheets.rs}): so far a sheet is pushed in a tick, and so far it goes back at most. */
    private static final float FAST = 1.0f;
    private static final float SOFT = 0.25f;
    private static final float TICKS = 20.0f;
    /** A heavy hit pushes it in by so many blocks for a moment. */
    private static final double GIVES_WAY = 4.0;
    /** So many hits are remembered. Each lights its own sheet, and a heavy one those round it as well. */
    private static final int HITS = 4;

    /** Which sheet, where, from the middle of the shield, how heavy, from 0 to 1, and since when. */
    private record Blow(int sheet, Vec3 place, float heavy, float at) {
        /** Seconds that its own sheet glows, and another one that its wave comes to. */
        float glows() {
            return 0.7f + 0.6f * heavy;
        }

        /** From 0 to 1 while its own sheet glows. */
        float age(float time) {
            return (time - at) / glows();
        }
    }

    private final Vec2[] now = new Vec2[ShieldSheets.COUNT];
    private final Vec2[] goal = new Vec2[ShieldSheets.COUNT];
    /** The newest first. */
    private final List<Blow> blows = new ArrayList<>();
    private float seenAt;

    SheetLook(float now) {
        Arrays.fill(this.now, Vec2.ZERO);
        Arrays.fill(goal, Vec2.ZERO);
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

    /** Many small ones never take the place of a heavy one that is still seen. */
    void hit(Hit hit, ShieldSheets sheets, float now) {
        if (hit.sheet() < 0 || hit.sheet() >= ShieldSheets.COUNT) {
            return;
        }
        if (blows.size() == HITS) {
            blows.remove(Collections.min(blows, Comparator.comparingDouble(blow -> (0.3 + blow.heavy) * (1.0 - blow.age(now)))));
        }
        blows.addFirst(new Blow(hit.sheet(), hit.place(sheets), hit.blow(), now));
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

    /** Out at once and slowly down, over an age from 0 to 1. */
    private static float glow(float age) {
        return age < 0.0f || age >= 1.0f ? 0.0f : Math.min(1.0f, 0.35f + 7.0f * age) * (1.0f - (float) ShieldWave.smooth(0.35, 1.0, age));
    }

    /** How much it glows from a hit of its own, from 0 to 1. */
    float lit(int sheet, float time) {
        float most = 0.0f;
        for (Blow blow : blows) {
            if (blow.sheet == sheet) {
                most = Math.max(most, (0.45f + 0.55f * blow.heavy) * glow(blow.age(time)));
            }
        }
        return most;
    }

    /** How much it glows from heavy hits of others: when their wave comes to it, and less the farther it had to run. */
    float near(ShieldSheets sheets, int sheet, float time) {
        float most = 0.0f;
        for (Blow blow : blows) {
            float strong = (float) ShieldWave.smooth(0.3, 0.8, blow.heavy);
            if (blow.sheet != sheet && strong > 0.0f) {
                double away = sheets.all().get(sheet).middle().distanceTo(blow.place);
                double left = 1.0 - away / (0.5 * ShieldWave.reach(blow.heavy));
                if (left > 0.0) {
                    most = Math.max(most, strong * (float) left * glow((time - blow.at - (float) away / ShieldWave.speed(blow.heavy)) / blow.glows()));
                }
            }
        }
        return most;
    }

    /** Where its middle is, from the middle of the shield. */
    Vec3 middle(ShieldSheets sheets, int sheet, float time) {
        Sheet at = sheets.all().get(sheet);
        double in = 0.0;
        for (Blow blow : blows) {
            float age = blow.age(time);
            if (blow.sheet == sheet && age >= 0.0f && age < 1.0f) {
                in = Math.max(in, GIVES_WAY * (0.3 + 0.7 * blow.heavy) * sheets.fineness() * Math.sin(Math.min(1.0, age / 0.5) * Math.PI) * (1.0 - age));
            }
        }
        return at.middle().add(at.right().scale(now[sheet].x)).add(at.up().scale(now[sheet].y)).subtract(at.out().scale(in));
    }
}
