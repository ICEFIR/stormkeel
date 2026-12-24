package dev.projectneutron.neutron.module;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * A machine as its file lists it: which parts it has, where each is hinged, and how it moves. `scripts/ship_parts/part_model.py` writes the
 * file and describes its form. Nothing here draws, so the server knows the same machine as the clients.
 *
 * <p>All places count from the machine's origin, in blocks, everything at rest. A parent stands before its children in the list.
 */
public record Machine(String id, Vector3f foot, List<Part> parts, Map<Integer, Follow> geared, Set<String> clear, List<List<Box>> boxes, List<Thing> things, Map<String, Point> points, List<List<Span>> spans) {
    private static final int MOST_BOXES = 512, MOST_PARTS = 256, MOST_CORNERS = 8192, LONGEST_NAME = 64, MOST_THINGS = 64, MOST_POINTS = 256;   // a client reads what a server sends

    /**
     * @param parent   index of the part that carries it, -1 for the first one
     * @param axis     it turns about this axis or slides along it; null if it stands still on its parent, or is a link
     * @param most     a turn from -180 to 180 has no end
     * @param aim      index of the part a link points at, or -1
     * @param aimPlace the place on that part, as it lies at rest
     * @param atHinge  whether that place is the other part's own hinge, which stays where it is however that part points
     * @param aimAxis  the only axis a link turns about; null: it turns whichever way is shortest
     */
    public record Part(String name, int parent, String mesh, Vector3f hinge, @Nullable Vector3f axis, boolean slides, float least, float most, int aim, @Nullable Vector3f aimPlace, boolean atHinge, @Nullable Vector3f aimAxis) {
        public boolean endless() {
            return axis != null && !slides && most - least >= 360;
        }
    }

    /** A solid box of a part at rest, counted from the part's own hinge like its mesh; `tilt` turns it about its middle. */
    public record Box(AABB box, @Nullable Quaternionf tilt) {}

    /** What parts carry for a time, such as a shell. Its mesh counts from its middle; `at` is where that lies when it first appears in a sequence. Nobody can touch it. */
    public record Thing(String name, String mesh, Vector3f at) {}

    /** A place on a part, such as a muzzle, counted from the part's hinge like its mesh. */
    public record Point(int part, Vector3f at) {}

    /** What a part does while another one leads: so many times its value, or a list of corners read at its value, straight in between. */
    public record Follow(int leader, double times, double @Nullable [] at, double @Nullable [] value) {
        private static final double SAME = 1e-6;

        /** Whether the list begins again after its end: it goes once round and ends as it began. `sequence.py` has the same rule. */
        public boolean round() {
            return Math.abs(at[at.length - 1] - at[0] - 360) < SAME && Math.abs(value[at.length - 1] - value[0]) < SAME;
        }

        double of(double led) {
            if (at == null) {
                return led * times;
            }
            double first = at[0], x = round() ? led - 360 * Math.floor((led - first) / 360) : Math.clamp(led, first, at[at.length - 1]);
            int k = 1;
            while (k < at.length - 1 && at[k] < x) {
                k++;
            }
            return value[k - 1] + (value[k] - value[k - 1]) * (x - at[k - 1]) / (at[k] - at[k - 1]);
        }

        /** Its least and greatest value while the leader goes from `low` to `high`. */
        double[] over(double low, double high) {
            double a = of(low), b = of(high), least = Math.min(a, b), most = Math.max(a, b);
            if (at != null) {
                boolean round = round();
                long first = round ? (long) Math.floor((low - at[0]) / 360) : 0, last = round ? Math.min(first + 1, (long) Math.floor((high - at[0]) / 360)) : 0;   // two rounds show all
                for (long k = first; k <= last; k++) {
                    for (int i = 0; i < at.length; i++) {
                        double corner = at[i] + 360.0 * k;
                        if (low < corner && corner < high) {
                            least = Math.min(least, value[i]);
                            most = Math.max(most, value[i]);
                        }
                    }
                }
            }
            return new double[] {least, most};
        }
    }

    /** A part is there only while this joint stands at `from` or above it, and below `to`. */
    public record Span(int joint, float from, float to) {
        /** As exact as the limits of a joint are. A value may be off by a hair after a long way. */
        boolean holds(double value) {
            return reaches(value, from) && !reaches(value, to);
        }

        private static boolean reaches(double value, float limit) {
            return (float) value >= limit - (1e-6 + Math.ulp(limit));
        }
    }

    /**
     * Whether a part is there: drawn, solid and able to do something. Else it still has its place, and what points at it or is geared to it goes on.
     * What it carries is there only with it. This follows from the joints alone, so nobody has to be told of it.
     *
     * @param given as for {@link MachinePose#of}
     */
    public boolean there(int part, Map<Integer, Double> given) {
        for (Span span : spans.get(part)) {
            if (!span.holds(MachinePose.value(this, span.joint, given))) {
                return false;
            }
        }
        return true;
    }

    /** Refuses, by name, whatever could not be drawn or moved later. */
    public static Machine read(String id, JsonObject json) {
        try {
            return new Reader(id, json).machine();
        } catch (IllegalStateException | ClassCastException | NumberFormatException | UnsupportedOperationException | IndexOutOfBoundsException e) {
            throw new JsonParseException(id + ": " + e.getMessage(), e);
        }
    }

    public int part(String name) {
        for (int i = 0; i < parts.size(); i++) {
            if (parts.get(i).name.equals(name)) {
                return i;
            }
        }
        return -1;
    }

    /** Values of a joint at which one that follows it may turn back: 256 steps along its way, and the corners of a list that is read at it directly. */
    List<Double> looks(int follower, int joint) {
        List<Double> out = new ArrayList<>();
        Follow follow = geared.get(follower);
        while (geared.containsKey(follow.leader)) {
            follow = geared.get(follow.leader);
        }
        if (follow.leader == joint) {
            Part p = parts.get(joint);
            for (int k = 0; k <= 256; k++) {
                out.add(p.least + (p.most - (double) p.least) * k / 256);
            }
            if (follow.at != null) {
                for (double corner : follow.at) {
                    if (corner >= p.least && corner <= p.most) {
                        out.add(corner);
                    }
                }
            }
        }
        return out;
    }

    public int thing(String name) {
        for (int i = 0; i < things.size(); i++) {
            if (things.get(i).name.equals(name)) {
                return i;
            }
        }
        return -1;
    }

    private record Reader(String id, JsonObject json) {
        Machine machine() {
            List<Part> parts = new ArrayList<>();
            Map<String, Integer> index = new HashMap<>();
            JsonArray rows = need(json, "parts").getAsJsonArray();
            check(!rows.isEmpty(), "has no parts");
            check(rows.size() <= MOST_PARTS, "has " + rows.size() + " parts, more than " + MOST_PARTS);
            for (JsonElement e : rows) {   // a link may point at a part further down
                String name = need(e.getAsJsonObject(), "name").getAsString();
                check(!name.isEmpty() && name.length() <= LONGEST_NAME, "a part has a name of " + name.length() + " letters");
                check(index.put(name, index.size()) == null, "two parts are called " + name);
            }
            for (JsonElement e : rows) {
                Part part = part(e.getAsJsonObject(), index, parts.size());
                parts.add(part);
            }
            Map<Integer, Follow> geared = new HashMap<>();
            if (json.has("geared")) {
                json.getAsJsonObject("geared").entrySet().forEach(e -> geared.put(of(index, e.getKey()), follow(e.getKey(), e.getValue().getAsJsonArray(), index, parts)));
            }
            for (int part : geared.keySet()) {
                Set<Integer> seen = new HashSet<>();
                for (Integer at = part; geared.containsKey(at); at = geared.get(at).leader) {
                    check(seen.add(at), parts.get(part).name + " follows itself");
                }
            }
            Set<Integer> solved = new HashSet<>();
            for (int part = 0; part < parts.size(); part++) {
                solve(parts, part, new HashSet<>(), solved);
            }
            Set<String> clear = new HashSet<>();
            if (json.has("clear")) {
                json.getAsJsonArray("clear").forEach(e -> clear.add(e.getAsString()));
            }
            return new Machine(id, vector(json, "foot"), List.copyOf(parts), Map.copyOf(geared), Set.copyOf(clear), boxes(index, parts), things(), points(index, parts), spans(index, parts));
        }

        /** For each part all that decides whether it is there, also what those above it hang on. */
        private List<List<Span>> spans(Map<String, Integer> index, List<Part> parts) {
            Map<Integer, Span> own = new HashMap<>();
            if (json.has("shown")) {
                json.getAsJsonObject("shown").entrySet().forEach(e -> own.put(of(index, e.getKey()), span(e.getKey(), e.getValue().getAsJsonArray(), index, parts)));
            }
            List<List<Span>> out = new ArrayList<>();
            for (int part = 0; part < parts.size(); part++) {
                List<Span> all = new ArrayList<>(part == 0 ? List.of() : out.get(parts.get(part).parent));
                if (own.containsKey(part)) {
                    all.add(own.get(part));
                }
                out.add(List.copyOf(all));
            }
            return List.copyOf(out);
        }

        private Span span(String name, JsonArray row, Map<String, Integer> index, List<Part> parts) {
            check(row.size() == 2 || row.size() == 3, name + " is shown by a joint, from where on and, if it does not stay, up to where: " + row);
            Part joint = parts.get(of(index, row.get(0).getAsString()));
            check(joint.axis != null, name + " is shown by " + joint.name + ", which does not move");
            check(!joint.endless(), name + " is shown by " + joint.name + ", which turns without end");
            float from = number(row.get(1)), to = row.size() == 3 ? number(row.get(2)) : Float.POSITIVE_INFINITY;
            check(from < to, name + " is shown from a value to a higher one, not " + row);
            check(from <= joint.most, name + " is never shown: " + joint.name + " goes only to " + joint.most);
            check(from >= joint.least && (row.size() == 2 || to <= joint.most), name + " is shown from " + from + " to " + to + ", but " + joint.name + " goes from " + joint.least + " to " + joint.most);
            return new Span(of(index, row.get(0).getAsString()), from, to);
        }

        private Map<String, Point> points(Map<String, Integer> index, List<Part> parts) {
            Map<String, Point> out = new HashMap<>();
            if (json.has("points")) {
                JsonArray rows = json.getAsJsonArray("points");
                check(rows.size() <= MOST_POINTS, "has " + rows.size() + " points, more than " + MOST_POINTS);
                for (JsonElement e : rows) {
                    JsonObject row = e.getAsJsonObject();
                    int part = of(index, need(row, "part").getAsString());
                    String name = need(row, "name").getAsString();
                    check(out.put(name, new Point(part, vector(row, "at").sub(parts.get(part).hinge))) == null, "two points are called " + name);
                }
            }
            return Map.copyOf(out);
        }

        private List<Thing> things() {
            List<Thing> out = new ArrayList<>();
            if (json.has("things")) {
                JsonArray rows = json.getAsJsonArray("things");
                check(rows.size() <= MOST_THINGS, "has " + rows.size() + " things to carry, more than " + MOST_THINGS);
                for (JsonElement e : rows) {
                    JsonObject row = e.getAsJsonObject();
                    String name = need(row, "name").getAsString();
                    check(!name.isBlank() && name.length() <= LONGEST_NAME && out.stream().noneMatch(o -> o.name.equals(name)), "a thing has no name of its own of at most " + LONGEST_NAME + " letters");
                    out.add(new Thing(name, need(row, "mesh").getAsString(), vector(row, "at")));
                }
            }
            return List.copyOf(out);
        }

        /** For each part its boxes; a file without any is a machine that nobody can touch. */
        private List<List<Box>> boxes(Map<String, Integer> index, List<Part> parts) {
            List<List<Box>> out = new ArrayList<>();
            parts.forEach(part -> out.add(new ArrayList<>()));
            if (json.has("boxes")) {
                JsonArray rows = json.getAsJsonArray("boxes");
                check(rows.size() <= MOST_BOXES, "has " + rows.size() + " boxes, more than " + MOST_BOXES);
                for (JsonElement e : rows) {
                    JsonObject row = e.getAsJsonObject();
                    int part = of(index, need(row, "part").getAsString());
                    Vector3f hinge = parts.get(part).hinge, from = vector(row, "from").sub(hinge), to = vector(row, "to").sub(hinge);
                    check(from.x < to.x && from.y < to.y && from.z < to.z, "a box of " + parts.get(part).name + " has no room in it");
                    Quaternionf tilt = null;
                    if (row.has("tilt")) {
                        JsonObject by = row.getAsJsonObject("tilt");
                        Vector3f axis = vector(by, "axis");
                        check(Math.abs(axis.length() - 1) < 1e-3, "the tilt of a box of " + parts.get(part).name + " is not about an axis one block long");
                        tilt = new Quaternionf().rotateAxis((float) Math.toRadians(number(need(by, "degrees"))), axis);
                    }
                    out.get(part).add(new Box(new AABB(from.x, from.y, from.z, to.x, to.y, to.z), tilt));
                }
            }
            return out.stream().map(List::copyOf).toList();
        }

        /** Two links may point at each other's hinges, since pointing moves no hinge. What rides on a link moves with it, so no link can point at that. */
        private void solve(List<Part> parts, int part, Set<Integer> aiming, Set<Integer> solved) {
            if (solved.contains(part)) {
                return;
            }
            Part p = parts.get(part);
            if (p.parent >= 0) {
                solve(parts, p.parent, aiming, solved);
            }
            if (p.aim >= 0) {
                check(aiming.add(part), p.name + " points at what rides on it");
                int other = p.atHinge ? parts.get(p.aim).parent : p.aim;
                if (other >= 0) {
                    solve(parts, other, aiming, solved);
                }
                aiming.remove(part);
            }
            solved.add(part);
        }

        private Part part(JsonObject row, Map<String, Integer> index, int here) {
            String name = row.get("name").getAsString();
            JsonElement up = row.get("parent");
            int parent = up == null || up.isJsonNull() ? -1 : of(index, up.getAsString());
            check(parent < here && parent < 0 == (here == 0), name + " must stand behind the part that carries it, and only the first part has none");
            boolean turns = row.has("turn"), slides = row.has("slide"), aims = row.has("aim");
            check((turns ? 1 : 0) + (slides ? 1 : 0) + (aims ? 1 : 0) <= 1, name + " may turn, slide or point, but only one of them");
            Vector3f axis = null, place = null, about = null;
            float least = 0, most = 0;
            int aim = -1;
            boolean atHinge = false;
            if (turns || slides) {
                axis = vector(row, "axis");
                check(Math.abs(axis.length() - 1) < 1e-3, "the axis of " + name + " is not one block long");
                JsonArray way = row.getAsJsonArray(turns ? "turn" : "slide");
                least = number(way.get(0));
                most = number(way.get(1));
                check(way.size() == 2 && least <= most, name + " goes from a least to a most");
            } else if (aims) {
                JsonObject at = row.getAsJsonObject("aim");
                aim = of(index, need(at, "part").getAsString());
                place = vector(at, "at");
                check(place.distance(vector(row, "hinge")) > 1e-2, name + " points at its own hinge");
                if (at.has("axis")) {
                    about = vector(at, "axis");
                    check(Math.abs(about.length() - 1) < 1e-3, "the axis of " + name + " is not one block long");
                    check(new Vector3f(place).sub(vector(row, "hinge")).cross(about).length() > 1e-2, name + " points along the axis it turns about");
                }
                atHinge = place.distance(vector(json.getAsJsonArray("parts").get(aim).getAsJsonObject(), "hinge")) < 1e-4;
            }
            return new Part(name, parent, need(row, "mesh").getAsString(), vector(row, "hinge"), axis, slides, least, most, aim, place, atHinge, about);
        }

        private Follow follow(String name, JsonArray row, Map<String, Integer> index, List<Part> parts) {
            check(row.size() == 2 && parts.get(of(index, name)).axis != null, name + " is geared to one part by one rule, and has to move");
            int leader = of(index, row.get(0).getAsString());
            check(parts.get(leader).axis != null, name + " follows " + parts.get(leader).name + ", which does not move");
            if (!row.get(1).isJsonArray()) {
                return new Follow(leader, exact(row.get(1)), null, null);
            }
            JsonArray corners = row.get(1).getAsJsonArray();
            check(corners.size() > 1 && corners.size() <= MOST_CORNERS, name + " needs two corners at least, and has " + corners.size());
            double[] at = new double[corners.size()], value = new double[at.length];
            for (int i = 0; i < at.length; i++) {
                at[i] = exact(corners.get(i).getAsJsonArray().get(0));
                value[i] = exact(corners.get(i).getAsJsonArray().get(1));
                check(i == 0 || at[i] > at[i - 1], "the corners of " + name + " do not rise");
            }
            return new Follow(leader, 0, at, value);
        }

        private int of(Map<String, Integer> index, String name) {
            check(index.containsKey(name), "there is no part " + name);
            return index.get(name);
        }

        private Vector3f vector(JsonObject row, String key) {
            JsonArray a = need(row, key).getAsJsonArray();
            check(a.size() == 3, key + " has three numbers");
            return new Vector3f(number(a.get(0)), number(a.get(1)), number(a.get(2)));
        }

        private float number(JsonElement e) {
            return (float) exact(e);
        }

        private double exact(JsonElement e) {
            double v = e.getAsDouble();
            check(Float.isFinite((float) v), e + " is no number");
            return v;
        }

        private JsonElement need(JsonObject row, String key) {
            check(row.has(key), "lacks \"" + key + "\"" + (row.has("name") ? " at " + row.get("name") : ""));
            return row.get(key);
        }

        private void check(boolean right, String wrong) {
            if (!right) {
                throw new JsonParseException(id + ": " + wrong);
            }
        }
    }
}
