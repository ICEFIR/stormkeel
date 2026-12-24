package dev.projectneutron.neutron.sim;

import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.util.DirectoryLock;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.neoforged.neoforge.common.IOUtilities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.function.Consumer;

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
        IOUtilities.waitUntilIOWorkerComplete(); // it may still look through the folder that is deleted next, and one failure breaks it for good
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

    /** Then the last look at the simulation fails, and still nothing of this server stays. */
    @Test
    void aServerWhoseSimulationIsGoneStopsAsAnyOther() throws IOException, ReflectiveOperationException {
        ShieldSystem shields = ShieldListsTest.of(manager);
        for (int round = 0; round < 3; round++) {
            start("a");
            assertEquals(3, ShieldListsTest.fill(shields, List.of("held", "near", "paths")).size());
            manager.bridge().close();
            assertThrows(RuntimeException.class, this::state);
            manager.close();
            assertFalse(manager.isRunning());
            assertEquals(List.of(), ShieldListsTest.full(shields));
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
                next.importWorldSnapshot(NeutronWorldSavedData.read(file("a")).world());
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

    /** The start fails with this reason, says what to do, and neither the file nor its folder changes. */
    /** What a single player is told before the world is opened. */
    private NeutronSimManager.Reason refusesToo(byte[] content) throws IOException {
        NeutronSimManager.Refused refused = NeutronSimManager.check(file("a"));
        assertNotNull(refused);
        assertArrayEquals(content, Files.readAllBytes(file("a")));
        return refused.reason;
    }

    private String refuses(byte[] content, Executable start) throws IOException {
        Files.write(file("a"), content);
        String said = assertThrows(IllegalStateException.class, start).getMessage();
        assertTrue(said.contains(file("a").toString()) && said.contains("nothing in it was changed") && said.contains("move the file away"), said);
        assertFalse(said.contains("Loading NBT data"), "it should say what is wrong: " + said);
        assertFalse(manager.isRunning());
        manager.close();
        assertArrayEquals(content, Files.readAllBytes(file("a")));
        try (var files = Files.list(folder.resolve("a"))) {
            assertEquals(1, files.count(), "nothing was put beside it");
        }
        return said;
    }

    /** The saved file with something changed in it, whole and compressed again. */
    private byte[] with(byte[] whole, Consumer<CompoundTag> change) throws IOException {
        CompoundTag tag = NbtIo.readCompressed(new ByteArrayInputStream(whole), NbtAccounter.unlimitedHeap());
        change.accept(tag.getCompound("data"));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        NbtIo.writeCompressed(tag, out);
        return out.toByteArray();
    }

    @Test
    void aFileThatCannotBeUsedStopsTheStartAndStaysAsItIs() throws IOException {
        long id = start("a").assignShipId(SHIP);
        fight(manager.bridge(), 1, 40);
        NativeSimBridge.WorldState last = saveAndStop();
        byte[] whole = Files.readAllBytes(file("a"));

        for (byte[] bad : new byte[][] {Arrays.copyOf(whole, whole.length / 2), new byte[0], "<html>".getBytes(StandardCharsets.UTF_8)}) {
            refuses(bad, () -> start("a"));
            assertEquals(bad.length > 0 && bad[0] == '<' ? NeutronSimManager.Reason.DAMAGED : NeutronSimManager.Reason.CUT_OFF, refusesToo(bad));
        }
        long most = SHIP.getMostSignificantBits();
        Map<String, Consumer<CompoundTag>> wrong = Map.ofEntries(
            Map.entry("no simulation", data -> data.remove("world")),
            Map.entry("no simulation of", data -> data.putByteArray("world", new byte[0])),
            Map.entry("no simulation of this", data -> data.putString("world", "text")),
            Map.entry("it is larger than any", data -> data.putByteArray("world", new byte[2 * NativeSimBridge.MAX_SNAPSHOT_BYTES])),
            Map.entry("larger than any", data -> data.putByteArray("world", new byte[NativeSimBridge.MAX_SNAPSHOT_BYTES + 1])),
            Map.entry("damaged", data -> data.getByteArray("world")[9] ^= 4),
            Map.entry("which ids", data -> data.remove("last_ship_id")),
            Map.entry("which ids the", data -> data.remove("ship_ids")),
            Map.entry("never given", data -> data.putLong("last_ship_id", id - 1)),
            Map.entry("list of ship ids", data -> data.putLong("last_ship_id", Long.MAX_VALUE)),
            Map.entry("list of ship ids is", data -> data.putLongArray("ship_ids", new long[] {most, 1})),
            Map.entry("its world clock is damaged", data -> data.putString("world_clock", "noon")),
            Map.entry("its world clock stands at -1", data -> data.putLong("world_clock", -1)),
            Map.entry("world clock stands at 7200000", data -> data.putLong("world_clock", WorldClock.FULL_HOUR)),
            Map.entry("ship id 0", data -> data.putLongArray("ship_ids", new long[] {most, 1, 0})),
            Map.entry("there twice", data -> data.putLongArray("ship_ids", new long[] {most, 1, id, most, 2, id})),
            Map.entry("its ship is there twice", data -> {
                data.putLong("last_ship_id", 9);
                data.putLongArray("ship_ids", new long[] {most, 1, 1, most, 1, 2});
            })
        );
        for (var entry : wrong.entrySet()) {
            byte[] bad = with(whole, entry.getValue());
            String said = refuses(bad, () -> start("a"));
            assertEquals(NeutronSimManager.Reason.DAMAGED, refusesToo(bad), said);
            assertTrue(said.contains(entry.getKey()), "expected '" + entry.getKey() + "', but it says: " + said);
        }
        String said = refuses(whole, () -> manager.load(file("a"), () -> {
            throw new UnsatisfiedLinkError("no library here");
        }));
        assertTrue(said.contains("no library here"), said);
        said = refuses(whole, () -> manager.load(file("a"), () -> {
            NativeSimBridge.requireAbi(NativeSimBridge.ABI_VERSION - 1);
            return null;
        }));
        assertTrue(said.contains("ABI mismatch"), said);

        Files.write(file("a"), whole);
        assertNull(NeutronSimManager.check(file("a")));
        assertNull(NeutronSimManager.check(file("no such world")));
        assertEquals(id, start("a").shipIds().get(SHIP));
        assertEquals(last, state());
    }

    /** Somebody plays for this many ticks. */
    private void play(long from, long ticks, int speedPercent) {
        for (long tick = from; tick < from + ticks; tick++) {
            manager.tickWorldClock(speedPercent);
            assertEquals(NativeSimBridge.STATUS_OK, manager.bridge().stepTick(tick, 0.0f, NativeSimBridge.FLAG_COMMANDS_ONLY).statusCode());
        }
    }

    /** The state after this many hours of the world, counted from what the manager runs now. */
    private NativeSimBridge.WorldState after(int hours, long lastTick) {
        try (NativeSimBridge other = new NativeSimBridge(4096, 65536)) {
            other.importWorldSnapshot(manager.bridge().exportWorldSnapshot());
            for (int hour = 0; hour < hours; hour++) {
                assertTrue(other.queueStepMacroHours(tag++, 1));
                other.stepTick(lastTick, 0.0f, NativeSimBridge.FLAG_COMMANDS_ONLY);
            }
            other.stepTick(lastTick, 0.0f, NativeSimBridge.FLAG_COMMANDS_ONLY);
            return other.worldState();
        }
    }

    @Test
    void theWorldMovesOneHourForAnHourPlayedAcrossARestart() throws IOException {
        start("a");
        // The ship of a new world is there from the first step on.
        manager.bridge().stepTick(0, 0.0f, NativeSimBridge.FLAG_COMMANDS_ONLY);
        long hour = WorldClock.TICKS_PER_HOUR;
        NativeSimBridge.WorldState still = after(0, hour - 1);
        NativeSimBridge.WorldState moved = after(1, hour);
        assertNotEquals(still.hash(), after(1, hour - 1).hash(), "an hour must show");
        play(1, hour - 1, 100);
        assertEquals(still, state(), "one tick is missing");
        saveAndStop();

        start("a");
        assertEquals(100 * (hour - 1), manager.worldClockProgress());
        play(hour, 1, 100);
        assertEquals(moved, state(), "the hour began before the restart");
        assertEquals(0, manager.worldClockProgress());
    }

    /** What was played after the last save is gone as a whole: neither the hour nor the way to it is there twice. */
    @Test
    void aCrashLetsNoTimeRunTwice() throws IOException {
        start("a");
        play(1, WorldClock.TICKS_PER_HOUR - 10, 100);
        save();
        NativeSimBridge.WorldState saved = state();
        NativeSimBridge.WorldState nextHour = after(1, WorldClock.TICKS_PER_HOUR);
        long lastTick = WorldClock.TICKS_PER_HOUR + 10;
        NativeSimBridge.WorldState withoutTheHour = after(0, lastTick);
        NativeSimBridge.WorldState withTheHour = after(1, lastTick);
        assertNotEquals(withoutTheHour, withTheHour);
        play(WorldClock.TICKS_PER_HOUR - 9, 20, 100);
        assertEquals(withTheHour, state(), "the hour passed before the crash");
        // The server dies here, without a save.
        manager.close();

        start("a");
        assertEquals(saved, state());
        assertEquals(WorldClock.FULL_HOUR - 1000, manager.worldClockProgress());
        play(WorldClock.TICKS_PER_HOUR - 9, 10, 100);
        assertEquals(nextHour, state());
    }

    @Test
    void aWorldFromBeforeTheClockGoesOn() throws IOException {
        start("a");
        fight(manager.bridge(), 1, 40);
        NativeSimBridge.WorldState last = saveAndStop();
        Files.write(file("a"), with(Files.readAllBytes(file("a")), data -> data.remove("world_clock")));
        start("a");
        assertEquals(last, state());
        assertEquals(0, manager.worldClockProgress());
    }

    @Test
    void anotherWorldHasItsOwnClock() throws IOException {
        start("a");
        play(1, 50, 100);
        saveAndStop();
        start("b");
        assertEquals(0, manager.worldClockProgress());

        play(1, 20, 100);
        assertNull(NeutronSimManager.check(file("a")));
        assertEquals(2000, manager.worldClockProgress(), "a look at another world must not move the clock that runs");
        saveAndStop();
        start("a");
        assertEquals(5000, manager.worldClockProgress());
    }

    /** Never a new world, and never another one than was saved. */
    @Test
    void damageAnywhereStopsTheStartOrChangesNothing() throws IOException {
        start("a").assignShipId(SHIP);
        fight(manager.bridge(), 1, 40);
        NativeSimBridge.WorldState last = saveAndStop();
        byte[] whole = Files.readAllBytes(file("a"));
        CompoundTag tag = NbtIo.readCompressed(file("a"), NbtAccounter.unlimitedHeap());
        Random random = new Random(1);
        int refused = 0;
        for (int round = 0; round < 3000; round++) {
            int at = random.nextInt(whole.length);
            byte[] bad = round % 3 == 0 ? Arrays.copyOf(whole, at) : whole.clone();
            if (round % 3 != 0) {
                bad[at] ^= (byte) (1 << random.nextInt(8));
            }
            Files.write(file("a"), bad);
            try {
                manager.load(file("a"));
                assertEquals(last, state(), "round " + round + ", byte " + at);
                assertEquals(tag, NbtIo.readCompressed(file("a"), NbtAccounter.unlimitedHeap()), "round " + round + ", byte " + at);
            } catch (IllegalStateException e) {
                refused++;
            }
            manager.close();
            assertArrayEquals(bad, Files.readAllBytes(file("a")));
        }
        assertTrue(refused > 2500, refused + " of 3000 were refused");
    }

    @Test
    void aNewWorldWithoutTheLibraryRunsWithoutSimulationAndWritesNoFile() throws IOException {
        Files.createDirectories(folder.resolve("a"));
        manager.load(file("a"), () -> {
            throw new UnsatisfiedLinkError("no library here");
        });
        assertFalse(manager.isRunning());
        storage = new DimensionDataStorage(folder.resolve("a").toFile(), null, null);
        NeutronWorldSavedData data = storage.computeIfAbsent(NeutronWorldSavedData.FACTORY, NeutronWorldSavedData.DATA_NAME);
        manager.saveWith(data);
        data.assignShipId(SHIP);
        save();
        assertTrue(Files.notExists(file("a")), "a file without a simulation would stop every later start");
    }

    @Test
    void aFirstSaveThatFailsWritesNoFile() throws IOException {
        start("a").follow(() -> {
            throw new IllegalStateException("impossible world");
        });
        save();
        assertTrue(Files.notExists(file("a")));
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

    @Test
    void aSaveThatFailsLeavesTheFileAsItIs() throws IOException {
        NeutronWorldSavedData data = start("a");
        fight(manager.bridge(), 1, 10);
        save();
        byte[] last = Files.readAllBytes(file("a"));
        data.follow(() -> {
            throw new IllegalStateException("too large");
        });
        data.assignShipId(SHIP);
        save();
        assertArrayEquals(last, Files.readAllBytes(file("a")));
    }

    /** The largest file we write can be read, and one ship more leaves it as it is. */
    @Test
    void aFileThatCouldNotBeReadAgainIsNotWritten() throws IOException {
        NeutronWorldSavedData data = start("a");
        data.follow(() -> new NeutronWorldSavedData.Stored(new byte[NativeSimBridge.MAX_SNAPSHOT_BYTES], 0));
        int most = (NeutronWorldSavedData.MAX_FILE_BYTES - NativeSimBridge.MAX_SNAPSHOT_BYTES - 1024) / 24;
        for (int i = 0; i < most; i++) {
            data.assignShipId(new UUID(1, i));
        }
        save();
        assertEquals(NativeSimBridge.MAX_SNAPSHOT_BYTES, NeutronWorldSavedData.read(file("a")).world().length);
        byte[] last = Files.readAllBytes(file("a"));
        data.assignShipId(SHIP);
        save();
        assertArrayEquals(last, Files.readAllBytes(file("a")));
    }

    /** Players show this screen to others, and folders often carry their name. */
    @Test
    void aPlayerIsToldNoPrivateFolder() throws IOException {
        Files.createDirectories(file("a"));   // a folder instead of a file: the system's own error, which can name the path
        NeutronSimManager.Refused refused = NeutronSimManager.check(file("a"));
        assertEquals(NeutronSimManager.Reason.UNREADABLE, refused.reason);
        assertEquals(Path.of("a", "neutron_sim_world.dat").toString(), refused.fileIn(folder));
        assertEquals("neutron_sim_world.dat", refused.fileIn(folder.resolve("elsewhere")));

        Path named = folder.resolve("saves").resolve(file("a").toAbsolutePath());   // a world given to Quick Play by its full path
        assertEquals("neutron_sim_world.dat", NeutronSimManager.check(named).fileIn(folder.resolve("saves")));
        String words;
        try (InputStream in = getClass().getResourceAsStream("/assets/neutron/lang/en_us.json")) {
            words = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        for (NeutronSimManager.Reason reason : NeutronSimManager.Reason.values()) {
            assertTrue(words.contains('"' + ((TranslatableContents) reason.text().getContents()).getKey() + '"'), reason.toString());
        }
    }

    /** On Windows an open file cannot be replaced by a backup. */
    @Test
    void aFileIsClosedWhateverIsInIt() {
        for (byte[] bad : new byte[][] {{}, "<html>".getBytes(StandardCharsets.UTF_8), {31, (byte) 139, 8, 0, 0, 0, 0, 0, 0, 0, 7}}) {
            boolean[] closed = {false};
            assertThrows(IOException.class, () -> NeutronWorldSavedData.read(new ByteArrayInputStream(bad) {
                @Override
                public void close() {
                    closed[0] = true;
                }
            }));
            assertTrue(closed[0], Arrays.toString(bad));
        }
    }

    @Test
    void aRefusedWorldIsLetGo() throws IOException {
        start("a");
        saveAndStop();
        Path stored = NeutronWorldSavedData.file(folder.resolve("a"));
        Files.createDirectories(stored.getParent());
        Files.copy(file("a"), stored);
        LevelStorageSource worlds = LevelStorageSource.createDefault(folder);
        try (LevelStorageSource.LevelStorageAccess world = worlds.createAccess("a")) {
            assertNull(NeutronSimManager.check(world));
            assertThrows(OverlappingFileLockException.class, () -> DirectoryLock.isLocked(folder.resolve("a")), "a good world stays taken, by this very process");
        }
        Files.write(stored, new byte[0]);
        LevelStorageSource.LevelStorageAccess world = worlds.createAccess("a");
        assertNotNull(NeutronSimManager.check(world));
        assertFalse(DirectoryLock.isLocked(folder.resolve("a")));
    }
}
