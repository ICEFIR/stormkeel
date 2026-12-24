package dev.projectneutron.neutron.client.look;

/** Turns the faces of drawn parts into solid half blocks of one chunk section, as those have no blocks a shadow could be read from. */
final class HalfFaces {
    static final int SIZE = 16;
    /** So far behind a face, in blocks, is what it belongs to. */
    private static final float INSIDE = 0.12f;
    /** The largest step, in blocks, that cannot jump over a half block. */
    private static final float STEP = 0.35f;

    private HalfFaces() {}

    static int index(int x, int y, int z) {
        return x + SIZE * (z + SIZE * y);
    }

    /**
     * Marks each half block a face runs through.
     *
     * @param at     its four corners, x, y, z each, counted from the corner of the section; what lies outside is left out
     * @param halves for each block the eight halves as {@link BlockBits#set} takes them
     */
    static void mark(float[] at, float nx, float ny, float nz, byte[] halves) {
        float along = Math.max(way(at, 0, 3), way(at, 9, 6)), across = Math.max(way(at, 0, 9), way(at, 3, 6));
        int many = (int) Math.ceil(along / STEP) + 1, rows = (int) Math.ceil(across / STEP) + 1;
        for (int axis = 0; axis < 3; axis++) {
            float low = Math.min(Math.min(at[axis], at[axis + 3]), Math.min(at[axis + 6], at[axis + 9])), high = Math.max(Math.max(at[axis], at[axis + 3]), Math.max(at[axis + 6], at[axis + 9]));
            if (high < -INSIDE || low > SIZE + INSIDE) {
                return;
            }
        }
        for (int i = 0; i <= many; i++) {
            float u = (float) i / many;
            for (int k = 0; k <= rows; k++) {
                float v = (float) k / rows;
                int x = half(at, 0, u, v, nx), y = half(at, 1, u, v, ny), z = half(at, 2, u, v, nz);
                if (x >= 0 && y >= 0 && z >= 0 && x < 2 * SIZE && y < 2 * SIZE && z < 2 * SIZE) {
                    halves[index(x >> 1, y >> 1, z >> 1)] |= (byte) (1 << (x & 1) + 2 * (y & 1) + 4 * (z & 1));
                }
            }
        }
    }

    private static int half(float[] at, int axis, float u, float v, float normal) {
        float low = at[axis] + (at[axis + 3] - at[axis]) * u, high = at[axis + 9] + (at[axis + 6] - at[axis + 9]) * u;
        return (int) Math.floor(2.0f * (low + (high - low) * v - INSIDE * normal));
    }

    private static float way(float[] at, int from, int to) {
        float x = at[to] - at[from], y = at[to + 1] - at[from + 1], z = at[to + 2] - at[from + 2];
        return (float) Math.sqrt(x * x + y * y + z * z);
    }
}
