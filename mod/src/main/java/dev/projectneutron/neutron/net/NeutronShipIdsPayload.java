package dev.projectneutron.neutron.net;

import dev.projectneutron.neutron.NeutronMod;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.UUID;

/**
 * Change to the ships a player can place: which ship each new id stands for, and which ids to forget.
 * {@link PlayerSyncState} decides both.
 */
public record NeutronShipIdsPayload(List<Entry> ships, List<Long> retired) implements CustomPacketPayload {
    /** Two list lengths of at most three bytes. */
    public static final int HEADER_BYTES = 6;
    public static final int ENTRY_BYTES = 24;
    public static final int RETIRED_BYTES = 8;
    private static final int MAX_LIST = PlayerSyncState.SHIP_ID_BYTES_PER_TICK;

    public record Entry(long id, UUID shipUuid) {
        private static final StreamCodec<FriendlyByteBuf, Entry> STREAM_CODEC = StreamCodec.of(
            (buf, entry) -> {
                buf.writeLong(entry.id);
                buf.writeUUID(entry.shipUuid);
            },
            buf -> new Entry(buf.readLong(), buf.readUUID())
        );
    }

    public static final CustomPacketPayload.Type<NeutronShipIdsPayload> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "ship_ids"));

    public static final StreamCodec<FriendlyByteBuf, NeutronShipIdsPayload> STREAM_CODEC = StreamCodec.composite(
        Entry.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_LIST)), NeutronShipIdsPayload::ships,
        StreamCodec.of(FriendlyByteBuf::writeLong, FriendlyByteBuf::readLong).apply(ByteBufCodecs.list(MAX_LIST)),
        NeutronShipIdsPayload::retired,
        NeutronShipIdsPayload::new
    );

    public boolean isEmpty() {
        return ships.isEmpty() && retired.isEmpty();
    }

    public int wireBytes() {
        return HEADER_BYTES + ships.size() * ENTRY_BYTES + retired.size() * RETIRED_BYTES;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
