package dev.projectneutron.neutron.ship;

import dev.projectneutron.neutron.ship.EngineWorld.Blocks;
import dev.projectneutron.neutron.ship.EngineWorld.Edits;
import dev.projectneutron.neutron.ship.EngineWorld.Material;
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
        try (EngineWorld world = EngineWorld.open(1, 0, 0)) {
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
        try (EngineWorld world = EngineWorld.open(1, 0, 0)) {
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
        try (EngineWorld world = EngineWorld.open(1, 0, 0)) {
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
            world.lost((ship, x, y, z, material) -> lost.add(ship + ": " + x + " " + y + " " + z + " " + material));
            assertEquals(67, new TreeSet<>(lost).size());
            assertTrue(lost.contains("2: " + (X + 5) + " " + (Y + 5) + " " + (Z + 5) + " 1"), lost::toString);
            assertTrue(lost.contains("1: " + (X + 13) + " " + (Y + 3) + " " + (Z + 1) + " 1"), lost::toString);
            assertThrows(IllegalArgumentException.class, () -> world.edit(2, new Edits()));
            assertThrows(IllegalArgumentException.class, () -> launch(world, 2));
            assertEquals(0, world.tick().lost());
            world.lost((ship, x, y, z, material) -> lost.clear());
            assertFalse(lost.isEmpty());
        }
    }

    @Test
    void whatDoesNotFitIsRefusedAtOnce() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1, 0, 0)) {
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
        try (EngineWorld world = EngineWorld.open(1, 0, 0)) {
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
            try (EngineWorld here = EngineWorld.open(1, 0, 0); EngineWorld there = EngineWorld.open(1, 0, 0)) {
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
        try (EngineWorld world = EngineWorld.open(1, 0, 0)) {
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
        try (EngineWorld world = EngineWorld.open(1, 0, 0)) {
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
        try (EngineWorld world = EngineWorld.open(1, 0, 0)) {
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
                    world.lost((ship, bx, by, bz, material) -> lost.add(ship));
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
            world.lost((ship, x, y, z, material) -> all.add(x + " " + y + " " + z));
            world.lost((ship, x, y, z, material) -> {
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
        try (EngineWorld world = EngineWorld.open(1, 0, 0)) {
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
}
