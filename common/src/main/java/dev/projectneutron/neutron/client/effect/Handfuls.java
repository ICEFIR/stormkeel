package dev.projectneutron.neutron.client.effect;

import dev.projectneutron.neutron.life.Full;
import dev.projectneutron.neutron.life.Lifetime;
import dev.projectneutron.neutron.life.LimitedList;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.List;

/**
 * The pieces that are in the air, by handfuls of {@link #EACH}. A handful is written down once, when it is born; where each of its pieces is
 * follows from that and from its age. Knows nothing of the graphics card.
 */
final class Handfuls {
    static final int EACH = 16;
    private static final int FEW = 4;
    /** OpenGL 3.2 promises room for {@code 65536 / TEXELS}. */
    static final int MOST = 16384;
    static final int TEXELS = 4, FLOATS = 4 * TEXELS;
    /** No piece looks larger than this share of its distance; as in {@code pieces.vsh}. */
    static final double NEAREST = 0.12;
    /** Farther from the origin than this, in blocks or ticks, numbers with few digits get coarse, so the origin moves. */
    private static final double FAR = 1024.0;
    private static final int LONG = 1 << 16;

    /** @param kind its row among all kinds of pieces; {@code reach}: no piece of it gets farther from its place; {@code size}: of a grown piece */
    private record Handful(Vec3 place, Vec3 way, float strength, int seed, int kind, int pieces, int born, int dies, double reach, double size, int light, float swirl, Vec3 step, float flown, int clears, boolean isBand, boolean isDust) {}

    /** One that is to be drawn: so many of its pieces, each so much larger for those that are left out; {@code clear}: since when one sees through it. */
    record Shown(int at, float pieces, float grown, double away, float clear, Group group) {}

    /** What is drawn at once, in this order. */
    enum Group {
        DENSE(EACH),
        /** Those with few pieces, so that the card has nothing to do with empty places. */
        DENSE_FEW(FEW),
        /** One sees through these, so the farthest come first and leave no depths. */
        CLEAR(EACH),
        /** One sees through them too, but they leave their depths: our own shader gives a halo to what shines, but not to the sky. */
        BANDS(FEW);

        /** So many pieces of each handful the card works out. */
        final int each;

        Group(int each) {
            this.each = each;
        }

        boolean isClear() {
            return this == CLEAR || this == BANDS;
        }
    }

    /** What the camera sees: {@code lens} is how many times its distance half the picture is high, turned over; {@code pixels} its height. */
    record View(Vec3 eye, double lens, double aspect, int pixels) {}

    interface Seen {
        boolean isSeen(Vec3 middle, double reach);
    }

    /** Which effect goes first where not all find room: what weighs least, then the weakest, then the oldest. It is the same for every player, wherever they stand. */
    record Rank(float weight, float strength, int born, int seed) implements Comparable<Rank> {
        @Override
        public int compareTo(Rank other) {
            return ORDER.compare(this, other);
        }

        private static final Comparator<Rank> ORDER = Comparator.comparingDouble(Rank::weight).thenComparingDouble(Rank::strength).thenComparingInt(Rank::born).thenComparingInt(Rank::seed);
    }

    /** All handfuls of one effect. They come together or not at all: a shot without its fire would look broken. */
    private static final class Burst {
        final Rank rank;
        final Handful[] parts;
        /** The place of each part, and below 0 where it has none. */
        final int[] at;
        int left;
        boolean goes;

        Burst(Rank rank, Handful[] parts) {
            this.rank = rank;
            this.parts = parts;
            at = new int[parts.length];
            Arrays.fill(at, -1);
            left = parts.length;
        }
    }

    private final Handful[] all = new Handful[MOST];
    private final BitSet taken = new BitSet(MOST);
    /** Each has at least one handful. Whichever goes, by whatever way, gives up the places it still has. */
    private final LimitedList<Burst> bursts;
    /** New ones since the last look. They find room together, so nothing depends on their order, and a crowd is sorted once. */
    private final LimitedList<Burst> fresh;
    private final BitSet changed = new BitSet(MOST);
    private Vec3 origin = Vec3.ZERO;
    private int since;

    /** @param life when it ends, nothing is in the air any more */
    Handfuls(Lifetime life) {
        bursts = new LimitedList<>(life, MOST, Full.refuseNew(), burst -> {
            for (int part = 0; part < burst.at.length; part++) {
                free(burst, part);
            }
        });
        fresh = new LimitedList<>(life, MOST, Full.refuseNew());
    }

    private void free(Burst burst, int part) {
        int i = burst.at[part];
        if (i >= 0) {
            all[i] = null;
            taken.clear(i);
            burst.at[part] = -1;
            burst.left--;
        }
    }

    int alive() {
        settle();
        return taken.cardinality();
    }

    /**
     * An effect from one place. {@code sky} and {@code lamps}: the light there, 0 to 15.
     *
     * @param now   when it began, and {@code clock}: the tick it is; what has gone out since then asks for no room
     * @param rows  where the kinds of this recipe begin among all kinds
     */
    void add(Recipe recipe, int rows, Vec3 place, Vec3 way, float strength, int seed, int now, int clock, int sky, int lamps) {
        add(recipe, rows, place, way, strength, seed, seed, Vec3.ZERO, 0.0f, now, clock, sky, lamps);
    }

    /**
     * One tick of a trail, or with no {@code step} an effect from one place.
     *
     * @param place where whatever leaves the trail is at the end of this tick
     * @param seed  of the whole trail, and {@code grain}: of this piece of it
     * @param step  how it came there in this tick, and {@code flown}: how far it has come in all, in blocks
     */
    void add(Recipe recipe, int rows, Vec3 place, Vec3 way, float strength, int seed, int grain, Vec3 step, float flown, int now, int clock, int sky, int lamps) {
        List<Handful> born = new ArrayList<>();
        double length = step.length();
        float swirl = seed(seed, -1, 0) / (float) 0x1000000;
        for (int kind = 0; kind < recipe.pieces().size(); kind++) {
            Recipe.Piece piece = recipe.pieces().get(kind);
            int count = piece.count(strength), dies = now + piece.lasts(strength) + (length > 0.0 ? 1 : 0);
            if (dies <= clock || piece.isBand() && length == 0.0 || piece.chance() < 1.0f && seed(grain, kind, -1) / (double) 0x1000000 >= piece.chance()) {
                continue;
            }
            int clears = piece.clears(strength) == Recipe.NEVER ? Recipe.NEVER : now + piece.clears(strength);
            double reach = strength * piece.bound() + length;
            for (int part = 0; part * EACH < count; part++) {
                born.add(new Handful(place, way, strength, seed(grain, kind, part), rows + kind, Math.min(EACH, count - part * EACH), now, dies, reach, strength * (piece.grown().least() + piece.grown().more() / 2.0), sky + 16 * lamps, swirl, step, flown, clears, piece.isBand(), piece.isDust()));
            }
        }
        if (!born.isEmpty()) {
            fresh.add(new Burst(new Rank(recipe.weight(), strength, now, grain), born.toArray(Handful[]::new)));
        }
    }

    /** From 0 to 2^24, which a float holds exactly. */
    static int seed(int seed, int kind, int part) {
        int mixed = (seed * 31 + kind) * 0x9E3779B1 + part * 0x85EBCA6B;
        mixed = (mixed ^ mixed >>> 15) * 0x2C1B3C6D;
        return (mixed ^ mixed >>> 13) & 0xFFFFFF;
    }

    /** Finds room for the new ones. If there is not enough for all, the strongest and youngest have it, each of them whole. */
    private void settle() {
        if (fresh.size() == 0) {
            return;
        }
        if (taken.cardinality() + fresh.view().stream().mapToInt(burst -> burst.left).sum() > MOST) {
            List<Burst> sorted = new ArrayList<>(bursts.view());
            sorted.addAll(fresh.view());
            sorted.sort(Comparator.comparing((Burst burst) -> burst.rank).reversed());
            int room = MOST;
            for (Burst burst : sorted) {
                burst.goes = burst.left > room;
                room -= burst.goes ? 0 : burst.left;
            }
            bursts.removeIf(burst -> burst.goes);
        }
        int i = 0;
        for (Burst burst : fresh.view()) {
            for (int part = 0; part < burst.at.length && !burst.goes; part++) {
                i = taken.nextClearBit(i);
                all[i] = burst.parts[part];
                taken.set(i);
                changed.set(i);
                burst.at[part] = i;
            }
            if (!burst.goes) {
                bursts.add(burst);
            }
        }
        fresh.clear();
    }

    void tick(int now) {
        settle();
        for (Burst burst : bursts.view()) {
            for (int part = 0; part < burst.at.length; part++) {
                if (now > burst.parts[part].dies) {
                    free(burst, part);
                }
            }
        }
        bursts.removeIf(burst -> burst.left == 0);
    }

    /** Where the numbers for the card count from. */
    Vec3 origin() {
        return origin;
    }

    int since() {
        return since;
    }

    /** Moves the origin along with the camera, rarely. */
    void near(Vec3 eye, int now) {
        if (!eye.closerThan(origin, FAR) || now - since > LONG) {
            origin = new Vec3(Math.floor(eye.x), Math.floor(eye.y), Math.floor(eye.z));
            since = now;
            changed.clear();
            changed.or(taken);
        }
    }

    /** Which have to be written to the card since the last time somebody asked. */
    BitSet changed() {
        settle();
        BitSet some = (BitSet) changed.clone();
        changed.clear();
        return some;
    }

    void write(int at, java.nio.FloatBuffer out) {
        settle();
        Handful one = all[at];
        if (one == null) {
            out.put(new float[FLOATS]);
            return;
        }
        Vec3 place = one.place.subtract(origin);
        out.put((float) place.x).put((float) place.y).put((float) place.z).put(one.born - since);
        out.put((float) one.way.x).put((float) one.way.y).put((float) one.way.z).put(one.strength);
        out.put(one.seed).put(one.kind).put(one.light).put(one.swirl);
        out.put((float) one.step.x).put((float) one.step.y).put((float) one.step.z).put(one.flown);
    }

    /**
     * What to draw, the nearest first, as those hide the ones behind them. Small ones far away show fewer pieces. If all together would cover the
     * picture more than {@code layers} times, everybody gives up the same share of its pieces.
     *
     * @param dust the share of all dust to be drawn. What is left out goes by whole handfuls, so the card has nothing to do with it
     */
    List<Shown> shown(View view, Seen seen, double layers, double dust, int now) {
        settle();
        List<Shown> some = new ArrayList<>();
        double covered = 0.0;
        for (int i = taken.nextSetBit(0); i >= 0; i = taken.nextSetBit(i + 1)) {
            Handful one = all[i];
            if (!seen.isSeen(one.place, one.reach)) {
                continue;
            }
            double away = Math.max(1.0, one.place.distanceTo(view.eye) - one.reach / 2.0);
            double looks = Math.min(NEAREST, one.size / away) * view.lens;      // of half the height of the picture
            double share = Math.clamp(looks * view.pixels / 2.0 / FINE, LEAST, 1.0);
            if (one.isDust) {
                if (one.seed / (double) 0x1000000 < dust * Math.clamp(looks * view.pixels / 2.0 / GRAIN, LEAST, 1.0)) {
                    some.add(new Shown(i, one.pieces, 1.0f, one.place.distanceToSqr(view.eye), Recipe.NEVER, Group.DENSE));
                }
                continue;
            }
            double grown = Math.min(1.5, 1.0 / Math.sqrt(share));      // so a thinned cloud far away keeps its density
            looks = Math.min(NEAREST * view.lens, looks * grown);
            covered += share * one.pieces * Math.PI * looks * looks / (4.0 * view.aspect);
            some.add(new Shown(i, one.isBand ? one.pieces : (float) share * one.pieces, (float) grown, one.place.distanceToSqr(view.eye), now >= one.clears ? one.clears - since : Recipe.NEVER,
                one.isBand ? Group.BANDS : now >= one.clears ? Group.CLEAR : one.pieces <= FEW ? Group.DENSE_FEW : Group.DENSE));
        }
        double less = covered > layers ? layers / covered : 1.0;
        some.sort(Comparator.comparing(Shown::group).thenComparingDouble(one -> one.group.isClear() ? -one.away : one.away));
        some.replaceAll(one -> new Shown(one.at, one.group == Group.BANDS || all[one.at].isDust ? one.pieces : (float) (one.pieces * less), one.grown, one.away, one.clear, one.group));
        return some;
    }

    /** Pieces that look smaller than this many pixels from the middle to the edge become fewer, down to the share {@code LEAST}; the same for dust that looks smaller than {@code GRAIN}. */
    private static final double FINE = 4.0, GRAIN = 1.5, LEAST = 0.2;
}
