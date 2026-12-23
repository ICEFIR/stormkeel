package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.net.NeutronShieldsPayload;
import org.joml.Vector3f;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

/**
 * What one shield looks like: a calm ball of square tiles that is hardly there at rest. A hit shows where it struck, and a
 * ripple runs out from there. Below a third of its strength it has cracks, most where it was hit last. It fails from the last hit on, tile by tile, and
 * comes back from the bottom to the top. It is a machine at work and no magic: nothing flies about.
 *
 * Everything is measured from the middle of the shield along the axes of its ship, in radii. Times are in seconds.
 */
final class ShieldLook {
    /** Takes flat pieces of light, the corners in order. Colours and `alpha` go from 0 to 1. */
    interface Canvas {
        void quad(Vector3f a, Vector3f b, Vector3f c, Vector3f d, float red, float green, float blue, float alpha);
    }

    static final float RISE_S = 1.6f;
    static final float FADE_S = 0.8f;
    static final float FAIL_S = 1.3f;
    private static final float TILE_FAILS_S = 0.35f;
    static final float HIT_S = 0.8f;
    /** Share of its strength below which it shows cracks. */
    static final float WEAK = 1.0f / 3.0f;
    private static final int MOST_HITS = 8;
    private static final int SORE_PLACES = 4;
    /** How fast a hit runs, in radians a second at first, and how wide the lit band is. */
    private static final float WAVE_SPEED = 3.4f;
    private static final float WAVE_WIDTH = 0.2f;
    /** Less light than this nobody sees. */
    private static final float NOTHING = 0.008f;

    private enum Phase { UP, RISING, FADING, FAILING, DOWN }

    private record Hit(Vector3f towards, float at) {}

    private final Deque<Hit> hits = new ArrayDeque<>();
    private Phase phase;
    private float since;
    private float strength;
    private Vector3f failsFrom;
    /** Where it was hit last, also after the light of the hit is gone: there it cracks. */
    private final Deque<Vector3f> sore = new ArrayDeque<>();
    private final int seed;

    /** @param rises whether players see it come up, or it was there before they came */
    ShieldLook(int seed, int step, boolean rises, float now) {
        this.seed = seed;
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
                failsFrom = hits.isEmpty() ? new Vector3f(0.0f, 1.0f, 0.0f) : hits.getLast().towards;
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
            strength = share; // else it breaks or fades with the look it had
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

    /** @param eye where the player looks from, in radii from the middle */
    void draw(Canvas canvas, Vector3f eye, int tilesPerSide, float[] color, float now) {
        float age = now - since;
        if (phase == Phase.RISING && age >= RISE_S) {
            enter(Phase.UP, now);
        } else if (phase == Phase.FADING && age >= FADE_S || phase == Phase.FAILING && age >= FAIL_S) {
            enter(Phase.DOWN, now);
        }
        hits.removeIf(hit -> now - hit.at >= HIT_S);
        if (phase == Phase.DOWN) {
            return;
        }
        Vector3f[] corners = new Vector3f[4];
        for (Tile tile : TILES.computeIfAbsent(tilesPerSide, ShieldLook::tiles)) {
            drawTile(canvas, eye, color, now, age, tile, corners);
        }
    }

    private void drawTile(Canvas canvas, Vector3f eye, float[] color, float now, float age, Tile tile, Vector3f[] corners) {
        float chance = chance(tile.number, 0);
        float size = 0.94f;
        float extra = 0.0f;
        float left = 1.0f;
        switch (phase) {
            case RISING -> {
                float own = age / RISE_S * 1.45f - 0.36f * (tile.middle.y + 1.0f) - 0.12f * chance; // from the bottom up
                if (own <= 0.0f) {
                    return;
                }
                size *= Math.min(1.0f, own * 5.0f);
                extra = 0.55f * Math.max(0.0f, 1.0f - own * 2.6f);
            }
            case FADING -> left = Math.max(0.0f, Math.min(1.0f, 2.0f - 2.0f * age / FADE_S + 0.5f * (tile.middle.y - 1.0f)));
            case FAILING -> {
                fail(canvas, eye, color, age, tile, chance, corners);
                return;
            }
            default -> { }
        }
        float light = 0.0f;
        for (Hit hit : hits) {
            light = Math.max(light, wave(hit, tile.middle, now) * (0.75f + 0.25f * chance));
        }
        // Seen from the side a shell of light is thicker: at rest only its rim shows.
        float seen = facing(eye, tile.middle);
        float rim = (1.0f - Math.abs(seen)) * (1.0f - Math.abs(seen));
        float weakness = Math.max(0.0f, 1.0f - strength / WEAK);
        float unrest = 1.0f - 0.6f * weakness * (0.5f + 0.5f * (float) Math.sin(now * 5.0f + 6.3f * chance));
        float alpha = left * ((0.012f + 0.13f * rim * rim) * (0.6f + 0.8f * chance) * unrest + extra * (0.35f + 0.65f * rim) + (eye.lengthSquared() < 1.0f ? 0.4f : 0.85f) * light); // a hit must not blind the crew
        if (alpha > NOTHING) {
            corners(tile, size, corners);
            float white = Math.min(1.0f, light * light + 0.4f * extra);
            put(canvas, corners, seen > 0.0f, color, white, Math.min(0.9f, alpha));
        }
        float line = left * unrest * (0.35f + 0.4f * weakness);
        if (weakness > 0.0f && line > NOTHING && size > 0.9f && chance(tile.number, 1) < strain(tile.middle, weakness)) {
            crack(canvas, color, tile, seen > 0.0f, line, corners);
        }
    }

    /** Share of the tiles around this place that are cracked. */
    private float strain(Vector3f place, float weakness) {
        float most = 0.0f;
        for (Vector3f spot : sore) {
            float away = (float) Math.acos(Math.max(-1.0f, Math.min(1.0f, spot.dot(place))));
            most = Math.max(most, 1.0f - away / (0.45f + 0.55f * weakness)); // the weaker, the further they reach
        }
        return 0.03f * weakness + (0.35f + 0.65f * weakness) * most;
    }

    /** Light of a hit at this place: white where it struck, then a band that runs outwards and gets weaker. */
    private static float wave(Hit hit, Vector3f place, float now) {
        float age = (now - hit.at) / HIT_S;
        if (age < 0.0f) {
            return 0.0f;
        }
        float away = (float) Math.acos(Math.max(-1.0f, Math.min(1.0f, hit.towards.dot(place))));
        float front = WAVE_SPEED * HIT_S * (age - 0.5f * age * age);
        float band = Math.max(0.0f, 1.0f - Math.abs(away - front) / WAVE_WIDTH);
        float middle = Math.max(0.0f, 1.0f - away / 0.3f) * Math.max(0.0f, 1.0f - 1.6f * age);
        return Math.max(middle, 0.6f * band * (1.0f - age) * (1.0f - age));
    }

    /** The tile holds until the failure gets to it, lights up once more, drops a little and is out. */
    private void fail(Canvas canvas, Vector3f eye, float[] color, float age, Tile tile, float chance, Vector3f[] corners) {
        float away = (float) Math.acos(Math.max(-1.0f, Math.min(1.0f, failsFrom.dot(tile.middle))));
        float own = (age - (FAIL_S - TILE_FAILS_S) * (0.85f * away / (float) Math.PI + 0.15f * chance)) / TILE_FAILS_S;
        if (own >= 1.0f) {
            return;
        }
        float gone = Math.max(0.0f, own);
        float near = Math.max(0.0f, 1.0f + 2.5f * Math.min(0.0f, own)); // it feels the failure come
        corners(tile, 0.94f * (1.0f - 0.35f * gone), corners);
        for (Vector3f corner : corners) {
            corner.y -= 0.12f * gone * gone;
        }
        put(canvas, corners, facing(eye, tile.middle) > 0.0f, color, 0.3f * near * (1.0f - gone), (0.05f + 0.45f * near * (0.6f + 0.4f * chance)) * (1.0f - gone));
    }

    /** A line in steps from one side of the tile to the other, as pixels would draw it. */
    private void crack(Canvas canvas, float[] color, Tile tile, boolean outside, float alpha, Vector3f[] corners) {
        boolean across = chance(tile.number, 6) < 0.5f;
        float at = 0.25f + 0.5f * chance(tile.number, 7);
        float from = 0.0f;
        for (int i = 0; i < 4; i++) {
            float to = i == 3 ? 1.0f : from + 0.17f + 0.14f * chance(tile.number, 8 + i);
            line(canvas, color, tile, outside, alpha, corners, across, from, to + PIXEL, at, at + PIXEL);
            if (i < 3) {
                float next = Math.max(0.05f, Math.min(0.9f, at + (chance(tile.number, 12 + i) < 0.5f ? -1.0f : 1.0f) * (0.12f + 0.2f * chance(tile.number, 16 + i))));
                line(canvas, color, tile, outside, alpha, corners, across, to, to + PIXEL, Math.min(at, next), Math.max(at, next) + PIXEL);
                at = next;
            }
            from = to;
        }
    }

    private static final float PIXEL = 0.055f;

    private static void line(Canvas canvas, float[] color, Tile tile, boolean outside, float alpha, Vector3f[] corners, boolean across,
                             float from, float to, float low, float high) {
        to = Math.min(1.0f, to);
        high = Math.min(1.0f, high);
        corners[0] = across ? tile.at(from, low) : tile.at(low, from);
        corners[1] = across ? tile.at(to, low) : tile.at(high, from);
        corners[2] = tile.at(across ? to : high, across ? high : to);
        corners[3] = across ? tile.at(from, high) : tile.at(low, to);
        put(canvas, corners, outside, color, 0.75f, alpha);
    }

    /** 1 where the shield is seen straight from outside, 0 along it, below 0 from inside. */
    private static float facing(Vector3f eye, Vector3f place) {
        float x = eye.x - place.x;
        float y = eye.y - place.y;
        float z = eye.z - place.z;
        return (x * place.x + y * place.y + z * place.z) / Math.max(1.0e-4f, (float) Math.sqrt(x * x + y * y + z * z));
    }

    private static void corners(Tile tile, float size, Vector3f[] out) {
        float low = 0.5f - 0.5f * size;
        float high = 0.5f + 0.5f * size;
        out[0] = tile.at(low, low);
        out[1] = tile.at(high, low);
        out[2] = tile.at(high, high);
        out[3] = tile.at(low, high);
    }

    private static void put(Canvas canvas, Vector3f[] c, boolean outside, float[] color, float white, float alpha) {
        float red = color[0] + (1.0f - color[0]) * white;
        float green = color[1] + (1.0f - color[1]) * white;
        float blue = color[2] + (1.0f - color[2]) * white;
        if (outside) {
            canvas.quad(c[0], c[1], c[2], c[3], red, green, blue, alpha);
        } else {
            canvas.quad(c[3], c[2], c[1], c[0], red, green, blue, alpha);
        }
    }

    /** From 0 to 1, always the same for this tile of this shield. */
    private float chance(int tile, int what) {
        int h = seed * 0x9E3779B9 + tile * 0x85EBCA6B + what * 0xC2B2AE35;
        h = (h ^ h >>> 15) * 0x2C1B3C6D;
        h = (h ^ h >>> 12) * 0x297A2D39;
        return ((h ^ h >>> 15) & 0xFFFF) / 65536.0f;
    }

    // --- The ball: the six sides of a cube, blown up, so that the tiles are nearly squares of one size ---

    private static final Map<Integer, Tile[]> TILES = new HashMap<>();

    private record Tile(int number, Vector3f middle, Vector3f[] corners) {
        /** A point of the flat tile, from 0 to 1 along both sides. */
        Vector3f at(float u, float v) {
            Vector3f low = new Vector3f(corners[0]).lerp(corners[1], u);
            return low.lerp(new Vector3f(corners[3]).lerp(corners[2], u), v);
        }
    }

    private static Tile[] tiles(int perSide) {
        Tile[] tiles = new Tile[6 * perSide * perSide];
        int number = 0;
        for (int side = 0; side < 6; side++) {
            for (int i = 0; i < perSide; i++) {
                for (int j = 0; j < perSide; j++) {
                    Vector3f[] c = {onBall(side, i, j, perSide), onBall(side, i + 1, j, perSide), onBall(side, i + 1, j + 1, perSide), onBall(side, i, j + 1, perSide)};
                    Vector3f middle = new Vector3f(c[0]).add(c[1]).add(c[2]).add(c[3]).normalize();
                    tiles[number] = new Tile(number, middle, c);
                    number++;
                }
            }
        }
        return tiles;
    }

    private static Vector3f onBall(int side, int i, int j, int perSide) {
        float u = (float) Math.tan(Math.PI / 4.0 * (2.0 * i / perSide - 1.0)); // equal angles
        float v = (float) Math.tan(Math.PI / 4.0 * (2.0 * j / perSide - 1.0));
        Vector3f p = switch (side) { // u, v and the way out turn the same way round on every side
            case 0 -> new Vector3f(1.0f, u, v);
            case 1 -> new Vector3f(-1.0f, v, u);
            case 2 -> new Vector3f(v, 1.0f, u);
            case 3 -> new Vector3f(u, -1.0f, v);
            case 4 -> new Vector3f(u, v, 1.0f);
            default -> new Vector3f(v, u, -1.0f);
        };
        return p.normalize();
    }
}
