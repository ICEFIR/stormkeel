package dev.projectneutron.neutron.sim;

import com.google.common.collect.BiMap;
import com.google.common.collect.HashBiMap;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.stream.LongStream;

/**
 * Overworld `SavedData` holding the atomic Rust macro-world TOML snapshot (`NativeSimBridge.exportWorldSnapshot`)
 * and the ship ids that snapshot may refer to.
 *
 * Stored as a UTF-8 `ByteArrayTag` (`snapshot_utf8`) rather than `CompoundTag#putString` so snapshots
 * up to `NativeSimBridge.MAX_SNAPSHOT_BYTES` (2 MiB) never hit `DataOutput#writeUTF`'s 65,535-byte limit.
 */
public final class NeutronWorldSavedData extends SavedData {
    public static final String DATA_NAME = "neutron_sim_world";
    private static final String TAG_SNAPSHOT_UTF8 = "snapshot_utf8";
    private static final String TAG_ABI_VERSION = "abi_version";
    private static final String TAG_SHIP_IDS = "ship_ids";
    private static final String TAG_LAST_SHIP_ID = "last_ship_id";

    public static final SavedData.Factory<NeutronWorldSavedData> FACTORY =
        new SavedData.Factory<>(NeutronWorldSavedData::new, NeutronWorldSavedData::load);

    private byte[] snapshotUtf8 = new byte[0];
    private int savedAbiVersion = NativeSimBridge.ABI_VERSION;
    /** Ship UUIDs and the 64-bit ids that stand for them in the native ABI and payloads. */
    private final BiMap<UUID, Long> shipIds = HashBiMap.create();
    private long lastShipId;

    public NeutronWorldSavedData() {}

    private NeutronWorldSavedData(byte[] snapshotUtf8, int savedAbiVersion) {
        this.snapshotUtf8 = snapshotUtf8 != null ? snapshotUtf8 : new byte[0];
        this.savedAbiVersion = savedAbiVersion;
    }

    public static NeutronWorldSavedData getOrCreate(ServerLevel overworld) {
        return overworld.getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }

    public static NeutronWorldSavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        byte[] bytes = tag.getByteArray(TAG_SNAPSHOT_UTF8);
        int abi = tag.contains(TAG_ABI_VERSION) ? tag.getInt(TAG_ABI_VERSION) : 0;
        if (bytes.length > NativeSimBridge.MAX_SNAPSHOT_BYTES) {
            bytes = new byte[0];
        }
        NeutronWorldSavedData data = new NeutronWorldSavedData(bytes, abi);
        long[] ids = tag.getLongArray(TAG_SHIP_IDS);
        for (int i = 0; i + 2 < ids.length; i += 3) {
            data.shipIds.put(new UUID(ids[i], ids[i + 1]), ids[i + 2]);
        }
        data.lastShipId = tag.getLong(TAG_LAST_SHIP_ID);
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putByteArray(TAG_SNAPSHOT_UTF8, snapshotUtf8);
        tag.putInt(TAG_ABI_VERSION, savedAbiVersion);
        tag.putLongArray(TAG_SHIP_IDS, shipIds.entrySet().stream()
            .flatMapToLong(e -> LongStream.of(
                e.getKey().getMostSignificantBits(), e.getKey().getLeastSignificantBits(), e.getValue()
            ))
            .toArray());
        tag.putLong(TAG_LAST_SHIP_ID, lastShipId);
        return tag;
    }

    public Map<UUID, Long> shipIds() {
        return Collections.unmodifiableMap(shipIds);
    }

    public @Nullable UUID shipUuid(long shipId) {
        return shipIds.inverse().get(shipId);
    }

    /**
     * Give a ship the next id. Ids count up and are not reused within one save history. Restoring a backup, or a crash
     * before the next save, rewinds the counter along with everything else in the save.
     */
    public long assignShipId(UUID ship) {
        shipIds.put(ship, ++lastShipId);
        setDirty();
        return lastShipId;
    }

    public void removeShipId(UUID ship) {
        if (shipIds.remove(ship) != null) {
            setDirty();
        }
    }

    public String snapshotToml() {
        return snapshotUtf8.length == 0 ? "" : new String(snapshotUtf8, StandardCharsets.UTF_8);
    }

    public int snapshotByteLength() {
        return snapshotUtf8.length;
    }

    public int savedAbiVersion() {
        return savedAbiVersion;
    }

    public void updateSnapshot(String newSnapshotToml) {
        if (newSnapshotToml == null) {
            return;
        }
        byte[] encoded = newSnapshotToml.getBytes(StandardCharsets.UTF_8);
        if (encoded.length > NativeSimBridge.MAX_SNAPSHOT_BYTES) {
            return;
        }
        if (!Arrays.equals(encoded, this.snapshotUtf8) || this.savedAbiVersion != NativeSimBridge.ABI_VERSION) {
            this.snapshotUtf8 = encoded;
            this.savedAbiVersion = NativeSimBridge.ABI_VERSION;
            this.setDirty();
        }
    }
}
