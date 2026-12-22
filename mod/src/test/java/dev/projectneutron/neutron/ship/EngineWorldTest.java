package dev.projectneutron.neutron.ship;

import dev.projectneutron.neutron.ship.EngineWorld.Blocks;
import dev.projectneutron.neutron.ship.EngineWorld.Inserted;
import dev.projectneutron.neutron.ship.EngineWorld.Material;
import dev.projectneutron.neutron.ship.EngineWorld.State;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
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

    private static Inserted launch(EngineWorld world, long id, Vector3dc at) {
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
                List<State> all = world.tick();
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
            List<State> before = world.tick();
            assertEquals(List.of(1L, 2L), before.stream().map(State::id).toList());
            assertEquals(-9.81 / 20, before.getFirst().velocity().y(), 1e-3);
            State ship = before.get(1);
            world.push(2, ship.centre(), new Vector3d(3 * ship.mass(), 0, 0));
            List<State> after = world.tick();
            assertEquals(3, after.get(1).velocity().x(), 0.01);
            assertEquals(0, after.getFirst().velocity().x());
            world.push(2, ship.centre(), new Vector3d(ship.mass(), 0, 0));
            world.steer(1, NONE, LEVEL, 1, 1, 1);
            world.remove(2);
            assertEquals(List.of(1L), world.tick().stream().map(State::id).toList());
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
                ship = world.tick().getFirst();
            }
            Inserted second = again.insert(3, MATERIALS, deck(12, 5), ship.position(), ship.attitude(), ship.velocity(), ship.spin());
            assertEquals(first, second);
            State there = null;
            for (int i = 0; i < 20; i++) {
                world.steer(3, new Vector3d(8, 1, 0), course, 5, 0.5, 1);
                again.steer(3, new Vector3d(8, 1, 0), course, 5, 0.5, 1);
                ship = world.tick().getFirst();
                there = again.tick().getFirst();
            }
            assertEquals(0, ship.position().distance(there.position()), 1e-9);

            List<EngineWorld.Stored> stored = world.records();
            assertEquals(1, stored.size());
            assertEquals(3, stored.getFirst().id());
            ByteBuffer record = ByteBuffer.wrap(stored.getFirst().record()).order(ByteOrder.LITTLE_ENDIAN);
            assertEquals(196, record.capacity());
            // Version, then after the box: id, loads, blocks, fingerprint, tick.
            assertEquals(4, record.getInt(0));
            assertEquals(3, record.getLong(28));
            assertEquals(first.blocks(), record.getLong(44));
            assertEquals(first.fingerprint(), record.getLong(52));
            assertEquals(40, record.getLong(60));
        }
    }

    private static void refused(Runnable call) {
        assertTrue(assertThrows(IllegalArgumentException.class, call::run).getMessage().length() > 10);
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
            refused(() -> world.insert(2, List.of(new Material(1, 0, 1), new Material(2, 1, 1)), deck(3, 3), NONE, LEVEL, NONE, NONE));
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
            assertEquals(twin.tick(), world.tick());
            for (int i = 0; i < EngineWorld.MAX_COMMANDS; i++) {
                world.push(1, NONE, NONE);
            }
            assertThrows(IllegalStateException.class, () -> world.push(1, NONE, NONE));
            assertEquals(twin.tick(), world.tick());
        }
        assertThrows(IllegalArgumentException.class, () -> EngineWorld.open(0));
    }

    @Test
    void theLibraryRefusesWrongBuffersByItself() {
        long world = EngineWorld.nativeCreate(1);
        ByteBuffer in = ByteBuffer.allocateDirect(256).order(ByteOrder.LITTLE_ENDIAN).putInt(0, 1);
        ByteBuffer out = ByteBuffer.allocateDirect(256).order(ByteOrder.LITTLE_ENDIAN);
        int size = 2;
        assertEquals(0, EngineWorld.nativeTick(world, in, 32, out, 256));
        assertEquals(1, out.getLong(8));
        assertEquals(size, EngineWorld.nativeTick(world, in, 31, out, 256));
        assertEquals(size, EngineWorld.nativeTick(world, in, 32, out, 31));
        assertEquals(size, EngineWorld.nativeTick(world, in, -1, out, 256));
        assertEquals(size, EngineWorld.nativeTick(world, in, 32, out, 257), "longer than the buffer is");
        assertEquals(size, EngineWorld.nativeTick(world, in, 32, in, 256), "one buffer for both");
        assertEquals(size, EngineWorld.nativeTick(world, ByteBuffer.allocate(256), 32, out, 256), "a buffer on the heap");
        assertEquals(size, EngineWorld.nativeTick(world, null, 32, out, 256));
        assertEquals(size, EngineWorld.nativeInsert(world, in, 127, out, 16));
        assertEquals(size, EngineWorld.nativeRecords(world, out, 15));
        in.putInt(0, 2);
        assertEquals(1, EngineWorld.nativeTick(world, in, 32, out, 256), "another version");
        in.putInt(0, 1);
        assertEquals(0, EngineWorld.nativeTick(world, in, 32, out, 256));
        assertEquals(2, out.getLong(8), "nothing of all that was a tick");
        assertEquals(0, EngineWorld.nativeClose(world));
        assertEquals(4, EngineWorld.nativeTick(world, in, 32, out, 256));
        assertEquals(4, EngineWorld.nativeClose(world));
        long next = EngineWorld.nativeCreate(1);
        assertNotEquals(world, next, "a handle names one world for good");
        assertEquals(0, EngineWorld.nativeClose(next));
    }

    @Test
    void anOldLibraryIsNamedAsSuch() {
        EngineWorld.open(1).close();
        String why = assertThrows(IllegalStateException.class, () -> EngineWorld.checkLayout(2L << 32 | 96 << 16 | 168)).getMessage();
        assertTrue(why.contains("version 2") && why.contains("168"), why);
    }

    @Test
    void aClosedWorldAndAnotherThreadAreRefused() throws Exception {
        EngineWorld world = EngineWorld.open(1);
        launch(world, 1, NONE);
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        List<Runnable> calls = List.of(world::close, world::records, () -> world.remove(1), () -> world.push(1, NONE, NONE), () -> {
            try {
                world.tick();
            } catch (EngineFault e) {
                throw new AssertionError(e);
            }
        });
        for (Runnable call : calls) {
            Thread other = new Thread(call);
            other.setUncaughtExceptionHandler((thread, e) -> thrown.set(e));
            other.start();
            other.join();
            assertEquals(IllegalStateException.class, thrown.getAndSet(null).getClass());
        }
        assertEquals(1, world.tick().size());
        world.close();
        world.close();
        for (Runnable call : calls.subList(1, calls.size())) {
            assertThrows(IllegalStateException.class, call::run);
        }
    }

    @Test
    void aPanicInTheEngineEndsThisWorldAndNoOther() throws EngineFault {
        try (EngineWorld other = EngineWorld.open(1)) {
            launch(other, 1, NONE);
            try (EngineWorld world = EngineWorld.open(1)) {
                launch(world, 1, NONE);
                world.tick();
                System.clearProperty(EngineWorld.TEST_FAULTS);
                assertThrows(UnsupportedOperationException.class, world::failNextTick);
                assertEquals(1, world.tick().size());
                System.setProperty(EngineWorld.TEST_FAULTS, "true");
                world.failNextTick();
                assertEquals(List.of(), assertThrows(EngineFault.class, world::tick).ships());
                assertThrows(IllegalStateException.class, world::tick);
                assertThrows(IllegalStateException.class, world::records);
            } finally {
                System.clearProperty(EngineWorld.TEST_FAULTS);
            }
            assertEquals(1, other.tick().size());
        }
    }
}
