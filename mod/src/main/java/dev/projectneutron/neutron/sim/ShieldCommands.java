package dev.projectneutron.neutron.sim;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.nio.ByteBuffer;

/**
 * Commands of 32 bytes in a direct buffer, and those about shields. Positions are in the level or ship; they are sent
 * from the corner of the shield's own block, because a {@code float} is not exact far from the origin.
 */
public final class ShieldCommands {
    private static final int PLACE = 20;
    private static final int RESTORE = 21;
    private static final int POWER = 22;
    private static final int TUNE = 23;
    private static final int REMOVE = 24;
    private static final int CLEAR = 25;
    private static final int HELPER = 26;
    private static final int SHOT = 27;
    private static final int SHOT_PATH = 28;
    private static final int BLAST = 29;
    private static final int BLAST_AT = 30;
    private static final int IN_HALF_HEARTS = 1;

    private final ByteBuffer buffer;
    private final int base;
    private final int max;
    private int count;

    ShieldCommands(ByteBuffer buffer, int base, int max) {
        this.buffer = buffer;
        this.base = base;
        this.max = max;
    }

    int count() {
        return count;
    }

    /** How many more commands fit. */
    public int room() {
        return max - count;
    }

    void clear() {
        count = 0;
    }

    boolean push(int opcode, int tag, int p0, int p1, int p2, int p3, int p4, int p5) {
        if (count >= max) {
            return false;
        }
        int at = base + count++ * NativeSimBridge.COMMAND_SIZE;
        buffer.putInt(at, opcode);
        buffer.putInt(at + 4, tag);
        buffer.putInt(at + 8, p0);
        buffer.putInt(at + 12, p1);
        buffer.putInt(at + 16, p2);
        buffer.putInt(at + 20, p3);
        buffer.putInt(at + 24, p4);
        buffer.putInt(at + 28, p5);
        return true;
    }

    private static int bits(double value) {
        return Float.floatToRawIntBits((float) value);
    }

    /** A new, empty shield without power. A space is one ship or the ground of one dimension, with a number of its own. */
    public boolean place(int id, int space, boolean aboard, BlockPos block, int shieldType) {
        return push(PLACE, id, space, block.getX(), block.getY(), block.getZ(), shieldType | (aboard ? 1 << 8 : 0), 0);
    }

    public boolean restore(int id, float share, float quietSeconds, float brokenSeconds, boolean broken) {
        return push(RESTORE, id, broken ? 1 : 0, 0, 0, bits(share), bits(quietSeconds), bits(brokenSeconds));
    }

    public boolean power(int id, float share) {
        return push(POWER, id, bits(share), 0, 0, 0, 0, 0);
    }

    public boolean tune(int id, int shieldType) {
        return push(TUNE, id, shieldType, 0, 0, 0, 0, 0);
    }

    public boolean remove(int id) {
        return push(REMOVE, id, 0, 0, 0, 0, 0, 0);
    }

    public boolean clearAll() {
        return push(CLEAR, 0, 0, 0, 0, 0, 0, 0);
    }

    /** A block that makes shields of its space recharge faster by this share; 0 takes it back. */
    public boolean helper(int id, int space, boolean aboard, BlockPos block, float bonus) {
        return push(HELPER, id, space, block.getX(), block.getY(), block.getZ(), bits(bonus), aboard ? 1 : 0);
    }

    /** One shot. {@code limit} is the share of its way after which something else stops it. Its paths follow. */
    public boolean shot(int tag, int damageKind, float halfHearts, float limit) {
        return push(SHOT, tag, damageKind, bits(halfHearts), IN_HALF_HEARTS, bits(limit), 0, 0);
    }

    /** The flight of the last {@link #shot} as this shield sees it. */
    public boolean path(int shield, BlockPos block, Vec3 from, Vec3 to) {
        return push(
            SHOT_PATH, shield, bits(from.x - block.getX()), bits(from.y - block.getY()), bits(from.z - block.getZ()),
            bits(to.x - block.getX()), bits(to.y - block.getY()), bits(to.z - block.getZ())
        );
    }

    /** One explosion whose damage falls to nothing at {@code reach}. The shields it may meet follow. */
    public boolean blast(int tag, float reach, float halfHearts) {
        return push(BLAST, tag, bits(reach), bits(halfHearts), IN_HALF_HEARTS, 0, 0, 0);
    }

    public boolean blastAt(int shield, BlockPos block, Vec3 middle) {
        return push(BLAST_AT, shield, bits(middle.x - block.getX()), bits(middle.y - block.getY()), bits(middle.z - block.getZ()), 0, 0, 0);
    }
}
