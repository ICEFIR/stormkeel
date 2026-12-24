package dev.projectneutron.neutron.module;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import dev.projectneutron.neutron.crane.CraneField;
import dev.projectneutron.neutron.crane.CraneKind;
import dev.projectneutron.neutron.crane.CraneShape;
import dev.projectneutron.neutron.crane.CraneTrip.Hang;
import dev.projectneutron.neutron.crane.CraneTrip.Pose;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Which joints of a machine are a crane, from `data/<namespace>/machine_cranes/<name>.json`. The server and the players read the same, as both
 * work out for themselves where the crane is.
 *
 * <p>The crane counts x away from the guns, y to starboard and z up, see {@link dev.projectneutron.neutron.crane}. A machine looks north, so its
 * x is the crane's y, its y the crane's z and its z the crane's x. `zero` is the place of the crane's zero in the machine.
 *
 * @param hangs  by grab, from the origin of the part that goes up and down to the middle of the shell that hangs there
 * @param off    how far the middle of a shell lies from where a grab holds it, away from the guns: the crane counts from the grab, and only what is drawn is asked for this
 * @param thing  the index of the thing that a shell looks like
 * @param tray   the index of the part on which the trays ride
 * @param needs  where other joints must stand before a grab may go down into a tray, and until it is up again
 * @param run    the sequence that brings the shells from the trays into the guns, `mark`: its server mark from which on they are in the trays no more
 * @param niche  where the legs run in under something of the ship; null if there is no such place
 * @param hatch  the joints of the leaves over the store, and where each stands when it is open; shut they stand at 0
 * @param closed what stands in the field and is no block: parts of the machine itself
 */
public record MachineCrane(CraneKind kind, Vector3f zero, Line portal, List<Arm> grabs, List<Vector3f> hangs, float off, int thing, int tray, Map<String, Double> needs, String run, String mark, List<Closed> closed, @Nullable Niche niche, Map<String, Double> hatch) {
    /** A joint that stands at `at` where the crane counts 0, and moves so much for each of the crane's steps. */
    public record Line(String joint, double at, double times) {
        double of(double way) {
            return at + times * way;
        }
    }

    /** The joints of one grab. The jaws count 0 open and 1 shut. */
    public record Arm(Line glide, Line lift, Line jaws) {}

    /** From and to along the rails, on both of them: what stands higher than `free` there is over the feet of the legs, and in nobody's way. */
    record Niche(double from, double to, double free) {}

    record Closed(double x0, double x1, double y0, double y1, double top) {}

    /** The joints of the crane: nothing else may move them. */
    Set<String> joints() {
        Set<String> out = new HashSet<>(Set.of(portal.joint));
        grabs.forEach(arm -> out.addAll(List.of(arm.glide.joint, arm.lift.joint, arm.jaws.joint)));
        out.addAll(hatch.keySet());
        return out;
    }

    /** Where the joints are when the crane is there. */
    Map<String, Double> values(Pose pose) {
        Map<String, Double> out = new HashMap<>();
        out.put(portal.joint, portal.of(pose.x()));
        for (int g = 0; g < grabs.size(); g++) {
            Hang at = pose.grabs().get(g);
            out.put(grabs.get(g).glide.joint, grabs.get(g).glide.of(at.y()));
            out.put(grabs.get(g).lift.joint, grabs.get(g).lift.of(at.z()));
            out.put(grabs.get(g).jaws.joint, grabs.get(g).jaws.of(at.shut()));
        }
        return out;
    }

    /** A place of the crane, counted from the machine's origin. */
    Vector3f inMachine(double x, double y, double z) {
        return new Vector3f(zero).add((float) y, (float) z, (float) x);
    }

    /** The middle of a shell that the crane has at this place, counted from the machine's origin. */
    Vector3f shellInMachine(double x, double y, double z) {
        return inMachine(x + off, y, z);
    }

    /** From which height down a column is looked at. */
    double from(int x, int y) {
        CraneShape shape = kind.shape();
        boolean leg = y >= shape.legFrom() && y + 1 <= shape.legTo() || y >= -shape.legTo() && y + 1 <= -shape.legFrom();
        return niche != null && leg && x >= niche.from && x + 1 <= niche.to ? niche.free : shape.beam() + 2;
    }

    /** A field with nothing in it but the parts of the machine that stand there. @param empty how high it is elsewhere */
    CraneField field(double empty) {
        CraneShape shape = kind.shape();
        int side = (int) Math.ceil(shape.legTo()) + 1, more = (int) Math.ceil(Math.max(shape.legLong(), shape.longHalf())) + 1;
        CraneField out = new CraneField((int) Math.floor(shape.near()) - more, -side, (int) Math.ceil(shape.far()) + more, side);
        for (int i = 0; i < out.columns(); i++) {
            out.set(out.x(i), out.y(i), empty);
        }
        closed.forEach(c -> close(out, c));
        return out;
    }

    static void close(CraneField field, Closed c) {
        for (int x = (int) Math.floor(c.x0); x < c.x1; x++) {
            for (int y = (int) Math.floor(c.y0); y < c.y1; y++) {
                field.set(x, y, c.top);
            }
        }
    }

    /** Refuses, by name, what could not work: joints that are not there, do not lead or go less far than the crane, and sequences that move them. */
    static MachineCrane read(Machine machine, @Nullable MachineMoves moves, JsonObject json) {
        try {
            return new Reader(machine, moves, json).crane();
        } catch (IllegalArgumentException | IllegalStateException | ClassCastException | IndexOutOfBoundsException | UnsupportedOperationException e) {
            throw new JsonParseException(e.getMessage(), e);
        }
    }

    private record Reader(Machine machine, @Nullable MachineMoves moves, JsonObject json) {
        MachineCrane crane() {
            JsonObject rails = need(json, "rails").getAsJsonObject(), beam = need(json, "beam").getAsJsonObject(), grab = need(json, "grab").getAsJsonObject(), speed = need(json, "speed").getAsJsonObject();
            JsonObject shell = need(json, "shell").getAsJsonObject(), trays = need(json, "trays").getAsJsonObject(), feed = need(json, "feed").getAsJsonObject();
            JsonArray arms = need(json, "grabs").getAsJsonArray();
            double[] portal = numbers(rails, "portal", 2), legs = numbers(rails, "legs", 2);
            CraneShape shape = new CraneShape(arms.size(), portal[0], portal[1], number(beam, "side"), number(beam, "apart"), number(grab, "high"), number(grab, "low"), number(beam, "under"),
                legs[0], legs[1], number(rails, "leg"), number(grab, "feet"), number(grab, "long"), number(grab, "wide"), number(speed, "roll"), number(speed, "glide"), number(speed, "lift"),
                number(speed, "ramp"), (int) number(speed, "jaws"), rails.has("high") ? number(rails, "high") : 0);
            List<Double> places = new ArrayList<>();
            need(trays, "places").getAsJsonArray().forEach(y -> places.add(finite(y)));
            CraneKind kind = new CraneKind(shape, number(shell, "long"), number(shell, "round"), need(shell, "kind").getAsString(), number(trays, "x"), number(trays, "above"), number(trays, "at"), places, cradles(), store(), rails.has("home") ? number(rails, "home") : null);
            Set<String> own = new HashSet<>();
            Line roll = line(need(rails, "joint").getAsJsonArray(), own, shape.near(), shape.far());
            List<Arm> all = new ArrayList<>();
            for (int g = 0; g < arms.size(); g++) {
                JsonObject arm = arms.get(g).getAsJsonObject();
                double left = (arms.size() - 1 - g) * shape.apart();
                all.add(new Arm(line(need(arm, "glide").getAsJsonArray(), own, g * shape.apart() - shape.side(), shape.side() - left), line(need(arm, "lift").getAsJsonArray(), own, shape.low(), shape.high()),
                    line(need(arm, "jaws").getAsJsonArray(), own, 0, 1)));
            }
            int thing = machine.thing(need(shell, "thing").getAsString()), tray = machine.part(need(trays, "part").getAsString());
            check(thing >= 0, "there is no thing " + need(shell, "thing"));
            check(tray >= 0, "there is no part " + need(trays, "part"));
            Map<String, Double> needs = new HashMap<>();
            need(trays, "needs").getAsJsonObject().entrySet().forEach(e -> {
                check(leads(e.getKey()) && !own.contains(e.getKey()), "the trays need " + e.getKey() + ", which is no joint that leads, or one of the crane's own");
                needs.put(e.getKey(), finite(e.getValue()));
            });
            Map<String, Double> hatch = new HashMap<>();
            if (kind.store() != null && kind.store().opens() > 0) {
                need(need(json.getAsJsonObject("store"), "hatch").getAsJsonObject(), "open").getAsJsonObject().entrySet().forEach(e -> {
                    double open = finite(e.getValue());
                    check(leads(e.getKey()) && own.add(e.getKey()) && !needs.containsKey(e.getKey()), "the hatch has the joint " + e.getKey() + ", which does not lead, or is the crane's own or one that the trays need");
                    Machine.Part leaf = machine.parts().get(machine.part(e.getKey()));
                    check(open != 0 && (leaf.endless() || Math.min(open, 0) >= leaf.least() - 1e-3 && Math.max(open, 0) <= leaf.most() + 1e-3), e.getKey() + " goes from " + leaf.least() + " to " + leaf.most() + ", and the hatch wants 0 to " + open);
                    check(!machine.boxes().get(machine.part(e.getKey())).isEmpty(), e.getKey() + " has no box, and whoever walks over the shut hatch would fall into the store");
                    hatch.put(e.getKey(), open);
                });
                check(!hatch.isEmpty(), "a hatch without a joint");
            }
            List<Closed> closed = new ArrayList<>();
            String run = need(feed, "run").getAsString(), mark = need(feed, "emptied").getAsString();
            check(moves != null && moves.sequences().containsKey(run) && moves.sequences().get(run).tells(mark), "no sequence " + run + " has a server mark called " + mark);
            for (MachineMoves.Sequence s : moves.sequences().values()) {
                check(s.name().equals(run) || !s.tells(mark), s.name() + " has the mark " + mark + " as well, and only " + run + " may empty the trays");
                check(s.moves().keySet().stream().noneMatch(own::contains), s.name() + " moves a joint of the crane");
            }
            check(moves.needs().stream().noneMatch(need -> own.contains(need.move()) || own.contains(need.joint())), "a need names a joint of the crane, which stands anywhere");
            for (JsonElement e : need(json, "closed").getAsJsonArray()) {
                double[] c = numbers(e.getAsJsonArray(), 5);
                check(c[0] < c[1] && c[2] < c[3] && c[1] - c[0] <= 256 && c[3] - c[2] <= 256, "a closed place without room in it, or too large: " + e);
                closed.add(new Closed(c[0], c[1], c[2], c[3], c[4]));
            }
            double[] zero = numbers(json, "zero", 3), under = rails.has("niche") ? numbers(rails, "niche", 3) : null;
            check(under == null || under[0] < under[1] && under[2] > shape.rail(), "a niche without room for the legs");
            MachineCrane out = new MachineCrane(kind, new Vector3f((float) zero[0], (float) zero[1], (float) zero[2]), roll, List.copyOf(all), List.of(), shell.has("off") ? (float) number(shell, "off") : 0, thing, tray, Map.copyOf(needs), run, mark, List.copyOf(closed), under == null ? null : new Niche(under[0], under[1], under[2]), Map.copyOf(hatch));
            out.field(0);       // refuses one that is too large
            List<Vector3f> hangs = new ArrayList<>();
            for (int g = 0; g < all.size(); g++) {
                hangs.add(hang(out, g).add(0, 0, out.off));
            }
            return new MachineCrane(kind, out.zero, roll, out.grabs, List.copyOf(hangs), out.off, thing, tray, out.needs, run, mark, out.closed, out.niche, out.hatch);
        }

        /** Where it lays shells on deck by itself. Not every crane does. */
        private List<CraneKind.Spot> cradles() {
            List<CraneKind.Spot> out = new ArrayList<>();
            for (JsonElement row : json.has("cradles") ? json.getAsJsonArray("cradles") : new JsonArray()) {
                double[] at = numbers(row.getAsJsonArray(), 3);
                out.add(new CraneKind.Spot(at[0], at[1], at[2]));
            }
            return out;
        }

        private @Nullable CraneKind.Store store() {
            if (!json.has("store")) {
                return null;
            }
            JsonObject store = json.getAsJsonObject("store");
            List<Double> places = new ArrayList<>();
            need(store, "places").getAsJsonArray().forEach(y -> places.add(finite(y)));
            return new CraneKind.Store(number(store, "x"), number(store, "at"), places, store.has("hatch") ? ticks(store.getAsJsonObject("hatch")) : 0);
        }

        /** The joints must carry a grab just as the crane counts: looked at in both corners of its reach, and it may not turn on the way. */
        private Vector3f hang(MachineCrane crane, int grab) {
            CraneShape shape = crane.kind.shape();
            Vector3f first = null;
            for (int corner = 0; corner < 8; corner++) {
                double x = corner % 2 == 0 ? shape.near() : shape.far(), z = corner < 4 ? shape.low() : shape.high();
                List<Hang> all = new ArrayList<>();
                for (int g = 0; g < shape.grabs(); g++) {
                    double left = g * shape.apart() - shape.side(), right = shape.side() - (shape.grabs() - 1 - g) * shape.apart();
                    all.add(new Hang(corner / 2 % 2 == 0 ? left : right, z, 1));
                }
                Matrix4f at = MachinePose.of(machine, MachineMoves.joints(machine, crane.values(new Pose(x, all))))[machine.part(crane.grabs.get(grab).lift.joint)];
                Vector3f hang = crane.inMachine(x, all.get(grab).y(), z).sub(at.m30(), at.m31(), at.m32());
                Vector3f turned = at.transformDirection(new Vector3f(1, 2, 3)).sub(1, 2, 3);
                first = first == null ? hang : first;
                check(hang.distance(first) < 1e-2 && turned.length() < 1e-2, crane.grabs.get(grab).lift.joint + " does not go where the crane counts: it is " + new Vector3f(hang).sub(first) + " off");
            }
            return first;
        }

        private boolean leads(String joint) {
            int part = machine.part(joint);
            return part >= 0 && Joints.leads(machine, part);
        }

        private Line line(JsonArray row, Set<String> own, double from, double to) {
            check(row.size() == 3, "a joint of the crane is [name, value at 0, times], not " + row);
            Line line = new Line(row.get(0).getAsString(), finite(row.get(1)), finite(row.get(2)));
            check(leads(line.joint) && line.times != 0, line.joint + " is no joint that leads");
            check(own.add(line.joint), line.joint + " stands twice in the crane");
            Machine.Part part = machine.parts().get(machine.part(line.joint));
            double low = Math.min(line.of(from), line.of(to)), high = Math.max(line.of(from), line.of(to));
            check(part.endless() || low >= part.least() - 1e-3 && high <= part.most() + 1e-3, line.joint + " goes from " + part.least() + " to " + part.most() + ", and the crane wants " + low + " to " + high);
            return line;
        }

        private static JsonElement need(JsonObject from, String name) {
            check(from.has(name), "lacks \"" + name + "\"");
            return from.get(name);
        }

        /** How long a hatch needs; 0 is for a store that has none. */
        private static int ticks(JsonObject hatch) {
            double ticks = number(hatch, "ticks");
            check(ticks >= 1 && ticks <= 1000 && ticks == Math.rint(ticks), "a hatch opens in 1 to 1000 whole ticks, not in " + ticks);
            return (int) ticks;
        }

        private static double number(JsonObject from, String name) {
            return finite(need(from, name));
        }

        private static double finite(JsonElement e) {
            double value = e.getAsDouble();
            check(Math.abs(value) <= 10_000, "out of range: " + e);
            return value;
        }

        private static double[] numbers(JsonObject from, String name, int count) {
            return numbers(need(from, name).getAsJsonArray(), count);
        }

        private static double[] numbers(JsonArray row, int count) {
            check(row.size() == count, "there must be " + count + " numbers: " + row);
            double[] out = new double[count];
            for (int i = 0; i < count; i++) {
                out[i] = finite(row.get(i));
            }
            return out;
        }

        private static void check(boolean right, String wrong) {
            if (!right) {
                throw new IllegalArgumentException(wrong);
            }
        }
    }
}
