package dev.projectneutron.neutron.module;

import java.util.List;
import java.util.Map;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Where every part of a {@link Machine} stands. What is drawn and what one bumps into both ask here. */
public final class MachinePose {
    private MachinePose() {}

    /** The value of a joint: of its leader if it is geared, else the given one, 0 if none is given, never beyond its limits. */
    public static double value(Machine machine, int part, Map<Integer, Double> given) {
        Machine.Follow follow = machine.geared().get(part);
        double v = follow == null ? given.getOrDefault(part, 0.0) : follow.of(value(machine, follow.leader(), given));
        Machine.Part p = machine.parts().get(part);
        return p.endless() ? v : Mth.clamp(v, p.least(), p.most());
    }

    /**
     * For each part the way from its own hinge, as its mesh is given, to the machine's origin.
     *
     * @param given values of the joints that lead, by the index of their part: degrees or blocks
     */
    public static Matrix4f[] of(Machine machine, Map<Integer, Double> given) {
        List<Machine.Part> parts = machine.parts();
        Matrix4f[] out = new Matrix4f[parts.size()];
        for (int i = 0; i < out.length; i++) {
            place(machine, given, i, out, 0);
        }
        return out;
    }

    private static Matrix4f place(Machine machine, Map<Integer, Double> given, int i, Matrix4f[] out, int depth) {
        if (out[i] != null) {
            return out[i];
        }
        if (depth > out.length) {
            throw new IllegalArgumentException(machine.id() + ": " + machine.parts().get(i).name() + " points at what rides on it");
        }
        Machine.Part p = machine.parts().get(i);
        Matrix4f m = p.parent() < 0 ? new Matrix4f().translation(p.hinge())
            : new Matrix4f(place(machine, given, p.parent(), out, depth + 1)).translate(new Vector3f(p.hinge()).sub(machine.parts().get(p.parent()).hinge()));
        if (p.axis() != null) {
            double v = value(machine, i, given);
            if (p.slides()) {
                m.translate(new Vector3f(p.axis()).mul((float) v));
            } else {
                m.rotate((float) Math.toRadians(v % 360), p.axis());
            }
        } else if (p.aim() >= 0) {
            Vector3f there = place(machine, given, p.aim(), out, depth + 1).transformPosition(new Vector3f(p.aimPlace()).sub(machine.parts().get(p.aim()).hinge()));
            new Matrix4f(m).invertAffine().transformPosition(there);
            Vector3f before = new Vector3f(p.aimPlace()).sub(p.hinge());
            if (there.length() > 1e-3f) {
                m.rotate(new Quaternionf().rotationTo(before, there));
            }
        }
        return out[i] = m;
    }
}
