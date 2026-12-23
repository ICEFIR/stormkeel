package dev.projectneutron.neutron.net;

import dev.projectneutron.neutron.NeutronMod;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * What happened to rounds in the air in this tick. Of those that simply fly on nothing is said: the client moves them by
 * the same formula ({@link ShellFlight}).
 *
 * @param rounds new ones, and those whose way is another one than the client thinks
 * @param ends   those that are no more
 */
public record NeutronFlightsPayload(List<Round> rounds, List<End> ends) implements CustomPacketPayload {
    public static final int MOST = 1024;
    public static final int HEADER_BYTES = 8;
    public static final int ROUND_BYTES = 41;
    public static final int END_BYTES = 29;

    /** Why a round is told of. */
    public static final int LAUNCHED = 0;
    public static final int FLIES_ON = 1;
    public static final int BOUNCED = 2;

    // Why one ends; as in `abi.rs`.
    public static final int STOPPED = 1;
    public static final int AT_SHIELD = 2;
    public static final int LOST = 3;
    public static final int OLD = 4;

    /** @param at where it is when the next tick begins, with its speed then */
    public record Round(int id, int why, Vec3 at, Vec3 speed) {}

    public record End(int id, int why, Vec3 at) {}

    public static final CustomPacketPayload.Type<NeutronFlightsPayload> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "flights"));

    public static final StreamCodec<FriendlyByteBuf, NeutronFlightsPayload> STREAM_CODEC =
        StreamCodec.of(NeutronFlightsPayload::encode, NeutronFlightsPayload::decode);

    /** Numbers of rounds are used again, so late words about an old one must not reach a new one. */
    public static int id(int slot, int generation) {
        return slot | generation << 16;
    }

    /**
     * As much of it as these bytes hold: ends first, as a round without one would fly on for the client, then what is
     * nearest to somebody. A round that is left out is not seen by them.
     */
    public NeutronFlightsPayload within(int bytes, Vec3 eye) {
        if (wireBytes() <= bytes) {
            return this;
        }
        int left = Math.max(0, bytes - HEADER_BYTES);
        List<End> someEnds = ends.stream().limit(left / END_BYTES).toList();
        left -= someEnds.size() * END_BYTES;
        List<Round> nearest = new ArrayList<>(rounds);
        nearest.sort((a, b) -> Double.compare(a.at.distanceToSqr(eye), b.at.distanceToSqr(eye)));
        return new NeutronFlightsPayload(nearest.stream().limit(left / ROUND_BYTES).toList(), someEnds);
    }

    public boolean isEmpty() {
        return rounds.isEmpty() && ends.isEmpty();
    }

    public int wireBytes() {
        return HEADER_BYTES + rounds.size() * ROUND_BYTES + ends.size() * END_BYTES;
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
            buf.writeFloat((float) round.speed.x);
            buf.writeFloat((float) round.speed.y);
            buf.writeFloat((float) round.speed.z);
        }
        buf.writeVarInt(payload.ends.size());
        for (End end : payload.ends) {
            buf.writeInt(end.id);
            buf.writeByte(end.why);
            writePlace(buf, end.at);
        }
    }

    private static NeutronFlightsPayload decode(FriendlyByteBuf buf) {
        int count = count(buf);
        List<Round> rounds = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            rounds.add(new Round(buf.readInt(), buf.readUnsignedByte(), readPlace(buf), sound(buf.readFloat(), buf.readFloat(), buf.readFloat(), 1.0e5)));
        }
        count = count(buf);
        List<End> ends = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            ends.add(new End(buf.readInt(), buf.readUnsignedByte(), readPlace(buf)));
        }
        return new NeutronFlightsPayload(rounds, ends);
    }

    private static void writePlace(FriendlyByteBuf buf, Vec3 at) {
        buf.writeDouble(at.x);
        buf.writeDouble(at.y);
        buf.writeDouble(at.z);
    }

    private static Vec3 readPlace(FriendlyByteBuf buf) {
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
