package dev.projectneutron.neutron.ship;

import dev.projectneutron.neutron.ship.EngineWorld.Blocks;
import dev.projectneutron.neutron.ship.EngineWorld.Edits;
import dev.projectneutron.neutron.ship.EngineWorld.Fallen;
import dev.projectneutron.neutron.ship.EngineWorld.Ground;
import dev.projectneutron.neutron.ship.EngineWorld.Material;
import dev.projectneutron.neutron.ship.EngineWorld.Moving;
import dev.projectneutron.neutron.ship.EngineWorld.Refused;
import dev.projectneutron.neutron.ship.EngineWorld.Split;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ships whose blocks change while they fly, through the Java class. The rules themselves are tested in Rust. */
class EngineWorldChangesTest {
    private static final List<Material> MATERIALS = List.of(new Material(11, 700, 5e5), new Material(-12, 7800, 5e6));
    private static final Vector3dc NONE = new Vector3d();
    /** Where the blocks of the ships here begin, so that no two axes are alike. */
    private static final int X = -20;
    private static final int Y = 35;
    private static final int Z = 100;

    /** A box of 6 x 6 x 6 with a rod of 4 along x to one of 4 x 4 x 4. */
    private static Blocks dumbbell() {
        Blocks blocks = new Blocks();
        for (int i = 0; i < 216; i++) {
            blocks.add(X + i % 6, Y + i / 6 % 6, Z + i / 36, 1);
        }
        for (int i = 0; i < 4; i++) {
            blocks.add(X + 6 + i, Y, Z, 2);
        }
        for (int i = 0; i < 64; i++) {
            blocks.add(X + 10 + i % 4, Y + i / 4 % 4, Z + i / 16, 1);
        }
        return blocks;
    }

    private static Edits rod() {
        Edits edits = new Edits();
        for (int i = 0; i < 4; i++) {
            edits.set(X + 6 + i, Y, Z, 0);
        }
        return edits;
    }

    private static void launch(EngineWorld world, long id) throws EngineFault {
        world.insert(id, MATERIALS, dumbbell(), new Vector3d(200 * id, 0, 0), new Quaterniond(), NONE, NONE);
    }

    private static Map<Long, Long> blocks(EngineWorld.Ships ships) {
        Map<Long, Long> blocks = new TreeMap<>();
        for (int i = 0; i < ships.count(); i++) {
            blocks.put(ships.id(i), ships.blocks(i));
        }
        return blocks;
    }

    private static TreeSet<String> cells(EngineWorld world, long id) throws EngineFault {
        TreeSet<String> cells = new TreeSet<>();
        world.cells(id, (sx, sy, sz, bits) -> {
            for (int i = 0; i < 4096; i++) {
                if ((bits[i >> 6] >>> i & 1) != 0) {
                    assertTrue(cells.add((sx * 16 + (i & 15)) + " " + (sy * 16 + (i >> 8)) + " " + (sz * 16 + (i >> 4 & 15))));
                }
            }
        });
        return cells;
    }

    @Test
    void aShipBreaksAndEveryBlockIsFound() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
            launch(world, 1);
            launch(world, 2);
            TreeSet<String> whole = cells(world, 1);
            assertEquals(284, whole.size());
            assertTrue(whole.contains((X + 13) + " " + (Y + 3) + " " + (Z + 3)));
            world.grant(50, 60);
            assertEquals(10, world.idsLeft());
            world.damage(1, rod());
            world.edit(2, rod().helm(X + 13, Y + 2, Z + 1).set(X + 13, Y + 2, Z + 1, 2));
            world.push(2, NONE, NONE);
            EngineWorld.Ships ships = world.tick();
            assertEquals(List.of(new Split(1, 50), new Split(2, 51)), ships.splits());
            assertEquals(List.of(), ships.refused());
            assertEquals(List.of(), ships.ended());
            assertEquals(Map.of(1L, 216L, 2L, 64L, 50L, 64L, 51L, 216L), blocks(ships));
            assertEquals(8, world.idsLeft());
            TreeSet<String> large = cells(world, 1);
            TreeSet<String> small = cells(world, 50);
            assertEquals(large, cells(world, 51));
            assertEquals(small, cells(world, 2));
            assertEquals(216, large.size());
            large.addAll(small);
            assertEquals(280, large.size());
            whole.removeAll(large);
            assertEquals(4, whole.size(), "the rod");
            // Its own (0, 0, 0) is where that of the ship is.
            assertEquals(0, ships.position(0, new Vector3d()).distance(ships.position(2, new Vector3d())), 1e-9);
            // A part is a ship like any other.
            world.steer(50, NONE, new Quaterniond(), 1, 1, 1);
            world.edit(50, new Edits().set(X + 10, Y, Z, 0));
            assertEquals(63, world.tick().blocks(2));
            assertEquals(List.of(), ships.splits());
        }
    }

    @Test
    void aBatchIsRefusedWithItsReason() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
            launch(world, 1);
            launch(world, 2);
            Edits edits = new Edits().set(X, Y, Z, 0);
            world.edit(1, edits);
            world.edit(2, edits.clear().set(X, Y, Z, 0).set(X + 1, Y + 2, Z + 300, 1));
            world.edit(1, edits.clear().helm(X + 7, Y + 1, Z + 2));
            world.edit(1, edits.clear().set(X + 5, Y + 5, Z + 5, 3));
            world.edit(2, edits.clear().set(X, Y, Z, 2).noHelm());
            EngineWorld.Ships ships = world.tick();
            List<Refused> refused = ships.refused();
            assertEquals(List.of(
                new Refused(1, 2, "the cell is outside of the box that the ship was built for", X + 1, Y + 2, Z + 300),
                new Refused(2, 1, "there is no block in the cell of the helm", X + 7, Y + 1, Z + 2),
                new Refused(3, 1, "bad material", X + 5, Y + 5, Z + 5)
            ), refused);
            assertEquals(Map.of(1L, 283L, 2L, 284L), blocks(ships));
            assertEquals(4 * 7800 + 280 * 700 + 7100, ships.mass(1), 1e-6, "another material");
            assertEquals(List.of(), world.tick().refused());
            assertEquals(3, refused.size(), "a list that was given out stays as it was");
        }
    }

    @Test
    void whatFellOffIsNamedOnceAndTheEndIsTheEnd() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
            launch(world, 1);
            launch(world, 2);
            world.grant(50, 60);
            // One block of the small end goes as well, so that it is no ship.
            world.damage(1, rod().set(X + 10, Y, Z, 0));
            Edits most = new Edits();
            for (int i = 0; i < 212; i++) {
                most.set(X + i % 6, Y + i / 6 % 6, Z + i / 36, 0);
            }
            Edits rest = rod();
            for (int i = 0; i < 64; i++) {
                rest.set(X + 10 + i % 4, Y + i / 4 % 4, Z + i / 16, 0);
            }
            world.damage(2, most);
            world.damage(2, rest);
            world.steer(2, NONE, new Quaterniond(), 1, 1, 1);
            EngineWorld.Ships ships = world.tick();
            assertEquals(List.of(2L), ships.ended());
            assertEquals(Map.of(1L, 216L), blocks(ships));
            assertEquals(63 + 4, ships.lost());
            List<String> lost = new ArrayList<>();
            world.lost((ship, x, y, z, material, crushed) -> lost.add(ship + ": " + x + " " + y + " " + z + " " + material));
            assertEquals(67, new TreeSet<>(lost).size());
            assertTrue(lost.contains("2: " + (X + 5) + " " + (Y + 5) + " " + (Z + 5) + " 1"), lost::toString);
            assertTrue(lost.contains("1: " + (X + 13) + " " + (Y + 3) + " " + (Z + 1) + " 1"), lost::toString);
            assertThrows(IllegalArgumentException.class, () -> world.edit(2, new Edits()));
            assertThrows(IllegalArgumentException.class, () -> launch(world, 2));
            assertEquals(0, world.tick().lost());
            world.lost((ship, x, y, z, material, crushed) -> lost.clear());
            assertFalse(lost.isEmpty());
        }
    }

    @Test
    void whatDoesNotFitIsRefusedAtOnce() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
            launch(world, 1);
            launch(world, 2);
            Edits full = new Edits();
            for (int i = 0; i < EngineWorld.MAX_SETS - 1; i++) {
                full.set(X, Y, Z, i % 2);
            }
            world.edit(2, full);
            assertEquals(1, world.setsLeft());
            assertThrows(IllegalStateException.class, () -> world.edit(1, rod()));
            for (int i = 1; i < EngineWorld.MAX_BATCHES; i++) {
                assertEquals(EngineWorld.MAX_BATCHES - i, world.batchesLeft());
                world.edit(1, new Edits());
            }
            assertThrows(IllegalStateException.class, () -> world.edit(1, new Edits()));
            full.set(X, Y, Z, 1);
            assertThrows(IllegalStateException.class, () -> full.set(X, Y, Z, 1));
            assertThrows(IllegalArgumentException.class, () -> new Edits().set(0, 0, 0, 256));
            assertThrows(IllegalArgumentException.class, () -> new Edits().set(0, 0, 0, -1));
            assertThrows(IllegalArgumentException.class, () -> world.edit(3, rod()));
            assertThrows(IllegalArgumentException.class, () -> world.damage(1, rod().noHelm()));
            assertEquals(Map.of(1L, 284L, 2L, 283L), blocks(world.tick()));
            assertEquals(EngineWorld.MAX_BATCHES, world.batchesLeft());
            assertEquals(EngineWorld.MAX_SETS, world.setsLeft());

            // A ship that is taken out takes its batches along, and those of others keep their numbers.
            world.edit(1, rod());
            world.edit(2, new Edits().set(X, Y, Z, 1));
            world.edit(1, rod());
            world.edit(2, new Edits().set(X, Y, Z - 90, 1));
            world.remove(1);
            launch(world, 1);
            EngineWorld.Ships ships = world.tick();
            assertEquals(Map.of(1L, 284L, 2L, 284L), blocks(ships));
            assertEquals(List.of(3), ships.refused().stream().map(Refused::batch).toList());
        }
    }

    /** More sections than there is room kept for. */
    @Test
    void aLongShipTellsAllItsCells() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
            Blocks blocks = new Blocks();
            for (int i = 0; i < 1200; i++) {
                blocks.add(i - 600, 17, -33, 1);
            }
            world.insert(1, MATERIALS, blocks, NONE, new Quaterniond(), NONE, NONE);
            TreeSet<String> cells = cells(world, 1);
            assertEquals(1200, cells.size());
            assertTrue(cells.contains("-600 17 -33") && cells.contains("599 17 -33"));
        }
    }

    /** One counter for two dimensions, a crash, and an older save of the ships. */
    @Test
    void noIdComesTwice() throws EngineFault {
        long[] disk = {0};
        TreeSet<Long> used = new TreeSet<>();
        for (int run = 0; run < 3; run++) {
            ShipIds ids = new ShipIds(disk[0], end -> disk[0] = end);
            try (EngineWorld here = EngineWorld.open(1, 0, 0, false); EngineWorld there = EngineWorld.open(1, 0, 0, false)) {
                for (int i = 0; i < 3; i++) {
                    for (EngineWorld world : List.of(here, there)) {
                        ids.topUp(world);
                        assertTrue(world.idsLeft() >= ShipIds.LOW);
                        long id = ids.take();
                        assertTrue(id < disk[0], "it was stored first");
                        assertTrue(used.add(id));
                        launch(world, id);
                        world.damage(id, rod());
                        List<Split> splits = world.tick().splits();
                        assertEquals(1, splits.size());
                        assertTrue(splits.getFirst().part() < disk[0]);
                        assertTrue(used.add(splits.getFirst().part()));
                    }
                }
            }
        }
        assertEquals(3 * 3 * 2 * 2, used.size());
        // Many in a row, across blocks and with grants in between.
        ShipIds ids = new ShipIds(disk[0], end -> disk[0] = end);
        try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
            for (int i = 0; i < 2 * ShipIds.BLOCK + 5; i++) {
                if (i == 100) {
                    ids.topUp(world);
                    ids.topUp(world);
                    assertEquals(ShipIds.BLOCK, world.idsLeft());
                }
                assertTrue(used.add(ids.take()));
            }
            long id = ids.take();
            launch(world, id);
            world.damage(id, rod());
            assertTrue(used.add(world.tick().splits().getFirst().part()));
        }
        // If it cannot be stored, there is no id.
        ShipIds broken = new ShipIds(disk[0], end -> {
            throw new IllegalStateException("disk full");
        });
        assertThrows(IllegalStateException.class, broken::take);
        assertThrows(IllegalStateException.class, broken::take);
        assertThrows(IllegalArgumentException.class, () -> new ShipIds(-1, end -> { }));
    }

    /** Whoever stores the number cannot ask for one meanwhile, or two ships would get the same. */
    @Test
    void theCounterIsNotAskedWhileItIsStored() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
            ShipIds[] ids = new ShipIds[1];
            List<Class<?>> thrown = new ArrayList<>();
            ids[0] = new ShipIds(0, end -> {
                thrown.add(assertThrows(IllegalStateException.class, () -> ids[0].take()).getClass());
                thrown.add(assertThrows(IllegalStateException.class, () -> ids[0].topUp(world)).getClass());
                if (end == 2 * ShipIds.BLOCK && thrown.size() < 6) {
                    throw new ArithmeticException("the disk is full");
                }
            });
            assertEquals(0, ids[0].take());
            assertEquals(1, ids[0].take());
            assertThrows(ArithmeticException.class, () -> ids[0].topUp(world));
            assertEquals(0, world.idsLeft());
            assertEquals(2, ids[0].take(), "it works again after that");
            ids[0].topUp(world);
            assertEquals(ShipIds.BLOCK, world.idsLeft());
            assertEquals(6, thrown.size());
        }
    }

    /** Whoever is being told about one ship may ask for another, or for the lost blocks, or even make the next tick. */
    @Test
    void oneReadWithinAnother() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
            for (int id = 1; id <= 2; id++) {
                Blocks rod = new Blocks();
                for (int i = 0; i < 32; i++) {
                    rod.add((id - 1) * 32 + i, 0, 0, 1);
                }
                world.insert(id, MATERIALS, rod, new Vector3d(0, 100 * id, 0), new Quaterniond(), NONE, NONE);
            }
            launch(world, 3);
            world.grant(50, 60);
            world.damage(3, rod().set(X + 10, Y, Z, 0));
            assertEquals(63, world.tick().lost());
            List<Integer> outer = new ArrayList<>();
            List<Integer> inner = new ArrayList<>();
            List<Long> lost = new ArrayList<>();
            world.cells(1, (x, y, z, bits) -> {
                outer.add(x);
                try {
                    world.lost((ship, bx, by, bz, material, crushed) -> lost.add(ship));
                    world.cells(2, (x2, y2, z2, bits2) -> inner.add(x2));
                } catch (EngineFault e) {
                    throw new AssertionError(e);
                }
                assertEquals(0xffffL, bits[0]);
            });
            assertEquals(List.of(0, 1), outer);
            assertEquals(List.of(2, 3, 2, 3), inner);
            assertEquals(2 * 63, lost.size());

            List<String> all = new ArrayList<>();
            List<String> disturbed = new ArrayList<>();
            world.lost((ship, x, y, z, material, crushed) -> all.add(x + " " + y + " " + z));
            world.lost((ship, x, y, z, material, crushed) -> {
                disturbed.add(x + " " + y + " " + z);
                try {
                    world.cells(2, (x2, y2, z2, bits2) -> inner.add(x2));
                    world.tick();
                } catch (EngineFault e) {
                    throw new AssertionError(e);
                }
            });
            assertEquals(all, disturbed);
            assertEquals(63, disturbed.size());
            assertEquals(0, world.tick().lost());

            // If the one who is told throws, the next read is as good as any.
            assertThrows(ArithmeticException.class, () -> world.cells(1, (x, y, z, bits) -> {
                throw new ArithmeticException();
            }));
            outer.clear();
            world.cells(2, (x, y, z, bits) -> outer.add(x));
            assertEquals(List.of(2, 3), outer);
        }
    }

    /**
     * The engine has no record of a ship between a change of its blocks and the next step. Nobody can ask for one here:
     * changes wait in the buffer until the tick, which ends with the step. So the records before it are those of the tick
     * before, whatever was asked for since.
     */
    @Test
    void recordsAreAlwaysThoseOfTheNewestTick() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
            launch(world, 1);
            launch(world, 2);
            world.tick();
            List<String> before = records(world);
            world.damage(1, rod());
            world.edit(2, rod());
            assertEquals(before, records(world));
            Edits mended = new Edits();
            for (int i = 0; i < 4; i++) {
                mended.set(X + 6 + i, Y, Z, 2);
            }
            world.edit(2, mended);
            assertEquals(before, records(world));
            assertEquals(Map.of(1L, 280L, 2L, 284L), blocks(world.tick()));
            // The first one waits in pieces, for nobody gave ids, and there is a record of that too.
            List<String> after = records(world);
            assertEquals(2, after.size());
            assertFalse(after.contains(before.getFirst()));
            assertEquals(after, records(world));
            world.grant(50, 60);
            assertEquals(List.of(new Split(1, 50)), world.tick().splits());
            assertEquals(3, records(world).size());
        }
    }

    private static List<String> records(EngineWorld world) throws EngineFault {
        return world.records().stream().map(stored -> stored.id() + ": " + HexFormat.of().formatHex(stored.record())).toList();
    }

    /** A vector of somebody who calls the world while it is being read. */
    private static Vector3d meddler(Runnable call) {
        return new Vector3d(1, 2, 3) {
            private boolean busy;

            @Override
            public double x() {
                if (!busy) {
                    busy = true;
                    call.run();
                    busy = false;
                }
                return super.x();
            }
        };
    }

    /** Whatever a vector does while it is read, every command arrives as it was given. */
    @Test
    void aVectorMayCallTheWorldWhileItIsRead() throws EngineFault {
        List<Map<Long, Vector3d>> speeds = new ArrayList<>();
        for (boolean meddles : new boolean[] {true, false}) {
            try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
                Vector3d push = new Vector3d(2e5, -1e5, 3e5);
                Vector3d wish = new Vector3d(1, 2, 3);
                Runnable third = () -> {
                    try {
                        launch(world, 3);
                    } catch (EngineFault e) {
                        throw new AssertionError(e);
                    }
                };
                launch(world, 1);
                if (meddles) {
                    world.insert(2, MATERIALS, dumbbell(), new Vector3d(400, 0, 0), new Quaterniond(), NONE, NONE);
                    third.run();
                    world.push(1, meddler(() -> world.push(2, NONE, push)), push);
                    world.steer(3, meddler(() -> world.push(1, NONE, push)), new Quaterniond(), 5, 0.5, 1);
                } else {
                    launch(world, 2);
                    third.run();
                    world.push(2, NONE, push);
                    world.push(1, new Vector3d(1, 2, 3), push);
                    world.push(1, NONE, push);
                    world.steer(3, wish, new Quaterniond(), 5, 0.5, 1);
                }
                EngineWorld.Ships ships = world.tick();
                Map<Long, Vector3d> seen = new TreeMap<>();
                for (int i = 0; i < ships.count(); i++) {
                    seen.put(ships.id(i), ships.velocity(i, new Vector3d()).add(ships.spin(i, new Vector3d())));
                }
                speeds.add(seen);
            }
        }
        assertEquals(3, speeds.getFirst().size());
        assertEquals(speeds.get(1), speeds.get(0));
        // The same for a ship that comes in: another one comes in between.
        try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
            Vector3d position = meddler(() -> {
                try {
                    launch(world, 1);
                } catch (EngineFault e) {
                    throw new AssertionError(e);
                }
            });
            world.insert(2, MATERIALS, dumbbell(), position, new Quaterniond(), NONE, NONE);
            EngineWorld.Ships ships = world.tick();
            assertEquals(2, ships.count());
            assertEquals(1, ships.position(1, new Vector3d()).x, 1e-9);
        }
    }

    /** A petal becomes a load and comes back, a hundred times. Weight, middle and spin are as before, each time. */
    @Test
    void aPetalOpensAHundredTimes() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
            launch(world, 1);
            // One wall of the large box, without its corners' neighbours to the rod.
            Edits out = new Edits();
            Edits back = new Edits();
            for (int i = 0; i < 25; i++) {
                out.set(X + i % 5, Y + 1 + i / 5, Z + 5, 0);
                back.set(X + i % 5, Y + 1 + i / 5, Z + 5, 1);
            }
            Vector3d middle = new Vector3d(X + 2.5, Y + 3.5, Z + 5.5);
            Moving petal = new Moving();
            for (int i = 0; i < 25; i++) {
                petal.add(X + i % 5, Y + 1 + i / 5, Z + 5, 700);
            }
            assertEquals(middle, petal.middle(new Vector3d()));
            out.load(-7, petal, middle, new Quaterniond(), X, Y, Z + 5);
            back.noLoad(-7, X, Y, Z + 5);
            EngineWorld.Ships ships = world.tick();
            double mass = ships.mass(0);
            Vector3d centre = ships.centre(0, new Vector3d());
            Edits moves = new Edits();
            double most = 0;
            for (int round = 0; round < 100; round++) {
                world.edit(1, out);
                world.tick();
                assertEquals(259, ships.blocks(0));
                assertEquals(mass, ships.mass(0));
                assertEquals(0, centre.distance(ships.centre(0, new Vector3d())), 1e-12);
                assertEquals(new Vector3d(), ships.spin(0, new Vector3d()));
                for (int step = 1; step <= 3; step++) {
                    world.edit(1, moves.clear().load(-7, petal, new Vector3d(middle).add(0, 0, step), new Quaterniond(), X, Y, Z + 5));
                    world.tick();
                    most = Math.max(most, centre.distance(ships.centre(0, new Vector3d())));
                    assertEquals(mass, ships.mass(0));
                }
                world.edit(1, back);
                world.tick();
                assertEquals(List.of(), ships.refused());
                assertEquals(284, ships.blocks(0));
                assertEquals(mass, ships.mass(0));
                assertEquals(centre, ships.centre(0, new Vector3d()));
                assertEquals(new Vector3d(), ships.spin(0, new Vector3d()));
            }
            assertTrue(most > 0.1);
        }
    }

    /** A foot of 3 x 1 x 3 at the middle of a disc of 33 x 1 x 33 with a barrel, as blocks. */
    private static List<int[]> turret() {
        List<int[]> cells = new ArrayList<>();
        for (int i = 0; i < 33 * 33; i++) {
            cells.add(new int[] {i % 33, 1, i / 33});
        }
        for (int i = 0; i < 60; i++) {
            cells.add(new int[] {20 + i % 2, 2, 10 + i / 2});
        }
        return cells;
    }

    /** What the same push does to the spin of a ship with this turret on its foot, or with a load instead. */
    private static Vector3d pushed(List<int[]> turret, Edits instead, boolean blocks) throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
            Blocks ship = new Blocks();
            for (int i = 0; i < 9; i++) {
                ship.add(15 + i % 3, 0, 15 + i / 3, 1);
            }
            if (blocks) {
                turret.forEach(c -> ship.add(c[0], c[1], c[2], 1 + c[1] % 2));
            }
            world.insert(1, MATERIALS, ship, new Vector3d(), new Quaterniond(), NONE, NONE);
            if (instead != null) {
                world.edit(1, instead);
            }
            EngineWorld.Ships ships = world.tick();
            assertEquals(List.of(), ships.refused());
            // So gentle that the air, which sees the box around the blocks only, makes no difference.
            world.push(1, new Vector3d(17, -3, 12), new Vector3d(40, 30, -20));
            return world.tick().spin(0, new Vector3d());
        }
    }

    /** A turret that left the hull is as hard to turn as its blocks were, also after a quarter turn on its foot. */
    @Test
    void aWideTurretIsAsHardToTurnAsItsBlocks() throws EngineFault {
        List<int[]> cells = turret();
        Moving moving = new Moving();
        cells.forEach(c -> moving.add(c[0], c[1], c[2], MATERIALS.get(c[1] % 2).kg()));
        Vector3d middle = moving.middle(new Vector3d());
        Vector3d should = pushed(cells, null, true);
        Edits out = new Edits();
        cells.forEach(c -> out.set(c[0], c[1], c[2], 0));
        out.load(4, moving, middle, new Quaterniond(), 16, 0, 16);
        assertEquals(0, should.distance(pushed(cells, out, true)), 1e-9 * should.length());
        // A point lets it spin many times as fast.
        Edits point = new Edits().load(4, moving.kg(), middle, 16, 0, 16);
        assertTrue(pushed(cells, point, false).length() > 3 * should.length());

        List<int[]> turned = cells.stream().map(c -> new int[] {c[2], c[1], 32 - c[0]}).toList();
        Vector3d axis = new Vector3d(16.5, 0, 16.5);
        Quaterniond quarter = new Quaterniond().rotationY(Math.PI / 2);
        Vector3d now = quarter.transform(middle.sub(axis, new Vector3d())).add(axis);
        should = pushed(turned, null, true);
        Edits load = new Edits().load(4, moving, now, quarter, 16, 0, 16);
        assertEquals(0, should.distance(pushed(turned, load, false)), 1e-9 * should.length());
    }

    @Test
    void aLoadThatCannotBeIsRefused() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
            launch(world, 1);
            Edits edits = new Edits();
            Vector3d here = new Vector3d(X, Y, Z);
            for (double kg : new double[] {0, -1, 1.1e9, Double.NaN, Double.POSITIVE_INFINITY}) {
                assertThrows(IllegalArgumentException.class, () -> edits.load(1, kg, here, X, Y, Z));
            }
            assertThrows(IllegalArgumentException.class, () -> edits.load(1, 1, new Vector3d(Double.NaN, Y, Z), X, Y, Z));
            assertThrows(IllegalArgumentException.class, () -> edits.load(1, 1, here, X, Y, Z + 1300));
            assertThrows(IllegalArgumentException.class, () -> world.damage(1, new Edits().noLoad(1, X, Y, Z)));
            Moving none = new Moving();
            assertThrows(IllegalArgumentException.class, () -> edits.load(1, none, here, new Quaterniond(), X, Y, Z));
            assertThrows(IllegalStateException.class, () -> none.middle(new Vector3d()));
            assertThrows(IllegalArgumentException.class, () -> none.add(X, Y, Z, 0));
            Moving one = new Moving().add(X, Y, Z, 5);
            assertThrows(IllegalArgumentException.class, () -> one.add(X, Y + 1300, Z, 5));
            assertThrows(IllegalArgumentException.class, () -> edits.load(1, one, here, new Quaterniond(0, 0, 0, 2), X, Y, Z));
            assertThrows(IllegalArgumentException.class, () -> edits.load(1, one, here, new Quaterniond(0, 0, 0, Double.NaN), X, Y, Z));
            // Outside of the box, which only the engine knows. The block in the same batch stays.
            world.edit(1, edits.set(X, Y, Z, 0).load(1, 1, here, X, Y - 1, Z));
            List<Refused> refused = world.tick().refused();
            assertEquals(List.of(new Refused(0, 1, "a load cannot be on this ship", X, Y - 1, Z)), refused);
            edits.clear();
            for (int i = 0; i < EngineWorld.MAX_LOADS; i++) {
                edits.load(i, 1, here, X, Y, Z);
            }
            assertThrows(IllegalStateException.class, () -> edits.load(5, 1, here, X, Y, Z));
            world.edit(1, edits);
            assertEquals(0, world.loadsLeft());
            assertThrows(IllegalStateException.class, () -> world.edit(1, new Edits().noLoad(1, X, Y, Z)));
            double before = world.tick().mass(0);
            assertEquals(EngineWorld.MAX_LOADS, world.loadsLeft());
            world.edit(1, new Edits().noLoad(3, X, Y, Z).noLoad(4, X, Y, Z));
            assertEquals(before - 2, world.tick().mass(0), 1e-6);
        }
    }

    /** The dumbbell with a plate in front of each box. Their keys are 7 and -8, on the lowest corner of each box's front. */
    private static Blocks plated() {
        Blocks blocks = dumbbell();
        int from = blocks.count();
        for (int i = 0; i < 36; i++) {
            blocks.add(X + i % 6, Y + i / 6, Z - 1, 2);
        }
        blocks.tie(7, X, Y, Z, from);
        from = blocks.count();
        for (int i = 0; i < 16; i++) {
            blocks.add(X + 10 + i % 4, Y + i / 4, Z - 1, 2);
        }
        return blocks.tie(-8, X + 10, Y, Z, from);
    }

    private static Edits plate(int on) {
        Edits edits = new Edits().set(X, Y, Z, 1);
        int from = edits.count();
        for (int i = 0; i < 36; i++) {
            edits.set(X + i % 6, Y + i / 6, Z - 1, 2);
        }
        return edits.tie(7, X + on, Y, Z, from);
    }

    @Test
    void platesFallAndAreNamed() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
            world.insert(1, MATERIALS, plated(), new Vector3d(), new Quaterniond(), NONE, NONE);
            world.grant(100, 110);
            EngineWorld.Ships ships = world.tick();
            assertEquals(Map.of(1L, 336L), blocks(ships));
            assertEquals(List.of(), ships.fallen());
            // The plate leaves with its box, and still has its name there.
            world.edit(1, rod());
            world.tick();
            assertEquals(List.of(new Split(1, 100)), ships.splits());
            assertEquals(Map.of(1L, 252L, 100L, 80L), blocks(ships));
            assertEquals(List.of(), ships.fallen());
            world.damage(1, new Edits().set(X, Y, Z, 0));
            world.damage(100, new Edits().set(X + 10, Y, Z, 0));
            world.tick();
            assertEquals(List.of(new Fallen(1, 7), new Fallen(100, -8)), ships.fallen());
            assertEquals(0, ships.lost());
            assertEquals(Map.of(1L, 215L, 100L, 63L), blocks(ships));
            assertFalse(cells(world, 1).contains(X + " " + Y + " " + (Z - 1)));
            // Set again under the same key, on the block that came back and then on another.
            world.edit(1, plate(0));
            world.tick();
            assertEquals(List.of(), ships.fallen());
            world.edit(1, plate(3));
            world.damage(1, new Edits().set(X, Y, Z, 0));
            world.tick();
            assertEquals(List.of(), ships.fallen());
            assertEquals(List.of(), ships.refused());
            assertEquals(251, ships.blocks(0));
            world.edit(1, new Edits().untie(7).untie(12345));
            world.damage(1, new Edits().set(X + 3, Y, Z, 0));
            world.tick();
            assertEquals(List.of(), ships.fallen());
            assertEquals(List.of(), ships.refused());
            assertEquals(250, ships.blocks(0));
        }
    }

    /** Its neighbours have all of its blocks. When its own block goes, it is told once, also after a save. */
    @Test
    void aPlateWithoutBlocksIsNamedOnce() throws EngineFault {
        for (boolean loaded : new boolean[] {false, true}) {
            try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
                Blocks blocks = plated();
                if (loaded) {
                    blocks.tie(50, X + 2, Y, Z, blocks.count());
                }
                world.insert(1, MATERIALS, blocks, new Vector3d(), new Quaterniond(), NONE, NONE);
                if (!loaded) {
                    world.edit(1, new Edits().tie(50, X + 2, Y, Z, 0));
                }
                EngineWorld.Ships ships = world.tick();
                assertEquals(List.of(), ships.refused());
                assertEquals(List.of(), ships.fallen());
                world.damage(1, new Edits().set(X + 2, Y, Z, 0));
                world.tick();
                assertEquals(List.of(new Fallen(1, 50)), ships.fallen());
                assertEquals(335, ships.blocks(0));
                world.tick();
                assertEquals(List.of(), ships.fallen());
            }
        }
    }

    @Test
    void aTieThatCannotBeIsRefused() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
            launch(world, 1);
            Edits edits = new Edits().set(X, Y, Z, 1);
            assertThrows(IllegalArgumentException.class, () -> edits.tie(1, X + 1, Y, Z, 2));
            assertThrows(IllegalArgumentException.class, () -> edits.tie(1, X + 1, Y, Z, -1));
            assertThrows(IllegalArgumentException.class, () -> new Blocks().tie(1, X, Y, Z, 1));
            assertThrows(IllegalArgumentException.class, () -> world.damage(1, new Edits().untie(1)));
            world.edit(1, edits.tie(1, X, Y - 1, Z, 0));
            String reason = "a tie needs blocks that are there, on one that is there and hangs on none";
            assertEquals(List.of(new Refused(0, 1, reason, X, Y - 1, Z)), world.tick().refused());
            Blocks bad = dumbbell().tie(1, X, Y, Z, 0);
            assertThrows(IllegalArgumentException.class,
                () -> world.insert(2, MATERIALS, bad, new Vector3d(500, 0, 0), new Quaterniond(), NONE, NONE));
            edits.clear();
            for (int i = 0; i < EngineWorld.MAX_TIES; i++) {
                edits.untie(i);
            }
            assertThrows(IllegalStateException.class, () -> edits.untie(5));
            world.edit(1, edits);
            assertEquals(0, world.tiesLeft());
            assertThrows(IllegalStateException.class, () -> world.edit(1, new Edits().untie(1)));
            // With the ship goes what was asked for it, and the batch behind is still found.
            launch(world, 3);
            world.edit(3, new Edits().set(X, Y, Z, 0));
            world.remove(1);
            EngineWorld.Ships ships = world.tick();
            assertEquals(List.of(), ships.refused());
            assertEquals(Map.of(3L, 283L), blocks(ships));
            assertEquals(EngineWorld.MAX_TIES, world.tiesLeft());
        }
    }

    /** A cube of 5 blocks falls on the ground at 90 m/s. Its lowest layer is softer than the rock, the rest is harder. */
    private static EngineWorld fallen(Ground ground, boolean crushing) throws EngineFault {
        EngineWorld world = EngineWorld.open(1, -2, 4, crushing);
        for (int i = 0; i < 6 * 6 * 6; i++) {
            world.sendSection(i % 6 - 3, i / 36 - 2, i / 6 % 6 - 3, i / 36 < 2 ? ground : Ground.EMPTY);
        }
        Blocks cube = new Blocks();
        for (int i = 0; i < 125; i++) {
            cube.add(X + i % 5, Y + i / 5 % 5, Z + i / 25, i / 5 % 5 == 0 ? 1 : 2);
        }
        world.insert(1, MATERIALS, cube, new Vector3d(-X, 2 - Y, -Z), new Quaterniond(), new Vector3d(3, -90, 1), NONE);
        world.grant(100, 200);
        return world;
    }

    @Test
    void aCrashTellsWhatItCrushed() throws EngineFault {
        TreeSet<String> dug = new TreeSet<>();
        int[] hole = new int[3];
        try (EngineWorld world = fallen(Ground.SOFT, true)) {
            TreeSet<String> blocks = cells(world, 1);
            int crushed = 0;
            for (int tick = 0; tick < 30; tick++) {
                EngineWorld.Ships ships = world.tick();
                int[] count = new int[2];
                world.lost((ship, x, y, z, material, byContact) -> {
                    assertTrue(blocks.remove(x + " " + y + " " + z));
                    assertEquals(y == Y ? 1 : 2, material);
                    count[byContact ? 0 : 1]++;
                });
                assertEquals(ships.lost(), count[0] + count[1]);
                crushed += count[0];
                int before = dug.size();
                world.dug((x, y, z) -> {
                    assertTrue(y < 0 && dug.add(x + " " + y + " " + z));
                    hole[0] = x;
                    hole[1] = y;
                    hole[2] = z;
                });
                assertEquals(ships.dug(), dug.size() - before);
            }
            assertTrue(crushed > 0 && !dug.isEmpty(), crushed + " and " + dug.size());
            // The engine has taken the cell out. Whoever keeps the block sends it again.
            world.remove(1);
            Vector3d there = new Vector3d(hole[0], hole[1], hole[2]);
            for (boolean kept : new boolean[] {false, true}) {
                if (kept) {
                    world.remove(2);
                    world.setCell(hole[0], hole[1], hole[2], Ground.SOFT);
                }
                world.insert(kept ? 3 : 2, MATERIALS, new Blocks().add(0, 0, 0, 1), there, new Quaterniond(), NONE, NONE);
                assertEquals(kept ? EngineWorld.Waits.INSIDE_GROUND : EngineWorld.Waits.NO, world.tick().waits(0));
            }
        }
        // Bedrock holds, and without crushing everything does.
        for (Ground ground : new Ground[] {Ground.HARD, Ground.SOFT}) {
            try (EngineWorld world = fallen(ground, ground == Ground.HARD)) {
                int lost = 0;
                for (int tick = 0; tick < 30; tick++) {
                    EngineWorld.Ships ships = world.tick();
                    lost += ships.lost();
                    assertEquals(0, ships.dug());
                }
                assertEquals(ground == Ground.HARD, lost > 0);
            }
        }
    }

    /** What a tick told is good until the next one, also if the host takes the ship out first. */
    @Test
    void lossesOutliveTheirShip() throws EngineFault {
        try (EngineWorld world = fallen(Ground.SOFT, true)) {
            EngineWorld.Ships ships = world.tick();
            for (int tick = 0; tick < 30 && (ships.lost() == 0 || ships.dug() == 0); tick++) {
                world.tick();
            }
            assertTrue(ships.count() == 1 && ships.lost() > 0 && ships.dug() > 0);
            List<String> before = new ArrayList<>();
            world.lost((ship, x, y, z, material, crushed) -> before.add(ship + " " + x + " " + y + " " + z + " " + material + " " + crushed));
            world.remove(1);
            launch(world, 2);
            List<String> after = new ArrayList<>();
            world.lost((ship, x, y, z, material, crushed) -> after.add(ship + " " + x + " " + y + " " + z + " " + material + " " + crushed));
            assertEquals(before, after);
            int[] cells = new int[1];
            world.dug((x, y, z) -> cells[0]++);
            assertEquals(ships.dug(), cells[0]);
            assertEquals(1, world.tick().count());
        }
    }
}
