package dev.projectneutron.neutron.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ForkJoinPool;
import java.util.function.BiPredicate;
import java.util.function.IntFunction;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.core.Direction;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every shape beside every other has a rim just where its metal ends. The plain rule: a pixel of a side has a rim if from there it is less than
 * two pixels to one where the surface does not go on, because there is no metal below it or some above it. What the test expects comes from no
 * outline of a model: each shape is known by the words of its block state alone, as the room it fills, and metal is looked for at points in space.
 */
class RimsTest {
    private static final int SIZE = Rims.SIZE, DEEP = Rims.DEEP, GRID = Rims.GRID;
    private static final List<Shape> SHAPES = shapes();

    /** One state of a block: its sides as the models have them, and its words. */
    private record Shape(int number, String state, Rims rims) {
        /** Whether it fills a point of its space; `more` is how far outside a point may lie, or if less than nothing, how far inside it has to. */
        boolean fills(float x, float y, float z, float more) {
            if (Math.min(x, Math.min(y, z)) < -more || Math.max(x, Math.max(y, z)) > 1 + more) {
                return false;
            }
            float low = 0.5f - y;   // over nothing in the lower half, and so on for all that follow
            if (state.isEmpty() || state.endsWith("=double")) {
                return true;
            }
            if (state.startsWith("type=")) {
                return (state.endsWith("=top") ? -low : low) > -more;
            }
            Direction way = Stream.of(Direction.values()).filter(d -> state.contains((state.startsWith("side=") ? "side=" : "facing=") + d.getSerializedName())).findFirst().orElseThrow();
            float back = towards(way, x, z);
            if (state.startsWith("side=")) {
                return back > -more;
            }
            if (state.contains("half=full") || state.contains("half=lower") || state.contains("half=upper")) {   // a wedge: between its wall and the next one clockwise
                return back + towards(way.getClockWise(), x, z) > -more && (state.contains("full") || (state.contains("upper") ? -low : low) > -more);
            }
            if (state.contains("half=top")) {
                low = -low;
            }
            if (!state.contains("shape=")) {
                return low + back > -more;   // a slope: as high as it is far back
            }
            float beside = towards(state.contains("_left") ? way.getCounterClockWise() : way.getClockWise(), x, z);
            return low > -more || (state.contains("outer") ? Math.min(back, beside) : state.contains("inner") ? Math.max(back, beside) : back) > -more;
        }

        private static float towards(Direction way, float x, float z) {
            return (x - 0.5f) * way.getStepX() + (z - 0.5f) * way.getStepZ();
        }
    }

    private static List<Shape> shapes() {
        List<Shape> out = new ArrayList<>();
        for (String block : List.of("dark_iron", "dark_iron_slab", "dark_iron_upright_slab", "dark_iron_stairs", "dark_iron_slope", "dark_iron_wedge")) {
            JsonObject variants = json("neutron:" + block, "blockstates").getAsJsonObject("variants");
            variants.keySet().forEach(state -> out.add(new Shape(out.size(), state, shape(variants.getAsJsonObject(state)))));
        }
        assertEquals(1 + 3 + 5 + 40 + 8 + 12, out.size());
        return out;
    }

    /** A shape as its block state and the game's own model describe it, with only the sides that the model has. */
    private static Rims shape(JsonObject variant) {
        int x = variant.has("x") ? variant.get("x").getAsInt() : 0, y = variant.has("y") ? variant.get("y").getAsInt() : 0;
        Quaternionf turn = new Quaternionf().rotateYXZ((float) Math.toRadians(-y), (float) Math.toRadians(-x), 0);
        JsonObject model = json(variant.get("model").getAsString(), "models");
        while (!model.has("elements")) {
            if (model.has("model")) {
                return new Rims(mesh(model.get("model").getAsString()).stream().map(side -> turned(side, turn)).toList());
            }
            model = model.has("base") ? model.getAsJsonObject("base") : model.has("shape") ? model.getAsJsonObject("shape") : json(model.has("blocks") ? "block/cube" : model.get("parent").getAsString(), "models");   // a picture without a shape lies on a full block
        }
        List<Rims.Side> sides = new ArrayList<>();
        for (JsonElement one : model.getAsJsonArray("elements")) {
            float[][] ends = {numbers(one, "from"), numbers(one, "to")};
            for (Direction face : Direction.values()) {
                if (one.getAsJsonObject().getAsJsonObject("faces").has(face.getSerializedName())) {
                    sides.add(turned(side(face, ends[0], ends[1]), turn));
                }
            }
        }
        return new Rims(sides);
    }

    private static float[] numbers(JsonElement of, String name) {
        JsonArray at = of.getAsJsonObject().getAsJsonArray(name);
        return new float[] {at.get(0).getAsFloat() / 16, at.get(1).getAsFloat() / 16, at.get(2).getAsFloat() / 16};
    }

    private static JsonObject json(String id, String folder) {
        String[] name = id.contains(":") ? id.split(":") : new String[] {"minecraft", id};
        try (InputStream in = (name[0].equals("minecraft") ? Direction.class : RimsTest.class).getResourceAsStream("/assets/" + name[0] + "/" + folder + "/" + name[1] + ".json")) {
            return JsonParser.parseReader(new InputStreamReader(Objects.requireNonNull(in, id), StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** One side of a box, from its upper left corner against the clock. */
    private static List<Vector3f> side(Direction face, float[] low, float[] high) {
        Vector3f right = PictureModel.right(face).step(), down = PictureModel.down(face).step(), out = face.step();
        List<Vector3f> corners = new ArrayList<>();
        for (int[] way : new int[][] {{-1, -1}, {-1, 1}, {1, 1}, {1, -1}}) {
            Vector3f at = new Vector3f(right).mul(way[0]).add(new Vector3f(down).mul(way[1])).add(out);
            corners.add(new Vector3f(at.x < 0 ? low[0] : high[0], at.y < 0 ? low[1] : high[1], at.z < 0 ? low[2] : high[2]));
        }
        return corners;
    }

    private static Rims.Side turned(List<Vector3f> corners, Quaternionf turn) {
        List<Vector3f> at = corners.stream().map(c -> turn.transform(new Vector3f(c).sub(0.5f, 0.5f, 0.5f)).add(0.5f, 0.5f, 0.5f)).toList();
        Vector3f way = Rims.Side.of(Direction.UP, at).normal();
        return Rims.Side.of(Direction.Plane.HORIZONTAL.stream().filter(one -> Math.abs(way.y) < 1e-3f && Math.min(way.dot(one.step()), way.dot(one.getClockWise().step())) > 0.5f)
            .findFirst().orElseGet(() -> Direction.getNearest(way.x, way.y, way.z)), at);   // the long side of a wedge says itself which of two it is
    }

    /** The sides of a mesh file. */
    private static List<List<Vector3f>> mesh(String id) {
        List<Vector3f> points = new ArrayList<>();
        List<List<Vector3f>> sides = new ArrayList<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(Objects.requireNonNull(RimsTest.class.getResourceAsStream("/assets/" + id.replace(":", "/")), id), StandardCharsets.UTF_8))) {
            for (String line : in.lines().toList()) {
                String[] word = line.split(" ");
                if (word[0].equals("v")) {
                    points.add(new Vector3f(Float.parseFloat(word[1]), Float.parseFloat(word[2]), Float.parseFloat(word[3])));
                } else if (word[0].equals("f")) {
                    sides.add(Arrays.stream(word).skip(1).map(w -> points.get(Integer.parseInt(w.split("/")[0]) - 1)).toList());
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return sides;
    }

    /** The pixels of a plane and those round it: below them there is metal of a shape in some place, and above them. */
    private record Looked(BitSet below, BitSet above) {}

    private record Plane(Direction face, Vector3f normal, float level) {
        static Plane of(Rims.Side side) {
            Vector3f n = side.normal();
            return new Plane(side.face(), new Vector3f(Math.round(n.x * 1000) / 1000f, Math.round(n.y * 1000) / 1000f, Math.round(n.z * 1000) / 1000f), Math.round(n.dot(side.corners().getFirst()) * 1000) / 1000f);
        }

        /** The middle of a pixel, across and down as on a full block, and out or in to the plane. */
        Vector3f at(int x, int y) {
            Vector3f out = face.step(), at = new Vector3f(PictureModel.right(face).step()).mul((x - DEEP + 0.5f) / SIZE - 0.5f).add(new Vector3f(PictureModel.down(face).step()).mul((y - DEEP + 0.5f) / SIZE - 0.5f)).add(0.5f, 0.5f, 0.5f);
            return at.add(out.mul((level - at.dot(normal)) / out.dot(normal)));
        }
    }

    private static final Map<Plane, Looked[]> SEEN = new ConcurrentHashMap<>();

    private static Looked look(Plane plane, int place, Shape shape) {
        Looked[] all = SEEN.computeIfAbsent(plane, p -> new Looked[Rims.AROUND * SHAPES.size()]);
        int key = place * SHAPES.size() + shape.number();
        if (all[key] == null) {
            BitSet below = new BitSet(), above = new BitSet();
            for (int i = 0; i < GRID * GRID; i++) {
                Vector3f at = plane.at(i % GRID, i / GRID).sub(place % 3 - 1, place / 9 - 1, place / 3 % 3 - 1), step = new Vector3f(plane.normal()).mul(0.004f);
                boolean under = shape.fills(at.x - step.x, at.y - step.y, at.z - step.z, 0.001f);     // on the very edge there still is metal
                boolean upright = !shape.fills(at.x - step.x, at.y - step.y, at.z - step.z, -0.001f) && shape.fills(at.x + step.x, at.y + step.y, at.z + step.z, 0.001f);   // but no surface, where the long side of a wedge runs on through this plane
                below.set(i, under && !upright);
                above.set(i, shape.fills(at.x + step.x, at.y + step.y, at.z + step.z, -0.001f));
            }
            all[key] = new Looked(below, above);
        }
        return all[key];
    }

    /** What is wrong with the pixels that are drawn on a shape, or nothing. */
    private static String wrong(Shape mine, Shape[] around, long[][] drawn) {
        for (int s = 0; s < drawn.length; s++) {
            Plane plane = Plane.of(mine.rims().sides().get(s));
            BitSet goes = (BitSet) look(plane, Rims.SELF, mine).below().clone(), over = (BitSet) look(plane, Rims.SELF, mine).above().clone();
            for (int place = 0; place < Rims.AROUND; place++) {
                if (around[place] != null && place != Rims.SELF) {
                    goes.or(look(plane, place, around[place]).below());
                    over.or(look(plane, place, around[place]).above());
                }
            }
            goes.andNot(over);
            BitSet own = OWN.get(mine)[s];
            for (int i = own.nextSetBit(0); i >= 0; i = own.nextSetBit(i + 1)) {
                if (!goes.get(i)) {
                    continue;   // buried or covered: nobody sees it
                }
                boolean ends = false;
                for (int near = 0; near < 25; near++) {
                    int x = near % 5 - 2, y = near / 5 - 2;
                    ends |= x * x + y * y <= 5 && !goes.get(i + x + y * GRID);
                }
                if (ends != (drawn[s][i / GRID] >> i % GRID & 1) > 0) {
                    return "[" + mine.state() + "] side " + s + " " + plane.face() + ", pixel " + (i % GRID - DEEP) + " " + (i / GRID - DEEP) + (ends ? " lacks its rim" : " has a rim") + " among "
                        + IntStream.range(0, Rims.AROUND).filter(p -> p != Rims.SELF && around[p] != null).mapToObj(p -> (p % 3 - 1) + " " + (p / 9 - 1) + " " + (p / 3 % 3 - 1) + " [" + around[p].state() + "]").toList();
                }
            }
        }
        return "";
    }

    /** The pixels within the corners of each side, the outline included. */
    private static final Map<Shape, BitSet[]> OWN = SHAPES.stream().collect(Collectors.toMap(shape -> shape, shape -> shape.rims().sides().stream().map(side -> {
        BitSet in = new BitSet();
        List<float[]> corners = side.corners().stream().map(c -> Rims.flat(side.face(), c)).toList();
        for (int i = 0; i < GRID * GRID; i++) {
            float x = (i % GRID - DEEP + 0.5f) / SIZE, y = (i / GRID - DEEP + 0.5f) / SIZE;
            boolean inside = true;
            for (int k = 0; k < corners.size(); k++) {   // against the clock, with down as the second way: all that is inside lies on the left
                float[] a = corners.get(k), b = corners.get((k + 1) % corners.size());
                inside &= (b[0] - a[0]) * (y - a[1]) - (b[1] - a[1]) * (x - a[0]) < 1e-4;
            }
            in.set(i, inside);
        }
        return in;
    }).toArray(BitSet[]::new)));

    private static long[][] drawn(int[][] stamps) {
        long[][] out = new long[stamps.length][GRID];
        for (int s = 0; s < out.length; s++) {
            for (int stamp : stamps[s]) {
                long[] ink = Rims.ink(stamp);
                for (int y = 0; y < GRID; y++) {
                    out[s][y] |= ink[y];
                }
            }
        }
        return out;
    }

    private static int[][] stamps(Shape mine, Shape... around) {
        return mine.rims().stamps(Arrays.stream(around).map(one -> one == null ? null : one.rims()).toArray(Rims[]::new));
    }

    private static Shape[] beside(Object... placed) {
        Shape[] out = new Shape[Rims.AROUND];
        for (int i = 0; i < placed.length; i += 4) {
            out[13 + (int) placed[i] + 9 * (int) placed[i + 1] + 3 * (int) placed[i + 2]] = shape((String) placed[i + 3]);
        }
        return out;
    }

    private static Shape shape(String state) {
        return SHAPES.stream().filter(one -> one.state().equals(state)).findFirst().orElseThrow();
    }

    /** Other tests run in the same process. */
    @AfterAll
    static void forget() {
        SEEN.clear();
    }

    /** The test itself has to know the shapes: the sides of a model are all that can be seen of the room it fills. */
    @Test
    void theModelsShowTheRoomThatTheirWordsTell() {
        for (Shape shape : SHAPES) {
            Map<Plane, BitSet> shown = new HashMap<>();
            for (int s = 0; s < shape.rims().sides().size(); s++) {
                shown.computeIfAbsent(Plane.of(shape.rims().sides().get(s)), p -> new BitSet()).or(OWN.get(shape)[s]);
            }
            for (Shape other : SHAPES) {   // on the planes of all shapes
                other.rims().sides().stream().map(Plane::of).forEach(plane -> {
                    BitSet seen = (BitSet) look(plane, Rims.SELF, shape).below().clone(), sides = (BitSet) shown.getOrDefault(plane, new BitSet()).clone();
                    seen.andNot(look(plane, Rims.SELF, shape).above());
                    if (shown.containsKey(plane)) {
                        sides.andNot(look(plane, Rims.SELF, shape).above());
                        assertEquals(seen, sides, "[" + shape.state() + "] on " + plane);
                    }
                });
            }
        }
    }

    /** All that is wrong in many cases, looked at by a few threads, since other jobs run beside the tests. */
    private static List<String> wrong(IntStream cases, IntFunction<Stream<String>> say) {
        try (ForkJoinPool few = new ForkJoinPool(4)) {
            return few.submit(() -> cases.parallel().mapToObj(say).flatMap(said -> said).filter(said -> !said.isEmpty()).toList()).join();
        }
    }

    @Test
    void everyShapeBesideEveryOtherHasARimWhereItsMetalEnds() {
        List<String> wrong = wrong(IntStream.range(0, SHAPES.size()), number -> {
            Shape mine = SHAPES.get(number);
            List<String> found = new ArrayList<>(List.of(wrong(mine, new Shape[Rims.AROUND], drawn(stamps(mine, new Shape[Rims.AROUND])))));
            for (Shape other : SHAPES) {
                for (int place = 0; place < Rims.AROUND; place++) {
                    Shape[] around = new Shape[Rims.AROUND];
                    around[place] = other;
                    if (place != Rims.SELF) {
                        found.add(wrong(mine, around, drawn(stamps(mine, around))));
                    }
                }
            }
            assertEquals(1 + 26 * SHAPES.size(), found.size());
            return found.stream();
        });
        assertEquals(List.of(), wrong.stream().limit(5).toList(), wrong.size() + " are wrong");
        assertTrue(Rims.kept() < 1000, "pictures kept: " + Rims.kept());
    }

    @Test
    void anyHeapOfShapesHasARimWhereItsMetalEnds() {
        List<String> wrong = wrong(IntStream.range(0, 40_000), round -> {
            Random random = new Random(round);
            Shape[] around = new Shape[Rims.AROUND];
            for (int place = 0; place < Rims.AROUND; place++) {
                around[place] = place == Rims.SELF || random.nextInt(3) == 0 ? null : random.nextInt(3) == 0 ? SHAPES.getFirst() : SHAPES.get(random.nextInt(SHAPES.size()));
            }
            Shape mine = SHAPES.get(random.nextInt(SHAPES.size()));
            return Stream.of(wrong(mine, around, drawn(stamps(mine, around))));
        });
        assertEquals(List.of(), wrong.stream().limit(5).toList(), wrong.size() + " are wrong");
    }

    /** Three places where earlier rules drew a wrong rim. The test above has to see each, and the rule has to be right there. */
    @Test
    void theFaultsThatOnceWereAreFound() {
        String high = "facing=west,half=bottom,shape=straight", stairs = "facing=east,half=bottom,shape=straight";
        // A half plate stayed open towards the high half of stairs: its rim on the right was missing.
        fault("type=bottom", beside(1, 0, 0, high), Direction.UP, 0.5f, (x, y) -> x >= 30 && y >= 2 && y < 30);
        // The tread of stairs had no rim at the foot of the riser.
        fault(stairs, beside(0, 0, -1, stairs, 0, 0, 1, stairs), Direction.UP, 0.5f, (x, y) -> x >= 14 && x < 16 && y >= 2 && y < 30);
        // Beside the end of a slope the rim of a full block stopped half way along both edges.
        fault("", beside(1, 0, 0, "facing=north,half=bottom"), Direction.EAST, 1, (x, y) -> x >= 16 && y < 2 || y >= 16 && x < 2);
    }

    private static void fault(String state, Shape[] around, Direction face, float level, BiPredicate<Integer, Integer> missing) {
        Shape mine = shape(state);
        long[][] drawn = drawn(stamps(mine, around));
        assertEquals("", wrong(mine, around, drawn));
        int s = IntStream.range(0, drawn.length).filter(i -> Plane.of(mine.rims().sides().get(i)).equals(new Plane(face, face.step(), level))).findFirst().orElseThrow();
        for (int i = 0; i < SIZE * SIZE; i++) {
            if (missing.test(i % SIZE, i / SIZE)) {
                drawn[s][DEEP + i / SIZE] &= ~(1L << DEEP + i % SIZE);
            }
        }
        assertTrue(wrong(mine, around, drawn).contains("lacks its rim"), "not found: " + state);
        for (long[] rows : drawn) {
            Arrays.fill(rows, -1);
        }
        assertTrue(wrong(mine, around, drawn).contains("has a rim"), "a rim too much is not found: " + state);
    }

    /** A wall is one sheet of metal: no rim within it, and few stamps where it ends. */
    @Test
    void whatIsCommonTakesFewStamps() {
        int up = Direction.UP.ordinal();
        assertEquals(6, Arrays.stream(stamps(shape(""), new Shape[Rims.AROUND])).mapToInt(tiles -> tiles.length).sum());
        assertEquals(0, stamps(shape(""), beside(1, 0, 0, "", -1, 0, 0, "", 0, 0, 1, "", 0, 0, -1, "", 1, 0, 1, "", 1, 0, -1, "", -1, 0, 1, "", -1, 0, -1, ""))[up].length);
        assertEquals(1, stamps(shape(""), beside(1, 0, 0, "", -1, 0, 0, "", 0, 0, 1, "", 1, 0, 1, "", -1, 0, 1, ""))[up].length);
        assertEquals(5, Arrays.stream(stamps(shape("facing=north,half=bottom"), new Shape[Rims.AROUND])).mapToInt(tiles -> tiles.length).sum());
    }

    @Test
    void aPictureLiesOnSixSlopesOfEightBlocks() {
        float lean = (float) Math.sqrt(0.5);
        assertEquals(8, PictureModel.steps(8, 0));
        assertEquals(6, PictureModel.steps(8, lean));
        assertEquals(11, PictureModel.steps(16, lean));
    }
}
