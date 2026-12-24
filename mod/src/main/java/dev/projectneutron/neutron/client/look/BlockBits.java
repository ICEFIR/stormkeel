package dev.projectneutron.neutron.client.look;

/**
 * Which half blocks of a box are solid, one bit for each, in the order the shadow step reads them on the graphics card: 2 x 4 x 4
 * half blocks in one number, and above them one byte for 4 x 4 x 4 whole blocks that says whether anything at all is in there.
 */
final class BlockBits {
    /** Whole blocks along each side of what one byte of {@link #coarse} covers; the box is made of such pieces. */
    static final int PIECE = 4;

    /** The size in blocks, rounded up to whole pieces. */
    final int wide;
    final int high;
    final int deep;
    /** One number is one block wide, two high and two deep; first along x, then y, then z. */
    final int[] cells;
    final byte[] coarse;

    BlockBits(int wide, int high, int deep) {
        this.wide = whole(wide);
        this.high = whole(high);
        this.deep = whole(deep);
        cells = new int[Math.multiplyExact(this.wide * (this.high / 2), this.deep / 2)];
        coarse = new byte[this.wide / PIECE * (this.high / PIECE) * (this.deep / PIECE)];
    }

    private static int whole(int blocks) {
        return Math.max(1, Math.ceilDiv(blocks, PIECE)) * PIECE;
    }

    /**
     * Sets the eight half blocks of one block; a place outside the box is ignored.
     *
     * @param halves bit x + 2y + 4z for the half block at x, y, z, each 0 or 1
     * @return whether anything changed
     */
    boolean set(int x, int y, int z, int halves) {
        if (x < 0 || y < 0 || z < 0 || x >= wide || y >= high || z >= deep) {
            return false;
        }
        int at = x + wide * (y / 2 + high / 2 * (z / 2)), shift = 4 * (y & 1) + 16 * (z & 1);
        // Two bits along x, four rows of them upwards, four layers of those: a block has the lower or upper two of each.
        int bits = (halves & 3 | (halves >> 2 & 3) << 2 | (halves >> 4 & 3) << 8 | (halves >> 6 & 3) << 10) << shift;
        int now = cells[at] & ~(0xF0F << shift) | bits;
        if (now == cells[at]) {
            return false;
        }
        cells[at] = now;
        int px = x / PIECE, py = y / PIECE, pz = z / PIECE;
        coarse[px + wide / PIECE * (py + high / PIECE * pz)] = (byte) (bits != 0 || any(px * PIECE, py * PIECE, pz * PIECE) ? 1 : 0);
        return true;
    }

    /** Whether a half block is solid; outside of the box none is. */
    boolean solid(int x, int y, int z) {
        return x >= 0 && y >= 0 && z >= 0 && x < 2 * wide && y < 2 * high && z < 2 * deep && (cells[(x >> 1) + wide * ((y >> 2) + high / 2 * (z >> 2))] >>> (x & 1) + 2 * (y & 3) + 8 * (z & 3) & 1) != 0;
    }

    private boolean any(int x, int y, int z) {
        for (int k = z / 2; k < z / 2 + PIECE / 2; k++) {
            for (int j = y / 2; j < y / 2 + PIECE / 2; j++) {
                for (int i = x; i < x + PIECE; i++) {
                    if (cells[i + wide * (j + high / 2 * k)] != 0) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}
