package dev.projectneutron.neutron.module;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.jetbrains.annotations.Nullable;

/**
 * People and large boxes that turn. Whoever stands on a box goes along, whoever is beside it is pushed aside, and if there is no room
 * for that, the box may not take the step. Everything here is one calculation for server and client; the world is only asked how far
 * somebody gets.
 */
public final class Moved {
    /** How far somebody gets who wants to go this way: blocks and everything else in the world that is solid. */
    public interface World {
        Vec3 go(AABB person, Vec3 way);
    }

    /** Where the boxes are: turned about a point that is itself somewhere. */
    public record Pose(Vector3d at, Quaterniond turn) {
        public Vec3 out(Vec3 local) {
            Vector3d v = turn.transform(new Vector3d(local.x, local.y, local.z)).add(at);
            return new Vec3(v.x, v.y, v.z);
        }

        public Vec3 in(Vec3 world) {
            Vector3d v = turn.conjugate(new Quaterniond()).transform(new Vector3d(world.x, world.y, world.z).sub(at));
            return new Vec3(v.x, v.y, v.z);
        }

        /** Of something that sits on this one. */
        Pose with(Vector3d at, Quaterniond turn) {
            return new Pose(this.turn.transform(new Vector3d(at)).add(this.at), new Quaterniond(this.turn).mul(turn));
        }

        Pose toward(Pose to, double share) {
            return new Pose(at.lerp(to.at, share, new Vector3d()), turn.slerp(to.turn, share, new Quaterniond()));
        }

        public List<Turned> of(List<AABB> boxes) {
            return boxes.stream().map(b -> Turned.of(b, turn, new Vector3d(), at)).toList();
        }
    }

    /** They may press into each other this far; a push leaves less. */
    static final double PLAY = 0.01;
    private static final double LEAVES = 0.004, FLOOR = 0.7, BIT = 0.1, STRIDE = 0.25, UNDER = 0.06, SEARCH = 0.25, CLOSE = 2, GENTLE = 0.3, STEP_DOWN = 1;
    /** Nothing that goes further than this in one go can be followed. */
    private static final double FARTHEST = 64;

    private Moved() {}

    /** The shortest way out of one box, straight up if it is a floor; null if they do not touch. */
    static @Nullable Vec3 out(Turned box, AABB person) {
        return out(box, person, null);
    }

    /** The same, and puts the ways out by all its sides into `ways`. */
    private static @Nullable Vec3 out(Turned box, AABB person, @Nullable List<Vec3> ways) {
        Turned upright = Turned.upright(person);
        Vector3d best = null;
        double least = Double.MAX_VALUE;
        int before = ways == null ? 0 : ways.size();
        for (Vector3d axis : box.partings(upright)) {
            double between = new Vector3d(upright.middle()).sub(box.middle()).dot(axis);
            double deep = box.reach(axis) + upright.reach(axis) - Math.abs(between);
            if (deep <= PLAY) {
                if (ways != null) {
                    ways.subList(before, ways.size()).clear();
                }
                return null;
            }
            if (ways != null || deep < least) {
                Vector3d away = between < 0 ? new Vector3d(axis).negate() : new Vector3d(axis);
                if (ways != null) {
                    ways.add(way(away, deep - LEAVES));
                }
                if (deep < least) {
                    least = deep;
                    best = away;
                }
            }
        }
        return way(best, least - LEAVES);
    }

    private static Vec3 way(Vector3d to, double far) {
        return to.y > FLOOR ? new Vec3(0, far / to.y, 0) : new Vec3(to.x * far, to.y * far, to.z * far);
    }

    public static boolean cuts(List<Turned> boxes, AABB person) {
        return boxes.stream().anyMatch(b -> b.around().intersects(person) && out(b, person) != null);
    }

    /** Whether this is higher than somebody is. A height that has gone through a place far out in the world is not quite what it was. */
    static boolean taller(AABB person, double height) {
        return height > person.getYsize() + 1e-3;
    }

    /**
     * Whether a box is in the way of somebody who wants to be this high. Only what they would add counts, so nobody who stands is made to
     * crouch; but it counts for every box, also for one that they are in already.
     */
    static boolean over(List<Turned> boxes, AABB person, double height) {
        AABB added = new AABB(person.minX, person.maxY, person.minZ, person.maxX, person.minY + height, person.maxZ);
        return taller(person, height) && cuts(boxes, added);
    }

    /** How deep somebody is in the box that holds them most. */
    public static double deep(List<Turned> boxes, AABB person) {
        return boxes.stream().filter(b -> b.around().intersects(person)).map(b -> out(b, person)).filter(Objects::nonNull).mapToDouble(Vec3::length).max().orElse(0);
    }

    /** Whether a box carries somebody. */
    public static boolean on(List<Turned> boxes, AABB person) {
        AABB lower = person.move(0, -UNDER, 0);
        return boxes.stream().anyMatch(b -> b.around().intersects(lower) && out(b, lower) instanceof Vec3 up && up.x == 0 && up.z == 0 && up.y > 0);
    }

    /** Whether somebody's feet are at the top of a box, not further above or below it than `play`. Who is in it deeper does not stand. */
    static boolean stands(List<Turned> boxes, AABB person, double play) {
        AABB lower = person.move(0, -play, 0);
        return boxes.stream().anyMatch(b -> b.around().intersects(lower) && out(b, lower) instanceof Vec3 up && up.x == 0 && up.z == 0 && up.y > 0 && up.y <= 2 * play);
    }

    /** The way out of the box that holds somebody most; null if none does. */
    static @Nullable Vec3 outOf(List<Turned> boxes, AABB person) {
        Vec3 way = null;
        for (Turned box : boxes) {
            Vec3 one = box.around().intersects(person) ? out(box, person) : null;
            way = one != null && (way == null || one.lengthSqr() > way.lengthSqr()) ? one : way;
        }
        return way;
    }

    /** The next shortest way out that blocks allow and that is still a gentle step, else as far as one gets. */
    private static Vec3 aside(World world, List<Turned> boxes, AABB person, Vec3 otherwise) {
        List<Vec3> ways = new ArrayList<>();
        boxes.stream().filter(box -> box.around().intersects(person)).forEach(box -> out(box, person, ways));
        return ways.stream().filter(way -> way.length() < GENTLE && world.go(person, way).distanceToSqr(way) < 1e-14 && !cuts(boxes, person.move(way)))
            .min(Comparator.comparingDouble(Vec3::length)).orElse(otherwise);
    }

    /** Pushes somebody out of all boxes. Where they get to, or null if there is no room. */
    private static @Nullable AABB free(World world, List<Turned> boxes, AABB person) {
        for (int i = 0; i < 6; i++) {
            Vec3 way = outOf(boxes, person);
            if (way == null) {
                return person;
            }
            Vec3 went = world.go(person, way);
            if (went.distanceToSqr(way) > 1e-4) {   // blocks are there: under a barrel that comes down one gets out to the side
                went = aside(world, boxes, person, went);
            }
            person = person.move(went);
        }
        return cuts(boxes, person) ? null : person;
    }

    /** Somebody goes on their own beside, on or against boxes that stand still. Returns how far they get. */
    public static Vec3 walk(World world, List<Turned> boxes, AABB person, Vec3 way) {
        return walk(world, world, boxes, person, way);
    }

    /**
     * The same if the boxes push them back through another world than the one they walk in. Whoever is in a box already, for it has just come or they were
     * caught, is not pushed by it: they go out of it, but no deeper, and once they are out it is solid for them as all others are.
     */
    static Vec3 walk(World world, World pushed, List<Turned> all, AABB person, Vec3 way) {
        List<Turned> in = new ArrayList<>(), boxes = new ArrayList<>();
        all.forEach(box -> (cuts(List.of(box), person) ? in : boxes).add(box));
        AABB at = person;
        int bits = Math.max(1, (int) Math.ceil(way.length() / BIT));
        for (int i = 0; i < bits; i++) {
            AABB next = at.move(world.go(at, way.scale(1.0 / bits)));
            AABB free = free(pushed, boxes, next);
            if (free == null && deep(boxes, next) <= deep(boxes, at)) {
                free = next;   // who is caught may always get out by themselves
            }
            free = free == null ? null : noDeeper(pushed, in, at, free);
            if (free == null || cuts(boxes, free) && deep(boxes, free) > deep(boxes, at)) {
                break;
            }
            at = free;
        }
        Vec3 went = at.getMinPosition().subtract(person.getMinPosition());
        // The game takes the smallest difference for a bump, and that ends a jump.
        return new Vec3(same(went.x, way.x), same(went.y, way.y), same(went.z, way.z));
    }

    /** Somebody in these boxes goes from one place to the next: back as far as they came deeper into any. Null if there is no room for that. */
    private static @Nullable AABB noDeeper(World world, List<Turned> in, AABB from, AABB to) {
        AABB at = to;
        for (int i = 0; i < 6; i++) {
            Vec3 back = null;
            for (Turned box : in) {
                double was = deep(List.of(box), from), is = deep(List.of(box), at);
                if (is > was + 1e-6 && (back == null || is - was > back.length())) {
                    back = out(box, at).normalize().scale(is - was);
                }
            }
            if (back == null) {
                return at;
            }
            at = at.move(world.go(at, back));
        }
        for (Turned box : in) {
            if (deep(List.of(box), at) > deep(List.of(box), from) + 1e-6) {
                return null;
            }
        }
        return at;
    }

    private static double same(double went, double way) {
        return Math.abs(went - way) < 1e-6 ? way : went;
    }

    /** Boxes that go together, from one place to the next. Of a gun each part is one of these: the house, the cradle, every barrel. */
    public record Moving(List<AABB> boxes, Pose from, Pose to, int age) {
        /** Until this age something may be in somebody. By then a player has long heard whether the machine waits. */
        static final int NEW = 60;

        /** @param age ticks since it appeared, see {@link Machine#there}; 0 for what was not there a tick ago. That one counts as if it had been there, so that `from` and `to` say only how its ship and its carriers go */
        public Moving {}

        /** What has always been there. */
        public Moving(List<AABB> boxes, Pose from, Pose to) {
            this(boxes, from, to, NEW);
        }

        double farthest() {
            double far = 0;
            for (AABB box : boxes) {
                for (int i = 0; i < 8; i++) {
                    Vec3 corner = new Vec3((i & 1) == 0 ? box.minX : box.maxX, (i & 2) == 0 ? box.minY : box.maxY, (i & 4) == 0 ? box.minZ : box.maxZ);
                    far = Math.max(far, from.out(corner).distanceTo(to.out(corner)));
                }
            }
            return far;
        }

        private Pose at(double share) {
            return share >= 1 ? to : from.toward(to, share);
        }
    }

    /** Whether something would appear in somebody. It comes from nowhere, so it pushes nobody and has to wait until they are gone. */
    static boolean comesInto(List<Moving> parts, AABB person) {
        return parts.stream().anyMatch(part -> part.age == 0 && cuts(part.from.of(part.boxes), person));
    }

    /**
     * What pushes somebody when parts move: not one that has just appeared in them, though another part moves meanwhile. The server lets none do that, but a
     * player's own game is some ticks ahead and shows it before it hears that the machine waits. In walking they are held by {@link #walk} all the same. A
     * part that was there long before has really caught them, and pushes them out.
     */
    static List<Moving> around(List<Moving> parts, AABB person) {
        return parts.stream().filter(part -> part.age >= Moving.NEW || !cuts(part.from.of(part.boxes), person)).toList();
    }

    /**
     * Takes somebody along as parts go from one place to the next, all at the same time. Who stands on a part goes with it; if they stand on
     * two, with the one listed last, which rides on the others. Returns how they are moved, or null if they would be squeezed: then the
     * parts must stay where they are.
     */
    public static @Nullable Vec3 carry(World world, List<Moving> parts, AABB person) {
        return carry(world, parts, person, null);
    }

    /** The same for somebody who has jumped from the part `from` and goes along with it in the air. */
    static @Nullable Vec3 carry(World world, List<Moving> parts, AABB person, @Nullable Moving from) {
        double far = parts.stream().mapToDouble(Moving::farthest).max().orElse(0);
        if (!(far <= FARTHEST)) {
            return null;   // also what is no number
        }
        int bits = (int) Math.ceil(far / STRIDE);   // a quick slide would jump over somebody
        AABB at = person;
        for (int i = 1; i <= bits; i++) {
            double before = (double) (i - 1) / bits, now = (double) i / bits;
            Moving with = from;
            for (Moving part : parts) {
                with = on(part.at(before).of(part.boxes), at) ? part : with;
            }
            if (with != null) {
                Vec3 feet = new Vec3(at.getCenter().x, at.minY, at.getCenter().z);
                at = at.move(world.go(at, with.at(now).out(with.at(before).in(feet)).subtract(feet)));
            }
            at = free(world, parts.stream().flatMap(part -> part.at(now).of(part.boxes).stream()).toList(), at);
            if (at == null) {
                return null;
            }
        }
        return at.getMinPosition().subtract(person.getMinPosition());
    }

    /**
     * The nearest place for somebody who has no room where they are and whom nothing can push away. Blocks between do not matter, for they
     * are put there and do not walk. A place with a floor counts before one in the air as far again. Null if all is full within reach.
     *
     * @param free whether blocks leave room for a person there
     */
    public static @Nullable Vec3 nearestRoom(World world, Predicate<AABB> free, List<Turned> boxes, AABB person, double reach) {
        Vec3 best = null;
        double least = Double.MAX_VALUE;
        double step;
        for (double away = 0; away <= reach && away < least; away += step) {   // rings, the nearest first
            step = away < CLOSE ? SEARCH : 2 * SEARCH;
            for (double up = -away; up <= away; up += step) {
                double out = Math.sqrt(Math.max(0, away * away - up * up));
                int turns = Math.max(1, (int) Math.ceil(2 * Math.PI * out / step));
                for (int i = 0; i < turns; i++) {
                    double angle = 2 * Math.PI * i / turns;
                    Vec3 way = new Vec3(out * Math.cos(angle), up, out * Math.sin(angle));
                    AABB there = person.move(way);
                    double cost = way.length();
                    if (cost >= least || cuts(boxes, there) || !free.test(there)) {
                        continue;
                    }
                    Vec3 down = new Vec3(0, -STEP_DOWN, 0);
                    if (walk(world, boxes, there, down).y < -STEP_DOWN + 1e-3) {
                        cost *= 2;   // they would fall
                    }
                    if (cost < least) {
                        least = cost;
                        best = way;
                    }
                }
            }
        }
        return best;
    }
}
