package dev.projectneutron.neutron.sim;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Commands about rounds in the air, as in {@code abi.rs}. Whoever queues them has looked for {@link #room()} first. */
final class FlightCommands {
    private static final int SHIP_MIDDLE = 40;
    private static final int SHIP_MOTION = 41;
    private static final int LAUNCH = 42;
    private static final int LAUNCH_FROM = 43;
    private static final int LOOK = 44;
    private static final int FOUND_BLOCK = 45;
    private static final int FOUND_BODY = 46;
    private static final int FOUND_PART = 47;
    private static final int FOUND_SHIELD = 48;
    private static final int TARGET = 49;
    private static final int TARGET_MOTION = 50;
    private static final int IS_MISSILE = 1 << 16;
    private static final int MOST_CLEAR = (1 << 15) - 1;
    /** What {@link #ship} takes. */
    static final int FOR_SHIP = 2;
    /** What {@link #launch} takes. */
    static final int FOR_LAUNCH = 2;
    /** What {@link #target} takes. */
    static final int FOR_TARGET = 2;
    /** What launching a missile with its initial target takes. */
    static final int FOR_MISSILE_LAUNCH = FOR_TARGET + FOR_LAUNCH;

    private final ShieldCommands out;

    FlightCommands(ShieldCommands out) {
        this.out = out;
    }

    int room() {
        return out.room();
    }

    private void must(int opcode, int tag, int p0, int p1, int p2, int p3, int p4, int p5) {
        if (!out.push(opcode, tag, p0, p1, p2, p3, p4, p5)) {
            throw new IllegalStateException("There is no room for a command about rounds in the air");
        }
    }

    private static int bits(double value) {
        return Float.floatToRawIntBits((float) value);
    }

    private void vectors(int opcode, int tag, Vec3 a, Vec3 b) {
        must(opcode, tag, bits(a.x), bits(a.y), bits(a.z), bits(b.x), bits(b.y), bits(b.z));
    }

    /** How a ship moves in this tick. Must come before the looks that lead through her. */
    void ship(int space, ShipMotion motion) {
        Vec3 middle = motion.middle();
        BlockPos block = BlockPos.containing(middle);
        must(SHIP_MIDDLE, space, block.getX(), block.getY(), block.getZ(), bits(middle.x - block.getX()), bits(middle.y - block.getY()), bits(middle.z - block.getZ()));
        vectors(SHIP_MOTION, space, motion.speed(), motion.spin());
    }

    void launch(int tag, int space, Vec3 muzzle, Vec3 bore, int gun, int shell) {
        BlockPos block = BlockPos.containing(muzzle);
        must(LAUNCH, tag, space, block.getX(), block.getY(), block.getZ(), gun | shell << 8, tag);
        vectors(LAUNCH_FROM, 0, muzzle.subtract(Vec3.atLowerCornerOf(block)), bore);
    }

    /** Sends a missile target's position and velocity for this tick. Must come before looks and missile launches. */
    void target(int id, Vec3 at, Vec3 velocity) {
        BlockPos block = BlockPos.containing(at);
        must(TARGET, id, block.getX(), block.getY(), block.getZ(), bits(at.x - block.getX()), bits(at.y - block.getY()), bits(at.z - block.getZ()));
        vectors(TARGET_MOTION, id, velocity, Vec3.ZERO);
    }

    void launchMissile(int tag, int space, Vec3 muzzle, Vec3 bore, int missile, int clear, int targetId) {
        BlockPos block = BlockPos.containing(muzzle);
        int what = (missile & 0xFF) | IS_MISSILE | (Math.clamp(clear, 0, MOST_CLEAR) << 17);
        must(LAUNCH, tag, space, block.getX(), block.getY(), block.getZ(), what, tag);
        vectors(LAUNCH_FROM, targetId, muzzle.subtract(Vec3.atLowerCornerOf(block)), bore);
    }

    /** Begins what was found on the way of one round. It flies no farther than this share of its way. */
    void look(int slot, int generation, double seenTo, boolean ends) {
        must(LOOK, slot, generation, bits(seenTo), ends ? 1 : 0, 0, 0, 0);
    }

    void block(int space, BlockPos at, Armour armour, boolean own, Vec3 normal, double share) {
        int what = armour.material() | armour.plate() << 8 | (own ? 1 << 16 : 0);
        must(FOUND_BLOCK, space, at.getX(), at.getY(), at.getZ(), what, pack(normal), bits(share));
    }

    void body(int id, double share) {
        must(FOUND_BODY, id, bits(share), 0, 0, 0, 0, 0);
    }

    /** How many commands {@link #shield} takes for a way seen at so many places. */
    static int forShield(int places) {
        return 2 * (places - 1);
    }

    void shield(int id, Vec3[] seen) {
        int pieces = seen.length - 1;
        for (int i = 0; i < pieces; i++) {
            must(FOUND_PART, 0, bits((double) i / pieces), bits((i + 1.0) / pieces), 0, 0, 0, 0);
            vectors(FOUND_SHIELD, id, seen[i], seen[i + 1]);
        }
    }

    private static int pack(Vec3 normal) {
        return ten(normal.x) | ten(normal.y) << 10 | ten(normal.z) << 20;
    }

    private static int ten(double value) {
        return (int) Math.round(Math.clamp(value, -1.0, 1.0) * 511.0) & 0x3FF;
    }
}
