package dev.projectneutron.neutron.net;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import dev.projectneutron.neutron.sim.NeutronWorldSavedData;
import dev.projectneutron.neutron.sound.NeutronSounds;
import io.netty.buffer.Unpooled;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies v0.7 NeoForge runtime contracts:
 * - 1:1 parity across `NeutronSounds`, `NativeSimBridge.SOUND_ID_MAX`, and `assets/neutron/sounds.json`.
 * - `NeutronSimEventsPayload` wire codec round-trip, float/ID sanitization, and hostile count-cap rejection.
 * - `NeutronSimManager.buildBudgetedPayload` P0 > P3 priority preservation under tight per-player byte budgets.
 */
final class NeutronRuntimeTest {

    @Test
    void registeredSoundEventsMatchSoundsJsonAndRustSoundIdsOneToOne() throws Exception {
        assertEquals(NativeSimBridge.SOUND_ID_MAX, NeutronSounds.ORDERED_KEYS.size());

        try (InputStream in = getClass().getResourceAsStream("/assets/neutron/sounds.json")) {
            assertNotNull(in, "assets/neutron/sounds.json must be on test classpath");
            JsonObject soundsJson = JsonParser.parseReader(
                new InputStreamReader(in, StandardCharsets.UTF_8)
            ).getAsJsonObject();

            assertEquals(
                NeutronSounds.ORDERED_KEYS.size(),
                soundsJson.size(),
                "sounds.json key count must exactly match NeutronSounds.ORDERED_KEYS"
            );
            for (int id = 1; id <= NativeSimBridge.SOUND_ID_MAX; id++) {
                String key = NeutronSounds.keyForSoundId(id);
                assertNotNull(key, "missing key for SoundId=" + id);
                assertTrue(soundsJson.has(key), "sounds.json missing registered SoundEvent key: " + key);
            }
        }
    }

    @Test
    void simEventsPayloadRoundTripsAccuratelyAndRejectsHostileCounts() {
        NeutronSimEventsPayload original = new NeutronSimEventsPayload(
            4242L,
            List.of(
                new NeutronSimEventsPayload.AudioCueDto(
                    NativeSimBridge.SOUND_AA_FLAK_AIRBURST,
                    NativeSimBridge.AUDIO_PRIORITY_P1_COMBAT,
                    1,
                    0x1234_5678_8000_0007L,
                    12.5f, 48.0f, -33.25f,
                    1.25f, 1.10f, 0.20f, 4
                ),
                new NeutronSimEventsPayload.AudioCueDto(
                    NativeSimBridge.SOUND_CARRIER_CATAPULT,
                    NativeSimBridge.AUDIO_PRIORITY_P0_CRITICAL,
                    0,
                    99L,
                    Float.NaN, Float.POSITIVE_INFINITY, -1.0f,
                    1.0f, 1.0f, 0.0f, 0
                )
            ),
            List.of(
                new NeutronSimEventsPayload.VfxCueDto(
                    NativeSimBridge.VFX_FLAK_AIRBURST,
                    1,
                    0x1234_5678_8000_0007L,
                    12.5f, 48.0f, -33.25f,
                    1.5f
                )
            )
        );

        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        NeutronSimEventsPayload.STREAM_CODEC.encode(buf, original);
        NeutronSimEventsPayload decoded = NeutronSimEventsPayload.STREAM_CODEC.decode(buf);

        assertEquals(4242L, decoded.serverTick());
        assertEquals(2, decoded.audioCues().size());
        assertEquals(1, decoded.vfxCues().size());

        NeutronSimEventsPayload.AudioCueDto a0 = decoded.audioCues().get(0);
        assertEquals(NativeSimBridge.SOUND_AA_FLAK_AIRBURST, a0.soundId());
        assertEquals(NativeSimBridge.AUDIO_PRIORITY_P1_COMBAT, a0.priority());
        assertEquals(1, a0.empireStyle());
        assertEquals(0x1234_5678_8000_0007L, a0.subLevelId());
        assertEquals(1.25f, a0.gain(), 0.02f);
        assertEquals(1.10f, a0.pitch(), 0.02f);
        assertEquals(0.20f, a0.muffle(), 0.02f);
        assertEquals(4, a0.delayTicks());

        // NaN/Inf coords must be sanitized to finite 0.0f on wire.
        NeutronSimEventsPayload.AudioCueDto a1 = decoded.audioCues().get(1);
        assertTrue(Float.isFinite(a1.localX()) && a1.localX() == 0.0f);
        assertTrue(Float.isFinite(a1.localY()) && a1.localY() == 0.0f);

        // Hostile packet claiming 999 audio cues must throw immediately on decode without allocating.
        FriendlyByteBuf hostile = new FriendlyByteBuf(Unpooled.buffer());
        hostile.writeVarLong(1L);
        hostile.writeVarInt(999);
        assertThrows(IllegalArgumentException.class, () -> NeutronSimEventsPayload.STREAM_CODEC.decode(hostile));
    }

    @Test
    void budgetedPayloadAlwaysPreservesP0CriticalOverP3CosmeticUnderPressure() {
        List<NeutronSimEventsPayload.AudioCueDto> audio = new ArrayList<>();
        // Flood with 20 P3 distant cues + 2 P0 critical cues.
        for (int i = 0; i < 20; i++) {
            audio.add(new NeutronSimEventsPayload.AudioCueDto(
                NativeSimBridge.SOUND_LEVIATHAN_DISTANT,
                NativeSimBridge.AUDIO_PRIORITY_P3_DISTANT,
                0, 1L, i, 0f, 0f, 0.8f, 1.0f, 0.5f, 6
            ));
        }
        audio.add(new NeutronSimEventsPayload.AudioCueDto(
            NativeSimBridge.SOUND_SHIELD_OVERLOAD_SHATTER,
            NativeSimBridge.AUDIO_PRIORITY_P0_CRITICAL,
            0, 1L, 0f, 5f, 0f, 1.4f, 1.0f, 0.0f, 0
        ));
        audio.add(new NeutronSimEventsPayload.AudioCueDto(
            NativeSimBridge.SOUND_HULL_DERELICT_GROAN,
            NativeSimBridge.AUDIO_PRIORITY_P0_CRITICAL,
            1, 1L, 0f, 5f, 0f, 1.4f, 1.0f, 0.0f, 0
        ));

        // Tight 124-byte budget (12B header + 4 * 28B = 124B) preserves both P0 cues and sheds excess P3.
        NeutronSimManager.BudgetedBatch batch =
            NeutronSimManager.buildBudgetedBatch(124, 100L, audio, List.of());
        NeutronSimEventsPayload out = batch.payload();

        long p0Sent = out.audioCues().stream()
            .filter(c -> c.priority() == NativeSimBridge.AUDIO_PRIORITY_P0_CRITICAL)
            .count();
        assertEquals(2L, p0Sent, "both P0 critical cues must survive tight byte budget");
        assertEquals(4, out.audioCues().size());
        assertEquals(18, batch.shedCount(), "excess P3 cues must be shed cleanly");
        assertTrue(out.estimatedWireBytes() <= 124, "total estimated wire size including header must stay within budget");
    }

    @Test
    void worldSavedDataSupportsLargeUtf8SnapshotsAbove64KiBWithoutWriteUtfOverflow() throws Exception {
        // Build a > 72 KiB UTF-8 TOML payload (exceeds DataOutput.writeUTF's 65,535-byte limit).
        String largeToml = "# neutron-snapshot\n" + "key = \"value-0123456789abcdef\"\n".repeat(2600);
        assertTrue(largeToml.getBytes(StandardCharsets.UTF_8).length > 70_000);

        NeutronWorldSavedData saved = new NeutronWorldSavedData();
        saved.updateSnapshot(largeToml);
        assertTrue(saved.isDirty());

        CompoundTag nbt = saved.save(new CompoundTag(), null);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream dos = new DataOutputStream(baos)) {
            NbtIo.write(nbt, dos);
        }

        CompoundTag reloadedNbt;
        try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(baos.toByteArray()))) {
            reloadedNbt = NbtIo.read(dis);
        }
        NeutronWorldSavedData restored = NeutronWorldSavedData.load(reloadedNbt, null);
        assertEquals(largeToml, restored.snapshotToml());
        assertEquals(NativeSimBridge.ABI_VERSION, restored.savedAbiVersion());
    }

    @Test
    void shipIdsSurviveSavesAndAreNeverReused() {
        UUID first = new UUID(1L, 1L);
        UUID second = new UUID(1L, 2L);
        NeutronWorldSavedData saved = new NeutronWorldSavedData();
        long firstId = saved.assignShipId(first);
        long secondId = saved.assignShipId(second);
        saved.removeShipId(second);

        NeutronWorldSavedData restored = NeutronWorldSavedData.load(saved.save(new CompoundTag(), null), null);
        assertEquals(Map.of(first, firstId), restored.shipIds());
        assertEquals(first, restored.shipUuid(firstId));
        assertNull(restored.shipUuid(secondId));
        assertTrue(restored.assignShipId(second) > secondId, "a removed ship's id must stay retired across saves");
    }

    @Test
    void shipIdsPayloadSplitsAndRoundTrips() {
        Map<UUID, Long> ids = new HashMap<>();
        for (long i = 1; i <= NeutronShipIdsPayload.MAX_ENTRIES + 1; i++) {
            ids.put(new UUID(i, -i), i);
        }
        List<NeutronShipIdsPayload> packets = NeutronShipIdsPayload.allOf(ids);
        assertEquals(2, packets.size());

        Map<UUID, Long> received = new HashMap<>();
        for (NeutronShipIdsPayload packet : packets) {
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            NeutronShipIdsPayload.STREAM_CODEC.encode(buf, packet);
            NeutronShipIdsPayload.STREAM_CODEC.decode(buf).ships().forEach(ship -> received.put(ship.subLevel(), ship.id()));
            assertEquals(0, buf.readableBytes());
        }
        assertEquals(ids, received);
    }
}
