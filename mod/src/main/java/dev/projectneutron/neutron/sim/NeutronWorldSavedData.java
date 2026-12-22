package dev.projectneutron.neutron.sim;

import com.google.common.collect.BiMap;
import com.google.common.collect.HashBiMap;
import dev.projectneutron.neutron.NeutronMod;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.LongStream;

/**
 * The simulation and the ship ids it may refer to, as part of the Overworld's save.
 *
 * While a simulation runs, Minecraft gets its state at the moment it saves the level, on the server thread and between
 * two steps. NeoForge then writes the file on another thread and puts it in place whole.
 */
public final class NeutronWorldSavedData extends SavedData {
    public static final String DATA_NAME = "neutron_sim_world";
    private static final String TAG_WORLD = "world";
    private static final String TAG_SHIP_IDS = "ship_ids";
    private static final String TAG_LAST_SHIP_ID = "last_ship_id";

    public static final SavedData.Factory<NeutronWorldSavedData> FACTORY =
        new SavedData.Factory<>(NeutronWorldSavedData::new, NeutronWorldSavedData::load);

    /** The stored simulation, empty if there is none yet. */
    private byte[] world = new byte[0];
    /** Where to get the state of the running simulation; none if none runs. */
    private @Nullable Supplier<byte[]> running;
    /** Ship UUIDs and the 64-bit ids that stand for them in the native ABI and payloads. */
    private final BiMap<UUID, Long> shipIds = HashBiMap.create();
    private long lastShipId;

    public NeutronWorldSavedData() {}

    public static NeutronWorldSavedData getOrCreate(ServerLevel overworld) {
        return overworld.getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }

    public static Path file(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("data").resolve(DATA_NAME + ".dat");
    }

    /**
     * The stored simulation in a file, empty if there is no file. Anything else that is not one of ours throws.
     * Minecraft's own storage would log an unreadable file, take it for a missing one and write a new one over it.
     */
    public static byte[] read(Path file) throws IOException {
        if (Files.notExists(file)) {
            return new byte[0];
        }
        CompoundTag data = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()).getCompound("data");
        if (!data.contains(TAG_WORLD, Tag.TAG_BYTE_ARRAY)) {
            throw new IOException("it holds no simulation of this version");
        }
        return load(data, null).world; // which also reads the ship ids
    }

    public static NeutronWorldSavedData load(CompoundTag tag, @Nullable HolderLookup.Provider registries) {
        NeutronWorldSavedData data = new NeutronWorldSavedData();
        data.world = tag.getByteArray(TAG_WORLD);
        long[] ids = tag.getLongArray(TAG_SHIP_IDS);
        for (int i = 0; i + 2 < ids.length; i += 3) {
            data.shipIds.put(new UUID(ids[i], ids[i + 1]), ids[i + 2]);
        }
        data.lastShipId = tag.getLong(TAG_LAST_SHIP_ID);
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        if (running != null) {
            try {
                world = running.get();
            } catch (RuntimeException e) {
                NeutronMod.LOGGER.error("The simulation could not be saved; the save keeps its last state, which is older than the level", e);
            }
        }
        tag.putByteArray(TAG_WORLD, world);
        tag.putLongArray(TAG_SHIP_IDS, shipIds.entrySet().stream()
            .flatMapToLong(e -> LongStream.of(
                e.getKey().getMostSignificantBits(), e.getKey().getLeastSignificantBits(), e.getValue()
            ))
            .toArray());
        tag.putLong(TAG_LAST_SHIP_ID, lastShipId);
        return tag;
    }

    /** A running simulation changes with every tick. */
    @Override
    public boolean isDirty() {
        return running != null || super.isDirty();
    }

    /** From now on every save holds the state that `simulation` gives; with `null`, the last one it gave. */
    void follow(@Nullable Supplier<byte[]> simulation) {
        running = simulation;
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
}
