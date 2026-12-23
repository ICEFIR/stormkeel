package dev.projectneutron.neutron.net;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.ShieldPeople;
import dev.projectneutron.neutron.sim.ShieldBody;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * What changed about the shields a player can see: all of it, or as much as fits into this tick. A player who joins
 * gets the shields around in several of these.
 *
 * @param reset  forget every shield first
 * @param gone   ids that are no more
 * @param placed new ones, and known ones with another crystal
 * @param told   new strength of known ones
 * @param hits   where shields were hit since the last message; only for the eye, so any may be missing
 */
public record NeutronShieldsPayload(boolean reset, List<Integer> gone, List<Dome> placed, List<Strength> told, List<Hit> hits) implements CustomPacketPayload {
    /** More shields than this a server cannot hold. */
    public static final int MAX_SHIELDS = 4096;
    /** Steps between an empty shield and a full one. */
    public static final int STRENGTH_STEPS = 32;
    /** The step of a broken shield. */
    public static final int STEP_BROKEN = 255;

    public static final int HEADER_BYTES = 11;
    public static final int GONE_BYTES = 4;
    /** Without what its body takes. */
    private static final int DOME_BYTES = 27;
    public static final int STRENGTH_BYTES = 5;
    public static final int HIT_BYTES = 7;
    /** More hits than this in one tick nobody can tell apart. */
    public static final int MAX_HITS = 64;

    /** No ship is longer than twice this, as in Rust. */
    private static final float MOST_HALF = 2048.0f;

    /** From farther away nobody sees a shield. */
    public static final double SEEN_FROM = 256.0;

    /** @param block its projector, along the axes of its ship. In whole numbers, as a float cannot tell halves apart far from the origin. */
    public record Dome(int id, long subLevelId, BlockPos block, ShieldBody body, int shieldType, ShieldPeople people, int step) {
        /** Of its body, not of its block. */
        public Vec3 middle() {
            return Vec3.atCenterOf(block).add(body.middle());
        }

        public int wireBytes() {
            return DOME_BYTES + (body.isBall() ? 4 : 24 + 16 * body.cuts().size());
        }

        public Dome withStep(int newStep) {
            return new Dome(id, subLevelId, block, body, shieldType, people, newStep);
        }
    }

    public record Strength(int id, int step) {}

    /** The way from the middle of the shield to the hit, along the axes of its ship, about one long. */
    public record Hit(int id, float x, float y, float z) {
        /** @param fromMiddle of any length */
        public static Hit of(int id, Vec3 fromMiddle) {
            Vec3 way = fromMiddle.normalize();
            return new Hit(id, rough(way.x), rough(way.y), rough(way.z));
        }

        /** As it is after its trip: half a degree is enough. */
        private static float rough(double part) {
            return Math.round(part * 127.0) / 127.0f;
        }
    }

    public static final CustomPacketPayload.Type<NeutronShieldsPayload> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "shields"));

    public static final StreamCodec<FriendlyByteBuf, NeutronShieldsPayload> STREAM_CODEC =
        StreamCodec.of(NeutronShieldsPayload::encode, NeutronShieldsPayload::decode);

    public int wireBytes() {
        return HEADER_BYTES + gone.size() * GONE_BYTES + placed.stream().mapToInt(Dome::wireBytes).sum() + told.size() * STRENGTH_BYTES + hits.size() * HIT_BYTES;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void encode(FriendlyByteBuf buf, NeutronShieldsPayload payload) {
        buf.writeBoolean(payload.reset);
        buf.writeVarInt(payload.gone.size());
        payload.gone.forEach(buf::writeInt);
        buf.writeVarInt(payload.placed.size());
        for (Dome d : payload.placed) {
            buf.writeInt(d.id);
            buf.writeLong(d.subLevelId);
            buf.writeInt(d.block.getX());
            buf.writeInt(d.block.getY());
            buf.writeInt(d.block.getZ());
            writeBody(buf, d.body);
            buf.writeByte(d.shieldType | d.people.ordinal() << 4);
            buf.writeByte(d.step);
        }
        buf.writeVarInt(payload.told.size());
        for (Strength s : payload.told) {
            buf.writeInt(s.id);
            buf.writeByte(s.step);
        }
        buf.writeByte(payload.hits.size());
        for (Hit hit : payload.hits) {
            buf.writeInt(hit.id);
            buf.writeByte(Math.round(hit.x * 127.0f));
            buf.writeByte(Math.round(hit.y * 127.0f));
            buf.writeByte(Math.round(hit.z * 127.0f));
        }
    }

    public static NeutronShieldsPayload decode(FriendlyByteBuf buf) {
        boolean reset = buf.readBoolean();
        int count = count(buf);
        List<Integer> gone = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            gone.add(buf.readInt());
        }
        count = count(buf);
        List<Dome> placed = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int id = buf.readInt();
            long subLevelId = buf.readLong();
            BlockPos block = new BlockPos(buf.readInt(), buf.readInt(), buf.readInt());
            ShieldBody body = readBody(buf);
            int kind = buf.readUnsignedByte();
            placed.add(new Dome(id, subLevelId, block, body, Math.min(4, kind & 15), ShieldPeople.of(kind >> 4), soundStep(buf.readUnsignedByte())));
        }
        count = count(buf);
        List<Strength> told = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            told.add(new Strength(buf.readInt(), soundStep(buf.readUnsignedByte())));
        }
        count = buf.readUnsignedByte();
        if (count > MAX_HITS) {
            throw new IllegalArgumentException("Hit count out of bounds: " + count);
        }
        List<Hit> hits = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            hits.add(new Hit(buf.readInt(), buf.readByte() / 127.0f, buf.readByte() / 127.0f, buf.readByte() / 127.0f));
        }
        return new NeutronShieldsPayload(reset, gone, placed, told, hits);
    }

    /** What kind it is: 0 a ball, 1 an oval, from 2 on a stone with so many cuts. */
    private static void writeBody(FriendlyByteBuf buf, ShieldBody body) {
        if (body.isBall()) {
            buf.writeByte(0);
            buf.writeFloat((float) body.half().x);
            return;
        }
        buf.writeByte(body.isStone() ? 2 + body.cuts().size() : 1);
        write(buf, body.middle());
        write(buf, body.half());
        for (ShieldBody.Face cut : body.cuts()) {
            write(buf, cut.outward());
            buf.writeFloat((float) cut.distance());
        }
    }

    private static ShieldBody readBody(FriendlyByteBuf buf) {
        int kind = buf.readUnsignedByte();
        if (kind == 0) {
            return ShieldBody.ball(sound(buf.readFloat(), 1.0f, 64.0f));
        }
        if (kind > 2 + ShieldBody.MOST_CUTS) {
            throw new IllegalArgumentException("Unknown body of a shield: " + kind);
        }
        Vec3 middle = read(buf, -MOST_HALF, MOST_HALF);
        Vec3 half = read(buf, 1.0f, MOST_HALF);
        if (kind == 1) {
            return new ShieldBody(middle, half, List.of());
        }
        List<ShieldBody.Face> cuts = new ArrayList<>(kind - 2);
        for (int i = 2; i < kind; i++) {
            cuts.add(new ShieldBody.Face(read(buf, -1.0f, 1.0f).normalize(), sound(buf.readFloat(), 0.5f, 2.0f * MOST_HALF)));
        }
        return ShieldBody.stone(middle, half, cuts);
    }

    private static void write(FriendlyByteBuf buf, Vec3 value) {
        buf.writeFloat((float) value.x);
        buf.writeFloat((float) value.y);
        buf.writeFloat((float) value.z);
    }

    private static Vec3 read(FriendlyByteBuf buf, float least, float most) {
        return new Vec3(sound(buf.readFloat(), least, most), sound(buf.readFloat(), least, most), sound(buf.readFloat(), least, most));
    }

    private static int count(FriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_SHIELDS) {
            throw new IllegalArgumentException("Shield count out of bounds: " + count);
        }
        return count;
    }

    private static float sound(float value, float least, float most) {
        return Float.isFinite(value) ? Math.max(least, Math.min(most, value)) : least;
    }

    private static int soundStep(int step) {
        return step == STEP_BROKEN ? step : Math.min(STRENGTH_STEPS, step);
    }
}
