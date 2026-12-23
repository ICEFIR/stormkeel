package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.module.MachineMoves.Mark;
import dev.projectneutron.neutron.module.MachineMoves.Sequence;
import dev.projectneutron.neutron.module.MachineMoves.Step;
import java.util.List;
import java.util.Map;
import net.minecraft.nbt.CompoundTag;
import org.jetbrains.annotations.Nullable;

/**
 * Where a machine stands in its sequence, and all that the server saves and sends about it. Between two changes both sides work out the same
 * clock from the server's game time, so nothing is sent while it runs. Every change gives a new clock; none is changed in place.
 *
 * <p>One sequence runs at a time. Another may start when the first has ended, or while the first stands at a wait that names it.
 *
 * @param run      counts the starts, so that a mark can fire once in each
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

    /** A machine that has never run. */
    public static final MachineClock REST = new MachineClock(0, "", 0, 0, 0, 0, 0, null);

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
        if (s == null) {
            return 0;
        }
        double way = value + pace * Math.max(0, time - since);
        if (s.loop()) {
            return way;
        }
        List<Step> waits = waits(s);
        double most = released < waits.size() ? waits.get(released).start() : s.length(), least = fired == 0 ? 0 : serverMarks(s).get(fired - 1).at();
        return Math.min(Math.max(way, least), Math.max(most, least));
    }

    /** Every joint's value at a game time, for {@link MachinePose}. */
    public Map<String, Double> pose(MachineMoves moves, double time) {
        Sequence s = of(moves);
        return s == null ? moves.rest() : s.pose(at(moves, time));
    }

    /** What the machine waits for at this time: the name of a condition or of a sequence; null if it does not wait. */
    public @Nullable String awaits(MachineMoves moves, long now) {
        Sequence s = of(moves);
        List<Step> waits = s == null ? List.of() : waits(s);
        return released < waits.size() && at(moves, now) >= waits.get(released).start() ? waits.get(released).await() : null;
    }

    public boolean ended(MachineMoves moves, long now) {
        Sequence s = of(moves);
        return s == null || !s.loop() && at(moves, now) >= s.length();
    }

    /** Whether this sequence may start now. A loop has no end: stop it first, see {@link #leave}. */
    public boolean mayStart(MachineMoves moves, String name, long now) {
        return moves.sequences().containsKey(name) && (ended(moves, now) && under == null || name.equals(awaits(moves, now)));
    }

    public MachineClock start(MachineMoves moves, String name, long now) {
        if (!mayStart(moves, name, now)) {
            throw new IllegalStateException(moves.machine() + " cannot start " + name + " while it runs " + sequence);
        }
        return new MachineClock(run + 1, name, 0, 1, now, 0, 0, name.equals(awaits(moves, now)) ? anchored(moves, now) : null);
    }

    /** The same moment, counted from now on. */
    private MachineClock anchored(MachineMoves moves, long now) {
        return new MachineClock(run, sequence, at(moves, now), pace, now, released, fired, under);
    }

    public MachineClock paced(MachineMoves moves, double pace, long now) {
        Sequence s = of(moves);
        if (!(Math.abs(pace) <= 1) || pace < 0 && s != null && s.loop()) {
            throw new IllegalArgumentException(moves.machine() + " cannot run " + sequence + " at the pace " + pace);
        }
        MachineClock here = anchored(moves, now);
        return new MachineClock(run, sequence, here.value, pace, now, released, fired, under);
    }

    /** Lets the clock go on past the wait at which it stands. */
    public MachineClock release(MachineMoves moves, long now) {
        if (awaits(moves, now) == null) {
            throw new IllegalStateException(moves.machine() + " does not wait");
        }
        MachineClock here = anchored(moves, now);
        return new MachineClock(run, sequence, here.value, pace, now, released + 1, fired, under);
    }

    /** Ends a loop where it stands at the end of a round, so that something else may start. */
    public MachineClock leave(MachineMoves moves) {
        Sequence s = of(moves);
        if (s == null || !s.loop()) {
            throw new IllegalStateException(moves.machine() + " runs no loop");
        }
        return new MachineClock(run, "", 0, 0, since, 0, 0, null);
    }

    /** The clock after a tick of the server, and the marks that fire in it, in their order. */
    public record Ticked(MachineClock clock, List<Mark> fires) {}

    /** To be called every tick of the server. A long tick loses no mark, and none fires twice. When a sequence ends for which another one waited, that one goes on. */
    public Ticked tick(MachineMoves moves, long now) {
        Sequence s = of(moves);
        if (s == null) {
            return new Ticked(this, List.of());
        }
        double at = at(moves, now);
        List<Mark> fires = pace <= 0 ? List.of() : serverMarks(s).stream().skip(fired).filter(m -> m.at() <= at).toList();
        MachineClock out = fires.isEmpty() ? this : new MachineClock(run, sequence, value, pace, since, released, fired + fires.size(), under);
        if (under != null && ended(moves, now)) {
            // a new run number: the marks of the first one stay counted in `fired`, and a client sees that something has changed
            out = new MachineClock(run, under.sequence, under.value, under.pace, now, under.released + 1, under.fired, under.under);
        }
        return new Ticked(out, fires);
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

    /** For saving: the clock as it stands. The time that passes until {@link #load} does not count. */
    public CompoundTag save(MachineMoves moves, long now) {
        return anchored(moves, now).write();
    }

    /** As it is, for a client. */
    public CompoundTag write() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("run", run);
        tag.putString("sequence", sequence);
        tag.putDouble("value", value);
        tag.putDouble("pace", pace);
        tag.putLong("since", since);
        tag.putInt("released", released);
        tag.putInt("fired", fired);
        if (under != null) {
            tag.put("under", under.write());
        }
        return tag;
    }

    public static MachineClock read(CompoundTag tag) {
        return read(tag, 0);
    }

    private static MachineClock read(CompoundTag tag, int depth) {
        MachineClock under = tag.contains("under") && depth < 8 ? read(tag.getCompound("under"), depth + 1) : null;
        return new MachineClock(tag.getInt("run"), tag.getString("sequence"), tag.getDouble("value"), tag.getDouble("pace"), tag.getLong("since"), tag.getInt("released"), tag.getInt("fired"), under);
    }

    /** From a saved world: goes on from here at this game time. What no longer fits the machine's file, after an update of the mod, stands at rest. */
    public static MachineClock load(MachineMoves moves, CompoundTag tag, long now) {
        MachineClock c = read(tag);
        return c.fits(moves) ? new MachineClock(c.run, c.sequence, c.value, c.pace, now, c.released, c.fired, c.under) : new MachineClock(c.run, "", 0, 0, now, 0, 0, null);
    }

    private boolean fits(MachineMoves moves) {
        Sequence s = of(moves);
        if (s == null) {
            return sequence.isEmpty() && under == null;
        }
        boolean stands = under == null || under.fits(moves) && sequence.equals(under.awaits(moves, under.since));
        return stands && value >= 0 && (s.loop() ? Double.isFinite(value) : value <= s.length()) && Math.abs(pace) <= 1 && released >= 0 && released <= waits(s).size() && fired >= 0 && fired <= serverMarks(s).size();
    }
}
