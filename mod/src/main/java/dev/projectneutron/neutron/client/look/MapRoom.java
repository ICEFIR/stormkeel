package dev.projectneutron.neutron.client.look;

/** How much the maps of all ships together may take, and how fine the map of one ship can be in what is left. */
final class MapRoom {
    /** Bytes on the graphics card for all maps, and as many beside them in the game's own memory. Eight flagships in half blocks take about 25 million. */
    static final long ALL = 32L << 20;
    /** Sections that drawn parts of all ships may hold beside that, 4 KiB each. */
    static final int PARTS = 4096;
    /** Two cells of a map are so many blocks: at best its cells are half blocks. */
    private static final int[] SCALES = {1, 2, 4, 8};

    private MapRoom() {}

    /** Along one side, in pairs of cells, whole pieces of the coarse level. */
    private static long pairs(int blocks, int scale) {
        return Math.ceilDiv(Math.ceilDiv((long) blocks, scale), BlockBits.PIECE) * BlockBits.PIECE;
    }

    /** What a map takes: four bytes for one pair along x, two along y and z, and one for each piece. */
    static long bytes(int wide, int high, int deep, int scale) {
        long pairs = pairs(wide, scale) * pairs(high, scale) * pairs(deep, scale);
        return pairs + pairs / (BlockBits.PIECE * BlockBits.PIECE * BlockBits.PIECE);
    }

    /**
     * @param widest what the card takes along one side of a texture of three dimensions
     * @return the finest scale that fits, or 0 if none does: then this ship casts no shadow
     */
    static int scale(int wide, int high, int deep, long left, int widest) {
        for (int scale : SCALES) {
            if (Math.max(pairs(wide, scale), Math.max(pairs(high, scale), pairs(deep, scale))) <= widest && bytes(wide, high, deep, scale) <= left) {
                return scale;
            }
        }
        return 0;
    }
}
