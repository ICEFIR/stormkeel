package dev.projectneutron.neutron.net;

import dev.projectneutron.neutron.NeutronMod;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Tells clients which Sable sub-level each server-assigned ship id stands for: all ids on login, then each new one. */
public record NeutronShipIdsPayload(List<Entry> ships) implements CustomPacketPayload {
    /** 24 bytes each, so one packet stays near 100 KB. */
    public static final int MAX_ENTRIES = 4096;

    public record Entry(long id, UUID subLevel) {
        private static final StreamCodec<FriendlyByteBuf, Entry> STREAM_CODEC = StreamCodec.of(
            (buf, entry) -> {
                buf.writeLong(entry.id);
                buf.writeUUID(entry.subLevel);
            },
            buf -> new Entry(buf.readLong(), buf.readUUID())
        );
    }

    public static final CustomPacketPayload.Type<NeutronShipIdsPayload> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "ship_ids"));

    public static final StreamCodec<FriendlyByteBuf, NeutronShipIdsPayload> STREAM_CODEC =
        Entry.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_ENTRIES)).map(NeutronShipIdsPayload::new, NeutronShipIdsPayload::ships);

    /** Split all known ids into packets that each fit the entry limit. */
    public static List<NeutronShipIdsPayload> allOf(Map<UUID, Long> shipIds) {
        List<Entry> entries = shipIds.entrySet().stream().map(e -> new Entry(e.getValue(), e.getKey())).toList();
        List<NeutronShipIdsPayload> packets = new ArrayList<>();
        for (int from = 0; from < entries.size(); from += MAX_ENTRIES) {
            packets.add(new NeutronShipIdsPayload(entries.subList(from, Math.min(entries.size(), from + MAX_ENTRIES))));
        }
        return packets;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
