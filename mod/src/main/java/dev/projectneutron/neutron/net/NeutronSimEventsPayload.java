package dev.projectneutron.neutron.net;

import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/**
 * Compact server-to-client batched audio & VFX cue payload (D-004, D-008).
 *
 * All coordinates are ship/sub-level-local and anchored via `subLevelId` through `SubLevelAdapter`
 * on the client. Decode enforces strict count caps and finite-float sanitization so corrupted or
 * malicious frames can never allocate unbounded lists or poison client rendering/audio.
 */
public record NeutronSimEventsPayload(
    long serverTick,
    List<AudioCueDto> audioCues,
    List<VfxCueDto> vfxCues
) implements CustomPacketPayload {

    public static final int MAX_AUDIO_CUES_PER_PACKET = 48;
    public static final int MAX_VFX_CUES_PER_PACKET = 64;
    public static final int AUDIO_CUE_WIRE_BYTES = 28;
    public static final int VFX_CUE_WIRE_BYTES = 26;

    public static final CustomPacketPayload.Type<NeutronSimEventsPayload> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "sim_events"));

    public static final StreamCodec<FriendlyByteBuf, NeutronSimEventsPayload> STREAM_CODEC =
        StreamCodec.of(NeutronSimEventsPayload::encode, NeutronSimEventsPayload::decode);

    public record AudioCueDto(
        int soundId,
        int priority,
        int empireStyle,
        long subLevelId,
        float localX,
        float localY,
        float localZ,
        float gain,
        float pitch,
        float muffle,
        int delayTicks
    ) {}

    public record VfxCueDto(
        int vfxKind,
        int empireStyle,
        long subLevelId,
        float localX,
        float localY,
        float localZ,
        float intensity
    ) {}

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public int estimatedWireBytes() {
        return 12 + audioCues.size() * AUDIO_CUE_WIRE_BYTES + vfxCues.size() * VFX_CUE_WIRE_BYTES;
    }

    public static void encode(FriendlyByteBuf buf, NeutronSimEventsPayload payload) {
        buf.writeVarLong(payload.serverTick);

        int aCount = Math.min(payload.audioCues.size(), MAX_AUDIO_CUES_PER_PACKET);
        buf.writeVarInt(aCount);
        for (int i = 0; i < aCount; i++) {
            AudioCueDto a = payload.audioCues.get(i);
            buf.writeByte(a.soundId & 0xFF);
            buf.writeByte(((a.priority & 0x0F) << 4) | (a.empireStyle & 0x0F));
            buf.writeLong(a.subLevelId);
            buf.writeFloat(sanitizeCoord(a.localX));
            buf.writeFloat(sanitizeCoord(a.localY));
            buf.writeFloat(sanitizeCoord(a.localZ));
            buf.writeInt(NativeSimBridge.packAudioParams(a.gain, a.pitch, a.muffle, a.delayTicks));
        }

        int vCount = Math.min(payload.vfxCues.size(), MAX_VFX_CUES_PER_PACKET);
        buf.writeVarInt(vCount);
        for (int i = 0; i < vCount; i++) {
            VfxCueDto v = payload.vfxCues.get(i);
            buf.writeByte(v.vfxKind & 0xFF);
            buf.writeByte(v.empireStyle & 0xFF);
            buf.writeLong(v.subLevelId);
            buf.writeFloat(sanitizeCoord(v.localX));
            buf.writeFloat(sanitizeCoord(v.localY));
            buf.writeFloat(sanitizeCoord(v.localZ));
            buf.writeFloat(sanitizePositive(v.intensity, 4.0f));
        }
    }

    public static NeutronSimEventsPayload decode(FriendlyByteBuf buf) {
        long tick = buf.readVarLong();

        int rawACount = buf.readVarInt();
        if (rawACount < 0 || rawACount > MAX_AUDIO_CUES_PER_PACKET) {
            throw new IllegalArgumentException("Audio cue count out of bounds: " + rawACount);
        }
        List<AudioCueDto> audio = new ArrayList<>(rawACount);
        for (int i = 0; i < rawACount; i++) {
            int soundId = buf.readUnsignedByte();
            int meta = buf.readUnsignedByte();
            int priority = (meta >>> 4) & 0x0F;
            int empireStyle = meta & 0x0F;
            long subLevelId = buf.readLong();
            float x = sanitizeCoord(buf.readFloat());
            float y = sanitizeCoord(buf.readFloat());
            float z = sanitizeCoord(buf.readFloat());
            int packed = buf.readInt();

            float gain = ((packed >>> 24) & 0xFF) / 127.5f;
            float pitch = 0.5f + (((packed >>> 16) & 0xFF) / 255.0f) * 1.5f;
            float muffle = ((packed >>> 8) & 0xFF) / 255.0f;
            int delayTicks = packed & 0xFF;

            if (soundId >= 1 && soundId <= NativeSimBridge.SOUND_ID_MAX) {
                audio.add(new AudioCueDto(soundId, priority, empireStyle, subLevelId, x, y, z, gain, pitch, muffle, delayTicks));
            }
        }

        int rawVCount = buf.readVarInt();
        if (rawVCount < 0 || rawVCount > MAX_VFX_CUES_PER_PACKET) {
            throw new IllegalArgumentException("VFX cue count out of bounds: " + rawVCount);
        }
        List<VfxCueDto> vfx = new ArrayList<>(rawVCount);
        for (int i = 0; i < rawVCount; i++) {
            int vfxKind = buf.readUnsignedByte();
            int empireStyle = buf.readUnsignedByte();
            long subLevelId = buf.readLong();
            float x = sanitizeCoord(buf.readFloat());
            float y = sanitizeCoord(buf.readFloat());
            float z = sanitizeCoord(buf.readFloat());
            float intensity = sanitizePositive(buf.readFloat(), 4.0f);
            if (vfxKind >= 1 && vfxKind <= NativeSimBridge.VFX_CARRIER_LAUNCH) {
                vfx.add(new VfxCueDto(vfxKind, empireStyle, subLevelId, x, y, z, intensity));
            }
        }

        return new NeutronSimEventsPayload(tick, audio, vfx);
    }

    private static float sanitizeCoord(float v) {
        if (!Float.isFinite(v)) {
            return 0.0f;
        }
        return Math.max(-30_000_000.0f, Math.min(30_000_000.0f, v));
    }

    private static float sanitizePositive(float v, float max) {
        if (!Float.isFinite(v) || v < 0.0f) {
            return 0.0f;
        }
        return Math.min(max, v);
    }
}
