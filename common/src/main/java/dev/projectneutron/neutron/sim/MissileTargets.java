package dev.projectneutron.neutron.sim;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;

/**
 * Ground target blocks tracked for flying missiles. Reads only already-loaded chunks ({@code getChunkNow}); an unloaded
 * chunk or broken block is simply omitted from that tick's batch so Rust blinds the missile on schedule.
 */
final class MissileTargets {
    private record Entry(ServerLevel level, BlockPos pos) {}

    private final Int2ObjectMap<Entry> active = new Int2ObjectOpenHashMap<>();
    private int[] idScratch = new int[16];
    private int nextId = 1;

    boolean isEmpty() {
        return active.isEmpty();
    }

    int count() {
        return active.size();
    }

    void clear() {
        active.clear();
    }

    int register(ServerLevel level, BlockPos pos) {
        int id = nextId++;
        if (nextId <= 0) {
            nextId = 1;
        }
        while (active.containsKey(id)) {
            id = nextId++;
            if (nextId <= 0) {
                nextId = 1;
            }
        }
        active.put(id, new Entry(level, pos.immutable()));
        return id;
    }

    void release(int id) {
        if (id != 0) {
            active.remove(id);
        }
    }

    /** True only when the target's chunk is already loaded and the block is still present (not air). Never loads chunks. */
    static boolean isLoadedAndPresent(ServerLevel level, BlockPos pos) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(
            SectionPos.blockToSectionCoord(pos.getX()),
            SectionPos.blockToSectionCoord(pos.getZ())
        );
        return chunk != null && !chunk.getBlockState(pos).isAir();
    }

    /**
     * Emits {@code CMD_TARGET} + {@code CMD_TARGET_MOTION} in ascending id order before any looks.
     * Reuses scratch storage to avoid per-tick array allocation.
     */
    void queue(FlightCommands out) {
        int size = active.size();
        if (size == 0) {
            return;
        }
        if (idScratch.length < size) {
            idScratch = new int[Integer.highestOneBit(size) << 1];
        }
        int n = 0;
        for (int id : active.keySet()) {
            idScratch[n++] = id;
        }
        Arrays.sort(idScratch, 0, n);
        for (int i = 0; i < n; i++) {
            if (out.room() < FlightCommands.FOR_TARGET) {
                break;
            }
            int id = idScratch[i];
            Entry entry = active.get(id);
            if (entry != null && isLoadedAndPresent(entry.level, entry.pos)) {
                out.target(id, Vec3.atCenterOf(entry.pos), Vec3.ZERO);
            }
        }
    }
}
