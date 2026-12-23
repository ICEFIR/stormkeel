package dev.projectneutron.neutron.client.module;

import dev.projectneutron.neutron.client.module.WingPattern.Stuff;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

/** The faces of a pattern of half blocks, ready to draw at any turn. Whole block textures lie over them: two by two cells show one tile. */
final class WingMesh {
    /** Four corners, counterclockwise as seen from outside, each with x, y, z in blocks and u, v within one tile. */
    record Face(Stuff stuff, Vector3f normal, float[] corners) {}

    /** Those of one texture together. */
    final List<Face> faces;

    private WingMesh(List<Face> faces) {
        this.faces = faces.stream().sorted(Comparator.comparing(Face::stuff)).toList();
    }

    /** `x`, `y`, `z`: where the lower corner of cell 0, 0, 0 lies, in blocks. */
    static WingMesh of(Map<BlockPos, Stuff> cells, float x, float y, float z) {
        List<Face> out = new ArrayList<>();
        for (Direction side : Direction.values()) {
            Direction across = side.getAxis() == Direction.Axis.X ? Direction.SOUTH : Direction.EAST, along = side.getAxis() == Direction.Axis.Y ? Direction.SOUTH : Direction.UP;
            Set<BlockPos> tiles = new TreeSet<>();
            cells.keySet().forEach(at -> tiles.add(at.relative(across, -odd(at, across)).relative(along, -odd(at, along))));
            for (BlockPos tile : tiles) {
                Stuff[] seen = new Stuff[4];
                for (int i = 0; i < 4; i++) {
                    seen[i] = seen(cells, tile.relative(across, i % 2).relative(along, i / 2), side);
                }
                if (seen[0] != null && seen[0] == seen[1] && seen[0] == seen[2] && seen[0] == seen[3]) {
                    out.add(face(seen[0], tile, side, across, along, 2, 2, x, y, z));
                    continue;
                }
                for (int row = 0; row < 2; row++) {
                    BlockPos at = tile.relative(along, row);
                    boolean joined = seen[2 * row] != null && seen[2 * row] == seen[2 * row + 1];
                    for (int i = 0; i < (joined ? 1 : 2); i++) {
                        if (seen[2 * row + i] != null) {
                            out.add(face(seen[2 * row + i], at.relative(across, i), side, across, along, joined ? 2 : 1, 1, x, y, z));
                        }
                    }
                }
            }
        }
        return new WingMesh(out);
    }

    /** With an eight-sided roll of gold along x, as at a hinge. */
    WingMesh roll(float from, float to, float radius) {
        List<Face> out = new ArrayList<>(faces);
        float half = radius * (float) Math.tan(Math.PI / 8);
        float[][] ring = {{radius, -half}, {radius, half}, {half, radius}, {-half, radius}, {-radius, half}, {-radius, -half}, {-half, -radius}, {half, -radius}};
        for (int i = 0; i < 8; i++) {
            float[] a = ring[i], b = ring[(i + 1) % 8];
            out.add(new Face(Stuff.GOLD, new Vector3f(0, a[0] + b[0], a[1] + b[1]).normalize(), new float[] {
                from, b[0], b[1], 0, 2 * half, to, b[0], b[1], to - from, 2 * half, to, a[0], a[1], to - from, 0, from, a[0], a[1], 0, 0}));
        }
        for (float x : new float[] {from, to}) {
            for (int[] part : new int[][] {{0, 1, 2, 3}, {0, 3, 4, 7}, {4, 5, 6, 7}}) {
                float[] corners = new float[20];
                for (int i = 0; i < 4; i++) {
                    float[] c = ring[part[x == to ? i : 3 - i]];
                    System.arraycopy(new float[] {x, c[0], c[1], c[0] + 0.5f, c[1] + 0.5f}, 0, corners, 5 * i, 5);
                }
                out.add(new Face(Stuff.GOLD, new Vector3f(x == to ? 1 : -1, 0, 0), corners));
            }
        }
        return new WingMesh(out);
    }

    /** With one flat piece that looks along z. */
    WingMesh plate(Stuff stuff, float x0, float y0, float x1, float y1, float z) {
        List<Face> out = new ArrayList<>(faces);
        out.add(new Face(stuff, new Vector3f(0, 0, 1), new float[] {x0, y0, z, 0, 1, x1, y0, z, 1, 1, x1, y1, z, 1, 0, x0, y1, z, 0, 0}));
        return new WingMesh(out);
    }

    private static int odd(BlockPos at, Direction way) {
        return Math.floorMod(at.get(way.getAxis()), 2);
    }

    private static @Nullable Stuff seen(Map<BlockPos, Stuff> cells, BlockPos at, Direction side) {
        return cells.containsKey(at.relative(side)) ? null : cells.get(at);
    }

    private static Face face(Stuff stuff, BlockPos at, Direction side, Direction across, Direction along, int wide, int high, float x, float y, float z) {
        boolean front = side.getNormal().equals(across.getNormal().cross(along.getNormal()));   // else its corners run the other way round
        float out = side.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 0.5f : 0;
        float[] corners = new float[20];
        for (int i = 0; i < 4; i++) {
            int corner = front ? i : 3 - i;
            float a = corner == 1 || corner == 2 ? wide / 2f : 0, b = corner >= 2 ? high / 2f : 0;
            corners[5 * i] = x + at.getX() / 2f + across.getStepX() * a + along.getStepX() * b + Math.abs(side.getStepX()) * out;
            corners[5 * i + 1] = y + at.getY() / 2f + across.getStepY() * a + along.getStepY() * b + Math.abs(side.getStepY()) * out;
            corners[5 * i + 2] = z + at.getZ() / 2f + across.getStepZ() * a + along.getStepZ() * b + Math.abs(side.getStepZ()) * out;
            corners[5 * i + 3] = odd(at, across) / 2f + a;
            corners[5 * i + 4] = 1 - odd(at, along) / 2f - b;
        }
        return new Face(stuff, side.step(), corners);
    }
}
