package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.module.Moved.Moving;
import dev.projectneutron.neutron.module.Moved.Pose;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
    private record Group(int part, List<AABB> boxes, Vector3d at, Quaterniond turn) {}

    /** Ticks by which a client's clock may be set right without its people being left behind. */
    private static final int SAME = 5;

    private final MachineFootEntity foot;
    private @Nullable Machine machine;
    private List<Group> groups = List.of();
    private Map<Integer, Double> lastJoints = Map.of(), joints = Map.of();
    private List<Pose> last = List.of(), now = List.of();
    private List<Turned> solid = List.of();
    private @Nullable AABB around;
    private boolean stepped;
    private long tick;

    MachineBody(MachineFootEntity foot) {
        this.foot = foot;
    }

    /** Where all boxes are with these joints, in the world. */
    private List<Pose> at(Map<Integer, Double> joints) {
        if (groups.isEmpty()) {
            return List.of();
        }
        Matrix4f[] places = foot.places(machine, joints);
        Vec3 corner = Vec3.atLowerCornerOf(foot.getBlockPos());
        Pose[] of = new Pose[places.length];
        List<Pose> out = new ArrayList<>(groups.size());
        for (Group group : groups) {
            if (of[group.part] == null) {
                Matrix4f m = places[group.part];
                of[group.part] = new Pose(new Vector3d(m.m30() + corner.x, m.m31() + corner.y, m.m32() + corner.z), new Quaterniond().setFromNormalized(m).normalize());
            }
            out.add(of[group.part].with(group.at, group.turn));
        }
        return out;
    }

    /** Whether there is a machine; looks for it again, for a reload may bring another. */
    boolean here() {
        Machine is = Machines.get(foot.getLevel(), foot.machine());
        if (is != machine) {
            machine = is;
            groups = is == null ? List.of() : groups(is);
            around = null;
            stepped = false;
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
            joints = foot.joints().at(machine, to);
            set(at(joints));
            tick = to;
        }
        if (fresh) {
            last = now;
            lastJoints = joints;
        }
        stepped = true;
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

    private void set(List<Pose> poses) {
        if (stepped && poses.equals(now)) {
            return;   // most machines stand still most of the time
        }
        now = poses;
        solid = moving(now, now).stream().flatMap(part -> part.to().of(part.boxes()).stream()).toList();
        around = solid.stream().map(Turned::around).reduce(AABB::minmax).orElse(null);
    }

    boolean moves() {
        return !last.equals(now);
    }

    /** Where it is now. */
    List<Turned> solid() {
        return solid;
    }

    /** Null until the first {@link #step}, and if nothing of it is solid. */
    @Nullable AABB around() {
        return around;
    }

    private List<Moving> moving(List<Pose> from, List<Pose> to) {
        List<Moving> out = new ArrayList<>(groups.size());
        for (int i = 0; i < groups.size(); i++) {
            out.add(new Moving(groups.get(i).boxes, from.get(i), to.get(i)));
        }
        return out;
    }

    /** From the last tick to this one. */
    List<Moving> moving() {
        return moving(last, now);
    }

    /** From this tick to a later one, if nothing is ordered meanwhile. */
    List<Moving> ahead(int ticks) {
        return moving(now, at(foot.joints().at(machine, tick + ticks)));
    }

    /** What somebody stood on a tick ago; if it is two parts, the one that rides on the other. */
    @Nullable Moving under(AABB person) {
        List<Moving> all = moving();
        for (int i = all.size() - 1; i >= 0; i--) {
            if (Moved.on(all.get(i).from().of(all.get(i).boxes()), person)) {
                return all.get(i);
            }
        }
        return null;
    }

    /** The boxes of `was`, found under somebody a tick ago or longer, as they go now; null if the machine is another one. */
    @Nullable Moving again(Moving was) {
        return moving().stream().filter(part -> part.boxes() == was.boxes()).findFirst().orElse(null);
    }
}
