package dev.projectneutron.neutron.client.module;

import dev.projectneutron.neutron.module.WingShape;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;

/** What a Fiorwing is made of, in cells of half a block. Each side of a cell that nothing covers is drawn. */
final class WingPattern {
    enum Stuff { GOLD, WHITE, DARK, RIB, PANE, PALE }

    static final int DEEP = 8, HALF = 5;   // of the drum, in cells
    private static final int CUT = 2;      // cells gone at each corner of the drum, in steps

    private WingPattern() {}

    /**
     * A blade: x across the hinge, y along the rows from where the first begins, z out of the lit side from the back, 0 to 2. Gold rim
     * and white frame around a pane that lies one cell deep (one walks level with the frame, also over the pane), white flanks, dark back, and two shoes that reach down to the hinge.
     */
    static Map<BlockPos, Stuff> blade(int rows, boolean tip) {
        Map<BlockPos, Stuff> out = new HashMap<>();
        int length = 2 * (rows + (tip ? 1 : 0));
        for (int y = 0; y < length; y++) {
            int half = (int) (2 * WingShape.half(y / 2 + 1));
            boolean foot = y == 0, cap = tip && y == length - 1;
            for (int x = -half; x < half; x++) {
                int side = Math.min(x + half, half - 1 - x);
                boolean rim = side == 0 || foot || cap, frame = side == 1 || y == 1 || y == 2 || tip && y == length - 2;
                if (rim || frame) {
                    out.put(new BlockPos(x, y, 2), rim ? Stuff.GOLD : Stuff.WHITE);
                }
                out.put(new BlockPos(x, y, 1), foot || cap ? Stuff.GOLD : rim || frame ? Stuff.WHITE : y == 4 && side >= 3 ? Stuff.PALE : Stuff.PANE);
                out.put(new BlockPos(x, y, 0), foot || cap ? Stuff.GOLD : side == 0 ? Stuff.WHITE : y % 8 >= 6 ? Stuff.RIB : Stuff.DARK);
            }
        }
        for (int x : new int[] {-5, -4, 3, 4}) {
            out.put(new BlockPos(x, -1, 2), Stuff.GOLD);
        }
        return out;
    }

    /** The drum: x across, y up, z out from the hull. White face with its window, two gold rings, white sides under a sunken dark roof. */
    static Map<BlockPos, Stuff> drum() {
        Map<BlockPos, Stuff> out = new HashMap<>();
        for (int z = 0; z < DEEP; z++) {
            int from = DEEP - 1 - z;   // the face
            boolean ring = from == 1 || from == DEEP - 2, inset = from == 2 || from == DEEP - 1;
            int rim = inset || from == 0 ? 1 : 0;
            for (int x = -HALF; x < HALF; x++) {
                for (int y = -HALF; y < HALF; y++) {
                    if (!within(x, y, rim)) {
                        continue;
                    }
                    int side = Math.min(x + HALF, HALF - 1 - x), level = Math.min(y + HALF, HALF - 1 - y);
                    boolean edge = false;
                    for (int i = -1; i <= 1; i++) {
                        for (int k = -1; k <= 1; k++) {
                            edge |= !within(x + i, y + k, rim);
                        }
                    }
                    if (from == 0) {
                        out.put(new BlockPos(x, y, z), edge ? Stuff.WHITE : Stuff.PANE);
                    } else if (ring) {
                        out.put(new BlockPos(x, y, z), edge ? Stuff.GOLD : Stuff.DARK);
                    } else if (inset) {
                        out.put(new BlockPos(x, y, z), Stuff.DARK);
                    } else if (level > 0) {
                        out.put(new BlockPos(x, y, z), side == 0 || edge && level > 1 ? Stuff.WHITE : Stuff.DARK);
                    }
                }
            }
        }
        necks(out);
        return out;
    }

    /** The two posts that carry the blades. */
    private static void necks(Map<BlockPos, Stuff> cells) {
        for (BlockPos at : BlockPos.betweenClosed(-1, HALF, 4, 0, HALF + 1, 5)) {
            cells.put(at.immutable(), Stuff.DARK);
            cells.put(new BlockPos(at.getX(), -1 - at.getY(), at.getZ()), Stuff.DARK);
        }
    }

    private static boolean within(int x, int y, int rim) {
        int side = Math.min(x + HALF, HALF - 1 - x) - rim, level = Math.min(y + HALF, HALF - 1 - y) - rim;
        return side >= 0 && level >= 0 && side + level >= CUT;
    }
}
