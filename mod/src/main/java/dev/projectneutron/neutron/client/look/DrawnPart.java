package dev.projectneutron.neutron.client.look;

import dev.projectneutron.neutron.client.look.DrawnThing.Piece;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * A {@link DrawnThing} as the half blocks its faces run through, by chunk section. They are worked out anew only when it has moved
 * far enough to be seen in its shadow, a few at a time; until all are known, those from before stay.
 */
final class DrawnPart {
    /** How many sections all parts of all ships may hold together. */
    static final class Room {
        private int left;

        Room(int sections) {
            left = sections;
        }

        int left() {
            return left;
        }
    }

    /**
     * What a part shows in one section. Once it is published nobody writes to it, so whoever is still reading it may hold it, even
     * after the part has changed or gone. It counts as used until the last one lets it go.
     */
    static final class Layer {
        final byte[] halves = new byte[SIZE * SIZE * SIZE];
        private final DrawnPart part;
        private int holders = 1;

        private Layer(DrawnPart part) {
            this.part = part;
            part.held++;
            part.room.left--;
        }

        Layer hold() {
            holders++;
            return this;
        }

        void letGo() {
            if (--holders == 0) {
                part.held--;
                part.room.left++;
            }
        }
    }

    private static final int SIZE = ShipMap.SECTION;
    /** A movement below this, in blocks, does not change its shadow. */
    private static final float SEEN = 0.25f;
    /** As far from the middle of a piece, in blocks, a turn is judged. */
    private static final float ARM = 8.0f;
    /** So far behind a face, in blocks, is what it belongs to. */
    private static final float INSIDE = 0.12f;
    /** So far in from its rim, in blocks, a face begins to count. A half block has to be covered half, or a rim on its border would fill the next one all round. */
    private static final float RIM = 0.25f;
    /** The largest step, in blocks, that cannot jump over a half block. */
    private static final float STEP = 0.35f;
    /** No face of ours is as long as this, in blocks, or has a corner so far from its thing. */
    private static final float LONGEST = 256.0f;
    /** Squared, in blocks: a face as good as without an area is none. */
    private static final float NO_AREA = 1e-8f;
    /** What one thing may hold at most, in sections, what it showed before and shall show next together, so that neither its room nor the look at what has changed gets out of hand. */
    static final int MOST = 512;
    /** A new section costs as much as so many points. */
    private static final int NEW_SECTION = 64;
    /** So long, in nanoseconds, until it is asked again whether it has moved. */
    static final long LOOKS = 100_000_000L;

    private final DrawnThing thing;
    private final Room room;
    private final SectionPos section;
    private final Vector3f corner;
    private Long2ObjectOpenHashMap<Layer> halves = new Long2ObjectOpenHashMap<>();
    private Long2ObjectOpenHashMap<Layer> growing = new Long2ObjectOpenHashMap<>();
    /** What {@link #halves}, or while it works {@link #growing}, shows. */
    private List<Piece> pieces = List.of();
    /** All its layers that anybody holds. */
    private int held;
    /** There was no room, and some of its own layers are still being read. */
    private boolean waits;
    private boolean works;
    private boolean looked;
    private long nextLook;
    /** How many more points this step may take. */
    private int left;
    private int piece;
    private int face;
    private int row;
    private int rows;
    private int many;
    /** Where on the face its outermost points lie, from 0 to 0.5. */
    private float firstRow;
    private float firstOfRow;
    private final float[] at = new float[12];
    private final Vector3f normal = new Vector3f();
    private long lastKey;
    private byte @Nullable [] last;

    DrawnPart(DrawnThing thing, Room room) {
        this.thing = thing;
        this.room = room;
        BlockPos home = thing.home();
        section = SectionPos.of(home);
        // Ships are stored millions of blocks away, so everything is counted from the section of its block, in whole numbers.
        corner = new Vector3f(home.getX() & 15, home.getY() & 15, home.getZ() & 15);
    }

    @Nullable Layer in(long section) {
        return halves.get(section);
    }

    LongSet sections() {
        return halves.keySet();
    }

    boolean works() {
        return works;
    }

    /** Whether there is anything to do at this moment. */
    boolean due(long time) {
        return works && !(waits && isStillRead()) || !works && (!looked || time - nextLook >= 0);
    }

    private boolean isStillRead() {
        return held > halves.size() + growing.size();
    }

    /** Begins to work it out anew if it has changed. Not while it still works: what it shows then is of one moment. */
    void look(long time) {
        looked = true;
        nextLook = time + LOOKS;
        List<Piece> now = thing.pieces();
        if (changed(pieces, now)) {
            pieces = now;
            works = true;
            piece = face = row = 0;
            last = null;
        }
    }

    static boolean changed(List<Piece> was, List<Piece> is) {
        if (was.size() != is.size()) {
            return true;
        }
        for (int i = 0; i < was.size(); i++) {
            if (was.get(i).mesh().self() != is.get(i).mesh().self() || moved(was.get(i).place(), is.get(i).place())) {
                return true;
            }
        }
        return false;
    }

    private static boolean moved(Matrix4f was, Matrix4f is) {
        for (int column = 0; column < 4; column++) {
            for (int row = 0; row < 3; row++) {
                if (Math.abs(was.get(column, row) - is.get(column, row)) * (column < 3 ? ARM : 1.0f) > SEEN) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Goes on for about so many points.
     *
     * @return the sections that look different now; empty until it is done, unless what it showed before had to go first
     */
    LongSet step(int points) {
        left = points;
        waits = false;
        while (left > 0) {
            if (piece == pieces.size()) {
                return finish();
            }
            left--;
            Piece now = pieces.get(piece);
            if (face == now.mesh().faces()) {
                piece++;
                face = 0;
                continue;
            }
            if (row == 0 && !begin(now)) {
                face++;
                continue;
            }
            left -= many;
            float v = firstRow + (1.0f - 2.0f * firstRow) * row / rows;
            for (int i = 0; i <= many; i++) {
                float u = firstOfRow + (1.0f - 2.0f * firstOfRow) * i / many;
                if (!mark(half(0, u, v, normal.x), half(1, u, v, normal.y), half(2, u, v, normal.z))) {
                    return noRoom();
                }
            }
            if (++row > rows) {
                row = 0;
                face++;
            }
        }
        return LongSet.of();
    }

    /** The row is done again as soon as there is room. */
    private LongSet noRoom() {
        LongSet gone = new LongOpenHashSet(halves.keySet());
        if (!gone.isEmpty()) {
            drop(halves);
        } else if (isStillRead()) {
            waits = true;
        } else {
            drop(growing);   // rather no shadow than half of one, until it changes again
            piece = pieces.size();
            row = 0;
            return finish();
        }
        return gone;
    }

    /** Puts the next face where it stands. */
    private boolean begin(Piece now) {
        now.mesh().face(face, at, normal);
        now.place().normal(new Matrix3f()).transform(normal);
        if (!normal.isFinite()) {
            return false;
        }
        Vector3f point = new Vector3f();
        for (int i = 0; i < 12; i += 3) {
            now.place().transformPosition(point.set(at[i], at[i + 1], at[i + 2])).add(corner);
            if (!(Math.abs(point.x) <= LONGEST && Math.abs(point.y) <= LONGEST && Math.abs(point.z) <= LONGEST)) {   // also if it is no number at all
                return false;
            }
            at[i] = point.x;
            at[i + 1] = point.y;
            at[i + 2] = point.z;
        }
        float along = Math.max(way(0, 3), way(9, 6)), across = Math.max(way(0, 9), way(3, 6));
        if (along > LONGEST || across > LONGEST || !hasArea()) {
            return false;
        }
        many = (int) Math.ceil(along / STEP) + 1;
        rows = (int) Math.ceil(across / STEP) + 1;
        firstOfRow = Math.min(0.5f, RIM / Math.max(along, RIM));   // a narrow face counts along its middle
        firstRow = Math.min(0.5f, RIM / Math.max(across, RIM));
        return true;
    }

    /** From its two diagonals, so that a triangle whose last corner is there twice has one. */
    private boolean hasArea() {
        Vector3f one = new Vector3f(at[6] - at[0], at[7] - at[1], at[8] - at[2]);
        return one.cross(at[9] - at[3], at[10] - at[4], at[11] - at[5]).lengthSquared() > NO_AREA;
    }

    private float way(int from, int to) {
        float x = at[to] - at[from], y = at[to + 1] - at[from + 1], z = at[to + 2] - at[from + 2];
        return (float) Math.sqrt(x * x + y * y + z * z);
    }

    private int half(int axis, float u, float v, float normal) {
        float low = at[axis] + (at[axis + 3] - at[axis]) * u, high = at[axis + 9] + (at[axis + 6] - at[axis + 9]) * u;
        return (int) Math.floor(2.0f * (low + (high - low) * v - INSIDE * normal));
    }

    /** @return false if there is no room for it */
    private boolean mark(int x, int y, int z) {
        // No corner lies farther off than LONGEST, so this is a section right by its thing and never wraps round.
        long key = section.offset(x >> 5, y >> 5, z >> 5).asLong();
        if (last == null || key != lastKey) {
            Layer known = growing.get(key);
            if (known == null) {
                if (room.left == 0 || held == MOST) {
                    last = null;
                    return false;
                }
                left -= NEW_SECTION;
                growing.put(key, known = new Layer(this));
            }
            last = known.halves;
            lastKey = key;
        }
        last[(x >> 1 & 15) + SIZE * ((z >> 1 & 15) + SIZE * (y >> 1 & 15))] |= (byte) (1 << (x & 1) + 2 * (y & 1) + 4 * (z & 1));
        return true;
    }

    private LongSet finish() {
        LongOpenHashSet other = new LongOpenHashSet(halves.keySet());
        other.addAll(growing.keySet());
        other.removeIf((long key) -> halves.containsKey(key) && growing.containsKey(key) && Arrays.equals(halves.get(key).halves, growing.get(key).halves));
        Long2ObjectOpenHashMap<Layer> old = halves;
        halves = growing;
        growing = old;
        drop(growing);
        last = null;
        works = false;
        return other;
    }

    private void drop(Long2ObjectOpenHashMap<Layer> sections) {
        sections.values().forEach(Layer::letGo);
        sections.clear();
        last = null;
    }

    /** Gives its room back, as far as nobody else still reads it. */
    void delete() {
        drop(halves);
        drop(growing);
        works = false;
    }
}
