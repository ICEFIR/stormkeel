package dev.projectneutron.neutron.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestListener;
import net.minecraft.gametest.framework.GameTestRunner;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.neoforged.fml.util.ObfuscationReflectionHelper;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Land that runs. In a chunk that does not tick nothing falls, flies, flows or is counted, and the game waits for the few chunks of a
 * test's own room only. Whatever moves further out needs {@link #land} first.
 */
public final class Awake {
    private static final long PATIENCE = TimeUnit.SECONDS.toNanos(30);
    private static final TicketType<Long> TICKET = TicketType.create("neutron_game_test", Long::compare);
    private static final int TICKS = 2;   // the distance at which everything in the chunk itself ticks

    private static long tickets;

    private Awake() {}

    /** Holds every chunk between two corners until the test ends, and returns when all of them run. No two tests share a hold. */
    public static void land(GameTestHelper helper, BlockPos from, BlockPos to) {
        ServerLevel level = helper.getLevel();
        List<ChunkPos> chunks = ChunkPos.rangeClosed(new ChunkPos(from), new ChunkPos(to)).toList();
        long ticket = tickets++;
        chunks.forEach(chunk -> level.getChunkSource().addRegionTicket(TICKET, chunk, TICKS, ticket, true));
        whenOver(helper, () -> chunks.forEach(chunk -> level.getChunkSource().removeRegionTicket(TICKET, chunk, TICKS, ticket, true)));
        until(helper, level, chunks);
    }

    public static void land(GameTestHelper helper, BlockPos around, int reach) {
        land(helper, around.offset(-reach, 0, -reach), around.offset(reach, 0, reach));
    }

    /** Returns when these chunks run, which something must hold already: entities, blocks and fluids alike. No game tick passes meanwhile. */
    public static void until(GameTestHelper helper, ServerLevel level, List<ChunkPos> chunks) {
        PersistentEntitySectionManager<?> entities = ObfuscationReflectionHelper.getPrivateValue(ServerLevel.class, level, "entityManager");
        for (ChunkPos chunk : chunks) {
            long end = System.nanoTime() + PATIENCE;   // for each one: much land on a busy machine may take longer, as long as it goes on
            level.getServer().managedBlock(() -> {   // reading entities ends in a task of the server, so its tasks must go on
                if (runs(level, chunk)) {
                    return true;
                }
                helper.assertTrue(System.nanoTime() < end, "chunk " + chunk + " does not wake up");
                level.getChunkSource().pollTask();   // a server that is behind would leave these for later
                entities.tick();   // takes in the entities that have been read; blocks and fluids wait for them
                return false;
            });
        }
    }

    public static boolean runs(ServerLevel level, ChunkPos chunk) {
        return level.isPositionEntityTicking(chunk.getWorldPosition()) && level.areEntitiesLoaded(chunk.toLong());
    }

    /** For tests that let chunks go and come back: it does not wait, and holds until the batch ends. */
    public static void hold(ServerLevel level, int x, int z, boolean on) {
        level.setChunkForced(x, z, on);
    }

    /** Once a test has ended, well or not. */
    public static void whenOver(GameTestHelper helper, Runnable then) {
        helper.testInfo.addListener(new GameTestListener() {
            @Override
            public void testStructureLoaded(GameTestInfo test) {}

            @Override
            public void testPassed(GameTestInfo test, GameTestRunner runner) {
                then.run();
            }

            @Override
            public void testFailed(GameTestInfo test, GameTestRunner runner) {
                then.run();
            }

            @Override
            public void testAddedForRerun(GameTestInfo test, GameTestInfo again, GameTestRunner runner) {}
        });
    }
}
