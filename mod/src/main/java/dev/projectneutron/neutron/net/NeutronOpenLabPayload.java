package dev.projectneutron.neutron.net;

import dev.projectneutron.neutron.NeutronMod;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Server-to-client signal instructing the invoking client to open `NeutronLabScreen`
 * populated with current server-authoritative Rust SIMD telemetry (ABI version, active
 * shields, drydocks, and step latency).
 */
public record NeutronOpenLabPayload(
    int abiVersion,
    long serverTick,
    int lastStepMicros,
    int trackedShields,
    int trackedDrydocks
) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<NeutronOpenLabPayload> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "open_lab"));

    public static final StreamCodec<FriendlyByteBuf, NeutronOpenLabPayload> STREAM_CODEC =
        StreamCodec.of(NeutronOpenLabPayload::encode, NeutronOpenLabPayload::decode);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void encode(FriendlyByteBuf buf, NeutronOpenLabPayload payload) {
        buf.writeVarInt(Math.max(0, payload.abiVersion));
        buf.writeVarLong(Math.max(0L, payload.serverTick));
        buf.writeVarInt(Math.max(0, payload.lastStepMicros));
        buf.writeVarInt(Math.max(0, payload.trackedShields));
        buf.writeVarInt(Math.max(0, payload.trackedDrydocks));
    }

    public static NeutronOpenLabPayload decode(FriendlyByteBuf buf) {
        int abi = buf.readVarInt();
        long tick = buf.readVarLong();
        int stepMicros = buf.readVarInt();
        int shields = buf.readVarInt();
        int drydocks = buf.readVarInt();
        if (abi < 0 || abi > 1024
            || tick < 0L
            || stepMicros < 0 || stepMicros > 10_000_000
            || shields < 0 || shields > 10_000
            || drydocks < 0 || drydocks > 10_000) {
            throw new IllegalArgumentException("NeutronOpenLabPayload fields out of bounds");
        }
        return new NeutronOpenLabPayload(abi, tick, stepMicros, shields, drydocks);
    }
}
