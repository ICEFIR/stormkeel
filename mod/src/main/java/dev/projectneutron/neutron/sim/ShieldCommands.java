package dev.projectneutron.neutron.sim;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.nio.ByteBuffer;

/**
 * Commands of 32 bytes in a direct buffer, and those about shields. Positions are sent from the
 * shield's own block, because a {@code float} is not exact far from the origin.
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
    private static final int SHOT_PART = 31;
    private static final int SHOT_HOLD = 32;
    private static final int OVAL = 33;
    private static final int STONE = 34;
    private static final int CUT = 35;
    private static final int IN_HALF_HEARTS = 1;

    private final ByteBuffer buffer;
    private final int base;
    private final int max;
    private int count;
    private int asked;

    ShieldCommands(ByteBuffer buffer, int base, int max) {
        this.buffer = buffer;
        this.base = base;
        this.max = max;
    }

    int count() {
        return count;
    }

    /** All questions about an explosion so far. */
    int asked() {
        return asked;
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

    /** Nothing about a shield may get lost, so whoever queues it looks for {@link #room()} first. */
    private void must(int opcode, int tag, int p0, int p1, int p2, int p3, int p4, int p5) {
        if (!push(opcode, tag, p0, p1, p2, p3, p4, p5)) {
            throw new IllegalStateException("There is no room for a command about shields: " + max + " are queued");
        }
    }

    private static int bits(double value) {
        return Float.floatToRawIntBits((float) value);
    }

    /** A new, empty shield without power. A space is one ship or the ground of one dimension, with a number of its own. */
    public void place(int id, int space, boolean aboard, BlockPos block, ShieldSource.Maker maker, int shieldType) {
        must(PLACE, id, space, block.getX(), block.getY(), block.getZ(), shieldType | (aboard ? 1 << 8 : 0) | maker.ordinal() << 16, 0);
    }

    /** Strength in points, out of so many when it was saved. */
    public void restore(int id, float strength, float full, float quietSeconds, float brokenSeconds, boolean broken) {
        must(RESTORE, id, broken ? 1 : 0, bits(full), 0, bits(strength), bits(quietSeconds), bits(brokenSeconds));
    }

    public void power(int id, float share) {
        must(POWER, id, bits(share), 0, 0, 0, 0, 0);
    }

    public void tune(int id, int shieldType) {
        must(TUNE, id, shieldType, 0, 0, 0, 0, 0);
    }

    /** The body round a whole ship instead of the ball of its maker. Takes a command more for each cut. */
    public void body(int id, ShieldBody body) {
        Vec3 middle = body.middle();
        Vec3 half = body.half();
        must(body.isStone() ? STONE : OVAL, id, bits(middle.x + 0.5), bits(middle.y + 0.5), bits(middle.z + 0.5), bits(half.x), bits(half.y), bits(half.z));
        for (ShieldBody.Face cut : body.cuts()) {
            must(CUT, id, bits(cut.outward().x), bits(cut.outward().y), bits(cut.outward().z), bits(cut.distance()), 0, 0);
        }
    }

    public void remove(int id) {
        must(REMOVE, id, 0, 0, 0, 0, 0, 0);
    }

    public void clearAll() {
        must(CLEAR, 0, 0, 0, 0, 0, 0, 0);
    }

    /** A block that makes shields of its space recharge faster by this share; 0 takes it back. */
    public void helper(int id, int space, boolean aboard, BlockPos block, float bonus) {
        must(HELPER, id, space, block.getX(), block.getY(), block.getZ(), bits(bonus), aboard ? 1 : 0);
    }

    /** One shot. {@code limit} is the share of its way after which something else stops it. Its paths follow. */
    public void shot(int tag, int damageKind, float halfHearts, float limit) {
        must(SHOT, tag, damageKind, bits(halfHearts), IN_HALF_HEARTS, bits(limit), 0, 0);
    }

    /** The flight of the last {@link #shot}, or a part of it, as seen from this shield, see {@link ShieldWay}. */
    public void path(int shield, Vec3 from, Vec3 to) {
        must(SHOT_PATH, shield, bits(from.x + 0.5), bits(from.y + 0.5), bits(from.z + 0.5), bits(to.x + 0.5), bits(to.y + 0.5), bits(to.z + 0.5));
    }

    /** The paths that follow are the flight between these shares of its way. */
    public void part(float from, float to) {
        must(SHOT_PART, 0, bits(from), bits(to), 0, 0, 0, 0);
    }

    /** Ends a full batch: the last {@link #shot} has more paths, which come in the next one. */
    public void hold() {
        must(SHOT_HOLD, 0, 0, 0, 0, 0, 0, 0);
    }

    /** One explosion whose damage falls to nothing at {@code reach}. The shields it may meet follow. */
    public void blast(int tag, float reach, float halfHearts) {
        must(BLAST, tag, bits(reach), bits(halfHearts), IN_HALF_HEARTS, 0, 0, 0);
    }

    public void blastAt(int shield, BlockPos block, Vec3 middle) {
        asked++;
        must(BLAST_AT, shield, bits(middle.x - block.getX()), bits(middle.y - block.getY()), bits(middle.z - block.getZ()), 0, 0, 0);
    }
}
