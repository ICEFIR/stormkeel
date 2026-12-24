package dev.projectneutron.ships;

import dev.projectneutron.neutron.ship.EngineFault;
import dev.projectneutron.neutron.ship.EngineWorld;
import it.unimi.dsi.fastutil.longs.Long2IntLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * The ground of one dimension, as far as the engine has to know it: full solid blocks in the sections around its ships. These
 * chunks are kept loaded. A ship at the edge of what has been sent waits there by itself, so nothing has to come in time.
 */
final class ShipGround {
    /**
     * How far around a ship the engine wants to know the ground, in blocks: this much, and this many times the way of its
     * fastest block in a second. A little more than its own rule asks, for ships that are pushed.
     */
    private static final double REACH = 12;
    private static final double REACH_PER_SPEED = 0.3;
    /** The engine holds a ship at rest that has unknown ground nearer than this, in blocks. A little more than its own rule asks. */
    private static final double HELD = 6.5;
    /** Metres per second at which a ship may always move away. */
    private static final double CREEP = 2;
    /** Farther than that from every ship, it is forgotten. */
    private static final double SPARE = 32;
    /** No ship needs more than this at once. A faster one waits now and then. */
    private static final double MOST = 160;
    /** Sections compared with the level in each tick, for code that writes without telling anyone. */
    private static final int COMPARED = 4;
    /** Loaded, but nothing in it ticks for that reason alone. */
    private static final int TICKET_DISTANCE = 0;
    private static final TicketType<ChunkPos> TICKET = TicketType.create("neutron_ship_ground", (a, b) -> Long.compare(a.toLong(), b.toLong()));

    /** For land on the way that is not needed yet. It goes by itself when nobody asks for it any more. */
    private static final int AHEAD_TICKS = 60;
    private static final TicketType<ChunkPos> AHEAD = TicketType.create("neutron_ship_ahead", (a, b) -> Long.compare(a.toLong(), b.toLong()), AHEAD_TICKS);

    /** Half of the room for single cells is for changes, so that new land never holds them up. The hard cells of any section fit into the rest. */
    private static final int FOR_CHANGES = EngineWorld.MAX_PLAIN / 2;
    /** Of that half, sections that take one entry may use this much. So a ship in the air never waits for one near bedrock. */
    private static final int FOR_PLAIN_SECTIONS = 1024;
    /** Sections that are read cell by cell in a tick at most. Those of plain air cost nothing and do not count. */
    private static final int READ = 128;

    /**
     * What a section holds, one bit for each cell.
     *
     * @param solid cells that are not empty
     * @param hard  those of them that nothing breaks
     */
    private record Cells(long[] solid, long[] hard) {
        private static final long[] NONE = new long[64];
        private static final Cells NOTHING = new Cells(NONE, NONE);

        private int hardCells() {
            int count = 0;
            for (long word : hard) {
                count += Long.bitCount(word);
            }
            return count;
        }

        /** The same with another cell. Those that others share are not written to. */
        private Cells with(int cell, EngineWorld.Ground ground) {
            Cells own = this == NOTHING ? new Cells(new long[64], new long[64]) : this;
            put(own.solid, cell, ground != EngineWorld.Ground.EMPTY);
            put(own.hard, cell, ground == EngineWorld.Ground.HARD);
            return own;
        }

        private static void put(long[] bits, int cell, boolean is) {
            bits[cell >> 6] = is ? bits[cell >> 6] | 1L << cell : bits[cell >> 6] & ~(1L << cell);
        }
    }

    final ServerLevel level;
    private final EngineWorld engine;
    /** What was sent. */
    private final Long2ObjectLinkedOpenHashMap<Cells> sent = new Long2ObjectLinkedOpenHashMap<>();
    /** Sections that some ship needs and that there was no room for, those that have waited longest first, each with the room that it takes or 0. */
    private final Long2IntLinkedOpenHashMap late = new Long2IntLinkedOpenHashMap();
    private int readsLeft;
    /** Chunks that are kept loaded for this. */
    private final LongSet tickets = new LongOpenHashSet();
    /** Cells that have changed and that the engine has not been told of, the oldest first. What is there now is asked when they are told. */
    private final LongSet changed = new LongLinkedOpenHashSet();
    private final Map<BlockState, EngineWorld.Ground> known = new IdentityHashMap<>();
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
    /** Cells that the engine has taken out itself in the last tick. It must not be told that they are gone. */
    private final LongSet dug = new LongOpenHashSet();
    /** Sections around the ships, by the corners of each box, when all of them had last been sent. */
    @Nullable
    private List<Integer> complete;

    /** Chunks on the way of some ship that have been asked for lately. */
    private final LongSet asked = new LongOpenHashSet();
    private int askedTicks;
    /** For tests: chunks that a slow disk has not delivered yet. */
    @Nullable
    LongPredicate missing;

    ShipGround(ServerLevel level, EngineWorld engine) {
        this.level = level;
        this.engine = engine;
    }

    /** What a ship needs around it. */
    record Need(AABB box, double speed) {
        private AABB near() {
            return box.inflate(Math.min(MOST, REACH + REACH_PER_SPEED * speed));
        }
    }

    /** Never waits for it. */
    @Nullable
    private LevelChunk chunkNow(int x, int z) {
        return missing != null && missing.test(ChunkPos.asLong(x, z)) ? null : level.getChunkSource().getChunkNow(x, z);
    }

    /** How far a ship can go to each side until it needs land that is not loaded, and how fast it may be so close to such land. */
    static final class Room {
        /** Blocks towards +x, -x, +z and -z. Without an end if nothing is missing on its way. */
        final double[] ways = new double[4];
        /** Metres per second, whichever way. The engine wants to know more ground around a faster ship. */
        double speed;

        void clear() {
            Arrays.fill(ways, Double.POSITIVE_INFINITY);
            speed = Double.POSITIVE_INFINITY;
        }

        private void end(boolean alongX, boolean up, double blocks) {
            int way = (alongX ? 0 : 2) + (up ? 0 : 1);
            ways[way] = Math.min(ways[way], blocks);
        }
    }

    /**
     * Adds what ends the way of a ship in this direction, and asks for all the land on it. Land is missing for a side only if
     * the ship would come nearer to it: whatever leads away or along it stays free. The ship counts as large as it is when it
     * turns, so turning never brings it nearer. Height does not matter: whoever is aboard needs the land below too, however
     * high they fly.
     *
     * @param radius from the middle of the hull to its furthest corner
     * @param along  the direction, as long as the ship is fast, in metres per second
     * @param soon   how fast it is meant to get. The faster, the more land beside its way it needs, so that is asked for now
     */
    void look(AABB hull, double radius, Vec3 along, double soon, double far, Room room) {
        look(hull, radius, along, soon, far, room, true);
    }

    private void look(AABB hull, double radius, Vec3 along, double soon, double far, Room room, boolean ask) {
        double speed = along.horizontalDistance();
        double x = speed < 0.01 ? 0 : along.x / speed;
        double z = speed < 0.01 ? 0 : along.z / speed;
        Vec3 middle = hull.getCenter();
        AABB rest = new AABB(middle, middle).inflate(radius + REACH);
        AABB wide = new Need(hull, Math.max(soon, along.length())).near().minmax(rest);
        AABB way = wide.expandTowards(x * far, 0, z * far);
        for (int cz = Mth.floor(way.minZ) >> 4; cz <= Mth.floor(way.maxZ) >> 4; cz++) {
            for (int cx = Mth.floor(way.minX) >> 4; cx <= Mth.floor(way.maxX) >> 4; cx++) {
                if (reaches(wide, cx, cz, x, z, far) < 0) {
                    continue; // Beside a way that goes slantwise.
                }
                if (ask && asked.add(ChunkPos.asLong(cx, cz))) {
                    ChunkPos at = new ChunkPos(cx, cz);
                    level.getChunkSource().addRegionTicket(AHEAD, at, TICKET_DISTANCE, at);
                    if (missing != null) {
                        missing.test(at.toLong()); // The slow disk begins with it now.
                    }
                }
                if (chunkNow(cx, cz) == null) {
                    end(hull, rest, cx * 16, cz * 16, x, z, reaches(rest, cx, cz, x, z, far) >= 0, room);
                }
            }
        }
    }

    /**
     * One missing chunk.
     *
     * @param rest where no missing land may be when the ship is at rest
     * @param met  whether that comes to the chunk on the way of the ship, in the direction x, z
     */
    private void end(AABB hull, AABB rest, double chunkX, double chunkZ, double x, double z, boolean met, Room room) {
        Vec3 middle = hull.getCenter();
        boolean east = chunkX + 8 > middle.x;
        boolean south = chunkZ + 8 > middle.z;
        double hullX = apart(hull.minX, hull.maxX, chunkX);
        double hullZ = apart(hull.minZ, hull.maxZ, chunkZ);
        room.speed = Math.min(room.speed, Math.max(CREEP, (Math.max(hullX, hullZ) - HELD) / REACH_PER_SPEED));
        double restX = apart(rest.minX, rest.maxX, chunkX);
        double restZ = apart(rest.minZ, rest.maxZ, chunkZ);
        if (restX == 0 && restZ == 0) {
            if (hullX == 0 && hullZ == 0) { // Under the hull. The side counts to which its middle lies.
                boolean alongX = Math.abs(chunkX + 8 - middle.x) / hull.getXsize() > Math.abs(chunkZ + 8 - middle.z) / hull.getZsize();
                room.end(alongX, alongX ? east : south, 0);
                return;
            }
            // Nearer than it should ever be when the ship goes on.
            boolean faceX = hullX > 0 && isOutside(chunkX, chunkZ, true, east);
            boolean faceZ = hullZ > 0 && isOutside(chunkX, chunkZ, false, south);
            if (faceX || faceZ) {
                boolean alongX = faceX && (!faceZ || hullX > hullZ);
                room.end(alongX, alongX ? east : south, 0);
            }
        } else if (met) {
            // The side counts that is closed last. Along the other one the ship is beside the chunk by then.
            boolean alongX = restZ == 0 || restX > 0 && restX / Math.abs(x) > restZ / Math.abs(z);
            if (isOutside(chunkX, chunkZ, alongX, alongX ? east : south)) {
                room.end(alongX, alongX ? east : south, alongX ? restX : restZ);
            }
        }
    }

    /** Whether land is loaded beside a missing chunk, on the side where the ship is. If not, that neighbour comes first and counts itself. */
    private boolean isOutside(double chunkX, double chunkZ, boolean alongX, boolean up) {
        int towards = up ? -1 : 1;
        return chunkNow((Mth.floor(chunkX) >> 4) + (alongX ? towards : 0), (Mth.floor(chunkZ) >> 4) + (alongX ? 0 : towards)) != null;
    }

    /** Between a side of a box and a chunk, along one axis. */
    private static double apart(double min, double max, double chunk) {
        return Math.max(0, Math.max(chunk - max, min - chunk - 16));
    }

    /** After how far a box that moves this way touches a chunk, or below 0 if it never does. */
    private static double reaches(AABB box, int chunkX, int chunkZ, double x, double z, double far) {
        double[] alongX = touches(box.minX, box.maxX, chunkX * 16, x, far);
        double[] alongZ = touches(box.minZ, box.maxZ, chunkZ * 16, z, far);
        double first = Math.max(alongX[0], alongZ[0]);
        return first > Math.min(alongX[1], alongZ[1]) ? -1 : first;
    }

    /** For tests: the chunks on a line ahead, + for one that is there and - for one that is not, * if only the test says so. */
    String howItLoads(AABB box, Vec3 along) {
        StringBuilder line = new StringBuilder("chunks ahead ");
        Vec3 step = along.normalize().scale(16);
        for (int i = 0; i < 25; i++) {
            Vec3 at = box.getCenter().add(step.scale(i));
            int x = Mth.floor(at.x) >> 4;
            int z = Mth.floor(at.z) >> 4;
            line.append(chunkNow(x, z) != null ? '+' : level.getChunkSource().getChunkNow(x, z) != null ? '*' : '-');
        }
        Room room = new Room();
        room.clear();
        look(box, Math.hypot(box.getXsize(), box.getZsize()) / 2, along, 0, 400, room, false);
        return "free to +x -x +z -z " + Arrays.toString(room.ways) + " at " + room.speed + " m/s, " + line + ", tickets " + tickets.size() + ", asked " + asked.size() + ", sections sent " + sent.size() + ", all sent " + (complete != null);
    }

    /** From which distance to which a side of a moving box touches a chunk, along one axis. */
    private static double[] touches(double min, double max, double chunk, double step, double far) {
        if (step == 0) {
            return max >= chunk && min <= chunk + 16 ? new double[] {0, far} : new double[] {1, 0};
        }
        double one = (chunk - max) / step;
        double other = (chunk + 16 - min) / step;
        return new double[] {Math.max(0, Math.min(one, other)), Math.min(far, Math.max(one, other))};
    }

    /** Before each tick of the engine, after the ships of this tick are in it. */
    void tell(Collection<Need> ships) {
        dug.clear();
        if (++askedTicks > AHEAD_TICKS / 3) {
            askedTicks = 0;
            asked.clear(); // What is still on somebody's way is asked for again, before it goes.
        }
        List<Integer> around = new ArrayList<>();
        for (Need ship : ships) {
            for (AABB box : List.of(ship.near(), ship.near().inflate(SPARE))) {
                for (double side : new double[] {box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ}) {
                    around.add(Mth.floor(side) >> 4);
                }
            }
        }
        if (!around.equals(complete)) {
            complete = tellSections(ships) ? around : null; // An empty list would be the same as no ship at all.
        }
        compare();
        tellChanges();
    }

    /** Whether the engine knows all the ground that this ship needs, so that it will not wait in this tick. */
    boolean isKnown(Need ship) {
        boolean[] all = {true};
        forEach(ship.near(), section -> all[0] &= sent.containsKey(section));
        return all[0];
    }

    /** False if some are still missing, or could not be forgotten yet. */
    private boolean tellSections(Collection<Need> ships) {
        LongSet kept = new LongOpenHashSet();
        LongSet wanted = new LongOpenHashSet();
        List<long[]> missing = new ArrayList<>();
        for (Need ship : ships) {
            forEach(ship.near().inflate(SPARE), kept::add);
            forEach(ship.near(), section -> {
                if (!sent.containsKey(section) && wanted.add(section)) {
                    missing.add(new long[] {section, (long) (100 * distance(ship.box, section))});
                }
            });
        }
        readsLeft = READ;
        sendLate(wanted);
        boolean all = forget(kept);
        missing.sort((a, b) -> a[1] != b[1] ? Long.compare(a[1], b[1]) : Long.compare(a[0], b[0]));
        for (long[] section : missing) { // The nearest come first. One that takes much must not hold up those that take little.
            all &= sent.containsKey(section[0]) || send(section[0]) == Sent.YES;
        }
        return all;
    }

    /**
     * The one that has waited longest and is loaded goes before all else, while all the room is still there: any section fits
     * then. So each has its turn, however many others are sent and forgotten in the meantime.
     */
    private void sendLate(LongSet wanted) {
        late.keySet().removeIf(section -> !wanted.contains(section));
        for (LongIterator all = late.keySet().iterator(); all.hasNext();) {
            if (send(all.nextLong()) == Sent.YES) {
                all.remove();
                return;
            }
        }
    }

    private interface Sections {
        void accept(long section);
    }

    /** Only where the level can hold blocks. */
    private void forEach(AABB box, Sections to) {
        for (int y = Math.max(level.getMinSection(), Mth.floor(box.minY) >> 4); y <= Math.min(level.getMaxSection() - 1, Mth.floor(box.maxY) >> 4); y++) {
            for (int z = Mth.floor(box.minZ) >> 4; z <= Mth.floor(box.maxZ) >> 4; z++) {
                for (int x = Mth.floor(box.minX) >> 4; x <= Mth.floor(box.maxX) >> 4; x++) {
                    if (Math.abs(x) <= EngineWorld.MAX_SECTION && Math.abs(z) <= EngineWorld.MAX_SECTION) {
                        to.accept(SectionPos.asLong(x, y, z));
                    }
                }
            }
        }
    }

    private static AABB boxOf(long section) {
        int x = SectionPos.sectionToBlockCoord(SectionPos.x(section));
        int y = SectionPos.sectionToBlockCoord(SectionPos.y(section));
        int z = SectionPos.sectionToBlockCoord(SectionPos.z(section));
        return new AABB(x, y, z, x + 16, y + 16, z + 16);
    }

    private static double distance(AABB box, long section) {
        AABB there = boxOf(section);
        double x = Math.max(0, Math.max(there.minX - box.maxX, box.minX - there.maxX));
        double y = Math.max(0, Math.max(there.minY - box.maxY, box.minY - there.maxY));
        double z = Math.max(0, Math.max(there.minZ - box.maxZ, box.minZ - there.maxZ));
        return Math.sqrt(x * x + y * y + z * z);
    }

    private boolean forget(LongSet kept) {
        boolean all = true;
        LongSet chunks = new LongOpenHashSet();
        kept.forEach(section -> chunks.add(ChunkPos.asLong(SectionPos.x(section), SectionPos.z(section))));
        for (LongIterator known = sent.keySet().iterator(); known.hasNext();) {
            long section = known.nextLong();
            if (!kept.contains(section)) {
                if (engine.plainLeft() == 0) {
                    chunks.add(ChunkPos.asLong(SectionPos.x(section), SectionPos.z(section))); // Next time.
                    all = false;
                    continue;
                }
                engine.forgetSection(SectionPos.x(section), SectionPos.y(section), SectionPos.z(section));
                known.remove();
            }
        }
        for (LongIterator held = tickets.iterator(); held.hasNext();) {
            ChunkPos chunk = new ChunkPos(held.nextLong());
            if (!chunks.contains(chunk.toLong())) {
                level.getChunkSource().removeRegionTicket(TICKET, chunk, TICKET_DISTANCE, chunk);
                held.remove();
            }
        }
        return all;
    }

    private enum Sent {
        YES,
        /** Its chunk is not there yet. It has been asked for, and the ship waits when it comes that far. */
        NOT_LOADED,
        /** Too much for this tick. */
        NO_ROOM
    }

    /** All or nothing: once a section is known, a ship may touch it, so its hard cells have to be told with it. */
    private Sent send(long section) {
        int x = SectionPos.x(section);
        int y = SectionPos.y(section);
        int z = SectionPos.z(section);
        ChunkPos at = new ChunkPos(x, z);
        if (tickets.add(at.toLong())) {
            level.getChunkSource().addRegionTicket(TICKET, at, TICKET_DISTANCE, at);
        }
        LevelChunk chunk = chunkNow(x, z);
        if (chunk == null) {
            return Sent.NOT_LOADED;
        }
        int room = engine.plainLeft() - FOR_CHANGES;
        boolean air = chunk.getSection(chunk.getSectionIndexFromSectionY(y)).hasOnlyAir();
        int takes = late.get(section); // 0 if nobody knows, so that counts for nothing.
        if (room + FOR_PLAIN_SECTIONS < 1 || !air && (takes > 0 && takes > room || engine.roughLeft() == 0 || readsLeft == 0)) {
            late.putIfAbsent(section, 0);
            return Sent.NO_ROOM;
        }
        readsLeft -= air ? 0 : 1;
        Cells cells = read(chunk, section);
        int hard = cells.hardCells();
        if (hard == 4096) {
            engine.sendSection(x, y, z, EngineWorld.Ground.HARD);
        } else if (hard > 0 && hard + 1 > room) { // One for the section itself, if it is solid all over.
            late.put(section, hard + 1);
            return Sent.NO_ROOM;
        } else {
            engine.sendSection(x, y, z, cells.solid);
            // A section is soft all over. In a tick the engine takes sections before cells, so it never sees it without these.
            for (int cell = 0; cell < 4096 && hard > 0; cell++) {
                if ((cells.hard[cell >> 6] >>> cell & 1) != 0) {
                    engine.setCell(x * 16 + (cell & 15), y * 16 + (cell >> 8), z * 16 + (cell >> 4 & 15), EngineWorld.Ground.HARD);
                }
            }
        }
        sent.put(section, cells);
        return Sent.YES;
    }

    private Cells read(LevelChunk chunk, long section) {
        LevelChunkSection blocks = chunk.getSection(chunk.getSectionIndexFromSectionY(SectionPos.y(section)));
        if (blocks.hasOnlyAir()) {
            return Cells.NOTHING;
        }
        Cells cells = Cells.NOTHING;
        for (int cell = 0; cell < 4096; cell++) {
            BlockState state = blocks.getBlockState(cell & 15, cell >> 8, cell >> 4 & 15);
            if (state.isAir()) {
                continue;
            }
            pos.set(SectionPos.x(section) * 16 + (cell & 15), SectionPos.y(section) * 16 + (cell >> 8), SectionPos.z(section) * 16 + (cell >> 4 & 15));
            EngineWorld.Ground ground = groundOf(state);
            if (ground != EngineWorld.Ground.EMPTY) {
                cells = cells.with(cell, ground);
            }
        }
        return cells;
    }

    /** By the same rule as the blocks of a hull. Call with {@link #pos} set. */
    private EngineWorld.Ground groundOf(BlockState state) {
        EngineWorld.Ground ground = known.get(state);
        if (ground == null) {
            ground = !HullBlocks.isHull(state, level, pos) ? EngineWorld.Ground.EMPTY
                : state.getDestroySpeed(level, pos) < 0 ? EngineWorld.Ground.HARD : EngineWorld.Ground.SOFT;
            if (!state.getBlock().hasDynamicShape()) {
                known.put(state, ground);
            }
        }
        return ground;
    }

    /** A block of the level is another one now. */
    void changed(BlockPos at, BlockState before, BlockState now) {
        if (!sent.containsKey(SectionPos.asLong(at))) {
            return; // It will be read as it is then.
        }
        pos.set(at);
        EngineWorld.Ground ground = groundOf(now);
        if (dug.contains(at.asLong()) ? ground != EngineWorld.Ground.EMPTY : ground != groundOf(before)) {
            changed.add(at.asLong());
        }
    }

    /** What is there now counts, not what was there when it changed. What does not fit into this tick comes next time. */
    private void tellChanges() {
        for (LongIterator all = changed.iterator(); all.hasNext() && engine.plainLeft() > 0;) {
            long at = all.nextLong();
            long section = SectionPos.blockToSection(at);
            if (sent.containsKey(section)) {
                LevelChunk chunk = chunkNow(BlockPos.getX(at) >> 4, BlockPos.getZ(at) >> 4);
                if (chunk == null) {
                    continue; // Told when it is back, or never if the section is forgotten before.
                }
                pos.set(at);
                EngineWorld.Ground ground = groundOf(chunk.getBlockState(pos));
                engine.setCell(pos.getX(), pos.getY(), pos.getZ(), ground);
                note(pos, ground);
            }
            all.remove();
        }
    }

    /** Some code writes into sections without telling anyone. That is found a little later. */
    private void compare() {
        for (int i = 0; i < Math.min(COMPARED, sent.size()); i++) {
            long section = sent.firstLongKey();
            Cells before = sent.getAndMoveToLast(section);
            LevelChunk chunk = chunkNow(SectionPos.x(section), SectionPos.z(section));
            if (chunk == null) {
                continue;
            }
            Cells now = read(chunk, section);
            for (int cell = 0; cell < 4096 && before != now; cell++) {
                int word = cell >> 6;
                if (((before.solid[word] ^ now.solid[word] | before.hard[word] ^ now.hard[word]) >>> cell & 1) != 0) {
                    changed.add(BlockPos.asLong(
                        SectionPos.x(section) * 16 + (cell & 15), SectionPos.y(section) * 16 + (cell >> 8), SectionPos.z(section) * 16 + (cell >> 4 & 15)
                    ));
                }
            }
        }
    }

    private void note(BlockPos at, EngineWorld.Ground ground) {
        long section = SectionPos.asLong(at);
        sent.put(section, sent.get(section).with(cellOf(at), ground));
    }

    private static int cellOf(BlockPos at) {
        return (at.getY() & 15) << 8 | (at.getZ() & 15) << 4 | at.getX() & 15;
    }

    /** For tests: how many blocks the ships have crushed in this tick. */
    int dugNow() {
        return dug.size();
    }

    /** For tests: whether the engine has been told that nothing breaks this block. */
    boolean isHard(BlockPos at) {
        Cells cells = sent.get(SectionPos.asLong(at));
        return cells != null && (cells.hard[cellOf(at) >> 6] >>> cellOf(at) & 1) != 0;
    }

    /**
     * Right after a tick: what ships have crushed goes from the level too. It drops nothing, but what it held falls out. What
     * has become a block that nothing breaks, before the engine heard of it, stays and is told again.
     */
    void dig() throws EngineFault {
        List<BlockPos> gone = new ArrayList<>();
        engine.dug((x, y, z) -> gone.add(new BlockPos(x, y, z)));
        for (BlockPos at : gone) {
            dug.add(at.asLong());
            note(at, EngineWorld.Ground.EMPTY);
        }
        for (BlockPos at : gone) { // Taking out the one before may have changed this one.
            pos.set(at);
            if (groundOf(level.getBlockState(at)) == EngineWorld.Ground.HARD) {
                changed.add(at.asLong());
            } else {
                ShipTargets.takeOut(level, at);
            }
        }
    }

    /** Nothing is kept loaded and the engine knows nothing. */
    boolean isIdle() {
        return tickets.isEmpty() && sent.isEmpty();
    }

    /** The ships of this dimension have ended with their engine. */
    void close() {
        tickets.forEach(chunk -> level.getChunkSource().removeRegionTicket(TICKET, new ChunkPos(chunk), TICKET_DISTANCE, new ChunkPos(chunk)));
        tickets.clear();
        sent.clear();
        late.clear();
        changed.clear();
    }
}
