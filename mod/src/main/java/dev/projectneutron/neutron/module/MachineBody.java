package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.module.Moved.Moving;
import dev.projectneutron.neutron.module.Moved.Pose;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * The solid boxes of one machine, where they are in this tick and where they were in the last one. It remembers the last tick and never asks
 * for it again: a new order counts from now on, so the past would come out differently.
 */
final class MachineBody {
    /** Boxes of one part that lie the same way: `at` and `turn` as seen from the part's hinge. */
    private record Group(int part, List<AABB> boxes, Vector3d at, Quaterniond turn) {}

    /** Ticks by which a client's clock may be set right without its people being left behind. */
    private static final int SAME = 5;

    private final MachineFootEntity foot;
    private @Nullable Machine machine;
    private List<Group> groups = List.of();
    private List<Pose> last = List.of(), now = List.of();
    private List<Turned> solid = List.of();
    private @Nullable AABB around;
    private long tick;

    MachineBody(MachineFootEntity foot) {
        this.foot = foot;
    }

    /** Where all parts are at a tick, in the world. */
    private List<Pose> at(double tick) {
        Matrix4f[] places = foot.placesAt(machine, tick);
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

    /** Whether there is anything solid at all; looks for the machine again, for a reload may bring another. */
    boolean here() {
        Machine is = Machines.get(foot.getLevel(), foot.machine());
        if (is != machine) {
            machine = is;
            groups = is == null ? List.of() : groups(is);
            around = null;
        }
        return !groups.isEmpty();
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
        boolean fresh = around == null || Math.abs(to - tick) > SAME;
        last = now;
        if (fresh || to != tick) {
            set(at(to));
            tick = to;
        }
        if (fresh) {
            last = now;
        }
    }

    private void set(List<Pose> poses) {
        if (around != null && poses.equals(now)) {
            return;   // most machines stand still most of the time
        }
        now = poses;
        solid = moving(now, now).stream().flatMap(part -> part.to().of(part.boxes()).stream()).toList();
        around = solid.stream().map(Turned::around).reduce(AABB::minmax).orElseThrow();
    }

    boolean moves() {
        return !last.equals(now);
    }

    /** Where it is now. */
    List<Turned> solid() {
        return solid;
    }

    /** Null until the first {@link #step}. */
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
        return moving(now, at(tick + ticks));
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
