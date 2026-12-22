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

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.LongStream;
import java.util.zip.GZIPInputStream;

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
    private static final String TAG_CLOCK = "world_clock";
    private static final int SHIP_BYTES = 3 * Long.BYTES;
    /** More than enough for the names and lengths in the file, and for what Minecraft counts on top of them. */
    private static final int OTHER_BYTES = 1024;
    /** Room for the largest simulation and the ids of about 170,000 ships. More is never unpacked. */
    static final int MAX_FILE_BYTES = NativeSimBridge.MAX_SNAPSHOT_BYTES + (4 << 20);

    public static final SavedData.Factory<NeutronWorldSavedData> FACTORY =
        new SavedData.Factory<>(NeutronWorldSavedData::new, NeutronWorldSavedData::load);

    /** The stored simulation, empty if there is none yet. */
    private byte[] world = new byte[0];
    /** How far the world is into its next hour, at the moment of `world`. */
    private long clock;
    /** Where to get the state of the running simulation; none if none runs. */
    private @Nullable Supplier<Stored> running;
    /** Ship UUIDs and the 64-bit ids that stand for them in the native ABI and payloads. */
    private final BiMap<UUID, Long> shipIds = HashBiMap.create();
    private long lastShipId;

    /** A simulation and its {@link WorldClock} at the same moment. Apart, an hour could pass twice or never. */
    public record Stored(byte[] world, long clock) {}

    public NeutronWorldSavedData() {}

    public static NeutronWorldSavedData getOrCreate(ServerLevel overworld) {
        return overworld.getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }

    public static Path file(MinecraftServer server) {
        return file(server.getWorldPath(LevelResource.ROOT));
    }

    public static Path file(Path world) {
        return world.resolve("data").resolve(DATA_NAME + ".dat");
    }

    /**
     * The stored simulation in a file, or `null` if there is no file. A file that is not a whole one of ours throws.
     * Minecraft's own storage would log an unreadable file, take it for a missing one and write a new one over it.
     */
    public static @Nullable Stored read(Path file) throws IOException {
        return Files.notExists(file) ? null : read(Files.newInputStream(file));
    }

    /** Closes the stream in every case: an open file could not be replaced by a backup on Windows. */
    static Stored read(InputStream file) throws IOException {
        byte[] whole;
        // To its end, because only there is the checksum, and Minecraft's reader stops before it.
        try (file; InputStream in = new GZIPInputStream(file)) {
            whole = in.readNBytes(MAX_FILE_BYTES + 1);
        }
        must(whole.length <= MAX_FILE_BYTES, "it is larger than any can be");
        CompoundTag tag = NbtIo.read(new DataInputStream(new ByteArrayInputStream(whole)), NbtAccounter.create(MAX_FILE_BYTES));
        NeutronWorldSavedData data = load(tag.getCompound("data"), null);
        return new Stored(data.world, data.clock);
    }

    /** Throws if anything is missing, or says what cannot be. */
    public static NeutronWorldSavedData load(CompoundTag tag, @Nullable HolderLookup.Provider registries) {
        NeutronWorldSavedData data = new NeutronWorldSavedData();
        data.world = tag.getByteArray(TAG_WORLD);
        must(data.world.length > 0, "it holds no simulation of this version");
        must(data.world.length <= NativeSimBridge.MAX_SNAPSHOT_BYTES, "its simulation is larger than any can be");
        must(tag.contains(TAG_SHIP_IDS, Tag.TAG_LONG_ARRAY) && tag.contains(TAG_LAST_SHIP_ID, Tag.TAG_LONG), "it does not say which ids the ships have");
        long[] ids = tag.getLongArray(TAG_SHIP_IDS);
        data.lastShipId = tag.getLong(TAG_LAST_SHIP_ID);
        must(ids.length % 3 == 0 && data.lastShipId >= 0 && data.lastShipId < Long.MAX_VALUE, "its list of ship ids is damaged");
        for (int i = 0; i < ids.length; i += 3) {
            UUID ship = new UUID(ids[i], ids[i + 1]);
            long id = ids[i + 2];
            must(id > 0 && id <= data.lastShipId, "ship id " + id + " was never given; the last one is " + data.lastShipId);
            must(!data.shipIds.containsKey(ship) && !data.shipIds.containsValue(id), "ship id " + id + " or its ship is there twice");
            data.shipIds.put(ship, id);
        }
        // Worlds from before there was a clock have none; their next hour begins now.
        must(!tag.contains(TAG_CLOCK) || tag.contains(TAG_CLOCK, Tag.TAG_LONG), "its world clock is damaged");
        data.clock = tag.getLong(TAG_CLOCK);
        must(WorldClock.isPossible(data.clock), "its world clock stands at " + data.clock + ", which cannot be");
        return data;
    }

    private static void must(boolean holds, String otherwise) {
        if (!holds) {
            throw new IllegalArgumentException(otherwise);
        }
    }

    /** Takes the state of the running simulation first. Without any there is nothing to write, not even an empty file. */
    @Override
    public void save(File file, HolderLookup.Provider registries) {
        if (running != null) {
            try {
                Stored now = running.get();
                long size = OTHER_BYTES + now.world().length + (long) SHIP_BYTES * shipIds.size();
                must(size <= MAX_FILE_BYTES, "it takes " + size + " bytes with the ids of " + shipIds.size() + " ships, more than the " + MAX_FILE_BYTES + " that can be loaded");
                world = now.world();
                clock = now.clock();
            } catch (RuntimeException e) {
                // Not even with new ship ids: an old simulation and its own list belong together.
                NeutronMod.LOGGER.error("The simulation could not be saved; {} stays as it is, older than the level", file, e);
                return;
            }
        }
        if (world.length > 0) {
            super.save(file, registries);
        }
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putByteArray(TAG_WORLD, world);
        tag.putLongArray(TAG_SHIP_IDS, shipIds.entrySet().stream()
            .flatMapToLong(e -> LongStream.of(
                e.getKey().getMostSignificantBits(), e.getKey().getLeastSignificantBits(), e.getValue()
            ))
            .toArray());
        tag.putLong(TAG_LAST_SHIP_ID, lastShipId);
        tag.putLong(TAG_CLOCK, clock);
        return tag;
    }

    /** A running simulation changes with every tick. */
    @Override
    public boolean isDirty() {
        return running != null || super.isDirty();
    }

    /** From now on every save holds the state that `simulation` gives; with `null`, the last one it gave. */
    void follow(@Nullable Supplier<Stored> simulation) {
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
