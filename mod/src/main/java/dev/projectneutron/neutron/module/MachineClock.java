package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.module.MachineMoves.Hold;
import dev.projectneutron.neutron.module.MachineMoves.Load;
import dev.projectneutron.neutron.module.MachineMoves.Mark;
import dev.projectneutron.neutron.module.MachineMoves.Need;
import dev.projectneutron.neutron.module.MachineMoves.Sequence;
import dev.projectneutron.neutron.module.MachineMoves.Step;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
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
 * @param print    of the file it was started from, see {@link MachineMoves#print}
 * @param who      who started this very run, for what a mark of it does; null if nobody did. Only the server knows, and the world keeps it.
 * @param under    the clock that waits until this sequence has ended
 */
public record MachineClock(int run, String sequence, double value, double pace, long since, int released, int fired, long print, @Nullable UUID who, @Nullable MachineClock under) {
    /** Ticks after which a client no longer plays a mark that it learns of late. */
    static final int STALE = 10;
    /** Of a clock read from the world, until {@link #wake}: no tick is after it, so it stands. */
    private static final long ASLEEP = Long.MAX_VALUE;

    public static final MachineClock IDLE = new MachineClock(0, "", 0, 0, 0, 0, 0, 0, null, null);

    public boolean idle() {
        return sequence.isEmpty();
    }

    /** Whether this sequence runs, or waits for another one that runs. */
    boolean runs(String name) {
        return sequence.equals(name) || under != null && under.runs(name);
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
        double most = released < waits.size() ? waits.get(released).start() : s.length(), least = passed(s) == 0 ? 0 : serverMarks(s).get(passed(s) - 1).at();
        return Math.min(Math.max(way, least), Math.max(most, least));
    }

    /** How many server marks lie behind it: those that have fired, and those up to `value`, for there it has been, whichever way it goes now. */
    private int passed(Sequence s) {
        return Math.max(Math.min(fired, serverMarks(s).size()), upTo(s, value));
    }

    private static int upTo(Sequence s, double place) {
        return (int) serverMarks(s).stream().filter(mark -> mark.at() <= place).count();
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

    /** By the index of each thing that is there at a game time, who holds it. What a waiting sequence carries stays where it is. */
    public Map<Integer, Hold> carries(MachineMoves moves, double time) {
        Map<Integer, Hold> out = under == null ? new HashMap<>() : under.carries(moves, under.since);
        if (moves.loads().containsKey(sequence)) {
            double at = at(moves, time);
            for (Load load : moves.loads().get(sequence)) {
                load.holds().stream().filter(hold -> hold.at() <= at).reduce((a, b) -> b).ifPresent(hold -> {
                    if (hold.by() < 0) {
                        out.remove(load.thing());
                    } else {
                        out.put(load.thing(), hold);
                    }
                });
            }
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

    /** Where joints that this sequence does not move itself have to stand, from its start to its end. */
    static List<Need> conditions(MachineMoves moves, Sequence s) {
        return moves.needs().stream().filter(need -> s.moves().containsKey(need.move()) && !s.moves().containsKey(need.joint())).toList();
    }

    /** What the machine waits for at this time: the name of a condition or of a sequence; null if it does not wait. */
    public @Nullable String awaits(MachineMoves moves, long now) {
        Sequence s = of(moves);
        List<Step> waits = s == null ? List.of() : waits(s);
        return released < waits.size() && at(moves, now) >= waits.get(released).start() ? waits.get(released).await() : null;
    }

    /** Whether the clock is free for this sequence. Where the joints stand is not asked here. */
    boolean mayStart(MachineMoves moves, String name, long now) {
        return moves.sequences().containsKey(name) && (idle() ? !moves.hosted(name) : name.equals(awaits(moves, now)));
    }

    MachineClock start(MachineMoves moves, String name, @Nullable UUID who, long now) {
        return new MachineClock(run + 1, name, 0, 1, now, 0, 0, moves.print(), who, idle() ? null : anchored(moves, now));
    }

    /** No sequence, but the runs are still counted. */
    MachineClock over(long now) {
        return new MachineClock(run, "", 0, 0, now, 0, 0, 0, null, null);
    }

    /** The same moment, counted from now on. */
    private MachineClock anchored(MachineMoves moves, long now) {
        return new MachineClock(run, sequence, at(moves, now), pace, now, released, fired, print, who, under);
    }

    boolean mayPace(MachineMoves moves, double pace) {
        Sequence s = of(moves);
        return s != null && Math.abs(pace) <= 1 && (pace >= 0 || !s.loop());
    }

    MachineClock paced(MachineMoves moves, double pace, long now) {
        return new MachineClock(run, sequence, at(moves, now), pace, now, released, fired, print, who, under);
    }

    /** Past the wait at which it stands. */
    MachineClock released(MachineMoves moves, long now) {
        return new MachineClock(run, sequence, at(moves, now), pace, now, released + 1, fired, print, who, under);
    }

    boolean loops(MachineMoves moves) {
        Sequence s = of(moves);
        return s != null && s.loop();
    }

    /**
     * A server mark that the clock has passed. A tick may end after it, at another place of the machine.
     *
     * @param at  the joints that the run and those that wait for it move, where they stood at the mark
     * @param who started the run that the mark belongs to
     */
    public record Fired(Mark mark, Map<String, Double> at, @Nullable UUID who) {}

    /**
     * @param fires marks that change the game now, in their order
     * @param gives joints that it no longer moves, and where it leaves them
     * @param told  whether the players have to hear of it; that a mark has fired is only saved
     */
    public record Ticked(MachineClock clock, List<Fired> fires, Map<String, Double> gives, boolean told) {}

    /** To be called every tick of the server. A long tick loses no mark, and none fires twice in one run. At its end, or when it has gone back all the way, a sequence is over. */
    Ticked tick(MachineMoves moves, long now) {
        Sequence s = of(moves);
        if (s == null) {
            return new Ticked(this, List.of(), Map.of(), false);
        }
        double at = at(moves, now);
        List<Fired> fires = new ArrayList<>();
        List<Mark> marks = serverMarks(s);
        MachineClock host = under == null ? null : under.settled(moves, fires);      // what it passed on its last way to the wait
        int passed = Math.max(passed(s), pace > 0 ? upTo(s, at) : 0);
        marks.subList(Math.min(fired, passed), passed).forEach(mark -> fires.add(fires(moves, s, mark)));
        MachineClock out = fires.isEmpty() ? this : new MachineClock(run, sequence, value, pace, since, released, passed, print, who, host);
        // stopped at its end it stands there until it may go on; turned back there it cannot leave any more once a mark at the very end has fired
        boolean done = !s.loop() && at >= s.length() && (pace > 0 || pace < 0 && passed > 0 && marks.get(passed - 1).at() >= s.length()), undone = pace < 0 && at <= 0;
        return done || undone ? out.over(moves, now, done, fires) : new Ticked(out, fires, Map.of(), false);
    }

    private Fired fires(MachineMoves moves, Sequence s, Mark mark) {
        Map<String, Double> at = under == null ? new HashMap<>() : under.moves(moves, under.since), pose = s.pose(mark.at());
        s.moves().keySet().forEach(joint -> at.put(joint, pose.get(joint)));
        return new Fired(mark, at, who);
    }

    /** With all marks fired that lie behind it. */
    private MachineClock settled(MachineMoves moves, List<Fired> fires) {
        Sequence s = of(moves);
        MachineClock host = under == null ? null : under.settled(moves, fires);
        serverMarks(s).subList(Math.min(fired, passed(s)), passed(s)).forEach(mark -> fires.add(fires(moves, s, mark)));
        return new MachineClock(run, sequence, value, pace, since, released, passed(s), print, who, host);
    }

    /** Ends it here. A loop has no end of its own. */
    Ticked over(MachineMoves moves, long now, boolean done, List<Fired> fires) {
        Map<String, Double> gives = moves(moves, now);
        if (under == null) {
            return new Ticked(over(now), fires, gives, true);
        }
        under.moves(moves, now).keySet().forEach(gives::remove);
        // it keeps the newer number of the run, so that the next start gets one that nobody has seen; what has fired stays counted
        return new Ticked(new MachineClock(run, under.sequence, under.value, under.pace, now, under.released + (done ? 1 : 0), under.fired, under.print, under.who, under.under), fires, gives, true);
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
        tag.putLong("print", print);
        if (under != null) {
            tag.put("under", under.tell());
        }
        return tag;
    }

    /** For the world: as it stands now. It goes on at {@link #wake}, so the time in between does not count. */
    CompoundTag save(@Nullable MachineMoves moves, long now) {
        MachineClock stands = moves == null || of(moves) == null ? this : anchored(moves, now);
        CompoundTag tag = stands.tell();
        tag.remove("since");
        for (CompoundTag at = tag; stands != null; stands = stands.under, at = at.getCompound("under")) {
            if (stands.who != null) {
                at.putUUID("who", stands.who);
            }
        }
        return tag;
    }

    /** Reads both kinds. Whether it still fits the machine's file is asked later, by {@link #fits}. */
    static MachineClock read(CompoundTag tag) {
        return read(tag, 0);
    }

    private static MachineClock read(CompoundTag tag, int depth) {
        MachineClock under = tag.contains("under") && depth < MachineMoves.MOST_HOSTS ? read(tag.getCompound("under"), depth + 1) : null;
        double value = tag.getDouble("value"), pace = tag.getDouble("pace");
        int released = tag.getInt("released"), fired = tag.getInt("fired");
        if (released < 0 || fired < 0 || !Double.isFinite(value) || !(Math.abs(pace) <= 1) || under != null && under.idle()) {
            return new MachineClock(tag.getInt("run"), "", 0, 0, 0, 0, 0, 0, null, null);
        }
        return new MachineClock(tag.getInt("run"), tag.getString("sequence"), value, pace, tag.contains("since") ? tag.getLong("since") : ASLEEP, released, fired, tag.getLong("print"), tag.hasUUID("who") ? tag.getUUID("who") : null, under);
    }

    /** The same so many ticks later: the time in between has not been. */
    MachineClock shifted(long ticks) {
        return new MachineClock(run, sequence, value, pace, since + ticks, released, fired, print, who, under);
    }

    MachineClock wake(long now) {
        return since == ASLEEP ? new MachineClock(run, sequence, value, pace, now, released, fired, print, who, under) : this;
    }

    /**
     * Whether it can go on with this file: it was started from the very same, and its numbers go together.
     *
     * @param saved it comes from the world, where `value` is the place at which it was saved. In what players are told, more marks may have
     *              fired since the place that `value` names.
     */
    boolean fits(MachineMoves moves, boolean saved) {
        if (idle()) {
            return under == null;
        }
        Sequence s = of(moves);
        if (s == null || print != moves.print() || pace < 0 && s.loop() || value < 0 || !s.loop() && value > s.length()) {
            return false;
        }
        List<Step> waits = waits(s);
        List<Mark> marks = serverMarks(s);
        // a wait that was let go stays so in this run, also when the machine has gone back past it
        return released <= waits.size() && (released == waits.size() || value <= waits.get(released).start())
            && fired <= marks.size() && (!saved || fired == 0 || marks.get(fired - 1).at() <= value)
            && (under == null ? !moves.hosted(sequence) : under.fits(moves, saved) && under.awaitsAt(moves, sequence));
    }

    private boolean awaitsAt(MachineMoves moves, String name) {
        List<Step> waits = waits(of(moves));
        return released < waits.size() && value == waits.get(released).start() && waits.get(released).await().equals(name);
    }
}
