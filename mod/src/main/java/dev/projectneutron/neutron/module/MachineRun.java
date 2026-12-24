package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.module.MachineClock.Fired;
import dev.projectneutron.neutron.module.MachineMoves.Hold;
import dev.projectneutron.neutron.module.MachineMoves.Need;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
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
    private static final long NEVER = Long.MAX_VALUE;

    private final Joints joints = new Joints();
    private MachineClock clock = MachineClock.IDLE;
    /** The file that the running sequence was last played from. */
    private @Nullable MachineMoves played;
    /** The loop that runs because the drive of the ship wants it, empty if none does. Another one that somebody started is none of the drive's business. */
    private String driven = "";
    /** The clock comes from the world and has not been ticked yet. */
    private boolean saved;

    /** At this tick the machine stands still, for somebody who has no room. Until it goes on it is this tick for all that is asked or ordered. */
    private long waits = NEVER;

    boolean waiting() {
        return waits != NEVER;
    }

    void waitAt(long tick) {
        waits = tick;
    }

    /** It goes on from where it waited, as if the time in between had not been. Returns how long that was. */
    long goOn(long now) {
        long gone = waiting() ? now - waits : 0;
        if (waiting()) {
            joints.shift(gone);
            clock = clock.shifted(gone);
            waits = NEVER;
        }
        return gone;
    }

    /** The time of the machine at a tick of the level. */
    long time(long tick) {
        return Math.min(tick, waits);
    }

    double time(double tick) {
        return waiting() ? Math.min(tick, waits) : tick;
    }

    public Joints joints() {
        return joints;
    }

    public MachineClock clock() {
        return clock;
    }

    /** Whether a goal may move this joint now. A gun must ask this of its barrel before it fires, for its kick is a goal too. */
    public boolean free(@Nullable MachineMoves moves, String joint) {
        MachineMoves file = file(moves);
        return file == null || clock.idle() || !clock.holds(file).contains(joint);
    }

    /**
     * The file for the running sequence. After a reload a player has the new one a moment before the server's word about this machine; until
     * then the old one goes on. Null if neither fits.
     */
    private @Nullable MachineMoves file(@Nullable MachineMoves moves) {
        if (moves != null && clock.fits(moves, saved)) {
            played = moves;
            return moves;
        }
        return played != null && clock.fits(played, saved) ? played : null;
    }

    /** Whether an order from the server can be carried out with this file. */
    private boolean knows(MachineMoves moves) {
        return clock.fits(moves, saved);
    }

    private double at(@Nullable MachineMoves moves, String joint, double tick) {
        return joints.has(joint) || moves == null ? joints.at(joint, tick) : moves.rest().getOrDefault(joint, 0.0);
    }

    /** Where all leading joints are, for {@link MachinePose}. Drawing, touching and pushing ask the same. */
    public Map<Integer, Double> at(Machine machine, @Nullable MachineMoves moves, double level) {
        double tick = time(level);
        Map<Integer, Double> out = new HashMap<>();
        if (moves != null) {
            out.putAll(MachineMoves.joints(machine, moves.rest()));
        }
        out.putAll(joints.at(machine, tick));
        MachineMoves file = file(moves);
        if (file != null) {
            out.putAll(MachineMoves.joints(machine, clock.moves(file, tick)));
        }
        return out;
    }

    /** The same for the moment of a mark, which may lie before the end of the tick in which it fires. */
    Map<Integer, Double> at(Machine machine, @Nullable MachineMoves moves, Fired fired, long now) {
        Map<Integer, Double> out = at(machine, moves, now);
        out.putAll(MachineMoves.joints(machine, fired.at()));
        return out;
    }

    /** What the machine carries, by the index of the thing, and who holds it. Nothing once the sequence is over: then the game knows what became of it.
     * Nothing either in the moment after a reload in which an older file goes on: its numbers belong to another list of parts and things. */
    public Map<Integer, Hold> carries(@Nullable MachineMoves moves, double tick) {
        MachineMoves file = file(moves);
        return file == null || file != moves ? Map.of() : clock.carries(file, time(tick));
    }

    /** Whether anything has gone on by itself since its last order, and so may stand elsewhere than the world last heard. It stays so after an arrival. */
    boolean moved() {
        return joints.moved() || !clock.idle() && clock.pace() != 0;
    }

    // What follows is for the server alone. Each returns whether anything changed, and so has to be told.

    /** A goal for one joint, which must be one that leads. No change if a sequence holds it. */
    public boolean to(@Nullable MachineMoves moves, String joint, double goal, double pace, long tick) {
        long now = time(tick);
        if (!free(moves, joint)) {
            return false;
        }
        if (!joints.has(joint)) {
            joints.rest(joint, at(moves, joint, now), now);
        }
        return joints.to(joint, goal, pace, now);
    }

    /** One joint stands there from this very tick on. No change if a sequence holds it. */
    boolean stand(@Nullable MachineMoves moves, String joint, double value, long tick) {
        return free(moves, joint) && joints.rest(joint, value, time(tick));
    }

    boolean stands(String joint, double value, long tick) {
        return Math.abs(joints.at(joint, time(tick)) - value) < 1e-6;
    }

    /** Why this sequence cannot start now, for a log or a player; null if it can. */
    public @Nullable String hinders(MachineMoves moves, String name, long tick) {
        long now = time(tick);
        if (!knows(moves)) {
            return "the file of " + clock.sequence() + " has changed";
        }
        if (!clock.mayStart(moves, name, now)) {
            return !moves.sequences().containsKey(name) ? "there is no sequence " + name : clock.idle() ? name + " runs only while another sequence waits for it" : clock.sequence() + " is running";
        }
        MachineMoves.Sequence s = moves.sequences().get(name);
        Map<String, Double> held = clock.idle() ? Map.of() : clock.moves(moves, now);
        for (String joint : s.moves().keySet()) {
            if (!held.containsKey(joint) && !stands(moves, joint, s.start().get(joint), now)) {
                return joint + " does not stand at " + s.start().get(joint);
            }
        }
        for (Need need : MachineClock.conditions(moves, s)) {
            if (held.containsKey(need.joint()) ? Math.abs(held.get(need.joint()) - need.at()) > NEAR : !stands(moves, need.joint(), need.at(), now)) {
                return need.joint() + " does not stand at " + need.at();
            }
        }
        return null;
    }

    private boolean stands(MachineMoves moves, String joint, double at, long now) {
        return !joints.goes(joint, now) && Math.abs(at(moves, joint, now) - at) <= NEAR;
    }

    /** Takes the joints that the sequence moves. No change if anything {@link #hinders} it. */
    public boolean start(MachineMoves moves, String name, long tick) {
        return start(moves, name, null, tick);
    }

    /** @param who starts it, see {@link MachineClock#who} */
    public boolean start(MachineMoves moves, String name, @Nullable UUID who, long tick) {
        long now = time(tick);
        if (hinders(moves, name, now) != null) {
            return false;
        }
        Set<String> stay = new HashSet<>();
        MachineClock.conditions(moves, moves.sequences().get(name)).forEach(need -> stay.add(need.joint()));
        stay.removeAll(clock.holds(moves));
        stay.forEach(joint -> joints.rest(joint, at(moves, joint, now), now));
        clock = clock.start(moves, name, who, now);
        played = moves;
        saved = false;
        return true;
    }

    /** 1 forward, 0 stops, -1 back; in between when power is short. */
    public boolean pace(MachineMoves moves, double pace, long tick) {
        long now = time(tick);
        if (!knows(moves) || !clock.mayPace(moves, pace) || pace == clock.pace()) {
            return false;
        }
        clock = clock.paced(moves, pace, now);
        return true;
    }

    /** What the sequence waits for has come. No change if it waits for something else. A sequence that was waited for lets go by itself. */
    public boolean release(MachineMoves moves, String condition, long tick) {
        long now = time(tick);
        if (!knows(moves) || !condition.equals(clock.awaits(moves, now)) || moves.sequences().containsKey(condition)) {
            return false;
        }
        clock = clock.released(moves, now);
        return true;
    }

    /** Ends a loop where it stands. */
    public boolean leave(MachineMoves moves, long tick) {
        long now = time(tick);
        if (!knows(moves) || !clock.loops(moves)) {
            return false;
        }
        take(clock.over(moves, now, true, List.of()), now);
        return true;
    }

    /**
     * Keeps the loop that runs with the drive of the ship at its pace. At 0 it stands where it is, for it can begin only at its beginning. If another
     * loop is named, or none any more, the old one is left where it stands. To be called every tick, before {@link #tick}.
     *
     * @param loop one that begins at rest, see {@link MachineDrive}; null if nothing here runs with the drive
     */
    boolean follow(@Nullable MachineMoves moves, @Nullable String loop, double pace, long tick) {
        long now = time(tick);     // while it waits for somebody the drive may change its pace, but not its place
        if (!clock.sequence().equals(driven)) {
            driven = "";      // it is over, or its file has changed
        }
        if (moves == null) {
            return false;
        }
        boolean told = !driven.isEmpty() && !driven.equals(loop) && leave(moves, now);
        if (loop == null) {
            return told;
        }
        if (clock.idle() && pace > 0) {
            told |= start(moves, loop, now) || home(moves, moves.sequences().get(loop), now);
        }
        if (clock.sequence().equals(loop)) {
            driven = loop;
            told |= pace(moves, pace, now);
        }
        return told;
    }

    /** Whether these joints stand there, and nothing moves them. */
    boolean rests(@Nullable MachineMoves moves, Map<String, Double> places, long tick) {
        long now = time(tick);
        return places.entrySet().stream().allMatch(e -> free(moves, e.getKey()) && !joints.goes(e.getKey(), now) && Math.abs(at(moves, e.getKey(), now) - e.getValue()) <= NEAR);
    }

    /** Sends the joints of a sequence to where it begins, within five seconds. One that nothing has moved yet is there. */
    private boolean home(MachineMoves moves, MachineMoves.Sequence s, long now) {
        boolean told = false;
        for (String joint : s.moves().keySet()) {
            double from = joints.at(joint, now), to = s.start().get(joint);
            if (joints.has(joint) && !joints.goes(joint, now) && from != to) {
                told |= to(moves, joint, to, Math.abs(to - from) / 100, now);
            }
        }
        return told;
    }

    /** @param fires marks that change the game now */
    public record Ticked(List<Fired> fires, boolean told) {}

    public Ticked tick(@Nullable MachineMoves moves, long now) {
        if (clock.idle() || waiting()) {
            return new Ticked(List.of(), false);
        }
        if (moves == null || !knows(moves)) {      // another file: the sequence is dropped, and its joints stay where the old one had them
            MachineMoves old = file(moves);
            if (old != null) {
                clock.moves(old, now).forEach((joint, value) -> joints.rest(joint, value, now));
            }
            clock = clock.over(now);
            saved = false;
            return new Ticked(List.of(), true);
        }
        played = moves;
        saved = false;
        MachineClock.Ticked ticked = clock.tick(moves, now);
        take(ticked, now);
        return new Ticked(ticked.fires(), ticked.told());
    }

    private void take(MachineClock.Ticked ticked, long now) {
        ticked.gives().forEach((joint, value) -> joints.rest(joint, value, now));
        clock = ticked.clock();
    }

    /** For the players. A clock from the world that will not be accepted at the first tick is not told as if it were good. */
    CompoundTag tell(@Nullable MachineMoves moves, long tick) {
        long now = time(tick);
        CompoundTag tag = new CompoundTag();
        tag.put("joints", joints.tell());
        if (waiting()) {
            tag.putLong("waits", waits);   // the world does not store it: whoever had no room may be gone
        }
        if (clock.run() > 0) {      // also while nothing runs, or the runs would be counted anew
            tag.put("clock", (saved && file(moves) == null ? clock.over(now) : clock).tell());
        }
        return tag;
    }

    CompoundTag save(@Nullable MachineMoves moves, long tick) {
        long now = time(tick);
        CompoundTag tag = new CompoundTag();
        Joints stand = joints;
        MachineMoves file = clock.idle() ? null : file(moves);
        if (file != null) {      // the held ones too, in case the world is opened with another file
            stand = new Joints();
            stand.load(joints.tell());
            for (var held : clock.moves(file, now).entrySet()) {
                stand.rest(held.getKey(), held.getValue(), now);
            }
        }
        tag.put("joints", stand.save(now));
        if (clock.run() > 0) {      // also while nothing runs, or the runs would be counted anew
            tag.put("clock", clock.save(file, now));
        }
        if (!driven.isEmpty()) {
            tag.putString("driven", driven);
        }
        return tag;
    }

    /** Reads both kinds. What comes from the world stands until {@link #wake}. */
    void load(CompoundTag tag) {
        joints.load(tag.getList("joints", Tag.TAG_COMPOUND));
        clock = tag.contains("clock") ? MachineClock.read(tag.getCompound("clock")) : MachineClock.IDLE;
        saved = !tag.getCompound("clock").contains("since");
        waits = tag.contains("waits") ? tag.getLong("waits") : NEVER;
        driven = tag.getString("driven");
    }

    void wake(long now) {
        joints.wake(now);
        clock = clock.wake(now);
    }
}
