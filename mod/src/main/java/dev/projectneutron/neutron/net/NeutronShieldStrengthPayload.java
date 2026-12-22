package dev.projectneutron.neutron.net;

import dev.projectneutron.neutron.NeutronMod;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/** New strength of shields the player already knows from {@link NeutronBattleSnapshotPayload}. */
public record NeutronShieldStrengthPayload(List<Entry> shields) implements CustomPacketPayload {
    public static final int ENTRY_BYTES = 5;
    public static final int HEADER_BYTES = 3;

    /** The number of a shield and its step of strength: 0 to {@link NeutronBattleSnapshotPayload#STRENGTH_STEPS}, or broken. */
    public record Entry(int id, int step) {}

    public static final CustomPacketPayload.Type<NeutronShieldStrengthPayload> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "shield_strength"));

    public static final StreamCodec<FriendlyByteBuf, NeutronShieldStrengthPayload> STREAM_CODEC =
        StreamCodec.of(NeutronShieldStrengthPayload::encode, NeutronShieldStrengthPayload::decode);

    public int wireBytes() {
        return HEADER_BYTES + shields.size() * ENTRY_BYTES;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void encode(FriendlyByteBuf buf, NeutronShieldStrengthPayload payload) {
        if (payload.shields.size() > NeutronBattleSnapshotPayload.MAX_SHIELD_DOMES) {
            throw new IllegalArgumentException("Too many shields: " + payload.shields.size());
        }
        buf.writeVarInt(payload.shields.size());
        for (Entry entry : payload.shields) {
            buf.writeInt(entry.id);
            buf.writeByte(entry.step);
        }
    }

    public static NeutronShieldStrengthPayload decode(FriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > NeutronBattleSnapshotPayload.MAX_SHIELD_DOMES) {
            throw new IllegalArgumentException("Shield count out of bounds: " + count);
        }
        List<Entry> entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            entries.add(new Entry(buf.readInt(), NeutronBattleSnapshotPayload.soundStep(buf.readUnsignedByte())));
        }
        return new NeutronShieldStrengthPayload(entries);
    }
}
