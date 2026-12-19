package dev.projectneutron.neutron.net;

import dev.projectneutron.neutron.NeutronMod;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client-to-server request from the in-game Dev/Creative Neutron Test Lab UI (`/neutron lab`).
 *
 * Strictly validated server-side: the server enforces operator/creative authorization and
 * per-player cooldown before executing any blueprint spawn or Rust simulation demo (D-004, D-008).
 */
public record NeutronLabActionPayload(
    int actionId,
    int empireStyle
) implements CustomPacketPayload {

    public static final int ACTION_SPAWN_SKIFF = 0;
    public static final int ACTION_SPAWN_DESTROYER = 1;
    public static final int ACTION_SPAWN_CRUISER = 2;
    public static final int ACTION_SPAWN_DRYDOCK = 3;
    public static final int ACTION_DEMO_SWARM_SALVO = 4;
    public static final int ACTION_DEMO_CARRIER_VS_AA = 5;
    public static final int ACTION_DEMO_PIPE_BREACH = 6;
    public static final int ACTION_DEMO_ISOLATION_VALVE = 7;
    public static final int ACTION_DEMO_DRYDOCK_REPAIR = 8;
    public static final int ACTION_DEMO_TORPEDO_CIWS = 9;
    public static final int ACTION_DEMO_ARMOR_RANGE = 10;
    public static final int ACTION_DEMO_LAG_COMP = 11;
    public static final int MAX_ACTION_ID = ACTION_DEMO_LAG_COMP;

    public static final CustomPacketPayload.Type<NeutronLabActionPayload> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "lab_action"));

    public static final StreamCodec<FriendlyByteBuf, NeutronLabActionPayload> STREAM_CODEC =
        StreamCodec.of(NeutronLabActionPayload::encode, NeutronLabActionPayload::decode);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void encode(FriendlyByteBuf buf, NeutronLabActionPayload payload) {
        buf.writeVarInt(payload.actionId);
        buf.writeByte(Math.max(0, Math.min(2, payload.empireStyle)));
    }

    public static NeutronLabActionPayload decode(FriendlyByteBuf buf) {
        int actionId = buf.readVarInt();
        if (actionId < 0 || actionId > MAX_ACTION_ID) {
            throw new IllegalArgumentException("NeutronLabActionPayload actionId out of bounds: " + actionId);
        }
        int empireStyle = buf.readUnsignedByte();
        if (empireStyle > 2) {
            throw new IllegalArgumentException("NeutronLabActionPayload empireStyle out of bounds: " + empireStyle);
        }
        return new NeutronLabActionPayload(actionId, empireStyle);
    }
}
