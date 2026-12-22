package dev.projectneutron.neutron.net;

import dev.projectneutron.neutron.NeutronMod;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/**
 * Compact late-join & live state snapshot payload syncing animated drydock hologram zones for the player's current dimension (D-008).
 */
public record NeutronBattleSnapshotPayload(
    long serverTick,
    boolean replaceExisting,
    List<DrydockHoloDto> drydockHolos
) implements CustomPacketPayload {

    public static final int MAX_DRYDOCK_HOLOS = 16;

    public static final CustomPacketPayload.Type<NeutronBattleSnapshotPayload> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "battle_snapshot"));

    public static final StreamCodec<FriendlyByteBuf, NeutronBattleSnapshotPayload> STREAM_CODEC =
        StreamCodec.of(NeutronBattleSnapshotPayload::encode, NeutronBattleSnapshotPayload::decode);

    private static final int DRYDOCK_HOLO_WIRE_BYTES = 25;
    private static final int HEADER_WIRE_BYTES = 11;

    public record DrydockHoloDto(
        long subLevelId,
        float x,
        float y,
        float z,
        float progressFrac,
        int empireStyle
    ) {}

    public int wireBytes() {
        return HEADER_WIRE_BYTES + drydockHolos.size() * DRYDOCK_HOLO_WIRE_BYTES;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void encode(FriendlyByteBuf buf, NeutronBattleSnapshotPayload payload) {
        buf.writeVarLong(payload.serverTick);
        buf.writeBoolean(payload.replaceExisting);

        int hCount = Math.min(payload.drydockHolos.size(), MAX_DRYDOCK_HOLOS);
        buf.writeVarInt(hCount);
        for (int i = 0; i < hCount; i++) {
            DrydockHoloDto h = payload.drydockHolos.get(i);
            buf.writeLong(h.subLevelId);
            buf.writeFloat(sanitizeCoord(h.x));
            buf.writeFloat(sanitizeCoord(h.y));
            buf.writeFloat(sanitizeCoord(h.z));
            buf.writeFloat(sanitizeUnit(h.progressFrac, 0.0f, 1.0f));
            buf.writeByte(Math.max(0, Math.min(3, h.empireStyle)));
        }
    }

    public static NeutronBattleSnapshotPayload decode(FriendlyByteBuf buf) {
        long tick = buf.readVarLong();
        boolean replace = buf.readBoolean();

        int hCount = buf.readVarInt();
        if (hCount < 0 || hCount > MAX_DRYDOCK_HOLOS) {
            throw new IllegalArgumentException("Drydock holo count out of bounds: " + hCount);
        }
        List<DrydockHoloDto> holos = new ArrayList<>(hCount);
        for (int i = 0; i < hCount; i++) {
            long subId = buf.readLong();
            float x = sanitizeCoord(buf.readFloat());
            float y = sanitizeCoord(buf.readFloat());
            float z = sanitizeCoord(buf.readFloat());
            float progress = sanitizeUnit(buf.readFloat(), 0.0f, 1.0f);
            int empire = Math.max(0, Math.min(3, buf.readUnsignedByte()));
            holos.add(new DrydockHoloDto(subId, x, y, z, progress, empire));
        }

        return new NeutronBattleSnapshotPayload(tick, replace, holos);
    }

    private static float sanitizeCoord(float v) {
        if (!Float.isFinite(v)) {
            return 0.0f;
        }
        return Math.max(-30_000_000.0f, Math.min(30_000_000.0f, v));
    }

    private static float sanitizeUnit(float v, float min, float max) {
        if (!Float.isFinite(v)) {
            return min;
        }
        return Math.max(min, Math.min(max, v));
    }
}
