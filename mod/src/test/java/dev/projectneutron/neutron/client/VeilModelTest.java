package dev.projectneutron.neutron.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.block.VeilSteps;
import dev.projectneutron.neutron.block.VeilSteps.Piece;
import dev.projectneutron.neutron.client.VeilModel.Face;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

/** A band of glass round a bridge, one block high between floor and roof: closed from outside, and nothing of it to see from within. */
class VeilModelTest {
    private static final int WIDE = 14;

    /** A room whose four corners go in steps, `run` blocks along for each `rise` back. */
    private static Predicate<BlockPos> room(int steps, int run, int rise) {
        return p -> {
            int x = Math.min(p.getX(), WIDE - 1 - p.getX()), z = Math.min(p.getZ(), WIDE - 1 - p.getZ());
            return x >= 0 && z >= 0 && x / run + z / rise >= steps;
        };
    }

    private static Map<BlockPos, Piece> band(Predicate<BlockPos> room, boolean roof) {
        Map<BlockPos, Piece> blocks = new HashMap<>();
        for (BlockPos p : BlockPos.betweenClosed(-1, 0, -1, WIDE, 0, WIDE)) {
            Set<Direction> outer = EnumSet.noneOf(Direction.class);
            Direction.Plane.HORIZONTAL.stream().filter(side -> !room.test(p.relative(side))).forEach(outer::add);
            if (room.test(p) && !outer.isEmpty()) {
                blocks.put(p.immutable(), Piece.glass(outer));
            }
            if (roof) {
                blocks.put(p.above(), Piece.HULL);
                blocks.put(p.below(), Piece.HULL);
            }
        }
        return blocks;
    }

    private static List<Face> faces(Map<BlockPos, Piece> blocks) {
        List<Face> faces = new ArrayList<>();
        blocks.forEach((pos, piece) -> {
            VeilSteps.Look look = new VeilSteps(p -> blocks.getOrDefault(p, Piece.AIR), pos).look();
            List<Face> own = new ArrayList<>();
            look.sides().forEach(side -> own.add(VeilModel.flat(side)));
            look.slants().forEach(slant -> own.addAll(VeilModel.across(slant)));
            own.forEach(face -> faces.add(new Face(face.corners().stream().map(c -> new Vector3f(c).add(pos.getX(), pos.getY(), pos.getZ())).toList(), face.out())));
        });
        return faces;
    }

    /** Whether a look, level with the band, meets the front of a blue face between two places. */
    private static boolean blue(List<Face> faces, double x, double z, double toX, double toZ) {
        double dx = toX - x, dz = toZ - z;
        return faces.stream().filter(face -> Math.abs(face.out().y) < 0.5 && dx * face.out().x + dz * face.out().z < 0).anyMatch(face -> {
            double ax = Double.NaN, az = 0, bx = 0, bz = 0;
            for (Vector3f c : face.corners()) {
                if (Double.isNaN(ax)) {
                    ax = c.x;
                    az = c.z;
                } else if (Math.abs(c.x - ax) + Math.abs(c.z - az) > 1e-3) {
                    bx = c.x;
                    bz = c.z;
                }
            }
            double ex = bx - ax, ez = bz - az, by = dx * ez - dz * ex, t = ((ax - x) * ez - (az - z) * ex) / by, s = ((ax - x) * dz - (az - z) * dx) / by;
            return t > 0 && t < 1 && s >= -1e-6 && s <= 1 + 1e-6;
        });
    }

    private static boolean seesBlueFromWithin(Predicate<BlockPos> room, List<Face> faces) {
        for (int x = 0; x < WIDE; x++) {
            for (int z = 0; z < WIDE; z++) {
                for (int turn = 0; turn < 240 && room.test(new BlockPos(x, 0, z)); turn++) {
                    double way = Math.PI * (turn + 0.37) / 120;
                    if (blue(faces, x + 0.47, z + 0.53, x + 0.47 + 60 * Math.cos(way), z + 0.53 + 60 * Math.sin(way))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static Predicate<BlockPos> round(double radius) {
        return p -> Math.hypot(p.getX() + 0.5 - WIDE / 2.0, p.getZ() + 0.5 - WIDE / 2.0) < radius;
    }

    private static final Map<String, Predicate<BlockPos>> ROOMS = new LinkedHashMap<>();

    static {
        for (int[] form : new int[][] {{0, 1, 1}, {1, 1, 1}, {3, 1, 1}, {5, 1, 1}, {1, 2, 1}, {3, 2, 1}, {1, 1, 2}, {3, 1, 2}}) {
            ROOMS.put(form[0] + " steps of " + form[1] + " by " + form[2], room(form[0], form[1], form[2]));
        }
        for (double radius : new double[] {5, 5.5, 6, 6.5, 7}) {   // steps of every length in one room
            ROOMS.put("a round room of " + radius, round(radius));
        }
    }

    @Test
    void fromWithinNothingOfItIsSeen() {
        ROOMS.forEach((name, room) -> assertTrue(!seesBlueFromWithin(room, faces(band(room, true))), name));
    }

    private static void isClosedFromOutside(String name, Predicate<BlockPos> room) {
        List<Face> faces = faces(band(room, true));
        for (int turn = 0; turn < 360; turn++) {
            double way = Math.PI * (turn + 0.29) / 180, x = 7 + 30 * Math.cos(way), z = 7 + 30 * Math.sin(way);
            for (double at = -4; at <= 4; at += 0.63) {   // to a line through the middle of the room, across the look
                assertTrue(blue(faces, x, z, 7 - at * Math.sin(way), 7 + at * Math.cos(way)), "a gap at " + turn + " degrees in " + name);
            }
        }
    }

    @Test
    void fromOutsideItIsClosed() {
        ROOMS.forEach(VeilModelTest::isClosedFromOutside);
    }

    /** Longer steps, and those of two by two, are walls that meet: closed as well, but across the inner corner one sees the other wall. */
    @Test
    void whatIsNoStepStaysSquare() {
        for (int[] form : new int[][] {{1, 3, 1}, {2, 3, 1}, {1, 1, 3}, {2, 1, 3}, {1, 4, 1}, {1, 1, 4}, {1, 2, 2}, {2, 2, 2}}) {
            Predicate<BlockPos> room = room(form[0], form[1], form[2]);
            String name = "steps of " + form[1] + " by " + form[2];
            assertTrue(faces(band(room, true)).stream().allMatch(face -> Math.abs(face.out().x) + Math.abs(face.out().z) < 1.01), name);
            isClosedFromOutside(name, room);
        }
    }

    /** The world is drawn in cubes of sixteen, and the game itself draws only those anew that lie within one block of a change. */
    @Test
    void whateverAChangeAltersIsDrawnAnewAlsoAcrossTheEdgeOfASection() {
        int[] beyond = {0};
        ROOMS.forEach((name, room) -> {
            Map<BlockPos, Piece> before = band(room, false);
            for (BlockPos at : BlockPos.betweenClosed(-1, -1, -1, WIDE, 1, WIDE)) {
                BlockPos changed = at.immutable();
                for (Piece now : new Piece[] {Piece.AIR, Piece.HULL, Piece.glass(Set.of(Direction.NORTH, Direction.WEST))}) {
                    Map<BlockPos, Piece> after = new HashMap<>(before);
                    after.put(changed, now);
                    for (BlockPos piece : before.keySet()) {
                        if (!piece.equals(changed) && !look(before, piece).equals(look(after, piece))) {
                            beyond[0] += isDrawnAnew(after, changed, piece, name);
                        }
                    }
                }
            }
        });
        assertTrue(beyond[0] > 0, "the game alone would have been enough, so nothing was tested");
    }

    private static VeilSteps.Look look(Map<BlockPos, Piece> blocks, BlockPos at) {
        return new VeilSteps(p -> blocks.getOrDefault(p, Piece.AIR), at).look();
    }

    /** With the edges of the sections at every place there can be; how often the game alone would have left the piece as it was. */
    private static int isDrawnAnew(Map<BlockPos, Piece> blocks, BlockPos changed, BlockPos piece, String room) {
        int beyond = 0;
        for (int edge = 0; edge < 48; edge++) {
            BlockPos shift = new BlockPos(edge < 16 ? edge : 7, edge >= 32 ? edge - 32 : 7, edge >= 16 && edge < 32 ? edge - 16 : 7);
            long own = SectionPos.asLong(piece.offset(shift));
            if (BlockPos.betweenClosedStream(changed.offset(shift).offset(-1, -1, -1), changed.offset(shift).offset(1, 1, 1)).anyMatch(at -> SectionPos.asLong(at) == own)) {
                continue;
            }
            Set<Long> again = new HashSet<>();
            VeilSteps.redraw(at -> !blocks.getOrDefault(at.subtract(shift), Piece.AIR).outer().isEmpty(), changed.offset(shift), at -> again.add(SectionPos.asLong(at)));
            assertTrue(again.contains(own), room + ": a change at " + changed + " leaves " + piece + " as it was, sections moved by " + shift);
            beyond++;
        }
        return beyond;
    }

    @Test
    void theNotchGetsALidOnlyWhereItIsOpen() {
        for (int[] form : new int[][] {{3, 1, 1}, {1, 2, 1}, {1, 1, 2}}) {
            lids(room(form[0], form[1], form[2]), 4 * form[0] * form[1] * form[2]);   // one above and one below each block of notch
        }
    }

    private static void lids(Predicate<BlockPos> room, int notches) {
        for (boolean roof : new boolean[] {true, false}) {
            Map<BlockPos, Piece> band = band(room, roof);
            long lids = faces(band).stream().filter(face -> Math.abs(face.out().y) > 0.5).count();
            assertEquals(roof ? 0 : 2 * notches, lids);
            if (!roof) {   // twice as high it still has one lid above and one below
                Map<BlockPos, Piece> high = new HashMap<>(band);
                band.forEach((pos, piece) -> high.put(pos.above(), piece));
                assertEquals(2 * notches, faces(high).stream().filter(face -> Math.abs(face.out().y) > 0.5).count());
            }
        }
    }

    /** Where a long wall meets another at an inner corner there is no step, and both stay as they are. */
    @Test
    void anInnerCornerOfTwoWallsStaysSquare() {
        Map<BlockPos, Piece> blocks = new HashMap<>();
        for (int i = 0; i < 4; i++) {
            blocks.put(new BlockPos(-1 - i, 0, 1), Piece.glass(Set.of(Direction.NORTH)));
            blocks.put(new BlockPos(0, 0, -i), Piece.glass(Set.of(Direction.WEST)));
        }
        assertTrue(faces(blocks).stream().allMatch(face -> Math.abs(face.out().x) + Math.abs(face.out().z) < 1.01));
        assertEquals(8, faces(blocks).size());
    }

    @Test
    void everyFaceShowsAllOfItsOwnPictureAndNothingBeyond() {
        for (Direction f : Direction.Plane.HORIZONTAL) {
            for (Direction g : new Direction[] {f.getClockWise(), f.getCounterClockWise()}) {
                List<Face> all = new ArrayList<>(VeilModel.across(new VeilSteps.Slant(f, g, 1, 1, true, true)));
                all.add(VeilModel.flat(f));
                for (int part = 1; part <= 2; part++) {
                    for (Face face : VeilModel.across(new VeilSteps.Slant(f, g, part, 2, true, true))) {
                        for (int i = 0; i < 4; i++) {
                            assertTrue(face.u(i) >= 0 && face.u(i) <= 1 && face.v(i) >= 0 && face.v(i) <= 1, face.toString());
                        }
                    }
                }
                for (Face face : all) {
                    double[] u = {face.u(0), face.u(1), face.u(2), face.u(3)}, v = {face.v(0), face.v(1), face.v(2), face.v(3)};
                    for (double[] way : new double[][] {u, v}) {
                        assertEquals(0, Arrays.stream(way).min().orElseThrow(), 1e-5, face.toString());
                        assertEquals(1, Arrays.stream(way).max().orElseThrow(), 1e-5, face.toString());
                    }
                }
            }
        }
    }

    @Test
    void everyFaceTurnsItsFrontOutward() {
        for (Predicate<BlockPos> room : ROOMS.values()) {
            for (Face face : faces(band(room, false))) {
                Vector3f a = face.corners().get(0), b = face.corners().get(1), c = face.corners().get(2), d = face.corners().get(3);
                Vector3f way = new Vector3f(c).sub(a).cross(new Vector3f(d).sub(b));   // across both diagonals: a lid may end in a point
                assertTrue(way.dot(face.out()) > 0, face.toString());
            }
        }
    }
}
