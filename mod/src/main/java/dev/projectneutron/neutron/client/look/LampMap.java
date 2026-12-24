package dev.projectneutron.neutron.client.look;

import dev.projectneutron.neutron.life.Lifetime;
import java.util.Arrays;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;

/**
 * How much light of lamps and of the sky arrives in every block round the watcher, as a texture of a fixed size. It repeats in all
 * directions: who walks finds what was there before, and only the new edge is read. Its blocks are those of the world or, aboard, those of the ship as
 * she is stored, so that she may move and turn as she likes.
 */
final class LampMap {
    static final int PART = 16;
    /** In parts, along x, y and z. {@code lamps.glsl} knows the same size in blocks. */
    static final int WIDE = 6;
    static final int HIGH = 4;
    private static final int PARTS = WIDE * HIGH * WIDE;
    /** So long, in nanoseconds, may be read in one frame. One part is read in any case. */
    static final long READS = 400_000L;
    /** So long until all of a new place is lit: a doorway is no switch. */
    private static final double SETTLES = 1.5e8;
    /** So far to each side of the watcher, in blocks, it is to be seen, as in {@code lamps.glsl}. */
    private static final double SEEN = 38.0;
    private static final double SEEN_UP = 22.0;
    /** So far from a place, in blocks, its light is looked up: half a block before the face, from there towards the lamp, and between two blocks. */
    private static final double TAPS = 2.0;
    /** If less than this share of that is known, it is a new place. */
    private static final float NEW = 0.2f;
    /** So long, in nanoseconds, until what is known anew is to be seen in full. */
    private static final double WIDENS = 5e8;
    /** So long, in nanoseconds, between two looks at a part that nobody has called changed. */
    private static final long AGAIN = 40_000_000L;
    private static final long NOT = Long.MAX_VALUE;

    /** Where the texture lies: the graphics card, and in tests a stand-in for it. */
    interface Card {
        /** An empty one, which goes with {@code life}. */
        int make(Lifetime life);

        /** @param cells four bytes for each block, along x first, then y, then z */
        void part(int texture, int x, int y, int z, byte[] cells);

        /** Before the first part of a frame. */
        default void begins() {}

        /** After the last one. Throws if any of them has not arrived. */
        default void ends() {}
    }

    /** The blocks the light is read from. */
    interface Blocks {
        /** Fills {@code cells} with the light in a part: lamps, sky, what the block gives itself, each up to 255, and a byte of nothing. */
        void read(int x, int y, int z, byte[] cells);
    }

    private final Card card;
    private final LongSupplier clock;
    /** What the texture lives in: the world the player sees. It ends with that, or earlier when nobody needs the map. */
    private final Supplier<Lifetime> around;
    private final byte[] cells = new byte[PART * PART * PART * 4];
    /** Which part lies in each place of the texture, and whether its light is in it. */
    private final long[] holds = new long[PARTS];
    private final boolean[] known = new boolean[PARTS];
    /** The frame since which each place waits to be read, or {@link #NOT}. */
    private final long[] since = new long[PARTS];
    private long frame;
    /** The places in the texture, those beside the watcher first. */
    private final int[] order = new int[PARTS];
    private @Nullable Lifetime life;
    private int texture;
    private @Nullable Object home;
    private int x;
    private int y;
    private int z;
    private int turn;
    private float there;
    private float reach;
    private boolean sent;
    private long last;
    private long lookedAgain;

    LampMap(Card card, Supplier<Lifetime> around, LongSupplier clock) {
        this.card = card;
        this.around = around;
        this.clock = clock;
    }

    private static long name(int x, int y, int z) {
        return (long) (x & 0x3FFFFF) << 42 | (long) (z & 0x3FFFFF) << 20 | y & 0xFFFFF;
    }

    private static int place(int x, int y, int z) {
        return Math.floorMod(x, WIDE) + WIDE * (Math.floorMod(y, HIGH) + HIGH * Math.floorMod(z, WIDE));
    }

    /**
     * Brings the map up to date. Binds a texture of three dimensions on the active unit.
     *
     * @param now    whose blocks these are: a ship, or the level itself. Another one means that all begins anew
     * @param eyeX   where the watcher is among them, as {@code eyeY} and {@code eyeZ}
     */
    void look(Object now, Blocks blocks, double eyeX, double eyeY, double eyeZ) {
        long start = clock.getAsLong();
        if (life == null || life.isClosed()) {
            release(); // the world has ended, and the texture with it
            life = around.get().within("the light of lamps", 1);
            texture = card.make(life);
        }
        int px = nearest(eyeX), py = nearest(eyeY), pz = nearest(eyeZ);
        if (now != home) {
            forget();
            home = now;
        }
        if (px != x || py != y || pz != z || turn < 0) {
            x = px;
            y = py;
            z = pz;
            sort();
        }
        if (start - lookedAgain >= AGAIN) { // whoever changes light without a word is found out in time
            lookedAgain = start;
            int code = order[turn = (turn + 1) % PARTS];
            waits(place(x + (code >> 16) - 8, y + (code >> 8 & 255) - 8, z + (code & 255) - 8));
        }
        sent = false;
        boolean whole = fill(blocks, start);
        frame++; // what is told before the next one waits together with what that one finds missing
        if (sent) {
            card.ends();
        }
        float clear = whole ? 1.0f : clear(eyeX, eyeY, eyeZ);
        if (clear < NEW) {
            there = 0.0f; // the watcher has jumped, and what lies here is the light of another place
        }
        reach = there == 0.0f ? clear : Math.min(clear, reach + (float) ((start - last) / WIDENS));
        float share = (float) (1.0 - Math.exp((last - start) / SETTLES));
        there = whole || there > 0.0f ? there + (1.0f - there) * Mth.clamp(share, 0.0f, 1.0f) : 0.0f;
        last = start;
    }

    /** How far round the watcher every part is known, from 0 to 1 as {@link #reach}. */
    private float clear(double eyeX, double eyeY, double eyeZ) {
        double least = 1.0;
        for (int code : order) {
            int h = x + (code >> 16) - 8, j = y + (code >> 8 & 255) - 8, k = z + (code & 255) - 8;
            if (!known[place(h, j, k)]) {
                least = Math.min(least, Math.max((Math.max(off(h, eyeX), off(k, eyeZ)) - TAPS) / SEEN, (off(j, eyeY) - TAPS) / SEEN_UP));
            }
        }
        return (float) Math.max(least, 0.0);
    }

    private static double off(int part, double eye) {
        return Math.max(0.0, Math.max(part * PART - eye, eye - (part + 1) * PART));
    }

    /** The corner between parts that is nearest: from there half of the map goes to each side. */
    private static int nearest(double eye) {
        return Mth.floor(eye / PART + 0.5);
    }

    /** Which places are to be read first, and which of them hold something else by now. */
    private void sort() {
        long[] sorted = new long[PARTS];
        int i = 0;
        for (int k = z - WIDE / 2; k < z + WIDE / 2; k++) {
            for (int j = y - HIGH / 2; j < y + HIGH / 2; j++) {
                for (int h = x - WIDE / 2; h < x + WIDE / 2; h++) {
                    int place = place(h, j, k);
                    if (holds[place] != name(h, j, k)) {
                        holds[place] = name(h, j, k);
                        known[place] = false;
                        since[place] = frame;
                    }
                    int far = Mth.square(2 * (h - x) + 1) + Mth.square(2 * (j - y) + 1) + Mth.square(2 * (k - z) + 1);
                    sorted[i++] = (long) far << 32 | (long) (h - x + 8) << 16 | (long) (j - y + 8) << 8 | k - z + 8;
                }
            }
        }
        Arrays.sort(sorted);
        for (i = 0; i < PARTS; i++) {
            order[i] = (int) sorted[i];
        }
        turn = 0;
    }

    /**
     * Reads what is missing and what has changed: what has waited longest goes first, and of those that wait equally long the nearest. So nothing
     * waits for more than all the others once, whoever walks and whatever flickers meanwhile.
     *
     * @return whether nothing is missing
     */
    private boolean fill(Blocks blocks, long start) {
        do {
            int next = -1;
            long oldest = NOT;
            for (int code : order) {
                long one = since[place(x + (code >> 16) - 8, y + (code >> 8 & 255) - 8, z + (code & 255) - 8)];
                if (one < oldest) {
                    oldest = one;
                    next = code;
                }
            }
            if (oldest == NOT) {
                break;
            }
            int h = x + (next >> 16) - 8, j = y + (next >> 8 & 255) - 8, k = z + (next & 255) - 8;
            read(blocks, h, j, k, place(h, j, k));
        } while (clock.getAsLong() - start < READS);
        for (boolean one : known) {
            if (!one) {
                return false;
            }
        }
        return true;
    }

    /** From this frame on, unless it waits already. */
    private void waits(int place) {
        since[place] = Math.min(since[place], frame);
    }

    private void read(Blocks blocks, int h, int j, int k, int place) {
        blocks.read(h, j, k, cells);
        if (!sent) {
            sent = true;
            card.begins();
        }
        card.part(texture, Math.floorMod(h, WIDE) * PART, Math.floorMod(j, HIGH) * PART, Math.floorMod(k, WIDE) * PART, cells);
        known[place] = true;
        since[place] = NOT;
    }

    /** The light in this part is another one now. */
    void changed(int partX, int partY, int partZ) {
        int place = place(partX, partY, partZ);
        if (holds[place] == name(partX, partY, partZ)) {
            waits(place);
        }
    }

    int texture() {
        return texture;
    }

    /** From 0 to 1: how much of it is to be seen. */
    float there() {
        return there;
    }

    /** From 0 to 1: so much of the way to where it ends may be seen. Beyond it, light of another place may still lie in the texture. */
    float reach() {
        return reach;
    }

    private void forget() {
        Arrays.fill(known, false);
        Arrays.fill(since, NOT);
        Arrays.fill(holds, Long.MIN_VALUE);
        home = null;
        there = 0.0f;
        reach = 0.0f;
        turn = -1;
    }

    /** Whether nothing is held, neither on the card nor of any level. */
    boolean isEmpty() {
        return (life == null || life.isClosed()) && home == null;
    }

    /** Gives all of it back; the next look begins anew. */
    void release() {
        Lifetime ends = life;
        life = null;
        texture = 0;
        forget();
        if (ends != null) {
            ends.close();
        }
    }
}
