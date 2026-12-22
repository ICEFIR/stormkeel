package dev.projectneutron.neutron.net;

import dev.projectneutron.neutron.NeutronMod;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/**
 * Compact late-join & live state snapshot payload syncing active 3D energy shield domes and
 * animated drydock hologram zones for the player's current dimension (D-008).
 */
public record NeutronBattleSnapshotPayload(
    long serverTick,
    boolean replaceExisting,
    List<ShieldDomeDto> shieldDomes,
    List<DrydockHoloDto> drydockHolos
) implements CustomPacketPayload {

    public static final int MAX_SHIELD_DOMES = 64;
    public static final int MAX_DRYDOCK_HOLOS = 16;

    public static final CustomPacketPayload.Type<NeutronBattleSnapshotPayload> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "battle_snapshot"));

    public static final StreamCodec<FriendlyByteBuf, NeutronBattleSnapshotPayload> STREAM_CODEC =
        StreamCodec.of(NeutronBattleSnapshotPayload::encode, NeutronBattleSnapshotPayload::decode);

    private static final int SHIELD_DOME_WIRE_BYTES = 29;
    private static final int DRYDOCK_HOLO_WIRE_BYTES = 25;
    private static final int HEADER_WIRE_BYTES = 12;

    public record ShieldDomeDto(
        long subLevelId,
        float x,
        float y,
        float z,
        float radius,
        int shieldType,
        float integrityFrac
    ) {}

    public record DrydockHoloDto(
        long subLevelId,
        float x,
        float y,
        float z,
        float progressFrac,
        int empireStyle
    ) {}

    public int wireBytes() {
        return HEADER_WIRE_BYTES + shieldDomes.size() * SHIELD_DOME_WIRE_BYTES + drydockHolos.size() * DRYDOCK_HOLO_WIRE_BYTES;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void encode(FriendlyByteBuf buf, NeutronBattleSnapshotPayload payload) {
        buf.writeVarLong(payload.serverTick);
        buf.writeBoolean(payload.replaceExisting);

        int sCount = Math.min(payload.shieldDomes.size(), MAX_SHIELD_DOMES);
        buf.writeVarInt(sCount);
        for (int i = 0; i < sCount; i++) {
            ShieldDomeDto d = payload.shieldDomes.get(i);
            buf.writeLong(d.subLevelId);
            buf.writeFloat(sanitizeCoord(d.x));
            buf.writeFloat(sanitizeCoord(d.y));
            buf.writeFloat(sanitizeCoord(d.z));
            buf.writeFloat(sanitizeUnit(d.radius, 1.0f, 64.0f));
            buf.writeByte(Math.max(0, Math.min(4, d.shieldType)));
            buf.writeFloat(sanitizeUnit(d.integrityFrac, 0.0f, 1.0f));
        }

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

        int sCount = buf.readVarInt();
        if (sCount < 0 || sCount > MAX_SHIELD_DOMES) {
            throw new IllegalArgumentException("Shield dome count out of bounds: " + sCount);
        }
        List<ShieldDomeDto> domes = new ArrayList<>(sCount);
        for (int i = 0; i < sCount; i++) {
            long subId = buf.readLong();
            float x = sanitizeCoord(buf.readFloat());
            float y = sanitizeCoord(buf.readFloat());
            float z = sanitizeCoord(buf.readFloat());
            float radius = sanitizeUnit(buf.readFloat(), 1.0f, 64.0f);
            int shieldType = Math.max(0, Math.min(4, buf.readUnsignedByte()));
            float integrity = sanitizeUnit(buf.readFloat(), 0.0f, 1.0f);
            domes.add(new ShieldDomeDto(subId, x, y, z, radius, shieldType, integrity));
        }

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

        return new NeutronBattleSnapshotPayload(tick, replace, domes, holos);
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
