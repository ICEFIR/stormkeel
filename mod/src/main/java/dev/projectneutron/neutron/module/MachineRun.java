package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.module.MachineMoves.Mark;
import dev.projectneutron.neutron.module.MachineMoves.Need;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import org.jetbrains.annotations.Nullable;

/**
 * Where all joints of one machine stand, and what moves them: each at any time exactly one thing, its own goal in {@link Joints} or the
 * sequence of the {@link MachineClock}. A sequence takes the joints that it moves, and at its end leaves them at rest where they are.
 *
 * <p>The machine and its file are asked for each time, because a reload may bring others. `moves` is null if the machine has no sequences.
 */
public final class MachineRun {
    /** Degrees or blocks by which a joint may stand off the place where a sequence takes it. */
    private static final double NEAR = 1e-3;

    private final Joints joints = new Joints();
    private MachineClock clock = MachineClock.IDLE;
    /** On the server: the file that the running sequence was last played from. */
    private @Nullable MachineMoves played;

    public Joints joints() {
        return joints;
    }

    public MachineClock clock() {
        return clock;
    }

    /** Whether a goal may move this joint now. A gun must ask this of its barrel before it fires, for its kick is a goal too. */
    public boolean free(@Nullable MachineMoves moves, String joint) {
        return moves == null || clock.idle() || !clock.holds(moves).contains(joint);
    }

    private double at(@Nullable MachineMoves moves, String joint, double tick) {
        return joints.has(joint) || moves == null ? joints.at(joint, tick) : moves.rest().getOrDefault(joint, 0.0);
    }

    /** Where all leading joints are, for {@link MachinePose}. Drawing, touching and pushing ask the same. */
    public Map<Integer, Double> at(Machine machine, @Nullable MachineMoves moves, double tick) {
        Map<Integer, Double> out = new HashMap<>();
        if (moves != null) {
            put(machine, moves.rest(), out);
        }
        out.putAll(joints.at(machine, tick));
        if (moves != null && clock.fits(moves)) {
            put(machine, clock.moves(moves, tick), out);
        }
        return out;
    }

    private static void put(Machine machine, Map<String, Double> values, Map<Integer, Double> out) {
        values.forEach((joint, value) -> {
            int part = machine.part(joint);
            if (part >= 0 && Joints.leads(machine, part)) {
                out.put(part, value);
            }
        });
    }

    /**
     * Whether something is on its way that will arrive, so that the world must keep where it is now. What runs on and on, a wheel or a loop, does
     * not count: its chunk would be written every few seconds for ever, and nobody sees at which angle a wheel comes back.
     */
    boolean arrives(@Nullable MachineMoves moves, long now) {
        return joints.anyArrives(now) || moves != null && !clock.idle() && !clock.loops(moves) && clock.pace() != 0 && clock.awaits(moves, now) == null;
    }

    // What follows is for the server alone. Each returns whether anything changed, and so has to be told.

    /** A goal for one joint, which must be one that leads. No change if a sequence holds it. */
    public boolean to(@Nullable MachineMoves moves, String joint, double goal, double pace, long now) {
        if (!free(moves, joint)) {
            return false;
        }
        if (!joints.has(joint)) {
            joints.rest(joint, at(moves, joint, now), now);
        }
        return joints.to(joint, goal, pace, now);
    }

    /** Why this sequence cannot start now, for a log or a player; null if it can. */
    public @Nullable String hinders(MachineMoves moves, String name, long now) {
        if (!clock.mayStart(moves, name, now)) {
            return !moves.sequences().containsKey(name) ? "there is no sequence " + name : clock.idle() ? name + " runs only while another sequence waits for it" : clock.sequence() + " is running";
        }
        MachineMoves.Sequence s = moves.sequences().get(name);
        Set<String> held = clock.idle() ? Set.of() : clock.moves(moves, now).keySet();
        for (String joint : s.moves().keySet()) {
            if (!held.contains(joint) && !stands(moves, joint, s.start().get(joint), now)) {
                return joint + " does not stand at " + s.start().get(joint);
            }
        }
        for (Need need : MachineClock.conditions(moves, s)) {
            if (!stands(moves, need.joint(), need.at(), now)) {
                return need.joint() + " does not stand at " + need.at();
            }
        }
        return null;
    }

    private boolean stands(MachineMoves moves, String joint, double at, long now) {
        return !joints.goes(joint, now) && Math.abs(at(moves, joint, now) - at) <= NEAR;
    }

    /** Takes the joints that the sequence moves. No change if anything {@link #hinders} it. */
    public boolean start(MachineMoves moves, String name, long now) {
        if (hinders(moves, name, now) != null) {
            return false;
        }
        Set<String> stay = new HashSet<>();
        MachineClock.conditions(moves, moves.sequences().get(name)).forEach(need -> stay.add(need.joint()));
        stay.forEach(joint -> joints.rest(joint, at(moves, joint, now), now));
        clock = clock.start(moves, name, now);
        played = moves;
        return true;
    }

    /** 1 forward, 0 stops, -1 back; in between when power is short. */
    public boolean pace(MachineMoves moves, double pace, long now) {
        if (!clock.mayPace(moves, pace) || pace == clock.pace()) {
            return false;
        }
        clock = clock.paced(moves, pace, now);
        return true;
    }

    /** What the sequence waits for has come. No change if it waits for something else. A sequence that was waited for lets go by itself. */
    public boolean release(MachineMoves moves, String condition, long now) {
        if (!condition.equals(clock.awaits(moves, now)) || moves.sequences().containsKey(condition)) {
            return false;
        }
        clock = clock.released(moves, now);
        return true;
    }

    /** Ends a loop where it stands. */
    public boolean leave(MachineMoves moves, long now) {
        if (!clock.loops(moves)) {
            return false;
        }
        take(clock.over(moves, now, true, List.of()), now);
        return true;
    }

    /** @param fires marks that change the game now */
    public record Ticked(List<Mark> fires, boolean told) {}

    public Ticked tick(@Nullable MachineMoves moves, long now) {
        if (clock.idle()) {
            return new Ticked(List.of(), false);
        }
        if (moves == null || !clock.fits(moves)) {      // another file: the sequence is dropped, and its joints stay where the old one had them
            if (played != null && clock.fits(played)) {
                clock.moves(played, now).forEach((joint, value) -> joints.rest(joint, value, now));
            }
            clock = new MachineClock(clock.run(), "", 0, 0, now, 0, 0, null);
            return new Ticked(List.of(), true);
        }
        played = moves;
        MachineClock.Ticked ticked = clock.tick(moves, now);
        take(ticked, now);
        return new Ticked(ticked.fires(), ticked.told());
    }

    private void take(MachineClock.Ticked ticked, long now) {
        ticked.gives().forEach((joint, value) -> joints.rest(joint, value, now));
        clock = ticked.clock();
    }

    CompoundTag tell() {
        CompoundTag tag = new CompoundTag();
        tag.put("joints", joints.tell());
        if (!clock.idle()) {
            tag.put("clock", clock.tell());
        }
        return tag;
    }

    CompoundTag save(@Nullable MachineMoves moves, long now) {
        CompoundTag tag = new CompoundTag();
        Joints stand = joints;
        if (moves != null && clock.fits(moves) && !clock.idle()) {      // the held ones too, in case the world is opened with another file
            stand = new Joints();
            stand.load(joints.tell());
            for (var held : clock.moves(moves, now).entrySet()) {
                stand.rest(held.getKey(), held.getValue(), now);
            }
        }
        tag.put("joints", stand.save(now));
        if (!clock.idle()) {
            tag.put("clock", clock.save(moves, now));
        }
        return tag;
    }

    /** Reads both kinds. What comes from the world stands until {@link #wake}. */
    void load(CompoundTag tag) {
        joints.load(tag.getList("joints", Tag.TAG_COMPOUND));
        clock = tag.contains("clock") ? MachineClock.read(tag.getCompound("clock")) : MachineClock.IDLE;
    }

    void wake(long now) {
        joints.wake(now);
        clock = clock.wake(now);
    }
}
