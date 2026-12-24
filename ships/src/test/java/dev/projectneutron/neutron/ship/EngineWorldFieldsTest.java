package dev.projectneutron.neutron.ship;

import dev.projectneutron.neutron.ship.EngineWorld.Blocks;
import dev.projectneutron.neutron.ship.EngineWorld.Material;
import dev.projectneutron.neutron.ship.EngineWorld.State;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3i;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every field that crosses the bridge has a value of its own here and has to arrive in its place. The layout text
 * cannot see two fields that are swapped in the code; this can. What the engine got is read from its record, whose
 * bytes it writes without the bridge, or from how the ship moves.
 */
class EngineWorldFieldsTest {
    private static final Vector3dc NONE = new Vector3d();
    private static final double TICK = 0.05;
    private static final double GRAVITY = 9.81;
    private static final int SIDE = 6;
    private static final int KG = 900;
    private static final double MASS = SIDE * SIDE * SIDE * KG;

    /** The record as {@code record.rs} describes it. */
    private record Known(
        long blocks, long fingerprint, long tick, Vector3d centre, Vector3d pos, Vector3d velocity, Vector3d spin, Quaterniond attitude
    ) {
        static Known of(EngineWorld.Stored stored) {
            ByteBuffer in = ByteBuffer.wrap(stored.record()).order(ByteOrder.LITTLE_ENDIAN).position(4 + 24);
            assertEquals(stored.id(), in.getLong());
            in.getLong();
            return new Known(
                in.getLong(), in.getLong(), in.getLong(), vector(in), vector(in), vector(in), vector(in),
                new Quaterniond(in.getDouble(), in.getDouble(), in.getDouble(), in.getDouble())
            );
        }

        private static Vector3d vector(ByteBuffer in) {
            return new Vector3d(in.getDouble(), in.getDouble(), in.getDouble());
        }
    }

    /** The mark of a block as {@code hull.rs} describes it. */
    private static long mark(long key, int x, int y, int z) {
        long h = 0;
        for (long v : new long[] {key, x & 0xffffffffL | (long) y << 32, z & 0xffffffffL}) {
            h += 0x9e3779b97f4a7c15L + v;
            h = (h ^ h >>> 30) * 0xbf58476d1ce4e5b9L;
            h = (h ^ h >>> 27) * 0x94d049bb133111ebL;
            h ^= h >>> 31;
        }
        return h;
    }

    private static void near(Vector3dc should, Vector3dc is, double by, String what) {
        assertTrue(should.distance(is) <= by, () -> what + " should be " + should + ", is " + is);
    }

    @Test
    void aShipGoesInAndComesOutFieldByField() throws EngineFault {
        List<Material> materials = List.of(new Material(-12, 700, 5e5), new Material(4711, 7800, 6e6));
        Blocks blocks = new Blocks();
        long marks = 0;
        for (int i = 0; i < 9 * 4 * 2; i++) {
            int x = i % 9 - 3;
            int y = i / 9 % 4 + 20;
            int z = i / 36 - 50;
            int material = x > 2 ? 2 : 1;
            blocks.add(x, y, z, material);
            marks += mark(materials.get(material - 1).key(), x, y, z);
        }
        Vector3d position = new Vector3d(1000, 2000, -3000);
        Quaterniond attitude = new Quaterniond(0.1, -0.2, 0.3, 0.9).normalize();
        Vector3d velocity = new Vector3d(4, -5, 6);
        Vector3d spin = new Vector3d(0.07, 0.08, -0.09);
        try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
            EngineWorld.Inserted inserted = world.insert(77, materials, blocks, position, attitude, velocity, spin);
            assertEquals(72, inserted.blocks());
            assertEquals(marks, inserted.fingerprint());
            Known in = Known.of(world.records().getFirst());
            assertEquals(72, in.blocks);
            assertEquals(marks, in.fingerprint);
            assertEquals(velocity, in.velocity);
            assertEquals(spin, in.spin);
            near(position, corner(in), 1e-9, "position");
            assertEquals(1, Math.abs(attitude.dot(in.attitude)), 1e-12);

            State out = world.tick().state(0);
            Known now = Known.of(world.records().getFirst());
            assertEquals(77, out.id());
            assertEquals(72, out.blocks());
            assertEquals(48 * 700 + 24 * 7800, out.mass(), 1e-6);
            assertEquals(now.centre, out.centre());
            assertEquals(now.velocity, out.velocity());
            assertEquals(now.spin, out.spin());
            assertEquals(now.attitude, out.attitude());
            near(corner(now), out.position(), 1e-9, "position");
            assertEquals(1, now.tick);
            assertEquals(1, world.engineTick());
        }
    }

    private static Vector3d corner(Known ship) {
        return ship.pos.sub(ship.attitude.transform(ship.centre, new Vector3d()), new Vector3d());
    }

    /** Cubes at rest, each asked for something else. A cube turns equally easily around every axis. */
    @Test
    void everyNumberOfACommandDoesItsOwn() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
            for (long id = 1; id <= 4; id++) {
                Blocks cube = new Blocks();
                for (int i = 0; i < SIDE * SIDE * SIDE; i++) {
                    cube.add(i % SIDE, i / SIDE % SIDE, i / SIDE / SIDE, 1);
                }
                world.insert(id, List.of(new Material(5, KG, 1e6)), cube, new Vector3d(100 * id, 0, 0), new Quaterniond(), NONE, NONE);
            }
            Vector3d wish = new Vector3d(1, 2, 3);
            Quaterniond facing = new Quaterniond(0.1, 0.2, 0.3, 0.9).normalize();
            world.steer(1, wish, facing, 900, 800, 0.75);
            world.steer(2, wish, facing, 0.5, 0.04, 1);
            Vector3d point = new Vector3d(1, 8, 5);
            Vector3d impulse = new Vector3d(0.1, 0.2, -0.4).mul(MASS);
            world.push(3, point, impulse);

            Map<Long, State> ships = new HashMap<>();
            EngineWorld.Ships all = world.tick();
            for (int i = 0; i < all.count(); i++) {
                ships.put(all.id(i), all.state(i));
            }
            // The helm closes the gap at one part a second, and half the vector part of the turn at that.
            Vector3d turn = new Vector3d(facing.x, facing.y, facing.z).mul(0.5);
            near(wish.mul(TICK, new Vector3d()).sub(0, 0.25 * GRAVITY * TICK, 0), ships.get(1L).velocity(), 1e-4, "helm");
            near(turn.mul(TICK, new Vector3d()), ships.get(1L).spin(), 1e-5, "turn");
            // The same wishes, but only so much of them allowed.
            near(wish.normalize(0.5 * TICK, new Vector3d()), ships.get(2L).velocity(), 1e-4, "acceleration");
            near(turn.normalize(0.04 * TICK, new Vector3d()), ships.get(2L).spin(), 1e-5, "limited turn");

            Vector3d fall = new Vector3d(0, -GRAVITY * TICK, 0);
            near(impulse.div(MASS, new Vector3d()).add(fall), ships.get(3L).velocity(), 1e-3, "push");
            Vector3d arm = point.sub(new Vector3d(SIDE / 2.0), new Vector3d());
            double inertia = MASS * SIDE * SIDE / 6;
            near(arm.cross(impulse, new Vector3d()).div(inertia), ships.get(3L).spin(), 1e-4, "spin of the push");
            near(fall, ships.get(4L).velocity(), 1e-4, "nobody asked this one");
        }
    }

    /** A single block of the ground, found by a ship that is put around it. Every place of it is a number of its own. */
    @Test
    void aCellAndABitArriveAtTheirPlace() throws EngineFault {
        for (boolean asSection : new boolean[] {true, false}) {
            try (EngineWorld world = EngineWorld.open(1, -1, 5, false)) {
                for (int i = 0; i < 6 * 6 * 6; i++) {
                    world.sendSection(i % 6 - 5, i / 36 - 1, i / 6 % 6 + 1, EngineWorld.Ground.EMPTY);
                }
                // Section (-3, 1, 4), and in it x 5, y 9, z 14.
                if (asSection) {
                    long[] bits = new long[64];
                    int bit = 9 << 8 | 14 << 4 | 5;
                    bits[bit >> 6] = 1L << bit;
                    world.sendSection(-3, 1, 4, bits);
                } else {
                    world.setCell(-43, 25, 78, EngineWorld.Ground.SOFT);
                }
                world.insert(
                    1, List.of(new Material(5, KG, 1e6)), new Blocks().add(0, 0, 0, 1).add(1, 0, 0, 1), new Vector3d(-43, 25, 78),
                    new Quaterniond(), NONE, NONE
                );
                EngineWorld.Ships ships = world.tick();
                assertEquals(EngineWorld.Waits.INSIDE_GROUND, ships.waits(0));
                assertEquals(new Vector3i(-43, 25, 78), ships.inside(0, new Vector3i()));
            }
        }
    }

    @Test
    void theSizesAreThoseOfTheLayout() {
        Map<String, Integer> sizes = new HashMap<>();
        for (String part : EngineWorld.LAYOUT.split("; ")) {
            String[] named = part.split(": ");
            int bytes = Arrays.stream(named[1].split(", ")).map(field -> field.split(" ")[1].split("[uif]")).mapToInt(
                kind -> (kind[0].isEmpty() ? 1 : Integer.parseInt(kind[0])) * Integer.parseInt(kind[1]) / 8
            ).sum();
            sizes.put(named[0], bytes);
        }
        assertEquals(EngineWorld.HULL_HEADER, sizes.get("hull"));
        assertEquals(EngineWorld.MATERIAL_BYTES, sizes.get("material"));
        assertEquals(EngineWorld.BLOCK_BYTES, sizes.get("block"));
        assertEquals(EngineWorld.BUILT_BYTES, sizes.get("built"));
        assertEquals(EngineWorld.JOIN_BYTES, sizes.get("join"));
        assertEquals(EngineWorld.TICK_HEADER, sizes.get("tick"));
        assertEquals(EngineWorld.TICKED_HEADER, sizes.get("ticked"));
        assertEquals(EngineWorld.BATCH_BYTES, sizes.get("batch"));
        assertEquals(EngineWorld.SET_BYTES, sizes.get("set"));
        assertEquals(EngineWorld.LOAD_BYTES, sizes.get("load"));
        assertEquals(EngineWorld.REFUSED_BYTES, sizes.get("refused"));
        assertEquals(EngineWorld.SPLIT_BYTES, sizes.get("split"));
        assertEquals(EngineWorld.ENDED_BYTES, sizes.get("ended"));
        assertEquals(EngineWorld.CELLS_HEADER, sizes.get("cells"));
        assertEquals(EngineWorld.SECTION_BYTES, sizes.get("section"));
        assertEquals(EngineWorld.LOST_BYTES, sizes.get("lost"));
        assertEquals(EngineWorld.DUG_BYTES, sizes.get("dug"));
        assertEquals(EngineWorld.TIE_BYTES, sizes.get("tie"));
        assertEquals(EngineWorld.FALLEN_BYTES, sizes.get("fallen"));
        assertEquals(EngineWorld.COMMAND_BYTES, sizes.get("command"));
        assertEquals(EngineWorld.COMMAND_BYTES - 16, sizes.get("helm"));
        assertEquals(EngineWorld.COMMAND_BYTES - 16, sizes.get("push"));
        assertEquals(EngineWorld.COMMAND_BYTES - 16, sizes.get("drive"));
        assertEquals(EngineWorld.FIT_HEADER, sizes.get("fit"));
        assertEquals(EngineWorld.THRUSTER_BYTES, sizes.get("thruster"));
        assertEquals(EngineWorld.FLOWN_BYTES, sizes.get("flown"));
        assertEquals(EngineWorld.GROUP_BYTES, sizes.get("group"));
        assertEquals(EngineWorld.SHIP_BYTES, sizes.get("ship"));
        assertEquals(EngineWorld.GROUND_BYTES, sizes.get("ground"));
        assertEquals(EngineWorld.ROUGH_BYTES, sizes.get("rough"));
        assertEquals(EngineWorld.RECORDS_HEADER, sizes.get("records"));
        assertEquals(EngineWorld.RECORD_BYTES + 8, sizes.get("stored"));
    }
}
