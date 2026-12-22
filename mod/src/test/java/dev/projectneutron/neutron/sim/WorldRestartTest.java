package dev.projectneutron.neutron.sim;

import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.neoforged.neoforge.common.IOUtilities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Servers that stop and start again, on Minecraft's own storage and with a new native world each time. */
final class WorldRestartTest {
    private static final UUID SHIP = new UUID(7L, 7L);

    @TempDir
    Path folder;
    private final NeutronSimManager manager = NeutronSimManager.getInstance();
    private DimensionDataStorage storage;
    private int tag = 1;

    @BeforeAll
    static void version() {
        SharedConstants.tryDetectVersion();
    }

    @AfterEach
    void stop() {
        manager.close();
    }

    private Path file(String world) {
        return folder.resolve(world).resolve(NeutronWorldSavedData.DATA_NAME + ".dat");
    }

    /** The order of a real server: first the simulation, then the levels with their storage. */
    private NeutronWorldSavedData start(String world) throws IOException {
        Files.createDirectories(folder.resolve(world));
        manager.load(file(world));
        storage = new DimensionDataStorage(folder.resolve(world).toFile(), null, null);
        NeutronWorldSavedData data = storage.computeIfAbsent(NeutronWorldSavedData.FACTORY, NeutronWorldSavedData.DATA_NAME);
        manager.saveWith(data);
        return data;
    }

    private void save() {
        storage.save();
        IOUtilities.waitUntilIOWorkerComplete();
    }

    /** The order of a real server: the last save, then the end. */
    private NativeSimBridge.WorldState saveAndStop() {
        save();
        NativeSimBridge.WorldState state = state();
        manager.close();
        return state;
    }

    private NativeSimBridge.WorldState state() {
        return manager.bridge().worldState();
    }

    /** Some ticks of battle: the ship is hit and a wing is on its way. */
    private void fight(NativeSimBridge bridge, long from, long to) {
        for (long tick = from; tick <= to; tick++) {
            if (tick % 4 == 0) {
                bridge.queueShipLocalizedHit(tag++, 0, tick % 9, 2.0f, 3.0f, 2.5f, 60.0f);
            }
            if (tick % 20 == 0) {
                bridge.queueLaunchStrikeWing(tag++, 1, 0, 4, 0, 900.0f, 20.0f, 5.0f);
            }
            assertEquals(NativeSimBridge.STATUS_OK, bridge.stepTick(tick, 0.05f, 0).statusCode());
        }
    }

    @Test
    void aBattleGoesOnAfterARestart() throws IOException {
        start("a");
        fight(manager.bridge(), 1, 50);
        save();
        try (NativeSimBridge uninterrupted = new NativeSimBridge(4096, 65536)) {
            uninterrupted.importWorldSnapshot(manager.bridge().exportWorldSnapshot());
            NativeSimBridge.WorldState before = saveAndStop();
            assertFalse(manager.isRunning());

            start("a");
            assertEquals(before, state());
            assertEquals(50, manager.currentTick());
            assertEquals(1, before.ships());
            tag = 1000;
            fight(uninterrupted, 51, 150);
            tag = 1000;
            fight(manager.bridge(), 51, 150);
            assertEquals(uninterrupted.worldState(), state(), "one ship, damaged as before, and the same squadrons");
        }
    }

    @Test
    void everySaveHoldsTheMomentOfTheLevelsSave() throws IOException {
        start("a");
        for (long tick = 1; tick <= 30; tick += 10) {
            fight(manager.bridge(), tick, tick + 9);
            NativeSimBridge.WorldState now = state();
            save();
            // A crash: nothing more is saved, and the next server finds the state of the last save.
            try (NativeSimBridge next = new NativeSimBridge(4096, 65536)) {
                next.importWorldSnapshot(NeutronWorldSavedData.read(file("a")));
                assertEquals(now, next.worldState());
            }
        }
    }

    @Test
    void anotherWorldInTheSameProcessSeesNothingOfTheFirst() throws IOException {
        start("fresh");
        fight(manager.bridge(), 1, 0);
        manager.bridge().stepTick(1, 0.05f, 0);
        NativeSimBridge.WorldState untouched = saveAndStop();

        start("a");
        assertTrue(manager.allowPlayerInteraction(SHIP, 5));
        fight(manager.bridge(), 1, 70);
        NativeSimBridge.WorldState a = saveAndStop();
        assertNotEquals(untouched.hash(), a.hash());

        start("b");
        assertEquals(0, manager.currentTick());
        assertTrue(manager.allowPlayerInteraction(SHIP, 5), "a player who just clicked in the first world may click in this one");
        assertEquals(NativeSimBridge.STATUS_INVALID_WORLD, manager.lastSummary().statusCode());
        manager.bridge().stepTick(1, 0.05f, 0);
        assertEquals(untouched, state(), "one whole ship, no squadrons");
        saveAndStop();

        start("a");
        assertEquals(a, state());
    }

    @Test
    void aFileThatCannotBeReadStopsTheStartAndStaysAsItIs() throws IOException {
        long id = start("a").assignShipId(SHIP);
        fight(manager.bridge(), 1, 40);
        NativeSimBridge.WorldState last = saveAndStop();
        byte[] whole = Files.readAllBytes(file("a"));

        CompoundTag nothing = new CompoundTag();
        nothing.put("data", new CompoundTag());
        CompoundTag otherBytes = NbtIo.readCompressed(file("a"), NbtAccounter.unlimitedHeap());
        otherBytes.getCompound("data").getByteArray("world")[200] ^= 4;
        for (byte[] bad : new byte[][] {
            Arrays.copyOf(whole, whole.length / 2), new byte[0], "<html>".getBytes(StandardCharsets.UTF_8), compressed(nothing), compressed(otherBytes)
        }) {
            Files.write(file("a"), bad);
            String said = assertThrows(IllegalStateException.class, () -> start("a")).getMessage();
            assertTrue(said.contains(file("a").toString()) && said.contains("nothing in it was changed") && said.contains("move the file away"), said);
            assertFalse(said.contains("Loading NBT data"), "it should say what is wrong with the file: " + said);
            assertFalse(manager.isRunning());
            manager.close();
            assertArrayEquals(bad, Files.readAllBytes(file("a")));
            try (var files = Files.list(folder.resolve("a"))) {
                assertEquals(1, files.count(), "nothing was put beside it");
            }
        }

        Files.write(file("a"), whole);
        assertEquals(id, start("a").shipIds().get(SHIP));
        assertEquals(last, state());
    }

    @Test
    void aMissingFileIsANewWorld() throws IOException {
        start("a");
        fight(manager.bridge(), 1, 40);
        saveAndStop();
        Files.delete(file("a"));
        assertEquals(Map.of(), start("a").shipIds());
        assertTrue(manager.isRunning());
        assertEquals(0, manager.currentTick());
        saveAndStop();
        start("a");
        assertTrue(manager.isRunning());
    }

    private static byte[] compressed(CompoundTag tag) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        NbtIo.writeCompressed(tag, out);
        return out.toByteArray();
    }

    @Test
    void aSimulationThatCannotBeStoredKeepsTheLastState() throws IOException {
        NeutronWorldSavedData data = start("a");
        fight(manager.bridge(), 1, 10);
        save();
        byte[] last = NeutronWorldSavedData.read(file("a"));
        data.follow(() -> {
            throw new IllegalStateException("too large");
        });
        save();
        assertArrayEquals(last, NeutronWorldSavedData.read(file("a")));
    }
}
