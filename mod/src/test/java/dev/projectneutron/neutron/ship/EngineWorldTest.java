package dev.projectneutron.neutron.ship;

import dev.projectneutron.neutron.ship.EngineWorld.Blocks;
import dev.projectneutron.neutron.ship.EngineWorld.Inserted;
import dev.projectneutron.neutron.ship.EngineWorld.Material;
import dev.projectneutron.neutron.ship.EngineWorld.State;
import dev.projectneutron.neutron.sim.NativeSimLoader;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.lang.management.ManagementFactory;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Our ship engine through the Java class. What the engine itself does is tested in Rust. */
class EngineWorldTest {
    private static final List<Material> MATERIALS = List.of(new Material(11, 700, 5e5), new Material(-12, 7800, 5e6));
    private static final Vector3dc NONE = new Vector3d();
    private static final Quaterniond LEVEL = new Quaterniond();

    private static Blocks deck(int length, int width) {
        Blocks blocks = new Blocks();
        for (int x = 0; x < length; x++) {
            for (int z = 0; z < width; z++) {
                blocks.add(x, 0, z, 1).add(x, 1, z, x == 0 ? 2 : 1);
            }
        }
        return blocks;
    }

    /** Copies of all ships after one more tick. */
    private static List<State> next(EngineWorld world) throws EngineFault {
        EngineWorld.Ships ships = world.tick();
        List<State> states = new ArrayList<>();
        for (int i = 0; i < ships.count(); i++) {
            states.add(ships.state(i));
        }
        return states;
    }

    private static Inserted launch(EngineWorld world, long id, Vector3dc at) throws EngineFault {
        return world.insert(id, MATERIALS, deck(12, 5), at, LEVEL, NONE, NONE);
    }

    @Test
    void theFirstShipFliesTurnsAndHoldsItsHeight() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1)) {
            Vector3d start = new Vector3d(100, 200, -50);
            assertEquals(120, launch(world, 7, start).blocks());
            Quaterniond course = new Quaterniond().rotateY(Math.PI / 2);
            State ship = null;
            for (int tick = 1; tick <= 400; tick++) {
                world.steer(7, new Vector3d(0, 0, -10), course, 5, 0.5, 1);
                List<State> all = next(world);
                assertEquals(1, all.size());
                assertEquals(tick, world.engineTick());
                ship = all.getFirst();
            }
            assertEquals(7, ship.id());
            assertEquals(120, ship.blocks());
            assertEquals(115 * 700 + 5 * 7800, ship.mass(), 1e-6);
            // The heavy row at the bow pulls the centre of mass forward.
            assertTrue(ship.centre().x() > 0.5 && ship.centre().x() < 6, ship::toString);
            assertEquals(2.5, ship.centre().z(), 1e-9);
            assertEquals(-10, ship.velocity().z(), 0.5);
            // The bow points along -z now, and the middle of the ship has kept its height.
            Vector3d bow = ship.attitude().transform(new Vector3d(1, 0, 0));
            assertEquals(-1, bow.z, 0.01);
            Vector3d middle = ship.attitude().transform(new Vector3d(ship.centre())).add(ship.position());
            assertEquals(200 + ship.centre().y(), middle.y, 0.01);
            assertTrue(middle.z < -50 - 150, ship::toString);
        }
    }

    @Test
    void pushesAndFallingAreWhatTheySay() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(2)) {
            launch(world, 2, new Vector3d(0, 100, 0));
            launch(world, 1, new Vector3d(0, 300, 0));
            List<State> before = next(world);
            assertEquals(List.of(1L, 2L), before.stream().map(State::id).toList());
            assertEquals(-9.81 / 20, before.getFirst().velocity().y(), 1e-3);
            State ship = before.get(1);
            world.push(2, ship.centre(), new Vector3d(3 * ship.mass(), 0, 0));
            List<State> after = next(world);
            assertEquals(3, after.get(1).velocity().x(), 0.01);
            assertEquals(0, after.getFirst().velocity().x());
            world.push(2, ship.centre(), new Vector3d(ship.mass(), 0, 0));
            world.steer(1, NONE, LEVEL, 1, 1, 1);
            world.remove(2);
            assertEquals(List.of(1L), next(world).stream().map(State::id).toList());
        }
    }

    @Test
    void whatWasReadPutsAShipBack() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1); EngineWorld again = EngineWorld.open(1)) {
            Inserted first = launch(world, 3, new Vector3d(0, 100, 0));
            Quaterniond course = new Quaterniond().rotateY(1);
            State ship = null;
            for (int i = 0; i < 20; i++) {
                world.steer(3, new Vector3d(8, 1, 0), course, 5, 0.5, 1);
                ship = next(world).getFirst();
            }
            Inserted second = again.insert(3, MATERIALS, deck(12, 5), ship.position(), ship.attitude(), ship.velocity(), ship.spin());
            assertEquals(first, second);
            State there = null;
            for (int i = 0; i < 20; i++) {
                world.steer(3, new Vector3d(8, 1, 0), course, 5, 0.5, 1);
                again.steer(3, new Vector3d(8, 1, 0), course, 5, 0.5, 1);
                ship = next(world).getFirst();
                there = next(again).getFirst();
            }
            assertEquals(0, ship.position().distance(there.position()), 1e-9);

            List<EngineWorld.Stored> stored = world.records();
            assertEquals(1, stored.size());
            assertEquals(3, stored.getFirst().id());
            ByteBuffer record = ByteBuffer.wrap(stored.getFirst().record()).order(ByteOrder.LITTLE_ENDIAN);
            assertEquals(200, record.capacity());
            // Version, then after the box: id, loads, blocks, fingerprint, tick; at the end, that it has moved.
            assertEquals(1, record.getInt(196));
            assertEquals(5, record.getInt(0));
            assertEquals(3, record.getLong(28));
            assertEquals(first.blocks(), record.getLong(44));
            assertEquals(first.fingerprint(), record.getLong(52));
            assertEquals(40, record.getLong(60));
        }
    }

    private static void refused(Executable call) {
        assertTrue(assertThrows(IllegalArgumentException.class, call).getMessage().length() > 10);
    }

    @Test
    void mistakesAreRefusedWithAReasonAndChangeNothing() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1); EngineWorld twin = EngineWorld.open(1)) {
            launch(world, 1, NONE);
            launch(twin, 1, NONE);
            Vector3d nan = new Vector3d(0, Double.NaN, 0);
            refused(() -> launch(world, 1, NONE));
            refused(() -> launch(world, -1, NONE));
            refused(() -> launch(world, 2, nan));
            refused(() -> launch(world, 2, new Vector3d(1e9, 0, 0)));
            refused(() -> world.insert(2, MATERIALS, new Blocks(), NONE, LEVEL, NONE, NONE));
            refused(() -> world.insert(2, MATERIALS, deck(3, 3).add(0, 0, 0, 1), NONE, LEVEL, NONE, NONE));
            refused(() -> world.insert(2, MATERIALS, deck(3, 3).add(9, 9, 9, 1), NONE, LEVEL, NONE, NONE));
            refused(() -> world.insert(2, MATERIALS, deck(3, 3).add(3, 0, 0, 3), NONE, LEVEL, NONE, NONE));
            refused(() -> world.insert(2, MATERIALS, deck(3, 3), NONE, new Quaterniond(0, 0, 0, 2), NONE, NONE));
            for (Material bad : List.of(
                new Material(1, 0, 1), new Material(1, -1, 1), new Material(1, Integer.MIN_VALUE, 1), new Material(1, 1, 0), new Material(1, 1, -1),
                new Material(1, 1, Double.NaN), new Material(1, 1, Double.POSITIVE_INFINITY)
            )) {
                refused(() -> world.insert(2, List.of(bad), new Blocks().add(0, 0, 0, 1), NONE, LEVEL, NONE, NONE));
            }
            // The id is still free.
            world.insert(2, List.of(new Material(1, 1, 1)), new Blocks().add(0, 0, 0, 1), new Vector3d(0, 500, 0), LEVEL, NONE, NONE);
            assertThrows(IndexOutOfBoundsException.class, () -> world.tick().id(2));
            assertEquals(1, world.tick().mass(1));
            world.remove(2);
            next(twin);
            next(twin);
            refused(() -> world.remove(2));
            refused(() -> world.steer(2, NONE, LEVEL, 1, 1, 1));
            refused(() -> world.steer(1, nan, LEVEL, 1, 1, 1));
            refused(() -> world.steer(1, NONE, new Quaterniond(0, 0, 0, 0), 1, 1, 1));
            refused(() -> world.steer(1, NONE, LEVEL, Double.POSITIVE_INFINITY, 1, 1));
            refused(() -> world.steer(1, NONE, LEVEL, 1, -1, 1));
            refused(() -> world.steer(1, NONE, LEVEL, 1, 1, 1.5));
            refused(() -> world.push(1, nan, NONE));
            refused(() -> world.push(1, NONE, new Vector3d(1e10, 0, 0)));
            world.steer(1, NONE, LEVEL, 1, 1, 1);
            refused(() -> world.steer(1, NONE, LEVEL, 1, 1, 1));
            twin.steer(1, NONE, LEVEL, 1, 1, 1);
            assertEquals(next(twin), next(world));
            for (int i = 0; i < EngineWorld.MAX_COMMANDS; i++) {
                world.push(1, NONE, NONE);
            }
            assertThrows(IllegalStateException.class, () -> world.push(1, NONE, NONE));
            assertEquals(next(twin), next(world));
            // One command that is refused leaves those before it.
            world.push(1, NONE, new Vector3d(9e5, 0, 0));
            refused(() -> world.push(1, nan, NONE));
            twin.push(1, NONE, new Vector3d(9e5, 0, 0));
            List<State> pushed = next(world);
            assertTrue(pushed.getFirst().velocity().x() > 1);
            assertEquals(next(twin), pushed);
        }
        assertThrows(IllegalArgumentException.class, () -> EngineWorld.open(0));
    }

    /** Calls a native method, which nobody but {@link EngineWorld} can do without tricks. */
    private static long raw(String name, Object... values) throws Exception {
        for (Method method : EngineWorld.class.getDeclaredMethods()) {
            if (method.getName().equals("native" + name)) {
                method.setAccessible(true);
                return (long) method.invoke(null, values);
            }
        }
        throw new AssertionError(name);
    }

    @Test
    void theLibraryRefusesWrongBuffersByItself() throws Exception {
        NativeSimLoader.ensureLoaded();
        long world = raw("Create", 1);
        ByteBuffer in = ByteBuffer.allocateDirect(256).order(ByteOrder.LITTLE_ENDIAN).putInt(0, EngineWorld.nameOf(EngineWorld.LAYOUT));
        ByteBuffer out = ByteBuffer.allocateDirect(256).order(ByteOrder.LITTLE_ENDIAN);
        long size = 2;
        assertEquals(0L, raw("Tick", world, in, 32, out, 256));
        assertEquals(1, out.getLong(8));
        assertEquals(size, raw("Tick", world, in, 31, out, 256));
        assertEquals(size, raw("Tick", world, in, 32, out, 31));
        assertEquals(size, raw("Tick", world, in, -1, out, 256));
        assertEquals(size, raw("Tick", world, in, 32, out, 257), "longer than the buffer is");
        assertEquals(size, raw("Tick", world, in, 32, in, 256), "one buffer for both");
        assertEquals(size, raw("Tick", world, ByteBuffer.allocate(256), 32, out, 256), "a buffer on the heap");
        assertEquals(size, raw("Tick", world, null, 32, out, 256));
        assertEquals(size, raw("Tick", world, in, 32, null, 256));
        assertEquals(size, raw("Tick", world, in, 32, out.asReadOnlyBuffer(), 256), "a buffer that may only be read");
        assertEquals(size, raw("Records", world, out.asReadOnlyBuffer(), 256));
        assertEquals(0L, raw("Tick", world, in.asReadOnlyBuffer(), 32, out, 256), "for input that is enough");
        assertEquals(size, raw("Insert", world, in, 127, out, 16));
        assertEquals(size, raw("Records", world, out, 15));
        in.putInt(0, in.getInt(0) + 1);
        assertEquals(1L, raw("Tick", world, in, 32, out, 256), "another layout");
        in.putInt(0, in.getInt(0) - 1);
        assertEquals(0L, raw("Tick", world, in, 32, out, 256));
        assertEquals(3, out.getLong(8), "nothing of all that was a tick");
        assertEquals(0L, raw("Close", world));
        assertEquals(4L, raw("Tick", world, in, 32, out, 256));
        assertEquals(4L, raw("Close", world));
        long next = raw("Create", 1);
        assertNotEquals(world, next, "a handle names one world for good");
        assertEquals(0L, raw("Close", next));
    }

    @Test
    void aLibraryWithAnotherLayoutIsNamedAsSuch() {
        EngineWorld.open(1).close();
        int other = EngineWorld.nameOf(EngineWorld.LAYOUT.replace("velocity 3f64, spin 3f64", "spin 3f64, velocity 3f64"));
        String why = assertThrows(IllegalStateException.class, () -> EngineWorld.checkLayout(other)).getMessage();
        assertTrue(why.contains(String.format("%08x", other)), why);
    }

    @Test
    void aClosedWorldAndAnotherThreadAreRefused() throws Exception {
        EngineWorld world = EngineWorld.open(1);
        launch(world, 1, NONE);
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        EngineWorld.Ships ships = world.tick();
        List<Executable> calls = List.of(
            world::close, world::records, world::engineTick, world::tick, () -> world.remove(1), () -> world.push(1, NONE, NONE), () -> ships.id(0)
        );
        for (Executable call : calls) {
            Thread other = new Thread(() -> {
                try {
                    call.execute();
                } catch (Throwable e) {
                    thrown.set(e);
                }
            });
            other.start();
            other.join();
            assertEquals(IllegalStateException.class, thrown.getAndSet(null).getClass());
        }
        assertEquals(1, next(world).size());
        world.close();
        world.close();
        for (Executable call : calls.subList(1, calls.size() - 1)) {
            assertThrows(IllegalStateException.class, call);
        }
        assertEquals(0, ships.count());
    }

    @Test
    void aVirtualThreadOwnsNoWorld() throws Exception {
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread.ofVirtual().start(() -> {
            try {
                EngineWorld.open(1);
            } catch (Throwable e) {
                thrown.set(e);
            }
        }).join();
        assertEquals(IllegalStateException.class, thrown.get().getClass());
    }

    /**
     * As many ships as may be, each with a helm and a push, and every number of the result read. Java itself takes some
     * memory while it gets warm, and when that ends is chance. So this waits for five rounds in a row without a single
     * byte, but not for ever: a tick that makes garbage never gets there.
     */
    @Test
    void aWarmTickMakesNoGarbage() throws EngineFault {
        var threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        try (EngineWorld world = EngineWorld.open(1)) {
            for (int id = 0; id < EngineWorld.MAX_SHIPS; id++) {
                world.insert(id, MATERIALS, new Blocks().add(0, 0, 0, 1), new Vector3d(50 * id, 0, 0), LEVEL, NONE, NONE);
            }
            long[] bytes = new long[40];
            int clean = 0;
            for (int round = 0; round < bytes.length && clean < 5; round++) {
                long before = threads.getCurrentThreadAllocatedBytes();
                assertTrue(steerAndReadAll(world, 50) > 0);
                bytes[round] = threads.getCurrentThreadAllocatedBytes() - before;
                clean = bytes[round] == 0 ? clean + 1 : 0;
            }
            assertEquals(5, clean, () -> "rounds in a row without garbage; bytes per round of 50 ticks: " + Arrays.toString(bytes));
        }
    }

    private static double steerAndReadAll(EngineWorld world, int ticks) throws EngineFault {
        Vector3d into = new Vector3d();
        Quaterniond turn = new Quaterniond();
        double sum = 0;
        for (int tick = 0; tick < ticks; tick++) {
            for (int id = 0; id < EngineWorld.MAX_SHIPS; id++) {
                world.steer(id, NONE, LEVEL, 5, 0.5, 1);
                world.push(id, NONE, NONE);
            }
            EngineWorld.Ships ships = world.tick();
            for (int i = 0; i < ships.count(); i++) {
                sum += ships.id(i) + ships.blocks(i) + ships.mass(i) + ships.position(i, into).x + ships.attitude(i, turn).w
                    + ships.centre(i, into).x + ships.velocity(i, into).x + ships.spin(i, into).x;
            }
        }
        return sum;
    }

    @Test
    void theViewFollowsTheShipsThatComeAndGo() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1)) {
            for (long id : new long[] {5, 1, 9, 3}) {
                world.insert(id, MATERIALS, deck(3, 3), new Vector3d(100 * id, 0, 0), LEVEL, NONE, NONE);
            }
            Vector3d up = new Vector3d(0, 5, 0);
            for (long id : new long[] {9, 1, 3}) {
                world.steer(id, up, LEVEL, 100, 1, 1);
            }
            world.push(3, NONE, new Vector3d(1e6, 0, 0));
            world.push(9, new Vector3d(1.5, 1, 1.5), new Vector3d(1e6, 0, 0));
            world.remove(3);
            world.insert(4, MATERIALS, deck(3, 3), new Vector3d(400, 0, 0), LEVEL, NONE, NONE);
            assertThrows(IllegalArgumentException.class, () -> world.steer(9, up, LEVEL, 100, 1, 1), "it keeps its helm");
            world.steer(4, up, LEVEL, 100, 1, 1);
            List<State> ships = next(world);
            assertEquals(List.of(1L, 4L, 5L, 9L), ships.stream().map(State::id).toList());
            for (State ship : ships) {
                assertEquals(ship.id() != 5, ship.velocity().y() > 0, ship::toString);
                assertEquals(ship.id() == 9, ship.velocity().x() > 1, ship::toString);
            }
        }
    }

    @Test
    void aPanicInTheEngineEndsThisWorldAndNoOther() throws EngineFault {
        try (EngineWorld other = EngineWorld.open(1)) {
            launch(other, 1, NONE);
            try (EngineWorld world = EngineWorld.open(1)) {
                launch(world, 1, NONE);
                next(world);
                System.clearProperty(EngineWorld.TEST_FAULTS);
                assertThrows(UnsupportedOperationException.class, world::failNextTick);
                assertEquals(1, next(world).size());
                System.setProperty(EngineWorld.TEST_FAULTS, "true");
                EngineWorld.Ships ships = world.tick();
                assertEquals(1, ships.count());
                world.failNextTick();
                assertEquals(List.of(), assertThrows(EngineFault.class, world::tick).ships());
                assertEquals(0, ships.count());
                assertThrows(IllegalStateException.class, world::tick);
                assertThrows(IllegalStateException.class, world::records);
            } finally {
                System.clearProperty(EngineWorld.TEST_FAULTS);
            }
            assertEquals(1, next(other).size());
        }
    }
}
