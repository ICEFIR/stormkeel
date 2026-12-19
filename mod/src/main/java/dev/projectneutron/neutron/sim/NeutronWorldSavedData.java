package dev.projectneutron.neutron.sim;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Overworld `SavedData` holding the atomic Rust macro-world TOML snapshot (`NativeSimBridge.exportWorldSnapshot`).
 *
 * Stored as a UTF-8 `ByteArrayTag` (`snapshot_utf8`) rather than `CompoundTag#putString` so snapshots
 * up to `NativeSimBridge.MAX_SNAPSHOT_BYTES` (2 MiB) never hit `DataOutput#writeUTF`'s 65,535-byte limit.
 */
public final class NeutronWorldSavedData extends SavedData {
    public static final String DATA_NAME = "neutron_sim_world";
    private static final String TAG_SNAPSHOT_UTF8 = "snapshot_utf8";
    private static final String TAG_ABI_VERSION = "abi_version";

    public static final SavedData.Factory<NeutronWorldSavedData> FACTORY =
        new SavedData.Factory<>(NeutronWorldSavedData::new, NeutronWorldSavedData::load);

    private byte[] snapshotUtf8 = new byte[0];
    private int savedAbiVersion = NativeSimBridge.ABI_VERSION;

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
        return new NeutronWorldSavedData(bytes, abi);
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putByteArray(TAG_SNAPSHOT_UTF8, snapshotUtf8);
        tag.putInt(TAG_ABI_VERSION, savedAbiVersion);
        return tag;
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
