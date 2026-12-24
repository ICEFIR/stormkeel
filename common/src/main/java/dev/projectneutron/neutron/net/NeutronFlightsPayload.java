package dev.projectneutron.neutron.net;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.compat.Ships;
import dev.projectneutron.neutron.sim.GunTuning;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * What happened to rounds in the air in this tick. Of those that simply fly on nothing is said: the client moves them by
 * the same formula ({@link ShellFlight}).
 *
 * @param rounds new ones, and those whose way is another one than the client thinks
 * @param ends   those that are no more
 * @param hits   where they met blocks; only to be seen and heard
 */
public record NeutronFlightsPayload(List<Round> rounds, List<End> ends, List<Hit> hits) implements CustomPacketPayload {
    /** Of each kind in one message; a client takes no more. A round can hit several blocks in a tick, so there may be more hits than that. */
    public static final int MOST = 1024;
    /** Maximum distance (in blocks) at which clients track flying rounds and missiles. */
    public static final double SEEN_FROM = 384.0;
    /** Periodic server refresh interval (in ticks) for flying missiles so late joiners and re-entries catch up quickly. */
    public static final int MISSILE_REFRESH_TICKS = 10;
    public static final int HEADER_BYTES = 16;
    public static final int ROUND_BYTES = 42;
    /** Extra wire bytes carried by missile rounds: packed nose (4) + packed exhaust jet (4) + thrust share (1). */
    public static final int MISSILE_ATTITUDE_BYTES = 9;
    public static final int END_BYTES = 29;
    public static final int HIT_BYTES = 43;
    /** More for one aboard a ship. */
    public static final int ABOARD_BYTES = 21;

    /** From where a shell starts to the end of the barrel, in blocks. */
    public static final double BARREL = 1.6;

    /** Why a round is told of (low nibble of {@link Round#why}). */
    public static final int LAUNCHED = 0;
    public static final int FLIES_ON = 1;
    public static final int BOUNCED = 2;
    public static final int WHY_MASK = 0x0F;
    /** High-nibble flags in {@link Round#why}: zero for shells, set for self-steering missiles. */
    public static final int MISSILE = 1 << 4;
    public static final int BURNS = 1 << 5;

    // Why one ends; as in `abi.rs`.
    public static final int STOPPED = 1;
    public static final int AT_SHIELD = 2;
    public static final int LOST = 3;
    public static final int OLD = 4;
    public static final int BURST = 5;

    /**
     * @param at     where it is when the next tick begins, with its speed then
     * @param gun    which make of gun it came from, by its number in {@code munitions.toml}; 0 for a missile
     * @param nose   packed 10-10-10 unit body nose axis (matches Rust {@code pack_normal}); 0 for shells
     * @param jet    packed 10-10-10 unit exhaust jet axis (matches Rust {@code pack_normal}); 0 for shells
     * @param thrust quantized motor throttle 0..255 (0.0..1.0); 0 for shells or unpowered flight
     */
    public record Round(int id, int why, Vec3 at, Vec3 speed, int gun, int nose, int jet, int thrust) {
        public Round {
            if ((why & MISSILE) == 0) {
                nose = 0;
                jet = 0;
                thrust = 0;
            } else {
                thrust = Math.clamp(thrust, 0, 255);
            }
        }

        public Round(int id, int why, Vec3 at, Vec3 speed, int gun) {
            this(id, why, at, speed, gun, 0, 0, 0);
        }
        public int reason() {
            return why & WHY_MASK;
        }

        /** The end of the barrel it comes from. */
        public Vec3 muzzle() {
            return at.add(speed.normalize().scale(BARREL));
        }

        public boolean isMissile() {
            return (why & MISSILE) != 0;
        }

        public boolean isBurning() {
            return (why & BURNS) != 0;
        }

        /** Whether somebody at this place is told of it: of a shot also farther away than of all else, if the gun is heard there. */
        public boolean concerns(Vec3 eye) {
            return at.closerThan(eye, reason() == LAUNCHED && !isMissile() ? Math.max(SEEN_FROM, GunTuning.bore(gun).heard()) : SEEN_FROM);
        }

        public int wireBytes() {
            return isMissile() ? ROUND_BYTES + MISSILE_ATTITUDE_BYTES : ROUND_BYTES;
        }

        public Vec3 noseDir() {
            Vec3 n = unpackNormal(nose);
            if (n.lengthSqr() > 1e-6) {
                return n;
            }
            return speed.lengthSqr() > 1e-6 ? speed.normalize() : new Vec3(0.0, 1.0, 0.0);
        }

        public Vec3 jetDir() {
            Vec3 j = unpackNormal(jet);
            return j.lengthSqr() > 1e-6 ? j : noseDir().scale(-1.0);
        }

        public float thrustShare() {
            return thrust / 255.0f;
        }
    }

    /** Matches Rust {@code flights::pack_normal}: three signed 10-bit components in [-511, 511]. */
    public static int packNormal(Vec3 dir) {
        double len2 = dir.lengthSqr();
        if (!(len2 > 1e-12) || !Double.isFinite(len2)) {
            return 0;
        }
        double inv = 1.0 / Math.sqrt(len2);
        int x = (int) Math.round(Math.clamp(dir.x * inv, -1.0, 1.0) * 511.0) & 0x3FF;
        int y = (int) Math.round(Math.clamp(dir.y * inv, -1.0, 1.0) * 511.0) & 0x3FF;
        int z = (int) Math.round(Math.clamp(dir.z * inv, -1.0, 1.0) * 511.0) & 0x3FF;
        return x | (y << 10) | (z << 20);
    }

    /** Matches Rust {@code flights::unpack_normal}. Returns {@link Vec3#ZERO} if the packed vector is zero. */
    public static Vec3 unpackNormal(int packed) {
        double x = (((packed) << 22) >> 22) / 511.0;
        double y = (((packed >>> 10) << 22) >> 22) / 511.0;
        double z = (((packed >>> 20) << 22) >> 22) / 511.0;
        double len2 = x * x + y * y + z * z;
        if (len2 <= 1e-12) {
            return Vec3.ZERO;
        }
        double inv = 1.0 / Math.sqrt(len2);
        return new Vec3(x * inv, y * inv, z * inv);
    }

    public static int packThrust(float share) {
        if (!Float.isFinite(share)) {
            return 0;
        }
        return Math.clamp(Math.round(share * 255.0f), 0, 255);
    }

    public record End(int id, int why, Vec3 at) {}

    // What a round did to a block.
    public static final int BROKE = 0;
    public static final int STUCK = 1;
    public static final int GLANCED = 2;

    /**
     * @param way   where the round goes on to, or would have gone, of length 1
     * @param block the number of the state that was hit
     * @param ship   whose block it was, or {@link Ships#GROUND}
     * @param aboard the same place counted as in {@link Ships.Spot}: a client draws a ship a little behind where the server has her
     */
    public record Hit(int how, Vec3 at, Vec3 way, int block, long ship, Vec3 aboard) {
        public Hit(int how, Vec3 at, Vec3 way, int block) {
            this(how, at, way, block, Ships.GROUND, Vec3.ZERO);
        }

        int wireBytes() {
            return ship == Ships.GROUND ? HIT_BYTES : HIT_BYTES + ABOARD_BYTES;
        }
    }

    public static final CustomPacketPayload.Type<NeutronFlightsPayload> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "flights"));

    public static final StreamCodec<FriendlyByteBuf, NeutronFlightsPayload> STREAM_CODEC =
        StreamCodec.of(NeutronFlightsPayload::encode, NeutronFlightsPayload::decode);

    /** Numbers of rounds are used again, so late words about an old one must not reach a new one. */
    public static int id(int slot, int generation) {
        return slot | generation << 16;
    }

    /**
     * As much of it as these bytes hold: ends first, as a round without one would fly on for the client, then what is
     * nearest to somebody, and hits last. What is left out is not seen by them.
     */
    public NeutronFlightsPayload within(int bytes, Vec3 eye) {
        if (wireBytes() <= bytes && hits.size() <= MOST) {
            return this;
        }
        int left = Math.max(0, bytes - HEADER_BYTES);
        List<End> someEnds = ends.stream().limit(left / END_BYTES).toList();
        left -= someEnds.size() * END_BYTES;
        List<Round> nearest = new ArrayList<>(rounds);
        nearest.sort((a, b) -> Double.compare(a.at.distanceToSqr(eye), b.at.distanceToSqr(eye)));
        List<Round> someRounds = new ArrayList<>(nearest.size());
        for (Round round : nearest) {
            int cost = round.wireBytes();
            if (cost > left) {
                break;
            }
            someRounds.add(round);
            left -= cost;
        }
        List<Hit> near = new ArrayList<>();
        for (Hit hit : hits.stream().sorted(Comparator.comparingDouble(hit -> hit.at.distanceToSqr(eye))).limit(MOST).toList()) {
            int cost = hit.wireBytes();
            if (cost > left) {
                break;
            }
            near.add(hit);
            left -= cost;
        }
        return new NeutronFlightsPayload(someRounds, someEnds, near);
    }

    public boolean isEmpty() {
        return rounds.isEmpty() && ends.isEmpty() && hits.isEmpty();
    }

    public int wireBytes() {
        int roundBytes = 0;
        for (Round round : rounds) {
            roundBytes += round.wireBytes();
        }
        int hitBytes = 0;
        for (Hit hit : hits) {
            hitBytes += hit.wireBytes();
        }
        return HEADER_BYTES + roundBytes + ends.size() * END_BYTES + hitBytes;
    }

    @Override
    public Type<NeutronFlightsPayload> type() {
        return TYPE;
    }

    private static void encode(FriendlyByteBuf buf, NeutronFlightsPayload payload) {
        buf.writeVarInt(payload.rounds.size());
        for (Round round : payload.rounds) {
            buf.writeInt(round.id);
            buf.writeByte(round.why);
            writePlace(buf, round.at);
            writeVector(buf, round.speed);
            buf.writeByte(round.gun);
            if (round.isMissile()) {
                buf.writeInt(round.nose);
                buf.writeInt(round.jet);
                buf.writeByte(round.thrust);
            }
        }
        buf.writeVarInt(payload.ends.size());
        for (End end : payload.ends) {
            buf.writeInt(end.id);
            buf.writeByte(end.why);
            writePlace(buf, end.at);
        }
        buf.writeVarInt(payload.hits.size());
        for (Hit hit : payload.hits) {
            buf.writeByte(hit.how);
            writePlace(buf, hit.at);
            writeVector(buf, hit.way);
            buf.writeVarInt(hit.block);
            buf.writeVarLong(hit.ship);
            if (hit.ship != Ships.GROUND) {
                writeVector(buf, hit.aboard);
            }
        }
    }

    static void writeVector(FriendlyByteBuf buf, Vec3 vector) {
        buf.writeFloat((float) vector.x);
        buf.writeFloat((float) vector.y);
        buf.writeFloat((float) vector.z);
    }

    static Vec3 readVector(FriendlyByteBuf buf) {
        return sound(buf.readFloat(), buf.readFloat(), buf.readFloat(), 1.0e5);
    }

    private static NeutronFlightsPayload decode(FriendlyByteBuf buf) {
        int count = count(buf);
        List<Round> rounds = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int id = buf.readInt();
            int why = buf.readUnsignedByte();
            Vec3 at = readPlace(buf);
            Vec3 speed = readVector(buf);
            int gun = buf.readUnsignedByte();
            if ((why & MISSILE) != 0) {
                rounds.add(new Round(id, why, at, speed, gun, buf.readInt(), buf.readInt(), buf.readUnsignedByte()));
            } else {
                rounds.add(new Round(id, why, at, speed, gun));
            }
        }
        count = count(buf);
        List<End> ends = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            ends.add(new End(buf.readInt(), buf.readUnsignedByte(), readPlace(buf)));
        }
        count = count(buf);
        List<Hit> hits = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            Hit onGround = new Hit(buf.readUnsignedByte(), readPlace(buf), readVector(buf), buf.readVarInt());
            long ship = buf.readVarLong();
            hits.add(ship == Ships.GROUND ? onGround : new Hit(onGround.how, onGround.at, onGround.way, onGround.block, ship, readVector(buf)));
        }
        return new NeutronFlightsPayload(rounds, ends, hits);
    }

    static void writePlace(FriendlyByteBuf buf, Vec3 at) {
        buf.writeDouble(at.x);
        buf.writeDouble(at.y);
        buf.writeDouble(at.z);
    }

    static Vec3 readPlace(FriendlyByteBuf buf) {
        return sound(buf.readDouble(), buf.readDouble(), buf.readDouble(), 1.0e8);
    }

    private static Vec3 sound(double x, double y, double z, double most) {
        if (!(Math.abs(x) <= most && Math.abs(y) <= most && Math.abs(z) <= most)) {
            throw new IllegalArgumentException("A round out of bounds: " + x + ", " + y + ", " + z);
        }
        return new Vec3(x, y, z);
    }

    private static int count(FriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > MOST) {
            throw new IllegalArgumentException("Too many rounds in one message: " + count);
        }
        return count;
    }
}
