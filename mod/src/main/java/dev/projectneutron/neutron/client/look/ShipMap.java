package dev.projectneutron.neutron.client.look;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.ReferenceLinkedOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Which cells of one ship are solid, in her own frame. It holds what was there at the last {@link #refresh} and nothing else. */
final class ShipMap {
    static final int SECTION = 16;
    /** So many points of drawn parts are worked out in one go. */
    private static final int POINTS = 2048;
    /** So many drawn parts are laid over a section in one go. */
    static final int LAYERS = 16;

    /** One chunk of a ship as it is at a refresh. */
    interface Column {
        /** The chunk itself: another one at the same place is new, even if it looks alike. */
        Object chunk();

        /** Grows whenever light may pass where it did not, or no longer. */
        long mark();

        boolean isEmpty(int sectionY);

        /** For each block of a section, at x + 16 * (z + 16 * y), which of its eight half blocks are solid: bit x + 2y + 4z. */
        void halves(int sectionY, byte[] into);
    }

    /** The lowest corner, on the border of a chunk section. */
    final BlockPos zero;
    private final BlockPos end;
    /** Two cells are so many blocks. */
    final int scale;
    final long room;
    final BlockBits bits;
    final int cells;
    final int coarse;
    private final MapCard card;
    private final DrawnPart.Room partRoom;
    private Map<Long, Column> columns = Map.of();
    private Map<Object, DrawnPart> parts = new IdentityHashMap<>();
    private List<DrawnPart> partsInTurn = List.of();
    private int nextPart;
    private boolean partsFirst;
    /** Which parts show anything in a section. */
    private final Long2ObjectOpenHashMap<Set<DrawnPart>> partsIn = new Long2ObjectOpenHashMap<>();
    /** So far drawn parts may cast: the lowest and the highest section. */
    private SectionPos partsLow = SectionPos.of(0, 0, 0);
    private SectionPos partsHigh = SectionPos.of(-1, -1, -1);
    /** The section that is read just now, what has been found in it, and the parts that have still to be laid over it. */
    private @Nullable SectionPos reading;
    private final byte[] halves = new byte[SECTION * SECTION * SECTION];
    private final List<DrawnPart.Layer> layers = new ArrayList<>();
    private boolean empty;
    private final LongOpenHashSet filled = new LongOpenHashSet();
    private final ObjectLinkedOpenHashSet<SectionPos> unread = new ObjectLinkedOpenHashSet<>();

    /** Blocks along each side of the sections that hold a box of blocks. */
    static int[] size(BlockPos low, BlockPos high) {
        BlockPos from = SectionPos.of(low).origin(), to = SectionPos.of(high).origin();
        return new int[] {to.getX() - from.getX() + SECTION, to.getY() - from.getY() + SECTION, to.getZ() - from.getZ() + SECTION};
    }

    /** Either it has all it needs, or nothing is left behind on the card. */
    ShipMap(MapCard card, DrawnPart.Room partRoom, BlockPos low, BlockPos high, int scale) {
        this.card = card;
        this.partRoom = partRoom;
        this.scale = scale;
        int[] size = size(low, high);
        zero = SectionPos.of(low).origin();
        end = zero.offset(size[0], size[1], size[2]);
        room = MapRoom.bytes(size[0], size[1], size[2], scale);
        bits = new BlockBits(Math.ceilDiv(size[0], scale), Math.ceilDiv(size[1], scale), Math.ceilDiv(size[2], scale));
        cells = card.make(bits.wide, bits.high / 2, bits.deep / 2, true);
        try {
            coarse = card.make(bits.wide / BlockBits.PIECE, bits.high / BlockBits.PIECE, bits.deep / BlockBits.PIECE, false);
        } catch (RuntimeException | OutOfMemoryError e) {
            card.drop(cells);
            throw e;
        }
    }

    boolean holds(BlockPos low, BlockPos high) {
        return BlockPos.min(low, zero).equals(zero) && high.getX() < end.getX() && high.getY() < end.getY() && high.getZ() < end.getZ();
    }

    /**
     * From now on these chunks, by their {@link ChunkPos#toLong} place, and these things are the ship. What has changed, come or gone is read again.
     *
     * @param low the lowest and {@code high} the highest block up to which things may cast; her blocks do so everywhere
     */
    void refresh(Map<Long, Column> now, List<DrawnThing> things, BlockPos low, BlockPos high) {
        refresh(things);
        limit(SectionPos.of(low), SectionPos.of(high));
        Map<Long, Column> was = columns;
        columns = now;
        was.keySet().forEach(at -> {
            if (!now.containsKey(at)) {
                again(at);
            }
        });
        now.forEach((at, column) -> {
            Column old = was.get(at);
            if (old == null || old.chunk() != column.chunk() || old.mark() != column.mark()) {
                again(at);
            }
        });
    }

    private void refresh(List<DrawnThing> things) {
        Map<Object, DrawnPart> was = parts;
        parts = new IdentityHashMap<>();
        List<DrawnPart> inTurn = new ArrayList<>();
        for (DrawnThing thing : things) {
            DrawnPart part = was.remove(thing.self());
            inTurn.add(part == null ? new DrawnPart(thing, partRoom) : part);
            parts.put(thing.self(), inTurn.getLast());
        }
        was.values().forEach(gone -> {
            List<Long> showed = List.copyOf(gone.sections());
            gone.delete();
            showed.forEach(at -> changed(gone, at));
        });
        partsInTurn = inTurn;
    }

    /** A part shows something else in a section, nothing any more, or for the first time. */
    private void changed(DrawnPart part, long section) {
        Set<DrawnPart> there = partsIn.computeIfAbsent(section, at -> new ReferenceLinkedOpenHashSet<>());
        if (part.in(section) != null) {
            there.add(part);
        } else {
            there.remove(part);
            if (there.isEmpty()) {
                partsIn.remove(section);
            }
        }
        unread.add(SectionPos.of(section));
    }

    private void limit(SectionPos low, SectionPos high) {
        if (low.equals(partsLow) && high.equals(partsHigh)) {
            return;
        }
        SectionPos lowBefore = partsLow, highBefore = partsHigh;
        partsLow = low;
        partsHigh = high;
        partsIn.keySet().forEach((long key) -> {
            SectionPos at = SectionPos.of(key);
            if (within(at, lowBefore, highBefore) != within(at, low, high)) {
                unread.add(at);
            }
        });
    }

    private static boolean within(SectionPos at, SectionPos low, SectionPos high) {
        return at.x() >= low.x() && at.y() >= low.y() && at.z() >= low.z() && at.x() <= high.x() && at.y() <= high.y() && at.z() <= high.z();
    }

    private void again(long at) {
        for (int y = zero.getY(); y < end.getY(); y += SECTION) {
            unread.add(SectionPos.of(ChunkPos.getX(at), SectionPos.blockToSectionCoord(y), ChunkPos.getZ(at)));
        }
    }

    /** Whether sections wait that have to go to the card. */
    boolean hasWork() {
        return reading != null || !unread.isEmpty();
    }

    /**
     * Does one small piece of work, never more than a fixed amount: drawn parts and sections in turns, and of the parts another one each time.
     *
     * @param sends whether anything may go to the card in this frame
     * @return false if there is nothing to do
     */
    boolean work(boolean sends, long now) {
        partsFirst = !partsFirst;
        if (partsFirst && workAtParts(now)) {
            return true;
        }
        if (sends && hasWork()) {
            read();
            return true;
        }
        return !partsFirst && workAtParts(now);
    }

    private boolean workAtParts(long now) {
        for (int i = 0; i < partsInTurn.size(); i++) {
            nextPart = (nextPart + 1) % partsInTurn.size();
            DrawnPart part = partsInTurn.get(nextPart);
            if (part.due(now)) {
                if (!part.works()) {
                    part.look(now);
                }
                if (part.works()) {
                    part.step(POINTS).forEach((long at) -> changed(part, at));
                }
                return true;
            }
        }
        return false;
    }

    /**
     * Goes on with a section, or begins the next one that waits. The parts are those of the moment it was begun: what they show is
     * never written to again, and if one of them changes meanwhile, the section waits anew.
     */
    private void read() {
        if (reading == null) {
            begin(unread.removeFirst());
            return;
        }
        for (int k = 0; k < LAYERS && !layers.isEmpty(); k++) {
            DrawnPart.Layer layer = layers.removeLast();
            for (int i = 0; i < halves.length; i++) {
                halves[i] |= layer.halves[i];
            }
            layer.letGo();
        }
        if (layers.isEmpty()) {
            send(reading);
            reading = null;
        }
    }

    private void begin(SectionPos at) {
        if (!holds(at.origin(), at.origin())) {
            return;
        }
        Column column = columns.get(ChunkPos.asLong(at.x(), at.z()));
        boolean air = column == null || column.isEmpty(at.y());
        if (within(at, partsLow, partsHigh)) {
            for (DrawnPart part : partsIn.getOrDefault(at.asLong(), Set.of())) {
                layers.add(part.in(at.asLong()).hold());
            }
        }
        empty = air && layers.isEmpty();
        if (!empty) {
            filled.add(at.asLong());
        } else if (!filled.remove(at.asLong())) {
            return;   // most of the box round a ship is air, and stays it
        }
        if (air) {
            Arrays.fill(halves, (byte) 0);
        } else {
            column.halves(at.y(), halves);
        }
        reading = at;
    }

    private void send(SectionPos at) {
        int x0 = at.minBlockX() - zero.getX(), y0 = at.minBlockY() - zero.getY(), z0 = at.minBlockZ() - zero.getZ();
        int many = SECTION / scale, x1 = x0 / scale, y1 = y0 / scale, z1 = z0 / scale;
        boolean changed = false;
        for (int y = 0; y < many; y++) {
            for (int z = 0; z < many; z++) {
                for (int x = 0; x < many; x++) {
                    changed |= bits.set(x1 + x, y1 + y, z1 + z, empty ? 0 : pair(x, y, z));
                }
            }
        }
        if (changed) {
            card.cells(cells, bits, x1, y1, z1, many);
            int piece = BlockBits.PIECE;
            card.coarse(coarse, bits, x1 / piece, y1 / piece, z1 / piece, Math.max(1, many / piece));
        }
    }

    /** Two by two by two cells. In half blocks they are one block; in anything coarser a cell is solid if any of its blocks is. */
    private int pair(int x, int y, int z) {
        if (scale == 1) {
            return halves[x + SECTION * (z + SECTION * y)] & 255;
        }
        int edge = scale / 2, solid = 0;
        for (int i = 0; i < 8; i++) {
            int x0 = x * scale + (i & 1) * edge, y0 = y * scale + (i >> 1 & 1) * edge, z0 = z * scale + (i >> 2) * edge;
            for (int k = 0; k < edge * edge * edge; k++) {
                if (halves[x0 + k % edge + SECTION * (z0 + k / edge % edge + SECTION * (y0 + k / edge / edge))] != 0) {
                    solid |= 1 << i;
                    break;
                }
            }
        }
        return solid;
    }

    void delete() {
        parts.values().forEach(DrawnPart::delete);
        layers.forEach(DrawnPart.Layer::letGo);
        layers.clear();
        card.drop(cells);
        card.drop(coarse);
    }
}
