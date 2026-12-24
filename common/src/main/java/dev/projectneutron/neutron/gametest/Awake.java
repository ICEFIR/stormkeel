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
import net.minecraft.world.phys.AABB;
import net.neoforged.fml.util.ObfuscationReflectionHelper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * Land that runs. In a chunk that does not tick nothing falls, flies, flows or is counted, much is not found and a ship is put away. All land within
 * {@link #AROUND} blocks of a test's room runs from its start to its end. Whatever goes further out needs {@link #land} first, and a test that needs
 * sleeping land goes far away.
 */
public final class Awake {
    private static final long PATIENCE = TimeUnit.SECONDS.toNanos(30);
    private static final TicketType<Long> TICKET = TicketType.create("neutron_game_test", Long::compare);
    private static final int TICKS = 2;   // the distance at which everything in the chunk itself ticks

    /** So many blocks round the room of every test run by themselves. */
    public static final int AROUND = 64;

    private static long tickets;
    /** What is held now, by ticket, and how to let go of it. */
    private static final Map<Long, Runnable> HELD = new HashMap<>();

    private Awake() {}

    /** Holds every chunk between two corners until the test ends, and returns when all of them run. No two tests share a hold. */
    public static void land(GameTestHelper helper, BlockPos from, BlockPos to) {
        land(helper, helper.getLevel(), from, to);
    }

    /** The same in another dimension. */
    public static void land(GameTestHelper helper, ServerLevel level, BlockPos from, BlockPos to) {
        until(helper, level, held(helper.testInfo, level, from, to));
    }

    private static List<ChunkPos> held(GameTestInfo test, ServerLevel level, BlockPos from, BlockPos to) {
        List<ChunkPos> chunks = ChunkPos.rangeClosed(new ChunkPos(from), new ChunkPos(to)).toList();
        long ticket = tickets++;
        chunks.forEach(chunk -> level.getChunkSource().addRegionTicket(TICKET, chunk, TICKS, ticket, true));
        HELD.put(ticket, () -> chunks.forEach(chunk -> level.getChunkSource().removeRegionTicket(TICKET, chunk, TICKS, ticket, true)));
        whenOver(test, () -> {
            if (HELD.remove(ticket) instanceof Runnable release) {
                release.run();
            }
        });
        return chunks;
    }

    /** All tests have been stopped, and none of them will say so. */
    public static void letGo() {
        HELD.values().forEach(Runnable::run);
        HELD.clear();
    }

    /** For every test as its room is made. @return whether all land around it runs by now */
    public static BooleanSupplier around(GameTestInfo test) {
        AABB land = landOf(test);
        List<ChunkPos> chunks = held(test, test.getLevel(), BlockPos.containing(land.getMinPosition()), BlockPos.containing(land.getMaxPosition()));
        return () -> chunks.stream().allMatch(chunk -> runs(test.getLevel(), chunk));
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

    private static AABB landOf(GameTestInfo test) {
        return test.getStructureBounds().inflate(AROUND, 0, AROUND);
    }

    /** The first thing in a test of each mod: all that {@link #around} promises runs, though nobody asked for it. */
    public static void mustRunAround(GameTestHelper helper) {
        AABB land = landOf(helper.testInfo);
        List<ChunkPos> asleep = ChunkPos.rangeClosed(new ChunkPos(BlockPos.containing(land.getMinPosition())), new ChunkPos(BlockPos.containing(land.getMaxPosition()))).filter(chunk -> !runs(helper.getLevel(), chunk)).toList();
        helper.assertTrue(asleep.isEmpty(), "land beside a test does not run: " + asleep);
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
        whenOver(helper.testInfo, then);
    }

    private static void whenOver(GameTestInfo test, Runnable then) {
        test.addListener(new GameTestListener() {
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
