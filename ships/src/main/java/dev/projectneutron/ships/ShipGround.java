package dev.projectneutron.ships;

import dev.projectneutron.neutron.ship.EngineFault;
import dev.projectneutron.neutron.ship.EngineWorld;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongIterator;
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

    private static final long[] NOTHING = new long[0];

    private final ServerLevel level;
    private final EngineWorld engine;
    /** What was sent: one bit for each cell that is not empty, or no words if all are empty. */
    private final Long2ObjectLinkedOpenHashMap<long[]> sent = new Long2ObjectLinkedOpenHashMap<>();
    /** Chunks that are kept loaded for this. */
    private final LongSet tickets = new LongOpenHashSet();
    /** Cells that have changed since the last tick, and what is there now is asked when they are told. */
    private final LongSet changed = new LongOpenHashSet();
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

    /**
     * How far a ship can go this way until it needs land that is not loaded, at most the given distance. All the land on that
     * way is asked for. Height does not matter: whoever is aboard needs the land below too, however high they fly.
     *
     * @param along the velocity, in metres per second
     * @param soon  how fast it is meant to get. The faster, the more land beside its way it needs, so that is asked for now
     */
    double freeWay(AABB box, Vec3 along, double soon, double far) {
        return freeWay(box, along, soon, far, true);
    }

    private double freeWay(AABB box, Vec3 along, double soon, double far, boolean ask) {
        double speed = along.horizontalDistance();
        double x = speed < 0.01 ? 0 : along.x / speed;
        double z = speed < 0.01 ? 0 : along.z / speed;
        AABB near = new Need(box, along.length()).near();
        AABB wide = new Need(box, Math.max(soon, along.length())).near();
        AABB way = wide.expandTowards(x * far, 0, z * far);
        double free = far;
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
                double first = reaches(near, cx, cz, x, z, far);
                if (first >= 0 && first < free && chunkNow(cx, cz) == null) {
                    free = first;
                }
            }
        }
        return free;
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
        return "free way " + freeWay(box, along, 0, 400, false) + " of 400, " + line + ", tickets " + tickets.size() + ", asked " + asked.size() + ", sections sent " + sent.size() + ", all sent " + (complete != null);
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
        boolean all = forget(kept);
        missing.sort((a, b) -> a[1] != b[1] ? Long.compare(a[1], b[1]) : Long.compare(a[0], b[0]));
        for (long[] section : missing) {
            // Half of the room is for changes.
            all &= engine.roughLeft() > 0 && engine.plainLeft() > EngineWorld.MAX_PLAIN / 2 && send(section[0]);
        }
        return all;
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

    /** False if its chunk is not there yet. Then it is asked for, and the ship waits when it comes that far. */
    private boolean send(long section) {
        int x = SectionPos.x(section);
        int y = SectionPos.y(section);
        int z = SectionPos.z(section);
        ChunkPos at = new ChunkPos(x, z);
        if (tickets.add(at.toLong())) {
            level.getChunkSource().addRegionTicket(TICKET, at, TICKET_DISTANCE, at);
        }
        LevelChunk chunk = chunkNow(x, z);
        if (chunk == null) {
            return false;
        }
        LongArrayList hard = new LongArrayList();
        long[] bits = read(chunk, section, hard);
        sent.put(section, bits);
        if (bits == NOTHING) {
            engine.sendSection(x, y, z, EngineWorld.Ground.EMPTY);
        } else if (hard.size() == 4096) {
            engine.sendSection(x, y, z, EngineWorld.Ground.HARD);
        } else {
            engine.sendSection(x, y, z, bits);
            changed.addAll(hard); // A section is soft all over. These follow one by one.
        }
        return true;
    }

    /** One bit for each cell that is not empty. */
    private long[] read(LevelChunk chunk, long section, LongArrayList hard) {
        LevelChunkSection blocks = chunk.getSection(chunk.getSectionIndexFromSectionY(SectionPos.y(section)));
        if (blocks.hasOnlyAir()) {
            return NOTHING;
        }
        long[] bits = new long[64];
        long any = 0;
        for (int cell = 0; cell < 4096; cell++) {
            BlockState state = blocks.getBlockState(cell & 15, cell >> 8, cell >> 4 & 15);
            if (state.isAir()) {
                continue;
            }
            pos.set(SectionPos.x(section) * 16 + (cell & 15), SectionPos.y(section) * 16 + (cell >> 8), SectionPos.z(section) * 16 + (cell >> 4 & 15));
            EngineWorld.Ground ground = groundOf(state);
            if (ground != EngineWorld.Ground.EMPTY) {
                bits[cell >> 6] |= 1L << cell;
                any = 1;
                if (ground == EngineWorld.Ground.HARD) {
                    hard.add(pos.asLong());
                }
            }
        }
        return any == 0 ? NOTHING : bits;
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
            LevelChunk chunk = chunkNow(BlockPos.getX(at) >> 4, BlockPos.getZ(at) >> 4);
            if (chunk != null && sent.containsKey(section)) {
                pos.set(at);
                EngineWorld.Ground ground = groundOf(chunk.getBlockState(pos));
                engine.setCell(pos.getX(), pos.getY(), pos.getZ(), ground);
                note(section, pos, ground != EngineWorld.Ground.EMPTY);
            }
            all.remove();
        }
    }

    /** Some code writes into sections without telling anyone. That is found a little later. */
    private void compare() {
        for (int i = 0; i < Math.min(COMPARED, sent.size()); i++) {
            long section = sent.firstLongKey();
            long[] before = sent.getAndMoveToLast(section);
            LevelChunk chunk = chunkNow(SectionPos.x(section), SectionPos.z(section));
            if (chunk == null) {
                continue;
            }
            long[] now = read(chunk, section, new LongArrayList());
            for (int cell = 0; cell < 4096 && before != now; cell++) {
                if (isSet(before, cell) != isSet(now, cell)) {
                    changed.add(BlockPos.asLong(
                        SectionPos.x(section) * 16 + (cell & 15), SectionPos.y(section) * 16 + (cell >> 8), SectionPos.z(section) * 16 + (cell >> 4 & 15)
                    ));
                }
            }
        }
    }

    private static boolean isSet(long[] bits, int cell) {
        return bits != NOTHING && (bits[cell >> 6] >>> cell & 1) != 0;
    }

    private void note(long section, BlockPos at, boolean solid) {
        long[] bits = sent.get(section);
        if (bits == NOTHING) {
            if (!solid) {
                return;
            }
            bits = new long[64];
            sent.put(section, bits);
        }
        int cell = (at.getY() & 15) << 8 | (at.getZ() & 15) << 4 | at.getX() & 15;
        bits[cell >> 6] = solid ? bits[cell >> 6] | 1L << cell : bits[cell >> 6] & ~(1L << cell);
    }

    /** Right after a tick: what ships have crushed goes from the level too. It drops nothing, but what it held falls out. */
    void dig() throws EngineFault {
        List<BlockPos> gone = new ArrayList<>();
        engine.dug((x, y, z) -> gone.add(new BlockPos(x, y, z)));
        for (BlockPos at : gone) {
            dug.add(at.asLong());
            note(SectionPos.asLong(at), at, false);
        }
        gone.forEach(at -> ShipTargets.takeOut(level, at));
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
        changed.clear();
    }
}
