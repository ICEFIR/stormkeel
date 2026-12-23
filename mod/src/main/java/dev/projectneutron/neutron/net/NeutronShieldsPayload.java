package dev.projectneutron.neutron.net;

import dev.projectneutron.neutron.NeutronMod;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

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
 */
public record NeutronShieldsPayload(boolean reset, List<Integer> gone, List<Dome> placed, List<Strength> told) implements CustomPacketPayload {
    /** More shields than this a server cannot hold. */
    public static final int MAX_SHIELDS = 4096;
    /** Steps between an empty shield and a full one. */
    public static final int STRENGTH_STEPS = 32;
    /** The step of a broken shield. */
    public static final int STEP_BROKEN = 255;

    public static final int HEADER_BYTES = 10;
    public static final int GONE_BYTES = 4;
    public static final int DOME_BYTES = 30;
    public static final int STRENGTH_BYTES = 5;

    public record Dome(int id, long subLevelId, float x, float y, float z, float radius, int shieldType, int step) {
        public Dome withStep(int newStep) {
            return new Dome(id, subLevelId, x, y, z, radius, shieldType, newStep);
        }
    }

    public record Strength(int id, int step) {}

    public static final CustomPacketPayload.Type<NeutronShieldsPayload> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "shields"));

    public static final StreamCodec<FriendlyByteBuf, NeutronShieldsPayload> STREAM_CODEC =
        StreamCodec.of(NeutronShieldsPayload::encode, NeutronShieldsPayload::decode);

    public int wireBytes() {
        return HEADER_BYTES + gone.size() * GONE_BYTES + placed.size() * DOME_BYTES + told.size() * STRENGTH_BYTES;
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
            buf.writeFloat(d.x);
            buf.writeFloat(d.y);
            buf.writeFloat(d.z);
            buf.writeFloat(d.radius);
            buf.writeByte(d.shieldType);
            buf.writeByte(d.step);
        }
        buf.writeVarInt(payload.told.size());
        for (Strength s : payload.told) {
            buf.writeInt(s.id);
            buf.writeByte(s.step);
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
            placed.add(new Dome(
                buf.readInt(), buf.readLong(), sound(buf.readFloat(), -1e8f, 1e8f), sound(buf.readFloat(), -1e8f, 1e8f), sound(buf.readFloat(), -1e8f, 1e8f),
                sound(buf.readFloat(), 1.0f, 64.0f), Math.min(4, buf.readUnsignedByte()), soundStep(buf.readUnsignedByte())
            ));
        }
        count = count(buf);
        List<Strength> told = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            told.add(new Strength(buf.readInt(), soundStep(buf.readUnsignedByte())));
        }
        return new NeutronShieldsPayload(reset, gone, placed, told);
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
