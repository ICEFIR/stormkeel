package dev.projectneutron.neutron.module;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

/**
 * What a part of a module has in one space, in 4 by 4 by 4 cells: x counts first, then y, then z. `solid` cells are felt and hit.
 * `claimed` ones are kept free for it: nothing else may be put there, but one can still walk through. `weight`: how many quarters of a
 * block it is to an engine that takes weight and hits from the block's state, while it is solid.
 */
public record Fill(long solid, long claimed, int weight) {
    /** A part that has fewer cells than this in a space has only a corner there: it can do without it. */
    public static final int CORNER = 8;

    /** The game asks for a shape at every change of a block, and along a module the same ones come again and again. */
    private static final Cache<Long, VoxelShape> SHAPES = CacheBuilder.newBuilder().maximumSize(4096).build();

    /** Solid cells with the weight that follows from their number: none for a mere corner. */
    public static Fill of(long cells) {
        int count = Long.bitCount(cells);
        return new Fill(cells, 0, count < CORNER ? 0 : (count + 15) / 16);
    }

    long all() {
        return solid | claimed;
    }

    private static boolean corner(long cells) {
        return Long.bitCount(cells) < CORNER;
    }

    boolean needed() {
        return !corner(solid) || !corner(claimed);
    }

    /**
     * What will do instead where this cannot be had, best first; null means nothing at all. A corner may be missing. Cells that are only
     * still solid until the part goes elsewhere need not become solid again.
     */
    List<@Nullable Fill> lesser() {
        List<@Nullable Fill> out = new ArrayList<>();
        if (solid != 0 && claimed != 0) {
            out.add(new Fill(0, claimed, weight));
            if (corner(claimed)) {
                out.add(new Fill(solid, 0, weight));
            }
        }
        if (!needed()) {
            out.add(null);
        }
        return out;
    }

    /** The same cells, only kept free. */
    Fill claim() {
        return new Fill(0, all(), weight);
    }

    /** These cells, and those of another fill kept free. */
    Fill claiming(Fill then) {
        return new Fill(solid, claimed | then.all(), weight);
    }

    /** Without what it keeps free, or null if nothing is left. */
    @Nullable Fill lapsed() {
        return solid == 0 ? null : claimed == 0 ? this : new Fill(solid, 0, weight);
    }

    private static long turned(long cells, Lie before, Lie now) {
        long out = 0;
        for (int i = 0; i < 64; i++) {
            if ((cells >> i & 1) != 0) {
                Vector3d to = now.from(before, new Vector3d(i % 4 - 1.5, i / 4 % 4 - 1.5, i / 16 - 1.5)).add(1.5, 1.5, 1.5);
                out |= 1L << Math.round(to.x) + 4 * Math.round(to.y) + 16 * Math.round(to.z);
            }
        }
        return out;
    }

    Fill turned(Lie before, Lie now) {
        return before.equals(now) ? this : new Fill(turned(solid, before, now), turned(claimed, before, now), weight);
    }

    /** A ray meets a box also this little beside it, and a click is sent to the server as a float. In blocks, with room to spare. */
    private static final double BORDER = 1e-6;

    /**
     * The one way from a clicked point to the cell that was hit: a point on a side of something solid, seen from the space's lower corner.
     * In the plane of that side it may lie on the border of two cells or on the corner of four. Then it is a solid one that is open to that
     * side, for nobody sees a covered one; if none is, as for a click from inside, any solid one. Of several it is the first, counted from the
     * lower corner. 0 if none is solid.
     */
    static long cell(Vec3 point, Direction side, long solid) {
        int[][] near = new int[3][];
        for (Direction.Axis axis : Direction.Axis.values()) {
            double at = (float) point.get(axis);   // as the server gets it, so that a ghost never finds another cell
            near[axis.ordinal()] = axis == side.getAxis() ? new int[] {index(at - 0.01 * side.getAxisDirection().getStep())} : new int[] {index(at - BORDER), index(at + BORDER)};
        }
        long covered = 0;
        for (int z : near[2]) {
            for (int y : near[1]) {
                for (int x : near[0]) {
                    long cell = bit(x, y, z);
                    if ((solid & cell) == 0) {
                        continue;
                    }
                    if ((solid & bit(x + side.getStepX(), y + side.getStepY(), z + side.getStepZ())) == 0) {
                        return cell;
                    }
                    covered = covered == 0 ? cell : covered;
                }
            }
        }
        return covered;
    }

    /** One cell, or 0 outside the space. */
    private static long bit(int x, int y, int z) {
        return (x | y | z) < 0 || x > 3 || y > 3 || z > 3 ? 0 : 1L << x + 4 * y + 16 * z;
    }

    private static int index(double at) {
        return Math.clamp((int) Math.floor(4 * at), 0, 3);
    }

    static VoxelShape shape(long cells) {
        VoxelShape known = SHAPES.getIfPresent(cells);
        if (known == null) {
            known = cells == -1 ? Shapes.block() : built(cells);
            SHAPES.put(cells, known);
        }
        return known;
    }

    private static VoxelShape built(long cells) {
        VoxelShape out = Shapes.empty();
        for (int y = 0; y < 4; y++) {
            for (int z = 0; z < 4; z++) {
                for (int x = 0; x < 4; x++) {
                    int from = x;
                    while (x < 4 && (cells >> x + 4 * y + 16 * z & 1) != 0) {
                        x++;
                    }
                    if (x > from) {
                        out = Shapes.or(out, Shapes.box(from / 4.0, y / 4.0, z / 4.0, x / 4.0, (y + 1) / 4.0, (z + 1) / 4.0));
                    }
                }
            }
        }
        return out;
    }
}
