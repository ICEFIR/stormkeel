package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.net.NeutronShieldsPayload;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.nio.FloatBuffer;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * What one shield looks like: calm and hardly there at rest. A hit shows where it struck, with the pattern of its people,
 * and a ripple runs out from there. Below a third of its strength it has cracks round the last hits. It fails from the
 * last hit on, piece by piece, and comes back from the bottom to the top. It is a machine at work and no magic: nothing
 * flies about.
 *
 * Everything is measured from the middle of the shield along the axes of its ship, in radii. Times are in seconds.
 */
final class ShieldLook {
    /** Takes flat pieces of light, the corners in order. Colours and `alpha` go from 0 to 1. */
    interface Canvas {
        void quad(Vector3f a, Vector3f b, Vector3f c, Vector3f d, float red, float green, float blue, float alpha);
    }

    /** Share of its strength below which it shows cracks. */
    static final float WEAK = 1.0f / 3.0f;
    static final int MOST_HITS = 8;
    static final int SORE_PLACES = 4;
    /** Less light than this nobody sees. */
    static final float NOTHING = 0.008f;

    private enum Phase { UP, RISING, FADING, FAILING, DOWN }

    private record Hit(Vector3f towards, float at) {}

    private final Deque<Hit> hits = new ArrayDeque<>();
    /** Where it was hit last, also after the light of the hit is gone: there it cracks. */
    private final Deque<Vector3f> sore = new ArrayDeque<>();
    private final int seed;
    private Phase phase;
    private float since;
    private float strength;
    private Vector3f failsFrom;
    private float rest;
    // Used again and again, as it draws many pieces.
    private ShieldStyle style;
    private final Vector3f middle = new Vector3f();
    private final Vector3f flat = new Vector3f();
    private final Vector3f out = new Vector3f();
    private final Quaternionf turned = new Quaternionf();
    private Vector3f turnedAxis;
    private float turnedAngle;
    private final Vector3f[] corners = {new Vector3f(), new Vector3f(), new Vector3f(), new Vector3f()};

    /** @param rises whether players see it come up, or it was there before they came */
    ShieldLook(int seed, int step, boolean rises, float now) {
        this.seed = seed & 0xFFFFFF; // so many a float can hold, as the card is told it
        this.since = now;
        this.strength = shareOf(step);
        for (int i = 0; i < 2; i++) { // who comes later has not seen the hits
            sore.add(new Vector3f(chance(i, 20) - 0.5f, chance(i, 21) - 0.5f, chance(i, 22) - 0.5f).normalize());
        }
        this.phase = strength <= 0.0f ? Phase.DOWN : rises ? Phase.RISING : Phase.UP;
    }

    private static float shareOf(int step) {
        return step == NeutronShieldsPayload.STEP_BROKEN ? 0.0f : (float) step / NeutronShieldsPayload.STRENGTH_STEPS;
    }

    /** The server told another strength. */
    void strength(int step, float now) {
        float share = shareOf(step);
        boolean stood = phase == Phase.UP || phase == Phase.RISING;
        if (step == NeutronShieldsPayload.STEP_BROKEN) {
            if (stood) {
                failsFrom = sore.getLast();
                enter(Phase.FAILING, now);
            }
        } else if (share <= 0.0f) {
            if (stood) {
                enter(Phase.FADING, now);
            }
        } else if (!stood) {
            enter(Phase.RISING, now);
        }
        if (share > 0.0f) {
            strength = share; // else it fails or fades with the look it had
        }
    }

    private void enter(Phase next, float now) {
        phase = next;
        since = now;
    }

    /** @param fromMiddle where it was hit; it need not lie exactly on the shield */
    void hit(Vector3f fromMiddle, float now) {
        if (!(fromMiddle.lengthSquared() > 1.0e-6f)) {
            return;
        }
        if (hits.size() >= MOST_HITS) {
            hits.removeFirst();
        }
        Vector3f towards = new Vector3f(fromMiddle).normalize();
        hits.addLast(new Hit(towards, now));
        if (sore.size() >= SORE_PLACES) {
            sore.removeFirst();
        }
        sore.addLast(towards);
    }

    /** Moves on to the next phase and forgets old hits. False: there is nothing to draw. */
    boolean isSeen(ShieldStyle style, float now) {
        float age = now - since;
        if (phase == Phase.RISING && age >= style.rises()) {
            enter(Phase.UP, now);
        } else if (phase == Phase.FADING && age >= style.fades() || phase == Phase.FAILING && age >= style.fails()) {
            enter(Phase.DOWN, now);
        }
        hits.removeIf(hit -> now - hit.at >= style.glow());
        return phase != Phase.DOWN;
    }

    private float weakness() {
        return Math.max(0.0f, 1.0f - strength / WEAK);
    }

    boolean hasCracks() {
        return weakness() > 0.0f && phase != Phase.FAILING && phase != Phase.RISING;
    }

    /** So many floats `tell` writes. */
    static final int TOLD = 4 * (4 + SORE_PLACES + MOST_HITS);

    /** All that the shaders must know of it, as shield.glsl reads it: four floats at a time. Call after `isSeen`. */
    void tell(FloatBuffer to, Vector3f eye, float rest, float[] crystal, float now) {
        int end = to.position() + TOLD;
        put(to, eye, rest);
        to.put(phase.ordinal()).put(now - since).put(weakness()).put(seed);
        to.put(crystal).put(hits.size());
        put(to, phase == Phase.FAILING ? failsFrom : new Vector3f(), now);
        for (Vector3f spot : sore) { // never empty
            put(to, spot, 1.0f);
        }
        for (int i = sore.size(); i < SORE_PLACES; i++) {
            put(to, new Vector3f(), 0.0f);
        }
        for (Hit hit : hits) {
            put(to, hit.towards, now - hit.at);
        }
        while (to.position() < end) {
            to.put(0.0f);
        }
    }

    private static void put(FloatBuffer to, Vector3f place, float more) {
        to.put(place.x).put(place.y).put(place.z).put(more);
    }

    /**
     * @param eye     where the player looks from, in radii from the middle
     * @param rest    how bright it is at rest, 1 by day; at night less light is enough to see it
     * @param crystal its colour, for a style that has none of its own
     */
    void draw(Canvas canvas, Vector3f eye, ShieldShape shape, ShieldStyle style, float rest, float[] crystal, float now) {
        this.rest = rest;
        this.style = style;
        if (!isSeen(style, now)) {
            return;
        }
        float age = now - since;
        float[][] paint = style.paint(crystal);
        float weakness = weakness();
        for (ShieldShape.Plate plate : shape.plates()) {
            float angle = plate.axis() == null ? 0.0f : (float) (2.0 * Math.PI * (plate.way() * style.turns() * now % 1.0f));
            float struck = 0.0f;
            if (style.plate() > 0.0f && !hits.isEmpty()) {
                turn(plate, angle, flat.set(plate.middle()));
                for (Hit hit : hits) {
                    struck = Math.max(struck, Math.max(0.0f, 1.0f - away(hit.towards, flat) / style.plateWidth()) * Math.max(0.0f, 1.0f - (now - hit.at) / style.hit()));
                }
            }
            for (ShieldShape.Patch patch : plate.patches()) {
                drawPatch(canvas, eye, paint, plate, patch, angle, struck * style.plate(), weakness, now, age);
            }
        }
        if (hasCracks()) {
            float left = phase == Phase.FADING ? 1.0f - age / style.fades() : 1.0f;
            for (Vector3f spot : sore) {
                cracks(canvas, eye, spot, weakness, left * unrest(weakness, 0.0f, now), paint[1]);
            }
        }
    }

    private void drawPatch(Canvas canvas, Vector3f eye, float[][] paint, ShieldShape.Plate plate, ShieldShape.Patch patch,
                           float angle, float struck, float weakness, float now, float age) {
        turn(plate, angle, middle.set(patch.middle()));
        flat.set(middle).normalize();
        float chance = chance(patch.number(), 0);
        boolean tile = patch.kind() == ShieldShape.Kind.TILE;
        float size = 1.0f;
        float drop = 0.0f;
        float extra = 0.0f;
        float left = 1.0f;
        switch (phase) {
            case RISING -> { // from the bottom up, the pattern first
                float own = age / style.rises() * 1.45f - 0.36f * (flat.y + 1.0f) - (tile ? 0.12f * chance : 0.0f);
                if (own <= 0.0f) {
                    return;
                }
                size = tile ? Math.min(1.0f, own * 5.0f) : 1.0f;
                extra = 0.55f * Math.max(0.0f, 1.0f - own * 2.6f);
            }
            case FADING -> left = Math.max(0.0f, Math.min(1.0f, 2.0f - 2.0f * age / style.fades() + 0.5f * (flat.y - 1.0f)));
            case FAILING -> { // it holds until the failure gets there, lights up once more, drops a little and is out
                float own = (age - (style.fails() - style.pieceFails()) * (0.85f * away(failsFrom, flat) / (float) Math.PI + 0.15f * chance)) / style.pieceFails();
                if (own >= 1.0f) {
                    return;
                }
                float gone = Math.max(0.0f, own);
                extra = 0.5f * Math.max(0.0f, 1.0f + 2.5f * Math.min(0.0f, own)) * (0.6f + 0.4f * chance);
                left = 1.0f - gone;
                size = 1.0f - 0.35f * gone;
                drop = 0.12f * gone * gone;
            }
            default -> { }
        }
        float light = struck;
        float glow = 0.0f;
        for (Hit hit : hits) {
            if (hit.towards.dot(flat) <= 0.0f) {
                continue; // neither the wave nor the glow gets a quarter round the ball
            }
            float away = away(hit.towards, flat);
            light = Math.max(light, wave(away, (now - hit.at) / style.hit()) * (0.75f + 0.25f * chance));
            glow = Math.max(glow, Math.max(0.0f, 1.0f - away / style.glowWidth()) * (1.0f - (now - hit.at) / style.glow()));
        }
        // Seen from the side a shell of light is thicker: at rest only its rim shows.
        turn(plate, angle, out.set(patch.out()));
        float seen = facing(eye, middle, out);
        float rim = (1.0f - Math.abs(seen)) * (1.0f - Math.abs(seen));
        float calm = rest * switch (patch.kind()) {
            case TILE -> (style.tile() + style.rim() * rim * rim) * (0.6f + 0.8f * chance);
            case EDGE -> style.edge() * (0.5f + rim);
            case RUNE -> style.rune();
        } + glow * switch (patch.kind()) {
            case TILE -> 0.0f;
            case EDGE -> 0.4f;
            case RUNE -> 0.5f;
        };
        float dim = eye.lengthSquared() < 1.0f ? 0.45f : 1.0f; // a hit must not blind the crew
        float alpha = left * (calm * unrest(weakness, chance, now) + extra * (tile ? 0.35f + 0.65f * rim : 0.8f) + 0.95f * light * dim);
        if (alpha <= NOTHING) {
            return;
        }
        for (int i = 0; i < 4; i++) {
            turn(plate, angle, corners[i].set(patch.corners()[i]));
            corners[i].lerp(middle, 1.0f - size);
            corners[i].y -= drop;
        }
        put(canvas, seen > 0.0f, paint[patch.kind().ordinal()], Math.min(1.0f, (tile ? 1.15f * light : light * light) + 0.4f * extra), Math.min(0.9f, alpha));
    }

    private void turn(ShieldShape.Plate plate, float angle, Vector3f place) {
        if (plate.axis() == null) {
            return;
        }
        if (plate.axis() != turnedAxis || angle != turnedAngle) { // hundreds of plates turn as one
            turnedAxis = plate.axis();
            turnedAngle = angle;
            turned.rotationAxis(angle, turnedAxis);
        }
        place.rotate(turned);
    }

    /** The angle between two directions, a ten-thousandth off at most: every piece asks every hit, and `Math.acos` took most of the time of a frame. */
    static float away(Vector3f one, Vector3f other) {
        float cos = one.dot(other);
        float x = Math.min(1.0f, Math.abs(cos));
        float angle = (float) Math.sqrt(1.0f - x) * (1.5707288f + x * (-0.2121144f + x * (0.0742610f - 0.0187293f * x)));
        return cos < 0.0f ? (float) Math.PI - angle : angle;
    }

    /** A weak shield flickers slowly. */
    private float unrest(float weakness, float chance, float now) {
        return 1.0f - style.flicker() * weakness * (0.5f + 0.5f * (float) Math.sin(now * style.flickerSpeed() + 6.3f * chance));
    }

    /** Light so far from a hit: bright where it struck, then a thin band that runs outwards and gets weaker. Age goes from 0 to 1. */
    private float wave(float away, float age) {
        if (age < 0.0f || age >= 1.0f) {
            return 0.0f;
        }
        float front = style.waveSpeed() * style.hit() * (age - 0.5f * age * age);
        float band = Math.max(0.0f, 1.0f - Math.abs(away - front) / style.waveWidth());
        float struck = Math.max(0.0f, 1.0f - away / style.struckWidth()) * Math.max(0.0f, 1.0f - 1.6f * age);
        return Math.max(struck, style.waveLight() * band * (1.0f - age) * (1.0f - age));
    }

    // --- Cracks: lines in steps, as pixels would draw them, that run out from a sore place. The weaker, the further. ---

    static final int RAYS = 5;
    static final float LINE = 0.0085f;

    private void cracks(Canvas canvas, Vector3f eye, Vector3f spot, float weakness, float light, float[] color) {
        int own = Float.floatToIntBits(spot.x) * 31 + Float.floatToIntBits(spot.y); // the same cracks as long as it is sore
        Vector3f side = new Vector3f(spot).cross(Math.abs(spot.y) < 0.9f ? new Vector3f(0.0f, 1.0f, 0.0f) : new Vector3f(1.0f, 0.0f, 0.0f)).normalize();
        Vector3f up = new Vector3f(spot).cross(side);
        for (int ray = 0; ray < RAYS; ray++) {
            float reach = (0.18f + 0.75f * weakness) * (0.45f + 0.75f * chance(own, 30 + ray));
            float way = 2.0f * (float) Math.PI * (ray + 0.6f * chance(own, 40 + ray)) / RAYS;
            float out = 0.03f;
            float beside = 0.0f;
            for (int step = 0; out < reach; step++) {
                float on = out + 0.05f + 0.07f * chance(own, 100 + 16 * ray + step);
                float shift = beside + (chance(own, 300 + 16 * ray + step) < 0.5f ? -1.0f : 1.0f) * (0.03f + 0.05f * chance(own, 500 + 16 * ray + step));
                float alpha = light * (0.35f + 0.4f * weakness) * (1.0f - 0.7f * out / reach);
                line(canvas, eye, spot, side, up, way, out + LINE, on - LINE, beside - LINE, beside + LINE, color, alpha);
                line(canvas, eye, spot, side, up, way, on - LINE, on + LINE, Math.min(beside, shift) - LINE, Math.max(beside, shift) + LINE, color, alpha);
                out = on;
                beside = shift;
            }
        }
    }

    /** From..to along the crack, low..high across it, laid onto the ball. */
    private void line(Canvas canvas, Vector3f eye, Vector3f spot, Vector3f side, Vector3f up, float way, float from, float to, float low, float high, float[] color, float alpha) {
        if (alpha <= NOTHING) {
            return;
        }
        float cos = (float) Math.cos(way);
        float sin = (float) Math.sin(way);
        for (int i = 0; i < 4; i++) {
            float along = i == 0 || i == 3 ? from : to;
            float across = i < 2 ? low : high;
            corners[i].set(spot).fma(along * cos - across * sin, side).fma(along * sin + across * cos, up).normalize();
        }
        middle.set(corners[0]).add(corners[2]).normalize();
        put(canvas, facing(eye, middle, middle) > 0.0f, color, 0.75f, alpha);
    }

    /** 1 where the shield is seen straight from outside, 0 along it, below 0 from inside. */
    private static float facing(Vector3f eye, Vector3f place, Vector3f out) {
        float x = eye.x - place.x;
        float y = eye.y - place.y;
        float z = eye.z - place.z;
        return (x * out.x + y * out.y + z * out.z) / Math.max(1.0e-4f, (float) Math.sqrt(x * x + y * y + z * z));
    }

    /** Draws `corners`, on the side that is seen. */
    private void put(Canvas canvas, boolean outside, float[] color, float white, float alpha) {
        float red = color[0] + (1.0f - color[0]) * white;
        float green = color[1] + (1.0f - color[1]) * white;
        float blue = color[2] + (1.0f - color[2]) * white;
        if (outside) {
            canvas.quad(corners[0], corners[1], corners[2], corners[3], red, green, blue, alpha);
        } else {
            canvas.quad(corners[3], corners[2], corners[1], corners[0], red, green, blue, alpha);
        }
    }

    /** From 0 to 1, always the same for this piece of this shield. */
    private float chance(int piece, int what) {
        int h = seed * 0x9E3779B9 + piece * 0x85EBCA6B + what * 0xC2B2AE35;
        h = (h ^ h >>> 15) * 0x2C1B3C6D;
        h = (h ^ h >>> 12) * 0x297A2D39;
        return ((h ^ h >>> 15) & 0xFFFF) / 65536.0f;
    }
}
