package dev.projectneutron.neutron.crane;

import java.util.List;
import java.util.function.IntFunction;
import java.util.stream.IntStream;

/**
 * One trip of a crane: where it began and where it stops. Everything in between follows from that, so server and players work out the same
 * from a few numbers and a clock. {@link CranePlanner} makes trips that touch nothing.
 *
 * <p>From stop to stop: first every grab that hangs lower than `clear` goes up to it; then portal and grabs go over, all with one clock, so
 * that no two of them come nearer to each other than they are at one of the two ends; then the grabs that work go straight to their height,
 * and move their jaws there.
 */
public record CraneTrip(CraneShape shape, Pose start, List<Stop> stops) {
    /** What the jaws of a grab do at a stop. A grab that does nothing stays above. */
    public enum Work { NOTHING, TAKE, SET, WAIT }

    /**
     * What one grab does there.
     *
     * @param z its height, for all but NOTHING. WAIT goes there and moves no jaws.
     */
    public record Grab(double y, double z, Work work) {}

    /** @param clear every grab is at least so high while they go over */
    public record Stop(double x, double clear, List<Grab> grabs) {
        public Stop {
            grabs = List.copyOf(grabs);
        }
    }

    /** One grab. `shut` goes from 0, open, to 1. */
    public record Hang(double y, double z, double shut) {}

    /** Where a crane is. `grabs` begin with the one at the lowest y. */
    public record Pose(double x, List<Hang> grabs) {
        public Pose {
            grabs = List.copyOf(grabs);
        }
    }

    public CraneTrip {
        stops = List.copyOf(stops);
        if (!shape.holds(start)) {
            throw new IllegalArgumentException("a crane cannot stand like this: " + start);
        }
        if (stops.stream().anyMatch(stop -> stop.grabs.size() != shape.grabs())) {
            throw new IllegalArgumentException("not every grab has its place");
        }
    }

    /** The four parts of the way to a stop, in ticks, and where it begins. */
    private record Way(Pose from, Pose up, Pose there, Pose down, Pose done, int rise, int over, int sink, int jaws) {
        int length() {
            return rise + over + sink + jaws;
        }
    }

    private Way way(Pose from, Stop stop) {
        Pose up = new Pose(from.x, each(g -> new Hang(from.grabs.get(g).y, Math.max(from.grabs.get(g).z, stop.clear), from.grabs.get(g).shut)));
        Pose there = new Pose(stop.x, each(g -> new Hang(stop.grabs.get(g).y, up.grabs.get(g).z, up.grabs.get(g).shut)));
        Pose down = new Pose(stop.x, each(g -> stop.grabs.get(g).work == Work.NOTHING ? there.grabs.get(g)
            : new Hang(stop.grabs.get(g).y, stop.grabs.get(g).z, there.grabs.get(g).shut)));
        Pose done = new Pose(stop.x, each(g -> new Hang(down.grabs.get(g).y, down.grabs.get(g).z,
            stop.grabs.get(g).work == Work.TAKE ? 1 : stop.grabs.get(g).work == Work.SET ? 0 : down.grabs.get(g).shut)));
        int rise = 0, over = ticks(Math.abs(stop.x - from.x), shape.roll()), sink = 0;
        boolean jaws = false;
        for (int g = 0; g < shape.grabs(); g++) {
            rise = Math.max(rise, ticks(up.grabs.get(g).z - from.grabs.get(g).z, shape.lift()));
            over = Math.max(over, ticks(Math.abs(there.grabs.get(g).y - up.grabs.get(g).y), shape.glide()));
            sink = Math.max(sink, ticks(Math.abs(down.grabs.get(g).z - there.grabs.get(g).z), shape.lift()));
            jaws |= done.grabs.get(g).shut != down.grabs.get(g).shut;
        }
        return new Way(from, up, there, down, done, rise, over, sink, jaws ? shape.jaws() : 0);
    }

    private List<Hang> each(IntFunction<Hang> grab) {
        return IntStream.range(0, shape.grabs()).mapToObj(grab).toList();
    }

    /** Ticks until all of it is done. */
    public int length() {
        return stops.isEmpty() ? 0 : done(stops.size() - 1);
    }

    /** The tick at which this stop is done: what was taken there hangs in the jaws, what was set down lies there. */
    public int done(int stop) {
        int ticks = 0;
        Pose from = start;
        for (int i = 0; i <= stop; i++) {
            Way way = way(from, stops.get(i));
            ticks += way.length();
            from = way.done;
        }
        return ticks;
    }

    /** Where the crane is so many ticks after its start, whole or not. */
    public Pose at(double tick) {
        Pose from = start;
        double left = Math.max(0, tick);
        for (Stop stop : stops) {
            Way way = way(from, stop);
            if (left < way.length()) {
                if (left < way.rise) {
                    return between(way.from, way.up, left, way.rise);
                }
                left -= way.rise;
                if (left < way.over) {
                    return between(way.up, way.there, left, way.over);
                }
                left -= way.over;
                return left < way.sink ? between(way.there, way.down, left, way.sink) : between(way.down, way.done, left - way.sink, way.jaws);
            }
            left -= way.length();
            from = way.done;
        }
        return from;
    }

    private Pose between(Pose a, Pose b, double tick, int length) {
        double way = curve(tick / length, Math.min(.5, shape.ramp() / length));
        return new Pose(mix(a.x, b.x, way), each(g -> {
            Hang from = a.grabs.get(g), to = b.grabs.get(g);
            return new Hang(mix(from.y, to.y, way), mix(from.z, to.z, way), mix(from.shut, to.shut, way));
        }));
    }

    private static double mix(double a, double b, double way) {
        return a == b ? a : a + (b - a) * way;
    }

    /** Whole ticks for a way at this full speed. A short one never reaches it. */
    private int ticks(double way, double speed) {
        return (int) Math.ceil(way >= speed * shape.ramp() ? way / speed + shape.ramp() : 2 * Math.sqrt(way * shape.ramp() / speed));
    }

    /** Faster and faster for this part of the time, then even, then slower for as long. */
    static double curve(double u, double ramp) {
        double full = 1 / (1 - ramp);
        return u < ramp ? full * u * u / (2 * ramp) : u <= 1 - ramp ? full * (u - ramp / 2) : 1 - full * (1 - u) * (1 - u) / (2 * ramp);
    }
}
