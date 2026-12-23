package dev.projectneutron.neutron.module;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import org.jetbrains.annotations.Nullable;

/**
 * Where the leading joints of one machine are and where they go. Each has one entry: it was here at that tick, and goes there so fast. A place
 * is always worked out from that, never added up, so server and clients agree after a reload, a late join or a lost tick. In which order
 * joints move, and which waits for which, is decided elsewhere.
 */
public final class Joints {
    static final int MOST = 256;   // as many as a machine may have parts
    /** Of a joint read from the world, until {@link #wake}: no tick is after it, so the joint stands. */
    private static final long ASLEEP = Long.MAX_VALUE;

    /**
     * @param value degrees or blocks at `since`
     * @param goal  where it stops; NaN if it runs on
     * @param pace  so much a tick, always toward the goal; without one a negative pace runs backwards
     * @param goes  false while it rests; then the pace is only kept for the next time
     */
    private record Joint(double value, double goal, double pace, long since, boolean goes) {
        double at(double tick) {
            double way = goes ? pace * Math.max(0, tick - since) : 0;
            return Double.isNaN(goal) || !goes ? value + way : goal > value ? Math.min(goal, value + Math.abs(way)) : Math.max(goal, value - Math.abs(way));
        }
    }

    private final Map<String, Joint> all = new LinkedHashMap<>();   // so no joint can have two entries

    /** Whether any of them has gone on by itself since its last order, so that it may stand elsewhere than the world last heard. */
    boolean moved() {
        return all.values().stream().anyMatch(Joint::goes);
    }

    /** The joint a click sets going: the first one. Null if there is none. */
    public @Nullable String first() {
        return all.isEmpty() ? null : all.keySet().iterator().next();
    }

    /** Whether anything has moved or placed it yet. */
    public boolean has(String joint) {
        return all.containsKey(joint);
    }

    /** Whether any joint is on its way to a goal at this tick. One that runs on and on has none. */
    boolean anyArrives(double tick) {
        return all.entrySet().stream().anyMatch(e -> !Double.isNaN(e.getValue().goal) && goes(e.getKey(), tick));
    }

    /** Stands there from now on, whatever it was doing. One that ran on and on keeps its pace for {@link #again}; an old goal is no place to go to any more. */
    public boolean rest(String joint, double value, long now) {
        Joint j = all.get(joint);
        return finite(value) && put(joint, new Joint(value, Double.NaN, j == null || !Double.isNaN(j.goal) ? 0 : j.pace, now, false));
    }

    /** Where a joint is, at a tick of the level or between two. One that nobody has moved yet is at 0. */
    public double at(String joint, double tick) {
        Joint j = all.get(joint);
        return j == null ? 0 : j.at(tick);
    }

    /** Whether it is on its way at this tick. */
    public boolean goes(String joint, double tick) {
        Joint j = all.get(joint);
        return j != null && j.goes && j.pace != 0 && (Double.isNaN(j.goal) || j.at(tick) != j.goal);
    }

    /** From where it is now to there. Returns whether anything changed, and so has to be told. */
    public boolean to(String joint, double goal, double pace, long now) {
        return finite(goal) && finite(pace) && put(joint, new Joint(at(joint, now), goal, Math.abs(pace), now, true));
    }

    /** From where it is now on and on. */
    public boolean on(String joint, double pace, long now) {
        return finite(pace) && put(joint, new Joint(at(joint, now), Double.NaN, pace, now, true));
    }

    /** Stays where it is now, and keeps its goal and its pace for {@link #again}. */
    public boolean stop(String joint, long now) {
        Joint j = all.get(joint);
        return j != null && j.goes && put(joint, new Joint(j.at(now), j.goal, j.pace, now, false));
    }

    /** Goes on to the goal it had, or without end if it had none. No change if it has no pace. */
    public boolean again(String joint, long now) {
        Joint j = all.get(joint);
        return j != null && !j.goes && j.pace != 0 && put(joint, new Joint(j.value, j.goal, j.pace, now, true));
    }

    private boolean put(String joint, Joint next) {
        Joint now = all.get(joint);
        if (now == null && all.size() >= MOST || now != null && now.goes && next.goes && now.pace == next.pace && Double.compare(now.goal, next.goal) == 0) {
            return false;   // full, or it is on that way already
        }
        all.put(joint, next);
        return true;
    }

    /** Where all of them are, for {@link MachinePose}. What the machine does not have, or what follows another joint, has no say. */
    public Map<Integer, Double> at(Machine machine, double tick) {
        Map<Integer, Double> out = new HashMap<>();
        all.forEach((name, joint) -> {
            int part = machine.part(name);
            if (part >= 0 && leads(machine, part)) {
                out.put(part, joint.at(tick));
            }
        });
        return out;
    }

    /** Whether a part has a joint that nothing else drives. */
    public static boolean leads(Machine machine, int part) {
        return machine.parts().get(part).axis() != null && !machine.geared().containsKey(part);
    }

    /** For the players: with the tick at which each set off, so one who comes late sees the same. */
    ListTag tell() {
        return write(false, 0);
    }

    /** For the world: where each is now. The way on begins at {@link #wake}, so nothing moves while nobody is there. */
    ListTag save(long now) {
        return write(true, now);
    }

    /** What was read from the world goes on from here. */
    void wake(long now) {
        all.replaceAll((name, j) -> j.since == ASLEEP ? new Joint(j.value, j.goal, j.pace, now, j.goes) : j);
    }

    private ListTag write(boolean world, long now) {
        ListTag out = new ListTag();
        all.forEach((name, joint) -> {
            CompoundTag tag = new CompoundTag();
            tag.putString("name", name);
            tag.putDouble("value", world ? joint.at(now) : joint.value);
            if (!Double.isNaN(joint.goal)) {
                tag.putDouble("goal", joint.goal);
            }
            tag.putDouble("pace", joint.pace);
            if (!world) {
                tag.putLong("since", joint.since);
            }
            tag.putBoolean("goes", joint.goes);
            out.add(tag);
        });
        return out;
    }

    /** Reads both kinds. Takes what makes sense; of two entries for a joint the first. */
    void load(ListTag from) {
        all.clear();
        for (Tag one : from) {
            if (all.size() >= MOST || !(one instanceof CompoundTag tag)) {
                continue;
            }
            String name = tag.getString("name");
            double value = tag.getDouble("value"), goal = tag.contains("goal") ? tag.getDouble("goal") : Double.NaN, pace = tag.getDouble("pace");
            if (!name.isEmpty() && finite(value) && finite(pace) && !Double.isInfinite(goal)) {
                long since = tag.contains("since") ? tag.getLong("since") : ASLEEP;
                all.putIfAbsent(name, new Joint(value, goal, Double.isNaN(goal) ? pace : Math.abs(pace), since, tag.getBoolean("goes")));
            }
        }
    }

    private static boolean finite(double v) {
        return Double.isFinite(v);
    }
}
