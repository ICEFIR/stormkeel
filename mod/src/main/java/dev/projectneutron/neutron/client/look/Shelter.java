package dev.projectneutron.neutron.client.look;

import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Whether a watcher stands in a room: under a roof that goes far enough to all sides. Glass is none. */
final class Shelter {
    /** Half blocks: a higher ceiling counts as sky. */
    private static final int FAR = 96;
    /** Straight up, and round it at two slants. */
    private static final float[] SLANTS = {0.5f, 1.2f};
    private static final int ROUND = 6;
    /** From this share of roof on it is a room, and with the second one wholly: a balcony or the shade under a wing is none. */
    private static final float SOME = 0.7f;
    private static final float ALL = 0.95f;

    private Shelter() {}

    /**
     * @param toCells from the world, seen from the watcher, into the half blocks
     * @return 0 to 1
     */
    static float of(BlockBits bits, Matrix4f toCells) {
        Vector3f from = toCells.transformPosition(new Vector3f());
        if (from.x < 0 || from.y < 0 || from.z < 0 || from.x >= 2 * bits.wide || from.y >= 2 * bits.high || from.z >= 2 * bits.deep) {
            return 0.0f;
        }
        int roofed = meets(bits, from, toCells, 0.0f, 0.0f) ? 1 : 0, all = 1;
        for (float slant : SLANTS) {
            for (int i = 0; i < ROUND; i++) {
                double turn = 2 * Math.PI * i / ROUND;
                roofed += meets(bits, from, toCells, slant * (float) Math.cos(turn), slant * (float) Math.sin(turn)) ? 1 : 0;
                all++;
            }
        }
        float share = Math.clamp(((float) roofed / all - SOME) / (ALL - SOME), 0.0f, 1.0f);
        return share * share * (3.0f - 2.0f * share);
    }

    private static boolean meets(BlockBits bits, Vector3f from, Matrix4f toCells, float x, float z) {
        Vector3f step = toCells.transformDirection(new Vector3f(x, 1.0f, z)).normalize(0.5f), at = new Vector3f(from);
        for (int i = 0; i < 2 * FAR; i++) {
            at.add(step);
            if (bits.solid((int) Math.floor(at.x), (int) Math.floor(at.y), (int) Math.floor(at.z))) {
                return true;
            }
        }
        return false;
    }
}
