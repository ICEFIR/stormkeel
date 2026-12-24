package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.net.NeutronShieldsPayload.Hit;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Push;
import dev.projectneutron.neutron.sim.SheetWay;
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
    private static final float TICKS = 20.0f;
    /** What is told of a sheet is so many blocks old at most. Up to that it goes on from where it is seen, so that it does not jump. */
    private static final float LATE = 1.5f * SheetWay.FAST;
    /** Seconds that a sheet glows as the wave of a heavy hit on another one passes. */
    private static final float PASSES = 0.6f;
    /** A heavy hit pushes it in by so many blocks for a moment. */
    private static final double GIVES_WAY = 4.0;
    /** So many hits are remembered. Each lights its own sheet, and a heavy one those round it as well. */
    private static final int HITS = 4;

    /** Which sheet, where, from the middle of the shield, how heavy, from 0 to 1, and since when. */
    private record Blow(int sheet, Vec3 place, float heavy, float at, boolean broke) {
        /** Seconds that its own sheet glows. */
        float glows() {
            return 0.7f + 0.6f * heavy;
        }

        /** From 0 to 1 while its own sheet glows. */
        float age(float time) {
            return (time - at) / glows();
        }
    }

    private final SheetWay[] ways = new SheetWay[ShieldSheets.COUNT];
    /** The newest first. */
    private final List<Blow> blows = new ArrayList<>();
    private float seenAt;

    SheetLook(float now) {
        rest();
        seenAt = now;
    }

    /** All go back to their places at once: the shield has another body. */
    void rest() {
        Arrays.fill(ways, SheetWay.REST);
    }

    void push(Push push, float now) {
        if (push.sheet() < ShieldSheets.COUNT) {
            glide(now);
            SheetWay told = push.way();
            Vec2 seen = ways[push.sheet()].now();
            ways[push.sheet()] = goesOn(ways[push.sheet()], told) ? new SheetWay(seen, told.goal(), told.hurries()) : told;
        }
    }

    /** Who has just come knows nothing of a sheet that already goes home, and must believe what is told. */
    private static boolean goesOn(SheetWay seen, SheetWay told) {
        return told.now().add(seen.now().negated()).length() <= LATE && !(seen.isAtRest() && told.goal().equals(Vec2.ZERO));
    }

    /** Whether the wave of the blow that broke the shield still runs. */
    boolean stillRuns(float time) {
        return blows.stream().anyMatch(blow -> blow.broke && time - blow.at < ShieldWave.lasts(blow.heavy));
    }

    /** Many small ones never take the place of a heavy one that is still seen. */
    void hit(Hit hit, ShieldSheets sheets, float now) {
        if (blows.size() == HITS) {
            Blow least = Collections.min(blows, Comparator.comparingDouble(blow -> ShieldWave.worth(blow.heavy, now - blow.at, blow.broke)));
            if (ShieldWave.worth(least.heavy, now - least.at, least.broke) > ShieldWave.worth(hit.blow(), 0.0f, hit.broke())) {
                return;
            }
            blows.remove(least);
        }
        blows.addFirst(new Blow(hit.sheet(), hit.place(sheets), hit.blow(), now, hit.broke()));
    }

    /** Moves all of them to where they are at this time. */
    void glide(float time) {
        float ticks = Math.clamp((time - seenAt) * TICKS, 0.0f, 400.0f);
        seenAt = time;
        for (int i = 0; i < ways.length; i++) {
            ways[i] = ways[i].after(ticks);
        }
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

    /** How much it glows from heavy hits of others: when their wave comes to it, less the farther that had to run, and once more with its second front. */
    float near(ShieldSheets sheets, int sheet, float time) {
        float most = 0.0f;
        for (Blow blow : blows) {
            float strong = (float) ShieldWave.smooth(0.3, 0.8, blow.heavy);
            if (blow.sheet != sheet && strong > 0.0f) {
                float away = (float) sheets.all().get(sheet).middle().distanceTo(blow.place);
                float since = time - blow.at - away / ShieldWave.speed(blow.heavy);
                float again = since - ShieldWave.behind(blow.heavy) / ShieldWave.speed(blow.heavy);
                most = Math.max(most, strong * ShieldWave.left(blow.heavy, away) * Math.min(1.0f, 0.8f * glow(since / PASSES) + ShieldWave.second(blow.heavy) * glow(again / PASSES)));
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
        return at.middle().add(at.right().scale(ways[sheet].now().x)).add(at.up().scale(ways[sheet].now().y)).subtract(at.out().scale(in));
    }
}
