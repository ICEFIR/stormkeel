package dev.projectneutron.neutron.client.look;

import dev.projectneutron.neutron.client.module.StillModels;
import dev.projectneutron.neutron.compat.BlocksMark;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The solid half blocks of the ships nearby on the graphics card, one map for each ship in her own frame, so that a ship that
 * turns needs no new one. A new ship is read in over several frames, and a chunk aboard is read again when its shapes change.
 */
final class ShipMaps implements AutoCloseable {
    /** So many ships cast shadows, the nearest first. */
    private static final int SHIPS = 8;
    private static final double FAR = 512.0;
    /** So long, in nanoseconds, blocks may be read in one frame. */
    private static final long READS = 400_000L;
    private static final int SECTION = 16;

    /** One ship as the shadow step needs her in this frame. */
    record Seen(int cells, int coarse, Vector3f size, Matrix4f toCells) {}

    private record Known(LevelChunk chunk, long mark) {}

    private static final Reference2IntOpenHashMap<BlockState> HALVES = new Reference2IntOpenHashMap<>();
    /** What drawn parts add in the section that is read just now. */
    private static final byte[] DRAWN = new byte[SECTION * SECTION * SECTION];

    static {
        HALVES.defaultReturnValue(-1);
    }

    /** Which of its eight half blocks a block fills and keeps the light from: bit x + 2y + 4z. Glass, bars and plants fill none. */
    static int halves(BlockState state) {
        int known = HALVES.getInt(state);
        if (known >= 0) {
            return known;
        }
        int halves = 0;
        if (state.canOcclude()) {
            for (AABB box : state.getOcclusionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).toAabbs()) {
                for (int i = 0; i < 8; i++) {
                    if (box.contains(0.25 + 0.5 * (i & 1), 0.25 + 0.5 * (i >> 1 & 1), 0.25 + 0.5 * (i >> 2))) {
                        halves |= 1 << i;
                    }
                }
            }
        }
        HALVES.put(state, halves);
        return halves;
    }

    private static final class ShipMap {
        /** The lowest corner, on the border of a chunk section. */
        final BlockPos zero;
        final BlockBits bits;
        final int cells = GL33C.glGenTextures();
        final int coarse = GL33C.glGenTextures();
        private final Long2ObjectOpenHashMap<Known> known = new Long2ObjectOpenHashMap<>();
        private int stills = StillModels.changes();
        private final ObjectLinkedOpenHashSet<SectionPos> unread = new ObjectLinkedOpenHashSet<>();

        ShipMap(BlockPos low, BlockPos high) {
            zero = SectionPos.of(low).origin();
            BlockPos end = SectionPos.of(high).origin().offset(SECTION, SECTION, SECTION);
            bits = new BlockBits(end.getX() - zero.getX(), end.getY() - zero.getY(), end.getZ() - zero.getZ());
            empty(cells, GL33C.GL_R32UI, bits.wide, bits.high / 2, bits.deep / 2, GL33C.GL_UNSIGNED_INT, 4);
            empty(coarse, GL33C.GL_R8UI, bits.wide / BlockBits.PIECE, bits.high / BlockBits.PIECE, bits.deep / BlockBits.PIECE, GL33C.GL_UNSIGNED_BYTE, 1);
            readAll();
        }

        private void readAll() {
            BlockPos.betweenClosedStream(0, 0, 0, bits.wide / SECTION - 1, bits.high / SECTION - 1, bits.deep / SECTION - 1)
                .forEach(at -> unread.add(SectionPos.of(zero).offset(at.getX(), at.getY(), at.getZ())));
        }

        private static void empty(int texture, int kind, int wide, int high, int deep, int number, int bytes) {
            GL33C.glBindTexture(GL33C.GL_TEXTURE_3D, texture);
            for (int filter : new int[] {GL33C.GL_TEXTURE_MIN_FILTER, GL33C.GL_TEXTURE_MAG_FILTER}) {
                GL33C.glTexParameteri(GL33C.GL_TEXTURE_3D, filter, GL33C.GL_NEAREST);
            }
            GL33C.glTexParameteri(GL33C.GL_TEXTURE_3D, GL33C.GL_TEXTURE_MAX_LEVEL, 0);
            ByteBuffer nothing = MemoryUtil.memCalloc(wide * high * deep * bytes);
            try {
                GL33C.glTexImage3D(GL33C.GL_TEXTURE_3D, 0, kind, wide, high, deep, 0, GL33C.GL_RED_INTEGER, number, nothing);
            } finally {
                MemoryUtil.memFree(nothing);
            }
        }

        boolean holds(BlockPos low, BlockPos high) {
            return low.getX() >= zero.getX() && low.getY() >= zero.getY() && low.getZ() >= zero.getZ()
                && high.getX() < zero.getX() + bits.wide && high.getY() < zero.getY() + bits.high && high.getZ() < zero.getZ() + bits.deep;
        }

        /** Asks for every chunk that is new or whose shapes have changed. */
        void look(LevelChunk chunk) {
            long mark = ((BlocksMark) chunk).neutron$shapesMark(), key = chunk.getPos().toLong();
            Known last = known.get(key);
            if (last != null && last.chunk == chunk && last.mark == mark) {
                return;
            }
            known.put(key, new Known(chunk, mark));
            for (int y = zero.getY(); y < zero.getY() + bits.high; y += SECTION) {
                unread.add(SectionPos.of(chunk.getPos(), SectionPos.blockToSectionCoord(y)));
            }
        }

        void read(Level level, long until, IntBuffer numbers, ByteBuffer bytes) {
            if (stills != StillModels.changes()) {
                stills = StillModels.changes();
                readAll();
            }
            while (!unread.isEmpty() && System.nanoTime() < until) {
                SectionPos at = unread.removeFirst();
                Known from = known.get(at.chunk().toLong());
                int x0 = at.minBlockX() - zero.getX(), y0 = at.minBlockY() - zero.getY(), z0 = at.minBlockZ() - zero.getZ();
                if (x0 < 0 || z0 < 0 || x0 >= bits.wide || z0 >= bits.deep) {
                    continue;
                }
                int index = from == null ? -1 : from.chunk.getSectionIndexFromSectionY(at.y());
                LevelChunkSection section = index < 0 || index >= from.chunk.getSectionsCount() ? null : from.chunk.getSection(index);
                boolean air = section == null || section.hasOnlyAir(), changed = false;
                Arrays.fill(DRAWN, (byte) 0);
                StillModels.solids(level, at, (face, normal) -> HalfFaces.mark(face, normal.x, normal.y, normal.z, DRAWN));
                for (int y = 0; y < SECTION; y++) {
                    for (int z = 0; z < SECTION; z++) {
                        for (int x = 0; x < SECTION; x++) {
                            changed |= bits.set(x0 + x, y0 + y, z0 + z, (air ? 0 : halves(section.getBlockState(x, y, z))) | DRAWN[HalfFaces.index(x, y, z)] & 255);
                        }
                    }
                }
                if (changed) {
                    send(x0, y0, z0, numbers, bytes);
                }
            }
        }

        private void send(int x0, int y0, int z0, IntBuffer numbers, ByteBuffer bytes) {
            numbers.clear();
            for (int z = z0 / 2; z < (z0 + SECTION) / 2; z++) {
                for (int y = y0 / 2; y < (y0 + SECTION) / 2; y++) {
                    numbers.put(bits.cells, x0 + bits.wide * (y + bits.high / 2 * z), SECTION);
                }
            }
            GL33C.glBindTexture(GL33C.GL_TEXTURE_3D, cells);
            GL33C.glTexSubImage3D(GL33C.GL_TEXTURE_3D, 0, x0, y0 / 2, z0 / 2, SECTION, SECTION / 2, SECTION / 2, GL33C.GL_RED_INTEGER, GL33C.GL_UNSIGNED_INT, numbers.flip());
            int piece = BlockBits.PIECE, many = SECTION / piece;
            bytes.clear();
            for (int z = z0 / piece; z < z0 / piece + many; z++) {
                for (int y = y0 / piece; y < y0 / piece + many; y++) {
                    bytes.put(bits.coarse, x0 / piece + bits.wide / piece * (y + bits.high / piece * z), many);
                }
            }
            GL33C.glBindTexture(GL33C.GL_TEXTURE_3D, coarse);
            GL33C.glTexSubImage3D(GL33C.GL_TEXTURE_3D, 0, x0 / piece, y0 / piece, z0 / piece, many, many, many, GL33C.GL_RED_INTEGER, GL33C.GL_UNSIGNED_BYTE, bytes.flip());
        }

        void delete() {
            GL33C.glDeleteTextures(cells);
            GL33C.glDeleteTextures(coarse);
        }
    }

    private final Map<UUID, ShipMap> maps = new HashMap<>();
    private final IntBuffer numbers = MemoryUtil.memAllocInt(SECTION * SECTION / 2 * SECTION / 2);
    private final ByteBuffer bytes = MemoryUtil.memAlloc(64);
    private final int widest = GL33C.glGetInteger(GL33C.GL_MAX_3D_TEXTURE_SIZE);
    private @Nullable Level level;

    /**
     * Brings the maps up to date. Binds textures of three dimensions on the active unit, and expects that pictures are read
     * from plain memory without gaps.
     *
     * @param view from the world, seen from the eye, into the camera's space
     */
    List<Seen> look(Level now, Vec3 eye, Matrix4f view) {
        if (level != now) {
            release();
            level = now;
        }
        List<SubLevelAdapter.DrawnShip> ships = new ArrayList<>(SubLevelAdapter.shipsDrawn(now));
        ships.removeIf(ship -> away(ship, eye) > FAR || tooWide(ship));
        ships.sort(Comparator.comparingDouble(ship -> away(ship, eye)));
        List<SubLevelAdapter.DrawnShip> near = ships.subList(0, Math.min(SHIPS, ships.size()));
        HashSet<UUID> wanted = new HashSet<>();
        near.forEach(ship -> wanted.add(ship.id()));
        maps.entrySet().removeIf(entry -> {
            if (wanted.contains(entry.getKey())) {
                return false;
            }
            entry.getValue().delete();
            return true;
        });
        Matrix4f back = new Matrix4f(view).invert();
        long until = System.nanoTime() + READS;
        List<Seen> seen = new ArrayList<>();
        for (SubLevelAdapter.DrawnShip ship : near) {
            ShipMap map = maps.get(ship.id());
            BlockPos[] box = StillModels.reach(now, ship.low(), ship.high());
            if (map == null || !map.holds(box[0], box[1])) {
                if (map != null) {
                    map.delete();
                }
                map = new ShipMap(box[0], box[1]);
                maps.put(ship.id(), map);
            }
            ship.chunks().forEach(map::look);
            map.read(now, until, numbers, bytes);
            seen.add(new Seen(map.cells, map.coarse, new Vector3f(map.bits.wide, map.bits.high, map.bits.deep).mul(2.0f), toCells(ship, map.zero, eye, back)));
        }
        return seen;
    }

    private static double away(SubLevelAdapter.DrawnShip ship, Vec3 eye) {
        Vec3 aboard = ship.aboard().apply(eye);
        AABB box = AABB.encapsulatingFullBlocks(ship.low(), ship.high());
        return Math.sqrt(box.distanceToSqr(aboard));
    }

    private boolean tooWide(SubLevelAdapter.DrawnShip ship) {
        BlockPos size = ship.high().subtract(ship.low());
        return Math.max(size.getX(), Math.max(size.getY(), size.getZ())) + 2 * SECTION > widest;
    }

    /** Worked out in doubles, for the plots of ships lie millions of blocks away. */
    private static Matrix4f toCells(SubLevelAdapter.DrawnShip ship, BlockPos zero, Vec3 eye, Matrix4f back) {
        Vec3 start = ship.aboard().apply(eye);
        Vec3 x = ship.aboard().apply(eye.add(1, 0, 0)).subtract(start), y = ship.aboard().apply(eye.add(0, 1, 0)).subtract(start), z = ship.aboard().apply(eye.add(0, 0, 1)).subtract(start);
        Vec3 from = start.subtract(Vec3.atLowerCornerOf(zero));
        return new Matrix4f().scaling(2.0f).mul(new Matrix4f(
            (float) x.x, (float) x.y, (float) x.z, 0.0f, (float) y.x, (float) y.y, (float) y.z, 0.0f,
            (float) z.x, (float) z.y, (float) z.z, 0.0f, (float) from.x, (float) from.y, (float) from.z, 1.0f)).mul(back);
    }

    /** Gives back the memory on the graphics card; the next look reads all ships anew. */
    void release() {
        maps.values().forEach(ShipMap::delete);
        maps.clear();
        level = null;
    }

    @Override
    public void close() {
        release();
        MemoryUtil.memFree(numbers);
        MemoryUtil.memFree(bytes);
    }
}
