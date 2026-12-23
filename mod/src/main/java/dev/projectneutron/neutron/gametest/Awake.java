package dev.projectneutron.neutron.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

import java.util.Collection;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

/**
 * Land that runs. In a chunk that does not tick nothing falls, flies, flows or is counted, and the game waits for the few chunks of a
 * test's own room only. Whatever moves further out needs {@link #land} first. The runner lets go of all chunks after each batch.
 */
public final class Awake {
    private static final long PATIENCE = TimeUnit.SECONDS.toNanos(30);

    private Awake() {}

    /** Holds every chunk between two corners, and returns when all of them run. */
    public static void land(GameTestHelper helper, BlockPos from, BlockPos to) {
        ServerLevel level = helper.getLevel();
        Collection<ChunkPos> chunks = ChunkPos.rangeClosed(new ChunkPos(from), new ChunkPos(to)).toList();
        chunks.forEach(chunk -> hold(level, chunk.x, chunk.z, true));
        until(helper, level, chunks);
    }

    public static void land(GameTestHelper helper, BlockPos around, int reach) {
        land(helper, around.offset(-reach, 0, -reach), around.offset(reach, 0, reach));
    }

    /** Returns when these chunks run, which something must hold already. No game tick passes meanwhile. */
    public static void until(GameTestHelper helper, ServerLevel level, Collection<ChunkPos> chunks) {
        long end = System.nanoTime() + PATIENCE;
        for (ChunkPos chunk : chunks) {
            while (!level.isPositionEntityTicking(chunk.getWorldPosition())) {
                helper.assertTrue(System.nanoTime() < end, "chunk " + chunk + " does not wake up");
                if (!level.getChunkSource().pollTask()) {
                    LockSupport.parkNanos(100_000);   // others load it
                }
            }
        }
    }

    /** For tests that let chunks go and come back: it does not wait. */
    public static void hold(ServerLevel level, int x, int z, boolean on) {
        level.setChunkForced(x, z, on);
    }
}
