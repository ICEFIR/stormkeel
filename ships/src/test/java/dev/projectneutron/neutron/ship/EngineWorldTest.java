package dev.projectneutron.neutron.ship;

import dev.projectneutron.neutron.ship.EngineWorld.Blocks;
import dev.projectneutron.neutron.ship.EngineWorld.Edits;
import dev.projectneutron.neutron.ship.EngineWorld.Ground;
import dev.projectneutron.neutron.ship.EngineWorld.Hull;
import dev.projectneutron.neutron.ship.EngineWorld.Inserted;
import dev.projectneutron.neutron.ship.EngineWorld.Material;
import dev.projectneutron.neutron.ship.EngineWorld.State;
import dev.projectneutron.neutron.ship.EngineWorld.Waits;
import dev.projectneutron.neutron.sim.NativeSimLoader;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector3i;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.lang.invoke.MethodType;
import java.lang.management.ManagementFactory;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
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
        try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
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
        try (EngineWorld world = EngineWorld.open(2, 0, 0, false)) {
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
        try (EngineWorld world = EngineWorld.open(1, 0, 0, false); EngineWorld again = EngineWorld.open(1, 0, 0, false)) {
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
            assertEquals(208, record.capacity());
            // Version, then after the box: id, loads, blocks, fingerprint, tick; at the end, that it has moved.
            assertEquals(1, record.getInt(196));
            assertEquals(7, record.getInt(0));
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
        try (EngineWorld world = EngineWorld.open(1, 0, 0, false); EngineWorld twin = EngineWorld.open(1, 0, 0, false)) {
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
        assertThrows(IllegalArgumentException.class, () -> EngineWorld.open(0, 0, 0, false));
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
        int room = EngineWorld.RESULT_BYTES;
        long world = raw("Create", 1, 0, 0, false);
        ByteBuffer in = ByteBuffer.allocateDirect(room).order(ByteOrder.LITTLE_ENDIAN).putInt(0, EngineWorld.nameOf(EngineWorld.LAYOUT));
        ByteBuffer out = ByteBuffer.allocateDirect(room).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer none = ByteBuffer.allocateDirect(16).order(ByteOrder.LITTLE_ENDIAN);
        long size = 2;
        assertEquals(0L, raw("Tick", world, in, 32, none, 0, none, 0, out, room));
        assertEquals(1, out.getLong(8));
        assertEquals(size, raw("Tick", world, in, 31, none, 0, none, 0, out, room));
        assertEquals(size, raw("Tick", world, in, 32, none, 0, none, 0, out, 31));
        assertEquals(size, raw("Tick", world, in, -1, none, 0, none, 0, out, room));
        assertEquals(size, raw("Tick", world, in, 32, none, 0, none, 0, out, room + 1), "longer than the buffer is");
        assertEquals(size, raw("Tick", world, in, 32, none, 0, none, 0, in, room), "one buffer for both");
        assertEquals(size, raw("Tick", world, ByteBuffer.allocate(256), 32, none, 0, none, 0, out, room), "a buffer on the heap");
        assertEquals(size, raw("Tick", world, null, 32, none, 0, none, 0, out, room));
        assertEquals(size, raw("Tick", world, in, 32, none, 0, none, 0, null, room));
        assertEquals(size, raw("Tick", world, in, 32, none, 0, none, 0, out.asReadOnlyBuffer(), room), "a buffer that may only be read");
        assertEquals(size, raw("Records", world, out.asReadOnlyBuffer(), room));
        assertEquals(0L, raw("Tick", world, in.asReadOnlyBuffer(), 32, none, 0, none, 0, out, room), "for input that is enough");
        assertEquals(size, raw("Tick", world, in, 32, none, 17, none, 0, out, room), "longer than the buffer is");
        assertEquals(size, raw("Tick", world, in, 32, null, 0, none, 0, out, room));
        assertEquals(size, raw("Tick", world, in, 32, out, 16, none, 0, out, room), "ground and results in one buffer");
        assertEquals(size, raw("Tick", world, in, 32, none, 0, none, 17, out, room), "longer than the buffer is");
        assertEquals(size, raw("Tick", world, in, 32, none, 0, null, 0, out, room));
        assertEquals(size, raw("Tick", world, in, 32, none, 0, out, 16, out, room), "changes and results in one buffer");
        assertEquals(size, raw("Tick", world, in, 32, none, 0, none, 0, out, room - 1), "room for less than there may be");
        assertEquals(size, raw("Lost", world, out.asReadOnlyBuffer(), room));
        assertEquals(size, raw("Lost", world, null, 0));
        assertEquals(size, raw("Dug", world, out.asReadOnlyBuffer(), room));
        assertEquals(size, raw("Dug", world, null, 0));
        assertEquals(size, raw("Cells", world, 1L, out.asReadOnlyBuffer(), room));
        assertEquals(size, raw("Build", in, 15, out, 24));
        assertEquals(size, raw("Build", in, 16, out, 23));
        assertEquals(size, raw("Build", in, 16, in, 24), "one buffer for both");
        assertEquals(size, raw("Build", in, 16, out.asReadOnlyBuffer(), 24));
        assertEquals(size, raw("Join", world, in, 127));
        assertEquals(size, raw("Join", world, null, 128));
        assertEquals(24L, raw("Join", world, in, 128), "no such hull");
        assertEquals(24L, raw("Discard", 0L));
        assertEquals(size, raw("Records", world, out, 15));
        in.putInt(0, in.getInt(0) + 1);
        assertEquals(1L, raw("Tick", world, in, 32, none, 0, none, 0, out, room), "another layout");
        in.putInt(0, in.getInt(0) - 1);
        assertEquals(0L, raw("Tick", world, in, 32, none, 0, none, 0, out, room));
        assertEquals(3, out.getLong(8), "nothing of all that was a tick");
        assertEquals(0L, raw("Close", world));
        assertEquals(4L, raw("Tick", world, in, 32, none, 0, none, 0, out, room));
        assertEquals(4L, raw("Close", world));
        long next = raw("Create", 1, 0, 0, false);
        assertNotEquals(world, next, "a handle names one world for good");
        assertEquals(0L, raw("Close", next));
    }

    @Test
    void aLibraryWithAnotherLayoutIsNamedAsSuch() {
        EngineWorld.open(1, 0, 0, false).close();
        int other = EngineWorld.nameOf(EngineWorld.LAYOUT.replace("velocity 3f64, spin 3f64", "spin 3f64, velocity 3f64"));
        String why = assertThrows(IllegalStateException.class, () -> EngineWorld.checkLayout(other)).getMessage();
        assertTrue(why.contains(String.format("%08x", other)), why);
    }

    @Test
    void aClosedWorldAndAnotherThreadAreRefused() throws Exception {
        EngineWorld world = EngineWorld.open(1, 0, 0, false);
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

    /** Something of each type that a method may ask for, good enough to get past every other check. */
    private static Object any(Class<?> type) {
        if (type == Hull.class) {
            return Hull.build(MATERIALS, deck(2, 2)); // Whoever gets it uses it up.
        }
        Object[] some = {
            1L, 0, 0.5, false, NONE, LEVEL, new Vector3d(), new Vector3i(), new Vector3f(), Ground.SOFT, new long[64], new double[1],
            MATERIALS, deck(2, 2), new Edits(), new EngineWorld.Thrusters(), new EngineWorld.Order(),
            (EngineWorld.Sections) (x, y, z, bits) -> { }, (EngineWorld.Lost) (ship, x, y, z, material, crushed) -> { },
            (EngineWorld.Dug) (x, y, z) -> { }
        };
        Class<?> boxed = MethodType.methodType(type).wrap().returnType();
        return Arrays.stream(some).filter(boxed::isInstance).findFirst().orElseThrow(() -> new AssertionError("Nothing to give for a " + type));
    }

    /** What every public method of an object throws, by its name. */
    private static Map<String, Class<?>> thrownByAll(Object of) {
        Map<String, Class<?>> thrown = new TreeMap<>();
        for (Method method : of.getClass().getDeclaredMethods()) {
            if (!Modifier.isPublic(method.getModifiers()) || Modifier.isStatic(method.getModifiers())) {
                continue;
            }
            Object[] some = Arrays.stream(method.getParameterTypes()).map(EngineWorldTest::any).toArray();
            Class<?> what = null;
            try {
                method.invoke(of, some);
            } catch (InvocationTargetException e) {
                what = e.getCause().getClass();
            } catch (IllegalAccessException e) {
                throw new AssertionError(e);
            }
            thrown.put(method.getName() + Arrays.toString(method.getParameterTypes()), what);
        }
        return thrown;
    }

    private static void allThrow(Class<?> what, Map<String, Class<?>> thrown, String... but) {
        thrown.keySet().removeIf(name -> Arrays.stream(but).anyMatch(name::startsWith));
        assertTrue(thrown.size() > 8, thrown::toString);
        thrown.forEach((name, was) -> assertEquals(what, was, name));
    }

    /** Goes through all public methods there are, so that a new one cannot be forgotten. */
    @Test
    void noMethodWorksFromAnotherThreadOrOnceTheWorldHasEnded() throws Exception {
        System.setProperty(EngineWorld.TEST_FAULTS, "true");
        try (EngineWorld world = EngineWorld.open(1, 0, 1, false)) {
            launch(world, 1, NONE);
            EngineWorld.Ships ships = world.tick();
            EngineWorld.Flown flown = ships.flown();
            List<Map<String, Class<?>>> elsewhere = new ArrayList<>();
            Runnable tryAll = () -> {
                elsewhere.add(thrownByAll(world));
                elsewhere.add(thrownByAll(ships));
                elsewhere.add(thrownByAll(flown));
            };
            Thread other = new Thread(tryAll);
            other.start();
            other.join();
            assertEquals(3, elsewhere.size());
            elsewhere.forEach(thrown -> allThrow(IllegalStateException.class, thrown));
            assertEquals(EngineWorld.MAX_ROUGH, world.roughLeft());
            assertEquals(1, next(world).size(), "nothing of it happened");

            world.failNextTick();
            assertThrows(EngineFault.class, world::tick);
            // Closes it too, somewhere in between, and that alone is no mistake.
            allThrow(IllegalStateException.class, thrownByAll(world), "close[");
            allThrow(IllegalStateException.class, thrownByAll(world), "close[");
            allThrow(IndexOutOfBoundsException.class, thrownByAll(ships), "count[", "refused[", "splits[", "ended[", "lost[", "fallen[", "dug[", "flown[");
            allThrow(IndexOutOfBoundsException.class, thrownByAll(flown), "count[");
            assertEquals(0, ships.count());

            Thread late = new Thread(() -> elsewhere.set(0, thrownByAll(world)));
            late.start();
            late.join();
            allThrow(IllegalStateException.class, elsewhere.getFirst());
            assertEquals(0, Hull.waiting(), "a hull is used up, whatever becomes of the ship");
        } finally {
            System.clearProperty(EngineWorld.TEST_FAULTS);
        }
    }

    @Test
    void aVirtualThreadOwnsNoWorld() throws Exception {
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread.ofVirtual().start(() -> {
            try {
                EngineWorld.open(1, 0, 0, false);
            } catch (Throwable e) {
                thrown.set(e);
            }
        }).join();
        assertEquals(IllegalStateException.class, thrown.get().getClass());
    }

    /**
     * As many ships as may be, each with a helm and a push, news about the ground far above them, an edit, and every number of the
     * result read. Java itself takes some
     * memory while it gets warm, and when that ends is chance. So this waits for five rounds in a row without a single
     * byte, but not for ever: a tick that makes garbage never gets there.
     */
    @Test
    void aWarmTickMakesNoGarbage() throws EngineFault {
        var threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        try (EngineWorld world = EngineWorld.open(1, 100, 101, false)) {
            for (int id = 0; id < EngineWorld.MAX_SHIPS; id++) {
                world.insert(id, MATERIALS, new Blocks().add(0, 0, 0, 1), new Vector3d(50 * id, 0, 0), LEVEL, NONE, NONE);
            }
            // Made here, so that nothing in the loop has to be cleared away by Java itself.
            Vector3d into = new Vector3d();
            Quaterniond turn = new Quaterniond();
            Vector3i cell = new Vector3i();
            long[] section = new long[64];
            Edits edits = new Edits();
            long[] bytes = new long[40];
            int clean = 0;
            for (int round = 0; round < bytes.length && clean < 5; round++) {
                long before = threads.getCurrentThreadAllocatedBytes();
                assertTrue(steerAndReadAll(world, 50, into, turn, cell, section, edits) > 0);
                bytes[round] = threads.getCurrentThreadAllocatedBytes() - before;
                clean = bytes[round] == 0 ? clean + 1 : 0;
            }
            assertEquals(5, clean, () -> "rounds in a row without garbage; bytes per round of 50 ticks: " + Arrays.toString(bytes));
        }
    }

    private static double steerAndReadAll(
        EngineWorld world, int ticks, Vector3d into, Quaterniond turn, Vector3i cell, long[] section, Edits edits
    ) throws EngineFault {
        double sum = 0;
        for (int tick = 0; tick < ticks; tick++) {
            for (int id = 0; id < EngineWorld.MAX_SHIPS; id++) {
                world.steer(id, NONE, LEVEL, 5, 0.5, 1);
                world.push(id, NONE, NONE);
            }
            section[tick] ^= 6;
            world.sendSection(3, 100, 3, section);
            world.sendSection(5, 100, 3, Ground.SOFT);
            world.setCell(50, 1605, 50, tick % 2 == 0 ? Ground.HARD : Ground.EMPTY);
            world.forgetSection(7, 100, 3);
            world.edit(tick, edits.clear().set(0, 0, 0, 1 + tick % 2).helm(0, 0, 0).load(3, 10, into.set(tick, 0, 0), 0, 0, 0));
            sum += world.roughLeft() + world.plainLeft() + world.setsLeft() + world.batchesLeft() + world.loadsLeft() + world.idsLeft();
            EngineWorld.Ships ships = world.tick();
            sum += ships.refused().size() + ships.splits().size() + ships.ended().size() + ships.lost() + ships.fallen().size() + ships.dug();
            for (int i = 0; i < ships.count(); i++) {
                sum += ships.id(i) + ships.blocks(i) + ships.mass(i) + ships.position(i, into).x + ships.attitude(i, turn).w
                    + ships.centre(i, into).x + ships.velocity(i, into).x + ships.spin(i, into).x
                    + ships.waits(i).ordinal() + ships.inside(i, cell).x;
            }
        }
        return sum;
    }

    @Test
    void theViewFollowsTheShipsThatComeAndGo() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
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
        try (EngineWorld other = EngineWorld.open(1, 0, 0, false)) {
            launch(other, 1, NONE);
            try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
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

    /** A flat world: rock below 0 and air above. */
    private static void sendFlat(EngineWorld world) {
        for (int x = -4; x < 4; x++) {
            for (int z = -4; z < 4; z++) {
                for (int y = -2; y < 6; y++) {
                    world.sendSection(x, y, z, y < 0 ? Ground.SOFT : Ground.EMPTY);
                }
            }
        }
    }

    @Test
    void theFirstShipLandsOnRealGround() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1, -2, 6, false)) {
            launch(world, 1, new Vector3d(2, 9, 2));
            State ship = next(world).getFirst();
            assertEquals(Waits.FOR_GROUND, ship.waits());
            assertEquals(new Vector3d(2, 9, 2), ship.position());
            sendFlat(world);
            // One layer of blocks at the bottom of one section, then a single block on top of it.
            long[] layer = new long[64];
            Arrays.fill(layer, 0, 4, -1L);
            world.sendSection(0, 0, 0, layer);
            assertEquals(EngineWorld.MAX_ROUGH - 1, world.roughLeft());
            ship = next(world).getFirst();
            assertEquals(Waits.NO, ship.waits());
            assertEquals(EngineWorld.MAX_ROUGH, world.roughLeft());
            for (int i = 0; i < 100; i++) {
                ship = next(world).getFirst();
            }
            assertEquals(1, ship.position().y(), 0.02);
            for (int i = 0; i < 256; i++) {
                world.setCell(i % 16, 0, i / 16, Ground.EMPTY);
            }
            for (int i = 0; i < 100; i++) {
                ship = next(world).getFirst();
            }
            assertEquals(0, ship.position().y(), 0.02);
            world.forgetSection(0, 1, 0);
            assertEquals(Waits.NO, next(world).getFirst().waits(), "out of reach");
            world.forgetSection(0, 0, 0);
            assertEquals(Waits.FOR_GROUND, next(world).getFirst().waits());
        }
    }

    @Test
    void aShipInsideTheGroundSaysWhere() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1, -2, 6, false)) {
            sendFlat(world);
            world.setCell(5, 21, 3, Ground.HARD);
            launch(world, 1, new Vector3d(2, 20, 2));
            EngineWorld.Ships ships = world.tick();
            assertEquals(Waits.INSIDE_GROUND, ships.waits(0));
            assertEquals(new Vector3i(5, 21, 3), ships.inside(0, new Vector3i()));
            world.setCell(5, 21, 3, Ground.EMPTY);
            assertEquals(Waits.NO, world.tick().waits(0));
        }
    }

    @Test
    void groundThatCannotBeIsRefused() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1, -2, 6, false)) {
            refused(() -> world.setCell(0, 96, 0, Ground.SOFT));
            refused(() -> world.setCell(0, -33, 0, Ground.SOFT));
            refused(() -> world.sendSection(0, 6, 0, Ground.EMPTY));
            refused(() -> world.sendSection(Integer.MIN_VALUE, 0, 0, Ground.EMPTY));
            refused(() -> world.sendSection(0, 0, 0, new long[63]));
            refused(() -> world.forgetSection(0, 0, 7_000_000));
            // The farthest that Java lets through is taken by the engine as well.
            for (int far : new int[] {EngineWorld.MAX_SECTION, -EngineWorld.MAX_SECTION}) {
                world.sendSection(far, 5, far, Ground.HARD);
                world.setCell(far * 16, -32, far * 16, Ground.EMPTY);
            }
            world.tick();
            long[] rough = new long[64];
            rough[9] = 5;
            for (int i = 0; i < EngineWorld.MAX_ROUGH; i++) {
                world.sendSection(i, 0, 0, rough);
            }
            assertThrows(IllegalStateException.class, () -> world.sendSection(0, 0, 1, rough));
            // One that is empty or full is not rough, however it is sent.
            world.sendSection(0, 0, 1, new long[64]);
            while (world.plainLeft() > 0) {
                world.setCell(1, 1, 1, Ground.SOFT);
            }
            assertThrows(IllegalStateException.class, () -> world.setCell(1, 1, 1, Ground.EMPTY));
            world.tick();
            assertEquals(EngineWorld.MAX_PLAIN, world.plainLeft());
        }
        refusedToOpen(3, 2);
        refusedToOpen(0, 1 << 21);
        try (EngineWorld sky = EngineWorld.open(1, 0, 0, false)) {
            refused(() -> sky.sendSection(0, 0, 0, Ground.SOFT));
        }
    }

    private static void refusedToOpen(int low, int high) {
        refused(() -> EngineWorld.open(1, low, high, false));
    }
}
