package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.module.Moved.Pose;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/** People about a turret house of 18 x 15 x 5 that turns, on level ground and on a ship that rolls, climbs and turns as well. */
class MovedTest {
    /** A house as its model has it, a step for each course. */
    private static final List<AABB> HOUSE = List.of(new AABB(-7.5, 0, -8.5, 7.5, 3, 9.5), new AABB(-6.5, 3, -6.5, 6.5, 4, 8.5), new AABB(-5.5, 4, -6.5, 5.5, 5, 6.5));
    private static final double A_TICK = 0.75;   // degrees; 15 a second

    /** Blocks that stand in a frame of their own, that of the ship. Somebody is upright in the world, so aboard they are a turned box. */
    private record Blocks(List<AABB> all) implements Moved.World {
        @Override
        public Vec3 go(AABB person, Vec3 way) {
            double y = Shapes.collide(Direction.Axis.Y, person, shapes(), way.y);
            person = person.move(0, y, 0);
            boolean first = Math.abs(way.x) < Math.abs(way.z);
            double x = 0, z = 0;
            for (int i = 0; i < 2; i++) {
                if (first == (i == 0)) {
                    z = Shapes.collide(Direction.Axis.Z, person, shapes(), way.z);
                    person = person.move(0, 0, z);
                } else {
                    x = Shapes.collide(Direction.Axis.X, person, shapes(), way.x);
                    person = person.move(x, 0, 0);
                }
            }
            return new Vec3(x, y, z);
        }

        private List<VoxelShape> shapes() {
            return all.stream().map(Shapes::create).toList();
        }

        boolean cuts(AABB person) {
            AABB in = person.deflate(1e-5);
            return all.stream().anyMatch(in::intersects);
        }
    }

    private static AABB person(double x, double y, double z) {
        return new AABB(x - 0.3, y, z - 0.3, x + 0.3, y + 1.8, z + 0.3);
    }

    private static Pose turned(double degrees) {
        return new Pose(new Vector3d(), new Quaterniond().rotateY(Math.toRadians(degrees)));
    }

    /** Somebody standing still keeps their spot on the roof, also after a whole turn and while the ship itself turns, tilts and flies. */
    @Test
    void whoStandsStillKeepsTheirSpot() {
        for (boolean flying : new boolean[] {false, true}) {
            Blocks none = new Blocks(List.of());
            double worst = 0, jitter = 0;
            for (double spot : new double[] {0, 4, 6.2}) {
                Pose pose = turned(0);
                AABB at = person(spot * 0.8, 5, spot);
                Vec3 first = pose.in(feet(at)), before = first;
                for (int tick = 1; tick <= 480; tick++) {
                    double s = tick / 20.0;
                    Quaterniond ship = flying ? new Quaterniond().rotateY(0.1 * s).rotateX(0.15 * Math.sin(s)).rotateZ(0.12 * Math.sin(0.7 * s)) : new Quaterniond();
                    Pose next = new Pose(flying ? new Vector3d(8 * s, 2 * Math.sin(s), 3 * s) : new Vector3d(), ship.rotateY(Math.toRadians(A_TICK * tick)));
                    Vec3 moved = Moved.carry(none, List.of(new Moved.Moving(HOUSE, pose, next)), at);
                    assertTrue(moved != null, "nothing is in the way");
                    at = at.move(moved);
                    at = at.move(Moved.walk(none, next.of(HOUSE), at, new Vec3(0, -0.0784, 0)));   // gravity
                    pose = next;
                    Vec3 now = pose.in(feet(at));
                    worst = Math.max(worst, now.multiply(1, 0, 1).distanceTo(first.multiply(1, 0, 1)));
                    jitter = Math.max(jitter, now.distanceTo(before));
                    before = now;
                    assertTrue(Moved.on(pose.of(HOUSE), at), "they must stay on the roof, tick " + tick + (flying ? " in flight" : ""));
                }
            }
            System.out.printf("%s: off their spot at most %.4f, from tick to tick %.4f%n", flying ? "in flight" : "on the ground", worst, jitter);
            assertTrue(worst < (flying ? 0.5 : 0.05), "off by " + worst);
        }
    }

    private static Vec3 feet(AABB person) {
        return new Vec3(person.getCenter().x, person.minY, person.getCenter().z);
    }

    /** Hundreds of people run about at random between the house and walls. Nobody is ever inside anything, and a stopped house can go on. */
    @Test
    void nobodyIsSqueezed() {
        int carried = 0, pushed = 0, stopped = 0, turned = 0;
        double farthest = 0;
        for (int seed = 0; seed < 300; seed++) {
            Random random = new Random(seed);
            List<AABB> walls = new ArrayList<>(List.of(new AABB(-40, -1, -40, 40, 0, 40)));
            for (int i = 0; i < 14; i++) {
                double turn = random.nextDouble() * 7, far = 12.5 + random.nextDouble() * 1.4;   // some leave less room than a person needs
                int x = (int) Math.floor(Math.cos(turn) * far), z = (int) Math.floor(Math.sin(turn) * far);
                AABB wall = new AABB(x, 0, z, x + 1 + random.nextInt(4), 1 + random.nextInt(4), z + 1 + random.nextInt(4));
                double nx = Math.max(wall.minX, Math.min(0, wall.maxX)), nz = Math.max(wall.minZ, Math.min(0, wall.maxZ));
                if (nx * nx + nz * nz > 12.15 * 12.15) {   // else the house itself would hit it
                    walls.add(wall);
                }
            }
            Blocks world = new Blocks(walls);
            double angle = 0;
            int way = random.nextBoolean() ? 1 : -1;
            AABB at = random.nextBoolean() ? person(random.nextInt(10) - 5, 5, random.nextInt(12) - 6) : null;
            while (at == null || world.cuts(at) || Moved.cuts(turned(angle).of(HOUSE), at)) {
                double turn = random.nextDouble() * 7, far = 8 + random.nextDouble() * 6;
                at = person(Math.cos(turn) * far, 0, Math.sin(turn) * far);
            }
            double fall = 0, heading = random.nextDouble() * 7;
            for (int tick = 0; tick < 600; tick++) {
                way = random.nextInt(200) == 0 ? -way : way;
                Pose from = turned(angle), to = turned(angle + way * A_TICK);
                boolean on = Moved.on(from.of(HOUSE), at);
                Vec3 moved = Moved.carry(world, List.of(new Moved.Moving(HOUSE, from, to)), at);
                if (moved == null) {
                    stopped++;
                } else {
                    angle += way * A_TICK;
                    turned++;
                    carried += on ? 1 : 0;
                    pushed += !on && moved.lengthSqr() > 0 ? 1 : 0;
                    farthest = Math.max(farthest, moved.length());
                    at = at.move(moved);
                }
                List<Turned> boxes = turned(angle).of(HOUSE);
                heading = random.nextInt(15) == 0 ? random.nextDouble() * 7 : heading;
                boolean ground = on || world.go(at, new Vec3(0, -0.02, 0)).y > -0.02;
                fall = ground && random.nextInt(20) == 0 ? 0.42 : ground ? -0.0784 : (fall - 0.08) * 0.98;
                double speed = random.nextInt(8) == 0 ? 0 : 0.28;
                AABB before = at;
                at = at.move(Moved.walk(world, boxes, at, new Vec3(Math.cos(heading) * speed, fall, Math.sin(heading) * speed)));
                assertTrue(at.getMinPosition().distanceTo(before.getMinPosition()) < Math.hypot(speed, fall) + 0.25, "thrown, seed " + seed + " tick " + tick);
                assertTrue(!world.cuts(at), "in a wall, seed " + seed + " tick " + tick);
                assertTrue(!Moved.cuts(boxes, at), "in the house, seed " + seed + " tick " + tick);
            }
        }
        System.out.printf("carried %d ticks, pushed %d, stopped %d of %d, farthest push in a tick %.3f%n", carried, pushed, stopped, stopped + turned, farthest);
        assertTrue(carried > 1000 && pushed > 1000 && stopped > 100, "all three must have happened");
        assertTrue(farthest < 0.3, "a push must be gentle, not " + farthest);
    }

    /** A floor slides 22 blocks, slowly or in 0.73 s, among walls that stand in people's way but not in its own. */
    @Test
    void aSlidingFloorLeavesNobodyInsideAnything() {
        List<AABB> floor = List.of(new AABB(-4.5, 0, -5.5, 4.5, 1, 5.5));
        for (double speed : new double[] {22 / 160.0, 22 / 14.6}) {
            int along = 0, stopped = 0, ticks = 0;
            for (int seed = 0; seed < 300; seed++) {
                Random random = new Random(seed);
                List<AABB> walls = new ArrayList<>(List.of(new AABB(-100, -1, -100, 130, 0, 100), new AABB(26.7 + random.nextDouble() * 0.6, 0, -8, 28, 4, 8)));
                for (int i = 0; i < 5; i++) {
                    double x = 5 + random.nextInt(18), z = random.nextInt(11) - 6;
                    walls.add(new AABB(x, 1 + random.nextInt(3), z, x + 1, 4, z + 1 + random.nextInt(4)));   // hangs over the floor
                }
                Blocks world = new Blocks(walls);
                double slid = 0;
                AABB at = null;
                while (at == null || world.cuts(at) || Moved.cuts(slid(0).of(floor), at)) {
                    boolean top = random.nextBoolean();
                    at = person(top ? random.nextDouble() * 8 - 4 : 5 + random.nextDouble() * 21, top ? 1 : 0, random.nextDouble() * 10 - 5);
                }
                double fall = 0, heading = random.nextDouble() * 7, pace = random.nextBoolean() ? 0.28 : 0;
                for (int tick = 0; tick < 200; tick++, ticks++) {
                    double next = Math.min(22, slid + speed);
                    boolean on = Moved.on(slid(slid).of(floor), at);
                    Vec3 moved = Moved.carry(world, List.of(new Moved.Moving(floor, slid(slid), slid(next))), at);
                    if (moved == null) {
                        stopped++;
                    } else {
                        slid = next;
                        at = at.move(moved);
                        along += on && moved.x > 0 ? 1 : 0;
                    }
                    boolean ground = on || world.go(at, new Vec3(0, -0.02, 0)).y > -0.02;
                    fall = ground && random.nextInt(20) == 0 ? 0.42 : ground ? -0.0784 : (fall - 0.08) * 0.98;
                    at = at.move(Moved.walk(world, slid(slid).of(floor), at, new Vec3(Math.cos(heading) * pace, fall, Math.sin(heading) * pace)));
                    assertTrue(!world.cuts(at) && !Moved.cuts(slid(slid).of(floor), at) && at.minY > -0.01, "inside something at " + at + ", seed " + seed + " tick " + tick);
                }
            }
            System.out.printf("floor at %.2f a tick: went along %d ticks, stopped %d of %d%n", speed, along, stopped, ticks);
            assertTrue(along > 300, "people must have gone along");
        }
    }

    private static Pose slid(double far) {
        return new Pose(new Vector3d(far, 0, 0), new Quaterniond());
    }

    /** Somebody whose computer was late is a little inside, before a wall. They can walk out and do not get deeper. */
    @Test
    void whoIsCaughtCanWalkOut() {
        Blocks wall = new Blocks(List.of(new AABB(8, 0, -3, 9, 3, 3)));
        AABB caught = person(7.7, 0, 0);
        List<Turned> boxes = turned(0).of(HOUSE);
        assertTrue(Moved.cuts(boxes, caught), "they are inside");
        assertTrue(Moved.walk(wall, boxes, caught, new Vec3(-0.1, 0, 0)).x == 0, "not deeper");
        assertTrue(Moved.walk(wall, boxes, caught, new Vec3(0, 0, 0.2)).z > 0.19, "but along the wall");
    }

    /** Only feet at the top of a box count as standing: not somebody deep in it, beside it or high above. */
    @Test
    void whoIsInABoxDoesNotStandOnIt() {
        List<Turned> tall = new Pose(new Vector3d(), new Quaterniond()).of(List.of(new AABB(-5, 0, -5, 5, 10, 5)));
        for (double y : new double[] {9.8, 9.99, 10, 10.2}) {
            assertTrue(Moved.stands(tall, person(0, y, 0), 0.3), "at " + y);
        }
        for (double y : new double[] {0, 6, 9.6, 10.4, 12}) {
            assertTrue(!Moved.stands(tall, person(0, y, 0), 0.3), "at " + y);
        }
        assertTrue(!Moved.stands(tall, person(5.4, 10, 0), 0.3), "beside it");
    }

    /** A way that nobody can follow ends at once, and says so. */
    @Test
    void aWayWithoutMeasureIsNotWalked() {
        Blocks none = new Blocks(List.of());
        Pose here = new Pose(new Vector3d(), new Quaterniond());
        for (double far : new double[] {65, 6e8, Double.MAX_VALUE, Double.POSITIVE_INFINITY, Double.NaN}) {
            assertTrue(Moved.carry(none, List.of(new Moved.Moving(HOUSE, here, new Pose(new Vector3d(far, 0, 0), new Quaterniond()))), person(0, 5, 0)) == null, "went " + far);
        }
    }

    /**
     * Aboard, walled in on a deck, a barrel comes down on somebody. The server sees a player a tick late and so a little in a wall; that is
     * no leave to press them through the deck, and the barrel has to stop.
     */
    @Test
    void whoIsWalledInIsNotPressedThroughTheDeck() {
        List<AABB> barrel = List.of(new AABB(-0.6, 0, -6, 0.6, 1.2, 6));
        for (double tilt = -0.12; tilt < 0.13; tilt += 0.04) {
            Pose ship = new Pose(new Vector3d(100, 80, -30), new Quaterniond().rotateZ(tilt).rotateX(tilt / 2));
            List<Turned> deck = ship.of(List.of(new AABB(0, -1, 0, 1, 0, 1))), blocks = new ArrayList<>(deck);
            blocks.addAll(ship.of(List.of(new AABB(1, 0, 0, 2, 2, 1), new AABB(-1, 0, 0, 0, 2, 1), new AABB(0, 0, 1, 1, 2, 2), new AABB(0, 0, -1, 1, 2, 0),
                new AABB(1, -1, 0, 2, 0, 1), new AABB(-1, -1, 0, 0, 0, 1), new AABB(0, -1, 1, 1, 0, 2), new AABB(0, -1, -1, 1, 0, 0))));
            Moved.World solid = (person, way) -> Moved.walk((p, w) -> w, blocks, person, way);
            for (double in = -0.45; in < 0.46; in += 0.05) {
                Vec3 feet = ship.out(new Vec3(0.5 + in, 0.05, 0.5));
                AABB at = person(feet.x, feet.y, feet.z);
                boolean stopped = false;
                for (double high = 2.4; high > 0.8 && !stopped; high -= 0.26) {
                    Moved.Moving part = new Moved.Moving(barrel, ship.with(new Vector3d(0.5, high, 0.5), new Quaterniond()), ship.with(new Vector3d(0.5, high - 0.26, 0.5), new Quaterniond()));
                    Vec3 went = Moved.carry(solid, List.of(part), at);
                    stopped = went == null;
                    at = went == null ? at : at.move(went);
                    double sunk = Moved.deep(deck, at);
                    assertTrue(sunk < 0.05, "tilt " + tilt + ", " + in + " from the middle, barrel at " + high + ": " + sunk + " in the deck");
                }
                assertTrue(stopped, "tilt " + tilt + ", " + in + " from the middle: the barrel went down on them");
            }
        }
    }

    /** The game's own blocks know nothing of a ship's deck. Who has a part over them, just before the machine waits, is not pushed through it. */
    @Test
    void whoStandsStillUnderAPartIsNotPushedThroughTheDeck() {
        Blocks world = new Blocks(List.of());
        List<Turned> deck = new Pose(new Vector3d(), new Quaterniond().rotateZ(0.05)).of(List.of(new AABB(-5, -1, -5, 5, 0, 5)));
        Moved.World ship = (person, way) -> Moved.walk((p, w) -> w, deck, person, way);
        List<Turned> part = new Pose(new Vector3d(), new Quaterniond()).of(List.of(new AABB(-4, 1.5, -4, 4, 3, 4)));
        assertTrue(Moved.walk(world, ship, part, person(0, 0.02, 0), new Vec3(0, -0.01, 0)).y > -0.02, "through the deck");
        assertEquals(-0.01, Moved.walk(world, world, part, person(0, 0.02, 0), new Vec3(0, -0.01, 0)).y, 1e-9, "where there is no deck they are not thrown out either");
        assertEquals(-0.4, Moved.walk(world, world, part, person(0, 0.02, 0), new Vec3(0, -0.4, 0)).y, 1e-9, "but may go out below");
    }

    /** Free ways come back to the last digit, far from the origin too. */
    @Test
    void aFreeWayIsNotABump() {
        Blocks none = new Blocks(List.of());
        Pose far = new Pose(new Vector3d(80.5, -29, 1000.5), new Quaterniond().rotateY(0.4));
        for (Vec3 way : List.of(new Vec3(0, 0.42, 0), new Vec3(0.21, 0.3332, -0.13), new Vec3(0.1, 0.2481, 0.3))) {
            Vec3 went = Moved.walk(none, far.of(HOUSE), person(81.3, -24, 1001.1), way);
            assertTrue(went.equals(way), way + " became " + went);
        }
    }

    /** Who crouches stays down under a part until there is room, also if they touch it already. Who stands is not made to crouch, wherever in the world. */
    @Test
    void nobodyStandsUpIntoAPart() {
        AABB low = person(0, 0, 0).setMaxY(1.5);
        for (double under : new double[] {1.3, 1.48, 1.5, 1.6, 1.78}) {
            List<Turned> press = turned(0).of(List.of(new AABB(-4, under, -4, 4, 3, 4)));
            assertTrue(Moved.over(press, low, 1.8), "a press at " + under);
            assertTrue(!Moved.over(press, person(0, 0, 0), 1.8f), "who stands under a press at " + under);
        }
        assertTrue(!Moved.over(turned(0).of(List.of(new AABB(-4, 1.8, -4, 4, 3, 4))), low, 1.8), "there is room");
        assertTrue(!Moved.over(turned(0).of(List.of(new AABB(0.29, 0, -4, 4, 1.4, 4))), low, 1.8), "what only touches the side leaves room above");
        Random random = new Random(7);
        int up = 0, down = 0;
        for (int i = 0; i < 20_000; i++) {
            Vector3d at = new Vector3d(random.nextInt(-30_000_000, 30_000_000), random.nextInt(-60, 300) + random.nextDouble(), random.nextInt(-30_000_000, 30_000_000));
            Pose pose = new Pose(at, new Quaterniond().rotateYXZ(random.nextDouble(6.3), random.nextGaussian() * 0.2, random.nextGaussian() * 0.2));
            double x = random.nextDouble(-2, 1), y = random.nextDouble(-1, 2), z = random.nextDouble(-2, 1);
            AABB own = new AABB(x, y, z, x + random.nextDouble(0.2, 3), y + random.nextDouble(0.2, 3), z + random.nextDouble(0.2, 3));
            List<Turned> box = pose.of(List.of(own));
            AABB stands = new AABB(at.x - 0.3f, at.y, at.z - 0.3f, at.x + 0.3f, at.y + 1.8f, at.z + 0.3f), crouches = stands.setMaxY(at.y + 1.5f);      // as the game makes them
            assertTrue(!Moved.over(box, stands, 1.8f), "made to crouch at " + at);
            boolean over = Moved.over(box, crouches, 1.8f), in = false, near = false;
            for (int k = 0; k < 7 * 7 * 7; k++) {      // points of what they would add, each by itself
                Vec3 point = pose.in(new Vec3(stands.minX + k % 7 * 0.1, stands.minY + 1.5 + k / 7 % 7 * 0.05, stands.minZ + k / 49 * 0.1));
                in |= own.deflate(2 * Moved.PLAY).contains(point);
                near |= own.inflate(0.1).contains(point);
            }
            assertTrue(over || !in, "stands up into the box at " + at);
            assertTrue(!over || near, "stays down though nothing is above at " + at);
            down += over ? 1 : 0;
            up += over ? 0 : 1;
        }
        assertTrue(up > 2_000 && down > 2_000, up + " up, " + down + " down");
    }

    @Test
    void whatItCosts() {
        Blocks none = new Blocks(List.of());
        List<AABB> boxes = List.of(HOUSE.get(0), new AABB(-5, 5, -6, 5, 6, 6), new AABB(-1, 2, 9, 1, 4, 14), new AABB(-1, 2, 14, 1, 4, 20), new AABB(-1, 2, 20, 1, 4, 26), new AABB(-9, 0, -3, -7.5, 3, 3));
        long start = 0;
        for (int i = 0; i < 60_000; i++) {
            if (i == 20_000) {
                start = System.nanoTime();
            }
            Pose from = turned(i * A_TICK), to = turned((i + 1) * A_TICK);
            AABB at = person(4, 5, 4);
            Moved.carry(none, List.of(new Moved.Moving(boxes, from, to)), at);
            Moved.walk(none, to.of(boxes), at, new Vec3(0.2, -0.08, 0));
        }
        System.out.printf("one person and one turret of 6 boxes: %.1f us a tick%n", (System.nanoTime() - start) / 40_000 / 1000.0);
    }
}
