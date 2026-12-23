package dev.projectneutron.neutron.ship;

import dev.projectneutron.neutron.ship.EngineWorld.Blocks;
import dev.projectneutron.neutron.ship.EngineWorld.Edits;
import dev.projectneutron.neutron.ship.EngineWorld.Hull;
import dev.projectneutron.neutron.ship.EngineWorld.Material;
import dev.projectneutron.neutron.ship.Slipway.Launch;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ships whose hulls are built beside the tick. */
class SlipwayTest {
    private static final List<Material> MATERIALS = List.of(new Material(11, 700, 5e5), new Material(-12, 7800, 5e6));
    private static final Vector3d NONE = new Vector3d();

    private static Blocks box(int length, int height, int width) {
        Blocks blocks = new Blocks(length * height * width);
        for (int i = 0; i < length * height * width; i++) {
            blocks.add(i % length, i / length % height, i / (length * height), i % 7 == 0 ? 2 : 1);
        }
        return blocks;
    }

    private static void join(EngineWorld world, long id, Hull hull) throws EngineFault {
        world.join(id, hull, new Vector3d(9 * id, 100, 0), new Quaterniond(), NONE, NONE);
    }

    /** Every hull has joined a world or was given back. */
    @AfterEach
    void nothingIsForgotten() {
        assertEquals(0, Hull.waiting());
    }

    @Test
    void theTickOfJoiningComesFromSizesAlone() {
        try (Slipway slipway = new Slipway()) {
            assertEquals(11, slipway.lay(MATERIALS, box(2, 2, 2), 10).due(), "never the same tick");
            assertEquals(12, slipway.lay(MATERIALS, box(120, 40, 48), 10).due(), "230,400 blocks take more than a tick");
            assertEquals(13, slipway.lay(MATERIALS, box(2, 2, 2), 11).due(), "behind the large one, which has a tick to itself");
            Launch off = slipway.lay(MATERIALS, box(100, 50, 100), 12);
            assertEquals(15, off.due());
            off.callOff();
            assertEquals(16, slipway.lay(MATERIALS, box(2, 2, 2), 12).due(), "calling off moves nobody");
            assertEquals(1001, slipway.lay(MATERIALS, box(2, 2, 2), 1000).due(), "idle time is not saved up");
        }
    }

    @Test
    void manyAtOnceQueueInTheirOrder() {
        try (Slipway slipway = new Slipway()) {
            List<Long> small = IntStream.range(0, 10).mapToObj(i -> slipway.lay(MATERIALS, box(3, 3, 3), 5).due()).toList();
            assertEquals(List.of(6L, 6L, 6L, 6L, 7L, 7L, 7L, 7L, 8L, 8L), small);
            List<Long> two = IntStream.range(0, 2).mapToObj(i -> slipway.lay(MATERIALS, box(120, 40, 48), 100).due()).toList();
            assertEquals(List.of(102L, 103L), two);
            List<Long> ten = IntStream.range(0, 10).mapToObj(i -> slipway.lay(MATERIALS, box(120, 40, 48), 200).due()).toList();
            // Time that was booked for blocks but not used, as small ones took up the ticks, brings no two large ones together.
            IntStream.range(0, 16).forEach(i -> slipway.lay(MATERIALS, box(1, 1, 1), 300));
            List<Long> after = IntStream.range(0, 4).mapToObj(i -> slipway.lay(MATERIALS, box(100, 40, 50), 300).due()).toList();
            assertEquals(List.of(305L, 306L, 307L, 308L), after);
            assertEquals(List.of(202L, 203L, 204L, 205L, 206L, 207L, 209L, 210L, 211L, 212L), ten);
        }
    }

    /** What a world with six ships looks like after each tick. They are laid down two at a time, while others fly. */
    private static List<List<byte[]>> fly(int threads, boolean late) throws Exception {
        ExecutorService builder = Executors.newSingleThreadExecutor();
        List<List<byte[]>> all = new ArrayList<>();
        try (Slipway slipway = new Slipway(builder); EngineWorld world = EngineWorld.open(threads, 0, 0, true)) {
            world.grant(1000, 1100);
            Map<Long, Launch> launches = new LinkedHashMap<>();
            for (long tick = 1; tick <= 60; tick++) {
                CountDownLatch slow = new CountDownLatch(1);
                if (tick % 10 == 1 && tick < 30) {
                    if (late) {
                        builder.execute(() -> {
                            try {
                                slow.await();
                            } catch (InterruptedException e) {
                                throw new IllegalStateException(e);
                            }
                        });
                    }
                    for (long id = tick / 10 * 2 + 1; id <= tick / 10 * 2 + 2; id++) {
                        launches.put(id, slipway.lay(MATERIALS, box(8 + (int) id, 3, 4), tick));
                    }
                    if (late) {
                        // Let go only once the tick in which they join waits already.
                        Thread main = Thread.currentThread();
                        new Thread(() -> {
                            while (main.getState() != Thread.State.WAITING) {
                                Thread.onSpinWait();
                            }
                            slow.countDown();
                        }).start();
                    } else {
                        builder.submit(() -> {}).get();
                    }
                }
                for (long id : List.copyOf(launches.keySet())) {
                    if (launches.get(id).due() <= tick) {
                        join(world, id, launches.remove(id).take(tick));
                    }
                }
                if (tick > 5) {
                    world.steer(1, new Vector3d(30, 0, 0), new Quaterniond(), 20, 1, 1);
                }
                world.tick();
                all.add(world.records().stream().map(EngineWorld.Stored::record).toList());
            }
            assertTrue(late ? slipway.waits() >= 3 : slipway.waits() == 0, "waited " + slipway.waits());
            assertEquals(late, slipway.waitedNanos() > 0);
        }
        return all;
    }

    @Test
    void neitherASlowBuilderNorTheThreadsOfTheEngineChangeAnything() throws Exception {
        List<List<byte[]>> quick = fly(1, false);
        for (int threads : new int[] {1, 2, 8}) {
            for (boolean late : new boolean[] {false, true}) {
                List<List<byte[]>> other = fly(threads, late);
                for (int tick = 0; tick < quick.size(); tick++) {
                    assertEquals(quick.get(tick).size(), other.get(tick).size(), "ships in tick " + tick);
                    for (int ship = 0; ship < quick.get(tick).size(); ship++) {
                        assertTrue(Arrays.equals(quick.get(tick).get(ship), other.get(tick).get(ship)), threads + " threads, late " + late + ", tick " + tick);
                    }
                }
            }
        }
    }

    /** Shot and built between being laid down and joining. The ship has it all before it first moves, and flies like one that was built so. */
    @Test
    void whatChangesMeanwhileIsInTheShipWhenItJoins() throws Exception {
        try (Slipway slipway = new Slipway(); EngineWorld world = EngineWorld.open(1, 0, 0, false); EngineWorld twin = EngineWorld.open(1, 0, 0, false)) {
            Launch launch = slipway.lay(MATERIALS, box(12, 4, 5), 1);
            join(world, 1, launch.take(launch.due()));
            world.damage(1, new Edits().set(3, 3, 2, 0).set(4, 3, 2, 0));
            world.edit(1, new Edits().set(3, 3, 2, 2).set(11, 3, 4, 2));
            Blocks after = new Blocks();
            for (int i = 0; i < 12 * 4 * 5; i++) {
                int x = i % 12;
                int y = i / 12 % 4;
                int z = i / 48;
                if (x != 4 || y != 3 || z != 2) {
                    after.add(x, y, z, x == 3 && y == 3 && z == 2 || x == 11 && y == 3 && z == 4 || i % 7 == 0 ? 2 : 1);
                }
            }
            join(twin, 1, Hull.build(MATERIALS, after));
            EngineWorld.Ships ships = world.tick();
            assertEquals(List.of(), ships.refused());
            EngineWorld.State ship = ships.state(0);
            EngineWorld.State built = twin.tick().state(0);
            assertEquals(239, ship.blocks());
            assertEquals(built.mass(), ship.mass());
            assertEquals(built.centre(), ship.centre());
            assertEquals(0, built.position().distance(ship.position()), 1e-9);
        }
    }

    @Test
    void aRefusedHullComesWithItsReasonAndTheWorldGoesOn() throws Exception {
        try (Slipway slipway = new Slipway(); EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
            Launch empty = slipway.lay(MATERIALS, new Blocks(), 1);
            Launch pieces = slipway.lay(MATERIALS, box(3, 3, 3).add(9, 9, 9, 1), 1);
            Launch good = slipway.lay(MATERIALS, box(3, 3, 3), 1);
            assertTrue(assertThrows(IllegalArgumentException.class, () -> empty.take(2)).getMessage().contains("no blocks"));
            assertTrue(assertThrows(IllegalArgumentException.class, () -> pieces.take(2)).getMessage().contains("more than one piece"));
            assertThrows(IllegalStateException.class, () -> good.take(1), "too early");
            Hull hull = good.take(2);
            assertEquals(27, hull.made().blocks());
            assertThrows(IllegalStateException.class, () -> good.take(2), "taken already");
            join(world, 1, hull);
            assertThrows(IllegalStateException.class, () -> join(world, 2, hull), "joined already");
            hull.close();
            Hull second = Hull.build(MATERIALS, box(3, 3, 3));
            assertThrows(IllegalArgumentException.class, () -> join(world, 1, second), "the id is taken");
            assertEquals(1, world.tick().count());
        }
    }

    @Test
    void aLaunchCanBeCalledOffAtAnyTime() throws Exception {
        ExecutorService builder = Executors.newSingleThreadExecutor();
        try (Slipway slipway = new Slipway(builder)) {
            CountDownLatch slow = new CountDownLatch(1);
            builder.execute(() -> {
                try {
                    slow.await();
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            });
            Launch before = slipway.lay(MATERIALS, box(9, 9, 9), 1);
            before.callOff();
            slow.countDown();
            Launch ready = slipway.lay(MATERIALS, box(9, 9, 9), 1);
            builder.submit(() -> {}).get();
            assertEquals(1, Hull.waiting(), "only the one that was not called off");
            ready.callOff();
            ready.callOff();
            assertThrows(IllegalStateException.class, () -> ready.take(9));
            // While it is being built: whoever comes first, nothing is left.
            for (int i = 0; i < 50; i++) {
                Launch during = slipway.lay(MATERIALS, box(40, 20, 20), 2);
                Thread.sleep(0, i * 10_000);
                during.callOff();
            }
            builder.submit(() -> {}).get();
            assertEquals(0, Hull.waiting());
        }
    }

    /** As many as may be laid down, with a builder that has done all or only a part when the first are taken. */
    private static List<String> crowd(int builtFirst) throws Exception {
        ExecutorService builder = Executors.newSingleThreadExecutor();
        List<String> all = new ArrayList<>();
        try (Slipway slipway = new Slipway(builder)) {
            List<Launch> laid = new ArrayList<>();
            CountDownLatch slow = new CountDownLatch(1);
            for (int i = 0; i < Slipway.MOST_LAID + 3; i++) {
                if (i == builtFirst) {
                    builder.execute(() -> {
                        try {
                            slow.await();
                        } catch (InterruptedException e) {
                            throw new IllegalStateException(e);
                        }
                    });
                }
                if (i == Slipway.MOST_LAID) {
                    if (builtFirst > i) {
                        builder.submit(() -> {}).get(); // All are built.
                    }
                    assertThrows(IllegalArgumentException.class, () -> slipway.lay(MATERIALS, box(1, 1, 1), 1));
                    // Room comes from what the server does, and at once: built or not does not matter.
                    laid.removeLast().callOff();
                    laid.removeFirst().take(2).close();
                    all.add("first taken");
                }
                if (i < Slipway.MOST_LAID + 2) {
                    laid.add(slipway.lay(MATERIALS, box(1 + i % 3, 1, 1), 1));
                } else {
                    assertThrows(IllegalArgumentException.class, () -> slipway.lay(MATERIALS, box(1, 1, 1), 1));
                }
            }
            slow.countDown();
            // Small ones that are built at once need no place that a waiting one could take from them.
            Hull.build(MATERIALS, box(1, 1, 1)).close();
            for (Launch launch : laid) {
                try (Hull hull = launch.take(launch.due())) {
                    all.add(launch.due() + ": " + hull.made());
                }
            }
        }
        return all;
    }

    @Test
    void howManyMayWaitDoesNotDependOnTheBuilder() throws Exception {
        List<String> quick = crowd(Integer.MAX_VALUE);
        assertEquals(Slipway.MOST_LAID + 1, quick.size());
        assertEquals(quick, crowd(5));
        assertEquals(quick, crowd(Slipway.MOST_LAID - 1));
    }

    /** As when the server stops: some are ready, one is being built, the rest waits. */
    @Test
    void closingLeavesNothingBehind() throws Exception {
        for (int i = 0; i < 10; i++) {
            Slipway slipway = new Slipway();
            for (int ship = 0; ship < 8; ship++) {
                slipway.lay(MATERIALS, box(60, 20, 20), 1);
            }
            Thread.sleep(i);
            slipway.close();
            slipway.close();
            assertEquals(0, Hull.waiting());
            assertThrows(IllegalStateException.class, () -> slipway.lay(MATERIALS, box(1, 1, 1), 2));
        }
    }
}
