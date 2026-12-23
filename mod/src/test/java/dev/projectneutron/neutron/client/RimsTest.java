package dev.projectneutron.neutron.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.core.Direction;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Which edges of a block's sides get a rim, from what stands around it. */
class RimsTest {
    private static final Rims CUBE = box(0, 0, 0, 1, 1, 1), LOWER = box(0, 0, 0, 1, 0.5f, 1), UPPER = box(0, 0.5f, 0, 1, 1, 1);
    /** Rises to the north: its slant looks up and south. */
    private static final Rims SLOPE = new Rims(List.of(
        side(Direction.UP, 1, 1, 0, 0, 1, 0, 0, 0, 1, 1, 0, 1),
        side(Direction.NORTH, 0, 1, 0, 1, 1, 0, 1, 0, 0, 0, 0, 0),
        side(Direction.DOWN, 1, 0, 1, 0, 0, 1, 0, 0, 0, 1, 0, 0),
        side(Direction.WEST, 0, 0, 0, 0, 0, 1, 0, 1, 0, 0, 1, 0),
        side(Direction.EAST, 1, 1, 0, 1, 0, 1, 1, 0, 0, 1, 0, 0)));

    private static Rims.Side side(Direction face, float... at) {
        List<Vector3f> corners = new ArrayList<>();
        for (int i = 0; i < at.length; i += 3) {
            corners.add(new Vector3f(at[i], at[i + 1], at[i + 2]));
        }
        return Rims.Side.of(face, corners);
    }

    /** The six sides in the order of the directions. */
    private static Rims box(float x0, float y0, float z0, float x1, float y1, float z1) {
        return new Rims(Arrays.stream(Direction.values()).map(face -> {
            Vector3f right = PictureModel.right(face).step(), down = PictureModel.down(face).step(), out = face.step();
            List<Vector3f> corners = new ArrayList<>();
            for (int[] turn : new int[][] {{-1, -1}, {-1, 1}, {1, 1}, {1, -1}}) {   // from the upper left against the clock
                Vector3f at = new Vector3f(right).mul(turn[0]).add(new Vector3f(down).mul(turn[1])).add(out);
                corners.add(new Vector3f(at.x < 0 ? x0 : x1, at.y < 0 ? y0 : y1, at.z < 0 ? z0 : z1));
            }
            return Rims.Side.of(face, corners);
        }).toList());
    }

    private static int[] tiles(Rims of, Direction face, Object... others) {
        Rims[] around = new Rims[Rims.AROUND];
        for (int i = 0; i < others.length; i += 4) {
            around[13 + (int) others[i] + 9 * (int) others[i + 1] + 3 * (int) others[i + 2]] = (Rims) others[i + 3];
        }
        int[][] all = of.tiles(around);
        for (int s = 0; s < all.length; s++) {
            if (of.sides().get(s).face() == face) {
                return all[s];
            }
        }
        throw new AssertionError("no side " + face);
    }

    private static int whole(int... edges) {
        return Rims.WHOLE - 1 + Arrays.stream(edges).map(edge -> 1 << edge).sum();
    }

    @Test
    void aBlockAloneHasARimAllRound() {
        for (Direction face : Direction.values()) {
            assertArrayEquals(new int[] {whole(0, 1, 2, 3)}, tiles(CUBE, face), face.toString());
        }
    }

    /** Seen from the south, east is on the right. */
    @Test
    void anEdgeStaysOpenTowardsMoreOfTheSame() {
        assertArrayEquals(new int[] {whole(Rims.UP, Rims.DOWN, Rims.LEFT)}, tiles(CUBE, Direction.SOUTH, 1, 0, 0, CUBE));
        assertArrayEquals(new int[] {whole(Rims.UP, Rims.DOWN, Rims.RIGHT)}, tiles(CUBE, Direction.NORTH, 1, 0, 0, CUBE));
        assertArrayEquals(new int[] {whole(Rims.RIGHT, Rims.DOWN, Rims.LEFT)}, tiles(CUBE, Direction.SOUTH, 0, 1, 0, CUBE));
        assertArrayEquals(new int[] {whole(Rims.UP, Rims.DOWN, Rims.LEFT)}, tiles(CUBE, Direction.UP, 1, 0, 0, CUBE));
    }

    @Test
    void whatStandsBeforeTheNeighbourClosesTheEdge() {
        assertArrayEquals(new int[] {whole(0, 1, 2, 3)}, tiles(CUBE, Direction.SOUTH, 1, 0, 0, CUBE, 1, 0, 1, CUBE));
    }

    @Test
    void theMiddleOfAWallHasNoRimAndAnInnerCornerADot() {
        Object[] wall = {1, 0, 0, CUBE, -1, 0, 0, CUBE, 0, 1, 0, CUBE, 0, -1, 0, CUBE, 1, 1, 0, CUBE, -1, 1, 0, CUBE, 1, -1, 0, CUBE, -1, -1, 0, CUBE};
        assertArrayEquals(new int[0], tiles(CUBE, Direction.SOUTH, wall));
        Object[] gap = Arrays.copyOf(wall, wall.length - 4);   // without the one below on the left
        assertArrayEquals(new int[] {Rims.CORNERS + 9 * 3 + 6}, tiles(CUBE, Direction.SOUTH, gap));
    }

    @Test
    void halfPlatesFollowTheSameRule() {
        assertArrayEquals(new int[] {Rims.HALVES + 30 + 14}, tiles(LOWER, Direction.SOUTH));
        assertArrayEquals(new int[] {Rims.HALVES + 14}, tiles(UPPER, Direction.SOUTH));
        assertArrayEquals(new int[] {whole(0, 1, 2, 3)}, tiles(LOWER, Direction.UP));
        assertArrayEquals(new int[] {Rims.HALVES + 30 + (1 | 4 | 8) - 1}, tiles(LOWER, Direction.SOUTH, 1, 0, 0, LOWER));
        // Beside a half plate a full side ends in its upper half alone.
        int[] beside = tiles(CUBE, Direction.SOUTH, 1, 0, 0, LOWER);
        assertEquals(1, Arrays.stream(beside).filter(tile -> tile / 9 == Rims.RIGHT && tile < Rims.CORNERS).count());
        assertEquals(9 * Rims.RIGHT + 2, Arrays.stream(beside).filter(tile -> tile / 9 == Rims.RIGHT).findFirst().orElseThrow());
    }

    @Test
    void aSlantRunsOnToBothSidesAndUpTheHill() {
        assertArrayEquals(new int[] {whole(0, 1, 2, 3)}, tiles(SLOPE, Direction.UP));
        assertArrayEquals(new int[] {whole(Rims.UP, Rims.DOWN, Rims.LEFT)}, tiles(SLOPE, Direction.UP, 1, 0, 0, SLOPE));
        assertArrayEquals(new int[] {whole(Rims.RIGHT, Rims.DOWN, Rims.LEFT)}, tiles(SLOPE, Direction.UP, 0, 1, -1, SLOPE));
        assertArrayEquals(new int[] {whole(0, 1, 2, 3)}, tiles(SLOPE, Direction.UP, 0, 0, -1, CUBE, 0, 0, 1, CUBE), "a bend has an edge");
        // The end of a slope runs on into the block behind it; its slanted edge keeps its rim.
        int[] end = tiles(SLOPE, Direction.EAST, 0, 0, -1, CUBE);
        assertEquals(1, Arrays.stream(end).filter(tile -> tile >= Rims.SLANTS && tile < Rims.HALVES).count());
        assertEquals(0, Arrays.stream(end).filter(tile -> tile / 9 == Rims.RIGHT).count());
        assertEquals(2, Arrays.stream(end).filter(tile -> tile / 9 == Rims.DOWN).count());
    }

    /** A shape as its block state and the game's own model describe it, with only the sides that the model has. */
    private static Rims shape(JsonObject variant) {
        JsonObject model = json(variant.get("model").getAsString(), "models");
        while (!model.has("elements")) {
            model = model.has("base") ? model.getAsJsonObject("base") : model.has("shape") ? model.getAsJsonObject("shape") : json(model.has("blocks") ? "block/cube" : model.get("parent").getAsString(), "models");   // a picture without a shape lies on a full block
        }
        int x = variant.has("x") ? variant.get("x").getAsInt() : 0, y = variant.has("y") ? variant.get("y").getAsInt() : 0;
        Quaternionf turn = new Quaternionf().rotateYXZ((float) Math.toRadians(-y), (float) Math.toRadians(-x), 0);
        List<Rims.Side> sides = new ArrayList<>();
        for (JsonElement one : model.getAsJsonArray("elements")) {
            float[][] ends = {numbers(one, "from"), numbers(one, "to")};
            for (Rims.Side side : box(ends[0][0], ends[0][1], ends[0][2], ends[1][0], ends[1][1], ends[1][2]).sides()) {
                if (one.getAsJsonObject().getAsJsonObject("faces").has(side.face().getSerializedName())) {
                    Vector3f way = turn.transform(side.face().step());
                    sides.add(Rims.Side.of(Direction.getNearest(way.x, way.y, way.z), side.corners().stream().map(c -> turn.transform(new Vector3f(c).sub(0.5f, 0.5f, 0.5f)).add(0.5f, 0.5f, 0.5f)).toList()));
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

    /** One state of a block: its sides as the game's models have them, and by its name alone which eighths of its space it fills. */
    private record Shape(String state, Rims rims) {
        boolean fills(Vector3f at) {
            if (at.x < 0 || at.y < 0 || at.z < 0 || at.x > 1 || at.y > 1 || at.z > 1) {
                return false;
            }
            Vector3f from = new Vector3f(at).sub(0.5f, 0.5f, 0.5f);
            if (state.isEmpty() || state.endsWith("=double")) {
                return true;
            }
            if (state.startsWith("type=")) {
                return from.y > 0 == state.endsWith("=top");
            }
            if (state.startsWith("side=")) {
                return from.dot(way("side=").step()) > 0;
            }
            if (from.y > 0 == state.contains("half=top")) {
                return true;
            }
            Direction high = way("facing=");
            boolean back = from.dot(high.step()) > 0, beside = from.dot((state.contains("_left") ? high.getCounterClockWise() : high.getClockWise()).step()) > 0;
            return state.contains("outer") ? back && beside : state.contains("inner") ? back || beside : back;
        }

        private Direction way(String word) {
            return Stream.of(Direction.values()).filter(way -> state.contains(word + way.getSerializedName())).findFirst().orElseThrow();
        }
    }

    private static List<Shape> shapes() {
        List<Shape> out = new ArrayList<>();
        for (String block : List.of("dark_iron", "dark_iron_slab", "dark_iron_upright_slab", "dark_iron_stairs")) {
            JsonObject variants = json("neutron:" + block, "blockstates").getAsJsonObject("variants");
            variants.keySet().forEach(state -> out.add(new Shape(state, shape(variants.getAsJsonObject(state)))));
        }
        assertEquals(1 + 3 + 5 + 40, out.size());
        return out;
    }

    /** Whether a tile has ink at a pixel, 32 to a side and two deep, as `plate_rims.py` lays the sheet out. */
    private static boolean inked(int tile, int x, int y) {
        int u = 16 * (tile % 9 % 3), v = 16 * (tile % 9 / 3);
        if (tile < Rims.CORNERS) {
            return switch (tile / 9) {
                case Rims.UP -> x >= u && x < u + 16 && y >= v && y < v + 2;
                case Rims.RIGHT -> x >= u - 2 && x < u && y >= v && y < v + 16;
                case Rims.DOWN -> x >= u && x < u + 16 && y >= v - 2 && y < v;
                default -> x >= u && x < u + 2 && y >= v && y < v + 16;
            };
        }
        if (tile < Rims.WHOLE) {
            int quarter = tile / 9 - 4;
            return (quarter % 3 == 0 ? x >= u && x < u + 2 : x >= u - 2 && x < u) && (quarter < 2 ? y >= v && y < v + 2 : y >= v - 2 && y < v);
        }
        int half = tile < Rims.SLANTS ? -1 : (tile - Rims.HALVES) / 15, mask = tile < Rims.SLANTS ? tile - Rims.WHOLE + 1 : (tile - Rims.HALVES) % 15 + 1;
        int x0 = half == 1 ? 16 : 0, y0 = half == 2 ? 16 : 0, x1 = half == 3 ? 16 : 32, y1 = half == 0 ? 16 : 32;
        return x >= x0 && x < x1 && y >= y0 && y < y1 && ((mask & 1) != 0 && y < y0 + 2 || (mask & 2) != 0 && x >= x1 - 2 || (mask & 4) != 0 && y >= y1 - 2 || (mask & 8) != 0 && x < x0 + 2);
    }

    /** On what can be seen of each side, there is a rim within two pixels of where the metal ends, and nowhere else. */
    private static int check(Shape mine, Shape[] around) {
        Rims[] rims = new Rims[Rims.AROUND];
        for (int place = 0; place < Rims.AROUND; place++) {
            rims[place] = around[place] == null ? null : around[place].rims();
        }
        Predicate<Vector3f> metal = at -> {
            int x = (int) Math.floor(at.x), y = (int) Math.floor(at.y), z = (int) Math.floor(at.z), place = 13 + x + 9 * y + 3 * z;
            Shape there = x == 0 && y == 0 && z == 0 ? mine : around[place];
            return there != null && there.fills(new Vector3f(at).sub(x, y, z));
        };
        int[][] tiles = mine.rims().tiles(rims);
        int[] spots = {0, 1, 2, 8, 13, 14, 15, 16, 17, 18, 24, 29, 30, 31};
        int inked = 0;
        for (int s = 0; s < tiles.length; s++) {
            Rims.Side side = mine.rims().sides().get(s);
            Vector3f right = PictureModel.right(side.face()).step(), down = PictureModel.down(side.face()).step(), out = side.normal();
            float level = new Vector3f(side.corners().getFirst()).sub(0.5f, 0.5f, 0.5f).dot(out);
            float[][] flat = side.corners().stream().map(c -> Rims.flat(side.face(), c)).toArray(float[][]::new);
            float u0 = 1, v0 = 1, u1 = 0, v1 = 0;
            for (float[] at : flat) {
                u0 = Math.min(u0, at[0]);
                v0 = Math.min(v0, at[1]);
                u1 = Math.max(u1, at[0]);
                v1 = Math.max(v1, at[1]);
            }
            boolean[][] seen = new boolean[4][4];   // quarters of the plane, those around the side included
            for (int u = 0; u < 4; u++) {
                for (int v = 0; v < 4; v++) {
                    Vector3f at = new Vector3f(0.5f, 0.5f, 0.5f).add(new Vector3f(right).mul(0.5f * u - 0.75f)).add(new Vector3f(down).mul(0.5f * v - 0.75f));
                    seen[u][v] = metal.test(new Vector3f(out).mul(level - 0.01f).add(at)) && !metal.test(new Vector3f(out).mul(level + 0.01f).add(at));
                }
            }
            for (int x : spots) {
                for (int y : spots) {
                    if (x < 32 * u0 || x >= 32 * u1 || y < 32 * v0 || y >= 32 * v1 || !seen[x / 16 + 1][y / 16 + 1]) {
                        continue;
                    }
                    boolean ends = false, drawn = false;
                    for (int near = 0; near < 9; near++) {
                        ends |= !seen[(x + 2 * (near % 3) - 2 + 16) / 16][(y + 2 * (near / 3) - 2 + 16) / 16];
                    }
                    for (int tile : tiles[s]) {
                        drawn |= inked(tile, x, y);
                    }
                    if (ends != drawn) {
                        throw new AssertionError(mine.state() + ", side " + s + " " + side.face() + ", pixel " + x + " " + y + (ends ? " has no rim" : " has a rim") + ", tiles " + Arrays.toString(tiles[s]) + " among "
                            + IntStream.range(0, Rims.AROUND).filter(p -> around[p] != null).mapToObj(p -> (p % 3 - 1) + " " + (p / 9 - 1) + " " + (p / 3 % 3 - 1) + " " + around[p].state()).toList());
                    }
                    inked += drawn ? 1 : 0;
                }
            }
        }
        return inked;
    }

    /** The game's stairs leave out sides that lie buried in them. */
    @Test
    void everyShapeBesideEveryOtherHasARimWhereItsMetalEnds() {
        List<Shape> shapes = shapes();
        int inked = 0;
        for (Shape mine : shapes) {
            inked += check(mine, new Shape[Rims.AROUND]);
            for (Shape other : shapes) {
                for (int place = 0; place < Rims.AROUND; place++) {
                    if (place != Rims.SELF) {
                        Shape[] around = new Shape[Rims.AROUND];
                        around[place] = other;
                        inked += check(mine, around);
                    }
                }
            }
        }
        assertTrue(inked > 1_000_000, "pixels of rims: " + inked);
    }

    @Test
    void anyHeapOfShapesHasARimWhereItsMetalEnds() {
        List<Shape> shapes = shapes();
        Random random = new Random(1);
        for (int round = 0; round < 20_000; round++) {
            Shape[] around = new Shape[Rims.AROUND];
            for (int place = 0; place < Rims.AROUND; place++) {
                around[place] = place == Rims.SELF || random.nextInt(3) == 0 ? null : random.nextInt(3) == 0 ? shapes.getFirst() : shapes.get(random.nextInt(shapes.size()));
            }
            check(shapes.get(random.nextInt(shapes.size())), around);
        }
    }

    /** Three stairs in a row: the tread ends at the riser, and runs on to both sides. */
    @Test
    void aTreadHasARimAlongTheFootOfTheRiser() {
        Shape stairs = shapes().stream().filter(one -> one.state().equals("facing=east,half=bottom,shape=straight")).findFirst().orElseThrow();
        Shape[] around = new Shape[Rims.AROUND];
        around[Rims.SELF - 3] = around[Rims.SELF + 3] = stairs;
        check(stairs, around);
        int[][] tiles = stairs.rims().tiles(Arrays.stream(around).map(one -> one == null ? null : one.rims()).toArray(Rims[]::new));
        int tread = IntStream.range(0, tiles.length).filter(s -> stairs.rims().sides().get(s).face() == Direction.UP && stairs.rims().sides().get(s).corners().getFirst().y == 0.5f).findFirst().orElseThrow();
        for (int y = 2; y < 30; y++) {
            int row = y;
            assertTrue(Arrays.stream(tiles[tread]).anyMatch(tile -> inked(tile, 14, row)) && Arrays.stream(tiles[tread]).anyMatch(tile -> inked(tile, 15, row)), "row " + y);
        }
    }

    @Test
    void aPictureLiesOnSixSlopesOfEightBlocks() {
        float lean = (float) Math.sqrt(0.5);
        assertEquals(8, PictureModel.steps(8, 0));
        assertEquals(6, PictureModel.steps(8, lean));
        assertEquals(11, PictureModel.steps(16, lean));
    }
}
