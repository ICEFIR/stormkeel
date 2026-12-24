package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.module.Moved.Moving;
import dev.projectneutron.neutron.module.Moved.Pose;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/** People about a gun of four parts that ride on each other: a house turns, its cradle lifts two barrels, each barrel recoils. */
class GunPeopleTest {
    private static final List<AABB> HOUSE = List.of(new AABB(-7, 0, -8, 7, 3, 9), new AABB(-5, 3, -6, 5, 5, 6)), CRADLE = List.of(new AABB(-4, -1, -8, 4, 2, 1)),
        BARREL = List.of(new AABB(-0.75, -0.75, -21, 0.75, 0.75, -4));
    private static final Moved.World DECK = (person, way) -> new Vec3(way.x, Math.max(way.y, -person.minY), way.z);   // flat and free, at height 0

    /** Yaw and lift in degrees, each barrel's way back in blocks. */
    private record Stand(double yaw, double lift, double left, double right) {}

    private static Pose on(Pose parent, Vec3 hinge, Quaterniond turn) {
        Vec3 at = parent.out(hinge);
        return new Pose(new Vector3d(at.x, at.y, at.z), new Quaterniond(parent.turn()).mul(turn));
    }

    private static List<Pose> poses(Pose ship, Stand s) {
        Pose house = on(ship, Vec3.ZERO, new Quaterniond().rotateY(Math.toRadians(s.yaw))), cradle = on(house, new Vec3(0, 2, -5), new Quaterniond().rotateX(Math.toRadians(s.lift)));
        return List.of(house, cradle, on(cradle, new Vec3(-2, 0, s.left), new Quaterniond()), on(cradle, new Vec3(2, 0, s.right), new Quaterniond()));
    }

    private static List<Moving> gun(Pose shipBefore, Stand before, Pose ship, Stand now) {
        List<Pose> from = poses(shipBefore, before), to = poses(ship, now);
        List<List<AABB>> boxes = List.of(HOUSE, CRADLE, BARREL, BARREL);
        List<Moving> out = new ArrayList<>();
        for (int i = 0; i < boxes.size(); i++) {
            out.add(new Moving(boxes.get(i), from.get(i), to.get(i)));
        }
        return out;
    }

    private static final Pose STILL = new Pose(new Vector3d(), new Quaterniond());

    private static AABB person(Vec3 feet) {
        return new AABB(feet.x - 0.3, feet.y, feet.z - 0.3, feet.x + 0.3, feet.y + 1.8, feet.z + 0.3);
    }

    private static Vec3 feet(AABB person) {
        return new Vec3(person.getCenter().x, person.minY, person.getCenter().z);
    }

    private static List<Turned> now(List<Moving> gun) {
        return gun.stream().flatMap(part -> part.to().of(part.boxes()).stream()).toList();
    }

    /** 15 degrees a second round, 8 up, a kick of 2 blocks within 3 ticks and 40 ticks home. */
    private static Stand at(int tick) {
        double lift = 12.5 - 12.5 * Math.cos(tick * 0.032);
        int left = Math.floorMod(tick, 90), right = Math.floorMod(tick + 45, 90);
        return new Stand(tick * 0.75, lift, kick(left), kick(right));
    }

    private static double kick(int t) {
        return t < 3 ? 2 * t / 3.0 : t < 43 ? 2 * (43 - t) / 40.0 : 0;
    }

    @Test
    void whoStandsOnAPartStaysOnTheirSpotOfThatPart() {
        for (boolean flying : new boolean[] {false, true}) {
            // part, and a spot on its top as the part itself has it
            for (Object[] spot : new Object[][] {{0, new Vec3(3, 5, 3)}, {0, new Vec3(-6, 3, 8)}, {2, new Vec3(0, 0.75, -15)}, {3, new Vec3(0.2, 0.75, -20)}}) {
                int part = (int) spot[0];
                Vec3 mine = (Vec3) spot[1];
                Stand rest = new Stand(0, 0, 0, 0), before = rest;
                Pose ship = STILL;
                AABB at = person(poses(ship, rest).get(part).out(mine));
                double off = 0, step = 0;
                Vec3 last = mine;
                for (int tick = 1; tick <= 200; tick++) {   // turns and lifts to 9 degrees; from there on people slide off, see below
                    double s = tick / 20.0;
                    Pose next = !flying ? STILL : new Pose(new Vector3d(8 * s, Math.sin(s), 3 * s), new Quaterniond().rotateY(0.1 * s).rotateX(0.1 * Math.sin(s)));
                    Stand now = new Stand(tick * 0.75, Math.min(9, tick * 0.2), 0, 0);
                    List<Moving> gun = gun(ship, before, next, now);
                    at = at.move(Moved.carry((p, w) -> w, gun, at));
                    Vec3 here = gun.get(part).to().in(feet(at));
                    off = Math.max(off, here.distanceTo(mine));
                    step = Math.max(step, here.distanceTo(last));
                    last = here;
                    ship = next;
                    before = now;
                }
                String what = "on part " + part + (flying ? " in flight" : "");
                assertTrue(off < 0.35 && step < 0.03, what + ": off " + off + ", a step of " + step);
                System.out.printf("%s: off their spot at most %.3f, from tick to tick %.4f%n", what, off, step);
            }
        }
    }

    /** All at once and people everywhere: under the barrels, beside them, on the roof. Nobody ends in a part, unless the gun is told to wait. */
    @Test
    void nobodyIsLeftInsideAnyPart() {
        Random random = new Random(1);
        int waited = 0, pushed = 0, ticks = 0;
        double farthest = 0;
        for (int k = 0; k < 500; k++) {
            int start = random.nextInt(2000);
            Stand before = at(start);
            Vec3 feet = new Vec3(random.nextDouble() * 50 - 25, random.nextInt(3) * 2.6, random.nextDouble() * 50 - 25);
            AABB at = person(feet);
            if (Moved.cuts(now(gun(STILL, before, STILL, before)), at)) {
                continue;
            }
            for (int tick = start + 1; tick < start + 120; tick++, ticks++) {
                Stand now = at(tick);
                List<Moving> gun = gun(STILL, before, STILL, now);
                Vec3 moved = Moved.carry(DECK, gun, at);
                if (moved == null) {
                    waited++;
                    break;   // here the gun waits, which its foot has to do
                }
                at = at.move(moved);
                pushed += moved.lengthSqr() > 0 ? 1 : 0;
                farthest = Math.max(farthest, moved.length());
                assertTrue(!Moved.cuts(now(gun), at), "in a part at tick " + tick + " of " + k + ", " + feet(at));
                assertTrue(at.minY > -1e-6, "under the deck at tick " + tick);
                Vec3 fall = Moved.walk(DECK, now(gun), at, new Vec3(0, -0.4, 0));
                at = at.move(fall);
                assertTrue(!Moved.cuts(now(gun), at), "fell into a part at tick " + tick + " of " + k);
                before = now;
            }
        }
        System.out.printf("moved in %d of %d ticks, waited %d times, farthest in a tick %.2f%n", pushed, ticks, waited, farthest);
        assertTrue(pushed > 2000 && waited < 60, pushed + " times moved, " + waited + " times no room");
        assertTrue(farthest < 1.6, "thrown " + farthest + " blocks in one tick");
    }

    /** Who stands under a barrel that comes down has no room: the gun waits, and nobody is pressed into the deck. */
    @Test
    void whoIsUnderACloserBarrelStopsIt() {
        List<AABB> low = List.of(new AABB(-0.75, -0.75, -21, 0.75, 0.75, -4));
        Moved.World walled = (person, way) -> new Vec3(0, Math.max(way.y, -person.minY), 0);   // walls on every side
        AABB at = person(new Vec3(0, 0, -15));
        double lift = 6;
        for (int i = 0; i < 100; i++, lift -= 0.2) {
            Pose from = new Pose(new Vector3d(0, 2, 0), new Quaterniond().rotateX(Math.toRadians(lift))), to = new Pose(new Vector3d(0, 2, 0), new Quaterniond().rotateX(Math.toRadians(lift - 0.2)));
            Vec3 moved = Moved.carry(walled, List.of(new Moving(low, from, to)), at);
            if (moved == null) {
                assertTrue(!Moved.cuts(from.of(low), at), "until then it must not touch them");
                return;
            }
            assertEquals(0, moved.length(), 1e-9, "nothing moves them");
        }
        throw new AssertionError("the barrel came down on them");
    }

    /** Beside a barrel, walled in on three sides: the nearest room is found, on a floor, and never in a wall or a part. */
    @Test
    void whoHasNoRoomIsPutToTheNearestOne() {
        List<Turned> barrel = new Pose(new Vector3d(0, 1, 0), new Quaterniond()).of(BARREL);
        AABB stuck = person(new Vec3(0.6, 0, -15));
        assertTrue(Moved.cuts(barrel, stuck), "they stand in it");
        AABB wall = new AABB(1, 0, -20, 4, 3, -10);   // on the near side, three thick
        Vec3 way = Moved.nearestRoom(DECK, at -> at.minY > -1e-6 && !at.intersects(wall), barrel, stuck, 6);
        AABB there = stuck.move(way);
        assertTrue(!Moved.cuts(barrel, there) && !there.intersects(wall) && there.minY >= -1e-6, "put to " + feet(there));
        assertTrue(way.length() < 2.3 && Math.abs(there.minY) < 1.8, "farther than need be: " + way);
        assertEquals(0, Moved.nearestRoom(DECK, at -> at.minY > -1e-6, barrel, person(new Vec3(9, 0, 0)), 6).length(), "who has room stays");
        assertTrue(Moved.nearestRoom(DECK, at -> false, barrel, stuck, 3) == null, "all is full");
    }

    /** Two on the same gun, one on the roof and one on a barrel, and one beside it: each goes where the gun takes or pushes them. */
    @Test
    void twoOnOneGunDoNotMatterToEachOther() {
        Stand before = new Stand(0, 0, 0, 0);
        List<Pose> rest = poses(STILL, before);
        AABB roof = person(rest.get(0).out(new Vec3(2, 5, 2))), barrel = person(rest.get(2).out(new Vec3(0, 0.75, -12))), beside = person(new Vec3(-7.4, 0, 0));
        for (int tick = 1; tick <= 240; tick++) {
            Stand now = new Stand(tick * 0.75, Math.min(8, tick * 0.2), 0, tick == 100 ? 2 : 0);
            List<Moving> gun = gun(STILL, before, STILL, now);
            roof = goes(gun, roof, "roof at tick " + tick);
            barrel = goes(gun, barrel, "barrel at tick " + tick);
            beside = goes(gun, beside, "beside at tick " + tick);
            assertTrue(!Moved.cuts(now(gun), roof) && !Moved.cuts(now(gun), barrel) && !Moved.cuts(now(gun), beside), "in a part at tick " + tick);
            before = now;
        }
        List<Pose> end = poses(STILL, before);
        assertTrue(end.get(0).in(feet(roof)).distanceTo(new Vec3(2, 5, 2)) < 0.1, "roof: " + end.get(0).in(feet(roof)));
        assertTrue(end.get(2).in(feet(barrel)).distanceTo(new Vec3(0, 0.75, -12)) < 0.2, "barrel: " + end.get(2).in(feet(barrel)));
        assertTrue(feet(beside).distanceTo(new Vec3(-7.4, 0, 0)) > 1, "the house must have pushed the third away");
    }

    /** As a gun does it: whom it cannot push it puts to the nearest room, after a short wait that this leaves out. */
    private static AABB goes(List<Moving> gun, AABB person, String who) {
        Vec3 moved = Moved.carry(DECK, gun, person);
        if (moved == null) {
            moved = Moved.nearestRoom(DECK, there -> there.minY > -1e-6, now(gun), person, 6);
            assertTrue(moved != null && moved.length() < 1.5, who + ": no room near " + feet(person) + ", but " + moved);
        }
        return person.move(moved);
    }
}
