package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.module.Moved.Moving;
import dev.projectneutron.neutron.module.Moved.Pose;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.DoubleStream;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * Where one machine and its solid boxes are in this tick, and where they were in the last one. It remembers the last tick and never asks for it
 * again: a new order counts from now on, and a client's clock is set right at times, so the past would come out differently. What is drawn
 * between two ticks goes from one to the other as well, so it moves just as the people on it do.
 */
final class MachineBody {
    /** Boxes of one part that lie the same way: `at` and `turn` as seen from the part's hinge. */
    private record Group(int part, List<AABB> boxes, Vector3d at, Quaterniond turn) {
        int kind() {
            double[] all = DoubleStream.concat(DoubleStream.of(part, at.x, at.y, at.z, turn.x, turn.y, turn.z, turn.w), boxes.stream().flatMapToDouble(b -> DoubleStream.of(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ))).toArray();
            return Arrays.hashCode(all);
        }
    }

    /** Ticks by which a client's clock may be set right without its people being left behind. */
    private static final int SAME = 5;
    /** Blocks a part may go in a tick and still take people along. What goes further is just there, and whoever is in its new place is put aside. */
    private static final double LEAP = 8.01;
    private static final double WORLD = 4e7;

    private final MachineFootEntity foot;
    private @Nullable Machine machine;
    private List<Group> groups = List.of();
    private int kind;
    private final Past past = new Past();
    private Map<Integer, Double> lastJoints = Map.of(), joints = Map.of();
    /** By group; null while its part is not there, see {@link Machine#there}. */
    private List<Pose> last = List.of(), now = List.of();
    /** By group: in which tick it appeared; far back if it was there from the start. */
    private long[] came = {};
    private List<Turned> solid = List.of();
    private @Nullable AABB around, room;
    private boolean leapt;
    private boolean stepped;
    private @Nullable UUID shipId;
    private @Nullable Pose shown;   // the ship as it was for `solid`
    private long tick;

    MachineBody(MachineFootEntity foot) {
        this.foot = foot;
    }

    /** Where all boxes are with these joints, counted from the corner of the foot. */
    private List<Pose> at(Map<Integer, Double> joints) {
        if (groups.isEmpty()) {
            return List.of();
        }
        Matrix4f[] places = foot.places(machine, joints);
        Pose[] of = new Pose[places.length];
        List<Pose> out = new ArrayList<>(groups.size());
        for (Group group : groups) {
            if (!machine.there(group.part, joints)) {
                out.add(null);
                continue;
            }
            if (of[group.part] == null) {
                Matrix4f m = places[group.part];
                of[group.part] = new Pose(new Vector3d(m.m30(), m.m31(), m.m32()), new Quaterniond().setFromNormalized(m).normalize());
            }
            out.add(of[group.part].with(group.at, group.turn));
        }
        return out;
    }

    /** Where the corner of the foot is and how its ship is turned, in this tick or in the one before. */
    Pose ship(boolean before) {
        SubLevelAdapter.Frame frame = SubLevelAdapter.frameOf(foot.getLevel(), foot.getBlockPos(), before);
        shipId = frame.ship();
        return new Pose(new Vector3d(frame.corner().x, frame.corner().y, frame.corner().z), frame.turn());
    }

    /** Which ship it was on when it was last asked where that is; null on the ground. */
    @Nullable UUID shipId() {
        return shipId;
    }

    boolean aboard() {
        return shipId != null;
    }

    /** Whether there is a machine; looks for it again, for a reload may bring another. */
    boolean here() {
        Machine is = Machines.get(foot.getLevel(), foot.machine());
        if (is != machine) {
            machine = is;
            groups = is == null ? List.of() : groups(is);
            kind = groups.stream().mapToInt(Group::kind).reduce(is == null ? 0 : is.id().hashCode(), (a, b) -> 31 * a + b);
            around = room = null;
            shown = null;
            now = List.of();
            came = new long[groups.size()];
            Arrays.fill(came, Long.MIN_VALUE / 2);
            solid = List.of();
            stepped = false;
            past.clear();
        }
        return is != null;
    }

    private static List<Group> groups(Machine machine) {
        List<Group> out = new ArrayList<>();
        for (int i = 0; i < machine.boxes().size(); i++) {   // a part comes after what carries it, as `Moved` wants it
            List<Machine.Box> all = machine.boxes().get(i);
            List<AABB> straight = all.stream().filter(b -> b.tilt() == null).map(Machine.Box::box).toList();
            if (!straight.isEmpty()) {
                out.add(new Group(i, straight, new Vector3d(), new Quaterniond()));
            }
            for (Machine.Box b : all) {
                if (b.tilt() != null) {
                    Vec3 middle = b.box().getCenter();
                    out.add(new Group(i, List.of(b.box().move(middle.reverse())), new Vector3d(middle.x, middle.y, middle.z), new Quaterniond(b.tilt())));
                }
            }
        }
        return out;
    }

    /** Goes on to this tick. If it is there already, nothing moves any more. */
    void step(long to) {
        boolean fresh = !stepped || Math.abs(to - tick) > SAME;
        last = now;
        lastJoints = joints;
        if (fresh || to != tick) {
            joints = foot.values(machine, to);
            List<Pose> next = at(joints);
            if (!next.equals(now)) {   // most machines stand still most of the time
                for (int i = 0; i < now.size(); i++) {
                    if (now.get(i) == null && next.get(i) != null) {
                        came[i] = to;
                    }
                }
                now = next;
                shown = null;
            }
            tick = to;
        }
        if (fresh) {
            last = now;
            lastJoints = joints;
        }
        stepped = true;
        solid();
        double far = moves() ? moving(shown, shown).stream().mapToDouble(Moving::farthest).max().orElse(0) : 0;
        leapt = !(far <= LEAP);
        if (leapt) {
            last = now;
        }
        // A turning corner swings out of both its places, but never further from either than it goes.
        room = around == null || last.equals(now) ? around : moving(shown, last, shown, last).stream().flatMap(part -> part.to().of(part.boxes()).stream()).map(Turned::around).reduce(around, AABB::minmax).inflate(far);
        if (room != null && !(Math.max(Math.max(-room.minX, room.maxX), Math.max(Math.max(-room.minY, room.maxY), Math.max(-room.minZ, room.maxZ))) <= WORLD)) {
            room = null;   // damaged data put it out of the world; nobody can touch it there
        }
    }

    /** Whether it went too far in this tick to take anybody along. */
    boolean leapt() {
        return leapt;
    }

    MachineFootEntity foot() {
        return foot;
    }

    /** All the room it went through in this tick, as its ship was at the last {@link #step}; null if nothing of it is solid, or it is out of the world. */
    @Nullable AABB room() {
        return room;
    }

    /** The moment of {@link #drawn}. */
    double drawnAt(float partial) {
        return (stepped ? tick - 1 : foot.getLevel().getGameTime()) + (double) partial;
    }

    /** Where every part is drawn between the last tick and this one, counted from the corner of the foot. */
    Matrix4f[] drawn(Machine of, float partial) {
        if (!stepped || of != machine) {
            return foot.placesAt(of, foot.getLevel().getGameTime() + (double) partial);
        }
        Map<Integer, Double> between = new HashMap<>(joints);
        between.replaceAll((joint, to) -> Mth.lerp(partial, lastJoints.getOrDefault(joint, 0.0), to));
        return foot.places(of, between);
    }

    boolean moves() {
        return !last.equals(now);
    }

    /** Where it is now, in the world. */
    List<Turned> solid() {
        Pose ship = ship(false);
        if (!ship.equals(shown)) {
            shown = ship;
            solid = moving(ship, now, ship, now).stream().flatMap(part -> part.to().of(part.boxes()).stream()).toList();
            around = solid.stream().map(Turned::around).reduce(AABB::minmax).orElse(null);
        }
        return solid;
    }

    /** The same if the ship is somewhere else. */
    List<Turned> solid(Pose ship) {
        return ship.equals(shown) ? solid : moving(ship, now, ship, now).stream().flatMap(part -> part.to().of(part.boxes()).stream()).toList();
    }

    private List<Moving> moving(Pose shipFrom, List<Pose> from, Pose shipTo, List<Pose> to) {
        List<Moving> out = new ArrayList<>(groups.size());
        for (int i = 0; i < groups.size(); i++) {
            Pose was = from.get(i), is = to.get(i);
            if (is != null) {
                out.add(new Moving(groups.get(i).boxes, on(shipFrom, was == null ? is : was), on(shipTo, is), was == null ? 0 : (int) Math.clamp(tick - came[i], 1, Moving.NEW)));
            }
        }
        return out;
    }

    private static Pose on(Pose ship, Pose part) {
        return ship.with(part.at(), part.turn());
    }

    /** From the last tick to this one, with the ship as it goes meanwhile. */
    List<Moving> moving(Pose shipFrom, Pose shipTo) {
        return moving(shipFrom, last, shipTo, now);
    }

    /** From this tick to a later one, if nothing is ordered meanwhile, on a ship that stands still. */
    List<Moving> ahead(Pose ship, int ticks) {
        return moving(ship, now, ship, at(foot.values(machine, tick + ticks)));
    }

    /** As it is now, and nothing goes anywhere. */
    List<Moving> still(Pose ship) {
        return moving(ship, now, ship, now);
    }

    /** Whether nothing of it is solid now. False if it is not known yet where it is. */
    boolean empty() {
        return groups.isEmpty() || stepped && now.stream().allMatch(Objects::isNull);
    }

    /** Whether a part is drawn: as it is in this tick, for between two ticks a joint that jumps would pass by all that others hang on. */
    boolean shows(Machine of, int part) {
        return of.there(part, stepped && of == machine ? joints : foot.values(of, foot.getLevel().getGameTime()));
    }

    /** As if one joint went to a place at once and nothing else moved. */
    List<Moving> kick(Pose ship, String joint, double goal) {
        Map<Integer, Double> then = new HashMap<>(joints);
        then.put(machine.part(joint), goal);
        return moving(ship, now, ship, at(then));
    }

    /** Its boxes at some moments up to so many ticks from now, if nothing is ordered meanwhile: where nobody should be put. */
    List<Turned> until(Pose ship, int ticks) {
        List<Turned> out = new ArrayList<>();
        for (int k = 1; k <= 5; k++) {
            ahead(ship, ticks * k / 5).forEach(part -> out.addAll(part.to().of(part.boxes())));
        }
        return out;
    }

    /** Whether it is known where its parts are: not between a new machine and the next {@link #step}. */
    boolean ready() {
        return here() && stepped;
    }

    /** Once a tick, as long as a player is near: where it is now, for {@link #ago}. */
    void remember() {
        past.add(foot.getLevel().getGameTime(), ship(false), now);
    }

    /** Its solid parts as they were for somebody whose word of it took so many ticks, there and back. Nothing moves in it. */
    List<Moving> ago(int ticks) {
        Past.At at = past.ago(ticks);
        List<Moving> out = new ArrayList<>();
        for (int i = 0; i < Math.min(groups.size(), at.places().size()); i++) {
            if (at.places().get(i) instanceof Pose place) {
                Pose there = on(at.ship(), place);
                out.add(new Moving(groups.get(i).boxes, there, there));
            }
        }
        return out;
    }

    /** The same number for the same solid parts, on every computer. */
    int kind() {
        return kind;
    }

    /** The one with this {@link #index}, wherever it stands in the list, for that has only what is there now; null if it is not. */
    @Nullable Moving part(List<Moving> parts, int index) {
        return index >= groups.size() ? null : parts.stream().filter(part -> part.boxes() == groups.get(index).boxes).findFirst().orElse(null);
    }

    /** Which of its solid parts this is, the same on every computer; -1 if none, for the machine may be another one by now. */
    int index(Moving part) {
        for (int i = 0; i < groups.size(); i++) {
            if (groups.get(i).boxes == part.boxes()) {
                return i;
            }
        }
        return -1;
    }

    /** What somebody stood on a tick ago; if it is two parts, the one that rides on the other. */
    static @Nullable Moving under(List<Moving> all, AABB person) {
        for (int i = all.size() - 1; i >= 0; i--) {
            if (Moved.on(all.get(i).from().of(all.get(i).boxes()), person)) {
                return all.get(i);
            }
        }
        return null;
    }

    /** The boxes of `was`, found under somebody a tick ago or longer, as they go now; null if the machine is another one. */
    static @Nullable Moving again(List<Moving> all, Moving was) {
        return all.stream().filter(part -> part.boxes() == was.boxes()).findFirst().orElse(null);
    }

    /** The ship's own blocks about somebody, for the game asks the world's alone when a machine moves them. */
    List<Turned> shipBlocks(Pose ship, AABB room) {
        AABB local = null;
        for (int i = 0; i < 8; i++) {
            Vec3 corner = ship.in(new Vec3((i & 1) == 0 ? room.minX : room.maxX, (i & 2) == 0 ? room.minY : room.maxY, (i & 4) == 0 ? room.minZ : room.maxZ));
            AABB point = new AABB(corner, corner);
            local = local == null ? point : local.minmax(point);
        }
        return ship.of(SubLevelAdapter.solidNear(foot.getLevel(), foot.getBlockPos(), local));
    }
}
