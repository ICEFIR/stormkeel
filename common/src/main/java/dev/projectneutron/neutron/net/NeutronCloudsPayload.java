package dev.projectneutron.neutron.net;

import dev.projectneutron.neutron.Neutron;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/** Smoke that hangs there already, for a player who was not there when it came. Each client makes it itself, as for a new shot. */
public record NeutronCloudsPayload(List<Cloud> clouds) implements CustomPacketPayload {
    /** In one message; a client takes no more. */
    public static final int MOST = 64;
    /** Longer than this, in ticks, no smoke stays. */
    public static final int LASTS = 300;
    public static final int CLOUD_BYTES = 43;

    /** @param at the mouth of the gun in the world; {@code way}: of length 1; {@code gun}: its make, by number; {@code age}: in ticks */
    public record Cloud(Vec3 at, Vec3 way, int gun, int seed, int age) {}

    /** So many find room in so many bytes, with the one byte that says how many there are. */
    public static int fitting(int bytes) {
        return Math.clamp((bytes - 1) / CLOUD_BYTES, 0, MOST);
    }

    public int wireBytes() {
        return 1 + clouds.size() * CLOUD_BYTES;
    }

    public static final CustomPacketPayload.Type<NeutronCloudsPayload> TYPE = new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "clouds"));
    public static final StreamCodec<FriendlyByteBuf, NeutronCloudsPayload> STREAM_CODEC = StreamCodec.of(NeutronCloudsPayload::encode, NeutronCloudsPayload::decode);

    @Override
    public Type<NeutronCloudsPayload> type() {
        return TYPE;
    }

    private static void encode(FriendlyByteBuf buf, NeutronCloudsPayload payload) {
        buf.writeCollection(payload.clouds, (out, cloud) -> {
            NeutronFlightsPayload.writePlace(out, cloud.at);
            NeutronFlightsPayload.writeVector(out, cloud.way);
            out.writeByte(cloud.gun);
            out.writeInt(cloud.seed);
            out.writeShort(cloud.age);
        });
    }

    private static NeutronCloudsPayload decode(FriendlyByteBuf buf) {
        return new NeutronCloudsPayload(buf.readCollection(FriendlyByteBuf.limitValue(ArrayList::new, MOST), in -> sound(new Cloud(NeutronFlightsPayload.readPlace(in), NeutronFlightsPayload.readVector(in), in.readUnsignedByte(), in.readInt(), in.readUnsignedShort()))));
    }

    private static Cloud sound(Cloud cloud) {
        if (Math.abs(cloud.way.length() - 1.0) > 1.0e-3 || cloud.age < 1 || cloud.age > LASTS) {
            throw new IllegalArgumentException("No smoke is like this: " + cloud);
        }
        return cloud;
    }
}
