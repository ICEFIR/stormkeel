package dev.projectneutron.neutron.module;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonPrimitive;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

/**
 * What a machine does, step by step, as its sequence file says: which joint moves when, how far and with which curve. The films read the same
 * file. `docs/design/machine-sequences.md` describes it. `scripts/ship_parts/sequence.py` proves our own files and looks for parts that meet.
 * A data pack may bring others, so all that {@link MachineClock} relies on is checked here again; whether `needs` are kept is not.
 *
 * <p>A clock is a number of ticks in a sequence, whole or not. Nothing here knows the time of the level.
 *
 * @param loads by sequence, the way of each thing that it carries; empty if the machine was not known when the file was read
 * @param print a number that is another one for any other file, so that a saved state is never played from a file it does not belong to
 */
public record MachineMoves(String machine, Map<String, Double> rest, Map<String, Sequence> sequences, List<Need> needs, Map<String, List<Load>> loads, long print) {
    private static final int FORMAT = 1;
    /** No time and no value lies further from 0. */
    private static final int MOST = 1_000_000;
    /** Two values of a joint that differ less are one. */
    private static final double SAME = 1e-6;
    /** The same for a joint that follows another, at the ends of a loop: the part file rounds its corners. */
    private static final double LIKE = 1e-4;
    /** Letters of a name. It is saved with the machine and sent to every player. */
    private static final int LONGEST_NAME = 64;
    /** So many sequences may wait for each other, one in the other. */
    static final int MOST_HOSTS = 8;

    /** How far a joint may go. Of a turn of 360 degrees or more there is no end. */
    public record Joint(double least, double most, boolean turns) {
        boolean holds(double v) {
            return turns && most - least >= 360 || v >= least - SAME && v <= most + SAME;
        }

        /** Whether a machine looks the same with the joint at either value. */
        boolean same(double a, double b) {
            return Math.abs(turns ? Math.IEEEremainder(a - b, 360) : a - b) <= SAME;
        }
    }

    /** `move` may move only while `joint` stands at `at`. `server`: the joint is steered by something else, so only the server can look. */
    public record Need(String move, String joint, double at, boolean server) {}

    /** How far a move has come, 0 to 1, when `u` of its time is over. The same formulas stand in `sequence.py`; a new one goes into both. */
    public record Curve(Kind kind, double n) {
        public enum Kind { EVEN, EASE, POWER, BRAKE, HEAVY }

        static @Nullable Curve of(String name) {
            if (name.equals("even") || name.equals("ease")) {
                return new Curve(name.equals("even") ? Kind.EVEN : Kind.EASE, 0);
            }
            int gap = name.indexOf(' ');
            try {
                double n = gap < 0 ? Double.NaN : Double.parseDouble(name.substring(gap + 1));
                return name.startsWith("power ") && n >= 1 && n <= 4 ? new Curve(Kind.POWER, n) : name.startsWith("brake ") && n >= 1 && n <= 4 ? new Curve(Kind.BRAKE, n) : name.startsWith("heavy ") && n >= 0.01 && n <= 1 ? new Curve(Kind.HEAVY, n) : null;
            } catch (NumberFormatException e) {
                return null;
            }
        }

        double way(double u) {
            return switch (kind) {
                case EVEN -> u;
                case EASE -> u * u * (3 - 2 * u);
                case POWER -> Math.pow(u, n);
                case BRAKE -> 1 - Math.pow(1 - u, n);
                case HEAVY -> (u < n ? u * u / (2 * n) : u - n / 2) / (1 - n / 2);
            };
        }
    }

    public record Move(String joint, int start, int length, double from, double to, Curve curve) {
        double at(double clock) {
            return from + (to - from) * curve.way(Math.clamp((clock - start) / length, 0.0, 1.0));
        }
    }

    /** `await`: what must hold before the clock goes on past the start; empty for nothing. The name of a sequence lets that one run meanwhile. */
    public record Step(String name, int start, int length, String await) {}

    /** A moment with a place on the machine. `server`: it also changes the game. */
    public record Mark(String name, int at, String part, boolean server) {}

    /** From `at` on a carried thing rides on this part; null: it is gone. */
    public record Ride(int at, @Nullable String by) {}

    /** A thing of the machine, by its index, and who holds it when. */
    public record Load(int thing, List<Hold> holds) {}

    /**
     * From `at` on the part `by` holds it; -1: it is gone.
     *
     * @param way from the thing's middle to the part's hinge, the same as long as it is held
     */
    public record Hold(int at, int by, Matrix4f way) {}

    /**
     * @param moves   by joint, each list in the order of time; they never overlap
     * @param steps   in the order of time, and of the file where two begin together; so are the marks
     * @param carried by the name of the thing
     * @param loop    begins again at its end
     * @param start   before the first tick, of every joint in `rest` and of every other one that is held; all poses begin here
     * @param held    joints that no goal can move while it runs: what it moves, what its moves need, and what a sequence that waits for it holds
     */
    public record Sequence(String name, int length, boolean loop, List<Step> steps, Map<String, List<Move>> moves, List<Mark> marks, Map<String, List<Ride>> carried, Map<String, Double> start, Set<String> held) {
        /** Whether it has a mark of this name that also changes the game. */
        public boolean tells(String mark) {
            return marks.stream().anyMatch(m -> m.server && m.name.equals(mark));
        }

        /** The value of every joint that the file knows or holds, for {@link MachinePose}; a joint that is missing is free. In a loop the clock runs on over the rounds. */
        public Map<String, Double> pose(double clock) {
            return values(own(clock));
        }

        private Map<String, Double> values(double clock) {
            Map<String, Double> out = new HashMap<>(start);
            moves.forEach((joint, list) -> {
                for (int i = list.size() - 1; i >= 0; i--) {   // the last one begun counts
                    if (list.get(i).start <= clock) {
                        out.put(joint, list.get(i).at(clock));
                        return;
                    }
                }
            });
            return out;
        }

        /** The step that began last; of two that begin together, the one further down in the file. */
        public @Nullable Step step(double clock) {
            double own = own(clock);
            for (int i = steps.size() - 1; i >= 0; i--) {
                if (steps.get(i).start <= own) {
                    return steps.get(i);
                }
            }
            return null;
        }

        /**
         * The marks after `before` and up to `now`, in their order; none if the clock went back. At a loop's seam the marks of the ending round
         * come before those of the new one. A mark at 0 needs a `before` below 0.
         */
        public List<Mark> passed(double before, double now) {
            List<Mark> out = new ArrayList<>();
            if (marks.isEmpty() || !(now > before)) {
                return out;
            }
            long first = loop ? Math.max(0, (long) Math.floor(before / length) - 1) : 0, last = loop ? (long) Math.floor(now / length) : 0;
            for (long round = first; round <= last; round++) {
                for (Mark mark : marks) {
                    double at = (double) round * length + mark.at;
                    if (before < at && at <= now) {
                        out.add(mark);
                    }
                }
            }
            return out;
        }

        private double own(double clock) {
            if (!loop) {
                return Math.clamp(clock, 0.0, (double) length);
            }
            double rest = clock % length;
            return rest < 0 ? rest + length : rest;
        }
    }

    /** Whether this sequence runs only while another one waits for it. */
    boolean hosted(String name) {
        return host(name) != null;
    }

    /** The one that waits for it; null if there is none. */
    @Nullable Sequence host(String name) {
        return sequences.values().stream().filter(s -> s.steps.stream().anyMatch(step -> step.await.equals(name))).findFirst().orElse(null);
    }

    /** Refuses, by name, whatever could not be played later. `joints`: those that nothing else drives. `parts`: the names of all parts. */
    public static MachineMoves read(String id, JsonObject json, Map<String, Joint> joints, Set<String> parts) {
        try {
            return new Reader(id, json, joints, parts).moves();
        } catch (IllegalStateException | ClassCastException | NumberFormatException | UnsupportedOperationException e) {
            throw new JsonParseException(id + ": " + e.getMessage(), e);
        }
    }

    /** The same for a machine that is known, together with the joints that follow others: each keeps to its own way, and a loop closes for them too. */
    public static MachineMoves read(Machine machine, JsonObject json) {
        Map<String, Joint> joints = new HashMap<>();
        Set<String> parts = new HashSet<>();
        for (int i = 0; i < machine.parts().size(); i++) {
            Machine.Part part = machine.parts().get(i);
            parts.add(part.name());
            if (Joints.leads(machine, i)) {
                joints.put(part.name(), new Joint(decimal(part.least()), decimal(part.most()), !part.slides()));
            }
        }
        MachineMoves moves = read(machine.id(), json, joints, parts);
        for (Sequence s : moves.sequences.values()) {
            for (int follower : machine.geared().keySet()) {
                Machine.Part part = machine.parts().get(follower);
                double[] way = over(machine, follower, s);
                if (!part.endless() && (way[0] < decimal(part.least()) - SAME || way[1] > decimal(part.most()) + SAME)) {
                    throw new JsonParseException(machine.id() + ": " + s.name + " takes " + part.name() + " from " + way[0] + " to " + way[1]);
                }
                double off = value(machine, follower, s.values(s.length)) - value(machine, follower, s.start);
                if (s.loop && Math.abs(part.slides() ? off : Math.IEEEremainder(off, 360)) > LIKE) {
                    throw new JsonParseException(machine.id() + ": " + s.name + " does not close: " + part.name() + ", which follows, is off by " + off);
                }
            }
        }
        Map<String, List<Load>> loads = new HashMap<>();
        moves.sequences.values().stream().filter(s -> !s.carried.isEmpty()).forEach(s -> loads.put(s.name, loads(machine, moves, s)));
        return new MachineMoves(moves.machine, moves.rest, moves.sequences, moves.needs, Map.copyOf(loads), moves.print);
    }

    /** Blocks, or parts of a turn, by which a thing may lie elsewhere right after a handover. */
    static final float STILL = 2e-3f;

    /**
     * At each handover a thing stays where it is, and the next part takes it along from there. How it then lies on that part is worked out here,
     * once, for the pose in which all that is held stands at that tick. Whether that is true however the other joints stand, is asked of every handover.
     */
    private static List<Load> loads(Machine machine, MachineMoves moves, Sequence s) {
        List<Load> out = new ArrayList<>();
        s.carried.forEach((name, rides) -> {
            int thing = machine.thing(name);
            if (thing < 0) {
                throw new JsonParseException(machine.id() + ": " + s.name + " carries " + name + ", which is not among the things of the machine");
            }
            List<Hold> holds = new ArrayList<>();
            Matrix4f lies = new Matrix4f().translation(machine.things().get(thing).at());
            for (Ride ride : rides) {
                Map<Integer, Double> pose = joints(machine, s.values(ride.at));
                Matrix4f[] places = MachinePose.of(machine, pose);
                Hold last = holds.isEmpty() ? null : holds.getLast();
                if (last != null) {
                    lies = new Matrix4f(places[last.by]).mul(last.way);
                }
                Hold next = ride.by == null ? new Hold(ride.at, -1, new Matrix4f()) : new Hold(ride.at, machine.part(ride.by), new Matrix4f(places[machine.part(ride.by)]).invertAffine().mul(lies));
                if (last != null && next.by >= 0) {
                    String moved = moves(machine, last, next, pose, s.held);
                    if (moved != null) {
                        throw new JsonParseException(machine.id() + ": " + s.name + " hands " + name + " to " + ride.by + ", but there it would jump: nothing holds " + moved + " still, so a joint that moves must need it at one place");
                    }
                }
                holds.add(next);
            }
            out.add(new Load(thing, List.copyOf(holds)));
        });
        return List.copyOf(out);
    }

    /** Whether a thing lies at the same place just before a handover and just after it, wherever goals may have moved the joints that are not held. Null if it does, else the joint that moves it. */
    private static @Nullable String moves(Machine machine, Hold before, Hold after, Map<Integer, Double> pose, Set<String> held) {
        List<Integer> free = new ArrayList<>();
        for (int i = 0; i < machine.parts().size(); i++) {
            if (Joints.leads(machine, i) && !held.contains(machine.parts().get(i).name())) {
                free.add(i);
            }
        }
        for (int joint : free) {
            for (double place : places(machine, joint)) {
                if (!still(machine, before, after, pose, Map.of(joint, place))) {
                    return machine.parts().get(joint).name();
                }
            }
        }
        for (double share : new double[] {0.21, 0.83}) {      // all together: one alone may do nothing while another stands at rest
            Map<Integer, Double> all = new HashMap<>();
            free.forEach(i -> all.put(i, machine.parts().get(i).least() + share * (machine.parts().get(i).most() - machine.parts().get(i).least())));
            if (!still(machine, before, after, pose, all)) {
                return free.stream().map(i -> machine.parts().get(i).name()).sorted().collect(Collectors.joining(" and "));
            }
        }
        return null;
    }

    private static boolean still(Machine machine, Hold before, Hold after, Map<Integer, Double> pose, Map<Integer, Double> others) {
        Map<Integer, Double> all = new HashMap<>(pose);
        all.putAll(others);
        Matrix4f[] places = MachinePose.of(machine, all);
        return new Matrix4f(places[before.by]).mul(before.way).equals(new Matrix4f(places[after.by]).mul(after.way), STILL);
    }

    /** Where to look at a joint: along its way, and where each joint that follows it goes furthest either way. `sequence.py` looks at the same places. */
    private static List<Double> places(Machine machine, int joint) {
        Machine.Part p = machine.parts().get(joint);
        List<Double> out = new ArrayList<>();
        for (double share : new double[] {0, 0.21, 0.5, 0.83, 1}) {
            out.add(p.least() + share * (p.most() - p.least()));
        }
        for (int follower : machine.geared().keySet()) {
            double least = Double.POSITIVE_INFINITY, most = Double.NEGATIVE_INFINITY, low = 0, high = 0;
            for (double at : machine.looks(follower, joint)) {
                double value = value(machine, follower, Map.of(p.name(), at));
                if (value < least) {
                    least = value;
                    low = at;
                }
                if (value > most) {
                    most = value;
                    high = at;
                }
            }
            if (most > least) {
                out.add(low);
                out.add(high);
            }
        }
        return out;
    }

    /** By the index of their parts, for {@link MachinePose}. A joint that the machine does not have, or that follows another, is left out. */
    static Map<Integer, Double> joints(Machine machine, Map<String, Double> values) {
        Map<Integer, Double> out = new HashMap<>();
        values.forEach((joint, value) -> {
            int part = machine.part(joint);
            if (part >= 0 && Joints.leads(machine, part)) {
                out.put(part, value);
            }
        });
        return out;
    }

    /** The number as the file writes it: 47.3 as a float is off by more than two values may differ. */
    private static double decimal(float v) {
        return Double.parseDouble(Float.toString(v));
    }

    /** As a joint's leader has it, before any limit. */
    private static double value(Machine machine, int part, Map<String, Double> pose) {
        Machine.Follow follow = machine.geared().get(part);
        return follow == null ? pose.getOrDefault(machine.parts().get(part).name(), 0.0) : follow.of(value(machine, follow.leader(), pose));
    }

    private static double[] over(Machine machine, int part, Sequence s) {
        Machine.Follow follow = machine.geared().get(part);
        if (follow != null) {
            double[] led = over(machine, follow.leader(), s);
            return follow.over(led[0], led[1]);
        }
        String name = machine.parts().get(part).name();
        double least = s.start.getOrDefault(name, 0.0), most = least;
        for (Move move : s.moves.getOrDefault(name, List.of())) {
            least = Math.min(least, move.to);
            most = Math.max(most, move.to);
        }
        return new double[] {least, most};
    }

    private static final class Reader {
        private final String id;
        private final JsonObject json;
        private final Map<String, Joint> joints;
        private final Set<String> parts;
        private final Map<String, Double> rest = new HashMap<>();
        private final Map<String, Sequence> done = new HashMap<>();
        private final List<Need> needs = new ArrayList<>();
        /** By a sequence that runs while another one waits for it: that other one. */
        private final Map<String, String> hosts = new HashMap<>();

        Reader(String id, JsonObject json, Map<String, Joint> joints, Set<String> parts) {
            this.id = id;
            this.json = json;
            this.joints = joints;
            this.parts = parts;
        }

        MachineMoves moves() {
            fields("the file", json, Set.of("format", "machine", "rest", "sequences"), Set.of("needs"));
            check(tick("format", json.get("format")) == FORMAT, "this reads format " + FORMAT);
            json.getAsJsonObject("rest").entrySet().forEach(e -> rest.put(joint(e.getKey()), value("rest", e.getKey(), e.getValue())));
            JsonObject rows = json.getAsJsonObject("sequences");
            for (String name : rows.keySet()) {
                text("sequences", new JsonPrimitive(name));
                for (JsonElement step : list(rows.getAsJsonObject(name), "steps")) {
                    JsonElement await = step.getAsJsonObject().get("wait");
                    if (await != null && rows.has(text("wait", await))) {
                        check(hosts.put(text("wait", await), name) == null, "two waits name " + await);
                    }
                }
            }
            for (String name : rows.keySet()) {
                int deep = 0;
                for (String host = hosts.get(name); host != null; host = hosts.get(host)) {
                    check(++deep <= MOST_HOSTS, name + ": more than " + MOST_HOSTS + " sequences wait for each other");
                }
            }
            for (JsonElement e : list(json, "needs")) {
                JsonObject row = e.getAsJsonObject();
                fields("needs", row, Set.of("to move", "joint", "at"), Set.of("server"));
                String joint = joint(text("needs", row.get("joint")));
                Need need = new Need(joint(text("needs", row.get("to move"))), joint, value("needs", joint, row.get("at")), yes(row, "server"));
                check(rest.containsKey(need.move), "needs: rest does not say where " + need.move + " stands");
                check(need.server != rest.containsKey(joint), "needs: " + joint + (need.server ? " is in rest, so the server does not steer it" : " is not in rest: name it there, or say \"server\": true if something else steers it"));
                check(!need.move.equals(joint) && needs.stream().noneMatch(o -> against(o, need) && o.move.equals(need.move)), "needs: " + need.move + " asks for " + joint + " at " + need.at + ", which cannot be together with the rest of the file");
                needs.add(need);
            }
            rows.keySet().forEach(name -> sequence(name, rows, new HashSet<>()));
            for (Sequence s : done.values()) {      // it can never start if two of its moves, or of those that wait for it, ask for the same joint at two places
                List<Need> held = new ArrayList<>();
                for (String run = s.name; run != null; run = hosts.get(run)) {
                    Sequence at = done.get(run);
                    needs.stream().filter(n -> n.server && at.moves.containsKey(n.move)).forEach(n -> {
                        check(held.stream().noneMatch(o -> against(o, n)), s.name + " can never start: " + n.move + " asks for " + n.joint + " at " + n.at + ", another move elsewhere");
                        held.add(n);
                    });
                }
            }
            return new MachineMoves(text("machine", json.get("machine")), Map.copyOf(rest), Map.copyOf(done), List.copyOf(needs), Map.of(), print());
        }

        private static boolean against(Need a, Need b) {
            return a.joint.equals(b.joint) && Math.abs(a.at - b.at) > SAME;
        }

        private long print() {
            try {
                return ByteBuffer.wrap(MessageDigest.getInstance("SHA-256").digest(json.toString().getBytes(StandardCharsets.UTF_8))).getLong();
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);      // every Java has it
            }
        }

        private Sequence sequence(String name, JsonObject rows, Set<String> asked) {
            if (done.containsKey(name)) {
                return done.get(name);
            }
            check(rows.has(name), "there is no sequence " + name);
            check(asked.add(name), name + " comes after itself");
            JsonObject row = rows.getAsJsonObject(name);
            fields(name, row, Set.of("length", "steps"), Set.of("after", "loop", "carried"));
            int length = tick(name, row.get("length"));
            check(length > 0, name + " has no length");
            String host = hosts.get(name);
            Map<String, Double> start = rest;
            if (host != null) {
                Sequence first = sequence(host, rows, asked);
                start = first.values(first.steps.stream().filter(s -> s.await.equals(name)).findFirst().orElseThrow().start);
            } else if (row.has("after")) {
                Sequence first = sequence(text(name, row.get("after")), rows, asked);
                start = first.values(first.length);
                start.keySet().retainAll(rest.keySet());      // whatever else it held is free again
            }
            List<Step> steps = new ArrayList<>();
            Map<String, List<Move>> moves = new HashMap<>();
            List<Mark> marks = new ArrayList<>();
            for (JsonElement e : list(row, "steps")) {
                step(name, e.getAsJsonObject(), length, steps, moves, marks);
            }
            check(steps.stream().map(Step::name).distinct().count() == steps.size(), name + ": two steps have the same name");
            check(marks.stream().noneMatch(m -> m.server && marks.stream().filter(o -> o.name.equals(m.name)).count() > 1), name + ": a mark for the server is there twice");
            steps.sort(Comparator.comparingInt(Step::start));
            marks.sort(Comparator.comparingInt(Mark::at));
            start = new HashMap<>(start);
            Set<String> held = new HashSet<>(moves.keySet());
            for (Need need : needs) {
                if (moves.containsKey(need.move)) {
                    held.add(need.joint);
                    if (!moves.containsKey(need.joint)) {
                        start.put(need.joint, need.at);
                    }
                }
            }
            if (host != null) {
                held.addAll(done.get(host).held);
            }
            for (Map.Entry<String, List<Move>> e : moves.entrySet()) {
                List<Move> list = e.getValue();
                list.sort(Comparator.comparingInt(Move::start));
                double stands = start.get(e.getKey());
                int free = 0;
                for (Move move : list) {
                    check(move.start >= free, name + ": two moves of " + e.getKey() + " overlap");
                    check(Math.abs(move.from - stands) <= SAME, name + ": " + e.getKey() + " stands at " + stands + " at tick " + move.start + ", but its move begins at " + move.from);
                    check(steps.stream().noneMatch(s -> !s.await.isEmpty() && move.start < s.start && s.start < move.start + move.length), name + ": " + e.getKey() + " is under way at a wait");
                    stands = move.to;
                    free = move.start + move.length;
                }
            }
            moves.replaceAll((joint, list) -> List.copyOf(list));
            Map<String, List<Ride>> carried = new HashMap<>();
            if (row.has("carried")) {
                row.getAsJsonObject("carried").entrySet().forEach(e -> carried.put(text(name, new JsonPrimitive(e.getKey())), rides(name + ", " + e.getKey(), e.getValue().getAsJsonArray(), length)));
            }
            Sequence out = new Sequence(name, length, yes(row, "loop"), List.copyOf(steps), Map.copyOf(moves), List.copyOf(marks), Map.copyOf(carried), Map.copyOf(start), Set.copyOf(held));
            Map<String, Double> end = out.values(length);
            for (String joint : end.keySet()) {
                check(!out.loop || joints.get(joint).same(start.get(joint), end.get(joint)), name + " does not close: " + joint + " begins at " + start.get(joint) + " and ends at " + end.get(joint));
                check(host == null || Math.abs(start.get(joint) - end.get(joint)) <= SAME, name + " must end as it began, because " + host + " waits for it: " + joint);
            }
            check(!out.loop || host == null && carried.isEmpty() && steps.stream().allMatch(s -> s.await.isEmpty()) && marks.stream().noneMatch(Mark::server), name + " is a loop, so it cannot wait, be waited for, carry a thing or have marks for the server");
            check(host == null || !row.has("after"), name + " begins where " + host + " waits for it, and nowhere else");
            done.put(name, out);
            return out;
        }

        private void step(String of, JsonObject row, int length, List<Step> steps, Map<String, List<Move>> moves, List<Mark> marks) {
            fields(of, row, Set.of("name", "start", "length"), Set.of("wait", "moves", "marks", "repeat"));
            String name = text(of, row.get("name")), where = of + ", " + name;
            int start = tick(where, row.get("start")), end = start + tick(where, row.get("length"));
            check(end > start && end <= length, where + " ends after its sequence, or has no length");
            steps.add(new Step(name, start, end - start, row.has("wait") ? text(where, row.get("wait")) : ""));
            List<String> each = Collections.singletonList(null);
            int every = 0;
            if (row.has("repeat")) {
                JsonObject repeat = row.getAsJsonObject("repeat");
                fields(where, repeat, Set.of("each", "every"), Set.of());
                every = tick(where, repeat.get("every"));
                each = new ArrayList<>();
                for (JsonElement e : list(repeat, "each")) {
                    each.add(text(where, e));
                }
                check(!each.isEmpty() && new HashSet<>(each).size() == each.size(), where + ": repeat needs names that differ");
            }
            for (int k = 0; k < each.size(); k++) {
                String one = each.get(k);
                long from = start + (long) k * every;
                for (JsonElement e : list(row, "moves")) {
                    JsonObject m = e.getAsJsonObject();
                    fields(where, m, Set.of("joint", "from", "to", "start", "length", "curve"), Set.of());
                    String joint = joint(put(text(where, m.get("joint")), one)), curve = text(where, m.get("curve"));
                    check(rest.containsKey(joint), where + ": rest does not say where " + joint + " stands");
                    long begins = from + tick(where, m.get("start"));
                    int lasts = tick(where, m.get("length"));
                    check(lasts > 0 && begins + lasts <= end, where + ": " + joint + " moves on after its step, or not at all");
                    Curve way = Curve.of(curve);
                    check(way != null, where + ": there is no curve " + curve);
                    moves.computeIfAbsent(joint, j -> new ArrayList<>()).add(new Move(joint, (int) begins, lasts, value(where, joint, m.get("from")), value(where, joint, m.get("to")), way));
                }
                for (JsonElement e : list(row, "marks")) {
                    JsonObject m = e.getAsJsonObject();
                    fields(where, m, Set.of("name", "at", "node"), Set.of("server"));
                    long at = from + tick(where, m.get("at"));
                    check(at <= end, where + " has a mark after its end");
                    check(at > start || !row.has("wait"), where + " has a mark on the very tick at which it waits");
                    marks.add(new Mark(put(text(where, m.get("name")), one), (int) at, part(put(text(where, m.get("node")), one)), yes(m, "server")));
                }
            }
        }

        private List<Ride> rides(String where, JsonArray rows, int length) {
            List<Ride> out = new ArrayList<>();
            for (JsonElement e : rows) {
                JsonObject row = e.getAsJsonObject();
                fields(where, row, Set.of("by", "at"), Set.of());
                int at = tick(where, row.get("at"));
                check(at <= length && (out.isEmpty() ? !row.get("by").isJsonNull() : at > out.getLast().at && out.getLast().by != null), where + ": carriers follow each other, and only the last may be null");
                out.add(new Ride(at, row.get("by").isJsonNull() ? null : part(text(where, row.get("by")))));
            }
            check(!out.isEmpty(), where + " has no carrier");
            return List.copyOf(out);
        }

        private static String put(String name, @Nullable String one) {
            return one == null ? name : name.replace("#", one);
        }

        private String joint(String name) {
            check(joints.containsKey(name), "there is no joint " + name);
            return name;
        }

        private double value(String where, String joint, JsonElement e) {
            double v = number(where, e);
            check(joints.get(joint).holds(v), where + ": " + joint + " cannot go to " + v);
            return v;
        }

        private String part(String name) {
            check(parts.contains(name), "there is no part " + name);
            return name;
        }

        private static Iterable<JsonElement> list(JsonObject row, String key) {
            return row.has(key) ? row.getAsJsonArray(key) : new JsonArray();
        }

        private void fields(String where, JsonObject row, Set<String> must, Set<String> may) {
            for (String key : must) {
                check(row.has(key), where + " lacks \"" + key + "\"");
            }
            for (String key : row.keySet()) {
                check(must.contains(key) || may.contains(key), where + " has an unknown field \"" + key + "\"");
            }
        }

        private String text(String where, JsonElement e) {
            check(e instanceof JsonPrimitive p && p.isString() && !p.getAsString().isBlank(), where + ": " + e + " is no name");
            check(e.getAsString().length() <= LONGEST_NAME, where + ": a name has " + e.getAsString().length() + " letters, more than " + LONGEST_NAME);
            return e.getAsString();
        }

        private boolean yes(JsonObject row, String key) {
            check(!row.has(key) || row.get(key) instanceof JsonPrimitive p && p.isBoolean(), key + " is not true or false");
            return row.has(key) && row.get(key).getAsBoolean();
        }

        private double number(String where, JsonElement e) {
            check(e instanceof JsonPrimitive p && p.isNumber() && Math.abs(p.getAsDouble()) <= MOST, where + ": " + e + " is no number in range");
            return e.getAsDouble();
        }

        private int tick(String where, JsonElement e) {
            double v = number(where, e);
            check(v >= 0 && v == Math.rint(v), where + ": " + e + " is no whole number of ticks");
            return (int) v;
        }

        private void check(boolean right, String wrong) {
            if (!right) {
                throw new JsonParseException(id + ": " + wrong);
            }
        }
    }
}
