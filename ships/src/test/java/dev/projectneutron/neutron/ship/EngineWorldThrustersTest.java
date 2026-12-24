package dev.projectneutron.neutron.ship;

import dev.projectneutron.neutron.ship.EngineWorld.Blocks;
import dev.projectneutron.neutron.ship.EngineWorld.Edits;
import dev.projectneutron.neutron.ship.EngineWorld.Flown;
import dev.projectneutron.neutron.ship.EngineWorld.Material;
import dev.projectneutron.neutron.ship.EngineWorld.Order;
import dev.projectneutron.neutron.ship.EngineWorld.Thrusters;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ships that fly by thrusters, through the Java class. How they fly is tested in Rust. */
class EngineWorldThrustersTest {
    private static final Vector3dc NONE = new Vector3d();
    private static final int THRUSTER = 1;
    private static final int LIFT = 2;
    private static final int JET = 3;
    /** The second of the lift cores. */
    private static final int CORE = 3;

    /** A box of 14 x 5 x 7 tonnes with its bow along x. */
    private static void launch(EngineWorld world, long id) throws EngineFault {
        Blocks blocks = new Blocks();
        for (int i = 0; i < 14 * 5 * 7; i++) {
            blocks.add(i % 14, i / 14 % 5, i / 70, 1);
        }
        world.insert(id, List.of(new Material(11, 1000, 1e6)), blocks, new Vector3d(100 * id, 0, 0), new Quaterniond(), NONE, NONE);
    }

    private static Thrusters skiff() {
        Thrusters all = new Thrusters().add(0, 2, 1, THRUSTER, 1, 0, 0, 1).add(0, 2, 5, THRUSTER, 1, 0, 0, 1);
        for (int x : new int[] {1, 5, 8, 12}) {
            all.add(x, 0, 1, LIFT, 0, 1, 0, 1).add(x, 0, 5, LIFT, 0, 1, 0, 1);
        }
        for (int x : new int[] {1, 12}) {
            all.add(x, 2, 0, JET, 0, 0, 1, 1).add(x, 2, 6, JET, 0, 0, 1, 1);
        }
        return all;
    }

    private static Flown fly(EngineWorld world, long id, Order order, int ticks) throws EngineFault {
        for (int i = 0; i < ticks; i++) {
            world.order(id, order);
            world.tick();
        }
        return world.tick().flown();
    }

    @Test
    void aSkiffFliesAndTellsWhatHerThrustersDo() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
            launch(world, 3);
            launch(world, 7);
            launch(world, 9);
            assertEquals(0, world.tick().flown().count());
            // In the very tick in which she joined, and only two of three.
            int[] groups = world.setThrusters(7, 0, skiff());
            world.setThrusters(9, 0, skiff());
            assertEquals(14, Arrays.stream(groups).distinct().count());
            Order order = new Order();
            order.port = 1;
            order.starboard = 1;
            order.bowUp = 0.01;
            for (int i = 0; i < 40; i++) {
                world.order(7, order);
                world.tick();
            }
            world.order(7, order);
            EngineWorld.Ships ships = world.tick();
            assertTrue(ships.velocity(1, new Vector3d()).x > 5, "she goes ahead");
            Flown flown = ships.flown();
            assertEquals(2, flown.count());
            assertEquals(7, flown.id(0));
            assertEquals(9, flown.id(1));
            assertEquals(14, flown.groups(0));
            assertTrue(flown.push(0) > 0.3 && flown.push(1) < 0.01, flown.push(0) + ", " + flown.push(1));
            assertTrue(flown.lift(0) > 0.1 && flown.reserve(0) > 1 && flown.turn(0) < 0.1);
            assertTrue(flown.brake(0) > 1 && flown.brakesAfter(0) > 0 && flown.kilowatts(0) > 100);
            Order levers = flown.levers(0, new Order());
            assertEquals(1, levers.port);
            assertEquals(1, levers.starboard);
            assertEquals(0, levers.wheel);
            assertEquals(EngineWorld.AMIDSHIPS, levers.lift);
            assertEquals(0.01, levers.bowUp);
            float ahead = 0;
            for (int g = 0; g < flown.groups(0); g++) {
                int thruster = 0;
                while (groups[thruster] != flown.group(0, g)) {
                    thruster++;
                }
                Vector3f push = flown.push(0, g, new Vector3f());
                if (thruster < 2) {
                    ahead += push.x;
                    assertTrue(flown.share(0, g) > 0.5, "engine " + thruster);
                    assertEquals(new Vector3f(0.5f, 2.5f, thruster == 0 ? 1.5f : 5.5f), flown.middle(0, g, new Vector3f()));
                }
            }
            assertTrue(ahead > 1e6, "the engines push with " + ahead);
            assertThrows(IndexOutOfBoundsException.class, () -> flown.id(2));
            assertThrows(IndexOutOfBoundsException.class, () -> flown.group(0, 14));
        }
    }

    @Test
    void aControlHoldsHerWhenACoreBreaksAndABoundStopsHer() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
            launch(world, 1);
            world.setThrusters(1, 0, skiff());
            Order order = new Order();
            order.generation = 2;
            order.people = EngineWorld.People.FAE;
            order.ahead = 1;
            assertEquals(2, fly(world, 1, order, 100).generation(0));
            world.damage(1, new Edits().set(1, 0, 5, 0));
            Flown flown = fly(world, 1, order.bound(3, 0, 2), 200);
            assertEquals(13, flown.groups(0));
            Vector3d velocity = world.tick().velocity(0, new Vector3d());
            assertTrue(velocity.x < 2.5 && Math.abs(velocity.y) < 0.3, velocity::toString);
            // The empty cell is left out when all are named again.
            assertEquals(-1, world.setThrusters(1, 0, skiff())[CORE]);
            double[] none = new double[14];
            world.setPower(1, none);
            order.noBound();
            fly(world, 1, order, 20);
            assertTrue(world.tick().velocity(0, new Vector3d()).y < -5, "without power she falls");
            assertEquals(0, world.setThrusters(1, 0, new Thrusters()).length);
            assertEquals(0, world.tick().flown().count());
        }
    }

    @Test
    void whatCannotBeIsRefusedAndTheWorldGoesOn() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
            launch(world, 1);
            assertThrows(IllegalArgumentException.class, () -> world.setThrusters(2, 0, skiff()));
            assertThrows(IllegalArgumentException.class, () -> world.setThrusters(1, 4, skiff()));
            assertThrows(IllegalArgumentException.class, () -> world.setPower(1, new double[14]));
            assertThrows(IllegalArgumentException.class, () -> world.setThrusters(1, 0, new Thrusters().add(0, 0, 0, 77, 1, 0, 0, 1)));
            assertThrows(IllegalArgumentException.class, () -> new Thrusters().add(0, 0, 0, 1, 1, 1, 0, 1));
            assertThrows(IllegalArgumentException.class, () -> new Thrusters().add(0, 0, 0, 1, 1, 0, 0, Double.NaN));
            world.setThrusters(1, 0, skiff());
            assertThrows(IllegalArgumentException.class, () -> world.setPower(1, new double[13]));
            Order order = new Order();
            order.wheel = 1.5;
            assertThrows(IllegalArgumentException.class, () -> world.order(1, order));
            order.wheel = 0;
            order.lift = -0.5;
            assertThrows(IllegalArgumentException.class, () -> world.order(1, order));
            order.lift = 0.5;
            order.generation = 4;
            assertThrows(IllegalArgumentException.class, () -> world.order(1, order));
            order.generation = 0;
            assertThrows(IllegalArgumentException.class, () -> order.bound(0, 0, 1));
            world.order(1, order);
            assertThrows(IllegalArgumentException.class, () -> world.order(1, order), "one helm a tick");
            assertThrows(IllegalArgumentException.class, () -> world.steer(1, NONE, new Quaterniond(), 1, 1, 1));
            assertEquals(1, world.tick().flown().count());
            world.order(1, order);
            world.remove(1);
            assertEquals(0, world.tick().flown().count());
        }
    }

    /** An order that can no longer be carried out must not stop the ticks of all others. */
    @Test
    void anOrderWithoutThrustersNeverReachesTheEngine() throws EngineFault {
        try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
            launch(world, 1);
            launch(world, 2);
            Order order = new Order();
            assertThrows(IllegalArgumentException.class, () -> world.order(1, order));
            world.setThrusters(1, 0, skiff());
            world.push(1, NONE, NONE);
            world.order(1, order);
            world.push(2, new Vector3d(7, 2.5, 3.5), new Vector3d(4.9e6, 0, 0));
            world.edit(2, new Edits().set(0, 0, 0, 0));
            world.setThrusters(1, 0, new Thrusters());
            assertThrows(IllegalArgumentException.class, () -> world.order(1, order));
            // Something else may take the helm instead.
            world.steer(1, NONE, new Quaterniond(), 5, 1, 1);
            EngineWorld.Ships ships = world.tick();
            assertEquals(0, ships.velocity(0, new Vector3d()).y, 0.1);
            assertEquals(489, ships.blocks(1));
            assertTrue(ships.velocity(1, new Vector3d()).x > 9);
            assertThrows(IllegalArgumentException.class, () -> world.setPower(1, new double[EngineWorld.MAX_THRUSTERS + 1]));
        }
    }

    /** Named by the same numbers as the levers are on the wheel: that nobody has mixed up two of them. */
    @Test
    void everyLeverDoesItsOwnWork() throws EngineFault {
        double[][] seen = new double[6][];
        for (int lever = 0; lever < 6; lever++) {
            try (EngineWorld world = EngineWorld.open(1, 0, 0, false)) {
                launch(world, 0);
                world.setThrusters(0, 0, skiff());
                Order order = new Order();
                order.generation = lever >= 2 ? 2 : 0;
                order.wheel = lever == 0 ? 1 : 0;
                order.lift = lever == 1 ? 1 : EngineWorld.AMIDSHIPS;
                order.ahead = lever == 2 ? 1 : 0;
                order.toStarboard = lever == 3 ? 1 : 0;
                order.climb = lever == 4 ? 1 : 0;
                order.turnToStarboard = lever == 5 ? 1 : 0;
                fly(world, 0, order, 80);
                EngineWorld.Ships ships = world.tick();
                Vector3d moves = ships.velocity(0, new Vector3d());
                seen[lever] = new double[] {moves.x, moves.y, moves.z, ships.spin(0, new Vector3d()).y};
            }
        }
        // Ahead, up, to starboard, and turning against the sun or with it.
        int[] most = new int[6];
        double[] signs = new double[6];
        for (int lever = 0; lever < 6; lever++) {
            double[] by = seen[lever].clone();
            by[3] *= 10;
            for (int i = 1; i < 4; i++) {
                most[lever] = Math.abs(by[i]) > Math.abs(by[most[lever]]) ? i : most[lever];
            }
            signs[lever] = Math.signum(by[most[lever]]);
        }
        String all = Arrays.deepToString(seen);
        assertArrayEquals(new int[] {3, 1, 0, 2, 1, 3}, most, all);
        assertArrayEquals(new double[] {-1, 1, 1, 1, 1, -1}, signs, all);
    }
}
