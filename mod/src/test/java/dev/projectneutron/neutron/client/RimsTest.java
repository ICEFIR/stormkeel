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
            model = model.has("base") ? model.getAsJsonObject("base") : model.has("shape") ? model.getAsJsonObject("shape") : json(model.get("parent").getAsString(), "models");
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

    /** Which eighths of its space stairs fill, from the words of their state alone. */
    private static boolean stairsFill(String state, Vector3f at) {
        if (at.x < 0 || at.y < 0 || at.z < 0 || at.x > 1 || at.y > 1 || at.z > 1) {
            return false;
        }
        if (at.y > 0.5f == state.contains("half=top")) {
            return true;
        }
        Direction high = Stream.of(Direction.values()).filter(way -> state.contains("facing=" + way.getSerializedName())).findFirst().orElseThrow();
        Direction side = state.contains("_left") ? high.getCounterClockWise() : high.getClockWise();
        Vector3f from = new Vector3f(at).sub(0.5f, 0.5f, 0.5f);
        boolean back = from.dot(high.step()) > 0, beside = from.dot(side.step()) > 0;
        return state.contains("outer") ? back && beside : state.contains("inner") ? back || beside : back;
    }

    /** The game's stairs leave out sides that lie buried in them. Every turn of them, all round full and half plates: an edge stays open only where metal lies under it and none before it. */
    @Test
    void stairsCloseTheEdgesTheyStandBefore() {
        JsonObject variants = json("neutron:dark_iron_stairs", "blockstates").getAsJsonObject("variants");
        assertEquals(40, variants.size());
        float[][] halves = {{0.25f, -1, 0}, {0.75f, -1, 1}, {2, 0.25f, 2}, {2, 0.75f, 5}, {0.25f, 2, 6}, {0.75f, 2, 7}, {-1, 0.25f, 0}, {-1, 0.75f, 3}};   // by edge: across, down, and the place of the tile
        int closed = 0, open = 0;
        for (String state : variants.keySet()) {
            Rims stairs = shape(variants.getAsJsonObject(state));
            for (Rims mine : List.of(CUBE, LOWER, UPPER)) {
                for (Direction face : mine == CUBE ? Direction.values() : new Direction[] {mine == LOWER ? Direction.UP : Direction.DOWN}) {
                    Vector3f right = PictureModel.right(face).step(), down = PictureModel.down(face).step(), out = face.step();
                    for (int place = 0; place < Rims.AROUND; place++) {
                        int x = place % 3 - 1, y = place / 9 - 1, z = place / 3 % 3 - 1;
                        if (place == Rims.SELF) {
                            continue;
                        }
                        List<Integer> lines = new ArrayList<>();
                        int[] ended = new int[4];
                        for (int i = 0; i < 8; i++) {
                            float u = Math.clamp(halves[i][0], -0.02f, 1.02f), v = Math.clamp(halves[i][1], -0.02f, 1.02f);
                            Vector3f at = new Vector3f(0.5f, 0.5f, 0.5f).add(new Vector3f(right).mul(u - 0.5f)).add(new Vector3f(down).mul(v - 0.5f)).add(new Vector3f(out).mul(mine == CUBE ? 0.5f : 0)).sub(x, y, z);
                            boolean runs = stairsFill(state, new Vector3f(out).mul(-0.01f).add(at)) && !stairsFill(state, new Vector3f(out).mul(0.01f).add(at));
                            if (!runs) {
                                lines.add(9 * (i / 2) + (int) halves[i][2]);
                                ended[i / 2]++;
                            }
                            closed += runs ? 0 : 1;
                            open += runs ? 1 : 0;
                        }
                        int[] want = Arrays.stream(ended).anyMatch(n -> n == 1) ? lines.stream().mapToInt(n -> n).toArray() : new int[] {whole(IntStream.range(0, 4).filter(e -> ended[e] == 2).toArray())};
                        assertArrayEquals(want, Arrays.stream(tiles(mine, face, x, y, z, stairs)).sorted().toArray(), state + " at " + x + " " + y + " " + z + " of " + face + (mine == CUBE ? " of a block" : " of a half"));
                    }
                }
            }
        }
        assertTrue(open > 1000 && closed > open, open + " open, " + closed + " closed");
    }

    @Test
    void aPictureLiesOnSixSlopesOfEightBlocks() {
        float lean = (float) Math.sqrt(0.5);
        assertEquals(8, PictureModel.steps(8, 0));
        assertEquals(6, PictureModel.steps(8, lean));
        assertEquals(11, PictureModel.steps(16, lean));
    }
}
