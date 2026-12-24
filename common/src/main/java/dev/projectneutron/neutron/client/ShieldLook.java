package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.net.NeutronShieldsPayload;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** What one shield is doing: it wakes, stands, was hit, grows weak, fades or breaks. The wave of the blow that broke it runs on after it is gone. How that looks is up to {@link ShieldLight}. */
final class ShieldLook {
    /** Seconds that fading takes. How long it wakes and breaks is in its {@link ShieldStyle}, and a hit in {@link ShieldWave}. */
    static final float FADES = 1.5f;
    /** So many hits are seen at once. */
    static final int HITS = 4;

    private static final Vector3f UP = new Vector3f(0, 1, 0);

    private enum Phase { UP, WAKING, FADING, BREAKING, DOWN }

    /** Which way from the middle, how heavy, from 0 to 1, and since when. */
    private record Blow(Vector3f towards, float heavy, float at, boolean broke) {
        float worth(float now) {
            return ShieldWave.worth(heavy, now - at, broke);
        }
    }

    /** The newest first. */
    private final List<Blow> blows = new ArrayList<>();
    /** The one that broke it. While it breaks this is the first of them. */
    private @Nullable Blow last;
    /** What its sheets of light do, if it has any. */
    final SheetLook sheets;
    private Phase phase;
    private float since;
    private float strength;

    ShieldLook(int step, boolean wakes, float now) {
        sheets = new SheetLook(now);
        phase = step == 0 || step == NeutronShieldsPayload.STEP_BROKEN ? Phase.DOWN : wakes ? Phase.WAKING : Phase.UP;
        since = now;
        strength = phase == Phase.DOWN ? 0.0f : share(step);
    }

    private static float share(int step) {
        return Math.min(1.0f, (float) step / NeutronShieldsPayload.STRENGTH_STEPS);
    }

    void strength(int step, float now) {
        boolean stood = stands();
        if (step == 0 || step == NeutronShieldsPayload.STEP_BROKEN) {
            if (stood) {
                phase = step == 0 ? Phase.FADING : Phase.BREAKING;
                since = now;
                if (phase == Phase.BREAKING && last != null && blows.remove(last)) {
                    blows.addFirst(last);
                }
            }
            return; // it goes with the look it had
        }
        strength = share(step);
        if (!stood) {
            last = null;
            phase = Phase.WAKING;
            since = now;
        }
    }

    /** Many small ones never take the place of a heavy one that is still seen. */
    void hit(Vector3f fromMiddle, float heavy, boolean broke, float now) {
        if (fromMiddle.lengthSquared() > 1.0e-6f) {
            Blow blow = new Blow(fromMiddle.normalize(new Vector3f()), heavy, now, broke);
            if (blows.size() == HITS) {
                Blow least = Collections.min(blows, Comparator.comparingDouble(other -> other.worth(now)));
                if (least.worth(now) > blow.worth(now)) {
                    return;
                }
                blows.remove(least);
            }
            blows.addFirst(blow);
            last = broke ? blow : last;
        }
    }

    boolean stands() {
        return phase == Phase.UP || phase == Phase.WAKING;
    }

    /** Whether there is anything to draw. */
    boolean isSeen(ShieldStyle style, float now) {
        float age = now - since;
        if (phase == Phase.WAKING && age >= style.wakes()) {
            phase = Phase.UP;
        } else if (phase == Phase.FADING && age >= FADES || phase == Phase.BREAKING && age >= style.breaks() && !stillRuns(now)) {
            phase = Phase.DOWN;
        }
        return phase != Phase.DOWN;
    }

    /** Whether the wave of the blow that broke it is still to be seen, on its sheets as well. */
    private boolean stillRuns(float now) {
        return last != null && now - last.at < ShieldWave.lasts(last.heavy) || sheets.stillRuns(now);
    }

    /** How bright a sheet is that glows so much. A broken one is there only as long as the wave passes it. */
    float whole(ShieldStyle style, float glows, float now) {
        return phase == Phase.BREAKING ? Math.max(whole(style, now), glows) : whole(style, now);
    }

    /** From 0 to 1. */
    float woken(ShieldStyle style, float now) {
        return phase == Phase.WAKING ? Math.min(1.0f, (now - since) / style.wakes()) : 1.0f;
    }

    /** From 0 to 1, or -1 if it is whole. */
    float broken(ShieldStyle style, float now) {
        return phase == Phase.BREAKING ? Math.min(1.0f, (now - since) / style.breaks()) : -1.0f;
    }

    float strength() {
        return strength;
    }

    /** How bright it is altogether: a weak one flickers slowly, and one without power goes out. */
    float light(float now) {
        float slow = 0.5f + 0.5f * (float) (Math.sin(5.1 * now) * Math.sin(2.3 * now + 1.0));
        float left = phase == Phase.FADING ? Math.max(0.0f, 1.0f - (now - since) / FADES) : 1.0f;
        return left * (1.0f - 0.45f * (1.0f - strength) * slow);
    }

    /** How much of it there is, from 0 to 1, while it wakes, stands, fades or breaks. */
    float whole(ShieldStyle style, float now) {
        return light(now) * woken(style, now) * (phase == Phase.BREAKING ? 1.0f - broken(style, now) : 1.0f);
    }

    Vector3f towards(int hit) {
        return hit < blows.size() ? blows.get(hit).towards : UP;
    }

    /** How heavy a hit is and how old, in one number for the shader, see {@link ShieldWave#told}. */
    float told(int hit, float now) {
        return hit < blows.size() ? ShieldWave.told(blows.get(hit).heavy, now - blows.get(hit).at) : -1.0f;
    }

    /** How dense its light is so far from the hit, for what the processor draws. */
    double light(int hit, double away, double least, float now) {
        return ShieldWave.at(blows.get(hit).heavy, now - blows.get(hit).at, away, least);
    }
}
