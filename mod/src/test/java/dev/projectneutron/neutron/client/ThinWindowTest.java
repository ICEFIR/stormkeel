package dev.projectneutron.neutron.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.NeutronMod;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PipeBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.Test;

class ThinWindowTest {
    private static final BlockPos CORNER = new BlockPos(20, 60, -7);

    /** Panes and stones that stand nowhere; it refuses to look further than one block from the one that is drawn. */
    private static final class Scene {
        final Map<BlockPos, BlockState> blocks = new HashMap<>();

        ThinWindow at(BlockPos pos) {
            return new ThinWindow(at -> {
                assertTrue(Math.max(Math.abs(at.getX() - pos.getX()), Math.max(Math.abs(at.getY() - pos.getY()), Math.abs(at.getZ() - pos.getZ()))) <= 1, "looked too far away");
                return blocks.getOrDefault(at, Blocks.AIR.defaultBlockState());
            }, pos);
        }

        /** Panes and stones at some places, each pane with an arm towards every neighbour, as the game sets them. */
        static Scene of(Set<BlockPos> panes, Set<BlockPos> stones) {
            Scene scene = new Scene();
            BlockState pane = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "faeglass_pane")).defaultBlockState();
            stones.forEach(pos -> scene.blocks.put(pos, Blocks.STONE.defaultBlockState()));
            for (BlockPos pos : panes) {
                BlockState state = pane;
                for (Direction way : Direction.Plane.HORIZONTAL) {
                    state = state.setValue(PipeBlock.PROPERTY_BY_DIRECTION.get(way), panes.contains(pos.relative(way)) || stones.contains(pos.relative(way)));
                }
                scene.blocks.put(pos, state);
            }
            return scene;
        }
    }

    /** Which strip shows each pixel of one side of a pane; two on one pixel are a fault. */
    private static ThinWindow.Strip[][] shown(ThinWindow window, Direction face, Supplier<String> what) {
        ThinWindow.Strip[][] out = new ThinWindow.Strip[16][16];
        for (ThinWindow.Strip s : window.strips()) {
            assertTrue(s.column() >= 0 && s.column() + s.right() - s.left() <= 16 && (!s.whole() || s.column() == s.left()), s::toString);
            for (int y = s.top(); s.face() == face && y < s.bottom(); y++) {
                for (int x = s.left(); x < s.right(); x++) {
                    assertNull(out[y][x], () -> "two strips on one place of side " + face + ", " + what.get());
                    out[y][x] = s;
                }
            }
        }
        return out;
    }

    /** How far a pixel of the tile lies from its edge, up to `EDGE`; as `_edge` of the generator has it. */
    private static int depth(ThinWindow.Strip s, int x, int y) {
        int joined = s.joined(), tx = s.column() + x - s.left(), out = ThinWindow.EDGE;
        int[] far = {y, 15 - tx, 15 - y, tx};
        int[][] corners = {{0, 1, JoinedBlocks.UP_RIGHT}, {2, 1, JoinedBlocks.DOWN_RIGHT}, {2, 3, JoinedBlocks.DOWN_LEFT}, {0, 3, JoinedBlocks.UP_LEFT}};
        for (int i = 0; i < 4; i++) {
            out = (joined >> i & 1) == 0 ? Math.min(out, far[i]) : out;
        }
        for (int[] c : corners) {
            boolean between = (joined >> c[0] & 1) != 0 && (joined >> c[1] & 1) != 0;
            assertTrue(between || (joined & c[2]) == 0, () -> "no tile has a corner without its sides: " + joined);
            out = between && (joined & c[2]) == 0 ? Math.min(out, Math.max(far[c[0]], far[c[1]])) : out;
        }
        return out;
    }

    private static Set<BlockPos> some(Random random, List<BlockPos> cells, int share) {
        Set<BlockPos> out = new HashSet<>();
        cells.forEach(pos -> {
            if (random.nextInt(100) < share) {
                out.add(pos);
            }
        });
        return out;
    }

    /** In a straight wall of any outline, every pixel is as far from an edge as from the nearest place without glass. */
    @Test
    void theEdgeRunsJustWhereAStraightWindowEnds() {
        Random random = new Random(7);
        for (int i = 0; i < 1500; i++) {
            Direction right = Direction.from2DDataValue(random.nextInt(4));
            List<BlockPos> cells = IntStream.range(0, 12).mapToObj(n -> CORNER.relative(right, n % 4).above(n / 4)).toList();
            Set<BlockPos> panes = some(random, cells, 70), stones = some(random, cells, 15);
            stones.removeAll(panes);
            Scene scene = Scene.of(panes, stones);
            boolean[][] glass = new boolean[3 * 16 + 6][4 * 16 + 6];   // rows from the bottom, with a rim of nothing
            for (int n = 0; n < 12; n++) {
                BlockPos pos = cells.get(n);
                boolean on = panes.contains(pos), before = on && scene.at(pos).arm(right.getOpposite()), after = on && scene.at(pos).arm(right);
                for (int x = 0; on && x < 16; x++) {
                    for (int y = 0; y < 16 && (x < 7 ? before : x < 9 ? before || after : after); y++) {
                        glass[3 + 16 * (n / 4) + y][3 + 16 * (n % 4) + x] = true;
                    }
                }
            }
            for (int n = 0; n < 12; n++) {
                BlockPos pos = cells.get(n);
                for (Direction face : panes.contains(pos) ? List.of(right.getClockWise(), right.getCounterClockWise()) : List.<Direction>of()) {
                    int cell = n;
                    Supplier<String> what = () -> "at " + cell + " of panes " + panes + " and stones " + stones + ", to the " + right;
                    ThinWindow.Strip[][] shown = shown(scene.at(pos), face, what);
                    boolean mirrored = JoinedBlocks.Joined.right(face) != right;
                    for (int y = 0; y < 16; y++) {
                        for (int x = 0; x < 16; x++) {
                            int gx = 3 + 16 * (n % 4) + (mirrored ? 15 - x : x), gy = 3 + 16 * (n / 4) + 15 - y, near = ThinWindow.EDGE;
                            assertEquals(glass[gy][gx], shown[y][x] != null, what);
                            if (shown[y][x] == null) {
                                continue;
                            }
                            for (int dy = -3; dy <= 3; dy++) {
                                for (int dx = -3; dx <= 3; dx++) {
                                    near = glass[gy + dy][gx + dx] ? near : Math.min(near, Math.max(Math.abs(dx), Math.abs(dy)) - 1);
                                }
                            }
                            assertEquals(near, depth(shown[y][x], x, y), what);
                        }
                    }
                }
            }
        }
    }

    /** Whatever arms meet, each side of the glass is covered once, inner corners included, and no strip asks for a tile that does not exist. */
    @Test
    void everyArmHasItsGlassOnce() {
        Random random = new Random(8);
        for (int i = 0; i < 3000; i++) {
            List<BlockPos> cells = BlockPos.betweenClosedStream(CORNER, CORNER.offset(2, 1, 2)).map(BlockPos::immutable).toList();
            Set<BlockPos> panes = some(random, cells, 20 + random.nextInt(70)), stones = some(random, cells, 15);
            stones.removeAll(panes);
            Scene scene = Scene.of(panes, stones);
            for (BlockPos pos : panes) {
                ThinWindow window = scene.at(pos);
                for (Direction face : Direction.Plane.HORIZONTAL) {
                    Direction right = JoinedBlocks.Joined.right(face);
                    ThinWindow.Strip[][] shown = shown(window, face, () -> panes + " and " + stones);
                    boolean before = window.arm(right.getOpposite()), after = window.arm(right), middle = before && after || !window.arm(face) && (before || after);
                    for (int x = 0; x < 16; x++) {
                        boolean wanted = x < 7 ? before : x < 9 ? middle : after;
                        for (int y = 0; y < 16; y++) {
                            assertEquals(wanted, shown[y][x] != null, () -> "side " + face + " of " + pos + " in " + panes + " and " + stones);
                            assertTrue(!wanted || depth(shown[y][x], x, y) >= 0);
                        }
                    }
                }
                for (Direction height : Direction.Plane.VERTICAL) {
                    int[] seen = new int[256];
                    window.caps(height).forEach(cap -> {
                        for (int z = cap.z0(); z < cap.z1(); z++) {
                            for (int x = cap.x0(); x < cap.x1(); x++) {
                                seen[16 * z + x]++;
                            }
                        }
                    });
                    assertTrue(Arrays.stream(seen).allMatch(n -> n <= 1), "two narrow sides on one place");
                }
            }
        }
    }

    /** Where a higher window crosses a lower one, the edge of the lower one runs through without a gap. */
    @Test
    void anEdgeRunsThroughACrossing() {
        Set<BlockPos> panes = Set.of(CORNER, CORNER.east(), CORNER.west(), CORNER.north(), CORNER.south(), CORNER.above(), CORNER.north().above(), CORNER.south().above());
        ThinWindow window = Scene.of(panes, Set.of()).at(CORNER);
        for (Direction face : List.of(Direction.NORTH, Direction.SOUTH)) {
            ThinWindow.Strip[][] shown = shown(window, face, () -> "the crossing");
            for (int x = 0; x < 16; x++) {
                assertEquals(0, depth(shown[0][x], x, 0), "no edge at " + x);
            }
        }
        assertTrue(window.caps(Direction.UP).contains(new ThinWindow.Cap(7, 7, 9, 9)));
        assertEquals(ThinWindow.EDGE, depth(shown(window, Direction.EAST, () -> "the higher one")[0][8], 8, 0));
    }

    /** Five panes as in the Fae Queen's stern: a corner that steps back and goes on. Round it there is no line, and above and below there is one. */
    @Test
    void aSteppedPaneIsOneWindow() {
        Set<BlockPos> panes = Set.of(CORNER.west(), CORNER, CORNER.north(), CORNER.north().east(), CORNER.north().east(2));
        Scene scene = Scene.of(panes, Set.of());
        for (BlockPos pos : List.of(CORNER, CORNER.north())) {
            for (ThinWindow.Strip s : scene.at(pos).strips()) {
                for (int y = s.top(); y < s.bottom(); y++) {
                    for (int x = s.left(); x < s.right(); x++) {
                        assertEquals(Math.min(ThinWindow.EDGE, Math.min(y, 15 - y)), depth(s, x, y), () -> "a line down the corner at " + pos + ", " + s);
                    }
                }
            }
        }
        assertTrue(scene.at(CORNER.west()).ends(Direction.WEST) && scene.at(CORNER.north().east(2)).ends(Direction.EAST));
    }
}
