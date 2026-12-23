package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.module.MachineMoves.Mark;
import dev.projectneutron.neutron.module.MachineMoves.Need;
import dev.projectneutron.neutron.module.MachineMoves.Sequence;
import dev.projectneutron.neutron.module.MachineMoves.Step;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import org.jetbrains.annotations.Nullable;

/**
 * Which sequence a machine runs, and how far it has come. Between two changes both sides work out the same clock from the server's game time,
 * so nothing is sent while it runs. Every change gives a new clock; none is changed in place. Where joints stand that no sequence moves is
 * kept in {@link Joints}; {@link MachineRun} holds the two together.
 *
 * <p>One sequence runs at a time. Another may start only while the first stands at a wait that names it.
 *
 * @param run      counts the starts, so that a mark can fire once in each
 * @param sequence empty if none runs
 * @param value    ticks in the sequence at `since`
 * @param pace     ticks of the sequence in a tick of the game: 1 forward, 0 stopped, -1 back
 * @param since    the server's game time at the last change
 * @param released how many waits of this run were let go
 * @param fired    how many server marks of this run have fired
 * @param under    the clock that waits until this sequence has ended
 */
public record MachineClock(int run, String sequence, double value, double pace, long since, int released, int fired, @Nullable MachineClock under) {
    /** Ticks after which a client no longer plays a mark that it learns of late. */
    static final int STALE = 10;
    /** Of a clock read from the world, until {@link #wake}: no tick is after it, so it stands. */
    private static final long ASLEEP = Long.MAX_VALUE;

    public static final MachineClock IDLE = new MachineClock(0, "", 0, 0, 0, 0, 0, null);

    public boolean idle() {
        return sequence.isEmpty();
    }

    private Sequence of(MachineMoves moves) {
        return moves.sequences().get(sequence);
    }

    private static List<Step> waits(Sequence s) {
        return s.steps().stream().filter(step -> !step.await().isEmpty()).toList();
    }

    private static List<Mark> serverMarks(Sequence s) {
        return s.marks().stream().filter(Mark::server).toList();
    }

    /** The clock at a game time, whole or between two ticks. It never runs past a wait that was not let go, nor back past the last server mark. */
    public double at(MachineMoves moves, double time) {
        Sequence s = of(moves);
        double way = value + pace * Math.max(0, time - since);
        if (s == null || s.loop()) {
            return way;
        }
        List<Step> waits = waits(s);
        double most = released < waits.size() ? waits.get(released).start() : s.length(), least = least(s);
        return Math.min(Math.max(way, least), Math.max(most, least));
    }

    private double least(Sequence s) {
        List<Mark> marks = serverMarks(s);
        return fired <= 0 || marks.isEmpty() ? 0 : marks.get(Math.min(fired, marks.size()) - 1).at();
    }

    /** The joints that it moves, and where they are at a game time. It has no say about any other. */
    public Map<String, Double> moves(MachineMoves moves, double time) {
        Map<String, Double> out = under == null ? new HashMap<>() : under.moves(moves, under.since);
        Sequence s = of(moves);
        if (s != null) {
            Map<String, Double> pose = s.pose(at(moves, time));
            s.moves().keySet().forEach(joint -> out.put(joint, pose.get(joint)));
        }
        return out;
    }

    /** The joints that nothing else may move now: those it moves, and those that must stand still for them. */
    public Set<String> holds(MachineMoves moves) {
        Set<String> out = under == null ? new HashSet<>() : under.holds(moves);
        Sequence s = of(moves);
        if (s != null) {
            out.addAll(s.moves().keySet());
            conditions(moves, s).forEach(need -> out.add(need.joint()));
        }
        return out;
    }

    /** What the server has to see to before this sequence starts. */
    static List<Need> conditions(MachineMoves moves, Sequence s) {
        return moves.needs().stream().filter(need -> need.server() && s.moves().containsKey(need.move())).toList();
    }

    /** What the machine waits for at this time: the name of a condition or of a sequence; null if it does not wait. */
    public @Nullable String awaits(MachineMoves moves, long now) {
        Sequence s = of(moves);
        List<Step> waits = s == null ? List.of() : waits(s);
        return released < waits.size() && at(moves, now) >= waits.get(released).start() ? waits.get(released).await() : null;
    }

    /** Whether the clock is free for this sequence. Where the joints stand is not asked here. */
    boolean mayStart(MachineMoves moves, String name, long now) {
        return moves.sequences().containsKey(name) && (idle() ? moves.sequences().values().stream().noneMatch(s -> waits(s).stream().anyMatch(w -> w.await().equals(name))) : name.equals(awaits(moves, now)));
    }

    MachineClock start(MachineMoves moves, String name, long now) {
        return new MachineClock(run + 1, name, 0, 1, now, 0, 0, idle() ? null : anchored(moves, now));
    }

    /** The same moment, counted from now on. */
    private MachineClock anchored(MachineMoves moves, long now) {
        return new MachineClock(run, sequence, at(moves, now), pace, now, released, fired, under);
    }

    boolean mayPace(MachineMoves moves, double pace) {
        Sequence s = of(moves);
        return s != null && Math.abs(pace) <= 1 && (pace >= 0 || !s.loop());
    }

    MachineClock paced(MachineMoves moves, double pace, long now) {
        return new MachineClock(run, sequence, at(moves, now), pace, now, released, fired, under);
    }

    /** Past the wait at which it stands. */
    MachineClock released(MachineMoves moves, long now) {
        return new MachineClock(run, sequence, at(moves, now), pace, now, released + 1, fired, under);
    }

    boolean loops(MachineMoves moves) {
        Sequence s = of(moves);
        return s != null && s.loop();
    }

    /**
     * @param fires marks that change the game now, in their order
     * @param gives joints that it no longer moves, and where it leaves them
     * @param told  whether the players have to hear of it; that a mark has fired is only saved
     */
    public record Ticked(MachineClock clock, List<Mark> fires, Map<String, Double> gives, boolean told) {}

    /** To be called every tick of the server. A long tick loses no mark, and none fires twice in one run. At its end, or when it has gone back all the way, a sequence is over. */
    Ticked tick(MachineMoves moves, long now) {
        Sequence s = of(moves);
        if (s == null) {
            return new Ticked(this, List.of(), Map.of(), false);
        }
        double at = at(moves, now);
        List<Mark> fires = pace <= 0 ? List.of() : serverMarks(s).stream().skip(fired).filter(m -> m.at() <= at).toList();
        MachineClock out = fires.isEmpty() ? this : new MachineClock(run, sequence, value, pace, since, released, fired + fires.size(), under);
        // stopped or going back it is not over, or a mark at its very end would be lost
        boolean done = pace > 0 && !s.loop() && at >= s.length(), undone = pace < 0 && at <= 0;
        return done || undone ? out.over(moves, now, done, fires) : new Ticked(out, fires, Map.of(), false);
    }

    /** Ends it here. A loop has no end of its own. */
    Ticked over(MachineMoves moves, long now, boolean done, List<Mark> fires) {
        Map<String, Double> gives = moves(moves, now);
        if (under == null) {
            return new Ticked(new MachineClock(run, "", 0, 0, now, 0, 0, null), fires, gives, true);
        }
        under.moves(moves, now).keySet().forEach(gives::remove);
        // it keeps the newer number of the run, so that the next start gets one that nobody has seen; what has fired stays counted
        return new Ticked(new MachineClock(run, under.sequence, under.value, under.pace, now, under.released + (done ? 1 : 0), under.fired, under.under), fires, gives, true);
    }

    /** The marks that a client plays between two moments of its own drawing. What it learns of too late, or while the clock goes back, stays silent. */
    public List<Mark> heard(MachineMoves moves, double before, double now) {
        Sequence s = of(moves);
        if (s == null || pace <= 0 || now < since) {
            return List.of();
        }
        double from = Math.max(before, now - STALE);
        boolean first = value == 0 && released == 0 && fired == 0;      // a mark at 0 belongs to the start
        return s.passed(from >= since ? at(moves, from) : first ? -1 : value, at(moves, now));
    }

    /** For the players: with the tick of the last change, so one who comes late sees the same. */
    CompoundTag tell() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("run", run);
        tag.putString("sequence", sequence);
        tag.putDouble("value", value);
        tag.putDouble("pace", pace);
        tag.putLong("since", since);
        tag.putInt("released", released);
        tag.putInt("fired", fired);
        if (under != null) {
            tag.put("under", under.tell());
        }
        return tag;
    }

    /** For the world: as it stands now. It goes on at {@link #wake}, so the time in between does not count. */
    CompoundTag save(@Nullable MachineMoves moves, long now) {
        CompoundTag tag = (moves == null || of(moves) == null ? this : anchored(moves, now)).tell();
        tag.remove("since");
        return tag;
    }

    /** Reads both kinds. Whether it still fits the machine's file is asked later, by {@link #fits}. */
    static MachineClock read(CompoundTag tag) {
        return read(tag, 0);
    }

    private static MachineClock read(CompoundTag tag, int depth) {
        MachineClock under = tag.contains("under") && depth < 8 ? read(tag.getCompound("under"), depth + 1) : null;
        double value = tag.getDouble("value"), pace = tag.getDouble("pace");
        int released = tag.getInt("released"), fired = tag.getInt("fired");
        if (released < 0 || fired < 0 || !Double.isFinite(value) || !(Math.abs(pace) <= 1) || under != null && under.idle()) {
            return new MachineClock(tag.getInt("run"), "", 0, 0, 0, 0, 0, null);
        }
        return new MachineClock(tag.getInt("run"), tag.getString("sequence"), value, pace, tag.contains("since") ? tag.getLong("since") : ASLEEP, released, fired, under);
    }

    MachineClock wake(long now) {
        return since == ASLEEP ? new MachineClock(run, sequence, value, pace, now, released, fired, under) : this;
    }

    /** Whether it can go on with this file; after an update or a reload the file may be another one. */
    boolean fits(MachineMoves moves) {
        if (idle()) {
            return under == null;
        }
        Sequence s = of(moves);
        return s != null && value >= 0 && (s.loop() || value <= s.length()) && released >= 0 && released <= waits(s).size() && fired >= 0 && fired <= serverMarks(s).size()
            && (pace >= 0 || !s.loop()) && (under == null || under.fits(moves) && sequence.equals(under.awaits(moves, under.since)));
    }
}
